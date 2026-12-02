/*
 * This file is part of Bisq.
 *
 * Bisq is free software: you can redistribute it and/or modify it
 * under the terms of the GNU Affero General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or (at
 * your option) any later version.
 *
 * Bisq is distributed in the hope that it will be useful, but WITHOUT
 * ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or
 * FITNESS FOR A PARTICULAR PURPOSE. See the GNU Affero General Public
 * License for more details.
 *
 * You should have received a copy of the GNU Affero General Public License
 * along with Bisq. If not, see <http://www.gnu.org/licenses/>.
 */

package bisq.chat.notifications;

import bisq.chat.ChatChannel;
import bisq.chat.ChatChannelDomain;
import bisq.chat.ChatChannelSelectionService;
import bisq.chat.ChatMessage;
import bisq.chat.ChatMessageType;
import bisq.chat.ChatService;
import bisq.chat.bisq_easy.open_trades.BisqEasyOpenTradeChannelService;
import bisq.chat.mu_sig.open_trades.MuSigDisputeAgentType;
import bisq.chat.mu_sig.open_trades.MuSigOpenTradeChannel;
import bisq.chat.mu_sig.open_trades.MuSigOpenTradeChannelService;
import bisq.chat.mu_sig.open_trades.MuSigOpenTradeMessage;
import bisq.chat.priv.LeavePrivateChatManager;
import bisq.common.observable.Observable;
import bisq.common.observable.collection.ObservableSet;
import bisq.i18n.Res;
import bisq.network.NetworkService;
import bisq.network.identity.NetworkId;
import bisq.notifications.NotificationService;
import bisq.persistence.Persistence;
import bisq.persistence.PersistenceService;
import bisq.settings.SettingsService;
import bisq.user.identity.UserIdentity;
import bisq.user.identity.UserIdentityService;
import bisq.user.profile.UserProfile;
import bisq.user.profile.UserProfileService;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;

import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Notifications of the MuSig trade chat: the rules of docs/specifications/desktop/mu-sig-notifications.md which the
 * chat module owns. The channels and messages are real, the services around them are mocks.
 */
class ChatNotificationServiceMuSigTradeChatTest {
    private static final String MY_PROFILE_ID = "1111111111111111111111111111111111111111";
    private static final String PEER_PROFILE_ID = "2222222222222222222222222222222222222222";
    private static final String OTHER_TRADER_PROFILE_ID = "3333333333333333333333333333333333333333";
    private static final String TRADE_ID = "5a6c1a0c-30e0-3c33-a8a5-d1d0e2a3a7a1";
    private static final String OTHER_TRADE_ID = "7b1d2e3f-40a1-4b52-9c63-e2f1a0b4c8d2";

    private final CountingObservableSet<MuSigOpenTradeChannel> muSigChannels = new CountingObservableSet<>();
    private MuSigOpenTradeChannelService muSigOpenTradeChannelService;
    private NotificationService notificationService;
    private SettingsService settingsService;
    private UserIdentityService userIdentityService;
    private UserProfileService userProfileService;
    private UserIdentity myUserIdentity;
    private UserProfile myUserProfile;
    private UserProfile peer;
    private ChatNotificationService chatNotificationService;

    @BeforeAll
    static void loadTexts() {
        Res.setAndApplyLanguageTag("en");
    }

    @BeforeEach
    void setUp() {
        PersistenceService persistenceService = mock(PersistenceService.class);
        @SuppressWarnings("unchecked")
        Persistence<ChatNotificationsStore> persistence = mock(Persistence.class);
        when(persistenceService.<ChatNotificationsStore>getOrCreatePersistence(any(), any(), any()))
                .thenReturn(persistence);
        when(persistence.persistAsync(any())).thenReturn(CompletableFuture.completedFuture(null));

        NetworkService networkService = mock(NetworkService.class);
        when(networkService.getDataService()).thenReturn(Optional.empty());

        muSigOpenTradeChannelService = mock(MuSigOpenTradeChannelService.class);
        when(muSigOpenTradeChannelService.getChannels()).thenReturn(muSigChannels);
        ChatService chatService = mock(ChatService.class, RETURNS_DEEP_STUBS);
        when(chatService.getMuSigOpenTradeChannelService()).thenReturn(muSigOpenTradeChannelService);

        notificationService = mock(NotificationService.class);
        settingsService = mock(SettingsService.class);
        userIdentityService = mock(UserIdentityService.class);
        when(userIdentityService.hasUserIdentities()).thenReturn(true);
        when(userIdentityService.isUserIdentityPresent(MY_PROFILE_ID)).thenReturn(true);
        userProfileService = mock(UserProfileService.class, RETURNS_DEEP_STUBS);

        myUserProfile = userProfile(MY_PROFILE_ID, "Me");
        myUserIdentity = mock(UserIdentity.class);
        when(myUserIdentity.getId()).thenReturn(MY_PROFILE_ID);
        when(myUserIdentity.getUserProfile()).thenReturn(myUserProfile);
        peer = userProfile(PEER_PROFILE_ID, "Peer");
        when(userProfileService.findUserProfile(PEER_PROFILE_ID)).thenReturn(Optional.of(peer));

        chatNotificationService = new ChatNotificationService(persistenceService,
                networkService,
                chatService,
                notificationService,
                settingsService,
                userIdentityService,
                userProfileService);
    }

    @Test
    void aTextOfThePeerCreatesOneNotificationWithTheTradeIdAndTheDomainInTheTitle() {
        chatNotificationService.initialize();
        MuSigOpenTradeChannel channel = addTraderChannel();

        channel.addChatMessage(message(peer, "text-1", ChatMessageType.TEXT, "Hello"));

        List<ChatNotification> notifications = notConsumed();
        assertThat(notifications).hasSize(1);
        ChatNotification notification = notifications.get(0);
        assertThat(notification.getChatChannelId()).isEqualTo(channel.getId());
        assertThat(notification.getTradeId()).contains(TRADE_ID);
        assertThat(notification.getTitle()).isEqualTo("Peer (Bisq MuSig trade > "
                + Res.get("chat.notifications.privateMessage.headline") + ")");
        assertThat(notification.getMessage()).isEqualTo("Hello");
        assertThat(chatNotificationService.getNumNotifications(channel)).isEqualTo(1);
    }

    // The desktop notification is dispatched, the mobile relay is not asked for
    @Test
    void aTextOfThePeerIsDispatchedToTheDesktopOnly() {
        chatNotificationService.initialize();
        MuSigOpenTradeChannel channel = addTraderChannel();

        channel.addChatMessage(message(peer, "text-1", ChatMessageType.TEXT, "Hello"));

        verify(notificationService).dispatchNotification(any(ChatNotification.class), eq(false));
    }

    // The sender chooses the domain field of its message. The relay decision uses the domain of the channel which
    // holds the line, so a MuSig line which claims to be a Bisq Easy line still stays on the desktop.
    @Test
    void aLineWhichClaimsAnotherDomainIsStillDispatchedToTheDesktopOnly() {
        chatNotificationService.initialize();
        MuSigOpenTradeChannel channel = addTraderChannel();
        MuSigOpenTradeMessage message = new MuSigOpenTradeMessage(TRADE_ID,
                "text-1",
                ChatChannelDomain.BISQ_EASY_OPEN_TRADES,
                MuSigOpenTradeChannel.createId(TRADE_ID),
                peer,
                MY_PROFILE_ID,
                myNetworkId(),
                "Hello",
                Optional.empty(),
                System.currentTimeMillis() + 1,
                false,
                Optional.empty(),
                Optional.empty(),
                ChatMessageType.TEXT,
                Optional.empty(),
                new HashSet<>());

        channel.addChatMessage(message);

        assertThat(notConsumed()).hasSize(1);
        verify(notificationService).dispatchNotification(any(ChatNotification.class), eq(false));
    }

    @Test
    void whileTheWindowHasTheFocusALineIsCountedWithoutAPopUp() {
        chatNotificationService.initialize();
        chatNotificationService.setApplicationFocussed(true);
        MuSigOpenTradeChannel channel = addTraderChannel();

        channel.addChatMessage(message(peer, "text-1", ChatMessageType.TEXT, "Hello"));

        assertThat(notConsumed()).hasSize(1);
        verify(notificationService, never()).dispatchNotification(any(ChatNotification.class), anyBoolean());
    }

    // A line which was unread before the start, for example before an update, is counted once and makes no pop up
    @Test
    void aLineDatedBeforeTheStartIsCountedWithoutAPopUp() {
        chatNotificationService.initialize();
        MuSigOpenTradeChannel channel = addTraderChannel();

        channel.addChatMessage(message(peer, "text-1", ChatMessageType.TEXT, "Hello",
                System.currentTimeMillis() - 60_000));

        assertThat(notConsumed()).hasSize(1);
        verify(notificationService, never()).dispatchNotification(any(ChatNotification.class), anyBoolean());
    }

    // A notification older than the pruning age of the store would come back after each pruning, for example for the
    // old case lines of an agent
    @Test
    void aLineDatedMoreThan30DaysBackCreatesNoNotification() {
        chatNotificationService.initialize();
        MuSigOpenTradeChannel channel = addTraderChannel();

        channel.addChatMessage(message(peer, "text-1", ChatMessageType.TEXT, "Hello",
                System.currentTimeMillis() - TimeUnit.DAYS.toMillis(31)));

        assertThat(channel.getChatMessages()).hasSize(1);
        assertThat(notConsumed()).isEmpty();
        assertThat(chatNotificationService.getNumNotifications(channel)).isZero();
        verify(notificationService, never()).dispatchNotification(any(ChatNotification.class), anyBoolean());
    }

    // The channels which the store read at start are observed at initialize, which replays their lines
    @Test
    void aLineInAChannelPresentBeforeInitializeIsCountedOnceWithoutAPopUp() {
        MuSigOpenTradeChannel channel = traderChannel(TRADE_ID);
        channel.addChatMessage(message(peer, TRADE_ID, "text-1", ChatMessageType.TEXT, "Hello",
                System.currentTimeMillis() - 60_000));
        muSigChannels.add(channel);

        chatNotificationService.initialize();

        assertThat(notConsumed()).hasSize(1);
        verify(notificationService, never()).dispatchNotification(any(ChatNotification.class), anyBoolean());
    }

    // A new channel re-observes every channel of the set, which replays their lines. A replayed line which is still
    // unread must not pop up a second time.
    @Test
    void aSecondTradeChannelDoesNotDispatchAnUnreadLineAgain() {
        chatNotificationService.initialize();
        MuSigOpenTradeChannel channel = addTraderChannel();
        channel.addChatMessage(message(peer, "text-1", ChatMessageType.TEXT, "Hello"));

        muSigChannels.add(traderChannel(OTHER_TRADE_ID));

        assertThat(notConsumed()).hasSize(1);
        verify(notificationService, times(1)).dispatchNotification(any(ChatNotification.class), anyBoolean());
    }

    @Test
    void myOwnMessageCreatesNoNotification() {
        chatNotificationService.initialize();
        MuSigOpenTradeChannel channel = addTraderChannel();

        channel.addChatMessage(message(myUserProfile, "text-1", ChatMessageType.TEXT, "Hello"));

        assertThat(notConsumed()).isEmpty();
    }

    @Test
    void aMessageOfAnIgnoredUserCreatesNoNotification() {
        when(userProfileService.isChatUserIgnored(PEER_PROFILE_ID)).thenReturn(true);
        chatNotificationService.initialize();
        MuSigOpenTradeChannel channel = addTraderChannel();

        channel.addChatMessage(message(peer, "text-1", ChatMessageType.TEXT, "Hello"));

        assertThat(notConsumed()).isEmpty();
    }

    // The log lines written for the user carry an encoded i18n key so that each side reads them in its own language
    @Test
    void anEncodedTradeLogLineIsShownDecoded() {
        chatNotificationService.initialize();
        MuSigOpenTradeChannel channel = addTraderChannel();
        String encoded = Res.encode("muSig.trade.state.phase2a.tradeLogMessage.buyer", "Peer", "USD");

        channel.addChatMessage(message(peer, "log-1", ChatMessageType.PROTOCOL_LOG_MESSAGE, encoded));

        assertThat(notConsumed()).extracting(ChatNotification::getMessage)
                .containsExactly(Res.get("muSig.trade.state.phase2a.tradeLogMessage.buyer", "Peer", "USD"));
    }

    // The encoded log lines which the MuSig senders write for the user, each with arguments of the shape its sender
    // uses. A key which is renamed or removed in the bundles makes its line silent, and the test fails for it.
    static Stream<Arguments> logLinesWrittenForTheUser() {
        return Stream.of(
                Arguments.of("muSig.trade.protocol.logMessage.takeOffer", new String[]{"Taker", "Maker", "1a2b3c4d"}),
                Arguments.of("muSig.trade.state.phase2a.tradeLogMessage.buyer", new String[]{"Peer", "USD"}),
                Arguments.of("muSig.trade.state.phase3a.logMessage", new String[]{"Peer", "1,000.00 USD"}),
                Arguments.of("muSig.mediation.requester.tradeLogMessage", new String[]{"Peer"}),
                Arguments.of("muSig.mediation.result.accepted.tradeLogMessage", new String[]{"Peer"}),
                Arguments.of("muSig.mediation.result.rejected.tradeLogMessage", new String[]{"Peer"}),
                Arguments.of("muSig.arbitration.requester.tradeLogMessage", new String[]{"Peer"}),
                Arguments.of("authorizedRole.mediator.message.toRequester", new String[0]),
                Arguments.of("authorizedRole.mediator.message.toNonRequester", new String[0]),
                Arguments.of("authorizedRole.mediator.message.caseOpened", new String[]{"Peer"}),
                Arguments.of("authorizedRole.mediator.message.mediationCaseClosed", new String[0]),
                Arguments.of("authorizedRole.mediator.message.mediationCaseReOpened", new String[0]),
                Arguments.of("authorizedRole.arbitrator.message.toRequester", new String[0]),
                Arguments.of("authorizedRole.arbitrator.message.toNonRequester", new String[0]),
                Arguments.of("authorizedRole.arbitrator.message.caseOpened", new String[]{"Peer"}),
                Arguments.of("authorizedRole.arbitrator.message.arbitrationCaseClosed", new String[0]));
    }

    @ParameterizedTest
    @MethodSource("logLinesWrittenForTheUser")
    void aLogLineWrittenForTheUserNotifiesWithItsDecodedText(String key, String[] arguments) {
        chatNotificationService.initialize();
        MuSigOpenTradeChannel channel = addTraderChannel();

        channel.addChatMessage(message(peer, "log-1", ChatMessageType.PROTOCOL_LOG_MESSAGE,
                Res.encode(key, (Object[]) arguments)));

        String decoded = arguments.length == 0 ? Res.get(key) : Res.get(key, (Object[]) arguments);
        assertThat(notConsumed()).extracting(ChatNotification::getMessage).containsExactly(decoded);
        verify(notificationService).dispatchNotification(any(ChatNotification.class), eq(false));
    }

    // A peer or an agent who leaves the trade chat sends a leave line. It is not a protocol note, so it notifies.
    @Test
    void aLeaveLineOfThePeerNamesThePeer() {
        chatNotificationService.initialize();
        MuSigOpenTradeChannel channel = addTraderChannel();

        channel.addChatMessage(message(peer, "leave-1", ChatMessageType.LEAVE,
                Res.encode("chat.privateChannel.message.leave", "Peer")));

        assertThat(notConsumed()).extracting(ChatNotification::getMessage)
                .containsExactly(Res.get("chat.privateChannel.message.leave", "Peer"));
        verify(notificationService).dispatchNotification(any(ChatNotification.class), eq(false));
    }

    // The sender chooses the text, also the key and the name in it, and the name in the profile which the line carries.
    // The notification uses none of them: it shows the fixed text and the name of the profile which is held locally.
    static Stream<String> forgedLeaveLines() {
        String key = "chat.privateChannel.message.leave";
        return Stream.of(
                // Another known key, without and with the name of another person
                "authorizedRole.mediator.message.mediationCaseClosed",
                Res.encode("muSig.trade.state.phase2a.tradeLogMessage.buyer", "Mediator", "USD"),
                // The right key with the name of another person, with surplus arguments, and without an argument
                Res.encode(key, "Mediator"),
                Res.encode(key, "Mediator", "Peer"),
                key,
                key + "\u001e\u001f",
                key + "\u001e{1,number}' {\u001f{0",
                // No known key
                "",
                "\u001e\u001e\u001f",
                "\u001f",
                "{0,number\u001ePeer",
                "Mediator left that chat");
    }

    @ParameterizedTest
    @MethodSource("forgedLeaveLines")
    void aForgedLeaveLineNamesOnlyItsSenderAndTheNextLineNotifies(String text) {
        chatNotificationService.initialize();
        MuSigOpenTradeChannel channel = addTraderChannel();

        channel.addChatMessage(message(peer, "leave-1", ChatMessageType.LEAVE, text));
        channel.addChatMessage(message(peer, "text-1", ChatMessageType.TEXT, "Hello"));

        assertThat(notConsumed()).extracting(ChatNotification::getMessage)
                .containsExactlyInAnyOrder("Peer left that chat", "Hello");
        verify(notificationService).dispatchNotification(argThat(notification ->
                notification.getMessage().equals("Peer left that chat")), eq(false));
    }

    @Test
    void theProfileInALeaveLineDoesNotNameItsSender() {
        chatNotificationService.initialize();
        MuSigOpenTradeChannel channel = addTraderChannel();
        UserProfile peerWithOtherName = userProfile(PEER_PROFILE_ID, "Mediator");

        channel.addChatMessage(message(peerWithOtherName, "leave-1", ChatMessageType.LEAVE,
                Res.encode("chat.privateChannel.message.leave", "Mediator")));

        assertThat(notConsumed()).extracting(ChatNotification::getMessage)
                .containsExactly("Peer left that chat");
    }

    @Test
    void aLeaveLineOfASenderWithoutALocalProfileShowsNoName() {
        when(userProfileService.findUserProfile(PEER_PROFILE_ID)).thenReturn(Optional.empty());
        chatNotificationService.initialize();
        MuSigOpenTradeChannel channel = addTraderChannel();

        channel.addChatMessage(message(peer, "leave-1", ChatMessageType.LEAVE,
                Res.encode("chat.privateChannel.message.leave", "Peer")));

        assertThat(notConsumed()).extracting(ChatNotification::getMessage)
                .containsExactly(Res.get("chat.privateChannel.message.leave", Res.get("data.na")));
    }

    // The type of the line decides, not its text: the chat shows a text of a person as it was sent
    @Test
    void aTextWhichLooksEncodedIsShownAsSent() {
        chatNotificationService.initialize();
        MuSigOpenTradeChannel channel = addTraderChannel();
        String text = Res.encode("chat.privateChannel.message.leave", "Peer");

        channel.addChatMessage(message(peer, "text-1", ChatMessageType.TEXT, text));

        assertThat(notConsumed()).extracting(ChatNotification::getMessage).containsExactly(text);
    }

    // A modified client can send any text as the encoded line. An exception in the observer would be logged and the
    // notification lost, so the test asserts the notification of the forged line and of the next line.
    // Only a line with a known key notifies, see anEncodedLogLineWithAnUnknownKeyCreatesNoNotification
    static Stream<Arguments> malformedLogLinesWithAKnownKey() {
        String key = "muSig.mediation.requester.tradeLogMessage";
        String text = Res.get(key);
        return Stream.of(
                Arguments.of(key, text),
                Arguments.of(key + "\u001e", text),
                Arguments.of(key + "\u001e\u001f", text),
                Arguments.of(key + "\u001e{1,number}' {\u001f{0", Res.get(key, "{1,number}' {")));
    }

    @ParameterizedTest
    @MethodSource("malformedLogLinesWithAKnownKey")
    void aMalformedLogLineWithAKnownKeyNotifiesAndTheNextLineToo(String text, String shown) {
        chatNotificationService.initialize();
        MuSigOpenTradeChannel channel = addTraderChannel();

        channel.addChatMessage(message(peer, "log-1", ChatMessageType.PROTOCOL_LOG_MESSAGE, text));
        channel.addChatMessage(message(peer, "text-1", ChatMessageType.TEXT, "Hello"));

        assertThat(notConsumed()).extracting(ChatNotification::getMessage).containsExactlyInAnyOrder(shown, "Hello");
        verify(notificationService, times(2)).dispatchNotification(any(ChatNotification.class), eq(false));
    }

    @Test
    void aLongDecodedLineOfThePeerIsCutTo210Characters() {
        chatNotificationService.initialize();
        MuSigOpenTradeChannel channel = addTraderChannel();

        channel.addChatMessage(message(peer, "log-1", ChatMessageType.PROTOCOL_LOG_MESSAGE,
                Res.encode("muSig.trade.state.phase2a.tradeLogMessage.buyer", "x".repeat(300), "USD")));

        String shown = notConsumed().get(0).getMessage();
        assertThat(shown.length()).isLessThanOrEqualTo(210);
        assertThat(shown).startsWith("x".repeat(200));
    }

    @Test
    void aLongLineOfThePeerIsCutTo210Characters() {
        chatNotificationService.initialize();
        MuSigOpenTradeChannel channel = addTraderChannel();
        String text = "x".repeat(300);

        channel.addChatMessage(message(peer, "text-1", ChatMessageType.TEXT, text));

        String shown = notConsumed().get(0).getMessage();
        assertThat(shown.length()).isLessThanOrEqualTo(210);
        assertThat(shown).startsWith("x".repeat(200));
    }

    // Most MuSig log lines are plain English protocol notes of the trade handlers. They stay in the chat but do not
    // notify.
    @Test
    void aPlainProtocolNoteOfThePeerCreatesNoNotification() {
        chatNotificationService.initialize();
        MuSigOpenTradeChannel channel = addTraderChannel();

        channel.addChatMessage(message(peer, "log-1", ChatMessageType.PROTOCOL_LOG_MESSAGE,
                "Taker received peers partialSignatures and depositPsbt.\nTaker created depositPsbt."));

        assertThat(channel.getChatMessages()).hasSize(1);
        assertThat(notConsumed()).isEmpty();
        verify(notificationService, never()).dispatchNotification(any(ChatNotification.class), anyBoolean());
    }

    // A peer can send an encoded line with any key. A key which no bundle knows is treated like a plain note.
    @Test
    void anEncodedLogLineWithAnUnknownKeyCreatesNoNotification() {
        chatNotificationService.initialize();
        MuSigOpenTradeChannel channel = addTraderChannel();

        channel.addChatMessage(message(peer, "log-1", ChatMessageType.PROTOCOL_LOG_MESSAGE,
                Res.encode("muSig.no.such.key", "Peer", "{0}")));

        assertThat(notConsumed()).isEmpty();
        verify(notificationService, never()).dispatchNotification(any(ChatNotification.class), anyBoolean());
    }

    // Arguments beyond the placeholders of the key are not shown
    @Test
    void anEncodedLogLineWithSurplusArgumentsShowsOnlyTheArgumentsOfItsKey() {
        chatNotificationService.initialize();
        MuSigOpenTradeChannel channel = addTraderChannel();
        String key = "muSig.trade.state.phase2a.tradeLogMessage.buyer";

        channel.addChatMessage(message(peer, "log-1", ChatMessageType.PROTOCOL_LOG_MESSAGE,
                Res.encode(key, "Peer", "USD", "surplus")));

        assertThat(notConsumed()).extracting(ChatNotification::getMessage)
                .containsExactly(Res.get(key, "Peer", "USD"));
        assertThat(notConsumed().get(0).getMessage()).doesNotContain("surplus");
    }

    @Test
    void consumingTheChannelConsumesItsNotification() {
        chatNotificationService.initialize();
        MuSigOpenTradeChannel channel = addTraderChannel();
        channel.addChatMessage(message(peer, "text-1", ChatMessageType.TEXT, "Hello"));

        chatNotificationService.consume(channel);

        assertThat(notConsumed()).isEmpty();
        assertThat(chatNotificationService.getNumNotifications(ChatChannelDomain.MU_SIG_OPEN_TRADES)).isZero();
    }

    // A notification of a channel which the user left is not counted any more
    @Test
    void leavingTheChannelConsumesItsNotification() {
        chatNotificationService.initialize();
        MuSigOpenTradeChannel channel = addTraderChannel();
        channel.addChatMessage(message(peer, "text-1", ChatMessageType.TEXT, "Hello"));
        doReturn(Optional.of(channel)).when(muSigOpenTradeChannelService).findChannel(channel.getId());
        ChatChannelSelectionService selectionService = mock(ChatChannelSelectionService.class);
        when(selectionService.getSelectedChannel()).thenReturn(new Observable<ChatChannel<? extends ChatMessage>>());
        LeavePrivateChatManager leavePrivateChatManager = new LeavePrivateChatManager(
                mock(BisqEasyOpenTradeChannelService.class),
                muSigOpenTradeChannelService,
                Map.of(),
                Map.of(ChatChannelDomain.MU_SIG_OPEN_TRADES, selectionService),
                chatNotificationService);

        leavePrivateChatManager.leaveChannel(channel);

        verify(muSigOpenTradeChannelService).leaveChannel(channel.getId());
        assertThat(notConsumed()).isEmpty();
    }

    @Test
    void afterShutdownAMessageCreatesNoNotification() {
        chatNotificationService.initialize();
        MuSigOpenTradeChannel channel = addTraderChannel();
        chatNotificationService.shutdown();

        channel.addChatMessage(message(peer, "text-1", ChatMessageType.TEXT, "Hello"));

        assertThat(notConsumed()).isEmpty();
    }

    // Without the unbind of the channel set at shutdown, a channel added later would still be observed
    @Test
    void aChannelAddedAfterShutdownCreatesNoNotification() {
        chatNotificationService.initialize();
        chatNotificationService.shutdown();
        MuSigOpenTradeChannel channel = addTraderChannel();

        channel.addChatMessage(message(peer, "text-1", ChatMessageType.TEXT, "Hello"));

        assertThat(notConsumed()).isEmpty();
    }

    @Test
    void shutdownAndInitializeAgainLeaveOneObserverOnTheChannels() {
        chatNotificationService.initialize();
        assertThat(muSigChannels.numObservers()).isEqualTo(1);

        chatNotificationService.shutdown();
        assertThat(muSigChannels.numObservers()).isZero();

        chatNotificationService.initialize();
        assertThat(muSigChannels.numObservers()).isEqualTo(1);
    }

    // A trade channel is created with the notification type ALL, as in Bisq Easy, so the global setting does not
    // silence the trade chat. The persisted channel default is not changed for this.
    @ParameterizedTest
    @EnumSource(value = bisq.settings.ChatNotificationType.class, names = {"OFF", "MENTION"})
    void theGlobalSettingOffOrMentionDoesNotSilenceTheTradeChat(bisq.settings.ChatNotificationType globalType) {
        when(settingsService.getChatNotificationType()).thenReturn(new Observable<>(globalType));
        chatNotificationService.initialize();
        MuSigOpenTradeChannel channel = addTraderChannel();
        assertThat(channel.getChatChannelNotificationType().get()).isEqualTo(ChatChannelNotificationType.ALL);

        channel.addChatMessage(message(peer, "text-1", ChatMessageType.TEXT, "Hello"));

        assertThat(notConsumed()).hasSize(1);
    }

    // The count of the domain includes the channels in which the user is the mediator or the arbitrator (the MuSig
    // navigation badge)
    @ParameterizedTest
    @EnumSource(value = MuSigDisputeAgentType.class, names = {"MEDIATOR", "ARBITRATOR"})
    void aMessageInAChannelWhereIAmTheAgentIsCountedInTheDomain(MuSigDisputeAgentType agentType) {
        chatNotificationService.initialize();
        UserProfile otherTrader = userProfile(OTHER_TRADER_PROFILE_ID, "Other");
        boolean isMediator = agentType == MuSigDisputeAgentType.MEDIATOR;
        MuSigOpenTradeChannel channel = MuSigOpenTradeChannel.create(TRADE_ID,
                myUserIdentity,
                Set.of(peer, otherTrader),
                isMediator ? Optional.of(myUserProfile) : Optional.empty(),
                isMediator ? Optional.empty() : Optional.of(myUserProfile),
                agentType);
        muSigChannels.add(channel);

        channel.addChatMessage(message(peer, "text-1", ChatMessageType.TEXT, "Hello"));

        assertThat(chatNotificationService.getNumNotifications(ChatChannelDomain.MU_SIG_OPEN_TRADES)).isEqualTo(1);
    }

    private MuSigOpenTradeChannel addTraderChannel() {
        MuSigOpenTradeChannel channel = traderChannel(TRADE_ID);
        muSigChannels.add(channel);
        return channel;
    }

    private MuSigOpenTradeChannel traderChannel(String tradeId) {
        return MuSigOpenTradeChannel.create(tradeId,
                myUserIdentity,
                Set.of(peer),
                Optional.empty(),
                Optional.empty(),
                MuSigDisputeAgentType.NONE);
    }

    private List<ChatNotification> notConsumed() {
        return chatNotificationService.getNotConsumedNotifications(ChatChannelDomain.MU_SIG_OPEN_TRADES).toList();
    }

    // Dated after the start of the service, so the notification counts as received after the start
    private static MuSigOpenTradeMessage message(UserProfile sender,
                                                 String messageId,
                                                 ChatMessageType chatMessageType,
                                                 String text) {
        return message(sender, messageId, chatMessageType, text, System.currentTimeMillis() + 1);
    }

    private static MuSigOpenTradeMessage message(UserProfile sender,
                                                 String messageId,
                                                 ChatMessageType chatMessageType,
                                                 String text,
                                                 long date) {
        return message(sender, TRADE_ID, messageId, chatMessageType, text, date);
    }

    private static MuSigOpenTradeMessage message(UserProfile sender,
                                                 String tradeId,
                                                 String messageId,
                                                 ChatMessageType chatMessageType,
                                                 String text,
                                                 long date) {
        return new MuSigOpenTradeMessage(tradeId,
                messageId,
                MuSigOpenTradeChannel.createId(tradeId),
                sender,
                MY_PROFILE_ID,
                myNetworkId(),
                text,
                Optional.empty(),
                date,
                false,
                Optional.empty(),
                Optional.empty(),
                chatMessageType,
                Optional.empty(),
                new HashSet<>());
    }

    private static NetworkId myNetworkId() {
        NetworkId networkId = mock(NetworkId.class);
        when(networkId.getId()).thenReturn(MY_PROFILE_ID);
        return networkId;
    }

    private static UserProfile userProfile(String id, String userName) {
        UserProfile userProfile = mock(UserProfile.class);
        when(userProfile.getId()).thenReturn(id);
        when(userProfile.getUserName()).thenReturn(userName);
        return userProfile;
    }

    // Counts the live observers, which no notification shows: a second observer would only re-pin the same channels
    private static final class CountingObservableSet<T> extends ObservableSet<T> {
        int numObservers() {
            return observers.size();
        }
    }
}

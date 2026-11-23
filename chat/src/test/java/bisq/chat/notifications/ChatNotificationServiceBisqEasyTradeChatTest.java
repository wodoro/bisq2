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

import bisq.chat.ChatChannelDomain;
import bisq.chat.ChatMessageType;
import bisq.chat.ChatService;
import bisq.chat.bisq_easy.open_trades.BisqEasyOpenTradeChannel;
import bisq.chat.bisq_easy.open_trades.BisqEasyOpenTradeChannelService;
import bisq.chat.bisq_easy.open_trades.BisqEasyOpenTradeMessage;
import bisq.common.observable.collection.ObservableSet;
import bisq.i18n.Res;
import bisq.network.NetworkService;
import bisq.network.identity.NetworkId;
import bisq.notifications.NotificationService;
import bisq.offer.bisq_easy.BisqEasyOffer;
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
import org.junit.jupiter.params.provider.MethodSource;

import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Rules of docs/specifications/chat/notifications.md which hold for every chat domain, checked on the Bisq Easy trade
 * chat. The channels and messages are real, the services around them are mocks.
 */
class ChatNotificationServiceBisqEasyTradeChatTest {
    private static final String MY_PROFILE_ID = "1111111111111111111111111111111111111111";
    private static final String PEER_PROFILE_ID = "2222222222222222222222222222222222222222";
    private static final String TRADE_ID = "5a6c1a0c-30e0-3c33-a8a5-d1d0e2a3a7a1";
    private static final String OTHER_TRADE_ID = "7b1d2e3f-40a1-4b52-9c63-e2f1a0b4c8d2";

    private final ObservableSet<BisqEasyOpenTradeChannel> bisqEasyChannels = new ObservableSet<>();
    private NotificationService notificationService;
    private UserProfileService userProfileService;
    private UserIdentity myUserIdentity;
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

        BisqEasyOpenTradeChannelService bisqEasyOpenTradeChannelService = mock(BisqEasyOpenTradeChannelService.class);
        when(bisqEasyOpenTradeChannelService.getChannels()).thenReturn(bisqEasyChannels);
        ChatService chatService = mock(ChatService.class, RETURNS_DEEP_STUBS);
        when(chatService.getBisqEasyOpenTradeChannelService()).thenReturn(bisqEasyOpenTradeChannelService);

        notificationService = mock(NotificationService.class);
        UserIdentityService userIdentityService = mock(UserIdentityService.class);
        when(userIdentityService.hasUserIdentities()).thenReturn(true);
        when(userIdentityService.isUserIdentityPresent(MY_PROFILE_ID)).thenReturn(true);

        UserProfile myUserProfile = userProfile(MY_PROFILE_ID, "Me");
        myUserIdentity = mock(UserIdentity.class);
        when(myUserIdentity.getId()).thenReturn(MY_PROFILE_ID);
        when(myUserIdentity.getUserProfile()).thenReturn(myUserProfile);
        peer = userProfile(PEER_PROFILE_ID, "Peer");
        userProfileService = mock(UserProfileService.class, RETURNS_DEEP_STUBS);
        when(userProfileService.findUserProfile(PEER_PROFILE_ID)).thenReturn(Optional.of(peer));

        chatNotificationService = new ChatNotificationService(persistenceService,
                networkService,
                chatService,
                notificationService,
                mock(SettingsService.class),
                userIdentityService,
                userProfileService);
    }

    // A new channel re-observes every channel of the set, which replays their lines. A replayed line which is still
    // unread must not pop up a second time.
    @Test
    void aSecondTradeChannelDoesNotDispatchAnUnreadLineAgain() {
        chatNotificationService.initialize();
        BisqEasyOpenTradeChannel channel = tradeChannel(TRADE_ID);
        bisqEasyChannels.add(channel);
        channel.addChatMessage(message("text-1", "Hello"));

        bisqEasyChannels.add(tradeChannel(OTHER_TRADE_ID));

        assertThat(chatNotificationService.getNotConsumedNotifications(ChatChannelDomain.BISQ_EASY_OPEN_TRADES))
                .hasSize(1);
        verify(notificationService, times(1)).dispatchNotification(any(ChatNotification.class), anyBoolean());
    }

    @Test
    void aLeaveLineOfThePeerNamesThePeer() {
        chatNotificationService.initialize();
        BisqEasyOpenTradeChannel channel = tradeChannel(TRADE_ID);
        bisqEasyChannels.add(channel);

        channel.addChatMessage(message("leave-1", ChatMessageType.LEAVE,
                Res.encode("chat.privateChannel.message.leave", "Peer")));

        assertThat(messagesOfNotConsumedNotifications())
                .containsExactly(Res.get("chat.privateChannel.message.leave", "Peer"));
        // The relay does not take a leave line, also in the domain which may use it
        verify(notificationService).dispatchNotification(any(ChatNotification.class), eq(false));
    }

    // The sender chooses the text, also the key and the name in it, and the name in the profile which the line carries.
    // The notification uses none of them: it shows the fixed text and the name of the profile which is held locally.
    static Stream<String> forgedLeaveLines() {
        String key = "chat.privateChannel.message.leave";
        return Stream.of(
                // Another known key, without and with the name of another person
                "authorizedRole.mediator.message.mediationCaseClosed",
                Res.encode("bisqEasy.openTrades.tradeLogMessage.cancelled", "Mediator"),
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
        BisqEasyOpenTradeChannel channel = tradeChannel(TRADE_ID);
        bisqEasyChannels.add(channel);

        channel.addChatMessage(message("leave-1", ChatMessageType.LEAVE, text));
        channel.addChatMessage(message("text-1", "Hello"));

        assertThat(messagesOfNotConsumedNotifications())
                .containsExactlyInAnyOrder("Peer left that chat", "Hello");
        verify(notificationService).dispatchNotification(argThat(notification ->
                notification.getMessage().equals("Peer left that chat")), eq(false));
    }

    @Test
    void theProfileInALeaveLineDoesNotNameItsSender() {
        chatNotificationService.initialize();
        BisqEasyOpenTradeChannel channel = tradeChannel(TRADE_ID);
        bisqEasyChannels.add(channel);
        UserProfile peerWithOtherName = userProfile(PEER_PROFILE_ID, "Mediator");

        channel.addChatMessage(message(peerWithOtherName, "leave-1", ChatMessageType.LEAVE,
                Res.encode("chat.privateChannel.message.leave", "Mediator")));

        assertThat(messagesOfNotConsumedNotifications())
                .containsExactly("Peer left that chat");
    }

    @Test
    void aLeaveLineOfASenderWithoutALocalProfileShowsNoName() {
        when(userProfileService.findUserProfile(PEER_PROFILE_ID)).thenReturn(Optional.empty());
        chatNotificationService.initialize();
        BisqEasyOpenTradeChannel channel = tradeChannel(TRADE_ID);
        bisqEasyChannels.add(channel);

        channel.addChatMessage(message("leave-1", ChatMessageType.LEAVE,
                Res.encode("chat.privateChannel.message.leave", "Peer")));

        assertThat(messagesOfNotConsumedNotifications())
                .containsExactly(Res.get("chat.privateChannel.message.leave", Res.get("data.na")));
    }

    // The log lines carry an encoded i18n key so that each side reads them in its own language
    @Test
    void aTradeLogLineOfThePeerIsShownDecoded() {
        chatNotificationService.initialize();
        BisqEasyOpenTradeChannel channel = tradeChannel(TRADE_ID);
        bisqEasyChannels.add(channel);

        channel.addChatMessage(message("log-1", ChatMessageType.PROTOCOL_LOG_MESSAGE,
                Res.encode("bisqEasy.openTrades.tradeLogMessage.cancelled", "Peer")));

        assertThat(messagesOfNotConsumedNotifications())
                .containsExactly(Res.get("bisqEasy.openTrades.tradeLogMessage.cancelled", "Peer"));
    }

    // A modified client can send any text as the encoded line. An exception in the observer would be logged and the
    // notification lost, so the test asserts the notification of the forged line and of the next line.
    static Stream<Arguments> malformedLogLines() {
        String key = "bisqEasy.openTrades.tradeLogMessage.cancelled";
        String text = Res.get(key);
        return Stream.of(
                Arguments.of("", ""),
                Arguments.of("\u001e", "[!]"),
                Arguments.of("\u001e\u001e\u001f", "[!]"),
                Arguments.of("\u001f", "\u001f"),
                Arguments.of(key, text),
                Arguments.of(key + "\u001e", text),
                Arguments.of(key + "\u001e\u001f", text),
                Arguments.of(key + "\u001e{1,number}' {\u001f{0", Res.get(key, "{1,number}' {")),
                Arguments.of("no.such.key\u001ePeer", "[no.such.key!]"),
                Arguments.of("{0,number\u001ePeer", "[{0,number!]"),
                Arguments.of("Peer left", "Peer left"));
    }

    @ParameterizedTest
    @MethodSource("malformedLogLines")
    void aMalformedLogLineNotifiesAndTheNextLineToo(String text, String shown) {
        chatNotificationService.initialize();
        BisqEasyOpenTradeChannel channel = tradeChannel(TRADE_ID);
        bisqEasyChannels.add(channel);

        channel.addChatMessage(message("log-1", ChatMessageType.PROTOCOL_LOG_MESSAGE, text));
        channel.addChatMessage(message("text-1", "Hello"));

        assertThat(messagesOfNotConsumedNotifications()).containsExactlyInAnyOrder(shown, "Hello");
    }

    private List<String> messagesOfNotConsumedNotifications() {
        return chatNotificationService.getNotConsumedNotifications(ChatChannelDomain.BISQ_EASY_OPEN_TRADES)
                .map(ChatNotification::getMessage)
                .toList();
    }

    private BisqEasyOpenTradeChannel tradeChannel(String tradeId) {
        return BisqEasyOpenTradeChannel.create(tradeId,
                mock(BisqEasyOffer.class),
                myUserIdentity,
                Set.of(peer),
                Optional.empty(),
                false);
    }

    // Dated after the start of the service, so the notification counts as received after the start
    private BisqEasyOpenTradeMessage message(String messageId, String text) {
        return message(messageId, ChatMessageType.TEXT, text);
    }

    private BisqEasyOpenTradeMessage message(String messageId, ChatMessageType chatMessageType, String text) {
        return message(peer, messageId, chatMessageType, text);
    }

    private static BisqEasyOpenTradeMessage message(UserProfile sender,
                                                    String messageId,
                                                    ChatMessageType chatMessageType,
                                                    String text) {
        NetworkId myNetworkId = mock(NetworkId.class);
        when(myNetworkId.getId()).thenReturn(MY_PROFILE_ID);
        return new BisqEasyOpenTradeMessage(TRADE_ID,
                messageId,
                BisqEasyOpenTradeChannel.createId(TRADE_ID),
                sender,
                MY_PROFILE_ID,
                myNetworkId,
                text,
                Optional.empty(),
                System.currentTimeMillis() + 1,
                false,
                Optional.empty(),
                chatMessageType,
                Optional.empty(),
                new HashSet<>());
    }

    private static UserProfile userProfile(String id, String userName) {
        UserProfile userProfile = mock(UserProfile.class);
        when(userProfile.getId()).thenReturn(id);
        when(userProfile.getUserName()).thenReturn(userName);
        return userProfile;
    }
}

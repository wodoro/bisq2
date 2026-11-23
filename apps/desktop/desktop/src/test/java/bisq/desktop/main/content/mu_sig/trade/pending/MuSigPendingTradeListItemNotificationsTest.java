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

package bisq.desktop.main.content.mu_sig.trade.pending;

import bisq.chat.ChatMessageType;
import bisq.chat.ChatService;
import bisq.chat.mu_sig.open_trades.MuSigDisputeAgentType;
import bisq.chat.mu_sig.open_trades.MuSigOpenTradeChannel;
import bisq.chat.mu_sig.open_trades.MuSigOpenTradeMessage;
import bisq.chat.notifications.ChatNotificationService;
import bisq.chat.notifications.ChatNotificationsStore;
import bisq.common.observable.collection.ObservableSet;
import bisq.desktop.main.content.mu_sig.MuSigDesktopTestTrades;
import bisq.desktop.testutil.JavaFxToolkitExtension;
import bisq.network.NetworkService;
import bisq.network.identity.NetworkId;
import bisq.notifications.NotificationService;
import bisq.persistence.Persistence;
import bisq.persistence.PersistenceService;
import bisq.settings.SettingsService;
import bisq.trade.mu_sig.MuSigTrade;
import bisq.user.identity.UserIdentity;
import bisq.user.identity.UserIdentityService;
import bisq.user.profile.UserProfile;
import bisq.user.profile.UserProfileService;
import bisq.user.reputation.ReputationScore;
import bisq.user.reputation.ReputationService;
import javafx.application.Platform;
import javafx.beans.property.StringProperty;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.testfx.util.WaitForAsyncUtils;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

// The two counts of a trade row. The channel, its lines and the chat notification service are real.
@ExtendWith(JavaFxToolkitExtension.class)
class MuSigPendingTradeListItemNotificationsTest {
    private static final String MY_PROFILE_ID = "1".repeat(40);
    private static final String TRADE_ID = "5a6c1a0c-30e0-3c33-a8a5-d1d0e2a3a7a1";
    private static final String OTHER_TRADE_ID = "7b1d2e3f-40a1-4b52-9c63-e2f1a0b4c8d2";

    private final UserProfile me = profile(MY_PROFILE_ID, "Me");
    private final UserProfile peer = profile("2".repeat(40), "Peer");
    private final UserProfile mediator = profile("3".repeat(40), "Mediator");
    private final UserProfile arbitrator = profile("4".repeat(40), "Arbitrator");
    private final ObservableSet<MuSigOpenTradeChannel> channels = new ObservableSet<>();
    private MuSigOpenTradeChannel channel;
    private ChatNotificationService chatNotificationService;
    private MuSigPendingTradeListItem item;
    private int numMessages;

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
        ChatService chatService = mock(ChatService.class, RETURNS_DEEP_STUBS);
        when(chatService.getMuSigOpenTradeChannelService().getChannels()).thenReturn(channels);
        UserIdentityService userIdentityService = mock(UserIdentityService.class);
        when(userIdentityService.hasUserIdentities()).thenReturn(true);
        when(userIdentityService.isUserIdentityPresent(MY_PROFILE_ID)).thenReturn(true);
        UserProfileService userProfileService = mock(UserProfileService.class, RETURNS_DEEP_STUBS);
        when(userProfileService.getManagedUserProfile(any())).thenAnswer(invocation -> invocation.getArgument(0));
        chatNotificationService = new ChatNotificationService(persistenceService,
                networkService,
                chatService,
                mock(NotificationService.class),
                mock(SettingsService.class),
                userIdentityService,
                userProfileService);
        chatNotificationService.initialize();

        channel = addChannel(TRADE_ID);
    }

    @AfterEach
    void tearDown() {
        if (item != null) {
            item.dispose();
        }
        chatNotificationService.shutdown();
    }

    @Test
    void aRowBuiltWithUnreadLinesOfBothShowsTheLinesOfEach() {
        addLine(channel, peer);
        addLine(channel, mediator);
        addLine(channel, mediator);

        createItem();

        assertCounts("1", "2");
    }

    @Test
    void newLinesOfBothAreCountedForTheirSender() {
        createItem();

        addLine(channel, mediator);
        addLine(channel, peer);
        addLine(channel, peer);

        assertCounts("2", "1");
    }

    // The channel consumes its notifications one by one, each with an event
    @Test
    void aReadChannelLeavesNoCount() {
        addLine(channel, peer);
        addLine(channel, mediator);
        createItem();

        JavaFxToolkitExtension.runOnFxThread(() -> chatNotificationService.consume(channel));

        assertCounts("", "");
    }

    @Test
    void aChannelReadRightAfterItsLinesArrivedLeavesNoCount() {
        createItem();

        addLine(channel, peer);
        addLine(channel, mediator);
        addLine(channel, peer);
        chatNotificationService.consume(channel);

        assertCounts("", "");
    }

    @Test
    void aLineOfAnotherTradeIsNotCounted() {
        MuSigOpenTradeChannel otherChannel = addChannel(OTHER_TRADE_ID);
        createItem();

        addLine(otherChannel, peer);
        addLine(otherChannel, mediator);

        assertCounts("", "");
    }

    // The row has no column for the arbitrator
    @Test
    void aLineOfTheArbitratorIsCountedWithTheLinesOfThePeer() {
        createItem();

        addLine(channel, peer);
        addLine(channel, arbitrator);
        addLine(channel, mediator);

        assertCounts("2", "1");
    }

    // The row is updated on the JavaFX thread, also when the line comes from another thread
    @Test
    void theCountsChangeOnTheFxThread() {
        createItem();
        List<Boolean> changesOnFxThread = new ArrayList<>();
        item.getPeerNumNotificationsProperty().addListener((observable, oldValue, newValue) ->
                changesOnFxThread.add(Platform.isFxApplicationThread()));

        addLine(channel, peer);
        WaitForAsyncUtils.waitForFxEvents();

        assertThat(changesOnFxThread).containsExactly(true);
    }

    private void createItem() {
        MuSigTrade trade = MuSigDesktopTestTrades.takersTrade("offer-id");
        ReputationService reputationService = mock(ReputationService.class);
        when(reputationService.getReputationScore(any(UserProfile.class))).thenReturn(ReputationScore.NONE);
        UserProfileService userProfileService = mock(UserProfileService.class);
        when(userProfileService.getManagedUserProfile(any())).thenAnswer(invocation -> invocation.getArgument(0));
        JavaFxToolkitExtension.runOnFxThread(() -> item = new MuSigPendingTradeListItem(channel,
                trade,
                reputationService,
                chatNotificationService,
                userProfileService));
    }

    private void assertCounts(String peerCount, String mediatorCount) {
        WaitForAsyncUtils.waitForFxEvents();
        assertThat(List.of(text(item.getPeerNumNotificationsProperty()),
                text(item.getMediatorNumNotificationsProperty())))
                .as("counts of the peer and the mediator")
                .containsExactly(peerCount, mediatorCount);
    }

    // The badge shows nothing for null and for an empty text
    private static String text(StringProperty property) {
        return property.get() == null ? "" : property.get();
    }

    private MuSigOpenTradeChannel addChannel(String tradeId) {
        UserIdentity myUserIdentity = mock(UserIdentity.class);
        when(myUserIdentity.getId()).thenReturn(MY_PROFILE_ID);
        when(myUserIdentity.getUserProfile()).thenReturn(me);
        when(myUserIdentity.getUserName()).thenReturn("Me");
        MuSigOpenTradeChannel newChannel = MuSigOpenTradeChannel.create(tradeId,
                myUserIdentity,
                Set.of(peer),
                Optional.of(mediator),
                Optional.of(arbitrator),
                MuSigDisputeAgentType.MEDIATOR);
        channels.add(newChannel);
        return newChannel;
    }

    private void addLine(MuSigOpenTradeChannel channel, UserProfile sender) {
        NetworkId myNetworkId = mock(NetworkId.class);
        when(myNetworkId.getId()).thenReturn(MY_PROFILE_ID);
        channel.addChatMessage(new MuSigOpenTradeMessage(channel.getTradeId(),
                "message-" + numMessages++,
                channel.getId(),
                sender,
                MY_PROFILE_ID,
                myNetworkId,
                "Hello",
                Optional.empty(),
                System.currentTimeMillis(),
                false,
                Optional.empty(),
                Optional.empty(),
                ChatMessageType.TEXT,
                Optional.empty(),
                new HashSet<>()));
    }

    private static UserProfile profile(String id, String userName) {
        UserProfile userProfile = mock(UserProfile.class);
        when(userProfile.getId()).thenReturn(id);
        when(userProfile.getUserName()).thenReturn(userName);
        return userProfile;
    }
}

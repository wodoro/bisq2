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

package bisq.mu_sig;

import bisq.account.AccountService;
import bisq.bonded_roles.BondedRolesService;
import bisq.chat.ChatService;
import bisq.chat.mu_sig.open_trades.MuSigDisputeAgentType;
import bisq.chat.mu_sig.open_trades.MuSigOpenTradeChannel;
import bisq.chat.mu_sig.open_trades.MuSigOpenTradeChannelService;
import bisq.chat.priv.LeavePrivateChatManager;
import bisq.common.observable.collection.ObservableSet;
import bisq.contract.ContractService;
import bisq.identity.IdentityService;
import bisq.network.NetworkService;
import bisq.notifications.NotificationService;
import bisq.offer.OfferService;
import bisq.persistence.PersistenceService;
import bisq.security.SecurityService;
import bisq.settings.SettingsService;
import bisq.support.SupportService;
import bisq.trade.TradeService;
import bisq.trade.mu_sig.MuSigClosedTrade;
import bisq.trade.mu_sig.MuSigTrade;
import bisq.trade.mu_sig.MuSigTradeService;
import bisq.user.UserService;
import bisq.user.identity.UserIdentity;
import bisq.user.profile.UserProfile;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;

import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

// The trade history keeps the profiles of the closed trade, the peer's because it can leave the network after the trade
class MuSigServiceCloseTradeTest {
    private final MuSigTradeService muSigTradeService = mock(MuSigTradeService.class, RETURNS_DEEP_STUBS);
    private final LeavePrivateChatManager leavePrivateChatManager = mock(LeavePrivateChatManager.class);
    private final UserProfile myProfile = mock(UserProfile.class);
    private final UserProfile peerProfile = mock(UserProfile.class);
    private final MuSigOpenTradeChannel channel = mock(MuSigOpenTradeChannel.class);
    private final MuSigTrade trade = mock(MuSigTrade.class);
    private final TradeService tradeService = mock(TradeService.class, RETURNS_DEEP_STUBS);
    private final OfferService offerService = mock(OfferService.class, RETURNS_DEEP_STUBS);
    private final ObservableSet<MuSigOpenTradeChannel> channels = new ObservableSet<>();
    private final ObservableSet<MuSigClosedTrade> closedTrades = new ObservableSet<>();
    private final MuSigService service = createService();

    @Test
    void theCloseStoresTheProfilesOfBothSidesAndThenLeavesTheChannel() {
        when(muSigTradeService.closeTrade(trade, myProfile, peerProfile)).thenReturn(true);

        service.closeTrade(trade, channel);

        InOrder order = inOrder(muSigTradeService, leavePrivateChatManager);
        order.verify(muSigTradeService).closeTrade(trade, myProfile, peerProfile);
        order.verify(leavePrivateChatManager).leaveChannel(channel);
    }

    // A second close of a trade which an earlier close moved to the history does not leave its channel again
    @Test
    void aCloseOfATradeWhichIsNotOpenDoesNotLeaveTheChannelAgain() {
        when(muSigTradeService.closeTrade(trade, myProfile, peerProfile)).thenReturn(false);

        service.closeTrade(trade, channel);

        verify(muSigTradeService).closeTrade(trade, myProfile, peerProfile);
        verifyNoInteractions(leavePrivateChatManager);
    }

    // A close which stopped after the trade moved to the history leaves the trader's channel at the next start
    // (closed-trades.md rule 6a). The type of a trader's channel follows a mediation or an arbitration, so a channel
    // of the type MEDIATOR can be the trader's own
    @Test
    void theStartLeavesTheChannelsOfMyClosedTradesWhateverTheirDisputeAgentType() {
        MuSigOpenTradeChannel withoutAgent = channel("trade-1", "me", MuSigDisputeAgentType.NONE);
        MuSigOpenTradeChannel ofAMediation = channel("trade-2", "me", MuSigDisputeAgentType.MEDIATOR);
        closedTrade("trade-1", "me");
        closedTrade("trade-2", "me");

        service.leaveChannelsOfClosedTrades();

        verify(leavePrivateChatManager).leaveChannel(withoutAgent);
        verify(leavePrivateChatManager).leaveChannel(ofAMediation);
        assertThat(channels).isEmpty();
    }

    // The channel of a dispute agent has the agent's identity as its own, which is not the user profile of a closed
    // trade with that ID; the channel of an open trade and a channel without a closed trade are kept
    @Test
    void theStartKeepsTheChannelsWhichAreNotTheUsersChannelOfAClosedTrade() {
        MuSigOpenTradeChannel ofAnotherIdentity = channel("trade-1", "agent", MuSigDisputeAgentType.MEDIATOR);
        closedTrade("trade-1", "me");
        MuSigOpenTradeChannel ofAnOpenTrade = channel("trade-2", "me", MuSigDisputeAgentType.NONE);
        // A store written between the two steps of a close holds the trade as open and as closed
        closedTrade("trade-2", "me");
        when(muSigTradeService.findOpenTrade("trade-2")).thenReturn(Optional.of(trade));
        MuSigOpenTradeChannel ofAnUnknownTrade = channel("trade-3", "me", MuSigDisputeAgentType.NONE);

        service.leaveChannelsOfClosedTrades();

        verifyNoInteractions(leavePrivateChatManager);
        assertThat(channels).containsExactlyInAnyOrder(ofAnotherIdentity, ofAnOpenTrade, ofAnUnknownTrade);
    }

    // The first leave fails, whichever channel the set of channels gives first
    @Test
    void aFailedLeaveDoesNotStopTheLeaveOfTheNextChannel() {
        MuSigOpenTradeChannel first = channel("trade-1", "me", MuSigDisputeAgentType.NONE);
        MuSigOpenTradeChannel second = channel("trade-2", "me", MuSigDisputeAgentType.NONE);
        closedTrade("trade-1", "me");
        closedTrade("trade-2", "me");
        AtomicBoolean firstLeave = new AtomicBoolean(true);
        doAnswer(invocation -> {
            if (firstLeave.getAndSet(false)) {
                throw new IllegalStateException("failed in the test");
            }
            return channels.remove(invocation.<MuSigOpenTradeChannel>getArgument(0));
        }).when(leavePrivateChatManager).leaveChannel(any());

        service.leaveChannelsOfClosedTrades();

        verify(leavePrivateChatManager).leaveChannel(first);
        verify(leavePrivateChatManager).leaveChannel(second);
        assertThat(channels).hasSize(1);
    }

    // The activation runs again after a deactivation; a left channel is gone, so a second run leaves nothing
    @Test
    void aSecondRunLeavesNothing() {
        MuSigOpenTradeChannel orphan = channel("trade-1", "me", MuSigDisputeAgentType.NONE);
        closedTrade("trade-1", "me");

        service.leaveChannelsOfClosedTrades();
        service.leaveChannelsOfClosedTrades();

        verify(leavePrivateChatManager).leaveChannel(orphan);
        assertThat(channels).isEmpty();
    }

    // The closed trades are known once the trade service is initialized, which the activation waits for
    @Test
    void theActivationLeavesTheChannelsOfClosedTradesOnceTheTradeServiceIsInitialized() {
        MuSigOpenTradeChannel orphan = channel("trade-1", "me", MuSigDisputeAgentType.NONE);
        closedTrade("trade-1", "me");
        when(offerService.initializeMuSigOfferService()).thenReturn(CompletableFuture.completedFuture(true));
        when(tradeService.initializeMuSigTradeService()).thenReturn(CompletableFuture.completedFuture(false));

        assertThat(service.doActivate().join()).isFalse();
        verify(leavePrivateChatManager, never()).leaveChannel(any());

        when(tradeService.initializeMuSigTradeService()).thenReturn(CompletableFuture.completedFuture(true));

        assertThat(service.doActivate().join()).isTrue();
        verify(leavePrivateChatManager).leaveChannel(orphan);
    }

    private MuSigOpenTradeChannel channel(String tradeId, String myUserProfileId, MuSigDisputeAgentType type) {
        MuSigOpenTradeChannel channel = mock(MuSigOpenTradeChannel.class, RETURNS_DEEP_STUBS);
        when(channel.getTradeId()).thenReturn(tradeId);
        when(channel.getMyUserIdentity().getUserProfile().getId()).thenReturn(myUserProfileId);
        when(channel.getDisputeAgentType()).thenReturn(type);
        channels.add(channel);
        return channel;
    }

    private void closedTrade(String tradeId, String myUserProfileId) {
        MuSigClosedTrade closedTrade = mock(MuSigClosedTrade.class, RETURNS_DEEP_STUBS);
        when(closedTrade.getTradeId()).thenReturn(tradeId);
        when(closedTrade.getMyUserProfile().getId()).thenReturn(myUserProfileId);
        closedTrades.add(closedTrade);
    }

    private MuSigService createService() {
        when(tradeService.getMuSigTradeService()).thenReturn(muSigTradeService);
        when(muSigTradeService.getClosedTrades()).thenReturn(closedTrades);
        when(muSigTradeService.findOpenTrade(any())).thenReturn(Optional.empty());
        MuSigOpenTradeChannelService muSigOpenTradeChannelService = mock(MuSigOpenTradeChannelService.class);
        when(muSigOpenTradeChannelService.getChannels()).thenReturn(channels);
        // As the channel service does: a leave removes the channel
        doAnswer(invocation -> channels.remove(invocation.<MuSigOpenTradeChannel>getArgument(0)))
                .when(leavePrivateChatManager).leaveChannel(any());
        ChatService chatService = mock(ChatService.class, RETURNS_DEEP_STUBS);
        when(chatService.getLeavePrivateChatManager()).thenReturn(leavePrivateChatManager);
        when(chatService.getMuSigOpenTradeChannelService()).thenReturn(muSigOpenTradeChannelService);
        MuSigService service = spy(new MuSigService(mock(PersistenceService.class),
                mock(SecurityService.class),
                mock(NetworkService.class),
                mock(IdentityService.class),
                mock(BondedRolesService.class, RETURNS_DEEP_STUBS),
                mock(AccountService.class),
                offerService,
                mock(ContractService.class),
                mock(UserService.class, RETURNS_DEEP_STUBS),
                chatService,
                mock(SettingsService.class),
                mock(SupportService.class),
                mock(NotificationService.class),
                tradeService));
        doReturn(true).when(service).isActivated();
        UserIdentity myUserIdentity = mock(UserIdentity.class);
        when(myUserIdentity.getUserProfile()).thenReturn(myProfile);
        when(channel.getMyUserIdentity()).thenReturn(myUserIdentity);
        when(channel.getPeer()).thenReturn(peerProfile);
        return service;
    }
}

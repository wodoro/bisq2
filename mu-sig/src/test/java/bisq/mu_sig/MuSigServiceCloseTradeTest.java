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
import bisq.chat.mu_sig.open_trades.MuSigOpenTradeChannel;
import bisq.chat.priv.LeavePrivateChatManager;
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
import bisq.trade.mu_sig.MuSigTrade;
import bisq.trade.mu_sig.MuSigTradeService;
import bisq.user.UserService;
import bisq.user.identity.UserIdentity;
import bisq.user.profile.UserProfile;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;

import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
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

    private MuSigService createService() {
        TradeService tradeService = mock(TradeService.class, RETURNS_DEEP_STUBS);
        when(tradeService.getMuSigTradeService()).thenReturn(muSigTradeService);
        ChatService chatService = mock(ChatService.class, RETURNS_DEEP_STUBS);
        when(chatService.getLeavePrivateChatManager()).thenReturn(leavePrivateChatManager);
        MuSigService service = spy(new MuSigService(mock(PersistenceService.class),
                mock(SecurityService.class),
                mock(NetworkService.class),
                mock(IdentityService.class),
                mock(BondedRolesService.class, RETURNS_DEEP_STUBS),
                mock(AccountService.class),
                mock(OfferService.class, RETURNS_DEEP_STUBS),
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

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

package bisq.trade.mu_sig.messages.network.handler.maker;

import bisq.contract.mu_sig.MuSigContract;
import bisq.trade.ServiceProvider;
import bisq.trade.exceptions.TradeProtocolException;
import bisq.trade.exceptions.TradeProtocolFailure;
import bisq.trade.mu_sig.MuSigTrade;
import bisq.trade.mu_sig.messages.network.SetupTradeMessage_A;
import bisq.trade.mu_sig.protocol.MuSigProtocol;
import bisq.trade.protobuf.MusigGrpc;
import bisq.user.identity.UserIdentity;
import bisq.user.profile.UserProfile;
import org.junit.jupiter.api.Test;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class SetupTradeMessage_A_HandlerTest {
    @Test
    void verifyRejectsTakeOfferRequestFromIgnoredTaker() {
        String takersProfileId = "takersProfileId";
        ServiceProvider serviceProvider = mock(ServiceProvider.class, RETURNS_DEEP_STUBS);
        when(serviceProvider.getUserService().getUserProfileService().isChatUserIgnored(takersProfileId))
                .thenReturn(true);

        SetupTradeMessage_A message = mock(SetupTradeMessage_A.class, RETURNS_DEEP_STUBS);
        when(message.getSender().getId()).thenReturn(takersProfileId);
        when(message.getProtocolVersion()).thenReturn(MuSigProtocol.VERSION);
        MuSigTrade trade = mock(MuSigTrade.class, RETURNS_DEEP_STUBS);
        when(trade.getContract().getTradeProtocolVersion()).thenReturn(MuSigProtocol.VERSION);

        SetupTradeMessage_A_Handler handler = new SetupTradeMessage_A_Handler(serviceProvider, trade);

        TradeProtocolException exception =
                assertThrows(TradeProtocolException.class, () -> handler.verify(message));
        // The rejection reason sent to the taker must not disclose that they have been ignored
        assertEquals(TradeProtocolFailure.OFFER_NOT_AVAILABLE, exception.getTradeProtocolFailure());
        assertFalse(exception.getMessage().toLowerCase().contains("ignor"));
    }

    // bisq-musig ADR-0008 D2: a contract without valid deposit amounts fails before musigd creates keys.
    @Test
    void refusedDepositsFailBeforeMusigdCreatesKeys() {
        ServiceProvider serviceProvider = mock(ServiceProvider.class, RETURNS_DEEP_STUBS);
        MusigGrpc.MusigBlockingStub blockingStub = mock(MusigGrpc.MusigBlockingStub.class);
        when(serviceProvider.getMuSigTradeService().getMusigBlockingStub()).thenReturn(blockingStub);
        MuSigContract contract = mock(MuSigContract.class);
        when(contract.getSecurityDeposits()).thenThrow(new IllegalArgumentException("refused deposit"));
        MuSigTrade trade = mock(MuSigTrade.class, RETURNS_DEEP_STUBS);
        when(trade.getContract()).thenReturn(contract);
        SetupTradeMessage_A message = mock(SetupTradeMessage_A.class, RETURNS_DEEP_STUBS);
        when(serviceProvider.getUserService().getUserIdentityService().findUserIdentity(any()))
                .thenReturn(Optional.of(mock(UserIdentity.class)));
        when(serviceProvider.getUserService().getUserProfileService().findUserProfile(any()))
                .thenReturn(Optional.of(mock(UserProfile.class)));

        SetupTradeMessage_A_Handler handler = new SetupTradeMessage_A_Handler(serviceProvider, trade);

        assertThrows(IllegalArgumentException.class, () -> handler.process(message));
        verify(blockingStub, never()).initTrade(any());
    }
}

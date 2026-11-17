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

package bisq.trade.mu_sig.messages.network.handler.taker;

import bisq.offer.Direction;
import bisq.trade.ServiceProvider;
import bisq.trade.mu_sig.MuSigTestTrades;
import bisq.trade.mu_sig.MuSigTrade;
import bisq.trade.mu_sig.MuSigTradeService;
import bisq.trade.mu_sig.messages.network.SetupTradeMessage_B;
import bisq.trade.mu_sig.messages.network.SetupTradeMessage_D;
import bisq.trade.mu_sig.messages.network.handler.buyer_as_taker.SetupTradeMessage_B_Handler;
import bisq.trade.mu_sig.messages.network.handler.buyer_as_taker.SetupTradeMessage_D_Handler;
import bisq.trade.mu_sig.messages.network.mu_sig_data.PartialSignatures;
import bisq.trade.mu_sig.protocol.MuSigProtocol;
import org.junit.jupiter.api.Test;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

// INV-0007-09: the taker refuses the maker's setup messages of another MuSigProtocol.VERSION before
// it reads them any further or calls musigd.
class TakerSetupMessageVersionTest {
    @Test
    void setupMessageBOfAnotherProtocolVersionIsRefused() {
        ServiceProvider serviceProvider = mock(ServiceProvider.class);
        when(serviceProvider.getMuSigTradeService()).thenReturn(mock(MuSigTradeService.class));
        MuSigTrade trade = MuSigTestTrades.createTrade(1_000_000, 0.25, Direction.SELL, false);
        SetupTradeMessage_B_Handler handler = new SetupTradeMessage_B_Handler(serviceProvider, trade);

        for (String version : new String[]{"1.0.0", MuSigProtocol.VERSION + "-other", ""}) {
            SetupTradeMessage_B message = mock(SetupTradeMessage_B.class);
            when(message.getProtocolVersion()).thenReturn(version);
            assertThatThrownBy(() -> handler.verify(message))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("another MuSig protocol version");
            verify(message, atLeastOnce()).getProtocolVersion();
            verifyNoMoreInteractions(message);
        }
    }

    // The current version passes the check, and the handler goes on to read the rest of the message.
    @Test
    void setupMessageBOfTheCurrentProtocolVersionPassesTheVersionCheck() {
        ServiceProvider serviceProvider = mock(ServiceProvider.class);
        when(serviceProvider.getMuSigTradeService()).thenReturn(mock(MuSigTradeService.class));
        MuSigTrade trade = MuSigTestTrades.createTrade(1_000_000, 0.25, Direction.SELL, false);
        SetupTradeMessage_B_Handler handler = new SetupTradeMessage_B_Handler(serviceProvider, trade);
        SetupTradeMessage_B message = mock(SetupTradeMessage_B.class);
        when(message.getProtocolVersion()).thenReturn(MuSigProtocol.VERSION);

        Throwable thrown = catchThrowable(() -> handler.verify(message));

        assertThat(thrown == null ? "" : String.valueOf(thrown.getMessage()))
                .doesNotContain("another MuSig protocol version");
        verify(message, atLeastOnce()).getProtocolVersion();
        verify(message, atLeastOnce()).getContractSignatureData();
    }

    @Test
    void setupMessageDOfAnotherProtocolVersionIsRefused() {
        ServiceProvider serviceProvider = mock(ServiceProvider.class);
        when(serviceProvider.getMuSigTradeService()).thenReturn(mock(MuSigTradeService.class));
        MuSigTrade trade = MuSigTestTrades.createTrade(1_000_000, 0.25, Direction.SELL, false);
        // The base type gives this package access to verify; the concrete handler runs it first.
        BaseSetupTradeMessage_D_Handler handler = new SetupTradeMessage_D_Handler(serviceProvider, trade);

        SetupTradeMessage_D message = mock(SetupTradeMessage_D.class);
        when(message.getProtocolVersion()).thenReturn("1.0.0");
        assertThatThrownBy(() -> handler.verify(message))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("another MuSig protocol version");
        verify(message, atLeastOnce()).getProtocolVersion();
        verifyNoMoreInteractions(message);
    }

    // The current version passes the version check and the rest of verify for a well-formed message.
    @Test
    void setupMessageDOfTheCurrentProtocolVersionIsAccepted() {
        ServiceProvider serviceProvider = mock(ServiceProvider.class);
        when(serviceProvider.getMuSigTradeService()).thenReturn(mock(MuSigTradeService.class));
        MuSigTrade trade = MuSigTestTrades.createTrade(1_000_000, 0.25, Direction.SELL, false);
        BaseSetupTradeMessage_D_Handler handler = new SetupTradeMessage_D_Handler(serviceProvider, trade);

        SetupTradeMessage_D message = mock(SetupTradeMessage_D.class);
        when(message.getProtocolVersion()).thenReturn(MuSigProtocol.VERSION);
        // The buyer's handler also needs the seller's unredacted SwapTx signature.
        PartialSignatures partialSignatures = mock(PartialSignatures.class);
        when(partialSignatures.getSwapTxInputPartialSignature()).thenReturn(Optional.of(new byte[32]));
        when(message.getPartialSignatures()).thenReturn(partialSignatures);
        assertThatCode(() -> handler.verify(message)).doesNotThrowAnyException();
    }
}

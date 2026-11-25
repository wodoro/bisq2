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
import bisq.trade.exceptions.TradeProtocolException;
import bisq.trade.exceptions.TradeProtocolFailure;
import bisq.trade.mu_sig.MuSigTestTrades;
import bisq.trade.mu_sig.MuSigTrade;
import bisq.trade.mu_sig.MuSigTradeService;
import bisq.trade.mu_sig.messages.network.SetupTradeMessage_B;
import bisq.trade.mu_sig.messages.network.SetupTradeMessage_D;
import bisq.trade.mu_sig.messages.network.handler.buyer_as_taker.SetupTradeMessage_B_Handler;
import bisq.trade.mu_sig.messages.network.handler.buyer_as_taker.SetupTradeMessage_D_Handler;
import bisq.trade.mu_sig.messages.network.mu_sig_data.PartialSignatures;
import bisq.trade.mu_sig.protocol.MuSigProtocol;
import org.assertj.core.api.ThrowableAssert;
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

    // The contract pins the version, and the trade is before the commit point, so message B needs both
    @Test
    void setupMessageBIsCheckedAgainstThePinnedVersion() throws Exception {
        ServiceProvider serviceProvider = mock(ServiceProvider.class);
        when(serviceProvider.getMuSigTradeService()).thenReturn(mock(MuSigTradeService.class));
        SetupTradeMessage_B_Handler handler = new SetupTradeMessage_B_Handler(serviceProvider,
                tradeWithPinnedVersion("1.9.0"));
        SetupTradeMessage_B pinned = mock(SetupTradeMessage_B.class);
        when(pinned.getProtocolVersion()).thenReturn("1.9.0");
        SetupTradeMessage_B running = mock(SetupTradeMessage_B.class);
        when(running.getProtocolVersion()).thenReturn(MuSigProtocol.VERSION);

        assertRefusedByTheBuild(() -> handler.verify(pinned));
        assertVersionRefused(() -> handler.verify(running));

        for (SetupTradeMessage_B message : new SetupTradeMessage_B[]{pinned, running}) {
            verify(message, atLeastOnce()).getProtocolVersion();
            verifyNoMoreInteractions(message);
        }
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

    // INV-0008-14: the contract pins the version. A committed trade takes the pinned one, not the one of the running
    // build, and a trade before the commit point needs both
    @Test
    void setupMessageDIsCheckedAgainstThePinnedVersion() throws Exception {
        ServiceProvider serviceProvider = mock(ServiceProvider.class);
        when(serviceProvider.getMuSigTradeService()).thenReturn(mock(MuSigTradeService.class));
        MuSigTrade trade = tradeWithPinnedVersion("1.9.0");
        BaseSetupTradeMessage_D_Handler handler = new SetupTradeMessage_D_Handler(serviceProvider, trade);
        SetupTradeMessage_D pinned = mock(SetupTradeMessage_D.class);
        when(pinned.getProtocolVersion()).thenReturn("1.9.0");
        when(pinned.getPartialSignatures()).thenReturn(sellersSignatures(true));
        SetupTradeMessage_D running = mock(SetupTradeMessage_D.class);
        when(running.getProtocolVersion()).thenReturn(MuSigProtocol.VERSION);
        when(running.getPartialSignatures()).thenReturn(sellersSignatures(true));

        assertRefusedByTheBuild(() -> handler.verify(pinned));
        assertVersionRefused(() -> handler.verify(running));

        trade.markDepositSigningStarted(1);

        assertThatCode(() -> handler.verify(pinned)).doesNotThrowAnyException();
        assertVersionRefused(() -> handler.verify(running));
    }

    private static void assertVersionRefused(ThrowableAssert.ThrowingCallable verify) {
        assertThatThrownBy(verify)
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("another MuSig protocol version");
    }

    // The trade is ended by the update of the own app, not by the peer
    private static void assertRefusedByTheBuild(ThrowableAssert.ThrowingCallable verify) {
        assertThatThrownBy(verify)
                .isInstanceOfSatisfying(TradeProtocolException.class, e -> assertThat(e.getTradeProtocolFailure())
                        .isEqualTo(TradeProtocolFailure.PROTOCOL_VERSION_MISMATCH))
                .hasMessageContaining("another MuSig protocol version");
    }

    private static MuSigTrade tradeWithPinnedVersion(String version) throws Exception {
        bisq.trade.protobuf.Trade.Builder builder =
                MuSigTestTrades.createTrade(1_000_000, 0.25, Direction.SELL, false).toProto(false).toBuilder();
        builder.getContractBuilder().getOfferBuilder().setTradeProtocolVersion(version);
        builder.getContractBuilder().getTwoPartyContractBuilder().getMuSigContractBuilder()
                .setTradeProtocolVersion(version);
        return MuSigTrade.fromProto(builder.build());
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

    // The buyer refuses the seller's signatures without the Swap Tx outputs hash at receipt (wire incompatibility 1
    // of a v2.1.x seller), before its daemon is called or anything is stored
    @Test
    void setupMessageDWithoutTheSellersOutputsHashIsRefused() throws Exception {
        ServiceProvider serviceProvider = mock(ServiceProvider.class);
        when(serviceProvider.getMuSigTradeService()).thenReturn(mock(MuSigTradeService.class));
        MuSigTrade trade = MuSigTestTrades.createTrade(1_000_000, 0.25, Direction.SELL, false);
        BaseSetupTradeMessage_D_Handler handler = new SetupTradeMessage_D_Handler(serviceProvider, trade);
        SetupTradeMessage_D message = mock(SetupTradeMessage_D.class);
        when(message.getProtocolVersion()).thenReturn(MuSigProtocol.VERSION);

        when(message.getPartialSignatures()).thenReturn(sellersSignatures(false));
        assertThatThrownBy(() -> handler.verify(message))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("swapTxOutputsHash");

        when(message.getPartialSignatures()).thenReturn(sellersSignatures(true));
        assertThatCode(() -> handler.verify(message)).doesNotThrowAnyException();
    }

    // The seller's signatures as they arrive: valid scalars, with or without the Swap Tx outputs hash
    private static PartialSignatures sellersSignatures(boolean withOutputsHash) throws Exception {
        com.google.protobuf.ByteString scalar = com.google.protobuf.ByteString.copyFrom(new byte[]{
                1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1});
        com.google.protobuf.ByteString hash = com.google.protobuf.ByteString.copyFrom(new byte[32]);
        bisq.trade.protobuf.PartialSignatures.Builder builder = bisq.trade.protobuf.PartialSignatures.newBuilder()
                .setPeersWarningTxBuyerInputPartialSignature(scalar)
                .setPeersWarningTxSellerInputPartialSignature(scalar)
                .setPeersRedirectTxInputPartialSignature(scalar)
                .setPeersClaimTxInputPartialSignature(scalar)
                .setSwapTxInputPartialSignature(scalar)
                .setSwapTxInputSighash(hash);
        if (withOutputsHash) {
            builder.setSwapTxOutputsHash(hash);
        }
        return PartialSignatures.fromProto(builder.build());
    }
}

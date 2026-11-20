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

package bisq.trade.mu_sig.events.buyer;

import bisq.offer.Direction;
import bisq.trade.ServiceProvider;
import bisq.trade.mu_sig.MuSigTestTrades;
import bisq.trade.mu_sig.MuSigTrade;
import bisq.trade.mu_sig.MuSigTradeService;
import bisq.trade.mu_sig.messages.grpc.ContractualTxIds;
import bisq.trade.mu_sig.messages.grpc.PartialSignaturesMessage;
import bisq.trade.protobuf.MusigGrpc;
import bisq.trade.protobuf.PartialSignaturesRequest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class PaymentInitiatedEventHandlerTest {
    private static final ContractualTxIds SETUP_TX_IDS = new ContractualTxIds("deposit", "buyers-warning",
            "sellers-warning", "buyers-redirect", "sellers-redirect");
    private static final byte[] SWAP_SIGNATURE = filled(32, 9);

    private MusigGrpc.MusigBlockingStub blockingStub;
    private MuSigTrade trade;
    private PaymentInitiatedEventHandler handler;

    @BeforeEach
    void setUp() {
        ServiceProvider serviceProvider = mock(ServiceProvider.class);
        MuSigTradeService tradeService = mock(MuSigTradeService.class);
        blockingStub = mock(MusigGrpc.MusigBlockingStub.class);
        when(serviceProvider.getMuSigTradeService()).thenReturn(tradeService);
        when(tradeService.getMusigBlockingStub()).thenReturn(blockingStub);
        // The buyer as taker
        trade = MuSigTestTrades.createTrade(1_000_000, 0.25, Direction.SELL, false);
        trade.getMyself().setMyPartialSignaturesMessage(signatures(Optional.empty(), Optional.of(SETUP_TX_IDS)));
        handler = new PaymentInitiatedEventHandler(serviceProvider, trade);
    }

    // BT-58: musigd sends the contractual txids only with the setup answer, so the release answer must not drop them
    @Test
    void givenReleaseAnswerWithoutTxIds_whenCommitted_thenTheSetupTxIdsAreKept() {
        when(blockingStub.getPartialSignatures(any(PartialSignaturesRequest.class)))
                .thenReturn(signatures(Optional.of(SWAP_SIGNATURE), Optional.empty()).toProto(false));

        handler.process(new PaymentInitiatedEvent());
        handler.commit();

        PartialSignaturesMessage stored = trade.getMyself().getMyPartialSignaturesMessage().orElseThrow();
        assertThat(stored.getContractualTxIds()).contains(SETUP_TX_IDS);
        assertThat(stored.getSwapTxInputPartialSignature()).hasValueSatisfying(signature ->
                assertThat(signature).isEqualTo(SWAP_SIGNATURE));
    }

    @Test
    void givenReleaseAnswerWithTxIds_whenCommitted_thenItIsStoredAsAnswered() {
        PartialSignaturesMessage answer = signatures(Optional.of(SWAP_SIGNATURE), Optional.of(SETUP_TX_IDS));
        when(blockingStub.getPartialSignatures(any(PartialSignaturesRequest.class))).thenReturn(answer.toProto(false));

        handler.process(new PaymentInitiatedEvent());
        handler.commit();

        assertThat(trade.getMyself().getMyPartialSignaturesMessage()).contains(answer);
    }

    private static PartialSignaturesMessage signatures(Optional<byte[]> swapSignature,
                                                       Optional<ContractualTxIds> txIds) {
        return new PartialSignaturesMessage(filled(32, 1), filled(32, 2), filled(32, 3), filled(32, 4),
                swapSignature, Optional.empty(), Optional.empty(), txIds);
    }

    private static byte[] filled(int length, int value) {
        byte[] bytes = new byte[length];
        java.util.Arrays.fill(bytes, (byte) value);
        return bytes;
    }
}

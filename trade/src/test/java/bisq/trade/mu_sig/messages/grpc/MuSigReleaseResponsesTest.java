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

package bisq.trade.mu_sig.messages.grpc;

import bisq.common.proto.UnresolvableProtobufException;
import bisq.trade.mu_sig.messages.network.mu_sig_data.SwapTxSignature;
import com.google.protobuf.ByteString;
import org.junit.jupiter.api.Test;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

// The release responses of musigd at bisq-musig e158655: optional key shares, no Swap Tx in SignSwapTx (BI-19), and
// the Swap Tx or Penalty Tx of a CloseTrade (BI-18).
class MuSigReleaseResponsesTest {
    @Test
    void aSignSwapTxResponseWithoutAKeyShareIsKeptAndCannotBecomeMessageF() throws UnresolvableProtobufException {
        SwapTxSignatureResponse response = SwapTxSignatureResponse.fromProto(
                bisq.trade.protobuf.SwapTxSignatureResponse.getDefaultInstance());

        assertThat(response.getPeerOutputPrvKeyShare()).isEmpty();
        assertThat(SwapTxSignatureResponse.fromProto(response.toProto(false))).isEqualTo(response);
        assertThatThrownBy(() -> SwapTxSignature.from(response)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void aReleasedKeyShareBecomesMessageF() throws UnresolvableProtobufException {
        byte[] share = new byte[32];
        share[31] = 1;
        SwapTxSignatureResponse response = SwapTxSignatureResponse.fromProto(
                bisq.trade.protobuf.SwapTxSignatureResponse.newBuilder()
                        .setPeerOutputPrvKeyShare(ByteString.copyFrom(share)).build());

        assertThat(SwapTxSignature.from(response).getPeerOutputPrvKeyShare()).isEqualTo(share);
    }

    // A persisted response of a build before field 1 was reserved still reads; the old Swap Tx bytes are dropped.
    @Test
    void aStoredResponseWithTheRemovedSwapTxFieldStillReads() throws Exception {
        byte[] share = new byte[32];
        share[0] = 9;
        byte[] legacy = ByteString.copyFrom(new byte[]{0x0a, 0x02, 0x01, 0x02}) // field 1, 2 bytes
                .concat(bisq.trade.protobuf.SwapTxSignatureResponse.newBuilder()
                        .setPeerOutputPrvKeyShare(ByteString.copyFrom(share)).build().toByteString())
                .toByteArray();

        SwapTxSignatureResponse response = SwapTxSignatureResponse.fromProto(
                bisq.trade.protobuf.SwapTxSignatureResponse.parseFrom(legacy));

        assertThat(response.getPeerOutputPrvKeyShare()).hasValueSatisfying(value -> assertThat(value).isEqualTo(share));
    }

    // A caller which changes a returned array must not change the stored key share or transaction
    @Test
    void theGettersReturnCopies() {
        CloseTradeResponse closeResponse = new CloseTradeResponse(Optional.of(new byte[]{1}), Optional.of(new byte[]{2}),
                Optional.of(new byte[]{3}));
        SwapTxSignatureResponse swapResponse = new SwapTxSignatureResponse(Optional.of(new byte[]{4}));

        closeResponse.getPeerOutputPrvKeyShare().orElseThrow()[0] = 9;
        closeResponse.getSwapTx().orElseThrow()[0] = 9;
        closeResponse.getPenaltyTx().orElseThrow()[0] = 9;
        swapResponse.getPeerOutputPrvKeyShare().orElseThrow()[0] = 9;

        assertThat(closeResponse.getPeerOutputPrvKeyShare().orElseThrow()).containsExactly(1);
        assertThat(closeResponse.getSwapTx().orElseThrow()).containsExactly(2);
        assertThat(closeResponse.getPenaltyTx().orElseThrow()).containsExactly(3);
        assertThat(swapResponse.getPeerOutputPrvKeyShare().orElseThrow()).containsExactly(4);
    }

    @Test
    void everyCloseTradeResultSurvivesTheRoundTrip() throws UnresolvableProtobufException {
        CloseTradeResponse cooperative = new CloseTradeResponse(Optional.of(new byte[]{1}), Optional.empty(), Optional.of(new byte[]{3}));
        CloseTradeResponse sellersForcedClose = new CloseTradeResponse(Optional.of(new byte[]{1}), Optional.of(new byte[]{2}), Optional.empty());
        CloseTradeResponse nothing = new CloseTradeResponse(Optional.empty(), Optional.empty(), Optional.empty());

        for (CloseTradeResponse response : new CloseTradeResponse[]{cooperative, sellersForcedClose, nothing}) {
            assertThat(CloseTradeResponse.fromProto(response.toProto(false))).isEqualTo(response);
        }
        assertThat(CloseTradeResponse.fromProto(nothing.toProto(false)).getPeerOutputPrvKeyShare()).isEmpty();
    }
}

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

package bisq.trade.mu_sig.messages.network.mu_sig_data;

import bisq.common.encoding.Hex;
import bisq.common.proto.UnresolvableProtobufException;
import bisq.trade.mu_sig.messages.grpc.PartialSignaturesMessage;
import com.google.protobuf.ByteString;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

// musigd refuses the seller's partial signatures without swapTxOutputsHash (REQUIRE_SWAP_TX_OUTPUTS_HASH), so the hash
// must reach the buyer's daemon on every path: the message, its completion, persistence and the request.
class PartialSignaturesTest {
    private static final byte[] OUTPUTS_HASH = filled(32, 3);

    @Test
    void theOutputsHashSurvivesCompletionPersistenceAndTheRequest() throws UnresolvableProtobufException {
        PartialSignaturesMessage daemonAnswer = PartialSignaturesMessage.fromProto(sellersDaemonAnswer());

        PartialSignatures withoutSwapTxSignature = PartialSignatures.fromProto(PartialSignatures.from(daemonAnswer, false)
                .toProto(false).toBuilder().clearSwapTxInputPartialSignature().build());

        PartialSignatures completed = PartialSignatures.toUnRedacted(withoutSwapTxSignature, filled(32, 1));
        PartialSignatures restored = PartialSignatures.fromProto(completed.toProto(false));
        assertThat(restored).isEqualTo(completed);
        assertThat(restored.getSwapTxOutputsHash()).hasValueSatisfying(hash -> assertThat(hash).isEqualTo(OUTPUTS_HASH));

        bisq.trade.protobuf.PartialSignaturesMessage request = PartialSignaturesMessage.from(restored).toProto(false);
        assertThat(request.hasSwapTxOutputsHash()).isTrue();
        assertThat(request.getSwapTxOutputsHash().toByteArray()).isEqualTo(OUTPUTS_HASH);
    }

    // The buyer's messages C and D. musigd adds the seller's sighash to the buyer's answer once the buyer signed, and a
    // repeated message D must equal the first one
    @Test
    void theRedactedSignaturesCarryNoSwapTxField() throws UnresolvableProtobufException {
        PartialSignatures redacted = PartialSignatures.from(PartialSignaturesMessage.fromProto(sellersDaemonAnswer()), true);

        assertThat(redacted.getSwapTxInputPartialSignature()).isEmpty();
        assertThat(redacted.getSwapTxInputSighash()).isEmpty();
        assertThat(redacted.getSwapTxOutputsHash()).isEmpty();
        assertThat(redacted.getPeersClaimTxInputPartialSignature()).isEqualTo(filled(32, 1));
    }

    @Test
    void theBuyersSignaturesCarryNoOutputsHash() throws UnresolvableProtobufException {
        PartialSignatures buyers = PartialSignatures.from(PartialSignaturesMessage.fromProto(
                sellersDaemonAnswer().toBuilder().clearSwapTxOutputsHash().clearSwapTxInputSighash().build()), false);

        assertThat(buyers.getSwapTxOutputsHash()).isEqualTo(Optional.empty());
        assertThat(PartialSignatures.fromProto(buyers.toProto(false)).getSwapTxOutputsHash()).isEmpty();
    }

    // The buyer's own signatures after it signed (message E) carry the sighash alone, so the rule is no part of verify()
    @Test
    void onlyTheSellersSignaturesMustCarrySighashAndOutputsHash() throws UnresolvableProtobufException {
        PartialSignatures sellers = PartialSignatures.from(PartialSignaturesMessage.fromProto(sellersDaemonAnswer()), false);
        PartialSignatures buyersAfterSigning = PartialSignatures.from(PartialSignaturesMessage.fromProto(
                sellersDaemonAnswer().toBuilder().clearSwapTxOutputsHash().build()), false);
        PartialSignatures withoutSighash = PartialSignatures.from(PartialSignaturesMessage.fromProto(
                sellersDaemonAnswer().toBuilder().clearSwapTxInputSighash().build()), false);

        sellers.verifySellersSwapTxHashes();
        assertThatThrownBy(buyersAfterSigning::verifySellersSwapTxHashes)
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("swapTxOutputsHash");
        assertThatThrownBy(withoutSighash::verifySellersSwapTxHashes)
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("swapTxInputSighash");
    }

    // Log statements and exceptions can print messages C and D, which hold these signatures and, from the seller, the
    // Swap Tx fields. The class has no toString of its own; this keeps a later one from printing them
    @Test
    void theSignaturesAndTheSwapTxFieldsAreNotPrinted() throws UnresolvableProtobufException {
        List<byte[]> values = List.of(filled(32, 0x11), filled(32, 0x12), filled(32, 0x13), filled(32, 0x14),
                filled(32, 0x15), filled(32, 0x16), filled(32, 0x17));
        PartialSignatures partialSignatures = PartialSignatures.from(PartialSignaturesMessage.fromProto(
                bisq.trade.protobuf.PartialSignaturesMessage.newBuilder()
                        .setPeersWarningTxBuyerInputPartialSignature(ByteString.copyFrom(values.get(0)))
                        .setPeersWarningTxSellerInputPartialSignature(ByteString.copyFrom(values.get(1)))
                        .setPeersRedirectTxInputPartialSignature(ByteString.copyFrom(values.get(2)))
                        .setPeersClaimTxInputPartialSignature(ByteString.copyFrom(values.get(3)))
                        .setSwapTxInputPartialSignature(ByteString.copyFrom(values.get(4)))
                        .setSwapTxInputSighash(ByteString.copyFrom(values.get(5)))
                        .setSwapTxOutputsHash(ByteString.copyFrom(values.get(6)))
                        .build()), false);

        String text = partialSignatures.toString();
        for (byte[] value : values) {
            String decimal = Arrays.toString(value);
            assertThat(text)
                    .doesNotContainIgnoringCase(Hex.encode(value))
                    .doesNotContain(decimal.substring(1, decimal.length() - 1));
        }
    }

    static bisq.trade.protobuf.PartialSignaturesMessage sellersDaemonAnswer() {
        return bisq.trade.protobuf.PartialSignaturesMessage.newBuilder()
                .setPeersWarningTxBuyerInputPartialSignature(ByteString.copyFrom(filled(32, 1)))
                .setPeersWarningTxSellerInputPartialSignature(ByteString.copyFrom(filled(32, 1)))
                .setPeersRedirectTxInputPartialSignature(ByteString.copyFrom(filled(32, 1)))
                .setPeersClaimTxInputPartialSignature(ByteString.copyFrom(filled(32, 1)))
                .setSwapTxInputPartialSignature(ByteString.copyFrom(filled(32, 1)))
                .setSwapTxInputSighash(ByteString.copyFrom(filled(32, 2)))
                .setSwapTxOutputsHash(ByteString.copyFrom(OUTPUTS_HASH))
                .build();
    }

    static byte[] filled(int length, int value) {
        byte[] bytes = new byte[length];
        java.util.Arrays.fill(bytes, (byte) value);
        return bytes;
    }
}

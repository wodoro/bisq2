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

import bisq.common.proto.NetworkProto;
import bisq.common.proto.UnresolvableProtobufException;
import bisq.common.util.OptionalUtils;
import bisq.trade.mu_sig.messages.grpc.PartialSignaturesMessage;
import com.google.protobuf.ByteString;
import lombok.Getter;

import java.util.Arrays;
import java.util.Optional;

import static com.google.common.base.Preconditions.checkArgument;

@Getter
public final class PartialSignatures implements NetworkProto {
    /**
     * @param redactSwapTxFields For the buyer's messages C and D. The Swap Tx signature must not go out before the
     *                           payment, and sighash and outputs hash are the seller's. musigd gives a buyer the sighash
     *                           once it signed, and a repeated message D must equal the first one.
     */
    public static PartialSignatures from(PartialSignaturesMessage partialSignaturesMessage,
                                         boolean redactSwapTxFields) {
        Optional<PartialSignaturesMessage> swapTxFields = redactSwapTxFields
                ? Optional.empty()
                : Optional.of(partialSignaturesMessage);
        return new PartialSignatures(
                partialSignaturesMessage.getPeersWarningTxBuyerInputPartialSignature().clone(),
                partialSignaturesMessage.getPeersWarningTxSellerInputPartialSignature().clone(),
                partialSignaturesMessage.getPeersRedirectTxInputPartialSignature().clone(),
                partialSignaturesMessage.getPeersClaimTxInputPartialSignature().clone(),
                swapTxFields.flatMap(PartialSignaturesMessage::getSwapTxInputPartialSignature).map(byte[]::clone),
                swapTxFields.flatMap(PartialSignaturesMessage::getSwapTxInputSighash).map(byte[]::clone),
                swapTxFields.flatMap(PartialSignaturesMessage::getSwapTxOutputsHash).map(byte[]::clone)
        );
    }

    public static PartialSignatures toUnRedacted(PartialSignatures redactedPartialSignatures,
                                                 byte[] swapTxInputPartialSignature) {
        checkArgument(redactedPartialSignatures.getSwapTxInputPartialSignature().isEmpty(),
                "The PartialSignaturesMessage for the fromRedacted method call is expected to have an empty (redacted) swapTxInputPartialSignature.");
        return new PartialSignatures(
                redactedPartialSignatures.getPeersWarningTxBuyerInputPartialSignature().clone(),
                redactedPartialSignatures.getPeersWarningTxSellerInputPartialSignature().clone(),
                redactedPartialSignatures.getPeersRedirectTxInputPartialSignature().clone(),
                redactedPartialSignatures.getPeersClaimTxInputPartialSignature().clone(),
                Optional.of(swapTxInputPartialSignature.clone()),
                redactedPartialSignatures.getSwapTxInputSighash().map(byte[]::clone),
                redactedPartialSignatures.getSwapTxOutputsHash().map(byte[]::clone)
        );
    }

    private final byte[] peersWarningTxBuyerInputPartialSignature;
    private final byte[] peersWarningTxSellerInputPartialSignature;
    private final byte[] peersRedirectTxInputPartialSignature;
    private final byte[] peersClaimTxInputPartialSignature;
    private final Optional<byte[]> swapTxInputPartialSignature;
    private final Optional<byte[]> swapTxInputSighash;
    private final Optional<byte[]> swapTxOutputsHash;

    private PartialSignatures(byte[] peersWarningTxBuyerInputPartialSignature,
                              byte[] peersWarningTxSellerInputPartialSignature,
                              byte[] peersRedirectTxInputPartialSignature,
                              byte[] peersClaimTxInputPartialSignature,
                              Optional<byte[]> swapTxInputPartialSignature,
                              Optional<byte[]> swapTxInputSighash,
                              Optional<byte[]> swapTxOutputsHash) {
        this.peersWarningTxBuyerInputPartialSignature = peersWarningTxBuyerInputPartialSignature;
        this.peersWarningTxSellerInputPartialSignature = peersWarningTxSellerInputPartialSignature;
        this.peersRedirectTxInputPartialSignature = peersRedirectTxInputPartialSignature;
        this.peersClaimTxInputPartialSignature = peersClaimTxInputPartialSignature;
        this.swapTxInputPartialSignature = swapTxInputPartialSignature;
        this.swapTxInputSighash = swapTxInputSighash;
        this.swapTxOutputsHash = swapTxOutputsHash;

        verify();
    }

    @Override
    public void verify() {
        // The structural checks of musigd's decoders. The Swap Tx fields are absent where the protocol omits
        // them: the redacted signature until the payment is confirmed, and sighash and outputs hash of the buyer.
        Secp256k1Encodings.checkMaybeScalar(peersWarningTxBuyerInputPartialSignature, "peersWarningTxBuyerInputPartialSignature");
        Secp256k1Encodings.checkMaybeScalar(peersWarningTxSellerInputPartialSignature, "peersWarningTxSellerInputPartialSignature");
        Secp256k1Encodings.checkMaybeScalar(peersRedirectTxInputPartialSignature, "peersRedirectTxInputPartialSignature");
        Secp256k1Encodings.checkMaybeScalar(peersClaimTxInputPartialSignature, "peersClaimTxInputPartialSignature");
        swapTxInputPartialSignature.ifPresent(e -> Secp256k1Encodings.checkMaybeScalar(e, "swapTxInputPartialSignature"));
        swapTxInputSighash.ifPresent(e -> Secp256k1Encodings.checkHash(e, "swapTxInputSighash"));
        swapTxOutputsHash.ifPresent(e -> Secp256k1Encodings.checkHash(e, "swapTxOutputsHash"));
    }

    /**
     * The buyer's check of the seller's signatures (messages C and D): the seller sends the Swap Tx sighash together
     * with its outputs hash, which the buyer's daemon needs to compute the sighash it signs (bisq-musig ADR-0001 D3
     * (d)); musigd refuses the call without it. Checked at receipt, so such a message fails before anything is stored.
     * It is not part of {@link #verify()}, as the buyer's own signatures carry the sighash without an outputs hash once
     * the buyer has signed (message E).
     */
    public void verifySellersSwapTxHashes() {
        checkArgument(swapTxInputSighash.isPresent(), "The seller's partial signatures carry no swapTxInputSighash");
        checkArgument(swapTxOutputsHash.isPresent(), "The seller's partial signatures carry no swapTxOutputsHash");
    }

    @Override
    public bisq.trade.protobuf.PartialSignatures.Builder getBuilder(boolean serializeForHash) {
        bisq.trade.protobuf.PartialSignatures.Builder builder = bisq.trade.protobuf.PartialSignatures.newBuilder()
                .setPeersWarningTxBuyerInputPartialSignature(ByteString.copyFrom(peersWarningTxBuyerInputPartialSignature))
                .setPeersWarningTxSellerInputPartialSignature(ByteString.copyFrom(peersWarningTxSellerInputPartialSignature))
                .setPeersRedirectTxInputPartialSignature(ByteString.copyFrom(peersRedirectTxInputPartialSignature))
                .setPeersClaimTxInputPartialSignature(ByteString.copyFrom(peersClaimTxInputPartialSignature));
        swapTxInputPartialSignature.ifPresent(e -> builder.setSwapTxInputPartialSignature(ByteString.copyFrom(e)));
        swapTxInputSighash.ifPresent(e -> builder.setSwapTxInputSighash(ByteString.copyFrom(e)));
        swapTxOutputsHash.ifPresent(e -> builder.setSwapTxOutputsHash(ByteString.copyFrom(e)));
        return builder;
    }

    @Override
    public bisq.trade.protobuf.PartialSignatures toProto(boolean serializeForHash) {
        return unsafeToProto(serializeForHash);
    }

    public static PartialSignatures fromProto(bisq.trade.protobuf.PartialSignatures proto)
            throws UnresolvableProtobufException {
        try {
            return new PartialSignatures(proto.getPeersWarningTxBuyerInputPartialSignature().toByteArray(),
                    proto.getPeersWarningTxSellerInputPartialSignature().toByteArray(),
                    proto.getPeersRedirectTxInputPartialSignature().toByteArray(),
                    proto.getPeersClaimTxInputPartialSignature().toByteArray(),
                    proto.hasSwapTxInputPartialSignature()
                            ? Optional.of(proto.getSwapTxInputPartialSignature().toByteArray())
                            : Optional.empty(),
                    proto.hasSwapTxInputSighash()
                            ? Optional.of(proto.getSwapTxInputSighash().toByteArray())
                            : Optional.empty(),
                    proto.hasSwapTxOutputsHash()
                            ? Optional.of(proto.getSwapTxOutputsHash().toByteArray())
                            : Optional.empty());
        } catch (RuntimeException e) {
            throw new UnresolvableProtobufException(e);
        }
    }

    @Override
    public boolean equals(Object o) {
        if (!(o instanceof PartialSignatures that)) return false;

        return Arrays.equals(peersWarningTxBuyerInputPartialSignature, that.peersWarningTxBuyerInputPartialSignature) &&
                Arrays.equals(peersWarningTxSellerInputPartialSignature, that.peersWarningTxSellerInputPartialSignature) &&
                Arrays.equals(peersRedirectTxInputPartialSignature, that.peersRedirectTxInputPartialSignature) &&
                Arrays.equals(peersClaimTxInputPartialSignature, that.peersClaimTxInputPartialSignature) &&
                OptionalUtils.optionalByteArrayEquals(swapTxInputPartialSignature, that.swapTxInputPartialSignature) &&
                OptionalUtils.optionalByteArrayEquals(swapTxInputSighash, that.swapTxInputSighash) &&
                OptionalUtils.optionalByteArrayEquals(swapTxOutputsHash, that.swapTxOutputsHash);
    }

    @Override
    public int hashCode() {
        int result = Arrays.hashCode(peersWarningTxBuyerInputPartialSignature);
        result = 31 * result + Arrays.hashCode(peersWarningTxSellerInputPartialSignature);
        result = 31 * result + Arrays.hashCode(peersRedirectTxInputPartialSignature);
        result = 31 * result + Arrays.hashCode(peersClaimTxInputPartialSignature);
        result = 31 * result + swapTxInputPartialSignature.map(Arrays::hashCode).orElse(0);
        result = 31 * result + swapTxInputSighash.map(Arrays::hashCode).orElse(0);
        result = 31 * result + swapTxOutputsHash.map(Arrays::hashCode).orElse(0);
        return result;
    }
}

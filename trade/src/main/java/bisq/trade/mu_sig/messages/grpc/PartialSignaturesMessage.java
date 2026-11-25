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

import bisq.common.proto.Proto;
import bisq.common.proto.UnresolvableProtobufException;
import bisq.common.util.OptionalUtils;
import bisq.trade.mu_sig.messages.network.mu_sig_data.PartialSignatures;
import com.google.protobuf.ByteString;
import lombok.Getter;

import java.util.Arrays;
import java.util.Objects;
import java.util.Optional;

import static com.google.common.base.Preconditions.checkState;

@Getter
public final class PartialSignaturesMessage implements Proto {
    public static PartialSignaturesMessage from(PartialSignatures peersPartialSignatures) {
        return new PartialSignaturesMessage(
                peersPartialSignatures.getPeersWarningTxBuyerInputPartialSignature(),
                peersPartialSignatures.getPeersWarningTxSellerInputPartialSignature(),
                peersPartialSignatures.getPeersRedirectTxInputPartialSignature(),
                peersPartialSignatures.getPeersClaimTxInputPartialSignature(),
                peersPartialSignatures.getSwapTxInputPartialSignature(),
                peersPartialSignatures.getSwapTxInputSighash(),
                peersPartialSignatures.getSwapTxOutputsHash(),
                Optional.empty()
        );
    }

    private final byte[] peersWarningTxBuyerInputPartialSignature;
    private final byte[] peersWarningTxSellerInputPartialSignature;
    private final byte[] peersRedirectTxInputPartialSignature;
    private final byte[] peersClaimTxInputPartialSignature;
    private final Optional<byte[]> swapTxInputPartialSignature;
    private final Optional<byte[]> swapTxInputSighash;
    // Sent with swapTxInputSighash; musigd refuses a seller's message without it
    private final Optional<byte[]> swapTxOutputsHash;
    private final Optional<ContractualTxIds> contractualTxIds;

    public PartialSignaturesMessage(byte[] peersWarningTxBuyerInputPartialSignature,
                                    byte[] peersWarningTxSellerInputPartialSignature,
                                    byte[] peersRedirectTxInputPartialSignature,
                                    byte[] peersClaimTxInputPartialSignature,
                                    Optional<byte[]> swapTxInputPartialSignature,
                                    Optional<byte[]> swapTxInputSighash,
                                    Optional<byte[]> swapTxOutputsHash,
                                    Optional<ContractualTxIds> contractualTxIds) {
        this.peersWarningTxBuyerInputPartialSignature = peersWarningTxBuyerInputPartialSignature;
        this.peersWarningTxSellerInputPartialSignature = peersWarningTxSellerInputPartialSignature;
        this.peersRedirectTxInputPartialSignature = peersRedirectTxInputPartialSignature;
        this.peersClaimTxInputPartialSignature = peersClaimTxInputPartialSignature;
        this.swapTxInputPartialSignature = swapTxInputPartialSignature;
        this.swapTxInputSighash = swapTxInputSighash;
        this.swapTxOutputsHash = swapTxOutputsHash;
        this.contractualTxIds = contractualTxIds;
    }

    /**
     * This message with the given contractual txids where it has none. musigd sends them only with the setup answer
     * (BT-58), so the buyer's later release answer keeps those of the setup.
     */
    public PartialSignaturesMessage withContractualTxIdsIfAbsent(Optional<ContractualTxIds> setupTxIds) {
        if (contractualTxIds.isPresent() || setupTxIds.isEmpty()) {
            return this;
        }
        return new PartialSignaturesMessage(peersWarningTxBuyerInputPartialSignature,
                peersWarningTxSellerInputPartialSignature,
                peersRedirectTxInputPartialSignature,
                peersClaimTxInputPartialSignature,
                swapTxInputPartialSignature,
                swapTxInputSighash,
                swapTxOutputsHash,
                setupTxIds);
    }

    /**
     * Checks a repeated answer of musigd to the GetPartialSignatures of the setup against this first one. Once musigd
     * restarted, its answer has no contractual txids, and a buyer's answer has the Swap Tx sighash, which came with the
     * seller's signatures, and past the release of the payment also the Swap Tx signature. So the txids are compared if
     * both have them, and these two Swap Tx fields for a seller only.
     *
     * @throws IllegalStateException if the repeated answer has other data
     */
    public void verifyRepeatedSetupAnswer(PartialSignaturesMessage repeated, boolean isBuyer) {
        checkUnchanged(peersWarningTxBuyerInputPartialSignature, repeated.peersWarningTxBuyerInputPartialSignature,
                "peersWarningTxBuyerInputPartialSignature");
        checkUnchanged(peersWarningTxSellerInputPartialSignature, repeated.peersWarningTxSellerInputPartialSignature,
                "peersWarningTxSellerInputPartialSignature");
        checkUnchanged(peersRedirectTxInputPartialSignature, repeated.peersRedirectTxInputPartialSignature,
                "peersRedirectTxInputPartialSignature");
        checkUnchanged(peersClaimTxInputPartialSignature, repeated.peersClaimTxInputPartialSignature,
                "peersClaimTxInputPartialSignature");
        checkUnchanged(swapTxOutputsHash, repeated.swapTxOutputsHash, "swapTxOutputsHash");
        if (!isBuyer) {
            checkUnchanged(swapTxInputPartialSignature, repeated.swapTxInputPartialSignature,
                    "swapTxInputPartialSignature");
            checkUnchanged(swapTxInputSighash, repeated.swapTxInputSighash, "swapTxInputSighash");
        }
        boolean otherTxIds = contractualTxIds.isPresent() && repeated.contractualTxIds.isPresent() &&
                !contractualTxIds.equals(repeated.contractualTxIds);
        checkState(!otherTxIds, "The repeated setup answer of musigd has other contractualTxIds than the first one");
    }

    private static void checkUnchanged(byte[] first, byte[] repeated, String field) {
        checkUnchanged(Optional.of(first), Optional.of(repeated), field);
    }

    // The message names the field only, as the values are signatures
    private static void checkUnchanged(Optional<byte[]> first, Optional<byte[]> repeated, String field) {
        checkState(OptionalUtils.optionalByteArrayEquals(first, repeated),
                "The repeated setup answer of musigd has another %s than the first one", field);
    }

    @Override
    public bisq.trade.protobuf.PartialSignaturesMessage.Builder getBuilder(boolean serializeForHash) {
        bisq.trade.protobuf.PartialSignaturesMessage.Builder builder = bisq.trade.protobuf.PartialSignaturesMessage.newBuilder()
                .setPeersWarningTxBuyerInputPartialSignature(ByteString.copyFrom(peersWarningTxBuyerInputPartialSignature))
                .setPeersWarningTxSellerInputPartialSignature(ByteString.copyFrom(peersWarningTxSellerInputPartialSignature))
                .setPeersRedirectTxInputPartialSignature(ByteString.copyFrom(peersRedirectTxInputPartialSignature))
                .setPeersClaimTxInputPartialSignature(ByteString.copyFrom(peersClaimTxInputPartialSignature));
        swapTxInputPartialSignature.ifPresent(e -> builder.setSwapTxInputPartialSignature(ByteString.copyFrom(e)));
        swapTxInputSighash.ifPresent(e -> builder.setSwapTxInputSighash(ByteString.copyFrom(e)));
        swapTxOutputsHash.ifPresent(e -> builder.setSwapTxOutputsHash(ByteString.copyFrom(e)));
        contractualTxIds.ifPresent(e -> builder.setContractualTxIds(e.toProto(serializeForHash)));
        return builder;
    }

    @Override
    public bisq.trade.protobuf.PartialSignaturesMessage toProto(boolean serializeForHash) {
        return unsafeToProto(serializeForHash);
    }

    public static PartialSignaturesMessage fromProto(bisq.trade.protobuf.PartialSignaturesMessage proto)
            throws UnresolvableProtobufException {
        try {
            return new PartialSignaturesMessage(proto.getPeersWarningTxBuyerInputPartialSignature().toByteArray(),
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
                            : Optional.empty(),
                    proto.hasContractualTxIds()
                            ? Optional.of(ContractualTxIds.fromProto(proto.getContractualTxIds()))
                            : Optional.empty());
        } catch (RuntimeException e) {
            throw new UnresolvableProtobufException(e);
        }
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof PartialSignaturesMessage that)) return false;

        return Arrays.equals(peersWarningTxBuyerInputPartialSignature, that.peersWarningTxBuyerInputPartialSignature) &&
                Arrays.equals(peersWarningTxSellerInputPartialSignature, that.peersWarningTxSellerInputPartialSignature) &&
                Arrays.equals(peersRedirectTxInputPartialSignature, that.peersRedirectTxInputPartialSignature) &&
                Arrays.equals(peersClaimTxInputPartialSignature, that.peersClaimTxInputPartialSignature) &&
                OptionalUtils.optionalByteArrayEquals(swapTxInputPartialSignature, that.swapTxInputPartialSignature) &&
                OptionalUtils.optionalByteArrayEquals(swapTxInputSighash, that.swapTxInputSighash) &&
                OptionalUtils.optionalByteArrayEquals(swapTxOutputsHash, that.swapTxOutputsHash) &&
                Objects.equals(contractualTxIds, that.contractualTxIds);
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
        result = 31 * result + Objects.hashCode(contractualTxIds);
        return result;
    }
}

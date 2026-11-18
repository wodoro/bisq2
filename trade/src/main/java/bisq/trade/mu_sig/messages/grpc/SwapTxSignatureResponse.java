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
import com.google.protobuf.ByteString;

import java.util.Arrays;
import java.util.Optional;

/**
 * The seller's SignSwapTx answer. musigd returns the key share only when the seller releases it
 * (sellerReadyToRelease), and no Swap Tx: field 1 of the proto is reserved.
 */
public final class SwapTxSignatureResponse implements Proto {
    private final Optional<byte[]> peerOutputPrvKeyShare;

    public SwapTxSignatureResponse(Optional<byte[]> peerOutputPrvKeyShare) {
        this.peerOutputPrvKeyShare = peerOutputPrvKeyShare.map(byte[]::clone);
    }

    // The arrays are copied on the way out as well, so no caller can change a stored key share or transaction
    public Optional<byte[]> getPeerOutputPrvKeyShare() {
        return peerOutputPrvKeyShare.map(byte[]::clone);
    }

    @Override
    public bisq.trade.protobuf.SwapTxSignatureResponse.Builder getBuilder(boolean serializeForHash) {
        bisq.trade.protobuf.SwapTxSignatureResponse.Builder builder = bisq.trade.protobuf.SwapTxSignatureResponse.newBuilder();
        peerOutputPrvKeyShare.ifPresent(share -> builder.setPeerOutputPrvKeyShare(ByteString.copyFrom(share)));
        return builder;
    }

    @Override
    public bisq.trade.protobuf.SwapTxSignatureResponse toProto(boolean serializeForHash) {
        return unsafeToProto(serializeForHash);
    }

    public static SwapTxSignatureResponse fromProto(bisq.trade.protobuf.SwapTxSignatureResponse proto)
            throws UnresolvableProtobufException {
        try {
            return new SwapTxSignatureResponse(proto.hasPeerOutputPrvKeyShare()
                    ? Optional.of(proto.getPeerOutputPrvKeyShare().toByteArray())
                    : Optional.empty());
        } catch (RuntimeException e) {
            throw new UnresolvableProtobufException(e);
        }
    }

    @Override
    public boolean equals(Object o) {
        if (!(o instanceof SwapTxSignatureResponse that)) return false;

        return OptionalUtils.optionalByteArrayEquals(peerOutputPrvKeyShare, that.peerOutputPrvKeyShare);
    }

    @Override
    public int hashCode() {
        return peerOutputPrvKeyShare.map(Arrays::hashCode).orElse(0);
    }
}

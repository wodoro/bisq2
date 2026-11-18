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
 * The CloseTrade answer. A cooperative close returns the own key share for the peer; a forced close
 * returns the signed Swap Tx (seller) or no key share; the signed Penalty Tx comes only when no
 * Swap Tx does.
 */
public final class CloseTradeResponse implements Proto {
    private final Optional<byte[]> peerOutputPrvKeyShare;
    private final Optional<byte[]> swapTx;
    private final Optional<byte[]> penaltyTx;

    public CloseTradeResponse(Optional<byte[]> peerOutputPrvKeyShare,
                              Optional<byte[]> swapTx,
                              Optional<byte[]> penaltyTx) {
        this.peerOutputPrvKeyShare = peerOutputPrvKeyShare.map(byte[]::clone);
        this.swapTx = swapTx.map(byte[]::clone);
        this.penaltyTx = penaltyTx.map(byte[]::clone);
    }

    // The arrays are copied on the way out as well, so no caller can change a stored key share or transaction
    public Optional<byte[]> getPeerOutputPrvKeyShare() {
        return peerOutputPrvKeyShare.map(byte[]::clone);
    }

    public Optional<byte[]> getSwapTx() {
        return swapTx.map(byte[]::clone);
    }

    public Optional<byte[]> getPenaltyTx() {
        return penaltyTx.map(byte[]::clone);
    }

    @Override
    public bisq.trade.protobuf.CloseTradeResponse.Builder getBuilder(boolean serializeForHash) {
        bisq.trade.protobuf.CloseTradeResponse.Builder builder = bisq.trade.protobuf.CloseTradeResponse.newBuilder();
        peerOutputPrvKeyShare.ifPresent(share -> builder.setPeerOutputPrvKeyShare(ByteString.copyFrom(share)));
        swapTx.ifPresent(tx -> builder.setSwapTx(ByteString.copyFrom(tx)));
        penaltyTx.ifPresent(tx -> builder.setPenaltyTx(ByteString.copyFrom(tx)));
        return builder;
    }

    @Override
    public bisq.trade.protobuf.CloseTradeResponse toProto(boolean serializeForHash) {
        return unsafeToProto(serializeForHash);
    }

    public static CloseTradeResponse fromProto(bisq.trade.protobuf.CloseTradeResponse proto)
            throws UnresolvableProtobufException {
        try {
            return new CloseTradeResponse(
                    proto.hasPeerOutputPrvKeyShare() ? Optional.of(proto.getPeerOutputPrvKeyShare().toByteArray()) : Optional.empty(),
                    proto.hasSwapTx() ? Optional.of(proto.getSwapTx().toByteArray()) : Optional.empty(),
                    proto.hasPenaltyTx() ? Optional.of(proto.getPenaltyTx().toByteArray()) : Optional.empty());
        } catch (RuntimeException e) {
            throw new UnresolvableProtobufException(e);
        }
    }

    @Override
    public boolean equals(Object o) {
        if (!(o instanceof CloseTradeResponse that)) return false;

        return OptionalUtils.optionalByteArrayEquals(peerOutputPrvKeyShare, that.peerOutputPrvKeyShare) &&
                OptionalUtils.optionalByteArrayEquals(swapTx, that.swapTx) &&
                OptionalUtils.optionalByteArrayEquals(penaltyTx, that.penaltyTx);
    }

    @Override
    public int hashCode() {
        int result = peerOutputPrvKeyShare.map(Arrays::hashCode).orElse(0);
        result = 31 * result + swapTx.map(Arrays::hashCode).orElse(0);
        result = 31 * result + penaltyTx.map(Arrays::hashCode).orElse(0);
        return result;
    }
}

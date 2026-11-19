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
import bisq.trade.mu_sig.MuSigFeeRateNegotiation.Range;
import bisq.trade.protobuf.FeeRateBounds;
import com.google.protobuf.ByteString;
import lombok.Getter;

import java.util.Arrays;
import java.util.Objects;
import java.util.Optional;

/**
 * The answer of musigd's InitTrade. With a fee rate negotiation it carries the taker's own ranges for message A or the
 * maker's accepted rates for message B (rpc.proto PubKeySharesResponse 5 to 8). The values are kept as the daemon
 * sent them; the setup handlers check them before use.
 */
@Getter
public final class PubKeySharesResponse implements Proto {
    private final byte[] buyerOutputPubKeyShare;
    private final byte[] sellerOutputPubKeyShare;
    private final byte[] multisigScriptKey;
    private final int currentBlockHeight;
    private final Optional<Range> depositTxFeeRateRange;
    private final Optional<Range> preparedTxFeeRateRange;
    private final Optional<Long> depositTxFeeRate;
    private final Optional<Long> preparedTxFeeRate;

    public PubKeySharesResponse(byte[] buyerOutputPubKeyShare,
                                byte[] sellerOutputPubKeyShare,
                                byte[] multisigScriptKey,
                                int currentBlockHeight,
                                Optional<Range> depositTxFeeRateRange,
                                Optional<Range> preparedTxFeeRateRange,
                                Optional<Long> depositTxFeeRate,
                                Optional<Long> preparedTxFeeRate) {
        this.buyerOutputPubKeyShare = buyerOutputPubKeyShare;
        this.sellerOutputPubKeyShare = sellerOutputPubKeyShare;
        this.multisigScriptKey = multisigScriptKey;
        this.currentBlockHeight = currentBlockHeight;
        this.depositTxFeeRateRange = depositTxFeeRateRange;
        this.preparedTxFeeRateRange = preparedTxFeeRateRange;
        this.depositTxFeeRate = depositTxFeeRate;
        this.preparedTxFeeRate = preparedTxFeeRate;
    }

    @Override
    public bisq.trade.protobuf.PubKeySharesResponse.Builder getBuilder(boolean serializeForHash) {
        bisq.trade.protobuf.PubKeySharesResponse.Builder builder = bisq.trade.protobuf.PubKeySharesResponse.newBuilder()
                .setBuyerOutputPubKeyShare(ByteString.copyFrom(buyerOutputPubKeyShare))
                .setSellerOutputPubKeyShare(ByteString.copyFrom(sellerOutputPubKeyShare))
                .setMultisigScriptKey(ByteString.copyFrom(multisigScriptKey))
                .setCurrentBlockHeight(currentBlockHeight);
        depositTxFeeRateRange.ifPresent(range -> builder.setDepositTxFeeRateRange(toBounds(range)));
        preparedTxFeeRateRange.ifPresent(range -> builder.setPreparedTxFeeRateRange(toBounds(range)));
        depositTxFeeRate.ifPresent(builder::setDepositTxFeeRate);
        preparedTxFeeRate.ifPresent(builder::setPreparedTxFeeRate);
        return builder;
    }

    @Override
    public bisq.trade.protobuf.PubKeySharesResponse toProto(boolean serializeForHash) {
        return unsafeToProto(serializeForHash);
    }

    public static PubKeySharesResponse fromProto(bisq.trade.protobuf.PubKeySharesResponse proto)
            throws UnresolvableProtobufException {
        try {
            return new PubKeySharesResponse(proto.getBuyerOutputPubKeyShare().toByteArray(),
                    proto.getSellerOutputPubKeyShare().toByteArray(),
                    proto.getMultisigScriptKey().toByteArray(),
                    proto.getCurrentBlockHeight(),
                    proto.hasDepositTxFeeRateRange()
                            ? Optional.of(fromBounds(proto.getDepositTxFeeRateRange()))
                            : Optional.empty(),
                    proto.hasPreparedTxFeeRateRange()
                            ? Optional.of(fromBounds(proto.getPreparedTxFeeRateRange()))
                            : Optional.empty(),
                    proto.hasDepositTxFeeRate() ? Optional.of(proto.getDepositTxFeeRate()) : Optional.empty(),
                    proto.hasPreparedTxFeeRate() ? Optional.of(proto.getPreparedTxFeeRate()) : Optional.empty());
        } catch (RuntimeException e) {
            throw new UnresolvableProtobufException(e);
        }
    }

    // uint64 on the daemon interface: a value above Long.MAX_VALUE reads as negative and fails the handler's check
    private static FeeRateBounds toBounds(Range range) {
        return FeeRateBounds.newBuilder().setMinSatPerKwu(range.min()).setMaxSatPerKwu(range.max()).build();
    }

    private static Range fromBounds(FeeRateBounds bounds) {
        return new Range(bounds.getMinSatPerKwu(), bounds.getMaxSatPerKwu());
    }

    @Override
    public boolean equals(Object o) {
        if (!(o instanceof PubKeySharesResponse that)) return false;

        return currentBlockHeight == that.currentBlockHeight &&
                Arrays.equals(buyerOutputPubKeyShare, that.buyerOutputPubKeyShare) &&
                Arrays.equals(sellerOutputPubKeyShare, that.sellerOutputPubKeyShare) &&
                Arrays.equals(multisigScriptKey, that.multisigScriptKey) &&
                depositTxFeeRateRange.equals(that.depositTxFeeRateRange) &&
                preparedTxFeeRateRange.equals(that.preparedTxFeeRateRange) &&
                depositTxFeeRate.equals(that.depositTxFeeRate) &&
                preparedTxFeeRate.equals(that.preparedTxFeeRate);
    }

    @Override
    public int hashCode() {
        int result = Arrays.hashCode(buyerOutputPubKeyShare);
        result = 31 * result + Arrays.hashCode(sellerOutputPubKeyShare);
        result = 31 * result + Arrays.hashCode(multisigScriptKey);
        result = 31 * result + currentBlockHeight;
        result = 31 * result + Objects.hash(depositTxFeeRateRange, preparedTxFeeRateRange, depositTxFeeRate,
                preparedTxFeeRate);
        return result;
    }
}

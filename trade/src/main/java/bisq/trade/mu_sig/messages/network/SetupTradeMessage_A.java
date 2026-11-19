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

package bisq.trade.mu_sig.messages.network;

import bisq.common.proto.UnresolvableProtobufException;
import bisq.contract.ContractSignatureData;
import bisq.contract.mu_sig.MuSigContract;
import bisq.network.identity.NetworkId;
import bisq.network.p2p.services.data.storage.MetaData;
import bisq.trade.mu_sig.MuSigFeeRateNegotiation.Range;
import bisq.trade.mu_sig.messages.network.mu_sig_data.PubKeyShares;
import lombok.EqualsAndHashCode;
import lombok.Getter;
import lombok.ToString;
import lombok.extern.slf4j.Slf4j;

import java.util.Optional;

@Slf4j
@ToString(callSuper = true)
@Getter
@EqualsAndHashCode(callSuper = true)
public final class SetupTradeMessage_A extends MuSigTradeMessage {
    public static final MetaData META_DATA = createMetaData(SetupTradeMessage_A.class);

    private final MuSigContract contract;
    private final ContractSignatureData contractSignatureData;
    private final PubKeyShares pubKeyShares;
    // The taker's fee rate ranges as sent; the maker checks them before use (fee-rate-agreement.md)
    private final Optional<Range> depositTxFeeRateRange;
    private final Optional<Range> preparedTxFeeRateRange;

    public SetupTradeMessage_A(String id,
                               String tradeId,
                               String protocolVersion,
                               NetworkId sender,
                               NetworkId receiver,
                               MuSigContract contract,
                               ContractSignatureData contractSignatureData,
                               PubKeyShares pubKeyShares,
                               Optional<Range> depositTxFeeRateRange,
                               Optional<Range> preparedTxFeeRateRange) {
        super(id, tradeId, protocolVersion, sender, receiver);
        this.contract = contract;
        this.contractSignatureData = contractSignatureData;
        this.pubKeyShares = pubKeyShares;
        this.depositTxFeeRateRange = depositTxFeeRateRange;
        this.preparedTxFeeRateRange = preparedTxFeeRateRange;

        verify();
    }

    @Override
    public void verify() {
        super.verify();
    }

    @Override
    protected bisq.trade.protobuf.MuSigTradeMessage.Builder getMuSigTradeMessageBuilder(boolean serializeForHash) {
        return bisq.trade.protobuf.MuSigTradeMessage.newBuilder()
                .setSetupTradeMessageA(toSetupTradeMessage_AProto(serializeForHash));
    }

    private bisq.trade.protobuf.SetupTradeMessage_A toSetupTradeMessage_AProto(boolean serializeForHash) {
        bisq.trade.protobuf.SetupTradeMessage_A.Builder builder = getSetupTradeMessage_A(serializeForHash);
        return resolveBuilder(builder, serializeForHash).build();
    }

    private bisq.trade.protobuf.SetupTradeMessage_A.Builder getSetupTradeMessage_A(boolean serializeForHash) {
        bisq.trade.protobuf.SetupTradeMessage_A.Builder builder = bisq.trade.protobuf.SetupTradeMessage_A.newBuilder()
                .setContract(contract.toProto(serializeForHash))
                .setContractSignatureData(contractSignatureData.toProto(serializeForHash))
                .setPubKeyShares(pubKeyShares.toProto(serializeForHash));
        depositTxFeeRateRange.ifPresent(range -> builder.setDepositTxFeeRateRange(toProto(range)));
        preparedTxFeeRateRange.ifPresent(range -> builder.setPreparedTxFeeRateRange(toProto(range)));
        return builder;
    }

    private static bisq.trade.protobuf.FeeRateRange toProto(Range range) {
        return bisq.trade.protobuf.FeeRateRange.newBuilder()
                .setMinSatPerKwu(range.min())
                .setMaxSatPerKwu(range.max())
                .build();
    }

    private static Range fromProto(bisq.trade.protobuf.FeeRateRange proto) {
        return new Range(proto.getMinSatPerKwu(), proto.getMaxSatPerKwu());
    }

    public static SetupTradeMessage_A fromProto(bisq.trade.protobuf.TradeMessage proto)
            throws UnresolvableProtobufException {
        try {
            bisq.trade.protobuf.SetupTradeMessage_A muSigMessageProto = proto.getMuSigTradeMessage().getSetupTradeMessageA();
            return new SetupTradeMessage_A(
                    proto.getId(),
                    proto.getTradeId(),
                    proto.getProtocolVersion(),
                    NetworkId.fromProto(proto.getSender()),
                    NetworkId.fromProto(proto.getReceiver()),
                    MuSigContract.fromProto(muSigMessageProto.getContract()),
                    ContractSignatureData.fromProto(muSigMessageProto.getContractSignatureData()),
                    PubKeyShares.fromProto(muSigMessageProto.getPubKeyShares()),
                    muSigMessageProto.hasDepositTxFeeRateRange()
                            ? Optional.of(fromProto(muSigMessageProto.getDepositTxFeeRateRange()))
                            : Optional.empty(),
                    muSigMessageProto.hasPreparedTxFeeRateRange()
                            ? Optional.of(fromProto(muSigMessageProto.getPreparedTxFeeRateRange()))
                            : Optional.empty());
        } catch (RuntimeException e) {
            throw new UnresolvableProtobufException(e);
        }
    }

    @Override
    public MetaData getMetaData() {
        return META_DATA;
    }
}

package bisq.trade;

import bisq.common.proto.ProtoEnum;
import bisq.common.proto.ProtobufUtils;
import bisq.common.proto.UnresolvableProtobufException;

/**
 * Not used by MuSig: the MuSig history is the set of closed trades (docs/specifications/trade/mu-sig/closed-trades.md,
 * "Design decision: separate lists").
 */
public enum TradeLifecycleState implements ProtoEnum {
    ACTIVE,     // In progress, or completed but user hasn't moved it
    HISTORICAL, // Finished and moved to history view
    FAILED;     // Concluded with an FSM error

    @Override
    public bisq.trade.protobuf.TradeLifecycleState toProtoEnum() {
        return bisq.trade.protobuf.TradeLifecycleState.valueOf(getProtobufEnumPrefix() + name());
    }


    public static TradeLifecycleState fromProto(bisq.trade.protobuf.TradeLifecycleState proto)
            throws UnresolvableProtobufException {
        return ProtobufUtils.enumFromProto(TradeLifecycleState.class, proto.name(), ACTIVE);
    }
}

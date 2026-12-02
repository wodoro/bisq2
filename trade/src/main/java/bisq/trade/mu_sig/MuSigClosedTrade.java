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

package bisq.trade.mu_sig;

import bisq.common.market.Market;
import bisq.common.proto.PersistableProto;
import bisq.common.proto.ProtobufUtils;
import bisq.common.proto.UnresolvableProtobufException;
import bisq.contract.TradeId;
import bisq.contract.mu_sig.MuSigContract;
import bisq.offer.Direction;
import bisq.trade.TradeRole;
import bisq.trade.exceptions.TradeProtocolFailure;
import bisq.trade.mu_sig.protocol.MuSigTradeState;
import bisq.user.profile.UserProfile;
import lombok.AccessLevel;
import lombok.EqualsAndHashCode;
import lombok.Getter;
import lombok.ToString;

import java.util.Optional;

import static com.google.common.base.Preconditions.checkArgument;

/**
 * A MuSig trade which the user closed, for the trade history (docs/specifications/trade/mu-sig/closed-trades.md).
 * <p>
 * It holds only what the history shows: the trade ID, role, contract, state and completed date, and both profiles. The
 * profiles are kept, as the profile of the trade peer can leave the network after the trade. The key and signature
 * material of the protocol, the trade's identity and the account data are not kept (rule 13). Only a failed trade with
 * the write-ahead marker keeps the full trade, because its DepositTx may be on chain and unspent, and the trade is then
 * the evidence of a dispute.
 */
@Getter
@ToString(onlyExplicitlyIncluded = true)
@EqualsAndHashCode(onlyExplicitlyIncluded = true)
public final class MuSigClosedTrade implements PersistableProto {
    @ToString.Include
    @EqualsAndHashCode.Include
    private final String tradeId;
    private final TradeRole tradeRole;
    private final MuSigContract contract;
    @ToString.Include
    private final MuSigTradeState tradeState;
    private final Optional<Long> tradeCompletedDate;
    private final UserProfile myUserProfile;
    private final UserProfile peerUserProfile;
    @Getter(AccessLevel.NONE)
    private final Optional<MuSigTrade> disputeEvidence;

    /**
     * The closed trade of a trade in a final state. The trade is kept in full only while it is dispute evidence
     * ({@link #isDisputeEvidence(MuSigTrade)}); otherwise the closed trade does not reference it. Its state is how the
     * trade ended, also when a closure of the Warning path replaced the trade's own closure (MuSigTrade.getClosureState).
     */
    public static MuSigClosedTrade of(MuSigTrade trade, UserProfile myUserProfile, UserProfile peerUserProfile) {
        // A read of the closure can replace it meanwhile, so it is read once for the state and the evidence
        MuSigTradeState closure = trade.getClosureState();
        return new MuSigClosedTrade(trade.getId(),
                trade.getTradeRole(),
                trade.getContract(),
                closure,
                trade.getTradeCompletedDate(),
                myUserProfile,
                peerUserProfile,
                isDisputeEvidence(trade, closure) ? Optional.of(trade) : Optional.empty());
    }

    /**
     * A failed trade with the write-ahead marker may have a DepositTx on chain which no payout spent. A completed
     * trade's DepositTx is spent by its payout, and before the marker no DepositTx was signed. The close of such a
     * trade keeps the full trade, which the confirmation of the close tells the user. A trade which failed because
     * the own daemon reclaimed the deposit inputs has no DepositTx on chain; the peer's report of it is not trusted.
     * The Redirect Tx moves the funds of the trade to the redirection receivers, so a redirected trade is the evidence
     * of a later case about them (how they are returned is open, bisq-musig ADR-0006 open points 5 and 6). A trade
     * whose funds the peer took with the Claim Tx is the evidence of a support case of the trader who lost them, for
     * example after its daemon was offline while the peer's Warning Tx waited for its answer.
     */
    public static boolean isDisputeEvidence(MuSigTrade trade) {
        return isDisputeEvidence(trade, trade.getClosureState());
    }

    private static boolean isDisputeEvidence(MuSigTrade trade, MuSigTradeState state) {
        boolean failed = state == MuSigTradeState.FAILED || state == MuSigTradeState.FAILED_AT_PEER;
        boolean depositReclaimed = state == MuSigTradeState.FAILED
                && trade.getTradeProtocolFailure() == TradeProtocolFailure.DEPOSIT_TIMED_OUT;
        boolean redirected = state == MuSigTradeState.OWN_REDIRECT_CLOSED_TRADE
                || state == MuSigTradeState.PEERS_REDIRECT_CLOSED_TRADE;
        boolean claimedByThePeer = state == MuSigTradeState.PEERS_CLAIM_CLOSED_TRADE;
        return (failed && trade.isCommitted() && !depositReclaimed) || redirected || claimedByThePeer;
    }

    private MuSigClosedTrade(String tradeId,
                             TradeRole tradeRole,
                             MuSigContract contract,
                             MuSigTradeState tradeState,
                             Optional<Long> tradeCompletedDate,
                             UserProfile myUserProfile,
                             UserProfile peerUserProfile,
                             Optional<MuSigTrade> disputeEvidence) {
        this.tradeId = tradeId;
        this.tradeRole = tradeRole;
        this.contract = contract;
        this.tradeState = tradeState;
        this.tradeCompletedDate = tradeCompletedDate;
        this.myUserProfile = myUserProfile;
        this.peerUserProfile = peerUserProfile;
        this.disputeEvidence = disputeEvidence;
    }

    @Override
    public bisq.trade.protobuf.MuSigClosedTrade.Builder getBuilder(boolean serializeForHash) {
        bisq.trade.protobuf.MuSigClosedTrade.Builder builder = bisq.trade.protobuf.MuSigClosedTrade.newBuilder()
                .setMyUserProfile(myUserProfile.toProto(serializeForHash))
                .setPeerUserProfile(peerUserProfile.toProto(serializeForHash));
        disputeEvidence.ifPresentOrElse(trade -> builder.setTrade(trade.toProto(serializeForHash)),
                () -> builder.setReducedTrade(toReducedTradeProto(serializeForHash)));
        return builder;
    }

    private bisq.trade.protobuf.MuSigReducedTrade toReducedTradeProto(boolean serializeForHash) {
        bisq.trade.protobuf.MuSigReducedTrade.Builder builder = bisq.trade.protobuf.MuSigReducedTrade.newBuilder()
                .setId(tradeId)
                .setTradeRole(tradeRole.toProtoEnum())
                .setContract(contract.toProto(serializeForHash))
                .setState(tradeState.name());
        tradeCompletedDate.ifPresent(builder::setTradeCompletedDate);
        return builder.build();
    }

    @Override
    public bisq.trade.protobuf.MuSigClosedTrade toProto(boolean serializeForHash) {
        return unsafeToProto(serializeForHash);
    }

    /**
     * A stored full trade which is no dispute evidence is reduced here, so that a store of an earlier build loses its
     * key and signature material at the next write (see MuSigTradeStore.fromProto).
     */
    public static MuSigClosedTrade fromProto(bisq.trade.protobuf.MuSigClosedTrade proto)
            throws UnresolvableProtobufException {
        try {
            UserProfile myUserProfile = UserProfile.fromProto(proto.getMyUserProfile());
            UserProfile peerUserProfile = UserProfile.fromProto(proto.getPeerUserProfile());
            return switch (proto.getRecordCase()) {
                case TRADE -> of(MuSigTrade.fromProto(proto.getTrade()), myUserProfile, peerUserProfile);
                case REDUCEDTRADE -> {
                    bisq.trade.protobuf.MuSigReducedTrade reduced = proto.getReducedTrade();
                    MuSigContract contract = MuSigContract.fromProto(reduced.getContract());
                    // The ID is derived from the contract; the history shows its first 8 characters
                    checkArgument(TradeId.isIdOfContract(reduced.getId(), contract),
                            "The ID of the closed trade is not the ID of its contract");
                    yield new MuSigClosedTrade(reduced.getId(),
                            TradeRole.fromProto(reduced.getTradeRole()),
                            contract,
                            ProtobufUtils.enumFromProto(MuSigTradeState.class, reduced.getState(),
                                    MuSigTradeState.UNSPECIFIED),
                            reduced.hasTradeCompletedDate()
                                    ? Optional.of(reduced.getTradeCompletedDate())
                                    : Optional.empty(),
                            myUserProfile,
                            peerUserProfile,
                            Optional.empty());
                }
                case RECORD_NOT_SET -> throw new IllegalArgumentException("The closed trade has no record");
            };
        } catch (UnresolvableProtobufException e) {
            throw e;
        } catch (RuntimeException e) {
            throw new UnresolvableProtobufException(e);
        }
    }

    /**
     * The full trade, only while it is dispute evidence ({@link #isDisputeEvidence(MuSigTrade)}, rule 13a of
     * closed-trades.md).
     */
    public Optional<MuSigTrade> findDisputeEvidence() {
        return disputeEvidence;
    }

    public String getShortTradeId() {
        return tradeId.substring(0, 8);
    }

    public Market getMarket() {
        return contract.getOffer().getMarket();
    }

    public long getTakeOfferDate() {
        return contract.getTakeOfferDate();
    }

    public boolean isMaker() {
        return tradeRole.isMaker();
    }

    // As Trade.getDisplayOfferDirection, which needs the full trade
    public Direction getDisplayOfferDirection() {
        Direction direction = tradeRole.isBuyer() ? Direction.BUY : Direction.SELL;
        return getMarket().isBaseCurrencyBitcoin() ? direction : direction.mirror();
    }
}

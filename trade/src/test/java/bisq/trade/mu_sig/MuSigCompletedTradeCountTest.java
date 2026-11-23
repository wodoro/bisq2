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
 * FITNESS FOR A PARTICULAR PURPOSE. See the GNU Affero General Public License
 * for more details.
 *
 * You should have received a copy of the GNU Affero General Public License
 * along with Bisq. If not, see <http://www.gnu.org/licenses/>.
 */

package bisq.trade.mu_sig;

import bisq.common.proto.UnresolvableProtobufException;
import bisq.network.identity.NetworkId;
import bisq.offer.Direction;
import bisq.security.pow.ProofOfWork;
import bisq.trade.mu_sig.protocol.MuSigTradeState;
import bisq.user.profile.UserProfile;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

// The completed trade count with a peer (closed-trades.md, "Completed trades with a peer")
class MuSigCompletedTradeCountTest {
    // Rule 7 of closed-trades.md, and the final states which do not count. A state which is not final never counts, so
    // a new final state needs a decision in one of them
    private static final Set<MuSigTradeState> COUNTED = Set.of(
            MuSigTradeState.BUYER_CLOSED_TRADE,
            MuSigTradeState.SELLER_CLOSED_TRADE,
            MuSigTradeState.BUYER_FORCE_CLOSED_TRADE,
            MuSigTradeState.SELLER_FORCE_CLOSED_TRADE,
            MuSigTradeState.CUSTOM_PAYOUT_CLOSED_TRADE);
    private static final Set<MuSigTradeState> FINAL_NOT_COUNTED = Set.of(
            MuSigTradeState.OWN_REDIRECT_CLOSED_TRADE,
            MuSigTradeState.PEERS_REDIRECT_CLOSED_TRADE,
            MuSigTradeState.OWN_CLAIM_CLOSED_TRADE,
            MuSigTradeState.PEERS_CLAIM_CLOSED_TRADE,
            MuSigTradeState.PENALTY_CLOSED_TRADE,
            MuSigTradeState.FAILED,
            MuSigTradeState.FAILED_AT_PEER);

    @ParameterizedTest
    @EnumSource(MuSigTradeState.class)
    void everyStateHasADecisionWhetherItCounts(MuSigTradeState state) {
        boolean counted = COUNTED.contains(state);
        assertThat(MuSigCompletedTradeCount.isCounted(state)).isEqualTo(counted);
        if (state.isFinalState()) {
            assertThat(counted != FINAL_NOT_COUNTED.contains(state)).as("one decision for the final state %s", state)
                    .isTrue();
        } else {
            assertThat(counted).as("a state which is not final: %s", state).isFalse();
        }

        MuSigTrade trade = inState(newTrade(), state);
        String peerId = peerId(trade);
        assertThat(MuSigCompletedTradeCount.count(List.of(trade), List.of(), peerId))
                .as("open trade in %s", state)
                .isEqualTo(counted ? 1 : 0);
        assertThat(MuSigCompletedTradeCount.count(List.of(), List.of(closed(trade)), peerId))
                .as("closed trade in %s", state)
                .isEqualTo(counted ? 1 : 0);
    }

    @Test
    void anOpenCompletedTradeCounts() {
        MuSigTrade trade = inState(newTrade(), MuSigTradeState.BUYER_CLOSED_TRADE);

        assertThat(MuSigCompletedTradeCount.count(List.of(trade), List.of(), peerId(trade))).isEqualTo(1);
    }

    // The source of an open-trades-only count misses every trade which the user closed
    @Test
    void aClosedTradeCounts() {
        MuSigTrade open = inState(newTrade(), MuSigTradeState.SELLER_CLOSED_TRADE);
        MuSigTrade other = inState(newTrade(), MuSigTradeState.SELLER_FORCE_CLOSED_TRADE);
        MuSigClosedTrade closedWithTheSamePeer = closed(other, open.getPeer().getNetworkId());

        assertThat(MuSigCompletedTradeCount.count(List.of(), List.of(closedWithTheSamePeer), peerId(open)))
                .isEqualTo(1);
        assertThat(MuSigCompletedTradeCount.count(List.of(open), List.of(closedWithTheSamePeer), peerId(open)))
                .isEqualTo(2);
    }

    // A store written between the two steps of a close holds the trade as open and as closed
    @Test
    void aTradeHeldOpenAndClosedCountsOnce() {
        MuSigTrade trade = inState(newTrade(), MuSigTradeState.CUSTOM_PAYOUT_CLOSED_TRADE);

        assertThat(MuSigCompletedTradeCount.count(List.of(trade), List.of(closed(trade)), peerId(trade)))
                .isEqualTo(1);
    }

    @Test
    void theTradeOfAnotherPeerDoesNotCount() {
        MuSigTrade trade = inState(newTrade(), MuSigTradeState.BUYER_CLOSED_TRADE);
        MuSigTrade other = inState(newTrade(), MuSigTradeState.BUYER_CLOSED_TRADE);

        assertThat(MuSigCompletedTradeCount.count(List.of(other), List.of(closed(other)), peerId(trade)))
                .isZero();
        assertThat(MuSigCompletedTradeCount.count(List.of(trade), List.of(), trade.getMyself().getNetworkId().getId()))
                .as("the user's own profile is not the peer")
                .isZero();
    }

    @Test
    void anUnknownPeerHasNoCompletedTrade() {
        MuSigTrade trade = inState(newTrade(), MuSigTradeState.BUYER_CLOSED_TRADE);

        assertThat(MuSigCompletedTradeCount.count(List.of(trade), List.of(closed(trade)), "unknown")).isZero();
        assertThat(MuSigCompletedTradeCount.count(List.of(), List.of(), peerId(trade))).isZero();
    }

    // musigd replaced the cooperative close: the peer took the funds with its Claim Tx (warning-path.md rule 10)
    @Test
    void aCloseWhichAClaimReplacedDoesNotCount() {
        MuSigTrade trade = inState(newTrade(), MuSigTradeState.BUYER_CLOSED_TRADE);
        trade.setWarningPathClosure(MuSigTradeState.PEERS_CLAIM_CLOSED_TRADE);

        assertThat(trade.getTradeState()).isEqualTo(MuSigTradeState.BUYER_CLOSED_TRADE);
        assertThat(MuSigCompletedTradeCount.count(List.of(trade), List.of(), peerId(trade))).isZero();
        assertThat(MuSigCompletedTradeCount.count(List.of(), List.of(closed(trade)), peerId(trade))).isZero();
    }

    private static MuSigTrade newTrade() {
        return MuSigTestTrades.createTrade(100_000, 0.25, Direction.BUY, true);
    }

    private static String peerId(MuSigTrade trade) {
        return trade.getPeer().getNetworkId().getId();
    }

    private static MuSigClosedTrade closed(MuSigTrade trade) {
        return closed(trade, trade.getPeer().getNetworkId());
    }

    private static MuSigClosedTrade closed(MuSigTrade trade, NetworkId peersNetworkId) {
        return MuSigClosedTrade.of(trade, userProfile(trade.getMyself().getNetworkId(), "me"),
                userProfile(peersNetworkId, "peer"));
    }

    private static MuSigTrade inState(MuSigTrade trade, MuSigTradeState state) {
        try {
            return MuSigTrade.fromProto(trade.toProto(false).toBuilder().setState(state.name()).build());
        } catch (UnresolvableProtobufException e) {
            throw new IllegalStateException(e);
        }
    }

    private static UserProfile userProfile(NetworkId networkId, String nickname) {
        ProofOfWork proofOfWork = new ProofOfWork(networkId.getPubKey().getHash(), 0, null, 1.0, new byte[72], 0);
        return new UserProfile(1, nickname, proofOfWork, 0, networkId, "", "", "1.0.0");
    }
}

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

import bisq.offer.Direction;
import bisq.trade.mu_sig.protocol.MuSigTradeState;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

// BT-39: the trade domain sets the completed date once, when the trade completes
class MuSigTradeCompletedDateTest {
    private static final Set<MuSigTradeState> COMPLETED = Set.of(MuSigTradeState.BUYER_CLOSED_TRADE,
            MuSigTradeState.SELLER_CLOSED_TRADE,
            MuSigTradeState.BUYER_FORCE_CLOSED_TRADE,
            MuSigTradeState.SELLER_FORCE_CLOSED_TRADE,
            MuSigTradeState.CUSTOM_PAYOUT_CLOSED_TRADE,
            MuSigTradeState.OWN_REDIRECT_CLOSED_TRADE,
            MuSigTradeState.PEERS_REDIRECT_CLOSED_TRADE,
            MuSigTradeState.OWN_CLAIM_CLOSED_TRADE,
            MuSigTradeState.PEERS_CLAIM_CLOSED_TRADE,
            MuSigTradeState.PENALTY_CLOSED_TRADE);

    @Test
    void onlyAPayoutCompletesATrade() {
        for (MuSigTradeState state : MuSigTradeState.values()) {
            assertThat(MuSigTrade.isCompleted(state)).as("Completed in %s", state)
                    .isEqualTo(COMPLETED.contains(state));
        }
    }

    // The state each protocol leaves for a completed state (MuSigBuyerAsTakerProtocol, MuSigSellerAsMakerProtocol and
    // their counterparts): the cooperative and the forced close follow the payment step, the custom payout follows
    // the signed custom payout, the closures of the Warning path follow a Warning state (MuSigProtocol.configWarningPath)
    private static final Map<MuSigTradeState, MuSigTradeState> PREDECESSOR_OF_COMPLETED = Map.of(
            MuSigTradeState.BUYER_CLOSED_TRADE, MuSigTradeState.BUYER_INITIATED_PAYMENT,
            MuSigTradeState.BUYER_FORCE_CLOSED_TRADE, MuSigTradeState.BUYER_INITIATED_PAYMENT,
            MuSigTradeState.SELLER_CLOSED_TRADE, MuSigTradeState.SELLER_CONFIRMED_PAYMENT_RECEIPT,
            MuSigTradeState.SELLER_FORCE_CLOSED_TRADE, MuSigTradeState.SELLER_CONFIRMED_PAYMENT_RECEIPT,
            MuSigTradeState.CUSTOM_PAYOUT_CLOSED_TRADE, MuSigTradeState.CUSTOM_PAYOUT_SIGNED,
            MuSigTradeState.OWN_REDIRECT_CLOSED_TRADE, MuSigTradeState.PEERS_WARNING_TX_SEEN,
            MuSigTradeState.PEERS_REDIRECT_CLOSED_TRADE, MuSigTradeState.OWN_WARNING_TX_POSTED,
            MuSigTradeState.OWN_CLAIM_CLOSED_TRADE, MuSigTradeState.OWN_WARNING_TX_POSTED,
            MuSigTradeState.PEERS_CLAIM_CLOSED_TRADE, MuSigTradeState.PEERS_WARNING_TX_SEEN,
            MuSigTradeState.PENALTY_CLOSED_TRADE, MuSigTradeState.OWN_WARNING_TX_POSTED);

    @Test
    void theTransitionIntoACompletedStateSetsTheDate() {
        assertThat(PREDECESSOR_OF_COMPLETED.keySet()).isEqualTo(COMPLETED);
        PREDECESSOR_OF_COMPLETED.forEach((state, predecessor) -> {
            MuSigTrade trade = MuSigTestTrades.createTrade(1_000_000, 0.25, Direction.SELL, true);
            trade.applyStateChange(predecessor, 100);

            trade.applyStateChange(state, 200);

            assertThat(trade.getTradeCompletedDate()).as("Date after %s", state).contains(200L);
        });
    }

    // The FSM takes no event in a final state, so this order does not occur. If a later change allowed it, a failed
    // trade would still not get a completed date
    @Test
    void aCompletedStateAfterAFinalStateDoesNotSetTheDate() {
        MuSigTrade trade = MuSigTestTrades.createTrade(1_000_000, 0.25, Direction.SELL, true);
        trade.applyStateChange(MuSigTradeState.FAILED, 100);

        trade.applyStateChange(MuSigTradeState.SELLER_CLOSED_TRADE, 200);

        assertThat(trade.getTradeCompletedDate()).isEmpty();
    }

    @Test
    void aFailedTradeHasNoCompletedDate() {
        MuSigTrade trade = MuSigTestTrades.createTrade(1_000_000, 0.25, Direction.SELL, true);

        trade.applyStateChange(MuSigTradeState.FAILED, 200);

        assertThat(trade.getTradeCompletedDate()).isEmpty();
    }

    @Test
    void aLaterStateKeepsTheDate() {
        MuSigTrade trade = MuSigTestTrades.createTrade(1_000_000, 0.25, Direction.SELL, true);
        trade.applyStateChange(MuSigTradeState.SELLER_CLOSED_TRADE, 200);

        trade.applyStateChange(MuSigTradeState.SELLER_FORCE_CLOSED_TRADE, 300);

        assertThat(trade.getTradeCompletedDate()).contains(200L);
    }

    // A stored completed trade is created in its final state, which is no transition: it keeps its stored date, and
    // one stored without a date gets none, instead of the time of the start
    @Test
    void aStoredCompletedTradeKeepsItsStoredDate() throws Exception {
        MuSigTrade trade = MuSigTestTrades.createTrade(1_000_000, 0.25, Direction.SELL, true);
        bisq.trade.protobuf.Trade proto = trade.toProto(false).toBuilder()
                .setState(MuSigTradeState.SELLER_CLOSED_TRADE.name())
                .build();
        bisq.trade.protobuf.Trade withDate = proto.toBuilder()
                .setMuSigTrade(proto.getMuSigTrade().toBuilder().setTradeCompletedDate(1234))
                .build();

        assertThat(MuSigTrade.fromProto(withDate).getTradeCompletedDate()).contains(1234L);
        assertThat(MuSigTrade.fromProto(proto).getTradeCompletedDate()).isEqualTo(Optional.empty());
    }
}

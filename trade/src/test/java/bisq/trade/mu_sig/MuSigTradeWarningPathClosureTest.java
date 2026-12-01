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

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

// bisq-musig ADR-0004 D6, warning-path.md: the closure of the Warning path which replaced the closure of a closed trade
// in the daemon is stored beside the trade state (MuSigTrade field 12)
class MuSigTradeWarningPathClosureTest {
    @Test
    void theReplacedClosureSurvivesARestart() throws Exception {
        MuSigTrade trade = tradeIn(MuSigTradeState.SELLER_CLOSED_TRADE);
        trade.setWarningPathClosure(MuSigTradeState.OWN_REDIRECT_CLOSED_TRADE);

        bisq.trade.protobuf.Trade proto = trade.toProto(false);
        MuSigTrade restored = MuSigTrade.fromProto(proto);

        assertThat(proto.getMuSigTrade().getWarningPathClosure()).isEqualTo("OWN_REDIRECT_CLOSED_TRADE");
        assertThat(restored.getTradeState()).isEqualTo(MuSigTradeState.SELLER_CLOSED_TRADE);
        assertThat(restored.getClosureState()).isEqualTo(MuSigTradeState.OWN_REDIRECT_CLOSED_TRADE);
    }

    @Test
    void aTradeWithoutAReplacedClosureEndsInItsState() throws Exception {
        MuSigTrade trade = tradeIn(MuSigTradeState.SELLER_CLOSED_TRADE);

        assertThat(trade.toProto(false).getMuSigTrade().hasWarningPathClosure()).isFalse();
        assertThat(trade.getClosureState()).isEqualTo(MuSigTradeState.SELLER_CLOSED_TRADE);
    }

    // Only a closure of the Warning path replaces a closure, and only a cooperative, forced or custom one
    @Test
    void onlyAWarningPathClosureOfAChangeableClosureIsTaken() throws Exception {
        MuSigTrade closed = tradeIn(MuSigTradeState.SELLER_CLOSED_TRADE);
        assertThatThrownBy(() -> closed.setWarningPathClosure(MuSigTradeState.FAILED))
                .isInstanceOf(IllegalArgumentException.class);
        MuSigTrade failed = tradeIn(MuSigTradeState.FAILED);
        assertThatThrownBy(() -> failed.setWarningPathClosure(MuSigTradeState.PENALTY_CLOSED_TRADE))
                .isInstanceOf(IllegalStateException.class);
        MuSigTrade open = tradeIn(MuSigTradeState.BUYER_INITIATED_PAYMENT);
        assertThatThrownBy(() -> open.setWarningPathClosure(MuSigTradeState.PENALTY_CLOSED_TRADE))
                .isInstanceOf(IllegalStateException.class);
    }

    // A stored value which is no closure of the Warning path, or which does not fit the state, is not used
    @Test
    void aStoredClosureWhichDoesNotFitIsNotUsed() throws Exception {
        for (String stored : new String[]{"FAILED", "NO_SUCH_STATE", "", "OWN_WARNING_TX_POSTED"}) {
            bisq.trade.protobuf.Trade proto = tradeIn(MuSigTradeState.BUYER_CLOSED_TRADE).toProto(false);
            MuSigTrade restored = MuSigTrade.fromProto(withClosure(proto, stored));
            assertThat(restored.findWarningPathClosure()).as(stored).isEmpty();
        }
        bisq.trade.protobuf.Trade open = tradeIn(MuSigTradeState.BUYER_INITIATED_PAYMENT).toProto(false);
        assertThat(MuSigTrade.fromProto(withClosure(open, "PENALTY_CLOSED_TRADE")).findWarningPathClosure()).isEmpty();
    }

    private static bisq.trade.protobuf.Trade withClosure(bisq.trade.protobuf.Trade proto, String closure) {
        return proto.toBuilder()
                .setMuSigTrade(proto.getMuSigTrade().toBuilder().setWarningPathClosure(closure))
                .build();
    }

    private static MuSigTrade tradeIn(MuSigTradeState state) throws Exception {
        MuSigTrade trade = MuSigTestTrades.createTrade(1_000_000, 0.25, Direction.SELL, true);
        return MuSigTrade.fromProto(trade.toProto(false).toBuilder().setState(state.name()).build());
    }
}

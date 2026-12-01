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

package bisq.desktop.main.content.mu_sig.trade.pending.trade_state.states;

import bisq.desktop.main.content.mu_sig.MuSigDesktopTestTrades;
import bisq.i18n.Res;
import bisq.trade.mu_sig.MuSigTrade;
import bisq.trade.mu_sig.protocol.MuSigTradeState;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.spy;

// warning-path.md: the closed trade screen says how the funds left a trade which closed on the Warning path
class MuSigState4TradeClosedTest {
    @BeforeEach
    void setUp() {
        Res.setAndApplyLanguageTag("en");
    }

    @Test
    void aWarningPathClosureSaysHowTheFundsLeftTheTrade() {
        for (MuSigTradeState state : MuSigTradeState.values()) {
            Optional<String> outcome = MuSigState4TradeClosed.warningPathOutcome(inState(state));
            assertThat(outcome.isPresent()).as(state.name()).isEqualTo(state.isWarningPathClosure());
        }
        assertThat(MuSigState4TradeClosed.warningPathOutcome(inState(MuSigTradeState.OWN_REDIRECT_CLOSED_TRADE)))
                .hasValueSatisfying(text -> assertThat(text).contains("Redirect transaction", "arbitration"));
        assertThat(MuSigState4TradeClosed.warningPathOutcome(inState(MuSigTradeState.SELLER_CLOSED_TRADE))).isEmpty();
    }

    // Each outcome says where the funds went and what to do next. musigd reports a Penalty closure only for the own
    // Penalty Tx, so it pays the user; no arbitration path exists for a Redirect closure in this build
    @Test
    void aWarningPathClosureSaysWhereTheFundsWentAndWhatToDoNext() {
        assertThat(MuSigState4TradeClosed.warningPathOutcome(inState(MuSigTradeState.PENALTY_CLOSED_TRADE)))
                .hasValueSatisfying(text -> assertThat(text)
                        .contains("your Bisq wallet took the funds", "Check your wallet balance")
                        .doesNotContain("A trader", "the other trader"));
        assertThat(MuSigState4TradeClosed.warningPathOutcome(inState(MuSigTradeState.OWN_CLAIM_CLOSED_TRADE)))
                .hasValueSatisfying(text -> assertThat(text).contains("paid to your Bisq wallet"));
        assertThat(MuSigState4TradeClosed.warningPathOutcome(inState(MuSigTradeState.PEERS_CLAIM_CLOSED_TRADE)))
                .hasValueSatisfying(text -> assertThat(text).contains("not paid to you", "Bisq support"));
        for (MuSigTradeState state : new MuSigTradeState[]{MuSigTradeState.OWN_REDIRECT_CLOSED_TRADE,
                MuSigTradeState.PEERS_REDIRECT_CLOSED_TRADE}) {
            assertThat(MuSigState4TradeClosed.warningPathOutcome(inState(state))).as(state.name())
                    .hasValueSatisfying(text -> assertThat(text)
                            .contains("Burningman receivers", "not available in this version", "Bisq support")
                            .doesNotContain("pays them out"));
        }
    }

    // bisq-musig ADR-0004 D6: the daemon replaced the cooperative closure, so the screen shows the replacing closure
    @Test
    void aReplacedClosureIsShown() {
        MuSigTrade trade = inState(MuSigTradeState.SELLER_CLOSED_TRADE);
        doReturn(Optional.of(MuSigTradeState.PEERS_CLAIM_CLOSED_TRADE)).when(trade).findWarningPathClosure();

        assertThat(MuSigState4TradeClosed.warningPathOutcome(trade))
                .hasValueSatisfying(text -> assertThat(text).contains("trade peer claimed the funds"));
    }

    private static MuSigTrade inState(MuSigTradeState state) {
        MuSigTrade trade = spy(MuSigDesktopTestTrades.takersTrade("offer-closed-" + state.ordinal()));
        doReturn(state).when(trade).getTradeState();
        return trade;
    }
}

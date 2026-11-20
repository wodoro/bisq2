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

import bisq.i18n.Res;
import bisq.trade.mu_sig.MuSigDaemonTradeStatus;
import bisq.trade.mu_sig.MuSigDepositTxStatus;
import org.junit.jupiter.api.Test;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

// close-timeouts.md rule 7: the seller sees from which block the daemon publishes the SwapTx by itself
class MuSigState3bSellerWaitForBuyerToCloseTradeTest {
    private static final String TX_ID = "1a".repeat(32);

    @Test
    void theSwapDueIsShownUntilTheDaemonClosesTheTrade() {
        Res.setAndApplyLanguageTag("en");
        MuSigDepositTxStatus snapshot = new MuSigDepositTxStatus(TX_ID, 120, 800_100);

        assertThat(MuSigState3bSellerWaitForBuyerToCloseTrade.swapDueText(status("SellerReadyToRelease", 800_144),
                snapshot))
                .hasValueSatisfying(text -> assertThat(text).contains("before block 800144", "blocks left: 44", "about 7h 20min")
                        .doesNotContain("block(s)"));
        assertThat(MuSigState3bSellerWaitForBuyerToCloseTrade.swapDueText(status("SellerReadyToRelease", 800_144),
                null))
                .hasValueSatisfying(text -> assertThat(text).contains("block 800144").doesNotContain("from now"));
        assertThat(MuSigState3bSellerWaitForBuyerToCloseTrade.swapDueText(status("SellerReadyToRelease", 800_100),
                snapshot))
                .hasValueSatisfying(text -> assertThat(text).contains("is due", "unless the key arrives first"));
        // No obligation or no chain engine (0), or the daemon closed the trade already
        assertThat(MuSigState3bSellerWaitForBuyerToCloseTrade.swapDueText(null, snapshot)).isEmpty();
        assertThat(MuSigState3bSellerWaitForBuyerToCloseTrade.swapDueText(status("SellerReadyToRelease", 0),
                snapshot)).isEmpty();
        assertThat(MuSigState3bSellerWaitForBuyerToCloseTrade.swapDueText(status("TradeClosed:Forced", 800_144),
                snapshot)).isEmpty();
    }

    private static MuSigDaemonTradeStatus status(String state, long swapDueTip) {
        return new MuSigDaemonTradeStatus(MuSigDaemonTradeStatus.Status.LIVE, state, Optional.empty(), 7, 0,
                MuSigDaemonTradeStatus.DepositTimeout.NONE, swapDueTip);
    }
}

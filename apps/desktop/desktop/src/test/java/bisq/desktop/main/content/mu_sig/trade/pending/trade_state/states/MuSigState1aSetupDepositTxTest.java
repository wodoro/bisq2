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
import bisq.trade.mu_sig.protocol.MuSigTradeState;
import org.junit.jupiter.api.Test;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

// deposit-confirmation.md rule 13 (BU-92): the taker sees the deposit deadline once it published the DepositTx
class MuSigState1aSetupDepositTxTest {
    private static final String TX_ID = "1a".repeat(32);

    @Test
    void theDeadlineIsShownOnceTheTakerPublishedTheDepositTx() {
        Res.setAndApplyLanguageTag("en");
        MuSigDaemonTradeStatus status = new MuSigDaemonTradeStatus(MuSigDaemonTradeStatus.Status.LIVE, "Deposit",
                Optional.empty(), 2, 800_244, MuSigDaemonTradeStatus.DepositTimeout.NONE, 0);
        MuSigDepositTxStatus snapshot = new MuSigDepositTxStatus(TX_ID, 0, 800_100);

        assertThat(MuSigState1aSetupDepositTx.depositDeadlineText(
                MuSigTradeState.TAKER_SIGNED_AND_PUBLISHED_DEPOSIT_TX, status, snapshot))
                .isEqualTo(MuSigState1bWaitForDepositTxConfirmation.depositDeadlineText(status, snapshot))
                .hasValueSatisfying(text -> assertThat(text).contains("800244", "blocks left: 144"));
        // Before the publication the DepositTx is not on the network, and without a deadline nothing is shown
        assertThat(MuSigState1aSetupDepositTx.depositDeadlineText(MuSigTradeState.TAKER_SIGNED_DEPOSIT_TX, status,
                snapshot)).isEmpty();
        assertThat(MuSigState1aSetupDepositTx.depositDeadlineText(MuSigTradeState.TAKER_INITIALIZED_TRADE, status,
                snapshot)).isEmpty();
        assertThat(MuSigState1aSetupDepositTx.depositDeadlineText(
                MuSigTradeState.TAKER_SIGNED_AND_PUBLISHED_DEPOSIT_TX, null, snapshot)).isEmpty();
    }
}

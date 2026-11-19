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

import bisq.common.mu_sig.MusigdOutcome;
import bisq.common.mu_sig.MusigdReason;
import bisq.offer.Direction;
import bisq.trade.mu_sig.protocol.MuSigTradeState;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

// ADR-0009 R2, step-failures.md rule 20: what the open trade view shows about a problem which the state does not show
class MuSigTradeAlertTest {
    private static final String TX_ID = "ab".repeat(32);

    @Test
    void aHealthyTradeShowsNoAlert() throws Exception {
        MuSigTrade trade = trade(MuSigTradeState.DEPOSIT_TX_CONFIRMED);
        trade.setDepositTxStatus(new MuSigDepositTxStatus(TX_ID, 2, 100));

        assertThat(MuSigTradeAlert.find(trade)).isEmpty();
    }

    @Test
    void eachCauseShowsItsAlert() throws Exception {
        MuSigTrade refused = trade(MuSigTradeState.DEPOSIT_TX_CONFIRMED);
        refused.setDaemonProblem(problem(MuSigStepDecision.ALERT, 0));
        assertThat(MuSigTradeAlert.find(refused)).contains(MuSigTradeAlert.STEP_REFUSED);

        MuSigTrade degraded = trade(MuSigTradeState.DEPOSIT_TX_CONFIRMED);
        degraded.setDaemonStatusAlert(true);
        assertThat(MuSigTradeAlert.find(degraded)).contains(MuSigTradeAlert.DAEMON_STATUS);

        MuSigTrade reorged = trade(MuSigTradeState.DEPOSIT_TX_CONFIRMED);
        reorged.setDepositTxStatus(new MuSigDepositTxStatus(TX_ID, 0, 100));
        assertThat(reorged.isDepositTxReorgedBack()).isTrue();
        assertThat(MuSigTradeAlert.find(reorged)).contains(MuSigTradeAlert.DEPOSIT_REORGED);

        MuSigTrade conflicted = trade(MuSigTradeState.TAKER_SIGNED_AND_PUBLISHED_DEPOSIT_TX);
        conflicted.setDepositTxStatus(new MuSigDepositTxStatus(TX_ID, 0, 100, List.of(), true));
        assertThat(MuSigTradeAlert.find(conflicted)).contains(MuSigTradeAlert.CHAIN_ALERT);

        MuSigTrade notConfirmed = trade(MuSigTradeState.TAKER_SIGNED_AND_PUBLISHED_DEPOSIT_TX);
        notConfirmed.setDepositTxConfirmationOverdue(true);
        assertThat(MuSigTradeAlert.find(notConfirmed)).contains(MuSigTradeAlert.DEPOSIT_NOT_CONFIRMED);

        MuSigTrade closeDelayed = trade(MuSigTradeState.BUYER_INITIATED_PAYMENT);
        closeDelayed.setCloseTradeDelayed(true);
        assertThat(MuSigTradeAlert.find(closeDelayed)).contains(MuSigTradeAlert.CLOSE_DELAYED);

        MuSigTrade delayed = trade(MuSigTradeState.DEPOSIT_TX_CONFIRMED);
        delayed.setDaemonProblem(problem(MuSigStepDecision.RETRY, MuSigTradeAlert.STEP_DELAYED_AFTER.toMillis()));
        assertThat(MuSigTradeAlert.find(delayed)).contains(MuSigTradeAlert.STEP_DELAYED);
    }

    // A short outage stays quiet, the most severe cause wins, and a final trade shows nothing
    @Test
    void aShortRetryIsQuietTheMostSevereCauseWinsAndAFinalTradeShowsNothing() throws Exception {
        MuSigTrade retrying = trade(MuSigTradeState.DEPOSIT_TX_CONFIRMED);
        retrying.setDaemonProblem(problem(MuSigStepDecision.RECONCILE, 60_000));
        assertThat(MuSigTradeAlert.find(retrying)).isEmpty();

        MuSigTrade both = trade(MuSigTradeState.DEPOSIT_TX_CONFIRMED);
        both.setDepositTxStatus(new MuSigDepositTxStatus(TX_ID, 0, 100, List.of("UnknownSpend"), false));
        both.setDaemonProblem(problem(MuSigStepDecision.ALERT, 0));
        assertThat(MuSigTradeAlert.find(both)).contains(MuSigTradeAlert.STEP_REFUSED);

        // A trade after the confirmation is no longer overdue, also if the flag was not cleared yet
        MuSigTrade confirmed = trade(MuSigTradeState.DEPOSIT_TX_CONFIRMED);
        confirmed.setDepositTxConfirmationOverdue(true);
        assertThat(MuSigTradeAlert.find(confirmed)).isEmpty();

        MuSigTrade failed = trade(MuSigTradeState.FAILED);
        failed.setDaemonStatusAlert(true);
        assertThat(MuSigTradeAlert.find(failed)).isEmpty();
    }

    // ADR-0003 D1: a step which waits for a fresh fee estimate or for lower fees tells the user at once, not only
    // after STEP_DELAYED_AFTER, because only the user can act (start the fee source, wait for the fee market). A more
    // severe cause still wins, and a refused step is not a waiting one
    @Test
    void aStaleFeeEstimateAndTooHighFeesShowAtOnce() throws Exception {
        MuSigTrade stale = trade(MuSigTradeState.TAKER_INITIALIZED_TRADE);
        stale.setDaemonProblem(problem(MusigdReason.FEE_ESTIMATE_STALE, MuSigStepDecision.RETRY, 0));
        assertThat(MuSigTradeAlert.find(stale)).contains(MuSigTradeAlert.FEE_ESTIMATE_STALE);

        MuSigTrade staleLong = trade(MuSigTradeState.TAKER_INITIALIZED_TRADE);
        staleLong.setDaemonProblem(problem(MusigdReason.FEE_ESTIMATE_STALE, MuSigStepDecision.RETRY,
                MuSigTradeAlert.STEP_DELAYED_AFTER.toMillis()));
        assertThat(MuSigTradeAlert.find(staleLong)).contains(MuSigTradeAlert.FEE_ESTIMATE_STALE);

        MuSigTrade tooHigh = trade(MuSigTradeState.DEPOSIT_TX_CONFIRMED);
        tooHigh.setDaemonProblem(problem(MusigdReason.FEES_TOO_HIGH, MuSigStepDecision.RETRY, 0));
        assertThat(MuSigTradeAlert.find(tooHigh)).contains(MuSigTradeAlert.FEES_TOO_HIGH);

        MuSigTrade tooHighAndReorged = trade(MuSigTradeState.DEPOSIT_TX_CONFIRMED);
        tooHighAndReorged.setDaemonProblem(problem(MusigdReason.FEES_TOO_HIGH, MuSigStepDecision.RETRY, 0));
        tooHighAndReorged.setDepositTxStatus(new MuSigDepositTxStatus(TX_ID, 0, 100));
        assertThat(MuSigTradeAlert.find(tooHighAndReorged)).contains(MuSigTradeAlert.DEPOSIT_REORGED);

        MuSigTrade refused = trade(MuSigTradeState.DEPOSIT_TX_CONFIRMED);
        refused.setDaemonProblem(problem(MusigdReason.FEES_TOO_HIGH, MuSigStepDecision.ALERT, 0));
        assertThat(MuSigTradeAlert.find(refused)).contains(MuSigTradeAlert.STEP_REFUSED);
    }

    // Before the confirmation an unconfirmed DepositTx is the normal case, not a reorg
    @Test
    void anUnconfirmedDepositBeforeTheConfirmationIsNoReorg() throws Exception {
        MuSigTrade waiting = trade(MuSigTradeState.TAKER_SIGNED_AND_PUBLISHED_DEPOSIT_TX);
        waiting.setDepositTxStatus(new MuSigDepositTxStatus(TX_ID, 0, 100));

        assertThat(waiting.isDepositTxReorgedBack()).isFalse();
        assertThat(MuSigTradeAlert.find(waiting)).isEmpty();
        assertThat(trade(MuSigTradeState.DEPOSIT_TX_CONFIRMED).isDepositTxReorgedBack()).isFalse();
    }

    // The payment gate fails closed (INV-0005-28): only a confirmed snapshot of this run without a conflict lets the
    // buyer confirm the payment
    @Test
    void thePaymentNeedsAConfirmedSnapshotOfThisRun() throws Exception {
        MuSigTrade trade = trade(MuSigTradeState.DEPOSIT_TX_CONFIRMED);
        assertThat(trade.findDepositPaymentBlocker()).contains(MuSigDepositTxNotConfirmedException.Reason.NOT_KNOWN);

        trade.setDepositTxStatus(new MuSigDepositTxStatus(TX_ID, 1, 100));
        assertThat(trade.findDepositPaymentBlocker()).isEmpty();

        trade.setDepositTxObservationAvailable(false);
        assertThat(trade.findDepositPaymentBlocker()).contains(MuSigDepositTxNotConfirmedException.Reason.NOT_KNOWN);
        trade.setDepositTxObservationAvailable(true);

        trade.setDepositTxStatus(new MuSigDepositTxStatus(TX_ID, 1, 100, List.of(), true));
        assertThat(trade.findDepositPaymentBlocker()).contains(MuSigDepositTxNotConfirmedException.Reason.CONFLICTED);

        trade.setDepositTxStatus(new MuSigDepositTxStatus(TX_ID, 0, 101));
        assertThat(trade.findDepositPaymentBlocker())
                .contains(MuSigDepositTxNotConfirmedException.Reason.REORGED_BACK);
    }

    private static MuSigTrade trade(MuSigTradeState state) throws Exception {
        MuSigTrade trade = MuSigTestTrades.createTrade(1_000_000, 0.25, Direction.BUY, true);
        return MuSigTrade.fromProto(trade.toProto(false).toBuilder().setState(state.name()).build());
    }

    private static MuSigDaemonProblem problem(MuSigStepDecision decision, long age) {
        return problem(MusigdReason.UNSPECIFIED, decision, age);
    }

    private static MuSigDaemonProblem problem(MusigdReason reason, MuSigStepDecision decision, long age) {
        long now = System.currentTimeMillis();
        return new MuSigDaemonProblem("Step", reason, MusigdOutcome.MAYBE_APPLIED, decision, 1, now - age, now,
                Optional.empty());
    }
}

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

import bisq.common.mu_sig.MusigdReason;
import bisq.trade.mu_sig.protocol.MuSigTradeState;

import java.time.Duration;
import java.util.Optional;

/**
 * What the user of an open trade must know about a problem which the trade does not show in its state (ADR-0009 R2,
 * step-failures.md rule 20). The constants are ordered by severity; a trade shows the most severe one.
 */
public enum MuSigTradeAlert {
    // A step cannot complete past the commit point (daemon problem with the decision ALERT)
    STEP_REFUSED,
    // The daemon's trade status at the resume needs attention, for example a degraded trade
    DAEMON_STATUS,
    // The DepositTx lost its confirmation after the trade moved on (INV-0005-28)
    DEPOSIT_REORGED,
    // The chain watch reports an alert or a conflicted deposit (ADR-0005 D5)
    CHAIN_ALERT,
    // The DepositTx of a committed trade has no confirmation long after it was signed: it may not be published, or its
    // fee rate is below the market
    DEPOSIT_NOT_CONFIRMED,
    // The buyer's close timeout passed and the daemon has not seen the seller's SwapTx yet
    CLOSE_DELAYED,
    // A kept step waits for a fresh fee estimate of the daemon (ADR-0003 D1), for example to start a trade
    FEE_ESTIMATE_STALE,
    // A kept step waits for lower fees: the fee it needs would pass the spend cap (ADR-0003 D4). Only PublishWarningTx
    // answers it, and no bisq2 step calls that yet (the Warning Tx step of WP-15), so it cannot occur today
    FEES_TOO_HIGH,
    // A kept step has been failing for some time, while it is retried or reconciled
    STEP_DELAYED;

    // Short outages of the daemon stay quiet, long ones are shown
    public static final Duration STEP_DELAYED_AFTER = Duration.ofMinutes(5);

    // One alert is shown, the first in the order of the constants. The sources are separate on purpose: the daemon
    // problem is persisted, the daemon status and the chain facts are transient and set again by the next resume or
    // snapshot, so a source that clears does not hide another one
    public static Optional<MuSigTradeAlert> find(MuSigTrade trade) {
        MuSigTradeState state = trade.getTradeState();
        if (state == null || state.isFinalState()) {
            return Optional.empty();
        }
        Optional<MuSigDaemonProblem> problem = trade.findDaemonProblem();
        if (problem.filter(value -> value.getDecision() == MuSigStepDecision.ALERT).isPresent()) {
            return Optional.of(STEP_REFUSED);
        }
        if (Boolean.TRUE.equals(trade.daemonStatusAlertObservable().get())) {
            return Optional.of(DAEMON_STATUS);
        }
        if (trade.isDepositTxReorgedBack()) {
            return Optional.of(DEPOSIT_REORGED);
        }
        MuSigDepositTxStatus depositTxStatus = trade.depositTxStatusObservable().get();
        if (depositTxStatus != null && depositTxStatus.hasChainAlert()) {
            return Optional.of(CHAIN_ALERT);
        }
        if (Boolean.TRUE.equals(trade.depositTxConfirmationOverdueObservable().get())
                && !state.isAfterDepositConfirmation()) {
            return Optional.of(DEPOSIT_NOT_CONFIRMED);
        }
        if (Boolean.TRUE.equals(trade.closeTradeDelayedObservable().get())) {
            return Optional.of(CLOSE_DELAYED);
        }
        // Shown at once and not only after STEP_DELAYED_AFTER: the trade cannot go on by itself
        Optional<MusigdReason> retriedReason = problem
                .filter(value -> value.getDecision() == MuSigStepDecision.RETRY)
                .map(MuSigDaemonProblem::getReason);
        if (retriedReason.filter(reason -> reason == MusigdReason.FEE_ESTIMATE_STALE).isPresent()) {
            return Optional.of(FEE_ESTIMATE_STALE);
        }
        if (retriedReason.filter(reason -> reason == MusigdReason.FEES_TOO_HIGH).isPresent()) {
            return Optional.of(FEES_TOO_HIGH);
        }
        boolean delayed = problem
                .filter(value -> value.getLastDate() - value.getFirstDate() >= STEP_DELAYED_AFTER.toMillis())
                .isPresent();
        return delayed ? Optional.of(STEP_DELAYED) : Optional.empty();
    }
}

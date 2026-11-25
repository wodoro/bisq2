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

package bisq.trade.mu_sig.protocol;

import bisq.common.mu_sig.MusigdException;
import bisq.common.mu_sig.MusigdOutcome;
import bisq.common.mu_sig.MusigdReason;
import bisq.trade.mu_sig.MuSigCommitPosition;
import bisq.trade.mu_sig.MuSigDaemonProblem;
import bisq.trade.mu_sig.MuSigDaemonTradeStatus;
import bisq.trade.mu_sig.MuSigStepDecision;
import bisq.trade.mu_sig.MuSigTradePersistenceException;
import bisq.trade.mu_sig.MuSigWalletNotSyncedException;
import bisq.trade.mu_sig.handler.MuSigStepObsoleteException;
import bisq.trade.mu_sig.handler.MuSigStepRefusedException;
import bisq.wallet.musigd.MusigdErrors;
import com.google.common.base.Throwables;
import io.grpc.StatusRuntimeException;

import java.time.Duration;
import java.util.Optional;

/**
 * Decides what a failed trade step does to the trade (ADR-0009 D3, FSM rules R1 to R3). A step is the handler of one
 * event. The decision depends on how far the trade is: before the commit point a trade may still fail, after it no
 * daemon error ends the trade.
 * <p>
 * The policy is pure: the protocol applies its decision under the monitor of the trade, and the trade service runs the
 * retries and the reconciliation outside of it.
 */
public final class MuSigStepFailurePolicy {
    // ADR-0002 D2: retries before the commit point end at this age of the trade
    public static final Duration SETUP_TTL = Duration.ofHours(24);
    // BT-56: a step which the daemon refuses for wallet funds ends its setup this long after its first failure. The
    // peer's daemon holds the coins which it reserved for the setup until the setup ends, so the peer must not wait for
    // SETUP_TTL; one hour lets the user send funds and wait for their confirmation
    public static final Duration UNFUNDED_SETUP_GRACE = Duration.ofHours(1);
    // ADR-0009 R3: the retry timer backs off from 1 s to 60 s
    static final Duration MIN_RETRY_DELAY = Duration.ofSeconds(1);
    static final Duration MAX_RETRY_DELAY = Duration.ofSeconds(60);
    // A step kept for the deposit timeout (isDepositTimeout), for example a PublishDepositTx refused past the deposit
    // deadline, can go through only once the DepositTx is in a block, and RECLAIMING can last until the reclaim is final
    // (days with a low fee). Its answer changes with a block at most, so one call per block interval is enough instead of
    // one per minute
    static final Duration DEPOSIT_TIMED_OUT_RETRY_DELAY = Duration.ofMinutes(10);
    // The handler does not know which call failed
    static final String UNKNOWN_RPC = "A musigd call";

    private MuSigStepFailurePolicy() {
    }

    public static MuSigStepDecision decide(MuSigCommitPosition position, Throwable failure, boolean setupExpired) {
        boolean committed = position != MuSigCommitPosition.BEFORE_COMMIT_POINT;
        if (isRefusedStep(failure)) {
            // The refused message or event changed nothing. Past the commit point the peer can publish the DepositTx,
            // so a refusal must not end the trade (ADR-0009 R2); the peer can still send a valid message
            return committed ? MuSigStepDecision.DROP : MuSigStepDecision.FAIL;
        }
        if (isObsoleteStep(failure)) {
            // The daemon's own state made the step obsolete (step-failures.md rule 6a), so it is dropped like a refusal
            return committed ? MuSigStepDecision.DROP : MuSigStepDecision.FAIL;
        }
        if (isLocalWriteFailure(failure) || isHeldForWalletSync(failure)) {
            // Nothing was sent to the daemon (INV-0009-31), so the step can run again; a setup still ends at its TTL
            return position == MuSigCommitPosition.BEFORE_COMMIT_POINT && setupExpired
                    ? MuSigStepDecision.FAIL
                    : MuSigStepDecision.RETRY;
        }
        Optional<MusigdException> daemonError = findMusigdException(failure);
        if (daemonError.isEmpty()) {
            // A local failure, for example of the mapping of a daemon response. Past the marker the daemon may have
            // signed, so the trade keeps its state and the user is alerted (ADR-0009 Open point 13)
            return committed ? MuSigStepDecision.ALERT : MuSigStepDecision.FAIL;
        }
        MusigdException error = daemonError.get();
        if (error.getReason() == MusigdReason.DEPOSIT_TIMED_OUT && committed) {
            // PublishDepositTx past the deposit deadline with the DepositTx in no block. Only the trade status
            // RECLAIMED ends the trade; until then the step runs again, so that a DepositTx which confirms first goes on
            return MuSigStepDecision.RETRY;
        }
        if (error.getReason() == MusigdReason.SETUP_ABORTED && position != MuSigCommitPosition.PAST_COMMIT_POINT) {
            // The daemon ended the setup before its SignDepositTx was committed, so no own deposit signature exists
            return MuSigStepDecision.FAIL;
        }
        MusigdOutcome outcome = error.getOutcome();
        return switch (position) {
            case BEFORE_COMMIT_POINT -> switch (outcome) {
                case NOT_APPLIED_PERMANENT -> MuSigStepDecision.FAIL;
                case NOT_APPLIED_RETRYABLE -> setupExpired ? MuSigStepDecision.FAIL : MuSigStepDecision.RETRY;
                case MAYBE_APPLIED -> setupExpired ? MuSigStepDecision.FAIL : MuSigStepDecision.RECONCILE;
            };
            // The trade counts as committed until the daemon reports that it never committed SignDepositTx
            case MARKER_WRITTEN -> outcome == MusigdOutcome.NOT_APPLIED_RETRYABLE
                    ? MuSigStepDecision.RETRY
                    : MuSigStepDecision.RECONCILE;
            case PAST_COMMIT_POINT -> switch (outcome) {
                case NOT_APPLIED_PERMANENT -> MuSigStepDecision.ALERT;
                case NOT_APPLIED_RETRYABLE -> MuSigStepDecision.RETRY;
                case MAYBE_APPLIED -> MuSigStepDecision.RECONCILE;
            };
        };
    }

    /**
     * The decision for a trade without a kept step when it resumes, from the daemon's trade status (step-failures.md
     * rule 13). RETRY lets the trade go on; ALERT lets it go on too, with the alert shown to the user.
     *
     * @param status empty if the daemon does not know the trade
     */
    public static MuSigStepDecision decideOnResume(MuSigCommitPosition position,
                                                   Optional<MuSigDaemonTradeStatus> status) {
        if (position == MuSigCommitPosition.BEFORE_COMMIT_POINT) {
            // A setup which the daemon ended cannot go on; any other answer is left to the next step
            boolean aborted = status.map(MuSigDaemonTradeStatus::status)
                    .filter(MuSigDaemonTradeStatus.Status.ABORTED::equals)
                    .isPresent();
            return aborted ? MuSigStepDecision.FAIL : MuSigStepDecision.RETRY;
        }
        MuSigStepDecision decision = decideAfterStatus(position, status, false);
        if (decision != MuSigStepDecision.RETRY) {
            return decision;
        }
        // decideAfterStatus gives RETRY only for a known trade, so the status is present here.
        // A degraded trade signs nothing anew and releases no key share (TRADE_DEGRADED), so its next own step fails;
        // the daemon still sends its stored txs and answers the peer's moves. The user must know of it. A trade on the
        // Warning path follows the daemon into its own states; the trade service raises the alert only while it
        // cannot follow (warning-path.md)
        MuSigDaemonTradeStatus known = status.orElseThrow();
        // A conflict of the custom payout is an outcome which the chain decided and the screen explains, not a fault:
        // ConflictingCustomPayout closes the trade Custom, ConflictingSwap Forced (ADR-0006 D5, D7)
        boolean conflictOutcome = known.isConflictingCustomPayout() || known.isConflictingSwap();
        boolean degraded = known.status() == MuSigDaemonTradeStatus.Status.DEGRADED
                || (known.errorState().isPresent() && !conflictOutcome);
        return degraded ? MuSigStepDecision.ALERT : MuSigStepDecision.RETRY;
    }

    /**
     * Decides a RECONCILE after the daemon's trade status. A FAIL of a refused step at the marker by the status setup
     * is not the last word: the trade service asks the daemon to abort the setup first.
     *
     * @param status         The daemon's status, empty if the daemon does not know the trade (TRADE_NOT_FOUND)
     * @param stepWasRefused Whether the daemon refused the step for good (NOT_APPLIED_PERMANENT)
     */
    public static MuSigStepDecision decideAfterStatus(MuSigCommitPosition position,
                                                      Optional<MuSigDaemonTradeStatus> status,
                                                      boolean stepWasRefused) {
        boolean committed = position != MuSigCommitPosition.BEFORE_COMMIT_POINT;
        if (status.isEmpty() || status.get().status() == MuSigDaemonTradeStatus.Status.UNLOADABLE) {
            // Lost keys past the commit point: only the dispute path is left (ADR-0009 R2, RP-03)
            return committed ? MuSigStepDecision.ALERT : MuSigStepDecision.FAIL;
        }
        MuSigDaemonTradeStatus.Status daemonStatus = status.get().status();
        boolean daemonNeverCommitted = daemonStatus == MuSigDaemonTradeStatus.Status.SETUP
                || daemonStatus == MuSigDaemonTradeStatus.Status.ABORTED;
        if (position != MuSigCommitPosition.PAST_COMMIT_POINT && daemonNeverCommitted
                && (stepWasRefused || daemonStatus == MuSigDaemonTradeStatus.Status.ABORTED)) {
            // No own deposit signature exists, so the setup can end (ADR-0009 R1). With the status setup another call
            // of the step can still commit, so the trade service fails a trade at the marker only once musigd aborted
            // the setup (step-failures.md rule 11a)
            return MuSigStepDecision.FAIL;
        }
        if (daemonStatus == MuSigDaemonTradeStatus.Status.ABORTED) {
            return committed ? MuSigStepDecision.ALERT : MuSigStepDecision.FAIL;
        }
        return stepWasRefused && committed ? MuSigStepDecision.ALERT : MuSigStepDecision.RETRY;
    }

    /**
     * Whether a step is kept for the deposit timeout: a publish refused past the deposit deadline (DEPOSIT_TIMED_OUT),
     * and a repeated message C or a custom payout signature while the deposit inputs are reclaimed
     * (DEPOSIT_RECLAIMING). The DepositTx in a block ends the timeout (deposit-confirmation.md rule 13).
     */
    public static boolean isDepositTimeout(MusigdReason reason) {
        return reason == MusigdReason.DEPOSIT_TIMED_OUT || reason == MusigdReason.DEPOSIT_RECLAIMING;
    }

    /**
     * The delay before the retry of a step kept for the given reason: DEPOSIT_TIMED_OUT_RETRY_DELAY for a deposit
     * timeout, whose answer changes with a block at most, else {@link #retryDelay(int)}.
     */
    public static Duration retryDelay(MusigdReason reason, int attempt) {
        return isDepositTimeout(reason)
                ? DEPOSIT_TIMED_OUT_RETRY_DELAY
                : retryDelay(attempt);
    }

    /**
     * The delay before the given retry: 1 s, doubling to 60 s.
     *
     * @param attempt The number of the failed attempt, starting at 1
     */
    public static Duration retryDelay(int attempt) {
        int exponent = Math.min(Math.max(attempt, 1) - 1, 6);
        Duration delay = MIN_RETRY_DELAY.multipliedBy(1L << exponent);
        return delay.compareTo(MAX_RETRY_DELAY) > 0 ? MAX_RETRY_DELAY : delay;
    }

    public static boolean isSetupExpired(long takeOfferDate, long now) {
        return now - takeOfferDate >= SETUP_TTL.toMillis();
    }

    /**
     * Whether a setup ends instead of running its step again (step-failures.md rule 5): SETUP_TTL after the take offer
     * date, or UNFUNDED_SETUP_GRACE after the first failure of a step which the daemon refuses for wallet funds.
     *
     * @param unfundedSince The first failure of the step, if the daemon refuses it with INSUFFICIENT_FUNDS
     *                      ({@link #findUnfundedSince})
     */
    public static boolean isSetupExpired(long takeOfferDate, Optional<Long> unfundedSince, long now) {
        return isSetupExpired(takeOfferDate, now) || unfundedSince
                .filter(since -> now - since >= UNFUNDED_SETUP_GRACE.toMillis())
                .isPresent();
    }

    /**
     * The first failure of a step which the daemon refuses with INSUFFICIENT_FUNDS: the reason's first date of the kept
     * problem of the same step for INSUFFICIENT_FUNDS, else now. Empty for another reason.
     *
     * @param keptProblem The daemon problem of the trade before this failure
     * @param step        The simple class name of the event whose handler failed
     * @param reason      The daemon's reason of this failure
     */
    public static Optional<Long> findUnfundedSince(Optional<MuSigDaemonProblem> keptProblem,
                                                   String step,
                                                   Optional<MusigdReason> reason,
                                                   long now) {
        if (reason.filter(MusigdReason.INSUFFICIENT_FUNDS::equals).isEmpty()) {
            return Optional.empty();
        }
        return Optional.of(keptProblem
                .filter(problem -> problem.getStep().equals(step))
                .filter(problem -> problem.getReason() == MusigdReason.INSUFFICIENT_FUNDS)
                .map(MuSigDaemonProblem::getReasonFirstDate)
                .orElse(now));
    }

    /**
     * The daemon error in the causal chain of a failure. Without the RPC name the error is decoded as for a call that
     * changes state, the case that assumes more effect.
     */
    public static Optional<MusigdException> findMusigdException(Throwable failure) {
        for (Throwable cause : Throwables.getCausalChain(failure)) {
            if (cause instanceof MusigdException musigdException) {
                return Optional.of(musigdException);
            }
            if (cause instanceof StatusRuntimeException statusException) {
                return Optional.of(MusigdErrors.toMusigdException(UNKNOWN_RPC, statusException, true));
            }
        }
        return Optional.empty();
    }

    private static boolean isRefusedStep(Throwable failure) {
        return Throwables.getCausalChain(failure).stream().anyMatch(MuSigStepRefusedException.class::isInstance);
    }

    private static boolean isObsoleteStep(Throwable failure) {
        return Throwables.getCausalChain(failure).stream().anyMatch(MuSigStepObsoleteException.class::isInstance);
    }

    private static boolean isHeldForWalletSync(Throwable failure) {
        return Throwables.getCausalChain(failure).stream().anyMatch(MuSigWalletNotSyncedException.class::isInstance);
    }

    private static boolean isLocalWriteFailure(Throwable failure) {
        return Throwables.getCausalChain(failure).stream().anyMatch(MuSigTradePersistenceException.class::isInstance);
    }
}

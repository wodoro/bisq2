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

import bisq.common.mu_sig.MusigdOutcome;
import bisq.common.mu_sig.MusigdReason;
import bisq.musigd.protobuf.Outcome;
import bisq.musigd.protobuf.Reason;
import bisq.trade.mu_sig.MuSigCommitPosition;
import bisq.trade.mu_sig.MuSigDaemonProblem;
import bisq.trade.mu_sig.MuSigDaemonTradeStatus;
import bisq.trade.mu_sig.MuSigStepDecision;
import bisq.trade.mu_sig.MuSigTradePersistenceException;
import bisq.trade.mu_sig.MuSigWalletNotSyncedException;
import bisq.trade.mu_sig.MusigdTestFailures;
import bisq.trade.mu_sig.handler.MuSigStepObsoleteException;
import bisq.trade.mu_sig.handler.MuSigStepRefusedException;
import io.grpc.Status;
import io.grpc.StatusRuntimeException;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.time.Duration;
import java.util.Optional;

import static bisq.trade.mu_sig.MuSigCommitPosition.BEFORE_COMMIT_POINT;
import static bisq.trade.mu_sig.MuSigCommitPosition.MARKER_WRITTEN;
import static bisq.trade.mu_sig.MuSigCommitPosition.PAST_COMMIT_POINT;
import static bisq.trade.mu_sig.MuSigStepDecision.ALERT;
import static bisq.trade.mu_sig.MuSigStepDecision.DROP;
import static bisq.trade.mu_sig.MuSigStepDecision.FAIL;
import static bisq.trade.mu_sig.MuSigStepDecision.RECONCILE;
import static bisq.trade.mu_sig.MuSigStepDecision.RETRY;
import static org.assertj.core.api.Assertions.assertThat;

class MuSigStepFailurePolicyTest {
    private static MuSigStepDecision decide(MuSigCommitPosition position, Throwable failure) {
        return MuSigStepFailurePolicy.decide(position, failure, false);
    }

    // R1: before the commit point only a permanent refusal fails the trade
    @Test
    void beforeTheCommitPointOnlyAPermanentRefusalFails() {
        assertThat(decide(BEFORE_COMMIT_POINT, MusigdTestFailures.permanent())).isEqualTo(FAIL);
        assertThat(decide(BEFORE_COMMIT_POINT, MusigdTestFailures.retryable())).isEqualTo(RETRY);
        assertThat(decide(BEFORE_COMMIT_POINT, MusigdTestFailures.maybeApplied())).isEqualTo(RECONCILE);
    }

    // R3: retries before the commit point end at SETUP_TTL
    @Test
    void anExpiredSetupFailsWhateverTheOutcome() {
        assertThat(MuSigStepFailurePolicy.decide(BEFORE_COMMIT_POINT, MusigdTestFailures.retryable(), true))
                .isEqualTo(FAIL);
        assertThat(MuSigStepFailurePolicy.decide(BEFORE_COMMIT_POINT, MusigdTestFailures.maybeApplied(), true))
                .isEqualTo(FAIL);
        // A committed trade does not end at the setup timeout
        assertThat(MuSigStepFailurePolicy.decide(PAST_COMMIT_POINT, MusigdTestFailures.retryable(), true))
                .isEqualTo(RETRY);
        assertThat(MuSigStepFailurePolicy.decide(MARKER_WRITTEN, MusigdTestFailures.retryable(), true))
                .isEqualTo(RETRY);
    }

    // R2 and INV-0009-13: past the commit point no daemon error fails the trade
    @Test
    void pastTheCommitPointNoDaemonErrorFails() {
        assertThat(decide(PAST_COMMIT_POINT, MusigdTestFailures.permanent())).isEqualTo(ALERT);
        assertThat(decide(PAST_COMMIT_POINT, MusigdTestFailures.retryable())).isEqualTo(RETRY);
        assertThat(decide(PAST_COMMIT_POINT, MusigdTestFailures.maybeApplied())).isEqualTo(RECONCILE);
        assertThat(decide(PAST_COMMIT_POINT, MusigdTestFailures.setupAborted())).isEqualTo(ALERT);
        // Without a detail: UNAVAILABLE is MAYBE_APPLIED for a step, UNIMPLEMENTED is permanent
        assertThat(decide(PAST_COMMIT_POINT, Status.UNAVAILABLE.asRuntimeException())).isEqualTo(RECONCILE);
        assertThat(decide(PAST_COMMIT_POINT, Status.DEADLINE_EXCEEDED.asRuntimeException())).isEqualTo(RECONCILE);
        assertThat(decide(PAST_COMMIT_POINT, Status.UNIMPLEMENTED.asRuntimeException())).isEqualTo(ALERT);
    }

    // R1: from the marker on, a permanent refusal is reconciled, as the daemon may have committed SignDepositTx
    @Test
    void afterTheMarkerAPermanentRefusalIsReconciled() {
        assertThat(decide(MARKER_WRITTEN, MusigdTestFailures.permanent())).isEqualTo(RECONCILE);
        assertThat(decide(MARKER_WRITTEN, MusigdTestFailures.retryable())).isEqualTo(RETRY);
        assertThat(decide(MARKER_WRITTEN, MusigdTestFailures.maybeApplied())).isEqualTo(RECONCILE);
    }

    @Test
    void anAbortedSetupFailsUntilTheStateIsPastTheCommitPoint() {
        assertThat(decide(BEFORE_COMMIT_POINT, MusigdTestFailures.setupAborted())).isEqualTo(FAIL);
        assertThat(decide(MARKER_WRITTEN, MusigdTestFailures.setupAborted())).isEqualTo(FAIL);
    }

    // The daemon error is found in the causal chain, as the Fsm wraps the handler's exception
    @Test
    void aWrappedDaemonErrorIsFound() {
        Exception wrapped = new MuSigProtocolException(new RuntimeException(MusigdTestFailures.retryable()));
        assertThat(decide(PAST_COMMIT_POINT, wrapped)).isEqualTo(RETRY);
    }

    // ADR-0009 Open point 13: a local failure ends only a trade before the marker; from the marker on the daemon may
    // have signed, so the trade keeps its state and raises the alert
    @Test
    void aFailureWithoutDaemonErrorFailsOnlyBeforeTheMarker() {
        assertThat(decide(BEFORE_COMMIT_POINT, new IllegalStateException())).isEqualTo(FAIL);
        assertThat(decide(MARKER_WRITTEN, new IllegalStateException("unreadable response"))).isEqualTo(ALERT);
        assertThat(decide(PAST_COMMIT_POINT, new MuSigProtocolException(new IllegalStateException())))
                .isEqualTo(ALERT);
    }

    // A peer message which fails its checks changed nothing: it fails the setup, and from the marker on it is dropped
    @Test
    void aRefusedPeerMessageIsDroppedFromTheMarkerOn() {
        Exception refused = new MuSigProtocolException(
                new MuSigStepRefusedException(new IllegalArgumentException("invalid peer data")));
        assertThat(decide(BEFORE_COMMIT_POINT, refused)).isEqualTo(FAIL);
        assertThat(decide(MARKER_WRITTEN, refused)).isEqualTo(DROP);
        assertThat(decide(PAST_COMMIT_POINT, refused)).isEqualTo(DROP);
    }

    // step-failures.md rule 6a: a step which the daemon's own state made obsolete (a late message G after the daemon's
    // forced close) called the daemon, so it is no refusal, but it is dropped like one
    @Test
    void anObsoleteStepIsDroppedFromTheMarkerOn() {
        Exception obsolete = new MuSigProtocolException(new MuSigStepObsoleteException("closed Forced before G"));
        assertThat(decide(BEFORE_COMMIT_POINT, obsolete)).isEqualTo(FAIL);
        assertThat(decide(MARKER_WRITTEN, obsolete)).isEqualTo(DROP);
        assertThat(decide(PAST_COMMIT_POINT, obsolete)).isEqualTo(DROP);
    }

    // INV-0009-31: a failed completed write happens before the call, so the step can run again
    @Test
    void aFailedWriteBeforeTheCallIsRetried() {
        Exception writeFailure = new MuSigTradePersistenceException("write failed", new IOException("disk full"));
        assertThat(decide(MARKER_WRITTEN, writeFailure)).isEqualTo(RETRY);
        assertThat(decide(PAST_COMMIT_POINT, writeFailure)).isEqualTo(RETRY);
        // A fresh setup whose marker was taken back after the failed write runs the step again
        assertThat(MuSigStepFailurePolicy.decide(BEFORE_COMMIT_POINT, writeFailure, false)).isEqualTo(RETRY);
        assertThat(MuSigStepFailurePolicy.decide(BEFORE_COMMIT_POINT, writeFailure, true)).isEqualTo(FAIL);
    }

    // BI-24: a signing step held back for the wallet sync called nothing, so it runs again until its setup expires
    @Test
    void aSigningStepHeldForTheWalletSyncIsRetried() {
        Exception held = new MuSigProtocolException(new MuSigWalletNotSyncedException("wallet syncs"));
        assertThat(MuSigStepFailurePolicy.decide(BEFORE_COMMIT_POINT, held, false)).isEqualTo(RETRY);
        assertThat(MuSigStepFailurePolicy.decide(BEFORE_COMMIT_POINT, held, true)).isEqualTo(FAIL);
    }

    @Test
    void aTradeUnknownToTheDaemonFailsOnlyBeforeTheMarker() {
        assertThat(MuSigStepFailurePolicy.decideAfterStatus(BEFORE_COMMIT_POINT, Optional.empty(), false))
                .isEqualTo(FAIL);
        assertThat(MuSigStepFailurePolicy.decideAfterStatus(MARKER_WRITTEN, Optional.empty(), false))
                .isEqualTo(ALERT);
        assertThat(MuSigStepFailurePolicy.decideAfterStatus(PAST_COMMIT_POINT, Optional.empty(), false))
                .isEqualTo(ALERT);
        assertThat(MuSigStepFailurePolicy.decideAfterStatus(PAST_COMMIT_POINT,
                Optional.of(status(MuSigDaemonTradeStatus.Status.UNLOADABLE)), false)).isEqualTo(ALERT);
    }

    @Test
    void anAbortedSetupEndsTheTradeAfterTheMarker() {
        Optional<MuSigDaemonTradeStatus> aborted = Optional.of(status(MuSigDaemonTradeStatus.Status.ABORTED));
        assertThat(MuSigStepFailurePolicy.decideAfterStatus(BEFORE_COMMIT_POINT, aborted, false)).isEqualTo(FAIL);
        assertThat(MuSigStepFailurePolicy.decideAfterStatus(MARKER_WRITTEN, aborted, false)).isEqualTo(FAIL);
        assertThat(MuSigStepFailurePolicy.decideAfterStatus(PAST_COMMIT_POINT, aborted, false)).isEqualTo(ALERT);
    }

    // R1: the trade counts as committed until the daemon reports that it never committed SignDepositTx
    @Test
    void aRefusedSigningWhichTheDaemonNeverCommittedEndsTheSetup() {
        Optional<MuSigDaemonTradeStatus> setup = Optional.of(status(MuSigDaemonTradeStatus.Status.SETUP));
        Optional<MuSigDaemonTradeStatus> live = Optional.of(status(MuSigDaemonTradeStatus.Status.LIVE));
        assertThat(MuSigStepFailurePolicy.decideAfterStatus(MARKER_WRITTEN, setup, true)).isEqualTo(FAIL);
        assertThat(MuSigStepFailurePolicy.decideAfterStatus(MARKER_WRITTEN, live, true)).isEqualTo(ALERT);
        // A step in doubt runs again: the daemon answers a completed step from its stored response
        assertThat(MuSigStepFailurePolicy.decideAfterStatus(MARKER_WRITTEN, setup, false)).isEqualTo(RETRY);
    }

    @Test
    void aStepInDoubtOfALiveTradeRunsAgain() {
        for (MuSigDaemonTradeStatus.Status daemonStatus : new MuSigDaemonTradeStatus.Status[]{
                MuSigDaemonTradeStatus.Status.LIVE,
                MuSigDaemonTradeStatus.Status.DEGRADED,
                MuSigDaemonTradeStatus.Status.UNKNOWN}) {
            assertThat(MuSigStepFailurePolicy.decideAfterStatus(PAST_COMMIT_POINT,
                    Optional.of(status(daemonStatus)), false)).as(daemonStatus.name()).isEqualTo(RETRY);
        }
        assertThat(MuSigStepFailurePolicy.decideAfterStatus(BEFORE_COMMIT_POINT,
                Optional.of(status(MuSigDaemonTradeStatus.Status.SETUP)), false)).isEqualTo(RETRY);
    }

    // ADR-0003 D1: a stale fee estimate (InitTrade) and fees above the spend cap (PublishWarningTx) are retryable; the
    // trade keeps its step and the user sees the alert (MuSigTradeAlertTest)
    @Test
    void aStaleFeeEstimateAndTooHighFeesAreRetried() {
        assertThat(MuSigStepFailurePolicy.decide(BEFORE_COMMIT_POINT, MusigdTestFailures.failure(
                Status.Code.FAILED_PRECONDITION, Reason.REASON_FEE_ESTIMATE_STALE, Outcome.OUTCOME_NOT_APPLIED_RETRYABLE),
                false)).isEqualTo(RETRY);
        assertThat(MuSigStepFailurePolicy.decide(BEFORE_COMMIT_POINT, MusigdTestFailures.failure(
                Status.Code.FAILED_PRECONDITION, Reason.REASON_FEE_ESTIMATE_STALE, Outcome.OUTCOME_NOT_APPLIED_RETRYABLE),
                true)).isEqualTo(FAIL);
        assertThat(MuSigStepFailurePolicy.decide(PAST_COMMIT_POINT, MusigdTestFailures.failure(
                Status.Code.FAILED_PRECONDITION, Reason.REASON_FEES_TOO_HIGH, Outcome.OUTCOME_NOT_APPLIED_RETRYABLE),
                false)).isEqualTo(RETRY);
    }

    @Test
    void theRetryDelayDoublesFromOneSecondToOneMinute() {
        assertThat(MuSigStepFailurePolicy.retryDelay(1)).isEqualTo(Duration.ofSeconds(1));
        assertThat(MuSigStepFailurePolicy.retryDelay(2)).isEqualTo(Duration.ofSeconds(2));
        assertThat(MuSigStepFailurePolicy.retryDelay(6)).isEqualTo(Duration.ofSeconds(32));
        assertThat(MuSigStepFailurePolicy.retryDelay(MusigdReason.STORE_LOCKED, 2)).isEqualTo(Duration.ofSeconds(2));
        // A publish refused past the deposit deadline can change only with a block
        assertThat(MuSigStepFailurePolicy.retryDelay(MusigdReason.DEPOSIT_TIMED_OUT, 1))
                .isEqualTo(Duration.ofMinutes(10));
        // SignCustomPayoutTx while the deposit inputs are reclaimed: the answer changes with a block at most
        assertThat(MuSigStepFailurePolicy.retryDelay(MusigdReason.DEPOSIT_RECLAIMING, 1))
                .isEqualTo(Duration.ofMinutes(10));
        assertThat(MuSigStepFailurePolicy.retryDelay(7)).isEqualTo(Duration.ofSeconds(60));
        assertThat(MuSigStepFailurePolicy.retryDelay(Integer.MAX_VALUE)).isEqualTo(Duration.ofSeconds(60));
        assertThat(MuSigStepFailurePolicy.retryDelay(0)).isEqualTo(Duration.ofSeconds(1));
    }

    @Test
    void theSetupExpiresAfterTwentyFourHours() {
        long takeOfferDate = 1_700_000_000_000L;
        long ttl = MuSigStepFailurePolicy.SETUP_TTL.toMillis();
        assertThat(MuSigStepFailurePolicy.isSetupExpired(takeOfferDate, takeOfferDate + ttl - 1)).isFalse();
        assertThat(MuSigStepFailurePolicy.isSetupExpired(takeOfferDate, takeOfferDate + ttl)).isTrue();
    }

    // BT-56: a step refused for wallet funds ends its setup UNFUNDED_SETUP_GRACE after the first failure of that step,
    // long before SETUP_TTL; other reasons wait for SETUP_TTL
    @Test
    void anUnfundedSetupExpiresAnHourAfterTheFirstRefusalOfItsStep() {
        long now = 1_700_000_000_000L;
        long grace = MuSigStepFailurePolicy.UNFUNDED_SETUP_GRACE.toMillis();
        long takeOfferDate = now - 2 * grace;
        MuSigDaemonProblem keptForFunds = new MuSigDaemonProblem("SetupTradeMessage_B", MusigdReason.INSUFFICIENT_FUNDS,
                MusigdOutcome.NOT_APPLIED_RETRYABLE, RETRY, 5, now - grace, now - 1_000, Optional.empty());
        Optional<MusigdReason> noFunds = Optional.of(MusigdReason.INSUFFICIENT_FUNDS);

        assertThat(grace).isEqualTo(Duration.ofHours(1).toMillis());
        assertThat(MuSigStepFailurePolicy.findUnfundedSince(Optional.of(keptForFunds), "SetupTradeMessage_B", noFunds,
                now)).contains(now - grace);
        // A first refusal, or one of another step, starts the grace now
        assertThat(MuSigStepFailurePolicy.findUnfundedSince(Optional.empty(), "SetupTradeMessage_B", noFunds, now))
                .contains(now);
        assertThat(MuSigStepFailurePolicy.findUnfundedSince(Optional.of(keptForFunds), "SetupTradeMessage_C", noFunds,
                now)).contains(now);
        assertThat(MuSigStepFailurePolicy.findUnfundedSince(Optional.of(keptForFunds), "SetupTradeMessage_B",
                Optional.of(MusigdReason.FEE_ESTIMATE_STALE), now)).isEmpty();
        // A step kept for a stale fee estimate since long ago: its first refusal for funds starts the grace now
        MuSigDaemonProblem keptForStaleEstimate = new MuSigDaemonProblem("SetupTradeMessage_B",
                MusigdReason.FEE_ESTIMATE_STALE, MusigdOutcome.NOT_APPLIED_RETRYABLE, RETRY, 50, now - 2 * grace,
                now - 1_000, Optional.empty());
        assertThat(MuSigStepFailurePolicy.findUnfundedSince(Optional.of(keptForStaleEstimate), "SetupTradeMessage_B",
                noFunds, now)).contains(now);

        assertThat(MuSigStepFailurePolicy.isSetupExpired(takeOfferDate, Optional.of(now - grace), now)).isTrue();
        assertThat(MuSigStepFailurePolicy.isSetupExpired(takeOfferDate, Optional.of(now - grace + 1), now)).isFalse();
        assertThat(MuSigStepFailurePolicy.isSetupExpired(takeOfferDate, Optional.empty(), now)).isFalse();
        // SETUP_TTL still ends every setup
        long ttl = MuSigStepFailurePolicy.SETUP_TTL.toMillis();
        assertThat(MuSigStepFailurePolicy.isSetupExpired(now - ttl, Optional.empty(), now)).isTrue();
    }

    private static MuSigDaemonTradeStatus status(MuSigDaemonTradeStatus.Status status) {
        return statusInState(status, "Init");
    }

    // step-failures.md rule 13: the resume of a trade without a kept step
    @Test
    void theResumeEndsAnAbortedSetupAndRaisesTheAlertForATradeAtRisk() {
        Optional<MuSigDaemonTradeStatus> aborted = Optional.of(status(MuSigDaemonTradeStatus.Status.ABORTED, null));
        Optional<MuSigDaemonTradeStatus> setup = Optional.of(status(MuSigDaemonTradeStatus.Status.SETUP, null));
        Optional<MuSigDaemonTradeStatus> live = Optional.of(status(MuSigDaemonTradeStatus.Status.LIVE, null));
        Optional<MuSigDaemonTradeStatus> reorged = Optional.of(status(MuSigDaemonTradeStatus.Status.LIVE, "Reorged"));
        Optional<MuSigDaemonTradeStatus> degraded = Optional.of(status(MuSigDaemonTradeStatus.Status.DEGRADED, null));
        Optional<MuSigDaemonTradeStatus> unloadable =
                Optional.of(status(MuSigDaemonTradeStatus.Status.UNLOADABLE, null));
        Optional<MuSigDaemonTradeStatus> unknown = Optional.of(MuSigDaemonTradeStatus.unknown());

        assertThat(MuSigStepFailurePolicy.decideOnResume(BEFORE_COMMIT_POINT, aborted)).isEqualTo(FAIL);
        assertThat(MuSigStepFailurePolicy.decideOnResume(BEFORE_COMMIT_POINT, Optional.empty())).isEqualTo(RETRY);
        assertThat(MuSigStepFailurePolicy.decideOnResume(BEFORE_COMMIT_POINT, unloadable)).isEqualTo(RETRY);
        assertThat(MuSigStepFailurePolicy.decideOnResume(BEFORE_COMMIT_POINT, setup)).isEqualTo(RETRY);

        assertThat(MuSigStepFailurePolicy.decideOnResume(MARKER_WRITTEN, aborted)).isEqualTo(FAIL);
        assertThat(MuSigStepFailurePolicy.decideOnResume(MARKER_WRITTEN, setup)).isEqualTo(RETRY);
        assertThat(MuSigStepFailurePolicy.decideOnResume(MARKER_WRITTEN, Optional.empty())).isEqualTo(ALERT);

        assertThat(MuSigStepFailurePolicy.decideOnResume(PAST_COMMIT_POINT, live)).isEqualTo(RETRY);
        assertThat(MuSigStepFailurePolicy.decideOnResume(PAST_COMMIT_POINT, unknown)).isEqualTo(RETRY);
        assertThat(MuSigStepFailurePolicy.decideOnResume(PAST_COMMIT_POINT, aborted)).isEqualTo(ALERT);
        assertThat(MuSigStepFailurePolicy.decideOnResume(PAST_COMMIT_POINT, Optional.empty())).isEqualTo(ALERT);
        assertThat(MuSigStepFailurePolicy.decideOnResume(PAST_COMMIT_POINT, unloadable)).isEqualTo(ALERT);
        assertThat(MuSigStepFailurePolicy.decideOnResume(PAST_COMMIT_POINT, degraded)).isEqualTo(ALERT);
        assertThat(MuSigStepFailurePolicy.decideOnResume(PAST_COMMIT_POINT, reorged)).isEqualTo(ALERT);
    }

    // warning-path.md: the trade follows the Warning states and the closures after a Warning Tx into states of its own,
    // so the resume rule raises no alert for them; the trade service raises it only while the trade cannot follow
    // (step-failures.md rule 13). A degraded trade on the Warning path keeps the alert of the degraded trade
    @Test
    void theResumeRaisesNoAlertForADaemonStateOnTheWarningPath() {
        for (String state : MuSigDaemonTradeStatus.WARNING_PATH_STATES) {
            Optional<MuSigDaemonTradeStatus> status =
                    Optional.of(statusInState(MuSigDaemonTradeStatus.Status.LIVE, state));
            assertThat(MuSigStepFailurePolicy.decideOnResume(PAST_COMMIT_POINT, status)).as(state).isEqualTo(RETRY);
            assertThat(MuSigStepFailurePolicy.decideOnResume(MARKER_WRITTEN, status)).as(state).isEqualTo(RETRY);
            assertThat(MuSigStepFailurePolicy.decideOnResume(PAST_COMMIT_POINT,
                    Optional.of(statusInState(MuSigDaemonTradeStatus.Status.DEGRADED, state)))).as(state)
                    .isEqualTo(ALERT);
        }
        for (String state : new String[]{"Deposit", "SellerReadyToRelease", "TradeClosed:Cooperative",
                "TradeClosed:Forced", "TradeClosed:Custom"}) {
            assertThat(MuSigStepFailurePolicy.decideOnResume(PAST_COMMIT_POINT,
                    Optional.of(statusInState(MuSigDaemonTradeStatus.Status.LIVE, state)))).as(state).isEqualTo(RETRY);
        }
    }

    // TRADE_DEGRADED (FAILED_PRECONDITION, permanent) answers every step of a degraded trade which signs or releases a
    // key share: GetNonceShares, GetPartialSignatures, SignDepositTx, PublishDepositTx, SignSwapTx, CloseTrade (but the
    // seller's keyless forced close), PublishWarningTx, BumpFee, SignCustomPayoutTx and CustomCloseTrade. Only a live
    // trade is degraded, so the step keeps its state and the user is alerted; it never fails a committed trade
    @Test
    void aStepOfADegradedTradeIsAlertedAndNeverFailsACommittedTrade() {
        StatusRuntimeException degraded = MusigdTestFailures.failure(Status.Code.FAILED_PRECONDITION,
                Reason.REASON_TRADE_DEGRADED, Outcome.OUTCOME_NOT_APPLIED_PERMANENT);
        Optional<MuSigDaemonTradeStatus> degradedStatus =
                Optional.of(status(MuSigDaemonTradeStatus.Status.DEGRADED, null));

        assertThat(decide(PAST_COMMIT_POINT, degraded)).isEqualTo(ALERT);
        assertThat(decide(MARKER_WRITTEN, degraded)).isEqualTo(RECONCILE);
        assertThat(MuSigStepFailurePolicy.decideAfterStatus(MARKER_WRITTEN, degradedStatus, true)).isEqualTo(ALERT);
        assertThat(MuSigStepFailurePolicy.decideAfterStatus(PAST_COMMIT_POINT, degradedStatus, true)).isEqualTo(ALERT);
        // A setup is never degraded; a daemon which answered so anyway refused the step for good
        assertThat(decide(BEFORE_COMMIT_POINT, degraded)).isEqualTo(FAIL);
    }

    // DEPOSIT_TIMED_OUT (FAILED_PRECONDITION, permanent): PublishDepositTx from the deposit deadline on, with the
    // DepositTx in no block. It never fails the trade by itself, only the trade status RECLAIMED does. The step is
    // kept and runs again, so that the DepositTx goes out if it confirms first (deposit-confirmation.md rule 13)
    @Test
    void aPublishPastTheDepositDeadlineIsRetriedAndNeverFailsTheTrade() {
        StatusRuntimeException timedOut = MusigdTestFailures.failure(Status.Code.FAILED_PRECONDITION,
                Reason.REASON_DEPOSIT_TIMED_OUT, Outcome.OUTCOME_NOT_APPLIED_PERMANENT);

        assertThat(decide(PAST_COMMIT_POINT, timedOut)).isEqualTo(RETRY);
        assertThat(decide(MARKER_WRITTEN, timedOut)).isEqualTo(RETRY);
        assertThat(MuSigStepFailurePolicy.decide(MARKER_WRITTEN, timedOut, true)).isEqualTo(RETRY);
    }

    // ADR-0006 D5, D7: a conflict of the custom payout is an outcome of the chain which the screen explains, not a
    // daemon fault; another error state still alerts
    @Test
    void aCustomPayoutConflictOnResumeIsNoAlert() {
        for (String conflict : new String[]{"ConflictingCustomPayout", "ConflictingSwap"}) {
            MuSigDaemonTradeStatus status = new MuSigDaemonTradeStatus(MuSigDaemonTradeStatus.Status.LIVE,
                    "TradeClosed:Custom", Optional.of(conflict), 3, 0, MuSigDaemonTradeStatus.DepositTimeout.NONE, 0);
            assertThat(MuSigStepFailurePolicy.decideOnResume(PAST_COMMIT_POINT, Optional.of(status)))
                    .as(conflict).isEqualTo(RETRY);
        }
        MuSigDaemonTradeStatus other = new MuSigDaemonTradeStatus(MuSigDaemonTradeStatus.Status.LIVE,
                "DepositTxConfirmed", Optional.of("SomethingElse"), 3, 0, MuSigDaemonTradeStatus.DepositTimeout.NONE, 0);
        assertThat(MuSigStepFailurePolicy.decideOnResume(PAST_COMMIT_POINT, Optional.of(other))).isEqualTo(ALERT);
    }

    // SignCustomPayoutTx answers DEPOSIT_RECLAIMING (retryable) while the deposit inputs are reclaimed: the DepositTx
    // may still confirm and then the same request signs, so the step is kept and retried; it never fails the trade
    @Test
    void aCustomPayoutSignatureRefusedDuringTheReclaimIsRetried() {
        StatusRuntimeException reclaiming = MusigdTestFailures.failure(Status.Code.FAILED_PRECONDITION,
                Reason.REASON_DEPOSIT_RECLAIMING, Outcome.OUTCOME_NOT_APPLIED_RETRYABLE);

        assertThat(decide(PAST_COMMIT_POINT, reclaiming)).isEqualTo(RETRY);
        // The decision holds for any retryable reason; the reason of the wire value 47 sets the block interval
        MusigdReason reason = MuSigStepFailurePolicy.findMusigdException(reclaiming).orElseThrow().getReason();
        assertThat(reason).isEqualTo(MusigdReason.DEPOSIT_RECLAIMING);
        assertThat(MuSigStepFailurePolicy.retryDelay(reason, 1)).isEqualTo(Duration.ofMinutes(10));
    }

    // SignCustomPayoutTx answers DEPOSIT_TIMED_OUT (permanent) once the daemon's deposit timeout reads RECLAIMED. The
    // trade saw its DepositTx confirmed, so no daemon answer fails it: the step is kept at the block interval, and the
    // RECLAIMED report itself raises the daemon status alert (deposit-confirmation.md rule 13)
    @Test
    void aCustomPayoutSignatureRefusedWithTheDepositTimeoutIsRetriedAtTheBlockInterval() {
        StatusRuntimeException timedOut = MusigdTestFailures.failure(Status.Code.FAILED_PRECONDITION,
                Reason.REASON_DEPOSIT_TIMED_OUT, Outcome.OUTCOME_NOT_APPLIED_PERMANENT);

        assertThat(decide(PAST_COMMIT_POINT, timedOut)).isEqualTo(RETRY);
        MusigdReason reason = MuSigStepFailurePolicy.findMusigdException(timedOut).orElseThrow().getReason();
        assertThat(MuSigStepFailurePolicy.retryDelay(reason, 1)).isEqualTo(Duration.ofMinutes(10));
    }

    // GetNonceShares answers INSUFFICIENT_FUNDS (retryable) when the wallet cannot fund the deposit, its fee and the
    // Redirect reserve (ADR-0003 D4 (e)): the setup waits for funds until it expires, then it fails
    @Test
    void aSetupWhichTheWalletCannotFundWaitsUntilItExpires() {
        StatusRuntimeException noFunds = MusigdTestFailures.failure(Status.Code.FAILED_PRECONDITION,
                Reason.REASON_INSUFFICIENT_FUNDS, Outcome.OUTCOME_NOT_APPLIED_RETRYABLE);

        assertThat(decide(BEFORE_COMMIT_POINT, noFunds)).isEqualTo(RETRY);
        assertThat(MuSigStepFailurePolicy.decide(BEFORE_COMMIT_POINT, noFunds, true)).isEqualTo(FAIL);
    }

    // RW-24 (musigd-client.md rule 25a): without a chain engine CloseTrade and CustomCloseTrade send their tx once per
    // call, so a close in doubt must be called again with the same request, also when the daemon already reports the
    // trade as closed
    @Test
    void aCloseInDoubtIsCalledAgainAlsoWhenTheDaemonReportsTheTradeClosed() {
        assertThat(decide(PAST_COMMIT_POINT, MusigdTestFailures.maybeApplied())).isEqualTo(RECONCILE);
        for (String closed : new String[]{"TradeClosed:Cooperative", "TradeClosed:Forced", "TradeClosed:Custom"}) {
            assertThat(MuSigStepFailurePolicy.decideAfterStatus(PAST_COMMIT_POINT,
                    Optional.of(statusInState(MuSigDaemonTradeStatus.Status.LIVE, closed)), false))
                    .as(closed).isEqualTo(RETRY);
        }
    }

    private static MuSigDaemonTradeStatus statusInState(MuSigDaemonTradeStatus.Status status, String state) {
        return new MuSigDaemonTradeStatus(status, state, Optional.empty(), 1, 0,
                MuSigDaemonTradeStatus.DepositTimeout.NONE, 0);
    }

    private static MuSigDaemonTradeStatus status(MuSigDaemonTradeStatus.Status status, String errorState) {
        return new MuSigDaemonTradeStatus(status, "Deposit", Optional.ofNullable(errorState), 1, 0,
                MuSigDaemonTradeStatus.DepositTimeout.NONE, 0);
    }
}

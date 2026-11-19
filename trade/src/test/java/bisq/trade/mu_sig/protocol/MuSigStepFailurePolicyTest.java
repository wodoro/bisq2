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

import bisq.musigd.protobuf.Outcome;
import bisq.musigd.protobuf.Reason;
import bisq.trade.mu_sig.MuSigCommitPosition;
import bisq.trade.mu_sig.MuSigDaemonTradeStatus;
import bisq.trade.mu_sig.MuSigStepDecision;
import bisq.trade.mu_sig.MuSigTradePersistenceException;
import bisq.trade.mu_sig.MuSigWalletNotSyncedException;
import bisq.trade.mu_sig.MusigdTestFailures;
import bisq.trade.mu_sig.handler.MuSigStepRefusedException;
import io.grpc.Status;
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

    private static MuSigDaemonTradeStatus status(MuSigDaemonTradeStatus.Status status) {
        return new MuSigDaemonTradeStatus(status, "Init", Optional.empty(), 1);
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

    private static MuSigDaemonTradeStatus status(MuSigDaemonTradeStatus.Status status, String errorState) {
        return new MuSigDaemonTradeStatus(status, "Deposit", Optional.ofNullable(errorState), 1);
    }
}

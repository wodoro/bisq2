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
import bisq.common.mu_sig.MusigdReserveShortfall;
import bisq.musigd.protobuf.ErrorDetail;
import bisq.musigd.protobuf.Outcome;
import bisq.musigd.protobuf.Reason;
import bisq.musigd.protobuf.ReserveShortfall;
import bisq.trade.mu_sig.protocol.MuSigStepFailurePolicy;
import io.grpc.Status;
import org.junit.jupiter.api.Test;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class MuSigDaemonProblemTest {
    @Test
    void aFailureOfTheSameStepCountsOneMoreAttempt() {
        MuSigDaemonProblem first = MuSigDaemonProblem.next(Optional.empty(), "StepA",
                MuSigStepFailurePolicy.findMusigdException(MusigdTestFailures.retryable()), MuSigStepDecision.RETRY, 100);
        MuSigDaemonProblem second = MuSigDaemonProblem.next(Optional.of(first), "StepA",
                MuSigStepFailurePolicy.findMusigdException(MusigdTestFailures.maybeApplied()), MuSigStepDecision.RECONCILE, 200);
        MuSigDaemonProblem other = MuSigDaemonProblem.next(Optional.of(second), "StepB",
                MuSigStepFailurePolicy.findMusigdException(MusigdTestFailures.retryable()), MuSigStepDecision.RETRY, 300);

        assertThat(first.getAttempts()).isEqualTo(1);
        assertThat(first.getReason()).isEqualTo(MusigdReason.STORE_LOCKED);
        assertThat(second.getAttempts()).isEqualTo(2);
        assertThat(second.getFirstDate()).isEqualTo(100);
        assertThat(second.getLastDate()).isEqualTo(200);
        assertThat(second.getOutcome()).isEqualTo(MusigdOutcome.MAYBE_APPLIED);
        assertThat(other.getAttempts()).isEqualTo(1);
        assertThat(other.getFirstDate()).isEqualTo(300);
    }

    // BT-56: the reason's first date restarts when the reason of the step changes and stays while it does not. The
    // first date of the step and the attempts do not restart. A problem stored without the field reads its first date
    @Test
    void theFirstDateOfAReasonRestartsWhenTheReasonOfTheStepChanges() {
        MuSigDaemonProblem stale = MuSigDaemonProblem.next(Optional.empty(), "StepA",
                MuSigStepFailurePolicy.findMusigdException(failure(Reason.REASON_FEE_ESTIMATE_STALE)),
                MuSigStepDecision.RETRY, 100);
        MuSigDaemonProblem unfunded = MuSigDaemonProblem.next(Optional.of(stale), "StepA",
                MuSigStepFailurePolicy.findMusigdException(failure(Reason.REASON_INSUFFICIENT_FUNDS)),
                MuSigStepDecision.RETRY, 200);
        MuSigDaemonProblem stillUnfunded = MuSigDaemonProblem.next(Optional.of(unfunded), "StepA",
                MuSigStepFailurePolicy.findMusigdException(failure(Reason.REASON_INSUFFICIENT_FUNDS)),
                MuSigStepDecision.RETRY, 300);

        assertThat(stale.getReasonFirstDate()).isEqualTo(100);
        assertThat(unfunded.getFirstDate()).isEqualTo(100);
        assertThat(unfunded.getReasonFirstDate()).isEqualTo(200);
        assertThat(stillUnfunded.getReasonFirstDate()).isEqualTo(200);
        assertThat(stillUnfunded.getAttempts()).isEqualTo(3);
        assertThat(MuSigDaemonProblem.fromProto(stillUnfunded.toProto(false))).isEqualTo(stillUnfunded);
        assertThat(stillUnfunded.withDecision(MuSigStepDecision.ALERT).getReasonFirstDate()).isEqualTo(200);
        assertThat(MuSigDaemonProblem.fromProto(stillUnfunded.toProto(false).toBuilder().clearReasonFirstDate().build())
                .getReasonFirstDate()).isEqualTo(100);
    }

    // A reconciliation which did not decide counts one more attempt of the same failure
    @Test
    void anotherAttemptChangesTheAttemptsAndTheLastDateOnly() {
        MuSigDaemonProblem problem = new MuSigDaemonProblem("StepA", MusigdReason.INVALID_PEER_DATA,
                MusigdOutcome.NOT_APPLIED_PERMANENT, MuSigStepDecision.RECONCILE, 3, 100, 200, 300,
                Optional.of("ab".repeat(32)), Optional.of(new MusigdReserveShortfall(5, 6)));

        MuSigDaemonProblem next = problem.withAnotherAttempt(400);

        assertThat(next.getAttempts()).isEqualTo(4);
        assertThat(next.getLastDate()).isEqualTo(400);
        assertThat(next).usingRecursiveComparison().ignoringFields("attempts", "lastDate").isEqualTo(problem);
        assertThat(MuSigDaemonProblem.fromProto(next.toProto(false))).isEqualTo(next);
    }

    private static io.grpc.StatusRuntimeException failure(Reason reason) {
        return MusigdTestFailures.failure(Status.Code.FAILED_PRECONDITION, reason, Outcome.OUTCOME_NOT_APPLIED_RETRYABLE);
    }

    // ADR-0009: a PublishDepositTx failure after the broadcast is MAYBE_APPLIED with the txid
    @Test
    void theTxIdOfABroadcastInDoubtIsKept() {
        MuSigDaemonProblem problem = MuSigDaemonProblem.next(Optional.empty(), "PublishDepositTxEvent",
                MuSigStepFailurePolicy.findMusigdException(MusigdTestFailures.failure(Status.Code.INTERNAL,
                        ErrorDetail.newBuilder()
                                .setReason(Reason.REASON_RECORD_FAILED)
                                .setOutcome(Outcome.OUTCOME_MAYBE_APPLIED)
                                .setTxid("ab".repeat(32))
                                .build())),
                MuSigStepDecision.RECONCILE, 100);
        MuSigDaemonProblem next = MuSigDaemonProblem.next(Optional.of(problem), "PublishDepositTxEvent",
                MuSigStepFailurePolicy.findMusigdException(MusigdTestFailures.retryable()), MuSigStepDecision.RETRY, 200);

        assertThat(problem.getTxId()).contains("ab".repeat(32));
        assertThat(next.getTxId()).contains("ab".repeat(32));
    }

    // RP-30: the reserve and the missing amount of INSUFFICIENT_FUNDS are kept with the problem and survive a restart
    @Test
    void theReserveShortfallIsKeptAndStored() {
        MuSigDaemonProblem problem = MuSigDaemonProblem.next(Optional.empty(), "SetupTradeMessage_A",
                MuSigStepFailurePolicy.findMusigdException(MusigdTestFailures.failure(Status.Code.FAILED_PRECONDITION,
                        ErrorDetail.newBuilder()
                                .setReason(Reason.REASON_INSUFFICIENT_FUNDS)
                                .setOutcome(Outcome.OUTCOME_NOT_APPLIED_RETRYABLE)
                                .setReserveShortfall(ReserveShortfall.newBuilder().setReserve(3_000).setMissing(55_000))
                                .build())),
                MuSigStepDecision.RETRY, 100);

        assertThat(problem.getReserveShortfall()).contains(new MusigdReserveShortfall(3_000, 55_000));
        assertThat(MuSigDaemonProblem.fromProto(problem.toProto(false))).isEqualTo(problem);
        assertThat(problem.withDecision(MuSigStepDecision.ALERT).getReserveShortfall())
                .isEqualTo(problem.getReserveShortfall());

        // The next answer replaces it, as the wallet's coins changed
        MuSigDaemonProblem next = MuSigDaemonProblem.next(Optional.of(problem), "SetupTradeMessage_A",
                MuSigStepFailurePolicy.findMusigdException(MusigdTestFailures.retryable()), MuSigStepDecision.RETRY, 200);
        assertThat(next.getReserveShortfall()).isEmpty();
    }

    // ErrorDetail.txid leaves the byte order open (ChrisSon15-r2-5)
    @Test
    void aNamedTxIdInEitherByteOrderIsTheSameTx() {
        String txId = "00".repeat(31) + "ff";
        String reversed = "ff" + "00".repeat(31);

        assertThat(problemNaming(Optional.of(txId)).namesAnotherTxThan(txId)).isFalse();
        assertThat(problemNaming(Optional.of(reversed.toUpperCase())).namesAnotherTxThan(txId)).isFalse();
        assertThat(problemNaming(Optional.of("ab".repeat(32))).namesAnotherTxThan(txId)).isTrue();
        assertThat(problemNaming(Optional.of("no txid")).namesAnotherTxThan(txId)).isFalse();
        assertThat(problemNaming(Optional.empty()).namesAnotherTxThan(txId)).isFalse();
    }

    private static MuSigDaemonProblem problemNaming(Optional<String> txId) {
        return new MuSigDaemonProblem("PublishDepositTxEvent", MusigdReason.UNSPECIFIED, MusigdOutcome.MAYBE_APPLIED,
                MuSigStepDecision.RECONCILE, 1, 100, 100, txId);
    }

    @Test
    void aFailedWriteIsAProblemWithoutDaemonError() {
        MuSigDaemonProblem problem = MuSigDaemonProblem.next(Optional.empty(), "StepA", Optional.empty(),
                MuSigStepDecision.RETRY, 100);
        assertThat(problem.getReason()).isEqualTo(MusigdReason.NOT_SENT);
        assertThat(problem.getOutcome()).isEqualTo(MusigdOutcome.NOT_APPLIED_RETRYABLE);
    }

    // A local failure past the marker may follow a daemon call, so its effect is unknown
    @Test
    void aLocalFailureWhichRaisesTheAlertHasAnUnknownEffect() {
        MuSigDaemonProblem problem = MuSigDaemonProblem.next(Optional.empty(), "SetupTradeMessage_D", Optional.empty(),
                MuSigStepDecision.ALERT, 100);
        assertThat(problem.getReason()).isEqualTo(MusigdReason.UNKNOWN);
        assertThat(problem.getOutcome()).isEqualTo(MusigdOutcome.MAYBE_APPLIED);
    }

    @Test
    void theProblemSurvivesTheStore() {
        MuSigDaemonProblem problem = new MuSigDaemonProblem("PublishDepositTxEvent", MusigdReason.STORE_FAILURE,
                MusigdOutcome.MAYBE_APPLIED, MuSigStepDecision.ALERT, 3, 100, 300, Optional.of("txid"));

        assertThat(MuSigDaemonProblem.fromProto(problem.toProto(false))).isEqualTo(problem);
    }

    // A stored value of a newer version keeps the trade going with the most careful meaning
    @Test
    void unknownStoredValuesAreReadCarefully() {
        MuSigDaemonProblem problem = MuSigDaemonProblem.fromProto(bisq.trade.protobuf.MuSigDaemonProblem.newBuilder()
                .setStep("StepA")
                .setReason("NEW_REASON")
                .setOutcome("NEW_OUTCOME")
                .setDecision("NEW_DECISION")
                .build());

        assertThat(problem.getReason()).isEqualTo(MusigdReason.UNKNOWN);
        assertThat(problem.getOutcome()).isEqualTo(MusigdOutcome.MAYBE_APPLIED);
        assertThat(problem.getDecision()).isEqualTo(MuSigStepDecision.ALERT);
        assertThat(problem.getAttempts()).isEqualTo(1);
        assertThat(MuSigDaemonProblem.fromProto(bisq.trade.protobuf.MuSigDaemonProblem.newBuilder()
                .setDecision("FAIL").build()).getDecision()).isEqualTo(MuSigStepDecision.ALERT);
        assertThat(MuSigDaemonProblem.fromProto(bisq.trade.protobuf.MuSigDaemonProblem.newBuilder()
                .setDecision("DROP").build()).getDecision()).isEqualTo(MuSigStepDecision.ALERT);
    }

    @Test
    void aFailedOrDroppedStepIsNoProblemOfATradeWhichGoesOn() {
        assertThatThrownBy(() -> new MuSigDaemonProblem("StepA", MusigdReason.UNKNOWN, MusigdOutcome.MAYBE_APPLIED,
                MuSigStepDecision.FAIL, 1, 0, 0, Optional.empty())).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new MuSigDaemonProblem("StepA", MusigdReason.UNKNOWN, MusigdOutcome.MAYBE_APPLIED,
                MuSigStepDecision.DROP, 1, 0, 0, Optional.empty())).isInstanceOf(IllegalArgumentException.class);
    }
}

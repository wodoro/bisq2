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

import bisq.common.mu_sig.MusigdException;
import bisq.common.mu_sig.MusigdOutcome;
import bisq.common.mu_sig.MusigdReason;
import bisq.common.mu_sig.MusigdReserveShortfall;
import bisq.common.proto.PersistableProto;
import bisq.common.proto.ProtobufUtils;
import bisq.common.util.StringUtils;
import lombok.EqualsAndHashCode;
import lombok.Getter;
import lombok.ToString;

import java.util.Locale;
import java.util.Optional;

import static com.google.common.base.Preconditions.checkArgument;

/**
 * A failed trade step which the trade keeps for a retry, a reconciliation or an alert (ADR-0009 R2). It is persisted
 * with the trade, so a restart keeps the alert and the number of attempts. It holds no daemon description, which can
 * name local wallet or host state.
 */
@Getter
@ToString
@EqualsAndHashCode
public final class MuSigDaemonProblem implements PersistableProto {
    private static final int MAX_STEP_LENGTH = 100;

    // The simple class name of the event whose handler failed
    private final String step;
    private final MusigdReason reason;
    private final MusigdOutcome outcome;
    private final MuSigStepDecision decision;
    private final int attempts;
    private final long firstDate;
    // The first failure of the step with this reason since a failure with another reason. UNFUNDED_SETUP_GRACE counts
    // from it, so that a step kept for another reason first does not shorten the grace (BT-56)
    private final long reasonFirstDate;
    private final long lastDate;
    // The txid which the daemon names, for example of a broadcast in doubt
    private final Optional<String> txId;
    // What the wallet lacked for a setup refused with INSUFFICIENT_FUNDS, shown to the user (RP-30)
    private final Optional<MusigdReserveShortfall> reserveShortfall;

    public MuSigDaemonProblem(String step,
                              MusigdReason reason,
                              MusigdOutcome outcome,
                              MuSigStepDecision decision,
                              int attempts,
                              long firstDate,
                              long lastDate,
                              Optional<String> txId) {
        this(step, reason, outcome, decision, attempts, firstDate, lastDate, txId, Optional.empty());
    }

    public MuSigDaemonProblem(String step,
                              MusigdReason reason,
                              MusigdOutcome outcome,
                              MuSigStepDecision decision,
                              int attempts,
                              long firstDate,
                              long lastDate,
                              Optional<String> txId,
                              Optional<MusigdReserveShortfall> reserveShortfall) {
        this(step, reason, outcome, decision, attempts, firstDate, firstDate, lastDate, txId, reserveShortfall);
    }

    public MuSigDaemonProblem(String step,
                              MusigdReason reason,
                              MusigdOutcome outcome,
                              MuSigStepDecision decision,
                              int attempts,
                              long firstDate,
                              long reasonFirstDate,
                              long lastDate,
                              Optional<String> txId,
                              Optional<MusigdReserveShortfall> reserveShortfall) {
        checkArgument(decision != MuSigStepDecision.FAIL && decision != MuSigStepDecision.DROP,
                "Only a kept step is a daemon problem of a trade which goes on");
        checkArgument(attempts >= 1, "attempts must be positive");
        this.step = StringUtils.truncate(step, MAX_STEP_LENGTH);
        this.reason = reason;
        this.outcome = outcome;
        this.decision = decision;
        this.attempts = attempts;
        this.firstDate = firstDate;
        this.reasonFirstDate = reasonFirstDate;
        this.lastDate = lastDate;
        this.txId = txId.map(id -> StringUtils.truncate(id, MAX_STEP_LENGTH));
        this.reserveShortfall = reserveShortfall;
    }

    /**
     * The problem after another failure of a step. A failure of the same step counts one more attempt; a failure of
     * another step starts a new count. A failure with another reason than the previous one of the step starts the
     * reason's first date anew.
     *
     * @param previous    The problem which the trade had before, if any
     * @param daemonError The daemon error, empty for a local failure: a RETRY is then a failed write before the call,
     *                    which sent nothing, and an ALERT a failure whose effect on the daemon is unknown
     */
    public static MuSigDaemonProblem next(Optional<MuSigDaemonProblem> previous,
                                          String step,
                                          Optional<MusigdException> daemonError,
                                          MuSigStepDecision decision,
                                          long now) {
        Optional<MuSigDaemonProblem> sameStep = previous.filter(problem -> problem.getStep().equals(step));
        boolean nothingSent = decision == MuSigStepDecision.RETRY;
        MusigdReason reason = daemonError.map(MusigdException::getReason)
                .orElse(nothingSent ? MusigdReason.NOT_SENT : MusigdReason.UNKNOWN);
        long reasonFirstDate = sameStep.filter(problem -> problem.getReason() == reason)
                .map(MuSigDaemonProblem::getReasonFirstDate)
                .orElse(now);
        MusigdOutcome outcome = daemonError.map(MusigdException::getOutcome)
                .orElse(nothingSent ? MusigdOutcome.NOT_APPLIED_RETRYABLE : MusigdOutcome.MAYBE_APPLIED);
        return new MuSigDaemonProblem(step,
                reason,
                outcome,
                decision,
                sameStep.map(problem -> problem.getAttempts() + 1).orElse(1),
                sameStep.map(MuSigDaemonProblem::getFirstDate).orElse(now),
                reasonFirstDate,
                now,
                daemonError.flatMap(MusigdException::getTxId)
                        .or(() -> sameStep.flatMap(MuSigDaemonProblem::getTxId)),
                // The latest answer: a change of the wallet's coins changes what is missing
                daemonError.flatMap(MusigdException::getReserveShortfall));
    }

    /**
     * Whether the daemon names a txid which is not the given one. ErrorDetail.txid leaves the byte order open, so the
     * txid in either order counts as the same. A value which is no txid names nothing.
     */
    public boolean namesAnotherTxThan(String expectedTxId) {
        return txId.map(named -> named.toLowerCase(Locale.ROOT))
                .filter(MuSigDepositTxStatus::isTxId)
                .filter(named -> MuSigDepositTxStatus.isTxId(expectedTxId))
                .filter(named -> !named.equals(expectedTxId) && !named.equals(reverseBytes(expectedTxId)))
                .isPresent();
    }

    private static String reverseBytes(String hex) {
        StringBuilder reversed = new StringBuilder(hex.length());
        for (int i = hex.length() - 2; i >= 0; i -= 2) {
            reversed.append(hex, i, i + 2);
        }
        return reversed.toString();
    }

    public MuSigDaemonProblem withDecision(MuSigStepDecision decision) {
        return new MuSigDaemonProblem(step, reason, outcome, decision, attempts, firstDate, reasonFirstDate, lastDate,
                txId, reserveShortfall);
    }

    /**
     * The problem with another decision and outcome, for example a failure over a step in doubt which keeps the doubt.
     */
    public MuSigDaemonProblem withDecisionAndOutcome(MuSigStepDecision decision, MusigdOutcome outcome) {
        return new MuSigDaemonProblem(step, reason, outcome, decision, attempts, firstDate, reasonFirstDate, lastDate,
                txId, reserveShortfall);
    }

    /**
     * The problem after a reconciliation which did not decide, so that the trade still waits for its daemon.
     */
    public MuSigDaemonProblem withAnotherAttempt(long now) {
        return new MuSigDaemonProblem(step, reason, outcome, decision, attempts + 1, firstDate, reasonFirstDate, now,
                txId, reserveShortfall);
    }

    @Override
    public bisq.trade.protobuf.MuSigDaemonProblem.Builder getBuilder(boolean serializeForHash) {
        bisq.trade.protobuf.MuSigDaemonProblem.Builder builder = bisq.trade.protobuf.MuSigDaemonProblem.newBuilder()
                .setStep(step)
                .setReason(reason.name())
                .setOutcome(outcome.name())
                .setDecision(decision.name())
                .setAttempts(attempts)
                .setFirstDate(firstDate)
                .setReasonFirstDate(reasonFirstDate)
                .setLastDate(lastDate);
        txId.ifPresent(builder::setTxId);
        reserveShortfall.ifPresent(shortfall -> builder.setReserveShortfall(
                bisq.trade.protobuf.MuSigReserveShortfall.newBuilder()
                        .setReserve(shortfall.reserve())
                        .setMissing(shortfall.missing())));
        return builder;
    }

    @Override
    public bisq.trade.protobuf.MuSigDaemonProblem toProto(boolean serializeForHash) {
        return unsafeToProto(serializeForHash);
    }

    public static MuSigDaemonProblem fromProto(bisq.trade.protobuf.MuSigDaemonProblem proto) {
        // A stored decision which this version does not know is kept as an alert, which retries only on a restart
        MuSigStepDecision decision = ProtobufUtils.enumFromProto(MuSigStepDecision.class, proto.getDecision(),
                MuSigStepDecision.ALERT);
        return new MuSigDaemonProblem(proto.getStep(),
                ProtobufUtils.enumFromProto(MusigdReason.class, proto.getReason(), MusigdReason.UNKNOWN),
                ProtobufUtils.enumFromProto(MusigdOutcome.class, proto.getOutcome(), MusigdOutcome.MAYBE_APPLIED),
                decision == MuSigStepDecision.FAIL || decision == MuSigStepDecision.DROP ? MuSigStepDecision.ALERT : decision,
                Math.max(1, proto.getAttempts()),
                proto.getFirstDate(),
                proto.hasReasonFirstDate() ? proto.getReasonFirstDate() : proto.getFirstDate(),
                proto.getLastDate(),
                proto.hasTxId() ? Optional.of(proto.getTxId()) : Optional.empty(),
                proto.hasReserveShortfall() ? toReserveShortfall(proto.getReserveShortfall()) : Optional.empty());
    }

    // A damaged stored value is dropped, as the shortfall is only shown
    private static Optional<MusigdReserveShortfall> toReserveShortfall(bisq.trade.protobuf.MuSigReserveShortfall proto) {
        if (proto.getReserve() < 0 || proto.getMissing() < 0) {
            return Optional.empty();
        }
        return Optional.of(new MusigdReserveShortfall(proto.getReserve(), proto.getMissing()));
    }
}

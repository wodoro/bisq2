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

import bisq.trade.MuSigDisputeState;
import bisq.trade.mu_sig.MuSigCustomPayoutEligibility;
import bisq.trade.mu_sig.MuSigDaemonProblem;
import bisq.trade.mu_sig.MuSigDaemonTradeStatus;
import bisq.trade.mu_sig.MuSigTrade;

import java.time.Duration;
import java.util.EnumSet;
import java.util.Optional;
import java.util.Set;

/**
 * Decides the reconciliation of an acceptance of the mediation result whose signing step is kept in doubt
 * (step-failures.md rule 11c). The earlier signing call may still sign in musigd, so the hold of the rejection ends
 * only on a fact: the acceptance can never be signed any more, musigd is in a state in which it signs no payout, or
 * musigd holds no payout and no earlier call can still sign one. For the last, musigd of API minor 1 or later signs no
 * custom payout later than 60 s after the call arrived, and GetTradeStatus takes the lock of the trade under which a
 * call signs (bisq-musig ADR-0006 D4, ADR-0004 D7). So two reads without a payout, the second sent at least
 * {@link #FENCE} after the first was answered, with no acceptance run between them, show that no call of this app can
 * still sign. The channel refuses an older daemon (MusigdChannel.REQUIRED_API_MINOR). Pure: the trade service applies
 * it under the monitor of the trade.
 */
public final class MuSigAcceptanceDoubt {
    // The 60 s of musigd from the arrival of a signing call, plus 15 s for its way from the socket to the handler on
    // the loopback interface and for scheduling
    public static final Duration FENCE = Duration.ofSeconds(75);
    private static final Set<MuSigDisputeState> ARBITRATION_STATES = EnumSet.of(
            MuSigDisputeState.ARBITRATION_REQUESTED,
            MuSigDisputeState.ARBITRATION_OPEN,
            MuSigDisputeState.ARBITRATION_CLOSED);

    public enum Decision {
        // The doubt ends: the record and its timer are cleared, also of an alert in doubt
        RELEASE,
        // The doubt stays; a kept absent read stays kept
        KEEP,
        // The doubt stays, and this read is the first absent read of a new run
        KEEP_AS_FIRST_ABSENT_READ,
        // The doubt stays, and a kept absent read no longer counts
        KEEP_AND_FORGET_ABSENT_READ
    }

    /**
     * The first status read without a payout of an unbroken run: when its answer came, the count of acceptances before
     * it was sent, and the record it reconciled.
     */
    public record AbsentRead(long answeredNanos, long acceptanceRuns, MuSigDaemonProblem record) {
    }

    /**
     * The status read of one reconciliation, with the monotonic time before its call and after its answer, and the
     * count and the pending acceptance of the protocol before its call.
     */
    public record Read(MuSigDaemonTradeStatus status,
                       long sentNanos,
                       long answeredNanos,
                       long acceptanceRunsBeforeSend,
                       boolean acceptancePendingBeforeSend) {
    }

    private MuSigAcceptanceDoubt() {
    }

    /**
     * Whether the acceptance can never be signed any more, which needs no daemon fact: the trade left the signing
     * states, a trader rejected the result, the trader's own PSBT is stored, the dispute went to arbitration, or the
     * closed mediation's result cannot be signed (its data is set once). A reopened mediation is not final: it can
     * close again with the stored result.
     */
    public static boolean isImpossibleForGood(MuSigTrade trade) {
        MuSigDisputeState disputeState = trade.getTradeDispute().getDisputeState();
        return !MuSigCustomPayoutEligibility.SIGNING_STATES.contains(trade.getTradeState())
                || trade.getMyself().isMediationResultRejected()
                || trade.getPeer().isMediationResultRejected()
                || trade.getMyself().getCustomPayoutData().isPresent()
                || ARBITRATION_STATES.contains(disputeState)
                || (disputeState == MuSigDisputeState.MEDIATION_CLOSED && !MuSigCustomPayoutEligibility.canSign(trade));
    }

    /**
     * Decides after a read of a known trade. A status other than live or degraded (setup, or a value unknown to bisq2
     * such as "unsettled") and a state unknown to bisq2 are no read: they keep the doubt and break no run. A payout
     * keeps the doubt, as the replay records it (or the reopened mediation waits), and ends the run, as does a
     * pending acceptance, which the queue runs again. A payout which no replay can record does not reach this: the
     * trade service releases the doubt for it before (MuSigCustomPayoutEligibility.hasUnrecordableSignature).
     *
     * @param record                The record which the read reconciled, still the trade's
     * @param acceptanceRunsNow     The count of acceptances of the protocol at the decision
     * @param acceptancePendingNow  Whether an acceptance is queued, deferred or in flight at the decision
     * @param firstAbsentRead       The kept first absent read of the trade, if any
     */
    public static Decision decide(Read read,
                                  MuSigDaemonProblem record,
                                  long acceptanceRunsNow,
                                  boolean acceptancePendingNow,
                                  Optional<AbsentRead> firstAbsentRead) {
        MuSigDaemonTradeStatus status = read.status();
        if (status.status() != MuSigDaemonTradeStatus.Status.LIVE
                && status.status() != MuSigDaemonTradeStatus.Status.DEGRADED) {
            return Decision.KEEP;
        }
        if (status.customPayout().isPresent() || acceptancePendingNow) {
            return Decision.KEEP_AND_FORGET_ABSENT_READ;
        }
        if (status.isPastCustomPayoutSigning()) {
            return Decision.RELEASE;
        }
        if (!status.isCustomPayoutSignable()) {
            return Decision.KEEP;
        }
        boolean runHolds = firstAbsentRead
                .filter(first -> first.record().equals(record) && first.acceptanceRuns() == acceptanceRunsNow)
                .isPresent();
        if (runHolds) {
            boolean fenced = read.sentNanos() - firstAbsentRead.get().answeredNanos() >= FENCE.toNanos();
            return fenced ? Decision.RELEASE : Decision.KEEP;
        }
        boolean nothingRanDuringTheRead = !read.acceptancePendingBeforeSend()
                && read.acceptanceRunsBeforeSend() == acceptanceRunsNow;
        return nothingRanDuringTheRead ? Decision.KEEP_AS_FIRST_ABSENT_READ : Decision.KEEP_AND_FORGET_ABSENT_READ;
    }
}

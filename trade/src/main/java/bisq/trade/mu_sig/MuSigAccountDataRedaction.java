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
 * FITNESS FOR A PARTICULAR PURPOSE. See the GNU Affero General Public License
 * for more details.
 *
 * You should have received a copy of the GNU Affero General Public License
 * along with Bisq. If not, see <http://www.gnu.org/licenses/>.
 */

package bisq.trade.mu_sig;

import bisq.trade.MuSigDisputeState;
import bisq.trade.mu_sig.protocol.MuSigTradeState;

import java.util.EnumSet;
import java.util.Set;
import java.util.concurrent.TimeUnit;

/**
 * Which finished trades lose the payment account data of both traders and their queued trade messages, some days after
 * the trade as the user's setting defines (closed-trades.md rule 13g). The gate reads persisted fields only; the
 * daemon's status can only exclude a trade. A closure which musigd can still replace with a closure of the Warning path
 * needs, in addition, a positive report of a read in the same run ({@link #isPositiveClosureReport}).
 */
final class MuSigAccountDataRedaction {
    // A trade which never completed has no completed date, so its take offer date counts, with the setting held in
    // these bounds (as in Bisq Easy)
    private static final int MIN_NUM_DAYS_WITHOUT_COMPLETED_DATE = 45;
    private static final int MAX_NUM_DAYS_WITHOUT_COMPLETED_DATE = 90;
    // The closures whose data may be removed: the cooperative, forced and custom closes, and a failed trade which is
    // not dispute evidence. Every closure of the Warning path keeps its data. An explicit set, so that a new final
    // state needs a decision
    private static final Set<MuSigTradeState> REDACTABLE_CLOSURES = EnumSet.of(
            MuSigTradeState.BUYER_CLOSED_TRADE,
            MuSigTradeState.SELLER_CLOSED_TRADE,
            MuSigTradeState.BUYER_FORCE_CLOSED_TRADE,
            MuSigTradeState.SELLER_FORCE_CLOSED_TRADE,
            MuSigTradeState.CUSTOM_PAYOUT_CLOSED_TRADE,
            MuSigTradeState.FAILED,
            MuSigTradeState.FAILED_AT_PEER);
    // The dispute states which do not hold the data back by themselves: a requested, open or reopened case can ask for
    // the payment details (MuSigTradeDisputeService), and mayACaseAskForThePaymentDetails adds a closed mediation with
    // a rejected result. An explicit set, so that a new dispute state keeps the data until it has a decision
    private static final Set<MuSigDisputeState> REDACTABLE_DISPUTE_STATES = EnumSet.of(
            MuSigDisputeState.NO_DISPUTE,
            MuSigDisputeState.MEDIATION_CLOSED,
            MuSigDisputeState.ARBITRATION_CLOSED);
    // The closures of musigd (state.rs) which no Warning Tx caused
    private static final Set<String> CLOSURES_WITHOUT_WARNING_TX = Set.of(
            MuSigDaemonTradeStatus.COOPERATIVE_CLOSE_STATE,
            MuSigDaemonTradeStatus.FORCED_CLOSE_STATE,
            MuSigDaemonTradeStatus.CUSTOM_CLOSE_STATE);

    private MuSigAccountDataRedaction() {
    }

    /**
     * Whether the persisted fields of the trade let its data be removed at {@code now}. A trade of a changeable closure
     * ({@link #needsClosureRead}) also needs a positive report.
     */
    static boolean isDue(MuSigTrade trade, int numDays, long now) {
        MuSigTradeState state = trade.getTradeState();
        return state != null
                && state.isFinalState()
                && REDACTABLE_CLOSURES.contains(trade.getClosureState())
                && !trade.isOnTheWarningPath()
                && !MuSigClosedTrade.isDisputeEvidence(trade)
                && !mayACaseAskForThePaymentDetails(trade)
                && isOldEnough(trade, numDays, now)
                && hasDataToRemove(trade);
    }

    /**
     * Whether musigd can still replace the closure of the trade from the chain (bisq-musig ADR-0004 D6). A closure of
     * the Warning path which a read stored before is the closure of the trade and needs no read.
     */
    static boolean needsClosureRead(MuSigTrade trade) {
        return MuSigDaemonClosure.mayChangeClosure(trade.getClosureState());
    }

    /**
     * Whether the status proves that the closure can no longer change: a live trade without an error state, closed
     * without a Warning Tx, and no Warning Tx can confirm any more ({@code warningObligationsEnded}). Every other
     * status proves nothing, also an unknown or an older one.
     */
    static boolean isPositiveClosureReport(MuSigDaemonTradeStatus status) {
        return status.status() == MuSigDaemonTradeStatus.Status.LIVE
                && status.errorState().isEmpty()
                && CLOSURES_WITHOUT_WARNING_TX.contains(status.state())
                && status.warningObligationsEnded();
    }

    // A requested, open or reopened case can, and so can the arbitration of a closed mediation whose result a trader
    // rejected (MuSigTradeDisputeService.requestArbitration accepts MEDIATION_CLOSED), until the arbitration closed
    private static boolean mayACaseAskForThePaymentDetails(MuSigTrade trade) {
        MuSigDisputeState disputeState = trade.getTradeDispute().getDisputeState();
        return !REDACTABLE_DISPUTE_STATES.contains(disputeState)
                || (disputeState == MuSigDisputeState.MEDIATION_CLOSED
                && (trade.getMyself().isMediationResultRejected() || trade.getPeer().isMediationResultRejected()));
    }

    private static boolean isOldEnough(MuSigTrade trade, int numDays, long now) {
        return trade.getTradeCompletedDate()
                .map(completedDate -> completedDate < now - TimeUnit.DAYS.toMillis(numDays))
                .orElseGet(() -> {
                    int clampedNumDays = Math.max(MIN_NUM_DAYS_WITHOUT_COMPLETED_DATE,
                            Math.min(MAX_NUM_DAYS_WITHOUT_COMPLETED_DATE, numDays));
                    return trade.getTakeOfferDate() < now - TimeUnit.DAYS.toMillis(clampedNumDays);
                });
    }

    private static boolean hasDataToRemove(MuSigTrade trade) {
        return trade.getMyself().getAccountPayload().isPresent()
                || trade.getPeer().getAccountPayload().isPresent()
                || !trade.getEventQueue().isEmpty();
    }
}

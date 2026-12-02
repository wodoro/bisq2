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

import bisq.common.fsm.Event;
import bisq.trade.mu_sig.events.buyer.BuyersCloseTradeTimeoutEvent;
import bisq.trade.mu_sig.events.mediation.CustomPayoutClosedEvent;
import bisq.trade.mu_sig.events.seller.SellersCloseTradeTimeoutEvent;
import bisq.trade.mu_sig.events.warning_path.MuSigWarningPathEvent;
import bisq.trade.mu_sig.events.warning_path.OwnClaimClosedEvent;
import bisq.trade.mu_sig.events.warning_path.OwnRedirectClosedEvent;
import bisq.trade.mu_sig.events.warning_path.OwnWarningTxPostedEvent;
import bisq.trade.mu_sig.events.warning_path.PeersClaimClosedEvent;
import bisq.trade.mu_sig.events.warning_path.PeersRedirectClosedEvent;
import bisq.trade.mu_sig.events.warning_path.PeersWarningTxSeenEvent;
import bisq.trade.mu_sig.events.warning_path.PenaltyClosedEvent;
import bisq.trade.mu_sig.protocol.MuSigTradeState;

import java.util.EnumSet;
import java.util.Optional;
import java.util.Set;

/**
 * Which closure of the daemon a waiting trade follows (bisq-musig ADR-0005 D1, ADR-0006 D5 and D7). musigd closes a
 * trade from the chain, so a trade which waits for a message of the peer that may never come ends when the daemon
 * reports the closure:
 * <ul>
 *     <li>a trader waiting for the cooperative close (the buyer after message E, the seller after message F), whose
 *     daemon closed the trade Forced, moves to its forced closure;</li>
 *     <li>a trader in CUSTOM_PAYOUT_SIGNED whose daemon closed the trade Custom moves to CUSTOM_PAYOUT_CLOSED_TRADE;</li>
 *     <li>a buyer in CUSTOM_PAYOUT_SIGNED whose daemon closed the trade Forced, because the seller's Swap Tx confirmed,
 *     moves to BUYER_FORCE_CLOSED_TRADE (the buyer signed a custom payout after message E and the seller
 *     confirmed the receipt, so each waited for the other). The seller in that sequence is in
 *     SELLER_CONFIRMED_PAYMENT_RECEIPT and exits by its Swap Tx;</li>
 *     <li>a trader past the commit point whose daemon is on the Warning path moves to the Warning state or the closure of
 *     it (warning-path.md). The daemon's names are of the buyer and the seller, the trade's are relative to the
 *     trader. A trader in its own Warning state whose daemon closed the trade Custom (ConflictingCustomPayout: the
 *     signed custom payout confirmed instead of the own Warning Tx) moves to CUSTOM_PAYOUT_CLOSED_TRADE.</li>
 * </ul>
 * A function of the state, the role and the status only, so that the trade service and the tests share it.
 */
public final class MuSigDaemonClosure {
    private static final String CLOSED = MuSigDaemonTradeStatus.CLOSURE_STATE_PREFIX;
    // The closures which a later closure of the Warning path can replace (ADR-0004 D6): a Swap Tx or a Custom Payout Tx
    // which did not confirm before the peer's Warning Tx, or a key share which the peer used after its own Warning Tx
    private static final Set<MuSigTradeState> CHANGEABLE_CLOSURES = EnumSet.of(
            MuSigTradeState.BUYER_CLOSED_TRADE,
            MuSigTradeState.SELLER_CLOSED_TRADE,
            MuSigTradeState.BUYER_FORCE_CLOSED_TRADE,
            MuSigTradeState.SELLER_FORCE_CLOSED_TRADE,
            MuSigTradeState.CUSTOM_PAYOUT_CLOSED_TRADE);
    // The closures of musigd (state.rs) which no Warning Tx caused
    private static final Set<String> CLOSURES_WITHOUT_WARNING_TX = Set.of(
            MuSigDaemonTradeStatus.COOPERATIVE_CLOSE_STATE,
            MuSigDaemonTradeStatus.FORCED_CLOSE_STATE,
            MuSigDaemonTradeStatus.CUSTOM_CLOSE_STATE);

    private MuSigDaemonClosure() {
    }

    public static Optional<Event> findClosureEvent(MuSigTradeState state,
                                                   boolean isBuyer,
                                                   MuSigDaemonTradeStatus status) {
        if (isWaitingForClosure(state, isBuyer) && status.isForceClosed()) {
            return Optional.of(isBuyer ? new BuyersCloseTradeTimeoutEvent() : new SellersCloseTradeTimeoutEvent());
        }
        if (state == MuSigTradeState.CUSTOM_PAYOUT_SIGNED) {
            if (status.isCustomClosed()) {
                return Optional.of(new CustomPayoutClosedEvent());
            }
            if (isBuyer && status.isForceClosed()) {
                return Optional.of(new BuyersCloseTradeTimeoutEvent());
            }
        }
        if (state == MuSigTradeState.OWN_WARNING_TX_POSTED && status.isCustomClosed()) {
            return Optional.of(new CustomPayoutClosedEvent());
        }
        if (state.isPastCommitPoint() && !state.isFinalState()) {
            return findWarningPathEvent(isBuyer, status)
                    .filter(event -> event.getTargetState().getOrdinal() > state.getOrdinal())
                    .map(Event.class::cast);
        }
        return Optional.empty();
    }

    /**
     * The state of the trade for the daemon's state on the Warning path, empty for any other daemon state.
     */
    public static Optional<MuSigTradeState> findWarningPathState(boolean isBuyer, MuSigDaemonTradeStatus status) {
        return findWarningPathEvent(isBuyer, status).map(MuSigWarningPathEvent::getTargetState);
    }

    /**
     * Whether the trade shows the daemon's state on the Warning path: it reached that state, or a closure which a
     * later closure of the daemon replaced (findChangedClosure). Otherwise it cannot follow now, for example while a
     * trading restriction holds it back, and the user must be told (step-failures.md rule 13).
     */
    public static boolean isFollowing(MuSigTradeState state,
                                      Optional<MuSigTradeState> warningPathClosure,
                                      boolean isBuyer,
                                      MuSigDaemonTradeStatus status) {
        Optional<MuSigTradeState> target = findWarningPathState(isBuyer, status);
        return target.isPresent() && (target.get() == state || target.equals(warningPathClosure));
    }

    /**
     * For a closed trade: the closure of the Warning path which replaced its closure in the daemon (ADR-0004 D6), for
     * example the Redirect Tx of the seller whose Swap Tx did not confirm before the buyer's Warning Tx. musigd moves a
     * closure only up in its order, and only from the cooperative, forced and custom closures.
     */
    public static Optional<MuSigTradeState> findChangedClosure(MuSigTradeState state,
                                                               boolean isBuyer,
                                                               MuSigDaemonTradeStatus status) {
        if (!CHANGEABLE_CLOSURES.contains(state)) {
            return Optional.empty();
        }
        return findWarningPathState(isBuyer, status).filter(MuSigTradeState::isWarningPathClosure);
    }

    public static boolean mayChangeClosure(MuSigTradeState state) {
        return CHANGEABLE_CLOSURES.contains(state);
    }

    /**
     * Whether the status proves that the closure can no longer change: a live trade without an error state, closed
     * without a Warning Tx, and no Warning Tx can confirm any more ({@code warningObligationsEnded}). Every other
     * status proves nothing, also an unknown or an older one.
     */
    public static boolean isFinalClosureReport(MuSigDaemonTradeStatus status) {
        return status.status() == MuSigDaemonTradeStatus.Status.LIVE
                && status.errorState().isEmpty()
                && CLOSURES_WITHOUT_WARNING_TX.contains(status.state())
                && status.warningObligationsEnded();
    }

    private static Optional<MuSigWarningPathEvent> findWarningPathEvent(boolean isBuyer,
                                                                        MuSigDaemonTradeStatus status) {
        String own = isBuyer ? "Buyers" : "Sellers";
        String peers = isBuyer ? "Sellers" : "Buyers";
        String state = status.state();
        if (state.equals(own + "Warning")) {
            return Optional.of(new OwnWarningTxPostedEvent());
        } else if (state.equals(peers + "Warning")) {
            return Optional.of(new PeersWarningTxSeenEvent());
        } else if (state.equals(CLOSED + own + "Redirect")) {
            return Optional.of(new OwnRedirectClosedEvent());
        } else if (state.equals(CLOSED + peers + "Redirect")) {
            return Optional.of(new PeersRedirectClosedEvent());
        } else if (state.equals(CLOSED + own + "Claim")) {
            return Optional.of(new OwnClaimClosedEvent());
        } else if (state.equals(CLOSED + peers + "Claim")) {
            return Optional.of(new PeersClaimClosedEvent());
        } else if (state.equals(CLOSED + "Penalty")) {
            return Optional.of(new PenaltyClosedEvent());
        }
        return Optional.empty();
    }

    /**
     * The states which wait for the peer's closing message, so that the close timeout runs (close-timeouts.md).
     */
    public static boolean isWaitingForClosure(MuSigTradeState state, boolean isBuyer) {
        return isBuyer ? state == MuSigTradeState.BUYER_INITIATED_PAYMENT
                : state == MuSigTradeState.SELLER_CONFIRMED_PAYMENT_RECEIPT;
    }
}

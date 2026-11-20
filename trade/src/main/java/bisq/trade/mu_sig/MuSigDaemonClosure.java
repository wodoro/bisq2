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
import bisq.trade.mu_sig.protocol.MuSigTradeState;

import java.util.Optional;

/**
 * Which closure of the daemon a waiting trade follows (ADR-0005 D1, ADR-0006 D5 and D7). musigd closes a trade from the
 * chain, so a trade which waits for a message of the peer that may never come ends when the daemon reports the
 * closure:
 * <ul>
 *     <li>a trader waiting for the cooperative close (the buyer after message E, the seller after message F), whose
 *     daemon closed the trade Forced, moves to its forced closure;</li>
 *     <li>a trader in CUSTOM_PAYOUT_SIGNED whose daemon closed the trade Custom moves to CUSTOM_PAYOUT_CLOSED_TRADE;</li>
 *     <li>a buyer in CUSTOM_PAYOUT_SIGNED whose daemon closed the trade Forced, because the seller's Swap Tx confirmed,
 *     moves to BUYER_FORCE_CLOSED_TRADE (DR-06: the buyer signed a custom payout after message E and the seller
 *     confirmed the receipt, so each waited for the other). The seller in that sequence is in
 *     SELLER_CONFIRMED_PAYMENT_RECEIPT and exits by its Swap Tx.</li>
 * </ul>
 * A function of the state, the role and the status only, so that the trade service and the tests share it.
 */
public final class MuSigDaemonClosure {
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

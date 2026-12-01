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

package bisq.trade.mu_sig.events.buyer;

import bisq.trade.ServiceProvider;
import bisq.trade.mu_sig.MuSigTrade;
import bisq.trade.mu_sig.handler.MuSigTradeEventHandler;

/**
 * The buyer did not get message F within the close timeout, and musigd reported that it closed the trade from the
 * seller's SwapTx on the chain (bisq-musig ADR-0005 D1). The trade service checks this before it fires the event, so
 * the handler has nothing to call: the daemon closed the trade already.
 */
public final class BuyersCloseTradeTimeoutEventHandler extends MuSigTradeEventHandler<MuSigTrade, BuyersCloseTradeTimeoutEvent> {
    public BuyersCloseTradeTimeoutEventHandler(ServiceProvider serviceProvider, MuSigTrade model) {
        super(serviceProvider, model);
    }

    @Override
    public void process(BuyersCloseTradeTimeoutEvent event) {
    }

    @Override
    protected void commit() {
    }

    @Override
    protected void sendLogMessage() {
        // From CUSTOM_PAYOUT_SIGNED the cause is not a missing message: the seller's SwapTx confirmed instead
        if (trade.getMyself().getCustomPayoutData().isPresent()) {
            sendLogMessage("Buyer signed the custom payout of the mediation result, but the seller's SwapTx was " +
                    "confirmed first.\nmusigd closed the trade from the seller's SwapTx on the blockchain.");
        } else {
            sendLogMessage("Buyer did not receive the seller's SwapTx signature within the close timeout.\n" +
                    "musigd closed the trade from the seller's SwapTx on the blockchain.");
        }
    }
}

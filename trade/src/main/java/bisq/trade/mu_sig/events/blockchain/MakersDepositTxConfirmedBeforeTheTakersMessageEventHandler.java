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

package bisq.trade.mu_sig.events.blockchain;

import bisq.trade.ServiceProvider;
import bisq.trade.mu_sig.MuSigTrade;
import bisq.trade.mu_sig.handler.MuSigMakersOfferRemoval;
import bisq.trade.mu_sig.handler.MuSigTradeEventHandler;

/**
 * The maker's confirmation of the DepositTx before the taker's deposit message arrived (deposit-confirmation.md rule
 * 8). The confirmation ends the deposit timeout, so the maker moves on with it alone, as the taker does: a maker which
 * waited for the message would have no deadline and no exit of its own when the taker withholds it. It sends no
 * account data, as it holds none of the taker's and its own goes out only after the taker's (rule 8a), which a late
 * message stores (rule 8b). It removes the maker's offer, which the taker's message does when it comes first. The
 * makers which got the message use {@link MakersDepositTxConfirmedEventHandler}.
 */
public final class MakersDepositTxConfirmedBeforeTheTakersMessageEventHandler
        extends MuSigTradeEventHandler<MuSigTrade, DepositTxConfirmedEvent> {
    public MakersDepositTxConfirmedBeforeTheTakersMessageEventHandler(ServiceProvider serviceProvider,
                                                                      MuSigTrade model) {
        super(serviceProvider, model);
    }

    @Override
    public void process(DepositTxConfirmedEvent event) {
        MuSigMakersOfferRemoval.removeIfCloseWhenTaken(serviceProvider, trade);
    }

    @Override
    protected void commit() {
    }

    @Override
    protected void sendLogMessage() {
        sendLogMessage("Maker saw the deposit transaction confirmed.\n" +
                "Maker waits for the taker's account payload before it sends its own.");
    }
}

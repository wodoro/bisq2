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
import bisq.trade.mu_sig.handler.MuSigTradeEventHandlerAsMessageSender;
import lombok.extern.slf4j.Slf4j;

/**
 * The maker's confirmation of the DepositTx after the taker's message. The maker sends its payment account data only
 * now: the DepositTx of the taker's message is not checked, and a DepositTx which never confirms must not give the
 * taker the maker's data (deposit-confirmation.md rule 8a). A confirmation before the taker's message runs
 * {@link MakersDepositTxConfirmedBeforeTheTakersMessageEventHandler}; the takers use
 * {@link DepositTxConfirmedEventHandler}.
 */
@Slf4j
public final class MakersDepositTxConfirmedEventHandler extends MuSigTradeEventHandlerAsMessageSender<MuSigTrade, DepositTxConfirmedEvent> {
    // Created per event, so the field belongs to this confirmation
    private boolean accountPayloadSent;

    public MakersDepositTxConfirmedEventHandler(ServiceProvider serviceProvider, MuSigTrade model) {
        super(serviceProvider, model);
    }

    @Override
    public void process(DepositTxConfirmedEvent event) {
    }

    @Override
    protected void commit() {
    }

    @Override
    protected void sendMessage() {
        accountPayloadSent = new MakersAccountPayloadSender(serviceProvider, trade).send();
        if (accountPayloadSent) {
            serviceProvider.getMuSigTradeService().onMakersAccountPayloadSentAtConfirmation(trade.getId());
        }
    }

    @Override
    protected void sendLogMessage() {
        // The trade log, which the mediator reads, names only a send which happened
        sendLogMessage(accountPayloadSent
                ? "Maker saw the deposit transaction confirmed.\nMaker sends account payload to taker."
                : "Maker saw the deposit transaction confirmed.");
    }
}

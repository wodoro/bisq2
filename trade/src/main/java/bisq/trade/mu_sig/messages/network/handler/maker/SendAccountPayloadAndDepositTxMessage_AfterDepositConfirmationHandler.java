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

package bisq.trade.mu_sig.messages.network.handler.maker;

import bisq.account.accounts.AccountPayload;
import bisq.trade.ServiceProvider;
import bisq.trade.mu_sig.MuSigTrade;
import bisq.trade.mu_sig.handler.MuSigStoreOnlyHandler;
import bisq.trade.mu_sig.messages.network.SendAccountPayloadAndDepositTxMessage;

/**
 * The taker's account data at a maker past its confirmation of the DepositTx, which moved on with the confirmation
 * before the message arrived or followed the Warning path (deposit-confirmation.md rule 8b). It only stores the
 * verified data: the release of the maker's own data (rule 8a), the payment steps and the answer to the payment details
 * request of the mediator or the arbitrator need it. Nothing reads the DepositTx bytes, which the maker never checks,
 * so they stay out. The offer stays as it is: the maker's confirmation removed it (rule 8), and a maker which followed
 * the Warning path from its setup keeps it (Residual risks there). The trade service sends the maker's own data after
 * the first store. A copy is verified and then ignored: the first data stays.
 * <p>
 * Process and commit do not call super: the base class removes the maker's offer and stores the DepositTx bytes.
 */
public final class SendAccountPayloadAndDepositTxMessage_AfterDepositConfirmationHandler
        extends BaseSendAccountPayloadAndDepositTxMessage_Handler
        implements MuSigStoreOnlyHandler {
    private boolean isCopy;
    private AccountPayload<?> accountPayload;

    public SendAccountPayloadAndDepositTxMessage_AfterDepositConfirmationHandler(ServiceProvider serviceProvider,
                                                                                 MuSigTrade model) {
        super(serviceProvider, model);
    }

    @Override
    protected void process(SendAccountPayloadAndDepositTxMessage message) {
        isCopy = trade.getPeer().getAccountPayload().isPresent();
        accountPayload = message.getAccountPayload();
    }

    @Override
    protected void commit() {
        if (!isCopy) {
            trade.getPeer().setAccountPayload(accountPayload);
        }
    }

    // The log goes to the peer as well, which can send any number of copies
    @Override
    protected void sendLogMessage() {
        if (!isCopy) {
            sendLogMessage("Maker received the peers account payload after the deposit confirmation.");
        }
    }
}

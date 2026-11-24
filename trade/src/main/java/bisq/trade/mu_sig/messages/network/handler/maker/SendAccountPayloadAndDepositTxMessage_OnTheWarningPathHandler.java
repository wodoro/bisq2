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
import bisq.trade.mu_sig.messages.network.SendAccountPayloadAndDepositTxMessage;

/**
 * The taker's account data at a maker which followed the Warning path before the message arrived
 * (deposit-confirmation.md rule 8b). It only stores the verified data: the answer to the payment details request of the
 * mediator or the arbitrator needs it. The Warning path does not need the DepositTx bytes, which the maker never
 * checks. The maker's offer stays, as the removal would rest on the unchecked DepositTx of the message (Residual risks
 * there). The maker's own data goes out only under rule 8a. A copy is verified and then ignored: the first data stays.
 * <p>
 * Process and commit do not call super: the base class removes the maker's offer and stores the DepositTx bytes.
 */
public final class SendAccountPayloadAndDepositTxMessage_OnTheWarningPathHandler
        extends BaseSendAccountPayloadAndDepositTxMessage_Handler {
    private boolean isCopy;
    private AccountPayload<?> accountPayload;

    public SendAccountPayloadAndDepositTxMessage_OnTheWarningPathHandler(ServiceProvider serviceProvider,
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
            sendLogMessage("Maker received the peers account payload on the Warning path.");
        }
    }
}

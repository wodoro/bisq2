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

package bisq.trade.mu_sig.messages.network.handler.taker;

import bisq.trade.ServiceProvider;
import bisq.trade.mu_sig.MuSigTrade;
import bisq.trade.mu_sig.handler.MuSigStoreOnlyHandler;
import bisq.trade.mu_sig.messages.network.SendAccountPayloadMessage;
import lombok.extern.slf4j.Slf4j;

/**
 * The maker's account data in an open state from DEPOSIT_TX_CONFIRMED on, which the taker reaches on its own
 * confirmation of the DepositTx (deposit-confirmation.md rule 8). The trade keeps its state. The maker sends the data
 * again after a restart, so a copy is verified and then ignored: the first data stays.
 */
@Slf4j
public final class SendAccountPayloadMessage_AfterDepositConfirmationHandler
        extends BaseSendAccountPayloadMessage_Handler
        implements MuSigStoreOnlyHandler {
    private boolean isCopy;

    public SendAccountPayloadMessage_AfterDepositConfirmationHandler(ServiceProvider serviceProvider,
                                                                      MuSigTrade model) {
        super(serviceProvider, model);
    }

    @Override
    protected void process(SendAccountPayloadMessage message) {
        isCopy = trade.getPeer().getAccountPayload().isPresent();
        if (!isCopy) {
            super.process(message);
        }
    }

    @Override
    protected void commit() {
        if (!isCopy) {
            super.commit();
        }
    }

    @Override
    protected void sendLogMessage() {
        if (!isCopy) {
            sendLogMessage("Taker received the peers account payload after the deposit tx confirmed.");
        }
    }
}

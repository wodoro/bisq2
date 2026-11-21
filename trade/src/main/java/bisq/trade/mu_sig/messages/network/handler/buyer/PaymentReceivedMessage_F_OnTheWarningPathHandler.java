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

package bisq.trade.mu_sig.messages.network.handler.buyer;

import bisq.trade.ServiceProvider;
import bisq.trade.mu_sig.MuSigTrade;
import bisq.trade.mu_sig.handler.MuSigDaemonStep;
import bisq.trade.mu_sig.handler.MuSigKeyShareOnTheWarningPath;
import bisq.trade.mu_sig.handler.MuSigTradeMessageHandler;
import bisq.trade.mu_sig.messages.network.PaymentReceivedMessage_F;

/**
 * Message F in a Warning state: the buyer hands the seller's key share to musigd (MuSigKeyShareOnTheWarningPath) and
 * does not close the trade or send its own key share.
 */
public final class PaymentReceivedMessage_F_OnTheWarningPathHandler
        extends MuSigTradeMessageHandler<MuSigTrade, PaymentReceivedMessage_F>
        implements MuSigDaemonStep<PaymentReceivedMessage_F> {
    public PaymentReceivedMessage_F_OnTheWarningPathHandler(ServiceProvider serviceProvider, MuSigTrade model) {
        super(serviceProvider, model);
    }

    @Override
    protected void verify(PaymentReceivedMessage_F message) {
        // The key share in the message was checked when the SwapTxSignature was built (SR-24)
    }

    @Override
    protected void process(PaymentReceivedMessage_F message) {
        MuSigKeyShareOnTheWarningPath.handOver(blockingStub, trade.getId(),
                message.getSwapTxSignature().getPeerOutputPrvKeyShare());
    }

    @Override
    protected void commit() {
    }

    @Override
    protected void sendLogMessage() {
        sendLogMessage("Buyer received the seller's key share after a Warning Tx confirmed.\n" +
                "Buyer handed the key share to musigd and did not close the trade.");
    }
}

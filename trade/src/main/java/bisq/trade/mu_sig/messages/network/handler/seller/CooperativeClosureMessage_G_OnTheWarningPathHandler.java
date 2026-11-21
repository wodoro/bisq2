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

package bisq.trade.mu_sig.messages.network.handler.seller;

import bisq.trade.ServiceProvider;
import bisq.trade.mu_sig.MuSigTrade;
import bisq.trade.mu_sig.handler.MuSigDaemonStep;
import bisq.trade.mu_sig.handler.MuSigKeyShareOnTheWarningPath;
import bisq.trade.mu_sig.handler.MuSigTradeMessageHandler;
import bisq.trade.mu_sig.messages.network.CooperativeClosureMessage_G;

/**
 * Message G in a Warning state: the seller hands the buyer's key share to musigd (MuSigKeyShareOnTheWarningPath) and
 * does not close the trade.
 */
public final class CooperativeClosureMessage_G_OnTheWarningPathHandler
        extends MuSigTradeMessageHandler<MuSigTrade, CooperativeClosureMessage_G>
        implements MuSigDaemonStep<CooperativeClosureMessage_G> {
    public CooperativeClosureMessage_G_OnTheWarningPathHandler(ServiceProvider serviceProvider, MuSigTrade model) {
        super(serviceProvider, model);
    }

    @Override
    protected void verify(CooperativeClosureMessage_G message) {
    }

    @Override
    protected void process(CooperativeClosureMessage_G message) {
        MuSigKeyShareOnTheWarningPath.handOver(blockingStub, trade.getId(),
                message.getPeerOutputPrvKeyShare().getBytes());
    }

    @Override
    protected void commit() {
    }

    @Override
    protected void sendLogMessage() {
        sendLogMessage("Seller received the buyer's key share after a Warning Tx confirmed.\n" +
                "Seller handed the key share to musigd and did not close the trade.");
    }
}

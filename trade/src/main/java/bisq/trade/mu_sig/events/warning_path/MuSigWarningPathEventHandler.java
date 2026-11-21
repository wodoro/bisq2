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

package bisq.trade.mu_sig.events.warning_path;

import bisq.trade.ServiceProvider;
import bisq.trade.mu_sig.MuSigOwnWarningTxOutcome;
import bisq.trade.mu_sig.MuSigTrade;
import bisq.trade.mu_sig.MuSigTradeService;
import bisq.trade.mu_sig.handler.MuSigTradeEventHandler;
import bisq.trade.mu_sig.messages.network.CooperativeClosureMessage_G;
import bisq.trade.mu_sig.messages.network.PaymentReceivedMessage_F;

import java.util.Set;

/**
 * Follows the daemon on the Warning path (MuSigWarningPathEvent). musigd acted on the chain already, so the handler
 * calls nothing (no daemon call under the monitor of the trade). The trade no longer waits for the cooperative close,
 * so the close timeout and its delay notice end. A kept step cannot complete on the Warning path, except the peer's
 * closing message, whose key share the Warning state hands to musigd (MuSigKeyShareOnTheWarningPath), so any other
 * kept step ends.
 */
public final class MuSigWarningPathEventHandler extends MuSigTradeEventHandler<MuSigTrade, MuSigWarningPathEvent> {
    private static final Set<String> STEPS_OF_THE_WARNING_STATES = Set.of(
            PaymentReceivedMessage_F.class.getSimpleName(),
            CooperativeClosureMessage_G.class.getSimpleName());

    private String tradeLogMessage = "";
    private boolean closed;

    public MuSigWarningPathEventHandler(ServiceProvider serviceProvider, MuSigTrade model) {
        super(serviceProvider, model);
    }

    @Override
    public void process(MuSigWarningPathEvent event) {
        tradeLogMessage = event.getTradeLogMessage();
        closed = event.getTargetState().isFinalState();
    }

    @Override
    protected void commit() {
        leaveTheCooperativePath(tradeService, trade, closed);
    }

    // Also the commit of the own Warning Tx step (PublishOwnWarningTxEventHandler). The outcome of a request of the own
    // Warning Tx belongs to the cooperative path: once the trade left it, a publishing or uncertain request has no
    // meaning (the step sets POSTED after this)
    static void leaveTheCooperativePath(MuSigTradeService tradeService, MuSigTrade trade, boolean closed) {
        tradeService.stopCloseTradeTimeout(trade);
        trade.setCloseTradeDelayed(false);
        trade.setOwnWarningTxOutcome(MuSigOwnWarningTxOutcome.NONE);
        trade.findDaemonProblem()
                .filter(problem -> closed || !STEPS_OF_THE_WARNING_STATES.contains(problem.getStep()))
                .ifPresent(problem -> tradeService.cancelKeptStep(trade));
    }

    @Override
    protected void sendLogMessage() {
        sendLogMessage(tradeLogMessage);
    }
}

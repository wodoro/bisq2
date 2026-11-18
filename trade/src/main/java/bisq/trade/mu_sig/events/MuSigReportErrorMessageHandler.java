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

package bisq.trade.mu_sig.events;

import bisq.trade.ServiceProvider;
import bisq.trade.exceptions.TradeProtocolFailure;
import bisq.trade.mu_sig.MuSigTrade;
import bisq.trade.mu_sig.handler.MuSigTradeMessageHandler;
import bisq.trade.mu_sig.messages.network.MuSigReportErrorMessage;
import lombok.extern.slf4j.Slf4j;

/**
 * Records the peer's error report. Before the commit point the report ends the trade, so it arrives once. Past it the
 * trade stays and the peer could send any number of reports: the first one is kept, as an honest peer whose trade
 * failed sends one, and a later one is only logged at debug level (peer-error-reports.md rule 4).
 */
@Slf4j
public final class MuSigReportErrorMessageHandler extends MuSigTradeMessageHandler<MuSigTrade, MuSigReportErrorMessage> {
    private String errorMessage;
    private String stackTrace;
    private TradeProtocolFailure tradeProtocolFailure;
    private boolean alreadyRecorded;

    public MuSigReportErrorMessageHandler(ServiceProvider serviceProvider, MuSigTrade model) {
        super(serviceProvider, model);
    }

    @Override
    protected void verify(MuSigReportErrorMessage message) {
    }

    @Override
    protected void process(MuSigReportErrorMessage message) {
        alreadyRecorded = trade.getPeersTradeProtocolFailure() != null
                || trade.getPeersErrorMessage() != null
                || trade.getPeersErrorStackTrace() != null;
        if (alreadyRecorded) {
            log.debug("We ignore a further error report from our peer. tradeId={}", trade.getId());
            return;
        }
        errorMessage = message.getErrorMessage();
        stackTrace = message.getStackTrace();
        tradeProtocolFailure = message.getTradeProtocolFailure();
        // The peer chooses both texts, so line breaks and other control characters must not shape our log
        log.warn("We received an error report from our peer. errorMessage={} stackTrace={} tradeId={}",
                forLog(errorMessage), forLog(stackTrace), trade.getId());
    }

    @Override
    protected void commit() {
        if (!alreadyRecorded) {
            trade.setPeersErrorData(tradeProtocolFailure, stackTrace, errorMessage);
        }
    }

    @Override
    protected void sendLogMessage() {
        if (!alreadyRecorded) {
            sendLogMessage("We received an error report from our peer");
        }
    }

    static String forLog(String peerText) {
        return peerText.replace("\n", "\\n").replaceAll("[\\p{Cc}\\p{Cf}\\u2028\\u2029]", "?");
    }
}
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
 * FITNESS FOR A PARTICULAR PURPOSE. See the GNU Affero General Public License
 * for more details.
 *
 * You should have received a copy of the GNU Affero General Public License
 * along with Bisq. If not, see <http://www.gnu.org/licenses/>.
 */

package bisq.trade.mu_sig.events.mediation;

import bisq.trade.ServiceProvider;
import bisq.trade.mu_sig.MuSigTrade;
import bisq.trade.mu_sig.handler.MuSigTradeEventHandler;

/**
 * The trader signed a custom payout which the peer finalized, and musigd closed the trade when it confirmed (bisq-musig
 * ADR-0006 D5). The daemon closed the trade already, so the handler has nothing to call; without it the trader who did
 * not finalize would wait in CUSTOM_PAYOUT_SIGNED for a PSBT which the peer no longer needs to send.
 */
public final class CustomPayoutClosedEventHandler extends MuSigTradeEventHandler<MuSigTrade, CustomPayoutClosedEvent> {
    public CustomPayoutClosedEventHandler(ServiceProvider serviceProvider, MuSigTrade model) {
        super(serviceProvider, model);
    }

    @Override
    public void process(CustomPayoutClosedEvent event) {
    }

    @Override
    protected void commit() {
        tradeService.stopCloseTradeTimeout(trade);
    }

    @Override
    protected void sendLogMessage() {
        sendLogMessage("musigd closed the trade with the custom payout transaction on the blockchain.");
    }
}

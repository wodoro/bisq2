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

import bisq.common.fsm.EventHandler;
import bisq.trade.ServiceProvider;
import bisq.trade.mu_sig.MuSigTrade;

public final class MuSigPeerErrorReportAfterMarkerEventHandler implements EventHandler<MuSigPeerErrorReportAfterMarkerEvent> {
    private final MuSigReportErrorMessageHandler reportHandler;

    public MuSigPeerErrorReportAfterMarkerEventHandler(ServiceProvider serviceProvider, MuSigTrade model) {
        reportHandler = new MuSigReportErrorMessageHandler(serviceProvider, model);
    }

    @Override
    public void handle(MuSigPeerErrorReportAfterMarkerEvent event) {
        reportHandler.handle(event.getMessage());
    }
}

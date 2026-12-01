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

import bisq.trade.mu_sig.messages.network.MuSigReportErrorMessage;
import lombok.EqualsAndHashCode;
import lombok.Getter;
import lombok.ToString;

/**
 * A peer's error report which arrives after the write-ahead marker while the state is still before the commit point.
 * The trade counts as committed from the marker on, so the report must not end it (bisq-musig ADR-0009 R1 and R4); the
 * protocol applies the report with this event, which changes no state.
 */
@ToString(callSuper = true)
@Getter
@EqualsAndHashCode(callSuper = true)
public final class MuSigPeerErrorReportAfterMarkerEvent extends MuSigTradeEvent {
    private final MuSigReportErrorMessage message;

    public MuSigPeerErrorReportAfterMarkerEvent(MuSigReportErrorMessage message) {
        this.message = message;
    }
}

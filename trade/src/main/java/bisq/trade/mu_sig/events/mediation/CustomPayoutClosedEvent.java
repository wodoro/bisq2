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

import bisq.trade.mu_sig.events.MuSigTradeEvent;
import lombok.EqualsAndHashCode;
import lombok.Getter;
import lombok.ToString;

/**
 * musigd closed the trade on the Custom Payout Tx (TradeClosed:Custom): the peer finalized it and the tx confirmed, or
 * a Warning Tx lost to it (bisq-musig ADR-0006 D5). The trade service fires it from the daemon's trade status.
 */
@ToString(callSuper = true)
@Getter
@EqualsAndHashCode(callSuper = true)
public final class CustomPayoutClosedEvent extends MuSigTradeEvent {
    public CustomPayoutClosedEvent() {
    }
}

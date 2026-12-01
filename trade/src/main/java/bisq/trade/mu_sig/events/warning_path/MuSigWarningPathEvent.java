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

import bisq.trade.mu_sig.events.MuSigTradeEvent;
import bisq.trade.mu_sig.protocol.MuSigTradeState;
import lombok.EqualsAndHashCode;
import lombok.ToString;

/**
 * musigd moved the trade on the Warning path from the chain (bisq-musig ADR-0004 D6), and the trade follows
 * (MuSigDaemonClosure). The daemon posted, answered or claimed already, so the handler calls nothing. One event class
 * per target state, as the Fsm selects the transition by the state and the event class.
 */
@ToString(callSuper = true)
@EqualsAndHashCode(callSuper = true)
public abstract class MuSigWarningPathEvent extends MuSigTradeEvent {
    /**
     * The state which the trade reaches with the event.
     */
    public abstract MuSigTradeState getTargetState();

    // The text of the trade log, in English as the other system messages of the trade chat
    abstract String getTradeLogMessage();
}

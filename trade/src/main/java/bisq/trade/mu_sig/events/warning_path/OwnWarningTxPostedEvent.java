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

import bisq.trade.mu_sig.protocol.MuSigTradeState;
import lombok.EqualsAndHashCode;
import lombok.ToString;

@ToString(callSuper = true)
@EqualsAndHashCode(callSuper = true)
public final class OwnWarningTxPostedEvent extends MuSigWarningPathEvent {
    @Override
    public MuSigTradeState getTargetState() {
        return MuSigTradeState.OWN_WARNING_TX_POSTED;
    }

    @Override
    String getTradeLogMessage() {
        return "musigd reports the own Warning Tx confirmed. The peer can answer it until the Claim Tx can be mined; otherwise musigd claims the escrow.";
    }
}

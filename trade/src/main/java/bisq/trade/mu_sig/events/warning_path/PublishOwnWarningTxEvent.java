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
import lombok.EqualsAndHashCode;
import lombok.ToString;

/**
 * The trader posts its own Warning Tx (PublishWarningTx), as its peer stopped answering (warning-path.md rules 20 to
 * 25). In the own Warning state the same event submits the Warning Tx again, which musigd answers from its queued
 * entry.
 */
@ToString(callSuper = true)
@EqualsAndHashCode(callSuper = true)
public final class PublishOwnWarningTxEvent extends MuSigTradeEvent {
    public PublishOwnWarningTxEvent() {
    }
}

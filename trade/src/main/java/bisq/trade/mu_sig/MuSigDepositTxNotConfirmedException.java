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


package bisq.trade.mu_sig;

import lombok.Getter;

/**
 * The buyer confirms the payment while the daemon's chain watch of this run does not show the DepositTx confirmed
 * (INV-0005-28): the payment must wait until it does.
 */
@Getter
public class MuSigDepositTxNotConfirmedException extends IllegalStateException {
    public enum Reason {
        // A reorg took the confirmation of the DepositTx back
        REORGED_BACK,
        // No snapshot of the chain watch in this run of the app, or the daemon cannot watch the chain at the moment
        NOT_KNOWN,
        // A confirmed tx spends an input of the DepositTx
        CONFLICTED
    }

    private final Reason reason;

    public MuSigDepositTxNotConfirmedException(Reason reason, String message) {
        super(message);
        this.reason = reason;
    }
}

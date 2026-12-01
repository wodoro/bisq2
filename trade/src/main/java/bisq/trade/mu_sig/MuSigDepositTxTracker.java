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

import java.util.Optional;

/**
 * Turns the chain snapshots of one trade into the changes which matter for the trade (bisq-musig ADR-0005). The first
 * snapshot with a confirmation of the trade's own DepositTx confirms the deposit, once per trade: a reorg that takes
 * the confirmation back changes no state and fires no second confirmation (INV-0005-22, INV-0005-28).
 */
public final class MuSigDepositTxTracker {
    public enum Change {
        // Nothing that the trade acts on
        NONE,
        // The first snapshot of the DepositTx, without a confirmation
        SEEN,
        // The first confirmation of the DepositTx; the trade moves on
        CONFIRMED,
        // The DepositTx lost all its confirmations after it had one
        REORGED_BACK,
        // The snapshot names another DepositTx than the trade; it is ignored
        OTHER_TX
    }

    private boolean confirmed;
    private Optional<MuSigDepositTxStatus> last = Optional.empty();

    /**
     * @param alreadyConfirmed Whether the trade is already past the confirmation, for example after a restart
     */
    public MuSigDepositTxTracker(boolean alreadyConfirmed) {
        confirmed = alreadyConfirmed;
    }

    public synchronized Change apply(Optional<String> tradesDepositTxId, MuSigDepositTxStatus snapshot) {
        if (tradesDepositTxId.isPresent() && !tradesDepositTxId.get().equals(snapshot.txId())) {
            return Change.OTHER_TX;
        }
        boolean wasConfirmed = last.map(MuSigDepositTxStatus::isConfirmed).orElse(false);
        boolean firstSnapshot = last.isEmpty();
        last = Optional.of(snapshot);
        if (snapshot.isConfirmed()) {
            if (!confirmed) {
                confirmed = true;
                return Change.CONFIRMED;
            }
            return Change.NONE;
        }
        if (wasConfirmed) {
            return Change.REORGED_BACK;
        }
        return firstSnapshot ? Change.SEEN : Change.NONE;
    }

    public synchronized Optional<MuSigDepositTxStatus> getLast() {
        return last;
    }
}

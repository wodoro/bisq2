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

/**
 * A completed write of the trade store failed. A step which needs its data on disk before it calls the daemon throws it
 * before the call, so the daemon was not called.
 */
public final class MuSigTradePersistenceException extends RuntimeException {
    // Only the wait for the write ended (a timeout or an interrupt), so the queued write may still reach the disk
    private final boolean writeInDoubt;

    public MuSigTradePersistenceException(String message, Throwable cause) {
        this(message, cause, false);
    }

    public MuSigTradePersistenceException(String message, Throwable cause, boolean writeInDoubt) {
        super(message, cause);
        this.writeInDoubt = writeInDoubt;
    }

    public boolean isWriteInDoubt() {
        return writeInDoubt;
    }
}

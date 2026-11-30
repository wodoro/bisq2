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

package bisq.wallet;

import java.util.Optional;

/**
 * Why musigd gave no receive address, as far as the app acts on it (wallet-state.md, Receive address while the wallet
 * recovers). Read only for a failure of {@code GetUnusedAddress}: there, at bisq-musig 361659d, {@code DAEMON_NOT_READY}
 * comes only from a wallet whose first scan of the chain is not applied yet (after a restore, or a wallet reloaded
 * before its first sync), and {@code ILLEGAL_STATE} only from such a wallet of a daemon without a chain data source,
 * which no scan recovers. Other calls give these reasons for other causes.
 */
public enum UnusedAddressRefusal {
    // The address comes once the scan is applied; the app asks again
    RECOVERING,
    // musigd has no wallet peer, so no scan comes; asking again does not help
    NO_CHAIN_SOURCE;

    public static Optional<UnusedAddressRefusal> find(Throwable throwable) {
        return WalletCallOutcome.findWalletException(throwable)
                .flatMap(WalletException::getDaemonReason)
                .flatMap(reason -> switch (reason) {
                    case DAEMON_NOT_READY -> Optional.of(RECOVERING);
                    case ILLEGAL_STATE -> Optional.of(NO_CHAIN_SOURCE);
                    default -> Optional.empty();
                });
    }
}

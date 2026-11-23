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

package bisq.desktop.main.content.wallet;

import bisq.common.mu_sig.MusigdReason;
import bisq.i18n.Res;
import bisq.wallet.WalletException;

import java.util.Optional;
import java.util.concurrent.CompletionException;

public class WalletOpenErrors {
    private WalletOpenErrors() {
    }

    public static String toMessage(Throwable throwable) {
        Optional<WalletException> walletException = findWalletException(throwable);
        if (walletException.isPresent()) {
            return switch (walletException.get().getReason()) {
                case WRONG_PASSWORD -> Res.get("wallet.protectWallet.error.wrongPassword");
                case WALLET_MISSING -> Res.get("wallet.protectWallet.error.walletMissing");
                case WALLET_DIRECTORY_UNCHECKED -> Res.get("wallet.protectWallet.error.walletDirectoryUnchecked");
                case DAEMON_UNAVAILABLE, CLIENT_NOT_READY -> Res.get("wallet.protectWallet.error.daemonUnavailable");
                case CALL_TIMED_OUT -> Res.get("wallet.protectWallet.error.timedOut");
                // The client keeps no description of this call, as it could quote the password. musigd refuses a
                // password by its rules only when it creates a wallet (WEAK_PASSWORD); a daemon without the error
                // detail states no reason. Another invalid request is no matter of the password.
                case INVALID_REQUEST -> walletException.get().getDaemonReason()
                        .filter(reason -> reason != MusigdReason.WEAK_PASSWORD)
                        .map(reason -> Res.get("wallet.protectWallet.error.daemonError"))
                        .orElseGet(() -> Res.get("wallet.protectWallet.error.openRefused",
                                Res.get("wallet.protectWallet.password.rules")));
                default -> Res.get("wallet.protectWallet.error.daemonError");
            };
        }
        return Res.get("wallet.protectWallet.error.daemonError");
    }

    static Optional<WalletException> findWalletException(Throwable throwable) {
        Throwable cause = throwable instanceof CompletionException && throwable.getCause() != null
                ? throwable.getCause()
                : throwable;
        return cause instanceof WalletException walletException ? Optional.of(walletException) : Optional.empty();
    }
}

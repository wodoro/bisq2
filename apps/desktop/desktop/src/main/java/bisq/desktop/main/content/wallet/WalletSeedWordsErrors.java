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

import bisq.i18n.Res;
import bisq.wallet.WalletCallOutcome;

public class WalletSeedWordsErrors {
    private WalletSeedWordsErrors() {
    }

    // The daemon returns the seed words only for the wallet password. In the wallet settings the password is typed
    // just before, so a wrong one is the most likely cause.
    public static String toLoadFailureMessage(Throwable throwable) {
        return WalletCallOutcome.findWalletException(throwable)
                .map(walletException -> switch (walletException.getReason()) {
                    case WRONG_PASSWORD -> Res.get("wallet.backupSeeds.error.wrongPassword");
                    case DAEMON_UNAVAILABLE, CLIENT_NOT_READY -> Res.get("wallet.protectWallet.error.daemonUnavailable");
                    case CALL_TIMED_OUT -> Res.get("wallet.protectWallet.error.timedOut");
                    default -> Res.get("wallet.backupSeeds.error.failedToLoad");
                })
                .orElse(Res.get("wallet.backupSeeds.error.failedToLoad"));
    }
}

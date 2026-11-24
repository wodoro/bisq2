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
import bisq.wallet.WalletException;

// The texts of a failed change of the wallet password (password-protection.md, Change of the wallet password, rules
// 3 and 4). The rule which says whether anything may have changed is the rule of the send.
public class WalletPasswordChangeErrors {
    private WalletPasswordChangeErrors() {
    }

    // One of the two passwords is in force, and only the next unlock tells which
    public static boolean isOutcomeUnknown(Throwable throwable) {
        return WalletCallOutcome.isUnknown(throwable);
    }

    public static boolean isWrongPassword(Throwable throwable) {
        return !isOutcomeUnknown(throwable) && WalletCallOutcome.findWalletException(throwable)
                .map(walletException -> walletException.getReason() == WalletException.Reason.WRONG_PASSWORD)
                .orElse(false);
    }

    // The daemon's description is never shown: the client drops it for this call, as it could quote a password
    public static String toMessage(Throwable throwable) {
        if (isOutcomeUnknown(throwable)) {
            return Res.get("wallet.settings.password.error.outcomeUnknown");
        }
        return WalletCallOutcome.findWalletException(throwable)
                .map(walletException -> switch (walletException.getReason()) {
                    case WRONG_PASSWORD -> Res.get("wallet.settings.password.error.wrongPassword");
                    case INVALID_REQUEST -> Res.get("wallet.settings.password.error.invalid");
                    case WALLET_NOT_OPEN -> Res.get("wallet.settings.password.error.walletNotOpen");
                    case UNSUPPORTED_CALL -> Res.get("wallet.settings.password.error.unsupported");
                    case DAEMON_UNAVAILABLE, CLIENT_NOT_READY ->
                            Res.get("wallet.settings.password.error.daemonUnavailable");
                    default -> Res.get("wallet.settings.password.error.notChanged");
                })
                .orElse(Res.get("wallet.settings.password.error.outcomeUnknown"));
    }
}

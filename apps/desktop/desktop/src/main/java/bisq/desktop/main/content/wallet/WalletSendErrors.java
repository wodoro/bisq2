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

import bisq.common.mu_sig.MusigdOutcome;
import bisq.i18n.Res;
import bisq.wallet.WalletException;

import java.util.Optional;

public class WalletSendErrors {
    private WalletSendErrors() {
    }

    // Set when the daemon recorded the transaction of the send but could not broadcast it
    public static Optional<String> findUnbroadcastTxId(Throwable throwable) {
        return WalletOpenErrors.findWalletException(throwable).flatMap(WalletException::getUnbroadcastTxId);
    }

    // A send whose outcome the app does not know may have been signed and broadcast before the call failed, for
    // example when the connection dropped after the request reached the daemon. The user is asked to check first.
    public static String toSendFailureMessage(Throwable throwable) {
        String message = toMessage(throwable);
        return isOutcomeUnknown(throwable)
                ? Res.get("wallet.send.error.outcomeUnknown", message)
                : message;
    }

    // Only a refusal which the app can identify means that no payment was made. A daemon error with a description is
    // not one: the daemon reports a refused send such as insufficient funds as INTERNAL with a description, and grpc-java
    // reports some broken connections the same way, after the request may have reached the daemon.
    // An outcome which musigd stated in its error detail decides (ADR-0009 D3).
    static boolean isOutcomeUnknown(Throwable throwable) {
        return WalletOpenErrors.findWalletException(throwable)
                .map(walletException -> walletException.getDaemonOutcome()
                        .map(outcome -> outcome == MusigdOutcome.MAYBE_APPLIED)
                        .orElseGet(() -> isOutcomeUnknown(walletException.getReason())))
                .orElse(true);
    }

    private static boolean isOutcomeUnknown(WalletException.Reason reason) {
        return switch (reason) {
            case WRONG_PASSWORD, INVALID_REQUEST, WALLET_NOT_OPEN, UNSUPPORTED_CALL, CLIENT_NOT_READY,
                 WALLET_MISSING, WALLET_ALREADY_EXISTS, RESTORE_IN_PROGRESS, WALLET_DIRECTORY_UNCHECKED,
                 BROADCAST_FAILED -> false;
            case DAEMON_UNAVAILABLE, CALL_TIMED_OUT, DAEMON_ERROR -> true;
        };
    }

    public static String toMessage(Throwable throwable) {
        return WalletOpenErrors.findWalletException(throwable)
                .map(walletException -> switch (walletException.getReason()) {
                    case WRONG_PASSWORD -> Res.get("wallet.send.error.wrongPassword");
                    case BROADCAST_FAILED -> Res.get("wallet.send.error.broadcastFailed",
                            walletException.getUnbroadcastTxId().orElse(""));
                    case WALLET_NOT_OPEN -> Res.get("wallet.send.error.walletNotOpen");
                    case DAEMON_UNAVAILABLE, CLIENT_NOT_READY -> Res.get("wallet.protectWallet.error.daemonUnavailable");
                    case CALL_TIMED_OUT -> Res.get("wallet.protectWallet.error.timedOut");
                    case INVALID_REQUEST -> Res.get("wallet.send.error.refused",
                            walletException.getDetail().orElse(walletException.getMessage()));
                    // The daemon reports insufficient funds as an internal error with a readable description
                    default -> walletException.getDetail()
                            .map(detail -> Res.get("wallet.send.error.failed", detail))
                            .orElse(Res.get("wallet.protectWallet.error.daemonError"));
                })
                .orElse(Res.get("wallet.protectWallet.error.daemonError"));
    }
}

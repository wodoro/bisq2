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
import bisq.common.mu_sig.MusigdReason;
import bisq.common.util.StringUtils;
import bisq.i18n.Res;
import bisq.wallet.WalletCallOutcome;
import bisq.wallet.WalletException;

import java.util.Optional;
import java.util.regex.Pattern;

public class WalletSendErrors {
    // Line breaks and other controls, and the format characters, which can reorder the text
    private static final Pattern CONTROL_OR_FORMAT = Pattern.compile("[\\p{Cc}\\p{Cf}\\u2028\\u2029]");
    // A popup cuts a long message at its end, where Bisq's own sentences can stand
    private static final int MAX_POPUP_DETAIL_LENGTH = 500;

    private WalletSendErrors() {
    }

    // The daemon's own text is unbounded, and the place where it is shown is not
    public static String toDetailText(String daemonText, int maxLength) {
        return StringUtils.truncate(CONTROL_OR_FORMAT.matcher(daemonText).replaceAll(" "), maxLength);
    }

    private static Optional<String> findDetailText(WalletException walletException) {
        return walletException.getDetail().map(detail -> toDetailText(detail, MAX_POPUP_DETAIL_LENGTH));
    }

    // Set when the daemon recorded the transaction of the send but could not broadcast it
    public static Optional<String> findUnbroadcastTxId(Throwable throwable) {
        return WalletCallOutcome.findWalletException(throwable).flatMap(WalletException::getUnbroadcastTxId);
    }

    // A send whose outcome the app does not know may have been signed and broadcast before the call failed, for
    // example when the connection dropped after the request reached the daemon. WalletService checks it before another
    // send. walletSyncing: WalletService.getWalletSyncing when the send failed
    public static String toSendFailureMessage(Throwable throwable, boolean walletSyncing) {
        return findNotSentMessage(throwable, walletSyncing).orElseGet(() -> {
            if (!WalletCallOutcome.isUnknown(throwable)) {
                return toMessage(throwable);
            }
            return Res.get("wallet.send.error.outcomeUnknown", toUnknownOutcomeReason(throwable));
        });
    }

    // The texts of the other calls ask to try again after a timeout, which could pay twice here, or speak of an error
    // of the transaction, as if it was not sent
    private static String toUnknownOutcomeReason(Throwable throwable) {
        return WalletCallOutcome.findWalletException(throwable)
                .flatMap(walletException -> switch (walletException.getReason()) {
                    case CALL_TIMED_OUT -> Optional.of(Res.get("wallet.send.error.timedOut"));
                    case DAEMON_UNAVAILABLE, CLIENT_NOT_READY -> Optional.empty();
                    default -> findDetailText(walletException)
                            .map(detail -> Res.get("wallet.send.error.details", detail));
                })
                .orElseGet(() -> toMessage(throwable));
    }

    // A send which musigd stated as not applied made no payment: the daemon took back the record of a payment which
    // the node refused, or never built one (wallet-state.md, Broadcast failure of a send rule 1). The text says so,
    // and names the node where the daemon did. Only for a send: a refused rebroadcast concerns a recorded transaction.
    // A wrong password, a locked wallet and an invalid request keep their own texts.
    private static Optional<String> findNotSentMessage(Throwable throwable, boolean walletSyncing) {
        return WalletCallOutcome.findWalletException(throwable)
                .filter(walletException -> walletException.getDaemonOutcome()
                        .filter(outcome -> outcome == MusigdOutcome.NOT_APPLIED_PERMANENT
                                || outcome == MusigdOutcome.NOT_APPLIED_RETRYABLE)
                        .isPresent())
                .flatMap(walletException -> {
                    Optional<MusigdReason> daemonReason = walletException.getDaemonReason();
                    Optional<String> detail = findDetailText(walletException);
                    return switch (walletException.getReason()) {
                        // On a send, DAEMON_NOT_READY is the daemon's wait limit for the locks of other wallet
                        // operations (bisq-musig SendToAddress): the daemon was busy, not unreachable. A
                        // restored wallet whose scan is not applied yet gives the same reason (bisq-musig wallet/src/error.rs Recovering), so
                        // while the wallet syncs the text names the sync
                        case DAEMON_UNAVAILABLE, CLIENT_NOT_READY -> Optional.of(daemonReason
                                .map(reason -> switch (reason) {
                                    case CHAIN_BACKEND_UNAVAILABLE -> Res.get("wallet.send.error.notSent.nodeStartingUp");
                                    case DAEMON_NOT_READY -> walletSyncing
                                            ? Res.get("wallet.send.error.notSent.walletSyncing")
                                            : Res.get("wallet.send.error.notSent.walletBusy");
                                    default -> Res.get("wallet.send.error.notSent.daemonUnavailable");
                                })
                                .orElseGet(() -> Res.get("wallet.send.error.notSent.daemonUnavailable")));
                        case DAEMON_ERROR -> Optional.of(detail
                                .map(text -> daemonReason.filter(MusigdReason.BROADCAST_REJECTED::equals).isPresent()
                                        ? Res.get("wallet.send.error.notSent.nodeRefused", text)
                                        : Res.get("wallet.send.error.notSent", text))
                                .orElseGet(() -> Res.get("wallet.send.error.notSent.noReason")));
                        default -> Optional.empty();
                    };
                });
    }

    // A failed broadcast and a lost answer do not say whether the transaction went out. The text of a failed broadcast
    // is that of a send, which names the transaction itself.
    public static String toRebroadcastFailureMessage(String txId, Throwable throwable) {
        boolean broadcastFailed = findUnbroadcastTxId(throwable).isPresent();
        if (!broadcastFailed && !WalletCallOutcome.isUnknown(throwable)) {
            return Res.get("wallet.send.rebroadcast.failed", txId, toMessage(throwable));
        }
        Optional<String> reason = broadcastFailed
                ? WalletCallOutcome.findWalletException(throwable)
                .flatMap(WalletSendErrors::findDetailText)
                .map(detail -> Res.get("wallet.send.error.details", detail))
                : Optional.of(toUnknownOutcomeReason(throwable));
        return Res.get("wallet.send.rebroadcast.outcomeUnknown", txId) + reason.map(text -> "\n\n" + text).orElse("");
    }

    // Not a failure for the user: there is nothing to broadcast
    public static boolean isAlreadyConfirmed(Throwable throwable) {
        return WalletCallOutcome.findWalletException(throwable)
                .flatMap(WalletException::getDaemonReason)
                .filter(MusigdReason.TX_ALREADY_CONFIRMED::equals)
                .isPresent();
    }

    public static String toMessage(Throwable throwable) {
        return WalletCallOutcome.findWalletException(throwable)
                .map(walletException -> switch (walletException.getReason()) {
                    case WRONG_PASSWORD -> Res.get("wallet.send.error.wrongPassword");
                    case BROADCAST_FAILED -> Res.get("wallet.send.error.broadcastFailed",
                            walletException.getUnbroadcastTxId().orElse(""));
                    case WALLET_NOT_OPEN -> Res.get("wallet.send.error.walletNotOpen");
                    case DAEMON_UNAVAILABLE, CLIENT_NOT_READY -> Res.get("wallet.protectWallet.error.daemonUnavailable");
                    case CALL_TIMED_OUT -> Res.get("wallet.protectWallet.error.timedOut");
                    case SEND_NOT_STARTED -> Res.get("wallet.send.error.notStarted",
                            toReadFailureMessage(walletException.getCause()));
                    case SEND_UNRESOLVED -> Res.get("wallet.send.error.sendUnresolved");
                    // The message is the client's log line, never a text for the user
                    case INVALID_REQUEST -> findDetailText(walletException)
                            .map(detail -> Res.get("wallet.send.error.refused", detail))
                            .orElse(Res.get("wallet.send.error.refused.noDetails"));
                    // The daemon reports insufficient funds as an internal error with a readable description
                    default -> findDetailText(walletException)
                            .map(detail -> Res.get("wallet.send.error.failed", detail))
                            .orElse(Res.get("wallet.protectWallet.error.daemonError"));
                })
                .orElse(Res.get("wallet.protectWallet.error.daemonError"));
    }

    // Why the list before a send failed. The timeout text offers to send again, which is safe here: nothing left the app.
    private static String toReadFailureMessage(Throwable throwable) {
        return Res.get(WalletCallOutcome.findWalletException(throwable)
                .map(walletException -> switch (walletException.getReason()) {
                    case DAEMON_UNAVAILABLE, CLIENT_NOT_READY -> "wallet.protectWallet.error.daemonUnavailable";
                    case CALL_TIMED_OUT -> "wallet.send.error.notStarted.timedOut";
                    default -> "wallet.protectWallet.error.daemonError";
                })
                .orElse("wallet.protectWallet.error.daemonError"));
    }
}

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

import bisq.common.mu_sig.MusigdOutcome;

import java.util.Optional;
import java.util.concurrent.CompletionException;

/**
 * Whether a failed wallet call that changes the wallet may still have taken effect (wallet-state.md, Broadcast failure
 * of a send rule 7). The send screen, the gate of a send of unknown outcome, the password change and the restore read
 * the same rule.
 */
public final class WalletCallOutcome {
    private WalletCallOutcome() {
    }

    // Only a refusal which the app can identify means that the call had no effect. A daemon error with a description is
    // not one: the daemon reports a refused send such as insufficient funds as INTERNAL with a description, and grpc-java
    // reports some broken connections the same way, after the request may have reached the daemon.
    // An outcome which musigd stated in its error detail decides (bisq-musig ADR-0009 D3).
    public static boolean isUnknown(Throwable throwable) {
        return findWalletException(throwable)
                .map(walletException -> walletException.getDaemonOutcome()
                        .map(outcome -> outcome == MusigdOutcome.MAYBE_APPLIED)
                        .orElseGet(() -> isUnknown(walletException.getReason())))
                .orElse(true);
    }

    public static Optional<WalletException> findWalletException(Throwable throwable) {
        Throwable cause = throwable instanceof CompletionException && throwable.getCause() != null
                ? throwable.getCause()
                : throwable;
        return cause instanceof WalletException walletException ? Optional.of(walletException) : Optional.empty();
    }

    private static boolean isUnknown(WalletException.Reason reason) {
        return switch (reason) {
            case WRONG_PASSWORD, INVALID_REQUEST, WALLET_NOT_OPEN, UNSUPPORTED_CALL, CLIENT_NOT_READY,
                 WALLET_MISSING, WALLET_ALREADY_EXISTS, RESTORE_IN_PROGRESS, WALLET_DIRECTORY_UNCHECKED,
                 BROADCAST_FAILED, SEND_UNRESOLVED, SEND_NOT_STARTED -> false;
            case DAEMON_UNAVAILABLE, CALL_TIMED_OUT, DAEMON_ERROR -> true;
        };
    }
}

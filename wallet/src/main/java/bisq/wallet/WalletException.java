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
import bisq.common.mu_sig.MusigdReason;
import lombok.Getter;

import java.util.Optional;

@Getter
public class WalletException extends RuntimeException {
    public enum Reason {
        WALLET_NOT_OPEN,
        WALLET_MISSING,
        // A restore found a wallet open or in the wallet directory and wrote nothing
        WALLET_ALREADY_EXISTS,
        // Another restore of this app still runs; this one was not sent
        RESTORE_IN_PROGRESS,
        // The daemon cannot check whether its wallet directory holds the wallet which this install recorded
        WALLET_DIRECTORY_UNCHECKED,
        // The daemon built, signed and recorded the transaction, but could not broadcast it
        BROADCAST_FAILED,
        WRONG_PASSWORD,
        INVALID_REQUEST,
        DAEMON_UNAVAILABLE,
        UNSUPPORTED_CALL,
        CLIENT_NOT_READY,
        CALL_TIMED_OUT,
        DAEMON_ERROR,
        // Another send is in flight, or an earlier one of unknown outcome is not resolved (UnknownOutcomeSend); this one
        // was not sent
        SEND_UNRESOLVED,
        // The transactions could not be listed before a send, so it never left the app. The cause says why.
        SEND_NOT_STARTED
    }

    private final Reason reason;
    private final Optional<String> detail;
    private final Optional<String> unbroadcastTxId;
    // The outcome musigd stated in its error detail (bisq-musig ADR-0009 D3), or NOT_APPLIED_RETRYABLE for a call the
    // client never sent; empty if the outcome is not known (no detail) or no call was attempted
    private final Optional<MusigdOutcome> daemonOutcome;
    // The reason musigd stated in its error detail, finer than `reason`: for example CHAIN_BACKEND_UNAVAILABLE (the
    // Bitcoin node of the daemon still starts up) and SHUTTING_DOWN are both DAEMON_UNAVAILABLE. Empty without a detail.
    private final Optional<MusigdReason> daemonReason;

    public WalletException(Reason reason, String message, Optional<String> detail, Throwable cause) {
        this(reason, message, detail, cause, Optional.empty());
    }

    public WalletException(Reason reason,
                           String message,
                           Optional<String> detail,
                           Throwable cause,
                           Optional<String> unbroadcastTxId) {
        this(reason, message, detail, cause, unbroadcastTxId, Optional.empty());
    }

    public WalletException(Reason reason,
                           String message,
                           Optional<String> detail,
                           Throwable cause,
                           Optional<String> unbroadcastTxId,
                           Optional<MusigdOutcome> daemonOutcome) {
        this(reason, message, detail, cause, unbroadcastTxId, daemonOutcome, Optional.empty());
    }

    public WalletException(Reason reason,
                           String message,
                           Optional<String> detail,
                           Throwable cause,
                           Optional<String> unbroadcastTxId,
                           Optional<MusigdOutcome> daemonOutcome,
                           Optional<MusigdReason> daemonReason) {
        super(message, cause);
        this.reason = reason;
        this.detail = detail;
        this.unbroadcastTxId = unbroadcastTxId;
        this.daemonOutcome = daemonOutcome;
        this.daemonReason = daemonReason;
    }
}

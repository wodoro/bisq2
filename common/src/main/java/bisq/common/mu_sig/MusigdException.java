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

package bisq.common.mu_sig;

import lombok.Getter;

import javax.annotation.Nullable;
import java.util.Optional;
import java.util.OptionalInt;

/**
 * A failed musigd call, decided by the daemon's {@code ErrorDetail} where it sent one (bisq-musig ADR-0009 D3). It
 * holds no gRPC type, so that domain code can handle it without a dependency on the transport.
 */
@Getter
public final class MusigdException extends RuntimeException {
    private final String rpcName;
    private final MusigdReason reason;
    private final MusigdOutcome outcome;
    // The gRPC status code name, such as FAILED_PRECONDITION
    private final String statusCode;
    // False if the client decided the outcome without an ErrorDetail of the daemon
    private final boolean hasDaemonDetail;
    private final OptionalInt retryAtTip;
    private final Optional<String> txId;
    private final Optional<String> field;
    private final Optional<String> faultCause;
    // INSUFFICIENT_FUNDS of GetNonceShares: what the wallet lacked for the deposit, its fee and the Redirect reserve
    private final Optional<MusigdReserveShortfall> reserveShortfall;
    /**
     * The message without the daemon's description. The description can name local state (amounts, paths, wallet or
     * store condition), so text for another party, such as the error report to the trade peer, uses only this.
     */
    private final String summary;

    public MusigdException(String rpcName,
                           MusigdReason reason,
                           MusigdOutcome outcome,
                           String statusCode,
                           boolean hasDaemonDetail,
                           OptionalInt retryAtTip,
                           Optional<String> txId,
                           Optional<String> field,
                           Optional<String> faultCause,
                           Optional<String> description,
                           Throwable cause) {
        this(rpcName, reason, outcome, statusCode, hasDaemonDetail, retryAtTip, txId, field, faultCause,
                Optional.empty(), description, cause);
    }

    public MusigdException(String rpcName,
                           MusigdReason reason,
                           MusigdOutcome outcome,
                           String statusCode,
                           boolean hasDaemonDetail,
                           OptionalInt retryAtTip,
                           Optional<String> txId,
                           Optional<String> field,
                           Optional<String> faultCause,
                           Optional<MusigdReserveShortfall> reserveShortfall,
                           Optional<String> description,
                           Throwable cause) {
        super(summary(rpcName, statusCode, reason, outcome) + description.map(d -> ": " + d).orElse(""), cause);
        this.summary = summary(rpcName, statusCode, reason, outcome);
        this.rpcName = rpcName;
        this.reason = reason;
        this.outcome = outcome;
        this.statusCode = statusCode;
        this.hasDaemonDetail = hasDaemonDetail;
        this.retryAtTip = retryAtTip;
        this.txId = txId;
        this.field = field;
        this.faultCause = faultCause;
        this.reserveShortfall = reserveShortfall;
    }

    private static String summary(String rpcName, String statusCode, MusigdReason reason, MusigdOutcome outcome) {
        return rpcName + " failed with " + statusCode + " (reason " + reason + ", outcome " + outcome + ")";
    }

    /**
     * A failure which the client decided from an answer of the daemon, so without an ErrorDetail and with the status OK.
     */
    public static MusigdException decidedByClient(String rpcName,
                                                  MusigdReason reason,
                                                  MusigdOutcome outcome,
                                                  Optional<String> description,
                                                  @Nullable Throwable cause) {
        return new MusigdException(rpcName, reason, outcome, "OK", false, OptionalInt.empty(), Optional.empty(),
                Optional.empty(), Optional.empty(), description, cause);
    }

    public boolean mayHaveApplied() {
        return outcome == MusigdOutcome.MAYBE_APPLIED;
    }
}

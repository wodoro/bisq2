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

import java.util.Arrays;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * The reasons of musigd's {@code ErrorDetail} (daemon.proto, bisq-musig ADR-0009 D3), with their proto numbers. A new
 * reason is a minor API change of the daemon, so an unknown number is no error: it maps to {@link #UNKNOWN}.
 */
@Getter
public enum MusigdReason {
    UNSPECIFIED(0),
    // UNAVAILABLE, retryable
    STORE_LOCKED(1),
    DAEMON_NOT_READY(2),
    CHAIN_BACKEND_UNAVAILABLE(3),
    SHUTTING_DOWN(4),
    // UNAUTHENTICATED, retryable after a cookie re-read
    UNAUTHENTICATED(5),
    // FAILED_PRECONDITION, retryable
    WALLET_NOT_OPEN(6),
    TX_NOT_YET_VALID(7),
    INSUFFICIENT_FUNDS(8),
    FEE_ESTIMATE_STALE(9),
    TRADE_UNRECONCILED(10),
    // FAILED_PRECONDITION, permanent
    ILLEGAL_STATE(11),
    CONFLICTING_REPLAY(12),
    SETUP_ABORTED(13),
    TRADE_DEGRADED(14),
    // A fault (a panic) left the trade in an unknown state: every later call on the trade gets this
    // until a restart, which loses the in-memory trade (ADR-0004). Other trades go on.
    TRADE_QUARANTINED(15),
    FEE_TOO_LOW(16),
    FEE_RATE_MISMATCH(17),
    PAYOUT_NOT_BUILDABLE(18),
    INPUTS_SPENT(19),
    TX_ALREADY_CONFIRMED(20),
    BROADCAST_REJECTED(21),
    TRADE_WALLET_NOT_CONFIGURED(22),
    TRADES_DISABLED_ON_NETWORK(23),
    PROTOCOL_VERSION_UNSUPPORTED(24),
    // INVALID_ARGUMENT, permanent
    INVALID_REQUEST(25),
    INVALID_PEER_DATA(26),
    PEER_SIGNATURE_INVALID(27),
    PEER_PSBT_INVALID(28),
    INVALID_RECEIVER_LIST(29),
    INVALID_EVIDENCE(30),
    NONCE_REUSE_REFUSED(31),
    INVALID_TRADE_PARAMETERS(32),
    WEAK_PASSWORD(33),
    // NOT_FOUND, permanent
    TRADE_NOT_FOUND(34),
    TX_NOT_FOUND(35),
    // ALREADY_EXISTS, permanent
    TRADE_ALREADY_EXISTS(36),
    WALLET_ALREADY_EXISTS(37),
    // PERMISSION_DENIED, permanent
    WRONG_PASSWORD(38),
    // INTERNAL, maybe applied
    INTERNAL_ERROR(39),
    STORE_FAILURE(40),
    BROADCAST_FAILED(41),
    RECORD_FAILED(42),
    // FAILED_PRECONDITION, retryable: a tx and its CPFP child would pass their spend cap while the tx alone pays less
    // than the relay floor; the same request can succeed once the fee market falls
    FEES_TOO_HIGH(43),
    // 44 and 45 are reserved by musigd.
    // FAILED_PRECONDITION, permanent: PublishDepositTx from the deposit deadline on (TradeStatus.depositDeadline) with
    // the DepositTx in no block; musigd then reclaims the trader's deposit inputs instead (ADR-0005 D7). It must not
    // fail the trade by itself; the trade status RECLAIMED does
    DEPOSIT_TIMED_OUT(46),
    // FAILED_PRECONDITION, retryable: SignCustomPayoutTx for a new signature while TradeStatus.depositTimeout reads
    // RECLAIMING. The DepositTx may still confirm, and then the same request signs; once the reclaim is final the
    // answer is DEPOSIT_TIMED_OUT. The client gives it too, from TradeStatus.depositTimeout, to a step which it holds
    // back during a reclaim (the maker's repeated message C)
    DEPOSIT_RECLAIMING(47),
    // FAILED_PRECONDITION, permanent: AbortTradeSetup of a trade whose own SignDepositTx committed. Nothing was aborted
    // or released; the trade goes on, and its coins stay reserved until its DepositTx or a conflicting spend is final
    TRADE_COMMITTED(48),
    // No daemon.proto reason: the reason number is unknown to this client, which then decides by the outcome
    UNKNOWN(-1),
    // No daemon.proto reason: the client did not send the call, for example because it found no cookie
    NOT_SENT(-2);

    private static final Map<Integer, MusigdReason> BY_NUMBER = Arrays.stream(values())
            .filter(reason -> reason.number >= 0)
            .collect(Collectors.toUnmodifiableMap(reason -> reason.number, Function.identity()));

    private final int number;

    MusigdReason(int number) {
        this.number = number;
    }

    public static MusigdReason fromNumber(int number) {
        return BY_NUMBER.getOrDefault(number, UNKNOWN);
    }
}

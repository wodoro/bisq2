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

package bisq.trade.mu_sig;

import bisq.common.util.StringUtils;
import bisq.trade.protobuf.TradeStatus;

import java.util.Optional;

import static com.google.common.base.Preconditions.checkArgument;

/**
 * What the daemon reports about one trade (GetTradeStatus). bisq2 uses it to reconcile a step whose outcome is in doubt
 * and to learn that the daemon closed the trade itself, for example the buyer's trade after the seller published the
 * Swap Tx.
 *
 * @param status     The setup, live, degraded, aborted or unloadable status, UNKNOWN for a value of a newer daemon
 * @param state      The stable name of the daemon's trade state, empty for an aborted or unloadable trade
 * @param errorState Empty, or the daemon's error state such as Reorged
 * @param stateSeq   How often the daemon stored the trade, never negative. Not read yet: kept for a reconcile which
 *                   compares it with the value before a step (ADR-0009 D4, stored requests)
 */
public record MuSigDaemonTradeStatus(Status status, String state, Optional<String> errorState, long stateSeq) {
    // The daemon's names are short; a longer text is not one of them and is cut for the log
    private static final int MAX_NAME_LENGTH = 64;
    static final String FORCED_CLOSE_STATE = "TradeClosed:Forced";
    private static final String CLOSED_STATE_PREFIX = "TradeClosed";

    public MuSigDaemonTradeStatus {
        checkArgument(stateSeq >= 0, "stateSeq must not be negative");
    }

    public enum Status {
        // SignDepositTx is not committed yet
        SETUP,
        // SignDepositTx is committed, closed trades included
        LIVE,
        // A live trade which a restart left unwatched or with a stored tx which does not load
        DEGRADED,
        // A setup which a restart ended; every later call on the trade is refused
        ABORTED,
        // A stored trade whose record does not load
        UNLOADABLE,
        // A value which this client does not know
        UNKNOWN;

        static Status fromDaemonName(String name) {
            return switch (name) {
                case "setup" -> SETUP;
                case "live" -> LIVE;
                case "degraded" -> DEGRADED;
                case "aborted" -> ABORTED;
                case "unloadable" -> UNLOADABLE;
                default -> UNKNOWN;
            };
        }
    }

    public static MuSigDaemonTradeStatus fromProto(TradeStatus proto) {
        String errorState = toName(proto.getErrorState());
        return new MuSigDaemonTradeStatus(Status.fromDaemonName(proto.getStatus()),
                toName(proto.getState()),
                errorState.isEmpty() ? Optional.empty() : Optional.of(errorState),
                toStateSeq(proto.getStateSeq()));
    }

    /**
     * The status of a daemon which has no GetTradeStatus.
     */
    public static MuSigDaemonTradeStatus unknown() {
        return new MuSigDaemonTradeStatus(Status.UNKNOWN, "", Optional.empty(), 0);
    }

    // A uint64 above Long.MAX_VALUE arrives as a negative long; it is kept as the largest value instead of wrapping
    static long toStateSeq(long uint64) {
        return uint64 < 0 ? Long.MAX_VALUE : uint64;
    }

    private static String toName(String daemonName) {
        return StringUtils.truncate(daemonName, MAX_NAME_LENGTH);
    }

    /**
     * Whether the daemon closed the trade from the chain after the peer published the Swap Tx (musigd
     * {@code close_on_swap}, ADR-0005 D1).
     */
    public boolean isForceClosed() {
        return FORCED_CLOSE_STATE.equals(state);
    }

    /**
     * Whether the daemon closed the trade in any way, for example cooperatively, by a custom payout or forced.
     */
    public boolean isClosed() {
        return state.startsWith(CLOSED_STATE_PREFIX);
    }
}

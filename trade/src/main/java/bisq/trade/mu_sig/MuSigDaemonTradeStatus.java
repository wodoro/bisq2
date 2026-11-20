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
import java.util.Set;

import static com.google.common.base.Preconditions.checkArgument;

/**
 * What the daemon reports about one trade (GetTradeStatus). bisq2 uses it to reconcile a step whose outcome is in doubt
 * and to learn that the daemon closed the trade itself, for example the buyer's trade after the seller published the
 * Swap Tx.
 *
 * @param status     The setup, live, degraded, aborted or unloadable status, UNKNOWN for a value of a newer daemon
 * @param state      The stable name of the daemon's trade state, empty for an aborted or unloadable trade
 * @param errorState Empty, or the daemon's error state such as Reorged
 * @param stateSeq        How often the daemon stored the trade, never negative. Not read yet: kept for a reconcile
 *                        which compares it with the value before a step (ADR-0009 D4, stored requests)
 * @param depositDeadline The tip from which the daemon reclaims this trader's deposit inputs if the DepositTx is in no
 *                        block until then (ADR-0005 D7), 0 if no deadline applies
 * @param depositTimeout  How far the daemon is with that reclaim
 * @param swapDueTip      The seller's tip from which the daemon sends the Swap Tx and closes the trade Forced by
 *                        itself (ADR-0002 D4), 0 without such an obligation
 */
public record MuSigDaemonTradeStatus(Status status,
                                     String state,
                                     Optional<String> errorState,
                                     long stateSeq,
                                     long depositDeadline,
                                     DepositTimeout depositTimeout,
                                     long swapDueTip) {
    // The daemon's names are short; a longer text is not one of them and is cut for the log
    private static final int MAX_NAME_LENGTH = 64;
    static final String FORCED_CLOSE_STATE = "TradeClosed:Forced";
    private static final String CLOSED_STATE_PREFIX = "TradeClosed";
    // The states which follow a Warning Tx: no bisq2 step posts or answers one (ADR-0004, musigd state.rs)
    public static final Set<String> WARNING_PATH_STATES = Set.of("BuyersWarning", "SellersWarning",
            "TradeClosed:BuyersRedirect", "TradeClosed:SellersRedirect", "TradeClosed:BuyersClaim",
            "TradeClosed:SellersClaim", "TradeClosed:Penalty");

    public MuSigDaemonTradeStatus {
        checkArgument(stateSeq >= 0, "stateSeq must not be negative");
        checkArgument(depositDeadline >= 0 && swapDueTip >= 0, "A height must not be negative");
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

    /**
     * TradeStatus.depositTimeout. A client fails the trade on the exact value RECLAIMED only and treats every other
     * value as pending, as the daemon may add values.
     */
    public enum DepositTimeout {
        // No reclaim, or the DepositTx confirmed first
        NONE,
        // From the deadline on, or once another tx spends or is queued to spend a deposit input of this trader
        RECLAIMING,
        // That spend is final: the DepositTx can never confirm and the trade is over
        RECLAIMED,
        // A value which this client does not know
        UNKNOWN;

        static DepositTimeout fromDaemonName(String name) {
            return switch (name) {
                case "" -> NONE;
                case "RECLAIMING" -> RECLAIMING;
                case "RECLAIMED" -> RECLAIMED;
                default -> UNKNOWN;
            };
        }
    }

    public static MuSigDaemonTradeStatus fromProto(TradeStatus proto) {
        String errorState = toName(proto.getErrorState());
        return new MuSigDaemonTradeStatus(Status.fromDaemonName(proto.getStatus()),
                toName(proto.getState()),
                errorState.isEmpty() ? Optional.empty() : Optional.of(errorState),
                toStateSeq(proto.getStateSeq()),
                Integer.toUnsignedLong(proto.getDepositDeadline()),
                DepositTimeout.fromDaemonName(proto.getDepositTimeout()),
                Integer.toUnsignedLong(proto.getSwapDueTip()));
    }

    /**
     * The status of a daemon which has no GetTradeStatus.
     */
    public static MuSigDaemonTradeStatus unknown() {
        return new MuSigDaemonTradeStatus(Status.UNKNOWN, "", Optional.empty(), 0, 0, DepositTimeout.NONE, 0);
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

    /**
     * Whether the daemon's trade is in a Warning state or in a closure after a Warning Tx (Redirect, Claim, Penalty).
     * bisq2 has no state for these, so the user must be told.
     */
    public boolean isOnTheWarningPath() {
        return WARNING_PATH_STATES.contains(state);
    }

    /**
     * Whether the daemon reports a reclaim of this trader's deposit inputs which it started or completed. An unknown
     * value is pending, but bisq2 does not know that it is a reclaim, so it is not one here.
     */
    public boolean isDepositReclaimStarted() {
        return depositTimeout == DepositTimeout.RECLAIMING || depositTimeout == DepositTimeout.RECLAIMED;
    }

    /**
     * Whether the daemon reclaimed this trader's deposit inputs for good, so the DepositTx can never confirm.
     */
    public boolean isDepositReclaimed() {
        return depositTimeout == DepositTimeout.RECLAIMED;
    }
}

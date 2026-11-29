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
import bisq.trade.protobuf.CustomPayoutStatus;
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
 * @param customPayout    This trader's signed Custom Payout Tx, once SignCustomPayoutTx signed it (ADR-0006)
 * @param warningObligationsEnded Whether no Warning Tx of the trade can confirm any more, so its closure can no longer
 *                                be replaced by a Warning path closure (ADR-0004 D6). False from a daemon without the
 *                                field (bisq-musig before 5eefcec, such as 14f58e0) and for {@link #unknown()}. Kept
 *                                as the daemon sends it, not combined with status or errorState: which of them a
 *                                decision needs as well is the rule of that decision. The daemon sends true only for a
 *                                live trade whose chain snapshot has no alert. Alerts that it keeps in memory only end
 *                                at its restart, and true can show for a moment before the resubmission drops a beaten
 *                                tx with an alert (rpc.proto). The removal of the account data of a finished
 *                                trade reads it (MuSigAccountDataRedaction, closed-trades.md rule 13g)
 */
public record MuSigDaemonTradeStatus(Status status,
                                     String state,
                                     Optional<String> errorState,
                                     long stateSeq,
                                     long depositDeadline,
                                     DepositTimeout depositTimeout,
                                     long swapDueTip,
                                     Optional<CustomPayout> customPayout,
                                     boolean warningObligationsEnded) {
    // The daemon's names are short; a longer text is not one of them and is cut for the log
    private static final int MAX_NAME_LENGTH = 64;
    static final String COOPERATIVE_CLOSE_STATE = "TradeClosed:Cooperative";
    static final String FORCED_CLOSE_STATE = "TradeClosed:Forced";
    static final String CUSTOM_CLOSE_STATE = "TradeClosed:Custom";
    static final String SELLER_READY_TO_RELEASE_STATE = "SellerReadyToRelease";
    private static final String CONFLICTING_CUSTOM_PAYOUT = "ConflictingCustomPayout";
    private static final String CONFLICTING_SWAP = "ConflictingSwap";
    private static final String CLOSED_STATE_PREFIX = "TradeClosed";
    // musigd names every closure TradeClosed:<closure>. MuSigDaemonClosure and isPastCustomPayoutSigning read this
    // full prefix, so that a bare TradeClosed, which musigd does not send, is an unknown state for them and changes
    // nothing (fail closed); isClosed reads the shorter one
    static final String CLOSURE_STATE_PREFIX = CLOSED_STATE_PREFIX + ":";
    // The states which follow a Warning Tx (ADR-0004, musigd state.rs). musigd posts, answers and claims by itself, and
    // the trade follows these states (MuSigDaemonClosure, warning-path.md)
    public static final Set<String> WARNING_PATH_STATES = Set.of("BuyersWarning", "SellersWarning",
            "TradeClosed:BuyersRedirect", "TradeClosed:SellersRedirect", "TradeClosed:BuyersClaim",
            "TradeClosed:SellersClaim", "TradeClosed:Penalty");
    // The states in which musigd can still sign a custom payout (SignCustomPayoutTx, bisq-musig protocol state.rs)
    private static final Set<String> CUSTOM_PAYOUT_SIGNABLE_STATES = Set.of("Deposit", "BuyerReadyToRelease");
    // Open states which follow the signable ones and from which musigd signs no custom payout
    private static final Set<String> PAST_CUSTOM_PAYOUT_SIGNING_OPEN_STATES = Set.of(SELLER_READY_TO_RELEASE_STATE,
            "BuyersWarning", "SellersWarning");

    public MuSigDaemonTradeStatus {
        checkArgument(stateSeq >= 0, "stateSeq must not be negative");
        checkArgument(depositDeadline >= 0 && swapDueTip >= 0, "A height must not be negative");
    }

    // A status in which the Warning obligations have not ended: warningObligationsEnded is false, the fail-closed value
    public MuSigDaemonTradeStatus(Status status,
                                  String state,
                                  Optional<String> errorState,
                                  long stateSeq,
                                  long depositDeadline,
                                  DepositTimeout depositTimeout,
                                  long swapDueTip,
                                  Optional<CustomPayout> customPayout) {
        this(status, state, errorState, stateSeq, depositDeadline, depositTimeout, swapDueTip, customPayout, false);
    }

    // A status without a custom payout
    public MuSigDaemonTradeStatus(Status status,
                                  String state,
                                  Optional<String> errorState,
                                  long stateSeq,
                                  long depositDeadline,
                                  DepositTimeout depositTimeout,
                                  long swapDueTip) {
        this(status, state, errorState, stateSeq, depositDeadline, depositTimeout, swapDueTip, Optional.empty());
    }

    /**
     * TradeStatus.customPayout. The status is the daemon's memory of its own signature. It survives a restart of
     * bisq2 and of the daemon: the daemon stores the last known send outcome with the trade, so sendState reads after
     * a restart as before it (since bisq-musig 14f58e0).
     *
     * @param finalized Whether CustomCloseTrade verified the peer's signatures and stored the signed tx
     */
    public record CustomPayout(String txId,
                               long buyersPayoutAmountIncludingFee,
                               long sellersPayoutAmountIncludingFee,
                               long feeRate,
                               boolean finalized,
                               SendState sendState) {
        public CustomPayout {
            checkArgument(buyersPayoutAmountIncludingFee >= 0 && sellersPayoutAmountIncludingFee >= 0 && feeRate >= 0,
                    "A custom payout amount or rate must not be negative");
        }

        static CustomPayout fromProto(CustomPayoutStatus proto) {
            return new CustomPayout(toName(proto.getTxId()),
                    toUnsigned(proto.getBuyersPayoutAmountIncludingFee()),
                    toUnsigned(proto.getSellersPayoutAmountIncludingFee()),
                    toUnsigned(proto.getFeeRate()),
                    proto.getFinalized(),
                    SendState.fromDaemonName(proto.getSendState()));
        }
    }

    /**
     * CustomPayoutStatus.sendState (RD-20). New values may be added; the proto tells a client to read an unknown value
     * as QUEUED.
     */
    public enum SendState {
        // Only this trader's signature exists
        SIGNED,
        // Finalized and not known to be sent; the daemon resubmits it
        QUEUED,
        // The chain shows it, a node took it, or the trade closed on it
        SENT,
        // The node refused its last submission; it stays queued and is resubmitted, so this may pass
        REFUSED,
        // Another spend of the deposit payouts is in a block, so the payout can never confirm (unless a reorg)
        BEATEN;

        static SendState fromDaemonName(String name) {
            return switch (name) {
                case "SIGNED" -> SIGNED;
                case "SENT" -> SENT;
                case "REFUSED" -> REFUSED;
                case "BEATEN" -> BEATEN;
                default -> QUEUED;
            };
        }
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
                Integer.toUnsignedLong(proto.getSwapDueTip()),
                proto.hasCustomPayout()
                        ? Optional.of(CustomPayout.fromProto(proto.getCustomPayout()))
                        : Optional.empty(),
                proto.getWarningObligationsEnded());
    }

    /**
     * The status of a daemon which has no GetTradeStatus.
     */
    public static MuSigDaemonTradeStatus unknown() {
        return new MuSigDaemonTradeStatus(Status.UNKNOWN, "", Optional.empty(), 0, 0, DepositTimeout.NONE, 0);
    }

    // A uint64 above Long.MAX_VALUE arrives as a negative long; it is kept as the largest value instead of wrapping
    static long toStateSeq(long uint64) {
        return toUnsigned(uint64);
    }

    private static long toUnsigned(long uint64) {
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
     * Whether the seller's daemon released its key share (message F) and waits for the buyer's message G or for its
     * swap due tip.
     */
    public boolean isSellerReadyToRelease() {
        return SELLER_READY_TO_RELEASE_STATE.equals(state);
    }

    /**
     * Whether the daemon closed the trade on the Custom Payout Tx (its first confirmation, or this trader's
     * CustomCloseTrade once the tx was sent).
     */
    public boolean isCustomClosed() {
        return CUSTOM_CLOSE_STATE.equals(state);
    }

    /**
     * Whether this trader's Warning Tx was posted but the Custom Payout Tx, signed before, confirmed instead; the daemon
     * then closes the trade Custom (ADR-0006 D5, ADR-0004 D6), and a trade in its own Warning state follows to
     * CUSTOM_PAYOUT_CLOSED_TRADE (MuSigDaemonClosure).
     */
    public boolean isConflictingCustomPayout() {
        return errorState.filter(CONFLICTING_CUSTOM_PAYOUT::equals).isPresent();
    }

    /**
     * Whether the buyer sent its Custom Payout Tx but the seller's Swap Tx confirmed instead: the daemon moves the
     * buyer's trade from TradeClosed:Custom to TradeClosed:Forced, and the buyer gets its payout from the Swap Tx
     * (ADR-0006 D5).
     */
    public boolean isConflictingSwap() {
        return errorState.filter(CONFLICTING_SWAP::equals).isPresent();
    }

    /**
     * Whether the daemon closed the trade in any way, for example cooperatively, by a custom payout or forced.
     */
    public boolean isClosed() {
        return state.startsWith(CLOSED_STATE_PREFIX);
    }

    /**
     * Whether musigd can still sign a custom payout of the trade in its state.
     */
    public boolean isCustomPayoutSignable() {
        return CUSTOM_PAYOUT_SIGNABLE_STATES.contains(state);
    }

    /**
     * Whether musigd signs no custom payout of the trade any more: it closed the trade (a state named
     * TradeClosed:&lt;closure&gt;), or the trade is in an open state which follows the signable ones.
     */
    public boolean isPastCustomPayoutSigning() {
        return state.startsWith(CLOSURE_STATE_PREFIX) || PAST_CUSTOM_PAYOUT_SIGNING_OPEN_STATES.contains(state);
    }

    /**
     * Whether the daemon's trade is in a Warning state or in a closure after a Warning Tx (Redirect, Claim, Penalty).
     * The trade follows these states from OWN_WARNING_TX_POSTED and PEERS_WARNING_TX_SEEN on (MuSigDaemonClosure); the
     * alert tells the user while it cannot (warning-path.md rule 9).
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

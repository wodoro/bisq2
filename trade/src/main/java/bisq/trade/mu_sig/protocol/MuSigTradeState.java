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

package bisq.trade.mu_sig.protocol;

import bisq.common.fsm.State;
import lombok.Getter;
import lombok.ToString;

import java.util.Arrays;
import java.util.EnumSet;
import java.util.Set;

@ToString
@Getter
public enum MuSigTradeState implements State {
    UNSPECIFIED,

    INIT,

    // In the first part the taker/maker role is the relevant aspect
    // Deposit tx setup phase
    TAKER_INITIALIZED_TRADE,
    MAKER_INITIALIZED_TRADE_AND_CREATED_NONCE_SHARES,
    TAKER_CREATED_NONCE_SHARES_AND_PARTIAL_SIGNATURES,

    // Deposit tx published
    // From here on the DepositTx is signed (see isPastCommitPoint)
    MAKER_CREATED_PARTIAL_SIGNATURES_AND_SIGNED_DEPOSIT_TX(false, true),
    // The taker signed the DepositTx and publishes it in the next step (PublishDepositTxEvent)
    TAKER_SIGNED_DEPOSIT_TX(false, true),
    TAKER_SIGNED_AND_PUBLISHED_DEPOSIT_TX(false, true),
    MAKER_RECEIVED_ACCOUNT_PAYLOAD_AND_DEPOSIT_TX(false, true),
    TAKER_RECEIVED_ACCOUNT_PAYLOAD(false, true),

    // Deposit confirmation phase
    DEPOSIT_TX_CONFIRMED(false, true),

    // From here on the buyer/seller role is the relevant aspect
    // Settlement phase
    BUYER_INITIATED_PAYMENT(false, true),
    SELLER_RECEIVED_INITIATED_PAYMENT_MESSAGE(false, true),
    SELLER_CONFIRMED_PAYMENT_RECEIPT(false, true),

    // Custom payout path
    CUSTOM_PAYOUT_SIGNED(false, true),

    // Warning path (bisq-musig ADR-0004 D6). OWN_WARNING_TX_POSTED follows musigd's own Warning state, which musigd
    // commits before the own Warning Tx leaves, so that tx may not be broadcast or confirmed yet (musigd state.rs).
    // PEERS_WARNING_TX_SEEN follows a confirmed Warning Tx of the peer. The names are relative to the trader, so that
    // the one move between them, the peer's Warning Tx confirmed instead of the own one (ConflictingWarning), rises in
    // the order for both roles
    OWN_WARNING_TX_POSTED(false, true),
    PEERS_WARNING_TX_SEEN(false, true),

    // Cooperative path
    BUYER_CLOSED_TRADE(true),
    SELLER_CLOSED_TRADE(true),

    // Uncooperative path
    BUYER_FORCE_CLOSED_TRADE(true),
    SELLER_FORCE_CLOSED_TRADE(true),

    CUSTOM_PAYOUT_CLOSED_TRADE(true),

    // Closures of the Warning path, which musigd reaches from the chain: the answer to a Warning Tx with the Redirect
    // Tx, the Claim Tx of an unanswered Warning Tx, and the Penalty Tx of a Warning Tx whose key share its poster gave
    // away. musigd reports TradeClosed:Penalty only for its own Penalty Tx, which took the peer's escrow (state.rs
    // ClosureType::Penalty; it never posts its own Warning Tx after it released its key share), so it has one state
    OWN_REDIRECT_CLOSED_TRADE(true),
    PEERS_REDIRECT_CLOSED_TRADE(true),
    OWN_CLAIM_CLOSED_TRADE(true),
    PEERS_CLAIM_CLOSED_TRADE(true),
    PENALTY_CLOSED_TRADE(true),

    FAILED(true),
    FAILED_AT_PEER(true);

    // Explicit sets instead of the order of the constants, so a new state needs a decision (MuSigTradeStateTest)
    // The taker's states after the maker's message B, and the shared states which follow them
    private static final Set<MuSigTradeState> TAKE_OFFER_ANSWERED = EnumSet.of(
            TAKER_CREATED_NONCE_SHARES_AND_PARTIAL_SIGNATURES,
            TAKER_SIGNED_DEPOSIT_TX,
            TAKER_SIGNED_AND_PUBLISHED_DEPOSIT_TX,
            TAKER_RECEIVED_ACCOUNT_PAYLOAD,
            DEPOSIT_TX_CONFIRMED,
            BUYER_INITIATED_PAYMENT,
            SELLER_RECEIVED_INITIATED_PAYMENT_MESSAGE,
            SELLER_CONFIRMED_PAYMENT_RECEIPT,
            CUSTOM_PAYOUT_SIGNED,
            OWN_WARNING_TX_POSTED,
            PEERS_WARNING_TX_SEEN);
    // A Warning Tx can be mined only from W blocks after the DepositTx, so the Warning states follow its confirmation
    private static final Set<MuSigTradeState> AFTER_DEPOSIT_CONFIRMATION = EnumSet.of(
            DEPOSIT_TX_CONFIRMED,
            BUYER_INITIATED_PAYMENT,
            SELLER_RECEIVED_INITIATED_PAYMENT_MESSAGE,
            SELLER_CONFIRMED_PAYMENT_RECEIPT,
            CUSTOM_PAYOUT_SIGNED,
            OWN_WARNING_TX_POSTED,
            PEERS_WARNING_TX_SEEN);
    private static final Set<MuSigTradeState> WARNING_STATES = EnumSet.of(
            OWN_WARNING_TX_POSTED,
            PEERS_WARNING_TX_SEEN);
    // The first state of each side, before the peer's message A (maker) or B (taker). Every other state, UNSPECIFIED
    // of an unknown stored state included, counts as signed: a mediation button disabled in a committed trade would be
    // worse than one which the service refuses
    private static final Set<MuSigTradeState> AWAITING_PEERS_CONTRACT_SIGNATURE = EnumSet.of(
            INIT,
            TAKER_INITIALIZED_TRADE);
    private static final Set<MuSigTradeState> WARNING_PATH_CLOSURES = EnumSet.of(
            OWN_REDIRECT_CLOSED_TRADE,
            PEERS_REDIRECT_CLOSED_TRADE,
            OWN_CLAIM_CLOSED_TRADE,
            PEERS_CLAIM_CLOSED_TRADE,
            PENALTY_CLOSED_TRADE);

    /**
     * For a taker's trade: whether the maker answered the take offer request. The taker leaves TAKER_INITIALIZED_TRADE
     * only with the maker's message B, so a later state which is not final shows that the request was delivered and
     * accepted. A failure is final.
     */
    public boolean isTakeOfferAnsweredByMaker() {
        return TAKE_OFFER_ANSWERED.contains(this);
    }

    /**
     * Whether an open trade reached DEPOSIT_TX_CONFIRMED or a later state. A final state is not.
     */
    public boolean isAfterDepositConfirmation() {
        return AFTER_DEPOSIT_CONFIRMATION.contains(this);
    }

    /**
     * Whether the trade is on the Warning path and waits for its closure from the chain: musigd reports a confirmed
     * Warning Tx of the peer, or its own Warning state, whose Warning Tx may not be broadcast or confirmed yet.
     */
    public boolean isWarningState() {
        return WARNING_STATES.contains(this);
    }

    /**
     * Whether the trade has the contract signature of the peer by its state: the maker gets it with message A, the
     * taker with message B. A mediation or arbitration request needs both contract signatures.
     */
    public boolean hasPeersContractSignature() {
        return !AWAITING_PEERS_CONTRACT_SIGNATURE.contains(this);
    }

    /**
     * Whether the trade closed with the Redirect, Claim or Penalty Tx of the Warning path.
     */
    public boolean isWarningPathClosure() {
        return WARNING_PATH_CLOSURES.contains(this);
    }

    private final boolean isFinalState;
    private final boolean pastCommitPoint;
    private final int ordinal;

    MuSigTradeState() {
        this(false);
    }

    MuSigTradeState(boolean isFinalState) {
        this(isFinalState, false);
    }

    MuSigTradeState(boolean isFinalState, boolean pastCommitPoint) {
        this.isFinalState = isFinalState;
        this.pastCommitPoint = pastCommitPoint;
        ordinal = ordinal();
    }

    /**
     * Whether the trader has signed the DepositTx in its daemon (SignDepositTx): the maker does it on message C, the
     * taker on message D, and both reach a state at or after MAKER_CREATED_PARTIAL_SIGNATURES_AND_SIGNED_DEPOSIT_TX.
     * From then on the peer can publish the DepositTx, so the trade must not end on a peer's error report
     * (ADR-0009 D3 R4). The trade counts as committed already from the write-ahead marker before the call
     * (ADR-0009 R1, see MuSigTrade.isCommitted), which the state cannot show.
     * <p>
     * Each state declares it explicitly, so that adding or moving a state cannot move the commit point by its position.
     */
    public boolean isPastCommitPoint() {
        return pastCommitPoint;
    }

    static MuSigTradeState[] nonFinalStates(boolean pastCommitPoint) {
        return Arrays.stream(values())
                .filter(state -> !state.isFinalState && state.isPastCommitPoint() == pastCommitPoint)
                .toArray(MuSigTradeState[]::new);
    }

    // The maker states published before SetupTradeMessage_C completes. C signs the deposit
    // transaction while the state still reads MAKER_INITIALIZED_TRADE_AND_CREATED_NONCE_SHARES,
    // so this identifies the last completed setup step, not proof that nothing was signed.
    public boolean isMakerSetupPhase() {
        return this == INIT || this == MAKER_INITIALIZED_TRADE_AND_CREATED_NONCE_SHARES;
    }
}

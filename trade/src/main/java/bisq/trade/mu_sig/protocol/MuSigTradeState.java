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

    // Cooperative path
    BUYER_CLOSED_TRADE(true),
    SELLER_CLOSED_TRADE(true),

    // Uncooperative path
    BUYER_FORCE_CLOSED_TRADE(true),
    SELLER_FORCE_CLOSED_TRADE(true),

    CUSTOM_PAYOUT_CLOSED_TRADE(true),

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
            CUSTOM_PAYOUT_SIGNED);
    private static final Set<MuSigTradeState> AFTER_DEPOSIT_CONFIRMATION = EnumSet.of(
            DEPOSIT_TX_CONFIRMED,
            BUYER_INITIATED_PAYMENT,
            SELLER_RECEIVED_INITIATED_PAYMENT_MESSAGE,
            SELLER_CONFIRMED_PAYMENT_RECEIPT,
            CUSTOM_PAYOUT_SIGNED);

    /**
     * For a taker's trade: whether the maker answered the take offer request. The taker leaves TAKER_INITIALIZED_TRADE
     * only with the maker's message B, so a later state which is not final shows that the request was delivered and
     * accepted (BT-27). A failure is final.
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

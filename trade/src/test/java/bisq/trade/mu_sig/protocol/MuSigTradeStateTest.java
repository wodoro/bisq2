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

import org.junit.jupiter.api.Test;

import java.util.EnumSet;
import java.util.List;
import java.util.Set;

import static bisq.trade.mu_sig.protocol.MuSigTradeState.*;
import static org.assertj.core.api.Assertions.assertThat;

class MuSigTradeStateTest {
    // The take offer review shows SUCCESS on the maker's answer, not on the send of the request (BT-27)
    @Test
    void onlyAStateAfterTheMakersAnswerShowsThatTheTakeOfferSucceeded() {
        assertThat(MuSigTradeState.INIT.isTakeOfferAnsweredByMaker()).isFalse();
        assertThat(MuSigTradeState.TAKER_INITIALIZED_TRADE.isTakeOfferAnsweredByMaker()).isFalse();
        assertThat(MuSigTradeState.TAKER_CREATED_NONCE_SHARES_AND_PARTIAL_SIGNATURES.isTakeOfferAnsweredByMaker())
                .isTrue();
        assertThat(MuSigTradeState.TAKER_SIGNED_DEPOSIT_TX.isTakeOfferAnsweredByMaker()).isTrue();
        assertThat(MuSigTradeState.FAILED.isTakeOfferAnsweredByMaker()).isFalse();
        assertThat(MuSigTradeState.FAILED_AT_PEER.isTakeOfferAnsweredByMaker()).isFalse();
    }

    // Every state is classified on purpose: a new constant fails here until it is added where it belongs
    @Test
    void everyStateHasItsExpectedClassification() {
        Set<MuSigTradeState> answered = EnumSet.of(TAKER_CREATED_NONCE_SHARES_AND_PARTIAL_SIGNATURES,
                TAKER_SIGNED_DEPOSIT_TX, TAKER_SIGNED_AND_PUBLISHED_DEPOSIT_TX, TAKER_RECEIVED_ACCOUNT_PAYLOAD,
                DEPOSIT_TX_CONFIRMED, BUYER_INITIATED_PAYMENT, SELLER_RECEIVED_INITIATED_PAYMENT_MESSAGE,
                SELLER_CONFIRMED_PAYMENT_RECEIPT, CUSTOM_PAYOUT_SIGNED, OWN_WARNING_TX_POSTED, PEERS_WARNING_TX_SEEN);
        Set<MuSigTradeState> afterConfirmation = EnumSet.of(DEPOSIT_TX_CONFIRMED, BUYER_INITIATED_PAYMENT,
                SELLER_RECEIVED_INITIATED_PAYMENT_MESSAGE, SELLER_CONFIRMED_PAYMENT_RECEIPT, CUSTOM_PAYOUT_SIGNED,
                OWN_WARNING_TX_POSTED, PEERS_WARNING_TX_SEEN);
        Set<MuSigTradeState> pastCommitPoint = EnumSet.of(MAKER_CREATED_PARTIAL_SIGNATURES_AND_SIGNED_DEPOSIT_TX,
                TAKER_SIGNED_DEPOSIT_TX, TAKER_SIGNED_AND_PUBLISHED_DEPOSIT_TX,
                MAKER_RECEIVED_ACCOUNT_PAYLOAD_AND_DEPOSIT_TX, TAKER_RECEIVED_ACCOUNT_PAYLOAD, DEPOSIT_TX_CONFIRMED,
                BUYER_INITIATED_PAYMENT, SELLER_RECEIVED_INITIATED_PAYMENT_MESSAGE, SELLER_CONFIRMED_PAYMENT_RECEIPT,
                CUSTOM_PAYOUT_SIGNED, OWN_WARNING_TX_POSTED, PEERS_WARNING_TX_SEEN);
        Set<MuSigTradeState> warningStates = EnumSet.of(OWN_WARNING_TX_POSTED, PEERS_WARNING_TX_SEEN);
        // Only the first state of each side lacks the contract signature of the peer
        Set<MuSigTradeState> awaitingPeersContractSignature = EnumSet.of(INIT, TAKER_INITIALIZED_TRADE);
        Set<MuSigTradeState> warningPathClosures = EnumSet.of(OWN_REDIRECT_CLOSED_TRADE, PEERS_REDIRECT_CLOSED_TRADE,
                OWN_CLAIM_CLOSED_TRADE, PEERS_CLAIM_CLOSED_TRADE, PENALTY_CLOSED_TRADE);
        Set<MuSigTradeState> knownStates = EnumSet.of(UNSPECIFIED, INIT, TAKER_INITIALIZED_TRADE,
                MAKER_INITIALIZED_TRADE_AND_CREATED_NONCE_SHARES, BUYER_CLOSED_TRADE, SELLER_CLOSED_TRADE,
                BUYER_FORCE_CLOSED_TRADE, SELLER_FORCE_CLOSED_TRADE, CUSTOM_PAYOUT_CLOSED_TRADE, FAILED,
                FAILED_AT_PEER);
        knownStates.addAll(warningPathClosures);
        knownStates.addAll(answered);
        knownStates.addAll(pastCommitPoint);

        assertThat(EnumSet.allOf(MuSigTradeState.class)).isEqualTo(knownStates);
        for (MuSigTradeState state : MuSigTradeState.values()) {
            assertThat(state.isTakeOfferAnsweredByMaker()).as(state.name()).isEqualTo(answered.contains(state));
            assertThat(state.isAfterDepositConfirmation()).as(state.name())
                    .isEqualTo(afterConfirmation.contains(state));
            assertThat(state.isPastCommitPoint()).as(state.name()).isEqualTo(pastCommitPoint.contains(state));
            assertThat(state.isWarningState()).as(state.name()).isEqualTo(warningStates.contains(state));
            assertThat(state.isWarningPathClosure()).as(state.name()).isEqualTo(warningPathClosures.contains(state));
            assertThat(state.hasPeersContractSignature()).as(state.name())
                    .isEqualTo(!awaitingPeersContractSignature.contains(state));
        }
    }

    // A stored trade names its state, and the state machine, the Warning path and the closure of the daemon order the
    // states by the position of their constants. The pinned list is not derived from the enum, so a rename, a removal or
    // a move of a constant shows here
    @Test
    void theStateNamesKeepTheirPinnedOrder() {
        assertThat(MuSigPersistedForms.currentStateNames())
                .as("The names and the order of MuSigTradeState. %s", MuSigPersistedForms.REGENERATION)
                .containsExactlyElementsOf(MuSigPersistedForms.pinnedStateNames());
    }

    // The Fsm takes a transition only to a higher ordinal, and the Warning path edges and MuSigDaemonClosure filter by
    // it (warning-path.md rule 2). So the order of the constants decides which moves of musigd the trade can follow:
    // ConflictingWarning needs the own Warning state below the peer's, ConflictingCustomPayout the own Warning state
    // below CUSTOM_PAYOUT_CLOSED_TRADE, and a closure must not be below a Warning state. A reorder fails here
    @Test
    void theWarningPathStatesKeepTheirOrder() {
        List<MuSigTradeState> order = List.of(CUSTOM_PAYOUT_SIGNED, OWN_WARNING_TX_POSTED, PEERS_WARNING_TX_SEEN,
                CUSTOM_PAYOUT_CLOSED_TRADE, OWN_REDIRECT_CLOSED_TRADE, PEERS_REDIRECT_CLOSED_TRADE,
                OWN_CLAIM_CLOSED_TRADE, PEERS_CLAIM_CLOSED_TRADE, PENALTY_CLOSED_TRADE, FAILED);
        for (int i = 1; i < order.size(); i++) {
            assertThat(order.get(i - 1).getOrdinal()).as("%s before %s", order.get(i - 1), order.get(i))
                    .isLessThan(order.get(i).getOrdinal());
        }
        // Every other open state past the commit point can move to both Warning states
        for (MuSigTradeState state : MuSigTradeState.nonFinalStates(true)) {
            if (!state.isWarningState()) {
                assertThat(state.getOrdinal()).as(state.name()).isLessThan(OWN_WARNING_TX_POSTED.getOrdinal());
            }
        }
    }
}

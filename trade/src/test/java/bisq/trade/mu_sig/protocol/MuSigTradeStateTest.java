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
                SELLER_CONFIRMED_PAYMENT_RECEIPT, CUSTOM_PAYOUT_SIGNED);
        Set<MuSigTradeState> afterConfirmation = EnumSet.of(DEPOSIT_TX_CONFIRMED, BUYER_INITIATED_PAYMENT,
                SELLER_RECEIVED_INITIATED_PAYMENT_MESSAGE, SELLER_CONFIRMED_PAYMENT_RECEIPT, CUSTOM_PAYOUT_SIGNED);
        Set<MuSigTradeState> pastCommitPoint = EnumSet.of(MAKER_CREATED_PARTIAL_SIGNATURES_AND_SIGNED_DEPOSIT_TX,
                TAKER_SIGNED_DEPOSIT_TX, TAKER_SIGNED_AND_PUBLISHED_DEPOSIT_TX,
                MAKER_RECEIVED_ACCOUNT_PAYLOAD_AND_DEPOSIT_TX, TAKER_RECEIVED_ACCOUNT_PAYLOAD, DEPOSIT_TX_CONFIRMED,
                BUYER_INITIATED_PAYMENT, SELLER_RECEIVED_INITIATED_PAYMENT_MESSAGE, SELLER_CONFIRMED_PAYMENT_RECEIPT,
                CUSTOM_PAYOUT_SIGNED);
        Set<MuSigTradeState> knownStates = EnumSet.of(UNSPECIFIED, INIT, TAKER_INITIALIZED_TRADE,
                MAKER_INITIALIZED_TRADE_AND_CREATED_NONCE_SHARES, BUYER_CLOSED_TRADE, SELLER_CLOSED_TRADE,
                BUYER_FORCE_CLOSED_TRADE, SELLER_FORCE_CLOSED_TRADE, CUSTOM_PAYOUT_CLOSED_TRADE, FAILED,
                FAILED_AT_PEER);
        knownStates.addAll(answered);
        knownStates.addAll(pastCommitPoint);

        assertThat(EnumSet.allOf(MuSigTradeState.class)).isEqualTo(knownStates);
        for (MuSigTradeState state : MuSigTradeState.values()) {
            assertThat(state.isTakeOfferAnsweredByMaker()).as(state.name()).isEqualTo(answered.contains(state));
            assertThat(state.isAfterDepositConfirmation()).as(state.name())
                    .isEqualTo(afterConfirmation.contains(state));
            assertThat(state.isPastCommitPoint()).as(state.name()).isEqualTo(pastCommitPoint.contains(state));
        }
    }
}

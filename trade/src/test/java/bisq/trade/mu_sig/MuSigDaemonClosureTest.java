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
 * FITNESS FOR A PARTICULAR PURPOSE. See the GNU Affero General Public License
 * for more details.
 *
 * You should have received a copy of the GNU Affero General Public License
 * along with Bisq. If not, see <http://www.gnu.org/licenses/>.
 */

package bisq.trade.mu_sig;

import bisq.common.fsm.Event;
import bisq.trade.mu_sig.events.buyer.BuyersCloseTradeTimeoutEvent;
import bisq.trade.mu_sig.events.mediation.CustomPayoutClosedEvent;
import bisq.trade.mu_sig.events.seller.SellersCloseTradeTimeoutEvent;
import bisq.trade.mu_sig.protocol.MuSigTradeState;
import org.junit.jupiter.api.Test;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

class MuSigDaemonClosureTest {
    @Test
    void aTraderWaitingForTheCooperativeCloseFollowsTheForcedClose() {
        assertThat(closure(MuSigTradeState.BUYER_INITIATED_PAYMENT, true, "TradeClosed:Forced"))
                .containsInstanceOf(BuyersCloseTradeTimeoutEvent.class);
        assertThat(closure(MuSigTradeState.SELLER_CONFIRMED_PAYMENT_RECEIPT, false, "TradeClosed:Forced"))
                .containsInstanceOf(SellersCloseTradeTimeoutEvent.class);
    }

    // ADR-0006 D5: the peer finalized the payout, which confirmed
    @Test
    void aSignedCustomPayoutFollowsTheCustomCloseInBothRoles() {
        assertThat(closure(MuSigTradeState.CUSTOM_PAYOUT_SIGNED, true, "TradeClosed:Custom"))
                .containsInstanceOf(CustomPayoutClosedEvent.class);
        assertThat(closure(MuSigTradeState.CUSTOM_PAYOUT_SIGNED, false, "TradeClosed:Custom"))
                .containsInstanceOf(CustomPayoutClosedEvent.class);
    }

    // DR-06: the buyer signed the custom payout after message E, the seller confirmed the receipt and its Swap Tx
    // confirmed. The seller is in SELLER_CONFIRMED_PAYMENT_RECEIPT and follows the forced close as above
    @Test
    void aBuyerWithASignedCustomPayoutFollowsTheSellersSwapTx() {
        assertThat(closure(MuSigTradeState.CUSTOM_PAYOUT_SIGNED, true, "TradeClosed:Forced"))
                .containsInstanceOf(BuyersCloseTradeTimeoutEvent.class);
        assertThat(closure(MuSigTradeState.CUSTOM_PAYOUT_SIGNED, false, "TradeClosed:Forced")).isEmpty();
    }

    @Test
    void noOtherStateOrStatusIsClosed() {
        for (MuSigTradeState state : MuSigTradeState.values()) {
            for (boolean isBuyer : new boolean[]{true, false}) {
                assertThat(closure(state, isBuyer, "CustomPayoutSigned")).as("%s buyer %s", state, isBuyer).isEmpty();
                assertThat(closure(state, isBuyer, "TradeClosed:Cooperative")).as("%s buyer %s", state, isBuyer)
                        .isEmpty();
                boolean waiting = state == MuSigTradeState.CUSTOM_PAYOUT_SIGNED
                        || MuSigDaemonClosure.isWaitingForClosure(state, isBuyer);
                if (!waiting) {
                    assertThat(closure(state, isBuyer, "TradeClosed:Forced")).as("%s buyer %s", state, isBuyer)
                            .isEmpty();
                    assertThat(closure(state, isBuyer, "TradeClosed:Custom")).as("%s buyer %s", state, isBuyer)
                            .isEmpty();
                }
            }
        }
    }

    private static Optional<Event> closure(MuSigTradeState state, boolean isBuyer, String daemonState) {
        return MuSigDaemonClosure.findClosureEvent(state, isBuyer, new MuSigDaemonTradeStatus(
                MuSigDaemonTradeStatus.Status.LIVE, daemonState, Optional.empty(), 1, 0,
                MuSigDaemonTradeStatus.DepositTimeout.NONE, 0));
    }
}

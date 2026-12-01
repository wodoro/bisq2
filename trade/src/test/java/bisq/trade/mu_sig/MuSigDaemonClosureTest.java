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
import bisq.trade.mu_sig.events.warning_path.MuSigWarningPathEvent;
import bisq.trade.mu_sig.protocol.MuSigPersistedForms;
import bisq.trade.mu_sig.protocol.MuSigTradeState;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeSet;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

class MuSigDaemonClosureTest {
    private static final List<String> OPEN_STATES_PAST_THE_COMMIT_POINT = List.of(
            "MAKER_CREATED_PARTIAL_SIGNATURES_AND_SIGNED_DEPOSIT_TX",
            "TAKER_SIGNED_DEPOSIT_TX",
            "TAKER_SIGNED_AND_PUBLISHED_DEPOSIT_TX",
            "MAKER_RECEIVED_ACCOUNT_PAYLOAD_AND_DEPOSIT_TX",
            "TAKER_RECEIVED_ACCOUNT_PAYLOAD",
            "DEPOSIT_TX_CONFIRMED",
            "BUYER_INITIATED_PAYMENT",
            "SELLER_RECEIVED_INITIATED_PAYMENT_MESSAGE",
            "SELLER_CONFIRMED_PAYMENT_RECEIPT",
            "CUSTOM_PAYOUT_SIGNED",
            "OWN_WARNING_TX_POSTED",
            "PEERS_WARNING_TX_SEEN");

    @Test
    void aTraderWaitingForTheCooperativeCloseFollowsTheForcedClose() {
        assertThat(closure(MuSigTradeState.BUYER_INITIATED_PAYMENT, true, "TradeClosed:Forced"))
                .containsInstanceOf(BuyersCloseTradeTimeoutEvent.class);
        assertThat(closure(MuSigTradeState.SELLER_CONFIRMED_PAYMENT_RECEIPT, false, "TradeClosed:Forced"))
                .containsInstanceOf(SellersCloseTradeTimeoutEvent.class);
    }

    // bisq-musig ADR-0006 D5: the peer finalized the payout, which confirmed
    @Test
    void aSignedCustomPayoutFollowsTheCustomCloseInBothRoles() {
        assertThat(closure(MuSigTradeState.CUSTOM_PAYOUT_SIGNED, true, "TradeClosed:Custom"))
                .containsInstanceOf(CustomPayoutClosedEvent.class);
        assertThat(closure(MuSigTradeState.CUSTOM_PAYOUT_SIGNED, false, "TradeClosed:Custom"))
                .containsInstanceOf(CustomPayoutClosedEvent.class);
    }

    // The buyer signed the custom payout after message E, the seller confirmed the receipt and its Swap Tx
    // confirmed. The seller is in SELLER_CONFIRMED_PAYMENT_RECEIPT and follows the forced close as above
    @Test
    void aBuyerWithASignedCustomPayoutFollowsTheSellersSwapTx() {
        assertThat(closure(MuSigTradeState.CUSTOM_PAYOUT_SIGNED, true, "TradeClosed:Forced"))
                .containsInstanceOf(BuyersCloseTradeTimeoutEvent.class);
        assertThat(closure(MuSigTradeState.CUSTOM_PAYOUT_SIGNED, false, "TradeClosed:Forced")).isEmpty();
    }

    // warning-path.md: the daemon's names are of the buyer and the seller, the trade's are relative to the trader
    @Test
    void theWarningPathMapsToTheStatesRelativeToTheTrader() {
        Map<String, MuSigTradeState> buyer = Map.of(
                "BuyersWarning", MuSigTradeState.OWN_WARNING_TX_POSTED,
                "SellersWarning", MuSigTradeState.PEERS_WARNING_TX_SEEN,
                "TradeClosed:BuyersRedirect", MuSigTradeState.OWN_REDIRECT_CLOSED_TRADE,
                "TradeClosed:SellersRedirect", MuSigTradeState.PEERS_REDIRECT_CLOSED_TRADE,
                "TradeClosed:BuyersClaim", MuSigTradeState.OWN_CLAIM_CLOSED_TRADE,
                "TradeClosed:SellersClaim", MuSigTradeState.PEERS_CLAIM_CLOSED_TRADE,
                "TradeClosed:Penalty", MuSigTradeState.PENALTY_CLOSED_TRADE);
        Map<String, MuSigTradeState> seller = Map.of(
                "SellersWarning", MuSigTradeState.OWN_WARNING_TX_POSTED,
                "BuyersWarning", MuSigTradeState.PEERS_WARNING_TX_SEEN,
                "TradeClosed:SellersRedirect", MuSigTradeState.OWN_REDIRECT_CLOSED_TRADE,
                "TradeClosed:BuyersRedirect", MuSigTradeState.PEERS_REDIRECT_CLOSED_TRADE,
                "TradeClosed:SellersClaim", MuSigTradeState.OWN_CLAIM_CLOSED_TRADE,
                "TradeClosed:BuyersClaim", MuSigTradeState.PEERS_CLAIM_CLOSED_TRADE,
                "TradeClosed:Penalty", MuSigTradeState.PENALTY_CLOSED_TRADE);
        assertThat(buyer.keySet()).isEqualTo(MuSigDaemonTradeStatus.WARNING_PATH_STATES);
        assertThat(seller.keySet()).isEqualTo(MuSigDaemonTradeStatus.WARNING_PATH_STATES);
        buyer.forEach((daemonState, state) -> assertThat(
                MuSigDaemonClosure.findWarningPathState(true, status(daemonState))).as(daemonState).contains(state));
        seller.forEach((daemonState, state) -> assertThat(
                MuSigDaemonClosure.findWarningPathState(false, status(daemonState))).as(daemonState).contains(state));
        for (String daemonState : new String[]{"Deposit", "BuyerReadyToRelease", "TradeClosed:Forced",
                "TradeClosed:Custom", "TradeClosed:Cooperative", "CustomPayoutSigned"}) {
            assertThat(MuSigDaemonClosure.findWarningPathState(true, status(daemonState))).as(daemonState).isEmpty();
        }
    }

    // Every open state past the commit point follows the Warning path to every higher state, also one it learns late
    @Test
    void everyOpenStatePastTheCommitPointFollowsTheWarningPathUpwards() {
        for (MuSigTradeState state : MuSigTradeState.values()) {
            for (boolean isBuyer : new boolean[]{true, false}) {
                for (String daemonState : MuSigDaemonTradeStatus.WARNING_PATH_STATES) {
                    MuSigTradeState target = MuSigDaemonClosure.findWarningPathState(isBuyer, status(daemonState))
                            .orElseThrow();
                    boolean follows = state.isPastCommitPoint() && !state.isFinalState()
                            && target.getOrdinal() > state.getOrdinal();
                    Optional<Event> event = closure(state, isBuyer, daemonState);
                    if (follows) {
                        assertThat(event).as("%s buyer %s %s", state, isBuyer, daemonState)
                                .containsInstanceOf(MuSigWarningPathEvent.class);
                        assertThat(((MuSigWarningPathEvent) event.get()).getTargetState()).isEqualTo(target);
                    } else {
                        assertThat(event).as("%s buyer %s %s", state, isBuyer, daemonState).isEmpty();
                    }
                }
            }
        }
    }

    // The cases come from the names and not from the flags of the states, so that a state which loses a flag keeps its
    // cases
    static Stream<Arguments> openStatesPastTheCommitPointAndWarningPathStates() {
        List<Arguments> arguments = new ArrayList<>();
        for (String state : OPEN_STATES_PAST_THE_COMMIT_POINT) {
            for (boolean isBuyer : new boolean[]{true, false}) {
                for (String daemonState : new TreeSet<>(MuSigDaemonTradeStatus.WARNING_PATH_STATES)) {
                    arguments.add(Arguments.of(state, isBuyer, daemonState));
                }
            }
        }
        return arguments.stream();
    }

    @Test
    void theOpenStatesPastTheCommitPointAreTheNamedOnesAndEachHasItsCases() {
        assertThat(MuSigPersistedForms.pinnedStateNames().stream().map(MuSigTradeState::valueOf)
                .filter(state -> state.isPastCommitPoint() && !state.isFinalState())
                .map(Enum::name))
                .containsExactlyElementsOf(OPEN_STATES_PAST_THE_COMMIT_POINT);
        // 12 states, the buyer and the seller, 7 Warning path states of the daemon
        assertThat(openStatesPastTheCommitPointAndWarningPathStates()).hasSize(168);
    }

    // The closure moves a trade only up in the order of the states, which it takes from the ordinals. The expected
    // result comes from the pinned order instead, so that a move of a constant shows here
    @ParameterizedTest(name = "{0} buyer {1} {2}")
    @MethodSource("openStatesPastTheCommitPointAndWarningPathStates")
    void theClosureFollowsAWarningPathStateOnlyUpwardsInThePinnedOrder(String state,
                                                                      boolean isBuyer,
                                                                      String daemonState) {
        List<String> pinnedOrder = MuSigPersistedForms.pinnedStateNames();
        MuSigTradeState target = MuSigDaemonClosure.findWarningPathState(isBuyer, status(daemonState)).orElseThrow();
        boolean upwards = pinnedOrder.indexOf(target.name()) > pinnedOrder.indexOf(state);

        assertThat(closure(MuSigTradeState.valueOf(state), isBuyer, daemonState).isPresent())
                .as("Whether %s follows %s to %s. %s", state, daemonState, target, MuSigPersistedForms.REGENERATION)
                .isEqualTo(upwards);
    }

    // ConflictingCustomPayout (ADR-0004 D6): the signed custom payout confirmed instead of the own Warning Tx
    @Test
    void theOwnWarningStateFollowsTheCustomClose() {
        for (boolean isBuyer : new boolean[]{true, false}) {
            assertThat(closure(MuSigTradeState.OWN_WARNING_TX_POSTED, isBuyer, "TradeClosed:Custom"))
                    .containsInstanceOf(CustomPayoutClosedEvent.class);
            assertThat(closure(MuSigTradeState.PEERS_WARNING_TX_SEEN, isBuyer, "TradeClosed:Custom")).isEmpty();
            assertThat(closure(MuSigTradeState.OWN_WARNING_TX_POSTED, isBuyer, "TradeClosed:Forced")).isEmpty();
        }
    }

    @Test
    void theFollowingTradeIsInTheTargetStateOrHasTheChangedClosure() {
        MuSigDaemonTradeStatus redirect = status("TradeClosed:SellersRedirect");
        assertThat(MuSigDaemonClosure.isFollowing(MuSigTradeState.PEERS_REDIRECT_CLOSED_TRADE, Optional.empty(), true,
                redirect)).isTrue();
        assertThat(MuSigDaemonClosure.isFollowing(MuSigTradeState.BUYER_CLOSED_TRADE,
                Optional.of(MuSigTradeState.PEERS_REDIRECT_CLOSED_TRADE), true, redirect)).isTrue();
        assertThat(MuSigDaemonClosure.isFollowing(MuSigTradeState.BUYER_INITIATED_PAYMENT, Optional.empty(), true,
                redirect)).isFalse();
        assertThat(MuSigDaemonClosure.isFollowing(MuSigTradeState.PEERS_REDIRECT_CLOSED_TRADE, Optional.empty(), false,
                redirect)).isFalse();
        assertThat(MuSigDaemonClosure.isFollowing(MuSigTradeState.BUYER_CLOSED_TRADE, Optional.empty(), true,
                status("TradeClosed:Forced"))).isFalse();
    }

    // ADR-0004 D6: a later closure of the Warning path replaces the cooperative, forced or custom closure
    @Test
    void onlyACooperativeForcedOrCustomClosureChangesAndOnlyToTheWarningPath() {
        for (MuSigTradeState state : MuSigTradeState.values()) {
            boolean changeable = state == MuSigTradeState.BUYER_CLOSED_TRADE
                    || state == MuSigTradeState.SELLER_CLOSED_TRADE
                    || state == MuSigTradeState.BUYER_FORCE_CLOSED_TRADE
                    || state == MuSigTradeState.SELLER_FORCE_CLOSED_TRADE
                    || state == MuSigTradeState.CUSTOM_PAYOUT_CLOSED_TRADE;
            assertThat(MuSigDaemonClosure.mayChangeClosure(state)).as(state.name()).isEqualTo(changeable);
            for (String daemonState : MuSigDaemonTradeStatus.WARNING_PATH_STATES) {
                Optional<MuSigTradeState> changed = MuSigDaemonClosure.findChangedClosure(state, false,
                        status(daemonState));
                boolean closure = !daemonState.endsWith("Warning");
                assertThat(changed.isPresent()).as("%s %s", state, daemonState).isEqualTo(changeable && closure);
            }
            assertThat(MuSigDaemonClosure.findChangedClosure(state, true, status("TradeClosed:Forced"))).isEmpty();
        }
        assertThat(MuSigDaemonClosure.findChangedClosure(MuSigTradeState.SELLER_CLOSED_TRADE, false,
                status("TradeClosed:SellersRedirect"))).contains(MuSigTradeState.OWN_REDIRECT_CLOSED_TRADE);
    }

    @Test
    void noOtherStateOrStatusIsClosed() {
        for (MuSigTradeState state : MuSigTradeState.values()) {
            for (boolean isBuyer : new boolean[]{true, false}) {
                assertThat(closure(state, isBuyer, "CustomPayoutSigned")).as("%s buyer %s", state, isBuyer).isEmpty();
                assertThat(closure(state, isBuyer, "TradeClosed:Cooperative")).as("%s buyer %s", state, isBuyer)
                        .isEmpty();
                boolean waiting = state == MuSigTradeState.CUSTOM_PAYOUT_SIGNED
                        || state == MuSigTradeState.OWN_WARNING_TX_POSTED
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
        return MuSigDaemonClosure.findClosureEvent(state, isBuyer, status(daemonState));
    }

    private static MuSigDaemonTradeStatus status(String daemonState) {
        return new MuSigDaemonTradeStatus(MuSigDaemonTradeStatus.Status.LIVE, daemonState, Optional.empty(), 1, 0,
                MuSigDaemonTradeStatus.DepositTimeout.NONE, 0);
    }
}

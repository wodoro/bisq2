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

import bisq.common.fsm.Event;
import bisq.common.fsm.FsmErrorEvent;
import bisq.common.fsm.State;
import bisq.common.fsm.Transition;
import bisq.trade.mu_sig.events.MuSigPeerErrorReportAfterMarkerEvent;
import bisq.trade.mu_sig.events.blockchain.DepositTxConfirmedEvent;
import bisq.trade.mu_sig.events.buyer.BuyersCloseTradeTimeoutEvent;
import bisq.trade.mu_sig.events.buyer.PaymentInitiatedEvent;
import bisq.trade.mu_sig.events.mediation.CustomPayoutClosedEvent;
import bisq.trade.mu_sig.events.mediation.CustomPayoutFinalizationEvent;
import bisq.trade.mu_sig.events.mediation.MediationResultAcceptedEvent;
import bisq.trade.mu_sig.events.mediation.MediationResultRejectedEvent;
import bisq.trade.mu_sig.events.seller.PaymentReceiptConfirmedEvent;
import bisq.trade.mu_sig.events.seller.SellersCloseTradeTimeoutEvent;
import bisq.trade.mu_sig.events.taker.MuSigTakeOfferEvent;
import bisq.trade.mu_sig.events.taker.PublishDepositTxEvent;
import bisq.trade.mu_sig.events.warning_path.OwnClaimClosedEvent;
import bisq.trade.mu_sig.events.warning_path.OwnRedirectClosedEvent;
import bisq.trade.mu_sig.events.warning_path.OwnWarningTxPostedEvent;
import bisq.trade.mu_sig.events.warning_path.PeersClaimClosedEvent;
import bisq.trade.mu_sig.events.warning_path.PeersRedirectClosedEvent;
import bisq.trade.mu_sig.events.warning_path.PeersWarningTxSeenEvent;
import bisq.trade.mu_sig.events.warning_path.PenaltyClosedEvent;
import bisq.trade.mu_sig.events.warning_path.PublishOwnWarningTxEvent;
import bisq.trade.mu_sig.protocol.MuSigProtocol;
import bisq.trade.mu_sig.protocol.MuSigSellerAsTakerProtocol;
import bisq.trade.mu_sig.protocol.MuSigTradeState;
import bisq.trade.protocol.TradeProtocolTables;
import bisq.trade.protocol.messages.TradeMessage;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

import static java.util.Map.entry;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * The event queue stores only trade messages, so a restart loses each local event which waits in it: one which waits
 * for a state with its transition, or one which a failed step kept for its retry (queued-trade-messages.md, "Local
 * events"; record BT-12). The node does not store them, as a stored click or timer would run later against a trade
 * which moved on. Instead each local event type of the four MuSig protocols needs a way back after a restart. The types
 * are read from the transition tables, so a new local event fails this test until it is classified here. The code and
 * test of each way are checked by name, as line numbers move. This check keeps the pointers valid: it fails when a
 * named method is renamed or removed, not when the named test stops showing the way back. The rows without a test
 * ({@link Way#untested}) are ways which no test shows yet. An UNRECOVERED row would be a reported defect, not a way.
 */
class MuSigLocalEventRecoveryTest {
    enum Recovery {
        // A user action: its state and its data stay, so the UI offers it again (step-failures.md, "A user event that
        // failed is not stored")
        USER_GUARDED,
        // continueTrade or the resume derives it again from the stored trade, the daemon's trade status or the chain
        // status stream
        DAEMON_REDERIVED,
        // The trade service arms the timer again for a stored trade
        TIMER_RESTORED,
        // A transition from every state in which it arises, and a handler without a daemon call, so it does not wait
        // where it arises
        ARISES_WITH_TRANSITION,
        // No way back after a restart: a defect, reported in the specification
        UNRECOVERED
    }

    /**
     * @param code the method which fires the event again, or for USER_GUARDED the action which the UI offers
     * @param test the test class and method which shows the way back; empty when no test covers it
     */
    record Way(Recovery recovery, Class<?> codeClass, String code, Optional<String> test) {
        static Way of(Recovery recovery, Class<?> codeClass, String code, String test) {
            return new Way(recovery, codeClass, code, Optional.of(test));
        }

        static Way untested(Recovery recovery, Class<?> codeClass, String code) {
            return new Way(recovery, codeClass, code, Optional.empty());
        }
    }

    private static final String TESTS = "bisq.trade.mu_sig.";

    static final Map<Class<? extends Event>, Way> INVENTORY = Map.ofEntries(
            entry(PaymentInitiatedEvent.class, Way.untested(Recovery.USER_GUARDED,
                    MuSigTradeService.class, "paymentInitiated")),
            entry(PaymentReceiptConfirmedEvent.class, Way.untested(Recovery.USER_GUARDED,
                    MuSigTradeService.class, "paymentReceiptConfirmed")),
            // A signature which the daemon made and the trade did not store is replayed without the user
            entry(MediationResultAcceptedEvent.class, Way.of(Recovery.USER_GUARDED,
                    MuSigTradeService.class, "acceptMediationResult",
                    "protocol.MuSigProtocolTest#givenDaemonSignatureWhichTheTradeDidNotStore_"
                            + "whenTheTradeContinues_thenTheStepReplaysIt")),
            entry(MediationResultRejectedEvent.class, Way.of(Recovery.USER_GUARDED,
                    MuSigTradeService.class, "rejectMediationResult",
                    "MuSigTradeServiceTest#aRejectionEndsAKeptAcceptance")),
            // In OWN_WARNING_TX_POSTED each resume submits the decided Warning Tx again (resubmitOwnWarningTx)
            entry(PublishOwnWarningTxEvent.class, Way.of(Recovery.USER_GUARDED,
                    MuSigTradeService.class, "publishOwnWarningTx",
                    "events.warning_path.PublishOwnWarningTxStepTest#"
                            + "aResumedTradeInTheOwnWarningStateSubmitsItsWarningTxAgain")),
            entry(PublishDepositTxEvent.class, Way.of(Recovery.DAEMON_REDERIVED,
                    MuSigProtocol.class, "fireAutomaticStep",
                    "protocol.MuSigProtocolTest#givenRestoredSignedTakerTrade_whenTheTradeContinues_thenItPublishes")),
            entry(CustomPayoutFinalizationEvent.class, Way.of(Recovery.DAEMON_REDERIVED,
                    MuSigProtocol.class, "fireAutomaticStep",
                    "protocol.MuSigProtocolTest#"
                            + "givenBothPsbtsOfTheSameTx_whenTradingIsRestricted_thenTheFinalizationWaits")),
            // The resume opens the chain status stream of each committed trade (deposit-confirmation.md rule 4)
            entry(DepositTxConfirmedEvent.class, Way.of(Recovery.DAEMON_REDERIVED,
                    MuSigTradeService.class, "onDepositTxStatus",
                    "MuSigTradeServiceTest#aRestoredTradeWithTheMarkerWatchesTheChain")),
            // The resume follows a closure which the daemon reached meanwhile (step-failures.md rule 13)
            entry(CustomPayoutClosedEvent.class, Way.of(Recovery.DAEMON_REDERIVED,
                    MuSigDaemonClosure.class, "findClosureEvent",
                    "MuSigDaemonClosureTest#aSignedCustomPayoutFollowsTheCustomCloseInBothRoles")),
            // The Warning path events, from the daemon's trade status at the resume and in its snapshots
            entry(OwnWarningTxPostedEvent.class, followsTheDaemonsWarningPath()),
            entry(PeersWarningTxSeenEvent.class, followsTheDaemonsWarningPath()),
            entry(OwnRedirectClosedEvent.class, followsTheDaemonsWarningPath()),
            entry(PeersRedirectClosedEvent.class, followsTheDaemonsWarningPath()),
            entry(OwnClaimClosedEvent.class, followsTheDaemonsWarningPath()),
            entry(PeersClaimClosedEvent.class, followsTheDaemonsWarningPath()),
            entry(PenaltyClosedEvent.class, followsTheDaemonsWarningPath()),
            entry(BuyersCloseTradeTimeoutEvent.class, Way.of(Recovery.TIMER_RESTORED,
                    MuSigTradeService.class, "armCloseTradeTimeoutOfStoredTrade",
                    "MuSigTradeServiceTest#storedTradeGetsItsCloseTimeoutAgainUntilItIsRemoved")),
            entry(SellersCloseTradeTimeoutEvent.class, Way.of(Recovery.TIMER_RESTORED,
                    MuSigTradeService.class, "armCloseTradeTimeoutOfStoredTrade",
                    "MuSigTradeServiceTest#storedTradeGetsItsCloseTimeoutAgainUntilItIsRemoved")),
            // A failed error event fails the trade (Fsm.handle), so it is never kept
            entry(FsmErrorEvent.class, Way.of(Recovery.ARISES_WITH_TRANSITION,
                    MuSigSellerAsTakerProtocol.class, "configErrorHandling",
                    "MuSigLocalEventRecoveryTest#typesWhichAriseWithATransitionHaveOneFromEachStateInWhichTheyArise")),
            // Built at handle time from the peer's MuSigReportErrorMessage, which the queue stores, for a trade with
            // the marker; the marker exists only before the commit point (MuSigTrade.getCommitPosition)
            entry(MuSigPeerErrorReportAfterMarkerEvent.class, Way.of(Recovery.ARISES_WITH_TRANSITION,
                    MuSigProtocol.class, "toEventOfCommitPosition",
                    "MuSigLocalEventRecoveryTest#typesWhichAriseWithATransitionHaveOneFromEachStateInWhichTheyArise")),
            // The restored taker trade stays in INIT with the problem of its kept take offer step, from which
            // continueTrade fires the step again (BT-62)
            entry(MuSigTakeOfferEvent.class, Way.of(Recovery.DAEMON_REDERIVED,
                    MuSigProtocol.class, "fireAutomaticStep",
                    "protocol.MuSigFeeRateAgreementPathTest#"
                            + "aKeptTakeWhichARestartLostRunsAgainWhenTheTradeContinues")));

    private static Way followsTheDaemonsWarningPath() {
        return Way.of(Recovery.DAEMON_REDERIVED, MuSigDaemonClosure.class, "findClosureEvent",
                "MuSigDaemonClosureTest#everyOpenStatePastTheCommitPointFollowsTheWarningPathUpwards");
    }

    @Test
    void eachLocalEventTypeOfTheMuSigProtocolsHasAWayBackAfterARestart() {
        Set<Class<? extends Event>> localEventTypes = TradeProtocolTables.muSig().stream()
                .flatMap(table -> table.transitions().stream())
                .map(Transition::getEventClass)
                .filter(type -> !TradeMessage.class.isAssignableFrom(type))
                .collect(Collectors.toSet());

        assertThat(localEventTypes).isNotEmpty();
        assertThat(INVENTORY.keySet()).containsExactlyInAnyOrderElementsOf(localEventTypes);
    }

    @Test
    void theCodeAndTheTestOfEachWayExist() throws ClassNotFoundException {
        for (Map.Entry<Class<? extends Event>, Way> entry : INVENTORY.entrySet()) {
            Way way = entry.getValue();
            String type = entry.getKey().getSimpleName();
            assertThat(hasMethod(way.codeClass(), way.code())).as(type + " code " + way.code()).isTrue();
            if (way.test().isPresent()) {
                String[] test = way.test().get().split("#");
                assertThat(hasMethod(Class.forName(TESTS + test[0]), test[1])).as(type + " test " + test[1]).isTrue();
            }
        }
    }

    // A new type classified as UNRECOVERED is a defect which the specification has to report, so it shows up here
    @Test
    void noLocalEventTypeIsLeftWithoutAWayBack() {
        Set<Class<? extends Event>> unrecovered = INVENTORY.entrySet().stream()
                .filter(entry -> entry.getValue().recovery() == Recovery.UNRECOVERED)
                .map(Map.Entry::getKey)
                .collect(Collectors.toSet());

        assertThat(unrecovered).isEmpty();
    }

    @Test
    void typesWhichAriseWithATransitionHaveOneFromEachStateInWhichTheyArise() {
        List<MuSigTradeState> openStates = Arrays.stream(MuSigTradeState.values())
                .filter(state -> !state.isFinalState())
                .toList();
        List<MuSigTradeState> statesWithTheMarker = openStates.stream()
                .filter(state -> !state.isPastCommitPoint())
                .toList();
        for (TradeProtocolTables.Table table : TradeProtocolTables.muSig()) {
            for (State state : openStates) {
                assertThat(table.hasTransitionFrom(state, FsmErrorEvent.class)).as(table.name() + " " + state).isTrue();
            }
            for (State state : statesWithTheMarker) {
                assertThat(table.hasTransitionFrom(state, MuSigPeerErrorReportAfterMarkerEvent.class))
                        .as(table.name() + " " + state)
                        .isTrue();
            }
        }
    }

    private static boolean hasMethod(Class<?> type, String name) {
        for (Class<?> current = type; current != null; current = current.getSuperclass()) {
            if (Arrays.stream(current.getDeclaredMethods()).map(Method::getName).anyMatch(name::equals)) {
                return true;
            }
        }
        return false;
    }
}

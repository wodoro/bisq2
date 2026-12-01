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

import bisq.common.fsm.Event;
import bisq.common.fsm.Transition;
import bisq.common.mu_sig.MusigdOutcome;
import bisq.common.mu_sig.MusigdReason;
import bisq.musigd.protobuf.Outcome;
import bisq.musigd.protobuf.Reason;
import bisq.trade.mu_sig.MuSigCustomPayoutEligibility;
import bisq.trade.mu_sig.MuSigDaemonProblem;
import bisq.trade.mu_sig.MuSigStepDecision;
import bisq.trade.mu_sig.MuSigTrade;
import bisq.trade.mu_sig.MusigdTestFailures;
import bisq.trade.mu_sig.events.buyer.PaymentInitiatedEvent;
import bisq.trade.mu_sig.events.mediation.MediationResultAcceptedEvent;
import bisq.trade.mu_sig.events.mediation.MediationResultRejectedEvent;
import bisq.trade.mu_sig.protocol.MuSigSettlementDriver.LocalStep;
import bisq.trade.mu_sig.protocol.MuSigSettlementDriver.Observation;
import bisq.trade.mu_sig.protocol.MuSigSettlementDriver.PeerMessage;
import bisq.trade.mu_sig.protocol.MuSigSettlementDriver.Role;
import bisq.trade.mu_sig.protocol.MuSigSettlementDriver.Run;
import bisq.trade.protocol.TradeProtocolTables;
import bisq.trade.protocol.messages.TradeMessage;
import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import io.grpc.Status;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.slf4j.LoggerFactory;

import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static bisq.trade.TestLogs.loggedEvents;
import static bisq.trade.mu_sig.protocol.MuSigTradeState.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

/**
 * Each row of SCENARIOS is a peer message of the settlement which changes the state: the role, the message, a state one
 * step too early, the local step which leads to the state of its transition, and the state it reaches. ORDERINGS lists a
 * mediation acceptance against the normal close, as a sequence of steps and the path which must win. The driver runs
 * them on the current line; the tables decide which messages need a row, and EXCLUDED says why the others have none.
 */
class MuSigSettlementCharacterizationTest {
    record Scenario(Role role,
                    PeerMessage message,
                    MuSigTradeState earlyState,
                    LocalStep advance,
                    MuSigTradeState eligibleState,
                    MuSigTradeState reachedState) {
        @Override
        public String toString() {
            return role + " " + message + " from " + eligibleState.name();
        }
    }

    private static final List<Scenario> SCENARIOS = List.of(
            new Scenario(Role.SELLER_AS_MAKER, PeerMessage.E, MAKER_RECEIVED_ACCOUNT_PAYLOAD_AND_DEPOSIT_TX,
                    LocalStep.DEPOSIT_TX_CONFIRMED, DEPOSIT_TX_CONFIRMED, SELLER_RECEIVED_INITIATED_PAYMENT_MESSAGE),
            new Scenario(Role.SELLER_AS_TAKER, PeerMessage.E, TAKER_RECEIVED_ACCOUNT_PAYLOAD,
                    LocalStep.DEPOSIT_TX_CONFIRMED, DEPOSIT_TX_CONFIRMED, SELLER_RECEIVED_INITIATED_PAYMENT_MESSAGE),
            new Scenario(Role.BUYER_AS_MAKER, PeerMessage.F, DEPOSIT_TX_CONFIRMED,
                    LocalStep.PAYMENT_INITIATED, BUYER_INITIATED_PAYMENT, BUYER_CLOSED_TRADE),
            new Scenario(Role.BUYER_AS_TAKER, PeerMessage.F, DEPOSIT_TX_CONFIRMED,
                    LocalStep.PAYMENT_INITIATED, BUYER_INITIATED_PAYMENT, BUYER_CLOSED_TRADE),
            new Scenario(Role.SELLER_AS_MAKER, PeerMessage.G, SELLER_RECEIVED_INITIATED_PAYMENT_MESSAGE,
                    LocalStep.PAYMENT_RECEIPT_CONFIRMED, SELLER_CONFIRMED_PAYMENT_RECEIPT, SELLER_CLOSED_TRADE),
            new Scenario(Role.SELLER_AS_TAKER, PeerMessage.G, SELLER_RECEIVED_INITIATED_PAYMENT_MESSAGE,
                    LocalStep.PAYMENT_RECEIPT_CONFIRMED, SELLER_CONFIRMED_PAYMENT_RECEIPT, SELLER_CLOSED_TRADE));

    // The peer messages of the tables without a scenario, by simple name, with the reason
    private static final Map<String, String> EXCLUDED = Map.of(
            "SetupTradeMessage_A", "setup before the commit point (MuSigMakerSetupPathTest, MuSigProtocolTest)",
            "SetupTradeMessage_B", "setup before the commit point (MuSigProtocolTest)",
            "SetupTradeMessage_C", "setup before the commit point (MuSigMakerSetupPathTest)",
            "SetupTradeMessage_D", "setup before the commit point (MuSigProtocolTest)",
            "SendAccountPayloadAndDepositTxMessage", "setup of the deposit (MuSigAccountPayloadExchangeTest)",
            "SendAccountPayloadMessage", "account data exchange (MuSigAccountPayloadExchangeTest)",
            "MuSigReportErrorMessage", "error report of the peer (MuSigProtocolTest, MuSigPersistedCompatibilityTest)",
            "MuSigCustomPayoutPsbtMessage", "internal transitions only (MuSigQueuedEventBoundTest, MuSigProtocolTest)",
            "MuSigMediationResultRejectionMessage", "internal transitions only (MuSigQueuedEventBoundTest)");

    // queuedAfter: the losing step which waits in the queue until the close clears it
    record Ordering(Role role, MuSigTradeState start, List<LocalStepOrMessage> steps, MuSigTradeState reachedState,
                    String winningDaemonCall, String losingDaemonCall, int queuedAfter) {
        @Override
        public String toString() {
            return role + " " + steps;
        }
    }

    // A local step or the peer message of the settlement, as an ordering mixes them
    sealed interface LocalStepOrMessage {
        static LocalStepOrMessage step(LocalStep step) {
            return new Local(step);
        }

        static LocalStepOrMessage message(PeerMessage message) {
            return new Peer(message);
        }
    }

    record Local(LocalStep step) implements LocalStepOrMessage {
        @Override
        public String toString() {
            return step.name();
        }
    }

    record Peer(PeerMessage message) implements LocalStepOrMessage {
        @Override
        public String toString() {
            return message.name();
        }
    }

    // The taker variants; MuSigProtocolTest covers the makers
    private static final List<Ordering> ORDERINGS = List.of(
            new Ordering(Role.BUYER_AS_TAKER, BUYER_INITIATED_PAYMENT,
                    List.of(LocalStepOrMessage.step(LocalStep.MEDIATION_RESULT_ACCEPTED),
                            LocalStepOrMessage.message(PeerMessage.F)),
                    CUSTOM_PAYOUT_SIGNED, "signCustomPayoutTx", "closeTrade", 0),
            new Ordering(Role.BUYER_AS_TAKER, BUYER_INITIATED_PAYMENT,
                    List.of(LocalStepOrMessage.message(PeerMessage.F),
                            LocalStepOrMessage.step(LocalStep.MEDIATION_RESULT_ACCEPTED)),
                    BUYER_CLOSED_TRADE, "closeTrade", "signCustomPayoutTx", 0),
            new Ordering(Role.SELLER_AS_TAKER, SELLER_RECEIVED_INITIATED_PAYMENT_MESSAGE,
                    List.of(LocalStepOrMessage.step(LocalStep.MEDIATION_RESULT_ACCEPTED),
                            LocalStepOrMessage.step(LocalStep.PAYMENT_RECEIPT_CONFIRMED)),
                    CUSTOM_PAYOUT_SIGNED, "signCustomPayoutTx", "signSwapTx", 0),
            new Ordering(Role.SELLER_AS_TAKER, SELLER_RECEIVED_INITIATED_PAYMENT_MESSAGE,
                    List.of(LocalStepOrMessage.step(LocalStep.PAYMENT_RECEIPT_CONFIRMED),
                            LocalStepOrMessage.step(LocalStep.MEDIATION_RESULT_ACCEPTED)),
                    // The acceptance has no transition after the receipt (bisq-musig ADR-0006 D7) and waits until the
                    // close
                    SELLER_CONFIRMED_PAYMENT_RECEIPT, "signSwapTx", "signCustomPayoutTx", 1));

    // The record of a kept acceptance of the mediation result whose signature musigd may have made
    private static final MuSigDaemonProblem ACCEPTANCE_IN_DOUBT = new MuSigDaemonProblem(
            MediationResultAcceptedEvent.class.getSimpleName(), MusigdReason.STORE_FAILURE, MusigdOutcome.MAYBE_APPLIED,
            MuSigStepDecision.RECONCILE, 1, 1_000, 1_000, Optional.empty());

    static Stream<Scenario> scenarios() {
        return SCENARIOS.stream();
    }

    static Stream<Ordering> orderings() {
        return ORDERINGS.stream();
    }

    // A settlement message which a later protocol adds to a table needs a scenario or a reason
    @Test
    void theScenariosCoverEveryPeerMessageOfTheTablesWhichChangesTheStateAfterTheConfirmation() {
        Set<String> allTypes = new TreeSet<>();
        Set<String> settlement = new TreeSet<>();
        for (TradeProtocolTables.Table table : TradeProtocolTables.muSig()) {
            for (Transition transition : table.transitions()) {
                if (!TradeMessage.class.isAssignableFrom(transition.getEventClass())) {
                    continue;
                }
                String name = transition.getEventClass().getSimpleName();
                allTypes.add(name);
                boolean changesStateAfterConfirmation = !transition.isInternal()
                        && table.sourcesOf(transition).stream()
                        .anyMatch(source -> source instanceof MuSigTradeState state
                                && state.isAfterDepositConfirmation());
                if (changesStateAfterConfirmation) {
                    settlement.add(name);
                }
            }
        }
        Set<String> covered = SCENARIOS.stream()
                .map(scenario -> scenario.message().type.getSimpleName())
                .collect(Collectors.toCollection(TreeSet::new));

        assertThat(covered).isEqualTo(settlement);
        assertThat(settlement).doesNotContainAnyElementsOf(EXCLUDED.keySet());
        Set<String> rest = new TreeSet<>(allTypes);
        rest.removeAll(settlement);
        assertThat(rest).isEqualTo(new TreeSet<>(EXCLUDED.keySet()));
    }

    // Each scenario must hold in the tables: no transition one state too early, one in the state of the transition
    @ParameterizedTest(name = "{0}")
    @MethodSource("scenarios")
    void theScenarioMatchesTheTableOfItsRole(Scenario scenario) {
        TradeProtocolTables.Table table = scenario.role().table();

        assertThat(table.hasTransitionFrom(scenario.earlyState(), scenario.message().type)).isFalse();
        assertThat(table.hasTransitionFrom(scenario.eligibleState(), scenario.message().type)).isTrue();
    }

    // (i) A second delivery of the same message, of a copy with another message ID, or of one with another value of
    // what the peer releases at that step changes no output: the applied value stays and no daemon call follows. E
    // ends in an open state, where only the processed event type drops the later ones
    @ParameterizedTest(name = "{0}")
    @MethodSource("scenarios")
    void aDuplicateDeliveryChangesNothing(Scenario scenario) throws Exception {
        MuSigSettlementDriver driver = new MuSigSettlementDriver();
        MuSigTrade trade = driver.newTrade(scenario.role(), scenario.eligibleState());
        MuSigProtocol protocol = driver.protocol(scenario.role(), trade);
        TradeMessage message = driver.peerMessage(scenario.message(), trade, "first");
        protocol.handle(message);
        Observation once = driver.observe(trade);
        assertThat(once.state()).isEqualTo(scenario.reachedState());

        protocol.handle(message);
        protocol.handle(driver.peerMessage(scenario.message(), trade, "copy"));
        protocol.handle(driver.peerMessage(scenario.message(), trade, "conflicting", true));

        assertThat(driver.observe(trade)).isEqualTo(once);
    }

    // (i) and (iii) A message which the trade applied before a restart and which arrives again after it, as the startup
    // replay of the network layer delivers it, changes no output. In an open state only the processed event types,
    // which the trade stores, drop it there
    @ParameterizedTest(name = "{0}")
    @MethodSource("scenarios")
    void aRedeliveryAfterARestartChangesNothing(Scenario scenario) throws Exception {
        MuSigSettlementDriver driver = new MuSigSettlementDriver();
        MuSigTrade trade = driver.newTrade(scenario.role(), scenario.eligibleState());
        MuSigProtocol protocol = driver.protocol(scenario.role(), trade);
        TradeMessage message = driver.peerMessage(scenario.message(), trade, "first");
        protocol.handle(message);
        Observation beforeRestart = driver.observe(trade);
        assertThat(beforeRestart.state()).isEqualTo(scenario.reachedState());

        Run run = driver.restart(scenario.role(), trade);
        run.protocol().handle(message);
        run.protocol().handle(driver.peerMessage(scenario.message(), run.trade(), "copy"));

        assertThat(driver.observe(run.trade())).isEqualTo(beforeRestart);
    }

    // (ii) One state too early the message waits in the queue and calls nothing. The local step to the state of its
    // transition applies it and empties the queue, with the same outputs as the message which arrives after that step
    @ParameterizedTest(name = "{0}")
    @MethodSource("scenarios")
    void anEarlyDeliveryWaitsAndIsAppliedOnceItsStateIsReached(Scenario scenario) throws Exception {
        bisq.trade.protobuf.Trade start = new MuSigSettlementDriver()
                .newTrade(scenario.role(), scenario.earlyState())
                .toProto(false);
        MuSigSettlementDriver driver = new MuSigSettlementDriver();
        MuSigTrade trade = MuSigTrade.fromProto(start);
        MuSigProtocol protocol = driver.protocol(scenario.role(), trade);
        TradeMessage message = driver.peerMessage(scenario.message(), trade, "early");

        protocol.handle(message);

        assertThat(trade.getTradeState()).isEqualTo(scenario.earlyState());
        assertThat(trade.getEventQueue()).containsExactly(message);
        assertThat(driver.daemonCalls()).isEmpty();

        protocol.handle(MuSigSettlementDriver.localEvent(scenario.advance()));

        assertThat(trade.getTradeState()).isEqualTo(scenario.reachedState());
        assertThat(trade.getEventQueue()).isEmpty();
        assertThat(driver.observe(trade)).isEqualTo(runInOrder(scenario, start));
    }

    // (ii) A settlement message of the other side, which no state of the role takes, is never applied: it is dropped
    // before the state machine (queued-trade-messages.md rule 9). So the peer can neither take the record of a kept
    // step, here the acceptance in doubt which holds back the rejection of the mediation result and the payment
    // receipt, nor cancel its retry
    @ParameterizedTest(name = "{0}")
    @MethodSource("scenarios")
    void aMessageWhichNoStateOfTheRoleTakesLeavesTheKeptStepAlone(Scenario scenario) throws Exception {
        Role otherSide = scenario.role().otherSide();
        assertThat(otherSide.table().sourcesOf(scenario.message().type)).isEmpty();
        MuSigSettlementDriver driver = new MuSigSettlementDriver();
        MuSigTrade trade = driver.newTrade(otherSide, DEPOSIT_TX_CONFIRMED);
        MuSigProtocol protocol = driver.protocol(otherSide, trade);
        trade.setDaemonProblem(ACCEPTANCE_IN_DOUBT);

        protocol.handle(driver.peerMessage(scenario.message(), trade, "other-side"));

        assertThat(trade.findDaemonProblem()).contains(ACCEPTANCE_IN_DOUBT);
        assertThat(MuSigCustomPayoutEligibility.mayHoldSignature(trade)).isTrue();
        assertThat(trade.getTradeState()).isEqualTo(DEPOSIT_TX_CONFIRMED);
        verify(driver.tradeService, never()).onStepKept(any(), any());
        verify(driver.tradeService, never()).cancelKeptStep(any());
        assertThat(driver.daemonCalls()).isEmpty();
    }

    // (ii) The trade peer can send such a message under any number of message IDs; none stays in the stored queue, and
    // none writes the store
    @ParameterizedTest(name = "{0}")
    @MethodSource("scenarios")
    void copiesOfAMessageWhichNoStateOfTheRoleTakesDoNotGrowTheQueue(Scenario scenario) throws Exception {
        Role otherSide = scenario.role().otherSide();
        MuSigSettlementDriver driver = new MuSigSettlementDriver();
        MuSigTrade trade = driver.newTrade(otherSide, DEPOSIT_TX_CONFIRMED);
        MuSigProtocol protocol = driver.protocol(otherSide, trade);

        for (int i = 0; i < 20; i++) {
            protocol.handle(driver.peerMessage(scenario.message(), trade, "copy-" + i));
        }

        assertThat(trade.getEventQueue()).isEmpty();
        assertThat(trade.findDaemonProblem()).isEmpty();
        verify(driver.tradeService, never()).persist();
    }

    // (ii) A message whose daemon step fails and is kept joins the queue once (queued-trade-messages.md rule 6). While
    // musigd fails, a copy of the peer under another message ID still calls musigd once, as it could succeed, but it
    // is dropped when it fails: it adds no stored entry, and it leaves the record and the retry of the first one. A
    // run of the queue runs the first one again, and its success ends it
    @ParameterizedTest(name = "{0} {1}")
    @MethodSource("keptDaemonSteps")
    void aMessageWhoseDaemonStepIsKeptIsQueuedOnce(Scenario scenario, DaemonFailure failure) throws Exception {
        MuSigSettlementDriver driver = new MuSigSettlementDriver();
        MuSigTrade trade = driver.newTrade(scenario.role(), scenario.eligibleState());
        MuSigProtocol protocol = driver.protocol(scenario.role(), trade);
        driver.failDaemonCallOf(scenario.message(), failure.exception());
        TradeMessage first = driver.peerMessage(scenario.message(), trade, "first");

        protocol.handle(first);

        MuSigDaemonProblem recordOfTheFirst = trade.findDaemonProblem().orElseThrow();
        assertThat(recordOfTheFirst.getDecision()).isEqualTo(failure.decision);
        assertThat(recordOfTheFirst.getAttempts()).isEqualTo(1);

        for (int i = 0; i < 20; i++) {
            protocol.handle(driver.peerMessage(scenario.message(), trade, "copy-" + i));
        }

        assertThat(trade.getTradeState()).isEqualTo(scenario.eligibleState());
        assertThat(trade.getEventQueue()).containsExactly(first);
        assertThat(MuSigTrade.fromProto(trade.toProto(false)).getEventQueue()).containsExactly(first);
        assertThat(trade.findDaemonProblem()).contains(recordOfTheFirst);
        verify(driver.tradeService, times(1)).onStepKept(eq(trade), any());
        assertThat(driver.daemonRequests(scenario.message().daemonCall)).hasSize(21);

        protocol.handleQueuedEvents();

        assertThat(trade.getEventQueue()).containsExactly(first);
        assertThat(trade.findDaemonProblem()).map(MuSigDaemonProblem::getAttempts).contains(2);
        verify(driver.tradeService, times(2)).onStepKept(eq(trade), any());
        assertThat(driver.daemonRequests(scenario.message().daemonCall)).hasSize(22);

        driver.letDaemonCallsOfThePeerMessagesSucceed();
        protocol.handleQueuedEvents();

        assertThat(trade.getTradeState()).isEqualTo(scenario.reachedState());
        assertThat(trade.getEventQueue()).isEmpty();
        assertThat(trade.findDaemonProblem()).isEmpty();
        assertThat(driver.daemonRequests(scenario.message().daemonCall)).hasSize(23);
    }

    // (ii) A copy which succeeds while the first one is kept is applied, and the change of the state removes the first
    @ParameterizedTest(name = "{0}")
    @MethodSource("scenarios")
    void aCopyWhichSucceedsWhileTheFirstMessageIsKeptIsApplied(Scenario scenario) throws Exception {
        MuSigSettlementDriver driver = new MuSigSettlementDriver();
        MuSigTrade trade = driver.newTrade(scenario.role(), scenario.eligibleState());
        MuSigProtocol protocol = driver.protocol(scenario.role(), trade);
        driver.failDaemonCallOf(scenario.message(), MusigdTestFailures.retryable());
        protocol.handle(driver.peerMessage(scenario.message(), trade, "first"));
        driver.letDaemonCallsOfThePeerMessagesSucceed();

        protocol.handle(driver.peerMessage(scenario.message(), trade, "copy"));

        assertThat(trade.getTradeState()).isEqualTo(scenario.reachedState());
        assertThat(trade.getEventQueue()).isEmpty();
        assertThat(trade.findDaemonProblem()).isEmpty();
    }

    // The failures of a daemon call past the commit point and what the failure policy decides
    enum DaemonFailure {
        NOT_REACHED(MuSigStepDecision.RETRY),
        IN_DOUBT(MuSigStepDecision.RECONCILE),
        REFUSED(MuSigStepDecision.ALERT);

        final MuSigStepDecision decision;

        DaemonFailure(MuSigStepDecision decision) {
            this.decision = decision;
        }

        RuntimeException exception() {
            return switch (this) {
                case NOT_REACHED -> MusigdTestFailures.retryable();
                case IN_DOUBT -> MusigdTestFailures.maybeApplied();
                case REFUSED -> MusigdTestFailures.permanent();
            };
        }
    }

    static Stream<Arguments> keptDaemonSteps() {
        return withEachFailure(SCENARIOS.stream());
    }

    private static Stream<Arguments> withEachFailure(Stream<Scenario> scenarios) {
        return scenarios.flatMap(scenario -> Arrays.stream(DaemonFailure.values())
                .map(failure -> Arguments.of(scenario, failure)));
    }

    // The failures of the daemon call of another kept step over the doubt, with what the failure policy decides: the
    // three classes, and a permanent refusal of the peer's data
    static Stream<Arguments> keptDaemonStepsAfterAnAcceptance() {
        return SCENARIOS.stream()
                .filter(scenario -> scenario.role().table()
                        .hasTransitionFrom(scenario.eligibleState(), MediationResultAcceptedEvent.class))
                .flatMap(scenario -> Stream.of(
                        Arguments.of(scenario, "NOT_REACHED", MusigdTestFailures.retryable(), MuSigStepDecision.RETRY),
                        Arguments.of(scenario, "IN_DOUBT", MusigdTestFailures.maybeApplied(),
                                MuSigStepDecision.RECONCILE),
                        Arguments.of(scenario, "ILLEGAL_STATE", MusigdTestFailures.permanent(),
                                MuSigStepDecision.ALERT),
                        Arguments.of(scenario, "INVALID_PEER_DATA", MusigdTestFailures.failure(
                                Status.Code.INVALID_ARGUMENT, Reason.REASON_INVALID_PEER_DATA,
                                Outcome.OUTCOME_NOT_APPLIED_PERMANENT), MuSigStepDecision.ALERT)));
    }

    // step-failures.md rule 8a: a trade has one daemon problem record, and while it holds an acceptance of the
    // mediation result in doubt, which holds back the rejection and the receipt confirmation, a kept step of another
    // type does not take it. Here musigd left the signature in doubt, and then the next message of an honest peer
    // arrives and its daemon step is kept, as musigd is down, leaves the outcome in doubt or refuses the call. The
    // message stays queued without a record of its own; a retryable or doubtful one gets a retry if none is armed (the
    // acceptance's timer runs the queue), a refused one is only logged. An identical copy and a run of the queue change
    // nothing, and the rejection stays held. Before, the message took the record and the rejection went through
    @ParameterizedTest(name = "{0} {1}")
    @MethodSource("keptDaemonStepsAfterAnAcceptance")
    void anotherKeptStepLeavesTheRecordOfAnAcceptanceInDoubt(Scenario scenario,
                                                              String failureName,
                                                              RuntimeException failure,
                                                              MuSigStepDecision decision) throws Exception {
        MuSigSettlementDriver driver = new MuSigSettlementDriver();
        MuSigTrade trade = driver.newMediatedTrade(scenario.role(), scenario.eligibleState());
        MuSigProtocol protocol = driver.protocol(scenario.role(), trade);
        driver.failSigningOfTheCustomPayout(MusigdTestFailures.maybeApplied());
        Event acceptance = MuSigSettlementDriver.localEvent(LocalStep.MEDIATION_RESULT_ACCEPTED);
        protocol.handle(acceptance);
        MuSigDaemonProblem inDoubt = trade.findDaemonProblem().orElseThrow();
        assertThat(inDoubt.getStep()).isEqualTo(MediationResultAcceptedEvent.class.getSimpleName());
        assertThat(inDoubt.getDecision()).isEqualTo(MuSigStepDecision.RECONCILE);
        String messageStep = scenario.message().type.getSimpleName();

        TradeMessage message = driver.peerMessage(scenario.message(), trade, "first");
        driver.failDaemonCallOf(scenario.message(), failure);
        protocol.handle(message);

        assertThat(trade.getTradeState()).isEqualTo(scenario.eligibleState());
        assertThat(trade.getEventQueue()).containsExactlyInAnyOrder(acceptance, message);
        assertThat(trade.findDaemonProblem()).contains(inDoubt);
        verify(driver.tradeService, decision == MuSigStepDecision.ALERT ? never() : times(1))
                .armKeptStepRetryIfNone(trade);
        verify(driver.tradeService, never()).onStepKept(any(), argThat(kept -> kept.getStep().equals(messageStep)));
        assertThat(MuSigCustomPayoutEligibility.mayHoldSignature(trade)).isTrue();
        assertThat(MuSigCustomPayoutEligibility.mayHoldUnrecordedSignatureOfTheResult(trade)).isTrue();

        protocol.handle(driver.peerMessage(scenario.message(), trade, "first"));
        protocol.handleQueuedEvents();

        assertThat(trade.getEventQueue()).containsExactlyInAnyOrder(acceptance, message);
        assertThat(trade.findDaemonProblem()).hasValueSatisfying(problem -> {
            assertThat(problem.getStep()).isEqualTo(MediationResultAcceptedEvent.class.getSimpleName());
            assertThat(problem.getDecision()).isEqualTo(MuSigStepDecision.RECONCILE);
        });
        verify(driver.tradeService, never()).onStepKept(any(), argThat(kept -> kept.getStep().equals(messageStep)));
        protocol.handle(new MediationResultRejectedEvent());
        assertThat(trade.getMyself().isMediationResultRejected()).isFalse();
    }

    // A restart lost the acceptance event and its timer, and the record stays. The protection reads the record, not a
    // queued event, so it holds here too, and a retryable failure arms the retry which nothing else would arm
    @ParameterizedTest(name = "{0}")
    @EnumSource(value = DaemonFailure.class)
    void anotherKeptStepLeavesTheRecordOfAnAcceptanceInDoubtAfterARestart(DaemonFailure failure) throws Exception {
        MuSigSettlementDriver driver = new MuSigSettlementDriver();
        Role role = Role.BUYER_AS_TAKER;
        MuSigTrade created = driver.newMediatedTrade(role, MuSigTradeState.BUYER_INITIATED_PAYMENT);
        created.setDaemonProblem(ACCEPTANCE_IN_DOUBT);
        MuSigSettlementDriver.Run restarted = driver.restart(role, created);
        MuSigTrade trade = restarted.trade();
        driver.failDaemonCallOf(PeerMessage.F, failure.exception());

        restarted.protocol().handle(driver.peerMessage(PeerMessage.F, trade, "first"));

        assertThat(trade.findDaemonProblem()).contains(ACCEPTANCE_IN_DOUBT);
        assertThat(trade.getEventQueue()).hasSize(1);
        verify(driver.tradeService, failure == DaemonFailure.REFUSED ? never() : times(1))
                .armKeptStepRetryIfNone(trade);
        verify(driver.tradeService, never()).onStepKept(any(), any());
    }

    // A failed step of the trader, not only a peer message, leaves the record too
    @Test
    void aFailedLocalStepLeavesTheRecordOfAnAcceptanceInDoubt() throws Exception {
        MuSigSettlementDriver driver = new MuSigSettlementDriver();
        Role role = Role.BUYER_AS_TAKER;
        MuSigTrade trade = driver.newMediatedTrade(role, MuSigTradeState.DEPOSIT_TX_CONFIRMED);
        MuSigProtocol protocol = driver.protocol(role, trade);
        trade.setDaemonProblem(ACCEPTANCE_IN_DOUBT);
        driver.failPartialSignaturesOfThePayment(MusigdTestFailures.retryable());

        protocol.handle(MuSigSettlementDriver.localEvent(LocalStep.PAYMENT_INITIATED));

        assertThat(trade.getTradeState()).isEqualTo(MuSigTradeState.DEPOSIT_TX_CONFIRMED);
        assertThat(trade.findDaemonProblem()).contains(ACCEPTANCE_IN_DOUBT);
        assertThat(trade.getEventQueue()).containsExactly(new PaymentInitiatedEvent());
        verify(driver.tradeService, times(1)).armKeptStepRetryIfNone(trade);
    }

    // An alert which replaced the doubt keeps the step in doubt until its reconciliation decides it, and holds the
    // rejection that long (step-failures.md rule 11b). A kept message leaves that record too and arms the retry if
    // none is armed, which runs the reconciliation and the queue
    @Test
    void anotherKeptStepLeavesTheAlertOfAnAcceptanceInDoubt() throws Exception {
        MuSigSettlementDriver driver = new MuSigSettlementDriver();
        Role role = Role.BUYER_AS_TAKER;
        MuSigTrade trade = driver.newMediatedTrade(role, MuSigTradeState.BUYER_INITIATED_PAYMENT);
        MuSigProtocol protocol = driver.protocol(role, trade);
        MuSigDaemonProblem alertInDoubt = ACCEPTANCE_IN_DOUBT.withDecisionAndOutcome(MuSigStepDecision.ALERT,
                MusigdOutcome.MAYBE_APPLIED);
        trade.setDaemonProblem(alertInDoubt);
        driver.failDaemonCallOf(PeerMessage.F, MusigdTestFailures.retryable());

        protocol.handle(driver.peerMessage(PeerMessage.F, trade, "first"));

        assertThat(trade.findDaemonProblem()).contains(alertInDoubt);
        assertThat(trade.getEventQueue()).hasSize(1);
        verify(driver.tradeService, times(1)).armKeptStepRetryIfNone(trade);
        verify(driver.tradeService, never()).onStepKept(any(), any());
        assertThat(MuSigCustomPayoutEligibility.mayHoldUnrecordedSignatureOfTheResult(trade)).isTrue();
    }

    // A refused step behind the doubt runs again with each run of the queue, and the reconciliation runs the queue
    // once per minute while the doubt lasts. Its first refusal is an error, a repeated one of the same queued step is
    // logged at info, so that an expected wait does not fill the log with errors
    @Test
    void aRepeatedRefusalOfAStepBehindTheDoubtIsLoggedOnceAsAnError() throws Exception {
        MuSigSettlementDriver driver = new MuSigSettlementDriver();
        Role role = Role.BUYER_AS_TAKER;
        MuSigTrade trade = driver.newMediatedTrade(role, MuSigTradeState.BUYER_INITIATED_PAYMENT);
        MuSigProtocol protocol = driver.protocol(role, trade);
        trade.setDaemonProblem(ACCEPTANCE_IN_DOUBT);
        driver.failDaemonCallOf(PeerMessage.F, MusigdTestFailures.permanent());
        Logger logger = (Logger) LoggerFactory.getLogger(MuSigProtocol.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        try {
            protocol.handle(driver.peerMessage(PeerMessage.F, trade, "first"));
            protocol.handleQueuedEvents();
            protocol.handleQueuedEvents();
        } finally {
            logger.detachAppender(appender);
        }

        List<Level> refusals = loggedEvents(appender).stream()
                .filter(event -> event.getFormattedMessage().contains("PaymentReceivedMessage_F")
                        && event.getFormattedMessage().contains("stays queued"))
                .map(ILoggingEvent::getLevel)
                .toList();
        assertThat(refusals).containsExactly(Level.ERROR, Level.INFO, Level.INFO);
        assertThat(trade.findDaemonProblem()).contains(ACCEPTANCE_IN_DOUBT);
    }

    // The same record after the payment receipt, where it has no meaning any more: the seller cannot sign the custom
    // payout there, so a kept message G takes it
    @ParameterizedTest(name = "{0}")
    @EnumSource(value = Role.class, names = {"SELLER_AS_MAKER", "SELLER_AS_TAKER"})
    void aKeptMessageGTakesTheStaleRecordOfAnAcceptanceAfterTheReceipt(Role role) throws Exception {
        MuSigSettlementDriver driver = new MuSigSettlementDriver();
        MuSigTrade trade = driver.newMediatedTrade(role, SELLER_CONFIRMED_PAYMENT_RECEIPT);
        MuSigProtocol protocol = driver.protocol(role, trade);
        trade.setDaemonProblem(ACCEPTANCE_IN_DOUBT);
        driver.failDaemonCallOf(PeerMessage.G, MusigdTestFailures.retryable());

        protocol.handle(driver.peerMessage(PeerMessage.G, trade, "first"));

        assertThat(trade.findDaemonProblem()).map(MuSigDaemonProblem::getStep)
                .contains(PeerMessage.G.type.getSimpleName());
    }

    // An acceptance of the mediation result which the receipt confirmation overtook has no transition any more
    // (ADR-0006 D7): the seller's daemon released its key share and signs no custom payout. The acceptance is one local
    // event, which waits in memory and does nothing until the final state clears it
    @ParameterizedTest(name = "{0}")
    @EnumSource(value = Role.class, names = {"SELLER_AS_MAKER", "SELLER_AS_TAKER"})
    void anAcceptanceAfterTheReceiptWaitsOnceAndDoesNothing(Role role) throws Exception {
        MuSigSettlementDriver driver = new MuSigSettlementDriver();
        MuSigTrade trade = driver.newMediatedTrade(role, SELLER_CONFIRMED_PAYMENT_RECEIPT);
        MuSigProtocol protocol = driver.protocol(role, trade);

        for (int i = 0; i < 20; i++) {
            protocol.handle(MuSigSettlementDriver.localEvent(LocalStep.MEDIATION_RESULT_ACCEPTED));
            protocol.handleQueuedEvents();
        }

        assertThat(trade.getEventQueue()).containsExactly(new MediationResultAcceptedEvent());
        assertThat(trade.getTradeState()).isEqualTo(SELLER_CONFIRMED_PAYMENT_RECEIPT);
        assertThat(trade.findDaemonProblem()).isEmpty();
        assertThat(driver.daemonCalls()).isEmpty();
        verify(driver.tradeService, never()).onStepKept(any(), any());
        assertThat(MuSigTrade.fromProto(trade.toProto(false)).getEventQueue()).isEmpty();

        protocol.handle(driver.peerMessage(PeerMessage.G, trade, "close"));

        assertThat(trade.getTradeState()).isEqualTo(SELLER_CLOSED_TRADE);
        assertThat(trade.getEventQueue()).isEmpty();
    }

    // (iii) A restart between the early delivery and the local step reaches the same outputs as the run without it.
    // The restart writes the quiescent trade as the store does, with its queue and the processed event types of the
    // way to the early state
    @ParameterizedTest(name = "{0}")
    @MethodSource("scenarios")
    void aRestartWithTheQueuedMessageReachesTheSameOutputsAsTheRunWithoutIt(Scenario scenario) throws Exception {
        bisq.trade.protobuf.Trade start = new MuSigSettlementDriver()
                .newTrade(scenario.role(), scenario.earlyState())
                .toProto(false);
        assertThat(start.getProcessedEventTypesList()).isNotEmpty();
        Observation uninterrupted = runEarlyDelivery(scenario, start, false);
        Observation restarted = runEarlyDelivery(scenario, start, true);

        assertThat(uninterrupted.state()).isEqualTo(scenario.reachedState());
        assertThat(restarted).isEqualTo(uninterrupted);
    }

    // (iv) A mediation acceptance against the normal close: the first path wins, the other one calls nothing
    @ParameterizedTest(name = "{0}")
    @MethodSource("orderings")
    void theFirstOfTheMediationAndTheNormalCloseWins(Ordering ordering) throws Exception {
        MuSigSettlementDriver driver = new MuSigSettlementDriver();
        MuSigTrade trade = driver.newMediatedTrade(ordering.role(), ordering.start());
        MuSigProtocol protocol = driver.protocol(ordering.role(), trade);

        for (LocalStepOrMessage step : ordering.steps()) {
            protocol.handle(switch (step) {
                case Local local -> MuSigSettlementDriver.localEvent(local.step());
                case Peer peer -> driver.peerMessage(peer.message(), trade, "ordering");
            });
        }

        assertThat(trade.getTradeState()).isEqualTo(ordering.reachedState());
        assertThat(trade.getEventQueue()).hasSize(ordering.queuedAfter());
        assertThat(driver.daemonRequests(ordering.winningDaemonCall())).hasSize(1);
        assertThat(driver.daemonRequests(ordering.losingDaemonCall())).isEmpty();
    }

    // The runs start from the same stored trade, so that their outputs can be compared
    private static Observation runInOrder(Scenario scenario, bisq.trade.protobuf.Trade start) throws Exception {
        MuSigSettlementDriver driver = new MuSigSettlementDriver();
        MuSigTrade trade = MuSigTrade.fromProto(start);
        MuSigProtocol protocol = driver.protocol(scenario.role(), trade);
        protocol.handle(MuSigSettlementDriver.localEvent(scenario.advance()));
        assertThat(trade.getTradeState()).isEqualTo(scenario.eligibleState());
        protocol.handle(driver.peerMessage(scenario.message(), trade, "in-order"));
        return driver.observe(trade);
    }

    private static Observation runEarlyDelivery(Scenario scenario,
                                                bisq.trade.protobuf.Trade start,
                                                boolean restart) throws Exception {
        MuSigSettlementDriver driver = new MuSigSettlementDriver();
        MuSigTrade trade = MuSigTrade.fromProto(start);
        MuSigProtocol protocol = driver.protocol(scenario.role(), trade);
        protocol.handle(driver.peerMessage(scenario.message(), trade, "early"));
        if (restart) {
            assertThat(trade.getEventQueue()).hasSize(1);
            Run run = driver.restart(scenario.role(), trade);
            trade = run.trade();
            protocol = run.protocol();
        }

        protocol.handle(MuSigSettlementDriver.localEvent(scenario.advance()));

        return driver.observe(trade);
    }
}

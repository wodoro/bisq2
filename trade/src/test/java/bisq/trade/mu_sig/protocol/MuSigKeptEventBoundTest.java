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
import bisq.common.fsm.FsmErrorEvent;
import bisq.musigd.protobuf.Outcome;
import bisq.musigd.protobuf.Reason;
import bisq.network.identity.NetworkId;
import bisq.trade.exceptions.TradeProtocolFailure;
import bisq.trade.mu_sig.MuSigDaemonProblem;
import bisq.trade.mu_sig.MuSigStepDecision;
import bisq.trade.mu_sig.MuSigTestKeys;
import bisq.trade.mu_sig.MuSigTrade;
import bisq.trade.mu_sig.MusigdTestFailures;
import bisq.trade.mu_sig.events.MuSigPeerErrorReportAfterMarkerEvent;
import bisq.trade.mu_sig.events.mediation.MediationResultAcceptedEvent;
import bisq.trade.mu_sig.messages.network.MuSigReportErrorMessage;
import bisq.trade.mu_sig.messages.network.PaymentInitiatedMessage_E;
import bisq.trade.mu_sig.protocol.MuSigSettlementDriver.PeerMessage;
import bisq.trade.mu_sig.protocol.MuSigSettlementDriver.Role;
import bisq.trade.protocol.TradeProtocolTables;
import bisq.trade.protocol.messages.TradeMessage;
import com.google.protobuf.ByteString;
import io.grpc.Status;
import io.grpc.StatusRuntimeException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;

import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static bisq.trade.mu_sig.protocol.MuSigTradeState.BUYER_INITIATED_PAYMENT;
import static bisq.trade.mu_sig.protocol.MuSigTradeState.DEPOSIT_TX_CONFIRMED;
import static bisq.trade.mu_sig.protocol.MuSigTradeState.MAKER_INITIALIZED_TRADE_AND_CREATED_NONCE_SHARES;
import static bisq.trade.mu_sig.protocol.MuSigTradeState.SELLER_RECEIVED_INITIATED_PAYMENT_MESSAGE;
import static bisq.trade.mu_sig.protocol.MuSigTradeState.TAKER_CREATED_NONCE_SHARES_AND_PARTIAL_SIGNATURES;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

/**
 * queued-trade-messages.md rule 6 for the events which the failure policy keeps: a new event is dropped while another
 * one of its type is queued, and an event which is queued itself stays kept. MuSigSettlementCharacterizationTest has
 * the copies of the settlement messages, MuSigSetupWalletSyncTest and MuSigProtocolTest those of the setup messages.
 */
class MuSigKeptEventBoundTest {
    // The shares of MuSigSettlementDriver.peerMessage
    private static final Map<PeerMessage, ByteString> KEY_SHARE = Map.of(
            PeerMessage.F, ByteString.copyFrom(MuSigTestKeys.scalar(4)),
            PeerMessage.G, ByteString.copyFrom(MuSigTestKeys.scalar(5)));
    private static final ByteString KEY_SHARE_OF_THE_COPY = ByteString.copyFrom(MuSigTestKeys.scalar(7));

    // A store of an earlier build can hold several copies. They all stay while musigd fails, so that the one which a
    // run of the queue picks keeps its record and its retry; the first which succeeds ends them all
    @ParameterizedTest(name = "{0}")
    @EnumSource(Role.class)
    void storedCopiesStayKeptUntilOneSucceeds(Role role) throws Exception {
        PeerMessage type = role.isBuyer ? PeerMessage.F : PeerMessage.E;
        MuSigTradeState state = role.isBuyer ? BUYER_INITIATED_PAYMENT : DEPOSIT_TX_CONFIRMED;
        MuSigSettlementDriver driver = new MuSigSettlementDriver();
        MuSigTrade trade = driver.newTrade(role, state);
        bisq.trade.protobuf.Trade.Builder stored = trade.toProto(false).toBuilder();
        for (int i = 0; i < 3; i++) {
            stored.addQueuedTradeMessages(driver.peerMessage(type, trade, "copy-" + i).toValueProto(false));
        }
        MuSigTrade restored = MuSigTrade.fromProto(stored.build());
        MuSigProtocol protocol = driver.protocol(role, restored);
        driver.failDaemonCallOf(type, MusigdTestFailures.retryable());

        for (int run = 1; run <= 3; run++) {
            protocol.continueTrade();

            assertThat(restored.getEventQueue()).hasSize(3);
            assertThat(restored.getTradeState()).isEqualTo(state);
            assertThat(restored.findDaemonProblem()).map(MuSigDaemonProblem::getAttempts).contains(run);
            verify(driver.tradeService, times(run)).onStepKept(eq(restored),
                    argThat(problem -> problem.getDecision() == MuSigStepDecision.RETRY));
        }

        driver.letDaemonCallsOfThePeerMessagesSucceed();
        protocol.continueTrade();

        assertThat(restored.getTradeState()).isEqualTo(role.isBuyer
                ? MuSigTradeState.BUYER_CLOSED_TRADE
                : SELLER_RECEIVED_INITIATED_PAYMENT_MESSAGE);
        assertThat(restored.getEventQueue()).isEmpty();
        assertThat(restored.findDaemonProblem()).isEmpty();
        assertThat(driver.daemonRequests(type.daemonCall)).hasSize(4);
    }

    // The network can deliver the kept message itself again, which is the same event
    @ParameterizedTest(name = "{0}")
    @EnumSource(Role.class)
    void aRedeliveryOfTheKeptMessageStaysKept(Role role) throws Exception {
        PeerMessage type = role.isBuyer ? PeerMessage.F : PeerMessage.E;
        MuSigSettlementDriver driver = new MuSigSettlementDriver();
        MuSigTrade trade = driver.newTrade(role, role.isBuyer ? BUYER_INITIATED_PAYMENT : DEPOSIT_TX_CONFIRMED);
        MuSigProtocol protocol = driver.protocol(role, trade);
        driver.failDaemonCallOf(type, MusigdTestFailures.retryable());
        TradeMessage message = driver.peerMessage(type, trade, "first");

        protocol.handle(message);
        protocol.handle(message);

        assertThat(trade.getEventQueue()).containsExactly(message);
        assertThat(trade.findDaemonProblem()).map(MuSigDaemonProblem::getAttempts).contains(2);
        verify(driver.tradeService, times(2)).onStepKept(eq(trade), any());
    }

    // The run of the queue which a fired retry starts cannot run the kept message while a copy has its daemon call in
    // flight. The copy is dropped when it fails and arms no retry, so the kept one must still get its run after it
    @ParameterizedTest(name = "{0}")
    @EnumSource(Role.class)
    void aKeptMessageRunsAfterACopyWhichWasInFlightAtTheRunOfTheQueue(Role role) throws Exception {
        PeerMessage type = role.isBuyer ? PeerMessage.F : PeerMessage.E;
        MuSigSettlementDriver driver = new MuSigSettlementDriver();
        MuSigTrade trade = driver.newTrade(role, role.isBuyer ? BUYER_INITIATED_PAYMENT : DEPOSIT_TX_CONFIRMED);
        MuSigProtocol protocol = driver.protocol(role, trade);
        driver.failDaemonCallOf(type, MusigdTestFailures.retryable());
        TradeMessage first = driver.peerMessage(type, trade, "first");
        protocol.handle(first);

        driver.failDaemonCallOf(type, protocol::continueTrade, MusigdTestFailures.retryable());
        protocol.handle(driver.peerMessage(type, trade, "copy", true));

        assertThat(driver.daemonRequests(type.daemonCall)).hasSize(3);
        assertThat(trade.getEventQueue()).containsExactly(first);
        assertThat(trade.findDaemonProblem()).map(MuSigDaemonProblem::getAttempts).contains(2);
        verify(driver.tradeService, times(2)).onStepKept(eq(trade), any());
        assertThat(protocol.countDeferredSteps()).isZero();
    }

    // The same with a copy which waits for the step of another type
    @ParameterizedTest(name = "{0}")
    @EnumSource(Role.class)
    void aKeptMessageRunsAfterACopyWhichWaitedAtTheRunOfTheQueue(Role role) throws Exception {
        PeerMessage type = role.isBuyer ? PeerMessage.F : PeerMessage.E;
        MuSigSettlementDriver driver = new MuSigSettlementDriver();
        MuSigTrade trade = driver.newMediatedTrade(role, role.isBuyer ? BUYER_INITIATED_PAYMENT : DEPOSIT_TX_CONFIRMED);
        MuSigProtocol protocol = driver.protocol(role, trade);
        driver.failDaemonCallOf(type, MusigdTestFailures.retryable());
        TradeMessage first = driver.peerMessage(type, trade, "first");
        protocol.handle(first);
        TradeMessage copy = driver.peerMessage(type, trade, "copy", true);
        AtomicInteger waiting = new AtomicInteger();
        driver.failPreviewOfTheCustomPayout(() -> {
            protocol.handle(copy);
            protocol.handle(driver.peerMessage(type, trade, "another-copy"));
            protocol.continueTrade();
            protocol.continueTrade();
            waiting.set(protocol.countDeferredSteps());
        }, MusigdTestFailures.failure(Status.Code.FAILED_PRECONDITION, Reason.REASON_FEE_TOO_LOW,
                Outcome.OUTCOME_NOT_APPLIED_PERMANENT));

        protocol.handle(new MediationResultAcceptedEvent());

        // In the order of arrival: the copy waited first, so it runs before the queued message
        List<Object> requests = driver.daemonRequests(type.daemonCall);
        assertThat(requests).hasSize(3);
        assertThat(requests.get(1)).isNotEqualTo(requests.get(0));
        assertThat(requests.get(2)).isEqualTo(requests.get(0));
        assertThat(trade.getEventQueue()).containsExactly(first);
        assertThat(trade.findDaemonProblem()).map(MuSigDaemonProblem::getAttempts).contains(2);
        verify(driver.tradeService, times(2)).onStepKept(eq(trade), any());
        // The copy and the queued message, whatever number of copies arrived
        assertThat(waiting).hasValue(2);
        assertThat(protocol.countDeferredSteps()).isZero();
    }

    // The copy which succeeds ends the kept message, which then calls musigd no more
    @ParameterizedTest(name = "{0}")
    @EnumSource(Role.class)
    void aKeptMessageCallsNothingAfterACopyWhichSucceededWhileItWaited(Role role) throws Exception {
        PeerMessage type = role.isBuyer ? PeerMessage.F : PeerMessage.E;
        MuSigSettlementDriver driver = new MuSigSettlementDriver();
        MuSigTrade trade = driver.newMediatedTrade(role, role.isBuyer ? BUYER_INITIATED_PAYMENT : DEPOSIT_TX_CONFIRMED);
        MuSigProtocol protocol = driver.protocol(role, trade);
        driver.failDaemonCallOf(type, MusigdTestFailures.retryable());
        protocol.handle(driver.peerMessage(type, trade, "first"));
        TradeMessage copy = driver.peerMessage(type, trade, "copy", true);
        driver.failPreviewOfTheCustomPayout(() -> {
            protocol.handle(copy);
            protocol.continueTrade();
        }, MusigdTestFailures.failure(Status.Code.FAILED_PRECONDITION, Reason.REASON_FEE_TOO_LOW,
                Outcome.OUTCOME_NOT_APPLIED_PERMANENT));
        driver.letDaemonCallsOfThePeerMessagesSucceed();

        protocol.handle(new MediationResultAcceptedEvent());

        assertThat(trade.getTradeState()).isEqualTo(role.isBuyer
                ? MuSigTradeState.BUYER_CLOSED_TRADE
                : SELLER_RECEIVED_INITIATED_PAYMENT_MESSAGE);
        assertThat(driver.daemonRequests(type.daemonCall)).hasSize(2);
        assertThat(trade.getEventQueue()).isEmpty();
        assertThat(trade.findDaemonProblem()).isEmpty();
    }

    // On the Warning path the late key share (F for the buyer, G for the seller) is a daemon step which keeps the
    // state. The bound is the same there
    @ParameterizedTest(name = "{0}, {1}")
    @MethodSource("rolesOnTheWarningPath")
    void copiesOfAKeptKeyShareOnTheWarningPathLeaveTheFirstQueued(Role role, MuSigTradeState state) throws Exception {
        PeerMessage type = role.isBuyer ? PeerMessage.F : PeerMessage.G;
        MuSigSettlementDriver driver = new MuSigSettlementDriver();
        MuSigTrade trade = driver.newTrade(role, state);
        MuSigProtocol protocol = driver.protocol(role, trade);
        driver.failDaemonCallOf(type, MusigdTestFailures.retryable());
        TradeMessage first = driver.peerMessage(type, trade, "first");
        protocol.handle(first);
        MuSigDaemonProblem recordOfTheFirst = trade.findDaemonProblem().orElseThrow();
        assertThat(recordOfTheFirst.getDecision()).isEqualTo(MuSigStepDecision.RETRY);

        protocol.handle(driver.peerMessage(type, trade, "copy", true));
        protocol.handle(driver.peerMessage(type, trade, "another-copy"));

        assertThat(trade.getEventQueue()).containsExactly(first);
        assertThat(trade.getTradeState()).isEqualTo(state);
        assertThat(trade.findDaemonProblem()).contains(recordOfTheFirst);
        verify(driver.tradeService, times(1)).onStepKept(eq(trade), any());
        verify(driver.tradeService, never()).cancelKeptStep(any());
        assertThat(driver.daemonRequests(type.daemonCall)).hasSize(3);
    }

    @ParameterizedTest(name = "{0}, {1}")
    @MethodSource("rolesOnTheWarningPath")
    void aKeptKeyShareOnTheWarningPathRunsAfterACopyWhichWasInFlightAtTheRunOfTheQueue(Role role,
                                                                                       MuSigTradeState state)
            throws Exception {
        PeerMessage type = role.isBuyer ? PeerMessage.F : PeerMessage.G;
        MuSigSettlementDriver driver = new MuSigSettlementDriver();
        MuSigTrade trade = driver.newTrade(role, state);
        MuSigProtocol protocol = driver.protocol(role, trade);
        driver.failDaemonCallOf(type, MusigdTestFailures.retryable());
        TradeMessage first = driver.peerMessage(type, trade, "first");
        protocol.handle(first);

        driver.failDaemonCallOf(type, protocol::continueTrade, MusigdTestFailures.retryable());
        protocol.handle(driver.peerMessage(type, trade, "copy", true));

        assertThat(driver.keySharesHandedOver()).containsExactly(KEY_SHARE.get(type), KEY_SHARE_OF_THE_COPY,
                KEY_SHARE.get(type));
        assertThat(trade.getEventQueue()).containsExactly(first);
        assertThat(trade.findDaemonProblem()).map(MuSigDaemonProblem::getAttempts).contains(2);
        verify(driver.tradeService, times(2)).onStepKept(eq(trade), any());
        assertThat(protocol.countDeferredSteps()).isZero();
    }

    // Characterization: a copy which succeeds there changes no state, so it removes the record of the type, and the
    // first one stays queued without a record until a run of the queue
    @ParameterizedTest(name = "{0}, {1}")
    @MethodSource("rolesOnTheWarningPath")
    void aCopyWhichSucceedsOnTheWarningPathLeavesTheKeptKeyShareQueued(Role role, MuSigTradeState state)
            throws Exception {
        PeerMessage type = role.isBuyer ? PeerMessage.F : PeerMessage.G;
        MuSigSettlementDriver driver = new MuSigSettlementDriver();
        MuSigTrade trade = driver.newTrade(role, state);
        MuSigProtocol protocol = driver.protocol(role, trade);
        driver.failDaemonCallOf(type, refusedKeyShare());
        TradeMessage first = driver.peerMessage(type, trade, "first");
        protocol.handle(first);
        assertThat(trade.findDaemonProblem()).map(MuSigDaemonProblem::getDecision).contains(MuSigStepDecision.ALERT);

        driver.letTheDaemonTakeKeySharesOnTheWarningPath(role, state);
        protocol.handle(driver.peerMessage(type, trade, "copy", true));

        assertThat(trade.getEventQueue()).containsExactly(first);
        assertThat(trade.findDaemonProblem()).isEmpty();
        assertThat(trade.getTradeState()).isEqualTo(state);
        verify(driver.tradeService, never()).cancelKeptStep(any());

        // musigd refuses the share of the first one again, although it holds the one of the copy
        driver.failDaemonCallOf(type, refusedKeyShare());
        protocol.continueTrade();
        assertThat(trade.getEventQueue()).containsExactly(first);
        assertThat(trade.findDaemonProblem()).map(MuSigDaemonProblem::getDecision).contains(MuSigStepDecision.ALERT);

        driver.letTheDaemonTakeKeySharesOnTheWarningPath(role, state);
        protocol.continueTrade();
        assertThat(trade.getEventQueue()).isEmpty();
        assertThat(trade.findDaemonProblem()).isEmpty();
        assertThat(driver.keySharesHandedOver()).containsExactly(KEY_SHARE.get(type), KEY_SHARE_OF_THE_COPY,
                KEY_SHARE.get(type), KEY_SHARE.get(type));
    }

    // Characterization: unlike a copy which changes the state, it does not keep the waiting kept one from its run
    @ParameterizedTest(name = "{0}, {1}")
    @MethodSource("rolesOnTheWarningPath")
    void aKeptKeyShareRunsOnceMoreAfterACopyWhichSucceedsOnTheWarningPath(Role role, MuSigTradeState state)
            throws Exception {
        PeerMessage type = role.isBuyer ? PeerMessage.F : PeerMessage.G;
        MuSigSettlementDriver driver = new MuSigSettlementDriver();
        MuSigTrade trade = driver.newTrade(role, state);
        MuSigProtocol protocol = driver.protocol(role, trade);
        driver.failDaemonCallOf(type, MusigdTestFailures.retryable());
        protocol.handle(driver.peerMessage(type, trade, "first"));

        driver.letTheDaemonTakeKeySharesOnTheWarningPath(role, state);
        // The refusal of the cooperative close is how musigd takes the share
        driver.failDaemonCallOf(type, protocol::continueTrade, MusigdTestFailures.permanent());
        protocol.handle(driver.peerMessage(type, trade, "copy", true));

        assertThat(driver.keySharesHandedOver()).containsExactly(KEY_SHARE.get(type), KEY_SHARE_OF_THE_COPY,
                KEY_SHARE.get(type));
        assertThat(trade.getEventQueue()).isEmpty();
        assertThat(trade.findDaemonProblem()).isEmpty();
        assertThat(trade.getTradeState()).isEqualTo(state);
        assertThat(protocol.countDeferredSteps()).isZero();
    }

    // The limit of the first event winning: a copy which fails for a transient reason is dropped, also when musigd
    // refused the kept one for good
    @ParameterizedTest(name = "{0}")
    @EnumSource(Role.class)
    void aCopyWhichFailsForATransientReasonIsDroppedBesideAnAlertedMessage(Role role) throws Exception {
        PeerMessage type = role.isBuyer ? PeerMessage.F : PeerMessage.E;
        MuSigSettlementDriver driver = new MuSigSettlementDriver();
        MuSigTrade trade = driver.newTrade(role, role.isBuyer ? BUYER_INITIATED_PAYMENT : DEPOSIT_TX_CONFIRMED);
        MuSigProtocol protocol = driver.protocol(role, trade);
        driver.failDaemonCallOf(type, MusigdTestFailures.permanent());
        TradeMessage first = driver.peerMessage(type, trade, "first");
        protocol.handle(first);
        MuSigDaemonProblem alert = trade.findDaemonProblem().orElseThrow();
        assertThat(alert.getDecision()).isEqualTo(MuSigStepDecision.ALERT);

        driver.failDaemonCallOf(type, MusigdTestFailures.retryable());
        protocol.handle(driver.peerMessage(type, trade, "copy", true));

        assertThat(trade.getEventQueue()).containsExactly(first);
        assertThat(trade.findDaemonProblem()).contains(alert);
        verify(driver.tradeService, times(1)).onStepKept(eq(trade), any());
    }

    // The same for a copy whose call may have applied: the record describes the first one only
    @ParameterizedTest(name = "{0}")
    @EnumSource(Role.class)
    void aCopyWhichMayHaveAppliedIsDroppedBesideAnAlertedMessage(Role role) throws Exception {
        PeerMessage type = role.isBuyer ? PeerMessage.F : PeerMessage.E;
        MuSigSettlementDriver driver = new MuSigSettlementDriver();
        MuSigTrade trade = driver.newTrade(role, role.isBuyer ? BUYER_INITIATED_PAYMENT : DEPOSIT_TX_CONFIRMED);
        MuSigProtocol protocol = driver.protocol(role, trade);
        driver.failDaemonCallOf(type, MusigdTestFailures.permanent());
        TradeMessage first = driver.peerMessage(type, trade, "first");
        protocol.handle(first);
        MuSigDaemonProblem alert = trade.findDaemonProblem().orElseThrow();

        driver.failDaemonCallOf(type, MusigdTestFailures.maybeApplied());
        protocol.handle(driver.peerMessage(type, trade, "copy", true));

        assertThat(trade.getEventQueue()).containsExactly(first);
        assertThat(trade.findDaemonProblem()).contains(alert);
        verify(driver.tradeService, times(1)).onStepKept(eq(trade), any());
        verify(driver.tradeService, never()).requestTradeStatusCheck(any());
    }

    // A refused message is dropped for its own reason, and the kept one stays as it is. Characterization: the bound
    // would drop the copy too, so this does not pin which of both comes first
    @ParameterizedTest(name = "{0}")
    @EnumSource(value = Role.class, names = {"SELLER_AS_MAKER", "SELLER_AS_TAKER"})
    void aRefusedCopyIsDroppedAndLeavesTheKeptMessage(Role role) throws Exception {
        MuSigSettlementDriver driver = new MuSigSettlementDriver();
        MuSigTrade trade = driver.newTrade(role, DEPOSIT_TX_CONFIRMED);
        MuSigProtocol protocol = driver.protocol(role, trade);
        driver.failDaemonCallOf(PeerMessage.E, MusigdTestFailures.retryable());
        TradeMessage first = driver.peerMessage(PeerMessage.E, trade, "first");
        protocol.handle(first);
        MuSigDaemonProblem recordOfTheFirst = trade.findDaemonProblem().orElseThrow();

        protocol.handle(messageEOfAnotherSender(trade));

        assertThat(trade.getEventQueue()).containsExactly(first);
        assertThat(trade.findDaemonProblem()).contains(recordOfTheFirst);
        verify(driver.tradeService, times(1)).onStepKept(eq(trade), any());
        assertThat(driver.daemonRequests(PeerMessage.E.daemonCall)).hasSize(1);
    }

    // Also when it is queued itself: the refusal removes it
    @ParameterizedTest(name = "{0}")
    @EnumSource(value = Role.class, names = {"SELLER_AS_MAKER", "SELLER_AS_TAKER"})
    void aQueuedMessageWhichIsRefusedAtItsRunLeavesTheQueue(Role role) throws Exception {
        MuSigSettlementDriver driver = new MuSigSettlementDriver();
        MuSigTrade trade = driver.newTrade(role, DEPOSIT_TX_CONFIRMED);
        MuSigTrade restored = MuSigTrade.fromProto(trade.toProto(false).toBuilder()
                .addQueuedTradeMessages(messageEOfAnotherSender(trade).toValueProto(false))
                .build());
        MuSigProtocol protocol = driver.protocol(role, restored);

        protocol.continueTrade();

        assertThat(restored.getEventQueue()).isEmpty();
        assertThat(restored.findDaemonProblem()).isEmpty();
        assertThat(driver.daemonCalls()).isEmpty();
    }

    // The bound holds for local events as well. Two events of a local type are equal, so the queue holds one of them
    // without the bound. The peer's report at the marker is the one with content
    @Test
    void thePeersReportAtTheMarkerIsTheOnlyLocalEventWithContent() {
        Set<Class<? extends Event>> localTypes = TradeProtocolTables.muSig().stream()
                .flatMap(table -> table.eventTypes().stream())
                .filter(type -> !TradeMessage.class.isAssignableFrom(type) && type != FsmErrorEvent.class)
                .collect(Collectors.toSet());

        assertThat(localTypes).filteredOn(type -> !areInstancesEqual(type))
                .containsExactly(MuSigPeerErrorReportAfterMarkerEvent.class);
    }

    // Its handler fails at most once today: a report which is recorded makes a later one a no-op. The failure is forced
    @ParameterizedTest(name = "{0}")
    @EnumSource(Role.class)
    void aFurtherReportOfThePeerAtTheMarkerIsNotKept(Role role) throws Exception {
        MuSigSettlementDriver driver = new MuSigSettlementDriver();
        MuSigTrade trade = spy(driver.newTrade(role, role.isTaker
                ? TAKER_CREATED_NONCE_SHARES_AND_PARTIAL_SIGNATURES
                : MAKER_INITIALIZED_TRADE_AND_CREATED_NONCE_SHARES));
        trade.markDepositSigningStarted(1);
        doThrow(new IllegalStateException("local failure")).when(trade).setPeersErrorData(any(), any(), any());
        MuSigProtocol protocol = driver.protocol(role, trade);

        protocol.handle(reportOfThePeer(trade, "first"));
        Set<Event> queueAfterTheFirst = Set.copyOf(trade.getEventQueue());
        protocol.handle(reportOfThePeer(trade, "second"));

        assertThat(queueAfterTheFirst).hasSize(1);
        assertThat(trade.getEventQueue()).isEqualTo(queueAfterTheFirst);
        assertThat(trade.findDaemonProblem()).map(MuSigDaemonProblem::getAttempts).contains(1);
        verify(driver.tradeService, times(1)).onStepKept(eq(trade), any());
    }

    private static boolean areInstancesEqual(Class<? extends Event> type) {
        return Arrays.stream(type.getDeclaredConstructors())
                .filter(constructor -> constructor.getParameterCount() == 0)
                .anyMatch(constructor -> {
                    try {
                        return constructor.newInstance().equals(constructor.newInstance());
                    } catch (ReflectiveOperationException e) {
                        throw new IllegalStateException(e);
                    }
                });
    }

    private static MuSigReportErrorMessage reportOfThePeer(MuSigTrade trade, String id) {
        return new MuSigReportErrorMessage(id, trade.getId(), MuSigProtocol.VERSION, trade.getPeer().getNetworkId(),
                trade.getMyself().getNetworkId(), "peer error", "stack trace", TradeProtocolFailure.UNKNOWN);
    }

    private static Stream<Arguments> rolesOnTheWarningPath() {
        return Arrays.stream(Role.values()).flatMap(role ->
                Stream.of(MuSigTradeState.OWN_WARNING_TX_POSTED, MuSigTradeState.PEERS_WARNING_TX_SEEN)
                        .map(state -> Arguments.of(role, state)));
    }

    private static StatusRuntimeException refusedKeyShare() {
        return MusigdTestFailures.failure(Status.Code.INVALID_ARGUMENT, Reason.REASON_INVALID_PEER_DATA,
                Outcome.OUTCOME_NOT_APPLIED_PERMANENT);
    }

    // The sender is the receiver itself, which is no peer of the trade
    private static TradeMessage messageEOfAnotherSender(MuSigTrade trade) {
        NetworkId myself = trade.getMyself().getNetworkId();
        return new PaymentInitiatedMessage_E("foreign", trade.getId(), MuSigProtocol.VERSION, myself, myself,
                MuSigTestKeys.scalar(2));
    }
}

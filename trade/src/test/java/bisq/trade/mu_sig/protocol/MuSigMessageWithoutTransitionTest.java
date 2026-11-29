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

import bisq.account.accounts.AccountPayload;
import bisq.common.data.ByteArray;
import bisq.common.fsm.Event;
import bisq.common.mu_sig.MusigdOutcome;
import bisq.common.mu_sig.MusigdReason;
import bisq.contract.ContractService;
import bisq.network.identity.NetworkId;
import bisq.security.SecurityService;
import bisq.security.keys.KeyGeneration;
import bisq.trade.exceptions.TradeProtocolFailure;
import bisq.trade.mu_sig.MuSigDaemonProblem;
import bisq.trade.mu_sig.MuSigStepDecision;
import bisq.trade.mu_sig.MuSigTestKeys;
import bisq.trade.mu_sig.MuSigTestPsbts;
import bisq.trade.mu_sig.MuSigTestTrades;
import bisq.trade.mu_sig.MuSigTrade;
import bisq.trade.mu_sig.MusigdTestFailures;
import bisq.trade.mu_sig.events.buyer.PaymentInitiatedEvent;
import bisq.trade.mu_sig.events.mediation.MediationResultAcceptedEvent;
import bisq.trade.mu_sig.events.seller.PaymentReceiptConfirmedEvent;
import bisq.trade.mu_sig.messages.grpc.NonceSharesMessage;
import bisq.trade.mu_sig.messages.grpc.PubKeySharesResponse;
import bisq.trade.mu_sig.messages.network.CooperativeClosureMessage_G;
import bisq.trade.mu_sig.messages.network.MuSigCustomPayoutPsbtMessage;
import bisq.trade.mu_sig.messages.network.MuSigMediationResultRejectionMessage;
import bisq.trade.mu_sig.messages.network.MuSigReportErrorMessage;
import bisq.trade.mu_sig.messages.network.PaymentInitiatedMessage_E;
import bisq.trade.mu_sig.messages.network.PaymentReceivedMessage_F;
import bisq.trade.mu_sig.messages.network.SendAccountPayloadAndDepositTxMessage;
import bisq.trade.mu_sig.messages.network.SendAccountPayloadMessage;
import bisq.trade.mu_sig.messages.network.SetupTradeMessage_A;
import bisq.trade.mu_sig.messages.network.SetupTradeMessage_B;
import bisq.trade.mu_sig.messages.network.SetupTradeMessage_C;
import bisq.trade.mu_sig.messages.network.SetupTradeMessage_D;
import bisq.trade.mu_sig.messages.network.mu_sig_data.NonceShares;
import bisq.trade.mu_sig.messages.network.mu_sig_data.PartialSignatures;
import bisq.trade.mu_sig.messages.network.mu_sig_data.PubKeyShares;
import bisq.trade.mu_sig.protocol.MuSigSettlementDriver.PeerMessage;
import bisq.trade.mu_sig.protocol.MuSigSettlementDriver.Role;
import bisq.trade.protocol.TradeProtocolTables;
import bisq.trade.protocol.messages.TradeMessage;
import com.google.protobuf.ByteString;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;

import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static bisq.trade.mu_sig.protocol.MuSigTradeState.BUYER_INITIATED_PAYMENT;
import static bisq.trade.mu_sig.protocol.MuSigTradeState.DEPOSIT_TX_CONFIRMED;
import static bisq.trade.mu_sig.protocol.MuSigTradeState.FAILED;
import static bisq.trade.mu_sig.protocol.MuSigTradeState.MAKER_INITIALIZED_TRADE_AND_CREATED_NONCE_SHARES;
import static bisq.trade.mu_sig.protocol.MuSigTradeState.OWN_REDIRECT_CLOSED_TRADE;
import static bisq.trade.mu_sig.protocol.MuSigTradeState.TAKER_CREATED_NONCE_SHARES_AND_PARTIAL_SIGNATURES;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

/**
 * queued-trade-messages.md rule 9: a committed MuSig trade drops a peer message whose type no state of its role takes,
 * before the state machine. The types are read from the transition tables, so a type which a later table adds is
 * covered, and one which needs a test message fails here until it has one.
 */
class MuSigMessageWithoutTransitionTest {
    private static final MuSigDaemonProblem ACCEPTANCE_IN_DOUBT = new MuSigDaemonProblem(
            MediationResultAcceptedEvent.class.getSimpleName(), MusigdReason.STORE_FAILURE, MusigdOutcome.MAYBE_APPLIED,
            MuSigStepDecision.RECONCILE, 1, 1_000, 1_000, Optional.empty());

    // Each role with each peer message type of the four tables
    static Stream<Arguments> rolesAndTypes() {
        return Arrays.stream(Role.values()).flatMap(role -> peerMessageTypes().stream()
                .sorted(Comparator.comparing(Class::getSimpleName))
                .map(type -> Arguments.of(role, type)));
    }

    static Stream<Arguments> rolesAndTypesWithoutTransition() {
        return rolesAndTypes().filter(arguments -> !hasTransition((Role) arguments.get()[0], typeOf(arguments)));
    }

    // Without the error report, which every open state takes
    static Stream<Arguments> rolesAndTypesWhichWaitInAState() {
        return rolesAndTypes().filter(arguments -> hasTransition((Role) arguments.get()[0], typeOf(arguments))
                && typeOf(arguments) != MuSigReportErrorMessage.class);
    }

    private static Set<Class<? extends Event>> peerMessageTypes() {
        return TradeProtocolTables.muSig().stream()
                .flatMap(table -> table.eventTypes().stream())
                .filter(TradeMessage.class::isAssignableFrom)
                .collect(Collectors.toSet());
    }

    @SuppressWarnings("unchecked")
    private static Class<? extends Event> typeOf(Arguments arguments) {
        return (Class<? extends Event>) arguments.get()[1];
    }

    private static boolean hasTransition(Role role, Class<? extends Event> type) {
        return !role.table().sourcesOf(type).isEmpty();
    }

    // Each role has such types, so the cases below are never empty
    @Test
    void everyRoleHasTypesWhichNoStateTakes() {
        assertThat(rolesAndTypesWithoutTransition().map(arguments -> arguments.get()[0]).distinct())
                .containsExactlyInAnyOrder((Object[]) Role.values());
    }

    @ParameterizedTest(name = "{0}, {1}")
    @MethodSource("rolesAndTypesWithoutTransition")
    void aCommittedTradeDropsTheMessageInEveryOpenState(Role role, Class<? extends Event> type) throws Exception {
        for (MuSigTradeState state : committedStates(role)) {
            MuSigSettlementDriver driver = new MuSigSettlementDriver();
            MuSigTrade trade = newTrade(driver, role, state);
            trade.setDaemonProblem(ACCEPTANCE_IN_DOUBT);
            MuSigProtocol protocol = driver.protocol(role, trade);

            protocol.handle(message(type, trade, "message"));

            assertThat(trade.getTradeState()).as(state.name()).isEqualTo(state);
            assertThat(trade.getEventQueue()).as(state.name()).isEmpty();
            assertThat(trade.findDaemonProblem()).as(state.name()).contains(ACCEPTANCE_IN_DOUBT);
            verifyNothingHappened(driver);
        }
    }

    // The daemon calls of a kept step run outside of the monitor, so the message can arrive during them. The queue and
    // the record are read during the call: a step which changed the state would remove a queued copy at its end
    @ParameterizedTest(name = "{0}, {1}")
    @MethodSource("rolesAndTypesWithoutTransition")
    void aMessageDuringTheDaemonCallOfAKeptStepLeavesTheStepAlone(Role role, Class<? extends Event> type)
            throws Exception {
        PeerMessage keptType = role.isBuyer ? PeerMessage.F : PeerMessage.E;
        MuSigTradeState state = role.isBuyer ? BUYER_INITIATED_PAYMENT : DEPOSIT_TX_CONFIRMED;
        MuSigSettlementDriver driver = new MuSigSettlementDriver();
        MuSigTrade trade = newTrade(driver, role, state);
        MuSigProtocol protocol = driver.protocol(role, trade);
        driver.failDaemonCallOf(keptType, MusigdTestFailures.retryable());
        TradeMessage kept = driver.peerMessage(keptType, trade, "kept");
        protocol.handle(kept);
        MuSigDaemonProblem record = trade.findDaemonProblem().orElseThrow();
        AtomicReference<Set<Event>> queueDuringTheCall = new AtomicReference<>();
        AtomicReference<Optional<MuSigDaemonProblem>> recordDuringTheCall = new AtomicReference<>();
        driver.failDaemonCallOf(keptType, () -> {
            protocol.handle(message(type, trade, "message"));
            queueDuringTheCall.set(Set.copyOf(trade.getEventQueue()));
            recordDuringTheCall.set(trade.findDaemonProblem());
        }, MusigdTestFailures.retryable());

        protocol.continueTrade();

        assertThat(queueDuringTheCall.get()).containsExactly(kept);
        assertThat(recordDuringTheCall.get()).contains(record);
        assertThat(trade.getEventQueue()).containsExactly(kept);
        assertThat(trade.findDaemonProblem()).hasValueSatisfying(problem -> {
            assertThat(problem.getStep()).isEqualTo(keptType.type.getSimpleName());
            assertThat(problem.getDecision()).isEqualTo(MuSigStepDecision.RETRY);
            assertThat(problem.getAttempts()).isEqualTo(2);
        });
        assertThat(trade.getTradeState()).isEqualTo(state);
        verify(driver.tradeService, times(2)).onStepKept(eq(trade), any());
        verify(driver.tradeService, never()).cancelKeptStep(any());
        assertThat(driver.daemonRequests(keptType.daemonCall)).hasSize(2);
    }

    // The write-ahead marker commits the trade before its state shows it. Before the marker no deposit signature
    // exists, and the message still ends the setup
    @ParameterizedTest(name = "{0}, {1}")
    @MethodSource("rolesAndTypesWithoutTransition")
    void theMessageFailsASetupBeforeTheMarkerAndIsDroppedFromTheMarkerOn(Role role, Class<? extends Event> type)
            throws Exception {
        MuSigTradeState state = stateOfTheMarker(role);
        MuSigSettlementDriver driver = new MuSigSettlementDriver();
        MuSigTrade withMarker = newTrade(driver, role, state);
        withMarker.markDepositSigningStarted(1);
        driver.protocol(role, withMarker).handle(message(type, withMarker, "message"));

        assertThat(withMarker.getTradeState()).isEqualTo(state);
        assertThat(withMarker.getEventQueue()).isEmpty();
        assertThat(withMarker.findDaemonProblem()).isEmpty();
        verifyNothingHappened(driver);

        MuSigTrade withoutMarker = newTrade(driver, role, state);
        driver.protocol(role, withoutMarker).handle(message(type, withoutMarker, "message"));

        assertThat(withoutMarker.getTradeState()).isEqualTo(FAILED);
        assertThat(driver.observe(withoutMarker).sentMessages()).hasSize(1);
    }

    // A message which another state of the role takes is never dropped: it waits for that state
    @ParameterizedTest(name = "{0}, {1}")
    @MethodSource("rolesAndTypesWhichWaitInAState")
    void aMessageWhichAnotherStateOfTheRoleTakesWaits(Role role, Class<? extends Event> type) throws Exception {
        List<MuSigTradeState> states = committedStates(role).stream()
                .filter(candidate -> !role.table().hasTransitionFrom(candidate, type))
                .toList();
        assertThat(states).isNotEmpty();
        for (MuSigTradeState state : states) {
            MuSigSettlementDriver driver = new MuSigSettlementDriver();
            // Without the processed event types of the way to the state, which drop a copy
            MuSigTrade trade = MuSigProtocolTest.copyTradeWithState(
                    MuSigProtocolTest.createTrade(role.isBuyer, role.isTaker), state);
            TradeMessage message = message(type, trade, "early");

            driver.protocol(role, trade).handle(message);

            assertThat(trade.getEventQueue()).as(state.name()).containsExactly(message);
            assertThat(trade.getTradeState()).as(state.name()).isEqualTo(state);
            assertThat(trade.findDaemonProblem()).as(state.name()).isEmpty();
        }
    }

    // A store of an earlier build can hold copies of such a message. The next run of the queue removes them all, with
    // one write, and leaves the kept step alone
    @ParameterizedTest(name = "{0}, {1}")
    @MethodSource("rolesAndTypesWithoutTransition")
    void theNextRunOfTheQueueRemovesStoredCopies(Role role, Class<? extends Event> type) throws Exception {
        MuSigSettlementDriver driver = new MuSigSettlementDriver();
        MuSigTrade trade = newTrade(driver, role, DEPOSIT_TX_CONFIRMED);
        trade.setDaemonProblem(ACCEPTANCE_IN_DOUBT);
        MuSigTrade restored = restoreWithQueued(trade, message(type, trade, "copy-1"), message(type, trade, "copy-2"),
                message(type, trade, "copy-3"));
        assertThat(restored.getEventQueue()).hasSize(3);
        MuSigProtocol protocol = driver.protocol(role, restored);

        protocol.continueTrade();

        assertThat(restored.getEventQueue()).isEmpty();
        assertThat(restored.findDaemonProblem()).contains(ACCEPTANCE_IN_DOUBT);
        assertThat(restored.getTradeState()).isEqualTo(DEPOSIT_TX_CONFIRMED);
        verify(driver.tradeService, times(1)).persist();
        verify(driver.tradeService, never()).cancelKeptStep(any());
        verify(driver.tradeService, never()).onStepKept(any(), any());
    }

    // The same for a trade which is committed by its marker alone
    @ParameterizedTest(name = "{0}, {1}")
    @MethodSource("rolesAndTypesWithoutTransition")
    void theNextRunOfTheQueueAtTheMarkerRemovesStoredCopies(Role role, Class<? extends Event> type) throws Exception {
        MuSigTradeState state = stateOfTheMarker(role);
        MuSigSettlementDriver driver = new MuSigSettlementDriver();
        MuSigTrade trade = newTrade(driver, role, state);
        trade.markDepositSigningStarted(1);
        MuSigTrade restored = restoreWithQueued(trade, message(type, trade, "copy-1"), message(type, trade, "copy-2"));
        assertThat(restored.isCommitted()).isTrue();
        assertThat(restored.getEventQueue()).hasSize(2);
        MuSigProtocol protocol = driver.protocol(role, restored);

        protocol.continueTrade();

        assertThat(restored.getEventQueue()).isEmpty();
        assertThat(restored.getTradeState()).isEqualTo(state);
        assertThat(restored.findDaemonProblem()).isEmpty();
        verify(driver.tradeService, times(1)).persist();
        verify(driver.tradeService, never()).onStepKept(any(), any());
        assertThat(driver.daemonCalls()).isEmpty();
    }

    // Only the copies of the dropped type go: the early F of a buyer and the early G of a seller stay queued
    @ParameterizedTest(name = "{0}")
    @EnumSource(Role.class)
    void aQueuedMessageOfAnotherTypeStays(Role role) throws Exception {
        MuSigSettlementDriver driver = new MuSigSettlementDriver();
        MuSigTrade trade = newTrade(driver, role, DEPOSIT_TX_CONFIRMED);
        TradeMessage early = driver.peerMessage(role.isBuyer ? PeerMessage.F : PeerMessage.G, trade, "early");
        TradeMessage dropped = driver.peerMessage(role.isBuyer ? PeerMessage.E : PeerMessage.F, trade, "dropped");
        MuSigTrade restored = restoreWithQueued(trade, early, dropped);

        driver.protocol(role, restored).handle(driver.peerMessage(role.isBuyer ? PeerMessage.E : PeerMessage.F,
                restored, "copy"));

        assertThat(restored.getEventQueue()).containsExactly(early);
    }

    // An earlier build recorded the message as an alerted step. Nothing else ends that record: the message never
    // completes. So the drop ends it, with one write together with the queued copies
    @ParameterizedTest(name = "{0}, {1}")
    @MethodSource("rolesAndTypesWithoutTransition")
    void theDropEndsTheStoredRecordOfTheMessage(Role role, Class<? extends Event> type) throws Exception {
        MuSigSettlementDriver driver = new MuSigSettlementDriver();
        MuSigTrade trade = newTrade(driver, role, DEPOSIT_TX_CONFIRMED);
        trade.setDaemonProblem(alertOf(type));
        MuSigTrade restored = restoreWithQueued(trade, message(type, trade, "copy-1"), message(type, trade, "copy-2"));
        MuSigProtocol protocol = driver.protocol(role, restored);

        protocol.continueTrade();

        assertThat(restored.getEventQueue()).isEmpty();
        verify(driver.tradeService, times(1)).cancelKeptStep(restored);
        verify(driver.tradeService, times(1)).persist();
    }

    // The record alone is a change of the trade as well, which the drop writes
    @ParameterizedTest(name = "{0}, {1}")
    @MethodSource("rolesAndTypesWithoutTransition")
    void theDropEndsARecordOfTheMessageAlsoWithoutAQueuedCopy(Role role, Class<? extends Event> type)
            throws Exception {
        MuSigSettlementDriver driver = new MuSigSettlementDriver();
        MuSigTrade trade = newTrade(driver, role, DEPOSIT_TX_CONFIRMED);
        trade.setDaemonProblem(alertOf(type));

        driver.protocol(role, trade).handle(message(type, trade, "message"));

        verify(driver.tradeService, times(1)).cancelKeptStep(trade);
        verify(driver.tradeService, times(1)).persist();
        assertThat(trade.getEventQueue()).isEmpty();
    }

    // A final trade takes no message at all, so the drop does not act for it
    @ParameterizedTest(name = "{0}, {1}")
    @MethodSource("rolesAndTypesWithoutTransition")
    void aFinalTradeIsLeftAlone(Role role, Class<? extends Event> type) throws Exception {
        MuSigSettlementDriver driver = new MuSigSettlementDriver();
        MuSigTrade trade = MuSigProtocolTest.copyTradeWithState(
                MuSigProtocolTest.createTrade(role.isBuyer, role.isTaker), OWN_REDIRECT_CLOSED_TRADE);
        // A closed trade keeps its marker, so it still counts as committed
        trade.markDepositSigningStarted(1);
        assertThat(trade.isCommitted()).isTrue();
        trade.setDaemonProblem(alertOf(type));

        driver.protocol(role, trade).handle(message(type, trade, "message"));

        verify(driver.tradeService, never()).cancelKeptStep(any());
        verify(driver.tradeService, never()).onStepKept(any(), any());
        assertThat(trade.getTradeState()).isEqualTo(OWN_REDIRECT_CLOSED_TRADE);
        assertThat(trade.getEventQueue()).isEmpty();
        assertThat(driver.daemonCalls()).isEmpty();
    }

    private static MuSigDaemonProblem alertOf(Class<? extends Event> type) {
        return new MuSigDaemonProblem(type.getSimpleName(), MusigdReason.UNKNOWN, MusigdOutcome.MAYBE_APPLIED,
                MuSigStepDecision.ALERT, 4, 1_000, 1_000, Optional.empty());
    }

    // The trade service removed the trade, so a late message must not write to it
    @ParameterizedTest(name = "{0}")
    @EnumSource(Role.class)
    void aRetiredProtocolChangesNothing(Role role) throws Exception {
        MuSigSettlementDriver driver = new MuSigSettlementDriver();
        MuSigTrade trade = newTrade(driver, role, DEPOSIT_TX_CONFIRMED);
        TradeMessage stored = driver.peerMessage(role.isBuyer ? PeerMessage.E : PeerMessage.F, trade, "stored");
        MuSigTrade restored = restoreWithQueued(trade, stored);
        MuSigProtocol protocol = driver.protocol(role, restored);
        protocol.retire();

        protocol.handle(driver.peerMessage(role.isBuyer ? PeerMessage.E : PeerMessage.F, restored, "late"));

        assertThat(restored.getEventQueue()).containsExactly(stored);
        verifyNothingHappened(driver);
    }

    // The retired protocol stops a message without a daemon step as well, before its handler would apply it at once:
    // the late account data of the peer at the confirmation of each role, and the taker's deposit message at the maker
    @ParameterizedTest(name = "{0}, {1}")
    @MethodSource("messagesWithoutADaemonStep")
    void aRetiredProtocolTakesNoMessageWithoutADaemonStep(Role role, MuSigTradeState state) throws Exception {
        MuSigSettlementDriver driver = new MuSigSettlementDriver();
        MuSigTrade trade = newTrade(driver, role, state);
        Class<? extends TradeMessage> type = role.isTaker
                ? SendAccountPayloadMessage.class
                : SendAccountPayloadAndDepositTxMessage.class;
        assertThat(role.table().sourcesOf(type)).contains(state);
        MuSigProtocol protocol = driver.protocol(role, trade);
        protocol.retire();

        protocol.handle(message(type, trade, "late"));

        assertThat(trade.getTradeState()).isEqualTo(state);
        assertThat(trade.getEventQueue()).isEmpty();
        verifyNothingHappened(driver);
    }

    private static Stream<Arguments> messagesWithoutADaemonStep() {
        return Stream.concat(
                Arrays.stream(Role.values()).map(role -> Arguments.of(role, DEPOSIT_TX_CONFIRMED)),
                Stream.of(Role.BUYER_AS_MAKER, Role.SELLER_AS_MAKER).map(role -> Arguments.of(role,
                        MuSigTradeState.MAKER_CREATED_PARTIAL_SIGNATURES_AND_SIGNED_DEPOSIT_TX)));
    }

    // A local event without a transition is a fault of this node, so it stays visible
    @ParameterizedTest(name = "{0}")
    @EnumSource(Role.class)
    void aLocalEventWithoutATransitionStillRaisesTheAlert(Role role) throws Exception {
        MuSigSettlementDriver driver = new MuSigSettlementDriver();
        MuSigTrade trade = newTrade(driver, role, DEPOSIT_TX_CONFIRMED);
        Event event = role.isBuyer ? new PaymentReceiptConfirmedEvent() : new PaymentInitiatedEvent();
        assertThat(role.table().sourcesOf(event.getClass())).isEmpty();

        driver.protocol(role, trade).handle(event);

        assertThat(trade.findDaemonProblem()).hasValueSatisfying(problem -> {
            assertThat(problem.getStep()).isEqualTo(event.getClass().getSimpleName());
            assertThat(problem.getDecision()).isEqualTo(MuSigStepDecision.ALERT);
        });
        verify(driver.tradeService).onStepKept(eq(trade), any());
    }

    // The peer's error report at the marker is routed to a local event, which the role takes
    @ParameterizedTest(name = "{0}")
    @EnumSource(Role.class)
    void theErrorReportOfThePeerAtTheMarkerStillReachesItsHandler(Role role) throws Exception {
        MuSigSettlementDriver driver = new MuSigSettlementDriver();
        MuSigTrade trade = newTrade(driver, role, stateOfTheMarker(role));
        trade.markDepositSigningStarted(1);

        driver.protocol(role, trade).handle(message(MuSigReportErrorMessage.class, trade, "report"));

        assertThat(trade.getPeersErrorMessage()).isEqualTo("peer error");
        assertThat(trade.getTradeState()).isEqualTo(stateOfTheMarker(role));
        assertThat(trade.getEventQueue()).isEmpty();
    }

    // As the trade service creates it, before its protocol
    private static MuSigTrade newTrade(MuSigSettlementDriver driver, Role role, MuSigTradeState state)
            throws Exception {
        MuSigTrade trade = driver.newTrade(role, state);
        trade.setProtocolVersion(MuSigProtocol.VERSION);
        return trade;
    }

    private static void verifyNothingHappened(MuSigSettlementDriver driver) {
        verify(driver.tradeService, never()).persist();
        verify(driver.tradeService, never()).cancelKeptStep(any());
        verify(driver.tradeService, never()).onStepKept(any(), any());
        assertThat(driver.daemonCalls()).isEmpty();
    }

    private static List<MuSigTradeState> committedStates(Role role) {
        return role.table().openStatesReachableFrom(MuSigTradeState.INIT).stream()
                .map(MuSigTradeState.class::cast)
                .filter(MuSigTradeState::isPastCommitPoint)
                .sorted()
                .toList();
    }

    private static MuSigTradeState stateOfTheMarker(Role role) {
        return role.isTaker
                ? TAKER_CREATED_NONCE_SHARES_AND_PARTIAL_SIGNATURES
                : MAKER_INITIALIZED_TRADE_AND_CREATED_NONCE_SHARES;
    }

    private static MuSigTrade restoreWithQueued(MuSigTrade trade, TradeMessage... queued) throws Exception {
        bisq.trade.protobuf.Trade.Builder stored = trade.toProto(false).toBuilder();
        for (TradeMessage message : queued) {
            stored.addQueuedTradeMessages(message.toValueProto(false));
        }
        return MuSigTrade.fromProto(stored.build());
    }

    private static TradeMessage message(Class<? extends Event> type, MuSigTrade trade, String id) throws Exception {
        NetworkId sender = trade.getPeer().getNetworkId();
        NetworkId receiver = trade.getMyself().getNetworkId();
        String tradeId = trade.getId();
        ByteString scalar = ByteString.copyFrom(MuSigTestKeys.scalar(1));
        PartialSignatures partialSignatures = PartialSignatures.fromProto(
                bisq.trade.protobuf.PartialSignatures.newBuilder()
                        .setPeersWarningTxBuyerInputPartialSignature(scalar)
                        .setPeersWarningTxSellerInputPartialSignature(scalar)
                        .setPeersRedirectTxInputPartialSignature(scalar)
                        .setPeersClaimTxInputPartialSignature(scalar)
                        .build());
        NonceShares nonceShares = NonceShares.from(NonceSharesMessage.fromProto(
                MuSigMakerSetupPathTest.nonceSharesMessage()));
        PubKeyShares pubKeyShares = PubKeyShares.from(PubKeySharesResponse.fromProto(
                MuSigMakerSetupPathTest.makersPubKeySharesResponse()));
        ContractService contractService = new ContractService(mock(SecurityService.class));
        if (type == SetupTradeMessage_A.class) {
            return new SetupTradeMessage_A(id, tradeId, MuSigProtocol.VERSION, sender, receiver, trade.getContract(),
                    contractService.signContract(trade.getContract(), KeyGeneration.generateDefaultEcKeyPair()),
                    pubKeyShares, Optional.empty(), Optional.empty());
        }
        if (type == SetupTradeMessage_B.class) {
            return new SetupTradeMessage_B(id, tradeId, MuSigProtocol.VERSION, sender, receiver, trade.getContract(),
                    contractService.signContract(trade.getContract(), KeyGeneration.generateDefaultEcKeyPair()),
                    pubKeyShares, nonceShares, Optional.empty(), Optional.empty());
        }
        if (type == SetupTradeMessage_C.class) {
            return new SetupTradeMessage_C(id, tradeId, MuSigProtocol.VERSION, sender, receiver, nonceShares,
                    partialSignatures);
        }
        if (type == SetupTradeMessage_D.class) {
            return new SetupTradeMessage_D(id, tradeId, MuSigProtocol.VERSION, sender, receiver, partialSignatures,
                    MuSigTestPsbts.psbt());
        }
        if (type == SendAccountPayloadAndDepositTxMessage.class) {
            return new SendAccountPayloadAndDepositTxMessage(id, tradeId, MuSigProtocol.VERSION, sender, receiver,
                    new ByteArray(new byte[]{1}),
                    AccountPayload.fromProto(MuSigTestTrades.TAKERS_ACCOUNT.toProto(false)));
        }
        if (type == SendAccountPayloadMessage.class) {
            return new SendAccountPayloadMessage(id, tradeId, MuSigProtocol.VERSION, sender, receiver,
                    AccountPayload.fromProto(MuSigTestTrades.MAKERS_ACCOUNT.toProto(false)));
        }
        if (type == PaymentInitiatedMessage_E.class) {
            return new MuSigSettlementDriver().peerMessage(PeerMessage.E, trade, id);
        }
        if (type == PaymentReceivedMessage_F.class) {
            return new MuSigSettlementDriver().peerMessage(PeerMessage.F, trade, id);
        }
        if (type == CooperativeClosureMessage_G.class) {
            return new MuSigSettlementDriver().peerMessage(PeerMessage.G, trade, id);
        }
        if (type == MuSigCustomPayoutPsbtMessage.class) {
            return new MuSigCustomPayoutPsbtMessage(id, tradeId, MuSigProtocol.VERSION, sender, receiver, new byte[20],
                    MuSigTestPsbts.TX_ID, MuSigTestPsbts.psbt());
        }
        if (type == MuSigMediationResultRejectionMessage.class) {
            return new MuSigMediationResultRejectionMessage(id, tradeId, MuSigProtocol.VERSION, sender, receiver,
                    new byte[20]);
        }
        if (type == MuSigReportErrorMessage.class) {
            return new MuSigReportErrorMessage(id, tradeId, MuSigProtocol.VERSION, sender, receiver, "peer error",
                    "stack trace", TradeProtocolFailure.UNKNOWN);
        }
        throw new IllegalArgumentException("No test message for the type " + type.getSimpleName() + "; add one here");
    }
}

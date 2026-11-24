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

import bisq.common.data.ByteArray;
import bisq.common.fsm.Event;
import bisq.common.fsm.State;
import bisq.common.fsm.Transition;
import bisq.common.proto.UnresolvableProtobufException;
import bisq.musigd.protobuf.Outcome;
import bisq.musigd.protobuf.Reason;
import bisq.network.NetworkService;
import bisq.network.SendMessageResult;
import bisq.offer.Direction;
import bisq.support.mediation.MediationPayoutDistributionType;
import bisq.support.mediation.MediationResultReason;
import bisq.support.mediation.mu_sig.MuSigMediationResult;
import bisq.trade.MuSigDisputeState;
import bisq.trade.ServiceProvider;
import bisq.trade.mu_sig.MuSigTestKeys;
import bisq.trade.mu_sig.MuSigTestPsbts;
import bisq.trade.mu_sig.MuSigTestTrades;
import bisq.trade.mu_sig.MuSigTrade;
import bisq.trade.mu_sig.MuSigTradeService;
import bisq.trade.mu_sig.MusigdTestFailures;
import bisq.trade.mu_sig.messages.network.mu_sig_data.SwapTxSignature;
import bisq.trade.mu_sig.messages.network.CooperativeClosureMessage_G;
import bisq.trade.mu_sig.messages.network.MuSigCustomPayoutPsbtMessage;
import bisq.trade.mu_sig.messages.network.MuSigMediationResultRejectionMessage;
import bisq.trade.mu_sig.messages.network.PaymentReceivedMessage_F;
import bisq.trade.mu_sig.messages.network.SendAccountPayloadAndDepositTxMessage;
import bisq.trade.mu_sig.messages.network.SendAccountPayloadMessage;
import bisq.trade.protobuf.CloseTradeRequest;
import bisq.trade.protobuf.GetTradeStatusRequest;
import bisq.trade.protobuf.MusigGrpc;
import bisq.trade.protobuf.TradeStatus;
import bisq.trade.protocol.TradeProtocolTables;
import bisq.trade.protocol.messages.TradeMessage;
import com.google.protobuf.ByteString;
import io.grpc.Status;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.function.BiFunction;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * The event queue holds one event of each type, also of a peer message type with an internal transition, which records
 * no processed type (queued-trade-messages.md rule 6). Without that bound the trade peer could grow the persisted and
 * replayed queue with copies of such a message. The types are read from the transition tables: every peer message type
 * with an internal transition and no transition from the initial state. Each case runs for every such type of every
 * role, so a type which a later protocol adds is covered.
 */
class MuSigQueuedEventBoundTest {
    private static final int COPIES = 50;

    private MusigGrpc.MusigBlockingStub blockingStub;
    private ServiceProvider serviceProvider;

    @BeforeEach
    void setUp() {
        MuSigTradeService tradeService = mock(MuSigTradeService.class);
        blockingStub = mock(MusigGrpc.MusigBlockingStub.class);
        serviceProvider = mock(ServiceProvider.class, RETURNS_DEEP_STUBS);
        NetworkService networkService = mock(NetworkService.class);
        when(serviceProvider.getMuSigTradeService()).thenReturn(tradeService);
        when(serviceProvider.getNetworkService()).thenReturn(networkService);
        when(tradeService.getMusigBlockingStub()).thenReturn(blockingStub);
        when(networkService.confidentialSend(any(), any(), any()))
                .thenReturn(CompletableFuture.completedFuture(new SendMessageResult()));
        // A late F or G on the Warning path hands its key share to a daemon which refuses the close (warning-path.md)
        when(blockingStub.closeTrade(any(CloseTradeRequest.class))).thenThrow(MusigdTestFailures.failure(
                Status.Code.FAILED_PRECONDITION, Reason.REASON_ILLEGAL_STATE, Outcome.OUTCOME_NOT_APPLIED_PERMANENT));
    }

    // The daemon is in the Warning state of the trade, so that it refuses the close of a late F or G as expected
    private void stubDaemonInTheWarningStateOf(Case testCase) {
        boolean isBuyer = testCase.role().makersDirection().isBuy() == testCase.role().isMaker();
        boolean isOwnWarning = testCase.firstStateWithTransition() == MuSigTradeState.OWN_WARNING_TX_POSTED;
        String daemonState = isBuyer == isOwnWarning ? "BuyersWarning" : "SellersWarning";
        when(blockingStub.getTradeStatus(any(GetTradeStatusRequest.class)))
                .thenReturn(TradeStatus.newBuilder().setStatus("live").setState(daemonState).build());
    }

    record Role(String name, Direction makersDirection, boolean isMaker,
                BiFunction<ServiceProvider, MuSigTrade, MuSigProtocol> factory) {
        @Override
        public String toString() {
            return name;
        }
    }

    record Case(Role role, Class<? extends TradeMessage> type, MuSigTradeState firstStateWithTransition) {
        @Override
        public String toString() {
            return role + ", " + type.getSimpleName() + " from " + firstStateWithTransition.name();
        }
    }

    static List<Role> roles() {
        return List.of(
                new Role("buyer as maker", Direction.BUY, true, MuSigBuyerAsMakerProtocol::new),
                new Role("buyer as taker", Direction.SELL, false, MuSigBuyerAsTakerProtocol::new),
                new Role("seller as maker", Direction.SELL, true, MuSigSellerAsMakerProtocol::new),
                new Role("seller as taker", Direction.BUY, false, MuSigSellerAsTakerProtocol::new));
    }

    static Stream<Arguments> cases() {
        return casesOf(mock(ServiceProvider.class, RETURNS_DEEP_STUBS)).stream().map(Arguments::of);
    }

    @SuppressWarnings("unchecked")
    private static List<Case> casesOf(ServiceProvider serviceProvider) {
        List<Case> cases = new ArrayList<>();
        for (Role role : roles()) {
            MuSigTrade trade = newTrade(role);
            TradeProtocolTables.Table table = new TradeProtocolTables.Table(role.name(),
                    role.factory().apply(serviceProvider, trade).getTransitions(), List.of(MuSigTradeState.values()));
            State initialState = trade.getState();
            table.transitions().stream()
                    .filter(Transition::isInternal)
                    .map(Transition::getEventClass)
                    .filter(TradeMessage.class::isAssignableFrom)
                    .distinct()
                    .filter(type -> !table.hasTransitionFrom(initialState, type))
                    .forEach(type -> cases.add(new Case(role, (Class<? extends TradeMessage>) type,
                            firstStateWithInternalTransition(table, type))));
        }
        return cases;
    }

    // The earliest state in which the protocol applies the type without a change of the state, so that the replay
    // applies every queued copy in the same state
    private static MuSigTradeState firstStateWithInternalTransition(TradeProtocolTables.Table table,
                                                                    Class<? extends Event> type) {
        return table.transitions().stream()
                .filter(transition -> transition.isInternal() && transition.getEventClass() == type)
                .flatMap(transition -> table.sourcesOf(transition).stream())
                .map(MuSigTradeState.class::cast)
                .filter(state -> !state.isFinalState())
                .min(Comparator.naturalOrder())
                .orElseThrow();
    }

    // A transition which vanished from the tables would silently drop its type from every case
    @Test
    void theDerivedTypesAreThePsbtTheRejectionTheLateFAndGAndTheLateAccountDataOfBothTraders() {
        Set<Class<? extends TradeMessage>> types = casesOf(mock(ServiceProvider.class, RETURNS_DEEP_STUBS)).stream()
                .map(Case::type)
                .collect(Collectors.toSet());

        assertThat(types).containsExactlyInAnyOrder(MuSigCustomPayoutPsbtMessage.class,
                MuSigMediationResultRejectionMessage.class,
                PaymentReceivedMessage_F.class,
                CooperativeClosureMessage_G.class,
                SendAccountPayloadMessage.class,
                SendAccountPayloadAndDepositTxMessage.class);
    }

    // (i) Copies with distinct message IDs before the state with the transition leave the first one queued
    @ParameterizedTest(name = "{0}")
    @MethodSource("cases")
    void copiesOfThePeerMessageLeaveOnlyTheFirstInTheQueue(Case testCase) {
        MuSigTrade trade = newTrade(testCase.role());
        MuSigProtocol protocol = testCase.role().factory().apply(serviceProvider, trade);
        List<TradeMessage> copies = copies(testCase.type(), trade, COPIES);

        copies.forEach(protocol::handle);

        assertThat(trade.getEventQueue()).containsExactly(copies.get(0));
    }

    // (ii) The bound holds for the persisted queue as well
    @ParameterizedTest(name = "{0}")
    @MethodSource("cases")
    void theRestoredQueueHoldsOnlyTheFirstCopy(Case testCase) throws UnresolvableProtobufException {
        MuSigTrade trade = newTrade(testCase.role());
        MuSigProtocol protocol = testCase.role().factory().apply(serviceProvider, trade);
        List<TradeMessage> copies = copies(testCase.type(), trade, COPIES);
        copies.forEach(protocol::handle);

        MuSigTrade restored = MuSigTrade.fromProto(trade.toProto(false));

        assertThat(restored.getEventQueue()).containsExactly(copies.get(0));
    }

    // (iii) When the trade reaches the state with the transition, the first copy is applied once and the queue empties
    @ParameterizedTest(name = "{0}")
    @MethodSource("cases")
    void theFirstCopyIsAppliedOnceInTheStateWithTheTransition(Case testCase) throws UnresolvableProtobufException {
        MuSigTrade trade = newTrade(testCase.role());
        MuSigProtocol early = testCase.role().factory().apply(serviceProvider, trade);
        List<TradeMessage> copies = copies(testCase.type(), trade, COPIES);
        copies.forEach(early::handle);
        MuSigTrade reached = inState(trade, testCase.firstStateWithTransition());
        stubDaemonInTheWarningStateOf(testCase);
        MuSigProtocol protocol = spy(testCase.role().factory().apply(serviceProvider, reached));

        protocol.handleQueuedEvents();

        verify(protocol, times(1)).onEventApplied(copies.get(0));
        // The restored queue holds a deserialized copy, which equals the sent one
        verify(protocol, never()).onEventApplied(argThat(event -> !event.equals(copies.get(0))
                && testCase.type().isInstance(event)));
        assertThat(reached.getTradeState()).isEqualTo(testCase.firstStateWithTransition());
        assertThat(reached.getEventQueue()).isEmpty();
    }

    // (iv) A store of a development build before the bound can hold several copies (MuSig is unreleased, and Bisq Easy
    // has no internal transition). They drain without failing the trade. A daemon step, the late G on the Warning
    // path, defers one step of its type at a time (MuSigProtocol.canWait), so it applies one copy per
    // replay and the others stay queued for the next one.
    @ParameterizedTest(name = "{0}")
    @MethodSource("cases")
    void aStoredQueueWithThreeCopiesDrainsWithoutFailingTheTrade(Case testCase) throws UnresolvableProtobufException {
        MuSigTrade trade = newTrade(testCase.role());
        List<TradeMessage> copies = copies(testCase.type(), trade, 3);
        bisq.trade.protobuf.Trade.Builder stored = trade.toProto(false).toBuilder()
                .setState(testCase.firstStateWithTransition().name());
        copies.forEach(copy -> stored.addQueuedTradeMessages(copy.toValueProto(false)));
        MuSigTrade restored = MuSigTrade.fromProto(stored.build());
        restored.setProtocolVersion(MuSigProtocol.VERSION);
        assertThat(restored.getEventQueue()).hasSize(3);
        stubDaemonInTheWarningStateOf(testCase);
        MuSigProtocol protocol = spy(testCase.role().factory().apply(serviceProvider, restored));

        for (int replay = 0; replay < copies.size(); replay++) {
            protocol.handleQueuedEvents();
        }

        verify(protocol, times(3)).onEventApplied(argThat(testCase.type()::isInstance));
        assertThat(restored.findDaemonProblem()).isEmpty();
        assertThat(restored.getTradeState()).isEqualTo(testCase.firstStateWithTransition());
        assertThat(restored.getEventQueue()).isEmpty();
    }

    // (v) Pins existing behavior for a follow-up, not a goal. The trade service hands a settlement message to the
    // protocol only with the signed mediation result (MuSigMediationCustomPayoutService.hasRequiredMessageContext), so
    // the reachable ignore of a queued PSBT is a mediation which was re-opened when the trade reaches the state of its
    // transition. The first copy is then applied and ignored, and no later copy is left for a retry. Every copy would
    // be ignored in the same context, so the bound loses nothing here.
    @Test
    void aQueuedPsbtIgnoredInAReOpenedMediationLeavesNoCopyForARetry() throws UnresolvableProtobufException {
        Role buyerAsMaker = roles().get(0);
        MuSigTrade trade = newTrade(buyerAsMaker);
        MuSigProtocol early = buyerAsMaker.factory().apply(serviceProvider, trade);
        List<TradeMessage> copies = copies(MuSigCustomPayoutPsbtMessage.class, trade, 2);
        copies.forEach(early::handle);
        assertThat(trade.getEventQueue()).containsExactly(copies.get(0));
        MuSigTrade reached = inState(trade, MuSigTradeState.DEPOSIT_TX_CONFIRMED);
        reached.getTradeDispute().setMuSigMediationResult(new MuSigMediationResult(new byte[20],
                MediationResultReason.OTHER,
                MediationPayoutDistributionType.CUSTOM_PAYOUT,
                Optional.of(120_000L),
                Optional.of(80_000L),
                Optional.empty(),
                Optional.empty()));
        reached.getTradeDispute().setMediationResultSignature(new byte[]{1});
        reached.getTradeDispute().setDisputeState(MuSigDisputeState.MEDIATION_RE_OPENED);
        MuSigProtocol protocol = spy(buyerAsMaker.factory().apply(serviceProvider, reached));

        protocol.handleQueuedEvents();

        verify(protocol, times(1)).onEventApplied(copies.get(0));
        assertThat(reached.getPeer().getCustomPayoutData()).isEmpty();
        assertThat(reached.getEventQueue()).isEmpty();
        assertThat(reached.getTradeState()).isEqualTo(MuSigTradeState.DEPOSIT_TX_CONFIRMED);
    }

    // With the salted hashes of the account data in the contract, so that the handlers of the late account data of the
    // maker and of the taker accept it
    private static MuSigTrade newTrade(Role role) {
        MuSigTrade trade = MuSigTestTrades.createTradeWithAccountData(100_000, 0.25, role.makersDirection(),
                role.isMaker());
        trade.setProtocolVersion(MuSigProtocol.VERSION);
        return trade;
    }

    // The trade as a restart would load it in the given state, with its event queue
    private static MuSigTrade inState(MuSigTrade trade, MuSigTradeState state) throws UnresolvableProtobufException {
        MuSigTrade copy = MuSigTrade.fromProto(trade.toProto(false).toBuilder().setState(state.name()).build());
        copy.setProtocolVersion(MuSigProtocol.VERSION);
        return copy;
    }

    private static byte[] mediationResultHash(int value) {
        byte[] hash = new byte[20];
        Arrays.fill(hash, (byte) value);
        return hash;
    }

    private static List<TradeMessage> copies(Class<? extends TradeMessage> type, MuSigTrade trade, int count) {
        return IntStream.range(0, count)
                .mapToObj(index -> message(type, trade, "copy-" + index, index + 1))
                .toList();
    }

    // Copies of one message with distinct IDs and contents, from the peer to us
    private static TradeMessage message(Class<? extends TradeMessage> type, MuSigTrade trade, String id, int value) {
        if (type == MuSigCustomPayoutPsbtMessage.class) {
            return new MuSigCustomPayoutPsbtMessage(id, trade.getId(), MuSigProtocol.VERSION,
                    trade.getPeer().getNetworkId(), trade.getMyself().getNetworkId(), mediationResultHash(value),
                    MuSigTestPsbts.TX_ID, MuSigTestPsbts.psbt());
        }
        if (type == MuSigMediationResultRejectionMessage.class) {
            return new MuSigMediationResultRejectionMessage(id, trade.getId(), MuSigProtocol.VERSION,
                    trade.getPeer().getNetworkId(), trade.getMyself().getNetworkId(), mediationResultHash(value));
        }
        if (type == PaymentReceivedMessage_F.class) {
            try {
                SwapTxSignature swapTxSignature = SwapTxSignature.fromProto(
                        bisq.trade.protobuf.SwapTxSignature.newBuilder()
                                .setPeerOutputPrvKeyShare(ByteString.copyFrom(MuSigTestKeys.scalar(value)))
                                .build());
                return new PaymentReceivedMessage_F(id, trade.getId(), MuSigProtocol.VERSION,
                        trade.getPeer().getNetworkId(), trade.getMyself().getNetworkId(), swapTxSignature);
            } catch (UnresolvableProtobufException e) {
                throw new IllegalStateException(e);
            }
        }
        if (type == CooperativeClosureMessage_G.class) {
            return new CooperativeClosureMessage_G(id, trade.getId(), MuSigProtocol.VERSION,
                    trade.getPeer().getNetworkId(), trade.getMyself().getNetworkId(),
                    new ByteArray(MuSigTestKeys.scalar(value)));
        }
        if (type == SendAccountPayloadMessage.class) {
            // The maker sends the same data again after a restart; only the message ID differs
            return new SendAccountPayloadMessage(id, trade.getId(), MuSigProtocol.VERSION,
                    trade.getPeer().getNetworkId(), trade.getMyself().getNetworkId(), MuSigTestTrades.MAKERS_ACCOUNT);
        }
        if (type == SendAccountPayloadAndDepositTxMessage.class) {
            return new SendAccountPayloadAndDepositTxMessage(id, trade.getId(), MuSigProtocol.VERSION,
                    trade.getPeer().getNetworkId(), trade.getMyself().getNetworkId(),
                    new ByteArray(MuSigTestKeys.scalar(value)), MuSigTestTrades.TAKERS_ACCOUNT);
        }
        throw new IllegalArgumentException("No test message for the type " + type.getSimpleName()
                + ", which has an internal transition; add one here");
    }
}

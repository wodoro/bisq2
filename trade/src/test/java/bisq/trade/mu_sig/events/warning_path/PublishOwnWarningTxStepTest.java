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
package bisq.trade.mu_sig.events.warning_path;

import bisq.chat.ChatService;
import bisq.chat.mu_sig.open_trades.MuSigOpenTradeChannelService;
import bisq.common.bitcoin.BitcoinNetwork;
import bisq.common.mu_sig.MusigdOutcome;
import bisq.common.mu_sig.MusigdReason;
import bisq.common.observable.Observable;
import bisq.common.proto.UnresolvableProtobufException;
import bisq.musigd.protobuf.Outcome;
import bisq.musigd.protobuf.Reason;
import bisq.network.NetworkService;
import bisq.offer.Direction;
import bisq.settings.SettingsService;
import bisq.trade.ServiceProvider;
import bisq.trade.mu_sig.MuSigDaemonProblem;
import bisq.trade.mu_sig.MuSigDaemonTradeStatus;
import bisq.trade.mu_sig.MuSigDepositTxStatus;
import bisq.trade.mu_sig.MuSigOwnWarningTxOutcome;
import bisq.trade.mu_sig.MuSigPsbtUnsignedTx;
import bisq.trade.mu_sig.MuSigStepDecision;
import bisq.trade.mu_sig.MuSigTestTrades;
import bisq.trade.mu_sig.MuSigTrade;
import bisq.trade.mu_sig.MuSigTradeService;
import bisq.trade.mu_sig.MusigdTestFailures;
import bisq.trade.mu_sig.events.blockchain.DepositTxConfirmedEvent;
import bisq.trade.mu_sig.messages.grpc.ContractualTxIds;
import bisq.trade.mu_sig.messages.grpc.PartialSignaturesMessage;
import bisq.trade.mu_sig.protocol.MuSigBuyerAsMakerProtocol;
import bisq.trade.mu_sig.protocol.MuSigBuyerAsTakerProtocol;
import bisq.trade.mu_sig.protocol.MuSigProtocol;
import bisq.trade.mu_sig.protocol.MuSigSellerAsMakerProtocol;
import bisq.trade.mu_sig.protocol.MuSigSellerAsTakerProtocol;
import bisq.trade.mu_sig.protocol.MuSigTradeState;
import bisq.trade.protobuf.MusigGrpc;
import bisq.trade.protobuf.PublishWarningTxRequest;
import bisq.trade.protobuf.PublishWarningTxResponse;
import bisq.user.UserService;
import bisq.user.banned.BannedUserService;
import com.google.protobuf.ByteString;
import io.grpc.Status;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * The own Warning Tx step (warning-path.md rules 20 to 25): the daemon call, its edges in the four protocols, the
 * refusals which keep the trade as it was, and the resubmission of a decided Warning Tx.
 */
class PublishOwnWarningTxStepTest {
    // A regtest DepositTx at height 100 (W 5): musigd takes the Warning Tx from tip 104
    private static final int DEPOSIT_HEIGHT = 100;
    private static final int FIRST_WARNING_TIP = 104;
    private static final byte[] WARNING_TX = minimalTx((byte) 1);
    private static final String WARNING_TX_ID = MuSigPsbtUnsignedTx.txIdOfTransaction(WARNING_TX);
    private static final String DEPOSIT_TX_ID = "aa".repeat(32);

    private MuSigTradeService tradeService;
    private MusigGrpc.MusigBlockingStub blockingStub;
    private ServiceProvider serviceProvider;

    @BeforeEach
    void setUp() {
        tradeService = mock(MuSigTradeService.class);
        blockingStub = mock(MusigGrpc.MusigBlockingStub.class);
        serviceProvider = mock(ServiceProvider.class);
        NetworkService networkService = mock(NetworkService.class);
        UserService userService = mock(UserService.class);
        ChatService chatService = mock(ChatService.class);
        MuSigOpenTradeChannelService openTradeChannelService = mock(MuSigOpenTradeChannelService.class);
        when(serviceProvider.getMuSigTradeService()).thenReturn(tradeService);
        when(serviceProvider.getNetworkService()).thenReturn(networkService);
        when(serviceProvider.getUserService()).thenReturn(userService);
        when(userService.getBannedUserService()).thenReturn(mock(BannedUserService.class));
        when(serviceProvider.getChatService()).thenReturn(chatService);
        when(chatService.getMuSigOpenTradeChannelService()).thenReturn(openTradeChannelService);
        when(openTradeChannelService.findChannelByTradeId(any())).thenReturn(Optional.empty());
        when(tradeService.getMusigBlockingStub()).thenReturn(blockingStub);
        when(tradeService.findDaemonNetwork()).thenReturn(Optional.of(BitcoinNetwork.REGTEST));
        SettingsService settingsService = mock(SettingsService.class);
        when(serviceProvider.getSettingsService()).thenReturn(settingsService);
        when(settingsService.getCloseMyOfferWhenTaken()).thenReturn(new Observable<>(false));
    }

    // The states from which musigd moves to the own Warning state (state.rs): a seller who released its key share
    // with message F has no such move, and no state is offered which musigd would refuse
    @ParameterizedTest
    @CsvSource({"true,true", "true,false", "false,true", "false,false"})
    void theOwnWarningTxIsPostedOnlyFromTheStatesWhichMusigdMovesFrom(boolean isBuyer, boolean isTaker)
            throws UnresolvableProtobufException {
        Set<MuSigTradeState> expected = isBuyer
                ? EnumSet.of(MuSigTradeState.DEPOSIT_TX_CONFIRMED, MuSigTradeState.BUYER_INITIATED_PAYMENT,
                MuSigTradeState.CUSTOM_PAYOUT_SIGNED)
                : EnumSet.of(MuSigTradeState.DEPOSIT_TX_CONFIRMED,
                MuSigTradeState.SELLER_RECEIVED_INITIATED_PAYMENT_MESSAGE, MuSigTradeState.CUSTOM_PAYOUT_SIGNED);
        stubPostedWarningTx();
        List<MuSigTradeState> posted = new ArrayList<>();
        // The trade service sends the event only past the commit point (MuSigOwnWarningTxEligibility); a final state
        // takes no event
        List<MuSigTradeState> sources = Stream.of(MuSigTradeState.values())
                .filter(state -> state.isPastCommitPoint() || state.isFinalState())
                .filter(state -> state != MuSigTradeState.OWN_WARNING_TX_POSTED)
                .toList();
        for (MuSigTradeState source : sources) {
            MuSigTrade trade = eligibleTrade(isBuyer, isTaker, source);
            MuSigProtocol protocol = createProtocol(trade, isBuyer, isTaker);

            protocol.handle(new PublishOwnWarningTxEvent());

            if (trade.getTradeState() == MuSigTradeState.OWN_WARNING_TX_POSTED) {
                posted.add(source);
            } else {
                assertThat(trade.getTradeState()).as("%s", source).isEqualTo(source);
                assertThat(trade.getEventQueue()).as("no event waits in %s", source).isEmpty();
            }
        }
        assertThat(posted).containsExactlyInAnyOrderElementsOf(expected);
        assertThat(expected).doesNotContain(MuSigTradeState.SELLER_CONFIRMED_PAYMENT_RECEIPT);
    }

    // A maker whose taker withheld its message moves on with its own confirmation alone (deposit-confirmation.md rule
    // 8), so it can post its own Warning Tx from the first tip of the Warning Tx without the taker's account data
    @ParameterizedTest(name = "buyer {0}")
    @ValueSource(booleans = {true, false})
    void aMakerWithoutTheTakersMessagePostsItsOwnWarningTxAfterItsConfirmation(boolean isBuyer)
            throws UnresolvableProtobufException {
        MuSigTrade trade = eligibleTrade(isBuyer, false,
                MuSigTradeState.MAKER_CREATED_PARTIAL_SIGNATURES_AND_SIGNED_DEPOSIT_TX);
        MuSigProtocol protocol = createProtocol(trade, isBuyer, false);
        stubPostedWarningTx();

        protocol.handle(new DepositTxConfirmedEvent());
        protocol.handle(new PublishOwnWarningTxEvent());

        assertThat(trade.getPeer().getAccountPayload()).isEmpty();
        assertThat(trade.getTradeState()).isEqualTo(MuSigTradeState.OWN_WARNING_TX_POSTED);
        verify(blockingStub).publishWarningTx(PublishWarningTxRequest.newBuilder().setTradeId(trade.getId()).build());
    }

    @Test
    void aPostedWarningTxMovesTheTradeToTheOwnWarningStateAndEndsTheCloseTimeout()
            throws UnresolvableProtobufException {
        MuSigTrade trade = eligibleTrade(true, false, MuSigTradeState.BUYER_INITIATED_PAYMENT);
        trade.setCloseTradeDelayed(true);
        MuSigProtocol protocol = createProtocol(trade, true, false);
        stubPostedWarningTx();

        protocol.handle(new PublishOwnWarningTxEvent());

        assertThat(trade.getTradeState()).isEqualTo(MuSigTradeState.OWN_WARNING_TX_POSTED);
        assertThat(trade.ownWarningTxOutcomeObservable().get()).isEqualTo(MuSigOwnWarningTxOutcome.POSTED);
        assertThat(trade.closeTradeDelayedObservable().get()).isFalse();
        verify(tradeService).stopCloseTradeTimeout(trade);
        verify(blockingStub).publishWarningTx(PublishWarningTxRequest.newBuilder().setTradeId(trade.getId()).build());
    }

    // bisq-musig ADR-0002: the Warning Tx is valid only from h_D + W. Before that the step calls no daemon
    @Test
    void beforeTheWarningLockEndedNoDaemonIsCalled() throws UnresolvableProtobufException {
        MuSigTrade trade = eligibleTrade(true, false, MuSigTradeState.BUYER_INITIATED_PAYMENT);
        trade.setDepositTxStatus(snapshotAtTip(FIRST_WARNING_TIP - 1));
        MuSigProtocol protocol = createProtocol(trade, true, false);

        protocol.handle(new PublishOwnWarningTxEvent());

        assertThat(trade.getTradeState()).isEqualTo(MuSigTradeState.BUYER_INITIATED_PAYMENT);
        assertThat(trade.ownWarningTxOutcomeObservable().get().status())
                .isEqualTo(MuSigOwnWarningTxOutcome.Status.REFUSED);
        verifyNoInteractions(blockingStub);
    }

    // A user's decision is never run again by itself: a refusal of the daemon keeps the state, keeps no step for a
    // retry, raises no alert and tells the reason
    @ParameterizedTest
    @EnumSource(value = Reason.class, names = {"REASON_TX_NOT_YET_VALID", "REASON_INPUTS_SPENT",
            "REASON_INSUFFICIENT_FUNDS", "REASON_FEES_TOO_HIGH", "REASON_CHAIN_BACKEND_UNAVAILABLE",
            "REASON_TRADE_DEGRADED"})
    void aRefusalOfTheDaemonKeepsTheTradeAndIsNotRetried(Reason reason) throws UnresolvableProtobufException {
        MuSigTrade trade = eligibleTrade(false, true, MuSigTradeState.SELLER_RECEIVED_INITIATED_PAYMENT_MESSAGE);
        MuSigProtocol protocol = createProtocol(trade, false, true);
        Outcome outcome = reason == Reason.REASON_FEES_TOO_HIGH || reason == Reason.REASON_CHAIN_BACKEND_UNAVAILABLE
                ? Outcome.OUTCOME_NOT_APPLIED_RETRYABLE
                : Outcome.OUTCOME_NOT_APPLIED_PERMANENT;
        when(blockingStub.publishWarningTx(any(PublishWarningTxRequest.class)))
                .thenThrow(MusigdTestFailures.failure(Status.Code.FAILED_PRECONDITION, reason, outcome));

        protocol.handle(new PublishOwnWarningTxEvent());

        assertThat(trade.getTradeState()).isEqualTo(MuSigTradeState.SELLER_RECEIVED_INITIATED_PAYMENT_MESSAGE);
        assertThat(trade.findDaemonProblem()).isEmpty();
        assertThat(trade.getEventQueue()).isEmpty();
        MuSigOwnWarningTxOutcome result = trade.ownWarningTxOutcomeObservable().get();
        assertThat(result.status()).isEqualTo(MuSigOwnWarningTxOutcome.Status.REFUSED);
        assertThat(result.reason()).map(MusigdReason::name).contains(reason.name().substring("REASON_".length()));
        verify(tradeService, never()).requestTradeStatusCheck(any());
    }

    // BROADCAST_FAILED: musigd decided and keeps the tx queued. The trade does not call again, it asks for the status
    // and follows the daemon into the own Warning state
    @Test
    void anAnswerWhichMayHaveAppliedAsksForTheStatusInsteadOfARetry() throws UnresolvableProtobufException {
        MuSigTrade trade = eligibleTrade(true, true, MuSigTradeState.DEPOSIT_TX_CONFIRMED);
        MuSigProtocol protocol = createProtocol(trade, true, true);
        when(blockingStub.publishWarningTx(any(PublishWarningTxRequest.class)))
                .thenThrow(MusigdTestFailures.failure(Status.Code.UNAVAILABLE, Reason.REASON_BROADCAST_FAILED,
                        Outcome.OUTCOME_MAYBE_APPLIED));

        protocol.handle(new PublishOwnWarningTxEvent());

        assertThat(trade.getTradeState()).isEqualTo(MuSigTradeState.DEPOSIT_TX_CONFIRMED);
        assertThat(trade.findDaemonProblem()).isEmpty();
        assertThat(trade.ownWarningTxOutcomeObservable().get().status())
                .isEqualTo(MuSigOwnWarningTxOutcome.Status.MAYBE_POSTED);
        verify(tradeService).requestTradeStatusCheck(trade);

        protocol.handle(new OwnWarningTxPostedEvent());

        assertThat(trade.getTradeState()).isEqualTo(MuSigTradeState.OWN_WARNING_TX_POSTED);
    }

    // musigd posts the Warning Tx which both traders signed. Another tx is a daemon fault after musigd committed its
    // own Warning state: like an answer which may have applied, it is shown as "may have published", asks for the
    // status and is not kept for a retry. The problem slot of another kept step stays as it was
    @Test
    void anotherTxThanTheOwnWarningTxIsMaybePostedAndAsksForTheStatus() throws UnresolvableProtobufException {
        MuSigTrade trade = eligibleTrade(true, false, MuSigTradeState.BUYER_INITIATED_PAYMENT);
        MuSigDaemonProblem otherStep = new MuSigDaemonProblem("OtherEvent", MusigdReason.CHAIN_BACKEND_UNAVAILABLE,
                MusigdOutcome.NOT_APPLIED_RETRYABLE, MuSigStepDecision.RETRY, 1, 1_000, 1_000, Optional.empty());
        trade.setDaemonProblem(otherStep);
        MuSigProtocol protocol = createProtocol(trade, true, false);
        when(blockingStub.publishWarningTx(any(PublishWarningTxRequest.class))).thenReturn(
                PublishWarningTxResponse.newBuilder().setWarningTx(ByteString.copyFrom(minimalTx((byte) 2))).build());

        trade.setOwnWarningTxOutcome(MuSigOwnWarningTxOutcome.PUBLISHING);
        protocol.handle(new PublishOwnWarningTxEvent());

        assertThat(trade.getTradeState()).isEqualTo(MuSigTradeState.BUYER_INITIATED_PAYMENT);
        assertThat(trade.ownWarningTxOutcomeObservable().get().status())
                .isEqualTo(MuSigOwnWarningTxOutcome.Status.MAYBE_POSTED);
        assertThat(trade.findDaemonProblem()).contains(otherStep);
        assertThat(trade.getEventQueue()).isEmpty();
        verify(tradeService).requestTradeStatusCheck(trade);

        protocol.continueTrade(() -> false);

        verify(blockingStub, times(1)).publishWarningTx(any(PublishWarningTxRequest.class));
    }

    // The failure of e2e run 1 on 6bbee4afe0: musigd did not answer within the deadline, without an ErrorDetail. The
    // call may have applied, so the step is not retried and the trade asks for the daemon's status
    @Test
    void aDeadlineWithoutDaemonDetailsIsMaybePostedAndAsksForTheStatus() throws UnresolvableProtobufException {
        MuSigTrade trade = eligibleTrade(false, false, MuSigTradeState.DEPOSIT_TX_CONFIRMED);
        MuSigProtocol protocol = createProtocol(trade, false, false);
        when(blockingStub.publishWarningTx(any(PublishWarningTxRequest.class)))
                .thenThrow(Status.DEADLINE_EXCEEDED.asRuntimeException());

        protocol.handle(new PublishOwnWarningTxEvent());

        assertThat(trade.getTradeState()).isEqualTo(MuSigTradeState.DEPOSIT_TX_CONFIRMED);
        assertThat(trade.findDaemonProblem()).isEmpty();
        assertThat(trade.getEventQueue()).isEmpty();
        MuSigOwnWarningTxOutcome result = trade.ownWarningTxOutcomeObservable().get();
        assertThat(result.status()).isEqualTo(MuSigOwnWarningTxOutcome.Status.MAYBE_POSTED);
        assertThat(result.reason()).contains(MusigdReason.UNSPECIFIED);
        verify(tradeService).requestTradeStatusCheck(trade);
    }

    // A resubmission which musigd refuses (here its chain backend is down at the resume) changes nothing: the trade
    // stays in the own Warning state, nothing waits in the queue and no step is kept. The next resume submits again
    @Test
    void aRefusedResubmissionKeepsTheOwnWarningStateAndQueuesNothing() throws UnresolvableProtobufException {
        MuSigTrade trade = eligibleTrade(true, true, MuSigTradeState.OWN_WARNING_TX_POSTED);
        MuSigProtocol protocol = createProtocol(trade, true, true);
        when(blockingStub.publishWarningTx(any(PublishWarningTxRequest.class)))
                .thenThrow(MusigdTestFailures.failure(Status.Code.UNAVAILABLE, Reason.REASON_CHAIN_BACKEND_UNAVAILABLE,
                        Outcome.OUTCOME_NOT_APPLIED_RETRYABLE));

        protocol.continueTrade(() -> false);

        assertThat(trade.getTradeState()).isEqualTo(MuSigTradeState.OWN_WARNING_TX_POSTED);
        assertThat(trade.ownWarningTxOutcomeObservable().get()).isEqualTo(MuSigOwnWarningTxOutcome.NONE);
        assertThat(trade.getEventQueue()).isEmpty();
        assertThat(trade.findDaemonProblem()).isEmpty();
        verify(tradeService, never()).requestTradeStatusCheck(any());

        protocol.continueTrade(() -> false);

        verify(blockingStub, times(2)).publishWarningTx(any(PublishWarningTxRequest.class));
    }

    // A restored trade in the own Warning state whose Warning Tx is in no block submits it again on resume; musigd
    // answers from its queued entry. Neither the state nor the user's outcome changes
    @Test
    void aResumedTradeInTheOwnWarningStateSubmitsItsWarningTxAgain() throws UnresolvableProtobufException {
        MuSigTrade trade = eligibleTrade(true, false, MuSigTradeState.OWN_WARNING_TX_POSTED);
        MuSigProtocol protocol = createProtocol(trade, true, false);
        stubPostedWarningTx();

        protocol.continueTrade(() -> true);

        assertThat(trade.getTradeState()).isEqualTo(MuSigTradeState.OWN_WARNING_TX_POSTED);
        assertThat(trade.ownWarningTxOutcomeObservable().get()).isEqualTo(MuSigOwnWarningTxOutcome.NONE);
        verify(blockingStub).publishWarningTx(any(PublishWarningTxRequest.class));
    }

    @Test
    void aResumedTradeWhoseWarningTxIsInABlockCallsNoDaemon() throws UnresolvableProtobufException {
        MuSigTrade trade = eligibleTrade(true, false, MuSigTradeState.OWN_WARNING_TX_POSTED);
        trade.setDepositTxStatus(new MuSigDepositTxStatus(DEPOSIT_TX_ID, 10, DEPOSIT_HEIGHT + 9, List.of(), false, 2));
        MuSigProtocol protocol = createProtocol(trade, true, false);

        protocol.continueTrade(() -> false);

        verifyNoInteractions(blockingStub);
    }

    // The follower can move the trade into the own Warning state while the step is in flight. The step then runs again
    // from that state as a resubmission, which changes nothing
    @Test
    void aStepWhoseTradeTheFollowerMovedMeanwhileOnlySubmitsAgain() throws UnresolvableProtobufException {
        MuSigTrade trade = eligibleTrade(true, false, MuSigTradeState.BUYER_INITIATED_PAYMENT);
        MuSigProtocol protocol = createProtocol(trade, true, false);
        when(blockingStub.publishWarningTx(any(PublishWarningTxRequest.class))).thenAnswer(invocation -> {
            if (trade.getTradeState() == MuSigTradeState.BUYER_INITIATED_PAYMENT) {
                // The status check of the trade service, on another thread in production
                protocol.handle(new OwnWarningTxPostedEvent());
            }
            return PublishWarningTxResponse.newBuilder().setWarningTx(ByteString.copyFrom(WARNING_TX)).build();
        });

        trade.setOwnWarningTxOutcome(MuSigOwnWarningTxOutcome.PUBLISHING);
        protocol.handle(new PublishOwnWarningTxEvent());

        assertThat(trade.getTradeState()).isEqualTo(MuSigTradeState.OWN_WARNING_TX_POSTED);
        assertThat(trade.getEventQueue()).isEmpty();
        assertThat(trade.findDaemonProblem()).isEmpty();
        // The request does not stay shown as publishing
        assertThat(trade.ownWarningTxOutcomeObservable().get()).isEqualTo(MuSigOwnWarningTxOutcome.NONE);
    }

    // musigd refuses the own Warning Tx of a degraded trade and of one on the Warning path: no call
    @Test
    void aDaemonStatusOnTheWarningPathRefusesTheStepWithoutACall() throws UnresolvableProtobufException {
        MuSigTrade trade = eligibleTrade(false, false, MuSigTradeState.DEPOSIT_TX_CONFIRMED);
        trade.setDaemonTradeStatus(new MuSigDaemonTradeStatus(MuSigDaemonTradeStatus.Status.LIVE, "BuyersWarning",
                Optional.empty(), 1, 0, MuSigDaemonTradeStatus.DepositTimeout.NONE, 0));
        MuSigProtocol protocol = createProtocol(trade, false, false);

        protocol.handle(new PublishOwnWarningTxEvent());

        assertThat(trade.getTradeState()).isEqualTo(MuSigTradeState.DEPOSIT_TX_CONFIRMED);
        verifyNoInteractions(blockingStub);
    }

    private void stubPostedWarningTx() {
        when(blockingStub.publishWarningTx(any(PublishWarningTxRequest.class))).thenReturn(
                PublishWarningTxResponse.newBuilder().setWarningTx(ByteString.copyFrom(WARNING_TX)).build());
    }

    // warning-path.md rule 21: the trade service refuses the request under a restriction, and a restriction which
    // began after it accepted the request is read again under the monitor. The step then calls no daemon, and the
    // request which the screen shows as running ends as refused
    @Test
    void aRestrictionWhichBeganAfterTheAcceptanceRefusesTheOwnWarningTxUnderTheMonitor()
            throws UnresolvableProtobufException {
        MuSigTrade trade = eligibleTrade(true, true, MuSigTradeState.DEPOSIT_TX_CONFIRMED);
        MuSigProtocol protocol = createProtocol(trade, true, true);
        stubPostedWarningTx();
        trade.setOwnWarningTxOutcome(MuSigOwnWarningTxOutcome.PUBLISHING);
        when(tradeService.isTradeRestricted()).thenReturn(true);

        protocol.handle(new PublishOwnWarningTxEvent());

        verify(blockingStub, never()).publishWarningTx(any(PublishWarningTxRequest.class));
        assertThat(trade.getTradeState()).isEqualTo(MuSigTradeState.DEPOSIT_TX_CONFIRMED);
        assertThat(trade.ownWarningTxOutcomeObservable().get())
                .isEqualTo(MuSigOwnWarningTxOutcome.refused(Optional.empty(), Optional.empty()));
        assertThat(trade.getEventQueue()).isEmpty();
    }

    // warning-path.md rule 23: submitting a Warning Tx which musigd already decided again is chain work, which no
    // restriction holds back
    @Test
    void aRestrictionDoesNotHoldBackTheResubmissionOfADecidedWarningTx() throws UnresolvableProtobufException {
        MuSigTrade trade = eligibleTrade(true, false, MuSigTradeState.OWN_WARNING_TX_POSTED);
        MuSigProtocol protocol = createProtocol(trade, true, false);
        stubPostedWarningTx();
        when(tradeService.isTradeRestricted()).thenReturn(true);

        protocol.handle(new PublishOwnWarningTxEvent());

        verify(blockingStub).publishWarningTx(any(PublishWarningTxRequest.class));
        assertThat(trade.getTradeState()).isEqualTo(MuSigTradeState.OWN_WARNING_TX_POSTED);
    }

    // A trade in the state with the own Warning txid of its setup and a snapshot at the first tip of the Warning Tx
    private static MuSigTrade eligibleTrade(boolean isBuyer, boolean isTaker, MuSigTradeState state)
            throws UnresolvableProtobufException {
        boolean makerIsBuyer = isBuyer != isTaker;
        MuSigTrade template = MuSigTestTrades.createTrade(100_000, 0.25,
                makerIsBuyer ? Direction.BUY : Direction.SELL, !isTaker);
        MuSigTrade trade = MuSigTrade.fromProto(template.toProto(false).toBuilder().setState(state.name()).build());
        trade.setProtocolVersion(MuSigProtocol.VERSION);
        String other = "bb".repeat(32);
        ContractualTxIds txIds = new ContractualTxIds(DEPOSIT_TX_ID, isBuyer ? WARNING_TX_ID : other,
                isBuyer ? other : WARNING_TX_ID, other, other);
        trade.getMyself().setMyPartialSignaturesMessage(new PartialSignaturesMessage(new byte[32], new byte[32],
                new byte[32], new byte[32], Optional.empty(), Optional.empty(), Optional.empty(), Optional.of(txIds)));
        trade.setDepositTxStatus(snapshotAtTip(FIRST_WARNING_TIP));
        return trade;
    }

    private static MuSigDepositTxStatus snapshotAtTip(int tip) {
        return new MuSigDepositTxStatus(DEPOSIT_TX_ID, tip - DEPOSIT_HEIGHT + 1, tip);
    }

    private MuSigProtocol createProtocol(MuSigTrade trade, boolean isBuyer, boolean isTaker) {
        if (isBuyer) {
            return isTaker ? new MuSigBuyerAsTakerProtocol(serviceProvider, trade)
                    : new MuSigBuyerAsMakerProtocol(serviceProvider, trade);
        }
        return isTaker ? new MuSigSellerAsTakerProtocol(serviceProvider, trade)
                : new MuSigSellerAsMakerProtocol(serviceProvider, trade);
    }

    // A tx without witness: version, one input (outpoint, empty script, sequence), one output, lock time
    private static byte[] minimalTx(byte outpointByte) {
        byte[] tx = new byte[4 + 1 + 36 + 1 + 4 + 1 + 8 + 1 + 4];
        tx[0] = 2;
        tx[4] = 1;
        tx[5] = outpointByte;
        tx[4 + 1 + 36 + 1 + 4] = 1;
        return tx;
    }
}

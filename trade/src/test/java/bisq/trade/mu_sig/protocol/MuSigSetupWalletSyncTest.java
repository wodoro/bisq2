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

import bisq.account.payment_method.PaymentMethod;
import bisq.account.payment_method.PaymentMethodSpec;
import bisq.account.payment_method.PaymentMethodSpecUtil;
import bisq.account.payment_method.fiat.FiatPaymentMethod;
import bisq.account.payment_method.fiat.FiatPaymentRail;
import bisq.chat.ChatService;
import bisq.chat.mu_sig.open_trades.MuSigOpenTradeChannelService;
import bisq.common.fsm.Event;
import bisq.common.market.Market;
import bisq.common.mu_sig.MusigdOutcome;
import bisq.common.network.AddressByTransportTypeMap;
import bisq.common.network.ClearnetAddress;
import bisq.common.network.TransportType;
import bisq.contract.ContractService;
import bisq.contract.mu_sig.MuSigContract;
import bisq.identity.Identity;
import bisq.musigd.protobuf.Outcome;
import bisq.musigd.protobuf.Reason;
import bisq.network.NetworkService;
import bisq.network.SendMessageResult;
import bisq.network.identity.NetworkId;
import bisq.offer.Direction;
import bisq.offer.amount.spec.BaseSideFixedAmountSpec;
import bisq.offer.mu_sig.MuSigOffer;
import bisq.offer.options.CollateralOption;
import bisq.offer.price.spec.MarketPriceSpec;
import bisq.security.SecurityService;
import bisq.security.keys.I2PKeyGeneration;
import bisq.security.keys.KeyBundle;
import bisq.security.keys.KeyGeneration;
import bisq.security.keys.PubKey;
import bisq.security.keys.TorKeyGeneration;
import bisq.trade.ServiceProvider;
import bisq.trade.mu_sig.DelayedPayoutTxReceiverService;
import bisq.trade.mu_sig.MuSigFeeRateNegotiation;
import bisq.trade.mu_sig.MuSigFeeRateProvider;
import bisq.trade.mu_sig.MuSigDaemonProblem;
import bisq.trade.mu_sig.MuSigStepDecision;
import bisq.trade.mu_sig.MuSigTestKeys;
import bisq.trade.mu_sig.MuSigTestPsbts;
import bisq.trade.mu_sig.MuSigTestTrades;
import bisq.trade.mu_sig.MuSigTrade;
import bisq.trade.mu_sig.MuSigTradePersistenceException;
import bisq.trade.mu_sig.MuSigTradeService;
import bisq.trade.mu_sig.MuSigWalletNotSyncedException;
import bisq.trade.mu_sig.MusigdTestFailures;
import bisq.trade.mu_sig.handler.MuSigStepGuard;
import bisq.trade.mu_sig.messages.network.MuSigReportErrorMessage;
import bisq.trade.mu_sig.messages.network.SetupTradeMessage_B;
import bisq.trade.mu_sig.messages.network.SetupTradeMessage_C;
import bisq.trade.mu_sig.messages.network.SetupTradeMessage_D;
import bisq.trade.mu_sig.messages.network.mu_sig_data.NonceShares;
import bisq.trade.mu_sig.messages.network.mu_sig_data.PartialSignatures;
import bisq.trade.mu_sig.messages.network.mu_sig_data.PubKeyShares;
import bisq.trade.protobuf.DepositPsbt;
import bisq.trade.protobuf.DepositTxSignatureRequest;
import bisq.trade.protobuf.MusigGrpc;
import bisq.trade.protobuf.NonceSharesRequest;
import bisq.trade.protobuf.PartialSignaturesMessage;
import bisq.trade.protobuf.PartialSignaturesRequest;
import bisq.trade.protocol.messages.TradeMessage;
import bisq.user.UserService;
import bisq.user.banned.BannedUserService;
import com.google.protobuf.ByteString;
import io.grpc.Status;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;

import java.io.IOException;
import java.security.KeyPair;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static bisq.trade.mu_sig.protocol.MuSigTradeState.MAKER_CREATED_PARTIAL_SIGNATURES_AND_SIGNED_DEPOSIT_TX;
import static bisq.trade.mu_sig.protocol.MuSigTradeState.MAKER_INITIALIZED_TRADE_AND_CREATED_NONCE_SHARES;
import static bisq.trade.mu_sig.protocol.MuSigTradeState.TAKER_INITIALIZED_TRADE;
import static java.util.concurrent.TimeUnit.SECONDS;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * The wallet sync gate for the setup steps which a peer message starts (step-failures.md rule 16): while the wallet has
 * not reported its sync, message B of the taker and message C of the maker call no daemon RPC, and the step is kept.
 * The marker step checks again for a wallet which stopped reporting the sync after the start of the step.
 */
class MuSigSetupWalletSyncTest {
    private ServiceProvider serviceProvider;
    private MuSigTradeService tradeService;
    private MusigGrpc.MusigBlockingStub blockingStub;
    private NetworkService networkService;
    private ContractService contractService;
    private KeyPair makerKeyPair;
    private KeyPair takerKeyPair;
    private NetworkId makerNetworkId;
    private NetworkId takerNetworkId;

    @BeforeEach
    void setUp() {
        tradeService = mock(MuSigTradeService.class);
        blockingStub = mock(MusigGrpc.MusigBlockingStub.class);
        when(tradeService.getMusigBlockingStub()).thenReturn(blockingStub);
        networkService = mock(NetworkService.class);
        when(networkService.confidentialSend(any(), any(), any()))
                .thenReturn(CompletableFuture.completedFuture(new SendMessageResult()));
        contractService = new ContractService(mock(SecurityService.class));
        UserService userService = mock(UserService.class);
        when(userService.getBannedUserService()).thenReturn(mock(BannedUserService.class));
        ChatService chatService = mock(ChatService.class);
        MuSigOpenTradeChannelService openTradeChannelService = mock(MuSigOpenTradeChannelService.class);
        when(chatService.getMuSigOpenTradeChannelService()).thenReturn(openTradeChannelService);
        when(openTradeChannelService.findChannelByTradeId(any())).thenReturn(Optional.empty());

        serviceProvider = mock(ServiceProvider.class);
        when(serviceProvider.getMuSigTradeService()).thenReturn(tradeService);
        when(serviceProvider.getNetworkService()).thenReturn(networkService);
        when(serviceProvider.getUserService()).thenReturn(userService);
        when(serviceProvider.getChatService()).thenReturn(chatService);
        when(serviceProvider.getContractService()).thenReturn(contractService);

        makerKeyPair = KeyGeneration.generateDefaultEcKeyPair();
        takerKeyPair = KeyGeneration.generateDefaultEcKeyPair();
        makerNetworkId = createNetworkId(makerKeyPair, 9997, "maker-key");
        takerNetworkId = createNetworkId(takerKeyPair, 9998, "taker-key");
    }

    // The taker's GetNonceShares selects the inputs of its half deposit, which SignDepositTx signs later unchanged, so
    // it waits for the sync. After the sync the step calls it; a retryable error of the next call keeps the step again
    @Test
    void givenWalletNotSynced_whenTheTakerHandlesMessageB_thenGetNonceSharesWaitsForTheSync() throws Exception {
        MuSigTrade trade = createTrade(true);
        MuSigProtocol protocol = new MuSigBuyerAsTakerProtocol(serviceProvider, trade);
        doThrow(new MuSigWalletNotSyncedException("wallet syncs")).doNothing()
                .when(tradeService).verifyWalletSyncedForSetup(trade);
        when(blockingStub.getNonceShares(any(NonceSharesRequest.class)))
                .thenReturn(MuSigMakerSetupPathTest.nonceSharesMessage());
        when(blockingStub.getPartialSignatures(any(PartialSignaturesRequest.class)))
                .thenThrow(MusigdTestFailures.retryable());
        SetupTradeMessage_B message = createSetupTradeMessageB(trade);

        protocol.handle(message);

        assertThat(trade.getTradeState()).isEqualTo(TAKER_INITIALIZED_TRADE);
        assertThat(trade.getEventQueue()).containsExactly(message);
        assertThat(trade.findDaemonProblem().orElseThrow().getDecision()).isEqualTo(MuSigStepDecision.RETRY);
        verifyNoInteractions(blockingStub);

        protocol.continueTrade();

        verify(blockingStub, times(1)).getNonceShares(any(NonceSharesRequest.class));
        assertThat(trade.getTradeState()).isEqualTo(TAKER_INITIALIZED_TRADE);
        verify(networkService, never()).confidentialSend(any(SetupTradeMessage_C.class), any(), any());
    }

    @Test
    void givenWalletNotSynced_whenTheMakerHandlesMessageC_thenNoDaemonCallRunsAndItSignsOnceAfterTheSync()
            throws Exception {
        MuSigTrade trade = createTrade(false);
        MuSigProtocol protocol = new MuSigSellerAsMakerProtocol(serviceProvider, trade);
        doThrow(new MuSigWalletNotSyncedException("wallet syncs")).doNothing()
                .when(tradeService).verifyWalletSyncedForSetup(trade);
        writeMarkerOnPersist(trade);
        stubSigning();
        SetupTradeMessage_C message = createSetupTradeMessageC(trade);

        protocol.handle(message);

        assertThat(trade.getTradeState()).isEqualTo(MAKER_INITIALIZED_TRADE_AND_CREATED_NONCE_SHARES);
        assertThat(trade.getEventQueue()).containsExactly(message);
        assertThat(trade.findDaemonProblem().orElseThrow().getDecision()).isEqualTo(MuSigStepDecision.RETRY);
        verifyNoInteractions(blockingStub);
        verify(tradeService, never()).persistDepositSigningMarker(eq(trade), any(), any());

        protocol.continueTrade();

        assertThat(trade.getTradeState()).isEqualTo(MAKER_CREATED_PARTIAL_SIGNATURES_AND_SIGNED_DEPOSIT_TX);
        verify(blockingStub, times(1)).getPartialSignatures(any(PartialSignaturesRequest.class));
        verify(blockingStub, times(1)).signDepositTx(any(DepositTxSignatureRequest.class));
        verify(networkService, times(1)).confidentialSend(any(SetupTradeMessage_D.class), any(), any());
    }

    // queued-trade-messages.md rule 6: the copies of message B or C under other message IDs whose step is kept leave
    // the first one in the stored queue, and the expired setup still ends
    @ParameterizedTest(name = "taker: {0}")
    @ValueSource(booleans = {true, false})
    void copiesOfAHeldSetupMessageLeaveTheFirstQueuedUntilTheExpiredSetupEnds(boolean isTaker) throws Exception {
        MuSigTrade trade = createTrade(isTaker);
        MuSigProtocol protocol = isTaker
                ? new MuSigBuyerAsTakerProtocol(serviceProvider, trade)
                : new MuSigSellerAsMakerProtocol(serviceProvider, trade);
        doThrow(new MuSigWalletNotSyncedException("wallet syncs"))
                .when(tradeService).verifyWalletSyncedForSetup(trade);

        TradeMessage first = isTaker
                ? createSetupTradeMessageB(trade, "first")
                : createSetupTradeMessageC(trade, "first");
        protocol.handle(first);
        protocol.handle(isTaker ? createSetupTradeMessageB(trade, "copy") : createSetupTradeMessageC(trade, "copy"));

        assertThat(trade.isCommitted()).isFalse();
        assertThat(trade.findDaemonProblem().orElseThrow().getDecision()).isEqualTo(MuSigStepDecision.RETRY);
        assertThat(trade.findDaemonProblem().orElseThrow().getAttempts()).isEqualTo(1);
        assertThat(MuSigTrade.fromProto(trade.toProto(false)).getEventQueue()).containsExactly(first);

        long now = System.currentTimeMillis();
        long expiredStart = now - MuSigStepFailurePolicy.SETUP_TTL.toMillis();
        assertThat(MuSigSetupExpiry.endIfExpired(protocol, expiredStart, now)).isTrue();

        assertThat(trade.getTradeState()).isEqualTo(MuSigTradeState.FAILED);
        assertThat(trade.getEventQueue()).isEmpty();
        verifyNoInteractions(blockingStub);
    }

    // Before the commit point a copy which fails its checks still ends the setup, also while the first one is kept
    @ParameterizedTest(name = "taker: {0}")
    @ValueSource(booleans = {true, false})
    void aCopyOfAHeldSetupMessageWhichFailsItsChecksEndsTheSetup(boolean isTaker) throws Exception {
        MuSigTrade trade = createTrade(isTaker);
        MuSigProtocol protocol = isTaker
                ? new MuSigBuyerAsTakerProtocol(serviceProvider, trade)
                : new MuSigSellerAsMakerProtocol(serviceProvider, trade);
        doThrow(new MuSigWalletNotSyncedException("wallet syncs"))
                .when(tradeService).verifyWalletSyncedForSetup(trade);
        protocol.handle(isTaker ? createSetupTradeMessageB(trade, "first") : createSetupTradeMessageC(trade, "first"));
        assertThat(trade.getEventQueue()).hasSize(1);

        String otherVersion = MuSigProtocol.VERSION + "-other";
        protocol.handle(isTaker
                ? createSetupTradeMessageB(trade, "copy", otherVersion)
                : createSetupTradeMessageC(trade, "copy", otherVersion));

        assertThat(trade.getTradeState()).isEqualTo(MuSigTradeState.FAILED);
        assertThat(trade.getEventQueue()).isEmpty();
        verifyNoInteractions(blockingStub);
    }

    // The marker commits the maker's trade. Copies of a message C whose signing is kept are refused before any daemon
    // call and leave the first one queued
    @ParameterizedTest(name = "{0}")
    @EnumSource(value = MuSigStepDecision.class, names = {"RETRY", "RECONCILE"})
    void copiesOfAKeptMessageCAtTheMarkerLeaveTheFirstQueued(MuSigStepDecision decision) throws Exception {
        MuSigTrade trade = createTrade(false);
        MuSigProtocol protocol = new MuSigSellerAsMakerProtocol(serviceProvider, trade);
        writeMarkerOnPersist(trade);
        stubSigning();
        when(blockingStub.signDepositTx(any(DepositTxSignatureRequest.class)))
                .thenThrow(decision == MuSigStepDecision.RETRY
                        ? MusigdTestFailures.retryable()
                        : MusigdTestFailures.maybeApplied());
        SetupTradeMessage_C first = createSetupTradeMessageC(trade, "first");

        protocol.handle(first);
        MuSigDaemonProblem recordOfTheFirst = trade.findDaemonProblem().orElseThrow();
        protocol.handle(createSetupTradeMessageC(trade, "copy"));
        protocol.handle(createOtherSetupTradeMessageC(trade, "other"));

        assertThat(trade.isCommitted()).isTrue();
        assertThat(recordOfTheFirst.getDecision()).isEqualTo(decision);
        assertThat(trade.findDaemonProblem()).contains(recordOfTheFirst);
        assertThat(MuSigTrade.fromProto(trade.toProto(false)).getEventQueue()).containsExactly(first);
        verify(tradeService, times(1)).onStepKept(eq(trade), any());
        verify(blockingStub, times(1)).getPartialSignatures(any(PartialSignaturesRequest.class));
        verify(blockingStub, times(1)).signDepositTx(any(DepositTxSignatureRequest.class));
        verify(networkService, never()).confidentialSend(any(), any(), any());
    }

    // The first message C waits for the sync, and another one with other content runs. A run of the queue during its
    // first daemon call leaves the first one waiting for it. The other one then takes the place of the first one in the
    // queue with the marker, so the waiting one is refused before any daemon call
    @Test
    void aHeldMessageCIsRefusedAfterAnotherOneWhichWroteTheMarker() throws Exception {
        MuSigTrade trade = createTrade(false);
        MuSigProtocol protocol = new MuSigSellerAsMakerProtocol(serviceProvider, trade);
        holdMessageCForTheSync(protocol, trade);
        SetupTradeMessage_C other = createOtherSetupTradeMessageC(trade, "other");
        writeMarkerOnPersist(trade);
        stubSigning();
        AtomicInteger deferredDuringTheCall = runTheQueueDuringGetPartialSignatures(protocol);
        when(blockingStub.signDepositTx(any(DepositTxSignatureRequest.class)))
                .thenThrow(MusigdTestFailures.retryable());

        protocol.handle(other);

        assertThat(deferredDuringTheCall).hasValue(1);
        assertThat(nonceSharesHandedOver()).containsExactly(nonceSharesOf(other));
        verify(blockingStub, times(1)).signDepositTx(any(DepositTxSignatureRequest.class));
        assertThat(trade.isCommitted()).isTrue();
        assertThat(MuSigTrade.fromProto(trade.toProto(false)).getEventQueue()).containsExactly(other);
        assertThat(trade.findDaemonProblem().orElseThrow().getDecision()).isEqualTo(MuSigStepDecision.RETRY);
        assertThat(protocol.countDeferredSteps()).isZero();
        verify(networkService, never()).confidentialSend(any(), any(), any());
    }

    // From the marker on the queued message C is the one in flight, which does not wait beside itself. The one which it
    // replaced is not queued any more, so a further delivery of it does not wait either
    @Test
    void whileAMessageCSignsNeitherARunOfTheQueueNorTheReplacedOneWaits() throws Exception {
        MuSigTrade trade = createTrade(false);
        MuSigProtocol protocol = new MuSigSellerAsMakerProtocol(serviceProvider, trade);
        SetupTradeMessage_C first = holdMessageCForTheSync(protocol, trade);
        SetupTradeMessage_C other = createOtherSetupTradeMessageC(trade, "other");
        writeMarkerOnPersist(trade);
        stubSigning();
        List<Integer> deferredDuringTheCall = new CopyOnWriteArrayList<>();
        when(blockingStub.signDepositTx(any(DepositTxSignatureRequest.class))).thenAnswer(invocation -> {
            protocol.continueTrade();
            deferredDuringTheCall.add(protocol.countDeferredSteps());
            protocol.handle(first);
            deferredDuringTheCall.add(protocol.countDeferredSteps());
            throw MusigdTestFailures.retryable();
        });

        protocol.handle(other);

        assertThat(deferredDuringTheCall).containsExactly(0, 0);
        assertThat(nonceSharesHandedOver()).containsExactly(nonceSharesOf(other));
        assertThat(MuSigTrade.fromProto(trade.toProto(false)).getEventQueue()).containsExactly(other);
        assertThat(trade.findDaemonProblem().orElseThrow().getDecision()).isEqualTo(MuSigStepDecision.RETRY);
    }

    // A message C which waits for the call of another one and left the queue by its write-ahead: if the other one is
    // kept, the waiting one takes neither its place in the queue nor its record
    @Test
    void aWaitingMessageCWhichLeftTheQueueDoesNotTakeThePlaceOfTheKeptOne() throws Exception {
        MuSigTrade trade = createTrade(false);
        MuSigProtocol protocol = new MuSigSellerAsMakerProtocol(serviceProvider, trade);
        holdMessageCForTheSync(protocol, trade);
        SetupTradeMessage_C other = createOtherSetupTradeMessageC(trade, "other");
        writeMarkerOnPersist(trade);
        stubSigning();
        AtomicInteger deferredDuringTheCall = runTheQueueDuringGetPartialSignatures(protocol);
        when(blockingStub.signDepositTx(any(DepositTxSignatureRequest.class)))
                .thenThrow(MusigdTestFailures.maybeApplied())
                .thenThrow(MusigdTestFailures.permanent());

        protocol.handle(other);

        assertThat(deferredDuringTheCall).hasValue(1);
        assertThat(nonceSharesHandedOver()).containsExactly(nonceSharesOf(other));
        assertThat(MuSigTrade.fromProto(trade.toProto(false)).getEventQueue()).containsExactly(other);
        assertThat(trade.findDaemonProblem()).hasValueSatisfying(problem -> {
            assertThat(problem.getDecision()).isEqualTo(MuSigStepDecision.RECONCILE);
            assertThat(problem.getOutcome()).isEqualTo(MusigdOutcome.MAYBE_APPLIED);
            // The hold of the sync and the kept one; the attempts count per type
            assertThat(problem.getAttempts()).isEqualTo(2);
        });
        verify(tradeService, times(2)).onStepKept(eq(trade), any());
        assertThat(trade.getTradeState()).isEqualTo(MAKER_INITIALIZED_TRADE_AND_CREATED_NONCE_SHARES);
        assertThat(protocol.countDeferredSteps()).isZero();
    }

    // The same when the other one completes: the waiting one calls nothing and is not queued again
    @Test
    void aWaitingMessageCWhichLeftTheQueueCallsNothingAfterTheOtherOneCompleted() throws Exception {
        MuSigTrade trade = createTrade(false);
        MuSigProtocol protocol = new MuSigSellerAsMakerProtocol(serviceProvider, trade);
        holdMessageCForTheSync(protocol, trade);
        SetupTradeMessage_C other = createOtherSetupTradeMessageC(trade, "other");
        writeMarkerOnPersist(trade);
        stubSigning();
        AtomicInteger deferredDuringTheCall = runTheQueueDuringGetPartialSignatures(protocol);

        protocol.handle(other);

        assertThat(deferredDuringTheCall).hasValue(1);
        assertThat(trade.getTradeState()).isEqualTo(MAKER_CREATED_PARTIAL_SIGNATURES_AND_SIGNED_DEPOSIT_TX);
        assertThat(nonceSharesHandedOver()).containsExactly(nonceSharesOf(other));
        assertThat(trade.getEventQueue()).isEmpty();
        assertThat(trade.findDaemonProblem()).isEmpty();
        assertThat(protocol.countDeferredSteps()).isZero();
        verify(networkService, times(1)).confidentialSend(any(SetupTradeMessage_D.class), any(), any());
    }

    // A definite failure of the marker write takes the marker back, and the other message C stays queued. The one which
    // waited for it then runs before the commit point. musigd has the other nonce shares and refuses it, which ends the
    // setup. Nothing is signed
    @Test
    void aWaitingMessageCAfterAFailedMarkerWriteOfAnotherOneEndsTheSetupUnsigned() throws Exception {
        MuSigTrade trade = createTrade(false);
        MuSigProtocol protocol = new MuSigSellerAsMakerProtocol(serviceProvider, trade);
        SetupTradeMessage_C first = holdMessageCForTheSync(protocol, trade);
        SetupTradeMessage_C other = createOtherSetupTradeMessageC(trade, "other");
        doAnswer(invocation -> {
            // The marker step takes its marker back before it throws
            MuSigStepGuard guard = invocation.getArgument(1);
            Runnable writeAhead = invocation.getArgument(2);
            assertThat(guard.runIfCurrent(writeAhead)).isTrue();
            throw new MuSigTradePersistenceException("disk full", new IOException("disk full"));
        }).when(tradeService).persistDepositSigningMarker(eq(trade), any(), any());
        AtomicInteger deferredDuringTheCall = new AtomicInteger();
        when(blockingStub.getPartialSignatures(any(PartialSignaturesRequest.class))).thenAnswer(invocation -> {
            protocol.continueTrade();
            deferredDuringTheCall.set(protocol.countDeferredSteps());
            return partialSignaturesMessage();
        }).thenAnswer(invocation -> {
            assertThat(trade.isCommitted()).isFalse();
            assertThat(trade.getEventQueue()).containsExactly(other);
            throw MusigdTestFailures.failure(Status.Code.ALREADY_EXISTS, Reason.REASON_CONFLICTING_REPLAY,
                    Outcome.OUTCOME_NOT_APPLIED_PERMANENT);
        });

        protocol.handle(other);

        assertThat(deferredDuringTheCall).hasValue(1);
        assertThat(nonceSharesHandedOver()).containsExactly(nonceSharesOf(other), nonceSharesOf(first));
        assertThat(trade.getTradeState()).isEqualTo(MuSigTradeState.FAILED);
        assertThat(trade.isCommitted()).isFalse();
        assertThat(trade.getEventQueue()).isEmpty();
        verify(blockingStub, never()).signDepositTx(any(DepositTxSignatureRequest.class));
        verify(networkService, never()).confidentialSend(any(SetupTradeMessage_D.class), any(), any());
    }

    // The wallet stopped reporting the sync after the step started: the marker step holds the signing back. The retry
    // sends GetPartialSignatures again with the same request, which musigd answers from its store only if it is
    // identical (bisq-musig ADR-0009 R3), and signs once
    @Test
    void givenTheMarkerStepHoldsMessageC_whenTheStepRunsAgain_thenItSendsTheSameRequestAndSignsOnce()
            throws Exception {
        MuSigTrade trade = createTrade(false);
        MuSigProtocol protocol = new MuSigSellerAsMakerProtocol(serviceProvider, trade);
        doAnswer(invocation -> {
            throw new MuSigWalletNotSyncedException("wallet syncs");
        }).doAnswer(invocation -> {
            MuSigMarkerStepStub.writeAheadAndSetMarker(invocation);
            return null;
        }).when(tradeService).persistDepositSigningMarker(eq(trade), any(), any());
        stubSigning();

        protocol.handle(createSetupTradeMessageC(trade));

        assertThat(trade.getTradeState()).isEqualTo(MAKER_INITIALIZED_TRADE_AND_CREATED_NONCE_SHARES);
        assertThat(trade.isCommitted()).isFalse();
        verify(blockingStub, never()).signDepositTx(any(DepositTxSignatureRequest.class));

        protocol.continueTrade();

        assertThat(trade.getTradeState()).isEqualTo(MAKER_CREATED_PARTIAL_SIGNATURES_AND_SIGNED_DEPOSIT_TX);
        ArgumentCaptor<PartialSignaturesRequest> requests = ArgumentCaptor.forClass(PartialSignaturesRequest.class);
        verify(blockingStub, times(2)).getPartialSignatures(requests.capture());
        assertThat(requests.getAllValues().get(1)).isEqualTo(requests.getAllValues().get(0));
        verify(blockingStub, times(1)).signDepositTx(any(DepositTxSignatureRequest.class));
    }

    // The maker's deposit signing: GetPartialSignatures, the marker write and SignDepositTx run outside of
    // the monitor of the trade, as for message D
    @Test
    void givenMessageC_whenTheMakerSigns_thenNoDaemonCallAndNoMarkerWriteRunsUnderTheMonitor() throws Exception {
        MuSigTrade trade = createTrade(false);
        MuSigProtocol protocol = new MuSigSellerAsMakerProtocol(serviceProvider, trade);
        List<String> callsUnderTheMonitor = new CopyOnWriteArrayList<>();
        doAnswer(invocation -> {
            recordIfUnderMonitor(protocol, "persistDepositSigningMarker", callsUnderTheMonitor);
            MuSigMarkerStepStub.writeAheadAndSetMarker(invocation);
            return null;
        }).when(tradeService).persistDepositSigningMarker(eq(trade), any(), any());
        when(blockingStub.getPartialSignatures(any(PartialSignaturesRequest.class))).thenAnswer(invocation -> {
            recordIfUnderMonitor(protocol, "getPartialSignatures", callsUnderTheMonitor);
            return partialSignaturesMessage();
        });
        when(blockingStub.signDepositTx(any(DepositTxSignatureRequest.class))).thenAnswer(invocation -> {
            recordIfUnderMonitor(protocol, "signDepositTx", callsUnderTheMonitor);
            return depositPsbt();
        });

        protocol.handle(createSetupTradeMessageC(trade));

        assertThat(trade.getTradeState()).isEqualTo(MAKER_CREATED_PARTIAL_SIGNATURES_AND_SIGNED_DEPOSIT_TX);
        verify(tradeService, times(1)).persistDepositSigningMarker(eq(trade), any(), any());
        assertThat(callsUnderTheMonitor).isEmpty();
    }

    // fee-rate-agreement.md rule 6: the maker computes the Redirect receivers of message C at the agreed prepared rate,
    // as the taker did at message B, not at the constant
    @Test
    void givenAgreedFeeRates_whenTheMakerHandlesMessageC_thenTheRedirectReceiversUseTheAgreedRate() throws Exception {
        MuSigTrade trade = createTrade(false);
        trade.setAgreedFeeRates(new MuSigFeeRateNegotiation.Rates(1_200, 1_000));
        MuSigProtocol protocol = new MuSigSellerAsMakerProtocol(serviceProvider, trade);
        writeMarkerOnPersist(trade);
        stubSigning();

        protocol.handle(createSetupTradeMessageC(trade));

        ArgumentCaptor<PartialSignaturesRequest> request = ArgumentCaptor.forClass(PartialSignaturesRequest.class);
        verify(blockingStub).getPartialSignatures(request.capture());
        long redirectionAmountMsat = MuSigMakerSetupPathTest.nonceSharesMessage().getRedirectionAmountMsat();
        assertThat(request.getValue().getRedirectionReceiversList())
                .isEqualTo(DelayedPayoutTxReceiverService.computeReceivers(MuSigTestTrades.SNAPSHOT.getReceivers(),
                        redirectionAmountMsat, 1_000));
        assertThat(request.getValue().getRedirectionReceiversList())
                .isNotEqualTo(DelayedPayoutTxReceiverService.computeReceivers(MuSigTestTrades.SNAPSHOT.getReceivers(),
                        redirectionAmountMsat, MuSigFeeRateProvider.getPreparedTxFeeRate()));
    }

    // step-failures.md rule 24 for the maker: a setup which ended at SETUP_TTL before message C arrived drops C and signs
    // nothing for it
    @Test
    void givenAnExpiredSetupWhichEnded_whenTheMakerHandlesMessageC_thenNoDaemonCallRuns() throws Exception {
        MuSigTrade trade = createTrade(false);
        MuSigProtocol protocol = new MuSigSellerAsMakerProtocol(serviceProvider, trade);
        writeMarkerOnPersist(trade);
        stubSigning();
        long now = trade.getTakeOfferDate() + MuSigStepFailurePolicy.SETUP_TTL.toMillis();

        assertThat(MuSigSetupExpiry.endIfExpired(protocol, trade.getTakeOfferDate(), now)).isTrue();
        protocol.handle(createSetupTradeMessageC(trade));

        assertThat(trade.getTradeState()).isEqualTo(MuSigTradeState.FAILED);
        assertThat(trade.isCommitted()).isFalse();
        verify(tradeService, never()).persistDepositSigningMarker(eq(trade), any(), any());
        verify(blockingStub, never()).getPartialSignatures(any(PartialSignaturesRequest.class));
        verify(blockingStub, never()).signDepositTx(any(DepositTxSignatureRequest.class));
    }

    // step-failures.md rule 24 for the maker, the step first: the end of an expired setup waits for the SignDepositTx
    // of message C in flight. The C handler wrote the marker before its daemon call, so the end leaves the committed
    // maker alone
    @Test
    void givenSignDepositTxInFlight_whenTheExpiredSetupIsEnded_thenTheEndWaitsAndLeavesTheCommittedMaker()
            throws Exception {
        MuSigTrade trade = createTrade(false);
        MuSigProtocol protocol = new MuSigSellerAsMakerProtocol(serviceProvider, trade);
        writeMarkerOnPersist(trade);
        when(blockingStub.getPartialSignatures(any(PartialSignaturesRequest.class)))
                .thenReturn(partialSignaturesMessage());
        CountDownLatch signing = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        AtomicBoolean committedAtTheSigning = new AtomicBoolean();
        AtomicReference<Set<Event>> queueAtTheSigning = new AtomicReference<>();
        when(blockingStub.signDepositTx(any(DepositTxSignatureRequest.class))).thenAnswer(invocation -> {
            committedAtTheSigning.set(trade.isCommitted());
            queueAtTheSigning.set(Set.copyOf(trade.getEventQueue()));
            signing.countDown();
            release.await(10, SECONDS);
            return depositPsbt();
        });
        SetupTradeMessage_C message = createSetupTradeMessageC(trade);
        long expiryStart = trade.getTakeOfferDate();
        long now = expiryStart + MuSigStepFailurePolicy.SETUP_TTL.toMillis();
        ExecutorService threads = Executors.newFixedThreadPool(2);
        try {
            Future<?> step = threads.submit(() -> protocol.handle(message));
            assertThat(signing.await(10, SECONDS)).isTrue();

            AtomicReference<Thread> endThread = new AtomicReference<>();
            Future<Boolean> end = threads.submit(() -> {
                endThread.set(Thread.currentThread());
                return MuSigSetupExpiry.endIfExpired(protocol, expiryStart, now);
            });
            awaitWaitingOrBlocked(endThread);
            assertThat(end).isNotDone();

            release.countDown();
            assertThat(end.get(10, SECONDS)).isFalse();
            step.get(10, SECONDS);
        } finally {
            release.countDown();
            threads.shutdownNow();
        }
        assertThat(committedAtTheSigning).isTrue();
        assertThat(queueAtTheSigning.get()).containsExactly(message);
        assertThat(trade.isCommitted()).isTrue();
        assertThat(trade.getTradeState()).isEqualTo(MAKER_CREATED_PARTIAL_SIGNATURES_AND_SIGNED_DEPOSIT_TX);
        verify(networkService, times(1)).confidentialSend(any(SetupTradeMessage_D.class), any(), any());
        verify(networkService, never()).confidentialSend(any(MuSigReportErrorMessage.class), any(), any());
    }

    // step-failures.md rule 24 for the maker, before the marker: the step of message C is in flight from its first
    // daemon call, so an end of the expired setup which comes during GetPartialSignatures waits for the whole step.
    // The step then sets the marker through its guard and signs, and the end leaves the committed maker alone
    @Test
    void givenGetPartialSignaturesInFlight_whenTheExpiredSetupIsEnded_thenTheEndWaitsForTheWholeStep()
            throws Exception {
        MuSigTrade trade = createTrade(false);
        MuSigProtocol protocol = new MuSigSellerAsMakerProtocol(serviceProvider, trade);
        writeMarkerOnPersist(trade);
        CountDownLatch partialSigning = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        when(blockingStub.getPartialSignatures(any(PartialSignaturesRequest.class))).thenAnswer(invocation -> {
            partialSigning.countDown();
            release.await(10, SECONDS);
            return partialSignaturesMessage();
        });
        when(blockingStub.signDepositTx(any(DepositTxSignatureRequest.class))).thenReturn(depositPsbt());
        SetupTradeMessage_C message = createSetupTradeMessageC(trade);
        long expiryStart = trade.getTakeOfferDate();
        long now = expiryStart + MuSigStepFailurePolicy.SETUP_TTL.toMillis();
        ExecutorService threads = Executors.newFixedThreadPool(2);
        try {
            Future<?> step = threads.submit(() -> protocol.handle(message));
            assertThat(partialSigning.await(10, SECONDS)).isTrue();

            AtomicReference<Thread> endThread = new AtomicReference<>();
            Future<Boolean> end = threads.submit(() -> {
                endThread.set(Thread.currentThread());
                return MuSigSetupExpiry.endIfExpired(protocol, expiryStart, now);
            });
            awaitWaitingOrBlocked(endThread);
            assertThat(end).isNotDone();
            assertThat(trade.isCommitted()).isFalse();

            release.countDown();
            assertThat(end.get(10, SECONDS)).isFalse();
            step.get(10, SECONDS);
        } finally {
            release.countDown();
            threads.shutdownNow();
        }
        assertThat(trade.isCommitted()).isTrue();
        assertThat(trade.getTradeState()).isEqualTo(MAKER_CREATED_PARTIAL_SIGNATURES_AND_SIGNED_DEPOSIT_TX);
        verify(blockingStub, times(1)).signDepositTx(any(DepositTxSignatureRequest.class));
        verify(networkService, times(1)).confidentialSend(any(SetupTradeMessage_D.class), any(), any());
        verify(networkService, never()).confidentialSend(any(MuSigReportErrorMessage.class), any(), any());
    }

    // The wallet has its sync after it
    private SetupTradeMessage_C holdMessageCForTheSync(MuSigProtocol protocol, MuSigTrade trade) throws Exception {
        doThrow(new MuSigWalletNotSyncedException("wallet syncs")).doNothing()
                .when(tradeService).verifyWalletSyncedForSetup(trade);
        SetupTradeMessage_C message = createSetupTradeMessageC(trade, "first");
        protocol.handle(message);
        assertThat(trade.getEventQueue()).containsExactly(message);
        verifyNoInteractions(blockingStub);
        return message;
    }

    // During the first call only. Returns the steps which wait after that run
    private AtomicInteger runTheQueueDuringGetPartialSignatures(MuSigProtocol protocol) {
        AtomicInteger deferredDuringTheCall = new AtomicInteger();
        when(blockingStub.getPartialSignatures(any(PartialSignaturesRequest.class))).thenAnswer(invocation -> {
            protocol.continueTrade();
            deferredDuringTheCall.set(protocol.countDeferredSteps());
            return partialSignaturesMessage();
        }).thenReturn(partialSignaturesMessage());
        return deferredDuringTheCall;
    }

    private List<bisq.trade.protobuf.NonceSharesMessage> nonceSharesHandedOver() {
        ArgumentCaptor<PartialSignaturesRequest> requests = ArgumentCaptor.forClass(PartialSignaturesRequest.class);
        verify(blockingStub, atLeastOnce()).getPartialSignatures(requests.capture());
        return requests.getAllValues().stream()
                .map(PartialSignaturesRequest::getPeersNonceShares)
                .toList();
    }

    private static bisq.trade.protobuf.NonceSharesMessage nonceSharesOf(SetupTradeMessage_C message) {
        return bisq.trade.mu_sig.messages.grpc.NonceSharesMessage.from(message.getNonceShares()).toProto(true);
    }

    // Returns once the thread waits for the monitor of the protocol or in its wait for the step in flight
    private static void awaitWaitingOrBlocked(AtomicReference<Thread> thread) throws InterruptedException {
        long deadline = System.nanoTime() + SECONDS.toNanos(10);
        while (thread.get() == null || !EnumSet.of(Thread.State.BLOCKED, Thread.State.WAITING,
                Thread.State.TIMED_WAITING).contains(thread.get().getState())) {
            assertThat(System.nanoTime()).as("thread waits within 10 s").isLessThan(deadline);
            Thread.sleep(5);
        }
    }

    private static void recordIfUnderMonitor(Object monitor, String call, List<String> callsUnderTheMonitor) {
        if (Thread.holdsLock(monitor)) {
            callsUnderTheMonitor.add(call);
        }
    }

    private void writeMarkerOnPersist(MuSigTrade trade) {
        doAnswer(invocation -> {
            MuSigMarkerStepStub.writeAheadAndSetMarker(invocation);
            return null;
        }).when(tradeService).persistDepositSigningMarker(eq(trade), any(), any());
    }

    private void stubSigning() {
        when(blockingStub.getPartialSignatures(any(PartialSignaturesRequest.class)))
                .thenReturn(partialSignaturesMessage());
        when(blockingStub.signDepositTx(any(DepositTxSignatureRequest.class))).thenReturn(depositPsbt());
    }

    private static PartialSignaturesMessage partialSignaturesMessage() {
        ByteString scalar = ByteString.copyFrom(MuSigTestKeys.scalar(1));
        return PartialSignaturesMessage.newBuilder()
                .setPeersWarningTxBuyerInputPartialSignature(scalar)
                .setPeersWarningTxSellerInputPartialSignature(scalar)
                .setPeersRedirectTxInputPartialSignature(scalar)
                .setPeersClaimTxInputPartialSignature(scalar)
                .setSwapTxInputPartialSignature(ByteString.copyFrom(MuSigTestKeys.scalar(3)))
                .build();
    }

    private static DepositPsbt depositPsbt() {
        return DepositPsbt.newBuilder()
                .setDepositPsbt(ByteString.copyFrom(MuSigTestPsbts.psbt()))
                .build();
    }

    // The maker's message B with the maker's signature of the contract, which the taker verifies
    private SetupTradeMessage_B createSetupTradeMessageB(MuSigTrade trade) throws Exception {
        return createSetupTradeMessageB(trade, "message-b");
    }

    private SetupTradeMessage_B createSetupTradeMessageB(MuSigTrade trade, String messageId) throws Exception {
        return createSetupTradeMessageB(trade, messageId, MuSigProtocol.VERSION);
    }

    private SetupTradeMessage_B createSetupTradeMessageB(MuSigTrade trade, String messageId, String version)
            throws Exception {
        return new SetupTradeMessage_B(messageId,
                trade.getId(),
                version,
                makerNetworkId,
                takerNetworkId,
                trade.getContract(),
                contractService.signContract(trade.getContract(), makerKeyPair),
                PubKeyShares.from(bisq.trade.mu_sig.messages.grpc.PubKeySharesResponse.fromProto(
                        MuSigMakerSetupPathTest.makersPubKeySharesResponse())),
                NonceShares.from(bisq.trade.mu_sig.messages.grpc.NonceSharesMessage.fromProto(
                        MuSigMakerSetupPathTest.nonceSharesMessage())),
                Optional.of(MuSigMakerSetupPathTest.MAKERS_DEPOSIT_TX_FEE_RATE),
                Optional.of(MuSigMakerSetupPathTest.MAKERS_PREPARED_TX_FEE_RATE));
    }

    // The buyer (taker) sends its signatures with the Swap Tx signature redacted
    private SetupTradeMessage_C createSetupTradeMessageC(MuSigTrade trade) throws Exception {
        return createSetupTradeMessageC(trade, "message-c");
    }

    private SetupTradeMessage_C createSetupTradeMessageC(MuSigTrade trade, String messageId) throws Exception {
        return createSetupTradeMessageC(trade, messageId, MuSigProtocol.VERSION);
    }

    private SetupTradeMessage_C createSetupTradeMessageC(MuSigTrade trade, String messageId, String version)
            throws Exception {
        return createSetupTradeMessageC(trade, messageId, version, MuSigMakerSetupPathTest.nonceSharesMessage());
    }

    // With other nonce shares than the message of the helpers above
    private SetupTradeMessage_C createOtherSetupTradeMessageC(MuSigTrade trade, String messageId) throws Exception {
        bisq.trade.protobuf.NonceSharesMessage nonceShares = MuSigMakerSetupPathTest.nonceSharesMessage();
        return createSetupTradeMessageC(trade, messageId, MuSigProtocol.VERSION, nonceShares.toBuilder()
                .setSellersClaimTxInputNonceShare(nonceShares.getBuyersClaimTxInputNonceShare())
                .build());
    }

    private SetupTradeMessage_C createSetupTradeMessageC(MuSigTrade trade,
                                                         String messageId,
                                                         String version,
                                                         bisq.trade.protobuf.NonceSharesMessage nonceShares)
            throws Exception {
        ByteString scalar = ByteString.copyFrom(MuSigTestKeys.scalar(1));
        PartialSignatures partialSignatures = PartialSignatures.fromProto(bisq.trade.protobuf.PartialSignatures.newBuilder()
                .setPeersWarningTxBuyerInputPartialSignature(scalar)
                .setPeersWarningTxSellerInputPartialSignature(scalar)
                .setPeersRedirectTxInputPartialSignature(scalar)
                .setPeersClaimTxInputPartialSignature(scalar)
                .build());
        return new SetupTradeMessage_C(messageId,
                trade.getId(),
                version,
                takerNetworkId,
                makerNetworkId,
                NonceShares.from(bisq.trade.mu_sig.messages.grpc.NonceSharesMessage.fromProto(nonceShares)),
                partialSignatures);
    }

    // The maker sells. The taker waits for message B with its own contract signature; the maker waits for message C
    // with its nonce shares
    private MuSigTrade createTrade(boolean isTaker) throws Exception {
        PaymentMethod<?> paymentMethod = FiatPaymentMethod.fromPaymentRail(FiatPaymentRail.NATIONAL_BANK);
        Market market = new Market("BTC", "EUR", "Bitcoin", "Euro");
        MarketPriceSpec priceSpec = new MarketPriceSpec();
        MuSigOffer offer = new MuSigOffer("setup-wallet-sync-offer",
                makerNetworkId,
                Direction.SELL,
                market,
                new BaseSideFixedAmountSpec(100_000),
                priceSpec,
                List.of(paymentMethod),
                List.of(new CollateralOption(0.25, 0.25)),
                MuSigProtocol.VERSION);
        PaymentMethodSpec<?> paymentMethodSpec =
                PaymentMethodSpecUtil.createPaymentMethodSpec(paymentMethod, market.getQuoteCurrencyCode());
        MuSigContract contract = new MuSigContract(System.currentTimeMillis(),
                offer,
                takerNetworkId,
                100_000,
                3_500_000,
                paymentMethodSpec,
                new byte[20],
                Optional.empty(),
                Optional.empty(),
                priceSpec,
                0,
                MuSigTestTrades.SNAPSHOT.getHeight(),
                MuSigTestTrades.SNAPSHOT.getHash());
        KeyPair myKeyPair = isTaker ? takerKeyPair : makerKeyPair;
        NetworkId myNetworkId = isTaker ? takerNetworkId : makerNetworkId;
        Identity myIdentity = new Identity("my-identity",
                myNetworkId,
                new KeyBundle("my-key-bundle",
                        myKeyPair,
                        TorKeyGeneration.generateKeyPair(),
                        I2PKeyGeneration.generateKeyPair()));
        MuSigTrade created = new MuSigTrade(contract,
                isTaker,
                isTaker,
                myIdentity,
                offer,
                takerNetworkId,
                makerNetworkId);
        MuSigTrade trade = MuSigTrade.fromProto(created.toProto(false).toBuilder()
                .setState((isTaker ? TAKER_INITIALIZED_TRADE : MAKER_INITIALIZED_TRADE_AND_CREATED_NONCE_SHARES).name())
                .build());
        trade.setProtocolVersion(MuSigProtocol.VERSION);
        trade.setBurningmanSnapshot(MuSigTestTrades.SNAPSHOT);
        if (isTaker) {
            trade.getMyself().getContractSignatureData().set(contractService.signContract(contract, takerKeyPair));
            // The taker's daemon gave the ranges of message A, which message B's rates must lie in
            trade.getMyself().setMyPubKeySharesResponse(bisq.trade.mu_sig.messages.grpc.PubKeySharesResponse.fromProto(
                    MuSigMakerSetupPathTest.makersPubKeySharesResponse().toBuilder()
                            .clearDepositTxFeeRate()
                            .clearPreparedTxFeeRate()
                            .setDepositTxFeeRateRange(bisq.trade.protobuf.FeeRateBounds.newBuilder()
                                    .setMinSatPerKwu(MuSigMakerSetupPathTest.TAKERS_DEPOSIT_TX_FEE_RATE_RANGE.min())
                                    .setMaxSatPerKwu(MuSigMakerSetupPathTest.TAKERS_DEPOSIT_TX_FEE_RATE_RANGE.max()))
                            .setPreparedTxFeeRateRange(bisq.trade.protobuf.FeeRateBounds.newBuilder()
                                    .setMinSatPerKwu(MuSigMakerSetupPathTest.TAKERS_PREPARED_TX_FEE_RATE_RANGE.min())
                                    .setMaxSatPerKwu(MuSigMakerSetupPathTest.TAKERS_PREPARED_TX_FEE_RATE_RANGE.max()))
                            .build()));
        } else {
            trade.getMyself().setMyNonceSharesMessage(bisq.trade.mu_sig.messages.grpc.NonceSharesMessage.fromProto(
                    MuSigMakerSetupPathTest.nonceSharesMessage()));
        }
        return trade;
    }

    private static NetworkId createNetworkId(KeyPair keyPair, int port, String keyId) {
        AddressByTransportTypeMap addresses = new AddressByTransportTypeMap(Map.of(
                TransportType.CLEAR, new ClearnetAddress("127.0.0.1", port)));
        return new NetworkId(addresses, new PubKey(keyPair.getPublic(), keyId));
    }
}

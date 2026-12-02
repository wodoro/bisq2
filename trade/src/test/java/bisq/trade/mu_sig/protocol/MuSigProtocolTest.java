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

import bisq.account.accounts.fiat.NationalBankAccountPayload;
import bisq.account.payment_method.PaymentMethod;
import bisq.account.payment_method.PaymentMethodSpec;
import bisq.account.payment_method.PaymentMethodSpecUtil;
import bisq.account.payment_method.fiat.FiatPaymentMethod;
import bisq.account.payment_method.fiat.FiatPaymentRail;
import bisq.chat.ChatService;
import bisq.chat.mu_sig.open_trades.MuSigOpenTradeChannelService;
import bisq.common.data.ByteArray;
import bisq.common.fsm.Event;
import bisq.common.market.Market;
import bisq.common.mu_sig.MusigdOutcome;
import bisq.common.mu_sig.MusigdReason;
import bisq.common.network.AddressByTransportTypeMap;
import bisq.common.network.ClearnetAddress;
import bisq.common.network.TransportType;
import bisq.common.proto.UnresolvableProtobufException;
import bisq.common.util.StringUtils;
import bisq.contract.ContractService;
import bisq.contract.mu_sig.MuSigContract;
import bisq.identity.Identity;
import bisq.musigd.protobuf.Outcome;
import bisq.musigd.protobuf.Reason;
import bisq.network.NetworkService;
import bisq.network.SendMessageResult;
import bisq.network.identity.NetworkId;
import bisq.network.identity.NetworkIdWithKeyPair;
import bisq.offer.Direction;
import bisq.offer.amount.spec.BaseSideFixedAmountSpec;
import bisq.offer.mu_sig.MuSigOffer;
import bisq.offer.options.CollateralOption;
import bisq.offer.price.spec.MarketPriceSpec;
import bisq.security.keys.I2PKeyGeneration;
import bisq.security.keys.KeyBundle;
import bisq.security.keys.KeyGeneration;
import bisq.security.keys.PubKey;
import bisq.security.keys.TorKeyGeneration;
import bisq.security.pow.ProofOfWork;
import bisq.support.mediation.MediationPayoutDistributionType;
import bisq.support.mediation.MediationResultReason;
import bisq.support.mediation.mu_sig.MuSigMediationResult;
import bisq.support.mediation.mu_sig.MuSigMediationResultService;
import bisq.trade.MuSigDisputeState;
import bisq.trade.ServiceProvider;
import bisq.trade.TestLogs;
import bisq.trade.exceptions.TradeProtocolFailure;
import bisq.trade.mu_sig.MuSigCustomPayoutPartyData;
import bisq.trade.mu_sig.MuSigDaemonClosure;
import bisq.trade.mu_sig.MuSigDaemonProblem;
import bisq.trade.mu_sig.MuSigDaemonTradeStatus;
import bisq.trade.mu_sig.MuSigStepDecision;
import bisq.trade.mu_sig.MuSigTestKeys;
import bisq.trade.mu_sig.MuSigTestPsbts;
import bisq.trade.mu_sig.MuSigTrade;
import bisq.trade.mu_sig.MuSigTradePersistenceException;
import bisq.trade.mu_sig.MuSigTradeService;
import bisq.trade.mu_sig.MuSigWalletNotSyncedException;
import bisq.trade.mu_sig.MusigdTestFailures;
import bisq.trade.mu_sig.PeerCustomPayoutPsbt;
import bisq.trade.mu_sig.events.blockchain.DepositTxConfirmedEvent;
import bisq.trade.mu_sig.events.buyer.PaymentInitiatedEvent;
import bisq.trade.mu_sig.events.mediation.CustomPayoutClosedEvent;
import bisq.trade.mu_sig.events.mediation.CustomPayoutFinalizationEvent;
import bisq.trade.mu_sig.events.mediation.MediationResultAcceptedEvent;
import bisq.trade.mu_sig.events.mediation.MediationResultRejectedEvent;
import bisq.trade.mu_sig.events.seller.PaymentReceiptConfirmedEvent;
import bisq.trade.mu_sig.events.seller.SellersCloseTradeTimeoutEvent;
import bisq.trade.mu_sig.events.taker.PublishDepositTxEvent;
import bisq.trade.mu_sig.events.warning_path.MuSigWarningPathEvent;
import bisq.trade.mu_sig.events.warning_path.OwnClaimClosedEvent;
import bisq.trade.mu_sig.events.warning_path.OwnRedirectClosedEvent;
import bisq.trade.mu_sig.events.warning_path.OwnWarningTxPostedEvent;
import bisq.trade.mu_sig.events.warning_path.PeersClaimClosedEvent;
import bisq.trade.mu_sig.events.warning_path.PeersRedirectClosedEvent;
import bisq.trade.mu_sig.events.warning_path.PeersWarningTxSeenEvent;
import bisq.trade.mu_sig.events.warning_path.PenaltyClosedEvent;
import bisq.trade.mu_sig.handler.MuSigStepGuard;
import bisq.trade.mu_sig.messages.grpc.CloseTradeResponse;
import bisq.trade.mu_sig.messages.grpc.CustomCloseTradeResponse;
import bisq.trade.mu_sig.messages.grpc.CustomPayoutPsbt;
import bisq.trade.mu_sig.messages.network.CooperativeClosureMessage_G;
import bisq.trade.mu_sig.messages.network.MuSigCustomPayoutPsbtMessage;
import bisq.trade.mu_sig.messages.network.MuSigMediationResultRejectionMessage;
import bisq.trade.mu_sig.messages.network.MuSigReportErrorMessage;
import bisq.trade.mu_sig.messages.network.PaymentReceivedMessage_F;
import bisq.trade.mu_sig.messages.network.SendAccountPayloadAndDepositTxMessage;
import bisq.trade.mu_sig.messages.network.SetupTradeMessage_D;
import bisq.trade.mu_sig.messages.network.mu_sig_data.PartialSignatures;
import bisq.trade.mu_sig.messages.network.mu_sig_data.SwapTxSignature;
import bisq.trade.protobuf.CloseTradeRequest;
import bisq.trade.protobuf.CustomCloseTradeRequest;
import bisq.trade.protobuf.CustomPayoutPreview;
import bisq.trade.protobuf.CustomPayoutPsbtRequest;
import bisq.trade.protobuf.DepositTxSignatureRequest;
import bisq.trade.protobuf.GetTradeStatusRequest;
import bisq.trade.protobuf.MusigGrpc;
import bisq.trade.protobuf.PartialSignaturesRequest;
import bisq.trade.protobuf.PublishDepositTxRequest;
import bisq.trade.protobuf.SwapTxSignatureRequest;
import bisq.trade.protobuf.TradeStatus;
import bisq.trade.protobuf.TxConfirmationStatus;
import bisq.user.UserService;
import bisq.user.banned.BannedUserService;
import bisq.user.profile.UserProfile;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.classic.spi.ThrowableProxyUtil;
import com.google.protobuf.ByteString;
import io.grpc.Status;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;

import java.io.IOException;
import java.security.GeneralSecurityException;
import java.security.KeyPair;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BiFunction;
import java.util.stream.Stream;

import static bisq.trade.mu_sig.protocol.MuSigTradeState.BUYER_CLOSED_TRADE;
import static bisq.trade.mu_sig.protocol.MuSigTradeState.BUYER_FORCE_CLOSED_TRADE;
import static bisq.trade.mu_sig.protocol.MuSigTradeState.BUYER_INITIATED_PAYMENT;
import static bisq.trade.mu_sig.protocol.MuSigTradeState.CUSTOM_PAYOUT_CLOSED_TRADE;
import static bisq.trade.mu_sig.protocol.MuSigTradeState.CUSTOM_PAYOUT_SIGNED;
import static bisq.trade.mu_sig.protocol.MuSigTradeState.DEPOSIT_TX_CONFIRMED;
import static bisq.trade.mu_sig.protocol.MuSigTradeState.FAILED;
import static bisq.trade.mu_sig.protocol.MuSigTradeState.FAILED_AT_PEER;
import static bisq.trade.mu_sig.protocol.MuSigTradeState.MAKER_CREATED_PARTIAL_SIGNATURES_AND_SIGNED_DEPOSIT_TX;
import static bisq.trade.mu_sig.protocol.MuSigTradeState.MAKER_RECEIVED_ACCOUNT_PAYLOAD_AND_DEPOSIT_TX;
import static bisq.trade.mu_sig.protocol.MuSigTradeState.OWN_WARNING_TX_POSTED;
import static bisq.trade.mu_sig.protocol.MuSigTradeState.PEERS_WARNING_TX_SEEN;
import static bisq.trade.mu_sig.protocol.MuSigTradeState.SELLER_CONFIRMED_PAYMENT_RECEIPT;
import static bisq.trade.mu_sig.protocol.MuSigTradeState.SELLER_FORCE_CLOSED_TRADE;
import static bisq.trade.mu_sig.protocol.MuSigTradeState.SELLER_RECEIVED_INITIATED_PAYMENT_MESSAGE;
import static bisq.trade.mu_sig.protocol.MuSigTradeState.TAKER_CREATED_NONCE_SHARES_AND_PARTIAL_SIGNATURES;
import static bisq.trade.mu_sig.protocol.MuSigTradeState.TAKER_RECEIVED_ACCOUNT_PAYLOAD;
import static bisq.trade.mu_sig.protocol.MuSigTradeState.TAKER_SIGNED_AND_PUBLISHED_DEPOSIT_TX;
import static bisq.trade.mu_sig.protocol.MuSigTradeState.TAKER_SIGNED_DEPOSIT_TX;
import static java.util.concurrent.TimeUnit.SECONDS;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class MuSigProtocolTest {
    private MuSigTradeService tradeService;
    private MusigGrpc.MusigBlockingStub blockingStub;
    private ServiceProvider serviceProvider;
    private NetworkService networkService;

    @BeforeEach
    void setUp() {
        tradeService = mock(MuSigTradeService.class);
        blockingStub = mock(MusigGrpc.MusigBlockingStub.class);
        serviceProvider = mock(ServiceProvider.class);
        networkService = mock(NetworkService.class);
        UserService userService = mock(UserService.class);
        BannedUserService bannedUserService = mock(BannedUserService.class);
        ChatService chatService = mock(ChatService.class);
        MuSigOpenTradeChannelService openTradeChannelService = mock(MuSigOpenTradeChannelService.class);
        when(serviceProvider.getMuSigTradeService()).thenReturn(tradeService);
        when(tradeService.getMusigBlockingStub()).thenReturn(blockingStub);
        when(serviceProvider.getNetworkService()).thenReturn(networkService);
        when(serviceProvider.getUserService()).thenReturn(userService);
        when(userService.getBannedUserService()).thenReturn(bannedUserService);
        when(serviceProvider.getChatService()).thenReturn(chatService);
        when(chatService.getMuSigOpenTradeChannelService()).thenReturn(openTradeChannelService);
        when(openTradeChannelService.findChannelByTradeId(any())).thenReturn(Optional.empty());
        when(networkService.confidentialSend(any(), any(), any()))
                .thenReturn(CompletableFuture.completedFuture(new SendMessageResult()));
    }

    @Test
    void givenQueuedPaymentReceivedMessage_whenStateBecomesEligible_thenClosesNormallyOnReplay()
            throws UnresolvableProtobufException {
        MuSigTrade trade = withPeersAccountData(copyTradeWithState(createTrade(), DEPOSIT_TX_CONFIRMED));
        MuSigProtocol protocol = new MuSigBuyerAsMakerProtocol(serviceProvider, trade);
        PaymentReceivedMessage_F paymentReceivedMessage = createPaymentReceivedMessage(trade);
        when(blockingStub.getPartialSignatures(any(PartialSignaturesRequest.class)))
                .thenReturn(bisq.trade.protobuf.PartialSignaturesMessage.newBuilder()
                        .setPeersWarningTxBuyerInputPartialSignature(ByteString.copyFrom(MuSigTestKeys.scalar(1)))
                        .setPeersWarningTxSellerInputPartialSignature(ByteString.copyFrom(MuSigTestKeys.scalar(1)))
                        .setPeersRedirectTxInputPartialSignature(ByteString.copyFrom(MuSigTestKeys.scalar(1)))
                        .setPeersClaimTxInputPartialSignature(ByteString.copyFrom(MuSigTestKeys.scalar(1)))
                        .setSwapTxInputPartialSignature(ByteString.copyFrom(MuSigTestKeys.scalar(3)))
                        .build());
        CloseTradeResponse closeTradeResponse = stubNormalTradeClosure();

        protocol.handle(paymentReceivedMessage);

        assertThat(trade.getTradeState()).isEqualTo(DEPOSIT_TX_CONFIRMED);
        assertThat(trade.getEventQueue()).containsExactly(paymentReceivedMessage);

        protocol.handle(new PaymentInitiatedEvent());

        assertThat(trade.getTradeState()).isEqualTo(BUYER_CLOSED_TRADE);
        assertThat(trade.getEventQueue()).isEmpty();
        assertThat(trade.getMyself().getMyCloseTradeResponse()).contains(closeTradeResponse);
        verify(blockingStub).closeTrade(any(CloseTradeRequest.class));
    }

    // Fsm.handle removes an applied event from the queue after it set the new state, so the acceptance is still queued
    // during the state callbacks (no state observer asks whether it is pending). Once handle returned, neither a fresh
    // acceptance nor one retried from the queue is pending, so the trade service accepts no second one
    @Test
    void givenAcceptanceAppliedFreshOrFromTheQueue_whenHandleReturned_thenNoAcceptanceIsPending()
            throws UnresolvableProtobufException {
        MuSigTrade freshTrade = copyTradeWithState(createTrade(true, false), BUYER_INITIATED_PAYMENT);
        MuSigProtocol freshProtocol = new MuSigBuyerAsMakerProtocol(serviceProvider, freshTrade);
        stubCustomPayoutSigning(freshTrade);

        freshProtocol.handle(new MediationResultAcceptedEvent());

        assertThat(freshTrade.getTradeState()).isEqualTo(CUSTOM_PAYOUT_SIGNED);
        synchronized (freshProtocol) {
            assertThat(freshProtocol.isMediationResultAcceptancePending()).isFalse();
        }

        MuSigTrade keptTrade = copyTradeWithState(createTrade(true, false), BUYER_INITIATED_PAYMENT);
        MuSigProtocol keptProtocol = new MuSigBuyerAsMakerProtocol(serviceProvider, keptTrade);
        CustomPayoutPsbt customPayoutPsbt = stubCustomPayoutSigning(keptTrade);
        when(blockingStub.signCustomPayoutTx(any(CustomPayoutPsbtRequest.class)))
                .thenThrow(MusigdTestFailures.retryable())
                .thenReturn(customPayoutPsbt.toProto(false));
        keptProtocol.handle(new MediationResultAcceptedEvent());
        assertThat(keptTrade.getEventQueue()).singleElement().isInstanceOf(MediationResultAcceptedEvent.class);
        synchronized (keptProtocol) {
            assertThat(keptProtocol.isMediationResultAcceptancePending()).isTrue();
        }

        keptProtocol.continueTrade();

        assertThat(keptTrade.getTradeState()).isEqualTo(CUSTOM_PAYOUT_SIGNED);
        assertThat(keptTrade.getEventQueue()).isEmpty();
        synchronized (keptProtocol) {
            assertThat(keptProtocol.isMediationResultAcceptancePending()).isFalse();
        }
    }

    @Test
    void givenBuyerAcceptsMediationFirst_whenPaymentReceivedMessageArrives_thenKeepsCustomPayoutPath()
            throws UnresolvableProtobufException {
        MuSigTrade trade = copyTradeWithState(createTrade(true, false), BUYER_INITIATED_PAYMENT);
        MuSigProtocol protocol = new MuSigBuyerAsMakerProtocol(serviceProvider, trade);
        PaymentReceivedMessage_F paymentReceivedMessage = createPaymentReceivedMessage(trade);
        stubCustomPayoutSigning(trade);

        protocol.handle(new MediationResultAcceptedEvent());

        assertThat(trade.getTradeState()).isEqualTo(CUSTOM_PAYOUT_SIGNED);

        protocol.handle(paymentReceivedMessage);

        assertThat(trade.getTradeState()).isEqualTo(CUSTOM_PAYOUT_SIGNED);
        assertThat(trade.getEventQueue()).isEmpty();
        verify(blockingStub, times(1)).signCustomPayoutTx(any(CustomPayoutPsbtRequest.class));
        verify(blockingStub, never()).closeTrade(any(CloseTradeRequest.class));
    }

    @Test
    void givenPaymentReceivedMessageQueuedAtDepositConfirmation_whenBuyerAcceptsMediation_thenConsumesMessage()
            throws UnresolvableProtobufException {
        MuSigTrade trade = copyTradeWithState(createTrade(true, false), DEPOSIT_TX_CONFIRMED);
        MuSigProtocol protocol = new MuSigBuyerAsMakerProtocol(serviceProvider, trade);
        PaymentReceivedMessage_F paymentReceivedMessage = createPaymentReceivedMessage(trade);
        stubCustomPayoutSigning(trade);

        protocol.handle(paymentReceivedMessage);

        assertThat(trade.getTradeState()).isEqualTo(DEPOSIT_TX_CONFIRMED);
        assertThat(trade.getEventQueue()).containsExactly(paymentReceivedMessage);

        protocol.handle(new MediationResultAcceptedEvent());

        assertThat(trade.getTradeState()).isEqualTo(CUSTOM_PAYOUT_SIGNED);
        assertThat(trade.getEventQueue()).isEmpty();
        verify(blockingStub, times(1)).signCustomPayoutTx(any(CustomPayoutPsbtRequest.class));
        verify(blockingStub, never()).closeTrade(any(CloseTradeRequest.class));
    }

    // bisq-musig ADR-0006 D1: a peer PSBT of another tx means that the traders signed different payouts. The own PSBT
    // is stored, but sending it would only give the peer a second payout to choose from
    @Test
    void givenMismatchingPeerPsbt_whenMediationResultAccepted_thenCommitsWithoutSendingLocalPsbt()
            throws UnresolvableProtobufException {
        MuSigTrade trade = copyTradeWithState(createTrade(true, false), BUYER_INITIATED_PAYMENT);
        MuSigProtocol protocol = new MuSigBuyerAsMakerProtocol(serviceProvider, trade);
        trade.getPeer().setPeersCustomPayoutPsbt(
                new PeerCustomPayoutPsbt(MuSigTestPsbts.OTHER_TX_ID, MuSigTestPsbts.otherTxPsbt()));
        CustomPayoutPsbt customPayoutPsbt = stubCustomPayoutSigning(trade);

        protocol.handle(new MediationResultAcceptedEvent());

        assertThat(trade.getTradeState()).isEqualTo(CUSTOM_PAYOUT_SIGNED);
        assertThat(trade.getMyself().getCustomPayoutData())
                .flatMap(MuSigCustomPayoutPartyData::getMyCustomPayoutPsbt)
                .contains(customPayoutPsbt);
        verify(networkService, never()).confidentialSend(any(), any(), any());
        verify(blockingStub, never()).customCloseTrade(any(CustomCloseTradeRequest.class));
        verify(tradeService, times(1)).persist();
    }

    @Test
    void givenNoPeerPsbt_whenMediationResultAccepted_thenCommitsBeforeSendingLocalPsbt()
            throws UnresolvableProtobufException {
        MuSigTrade trade = copyTradeWithState(createTrade(true, false), BUYER_INITIATED_PAYMENT);
        MuSigProtocol protocol = new MuSigBuyerAsMakerProtocol(serviceProvider, trade);
        CustomPayoutPsbt customPayoutPsbt = stubCustomPayoutSigning(trade);
        AtomicBoolean messageSent = new AtomicBoolean();
        when(networkService.confidentialSend(any(), any(), any()))
                .thenAnswer(invocation -> {
                    assertThat(trade.getMyself().getCustomPayoutData())
                            .flatMap(MuSigCustomPayoutPartyData::getMyCustomPayoutPsbt)
                            .contains(customPayoutPsbt);
                    messageSent.set(true);
                    return CompletableFuture.completedFuture(new SendMessageResult());
                });

        protocol.handle(new MediationResultAcceptedEvent());

        assertThat(trade.getTradeState()).isEqualTo(CUSTOM_PAYOUT_SIGNED);
        assertThat(messageSent).isTrue();
        ArgumentCaptor<MuSigCustomPayoutPsbtMessage> messageCaptor =
                ArgumentCaptor.forClass(MuSigCustomPayoutPsbtMessage.class);
        ArgumentCaptor<NetworkId> receiverCaptor = ArgumentCaptor.forClass(NetworkId.class);
        ArgumentCaptor<NetworkIdWithKeyPair> senderCaptor =
                ArgumentCaptor.forClass(NetworkIdWithKeyPair.class);
        verify(networkService).confidentialSend(
                messageCaptor.capture(), receiverCaptor.capture(), senderCaptor.capture());
        MuSigCustomPayoutPsbtMessage message = messageCaptor.getValue();
        assertThat(message.getTradeId()).isEqualTo(trade.getId());
        assertThat(message.getProtocolVersion()).isEqualTo(trade.getProtocolVersion());
        assertThat(message.getSender()).isEqualTo(trade.getMyself().getNetworkId());
        assertThat(message.getReceiver()).isEqualTo(trade.getPeer().getNetworkId());
        assertThat(message.getMediationResultHash()).containsExactly(
                MuSigMediationResultService.getMediationResultHash(
                        trade.getTradeDispute().getMuSigMediationResult().orElseThrow()));
        assertThat(message.getTxId()).isEqualTo(customPayoutPsbt.getTxId());
        assertThat(message.getPsbt()).containsExactly(customPayoutPsbt.getPsbt());
        assertThat(receiverCaptor.getValue()).isEqualTo(trade.getPeer().getNetworkId());
        assertThat(senderCaptor.getValue()).isEqualTo(trade.getMyIdentity().getNetworkIdWithKeyPair());
        verify(tradeService, times(1)).persist();
    }

    @Test
    void givenBuyerClosesNormallyFirst_whenMediationResultAccepted_thenKeepsNormalClosePath()
            throws UnresolvableProtobufException {
        MuSigTrade trade = copyTradeWithState(createTrade(true, false), BUYER_INITIATED_PAYMENT);
        MuSigProtocol protocol = new MuSigBuyerAsMakerProtocol(serviceProvider, trade);
        PaymentReceivedMessage_F paymentReceivedMessage = createPaymentReceivedMessage(trade);
        setCustomPayoutMediationResult(trade);
        CloseTradeResponse closeTradeResponse = stubNormalTradeClosure();

        protocol.handle(paymentReceivedMessage);

        assertThat(trade.getTradeState()).isEqualTo(BUYER_CLOSED_TRADE);

        protocol.handle(new MediationResultAcceptedEvent());

        assertThat(trade.getTradeState()).isEqualTo(BUYER_CLOSED_TRADE);
        assertThat(trade.getEventQueue()).isEmpty();
        assertThat(trade.getMyself().getMyCloseTradeResponse()).contains(closeTradeResponse);
        verify(blockingStub).closeTrade(any(CloseTradeRequest.class));
        verify(blockingStub, never()).signCustomPayoutTx(any(CustomPayoutPsbtRequest.class));
    }

    @Test
    void givenSellerAcceptsMediationFirst_whenPaymentReceiptConfirmed_thenKeepsCustomPayoutPath()
            throws UnresolvableProtobufException {
        MuSigTrade sellerTrade = withPeersAccountData(copyTradeWithState(
                createTrade(false, false),
                SELLER_RECEIVED_INITIATED_PAYMENT_MESSAGE));
        MuSigProtocol sellerProtocol = new MuSigSellerAsMakerProtocol(serviceProvider, sellerTrade);
        stubCustomPayoutSigning(sellerTrade);

        sellerProtocol.handle(new MediationResultAcceptedEvent());
        sellerProtocol.handle(new PaymentReceiptConfirmedEvent());

        assertThat(sellerTrade.getTradeState()).isEqualTo(CUSTOM_PAYOUT_SIGNED);
        assertThat(sellerTrade.getEventQueue()).isEmpty();
        verify(blockingStub, times(1)).signCustomPayoutTx(any(CustomPayoutPsbtRequest.class));
        verify(blockingStub, never()).signSwapTx(any(SwapTxSignatureRequest.class));
    }

    // The seller's daemon answers SignSwapTx without the key share for the buyer's output: the step fails before the
    // close timeout starts and before the response is stored, as the buyer's message F handler does
    @Test
    void givenSwapTxResponseWithoutKeyShare_whenPaymentReceiptConfirmed_thenNothingIsStoredOrStarted()
            throws UnresolvableProtobufException {
        MuSigTrade sellerTrade = withPeersAccountData(copyTradeWithState(
                createTrade(false, false),
                SELLER_RECEIVED_INITIATED_PAYMENT_MESSAGE));
        MuSigProtocol sellerProtocol = new MuSigSellerAsMakerProtocol(serviceProvider, sellerTrade);
        when(blockingStub.signSwapTx(any(SwapTxSignatureRequest.class)))
                .thenReturn(bisq.trade.protobuf.SwapTxSignatureResponse.getDefaultInstance());

        try {
            sellerProtocol.handle(new PaymentReceiptConfirmedEvent());
        } catch (RuntimeException ignored) {
            // The FSM may rethrow after its error handling; only the effects matter here
        }

        assertThat(sellerTrade.getTradeState()).isNotEqualTo(SELLER_CONFIRMED_PAYMENT_RECEIPT);
        assertThat(sellerTrade.getMyself().getMySwapTxSignatureResponse()).isEmpty();
        verify(tradeService, never()).startCloseTradeTimeout(any(), any());
    }

    @Test
    void givenConcurrentBuyerSettlementEvents_whenHandled_thenExactlyOnePathWins() throws Exception {
        MuSigTrade trade = copyTradeWithState(createTrade(true, false), BUYER_INITIATED_PAYMENT);
        MuSigProtocol protocol = new MuSigBuyerAsMakerProtocol(serviceProvider, trade);
        PaymentReceivedMessage_F paymentReceivedMessage = createPaymentReceivedMessage(trade);
        stubCustomPayoutSigning(trade);
        stubNormalTradeClosure();
        ExecutorService executor = Executors.newFixedThreadPool(2);
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);
        try {
            Future<?> customPayoutResult = executor.submit(() -> {
                ready.countDown();
                assertThat(start.await(5, SECONDS)).isTrue();
                protocol.handle(new MediationResultAcceptedEvent());
                return null;
            });
            Future<?> normalCloseResult = executor.submit(() -> {
                ready.countDown();
                assertThat(start.await(5, SECONDS)).isTrue();
                protocol.handle(paymentReceivedMessage);
                return null;
            });

            assertThat(ready.await(5, SECONDS)).isTrue();
            start.countDown();
            customPayoutResult.get(5, SECONDS);
            normalCloseResult.get(5, SECONDS);

            assertThat(trade.getTradeState()).isIn(CUSTOM_PAYOUT_SIGNED, BUYER_CLOSED_TRADE);
            assertThat(trade.getEventQueue()).isEmpty();
            if (trade.getTradeState() == CUSTOM_PAYOUT_SIGNED) {
                verify(blockingStub, times(1)).signCustomPayoutTx(any(CustomPayoutPsbtRequest.class));
                verify(blockingStub, never()).closeTrade(any(CloseTradeRequest.class));
            } else {
                verify(blockingStub, times(1)).closeTrade(any(CloseTradeRequest.class));
                verify(blockingStub, never()).signCustomPayoutTx(any(CustomPayoutPsbtRequest.class));
            }
        } finally {
            executor.shutdownNow();
        }
    }

    // The race above covers one order per run; these two fix each order, so that both paths are checked on every run
    @Test
    void givenAcceptedMediationResultFirst_whenPaymentReceivedFollows_thenTheCustomPayoutWins() throws Exception {
        MuSigTrade trade = copyTradeWithState(createTrade(true, false), BUYER_INITIATED_PAYMENT);
        MuSigProtocol protocol = new MuSigBuyerAsMakerProtocol(serviceProvider, trade);
        PaymentReceivedMessage_F paymentReceivedMessage = createPaymentReceivedMessage(trade);
        stubCustomPayoutSigning(trade);
        stubNormalTradeClosure();

        protocol.handle(new MediationResultAcceptedEvent());
        protocol.handle(paymentReceivedMessage);

        assertThat(trade.getTradeState()).isEqualTo(CUSTOM_PAYOUT_SIGNED);
        assertThat(trade.getEventQueue()).isEmpty();
        verify(blockingStub, times(1)).signCustomPayoutTx(any(CustomPayoutPsbtRequest.class));
        verify(blockingStub, never()).closeTrade(any(CloseTradeRequest.class));
    }

    @Test
    void givenPaymentReceivedFirst_whenTheMediationResultIsAcceptedAfterwards_thenTheNormalCloseWins() throws Exception {
        MuSigTrade trade = copyTradeWithState(createTrade(true, false), BUYER_INITIATED_PAYMENT);
        MuSigProtocol protocol = new MuSigBuyerAsMakerProtocol(serviceProvider, trade);
        PaymentReceivedMessage_F paymentReceivedMessage = createPaymentReceivedMessage(trade);
        stubCustomPayoutSigning(trade);
        stubNormalTradeClosure();

        protocol.handle(paymentReceivedMessage);
        protocol.handle(new MediationResultAcceptedEvent());

        assertThat(trade.getTradeState()).isEqualTo(BUYER_CLOSED_TRADE);
        assertThat(trade.getEventQueue()).isEmpty();
        verify(blockingStub, times(1)).closeTrade(any(CloseTradeRequest.class));
        verify(blockingStub, never()).signCustomPayoutTx(any(CustomPayoutPsbtRequest.class));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("customPayoutAcceptanceTransitionCases")
    void givenEligibleTradeState_whenMediationResultAccepted_thenTransitionsToCustomPayoutSigned(
            CustomPayoutAcceptanceTransitionCase testCase) throws UnresolvableProtobufException {
        MuSigTrade trade = copyTradeWithState(
                createTrade(testCase.isBuyer(), testCase.isTaker()),
                testCase.sourceState());
        CustomPayoutPsbt customPayoutPsbt = stubCustomPayoutSigning(trade);
        MuSigProtocol protocol = testCase.protocolFactory().apply(serviceProvider, trade);

        protocol.handle(new MediationResultAcceptedEvent());

        assertThat(trade.getTradeState()).isEqualTo(CUSTOM_PAYOUT_SIGNED);
        assertThat(trade.getMyself().getCustomPayoutData())
                .flatMap(MuSigCustomPayoutPartyData::getMyCustomPayoutPsbt)
                .contains(customPayoutPsbt);
        verify(blockingStub, times(1)).signCustomPayoutTx(any(CustomPayoutPsbtRequest.class));
    }

    // Past the commit point a refused step changes nothing and does not end the trade (step-failures.md rule 6)
    @Test
    void givenStoredLocalPsbt_whenMediationResultAccepted_thenDropsItWithoutRpcOrReplacingThePsbt()
            throws UnresolvableProtobufException {
        MuSigTrade trade = copyTradeWithState(createTrade(), BUYER_INITIATED_PAYMENT);
        setCustomPayoutMediationResult(trade);
        CustomPayoutPsbt customPayoutPsbt = new CustomPayoutPsbt(
                MuSigTestPsbts.psbtOfOtherSigner(),
                MuSigTestPsbts.TX_ID,
                119_900,
                79_900);
        trade.getMyself().setMyCustomPayoutPsbt(customPayoutPsbt);
        MuSigProtocol protocol = new MuSigBuyerAsMakerProtocol(serviceProvider, trade);

        protocol.handle(new MediationResultAcceptedEvent());

        assertThat(trade.getTradeState()).isEqualTo(BUYER_INITIATED_PAYMENT);
        assertThat(trade.getEventQueue()).isEmpty();
        assertThat(trade.findDaemonProblem()).isEmpty();
        verify(networkService, never()).confidentialSend(any(MuSigReportErrorMessage.class), any(), any());
        assertThat(trade.getMyself().getCustomPayoutData())
                .flatMap(MuSigCustomPayoutPartyData::getMyCustomPayoutPsbt)
                .contains(customPayoutPsbt);
        verify(blockingStub, never()).signCustomPayoutTx(any(CustomPayoutPsbtRequest.class));
        verify(networkService, never()).confidentialSend(any(MuSigCustomPayoutPsbtMessage.class), any(), any());
    }

    // Past the commit point a refused step changes nothing and does not end the trade (step-failures.md rule 6)
    @Test
    void givenLocalRejection_whenMediationResultAccepted_thenDropsItWithoutRpcOrStoringAPsbt()
            throws UnresolvableProtobufException {
        MuSigTrade trade = copyTradeWithState(createTrade(), BUYER_INITIATED_PAYMENT);
        setCustomPayoutMediationResult(trade);
        trade.getMyself().setMediationResultRejected();
        MuSigProtocol protocol = new MuSigBuyerAsMakerProtocol(serviceProvider, trade);

        protocol.handle(new MediationResultAcceptedEvent());

        assertThat(trade.getTradeState()).isEqualTo(BUYER_INITIATED_PAYMENT);
        assertThat(trade.getEventQueue()).isEmpty();
        assertThat(trade.findDaemonProblem()).isEmpty();
        verify(networkService, never()).confidentialSend(any(MuSigReportErrorMessage.class), any(), any());
        assertThat(trade.getMyself().isMediationResultRejected()).isTrue();
        assertThat(trade.getMyself().getCustomPayoutData()).isEmpty();
        verify(blockingStub, never()).signCustomPayoutTx(any(CustomPayoutPsbtRequest.class));
        verify(networkService, never()).confidentialSend(any(MuSigCustomPayoutPsbtMessage.class), any(), any());
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("customPayoutReceiveTransitionCases")
    void givenPeerCustomPayoutPsbt_whenHandled_thenProcessesWithoutChangingTradeState(
            CustomPayoutAcceptanceTransitionCase testCase) throws UnresolvableProtobufException {
        MuSigTrade trade = copyTradeWithState(
                createTrade(testCase.isBuyer(), testCase.isTaker()),
                testCase.sourceState());
        setCustomPayoutMediationResult(trade);
        if (testCase.sourceState() == CUSTOM_PAYOUT_SIGNED) {
            trade.getMyself().setMyCustomPayoutPsbt(new CustomPayoutPsbt(
                    MuSigTestPsbts.psbtOfOtherSigner(),
                    MuSigTestPsbts.TX_ID,
                    59_900,
                    39_900));
        }
        MuSigProtocol protocol = testCase.protocolFactory().apply(serviceProvider, trade);
        MuSigCustomPayoutPsbtMessage message = createCustomPayoutPsbtMessage(trade);

        protocol.handle(message);

        assertThat(trade.getTradeState()).isEqualTo(testCase.sourceState());
        assertThat(trade.getEventQueue()).isEmpty();
        assertThat(trade.getPeer().getCustomPayoutData())
                .flatMap(MuSigCustomPayoutPartyData::getPeersCustomPayoutPsbt)
                .contains(new PeerCustomPayoutPsbt(MuSigTestPsbts.TX_ID, MuSigTestPsbts.psbt()));
        verify(tradeService).persist();
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("customPayoutPreConfirmationTransitionCases")
    void givenPeerCustomPayoutPsbtBeforeDepositConfirmation_whenDepositConfirms_thenProcessesQueuedMessage(
            CustomPayoutAcceptanceTransitionCase testCase) throws UnresolvableProtobufException {
        MuSigTrade trade = copyTradeWithState(
                createTrade(testCase.isBuyer(), testCase.isTaker()),
                testCase.sourceState());
        setCustomPayoutMediationResult(trade);
        MuSigProtocol protocol = testCase.protocolFactory().apply(serviceProvider, trade);
        MuSigCustomPayoutPsbtMessage message = createCustomPayoutPsbtMessage(trade);

        protocol.handle(message);

        assertThat(trade.getTradeState()).isEqualTo(testCase.sourceState());
        assertThat(trade.getEventQueue()).containsExactly(message);
        assertThat(trade.getPeer().getCustomPayoutData()).isEmpty();

        protocol.handle(new DepositTxConfirmedEvent());

        assertThat(trade.getTradeState()).isEqualTo(DEPOSIT_TX_CONFIRMED);
        assertThat(trade.getEventQueue()).isEmpty();
        assertThat(trade.getPeer().getCustomPayoutData())
                .flatMap(MuSigCustomPayoutPartyData::getPeersCustomPayoutPsbt)
                .contains(new PeerCustomPayoutPsbt(MuSigTestPsbts.TX_ID, MuSigTestPsbts.psbt()));
    }

    // ADR-0006 D7: the stay() of the late peer PSBT. A transition which ran the PSBT handler would store the PSBT, so
    // the empty peer data is the assertion which fails then; the PSBT handler only stores, so the two never() checks
    // guard a later handler which would also close or send
    @ParameterizedTest(name = "{0}")
    @MethodSource("sellerPostFTransitionCases")
    void givenPeerCustomPayoutPsbtAfterSellerCommittedMessageF_whenHandled_thenConsumesWithoutProcessing(
            CustomPayoutAcceptanceTransitionCase testCase) throws UnresolvableProtobufException {
        MuSigTrade trade = copyTradeWithState(
                createTrade(testCase.isBuyer(), testCase.isTaker()),
                testCase.sourceState());
        setCustomPayoutMediationResult(trade);
        MuSigProtocol protocol = testCase.protocolFactory().apply(serviceProvider, trade);
        MuSigCustomPayoutPsbtMessage message = createCustomPayoutPsbtMessage(trade);

        protocol.handle(message);

        assertThat(trade.getTradeState()).isEqualTo(SELLER_CONFIRMED_PAYMENT_RECEIPT);
        assertThat(trade.getEventQueue()).isEmpty();
        assertThat(trade.getPeer().getCustomPayoutData()).isEmpty();
        verify(tradeService).persist();
        // ADR-0006 D7: the dropped PSBT starts no custom close and sends nothing
        verify(blockingStub, never()).customCloseTrade(any(CustomCloseTradeRequest.class));
        verify(networkService, never()).confidentialSend(any(), any(), any());
    }

    // ADR-0006 D7: a peer PSBT which the seller stored before it confirmed the receipt stays dead data. After message F
    // the seller's daemon takes no custom payout signature (A2), so the seller never starts the custom close. It fails
    // when the receipt step closes on the stored PSBT
    @ParameterizedTest(name = "{0}")
    @MethodSource("sellerPostFTransitionCases")
    void givenPeerPsbtStoredBeforeTheReceipt_whenTheSellerConfirmsTheReceipt_thenNoCustomCloseRuns(
            CustomPayoutAcceptanceTransitionCase testCase) throws UnresolvableProtobufException {
        MuSigTrade trade = withPeersAccountData(copyTradeWithState(createTrade(testCase.isBuyer(), testCase.isTaker()),
                SELLER_RECEIVED_INITIATED_PAYMENT_MESSAGE));
        setCustomPayoutMediationResult(trade);
        MuSigProtocol protocol = testCase.protocolFactory().apply(serviceProvider, trade);
        protocol.handle(createCustomPayoutPsbtMessage(trade));
        assertThat(trade.getPeer().getCustomPayoutData()).isPresent();
        when(blockingStub.signSwapTx(any(SwapTxSignatureRequest.class)))
                .thenReturn(bisq.trade.protobuf.SwapTxSignatureResponse.newBuilder()
                        .setPeerOutputPrvKeyShare(ByteString.copyFrom(MuSigTestKeys.scalar(4)))
                        .build());

        protocol.handle(new PaymentReceiptConfirmedEvent());

        assertThat(trade.getTradeState()).isEqualTo(SELLER_CONFIRMED_PAYMENT_RECEIPT);
        verify(blockingStub, never()).customCloseTrade(any(CustomCloseTradeRequest.class));
        verify(blockingStub, never()).signCustomPayoutTx(any(CustomPayoutPsbtRequest.class));
    }

    // ADR-0006 D7: the seller's acceptance after the receipt has no transition, and its handler would refuse it, as
    // the state is not a signing state (MuSigCustomPayoutEligibility.canSign), so it signs nothing. The test fails only
    // when both allow it
    @ParameterizedTest(name = "{0}")
    @MethodSource("sellerPostFTransitionCases")
    void givenTheSellerConfirmedTheReceipt_whenItAcceptsTheMediationResult_thenNothingIsSigned(
            CustomPayoutAcceptanceTransitionCase testCase) throws UnresolvableProtobufException {
        MuSigTrade trade = copyTradeWithState(createTrade(testCase.isBuyer(), testCase.isTaker()),
                testCase.sourceState());
        stubCustomPayoutSigning(trade);
        MuSigProtocol protocol = testCase.protocolFactory().apply(serviceProvider, trade);

        // An event without a transition is ignored by the FSM; a handler which ran and failed would throw here
        protocol.handle(new MediationResultAcceptedEvent());

        assertThat(trade.getTradeState()).isEqualTo(SELLER_CONFIRMED_PAYMENT_RECEIPT);
        assertThat(trade.getMyself().getCustomPayoutData()).isEmpty();
        verify(blockingStub, never()).previewCustomPayoutTx(any(CustomPayoutPsbtRequest.class));
        verify(blockingStub, never()).signCustomPayoutTx(any(CustomPayoutPsbtRequest.class));
        verify(networkService, never()).confidentialSend(any(), any(), any());
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("customPayoutSignedTransitionCases")
    void givenCustomPayoutSigned_whenNormalClosureInputArrives_thenConsumesWithoutChangingState(
            CustomPayoutAcceptanceTransitionCase testCase) throws UnresolvableProtobufException {
        MuSigTrade trade = copyTradeWithState(
                createTrade(testCase.isBuyer(), testCase.isTaker()),
                CUSTOM_PAYOUT_SIGNED);
        MuSigProtocol protocol = testCase.protocolFactory().apply(serviceProvider, trade);
        Event normalClosureInput = testCase.isBuyer()
                ? createPaymentReceivedMessage(trade)
                : new PaymentReceiptConfirmedEvent();

        protocol.handle(normalClosureInput);

        assertThat(trade.getTradeState()).isEqualTo(CUSTOM_PAYOUT_SIGNED);
        assertThat(trade.getEventQueue()).isEmpty();
        verify(blockingStub, never()).signCustomPayoutTx(any(CustomPayoutPsbtRequest.class));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("customPayoutSignedTransitionCases")
    void givenMatchingLocalAndPeerPsbt_whenFinalizingCustomPayout_thenClosesTrade(
            CustomPayoutAcceptanceTransitionCase testCase) throws UnresolvableProtobufException {
        MuSigTrade trade = copyTradeWithState(
                createTrade(testCase.isBuyer(), testCase.isTaker()),
                CUSTOM_PAYOUT_SIGNED);
        setCustomPayoutMediationResult(trade);
        CustomPayoutPsbt myCustomPayoutPsbt = new CustomPayoutPsbt(
                MuSigTestPsbts.psbtOfOtherSigner(),
                MuSigTestPsbts.TX_ID,
                119_900,
                79_900);
        PeerCustomPayoutPsbt peersCustomPayoutPsbt = new PeerCustomPayoutPsbt(
                MuSigTestPsbts.TX_ID,
                MuSigTestPsbts.psbt());
        trade.getMyself().setMyCustomPayoutPsbt(myCustomPayoutPsbt);
        trade.getPeer().setPeersCustomPayoutPsbt(peersCustomPayoutPsbt);
        CustomCloseTradeResponse response = new CustomCloseTradeResponse(MuSigTestPsbts.signedTx());
        when(blockingStub.customCloseTrade(any(CustomCloseTradeRequest.class)))
                .thenReturn(response.toProto(false));
        MuSigProtocol protocol = testCase.protocolFactory().apply(serviceProvider, trade);

        protocol.handle(new CustomPayoutFinalizationEvent());

        assertThat(trade.getTradeState()).isEqualTo(CUSTOM_PAYOUT_CLOSED_TRADE);
        assertThat(trade.getMyself().getCustomPayoutData())
                .flatMap(MuSigCustomPayoutPartyData::getMyCustomCloseTradeResponse)
                .contains(response);
        ArgumentCaptor<CustomCloseTradeRequest> requestCaptor =
                ArgumentCaptor.forClass(CustomCloseTradeRequest.class);
        verify(blockingStub).customCloseTrade(requestCaptor.capture());
        assertThat(requestCaptor.getValue().getTradeId()).isEqualTo(trade.getId());
        assertThat(requestCaptor.getValue().getPeersCustomPayoutPsbt())
                .isEqualTo(ByteString.copyFrom(peersCustomPayoutPsbt.getPsbt()));
        verify(tradeService).stopCloseTradeTimeout(trade);
    }

    // The trade closes only on the payout which both traders signed: a finalized tx of another txid is not stored, and
    // the kept step alerts the user, as the daemon may have sent it
    @Test
    void givenCloseResponseOfAnotherTx_whenFinalizingCustomPayout_thenNothingIsStoredAndTheStepAlerts()
            throws UnresolvableProtobufException {
        MuSigTrade trade = copyTradeWithState(createTrade(true, false), CUSTOM_PAYOUT_SIGNED);
        setCustomPayoutMediationResult(trade);
        trade.getMyself().setMyCustomPayoutPsbt(new CustomPayoutPsbt(MuSigTestPsbts.psbtOfOtherSigner(),
                MuSigTestPsbts.TX_ID, 119_900, 79_900));
        trade.getPeer().setPeersCustomPayoutPsbt(new PeerCustomPayoutPsbt(MuSigTestPsbts.TX_ID,
                MuSigTestPsbts.psbt()));
        when(blockingStub.customCloseTrade(any(CustomCloseTradeRequest.class)))
                .thenReturn(new CustomCloseTradeResponse(MuSigTestPsbts.otherSignedTx()).toProto(false));
        MuSigProtocol protocol = new MuSigBuyerAsMakerProtocol(serviceProvider, trade);

        protocol.handle(new CustomPayoutFinalizationEvent());

        assertThat(trade.getTradeState()).isEqualTo(CUSTOM_PAYOUT_SIGNED);
        assertThat(trade.getMyself().getCustomPayoutData())
                .flatMap(MuSigCustomPayoutPartyData::getMyCustomCloseTradeResponse)
                .isEmpty();
        assertThat(trade.findDaemonProblem()).map(MuSigDaemonProblem::getDecision).contains(MuSigStepDecision.ALERT);
        verify(tradeService, never()).stopCloseTradeTimeout(trade);
    }

    // An Error of a daemon call (a linkage error, an OutOfMemoryError) is a failure of the step as any other local
    // failure: past the commit point the trade keeps its state and the user is alerted, instead of a step which leaves
    // no record and only reaches the log of the task lane
    @Test
    void anErrorOfADaemonStepIsRecordedAsAnAlert() throws UnresolvableProtobufException {
        MuSigTrade trade = copyTradeWithState(createTrade(true, false), CUSTOM_PAYOUT_SIGNED);
        setCustomPayoutMediationResult(trade);
        trade.getMyself().setMyCustomPayoutPsbt(new CustomPayoutPsbt(MuSigTestPsbts.psbtOfOtherSigner(),
                MuSigTestPsbts.TX_ID, 119_900, 79_900));
        trade.getPeer().setPeersCustomPayoutPsbt(new PeerCustomPayoutPsbt(MuSigTestPsbts.TX_ID,
                MuSigTestPsbts.psbt()));
        when(blockingStub.customCloseTrade(any(CustomCloseTradeRequest.class))).thenThrow(new LinkageError("probe"));
        MuSigProtocol protocol = new MuSigBuyerAsMakerProtocol(serviceProvider, trade);

        TestLogs.Logged logged = TestLogs.logged(() -> protocol.handle(new CustomPayoutFinalizationEvent()));

        assertThat(trade.getTradeState()).isEqualTo(CUSTOM_PAYOUT_SIGNED);
        assertThat(trade.findDaemonProblem()).map(MuSigDaemonProblem::getDecision).contains(MuSigStepDecision.ALERT);
        assertThat(logged.thrown()).as("the caller of the step").isEmpty();
        assertThatTheLogKeepsTheError(logged.events());
    }

    // SignDepositTx runs after the write of the marker, so its Error may follow a signature which the daemon made:
    // the trade keeps its state, records the alert and reports nothing to the peer
    @Test
    void anErrorOfSignDepositTxPastTheMarkerAlertsTheUser() throws UnresolvableProtobufException {
        MuSigTrade trade = createTakerTradeWaitingForMessageD();
        MuSigTradeState stateBefore = trade.getTradeState();
        MuSigProtocol protocol = new MuSigSellerAsTakerProtocol(serviceProvider, trade);
        writeMarkerOnPersist(trade);
        when(blockingStub.signDepositTx(any(DepositTxSignatureRequest.class))).thenThrow(new LinkageError("probe"));

        SetupTradeMessage_D messageD = createSetupTradeMessageD(trade);

        TestLogs.Logged logged = TestLogs.logged(() -> protocol.handle(messageD));

        assertThat(trade.isCommitted()).isTrue();
        assertThat(trade.getTradeState()).isEqualTo(stateBefore);
        assertThat(trade.findDaemonProblem()).map(MuSigDaemonProblem::getDecision).contains(MuSigStepDecision.ALERT);
        verify(networkService, never()).confidentialSend(any(MuSigReportErrorMessage.class), any(), any());
        assertThat(logged.thrown()).as("the caller of the step").isEmpty();
        assertThatTheLogKeepsTheError(logged.events());
    }

    // The step failure wraps the Error, so the log of the failure names it as its cause
    private static void assertThatTheLogKeepsTheError(List<ILoggingEvent> logged) {
        assertThat(logged).anySatisfy(event -> assertThat(event.getThrowableProxy()).isNotNull()
                .satisfies(proxy -> assertThat(ThrowableProxyUtil.asString(proxy))
                        .contains("java.lang.LinkageError: probe")));
    }


    // ADR-0006 D5: with the peer's PSBT of the same tx stored, the commit of the own signature fires the finalization,
    // a step of its own
    @Test
    void givenPeerPsbtOfTheSameTx_whenMediationResultAccepted_thenTheCustomPayoutIsFinalized()
            throws UnresolvableProtobufException {
        MuSigTrade trade = copyTradeWithState(createTrade(true, false), BUYER_INITIATED_PAYMENT);
        MuSigProtocol protocol = new MuSigBuyerAsMakerProtocol(serviceProvider, trade);
        trade.getPeer().setPeersCustomPayoutPsbt(new PeerCustomPayoutPsbt(MuSigTestPsbts.TX_ID,
                MuSigTestPsbts.psbtOfOtherSigner()));
        stubCustomPayoutSigning(trade);
        when(blockingStub.customCloseTrade(any(CustomCloseTradeRequest.class)))
                .thenReturn(new CustomCloseTradeResponse(MuSigTestPsbts.signedTx()).toProto(false));

        protocol.handle(new MediationResultAcceptedEvent());

        assertThat(trade.getTradeState()).isEqualTo(CUSTOM_PAYOUT_CLOSED_TRADE);
        verify(blockingStub, times(1)).customCloseTrade(any(CustomCloseTradeRequest.class));
        verify(networkService).confidentialSend(any(MuSigCustomPayoutPsbtMessage.class), any(), any());
        verify(tradeService).stopCloseTradeTimeout(trade);
    }

    // ADR-0006 D4: musigd reports a signature which the trade did not store, as a restart lost the response.
    // Continuing the trade replays the stored PSBT without a preview and without a user action
    @Test
    void givenDaemonSignatureWhichTheTradeDidNotStore_whenTheTradeContinues_thenTheStepReplaysIt()
            throws UnresolvableProtobufException {
        MuSigTrade trade = copyTradeWithState(createTrade(true, false), DEPOSIT_TX_CONFIRMED);
        MuSigProtocol protocol = new MuSigBuyerAsMakerProtocol(serviceProvider, trade);
        CustomPayoutPsbt customPayoutPsbt = stubCustomPayoutSigning(trade);
        trade.setDaemonTradeStatus(new MuSigDaemonTradeStatus(MuSigDaemonTradeStatus.Status.LIVE,
                "CustomPayoutSigned", Optional.empty(), 1, 0, MuSigDaemonTradeStatus.DepositTimeout.NONE, 0,
                Optional.of(new MuSigDaemonTradeStatus.CustomPayout(MuSigTestPsbts.TX_ID, 119_900, 79_900, 250, false,
                        MuSigDaemonTradeStatus.SendState.SIGNED))));

        protocol.continueTrade();

        assertThat(trade.getTradeState()).isEqualTo(CUSTOM_PAYOUT_SIGNED);
        assertThat(trade.getMyself().getCustomPayoutData())
                .flatMap(MuSigCustomPayoutPartyData::getMyCustomPayoutPsbt)
                .contains(customPayoutPsbt);
        verify(blockingStub, never()).previewCustomPayoutTx(any(CustomPayoutPsbtRequest.class));
        verify(blockingStub, times(1)).signCustomPayoutTx(any(CustomPayoutPsbtRequest.class));
    }

    // A halt of trading or a raised minimum version holds back the automatic replay, which would send the PSBT to the
    // peer without a user action; the end of the restriction resumes the trade, which fires it then
    @Test
    void givenDaemonSignatureWhichTheTradeDidNotStore_whenTradingIsRestricted_thenTheReplayWaits()
            throws UnresolvableProtobufException {
        MuSigTrade trade = copyTradeWithState(createTrade(true, false), DEPOSIT_TX_CONFIRMED);
        MuSigProtocol protocol = new MuSigBuyerAsMakerProtocol(serviceProvider, trade);
        stubCustomPayoutSigning(trade);
        trade.setDaemonTradeStatus(new MuSigDaemonTradeStatus(MuSigDaemonTradeStatus.Status.LIVE,
                "CustomPayoutSigned", Optional.empty(), 1, 0, MuSigDaemonTradeStatus.DepositTimeout.NONE, 0,
                Optional.of(new MuSigDaemonTradeStatus.CustomPayout(MuSigTestPsbts.TX_ID, 119_900, 79_900, 250, false,
                        MuSigDaemonTradeStatus.SendState.SIGNED))));
        when(tradeService.isTradeRestricted()).thenReturn(true);

        protocol.fireAutomaticStep();

        assertThat(protocol.countDeferredSteps()).isZero();
        assertThat(trade.getTradeState()).isEqualTo(DEPOSIT_TX_CONFIRMED);
        verify(blockingStub, never()).signCustomPayoutTx(any(CustomPayoutPsbtRequest.class));

        when(tradeService.isTradeRestricted()).thenReturn(false);
        protocol.continueTrade();

        assertThat(trade.getTradeState()).isEqualTo(CUSTOM_PAYOUT_SIGNED);
    }

    // The same for the finalization, which broadcasts the payout
    @Test
    void givenBothPsbtsOfTheSameTx_whenTradingIsRestricted_thenTheFinalizationWaits()
            throws UnresolvableProtobufException {
        MuSigTrade trade = copyTradeWithState(createTrade(true, false), CUSTOM_PAYOUT_SIGNED);
        setCustomPayoutMediationResult(trade);
        trade.getMyself().setMyCustomPayoutPsbt(new CustomPayoutPsbt(MuSigTestPsbts.psbtOfOtherSigner(),
                MuSigTestPsbts.TX_ID, 119_900, 79_900));
        trade.getPeer().setPeersCustomPayoutPsbt(new PeerCustomPayoutPsbt(MuSigTestPsbts.TX_ID,
                MuSigTestPsbts.psbt()));
        when(blockingStub.customCloseTrade(any(CustomCloseTradeRequest.class)))
                .thenReturn(new CustomCloseTradeResponse(MuSigTestPsbts.signedTx()).toProto(false));
        MuSigProtocol protocol = new MuSigBuyerAsMakerProtocol(serviceProvider, trade);
        when(tradeService.isTradeRestricted()).thenReturn(true);

        protocol.fireAutomaticStep();

        assertThat(protocol.countDeferredSteps()).isZero();
        assertThat(trade.getTradeState()).isEqualTo(CUSTOM_PAYOUT_SIGNED);
        verify(blockingStub, never()).customCloseTrade(any(CustomCloseTradeRequest.class));

        when(tradeService.isTradeRestricted()).thenReturn(false);
        protocol.continueTrade();

        assertThat(trade.getTradeState()).isEqualTo(CUSTOM_PAYOUT_CLOSED_TRADE);
    }

    // Without a daemon signature only the user's acceptance signs
    @Test
    void givenNoDaemonSignature_whenTheTradeContinues_thenNothingIsSigned() throws UnresolvableProtobufException {
        MuSigTrade trade = copyTradeWithState(createTrade(true, false), DEPOSIT_TX_CONFIRMED);
        MuSigProtocol protocol = new MuSigBuyerAsMakerProtocol(serviceProvider, trade);
        stubCustomPayoutSigning(trade);
        trade.setDaemonTradeStatus(new MuSigDaemonTradeStatus(MuSigDaemonTradeStatus.Status.LIVE,
                "DepositTxConfirmed", Optional.empty(), 1, 0, MuSigDaemonTradeStatus.DepositTimeout.NONE, 0));

        protocol.continueTrade();

        assertThat(trade.getTradeState()).isEqualTo(DEPOSIT_TX_CONFIRMED);
        verify(blockingStub, never()).previewCustomPayoutTx(any(CustomPayoutPsbtRequest.class));
        verify(blockingStub, never()).signCustomPayoutTx(any(CustomPayoutPsbtRequest.class));
    }

    // Past the commit point a refused step changes nothing and does not end the trade (step-failures.md rule 6)
    @Test
    void givenStoredCustomCloseResponse_whenFinalizingCustomPayout_thenDropsItWithoutRpcOrReplacingTheResponse()
            throws UnresolvableProtobufException {
        MuSigTrade trade = copyTradeWithState(createTrade(), CUSTOM_PAYOUT_SIGNED);
        setCustomPayoutMediationResult(trade);
        trade.getMyself().setMyCustomPayoutPsbt(new CustomPayoutPsbt(
                MuSigTestPsbts.psbtOfOtherSigner(),
                MuSigTestPsbts.TX_ID,
                119_900,
                79_900));
        trade.getPeer().setPeersCustomPayoutPsbt(new PeerCustomPayoutPsbt(
                MuSigTestPsbts.TX_ID,
                MuSigTestPsbts.psbt()));
        CustomCloseTradeResponse response = new CustomCloseTradeResponse(new byte[]{7, 8, 9});
        trade.getMyself().setMyCustomCloseTradeResponse(response);
        MuSigProtocol protocol = new MuSigBuyerAsMakerProtocol(serviceProvider, trade);

        protocol.handle(new CustomPayoutFinalizationEvent());

        assertThat(trade.getTradeState()).isEqualTo(CUSTOM_PAYOUT_SIGNED);
        assertThat(trade.getEventQueue()).isEmpty();
        assertThat(trade.findDaemonProblem()).isEmpty();
        verify(networkService, never()).confidentialSend(any(MuSigReportErrorMessage.class), any(), any());
        assertThat(trade.getMyself().getCustomPayoutData())
                .flatMap(MuSigCustomPayoutPartyData::getMyCustomCloseTradeResponse)
                .contains(response);
        verify(blockingStub, never()).customCloseTrade(any(CustomCloseTradeRequest.class));
        verify(tradeService, never()).stopCloseTradeTimeout(trade);
    }

    // Past the commit point a refused step changes nothing and does not end the trade (step-failures.md rule 6)
    @Test
    void givenMismatchingTransactionIds_whenFinalizingCustomPayout_thenDropsItWithoutRpc()
            throws UnresolvableProtobufException {
        MuSigTrade trade = copyTradeWithState(createTrade(), CUSTOM_PAYOUT_SIGNED);
        setCustomPayoutMediationResult(trade);
        trade.getMyself().setMyCustomPayoutPsbt(new CustomPayoutPsbt(
                MuSigTestPsbts.psbtOfOtherSigner(),
                MuSigTestPsbts.TX_ID,
                119_900,
                79_900));
        trade.getPeer().setPeersCustomPayoutPsbt(new PeerCustomPayoutPsbt(
                MuSigTestPsbts.OTHER_TX_ID,
                MuSigTestPsbts.otherTxPsbt()));
        MuSigProtocol protocol = new MuSigBuyerAsMakerProtocol(serviceProvider, trade);

        protocol.handle(new CustomPayoutFinalizationEvent());

        assertThat(trade.getTradeState()).isEqualTo(CUSTOM_PAYOUT_SIGNED);
        assertThat(trade.getEventQueue()).isEmpty();
        assertThat(trade.findDaemonProblem()).isEmpty();
        verify(networkService, never()).confidentialSend(any(MuSigReportErrorMessage.class), any(), any());
        assertThat(trade.getMyself().getCustomPayoutData())
                .flatMap(MuSigCustomPayoutPartyData::getMyCustomCloseTradeResponse)
                .isEmpty();
        verify(blockingStub, never()).customCloseTrade(any(CustomCloseTradeRequest.class));
        verify(tradeService, never()).stopCloseTradeTimeout(trade);
    }

    // Past the commit point a refused peer message is dropped: the trade keeps its state and reports nothing
    @Test
    void givenCustomPayoutSigned_whenPaymentReceivedMessageHasUnexpectedSender_thenDropsIt()
            throws UnresolvableProtobufException {
        MuSigTrade trade = copyTradeWithState(createTrade(true, false), CUSTOM_PAYOUT_SIGNED);
        MuSigProtocol buyerProtocol = new MuSigBuyerAsMakerProtocol(serviceProvider, trade);
        NetworkId unexpectedSender = trade.getMyself().getNetworkId();
        PaymentReceivedMessage_F message = createPaymentReceivedMessage(
                trade,
                "unexpected-payment-received-message",
                unexpectedSender,
                trade.getMyself().getNetworkId(),
                trade.getProtocolVersion());

        buyerProtocol.handle(message);

        assertThat(trade.getTradeState()).isEqualTo(CUSTOM_PAYOUT_SIGNED);
        assertThat(trade.getEventQueue()).isEmpty();
        assertThat(trade.findDaemonProblem()).isEmpty();
        verify(networkService, never()).confidentialSend(any(MuSigReportErrorMessage.class), any(), any());
        verify(blockingStub, never()).closeTrade(any(CloseTradeRequest.class));
    }

    // Past the commit point a refused peer message is dropped: the trade keeps its state and reports nothing
    @Test
    void givenCustomPayoutSigned_whenPaymentReceivedMessageHasUnexpectedTradeId_thenDropsIt()
            throws UnresolvableProtobufException {
        MuSigTrade trade = copyTradeWithState(createTrade(true, false), CUSTOM_PAYOUT_SIGNED);
        MuSigProtocol buyerProtocol = new MuSigBuyerAsMakerProtocol(serviceProvider, trade);
        PaymentReceivedMessage_F message = new PaymentReceivedMessage_F(
                "unexpected-trade-payment-received-message",
                "unexpected-trade-id",
                trade.getProtocolVersion(),
                trade.getPeer().getNetworkId(),
                trade.getMyself().getNetworkId(),
                createPaymentReceivedMessage(trade).getSwapTxSignature());

        buyerProtocol.handle(message);

        assertThat(trade.getTradeState()).isEqualTo(CUSTOM_PAYOUT_SIGNED);
        assertThat(trade.getEventQueue()).isEmpty();
        assertThat(trade.findDaemonProblem()).isEmpty();
        verify(networkService, never()).confidentialSend(any(MuSigReportErrorMessage.class), any(), any());
        verify(blockingStub, never()).closeTrade(any(CloseTradeRequest.class));
    }

    // Past the commit point a refused peer message is dropped: the trade keeps its state and reports nothing
    @Test
    void givenPeerCustomPayoutPsbtWithUnexpectedSender_whenHandled_thenDropsIt()
            throws UnresolvableProtobufException {
        MuSigTrade trade = copyTradeWithState(createTrade(), BUYER_INITIATED_PAYMENT);
        MuSigMediationResult mediationResult = setCustomPayoutMediationResult(trade);
        MuSigProtocol buyerProtocol = new MuSigBuyerAsMakerProtocol(serviceProvider, trade);
        NetworkId unexpectedSender = createNetworkId(
                KeyGeneration.generateDefaultEcKeyPair(),
                9999,
                "unexpected-key");
        MuSigCustomPayoutPsbtMessage message = new MuSigCustomPayoutPsbtMessage(
                "custom-payout-message",
                trade.getId(),
                MuSigProtocol.VERSION,
                unexpectedSender,
                trade.getMyself().getNetworkId(),
                MuSigMediationResultService.getMediationResultHash(mediationResult),
                MuSigTestPsbts.TX_ID,
                MuSigTestPsbts.psbt());

        buyerProtocol.handle(message);

        assertThat(trade.getTradeState()).isEqualTo(BUYER_INITIATED_PAYMENT);
        assertThat(trade.getEventQueue()).isEmpty();
        assertThat(trade.findDaemonProblem()).isEmpty();
        verify(networkService, never()).confidentialSend(any(MuSigReportErrorMessage.class), any(), any());
        assertThat(trade.getPeer().getCustomPayoutData()).isEmpty();
    }

    // Past the commit point a refused peer message is dropped: the trade keeps its state and reports nothing
    @Test
    void givenPeerCustomPayoutPsbtWithUnexpectedTradeId_whenHandled_thenDropsIt()
            throws UnresolvableProtobufException {
        MuSigTrade trade = copyTradeWithState(createTrade(), BUYER_INITIATED_PAYMENT);
        MuSigMediationResult mediationResult = setCustomPayoutMediationResult(trade);
        MuSigProtocol buyerProtocol = new MuSigBuyerAsMakerProtocol(serviceProvider, trade);
        MuSigCustomPayoutPsbtMessage message = new MuSigCustomPayoutPsbtMessage(
                "custom-payout-message",
                "unexpected-trade-id",
                MuSigProtocol.VERSION,
                trade.getPeer().getNetworkId(),
                trade.getMyself().getNetworkId(),
                MuSigMediationResultService.getMediationResultHash(mediationResult),
                MuSigTestPsbts.TX_ID,
                MuSigTestPsbts.psbt());

        buyerProtocol.handle(message);

        assertThat(trade.getTradeState()).isEqualTo(BUYER_INITIATED_PAYMENT);
        assertThat(trade.getEventQueue()).isEmpty();
        assertThat(trade.findDaemonProblem()).isEmpty();
        verify(networkService, never()).confidentialSend(any(MuSigReportErrorMessage.class), any(), any());
        assertThat(trade.getPeer().getCustomPayoutData()).isEmpty();
    }

    @Test
    void givenValidMediationResult_whenLocalTraderRejectsTwice_thenStoresAndSendsRejectionOnce()
            throws UnresolvableProtobufException {
        MuSigTrade trade = copyTradeWithState(createTrade(), BUYER_INITIATED_PAYMENT);
        MuSigMediationResult mediationResult = setCustomPayoutMediationResult(trade);
        MuSigProtocol protocol = new MuSigBuyerAsMakerProtocol(serviceProvider, trade);

        protocol.handle(new MediationResultRejectedEvent());
        protocol.handle(new MediationResultRejectedEvent());

        assertThat(trade.getTradeState()).isEqualTo(BUYER_INITIATED_PAYMENT);
        assertThat(trade.getMyself().isMediationResultRejected()).isTrue();
        ArgumentCaptor<MuSigMediationResultRejectionMessage> messageCaptor =
                ArgumentCaptor.forClass(MuSigMediationResultRejectionMessage.class);
        verify(networkService).confidentialSend(messageCaptor.capture(),
                eq(trade.getPeer().getNetworkId()),
                eq(trade.getMyIdentity().getNetworkIdWithKeyPair()));
        MuSigMediationResultRejectionMessage message = messageCaptor.getValue();
        assertThat(message.getTradeId()).isEqualTo(trade.getId());
        assertThat(message.getProtocolVersion()).isEqualTo(trade.getProtocolVersion());
        assertThat(message.getSender()).isEqualTo(trade.getMyself().getNetworkId());
        assertThat(message.getReceiver()).isEqualTo(trade.getPeer().getNetworkId());
        assertThat(message.getMediationResultHash()).containsExactly(
                MuSigMediationResultService.getMediationResultHash(mediationResult));
        verify(serviceProvider.getChatService().getMuSigOpenTradeChannelService())
                .findChannelByTradeId(trade.getId());
    }

    @Test
    void givenMissingMediationResult_whenLocalTraderRejects_thenIgnoresRejection()
            throws UnresolvableProtobufException {
        MuSigTrade trade = copyTradeWithState(createTrade(), BUYER_INITIATED_PAYMENT);
        trade.getTradeDispute().setDisputeState(MuSigDisputeState.MEDIATION_CLOSED);
        trade.getTradeDispute().setMediationResultSignature(new byte[]{1});
        MuSigProtocol protocol = new MuSigBuyerAsMakerProtocol(serviceProvider, trade);

        protocol.handle(new MediationResultRejectedEvent());

        assertThat(trade.getTradeState()).isEqualTo(BUYER_INITIATED_PAYMENT);
        assertThat(trade.getMyself().isMediationResultRejected()).isFalse();
        assertThat(trade.getEventQueue()).isEmpty();
        verify(networkService, never()).confidentialSend(any(), any(), any());
        verify(serviceProvider.getChatService().getMuSigOpenTradeChannelService(), never())
                .findChannelByTradeId(any());
    }

    @Test
    void givenNoPayoutMediationResult_whenLocalTraderRejects_thenIgnoresRejection()
            throws UnresolvableProtobufException {
        MuSigTrade trade = copyTradeWithState(createTrade(), BUYER_INITIATED_PAYMENT);
        MuSigMediationResult mediationResult = new MuSigMediationResult(
                new byte[20],
                MediationResultReason.OTHER,
                MediationPayoutDistributionType.NO_PAYOUT,
                Optional.empty(),
                Optional.empty(),
                Optional.empty(),
                Optional.empty());
        trade.getTradeDispute().setDisputeState(MuSigDisputeState.MEDIATION_CLOSED);
        trade.getTradeDispute().setMuSigMediationResult(mediationResult);
        trade.getTradeDispute().setMediationResultSignature(new byte[]{1});
        MuSigProtocol protocol = new MuSigBuyerAsMakerProtocol(serviceProvider, trade);

        protocol.handle(new MediationResultRejectedEvent());

        assertThat(trade.getTradeState()).isEqualTo(BUYER_INITIATED_PAYMENT);
        assertThat(trade.getMyself().isMediationResultRejected()).isFalse();
        assertThat(trade.getEventQueue()).isEmpty();
        verify(networkService, never()).confidentialSend(any(), any(), any());
        verify(serviceProvider.getChatService().getMuSigOpenTradeChannelService(), never())
                .findChannelByTradeId(any());
    }

    @Test
    void givenLocalCustomPayoutData_whenLocalTraderRejects_thenIgnoresRejection() throws UnresolvableProtobufException {
        MuSigTrade trade = copyTradeWithState(createTrade(), BUYER_INITIATED_PAYMENT);
        setCustomPayoutMediationResult(trade);
        CustomPayoutPsbt customPayoutPsbt = new CustomPayoutPsbt(
                MuSigTestPsbts.psbtOfOtherSigner(),
                MuSigTestPsbts.TX_ID,
                119_900,
                79_900);
        trade.getMyself().setMyCustomPayoutPsbt(customPayoutPsbt);
        MuSigProtocol protocol = new MuSigBuyerAsMakerProtocol(serviceProvider, trade);

        protocol.handle(new MediationResultRejectedEvent());

        assertThat(trade.getTradeState()).isEqualTo(BUYER_INITIATED_PAYMENT);
        assertThat(trade.getMyself().isMediationResultRejected()).isFalse();
        assertThat(trade.getMyself().getCustomPayoutData())
                .flatMap(MuSigCustomPayoutPartyData::getMyCustomPayoutPsbt)
                .contains(customPayoutPsbt);
        assertThat(trade.getEventQueue()).isEmpty();
        verify(networkService, never()).confidentialSend(any(), any(), any());
        verify(serviceProvider.getChatService().getMuSigOpenTradeChannelService(), never())
                .findChannelByTradeId(any());
    }

    // The trade service refuses a rejection while musigd may hold an unrecorded signature of the result, and the
    // handler checks the same under the monitor, as the daemon status or a kept step can change between the two checks.
    // Here the status reports the custom payout which the replay would sign
    @Test
    void givenDaemonSignatureOfTheResult_whenLocalTraderRejects_thenTheHandlerRefusesTheRejection()
            throws UnresolvableProtobufException {
        MuSigTrade trade = copyTradeWithState(createTrade(true, false), DEPOSIT_TX_CONFIRMED);
        setCustomPayoutMediationResult(trade);
        trade.setDaemonTradeStatus(new MuSigDaemonTradeStatus(MuSigDaemonTradeStatus.Status.LIVE,
                "CustomPayoutSigned", Optional.empty(), 1, 0, MuSigDaemonTradeStatus.DepositTimeout.NONE, 0,
                Optional.of(new MuSigDaemonTradeStatus.CustomPayout(MuSigTestPsbts.TX_ID, 119_900, 79_900,
                        trade.getFeeRates().preparedTxFeeRate(), false, MuSigDaemonTradeStatus.SendState.SIGNED))));
        MuSigProtocol protocol = new MuSigBuyerAsMakerProtocol(serviceProvider, trade);

        protocol.handle(new MediationResultRejectedEvent());

        assertThat(trade.getMyself().isMediationResultRejected()).isFalse();
        verify(networkService, never()).confidentialSend(any(), any(), any());
    }

    // As above, with the signing step kept with an outcome in doubt: its call may have reached musigd
    @Test
    void givenSigningStepKeptInDoubt_whenLocalTraderRejects_thenTheHandlerRefusesTheRejection()
            throws UnresolvableProtobufException {
        MuSigTrade trade = copyTradeWithState(createTrade(true, false), DEPOSIT_TX_CONFIRMED);
        setCustomPayoutMediationResult(trade);
        trade.setDaemonProblem(new MuSigDaemonProblem(MediationResultAcceptedEvent.class.getSimpleName(),
                MusigdReason.UNKNOWN, MusigdOutcome.MAYBE_APPLIED, MuSigStepDecision.RECONCILE, 1, 1, 1,
                Optional.empty()));
        MuSigProtocol protocol = new MuSigBuyerAsMakerProtocol(serviceProvider, trade);

        protocol.handle(new MediationResultRejectedEvent());

        assertThat(trade.getMyself().isMediationResultRejected()).isFalse();
        assertThat(trade.findDaemonProblem()).isPresent();
        verify(networkService, never()).confidentialSend(any(), any(), any());
    }

    @Test
    void givenRepeatedMatchingPeerRejection_whenHandled_thenStoresItWithoutChangingTradeState()
            throws UnresolvableProtobufException {
        MuSigTrade trade = copyTradeWithState(createTrade(), BUYER_INITIATED_PAYMENT);
        setCustomPayoutMediationResult(trade);
        MuSigProtocol protocol = new MuSigBuyerAsMakerProtocol(serviceProvider, trade);

        protocol.handle(createRejectionMessage(trade));
        protocol.handle(createRejectionMessage(trade));

        assertThat(trade.getTradeState()).isEqualTo(BUYER_INITIATED_PAYMENT);
        assertThat(trade.getPeer().isMediationResultRejected()).isTrue();
        assertThat(trade.getEventQueue()).isEmpty();
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("mediationRejectionBoundaryTransitionCases")
    void givenTradeStateAllowsRejection_whenLocalTraderRejects_thenStoresWithoutChangingState(
            MediationRejectionTransitionCase testCase) throws UnresolvableProtobufException {
        MuSigTrade trade = copyTradeWithState(
                createTrade(testCase.isBuyer(), testCase.isTaker()),
                testCase.sourceState());
        setCustomPayoutMediationResult(trade);
        MuSigProtocol protocol = testCase.protocolFactory().apply(serviceProvider, trade);

        protocol.handle(new MediationResultRejectedEvent());

        assertThat(trade.getTradeState()).isEqualTo(testCase.sourceState());
        assertThat(trade.getMyself().isMediationResultRejected()).isTrue();
        assertThat(trade.getEventQueue()).isEmpty();
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("mediationRejectionBoundaryTransitionCases")
    void givenTradeStateAllowsRejection_whenPeerRejects_thenStoresWithoutChangingState(
            MediationRejectionTransitionCase testCase) throws UnresolvableProtobufException {
        MuSigTrade trade = copyTradeWithState(
                createTrade(testCase.isBuyer(), testCase.isTaker()),
                testCase.sourceState());
        setCustomPayoutMediationResult(trade);
        MuSigProtocol protocol = testCase.protocolFactory().apply(serviceProvider, trade);

        protocol.handle(createRejectionMessage(trade));

        assertThat(trade.getTradeState()).isEqualTo(testCase.sourceState());
        assertThat(trade.getPeer().isMediationResultRejected()).isTrue();
        assertThat(trade.getEventQueue()).isEmpty();
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("customPayoutSignedTransitionCases")
    void givenCustomPayoutSigned_whenPeerRejects_thenStoresWithoutChangingState(
            CustomPayoutAcceptanceTransitionCase testCase) throws UnresolvableProtobufException {
        MuSigTrade trade = copyTradeWithState(
                createTrade(testCase.isBuyer(), testCase.isTaker()),
                CUSTOM_PAYOUT_SIGNED);
        setCustomPayoutMediationResult(trade);
        trade.getMyself().setMyCustomPayoutPsbt(new CustomPayoutPsbt(
                MuSigTestPsbts.psbtOfOtherSigner(),
                MuSigTestPsbts.TX_ID,
                119_900,
                79_900));
        MuSigProtocol protocol = testCase.protocolFactory().apply(serviceProvider, trade);

        protocol.handle(createRejectionMessage(trade));

        assertThat(trade.getTradeState()).isEqualTo(CUSTOM_PAYOUT_SIGNED);
        assertThat(trade.getPeer().isMediationResultRejected()).isTrue();
        assertThat(trade.getEventQueue()).isEmpty();
    }

    @Test
    void givenMismatchingPeerRejection_whenHandled_thenIgnoresIt() throws UnresolvableProtobufException {
        MuSigTrade trade = copyTradeWithState(createTrade(), BUYER_INITIATED_PAYMENT);
        setCustomPayoutMediationResult(trade);
        MuSigProtocol protocol = new MuSigBuyerAsMakerProtocol(serviceProvider, trade);
        byte[] mismatchingHash = createRejectionMessage(trade).getMediationResultHash();
        mismatchingHash[0] ^= 1;
        MuSigMediationResultRejectionMessage message = new MuSigMediationResultRejectionMessage(
                "rejection-message",
                trade.getId(),
                trade.getProtocolVersion(),
                trade.getPeer().getNetworkId(),
                trade.getMyself().getNetworkId(),
                mismatchingHash);

        protocol.handle(message);

        assertThat(trade.getTradeState()).isEqualTo(BUYER_INITIATED_PAYMENT);
        assertThat(trade.getPeer().isMediationResultRejected()).isFalse();
        assertThat(trade.getEventQueue()).isEmpty();
    }

    @Test
    void givenPeerRejectionWithUnexpectedSender_whenHandled_thenIgnoresWithoutFailingTrade()
            throws UnresolvableProtobufException {
        MuSigTrade trade = copyTradeWithState(createTrade(), BUYER_INITIATED_PAYMENT);
        MuSigMediationResult mediationResult = setCustomPayoutMediationResult(trade);
        MuSigProtocol protocol = new MuSigBuyerAsMakerProtocol(serviceProvider, trade);
        NetworkId unexpectedSender = createNetworkId(
                KeyGeneration.generateDefaultEcKeyPair(),
                9999,
                "unexpected-rejection-key");
        MuSigMediationResultRejectionMessage message = new MuSigMediationResultRejectionMessage(
                "unexpected-rejection-message",
                trade.getId(),
                trade.getProtocolVersion(),
                unexpectedSender,
                trade.getMyself().getNetworkId(),
                MuSigMediationResultService.getMediationResultHash(mediationResult));

        protocol.handle(message);

        assertThat(trade.getTradeState()).isEqualTo(BUYER_INITIATED_PAYMENT);
        assertThat(trade.getPeer().isMediationResultRejected()).isFalse();
        assertThat(trade.getEventQueue()).isEmpty();
    }

    @Test
    void givenPeerRejectionBeforePeerPsbt_whenHandled_thenRejectionWins() throws UnresolvableProtobufException {
        MuSigTrade trade = copyTradeWithState(createTrade(), BUYER_INITIATED_PAYMENT);
        setCustomPayoutMediationResult(trade);
        MuSigProtocol buyerProtocol = new MuSigBuyerAsMakerProtocol(serviceProvider, trade);

        buyerProtocol.handle(createRejectionMessage(trade));
        buyerProtocol.handle(createCustomPayoutPsbtMessage(trade));

        assertThat(trade.getPeer().isMediationResultRejected()).isTrue();
        assertThat(trade.getPeer().getCustomPayoutData()).isEmpty();
        assertThat(trade.getTradeState()).isEqualTo(BUYER_INITIATED_PAYMENT);
    }

    @Test
    void givenPeerPsbtBeforePeerRejection_whenHandled_thenPsbtWins() throws UnresolvableProtobufException {
        MuSigTrade trade = copyTradeWithState(createTrade(), BUYER_INITIATED_PAYMENT);
        setCustomPayoutMediationResult(trade);
        MuSigProtocol buyerProtocol = new MuSigBuyerAsMakerProtocol(serviceProvider, trade);

        buyerProtocol.handle(createCustomPayoutPsbtMessage(trade));
        buyerProtocol.handle(createRejectionMessage(trade));

        assertThat(trade.getPeer().getCustomPayoutData())
                .flatMap(MuSigCustomPayoutPartyData::getPeersCustomPayoutPsbt)
                .contains(new PeerCustomPayoutPsbt(MuSigTestPsbts.TX_ID, MuSigTestPsbts.psbt()));
        assertThat(trade.getPeer().isMediationResultRejected()).isFalse();
        assertThat(trade.getTradeState()).isEqualTo(BUYER_INITIATED_PAYMENT);
    }

    // INV-0009-29: a peer's error report ends the trade only before the commit point (ADR-0009 D3 R4)
    @ParameterizedTest(name = "{0}")
    @MethodSource("peerErrorReportCases")
    void givenPeerErrorReport_whenHandled_thenFailsOnlyBeforeTheCommitPoint(PeerErrorReportCase testCase)
            throws UnresolvableProtobufException {
        MuSigTrade trade = copyTradeWithState(
                createTrade(testCase.isBuyer(), testCase.isTaker()),
                testCase.state());
        MuSigProtocol protocol = testCase.protocolFactory().apply(serviceProvider, trade);

        protocol.handle(createReportErrorMessage(trade, "report-1", "first error"));

        assertThat(trade.getPeersErrorMessage()).isEqualTo("first error");
        assertThat(trade.getEventQueue()).isEmpty();
        if (testCase.state().isPastCommitPoint()) {
            assertThat(trade.getTradeState()).isEqualTo(testCase.state());
            protocol.handle(createReportErrorMessage(trade, "report-2", "second error"));
            assertThat(trade.getTradeState()).isEqualTo(testCase.state());
            // The first report is kept: a later one cannot replace the report of an honest peer
            assertThat(trade.getPeersErrorMessage()).isEqualTo("first error");
        } else {
            assertThat(trade.getTradeState()).isEqualTo(FAILED_AT_PEER);
        }
    }

    @Test
    void givenPeerErrorReportPastTheCommitPoint_whenTheTradeGoesOn_thenLaterEventsAreProcessed()
            throws UnresolvableProtobufException {
        MuSigTrade trade = copyTradeWithState(createTrade(), DEPOSIT_TX_CONFIRMED);
        MuSigProtocol protocol = new MuSigBuyerAsMakerProtocol(serviceProvider, trade);

        setCustomPayoutMediationResult(trade);

        protocol.handle(createReportErrorMessage(trade, "report-1", "peer error"));
        protocol.handle(createRejectionMessage(trade));

        assertThat(trade.getTradeState()).isEqualTo(DEPOSIT_TX_CONFIRMED);
        assertThat(trade.getPeer().isMediationResultRejected()).isTrue();
        assertThat(trade.getPeersErrorMessage()).isEqualTo("peer error");
    }

    @Test
    void theCommitPointIsTheFirstStateAfterSigningTheDepositTx() {
        assertThat(Stream.of(MuSigTradeState.values()).filter(MuSigTradeState::isPastCommitPoint))
                .containsExactly(MAKER_CREATED_PARTIAL_SIGNATURES_AND_SIGNED_DEPOSIT_TX,
                        TAKER_SIGNED_DEPOSIT_TX,
                        TAKER_SIGNED_AND_PUBLISHED_DEPOSIT_TX,
                        MAKER_RECEIVED_ACCOUNT_PAYLOAD_AND_DEPOSIT_TX,
                        TAKER_RECEIVED_ACCOUNT_PAYLOAD,
                        DEPOSIT_TX_CONFIRMED,
                        BUYER_INITIATED_PAYMENT,
                        SELLER_RECEIVED_INITIATED_PAYMENT_MESSAGE,
                        SELLER_CONFIRMED_PAYMENT_RECEIPT,
                        CUSTOM_PAYOUT_SIGNED,
                        OWN_WARNING_TX_POSTED,
                        PEERS_WARNING_TX_SEEN);
    }

    // ADR-0009 R2 and R3: a retryable failure past the commit point keeps state and message, reports nothing to the
    // peer, and the retry outside of Fsm.handle completes the step
    @Test
    void givenRetryableDaemonErrorPastTheCommitPoint_whenStepFails_thenTradeKeepsStateAndRetries()
            throws UnresolvableProtobufException {
        MuSigTrade trade = copyTradeWithState(createTrade(), BUYER_INITIATED_PAYMENT);
        MuSigProtocol protocol = new MuSigBuyerAsMakerProtocol(serviceProvider, trade);
        PaymentReceivedMessage_F message = createPaymentReceivedMessage(trade);
        when(blockingStub.closeTrade(any(CloseTradeRequest.class))).thenThrow(MusigdTestFailures.retryable());

        protocol.handle(message);

        assertThat(trade.getTradeState()).isEqualTo(BUYER_INITIATED_PAYMENT);
        assertThat(trade.getEventQueue()).containsExactly(message);
        MuSigDaemonProblem problem = trade.findDaemonProblem().orElseThrow();
        assertThat(problem.getDecision()).isEqualTo(MuSigStepDecision.RETRY);
        assertThat(problem.getStep()).isEqualTo("PaymentReceivedMessage_F");
        assertThat(problem.getReason()).isEqualTo(MusigdReason.STORE_LOCKED);
        verify(tradeService).onStepKept(trade, problem);
        verify(networkService, never()).confidentialSend(any(), any(), any());

        CloseTradeResponse closeTradeResponse = new CloseTradeResponse(Optional.of(MuSigTestKeys.scalar(9)),
                Optional.empty(), Optional.empty());
        doReturn(closeTradeResponse.toProto(false)).when(blockingStub).closeTrade(any(CloseTradeRequest.class));
        protocol.continueTrade();

        assertThat(trade.getTradeState()).isEqualTo(BUYER_CLOSED_TRADE);
        assertThat(trade.findDaemonProblem()).isEmpty();
        verify(blockingStub, times(2)).closeTrade(any(CloseTradeRequest.class));
    }

    // ADR-0009 R3: a step whose outcome is in doubt is reconciled before it runs again
    @Test
    void givenMaybeAppliedDaemonErrorPastTheCommitPoint_whenStepFails_thenTradeReconciles()
            throws UnresolvableProtobufException {
        MuSigTrade trade = copyTradeWithState(createTrade(), BUYER_INITIATED_PAYMENT);
        MuSigProtocol protocol = new MuSigBuyerAsMakerProtocol(serviceProvider, trade);
        PaymentReceivedMessage_F message = createPaymentReceivedMessage(trade);
        when(blockingStub.closeTrade(any(CloseTradeRequest.class))).thenThrow(Status.DEADLINE_EXCEEDED.asRuntimeException());

        protocol.handle(message);

        assertThat(trade.getTradeState()).isEqualTo(BUYER_INITIATED_PAYMENT);
        assertThat(trade.getEventQueue()).containsExactly(message);
        assertThat(trade.findDaemonProblem().orElseThrow().getDecision())
                .isEqualTo(MuSigStepDecision.RECONCILE);
        verify(networkService, never()).confidentialSend(any(), any(), any());
    }

    // ADR-0009 R2: a permanent refusal past the commit point raises the alert, and the trade is not ended or reported
    @Test
    void givenPermanentDaemonErrorPastTheCommitPoint_whenStepFails_thenTradeRaisesTheAlertAndGoesOn()
            throws UnresolvableProtobufException {
        MuSigTrade trade = copyTradeWithState(createTrade(), BUYER_INITIATED_PAYMENT);
        MuSigProtocol protocol = new MuSigBuyerAsMakerProtocol(serviceProvider, trade);
        PaymentReceivedMessage_F message = createPaymentReceivedMessage(trade);
        when(blockingStub.closeTrade(any(CloseTradeRequest.class))).thenThrow(MusigdTestFailures.permanent());

        protocol.handle(message);

        assertThat(trade.getTradeState()).isEqualTo(BUYER_INITIATED_PAYMENT);
        assertThat(trade.getEventQueue()).containsExactly(message);
        assertThat(trade.findDaemonProblem().orElseThrow().getDecision())
                .isEqualTo(MuSigStepDecision.ALERT);
        assertThat(trade.getErrorMessage()).isNull();
        verify(networkService, never()).confidentialSend(any(), any(), any());
    }

    // ADR-0009 R1: before the commit point a permanent refusal fails the trade and the peer is told
    @Test
    void givenPermanentDaemonErrorBeforeTheMarker_whenStepFails_thenTradeFails() throws UnresolvableProtobufException {
        MuSigTrade trade = createTakerTradeWaitingForMessageD();
        MuSigProtocol protocol = new MuSigSellerAsTakerProtocol(serviceProvider, trade);
        // The marker is not written in this case, as if the step failed before it
        when(blockingStub.signDepositTx(any(DepositTxSignatureRequest.class))).thenThrow(MusigdTestFailures.permanent());

        protocol.handle(createSetupTradeMessageD(trade));

        assertThat(trade.getTradeState()).isEqualTo(FAILED);
        assertThat(trade.findDaemonProblem()).isEmpty();
        verify(networkService).confidentialSend(any(MuSigReportErrorMessage.class), any(), any());
    }

    // ADR-0009 R1: from the marker on the trade counts as committed, so a permanent refusal is reconciled
    @Test
    void givenPermanentDaemonErrorAfterTheMarker_whenSigningFails_thenTradeReconcilesAndDoesNotFail()
            throws UnresolvableProtobufException {
        MuSigTrade trade = createTakerTradeWaitingForMessageD();
        MuSigProtocol protocol = new MuSigSellerAsTakerProtocol(serviceProvider, trade);
        writeMarkerOnPersist(trade);
        when(blockingStub.signDepositTx(any(DepositTxSignatureRequest.class))).thenThrow(MusigdTestFailures.permanent());

        protocol.handle(createSetupTradeMessageD(trade));

        assertThat(trade.getTradeState()).isEqualTo(TAKER_CREATED_NONCE_SHARES_AND_PARTIAL_SIGNATURES);
        assertThat(trade.isCommitted()).isTrue();
        assertThat(trade.findDaemonProblem().orElseThrow().getDecision())
                .isEqualTo(MuSigStepDecision.RECONCILE);
        verify(networkService, never()).confidentialSend(any(), any(), any());
    }

    // ADR-0009 Open point 13: a local failure after the daemon may have signed (here an unreadable SignDepositTx
    // response) keeps the trade and raises the alert instead of failing it and reporting to the peer
    @Test
    void givenUnreadableSigningResponseAfterTheMarker_whenTheStepFails_thenTradeRaisesTheAlertAndDoesNotFail()
            throws UnresolvableProtobufException {
        MuSigTrade trade = createTakerTradeWaitingForMessageD();
        MuSigProtocol protocol = new MuSigSellerAsTakerProtocol(serviceProvider, trade);
        writeMarkerOnPersist(trade);
        when(blockingStub.signDepositTx(any(DepositTxSignatureRequest.class)))
                .thenReturn(bisq.trade.protobuf.DepositPsbt.getDefaultInstance());
        SetupTradeMessage_D message = createSetupTradeMessageD(trade);

        protocol.handle(message);

        assertThat(trade.getTradeState()).isEqualTo(TAKER_CREATED_NONCE_SHARES_AND_PARTIAL_SIGNATURES);
        assertThat(trade.getEventQueue()).containsExactly(message);
        MuSigDaemonProblem problem = trade.findDaemonProblem().orElseThrow();
        assertThat(problem.getDecision()).isEqualTo(MuSigStepDecision.ALERT);
        assertThat(problem.getOutcome()).isEqualTo(MusigdOutcome.MAYBE_APPLIED);
        assertThat(trade.getErrorMessage()).isNull();
        verify(networkService, never()).confidentialSend(any(), any(), any());
    }

    // A refused peer message past the commit point is dropped, and a valid message of the peer still completes the step
    @Test
    void givenRefusedPeerMessagePastTheCommitPoint_whenAValidOneFollows_thenTheTradeGoesOn()
            throws UnresolvableProtobufException {
        MuSigTrade trade = copyTradeWithState(createTrade(), BUYER_INITIATED_PAYMENT);
        MuSigProtocol protocol = new MuSigBuyerAsMakerProtocol(serviceProvider, trade);
        PaymentReceivedMessage_F refused = createPaymentReceivedMessage(trade, "refused-payment-received-message",
                trade.getMyself().getNetworkId(), trade.getMyself().getNetworkId(), trade.getProtocolVersion());
        CloseTradeResponse closeTradeResponse = new CloseTradeResponse(Optional.of(MuSigTestKeys.scalar(9)),
                Optional.empty(), Optional.empty());
        doReturn(closeTradeResponse.toProto(false)).when(blockingStub).closeTrade(any(CloseTradeRequest.class));

        protocol.handle(refused);

        assertThat(trade.getTradeState()).isEqualTo(BUYER_INITIATED_PAYMENT);
        assertThat(trade.getEventQueue()).isEmpty();
        verify(blockingStub, never()).closeTrade(any(CloseTradeRequest.class));

        protocol.handle(createPaymentReceivedMessage(trade));

        assertThat(trade.getTradeState()).isEqualTo(BUYER_CLOSED_TRADE);
        verify(networkService, never()).confidentialSend(any(MuSigReportErrorMessage.class), any(), any());
    }

    // INV-0009-31: the marker is on disk before SignDepositTx; a failed write leaves the daemon uncalled. The trade
    // stays before the commit point, so a setup older than SETUP_TTL fails
    @Test
    void givenFailingWriteOfTheMarkerOfAnExpiredSetup_whenMessageDArrives_thenTheDaemonIsNotCalledAndTheTradeFails()
            throws UnresolvableProtobufException {
        MuSigTrade trade = createTakerTradeWaitingForMessageD(STALE_TAKE_OFFER_DATE);
        MuSigProtocol protocol = new MuSigSellerAsTakerProtocol(serviceProvider, trade);
        SetupTradeMessage_D message = createSetupTradeMessageD(trade);
        // The service fails to write the marker and takes it back (MuSigTradeServiceTest)
        doAnswer(invocation -> {
            throw new MuSigTradePersistenceException("write failed", new IOException("disk full"));
        }).when(tradeService).persistDepositSigningMarker(eq(trade), any());

        protocol.handle(message);

        verify(blockingStub, never()).signDepositTx(any(DepositTxSignatureRequest.class));
        assertThat(trade.isCommitted()).isFalse();
        assertThat(trade.getTradeState()).isEqualTo(FAILED);
    }

    // step-failures.md rule 24, the step first: the end of an expired setup waits for the SignDepositTx step in flight.
    // The step wrote the marker before its daemon call, so the end leaves the committed trade alone
    @Test
    void givenSignDepositTxInFlight_whenTheExpiredSetupIsEnded_thenTheEndWaitsAndLeavesTheCommittedTrade()
            throws Exception {
        MuSigTrade trade = createTakerTradeWaitingForMessageD(STALE_TAKE_OFFER_DATE);
        MuSigProtocol protocol = new MuSigSellerAsTakerProtocol(serviceProvider, trade);
        writeMarkerOnPersist(trade);
        CountDownLatch signing = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        when(blockingStub.signDepositTx(any(DepositTxSignatureRequest.class))).thenAnswer(invocation -> {
            signing.countDown();
            assertThat(release.await(10, SECONDS)).isTrue();
            return depositPsbtProto();
        });
        when(blockingStub.publishDepositTx(any(PublishDepositTxRequest.class)))
                .thenReturn(List.of(TxConfirmationStatus.getDefaultInstance()).iterator());
        SetupTradeMessage_D message = createSetupTradeMessageD(trade);
        ExecutorService threads = Executors.newFixedThreadPool(2);
        try {
            Future<?> step = threads.submit(() -> protocol.handle(message));
            assertThat(signing.await(10, SECONDS)).isTrue();

            AtomicReference<Thread> endThread = new AtomicReference<>();
            Future<Boolean> end = threads.submit(() -> {
                endThread.set(Thread.currentThread());
                return MuSigSetupExpiry.endIfExpired(protocol, STALE_TAKE_OFFER_DATE, System.currentTimeMillis());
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
        assertThat(trade.isCommitted()).isTrue();
        assertThat(trade.getTradeState()).isIn(TAKER_SIGNED_DEPOSIT_TX, TAKER_SIGNED_AND_PUBLISHED_DEPOSIT_TX);
        verify(networkService, never()).confidentialSend(any(MuSigReportErrorMessage.class), any(), any());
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

    // step-failures.md rule 24, the end first: a setup which ended before message D arrived signs nothing for it
    @Test
    void givenAnExpiredSetupWhichEnded_whenMessageDArrives_thenNothingIsSigned() throws Exception {
        MuSigTrade trade = createTakerTradeWaitingForMessageD(STALE_TAKE_OFFER_DATE);
        MuSigProtocol protocol = new MuSigSellerAsTakerProtocol(serviceProvider, trade);
        writeMarkerOnPersist(trade);
        stubDepositSigningAndPublishing();

        assertThat(MuSigSetupExpiry.endIfExpired(protocol, STALE_TAKE_OFFER_DATE, System.currentTimeMillis())).isTrue();

        assertThat(trade.getTradeState()).isEqualTo(FAILED);
        assertThat(trade.getTradeProtocolFailure()).isEqualTo(TradeProtocolFailure.SETUP_EXPIRED);
        ArgumentCaptor<MuSigReportErrorMessage> report = ArgumentCaptor.forClass(MuSigReportErrorMessage.class);
        verify(networkService, times(1)).confidentialSend(report.capture(), any(), any());
        assertThat(report.getValue().getTradeProtocolFailure()).isEqualTo(TradeProtocolFailure.SETUP_EXPIRED);

        protocol.handle(createSetupTradeMessageD(trade));

        assertThat(trade.getTradeState()).isEqualTo(FAILED);
        assertThat(trade.isCommitted()).isFalse();
        verify(tradeService, never()).persistDepositSigningMarker(eq(trade), any());
        verify(blockingStub, never()).signDepositTx(any(DepositTxSignatureRequest.class));
    }

    // mu-sig-pending-setups.md rule 5: 1 ms before SETUP_TTL the setup goes on, at SETUP_TTL it ends
    @Test
    void givenASetupOneMillisecondBeforeTheSetupTtl_whenItIsChecked_thenItGoesOnAndAtTheSetupTtlItEnds()
            throws Exception {
        long takeOfferDate = System.currentTimeMillis();
        MuSigTrade trade = createTakerTradeWaitingForMessageD(takeOfferDate);
        MuSigProtocol protocol = new MuSigSellerAsTakerProtocol(serviceProvider, trade);
        long setupTtl = MuSigStepFailurePolicy.SETUP_TTL.toMillis();

        assertThat(MuSigSetupExpiry.isCandidate(trade, takeOfferDate, takeOfferDate + setupTtl - 1)).isFalse();
        assertThat(MuSigSetupExpiry.endIfExpired(protocol, takeOfferDate, takeOfferDate + setupTtl - 1)).isFalse();
        assertThat(trade.getTradeState()).isEqualTo(TAKER_CREATED_NONCE_SHARES_AND_PARTIAL_SIGNATURES);

        assertThat(MuSigSetupExpiry.isCandidate(trade, takeOfferDate, takeOfferDate + setupTtl)).isTrue();
        assertThat(MuSigSetupExpiry.endIfExpired(protocol, takeOfferDate, takeOfferDate + setupTtl)).isTrue();
        assertThat(trade.getTradeState()).isEqualTo(FAILED);
    }

    // A trade which wrote the marker after the lock-free selection is left alone by the check under the monitor
    @Test
    void givenATradeWhichBecameCommittedAfterItsSelection_whenItIsChecked_thenItStays() throws Exception {
        MuSigTrade trade = createTakerTradeWaitingForMessageD(STALE_TAKE_OFFER_DATE);
        MuSigProtocol protocol = new MuSigSellerAsTakerProtocol(serviceProvider, trade);
        long now = System.currentTimeMillis();
        assertThat(MuSigSetupExpiry.isCandidate(trade, STALE_TAKE_OFFER_DATE, now)).isTrue();

        trade.markDepositSigningStarted(now);

        assertThat(MuSigSetupExpiry.endIfExpired(protocol, STALE_TAKE_OFFER_DATE, now)).isFalse();
        assertThat(trade.getTradeState()).isEqualTo(TAKER_CREATED_NONCE_SHARES_AND_PARTIAL_SIGNATURES);
        verify(networkService, never()).confidentialSend(any(MuSigReportErrorMessage.class), any(), any());
    }

    // The taker counts from its own take offer date. The maker counts from its own admission date, whichever date the
    // taker chose, and a setup stored before the start of the service from the earlier of the take offer date and
    // that start
    @Test
    void theExpiryStartIsTheTakeOfferDateForTheTakerAndTheAdmissionDateForTheMaker() {
        long takeOfferDate = System.currentTimeMillis();
        MuSigTrade takersTrade = createTrade(false, true, takeOfferDate);
        MuSigTrade makersTrade = createTrade(true, false, takeOfferDate);

        assertThat(MuSigSetupExpiry.expiryStart(takersTrade, Optional.of(takeOfferDate - 5), takeOfferDate - 7))
                .isEqualTo(takeOfferDate);
        assertThat(MuSigSetupExpiry.expiryStart(makersTrade, Optional.of(takeOfferDate - 5), takeOfferDate - 7))
                .isEqualTo(takeOfferDate - 5);
        assertThat(MuSigSetupExpiry.expiryStart(makersTrade, Optional.of(takeOfferDate + 5), takeOfferDate - 7))
                .isEqualTo(takeOfferDate + 5);
        assertThat(MuSigSetupExpiry.expiryStart(makersTrade, Optional.empty(), takeOfferDate - 7))
                .isEqualTo(takeOfferDate - 7);
        assertThat(MuSigSetupExpiry.expiryStart(makersTrade, Optional.empty(), takeOfferDate + 7))
                .isEqualTo(takeOfferDate);
    }

    // INV-0009-31: in a fresh setup a failed write of the marker keeps the step, and the next attempt writes the
    // marker and signs once
    @Test
    void givenFailingWriteOfTheMarkerOfAFreshSetup_whenMessageDArrives_thenTheStepIsKeptAndRunsAgain()
            throws UnresolvableProtobufException {
        MuSigTrade trade = createTakerTradeWaitingForMessageD(System.currentTimeMillis());
        MuSigProtocol protocol = new MuSigSellerAsTakerProtocol(serviceProvider, trade);
        stubDepositSigningAndPublishing();
        SetupTradeMessage_D message = createSetupTradeMessageD(trade);
        // The service takes a marker whose first write failed back (MuSigTradeServiceTest), so none is set here
        doAnswer(invocation -> {
            throw new MuSigTradePersistenceException("write failed", new IOException("disk full"));
        }).doAnswer(invocation -> {
            trade.markDepositSigningStarted(1);
            return null;
        }).when(tradeService).persistDepositSigningMarker(eq(trade), any());

        protocol.handle(message);

        assertThat(trade.getTradeState()).isEqualTo(TAKER_CREATED_NONCE_SHARES_AND_PARTIAL_SIGNATURES);
        assertThat(trade.isCommitted()).isFalse();
        assertThat(trade.getEventQueue()).containsExactly(message);
        assertThat(trade.findDaemonProblem().orElseThrow().getDecision()).isEqualTo(MuSigStepDecision.RETRY);
        verify(blockingStub, never()).signDepositTx(any(DepositTxSignatureRequest.class));

        protocol.continueTrade();

        assertThat(trade.getTradeState()).isEqualTo(TAKER_SIGNED_AND_PUBLISHED_DEPOSIT_TX);
        assertThat(trade.isCommitted()).isTrue();
        assertThat(trade.findDaemonProblem()).isEmpty();
        verify(tradeService, times(2)).persistDepositSigningMarker(eq(trade), any());
        verify(blockingStub, times(1)).signDepositTx(any(DepositTxSignatureRequest.class));
    }

    // queued-trade-messages.md rule 6: the copies of message D under other message IDs whose step is kept leave the
    // first one in the stored queue. Before the marker the end of the expired setup clears it; from the marker on the
    // SETUP_TTL of bisq2 does not apply
    @ParameterizedTest(name = "marker written: {0}, {1}")
    @CsvSource({"false, RETRY", "true, RETRY", "true, RECONCILE"})
    void copiesOfAKeptMessageDLeaveTheFirstQueuedUntilAnExpiredSetupEndsBeforeTheMarker(boolean markerWritten,
                                                                                         MuSigStepDecision decision)
            throws UnresolvableProtobufException {
        long takeOfferDate = System.currentTimeMillis();
        long expiry = takeOfferDate + MuSigStepFailurePolicy.SETUP_TTL.toMillis();
        MuSigTrade trade = createTakerTradeWaitingForMessageD(takeOfferDate);
        MuSigProtocol protocol = new MuSigSellerAsTakerProtocol(serviceProvider, trade);
        if (markerWritten) {
            writeMarkerOnPersist(trade);
            when(blockingStub.signDepositTx(any(DepositTxSignatureRequest.class)))
                    .thenThrow(decision == MuSigStepDecision.RETRY
                            ? MusigdTestFailures.retryable()
                            : MusigdTestFailures.maybeApplied());
        } else {
            doAnswer(invocation -> {
                throw new MuSigTradePersistenceException("write failed", new IOException("disk full"));
            }).when(tradeService).persistDepositSigningMarker(eq(trade), any());
        }
        SetupTradeMessage_D first = createSetupTradeMessageD(trade, "first");

        protocol.handle(first);
        protocol.handle(createSetupTradeMessageD(trade, "copy"));

        assertThat(trade.isCommitted()).isEqualTo(markerWritten);
        assertThat(trade.findDaemonProblem().orElseThrow().getDecision()).isEqualTo(decision);
        assertThat(trade.findDaemonProblem().orElseThrow().getAttempts()).isEqualTo(1);
        assertThat(MuSigTrade.fromProto(trade.toProto(false)).getEventQueue()).containsExactly(first);

        assertThat(MuSigSetupExpiry.endIfExpired(protocol, takeOfferDate, expiry)).isEqualTo(!markerWritten);

        assertThat(trade.getTradeState()).isEqualTo(markerWritten
                ? TAKER_CREATED_NONCE_SHARES_AND_PARTIAL_SIGNATURES
                : FAILED);
        assertThat(trade.getEventQueue()).hasSize(markerWritten ? 1 : 0);
    }

    // musigd ended the setup before it signed, so the trade fails although another copy of message D is kept
    @Test
    void givenAKeptMessageDAtTheMarker_whenACopyGetsSetupAborted_thenTheTradeFails()
            throws UnresolvableProtobufException {
        MuSigTrade trade = createTakerTradeWaitingForMessageD(System.currentTimeMillis());
        MuSigProtocol protocol = new MuSigSellerAsTakerProtocol(serviceProvider, trade);
        writeMarkerOnPersist(trade);
        when(blockingStub.signDepositTx(any(DepositTxSignatureRequest.class)))
                .thenThrow(MusigdTestFailures.retryable())
                .thenThrow(MusigdTestFailures.setupAborted());
        protocol.handle(createSetupTradeMessageD(trade, "first"));
        assertThat(trade.getEventQueue()).hasSize(1);

        protocol.handle(createSetupTradeMessageD(trade, "copy"));

        assertThat(trade.getTradeState()).isEqualTo(FAILED);
        assertThat(trade.getEventQueue()).isEmpty();
    }

    // queued-trade-messages.md, limitation "Kept events of a MuSig trade": the record keeps the refusal of the first
    // message D, so the policy decides FAIL while musigd reports its setup. The call of the dropped copy can still
    // commit after that answer, so the trade service asks musigd to abort the setup before it fails the trade
    // (step-failures.md rule 11a; the tests atTheMarker of MuSigTradeServiceTest)
    @Test
    void givenARefusedMessageDAtTheMarker_whenACopyMayHaveApplied_thenTheReconciliationGoesByTheFirst()
            throws UnresolvableProtobufException {
        MuSigTrade trade = createTakerTradeWaitingForMessageD(System.currentTimeMillis());
        MuSigProtocol protocol = new MuSigSellerAsTakerProtocol(serviceProvider, trade);
        writeMarkerOnPersist(trade);
        when(blockingStub.signDepositTx(any(DepositTxSignatureRequest.class)))
                .thenThrow(MusigdTestFailures.permanent())
                .thenThrow(MusigdTestFailures.maybeApplied());
        SetupTradeMessage_D first = createSetupTradeMessageD(trade, "first");
        protocol.handle(first);
        MuSigDaemonProblem recordOfTheFirst = trade.findDaemonProblem().orElseThrow();
        assertThat(decideForAnUncommittedSetup(trade)).isEqualTo(MuSigStepDecision.FAIL);

        protocol.handle(createSetupTradeMessageD(trade, "copy"));

        verify(blockingStub, times(2)).signDepositTx(any(DepositTxSignatureRequest.class));
        assertThat(trade.getEventQueue()).containsExactly(first);
        assertThat(trade.findDaemonProblem()).contains(recordOfTheFirst);
        assertThat(decideForAnUncommittedSetup(trade)).isEqualTo(MuSigStepDecision.FAIL);
    }

    // The reconciliation of the kept step of the trade while musigd reports its setup
    private static MuSigStepDecision decideForAnUncommittedSetup(MuSigTrade trade) {
        MuSigDaemonProblem problem = trade.findDaemonProblem().orElseThrow();
        assertThat(problem.getDecision()).isEqualTo(MuSigStepDecision.RECONCILE);
        return MuSigStepFailurePolicy.decideAfterStatus(trade.getCommitPosition(),
                Optional.of(MuSigDaemonTradeStatus.fromProto(bisq.trade.protobuf.TradeStatus.newBuilder()
                        .setStatus("setup")
                        .build())),
                problem.getOutcome() == MusigdOutcome.NOT_APPLIED_PERMANENT);
    }

    // Message D while the wallet syncs. The marker step holds the signing back, the protocol keeps the step as
    // one that signed nothing, and the next attempt after the sync signs once
    @Test
    void givenWalletNotSynced_whenMessageDArrives_thenTheStepIsKeptWithoutSigningAndRunsAgain()
            throws UnresolvableProtobufException {
        MuSigTrade trade = createTakerTradeWaitingForMessageD(System.currentTimeMillis());
        MuSigProtocol protocol = new MuSigSellerAsTakerProtocol(serviceProvider, trade);
        stubDepositSigningAndPublishing();
        SetupTradeMessage_D message = createSetupTradeMessageD(trade);
        doAnswer(invocation -> {
            throw new MuSigWalletNotSyncedException("wallet syncs");
        }).doAnswer(invocation -> {
            trade.markDepositSigningStarted(1);
            return null;
        }).when(tradeService).persistDepositSigningMarker(eq(trade), any());

        protocol.handle(message);

        assertThat(trade.getTradeState()).isEqualTo(TAKER_CREATED_NONCE_SHARES_AND_PARTIAL_SIGNATURES);
        assertThat(trade.isCommitted()).isFalse();
        assertThat(trade.getEventQueue()).containsExactly(message);
        assertThat(trade.findDaemonProblem().orElseThrow().getDecision()).isEqualTo(MuSigStepDecision.RETRY);
        verify(blockingStub, never()).signDepositTx(any(DepositTxSignatureRequest.class));

        protocol.continueTrade();

        assertThat(trade.getTradeState()).isEqualTo(TAKER_SIGNED_AND_PUBLISHED_DEPOSIT_TX);
        verify(blockingStub, times(1)).signDepositTx(any(DepositTxSignatureRequest.class));
    }

    // The service ends the setup when a peer's report arrived during a failed first marker write: its
    // IllegalStateException fails the trade, which is still in the state of the step, instead of a discard
    @Test
    void givenPeersReportDuringAFailedMarkerWrite_whenMessageDArrives_thenTheTradeFails()
            throws UnresolvableProtobufException {
        MuSigTrade trade = createTakerTradeWaitingForMessageD(System.currentTimeMillis());
        MuSigProtocol protocol = new MuSigSellerAsTakerProtocol(serviceProvider, trade);
        stubDepositSigningAndPublishing();
        doAnswer(invocation -> {
            IllegalStateException peerFailed = new IllegalStateException("The peer reported an error");
            peerFailed.addSuppressed(new MuSigTradePersistenceException("write failed", new IOException("disk full")));
            throw peerFailed;
        }).when(tradeService).persistDepositSigningMarker(eq(trade), any());

        protocol.handle(createSetupTradeMessageD(trade));

        assertThat(trade.getTradeState()).isEqualTo(FAILED);
        assertThat(trade.isCommitted()).isFalse();
        verify(blockingStub, never()).signDepositTx(any(DepositTxSignatureRequest.class));
    }

    // ADR-0009 R3: musigd replays a retried request only if it is identical, so a kept SignDepositTx step sends the
    // same request again
    @Test
    void givenRetryableSigningFailure_whenTheStepRunsAgain_thenItSendsTheSameSignatureRequest()
            throws UnresolvableProtobufException {
        MuSigTrade trade = createTakerTradeWaitingForMessageD();
        MuSigProtocol protocol = new MuSigSellerAsTakerProtocol(serviceProvider, trade);
        writeMarkerOnPersist(trade);
        stubDepositSigningAndPublishing();
        when(blockingStub.signDepositTx(any(DepositTxSignatureRequest.class)))
                .thenThrow(MusigdTestFailures.retryable())
                .thenReturn(bisq.trade.protobuf.DepositPsbt.newBuilder()
                        .setDepositPsbt(ByteString.copyFrom(MuSigTestPsbts.psbt()))
                        .build());

        protocol.handle(createSetupTradeMessageD(trade));
        assertThat(trade.findDaemonProblem().orElseThrow().getDecision()).isEqualTo(MuSigStepDecision.RETRY);
        protocol.continueTrade();

        assertThat(trade.getTradeState()).isEqualTo(TAKER_SIGNED_AND_PUBLISHED_DEPOSIT_TX);
        ArgumentCaptor<DepositTxSignatureRequest> requests = ArgumentCaptor.forClass(DepositTxSignatureRequest.class);
        verify(blockingStub, times(2)).signDepositTx(requests.capture());
        assertThat(requests.getAllValues().get(1).toByteArray()).isEqualTo(requests.getAllValues().get(0).toByteArray());
    }

    // ADR-0009 R1: the taker signs on message D and publishes in a step of its own
    @Test
    void givenMessageD_whenTheTakerSigns_thenItPublishesInTheNextStepAndSendsTheDepositTx()
            throws UnresolvableProtobufException {
        MuSigTrade trade = createTakerTradeWaitingForMessageD();
        MuSigProtocol protocol = new MuSigSellerAsTakerProtocol(serviceProvider, trade);
        writeMarkerOnPersist(trade);
        stubDepositSigningAndPublishing();

        protocol.handle(createSetupTradeMessageD(trade));

        assertThat(trade.getTradeState()).isEqualTo(TAKER_SIGNED_AND_PUBLISHED_DEPOSIT_TX);
        verify(tradeService).persistDepositSigningMarker(eq(trade), any());
        verify(blockingStub).signDepositTx(any(DepositTxSignatureRequest.class));
        verify(blockingStub).publishDepositTx(any(PublishDepositTxRequest.class));
        verify(networkService).confidentialSend(any(SendAccountPayloadAndDepositTxMessage.class), any(), any());
    }

    // INV-0009-32: an error of PublishDepositTx reaches the handler, and the publish alone runs again
    @Test
    void givenPublishInDoubt_whenThePublishFails_thenOnlyThePublishRunsAgain() throws UnresolvableProtobufException {
        MuSigTrade trade = createTakerTradeWaitingForMessageD();
        MuSigProtocol protocol = new MuSigSellerAsTakerProtocol(serviceProvider, trade);
        writeMarkerOnPersist(trade);
        stubDepositSigningAndPublishing();
        Iterator<TxConfirmationStatus> failingStream = new Iterator<>() {
            @Override
            public boolean hasNext() {
                throw MusigdTestFailures.maybeApplied();
            }

            @Override
            public TxConfirmationStatus next() {
                throw new NoSuchElementException();
            }
        };
        when(blockingStub.publishDepositTx(any(PublishDepositTxRequest.class))).thenReturn(failingStream);

        protocol.handle(createSetupTradeMessageD(trade));

        assertThat(trade.getTradeState()).isEqualTo(TAKER_SIGNED_DEPOSIT_TX);
        assertThat(trade.getEventQueue()).singleElement().isInstanceOf(PublishDepositTxEvent.class);
        assertThat(trade.findDaemonProblem().orElseThrow().getStep()).isEqualTo("PublishDepositTxEvent");
        verify(networkService, never()).confidentialSend(any(), any(), any());

        doReturn(List.of(TxConfirmationStatus.getDefaultInstance()).iterator())
                .when(blockingStub).publishDepositTx(any(PublishDepositTxRequest.class));
        protocol.continueTrade();

        assertThat(trade.getTradeState()).isEqualTo(TAKER_SIGNED_AND_PUBLISHED_DEPOSIT_TX);
        assertThat(trade.findDaemonProblem()).isEmpty();
        verify(blockingStub, times(1)).signDepositTx(any(DepositTxSignatureRequest.class));
        // musigd replays only an identical request (ADR-0009 R3)
        ArgumentCaptor<PublishDepositTxRequest> requests = ArgumentCaptor.forClass(PublishDepositTxRequest.class);
        verify(blockingStub, times(2)).publishDepositTx(requests.capture());
        assertThat(requests.getAllValues().get(1).toByteArray()).isEqualTo(requests.getAllValues().get(0).toByteArray());
        verify(networkService).confidentialSend(any(SendAccountPayloadAndDepositTxMessage.class), any(), any());
    }

    // A restored trade in TAKER_SIGNED_DEPOSIT_TX has no stored PublishDepositTxEvent; continueTrade fires it
    @Test
    void givenRestoredSignedTakerTrade_whenTheTradeContinues_thenItPublishes() throws UnresolvableProtobufException {
        MuSigTrade trade = createTakerTradeWaitingForMessageD();
        MuSigProtocol protocol = new MuSigSellerAsTakerProtocol(serviceProvider, trade);
        writeMarkerOnPersist(trade);
        stubDepositSigningAndPublishing();
        when(blockingStub.publishDepositTx(any(PublishDepositTxRequest.class)))
                .thenThrow(MusigdTestFailures.retryable());
        protocol.handle(createSetupTradeMessageD(trade));
        MuSigTrade restored = MuSigTrade.fromProto(trade.toProto(false));
        restored.setProtocolVersion(MuSigProtocol.VERSION);
        MuSigProtocol restoredProtocol = new MuSigSellerAsTakerProtocol(serviceProvider, restored);
        doReturn(List.of(TxConfirmationStatus.getDefaultInstance()).iterator())
                .when(blockingStub).publishDepositTx(any(PublishDepositTxRequest.class));

        assertThat(restored.getTradeState()).isEqualTo(TAKER_SIGNED_DEPOSIT_TX);
        assertThat(restored.isCommitted()).isTrue();
        assertThat(restored.findDaemonProblem()).isPresent();
        restoredProtocol.continueTrade();

        assertThat(restored.getTradeState()).isEqualTo(TAKER_SIGNED_AND_PUBLISHED_DEPOSIT_TX);
    }

    // ADR-0009 R1 and R4: after the marker a peer's error report does not end the trade, also before the commit state
    @Test
    void givenMarkerWritten_whenThePeerReportsAnError_thenTheTradeGoesOn() throws UnresolvableProtobufException {
        MuSigTrade trade = createTakerTradeWaitingForMessageD();
        MuSigProtocol protocol = new MuSigSellerAsTakerProtocol(serviceProvider, trade);
        trade.markDepositSigningStarted(1);

        protocol.handle(createReportErrorMessage(trade, "report-1", "peer error"));

        assertThat(trade.getTradeState()).isEqualTo(TAKER_CREATED_NONCE_SHARES_AND_PARTIAL_SIGNATURES);
        assertThat(trade.getPeersErrorMessage()).isEqualTo("peer error");
        assertThat(trade.getEventQueue()).isEmpty();
    }

    @Test
    void givenKeptStep_whenTheReconciliationFailsTheTrade_thenTheTradeFails() throws UnresolvableProtobufException {
        MuSigTrade trade = createTakerTradeWaitingForMessageD();
        MuSigProtocol protocol = new MuSigSellerAsTakerProtocol(serviceProvider, trade);

        protocol.failAfterReconciliation("musigd reported trade status ABORTED");

        assertThat(trade.getTradeState()).isEqualTo(FAILED);
        assertThat(trade.getErrorMessage()).contains("ABORTED");
    }

    // The daemon calls and the marker write of a step run outside of the monitor of the protocol
    @Test
    void givenMessageD_whenTheTakerSignsAndPublishes_thenNoDaemonCallAndNoMarkerWriteRunsUnderTheMonitor()
            throws UnresolvableProtobufException {
        MuSigTrade trade = createTakerTradeWaitingForMessageD();
        MuSigProtocol protocol = new MuSigSellerAsTakerProtocol(serviceProvider, trade);
        List<String> callsUnderTheMonitor = new CopyOnWriteArrayList<>();
        doAnswer(invocation -> {
            recordIfUnderMonitor(protocol, "persistDepositSigningMarker", callsUnderTheMonitor);
            MuSigStepGuard guard = invocation.getArgument(1);
            assertThat(guard.runIfCurrent(() -> trade.markDepositSigningStarted(1))).isTrue();
            return null;
        }).when(tradeService).persistDepositSigningMarker(eq(trade), any());
        when(blockingStub.signDepositTx(any(DepositTxSignatureRequest.class))).thenAnswer(invocation -> {
            recordIfUnderMonitor(protocol, "signDepositTx", callsUnderTheMonitor);
            return depositPsbtProto();
        });
        when(blockingStub.publishDepositTx(any(PublishDepositTxRequest.class))).thenAnswer(invocation -> {
            recordIfUnderMonitor(protocol, "publishDepositTx", callsUnderTheMonitor);
            return List.of(TxConfirmationStatus.getDefaultInstance()).iterator();
        });

        protocol.handle(createSetupTradeMessageD(trade));

        assertThat(trade.getTradeState()).isEqualTo(TAKER_SIGNED_AND_PUBLISHED_DEPOSIT_TX);
        assertThat(callsUnderTheMonitor).isEmpty();
    }

    // A peer's error report which arrives while the daemon signs is handled meanwhile. After the marker it
    // records the report and the trade goes on (ADR-0009 D3 R4).
    @Test
    void givenPeerErrorReportDuringTheSigning_whenItArrives_thenItIsHandledMeanwhileAndTheTradeGoesOn()
            throws Exception {
        MuSigTrade trade = createTakerTradeWaitingForMessageD();
        MuSigProtocol protocol = new MuSigSellerAsTakerProtocol(serviceProvider, trade);
        writeMarkerOnPersist(trade);
        stubDepositSigningAndPublishing();
        ExecutorService peer = Executors.newSingleThreadExecutor();
        try {
            when(blockingStub.signDepositTx(any(DepositTxSignatureRequest.class))).thenAnswer(invocation -> {
                peer.submit(() -> protocol.handle(createReportErrorMessage(trade, "report", "peer failed")))
                        .get(5, SECONDS);
                return depositPsbtProto();
            });

            protocol.handle(createSetupTradeMessageD(trade));

            assertThat(trade.getPeersErrorMessage()).isEqualTo("peer failed");
            assertThat(trade.getTradeState()).isEqualTo(TAKER_SIGNED_AND_PUBLISHED_DEPOSIT_TX);
        } finally {
            peer.shutdownNow();
        }
    }

    // The state changes between the daemon call and the commit. The step is discarded: no marker, no
    // signature, and nothing is sent.
    @Test
    void givenPeerErrorReportBeforeTheMarker_whenItArrivesDuringTheStep_thenTheStepIsDiscarded() throws Exception {
        MuSigTrade trade = createTakerTradeWaitingForMessageD(System.currentTimeMillis());
        MuSigProtocol protocol = new MuSigSellerAsTakerProtocol(serviceProvider, trade);
        stubDepositSigningAndPublishing();
        ExecutorService peer = Executors.newSingleThreadExecutor();
        try {
            // As MuSigTradeService.persistDepositSigningMarker, which sets the marker only for a current step
            doAnswer(invocation -> {
                peer.submit(() -> protocol.handle(createReportErrorMessage(trade, "report", "peer failed")))
                        .get(5, SECONDS);
                MuSigStepGuard guard = invocation.getArgument(1);
                if (!guard.runIfCurrent(() -> trade.markDepositSigningStarted(1))) {
                    throw new IllegalStateException("The step is not current anymore");
                }
                return null;
            }).when(tradeService).persistDepositSigningMarker(eq(trade), any());

            protocol.handle(createSetupTradeMessageD(trade));

            assertThat(trade.getTradeState()).isEqualTo(FAILED_AT_PEER);
            assertThat(trade.isCommitted()).isFalse();
            assertThat(trade.getMyself().getMyDepositPsbt()).isEmpty();
            verify(blockingStub, never()).signDepositTx(any(DepositTxSignatureRequest.class));
            verify(networkService, never()).confidentialSend(any(SendAccountPayloadAndDepositTxMessage.class),
                    any(), any());
        } finally {
            peer.shutdownNow();
        }
    }

    // The trade service removed the trade during the daemon call, so its result is discarded
    @Test
    void givenRetiredProtocol_whenTheDaemonCallOfAStepReturns_thenTheResultIsDiscarded()
            throws UnresolvableProtobufException {
        MuSigTrade trade = createTakerTradeWaitingForMessageD();
        MuSigProtocol protocol = new MuSigSellerAsTakerProtocol(serviceProvider, trade);
        writeMarkerOnPersist(trade);
        stubDepositSigningAndPublishing();
        when(blockingStub.signDepositTx(any(DepositTxSignatureRequest.class))).thenAnswer(invocation -> {
            protocol.retire();
            return depositPsbtProto();
        });

        protocol.handle(createSetupTradeMessageD(trade));

        assertThat(trade.getTradeState()).isEqualTo(TAKER_CREATED_NONCE_SHARES_AND_PARTIAL_SIGNATURES);
        assertThat(trade.getMyself().getMyDepositPsbt()).isEmpty();
        verify(blockingStub, never()).publishDepositTx(any(PublishDepositTxRequest.class));
        verify(networkService, never()).confidentialSend(any(SendAccountPayloadAndDepositTxMessage.class),
                any(), any());
    }

    // One step of a trade calls the daemon at a time. A copy of the message which arrives meanwhile does not
    // wait for the call. It is dropped, as a step of its type is in flight; from the new state it would be dropped too.
    @Test
    void givenCopyOfMessageDDuringTheSigning_whenItArrives_thenItIsDroppedAndTheDaemonSignsOnce()
            throws Exception {
        MuSigTrade trade = createTakerTradeWaitingForMessageD();
        MuSigProtocol protocol = new MuSigSellerAsTakerProtocol(serviceProvider, trade);
        writeMarkerOnPersist(trade);
        stubDepositSigningAndPublishing();
        SetupTradeMessage_D message = createSetupTradeMessageD(trade);
        ExecutorService peer = Executors.newSingleThreadExecutor();
        try {
            when(blockingStub.signDepositTx(any(DepositTxSignatureRequest.class))).thenAnswer(invocation -> {
                peer.submit(() -> protocol.handle(message)).get(5, SECONDS);
                return depositPsbtProto();
            });

            protocol.handle(message);

            assertThat(trade.getTradeState()).isEqualTo(TAKER_SIGNED_AND_PUBLISHED_DEPOSIT_TX);
            assertThat(trade.getEventQueue()).isEmpty();
            verify(blockingStub, times(1)).signDepositTx(any(DepositTxSignatureRequest.class));
            verify(blockingStub, times(1)).publishDepositTx(any(PublishDepositTxRequest.class));
        } finally {
            peer.shutdownNow();
        }
    }

    // The replay of message C of a maker sends message D again with a new message ID (step-failures.md rule 24a). A taker
    // which applied the first one drops the copy by its type: while its publish is kept, after it, and after the
    // confirmation. Its data, its queue and its daemon do not see the copy
    @ParameterizedTest(name = "{0}")
    @EnumSource(value = MuSigTradeState.class,
            names = {"TAKER_SIGNED_DEPOSIT_TX", "TAKER_SIGNED_AND_PUBLISHED_DEPOSIT_TX", "DEPOSIT_TX_CONFIRMED"})
    void givenACopyOfTheAppliedMessageDWithANewId_whenItArrives_thenItIsDropped(MuSigTradeState state)
            throws Exception {
        MuSigTrade trade = createTakerTradeWaitingForMessageD();
        MuSigProtocol protocol = new MuSigSellerAsTakerProtocol(serviceProvider, trade);
        writeMarkerOnPersist(trade);
        stubDepositSigningAndPublishing();
        if (state == TAKER_SIGNED_DEPOSIT_TX) {
            when(blockingStub.publishDepositTx(any(PublishDepositTxRequest.class)))
                    .thenThrow(MusigdTestFailures.retryable());
        }
        protocol.handle(createSetupTradeMessageD(trade, "first-message-d"));
        if (state == DEPOSIT_TX_CONFIRMED) {
            protocol.handle(new DepositTxConfirmedEvent());
        }
        assertThat(trade.getTradeState()).isEqualTo(state);
        bisq.trade.protobuf.Trade before = trade.toProto(false);
        List<Event> queueBefore = List.copyOf(trade.getEventQueue());
        clearInvocations(blockingStub, networkService);

        protocol.handle(createSetupTradeMessageD(trade, "replayed-message-d"));

        assertThat(trade.toProto(false)).isEqualTo(before);
        assertThat(trade.getEventQueue()).containsExactlyElementsOf(queueBefore);
        verifyNoInteractions(blockingStub, networkService);
    }

    // A taker whose daemon answered SignDepositTx in doubt keeps the first message D. The copy runs the step with the
    // same request, which the daemon answers from its stored response, as the maker sends the same content
    @Test
    void givenACopyOfAKeptMessageDWithANewId_whenItArrives_thenItSendsTheSameRequestAndCompletesTheStep()
            throws Exception {
        MuSigTrade trade = createTakerTradeWaitingForMessageD();
        MuSigProtocol protocol = new MuSigSellerAsTakerProtocol(serviceProvider, trade);
        writeMarkerOnPersist(trade);
        stubDepositSigningAndPublishing();
        when(blockingStub.signDepositTx(any(DepositTxSignatureRequest.class)))
                .thenThrow(MusigdTestFailures.retryable())
                .thenReturn(depositPsbtProto());
        SetupTradeMessage_D first = createSetupTradeMessageD(trade, "first-message-d");
        protocol.handle(first);
        assertThat(trade.getTradeState()).isEqualTo(TAKER_CREATED_NONCE_SHARES_AND_PARTIAL_SIGNATURES);
        assertThat(trade.getEventQueue()).containsExactly(first);

        protocol.handle(createSetupTradeMessageD(trade, "replayed-message-d"));

        assertThat(trade.getTradeState()).isEqualTo(TAKER_SIGNED_AND_PUBLISHED_DEPOSIT_TX);
        assertThat(trade.getEventQueue()).isEmpty();
        assertThat(trade.findDaemonProblem()).isEmpty();
        ArgumentCaptor<DepositTxSignatureRequest> request = ArgumentCaptor.forClass(DepositTxSignatureRequest.class);
        verify(blockingStub, times(2)).signDepositTx(request.capture());
        assertThat(request.getAllValues().get(1)).isEqualTo(request.getAllValues().get(0));
    }

    // Copies of a peer message with other message IDs do not pile up while a step of their type is in flight
    @Test
    void givenCopiesOfMessageDWithOtherIdsDuringTheSigning_whenTheyArrive_thenNoneWaitsAndTheDaemonSignsOnce()
            throws Exception {
        MuSigTrade trade = createTakerTradeWaitingForMessageD();
        MuSigProtocol protocol = new MuSigSellerAsTakerProtocol(serviceProvider, trade);
        writeMarkerOnPersist(trade);
        stubDepositSigningAndPublishing();
        ExecutorService peer = Executors.newSingleThreadExecutor();
        AtomicInteger deferredDuringTheSigning = new AtomicInteger(-1);
        try {
            when(blockingStub.signDepositTx(any(DepositTxSignatureRequest.class))).thenAnswer(invocation -> {
                peer.submit(() -> {
                    for (int i = 0; i < 50; i++) {
                        protocol.handle(createSetupTradeMessageD(trade, "message-d-copy-" + i));
                    }
                    return null;
                }).get(5, SECONDS);
                deferredDuringTheSigning.set(protocol.countDeferredSteps());
                return depositPsbtProto();
            });

            protocol.handle(createSetupTradeMessageD(trade));

            assertThat(deferredDuringTheSigning.get()).isZero();
            assertThat(trade.getTradeState()).isEqualTo(TAKER_SIGNED_AND_PUBLISHED_DEPOSIT_TX);
            verify(blockingStub, times(1)).signDepositTx(any(DepositTxSignatureRequest.class));
        } finally {
            peer.shutdownNow();
        }
    }

    // A step which arrives under the monitor waits once per type, and the retire of the protocol drops it
    @Test
    void givenADeferredStep_whenTheProtocolIsRetired_thenItIsDroppedAndCallsNothing() throws Exception {
        MuSigTrade trade = createTakerTradeWaitingForMessageD();
        MuSigProtocol protocol = new MuSigSellerAsTakerProtocol(serviceProvider, trade);
        writeMarkerOnPersist(trade);
        stubDepositSigningAndPublishing();

        synchronized (protocol) {
            protocol.handle(createSetupTradeMessageD(trade, "message-d-1"));
            protocol.handle(createSetupTradeMessageD(trade, "message-d-2"));
            assertThat(protocol.countDeferredSteps()).isEqualTo(1);
            protocol.retire();
            assertThat(protocol.countDeferredSteps()).isZero();
        }
        protocol.runDeferredSteps();

        assertThat(trade.getTradeState()).isEqualTo(TAKER_CREATED_NONCE_SHARES_AND_PARTIAL_SIGNATURES);
        verify(blockingStub, never()).signDepositTx(any(DepositTxSignatureRequest.class));
    }

    private static void recordIfUnderMonitor(Object monitor, String call, List<String> callsUnderTheMonitor) {
        if (Thread.holdsLock(monitor)) {
            callsUnderTheMonitor.add(call);
        }
    }

    private static bisq.trade.protobuf.DepositPsbt depositPsbtProto() {
        return bisq.trade.protobuf.DepositPsbt.newBuilder()
                .setDepositPsbt(ByteString.copyFrom(MuSigTestPsbts.psbt()))
                .build();
    }

    private void writeMarkerOnPersist(MuSigTrade trade) {
        doAnswer(invocation -> {
            trade.markDepositSigningStarted(1);
            return null;
        }).when(tradeService).persistDepositSigningMarker(eq(trade), any());
    }

    private void stubDepositSigningAndPublishing() {
        when(blockingStub.signDepositTx(any(DepositTxSignatureRequest.class)))
                .thenReturn(bisq.trade.protobuf.DepositPsbt.newBuilder()
                        .setDepositPsbt(ByteString.copyFrom(MuSigTestPsbts.psbt()))
                        .build());
        when(blockingStub.publishDepositTx(any(PublishDepositTxRequest.class)))
                .thenReturn(List.of(TxConfirmationStatus.getDefaultInstance()).iterator());
    }

    // The payment steps need the peer's account data (deposit-confirmation.md rule 9)
    static MuSigTrade withPeersAccountData(MuSigTrade trade) {
        trade.getPeer().setAccountPayload(new NationalBankAccountPayload("peer-account", "DE", "EUR",
                Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty(), "DE902",
                Optional.empty(), Optional.empty()));
        return trade;
    }

    private static MuSigTrade createTakerTradeWaitingForMessageD() throws UnresolvableProtobufException {
        return createTakerTradeWaitingForMessageD(STALE_TAKE_OFFER_DATE);
    }

    private static MuSigTrade createTakerTradeWaitingForMessageD(long takeOfferDate)
            throws UnresolvableProtobufException {
        MuSigTrade trade = copyTradeWithState(createTrade(false, true, takeOfferDate),
                TAKER_CREATED_NONCE_SHARES_AND_PARTIAL_SIGNATURES);
        trade.getTaker().setAccountPayload(new NationalBankAccountPayload("taker-account", "DE", "EUR",
                Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty(), "DE901",
                Optional.empty(), Optional.empty()));
        return trade;
    }

    // The maker as buyer sends the seller (taker) its signatures with the Swap Tx signature redacted
    private static SetupTradeMessage_D createSetupTradeMessageD(MuSigTrade trade) throws UnresolvableProtobufException {
        return createSetupTradeMessageD(trade, "message-d");
    }

    private static SetupTradeMessage_D createSetupTradeMessageD(MuSigTrade trade, String messageId)
            throws UnresolvableProtobufException {
        ByteString scalar = ByteString.copyFrom(MuSigTestKeys.scalar(1));
        PartialSignatures partialSignatures = PartialSignatures.fromProto(bisq.trade.protobuf.PartialSignatures.newBuilder()
                .setPeersWarningTxBuyerInputPartialSignature(scalar)
                .setPeersWarningTxSellerInputPartialSignature(scalar)
                .setPeersRedirectTxInputPartialSignature(scalar)
                .setPeersClaimTxInputPartialSignature(scalar)
                .build());
        return new SetupTradeMessage_D(messageId,
                trade.getId(),
                MuSigProtocol.VERSION,
                trade.getPeer().getNetworkId(),
                trade.getMyself().getNetworkId(),
                partialSignatures,
                MuSigTestPsbts.psbt());
    }

    private static Stream<PeerErrorReportCase> peerErrorReportCases() {
        List<PeerErrorReportCase> cases = new ArrayList<>();
        for (MuSigTradeState state : MuSigTradeState.values()) {
            if (state.isFinalState() || state == MuSigTradeState.UNSPECIFIED) {
                continue;
            }
            cases.add(new PeerErrorReportCase("buyer as maker in " + state, true, false, state,
                    MuSigBuyerAsMakerProtocol::new));
            cases.add(new PeerErrorReportCase("buyer as taker in " + state, true, true, state,
                    MuSigBuyerAsTakerProtocol::new));
            cases.add(new PeerErrorReportCase("seller as maker in " + state, false, false, state,
                    MuSigSellerAsMakerProtocol::new));
            cases.add(new PeerErrorReportCase("seller as taker in " + state, false, true, state,
                    MuSigSellerAsTakerProtocol::new));
        }
        return cases.stream();
    }

    private static MuSigReportErrorMessage createReportErrorMessage(MuSigTrade trade, String id, String errorMessage) {
        return new MuSigReportErrorMessage(
                id,
                trade.getId(),
                MuSigProtocol.VERSION,
                trade.getPeer().getNetworkId(),
                trade.getMyself().getNetworkId(),
                errorMessage,
                "stack trace",
                TradeProtocolFailure.UNKNOWN);
    }

    private record PeerErrorReportCase(
            String description,
            boolean isBuyer,
            boolean isTaker,
            MuSigTradeState state,
            BiFunction<ServiceProvider, MuSigTrade, MuSigProtocol> protocolFactory) {
        @Override
        public String toString() {
            return description;
        }
    }

    @Test
    void customPayoutSignedIsNonFinalAndCustomPayoutClosedIsFinal() {
        assertThat(CUSTOM_PAYOUT_SIGNED.isFinalState()).isFalse();
        assertThat(CUSTOM_PAYOUT_CLOSED_TRADE.isFinalState()).isTrue();
    }

    private static Stream<CustomPayoutAcceptanceTransitionCase> customPayoutAcceptanceTransitionCases() {
        return Stream.of(
                new CustomPayoutAcceptanceTransitionCase(
                        "buyer as maker after deposit confirmation",
                        true,
                        false,
                        DEPOSIT_TX_CONFIRMED,
                        MuSigBuyerAsMakerProtocol::new),
                new CustomPayoutAcceptanceTransitionCase(
                        "buyer as maker after initiating payment",
                        true,
                        false,
                        BUYER_INITIATED_PAYMENT,
                        MuSigBuyerAsMakerProtocol::new),
                new CustomPayoutAcceptanceTransitionCase(
                        "buyer as taker after deposit confirmation",
                        true,
                        true,
                        DEPOSIT_TX_CONFIRMED,
                        MuSigBuyerAsTakerProtocol::new),
                new CustomPayoutAcceptanceTransitionCase(
                        "buyer as taker after initiating payment",
                        true,
                        true,
                        BUYER_INITIATED_PAYMENT,
                        MuSigBuyerAsTakerProtocol::new),
                new CustomPayoutAcceptanceTransitionCase(
                        "seller as maker after deposit confirmation",
                        false,
                        false,
                        DEPOSIT_TX_CONFIRMED,
                        MuSigSellerAsMakerProtocol::new),
                new CustomPayoutAcceptanceTransitionCase(
                        "seller as maker after receiving payment initiation",
                        false,
                        false,
                        SELLER_RECEIVED_INITIATED_PAYMENT_MESSAGE,
                        MuSigSellerAsMakerProtocol::new),
                new CustomPayoutAcceptanceTransitionCase(
                        "seller as taker after deposit confirmation",
                        false,
                        true,
                        DEPOSIT_TX_CONFIRMED,
                        MuSigSellerAsTakerProtocol::new),
                new CustomPayoutAcceptanceTransitionCase(
                        "seller as taker after receiving payment initiation",
                        false,
                        true,
                        SELLER_RECEIVED_INITIATED_PAYMENT_MESSAGE,
                        MuSigSellerAsTakerProtocol::new));
    }

    private static Stream<CustomPayoutAcceptanceTransitionCase> customPayoutReceiveTransitionCases() {
        return Stream.concat(
                customPayoutAcceptanceTransitionCases(),
                customPayoutSignedTransitionCases());
    }

    private static Stream<CustomPayoutAcceptanceTransitionCase> customPayoutPreConfirmationTransitionCases() {
        return Stream.of(
                new CustomPayoutAcceptanceTransitionCase(
                        "buyer as maker before deposit confirmation",
                        true,
                        false,
                        MAKER_RECEIVED_ACCOUNT_PAYLOAD_AND_DEPOSIT_TX,
                        MuSigBuyerAsMakerProtocol::new),
                new CustomPayoutAcceptanceTransitionCase(
                        "buyer as taker before deposit confirmation",
                        true,
                        true,
                        TAKER_RECEIVED_ACCOUNT_PAYLOAD,
                        MuSigBuyerAsTakerProtocol::new),
                new CustomPayoutAcceptanceTransitionCase(
                        "seller as maker before deposit confirmation",
                        false,
                        false,
                        MAKER_RECEIVED_ACCOUNT_PAYLOAD_AND_DEPOSIT_TX,
                        MuSigSellerAsMakerProtocol::new),
                new CustomPayoutAcceptanceTransitionCase(
                        "seller as taker before deposit confirmation",
                        false,
                        true,
                        TAKER_RECEIVED_ACCOUNT_PAYLOAD,
                        MuSigSellerAsTakerProtocol::new));
    }

    private static Stream<CustomPayoutAcceptanceTransitionCase> sellerPostFTransitionCases() {
        return Stream.of(
                new CustomPayoutAcceptanceTransitionCase(
                        "seller as maker after committing to normal closure",
                        false,
                        false,
                        SELLER_CONFIRMED_PAYMENT_RECEIPT,
                        MuSigSellerAsMakerProtocol::new),
                new CustomPayoutAcceptanceTransitionCase(
                        "seller as taker after committing to normal closure",
                        false,
                        true,
                        SELLER_CONFIRMED_PAYMENT_RECEIPT,
                        MuSigSellerAsTakerProtocol::new));
    }

    private static Stream<CustomPayoutAcceptanceTransitionCase> customPayoutSignedTransitionCases() {
        return Stream.of(
                new CustomPayoutAcceptanceTransitionCase(
                        "buyer as maker after signing custom payout",
                        true,
                        false,
                        CUSTOM_PAYOUT_SIGNED,
                        MuSigBuyerAsMakerProtocol::new),
                new CustomPayoutAcceptanceTransitionCase(
                        "buyer as taker after signing custom payout",
                        true,
                        true,
                        CUSTOM_PAYOUT_SIGNED,
                        MuSigBuyerAsTakerProtocol::new),
                new CustomPayoutAcceptanceTransitionCase(
                        "seller as maker after signing custom payout",
                        false,
                        false,
                        CUSTOM_PAYOUT_SIGNED,
                        MuSigSellerAsMakerProtocol::new),
                new CustomPayoutAcceptanceTransitionCase(
                        "seller as taker after signing custom payout",
                        false,
                        true,
                        CUSTOM_PAYOUT_SIGNED,
                        MuSigSellerAsTakerProtocol::new));
    }

    private static Stream<MediationRejectionTransitionCase> mediationRejectionBoundaryTransitionCases() {
        return Stream.of(
                new MediationRejectionTransitionCase(
                        "buyer as maker once the deposit transaction is known",
                        true,
                        false,
                        MAKER_RECEIVED_ACCOUNT_PAYLOAD_AND_DEPOSIT_TX,
                        MuSigBuyerAsMakerProtocol::new),
                new MediationRejectionTransitionCase(
                        "buyer as taker once the deposit transaction is published",
                        true,
                        true,
                        TAKER_SIGNED_AND_PUBLISHED_DEPOSIT_TX,
                        MuSigBuyerAsTakerProtocol::new),
                new MediationRejectionTransitionCase(
                        "seller as maker once the deposit transaction is known",
                        false,
                        false,
                        MAKER_RECEIVED_ACCOUNT_PAYLOAD_AND_DEPOSIT_TX,
                        MuSigSellerAsMakerProtocol::new),
                new MediationRejectionTransitionCase(
                        "seller as taker once the deposit transaction is published",
                        false,
                        true,
                        TAKER_SIGNED_AND_PUBLISHED_DEPOSIT_TX,
                        MuSigSellerAsTakerProtocol::new),
                new MediationRejectionTransitionCase(
                        "seller as maker after confirming payment receipt",
                        false,
                        false,
                        SELLER_CONFIRMED_PAYMENT_RECEIPT,
                        MuSigSellerAsMakerProtocol::new),
                new MediationRejectionTransitionCase(
                        "seller as taker after confirming payment receipt",
                        false,
                        true,
                        SELLER_CONFIRMED_PAYMENT_RECEIPT,
                        MuSigSellerAsTakerProtocol::new));
    }

    // close-timeouts.md rule 11: musigd sent the seller's Swap Tx itself when it was due and closed the trade Forced.
    // A late message G then gets ILLEGAL_STATE (musigd stores the share first, Forced and Cooperative do not follow
    // each other). The message is dropped without an alert or a report, and the trade service checks the status, which
    // moves the trade to the forced closure
    @Test
    void aLateMessageGAfterTheDaemonsForcedCloseIsDropped() throws UnresolvableProtobufException {
        MuSigTrade trade = copyTradeWithState(createTrade(false, false), SELLER_CONFIRMED_PAYMENT_RECEIPT);
        MuSigProtocol protocol = new MuSigSellerAsMakerProtocol(serviceProvider, trade);
        stubRefusedCloseTradeOfADaemonIn("TradeClosed:Forced");

        protocol.handle(createCooperativeClosureMessage(trade));

        assertThat(trade.getTradeState()).isEqualTo(SELLER_CONFIRMED_PAYMENT_RECEIPT);
        assertThat(trade.findDaemonProblem()).isEmpty();
        assertThat(trade.getEventQueue()).isEmpty();
        assertThat(trade.getMyself().getMyCloseTradeResponse()).isEmpty();
        verify(tradeService).requestTradeStatusCheck(trade);
        verify(networkService, never()).confidentialSend(any(), any(), any());
    }

    // ADR-0006 D5: the peer finalized the custom payout, and musigd closed the trade when it confirmed
    @ParameterizedTest(name = "{0}")
    @MethodSource("customPayoutSignedTransitionCases")
    void givenCustomPayoutSigned_whenMusigdClosedTheTradeCustom_thenTheTradeIsClosed(
            CustomPayoutAcceptanceTransitionCase testCase) throws UnresolvableProtobufException {
        MuSigTrade trade = copyTradeWithState(createTrade(testCase.isBuyer(), testCase.isTaker()),
                CUSTOM_PAYOUT_SIGNED);
        MuSigProtocol protocol = testCase.protocolFactory().apply(serviceProvider, trade);

        protocol.handle(MuSigDaemonClosure.findClosureEvent(CUSTOM_PAYOUT_SIGNED, testCase.isBuyer(),
                daemonStatus("TradeClosed:Custom")).orElseThrow());

        assertThat(trade.getTradeState()).isEqualTo(CUSTOM_PAYOUT_CLOSED_TRADE);
        verify(blockingStub, never()).customCloseTrade(any(CustomCloseTradeRequest.class));
        verify(tradeService).stopCloseTradeTimeout(trade);
    }

    // The stay loss of a mediation PSBT: the buyer signs the custom payout after message E, the seller confirms the
    // receipt instead. The buyer consumes message F, the seller drops the buyer's PSBT, and each waits for the other.
    // The seller's Swap Tx closes both daemons Forced, and both trades follow to a final state
    @Test
    void givenTheStayLossSequence_whenTheSellersSwapTxConfirms_thenBothTradesEnd() throws UnresolvableProtobufException {
        MuSigTrade buyerTrade = copyTradeWithState(createTrade(true, false), BUYER_INITIATED_PAYMENT);
        MuSigProtocol buyerProtocol = new MuSigBuyerAsMakerProtocol(serviceProvider, buyerTrade);
        stubCustomPayoutSigning(buyerTrade);
        buyerProtocol.handle(new MediationResultAcceptedEvent());
        assertThat(buyerTrade.getTradeState()).isEqualTo(CUSTOM_PAYOUT_SIGNED);
        buyerProtocol.handle(createPaymentReceivedMessage(buyerTrade));
        assertThat(buyerTrade.getTradeState()).isEqualTo(CUSTOM_PAYOUT_SIGNED);

        MuSigTrade sellerTrade = copyTradeWithState(createTrade(false, true), SELLER_CONFIRMED_PAYMENT_RECEIPT);
        MuSigProtocol sellerProtocol = new MuSigSellerAsTakerProtocol(serviceProvider, sellerTrade);
        setCustomPayoutMediationResult(sellerTrade);
        sellerProtocol.handle(createCustomPayoutPsbtMessage(sellerTrade));
        assertThat(sellerTrade.getTradeState()).isEqualTo(SELLER_CONFIRMED_PAYMENT_RECEIPT);
        stubRefusedCloseTradeOfADaemonIn("TradeClosed:Forced");

        MuSigDaemonTradeStatus forced = daemonStatus("TradeClosed:Forced");
        buyerProtocol.handle(MuSigDaemonClosure.findClosureEvent(buyerTrade.getTradeState(), true, forced)
                .orElseThrow());
        sellerProtocol.handle(MuSigDaemonClosure.findClosureEvent(sellerTrade.getTradeState(), false, forced)
                .orElseThrow());

        assertThat(buyerTrade.getTradeState()).isEqualTo(BUYER_FORCE_CLOSED_TRADE);
        assertThat(sellerTrade.getTradeState()).isEqualTo(SELLER_FORCE_CLOSED_TRADE);
        assertThat(buyerTrade.findDaemonProblem()).isEmpty();
        assertThat(sellerTrade.findDaemonProblem()).isEmpty();
    }

    private static MuSigDaemonTradeStatus daemonStatus(String state) {
        return new MuSigDaemonTradeStatus(MuSigDaemonTradeStatus.Status.LIVE, state, Optional.empty(), 1, 0,
                MuSigDaemonTradeStatus.DepositTimeout.NONE, 0);
    }

    // The seller's keyless CloseTrade after a late G takes the stored share and gets ILLEGAL_STATE too. The daemon
    // closed the trade Forced, so the forced closure is done; it stores no close response
    @Test
    void theSellersForcedCloseAfterTheDaemonsOwnIsDone() throws UnresolvableProtobufException {
        MuSigTrade trade = copyTradeWithState(createTrade(false, true), SELLER_CONFIRMED_PAYMENT_RECEIPT);
        MuSigProtocol protocol = new MuSigSellerAsTakerProtocol(serviceProvider, trade);
        stubRefusedCloseTradeOfADaemonIn("TradeClosed:Forced");

        protocol.handle(new SellersCloseTradeTimeoutEvent());

        assertThat(trade.getTradeState()).isEqualTo(SELLER_FORCE_CLOSED_TRADE);
        assertThat(trade.findDaemonProblem()).isEmpty();
        assertThat(trade.getMyself().getMyCloseTradeResponse()).isEmpty();
    }

    // ILLEGAL_STATE in any other daemon state is a refusal past the commit point, as before: the step is kept with the
    // alert. Only the daemon's own forced close makes it done
    @ParameterizedTest
    @ValueSource(strings = {"SellerReadyToRelease", "TradeClosed:SellersRedirect", "TradeClosed:Cooperative"})
    void anIllegalStateInAnotherDaemonStateStaysARefusal(String daemonState) throws UnresolvableProtobufException {
        MuSigTrade sellerTrade = copyTradeWithState(createTrade(false, false), SELLER_CONFIRMED_PAYMENT_RECEIPT);
        MuSigProtocol sellerProtocol = new MuSigSellerAsMakerProtocol(serviceProvider, sellerTrade);
        stubRefusedCloseTradeOfADaemonIn(daemonState);

        sellerProtocol.handle(createCooperativeClosureMessage(sellerTrade));

        assertThat(sellerTrade.getTradeState()).isEqualTo(SELLER_CONFIRMED_PAYMENT_RECEIPT);
        assertThat(sellerTrade.findDaemonProblem()).map(MuSigDaemonProblem::getDecision)
                .contains(MuSigStepDecision.ALERT);

        MuSigTrade timedOutTrade = copyTradeWithState(createTrade(false, false), SELLER_CONFIRMED_PAYMENT_RECEIPT);
        MuSigProtocol timedOutProtocol = new MuSigSellerAsMakerProtocol(serviceProvider, timedOutTrade);

        timedOutProtocol.handle(new SellersCloseTradeTimeoutEvent());

        assertThat(timedOutTrade.getTradeState()).isEqualTo(SELLER_CONFIRMED_PAYMENT_RECEIPT);
        assertThat(timedOutTrade.findDaemonProblem()).map(MuSigDaemonProblem::getDecision)
                .contains(MuSigStepDecision.ALERT);
        verify(tradeService, never()).requestTradeStatusCheck(any());
    }

    // A status call which fails must neither drop the message nor alert: the step runs again
    @Test
    void aFailedStatusCallAfterTheRefusalRetriesTheStep() throws UnresolvableProtobufException {
        MuSigTrade trade = copyTradeWithState(createTrade(false, false), SELLER_CONFIRMED_PAYMENT_RECEIPT);
        MuSigProtocol protocol = new MuSigSellerAsMakerProtocol(serviceProvider, trade);
        when(blockingStub.closeTrade(any(CloseTradeRequest.class))).thenThrow(MusigdTestFailures.failure(
                Status.Code.FAILED_PRECONDITION, Reason.REASON_ILLEGAL_STATE, Outcome.OUTCOME_NOT_APPLIED_PERMANENT));
        when(blockingStub.getTradeStatus(any(GetTradeStatusRequest.class)))
                .thenThrow(Status.UNAVAILABLE.asRuntimeException());

        protocol.handle(createCooperativeClosureMessage(trade));

        assertThat(trade.getTradeState()).isEqualTo(SELLER_CONFIRMED_PAYMENT_RECEIPT);
        assertThat(trade.findDaemonProblem()).map(MuSigDaemonProblem::getDecision)
                .contains(MuSigStepDecision.RETRY);
        assertThat(trade.getEventQueue()).hasSize(1);
    }

    // warning-path.md: every open state past the commit point follows the daemon to every higher state of the Warning
    // path, in all four protocols, and the handler calls no daemon (no call under the monitor of the trade)
    @ParameterizedTest
    @CsvSource({"true,true", "true,false", "false,true", "false,false"})
    void everyOpenStatePastTheCommitPointFollowsTheWarningPathWithoutADaemonCall(boolean isBuyer, boolean isTaker)
            throws UnresolvableProtobufException {
        MuSigTrade template = createTrade(isBuyer, isTaker);
        List<MuSigWarningPathEvent> events = List.of(new OwnWarningTxPostedEvent(), new PeersWarningTxSeenEvent(),
                new OwnRedirectClosedEvent(), new PeersRedirectClosedEvent(), new OwnClaimClosedEvent(),
                new PeersClaimClosedEvent(), new PenaltyClosedEvent());
        int edges = 0;
        List<String> stays = new ArrayList<>();
        for (MuSigTradeState source : MuSigTradeState.nonFinalStates(true)) {
            for (MuSigWarningPathEvent event : events) {
                MuSigTrade trade = copyTradeWithState(template, source);
                MuSigProtocol protocol = createProtocol(trade, isBuyer, isTaker);

                protocol.handle(event);

                MuSigTradeState expected = event.getTargetState().getOrdinal() > source.getOrdinal()
                        ? event.getTargetState()
                        : source;
                assertThat(trade.getTradeState()).as("%s on %s", source, event).isEqualTo(expected);
                if (expected != source) {
                    edges++;
                } else {
                    stays.add(source.name() + " on " + event.getTargetState().name());
                }
            }
        }
        // 12 open states past the commit point and 7 targets, less the own Warning state to itself and the peer's
        // Warning state to itself and to the own one. Written out, so that the expectation does not only repeat the
        // ordinal rule of the wiring
        assertThat(edges).isEqualTo(12 * 7 - 3);
        assertThat(stays).containsExactlyInAnyOrder(
                "OWN_WARNING_TX_POSTED on OWN_WARNING_TX_POSTED",
                "PEERS_WARNING_TX_SEEN on OWN_WARNING_TX_POSTED",
                "PEERS_WARNING_TX_SEEN on PEERS_WARNING_TX_SEEN");
        verifyNoInteractions(blockingStub);
        verify(networkService, never()).confidentialSend(any(), any(), any());
    }

    // warning-path.md rule 4: only a trade past the commit point follows the Warning path. A state before it has no
    // DepositTx which the trade signed, and a final state takes no event, so neither moves and no daemon is called
    @ParameterizedTest
    @CsvSource({"true,true", "true,false", "false,true", "false,false"})
    void theWarningPathMovesNoStateBeforeTheCommitPointAndNoFinalState(boolean isBuyer, boolean isTaker)
            throws UnresolvableProtobufException {
        MuSigTrade template = createTrade(isBuyer, isTaker);
        List<MuSigWarningPathEvent> events = List.of(new OwnWarningTxPostedEvent(), new PeersWarningTxSeenEvent(),
                new OwnRedirectClosedEvent(), new PeersRedirectClosedEvent(), new OwnClaimClosedEvent(),
                new PeersClaimClosedEvent(), new PenaltyClosedEvent());
        List<MuSigTradeState> sources = new ArrayList<>(List.of(MuSigTradeState.nonFinalStates(false)));
        Stream.of(MuSigTradeState.values()).filter(MuSigTradeState::isFinalState).forEach(sources::add);
        assertThat(sources).contains(MuSigTradeState.INIT, MuSigTradeState.TAKER_INITIALIZED_TRADE,
                MuSigTradeState.MAKER_INITIALIZED_TRADE_AND_CREATED_NONCE_SHARES, BUYER_CLOSED_TRADE,
                CUSTOM_PAYOUT_CLOSED_TRADE, MuSigTradeState.OWN_REDIRECT_CLOSED_TRADE,
                MuSigTradeState.PENALTY_CLOSED_TRADE, FAILED, FAILED_AT_PEER);
        for (MuSigTradeState source : sources) {
            for (MuSigWarningPathEvent event : events) {
                MuSigTrade trade = copyTradeWithState(template, source);
                MuSigProtocol protocol = createProtocol(trade, isBuyer, isTaker);

                protocol.handle(event);

                assertThat(trade.getTradeState()).as("%s on %s", source, event).isEqualTo(source);
            }
        }
        verifyNoInteractions(blockingStub);
        verify(networkService, never()).confidentialSend(any(), any(), any());
    }

    // ConflictingCustomPayout (ADR-0004 D6): the signed custom payout confirmed instead of the own Warning Tx
    @ParameterizedTest
    @CsvSource({"true,true", "true,false", "false,true", "false,false"})
    void theOwnWarningStateFollowsTheConfirmedCustomPayout(boolean isBuyer, boolean isTaker)
            throws UnresolvableProtobufException {
        MuSigTrade trade = copyTradeWithState(createTrade(isBuyer, isTaker), OWN_WARNING_TX_POSTED);
        MuSigProtocol protocol = createProtocol(trade, isBuyer, isTaker);

        protocol.handle(new CustomPayoutClosedEvent());

        assertThat(trade.getTradeState()).isEqualTo(CUSTOM_PAYOUT_CLOSED_TRADE);
        verifyNoInteractions(blockingStub);
    }

    // The Warning path ends the close timeout and its delay notice, and a kept step which cannot complete on it
    @Test
    void theWarningPathEndsTheCloseTimeoutTheDelayNoticeAndAnObsoleteKeptStep()
            throws UnresolvableProtobufException {
        MuSigTrade trade = copyTradeWithState(createTrade(false, false), SELLER_RECEIVED_INITIATED_PAYMENT_MESSAGE);
        trade.setCloseTradeDelayed(true);
        trade.setDaemonProblem(new MuSigDaemonProblem("PaymentReceiptConfirmedEvent", MusigdReason.STORE_LOCKED,
                MusigdOutcome.NOT_APPLIED_RETRYABLE, MuSigStepDecision.RETRY, 1, System.currentTimeMillis(),
                System.currentTimeMillis(), Optional.empty()));
        MuSigProtocol protocol = new MuSigSellerAsMakerProtocol(serviceProvider, trade);

        protocol.handle(new PeersWarningTxSeenEvent());

        assertThat(trade.getTradeState()).isEqualTo(PEERS_WARNING_TX_SEEN);
        assertThat(trade.closeTradeDelayedObservable().get()).isFalse();
        verify(tradeService).stopCloseTradeTimeout(trade);
        verify(tradeService).cancelKeptStep(trade);
    }

    // A kept closing message stays, as the Warning state hands its key share to musigd when it runs again
    @Test
    void theWarningPathKeepsAKeptClosingMessage() throws UnresolvableProtobufException {
        MuSigTrade trade = copyTradeWithState(createTrade(true, false), BUYER_INITIATED_PAYMENT);
        trade.setDaemonProblem(new MuSigDaemonProblem("PaymentReceivedMessage_F", MusigdReason.STORE_LOCKED,
                MusigdOutcome.NOT_APPLIED_RETRYABLE, MuSigStepDecision.RETRY, 1, System.currentTimeMillis(),
                System.currentTimeMillis(), Optional.empty()));
        MuSigProtocol protocol = new MuSigBuyerAsMakerProtocol(serviceProvider, trade);

        protocol.handle(new PeersWarningTxSeenEvent());

        assertThat(trade.getTradeState()).isEqualTo(PEERS_WARNING_TX_SEEN);
        verify(tradeService, never()).cancelKeptStep(trade);
    }

    // A late message F in a Warning state: musigd stores the seller's key share before it refuses the cooperative close
    // (ILLEGAL_STATE), so it can answer a Warning Tx of the seller with the Penalty Tx. The buyer stays in its state and
    // does not send its own key share (message G)
    @ParameterizedTest
    @CsvSource({"OWN_WARNING_TX_POSTED,BuyersWarning", "PEERS_WARNING_TX_SEEN,SellersWarning"})
    void aLateMessageFInAWarningStateHandsTheKeyShareToMusigd(MuSigTradeState state, String daemonState)
            throws UnresolvableProtobufException {
        MuSigTrade trade = copyTradeWithState(createTrade(true, false), state);
        MuSigProtocol protocol = new MuSigBuyerAsMakerProtocol(serviceProvider, trade);
        PaymentReceivedMessage_F message = createPaymentReceivedMessage(trade);
        stubRefusedCloseTradeOfADaemonIn(daemonState);

        protocol.handle(message);

        ArgumentCaptor<CloseTradeRequest> request = ArgumentCaptor.forClass(CloseTradeRequest.class);
        verify(blockingStub).closeTrade(request.capture());
        assertThat(request.getValue().getMyOutputPeersPrvKeyShare().toByteArray())
                .isEqualTo(message.getSwapTxSignature().getPeerOutputPrvKeyShare());
        assertThat(trade.getTradeState()).isEqualTo(state);
        assertThat(trade.findDaemonProblem()).isEmpty();
        assertThat(trade.getEventQueue()).isEmpty();
        verify(networkService, never()).confidentialSend(any(), any(), any());
    }

    @ParameterizedTest
    @CsvSource({"OWN_WARNING_TX_POSTED,SellersWarning", "PEERS_WARNING_TX_SEEN,BuyersWarning"})
    void aLateMessageGInAWarningStateHandsTheKeyShareToMusigd(MuSigTradeState state, String daemonState) {
        MuSigTrade trade;
        try {
            trade = copyTradeWithState(createTrade(false, false), state);
        } catch (UnresolvableProtobufException e) {
            throw new IllegalStateException(e);
        }
        MuSigProtocol protocol = new MuSigSellerAsMakerProtocol(serviceProvider, trade);
        CooperativeClosureMessage_G message = createCooperativeClosureMessage(trade);
        stubRefusedCloseTradeOfADaemonIn(daemonState);

        protocol.handle(message);

        ArgumentCaptor<CloseTradeRequest> request = ArgumentCaptor.forClass(CloseTradeRequest.class);
        verify(blockingStub).closeTrade(request.capture());
        assertThat(request.getValue().getMyOutputPeersPrvKeyShare().toByteArray())
                .isEqualTo(message.getPeerOutputPrvKeyShare().getBytes());
        assertThat(trade.getTradeState()).isEqualTo(state);
        assertThat(trade.findDaemonProblem()).isEmpty();
        assertThat(trade.getEventQueue()).isEmpty();
    }

    // ILLEGAL_STATE of a daemon which is not on the Warning path is a refusal past the commit point, as for message G
    // in the payment wait: the step is kept with the alert
    @Test
    void aRefusedLateKeyShareOffTheWarningPathIsKeptWithTheAlert() throws UnresolvableProtobufException {
        MuSigTrade trade = copyTradeWithState(createTrade(true, false), PEERS_WARNING_TX_SEEN);
        MuSigProtocol protocol = new MuSigBuyerAsMakerProtocol(serviceProvider, trade);
        stubRefusedCloseTradeOfADaemonIn("BuyerReadyToRelease");

        protocol.handle(createPaymentReceivedMessage(trade));

        assertThat(trade.getTradeState()).isEqualTo(PEERS_WARNING_TX_SEEN);
        assertThat(trade.findDaemonProblem()).map(MuSigDaemonProblem::getDecision).contains(MuSigStepDecision.ALERT);
    }

    // A late key share in a Warning state whose CloseTrade musigd did not apply and may take later (UNAVAILABLE with
    // the store locked) is kept for a retry: the share is not stored yet, and the trade keeps its state. An UNAVAILABLE
    // without the daemon's detail may have been applied, so it is reconciled instead (step-failures.md)
    @Test
    void anUnavailableDaemonAtALateKeyShareInAWarningStateRetriesTheStep() throws UnresolvableProtobufException {
        MuSigTrade trade = copyTradeWithState(createTrade(true, false), PEERS_WARNING_TX_SEEN);
        MuSigProtocol protocol = new MuSigBuyerAsMakerProtocol(serviceProvider, trade);
        when(blockingStub.closeTrade(any(CloseTradeRequest.class))).thenThrow(MusigdTestFailures.failure(
                Status.Code.UNAVAILABLE, Reason.REASON_STORE_LOCKED, Outcome.OUTCOME_NOT_APPLIED_RETRYABLE));

        protocol.handle(createPaymentReceivedMessage(trade));

        assertThat(trade.getTradeState()).isEqualTo(PEERS_WARNING_TX_SEEN);
        assertThat(trade.findDaemonProblem()).map(MuSigDaemonProblem::getDecision).contains(MuSigStepDecision.RETRY);
        assertThat(trade.getEventQueue()).hasSize(1);
    }

    // The status read which tells the refusal on the Warning path from another ILLEGAL_STATE fails: the step runs again
    @Test
    void aFailedStatusReadAfterARefusedLateKeyShareInAWarningStateRetriesTheStep()
            throws UnresolvableProtobufException {
        MuSigTrade trade = copyTradeWithState(createTrade(true, false), PEERS_WARNING_TX_SEEN);
        MuSigProtocol protocol = new MuSigBuyerAsMakerProtocol(serviceProvider, trade);
        when(blockingStub.closeTrade(any(CloseTradeRequest.class))).thenThrow(MusigdTestFailures.failure(
                Status.Code.FAILED_PRECONDITION, Reason.REASON_ILLEGAL_STATE, Outcome.OUTCOME_NOT_APPLIED_PERMANENT));
        when(blockingStub.getTradeStatus(any(GetTradeStatusRequest.class)))
                .thenThrow(Status.UNAVAILABLE.asRuntimeException());

        protocol.handle(createPaymentReceivedMessage(trade));

        assertThat(trade.getTradeState()).isEqualTo(PEERS_WARNING_TX_SEEN);
        assertThat(trade.findDaemonProblem()).map(MuSigDaemonProblem::getDecision).contains(MuSigStepDecision.RETRY);
        assertThat(trade.getEventQueue()).hasSize(1);
    }

    // musigd accepted the CloseTrade with the share, against its Warning state: the trade keeps its state and does not
    // send its own key share (message G), as no cooperative close follows a Warning Tx
    @Test
    void anAcceptedLateKeyShareInAWarningStateKeepsTheStateAndSendsNoOwnKeyShare()
            throws UnresolvableProtobufException {
        MuSigTrade trade = copyTradeWithState(createTrade(true, false), PEERS_WARNING_TX_SEEN);
        MuSigProtocol protocol = new MuSigBuyerAsMakerProtocol(serviceProvider, trade);
        stubNormalTradeClosure();

        protocol.handle(createPaymentReceivedMessage(trade));

        assertThat(trade.getTradeState()).isEqualTo(PEERS_WARNING_TX_SEEN);
        assertThat(trade.findDaemonProblem()).isEmpty();
        verify(networkService, never()).confidentialSend(any(), any(), any());
    }

    private MuSigProtocol createProtocol(MuSigTrade trade, boolean isBuyer, boolean isTaker) {
        if (isBuyer) {
            return isTaker ? new MuSigBuyerAsTakerProtocol(serviceProvider, trade)
                    : new MuSigBuyerAsMakerProtocol(serviceProvider, trade);
        }
        return isTaker ? new MuSigSellerAsTakerProtocol(serviceProvider, trade)
                : new MuSigSellerAsMakerProtocol(serviceProvider, trade);
    }

    private void stubRefusedCloseTradeOfADaemonIn(String daemonState) {
        when(blockingStub.closeTrade(any(CloseTradeRequest.class))).thenThrow(MusigdTestFailures.failure(
                Status.Code.FAILED_PRECONDITION, Reason.REASON_ILLEGAL_STATE, Outcome.OUTCOME_NOT_APPLIED_PERMANENT));
        when(blockingStub.getTradeStatus(any(GetTradeStatusRequest.class)))
                .thenReturn(TradeStatus.newBuilder().setStatus("live").setState(daemonState).build());
    }

    private static CooperativeClosureMessage_G createCooperativeClosureMessage(MuSigTrade trade) {
        return new CooperativeClosureMessage_G(StringUtils.createUid(),
                trade.getId(),
                trade.getProtocolVersion(),
                trade.getPeer().getNetworkId(),
                trade.getMyself().getNetworkId(),
                new ByteArray(MuSigTestKeys.scalar(5)));
    }

    private CloseTradeResponse stubNormalTradeClosure() {
        CloseTradeResponse response = new CloseTradeResponse(Optional.of(MuSigTestKeys.scalar(9)), Optional.empty(),
                Optional.empty());
        when(blockingStub.closeTrade(any(CloseTradeRequest.class)))
                .thenReturn(response.toProto(false));
        return response;
    }

    private CustomPayoutPsbt stubCustomPayoutSigning(MuSigTrade trade) {
        setCustomPayoutMediationResult(trade);
        CustomPayoutPsbt customPayoutPsbt = new CustomPayoutPsbt(
                MuSigTestPsbts.psbt(),
                MuSigTestPsbts.TX_ID,
                119_900,
                79_900);
        when(blockingStub.signCustomPayoutTx(any(CustomPayoutPsbtRequest.class)))
                .thenReturn(customPayoutPsbt.toProto(false));
        // ADR-0006 A1: the daemon previews the same tx before it signs
        when(blockingStub.previewCustomPayoutTx(any(CustomPayoutPsbtRequest.class)))
                .thenReturn(CustomPayoutPreview.newBuilder()
                        .setTxId(customPayoutPsbt.getTxId())
                        .setBuyersPayoutAmountIncludingFee(customPayoutPsbt.getBuyersPayoutAmountIncludingFee())
                        .setSellersPayoutAmountIncludingFee(customPayoutPsbt.getSellersPayoutAmountIncludingFee())
                        .setFee(200_000 - customPayoutPsbt.getBuyersPayoutAmountIncludingFee()
                                - customPayoutPsbt.getSellersPayoutAmountIncludingFee())
                        .build());
        return customPayoutPsbt;
    }

    // A result which the trade may sign: bound to the contract and signed by its mediator
    static MuSigMediationResult setCustomPayoutMediationResult(MuSigTrade trade) {
        MuSigMediationResult mediationResult = new MuSigMediationResult(
                ContractService.getContractHash(trade.getContract()),
                MediationResultReason.OTHER,
                MediationPayoutDistributionType.CUSTOM_PAYOUT,
                Optional.of(120_000L),
                Optional.of(80_000L),
                Optional.empty(),
                Optional.empty());
        trade.getTradeDispute().setDisputeState(MuSigDisputeState.MEDIATION_CLOSED);
        trade.getTradeDispute().setMuSigMediationResult(mediationResult);
        try {
            trade.getTradeDispute().setMediationResultSignature(
                    MuSigMediationResultService.signMediationResult(mediationResult, MEDIATOR_KEY_PAIR));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
        return mediationResult;
    }

    private static UserProfile createMediator() {
        NetworkId networkId = createNetworkId(MEDIATOR_KEY_PAIR, 9996, "mediator-key");
        ProofOfWork proofOfWork = new ProofOfWork(networkId.getPubKey().getHash(), 0, null, 1.0, new byte[72], 0);
        return new UserProfile(1, "mediator", proofOfWork, 0, networkId, "", "", "1.0.0");
    }

    // The trade stores the types of the events which changed its state, so that the protocol does not queue a copy of a
    // processed message after a restart (docs/specifications/trade/queued-trade-messages.md).
    @Test
    void processedEventTypesAreRestoredWithTheTrade() throws UnresolvableProtobufException {
        String processedType = PaymentReceivedMessage_F.class.getName();
        bisq.trade.protobuf.Trade proto = createTrade().toProto(false).toBuilder()
                .addProcessedEventTypes(processedType)
                .build();

        MuSigTrade restored = MuSigTrade.fromProto(proto);

        assertThat(restored.getProcessedEventTypes()).containsExactly(processedType);
    }

    // Older than SETUP_TTL, so a setup of these trades has expired unless a test gives a date of its own
    private static final long STALE_TAKE_OFFER_DATE = 1_700_000_000_000L;
    private static final KeyPair MEDIATOR_KEY_PAIR = KeyGeneration.generateDefaultEcKeyPair();

    private static MuSigTrade createTrade() {
        return createTrade(true, false);
    }

    static MuSigTrade createTrade(boolean isBuyer, boolean isTaker) {
        return createTrade(isBuyer, isTaker, STALE_TAKE_OFFER_DATE);
    }

    private static MuSigTrade createTrade(boolean isBuyer, boolean isTaker, long takeOfferDate) {
        KeyPair makerKeyPair = KeyGeneration.generateDefaultEcKeyPair();
        NetworkId makerNetworkId = createNetworkId(makerKeyPair, 9997, "maker-key");
        KeyPair takerKeyPair = KeyGeneration.generateDefaultEcKeyPair();
        NetworkId takerNetworkId = createNetworkId(takerKeyPair, 9998, "taker-key");
        PaymentMethod<?> paymentMethod = FiatPaymentMethod.fromPaymentRail(FiatPaymentRail.NATIONAL_BANK);
        Market market = new Market("BTC", "EUR", "Bitcoin", "Euro");
        MarketPriceSpec priceSpec = new MarketPriceSpec();
        boolean makerIsBuyer = isBuyer != isTaker;
        MuSigOffer offer = new MuSigOffer(
                "protocol-test-offer",
                makerNetworkId,
                makerIsBuyer ? Direction.BUY : Direction.SELL,
                market,
                new BaseSideFixedAmountSpec(100_000),
                priceSpec,
                List.of(paymentMethod),
                List.of(new CollateralOption(0.25, 0.25)),
                MuSigProtocol.VERSION);
        PaymentMethodSpec<?> paymentMethodSpec =
                PaymentMethodSpecUtil.createPaymentMethodSpec(paymentMethod, market.getQuoteCurrencyCode());
        MuSigContract contract = new MuSigContract(
                takeOfferDate,
                offer,
                takerNetworkId,
                100_000,
                3_500_000,
                paymentMethodSpec,
                new byte[20],
                Optional.of(createMediator()),
                Optional.empty(),
                priceSpec,
                0,
                1,
                new byte[32]);
        NetworkId myNetworkId = isTaker ? takerNetworkId : makerNetworkId;
        KeyPair myKeyPair = isTaker ? takerKeyPair : makerKeyPair;
        Identity myIdentity = new Identity(
                isTaker ? "taker-identity" : "maker-identity",
                myNetworkId,
                new KeyBundle(
                        isTaker ? "taker-key-bundle" : "maker-key-bundle",
                        myKeyPair,
                        TorKeyGeneration.generateKeyPair(),
                        I2PKeyGeneration.generateKeyPair()));
        return new MuSigTrade(
                contract,
                isBuyer,
                isTaker,
                myIdentity,
                offer,
                takerNetworkId,
                makerNetworkId);
    }

    static MuSigTrade copyTradeWithState(MuSigTrade trade, MuSigTradeState state)
            throws UnresolvableProtobufException {
        MuSigTrade copy = MuSigTrade.fromProto(trade.toProto(false).toBuilder()
                .setState(state.name())
                .build());
        copy.setProtocolVersion(MuSigProtocol.VERSION);
        return copy;
    }

    private static PaymentReceivedMessage_F createPaymentReceivedMessage(MuSigTrade trade)
            throws UnresolvableProtobufException {
        return createPaymentReceivedMessage(
                trade,
                "message-f",
                trade.getPeer().getNetworkId(),
                trade.getMyself().getNetworkId(),
                MuSigProtocol.VERSION);
    }

    private static MuSigCustomPayoutPsbtMessage createCustomPayoutPsbtMessage(MuSigTrade trade) {
        MuSigMediationResult mediationResult = trade.getTradeDispute()
                .getMuSigMediationResult()
                .orElseThrow();
        return new MuSigCustomPayoutPsbtMessage(
                "custom-payout-message",
                trade.getId(),
                MuSigProtocol.VERSION,
                trade.getPeer().getNetworkId(),
                trade.getMyself().getNetworkId(),
                MuSigMediationResultService.getMediationResultHash(mediationResult),
                MuSigTestPsbts.TX_ID,
                MuSigTestPsbts.psbt());
    }

    private static MuSigMediationResultRejectionMessage createRejectionMessage(MuSigTrade trade) {
        MuSigMediationResult mediationResult = trade.getTradeDispute()
                .getMuSigMediationResult()
                .orElseThrow();
        return new MuSigMediationResultRejectionMessage(
                "rejection-message",
                trade.getId(),
                trade.getProtocolVersion(),
                trade.getPeer().getNetworkId(),
                trade.getMyself().getNetworkId(),
                MuSigMediationResultService.getMediationResultHash(mediationResult));
    }

    private static PaymentReceivedMessage_F createPaymentReceivedMessage(MuSigTrade trade,
                                                                          String messageId,
                                                                          NetworkId sender,
                                                                          NetworkId receiver,
                                                                          String protocolVersion)
            throws UnresolvableProtobufException {
        SwapTxSignature swapTxSignature = SwapTxSignature.fromProto(
                bisq.trade.protobuf.SwapTxSignature.newBuilder()
                        .setPeerOutputPrvKeyShare(ByteString.copyFrom(MuSigTestKeys.scalar(4)))
                        .build());
        return new PaymentReceivedMessage_F(
                messageId,
                trade.getId(),
                protocolVersion,
                sender,
                receiver,
                swapTxSignature);
    }

    private static NetworkId createNetworkId(KeyPair keyPair, int port, String keyId) {
        AddressByTransportTypeMap addresses = new AddressByTransportTypeMap(Map.of(
                TransportType.CLEAR, new ClearnetAddress("127.0.0.1", port)));
        return new NetworkId(addresses, new PubKey(keyPair.getPublic(), keyId));
    }

    private record CustomPayoutAcceptanceTransitionCase(
            String description,
            boolean isBuyer,
            boolean isTaker,
            MuSigTradeState sourceState,
            BiFunction<ServiceProvider, MuSigTrade, MuSigProtocol> protocolFactory) {
        @Override
        public String toString() {
            return description;
        }
    }

    private record MediationRejectionTransitionCase(
            String description,
            boolean isBuyer,
            boolean isTaker,
            MuSigTradeState sourceState,
            BiFunction<ServiceProvider, MuSigTrade, MuSigProtocol> protocolFactory) {
        @Override
        public String toString() {
            return description;
        }
    }
}

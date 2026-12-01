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

package bisq.trade.mu_sig.events.mediation;

import bisq.account.payment_method.PaymentMethod;
import bisq.account.payment_method.PaymentMethodSpec;
import bisq.account.payment_method.PaymentMethodSpecUtil;
import bisq.account.payment_method.fiat.FiatPaymentMethod;
import bisq.account.payment_method.fiat.FiatPaymentRail;
import bisq.common.market.Market;
import bisq.common.mu_sig.MusigdException;
import bisq.common.network.AddressByTransportTypeMap;
import bisq.common.network.ClearnetAddress;
import bisq.common.network.TransportType;
import bisq.common.proto.UnresolvableProtobufException;
import bisq.contract.ContractService;
import bisq.contract.mu_sig.MuSigContract;
import bisq.identity.Identity;
import bisq.musigd.protobuf.Outcome;
import bisq.musigd.protobuf.Reason;
import bisq.network.NetworkService;
import bisq.network.identity.NetworkId;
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
import bisq.trade.mu_sig.MuSigCommitPosition;
import bisq.trade.mu_sig.MuSigCustomPayoutPartyData;
import bisq.trade.mu_sig.MuSigDaemonTradeStatus;
import bisq.trade.mu_sig.MuSigFeeRateNegotiation;
import bisq.trade.mu_sig.MuSigFeeRateProvider;
import bisq.trade.mu_sig.MuSigStepDecision;
import bisq.trade.mu_sig.MuSigTestPsbts;
import bisq.trade.mu_sig.MuSigTrade;
import bisq.trade.mu_sig.MuSigTradeService;
import bisq.trade.mu_sig.MusigdTestFailures;
import bisq.trade.mu_sig.PeerCustomPayoutPsbt;
import bisq.trade.mu_sig.handler.MuSigStepRefusedException;
import bisq.trade.mu_sig.messages.grpc.CustomPayoutPsbt;
import bisq.trade.mu_sig.messages.grpc.CustomPayoutPsbtRequest;
import bisq.trade.mu_sig.messages.network.MuSigCustomPayoutPsbtMessage;
import bisq.trade.mu_sig.protocol.MuSigProtocol;
import bisq.trade.mu_sig.protocol.MuSigStepFailurePolicy;
import bisq.trade.mu_sig.protocol.MuSigTradeState;
import bisq.trade.protobuf.CustomPayoutPreview;
import bisq.trade.protobuf.MusigGrpc;
import bisq.user.UserService;
import bisq.user.banned.BannedUserService;
import bisq.user.profile.UserProfile;
import io.grpc.Status;
import io.grpc.StatusRuntimeException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.security.GeneralSecurityException;
import java.security.KeyPair;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class MediationResultAcceptedEventHandlerTest {
    private static final String TX_ID = MuSigTestPsbts.TX_ID;
    private static final long BUYER_GROSS_PAYOUT = 120_000;
    private static final long SELLER_GROSS_PAYOUT = 80_000;
    private static final KeyPair MEDIATOR_KEY_PAIR = KeyGeneration.generateDefaultEcKeyPair();

    private ServiceProvider serviceProvider;
    private MusigGrpc.MusigBlockingStub blockingStub;
    private MuSigTrade trade;
    private MediationResultAcceptedEventHandler handler;

    @BeforeEach
    void setUp() {
        serviceProvider = mock(ServiceProvider.class);
        MuSigTradeService tradeService = mock(MuSigTradeService.class);
        blockingStub = mock(MusigGrpc.MusigBlockingStub.class);
        when(serviceProvider.getMuSigTradeService()).thenReturn(tradeService);
        when(tradeService.getMusigBlockingStub()).thenReturn(blockingStub);

        handler = createHandler(customPayout(BUYER_GROSS_PAYOUT));
    }

    // A trade which may sign (MuSigCustomPayoutEligibility.canSign): a signing state, a closed mediation and the
    // result signed by the mediator of the contract
    private MediationResultAcceptedEventHandler createHandler(MuSigMediationResult unboundResult) {
        trade = createTrade();
        MuSigMediationResult mediationResult = new MuSigMediationResult(
                ContractService.getContractHash(trade.getContract()),
                unboundResult.getMediationResultReason(),
                unboundResult.getMediationPayoutDistributionType(),
                unboundResult.getProposedBuyerPayoutAmount(),
                unboundResult.getProposedSellerPayoutAmount(),
                unboundResult.getPayoutAdjustmentPercentage(),
                Optional.empty());
        trade.getTradeDispute().setMuSigMediationResult(mediationResult);
        trade.getTradeDispute().setDisputeState(MuSigDisputeState.MEDIATION_CLOSED);
        try {
            trade.getTradeDispute().setMediationResultSignature(
                    MuSigMediationResultService.signMediationResult(mediationResult, MEDIATOR_KEY_PAIR));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
        return new MediationResultAcceptedEventHandler(serviceProvider, trade);
    }

    private static MuSigMediationResult customPayout(long buyerPayout) {
        return new MuSigMediationResult(
                new byte[20],
                MediationResultReason.OTHER,
                MediationPayoutDistributionType.CUSTOM_PAYOUT,
                Optional.of(buyerPayout),
                Optional.of(SELLER_GROSS_PAYOUT),
                Optional.empty(),
                Optional.empty());
    }

    // The step as the protocol runs it: the checks under the monitor, then the daemon calls
    private void prepareAndCallDaemon() {
        handler.verifyIntegrity(new MediationResultAcceptedEvent());
        handler.process(new MediationResultAcceptedEvent());
    }

    @Test
    void givenValidSigningResponse_whenProcessingAcceptance_thenBuildsRequestAndCommitsResponse()
            throws UnresolvableProtobufException {
        CustomPayoutPsbt response = new CustomPayoutPsbt(
                MuSigTestPsbts.psbt(),
                TX_ID,
                119_900,
                79_900);
        stubSigningResponse(response);

        prepareAndCallDaemon();

        assertThat(trade.getMyself().getCustomPayoutData()).isEmpty();
        ArgumentCaptor<bisq.trade.protobuf.CustomPayoutPsbtRequest> requestCaptor =
                ArgumentCaptor.forClass(bisq.trade.protobuf.CustomPayoutPsbtRequest.class);
        verify(blockingStub).signCustomPayoutTx(requestCaptor.capture());
        assertThat(CustomPayoutPsbtRequest.fromProto(requestCaptor.getValue()))
                .isEqualTo(new CustomPayoutPsbtRequest(
                        trade.getId(),
                        SELLER_GROSS_PAYOUT,
                        MuSigFeeRateProvider.getPreparedTxFeeRate()));

        handler.commit();

        assertThat(trade.getMyself().getCustomPayoutData())
                .flatMap(MuSigCustomPayoutPartyData::getMyCustomPayoutPsbt)
                .contains(response);
    }

    // fee-rate-agreement.md rule 6: the CustomPayoutTx uses the prepared tx rate agreed at the setup, not the constant
    @Test
    void givenAgreedFeeRates_whenProcessingAcceptance_thenTheRequestCarriesTheAgreedPreparedRate()
            throws UnresolvableProtobufException {
        trade.setAgreedFeeRates(new MuSigFeeRateNegotiation.Rates(1_200, 1_000));
        stubSigningResponse(new CustomPayoutPsbt(MuSigTestPsbts.psbt(), TX_ID, 119_900, 79_900));

        prepareAndCallDaemon();

        ArgumentCaptor<bisq.trade.protobuf.CustomPayoutPsbtRequest> requestCaptor =
                ArgumentCaptor.forClass(bisq.trade.protobuf.CustomPayoutPsbtRequest.class);
        verify(blockingStub).signCustomPayoutTx(requestCaptor.capture());
        assertThat(requestCaptor.getValue().getFeeRate()).isEqualTo(1_000);
    }

    @Test
    void givenOversizedPsbt_whenProcessingAcceptance_thenRejectsResponseWithoutSideEffects() {
        assertInvalidSigningResponse(new CustomPayoutPsbt(
                new byte[4_097],
                TX_ID,
                119_900,
                79_900));
    }

    @Test
    void givenBuyerPayoutAboveGrossAllocation_whenProcessingAcceptance_thenRejectsResponseWithoutSideEffects() {
        assertInvalidSigningResponse(response(BUYER_GROSS_PAYOUT + 1, 79_900));
    }

    @Test
    void givenSellerPayoutAboveGrossAllocation_whenProcessingAcceptance_thenRejectsResponseWithoutSideEffects() {
        assertInvalidSigningResponse(response(119_900, SELLER_GROSS_PAYOUT + 1));
    }

    // bisq-musig ADR-0006 D2: the request carries only the seller amount, so a result which does not distribute the pot
    // exactly never reaches the daemon
    @Test
    void givenResultWhichDoesNotDistributeThePot_whenVerifyingAcceptance_thenNoRpcIsCalled() {
        handler.verifyIntegrity(new MediationResultAcceptedEvent());

        for (long buyerPayout : new long[]{BUYER_GROSS_PAYOUT - 1, BUYER_GROSS_PAYOUT + 1}) {
            MediationResultAcceptedEventHandler otherPotHandler = createHandler(customPayout(buyerPayout));

            assertThatThrownBy(() -> otherPotHandler.verifyIntegrity(new MediationResultAcceptedEvent()))
                    .isInstanceOf(IllegalArgumentException.class);
        }
        verify(blockingStub, never()).signCustomPayoutTx(any(bisq.trade.protobuf.CustomPayoutPsbtRequest.class));
    }

    @Test
    void givenResultWithoutPayout_whenVerifyingAcceptance_thenNoRpcIsCalled() {
        MediationResultAcceptedEventHandler noPayoutHandler = createHandler(new MuSigMediationResult(
                new byte[20],
                MediationResultReason.OTHER,
                MediationPayoutDistributionType.NO_PAYOUT,
                Optional.empty(),
                Optional.empty(),
                Optional.empty(),
                Optional.empty()));

        assertThatThrownBy(() -> noPayoutHandler.verifyIntegrity(new MediationResultAcceptedEvent()))
                .isInstanceOf(IllegalArgumentException.class);
        verify(blockingStub, never()).signCustomPayoutTx(any(bisq.trade.protobuf.CustomPayoutPsbtRequest.class));
    }

    @Test
    void givenResponseWhichSplitsTheFeeOtherwise_whenProcessingAcceptance_thenRejectsResponseWithoutSideEffects() {
        assertInvalidSigningResponse(response(119_800, 80_000));
        assertInvalidSigningResponse(response(119_900, 79_800));
    }

    @Test
    void givenSigningRpcFailure_whenProcessingAcceptance_thenPropagatesFailureWithoutSideEffects() {
        RuntimeException rpcFailure = Status.UNAVAILABLE.asRuntimeException();
        when(blockingStub.signCustomPayoutTx(any(bisq.trade.protobuf.CustomPayoutPsbtRequest.class)))
                .thenThrow(rpcFailure);

        stubPreview(TX_ID, 119_900, 79_900);

        assertThatThrownBy(this::prepareAndCallDaemon)
                .isSameAs(rpcFailure);
        assertThat(trade.getMyself().getCustomPayoutData()).isEmpty();
    }

    // ADR-0006 A1: the daemon previews the payout before it signs, and a payout which it refuses for good signs
    // nothing. The step is refused, so the failure policy drops it past the commit point and keeps nothing which would
    // sign later
    @Test
    void givenPermanentlyRefusedPreview_whenAccepting_thenTheStepIsRefusedAndNothingIsSigned() {
        for (Reason reason : new Reason[]{Reason.REASON_FEE_TOO_LOW, Reason.REASON_PAYOUT_NOT_BUILDABLE,
                Reason.REASON_INVALID_REQUEST}) {
            when(blockingStub.previewCustomPayoutTx(any(bisq.trade.protobuf.CustomPayoutPsbtRequest.class)))
                    .thenThrow(MusigdTestFailures.failure(Status.Code.FAILED_PRECONDITION, reason,
                            Outcome.OUTCOME_NOT_APPLIED_PERMANENT));

            Throwable failure = catchThrowable(this::prepareAndCallDaemon);

            assertThat(failure).isInstanceOf(MuSigStepRefusedException.class);
            assertThat(MuSigStepFailurePolicy.decide(MuSigCommitPosition.PAST_COMMIT_POINT, failure, false))
                    .isEqualTo(MuSigStepDecision.DROP);
        }
        verify(blockingStub, never()).signCustomPayoutTx(any(bisq.trade.protobuf.CustomPayoutPsbtRequest.class));
        assertThat(trade.getMyself().getCustomPayoutData()).isEmpty();
    }

    // A permanent refusal for a reason of the trade itself is no refusal of the payout, which a readjustment by the
    // mediator could answer: it is a failed daemon call, which the policy keeps with the alert
    @Test
    void givenPreviewRefusedForTheTradeItself_whenAccepting_thenTheStepAlertsAndNothingIsSigned() {
        for (Reason reason : new Reason[]{Reason.REASON_ILLEGAL_STATE, Reason.REASON_TRADE_DEGRADED,
                Reason.REASON_TRADE_QUARANTINED, Reason.REASON_TRADE_NOT_FOUND}) {
            when(blockingStub.previewCustomPayoutTx(any(bisq.trade.protobuf.CustomPayoutPsbtRequest.class)))
                    .thenThrow(MusigdTestFailures.failure(Status.Code.FAILED_PRECONDITION, reason,
                            Outcome.OUTCOME_NOT_APPLIED_PERMANENT));

            Throwable failure = catchThrowable(this::prepareAndCallDaemon);

            assertThat(failure).as(reason.name())
                    .isInstanceOf(MusigdException.class).isNotInstanceOf(MuSigStepRefusedException.class);
            assertThat(MuSigStepFailurePolicy.decide(MuSigCommitPosition.PAST_COMMIT_POINT, failure, false))
                    .as(reason.name())
                    .isEqualTo(MuSigStepDecision.ALERT);
        }
        verify(blockingStub, never()).signCustomPayoutTx(any(bisq.trade.protobuf.CustomPayoutPsbtRequest.class));
        assertThat(trade.getMyself().getCustomPayoutData()).isEmpty();
    }

    // A preview which can succeed later is no refusal: the daemon or its chain backend is not ready, or the call did
    // not reach it. The failure policy keeps the step and runs it again, so the user's acceptance is not lost
    @Test
    void givenPreviewWhichMaySucceedLater_whenAccepting_thenTheStepIsKeptForItsRetry() {
        StatusRuntimeException[] failures = {
                Status.UNAVAILABLE.asRuntimeException(),
                Status.DEADLINE_EXCEEDED.asRuntimeException(),
                // Without an ErrorDetail the code decides; a preview stores nothing, so it did not apply
                Status.FAILED_PRECONDITION.asRuntimeException(),
                MusigdTestFailures.failure(Status.Code.UNAVAILABLE, Reason.REASON_CHAIN_BACKEND_UNAVAILABLE,
                        Outcome.OUTCOME_NOT_APPLIED_RETRYABLE),
                MusigdTestFailures.failure(Status.Code.UNAVAILABLE, Reason.REASON_DAEMON_NOT_READY,
                        Outcome.OUTCOME_NOT_APPLIED_RETRYABLE)};
        for (StatusRuntimeException rpcFailure : failures) {
            when(blockingStub.previewCustomPayoutTx(any(bisq.trade.protobuf.CustomPayoutPsbtRequest.class)))
                    .thenThrow(rpcFailure);

            Throwable failure = catchThrowable(this::prepareAndCallDaemon);

            assertThat(failure).isInstanceOf(MusigdException.class).isNotInstanceOf(MuSigStepRefusedException.class);
            assertThat(MuSigStepFailurePolicy.decide(MuSigCommitPosition.PAST_COMMIT_POINT, failure, false))
                    .as(rpcFailure.getStatus().getCode().name())
                    .isEqualTo(MuSigStepDecision.RETRY);
        }
        verify(blockingStub, never()).signCustomPayoutTx(any(bisq.trade.protobuf.CustomPayoutPsbtRequest.class));
        assertThat(trade.getMyself().getCustomPayoutData()).isEmpty();
    }

    @Test
    void givenPreviewWhichFailsTheChecks_whenAccepting_thenTheStepIsRefusedAndNothingIsSigned() {
        // The seller's payout is above its gross amount; then a fee which is not what the payouts leave of the pot
        stubPreview(TX_ID, 119_900, SELLER_GROSS_PAYOUT + 1);
        assertThatThrownBy(this::prepareAndCallDaemon).isInstanceOf(MuSigStepRefusedException.class);

        when(blockingStub.previewCustomPayoutTx(any(bisq.trade.protobuf.CustomPayoutPsbtRequest.class)))
                .thenReturn(preview(TX_ID, 119_900, 79_900).toBuilder().setFee(1).build());
        assertThatThrownBy(this::prepareAndCallDaemon).isInstanceOf(MuSigStepRefusedException.class);

        verify(blockingStub, never()).signCustomPayoutTx(any(bisq.trade.protobuf.CustomPayoutPsbtRequest.class));
    }

    // Once signed the step is no refusal: the daemon holds a signature, so the failure is kept and alerts
    @Test
    void givenSignatureOfAnotherTxThanThePreview_whenAccepting_thenTheResponseIsRejected() {
        CustomPayoutPsbt response = new CustomPayoutPsbt(MuSigTestPsbts.psbt(), TX_ID, 119_900, 79_900);
        when(blockingStub.signCustomPayoutTx(any(bisq.trade.protobuf.CustomPayoutPsbtRequest.class)))
                .thenReturn(response.toProto(false));
        stubPreview("ab".repeat(32), 119_900, 79_900);

        assertThatThrownBy(this::prepareAndCallDaemon)
                .isInstanceOf(IllegalArgumentException.class)
                .isNotInstanceOf(MuSigStepRefusedException.class);
    }

    // ADR-0006 D4: a daemon which reports its signature replays it for the same request, also after a
    // restart. A preview is skipped, as it could refuse the replay after a change of the relay floor
    @Test
    void givenDaemonWhichSignedAlready_whenAccepting_thenTheStoredPsbtIsReplayedWithoutPreview()
            throws UnresolvableProtobufException {
        CustomPayoutPsbt response = new CustomPayoutPsbt(MuSigTestPsbts.psbt(), TX_ID, 119_900, 79_900);
        when(blockingStub.signCustomPayoutTx(any(bisq.trade.protobuf.CustomPayoutPsbtRequest.class)))
                .thenReturn(response.toProto(false));
        trade.setDaemonTradeStatus(statusWithCustomPayout(TX_ID));

        prepareAndCallDaemon();
        handler.commit();

        verify(blockingStub, never()).previewCustomPayoutTx(any(bisq.trade.protobuf.CustomPayoutPsbtRequest.class));
        assertThat(trade.getMyself().getCustomPayoutData())
                .flatMap(MuSigCustomPayoutPartyData::getMyCustomPayoutPsbt)
                .contains(response);
    }

    // The checks of the trade service run in the step too, so that a retry or a replay after a restart cannot sign
    // for a mediation which is not closed
    @Test
    void givenMediationWhichIsNotClosed_whenPreparing_thenTheStepIsRefusedBeforeAnyCall() {
        trade.getTradeDispute().setDisputeState(MuSigDisputeState.MEDIATION_OPEN);

        assertThatThrownBy(() -> handler.verifyIntegrity(new MediationResultAcceptedEvent()))
                .isInstanceOf(IllegalStateException.class);
        verify(blockingStub, never()).previewCustomPayoutTx(any(bisq.trade.protobuf.CustomPayoutPsbtRequest.class));
    }

    // ADR-0006 D1: with a peer PSBT of another tx the own PSBT is stored but not sent
    @Test
    void givenPeerPsbtOfAnotherTx_whenSending_thenNoMessageIsSent() {
        NetworkService networkService = mock(NetworkService.class);
        stubNetwork(networkService);
        CustomPayoutPsbt response = new CustomPayoutPsbt(MuSigTestPsbts.psbt(), TX_ID, 119_900, 79_900);
        stubSigningResponse(response);
        trade.getPeer().setPeersCustomPayoutPsbt(new PeerCustomPayoutPsbt("cd".repeat(32), MuSigTestPsbts.psbt()));

        prepareAndCallDaemon();
        handler.commit();
        handler.sendMessage();

        verify(networkService, never()).confidentialSend(any(), any(), any());
        assertThat(trade.getMyself().getCustomPayoutData()
                .flatMap(MuSigCustomPayoutPartyData::getMyCustomPayoutPsbt)).contains(response);
    }

    @Test
    void givenPeerPsbtOfTheSameTx_whenSending_thenTheMessageIsSent() {
        NetworkService networkService = mock(NetworkService.class);
        stubNetwork(networkService);
        stubSigningResponse(new CustomPayoutPsbt(MuSigTestPsbts.psbt(), TX_ID, 119_900, 79_900));
        trade.getPeer().setPeersCustomPayoutPsbt(new PeerCustomPayoutPsbt(TX_ID, MuSigTestPsbts.psbt()));

        prepareAndCallDaemon();
        handler.commit();
        handler.sendMessage();

        verify(networkService).confidentialSend(any(MuSigCustomPayoutPsbtMessage.class), any(), any());
    }

    private void stubNetwork(NetworkService networkService) {
        UserService userService = mock(UserService.class);
        when(serviceProvider.getUserService()).thenReturn(userService);
        when(userService.getBannedUserService()).thenReturn(mock(BannedUserService.class));
        when(serviceProvider.getNetworkService()).thenReturn(networkService);
        when(networkService.confidentialSend(any(), any(), any())).thenReturn(new CompletableFuture<>());
    }

    private static MuSigDaemonTradeStatus statusWithCustomPayout(String txId) {
        return new MuSigDaemonTradeStatus(MuSigDaemonTradeStatus.Status.LIVE,
                "CustomPayoutSigned",
                Optional.empty(),
                1,
                0,
                MuSigDaemonTradeStatus.DepositTimeout.NONE,
                0,
                Optional.of(new MuSigDaemonTradeStatus.CustomPayout(txId, 119_900, 79_900, 250, false,
                        MuSigDaemonTradeStatus.SendState.SIGNED)));
    }

    private void assertInvalidSigningResponse(CustomPayoutPsbt response) {
        stubSigningResponse(response);

        assertThatThrownBy(this::prepareAndCallDaemon)
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(trade.getMyself().getCustomPayoutData()).isEmpty();
    }

    // A response whose PSBT pays the given outputs
    private static CustomPayoutPsbt response(long buyerOutput, long sellerOutput) {
        MuSigTestPsbts.Fixture fixture = MuSigTestPsbts.customPayout(buyerOutput, sellerOutput);
        return new CustomPayoutPsbt(fixture.psbt(), fixture.txId(), buyerOutput, sellerOutput);
    }

    // A valid preview of the same tx, so that the checks of the signing response itself are reached
    private void stubSigningResponse(CustomPayoutPsbt response) {
        stubPreview(response.getTxId(), 119_900, 79_900);
        when(blockingStub.signCustomPayoutTx(any(bisq.trade.protobuf.CustomPayoutPsbtRequest.class)))
                .thenReturn(response.toProto(false));
    }

    private void stubPreview(String txId, long buyerPayout, long sellerPayout) {
        when(blockingStub.previewCustomPayoutTx(any(bisq.trade.protobuf.CustomPayoutPsbtRequest.class)))
                .thenReturn(preview(txId, buyerPayout, sellerPayout));
    }

    private static CustomPayoutPreview preview(String txId, long buyerPayout, long sellerPayout) {
        return CustomPayoutPreview.newBuilder()
                .setTxId(txId)
                .setBuyersPayoutAmountIncludingFee(buyerPayout)
                .setSellersPayoutAmountIncludingFee(sellerPayout)
                .setFee(BUYER_GROSS_PAYOUT + SELLER_GROSS_PAYOUT - buyerPayout - sellerPayout)
                .build();
    }

    private static MuSigTrade createTrade() {
        KeyPair makerKeyPair = KeyGeneration.generateDefaultEcKeyPair();
        NetworkId makerNetworkId = createNetworkId(makerKeyPair, 9997, "maker-key");
        NetworkId takerNetworkId = createNetworkId(KeyGeneration.generateDefaultEcKeyPair(), 9998, "taker-key");
        PaymentMethod<?> paymentMethod = FiatPaymentMethod.fromPaymentRail(FiatPaymentRail.NATIONAL_BANK);
        Market market = new Market("BTC", "EUR", "Bitcoin", "Euro");
        MarketPriceSpec priceSpec = new MarketPriceSpec();
        MuSigOffer offer = new MuSigOffer(
                "custom-payout-offer",
                makerNetworkId,
                Direction.BUY,
                market,
                new BaseSideFixedAmountSpec(100_000),
                priceSpec,
                List.of(paymentMethod),
                List.of(new CollateralOption(0.25, 0.25)),
                MuSigProtocol.VERSION);
        PaymentMethodSpec<?> paymentMethodSpec =
                PaymentMethodSpecUtil.createPaymentMethodSpec(paymentMethod, market.getQuoteCurrencyCode());
        MuSigContract contract = new MuSigContract(
                1_700_000_000_000L,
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
        Identity myIdentity = new Identity(
                "maker-identity",
                makerNetworkId,
                new KeyBundle(
                        "maker-key-bundle",
                        makerKeyPair,
                        TorKeyGeneration.generateKeyPair(),
                        I2PKeyGeneration.generateKeyPair()));
        MuSigTrade initialTrade = new MuSigTrade(
                contract,
                true,
                false,
                myIdentity,
                offer,
                takerNetworkId,
                makerNetworkId);
        try {
            return MuSigTrade.fromProto(initialTrade.toProto(false).toBuilder()
                    .setState(MuSigTradeState.DEPOSIT_TX_CONFIRMED.name())
                    .build());
        } catch (UnresolvableProtobufException e) {
            throw new IllegalStateException(e);
        }
    }

    private static UserProfile createMediator() {
        NetworkId networkId = createNetworkId(MEDIATOR_KEY_PAIR, 9996, "mediator-key");
        ProofOfWork proofOfWork = new ProofOfWork(networkId.getPubKey().getHash(), 0, null, 1.0, new byte[72], 0);
        return new UserProfile(1, "mediator", proofOfWork, 0, networkId, "", "", "1.0.0");
    }

    private static NetworkId createNetworkId(KeyPair keyPair, int port, String keyId) {
        AddressByTransportTypeMap addresses = new AddressByTransportTypeMap(Map.of(
                TransportType.CLEAR, new ClearnetAddress("127.0.0.1", port)));
        return new NetworkId(addresses, new PubKey(keyPair.getPublic(), keyId));
    }
}

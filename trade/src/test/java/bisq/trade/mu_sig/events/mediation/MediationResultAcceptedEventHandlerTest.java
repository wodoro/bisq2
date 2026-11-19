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
import bisq.common.network.AddressByTransportTypeMap;
import bisq.common.network.ClearnetAddress;
import bisq.common.network.TransportType;
import bisq.common.proto.UnresolvableProtobufException;
import bisq.contract.mu_sig.MuSigContract;
import bisq.identity.Identity;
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
import bisq.support.mediation.MediationPayoutDistributionType;
import bisq.support.mediation.MediationResultReason;
import bisq.support.mediation.mu_sig.MuSigMediationResult;
import bisq.trade.ServiceProvider;
import bisq.trade.mu_sig.MuSigCustomPayoutPartyData;
import bisq.trade.mu_sig.MuSigFeeRateNegotiation;
import bisq.trade.mu_sig.MuSigFeeRateProvider;
import bisq.trade.mu_sig.MuSigTestPsbts;
import bisq.trade.mu_sig.MuSigTrade;
import bisq.trade.mu_sig.MuSigTradeService;
import bisq.trade.mu_sig.messages.grpc.CustomPayoutPsbt;
import bisq.trade.mu_sig.messages.grpc.CustomPayoutPsbtRequest;
import bisq.trade.mu_sig.protocol.MuSigProtocol;
import bisq.trade.protobuf.MusigGrpc;
import io.grpc.Status;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.security.KeyPair;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class MediationResultAcceptedEventHandlerTest {
    private static final String TX_ID = MuSigTestPsbts.TX_ID;
    private static final long BUYER_GROSS_PAYOUT = 120_000;
    private static final long SELLER_GROSS_PAYOUT = 80_000;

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

    private MediationResultAcceptedEventHandler createHandler(MuSigMediationResult mediationResult) {
        trade = createTrade();
        trade.getTradeDispute().setMuSigMediationResult(mediationResult);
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

    @Test
    void givenValidSigningResponse_whenProcessingAcceptance_thenBuildsRequestAndCommitsResponse()
            throws UnresolvableProtobufException {
        CustomPayoutPsbt response = new CustomPayoutPsbt(
                MuSigTestPsbts.psbt(),
                TX_ID,
                119_900,
                79_900);
        stubSigningResponse(response);

        handler.process(new MediationResultAcceptedEvent());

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

        handler.process(new MediationResultAcceptedEvent());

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

    // ADR-0006 D2: the request carries only the seller amount, so a result which does not distribute the pot exactly
    // never reaches the daemon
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

        assertThatThrownBy(() -> handler.process(new MediationResultAcceptedEvent()))
                .isSameAs(rpcFailure);
        assertThat(trade.getMyself().getCustomPayoutData()).isEmpty();
    }

    private void assertInvalidSigningResponse(CustomPayoutPsbt response) {
        stubSigningResponse(response);

        assertThatThrownBy(() -> handler.process(new MediationResultAcceptedEvent()))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(trade.getMyself().getCustomPayoutData()).isEmpty();
    }

    // A response whose PSBT pays the given outputs
    private static CustomPayoutPsbt response(long buyerOutput, long sellerOutput) {
        MuSigTestPsbts.Fixture fixture = MuSigTestPsbts.customPayout(buyerOutput, sellerOutput);
        return new CustomPayoutPsbt(fixture.psbt(), fixture.txId(), buyerOutput, sellerOutput);
    }

    private void stubSigningResponse(CustomPayoutPsbt response) {
        when(blockingStub.signCustomPayoutTx(any(bisq.trade.protobuf.CustomPayoutPsbtRequest.class)))
                .thenReturn(response.toProto(false));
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
                Optional.empty(),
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
        return new MuSigTrade(
                contract,
                true,
                false,
                myIdentity,
                offer,
                takerNetworkId,
                makerNetworkId);
    }

    private static NetworkId createNetworkId(KeyPair keyPair, int port, String keyId) {
        AddressByTransportTypeMap addresses = new AddressByTransportTypeMap(Map.of(
                TransportType.CLEAR, new ClearnetAddress("127.0.0.1", port)));
        return new NetworkId(addresses, new PubKey(keyPair.getPublic(), keyId));
    }
}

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
import bisq.common.market.Market;
import bisq.common.mu_sig.MusigdReason;
import bisq.common.network.AddressByTransportTypeMap;
import bisq.common.network.ClearnetAddress;
import bisq.common.network.TransportType;
import bisq.contract.ContractService;
import bisq.contract.mu_sig.MuSigContract;
import bisq.identity.Identity;
import bisq.musigd.protobuf.Outcome;
import bisq.musigd.protobuf.Reason;
import bisq.network.NetworkService;
import bisq.network.p2p.message.EnvelopePayloadMessage;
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
import bisq.trade.TestLogs;
import bisq.trade.exceptions.TradeProtocolFailure;
import bisq.trade.mu_sig.DelayedPayoutTxReceiverService;
import bisq.trade.mu_sig.MuSigDaemonProblem;
import bisq.trade.mu_sig.MuSigFeeRateNegotiation.Range;
import bisq.trade.mu_sig.MuSigFeeRateNegotiation.Rates;
import bisq.trade.mu_sig.MuSigStepDecision;
import bisq.trade.mu_sig.MuSigTestKeys;
import bisq.trade.mu_sig.MuSigTestTrades;
import bisq.trade.mu_sig.MuSigTrade;
import bisq.trade.mu_sig.MuSigTradeAlert;
import bisq.trade.mu_sig.MuSigTradeService;
import bisq.trade.mu_sig.MusigdTestFailures;
import bisq.trade.mu_sig.events.taker.MuSigTakeOfferEvent;
import bisq.trade.mu_sig.messages.network.MuSigReportErrorMessage;
import bisq.trade.mu_sig.messages.network.SetupTradeMessage_A;
import bisq.trade.mu_sig.messages.network.SetupTradeMessage_B;
import bisq.trade.mu_sig.messages.network.SetupTradeMessage_C;
import bisq.trade.mu_sig.messages.network.mu_sig_data.NonceShares;
import bisq.trade.mu_sig.messages.network.mu_sig_data.PubKeyShares;
import bisq.trade.protocol.messages.TradeMessage;
import bisq.trade.protobuf.FeeRateBounds;
import bisq.trade.protobuf.MusigGrpc;
import bisq.trade.protobuf.NonceSharesRequest;
import bisq.trade.protobuf.PartialSignaturesMessage;
import bisq.trade.protobuf.PartialSignaturesRequest;
import bisq.trade.protobuf.PubKeySharesRequest;
import bisq.trade.protobuf.PubKeySharesResponse;
import bisq.user.UserService;
import bisq.user.banned.BannedUserService;
import bisq.user.identity.UserIdentity;
import bisq.user.identity.UserIdentityService;
import bisq.user.profile.UserProfile;
import bisq.user.profile.UserProfileService;
import ch.qos.logback.classic.spi.ThrowableProxyUtil;
import com.google.protobuf.ByteString;
import io.grpc.Status;
import io.grpc.StatusRuntimeException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.mockito.ArgumentCaptor;

import java.security.KeyPair;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * ADR-0003 D2 through the setup handlers (fee-rate-agreement.md rules 2 to 6, INV-0003-03 handler level): the taker's
 * daemon gives the ranges of message A, the maker's daemon accepts one rate of each range for message B, and both
 * traders pass exactly B's rates to GetNonceShares and keep them with the trade. Every failed agreement ends the setup
 * with FEE_RATE_NOT_AGREED before any nonce exists. The daemon is a stub: its own negotiation is tested in bisq-musig.
 */
class MuSigFeeRateAgreementPathTest {
    private static final Range DEPOSIT_RANGE = new Range(1_000, 1_800);
    private static final Range PREPARED_RANGE = new Range(800, 1_500);
    private static final Rates ACCEPTED = new Rates(1_200, 1_000);

    private ServiceProvider serviceProvider;
    private MusigGrpc.MusigBlockingStub blockingStub;
    private NetworkService networkService;
    private ContractService contractService;
    private KeyPair makerKeyPair;
    private KeyPair takerKeyPair;
    private NetworkId makerNetworkId;
    private NetworkId takerNetworkId;

    @BeforeEach
    void setUp() {
        MuSigTradeService tradeService = mock(MuSigTradeService.class);
        blockingStub = mock(MusigGrpc.MusigBlockingStub.class);
        when(tradeService.getMusigBlockingStub()).thenReturn(blockingStub);
        networkService = mock(NetworkService.class);
        when(networkService.confidentialSend(any(), any(), any()))
                .thenReturn(CompletableFuture.completedFuture(new SendMessageResult()));
        contractService = new ContractService(mock(SecurityService.class));

        UserService userService = mock(UserService.class);
        when(userService.getBannedUserService()).thenReturn(mock(BannedUserService.class));
        UserProfileService userProfileService = mock(UserProfileService.class);
        UserProfile userProfile = mock(UserProfile.class);
        when(userProfile.getUserName()).thenReturn("user");
        when(userProfileService.findUserProfile(any())).thenReturn(Optional.of(userProfile));
        when(userService.getUserProfileService()).thenReturn(userProfileService);
        UserIdentityService userIdentityService = mock(UserIdentityService.class);
        when(userIdentityService.findUserIdentity(any())).thenReturn(Optional.of(mock(UserIdentity.class)));
        when(userService.getUserIdentityService()).thenReturn(userIdentityService);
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

    // Taker, rule 2: InitTrade asks for a negotiation without peer ranges, and message A carries the daemon's ranges
    @Test
    void theTakersInitTradeNegotiatesAndMessageACarriesTheDaemonsRanges() throws Exception {
        MuSigTrade trade = createTakersTrade(MuSigTradeState.INIT);
        MuSigProtocol protocol = new MuSigBuyerAsTakerProtocol(serviceProvider, trade);
        when(blockingStub.initTrade(any(PubKeySharesRequest.class))).thenReturn(takersPubKeySharesResponse()
                .setDepositTxFeeRateRange(bounds(DEPOSIT_RANGE))
                .setPreparedTxFeeRateRange(bounds(PREPARED_RANGE))
                .build());

        protocol.handle(new MuSigTakeOfferEvent());

        assertThat(trade.getTradeState()).isEqualTo(MuSigTradeState.TAKER_INITIALIZED_TRADE);
        ArgumentCaptor<PubKeySharesRequest> request = ArgumentCaptor.forClass(PubKeySharesRequest.class);
        verify(blockingStub).initTrade(request.capture());
        assertThat(request.getValue().hasFeeRateNegotiation()).isTrue();
        assertThat(request.getValue().getFeeRateNegotiation().hasPeersDepositTxFeeRateRange()).isFalse();
        assertThat(request.getValue().getFeeRateNegotiation().hasPeersPreparedTxFeeRateRange()).isFalse();
        SetupTradeMessage_A messageA = sentMessage(SetupTradeMessage_A.class);
        assertThat(messageA.getDepositTxFeeRateRange()).contains(DEPOSIT_RANGE);
        assertThat(messageA.getPreparedTxFeeRateRange()).contains(PREPARED_RANGE);
        assertThat(trade.getMyself().getMyPubKeySharesResponse().orElseThrow().getPreparedTxFeeRateRange())
                .contains(PREPARED_RANGE);
    }

    // A daemon without the negotiation (a bisq-musig build before the fee rate negotiation) answers without ranges: no
    // message A leaves
    @Test
    void aTakersDaemonWithoutRangesEndsTheTakeAsNotAgreed() throws Exception {
        MuSigTrade trade = createTakersTrade(MuSigTradeState.INIT);
        MuSigProtocol protocol = new MuSigBuyerAsTakerProtocol(serviceProvider, trade);
        when(blockingStub.initTrade(any(PubKeySharesRequest.class))).thenReturn(takersPubKeySharesResponse().build());

        protocol.handle(new MuSigTakeOfferEvent());

        assertFailedAsNotAgreed(trade);
        verify(networkService, never()).confidentialSend(any(SetupTradeMessage_A.class), any(), any());
    }

    // ADR-0003 D1: the taker's daemon has no fresh fee estimate. The take is kept and retried, and the trade tells the
    // user at once; no message A leaves without ranges
    @Test
    void aStaleFeeEstimateKeepsTheTakeAndAlertsTheUser() throws Exception {
        MuSigTrade trade = createTakersTrade(MuSigTradeState.INIT);
        MuSigProtocol protocol = new MuSigBuyerAsTakerProtocol(serviceProvider, trade);
        when(blockingStub.initTrade(any(PubKeySharesRequest.class))).thenThrow(staleFeeEstimate());

        protocol.handle(new MuSigTakeOfferEvent());

        assertThat(trade.getTradeState()).isEqualTo(MuSigTradeState.INIT);
        assertThat(trade.findDaemonProblem()).hasValueSatisfying(problem -> {
            assertThat(problem.getReason()).isEqualTo(MusigdReason.FEE_ESTIMATE_STALE);
            assertThat(problem.getDecision()).isEqualTo(MuSigStepDecision.RETRY);
        });
        assertThat(MuSigTradeAlert.find(trade)).contains(MuSigTradeAlert.FEE_ESTIMATE_STALE);
        verify(networkService, never()).confidentialSend(any(SetupTradeMessage_A.class), any(), any());
    }

    // Rule 7: once the daemon has a fresh estimate, the rerun of the kept take sends the same InitTrade request and
    // message A with the ranges, and the alert clears
    @Test
    void aStaleFeeEstimateThenAFreshOneSendsMessageAAndClearsTheAlert() throws Exception {
        MuSigTrade trade = createTakersTrade(MuSigTradeState.INIT);
        MuSigProtocol protocol = new MuSigBuyerAsTakerProtocol(serviceProvider, trade);
        when(blockingStub.initTrade(any(PubKeySharesRequest.class)))
                .thenThrow(staleFeeEstimate())
                .thenReturn(takersPubKeySharesResponse()
                        .setDepositTxFeeRateRange(bounds(DEPOSIT_RANGE))
                        .setPreparedTxFeeRateRange(bounds(PREPARED_RANGE))
                        .build());

        protocol.handle(new MuSigTakeOfferEvent());
        assertThat(MuSigTradeAlert.find(trade)).contains(MuSigTradeAlert.FEE_ESTIMATE_STALE);
        protocol.continueTrade();

        assertThat(trade.getTradeState()).isEqualTo(MuSigTradeState.TAKER_INITIALIZED_TRADE);
        assertThat(trade.findDaemonProblem()).isEmpty();
        assertThat(MuSigTradeAlert.find(trade)).isEmpty();
        ArgumentCaptor<PubKeySharesRequest> requests = ArgumentCaptor.forClass(PubKeySharesRequest.class);
        verify(blockingStub, times(2)).initTrade(requests.capture());
        assertThat(requests.getAllValues().get(1)).isEqualTo(requests.getAllValues().get(0));
        SetupTradeMessage_A messageA = sentMessage(SetupTradeMessage_A.class);
        assertThat(messageA.getDepositTxFeeRateRange()).contains(DEPOSIT_RANGE);
        assertThat(messageA.getPreparedTxFeeRateRange()).contains(PREPARED_RANGE);
    }

    // queued-trade-messages.md, "Local events": a restart loses the kept take, as the event queue stores only
    // trade messages. The restored trade keeps the problem of its step, so continueTrade fires the take again and
    // message A leaves
    @Test
    void aKeptTakeWhichARestartLostRunsAgainWhenTheTradeContinues() throws Exception {
        MuSigTrade trade = createTakersTrade(MuSigTradeState.INIT);
        MuSigProtocol protocol = new MuSigBuyerAsTakerProtocol(serviceProvider, trade);
        when(blockingStub.initTrade(any(PubKeySharesRequest.class)))
                .thenThrow(staleFeeEstimate())
                .thenReturn(takersPubKeySharesResponse()
                        .setDepositTxFeeRateRange(bounds(DEPOSIT_RANGE))
                        .setPreparedTxFeeRateRange(bounds(PREPARED_RANGE))
                        .build());
        protocol.handle(new MuSigTakeOfferEvent());
        MuSigTrade restored = MuSigTrade.fromProto(trade.toProto(false));
        restored.setProtocolVersion(MuSigProtocol.VERSION);
        MuSigProtocol restoredProtocol = new MuSigBuyerAsTakerProtocol(serviceProvider, restored);

        assertThat(restored.getEventQueue()).isEmpty();
        assertThat(restored.findDaemonProblem()).isPresent();
        restoredProtocol.continueTrade();

        assertThat(restored.getTradeState()).isEqualTo(MuSigTradeState.TAKER_INITIALIZED_TRADE);
        assertThat(restored.findDaemonProblem()).isEmpty();
        verify(blockingStub, times(2)).initTrade(any(PubKeySharesRequest.class));
        assertThat(sentMessage(SetupTradeMessage_A.class).getDepositTxFeeRateRange()).contains(DEPOSIT_RANGE);
    }

    // The kept take of a running protocol waits in its event queue, so continueTrade runs it once and does not fire a
    // second take next to it
    @Test
    void aKeptTakeInTheEventQueueRunsOnceWhenTheTradeContinues() throws Exception {
        MuSigTrade trade = createTakersTrade(MuSigTradeState.INIT);
        MuSigProtocol protocol = new MuSigBuyerAsTakerProtocol(serviceProvider, trade);
        when(blockingStub.initTrade(any(PubKeySharesRequest.class))).thenThrow(staleFeeEstimate());
        protocol.handle(new MuSigTakeOfferEvent());

        protocol.continueTrade();

        verify(blockingStub, times(2)).initTrade(any(PubKeySharesRequest.class));
        assertThat(trade.getTradeState()).isEqualTo(MuSigTradeState.INIT);
        assertThat(trade.getEventQueue()).hasSize(1);
    }

    // The trade service also fires the automatic step after a peer message which changed the trade without a
    // transition, outside of continueTrade, and runs the deferred steps at the end of its task: the kept take then
    // waits in the event queue and no step is deferred or in flight, so only the pending check keeps a second take from
    // running next to it
    @Test
    void aKeptTakeInTheEventQueueIsNotFiredAgainByTheAutomaticStep() throws Exception {
        MuSigTrade trade = createTakersTrade(MuSigTradeState.INIT);
        MuSigProtocol protocol = new MuSigBuyerAsTakerProtocol(serviceProvider, trade);
        when(blockingStub.initTrade(any(PubKeySharesRequest.class))).thenThrow(staleFeeEstimate());
        protocol.handle(new MuSigTakeOfferEvent());
        assertThat(trade.getEventQueue()).hasSize(1);

        protocol.fireAutomaticStep();
        protocol.runDeferredSteps();

        verify(blockingStub, times(1)).initTrade(any(PubKeySharesRequest.class));
        assertThat(trade.getEventQueue()).hasSize(1);
    }

    // A taker trade in INIT without a kept take is not taken by continueTrade: only the user takes an offer
    @Test
    void aTakerTradeInInitWithoutAKeptTakeIsNotTakenWhenTheTradeContinues() throws Exception {
        MuSigTrade trade = createTakersTrade(MuSigTradeState.INIT);
        MuSigProtocol protocol = new MuSigBuyerAsTakerProtocol(serviceProvider, trade);

        protocol.continueTrade();

        verifyNoInteractions(blockingStub);
        assertThat(trade.getTradeState()).isEqualTo(MuSigTradeState.INIT);
    }

    // The maker's daemon needs a fresh estimate as well to accept rates. Message A stays queued with the kept step,
    // nothing is stored and no message B leaves; the rerun sends the identical InitTrade request (rule 7) and then
    // message B once
    @Test
    void aMakersStaleFeeEstimateKeepsMessageAAndTheRerunSendsTheSameRequest() throws Exception {
        MuSigTrade trade = createMakersTrade();
        MuSigProtocol protocol = new MuSigSellerAsMakerProtocol(serviceProvider, trade);
        when(blockingStub.initTrade(any(PubKeySharesRequest.class)))
                .thenThrow(staleFeeEstimate())
                .thenReturn(makersAnswer(ACCEPTED));
        when(blockingStub.getNonceShares(any(NonceSharesRequest.class)))
                .thenReturn(MuSigMakerSetupPathTest.nonceSharesMessage());

        protocol.handle(messageA(trade, Optional.of(DEPOSIT_RANGE), Optional.of(PREPARED_RANGE)));

        assertThat(trade.getTradeState()).isEqualTo(MuSigTradeState.INIT);
        assertThat(trade.findDaemonProblem()).hasValueSatisfying(problem -> {
            assertThat(problem.getReason()).isEqualTo(MusigdReason.FEE_ESTIMATE_STALE);
            assertThat(problem.getDecision()).isEqualTo(MuSigStepDecision.RETRY);
        });
        assertThat(MuSigTradeAlert.find(trade)).contains(MuSigTradeAlert.FEE_ESTIMATE_STALE);
        assertThat(trade.getAgreedFeeRates()).isEmpty();
        verify(blockingStub, never()).getNonceShares(any());
        verify(networkService, never()).confidentialSend(any(SetupTradeMessage_B.class), any(), any());

        protocol.continueTrade();

        assertThat(trade.getTradeState()).isEqualTo(MuSigTradeState.MAKER_INITIALIZED_TRADE_AND_CREATED_NONCE_SHARES);
        assertThat(trade.getAgreedFeeRates()).contains(ACCEPTED);
        ArgumentCaptor<PubKeySharesRequest> requests = ArgumentCaptor.forClass(PubKeySharesRequest.class);
        verify(blockingStub, times(2)).initTrade(requests.capture());
        assertThat(requests.getAllValues().get(1)).isEqualTo(requests.getAllValues().get(0));
        verify(networkService, times(1)).confidentialSend(any(SetupTradeMessage_B.class), any(), any());
    }

    // Maker, rules 4 and 6: InitTrade gets A's ranges, B and GetNonceShares get the daemon's accepted rates, and the
    // trade keeps them
    @Test
    void theMakerPassesTheTakersRangesToInitTradeAndTheAcceptedRatesOn() throws Exception {
        MuSigTrade trade = createMakersTrade();
        MuSigProtocol protocol = new MuSigSellerAsMakerProtocol(serviceProvider, trade);
        when(blockingStub.initTrade(any(PubKeySharesRequest.class))).thenReturn(makersAnswer(ACCEPTED));
        when(blockingStub.getNonceShares(any(NonceSharesRequest.class)))
                .thenReturn(MuSigMakerSetupPathTest.nonceSharesMessage());

        protocol.handle(messageA(trade, Optional.of(DEPOSIT_RANGE), Optional.of(PREPARED_RANGE)));

        assertThat(trade.getTradeState()).isEqualTo(MuSigTradeState.MAKER_INITIALIZED_TRADE_AND_CREATED_NONCE_SHARES);
        ArgumentCaptor<PubKeySharesRequest> initTrade = ArgumentCaptor.forClass(PubKeySharesRequest.class);
        verify(blockingStub).initTrade(initTrade.capture());
        assertThat(initTrade.getValue().getFeeRateNegotiation().getPeersDepositTxFeeRateRange())
                .isEqualTo(bounds(DEPOSIT_RANGE));
        assertThat(initTrade.getValue().getFeeRateNegotiation().getPeersPreparedTxFeeRateRange())
                .isEqualTo(bounds(PREPARED_RANGE));
        assertThat(initTrade.getValue().getFeeRateNegotiation().hasMaxFeeRate()).isFalse();
        NonceSharesRequest nonceSharesRequest = capturedNonceSharesRequest();
        assertThat(nonceSharesRequest.getDepositTxFeeRate()).isEqualTo(ACCEPTED.depositTxFeeRate());
        assertThat(nonceSharesRequest.getPreparedTxFeeRate()).isEqualTo(ACCEPTED.preparedTxFeeRate());
        SetupTradeMessage_B messageB = sentMessage(SetupTradeMessage_B.class);
        assertThat(messageB.getDepositTxFeeRate()).contains(ACCEPTED.depositTxFeeRate());
        assertThat(messageB.getPreparedTxFeeRate()).contains(ACCEPTED.preparedTxFeeRate());
        assertThat(trade.getAgreedFeeRates()).contains(ACCEPTED);
        assertThat(MuSigTrade.fromProto(trade.toProto(false)).getAgreedFeeRates()).contains(ACCEPTED);
    }

    // Rule 4: no common rate (the daemon's FEE_RATE_MISMATCH) or a range the daemon calls malformed
    // (INVALID_PEER_DATA) ends the setup before any nonce, and the taker learns why
    @ParameterizedTest
    @EnumSource(value = Reason.class, names = {"REASON_FEE_RATE_MISMATCH", "REASON_INVALID_PEER_DATA"})
    void theMakersDaemonRefusalEndsTheSetupAsNotAgreed(Reason reason) throws Exception {
        MuSigTrade trade = createMakersTrade();
        MuSigProtocol protocol = new MuSigSellerAsMakerProtocol(serviceProvider, trade);
        when(blockingStub.initTrade(any(PubKeySharesRequest.class))).thenThrow(MusigdTestFailures.failure(
                reason == Reason.REASON_FEE_RATE_MISMATCH ? Status.Code.FAILED_PRECONDITION : Status.Code.INVALID_ARGUMENT,
                reason, Outcome.OUTCOME_NOT_APPLIED_PERMANENT));

        protocol.handle(messageA(trade, Optional.of(DEPOSIT_RANGE), Optional.of(PREPARED_RANGE)));

        assertFailedAsNotAgreed(trade);
        verify(blockingStub, never()).getNonceShares(any());
        verify(networkService, never()).confidentialSend(any(SetupTradeMessage_B.class), any(), any());
    }

    // The maker's own daemon must answer with rates inside A's ranges; a daemon without the negotiation answers none
    @ParameterizedTest(name = "{0}")
    @MethodSource("refusedMakersAnswers")
    void aMakersDaemonAnswerWithoutRatesOrOutsideTheRangesEndsTheSetupAsNotAgreed(String name,
                                                                                    PubKeySharesResponse answer)
            throws Exception {
        MuSigTrade trade = createMakersTrade();
        MuSigProtocol protocol = new MuSigSellerAsMakerProtocol(serviceProvider, trade);
        when(blockingStub.initTrade(any(PubKeySharesRequest.class))).thenReturn(answer);

        protocol.handle(messageA(trade, Optional.of(DEPOSIT_RANGE), Optional.of(PREPARED_RANGE)));

        assertFailedAsNotAgreed(trade);
        verify(blockingStub, never()).getNonceShares(any());
        assertThat(trade.getAgreedFeeRates()).isEmpty();
    }

    static Stream<Arguments> refusedMakersAnswers() {
        return Stream.of(
                Arguments.of("without rates", MuSigMakerSetupPathTest.makersPubKeySharesResponse().toBuilder()
                        .clearDepositTxFeeRate()
                        .clearPreparedTxFeeRate()
                        .build()),
                Arguments.of("deposit rate one above its range",
                        makersAnswer(new Rates(DEPOSIT_RANGE.max() + 1, 1_000))),
                Arguments.of("prepared rate one below its range",
                        makersAnswer(new Rates(1_200, PREPARED_RANGE.min() - 1))));
    }

    // A message A without ranges (a taker before the agreement) or with a malformed one never reaches musigd
    @ParameterizedTest(name = "deposit range {0}")
    @MethodSource("invalidDepositRanges")
    void aMessageAWithoutValidRangesNeverReachesTheMakersDaemon(Optional<Range> deposit) throws Exception {
        MuSigTrade trade = createMakersTrade();
        MuSigProtocol protocol = new MuSigSellerAsMakerProtocol(serviceProvider, trade);

        protocol.handle(messageA(trade, deposit, Optional.of(PREPARED_RANGE)));

        assertFailedAsNotAgreed(trade);
        verifyNoInteractions(blockingStub);
    }

    static Stream<Optional<Range>> invalidDepositRanges() {
        return Stream.of(Optional.empty(), Optional.of(new Range(249, 1_800)));
    }

    // Rule 4: an agreed prepared rate whose SwapTx fee the seller deposit does not cover ends the setup as not agreed,
    // before any nonce. 56,500 sat/kwu is above the 56,306 that the 50,000 sat seller deposit covers. The range starts
    // at a rate whose fees fit, so that the maker's daemon is asked
    @Test
    void anAgreedRateTheDepositsDoNotCoverEndsTheSetupAsNotAgreed() throws Exception {
        Range highPrepared = new Range(5_000, 60_000);
        MuSigTrade makersTrade = createMakersTrade();
        MuSigProtocol makersProtocol = new MuSigSellerAsMakerProtocol(serviceProvider, makersTrade);
        when(blockingStub.initTrade(any(PubKeySharesRequest.class))).thenReturn(makersAnswer(new Rates(1_200, 56_500)));

        makersProtocol.handle(messageA(makersTrade, Optional.of(DEPOSIT_RANGE), Optional.of(highPrepared)));

        assertFailedAsNotAgreed(makersTrade);
        verify(blockingStub).initTrade(any(PubKeySharesRequest.class));
        verify(blockingStub, never()).getNonceShares(any());

        setUp();
        MuSigTrade takersTrade = createTakersTrade(MuSigTradeState.TAKER_INITIALIZED_TRADE);
        takersTrade.getMyself().setMyPubKeySharesResponse(bisq.trade.mu_sig.messages.grpc.PubKeySharesResponse
                .fromProto(takersPubKeySharesResponse()
                        .setDepositTxFeeRateRange(bounds(DEPOSIT_RANGE))
                        .setPreparedTxFeeRateRange(bounds(highPrepared))
                        .build()));
        MuSigProtocol takersProtocol = new MuSigBuyerAsTakerProtocol(serviceProvider, takersTrade);

        takersProtocol.handle(messageB(takersTrade, Optional.of(1_200L), Optional.of(56_500L)));

        assertFailedAsNotAgreed(takersTrade);
        verifyNoInteractions(blockingStub);
    }

    // Rule 4: the fees grow with the rate, so a taker's prepared range at whose bottom the fees do not fit the trade
    // cannot agree. The maker refuses message A before its daemon creates keys; 7,752 sat/kwu passes the presigned fee
    // budget of the fixture
    @Test
    void aMessageAWhoseRangeNoRateCanFitNeverReachesTheMakersDaemon() throws Exception {
        MuSigTrade trade = createMakersTrade();
        MuSigProtocol protocol = new MuSigSellerAsMakerProtocol(serviceProvider, trade);

        protocol.handle(messageA(trade, Optional.of(DEPOSIT_RANGE), Optional.of(new Range(7_752, 20_000))));

        assertFailedAsNotAgreed(trade);
        verifyNoInteractions(blockingStub);
    }

    // The taker refuses the same range of its own daemon before message A leaves
    @Test
    void aTakersRangeWhichNoRateCanFitEndsTheTakeBeforeMessageA() throws Exception {
        MuSigTrade trade = createTakersTrade(MuSigTradeState.INIT);
        MuSigProtocol protocol = new MuSigBuyerAsTakerProtocol(serviceProvider, trade);
        when(blockingStub.initTrade(any(PubKeySharesRequest.class))).thenReturn(takersPubKeySharesResponse()
                .setDepositTxFeeRateRange(bounds(DEPOSIT_RANGE))
                .setPreparedTxFeeRateRange(bounds(new Range(7_752, 20_000)))
                .build());

        protocol.handle(new MuSigTakeOfferEvent());

        assertFailedAsNotAgreed(trade);
        verify(networkService, never()).confidentialSend(any(SetupTradeMessage_A.class), any(), any());
    }

    // Rules 4 and 5, INV-0003-05: an agreed prepared rate whose Warning and Claim Tx fees pass the presigned fee
    // budget ends the setup as not agreed, before any nonce. 7,752 sat/kwu is one above the 7,751 that the 200,000 sat
    // payouts of the fixture allow
    @Test
    void anAgreedRateOverThePresignedFeeBudgetEndsTheSetupAsNotAgreed() throws Exception {
        Range prepared = new Range(5_000, 20_000);
        MuSigTrade makersTrade = createMakersTrade();
        MuSigProtocol makersProtocol = new MuSigSellerAsMakerProtocol(serviceProvider, makersTrade);
        when(blockingStub.initTrade(any(PubKeySharesRequest.class))).thenReturn(makersAnswer(new Rates(1_200, 7_752)));

        makersProtocol.handle(messageA(makersTrade, Optional.of(DEPOSIT_RANGE), Optional.of(prepared)));

        assertFailedAsNotAgreed(makersTrade);
        verify(blockingStub).initTrade(any(PubKeySharesRequest.class));
        verify(blockingStub, never()).getNonceShares(any());

        setUp();
        MuSigTrade takersTrade = createTakersTrade(MuSigTradeState.TAKER_INITIALIZED_TRADE);
        takersTrade.getMyself().setMyPubKeySharesResponse(bisq.trade.mu_sig.messages.grpc.PubKeySharesResponse
                .fromProto(takersPubKeySharesResponse()
                        .setDepositTxFeeRateRange(bounds(DEPOSIT_RANGE))
                        .setPreparedTxFeeRateRange(bounds(prepared))
                        .build()));
        MuSigProtocol takersProtocol = new MuSigBuyerAsTakerProtocol(serviceProvider, takersTrade);

        takersProtocol.handle(messageB(takersTrade, Optional.of(1_200L), Optional.of(7_752L)));

        assertFailedAsNotAgreed(takersTrade);
        verifyNoInteractions(blockingStub);
    }

    // Taker, rules 5 and 6: B's rates inside the ranges go to GetNonceShares and stay with the trade. The trade went
    // through the store after message A, as after a restart between A and B
    @ParameterizedTest(name = "{0}")
    @MethodSource("acceptedRates")
    void theTakerPassesTheRatesOfMessageBToGetNonceSharesAndKeepsThem(Rates rates) throws Exception {
        MuSigTrade trade = createTakersTrade(MuSigTradeState.TAKER_INITIALIZED_TRADE);
        MuSigProtocol protocol = new MuSigBuyerAsTakerProtocol(serviceProvider, trade);
        when(blockingStub.getNonceShares(any(NonceSharesRequest.class))).thenAnswer(invocation ->
                MuSigMakerSetupPathTest.nonceSharesOfADaemonWhichRequiresTheBound(invocation.getArgument(0)));
        when(blockingStub.getPartialSignatures(any(PartialSignaturesRequest.class)))
                .thenReturn(partialSignaturesMessage());

        protocol.handle(messageB(trade, Optional.of(rates.depositTxFeeRate()),
                Optional.of(rates.preparedTxFeeRate())));

        assertThat(trade.getTradeState())
                .isEqualTo(MuSigTradeState.TAKER_CREATED_NONCE_SHARES_AND_PARTIAL_SIGNATURES);
        NonceSharesRequest nonceSharesRequest = capturedNonceSharesRequest();
        assertThat(nonceSharesRequest.getDepositTxFeeRate()).isEqualTo(rates.depositTxFeeRate());
        assertThat(nonceSharesRequest.getPreparedTxFeeRate()).isEqualTo(rates.preparedTxFeeRate());
        assertThat(trade.getAgreedFeeRates()).contains(rates);
        // The Redirect receivers at B's prepared rate, as the maker computes them at message C
        ArgumentCaptor<PartialSignaturesRequest> partialSignatures =
                ArgumentCaptor.forClass(PartialSignaturesRequest.class);
        verify(blockingStub).getPartialSignatures(partialSignatures.capture());
        assertThat(partialSignatures.getValue().getRedirectionReceiversList())
                .isEqualTo(DelayedPayoutTxReceiverService.computeReceivers(MuSigTestTrades.SNAPSHOT.getReceivers(),
                        MuSigMakerSetupPathTest.nonceSharesMessage().getRedirectionAmountMsat(),
                        rates.preparedTxFeeRate()));
        // ADR-0003 D4 (e): the list is never longer than the bound that sized the taker's Redirect reserve
        assertThat(partialSignatures.getValue().getRedirectionReceiversCount())
                .isLessThanOrEqualTo(nonceSharesRequest.getRedirectReceiverBound());
        verify(networkService).confidentialSend(any(SetupTradeMessage_C.class), any(), any());
    }

    static Stream<Rates> acceptedRates() {
        return Stream.of(ACCEPTED,
                new Rates(DEPOSIT_RANGE.min(), PREPARED_RANGE.min()),
                new Rates(DEPOSIT_RANGE.max(), PREPARED_RANGE.max()));
    }

    // Rule 5: a rate one past its range, or a B without rates (a maker before the agreement), ends the setup before
    // GetNonceShares
    @ParameterizedTest(name = "deposit {0}, prepared {1}")
    @MethodSource("refusedRatesOfMessageB")
    void aMessageBOutsideTheTakersRangesEndsTheSetupBeforeGetNonceShares(Optional<Long> deposit,
                                                                           Optional<Long> prepared) throws Exception {
        MuSigTrade trade = createTakersTrade(MuSigTradeState.TAKER_INITIALIZED_TRADE);
        MuSigProtocol protocol = new MuSigBuyerAsTakerProtocol(serviceProvider, trade);

        protocol.handle(messageB(trade, deposit, prepared));

        assertFailedAsNotAgreed(trade);
        verifyNoInteractions(blockingStub);
        assertThat(trade.getAgreedFeeRates()).isEmpty();
    }

    static Stream<Arguments> refusedRatesOfMessageB() {
        return Stream.of(
                Arguments.of(Optional.of(DEPOSIT_RANGE.min() - 1), Optional.of(1_000L)),
                Arguments.of(Optional.of(DEPOSIT_RANGE.max() + 1), Optional.of(1_000L)),
                Arguments.of(Optional.of(1_200L), Optional.of(PREPARED_RANGE.min() - 1)),
                Arguments.of(Optional.of(1_200L), Optional.of(PREPARED_RANGE.max() + 1)),
                Arguments.of(Optional.empty(), Optional.empty()),
                Arguments.of(Optional.of(1_200L), Optional.empty()));
    }

    // A taker which sent message A before the agreement existed stored an InitTrade answer without ranges. After an
    // upgrade it cannot check message B, so the setup ends as not agreed before any daemon call
    @Test
    void aTakersTradeStoredWithoutRangesEndsMessageBAsNotAgreed() throws Exception {
        MuSigTrade trade = createTakersTrade(MuSigTradeState.TAKER_INITIALIZED_TRADE);
        trade.getMyself().setMyPubKeySharesResponse(bisq.trade.mu_sig.messages.grpc.PubKeySharesResponse
                .fromProto(takersPubKeySharesResponse().build()));
        MuSigTrade stored = MuSigTrade.fromProto(trade.toProto(false));
        stored.setProtocolVersion(MuSigProtocol.VERSION);
        stored.setBurningmanSnapshot(MuSigTestTrades.SNAPSHOT);
        stored.getMyself().getContractSignatureData().set(trade.getMyself().getContractSignatureData().get());
        // The answer survives the store, so the refusal is about its missing ranges, not about a lost answer
        assertThat(stored.getMyself().getMyPubKeySharesResponse()).hasValueSatisfying(response -> {
            assertThat(response.getDepositTxFeeRateRange()).isEmpty();
            assertThat(response.getPreparedTxFeeRateRange()).isEmpty();
        });
        MuSigProtocol protocol = new MuSigBuyerAsTakerProtocol(serviceProvider, stored);

        protocol.handle(messageB(stored, Optional.of(1_200L), Optional.of(1_000L)));

        assertFailedAsNotAgreed(stored);
        verifyNoInteractions(blockingStub);
        assertThat(stored.getAgreedFeeRates()).isEmpty();
    }

    // The taker's daemon checks B's rates again (FEE_RATE_MISMATCH at GetNonceShares)
    @Test
    void theTakersDaemonRefusalAtGetNonceSharesEndsTheSetupAsNotAgreed() throws Exception {
        MuSigTrade trade = createTakersTrade(MuSigTradeState.TAKER_INITIALIZED_TRADE);
        MuSigProtocol protocol = new MuSigBuyerAsTakerProtocol(serviceProvider, trade);
        when(blockingStub.getNonceShares(any(NonceSharesRequest.class))).thenThrow(MusigdTestFailures.failure(
                Status.Code.FAILED_PRECONDITION, Reason.REASON_FEE_RATE_MISMATCH, Outcome.OUTCOME_NOT_APPLIED_PERMANENT));

        protocol.handle(messageB(trade, Optional.of(1_200L), Optional.of(1_000L)));

        assertFailedAsNotAgreed(trade);
        verify(blockingStub, never()).getPartialSignatures(any());
        assertThat(trade.getAgreedFeeRates()).isEmpty();
    }

    // step-failures.md rule 6: an Error of a daemon call before the marker, here GetNonceShares on message B, fails the
    // setup as any other local failure there, as the daemon was not asked to sign the DepositTx yet
    @Test
    void anErrorOfGetNonceSharesBeforeTheMarkerFailsTheSetup() throws Exception {
        MuSigTrade trade = createTakersTrade(MuSigTradeState.TAKER_INITIALIZED_TRADE);
        MuSigProtocol protocol = new MuSigBuyerAsTakerProtocol(serviceProvider, trade);
        when(blockingStub.getNonceShares(any(NonceSharesRequest.class))).thenThrow(new LinkageError("probe"));

        SetupTradeMessage_B message = messageB(trade, Optional.of(1_200L), Optional.of(1_000L));

        TestLogs.Logged logged = TestLogs.logged(() -> protocol.handle(message));

        assertThat(trade.isCommitted()).isFalse();
        assertThat(trade.getTradeState()).isEqualTo(MuSigTradeState.FAILED);
        assertThat(trade.findDaemonProblem()).isEmpty();
        sentMessage(MuSigReportErrorMessage.class);
        verify(blockingStub, never()).getPartialSignatures(any());
        assertThat(logged.thrown()).as("the caller of the step").isEmpty();
        // The step failure wraps the Error, so the log of the failure names it as its cause
        assertThat(logged.events()).anySatisfy(event -> assertThat(event.getThrowableProxy()).isNotNull()
                .satisfies(proxy -> assertThat(ThrowableProxyUtil.asString(proxy))
                        .contains("java.lang.LinkageError: probe")));
    }


    // The taker's GetNonceShares on message B is refused for wallet funds. The setup waits for funds, without
    // a report, and ends one hour after the first refusal with INSUFFICIENT_FUNDS, which it reports to the maker, whose
    // daemon holds the coins of its half deposit for the setup
    @Test
    void anUnfundedTakerEndsItsSetupAnHourAfterTheFirstRefusalAndTellsTheMaker() throws Exception {
        MuSigTrade trade = createTakersTrade(MuSigTradeState.TAKER_INITIALIZED_TRADE);
        MuSigProtocol protocol = new MuSigBuyerAsTakerProtocol(serviceProvider, trade);
        when(blockingStub.getNonceShares(any(NonceSharesRequest.class))).thenThrow(insufficientFunds());

        protocol.handle(messageB(trade, Optional.of(1_200L), Optional.of(1_000L)));
        assertKeptForFundsWithoutAReport(trade, MuSigTradeState.TAKER_INITIALIZED_TRADE);

        firstRefusedAgo(trade, MuSigStepFailurePolicy.UNFUNDED_SETUP_GRACE.minusMinutes(1));
        protocol.continueTrade();
        assertKeptForFundsWithoutAReport(trade, MuSigTradeState.TAKER_INITIALIZED_TRADE);

        firstRefusedAgo(trade, MuSigStepFailurePolicy.UNFUNDED_SETUP_GRACE);
        protocol.continueTrade();
        assertFailedForFunds(trade);
        verify(blockingStub, never()).getPartialSignatures(any());
    }

    // The same for the maker: its own GetNonceShares on message A gets the same grace, so the taker does not wait 24 h
    @Test
    void anUnfundedMakerEndsItsSetupAnHourAfterTheFirstRefusalAndTellsTheTaker() throws Exception {
        MuSigTrade trade = createMakersTrade();
        MuSigProtocol protocol = new MuSigSellerAsMakerProtocol(serviceProvider, trade);
        when(blockingStub.initTrade(any(PubKeySharesRequest.class))).thenReturn(makersAnswer(ACCEPTED));
        when(blockingStub.getNonceShares(any(NonceSharesRequest.class))).thenThrow(insufficientFunds());

        protocol.handle(messageA(trade, Optional.of(DEPOSIT_RANGE), Optional.of(PREPARED_RANGE)));
        assertKeptForFundsWithoutAReport(trade, MuSigTradeState.INIT);

        firstRefusedAgo(trade, MuSigStepFailurePolicy.UNFUNDED_SETUP_GRACE);
        protocol.continueTrade();
        assertFailedForFunds(trade);
        verify(networkService, never()).confidentialSend(any(SetupTradeMessage_B.class), any(), any());
    }

    // The hour counts from the first refusal for funds, not from an earlier failure of the step for another
    // reason, so that a long wait for a fee estimate does not end the setup at its first refusal for funds
    @Test
    void theHourOfAnUnfundedSetupStartsAtItsFirstRefusalForFunds() throws Exception {
        MuSigTrade trade = createTakersTrade(MuSigTradeState.TAKER_INITIALIZED_TRADE);
        MuSigProtocol protocol = new MuSigBuyerAsTakerProtocol(serviceProvider, trade);
        when(blockingStub.getNonceShares(any(NonceSharesRequest.class)))
                .thenThrow(staleFeeEstimate())
                .thenThrow(insufficientFunds());

        protocol.handle(messageB(trade, Optional.of(1_200L), Optional.of(1_000L)));
        firstRefusedAgo(trade, MuSigStepFailurePolicy.UNFUNDED_SETUP_GRACE.multipliedBy(2));
        long beforeTheRefusalForFunds = System.currentTimeMillis();
        protocol.continueTrade();

        assertKeptForFundsWithoutAReport(trade, MuSigTradeState.TAKER_INITIALIZED_TRADE);
        MuSigDaemonProblem problem = trade.findDaemonProblem().orElseThrow();
        assertThat(problem.getAttempts()).isEqualTo(2);
        assertThat(problem.getReasonFirstDate()).isGreaterThanOrEqualTo(beforeTheRefusalForFunds);
        assertThat(problem.getFirstDate()).isLessThan(beforeTheRefusalForFunds);
    }

    private void assertKeptForFundsWithoutAReport(MuSigTrade trade, MuSigTradeState state) {
        assertThat(trade.getTradeState()).isEqualTo(state);
        assertThat(trade.findDaemonProblem()).hasValueSatisfying(problem -> {
            assertThat(problem.getReason()).isEqualTo(MusigdReason.INSUFFICIENT_FUNDS);
            assertThat(problem.getDecision()).isEqualTo(MuSigStepDecision.RETRY);
        });
        verify(networkService, never()).confidentialSend(any(MuSigReportErrorMessage.class), any(), any());
    }

    private void assertFailedForFunds(MuSigTrade trade) {
        assertThat(trade.getTradeState()).isEqualTo(MuSigTradeState.FAILED);
        assertThat(trade.getTradeProtocolFailure()).isEqualTo(TradeProtocolFailure.INSUFFICIENT_FUNDS);
        MuSigReportErrorMessage report = sentMessage(MuSigReportErrorMessage.class);
        assertThat(report.getTradeProtocolFailure()).isEqualTo(TradeProtocolFailure.INSUFFICIENT_FUNDS);
    }

    // The kept problem as if the step had first been refused, for its reason, the given time ago
    private static void firstRefusedAgo(MuSigTrade trade, Duration ago) {
        MuSigDaemonProblem problem = trade.findDaemonProblem().orElseThrow();
        long firstDate = System.currentTimeMillis() - ago.toMillis();
        trade.setDaemonProblem(new MuSigDaemonProblem(problem.getStep(), problem.getReason(), problem.getOutcome(),
                problem.getDecision(), problem.getAttempts(), firstDate, firstDate, problem.getLastDate(),
                problem.getTxId(), problem.getReserveShortfall()));
    }

    // As musigd sends it (bisq-musig rpc/src/error.rs: InsufficientFunds is FAILED_PRECONDITION, retryable)
    private static StatusRuntimeException insufficientFunds() {
        return MusigdTestFailures.failure(Status.Code.FAILED_PRECONDITION, Reason.REASON_INSUFFICIENT_FUNDS,
                Outcome.OUTCOME_NOT_APPLIED_RETRYABLE);
    }

    // As musigd sends it (bisq-musig rpc/src/error.rs: FeeEstimateStale is FAILED_PRECONDITION, retryable)
    private static StatusRuntimeException staleFeeEstimate() {
        return MusigdTestFailures.failure(Status.Code.FAILED_PRECONDITION, Reason.REASON_FEE_ESTIMATE_STALE,
                Outcome.OUTCOME_NOT_APPLIED_RETRYABLE);
    }

    // Rules 2 to 6 end to end: the taker's real message A goes over the wire to the maker, and the maker's real message
    // B back to the taker, so a drift between what one handler writes and the other reads shows. Both traders end with
    // the same agreed rates and pass them to GetNonceShares
    @Test
    void theRatesWhichTheMakerSendsAreTheRatesWhichTheTakerAgrees() throws Exception {
        MuSigContract contract = createContract();
        MuSigTrade takersTrade = createTrade(true, MuSigTradeState.INIT, contract);
        MuSigTrade makersTrade = createTrade(false, MuSigTradeState.INIT, contract);
        MuSigProtocol takersProtocol = new MuSigBuyerAsTakerProtocol(serviceProvider, takersTrade);
        MuSigProtocol makersProtocol = new MuSigSellerAsMakerProtocol(serviceProvider, makersTrade);
        // The taker's InitTrade first, then the maker's
        when(blockingStub.initTrade(any(PubKeySharesRequest.class))).thenReturn(takersPubKeySharesResponse()
                        .setDepositTxFeeRateRange(bounds(DEPOSIT_RANGE))
                        .setPreparedTxFeeRateRange(bounds(PREPARED_RANGE))
                        .build(),
                makersAnswer(ACCEPTED));
        when(blockingStub.getNonceShares(any(NonceSharesRequest.class)))
                .thenReturn(MuSigMakerSetupPathTest.nonceSharesMessage());
        when(blockingStub.getPartialSignatures(any(PartialSignaturesRequest.class)))
                .thenReturn(partialSignaturesMessage());

        takersProtocol.handle(new MuSigTakeOfferEvent());
        makersProtocol.handle(overTheWire(sentMessage(SetupTradeMessage_A.class)));
        takersProtocol.handle(overTheWire(sentMessage(SetupTradeMessage_B.class)));

        assertThat(makersTrade.getTradeState()).isEqualTo(MuSigTradeState.MAKER_INITIALIZED_TRADE_AND_CREATED_NONCE_SHARES);
        assertThat(takersTrade.getTradeState())
                .isEqualTo(MuSigTradeState.TAKER_CREATED_NONCE_SHARES_AND_PARTIAL_SIGNATURES);
        assertThat(makersTrade.getAgreedFeeRates()).contains(ACCEPTED);
        assertThat(takersTrade.getAgreedFeeRates()).isEqualTo(makersTrade.getAgreedFeeRates());
        ArgumentCaptor<PubKeySharesRequest> initTrade = ArgumentCaptor.forClass(PubKeySharesRequest.class);
        verify(blockingStub, times(2)).initTrade(initTrade.capture());
        assertThat(initTrade.getAllValues().get(1).getFeeRateNegotiation().getPeersPreparedTxFeeRateRange())
                .isEqualTo(bounds(PREPARED_RANGE));
        ArgumentCaptor<NonceSharesRequest> nonceShares = ArgumentCaptor.forClass(NonceSharesRequest.class);
        verify(blockingStub, times(2)).getNonceShares(nonceShares.capture());
        for (NonceSharesRequest request : nonceShares.getAllValues()) {
            assertThat(request.getDepositTxFeeRate()).isEqualTo(ACCEPTED.depositTxFeeRate());
            assertThat(request.getPreparedTxFeeRate()).isEqualTo(ACCEPTED.preparedTxFeeRate());
        }
    }

    @SuppressWarnings("unchecked")
    private static <T extends TradeMessage> T overTheWire(T message) throws Exception {
        return (T) TradeMessage.fromProto(message.resolveValueProto(false));
    }

    private void assertFailedAsNotAgreed(MuSigTrade trade) {
        assertThat(trade.getTradeState()).isEqualTo(MuSigTradeState.FAILED);
        assertThat(trade.getTradeProtocolFailure()).isEqualTo(TradeProtocolFailure.FEE_RATE_NOT_AGREED);
        MuSigReportErrorMessage report = sentMessage(MuSigReportErrorMessage.class);
        assertThat(report.getTradeProtocolFailure()).isEqualTo(TradeProtocolFailure.FEE_RATE_NOT_AGREED);
    }

    private <T extends EnvelopePayloadMessage> T sentMessage(Class<T> type) {
        ArgumentCaptor<EnvelopePayloadMessage> messages = ArgumentCaptor.forClass(EnvelopePayloadMessage.class);
        verify(networkService, atLeastOnce()).confidentialSend(messages.capture(), any(), any());
        List<T> ofType = messages.getAllValues().stream().filter(type::isInstance).map(type::cast).toList();
        assertThat(ofType).hasSize(1);
        return ofType.get(0);
    }

    private NonceSharesRequest capturedNonceSharesRequest() {
        ArgumentCaptor<NonceSharesRequest> request = ArgumentCaptor.forClass(NonceSharesRequest.class);
        verify(blockingStub).getNonceShares(request.capture());
        return request.getValue();
    }

    private SetupTradeMessage_A messageA(MuSigTrade trade, Optional<Range> deposit, Optional<Range> prepared)
            throws Exception {
        return new SetupTradeMessage_A("message-a",
                trade.getId(),
                MuSigProtocol.VERSION,
                takerNetworkId,
                makerNetworkId,
                trade.getContract(),
                contractService.signContract(trade.getContract(), takerKeyPair),
                PubKeyShares.from(bisq.trade.mu_sig.messages.grpc.PubKeySharesResponse.fromProto(
                        takersPubKeySharesResponse().build())),
                deposit,
                prepared);
    }

    private SetupTradeMessage_B messageB(MuSigTrade trade, Optional<Long> deposit, Optional<Long> prepared)
            throws Exception {
        return new SetupTradeMessage_B("message-b",
                trade.getId(),
                MuSigProtocol.VERSION,
                makerNetworkId,
                takerNetworkId,
                trade.getContract(),
                contractService.signContract(trade.getContract(), makerKeyPair),
                PubKeyShares.from(bisq.trade.mu_sig.messages.grpc.PubKeySharesResponse.fromProto(
                        MuSigMakerSetupPathTest.makersPubKeySharesResponse())),
                NonceShares.from(bisq.trade.mu_sig.messages.grpc.NonceSharesMessage.fromProto(
                        MuSigMakerSetupPathTest.nonceSharesMessage())),
                deposit,
                prepared);
    }

    private static PubKeySharesResponse makersAnswer(Rates rates) {
        return MuSigMakerSetupPathTest.makersPubKeySharesResponse().toBuilder()
                .setDepositTxFeeRate(rates.depositTxFeeRate())
                .setPreparedTxFeeRate(rates.preparedTxFeeRate())
                .build();
    }

    // Other keys than the maker's of the fixture, so that a mix-up of own and peer material shows
    private static PubKeySharesResponse.Builder takersPubKeySharesResponse() {
        return PubKeySharesResponse.newBuilder()
                .setBuyerOutputPubKeyShare(ByteString.copyFrom(MuSigTestKeys.point()))
                .setSellerOutputPubKeyShare(ByteString.copyFrom(MuSigTestKeys.point()))
                .setMultisigScriptKey(ByteString.copyFrom(MuSigTestKeys.xOnlyKey()))
                .setCurrentBlockHeight(840_000);
    }

    private static FeeRateBounds bounds(Range range) {
        return FeeRateBounds.newBuilder().setMinSatPerKwu(range.min()).setMaxSatPerKwu(range.max()).build();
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

    private MuSigTrade createMakersTrade() throws Exception {
        return createTrade(false, MuSigTradeState.INIT);
    }

    // The taker buys. From TAKER_INITIALIZED_TRADE on it holds its contract signature and its daemon's answer with the
    // ranges it sent in message A
    private MuSigTrade createTakersTrade(MuSigTradeState state) throws Exception {
        return createTrade(true, state);
    }

    private MuSigTrade createTrade(boolean isTaker, MuSigTradeState state) throws Exception {
        return createTrade(isTaker, state, createContract());
    }

    private MuSigContract createContract() {
        PaymentMethod<?> paymentMethod = FiatPaymentMethod.fromPaymentRail(FiatPaymentRail.NATIONAL_BANK);
        Market market = new Market("BTC", "EUR", "Bitcoin", "Euro");
        MarketPriceSpec priceSpec = new MarketPriceSpec();
        MuSigOffer offer = new MuSigOffer("fee-rate-agreement-offer",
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
        return new MuSigContract(System.currentTimeMillis(),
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
    }

    private MuSigTrade createTrade(boolean isTaker, MuSigTradeState state, MuSigContract contract) throws Exception {
        MuSigOffer offer = contract.getOffer();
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
        if (state == MuSigTradeState.TAKER_INITIALIZED_TRADE) {
            created.getMyself().setMyPubKeySharesResponse(bisq.trade.mu_sig.messages.grpc.PubKeySharesResponse
                    .fromProto(takersPubKeySharesResponse()
                            .setDepositTxFeeRateRange(bounds(DEPOSIT_RANGE))
                            .setPreparedTxFeeRateRange(bounds(PREPARED_RANGE))
                            .build()));
        }
        MuSigTrade trade = MuSigTrade.fromProto(created.toProto(false).toBuilder().setState(state.name()).build());
        trade.setProtocolVersion(MuSigProtocol.VERSION);
        trade.setBurningmanSnapshot(MuSigTestTrades.SNAPSHOT);
        if (state == MuSigTradeState.TAKER_INITIALIZED_TRADE) {
            trade.getMyself().getContractSignatureData().set(contractService.signContract(contract, takerKeyPair));
        }
        return trade;
    }

    private static NetworkId createNetworkId(KeyPair keyPair, int port, String keyId) {
        AddressByTransportTypeMap addresses = new AddressByTransportTypeMap(Map.of(
                TransportType.CLEAR, new ClearnetAddress("127.0.0.1", port)));
        return new NetworkId(addresses, new PubKey(keyPair.getPublic(), keyId));
    }
}

/*
 * This file is part of Bisq.
 *
 * Bisq is free software: you can redistribute it and/or modify it
 * under the terms of the GNU Affero General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or (at
 * your option) any later version.
 *
 * Bisq is distributed in the hope that it will be useful, but WITHOUT
 * ANY WARRANTY; without even the implied warranty of MERCHANTABILITY
 * or FITNESS FOR A PARTICULAR PURPOSE. See the GNU Affero General Public
 * License for more details.
 *
 * You should have received a copy of the GNU Affero General Public License
 * along with Bisq. If not, see <http://www.gnu.org/licenses/>.
 */

package bisq.trade.mu_sig;

import bisq.account.AccountService;
import bisq.account.accounts.Account;
import bisq.account.accounts.AccountPayload;
import bisq.account.accounts.crypto.MoneroAccountPayload;
import bisq.account.payment_method.PaymentMethod;
import bisq.account.payment_method.PaymentMethodSpecUtil;
import bisq.account.payment_method.fiat.FiatPaymentMethod;
import bisq.account.payment_method.fiat.FiatPaymentRail;
import bisq.bonded_roles.BondedRolesService;
import bisq.bonded_roles.market_price.MarketPrice;
import bisq.bonded_roles.market_price.MarketPriceProviderInfo;
import bisq.bonded_roles.market_price.MarketPriceService;
import bisq.bonded_roles.release.AppType;
import bisq.bonded_roles.security_manager.alert.AlertService;
import bisq.bonded_roles.security_manager.alert.AlertType;
import bisq.bonded_roles.security_manager.alert.AuthorizedAlertData;
import bisq.burningman.BurningmanService;
import bisq.burningman.mu_sig.MuSigBurningmanSnapshotService;
import bisq.chat.ChatService;
import bisq.chat.mu_sig.open_trades.MuSigOpenTradeChannelService;
import bisq.common.application.ApplicationVersion;
import bisq.common.bitcoin.BitcoinNetwork;
import bisq.common.data.ByteArray;
import bisq.common.fsm.Event;
import bisq.common.market.Market;
import bisq.common.monetary.Coin;
import bisq.common.monetary.Fiat;
import bisq.common.monetary.PriceQuote;
import bisq.common.network.AddressByTransportTypeMap;
import bisq.common.network.ClearnetAddress;
import bisq.common.network.TransportType;
import bisq.common.observable.Observable;
import bisq.common.observable.collection.ObservableSet;
import bisq.common.proto.UnresolvableProtobufException;
import bisq.contract.mu_sig.MuSigContract;
import bisq.identity.Identity;
import bisq.identity.IdentityService;
import bisq.network.NetworkService;
import bisq.network.SendMessageResult;
import bisq.network.identity.NetworkId;
import bisq.network.p2p.message.EnvelopePayloadMessage;
import bisq.offer.Direction;
import bisq.offer.OfferService;
import bisq.offer.amount.spec.BaseSideFixedAmountSpec;
import bisq.offer.mu_sig.MuSigOffer;
import bisq.offer.mu_sig.MuSigOfferPolicyException;
import bisq.offer.mu_sig.MuSigTakerFunding;
import bisq.offer.mu_sig.MyMuSigOffersService;
import bisq.offer.options.AccountOption;
import bisq.offer.options.CollateralOption;
import bisq.offer.options.OfferOption;
import bisq.offer.options.OfferOptionUtil;
import bisq.offer.price.spec.MarketPriceSpec;
import bisq.persistence.Persistence;
import bisq.persistence.PersistenceService;
import bisq.security.keys.I2PKeyGeneration;
import bisq.security.keys.KeyBundle;
import bisq.security.keys.KeyGeneration;
import bisq.security.keys.PubKey;
import bisq.security.keys.TorKeyGeneration;
import bisq.security.pow.ProofOfWork;
import bisq.settings.SettingsService;
import bisq.trade.LockWaits;
import bisq.trade.ServiceProvider;
import bisq.trade.exceptions.TradeProtocolException;
import bisq.trade.exceptions.TradeProtocolFailure;
import bisq.trade.mu_sig.events.seller.PaymentReceiptConfirmedEvent;
import bisq.trade.mu_sig.messages.network.MuSigCustomPayoutPsbtMessage;
import bisq.trade.mu_sig.messages.network.MuSigReportErrorMessage;
import bisq.trade.mu_sig.messages.network.PaymentInitiatedMessage_E;
import bisq.trade.mu_sig.messages.network.SetupTradeMessage_A;
import bisq.trade.mu_sig.messages.network.handler.maker.MuSigTakeOfferRequestValidator;
import bisq.trade.mu_sig.protocol.MuSigProtocol;
import bisq.trade.mu_sig.protocol.MuSigStepFailurePolicy;
import bisq.trade.mu_sig.protocol.MuSigTradeState;
import bisq.trade.protobuf.MusigGrpc;
import bisq.user.UserService;
import bisq.user.banned.BannedUserService;
import bisq.user.identity.UserIdentity;
import bisq.user.identity.UserIdentityService;
import bisq.trade.TradeRestrictedException;
import bisq.user.profile.UserProfile;
import bisq.user.profile.UserProfileService;
import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.classic.spi.ThrowableProxyUtil;
import ch.qos.logback.core.read.ListAppender;
import io.grpc.Grpc;
import io.grpc.InsecureServerCredentials;
import io.grpc.Server;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.MockedStatic;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.lang.management.ManagementFactory;
import java.lang.management.ThreadInfo;
import java.security.KeyPair;
import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

import static bisq.trade.StoreWriteWaits.awaitNoWritePending;
import static bisq.trade.TestLogs.loggedEvents;
import static java.util.concurrent.TimeUnit.SECONDS;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Rule 1 of docs/specifications/trade/pending-trade-messages.md for MuSig: a trade message which the node receives
 * while it creates the protocol of its trade reaches the protocol.
 * <p>
 * On the maker's node, the take offer request creates the protocol, and the protocol then handles the request and
 * processes the pending messages. Handling a real request needs the MuSig daemon, so most of these tests create the
 * protocol of a stored trade with {@code initialize()} and then pass a first message of the peer to the protocol. This
 * is the same handoff: the creation of the protocol, followed by the first message which the protocol handles. One test
 * passes a take offer request through the path of the service. The handler of the request fails in that test, because
 * the test provides neither the services for its verification nor the daemon. The node must still pass the pending
 * messages to the protocol after the request.
 */
class MuSigTradeServicePendingMessageHandoffTest {
    private static final String MESSAGE_THREAD = "peer-message";
    // A bound for a write of the client which waits for its write interval of one second
    private static final long WRITE_WAIT_MS = 10_000;
    private static final String PROTOCOL_THREAD = "protocol-creation";
    private static final Market MARKET = new Market("BTC", "EUR", "Bitcoin", "Euro");
    private static final FiatPaymentMethod PAYMENT_METHOD =
            FiatPaymentMethod.fromPaymentRail(FiatPaymentRail.NATIONAL_BANK);

    private Server server;
    private ServiceProvider serviceProvider;
    private NetworkService networkService;
    private UserService userService;
    private IdentityService identityService;
    private NetworkId peerNetworkId;
    private NetworkId myNetworkId;
    private Identity identity;
    private MuSigTrade trade;
    private MuSigTradeService service;
    private Persistence<MuSigTradeStore> persistence;
    private ObservableSet<AuthorizedAlertData> alerts;
    private UserProfileService userProfileService;

    @BeforeEach
    void setUp() throws Exception {
        server = Grpc.newServerBuilderForPort(0, InsecureServerCredentials.create())
                .addService(TestMusigdCookie.daemon())
                .addService(new MusigGrpc.MusigImplBase() {
                })
                .build()
                .start();

        networkService = mock(NetworkService.class);
        when(networkService.getConfidentialMessageServices()).thenReturn(Set.of());
        when(networkService.confidentialSend(any(), any(), any()))
                .thenReturn(CompletableFuture.completedFuture(new SendMessageResult()));

        MuSigOpenTradeChannelService channelService = mock(MuSigOpenTradeChannelService.class);
        when(channelService.getChannels()).thenReturn(new ObservableSet<>());
        when(channelService.findChannelByTradeId(anyString())).thenReturn(Optional.empty());
        ChatService chatService = mock(ChatService.class);
        when(chatService.getMuSigOpenTradeChannelService()).thenReturn(channelService);

        userService = mock(UserService.class);
        BannedUserService bannedUserService = mock(BannedUserService.class);
        when(bannedUserService.getBannedUserProfileDataSet()).thenReturn(new ObservableSet<>());
        when(userService.getBannedUserService()).thenReturn(bannedUserService);
        userProfileService = mock(UserProfileService.class);
        when(userService.getUserProfileService()).thenReturn(userProfileService);

        BondedRolesService bondedRolesService = mock(BondedRolesService.class);
        AlertService alertService = mock(AlertService.class);
        alerts = new ObservableSet<>();
        when(alertService.getAuthorizedAlertDataSet()).thenReturn(alerts);
        when(bondedRolesService.getAlertService()).thenReturn(alertService);

        SettingsService settingsService = mock(SettingsService.class);
        when(settingsService.getNumDaysAfterRedactingTradeData()).thenReturn(new Observable<>(90));

        @SuppressWarnings("unchecked")
        Persistence<MuSigTradeStore> mockedPersistence = mock(Persistence.class);
        persistence = mockedPersistence;
        when(persistence.persistAsync(any())).thenReturn(CompletableFuture.completedFuture(null));
        when(persistence.deleteBackups()).thenReturn(CompletableFuture.completedFuture(null));
        PersistenceService persistenceService = mock(PersistenceService.class);
        when(persistenceService.getOrCreatePersistence(any(), any(), any(MuSigTradeStore.class)))
                .thenReturn(persistence);

        serviceProvider = mock(ServiceProvider.class);
        when(serviceProvider.getNetworkService()).thenReturn(networkService);
        when(serviceProvider.getChatService()).thenReturn(chatService);
        when(serviceProvider.getUserService()).thenReturn(userService);
        when(serviceProvider.getBondedRolesService()).thenReturn(bondedRolesService);
        when(serviceProvider.getSettingsService()).thenReturn(settingsService);
        when(serviceProvider.getPersistenceService()).thenReturn(persistenceService);
        // The service reads it in its constructor
        identityService = mock(IdentityService.class);
        when(serviceProvider.getIdentityService()).thenReturn(identityService);

        myNetworkId = createNetworkId("my-key", 9997);
        peerNetworkId = createNetworkId("peer-key", 9998);
        identity = new Identity("my-identity", myNetworkId,
                new KeyBundle("my-key-bundle", KeyGeneration.generateDefaultEcKeyPair(),
                        TorKeyGeneration.generateKeyPair(),
                        I2PKeyGeneration.generateKeyPair()));
        trade = createStoredSellerAsMakerTrade();
        service = spy(new MuSigTradeService(new MuSigTradeService.Config(TestMusigdCookie.forPort(server.getPort())),
                serviceProvider, AppType.DESKTOP));
        // As the application passes a synced wallet (BI-24); the service holds the trades without it
        service.onWalletSyncedChanged(true, true);
        when(serviceProvider.getMuSigTradeService()).thenReturn(service);
        service.getPersistableStore().addTrade(trade);
        // MuSigService allows new trades while MuSig is available; the service starts without them.
        service.setNewTradesAllowed(true);
    }

    @AfterEach
    void tearDown() throws Exception {
        service.shutdown().get(5, SECONDS);
        server.shutdownNow();
        server.awaitTermination(5, SECONDS);
    }

    // Before the fix, the error report stayed pending, and the trade did not learn that the peer failed it
    @Test
    void errorReportWhichFindsNoProtocolWhileTheProtocolIsCreatedReachesTheProtocol() throws Exception {
        MuSigReportErrorMessage report = reportErrorMessage();
        CountDownLatch lookupFoundNoProtocol = new CountDownLatch(1);
        CountDownLatch continueMessageThread = new CountDownLatch(1);
        AtomicBoolean paused = new AtomicBoolean();
        doAnswer(invocation -> {
            Object protocol = invocation.callRealMethod();
            if (MESSAGE_THREAD.equals(Thread.currentThread().getName()) &&
                    ((Optional<?>) protocol).isEmpty() &&
                    paused.compareAndSet(false, true)) {
                lookupFoundNoProtocol.countDown();
                assertThat(continueMessageThread.await(10, SECONDS)).isTrue();
            }
            return protocol;
        }).when(service).findProtocol(trade.getId());

        // The message thread finds no protocol and stops right after the lookup. The message is not pending yet.
        TestThread messageThread = new TestThread(MESSAGE_THREAD, () -> service.onMessage(report));
        assertThat(lookupFoundNoProtocol.await(10, SECONDS)).isTrue();
        assertThat(service.getPendingTradeMessages().isEmpty()).isTrue();

        // The other thread creates the protocol, which then handles a first message and processes the pending messages.
        // The thread finishes only when the executor has no task left, so without the fix the error report becomes
        // pending only after the task of the first message has looked at the pending messages.
        TestThread protocolThread = new TestThread(PROTOCOL_THREAD, () -> {
            service.initialize().join();
            service.onMessage(paymentInitiatedMessage("first-message"));
            awaitIdleExecutor();
        });
        awaitFinishedOrWaitingFor(protocolThread.thread, messageThread.thread);
        // A protocol thread which waits for the lock of the message thread must wait before it registers the
        // protocol. Otherwise the registration is not one step with the decision of the message thread.
        if (protocolThread.thread.isAlive()) {
            assertThat(service.findProtocol(trade.getId()))
                    .as("the protocol thread waits before it registers the protocol")
                    .isEmpty();
        }
        continueMessageThread.countDown();

        messageThread.join();
        protocolThread.join();

        assertErrorReportReachesTheProtocol();
    }

    // The order without overlap: the error report is pending when the protocol is created
    @Test
    void errorReportWhichArrivesBeforeTheProtocolExistsReachesTheProtocolAfterItsFirstMessage() throws Exception {
        service.onMessage(reportErrorMessage());
        assertThat(service.getPendingTradeMessages().getMessagesInArrivalOrder()).containsExactly(reportErrorMessage());
        service.initialize().get(5, SECONDS);

        service.onMessage(paymentInitiatedMessage("first-message"));

        assertErrorReportReachesTheProtocol();
    }

    // ADR-0009 R2 through the pending path: a report which arrived before the protocol of a trade with the marker
    // existed is recorded when the protocol takes it, and the trade goes on (expert-test-engineer-r1-13)
    @Test
    void pendingErrorReportOfATradeWithTheMarkerIsRecordedAndTheTradeGoesOn() throws Exception {
        trade.markDepositSigningStarted(1);
        service.onMessage(reportErrorMessage());
        service.initialize().get(5, SECONDS);

        service.onMessage(paymentInitiatedMessage("first-message"));

        long deadline = System.nanoTime() + SECONDS.toNanos(10);
        while ((trade.getPeersErrorMessage() == null || !service.getPendingTradeMessages().isEmpty())
                && System.nanoTime() < deadline) {
            Thread.sleep(5);
        }
        awaitIdleExecutor();
        assertThat(trade.getPeersErrorMessage()).isEqualTo("The peer reported a trade failure");
        assertThat(service.getPendingTradeMessages().isEmpty()).isTrue();
        assertThat(trade.getTradeState()).isEqualTo(MuSigTradeState.MAKER_INITIALIZED_TRADE_AND_CREATED_NONCE_SHARES);
    }

    // Each pending message reaches the protocol once. Two messages which the peer sent before the protocol existed are
    // pending. The first message which the protocol handles makes the node pass them to the protocol.
    @Test
    void eachPendingMessageOfTheTradeReachesTheProtocolOnce() throws Exception {
        PaymentInitiatedMessage_E firstPendingMessage = paymentInitiatedMessage("first-pending-message");
        PaymentInitiatedMessage_E secondPendingMessage = paymentInitiatedMessage("second-pending-message");
        service.onMessage(firstPendingMessage);
        service.onMessage(secondPendingMessage);
        service.initialize().get(5, SECONDS);
        awaitIdleExecutor();
        MuSigProtocol protocol = spy(service.findProtocol(trade.getId()).orElseThrow());
        service.getTradeProtocolById().put(trade.getId(), protocol);

        service.onMessage(paymentInitiatedMessage("first-message"));
        awaitIdleExecutor();

        verify(protocol).handle(firstPendingMessage);
        verify(protocol).handle(secondPendingMessage);
        assertThat(service.getPendingTradeMessages().isEmpty()).isTrue();
    }

    // Rule 1 of docs/specifications/trade/trade-message-sender.md: the node checks the sender of a pending message when
    // it passes the message to the protocol. Without the check, anybody who knows the trade ID could end the trade with
    // a report which became pending before the protocol existed.
    @Test
    void pendingMessageOfAThirdPartyIsDroppedWhenItIsPassedToTheProtocol() throws Exception {
        service.onMessage(reportErrorMessage(createNetworkId("third-party-key", 9996)));
        service.initialize().get(5, SECONDS);

        service.onMessage(paymentInitiatedMessage("first-message"));
        awaitIdleExecutor();

        assertThat(trade.getTradeState()).isEqualTo(MuSigTradeState.MAKER_INITIALIZED_TRADE_AND_CREATED_NONCE_SHARES);
        assertThat(service.getPendingTradeMessages().isEmpty())
                .as("the node took the pending message of the third party and dropped it")
                .isTrue();
    }

    // Rule 1 of docs/specifications/trade/pending-trade-messages.md: the node passes a pending message to the protocol
    // after the message which the protocol handled, in the task of that message. A MuSig handler can block on a call
    // of the MuSig daemon, so the protocol must not run on the thread which delivers the message.
    @Test
    void pendingMessageReachesTheProtocolAfterTheHandledMessageInItsTask() throws Exception {
        PaymentInitiatedMessage_E pendingMessage = paymentInitiatedMessage("pending-message");
        service.onMessage(pendingMessage);
        service.initialize().get(5, SECONDS);
        awaitIdleExecutor();
        MuSigProtocol protocol = spy(service.findProtocol(trade.getId()).orElseThrow());
        service.getTradeProtocolById().put(trade.getId(), protocol);
        Map<Event, Thread> threadByEvent = new ConcurrentHashMap<>();
        doAnswer(invocation -> {
            threadByEvent.put(invocation.getArgument(0), Thread.currentThread());
            return invocation.callRealMethod();
        }).when(protocol).handle(any());
        PaymentInitiatedMessage_E handledMessage = paymentInitiatedMessage("handled-message");

        service.onMessage(handledMessage);
        awaitIdleExecutor();

        InOrder inOrder = inOrder(protocol);
        inOrder.verify(protocol).handle(handledMessage);
        inOrder.verify(protocol).handle(pendingMessage);
        assertThat(threadByEvent.get(pendingMessage))
                .as("the pending message reaches the protocol in the task of the handled message")
                .isSameAs(threadByEvent.get(handledMessage))
                .isNotSameAs(Thread.currentThread());
    }

    // Rule 1 of docs/specifications/trade/pending-trade-messages.md: on the maker's node, the take offer request
    // registers the protocol, and the node passes the pending messages of the trade to the protocol right after the
    // request. This is the only path which registers a protocol while messages of its trade can be pending. The
    // validation of the request has its own tests, so the test replaces it. The maker finds its identity, its user
    // identity and the account of the offer, as a real maker does.
    // This covers the take offer request and the queued messages up to the protocol. The maker's daemon path
    // (InitTrade, GetNonceShares) has its own test with MuSig2 fixture material: MuSigMakerSetupPathTest.
    @Test
    void takeOfferRequestPassesThePendingMessagesOfItsTradeToTheProtocol() throws Exception {
        service.initialize().get(5, SECONDS);
        TakeOfferRequestOfNewTrade request = takeOfferRequestOfNewTrade();
        // A message which the peer sent after the request arrives first
        PaymentInitiatedMessage_E pendingMessage = paymentInitiatedMessage("pending-message", request.tradeId());
        service.onMessage(pendingMessage);
        assertThat(service.getPendingTradeMessages().getMessagesInArrivalOrder()).containsExactly(pendingMessage);

        // The service validates the request in the thread which delivers it. A static mock applies only in the thread
        // which created it.
        try (MockedStatic<MuSigTakeOfferRequestValidator> validator =
                     mockStatic(MuSigTakeOfferRequestValidator.class)) {
            validator.when(() -> MuSigTakeOfferRequestValidator.validateOffer(any(), any()))
                    .thenReturn(request.offer());
            validator.when(() -> MuSigTakeOfferRequestValidator.validateBurningmanSnapshot(any(), any()))
                    .thenReturn(MuSigTestTrades.SNAPSHOT);
            service.onMessage(request.message());
        }
        awaitIdleExecutor();

        assertThat(service.findProtocol(request.tradeId())).isPresent();
        assertThat(service.getPendingTradeMessages().isEmpty())
                .as("the node passed the pending message to the protocol after the take offer request")
                .isTrue();
    }

    // ADR-0007 D5, INV-0007-03: a version, snapshot or fee rate range refusal comes before the offer is
    // claimed, so the offer stays takeable for a retry and no trade or protocol exists (fee-rate-agreement.md
    // rule 3 for the ranges).
    @ParameterizedTest
    @EnumSource(value = TradeProtocolFailure.class,
            names = {"PROTOCOL_VERSION_MISMATCH", "BURNINGMAN_SNAPSHOT_NOT_ACCEPTED", "FEE_RATE_NOT_AGREED"})
    void refusedTakeOfferRequestDoesNotClaimTheOffer(TradeProtocolFailure failure) throws Exception {
        service.initialize().get(5, SECONDS);
        MuSigOffer offer = createOffer("refused-take-offer-request", List.of(new CollateralOption(0.25, 0.25)));
        MuSigTrade requestedTrade = createSellerAsMakerTrade(offer, System.currentTimeMillis());
        String tradeId = requestedTrade.getId();
        SetupTradeMessage_A request = mock(SetupTradeMessage_A.class);
        when(request.getTradeId()).thenReturn(tradeId);
        when(request.getSender()).thenReturn(peerNetworkId);
        when(request.getReceiver()).thenReturn(myNetworkId);
        when(request.getContract()).thenReturn(requestedTrade.getContract());
        when(serviceProvider.getOfferService()).thenReturn(mock(OfferService.class, RETURNS_DEEP_STUBS));
        int numTrades = service.getTrades().size();

        try (MockedStatic<MuSigTakeOfferRequestValidator> validator =
                     mockStatic(MuSigTakeOfferRequestValidator.class)) {
            TradeProtocolException refusal = new TradeProtocolException("refused", failure);
            MockedStatic.Verification refusingCheck = switch (failure) {
                case PROTOCOL_VERSION_MISMATCH -> () -> MuSigTakeOfferRequestValidator.validateProtocolVersion(any());
                case BURNINGMAN_SNAPSHOT_NOT_ACCEPTED ->
                        () -> MuSigTakeOfferRequestValidator.validateBurningmanSnapshot(any(), any());
                default -> () -> MuSigTakeOfferRequestValidator.validateFeeRateRanges(any());
            };
            validator.when(refusingCheck).thenThrow(refusal);
            service.onMessage(request);
            awaitIdleExecutor();

            validator.verify(refusingCheck);
            validator.verify(() -> MuSigTakeOfferRequestValidator.validateOffer(any(), any()), never());
        }
        assertThat(service.findProtocol(tradeId)).isEmpty();
        assertThat(service.getTrades()).hasSize(numTrades);
    }

    // ADR-0008 D2, INV-0008-05: amounts whose SwapTx the deposits cannot pay at the prepared fee rate
    // are refused before the take request leaves, before any trade or key exists.
    @Test
    void takerWithACoverageFailureCreatesNoTrade() throws Exception {
        service.initialize().get(5, SECONDS);
        MuSigBurningmanSnapshotService regtestSnapshotService = MuSigTestTrades.regtestSnapshotService();
        when(serviceProvider.getMuSigBurningmanSnapshotService()).thenReturn(regtestSnapshotService);
        MuSigOffer offer = createOffer("coverage-failure-offer", List.of(new CollateralOption(0.25, 0.25)));
        int numTrades = service.getTrades().size();
        // Protocols are keyed by trade id, so the count shows that none was added
        int numProtocols = service.getTradeProtocolById().size();
        AccountPayload<?> accountPayload = mock(AccountPayload.class);
        when(accountPayload.serializeForHash()).thenReturn(new byte[32]);
        // 250 x 226 = 56,500 sat/kwu: the SwapTx fee of 25,086 sats is more than half of the 50,000 sats seller deposit.
        MuSigFeeRateProvider.setOptimalSatPerVByte(226);
        try {
            assertThatThrownBy(() -> service.takerCreatesProtocol(identity,
                    offer,
                    Coin.asBtcFromValue(100_000),
                    Fiat.fromValue(3_500_000, "EUR"),
                    PaymentMethodSpecUtil.createPaymentMethodSpec(PAYMENT_METHOD, MARKET.getQuoteCurrencyCode()),
                    accountPayload,
                    Optional.empty(),
                    Optional.empty(),
                    new MarketPriceSpec(),
                    0))
                    .isInstanceOfSatisfying(MuSigTakeOfferRefusedException.class, e -> assertThat(e.getReason())
                            .isEqualTo(MuSigTakeOfferRefusedException.Reason.TRADE_AMOUNTS_NOT_SUPPORTED));
        } finally {
            MuSigFeeRateProvider.setOptimalSatPerVByte(MuSigFeeRateProvider.DEFAULT_OPTIMAL_SAT_PER_V_BYTE);
        }
        assertThat(service.getTrades()).hasSize(numTrades);
        assertThat(service.getTradeProtocolById()).hasSize(numProtocols);
    }

    // ADR-0007 D4: without a usable oracle burningman list the taker's node refuses the take before any
    // trade, protocol or message exists. Mainnet has no fixture.
    @Test
    void takerWithoutAUsableBurningmanSnapshotCreatesNoTrade() throws Exception {
        service.initialize().get(5, SECONDS);
        BurningmanService burningmanService = mock(BurningmanService.class);
        when(burningmanService.getCurrentlyAuthorizedBurningmanLists()).thenReturn(List.of());
        when(serviceProvider.getMuSigBurningmanSnapshotService())
                .thenReturn(new MuSigBurningmanSnapshotService(burningmanService, BitcoinNetwork.MAINNET));
        MuSigOffer offer = createOffer("no-snapshot-offer", List.of(new CollateralOption(0.25, 0.25)));
        int numTrades = service.getTrades().size();
        // Protocols are keyed by trade id, so the count shows that none was added
        int numProtocols = service.getTradeProtocolById().size();

        assertThatThrownBy(() -> service.takerCreatesProtocol(identity,
                offer,
                Coin.asBtcFromValue(100_000),
                Fiat.fromValue(3_500_000, "EUR"),
                PaymentMethodSpecUtil.createPaymentMethodSpec(PAYMENT_METHOD, MARKET.getQuoteCurrencyCode()),
                mock(AccountPayload.class),
                Optional.empty(),
                Optional.empty(),
                new MarketPriceSpec(),
                0))
                .isInstanceOfSatisfying(MuSigTakeOfferRefusedException.class, e -> assertThat(e.getReason())
                        .isEqualTo(MuSigTakeOfferRefusedException.Reason.NO_BURNINGMAN_SNAPSHOT));
        assertThat(service.getTrades()).hasSize(numTrades);
        assertThat(service.getTradeProtocolById()).hasSize(numProtocols);
    }

    // A maker of a version which the alert restricts drops the take offer request, so the take would time out. The
    // node of the taker refuses it before any trade, protocol or message exists (trade-restrictions.md rule 3)
    @Test
    void takeOfAMakerBelowTheMinimumVersionIsRefusedBeforeAnyTradeExists() throws Exception {
        service.initialize().get(5, SECONDS);
        String requiredVersion = ApplicationVersion.getVersion().toString();
        alerts.add(minVersionForTrading(requiredVersion));
        MuSigOffer offer = offerCreatedByVersion(createOffer("older-maker-offer",
                List.of(new CollateralOption(0.25, 0.25))), "2.1.13");
        when(userProfileService.findUserProfile(offer.getMakersUserProfileId()))
                .thenReturn(Optional.of(userProfile(myNetworkId, "older-maker")));
        int numTrades = service.getTrades().size();
        int numProtocols = service.getTradeProtocolById().size();

        assertThatThrownBy(() -> service.takerCreatesProtocol(identity,
                offer,
                Coin.asBtcFromValue(100_000),
                Fiat.fromValue(3_500_000, "EUR"),
                PaymentMethodSpecUtil.createPaymentMethodSpec(PAYMENT_METHOD, MARKET.getQuoteCurrencyCode()),
                mock(AccountPayload.class),
                Optional.empty(),
                Optional.empty(),
                new MarketPriceSpec(),
                0))
                .isInstanceOfSatisfying(TradeRestrictedException.class, e -> {
                    assertThat(e.getRestriction())
                            .isEqualTo(TradeRestrictedException.Restriction.MAKER_VERSION_BELOW_MIN_REQUIRED);
                    assertThat(e.findMinRequiredVersion()).contains(requiredVersion);
                });
        assertThat(service.getTrades()).hasSize(numTrades);
        assertThat(service.getTradeProtocolById()).hasSize(numProtocols);
        verify(networkService, never()).confidentialSend(any(), any(), any());
    }

    // The offer was created by the required version, so the take passes the version check of the maker and stops only
    // at the next check, the missing burningman snapshot
    @Test
    void takeOfAMakerWhoseOfferHasTheMinimumVersionPassesTheVersionCheck() throws Exception {
        service.initialize().get(5, SECONDS);
        alerts.add(minVersionForTrading(ApplicationVersion.getVersion().toString()));
        BurningmanService burningmanService = mock(BurningmanService.class);
        when(burningmanService.getCurrentlyAuthorizedBurningmanLists()).thenReturn(List.of());
        when(serviceProvider.getMuSigBurningmanSnapshotService())
                .thenReturn(new MuSigBurningmanSnapshotService(burningmanService, BitcoinNetwork.MAINNET));
        MuSigOffer offer = createOffer("current-maker-offer", List.of(new CollateralOption(0.25, 0.25)));
        when(userProfileService.findUserProfile(offer.getMakersUserProfileId()))
                .thenReturn(Optional.of(userProfile(myNetworkId, "updated-maker")));

        assertThatThrownBy(() -> service.takerCreatesProtocol(identity,
                offer,
                Coin.asBtcFromValue(100_000),
                Fiat.fromValue(3_500_000, "EUR"),
                PaymentMethodSpecUtil.createPaymentMethodSpec(PAYMENT_METHOD, MARKET.getQuoteCurrencyCode()),
                mock(AccountPayload.class),
                Optional.empty(),
                Optional.empty(),
                new MarketPriceSpec(),
                0))
                .isInstanceOfSatisfying(MuSigTakeOfferRefusedException.class, e -> assertThat(e.getReason())
                        .isEqualTo(MuSigTakeOfferRefusedException.Reason.NO_BURNINGMAN_SNAPSHOT));
    }

    // BI-24: the service refuses a take from a wallet which has not completed its sync, whoever calls it, before any
    // trade, protocol or message exists
    @Test
    void takeFromAWalletWhichHasNotCompletedItsSyncCreatesNoTrade() throws Exception {
        service.initialize().get(5, SECONDS);
        service.onWalletSyncedChanged(false, true);
        MuSigOffer offer = createOffer("syncing-wallet-take-offer", List.of(new CollateralOption(0.25, 0.25)));
        int numTrades = service.getTrades().size();

        assertThatThrownBy(() -> service.takerCreatesProtocol(identity,
                offer,
                Coin.asBtcFromValue(100_000),
                Fiat.fromValue(3_500_000, "EUR"),
                PaymentMethodSpecUtil.createPaymentMethodSpec(PAYMENT_METHOD, MARKET.getQuoteCurrencyCode()),
                mock(AccountPayload.class),
                Optional.empty(),
                Optional.empty(),
                new MarketPriceSpec(),
                0))
                .isInstanceOfSatisfying(MuSigTakeOfferRefusedException.class, e -> assertThat(e.getReason())
                        .isEqualTo(MuSigTakeOfferRefusedException.Reason.WALLET_NOT_SYNCED));
        assertThat(service.getTrades()).hasSize(numTrades);
        verify(networkService, never()).confidentialSend(any(), any(), any());
    }

    // BT-31: the account payload goes to the maker whole, so an account which carries a Monero private view key is
    // refused before the contract is built and before any trade, protocol or message exists
    @Test
    void takeWithAnAccountWhichCarriesAMoneroPrivateViewKeyCreatesNoTrade() throws Exception {
        service.initialize().get(5, SECONDS);
        MuSigOffer offer = createOffer("private-view-key-take-offer", List.of(new CollateralOption(0.25, 0.25)));
        int numTrades = service.getTrades().size();
        // Protocols are keyed by trade id, so the count shows that none was added
        int numProtocols = service.getTradeProtocolById().size();

        assertThatThrownBy(() -> service.takerCreatesProtocol(identity,
                offer,
                Coin.asBtcFromValue(100_000),
                Fiat.fromValue(3_500_000, "EUR"),
                PaymentMethodSpecUtil.createPaymentMethodSpec(PAYMENT_METHOD, MARKET.getQuoteCurrencyCode()),
                moneroAccountPayloadWithPrivateViewKey(),
                Optional.empty(),
                Optional.empty(),
                new MarketPriceSpec(),
                0))
                .isInstanceOfSatisfying(MuSigTakeOfferRefusedException.class, e -> {
                    assertThat(e.getReason()).isEqualTo(MuSigTakeOfferRefusedException.Reason.ACCOUNT_SECRET_NOT_SHAREABLE);
                    assertThat(String.valueOf(e.getMessage())).doesNotContain("private-view-key");
                });
        assertThat(service.getTrades()).hasSize(numTrades);
        assertThat(service.getTradeProtocolById()).hasSize(numProtocols);
        verify(networkService, never()).confidentialSend(any(), any(), any());
    }

    // ADR-0007 D4, INV-0007-01: an offer is not published while no taker could take it.
    @Test
    void offerPublicationNeedsAUsableBurningmanSnapshot() throws Exception {
        service.initialize().get(5, SECONDS);
        MuSigOffer offer = createOffer("publish-offer", List.of(new CollateralOption(0.25, 0.25)));
        BurningmanService burningmanService = mock(BurningmanService.class);
        when(burningmanService.getCurrentlyAuthorizedBurningmanLists()).thenReturn(List.of());
        when(serviceProvider.getMuSigBurningmanSnapshotService())
                .thenReturn(new MuSigBurningmanSnapshotService(burningmanService, BitcoinNetwork.MAINNET));
        assertThatThrownBy(() -> service.verifyOfferCanBePublished(offer))
                .isInstanceOf(NoUsableBurningmanSnapshotException.class);

        MuSigBurningmanSnapshotService regtestSnapshotService = MuSigTestTrades.regtestSnapshotService();
        when(serviceProvider.getMuSigBurningmanSnapshotService()).thenReturn(regtestSnapshotService);
        assertThatCode(() -> service.verifyOfferCanBePublished(offer)).doesNotThrowAnyException();
    }

    // trade-restrictions.md rule 1d: a restricted node publishes no new offer and activates none, with the reason of
    // the restriction, before the policy and the snapshot checks; the end of the restriction allows it again
    @Test
    void offerPublicationIsRefusedWhileTheNodeIsRestricted() throws Exception {
        service.initialize().get(5, SECONDS);
        MuSigBurningmanSnapshotService regtestSnapshotService = MuSigTestTrades.regtestSnapshotService();
        when(serviceProvider.getMuSigBurningmanSnapshotService()).thenReturn(regtestSnapshotService);
        MuSigOffer offer = createOffer("restricted-offer", List.of(new CollateralOption(0.25, 0.25)));
        // One the phase does not allow: the restriction is named before the policy
        MuSigOffer onePercentOffer = createOffer("restricted-one-percent-offer",
                List.of(new CollateralOption(0.01, 0.01)));
        AuthorizedAlertData halt = haltOfTrading();
        alerts.add(halt);

        assertThatThrownBy(() -> service.verifyOfferCanBePublished(offer))
                .isInstanceOfSatisfying(TradeRestrictedException.class, e -> assertThat(e.getRestriction())
                        .isEqualTo(TradeRestrictedException.Restriction.HALT_TRADING));
        assertThatThrownBy(() -> service.verifyOfferCanBePublished(onePercentOffer))
                .isInstanceOf(TradeRestrictedException.class);

        alerts.remove(halt);
        AuthorizedAlertData minVersion = minVersionForTrading("999.0.0");
        alerts.add(minVersion);

        assertThatThrownBy(() -> service.verifyOfferCanBePublished(offer))
                .isInstanceOfSatisfying(TradeRestrictedException.class, e -> {
                    assertThat(e.getRestriction()).isEqualTo(TradeRestrictedException.Restriction.MIN_VERSION_REQUIRED);
                    assertThat(e.findMinRequiredVersion()).contains("999.0.0");
                });

        alerts.remove(minVersion);
        assertThatCode(() -> service.verifyOfferCanBePublished(offer)).doesNotThrowAnyException();
    }

    // INV-0008-04: the create side refuses an offer the release phase does not allow, also when a
    // usable snapshot exists.
    @Test
    void offerPublicationRefusesAnOfferThePhaseDoesNotAllow() throws Exception {
        service.initialize().get(5, SECONDS);
        MuSigBurningmanSnapshotService regtestSnapshotService = MuSigTestTrades.regtestSnapshotService();
        when(serviceProvider.getMuSigBurningmanSnapshotService()).thenReturn(regtestSnapshotService);
        MuSigOffer onePercentOffer = createOffer("one-percent-offer", List.of(new CollateralOption(0.01, 0.01)));

        assertThatThrownBy(() -> service.verifyOfferCanBePublished(onePercentOffer))
                .isInstanceOf(MuSigOfferPolicyException.class);
    }

    // Rule 2 of docs/specifications/offer/payment-methods.md: a new offer whose payment method does not support the
    // currency of its market is refused before MuSigService adds it to My offers (BT-15).
    @Test
    void offerPublicationRefusesAPaymentMethodWhichDoesNotSupportTheMarket() throws Exception {
        service.initialize().get(5, SECONDS);
        MuSigBurningmanSnapshotService regtestSnapshotService = MuSigTestTrades.regtestSnapshotService();
        when(serviceProvider.getMuSigBurningmanSnapshotService()).thenReturn(regtestSnapshotService);
        Market btcUsd = new Market("BTC", "USD", "Bitcoin", "US Dollar");
        MuSigOffer sepaInUsd = new MuSigOffer("sepa-in-usd-offer", myNetworkId, Direction.SELL, btcUsd,
                new BaseSideFixedAmountSpec(100_000), new MarketPriceSpec(),
                List.of(FiatPaymentMethod.fromPaymentRail(FiatPaymentRail.SEPA)),
                List.of(new CollateralOption(0.25, 0.25)), MuSigProtocol.VERSION);
        MuSigOffer zelleInUsd = new MuSigOffer("zelle-in-usd-offer", myNetworkId, Direction.SELL, btcUsd,
                new BaseSideFixedAmountSpec(100_000), new MarketPriceSpec(),
                List.of(FiatPaymentMethod.fromPaymentRail(FiatPaymentRail.ZELLE)),
                List.of(new CollateralOption(0.25, 0.25)), MuSigProtocol.VERSION);

        assertThatThrownBy(() -> service.verifyOfferCanBePublished(sepaInUsd))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("quote side");
        assertThatCode(() -> service.verifyOfferCanBePublished(zelleInUsd)).doesNotThrowAnyException();
    }

    // INV-0008-14 (taker part): the taker refuses an offer of another trade protocol version before any trade exists.
    @Test
    void takerRefusesAnOfferOfAnotherProtocolVersion() throws Exception {
        service.initialize().get(5, SECONDS);
        MuSigBurningmanSnapshotService regtestSnapshotService = MuSigTestTrades.regtestSnapshotService();
        when(serviceProvider.getMuSigBurningmanSnapshotService()).thenReturn(regtestSnapshotService);
        MuSigOffer offer = new MuSigOffer("other-version-offer", myNetworkId, Direction.SELL, MARKET,
                new BaseSideFixedAmountSpec(100_000), new MarketPriceSpec(), List.of(PAYMENT_METHOD),
                List.of(new CollateralOption(0.25, 0.25)), "1.0.0");
        int numTrades = service.getTrades().size();

        assertThatThrownBy(() -> service.takerCreatesProtocol(identity,
                offer,
                Coin.asBtcFromValue(100_000),
                Fiat.fromValue(3_500_000, "EUR"),
                PaymentMethodSpecUtil.createPaymentMethodSpec(PAYMENT_METHOD, MARKET.getQuoteCurrencyCode()),
                mock(AccountPayload.class),
                Optional.empty(),
                Optional.empty(),
                new MarketPriceSpec(),
                0))
                .isInstanceOfSatisfying(MuSigTakeOfferRefusedException.class, e -> assertThat(e.getReason())
                        .isEqualTo(MuSigTakeOfferRefusedException.Reason.PROTOCOL_VERSION_NOT_SUPPORTED));
        assertThat(service.getTrades()).hasSize(numTrades);
    }

    /* --------------------------------------------------------------------- */
    // Wind-down (ADR-0008 D6, INV-0008-13 trade part)
    /* --------------------------------------------------------------------- */

    @Test
    void newTradesAreRefusedUntilMuSigServiceAllowsThem() throws Exception {
        // The shared service is initialized for the tear down only
        service.initialize().get(5, SECONDS);
        MuSigTradeService freshService = new MuSigTradeService(new MuSigTradeService.Config(TestMusigdCookie.forPort(server.getPort())),
                serviceProvider, AppType.DESKTOP);
        assertThat(freshService.isNewTradesAllowed()).isFalse();
        MuSigOffer offer = createOffer("fresh-service-offer", List.of(new CollateralOption(0.25, 0.25)));
        assertThatThrownBy(() -> freshService.verifyOfferCanBePublished(offer))
                .isInstanceOf(MuSigNewTradesNotAllowedException.class);
    }

    @Test
    void windDownRefusesANewTakeAndAnOfferPublicationWithoutCreatingATrade() throws Exception {
        service.initialize().get(5, SECONDS);
        MuSigBurningmanSnapshotService regtestSnapshotService = MuSigTestTrades.regtestSnapshotService();
        when(serviceProvider.getMuSigBurningmanSnapshotService()).thenReturn(regtestSnapshotService);
        MuSigOffer offer = createOffer("wind-down-offer", List.of(new CollateralOption(0.25, 0.25)));
        int numTrades = service.getTrades().size();
        service.setNewTradesAllowed(false);

        assertThatThrownBy(() -> service.verifyOfferCanBePublished(offer))
                .isInstanceOf(MuSigNewTradesNotAllowedException.class);
        assertThatThrownBy(() -> service.takerCreatesProtocol(identity,
                offer,
                Coin.asBtcFromValue(100_000),
                Fiat.fromValue(3_500_000, "EUR"),
                PaymentMethodSpecUtil.createPaymentMethodSpec(PAYMENT_METHOD, MARKET.getQuoteCurrencyCode()),
                mock(AccountPayload.class),
                Optional.empty(),
                Optional.empty(),
                new MarketPriceSpec(),
                0))
                .isInstanceOf(MuSigNewTradesNotAllowedException.class);
        assertThat(service.getTrades()).hasSize(numTrades);

        service.setNewTradesAllowed(true);
        assertThatCode(() -> service.verifyOfferCanBePublished(offer)).doesNotThrowAnyException();
    }

    @Test
    void windDownRefusesATakeOfferRequestBeforeAnyValidationOrClaim() throws Exception {
        service.initialize().get(5, SECONDS);
        MuSigOffer offer = createOffer("wind-down-take-request", List.of(new CollateralOption(0.25, 0.25)));
        MuSigTrade requestedTrade = createSellerAsMakerTrade(offer, System.currentTimeMillis());
        String tradeId = requestedTrade.getId();
        SetupTradeMessage_A request = mock(SetupTradeMessage_A.class);
        when(request.getTradeId()).thenReturn(tradeId);
        when(request.getSender()).thenReturn(peerNetworkId);
        when(request.getReceiver()).thenReturn(myNetworkId);
        when(request.getContract()).thenReturn(requestedTrade.getContract());
        int numTrades = service.getTrades().size();
        service.setNewTradesAllowed(false);

        try (MockedStatic<MuSigTakeOfferRequestValidator> validator =
                     mockStatic(MuSigTakeOfferRequestValidator.class)) {
            service.onMessage(request);
            awaitIdleExecutor();
            validator.verify(() -> MuSigTakeOfferRequestValidator.validateProtocolVersion(any()), never());
            validator.verify(() -> MuSigTakeOfferRequestValidator.validateOffer(any(), any()), never());
        }
        assertThat(service.findProtocol(tradeId)).isEmpty();
        assertThat(service.getTrades()).hasSize(numTrades);
    }

    // BT-09: a late copy of the take request of a closed trade finds the kept trade ID and creates no second trade
    @Test
    void lateCopyOfTheTakeOfferRequestOfAClosedTradeCreatesNoTrade() throws Exception {
        service.initialize().get(5, SECONDS);
        SetupTradeMessage_A request = mock(SetupTradeMessage_A.class);
        when(request.getTradeId()).thenReturn(trade.getId());
        when(request.getSender()).thenReturn(peerNetworkId);
        when(request.getReceiver()).thenReturn(myNetworkId);
        when(request.getContract()).thenReturn(trade.getContract());
        service.removeTrade(trade);
        assertThat(service.findOpenTrade(trade.getId())).isEmpty();

        try (MockedStatic<MuSigTakeOfferRequestValidator> validator =
                     mockStatic(MuSigTakeOfferRequestValidator.class)) {
            service.onMessage(request);
            awaitIdleExecutor();
            validator.verify(() -> MuSigTakeOfferRequestValidator.validateProtocolVersion(any()), never());
        }
        assertThat(service.wasTradeIdUsed(trade.getId())).isTrue();
        assertThat(service.findProtocol(trade.getId())).isEmpty();
        assertThat(service.getTrades()).isEmpty();
        verify(serviceProvider.getNetworkService(), never())
                .confidentialSend(any(MuSigReportErrorMessage.class), any(), any());
    }

    // BT-08: a take request whose task cannot run now creates no trade, so that no trade stays in INIT without its
    // request being handled
    @Test
    void takeOfferRequestWhichCannotRunNowCreatesNoTrade() throws Exception {
        service.initialize().get(5, SECONDS);
        MuSigOffer offer = createOffer("busy-executor-take-request", List.of(new CollateralOption(0.25, 0.25)));
        MuSigTrade requestedTrade = createSellerAsMakerTrade(offer, System.currentTimeMillis());
        String tradeId = requestedTrade.getId();
        SetupTradeMessage_A request = mock(SetupTradeMessage_A.class);
        when(request.getTradeId()).thenReturn(tradeId);
        when(request.getSender()).thenReturn(peerNetworkId);
        when(request.getReceiver()).thenReturn(myNetworkId);
        when(request.getContract()).thenReturn(requestedTrade.getContract());
        int numTrades = service.getTrades().size();
        service.getExecutor().shutdown();

        try (MockedStatic<MuSigTakeOfferRequestValidator> validator =
                     mockStatic(MuSigTakeOfferRequestValidator.class)) {
            service.onMessage(request);
            validator.verify(() -> MuSigTakeOfferRequestValidator.validateProtocolVersion(any()), never());
        }
        assertThat(service.findProtocol(tradeId)).isEmpty();
        assertThat(service.getTrades()).hasSize(numTrades);
        assertThat(service.wasTradeIdUsed(tradeId)).isFalse();
    }

    // BI-24: the maker would fund the DepositTx from a wallet which may still count a spent coin
    @Test
    void takeOfferRequestWhileTheWalletSyncsIsRejectedWithoutATrade() throws Exception {
        service.initialize().get(5, SECONDS);
        TakeOfferRequestOfNewTrade request = takeOfferRequestOfNewTrade();
        int numTrades = service.getTrades().size();
        service.onWalletSyncedChanged(false, true);

        try (MockedStatic<MuSigTakeOfferRequestValidator> validator =
                     mockStatic(MuSigTakeOfferRequestValidator.class)) {
            service.onMessage(request.message());
            validator.verify(() -> MuSigTakeOfferRequestValidator.validateIdentity(any(), any()));
            validator.verify(() -> MuSigTakeOfferRequestValidator.validateTakerProfileKnown(any(), any()));
            validator.verify(() -> MuSigTakeOfferRequestValidator.validateOffer(any(), any()), never());
        }
        assertThat(service.findProtocol(request.tradeId())).isEmpty();
        assertThat(service.getTrades()).hasSize(numTrades);
        assertThat(service.wasTradeIdUsed(request.tradeId())).isFalse();
        // The taker's trade ends with the answer, so it can take the offer again after the sync
        ArgumentCaptor<MuSigReportErrorMessage> report = ArgumentCaptor.forClass(MuSigReportErrorMessage.class);
        verify(networkService).confidentialSend(report.capture(), any(), any());
        assertThat(report.getValue().getTradeId()).isEqualTo(request.tradeId());
        assertThat(report.getValue().getTradeProtocolFailure()).isEqualTo(TradeProtocolFailure.OFFER_NOT_AVAILABLE);
    }

    // BT-31: the maker's account payload goes to the taker whole. An offer backed by an account which carries a Monero
    // private view key is refused before a trade exists. The taker gets the generic answer; only the maker's log names
    // the cause.
    @Test
    void takeOfferRequestForAMakerAccountWhichCarriesAMoneroPrivateViewKeyIsRejectedWithoutATrade() throws Exception {
        service.initialize().get(5, SECONDS);
        TakeOfferRequestOfNewTrade request = takeOfferRequestOfNewTrade();
        stubTheMakerOfTheOffer("my-account", moneroAccountPayloadWithPrivateViewKey());
        int numTrades = service.getTrades().size();

        // Every logger: no log line may carry the key, and the service's line names the cause
        Logger rootLogger = (Logger) LoggerFactory.getLogger(Logger.ROOT_LOGGER_NAME);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        rootLogger.addAppender(appender);
        try {
            try (MockedStatic<MuSigTakeOfferRequestValidator> validator =
                         mockStatic(MuSigTakeOfferRequestValidator.class)) {
                validator.when(() -> MuSigTakeOfferRequestValidator.validateOffer(any(), any()))
                        .thenReturn(request.offer());
                validator.when(() -> MuSigTakeOfferRequestValidator.validateBurningmanSnapshot(any(), any()))
                        .thenReturn(MuSigTestTrades.SNAPSHOT);
                service.onMessage(request.message());
            }
            awaitIdleExecutor();
        } finally {
            rootLogger.detachAppender(appender);
        }

        assertThat(service.findProtocol(request.tradeId())).isEmpty();
        assertThat(service.getTrades()).hasSize(numTrades);
        assertThat(service.wasTradeIdUsed(request.tradeId())).isFalse();
        assertThat(service.findSetupAdmissionDate(request.tradeId())).isEmpty();
        ArgumentCaptor<MuSigReportErrorMessage> report = ArgumentCaptor.forClass(MuSigReportErrorMessage.class);
        verify(networkService).confidentialSend(report.capture(), any(), any());
        assertThat(report.getValue().getTradeId()).isEqualTo(request.tradeId());
        assertThat(report.getValue().getTradeProtocolFailure()).isEqualTo(TradeProtocolFailure.OFFER_NOT_AVAILABLE);
        assertThat(report.getValue().getErrorMessage()).isEqualTo("The maker can no longer take this offer.");
        List<ILoggingEvent> events = loggedEvents(appender);
        assertThat(events).anySatisfy(event -> {
            assertThat(event.getLoggerName()).isEqualTo(MuSigTradeService.class.getName());
            assertThat(event.getFormattedMessage()).contains("carries a secret which must not go to the peer");
        });
        // Neither the message nor an attached exception, with its causes
        assertThat(events).noneMatch(event -> event.getFormattedMessage().contains("private-view-key"));
        assertThat(events).noneMatch(event -> event.getThrowableProxy() != null
                && ThrowableProxyUtil.asString(event.getThrowableProxy()).contains("private-view-key"));
    }

    // BI-24: the sync is checked after the identity, so a sender which is not the taker of the signed contract gets the
    // rejection of its identity and does not learn that the maker's wallet syncs
    @Test
    void takeOfferRequestOfAnotherSenderWhileTheWalletSyncsGetsTheIdentityRejection() throws Exception {
        service.initialize().get(5, SECONDS);
        TakeOfferRequestOfNewTrade request = takeOfferRequestOfNewTrade();
        service.onWalletSyncedChanged(false, true);

        try (MockedStatic<MuSigTakeOfferRequestValidator> validator =
                     mockStatic(MuSigTakeOfferRequestValidator.class)) {
            validator.when(() -> MuSigTakeOfferRequestValidator.validateIdentity(any(), any()))
                    .thenThrow(new TradeProtocolException("identity rejected", TradeProtocolFailure.OFFER_NOT_AVAILABLE));
            service.onMessage(request.message());
        }
        ArgumentCaptor<MuSigReportErrorMessage> report = ArgumentCaptor.forClass(MuSigReportErrorMessage.class);
        verify(networkService).confidentialSend(report.capture(), any(), any());
        assertThat(report.getValue().getErrorMessage()).isEqualTo("identity rejected");
    }

    // A resend of the take request, or its replay at startup, finds the trade of the request. The maker drops it before
    // the wind-down check: an error report would reach the open trade on the taker's node.
    @Test
    void windDownDropsARepeatedTakeOfferRequestOfAnExistingTradeWithoutAnErrorReport() throws Exception {
        service.initialize().get(5, SECONDS);
        SetupTradeMessage_A request = mock(SetupTradeMessage_A.class);
        when(request.getTradeId()).thenReturn(trade.getId());
        when(request.getSender()).thenReturn(peerNetworkId);
        when(request.getReceiver()).thenReturn(myNetworkId);
        when(request.getContract()).thenReturn(trade.getContract());
        when(identityService.findAnyIdentityByNetworkId(any())).thenReturn(Optional.of(identity));
        service.setNewTradesAllowed(false);

        try (MockedStatic<MuSigTakeOfferRequestValidator> validator =
                     mockStatic(MuSigTakeOfferRequestValidator.class)) {
            service.onMessage(request);
            awaitIdleExecutor();
            validator.verify(() -> MuSigTakeOfferRequestValidator.validateProtocolVersion(any()), never());
        }
        verify(serviceProvider.getNetworkService(), never())
                .confidentialSend(any(MuSigReportErrorMessage.class), any(), any());
        assertThat(trade.getTradeState()).isEqualTo(MuSigTradeState.MAKER_INITIALIZED_TRADE_AND_CREATED_NONCE_SHARES);
        assertThat(service.getTrades()).containsExactly(trade);
    }

    // The gate closes new trades while the maker validates a take request. The maker checks the flag again when it
    // registers the trade, so the gate, which counts the open trades after it closed new trades, misses no trade.
    @Test
    void newTradesClosedDuringTheValidationOfATakeOfferRequestRefuseItsTrade() throws Exception {
        service.initialize().get(5, SECONDS);
        MuSigOffer offer = createOffer("closed-during-validation", List.of(new CollateralOption(0.25, 0.25)));
        MuSigTrade requestedTrade = createSellerAsMakerTrade(offer, System.currentTimeMillis());
        String tradeId = requestedTrade.getId();
        SetupTradeMessage_A request = mock(SetupTradeMessage_A.class);
        when(request.getTradeId()).thenReturn(tradeId);
        when(request.getSender()).thenReturn(peerNetworkId);
        when(request.getReceiver()).thenReturn(myNetworkId);
        when(request.getContract()).thenReturn(requestedTrade.getContract());
        when(serviceProvider.getOfferService()).thenReturn(mock(OfferService.class, RETURNS_DEEP_STUBS));
        when(identityService.findAnyIdentityByNetworkId(any())).thenReturn(Optional.of(identity));
        int numTrades = service.getTrades().size();

        try (MockedStatic<MuSigTakeOfferRequestValidator> validator =
                     mockStatic(MuSigTakeOfferRequestValidator.class)) {
            validator.when(() -> MuSigTakeOfferRequestValidator.validateOffer(any(), any())).thenAnswer(invocation -> {
                service.setNewTradesAllowed(false);
                return offer;
            });
            service.onMessage(request);
            awaitIdleExecutor();
            // The check at the start passed
            validator.verify(() -> MuSigTakeOfferRequestValidator.validateOffer(any(), any()));
        }
        ArgumentCaptor<EnvelopePayloadMessage> sent = ArgumentCaptor.forClass(EnvelopePayloadMessage.class);
        verify(serviceProvider.getNetworkService(), atLeastOnce()).confidentialSend(sent.capture(), eq(peerNetworkId), any());
        assertThat(sent.getAllValues())
                .filteredOn(MuSigReportErrorMessage.class::isInstance)
                .map(message -> ((MuSigReportErrorMessage) message).getErrorMessage())
                .anySatisfy(errorMessage -> assertThat(errorMessage).contains("accepts no new trades"));
        assertThat(service.findProtocol(tradeId)).isEmpty();
        assertThat(service.getTrades()).hasSize(numTrades);
    }

    @Test
    void windDownKeepsHandlingTheMessagesOfOpenTrades() throws Exception {
        service.initialize().get(5, SECONDS);
        service.setNewTradesAllowed(false);

        service.onMessage(reportErrorMessage());

        assertErrorReportReachesTheProtocol();
    }

    // A user action of an open trade reaches its protocol while new trades are closed. The full table over all events
    // and messages belongs to INV-0008-12.
    @Test
    void windDownStillPassesAUserEventOfAnOpenTradeToItsProtocol() throws Exception {
        service.initialize().get(5, SECONDS);
        awaitIdleExecutor();
        MuSigProtocol protocol = spy(service.findProtocol(trade.getId()).orElseThrow());
        service.getTradeProtocolById().put(trade.getId(), protocol);
        service.setNewTradesAllowed(false);
        // The service refuses the receipt without the buyer's account data, which a real trade has at this step
        trade.getPeer().setAccountPayload(mock(AccountPayload.class));
        // This service has no chain snapshot and no network of the daemon, so the stage of the release is UNKNOWN,
        // which the user acknowledged (seller-release-cutoff.md)
        assertThat(service.assessSellerRelease(trade).stage()).isEqualTo(MuSigSellerReleaseTiming.Stage.UNKNOWN);

        service.paymentReceiptConfirmed(trade, MuSigSellerReleaseTiming.Stage.UNKNOWN);
        awaitIdleExecutor();

        verify(protocol).handle(any(PaymentReceiptConfirmedEvent.class));
    }

    // A copy of the take offer request of an existing trade is dropped before its validation
    // (docs/specifications/trade/take-offer-request-validation.md). A rejection of the copy, for example because the
    // offer was closed when it was taken, would send a report which fails the trade at the taker.
    @Test
    void copyOfTheTakeOfferRequestOfAnExistingTradeIsDroppedWithoutARejection() throws Exception {
        service.initialize().get(5, SECONDS);
        stubTheMakerOfTheOffer("my-account");
        SetupTradeMessage_A copy = mock(SetupTradeMessage_A.class);
        when(copy.getTradeId()).thenReturn(trade.getId());
        when(copy.getSender()).thenReturn(peerNetworkId);
        when(copy.getReceiver()).thenReturn(myNetworkId);
        when(copy.getContract()).thenReturn(trade.getContract());

        try (MockedStatic<MuSigTakeOfferRequestValidator> validator =
                     mockStatic(MuSigTakeOfferRequestValidator.class)) {
            validator.when(() -> MuSigTakeOfferRequestValidator.validateOffer(any(), any()))
                    .thenThrow(new TradeProtocolException("The offer was closed when it was taken",
                            TradeProtocolFailure.OFFER_NOT_AVAILABLE));
            service.onMessage(copy);
        }
        awaitIdleExecutor();

        verify(networkService, never()).confidentialSend(any(MuSigReportErrorMessage.class), any(), any());
        assertThat(trade.getTradeState()).isEqualTo(MuSigTradeState.MAKER_INITIALIZED_TRADE_AND_CREATED_NONCE_SHARES);
    }

    // The trade of a rejected request gets no protocol, so the pending messages of the trade are dropped
    // (rule 7 of docs/specifications/trade/pending-trade-messages.md)
    @Test
    void rejectedTakeOfferRequestDropsThePendingMessagesOfItsTrade() throws Exception {
        service.initialize().get(5, SECONDS);
        TakeOfferRequestOfNewTrade request = takeOfferRequestOfNewTrade();
        service.onMessage(paymentInitiatedMessage("pending-message", request.tradeId()));
        assertThat(service.getPendingTradeMessages().isEmpty()).isFalse();

        try (MockedStatic<MuSigTakeOfferRequestValidator> validator =
                     mockStatic(MuSigTakeOfferRequestValidator.class)) {
            validator.when(() -> MuSigTakeOfferRequestValidator.validateOffer(any(), any()))
                    .thenThrow(new TradeProtocolException("The offer is not available",
                            TradeProtocolFailure.OFFER_NOT_AVAILABLE));
            service.onMessage(request.message());
        }

        verify(networkService).confidentialSend(any(MuSigReportErrorMessage.class), any(), any());
        assertThat(service.findProtocol(request.tradeId())).isEmpty();
        assertThat(service.getPendingTradeMessages().isEmpty())
                .as("the node dropped the pending message of the trade of the rejected request")
                .isTrue();
    }

    // A copy of the take offer request of an existing trade is dropped before its validation, so it keeps the pending
    // messages of that trade (rule 7 of docs/specifications/trade/pending-trade-messages.md). In the test, the message
    // became pending before the protocol of the trade existed, and the protocol has not handled a message since.
    @Test
    void droppedCopyKeepsThePendingMessagesOfTheExistingTrade() throws Exception {
        PaymentInitiatedMessage_E pendingMessage = paymentInitiatedMessage("pending-message");
        service.onMessage(pendingMessage);
        service.initialize().get(5, SECONDS);
        awaitIdleExecutor();
        assertThat(service.findProtocol(trade.getId())).isPresent();
        SetupTradeMessage_A copy = mock(SetupTradeMessage_A.class);
        when(copy.getTradeId()).thenReturn(trade.getId());
        when(copy.getSender()).thenReturn(peerNetworkId);
        when(copy.getReceiver()).thenReturn(myNetworkId);
        when(copy.getContract()).thenReturn(trade.getContract());

        try (MockedStatic<MuSigTakeOfferRequestValidator> validator =
                     mockStatic(MuSigTakeOfferRequestValidator.class)) {
            validator.when(() -> MuSigTakeOfferRequestValidator.validateOffer(any(), any()))
                    .thenThrow(new TradeProtocolException("The offer was closed when it was taken",
                            TradeProtocolFailure.OFFER_NOT_AVAILABLE));
            service.onMessage(copy);
        }

        verify(networkService, never()).confidentialSend(any(MuSigReportErrorMessage.class), any(), any());
        assertThat(service.getPendingTradeMessages().getMessagesInArrivalOrder())
                .as("the pending message waits for the protocol of its trade")
                .containsExactly(pendingMessage);
    }

    // A closed trade never gets a protocol again, so its late message is dropped instead of kept as pending (rule 7 of
    // docs/specifications/trade/pending-trade-messages.md). The store keeps the ID of the closed trade (BT-09).
    @Test
    void messageOfAClosedTradeIsDroppedInsteadOfKeptAsPending() throws Exception {
        service.initialize().get(5, SECONDS);
        awaitIdleExecutor();
        endTrade();
        closeTrade();
        assertThat(service.wasTradeIdUsed(trade.getId())).isTrue();
        assertThat(service.findOpenTrade(trade.getId())).isEmpty();
        assertThat(service.findProtocol(trade.getId())).isEmpty();
        assertThat(service.getClosedTrades()).singleElement()
                .satisfies(closedTrade -> assertThat(closedTrade.getTradeId()).isEqualTo(trade.getId()));

        service.onMessage(paymentInitiatedMessage("late-message"));
        awaitIdleExecutor();

        assertThat(service.findProtocol(trade.getId())).isEmpty();
        assertThat(service.getPendingTradeMessages().isEmpty())
                .as("the node dropped the message of the closed trade")
                .isTrue();
    }

    // A custom payout settlement message of a closed trade is dropped as well: it would wait in the settlement buffer
    // for a protocol which never comes
    @Test
    void settlementMessageOfAClosedTradeIsDroppedInsteadOfKeptAsPending() throws Exception {
        service.initialize().get(5, SECONDS);
        awaitIdleExecutor();
        endTrade();
        closeTrade();

        service.onMessage(new MuSigCustomPayoutPsbtMessage("late-psbt", trade.getId(), MuSigProtocol.VERSION,
                peerNetworkId, myNetworkId, new byte[20], MuSigTestPsbts.TX_ID, MuSigTestPsbts.psbt()));
        awaitIdleExecutor();

        assertThat(service.getMuSigMediationCustomPayoutService().getPendingMessagesInReplayOrder(trade.getId()))
                .as("the node dropped the settlement message of the closed trade")
                .isEmpty();
    }

    // A settlement message waits for the protocol only for an open trade of the store and from its peer: messages of
    // made-up trade ids or of a third party would otherwise push the peer's PSBT out of the bounded buffer
    @Test
    void settlementMessageWaitsOnlyForAStoredTradeFromItsPeer() throws Exception {
        MuSigCustomPayoutPsbtMessage ofThePeer = new MuSigCustomPayoutPsbtMessage("of-the-peer", trade.getId(),
                MuSigProtocol.VERSION, peerNetworkId, myNetworkId, new byte[20], MuSigTestPsbts.TX_ID,
                MuSigTestPsbts.psbt());
        service.onMessage(ofThePeer);
        service.onMessage(new MuSigCustomPayoutPsbtMessage("third-party", trade.getId(), MuSigProtocol.VERSION,
                createNetworkId("third-party-key", 9996), myNetworkId, new byte[20], MuSigTestPsbts.TX_ID,
                MuSigTestPsbts.psbt()));
        for (int i = 0; i < MuSigMediationCustomPayoutService.MAX_TRADES_WITH_PENDING_MESSAGES; i++) {
            service.onMessage(new MuSigCustomPayoutPsbtMessage("made-up-" + i, "made-up-trade-" + i,
                    MuSigProtocol.VERSION, peerNetworkId, myNetworkId, new byte[20], MuSigTestPsbts.TX_ID,
                    MuSigTestPsbts.psbt()));
        }

        // Before the start no trade has a protocol, so the messages are handled on this thread
        MuSigMediationCustomPayoutService buffer = service.getMuSigMediationCustomPayoutService();
        assertThat(buffer.getPendingMessagesInReplayOrder(trade.getId())).containsExactly(ofThePeer);
        assertThat(buffer.getPendingMessagesInReplayOrder("made-up-trade-0")).isEmpty();
        service.initialize().get(5, SECONDS);
        awaitIdleExecutor();
    }

    // Only an ended trade is closed (rule 1 of docs/specifications/trade/mu-sig/closed-trades.md): closing a running
    // trade would stop its deposit observation and close timeout, and its protocol could still queue an event
    @Test
    void aTradeWhichHasNotEndedIsNotClosed() throws Exception {
        service.initialize().get(5, SECONDS);
        awaitIdleExecutor();

        assertThatThrownBy(this::closeTrade).isInstanceOf(IllegalArgumentException.class);

        assertThat(service.findOpenTrade(trade.getId())).isPresent();
        assertThat(service.findProtocol(trade.getId())).isPresent();
        assertThat(service.getClosedTrades()).isEmpty();
    }

    // A repeated close, for example from a second click, keeps one closed trade
    @Test
    void closingATradeTwiceKeepsOneClosedTrade() throws Exception {
        service.initialize().get(5, SECONDS);
        awaitIdleExecutor();
        endTrade();

        closeTrade();
        service.closeTrade(trade, userProfile(trade.getMyself().getNetworkId(), "me"),
                userProfile(trade.getPeer().getNetworkId(), "peer with a new name"));

        assertThat(service.getClosedTrades()).singleElement()
                .satisfies(closedTrade -> assertThat(closedTrade.getPeerUserProfile().getNickName()).isEqualTo("peer"));
    }

    // A store written between the two steps of the close holds the trade as open and as closed. The start keeps it
    // closed only, so it gets no protocol (MuSigTradeService.prunePersisted)
    @Test
    void aPersistedOpenCopyOfAClosedTradeGetsNoProtocolAtTheStart() throws Exception {
        endTrade();
        MuSigTradeStore persisted = new MuSigTradeStore();
        persisted.addTrade(trade);
        persisted.addClosedTrade(MuSigClosedTrade.of(trade, userProfile(trade.getMyself().getNetworkId(), "me"),
                userProfile(trade.getPeer().getNetworkId(), "peer")));
        when(persistence.read()).thenReturn(Optional.of(persisted));

        service.readPersisted();
        service.initialize().get(5, SECONDS);
        awaitIdleExecutor();

        assertThat(service.findOpenTrade(trade.getId())).isEmpty();
        assertThat(service.findProtocol(trade.getId())).isEmpty();
        assertThat(service.getClosedTrades()).hasSize(1);
    }

    // The open copy of a closed trade holds the key material which the close removed. The start writes the store at
    // once without it, so that the file does not keep it until the next change (closed-trades.md rule 4)
    @Test
    void aPersistedOpenCopyOfAClosedTradeIsWrittenWithoutItsSecretsAtTheStart() throws Exception {
        endTrade();
        byte[] outputKeyShare = new byte[32];
        Arrays.fill(outputKeyShare, (byte) 0x5E);
        trade.getMyself().setPeersOutputPrvKeyShare(new ByteArray(outputKeyShare));
        MuSigTradeStore persisted = new MuSigTradeStore();
        persisted.addTrade(trade);
        persisted.addClosedTrade(MuSigClosedTrade.of(trade, userProfile(trade.getMyself().getNetworkId(), "me"),
                userProfile(trade.getPeer().getNetworkId(), "peer")));
        assertThat(containsBytes(persisted.toAny().toByteArray(), outputKeyShare))
                .as("the stored open copy holds the planted key share")
                .isTrue();
        when(persistence.read()).thenReturn(Optional.of(persisted));
        clearInvocations(persistence);

        service.readPersisted();

        MuSigTradeStore firstWrite = writes(persistence).get(0);
        assertThat(firstWrite.findOpenTrade(trade.getId())).isEmpty();
        assertThat(containsBytes(firstWrite.toAny().toByteArray(), outputKeyShare)).isFalse();
        service.initialize().get(5, SECONDS);
    }

    // The close must reach the disk: the written store holds the trade as closed only, and a start from its bytes
    // shows the same history (test-engineer-r2-3)
    @Test
    void closeTradePersistsTheClosedTradeAndNotTheOpenTrade() throws Exception {
        service.initialize().get(5, SECONDS);
        awaitIdleExecutor();
        endTrade();
        clearInvocations(persistence);

        closeTrade();

        ArgumentCaptor<MuSigTradeStore> written = ArgumentCaptor.forClass(MuSigTradeStore.class);
        verify(persistence, atLeastOnce()).persistAsync(written.capture());
        MuSigTradeStore lastWrite = written.getValue();
        assertThat(lastWrite.findOpenTrade(trade.getId())).isEmpty();
        assertThat(lastWrite.getClosedTrades()).singleElement()
                .satisfies(closedTrade -> assertThat(closedTrade.getTradeId()).isEqualTo(trade.getId()));

        MuSigTradeStore reloaded = MuSigTradeStore.fromProto(lastWrite.toProto(false));
        when(persistence.read()).thenReturn(Optional.of(reloaded));
        MuSigTradeService restarted = new MuSigTradeService(
                new MuSigTradeService.Config(TestMusigdCookie.forPort(server.getPort())), serviceProvider,
                AppType.DESKTOP);
        try {
            restarted.readPersisted();
            restarted.initialize().get(5, SECONDS);

            assertThat(restarted.findOpenTrade(trade.getId())).isEmpty();
            assertThat(restarted.findProtocol(trade.getId())).isEmpty();
            assertThat(restarted.getClosedTrades()).singleElement()
                    .satisfies(closedTrade -> assertThat(closedTrade.getTradeId()).isEqualTo(trade.getId()));
            assertThat(restarted.wasTradeIdUsed(trade.getId())).isTrue();
        } finally {
            restarted.shutdown().get(5, SECONDS);
        }
    }

    // persist() drops a write within 1 s of the last one. The close is written anyway, as it removes the trade's key and
    // signature material from the file (rule 3 of docs/specifications/trade/mu-sig/closed-trades.md): the bytes of the
    // write hold neither the identity's private key nor the peer's output key share. A completed trade passed the
    // write-ahead marker, a failed trade without it never signed a DepositTx.
    @ParameterizedTest
    @CsvSource({"SELLER_CLOSED_TRADE, true", "FAILED, false"})
    void aCloseRightAfterAnotherWriteIsWrittenWithoutTheSecretsOfTheTrade(MuSigTradeState finalState,
                                                                          boolean marker) throws Exception {
        service.initialize().get(5, SECONDS);
        awaitIdleExecutor();
        Secrets secrets = plantSecretsAndEnd(finalState, marker);
        clearInvocations(persistence);

        closeTrade();

        byte[] closeWrite = written(persistence).toAny().toByteArray();
        assertThat(containsBytes(closeWrite, secrets.outputKeyShare())).isFalse();
        assertThat(containsBytes(closeWrite, secrets.privateKey())).isFalse();
        assertThat(MuSigTradeStore.fromProto(written(persistence).toProto(false)).getClosedTrades()).singleElement()
                .satisfies(closedTrade -> {
                    assertThat(closedTrade.getTradeId()).isEqualTo(trade.getId());
                    assertThat(closedTrade.getTradeState()).isEqualTo(finalState);
                });
    }

    // A failed trade with the write-ahead marker is dispute evidence (rule 13a): the close keeps its full trade
    @Test
    void theCloseOfAFailedTradeWithTheMarkerKeepsItsSecretsAsDisputeEvidence() throws Exception {
        service.initialize().get(5, SECONDS);
        awaitIdleExecutor();
        Secrets secrets = plantSecretsAndEnd(MuSigTradeState.FAILED, true);
        clearInvocations(persistence);

        closeTrade();

        byte[] closeWrite = written(persistence).toAny().toByteArray();
        assertThat(containsBytes(closeWrite, secrets.outputKeyShare())).isTrue();
        assertThat(containsBytes(closeWrite, secrets.privateKey())).isTrue();
    }

    private record Secrets(byte[] outputKeyShare, byte[] privateKey) {
    }

    // Plants a key share, ends the trade and checks that a write of the open trade holds both secrets
    private Secrets plantSecretsAndEnd(MuSigTradeState finalState, boolean marker) throws Exception {
        byte[] outputKeyShare = new byte[32];
        Arrays.fill(outputKeyShare, (byte) 0x5E);
        trade.getMyself().setPeersOutputPrvKeyShare(new ByteArray(outputKeyShare));
        byte[] privateKey = identity.getKeyBundle().toProto(false).getKeyPair().getPrivateKey().toByteArray();
        if (marker) {
            trade.markDepositSigningStarted(System.currentTimeMillis());
        }
        trade.applyStateChange(finalState, System.currentTimeMillis());
        service.persist().get(5, SECONDS);
        byte[] openWrite = written(persistence).toAny().toByteArray();
        assertThat(containsBytes(openWrite, outputKeyShare))
                .as("the open trade's store holds the planted key share")
                .isTrue();
        assertThat(containsBytes(openWrite, privateKey))
                .as("the open trade's store holds the identity's private key")
                .isTrue();
        return new Secrets(outputKeyShare, privateKey);
    }

    // A failed write of the close is kept as unsaved, so that the next write or the write at shutdown writes it
    @Test
    void aFailedWriteOfTheCloseIsKeptAsUnsaved() throws Exception {
        service.initialize().get(5, SECONDS);
        awaitIdleExecutor();
        endTrade();
        service.persist().get(5, SECONDS);
        assertThat(service.isUnsaved()).isFalse();
        when(persistence.persistAsync(any()))
                .thenReturn(CompletableFuture.failedFuture(new IOException("disk full")));

        closeTrade();

        // The write which the close asks for starts one write interval of the client after the write above
        long deadline = System.nanoTime() + SECONDS.toNanos(10);
        while (!service.isUnsaved() && System.nanoTime() < deadline) {
            Thread.sleep(5);
        }
        assertThat(service.isUnsaved()).isTrue();
        verify(persistence, never()).deleteBackups();
    }

    // The backups hold the key material which the close removed from the file. With no open trade and no dispute
    // evidence left they protect only the history, so they are deleted after the write, and a write seeds a backup of
    // the store without it (closed-trades.md rule 13c)
    @Test
    void theCloseOfTheLastTradeDeletesTheBackupsAfterItsWrite() throws Exception {
        service.initialize().get(5, SECONDS);
        awaitIdleExecutor();
        endTrade();
        clearInvocations(persistence);

        closeTrade();

        // The write which follows the seed can wait for the write interval of the client
        verify(persistence, timeout(WRITE_WAIT_MS).times(3)).persistAsync(any());
        InOrder inOrder = inOrder(persistence);
        ArgumentCaptor<MuSigTradeStore> closeWrite = ArgumentCaptor.forClass(MuSigTradeStore.class);
        inOrder.verify(persistence).persistAsync(closeWrite.capture());
        assertThat(closeWrite.getValue().findOpenTrade(trade.getId())).isEmpty();
        inOrder.verify(persistence).deleteBackups();
        ArgumentCaptor<MuSigTradeStore> seedWrite = ArgumentCaptor.forClass(MuSigTradeStore.class);
        // The seed, and the write which follows it (store-write-results.md, "Trade stores")
        inOrder.verify(persistence, times(2)).persistAsync(seedWrite.capture());
        assertThat(seedWrite.getAllValues()).allSatisfy(written -> assertThat(written.getClosedTrades()).singleElement()
                .satisfies(closedTrade -> assertThat(closedTrade.findDisputeEvidence()).isEmpty()));
    }

    // The user must learn that backups with key material may remain, and the log carries no value of the store
    @Test
    void aFailedDeletionOfTheBackupsIsLoggedWithoutTheMessageOfItsCause() throws Exception {
        service.initialize().get(5, SECONDS);
        awaitIdleExecutor();
        endTrade();
        when(persistence.deleteBackups())
                .thenReturn(CompletableFuture.failedFuture(new IllegalStateException("secret-store-value")));
        Logger serviceLogger = (Logger) LoggerFactory.getLogger(MuSigTradeService.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        serviceLogger.addAppender(appender);
        try {
            closeTrade();

            List<ILoggingEvent> errors = loggedEvents(appender).stream()
                    .filter(event -> event.getLevel() == Level.ERROR)
                    .filter(event -> event.getFormattedMessage().startsWith("Deleting the backups"))
                    .toList();
            assertThat(errors).singleElement().satisfies(event -> {
                assertThat(event.getFormattedMessage()).contains("IllegalStateException");
                assertThat(event.getFormattedMessage()).doesNotContain("secret-store-value");
            });
        } finally {
            serviceLogger.detachAppender(appender);
        }
    }

    // A copy which the client took before the close and which is written after the write of the close holds the
    // closed trade as an open trade with its key material. The write of the close is ordered with the copies of the
    // client, and the persistence thread writes in the order of submission, so it does not write the writes in this
    // order. The test runs them out of order to pin the write which follows the write of the close and replaces such
    // a copy without a later change; the service keeps that write (store-write-results.md, "Trade stores").
    @Test
    void anOlderCopyWrittenAfterTheWriteOfTheCloseIsReplacedWithoutALaterChange() throws Exception {
        service.initialize().get(5, SECONDS);
        awaitIdleExecutor();
        // Another open trade, so that the close keeps the backups and the store holds more than the history
        service.getPersistableStore().addTrade(MuSigTestTrades.createTrade(1_000_000, 0.25, Direction.SELL, false));
        endTrade();
        List<MuSigTradeStore> copies = new CopyOnWriteArrayList<>();
        List<CompletableFuture<Void>> writes = new CopyOnWriteArrayList<>();
        when(persistence.persistAsync(any())).thenAnswer(invocation -> {
            copies.add(invocation.getArgument(0));
            CompletableFuture<Void> write = new CompletableFuture<>();
            writes.add(write);
            return write;
        });
        service.persist();
        awaitWrites(writes, 1);

        closeTrade();
        awaitWrites(writes, 2);
        MuSigTradeStore ofClose = runWrite(copies, writes, 1);
        MuSigTradeStore older = runWrite(copies, writes, 0);
        assertThat(ofClose.findOpenTrade(trade.getId())).isEmpty();
        assertThat(older.findOpenTrade(trade.getId())).as("the older copy holds the closed trade as open").isPresent();

        awaitWrites(writes, 3);
        MuSigTradeStore last = runWrite(copies, writes, 2);
        assertThat(last.findOpenTrade(trade.getId())).isEmpty();
        assertThat(last.getClosedTrades()).anySatisfy(closedTrade ->
                assertThat(closedTrade.getTradeId()).isEqualTo(trade.getId()));
    }

    // Serializes the copy as the write would, then completes the write
    private static MuSigTradeStore runWrite(List<MuSigTradeStore> copies,
                                            List<CompletableFuture<Void>> writes,
                                            int index) throws UnresolvableProtobufException {
        MuSigTradeStore written = MuSigTradeStore.fromProto(copies.get(index).toProto(false));
        writes.get(index).complete(null);
        return written;
    }

    private static void awaitWrites(List<CompletableFuture<Void>> writes, int count) throws InterruptedException {
        long deadline = System.nanoTime() + SECONDS.toNanos(10);
        while (writes.size() < count && System.nanoTime() < deadline) {
            Thread.sleep(5);
        }
        assertThat(writes).hasSizeGreaterThanOrEqualTo(count);
    }

    // The backups are the recovery copies of an open trade, so they stay while one is open
    @Test
    void theBackupsStayWhileAnotherTradeIsOpen() throws Exception {
        service.initialize().get(5, SECONDS);
        awaitIdleExecutor();
        service.getPersistableStore().addTrade(MuSigTestTrades.createTrade(1_000_000, 0.25, Direction.SELL, false));
        endTrade();
        clearInvocations(persistence);

        closeTrade();

        // The write of the close or the load, and the write which follows it (store-write-results.md, "Trade stores"),
        // which can wait for the write interval of the client
        verify(persistence, timeout(WRITE_WAIT_MS).times(2)).persistAsync(any());
        verify(persistence, never()).deleteBackups();
    }

    // A failed trade with the write-ahead marker is kept in full as dispute evidence (rule 13a), so its backups stay
    @Test
    void theBackupsStayWhileTheStoreHoldsDisputeEvidence() throws Exception {
        service.initialize().get(5, SECONDS);
        awaitIdleExecutor();
        trade.markDepositSigningStarted(System.currentTimeMillis());
        endTrade();
        clearInvocations(persistence);

        closeTrade();

        assertThat(service.getClosedTrades()).singleElement()
                .satisfies(closedTrade -> assertThat(closedTrade.findDisputeEvidence()).isPresent());
        // The write of the close or the load, and the write which follows it (store-write-results.md, "Trade stores"),
        // which can wait for the write interval of the client
        verify(persistence, timeout(WRITE_WAIT_MS).times(2)).persistAsync(any());
        verify(persistence, never()).deleteBackups();
    }

    // A store of a build before the reduced closed trade holds the full trade of a completed close. The start writes the
    // store at once without it, so that its key and signature material does not wait for the next change of the store
    // (rule 13 of docs/specifications/trade/mu-sig/closed-trades.md)
    @Test
    void aStoredFullClosedTradeIsWrittenReducedAtTheStart() throws Exception {
        byte[] outputKeyShare = new byte[32];
        Arrays.fill(outputKeyShare, (byte) 0x5E);
        trade.getMyself().setPeersOutputPrvKeyShare(new ByteArray(outputKeyShare));
        bisq.trade.protobuf.MuSigTradeStore storedByAnEarlierBuild = bisq.trade.protobuf.MuSigTradeStore.newBuilder()
                .addTradeIds(trade.getId())
                .addClosedTrades(bisq.trade.protobuf.MuSigClosedTrade.newBuilder()
                        .setTrade(trade.toProto(false).toBuilder()
                                .setState(MuSigTradeState.SELLER_CLOSED_TRADE.name()))
                        .setMyUserProfile(userProfile(trade.getMyself().getNetworkId(), "me").toProto(false))
                        .setPeerUserProfile(userProfile(trade.getPeer().getNetworkId(), "peer").toProto(false)))
                .build();
        assertThat(containsBytes(storedByAnEarlierBuild.toByteArray(), outputKeyShare)).isTrue();
        when(persistence.read()).thenReturn(Optional.of(MuSigTradeStore.fromProto(storedByAnEarlierBuild)));
        clearInvocations(persistence);

        // The write happens in the load, before the service starts
        service.readPersisted();

        // The reduced store is written, then the backups with the full record are deleted and a backup is seeded
        // (closed-trades.md rule 13c). The write which follows the seed can wait for the write interval of the client.
        verify(persistence, timeout(WRITE_WAIT_MS).times(3)).persistAsync(any());
        InOrder inOrder = inOrder(persistence);
        ArgumentCaptor<MuSigTradeStore> written = ArgumentCaptor.forClass(MuSigTradeStore.class);
        inOrder.verify(persistence).persistAsync(written.capture());
        inOrder.verify(persistence).deleteBackups();
        // The seed, and the write which follows it (store-write-results.md, "Trade stores")
        inOrder.verify(persistence, times(2)).persistAsync(any());
        assertThat(containsBytes(written.getValue().toAny().toByteArray(), outputKeyShare)).isFalse();
        bisq.trade.protobuf.MuSigTradeStore writtenProto = written.getValue().toProto(false);
        assertThat(writtenProto.getClosedTradesList()).singleElement().satisfies(closedTrade -> {
            assertThat(closedTrade.hasTrade()).isFalse();
            assertThat(closedTrade.getReducedTrade().getId()).isEqualTo(trade.getId());
        });
        service.initialize().get(5, SECONDS);
    }

    // A trade which the load cannot read is not loaded, and the next write drops it from the file. Its only copies are
    // then in the backups, so they are not deleted, although the loaded store holds the history only
    // (closed-trades.md rule 13c)
    @Test
    void theBackupsStayWhenTheLoadSkippedAnUnreadableTrade() throws Exception {
        bisq.trade.protobuf.MuSigTradeStore stored = bisq.trade.protobuf.MuSigTradeStore.newBuilder()
                .addTradeIds(trade.getId())
                .addTradeIds("unreadable-trade")
                .putTradeById("unreadable-trade", bisq.trade.protobuf.Trade.getDefaultInstance())
                .addClosedTrades(bisq.trade.protobuf.MuSigClosedTrade.newBuilder()
                        .setTrade(trade.toProto(false).toBuilder()
                                .setState(MuSigTradeState.SELLER_CLOSED_TRADE.name()))
                        .setMyUserProfile(userProfile(trade.getMyself().getNetworkId(), "me").toProto(false))
                        .setPeerUserProfile(userProfile(trade.getPeer().getNetworkId(), "peer").toProto(false)))
                .build();
        MuSigTradeStore loaded = MuSigTradeStore.fromProto(stored);
        assertThat(loaded.getTradeById()).isEmpty();
        when(persistence.read()).thenReturn(Optional.of(loaded));
        clearInvocations(persistence);

        service.readPersisted();

        // The write of the close or the load, and the write which follows it (store-write-results.md, "Trade stores"),
        // which can wait for the write interval of the client
        verify(persistence, timeout(WRITE_WAIT_MS).times(2)).persistAsync(any());
        verify(persistence, never()).deleteBackups();
        service.initialize().get(5, SECONDS);
    }

    // A store which holds only reduced closed trades is not written at the start
    @Test
    void aStoreWithReducedClosedTradesIsNotWrittenAtTheStart() throws Exception {
        endTrade();
        MuSigTradeStore persisted = new MuSigTradeStore();
        persisted.addClosedTrade(MuSigClosedTrade.of(trade, userProfile(trade.getMyself().getNetworkId(), "me"),
                userProfile(trade.getPeer().getNetworkId(), "peer")));
        when(persistence.read()).thenReturn(Optional.of(MuSigTradeStore.fromProto(persisted.toProto(false))));
        awaitNoWritePending(service);
        clearInvocations(persistence);

        service.readPersisted();

        assertThat(service.isWritePending()).isFalse();
        verify(persistence, never()).persistAsync(any());
        service.initialize().get(5, SECONDS);
    }

    private static MuSigTradeStore written(Persistence<MuSigTradeStore> persistence) {
        ArgumentCaptor<MuSigTradeStore> written = ArgumentCaptor.forClass(MuSigTradeStore.class);
        verify(persistence, atLeastOnce()).persistAsync(written.capture());
        return written.getValue();
    }

    private static List<MuSigTradeStore> writes(Persistence<MuSigTradeStore> persistence) {
        ArgumentCaptor<MuSigTradeStore> written = ArgumentCaptor.forClass(MuSigTradeStore.class);
        verify(persistence, atLeastOnce()).persistAsync(written.capture());
        return written.getAllValues();
    }

    private static boolean containsBytes(byte[] data, byte[] pattern) {
        outer:
        for (int i = 0; i <= data.length - pattern.length; i++) {
            for (int j = 0; j < pattern.length; j++) {
                if (data[i + j] != pattern[j]) {
                    continue outer;
                }
            }
            return true;
        }
        return false;
    }

    // The protocol of this test does not run to a final state; the close checks the state of the trade only
    private void endTrade() {
        trade.applyStateChange(MuSigTradeState.FAILED, System.currentTimeMillis());
    }

    private void closeTrade() {
        service.closeTrade(trade, userProfile(trade.getMyself().getNetworkId(), "me"),
                userProfile(trade.getPeer().getNetworkId(), "peer"));
    }

    // One pending setup for an offer and a taker (docs/specifications/trade/mu-sig-pending-setups.md, rule 1): the trade
    // ID contains the take offer date, which the taker chooses, so the check for an existing trade does not bound the
    // setups of one taker for one offer. The executor is held, so the first trade is still in INIT for the second
    // request, as while the maker waits for its daemon.
    @Test
    void secondTakeOfferRequestOfTheTakerForTheOfferIsRejectedWhileTheFirstSetupIsPending() throws Exception {
        service.initialize().get(5, SECONDS);
        TakeOfferRequestOfNewTrade first = takeOfferRequestOfNewTrade(1000, peerNetworkId);
        TakeOfferRequestOfNewTrade second = takeOfferRequestOfNewTrade(2000, peerNetworkId);
        assertThat(second.tradeId()).isNotEqualTo(first.tradeId());

        try (HeldExecutor ignored = holdExecutor()) {
            handleAcceptedTakeOfferRequests(first, second);

            assertThat(service.findOpenTrade(first.tradeId()).orElseThrow().getTradeState())
                    .isEqualTo(MuSigTradeState.INIT);
            assertThat(service.findProtocol(second.tradeId())).isEmpty();
            assertThat(service.wasTradeIdUsed(second.tradeId())).isFalse();
            ArgumentCaptor<MuSigReportErrorMessage> report = ArgumentCaptor.forClass(MuSigReportErrorMessage.class);
            verify(networkService).confidentialSend(report.capture(), any(), any());
            assertThat(report.getValue().getTradeId()).isEqualTo(second.tradeId());
            assertThat(report.getValue().getTradeProtocolFailure())
                    .isEqualTo(TradeProtocolFailure.SETUP_ALREADY_PENDING);
        }
    }

    // Rule 4 of docs/specifications/trade/mu-sig-pending-setups.md: a setup which waits for the taker counts for the
    // bound only for SETUP_TTL after the maker admitted it, measured by the maker, so it does not lock its taker out of
    // the offer for good
    @Test
    void takerCanTakeTheOfferAgainWhenItsPendingSetupIsOlderThanTheSetupTtl() throws Exception {
        service.initialize().get(5, SECONDS);
        TakeOfferRequestOfNewTrade first = takeOfferRequestOfNewTrade(1000, peerNetworkId);
        TakeOfferRequestOfNewTrade second = takeOfferRequestOfNewTrade(2000, peerNetworkId);

        try (HeldExecutor ignored = holdExecutor()) {
            handleAcceptedTakeOfferRequests(first);
            service.setSetupAdmissionDate(first.tradeId(),
                    System.currentTimeMillis() - MuSigStepFailurePolicy.SETUP_TTL.toMillis() - 1);
            handleAcceptedTakeOfferRequests(second);

            assertThat(service.findOpenTrade(first.tradeId()).orElseThrow().getTradeState())
                    .isEqualTo(MuSigTradeState.INIT);
            assertThat(service.findProtocol(second.tradeId())).isPresent();
            verify(networkService, never()).confidentialSend(any(MuSigReportErrorMessage.class), any(), any());
        }
    }

    // Rule 4 of docs/specifications/trade/mu-sig-pending-setups.md, the other side of the boundary: a setup admitted
    // a minute less than SETUP_TTL ago still counts
    @Test
    void aPendingSetupJustUnderTheSetupTtlStillCountsForTheBound() throws Exception {
        service.initialize().get(5, SECONDS);
        TakeOfferRequestOfNewTrade first = takeOfferRequestOfNewTrade(1000, peerNetworkId);
        TakeOfferRequestOfNewTrade second = takeOfferRequestOfNewTrade(2000, peerNetworkId);

        try (HeldExecutor ignored = holdExecutor()) {
            handleAcceptedTakeOfferRequests(first);
            service.setSetupAdmissionDate(first.tradeId(),
                    System.currentTimeMillis() - MuSigStepFailurePolicy.SETUP_TTL.toMillis() + 60_000);
            handleAcceptedTakeOfferRequests(second);

            assertThat(service.findProtocol(second.tradeId())).isEmpty();
            ArgumentCaptor<MuSigReportErrorMessage> report = ArgumentCaptor.forClass(MuSigReportErrorMessage.class);
            verify(networkService).confidentialSend(report.capture(), any(), any());
            assertThat(report.getValue().getTradeProtocolFailure())
                    .isEqualTo(TradeProtocolFailure.SETUP_ALREADY_PENDING);
        }
    }

    // The bound holds for two requests which arrive at the same time: the check of the pending setups and the creation
    // of the trade are one step under the creation lock, so the second request sees the trade of the first
    @Test
    void twoConcurrentTakeOfferRequestsOfOneTakerForOneOfferCreateOneTrade() throws Exception {
        service.initialize().get(5, SECONDS);
        TakeOfferRequestOfNewTrade first = takeOfferRequestOfNewTrade(1000, peerNetworkId);
        TakeOfferRequestOfNewTrade second = takeOfferRequestOfNewTrade(2000, peerNetworkId);
        CountDownLatch firstValidates = new CountDownLatch(1);
        CountDownLatch releaseFirst = new CountDownLatch(1);
        Thread firstDelivery = new Thread(() -> handleTakeOfferRequestInThisThread(first, () -> {
            firstValidates.countDown();
            awaitLatch(releaseFirst);
        }));
        Thread secondDelivery = new Thread(() -> handleTakeOfferRequestInThisThread(second, () -> {
        }));

        try (HeldExecutor ignored = holdExecutor()) {
            firstDelivery.start();
            assertThat(firstValidates.await(10, SECONDS)).isTrue();
            secondDelivery.start();
            // The second request waits for the creation lock, which the first one holds while it is validated
            LockWaits.awaitWaitingForLockOf(secondDelivery, firstDelivery);
            releaseFirst.countDown();
            firstDelivery.join(10_000);
            secondDelivery.join(10_000);

            assertThat(service.findOpenTrade(first.tradeId())).isPresent();
            assertThat(service.findProtocol(second.tradeId())).isEmpty();
            assertThat(service.wasTradeIdUsed(second.tradeId())).isFalse();
            ArgumentCaptor<MuSigReportErrorMessage> report = ArgumentCaptor.forClass(MuSigReportErrorMessage.class);
            verify(networkService).confidentialSend(report.capture(), any(), any());
            assertThat(report.getValue().getTradeId()).isEqualTo(second.tradeId());
            assertThat(report.getValue().getTradeProtocolFailure())
                    .isEqualTo(TradeProtocolFailure.SETUP_ALREADY_PENDING);
        } finally {
            releaseFirst.countDown();
        }
    }

    // Rule 15 of offer/mu-sig/trigger-price.md: the take is refused at the claim of the offer, also when the evaluator,
    // which deactivates the offer, has not run yet (it does not run here, so the offer stays activated). No trade and no
    // protocol exist, the funds of the maker are not checked, and the taker gets one report
    @Test
    void aTakeOfAnOfferWhoseTriggerPriceIsMetCreatesNoTrade() throws Exception {
        service.initialize().get(5, SECONDS);
        awaitIdleExecutor();
        TakeOfferRequestOfNewTrade request = takeOfferRequestOfNewTrade(1000, peerNetworkId, "trigger-offer");
        MyMuSigOffersService myOffers = useRealOwnOffers(request.offer());
        assertThat(myOffers.setTriggerPrice(request.offer(), PriceQuote.fromFiatPrice(60_000, "EUR"))).isTrue();
        givenMarketPrice(PriceQuote.fromFiatPrice(59_000, "EUR"), 0);

        try (HeldExecutor ignored = holdExecutor()) {
            handleTakeOfferRequestWithTheRealOfferChecks(request, validator -> validator.verify(() ->
                    MuSigTakeOfferRequestValidator.validateMakerFunds(any(), any(), any(), any()), never()));

            assertThat(myOffers.claimActivatedOffer(request.offer().getId())).isPresent();
            assertTakeRefusedWithoutTrade(request);
        }
    }

    // Rule 16 of trigger-price.md: at start the own offers are published again before the first fresh market price
    // arrives. A take of an offer with a trigger price is refused until a fresh price shows that it is not met
    @Test
    void aTakeOfAnOfferWithATriggerPriceWaitsForAFreshMarketPrice() throws Exception {
        service.initialize().get(5, SECONDS);
        awaitIdleExecutor();
        TakeOfferRequestOfNewTrade beforeThePrice = takeOfferRequestOfNewTrade(1000, peerNetworkId, "trigger-offer");
        TakeOfferRequestOfNewTrade afterThePrice = takeOfferRequestOfNewTrade(2000, peerNetworkId,
                beforeThePrice.offer());
        MyMuSigOffersService myOffers = useRealOwnOffers(beforeThePrice.offer());
        myOffers.setTriggerPrice(beforeThePrice.offer(), PriceQuote.fromFiatPrice(60_000, "EUR"));
        // The price of the last run, as the market price service loads it at start
        givenMarketPrice(PriceQuote.fromFiatPrice(61_000, "EUR"), 120);

        try (HeldExecutor ignored = holdExecutor()) {
            handleTakeOfferRequestWithTheRealOfferChecks(beforeThePrice);
            assertTakeRefusedWithoutTrade(beforeThePrice);
            clearInvocations(networkService);

            givenMarketPrice(PriceQuote.fromFiatPrice(61_000, "EUR"), 0);
            // The accepted take reaches the funds check, so the never() of the refused take above is not vacuous
            handleTakeOfferRequestWithTheRealOfferChecks(afterThePrice, validator -> validator.verify(() ->
                    MuSigTakeOfferRequestValidator.validateMakerFunds(any(), any(), any(), any())));

            assertThat(service.findProtocol(afterThePrice.tradeId())).isPresent();
            verify(networkService, never()).confidentialSend(any(MuSigReportErrorMessage.class), any(), any());
        }
    }

    // BU-20: a deactivated own offer is not one of the activated offers, so the maker refuses its take before any trade
    // exists; after its activation it is taken again. Two bisq2 nodes cannot run in the test environment, so the take
    // of the peer is the take request which the service receives
    @Test
    void aDeactivatedOfferIsNotTakenAndItsActivationMakesItTakeableAgain() throws Exception {
        service.initialize().get(5, SECONDS);
        awaitIdleExecutor();
        TakeOfferRequestOfNewTrade whileDeactivated = takeOfferRequestOfNewTrade(1000, peerNetworkId, "own-offer");
        TakeOfferRequestOfNewTrade afterTheActivation = takeOfferRequestOfNewTrade(2000, peerNetworkId,
                whileDeactivated.offer());
        MyMuSigOffersService myOffers = useRealOwnOffers(whileDeactivated.offer());
        myOffers.deactivateOffer(whileDeactivated.offer());

        try (HeldExecutor ignored = holdExecutor()) {
            handleTakeOfferRequestWithTheRealOfferChecks(whileDeactivated);
            assertTakeRefusedWithoutTrade(whileDeactivated);
            clearInvocations(networkService);

            myOffers.activateOffer(whileDeactivated.offer());
            handleTakeOfferRequestWithTheRealOfferChecks(afterTheActivation);

            assertThat(service.findProtocol(afterTheActivation.tradeId())).isPresent();
            verify(networkService, never()).confidentialSend(any(MuSigReportErrorMessage.class), any(), any());
        }
    }

    // BT-30: the evaluator of the trigger price deactivates the offer in My offers (MuSigOfferService.deactivateOffer). A
    // trade which a take of the offer started before keeps its trade and its protocol, and no report is sent.
    // A regression pin: no trade code reads the deactivated flag after the take, so this case cannot fail today. It
    // fails once a later change couples a running trade to the deactivation of its offer
    @Test
    void aDeactivationOfTheOfferKeepsTheRunningTradeOfTheOffer() throws Exception {
        service.initialize().get(5, SECONDS);
        awaitIdleExecutor();
        TakeOfferRequestOfNewTrade request = takeOfferRequestOfNewTrade(1000, peerNetworkId, "trigger-offer");
        MyMuSigOffersService myOffers = useRealOwnOffers(request.offer());
        myOffers.setTriggerPrice(request.offer(), PriceQuote.fromFiatPrice(60_000, "EUR"));
        givenMarketPrice(PriceQuote.fromFiatPrice(61_000, "EUR"), 0);

        try (HeldExecutor ignored = holdExecutor()) {
            handleTakeOfferRequestWithTheRealOfferChecks(request);
            assertThat(service.findProtocol(request.tradeId())).isPresent();

            givenMarketPrice(PriceQuote.fromFiatPrice(59_000, "EUR"), 0);
            myOffers.deactivateOffer(request.offer());

            assertThat(service.findProtocol(request.tradeId())).isPresent();
            assertThat(service.findOpenTrade(request.tradeId())).isPresent();
            verify(networkService, never()).confidentialSend(any(MuSigReportErrorMessage.class), any(), any());
        }
    }

    // As handleAcceptedTakeOfferRequests, but the claim of the offer and the checks after it are the real ones, with
    // the own offers of the test. The funds of the maker are not part of these tests
    private void handleTakeOfferRequestWithTheRealOfferChecks(TakeOfferRequestOfNewTrade request) {
        handleTakeOfferRequestWithTheRealOfferChecks(request, validator -> {
        });
    }

    // checks runs with the static mock still open, so that it can verify which checks were called
    private void handleTakeOfferRequestWithTheRealOfferChecks(TakeOfferRequestOfNewTrade request,
                                                              Consumer<MockedStatic<MuSigTakeOfferRequestValidator>> checks) {
        try (MockedStatic<MuSigTakeOfferRequestValidator> validator =
                     mockStatic(MuSigTakeOfferRequestValidator.class, CALLS_REAL_METHODS)) {
            validator.when(() -> MuSigTakeOfferRequestValidator.validateProtocolVersion(any())).thenAnswer(i -> null);
            validator.when(() -> MuSigTakeOfferRequestValidator.validateIdentity(any(), any())).thenAnswer(i -> null);
            validator.when(() -> MuSigTakeOfferRequestValidator.validateTakerProfileKnown(any(), any()))
                    .thenAnswer(i -> null);
            validator.when(() -> MuSigTakeOfferRequestValidator.validateEconomics(any(), any(), any(), any(), any(),
                    any(), anyLong())).thenAnswer(i -> null);
            validator.when(() -> MuSigTakeOfferRequestValidator.validateFeeRateRanges(any())).thenAnswer(i -> null);
            validator.when(() -> MuSigTakeOfferRequestValidator.validateBurningmanSnapshot(any(), any()))
                    .thenReturn(MuSigTestTrades.SNAPSHOT);
            validator.when(() -> MuSigTakeOfferRequestValidator.validateMakerFunds(any(), any(), any(), any()))
                    .thenAnswer(i -> null);
            service.onMessage(request.message());
            checks.accept(validator);
        }
    }

    // The own offers of the maker, with the offer activated, in place of the stubbed offer service
    private MyMuSigOffersService useRealOwnOffers(MuSigOffer offer) {
        PersistenceService offersPersistenceService = mock(PersistenceService.class);
        @SuppressWarnings("rawtypes")
        Persistence offersPersistence = mock(Persistence.class);
        doReturn(CompletableFuture.completedFuture(null)).when(offersPersistence).persistAsync(any());
        doReturn(offersPersistence).when(offersPersistenceService).getOrCreatePersistence(any(), any(), any());
        MyMuSigOffersService myOffers = new MyMuSigOffersService(offersPersistenceService);
        myOffers.addOffer(offer);
        OfferService offerService = mock(OfferService.class, RETURNS_DEEP_STUBS);
        when(offerService.getMuSigOfferService().getMyMuSigOffersService()).thenReturn(myOffers);
        when(serviceProvider.getOfferService()).thenReturn(offerService);
        return myOffers;
    }

    private void givenMarketPrice(PriceQuote quote, long minutesOld) {
        MarketPriceService marketPriceService = mock(MarketPriceService.class);
        when(marketPriceService.findMarketPrice(quote.getMarket())).thenReturn(Optional.of(new MarketPrice(quote,
                System.currentTimeMillis() - TimeUnit.MINUTES.toMillis(minutesOld), mock(MarketPriceProviderInfo.class))));
        when(serviceProvider.getBondedRolesService().getMarketPriceService()).thenReturn(marketPriceService);
    }

    private void assertTakeRefusedWithoutTrade(TakeOfferRequestOfNewTrade request) {
        assertThat(service.findProtocol(request.tradeId())).isEmpty();
        assertThat(service.findOpenTrade(request.tradeId())).isEmpty();
        assertThat(service.wasTradeIdUsed(request.tradeId())).isFalse();
        ArgumentCaptor<MuSigReportErrorMessage> report = ArgumentCaptor.forClass(MuSigReportErrorMessage.class);
        verify(networkService, times(1)).confidentialSend(report.capture(), any(), any());
        assertThat(report.getValue().getTradeId()).isEqualTo(request.tradeId());
        assertThat(report.getValue().getTradeProtocolFailure()).isEqualTo(TradeProtocolFailure.OFFER_NOT_AVAILABLE);
    }

    // A static mock applies only in the thread which creates it, so each delivering thread has its own
    private void handleTakeOfferRequestInThisThread(TakeOfferRequestOfNewTrade request, Runnable duringValidation) {
        try (MockedStatic<MuSigTakeOfferRequestValidator> validator =
                     mockStatic(MuSigTakeOfferRequestValidator.class)) {
            validator.when(() -> MuSigTakeOfferRequestValidator.validateBurningmanSnapshot(any(), any()))
                    .thenReturn(MuSigTestTrades.SNAPSHOT);
            validator.when(() -> MuSigTakeOfferRequestValidator.validateOffer(any(), any()))
                    .thenAnswer(invocation -> {
                        duringValidation.run();
                        return request.offer();
                    });
            service.onMessage(request.message());
        }
    }

    private static void awaitLatch(CountDownLatch latch) {
        try {
            latch.await(10, SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    // Rule 2 of docs/specifications/trade/mu-sig-pending-setups.md: the bound is per taker
    @Test
    void anotherTakerCanTakeTheOfferWhileASetupIsPending() throws Exception {
        service.initialize().get(5, SECONDS);
        NetworkId otherTaker = createNetworkId("other-taker-key", 9996);
        TakeOfferRequestOfNewTrade first = takeOfferRequestOfNewTrade(1000, peerNetworkId);
        TakeOfferRequestOfNewTrade second = takeOfferRequestOfNewTrade(2000, otherTaker);

        try (HeldExecutor ignored = holdExecutor()) {
            handleAcceptedTakeOfferRequests(first, second);

            assertThat(service.findProtocol(first.tradeId())).isPresent();
            assertThat(service.findProtocol(second.tradeId())).isPresent();
            verify(networkService, never()).confidentialSend(any(MuSigReportErrorMessage.class), any(), any());
        }
    }

    // docs/specifications/trade/mu-sig-pending-setups.md: a setup is pending also while the maker waits for
    // the next message of the taker, after its daemon created the nonce shares. Ported from bisq2 PR #4992.
    @Test
    void secondTakeOfferRequestIsRejectedWhileTheMakerWaitsForTheTakersNextMessage() throws Exception {
        service.initialize().get(5, SECONDS);
        TakeOfferRequestOfNewTrade first = takeOfferRequestOfNewTrade(1000, peerNetworkId);
        TakeOfferRequestOfNewTrade second = takeOfferRequestOfNewTrade(2000, peerNetworkId);
        MuSigTrade waitingTrade = MuSigTrade.fromProto(first.trade().toProto(false).toBuilder()
                .setState(MuSigTradeState.MAKER_INITIALIZED_TRADE_AND_CREATED_NONCE_SHARES.name())
                .build());
        service.getPersistableStore().addTrade(waitingTrade);

        try (HeldExecutor ignored = holdExecutor()) {
            handleAcceptedTakeOfferRequests(second);

            assertThat(service.findProtocol(second.tradeId())).isEmpty();
            assertThat(service.wasTradeIdUsed(second.tradeId())).isFalse();
            ArgumentCaptor<MuSigReportErrorMessage> report = ArgumentCaptor.forClass(MuSigReportErrorMessage.class);
            verify(networkService).confidentialSend(report.capture(), any(), any());
            assertThat(report.getValue().getTradeId()).isEqualTo(second.tradeId());
            assertThat(report.getValue().getTradeProtocolFailure())
                    .isEqualTo(TradeProtocolFailure.SETUP_ALREADY_PENDING);
        }
    }

    // Rule 4 of docs/specifications/trade/mu-sig-pending-setups.md, the restart fallback: a stored setup has no
    // admission date, so the bound counts from the start of the service and the expiry from the earlier of the take
    // offer date and that start (rule 5). A setup whose take offer date the taker dated back still counts for the bound
    // once its expiry start has passed and before the sweep ran. After the sweep ended it, the taker can take the
    // offer again
    @Test
    void theBoundCountsOnTheAdmissionDateAndTheTakerCanTakeAgainOnceTheSweepEndedTheSetup() throws Exception {
        AtomicLong clock = new AtomicLong(System.currentTimeMillis());
        service.setClock(clock::get);
        long start = clock.get();
        long setupTtl = MuSigStepFailurePolicy.SETUP_TTL.toMillis();
        TakeOfferRequestOfNewTrade datedBack = takeOfferRequestOfNewTrade(-(setupTtl - 60_000), peerNetworkId);
        MuSigTrade waitingTrade = MuSigTrade.fromProto(datedBack.trade().toProto(false).toBuilder()
                .setState(MuSigTradeState.MAKER_INITIALIZED_TRADE_AND_CREATED_NONCE_SHARES.name())
                .build());
        service.getPersistableStore().addTrade(waitingTrade);
        service.initialize().get(5, SECONDS);
        awaitIdleExecutor();
        assertThat(waitingTrade.getTradeState())
                .isEqualTo(MuSigTradeState.MAKER_INITIALIZED_TRADE_AND_CREATED_NONCE_SHARES);
        // Past the expiry start, 2 minutes after the admission (the start of the service for a stored trade)
        clock.set(start + 120_000);

        TakeOfferRequestOfNewTrade second = takeOfferRequestOfNewTrade(-Duration.ofHours(1).toMillis(), peerNetworkId);
        try (HeldExecutor ignored = holdExecutor()) {
            handleAcceptedTakeOfferRequests(second);

            assertThat(service.findProtocol(second.tradeId())).isEmpty();
            ArgumentCaptor<MuSigReportErrorMessage> report = ArgumentCaptor.forClass(MuSigReportErrorMessage.class);
            verify(networkService).confidentialSend(report.capture(), any(), any());
            assertThat(report.getValue().getTradeId()).isEqualTo(second.tradeId());
            assertThat(report.getValue().getTradeProtocolFailure())
                    .isEqualTo(TradeProtocolFailure.SETUP_ALREADY_PENDING);
        }

        assertThat(service.sweepExpiredSetups()).containsExactly(waitingTrade.getId());
        awaitIdleExecutor();
        assertThat(waitingTrade.getTradeState()).isEqualTo(MuSigTradeState.FAILED);
        assertThat(waitingTrade.getTradeProtocolFailure()).isEqualTo(TradeProtocolFailure.SETUP_EXPIRED);
        clearInvocations(networkService);

        TakeOfferRequestOfNewTrade third = takeOfferRequestOfNewTrade(-Duration.ofHours(1).toMillis() + 1000,
                peerNetworkId);
        try (HeldExecutor ignored = holdExecutor()) {
            handleAcceptedTakeOfferRequests(third);

            assertThat(service.findProtocol(third.tradeId())).isPresent();
            verify(networkService, never()).confidentialSend(any(MuSigReportErrorMessage.class), any(), any());
        }
    }

    // Rules 4 and 5 of docs/specifications/trade/mu-sig-pending-setups.md: a setup which the maker admitted in this run
    // expires on its admission date, as the bound counts on it. A taker who dates its take back by almost SETUP_TTL
    // does not get the setup ended by the next sweep, so it cannot open a new setup of the offer each sweep interval;
    // it can take again only SETUP_TTL after the admission
    @Test
    void aTakeDatedBackDoesNotLetTheSweepEndTheAdmittedSetupBeforeTheSetupTtlOfItsAdmission() throws Exception {
        AtomicLong clock = new AtomicLong(System.currentTimeMillis());
        service.setClock(clock::get);
        long admission = clock.get();
        long setupTtl = MuSigStepFailurePolicy.SETUP_TTL.toMillis();
        TakeOfferRequestOfNewTrade datedBack = takeOfferRequestOfNewTrade(-(setupTtl - 600_000), peerNetworkId);
        MuSigTrade waitingTrade = MuSigTrade.fromProto(datedBack.trade().toProto(false).toBuilder()
                .setState(MuSigTradeState.MAKER_INITIALIZED_TRADE_AND_CREATED_NONCE_SHARES.name())
                .build());
        service.getPersistableStore().addTrade(waitingTrade);
        service.setSetupAdmissionDate(waitingTrade.getId(), admission);
        service.initialize().get(5, SECONDS);
        awaitIdleExecutor();
        // Twenty minutes after the admission, ten minutes past SETUP_TTL after the take offer date
        clock.set(admission + 1_200_000);

        assertThat(service.sweepExpiredSetups()).isEmpty();
        assertThat(waitingTrade.getTradeState())
                .isEqualTo(MuSigTradeState.MAKER_INITIALIZED_TRADE_AND_CREATED_NONCE_SHARES);
        TakeOfferRequestOfNewTrade second = takeOfferRequestOfNewTrade(-Duration.ofHours(1).toMillis(), peerNetworkId);
        try (HeldExecutor ignored = holdExecutor()) {
            handleAcceptedTakeOfferRequests(second);

            assertThat(service.findProtocol(second.tradeId())).isEmpty();
            ArgumentCaptor<MuSigReportErrorMessage> report = ArgumentCaptor.forClass(MuSigReportErrorMessage.class);
            verify(networkService).confidentialSend(report.capture(), any(), any());
            assertThat(report.getValue().getTradeId()).isEqualTo(second.tradeId());
            assertThat(report.getValue().getTradeProtocolFailure())
                    .isEqualTo(TradeProtocolFailure.SETUP_ALREADY_PENDING);
        }
        clearInvocations(networkService);

        // The stored trade of the fixture expires then as well
        clock.set(admission + setupTtl);
        assertThat(service.sweepExpiredSetups()).contains(waitingTrade.getId());
        awaitIdleExecutor();
        assertThat(waitingTrade.getTradeState()).isEqualTo(MuSigTradeState.FAILED);
        assertThat(waitingTrade.getTradeProtocolFailure()).isEqualTo(TradeProtocolFailure.SETUP_EXPIRED);
    }

    // BT-56, the maker's side: an unfunded taker ends its setup after UNFUNDED_SETUP_GRACE and reports
    // INSUFFICIENT_FUNDS. The maker's trade, which waits for message C, fails at the peer, no longer counts as a
    // pending setup, and the same taker can take the offer again at once
    @Test
    void anUnfundedTakersReportEndsTheMakersWaitingSetupAndTheTakerCanTakeAgain() throws Exception {
        TakeOfferRequestOfNewTrade first = takeOfferRequestOfNewTrade(1000, peerNetworkId);
        TakeOfferRequestOfNewTrade second = takeOfferRequestOfNewTrade(2000, peerNetworkId);
        MuSigTrade waitingTrade = MuSigTrade.fromProto(first.trade().toProto(false).toBuilder()
                .setState(MuSigTradeState.MAKER_INITIALIZED_TRADE_AND_CREATED_NONCE_SHARES.name())
                .build());
        service.getPersistableStore().addTrade(waitingTrade);
        service.initialize().get(5, SECONDS);

        service.onMessage(new MuSigReportErrorMessage("report-of-the-unfunded-taker",
                waitingTrade.getId(),
                MuSigProtocol.VERSION,
                peerNetworkId,
                myNetworkId,
                "The wallet could not fund the trade",
                "",
                TradeProtocolFailure.INSUFFICIENT_FUNDS));
        long deadline = System.nanoTime() + SECONDS.toNanos(10);
        while (waitingTrade.getTradeState() != MuSigTradeState.FAILED_AT_PEER && System.nanoTime() < deadline) {
            Thread.sleep(5);
        }
        awaitIdleExecutor();
        assertThat(waitingTrade.getTradeState()).isEqualTo(MuSigTradeState.FAILED_AT_PEER);
        assertThat(waitingTrade.getPeersTradeProtocolFailure()).isEqualTo(TradeProtocolFailure.INSUFFICIENT_FUNDS);

        try (HeldExecutor ignored = holdExecutor()) {
            handleAcceptedTakeOfferRequests(second);

            assertThat(service.findProtocol(second.tradeId())).isPresent();
            verify(networkService, never()).confidentialSend(any(MuSigReportErrorMessage.class), any(), any());
        }
    }

    // BT-56 residual (mu-sig-pending-setups.md, rule 5 and limitations), the bisq2 half: a taker which sends message A
    // and then nothing (no message C, no report) leaves the maker's setup waiting until SETUP_TTL, when the sweep ends
    // it. A take of another taker is admitted only while the spendable balance which the application reports covers
    // it; the test sets that balance itself. That the maker's musigd keeps the coins of the ended setup out of that
    // balance until it restarts is read from bisq-musig (TODO(RP-04), protocol/src/psbt.rs), not tested here
    @Test
    void aSilentTakersSetupEndsAtTheSetupTtlAndAnotherTakeStillNeedsFundsOfItsOwn() throws Exception {
        long pastSetupTtl = -(MuSigStepFailurePolicy.SETUP_TTL.toMillis() + Duration.ofHours(1).toMillis());
        TakeOfferRequestOfNewTrade silent = takeOfferRequestOfNewTrade(pastSetupTtl, peerNetworkId);
        MuSigTrade waitingTrade = MuSigTrade.fromProto(silent.trade().toProto(false).toBuilder()
                .setState(MuSigTradeState.MAKER_INITIALIZED_TRADE_AND_CREATED_NONCE_SHARES.name())
                .build());
        service.getPersistableStore().addTrade(waitingTrade);
        service.initialize().get(5, SECONDS);
        awaitIdleExecutor();

        assertThat(waitingTrade.getTradeState()).isEqualTo(MuSigTradeState.FAILED);
        assertThat(waitingTrade.getTradeProtocolFailure()).isEqualTo(TradeProtocolFailure.SETUP_EXPIRED);
        clearInvocations(networkService);

        TakeOfferRequestOfNewTrade other = takeOfferRequestOfNewTrade(2000,
                createNetworkId("other-taker-key", 9993));
        when(other.message().getPreparedTxFeeRateRange())
                .thenReturn(Optional.of(new MuSigFeeRateNegotiation.Range(1_000, 2_000)));
        MuSigContract contract = other.trade().getContract();
        long required = MuSigTakerFunding.committedSats(contract.getOffer(), contract.getCheckedBtcSideAmount(), true)
                + MuSigRedirectReserve.amount(1_000,
                DelayedPayoutTxReceiverService.redirectReceiverBound(MuSigTestTrades.SNAPSHOT.getReceivers()));
        try (HeldExecutor ignored = holdExecutor()) {
            service.onSpendableBalanceChanged(Optional.of(required - 1));
            handleTakeOfferRequestsWithTheRealFundsCheck(other);

            assertThat(service.findProtocol(other.tradeId())).isEmpty();
            ArgumentCaptor<MuSigReportErrorMessage> report = ArgumentCaptor.forClass(MuSigReportErrorMessage.class);
            verify(networkService).confidentialSend(report.capture(), any(), any());
            assertThat(report.getValue().getTradeId()).isEqualTo(other.tradeId());
            assertThat(report.getValue().getTradeProtocolFailure()).isEqualTo(TradeProtocolFailure.OFFER_NOT_AVAILABLE);
        }
    }

    // BT-56 residual, the report-and-retake cycle (mu-sig-pending-setups.md, limitations): two setups of a taker which
    // ended with its failure report do not stop a third take of the same offer by the same taker profile. Each setup
    // lets the maker's musigd reserve coins until it restarts (RP-04). The test pins that the ended setups are not
    // counted as pending; it does not show that no bound exists, as a bound above two or one on the admission date
    // (which the stored trades lack after a restart) would leave it green
    @Test
    void aTakerWhoseEarlierSetupsOfTheOfferEndedWithItsReportCanTakeItAgain() throws Exception {
        for (long takeOfferDateOffset : List.of(1000L, 2000L)) {
            TakeOfferRequestOfNewTrade ended = takeOfferRequestOfNewTrade(takeOfferDateOffset, peerNetworkId);
            service.getPersistableStore().addTrade(MuSigTrade.fromProto(ended.trade().toProto(false).toBuilder()
                    .setState(MuSigTradeState.FAILED_AT_PEER.name())
                    .build()));
        }
        service.initialize().get(5, SECONDS);
        awaitIdleExecutor();
        TakeOfferRequestOfNewTrade next = takeOfferRequestOfNewTrade(3000, peerNetworkId);

        try (HeldExecutor ignored = holdExecutor()) {
            handleAcceptedTakeOfferRequests(next);

            assertThat(service.findProtocol(next.tradeId())).isPresent();
            verify(networkService, never()).confidentialSend(any(MuSigReportErrorMessage.class), any(), any());
        }
    }

    // BT-55 through the admission (take-offer.md, maker funds check): the balance which the application passed reaches
    // the check. A maker whose wallet cannot fund the setup rejects the request with OFFER_NOT_AVAILABLE before any
    // trade exists; with enough funds, or without a reported balance, it admits the request
    @Test
    void aMakerWhoseWalletCannotFundTheSetupRejectsTheRequestBeforeAnyTrade() throws Exception {
        service.initialize().get(5, SECONDS);
        TakeOfferRequestOfNewTrade unfunded = takeOfferRequestOfNewTrade(1000, peerNetworkId);
        TakeOfferRequestOfNewTrade funded = takeOfferRequestOfNewTrade(2000, createNetworkId("funded-taker-key", 9995));
        TakeOfferRequestOfNewTrade unknownBalance = takeOfferRequestOfNewTrade(3000,
                createNetworkId("unknown-balance-taker-key", 9994));
        for (TakeOfferRequestOfNewTrade request : List.of(unfunded, funded, unknownBalance)) {
            when(request.message().getPreparedTxFeeRateRange())
                    .thenReturn(Optional.of(new MuSigFeeRateNegotiation.Range(1_000, 2_000)));
        }
        MuSigContract contract = unfunded.trade().getContract();
        long required = MuSigTakerFunding.committedSats(contract.getOffer(), contract.getCheckedBtcSideAmount(), true)
                + MuSigRedirectReserve.amount(1_000,
                DelayedPayoutTxReceiverService.redirectReceiverBound(MuSigTestTrades.SNAPSHOT.getReceivers()));

        try (HeldExecutor ignored = holdExecutor()) {
            service.onSpendableBalanceChanged(Optional.of(required - 1));
            handleTakeOfferRequestsWithTheRealFundsCheck(unfunded);
            service.onSpendableBalanceChanged(Optional.of(required));
            handleTakeOfferRequestsWithTheRealFundsCheck(funded);
            service.onSpendableBalanceChanged(Optional.empty());
            handleTakeOfferRequestsWithTheRealFundsCheck(unknownBalance);

            assertThat(service.findProtocol(unfunded.tradeId())).isEmpty();
            assertThat(service.wasTradeIdUsed(unfunded.tradeId())).isFalse();
            ArgumentCaptor<MuSigReportErrorMessage> report = ArgumentCaptor.forClass(MuSigReportErrorMessage.class);
            verify(networkService).confidentialSend(report.capture(), any(), any());
            assertThat(report.getValue().getTradeId()).isEqualTo(unfunded.tradeId());
            assertThat(report.getValue().getTradeProtocolFailure()).isEqualTo(TradeProtocolFailure.OFFER_NOT_AVAILABLE);
            assertThat(service.findProtocol(funded.tradeId())).isPresent();
            assertThat(service.findProtocol(unknownBalance.tradeId())).isPresent();
        }
    }

    // As handleAcceptedTakeOfferRequests, but the funds check is the real one. The other checks pass
    private void handleTakeOfferRequestsWithTheRealFundsCheck(TakeOfferRequestOfNewTrade request) {
        try (MockedStatic<MuSigTakeOfferRequestValidator> validator =
                     mockStatic(MuSigTakeOfferRequestValidator.class, CALLS_REAL_METHODS)) {
            validator.when(() -> MuSigTakeOfferRequestValidator.validateProtocolVersion(any())).thenAnswer(i -> null);
            validator.when(() -> MuSigTakeOfferRequestValidator.validateIdentity(any(), any())).thenAnswer(i -> null);
            validator.when(() -> MuSigTakeOfferRequestValidator.validateTakerProfileKnown(any(), any()))
                    .thenAnswer(i -> null);
            validator.when(() -> MuSigTakeOfferRequestValidator.validateEconomics(any(), any(), any(), any(), any(),
                    any(), anyLong())).thenAnswer(i -> null);
            validator.when(() -> MuSigTakeOfferRequestValidator.validateFeeRateRanges(any())).thenAnswer(i -> null);
            validator.when(() -> MuSigTakeOfferRequestValidator.validateBurningmanSnapshot(any(), any()))
                    .thenReturn(MuSigTestTrades.SNAPSHOT);
            validator.when(() -> MuSigTakeOfferRequestValidator.validateOffer(any(), any())).thenReturn(request.offer());
            service.onMessage(request.message());
        }
    }

    // As handleAcceptedTakeOfferRequests, but the economics check only the age of the take offer date, with the clock
    // which the service passes (mu-sig-pending-setups.md rule 6)
    private void handleTakeOfferRequestsWithTheRealAgeCheck(TakeOfferRequestOfNewTrade request) {
        try (MockedStatic<MuSigTakeOfferRequestValidator> validator =
                     mockStatic(MuSigTakeOfferRequestValidator.class, CALLS_REAL_METHODS)) {
            validator.when(() -> MuSigTakeOfferRequestValidator.validateProtocolVersion(any())).thenAnswer(i -> null);
            validator.when(() -> MuSigTakeOfferRequestValidator.validateIdentity(any(), any())).thenAnswer(i -> null);
            validator.when(() -> MuSigTakeOfferRequestValidator.validateTakerProfileKnown(any(), any()))
                    .thenAnswer(i -> null);
            validator.when(() -> MuSigTakeOfferRequestValidator.validateEconomics(any(), any(), any(), any(), any(),
                    any(), anyLong())).thenAnswer(invocation -> {
                SetupTradeMessage_A message = invocation.getArgument(4);
                long now = invocation.getArgument(6);
                MuSigTakeOfferRequestValidator.validateSetupNotExpired(message.getContract(), now);
                return null;
            });
            validator.when(() -> MuSigTakeOfferRequestValidator.validateFeeRateRanges(any())).thenAnswer(i -> null);
            validator.when(() -> MuSigTakeOfferRequestValidator.validateBurningmanSnapshot(any(), any()))
                    .thenReturn(MuSigTestTrades.SNAPSHOT);
            validator.when(() -> MuSigTakeOfferRequestValidator.validateOffer(any(), any())).thenReturn(request.offer());
            validator.when(() -> MuSigTakeOfferRequestValidator.validateMakerFunds(any(), any(), any(), any()))
                    .thenAnswer(i -> null);
            service.onMessage(request.message());
        }
    }

    // Rule 7 of docs/specifications/trade/mu-sig-pending-setups.md runs only at the start: a trade which the maker
    // creates later waits in INIT for its step, also across a later resume of the trades
    @Test
    void aTradeInInitCreatedAfterTheStartIsNotEndedByALaterResume() throws Exception {
        service.initialize().get(5, SECONDS);
        awaitIdleExecutor();
        TakeOfferRequestOfNewTrade request = takeOfferRequestOfNewTrade(1000, peerNetworkId);

        try (HeldExecutor ignored = holdExecutor()) {
            handleAcceptedTakeOfferRequests(request);
            assertThat(service.findOpenTrade(request.tradeId()).orElseThrow().getTradeState())
                    .isEqualTo(MuSigTradeState.INIT);
            service.resumeTrades("test");
        }
        awaitIdleExecutor();

        // The step of the request runs and fails on its own check, as the mocked request carries no fee rate range:
        // one report with that failure, not an end as an expired setup
        MuSigTrade created = service.findOpenTrade(request.tradeId()).orElseThrow();
        assertThat(created.getTradeState()).isEqualTo(MuSigTradeState.FAILED);
        assertThat(created.getTradeProtocolFailure()).isEqualTo(TradeProtocolFailure.FEE_RATE_NOT_AGREED);
        ArgumentCaptor<MuSigReportErrorMessage> report = ArgumentCaptor.forClass(MuSigReportErrorMessage.class);
        verify(networkService, times(1)).confidentialSend(report.capture(), any(), any());
        assertThat(report.getValue().getTradeProtocolFailure()).isEqualTo(TradeProtocolFailure.FEE_RATE_NOT_AGREED);
    }

    // Rule 6 of docs/specifications/trade/mu-sig-pending-setups.md: a request already SETUP_TTL old by the maker's clock
    // creates no trade and no protocol, so no daemon call, and its taker gets one report. 1 ms younger it is admitted
    @Test
    void aTakeOfferRequestOfTheSetupTtlAgoIsRejectedAsExpiredBeforeAnyTrade() throws Exception {
        AtomicLong clock = new AtomicLong(trade.getContract().getTakeOfferDate());
        service.setClock(clock::get);
        service.initialize().get(5, SECONDS);
        awaitIdleExecutor();
        long setupTtl = MuSigStepFailurePolicy.SETUP_TTL.toMillis();
        TakeOfferRequestOfNewTrade expired = takeOfferRequestOfNewTrade(-setupTtl, peerNetworkId);
        TakeOfferRequestOfNewTrade justInTime = takeOfferRequestOfNewTrade(-setupTtl + 1, peerNetworkId,
                "another-offer");

        try (HeldExecutor ignored = holdExecutor()) {
            handleTakeOfferRequestsWithTheRealAgeCheck(expired);

            assertThat(service.findProtocol(expired.tradeId())).isEmpty();
            assertThat(service.findOpenTrade(expired.tradeId())).isEmpty();
            assertThat(service.wasTradeIdUsed(expired.tradeId())).isFalse();
            ArgumentCaptor<MuSigReportErrorMessage> report = ArgumentCaptor.forClass(MuSigReportErrorMessage.class);
            verify(networkService, times(1)).confidentialSend(report.capture(), any(), any());
            assertThat(report.getValue().getTradeId()).isEqualTo(expired.tradeId());
            assertThat(report.getValue().getTradeProtocolFailure()).isEqualTo(TradeProtocolFailure.SETUP_EXPIRED);
            clearInvocations(networkService);

            handleTakeOfferRequestsWithTheRealAgeCheck(justInTime);

            assertThat(service.findProtocol(justInTime.tradeId())).isPresent();
            verify(networkService, never()).confidentialSend(any(MuSigReportErrorMessage.class), any(), any());
        }
    }

    // A copy of the request of an existing trade is dropped before the validation, also once its date is older than
    // SETUP_TTL: a report would fail the taker's trade, which rule 5 ends on each side
    @Test
    void anOldCopyOfTheTakeOfferRequestOfAnExistingTradeIsDroppedWithoutAReport() throws Exception {
        AtomicLong clock = new AtomicLong(trade.getContract().getTakeOfferDate());
        service.setClock(clock::get);
        service.initialize().get(5, SECONDS);
        awaitIdleExecutor();
        clock.addAndGet(MuSigStepFailurePolicy.SETUP_TTL.toMillis() + 1000);
        stubTheMakerOfTheOffer("my-account");
        SetupTradeMessage_A copy = mock(SetupTradeMessage_A.class);
        when(copy.getTradeId()).thenReturn(trade.getId());
        when(copy.getSender()).thenReturn(peerNetworkId);
        when(copy.getReceiver()).thenReturn(myNetworkId);
        when(copy.getContract()).thenReturn(trade.getContract());

        try (MockedStatic<MuSigTakeOfferRequestValidator> validator =
                     mockStatic(MuSigTakeOfferRequestValidator.class, CALLS_REAL_METHODS)) {
            service.onMessage(copy);
            validator.verify(() -> MuSigTakeOfferRequestValidator.validateEconomics(any(), any(), any(), any(),
                    any(), any(), anyLong()), never());
        }
        awaitIdleExecutor();

        verify(networkService, never()).confidentialSend(any(MuSigReportErrorMessage.class), any(), any());
    }

    // Rule 2 of docs/specifications/trade/mu-sig-pending-setups.md: the bound is per offer. Ported from bisq2 PR #4992.
    @Test
    void takerCanTakeAnotherOfferWhileASetupIsPending() throws Exception {
        service.initialize().get(5, SECONDS);
        TakeOfferRequestOfNewTrade first = takeOfferRequestOfNewTrade(1000, peerNetworkId);
        TakeOfferRequestOfNewTrade second = takeOfferRequestOfNewTrade(2000, peerNetworkId, "another-offer");
        assertThat(second.offer().getId()).isNotEqualTo(first.offer().getId());

        try (HeldExecutor ignored = holdExecutor()) {
            handleAcceptedTakeOfferRequests(first, second);

            assertThat(service.findProtocol(first.tradeId())).isPresent();
            assertThat(service.findProtocol(second.tradeId())).isPresent();
            verify(networkService, never()).confidentialSend(any(MuSigReportErrorMessage.class), any(), any());
        }
    }

    // Rule 2 of docs/specifications/trade/mu-sig-pending-setups.md: a failed setup is no longer pending. The handler of
    // the request fails the first setup here, as the request of the test is not complete.
    @Test
    void takerCanTakeTheOfferAgainAfterItsSetupFailed() throws Exception {
        service.initialize().get(5, SECONDS);
        TakeOfferRequestOfNewTrade first = takeOfferRequestOfNewTrade(1000, peerNetworkId);
        TakeOfferRequestOfNewTrade second = takeOfferRequestOfNewTrade(2000, peerNetworkId);
        handleAcceptedTakeOfferRequests(first);
        awaitIdleExecutor();
        assertThat(service.findOpenTrade(first.tradeId()).orElseThrow().getTradeState())
                .isEqualTo(MuSigTradeState.FAILED);

        try (HeldExecutor ignored = holdExecutor()) {
            handleAcceptedTakeOfferRequests(second);

            assertThat(service.findProtocol(second.tradeId())).isPresent();
            verify(networkService, never()).confidentialSend(argThat(message -> message instanceof MuSigReportErrorMessage
                    && ((MuSigReportErrorMessage) message).getTradeId().equals(second.tradeId())), any(), any());
        }
    }

    // Occupies every worker, so that the tasks submitted meanwhile wait in the executor queue
    private HeldExecutor holdExecutor() throws Exception {
        ThreadPoolExecutor executor = (ThreadPoolExecutor) service.getExecutor();
        int workers = executor.getMaximumPoolSize();
        CountDownLatch running = new CountDownLatch(workers);
        CountDownLatch release = new CountDownLatch(1);
        for (int i = 0; i < workers; i++) {
            executor.execute(() -> {
                running.countDown();
                try {
                    release.await(10, SECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            });
        }
        assertThat(running.await(10, SECONDS)).isTrue();
        return release::countDown;
    }

    private interface HeldExecutor extends AutoCloseable {
        @Override
        void close();
    }

    // The service validates a request in the thread which delivers it. A static mock applies only in its own thread.
    private void handleAcceptedTakeOfferRequests(TakeOfferRequestOfNewTrade... requests) throws Exception {
        try (MockedStatic<MuSigTakeOfferRequestValidator> validator =
                     mockStatic(MuSigTakeOfferRequestValidator.class)) {
            validator.when(() -> MuSigTakeOfferRequestValidator.validateBurningmanSnapshot(any(), any()))
                    .thenReturn(MuSigTestTrades.SNAPSHOT);
            for (TakeOfferRequestOfNewTrade request : requests) {
                validator.when(() -> MuSigTakeOfferRequestValidator.validateOffer(any(), any()))
                        .thenReturn(request.offer());
                service.onMessage(request.message());
            }
        }
    }


    // Waits until no trade task waits or runs, including the tasks which the tasks submit
    private void awaitIdleExecutor() throws Exception {
        service.awaitTradeTasks(Duration.ofSeconds(10));
    }

    // The protocol handles the messages in tasks on the executor of the service, so we wait, with a deadline, for the
    // result in the trade and in the pending messages.
    private void assertErrorReportReachesTheProtocol() throws InterruptedException {
        long deadline = System.nanoTime() + SECONDS.toNanos(10);
        while ((trade.getTradeState() != MuSigTradeState.FAILED_AT_PEER || !service.getPendingTradeMessages().isEmpty())
                && System.nanoTime() < deadline) {
            Thread.sleep(5);
        }
        assertThat(trade.getTradeState()).isEqualTo(MuSigTradeState.FAILED_AT_PEER);
        assertThat(service.getPendingTradeMessages().isEmpty()).isTrue();
    }

    // Returns when the thread has finished, or when it waits for a monitor or lock which the owner thread holds
    private static void awaitFinishedOrWaitingFor(Thread thread, Thread owner) throws InterruptedException {
        long deadline = System.nanoTime() + SECONDS.toNanos(10);
        while (System.nanoTime() < deadline) {
            if (!thread.isAlive()) {
                return;
            }
            ThreadInfo info = ManagementFactory.getThreadMXBean().getThreadInfo(thread.threadId());
            if (info != null && info.getLockOwnerId() == owner.threadId()) {
                return;
            }
            Thread.sleep(5);
        }
        throw new AssertionError(thread.getName() + " neither finished nor waited for " + owner.getName());
    }

    private interface Task {
        void run() throws Exception;
    }

    // A started thread whose failure the test reports
    private static final class TestThread {
        private final Thread thread;
        private final AtomicReference<Throwable> failure = new AtomicReference<>();

        private TestThread(String name, Task task) {
            thread = new Thread(() -> {
                try {
                    task.run();
                } catch (Throwable throwable) {
                    failure.set(throwable);
                }
            }, name);
            thread.start();
        }

        private void join() throws InterruptedException {
            thread.join(SECONDS.toMillis(10));
            assertThat(thread.isAlive()).as(thread.getName() + " has finished").isFalse();
            assertThat(failure.get()).as(thread.getName() + " has not failed").isNull();
        }
    }

    private MuSigReportErrorMessage reportErrorMessage() {
        return reportErrorMessage(peerNetworkId);
    }

    private MuSigReportErrorMessage reportErrorMessage(NetworkId sender) {
        return new MuSigReportErrorMessage("report-of-" + sender.getPubKey().getKeyId(),
                trade.getId(),
                MuSigProtocol.VERSION,
                sender,
                myNetworkId,
                "The peer reported a trade failure",
                "",
                TradeProtocolFailure.UNKNOWN);
    }

    // The protocol of the seller as maker accepts this message only after the deposit confirmation, so in the first
    // state it keeps the message for later and does not change the trade
    private PaymentInitiatedMessage_E paymentInitiatedMessage(String messageId) {
        return paymentInitiatedMessage(messageId, trade.getId());
    }

    private PaymentInitiatedMessage_E paymentInitiatedMessage(String messageId, String tradeId) {
        return new PaymentInitiatedMessage_E(messageId, tradeId, MuSigProtocol.VERSION, peerNetworkId, myNetworkId,
                new byte[32]);
    }

    // A take offer request of the peer for a new trade of a new offer. Its take offer date differs from the one of the
    // stored trade, so the request creates a new trade. The maker finds its identity, its user identity and the account
    // of the offer, as a real maker does.
    private TakeOfferRequestOfNewTrade takeOfferRequestOfNewTrade() {
        return takeOfferRequestOfNewTrade(1000, peerNetworkId);
    }

    // takeOfferDateOffset gives the take offer date relative to the stored trade, and so the trade ID
    private TakeOfferRequestOfNewTrade takeOfferRequestOfNewTrade(long takeOfferDateOffset, NetworkId taker) {
        return takeOfferRequestOfNewTrade(takeOfferDateOffset, taker, "take-offer-request-test-offer");
    }

    private TakeOfferRequestOfNewTrade takeOfferRequestOfNewTrade(long takeOfferDateOffset,
                                                                  NetworkId taker,
                                                                  String offerId) {
        String accountId = "my-account";
        AccountOption accountOption = new AccountOption(PAYMENT_METHOD,
                OfferOptionUtil.createdSaltedAccountId(accountId, offerId),
                Optional.empty(),
                List.of(),
                Optional.empty(),
                List.of(),
                new byte[20]);
        MuSigOffer offer = createOffer(offerId, List.of(new CollateralOption(0.25, 0.25), accountOption));
        return takeOfferRequestOfNewTrade(takeOfferDateOffset, taker, offer);
    }

    // A further request for the same offer instance; a new instance would have another date and so differ from it
    private TakeOfferRequestOfNewTrade takeOfferRequestOfNewTrade(long takeOfferDateOffset,
                                                                  NetworkId taker,
                                                                  MuSigOffer offer) {
        String accountId = "my-account";
        MuSigTrade requestedTrade = createSellerAsMakerTrade(offer,
                trade.getContract().getTakeOfferDate() + takeOfferDateOffset, taker);
        stubTheMakerOfTheOffer(accountId);
        SetupTradeMessage_A request = mock(SetupTradeMessage_A.class);
        when(request.getTradeId()).thenReturn(requestedTrade.getId());
        when(request.getSender()).thenReturn(taker);
        when(request.getReceiver()).thenReturn(myNetworkId);
        when(request.getContract()).thenReturn(requestedTrade.getContract());
        when(request.getProtocolVersion()).thenReturn(requestedTrade.getContract().getTradeProtocolVersion());
        return new TakeOfferRequestOfNewTrade(request, offer, requestedTrade);
    }

    // As an account imported from Bisq 1 with subaddresses can carry it
    private static MoneroAccountPayload moneroAccountPayloadWithPrivateViewKey() {
        return new MoneroAccountPayload("monero-payload", new byte[32], "XMR", "address", false, Optional.empty(),
                Optional.empty(), Optional.empty(), Optional.empty(), true, Optional.of("main-address"),
                Optional.of("private-view-key"), Optional.of("sub-address"), Optional.of(0), Optional.of(1));
    }

    private record TakeOfferRequestOfNewTrade(SetupTradeMessage_A message, MuSigOffer offer, MuSigTrade trade) {
        String tradeId() {
            return trade.getId();
        }
    }

    // The maker of the offer: its identity, an active user identity, and the account which the offer names
    private void stubTheMakerOfTheOffer(String accountId) {
        stubTheMakerOfTheOffer(accountId, mock(AccountPayload.class));
    }

    private void stubTheMakerOfTheOffer(String accountId, AccountPayload<?> accountPayload) {
        when(identityService.findAnyIdentityByNetworkId(myNetworkId)).thenReturn(Optional.of(identity));
        UserIdentityService userIdentityService = mock(UserIdentityService.class);
        when(userService.getUserIdentityService()).thenReturn(userIdentityService);
        when(userIdentityService.findUserIdentity(identity.getId())).thenReturn(Optional.of(mock(UserIdentity.class)));
        Account<?, ?> account = mock(Account.class);
        when(account.getId()).thenReturn(accountId);
        doReturn(accountPayload).when(account).getAccountPayload();
        AccountService accountService = mock(AccountService.class);
        doReturn(Set.of(account)).when(accountService).getAccounts(any(PaymentMethod.class));
        when(serviceProvider.getAccountService()).thenReturn(accountService);
        when(serviceProvider.getOfferService()).thenReturn(mock(OfferService.class, RETURNS_DEEP_STUBS));
    }

    // A stored maker trade which answered the take offer request and waits for message C. Not in INIT: the start ends a
    // stored maker trade in INIT without a queued message or a kept step, as it lost its take offer request
    // (mu-sig-pending-setups.md rule 7)
    private MuSigTrade createStoredSellerAsMakerTrade() throws UnresolvableProtobufException {
        MuSigOffer offer = createOffer("pending-message-handoff-test-offer", List.of(new CollateralOption(0.25, 0.25)));
        MuSigTrade created = createSellerAsMakerTrade(offer, System.currentTimeMillis());
        return MuSigTrade.fromProto(created.toProto(false).toBuilder()
                .setState(MuSigTradeState.MAKER_INITIALIZED_TRADE_AND_CREATED_NONCE_SHARES.name())
                .build());
    }

    private MuSigOffer createOffer(String offerId, List<OfferOption> offerOptions) {
        return new MuSigOffer(offerId, myNetworkId, Direction.SELL, MARKET, new BaseSideFixedAmountSpec(100_000),
                new MarketPriceSpec(), List.of(PAYMENT_METHOD), offerOptions, MuSigProtocol.VERSION);
    }

    // The public constructor stamps the version of this build, which is also the version of this node
    private static MuSigOffer offerCreatedByVersion(MuSigOffer offer, String appVersion) throws Exception {
        return MuSigOffer.fromProto(offer.toProto(false).toBuilder().setAppVersion(appVersion).build());
    }

    private static AuthorizedAlertData haltOfTrading() {
        return new AuthorizedAlertData("haltId",
                System.currentTimeMillis(),
                AlertType.EMERGENCY,
                Optional.empty(),
                Optional.of("Halt"),
                true,
                false,
                Optional.empty(),
                Optional.empty(),
                "1".repeat(40),
                false,
                Optional.empty(),
                AppType.DESKTOP);
    }

    private static AuthorizedAlertData minVersionForTrading(String minVersion) {
        return new AuthorizedAlertData("alertId",
                System.currentTimeMillis(),
                AlertType.EMERGENCY,
                Optional.empty(),
                Optional.of("Update to trade"),
                false,
                true,
                Optional.of(minVersion),
                Optional.empty(),
                "1".repeat(40),
                false,
                Optional.empty(),
                AppType.DESKTOP);
    }

    // The trade which the maker creates from a take offer request of the peer with this offer and take offer date
    private MuSigTrade createSellerAsMakerTrade(MuSigOffer offer, long takeOfferDate) {
        return createSellerAsMakerTrade(offer, takeOfferDate, peerNetworkId);
    }

    private MuSigTrade createSellerAsMakerTrade(MuSigOffer offer, long takeOfferDate, NetworkId taker) {
        MuSigContract contract = new MuSigContract(takeOfferDate, offer, taker,
                100_000, 3_500_000,
                PaymentMethodSpecUtil.createPaymentMethodSpec(PAYMENT_METHOD, MARKET.getQuoteCurrencyCode()),
                new byte[20], Optional.empty(), Optional.empty(), new MarketPriceSpec(), 0,
                MuSigTestTrades.SNAPSHOT.getHeight(), MuSigTestTrades.SNAPSHOT.getHash());
        return new MuSigTrade(contract, false, false, identity, offer, taker, myNetworkId);
    }

    private static NetworkId createNetworkId(String keyId, int port) {
        KeyPair keyPair = KeyGeneration.generateDefaultEcKeyPair();
        return new NetworkId(new AddressByTransportTypeMap(Map.of(
                TransportType.CLEAR, new ClearnetAddress("127.0.0.1", port))),
                new PubKey(keyPair.getPublic(), keyId));
    }

    private static UserProfile userProfile(NetworkId networkId, String nickname) {
        ProofOfWork proofOfWork = new ProofOfWork(networkId.getPubKey().getHash(), 0, null, 1.0, new byte[72], 0);
        return new UserProfile(1, nickname, proofOfWork, 0, networkId, "", "", "1.0.0");
    }
}

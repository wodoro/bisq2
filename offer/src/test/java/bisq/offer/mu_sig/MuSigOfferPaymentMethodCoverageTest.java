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

package bisq.offer.mu_sig;

import bisq.account.AccountService;
import bisq.account.payment_method.PaymentMethod;
import bisq.account.payment_method.PaymentMethodUtil;
import bisq.account.payment_method.fiat.FiatPaymentMethod;
import bisq.account.payment_method.fiat.FiatPaymentMethodSpec;
import bisq.account.payment_method.fiat.FiatPaymentRail;
import bisq.bonded_roles.market_price.MarketPriceService;
import bisq.common.asset.FiatCurrencyRepository;
import bisq.common.market.Market;
import bisq.common.market.MarketRepository;
import bisq.common.network.Address;
import bisq.common.network.AddressByTransportTypeMap;
import bisq.common.network.TransportType;
import bisq.identity.Identity;
import bisq.identity.IdentityService;
import bisq.network.NetworkService;
import bisq.network.identity.NetworkId;
import bisq.network.p2p.services.data.BroadcastResult;
import bisq.network.p2p.services.data.storage.DataStore;
import bisq.network.p2p.services.data.storage.DistributedDataResolver;
import bisq.network.p2p.services.data.storage.PruneExpiredEntriesService;
import bisq.network.p2p.services.data.storage.StorableTypesRegistry;
import bisq.network.p2p.services.data.storage.auth.AddAuthenticatedDataRequest;
import bisq.network.p2p.services.data.storage.auth.AuthenticatedDataRequest;
import bisq.network.p2p.services.data.storage.auth.AuthenticatedDataStorageService;
import bisq.network.p2p.services.data.storage.auth.DefaultAuthenticatedData;
import bisq.offer.Direction;
import bisq.offer.amount.spec.BaseSideFixedAmountSpec;
import bisq.offer.options.AccountOption;
import bisq.offer.options.CollateralOption;
import bisq.offer.price.spec.MarketPriceSpec;
import bisq.persistence.DbSubDirectory;
import bisq.persistence.Persistence;
import bisq.persistence.PersistenceService;
import bisq.security.keys.KeyGeneration;
import bisq.security.keys.PubKey;
import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.google.protobuf.Any;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.parallel.Isolated;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.mockito.ArgumentCaptor;
import org.slf4j.LoggerFactory;

import java.nio.file.Path;
import java.security.KeyPair;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.atLeast;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * The payment methods which the MuSig create flow can offer follow the payment method rule, so a real offer is
 * published (rule 1 of docs/specifications/offer/payment-methods.md). A stored own offer which breaks the rule loads,
 * is not published, and does not stop the republish of the other own offers (rule 5), and a persisted offer message
 * which breaks it is skipped when the network data store loads (rule 2).
 */
@Isolated("Captures the log of MuSigOfferService")
class MuSigOfferPaymentMethodCoverageTest {
    private static final String ACCOUNT_ID = "a1b2c3d4e5f6a7b8c9d0a1b2c3d4e5f6a7b8c9d0";
    private static final Market BTC_USD = MarketRepository.getUSDBitcoinMarket();

    @TempDir
    Path tempDir;

    private final Logger serviceLogger = (Logger) LoggerFactory.getLogger(MuSigOfferService.class);
    private final ListAppender<ILoggingEvent> appender = new ListAppender<>();
    private final KeyPair makerKeyPair = KeyGeneration.generateDefaultEcKeyPair();
    private final NetworkId makerNetworkId = new NetworkId(new AddressByTransportTypeMap(Map.of(TransportType.CLEAR,
            Address.from("127.0.0.1", 9999))), new PubKey(makerKeyPair.getPublic(), "maker"));
    private NetworkService networkService;
    private MyMuSigOffersService myOffersService;
    private MuSigOfferService service;

    // The create flow offers the standard account methods (PaymentMethodUtil.getStandardAccountPaymentMethods); the
    // superset getPaymentMethods and a custom method, which an account of the user can carry, are covered as well
    static Stream<Arguments> paymentMethodsOfTheCreateFlow() {
        return Stream.of(BTC_USD, new Market("BTC", "EUR", "Bitcoin", "Euro"))
                .flatMap(market -> {
                    Set<PaymentMethod<?>> methods = new LinkedHashSet<>();
                    methods.addAll(PaymentMethodUtil.getStandardAccountPaymentMethods(market.getQuoteCurrencyCode()));
                    methods.addAll(PaymentMethodUtil.getPaymentMethods(market.getQuoteCurrencyCode()));
                    methods.add(FiatPaymentMethod.fromCustomName("My local bank"));
                    return methods.stream().map(method -> Arguments.of(market, method));
                });
    }

    static Stream<PaymentMethod<?>> paymentMethodsOfMonero() {
        return PaymentMethodUtil.getPaymentMethods("XMR").stream();
    }

    @BeforeEach
    void setUp() {
        appender.start();
        serviceLogger.addAppender(appender);
        networkService = mock(NetworkService.class);
        when(networkService.publishAuthenticatedData(any(), any()))
                .thenReturn(CompletableFuture.completedFuture(mock(BroadcastResult.class)));
        IdentityService identityService = mock(IdentityService.class);
        Identity makerIdentity = mock(Identity.class, RETURNS_DEEP_STUBS);
        when(makerIdentity.getNetworkIdWithKeyPair().getKeyPair()).thenReturn(makerKeyPair);
        when(identityService.findActiveIdentityById(makerNetworkId.getId())).thenReturn(Optional.of(makerIdentity));
        myOffersService = createMyOffersService();
        service = new MuSigOfferService(new MuSigOfferbookService(networkService, identityService), myOffersService,
                mock(MarketPriceService.class), mock(AccountService.class));
    }

    @AfterEach
    void tearDown() {
        serviceLogger.detachAppender(appender);
        appender.stop();
    }

    @ParameterizedTest
    @MethodSource("paymentMethodsOfTheCreateFlow")
    void everyPaymentMethodOfTheCreateFlowIsPublished(Market market, PaymentMethod<?> paymentMethod) {
        MuSigOffer offer = offer("offer", market, paymentMethod);

        CompletableFuture<BroadcastResult> publish = service.publishAndAddOffer(offer);

        assertThat(publish).isCompleted();
        assertThat(publishedOfferIds()).containsExactly("offer");
    }

    // The rule for every fiat currency of the node, in one test, so that the test count does not depend on the
    // currency data of the JDK. A failure lists every currency and payment method which break the rule.
    @Test
    void everyPaymentMethodOfTheCreateFlowSupportsTheCurrencyOfEveryFiatMarket() {
        List<String> violations = FiatCurrencyRepository.getAllFiatCurrencyCodes().stream()
                .sorted()
                .flatMap(code -> {
                    Market market = new Market("BTC", code, "Bitcoin", code);
                    Set<PaymentMethod<?>> methods = new LinkedHashSet<>();
                    methods.addAll(PaymentMethodUtil.getStandardAccountPaymentMethods(code));
                    methods.addAll(PaymentMethodUtil.getPaymentMethods(code));
                    methods.add(FiatPaymentMethod.fromCustomName("My local bank"));
                    return methods.stream()
                            .filter(method -> !supportsMarket(offer("offer", market, method)))
                            .map(method -> code + ": " + method.getPaymentRailName());
                })
                .toList();

        assertThat(FiatCurrencyRepository.getAllFiatCurrencyCodes()).contains("USD", "EUR", "BRL");
        assertThat(violations).isEmpty();
    }

    // Below MuSigService, because the BETA policy refuses an Altcoin-Bitcoin market
    @ParameterizedTest
    @MethodSource("paymentMethodsOfMonero")
    void everyPaymentMethodOfMoneroIsPublished(PaymentMethod<?> paymentMethod) {
        MuSigOffer offer = offer("xmr-offer", MarketRepository.getXmrBtcMarket(), paymentMethod);

        assertThat(service.publishAndAddOffer(offer)).isCompleted();
        assertThat(publishedOfferIds()).containsExactly("xmr-offer");
    }

    @Test
    void storedOwnOfferWhichBreaksTheRuleLoadsAndOnlyTheOtherOffersAreRepublished() throws Exception {
        MuSigOffer zelle = offer("zelle-offer", BTC_USD, FiatPaymentMethod.fromPaymentRail(FiatPaymentRail.ZELLE));
        MuSigOffer sepaInUsd = offer("sepa-in-usd-offer", BTC_USD, FiatPaymentMethod.fromPaymentRail(FiatPaymentRail.SEPA));
        MyMuSigOffersService writer = createMyOffersService();
        writer.addOffer(zelle);
        writer.addOffer(sepaInUsd);
        byte[] written = writer.getPersistableStore().toProto(false).toByteArray();

        MyMuSigOffersStore loaded = MyMuSigOffersStore.fromProto(bisq.offer.protobuf.MyMuSigOffersStore.parseFrom(written));
        myOffersService.getPersistableStore().applyPersisted(loaded);

        assertThat(myOffersService.getActivatedOffers()).containsExactlyInAnyOrder(zelle, sepaInUsd);
        assertThat(appender.list).noneMatch(event -> event.getLevel() == Level.WARN);

        service.republishMyOffers();

        assertThat(publishedOfferIds()).containsExactly("zelle-offer");
        List<String> warnings = appender.list.stream()
                .filter(event -> event.getLevel() == Level.WARN)
                .map(ILoggingEvent::getFormattedMessage)
                .toList();
        assertThat(warnings).hasSize(1);
        assertThat(warnings.get(0)).contains("sepa-in-usd-offer").contains("quote side").doesNotContain(ACCOUNT_ID);
    }

    @Test
    void persistedOfferMessageWhichBreaksTheRuleIsSkippedAtLoad() throws Exception {
        // The same registrations as ResolverConfig of the application. Both registries accept an equal registration
        // again, so the order of the tests in this JVM does not matter.
        StorableTypesRegistry.register(MuSigOfferMessage.class, MuSigOfferMessage.META_DATA);
        DistributedDataResolver.addResolver("offer.MuSigOfferMessage", MuSigOfferMessage.class,
                MuSigOfferMessage.getResolver());
        AuthenticatedDataStorageService store = new AuthenticatedDataStorageService(new PersistenceService(tempDir),
                new PruneExpiredEntriesService(),
                "store",
                MuSigOfferMessage.class.getSimpleName());
        MuSigOffer zelle = offer("zelle-offer", BTC_USD, FiatPaymentMethod.fromPaymentRail(FiatPaymentRail.ZELLE));
        MuSigOffer stillZelle = offer("still-zelle-offer", BTC_USD, FiatPaymentMethod.fromPaymentRail(FiatPaymentRail.ZELLE));
        AddAuthenticatedDataRequest kept = AddAuthenticatedDataRequest.from(store,
                new DefaultAuthenticatedData(new MuSigOfferMessage(zelle)), makerKeyPair);
        AddAuthenticatedDataRequest changed = AddAuthenticatedDataRequest.from(store,
                new DefaultAuthenticatedData(new MuSigOfferMessage(stillZelle)), makerKeyPair);
        assertThat(store.add(kept).isSuccess()).isTrue();
        assertThat(store.add(changed).isSuccess()).isTrue();

        // The persisted store as a node without the rule could have written it: one offer has SEPA in BTC/USD
        bisq.network.protobuf.DataStore.Builder persisted = store.getPersistableStore().toProto(false).toBuilder();
        for (int i = 0; i < persisted.getMapEntriesCount(); i++) {
            var authenticatedData = persisted.getMapEntriesBuilder(i)
                    .getValueBuilder()
                    .getAddAuthenticatedDataRequestBuilder()
                    .getAuthenticatedSequentialDataBuilder()
                    .getAuthenticatedDataBuilder();
            var message = authenticatedData.getDistributedData().unpack(bisq.offer.protobuf.MuSigOfferMessage.class);
            if (message.getOffer().getId().equals("still-zelle-offer")) {
                bisq.offer.protobuf.MuSigOfferMessage.Builder sepa = message.toBuilder();
                sepa.getOfferBuilder()
                        .clearQuoteSidePaymentSpecs()
                        .addQuoteSidePaymentSpecs(new FiatPaymentMethodSpec(
                                FiatPaymentMethod.fromPaymentRail(FiatPaymentRail.SEPA)).toProto(false));
                authenticatedData.setDistributedData(Any.pack(sepa.build()));
            }
        }

        @SuppressWarnings("unchecked")
        DataStore<AuthenticatedDataRequest> loaded = (DataStore<AuthenticatedDataRequest>) DataStore.fromProto(
                bisq.network.protobuf.DataStore.parseFrom(persisted.build().toByteArray()));

        assertThat(loaded.getMap()).containsOnlyKeys(kept.getStorageKey());
        // The adds above queue writes of the store to tempDir on the single persistence executor. Joining one more
        // write waits for them, so that no write runs while JUnit deletes tempDir.
        store.getPersistence().persistAsync(store.getPersistableStore().getClone()).join();
    }

    private static boolean supportsMarket(MuSigOffer offer) {
        try {
            offer.verifyPaymentMethodsSupportMarket();
            return true;
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    private Set<String> publishedOfferIds() {
        ArgumentCaptor<MuSigOfferMessage> captor = ArgumentCaptor.forClass(MuSigOfferMessage.class);
        verify(networkService, atLeast(0)).publishAuthenticatedData(captor.capture(), any());
        return captor.getAllValues().stream().map(message -> message.getOffer().getId()).collect(Collectors.toSet());
    }

    private MuSigOffer offer(String offerId, Market market, PaymentMethod<?> paymentMethod) {
        long amount = market.isBaseCurrencyBitcoin() ? 1_000_000L : 1_000_000_000_000L;
        return new MuSigOffer(offerId,
                makerNetworkId,
                Direction.SELL,
                market,
                new BaseSideFixedAmountSpec(amount),
                new MarketPriceSpec(),
                List.of(paymentMethod),
                List.of(new CollateralOption(0.25, 0.25),
                        new AccountOption(paymentMethod, ACCOUNT_ID, Optional.empty(), List.of(), Optional.empty(),
                                List.of(), new byte[20])),
                "1.0.0");
    }

    private static MyMuSigOffersService createMyOffersService() {
        PersistenceService persistenceService = mock(PersistenceService.class);
        @SuppressWarnings("unchecked")
        Persistence<MyMuSigOffersStore> persistence = mock(Persistence.class);
        when(persistence.persistAsync(any(MyMuSigOffersStore.class)))
                .thenReturn(CompletableFuture.completedFuture(null));
        when(persistenceService.getOrCreatePersistence(any(), eq(DbSubDirectory.PRIVATE),
                any(MyMuSigOffersStore.class)))
                .thenReturn(persistence);
        return new MyMuSigOffersService(persistenceService);
    }
}

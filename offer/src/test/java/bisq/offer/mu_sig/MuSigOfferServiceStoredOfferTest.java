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
import bisq.account.payment_method.fiat.FiatPaymentMethod;
import bisq.account.payment_method.fiat.FiatPaymentRail;
import bisq.bonded_roles.market_price.MarketPriceService;
import bisq.common.market.Market;
import bisq.common.monetary.Coin;
import bisq.common.monetary.Fiat;
import bisq.common.monetary.PriceQuote;
import bisq.common.network.Address;
import bisq.common.network.AddressByTransportTypeMap;
import bisq.common.network.TransportType;
import bisq.identity.Identity;
import bisq.identity.IdentityService;
import bisq.network.NetworkService;
import bisq.network.identity.NetworkId;
import bisq.network.p2p.services.data.BroadcastResult;
import bisq.network.p2p.services.data.storage.auth.DefaultAuthenticatedData;
import bisq.offer.Direction;
import bisq.offer.amount.spec.BaseSideFixedAmountSpec;
import bisq.offer.options.AccountOption;
import bisq.offer.options.CollateralOption;
import bisq.offer.price.spec.FixPriceSpec;
import bisq.offer.price.spec.MarketPriceSpec;
import bisq.offer.price.spec.PriceSpec;
import bisq.persistence.DbSubDirectory;
import bisq.persistence.Persistence;
import bisq.persistence.PersistenceService;
import bisq.security.keys.KeyGeneration;
import bisq.security.keys.PubKey;
import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Isolated;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.ArgumentCaptor;
import org.slf4j.LoggerFactory;

import java.security.KeyPair;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.function.Supplier;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.atLeast;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * A stored own offer which an offer message refuses, because it breaks the payment method rule (rule 5 of
 * docs/specifications/offer/payment-methods.md) or has a fixed price which is not canonical (rule 5 of
 * docs/specifications/offer/fixed-price.md), can still be removed, deactivated and withdrawn, and does not stop the
 * withdraw of the other own offers. The offerbook service is real; the network and the identities are fakes,
 * and the maker identity is active.
 */
@Isolated("Captures the log of MuSigOfferService")
class MuSigOfferServiceStoredOfferTest {
    private static final Market BTC_USD = new Market("BTC", "USD", "Bitcoin", "US Dollar");
    // A string of the account option of the offer: no log line may contain it
    private static final String ACCOUNT_ID = "a1b2c3d4e5f6a7b8c9d0a1b2c3d4e5f6a7b8c9d0";

    enum Breakage {
        PAYMENT_METHOD_OF_ANOTHER_CURRENCY("quote side"),
        FIXED_PRICE_NOT_CANONICAL("canonical");

        private final String ruleMessage;

        Breakage(String ruleMessage) {
            this.ruleMessage = ruleMessage;
        }
    }

    private final Logger serviceLogger = (Logger) LoggerFactory.getLogger(MuSigOfferService.class);
    private final ListAppender<ILoggingEvent> appender = new ListAppender<>();
    private final NetworkId makerNetworkId = createNetworkId();
    private NetworkService networkService;
    private MuSigOfferbookService offerbookService;
    private MyMuSigOffersService myOffersService;
    private MuSigOfferService service;

    @BeforeEach
    void setUp() {
        appender.start();
        serviceLogger.addAppender(appender);
        networkService = mock(NetworkService.class);
        when(networkService.removeAuthenticatedData(any(), any()))
                .thenReturn(CompletableFuture.completedFuture(mock(BroadcastResult.class)));
        when(networkService.publishAuthenticatedData(any(), any()))
                .thenReturn(CompletableFuture.completedFuture(mock(BroadcastResult.class)));
        when(networkService.refreshAuthenticatedData(any(), any()))
                .thenReturn(CompletableFuture.completedFuture(mock(BroadcastResult.class)));
        IdentityService identityService = mock(IdentityService.class);
        Identity makerIdentity = mock(Identity.class, RETURNS_DEEP_STUBS);
        KeyPair keyPair = KeyGeneration.generateDefaultEcKeyPair();
        when(makerIdentity.getNetworkIdWithKeyPair().getKeyPair()).thenReturn(keyPair);
        when(identityService.findActiveIdentityById(makerNetworkId.getId())).thenReturn(Optional.of(makerIdentity));
        offerbookService = new MuSigOfferbookService(networkService, identityService);
        myOffersService = createMyOffersService();
        service = new MuSigOfferService(offerbookService, myOffersService, mock(MarketPriceService.class),
                mock(AccountService.class));
    }

    @AfterEach
    void tearDown() {
        serviceLogger.detachAppender(appender);
        appender.stop();
    }

    @ParameterizedTest
    @EnumSource(Breakage.class)
    void withdrawRemovesTheOtherOwnOffersAndFailsWithoutThrowing(Breakage breakage) {
        MuSigOffer first = offer("first-offer", FiatPaymentRail.ZELLE, new MarketPriceSpec());
        MuSigOffer broken = brokenOffer(breakage);
        MuSigOffer last = offer("last-offer", FiatPaymentRail.ZELLE, new MarketPriceSpec());
        List.of(first, broken, last).forEach(myOffersService::addOffer);

        CompletableFuture<List<BroadcastResult>> withdraw =
                assertDoesNotThrowAndGet(() -> service.withdrawMyOffersFromNetwork());

        assertThat(withdraw).isCompletedExceptionally();
        assertThat(removedOfferIds()).containsExactlyInAnyOrder("first-offer", "last-offer");
        assertOneWarning(broken.getId(), breakage);
        assertThat(myOffersService.getActivatedOffers()).containsExactlyInAnyOrder(first, broken, last);
    }

    @ParameterizedTest
    @EnumSource(Breakage.class)
    void removeTakesTheOfferOutOfMyOffersAndFailsWithoutThrowing(Breakage breakage) {
        MuSigOffer broken = brokenOffer(breakage);
        myOffersService.addOffer(broken);

        CompletableFuture<BroadcastResult> remove = assertDoesNotThrowAndGet(() -> service.removeOffer(broken));

        assertThat(remove).isCompletedExceptionally();
        assertThat(myOffersService.getOffers()).isEmpty();
        assertThat(removedOfferIds()).isEmpty();
        assertOneWarning(broken.getId(), breakage);
    }

    @ParameterizedTest
    @EnumSource(Breakage.class)
    void deactivateKeepsTheOfferAndFailsWithoutThrowing(Breakage breakage) {
        MuSigOffer broken = brokenOffer(breakage);
        myOffersService.addOffer(broken);

        CompletableFuture<BroadcastResult> deactivate = assertDoesNotThrowAndGet(() -> service.deactivateOffer(broken));

        assertThat(deactivate).isCompletedExceptionally();
        assertThat(myOffersService.getOffers()).containsExactly(broken);
        assertThat(myOffersService.getActivatedOffers()).isEmpty();
        assertOneWarning(broken.getId(), breakage);
    }

    @ParameterizedTest
    @EnumSource(Breakage.class)
    void activateOfAnOfferWhichTheMessageRefusesKeepsItDeactivatedAndFailsWithoutThrowing(Breakage breakage) {
        MuSigOffer broken = brokenOffer(breakage);
        myOffersService.addOffer(broken);
        myOffersService.deactivateOffer(broken);

        CompletableFuture<BroadcastResult> activate = assertDoesNotThrowAndGet(() -> service.activateOffer(broken));

        assertThat(activate).isCompletedExceptionally();
        assertThat(myOffersService.getOffers()).containsExactly(broken);
        assertThat(myOffersService.getActivatedOffers()).isEmpty();
        verify(networkService, never()).publishAuthenticatedData(any(), any());
    }

    // The republish runs every hour, so a failure which repeats is a warning only the first time in a row
    @ParameterizedTest
    @EnumSource(Breakage.class)
    void repeatedRepublishFailuresOfAStoredOfferWarnOnce(Breakage breakage) {
        MuSigOffer broken = brokenOffer(breakage);
        myOffersService.addOffer(broken);

        service.republishMyOffers();
        service.republishMyOffers();
        service.republishMyOffers();

        assertOneWarning(broken.getId(), breakage);
        verify(networkService, never()).publishAuthenticatedData(any(), any());
        // Only a refusal by the account rule removes an earlier copy of the offer from the network
        verify(networkService, never()).removeAuthenticatedData(any(), any());
    }

    // A success ends the run of failures, so the next failure is a warning again
    @Test
    void aRepublishFailureAfterASuccessWarnsAgain() {
        MuSigOffer offer = offer("flaky-offer", FiatPaymentRail.ZELLE, new MarketPriceSpec());
        myOffersService.addOffer(offer);
        when(networkService.publishAuthenticatedData(any(), any()))
                .thenReturn(CompletableFuture.failedFuture(new RuntimeException("network down")))
                .thenReturn(CompletableFuture.completedFuture(mock(BroadcastResult.class)))
                .thenReturn(CompletableFuture.failedFuture(new RuntimeException("network down")));

        service.republishMyOffers();
        service.republishMyOffers();
        service.republishMyOffers();

        assertThat(appender.list.stream().filter(event -> event.getLevel() == Level.WARN)).hasSize(2);
        // A failed broadcast does not withdraw the offer from the network
        verify(networkService, never()).removeAuthenticatedData(any(), any());
    }

    @Test
    void activateOfAValidOfferActivatesAndPublishesIt() {
        MuSigOffer valid = offer("valid-offer", FiatPaymentRail.ZELLE, new MarketPriceSpec());
        myOffersService.addOffer(valid);
        myOffersService.deactivateOffer(valid);

        assertThat(service.activateOffer(valid)).isCompleted();
        assertThat(myOffersService.getActivatedOffers()).containsExactly(valid);
        verify(networkService).publishAuthenticatedData(any(), any());
    }

    // The contract of publishAndAddOffer: a failed future means the offer was added and not published. The check
    // before the add is MuSigTradeService.verifyOfferCanBePublished, which refuses a new offer of this kind.
    @ParameterizedTest
    @EnumSource(Breakage.class)
    void publishAndAddOfferOfAStoredOfferAddsItAndFailsWithoutPublishing(Breakage breakage) {
        MuSigOffer broken = brokenOffer(breakage);

        CompletableFuture<BroadcastResult> publish =
                assertDoesNotThrowAndGet(() -> service.publishAndAddOffer(broken));

        assertThat(publish).isCompletedExceptionally();
        assertThat(myOffersService.getOffers()).containsExactly(broken);
        verify(networkService, never()).publishAuthenticatedData(any(), any());
    }

    // An offer of the offerbook passed the offer message, but its own state can change afterwards; the refresh of
    // the other offers must go on
    @Test
    void refreshWithAnOfferWhoseMessageCannotBeBuiltFailsWithoutThrowing() {
        MuSigOffer good = offer("good-offer", FiatPaymentRail.ZELLE, new MarketPriceSpec());
        MuSigOffer changing = spy(offer("changing-offer", FiatPaymentRail.ZELLE, new MarketPriceSpec()));
        offerbookService.onAuthenticatedDataAdded(new DefaultAuthenticatedData(new MuSigOfferMessage(good)));
        offerbookService.onAuthenticatedDataAdded(new DefaultAuthenticatedData(new MuSigOfferMessage(changing)));
        doThrow(new IllegalArgumentException("Each quote side payment method of an offer must support the quote currency"))
                .when(changing).verifyPaymentMethodsSupportMarket();

        CompletableFuture<List<BroadcastResult>> refresh = assertDoesNotThrowAndGet(offerbookService::refreshMyOffers);

        assertThat(refresh).isCompletedExceptionally();
        ArgumentCaptor<MuSigOfferMessage> refreshed = ArgumentCaptor.forClass(MuSigOfferMessage.class);
        verify(networkService, times(1)).refreshAuthenticatedData(refreshed.capture(), any());
        assertThat(refreshed.getValue().getOffer().getId()).isEqualTo("good-offer");
    }

    // The NetworkId of an own offer keeps the addresses of the time it was made, and the identity can have other
    // addresses now. The key of the identity signs, so the identity is found by the id of the key.
    @Test
    void ownOfferWithAnOlderNetworkIdIsPublishedRefreshedAndRemoved() {
        NetworkId olderNetworkId = new NetworkId(new AddressByTransportTypeMap(Map.of(TransportType.CLEAR,
                Address.from("127.0.0.1", 8888))), makerNetworkId.getPubKey());
        MuSigOffer offer = offer("older-offer", olderNetworkId);

        assertThat(offerbookService.publishToNetwork(offer)).isCompleted().isNotCompletedExceptionally();
        offerbookService.onAuthenticatedDataAdded(new DefaultAuthenticatedData(new MuSigOfferMessage(offer)));
        assertThat(offerbookService.refreshMyOffers()).isCompleted().isNotCompletedExceptionally();
        assertThat(offerbookService.removeFromNetwork(offer)).isCompleted().isNotCompletedExceptionally();

        verify(networkService, times(1)).publishAuthenticatedData(any(), any());
        verify(networkService, times(1)).refreshAuthenticatedData(any(), any());
        verify(networkService, times(1)).removeAuthenticatedData(any(), any());
    }

    private <T> T assertDoesNotThrowAndGet(Supplier<T> call) {
        Object[] result = new Object[1];
        assertThatCode(() -> result[0] = call.get()).doesNotThrowAnyException();
        @SuppressWarnings("unchecked")
        T value = (T) result[0];
        return value;
    }

    private Set<String> removedOfferIds() {
        ArgumentCaptor<MuSigOfferMessage> captor = ArgumentCaptor.forClass(MuSigOfferMessage.class);
        verify(networkService, atLeast(0)).removeAuthenticatedData(captor.capture(), any());
        return captor.getAllValues().stream().map(message -> message.getOffer().getId()).collect(Collectors.toSet());
    }

    private void assertOneWarning(String offerId, Breakage breakage) {
        List<String> warnings = appender.list.stream()
                .filter(event -> event.getLevel() == Level.WARN)
                .map(ILoggingEvent::getFormattedMessage)
                .toList();
        assertThat(warnings).hasSize(1);
        assertThat(warnings.get(0)).contains(offerId).contains(breakage.ruleMessage).doesNotContain(ACCOUNT_ID);
    }

    private MuSigOffer brokenOffer(Breakage breakage) {
        return switch (breakage) {
            case PAYMENT_METHOD_OF_ANOTHER_CURRENCY ->
                    offer("broken-offer", FiatPaymentRail.SEPA, new MarketPriceSpec());
            // The base side id BTC and a value rounded to 8 significant digits, as Bisq Connect built fixed prices
            case FIXED_PRICE_NOT_CANONICAL -> offer("broken-offer", FiatPaymentRail.ZELLE,
                    new FixPriceSpec(new PriceQuote(643_211_230L,
                            new Coin("BTC", 100_000_000L, "BTC", 8, 4),
                            new Fiat("USD", 643_211_234L, "USD", 4, 2))));
        };
    }

    private MuSigOffer offer(String offerId, FiatPaymentRail paymentRail, PriceSpec priceSpec) {
        return offer(offerId, paymentRail, priceSpec, makerNetworkId);
    }

    private MuSigOffer offer(String offerId, NetworkId networkId) {
        return offer(offerId, FiatPaymentRail.ZELLE, new MarketPriceSpec(), networkId);
    }

    private MuSigOffer offer(String offerId, FiatPaymentRail paymentRail, PriceSpec priceSpec, NetworkId networkId) {
        PaymentMethod<?> paymentMethod = FiatPaymentMethod.fromPaymentRail(paymentRail);
        return new MuSigOffer(offerId,
                networkId,
                Direction.SELL,
                BTC_USD,
                new BaseSideFixedAmountSpec(1_000_000),
                priceSpec,
                List.of(paymentMethod),
                List.of(new CollateralOption(0.25, 0.25),
                        new AccountOption(paymentMethod, ACCOUNT_ID, Optional.empty(), List.of(), Optional.empty(),
                                List.of(), new byte[20])),
                "1.0.0");
    }

    private static NetworkId createNetworkId() {
        return new NetworkId(new AddressByTransportTypeMap(Map.of(TransportType.CLEAR,
                Address.from("127.0.0.1", 9999))),
                new PubKey(KeyGeneration.generateDefaultEcKeyPair().getPublic(), "maker"));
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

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

package bisq.mu_sig;

import bisq.account.AccountService;
import bisq.account.payment_method.PaymentMethod;
import bisq.account.payment_method.fiat.FiatPaymentMethod;
import bisq.account.payment_method.fiat.FiatPaymentRail;
import bisq.bonded_roles.BondedRolesService;
import bisq.bonded_roles.market_price.MarketPrice;
import bisq.bonded_roles.market_price.MarketPriceProviderInfo;
import bisq.bonded_roles.market_price.MarketPriceService;
import bisq.chat.ChatService;
import bisq.common.market.Market;
import bisq.common.monetary.PriceQuote;
import bisq.common.network.Address;
import bisq.common.network.AddressByTransportTypeMap;
import bisq.common.network.TransportType;
import bisq.common.observable.Observable;
import bisq.common.observable.Pin;
import bisq.common.observable.map.ObservableHashMap;
import bisq.contract.ContractService;
import bisq.i18n.Res;
import bisq.identity.Identity;
import bisq.identity.IdentityService;
import bisq.network.NetworkService;
import bisq.network.identity.NetworkId;
import bisq.network.p2p.services.data.BroadcastResult;
import bisq.notifications.Notification;
import bisq.notifications.NotificationService;
import bisq.offer.Direction;
import bisq.offer.OfferService;
import bisq.offer.amount.spec.BaseSideFixedAmountSpec;
import bisq.offer.mu_sig.MuSigOffer;
import bisq.offer.mu_sig.MuSigOfferService;
import bisq.offer.options.AccountOption;
import bisq.offer.options.CollateralOption;
import bisq.offer.options.OfferOptionUtil;
import bisq.offer.price.spec.MarketPriceSpec;
import bisq.persistence.DbSubDirectory;
import bisq.persistence.PersistableStore;
import bisq.persistence.Persistence;
import bisq.persistence.PersistenceService;
import bisq.presentation.formatters.PriceFormatter;
import bisq.security.SecurityService;
import bisq.security.keys.KeyGeneration;
import bisq.security.keys.PubKey;
import bisq.settings.SettingsService;
import bisq.support.SupportService;
import bisq.trade.TradeService;
import bisq.trade.mu_sig.MuSigTradeService;
import bisq.trade.mu_sig.grpc.MuSigDaemonInfoProvider;
import bisq.user.UserService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.security.KeyPair;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;
import java.util.function.Function;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * What My offers reads through the facade, and rule 20 of trigger-price.md: one notification for each deactivation of
 * an own offer by its trigger price, also while no screen shows My offers. The notification stays on the desktop: it
 * names the trigger price, which is a local setting of the maker (rule 7), so it does not go to the mobile relay.
 */
class MuSigServiceMyOffersTest {
    private static final Market BTC_USD = new Market("BTC", "USD", "Bitcoin", "US Dollar");
    private static final PriceQuote TRIGGER_PRICE = PriceQuote.fromFiatPrice(60_000, "USD");

    private final KeyPair makerKeyPair = KeyGeneration.generateDefaultEcKeyPair();
    private final NetworkId makerNetworkId = new NetworkId(new AddressByTransportTypeMap(Map.of(TransportType.CLEAR,
            Address.from("127.0.0.1", 9999))), new PubKey(makerKeyPair.getPublic(), "maker"));
    private final ObservableHashMap<Market, MarketPrice> marketPrices = new ObservableHashMap<>();
    private NotificationService notificationService;
    private MuSigOfferService muSigOfferService;
    private Function<SettingsService, MuSigService> createService;
    private MuSigService service;
    private MuSigOffer offer;

    @BeforeEach
    void setUp() {
        Res.setAndApplyLanguageTag("en");
        NetworkService networkService = mock(NetworkService.class);
        when(networkService.publishAuthenticatedData(any(), any()))
                .thenReturn(CompletableFuture.completedFuture(mock(BroadcastResult.class)));
        when(networkService.removeAuthenticatedData(any(), any()))
                .thenReturn(CompletableFuture.completedFuture(mock(BroadcastResult.class)));
        IdentityService identityService = mock(IdentityService.class);
        Identity makerIdentity = mock(Identity.class, RETURNS_DEEP_STUBS);
        when(makerIdentity.getNetworkIdWithKeyPair().getKeyPair()).thenReturn(makerKeyPair);
        when(identityService.findActiveIdentityById(makerNetworkId.getId())).thenReturn(Optional.of(makerIdentity));
        when(identityService.findAnyIdentityByNetworkId(makerNetworkId)).thenReturn(Optional.of(makerIdentity));
        MarketPriceService marketPriceService = mock(MarketPriceService.class);
        when(marketPriceService.getMarketPriceByCurrencyMap()).thenReturn(marketPrices);
        when(marketPriceService.findMarketPrice(any()))
                .thenAnswer(invocation -> Optional.ofNullable(marketPrices.get(invocation.<Market>getArgument(0))));
        AccountService accountService = mock(AccountService.class);
        muSigOfferService = new MuSigOfferService(createPersistenceService(), networkService, identityService,
                marketPriceService, accountService);
        OfferService offerService = mock(OfferService.class);
        when(offerService.getMuSigOfferService()).thenReturn(muSigOfferService);
        TradeService tradeService = mock(TradeService.class, RETURNS_DEEP_STUBS);
        // The activation gate reads the trade service on its own thread while the test thread starts and stops the
        // service. A deep stub made on first use is a stubbing, and two threads stubbing one mock at once can answer
        // a call with the stub of the other, so what both threads read is stubbed here, before the start.
        MuSigTradeService muSigTradeService = mock(MuSigTradeService.class, RETURNS_DEEP_STUBS);
        MuSigDaemonInfoProvider daemonInfoProvider = mock(MuSigDaemonInfoProvider.class);
        when(daemonInfoProvider.addChangeListener(any())).thenReturn(mock(Pin.class));
        when(daemonInfoProvider.findDaemonInfo()).thenReturn(Optional.empty());
        when(muSigTradeService.getMuSigDaemonInfoProvider()).thenReturn(daemonInfoProvider);
        when(muSigTradeService.getTrades()).thenReturn(List.of());
        when(muSigTradeService.getTradeById()).thenReturn(new ObservableHashMap<>());
        when(tradeService.getMuSigTradeService()).thenReturn(muSigTradeService);
        notificationService = mock(NotificationService.class);

        BondedRolesService bondedRolesService = mock(BondedRolesService.class, RETURNS_DEEP_STUBS);
        when(bondedRolesService.getMarketPriceService()).thenReturn(marketPriceService);

        createService = settingsService -> new MuSigService(mock(PersistenceService.class),
                mock(SecurityService.class),
                networkService,
                identityService,
                bondedRolesService,
                accountService,
                offerService,
                mock(ContractService.class),
                mock(UserService.class, RETURNS_DEEP_STUBS),
                mock(ChatService.class, RETURNS_DEEP_STUBS),
                settingsService,
                mock(SupportService.class),
                notificationService,
                tradeService);
        service = createService.apply(mock(SettingsService.class, RETURNS_DEEP_STUBS));

        offer = offer("6f1c2a9e-3b7d-4e58-9a0c-1d2e3f4a5b6c");
        muSigOfferService.getMyMuSigOffersService().addOffer(offer);
        muSigOfferService.getTriggerPriceService().setTriggerPrice(offer, TRIGGER_PRICE);
        service.initialize();
        muSigOfferService.getTriggerPriceService().initialize();
    }

    @AfterEach
    void tearDown() {
        muSigOfferService.getTriggerPriceService().shutdown();
        service.shutdown();
    }

    @Test
    void aTriggerPriceWhichDeactivatesTheOfferGivesOneDesktopNotification() {
        setPrice(59_999);
        setPrice(59_000);

        ArgumentCaptor<Notification> notification = ArgumentCaptor.forClass(Notification.class);
        verify(notificationService, times(1)).dispatchNotification(notification.capture(), eq(false));
        verify(notificationService, never()).dispatchNotification(any(), eq(true));
        verify(notificationService, never()).dispatchMobileOnlyNotification(any());
        assertThat(notification.getValue().getTitle()).isNotBlank();
        assertThat(notification.getValue().getMessage())
                .contains(offer.getShortId())
                .contains(PriceFormatter.formatWithCode(TRIGGER_PRICE));
        assertThat(notification.getValue().getCategory()).isEqualTo(Notification.Category.OFFER_UPDATE);
        assertThat(muSigOfferService.getMyMuSigOffersService().isDeactivated(offer)).isTrue();
    }

    // The gate can start MuSig, and with it the first evaluation of the trigger prices, as soon as initialize()
    // registers its observer of the activation setting. Here that start runs inside the registration, as when the gate
    // executor is quicker than the rest of initialize(). A trigger price met at that evaluation is notified too.
    @Test
    void aTriggerPriceMetAtTheFirstEvaluationOfTheStartIsNotified() {
        service.shutdown();
        muSigOfferService.getTriggerPriceService().shutdown();
        setPrice(59_000);
        SettingsService settingsService = mock(SettingsService.class, RETURNS_DEEP_STUBS);
        when(settingsService.getMuSigActivated()).thenReturn(new Observable<>(true) {
            @Override
            public Pin addObserver(Consumer<Boolean> observer) {
                muSigOfferService.getTriggerPriceService().initialize();
                return super.addObserver(observer);
            }
        });
        MuSigService startedService = createService.apply(settingsService);

        try {
            startedService.initialize();

            assertThat(muSigOfferService.getMyMuSigOffersService().isDeactivated(offer)).isTrue();
            verify(notificationService, times(1)).dispatchNotification(any(), eq(false));
        } finally {
            startedService.shutdown();
        }
    }

    @Test
    void aPriceWhichDoesNotMeetTheTriggerPriceGivesNoNotification() {
        setPrice(60_000);

        verify(notificationService, never()).dispatchNotification(any(), anyBoolean());
    }

    @Test
    void aShutdownStopsTheNotifications() {
        service.shutdown();

        setPrice(59_000);

        verify(notificationService, never()).dispatchNotification(any(), anyBoolean());
    }

    // My offers lists a deactivated offer, which the offerbook no longer holds
    @Test
    void theOwnOffersHoldADeactivatedOfferWithItsTriggerPrice() {
        setPrice(59_000);

        assertThat(service.getObservableMyOffers()).containsExactly(offer);
        assertThat(service.getObservableDeactivatedOfferIds()).containsExactly(offer.getId());
        assertThat(service.isDeactivated(offer)).isTrue();
        assertThat(service.findTriggerPrice(offer.getId())).contains(TRIGGER_PRICE);
        assertThat(service.isTriggerPriceMet(offer)).isTrue();
    }

    // Rule 21: only a price of at most 5 minutes decides a trigger price
    @Test
    void onlyAFreshMarketPriceDecides() {
        assertThat(service.hasFreshMarketPrice(BTC_USD)).isFalse();

        marketPrices.put(BTC_USD, new MarketPrice(PriceQuote.fromFiatPrice(61_000, "USD"),
                System.currentTimeMillis() - 6 * 60 * 1000, mock(MarketPriceProviderInfo.class)));
        assertThat(service.hasFreshMarketPrice(BTC_USD)).isFalse();
        assertThat(service.isTriggerPriceMet(offer)).isFalse();

        setPrice(61_000);
        assertThat(service.hasFreshMarketPrice(BTC_USD)).isTrue();
        assertThat(service.isTriggerPriceMet(offer)).isFalse();
    }

    private void setPrice(long usd) {
        marketPrices.put(BTC_USD, new MarketPrice(PriceQuote.fromFiatPrice(usd, "USD"), System.currentTimeMillis(),
                mock(MarketPriceProviderInfo.class)));
    }

    private MuSigOffer offer(String offerId) {
        PaymentMethod<?> paymentMethod = FiatPaymentMethod.fromPaymentRail(FiatPaymentRail.ZELLE);
        return new MuSigOffer(offerId,
                makerNetworkId,
                Direction.SELL,
                BTC_USD,
                new BaseSideFixedAmountSpec(1_000_000),
                new MarketPriceSpec(),
                List.of(paymentMethod),
                List.of(new CollateralOption(0.25, 0.25),
                        new AccountOption(paymentMethod, OfferOptionUtil.createdSaltedAccountId("account", offerId),
                                Optional.empty(), List.of(), Optional.empty(), List.of(), new byte[20])),
                "1.0.0");
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private static PersistenceService createPersistenceService() {
        PersistenceService persistenceService = mock(PersistenceService.class);
        Persistence persistence = mock(Persistence.class);
        when(persistence.persistAsync(any())).thenReturn(CompletableFuture.completedFuture(null));
        when(persistenceService.getOrCreatePersistence(any(), eq(DbSubDirectory.PRIVATE), any(PersistableStore.class)))
                .thenReturn(persistence);
        return persistenceService;
    }
}

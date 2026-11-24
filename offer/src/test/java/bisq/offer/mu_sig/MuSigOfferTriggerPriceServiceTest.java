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
import bisq.account.payment_method.crypto.CryptoPaymentMethod;
import bisq.account.payment_method.fiat.FiatPaymentMethod;
import bisq.account.payment_method.fiat.FiatPaymentRail;
import bisq.bonded_roles.market_price.MarketPrice;
import bisq.bonded_roles.market_price.MarketPriceProviderInfo;
import bisq.bonded_roles.market_price.MarketPriceService;
import bisq.common.market.Market;
import bisq.common.market.MarketRepository;
import bisq.common.monetary.PriceQuote;
import bisq.common.network.Address;
import bisq.common.network.AddressByTransportTypeMap;
import bisq.common.network.TransportType;
import bisq.common.observable.map.ObservableHashMap;
import bisq.network.identity.NetworkId;
import bisq.network.p2p.services.data.BroadcastResult;
import bisq.offer.Direction;
import bisq.offer.amount.spec.BaseSideFixedAmountSpec;
import bisq.offer.options.AccountOption;
import bisq.offer.options.CollateralOption;
import bisq.offer.price.spec.FixPriceSpec;
import bisq.offer.price.spec.FloatPriceSpec;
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
import ch.qos.logback.classic.spi.ThrowableProxyUtil;
import ch.qos.logback.core.read.ListAppender;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

// Rules 11 to 14 and 17 of docs/specifications/offer/mu-sig/trigger-price.md. A BTC/USD offer which sells Bitcoin
// with the trigger price 60,000 USD is met below 60,000 USD.
class MuSigOfferTriggerPriceServiceTest {
    private static final Market BTC_USD = new Market("BTC", "USD", "Bitcoin", "US Dollar");
    private static final Market XMR_BTC = MarketRepository.getXmrBtcMarket();
    private static final Market BTC_EUR = new Market("BTC", "EUR", "Bitcoin", "Euro");
    private static final PriceQuote TRIGGER = PriceQuote.fromFiatPrice(60_000, "USD");
    private static final NetworkId MAKER_NETWORK_ID = new NetworkId(new AddressByTransportTypeMap(
            Map.of(TransportType.CLEAR, Address.from("127.0.0.1", 9999))),
            new PubKey(KeyGeneration.generateDefaultEcKeyPair().getPublic(), "maker"));

    private final ObservableHashMap<Market, MarketPrice> marketPrices = new ObservableHashMap<>();
    private final MarketPriceService marketPriceService = mock(MarketPriceService.class);
    private final MuSigOfferbookService offerbookService = mock(MuSigOfferbookService.class);
    private final List<String> metOfferIds = new ArrayList<>();
    private MyMuSigOffersService myOffersService;
    private MuSigOfferService muSigOfferService;
    private MuSigOfferTriggerPriceService service;
    private MuSigOffer sellOffer;

    @BeforeEach
    void setUp() {
        when(marketPriceService.getMarketPriceByCurrencyMap()).thenReturn(marketPrices);
        when(marketPriceService.findMarketPrice(any()))
                .thenAnswer(invocation -> Optional.ofNullable(marketPrices.get(invocation.<Market>getArgument(0))));
        when(offerbookService.removeFromNetwork(any()))
                .thenReturn(CompletableFuture.completedFuture(mock(BroadcastResult.class)));
        when(offerbookService.publishToNetwork(any()))
                .thenReturn(CompletableFuture.completedFuture(mock(BroadcastResult.class)));
        myOffersService = createMyOffersService();
        muSigOfferService = new MuSigOfferService(offerbookService, myOffersService, marketPriceService,
                mock(AccountService.class));
        service = muSigOfferService.getTriggerPriceService();
        service.addTriggerPriceMetListener(offer -> metOfferIds.add(offer.getId()));
        sellOffer = offer("sell-offer", Direction.SELL, new MarketPriceSpec());
        myOffersService.addOffer(sellOffer);
    }

    // Rule 1: the stored direction decides, which is the one of the Bitcoin side. The offer shows buying XMR, and a rising
    // price of XMR in BTC means that Bitcoin is cheap.
    @Test
    void anOfferWhichSellsBitcoinInXmrBtcIsDeactivatedByARisingPrice() {
        service.initialize();
        MuSigOffer xmrOffer = new MuSigOffer("xmr-offer",
                MAKER_NETWORK_ID,
                Direction.SELL,
                XMR_BTC,
                new BaseSideFixedAmountSpec(1_000_000),
                new MarketPriceSpec(),
                List.of(new CryptoPaymentMethod("XMR")),
                List.of(new CollateralOption(0.25, 0.25)),
                "1.0.0");
        assertThat(xmrOffer.getDisplayDirection()).isEqualTo(Direction.BUY);
        myOffersService.addOffer(xmrOffer);
        PriceQuote trigger = PriceQuote.fromAltCoinPrice(0.003, "XMR");
        setPrice(PriceQuote.fromAltCoinPrice(0.0031, "XMR"), 0);
        assertRefused(xmrOffer, trigger, MuSigTriggerPriceException.Reason.ALREADY_MET);

        setPrice(PriceQuote.fromAltCoinPrice(0.0029, "XMR"), 0);
        service.setTriggerPrice(xmrOffer, trigger);
        assertThat(service.isTriggerPriceMet(xmrOffer)).isFalse();
        setPrice(trigger, 0);
        assertThat(myOffersService.isDeactivated(xmrOffer)).isFalse();

        setPrice(PriceQuote.fromAltCoinPrice(0.0031, "XMR"), 0);
        assertThat(service.isTriggerPriceMet(xmrOffer)).isTrue();
        assertThat(myOffersService.isDeactivated(xmrOffer)).isTrue();
        assertThat(metOfferIds).containsExactly(xmrOffer.getId());
    }

    // Rule 14
    @Test
    void aFreshPriceBelowTheTriggerDeactivatesTheOfferAndRemovesItFromTheNetwork() {
        service.setTriggerPrice(sellOffer, TRIGGER);
        service.initialize();

        setPrice(usd(59_999), 0);

        assertThat(myOffersService.isDeactivated(sellOffer)).isTrue();
        assertThat(myOffersService.claimActivatedOffer(sellOffer.getId())).isEmpty();
        assertThat(myOffersService.getOffers()).contains(sellOffer);
        verify(offerbookService).removeFromNetwork(sellOffer);
        assertThat(metOfferIds).containsExactly(sellOffer.getId());
        // Rule 10: the trigger price stays set, so the maker can see why the offer is off
        assertThat(service.findTriggerPrice(sellOffer.getId())).contains(TRIGGER);
    }

    @Test
    void aPriceWhichDoesNotCrossTheTriggerChangesNothing() {
        service.setTriggerPrice(sellOffer, TRIGGER);
        service.initialize();

        setPrice(usd(60_000), 0);
        setPrice(usd(61_000), 0);

        assertThat(myOffersService.isDeactivated(sellOffer)).isFalse();
        verify(offerbookService, never()).removeFromNetwork(any());
        assertThat(metOfferIds).isEmpty();
    }

    // Rule 14: a stale price never decides
    @Test
    void aStalePriceDoesNotDeactivate() {
        service.setTriggerPrice(sellOffer, TRIGGER);
        service.initialize();

        setPrice(usd(50_000), 6);

        assertThat(myOffersService.isDeactivated(sellOffer)).isFalse();
        verify(offerbookService, never()).removeFromNetwork(any());
        assertThat(metOfferIds).isEmpty();
    }

    @Test
    void aPriceOfAnotherMarketDoesNotDeactivate() {
        service.setTriggerPrice(sellOffer, TRIGGER);
        service.initialize();

        marketPrices.put(BTC_EUR, marketPrice(PriceQuote.fromFiatPrice(1, "EUR"), 0));

        assertThat(myOffersService.isDeactivated(sellOffer)).isFalse();
        assertThat(metOfferIds).isEmpty();
    }

    // Rule 14: a deactivated offer is not evaluated, so a later price gives no second removal and no second event
    @Test
    void aFiredOfferIsDeactivatedOnceOverSeveralPriceUpdates() {
        service.setTriggerPrice(sellOffer, TRIGGER);
        service.initialize();

        setPrice(usd(59_000), 0);
        setPrice(usd(58_000), 0);
        setPrice(usd(57_000), 0);

        verify(offerbookService, times(1)).removeFromNetwork(sellOffer);
        assertThat(metOfferIds).containsExactly(sellOffer.getId());
    }

    @Test
    void anOfferWhichTheMakerDeactivatedIsNotTouched() {
        service.setTriggerPrice(sellOffer, TRIGGER);
        service.initialize();
        myOffersService.deactivateOffer(sellOffer);

        setPrice(usd(59_000), 0);

        verify(offerbookService, never()).removeFromNetwork(any());
        assertThat(metOfferIds).isEmpty();
    }

    // Rule 14: the observer runs at registration, so a fresh price which is already past the trigger at start counts
    @Test
    void aFreshPricePastTheTriggerAtStartDeactivatesOnce() {
        service.setTriggerPrice(sellOffer, TRIGGER);
        setPrice(usd(59_000), 0);

        service.initialize();
        service.initialize();
        setPrice(usd(58_000), 0);

        assertThat(myOffersService.isDeactivated(sellOffer)).isTrue();
        verify(offerbookService, times(1)).removeFromNetwork(sellOffer);
        assertThat(metOfferIds).containsExactly(sellOffer.getId());
    }

    @Test
    void theStartOfMuSigOfferServiceEvaluatesBeforeItPublishesTheOwnOffersAgain() {
        when(offerbookService.initialize()).thenReturn(CompletableFuture.completedFuture(true));
        service.setTriggerPrice(sellOffer, TRIGGER);
        MuSigOffer otherOffer = offer("other-offer", Direction.SELL, new MarketPriceSpec());
        myOffersService.addOffer(otherOffer);
        setPrice(usd(59_000), 0);

        muSigOfferService.initialize().join();
        muSigOfferService.shutdown();

        verify(offerbookService, never()).publishToNetwork(sellOffer);
        verify(offerbookService).publishToNetwork(otherOffer);
        assertThat(metOfferIds).containsExactly(sellOffer.getId());
    }

    // A failure of the start of the evaluation does not keep the own offers off the network; rule 15 still guards takes
    @Test
    void aFailingStartOfTheEvaluationStillPublishesTheOwnOffersAgain() {
        when(offerbookService.initialize()).thenReturn(CompletableFuture.completedFuture(true));
        when(marketPriceService.getMarketPriceByCurrencyMap()).thenThrow(new IllegalStateException("test failure"));

        assertThat(muSigOfferService.initialize().join()).isTrue();
        muSigOfferService.shutdown();

        verify(offerbookService).publishToNetwork(sellOffer);
    }

    // Rule 14: a failure for one offer does not stop the evaluation of the others. The activated offers are a set
    // without a fixed order, so the failing offer is put first: the case then fails at every run when a failure is
    // not contained per offer
    @Test
    void aFailureForOneOfferDoesNotStopTheOthers() {
        MyMuSigOffersService orderedOffers = spy(createMyOffersService());
        MuSigOfferService offerService = new MuSigOfferService(offerbookService, orderedOffers, marketPriceService,
                mock(AccountService.class));
        MuSigOfferTriggerPriceService triggerService = offerService.getTriggerPriceService();
        List<String> notified = new ArrayList<>();
        triggerService.addTriggerPriceMetListener(offer -> notified.add(offer.getId()));
        MuSigOffer brokenOffer = offer("broken-offer", Direction.SELL, new MarketPriceSpec());
        orderedOffers.addOffer(brokenOffer);
        orderedOffers.addOffer(sellOffer);
        triggerService.setTriggerPrice(sellOffer, TRIGGER);
        doThrow(new IllegalStateException("test failure")).when(orderedOffers).findTriggerPrice(brokenOffer.getId());
        doAnswer(invocation -> {
            Set<MuSigOffer> brokenFirst = new LinkedHashSet<>();
            brokenFirst.add(brokenOffer);
            brokenFirst.add(sellOffer);
            return brokenFirst;
        }).when(orderedOffers).getActivatedOffers();
        triggerService.initialize();

        setPrice(usd(59_000), 0);

        assertThat(orderedOffers.isDeactivated(sellOffer)).isTrue();
        assertThat(orderedOffers.isDeactivated(brokenOffer)).isFalse();
        assertThat(notified).containsExactly(sellOffer.getId());
        verify(offerbookService, never()).removeFromNetwork(brokenOffer);
        triggerService.shutdown();
    }

    // A listener runs after the evaluation released its lock, so a slow listener holds up no evaluation or activation
    @Test
    void aListenerIsCalledAfterTheEvaluationReleasedItsLock() {
        List<Boolean> lockHeld = new ArrayList<>();
        service.addTriggerPriceMetListener(offer -> lockHeld.add(Thread.holdsLock(service)));
        service.setTriggerPrice(sellOffer, TRIGGER);
        service.initialize();

        setPrice(usd(59_000), 0);

        assertThat(lockHeld).containsExactly(false);
    }

    // The evaluation which runs at the registration of the observer also notifies outside the evaluation monitor
    @Test
    void aListenerCalledAtTheStartIsCalledOutsideTheEvaluationLock() {
        List<Boolean> lockHeld = new ArrayList<>();
        service.addTriggerPriceMetListener(offer -> lockHeld.add(Thread.holdsLock(service)));
        service.setTriggerPrice(sellOffer, TRIGGER);
        setPrice(usd(59_000), 0);

        service.initialize();

        assertThat(lockHeld).containsExactly(false);
        assertThat(metOfferIds).containsExactly(sellOffer.getId());
    }

    // Rule 14: the flag flipped before the removal threw, so the offer is deactivated and this is its one notification
    @Test
    void aDeactivationWhoseRemovalThrowsIsNotifiedOnce() {
        when(offerbookService.removeFromNetwork(sellOffer)).thenThrow(new IllegalStateException("test failure"));
        service.setTriggerPrice(sellOffer, TRIGGER);
        service.initialize();

        setPrice(usd(59_000), 0);
        setPrice(usd(58_000), 0);

        assertThat(myOffersService.isDeactivated(sellOffer)).isTrue();
        assertThat(metOfferIds).containsExactly(sellOffer.getId());
    }

    // Rule 14: a deactivation which throws after its flag flipped is notified once, as the offer is not evaluated again
    @Test
    void aDeactivationWhichThrowsAfterItsFlipIsNotifiedOnce() {
        MyMuSigOffersService spiedOffers = spy(createMyOffersService());
        MuSigOfferService offerService = new MuSigOfferService(offerbookService, spiedOffers, marketPriceService,
                mock(AccountService.class));
        MuSigOfferTriggerPriceService triggerService = offerService.getTriggerPriceService();
        List<String> notified = new ArrayList<>();
        triggerService.addTriggerPriceMetListener(offer -> notified.add(offer.getId()));
        spiedOffers.addOffer(sellOffer);
        triggerService.setTriggerPrice(sellOffer, TRIGGER);
        doAnswer(invocation -> {
            invocation.callRealMethod();
            throw new IllegalStateException("test failure");
        }).when(spiedOffers).deactivateOffer(sellOffer);
        triggerService.initialize();
        try {
            setPrice(usd(59_000), 0);
            setPrice(usd(58_000), 0);

            assertThat(spiedOffers.isDeactivated(sellOffer)).isTrue();
            assertThat(notified).containsExactly(sellOffer.getId());
        } finally {
            triggerService.shutdown();
        }
    }

    // An offer which fails at every price update is logged with its stack trace once, not at every update
    @Test
    void aRepeatedFailureOfAnOfferIsWarnedOnce() {
        Logger serviceLogger = (Logger) LoggerFactory.getLogger(MuSigOfferTriggerPriceService.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        serviceLogger.addAppender(appender);
        try {
            service.setTriggerPrice(sellOffer, TRIGGER);
            when(marketPriceService.findMarketPrice(BTC_USD)).thenThrow(new IllegalStateException("test failure"));
            service.initialize();

            setPrice(usd(59_000), 0);
            setPrice(usd(58_000), 0);
            setPrice(usd(57_000), 0);
        } finally {
            serviceLogger.detachAppender(appender);
            appender.stop();
        }

        assertThat(appender.list)
                .filteredOn(event -> event.getLevel() == Level.WARN
                        && event.getFormattedMessage().contains("offerId=" + sellOffer.getId()))
                .hasSize(1);
        assertThat(myOffersService.isDeactivated(sellOffer)).isFalse();
    }

    // A failure after a successful evaluation starts a new row, so it is warned with its stack trace again
    @Test
    void aFailureAfterARecoveryIsWarnedAgain() {
        service.setTriggerPrice(sellOffer, TRIGGER);
        AtomicBoolean failing = failingPriceLookup();

        List<ILoggingEvent> warnings = evaluationWarnings(() -> {
            service.initialize();
            setPrice(usd(61_000), 0);
            failing.set(false);
            setPrice(usd(62_000), 0);
            failing.set(true);
            setPrice(usd(61_000), 0);
        });

        assertThat(warnings).hasSize(2);
        assertThat(myOffersService.isDeactivated(sellOffer)).isFalse();
    }

    // An offer which left the evaluation while it failed starts a new row once it is activated again
    @Test
    void aFailureOfAnOfferWhichWasDeactivatedAndActivatedAgainIsWarnedAgain() {
        service.setTriggerPrice(sellOffer, TRIGGER);
        failingPriceLookup();

        List<ILoggingEvent> warnings = evaluationWarnings(() -> {
            service.initialize();
            myOffersService.deactivateOffer(sellOffer);
            setPrice(usd(61_000), 0);
            myOffersService.activateOffer(sellOffer);
            setPrice(usd(62_000), 0);
        });

        assertThat(warnings).hasSize(2);
    }

    @Test
    void aFailingListenerDoesNotStopTheOtherListeners() {
        List<String> secondListener = new ArrayList<>();
        service.addTriggerPriceMetListener(offer -> {
            throw new IllegalStateException("test failure");
        });
        service.addTriggerPriceMetListener(offer -> secondListener.add(offer.getId()));
        service.setTriggerPrice(sellOffer, TRIGGER);
        service.initialize();

        setPrice(usd(59_000), 0);

        assertThat(metOfferIds).containsExactly(sellOffer.getId());
        assertThat(secondListener).containsExactly(sellOffer.getId());
    }

    @Test
    void anUnboundListenerIsNotCalled() {
        List<String> called = new ArrayList<>();
        service.addTriggerPriceMetListener(offer -> called.add(offer.getId())).unbind();
        service.setTriggerPrice(sellOffer, TRIGGER);
        service.initialize();

        setPrice(usd(59_000), 0);

        assertThat(called).isEmpty();
    }

    @Test
    void afterTheShutdownAPriceChangesNothing() {
        service.setTriggerPrice(sellOffer, TRIGGER);
        service.initialize();
        service.shutdown();

        setPrice(usd(59_000), 0);

        assertThat(myOffersService.isDeactivated(sellOffer)).isFalse();
    }

    // Rule 11
    @Test
    void aTriggerPriceWhichAFreshPriceMeetsIsRefused() {
        setPrice(usd(59_000), 0);

        assertRefused(sellOffer, TRIGGER, MuSigTriggerPriceException.Reason.ALREADY_MET);
    }

    // Rule 12: without a fresh price the value is accepted and evaluated at the first fresh price
    @Test
    void withoutAFreshPriceTheTriggerPriceIsAcceptedAndEvaluatedLater() {
        setPrice(usd(50_000), 30);
        service.initialize();

        service.setTriggerPrice(sellOffer, TRIGGER);
        assertThat(service.findTriggerPrice(sellOffer.getId())).contains(TRIGGER);
        assertThat(myOffersService.isDeactivated(sellOffer)).isFalse();

        setPrice(usd(59_000), 0);
        assertThat(myOffersService.isDeactivated(sellOffer)).isTrue();
    }

    // Rule 11
    @Test
    void aFixedPriceOfferCannotHaveATriggerPrice() {
        MuSigOffer fixedOffer = offer("fixed-offer", Direction.SELL, new FixPriceSpec(usd(65_000)));
        myOffersService.addOffer(fixedOffer);

        assertRefused(fixedOffer, TRIGGER, MuSigTriggerPriceException.Reason.FIXED_PRICE_OFFER);
    }

    @Test
    void aMarketPriceAndAFloatPriceOfferCanHaveATriggerPrice() {
        MuSigOffer floatOffer = offer("float-offer", Direction.BUY, new FloatPriceSpec(0.01));
        myOffersService.addOffer(floatOffer);

        service.setTriggerPrice(sellOffer, TRIGGER);
        service.setTriggerPrice(floatOffer, usd(70_000));

        assertThat(service.findTriggerPrice(sellOffer.getId())).contains(TRIGGER);
        assertThat(service.findTriggerPrice(floatOffer.getId())).contains(usd(70_000));
    }

    @Test
    void aTriggerPriceOfAnotherMarketOrNotPositiveIsRefused() {
        assertRefused(sellOffer, PriceQuote.fromFiatPrice(60_000, "EUR"), MuSigTriggerPriceException.Reason.OTHER_MARKET);
        assertRefused(sellOffer, PriceQuote.fromPrice(0, BTC_USD), MuSigTriggerPriceException.Reason.NOT_POSITIVE);
        assertRefused(sellOffer, PriceQuote.fromPrice(-1, BTC_USD), MuSigTriggerPriceException.Reason.NOT_POSITIVE);
    }

    @Test
    void aTriggerPriceOfAnOfferWhichIsNotMineIsRefused() {
        MuSigOffer notMine = offer("not-mine", Direction.SELL, new MarketPriceSpec());

        assertRefused(notMine, TRIGGER, MuSigTriggerPriceException.Reason.UNKNOWN_OFFER);
    }

    // A new offer with a trigger price. The observers of My offers see the offer with it, and the offer which is
    // published does not hold it
    @Test
    void aNewOfferIsAddedTogetherWithItsTriggerPriceAndPublished() {
        MuSigOffer newOffer = offer("new-offer", Direction.SELL, new MarketPriceSpec());
        byte[] bytes = newOffer.toProto(true).toByteArray();
        List<Optional<PriceQuote>> seenByObserver = new ArrayList<>();
        myOffersService.getObservableOffers().addObserver(() -> {
            if (myOffersService.getOffers().contains(newOffer)) {
                seenByObserver.add(service.findTriggerPrice(newOffer.getId()));
            }
        });
        setPrice(usd(61_000), 0);

        muSigOfferService.publishAndAddOffer(newOffer, TRIGGER, () -> true).join();

        assertThat(myOffersService.getActivatedOffers()).contains(newOffer);
        assertThat(service.findTriggerPrice(newOffer.getId())).contains(TRIGGER);
        assertThat(seenByObserver).isNotEmpty().containsOnly(Optional.of(TRIGGER));
        verify(offerbookService).publishToNetwork(newOffer);
        verify(offerbookService, never()).removeFromNetwork(newOffer);
        assertThat(newOffer.toProto(true).toByteArray()).isEqualTo(bytes);
    }

    // Rule 11 applies to a new offer too, and nothing is added or published then
    @Test
    void aNewOfferWhoseTriggerPriceIsRefusedIsNeitherAddedNorPublished() {
        MuSigOffer newOffer = offer("new-offer", Direction.SELL, new MarketPriceSpec());
        MuSigOffer fixedPriceOffer = offer("fixed-offer", Direction.SELL, new FixPriceSpec(usd(61_000)));
        setPrice(usd(59_000), 0);

        assertThatThrownBy(() -> muSigOfferService.publishAndAddOffer(newOffer, TRIGGER, () -> true))
                .isInstanceOfSatisfying(MuSigTriggerPriceException.class, e ->
                        assertThat(e.getReason()).isEqualTo(MuSigTriggerPriceException.Reason.ALREADY_MET))
                .hasMessageNotContaining("60000")
                .hasMessageNotContaining("60,000");
        assertThatThrownBy(() -> muSigOfferService.publishAndAddOffer(fixedPriceOffer, TRIGGER, () -> true))
                .isInstanceOfSatisfying(MuSigTriggerPriceException.class, e ->
                        assertThat(e.getReason()).isEqualTo(MuSigTriggerPriceException.Reason.FIXED_PRICE_OFFER));

        assertThat(myOffersService.getOffers()).containsExactly(sellOffer);
        assertThat(service.findTriggerPrice(newOffer.getId())).isEmpty();
        verify(offerbookService, never()).publishToNetwork(any());
    }

    // The check and the add run under the lock of the evaluation, so no price update runs between them
    @Test
    void aNewOfferIsAddedUnderTheLockOfTheEvaluation() {
        MyMuSigOffersService spiedOffers = spy(createMyOffersService());
        MuSigOfferService offerService = new MuSigOfferService(offerbookService, spiedOffers, marketPriceService,
                mock(AccountService.class));
        List<Boolean> lockHeld = new ArrayList<>();
        doAnswer(invocation -> {
            lockHeld.add(Thread.holdsLock(offerService.getTriggerPriceService()));
            return invocation.callRealMethod();
        }).when(spiedOffers).addOffer(sellOffer, TRIGGER);

        offerService.publishAndAddOffer(sellOffer, TRIGGER, () -> true).join();

        assertThat(lockHeld).containsExactly(true);
    }

    // The removal of the deactivation could reach the network before the publish
    @Test
    void aNewOfferDeactivatedWhileItsPublishIsInFlightIsRemovedAgainAfterThePublish() {
        service.initialize();
        MuSigOffer newOffer = offer("new-offer", Direction.SELL, new MarketPriceSpec());
        CompletableFuture<BroadcastResult> publishing = new CompletableFuture<>();
        when(offerbookService.publishToNetwork(newOffer)).thenReturn(publishing);
        CompletableFuture<BroadcastResult> publish = muSigOfferService.publishAndAddOffer(newOffer, TRIGGER, () -> true);
        setPrice(usd(59_000), 0);
        assertThat(myOffersService.isDeactivated(newOffer)).isTrue();
        assertThat(metOfferIds).containsExactly(newOffer.getId());
        clearInvocations(offerbookService);

        publishing.complete(mock(BroadcastResult.class));

        assertThat(publish).isCompleted();
        verify(offerbookService).removeFromNetwork(newOffer);
    }

    // As for a new offer without a trigger price
    @Test
    void aNewOfferPublishedWhenNewTradesAreClosedIsRemovedFromTheNetworkAndStaysActivated() {
        MuSigOffer newOffer = offer("new-offer", Direction.SELL, new MarketPriceSpec());

        muSigOfferService.publishAndAddOffer(newOffer, TRIGGER, () -> false).join();

        verify(offerbookService).removeFromNetwork(newOffer);
        assertThat(myOffersService.getActivatedOffers()).contains(newOffer);
    }

    // It is private to the maker, so no path of the publish logs it
    @Test
    void noPublishOfANewOfferLogsItsTriggerPrice() {
        service.initialize();
        List<String> messages = messagesOf(() -> {
            MuSigOffer published = offer("published-offer", Direction.SELL, new MarketPriceSpec());
            muSigOfferService.publishAndAddOffer(published, TRIGGER, () -> true).join();

            MuSigOffer failing = offer("failing-offer", Direction.SELL, new MarketPriceSpec());
            when(offerbookService.publishToNetwork(failing)).thenThrow(new IllegalStateException("not connected"));
            assertThat(muSigOfferService.publishAndAddOffer(failing, TRIGGER, () -> true)).isCompletedExceptionally();

            MuSigOffer deactivated = offer("deactivated-offer", Direction.SELL, new MarketPriceSpec());
            CompletableFuture<BroadcastResult> publishing = new CompletableFuture<>();
            when(offerbookService.publishToNetwork(deactivated)).thenReturn(publishing);
            when(offerbookService.removeFromNetwork(deactivated)).thenThrow(new IllegalStateException("not connected"));
            CompletableFuture<BroadcastResult> publish = muSigOfferService.publishAndAddOffer(deactivated, TRIGGER, () -> true);
            setPrice(usd(59_000), 0);
            assertThat(myOffersService.isDeactivated(deactivated)).isTrue();
            publishing.complete(mock(BroadcastResult.class));
            assertThat(publish).isCompleted();

            MuSigOffer refused = offer("refused-offer", Direction.SELL, new MarketPriceSpec());
            assertThatThrownBy(() -> muSigOfferService.publishAndAddOffer(refused, TRIGGER, () -> true))
                    .isInstanceOf(MuSigTriggerPriceException.class);
        });

        assertThat(messages).anyMatch(message -> message.contains("deactivated-offer"))
                .noneMatch(message -> message.contains("60000") || message.contains("60,000"));
    }

    @Test
    void aBroadcastOfANewOfferWhichThrowsFailsTheFutureAndKeepsTheTriggerPrice() {
        MuSigOffer newOffer = offer("new-offer", Direction.SELL, new MarketPriceSpec());
        when(offerbookService.publishToNetwork(newOffer)).thenThrow(new IllegalStateException("not connected"));

        assertThat(muSigOfferService.publishAndAddOffer(newOffer, TRIGGER, () -> true)).isCompletedExceptionally();

        assertThat(myOffersService.getActivatedOffers()).contains(newOffer);
        assertThat(service.findTriggerPrice(newOffer.getId())).contains(TRIGGER);
    }

    // Rule 13
    @Test
    void aClearedTriggerPriceNoLongerDeactivates() {
        service.setTriggerPrice(sellOffer, TRIGGER);
        service.clearTriggerPrice(sellOffer);
        service.clearTriggerPrice(sellOffer);
        service.initialize();

        setPrice(usd(59_000), 0);

        assertThat(service.findTriggerPrice(sellOffer.getId())).isEmpty();
        assertThat(myOffersService.isDeactivated(sellOffer)).isFalse();
    }

    // Rule 17: the refusal changes no state and publishes nothing
    @Test
    void anActivationIsRefusedWhileTheTriggerPriceIsMet() {
        service.setTriggerPrice(sellOffer, TRIGGER);
        myOffersService.deactivateOffer(sellOffer);
        setPrice(usd(59_000), 0);

        assertThatThrownBy(() -> muSigOfferService.activateOffer(sellOffer))
                .isInstanceOf(MuSigTriggerPriceMetException.class)
                .hasMessageContaining(sellOffer.getId());
        assertThatThrownBy(() -> muSigOfferService.activateOffer(sellOffer, () -> true))
                .isInstanceOf(MuSigTriggerPriceMetException.class);

        assertThat(myOffersService.isDeactivated(sellOffer)).isTrue();
        verify(offerbookService, never()).publishToNetwork(any());
    }

    // Rule 17: a price which meets the trigger price after the first check and before the flip is not missed. Without
    // the second check the price update would find the offer deactivated, skip it, and the flip would publish it
    @Test
    void aPriceWhichMeetsTheTriggerPriceAfterTheFirstCheckRefusesTheActivation() {
        service.setTriggerPrice(sellOffer, TRIGGER);
        myOffersService.deactivateOffer(sellOffer);
        when(marketPriceService.findMarketPrice(BTC_USD))
                .thenReturn(Optional.of(marketPrice(usd(61_000), 0)), Optional.of(marketPrice(usd(59_000), 0)));

        assertThatThrownBy(() -> muSigOfferService.activateOffer(sellOffer))
                .isInstanceOf(MuSigTriggerPriceMetException.class);

        assertThat(myOffersService.isDeactivated(sellOffer)).isTrue();
        verify(offerbookService, never()).publishToNetwork(any());
    }

    // Rule 17: the flip runs under the lock of the evaluation, so no price update runs between the second check and
    // the flip. A price which a single thread changes between the two checks cannot show the lock
    @Test
    void theFlipOfAnActivationRunsUnderTheLockOfTheEvaluation() {
        MyMuSigOffersService spiedOffers = spy(createMyOffersService());
        MuSigOfferService offerService = new MuSigOfferService(offerbookService, spiedOffers, marketPriceService,
                mock(AccountService.class));
        MuSigOfferTriggerPriceService triggerService = offerService.getTriggerPriceService();
        spiedOffers.addOffer(sellOffer);
        triggerService.setTriggerPrice(sellOffer, TRIGGER);
        spiedOffers.deactivateOffer(sellOffer);
        List<Boolean> lockHeld = new ArrayList<>();
        doAnswer(invocation -> {
            lockHeld.add(Thread.holdsLock(triggerService));
            return invocation.callRealMethod();
        }).when(spiedOffers).activateOffer(sellOffer);

        offerService.activateOffer(sellOffer).join();

        assertThat(lockHeld).containsExactly(true);
        assertThat(spiedOffers.isDeactivated(sellOffer)).isFalse();
    }

    // Rule 17: the evaluation removes the offer from the network while the publish of the activation is in flight, so
    // the removal could reach the network before the publish. The activation removes the offer again after its publish
    @Test
    void anOfferDeactivatedWhileThePublishOfItsActivationIsInFlightIsRemovedAgainAfterThePublish() {
        service.setTriggerPrice(sellOffer, TRIGGER);
        myOffersService.deactivateOffer(sellOffer);
        service.initialize();
        CompletableFuture<BroadcastResult> publish = new CompletableFuture<>();
        when(offerbookService.publishToNetwork(sellOffer)).thenReturn(publish);
        CompletableFuture<BroadcastResult> activate = muSigOfferService.activateOffer(sellOffer);
        setPrice(usd(59_000), 0);
        assertThat(myOffersService.isDeactivated(sellOffer)).isTrue();
        clearInvocations(offerbookService);

        publish.complete(mock(BroadcastResult.class));

        assertThat(activate).isCompleted();
        assertThat(activate.isCompletedExceptionally()).isFalse();
        verify(offerbookService).removeFromNetwork(sellOffer);
        assertThat(myOffersService.isDeactivated(sellOffer)).isTrue();
        assertThat(metOfferIds).containsExactly(sellOffer.getId());
    }

    // Rule 17: a market price which no longer meets the trigger price, or clearing it, lifts the refusal
    @Test
    void anActivationSucceedsAfterTheMarketRecoversOrTheTriggerPriceIsCleared() {
        service.setTriggerPrice(sellOffer, TRIGGER);
        myOffersService.deactivateOffer(sellOffer);
        setPrice(usd(59_000), 0);
        assertThatThrownBy(() -> muSigOfferService.activateOffer(sellOffer))
                .isInstanceOf(MuSigTriggerPriceMetException.class);

        setPrice(usd(61_000), 0);
        muSigOfferService.activateOffer(sellOffer).join();
        assertThat(myOffersService.isDeactivated(sellOffer)).isFalse();

        myOffersService.deactivateOffer(sellOffer);
        setPrice(usd(59_000), 0);
        service.clearTriggerPrice(sellOffer);
        muSigOfferService.activateOffer(sellOffer).join();
        assertThat(myOffersService.isDeactivated(sellOffer)).isFalse();
        verify(offerbookService, times(2)).publishToNetwork(sellOffer);
    }

    // Rule 18
    @Test
    void anActivationIsAllowedWithoutAFreshPrice() {
        service.setTriggerPrice(sellOffer, TRIGGER);
        myOffersService.deactivateOffer(sellOffer);
        setPrice(usd(59_000), 6);

        muSigOfferService.activateOffer(sellOffer).join();

        assertThat(myOffersService.isDeactivated(sellOffer)).isFalse();
    }

    // The price lookup of the offer market throws while the returned flag is set
    private AtomicBoolean failingPriceLookup() {
        AtomicBoolean failing = new AtomicBoolean(true);
        when(marketPriceService.findMarketPrice(BTC_USD)).thenAnswer(invocation -> {
            if (failing.get()) {
                throw new IllegalStateException("test failure");
            }
            return Optional.ofNullable(marketPrices.get(BTC_USD));
        });
        return failing;
    }

    private List<ILoggingEvent> evaluationWarnings(Runnable action) {
        Logger serviceLogger = (Logger) LoggerFactory.getLogger(MuSigOfferTriggerPriceService.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        serviceLogger.addAppender(appender);
        try {
            action.run();
        } finally {
            serviceLogger.detachAppender(appender);
            appender.stop();
        }
        return appender.list.stream()
                .filter(event -> event.getLevel() == Level.WARN
                        && event.getFormattedMessage().contains("Evaluating the trigger price")
                        && event.getFormattedMessage().contains("offerId=" + sellOffer.getId()))
                .toList();
    }

    // Every message of the offer domain at any level, with its throwable
    private static List<String> messagesOf(Runnable action) {
        Logger offerLogger = (Logger) LoggerFactory.getLogger("bisq.offer");
        Level previousLevel = offerLogger.getLevel();
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        offerLogger.setLevel(Level.ALL);
        offerLogger.addAppender(appender);
        try {
            action.run();
        } finally {
            offerLogger.detachAppender(appender);
            offerLogger.setLevel(previousLevel);
            appender.stop();
        }
        return appender.list.stream()
                .map(event -> event.getFormattedMessage() + " " + (event.getThrowableProxy() == null
                        ? ""
                        : ThrowableProxyUtil.asString(event.getThrowableProxy())))
                .toList();
    }

    private void assertRefused(MuSigOffer offer, PriceQuote triggerPrice, MuSigTriggerPriceException.Reason reason) {
        assertThatThrownBy(() -> service.setTriggerPrice(offer, triggerPrice))
                .isInstanceOfSatisfying(MuSigTriggerPriceException.class,
                        e -> assertThat(e.getReason()).isEqualTo(reason));
        assertThat(service.findTriggerPrice(offer.getId())).isEmpty();
    }

    private void setPrice(PriceQuote quote, long minutesOld) {
        marketPrices.put(quote.getMarket(), marketPrice(quote, minutesOld));
    }

    private static MarketPrice marketPrice(PriceQuote quote, long minutesOld) {
        return new MarketPrice(quote, System.currentTimeMillis() - TimeUnit.MINUTES.toMillis(minutesOld),
                mock(MarketPriceProviderInfo.class));
    }

    private static PriceQuote usd(long price) {
        return PriceQuote.fromFiatPrice(price, "USD");
    }

    private static MuSigOffer offer(String offerId, Direction direction, PriceSpec priceSpec) {
        PaymentMethod<?> paymentMethod = FiatPaymentMethod.fromPaymentRail(FiatPaymentRail.ZELLE);
        return new MuSigOffer(offerId,
                MAKER_NETWORK_ID,
                direction,
                BTC_USD,
                new BaseSideFixedAmountSpec(1_000_000),
                priceSpec,
                List.of(paymentMethod),
                List.of(new CollateralOption(0.25, 0.25),
                        new AccountOption(paymentMethod, "a1b2c3d4e5f6a7b8c9d0a1b2c3d4e5f6a7b8c9d0", Optional.empty(),
                                List.of(), Optional.empty(), List.of(), new byte[20])),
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

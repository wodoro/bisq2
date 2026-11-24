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

package bisq.desktop_ui_harness_app;

import bisq.bonded_roles.market_price.DefaultMarketPriceService;
import bisq.bonded_roles.market_price.MarketPrice;
import bisq.bonded_roles.market_price.MarketPriceRequestService;
import bisq.common.market.Market;
import bisq.common.market.MarketRepository;
import bisq.common.monetary.PriceQuote;
import bisq.common.observable.Observable;
import bisq.common.observable.map.ObservableHashMap;
import bisq.desktop.navigation.NavigationTarget;
import bisq.i18n.Res;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.Optional;
import java.util.OptionalDouble;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class MarketPriceFixtureTest {
    private static final Market BTC_USD = MarketRepository.getUSDBitcoinMarket();

    // MarketPriceProvider reads its display names from the bundles
    @BeforeAll
    static void loadEnglishBundles() {
        Res.setAndApplyLanguageTag("en");
    }

    @Test
    void noMarketPriceWithoutTheProperties() {
        assertThat(MarketPriceFixture.fromProperties(Map.<String, String>of()::get)).isEmpty();
    }

    @Test
    void theFirstAndTheLaterPriceAreRead() {
        MarketPriceFixture.Request request = MarketPriceFixture.fromProperties(Map.of(
                MarketPriceFixture.USD_PROPERTY, "111393.92",
                MarketPriceFixture.LATER_USD_PROPERTY, "75000",
                MarketPriceFixture.LATER_ON_PROPERTY, "mu_sig_take_offer_review")::get).orElseThrow();

        assertThat(request.usd()).isEqualTo(OptionalDouble.of(111_393.92));
        assertThat(request.laterUsd()).isEqualTo(OptionalDouble.of(75_000));
        assertThat(request.laterOn()).contains(NavigationTarget.MU_SIG_TAKE_OFFER_REVIEW);
    }

    @Test
    void theOtherPricesArriveWithTheFirstPrices() {
        ObservableHashMap<Market, MarketPrice> responses = new ObservableHashMap<>();
        MarketPriceRequestService requestService = mock(MarketPriceRequestService.class);
        when(requestService.getMarketPriceByCurrencyMap()).thenReturn(responses);
        DefaultMarketPriceService marketPriceService = mock(DefaultMarketPriceService.class);
        when(marketPriceService.getMarketPriceRequestService()).thenReturn(Optional.of(requestService));
        MarketPriceFixture.Request request = MarketPriceFixture.fromProperties(Map.of(
                MarketPriceFixture.EUR_PROPERTY, "62500",
                MarketPriceFixture.ARS_PROPERTY, "150000000",
                MarketPriceFixture.XMR_PROPERTY, "0.004")::get).orElseThrow();

        MarketPriceFixture.apply(marketPriceService, request, new Observable<>());

        assertThat(responses.values())
                .extracting(MarketPrice::getPriceQuote)
                .containsExactlyInAnyOrder(PriceQuote.fromFiatPrice(62_500, "EUR"),
                        PriceQuote.fromFiatPrice(150_000_000, "ARS"),
                        PriceQuote.fromAltCoinPrice(0.004, "XMR"));
        assertThat(responses.values()).noneMatch(MarketPrice::isStale);
    }

    @Test
    void thePricesCanBeStaleAndALaterEurPriceCanArrive() {
        ObservableHashMap<Market, MarketPrice> responses = new ObservableHashMap<>();
        MarketPriceRequestService requestService = mock(MarketPriceRequestService.class);
        when(requestService.getMarketPriceByCurrencyMap()).thenReturn(responses);
        DefaultMarketPriceService marketPriceService = mock(DefaultMarketPriceService.class);
        when(marketPriceService.getMarketPriceRequestService()).thenReturn(Optional.of(requestService));
        Observable<NavigationTarget> navigation = new Observable<>(NavigationTarget.MU_SIG_OFFERBOOK);
        MarketPriceFixture.Request request = MarketPriceFixture.fromProperties(Map.of(
                MarketPriceFixture.EUR_PROPERTY, "62500",
                MarketPriceFixture.AGE_MINUTES_PROPERTY, "10",
                MarketPriceFixture.LATER_EUR_PROPERTY, "60000",
                MarketPriceFixture.LATER_ON_PROPERTY, "MU_SIG_TAKE_OFFER_REVIEW")::get).orElseThrow();

        MarketPriceFixture.apply(marketPriceService, request, navigation);
        assertThat(responses.values()).hasSize(1).allMatch(MarketPrice::isStale).allMatch(MarketPrice::isValidDate);

        navigation.set(NavigationTarget.MU_SIG_TAKE_OFFER_REVIEW);
        assertThat(responses.values()).extracting(MarketPrice::getPriceQuote)
                .containsExactly(PriceQuote.fromFiatPrice(60_000, "EUR"));
    }

    @Test
    void invalidValuesStopTheStart() {
        for (Map<String, String> properties : java.util.List.of(
                Map.of(MarketPriceFixture.USD_PROPERTY, "0"),
                Map.of(MarketPriceFixture.USD_PROPERTY, "ten"),
                Map.of(MarketPriceFixture.USD_PROPERTY, "Infinity"),
                Map.of(MarketPriceFixture.EUR_PROPERTY, "-1"),
                Map.of(MarketPriceFixture.ARS_PROPERTY, "-1"),
                Map.of(MarketPriceFixture.XMR_PROPERTY, "-1"),
                Map.of(MarketPriceFixture.EUR_PROPERTY, "62500", MarketPriceFixture.AGE_MINUTES_PROPERTY, "0"),
                Map.of(MarketPriceFixture.LATER_USD_PROPERTY, "75000"),
                Map.of(MarketPriceFixture.LATER_EUR_PROPERTY, "75000"),
                Map.of(MarketPriceFixture.LATER_ON_PROPERTY, "MU_SIG_TAKE_OFFER_REVIEW"),
                Map.of(MarketPriceFixture.LATER_USD_PROPERTY, "75000", MarketPriceFixture.LATER_ON_PROPERTY, "NOWHERE"))) {
            assertThatThrownBy(() -> MarketPriceFixture.fromProperties(properties::get))
                    .as(properties.toString())
                    .isInstanceOf(IllegalStateException.class);
        }
    }

    @Test
    void thePriceIsAUsdPriceAtTheTimeOfTheClock() {
        MarketPrice marketPrice = MarketPriceFixture.createUsdMarketPrice(75_000, () -> 1_790_000_000_000L);

        assertThat(marketPrice.getPriceQuote()).isEqualTo(PriceQuote.fromFiatPrice(75_000, "USD"));
        assertThat(marketPrice.getMarket()).isEqualTo(BTC_USD);
        assertThat(marketPrice.getTimestamp()).isEqualTo(1_790_000_000_000L);
        // The market price component of the UI throws for a price without a source
        assertThat(marketPrice.getSource()).isEqualTo(MarketPrice.Source.REQUESTED_FROM_PRICE_NODE);
    }

    // The later price waits for the navigation target, so the scenario decides when the market moves
    @Test
    void theLaterPriceArrivesWhenTheScenarioReachesTheTarget() {
        ObservableHashMap<Market, MarketPrice> responses = new ObservableHashMap<>();
        MarketPriceRequestService requestService = mock(MarketPriceRequestService.class);
        when(requestService.getMarketPriceByCurrencyMap()).thenReturn(responses);
        DefaultMarketPriceService marketPriceService = mock(DefaultMarketPriceService.class);
        when(marketPriceService.getMarketPriceRequestService()).thenReturn(Optional.of(requestService));
        Observable<NavigationTarget> navigation = new Observable<>(NavigationTarget.MU_SIG_OFFERBOOK);
        MarketPriceFixture.Request request = new MarketPriceFixture.Request(OptionalDouble.of(115_000),
                OptionalDouble.of(75_000), Optional.of(NavigationTarget.MU_SIG_TAKE_OFFER_REVIEW));

        MarketPriceFixture.apply(marketPriceService, request, navigation);

        assertThat(responses.get(BTC_USD).getPriceQuote()).isEqualTo(PriceQuote.fromFiatPrice(115_000, "USD"));
        // A price node response dated now does not replace it
        assertThat(responses.get(BTC_USD).getTimestamp()).isGreaterThan(System.currentTimeMillis());
        long firstTimestamp = responses.get(BTC_USD).getTimestamp();
        navigation.set(NavigationTarget.MU_SIG_TAKE_OFFER);
        assertThat(responses.get(BTC_USD).getPriceQuote()).isEqualTo(PriceQuote.fromFiatPrice(115_000, "USD"));

        navigation.set(NavigationTarget.MU_SIG_TAKE_OFFER_REVIEW);

        assertThat(responses.get(BTC_USD).getPriceQuote()).isEqualTo(PriceQuote.fromFiatPrice(75_000, "USD"));
        assertThat(responses.get(BTC_USD).getTimestamp()).isGreaterThanOrEqualTo(firstTimestamp);
    }
}

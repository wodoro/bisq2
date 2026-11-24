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
import bisq.bonded_roles.market_price.MarketPriceProvider;
import bisq.bonded_roles.market_price.MarketPriceProviderInfo;
import bisq.bonded_roles.market_price.MarketPriceRequestService;
import bisq.bonded_roles.market_price.MarketPriceService;
import bisq.common.monetary.PriceQuote;
import bisq.common.observable.ReadOnlyObservable;
import bisq.desktop.navigation.NavigationTarget;
import lombok.extern.slf4j.Slf4j;

import java.util.Locale;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;
import java.util.function.LongSupplier;

/**
 * Sets the BTC/USD, BTC/EUR, BTC/ARS and XMR/BTC market prices as if the price node had sent them, so that a scenario can
 * decide where a fixed price lies against the market price. The first prices arrive when the application is initialized.
 * An optional later BTC/USD or BTC/EUR price arrives when the scenario navigates to a named target, so that the move
 * happens at a step which the scenario controls.
 * <p>
 * The harness app requests the market prices from the price node of the configuration, and a response replaces a
 * price with an older date. Each fixture price is dated one hour ahead (the network accepts dates up to two hours
 * ahead), so the responses during a scenario, dated about now, do not replace it, and it is never stale. With an age in
 * minutes the prices are that old instead, for a scenario with stale prices, and a response can replace them.
 */
@Slf4j
final class MarketPriceFixture {
    static final String USD_PROPERTY = "bisq.desktopUiHarness.fixture.marketPrice.usd";
    static final String EUR_PROPERTY = "bisq.desktopUiHarness.fixture.marketPrice.eur";
    static final String ARS_PROPERTY = "bisq.desktopUiHarness.fixture.marketPrice.ars";
    // In BTC per XMR
    static final String XMR_PROPERTY = "bisq.desktopUiHarness.fixture.marketPrice.xmr";
    static final String AGE_MINUTES_PROPERTY = "bisq.desktopUiHarness.fixture.marketPrice.ageMinutes";
    static final String LATER_USD_PROPERTY = "bisq.desktopUiHarness.fixture.marketPrice.later.usd";
    static final String LATER_EUR_PROPERTY = "bisq.desktopUiHarness.fixture.marketPrice.later.eur";
    // A NavigationTarget name, for example MU_SIG_TAKE_OFFER_REVIEW
    static final String LATER_ON_PROPERTY = "bisq.desktopUiHarness.fixture.marketPrice.later.on";
    static final long AHEAD_OF_PRICE_NODE_MS = TimeUnit.HOURS.toMillis(1);

    record Request(OptionalDouble usd,
                   OptionalDouble eur,
                   OptionalDouble ars,
                   OptionalDouble xmr,
                   OptionalDouble ageMinutes,
                   OptionalDouble laterUsd,
                   OptionalDouble laterEur,
                   Optional<NavigationTarget> laterOn) {
        Request(OptionalDouble usd, OptionalDouble laterUsd, Optional<NavigationTarget> laterOn) {
            this(usd, OptionalDouble.empty(), OptionalDouble.empty(), OptionalDouble.empty(), OptionalDouble.empty(),
                    laterUsd, OptionalDouble.empty(), laterOn);
        }

        private LongSupplier clock() {
            return () -> System.currentTimeMillis() + (ageMinutes.isPresent()
                    ? -TimeUnit.MINUTES.toMillis((long) ageMinutes.getAsDouble())
                    : AHEAD_OF_PRICE_NODE_MS);
        }
    }

    private MarketPriceFixture() {
    }

    static Optional<Request> fromProperties(Function<String, String> propertyReader) {
        OptionalDouble usd = readPositive(propertyReader, USD_PROPERTY);
        OptionalDouble eur = readPositive(propertyReader, EUR_PROPERTY);
        OptionalDouble ars = readPositive(propertyReader, ARS_PROPERTY);
        OptionalDouble xmr = readPositive(propertyReader, XMR_PROPERTY);
        OptionalDouble ageMinutes = readPositive(propertyReader, AGE_MINUTES_PROPERTY);
        OptionalDouble laterUsd = readPositive(propertyReader, LATER_USD_PROPERTY);
        OptionalDouble laterEur = readPositive(propertyReader, LATER_EUR_PROPERTY);
        String laterOn = propertyReader.apply(LATER_ON_PROPERTY);
        Optional<NavigationTarget> laterTarget;
        try {
            laterTarget = laterOn == null || laterOn.isBlank()
                    ? Optional.empty()
                    : Optional.of(NavigationTarget.valueOf(laterOn.trim().toUpperCase(Locale.ROOT)));
        } catch (IllegalArgumentException e) {
            throw new IllegalStateException("Invalid system property: " + LATER_ON_PROPERTY, e);
        }
        if ((laterUsd.isPresent() || laterEur.isPresent()) != laterTarget.isPresent()) {
            throw new IllegalStateException("A later price and " + LATER_ON_PROPERTY + " go together");
        }
        if (usd.isEmpty() && eur.isEmpty() && ars.isEmpty() && xmr.isEmpty() && laterTarget.isEmpty()) {
            return Optional.empty();
        }
        return Optional.of(new Request(usd, eur, ars, xmr, ageMinutes, laterUsd, laterEur, laterTarget));
    }

    private static OptionalDouble readPositive(Function<String, String> propertyReader, String property) {
        String value = propertyReader.apply(property);
        if (value == null || value.isBlank()) {
            return OptionalDouble.empty();
        }
        double price;
        try {
            price = Double.parseDouble(value.trim());
        } catch (NumberFormatException e) {
            throw new IllegalStateException("Invalid system property: " + property, e);
        }
        if (!Double.isFinite(price) || price <= 0) {
            throw new IllegalStateException("Invalid system property: " + property + " (a positive number)");
        }
        return OptionalDouble.of(price);
    }

    // As a price of the request service, which sets the source of every price it receives; the UI reads it
    static MarketPrice createUsdMarketPrice(double usd, LongSupplier clock) {
        return createMarketPrice(PriceQuote.fromFiatPrice(usd, "USD"), clock);
    }

    private static MarketPrice createMarketPrice(PriceQuote priceQuote, LongSupplier clock) {
        MarketPrice marketPrice = new MarketPrice(priceQuote,
                clock.getAsLong(),
                new MarketPriceProviderInfo(MarketPriceProvider.BISQAGGREGATE));
        marketPrice.setSource(MarketPrice.Source.REQUESTED_FROM_PRICE_NODE);
        return marketPrice;
    }

    static void apply(MarketPriceService marketPriceService,
                      Request request,
                      ReadOnlyObservable<NavigationTarget> currentNavigationTarget) {
        Optional<MarketPriceRequestService> requestService = marketPriceService instanceof DefaultMarketPriceService service
                ? service.getMarketPriceRequestService()
                : Optional.empty();
        if (requestService.isEmpty()) {
            log.warn("Harness fixture: the market price needs the market price request service and is not set");
            return;
        }
        request.usd().ifPresent(price -> put(requestService.get(), request, PriceQuote.fromFiatPrice(price, "USD")));
        request.eur().ifPresent(price -> put(requestService.get(), request, PriceQuote.fromFiatPrice(price, "EUR")));
        request.ars().ifPresent(price -> put(requestService.get(), request, PriceQuote.fromFiatPrice(price, "ARS")));
        request.xmr().ifPresent(price -> put(requestService.get(), request, PriceQuote.fromAltCoinPrice(price, "XMR")));
        request.laterOn().ifPresent(target -> ObserveOnce.runOnceWhen(currentNavigationTarget, target::equals, reached -> {
            request.laterUsd().ifPresent(price -> put(requestService.get(), request, PriceQuote.fromFiatPrice(price, "USD")));
            request.laterEur().ifPresent(price -> put(requestService.get(), request, PriceQuote.fromFiatPrice(price, "EUR")));
        }));
    }

    // The request service's map is where the price node responses arrive; the market price service takes a price
    // from it when it is newer than the one it has
    private static void put(MarketPriceRequestService requestService, Request request, PriceQuote priceQuote) {
        MarketPrice marketPrice = createMarketPrice(priceQuote, request.clock());
        requestService.getMarketPriceByCurrencyMap().put(marketPrice.getMarket(), marketPrice);
        log.info("Harness fixture: market price {} arrived", priceQuote);
    }
}

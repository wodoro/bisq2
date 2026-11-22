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
import bisq.common.market.MarketRepository;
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
 * Sets the BTC/USD market price as if the price node had sent it, so that a scenario can decide where a fixed price
 * lies against the market price. The first price arrives when the application is initialized. An optional later
 * price arrives when the scenario navigates to a named target, so that the move happens at a step which the
 * scenario controls.
 * <p>
 * The harness app requests the market prices from the price node of the configuration, and a response replaces a
 * price with an older date. Each fixture price is dated one hour ahead (the network accepts dates up to two hours
 * ahead), so the responses during a scenario, dated about now, do not replace it, and it is never stale.
 */
@Slf4j
final class MarketPriceFixture {
    static final String USD_PROPERTY = "bisq.desktopUiHarness.fixture.marketPrice.usd";
    static final String LATER_USD_PROPERTY = "bisq.desktopUiHarness.fixture.marketPrice.later.usd";
    // A NavigationTarget name, for example MU_SIG_TAKE_OFFER_REVIEW
    static final String LATER_ON_PROPERTY = "bisq.desktopUiHarness.fixture.marketPrice.later.on";
    static final long AHEAD_OF_PRICE_NODE_MS = TimeUnit.HOURS.toMillis(1);

    record Request(OptionalDouble usd, OptionalDouble laterUsd, Optional<NavigationTarget> laterOn) {
    }

    private MarketPriceFixture() {
    }

    static Optional<Request> fromProperties(Function<String, String> propertyReader) {
        OptionalDouble usd = readPrice(propertyReader, USD_PROPERTY);
        OptionalDouble laterUsd = readPrice(propertyReader, LATER_USD_PROPERTY);
        String laterOn = propertyReader.apply(LATER_ON_PROPERTY);
        Optional<NavigationTarget> laterTarget;
        try {
            laterTarget = laterOn == null || laterOn.isBlank()
                    ? Optional.empty()
                    : Optional.of(NavigationTarget.valueOf(laterOn.trim().toUpperCase(Locale.ROOT)));
        } catch (IllegalArgumentException e) {
            throw new IllegalStateException("Invalid system property: " + LATER_ON_PROPERTY, e);
        }
        if (laterUsd.isPresent() != laterTarget.isPresent()) {
            throw new IllegalStateException(LATER_USD_PROPERTY + " and " + LATER_ON_PROPERTY + " go together");
        }
        if (usd.isEmpty() && laterUsd.isEmpty()) {
            return Optional.empty();
        }
        return Optional.of(new Request(usd, laterUsd, laterTarget));
    }

    private static OptionalDouble readPrice(Function<String, String> propertyReader, String property) {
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
            throw new IllegalStateException("Invalid system property: " + property + " (a positive price)");
        }
        return OptionalDouble.of(price);
    }

    // As a price of the request service, which sets the source of every price it receives; the UI reads it
    static MarketPrice createUsdMarketPrice(double usd, LongSupplier clock) {
        MarketPrice marketPrice = new MarketPrice(PriceQuote.fromFiatPrice(usd, "USD"),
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
        request.usd().ifPresent(usd -> put(requestService.get(), usd));
        request.laterOn().ifPresent(target -> ObserveOnce.runOnceWhen(currentNavigationTarget, target::equals,
                reached -> put(requestService.get(), request.laterUsd().orElseThrow())));
    }

    // The request service's map is where the price node responses arrive; the market price service takes a price
    // from it when it is newer than the one it has
    private static void put(MarketPriceRequestService requestService, double usd) {
        MarketPrice marketPrice = createUsdMarketPrice(usd, () -> System.currentTimeMillis() + AHEAD_OF_PRICE_NODE_MS);
        requestService.getMarketPriceByCurrencyMap().put(MarketRepository.getUSDBitcoinMarket(), marketPrice);
        log.info("Harness fixture: market price {} USD per BTC arrived", usd);
    }
}

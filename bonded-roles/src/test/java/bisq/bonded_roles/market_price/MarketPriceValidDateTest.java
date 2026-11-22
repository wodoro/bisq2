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

package bisq.bonded_roles.market_price;

import bisq.common.monetary.PriceQuote;
import bisq.i18n.Res;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The MuSig take and its maker validator use a market price only while isValidDate holds, that is while the price is
 * younger than 12 hours by its own timestamp (docs/specifications/offer/mu-sig/take-offer.md, "Price").
 */
class MarketPriceValidDateTest {
    private static final long MINUTE = TimeUnit.MINUTES.toMillis(1);
    private static final long TWELVE_HOURS = TimeUnit.HOURS.toMillis(12);

    @BeforeAll
    static void setUpResources() {
        // MarketPriceProvider reads a display name from the resources
        Res.setAndApplyLanguageTag("en");
    }

    @Test
    void aPriceOneMinuteYoungerThanTwelveHoursIsValid() {
        assertThat(marketPriceDated(System.currentTimeMillis() - TWELVE_HOURS + MINUTE).isValidDate()).isTrue();
    }

    @Test
    void aPriceOneMinuteOlderThanTwelveHoursIsNotValid() {
        assertThat(marketPriceDated(System.currentTimeMillis() - TWELVE_HOURS - MINUTE).isValidDate()).isFalse();
    }

    // The network accepts a date up to two hours ahead (NetworkDataValidation.validateDate), and the age is counted
    // from that date, so such a price stays valid for up to about 14 hours after it arrives
    @Test
    void theAgeIsCountedFromTheTimestampOfThePriceAlsoWhenItLiesAhead() {
        long now = System.currentTimeMillis();
        MarketPrice dated90MinutesAhead = marketPriceDated(now + TimeUnit.MINUTES.toMillis(90));

        assertThat(dated90MinutesAhead.isValidDate()).isTrue();
        assertThat(dated90MinutesAhead.getAge()).isNegative();
    }

    private static MarketPrice marketPriceDated(long timestamp) {
        return new MarketPrice(PriceQuote.fromFiatPrice(60000, "USD"),
                timestamp,
                new MarketPriceProviderInfo(MarketPriceProvider.BISQAGGREGATE));
    }
}

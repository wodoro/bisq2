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


package bisq.common.market;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

// BU-27: only BTC/fiat markets whose market price may be a street rate get the notice
class StreetPriceMarketsTest {
    @Test
    void theArsMarketUsesAStreetPrice() {
        assertThat(StreetPriceMarkets.isStreetPriceMarket(btc("ARS", "Argentine Peso"))).isTrue();
    }

    @Test
    void otherMarketsDoNotUseAStreetPrice() {
        assertThat(StreetPriceMarkets.isStreetPriceMarket(btc("USD", "US Dollar"))).isFalse();
        assertThat(StreetPriceMarkets.isStreetPriceMarket(btc("EUR", "Euro"))).isFalse();
        assertThat(StreetPriceMarkets.isStreetPriceMarket(MarketRepository.getXmrBtcMarket())).isFalse();
    }

    private static Market btc(String quoteCurrencyCode, String quoteCurrencyName) {
        return new Market("BTC", quoteCurrencyCode, "Bitcoin", quoteCurrencyName);
    }
}

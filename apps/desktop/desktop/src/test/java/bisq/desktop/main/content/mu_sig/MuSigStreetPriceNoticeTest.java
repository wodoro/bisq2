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

package bisq.desktop.main.content.mu_sig;

import bisq.common.asset.FiatCurrencyRepository;
import bisq.common.market.Market;
import bisq.common.market.MarketRepository;
import bisq.common.market.StreetPriceMarkets;
import bisq.desktop.testutil.JavaFxToolkitExtension;
import bisq.i18n.Res;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

@ExtendWith(JavaFxToolkitExtension.class)
class MuSigStreetPriceNoticeTest {
    // A street price market without its own text would show the missing key to the user
    @Test
    void everyStreetPriceMarketHasItsOwnText() {
        List<Market> streetPriceMarkets = FiatCurrencyRepository.getAllFiatCurrencyCodes().stream()
                .map(code -> new Market("BTC", code, "Bitcoin", code))
                .filter(StreetPriceMarkets::isStreetPriceMarket)
                .toList();

        assertThat(streetPriceMarkets).isNotEmpty();
        assertThat(streetPriceMarkets).allSatisfy(market -> {
            assertThat(Res.has(MuSigStreetPriceNotice.KEY_PREFIX + market.getQuoteCurrencyCode())).isTrue();
            assertThat(MuSigStreetPriceNotice.find(market))
                    .contains(Res.get(MuSigStreetPriceNotice.KEY_PREFIX + market.getQuoteCurrencyCode()));
        });
    }

    @Test
    void aMarketWithAnOfficialPriceHasNoNotice() {
        assertThat(MuSigStreetPriceNotice.find(MarketRepository.getUSDBitcoinMarket())).isEmpty();
        assertThat(MuSigStreetPriceNotice.find(new Market("XMR", "BTC", "Monero", "Bitcoin"))).isEmpty();
    }
}

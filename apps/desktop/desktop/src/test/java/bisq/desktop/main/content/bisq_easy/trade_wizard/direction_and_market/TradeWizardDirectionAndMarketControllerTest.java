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

package bisq.desktop.main.content.bisq_easy.trade_wizard.direction_and_market;

import bisq.common.market.Market;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

// The wizard selected the market of the offerbook channel also when it had no market price, which the offer needs
// (#4271, ported from #4869)
class TradeWizardDirectionAndMarketControllerTest {
    private static final Market BTC_USD = new Market("BTC", "USD", "Bitcoin", "US Dollar");
    private static final Market BTC_EUR = new Market("BTC", "EUR", "Bitcoin", "Euro");
    private static final Market BTC_BGN = new Market("BTC", "BGN", "Bitcoin", "Bulgarian Lev");
    private static final List<Market> PRICED_MARKETS = List.of(BTC_EUR, BTC_USD);

    // Back from a later step, the step shows the market which the user chose, also when it has no offerbook channel
    @Test
    void aPricedMarketWhichTheUserChoseStaysSelected() {
        assertThat(TradeWizardDirectionAndMarketController.findMarketToSelect(PRICED_MARKETS, Optional.of(BTC_EUR),
                Optional.of(BTC_USD), Optional.of(BTC_USD))).hasValue(BTC_EUR);
    }

    @Test
    void aChosenMarketWithoutAPriceIsNotKept() {
        assertThat(TradeWizardDirectionAndMarketController.findMarketToSelect(PRICED_MARKETS, Optional.of(BTC_BGN),
                Optional.of(BTC_USD), Optional.of(BTC_EUR))).hasValue(BTC_USD);
    }

    @Test
    void theMarketOfTheSelectedChannelIsSelected() {
        assertThat(TradeWizardDirectionAndMarketController.findMarketToSelect(PRICED_MARKETS, Optional.empty(),
                Optional.of(BTC_USD), Optional.of(BTC_EUR))).hasValue(BTC_USD);
    }

    @Test
    void aChannelMarketWithoutAPriceFallsBackToTheDefaultChannel() {
        assertThat(TradeWizardDirectionAndMarketController.findMarketToSelect(PRICED_MARKETS, Optional.empty(),
                Optional.of(BTC_BGN), Optional.of(BTC_USD))).hasValue(BTC_USD);
    }

    @Test
    void withoutAPricedChannelMarketTheFirstPricedMarketIsSelected() {
        assertThat(TradeWizardDirectionAndMarketController.findMarketToSelect(PRICED_MARKETS, Optional.empty(),
                Optional.empty(), Optional.of(BTC_BGN))).hasValue(BTC_EUR);
    }

    @Test
    void withoutAnyPricedMarketNothingIsSelected() {
        assertThat(TradeWizardDirectionAndMarketController.findMarketToSelect(List.of(), Optional.empty(),
                Optional.of(BTC_BGN), Optional.of(BTC_BGN))).isEmpty();
    }
}

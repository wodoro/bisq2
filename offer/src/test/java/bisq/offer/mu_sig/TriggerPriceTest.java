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

import bisq.common.market.Market;
import bisq.common.market.MarketRepository;
import bisq.common.monetary.PriceQuote;
import bisq.offer.Direction;
import bisq.offer.price.spec.FixPriceSpec;
import bisq.offer.price.spec.FloatPriceSpec;
import bisq.offer.price.spec.MarketPriceSpec;
import org.junit.jupiter.api.Test;

import static bisq.offer.mu_sig.TriggerPrice.isMet;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

// Rules 1 to 4 of docs/specifications/offer/mu-sig/trigger-price.md
class TriggerPriceTest {
    private static final Market BTC_USD = MarketRepository.getUSDBitcoinMarket();
    private static final Market BTC_EUR = new Market("BTC", "EUR", "Bitcoin", "Euro");
    private static final Market XMR_BTC = MarketRepository.getXmrBtcMarket();
    private static final PriceQuote TRIGGER_60000_USD = PriceQuote.fromFiatPrice(60_000, "USD");

    @Test
    void aSellingOfferIsMetBelowTheTriggerOnly() {
        assertThat(isMet(Direction.SELL, BTC_USD, usd(59_999), TRIGGER_60000_USD)).isTrue();
        assertThat(isMet(Direction.SELL, BTC_USD, usd(60_000), TRIGGER_60000_USD)).isFalse();
        assertThat(isMet(Direction.SELL, BTC_USD, usd(60_001), TRIGGER_60000_USD)).isFalse();
    }

    @Test
    void aBuyingOfferIsMetAboveTheTriggerOnly() {
        assertThat(isMet(Direction.BUY, BTC_USD, usd(60_001), TRIGGER_60000_USD)).isTrue();
        assertThat(isMet(Direction.BUY, BTC_USD, usd(60_000), TRIGGER_60000_USD)).isFalse();
        assertThat(isMet(Direction.BUY, BTC_USD, usd(59_999), TRIGGER_60000_USD)).isFalse();
    }

    // In XMR/BTC the offer direction is the XMR side: BUY buys XMR and so sells Bitcoin. The price is in BTC per XMR,
    // so the comparison of the Bitcoin side direction is inverted.
    @Test
    void theComparisonIsInvertedWhenBitcoinIsTheQuoteCurrency() {
        PriceQuote trigger = xmr(0.003);
        // Sells Bitcoin: met when Bitcoin is cheap, which is a high price in BTC per XMR
        assertThat(isMet(Direction.BUY, XMR_BTC, xmr(0.00300001), trigger)).isTrue();
        assertThat(isMet(Direction.BUY, XMR_BTC, xmr(0.003), trigger)).isFalse();
        assertThat(isMet(Direction.BUY, XMR_BTC, xmr(0.00299999), trigger)).isFalse();
        // Buys Bitcoin
        assertThat(isMet(Direction.SELL, XMR_BTC, xmr(0.00299999), trigger)).isTrue();
        assertThat(isMet(Direction.SELL, XMR_BTC, xmr(0.003), trigger)).isFalse();
        assertThat(isMet(Direction.SELL, XMR_BTC, xmr(0.00300001), trigger)).isFalse();
    }

    // A screen of the XMR/BTC market shows a BUY offer as one which sells Bitcoin; the rule takes the offer direction,
    // so passing the shown Bitcoin side direction instead would give the opposite result
    @Test
    void theRuleTakesTheDirectionOfTheOfferAndNotTheShownDirection() {
        PriceQuote trigger = xmr(0.003);
        PriceQuote highPrice = xmr(0.0031);
        Direction offerDirection = Direction.BUY;
        Direction shownBitcoinSideDirection = offerDirection.mirror();

        assertThat(isMet(offerDirection, XMR_BTC, highPrice, trigger)).isTrue();
        assertThat(isMet(shownBitcoinSideDirection, XMR_BTC, highPrice, trigger)).isFalse();
    }

    @Test
    void aQuoteOfAnotherMarketIsRefused() {
        PriceQuote eur = PriceQuote.fromFiatPrice(60_000, "EUR");
        assertThatThrownBy(() -> isMet(Direction.SELL, BTC_USD, usd(59_000), eur))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> isMet(Direction.SELL, BTC_USD, eur, TRIGGER_60000_USD))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> isMet(Direction.SELL, BTC_EUR, usd(59_000), TRIGGER_60000_USD))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void aPriceWhichIsNotPositiveIsRefused() {
        PriceQuote zero = PriceQuote.fromPrice(0, BTC_USD);
        PriceQuote negative = PriceQuote.fromPrice(-1, BTC_USD);
        assertThatThrownBy(() -> isMet(Direction.SELL, BTC_USD, zero, TRIGGER_60000_USD))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> isMet(Direction.BUY, BTC_USD, negative, TRIGGER_60000_USD))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> isMet(Direction.SELL, BTC_USD, usd(59_000), zero))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> isMet(Direction.BUY, BTC_USD, usd(61_000), negative))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void aMarketWithoutBitcoinIsRefused() {
        Market eurUsd = new Market("EUR", "USD", "Euro", "US Dollar");
        PriceQuote quote = PriceQuote.fromPrice(1.1, "EUR", "USD");
        assertThatThrownBy(() -> isMet(Direction.SELL, eurUsd, quote, quote))
                .isInstanceOf(IllegalArgumentException.class);
    }

    // Rule 5
    @Test
    void onlyAMarketBasedPriceMayHaveATriggerPrice() {
        assertThat(TriggerPrice.isAllowedFor(new MarketPriceSpec())).isTrue();
        assertThat(TriggerPrice.isAllowedFor(new FloatPriceSpec(0.02))).isTrue();
        assertThat(TriggerPrice.isAllowedFor(new FixPriceSpec(TRIGGER_60000_USD))).isFalse();
    }

    private static PriceQuote usd(long price) {
        return PriceQuote.fromFiatPrice(price, "USD");
    }

    private static PriceQuote xmr(double btcPerXmr) {
        return PriceQuote.fromPrice(btcPerXmr, "XMR", "BTC");
    }
}

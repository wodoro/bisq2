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

import bisq.account.payment_method.crypto.CryptoPaymentMethod;
import bisq.bonded_roles.market_price.MarketPrice;
import bisq.bonded_roles.market_price.MarketPriceProviderInfo;
import bisq.common.market.Market;
import bisq.common.market.MarketRepository;
import bisq.common.monetary.PriceQuote;
import bisq.offer.Direction;
import bisq.offer.mu_sig.MuSigTriggerPriceException.Reason;
import bisq.offer.price.spec.FixPriceSpec;
import bisq.offer.price.spec.FloatPriceSpec;
import bisq.offer.price.spec.MarketPriceSpec;
import bisq.offer.price.spec.PriceSpec;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;
import java.util.concurrent.TimeUnit;

import static bisq.offer.mu_sig.TriggerPrice.isMet;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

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

    // The table of rule 1, which the create offer screen describes to the maker
    @Test
    void aSellingOfferIsMetBelowExceptWhenBitcoinIsTheQuoteCurrency() {
        assertThat(TriggerPrice.isMetBelow(Direction.SELL, BTC_USD)).isTrue();
        assertThat(TriggerPrice.isMetBelow(Direction.BUY, BTC_USD)).isFalse();
        assertThat(TriggerPrice.isMetBelow(Direction.SELL, XMR_BTC)).isFalse();
        assertThat(TriggerPrice.isMetBelow(Direction.BUY, XMR_BTC)).isTrue();
    }

    // The price of XMR/BTC is in BTC per XMR, so a high price means that Bitcoin is cheap and the comparison is inverted
    @Test
    void theComparisonIsInvertedWhenBitcoinIsTheQuoteCurrency() {
        PriceQuote trigger = xmr(0.003);
        assertThat(isMet(Direction.SELL, XMR_BTC, xmr(0.00300001), trigger)).isTrue();
        assertThat(isMet(Direction.SELL, XMR_BTC, xmr(0.003), trigger)).isFalse();
        assertThat(isMet(Direction.SELL, XMR_BTC, xmr(0.00299999), trigger)).isFalse();

        assertThat(isMet(Direction.BUY, XMR_BTC, xmr(0.00299999), trigger)).isTrue();
        assertThat(isMet(Direction.BUY, XMR_BTC, xmr(0.003), trigger)).isFalse();
        assertThat(isMet(Direction.BUY, XMR_BTC, xmr(0.00300001), trigger)).isFalse();
    }

    // A screen of the XMR/BTC market shows the offer which sells Bitcoin as one which buys XMR. The rule takes the
    // stored direction of the offer; the shown one would give the opposite result.
    @Test
    void theRuleTakesTheDirectionOfTheOfferAndNotTheShownDirection() {
        PriceQuote trigger = xmr(0.003);
        PriceQuote highPrice = xmr(0.0031);
        Direction shownDirection = Direction.BUY;
        MuSigOffer offer = MuSigOfferTest.offer(XMR_BTC,
                Direction.displayDirectionToOfferDirection(shownDirection, XMR_BTC),
                List.of(new CryptoPaymentMethod("XMR")));

        assertThat(offer.getDisplayDirection()).isEqualTo(shownDirection);
        assertThat(isMet(offer.getDirection(), XMR_BTC, highPrice, trigger)).isTrue();
        assertThat(isMet(shownDirection, XMR_BTC, highPrice, trigger)).isFalse();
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

    // Rule 11
    @Test
    void aTriggerPriceIsRefusedWithItsReason() {
        Optional<MarketPrice> price = marketPrice(usd(61_000), 0);
        assertThat(findRefusal(new FixPriceSpec(usd(61_000)), TRIGGER_60000_USD, price))
                .hasValue(Reason.FIXED_PRICE_OFFER);
        assertThat(findRefusal(new MarketPriceSpec(), PriceQuote.fromFiatPrice(60_000, "EUR"), price))
                .hasValue(Reason.OTHER_MARKET);
        assertThat(findRefusal(new MarketPriceSpec(), PriceQuote.fromPrice(0, BTC_USD), price))
                .hasValue(Reason.NOT_POSITIVE);
        assertThat(findRefusal(new MarketPriceSpec(), usd(61_001), price)).hasValue(Reason.ALREADY_MET);
        assertThat(findRefusal(new FloatPriceSpec(0.1), usd(61_000), price)).isEmpty();
    }

    // Rules 11 and 12: only a fresh price of the offer market decides that it is met
    @Test
    void withoutAFreshPriceOfTheMarketOnlyTheTermsDecide() {
        for (Optional<MarketPrice> price : List.of(Optional.<MarketPrice>empty(),
                marketPrice(usd(59_000), 6),
                marketPrice(PriceQuote.fromFiatPrice(59_000, "EUR"), 0))) {
            assertThat(findRefusal(new MarketPriceSpec(), TRIGGER_60000_USD, price)).isEmpty();
            assertThat(findRefusal(new MarketPriceSpec(), PriceQuote.fromPrice(-1, BTC_USD), price))
                    .hasValue(Reason.NOT_POSITIVE);
        }
    }

    // The text of the refusal names the market price which decided, and never the trigger price
    @Test
    void onlyARefusalByTheMarketPriceHoldsThatPrice() {
        Optional<MarketPrice> price = marketPrice(usd(61_000), 0);
        assertThat(TriggerPrice.findRefusal(Direction.SELL, BTC_USD, new MarketPriceSpec(), usd(61_001), price))
                .hasValue(new TriggerPriceRefusal(Reason.ALREADY_MET, Optional.of(usd(61_000))));
        assertThat(TriggerPrice.findRefusal(Direction.SELL, BTC_USD, new FixPriceSpec(usd(61_000)), usd(61_001), price))
                .hasValue(new TriggerPriceRefusal(Reason.FIXED_PRICE_OFFER, Optional.empty()));
    }

    private static Optional<Reason> findRefusal(PriceSpec priceSpec,
                                                PriceQuote triggerPrice,
                                                Optional<MarketPrice> marketPrice) {
        return TriggerPrice.findRefusal(Direction.SELL, BTC_USD, priceSpec, triggerPrice, marketPrice)
                .map(TriggerPriceRefusal::reason);
    }

    private static Optional<MarketPrice> marketPrice(PriceQuote quote, long minutesOld) {
        return Optional.of(new MarketPrice(quote,
                System.currentTimeMillis() - TimeUnit.MINUTES.toMillis(minutesOld),
                mock(MarketPriceProviderInfo.class)));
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

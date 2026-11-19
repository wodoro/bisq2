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

package bisq.offer.mu_sig.use_case.create_offer.amount;

import bisq.common.market.Market;
import bisq.common.market.MarketRepository;
import bisq.common.monetary.Coin;
import bisq.common.monetary.Fiat;
import bisq.common.monetary.MonetaryRange;
import bisq.common.monetary.PriceQuote;
import bisq.common.monetary.TradeAmount;
import bisq.common.monetary.TradeAmountRange;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

// The static conversions of AmountSelection between slider values, input amounts and trade amounts
class AmountSelectionConversionTest {
    private final Market usdMarket = MarketRepository.getUSDBitcoinMarket();
    private final Market eurMarket = new Market("BTC", "EUR", "Bitcoin", "Euro");
    private final PriceQuote usdQuote = PriceQuote.fromFiatPrice(100_000, "USD");
    // 100 USD to 1000 USD
    private final MonetaryRange usdRange = new MonetaryRange(Fiat.fromFaceValue(100, "USD"),
            Fiat.fromFaceValue(1000, "USD"));

    @Test
    void theEndsOfTheSliderSelectTheEndsOfTheRange() {
        assertEquals(1_000_000L, AmountSelection.getAmountValueFromSliderValue(usdRange, 0));
        assertEquals(10_000_000L, AmountSelection.getAmountValueFromSliderValue(usdRange, 1));
        assertEquals(5_500_000L, AmountSelection.getAmountValueFromSliderValue(usdRange, 0.5));
    }

    @Test
    void aSliderValueRoundsToTheNearestSmallestUnit() {
        MonetaryRange range = new MonetaryRange(Fiat.fromValue(1, "USD", 4), Fiat.fromValue(4, "USD", 4));

        // 1 + 0.5 * 3 = 2.5, rounded half up
        assertEquals(3L, AmountSelection.getAmountValueFromSliderValue(range, 0.5));
        assertEquals(1L, AmountSelection.getAmountValueFromSliderValue(range, 0.1));
    }

    @Test
    void anAmountMapsToItsPositionOnTheSlider() {
        assertEquals(0, AmountSelection.toSliderValueFromAmount(Fiat.fromFaceValue(100, "USD"), usdRange), 1e-9);
        assertEquals(1, AmountSelection.toSliderValueFromAmount(Fiat.fromFaceValue(1000, "USD"), usdRange), 1e-9);
        assertEquals(0.5, AmountSelection.toSliderValueFromAmount(Fiat.fromFaceValue(550, "USD"), usdRange), 1e-9);
    }

    @Test
    void anAmountOutsideOfTheRangeMapsToTheNearestEndOfTheSlider() {
        assertEquals(0, AmountSelection.toSliderValueFromAmount(Fiat.fromFaceValue(50, "USD"), usdRange), 1e-9);
        assertEquals(1, AmountSelection.toSliderValueFromAmount(Fiat.fromFaceValue(5000, "USD"), usdRange), 1e-9);
    }

    @Test
    void aRangeWithoutWidthMapsEveryAmountToTheStartOfTheSlider() {
        MonetaryRange range = new MonetaryRange(Fiat.fromFaceValue(100, "USD"), Fiat.fromFaceValue(100, "USD"));

        assertEquals(0, AmountSelection.toSliderValueFromAmount(Fiat.fromFaceValue(100, "USD"), range), 1e-9);
        assertEquals(100 * 10_000L, AmountSelection.getAmountValueFromSliderValue(range, 0.7));
    }

    @Test
    void aSliderValueSurvivesTheRoundTripThroughTheAmount() {
        for (double sliderValue : new double[]{0, 0.25, 0.5, 0.75, 1}) {
            long amountValue = AmountSelection.getAmountValueFromSliderValue(usdRange, sliderValue);
            Fiat amount = Fiat.fromValue(amountValue, "USD", 4);
            assertEquals(sliderValue, AmountSelection.toSliderValueFromAmount(amount, usdRange), 1e-9);
        }
    }

    @Test
    void aQuoteSideSliderValueGivesTheTradeAmountAtThePrice() {
        TradeAmount tradeAmount = AmountSelection.toTradeAmountFromSliderValue(usdMarket, usdQuote, usdRange,
                Fiat.fromFaceValue(100, "USD"), 0.5);

        assertEquals(Fiat.fromFaceValue(550, "USD"), tradeAmount.getQuoteSideAmount());
        // 550 USD at 100,000 USD per BTC
        assertEquals(Coin.asBtcFromValue(550_000), tradeAmount.getBaseSideAmount());
    }

    @Test
    void aBaseSideSliderValueGivesTheTradeAmountAtThePrice() {
        MonetaryRange btcRange = new MonetaryRange(Coin.asBtcFromValue(100_000), Coin.asBtcFromValue(1_000_000));

        TradeAmount tradeAmount = AmountSelection.toTradeAmountFromSliderValue(usdMarket, usdQuote, btcRange,
                Coin.asBtcFromValue(100_000), 0.5);

        assertEquals(Coin.asBtcFromValue(550_000), tradeAmount.getBaseSideAmount());
        assertEquals(Fiat.fromFaceValue(550, "USD"), tradeAmount.getQuoteSideAmount());
    }

    @Test
    void theNewPriceChangesOnlyThePassiveSide() {
        TradeAmount tradeAmount = new TradeAmount(Coin.asBtcFromValue(1_000_000), Fiat.fromFaceValue(900, "USD"));

        TradeAmount baseInput = AmountSelection.applyPriceQuoteToPassiveSide(tradeAmount, usdQuote, true);
        assertEquals(Coin.asBtcFromValue(1_000_000), baseInput.getBaseSideAmount());
        assertEquals(Fiat.fromFaceValue(1000, "USD"), baseInput.getQuoteSideAmount());

        TradeAmount quoteInput = AmountSelection.applyPriceQuoteToPassiveSide(tradeAmount, usdQuote, false);
        assertEquals(Fiat.fromFaceValue(900, "USD"), quoteInput.getQuoteSideAmount());
        assertEquals(Coin.asBtcFromValue(900_000), quoteInput.getBaseSideAmount());
    }

    @Test
    void theDependenciesNeedAMarketAndAPriceOfThatMarket() {
        assertFalse(AmountSelection.dependenciesValid(null, usdQuote, null));
        assertFalse(AmountSelection.dependenciesValid(usdMarket, null, null));
        assertFalse(AmountSelection.dependenciesValid(eurMarket, usdQuote, null));
        // Limits which are not known yet do not block the selection
        assertTrue(AmountSelection.dependenciesValid(usdMarket, usdQuote, null));
    }

    @Test
    void theDependenciesNeedLimitsOfTheSameMarket() {
        TradeAmountRange usdLimits = new TradeAmountRange(usdAmount(100), usdAmount(1000));
        TradeAmountRange eurLimits = new TradeAmountRange(eurAmount(100), eurAmount(1000));

        assertTrue(AmountSelection.dependenciesValid(usdMarket, usdQuote, usdLimits));
        assertFalse(AmountSelection.dependenciesValid(usdMarket, usdQuote, eurLimits));
    }

    @Test
    void aTradeAmountMatchesTheMarketOnlyWithBothCurrencies() {
        assertTrue(AmountSelection.matchingMarket(usdMarket, usdAmount(100)));
        assertFalse(AmountSelection.matchingMarket(usdMarket, eurAmount(100)));
        // The sides swapped
        assertFalse(AmountSelection.matchingMarket(usdMarket,
                new TradeAmount(Fiat.fromFaceValue(100, "USD"), Coin.asBtcFromValue(100_000))));
    }

    private static TradeAmount usdAmount(double faceValue) {
        return new TradeAmount(Coin.asBtcFromValue((long) (faceValue * 1_000)), Fiat.fromFaceValue(faceValue, "USD"));
    }

    private static TradeAmount eurAmount(double faceValue) {
        return new TradeAmount(Coin.asBtcFromValue((long) (faceValue * 1_000)), Fiat.fromFaceValue(faceValue, "EUR"));
    }
}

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

package bisq.offer.mu_sig.use_case.create_offer.price.limits;

import bisq.common.market.Market;
import bisq.common.market.MarketRepository;
import bisq.common.monetary.Coin;
import bisq.common.monetary.Fiat;
import bisq.common.monetary.PriceQuote;
import bisq.common.monetary.PriceQuoteRange;
import bisq.offer.price.spec.FixPriceSpec;
import bisq.offer.price.spec.FloatPriceSpec;
import bisq.offer.price.spec.MarketPriceSpec;
import bisq.offer.price.spec.PriceSpec;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.Optional;
import java.util.stream.Stream;

import static bisq.offer.mu_sig.use_case.create_offer.price.limits.PriceLimits.StructuralViolation.FIXED_PRICE_MARKET_MISMATCH;
import static bisq.offer.mu_sig.use_case.create_offer.price.limits.PriceLimits.StructuralViolation.FLOAT_PERCENTAGE_OUT_OF_BOUNDS;
import static bisq.offer.mu_sig.use_case.create_offer.price.limits.PriceLimits.StructuralViolation.UNSUPPORTED_PRICE_SPEC;
import static bisq.offer.mu_sig.use_case.create_offer.price.limits.PriceLimits.Verdict.FIXED_PRICE_OUT_OF_BOUNDS;
import static bisq.offer.mu_sig.use_case.create_offer.price.limits.PriceLimits.Verdict.NO_USABLE_MARKET_PRICE;
import static bisq.offer.mu_sig.use_case.create_offer.price.limits.PriceLimits.Verdict.STRUCTURAL_VIOLATION;
import static bisq.offer.mu_sig.use_case.create_offer.price.limits.PriceLimits.Verdict.WITHIN_BOUNDS;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

/**
 * The bound of an offer price is the create-offer envelope: the resolved quote lies between the market price -10%
 * and +50%, inclusive, for every price specification (take-offer.md, "Price").
 */
class PriceLimitsTest {
    private static final Market BTC_USD = new Market("BTC", "USD", "Bitcoin", "US Dollar");
    private static final Market BTC_EUR = new Market("BTC", "EUR", "Bitcoin", "Euro");
    private static final Market XMR_BTC = MarketRepository.getXmrBtcMarket();
    // 50,000 USD per BTC at the USD precision of 4: the envelope is 45,000 to 75,000 USD.
    private static final PriceQuote MARKET = PriceQuote.fromPrice(500_000_000L, BTC_USD);
    private static final long MIN_VALUE = 450_000_000L;
    private static final long MAX_VALUE = 750_000_000L;

    @Test
    void envelopeIsMinusTenToPlusFiftyPercentOfTheMarketPrice() {
        PriceQuoteRange range = PriceLimits.rangeFor(MARKET);

        assertThat(range.getMin().getValue()).isEqualTo(MIN_VALUE);
        assertThat(range.getMax().getValue()).isEqualTo(MAX_VALUE);
    }

    @ParameterizedTest
    @ValueSource(longs = {MIN_VALUE, 500_000_000L, MAX_VALUE})
    void fixedPriceAtOrInsideTheEnvelopeIsWithinBounds(long value) {
        assertThat(PriceLimits.evaluate(fixed(value, BTC_USD), BTC_USD, Optional.of(MARKET))).isEqualTo(WITHIN_BOUNDS);
    }

    @ParameterizedTest
    @ValueSource(longs = {MIN_VALUE - 1, MAX_VALUE + 1})
    void fixedPriceOneTickOutsideTheEnvelopeIsOutOfBounds(long value) {
        assertThat(PriceLimits.evaluate(fixed(value, BTC_USD), BTC_USD, Optional.of(MARKET)))
                .isEqualTo(FIXED_PRICE_OUT_OF_BOUNDS);
    }

    // A fixed price outside the envelope is not structural: it can come back inside when the market price moves.
    @Test
    void fixedPriceOutOfBoundsIsReadmittedWhenTheMarketPriceMoves() {
        PriceSpec fiftyOnePercentAbove = fixed(755_000_000L, BTC_USD);
        PriceQuote higherMarket = PriceQuote.fromPrice(510_000_000L, BTC_USD);

        assertThat(PriceLimits.evaluate(fiftyOnePercentAbove, BTC_USD, Optional.of(MARKET)))
                .isEqualTo(FIXED_PRICE_OUT_OF_BOUNDS);
        assertThat(PriceLimits.evaluate(fiftyOnePercentAbove, BTC_USD, Optional.of(higherMarket)))
                .isEqualTo(WITHIN_BOUNDS);
        assertThat(PriceLimits.findStructuralViolation(fiftyOnePercentAbove, BTC_USD)).isEmpty();
    }

    // The market check runs before any quote comparison, which would throw on a currency mismatch.
    @Test
    void fixedPriceOfAnotherMarketIsAStructuralViolationAndDoesNotThrow() {
        PriceSpec eurPrice = fixed(500_000_000L, BTC_EUR);

        assertThat(PriceLimits.evaluate(eurPrice, BTC_USD, Optional.of(MARKET))).isEqualTo(STRUCTURAL_VIOLATION);
        assertThat(PriceLimits.findStructuralViolation(eurPrice, BTC_USD)).contains(FIXED_PRICE_MARKET_MISMATCH);
    }

    @ParameterizedTest
    @ValueSource(doubles = {PriceLimits.MIN_PERCENTAGE_FROM_MARKET_PRICE, 0, 0.1, PriceLimits.MAX_PERCENTAGE_FROM_MARKET_PRICE})
    void floatPercentageAtOrInsideTheLimitsIsWithinBounds(double percentage) {
        assertThat(PriceLimits.findStructuralViolation(new FloatPriceSpec(percentage), BTC_USD)).isEmpty();
        assertThat(PriceLimits.evaluate(new FloatPriceSpec(percentage), BTC_USD, Optional.of(MARKET)))
                .isEqualTo(WITHIN_BOUNDS);
    }

    @ParameterizedTest
    @ValueSource(doubles = {-0.1001, 0.5001, 0.6, -0.5})
    void floatPercentageJustOutsideTheLimitsIsAStructuralViolation(double percentage) {
        assertThat(PriceLimits.findStructuralViolation(new FloatPriceSpec(percentage), BTC_USD))
                .contains(FLOAT_PERCENTAGE_OUT_OF_BOUNDS);
        // No market price can make it valid.
        assertThat(PriceLimits.evaluate(new FloatPriceSpec(percentage), BTC_USD, Optional.of(MARKET)))
                .isEqualTo(STRUCTURAL_VIOLATION);
    }

    @Test
    void marketPriceSpecIsAlwaysWithinBounds() {
        assertThat(PriceLimits.findStructuralViolation(new MarketPriceSpec(), BTC_USD)).isEmpty();
        assertThat(PriceLimits.evaluate(new MarketPriceSpec(), BTC_USD, Optional.of(MARKET))).isEqualTo(WITHIN_BOUNDS);
    }

    // Without a usable market price the bound of a fixed price is not decided, and the verdict says so: a caller
    // cannot read it as within the bound. The caller decides what it means: the take fails closed on the missing
    // price, the offerbook does not hide the offer for it.
    @Test
    void withoutAUsableMarketPriceTheBoundOfAFixedPriceIsNotDecided() {
        PriceSpec farAbove = fixed(MAX_VALUE * 2, BTC_USD);
        PriceQuote eurMarketPrice = PriceQuote.fromPrice(500_000_000L, BTC_EUR);
        PriceQuote zeroMarketPrice = new PriceQuote(0, Coin.asBtcFromFaceValue(1.0), Fiat.fromValue(0, "USD"));

        assertThat(PriceLimits.evaluate(farAbove, BTC_USD, Optional.empty())).isEqualTo(NO_USABLE_MARKET_PRICE);
        assertThat(PriceLimits.evaluate(farAbove, BTC_USD, Optional.of(eurMarketPrice))).isEqualTo(NO_USABLE_MARKET_PRICE);
        assertThat(PriceLimits.evaluate(farAbove, BTC_USD, Optional.of(zeroMarketPrice))).isEqualTo(NO_USABLE_MARKET_PRICE);
        // The structural part needs no market price
        assertThat(PriceLimits.evaluate(new FloatPriceSpec(0.6), BTC_USD, Optional.empty())).isEqualTo(STRUCTURAL_VIOLATION);
        assertThat(PriceLimits.evaluate(new FloatPriceSpec(0.1), BTC_USD, Optional.empty())).isEqualTo(WITHIN_BOUNDS);
        assertThat(PriceLimits.evaluate(new MarketPriceSpec(), BTC_USD, Optional.empty())).isEqualTo(WITHIN_BOUNDS);
    }

    @Test
    void unknownPriceSpecFailsClosed() {
        PriceSpec unknown = mock(PriceSpec.class);

        assertThat(PriceLimits.findStructuralViolation(unknown, BTC_USD)).contains(UNSUPPORTED_PRICE_SPEC);
        assertThat(PriceLimits.findStructuralViolation(null, BTC_USD)).contains(UNSUPPORTED_PRICE_SPEC);
        assertThat(PriceLimits.evaluate(unknown, BTC_USD, Optional.of(MARKET))).isEqualTo(STRUCTURAL_VIOLATION);
    }

    // Market prices as the price feed builds them (MarketPriceRequestService: PriceQuote.fromPrice of a double), with
    // values that do not divide evenly, and a market whose quote side is Bitcoin
    static Stream<Arguments> marketPrices() {
        return Stream.of(
                Arguments.of(BTC_USD, PriceQuote.fromPrice(52_345.6789, "BTC", "USD")),
                Arguments.of(BTC_USD, PriceQuote.fromPrice(97_531.0123, "BTC", "USD")),
                Arguments.of(BTC_EUR, PriceQuote.fromPrice(48_765.4321, "BTC", "EUR")),
                Arguments.of(XMR_BTC, PriceQuote.fromPrice(0.00312345, "XMR", "BTC")),
                Arguments.of(XMR_BTC, PriceQuote.fromPrice(0.00271828, "XMR", "BTC")));
    }

    // The create flow clamps a price into rangeFor, so whatever it produces is inside the bound, and the ends of the
    // range are the last accepted ticks
    @ParameterizedTest
    @MethodSource("marketPrices")
    void whatTheCreateFlowCanProduceIsExactlyWhatIsInsideTheBound(Market market, PriceQuote marketPrice) {
        PriceQuoteRange range = PriceLimits.rangeFor(marketPrice);
        long min = range.getMin().getValue();
        long max = range.getMax().getValue();
        PriceQuote farBelow = PriceQuote.fromPrice(1L, market);
        PriceQuote farAbove = PriceQuote.fromPrice(max * 10, market);

        assertThat(PriceLimits.evaluate(new FixPriceSpec(PriceLimits.clamp(farBelow, range)), market, Optional.of(marketPrice)))
                .isEqualTo(WITHIN_BOUNDS);
        assertThat(PriceLimits.evaluate(new FixPriceSpec(PriceLimits.clamp(farAbove, range)), market, Optional.of(marketPrice)))
                .isEqualTo(WITHIN_BOUNDS);
        assertThat(PriceLimits.evaluate(fixed(min, market), market, Optional.of(marketPrice))).isEqualTo(WITHIN_BOUNDS);
        assertThat(PriceLimits.evaluate(fixed(max, market), market, Optional.of(marketPrice))).isEqualTo(WITHIN_BOUNDS);
        assertThat(PriceLimits.evaluate(fixed(min - 1, market), market, Optional.of(marketPrice)))
                .isEqualTo(FIXED_PRICE_OUT_OF_BOUNDS);
        assertThat(PriceLimits.evaluate(fixed(max + 1, market), market, Optional.of(marketPrice)))
                .isEqualTo(FIXED_PRICE_OUT_OF_BOUNDS);
    }

    // rangeFor rebuilds the ends in the canonical precision, so a market price quote of another precision gives the
    // same bound as the canonical quote of the same price
    @Test
    void aMarketPriceOfAnotherPrecisionGivesTheSameBound() {
        PriceQuote eightDecimalMarket = new PriceQuote(5_000_000_000_000L,
                new Coin("BTC", 100_000_000L, "BTC", 8, 4),
                new Fiat("USD", 5_000_000_000_000L, "USD", 8, 2));

        assertThat(eightDecimalMarket.getPrecision()).isNotEqualTo(MARKET.getPrecision());
        assertThat(PriceLimits.rangeFor(eightDecimalMarket)).isEqualTo(PriceLimits.rangeFor(MARKET));
        assertThat(PriceLimits.evaluate(fixed(MIN_VALUE, BTC_USD), BTC_USD, Optional.of(eightDecimalMarket)))
                .isEqualTo(WITHIN_BOUNDS);
        assertThat(PriceLimits.evaluate(fixed(MIN_VALUE - 1, BTC_USD), BTC_USD, Optional.of(eightDecimalMarket)))
                .isEqualTo(FIXED_PRICE_OUT_OF_BOUNDS);
        assertThat(PriceLimits.evaluate(fixed(MAX_VALUE + 1, BTC_USD), BTC_USD, Optional.of(eightDecimalMarket)))
                .isEqualTo(FIXED_PRICE_OUT_OF_BOUNDS);
    }

    // 1.5 times this market price does not fit a long at the USD precision, so the range cannot be built
    @Test
    void marketPriceWhoseRangeOverflowsLeavesTheBoundUndecidedAndDoesNotThrow() {
        PriceQuote overflowingMarket = PriceQuote.fromPrice(7_000_000_000_000_000_000L, BTC_USD);

        assertThat(PriceLimits.evaluate(fixed(MIN_VALUE, BTC_USD), BTC_USD, Optional.of(overflowingMarket)))
                .isEqualTo(NO_USABLE_MARKET_PRICE);
    }

    private static PriceSpec fixed(long value, Market market) {
        return new FixPriceSpec(PriceQuote.fromPrice(value, market));
    }
}

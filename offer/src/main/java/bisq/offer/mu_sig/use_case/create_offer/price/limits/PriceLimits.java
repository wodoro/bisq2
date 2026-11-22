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
import bisq.common.monetary.PriceQuote;
import bisq.common.monetary.PriceQuoteRange;
import bisq.common.util.MathUtils;
import bisq.offer.price.PriceUtil;
import bisq.offer.price.spec.FixPriceSpec;
import bisq.offer.price.spec.FloatPriceSpec;
import bisq.offer.price.spec.MarketPriceSpec;
import bisq.offer.price.spec.PriceSpec;
import lombok.extern.slf4j.Slf4j;

import java.util.Optional;

import static com.google.common.base.Preconditions.checkArgument;
import static com.google.common.base.Preconditions.checkNotNull;

/**
 * Stateless price-limit policy for the allowed floating range relative to a market price. Every
 * method derives its result from the explicitly supplied market price quote, so a limit can never
 * be stale relative to the price it is applied together with.
 * <p>
 * The same envelope is the bound of an offer price for the take side and the offerbook
 * (take-offer.md, "Price"): one rule on the resolved quote for every price specification, so
 * what the create flow can produce is exactly what is inside the bound.
 */
@Slf4j
public class PriceLimits {
    public static final double MIN_PERCENTAGE_FROM_MARKET_PRICE = -0.1;
    public static final double MAX_PERCENTAGE_FROM_MARKET_PRICE = 0.5;

    /** A violation which does not depend on the market price, so no market price makes the offer valid. */
    public enum StructuralViolation {
        /** The floating percentage is outside the constants. */
        FLOAT_PERCENTAGE_OUT_OF_BOUNDS,
        /** The fixed price is a quote of another market. */
        FIXED_PRICE_MARKET_MISMATCH,
        /** A price specification this policy does not know: fail closed. */
        UNSUPPORTED_PRICE_SPEC
    }

    /**
     * The outcome of the whole bound. A missing market price is an outcome of its own, so that a caller cannot read
     * an undecided bound as a valid one.
     */
    public enum Verdict {
        WITHIN_BOUNDS,
        /** See {@link #findStructuralViolation(PriceSpec, Market)} for the violation. */
        STRUCTURAL_VIOLATION,
        /** The fixed price is outside the envelope of the current market price. It can come back inside. */
        FIXED_PRICE_OUT_OF_BOUNDS,
        /** A fixed price without a positive market price of the same market: the bound is not decided. */
        NO_USABLE_MARKET_PRICE
    }

    private PriceLimits() {
    }

    public static double clamp(double pricePercentage) {
        checkArgument(Double.isFinite(pricePercentage), "pricePercentage must be finite");
        return MathUtils.bounded(MIN_PERCENTAGE_FROM_MARKET_PRICE, MAX_PERCENTAGE_FROM_MARKET_PRICE, pricePercentage);
    }

    public static PriceQuoteRange rangeFor(PriceQuote marketPriceQuote) {
        checkNotNull(marketPriceQuote, "marketPriceQuote must not be null");
        return new PriceQuoteRange(
                PriceUtil.fromMarketPriceMarkup(marketPriceQuote, MIN_PERCENTAGE_FROM_MARKET_PRICE),
                PriceUtil.fromMarketPriceMarkup(marketPriceQuote, MAX_PERCENTAGE_FROM_MARKET_PRICE));
    }

    /**
     * The part of the bound which does not depend on the market price. The price specification is peer data, so this
     * never throws on it.
     */
    public static Optional<StructuralViolation> findStructuralViolation(PriceSpec priceSpec, Market market) {
        checkNotNull(market, "market must not be null");
        if (priceSpec instanceof FloatPriceSpec floatPriceSpec) {
            double percentage = floatPriceSpec.getPercentage();
            return percentage < MIN_PERCENTAGE_FROM_MARKET_PRICE || percentage > MAX_PERCENTAGE_FROM_MARKET_PRICE
                    ? Optional.of(StructuralViolation.FLOAT_PERCENTAGE_OUT_OF_BOUNDS)
                    : Optional.empty();
        } else if (priceSpec instanceof FixPriceSpec fixPriceSpec) {
            return market.equals(fixPriceSpec.getPriceQuote().getMarket())
                    ? Optional.empty()
                    : Optional.of(StructuralViolation.FIXED_PRICE_MARKET_MISMATCH);
        } else if (priceSpec instanceof MarketPriceSpec) {
            return Optional.empty();
        } else {
            return Optional.of(StructuralViolation.UNSUPPORTED_PRICE_SPEC);
        }
    }

    /**
     * The whole bound: the structural part, and for a fixed price whether its quote lies inside
     * {@link #rangeFor(PriceQuote)} inclusive. The market-dependent part is decided only with a positive market price
     * of the same market; without one a fixed price gets {@link Verdict#NO_USABLE_MARKET_PRICE}, and the caller decides
     * what that means (the take fails closed, the offerbook does not hide the offer for it). A check of a fixed price
     * against the market price uses this method, not a range check of its own. Never throws: the price specification
     * is peer data, and a market price so large that an end of its range does not fit the monetary type leaves the
     * bound undecided as well ({@link Verdict#NO_USABLE_MARKET_PRICE}).
     */
    public static Verdict evaluate(PriceSpec priceSpec, Market market, Optional<PriceQuote> marketPriceQuote) {
        if (findStructuralViolation(priceSpec, market).isPresent()) {
            return Verdict.STRUCTURAL_VIOLATION;
        }
        if (!(priceSpec instanceof FixPriceSpec fixPriceSpec)) {
            return Verdict.WITHIN_BOUNDS;
        }
        Optional<PriceQuote> usableMarketPriceQuote = marketPriceQuote
                .filter(quote -> quote.getValue() > 0 && market.equals(quote.getMarket()));
        if (usableMarketPriceQuote.isEmpty()) {
            return Verdict.NO_USABLE_MARKET_PRICE;
        }
        // rangeFor builds both ends with PriceQuote.fromPrice, so they have the canonical precision of the market
        // whatever the precision of the market price quote is. FixPriceSpec.verify requires the canonical precision
        // of the fixed price, so the raw values compare like PriceQuote.clamp does.
        PriceQuoteRange range;
        try {
            range = rangeFor(usableMarketPriceQuote.get());
        } catch (ArithmeticException e) {
            // The market price is local data, so this points to a broken price source; the take then fails closed and
            // logs it as a warning. Debug here, as the offerbook evaluates every listed offer at each price update.
            log.debug("The price bound of a market price does not fit the monetary type. market={}, marketPrice={}",
                    market.getMarketCodes(), usableMarketPriceQuote.get().getValue());
            return Verdict.NO_USABLE_MARKET_PRICE;
        }
        long value = fixPriceSpec.getPriceQuote().getValue();
        return value < range.getMin().getValue() || value > range.getMax().getValue()
                ? Verdict.FIXED_PRICE_OUT_OF_BOUNDS
                : Verdict.WITHIN_BOUNDS;
    }

    public static PriceQuote clamp(PriceQuote priceQuote, PriceQuoteRange range) {
        checkNotNull(priceQuote, "priceQuote must not be null");
        checkNotNull(range, "range must not be null");
        return priceQuote.clamp(range);
    }
}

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

import bisq.bonded_roles.market_price.MarketPrice;
import bisq.common.market.Market;
import bisq.common.monetary.PriceQuote;
import bisq.offer.Direction;
import bisq.offer.price.spec.FloatPriceSpec;
import bisq.offer.price.spec.MarketPriceSpec;
import bisq.offer.price.spec.PriceSpec;

import java.util.Optional;

import static com.google.common.base.Preconditions.checkArgument;

/**
 * The rule of the trigger price of an own MuSig offer (docs/specifications/offer/mu-sig/trigger-price.md).
 */
public final class TriggerPrice {
    private TriggerPrice() {
    }

    /**
     * Whether the market price meets the trigger price of an offer with this direction in this market (rules 1 to 4).
     *
     * @param offerDirection The direction of the offer, which is the direction of its base side
     * @throws IllegalArgumentException if a quote is of another market or not positive, or the market has no Bitcoin
     */
    public static boolean isMet(Direction offerDirection,
                                Market market,
                                PriceQuote marketPriceQuote,
                                PriceQuote triggerPriceQuote) {
        checkArgument(market.equals(marketPriceQuote.getMarket()), "The market price is of another market");
        checkArgument(market.equals(triggerPriceQuote.getMarket()), "The trigger price is of another market");
        checkArgument(marketPriceQuote.getValue() > 0, "The market price is not positive");
        checkArgument(triggerPriceQuote.getValue() > 0, "The trigger price is not positive");
        boolean bitcoinIsQuoteCurrency = !market.isBaseCurrencyBitcoin();
        checkArgument(!bitcoinIsQuoteCurrency || market.getQuoteCurrencyCode().equals("BTC"),
                "The market has no Bitcoin side");
        boolean sellsBitcoin = bitcoinIsQuoteCurrency ? offerDirection.isBuy() : offerDirection.isSell();
        // The condition of Bisq 1 (TriggerPriceService.wasTriggered)
        boolean metBelow = sellsBitcoin != bitcoinIsQuoteCurrency;
        int comparison = Long.compare(marketPriceQuote.getValue(), triggerPriceQuote.getValue());
        return metBelow ? comparison < 0 : comparison > 0;
    }

    /**
     * The quote of a fresh market price: at most 5 minutes old and positive. Empty for a missing, stale or not positive
     * price, which never decides about a trigger price (rule 21).
     */
    public static Optional<PriceQuote> findFreshMarketPriceQuote(Optional<MarketPrice> marketPrice) {
        return marketPrice
                .filter(price -> !price.isStale() && price.hasPositivePrice())
                .map(MarketPrice::getPriceQuote);
    }

    /**
     * Whether a fresh market price meets the trigger price of the offer. False without a fresh market price of the
     * offer market and for an offer which may not have a trigger price.
     */
    public static boolean isMetByFreshMarketPrice(MuSigOffer offer,
                                                  PriceQuote triggerPriceQuote,
                                                  Optional<MarketPrice> marketPrice) {
        if (!isAllowedFor(offer.getPriceSpec())) {
            return false;
        }
        return findFreshMarketPriceQuote(marketPrice)
                .filter(quote -> quote.getMarket().equals(offer.getMarket()))
                .map(quote -> isMet(offer.getDirection(), offer.getMarket(), quote, triggerPriceQuote))
                .orElse(false);
    }

    /**
     * Whether an offer with this price may have a trigger price: a market-based price only (rule 5).
     */
    public static boolean isAllowedFor(PriceSpec priceSpec) {
        return priceSpec instanceof MarketPriceSpec || priceSpec instanceof FloatPriceSpec;
    }
}

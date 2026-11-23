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

import java.util.Set;

/**
 * Markets whose market price may be a street rate instead of the official rate.
 * <p>
 * ARS is listed because the price node usually converts the ARS price to the blue dollar rate (ArsBlueRateTransformer,
 * used by ExchangeRateService) and keeps the untransformed rate when the blue dollar gap is unavailable. The list is a
 * stopgap: it is kept here by hand and should follow the currencies of the
 * price node transformers (their supportedCurrency()) once the price data says which rate a price uses.
 */
public final class StreetPriceMarkets {
    private static final Set<String> QUOTE_CURRENCY_CODES = Set.of("ARS");

    private StreetPriceMarkets() {
    }

    public static boolean isStreetPriceMarket(Market market) {
        return market.isBtcFiatMarket() && QUOTE_CURRENCY_CODES.contains(market.getQuoteCurrencyCode());
    }
}

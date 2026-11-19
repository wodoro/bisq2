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


package bisq.presentation.formatters;

import bisq.common.monetary.PriceQuote;
import bisq.presentation.parser.PriceParser;
import org.junit.jupiter.api.Test;

import java.util.Locale;

import static org.junit.jupiter.api.Assertions.assertEquals;

class PriceFormatterTest {
    @Test
    void aFiatPriceUsesTheLowPrecisionOfItsCurrency() {
        PriceQuote btcUsd = PriceQuote.fromFiatPrice(111393.9234, "USD");

        assertEquals("111393.92", PriceFormatter.format(btcUsd, Locale.US, true));
        assertEquals("111393.9234", PriceFormatter.format(btcUsd, Locale.US, false));
    }

    // A price in BTC of one unit of another crypto asset is a small fraction of a bitcoin. The low precision of a BTC
    // amount (4 decimals) cuts off its significant digits or shows 0.
    @Test
    void aPriceInBitcoinKeepsAllItsDecimals() {
        PriceQuote xmrBtc = PriceQuote.fromAltCoinPrice(0.00240612, "XMR");
        PriceQuote dogeBtc = PriceQuote.fromAltCoinPrice(0.00000153, "DOGE");

        assertEquals("0.00240612", PriceFormatter.format(xmrBtc, Locale.US, true));
        assertEquals("0.00240612", PriceFormatter.format(xmrBtc, Locale.US, false));
        assertEquals("0.00000153", PriceFormatter.format(dogeBtc, Locale.US, true));
        assertEquals("0.00240612 XMR/BTC", PriceFormatter.formatWithCode(xmrBtc, Locale.US, true));
    }

    // The fixed price field of MuSig create offer parses its own text when it loses the focus
    @Test
    void theTextOfAPriceInBitcoinParsesBackToTheSamePrice() {
        PriceQuote xmrBtc = PriceQuote.fromAltCoinPrice(0.00360900, "XMR");

        String text = PriceFormatter.format(xmrBtc, Locale.US, true);

        assertEquals(xmrBtc.getValue(), PriceParser.parse(text, xmrBtc.getMarket()).getValue());
    }
}

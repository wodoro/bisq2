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

package bisq.desktop.main.content.mu_sig.offer.draft.components;

import bisq.common.market.Market;
import bisq.common.monetary.PriceQuote;
import bisq.desktop.main.content.mu_sig.MuSigViewUtils;
import bisq.i18n.Res;
import bisq.presentation.formatters.PriceFormatter;
import bisq.presentation.parser.PriceParser;
import javafx.scene.control.TextFormatter;

import java.util.Locale;
import java.util.Optional;

/**
 * The text of a price which the user writes. The parser takes a single separator as a decimal separator.
 */
public class MuSigPriceText {
    // Longer than each price, so that a pasted price with separators and a currency is shown in full with its reason
    public static final int MAX_LENGTH = 50;

    // One to three digits, a separator and at least three digits, as 60,000. A leading 0 is no group of thousands.
    private static final String THOUSANDS_OR_DECIMAL_SEPARATOR_REGEX = "0*[1-9]\\d{0,2}[.,]\\d{3,}";
    // Digits with any separators of thousands and decimals, as 60 000, 60'000 or 60,000.00
    private static final String DIGITS_AND_SEPARATORS_REGEX = "\\d[\\d.,'\\u2019\\h]*";

    /**
     * Why a text is no price.
     */
    public enum Refusal {
        // A separator of the price can be a thousands separator. A user who writes 60,000 does not mean 60.
        AMBIGUOUS,
        NO_NUMBER,
        TOO_LONG
    }

    /**
     * @return empty for a text which findRefusal refuses, and for an empty text. The price can be 0.
     */
    public static Optional<PriceQuote> parse(String text, Market market) {
        if (text == null || market == null || text.length() > MAX_LENGTH) {
            return Optional.empty();
        }
        String number = text.strip();
        if (!isPlainNumber(number) || isAmbiguous(number, market)) {
            return Optional.empty();
        }
        try {
            return Optional.of(PriceParser.parse(number, market));
        } catch (RuntimeException e) {
            // Too large for a price
            return Optional.empty();
        }
    }

    // An empty text is no refused one
    public static Optional<Refusal> findRefusal(String text, Market market) {
        if (text == null || text.isEmpty() || parse(text, market).isPresent()) {
            return Optional.empty();
        }
        if (isAmbiguous(text, market)) {
            return Optional.of(Refusal.AMBIGUOUS);
        }
        return Optional.of(isPlainNumber(text.strip()) ? Refusal.TOO_LONG : Refusal.NO_NUMBER);
    }

    // The reason at the field
    public static String formatRefusal(Refusal refusal, Market market) {
        return switch (refusal) {
            case AMBIGUOUS -> Res.get("muSig.offer.create.price.ambiguous");
            case NO_NUMBER -> Res.get("muSig.offer.create.price.noNumber", getExample(market));
            case TOO_LONG -> Res.get("muSig.offer.create.price.tooLong");
        };
    }

    public static String getExample(Market market) {
        return market.isBaseCurrencyBitcoin() ? "60000.50" : "0.0035";
    }

    // A locale can have other digits or another separator than the fields and the parser take
    public static String format(PriceQuote priceQuote) {
        String text = PriceFormatter.format(priceQuote);
        return isPlainNumber(text) ? text : PriceFormatter.format(priceQuote, Locale.US);
    }

    /**
     * Drops no character, whether it is typed or pasted: the rest could read as another price (60k as 60). So the field
     * keeps the text and shows why it is no price. A text which is too long for a price is cut to a length which is still
     * too long.
     */
    public static TextFormatter<?> createTextFormatter() {
        return new TextFormatter<>(MuSigPriceText::keepText);
    }

    private static TextFormatter.Change keepText(TextFormatter.Change change) {
        if (!change.isContentChange()) {
            return change;
        }
        // The text control would drop a line break between two digits
        change.setText(change.getText().replaceAll("\\p{Cntrl}", " "));
        int excess = change.getControlNewText().length() - (MAX_LENGTH + 1);
        if (excess > 0) {
            String text = change.getText();
            change.setText(text.substring(0, Math.max(0, text.length() - excess)));
            int caret = change.getRangeStart() + change.getText().length();
            change.selectRange(caret, caret);
        }
        return change;
    }

    private static boolean isPlainNumber(String number) {
        return number.matches(MuSigViewUtils.POSITIVE_NUMERIC_WITH_DECIMAL_REGEX)
                && number.chars().anyMatch(Character::isDigit);
    }

    // A price in Bitcoin has no thousands
    private static boolean isAmbiguous(String text, Market market) {
        if (market == null || !market.isBaseCurrencyBitcoin()) {
            return false;
        }
        String number = text.strip();
        return number.matches(THOUSANDS_OR_DECIMAL_SEPARATOR_REGEX)
                || !number.matches(MuSigViewUtils.POSITIVE_NUMERIC_WITH_DECIMAL_REGEX)
                && number.matches(DIGITS_AND_SEPARATORS_REGEX);
    }
}

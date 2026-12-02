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

import bisq.common.util.MathUtils;
import bisq.desktop.main.content.mu_sig.MuSigViewUtils;
import bisq.presentation.formatters.PercentageFormatter;

import java.text.NumberFormat;
import java.util.Locale;

/**
 * The text of a percentage. The field keeps every typed character up to its length (FIELD_REGEX), so that the user sees
 * what was typed: a filter which drops a character would leave the rest, for example 3 of a minus sign which the field
 * does not know, and the field would take it as the input of the user. Only a text of REGEX is a percentage.
 */
public class MuSigPercentageText {
    public static final String REGEX = MuSigViewUtils.NUMERIC_WITH_DECIMAL_REGEX;
    public static final String FIELD_REGEX = "(?s).*";

    // A locale can have other digits or another minus sign than the field takes
    public static String format(double percentage) {
        String text = PercentageFormatter.formatToPercent(percentage);
        return text.matches(REGEX)
                ? text
                : PercentageFormatter.formatToPercent(percentage, NumberFormat.getNumberInstance(Locale.US));
    }

    public static boolean isPercentage(String text) {
        try {
            parse(text);
            return true;
        } catch (NumberFormatException e) {
            return false;
        }
    }

    // PercentageParser writes the number with the digits and the minus sign of the system before it reads it. Java
    // reads more forms of a double than REGEX (an exponent, a type suffix, spaces), which are refused here
    public static double parse(String text) throws NumberFormatException {
        if (text == null || !text.matches(REGEX)) {
            throw new NumberFormatException("The text is no plain number");
        }
        return MathUtils.parseToDouble(text) / 100;
    }
}

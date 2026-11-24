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
 * The text of a percentage in a field whose filter is REGEX. A text which the filter refuses would leave an older one in
 * the field, which the field then takes as the input of the user.
 */
public class MuSigPercentageText {
    public static final String REGEX = MuSigViewUtils.NUMERIC_WITH_DECIMAL_REGEX;

    // A locale can have other digits or another minus sign than the field takes
    public static String format(double percentage) {
        String text = PercentageFormatter.formatToPercent(percentage);
        return text.matches(REGEX)
                ? text
                : PercentageFormatter.formatToPercent(percentage, NumberFormat.getNumberInstance(Locale.US));
    }

    // PercentageParser writes the number with the digits and the minus sign of the system before it reads it
    public static double parse(String text) throws NumberFormatException {
        return MathUtils.parseToDouble(text) / 100;
    }
}

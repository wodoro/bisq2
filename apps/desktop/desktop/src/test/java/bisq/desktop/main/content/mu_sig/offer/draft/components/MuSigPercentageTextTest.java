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

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.within;

// The percentage field keeps the typed text, so only a plain number is a percentage. Java reads more forms of a double
// (an exponent, a type suffix, spaces), which would turn a typo into another percentage
class MuSigPercentageTextTest {
    @Test
    void aPlainNumberIsAPercentage() {
        assertThat(MuSigPercentageText.parse("5")).isCloseTo(0.05, within(1e-12));
        assertThat(MuSigPercentageText.parse("-2.5")).isCloseTo(-0.025, within(1e-12));
        assertThat(MuSigPercentageText.parse("1,25")).isCloseTo(0.0125, within(1e-12));
    }

    @Test
    void aTextWhichIsNoPlainNumberIsNoPercentage() {
        for (String text : List.of("1e5", "5d", "5f", "0x10", " 5", "5 ", "5%", "\u22123", "Infinity", "NaN", "", "-",
                ".")) {
            assertThatThrownBy(() -> MuSigPercentageText.parse(text)).as(text)
                    .isInstanceOf(NumberFormatException.class);
            assertThat(MuSigPercentageText.isPercentage(text)).as(text).isFalse();
        }
        assertThat(MuSigPercentageText.isPercentage("5")).isTrue();
    }
}

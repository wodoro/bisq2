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

package bisq.wallet;

import org.junit.jupiter.api.Test;

import java.util.Collections;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class WalletSeedWordsTest {
    private static final String TWELVE = "abandon ability able about above absent absorb abstract absurd abuse access accident";

    @Test
    void typedWordsAreSplitAtWhitespaceAndLowercased() {
        assertThat(WalletSeedWords.parse("  Abandon\tability\n able about above absent absorb abstract absurd abuse access ACCIDENT "))
                .isEqualTo(List.of(TWELVE.split(" ")));
    }

    @Test
    void everyBip39WordCountIsAccepted() {
        for (int count : List.of(12, 15, 18, 21, 24)) {
            assertThat(WalletSeedWords.parse(String.join(" ", Collections.nCopies(count, "zoo")))).hasSize(count);
        }
    }

    @Test
    void otherCountsAndFormsAreRefusedWithoutNamingAWord() {
        for (String text : List.of("", "zoo", String.join(" ", Collections.nCopies(13, "zoo")),
                TWELVE.replace("accident", "accidents1"), TWELVE.replace("accident", "ab"),
                TWELVE.replace("accident", "accidentx"), TWELVE.replace("accident", "acc\u00e9dent"))) {
            assertThatThrownBy(() -> WalletSeedWords.parse(text))
                    .isInstanceOf(IllegalArgumentException.class)
                    .satisfies(e -> assertThat(e.getMessage()).doesNotContain("abandon", "accident", "zoo"));
        }
    }
}

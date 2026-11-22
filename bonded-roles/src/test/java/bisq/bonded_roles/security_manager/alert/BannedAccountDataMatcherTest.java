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

package bisq.bonded_roles.security_manager.alert;

import org.junit.jupiter.api.Test;

import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

// The cases of BisqEasyServiceTest, as the matcher is that algorithm moved
class BannedAccountDataMatcherTest {
    @Test
    void anEmptyBanOrOnlySeparatorsMatchNothing() {
        assertThat(BannedAccountDataMatcher.matches(Set.of(), "")).isFalse();
        Set<String> separatorsOnly = Set.of(" | , ");
        assertThat(BannedAccountDataMatcher.matches(separatorsOnly, "Name: Peter Tosh\nIBAN:123456789")).isFalse();
        assertThat(BannedAccountDataMatcher.matches(separatorsOnly, "abc")).isFalse();
        assertThat(BannedAccountDataMatcher.matches(separatorsOnly, "Name: Peter Tosh\nIBAN:123456789, BIC:3333"))
                .isFalse();
        assertThat(BannedAccountDataMatcher.matches(separatorsOnly,
                "Name: Peter Tosh, Paula Jam\nIBAN:123456789 | BIC:3333")).isFalse();
    }

    @Test
    void anyCommaSeparatedAttributeOfAnyAccountMatchesAsASubstring() {
        assertThat(BannedAccountDataMatcher.matches(Set.of("Peter Tosh,123456789"),
                "Name: Peter Tosh\nIBAN:123456789, BIC:3333")).isTrue();
        assertThat(BannedAccountDataMatcher.matches(Set.of("Peter Tosh,123456789"),
                "Name: Peter Tosh, Paula Jam\nIBAN:123456789 | BIC:3333")).isTrue();
        assertThat(BannedAccountDataMatcher.matches(Set.of("Paula Jam, 3333"),
                "Name: Peter Tosh, Paula Jam\nIBAN:123456789 | BIC:3333")).isTrue();
        assertThat(BannedAccountDataMatcher.matches(Set.of("Paula Jam  ,  3333"),
                "Name: Peter Tosh, Paula Jam\nIBAN:123456789 | BIC:3333")).isTrue();
        assertThat(BannedAccountDataMatcher.matches(Set.of("Tim Burns,98989|123456789|"),
                "Name: Peter Tosh, Paula Jam\nIBAN:123456789 | BIC:3333")).isTrue();
        assertThat(BannedAccountDataMatcher.matches(Set.of("Tim Burns,98989| Tosh |"),
                "Name: Peter Tosh, Paula Jam\nIBAN:123456789 | BIC:3333")).isTrue();
    }

    @Test
    void punctuationInsideAnAttributeMustMatchExactly() {
        assertThat(BannedAccountDataMatcher.matches(Set.of("Tim Burns,070.5981.333-22"), "Peter Tosh; 070.5981.333-22"))
                .isTrue();
        assertThat(BannedAccountDataMatcher.matches(Set.of("Tim Burns,070.5981,333-22"), "Peter Tosh; 070.5981,333-22"))
                .isTrue();
        assertThat(BannedAccountDataMatcher.matches(Set.of("Tim Burns,070.5981.333-21"), "Peter Tosh; 070.5981.333-22"))
                .isFalse();
        assertThat(BannedAccountDataMatcher.matches(Set.of("Tim Burns,070.5981.333-22"), "Peter Tosh; 070.5981,333-22"))
                .isFalse();
        // The comma splits the banned attribute into two tokens
        assertThat(BannedAccountDataMatcher.matches(Set.of("Tim Burns,070.5981,333-22"), "Peter Tosh; 070.5981.333-22"))
                .isTrue();
    }

    @Test
    void aShortBannedAttributeAlsoMatchesALongerNameWhichContainsIt() {
        assertThat(BannedAccountDataMatcher.matches(Set.of("Tim Bo"), "Tim Bon")).isTrue();
        assertThat(BannedAccountDataMatcher.matches(Set.of("Tim Bon"), "Tim Bo")).isFalse();
    }

    @Test
    void theMatchIgnoresCase() {
        assertThat(BannedAccountDataMatcher.matches(Set.of("PETER TOSH"), "name: peter tosh")).isTrue();
    }

    // A caller without account data has nothing to check; it must not read that as "not banned"
    @Test
    void nullAccountDataOrANullBanSetIsRefused() {
        assertThatThrownBy(() -> BannedAccountDataMatcher.matches(Set.of("Peter Tosh"), null))
                .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> BannedAccountDataMatcher.matches(null, "Peter Tosh"))
                .isInstanceOf(NullPointerException.class);
    }
}

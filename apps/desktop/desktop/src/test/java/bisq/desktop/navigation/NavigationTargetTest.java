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

package bisq.desktop.navigation;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

class NavigationTargetTest {
    // Released versions stored the topics of the Learn section by these names
    @ParameterizedTest
    @ValueSource(strings = {"OVERVIEW_ACADEMY", "BISQ_ACADEMY", "BITCOIN_ACADEMY", "WALLETS_ACADEMY", "SECURITY_ACADEMY",
            "PRIVACY_ACADEMY", "FOSS_ACADEMY"})
    void theTopicsOfTheLearnSectionKeepTheirNamesAndBelongToSupport(String name) {
        assertThat(NavigationTarget.valueOf(name).getPath())
                .endsWith(NavigationTarget.CONTENT, NavigationTarget.SUPPORT, NavigationTarget.SUPPORT_LEARN);
    }

    @Test
    void theLearnSectionIsNoTopLevelScreen() {
        assertThat(Stream.of(NavigationTarget.values()).map(Enum::name)).doesNotContain("ACADEMY");
    }
}

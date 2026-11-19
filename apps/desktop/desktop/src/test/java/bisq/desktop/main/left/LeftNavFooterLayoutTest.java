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

package bisq.desktop.main.left;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class LeftNavFooterLayoutTest {
    @Test
    void theFooterKeepsItsDistanceToTheBottomWhenThereIsRoom() {
        assertThat(LeftNavFooterLayout.findFooterY(900, 649, 46)).hasValue(900 - 40 - 46);
    }

    @Test
    void theFooterMovesDownToTheMenuWhenTheRoomIsShort() {
        assertThat(LeftNavFooterLayout.findFooterY(702, 649, 46)).hasValue(649);
        assertThat(LeftNavFooterLayout.findFooterY(695, 649, 46)).hasValue(649);
    }

    @Test
    void theFooterIsNotShownWhenItWouldCoverTheMenu() {
        assertThat(LeftNavFooterLayout.findFooterY(694, 649, 46)).isEmpty();
        assertThat(LeftNavFooterLayout.findFooterY(0, 649, 46)).isEmpty();
    }
}

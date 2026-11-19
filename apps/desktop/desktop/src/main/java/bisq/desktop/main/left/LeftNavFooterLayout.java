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

import java.util.OptionalDouble;

/**
 * Places the network info at the bottom of the left navigation. The menu starts at the top and the network info
 * sits above the bottom, so in a low window they would overlap and the network info would cover the last entries.
 */
final class LeftNavFooterLayout {
    static final int BOTTOM_INSET = 40;

    private LeftNavFooterLayout() {
    }

    /**
     * @return the top of the footer: BOTTOM_INSET above the bottom, lower when the room below the menu is short, and
     * empty when the footer does not fit below the menu (the Network screen shows the same data)
     */
    static OptionalDouble findFooterY(double paneHeight, double menuBottom, double footerHeight) {
        double free = paneHeight - menuBottom - footerHeight;
        if (free < 0) {
            return OptionalDouble.empty();
        }
        return OptionalDouble.of(paneHeight - footerHeight - Math.min(BOTTOM_INSET, free));
    }
}

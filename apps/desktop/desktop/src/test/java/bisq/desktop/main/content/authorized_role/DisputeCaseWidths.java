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

package bisq.desktop.main.content.authorized_role;

/**
 * The widths which a window leaves for the screens of the MuSig dispute agents. MainViewTest measures the left
 * navigation, and the page scroll tests the card of the case header.
 */
public final class DisputeCaseWidths {
    public static final int LEFT_NAV = 193;
    public static final int LEFT_NAV_COLLAPSED = 86;

    // With the left navigation open, in windows of 1440, 1400, 1280 and 1000 px. The latter is the smallest window, and
    // 1400 px the default one.
    public static final int CARD_AT_1440 = 1072;
    public static final int CARD_AT_1400 = 1032;
    public static final int CARD_AT_1280 = 912;
    public static final int CARD_AT_1000 = 632;
    public static final int CARD_AT_1000_COLLAPSED = 739;

    private DisputeCaseWidths() {
    }
}

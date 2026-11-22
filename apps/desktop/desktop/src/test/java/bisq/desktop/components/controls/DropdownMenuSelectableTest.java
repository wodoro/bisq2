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

package bisq.desktop.components.controls;

import bisq.desktop.testutil.JavaFxToolkitExtension;
import javafx.scene.Node;
import javafx.scene.control.MenuItem;
import javafx.scene.image.ImageView;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import static org.assertj.core.api.Assertions.assertThat;

// BU-23#0: a menu with one choice shows its content as a plain title: no chevron, no popup, no mouse handling
@ExtendWith(JavaFxToolkitExtension.class)
class DropdownMenuSelectableTest {
    @Test
    void aMenuWhichIsNotSelectableHidesItsChevronAndOpensNoPopup() {
        JavaFxToolkitExtension.runOnFxThread(() -> {
            DropdownMenu menu = new DropdownMenu("chevron-drop-menu-grey", "chevron-drop-menu-white", false);
            menu.addMenuItems(new MenuItem("only choice"));
            double selectableWidth = menu.prefWidth(-1);

            menu.setSelectable(false);

            assertThat(menu.prefWidth(-1)).isEqualTo(selectableWidth);

            assertThat(menu.isMouseTransparent()).isTrue();
            assertChevronShown(menu, false);
            // A hover change swaps the icon; the swapped icon stays hidden
            menu.updateIcon(menu.activeIcon);
            assertChevronShown(menu, false);
            menu.toggleContextMenu();
            assertThat(menu.getContextMenu().isShowing()).isFalse();

            menu.setSelectable(true);

            assertThat(menu.isMouseTransparent()).isFalse();
            assertChevronShown(menu, true);
        });
    }

    private static void assertChevronShown(DropdownMenu menu, boolean shown) {
        Node icon = menu.getChildren().getLast();
        assertThat(icon).isInstanceOf(ImageView.class);
        assertThat(icon.isVisible()).isEqualTo(shown);
        // Hidden, the chevron keeps its space, so that the title does not move
        assertThat(icon.isManaged()).isTrue();
    }
}

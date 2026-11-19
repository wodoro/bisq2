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

package bisq.desktop.testutil;

import javafx.geometry.Bounds;
import javafx.geometry.Orientation;
import javafx.scene.control.ScrollBar;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.control.skin.TableColumnHeader;

import java.util.Optional;

/**
 * Horizontal scrolling of a laid out table in a test (D10b). Must be used on the JavaFX application thread.
 */
public final class TableScrolling {
    private TableScrolling() {
    }

    public static Optional<ScrollBar> findHorizontalScrollBar(TableView<?> table) {
        return table.lookupAll(".scroll-bar").stream()
                .filter(ScrollBar.class::isInstance)
                .map(ScrollBar.class::cast)
                .filter(scrollBar -> scrollBar.getOrientation() == Orientation.HORIZONTAL
                        && scrollBar.isVisible() && scrollBar.getMax() > scrollBar.getMin())
                .findFirst();
    }

    public static void scrollToTheRightEnd(TableView<?> table) {
        ScrollBar scrollBar = findHorizontalScrollBar(table)
                .orElseThrow(() -> new IllegalStateException("The table shows no horizontal scroll bar"));
        scrollBar.setValue(scrollBar.getMax());
        table.applyCss();
        table.layout();
    }

    // Whether the header of the last visible column ends inside the table, so the column can be read
    public static boolean isLastColumnHeaderInside(TableView<?> table) {
        TableColumn<?, ?> lastColumn = table.getVisibleLeafColumns().get(table.getVisibleLeafColumns().size() - 1);
        TableColumnHeader header = table.lookupAll(".column-header").stream()
                .filter(TableColumnHeader.class::isInstance)
                .map(TableColumnHeader.class::cast)
                .filter(candidate -> candidate.getTableColumn() == lastColumn)
                .findFirst()
                .orElseThrow(() -> new IllegalStateException("No header of the last column"));
        Bounds headerBounds = header.localToScene(header.getBoundsInLocal());
        Bounds tableBounds = table.localToScene(table.getBoundsInLocal());
        return headerBounds.getMaxX() <= tableBounds.getMaxX() + 0.5;
    }
}

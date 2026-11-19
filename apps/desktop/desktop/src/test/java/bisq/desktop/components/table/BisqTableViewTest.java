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

package bisq.desktop.components.table;

import bisq.desktop.testutil.JavaFxToolkitExtension;
import bisq.desktop.testutil.ViewSnapshots;
import javafx.collections.FXCollections;
import javafx.geometry.Orientation;
import javafx.scene.control.ScrollBar;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.stage.Stage;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

// D10b: the constrained resize policy shows no horizontal scroll bar, so a table narrower than the min widths of its
// columns cut the columns at the right, and they could not be reached
@ExtendWith(JavaFxToolkitExtension.class)
class BisqTableViewTest {
    private static final int COLUMN_MIN_WIDTH = 300;

    @Test
    void aNarrowTableScrollsToColumnsWhichDoNotFit() {
        JavaFxToolkitExtension.runOnFxThread(() -> {
            BisqTableView<String> table = table();
            Stage stage = ViewSnapshots.show(table, "bisq-content-bg", 600, 300);

            assertThat(table.getWidth()).isEqualTo(600);
            assertThat(table.getColumns()).allSatisfy(column ->
                    assertThat(column.getWidth()).isGreaterThanOrEqualTo(COLUMN_MIN_WIDTH));
            assertThat(isHorizontalScrollBarShown(table)).isTrue();
            stage.hide();
        });
    }

    @Test
    void aWideTableFillsItsWidthWithoutAScrollBar() {
        JavaFxToolkitExtension.runOnFxThread(() -> {
            BisqTableView<String> table = table();
            Stage stage = ViewSnapshots.show(table, "bisq-content-bg", 1200, 300);

            double columnsWidth = table.getColumns().stream().mapToDouble(TableColumn::getWidth).sum();
            assertThat(columnsWidth).isGreaterThan(3 * COLUMN_MIN_WIDTH);
            assertThat(isHorizontalScrollBarShown(table)).isFalse();
            stage.hide();
        });
    }

    @Test
    void theTableTurnsBackToFillingItsWidthWhenItGrows() {
        BisqTableView<String> table = table();
        Stage[] stage = new Stage[1];
        JavaFxToolkitExtension.runOnFxThread(() -> {
            stage[0] = ViewSnapshots.show(table, "bisq-content-bg", 600, 300);
            assertThat(table.getColumnResizePolicy()).isEqualTo(TableView.UNCONSTRAINED_RESIZE_POLICY);
            stage[0].setWidth(1200);
        });
        // The window applies the new size with the next pulse
        JavaFxToolkitExtension.runOnFxThread(() -> {
            ViewSnapshots.layout(stage[0].getScene());

            assertThat(table.getWidth()).isGreaterThan(3 * COLUMN_MIN_WIDTH + 100);
            assertThat(table.getColumnResizePolicy()).isEqualTo(TableView.CONSTRAINED_RESIZE_POLICY_FLEX_LAST_COLUMN);
            stage[0].hide();
        });
    }

    private static BisqTableView<String> table() {
        BisqTableView<String> table = new BisqTableView<>(FXCollections.observableArrayList(List.of("a", "b")));
        for (int i = 0; i < 3; i++) {
            table.getColumns().add(new BisqTableColumn.Builder<String>()
                    .title("Column " + i)
                    .minWidth(COLUMN_MIN_WIDTH)
                    .valueSupplier(value -> value)
                    .build());
        }
        table.scrollHorizontallyWhenColumnsDoNotFit();
        return table;
    }

    private static boolean isHorizontalScrollBarShown(BisqTableView<?> table) {
        return table.lookupAll(".scroll-bar").stream()
                .filter(ScrollBar.class::isInstance)
                .map(ScrollBar.class::cast)
                .anyMatch(scrollBar -> scrollBar.getOrientation() == Orientation.HORIZONTAL
                        && scrollBar.isVisible() && scrollBar.getMax() > scrollBar.getMin());
    }
}

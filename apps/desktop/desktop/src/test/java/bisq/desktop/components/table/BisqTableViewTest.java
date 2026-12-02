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
import bisq.desktop.testutil.TableScrolling;
import bisq.desktop.testutil.ViewSnapshots;
import javafx.collections.FXCollections;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.stage.Stage;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

// The constrained resize policy shows no horizontal scroll bar, so a table narrower than the min widths of its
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

    // The constrained policy stretched the columns of the wide table. When the table turns to scrolling, the columns
    // take their min width again, so that the table does not scroll farther than its columns need
    @Test
    void theColumnsTakeTheirMinWidthAgainWhenTheTableTurnsToScrolling() {
        BisqTableView<String> table = table();
        Stage[] stage = new Stage[1];
        JavaFxToolkitExtension.runOnFxThread(() -> {
            stage[0] = ViewSnapshots.show(table, "bisq-content-bg", 1200, 300);
            assertThat(table.getColumns()).allSatisfy(column ->
                    assertThat(column.getWidth()).isGreaterThan(COLUMN_MIN_WIDTH));
            stage[0].setWidth(600);
        });
        JavaFxToolkitExtension.runOnFxThread(() -> {
            ViewSnapshots.layout(stage[0].getScene());

            assertThat(table.getColumnResizePolicy()).isEqualTo(TableView.UNCONSTRAINED_RESIZE_POLICY);
            assertThat(table.getColumns()).allSatisfy(column ->
                    assertThat(column.getWidth()).isCloseTo(COLUMN_MIN_WIDTH, within(0.5)));
            stage[0].hide();
        });
    }

    // The columns of a narrow table are cut until the user scrolls; at the right end the last column is shown in full
    @Test
    void theLastColumnOfANarrowTableCanBeScrolledIntoView() {
        JavaFxToolkitExtension.runOnFxThread(() -> {
            BisqTableView<String> table = table();
            Stage stage = ViewSnapshots.show(table, "bisq-content-bg", 600, 300);
            assertThat(TableScrolling.isLastColumnHeaderInside(table)).as("cut before the scroll").isFalse();

            TableScrolling.scrollToTheRightEnd(table);

            assertThat(TableScrolling.isLastColumnHeaderInside(table)).isTrue();
            stage.hide();
        });
    }

    @Test
    void aScrollBarWhichIsHiddenTwiceIsAllowedWithOneCall() {
        JavaFxToolkitExtension.runOnFxThread(() -> {
            BisqTableView<String> table = table();
            List<String> styleClasses = List.copyOf(table.getStyleClass());

            table.hideVerticalScrollbar();
            table.hideVerticalScrollbar();
            table.hideHorizontalScrollbar();
            table.hideHorizontalScrollbar();
            assertThat(table.getStyleClass()).hasSize(styleClasses.size() + 2);

            table.allowVerticalScrollbar();
            table.allowHorizontalScrollbar();
            assertThat(table.getStyleClass()).isEqualTo(styleClasses);
        });
    }

    // Only the tables which opt in change their policy; the other tables keep filling their width
    @Test
    void aDefaultTableKeepsTheConstrainedPolicy() {
        JavaFxToolkitExtension.runOnFxThread(() -> {
            BisqTableView<String> table = table(false);
            Stage stage = ViewSnapshots.show(table, "bisq-content-bg", 600, 300);

            assertThat(table.getColumnResizePolicy()).isEqualTo(TableView.CONSTRAINED_RESIZE_POLICY_FLEX_LAST_COLUMN);
            assertThat(TableScrolling.findHorizontalScrollBar(table)).isEmpty();
            stage.hide();
        });
    }

    // A column which turns visible can make the columns too wide for the table, without a change of its width
    @Test
    void aColumnWhichTurnsVisibleSwitchesToScrolling() {
        JavaFxToolkitExtension.runOnFxThread(() -> {
            BisqTableView<String> table = table();
            TableColumn<String, ?> hidden = column(3);
            hidden.setVisible(false);
            table.getColumns().add(hidden);
            Stage stage = ViewSnapshots.show(table, "bisq-content-bg", 1100, 300);
            assertThat(table.getColumnResizePolicy()).isEqualTo(TableView.CONSTRAINED_RESIZE_POLICY_FLEX_LAST_COLUMN);

            hidden.setVisible(true);

            assertThat(table.getColumnResizePolicy()).isEqualTo(TableView.UNCONSTRAINED_RESIZE_POLICY);
            stage.hide();
        });
    }

    private static BisqTableView<String> table() {
        return table(true);
    }

    private static BisqTableView<String> table(boolean scrollHorizontally) {
        BisqTableView<String> table = new BisqTableView<>(FXCollections.observableArrayList(List.of("a", "b")));
        for (int i = 0; i < 3; i++) {
            table.getColumns().add(column(i));
        }
        if (scrollHorizontally) {
            table.scrollHorizontallyWhenColumnsDoNotFit();
        }
        return table;
    }

    private static BisqTableColumn<String> column(int index) {
        return new BisqTableColumn.Builder<String>()
                .title("Column " + index)
                .minWidth(COLUMN_MIN_WIDTH)
                .valueSupplier(value -> value)
                .build();
    }

    private static boolean isHorizontalScrollBarShown(BisqTableView<?> table) {
        return TableScrolling.findHorizontalScrollBar(table).isPresent();
    }
}

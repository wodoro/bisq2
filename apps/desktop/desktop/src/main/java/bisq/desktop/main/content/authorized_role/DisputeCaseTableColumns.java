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

import bisq.desktop.components.controls.BisqTooltip;
import bisq.desktop.components.table.BisqTableColumn;
import bisq.desktop.components.table.DateColumnUtil;
import bisq.desktop.components.table.DateTableItem;
import javafx.collections.ObservableList;
import javafx.scene.control.Label;
import javafx.scene.control.TableCell;
import javafx.scene.control.TableColumn;
import javafx.util.Callback;

// Columns of the case lists of the mediator and the arbitrator. Their narrow columns can cut a title or a long date
// of some languages, so these show the full text in a tooltip.
public final class DisputeCaseTableColumns {
    private DisputeCaseTableColumns() {
    }

    public static <T extends DateTableItem> BisqTableColumn<T> requestDateColumn(String title,
                                                                                ObservableList<TableColumn<T, ?>> sortOrder) {
        BisqTableColumn<T> column = DateColumnUtil.getDateColumn(title, sortOrder);
        Callback<TableColumn<T, T>, TableCell<T, T>> cellFactory = DateColumnUtil.getCellFactory();
        column.setCellFactory(tableColumn -> {
            TableCell<T, T> cell = cellFactory.call(tableColumn);
            BisqTooltip tooltip = new BisqTooltip();
            cell.itemProperty().addListener((observable, oldItem, item) -> {
                if (item == null) {
                    cell.setTooltip(null);
                } else {
                    tooltip.setText(item.getDateString() + " " + item.getTimeString());
                    cell.setTooltip(tooltip);
                }
            });
            return cell;
        });
        showTitleInTooltip(column);
        return column;
    }

    // A BisqTableColumn shows its title in a Label graphic. A column with a help icon holds the title in an HBox, which
    // has its own popover, so it gets no tooltip
    public static <T> BisqTableColumn<T> showTitleInTooltip(BisqTableColumn<T> column) {
        if (column.getGraphic() instanceof Label title) {
            title.setTooltip(new BisqTooltip(title.getText()));
        }
        return column;
    }
}

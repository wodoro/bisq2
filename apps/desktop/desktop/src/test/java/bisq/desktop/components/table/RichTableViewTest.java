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
import javafx.collections.FXCollections;
import javafx.collections.ObservableList;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The export of a rich table calls its CSV data supplier when it runs. The supplier builds the rows from the columns,
 * unless a screen passes its own rows or its own supplier.
 */
@ExtendWith(JavaFxToolkitExtension.class)
class RichTableViewTest {
    @Test
    void theDefaultCsvDataIsBuiltFromTheItemsAtTheExport() {
        JavaFxToolkitExtension.runOnFxThread(() -> {
            ObservableList<String> items = FXCollections.observableArrayList("a");
            RichTableView<String> table = table(items);

            items.add("b");

            assertThat(table.getCsvDataSupplier().get()).containsExactly(List.of("a"), List.of("b"));
        });
    }

    // The screens which still pass rows built when they attached keep their export
    @Test
    void rowsPassedAsCsvDataAreExportedAsTheyAre() {
        JavaFxToolkitExtension.runOnFxThread(() -> {
            RichTableView<String> table = table(FXCollections.observableArrayList("a"));
            List<List<String>> rows = List.of(List.of("passed"));

            table.setCsvData(Optional.of(rows));

            assertThat(table.getCsvDataSupplier().get()).isSameAs(rows);
        });
    }

    @Test
    void noCsvDataFallsBackToTheRowsBuiltFromTheItems() {
        JavaFxToolkitExtension.runOnFxThread(() -> {
            ObservableList<String> items = FXCollections.observableArrayList("a");
            RichTableView<String> table = table(items);
            table.setCsvData(Optional.of(List.of(List.of("passed"))));

            table.setCsvData(Optional.empty());
            items.add("b");

            assertThat(table.getCsvDataSupplier().get()).containsExactly(List.of("a"), List.of("b"));
        });
    }

    private static RichTableView<String> table(ObservableList<String> items) {
        RichTableView<String> table = new RichTableView<>(items);
        table.getColumns().add(new BisqTableColumn.Builder<String>()
                .title("value")
                .valueSupplier(item -> item)
                .build());
        return table;
    }
}

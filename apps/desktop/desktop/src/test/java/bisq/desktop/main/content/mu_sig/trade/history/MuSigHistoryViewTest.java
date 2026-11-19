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

package bisq.desktop.main.content.mu_sig.trade.history;

import bisq.common.observable.collection.ObservableSet;
import bisq.desktop.DesktopModel;
import bisq.desktop.components.table.BisqTableColumn;
import bisq.desktop.main.left.LeftNavView;
import bisq.desktop.testutil.JavaFxToolkitExtension;
import bisq.desktop.testutil.ViewSnapshots;
import bisq.i18n.Res;
import bisq.trade.mu_sig.MuSigClosedTrade;
import bisq.trade.mu_sig.protocol.MuSigTradeState;
import javafx.geometry.Orientation;
import javafx.scene.control.Labeled;
import javafx.scene.control.ScrollBar;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.stage.Stage;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import java.util.List;
import java.util.Locale;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

@ExtendWith(JavaFxToolkitExtension.class)
class MuSigHistoryViewTest {
    // The tab showed the class name of the view, then a "not available" text; it now lists the closed trades (BU-43)
    @Test
    void theHistoryTabShowsTheClosedTradesInATable() throws Exception {
        ObservableSet<MuSigClosedTrade> closedTrades = new ObservableSet<>();
        closedTrades.add(MuSigHistoryTestTrades.closedTrade("offer-1", MuSigTradeState.BUYER_CLOSED_TRADE,
                Optional.of(1_800_000_000_000L), "alice"));
        closedTrades.add(MuSigHistoryTestTrades.closedTrade("offer-2", MuSigTradeState.FAILED,
                Optional.empty(), "bob"));

        JavaFxToolkitExtension.runOnFxThread(() -> {
            MuSigHistoryController controller = new MuSigHistoryController(closedTrades);
            controller.onActivate();
            MuSigHistoryView view = controller.getView();
            Stage stage = ViewSnapshots.show(view.getRoot(), "bisq-content-bg", 1400, 500);
            ViewSnapshots.writeIfRequested(stage.getScene(), "mu-sig-trade-history");

            assertThat(view.getTableView().getTableView().getItems()).hasSize(2);
            assertThat(texts(view, ".label")).contains(Res.get("muSig.trade.history.table.outcome").toUpperCase(),
                    Res.get("muSig.trade.history.table.peerProfile").toUpperCase());
            assertThat(texts(view, ".table-cell")).contains(Res.get("muSig.trade.history.outcome.completed"),
                    Res.get("muSig.trade.history.outcome.failed"), "alice", "bob");
            stage.hide();
            controller.onDeactivate();
        });
    }

    // At the smallest window the content area is DesktopModel.MIN_WIDTH minus the left navigation; the table cuts the
    // columns which do not fit, so the columns of what happened in a trade must come first (HenrikJannsen-r2-5)
    @Test
    void theOutcomeAndTheAmountsAreShownAtTheSmallestWindow() throws Exception {
        ObservableSet<MuSigClosedTrade> closedTrades = new ObservableSet<>();
        closedTrades.add(MuSigHistoryTestTrades.closedTrade("offer-1", MuSigTradeState.BUYER_CLOSED_TRADE,
                Optional.of(1_800_000_000_000L), "alice"));
        closedTrades.add(MuSigHistoryTestTrades.closedTrade("offer-2", MuSigTradeState.FAILED,
                Optional.empty(), "bob"));
        double contentWidth = DesktopModel.MIN_WIDTH - LeftNavView.EXPANDED_WIDTH;

        JavaFxToolkitExtension.runOnFxThread(() -> {
            MuSigHistoryController controller = new MuSigHistoryController(closedTrades);
            controller.onActivate();
            MuSigHistoryView view = controller.getView();
            Stage stage = ViewSnapshots.show(view.getRoot(), "bisq-content-bg", contentWidth, 500);
            ViewSnapshots.writeIfRequested(stage.getScene(), "mu-sig-trade-history-min-width");

            TableView<MuSigTradeHistoryListItem> table = view.getTableView().getTableView();
            List<String> titles = List.of(Res.get("muSig.trade.history.table.date"),
                    Res.get("muSig.trade.history.table.outcome"),
                    Res.get("muSig.trade.history.table.market"),
                    Res.get("muSig.trade.history.table.peerProfile"),
                    Res.get("muSig.trade.history.table.quoteAmount"),
                    Res.get("muSig.trade.history.table.baseAmount")).stream()
                    .map(title -> title.toUpperCase(Locale.ROOT))
                    .toList();
            double right = 0;
            for (TableColumn<MuSigTradeHistoryListItem, ?> column : table.getColumns()) {
                right += column.getWidth();
                if (titles.contains(columnTitle(column))) {
                    assertThat(right).as("Right edge of %s", columnTitle(column)).isLessThanOrEqualTo(table.getWidth());
                }
            }
            assertThat(table.getColumns().stream().map(MuSigHistoryViewTest::columnTitle)).containsAll(titles);
            stage.hide();
            controller.onDeactivate();
        });
    }

    // D10b: the columns after the amounts were cut at the right at the smallest window and could not be reached
    @Test
    void theTableScrollsToTheColumnsWhichDoNotFitAtTheSmallestWindow() throws Exception {
        ObservableSet<MuSigClosedTrade> closedTrades = new ObservableSet<>();
        closedTrades.add(MuSigHistoryTestTrades.closedTrade("offer-1", MuSigTradeState.BUYER_CLOSED_TRADE,
                Optional.of(1_800_000_000_000L), "alice"));
        double contentWidth = DesktopModel.MIN_WIDTH - LeftNavView.EXPANDED_WIDTH;

        JavaFxToolkitExtension.runOnFxThread(() -> {
            MuSigHistoryController controller = new MuSigHistoryController(closedTrades);
            controller.onActivate();
            MuSigHistoryView view = controller.getView();
            Stage stage = ViewSnapshots.show(view.getRoot(), "bisq-content-bg", contentWidth, 500);

            TableView<MuSigTradeHistoryListItem> table = view.getTableView().getTableView();
            assertThat(ViewSnapshots.isInside(table, stage.getScene())).isTrue();
            assertThat(table.getColumns()).allSatisfy(column ->
                    assertThat(column.getWidth()).isGreaterThanOrEqualTo(column.getMinWidth()));
            assertThat(table.lookupAll(".scroll-bar").stream()
                    .filter(ScrollBar.class::isInstance)
                    .map(ScrollBar.class::cast)
                    .anyMatch(scrollBar -> scrollBar.getOrientation() == Orientation.HORIZONTAL
                            && scrollBar.isVisible() && scrollBar.getMax() > scrollBar.getMin()))
                    .isTrue();
            stage.hide();
            controller.onDeactivate();
        });
    }

    private static String columnTitle(TableColumn<?, ?> column) {
        String title = column instanceof BisqTableColumn<?> bisqTableColumn
                ? bisqTableColumn.getHeaderForCsv()
                : column.getText();
        return title == null ? "" : title.toUpperCase(Locale.ROOT);
    }

    private static List<String> texts(MuSigHistoryView view, String selector) {
        return view.getRoot().lookupAll(selector).stream()
                .filter(Labeled.class::isInstance)
                .map(node -> ((Labeled) node).getText())
                .toList();
    }
}

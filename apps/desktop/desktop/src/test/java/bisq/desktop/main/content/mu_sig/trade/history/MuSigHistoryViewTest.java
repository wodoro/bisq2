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

import bisq.common.monetary.PriceQuote;
import bisq.common.observable.collection.ObservableSet;
import bisq.desktop.DesktopModel;
import bisq.desktop.components.table.BisqTableColumn;
import bisq.desktop.main.left.LeftNavView;
import bisq.desktop.testutil.JavaFxToolkitExtension;
import bisq.desktop.testutil.TableScrolling;
import bisq.desktop.testutil.ViewSnapshots;
import bisq.i18n.Res;
import bisq.presentation.formatters.PriceFormatter;
import bisq.trade.mu_sig.MuSigClosedTrade;
import bisq.trade.mu_sig.protocol.MuSigTradeState;
import javafx.scene.control.Labeled;
import javafx.scene.control.TableCell;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.text.Text;
import javafx.stage.Stage;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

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
            assertThat(TableScrolling.findHorizontalScrollBar(table)).isPresent();
            assertThat(TableScrolling.isLastColumnHeaderInside(table)).as("cut before the scroll").isFalse();
            TableScrolling.scrollToTheRightEnd(table);
            assertThat(TableScrolling.isLastColumnHeaderInside(table)).isTrue();
            stage.hide();
            controller.onDeactivate();
        });
    }

    // ui-r2-6: in a window of 1440 px the headers "PEER PROFILE", "TRADE AMOUNT" and "MY ROLE" were cut with an
    // ellipsis and the table scrolled a few pixels sideways. With a full list the vertical scroll bar takes its width too.
    @Test
    void allHeadersAreShownInFullWithoutSideScrollingInAWindowOf1440Px() throws Exception {
        ObservableSet<MuSigClosedTrade> closedTrades = new ObservableSet<>();
        for (int i = 0; i < 12; i++) {
            closedTrades.add(MuSigHistoryTestTrades.closedTrade("offer-" + i, MuSigTradeState.BUYER_CLOSED_TRADE,
                    Optional.of(1_800_000_000_000L - i), "HarnessPeer"));
        }
        double contentWidth = 1440 - LeftNavView.EXPANDED_WIDTH;

        JavaFxToolkitExtension.runOnFxThread(() -> {
            MuSigHistoryController controller = new MuSigHistoryController(closedTrades);
            controller.onActivate();
            MuSigHistoryView view = controller.getView();
            Stage stage = ViewSnapshots.show(view.getRoot(), "bisq-content-bg", contentWidth, 500);
            ViewSnapshots.writeIfRequested(stage.getScene(), "mu-sig-trade-history-1440");

            TableView<MuSigTradeHistoryListItem> table = view.getTableView().getTableView();
            List<Labeled> headers = table.lookupAll(".column-header .label").stream()
                    .filter(Labeled.class::isInstance)
                    .map(Labeled.class::cast)
                    .filter(label -> label.getText() != null && !label.getText().isEmpty())
                    .toList();
            assertThat(headers).hasSize(table.getColumns().size() - 1);
            assertThat(headers).allSatisfy(header ->
                    assertThat(ViewSnapshots.isShownInFull(header)).as("Header %s", header.getText()).isTrue());
            assertThat(TableScrolling.findHorizontalScrollBar(table)).isEmpty();
            // Outcome, direction, amounts, price, trade ID and role have short texts of known length
            Set<String> userNames = Set.of("HarnessPeer", "me");
            List<Labeled> cells = table.lookupAll(".table-row-cell .table-cell").stream()
                    .filter(Labeled.class::isInstance)
                    .map(Labeled.class::cast)
                    .filter(cell -> cell.getText() != null && !cell.getText().isEmpty())
                    .filter(cell -> !userNames.contains(cell.getText()))
                    .toList();
            assertThat(cells).isNotEmpty();
            assertThat(cells).allSatisfy(cell ->
                    assertThat(ViewSnapshots.isShownInFull(cell)).as("Cell %s", cell.getText()).isTrue());
            stage.hide();
            controller.onDeactivate();
        });
    }

    // The cells of the price, the trade ID, the profiles and the outcome have texts of other lengths in real trades than
    // in the test trades: a price of six digits before the point, a price in BTC with eight decimals (both from the
    // formatter of the price column), the widest short trade IDs, a user name of eleven characters and the outcome of
    // each final state. The widths are measured with
    // the font of the test platform and the English headers; translated headers are longer and are not covered.
    @Test
    void thePriceTradeIdAndProfileColumnsFitTheirLongestUsualTexts() throws Exception {
        ObservableSet<MuSigClosedTrade> closedTrades = new ObservableSet<>();
        closedTrades.add(MuSigHistoryTestTrades.closedTrade("offer-1", MuSigTradeState.BUYER_CLOSED_TRADE,
                Optional.of(1_800_000_000_000L), "alice"));
        Map<String, List<String>> textsByColumn = Map.of(
                Res.get("muSig.trade.history.table.price"), List.of(
                        PriceFormatter.formatWithCode(PriceQuote.fromFiatPrice(100000, "USD")),
                        PriceFormatter.formatWithCode(PriceQuote.fromAltCoinPrice(0.002406, "XMR"))),
                Res.get("muSig.trade.history.table.tradeId"), "0123456789abcdef".chars()
                        .mapToObj(c -> String.valueOf((char) c).repeat(8))
                        .toList(),
                Res.get("muSig.trade.history.table.peerProfile"), List.of("HarnessPeer"),
                Res.get("muSig.trade.history.table.myProfile"), List.of("HarnessUser"),
                Res.get("muSig.trade.history.table.outcome"), Arrays.stream(MuSigTradeState.values())
                        .filter(MuSigTradeState::isFinalState)
                        .map(MuSigTradeHistoryListItem::outcomeOf)
                        .distinct()
                        .toList());

        JavaFxToolkitExtension.runOnFxThread(() -> {
            MuSigHistoryController controller = new MuSigHistoryController(closedTrades);
            controller.onActivate();
            MuSigHistoryView view = controller.getView();
            Stage stage = ViewSnapshots.show(view.getRoot(), "bisq-content-bg", 1440 - LeftNavView.EXPANDED_WIDTH, 500);

            TableView<MuSigTradeHistoryListItem> table = view.getTableView().getTableView();
            List<TableCell<?, ?>> cells = table.lookupAll(".table-row-cell .table-cell").stream()
                    .filter(TableCell.class::isInstance)
                    .<TableCell<?, ?>>map(node -> (TableCell<?, ?>) node)
                    .filter(cell -> cell.getTableColumn() != null && !cell.isEmpty())
                    .toList();
            SoftAssertions softly = new SoftAssertions();
            textsByColumn.forEach((title, texts) -> {
                TableCell<?, ?> cell = cells.stream()
                        .filter(c -> columnTitle(c.getTableColumn()).equals(title.toUpperCase(Locale.ROOT)))
                        .findFirst()
                        .orElseThrow();
                Text measure = new Text();
                measure.setFont(cell.getFont());
                double insets = cell.snappedLeftInset() + cell.snappedRightInset();
                texts.forEach(text -> {
                    measure.setText(text);
                    softly.assertThat(measure.getLayoutBounds().getWidth() + insets)
                            .as("%s in %s", text, title)
                            .isLessThanOrEqualTo(cell.getTableColumn().getMinWidth());
                });
            });
            softly.assertAll();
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

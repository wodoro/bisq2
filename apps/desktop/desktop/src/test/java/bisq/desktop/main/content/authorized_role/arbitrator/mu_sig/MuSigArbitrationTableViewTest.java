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

package bisq.desktop.main.content.authorized_role.arbitrator.mu_sig;

import bisq.common.observable.Observable;
import bisq.desktop.ServiceProvider;
import bisq.desktop.components.table.BisqTableView;
import bisq.desktop.components.table.DateTableItem;
import bisq.desktop.main.content.authorized_role.DisputeCaseTestData;
import bisq.desktop.main.content.authorized_role.DisputeCaseWidths;
import bisq.desktop.main.content.components.UserProfileDisplay;
import bisq.desktop.main.content.mu_sig.MuSigDesktopTestTrades;
import bisq.desktop.testutil.JavaFxToolkitExtension;
import bisq.desktop.testutil.LayoutAwait;
import bisq.desktop.testutil.TableScrolling;
import bisq.desktop.testutil.ViewSnapshots;
import bisq.i18n.Res;
import bisq.presentation.formatters.DateFormatter;
import bisq.support.arbitration.ArbitrationCaseState;
import bisq.support.arbitration.mu_sig.MuSigArbitrationCase;
import bisq.support.arbitration.mu_sig.MuSigArbitrationResult;
import javafx.geometry.Orientation;
import javafx.scene.Node;
import javafx.scene.control.Label;
import javafx.scene.control.ScrollBar;
import javafx.scene.control.TableCell;
import javafx.scene.control.TableRow;
import javafx.scene.control.TableView;
import javafx.scene.control.Tooltip;
import javafx.scene.layout.Region;
import javafx.stage.Stage;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.parallel.ResourceAccessMode;
import org.junit.jupiter.api.parallel.ResourceLock;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.function.BooleanSupplier;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

// The columns of the open cases fit a window of 1440 px, those of the closed cases do not
@ExtendWith(JavaFxToolkitExtension.class)
@ResourceLock(value = "Transitions.settingsService", mode = ResourceAccessMode.READ_WRITE)
class MuSigArbitrationTableViewTest {
    private final MuSigArbitratorModel model = new MuSigArbitratorModel();
    private MuSigArbitrationTableView tableView;
    private Stage stage;

    @BeforeEach
    void setUp() {
        DisputeCaseTestData.setUpServices();
    }

    @AfterEach
    void tearDown() {
        try {
            onFx(() -> {
                if (tableView != null) {
                    tableView.dispose();
                }
                model.getListItems().forEach(MuSigArbitrationCaseListItem::onDeactivate);
                if (stage != null) {
                    ViewSnapshots.close(stage);
                }
            });
        } finally {
            DisputeCaseTestData.resetServices();
        }
    }

    // The table took the sum of its column widths as its min width and pushed the search box out of the card
    @ParameterizedTest
    @CsvSource({
            DisputeCaseWidths.CARD_AT_1440 + ",false", DisputeCaseWidths.CARD_AT_1440 + ",true",
            DisputeCaseWidths.CARD_AT_1000 + ",false", DisputeCaseWidths.CARD_AT_1000 + ",true"})
    void theSearchBoxAndTheExportLinkStayInsideTheCard(double cardWidth, boolean showClosedCases) {
        show(1, cardWidth, showClosedCases);

        onFx(() -> {
            for (Node node : List.of(tableView.getShowClosedCasesSwitch(), tableView.getSearchBox(),
                    tableView.getExportHyperlink(), tableView.getTableView())) {
                assertThat(ViewSnapshots.isInside(node, stage.getScene())).as("%s inside the card", node).isTrue();
            }
            assertThat(tableView.getSearchBox().getWidth())
                    .isGreaterThanOrEqualTo(tableView.getSearchBox().prefWidth(-1));
            assertThat(tableView.getTableView().getMinWidth()).isEqualTo(Region.USE_COMPUTED_SIZE);
        });
    }

    @Test
    void theScrollBarFollowsTheColumnsWhichDoNotFit() {
        show(1, DisputeCaseWidths.CARD_AT_1440, false);
        assertNoHorizontalScrollBar();

        onFx(() -> model.getShowClosedCases().set(true));
        awaitStableLayout(this::isHorizontalScrollBarShown);
        onFx(() -> {
            assertThat(tableView.getTableView().getColumnResizePolicy()).isEqualTo(TableView.UNCONSTRAINED_RESIZE_POLICY);
            assertThat(TableScrolling.isLastColumnHeaderInside(tableView.getTableView())).isFalse();
            TableScrolling.scrollToTheRightEnd(tableView.getTableView());
            assertThat(TableScrolling.isLastColumnHeaderInside(tableView.getTableView())).isTrue();
        });

        onFx(() -> model.getShowClosedCases().set(false));
        awaitStableLayout(() -> !isHorizontalScrollBarShown());
        onFx(() -> assertThat(tableView.getTableView().getColumnResizePolicy())
                .isEqualTo(TableView.CONSTRAINED_RESIZE_POLICY_FLEX_LAST_COLUMN));
    }

    @Test
    void theColumnsOfTheOpenCasesFitTheDefaultWindow() {
        show(1, DisputeCaseWidths.CARD_AT_1400, false);

        assertNoHorizontalScrollBar();
        onFx(() -> {
            assertThat(TableScrolling.isLastColumnHeaderInside(tableView.getTableView())).isTrue();
            // Otherwise the columns keep the widths of a wider window
            assertThat(tableView.getTableView().getColumnResizePolicy())
                    .isEqualTo(TableView.CONSTRAINED_RESIZE_POLICY_FLEX_LAST_COLUMN);
        });
    }

    // The height of the table is the one of its rows; the scroll bar must not cover the last of them
    @ParameterizedTest
    @ValueSource(ints = {1, 3})
    void everyRowIsShownInFullWhenTheScrollBarAppearsAndDisappears(int numCases) {
        show(numCases, DisputeCaseWidths.CARD_AT_1440, false);
        awaitStableLayout(() -> areAllRowsShown(numCases, false));

        onFx(() -> model.getShowClosedCases().set(true));
        awaitStableLayout(() -> areAllRowsShown(numCases, true));

        onFx(() -> model.getShowClosedCases().set(false));
        awaitStableLayout(() -> areAllRowsShown(numCases, false));
    }

    @ParameterizedTest
    @ValueSource(ints = {1, 3})
    void everyRowIsShownInFullWhenTheWindowGetsSmallerAndWiderAgain(int numCases) {
        show(numCases, DisputeCaseWidths.CARD_AT_1440, false);
        awaitStableLayout(() -> areAllRowsShown(numCases, false));

        onFx(() -> stage.setWidth(DisputeCaseWidths.CARD_AT_1000));
        awaitStableLayout(() -> areAllRowsShown(numCases, true));

        onFx(() -> stage.setWidth(DisputeCaseWidths.CARD_AT_1440 + 100));
        awaitStableLayout(() -> areAllRowsShown(numCases, false));
    }

    // The table keeps a vertical scroll bar which it needed before its height included the horizontal one
    @ParameterizedTest
    @CsvSource({
            "1, " + DisputeCaseWidths.CARD_AT_1440, "1, " + DisputeCaseWidths.CARD_AT_1000,
            "3, " + DisputeCaseWidths.CARD_AT_1440, "3, " + DisputeCaseWidths.CARD_AT_1000})
    void noVerticalScrollBarTakesWidthWhenEachRowIsShown(int numCases, double cardWidth) {
        show(numCases, cardWidth, true);
        LayoutAwait.awaitPulses();

        awaitStableLayout(() -> areAllRowsShown(numCases, true));
    }

    @Test
    void theVerticalScrollBarIsShownWhenThereAreMoreCasesThanRows() {
        show(4, DisputeCaseWidths.CARD_AT_1440, true);
        LayoutAwait.awaitPulses();

        awaitStableLayout(this::isVerticalScrollBarShown);
    }

    @Test
    void theVerticalScrollBarFollowsTheNumberOfCases() {
        show(3, DisputeCaseWidths.CARD_AT_1440, true);
        awaitStableLayout(() -> areAllRowsShown(3, true));

        onFx(() -> model.getListItems().add(openItem(3)));
        awaitStableLayout(this::isVerticalScrollBarShown);

        onFx(() -> {
            MuSigArbitrationCaseListItem item = model.getListItems().removeLast();
            item.onDeactivate();
        });
        awaitStableLayout(() -> areAllRowsShown(3, true));
    }

    // The footer counts the listed cases with the plural form of the number
    @Test
    void theNumberOfEntriesHasItsPluralForm() {
        show(1, DisputeCaseWidths.CARD_AT_1440, true);
        onFx(() -> assertThat(((Label) tableView.lookup(".rich-table-num-entries")).getText()).isEqualTo("1 entry"));

        onFx(() -> model.getListItems().add(openItem(1)));
        onFx(() -> assertThat(((Label) tableView.lookup(".rich-table-num-entries")).getText())
                .isEqualTo("2 entries"));
    }

    @Test
    void theExportIsTheSameAtEachWidth() {
        show(2, DisputeCaseWidths.CARD_AT_1440, true);
        List<String> headers = new ArrayList<>();
        List<List<String>> data = new ArrayList<>();
        onFx(() -> {
            headers.addAll(tableView.buildCsvHeaders());
            data.addAll(tableView.buildCsvData());
            stage.setWidth(DisputeCaseWidths.CARD_AT_1000);
        });
        awaitStableLayout(() -> tableView.getWidth() < DisputeCaseWidths.CARD_AT_1440);

        onFx(() -> {
            assertThat(tableView.buildCsvHeaders()).isEqualTo(headers);
            assertThat(tableView.buildCsvData()).hasSize(2).isEqualTo(data);
        });
    }

    @Test
    void theExportOfAClosedCaseHasTheDateOfItsResult() {
        long closeDate = 1_700_000_000_000L;
        onFx(() -> model.getListItems().add(closedItem(0, MuSigDesktopTestTrades.TAKE_OFFER_DATE, closeDate)));
        show(0, DisputeCaseWidths.CARD_AT_1440, true);

        onFx(() -> assertThat(tableView.buildCsvData()).singleElement().satisfies(row ->
                assertThat(row.get(4)).isEqualTo(DateFormatter.formatDate(closeDate) + " "
                        + DateFormatter.formatTime(closeDate))));
    }

    // No other date and no other direction gives the same order, and the list has another one
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void theListIsSortedByTheDateOfTheRequestNewestFirst(boolean showClosedCases) {
        long date = MuSigDesktopTestTrades.TAKE_OFFER_DATE;
        onFx(() -> model.getListItems().addAll(List.of(
                closedItem(0, date + 2, date + 11),
                closedItem(1, date + 1, date + 13),
                closedItem(2, date + 3, date + 12))));
        show(0, DisputeCaseWidths.CARD_AT_1440, showClosedCases);
        LayoutAwait.awaitPulses();

        onFx(() -> assertThat(tableView.getTableView().getItems())
                .extracting(MuSigArbitrationCaseListItem::getTradeId)
                .containsExactly("trade-id-2", "trade-id-0", "trade-id-1"));
    }

    @Test
    void theTooltipOfACutNameIsTheOneOfItsProfile() {
        show(1, DisputeCaseWidths.CARD_AT_1000, false);

        onFx(() -> {
            Set<Node> profiles = tableView.getTableView().lookupAll(".user-profile-display");
            assertThat(profiles).extracting(node -> ((UserProfileDisplay) node).getUserName().getText())
                    .contains("HarnessSeller", "HarnessBuyer");
            assertThat(profiles).allSatisfy(node -> {
                UserProfileDisplay profile = (UserProfileDisplay) node;
                assertThat(profile.getUserName().getTooltip()).isSameAs(profile.getTooltip());
                assertThat(profile.getTooltip().getText()).contains(profile.getUserName().getText());
            });
        });
    }

    @Test
    void theNamesOfTheTradersAreShownInFullInAWideWindow() {
        show(1, DisputeCaseWidths.CARD_AT_1440, false);
        awaitStableLayout(() -> !isHorizontalScrollBarShown());
        onFx(() -> assertThat(tableView.getTableView().lookupAll(".user-profile-display"))
                .hasSize(2)
                .allSatisfy(node -> assertThat(ViewSnapshots.isShownInFull(((UserProfileDisplay) node).getUserName()))
                        .isTrue()));
    }

    @Test
    void theTitleOfTheRequestDateIsShownInFull() {
        show(1, DisputeCaseWidths.CARD_AT_1440, false);
        onFx(() -> {
            ViewSnapshots.writeIfRequested(stage.getScene(), "arbitration-cases-open");
            assertThat(tableView.getTableView().lookupAll(".column-header .label"))
                    .filteredOn(node -> header("authorizedRole.disputeActor.table.header.requestDate")
                            .equals(((Label) node).getText()))
                    .isNotEmpty()
                    .allSatisfy(node -> assertThat(ViewSnapshots.isShownInFull((Label) node)).isTrue());
        });
    }

    // A narrow column can cut its title or a long date of some languages
    @Test
    void theRequestDateAndTheTitlesOfTheNarrowColumnsHaveATooltip() {
        show(1, DisputeCaseWidths.CARD_AT_1440, false);
        onFx(() -> {
            DateTableItem item = model.getListItems().getFirst();
            assertThat(tableView.getTableView().lookupAll(".table-cell"))
                    .extracting(node -> Optional.ofNullable(((TableCell<?, ?>) node).getTooltip()).map(Tooltip::getText))
                    .contains(Optional.of(item.getDateString() + " " + item.getTimeString()));
            List<String> titles = List.of(header("bisqEasy.openTrades.table.tradeId"),
                    header("authorizedRole.disputeActor.table.header.requestDate"));
            assertThat(tableView.getTableView().getColumns())
                    .filteredOn(column -> column.getGraphic() instanceof Label title && titles.contains(title.getText()))
                    .hasSize(2)
                    .allSatisfy(column -> {
                        Label title = (Label) column.getGraphic();
                        assertThat(title.getTooltip()).isNotNull();
                        assertThat(title.getTooltip().getText()).isEqualTo(title.getText());
                    });
        });
    }

    @Test
    void theExportHasTheDateOfTheTrade() {
        show(1, DisputeCaseWidths.CARD_AT_1440, false);
        onFx(() -> assertThat(tableView.buildCsvData()).singleElement().satisfies(row ->
                assertThat(row.getLast()).isEqualTo(DateFormatter.formatDate(MuSigDesktopTestTrades.TAKE_OFFER_DATE) + " "
                        + DateFormatter.formatTime(MuSigDesktopTestTrades.TAKE_OFFER_DATE))));
    }

    @Test
    void theHeadlineNamesTheListWhichIsShown() {
        show(1, DisputeCaseWidths.CARD_AT_1440, false);
        assertThat(headline()).isEqualTo(Res.get("authorizedRole.arbitrator.table.headline"));

        onFx(() -> model.getShowClosedCases().set(true));
        assertThat(headline()).isEqualTo(Res.get("authorizedRole.arbitrator.table.headline.closed"));

        onFx(() -> model.getShowClosedCases().set(false));
        assertThat(headline()).isEqualTo(Res.get("authorizedRole.arbitrator.table.headline"));
    }

    @Test
    void anEmptyListCannotBeExported() {
        show(0, DisputeCaseWidths.CARD_AT_1440, false);
        onFx(() -> assertThat(tableView.getExportHyperlink().isDisabled()).isTrue());

        onFx(() -> model.getListItems().add(openItem(0)));
        onFx(() -> assertThat(tableView.getExportHyperlink().isDisabled()).isFalse());
    }

    // Next to the date it stays in view when the table scrolls
    @Test
    void theCloseDateIsNextToTheDateAndOnlyInTheListOfClosedCases() {
        show(1, DisputeCaseWidths.CARD_AT_1440, true);

        onFx(() -> assertThat(tableView.buildCsvHeaders()).containsExactly(
                header("bisqEasy.openTrades.table.tradeId"),
                header("authorizedRole.disputeActor.table.maker"),
                header("authorizedRole.disputeActor.table.taker"),
                header("authorizedRole.disputeActor.table.header.requestDate"),
                header("authorizedRole.disputeActor.table.header.closeCaseDate"),
                header("bisqEasy.openTrades.table.quoteAmount"),
                header("bisqEasy.openTrades.table.paymentMethod"),
                header("bisqEasy.openTrades.table.price"),
                header("bisqEasy.openTrades.table.baseAmount"),
                header("muSig.trade.details.tradeDate")));

        onFx(() -> model.getShowClosedCases().set(false));
        onFx(() -> assertThat(tableView.buildCsvHeaders())
                .hasSize(9)
                .doesNotContain(header("authorizedRole.disputeActor.table.header.closeCaseDate")));
    }

    // The view is attached again when the agent returns to the screen. The style class hides the column headers.
    @Test
    void theColumnHeadersOfAnEmptyListAreShownWithTheNextCase() {
        model.getNoOpenCases().set(true);
        show(0, DisputeCaseWidths.CARD_AT_1440, false);
        onFx(() -> {
            tableView.dispose();
            tableView.initialize();
            assertThat(tableView.getTableView().getStyleClass()).contains("empty-table");

            model.getNoOpenCases().set(false);
            assertThat(tableView.getTableView().getStyleClass()).doesNotContain("empty-table");
        });
    }

    // The height of the rows is applied in two steps; the second one ran for the rows which were gone
    @Test
    void anEmptyListHasItsHeightWhenTheLastCaseGoesAway() {
        show(1, DisputeCaseWidths.CARD_AT_1440, false);
        onFx(() -> {
            model.getListItems().add(openItem(1));
            model.getListItems().forEach(MuSigArbitrationCaseListItem::onDeactivate);
            model.getListItems().clear();
            model.getNoOpenCases().set(true);
        });
        awaitStableLayout(() -> tableView.getTableView().getHeight() == 150);

        onFx(() -> {
            model.getListItems().add(openItem(0));
            model.getNoOpenCases().set(false);
        });
        awaitStableLayout(() -> areAllRowsShown(1, false));
    }

    // BisqTableColumn uses the default locale too
    private static String header(String key) {
        return Res.get(key).toUpperCase();
    }

    private void show(int numCases, double cardWidth, boolean showClosedCases) {
        model.getShowClosedCases().set(showClosedCases);
        onFx(() -> {
            IntStream.range(0, numCases).forEach(i -> model.getListItems().add(openItem(i)));
            tableView = new MuSigArbitrationTableView(model, mock(MuSigArbitratorController.class));
            tableView.initialize();
            stage = ViewSnapshots.show(tableView, "bisq-content-bg", cardWidth, 600);
        });
        onFx(() -> ViewSnapshots.layout(stage.getScene()));
    }

    private static MuSigArbitrationCaseListItem openItem(int index) {
        return item(arbitrationCase(index, ArbitrationCaseState.OPEN));
    }

    private String headline() {
        return ((Label) tableView.lookup(".bisq-easy-container-headline")).getText();
    }

    private static MuSigArbitrationCaseListItem closedItem(int index, long requestDate, long closeDate) {
        MuSigArbitrationCase arbitrationCase = arbitrationCase(index, ArbitrationCaseState.CLOSED);
        when(arbitrationCase.getRequestDate()).thenReturn(requestDate);
        MuSigArbitrationResult result = mock(MuSigArbitrationResult.class);
        when(result.getDate()).thenReturn(closeDate);
        doReturn(new Observable<>(Optional.of(result))).when(arbitrationCase).muSigArbitrationResultObservable();
        return item(arbitrationCase);
    }

    private static MuSigArbitrationCase arbitrationCase(int index, ArbitrationCaseState state) {
        return DisputeCaseTestData.arbitrationCase("trade-id-" + index, "HarnessSeller", "HarnessBuyer",
                new Observable<>(state), new Observable<>(false));
    }

    private static MuSigArbitrationCaseListItem item(MuSigArbitrationCase arbitrationCase) {
        return new MuSigArbitrationCaseListItem(DisputeCaseTestData.serviceProvider(), arbitrationCase, Optional.empty());
    }

    private void assertNoHorizontalScrollBar() {
        awaitStableLayout(() -> !isHorizontalScrollBarShown());
    }

    private boolean isHorizontalScrollBarShown() {
        return TableScrolling.findHorizontalScrollBar(tableView.getTableView()).isPresent();
    }

    private boolean isVerticalScrollBarShown() {
        return tableView.getTableView().lookupAll(".scroll-bar").stream()
                .map(ScrollBar.class::cast)
                .anyMatch(scrollBar -> scrollBar.getOrientation() == Orientation.VERTICAL
                        && scrollBar.isVisible()
                        && scrollBar.getWidth() > 0);
    }

    private boolean areAllRowsShown(int numCases, boolean withScrollBar) {
        BisqTableView<MuSigArbitrationCaseListItem> table = tableView.getTableView();
        Optional<ScrollBar> horizontalScrollBar = TableScrolling.findHorizontalScrollBar(table);
        double bottom = horizontalScrollBar.map(scrollBar -> scrollBar.localToScene(scrollBar.getLayoutBounds()).getMinY())
                .orElseGet(() -> table.localToScene(table.getLayoutBounds()).getMaxY());
        long rowsInFull = table.lookupAll(".table-row-cell").stream()
                .map(node -> (TableRow<?>) node)
                .filter(row -> row.getItem() != null && row.isVisible())
                .filter(row -> row.localToScene(row.getLayoutBounds()).getMaxY() <= bottom + 0.5)
                .count();
        // Not higher than the rows need, so that no gap is left where the scroll bar was
        double height = table.calculateTableHeight(3);
        return horizontalScrollBar.isPresent() == withScrollBar
                && !isVerticalScrollBarShown()
                && rowsInFull == numCases
                && table.getHeight() == height;
    }

    private void awaitStableLayout(BooleanSupplier condition) {
        LayoutAwait.awaitStableLayout(stage, condition);
    }

    private static void onFx(Runnable task) {
        JavaFxToolkitExtension.runOnFxThread(task);
    }
}

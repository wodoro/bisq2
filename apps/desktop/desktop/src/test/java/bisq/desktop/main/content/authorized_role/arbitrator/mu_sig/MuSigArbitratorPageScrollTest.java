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
import bisq.desktop.common.view.Controller;
import bisq.desktop.common.view.Model;
import bisq.desktop.common.view.View;
import bisq.desktop.main.content.authorized_role.DisputeCaseTestData;
import bisq.desktop.main.content.authorized_role.DisputeCaseWidths;
import bisq.desktop.main.content.authorized_role.arbitrator.Arbitrator;
import bisq.desktop.main.content.authorized_role.arbitrator.ArbitratorTabController;
import bisq.desktop.main.content.authorized_role.arbitrator.ArbitratorTabModel;
import bisq.desktop.main.content.authorized_role.arbitrator.ArbitratorTabView;
import bisq.desktop.testutil.JavaFxToolkitExtension;
import bisq.desktop.testutil.LayoutAwait;
import bisq.desktop.testutil.TableScrolling;
import bisq.desktop.testutil.ViewSnapshots;
import bisq.i18n.Res;
import bisq.support.arbitration.ArbitrationCaseState;
import javafx.geometry.Bounds;
import javafx.geometry.Orientation;
import javafx.scene.Node;
import javafx.scene.Parent;
import javafx.scene.control.Hyperlink;
import javafx.scene.control.ScrollBar;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.TableView;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;
import javafx.stage.Stage;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.parallel.ResourceAccessMode;
import org.junit.jupiter.api.parallel.ResourceLock;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.util.List;
import java.util.Optional;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

// The page is the scroll pane which holds the tab view of the agent. It ends at the bottom of the window (MainViewTest),
// while the tab view and the view end below it.
@ExtendWith(JavaFxToolkitExtension.class)
@ResourceLock(value = "Transitions.settingsService", mode = ResourceAccessMode.READ_WRITE)
class MuSigArbitratorPageScrollTest {
    private static final double PAGE_WIDTH_AT_1000 = 1000 - DisputeCaseWidths.LEFT_NAV;
    // Smaller than the smallest window, as the header of each measured language fits that one
    private static final double TOO_NARROW_PAGE_WIDTH = 700;
    private static final double PAGE_WIDTH_AT_1000_COLLAPSED = 1000 - DisputeCaseWidths.LEFT_NAV_COLLAPSED;
    private static final double PAGE_WIDTH_AT_1440 = 1440 - DisputeCaseWidths.LEFT_NAV;
    // The digits are the widest characters of a trade ID
    private static final String TRADE_ID = "00000000-0000-0000-0000-000000000000";

    private final ServiceProvider serviceProvider = DisputeCaseTestData.serviceProvider();
    private final MuSigArbitratorModel model = new MuSigArbitratorModel();
    private MuSigArbitrationCaseHeader header;
    private MuSigArbitratorView view;
    private ArbitratorTabModel tabModel;
    private ArbitratorTabView tabView;
    private ScrollPane page;
    private Stage stage;

    @BeforeEach
    void setUp() {
        DisputeCaseTestData.setUpServices();
    }

    @AfterEach
    void tearDown() {
        try {
            onFx(() -> {
                if (model.getChatWindow().get() != null) {
                    model.getChatWindow().get().hide();
                    model.getChatWindow().set(null);
                }
                if (stage != null) {
                    ViewSnapshots.close(stage);
                }
                model.getListItems().forEach(MuSigArbitrationCaseListItem::onDeactivate);
            });
        } finally {
            DisputeCaseTestData.resetServices();
            Res.setAndApplyLanguageTag("en");
        }
    }

    @Test
    void thePageScrollsWhenTheHeaderDoesNotFit() {
        show(TOO_NARROW_PAGE_WIDTH, ArbitrationCaseState.OPEN);

        awaitLayout(() -> isHorizontalScrollBarShown(page));
        onFx(() -> {
            assertThat(isHorizontalScrollBarShown(tabView.getScrollPane())).isFalse();
            assertThat(isHorizontalScrollBarShown(view.getRoot())).isFalse();
            assertThat(header.getRoot().getWidth()).isGreaterThanOrEqualTo(header.getRoot().minWidth(-1));
            page.setHvalue(page.getHmin());
        });
        assertInsideThePage(() -> header.getRoot().getChildren().getFirst());

        onFx(() -> page.setHvalue(page.getHmax()));
        assertInsideThePage(() -> header.view().closeButton());
        assertInsideThePage(() -> header.view().menu());
        assertInsideThePage(() -> view.showClosedCasesSwitch());
        assertInsideThePage(this::searchBox);
        assertInsideThePage(this::exportLink);
        onFx(() -> {
            TableView<?> table = (TableView<?>) view.getRoot().getContent().lookup(".table-view");
            TableScrolling.scrollToTheRightEnd(table);
            assertThat(TableScrolling.isLastColumnHeaderInside(table)).isTrue();
        });
    }

    @ParameterizedTest
    @CsvSource({"OPEN,en", "CLOSED,en", "OPEN,de", "CLOSED,de", "OPEN,ru", "CLOSED,ru"})
    void thePageDoesNotScrollInTheSmallestWindow(ArbitrationCaseState state, String languageTag) {
        Res.setAndApplyLanguageTag(languageTag);
        show(PAGE_WIDTH_AT_1000, state);

        assertNoHorizontalScrollBar();
        assertCardWidth(DisputeCaseWidths.CARD_AT_1000);
        assertInsideThePage(() -> header.getRoot().getChildren().getFirst());
        // A closed arbitration case has no main action
        if (state == ArbitrationCaseState.OPEN) {
            assertInsideThePage(() -> header.view().closeButton());
        }
        assertInsideThePage(() -> header.view().menu());
        assertInsideThePage(() -> view.showClosedCasesSwitch());
        assertInsideThePage(this::searchBox);
        assertInsideThePage(this::exportLink);
    }

    @Test
    void thePageDoesNotScrollWhenTheHeaderFits() {
        show(PAGE_WIDTH_AT_1000_COLLAPSED, ArbitrationCaseState.OPEN);

        assertNoHorizontalScrollBar();
        assertCardWidth(DisputeCaseWidths.CARD_AT_1000_COLLAPSED);
        assertInsideThePage(() -> header.view().menu());
        assertInsideThePage(this::searchBox);
    }

    @Test
    void theCardHasTheWidthWhichTheWindowLeaves() {
        show(PAGE_WIDTH_AT_1440, ArbitrationCaseState.OPEN);

        assertNoHorizontalScrollBar();
        assertCardWidth(DisputeCaseWidths.CARD_AT_1440);
    }

    @Test
    void thePageStopsScrollingWhenTheWindowGetsWider() {
        show(TOO_NARROW_PAGE_WIDTH, ArbitrationCaseState.OPEN);
        awaitLayout(() -> isHorizontalScrollBarShown(page));

        onFx(() -> stage.setWidth(PAGE_WIDTH_AT_1440));

        awaitLayout(() -> !isHorizontalScrollBarShown(page));
        assertNoHorizontalScrollBar();
    }

    // The chat with the header moves to its own window, the table fits
    @Test
    void thePageDoesNotScrollWhileTheChatIsDetached() {
        show(TOO_NARROW_PAGE_WIDTH, ArbitrationCaseState.OPEN);
        awaitLayout(() -> isHorizontalScrollBarShown(page));

        onFx(() -> model.getChatWindow().set(new Stage()));
        awaitLayout(() -> !isHorizontalScrollBarShown(page));
        assertNoHorizontalScrollBar();
        assertInsideThePage(this::searchBox);

        onFx(() -> {
            model.getChatWindow().get().hide();
            model.getChatWindow().set(null);
        });
        awaitLayout(() -> isHorizontalScrollBarShown(page));
    }

    @Test
    void theNextTabDoesNotKeepTheMinWidth() {
        show(TOO_NARROW_PAGE_WIDTH, ArbitrationCaseState.OPEN);
        awaitLayout(() -> isHorizontalScrollBarShown(page));
        onFx(() -> {
            View<Region, Model, Controller> nextView = mock();
            when(nextView.getRoot()).thenReturn(new Region());

            tabModel.getView().set(nextView);
        });

        awaitLayout(() -> !isHorizontalScrollBarShown(page));
        LayoutAwait.awaitPulses();
        onFx(() -> {
            assertThat(isHorizontalScrollBarShown(page)).isFalse();
            assertThat(tabView.getScrollPane().getMinViewportWidth()).isLessThanOrEqualTo(0);

            tabModel.getView().set(view);
            assertThat(tabView.getScrollPane().getMinViewportWidth()).isGreaterThan(0);
            tabModel.getView().set(null);
            assertThat(tabView.getScrollPane().getMinViewportWidth()).isLessThanOrEqualTo(0);
        });
    }

    @Test
    void aViewWhichIsNotShownDoesNotChangeItsMinWidth() {
        show(TOO_NARROW_PAGE_WIDTH, ArbitrationCaseState.OPEN);
        awaitLayout(() -> isHorizontalScrollBarShown(page));

        onFx(() -> {
            // Queues a change, then the agent leaves the screen
            ((Parent) view.getRoot().getContent()).requestLayout();
            ViewSnapshots.layout(stage.getScene());
            tabModel.getView().set(null);
            view.getRoot().setMinWidth(1);
        });
        onFx(() -> {
            Parent content = (Parent) view.getRoot().getContent();
            content.requestLayout();
            content.layout();
        });
        LayoutAwait.awaitPulses();

        onFx(() -> assertThat(view.getRoot().getMinWidth()).isEqualTo(1));
    }

    private void show(double pageWidth, ArbitrationCaseState state) {
        onFx(() -> {
            header = new MuSigArbitrationCaseHeader(serviceProvider, () -> {
            }, () -> {
            });
            MuSigArbitrationCaseListItem item = new MuSigArbitrationCaseListItem(serviceProvider,
                    DisputeCaseTestData.arbitrationCase(TRADE_ID, "HarnessSeller", "HarnessBuyer",
                            new Observable<>(state), new Observable<>(false)),
                    Optional.empty());
            model.getListItems().add(item);
            header.setArbitrationCaseListItem(item);
            view = new MuSigArbitratorView(model, mock(MuSigArbitratorController.class), header.getRoot(), new VBox());
            // Without the navigation, which would select a tab
            ArbitratorTabController tabController = new ArbitratorTabController(serviceProvider) {
                @Override
                public void onActivateInternal() {
                }

                @Override
                public void onDeactivateInternal() {
                }
            };
            tabModel = tabController.getModel();
            tabView = tabController.getView();
            tabModel.getView().set(view);
            Arbitrator.View agentView = new Arbitrator.View(new Arbitrator.Model(), mock(Arbitrator.Controller.class),
                    tabView.getRoot());
            page = new ScrollPane(agentView.getRoot());
            page.setFitToWidth(true);
            stage = ViewSnapshots.show(page, "bisq-content-bg", pageWidth, 500);
        });
        LayoutAwait.awaitPulses();
        onFx(() -> {
            ViewSnapshots.layout(stage.getScene());
            ViewSnapshots.writeIfRequested(stage.getScene(), "arbitrator-page-" + (int) pageWidth + "-" + state);
        });
    }

    private Node searchBox() {
        return view.getRoot().getContent().lookup(".search-box");
    }

    private Node exportLink() {
        return view.getRoot().getContent().lookupAll(".hyperlink").stream()
                .filter(Hyperlink.class::isInstance)
                .findFirst()
                .orElseThrow();
    }

    private void assertNoHorizontalScrollBar() {
        LayoutAwait.awaitPulses();
        onFx(() -> {
            for (ScrollPane scrollPane : List.of(page, tabView.getScrollPane(), view.getRoot())) {
                assertThat(isHorizontalScrollBarShown(scrollPane)).isFalse();
            }
        });
    }

    // The page of the app has 1 px less for it
    private void assertCardWidth(double width) {
        onFx(() -> assertThat(header.getRoot().getWidth()).isCloseTo(width, within(1.0)));
    }

    private void assertInsideThePage(Supplier<Node> nodeSupplier) {
        onFx(() -> {
            ViewSnapshots.layout(stage.getScene());
            Node node = nodeSupplier.get();
            Bounds bounds = node.localToScene(node.getLayoutBounds());
            Bounds pageBounds = page.localToScene(page.getLayoutBounds());
            assertThat(bounds.getMinX()).as("%s", node).isGreaterThanOrEqualTo(pageBounds.getMinX());
            assertThat(bounds.getMaxX()).as("%s", node).isLessThanOrEqualTo(pageBounds.getMaxX());
        });
    }

    private static boolean isHorizontalScrollBarShown(ScrollPane scrollPane) {
        return scrollPane.getChildrenUnmodifiable().stream()
                .anyMatch(node -> node instanceof ScrollBar scrollBar
                        && scrollBar.getOrientation() == Orientation.HORIZONTAL && scrollBar.isVisible());
    }

    private void awaitLayout(BooleanSupplier condition) {
        LayoutAwait.awaitLayout(stage, condition);
    }

    private static void onFx(Runnable task) {
        JavaFxToolkitExtension.runOnFxThread(task);
    }
}

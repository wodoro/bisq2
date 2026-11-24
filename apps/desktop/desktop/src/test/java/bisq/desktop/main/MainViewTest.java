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

package bisq.desktop.main;

import bisq.common.observable.Observable;
import bisq.desktop.DesktopModel;
import bisq.desktop.common.Transitions;
import bisq.desktop.common.view.Controller;
import bisq.desktop.common.view.Model;
import bisq.desktop.common.view.View;
import bisq.desktop.main.content.authorized_role.DisputeCaseWidths;
import bisq.desktop.main.left.LeftNavController;
import bisq.desktop.main.left.LeftNavModel;
import bisq.desktop.main.left.LeftNavView;
import bisq.desktop.main.top.TopPanelView;
import bisq.desktop.testutil.JavaFxToolkitExtension;
import bisq.desktop.testutil.LayoutAwait;
import bisq.desktop.testutil.ViewSnapshots;
import bisq.settings.SettingsService;
import javafx.geometry.Bounds;
import javafx.scene.Parent;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Pane;
import javafx.scene.layout.Region;
import javafx.scene.layout.StackPane;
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

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@ExtendWith(JavaFxToolkitExtension.class)
@ResourceLock(value = "Transitions.settingsService", mode = ResourceAccessMode.READ_WRITE)
class MainViewTest {
    // The smallest window is 730 px high. On macOS its title bar leaves 702 px for the scene.
    private static final double SMALLEST_SCENE_HEIGHT = 702;
    private static final double LOWER_SCENE_HEIGHT = 640;
    private static final double HIGH_SCENE_HEIGHT = 900;
    private static final double BANNER_HEIGHT = 30;

    // As NetworkInfo with one transport line
    private static final double NETWORK_INFO_HEIGHT = 46;

    private final Region page = new Region();
    private final VBox networkInfo = new VBox();
    private LeftNavView leftNav;
    private Stage stage;

    @BeforeEach
    void setUp() {
        SettingsService settingsService = mock(SettingsService.class);
        when(settingsService.getUseAnimations()).thenReturn(new Observable<>(false));
        Transitions.setSettingsService(settingsService);
    }

    @AfterEach
    void tearDown() {
        JavaFxToolkitExtension.runOnFxThread(() -> {
            if (stage != null) {
                ViewSnapshots.close(stage);
                // MainView keeps the pane of its last page in a static field, and the pane its parents
                Parent pagePane = page.getParent();
                ((Pane) pagePane.getParent()).getChildren().remove(pagePane);
            }
        });
        Transitions.setSettingsService(null);
    }

    // The menu with all entries (695 px) and the "Requesting network data" banner need more than the scene has
    @Test
    void thePageEndsAtTheBottomOfTheSmallestWindow() {
        show(true);

        JavaFxToolkitExtension.runOnFxThread(() -> {
            Bounds bounds = page.localToScene(page.getLayoutBounds());
            assertThat(bounds.getMaxY()).isEqualTo(SMALLEST_SCENE_HEIGHT);
            assertThat(bounds.getMinY()).isEqualTo(BANNER_HEIGHT + TopPanelView.HEIGHT);
            assertThat(leftNav.getRoot().getHeight()).isEqualTo(SMALLEST_SCENE_HEIGHT - BANNER_HEIGHT);
        });
    }

    // The network info does not fit below the menu in this window. It has no part in the height of the page.
    @Test
    void theNetworkInfoIsHiddenAndThePageFollowsALowerWindow() {
        show(true);
        JavaFxToolkitExtension.runOnFxThread(() -> {
            assertThat(networkInfo.getHeight()).isEqualTo(NETWORK_INFO_HEIGHT);
            assertThat(networkInfo.getParent().isVisible()).isFalse();
        });

        JavaFxToolkitExtension.runOnFxThread(() -> stage.setHeight(LOWER_SCENE_HEIGHT));
        LayoutAwait.awaitStableLayout(stage, () -> pageBottom() == LOWER_SCENE_HEIGHT
                && leftNav.getRoot().getHeight() == LOWER_SCENE_HEIGHT - BANNER_HEIGHT
                && !networkInfo.getParent().isVisible());

        JavaFxToolkitExtension.runOnFxThread(() -> stage.setHeight(HIGH_SCENE_HEIGHT));
        LayoutAwait.awaitStableLayout(stage, () -> pageBottom() == HIGH_SCENE_HEIGHT
                && networkInfo.getParent().isVisible());
    }

    // The tests of the agent screens use these widths. The collapsed navigation is as wide as its version label needs,
    // which depends on the fonts of the platform.
    @ParameterizedTest
    @CsvSource({"true, " + DisputeCaseWidths.LEFT_NAV + ", 0", "false, " + DisputeCaseWidths.LEFT_NAV_COLLAPSED + ", 2"})
    void theLeftNavigationLeavesTheRestOfTheWidthToThePage(boolean isLeftNavExpanded, double leftNavWidth, double tolerance) {
        show(isLeftNavExpanded);

        // A timer collapses the navigation
        LayoutAwait.awaitStableLayout(stage,
                () -> Math.abs(leftNav.getRoot().getWidth() - leftNavWidth) <= tolerance);
        JavaFxToolkitExtension.runOnFxThread(() -> {
            assertThat(page.getWidth()).isEqualTo(DesktopModel.MIN_WIDTH - leftNav.getRoot().getWidth());
            ViewSnapshots.writeIfRequested(stage.getScene(), "main-view-" + (isLeftNavExpanded ? "expanded" : "collapsed"));
        });
    }

    private double pageBottom() {
        return page.localToScene(page.getLayoutBounds()).getMaxY();
    }

    private void show(boolean isLeftNavExpanded) {
        JavaFxToolkitExtension.runOnFxThread(() -> {
            LeftNavModel leftNavModel = new LeftNavModel();
            leftNavModel.setVersion("v2.1.15");
            leftNavModel.getIsMuSigActivated().set(true);
            leftNavModel.getAuthorizedRoleVisible().set(true);
            leftNavModel.getMenuHorizontalExpanded().set(isLeftNavExpanded);
            networkInfo.setMinHeight(NETWORK_INFO_HEIGHT);
            leftNav = new LeftNavView(leftNavModel, mock(LeftNavController.class), networkInfo);
            HBox topPanel = new HBox();
            topPanel.setMinHeight(TopPanelView.HEIGHT);
            StackPane banner = new StackPane();
            banner.setMinHeight(BANNER_HEIGHT);
            MainModel model = new MainModel();
            MainView view = new MainView(model, mock(MainController.class), leftNav.getRoot(), banner, topPanel,
                    new BorderPane(), new BorderPane());
            View<Region, Model, Controller> pageView = mock();
            when(pageView.getRoot()).thenReturn(page);
            model.getView().set(pageView);
            stage = ViewSnapshots.show(view.getRoot(), "bisq-darkest-bg", DesktopModel.MIN_WIDTH, SMALLEST_SCENE_HEIGHT);
        });
        JavaFxToolkitExtension.runOnFxThread(() -> ViewSnapshots.layout(stage.getScene()));
    }
}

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

package bisq.desktop.main.left;

import bisq.common.observable.Observable;
import bisq.desktop.common.Transitions;
import bisq.desktop.navigation.NavigationTarget;
import bisq.desktop.testutil.JavaFxToolkitExtension;
import bisq.desktop.testutil.ViewSnapshots;
import bisq.settings.SettingsService;
import javafx.geometry.Bounds;
import javafx.geometry.Insets;
import javafx.scene.Node;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;
import javafx.stage.Stage;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.parallel.ResourceAccessMode;
import org.junit.jupiter.api.parallel.ResourceLock;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

// The network info at the bottom of the left navigation covered "Settings" at the smallest window (730 px stage,
// 702 px scene on macOS) once the Wallet entry was shown
@ExtendWith(JavaFxToolkitExtension.class)
@ResourceLock(value = "Transitions.settingsService", mode = ResourceAccessMode.READ_WRITE)
class LeftNavViewTest {
    // As NetworkInfo with one transport line: 26 px top padding and one line
    private static final double FOOTER_HEIGHT = 46;

    @BeforeEach
    void setUp() {
        SettingsService settingsService = mock(SettingsService.class);
        when(settingsService.getUseAnimations()).thenReturn(new Observable<>(false));
        Transitions.setSettingsService(settingsService);
    }

    @AfterEach
    void tearDown() {
        Transitions.setSettingsService(null);
    }

    @Test
    void theNetworkInfoDoesNotCoverTheMenuAtTheSmallestWindow() throws Exception {
        JavaFxToolkitExtension.runOnFxThread(() -> {
            VBox networkInfoRoot = networkInfoRoot();
            LeftNavView view = view(networkInfoRoot);
            Stage stage = ViewSnapshots.show(view.getRoot(), "bisq-darkest-bg", 260, 702);
            ViewSnapshots.writeIfRequested(stage.getScene(), "left-nav-702");

            Bounds lastEntry = sceneBounds(view.navigationAction(NavigationTarget.AUTHORIZED_ROLE).orElseThrow());
            assertThat(isShown(networkInfoRoot)).isTrue();
            assertThat(sceneBounds(networkInfoRoot).getMinY()).isGreaterThanOrEqualTo(lastEntry.getMaxY());
            stage.hide();
        });
    }

    @Test
    void theNetworkInfoIsNotShownWhenItWouldCoverTheMenu() throws Exception {
        JavaFxToolkitExtension.runOnFxThread(() -> {
            VBox networkInfoRoot = networkInfoRoot();
            LeftNavView view = view(networkInfoRoot);
            Stage stage = ViewSnapshots.show(view.getRoot(), "bisq-darkest-bg", 260, 660);

            assertThat(isShown(networkInfoRoot)).isFalse();
            stage.hide();
        });
    }

    // While the "Requesting network data" banner (30 px) is shown, the left navigation is 30 px lower. At the smallest
    // window the network info then does not fit below the longest menu, and it is hidden instead of covering the last
    // entry.
    @Test
    void theNetworkInfoIsHiddenWithTheBannerAtTheSmallestWindow() throws Exception {
        JavaFxToolkitExtension.runOnFxThread(() -> {
            VBox networkInfoRoot = networkInfoRoot(FOOTER_HEIGHT);
            LeftNavView view = view(networkInfoRoot);
            Stage stage = ViewSnapshots.show(view.getRoot(), "bisq-darkest-bg", 260, 702 - 30);

            assertThat(isShown(networkInfoRoot)).isFalse();
            assertThat(isShown(view.navigationAction(NavigationTarget.AUTHORIZED_ROLE).orElseThrow())).isTrue();
            stage.hide();
        });
    }

    // The network info of two transports (Clear-net and Tor) is two lines high, and does not fit below the longest
    // menu at the smallest window
    @Test
    void aNetworkInfoOfTwoTransportsIsHiddenWhenItWouldCoverTheMenu() throws Exception {
        JavaFxToolkitExtension.runOnFxThread(() -> {
            VBox networkInfoRoot = networkInfoRoot(FOOTER_HEIGHT + 20);
            LeftNavView view = view(networkInfoRoot);
            Stage stage = ViewSnapshots.show(view.getRoot(), "bisq-darkest-bg", 260, 702);

            assertThat(isShown(networkInfoRoot)).isFalse();
            stage.hide();
        });
    }

    // Without an authorized role the menu is one entry shorter, so there is room for the network info of two transports
    // with the banner at the smallest window
    @Test
    void theNetworkInfoFitsBelowTheMenuWithoutAnAuthorizedRole() throws Exception {
        JavaFxToolkitExtension.runOnFxThread(() -> {
            VBox networkInfoRoot = networkInfoRoot(FOOTER_HEIGHT + 20);
            LeftNavView view = view(networkInfoRoot, false);
            Stage stage = ViewSnapshots.show(view.getRoot(), "bisq-darkest-bg", 260, 702 - 30);

            Bounds lastEntry = sceneBounds(view.navigationAction(NavigationTarget.SETTINGS).orElseThrow());
            assertThat(isShown(networkInfoRoot)).isTrue();
            assertThat(sceneBounds(networkInfoRoot).getMinY()).isGreaterThanOrEqualTo(lastEntry.getMaxY());
            stage.hide();
        });
    }

    // 46 px, the height of the role entry, below the height at which the longest menu leaves no room
    @Test
    void theNetworkInfoIsNotShownWhenItWouldCoverTheMenuWithoutAnAuthorizedRole() throws Exception {
        JavaFxToolkitExtension.runOnFxThread(() -> {
            VBox networkInfoRoot = networkInfoRoot();
            LeftNavView view = view(networkInfoRoot, false);
            Stage stage = ViewSnapshots.show(view.getRoot(), "bisq-darkest-bg", 260, 660 - 46);

            assertThat(isShown(networkInfoRoot)).isFalse();
            assertThat(isShown(view.navigationAction(NavigationTarget.SETTINGS).orElseThrow())).isTrue();
            stage.hide();
        });
    }

    // The layout decides at each pass, so the network info comes back when the left navigation gets taller, and goes
    // again when it gets too small. The height of the navigation is changed by its max height in a 900 px scene.
    @Test
    void theNetworkInfoReturnsWhenTheWindowGrows() throws Exception {
        JavaFxToolkitExtension.runOnFxThread(() -> {
            VBox networkInfoRoot = networkInfoRoot();
            LeftNavView view = view(networkInfoRoot);
            Region root = view.getRoot();
            root.setMaxHeight(660);
            Stage stage = ViewSnapshots.show(root, "bisq-darkest-bg", 260, 900);
            assertThat(root.getHeight()).isEqualTo(660);
            assertThat(isShown(networkInfoRoot)).isFalse();

            root.setMaxHeight(Double.MAX_VALUE);
            ViewSnapshots.layout(stage.getScene());
            assertThat(root.getHeight()).isEqualTo(900);
            Bounds lastEntry = sceneBounds(view.navigationAction(NavigationTarget.AUTHORIZED_ROLE).orElseThrow());
            assertThat(isShown(networkInfoRoot)).isTrue();
            assertThat(sceneBounds(networkInfoRoot).getMinY()).isGreaterThanOrEqualTo(lastEntry.getMaxY());

            root.setMaxHeight(660);
            ViewSnapshots.layout(stage.getScene());
            assertThat(isShown(networkInfoRoot)).isFalse();
            stage.hide();
        });
    }

    @Test
    void theNetworkInfoKeepsItsPlaceInATallWindow() throws Exception {
        JavaFxToolkitExtension.runOnFxThread(() -> {
            VBox networkInfoRoot = networkInfoRoot();
            LeftNavView view = view(networkInfoRoot);
            Stage stage = ViewSnapshots.show(view.getRoot(), "bisq-darkest-bg", 260, 900);

            assertThat(isShown(networkInfoRoot)).isTrue();
            assertThat(sceneBounds(networkInfoRoot).getMaxY()).isEqualTo(900 - LeftNavFooterLayout.BOTTOM_INSET);
            stage.hide();
        });
    }

    // The longest menu: MuSig activated and an authorized role
    private static LeftNavView view(VBox networkInfoRoot) {
        return view(networkInfoRoot, true);
    }

    private static LeftNavView view(VBox networkInfoRoot, boolean authorizedRoleVisible) {
        LeftNavModel model = new LeftNavModel();
        model.getIsMuSigActivated().set(true);
        model.getAuthorizedRoleVisible().set(authorizedRoleVisible);
        model.getMenuHorizontalExpanded().set(true);
        return new LeftNavView(model, mock(LeftNavController.class), networkInfoRoot);
    }

    private static VBox networkInfoRoot() {
        return networkInfoRoot(FOOTER_HEIGHT);
    }

    private static VBox networkInfoRoot(double height) {
        Region line = new Region();
        line.setPrefHeight(height - 26);
        VBox root = new VBox(line);
        root.setPadding(new Insets(26, 24, 0, 24));
        root.setMinHeight(VBox.USE_PREF_SIZE);
        return root;
    }

    private static Bounds sceneBounds(Node node) {
        return node.localToScene(node.getLayoutBounds());
    }

    private static boolean isShown(Node node) {
        for (Node n = node; n != null; n = n.getParent()) {
            if (!n.isVisible()) {
                return false;
            }
        }
        return true;
    }
}

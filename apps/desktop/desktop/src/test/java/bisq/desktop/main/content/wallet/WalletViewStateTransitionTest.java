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

package bisq.desktop.main.content.wallet;

import bisq.common.observable.Observable;
import bisq.desktop.common.Transitions;
import bisq.desktop.common.view.NavigationTestHost;
import bisq.desktop.components.controls.BusyAnimation;
import bisq.desktop.main.content.wallet.settings.WalletSettingsController;
import bisq.desktop.main.content.wallet.settings.WalletSettingsModel;
import bisq.desktop.main.content.wallet.settings.WalletSettingsView;
import bisq.desktop.navigation.NavigationTarget;
import bisq.desktop.testutil.JavaFxToolkitExtension;
import bisq.desktop.testutil.ViewSnapshots;
import bisq.settings.SettingsService;
import bisq.wallet.WalletService;
import javafx.scene.Node;
import javafx.scene.control.ScrollPane;
import javafx.scene.layout.VBox;
import javafx.stage.Stage;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.parallel.ResourceAccessMode;
import org.junit.jupiter.api.parallel.ResourceLock;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.util.Optional;

import static bisq.desktop.main.content.wallet.WalletViewTestSupport.mockController;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * BI-12: what the wallet page shows and where it navigates while the wallet state is not known and once it is.
 * Navigation to the setup wizard is counted by a host of OVERLAY, the parent of SETUP_WALLET.
 */
@ExtendWith(JavaFxToolkitExtension.class)
@ResourceLock(value = "Navigation", mode = ResourceAccessMode.READ_WRITE)
@ResourceLock(value = "Transitions.settingsService", mode = ResourceAccessMode.READ_WRITE)
class WalletViewStateTransitionTest {
    private NavigationTestHost overlay;
    private WalletModel model;
    private WalletView view;
    private Stage stage;

    @BeforeEach
    void setUp() {
        SettingsService settingsService = mock(SettingsService.class);
        when(settingsService.getUseAnimations()).thenReturn(new Observable<>(false));
        Transitions.setSettingsService(settingsService);
        overlay = NavigationTestHost.register(NavigationTarget.OVERLAY);
        model = new WalletModel();
    }

    @AfterEach
    void tearDown() {
        if (stage != null) {
            JavaFxToolkitExtension.runOnFxThread(stage::hide);
        }
        overlay.close();
        Transitions.setSettingsService(null);
    }

    @Test
    void anUnknownStateShowsTheCheckingPageAndTheSetupPageOnlyOnceKnown() {
        show();

        assertThat(isShown(view.checkingHeadline().orElseThrow())).isTrue();
        BusyAnimation animation = view.checkingAnimation().orElseThrow();
        assertThat(isShown(animation)).as("the page shows that it waits").isTrue();
        assertThat(animation.isRunning()).isTrue();
        assertThat(overlay.received()).doesNotContain(NavigationTarget.SETUP_WALLET);

        JavaFxToolkitExtension.runOnFxThread(() ->
                model.getKnownWalletState().set(Optional.of(WalletService.State.NOT_SET_UP)));

        assertThat(isShown(view.checkingHeadline().orElseThrow())).isFalse();
        assertThat(animation.isRunning()).as("stopped once the state is known").isFalse();
        assertThat(view.checkingAnimation()).isEmpty();
        assertThat(view.setupWalletAction().map(WalletViewStateTransitionTest::isShown)).contains(true);
        assertThat(overlay.received()).containsExactly(NavigationTarget.SETUP_WALLET);
    }

    @ParameterizedTest
    @EnumSource(value = WalletService.State.class, names = {"LOCKED", "UNAVAILABLE", "MISSING", "OPEN"})
    void aStateWhichIsNotNotSetUpNeverLeadsToTheSetupWizard(WalletService.State state) {
        show();

        JavaFxToolkitExtension.runOnFxThread(() -> model.getKnownWalletState().set(Optional.of(state)));

        assertThat(overlay.received()).doesNotContain(NavigationTarget.SETUP_WALLET);
        assertThat(isShown(view.checkingHeadline().orElseThrow())).isFalse();
        assertThat(view.getRoot().getChildren().stream().anyMatch(ScrollPane.class::isInstance))
                .as("tabs shown")
                .isEqualTo(state == WalletService.State.OPEN);
    }

    @Test
    void aKnownNotSetUpStateShowsTheSetupPageAndNavigatesOnce() {
        model.getKnownWalletState().set(Optional.of(WalletService.State.NOT_SET_UP));

        show();

        assertThat(view.checkingHeadline()).isEmpty();
        assertThat(view.setupWalletAction().map(WalletViewStateTransitionTest::isShown)).contains(true);
        assertThat(overlay.received()).containsExactly(NavigationTarget.SETUP_WALLET);
    }

    // BU-29: the change of the wallet password is offered only in OPEN (password-protection.md, Change of the wallet
    // password, rule 1). The settings tab, which holds the card, is shown only with the tabs.
    @ParameterizedTest
    @EnumSource(WalletService.State.class)
    void theWalletSettingsWithThePasswordCardAreShownOnlyInOpen(WalletService.State state) {
        show();
        JavaFxToolkitExtension.runOnFxThread(() -> {
            WalletSettingsView settingsView = new WalletSettingsView(new WalletSettingsModel(),
                    mock(WalletSettingsController.class), new VBox(), new VBox());
            model.getView().set(settingsView);
            model.getKnownWalletState().set(Optional.of(state));
            // The scroll pane adds its content to the scene with its skin
            ViewSnapshots.layout(stage.getScene());

            assertThat(settingsView.getRoot().getScene() != null)
                    .as("settings shown in %s", state)
                    .isEqualTo(state == WalletService.State.OPEN);
        });
    }

    // Nothing on the checking page leads anywhere: the app cannot tell a new install from a wallet yet
    @Test
    void theCheckingPageHasNoButtonAndNoInput() {
        show();

        assertThat(view.getRoot().lookupAll(".button")).isEmpty();
        assertThat(view.getRoot().lookupAll(".hyperlink")).isEmpty();
        assertThat(view.getRoot().lookupAll(".text-input")).isEmpty();
    }

    private void show() {
        JavaFxToolkitExtension.runOnFxThread(() -> {
            view = new WalletView(model, mockController(model));
            stage = ViewSnapshots.show(view.getRoot(), "bisq-content-bg", 1247, 813);
        });
    }

    private static boolean isShown(Node node) {
        return node.getScene() != null && node.isVisible();
    }
}

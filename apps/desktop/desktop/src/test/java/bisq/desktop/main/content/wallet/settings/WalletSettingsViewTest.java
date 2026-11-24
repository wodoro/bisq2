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

package bisq.desktop.main.content.wallet.settings;

import bisq.common.observable.Observable;
import bisq.desktop.ServiceProvider;
import bisq.desktop.common.Transitions;
import bisq.desktop.components.overlay.Overlay;
import bisq.desktop.testutil.JavaFxToolkitExtension;
import bisq.desktop.testutil.ViewSnapshots;
import bisq.i18n.Res;
import bisq.settings.SettingsService;
import bisq.wallet.WalletService;
import javafx.css.PseudoClass;
import javafx.event.Event;
import javafx.geometry.Bounds;
import javafx.scene.Node;
import javafx.scene.control.Labeled;
import javafx.scene.control.ScrollPane;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import javafx.stage.Stage;
import javafx.stage.Window;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.parallel.ResourceAccessMode;
import org.junit.jupiter.api.parallel.ResourceLock;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.testfx.util.WaitForAsyncUtils;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

// BU-29: ENTER and the layout of the settings tab with its two cards
@ExtendWith(JavaFxToolkitExtension.class)
@ResourceLock(value = "Transitions.settingsService", mode = ResourceAccessMode.READ_WRITE)
class WalletSettingsViewTest {
    // The tab area of a 1440x900 and of a 1024x730 window: without the left navigation, the top bar and the tabs
    private static final double[][] TAB_SIZES = {{1247, 730}, {831, 560}};
    private static final String SEED_PASSWORD = "Seed-Pa55!";
    private static final String CURRENT = "Wallet-Pa55!";
    private static final String NEW = "Wallet-Pa55!new";

    private WalletService walletService;
    private final Observable<Boolean> walletSynced = new Observable<>(true);
    private WalletSettingsController controller;
    private WalletSettingsView view;
    private WalletSettingsModel model;
    private Stage stage;

    @BeforeEach
    void setUp() {
        SettingsService settingsService = mock(SettingsService.class);
        when(settingsService.getUseAnimations()).thenReturn(new Observable<>(false));
        Transitions.setSettingsService(settingsService);
        Overlay.settingsService = settingsService;
        walletService = mock(WalletService.class);
        when(walletService.getSeedBackupVerified()).thenReturn(new Observable<>(false));
        when(walletService.getWalletSynced()).thenReturn(walletSynced);
        when(walletService.getSeedWords(any())).thenReturn(new CompletableFuture<>());
        when(walletService.changePassword(any(), any())).thenReturn(new CompletableFuture<>());
        ServiceProvider serviceProvider = mock(ServiceProvider.class);
        when(serviceProvider.getWalletService()).thenReturn(Optional.of(walletService));
        JavaFxToolkitExtension.runOnFxThread(() -> {
            controller = new WalletSettingsController(serviceProvider);
            view = (WalletSettingsView) controller.getView();
            model = controller.getModel();
        });
    }

    @AfterEach
    void tearDown() {
        JavaFxToolkitExtension.runOnFxThread(() -> List.copyOf(Window.getWindows()).forEach(Window::hide));
        Overlay.primaryStageOwner = null;
        Overlay.settingsService = null;
        Transitions.setSettingsService(null);
    }

    // One field per run: the running change disables the fields, and the focus then leaves the card
    @ParameterizedTest
    @ValueSource(strings = {"current", "new", "confirm"})
    void enterInAFieldOfThePasswordCardRunsOnlyTheChange(String field) {
        show(TAB_SIZES[0]);
        fillBothCards();

        pressEnter(switch (field) {
            case "current" -> view.currentPasswordInput();
            case "new" -> view.newPasswordInput();
            default -> view.confirmPasswordInput();
        });

        verify(walletService, times(1)).changePassword(CURRENT, NEW);
        verify(walletService, never()).getSeedWords(any());
    }

    @Test
    void enterInTheSeedPasswordFieldNeverRunsTheChange() {
        show(TAB_SIZES[0]);
        fillBothCards();

        pressEnter(view.seedPasswordInput());

        verify(walletService, times(1)).getSeedWords(SEED_PASSWORD);
        verify(walletService, never()).changePassword(any(), any());
    }

    @Test
    void enterOnTheChangeButtonRunsOnlyTheChange() {
        show(TAB_SIZES[0]);
        fillBothCards();

        pressEnter(view.changePasswordAction());

        verify(walletService, never()).getSeedWords(any());
        verify(walletService, times(1)).changePassword(CURRENT, NEW);
    }

    @Test
    void enterOnTheShowSeedWordsButtonRunsOnlyTheSeedWords() {
        show(TAB_SIZES[0]);
        fillBothCards();

        pressEnter(view.showSeedWordsAction());

        verify(walletService, times(1)).getSeedWords(SEED_PASSWORD);
        verify(walletService, never()).changePassword(any(), any());
    }

    // The focus is on no field and no button of a card, for example on the scroll pane after a click on the background
    @Test
    void enterOutsideTheFieldsAndButtonsRunsTheActionOfTheCardWithTheFocus() {
        show(TAB_SIZES[0]);
        fillBothCards();
        Node seedHeadline = headline(Res.get("wallet.settings.seedBackup.headline"));
        Node passwordHeadline = headline(Res.get("wallet.settings.password.headline"));

        pressEnter(seedHeadline);
        verify(walletService, times(1)).getSeedWords(SEED_PASSWORD);
        verify(walletService, never()).changePassword(any(), any());

        JavaFxToolkitExtension.runOnFxThread(() -> view.currentPasswordInput().requestFocus());
        fireEnter(passwordHeadline);
        verify(walletService, times(1)).changePassword(CURRENT, NEW);
        verify(walletService, times(1)).getSeedWords(any());
    }

    @Test
    void onlyTheButtonOfTheCardWithTheFocusIsTheDefaultButton() {
        show(TAB_SIZES[0]);
        assertThat(view.showSeedWordsAction().isDefaultButton()).isTrue();
        assertThat(view.changePasswordAction().isDefaultButton()).isFalse();

        JavaFxToolkitExtension.runOnFxThread(() -> view.newPasswordInput().requestFocus());
        assertThat(view.passwordCard().isFocusWithin()).isTrue();
        assertThat(view.changePasswordAction().isDefaultButton()).isTrue();
        assertThat(view.showSeedWordsAction().isDefaultButton()).isFalse();

        JavaFxToolkitExtension.runOnFxThread(() -> view.seedPasswordInput().requestFocus());
        assertThat(view.showSeedWordsAction().isDefaultButton()).isTrue();
        assertThat(view.changePasswordAction().isDefaultButton()).isFalse();
    }

    // The running change disables the fields. The focus stays in the card, and the seed card's button is no default
    // button meanwhile, so a second ENTER neither starts a second change nor shows the seed words.
    @Test
    void aSecondEnterWhileTheChangeRunsRunsNothing() throws Exception {
        show(TAB_SIZES[0]);
        fillBothCards();
        pressEnter(view.confirmPasswordInput());
        WaitForAsyncUtils.waitForFxEvents();

        assertThat(view.passwordCard().isFocusWithin()).isTrue();
        assertThat(view.showSeedWordsAction().isDefaultButton()).isFalse();
        Node focusOwner = view.getRoot().getScene().getFocusOwner();
        fireEnter(focusOwner);
        fireEnter(view.getRoot());

        verify(walletService, times(1)).changePassword(CURRENT, NEW);
        verify(walletService, never()).getSeedWords(any());
    }

    @Test
    void aRunningChangeShowsThatItRunsUntilItEnds() {
        show(TAB_SIZES[0]);
        assertThat(view.passwordChangeRunningInfo().isVisible()).isFalse();
        assertThat(view.passwordChangeRunningInfo().isManaged()).isFalse();

        JavaFxToolkitExtension.runOnFxThread(() -> model.getPasswordChangeRunning().set(true));
        assertThat(view.passwordChangeRunningInfo().isVisible()).isTrue();
        assertThat(view.passwordChangeRunningInfo().lookup(".progress-indicator")).isNotNull();
        assertThat(view.passwordChangeRunningInfo().lookupAll(".label"))
                .anyMatch(node -> Res.get("wallet.settings.password.running").equals(((Labeled) node).getText()));

        JavaFxToolkitExtension.runOnFxThread(() -> model.getPasswordChangeRunning().set(false));
        assertThat(view.passwordChangeRunningInfo().isVisible()).isFalse();
    }

    // As the checking page of the wallet view: the indicator runs only while it is shown
    @Test
    void theBusyIndicatorOfTheCardRunsOnlyWhileAChangeRunsAndTheViewIsShown() {
        ScrollPane scrollPane = show(TAB_SIZES[0]);
        assertThat(view.passwordChangeBusyAnimation().isRunning()).isFalse();

        JavaFxToolkitExtension.runOnFxThread(() -> model.getPasswordChangeRunning().set(true));
        assertThat(view.passwordChangeBusyAnimation().isRunning()).isTrue();
        JavaFxToolkitExtension.runOnFxThread(() -> model.getPasswordChangeRunning().set(false));
        assertThat(view.passwordChangeBusyAnimation().isRunning()).isFalse();

        JavaFxToolkitExtension.runOnFxThread(() -> model.getPasswordChangeRunning().set(true));
        JavaFxToolkitExtension.runOnFxThread(() -> scrollPane.setContent(null));
        assertThat(view.passwordChangeBusyAnimation().isRunning()).as("detached while running").isFalse();
    }

    // A change waits for the daemon's wallet lock, which a sync holds (password-protection.md, Change of the wallet
    // password, rule 7)
    @Test
    void whileTheWalletSyncsTheCardSaysWhyAndEnterRunsNothing() {
        walletSynced.set(false);
        show(TAB_SIZES[0]);
        fillBothCards();
        assertThat(view.passwordWaitForSyncLabel().isVisible()).isTrue();
        assertThat(view.passwordWaitForSyncLabel().getText()).isEqualTo(Res.get("wallet.settings.password.waitForSync"));
        assertThat(view.changePasswordAction().isDisable()).isTrue();

        pressEnter(view.confirmPasswordInput());
        verify(walletService, never()).changePassword(any(), any());

        JavaFxToolkitExtension.runOnFxThread(() -> walletSynced.set(true));
        assertThat(view.passwordWaitForSyncLabel().isVisible()).isFalse();
        assertThat(view.passwordWaitForSyncLabel().isManaged()).isFalse();
        assertThat(view.changePasswordAction().isDisable()).isFalse();
    }

    @Test
    void enterWithAnInvalidFormRunsNothing() {
        show(TAB_SIZES[0]);
        JavaFxToolkitExtension.runOnFxThread(() -> {
            model.getCurrentPassword().set(CURRENT);
            model.getNewPassword().set(NEW);
            model.getConfirmPassword().set(NEW + "x");
        });

        for (Node node : List.of(view.seedPasswordInput(), view.currentPasswordInput(), view.newPasswordInput(),
                view.confirmPasswordInput(), view.changePasswordAction())) {
            pressEnter(node);
        }

        verify(walletService, never()).getSeedWords(any());
        verify(walletService, never()).changePassword(any(), any());
    }

    @Test
    void theChangeButtonRendersDisabledUntilTheFormIsValid() {
        show(TAB_SIZES[0]);
        PseudoClass disabled = PseudoClass.getPseudoClass("disabled");

        assertThat(view.changePasswordAction().getPseudoClassStates()).contains(disabled);
        JavaFxToolkitExtension.runOnFxThread(() -> {
            model.getCurrentPassword().set(CURRENT);
            model.getNewPassword().set(NEW);
            model.getConfirmPassword().set(NEW);
        });
        assertThat(view.changePasswordAction().getPseudoClassStates()).doesNotContain(disabled);
        assertThat(view.changePasswordAction().getStyleClass()).doesNotContain("default-button");
    }

    // A warning about funds, so it does not end a longer paragraph in the muted color
    @Test
    void theWarningAboutOpenTradesIsAParagraphOfItsOwn() {
        show(TAB_SIZES[0]);

        assertThat(view.passwordCard().lookupAll(".bisq-text-6")).singleElement()
                .satisfies(node -> assertThat(((Labeled) node).getText()).contains("while a trade is open"));
        assertThat(Res.get("wallet.settings.password.intro")).doesNotContain("while a trade is open");
    }

    // The longest state of the card: the hint of a missing backup, a form hint and the text of an unknown outcome
    @Test
    void bothCardsFitTheTabWidthAndTheCardIsReachedByScrolling() {
        for (double[] size : TAB_SIZES) {
            ScrollPane scrollPane = show(size);
            JavaFxToolkitExtension.runOnFxThread(() -> {
                model.getCurrentPassword().set(CURRENT);
                model.getNewPassword().set(NEW);
                model.getConfirmPassword().set(NEW + "x");
                model.getPasswordChangeStatus().set(Res.get("wallet.settings.password.error.outcomeUnknown"));
                ViewSnapshots.layout(scrollPane.getScene());

                assertThat(view.getRoot().getWidth()).as("no horizontal overflow at %s", (int) size[0])
                        .isLessThanOrEqualTo(scrollPane.getViewportBounds().getWidth());
                for (Node node : visibleControls()) {
                    Bounds bounds = node.localToScene(node.getBoundsInLocal());
                    assertThat(bounds.getMaxX()).as("%s inside at %s", node, (int) size[0])
                            .isLessThanOrEqualTo(scrollPane.getScene().getWidth());
                    if (node instanceof Labeled labeled && labeled.getText() != null && !labeled.getText().isEmpty()) {
                        assertThat(ViewSnapshots.isShownInFull(labeled))
                                .as("%s not cut at %s", labeled.getText(), (int) size[0]).isTrue();
                    }
                }

                scrollPane.setVvalue(scrollPane.getVmax());
                ViewSnapshots.layout(scrollPane.getScene());
                assertThat(ViewSnapshots.isInside(view.passwordChangeStatusLabel(), scrollPane.getScene()))
                        .as("status reached at %s", (int) size[0]).isTrue();
                assertThat(ViewSnapshots.isInside(view.changePasswordAction(), scrollPane.getScene()))
                        .as("button reached at %s", (int) size[0]).isTrue();
                ViewSnapshots.writeIfRequested(scrollPane.getScene(), "wallet-settings-password-" + (int) size[0]);
            });
            JavaFxToolkitExtension.runOnFxThread(() -> stage.hide());
        }
    }

    private List<Node> visibleControls() {
        List<Node> controls = new ArrayList<>(view.getRoot().lookupAll(".label"));
        controls.addAll(view.getRoot().lookupAll(".button"));
        controls.addAll(List.of(view.seedPasswordInput(), view.currentPasswordInput(), view.newPasswordInput(),
                view.confirmPasswordInput()));
        return controls.stream().filter(Node::isVisible).filter(node -> node.getScene() != null).toList();
    }

    private void fillBothCards() {
        JavaFxToolkitExtension.runOnFxThread(() -> {
            model.getPassword().set(SEED_PASSWORD);
            model.getCurrentPassword().set(CURRENT);
            model.getNewPassword().set(NEW);
            model.getConfirmPassword().set(NEW);
        });
    }

    // The settings tab is shown in the scroll pane of the wallet view, which fits the width only
    private ScrollPane show(double[] size) {
        ScrollPane[] scrollPane = new ScrollPane[1];
        JavaFxToolkitExtension.runOnFxThread(() -> {
            scrollPane[0] = new ScrollPane(view.getRoot());
            scrollPane[0].setFitToWidth(true);
            stage = ViewSnapshots.show(scrollPane[0], "bisq-content-bg", size[0], size[1]);
            Overlay.primaryStageOwner = scrollPane[0];
        });
        return scrollPane[0];
    }

    private Node headline(String text) {
        return view.getRoot().lookupAll(".large-thin-headline").stream()
                .filter(node -> node instanceof Labeled labeled && text.equals(labeled.getText()))
                .findFirst()
                .orElseThrow();
    }

    private static void pressEnter(Node node) {
        JavaFxToolkitExtension.runOnFxThread(node::requestFocus);
        fireEnter(node);
    }

    // The event passes the dispatch chain of the scene, which runs the default button for an ENTER nobody consumed
    private static void fireEnter(Node node) {
        JavaFxToolkitExtension.runOnFxThread(() -> {
            Event.fireEvent(node, new KeyEvent(KeyEvent.KEY_PRESSED, "", "", KeyCode.ENTER, false, false, false, false));
            Event.fireEvent(node, new KeyEvent(KeyEvent.KEY_RELEASED, "", "", KeyCode.ENTER, false, false, false, false));
        });
    }
}

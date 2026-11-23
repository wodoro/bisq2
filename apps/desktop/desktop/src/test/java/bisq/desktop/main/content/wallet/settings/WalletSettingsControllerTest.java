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
import bisq.desktop.common.view.Navigation;
import bisq.desktop.components.overlay.Overlay;
import bisq.desktop.navigation.NavigationTarget;
import bisq.desktop.testutil.JavaFxToolkitExtension;
import bisq.i18n.Res;
import bisq.settings.SettingsService;
import bisq.wallet.WalletException;
import bisq.wallet.WalletService;
import javafx.scene.Scene;
import javafx.scene.control.Label;
import javafx.scene.layout.StackPane;
import javafx.stage.Stage;
import javafx.stage.Window;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.parallel.ResourceAccessMode;
import org.junit.jupiter.api.parallel.ResourceLock;
import org.testfx.util.WaitForAsyncUtils;

import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(JavaFxToolkitExtension.class)
@ResourceLock(value = "Transitions.settingsService", mode = ResourceAccessMode.READ_WRITE)
class WalletSettingsControllerTest {
    private static final String PASSWORD = "Wallet-Pa55!";

    private WalletService walletService;
    private Observable<Boolean> seedBackupVerified;
    private WalletSettingsController controller;
    private StackPane container;
    private Stage stage;

    @BeforeEach
    void setUp() throws Exception {
        SettingsService settingsService = mock(SettingsService.class);
        when(settingsService.getUseAnimations()).thenReturn(new Observable<>(false));
        Transitions.setSettingsService(settingsService);
        Overlay.settingsService = settingsService;
        walletService = mock(WalletService.class);
        seedBackupVerified = new Observable<>(false);
        when(walletService.getSeedBackupVerified()).thenReturn(seedBackupVerified);
        when(walletService.getWalletSynced()).thenReturn(new Observable<>(true));
        when(walletService.getSeedWords(any())).thenReturn(new CompletableFuture<>());
        ServiceProvider serviceProvider = mock(ServiceProvider.class);
        when(serviceProvider.getWalletService()).thenReturn(Optional.of(walletService));

        WaitForAsyncUtils.asyncFx(() -> {
            controller = new WalletSettingsController(serviceProvider);
            container = new StackPane(controller.getView().getRoot());
            Overlay.primaryStageOwner = container;
            stage = new Stage();
            stage.setScene(new Scene(container, 1000, 800));
            stage.show();
        }).get(10, TimeUnit.SECONDS);
        WaitForAsyncUtils.waitForFxEvents();
    }

    @AfterEach
    void tearDown() throws Exception {
        if (stage != null) {
            WaitForAsyncUtils.asyncFx(() -> {
                List.copyOf(Window.getWindows()).forEach(Window::hide);
                stage.close();
            }).get(10, TimeUnit.SECONDS);
            WaitForAsyncUtils.waitForFxEvents();
        }
        Overlay.primaryStageOwner = null;
        Overlay.settingsService = null;
        Transitions.setSettingsService(null);
    }

    @Test
    void theScreenFollowsWhetherABackupWasVerified() {
        assertThat(controller.getModel().getSeedBackupVerified().get()).isFalse();

        seedBackupVerified.set(true);
        WaitForAsyncUtils.waitForFxEvents();

        assertThat(controller.getModel().getSeedBackupVerified().get()).isTrue();
    }

    @Test
    void theSeedWordsNeedThePassword() {
        onFx(() -> controller.onShowSeedWords());

        assertThat(controller.getModel().getSeedBackupStep().get()).isEqualTo(WalletSettingsModel.SeedBackupStep.START);
        verify(walletService, never()).getSeedWords(any());
    }

    @Test
    void thePasswordShowsTheSeedWordsOfTheWallet() {
        onFx(() -> controller.getModel().getPassword().set(PASSWORD));

        onFx(() -> controller.onShowSeedWords());

        assertThat(controller.getModel().getSeedBackupStep().get()).isEqualTo(WalletSettingsModel.SeedBackupStep.SHOW_WORDS);
        verify(walletService).getSeedWords(PASSWORD);
    }

    @Test
    void cancellingTheBackupForgetsThePassword() {
        onFx(() -> controller.getModel().getPassword().set(PASSWORD));
        onFx(() -> controller.onShowSeedWords());

        onFx(() -> controller.onCancelSeedBackup());

        assertThat(controller.getModel().getSeedBackupStep().get()).isEqualTo(WalletSettingsModel.SeedBackupStep.START);
        assertThat(controller.getModel().getPassword().get()).isEmpty();
    }

    @Test
    void leavingTheScreenForgetsThePassword() {
        onFx(() -> controller.getModel().getPassword().set(PASSWORD));
        onFx(() -> controller.onShowSeedWords());

        onFx(() -> container.getChildren().clear());

        assertThat(controller.getModel().getPassword().get()).isEmpty();
        assertThat(controller.getModel().getSeedBackupStep().get()).isEqualTo(WalletSettingsModel.SeedBackupStep.START);
    }

    @Test
    void theVerifyStepFollowsTheSeedWords() {
        onFx(() -> controller.getModel().getPassword().set(PASSWORD));
        onFx(() -> controller.onShowSeedWords());

        onFx(() -> controller.onVerify());

        assertThat(controller.getModel().getSeedBackupStep().get()).isEqualTo(WalletSettingsModel.SeedBackupStep.VERIFY);
    }

    // The wizard steps find the owner of their error popup two levels above their own root. In the settings that is the
    // seed backup box; a wrong password must end in that popup, not in an exception on the UI thread.
    @Test
    void aWrongPasswordShowsTheLoadErrorPopup() {
        when(walletService.getSeedWords(any())).thenReturn(CompletableFuture.failedFuture(
                new WalletException(WalletException.Reason.WRONG_PASSWORD, "denied", Optional.empty(), null)));
        onFx(() -> controller.getModel().getPassword().set("wrong"));
        int windowsBefore = Window.getWindows().size();

        onFx(() -> controller.onShowSeedWords());

        assertThat(Window.getWindows()).hasSize(windowsBefore + 1);
        assertThat(popupMessages()).contains(Res.get("wallet.backupSeeds.error.wrongPassword"));
    }

    // The popups are windows of their own; their message is a label with the overlay message style
    private static List<String> popupMessages() {
        try {
            return WaitForAsyncUtils.asyncFx(() -> Window.getWindows().stream()
                    .map(Window::getScene)
                    .filter(Objects::nonNull)
                    .flatMap(scene -> scene.getRoot().lookupAll(".overlay-message").stream())
                    .filter(Label.class::isInstance)
                    .map(node -> ((Label) node).getText())
                    .toList()).get(10, TimeUnit.SECONDS);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    // The verify step hands the end of the flow back to the settings, which forget the password before they navigate
    @Test
    @ResourceLock(value = "Navigation", mode = ResourceAccessMode.READ_WRITE)
    void aVerifiedBackupResetsTheFlowAndGoesToTheWallet() {
        onFx(() -> controller.getModel().getPassword().set(PASSWORD));
        onFx(() -> controller.onShowSeedWords());
        onFx(() -> controller.onVerify());
        Navigation.getCurrentNavigationTarget().set(null);

        onFx(() -> controller.onSeedBackupVerified(NavigationTarget.WALLET));

        WalletSettingsModel model = controller.getModel();
        assertThat(model.getSeedBackupStep().get()).isEqualTo(WalletSettingsModel.SeedBackupStep.START);
        assertThat(model.getPassword().get()).isEmpty();
        assertThat(model.getVerifyButtonVisible().get()).isFalse();
        assertThat(Navigation.getCurrentNavigationTarget().get()).isEqualTo(NavigationTarget.WALLET);
    }

    // The verify step of the wizard ends with "you can start using the wallet", which does not fit an existing wallet
    @Test
    void theVerifyStepOfTheSettingsSpeaksOfTheBackupOfAnExistingWallet() {
        onFx(() -> controller.getModel().getPassword().set(PASSWORD));
        onFx(() -> controller.onShowSeedWords());

        onFx(() -> controller.onVerify());

        String expected = Res.get("wallet.settings.seedBackup.success.description");
        assertThat(controller.getView().getRoot().lookupAll(".label").stream()
                .filter(Label.class::isInstance)
                .map(node -> ((Label) node).getText()))
                .contains(expected)
                .doesNotContain(Res.get("wallet.verifySeeds.success.description"));
    }

    private static void onFx(Runnable task) {
        JavaFxToolkitExtension.runOnFxThread(task);
    }
}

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

package bisq.desktop.main.content.wallet.receive;

import bisq.common.mu_sig.MusigdOutcome;
import bisq.common.mu_sig.MusigdReason;
import bisq.common.observable.Observable;
import bisq.desktop.ServiceProvider;
import bisq.desktop.common.Transitions;
import bisq.desktop.common.view.Controller;
import bisq.desktop.main.content.wallet.receive.address.WalletReceiveAddressController;
import bisq.desktop.navigation.NavigationTarget;
import bisq.desktop.testutil.JavaFxToolkitExtension;
import bisq.settings.SettingsService;
import bisq.wallet.WalletException;
import bisq.wallet.WalletService;
import bisq.wallet.receive_address.ReceiveAddressEntry;
import javafx.scene.Scene;
import javafx.scene.layout.StackPane;
import javafx.stage.Stage;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.parallel.ResourceAccessMode;
import org.junit.jupiter.api.parallel.ResourceLock;

import java.util.Optional;
import java.util.concurrent.CompletableFuture;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

// wallet-state.md, Receive address while the wallet recovers, rule 5
@ExtendWith(JavaFxToolkitExtension.class)
@ResourceLock(value = "Transitions.settingsService", mode = ResourceAccessMode.READ_WRITE)
class WalletReceiveWizardControllerTest {
    private final CompletableFuture<ReceiveAddressEntry> address = new CompletableFuture<>();
    private WalletReceiveWizardController controller;
    private Stage stage;

    @BeforeEach
    void setUp() {
        SettingsService settingsService = mock(SettingsService.class);
        when(settingsService.getUseAnimations()).thenReturn(new Observable<>(false));
        Transitions.setSettingsService(settingsService);
        WalletService walletService = mock(WalletService.class);
        when(walletService.getUnusedAddressWhileRecovering(any())).thenReturn(address);
        ServiceProvider serviceProvider = mock(ServiceProvider.class);
        when(serviceProvider.getWalletService()).thenReturn(Optional.of(walletService));
        onFx(() -> {
            controller = new WalletReceiveWizardController(serviceProvider);
            // The address screen asks for its address once it is shown
            Controller addressScreen = controller.createController(NavigationTarget.WALLET_RECEIVE_ADDRESS).orElseThrow();
            stage = new Stage();
            stage.setScene(new Scene(new StackPane(
                    ((WalletReceiveAddressController) addressScreen).getView().getRoot())));
            stage.show();
        });
    }

    @AfterEach
    void tearDown() {
        onFx(() -> stage.close());
        Transitions.setSettingsService(null);
    }

    // The button which leads to the QR code does nothing without an address, so it does not look active
    @Test
    void theQrCodeStepIsReachedOnlyWithAnAddress() {
        onFx(() -> assertThat(controller.getModel().getNextButtonDisabled().get()).isTrue());

        onFx(() -> address.complete(new ReceiveAddressEntry(
                "bcrt1p8wpt9v4frpf3tkn0srd97pksgsxc5hs52lafxwru9kgeephvs7rqjeprhg")));

        onFx(() -> assertThat(controller.getModel().getNextButtonDisabled().get()).isFalse());
    }

    // A refusal ends the request without an address, so the QR code step stays closed
    @Test
    void theQrCodeStepStaysClosedAfterARefusal() {
        onFx(() -> address.completeExceptionally(new WalletException(WalletException.Reason.DAEMON_ERROR,
                "GetUnusedAddress failed", Optional.of("start musigd with --wallet-peer"), null, Optional.empty(),
                Optional.of(MusigdOutcome.NOT_APPLIED_PERMANENT), Optional.of(MusigdReason.ILLEGAL_STATE))));

        onFx(() -> assertThat(controller.getModel().getNextButtonDisabled().get()).isTrue());
    }

    // On the QR code step the button closes the wizard
    @Test
    void theCloseButtonOfTheQrCodeStepIsNeverDisabled() {
        onFx(() -> controller.getModel().getCurrentIndex().set(1));

        onFx(() -> assertThat(controller.getModel().getNextButtonDisabled().get()).isFalse());
    }

    private static void onFx(Runnable task) {
        JavaFxToolkitExtension.runOnFxThread(task);
    }
}

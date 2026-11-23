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

import bisq.common.observable.Pin;
import bisq.desktop.ServiceProvider;
import bisq.desktop.common.observable.FxBindings;
import bisq.desktop.common.threading.UIThread;
import bisq.desktop.common.view.Controller;
import bisq.desktop.common.view.Navigation;
import bisq.desktop.components.overlay.Popup;
import bisq.desktop.main.content.wallet.WalletPasswordChangeErrors;
import bisq.desktop.main.content.wallet.setup_wallet_wizard.backup.SetupWalletWizardBackupController;
import bisq.desktop.main.content.wallet.setup_wallet_wizard.verify.SetupWalletWizardVerifyController;
import bisq.desktop.navigation.NavigationTarget;
import bisq.i18n.Res;
import bisq.wallet.WalletService;
import com.google.common.annotations.VisibleForTesting;
import javafx.beans.value.ChangeListener;
import lombok.Getter;
import lombok.extern.slf4j.Slf4j;

import java.util.Optional;
import java.util.concurrent.CompletableFuture;

// The setup wizard is offered only while no wallet exists. This is the path to back up the seed words later: the
// password, then the words and the verify step of the wizard. A verified backup is recorded by the verify step.
// The second card changes the wallet password (password-protection.md, Change of the wallet password). The wallet
// view shows the settings only in the state OPEN.
@Slf4j
public class WalletSettingsController implements Controller {
    @Getter
    private final WalletSettingsView view;
    @Getter
    private final WalletSettingsModel model;
    private final WalletService walletService;
    private final SetupWalletWizardBackupController backupController;
    private final SetupWalletWizardVerifyController verifyController;
    private Pin seedBackupVerifiedPin, walletSyncedPin;
    private boolean activated;
    // A result which arrives while the screen is not shown leaves the model alone, so the next activation reads
    // from this whether a change still runs
    private Optional<CompletableFuture<Void>> runningPasswordChange = Optional.empty();
    // The status of a failed change answers the form as it was sent, so an edit of the form removes it
    private final ChangeListener<String> clearStatusOnEdit = (observable, oldValue, newValue) ->
            clearPasswordChangeStatus();

    public WalletSettingsController(ServiceProvider serviceProvider) {
        walletService = serviceProvider.getWalletService().orElseThrow();
        model = new WalletSettingsModel();

        backupController = new SetupWalletWizardBackupController(serviceProvider,
                visible -> model.getVerifyButtonVisible().set(visible),
                this::resetSeedBackup,
                () -> model.getPassword().get());
        verifyController = new SetupWalletWizardVerifyController(serviceProvider,
                visible -> {
                },
                this::onSeedBackupVerified,
                this::onShowSeedWords,
                () -> model.getPassword().get(),
                "wallet.settings.seedBackup.success.description");
        view = new WalletSettingsView(model, this, backupController.getView().getRoot(),
                verifyController.getView().getRoot());
    }

    @Override
    public void onActivate() {
        activated = true;
        seedBackupVerifiedPin = FxBindings.bind(model.getSeedBackupVerified()).to(walletService.getSeedBackupVerified());
        walletSyncedPin = FxBindings.bind(model.getWalletSynced()).to(walletService.getWalletSynced());
        resetSeedBackup();
        model.getPasswordChangeRunning().set(runningPasswordChange.isPresent());
        model.getCurrentPassword().addListener(clearStatusOnEdit);
        model.getNewPassword().addListener(clearStatusOnEdit);
        model.getConfirmPassword().addListener(clearStatusOnEdit);
    }

    // The model drops the password once the screen was left. A Java String cannot be wiped, so this removes the
    // reference only.
    @Override
    public void onDeactivate() {
        activated = false;
        seedBackupVerifiedPin.unbind();
        walletSyncedPin.unbind();
        model.getCurrentPassword().removeListener(clearStatusOnEdit);
        model.getNewPassword().removeListener(clearStatusOnEdit);
        model.getConfirmPassword().removeListener(clearStatusOnEdit);
        resetSeedBackup();
        model.clearPasswordFields();
        model.getPasswordChangeStatus().set("");
    }

    void onChangePassword() {
        if (!model.getPasswordChangeAllowed().get()) {
            return;
        }
        model.getPasswordChangeStatus().set("");
        model.getPasswordChangeRunning().set(true);
        CompletableFuture<Void> change = walletService.changePassword(model.getCurrentPassword().get(),
                model.getNewPassword().get());
        runningPasswordChange = Optional.of(change);
        change.whenComplete((result, throwable) -> UIThread.run(() -> handlePasswordChangeResult(throwable)));
    }

    // The user may have left the screen while the daemon worked. The result then reaches the user as a popup, and
    // the model, which onDeactivate cleared, is not touched.
    private void handlePasswordChangeResult(Throwable throwable) {
        runningPasswordChange = Optional.empty();
        if (!activated) {
            if (throwable == null) {
                new Popup().feedback(Res.get("wallet.settings.password.success")).show();
            } else {
                new Popup().warning(WalletPasswordChangeErrors.toMessage(throwable)).show();
            }
            return;
        }

        model.getPasswordChangeRunning().set(false);
        if (throwable == null) {
            model.clearPasswordFields();
            new Popup().feedback(Res.get("wallet.settings.password.success")).owner(view.getRoot()).show();
            return;
        }
        String message = WalletPasswordChangeErrors.toMessage(throwable);
        boolean wrongPassword = WalletPasswordChangeErrors.isWrongPassword(throwable);
        if (wrongPassword) {
            model.getCurrentPassword().set("");
        } else {
            model.clearPasswordFields();
        }
        // After the fields, whose change clears the status
        model.getPasswordChangeStatus().set(message);
        if (!wrongPassword && WalletPasswordChangeErrors.isOutcomeUnknown(throwable)) {
            new Popup().warning(message).owner(view.getRoot()).show();
        }
    }

    private void clearPasswordChangeStatus() {
        model.getPasswordChangeStatus().set("");
    }

    void onShowSeedWords() {
        if (model.getPassword().get() == null || model.getPassword().get().isEmpty()) {
            return;
        }
        model.getVerifyButtonVisible().set(false);
        model.getSeedBackupStep().set(WalletSettingsModel.SeedBackupStep.SHOW_WORDS);
    }

    void onVerify() {
        model.getSeedBackupStep().set(WalletSettingsModel.SeedBackupStep.VERIFY);
    }

    void onCancelSeedBackup() {
        resetSeedBackup();
    }

    @VisibleForTesting
    void onSeedBackupVerified(NavigationTarget navigationTarget) {
        resetSeedBackup();
        Navigation.navigateTo(navigationTarget);
    }

    private void resetSeedBackup() {
        model.getSeedBackupStep().set(WalletSettingsModel.SeedBackupStep.START);
        model.getVerifyButtonVisible().set(false);
        model.getPassword().set("");
    }
}

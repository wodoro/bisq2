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
import bisq.desktop.common.view.Controller;
import bisq.desktop.common.view.Navigation;
import bisq.desktop.main.content.wallet.setup_wallet_wizard.backup.SetupWalletWizardBackupController;
import bisq.desktop.main.content.wallet.setup_wallet_wizard.verify.SetupWalletWizardVerifyController;
import bisq.desktop.navigation.NavigationTarget;
import bisq.wallet.WalletService;
import com.google.common.annotations.VisibleForTesting;
import lombok.Getter;
import lombok.extern.slf4j.Slf4j;

// The setup wizard is offered only while no wallet exists. This is the path to back up the seed words later: the
// password, then the words and the verify step of the wizard. A verified backup is recorded by the verify step.
@Slf4j
public class WalletSettingsController implements Controller {
    @Getter
    private final WalletSettingsView view;
    @Getter
    private final WalletSettingsModel model;
    private final WalletService walletService;
    private final SetupWalletWizardBackupController backupController;
    private final SetupWalletWizardVerifyController verifyController;
    private Pin seedBackupVerifiedPin;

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
        seedBackupVerifiedPin = FxBindings.bind(model.getSeedBackupVerified()).to(walletService.getSeedBackupVerified());
        resetSeedBackup();
    }

    // The model drops the password once the screen was left. A Java String cannot be wiped, so this removes the
    // reference only.
    @Override
    public void onDeactivate() {
        seedBackupVerifiedPin.unbind();
        resetSeedBackup();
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

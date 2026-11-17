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

package bisq.desktop.main.content.wallet.setup_wallet_wizard.backup;

import bisq.desktop.ServiceProvider;
import bisq.desktop.common.threading.UIThread;
import bisq.desktop.common.view.Controller;
import bisq.desktop.components.overlay.Popup;
import bisq.desktop.main.content.wallet.WalletSeedWordsErrors;
import bisq.desktop.main.content.wallet.setup_wallet_wizard.SeedState;
import bisq.desktop.main.content.wallet.setup_wallet_wizard.SeedWords;
import bisq.wallet.WalletService;
import com.google.common.annotations.VisibleForTesting;
import javafx.scene.layout.Region;
import lombok.Getter;
import lombok.extern.slf4j.Slf4j;

import java.util.function.Consumer;
import java.util.function.Supplier;


@Slf4j
public class SetupWalletWizardBackupController implements Controller {
    private final SetupWalletWizardBackupModel model;
    @Getter
    private final SetupWalletWizardBackupView view;
    private final Runnable onBackHandler;
    private final Supplier<String> walletPassword;
    private final WalletService walletService;
    private boolean activated;

    public SetupWalletWizardBackupController(ServiceProvider serviceProvider,
                                             Consumer<Boolean> navigationButtonsVisibleHandler,
                                             Runnable onBackHandler,
                                             Supplier<String> walletPassword) {
        this.onBackHandler = onBackHandler;
        this.walletPassword = walletPassword;
        model = new SetupWalletWizardBackupModel();
        view = new SetupWalletWizardBackupView(model, this, navigationButtonsVisibleHandler);

        walletService = serviceProvider.getWalletService().orElseThrow();
    }

    @Override
    public void onActivate() {
        activated = true;
        loadSeedWordsAsync(walletService);
    }

    // The words are loaded again at each activation, so they do not stay in memory after the step was left
    @Override
    public void onDeactivate() {
        activated = false;
        model.getSeedWords().clear();
    }

    public void onRetrySeed() {
        loadSeedWordsAsync(walletService);
    }

    private void loadSeedWordsAsync(WalletService walletService) {
        model.getSeedState().set(SeedState.LOADING);
        walletService.getSeedWords(walletPassword.get())
                .thenAccept(seedWords -> {
                    SeedWords.requireValidCount(seedWords);
                    UIThread.run(() -> {
                        // A late answer after the step was left must not bring the words back
                        if (!activated) {
                            return;
                        }
                        model.getSeedWords().setAll(seedWords);
                        model.getSeedState().set(SeedState.SUCCESS);
                    });
                })
                .exceptionally(ex -> {
                    Throwable cause = ex.getCause() != null ? ex.getCause() : ex;

                    log.error("Failed to load seed words", cause);
                    UIThread.run(() -> {
                        model.getSeedState().set(SeedState.ERROR);
                        if (!activated) {
                            return;
                        }
                        new Popup().warning(WalletSeedWordsErrors.toLoadFailureMessage(cause))
                                .owner(getPopupOwner())
                                .onAction(onBackHandler)
                                .onClose(onBackHandler)
                                .show();
                    });

                    return null;
                });
    }

    @VisibleForTesting
    SetupWalletWizardBackupModel getModel() {
        return model;
    }

    private Region getPopupOwner() {
        return (Region) view.getRoot().getParent().getParent();
    }
}
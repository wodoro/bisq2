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
 * FITNESS FOR A PARTICULAR PURPOSE. See the GNU Affero General Public License
 * for more details.
 *
 * You should have received a copy of the GNU Affero General Public License
 * along with Bisq. If not, see <http://www.gnu.org/licenses/>.
 */

package bisq.desktop.main.content.wallet.setup_wallet_wizard.protect;

import bisq.desktop_ui_harness_app.AbstractDesktopAutomationViewBinder;

public final class SetupWalletWizardProtectAutomationBinder extends AbstractDesktopAutomationViewBinder<SetupWalletWizardProtectView> {
    @Override
    public Class<SetupWalletWizardProtectView> viewType() {
        return SetupWalletWizardProtectView.class;
    }

    @Override
    public void bind(SetupWalletWizardProtectView view) {
        scope(view.getRoot(), "setup-wallet-protect");
        id(view.passwordInput(), "password");
        id(view.confirmPasswordInput(), "confirm-password");
        id(view.confirmSkipAction(), "confirm-skip");
        id(view.cancelSkipAction(), "cancel-skip");
    }
}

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

import bisq.desktop_ui_harness_app.AbstractDesktopAutomationViewBinder;

// A selector is scope/id and neither may hold '/', so the settings tab has a scope of its own
public final class WalletSettingsAutomationBinder extends AbstractDesktopAutomationViewBinder<WalletSettingsView> {
    @Override
    public Class<WalletSettingsView> viewType() {
        return WalletSettingsView.class;
    }

    @Override
    public void bind(WalletSettingsView view) {
        scope(view.getRoot(), "wallet-settings");
        id(view.currentPasswordInput(), "password-current");
        id(view.newPasswordInput(), "password-new");
        id(view.confirmPasswordInput(), "password-confirm");
        id(view.changePasswordAction(), "password-change");
        id(view.passwordChangeStatusLabel(), "password-status");
        id(view.passwordFormHintLabel(), "password-form-hint");
        id(view.passwordChangeRunningInfo(), "password-running");
    }
}

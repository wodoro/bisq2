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

import bisq.desktop_ui_harness_app.DesktopAutomationBinderTestSupport;
import javafx.scene.layout.VBox;
import org.junit.jupiter.api.Test;

import static org.mockito.Mockito.mock;

class WalletSettingsAutomationBinderTest extends DesktopAutomationBinderTestSupport {
    @Test
    void bindsTheFieldsTheButtonAndTheTextsOfThePasswordCard() {
        WalletSettingsView view = new WalletSettingsView(new WalletSettingsModel(),
                mock(WalletSettingsController.class), new VBox(), new VBox());

        assertNoScope(view.getRoot());

        new WalletSettingsAutomationBinder().bind(view);

        assertScope(view.getRoot(), "wallet-settings");
        assertId(view.currentPasswordInput(), "password-current");
        assertId(view.newPasswordInput(), "password-new");
        assertId(view.confirmPasswordInput(), "password-confirm");
        assertId(view.changePasswordAction(), "password-change");
        assertId(view.passwordChangeStatusLabel(), "password-status");
        assertId(view.passwordFormHintLabel(), "password-form-hint");
        assertId(view.passwordChangeRunningInfo(), "password-running");
    }
}

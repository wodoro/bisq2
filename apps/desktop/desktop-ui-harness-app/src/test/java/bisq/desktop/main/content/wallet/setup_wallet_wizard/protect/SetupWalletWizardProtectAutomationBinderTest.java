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

import bisq.desktop_ui_harness_app.DesktopAutomationBinderTestSupport;
import org.junit.jupiter.api.Test;

import static org.mockito.Mockito.mock;

class SetupWalletWizardProtectAutomationBinderTest extends DesktopAutomationBinderTestSupport {
    @Test
    void bindsTheInnerTextInputOfEachPasswordField() {
        SetupWalletWizardProtectView view = new SetupWalletWizardProtectView(new SetupWalletWizardProtectModel(),
                mock(SetupWalletWizardProtectController.class));

        assertNoScope(view.getRoot());
        assertNoId(view.passwordInput());

        new SetupWalletWizardProtectAutomationBinder().bind(view);

        assertScope(view.getRoot(), "setup-wallet-protect");
        assertId(view.passwordInput(), "password");
        assertId(view.confirmPasswordInput(), "confirm-password");
        assertId(view.confirmSkipAction(), "confirm-skip");
        assertId(view.cancelSkipAction(), "cancel-skip");
    }
}

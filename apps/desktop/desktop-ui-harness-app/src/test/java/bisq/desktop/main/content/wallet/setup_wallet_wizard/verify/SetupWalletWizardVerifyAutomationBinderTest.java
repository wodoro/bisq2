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

package bisq.desktop.main.content.wallet.setup_wallet_wizard.verify;

import bisq.desktop_ui_harness_app.DesktopAutomationBinderTestSupport;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class SetupWalletWizardVerifyAutomationBinderTest extends DesktopAutomationBinderTestSupport {
    @Test
    void numbersTheAnswerButtonsFromOne() {
        SetupWalletWizardVerifyView view = new SetupWalletWizardVerifyView(new SetupWalletWizardVerifyModel(),
                mock(SetupWalletWizardVerifyController.class),
                "wallet.verifySeeds.success.description");

        assertNoScope(view.getRoot());

        new SetupWalletWizardVerifyAutomationBinder().bind(view);

        assertScope(view.getRoot(), "setup-wallet-verify");
        assertThat(view.answerActions()).hasSize(3);
        for (int i = 0; i < view.answerActions().size(); i++) {
            assertId(view.answerActions().get(i), "answer-" + (i + 1));
        }
        assertId(view.wrongWordGoBackAction(), "wrong-word-back");
        assertId(view.successNextAction(), "success-next");
    }
}

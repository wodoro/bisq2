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

import bisq.desktop_ui_harness_app.AbstractDesktopAutomationViewBinder;
import javafx.scene.Node;

import java.util.List;

public final class SetupWalletWizardVerifyAutomationBinder extends AbstractDesktopAutomationViewBinder<SetupWalletWizardVerifyView> {
    @Override
    public Class<SetupWalletWizardVerifyView> viewType() {
        return SetupWalletWizardVerifyView.class;
    }

    @Override
    public void bind(SetupWalletWizardVerifyView view) {
        scope(view.getRoot(), "setup-wallet-verify");
        List<Node> answerActions = view.answerActions();
        for (int i = 0; i < answerActions.size(); i++) {
            id(answerActions.get(i), "answer-" + (i + 1));
        }
        id(view.wrongWordGoBackAction(), "wrong-word-back");
        id(view.successNextAction(), "success-next");
    }
}

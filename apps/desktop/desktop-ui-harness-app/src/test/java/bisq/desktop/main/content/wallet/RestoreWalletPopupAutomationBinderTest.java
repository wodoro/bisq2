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

package bisq.desktop.main.content.wallet;

import bisq.desktop.components.controls.MaterialPasswordField;
import bisq.desktop.components.controls.MaterialTextArea;
import bisq.desktop_ui_harness_app.DesktopAutomationBinderTestSupport;
import bisq.i18n.Res;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.layout.HBox;
import javafx.scene.layout.VBox;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class RestoreWalletPopupAutomationBinderTest extends DesktopAutomationBinderTestSupport {
    @Test
    void bindsTheInnerInputsAndTheButtonsOfTheRestoreForm() {
        PopupLayout popup = new PopupLayout(Res.get("wallet.restore.headline"));

        assertThat(new RestoreWalletPopupAutomationBinder().tryBind(popup.root)).isTrue();

        assertScope(popup.root, "restore-wallet");
        assertId(popup.seedWords.getTextInputControl(), "seed-words");
        assertId(popup.password.getTextInputControl(), "password");
        assertId(popup.confirmPassword.getTextInputControl(), "confirm-password");
        assertId(popup.restoreButton, "restore");
        assertId(popup.cancelButton, "cancel");
    }

    @Test
    void ignoresAWindowWithoutADefaultButton() {
        PopupLayout popup = new PopupLayout(Res.get("wallet.restore.headline"));
        popup.restoreButton.setDefaultButton(false);

        assertThat(new RestoreWalletPopupAutomationBinder().tryBind(popup.root)).isFalse();

        assertNoScope(popup.root);
        assertNoId(popup.password.getTextInputControl());
    }

    @Test
    void ignoresAFormWithOnePasswordField() {
        VBox form = new VBox(new MaterialTextArea("words"), new MaterialPasswordField("password"));
        Button restoreButton = new Button(Res.get("wallet.restore.button"));
        restoreButton.setDefaultButton(true);
        VBox root = new VBox(new Label(Res.get("wallet.restore.headline")), form, new HBox(restoreButton));

        assertThat(new RestoreWalletPopupAutomationBinder().tryBind(root)).isFalse();

        assertNoScope(root);
    }

    // The layout of RestoreWalletPopup inside an Overlay: headline, form, then the overlay's buttons
    private static final class PopupLayout {
        private final MaterialTextArea seedWords = new MaterialTextArea("words");
        private final MaterialPasswordField password = new MaterialPasswordField("password");
        private final MaterialPasswordField confirmPassword = new MaterialPasswordField("confirm");
        private final Button restoreButton = new Button(Res.get("wallet.restore.button"));
        private final Button cancelButton = new Button(Res.get("action.cancel"));
        private final VBox root;

        private PopupLayout(String headline) {
            restoreButton.setDefaultButton(true);
            VBox form = new VBox(new Label("info"), seedWords, password, confirmPassword, new Label(), new Label());
            root = new VBox(new HBox(new Label(headline)), form, new HBox(cancelButton, restoreButton));
        }
    }
}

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
package bisq.desktop.main.content.wallet;

import bisq.desktop.common.threading.UIThread;
import bisq.desktop.components.controls.MaterialPasswordField;
import bisq.desktop.components.controls.MaterialTextArea;
import bisq.desktop.components.overlay.Popup;
import bisq.i18n.Res;
import bisq.wallet.WalletService;
import javafx.scene.Node;
import javafx.scene.Scene;
import javafx.scene.control.Label;
import javafx.scene.control.TextInputControl;
import javafx.scene.input.KeyCode;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;

import javax.annotation.Nullable;

/**
 * The form which restores the wallet from its seed words (BI-13, BU-05). It stays open on an error, so the user does not
 * type the words again, and clears its fields when it closes. {@link RestoreWalletFlow} decides; this class draws.
 * <p>
 * ENTER in a password field starts the restore. ENTER never closes the form, as that would drop the typed words.
 */
public final class RestoreWalletPopup {
    private final MaterialTextArea seedWordsArea;
    private final MaterialPasswordField passwordField;
    private final MaterialPasswordField confirmPasswordField;
    private final Label errorLabel;
    private final Label progressLabel;
    private final VBox content;
    private final RestorePopup popup;
    private final RestoreWalletFlow flow;

    public RestoreWalletPopup(WalletService walletService, Runnable onRestored) {
        seedWordsArea = new MaterialTextArea(Res.get("wallet.restore.seedWords"),
                Res.get("wallet.restore.seedWords.prompt"));
        passwordField = new MaterialPasswordField(Res.get("wallet.protectWallet.password.setPassword"),
                Res.get("wallet.protectWallet.password.setPassword.placeholder"));
        confirmPasswordField = new MaterialPasswordField(Res.get("wallet.protectWallet.password.confirmPassword"),
                Res.get("wallet.protectWallet.password.confirmPassword.placeholder"));
        Label infoLabel = new Label(Res.get("wallet.restore.info"));
        infoLabel.setWrapText(true);
        errorLabel = new Label();
        errorLabel.setWrapText(true);
        errorLabel.getStyleClass().add("material-text-field-error");
        progressLabel = new Label(Res.get("wallet.restore.inProgress"));
        progressLabel.setWrapText(true);
        progressLabel.setVisible(false);
        progressLabel.setManaged(false);
        // The UI harness recognizes this form by its direct children: one text area and two password fields
        content = new VBox(10, infoLabel, seedWordsArea, passwordField, confirmPasswordField, progressLabel,
                errorLabel);
        content.setMaxWidth(600);
        // An error is about the input the user saw; editing it makes the text stale
        seedWordsArea.textProperty().addListener((observable, oldValue, newValue) -> errorLabel.setText(""));
        passwordField.textProperty().addListener((observable, oldValue, newValue) -> errorLabel.setText(""));
        confirmPasswordField.textProperty().addListener((observable, oldValue, newValue) -> errorLabel.setText(""));

        popup = new RestorePopup();
        flow = new RestoreWalletFlow(input -> walletService.restoreWallet(input.seedWords(), input.password()),
                UIThread::run,
                onRestored,
                new RestoreWalletFlow.Form() {
                    @Override
                    public void showError(String text) {
                        errorLabel.setText(text);
                    }

                    @Override
                    public void setBusy(boolean busy) {
                        setInputLocked(busy);
                    }

                    @Override
                    public void clearInput() {
                        RestoreWalletPopup.this.clearInput();
                    }

                    @Override
                    public void hide() {
                        popup.hide();
                    }

                    @Override
                    public void showWarning(String text) {
                        new Popup().warning(text).show();
                    }

                    @Override
                    public void showInformation(String text) {
                        new Popup().information(text).show();
                    }
                });
        // The UI harness binds "restore" to the default button of this window (the action button) and "cancel" to
        // the other button in the same row (the close button); a third button in that row needs a binder change
        popup.headline(Res.get("wallet.restore.headline"))
                .content(content)
                .actionButtonText(Res.get("wallet.restore.button"))
                .doCloseOnAction(false)
                .onAction(this::onRestore)
                .closeButtonText(Res.get("action.cancel"))
                .onClose(flow::onClosed);
    }

    public void show(@Nullable Region owner) {
        if (owner != null) {
            popup.owner(owner);
        }
        flow.onOpened();
        popup.show();
        seedWordsArea.requestFocus();
    }

    VBox content() {
        return content;
    }

    // Only the text input of a password field: ENTER on its reveal button keeps the button's action
    private boolean isInPasswordField(@Nullable Object target) {
        if (!(target instanceof TextInputControl)) {
            return false;
        }
        for (Object node = target; node instanceof Node current; node = current.getParent()) {
            if (current == passwordField || current == confirmPasswordField) {
                return true;
            }
        }
        return false;
    }

    private void onRestore() {
        flow.start(seedWordsArea.getText(), passwordField.getText(), confirmPasswordField.getText());
    }

    private void setInputLocked(boolean locked) {
        seedWordsArea.setDisable(locked);
        passwordField.setDisable(locked);
        confirmPasswordField.setDisable(locked);
        popup.setActionDisabled(locked);
        progressLabel.setVisible(locked);
        progressLabel.setManaged(locked);
        if (!locked) {
            // After an error the user corrects the input; the disabled field lost the focus. The re-enabled area
            // selects all words when it gets the focus, so the next key would replace them. On the next frame the
            // caret goes to the end, which drops the selection.
            seedWordsArea.requestFocus();
            UIThread.runOnNextRenderFrame(() -> {
                TextInputControl input = seedWordsArea.getTextInputControl();
                input.positionCaret(input.getLength());
            });
        }
    }

    private void clearInput() {
        seedWordsArea.setText("");
        passwordField.setText("");
        confirmPasswordField.setText("");
        errorLabel.setText("");
    }

    private final class RestorePopup extends Popup {
        @Override
        protected void setupKeyHandler(Scene scene) {
            scene.setOnKeyPressed(e -> {
                if (e.getCode() == KeyCode.ESCAPE) {
                    e.consume();
                    doClose();
                } else if (e.getCode() == KeyCode.ENTER && isInPasswordField(e.getTarget())) {
                    e.consume();
                    onRestore();
                }
            });
        }

        private void setActionDisabled(boolean disabled) {
            if (actionButton != null) {
                actionButton.setDisable(disabled);
            }
        }
    }
}

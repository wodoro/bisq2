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

package bisq.desktop.main.content.authorized_role;

import bisq.desktop.components.overlay.Popup;
import bisq.i18n.Res;
import javafx.event.ActionEvent;
import javafx.event.EventHandler;
import javafx.scene.Scene;
import javafx.scene.control.Label;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import javafx.scene.layout.VBox;

/**
 * Asks an agent to confirm an action on a MuSig mediation or arbitration case. The app stays usable while it shows, so
 * it names the case and its traders. There is no "do not show again": the actions cannot be undone, or tell both
 * traders about them. Enter never runs the action. Cancel has the focus and is the default button.
 */
public final class DisputeCaseConfirmation extends Popup {
    private boolean isActionRed;

    /**
     * @param headlineKey Text with the trade ID as parameter
     */
    public DisputeCaseConfirmation(String headlineKey,
                                   DisputeCaseId caseId,
                                   String text,
                                   String actionText,
                                   Runnable onAction) {
        type(Type.WARNING);
        headline(Res.get(headlineKey, caseId.shortTradeId()));
        // Not the message of the popup, as that makes links of text which a trader can write
        Label traders = createLabel(Res.get("authorizedRole.disputeActor.confirmation.traders",
                caseId.makerName(), caseId.takerName()));
        content(new VBox(15, traders, createLabel(text)));
        actionButtonText(actionText);
        onAction(onAction);
        closeButtonText(Res.get("action.cancel"));
    }

    public DisputeCaseConfirmation useRedAction() {
        isActionRed = true;
        return this;
    }

    @Override
    public void onReadyForDisplay() {
        super.onReadyForDisplay();
        closeButton.requestFocus();
    }

    @Override
    protected void addButtons() {
        super.addButtons();

        actionButton.setDefaultButton(false);
        closeButton.setDefaultButton(true);
        actionButton.getStyleClass().add("dispute-case-button");
        closeButton.getStyleClass().add("dispute-case-button");
        if (isActionRed) {
            actionButton.getStyleClass().add("red-button");
        }

        // The buttons can still be pressed while the popup fades out
        EventHandler<ActionEvent> actionHandler = actionButton.getOnAction();
        actionButton.setOnAction(event -> {
            if (!getIsHiddenProperty().get()) {
                actionHandler.handle(event);
            }
        });
    }

    @Override
    protected void setupKeyHandler(Scene scene) {
        super.setupKeyHandler(scene);

        scene.addEventFilter(KeyEvent.KEY_PRESSED, event -> {
            if (event.getCode() == KeyCode.ENTER) {
                event.consume();
                if (scene.getFocusOwner() == closeButton && !getIsHiddenProperty().get()) {
                    doClose();
                }
            }
        });
    }

    private Label createLabel(String text) {
        Label label = new Label(text);
        label.getStyleClass().add("overlay-message");
        label.setWrapText(true);
        label.setMinWidth(width);
        label.setMaxWidth(width);
        return label;
    }
}

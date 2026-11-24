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

import bisq.i18n.Res;
import javafx.geometry.Pos;
import javafx.scene.control.Label;
import javafx.scene.layout.HBox;
import javafx.scene.layout.VBox;

/**
 * Takes the place of the chat of a MuSig mediation or arbitration case while that is in its own window, which can be
 * behind the app window. The menu which restores the chat is in that window.
 */
public class DetachedChatPlaceholder extends VBox {
    public DetachedChatPlaceholder(Runnable onRestore, Runnable onShowWindow) {
        super(15);

        Label label = new Label(Res.get("authorizedRole.disputeActor.chat.detached"));
        label.getStyleClass().add("normal-text");
        label.setWrapText(true);

        DisputeCaseHeaderButton showWindowButton = new DisputeCaseHeaderButton(Res.get("authorizedRole.disputeActor.chat.detached.show"));
        showWindowButton.getStyleClass().add("outlined-button");
        showWindowButton.setOnAction(e -> onShowWindow.run());

        DisputeCaseHeaderButton restoreButton = new DisputeCaseHeaderButton(Res.get("authorizedRole.disputeActor.chat.attach"));
        restoreButton.getStyleClass().add("grey-transparent-outlined-button");
        restoreButton.setOnAction(e -> onRestore.run());

        HBox buttons = new HBox(12, restoreButton, showWindowButton);
        buttons.setAlignment(Pos.CENTER);
        getChildren().addAll(label, buttons);
        setAlignment(Pos.CENTER);
        setMinHeight(150);
        getStyleClass().add("bisq-easy-container");
    }
}

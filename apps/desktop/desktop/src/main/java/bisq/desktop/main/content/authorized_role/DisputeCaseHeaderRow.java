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
import javafx.scene.Node;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import lombok.Getter;

import java.util.List;

/**
 * The row of the case header of a MuSig mediation or arbitration case. "Show details" moves into the menu when the row
 * is too narrow for its button. The min width is the one without that button, so that the page does not give the row
 * the width for it.
 */
@Getter
public class DisputeCaseHeaderRow extends HBox {
    private static final double SPACING = 14;
    private static final double ACTIONS_SPACING = 12;

    private final DisputeCaseHeaderButton detailsButton, mainButton;
    private final DisputeCaseMenu menu = new DisputeCaseMenu();

    public DisputeCaseHeaderRow() {
        super(SPACING);

        detailsButton = new DisputeCaseHeaderButton(Res.get("authorizedRole.disputeActor.disputeCaseDetails.show"));
        detailsButton.getStyleClass().add("grey-transparent-outlined-button");

        // Not the default button of the window, which Enter runs from any control of the page, like the search box
        mainButton = new DisputeCaseHeaderButton(Res.get("authorizedRole.disputeActor.close"));
        mainButton.getStyleClass().add("default-button");

        HBox actions = new HBox(ACTIONS_SPACING, detailsButton, mainButton, menu);
        actions.setAlignment(Pos.CENTER_RIGHT);
        actions.setMinWidth(Region.USE_PREF_SIZE);
        HBox.setHgrow(actions, Priority.ALWAYS);
        getChildren().add(actions);
    }

    public void addFirst(Node... nodes) {
        getChildren().addAll(0, List.of(nodes));
    }

    public void setCaseActionsDisabled(boolean isDisabled) {
        detailsButton.setDisable(isDisabled);
        mainButton.setDisable(isDisabled);
        menu.getDetailsItem().setDisable(isDisabled);
    }

    @Override
    protected double computeMinWidth(double height) {
        double minWidth = super.computeMinWidth(height);
        return detailsButton.isManaged() ? minWidth - detailsButtonWidth() : minWidth;
    }

    @Override
    protected void layoutChildren() {
        boolean isButtonShown = getWidth() >= minWidth(-1) + detailsButtonWidth();
        detailsButton.setManaged(isButtonShown);
        detailsButton.setVisible(isButtonShown);
        menu.getDetailsItem().setVisible(!isButtonShown);

        super.layoutChildren();
    }

    private double detailsButtonWidth() {
        return detailsButton.minWidth(-1) + ACTIONS_SPACING;
    }
}

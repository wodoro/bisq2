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

import bisq.desktop.components.controls.BisqTooltip;
import bisq.desktop.components.controls.DropdownBisqMenuItem;
import bisq.desktop.components.controls.DropdownMenu;
import bisq.i18n.Res;
import javafx.scene.AccessibleAttribute;
import javafx.scene.control.MenuItem;
import javafx.scene.control.SeparatorMenuItem;
import javafx.scene.layout.Region;
import javafx.stage.WindowEvent;
import lombok.Getter;

import javax.annotation.Nullable;

/**
 * The actions of a MuSig mediation or arbitration case which the agent needs rarely. They share one menu, so that the
 * header keeps the space for the traders and the main action.
 */
@Getter
public class DisputeCaseMenu extends DropdownMenu {
    // Shown only while the header has no space for its button
    private final DropdownBisqMenuItem detailsItem = new DropdownBisqMenuItem(Res.get("authorizedRole.disputeActor.disputeCaseDetails.show"));
    private final DropdownBisqMenuItem toggleChatWindowItem = new DropdownBisqMenuItem("");
    private final DropdownBisqMenuItem leaveItem = new DropdownBisqMenuItem(Res.get("authorizedRole.disputeActor.leave"));
    private final DropdownBisqMenuItem removeItem = new DropdownBisqMenuItem(Res.get("authorizedRole.disputeActor.remove"));
    // Keeps the red items, which end the access of the agent, apart from the others
    private final SeparatorMenuItem redItemsSeparator = new SeparatorMenuItem();

    public DisputeCaseMenu() {
        super("ellipsis-v-grey", "ellipsis-v-white", true);

        setTooltip(Res.get("chat.ellipsisMenu.tooltip"));
        setShortTradeId(null);
        setKeyboardAccessible(true);
        setChatWindowDetached(false);
        detailsItem.setVisible(false);
        leaveItem.getStyleClass().add("red-menu-item");
        removeItem.getStyleClass().add("red-menu-item");
        redItemsSeparator.visibleProperty().bind(leaveItem.visibleProperty().or(removeItem.visibleProperty()));
        addMenuItems(detailsItem, toggleChatWindowItem, redItemsSeparator, leaveItem, removeItem);

        getIsMenuShowing().addListener((observable, oldValue, newValue) ->
                notifyAccessibleAttributeChanged(AccessibleAttribute.EXPANDED));

        // A DropdownMenu sizes its items when it opens for the first time, but here the case decides which items show
        getContextMenu().addEventHandler(WindowEvent.WINDOW_SHOWING, e -> setItemWidth(Region.USE_COMPUTED_SIZE));
        getContextMenu().addEventHandler(WindowEvent.WINDOW_SHOWN, e -> setItemWidth(getWidestItem()));
    }

    @Override
    public Object queryAccessibleAttribute(AccessibleAttribute attribute, Object... parameters) {
        return attribute == AccessibleAttribute.EXPANDED
                ? getIsMenuShowing().get()
                : super.queryAccessibleAttribute(attribute, parameters);
    }

    public void setShortTradeId(@Nullable String shortTradeId) {
        setAccessibleText(shortTradeId == null
                ? Res.get("chat.ellipsisMenu.tooltip")
                : Res.get("authorizedRole.disputeActor.menu.accessibleText", shortTradeId));
    }

    public void setChatWindowDetached(boolean isDetached) {
        String key = isDetached ? "authorizedRole.disputeActor.chat.attach" : "authorizedRole.disputeActor.chat.detach";
        toggleChatWindowItem.setLabelText(Res.get(key));
        toggleChatWindowItem.getBisqMenuItem().setTooltip(new BisqTooltip(Res.get(key + ".tooltip")));
    }

    private double getWidestItem() {
        return getMenuItems().stream()
                .filter(MenuItem::isVisible)
                .filter(DropdownBisqMenuItem.class::isInstance)
                .mapToDouble(item -> ((DropdownBisqMenuItem) item).getBisqMenuItem().prefWidth(-1))
                .max()
                .orElse(Region.USE_COMPUTED_SIZE);
    }

    private void setItemWidth(double width) {
        getMenuItems().stream()
                .filter(DropdownBisqMenuItem.class::isInstance)
                .forEach(item -> ((DropdownBisqMenuItem) item).updateWidth(width));
    }
}

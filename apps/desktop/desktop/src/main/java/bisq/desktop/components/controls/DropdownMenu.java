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

package bisq.desktop.components.controls;

import bisq.desktop.common.utils.ImageUtil;
import bisq.desktop.components.containers.Spacer;
import javafx.beans.property.BooleanProperty;
import javafx.beans.property.SimpleBooleanProperty;
import javafx.beans.value.ChangeListener;
import javafx.beans.value.WeakChangeListener;
import javafx.collections.ObservableList;
import javafx.event.EventHandler;
import javafx.geometry.Bounds;
import javafx.geometry.Pos;
import javafx.scene.AccessibleAction;
import javafx.scene.AccessibleRole;
import javafx.scene.Node;
import javafx.scene.Scene;
import javafx.scene.control.ContextMenu;
import javafx.scene.control.Label;
import javafx.scene.control.MenuItem;
import javafx.scene.control.Tooltip;
import javafx.scene.image.ImageView;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import javafx.scene.layout.HBox;
import javafx.stage.PopupWindow;
import javafx.stage.Window;
import javafx.stage.WindowEvent;
import lombok.Getter;
import lombok.Setter;

import java.util.Collection;

public class DropdownMenu extends HBox {
    public static final Double INITIAL_WIDTH = 24.0;
    private static final String KEYBOARD_ACCESSIBLE_STYLE = "keyboard-accessible";

    @Getter
    private final BooleanProperty isMenuShowing = new SimpleBooleanProperty(false);
    @Getter
    private final HBox hBox = new HBox();
    private boolean isFirstRun = false;
    @Setter
    private boolean openUpwards = false;
    @Setter
    private boolean openToTheRight = false;
    private Double prefWidth = null;
    private boolean selectable = true;
    private boolean keyboardAccessible;
    protected ImageView defaultIcon, activeIcon;
    protected ImageView buttonIcon;
    @Getter
    protected final ContextMenu contextMenu = new ContextMenu();

    @SuppressWarnings("FieldCanBeLocal") // Need to keep a reference as used in WeakChangeListener
    private final ChangeListener<Window> windowListener;
    @SuppressWarnings("FieldCanBeLocal") // Need to keep a reference as used in WeakChangeListener
    private final ChangeListener<Number> widthPropertyChangeListener;
    @SuppressWarnings("FieldCanBeLocal") // Need to keep a reference as used in WeakChangeListener
    private final ChangeListener<Scene> sceneListener;
    private final EventHandler<KeyEvent> keyHandler = this::toggleContextMenuByKey;
    private final EventHandler<WindowEvent> shownHandler = e -> focusContextMenu();

    public DropdownMenu(String defaultIconId, String activeIconId, boolean useIconOnly) {
        defaultIcon = ImageUtil.getImageViewById(defaultIconId);
        activeIcon = ImageUtil.getImageViewById(activeIconId);

        buttonIcon = defaultIcon;

        getChildren().addAll(hBox, buttonIcon);
        hBox.getStyleClass().add("dropdown-menu-content-hbox");
        hBox.setAlignment(Pos.BASELINE_LEFT);

        getStyleClass().add("dropdown-menu");
        contextMenu.getStyleClass().add("dropdown-menu-popup");

        if (useIconOnly) {
            double size = 29;
            setMaxSize(size, size);
            setMinSize(size, size);
            setPrefSize(size, size);
            setAlignment(Pos.CENTER);
        } else {
            setSpacing(5);
            setAlignment(Pos.BASELINE_LEFT);
        }

        widthPropertyChangeListener = (observable, oldValue, newValue) -> {
            if (newValue.doubleValue() > INITIAL_WIDTH && !isFirstRun) {
                isFirstRun = true;
                // Once the contextMenu has calculated the width on the first render time we update the items
                // so that they all have the same size.
                prefWidth = contextMenu.getWidth() - 18; // Remove margins
                updateMenuItemWidth();
            }
        };
        windowListener = (observable, oldValue, newValue) -> {
            if (newValue != null) {
                newValue.addEventHandler(WindowEvent.WINDOW_HIDING, e -> contextMenu.hide());
            }
        };
        sceneListener = (observable, oldValue, newValue) -> {
            if (newValue != null) {
                newValue.windowProperty().addListener(new WeakChangeListener<>(windowListener));
            }
        };

        attachListeners();
    }

    public void setIcons(String newDefaultIconId, String newActiveIconId) {
        ImageView newDefault = ImageUtil.getImageViewById(newDefaultIconId);
        ImageView newActive = ImageUtil.getImageViewById(newActiveIconId);

        defaultIcon = newDefault;
        activeIcon = newActive;

        if (isMenuShowing.get() || isHover()) {
            updateIcon(activeIcon);
        } else {
            updateIcon(defaultIcon);
        }
    }

    public void setLabelAsContent(String text) {
        Label label = new Label(text);
        label.setAlignment(Pos.BASELINE_LEFT);
        setContent(label);
    }

    public void setContent(Node content) {
        hBox.getChildren().setAll(content);
    }

    public void useSpaceBetweenContentAndIcon() {
        getChildren().setAll(hBox, Spacer.fillHBox(), buttonIcon);
    }

    public void addMenuItems(Collection<? extends MenuItem> items) {
        contextMenu.getItems().addAll(items);
    }

    public void addMenuItems(MenuItem... items) {
        contextMenu.getItems().addAll(items);
    }

    public ObservableList<MenuItem> getMenuItems() {
        return contextMenu.getItems();
    }

    public void clearMenuItems() {
        contextMenu.getItems().clear();
    }

    public void setTooltip(String tooltip) {
        if (tooltip != null) {
            Tooltip.install(this, new BisqTooltip(tooltip));
        }
    }

    public void setTooltip(Tooltip tooltip) {
        if (tooltip != null) {
            Tooltip.install(this, tooltip);
        }
    }

    /**
     * A menu which is not selectable shows its content only: no chevron, no popup, no hover state. For a menu which
     * offers one choice only.
     */
    public void setSelectable(boolean selectable) {
        this.selectable = selectable;
        setMouseTransparent(!selectable);
        if (!selectable) {
            contextMenu.hide();
        }
        applySelectable(buttonIcon);
    }

    /**
     * A keyboard accessible menu is a focus stop and opens and closes with Enter and Space, and with the action of an
     * assistive technology. Once it is open, the arrow keys choose an item, Enter and Space run the chosen item and
     * Escape closes the menu. Choosing items with the keys works for items of type {@link DropdownBisqMenuItem}.
     */
    public void setKeyboardAccessible(boolean keyboardAccessible) {
        this.keyboardAccessible = keyboardAccessible;
        removeEventHandler(KeyEvent.KEY_PRESSED, keyHandler);
        contextMenu.removeEventFilter(KeyEvent.KEY_PRESSED, keyHandler);
        contextMenu.removeEventHandler(WindowEvent.WINDOW_SHOWN, shownHandler);
        contextMenu.getStyleClass().remove(KEYBOARD_ACCESSIBLE_STYLE);
        if (keyboardAccessible) {
            addEventHandler(KeyEvent.KEY_PRESSED, keyHandler);
            contextMenu.addEventFilter(KeyEvent.KEY_PRESSED, keyHandler);
            contextMenu.addEventHandler(WindowEvent.WINDOW_SHOWN, shownHandler);
            contextMenu.getStyleClass().add(KEYBOARD_ACCESSIBLE_STYLE);
        }
        setFocusTraversable(keyboardAccessible);
        setAccessibleRole(keyboardAccessible ? AccessibleRole.MENU_BUTTON : AccessibleRole.PARENT);
    }

    @Override
    public void executeAccessibleAction(AccessibleAction action, Object... parameters) {
        if (keyboardAccessible && action == AccessibleAction.FIRE) {
            toggleContextMenu();
        } else {
            super.executeAccessibleAction(action, parameters);
        }
    }

    // The open popup gets the keys before the menu. It handles them itself only while one of its items is chosen.
    // The event must not reach the scene, which would run its default button for Enter. A key of a focusable node
    // inside the content of the menu is for that node.
    private void toggleContextMenuByKey(KeyEvent event) {
        if (event.getTarget() != this && !contextMenu.isShowing()) {
            return;
        }
        if ((event.getCode() == KeyCode.ENTER || event.getCode() == KeyCode.SPACE) && !hasChosenItem()) {
            toggleContextMenu();
            event.consume();
        }
    }

    // The arrow keys only choose an item if the popup's content has the focus, and not if one of the buttons shown by
    // the items has it. Those buttons drop their action, as the menu item runs it.
    private void focusContextMenu() {
        contextMenu.getItems().stream()
                .filter(DropdownBisqMenuItem.class::isInstance)
                .forEach(item -> ((DropdownBisqMenuItem) item).getBisqMenuItem().setFocusTraversable(false));
        contextMenu.getSkin().getNode().requestFocus();
    }

    private boolean hasChosenItem() {
        Node focusOwner = contextMenu.isShowing() ? contextMenu.getScene().getFocusOwner() : null;
        return focusOwner != null && focusOwner.getStyleClass().contains("menu-item");
    }

    protected void toggleContextMenu() {
        if (!selectable) {
            return;
        }
        if (!contextMenu.isShowing()) {
            contextMenu.setAnchorLocation(getAnchorLocation());
            Bounds bounds = localToScreen(getBoundsInLocal());
            double x = openToTheRight ? bounds.getMinX() : bounds.getMaxX();
            double y = openUpwards ? bounds.getMinY() - 3 : bounds.getMaxY() + 3;
            contextMenu.show(this, x, y);
        } else {
            contextMenu.hide();
        }
    }

    protected void updateIcon(ImageView newIcon) {
        if (buttonIcon != newIcon) {
            getChildren().remove(buttonIcon);
            buttonIcon = newIcon;
            getChildren().add(buttonIcon);
        }
        applySelectable(buttonIcon);
    }

    // The hidden chevron keeps its space, so that the content does not move when the menu becomes selectable and
    // stays aligned with the same menu in a selectable state
    private void applySelectable(ImageView icon) {
        icon.setVisible(selectable);
    }

    private void attachListeners() {
        setOnMouseClicked(e -> toggleContextMenu());
        setOnMouseExited(e -> updateIcon(contextMenu.isShowing() ? activeIcon : defaultIcon));
        setOnMouseEntered(e -> updateIcon(activeIcon));

        contextMenu.setOnShowing(e -> {
            getStyleClass().add("dropdown-menu-active");
            updateIcon(activeIcon);
            isMenuShowing.setValue(true);
            if (prefWidth != null && !contextMenu.getItems().isEmpty()
                    && contextMenu.getItems().getFirst() instanceof DropdownMenuItem) {
                updateMenuItemWidth();
            }
        });
        contextMenu.setOnHidden(e -> {
            getStyleClass().remove("dropdown-menu-active");
            updateIcon(isHover() ? activeIcon : defaultIcon);
            isMenuShowing.setValue(false);
        });

        sceneProperty().addListener(new WeakChangeListener<>(sceneListener));
        contextMenu.widthProperty().addListener(new WeakChangeListener<>(widthPropertyChangeListener));
    }

    private void updateMenuItemWidth() {
        for (MenuItem item : contextMenu.getItems()) {
            if (item instanceof DropdownBisqMenuItem dropdownBisqMenuItem) {
                dropdownBisqMenuItem.updateWidth(prefWidth);
            }
            if (item instanceof DropdownMenuItem dropdownMenuItem) {
                dropdownMenuItem.updateWidth(prefWidth);
            }
        }
    }

    private PopupWindow.AnchorLocation getAnchorLocation() {
        if (!openUpwards) {
            return openToTheRight
                    ? PopupWindow.AnchorLocation.WINDOW_TOP_LEFT
                    : PopupWindow.AnchorLocation.WINDOW_TOP_RIGHT;
        } else {
            return openToTheRight
                    ? PopupWindow.AnchorLocation.WINDOW_BOTTOM_LEFT
                    : PopupWindow.AnchorLocation.WINDOW_BOTTOM_RIGHT;
        }
    }
}

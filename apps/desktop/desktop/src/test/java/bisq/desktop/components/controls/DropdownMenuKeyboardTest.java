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

import bisq.desktop.CssConfig;
import bisq.desktop.testutil.JavaFxToolkitExtension;
import bisq.desktop.testutil.ViewSnapshots;
import javafx.css.PseudoClass;
import javafx.event.ActionEvent;
import javafx.event.Event;
import javafx.scene.AccessibleAction;
import javafx.scene.AccessibleRole;
import javafx.scene.control.Button;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Region;
import javafx.scene.paint.Color;
import javafx.scene.paint.Paint;
import javafx.stage.Stage;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

// A menu which replaces buttons must be reachable without a mouse, as the buttons were
@ExtendWith(JavaFxToolkitExtension.class)
class DropdownMenuKeyboardTest {
    private final AtomicInteger numDefaultActions = new AtomicInteger();
    private final AtomicInteger numFirstItemActions = new AtomicInteger();
    private final AtomicInteger numSecondItemActions = new AtomicInteger();
    private DropdownMenu menu;
    private Button defaultButton;
    private Stage stage;

    @BeforeEach
    void setUp() {
        onFx(() -> {
            menu = new DropdownMenu("ellipsis-v-grey", "ellipsis-v-white", true);
            menu.addMenuItems(item("first", numFirstItemActions), item("second", numSecondItemActions));
            defaultButton = new Button("default");
            defaultButton.setDefaultButton(true);
            defaultButton.setOnAction(e -> numDefaultActions.incrementAndGet());
            stage = ViewSnapshots.show(new HBox(20, defaultButton, menu), "bisq-content-bg", 400, 200);
        });
    }

    @AfterEach
    void tearDown() {
        onFx(() -> {
            menu.getContextMenu().hide();
            ViewSnapshots.close(stage);
        });
    }

    @ParameterizedTest
    @EnumSource(value = KeyCode.class, names = {"ENTER", "SPACE"})
    void theKeyOpensAndClosesTheMenuAndDoesNotRunTheDefaultButton(KeyCode keyCode) {
        onFx(() -> {
            menu.setKeyboardAccessible(true);
            menu.requestFocus();
        });
        assertThat(menu.isFocused()).isTrue();

        press(keyCode);
        assertThat(menu.getContextMenu().isShowing()).isTrue();

        press(keyCode);
        assertThat(menu.getContextMenu().isShowing()).isFalse();
        assertThat(numDefaultActions).hasValue(0);
        assertThat(numFirstItemActions).hasValue(0);
        assertThat(menu.isFocused()).isTrue();
    }

    @Test
    void theArrowKeysChooseAnItemAndEnterRunsIt() {
        onFx(() -> {
            menu.setKeyboardAccessible(true);
            menu.requestFocus();
        });
        press(KeyCode.SPACE);

        press(KeyCode.DOWN);
        press(KeyCode.DOWN);
        assertThat(menu.getContextMenu().getScene().getFocusOwner().getStyleClass()).contains("menu-item");
        press(KeyCode.ENTER);

        assertThat(numFirstItemActions).hasValue(0);
        assertThat(numSecondItemActions).hasValue(1);
        assertThat(numDefaultActions).hasValue(0);
        assertThat(menu.getContextMenu().isShowing()).isFalse();
    }

    // The item chosen before is not the focused one of a menu which opens again
    @Test
    void aMenuWhichOpensAgainStartsWithoutAChosenItem() {
        onFx(() -> {
            menu.setKeyboardAccessible(true);
            menu.requestFocus();
        });
        press(KeyCode.ENTER);
        press(KeyCode.DOWN);
        press(KeyCode.ENTER);
        assertThat(numFirstItemActions).hasValue(1);

        press(KeyCode.ENTER);
        assertThat(menu.getContextMenu().isShowing()).isTrue();
        press(KeyCode.ENTER);

        assertThat(menu.getContextMenu().isShowing()).isFalse();
        assertThat(numFirstItemActions).hasValue(1);
    }

    @Test
    void escapeClosesTheMenu() {
        onFx(() -> {
            menu.setKeyboardAccessible(true);
            menu.requestFocus();
        });
        press(KeyCode.ENTER);

        press(KeyCode.ESCAPE);

        assertThat(menu.getContextMenu().isShowing()).isFalse();
        assertThat(menu.isFocused()).isTrue();
    }

    @Test
    void theTabKeyReachesTheMenuAndShowsItsFocus() {
        onFx(() -> {
            menu.setKeyboardAccessible(true);
            defaultButton.requestFocus();
        });
        onFx(() -> Event.fireEvent(defaultButton, keyPressed(KeyCode.TAB)));
        onFx(() -> {
            ViewSnapshots.layout(stage.getScene());
            ViewSnapshots.writeIfRequested(stage.getScene(), "dropdown-menu-focus");

            assertThat(menu.isFocused()).isTrue();
            assertThat(menu.getPseudoClassStates()).contains(PseudoClass.getPseudoClass("focus-visible"));
            assertThat(menu.getBackground().getFills()).hasSize(2);
        });
    }

    // The style of an item which the arrow keys chose is the one of an item under the mouse
    @Test
    void anItemChosenWithTheArrowKeysIsHighlighted() {
        onFx(() -> {
            menu.setKeyboardAccessible(true);
            menu.requestFocus();
        });
        press(KeyCode.ENTER);
        onFx(() -> ViewSnapshots.writePopupIfRequested(menu.getContextMenu().getScene(), "dropdown-menu-open"));
        press(KeyCode.DOWN);
        onFx(() -> {
            // The popup of a test has no style sheets of its own
            CssConfig.addAllCss(menu.getContextMenu().getScene());
            ViewSnapshots.layout(menu.getContextMenu().getScene());
            ViewSnapshots.writePopupIfRequested(menu.getContextMenu().getScene(), "dropdown-menu-open-first-item");
            Region first = ((DropdownBisqMenuItem) menu.getMenuItems().get(0)).getBisqMenuItem();
            Region second = ((DropdownBisqMenuItem) menu.getMenuItems().get(1)).getBisqMenuItem();

            assertThat(first.getBackground()).isNotEqualTo(second.getBackground());
        });
    }

    @Test
    void theRoleOfAKeyboardAccessibleMenuIsTheOneOfAMenuButton() {
        onFx(() -> menu.setKeyboardAccessible(true));
        assertThat(menu.getAccessibleRole()).isEqualTo(AccessibleRole.MENU_BUTTON);
    }

    // A red item ends something, so the keys must not hide that
    @Test
    void aRedItemStaysRedWhenTheArrowKeysChooseIt() {
        onFx(() -> {
            menu.getMenuItems().get(1).getStyleClass().add("red-menu-item");
            menu.setKeyboardAccessible(true);
            menu.requestFocus();
        });
        press(KeyCode.ENTER);
        press(KeyCode.DOWN);
        Paint chosenPaint = textFillAfterLayout(0);
        press(KeyCode.DOWN);
        Paint chosenRedPaint = textFillAfterLayout(1);
        onFx(() -> ViewSnapshots.writePopupIfRequested(menu.getContextMenu().getScene(), "dropdown-menu-open-red-item"));

        assertThat(menu.getContextMenu().getScene().getFocusOwner().getStyleClass()).contains("red-menu-item");
        assertThat(chosenRedPaint).isNotEqualTo(chosenPaint);
        Color chosenRed = (Color) chosenRedPaint;
        assertThat(chosenRed.getRed()).isGreaterThan(1.4 * Math.max(chosenRed.getGreen(), chosenRed.getBlue()));
        // Both on the background which the style sheet gives to the item
        assertThat(contrast(chosenRed, Color.web("#383838"))).isGreaterThanOrEqualTo(4.5);
        press(KeyCode.UP);
        assertThat(contrast((Color) textFillAfterLayout(1), Color.web("#2b2b2b"))).isGreaterThanOrEqualTo(4.5);
    }

    // WCAG 2
    private static double contrast(Color text, Color background) {
        double textLuminance = luminance(text);
        double backgroundLuminance = luminance(background);
        return (Math.max(textLuminance, backgroundLuminance) + 0.05) / (Math.min(textLuminance, backgroundLuminance) + 0.05);
    }

    private static double luminance(Color color) {
        return 0.2126 * linear(color.getRed()) + 0.7152 * linear(color.getGreen()) + 0.0722 * linear(color.getBlue());
    }

    private static double linear(double value) {
        return value <= 0.03928 ? value / 12.92 : Math.pow((value + 0.055) / 1.055, 2.4);
    }

    // The action with which a screen reader activates a menu button
    @Test
    void theAccessibleActionOpensAndClosesTheMenu() {
        onFx(() -> menu.setKeyboardAccessible(true));

        onFx(() -> menu.executeAccessibleAction(AccessibleAction.FIRE));
        assertThat(menu.getContextMenu().isShowing()).isTrue();

        onFx(() -> menu.executeAccessibleAction(AccessibleAction.FIRE));
        assertThat(menu.getContextMenu().isShowing()).isFalse();
    }

    @Test
    void theAccessibleActionDoesNotOpenAMenuWithoutTheOptIn() {
        onFx(() -> menu.executeAccessibleAction(AccessibleAction.FIRE));

        assertThat(menu.getContextMenu().isShowing()).isFalse();
    }

    @Test
    void aKeyOfTheContentDoesNotOpenTheMenu() {
        Region content = new Region();
        content.setFocusTraversable(true);
        onFx(() -> {
            menu.setKeyboardAccessible(true);
            menu.setContent(content);
            content.requestFocus();
        });

        onFx(() -> Event.fireEvent(content, keyPressed(KeyCode.SPACE)));

        assertThat(menu.getContextMenu().isShowing()).isFalse();
    }

    @ParameterizedTest
    @EnumSource(value = KeyCode.class, names = {"ENTER", "SPACE"})
    void aMenuWithoutTheOptInIgnoresTheKeys(KeyCode keyCode) {
        assertNoKeyboard(keyCode);
    }

    @ParameterizedTest
    @EnumSource(value = KeyCode.class, names = {"ENTER", "SPACE"})
    void aMenuWhichIsNotKeyboardAccessibleAnymoreIgnoresTheKeys(KeyCode keyCode) {
        onFx(() -> {
            menu.setKeyboardAccessible(true);
            menu.setKeyboardAccessible(false);
        });
        assertNoKeyboard(keyCode);
    }

    private void assertNoKeyboard(KeyCode keyCode) {
        assertThat(menu.isFocusTraversable()).isFalse();
        onFx(() -> menu.requestFocus());

        press(keyCode);

        assertThat(menu.getContextMenu().isShowing()).isFalse();
        assertThat(menu.getAccessibleRole()).isEqualTo(AccessibleRole.PARENT);
        // The scene runs its default button for an Enter which no node takes
        assertThat(numDefaultActions).hasValue(keyCode == KeyCode.ENTER ? 1 : 0);
    }

    private Paint textFillAfterLayout(int index) {
        AtomicReference<Paint> paint = new AtomicReference<>();
        onFx(() -> {
            // The popup of a test has no style sheets of its own
            CssConfig.addAllCss(menu.getContextMenu().getScene());
            ViewSnapshots.layout(menu.getContextMenu().getScene());
            paint.set(((DropdownBisqMenuItem) menu.getMenuItems().get(index)).getBisqMenuItem().getTextFill());
        });
        return paint.get();
    }

    private static DropdownBisqMenuItem item(String text, AtomicInteger numActions) {
        DropdownBisqMenuItem item = new DropdownBisqMenuItem(text);
        item.addEventHandler(ActionEvent.ACTION, e -> numActions.incrementAndGet());
        return item;
    }

    // The window hands the key to the popup first while the menu is open, as for a key of the user
    private void press(KeyCode keyCode) {
        onFx(() -> Event.fireEvent(menu, keyPressed(keyCode)));
    }

    private static KeyEvent keyPressed(KeyCode keyCode) {
        return new KeyEvent(KeyEvent.KEY_PRESSED, "", "", keyCode, false, false, false, false);
    }

    private static void onFx(Runnable task) {
        JavaFxToolkitExtension.runOnFxThread(task);
    }
}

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
package bisq.desktop.main.content.mu_sig.trade.pending.trade_state.states;

import bisq.common.observable.Observable;
import bisq.desktop.ServiceProvider;
import bisq.desktop.common.Transitions;
import bisq.desktop.components.overlay.Overlay;
import bisq.desktop.testutil.JavaFxToolkitExtension;
import bisq.settings.SettingsService;
import bisq.trade.mu_sig.MuSigSellerReleaseTiming;
import bisq.trade.mu_sig.MuSigTradeService;
import javafx.scene.Node;
import javafx.scene.Parent;
import javafx.scene.Scene;
import javafx.scene.control.Button;
import javafx.scene.control.Labeled;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import javafx.scene.layout.StackPane;
import javafx.scene.text.Text;
import javafx.stage.Stage;
import javafx.stage.Window;
import javafx.stage.WindowEvent;
import org.testfx.util.WaitForAsyncUtils;

import java.util.List;
import java.util.Optional;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Stream;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Shows the popups of a trade step in a test: an owner window for the popups, animations off, and a service provider
 * whose MuSig trade service is a mock. Except for firePopupButton, it must be used on the JavaFX application thread.
 */
final class MuSigTradeStepTestSupport implements AutoCloseable {
    // A receipt confirmation in time on mainnet: the DepositTx in block 1000, the cutoff 2295, the tip 1000
    static final MuSigSellerReleaseTiming.Assessment ON_TIME = new MuSigSellerReleaseTiming.Assessment(
            MuSigSellerReleaseTiming.Stage.ON_TIME, Optional.of(2295), Optional.of(2439), Optional.of(1000));

    final MuSigTradeService muSigTradeService = mock(MuSigTradeService.class);
    final ServiceProvider serviceProvider = mock(ServiceProvider.class, RETURNS_DEEP_STUBS);
    private final Stage owner;

    MuSigTradeStepTestSupport() {
        SettingsService settingsService = mock(SettingsService.class);
        when(settingsService.getUseAnimations()).thenReturn(new Observable<>(false));
        Transitions.setSettingsService(settingsService);
        Overlay.settingsService = settingsService;
        when(serviceProvider.getTradeService().getMuSigTradeService()).thenReturn(muSigTradeService);
        when(serviceProvider.getMuSigService().isAccountDataBanned(any()))
                .thenReturn(false);
        when(muSigTradeService.assessSellerRelease(any())).thenReturn(ON_TIME);

        StackPane container = new StackPane();
        owner = new Stage();
        owner.setScene(new Scene(container));
        owner.show();
        Overlay.primaryStageOwner = container;
    }

    int numPopups() {
        return popupWindows().size();
    }

    // For a review PNG of the popup which is shown
    Scene popupScene() {
        return popupWindows().get(0).getScene();
    }

    // The texts of the popups which are shown
    List<String> popupTexts() {
        return popupWindows().stream()
                .flatMap(window -> texts(window.getScene().getRoot()))
                .toList();
    }

    /**
     * Fires the button of a popup and waits until the popup closed, as its hide animation reads the settings, which
     * close resets. Must be called on the test thread.
     */
    void firePopupButton(String text) throws Exception {
        AtomicReference<Window> popup = new AtomicReference<>();
        JavaFxToolkitExtension.runOnFxThread(() -> {
            Button button = popupWindows().stream()
                    .flatMap(window -> window.getScene().getRoot().lookupAll(".button").stream())
                    .filter(node -> node instanceof Button candidate && text.equals(candidate.getText()))
                    .map(Button.class::cast)
                    .findFirst()
                    .orElseThrow(() -> new IllegalStateException("No popup button " + text));
            popup.set(button.getScene().getWindow());
            button.fire();
        });
        WaitForAsyncUtils.waitFor(5, TimeUnit.SECONDS, () -> !popup.get().isShowing());
        WaitForAsyncUtils.waitForFxEvents();
    }

    /**
     * Waits until a shown popup has the text, for a popup which an action of another popup opens. Must be called on the
     * test thread.
     */
    void awaitPopupText(String text) throws Exception {
        WaitForAsyncUtils.waitFor(5, TimeUnit.SECONDS, () -> {
            AtomicBoolean shown = new AtomicBoolean();
            JavaFxToolkitExtension.runOnFxThread(() -> shown.set(popupTexts().contains(text)));
            return shown.get();
        });
    }

    // The text of the default button of the shown popup, which ENTER fires
    Optional<String> popupDefaultButtonText() {
        return popupWindows().stream()
                .flatMap(window -> window.getScene().getRoot().lookupAll(".button").stream())
                .filter(node -> node instanceof Button button && button.isDefaultButton())
                .map(node -> ((Button) node).getText())
                .findFirst();
    }

    // The text of the button which has the focus in the shown popup
    Optional<String> popupFocusOwnerText() {
        return Optional.ofNullable(popupScene().getFocusOwner())
                .filter(Button.class::isInstance)
                .map(node -> ((Button) node).getText());
    }

    // Fires the button of the shown popup without waiting, as a click in the same moment
    void clickPopupButton(String text) {
        popupWindows().stream()
                .flatMap(window -> window.getScene().getRoot().lookupAll(".button").stream())
                .filter(node -> node instanceof Button button && text.equals(button.getText()))
                .map(Button.class::cast)
                .findFirst()
                .orElseThrow(() -> new IllegalStateException("No popup button " + text))
                .fire();
    }

    void focusPopupButton(String text) {
        popupScene().getRoot().lookupAll(".button").stream()
                .filter(node -> node instanceof Button button && text.equals(button.getText()))
                .findFirst()
                .orElseThrow(() -> new IllegalStateException("No popup button " + text))
                .requestFocus();
    }

    // A key press on the focus owner of the shown popup, as the keyboard sends it
    void pressPopupKey(KeyCode code) {
        Scene scene = popupScene();
        Node target = scene.getFocusOwner() != null ? scene.getFocusOwner() : scene.getRoot();
        target.fireEvent(new KeyEvent(KeyEvent.KEY_PRESSED, "", "", code, false, false, false, false));
        target.fireEvent(new KeyEvent(KeyEvent.KEY_RELEASED, "", "", code, false, false, false, false));
    }

    // The close request of the window system, such as the close button of the window or Alt+F4
    void requestPopupWindowClose() {
        Window window = popupWindows().get(0);
        window.fireEvent(new WindowEvent(window, WindowEvent.WINDOW_CLOSE_REQUEST));
    }

    private List<Window> popupWindows() {
        return Window.getWindows().stream()
                .filter(window -> window != owner && window.isShowing() && window.getScene() != null)
                .toList();
    }

    private static Stream<String> texts(Parent root) {
        return Stream.concat(Stream.of(root), root.lookupAll("*").stream())
                .map(MuSigTradeStepTestSupport::textOf)
                .filter(text -> text != null && !text.isEmpty());
    }

    private static String textOf(Node node) {
        if (node instanceof Labeled labeled) {
            return labeled.getText();
        }
        return node instanceof Text text ? text.getText() : null;
    }

    @Override
    public void close() {
        List.copyOf(Window.getWindows()).forEach(Window::hide);
        Overlay.primaryStageOwner = null;
        Overlay.settingsService = null;
        Transitions.setSettingsService(null);
    }
}

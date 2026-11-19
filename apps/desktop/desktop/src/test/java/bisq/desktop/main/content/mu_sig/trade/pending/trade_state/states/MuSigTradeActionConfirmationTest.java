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
import bisq.desktop.common.Transitions;
import bisq.desktop.components.overlay.Overlay;
import bisq.desktop.testutil.JavaFxToolkitExtension;
import bisq.desktop.testutil.ViewSnapshots;
import bisq.i18n.Res;
import bisq.settings.SettingsService;
import javafx.scene.Scene;
import javafx.scene.control.Button;
import javafx.scene.layout.StackPane;
import javafx.stage.Stage;
import javafx.stage.Window;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.parallel.ResourceAccessMode;
import org.junit.jupiter.api.parallel.ResourceLock;
import org.testfx.util.WaitForAsyncUtils;

import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@ExtendWith(JavaFxToolkitExtension.class)
@ResourceLock(value = "Transitions.settingsService", mode = ResourceAccessMode.READ_WRITE)
class MuSigTradeActionConfirmationTest {
    private Stage stage;

    @BeforeEach
    void setUp() throws Exception {
        SettingsService settingsService = mock(SettingsService.class);
        when(settingsService.getUseAnimations()).thenReturn(new Observable<>(false));
        Transitions.setSettingsService(settingsService);
        Overlay.settingsService = settingsService;
        WaitForAsyncUtils.asyncFx(() -> {
            StackPane owner = new StackPane();
            stage = new Stage();
            stage.setScene(new Scene(owner));
            stage.show();
            Overlay.primaryStageOwner = owner;
        }).get(10, TimeUnit.SECONDS);
        WaitForAsyncUtils.waitForFxEvents();
    }

    @AfterEach
    void tearDown() throws Exception {
        WaitForAsyncUtils.asyncFx(() -> {
            List.copyOf(Window.getWindows()).forEach(Window::hide);
            stage.close();
        }).get(10, TimeUnit.SECONDS);
        WaitForAsyncUtils.waitForFxEvents();
        Overlay.primaryStageOwner = null;
        Overlay.settingsService = null;
        Transitions.setSettingsService(null);
    }

    @Test
    void noLeavesTheTradeAsItIs() {
        AtomicInteger confirmed = new AtomicInteger();
        onFx(() -> MuSigTradeActionConfirmation.create("Did you send it?", confirmed::incrementAndGet).show());

        onFx(() -> popupButton(Res.get("confirmation.no")).fire());

        assertThat(confirmed).hasValue(0);
    }

    @Test
    void yesTakesTheStep() {
        AtomicInteger confirmed = new AtomicInteger();
        onFx(() -> MuSigTradeActionConfirmation.create("Did you send it?", confirmed::incrementAndGet).show());

        onFx(() -> popupButton(Res.get("confirmation.yes")).fire());

        assertThat(confirmed).hasValue(1);
    }

    // The texts of both steps, shown as the app shows them (written only with BISQ_VIEW_SNAPSHOT_DIR)
    @Test
    void theTextsOfBothStepsAreComplete() {
        String paymentSent = Res.get("muSig.trade.state.phase2a.confirmPaymentSent.popup", "100.00 USD");
        String paymentReceived = Res.get("muSig.trade.state.phase3a.confirmPaymentReceipt.popup", "100.00 USD");
        assertThat(paymentSent).contains("100.00 USD").doesNotContain("{0}");
        assertThat(paymentReceived).contains("100.00 USD").doesNotContain("{0}");

        onFx(() -> MuSigTradeActionConfirmation.create(paymentSent, () -> {
        }).show());
        onFx(() -> ViewSnapshots.writePopupIfRequested(popupButton(Res.get("confirmation.yes")).getScene(),
                "trade-confirm-payment-sent-popup"));
        onFx(() -> popupButton(Res.get("confirmation.no")).fire());

        onFx(() -> MuSigTradeActionConfirmation.create(paymentReceived, () -> {
        }).show());
        onFx(() -> ViewSnapshots.writePopupIfRequested(popupButton(Res.get("confirmation.yes")).getScene(),
                "trade-confirm-payment-received-popup"));
    }

    private Button popupButton(String text) {
        return Window.getWindows().stream()
                .filter(window -> window != stage && window.isShowing() && window.getScene() != null)
                .flatMap(window -> window.getScene().getRoot().lookupAll(".button").stream())
                .filter(node -> node instanceof Button button && text.equals(button.getText()))
                .map(Button.class::cast)
                .findFirst()
                .orElseThrow();
    }

    private static void onFx(Runnable task) {
        JavaFxToolkitExtension.runOnFxThread(task);
    }
}

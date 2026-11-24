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

import bisq.common.observable.Observable;
import bisq.desktop.common.Transitions;
import bisq.desktop.components.overlay.Overlay;
import bisq.desktop.testutil.JavaFxToolkitExtension;
import bisq.desktop.testutil.ViewSnapshots;
import bisq.i18n.Res;
import bisq.settings.SettingsService;
import javafx.scene.Scene;
import javafx.scene.control.Button;
import javafx.scene.control.Labeled;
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
import java.util.Objects;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

// The close of a MuSig mediation or arbitration case signs and sends the result; only the confirmation's close button
// runs it
@ExtendWith(JavaFxToolkitExtension.class)
@ResourceLock(value = "Transitions.settingsService", mode = ResourceAccessMode.READ_WRITE)
class DisputeCaseCloseConfirmationTest {
    private static final DisputeCaseId CASE_ID = new DisputeCaseId("11111111", "HarnessSeller", "HarnessBuyer");

    private Stage stage;

    @BeforeEach
    void setUp() throws Exception {
        Res.setAndApplyLanguageTag("en");
        SettingsService settingsService = mock(SettingsService.class);
        when(settingsService.getUseAnimations()).thenReturn(new Observable<>(false));
        Transitions.setSettingsService(settingsService);
        Overlay.settingsService = settingsService;
        WaitForAsyncUtils.asyncFx(() -> {
            StackPane owner = new StackPane();
            stage = new Stage();
            stage.setScene(new Scene(owner, 1024, 702));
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
    void theCaseClosesOnlyWithTheConfirmation() {
        AtomicInteger closed = new AtomicInteger();
        DisputeCaseDecision decision = new DisputeCaseDecision("Payout: Custom payout", () -> true, () -> true);

        onFx(() -> DisputeCaseCloseConfirmation.popup(CASE_ID, decision, closed::incrementAndGet).show());
        onFx(() -> ViewSnapshots.writePopupIfRequested(popupButton(Res.get("action.cancel")).getScene(),
                "dispute-case-close-confirmation"));
        assertThat(popupTexts()).contains(Res.get("authorizedRole.disputeActor.close.confirmation.headline", "11111111"),
                Res.get("authorizedRole.disputeActor.confirmation.traders", "HarnessSeller", "HarnessBuyer"),
                "Payout: Custom payout\n\n" + Res.get("authorizedRole.disputeActor.close.confirmation"));
        onFx(() -> {
            Button cancel = popupButton(Res.get("action.cancel"));
            assertThat(cancel.getScene().getFocusOwner()).isSameAs(cancel);
            assertThat(popupButton(Res.get("authorizedRole.disputeActor.close")).isDefaultButton()).isFalse();
        });
        onFx(() -> popupButton(Res.get("action.cancel")).fire());
        assertThat(closed).hasValue(0);

        onFx(() -> DisputeCaseCloseConfirmation.popup(CASE_ID, decision, closed::incrementAndGet).show());
        onFx(() -> popupButton(Res.get("authorizedRole.disputeActor.close")).fire());
        assertThat(closed).hasValue(1);
    }

    @Test
    void theCloseScreenEndsWhenTheCaseClosed() {
        AtomicInteger closedScreens = new AtomicInteger();

        onFx(() -> DisputeCaseCloseConfirmation.close(() -> true, closedScreens::incrementAndGet));

        assertThat(closedScreens).hasValue(1);
        assertThat(popupTexts()).doesNotContain(Res.get("authorizedRole.disputeActor.close.failed"));
    }

    @Test
    void anAgentLearnsThatTheCaseIsStillOpenWhenTheCloseFailed() {
        AtomicInteger closedScreens = new AtomicInteger();

        onFx(() -> DisputeCaseCloseConfirmation.close(() -> false, closedScreens::incrementAndGet));
        onFx(() -> ViewSnapshots.writePopupIfRequested(popupButton(Res.get("action.close")).getScene(),
                "dispute-case-close-failed"));

        assertThat(closedScreens).hasValue(0);
        assertThat(popupTexts()).contains(Res.get("authorizedRole.disputeActor.close.failed"));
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

    private List<String> popupTexts() {
        return Window.getWindows().stream()
                .filter(window -> window != stage && window.isShowing() && window.getScene() != null)
                .flatMap(window -> window.getScene().getRoot().lookupAll(".label").stream())
                .filter(Labeled.class::isInstance)
                .map(node -> ((Labeled) node).getText())
                .filter(Objects::nonNull)
                .toList();
    }

    private static void onFx(Runnable task) {
        JavaFxToolkitExtension.runOnFxThread(task);
        WaitForAsyncUtils.waitForFxEvents();
    }
}

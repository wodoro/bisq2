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


package bisq.desktop.main.content.authorized_role.mediator.bisq_easy;

import bisq.common.observable.Observable;
import bisq.desktop.ServiceProvider;
import bisq.desktop.components.overlay.Overlay;
import bisq.desktop.main.content.authorized_role.DisputeCaseTestData;
import bisq.desktop.testutil.JavaFxToolkitExtension;
import bisq.desktop.testutil.LayoutAwait;
import bisq.desktop.testutil.ViewSnapshots;
import bisq.i18n.Res;
import bisq.settings.DontShowAgainKey;
import bisq.settings.DontShowAgainService;
import bisq.settings.SettingsService;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.CheckBox;
import javafx.scene.control.Label;
import javafx.scene.layout.StackPane;
import javafx.stage.Stage;
import javafx.stage.Window;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.parallel.ResourceAccessMode;
import org.junit.jupiter.api.parallel.ResourceLock;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.util.List;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

// The confirmations of the Bisq Easy mediator can be switched off, unlike the ones of the MuSig mediator
@ExtendWith(JavaFxToolkitExtension.class)
@ResourceLock(value = "Transitions.settingsService", mode = ResourceAccessMode.READ_WRITE)
class BisqEasyMediationCaseHeaderConfirmationTest {
    private final ServiceProvider serviceProvider = DisputeCaseTestData.serviceProvider();
    private final DontShowAgainService dontShowAgainService = mock(DontShowAgainService.class);
    private BisqEasyMediationCaseHeader header;
    private Stage stage;
    private List<Window> windowsBefore = List.of();

    @BeforeEach
    void setUp() {
        DisputeCaseTestData.setUpServices();
        SettingsService settingsService = mock(SettingsService.class);
        when(settingsService.getUseAnimations()).thenReturn(new Observable<>(false));
        when(serviceProvider.getSettingsService()).thenReturn(settingsService);
        when(serviceProvider.getDontShowAgainService()).thenReturn(dontShowAgainService);
        when(dontShowAgainService.showAgain(anyString())).thenReturn(true);
        onFx(() -> {
            header = new BisqEasyMediationCaseHeader(serviceProvider, () -> {
            }, () -> {
            });
            header.setShowClosedCases(true);
            StackPane owner = new StackPane(header.getRoot());
            stage = ViewSnapshots.show(owner, "bisq-content-bg", 1400, 700);
            Overlay.init(serviceProvider, owner);
            windowsBefore = List.copyOf(Window.getWindows());
        });
    }

    @AfterEach
    void tearDown() {
        try {
            onFx(() -> {
                newWindows().toList().forEach(Window::hide);
                if (stage != null) {
                    ViewSnapshots.close(stage);
                }
            });
        } finally {
            Overlay.primaryStageOwner = null;
            Overlay.settingsService = null;
            DisputeCaseTestData.resetServices();
        }
    }

    @ParameterizedTest
    @CsvSource({
            "MEDIATOR_REMOVE_CASE_WARNING,authorizedRole.disputeActor.remove,authorizedRole.mediator.removeCase.warning",
            "MEDIATOR_LEAVE_CHANNEL_WARNING,authorizedRole.disputeActor.leave,authorizedRole.disputeActor.leaveChannel.warning"})
    void theConfirmationCanBeSwitchedOff(DontShowAgainKey key, String buttonKey, String textKey) {
        when(dontShowAgainService.showAgain(key)).thenReturn(true);
        onFx(() -> headerButton(Res.get(buttonKey)).fire());
        onFx(() -> {
            assertThat(popupNodes(Label.class)).extracting(Label::getText).contains(Res.get(textKey));
            assertThat(popupNodes(Button.class)).extracting(Button::getText)
                    .contains(Res.get("confirmation.no"), Res.get("confirmation.yes"));
            popupNodes(CheckBox.class).getFirst().fire();
        });
        verify(dontShowAgainService).putDontShowAgain(key.getKey(), true);
        onFx(() -> newWindows().toList().forEach(Window::hide));

        when(dontShowAgainService.showAgain(key)).thenReturn(false);
        onFx(() -> headerButton(Res.get(buttonKey)).fire());
        onFx(() -> assertThat(newWindows()).isEmpty());
    }

    private Button headerButton(String text) {
        return nodes(header.getRoot(), Button.class)
                .filter(button -> text.equals(button.getText()))
                .findFirst()
                .orElseThrow();
    }

    // Another test can leave windows behind
    private Stream<Window> newWindows() {
        return Window.getWindows().stream()
                .filter(window -> !windowsBefore.contains(window) && window.isShowing() && window.getScene() != null);
    }

    private <T extends Node> List<T> popupNodes(Class<T> type) {
        return newWindows().flatMap(window -> nodes(window.getScene().getRoot(), type)).toList();
    }

    private static <T extends Node> Stream<T> nodes(Node root, Class<T> type) {
        return root.lookupAll("*").stream().filter(type::isInstance).map(type::cast);
    }

    private static void onFx(Runnable task) {
        JavaFxToolkitExtension.runOnFxThread(task);
        LayoutAwait.awaitPulses();
    }
}

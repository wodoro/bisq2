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


package bisq.desktop.main.content.authorized_role.arbitrator.mu_sig.close;

import bisq.common.observable.Observable;
import bisq.desktop.ServiceProvider;
import bisq.desktop.components.overlay.Overlay;
import bisq.desktop.main.content.authorized_role.DisputeCaseDecision;
import bisq.desktop.main.content.authorized_role.DisputeCaseId;
import bisq.desktop.main.content.authorized_role.DisputeCaseTestData;
import bisq.desktop.main.content.authorized_role.arbitrator.mu_sig.MuSigArbitrationCaseListItem;
import bisq.desktop.main.content.authorized_role.arbitrator.mu_sig.components.MuSigArbitrationCaseDetailSection;
import bisq.desktop.main.content.authorized_role.arbitrator.mu_sig.components.MuSigArbitrationCaseOverviewSection;
import bisq.desktop.main.content.authorized_role.arbitrator.mu_sig.components.MuSigArbitrationResultSection;
import bisq.desktop.testutil.JavaFxToolkitExtension;
import bisq.desktop.testutil.LayoutAwait;
import bisq.desktop.testutil.ViewSnapshots;
import bisq.i18n.Res;
import bisq.settings.SettingsService;
import javafx.beans.property.SimpleBooleanProperty;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import javafx.stage.Stage;
import javafx.stage.Window;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.parallel.ResourceAccessMode;
import org.junit.jupiter.api.parallel.ResourceLock;
import org.mockito.MockedConstruction;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockConstruction;
import static org.mockito.Mockito.when;

// The controller and its form are kept for the next case, also while the confirmation shows
@ExtendWith(JavaFxToolkitExtension.class)
@ResourceLock(value = "Transitions.settingsService", mode = ResourceAccessMode.READ_WRITE)
class MuSigArbitrationCaseCloseControllerTest {
    private final ServiceProvider serviceProvider = DisputeCaseTestData.serviceProvider();
    private MuSigArbitrationCaseCloseController controller;
    private final AtomicInteger numCloses = new AtomicInteger();
    private Optional<DisputeCaseDecision> decision = Optional.of(new DisputeCaseDecision("", () -> true, this::close));
    private Stage stage;
    private List<Window> windowsBefore = List.of();

    @BeforeEach
    void setUp() {
        DisputeCaseTestData.setUpServices();
        SettingsService settingsService = mock(SettingsService.class);
        when(settingsService.getUseAnimations()).thenReturn(new Observable<>(false));
        when(serviceProvider.getSettingsService()).thenReturn(settingsService);
        onFx(() -> {
            try (MockedConstruction<MuSigArbitrationCaseOverviewSection> ignored1 = mockConstruction(
                    MuSigArbitrationCaseOverviewSection.class, (mock, context) -> when(mock.getRoot()).thenReturn(new VBox()));
                 MockedConstruction<MuSigArbitrationCaseDetailSection> ignored2 = mockConstruction(
                         MuSigArbitrationCaseDetailSection.class, (mock, context) -> when(mock.getRoot()).thenReturn(new VBox()));
                 MockedConstruction<MuSigArbitrationResultSection> ignored3 = mockConstruction(
                         MuSigArbitrationResultSection.class, (mock, context) -> {
                             when(mock.getRoot()).thenReturn(new VBox());
                             doReturn(new SimpleBooleanProperty(true)).when(mock).hasRequiredSelectionsProperty();
                             when(mock.createDecision()).thenAnswer(invocation -> decision);
                         })) {
                controller = new MuSigArbitrationCaseCloseController(serviceProvider);
            }
            StackPane owner = new StackPane();
            stage = ViewSnapshots.show(owner, "bisq-content-bg", 1000, 700);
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

    @Test
    void theConfirmedCaseIsClosed() {
        openForm(listItem("11111111"));
        confirm();

        assertThat(numCloses).hasValue(1);
    }

    @Test
    void theCaseWhichTheFormShowsMeanwhileIsNotClosed() {
        openForm(listItem("11111111"));
        onFx(controller::onCloseCase);
        openForm(listItem("22222222"));
        onFx(() -> closeButton().fire());

        assertThat(numCloses).hasValue(0);
        assertThat(popupTexts()).contains(Res.get("authorizedRole.disputeActor.close.otherCase", "11111111"));
    }

    // The form starts again with the result of the case
    @Test
    void theCaseIsNotClosedWithAResultWhichWasNotConfirmed() {
        MuSigArbitrationCaseListItem listItem = listItem("11111111");
        openForm(listItem);
        onFx(controller::onCloseCase);
        openForm(listItem);
        onFx(() -> closeButton().fire());

        assertThat(numCloses).hasValue(0);
    }

    @Test
    void aCaseWhichChangedMeanwhileIsNotClosed() {
        decision = Optional.of(new DisputeCaseDecision("", () -> false, this::close));
        openForm(listItem("11111111"));
        confirm();

        assertThat(numCloses).hasValue(0);
        assertThat(popupTexts()).contains(Res.get("authorizedRole.disputeActor.close.changed", "11111111"));
    }

    @Test
    void anIncompleteFormIsNotConfirmed() {
        decision = Optional.empty();
        openForm(listItem("11111111"));
        onFx(controller::onCloseCase);

        assertThat(popupTexts()).contains(Res.get("authorizedRole.disputeActor.close.failed"));
    }

    // The form stays, as the case is still open
    private boolean close() {
        numCloses.incrementAndGet();
        return false;
    }

    private void openForm(MuSigArbitrationCaseListItem listItem) {
        onFx(() -> controller.initWithData(new MuSigArbitrationCaseCloseController.InitData(listItem, () -> {
        })));
    }

    private void confirm() {
        onFx(controller::onCloseCase);
        onFx(() -> closeButton().fire());
    }

    private static MuSigArbitrationCaseListItem listItem(String shortTradeId) {
        MuSigArbitrationCaseListItem listItem = mock(MuSigArbitrationCaseListItem.class);
        when(listItem.getCaseId()).thenReturn(new DisputeCaseId(shortTradeId, "HarnessSeller", "HarnessBuyer"));
        return listItem;
    }

    private Button closeButton() {
        return newWindows()
                .flatMap(window -> window.getScene().getRoot().lookupAll(".button").stream())
                .filter(node -> node instanceof Button button
                        && Res.get("authorizedRole.disputeActor.close").equals(button.getText()))
                .map(Button.class::cast)
                .findFirst()
                .orElseThrow();
    }

    private List<String> popupTexts() {
        List<String> texts = new ArrayList<>();
        onFx(() -> {
            Stream<Node> labels = newWindows().flatMap(window -> window.getScene().getRoot().lookupAll(".label").stream());
            labels.filter(Label.class::isInstance).forEach(node -> texts.add(((Label) node).getText()));
        });
        return texts;
    }

    // Another test can leave windows behind
    private Stream<Window> newWindows() {
        return Window.getWindows().stream()
                .filter(window -> !windowsBefore.contains(window) && window.isShowing() && window.getScene() != null);
    }

    private static void onFx(Runnable task) {
        JavaFxToolkitExtension.runOnFxThread(task);
        // A popup hides in the next render frame
        LayoutAwait.awaitPulses();
    }
}

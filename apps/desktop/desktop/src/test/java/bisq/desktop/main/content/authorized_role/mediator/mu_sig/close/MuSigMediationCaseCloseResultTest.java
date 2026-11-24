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

package bisq.desktop.main.content.authorized_role.mediator.mu_sig.close;

import bisq.common.observable.Observable;
import bisq.desktop.ServiceProvider;
import bisq.desktop.components.controls.AutoCompleteComboBox;
import bisq.desktop.components.controls.MaterialTextArea;
import bisq.desktop.components.overlay.Overlay;
import bisq.desktop.main.content.authorized_role.DisputeCaseId;
import bisq.desktop.main.content.authorized_role.DisputeCaseTestData;
import bisq.desktop.main.content.authorized_role.mediator.mu_sig.MuSigMediationCaseListItem;
import bisq.desktop.main.content.authorized_role.mediator.mu_sig.components.MuSigMediationCaseDetailSection;
import bisq.desktop.main.content.authorized_role.mediator.mu_sig.components.MuSigMediationCaseOverviewSection;
import bisq.desktop.overlay.OverlayController;
import bisq.desktop.testutil.JavaFxToolkitExtension;
import bisq.desktop.testutil.LayoutAwait;
import bisq.desktop.testutil.ViewSnapshots;
import bisq.i18n.Res;
import bisq.settings.SettingsService;
import bisq.support.mediation.MediationCaseState;
import bisq.support.mediation.MediationPayoutDistributionType;
import bisq.support.mediation.MediationResultReason;
import bisq.support.mediation.mu_sig.MuSigMediationCase;
import bisq.support.mediation.mu_sig.MuSigMediationResult;
import bisq.support.mediation.mu_sig.MuSigMediatorService;
import javafx.event.Event;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.ComboBoxBase;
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
import org.mockito.ArgumentCaptor;
import org.mockito.MockedConstruction;
import org.mockito.MockedStatic;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

import static bisq.support.mediation.MediationPayoutDistributionType.BUYER_GETS_TRADE_AMOUNT;
import static bisq.support.mediation.MediationPayoutDistributionType.SELLER_GETS_TRADE_AMOUNT;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.same;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockConstruction;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

// The form can be edited while the confirmation shows, as that is not modal
@ExtendWith(JavaFxToolkitExtension.class)
@ResourceLock(value = "Transitions.settingsService", mode = ResourceAccessMode.READ_WRITE)
class MuSigMediationCaseCloseResultTest {
    private final ServiceProvider serviceProvider = DisputeCaseTestData.serviceProvider();
    private final MuSigMediatorService service = mock(MuSigMediatorService.class);
    private final Observable<MediationCaseState> state = new Observable<>(MediationCaseState.OPEN);
    private MuSigMediationCase mediationCase;
    private MuSigMediationCaseCloseController controller;
    private StackPane owner;
    private Stage stage;
    private List<Window> windowsBefore = List.of();

    @BeforeEach
    void setUp() {
        DisputeCaseTestData.setUpServices();
        SettingsService settingsService = mock(SettingsService.class);
        when(settingsService.getUseAnimations()).thenReturn(new Observable<>(false));
        when(serviceProvider.getSettingsService()).thenReturn(settingsService);
        when(serviceProvider.getSupportService().getMuSigMediatorService()).thenReturn(service);
        doAnswer(invocation -> state.set(MediationCaseState.CLOSED)).when(service).closeMediationCase(any(), any());
        mediationCase = DisputeCaseTestData.mediationCase("trade-id-0", "HarnessSeller", "HarnessBuyer",
                state, new Observable<>(false));
        MuSigMediationCaseListItem listItem = mock(MuSigMediationCaseListItem.class);
        when(listItem.getMuSigMediationCase()).thenReturn(mediationCase);
        when(listItem.getCaseId()).thenReturn(new DisputeCaseId("trade-id", "HarnessSeller", "HarnessBuyer"));
        onFx(() -> {
            try (MockedConstruction<MuSigMediationCaseOverviewSection> ignored1 = mockConstruction(
                    MuSigMediationCaseOverviewSection.class, (mock, context) -> when(mock.getRoot()).thenReturn(new VBox()));
                 MockedConstruction<MuSigMediationCaseDetailSection> ignored2 = mockConstruction(
                         MuSigMediationCaseDetailSection.class, (mock, context) -> when(mock.getRoot()).thenReturn(new VBox()))) {
                controller = new MuSigMediationCaseCloseController(serviceProvider);
            }
            controller.initWithData(new MuSigMediationCaseCloseController.InitData(listItem, () -> {
            }));
            owner = new StackPane(controller.getView().getRoot());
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
    void theResultWhichTheAgentConfirmedIsTheOneWhichIsSent() {
        select(BUYER_GETS_TRADE_AMOUNT, MediationResultReason.BANK, "confirmed");
        onFx(controller::onCloseCase);
        select(SELLER_GETS_TRADE_AMOUNT, MediationResultReason.OTHER, "edited");
        confirm();

        ArgumentCaptor<MuSigMediationResult> result = ArgumentCaptor.forClass(MuSigMediationResult.class);
        verify(service).closeMediationCase(same(mediationCase), result.capture());
        assertThat(result.getValue().getMediationPayoutDistributionType()).isEqualTo(BUYER_GETS_TRADE_AMOUNT);
        assertThat(result.getValue().getMediationResultReason()).isEqualTo(MediationResultReason.BANK);
        assertThat(result.getValue().getSummaryNotes()).contains("confirmed");
    }

    @Test
    void theConfirmationNamesTheResult() {
        select(BUYER_GETS_TRADE_AMOUNT, MediationResultReason.BANK, "");
        onFx(controller::onCloseCase);
        onFx(() -> ViewSnapshots.writePopupIfRequested(newWindows().findFirst().orElseThrow().getScene(),
                "mediation-case-close-confirmation"));

        assertThat(String.join("\n", popupTexts()))
                .contains(Res.get("authorizedRole.mediator.mediationResult.payoutDistributionType.BUYER_GETS_TRADE_AMOUNT"))
                .contains(Res.get("authorizedRole.disputeActor.disputeResult.reason.BANK"))
                // The trade amount and the deposit of 25 percent, and the deposit
                .contains("Buyer: 0.01250000 BTC, seller: 0.00250000 BTC");
    }

    // The result of a closed case cannot be changed, so the confirmed one would not be the one which was sent
    @Test
    void aCaseWhichWasClosedMeanwhileIsNotClosedAgain() {
        select(BUYER_GETS_TRADE_AMOUNT, MediationResultReason.BANK, "");
        onFx(controller::onCloseCase);
        onFx(() -> state.set(MediationCaseState.CLOSED));
        confirm();

        verify(service, never()).closeMediationCase(any(), any());
        assertThat(popupTexts()).contains(Res.get("authorizedRole.disputeActor.close.changed", "trade-id"));
    }

    private void select(MediationPayoutDistributionType payoutDistributionType, MediationResultReason reason, String notes) {
        onFx(() -> {
            List<AutoCompleteComboBox<?>> selections = new ArrayList<>();
            owner.lookupAll(".combo-box").forEach(node -> selections.add((AutoCompleteComboBox<?>) node));
            select(selections.getFirst(), payoutDistributionType);
            select(selections.getLast(), reason);
            ((MaterialTextArea) owner.lookupAll("*").stream()
                    .filter(MaterialTextArea.class::isInstance)
                    .findFirst()
                    .orElseThrow()).setText(notes);
        });
    }

    @SuppressWarnings("unchecked")
    private static <T> void select(AutoCompleteComboBox<?> selection, T value) {
        ((AutoCompleteComboBox<T>) selection).getSelectionModel().select(value);
        selection.getOnHidden().handle(new Event(ComboBoxBase.ON_HIDDEN));
    }

    private void confirm() {
        onFx(() -> {
            try (MockedStatic<OverlayController> ignored = mockStatic(OverlayController.class)) {
                newWindows()
                        .flatMap(window -> window.getScene().getRoot().lookupAll(".button").stream())
                        .filter(node -> node instanceof Button button
                                && Res.get("authorizedRole.disputeActor.close").equals(button.getText()))
                        .map(Button.class::cast)
                        .findFirst()
                        .orElseThrow()
                        .fire();
            }
        });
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

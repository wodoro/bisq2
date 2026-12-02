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

package bisq.desktop.main.content.authorized_role.mediator.mu_sig;

import bisq.common.observable.Observable;
import bisq.common.observable.collection.ObservableSet;
import bisq.desktop.ServiceProvider;
import bisq.desktop.components.controls.SearchBox;
import bisq.desktop.main.content.authorized_role.DisputeCaseMenu;
import bisq.desktop.main.content.authorized_role.DisputeCaseTestData;
import bisq.desktop.main.content.chat.message_container.ChatMessageContainerController;
import bisq.desktop.main.content.chat.message_container.ChatMessageContainerView;
import bisq.desktop.testutil.JavaFxToolkitExtension;
import bisq.desktop.testutil.LayoutAwait;
import bisq.desktop.testutil.ViewSnapshots;
import bisq.i18n.Res;
import bisq.support.mediation.MediationCaseState;
import bisq.support.mediation.mu_sig.MuSigMediationCase;
import javafx.scene.Node;
import javafx.scene.Parent;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.TableView;
import javafx.scene.layout.VBox;
import javafx.stage.Stage;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.parallel.ResourceAccessMode;
import org.junit.jupiter.api.parallel.ResourceLock;
import org.mockito.MockedConstruction;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockConstruction;
import static org.mockito.Mockito.when;

// The search finds a case in the list. It must not change the case in the header and the chat, where the agent may write.
@ExtendWith(JavaFxToolkitExtension.class)
@ResourceLock(value = "Transitions.settingsService", mode = ResourceAccessMode.READ_WRITE)
class MuSigMediatorSearchTest {
    private final ObservableSet<MuSigMediationCase> mediationCases = new ObservableSet<>(Set.of(mediationCase(0), mediationCase(1)));
    private MuSigMediatorController controller;
    private Stage stage;

    @BeforeEach
    void setUp() {
        DisputeCaseTestData.setUpServices();
        ServiceProvider serviceProvider = DisputeCaseTestData.serviceProvider();
        when(serviceProvider.getSupportService().getMuSigMediatorService().getMediationCases()).thenReturn(mediationCases);
        onFx(() -> {
            // The messages of the chat need the services of the app
            try (MockedConstruction<ChatMessageContainerController> ignored = mockConstruction(
                    ChatMessageContainerController.class, (mock, context) -> {
                        ChatMessageContainerView view = mock(ChatMessageContainerView.class);
                        when(view.getRoot()).thenReturn(new VBox());
                        when(mock.getView()).thenReturn(view);
                    })) {
                controller = new MuSigMediatorController(serviceProvider);
            }
            stage = ViewSnapshots.show(controller.getView().getRoot(), "bisq-content-bg", 1200, 700);
        });
    }

    @AfterEach
    void tearDown() {
        try {
            onFx(() -> {
                if (stage != null) {
                    ViewSnapshots.close(stage);
                }
            });
        } finally {
            DisputeCaseTestData.resetServices();
        }
    }

    @Test
    void theSelectedCaseStaysWhenTheSearchHidesIt() {
        select("trade-id-1");
        List<String> selected = new ArrayList<>();
        onFx(() -> controller.getModel().getSelectedItem().addListener((observable, oldValue, newValue) ->
                selected.add(newValue == null ? "none" : newValue.getTradeId())));

        search("trade-id-0");
        assertThat(tradeIdsInTheTable()).containsExactly("trade-id-0");
        assertThat(tradeIdInTheTableSelection()).isNull();

        search("no such case");
        assertThat(tradeIdsInTheTable()).isEmpty();

        search("");
        assertThat(tradeIdsInTheTable()).containsExactlyInAnyOrder("trade-id-0", "trade-id-1");
        assertThat(tradeIdInTheTableSelection()).isEqualTo("trade-id-1");
        assertThat(selected).isEmpty();
        assertThat(selectedTradeId()).isEqualTo("trade-id-1");
    }

    @Test
    void theSelectedCaseStaysSelectedInTheTableWhenTheSearchFindsIt() {
        select("trade-id-1");

        search("trade-id-1");

        assertThat(tradeIdInTheTableSelection()).isEqualTo("trade-id-1");
        assertThat(selectedTradeId()).isEqualTo("trade-id-1");
    }

    @Test
    void theAgentSelectsACaseWhichTheSearchFound() {
        select("trade-id-1");

        search("trade-id-0");
        onFx(() -> table().getSelectionModel().select(0));

        assertThat(selectedTradeId()).isEqualTo("trade-id-0");
    }

    @Test
    void aSearchWithoutAMatchSaysSoAndKeepsTheSelectedCase() {
        select("trade-id-1");

        search("no such case");
        onFx(() -> ViewSnapshots.writeIfRequested(stage.getScene(), "mediator-search-without-match"));

        assertThat(shownTexts())
                .contains(Res.get("authorizedRole.disputeActor.noSearchMatch"))
                .doesNotContain(Res.get("authorizedRole.mediator.noOpenCases"));
        onFx(() -> {
            Node header = controller.getView().getRoot().getContent().lookup(".chat-container-header");
            assertThat(header.getParent().isVisible()).isTrue();
        });
        assertThat(selectedTradeId()).isEqualTo("trade-id-1");
        search("");
        assertThat(shownTexts()).doesNotContain(Res.get("authorizedRole.disputeActor.noSearchMatch"));
    }

    @Test
    void aNewCaseDoesNotChangeTheSelectionWhileASearchShowsOneCase() {
        select("trade-id-1");
        search("trade-id-0");

        onFx(() -> mediationCases.add(mediationCase(2)));

        assertThat(tradeIdsInTheTable()).containsExactly("trade-id-0");
        assertThat(selectedTradeId()).isEqualTo("trade-id-1");
    }

    @Test
    void aNewCaseDoesNotChangeTheSelectionWithoutASearch() {
        select("trade-id-1");

        onFx(() -> mediationCases.add(mediationCase(2)));

        assertThat(tradeIdsInTheTable()).containsExactlyInAnyOrder("trade-id-0", "trade-id-1", "trade-id-2");
        assertThat(selectedTradeId()).isEqualTo("trade-id-1");
        assertThat(tradeIdInTheTableSelection()).isEqualTo("trade-id-1");
    }

    @Test
    void theNextCaseIsSelectedWhenTheSelectedOneIsRemovedWhileTheSearchHidesIt() {
        select("trade-id-1");
        search("trade-id-0");

        onFx(() -> mediationCases.stream()
                .filter(item -> item.getMuSigMediationRequest().getTradeId().equals("trade-id-1"))
                .findFirst()
                .ifPresent(mediationCases::remove));

        assertThat(selectedTradeId()).isEqualTo("trade-id-0");
    }

    // Rule 19: the agent selected another case while the close confirmation of a case was shown. The close of that case
    // keeps the selection, and only the selected case which left the list gives way to the next one
    @Test
    void closingACaseKeepsTheSelectionOfAnotherCase() {
        // With three cases, the first listed case after the close is not the selected one
        onFx(() -> mediationCases.add(mediationCase(2)));
        select("trade-id-2");

        onFx(() -> {
            stateOf("trade-id-0").set(MediationCaseState.CLOSED);
            controller.closeCaseHandler();
        });

        assertThat(selectedTradeId()).isEqualTo("trade-id-2");
        assertThat(tradeIdsInTheTable()).containsExactlyInAnyOrder("trade-id-1", "trade-id-2");
    }

    // Rule 19 for a reopen in the list of the closed cases: the reopened case leaves the list, the selection of another
    // closed case stays
    @Test
    void reopeningACaseKeepsTheSelectionOfAnotherCase() {
        onFx(() -> {
            mediationCases.add(mediationCase(2));
            stateOf("trade-id-0").set(MediationCaseState.CLOSED);
            stateOf("trade-id-1").set(MediationCaseState.CLOSED);
            stateOf("trade-id-2").set(MediationCaseState.CLOSED);
            controller.onToggleClosedCases();
        });
        select("trade-id-2");

        onFx(() -> {
            stateOf("trade-id-0").set(MediationCaseState.RE_OPENED);
            controller.reOpenCaseHandler();
        });

        assertThat(selectedTradeId()).isEqualTo("trade-id-2");
        assertThat(tradeIdsInTheTable()).containsExactlyInAnyOrder("trade-id-1", "trade-id-2");
    }

    @Test
    void closingTheSelectedCaseSelectsTheNextOne() {
        select("trade-id-0");

        onFx(() -> {
            stateOf("trade-id-0").set(MediationCaseState.CLOSED);
            controller.closeCaseHandler();
        });

        assertThat(selectedTradeId()).isEqualTo("trade-id-1");
    }

    @SuppressWarnings("unchecked")
    private Observable<MediationCaseState> stateOf(String tradeId) {
        return (Observable<MediationCaseState>) mediationCases.stream()
                .filter(item -> item.getMuSigMediationRequest().getTradeId().equals(tradeId))
                .findFirst()
                .orElseThrow()
                .mediationCaseStateObservable();
    }

    @Test
    void theActionsOfTheHeaderAreDisabledWithoutACase() {
        search("no such case");
        onFx(controller::onToggleClosedCases);
        onFx(controller::onToggleClosedCases);
        onFx(() -> {
            assertThat(controller.getModel().getSelectedItem().get()).isNull();
            assertThat(controller.getView().getRoot().getContent().lookupAll(".dispute-case-header-button"))
                    .hasSize(2)
                    .allSatisfy(node -> assertThat(node.isDisabled()).as("%s", ((Button) node).getText()).isTrue());
            assertThat(menu().getDetailsItem().isDisable()).isTrue();
        });

        search("");
        onFx(() -> {
            assertThat(controller.getModel().getSelectedItem().get()).isNotNull();
            assertThat(controller.getView().getRoot().getContent().lookupAll(".dispute-case-header-button"))
                    .allSatisfy(node -> assertThat(node.isDisabled()).isFalse());
            assertThat(menu().getDetailsItem().isDisable()).isFalse();
        });
    }

    @Test
    void theListWithoutCasesSaysSoAlsoWhileASearchIsActive() {
        onFx(() -> mediationCases.clear());
        search("trade-id-0");

        assertThat(shownTexts()).contains(Res.get("authorizedRole.mediator.noOpenCases"))
                .doesNotContain(Res.get("authorizedRole.disputeActor.noSearchMatch"));
    }

    // It takes the focus only with the keys or the mouse, not when the screen opens
    @Test
    void theSearchFieldIsAFocusStop() {
        onFx(() -> {
            assertThat(searchBox().getSearchField().isFocusTraversable()).isTrue();
            assertThat(stage.getScene().getFocusOwner()).isNotSameAs(searchBox().getSearchField());
        });
    }

    private void select(String tradeId) {
        onFx(() -> table().getItems().stream()
                .filter(item -> item.getTradeId().equals(tradeId))
                .findFirst()
                .ifPresent(table().getSelectionModel()::select));
        assertThat(selectedTradeId()).isEqualTo(tradeId);
    }

    private void search(String text) {
        onFx(() -> searchBox().setText(text));
    }

    private String selectedTradeId() {
        return get(() -> {
            MuSigMediationCaseListItem item = controller.getModel().getSelectedItem().get();
            return item == null ? null : item.getTradeId();
        });
    }

    private String tradeIdInTheTableSelection() {
        return get(() -> {
            MuSigMediationCaseListItem item = table().getSelectionModel().getSelectedItem();
            return item == null ? null : item.getTradeId();
        });
    }

    private List<String> tradeIdsInTheTable() {
        return get(() -> table().getItems().stream().map(MuSigMediationCaseListItem::getTradeId).toList());
    }

    private List<String> shownTexts() {
        return get(() -> {
            ViewSnapshots.layout(stage.getScene());
            return controller.getView().getRoot().getContent().lookupAll(".label").stream()
                    .filter(node -> node instanceof Label && isShown(node))
                    .map(node -> ((Label) node).getText())
                    .toList();
        });
    }

    private static boolean isShown(Node node) {
        for (Node parent = node; parent != null; parent = parent.getParent()) {
            if (!parent.isVisible()) {
                return false;
            }
        }
        return true;
    }

    @SuppressWarnings("unchecked")
    private TableView<MuSigMediationCaseListItem> table() {
        return (TableView<MuSigMediationCaseListItem>) controller.getView().getRoot().getContent().lookup(".table-view");
    }

    private SearchBox searchBox() {
        return (SearchBox) find(controller.getView().getRoot().getContent(), SearchBox.class);
    }

    private DisputeCaseMenu menu() {
        return (DisputeCaseMenu) find(controller.getView().getRoot().getContent(), DisputeCaseMenu.class);
    }

    private static Node find(Node root, Class<?> type) {
        return ((Parent) root).lookupAll("*").stream().filter(type::isInstance).findFirst().orElseThrow();
    }

    private static MuSigMediationCase mediationCase(int index) {
        return DisputeCaseTestData.mediationCase("trade-id-" + index, "HarnessSeller", "HarnessBuyer",
                new Observable<>(MediationCaseState.OPEN), new Observable<>(false));
    }

    private static <T> T get(Supplier<T> supplier) {
        AtomicReference<T> result = new AtomicReference<>();
        onFx(() -> result.set(supplier.get()));
        return result.get();
    }

    private static void onFx(Runnable task) {
        JavaFxToolkitExtension.runOnFxThread(task);
        // The controller and the list update in the next render frame
        LayoutAwait.awaitPulses();
    }
}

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

package bisq.desktop.main.content.authorized_role.arbitrator.mu_sig;

import bisq.common.observable.Observable;
import bisq.common.observable.collection.ObservableSet;
import bisq.desktop.ServiceProvider;
import bisq.desktop.main.content.authorized_role.DetachedChatPlaceholder;
import bisq.desktop.main.content.authorized_role.DisputeCaseMenu;
import bisq.desktop.main.content.authorized_role.DisputeCaseTestData;
import bisq.desktop.main.content.chat.message_container.ChatMessageContainerController;
import bisq.desktop.main.content.chat.message_container.ChatMessageContainerView;
import bisq.desktop.testutil.JavaFxToolkitExtension;
import bisq.desktop.testutil.LayoutAwait;
import bisq.desktop.testutil.ViewSnapshots;
import bisq.i18n.Res;
import bisq.support.arbitration.ArbitrationCaseState;
import bisq.support.arbitration.mu_sig.MuSigArbitrationCase;
import javafx.event.Event;
import javafx.geometry.Point2D;
import javafx.geometry.Rectangle2D;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.Labeled;
import javafx.scene.layout.Pane;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;
import javafx.stage.Screen;
import javafx.stage.Stage;
import javafx.stage.WindowEvent;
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

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockConstruction;
import static org.mockito.Mockito.when;

// The chat with the case header moves between the app window and its own window; the menu of the header moves with it
@ExtendWith(JavaFxToolkitExtension.class)
@ResourceLock(value = "Transitions.settingsService", mode = ResourceAccessMode.READ_WRITE)
class MuSigArbitratorChatWindowTest {
    private final VBox chatMessages = new VBox();
    private MuSigArbitrationCase arbitrationCase;
    private ObservableSet<MuSigArbitrationCase> arbitrationCases;
    private MuSigArbitratorController controller;
    private Node header;
    private DisputeCaseMenu menu;
    private Stage stage;

    @BeforeEach
    void setUp() {
        DisputeCaseTestData.setUpServices();
        ServiceProvider serviceProvider = DisputeCaseTestData.serviceProvider();
        arbitrationCase = DisputeCaseTestData.arbitrationCase("trade-id-0", "HarnessSeller", "HarnessBuyer",
                new Observable<>(ArbitrationCaseState.OPEN), new Observable<>(false));
        arbitrationCases = new ObservableSet<>(Set.of(arbitrationCase));
        when(serviceProvider.getSupportService().getMuSigArbitratorService().getArbitrationCases()).thenReturn(arbitrationCases);

        onFx(() -> {
            // The messages of the chat need the services of the app
            try (MockedConstruction<ChatMessageContainerController> ignored = mockConstruction(
                    ChatMessageContainerController.class, (mock, context) -> {
                        ChatMessageContainerView view = mock(ChatMessageContainerView.class);
                        when(view.getRoot()).thenReturn(chatMessages);
                        when(mock.getView()).thenReturn(view);
                    })) {
                controller = new MuSigArbitratorController(serviceProvider);
            }
            header = controller.getView().getRoot().getContent().lookup(".chat-container-header");
            menu = header.lookupAll(".dropdown-menu").stream()
                    .map(DisputeCaseMenu.class::cast)
                    .findFirst()
                    .orElseThrow();
            stage = ViewSnapshots.show(controller.getView().getRoot(), "bisq-content-bg", 1000, 600);
            stage.setX(40);
            stage.setY(20);
        });
        LayoutAwait.awaitPulses();
    }

    @AfterEach
    void tearDown() {
        try {
            onFx(() -> {
                if (stage != null) {
                    // The screen closes the chat window when the agent leaves it
                    ViewSnapshots.close(stage);
                }
                // The mock keeps the node, and the node its parents
                if (chatMessages.getParent() instanceof Pane parent) {
                    parent.getChildren().remove(chatMessages);
                }
            });
        } finally {
            DisputeCaseTestData.resetServices();
        }
    }

    @Test
    void theMenuDetachesAndRestoresTheChat() {
        assertChatIsAttached();

        toggle();
        assertChatIsDetached();

        toggle();
        assertChatIsAttached();
    }

    @Test
    void theWindowOpensAtTheHeaderInsideTheScreen() {
        onFx(() -> {
            Point2D headerPosition = header.localToScreen(0, 0);
            Rectangle2D screen = Screen.getPrimary().getVisualBounds();
            assertThat(headerPosition.getX()).isGreaterThanOrEqualTo(40);
            assertThat(headerPosition.getY()).isGreaterThan(100);

            menu.getToggleChatWindowItem().fire();

            Stage chatWindow = controller.getModel().getChatWindow().get();
            assertThat(chatWindow.getWidth()).isEqualTo(1100);
            assertThat(chatWindow.getHeight()).isEqualTo(700);
            assertThat(chatWindow.getX()).isEqualTo(Math.min(headerPosition.getX(), screen.getMaxX() - 1100));
            assertThat(chatWindow.getY()).isEqualTo(Math.min(headerPosition.getY(), screen.getMaxY() - 700));
        });
        awaitChatIsLaidOut();

        onFx(() -> {
            Stage chatWindow = controller.getModel().getChatWindow().get();
            assertThat(chatWindow.getOpacity()).isEqualTo(1);
            assertThat(chatWindow.getScene().getWidth()).isLessThanOrEqualTo(1100);
            ViewSnapshots.writeIfRequested(chatWindow.getScene(), "arbitrator-chat-window");
        });
    }

    @Test
    void closingTheWindowPutsTheChatBack() {
        toggle();
        Stage chatWindow = controller.getModel().getChatWindow().get();

        onFx(() -> Event.fireEvent(chatWindow, new WindowEvent(chatWindow, WindowEvent.WINDOW_CLOSE_REQUEST)));
        assertThat(chatWindow.isShowing()).isFalse();
        assertChatIsAttached();

        toggle();
        assertChatIsDetached();
    }

    // The agent leaves the screen, which restores the chat, and returns to it
    @Test
    void theMenuDetachesTheChatWhenTheScreenOpensAgain() {
        toggle();
        assertChatIsDetached();
        Stage chatWindow = controller.getModel().getChatWindow().get();

        onFx(() -> {
            Pane container = (Pane) stage.getScene().getRoot();
            container.getChildren().clear();
            assertThat(chatWindow.isShowing()).isFalse();
            container.getChildren().add(controller.getView().getRoot());
        });
        assertChatIsAttached();

        toggle();
        assertChatIsDetached();
    }

    @Test
    void theWindowHasTheNameOfItsCase() {
        toggle();

        onFx(() -> assertThat(controller.getModel().getChatWindow().get().getTitle())
                .contains("trade-id", "HarnessSeller", "HarnessBuyer"));
    }

    // At the min size the header would scroll sideways with the messages and their input
    @Test
    void theWindowIsNotNarrowerThanItsHeader() {
        toggle();
        awaitChatIsLaidOut();
        onFx(() -> {
            Stage chatWindow = controller.getModel().getChatWindow().get();
            double frame = chatWindow.getWidth() - chatWindow.getScene().getWidth();
            assertThat(chatWindow.getMinWidth()).isGreaterThanOrEqualTo(((Region) header).minWidth(-1) + frame);
            chatWindow.setWidth(chatWindow.getMinWidth());
        });
        awaitChatIsLaidOut();
        onFx(() -> {
            Stage chatWindow = controller.getModel().getChatWindow().get();
            assertThat(((Region) header).getWidth()).isLessThanOrEqualTo(chatWindow.getScene().getWidth());
        });
    }

    @Test
    void theMinWidthOfTheWindowFollowsItsHeader() {
        toggle();
        awaitChatIsLaidOut();
        double minWidth = controller.getModel().getChatWindow().get().getMinWidth();
        onFx(() -> {
            Button mainButton = (Button) header.lookup(".default-button");
            mainButton.setText(mainButton.getText() + " which is a lot longer than before");
        });
        awaitChatIsLaidOut();
        LayoutAwait.awaitPulses();

        onFx(() -> assertThat(controller.getModel().getChatWindow().get().getMinWidth()).isGreaterThan(minWidth));
    }

    @Test
    void thePageSaysThatTheChatIsInItsOwnWindowAndRestoresIt() {
        assertThat(shownPageTexts()).doesNotContain(Res.get("authorizedRole.disputeActor.chat.detached"));

        toggle();
        onFx(() -> {
            ViewSnapshots.layout(stage.getScene());
            ViewSnapshots.writeIfRequested(stage.getScene(), "arbitrator-page-with-detached-chat");
        });
        assertThat(shownPageTexts()).contains(Res.get("authorizedRole.disputeActor.chat.detached"));

        onFx(() -> pageButton(Res.get("authorizedRole.disputeActor.chat.attach")).fire());
        LayoutAwait.awaitPulses();
        assertChatIsAttached();
        assertThat(shownPageTexts()).doesNotContain(Res.get("authorizedRole.disputeActor.chat.detached"));
    }

    // The window is empty then, and its header with the menu is hidden
    @Test
    void theButtonsForTheWindowStayOnThePageWhenThereIsNoCase() {
        toggle();
        onFx(() -> arbitrationCases.remove(arbitrationCase));
        LayoutAwait.awaitPulses();
        onFx(() -> {
            assertThat(controller.getModel().getNoOpenCases().get()).isTrue();
            assertThat(isShown(menu)).isFalse();
            assertThat(isShown(pageButton(Res.get("authorizedRole.disputeActor.chat.detached.show")))).isTrue();
            assertThat(isShown(pageButton(Res.get("authorizedRole.disputeActor.chat.attach")))).isTrue();
            // A visible node without layout space shows nothing; only the placeholder itself is checked, as an
            // ancestor can be unmanaged by design
            assertThat(placeholder().isManaged()).isTrue();
        });

        onFx(() -> pageButton(Res.get("authorizedRole.disputeActor.chat.attach")).fire());
        LayoutAwait.awaitPulses();
        assertChatIsAttached();
    }

    @Test
    void thePageShowsTheWindowOfTheChat() {
        toggle();
        onFx(() -> controller.getModel().getChatWindow().get().setIconified(true));
        LayoutAwait.awaitPulses();

        onFx(() -> pageButton(Res.get("authorizedRole.disputeActor.chat.detached.show")).fire());
        LayoutAwait.awaitPulses();

        onFx(() -> assertThat(controller.getModel().getChatWindow().get().isIconified()).isFalse());
        assertChatIsDetached();
    }

    // With the keyboard, the agent goes on where they were
    @Test
    void theMenuKeepsTheFocusWhenItMoves() {
        onFx(menu::requestFocus);
        toggle();
        onFx(() -> assertThat(header.getScene().getFocusOwner()).isSameAs(menu));
        toggle();
        onFx(() -> {
            assertThat(header.getScene()).isSameAs(stage.getScene());
            assertThat(stage.getScene().getFocusOwner()).isSameAs(menu);
        });
    }

    private List<String> shownPageTexts() {
        List<String> texts = new ArrayList<>();
        onFx(() -> controller.getView().getRoot().getContent().lookupAll(".label").forEach(node ->
                texts.add(((Labeled) node).getText())));
        return texts;
    }

    private DetachedChatPlaceholder placeholder() {
        return (DetachedChatPlaceholder) controller.getView().getRoot().getContent().lookupAll("*").stream()
                .filter(DetachedChatPlaceholder.class::isInstance)
                .findFirst()
                .orElseThrow();
    }

    private static boolean isShown(Node node) {
        for (Node current = node; current != null; current = current.getParent()) {
            if (!current.isVisible()) {
                return false;
            }
        }
        return node.getScene() != null;
    }

    private Button pageButton(String text) {
        return controller.getView().getRoot().getContent().lookupAll(".button").stream()
                .map(Button.class::cast)
                .filter(button -> text.equals(button.getText()))
                .findFirst()
                .orElseThrow();
    }

    private void toggle() {
        onFx(() -> menu.getToggleChatWindowItem().fire());
        // The chat moves in the next render frame
        LayoutAwait.awaitPulses();
    }

    private void awaitChatIsLaidOut() {
        LayoutAwait.awaitPulses();
        onFx(() -> ViewSnapshots.layout(controller.getModel().getChatWindow().get().getScene()));
    }

    private void assertChatIsDetached() {
        onFx(() -> {
            Stage chatWindow = controller.getModel().getChatWindow().get();
            assertThat(chatWindow).isNotNull();
            assertThat(chatWindow.isShowing()).isTrue();
            assertThat(header.getScene()).isSameAs(chatWindow.getScene());
            assertThat(menu.getToggleChatWindowItem().getLabelText()).isEqualTo(Res.get("authorizedRole.disputeActor.chat.attach"));
        });
    }

    private void assertChatIsAttached() {
        onFx(() -> {
            assertThat(controller.getModel().getChatWindow().get()).isNull();
            assertThat(header.getScene()).isSameAs(stage.getScene());
            assertThat(menu.getToggleChatWindowItem().getLabelText()).isEqualTo(Res.get("authorizedRole.disputeActor.chat.detach"));
        });
    }

    private static void onFx(Runnable task) {
        JavaFxToolkitExtension.runOnFxThread(task);
    }
}

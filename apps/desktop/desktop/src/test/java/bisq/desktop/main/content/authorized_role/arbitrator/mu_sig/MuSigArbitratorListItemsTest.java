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

import bisq.chat.notifications.ChatNotification;
import bisq.chat.notifications.ChatNotificationService;
import bisq.common.observable.Observable;
import bisq.common.observable.Pin;
import bisq.common.observable.collection.ObservableSet;
import bisq.desktop.ServiceProvider;
import bisq.desktop.main.content.authorized_role.DisputeCaseTestData;
import bisq.desktop.main.content.chat.message_container.ChatMessageContainerController;
import bisq.desktop.main.content.chat.message_container.ChatMessageContainerView;
import bisq.desktop.testutil.JavaFxToolkitExtension;
import bisq.desktop.testutil.LayoutAwait;
import bisq.desktop.testutil.ViewSnapshots;
import bisq.support.arbitration.ArbitrationCaseState;
import bisq.support.arbitration.mu_sig.MuSigArbitrationCase;
import javafx.scene.layout.Pane;
import javafx.scene.layout.VBox;
import javafx.stage.Stage;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.parallel.ResourceAccessMode;
import org.junit.jupiter.api.parallel.ResourceLock;
import org.mockito.MockedConstruction;

import java.util.HashSet;
import java.util.Set;
import java.util.function.Consumer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockConstruction;
import static org.mockito.Mockito.when;

// The app keeps the notifications, so an item which still observes them is never released, and with it the screen
@ExtendWith(JavaFxToolkitExtension.class)
@ResourceLock(value = "Transitions.settingsService", mode = ResourceAccessMode.READ_WRITE)
class MuSigArbitratorListItemsTest {
    private final Set<Object> observersOfNotifications = new HashSet<>();
    private final ObservableSet<MuSigArbitrationCase> arbitrationCases = new ObservableSet<>(Set.of(arbitrationCase(0)));
    private MuSigArbitratorController controller;
    private Stage stage;

    @BeforeEach
    void setUp() {
        DisputeCaseTestData.setUpServices();
        ServiceProvider serviceProvider = DisputeCaseTestData.serviceProvider();
        ChatNotificationService chatNotificationService = serviceProvider.getChatService().getChatNotificationService();
        doReturn(new Observable<ChatNotification>() {
            @Override
            public Pin addObserver(Consumer<ChatNotification> observer) {
                observersOfNotifications.add(observer);
                Pin pin = super.addObserver(observer);
                return () -> {
                    pin.unbind();
                    observersOfNotifications.remove(observer);
                };
            }
        }).when(chatNotificationService).getChangedNotification();
        when(serviceProvider.getSupportService().getMuSigArbitratorService().getArbitrationCases()).thenReturn(arbitrationCases);

        onFx(() -> {
            // The messages of the chat need the services of the app
            try (MockedConstruction<ChatMessageContainerController> ignored = mockConstruction(
                    ChatMessageContainerController.class, (mock, context) -> {
                        ChatMessageContainerView view = mock(ChatMessageContainerView.class);
                        when(view.getRoot()).thenReturn(new VBox());
                        when(mock.getView()).thenReturn(view);
                    })) {
                controller = new MuSigArbitratorController(serviceProvider);
            }
            stage = ViewSnapshots.show(controller.getView().getRoot(), "bisq-content-bg", 1000, 600);
        });
        LayoutAwait.awaitPulses();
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
    void theItemsAreReleasedWhenTheAgentLeavesTheScreen() {
        for (int i = 0; i < 3; i++) {
            assertThat(observersOfNotifications).hasSize(1);
            leave();
            assertThat(observersOfNotifications).isEmpty();
            open();
        }
        assertThat(observersOfNotifications).hasSize(1);
    }

    @Test
    void theItemOfARemovedCaseIsReleased() {
        MuSigArbitrationCase otherCase = arbitrationCase(1);
        onFx(() -> arbitrationCases.add(otherCase));
        assertThat(observersOfNotifications).hasSize(2);

        onFx(() -> arbitrationCases.remove(otherCase));
        assertThat(observersOfNotifications).hasSize(1);
        leave();
        assertThat(observersOfNotifications).isEmpty();
    }

    // The search and the switch for closed cases hide an item, and show it again
    @Test
    void anItemIsActivatedOnlyOnceWhenTheFilterChanges() {
        onFx(() -> arbitrationCases.add(arbitrationCase(1)));
        onFx(() -> controller.getModel().getSearchPredicate().set(item -> item.getTradeId().equals("trade-id-1")));
        onFx(() -> controller.getModel().getSearchPredicate().set(item -> true));
        assertThat(observersOfNotifications).hasSize(2);

        onFx(() -> controller.getModel().getSearchPredicate().set(item -> false));
        leave();
        assertThat(observersOfNotifications).isEmpty();
    }

    private void leave() {
        onFx(() -> ((Pane) stage.getScene().getRoot()).getChildren().clear());
        LayoutAwait.awaitPulses();
    }

    private void open() {
        onFx(() -> ((Pane) stage.getScene().getRoot()).getChildren().add(controller.getView().getRoot()));
        LayoutAwait.awaitPulses();
    }

    private static MuSigArbitrationCase arbitrationCase(int index) {
        return DisputeCaseTestData.arbitrationCase("trade-id-" + index, "HarnessSeller", "HarnessBuyer",
                new Observable<>(ArbitrationCaseState.OPEN), new Observable<>(false));
    }

    private static void onFx(Runnable task) {
        JavaFxToolkitExtension.runOnFxThread(task);
    }
}

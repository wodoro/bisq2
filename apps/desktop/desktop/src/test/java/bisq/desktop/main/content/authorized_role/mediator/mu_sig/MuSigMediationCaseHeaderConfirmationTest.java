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
import bisq.desktop.components.overlay.Overlay;
import bisq.desktop.main.content.authorized_role.DisputeCaseMenu;
import bisq.desktop.main.content.authorized_role.DisputeCaseTestData;
import bisq.desktop.testutil.JavaFxToolkitExtension;
import bisq.desktop.testutil.LayoutAwait;
import bisq.desktop.testutil.ViewSnapshots;
import bisq.i18n.Res;
import bisq.settings.DontShowAgainKey;
import bisq.settings.DontShowAgainService;
import bisq.settings.SettingsService;
import bisq.support.mediation.MediationCaseState;
import bisq.support.mediation.mu_sig.MuSigMediationCase;
import bisq.support.mediation.mu_sig.MuSigMediatorService;
import javafx.event.Event;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.Labeled;
import javafx.scene.control.MenuItem;
import javafx.scene.control.TextField;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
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

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

// The menu items which end the mediator's access to the chat or the case run only with the confirmation
@ExtendWith(JavaFxToolkitExtension.class)
@ResourceLock(value = "Transitions.settingsService", mode = ResourceAccessMode.READ_WRITE)
class MuSigMediationCaseHeaderConfirmationTest {
    private static final String LINK_NAME = "[HYPERLINK:https://example.com]";

    private final String remove = Res.get("authorizedRole.disputeActor.remove");
    private final String leave = Res.get("authorizedRole.disputeActor.leave");
    private final ServiceProvider serviceProvider = DisputeCaseTestData.serviceProvider();
    private final MuSigMediatorService mediatorService = mock(MuSigMediatorService.class);
    private final DontShowAgainService dontShowAgainService = mock(DontShowAgainService.class);
    private final Observable<MediationCaseState> state = new Observable<>(MediationCaseState.CLOSED);
    private final MuSigMediationCase mediationCase = DisputeCaseTestData.mediationCase("11111111-trade-id",
            "HarnessSeller", "HarnessBuyer", state, new Observable<>(false));
    private final MuSigMediationCase otherMediationCase = DisputeCaseTestData.mediationCase("22222222-trade-id",
            LINK_NAME, "HarnessBuyer", new Observable<>(MediationCaseState.CLOSED), new Observable<>(false));
    private final ObservableSet<MuSigMediationCase> mediationCases =
            new ObservableSet<>(Set.of(mediationCase, otherMediationCase));
    private final AtomicInteger numReOpened = new AtomicInteger();
    private MuSigMediationCaseHeader header;
    private DisputeCaseMenu menu;
    private MuSigMediationCaseListItem item, otherItem;
    private Stage stage;
    private List<Window> windowsBefore = List.of();

    @BeforeEach
    void setUp() {
        DisputeCaseTestData.setUpServices();
        SettingsService settingsService = mock(SettingsService.class);
        when(settingsService.getUseAnimations()).thenReturn(new Observable<>(false));
        when(serviceProvider.getSettingsService()).thenReturn(settingsService);
        when(serviceProvider.getDontShowAgainService()).thenReturn(dontShowAgainService);
        when(serviceProvider.getSupportService().getMuSigMediatorService()).thenReturn(mediatorService);
        when(mediatorService.getMediationCases()).thenReturn(mediationCases);
        // Switched off for the Bisq Easy mediator, or with an earlier version
        when(dontShowAgainService.showAgain(any(DontShowAgainKey.class))).thenReturn(false);
        when(dontShowAgainService.showAgain(anyString())).thenReturn(false);
        onFx(() -> {
            header = new MuSigMediationCaseHeader(serviceProvider, () -> {
            }, numReOpened::incrementAndGet, () -> {
            });
            item = new MuSigMediationCaseListItem(serviceProvider, mediationCase, Optional.empty());
            otherItem = new MuSigMediationCaseListItem(serviceProvider, otherMediationCase, Optional.empty());
            header.setMediationCaseListItem(item);
            menu = header.view().menu();
            StackPane owner = new StackPane(header.getRoot());
            stage = ViewSnapshots.show(owner, "bisq-content-bg", 1072, 700);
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
                if (item != null) {
                    item.onDeactivate();
                }
                if (otherItem != null) {
                    otherItem.onDeactivate();
                }
            });
        } finally {
            Overlay.primaryStageOwner = null;
            Overlay.settingsService = null;
            DisputeCaseTestData.resetServices();
        }
    }

    @Test
    void theCaseIsRemovedOnlyWithTheConfirmation() {
        fire(menu.getRemoveItem());
        assertQuestion("authorizedRole.mediator.remove.confirmation.headline", "authorizedRole.mediator.remove.confirmation");
        onFx(() -> popupButton(Res.get("action.cancel")).fire());
        assertNothingDone();

        fire(menu.getRemoveItem());
        onFx(() -> popupButton(remove).fire());
        assertCaseRemoved();
        assertThat(popupTexts()).isEmpty();
    }

    @Test
    void theMediatorLeavesTheChatOnlyWithTheConfirmation() {
        fire(menu.getLeaveItem());
        assertQuestion("authorizedRole.disputeActor.leave.confirmation.headline", "authorizedRole.mediator.leave.confirmation");
        onFx(() -> popupButton(Res.get("action.cancel")).fire());
        assertNothingDone();

        fire(menu.getLeaveItem());
        onFx(() -> popupButton(leave).fire());
        assertChatLeft();
        assertThat(popupTexts()).isEmpty();
    }

    @Test
    void theConfirmationCannotBeSwitchedOff() {
        for (MenuItem item : List.of(menu.getRemoveItem(), menu.getLeaveItem())) {
            fire(item);
            assertThat(popupNodes(".check-box")).isEmpty();
            onFx(() -> popupButton(Res.get("action.cancel")).fire());
        }

        verify(dontShowAgainService, never()).putDontShowAgain(anyString(), anyBoolean());
        verify(dontShowAgainService, never()).dontShowAgain(any(DontShowAgainKey.class));
    }

    @Test
    void cancelHasTheFocusAndTheActionIsRed() {
        for (var entry : Map.of(menu.getRemoveItem(), remove, menu.getLeaveItem(), leave).entrySet()) {
            fire(entry.getKey());
            onFx(() -> {
                Button cancel = popupButton(Res.get("action.cancel"));
                Button action = popupButton(entry.getValue());
                ViewSnapshots.writePopupIfRequested(cancel.getScene(), "mediation-case-confirmation-"
                        + (entry.getValue().equals(remove) ? "remove" : "leave"));
                assertThat(cancel.getScene().getFocusOwner()).isSameAs(cancel);
                assertThat(cancel.isDefaultButton()).isTrue();
                assertThat(action.isDefaultButton()).isFalse();
                assertThat(action.getStyleClass()).contains("red-button");
                cancel.fire();
            });
        }
    }

    @Test
    void enterNeverRunsTheAction() {
        for (var entry : Map.of(menu.getRemoveItem(), remove, menu.getLeaveItem(), leave).entrySet()) {
            fire(entry.getKey());
            onFx(() -> press(KeyCode.ENTER));
            assertThat(popupTexts()).isEmpty();

            fire(entry.getKey());
            onFx(() -> {
                popupButton(entry.getValue()).requestFocus();
                press(KeyCode.ENTER);
            });
            onFx(() -> popupButton(Res.get("action.cancel")).fire());
        }

        assertNothingDone();
    }

    @Test
    void spaceRunsTheActionWhichHasTheFocus() {
        fire(menu.getRemoveItem());
        onFx(() -> {
            popupButton(remove).requestFocus();
            press(KeyCode.SPACE);
        });

        assertCaseRemoved();
    }

    // A button can be pressed again while the popup fades out
    @Test
    void theActionRunsOnce() {
        fire(menu.getRemoveItem());
        onFx(() -> {
            Button action = popupButton(remove);
            action.fire();
            action.fire();
        });

        assertCaseRemoved();
    }

    // The popup is not modal, so the selection can change while it shows
    @Test
    void theConfirmationRemovesTheCaseForWhichItWasOpened() {
        fire(menu.getRemoveItem());
        onFx(() -> header.setMediationCaseListItem(otherItem));
        onFx(() -> popupButton(remove).fire());

        assertCaseRemoved();
        verify(mediatorService, never()).removeMediationCase(otherMediationCase);
    }

    @Test
    void theConfirmationLeavesTheChatOfTheCaseForWhichItWasOpened() {
        fire(menu.getLeaveItem());
        onFx(() -> header.setMediationCaseListItem(otherItem));
        onFx(() -> popupButton(leave).fire());

        assertChatLeft();
        verify(mediatorService, never()).leaveChat(otherMediationCase);
    }

    @Test
    void theMediatorLearnsThatACaseWhichIsNoLongerClosedIsNotRemoved() {
        fire(menu.getRemoveItem());
        onFx(() -> state.set(MediationCaseState.RE_OPENED));
        onFx(() -> popupButton(remove).fire());

        assertNothingDone();
        assertThat(popupTexts()).contains(Res.get("authorizedRole.disputeActor.remove.refused", "11111111"));
    }

    @Test
    void theMediatorLearnsThatTheChatOfACaseWhichIsNoLongerClosedIsNotLeft() {
        fire(menu.getLeaveItem());
        onFx(() -> state.set(MediationCaseState.RE_OPENED));
        onFx(() -> popupButton(leave).fire());

        assertNothingDone();
        assertThat(popupTexts()).contains(Res.get("authorizedRole.disputeActor.leave.refused", "11111111"));
    }

    // Two confirmations can show for the same case
    @Test
    void theMediatorLearnsThatTheCaseWasRemovedAlready() {
        fire(menu.getLeaveItem());
        onFx(() -> mediationCases.remove(mediationCase));
        onFx(() -> popupButton(leave).fire());

        assertNothingDone();
        assertThat(popupTexts()).contains(Res.get("authorizedRole.disputeActor.removed", "11111111"));
    }

    @Test
    void theCaseIsReOpenedOnlyWithTheConfirmation() {
        onFx(() -> header.view().closeButton().fire());
        assertQuestion("authorizedRole.mediator.reOpen.confirmation.headline", "authorizedRole.mediator.reOpen.confirmation");
        onFx(() -> {
            Button cancel = popupButton(Res.get("action.cancel"));
            ViewSnapshots.writePopupIfRequested(cancel.getScene(), "mediation-case-confirmation-re-open");
            assertThat(cancel.getScene().getFocusOwner()).isSameAs(cancel);
            cancel.fire();
        });
        verify(mediatorService, never()).reOpenMediationCase(any());

        onFx(() -> header.view().closeButton().fire());
        onFx(() -> header.setMediationCaseListItem(otherItem));
        onFx(() -> popupButton(Res.get("authorizedRole.mediator.reOpen")).fire());
        verify(mediatorService).reOpenMediationCase(mediationCase);
        verify(mediatorService, never()).reOpenMediationCase(otherMediationCase);
        assertThat(numReOpened).hasValue(1);
    }

    @Test
    void theMediatorLearnsThatTheCaseIsOpenAlready() {
        onFx(() -> header.view().closeButton().fire());
        onFx(() -> state.set(MediationCaseState.RE_OPENED));
        onFx(() -> popupButton(Res.get("authorizedRole.mediator.reOpen")).fire());

        verify(mediatorService, never()).reOpenMediationCase(any());
        assertThat(popupTexts()).contains(Res.get("authorizedRole.mediator.reOpen.refused", "11111111"));
        assertThat(numReOpened).hasValue(0);
    }

    // The search box has no action, so Enter would run the default button of the window
    @Test
    void enterInAnotherControlDoesNothingToTheCase() {
        TextField searchBox = new TextField();
        onFx(() -> {
            ((StackPane) stage.getScene().getRoot()).getChildren().add(searchBox);
            searchBox.requestFocus();
        });
        onFx(() -> Event.fireEvent(searchBox,
                new KeyEvent(KeyEvent.KEY_PRESSED, "", "", KeyCode.ENTER, false, false, false, false)));

        verify(mediatorService, never()).reOpenMediationCase(any());
        assertThat(popupTexts()).isEmpty();
    }

    // A trader can write the text of a link as its name
    @Test
    void theNameOfATraderIsNoLink() {
        onFx(() -> header.setMediationCaseListItem(otherItem));
        fire(menu.getRemoveItem());

        assertThat(popupNodes(".hyperlink")).isEmpty();
        assertThat(popupTexts()).contains(Res.get("authorizedRole.disputeActor.confirmation.traders",
                LINK_NAME, "HarnessBuyer"));
    }

    private void fire(MenuItem item) {
        assertThat(item.isVisible()).isTrue();
        onFx(item::fire);
    }

    private void assertNothingDone() {
        verify(mediatorService, never()).removeMediationCase(any());
        verify(mediatorService, never()).leaveChat(any());
    }

    private void assertCaseRemoved() {
        verify(mediatorService).removeMediationCase(mediationCase);
        verify(mediatorService, never()).leaveChat(any());
    }

    private void assertChatLeft() {
        verify(mediatorService).leaveChat(mediationCase);
        verify(mediatorService, never()).removeMediationCase(any());
    }

    private void assertQuestion(String headlineKey, String textKey) {
        assertThat(popupTexts()).contains(Res.get(headlineKey, "11111111"),
                Res.get("authorizedRole.disputeActor.confirmation.traders", "HarnessSeller", "HarnessBuyer"),
                Res.get(textKey));
    }

    private void press(KeyCode keyCode) {
        Node focusOwner = popupButton(Res.get("action.cancel")).getScene().getFocusOwner();
        Event.fireEvent(focusOwner, new KeyEvent(KeyEvent.KEY_PRESSED, "", "", keyCode, false, false, false, false));
        Event.fireEvent(focusOwner, new KeyEvent(KeyEvent.KEY_RELEASED, "", "", keyCode, false, false, false, false));
    }

    // Another test can leave windows behind
    private Stream<Window> newWindows() {
        return Window.getWindows().stream()
                .filter(window -> !windowsBefore.contains(window) && window.isShowing() && window.getScene() != null);
    }

    private Button popupButton(String text) {
        return newWindows()
                .flatMap(window -> window.getScene().getRoot().lookupAll(".button").stream())
                .filter(node -> node instanceof Button button && text.equals(button.getText()))
                .map(Button.class::cast)
                .findFirst()
                .orElseThrow();
    }

    private List<String> popupTexts() {
        return popupNodes(".label").stream()
                .filter(Labeled.class::isInstance)
                .map(node -> ((Labeled) node).getText())
                .filter(Objects::nonNull)
                .toList();
    }

    private List<Node> popupNodes(String selector) {
        List<Node> nodes = new ArrayList<>();
        onFx(() -> newWindows()
                .flatMap(window -> window.getScene().getRoot().lookupAll(selector).stream())
                .forEach(nodes::add));
        return nodes;
    }

    private static void onFx(Runnable task) {
        JavaFxToolkitExtension.runOnFxThread(task);
        WaitForAsyncUtils.waitForFxEvents();
        // A popup hides in the next render frame
        LayoutAwait.awaitPulses();
    }
}

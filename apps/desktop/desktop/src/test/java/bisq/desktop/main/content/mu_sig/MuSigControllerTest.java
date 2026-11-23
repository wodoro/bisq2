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

package bisq.desktop.main.content.mu_sig;

import bisq.chat.ChatChannelDomain;
import bisq.chat.notifications.ChatNotification;
import bisq.chat.notifications.ChatNotificationService;
import bisq.common.observable.Observable;
import bisq.desktop.ServiceProvider;
import bisq.desktop.common.Transitions;
import bisq.desktop.common.view.TabButton;
import bisq.desktop.navigation.NavigationTarget;
import bisq.desktop.testutil.JavaFxToolkitExtension;
import bisq.settings.SettingsService;
import javafx.application.Platform;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.parallel.ResourceAccessMode;
import org.junit.jupiter.api.parallel.ResourceLock;
import org.testfx.util.WaitForAsyncUtils;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

// The "My open trades" tab shows the number of unread MuSig trade chat notifications
@ExtendWith(JavaFxToolkitExtension.class)
@ResourceLock(value = "Transitions.settingsService", mode = ResourceAccessMode.READ_WRITE)
class MuSigControllerTest {
    private final Observable<ChatNotification> changedNotification = new Observable<>();
    private ChatNotificationService chatNotificationService;
    private MuSigController controller;
    private TabButton openTradesTab;
    private TabButton offerbookTab;

    @BeforeEach
    void setUp() {
        // The tab bar of the view animates its selection line
        SettingsService settingsService = mock(SettingsService.class);
        when(settingsService.getUseAnimations()).thenReturn(new Observable<>(false));
        Transitions.setSettingsService(settingsService);

        chatNotificationService = mock(ChatNotificationService.class);
        when(chatNotificationService.getChangedNotification()).thenReturn(changedNotification);
        ServiceProvider serviceProvider = mock(ServiceProvider.class, RETURNS_DEEP_STUBS);
        when(serviceProvider.getChatService().getChatNotificationService()).thenReturn(chatNotificationService);

        JavaFxToolkitExtension.runOnFxThread(() -> {
            controller = new MuSigController(serviceProvider);
            // The tab buttons of the view, replaced by mocks which record the badge count
            List<TabButton> tabButtons = controller.getModel().getTabButtons();
            tabButtons.clear();
            openTradesTab = tabButton(NavigationTarget.MU_SIG_OPEN_TRADES);
            offerbookTab = tabButton(NavigationTarget.MU_SIG_OFFERBOOK);
            tabButtons.add(openTradesTab);
            tabButtons.add(offerbookTab);
        });
    }

    @AfterEach
    void tearDown() {
        Transitions.setSettingsService(null);
    }

    @Test
    void theTabShowsTheCountAtActivation() {
        when(chatNotificationService.getNumNotifications(ChatChannelDomain.MU_SIG_OPEN_TRADES)).thenReturn(2L);

        JavaFxToolkitExtension.runOnFxThread(() -> controller.onActivate());

        verify(openTradesTab).setNumNotifications(2);
        verify(offerbookTab, never()).setNumNotifications(anyLong());
    }

    @Test
    void aChangedMuSigNotificationUpdatesTheTab() {
        JavaFxToolkitExtension.runOnFxThread(() -> controller.onActivate());
        when(chatNotificationService.getNumNotifications(ChatChannelDomain.MU_SIG_OPEN_TRADES)).thenReturn(1L);

        JavaFxToolkitExtension.runOnFxThread(() -> changedNotification.set(notification(ChatChannelDomain.MU_SIG_OPEN_TRADES)));

        verify(openTradesTab).setNumNotifications(1);
    }

    // The chat notification service publishes its changes on the thread which added the chat message, for example a
    // network thread. The tab is a node of the scene, so it must be updated on the JavaFX thread.
    @Test
    void aNotificationFromAnotherThreadUpdatesTheTabOnTheFxThread() {
        JavaFxToolkitExtension.runOnFxThread(() -> controller.onActivate());
        when(chatNotificationService.getNumNotifications(ChatChannelDomain.MU_SIG_OPEN_TRADES)).thenReturn(1L);
        List<Boolean> callsOnFxThread = new CopyOnWriteArrayList<>();
        doAnswer(invocation -> callsOnFxThread.add(Platform.isFxApplicationThread()))
                .when(openTradesTab).setNumNotifications(anyLong());
        ChatNotification notification = notification(ChatChannelDomain.MU_SIG_OPEN_TRADES);

        changedNotification.set(notification);
        WaitForAsyncUtils.waitForFxEvents();

        assertThat(Platform.isFxApplicationThread()).isFalse();
        assertThat(callsOnFxThread).containsExactly(true);
    }

    // TabButton hides its badge for 0, so a consumed notification leaves no stale number
    @Test
    void aConsumedNotificationSetsTheCountToZero() {
        when(chatNotificationService.getNumNotifications(ChatChannelDomain.MU_SIG_OPEN_TRADES)).thenReturn(1L);
        JavaFxToolkitExtension.runOnFxThread(() -> controller.onActivate());
        when(chatNotificationService.getNumNotifications(ChatChannelDomain.MU_SIG_OPEN_TRADES)).thenReturn(0L);
        clearInvocations(openTradesTab);

        JavaFxToolkitExtension.runOnFxThread(() -> changedNotification.set(notification(ChatChannelDomain.MU_SIG_OPEN_TRADES)));

        verify(openTradesTab).setNumNotifications(0);
    }

    @Test
    void aNotificationOfAnotherDomainDoesNotTouchTheTab() {
        JavaFxToolkitExtension.runOnFxThread(() -> controller.onActivate());
        clearInvocations(openTradesTab, chatNotificationService);

        JavaFxToolkitExtension.runOnFxThread(() -> changedNotification.set(notification(ChatChannelDomain.BISQ_EASY_OPEN_TRADES)));

        verify(openTradesTab, never()).setNumNotifications(anyLong());
    }

    @Test
    void afterDeactivationANotificationDoesNotTouchTheTab() {
        JavaFxToolkitExtension.runOnFxThread(() -> {
            controller.onActivate();
            controller.onDeactivate();
        });
        clearInvocations(openTradesTab);

        JavaFxToolkitExtension.runOnFxThread(() -> changedNotification.set(notification(ChatChannelDomain.MU_SIG_OPEN_TRADES)));

        verify(openTradesTab, never()).setNumNotifications(anyLong());
    }

    private static TabButton tabButton(NavigationTarget navigationTarget) {
        TabButton tabButton = mock(TabButton.class);
        when(tabButton.getNavigationTarget()).thenReturn(navigationTarget);
        return tabButton;
    }

    private static ChatNotification notification(ChatChannelDomain domain) {
        ChatNotification notification = mock(ChatNotification.class);
        when(notification.getChatChannelDomain()).thenReturn(domain);
        return notification;
    }
}

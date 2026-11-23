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

package bisq.desktop.common.view;

import bisq.chat.notifications.ChatNotification;
import bisq.chat.notifications.ChatNotificationService;
import bisq.common.observable.Observable;
import bisq.desktop.ServiceProvider;
import bisq.desktop.common.Transitions;
import bisq.desktop.common.threading.UIScheduler;
import bisq.desktop.main.content.mu_sig.MuSigController;
import bisq.desktop.navigation.NavigationTarget;
import bisq.desktop.testutil.JavaFxToolkitExtension;
import bisq.settings.SettingsService;
import javafx.scene.Scene;
import org.assertj.core.data.Offset;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.parallel.ResourceAccessMode;
import org.junit.jupiter.api.parallel.ResourceLock;
import org.testfx.util.WaitForAsyncUtils;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

// The green selection marker under the selected tab has the width of that tab, also when the badge of the tab shows
// or hides while the tab stays selected
@ExtendWith(JavaFxToolkitExtension.class)
@ResourceLock(value = "Transitions.settingsService", mode = ResourceAccessMode.READ_WRITE)
class TabViewSelectionMarkerTest {
    private static final long MARKER_DELAY_MS = 150;
    // An animation ends on its target up to the rounding of its interpolation
    private static final Offset<Double> WIDTH_TOLERANCE = Offset.offset(0.01);
    private final Observable<Boolean> useAnimations = new Observable<>(false);
    private MuSigController controller;
    private TabView<?, ?> view;
    private TabButton openTradesTab;
    private boolean isAttached;

    @BeforeEach
    void setUp() {
        SettingsService settingsService = mock(SettingsService.class);
        when(settingsService.getUseAnimations()).thenReturn(useAnimations);
        Transitions.setSettingsService(settingsService);

        ChatNotificationService chatNotificationService = mock(ChatNotificationService.class);
        when(chatNotificationService.getChangedNotification()).thenReturn(new Observable<ChatNotification>());
        ServiceProvider serviceProvider = mock(ServiceProvider.class, RETURNS_DEEP_STUBS);
        when(serviceProvider.getChatService().getChatNotificationService()).thenReturn(chatNotificationService);

        JavaFxToolkitExtension.runOnFxThread(() -> {
            controller = new MuSigController(serviceProvider);
            view = controller.getView();
            // A scene without a window gives CSS and layout but does not attach the view, so the test attaches it
            new Scene(view.getRoot(), 1440, 900);
            openTradesTab = view.tabActions().stream()
                    .filter(tabButton -> tabButton.getNavigationTarget() == NavigationTarget.MU_SIG_OPEN_TRADES)
                    .findAny()
                    .orElseThrow();
        });
    }

    // A detached view has no pending marker update, so the animation setting can go at once
    @AfterEach
    void tearDown() {
        if (isAttached) {
            JavaFxToolkitExtension.runOnFxThread(this::detach);
        }
        Transitions.setSettingsService(null);
    }

    @Test
    void theMarkerFollowsTheWidthOfTheSelectedTabWhenItsBadgeShowsAndHides() throws Exception {
        JavaFxToolkitExtension.runOnFxThread(this::attachWithTheOpenTradesTabSelected);
        double widthWithoutBadge = awaitMarkerOfTheSelectedTabWidth();

        JavaFxToolkitExtension.runOnFxThread(() -> {
            openTradesTab.setNumNotifications(1);
            layout();
        });
        assertThat(awaitMarkerOfTheSelectedTabWidth()).isGreaterThan(widthWithoutBadge);

        JavaFxToolkitExtension.runOnFxThread(() -> {
            openTradesTab.setNumNotifications(0);
            layout();
        });
        assertThat(awaitMarkerOfTheSelectedTabWidth()).isCloseTo(widthWithoutBadge, WIDTH_TOLERANCE);
    }

    // Animations are on by default. The badge shows right after the selection, before the marker update of the
    // selection ran, and the marker still ends with the width of the tab with its badge.
    @Test
    void withAnimationsTheMarkerEndsWithTheWidthOfTheTabWhoseBadgeShowedRightAfterItsSelection() throws Exception {
        useAnimations.set(true);
        double[] widthWithoutBadge = new double[1];
        JavaFxToolkitExtension.runOnFxThread(() -> {
            attachWithTheOpenTradesTabSelected();
            widthWithoutBadge[0] = openTradesTab.getWidth() - TabButton.BADGE_PADDING;
            openTradesTab.setNumNotifications(1);
            layout();
        });

        assertThat(awaitMarkerOfTheSelectedTabWidth()).isGreaterThan(widthWithoutBadge[0]);

        JavaFxToolkitExtension.runOnFxThread(() -> {
            openTradesTab.setNumNotifications(0);
            layout();
        });
        assertThat(awaitMarkerOfTheSelectedTabWidth()).isCloseTo(widthWithoutBadge[0], WIDTH_TOLERANCE);
    }

    // A width change requests a marker update which runs later. A view which is detached before that does not get it.
    @Test
    void aViewDetachedRightAfterAWidthChangeOfTheSelectedTabGetsNoMarkerUpdate() throws Exception {
        JavaFxToolkitExtension.runOnFxThread(this::attachWithTheOpenTradesTabSelected);
        awaitMarkerOfTheSelectedTabWidth();
        double[] markerWidthAtDetach = new double[1];
        double[] widthOfTheTabWithBadge = new double[1];

        JavaFxToolkitExtension.runOnFxThread(() -> {
            openTradesTab.setNumNotifications(1);
            layout();
            widthOfTheTabWithBadge[0] = openTradesTab.getWidth() - TabButton.BADGE_PADDING;
            markerWidthAtDetach[0] = view.selectionMarker().getPrefWidth();
            detach();
        });
        awaitLongerThanTheMarkerDelay();

        assertThat(widthOfTheTabWithBadge[0]).isGreaterThan(markerWidthAtDetach[0]);
        assertThat(WaitForAsyncUtils.asyncFx(() -> view.selectionMarker().getPrefWidth()).get())
                .isEqualTo(markerWidthAtDetach[0]);
    }

    private void attachWithTheOpenTradesTabSelected() {
        view.onViewAttachedInternal();
        isAttached = true;
        controller.getModel().getSelectedTabButton().set(openTradesTab);
        layout();
    }

    private void detach() {
        view.onViewDetachedInternal();
        isAttached = false;
    }

    // The marker is placed with a delay after a change, so the test waits until it has the width of the tab
    private double awaitMarkerOfTheSelectedTabWidth() throws Exception {
        WaitForAsyncUtils.waitFor(5, TimeUnit.SECONDS, () -> WaitForAsyncUtils.asyncFx(() -> {
            double tabWidth = openTradesTab.getWidth();
            double markerWidth = view.selectionMarker().getPrefWidth();
            return tabWidth > 0 && Math.abs(markerWidth - (tabWidth - TabButton.BADGE_PADDING)) <= WIDTH_TOLERANCE.value;
        }).get());
        return WaitForAsyncUtils.asyncFx(() -> view.selectionMarker().getPrefWidth()).get();
    }

    // A timer of the same kind as the marker update, started later and with a longer delay, runs after any marker
    // update requested before it
    private static void awaitLongerThanTheMarkerDelay() throws Exception {
        CompletableFuture<Void> passed = new CompletableFuture<>();
        JavaFxToolkitExtension.runOnFxThread(() ->
                UIScheduler.run(() -> passed.complete(null)).after(MARKER_DELAY_MS * 3));
        passed.get(5, TimeUnit.SECONDS);
        WaitForAsyncUtils.waitForFxEvents();
    }

    private void layout() {
        view.getRoot().applyCss();
        view.getRoot().layout();
    }
}

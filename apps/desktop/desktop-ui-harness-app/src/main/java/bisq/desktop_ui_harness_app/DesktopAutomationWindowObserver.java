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
 * FITNESS FOR A PARTICULAR PURPOSE. See the GNU Affero General Public License
 * for more details.
 *
 * You should have received a copy of the GNU Affero General Public License
 * along with Bisq. If not, see <http://www.gnu.org/licenses/>.
 */

package bisq.desktop_ui_harness_app;

import bisq.desktop.components.overlay.OverlayAutomationBinder;
import bisq.desktop.main.content.wallet.RestoreWalletPopupAutomationBinder;
import javafx.collections.ListChangeListener;
import javafx.scene.Parent;
import javafx.scene.Scene;
import javafx.stage.Window;

import java.util.List;

/**
 * Offers every window that starts showing to the window binders. Window.getWindows() holds the showing windows, so a
 * window is added once its scene is set; an overlay creates a new window each time it is shown. FX thread only.
 */
final class DesktopAutomationWindowObserver {
    private final List<DesktopAutomationWindowBinder> binders;
    private final ListChangeListener<Window> windowsListener = change -> {
        while (change.next()) {
            change.getAddedSubList().forEach(this::bind);
        }
    };

    DesktopAutomationWindowObserver() {
        this(defaultBinders());
    }

    // The generic overlay binder last: only the first matching binder binds a window
    static List<DesktopAutomationWindowBinder> defaultBinders() {
        return List.of(new RestoreWalletPopupAutomationBinder(), new OverlayAutomationBinder());
    }

    DesktopAutomationWindowObserver(List<DesktopAutomationWindowBinder> binders) {
        this.binders = List.copyOf(binders);
    }

    void start() {
        Window.getWindows().addListener(windowsListener);
        Window.getWindows().forEach(this::bind);
    }

    void stop() {
        Window.getWindows().removeListener(windowsListener);
    }

    private void bind(Window window) {
        Scene scene = window.getScene();
        if (scene != null && scene.getRoot() != null) {
            bind(scene.getRoot());
        }
    }

    void bind(Parent sceneRoot) {
        for (DesktopAutomationWindowBinder binder : binders) {
            if (binder.tryBind(sceneRoot)) {
                return;
            }
        }
    }
}

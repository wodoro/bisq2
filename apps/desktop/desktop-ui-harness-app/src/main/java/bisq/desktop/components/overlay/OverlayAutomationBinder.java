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

package bisq.desktop.components.overlay;

import bisq.desktop.automation.DesktopAutomationMetadata;
import bisq.desktop_ui_harness_app.DesktopAutomationWindowBinder;
import javafx.scene.Node;
import javafx.scene.Parent;
import javafx.scene.control.Button;

import java.util.List;
import java.util.Optional;
import java.util.stream.IntStream;
import java.util.stream.Stream;

/**
 * Any {@link Overlay} window which no more specific window binder took, such as a confirmation or a warning popup.
 * Its window is recognized by the overlay's root container (style class {@value #ROOT_STYLE_CLASS}). The default
 * button is the action button, or the close button of an overlay without action or with an action which must not be
 * run by mistake. The other buttons of its row are numbered from the left, from 1. The texts are not used, because
 * they depend on the locale.
 */
public final class OverlayAutomationBinder implements DesktopAutomationWindowBinder {
    static final String SCOPE = "popup";
    static final String ROOT_STYLE_CLASS = "overlay-bg";

    @Override
    public boolean tryBind(Parent sceneRoot) {
        List<Node> nodes = descendants(sceneRoot).toList();
        boolean isOverlay = nodes.stream().anyMatch(node -> node.getStyleClass().contains(ROOT_STYLE_CLASS));
        Optional<Button> defaultButton = nodes.stream()
                .filter(node -> node instanceof Button button && button.isDefaultButton())
                .map(Button.class::cast)
                .findFirst();
        if (!isOverlay || defaultButton.isEmpty()) {
            return false;
        }

        DesktopAutomationMetadata.setScope(sceneRoot, SCOPE);
        DesktopAutomationMetadata.setId(defaultButton.get(), "default-button");
        List<Node> otherButtons = defaultButton.get().getParent().getChildrenUnmodifiable().stream()
                .filter(node -> node instanceof Button && node != defaultButton.get())
                .toList();
        IntStream.range(0, otherButtons.size())
                .forEach(i -> DesktopAutomationMetadata.setId(otherButtons.get(i), "other-button-" + (i + 1)));
        return true;
    }

    private static Stream<Node> descendants(Node node) {
        if (node instanceof Parent parent) {
            return Stream.concat(Stream.of(node),
                    parent.getChildrenUnmodifiable().stream().flatMap(OverlayAutomationBinder::descendants));
        }
        return Stream.of(node);
    }
}

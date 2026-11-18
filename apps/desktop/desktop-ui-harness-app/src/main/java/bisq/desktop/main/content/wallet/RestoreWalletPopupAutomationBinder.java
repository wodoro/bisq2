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

package bisq.desktop.main.content.wallet;

import bisq.desktop.automation.DesktopAutomationMetadata;
import bisq.desktop.components.controls.MaterialPasswordField;
import bisq.desktop.components.controls.MaterialTextArea;
import bisq.desktop_ui_harness_app.DesktopAutomationWindowBinder;
import javafx.scene.Node;
import javafx.scene.Parent;
import javafx.scene.control.Button;

import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;

/**
 * {@link RestoreWalletPopup} is a popup, not a View, so the view observer never sees it. Its window is recognized by
 * its form, one seed words area and two password fields side by side, and by the overlay's default button. The
 * texts are not used, because they depend on the locale and i18n is not on the harness compile classpath. The ids
 * go on the inner text inputs, which receive the typed text and the key events.
 * <p>
 * RestoreWalletPopupLayoutTest in the desktop module (gated) keeps that structure. A future popup with the same form
 * would be bound as {@value #SCOPE} too; it needs a check here that tells the two apart.
 */
public final class RestoreWalletPopupAutomationBinder implements DesktopAutomationWindowBinder {
    static final String SCOPE = "restore-wallet";

    @Override
    public boolean tryBind(Parent sceneRoot) {
        List<Node> nodes = descendants(sceneRoot).toList();
        Optional<Parent> form = nodes.stream()
                .filter(Parent.class::isInstance)
                .map(Parent.class::cast)
                .filter(RestoreWalletPopupAutomationBinder::isRestoreForm)
                .findFirst();
        // The overlay's action button is the default button; the cancel button sits next to it
        Optional<Button> restoreButton = nodes.stream()
                .filter(node -> node instanceof Button button && button.isDefaultButton())
                .map(Button.class::cast)
                .findFirst();
        if (form.isEmpty() || restoreButton.isEmpty() || restoreButton.get().getParent() == null) {
            return false;
        }

        DesktopAutomationMetadata.setScope(sceneRoot, SCOPE);
        List<Node> fields = form.get().getChildrenUnmodifiable();
        fields.stream()
                .filter(MaterialTextArea.class::isInstance)
                .map(MaterialTextArea.class::cast)
                .findFirst()
                .ifPresent(area -> DesktopAutomationMetadata.setId(area.getTextInputControl(), "seed-words"));
        List<MaterialPasswordField> passwordFields = fields.stream()
                .filter(MaterialPasswordField.class::isInstance)
                .map(MaterialPasswordField.class::cast)
                .toList();
        DesktopAutomationMetadata.setId(passwordFields.get(0).getTextInputControl(), "password");
        DesktopAutomationMetadata.setId(passwordFields.get(1).getTextInputControl(), "confirm-password");
        DesktopAutomationMetadata.setId(restoreButton.get(), "restore");
        restoreButton.get().getParent().getChildrenUnmodifiable().stream()
                .filter(node -> node instanceof Button && node != restoreButton.get())
                .findFirst()
                .ifPresent(button -> DesktopAutomationMetadata.setId(button, "cancel"));
        return true;
    }

    private static boolean isRestoreForm(Parent parent) {
        List<Node> children = parent.getChildrenUnmodifiable();
        long textAreas = children.stream().filter(MaterialTextArea.class::isInstance).count();
        long passwordFields = children.stream().filter(MaterialPasswordField.class::isInstance).count();
        return textAreas == 1 && passwordFields == 2;
    }

    private static Stream<Node> descendants(Node node) {
        if (node instanceof Parent parent) {
            return Stream.concat(Stream.of(node),
                    parent.getChildrenUnmodifiable().stream().flatMap(RestoreWalletPopupAutomationBinder::descendants));
        }
        return Stream.of(node);
    }
}

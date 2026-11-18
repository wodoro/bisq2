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

package bisq.desktop_automation;

import javafx.application.Platform;
import javafx.embed.swing.JFXPanel;
import javafx.scene.Scene;
import javafx.scene.layout.Pane;
import javafx.stage.Popup;
import javafx.stage.Stage;
import javafx.stage.Window;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

class DesktopAutomationServerSceneOrderTest {
    @BeforeAll
    static void initJavaFxToolkit() {
        new JFXPanel();
        // Hiding the last window would otherwise stop the toolkit for the other tests of this JVM
        Platform.setImplicitExit(false);
    }

    @Test
    void theWindowShownLastComesFirstAndThePrimarySceneLast() throws Exception {
        List<Scene> scenes = onFxThread(() -> {
            Stage primary = stage();
            Stage overlay = stage();
            Stage popupOfOverlay = stage();
            Stage hidden = new Stage();
            hidden.setScene(new Scene(new Pane()));
            primary.show();
            overlay.show();
            popupOfOverlay.show();
            List<Scene> result = DesktopAutomationServer.topmostSceneFirst(
                    List.<Window>of(primary, overlay, popupOfOverlay, hidden), primary.getScene());
            assertThat(result).containsExactly(popupOfOverlay.getScene(), overlay.getScene(), primary.getScene());
            popupOfOverlay.hide();
            overlay.hide();
            primary.hide();
            return result;
        });

        assertThat(scenes).hasSize(3);
    }

    // A tooltip shown last must not become the screenshot: it comes after the overlay but stays in the index
    @Test
    void aPopupWindowComesAfterTheOtherWindows() throws Exception {
        List<Scene> scenes = onFxThread(() -> {
            Stage primary = stage();
            Stage overlay = stage();
            primary.show();
            overlay.show();
            Popup tooltipLike = new Popup();
            tooltipLike.getContent().add(new Pane());
            tooltipLike.show(overlay);
            List<Scene> result = DesktopAutomationServer.topmostSceneFirst(
                    List.<Window>of(primary, overlay, tooltipLike), primary.getScene());
            assertThat(result).containsExactly(overlay.getScene(), tooltipLike.getScene(), primary.getScene());
            tooltipLike.hide();
            overlay.hide();
            primary.hide();
            return result;
        });

        assertThat(scenes).hasSize(3);
    }

    private static Stage stage() {
        Stage stage = new Stage();
        stage.setScene(new Scene(new Pane(), 10, 10));
        return stage;
    }

    private static <T> T onFxThread(Callable<T> callable) throws Exception {
        CompletableFuture<T> result = new CompletableFuture<>();
        Platform.runLater(() -> {
            try {
                result.complete(callable.call());
            } catch (Throwable t) {
                result.completeExceptionally(t);
            }
        });
        return result.get(10, TimeUnit.SECONDS);
    }
}

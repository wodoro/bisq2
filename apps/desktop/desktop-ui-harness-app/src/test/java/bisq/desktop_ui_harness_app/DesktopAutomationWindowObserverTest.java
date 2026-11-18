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

import javafx.application.Platform;
import javafx.scene.Parent;
import javafx.scene.Scene;
import javafx.scene.layout.Pane;
import javafx.stage.Stage;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

class DesktopAutomationWindowObserverTest extends DesktopAutomationBinderTestSupport {
    @BeforeAll
    static void keepToolkitRunning() {
        // Hiding the last window would otherwise stop the toolkit for the other tests of this JVM
        Platform.setImplicitExit(false);
    }

    @Test
    void offersAWindowToTheBindersWhenItStartsShowing() throws Exception {
        List<Parent> offeredRoots = new ArrayList<>();
        DesktopAutomationWindowObserver observer = new DesktopAutomationWindowObserver(List.of(root -> {
            offeredRoots.add(root);
            return true;
        }));
        Pane root = new Pane();

        runOnFxThread(() -> {
            observer.start();
            Stage stage = new Stage();
            stage.setScene(new Scene(root));
            stage.show();
            stage.hide();
            observer.stop();
        });

        assertThat(offeredRoots).contains(root);
    }

    @Test
    void stopsAtTheFirstBinderThatRecognizesTheWindow() {
        List<String> calls = new ArrayList<>();
        DesktopAutomationWindowObserver observer = new DesktopAutomationWindowObserver(List.of(
                root -> {
                    calls.add("first");
                    return false;
                },
                root -> {
                    calls.add("second");
                    return true;
                },
                root -> {
                    calls.add("third");
                    return true;
                }));

        observer.bind(new Pane());

        assertThat(calls).containsExactly("first", "second");
    }

    private static void runOnFxThread(Runnable runnable) throws Exception {
        CompletableFuture<Void> done = new CompletableFuture<>();
        Platform.runLater(() -> {
            try {
                runnable.run();
                done.complete(null);
            } catch (Throwable t) {
                done.completeExceptionally(t);
            }
        });
        done.get(10, TimeUnit.SECONDS);
    }
}

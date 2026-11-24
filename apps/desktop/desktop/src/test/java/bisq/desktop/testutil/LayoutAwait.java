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

package bisq.desktop.testutil;

import javafx.animation.AnimationTimer;
import javafx.stage.Stage;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BooleanSupplier;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Waits for a layout which settles over several pulses, for example scroll bars and what depends on them. Must be
 * called on the test thread.
 */
public final class LayoutAwait {
    private static final int NUM_PULSES = 10;

    private LayoutAwait() {
    }

    // The condition is checked on the JavaFX application thread, each time after a layout
    public static void awaitLayout(Stage stage, BooleanSupplier condition) {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        AtomicBoolean isMet = new AtomicBoolean();
        while (!isMet.get() && System.nanoTime() < deadline) {
            JavaFxToolkitExtension.runOnFxThread(() -> {
                ViewSnapshots.layout(stage.getScene());
                isMet.set(condition.getAsBoolean());
            });
        }
        assertThat(isMet).as("The expected layout").isTrue();
    }

    // For a layout which a later pulse could still change: the condition also holds after some pulses, in which the test
    // forces no layout
    public static void awaitStableLayout(Stage stage, BooleanSupplier condition) {
        awaitLayout(stage, condition);
        awaitPulses();
        JavaFxToolkitExtension.runOnFxThread(() ->
                assertThat(condition.getAsBoolean()).as("The expected layout after some pulses").isTrue());
    }

    // Before a check that something does not show, as it could still come
    public static void awaitPulses() {
        CountDownLatch pulses = new CountDownLatch(NUM_PULSES);
        AnimationTimer timer = new AnimationTimer() {
            @Override
            public void handle(long now) {
                pulses.countDown();
            }
        };
        JavaFxToolkitExtension.runOnFxThread(timer::start);
        boolean elapsed;
        try {
            elapsed = pulses.await(10, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        } finally {
            JavaFxToolkitExtension.runOnFxThread(timer::stop);
        }
        assertThat(elapsed).as("The pulses").isTrue();
    }
}

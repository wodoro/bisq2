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

package bisq.desktop_ui_harness_app;

import bisq.application.State;
import bisq.common.observable.Observable;
import org.junit.jupiter.api.Test;

import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

class DesktopUiHarnessAppTest {
    // The fixture must add its offer once, also when the application reports APP_INITIALIZED again
    @Test
    void theFixtureRunsOnceWhenTheApplicationIsInitialized() {
        Observable<State> applicationState = new Observable<>(State.INITIALIZE_APP);
        AtomicInteger runs = new AtomicInteger();

        DesktopUiHarnessApp.runOnceWhenInitialized(applicationState, runs::incrementAndGet);
        assertThat(runs).hasValue(0);

        applicationState.set(State.APP_INITIALIZED);
        applicationState.set(State.FAILED);
        applicationState.set(State.APP_INITIALIZED);

        assertThat(runs).hasValue(1);
    }

    // The observer reports the current state at once, so a fixture registered late still runs
    @Test
    void theFixtureRunsAtOnceWhenTheApplicationIsInitializedAlready() {
        Observable<State> applicationState = new Observable<>(State.APP_INITIALIZED);
        AtomicInteger runs = new AtomicInteger();

        DesktopUiHarnessApp.runOnceWhenInitialized(applicationState, runs::incrementAndGet);

        assertThat(runs).hasValue(1);
    }

    // The fixture adds a made-up maker and offer; outside dev mode it must not (arch-r1-8)
    @Test
    void theFixtureAddsNothingOutsideDevMode() {
        AtomicInteger injections = new AtomicInteger();

        DesktopUiHarnessApp.injectInDevModeOnly(() -> false, injections::incrementAndGet);
        assertThat(injections).hasValue(0);

        DesktopUiHarnessApp.injectInDevModeOnly(() -> true, injections::incrementAndGet);
        assertThat(injections).hasValue(1);
    }

    // A failed injection is logged; it does not stop the harness
    @Test
    void aFailedInjectionDoesNotEscape() {
        assertThatCode(() -> DesktopUiHarnessApp.injectInDevModeOnly(() -> true, () -> {
            throw new IllegalStateException("no maker");
        })).doesNotThrowAnyException();
    }
}

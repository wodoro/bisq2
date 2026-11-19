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

import bisq.common.observable.Pin;
import bisq.common.observable.ReadOnlyObservable;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

// The open trade fixture opens one trade chat for the first profile; a kept observer would open another channel at
// every later identity switch (review WP-15c r2: architecture r2-3, test-engineer r2-2, HenrikJannsen r2-7)
class ObserveOnceTest {
    @Test
    void aValueWhichExistsAtRegistrationRunsTheTaskOnceAndRemovesTheObserver() {
        CountingObservable<String> observable = new CountingObservable<>("profile");
        List<String> runs = new ArrayList<>();

        ObserveOnce.runOnceWhen(observable, Objects::nonNull, runs::add);
        observable.set("other profile");

        assertThat(runs).containsExactly("profile");
        assertThat(observable.observerCount()).isZero();
    }

    @Test
    void aValueWhichIsSetLaterRunsTheTaskOnceAndRemovesTheObserver() {
        CountingObservable<String> observable = new CountingObservable<>(null);
        List<String> runs = new ArrayList<>();

        ObserveOnce.runOnceWhen(observable, Objects::nonNull, runs::add);
        assertThat(runs).isEmpty();
        assertThat(observable.observerCount()).isOne();

        observable.set("profile");
        observable.set("other profile");

        assertThat(runs).containsExactly("profile");
        assertThat(observable.observerCount()).isZero();
    }

    @Test
    void theObserverIsRemovedAlsoWhenTheTaskThrows() {
        CountingObservable<String> observable = new CountingObservable<>(null);

        ObserveOnce.runOnceWhen(observable, Objects::nonNull, value -> {
            throw new IllegalStateException("no channel");
        });

        assertThatThrownBy(() -> observable.set("profile")).isInstanceOf(IllegalStateException.class);
        assertThat(observable.observerCount()).isZero();
    }

    // Like bisq.common.observable.Observable, it calls a new observer at once, but it lets the test count the
    // observers and passes on an exception of an observer
    private static final class CountingObservable<T> implements ReadOnlyObservable<T> {
        private final List<Consumer<T>> observers = new CopyOnWriteArrayList<>();
        private T value;

        CountingObservable(T value) {
            this.value = value;
        }

        void set(T value) {
            this.value = value;
            observers.forEach(observer -> observer.accept(value));
        }

        int observerCount() {
            return observers.size();
        }

        @Override
        public T get() {
            return value;
        }

        @Override
        public Pin addObserver(Consumer<T> observer) {
            observers.add(observer);
            observer.accept(value);
            return () -> observers.remove(observer);
        }

        @Override
        public void removeObserver(Consumer<T> observer) {
            observers.remove(observer);
        }
    }
}

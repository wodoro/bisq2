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

import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.function.Predicate;

final class ObserveOnce {
    private ObserveOnce() {
    }

    // An observer runs at once with the current value, before addObserver returns its pin, and later on the thread
    // which sets a value. The task runs for the first value which meets the condition, and the observer is removed
    // after it in either case, also when the task throws. Unbinding a pin twice is harmless.
    static <T> void runOnceWhen(ReadOnlyObservable<T> observable, Predicate<T> condition, Consumer<T> task) {
        AtomicBoolean done = new AtomicBoolean();
        AtomicReference<Pin> pin = new AtomicReference<>();
        Pin added = observable.addObserver(value -> {
            if (condition.test(value) && done.compareAndSet(false, true)) {
                try {
                    task.accept(value);
                } finally {
                    Optional.ofNullable(pin.get()).ifPresent(Pin::unbind);
                }
            }
        });
        pin.set(added);
        if (done.get()) {
            added.unbind();
        }
    }
}

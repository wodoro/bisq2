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

package bisq.wallet;

import lombok.extern.slf4j.Slf4j;

import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;

/**
 * Runs one read at a time, as each answer can be large. A request while a read runs waits for the next read, which all
 * waiting requests share. It never joins the running one, whose answer may be older than the request.
 */
@Slf4j
final class SharedRead<T> {
    // Takes the deadline of the read
    private final Function<Duration, CompletableFuture<T>> read;
    // Guarded by this
    private boolean running;
    // Null if no request waits. Guarded by this
    private CompletableFuture<T> next;
    // The longest deadline of the waiting requests. Guarded by this
    private Duration nextDeadline;

    SharedRead(Function<Duration, CompletableFuture<T>> read) {
        this.read = read;
    }

    /**
     * A request which has to wait fails with a TimeoutException at its own deadline, which counts from the request.
     */
    CompletableFuture<T> request(Duration deadline) {
        synchronized (this) {
            if (running) {
                return waitForNext(deadline);
            }
            running = true;
        }
        CompletableFuture<T> result = new CompletableFuture<>();
        start(deadline, result);
        return result;
    }

    private CompletableFuture<T> waitForNext(Duration deadline) {
        if (next == null) {
            next = new CompletableFuture<>();
            nextDeadline = deadline;
        } else if (deadline.compareTo(nextDeadline) > 0) {
            nextDeadline = deadline;
        }
        return next.copy().orTimeout(deadline.toMillis(), TimeUnit.MILLISECONDS);
    }

    private void start(Duration deadline, CompletableFuture<T> result) {
        CompletableFuture<T> started;
        try {
            started = read.apply(deadline);
        } catch (Throwable e) {
            // Also an Error, for example as the memory is used up: otherwise no read would start again
            log.error("A read threw", e);
            started = CompletableFuture.failedFuture(e);
        }
        started.whenComplete((answer, failure) -> {
            if (failure == null) {
                result.complete(answer);
            } else {
                result.completeExceptionally(failure);
            }
            startNext();
        });
    }

    private void startNext() {
        CompletableFuture<T> result;
        Duration deadline;
        synchronized (this) {
            if (next == null) {
                running = false;
                return;
            }
            result = next;
            deadline = nextDeadline;
            next = null;
        }
        start(deadline, result);
    }
}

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

package bisq.trade.mu_sig;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.atomic.AtomicInteger;

import static java.util.concurrent.TimeUnit.MILLISECONDS;
import static java.util.concurrent.TimeUnit.SECONDS;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class MuSigTradeTaskLanesTest {
    private ExecutorService executor;
    private MuSigTradeTaskLanes lanes;

    @BeforeEach
    void setUp() {
        executor = Executors.newFixedThreadPool(4);
        lanes = new MuSigTradeTaskLanes(executor, 3);
    }

    @AfterEach
    void tearDown() {
        executor.shutdownNow();
    }

    @Test
    void tasksOfOneTradeRunOneAfterTheOtherInTheirOrder() throws Exception {
        List<Integer> order = new CopyOnWriteArrayList<>();
        AtomicInteger running = new AtomicInteger();
        AtomicInteger maxRunning = new AtomicInteger();
        for (int i = 0; i < 3; i++) {
            int index = i;
            lanes.submit("trade", () -> {
                maxRunning.accumulateAndGet(running.incrementAndGet(), Math::max);
                sleep(20);
                order.add(index);
                running.decrementAndGet();
            });
        }

        assertThat(lanes.awaitIdle(5_000)).isTrue();
        assertThat(order).containsExactly(0, 1, 2);
        assertThat(maxRunning.get()).isEqualTo(1);
    }

    // Before the lanes, one worker ran the tasks of all trades, so a hung daemon call of one trade held the others
    @Test
    void blockedTaskOfOneTradeDoesNotHoldTheTasksOfAnotherTrade() throws Exception {
        CountDownLatch release = new CountDownLatch(1);
        CountDownLatch otherTradeRan = new CountDownLatch(1);
        lanes.submit("slow-trade", () -> await(release));

        lanes.submit("other-trade", otherTradeRan::countDown);

        assertThat(otherTradeRan.await(5, SECONDS)).isTrue();
        release.countDown();
        assertThat(lanes.awaitIdle(5_000)).isTrue();
    }

    // step-failures.md rule 21: the lanes share the workers of the trade service, so once every worker waits, for
    // example for a daemon which does not answer, a task of any other trade waits for a worker
    @Test
    void whenEveryWorkerOfTheServiceWaitsATaskOfAnotherTradeWaitsForAWorker() throws Exception {
        ExecutorService serviceWorkers = Executors.newFixedThreadPool(MuSigTradeService.TRADE_TASK_WORKERS);
        try {
            MuSigTradeTaskLanes serviceLanes = new MuSigTradeTaskLanes(serviceWorkers, MuSigTradeService.TRADE_TASK_CAPACITY);
            CountDownLatch release = new CountDownLatch(1);
            CountDownLatch allWaiting = new CountDownLatch(MuSigTradeService.TRADE_TASK_WORKERS);
            CountDownLatch otherTradeRan = new CountDownLatch(1);
            for (int i = 0; i < MuSigTradeService.TRADE_TASK_WORKERS; i++) {
                serviceLanes.submit("waiting-trade-" + i, () -> {
                    allWaiting.countDown();
                    await(release);
                });
            }
            assertThat(allWaiting.await(5, SECONDS)).isTrue();

            serviceLanes.submit("other-trade", otherTradeRan::countDown);

            assertThat(otherTradeRan.await(200, MILLISECONDS)).as("no worker is free").isFalse();
            release.countDown();
            assertThat(otherTradeRan.await(5, SECONDS)).isTrue();
            assertThat(serviceLanes.awaitIdle(5_000)).isTrue();
        } finally {
            serviceWorkers.shutdownNow();
        }
    }

    @Test
    void releasedLaneRunsTheNextTaskOfTheTradeWhileTheReleasingTaskWaits() throws Exception {
        CountDownLatch release = new CountDownLatch(1);
        CountDownLatch nextRan = new CountDownLatch(1);
        CountDownLatch released = new CountDownLatch(1);
        lanes.submit("trade", () -> {
            MuSigTradeTaskLanes.releaseCurrentLane();
            released.countDown();
            await(release);
        });
        assertThat(released.await(5, SECONDS)).isTrue();

        lanes.submit("trade", nextRan::countDown);

        assertThat(nextRan.await(5, SECONDS)).isTrue();
        assertThat(lanes.awaitIdle(50)).as("the releasing task still runs").isFalse();
        release.countDown();
        assertThat(lanes.awaitIdle(5_000)).isTrue();
    }

    @Test
    void releaseStartsTheWaitingTaskOfTheTrade() throws Exception {
        CountDownLatch release = new CountDownLatch(1);
        CountDownLatch queued = new CountDownLatch(1);
        CountDownLatch nextRan = new CountDownLatch(1);
        lanes.submit("trade", () -> {
            await(queued);
            MuSigTradeTaskLanes.releaseCurrentLane();
            await(release);
        });
        lanes.submit("trade", nextRan::countDown);
        queued.countDown();

        assertThat(nextRan.await(5, SECONDS)).isTrue();
        release.countDown();
        assertThat(lanes.awaitIdle(5_000)).isTrue();
    }

    @Test
    void releaseOutsideOfALaneTaskDoesNothing() {
        MuSigTradeTaskLanes.releaseCurrentLane();
    }

    @Test
    void waitingTasksAboveTheCapacityAreRejected() throws Exception {
        CountDownLatch release = new CountDownLatch(1);
        lanes.submit("trade", () -> await(release));
        for (int i = 0; i < 3; i++) {
            lanes.submit("trade", () -> {
            });
        }

        assertThat(lanes.hasCapacity()).isFalse();
        assertThatThrownBy(() -> lanes.submit("trade", () -> {
        })).isInstanceOf(RejectedExecutionException.class);
        release.countDown();
        assertThat(lanes.awaitIdle(5_000)).isTrue();
        assertThat(lanes.hasCapacity()).isTrue();
    }

    @Test
    void rejectedStartOfALaneIsPassedToTheCaller() {
        executor.shutdown();

        assertThatThrownBy(() -> lanes.submit("trade", () -> {
        })).isInstanceOf(RejectedExecutionException.class);
    }

    @Test
    void failedTaskDoesNotStopTheLane() throws Exception {
        CountDownLatch nextRan = new CountDownLatch(1);
        lanes.submit("trade", () -> {
            throw new IllegalStateException("failed task");
        });
        lanes.submit("trade", nextRan::countDown);

        assertThat(nextRan.await(5, SECONDS)).isTrue();
        assertThat(lanes.awaitIdle(5_000)).isTrue();
    }

    private static void await(CountDownLatch latch) {
        try {
            assertThat(latch.await(10, SECONDS)).isTrue();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static void sleep(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}

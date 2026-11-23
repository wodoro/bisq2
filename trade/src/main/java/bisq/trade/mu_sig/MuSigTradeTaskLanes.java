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

import com.google.common.annotations.VisibleForTesting;
import lombok.extern.slf4j.Slf4j;

import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;

/**
 * Runs the tasks of one trade one after the other, in the order of their submission, and the tasks of other trades in
 * parallel on a shared pool (step-failures.md rule 21). A slow daemon call so holds only the lane of its own trade.
 * A task which waits for the daemon can release its lane with {@link #releaseCurrentLane()}: the later tasks of its
 * trade then run on another worker while it waits, and the protocol of the trade orders their effects.
 */
@Slf4j
public final class MuSigTradeTaskLanes {
    private static final ThreadLocal<RunningTask> CURRENT = new ThreadLocal<>();

    private final Executor executor;
    private final int capacity;
    // Guarded by this
    private final Map<String, Lane> laneByKey = new HashMap<>();
    // The tasks which wait in a lane, bounded by the capacity
    private int queued;
    // The tasks which wait or run
    private int pending;

    MuSigTradeTaskLanes(Executor executor, int capacity) {
        this.executor = executor;
        this.capacity = capacity;
    }

    /**
     * @throws RejectedExecutionException if the lanes hold their capacity of waiting tasks, or if the executor
     *                                    rejected the start of a lane
     */
    synchronized void submit(String key, Runnable task) {
        Lane lane = laneByKey.get(key);
        if (lane != null) {
            if (queued >= capacity) {
                throw new RejectedExecutionException("The trade task lanes hold " + capacity + " waiting tasks");
            }
            lane.tasks.add(task);
            queued++;
            pending++;
            return;
        }
        Lane newLane = new Lane(key);
        executor.execute(() -> drain(newLane, task));
        laneByKey.put(key, newLane);
        pending++;
    }

    /**
     * Whether a task of the trade waits behind the one which runs. Takes only the monitor of the lanes, so a caller may
     * hold the monitor of a protocol.
     */
    synchronized boolean hasWaitingTasks(String key) {
        return countWaitingTasks(key) > 0;
    }

    @VisibleForTesting
    synchronized int countWaitingTasks(String key) {
        Lane lane = laneByKey.get(key);
        return lane == null ? 0 : lane.tasks.size();
    }

    synchronized boolean hasCapacity() {
        return queued < capacity;
    }

    /**
     * Waits until no task waits or runs. For tests, which check the result of their tasks.
     *
     * @return false if the timeout passed first
     */
    synchronized boolean awaitIdle(long timeoutMillis) throws InterruptedException {
        long deadline = System.currentTimeMillis() + timeoutMillis;
        while (pending > 0) {
            long left = deadline - System.currentTimeMillis();
            if (left <= 0) {
                return false;
            }
            wait(left);
        }
        return true;
    }

    /**
     * Lets the later tasks of the lane of the calling task run on other workers from now on, while the calling task
     * goes on. Does nothing outside of a lane task, or if the executor rejects the new start of the lane: the lane
     * then waits for the calling task as before.
     */
    public static void releaseCurrentLane() {
        RunningTask running = CURRENT.get();
        if (running != null) {
            running.lanes.release(running);
        }
    }

    private void drain(Lane lane, Runnable first) {
        Runnable task = first;
        while (task != null) {
            RunningTask running = new RunningTask(this, lane);
            CURRENT.set(running);
            try {
                task.run();
            } catch (Throwable throwable) {
                log.error("Error handling task for trade {}", lane.key, throwable);
            } finally {
                CURRENT.remove();
            }
            synchronized (this) {
                pending--;
                if (running.released) {
                    task = null;
                } else {
                    task = lane.tasks.poll();
                    if (task == null) {
                        laneByKey.remove(lane.key);
                    } else {
                        queued--;
                    }
                }
                if (pending == 0) {
                    notifyAll();
                }
            }
        }
    }

    private synchronized void release(RunningTask running) {
        if (running.released) {
            return;
        }
        Lane lane = running.lane;
        Runnable next = lane.tasks.peek();
        if (next != null) {
            try {
                executor.execute(() -> drain(lane, next));
            } catch (RejectedExecutionException e) {
                log.warn("The executor rejected the next task of trade {}. It waits for the running task.", lane.key);
                return;
            }
            lane.tasks.poll();
            queued--;
        } else {
            // The next task of the trade starts a new lane
            laneByKey.remove(lane.key);
        }
        running.released = true;
    }

    private static final class Lane {
        private final String key;
        private final ArrayDeque<Runnable> tasks = new ArrayDeque<>();

        private Lane(String key) {
            this.key = key;
        }
    }

    private static final class RunningTask {
        private final MuSigTradeTaskLanes lanes;
        private final Lane lane;
        // Guarded by lanes
        private boolean released;

        private RunningTask(MuSigTradeTaskLanes lanes, Lane lane) {
            this.lanes = lanes;
            this.lane = lane;
        }
    }
}

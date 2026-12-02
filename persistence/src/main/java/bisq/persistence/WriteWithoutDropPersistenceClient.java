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

package bisq.persistence;

import bisq.common.timer.Scheduler;
import bisq.common.util.ExceptionUtil;
import bisq.common.util.StringUtils;
import com.google.common.annotations.VisibleForTesting;
import lombok.Getter;
import lombok.extern.slf4j.Slf4j;

import javax.annotation.Nullable;
import java.nio.file.Path;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Supplier;

import static com.google.common.base.Preconditions.checkNotNull;

/**
 * A persistence client which never drops a call to {@link #persist()}. A call while no write runs or waits starts a
 * write. A call while a write runs or waits joins the one waiting write, which starts when the running write ends. So
 * at most one write runs and one waits, and a burst of calls causes at most two writes. The future of a call completes
 * with {@code true} only after a write succeeded whose copy of the store was taken after the call.
 * <p>
 * Two writes start at least {@link #getMinWriteIntervalInMs()} apart. A write which would start earlier waits for the
 * rest of the interval, and the calls meanwhile join it. A caller such as the peer of a trade, whose messages each ask
 * for a write, so cannot cause more than one write of the whole store per interval, as with the rate limit of
 * {@link RateLimitedPersistenceClient}, but without dropping the state of a call.
 * <p>
 * The copy of the store is taken when its write starts: on the calling thread for an idle call outside the interval,
 * on the thread which ends the previous write, normally the persistence thread, or on the thread of the timer which
 * ends the interval. So this client is only for stores whose
 * {@link PersistableStore#getClone()} is a thread-safe shallow copy: the copy fixes which elements the store holds,
 * and the write serializes the live elements later.
 * <p>
 * No lock is shared with a caller, for example the monitor of a trade protocol. A private monitor guards only the
 * state of the client and is not held while the client copies the store, submits a write, completes a future or runs
 * code of a caller. A second private lock is held only from the copy of the store to the submit of its write, so that
 * the persistence thread gets the copies in the order in which they were taken. It covers no wait for a write and no
 * code of a caller, only the copy, which may take the store's own lock, and the submit. So a call under a monitor of
 * the caller returns without waiting for a write.
 * <p>
 * A subclass which must know the written copy or wait for its write uses {@link #persistOrdered()} instead of a write
 * of its own, so that this write is ordered with the writes of the client and with the write at shutdown.
 * <p>
 * A failed write or copy keeps the state as unsaved, and a later successful write clears it. A failed copy ends its
 * write also when it throws an {@link Error}, which the client passes on. The shutdown hook writes
 * the store when the state is unsaved or a write of the client or of {@link #persistOrdered()} runs or waits: the JVM
 * does not wait for the persistence thread, so a running write may not end. The hook submits its copy to the
 * persistence thread and waits for it, so that it follows every write of this client whose copy was taken before,
 * also one which still waits there. After a timeout of that wait it writes on its own thread, and an older queued
 * write can then still follow it. As with {@link RateLimitedPersistenceClient}, a kill or a crash skips the hook.
 * <p>
 * Prefer {@link RateLimitedPersistenceClient} for data whose loss after a change is not critical and which changes
 * often, as that client skips writes. Use this one when a change must reach the disk without a later change, for
 * example the state of a trade (docs/specifications/persistence/store-write-results.md).
 */
@Slf4j
public abstract class WriteWithoutDropPersistenceClient<T extends PersistableStore<T>> implements PersistenceClient<T> {
    private static final long MIN_WRITE_INTERVAL_MS = 1000;
    // As the bounded write of the deposit signing marker in the MuSig trade service
    private static final long SHUTDOWN_WRITE_TIMEOUT_MS = 10_000;

    private final Object monitor = new Object();
    // Held from the copy of the store to the submit of its write, never with monitor. Without it, a write whose copy
    // is taken but not yet submitted could be queued behind the newer copy of the shutdown hook.
    private final Object submitOrder = new Object();
    // Guarded by monitor. True from the first call of a write until no write runs and none waits.
    private boolean writing;
    // Guarded by monitor. The future of the next write, which the calls join until it starts. Each call gets a
    // dependent copy of it.
    @Nullable
    private CompletableFuture<Boolean> waitingWrite;
    // Guarded by monitor. The nanoTime() of the start of the last write, if a write started
    private boolean hasWriteStarted;
    private long lastWriteStartNanos;
    // Guarded by monitor. The writes of persistOrdered which are submitted or about to be, and not yet ended
    private int orderedWritesInFlight;
    @Getter
    private volatile boolean unsaved;

    public WriteWithoutDropPersistenceClient() {
        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            Persistence<T> persistence = getPersistence();
            if (persistence == null) {
                return;
            }
            Path storePath = persistence.getStorePath();
            if (storePath != null) {
                Thread.currentThread().setName("WriteWithoutDropPersistenceClient.shutdownHook-" +
                        StringUtils.truncate(storePath, 8));
            }
            persistOnShutdown();
        }));
    }

    @Override
    public CompletableFuture<Boolean> persist() {
        CompletableFuture<Boolean> joined;
        boolean wasIdle;
        synchronized (monitor) {
            wasIdle = !writing;
            writing = true;
            if (waitingWrite == null) {
                waitingWrite = new CompletableFuture<>();
            }
            // A copy, so that a caller which completes or cancels its future does not change it for the others
            joined = waitingWrite.copy();
        }
        if (wasIdle) {
            startWaitingWriteAfterInterval();
        }
        return joined;
    }

    /**
     * Whether a write of this client runs or waits, also for the end of the write interval. A test which checks that a
     * step asks for no write uses it, as a write within the interval starts after such a check. Public only because
     * those tests are in other modules; production code must not branch on it, as the answer can change right after
     * the call. It is not part of {@link PersistenceClient}.
     */
    @VisibleForTesting
    public boolean isWritePending() {
        synchronized (monitor) {
            return writing;
        }
    }

    /**
     * The minimum time between the starts of two writes. A subclass can change it, for example a test to 0.
     */
    protected long getMinWriteIntervalInMs() {
        return MIN_WRITE_INTERVAL_MS;
    }

    /**
     * Runs the task once after the delay, on another thread. A test replaces it to run the task itself.
     */
    @VisibleForTesting
    protected void scheduleWaitingWrite(Runnable task, long delayMs) {
        Scheduler.run(task)
                .host(this)
                .runnableName("startWaitingWrite")
                .after(delayMs);
    }

    /**
     * The clock of the write interval. A test replaces it to move the time without waiting.
     */
    @VisibleForTesting
    protected long nanoTime() {
        return System.nanoTime();
    }

    // Called once for each waiting write: by the call which found the client idle, or by the end of the running write
    private void startWaitingWriteAfterInterval() {
        long minWriteIntervalMs = getMinWriteIntervalInMs();
        long now = nanoTime();
        long delayMs;
        synchronized (monitor) {
            long elapsedMs = TimeUnit.NANOSECONDS.toMillis(now - lastWriteStartNanos);
            delayMs = hasWriteStarted ? Math.max(0, minWriteIntervalMs - elapsedMs) : 0;
        }
        if (delayMs == 0) {
            startWaitingWrite();
            return;
        }
        try {
            // The waiting write stays in its slot meanwhile, so that later calls join it and the shutdown hook
            // writes it
            scheduleWaitingWrite(this::startWaitingWrite, delayMs);
        } catch (RuntimeException | Error e) {
            // Without the timer nothing starts the waiting write, so it starts now, before the log line, which can
            // fail as well when the JVM is out of memory. An Error, for example when the JVM cannot create the thread
            // of the timer, is passed on, as for a failed copy.
            startWaitingWrite();
            log.warn("Scheduling the write of the store {} failed, so it started at once. Cause: {}",
                    getStorePathForLog(), ExceptionUtil.getSafeStackTraceAsString(e));
            if (e instanceof Error error) {
                throw error;
            }
        }
    }

    private void startWaitingWrite() {
        long now = nanoTime();
        CompletableFuture<Boolean> result;
        synchronized (monitor) {
            // Only this method takes the waiting write, and it runs once for each
            result = checkNotNull(waitingWrite, "waitingWrite must not be null");
            waitingWrite = null;
            hasWriteStarted = true;
            lastWriteStartNanos = now;
        }
        startWrite(result);
    }

    // The waiting write left its slot, so a new call joins the next write, and the copy is newer than each call which
    // result serves
    private void startWrite(CompletableFuture<Boolean> result) {
        CompletableFuture<Void> write = null;
        try {
            synchronized (submitOrder) {
                T copy = getPersistableStore().getClone();
                write = getPersistence().persistAsync(copy);
            }
        } catch (RuntimeException e) {
            // The message of the cause can contain values of the store, so the log contains only its type and stack
            // trace. Persistence.persist logs a failed write itself.
            log.error("Copying the store {} or starting its write failed. Cause: {}", getStorePathForLog(),
                    ExceptionUtil.getSafeStackTraceAsString(e));
        } finally {
            // Also for an Error, which is not caught, so that the client never stays in a write which does not run
            if (write == null) {
                endWrite(result, false);
            }
        }
        if (write != null) {
            write.whenComplete((nil, throwable) -> endWrite(result, throwable == null));
        }
    }

    @Nullable
    private Path getStorePathForLog() {
        Persistence<T> persistence = getPersistence();
        return persistence == null ? null : persistence.getStorePath();
    }

    private void endWrite(CompletableFuture<Boolean> result, boolean success) {
        // Writes of this client run one at a time, so the result of the last one decides
        unsaved = !success;
        boolean hasWaitingWrite;
        synchronized (monitor) {
            hasWaitingWrite = waitingWrite != null;
            writing = hasWaitingWrite;
        }
        result.complete(success);
        if (hasWaitingWrite) {
            startWaitingWriteAfterInterval();
        }
    }

    /**
     * Writes a copy of the store at once, outside the waiting write of {@link #persist()}, and completes with the
     * written copy. The copy and its submit are ordered with the writes of the client and with the write at shutdown:
     * a copy of the client taken before this one is written before it, and the write at shutdown runs and waits for
     * this write while it runs or waits. The copy and the submit run under a lock of the client, so a caller which
     * needs its copy under a lock of its own, for example the monitor of a trade protocol, calls this method under
     * that lock, never this method first and then that lock. It does not wait for the write, but it can wait for a
     * copy and a submit of each ordered write which another thread started before it.
     */
    protected final CompletableFuture<T> persistOrdered() {
        synchronized (monitor) {
            orderedWritesInFlight++;
        }
        T copy = null;
        CompletableFuture<Void> write = null;
        try {
            synchronized (submitOrder) {
                copy = getPersistableStore().getClone();
                write = getPersistence().persistAsync(copy);
            }
        } finally {
            // Also for an Error, so that the hook does not count a write which never runs
            if (write == null) {
                endOrderedWrite();
            }
        }
        T written = copy;
        // The count ends before the caller's actions on the result, so a write which the caller asks for then
        // counts as a write of the client
        return write.whenComplete((nil, throwable) -> endOrderedWrite())
                .thenApply(nil -> written);
    }

    private void endOrderedWrite() {
        synchronized (monitor) {
            orderedWritesInFlight--;
        }
    }

    @VisibleForTesting
    void persistOnShutdown() {
        boolean isWritePending;
        synchronized (monitor) {
            // A running write may not end before the JVM does, as the persistence thread does not keep the JVM alive
            isWritePending = unsaved || writing || orderedWritesInFlight > 0;
        }
        if (!isWritePending) {
            return;
        }
        try {
            Persistence<T> persistence = getPersistence();
            T copy;
            CompletableFuture<Void> write;
            synchronized (submitOrder) {
                copy = getPersistableStore().getClone();
                try {
                    // The persistence thread writes in the order of submission, and a write of this client can still
                    // wait there, behind the writes of other stores. A write on this thread would come before it, and
                    // that older copy would then replace the copy of the hook.
                    write = persistence.persistAsync(copy);
                } catch (RejectedExecutionException e) {
                    write = null;
                }
            }
            if (write == null) {
                // The persistence thread takes no more writes. Writes which it queued before can still follow this
                // one. Unreachable today, as Persistence never shuts its executor down.
                persistOnThisThread(persistence, copy);
                return;
            }
            try {
                write.get(getShutdownWriteTimeoutInMs(), TimeUnit.MILLISECONDS);
                // Also over a client write which failed meanwhile: the copy of the hook is newer, and the flag is not
                // read after the hook
                unsaved = false;
            } catch (TimeoutException e) {
                // The persistence thread is stuck, for example on another store. The JVM does not wait for it, so the
                // hook writes on its own thread. This write is not provably the last one: if the persistence thread
                // goes on, it writes the older copies queued before the queued copy of the hook, and if the JVM ends
                // between them, an older copy stays on disk. The hook cannot wait for the stuck thread.
                // If the thread is stuck in a write of this store, this write waits for the lock of the file writer
                // without a bound, so the bound covers only the wait for the persistence thread.
                log.warn("The write of the store {} at shutdown waited {} ms for the persistence thread, so it " +
                        "writes on the thread of the shutdown hook", getStorePathForLog(), getShutdownWriteTimeoutInMs());
                persistOnThisThread(persistence, copy);
            } catch (ExecutionException e) {
                // Persistence.persist has logged the failed write without store content
                unsaved = true;
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                unsaved = true;
            }
        } catch (RuntimeException e) {
            // The default handler of the shutdown hook thread would print the messages of all causes, which can
            // contain values of the store
            unsaved = true;
        }
    }

    /**
     * How long the write at shutdown waits for the writes which the persistence thread runs before it. It does not
     * bound the write on the thread of the hook which follows a timeout: that write waits for a write of the same
     * store which still runs. A test can shorten it.
     */
    @VisibleForTesting
    protected long getShutdownWriteTimeoutInMs() {
        return SHUTDOWN_WRITE_TIMEOUT_MS;
    }

    private void persistOnThisThread(Persistence<T> persistence, T copy) {
        try {
            persistence.persist(copy);
            unsaved = false;
        } catch (RuntimeException e) {
            // Persistence.persist has logged the failed write without store content
            unsaved = true;
        }
    }
}

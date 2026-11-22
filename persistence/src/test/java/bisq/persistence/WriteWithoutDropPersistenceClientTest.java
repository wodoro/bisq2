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

import bisq.persistence.backup.MaxBackupSize;
import bisq.persistence.backup.RestoreService;
import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.slf4j.LoggerFactory;

import javax.annotation.Nullable;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.ConcurrentModificationException;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.spy;

/**
 * The persistence double records the content of a copy when the test runs its write, as a real write serializes the
 * store only then. The tests complete the writes, so they control every interleaving without sleeps.
 */
class WriteWithoutDropPersistenceClientTest {
    private static final long TIMEOUT_SECONDS = 10;

    @TempDir
    Path tempDir;

    // 1
    @Test
    void anIdleCallStartsOneWriteWhichCompletesItsFuture() {
        ControlledClient client = new ControlledClient(tempDir);

        CompletableFuture<Boolean> result = client.persist();

        assertEquals(1, client.persistence.writes.size());
        assertFalse(result.isDone());
        client.persistence.run(0);
        assertTrue(result.join());
        assertFalse(client.isUnsaved());
    }

    // 2
    @Test
    void aCallDuringAWriteIsServedByALaterWriteWithTheChangeBeforeTheCall() {
        ControlledClient client = new ControlledClient(tempDir);
        client.store.getTimestampsByProfileId().put("A", 1L);
        CompletableFuture<Boolean> first = client.persist();

        client.store.getTimestampsByProfileId().put("B", 2L);
        CompletableFuture<Boolean> second = client.persist();

        assertEquals(1, client.persistence.writes.size());
        assertEquals(Map.of("A", 1L), client.persistence.run(0));
        assertTrue(first.join());
        assertFalse(second.isDone());
        assertEquals(Map.of("A", 1L, "B", 2L), client.persistence.run(1));
        assertTrue(second.join());
    }

    // The same calls on the rate limited client: the second call is dropped, and no write contains B
    @Test
    void theRateLimitedClientDropsTheCallDuringAWrite() {
        RateLimitedControlledClient client = new RateLimitedControlledClient(tempDir);
        client.store.getTimestampsByProfileId().put("A", 1L);
        CompletableFuture<Boolean> first = client.persist();

        client.store.getTimestampsByProfileId().put("B", 2L);
        CompletableFuture<Boolean> second = client.persist();

        assertFalse(second.join());
        assertEquals(Map.of("A", 1L), client.persistence.run(0));
        assertTrue(first.join());
        assertEquals(1, client.persistence.writes.size());
    }

    // 3
    @Test
    void tenCallsDuringOneWriteCauseOneMoreWrite() {
        ControlledClient client = new ControlledClient(tempDir);
        client.persist();
        List<CompletableFuture<Boolean>> calls = new ArrayList<>();
        for (int i = 0; i < 10; i++) {
            calls.add(client.persist());
        }

        client.persistence.run(0);
        assertEquals(2, client.persistence.writes.size());
        client.persistence.fail(1);

        assertEquals(2, client.persistence.writes.size());
        calls.forEach(call -> assertFalse(call.join()));
    }

    // The calls which join one write get futures of their own, so a caller which completes or cancels its future does
    // not tell another caller that its state is on disk
    @Test
    void aCallerWhichCompletesItsFutureDoesNotCompleteTheFutureOfAnotherCall() {
        ControlledClient client = new ControlledClient(tempDir);
        client.persist();
        CompletableFuture<Boolean> completedByItsCaller = client.persist();
        CompletableFuture<Boolean> cancelledByItsCaller = client.persist();
        CompletableFuture<Boolean> other = client.persist();

        completedByItsCaller.complete(true);
        cancelledByItsCaller.cancel(true);
        client.persistence.run(0);

        assertFalse(other.isDone());
        client.persistence.fail(1);
        assertFalse(other.join());
    }

    // 4
    @Test
    void aFailedWriteCompletesFalseKeepsTheStateUnsavedAndStartsTheWaitingWrite() {
        ControlledClient client = new ControlledClient(tempDir);
        CompletableFuture<Boolean> first = client.persist();
        CompletableFuture<Boolean> second = client.persist();

        client.persistence.fail(0);

        assertFalse(first.join());
        assertTrue(client.isUnsaved());
        assertEquals(2, client.persistence.writes.size());
        client.persistence.run(1);
        assertTrue(second.join());
    }

    @Test
    void aFailedCopyOfTheWaitingWriteCompletesItFalseAndALaterCallWritesAgain() {
        ControlledClient client = new ControlledClient(tempDir);
        CompletableFuture<Boolean> first = client.persist();
        CompletableFuture<Boolean> second = client.persist();
        doThrow(new ConcurrentModificationException()).doCallRealMethod().when(client.store).getClone();

        client.persistence.run(0);

        assertTrue(first.join());
        assertFalse(second.join());
        assertTrue(client.isUnsaved());
        assertEquals(1, client.persistence.writes.size());
        CompletableFuture<Boolean> third = client.persist();
        assertEquals(2, client.persistence.writes.size());
        client.persistence.run(1);
        assertTrue(third.join());
    }

    // An Error is not caught for the log, but the write still ends, so the client does not stay in a write which never
    // runs and a later call writes again
    @Test
    void anErrorOfTheCopyEndsTheWriteAndALaterCallWritesAgain() {
        ControlledClient client = new ControlledClient(tempDir);
        doThrow(new OutOfMemoryError("test")).doCallRealMethod().when(client.store).getClone();

        assertThrows(OutOfMemoryError.class, client::persist);

        assertTrue(client.isUnsaved());
        CompletableFuture<Boolean> later = client.persist();
        assertEquals(1, client.persistence.writes.size());
        client.persistence.run(0);
        assertTrue(later.join());
    }

    // The log of a failed start reads the store path, which must not fail when the client has no persistence
    @Test
    void aClientWithoutPersistenceCompletesEachCallFalse() {
        NoPersistenceClient client = new NoPersistenceClient();

        CompletableFuture<Boolean> first = client.persist();
        CompletableFuture<Boolean> second = client.persist();

        assertTrue(first.isDone());
        assertFalse(first.join());
        assertTrue(second.isDone());
        assertFalse(second.join());
        assertTrue(client.isUnsaved());
    }

    // 5
    @Test
    void aSuccessfulWriteAfterAFailedOneClearsTheUnsavedState() {
        ControlledClient client = new ControlledClient(tempDir);
        client.persist();
        client.persistence.fail(0);
        assertTrue(client.isUnsaved());

        client.persist();
        client.persistence.run(1);

        assertFalse(client.isUnsaved());
    }

    @Test
    void theShutdownWriteRunsOnlyWhenTheStateIsUnsavedOrAWriteRunsOrWaits() throws Exception {
        ControlledClient saved = new ControlledClient(tempDir.resolve("saved"));
        saved.persist();
        saved.persistence.run(0);
        assertEquals(Optional.empty(), runShutdownHook(saved));

        // The JVM can end while the persistence thread still writes, so the hook writes the store again
        ControlledClient running = new ControlledClient(tempDir.resolve("running"));
        running.persist();
        assertTrue(runShutdownHook(running).isPresent());

        ControlledClient failed = new ControlledClient(tempDir.resolve("failed"));
        failed.persist();
        failed.persistence.fail(0);
        assertTrue(runShutdownHook(failed).isPresent());
        assertFalse(failed.isUnsaved());

        ControlledClient waiting = new ControlledClient(tempDir.resolve("waiting"));
        waiting.persist();
        waiting.persist();
        assertTrue(runShutdownHook(waiting).isPresent());

        // Each hook submitted its write to the persistence thread, none wrote on its own thread
        for (ControlledClient client : List.of(saved, running, failed, waiting)) {
            assertEquals(0, client.persistence.shutdownWrites.get());
        }
    }

    // A write of the client which still waits on the persistence thread, behind a write of another store, holds an
    // older copy than the hook. A write on the thread of the hook would come first and then be replaced by that older
    // copy. The hook queues its copy behind it instead, so the last write holds the state at shutdown.
    @Test
    void theShutdownWriteFollowsAWriteOfTheClientWhichStillWaitsOnThePersistenceThread() throws Exception {
        CountDownLatch blockerRuns = new CountDownLatch(1);
        CountDownLatch releaseBlocker = new CountDownLatch(1);
        Persistence<TimestampStore> otherStore = new Persistence<>(tempDir.resolve("other"), "OtherStore",
                MaxBackupSize.ZERO, new RestoreService()) {
            @Override
            protected void persist(TimestampStore copy) {
                blockerRuns.countDown();
                try {
                    assertTrue(releaseBlocker.await(TIMEOUT_SECONDS, TimeUnit.SECONDS));
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
        };
        RecordingClient client = new RecordingClient(tempDir.resolve("client"));
        CompletableFuture<Void> blocked = otherStore.persistAsync(new TimestampStore());
        CompletableFuture<Void> hook;
        try {
            assertTrue(blockerRuns.await(TIMEOUT_SECONDS, TimeUnit.SECONDS));
            client.store.getTimestampsByProfileId().put("A", 1L);
            client.persist();
            client.store.getTimestampsByProfileId().put("B", 2L);
            client.persist();
            assertEquals(1, client.persistence.submitted.get());

            hook = CompletableFuture.runAsync(client::persistOnShutdown);
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(TIMEOUT_SECONDS);
            while (!hook.isDone() && client.persistence.submitted.get() < 2 && System.nanoTime() < deadline) {
                Thread.sleep(1);
            }
        } finally {
            releaseBlocker.countDown();
        }
        blocked.get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
        hook.get(TIMEOUT_SECONDS, TimeUnit.SECONDS);

        assertEquals(List.of(Map.of("A", 1L), Map.of("A", 1L, "B", 2L)), client.persistence.writtenContents);
        assertFalse(client.isUnsaved());
    }

    // The timer thread has taken the copy of the waiting write but not yet submitted it when a step changes which
    // elements the store holds and the hook runs. The copy of the hook is newer, so it must be queued after the
    // older copy, or the older copy would replace it on disk.
    @Test
    void theShutdownWriteFollowsAWriteWhoseCopyIsTakenButNotYetSubmitted() throws Exception {
        ControlledClient client = new ControlledClient(tempDir, TimeUnit.MINUTES.toMillis(10));
        client.persist();
        client.persistence.run(0);
        client.store.getTimestampsByProfileId().put("A", 1L);
        client.persist();
        CopyGate gate = CopyGate.onFirstCopy(client.store);
        CompletableFuture<Void> timer = CompletableFuture.runAsync(() -> client.runScheduled(0));
        gate.awaitCopyTaken();
        client.store.getTimestampsByProfileId().put("B", 2L);
        client.persist();
        client.shutdownWriteTimeoutMs = TimeUnit.SECONDS.toMillis(TIMEOUT_SECONDS);
        Thread hook = new Thread(client::persistOnShutdown);
        try {
            hook.start();
            // The hook either submits its copy ahead of the copy of the timer, or waits until that copy is queued
            awaitSubmittedOrWaitingForLock(client, 2, hook);
        } finally {
            gate.release();
        }
        try {
            timer.get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
            awaitSubmitted(client, 3);
            // The persistence thread runs the writes in the order of submission
            List<Map<String, Long>> written = List.of(client.persistence.run(1), client.persistence.run(2));
            hook.join(TimeUnit.SECONDS.toMillis(TIMEOUT_SECONDS));

            assertEquals(List.of(Map.of("A", 1L), Map.of("A", 1L, "B", 2L)), written);
            assertFalse(hook.isAlive());
        } finally {
            client.shutdownWriteTimeoutMs = 200;
        }
    }

    // A step copies the store for an ordered write and is preempted before the submit, then another change and the
    // hook follow. The copy of the hook is newer, so it must be queued after the ordered write, or the older copy
    // would replace it on disk.
    @Test
    void theShutdownWriteFollowsAnOrderedWriteWhoseCopyIsTakenButNotYetSubmitted() throws Exception {
        ControlledClient client = new ControlledClient(tempDir);
        client.store.getTimestampsByProfileId().put("A", 1L);
        // A write of the client which is not done, so that the hook runs and the change of B needs no call, which
        // would wait for the lock which the ordered write holds
        client.persist();
        CopyGate gate = CopyGate.onFirstCopy(client.store);
        CompletableFuture<CompletableFuture<TimestampStore>> ordered =
                CompletableFuture.supplyAsync(client::persistOrdered);
        gate.awaitCopyTaken();
        client.store.getTimestampsByProfileId().put("B", 2L);
        client.shutdownWriteTimeoutMs = TimeUnit.SECONDS.toMillis(TIMEOUT_SECONDS);
        Thread hook = new Thread(client::persistOnShutdown);
        try {
            hook.start();
            // The hook either submits its copy ahead of the ordered copy, or waits until that copy is queued
            awaitSubmittedOrWaitingForLock(client, 2, hook);
        } finally {
            gate.release();
        }
        try {
            CompletableFuture<TimestampStore> orderedWrite = ordered.get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
            awaitSubmittedOrHookEnded(client, 3, hook);
            assertEquals(3, client.persistence.writes.size());
            client.persistence.run(0);
            // The persistence thread runs the writes in the order of submission
            List<Map<String, Long>> written = List.of(client.persistence.run(1), client.persistence.run(2));
            hook.join(TimeUnit.SECONDS.toMillis(TIMEOUT_SECONDS));

            assertEquals(List.of(Map.of("A", 1L), Map.of("A", 1L, "B", 2L)), written);
            assertEquals(Map.of("A", 1L),
                    orderedWrite.get(TIMEOUT_SECONDS, TimeUnit.SECONDS).getTimestampsByProfileId());
            assertFalse(hook.isAlive());
        } finally {
            client.shutdownWriteTimeoutMs = 200;
        }
    }

    // Only an ordered write is in flight, and the state of the client is saved. The JVM does not wait for the
    // persistence thread, so the hook writes after the ordered write and waits for its own write.
    @Test
    void theShutdownWriteFollowsAnOrderedWriteWhichIsInFlight() throws Exception {
        ControlledClient client = new ControlledClient(tempDir);
        client.persist();
        client.persistence.run(0);
        client.store.getTimestampsByProfileId().put("A", 1L);
        CompletableFuture<TimestampStore> orderedWrite = client.persistOrdered();
        assertFalse(client.isWritePending());
        client.shutdownWriteTimeoutMs = TimeUnit.SECONDS.toMillis(TIMEOUT_SECONDS);
        Thread hook = new Thread(client::persistOnShutdown);
        try {
            hook.start();
            awaitSubmittedOrHookEnded(client, 3, hook);

            assertEquals(3, client.persistence.writes.size());
            assertTrue(hook.isAlive());
            assertEquals(List.of(Map.of("A", 1L), Map.of("A", 1L)),
                    List.of(client.persistence.run(1), client.persistence.run(2)));
            hook.join(TimeUnit.SECONDS.toMillis(TIMEOUT_SECONDS));
            assertFalse(hook.isAlive());
            assertEquals(0, client.persistence.shutdownWrites.get());
            assertTrue(orderedWrite.isDone());
        } finally {
            client.shutdownWriteTimeoutMs = 200;
        }
    }

    // A failed ordered write ends its count, so a later hook with a saved state writes nothing
    @Test
    void aFailedOrderedWriteEndsItsCount() {
        ControlledClient client = new ControlledClient(tempDir);
        CompletableFuture<TimestampStore> orderedWrite = client.persistOrdered();
        client.persistence.fail(0);

        client.persistOnShutdown();

        assertTrue(orderedWrite.isCompletedExceptionally());
        assertEquals(1, client.persistence.writes.size());
    }

    // A failed copy ends the count of the ordered write and reaches the caller. Only that copy fails, so a count which
    // did not end would make the hook write.
    @Test
    void anOrderedWriteWhoseCopyFailsEndsItsCount() {
        ControlledClient client = new ControlledClient(tempDir);
        doThrow(new ConcurrentModificationException()).doCallRealMethod().when(client.store).getClone();

        assertThrows(ConcurrentModificationException.class, client::persistOrdered);
        client.persistOnShutdown();

        assertEquals(0, client.persistence.writes.size());
    }

    // The persistence thread takes no more writes, so the hook writes on its own thread. Writes which it queued before
    // could still follow; production never shuts the persistence thread down.
    @Test
    void aShutdownWriteWhichThePersistenceThreadRejectsRunsOnTheThreadOfTheHook() {
        ControlledClient client = new ControlledClient(tempDir);
        client.persist();
        client.persistence.rejectSubmits = true;

        client.persistOnShutdown();

        assertEquals(1, client.persistence.shutdownWrites.get());
        assertEquals(1, client.persistence.writes.size());
        assertFalse(client.isUnsaved());
    }

    // A stuck persistence thread does not keep the state from the disk: after the bound, the hook writes on its own
    // thread
    @Test
    void aShutdownWriteWhichWaitsTooLongForThePersistenceThreadRunsOnTheThreadOfTheHook() {
        ControlledClient client = new ControlledClient(tempDir);
        client.persist();
        client.shutdownWriteTimeoutMs = 50;

        client.persistOnShutdown();

        assertEquals(2, client.persistence.writes.size());
        assertEquals(1, client.persistence.shutdownWrites.get());
        assertFalse(client.isUnsaved());
    }

    // The write of the hook fails: the state stays unsaved
    @Test
    void aFailedShutdownWriteKeepsTheStateUnsaved() throws Exception {
        ControlledClient client = new ControlledClient(tempDir);
        client.persist();
        client.shutdownWriteTimeoutMs = TimeUnit.SECONDS.toMillis(TIMEOUT_SECONDS);
        CompletableFuture<Void> hook = CompletableFuture.runAsync(client::persistOnShutdown);
        awaitSubmitted(client, 2);

        client.persistence.fail(1);
        hook.get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
        client.shutdownWriteTimeoutMs = 200;

        assertTrue(client.isUnsaved());
        assertEquals(0, client.persistence.shutdownWrites.get());
    }

    // Runs the shutdown hook as the JVM does, on a thread of its own, and runs the write which the hook submits to the
    // persistence thread. Returns the content of that write, or empty if the hook wrote nothing.
    private static Optional<Map<String, Long>> runShutdownHook(ControlledClient client) throws Exception {
        long shortTimeoutMs = client.shutdownWriteTimeoutMs;
        client.shutdownWriteTimeoutMs = TimeUnit.SECONDS.toMillis(TIMEOUT_SECONDS);
        try {
            int submitted = client.persistence.writes.size();
            CompletableFuture<Void> hook = CompletableFuture.runAsync(client::persistOnShutdown);
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(TIMEOUT_SECONDS);
            while (!hook.isDone() && client.persistence.writes.size() == submitted && System.nanoTime() < deadline) {
                Thread.sleep(1);
            }
            if (client.persistence.writes.size() == submitted) {
                hook.get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
                return Optional.empty();
            }
            Map<String, Long> content = client.persistence.run(submitted);
            hook.get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
            return Optional.of(content);
        } finally {
            // The real hook of the client runs again at the end of the test JVM
            client.shutdownWriteTimeoutMs = shortTimeoutMs;
        }
    }

    private static void awaitSubmittedOrWaitingForLock(ControlledClient client, int count, Thread thread) {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(TIMEOUT_SECONDS);
        while (client.persistence.writes.size() < count && !isWaitingForLock(thread) && System.nanoTime() < deadline) {
            Thread.onSpinWait();
        }
    }

    // The state of a thread which waits for the submit lock: BLOCKED for a monitor, WAITING for a
    // java.util.concurrent lock, so that the wait still ends at once if the lock changes its kind
    private static boolean isWaitingForLock(Thread thread) {
        Thread.State state = thread.getState();
        return state == Thread.State.BLOCKED || state == Thread.State.WAITING;
    }

    private static void awaitSubmittedOrHookEnded(ControlledClient client, int count, Thread hook) {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(TIMEOUT_SECONDS);
        while (client.persistence.writes.size() < count && hook.isAlive() && System.nanoTime() < deadline) {
            Thread.onSpinWait();
        }
    }

    private static void awaitSubmitted(ControlledClient client, int count) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(TIMEOUT_SECONDS);
        while (client.persistence.writes.size() < count && System.nanoTime() < deadline) {
            Thread.sleep(1);
        }
        assertEquals(count, client.persistence.writes.size());
    }

    // 6
    @Test
    void aCallNeverWaitsForAWrite() {
        ControlledClient client = new ControlledClient(tempDir);

        assertTimeoutPreemptively(Duration.ofSeconds(TIMEOUT_SECONDS), () -> {
            for (int i = 0; i < 1000; i++) {
                client.persist();
            }
        });
        assertEquals(1, client.persistence.writes.size());
    }

    // 7: a real store file and the persistence thread
    @Test
    void aBurstOfCallsFromFourThreadsWritesTheLastStateWithFewerWrites() throws Exception {
        CountingClient client = new CountingClient(tempDir);
        for (int i = 0; i < 200; i++) {
            client.store.getTimestampsByProfileId().put("profile-" + i, (long) i);
        }
        ExecutorService threads = Executors.newFixedThreadPool(4);
        List<CompletableFuture<Boolean>> calls = new CopyOnWriteArrayList<>();
        AtomicInteger next = new AtomicInteger();
        try {
            List<Future<?>> tasks = new ArrayList<>();
            for (int thread = 0; thread < 4; thread++) {
                tasks.add(threads.submit(() -> {
                    for (int i = 0; i < 125; i++) {
                        int value = next.incrementAndGet();
                        client.store.getTimestampsByProfileId().put("last", (long) value);
                        calls.add(client.persist());
                    }
                }));
            }
            for (Future<?> task : tasks) {
                task.get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
            }
        } finally {
            threads.shutdownNow();
        }
        CompletableFuture.allOf(calls.toArray(CompletableFuture[]::new)).get(TIMEOUT_SECONDS, TimeUnit.SECONDS);

        assertEquals(500, calls.size());
        assertTrue(calls.stream().allMatch(CompletableFuture::join));
        assertTrue(client.persistence.writes.get() < 500, "writes: " + client.persistence.writes.get());
        // Each call is served by a write whose copy is newer than the call, so the last write holds the last state
        TimestampStore read = client.persistence.read().orElseThrow();
        assertEquals(Map.copyOf(client.store.getTimestampsByProfileId()), Map.copyOf(read.getTimestampsByProfileId()));
        assertEquals(201, read.getTimestampsByProfileId().size());
        // The backup service names a backup by the minute, so the burst adds one, or two at a minute boundary
        if (client.persistence.writes.get() > 1) {
            long backups;
            try (Stream<Path> files = Files.walk(tempDir)) {
                backups = files.filter(Files::isRegularFile)
                        .filter(file -> file.toString().contains("backup"))
                        .count();
            }
            assertTrue(backups >= 1 && backups <= 2, "backups: " + backups);
        }
    }

    // A caller which asks for a write after each of many events, for example the peer of a trade, gets at most one write
    // per interval. The calls within the interval join one write, which starts when the interval ends.
    @Test
    void theCallsWithinTheIntervalJoinOneWriteWhichStartsWhenTheIntervalEnds() throws Exception {
        // Long enough that a stall of a busy host does not end the interval before the assertions in it
        ImmediateClient client = new ImmediateClient(tempDir, 2000);
        assertTrue(client.persist().get(TIMEOUT_SECONDS, TimeUnit.SECONDS));

        List<CompletableFuture<Boolean>> calls = new ArrayList<>();
        for (int i = 0; i < 100; i++) {
            client.store.getTimestampsByProfileId().put("last", (long) i);
            calls.add(client.persist());
        }

        assertEquals(1, client.writeStartNanos.size());
        assertFalse(calls.get(99).isDone());
        for (CompletableFuture<Boolean> call : calls) {
            assertTrue(call.get(TIMEOUT_SECONDS, TimeUnit.SECONDS));
        }
        assertEquals(2, client.writeStartNanos.size());
        assertEquals(Map.of("last", 99L), client.writtenContents.get(1));
        // The second write starts after the interval, on the clock which the client reads at each start
        long gapNanos = client.writeStartNanos.get(1) - client.writeStartNanos.get(0);
        assertTrue(gapNanos >= TimeUnit.MILLISECONDS.toNanos(2000), "gap: " + gapNanos + " ns");
    }

    // The interval with the test's timer and clock (store-write-results.md, "Writes without drop", rule 3)
    @Test
    void aCallAfterAQuietIntervalStartsItsWriteAtOnce() {
        ControlledClient client = new ControlledClient(tempDir, 1000);
        client.persist();
        client.persistence.run(0);
        client.advanceMs(1000);

        CompletableFuture<Boolean> later = client.persist();

        assertEquals(2, client.persistence.writes.size());
        assertTrue(client.scheduled.isEmpty());
        client.persistence.run(1);
        assertTrue(later.join());
    }

    @Test
    void anIdleCallWithinTheIntervalWaitsForTheRestOfIt() {
        ControlledClient client = new ControlledClient(tempDir, 1000);
        client.persist();
        client.persistence.run(0);
        client.advanceMs(400);

        CompletableFuture<Boolean> later = client.persist();

        assertEquals(1, client.persistence.writes.size());
        assertEquals(1, client.scheduled.size());
        assertEquals(600, client.scheduled.get(0).delayMs());
        assertTrue(client.isWritePending());
        client.advanceMs(600);
        client.runScheduled(0);
        assertEquals(2, client.persistence.writes.size());
        client.persistence.run(1);
        assertTrue(later.join());
        assertFalse(client.isWritePending());
    }

    // The common case of a burst: calls join a short write, which ends before the interval does. The end of the write
    // schedules the waiting write for the end of the interval, counted from the start of the write.
    @Test
    void aWaitingWriteStartsAtTheEndOfTheIntervalWhenTheRunningWriteEndsEarly() {
        ControlledClient client = new ControlledClient(tempDir, 1000);
        client.persist();
        client.advanceMs(100);
        CompletableFuture<Boolean> joined = client.persist();
        client.advanceMs(100);

        client.persistence.run(0);

        assertEquals(1, client.persistence.writes.size());
        assertEquals(1, client.scheduled.size());
        assertEquals(800, client.scheduled.get(0).delayMs());
        assertFalse(joined.isDone());
        CompletableFuture<Boolean> alsoJoined = client.persist();
        assertEquals(1, client.scheduled.size());
        client.advanceMs(800);
        client.runScheduled(0);
        assertEquals(2, client.persistence.writes.size());
        client.persistence.run(1);
        assertTrue(joined.join());
        assertTrue(alsoJoined.join());
    }

    @Test
    void aWaitingWriteStartsAtOnceWhenTheRunningWriteOutlastsTheInterval() {
        ControlledClient client = new ControlledClient(tempDir, 1000);
        client.persist();
        CompletableFuture<Boolean> joined = client.persist();
        client.advanceMs(1500);

        client.persistence.run(0);

        assertEquals(2, client.persistence.writes.size());
        assertTrue(client.scheduled.isEmpty());
        client.persistence.run(1);
        assertTrue(joined.join());
    }

    // A failing disk must not turn each call into a write attempt: the write after a failed one waits for the interval
    @Test
    void aFailedWriteDoesNotShortenTheIntervalOfTheNextWrite() {
        ControlledClient client = new ControlledClient(tempDir, 1000);
        client.persist();
        CompletableFuture<Boolean> joined = client.persist();
        client.advanceMs(100);

        client.persistence.fail(0);

        assertTrue(client.isUnsaved());
        assertEquals(1, client.persistence.writes.size());
        assertEquals(1, client.scheduled.size());
        assertEquals(900, client.scheduled.get(0).delayMs());
        client.advanceMs(900);
        client.runScheduled(0);
        client.persistence.run(1);
        assertTrue(joined.join());
        assertFalse(client.isUnsaved());
    }

    // Four threads call while the real timer of the client runs: no call is dropped, the last write holds the last
    // state, and the writes start at least one interval apart. The gaps are measured with the start times which the
    // client itself reads, not at a point which the test observes later, so a preemption cannot shorten them.
    @Test
    void aBurstOfCallsFromFourThreadsWithTheIntervalWritesAtMostOncePerInterval() throws Exception {
        long intervalMs = 20;
        CountingClient client = new CountingClient(tempDir, intervalMs);
        ExecutorService threads = Executors.newFixedThreadPool(4);
        List<CompletableFuture<Boolean>> calls = new CopyOnWriteArrayList<>();
        AtomicInteger next = new AtomicInteger();
        long begin = System.nanoTime();
        try {
            List<Future<?>> tasks = new ArrayList<>();
            for (int thread = 0; thread < 4; thread++) {
                tasks.add(threads.submit(() -> {
                    for (int i = 0; i < 125; i++) {
                        client.store.getTimestampsByProfileId().put("last", (long) next.incrementAndGet());
                        calls.add(client.persist());
                        // So that the burst lasts several intervals and calls arrive while a write runs, which then
                        // ends with a waiting write
                        Thread.sleep(1);
                    }
                    return null;
                }));
            }
            for (Future<?> task : tasks) {
                task.get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
            }
        } finally {
            threads.shutdownNow();
        }
        CompletableFuture.allOf(calls.toArray(CompletableFuture[]::new)).get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
        long elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - begin);

        assertEquals(500, calls.size());
        assertTrue(calls.stream().allMatch(CompletableFuture::join));
        assertFalse(client.isWritePending());
        TimestampStore read = client.persistence.read().orElseThrow();
        assertEquals(Map.copyOf(client.store.getTimestampsByProfileId()), Map.copyOf(read.getTimestampsByProfileId()));
        // Each thread sleeps at least 125 ms in all, so a call after the first interval needs a second write
        int writes = client.persistence.writes.get();
        assertTrue(writes >= 2, "writes: " + writes);
        List<Long> starts = client.writeStartNanos;
        assertEquals(writes, starts.size());
        for (int i = 1; i < starts.size(); i++) {
            long gapNanos = starts.get(i) - starts.get(i - 1);
            assertTrue(gapNanos >= TimeUnit.MILLISECONDS.toNanos(intervalMs),
                    "gap " + i + ": " + gapNanos + " ns of " + starts.size() + " writes in " + elapsedMs + " ms");
        }
    }

    // The write which waits for the end of the interval keeps its slot, so the shutdown hook writes its state
    @Test
    void theShutdownWriteRunsWhileAWriteWaitsForTheInterval() throws Exception {
        ControlledClient client = new ControlledClient(tempDir, TimeUnit.MINUTES.toMillis(10));
        client.store.getTimestampsByProfileId().put("A", 1L);
        client.persist();
        client.persistence.run(0);
        client.store.getTimestampsByProfileId().put("B", 2L);
        CompletableFuture<Boolean> waiting = client.persist();

        assertEquals(1, client.persistence.writes.size());
        assertEquals(Optional.of(Map.of("A", 1L, "B", 2L)), runShutdownHook(client));

        assertFalse(waiting.isDone());
    }

    // The hook does not take the waiting write out of its slot: if the JVM still runs when the interval ends, the
    // timer starts it, and its call completes with a write whose copy is newer than the call
    @Test
    void theTimerStillStartsTheWaitingWriteAfterTheShutdownWrite() throws Exception {
        ControlledClient client = new ControlledClient(tempDir, TimeUnit.MINUTES.toMillis(10));
        client.persist();
        client.persistence.run(0);
        CompletableFuture<Boolean> waiting = client.persist();
        assertTrue(runShutdownHook(client).isPresent());

        client.runScheduled(0);

        assertEquals(3, client.persistence.writes.size());
        client.persistence.run(2);
        assertTrue(waiting.join());
        assertFalse(client.isWritePending());
    }

    // Without the timer nothing would start the waiting write, and every later call would join a write which never
    // starts. The log line carries the type and the stack of the cause, not its message.
    @Test
    void aTimerWhichCannotBeScheduledStartsTheWaitingWriteAtOnce() {
        ControlledClient client = new ControlledClient(tempDir, TimeUnit.MINUTES.toMillis(10));
        client.persist();
        client.persistence.run(0);
        client.scheduleFailure = new IllegalStateException("secret-cause-message");

        List<ILoggingEvent> warnings = captureWarnings(() -> {
            CompletableFuture<Boolean> second = client.persist();

            assertEquals(2, client.persistence.writes.size());
            client.persistence.run(1);
            assertTrue(second.join());
        });

        assertFalse(client.isWritePending());
        assertEquals(1, warnings.size());
        assertTrue(warnings.get(0).getFormattedMessage().contains("IllegalStateException"));
        assertFalse(warnings.get(0).getFormattedMessage().contains("secret-cause-message"));
    }

    // The same when the end of a running write schedules the waiting write, on the persistence thread
    @Test
    void aTimerWhichCannotBeScheduledAtTheEndOfAWriteStartsTheWaitingWriteAtOnce() {
        ControlledClient client = new ControlledClient(tempDir, TimeUnit.MINUTES.toMillis(10));
        client.persist();
        CompletableFuture<Boolean> joined = client.persist();
        client.scheduleFailure = new IllegalStateException("timer");

        client.persistence.run(0);

        assertEquals(2, client.persistence.writes.size());
        client.persistence.run(1);
        assertTrue(joined.join());
        assertFalse(client.isWritePending());
    }

    // An Error of the timer, for example when the JVM cannot create its thread, is logged and passed on, but only after
    // the waiting write started, so the client does not stay in a write which never starts
    @Test
    void anErrorOfTheTimerIsPassedOnAfterTheWaitingWriteStarted() {
        ControlledClient client = new ControlledClient(tempDir, TimeUnit.MINUTES.toMillis(10));
        client.persist();
        client.persistence.run(0);
        client.scheduleFailure = new OutOfMemoryError("unable to create native thread");

        List<ILoggingEvent> warnings = captureWarnings(() -> assertThrows(OutOfMemoryError.class, client::persist));

        assertEquals(1, warnings.size());
        assertTrue(warnings.get(0).getFormattedMessage().contains("OutOfMemoryError"));
        assertEquals(2, client.persistence.writes.size());
        client.persistence.run(1);
        assertFalse(client.isWritePending());
        client.scheduleFailure = null;
        client.advanceMs(TimeUnit.MINUTES.toMillis(10));
        CompletableFuture<Boolean> later = client.persist();
        assertEquals(3, client.persistence.writes.size());
        client.persistence.run(2);
        assertTrue(later.join());
    }

    private static List<ILoggingEvent> captureWarnings(Runnable runnable) {
        Logger logger = (Logger) LoggerFactory.getLogger(WriteWithoutDropPersistenceClient.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        try {
            runnable.run();
        } finally {
            logger.detachAppender(appender);
            appender.stop();
        }
        return appender.list.stream()
                .filter(event -> event.getLevel() == Level.WARN)
                .toList();
    }

    // 8: the copy of an idle call is taken, and before its write starts a trade is added and a second call arrives
    @Test
    void aCallDuringTheCopyOfAnIdleCallIsServedByTheNextWrite() throws Exception {
        ControlledClient client = new ControlledClient(tempDir);
        CopyGate gate = CopyGate.onFirstCopy(client.store);
        CompletableFuture<CompletableFuture<Boolean>> first = CompletableFuture.supplyAsync(client::persist);
        gate.awaitCopyTaken();

        client.store.getTimestampsByProfileId().put("added", 1L);
        CompletableFuture<Boolean> second = client.persist();
        gate.release();

        CompletableFuture<Boolean> firstResult = first.get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
        assertEquals(Map.of(), client.persistence.run(0));
        assertTrue(firstResult.join());
        assertFalse(second.isDone());
        assertEquals(Map.of("added", 1L), client.persistence.run(1));
        assertTrue(second.join());
    }

    // 9: B waits for write 1. Write 1 ends, and the copy of write 2 is taken. Then a trade is added and C arrives. C
    // must not get the future of write 2, whose copy lacks the trade.
    @Test
    void aCallAfterTheCopyOfTheWaitingWriteIsServedByAThirdWrite() throws Exception {
        ControlledClient client = new ControlledClient(tempDir);
        client.persist();
        CompletableFuture<Boolean> callB = client.persist();
        CopyGate gate = CopyGate.onFirstCopy(client.store);
        CompletableFuture<Void> endOfWrite1 = CompletableFuture.runAsync(() -> client.persistence.run(0));
        gate.awaitCopyTaken();

        client.store.getTimestampsByProfileId().put("added", 1L);
        CompletableFuture<Boolean> callC = client.persist();
        gate.release();
        endOfWrite1.get(TIMEOUT_SECONDS, TimeUnit.SECONDS);

        assertNotSame(callB, callC);
        assertEquals(Map.of(), client.persistence.run(1));
        assertTrue(callB.join());
        assertFalse(callC.isDone());
        assertEquals(Map.of("added", 1L), client.persistence.run(2));
        assertTrue(callC.join());
    }

    // 10: a bypass write (persistAsync without the client, which persistOrdered replaces in the trade services) of a
    // newer state ends while the copy of an older state waits for its write. The call after the bypass write makes
    // the file hold the newer state, without a later change.
    @Test
    void aCallAfterABypassWriteReplacesAnOlderCopyWrittenAfterIt() throws Exception {
        assertEquals(Map.of("A", 1L, "newer", 2L), writeStaleCopyAroundABypassWrite(tempDir.resolve("with"), true));
    }

    // Pins why the call after a bypass write exists: without it, the older copy stays on disk
    @Test
    void withoutTheCallAfterABypassWriteTheOlderCopyStaysOnDisk() throws Exception {
        assertEquals(Map.of("A", 1L), writeStaleCopyAroundABypassWrite(tempDir.resolve("without"), false));
    }

    private static Map<String, Long> writeStaleCopyAroundABypassWrite(Path dir, boolean isCallAfterBypassWrite)
            throws Exception {
        CountingClient client = new CountingClient(dir);
        client.store.getTimestampsByProfileId().put("A", 1L);
        CopyGate gate = CopyGate.onFirstCopy(client.store);
        CompletableFuture<CompletableFuture<Boolean>> stale = CompletableFuture.supplyAsync(client::persist);
        gate.awaitCopyTaken();

        client.store.getTimestampsByProfileId().put("newer", 2L);
        CompletableFuture<Void> bypassWrite = client.persistence.persistAsync(client.store.getClone());
        CompletableFuture<Boolean> followUp = bypassWrite.thenCompose(nil -> isCallAfterBypassWrite ?
                client.persist() :
                CompletableFuture.completedFuture(true));
        bypassWrite.get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
        gate.release();

        assertTrue(stale.get(TIMEOUT_SECONDS, TimeUnit.SECONDS).get(TIMEOUT_SECONDS, TimeUnit.SECONDS));
        assertTrue(followUp.get(TIMEOUT_SECONDS, TimeUnit.SECONDS));
        return Map.copyOf(client.persistence.read().orElseThrow().getTimestampsByProfileId());
    }

    // Blocks the first copy of the store after it is taken, so that a test can act between the copy and its write
    private static final class CopyGate {
        private final CountDownLatch copyTaken = new CountDownLatch(1);
        private final CountDownLatch released = new CountDownLatch(1);

        static CopyGate onFirstCopy(TimestampStore spiedStore) {
            CopyGate gate = new CopyGate();
            AtomicInteger copies = new AtomicInteger();
            doAnswer(invocation -> {
                Object copy = invocation.callRealMethod();
                if (copies.getAndIncrement() == 0) {
                    gate.copyTaken.countDown();
                    assertTrue(gate.released.await(TIMEOUT_SECONDS, TimeUnit.SECONDS));
                }
                return copy;
            }).when(spiedStore).getClone();
            return gate;
        }

        void awaitCopyTaken() throws InterruptedException {
            assertTrue(copyTaken.await(TIMEOUT_SECONDS, TimeUnit.SECONDS));
        }

        void release() {
            released.countDown();
        }
    }

    // Records each submitted copy; the test runs or fails the writes in order
    private static final class ControlledPersistence extends Persistence<TimestampStore> {
        private final List<Write> writes = new CopyOnWriteArrayList<>();
        private final AtomicInteger shutdownWrites = new AtomicInteger();

        private record Write(TimestampStore copy, CompletableFuture<Void> future) {
        }

        ControlledPersistence(Path dir) {
            super(dir, "ControlledStore", MaxBackupSize.ZERO, new RestoreService());
        }

        private volatile boolean rejectSubmits;

        @Override
        public CompletableFuture<Void> persistAsync(TimestampStore copy) {
            if (rejectSubmits) {
                throw new RejectedExecutionException("persistence thread stopped");
            }
            Write write = new Write(copy, new CompletableFuture<>());
            writes.add(write);
            return write.future();
        }

        // A write on the calling thread, which only the shutdown hook uses
        @Override
        protected void persist(TimestampStore copy) {
            shutdownWrites.incrementAndGet();
        }

        // Serializes the copy as the write would, then completes the write
        Map<String, Long> run(int index) {
            Write write = writes.get(index);
            Map<String, Long> content = Map.copyOf(write.copy().getTimestampsByProfileId());
            write.future().complete(null);
            return content;
        }

        void fail(int index) {
            writes.get(index).future().completeExceptionally(new IOException("disk full"));
        }
    }

    // Counts the writes of a real store file
    private static final class CountingPersistence extends Persistence<TimestampStore> {
        private final AtomicInteger writes = new AtomicInteger();
        private final Runnable onSubmit;

        CountingPersistence(Path dir, Runnable onSubmit) {
            super(dir.resolve("db/private"), "CountingStore", MaxBackupSize.TEN_MB, new RestoreService());
            this.onSubmit = onSubmit;
        }

        @Override
        public CompletableFuture<Void> persistAsync(TimestampStore copy) {
            onSubmit.run();
            return super.persistAsync(copy);
        }

        @Override
        protected void persist(TimestampStore copy) {
            writes.incrementAndGet();
            super.persist(copy);
        }
    }

    private record Scheduled(Runnable task, long delayMs) {
    }

    // The timer and the clock of the interval are the test's: a scheduled start runs only when the test runs it, and
    // the time moves only when the test moves it
    private static final class ControlledClient extends WriteWithoutDropPersistenceClient<TimestampStore> {
        private final TimestampStore store = spy(new TimestampStore());
        private final ControlledPersistence persistence;
        private final long minWriteIntervalMs;
        private final List<Scheduled> scheduled = new CopyOnWriteArrayList<>();
        private volatile long nowNanos;
        @Nullable
        private volatile Throwable scheduleFailure;
        // Short, so that a hook of a test client which no test runs does not delay the end of the test JVM
        private volatile long shutdownWriteTimeoutMs = 200;

        // Without the interval, so that the tests control each write start
        ControlledClient(Path dir) {
            this(dir, 0);
        }

        ControlledClient(Path dir, long minWriteIntervalMs) {
            persistence = new ControlledPersistence(dir);
            this.minWriteIntervalMs = minWriteIntervalMs;
        }

        @Override
        protected long getMinWriteIntervalInMs() {
            return minWriteIntervalMs;
        }

        @Override
        protected void scheduleWaitingWrite(Runnable task, long delayMs) {
            Throwable failure = scheduleFailure;
            if (failure instanceof RuntimeException runtimeException) {
                throw runtimeException;
            }
            if (failure instanceof Error error) {
                throw error;
            }
            scheduled.add(new Scheduled(task, delayMs));
        }

        @Override
        protected long nanoTime() {
            return nowNanos;
        }

        @Override
        protected long getShutdownWriteTimeoutInMs() {
            return shutdownWriteTimeoutMs;
        }

        void advanceMs(long ms) {
            nowNanos += TimeUnit.MILLISECONDS.toNanos(ms);
        }

        // Runs a scheduled start as the timer does when its delay is over
        void runScheduled(int index) {
            scheduled.get(index).task().run();
        }

        @Override
        public Persistence<TimestampStore> getPersistence() {
            return persistence;
        }

        @Override
        public TimestampStore getPersistableStore() {
            return store;
        }
    }

    // Records the start of each write as the client reads it: the last read of its clock on the thread which then
    // submits the write
    private static final class CountingClient extends WriteWithoutDropPersistenceClient<TimestampStore> {
        private final TimestampStore store = spy(new TimestampStore());
        private final CountingPersistence persistence;
        private final long minWriteIntervalMs;
        private final ThreadLocal<Long> lastNanoTime = new ThreadLocal<>();
        private final List<Long> writeStartNanos = new CopyOnWriteArrayList<>();

        CountingClient(Path dir) {
            this(dir, 0);
        }

        CountingClient(Path dir, long minWriteIntervalMs) {
            PersistableStoreResolver.addResolver(new TimestampStore());
            persistence = new CountingPersistence(dir, () -> {
                Long start = lastNanoTime.get();
                if (start != null) {
                    writeStartNanos.add(start);
                }
            });
            this.minWriteIntervalMs = minWriteIntervalMs;
        }

        @Override
        protected long getMinWriteIntervalInMs() {
            return minWriteIntervalMs;
        }

        @Override
        protected long nanoTime() {
            long now = super.nanoTime();
            lastNanoTime.set(now);
            return now;
        }

        @Override
        public Persistence<TimestampStore> getPersistence() {
            return persistence;
        }

        @Override
        public TimestampStore getPersistableStore() {
            return store;
        }
    }

    private static final class NoPersistenceClient extends WriteWithoutDropPersistenceClient<TimestampStore> {
        private final TimestampStore store = new TimestampStore();

        @Override
        protected long getMinWriteIntervalInMs() {
            return 0;
        }

        @Override
        public Persistence<TimestampStore> getPersistence() {
            return null;
        }

        @Override
        public TimestampStore getPersistableStore() {
            return store;
        }
    }

    // Completes each write at once and records what it wrote and when it started, as the client reads it: the last
    // read of its clock on the thread which then submits the write
    private static final class ImmediateClient extends WriteWithoutDropPersistenceClient<TimestampStore> {
        private final TimestampStore store = new TimestampStore();
        private final ThreadLocal<Long> lastNanoTime = new ThreadLocal<>();
        private final List<Long> writeStartNanos = new CopyOnWriteArrayList<>();
        private final List<Map<String, Long>> writtenContents = new CopyOnWriteArrayList<>();
        private final Persistence<TimestampStore> persistence;
        private final long minWriteIntervalMs;

        ImmediateClient(Path dir, long minWriteIntervalMs) {
            this.minWriteIntervalMs = minWriteIntervalMs;
            persistence = new Persistence<>(dir, "ImmediateStore", MaxBackupSize.ZERO, new RestoreService()) {
                @Override
                public CompletableFuture<Void> persistAsync(TimestampStore copy) {
                    writeStartNanos.add(lastNanoTime.get());
                    writtenContents.add(Map.copyOf(copy.getTimestampsByProfileId()));
                    return CompletableFuture.completedFuture(null);
                }
            };
        }

        @Override
        protected long getMinWriteIntervalInMs() {
            return minWriteIntervalMs;
        }

        @Override
        protected long nanoTime() {
            long now = super.nanoTime();
            lastNanoTime.set(now);
            return now;
        }

        @Override
        public Persistence<TimestampStore> getPersistence() {
            return persistence;
        }

        @Override
        public TimestampStore getPersistableStore() {
            return store;
        }
    }

    // Writes through the real persistence thread and records the content of each write when it runs. The timer of the
    // interval never fires.
    private static final class RecordingClient extends WriteWithoutDropPersistenceClient<TimestampStore> {
        private final TimestampStore store = new TimestampStore();
        private final RecordingPersistence persistence;

        RecordingClient(Path dir) {
            persistence = new RecordingPersistence(dir);
        }

        @Override
        protected long getMinWriteIntervalInMs() {
            return TimeUnit.MINUTES.toMillis(10);
        }

        @Override
        protected void scheduleWaitingWrite(Runnable task, long delayMs) {
        }

        @Override
        public Persistence<TimestampStore> getPersistence() {
            return persistence;
        }

        @Override
        public TimestampStore getPersistableStore() {
            return store;
        }
    }

    private static final class RecordingPersistence extends Persistence<TimestampStore> {
        private final AtomicInteger submitted = new AtomicInteger();
        private final List<Map<String, Long>> writtenContents = new CopyOnWriteArrayList<>();

        RecordingPersistence(Path dir) {
            super(dir, "RecordingStore", MaxBackupSize.ZERO, new RestoreService());
        }

        @Override
        public CompletableFuture<Void> persistAsync(TimestampStore copy) {
            submitted.incrementAndGet();
            return super.persistAsync(copy);
        }

        @Override
        protected void persist(TimestampStore copy) {
            writtenContents.add(Map.copyOf(copy.getTimestampsByProfileId()));
        }
    }

    private static final class RateLimitedControlledClient extends RateLimitedPersistenceClient<TimestampStore> {
        private final TimestampStore store = new TimestampStore();
        private final ControlledPersistence persistence;

        RateLimitedControlledClient(Path dir) {
            persistence = new ControlledPersistence(dir);
        }

        @Override
        protected long getMaxWriteRateInMs() {
            return 0;
        }

        @Override
        public Persistence<TimestampStore> getPersistence() {
            return persistence;
        }

        @Override
        public TimestampStore getPersistableStore() {
            return store;
        }
    }
}

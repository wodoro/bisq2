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

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SharedReadTest {
    private static final Duration LONG = Duration.ofMinutes(10);

    private final List<CompletableFuture<String>> reads = new ArrayList<>();
    private final List<Duration> deadlines = new ArrayList<>();
    private final SharedRead<String> sharedRead = new SharedRead<>(deadline -> {
        deadlines.add(deadline);
        CompletableFuture<String> read = new CompletableFuture<>();
        reads.add(read);
        return read;
    });

    @Test
    void aLaterRequestNeverJoinsTheRunningRead() {
        CompletableFuture<String> first = sharedRead.request(LONG);
        CompletableFuture<String> later = sharedRead.request(LONG);
        assertEquals(1, reads.size());

        reads.get(0).complete("before the request");

        assertEquals("before the request", first.join());
        assertFalse(later.isDone());
        assertEquals(2, reads.size());
        reads.get(1).complete("after the request");
        assertEquals("after the request", later.join());
    }

    @Test
    void allWaitingRequestsShareTheNextRead() {
        sharedRead.request(LONG);
        CompletableFuture<String> second = sharedRead.request(LONG);
        CompletableFuture<String> third = sharedRead.request(LONG);

        reads.get(0).complete("first");
        reads.get(1).complete("next");

        assertEquals("next", second.join());
        assertEquals("next", third.join());
        assertEquals(2, reads.size());
        sharedRead.request(LONG);
        assertEquals(3, reads.size(), "idle again");
    }

    // One large answer at a time: the next read starts once the requesters of the last one have theirs
    @Test
    void theNextReadStartsAfterTheAnswerIsHandedOut() {
        List<Integer> readsAtTheAnswer = new ArrayList<>();
        sharedRead.request(LONG).thenAccept(answer -> readsAtTheAnswer.add(reads.size()));
        sharedRead.request(LONG);

        reads.get(0).complete("first");

        assertEquals(List.of(1), readsAtTheAnswer);
    }

    @Test
    void theWaitingRequestsGetTheLongestOfTheirDeadlines() {
        sharedRead.request(Duration.ofMinutes(1));
        sharedRead.request(Duration.ofMinutes(2));
        sharedRead.request(Duration.ofMinutes(4));
        sharedRead.request(Duration.ofMinutes(3));

        reads.get(0).complete("first");

        assertEquals(List.of(Duration.ofMinutes(1), Duration.ofMinutes(4)), deadlines);
    }

    // The deadline of a request counts from the request, also while it waits
    @Test
    void aWaitingRequestEndsAtItsOwnDeadline() throws Exception {
        sharedRead.request(LONG);
        CompletableFuture<String> impatient = sharedRead.request(Duration.ofMillis(20));
        CompletableFuture<String> patient = sharedRead.request(LONG);

        CompletionException failure = assertThrows(CompletionException.class,
                () -> impatient.orTimeout(5, TimeUnit.SECONDS).join());

        assertInstanceOf(TimeoutException.class, failure.getCause());
        reads.get(0).complete("first");
        reads.get(1).complete("next");
        assertEquals("next", patient.get(5, TimeUnit.SECONDS));
    }

    @Test
    void aFailedReadFailsItsRequestsOnlyAndTheNextOneStarts() {
        CompletableFuture<String> first = sharedRead.request(LONG);
        CompletableFuture<String> later = sharedRead.request(LONG);

        reads.get(0).completeExceptionally(new IllegalStateException("failed"));

        assertTrue(first.isCompletedExceptionally());
        assertFalse(later.isDone());
        reads.get(1).complete("next");
        assertEquals("next", later.join());
    }

    // Otherwise no read would ever start again
    @Test
    void aReadWhichThrowsBeforeItReturnsFailsItsRequests() {
        SharedRead<String> throwing = new SharedRead<>(deadline -> {
            throw new IllegalStateException("thrown");
        });

        assertThrows(CompletionException.class, () -> throwing.request(LONG).join());
        assertThrows(CompletionException.class, () -> throwing.request(LONG).join());
    }

    @Test
    void aReadWhichThrowsAnErrorFailsItsRequestsToo() {
        SharedRead<String> throwing = new SharedRead<>(deadline -> {
            throw new NoClassDefFoundError("thrown");
        });

        for (int i = 0; i < 2; i++) {
            CompletableFuture<String> request = assertDoesNotThrow(() -> throwing.request(Duration.ofMillis(200)));
            CompletionException failure = assertThrows(CompletionException.class, request::join);
            assertInstanceOf(NoClassDefFoundError.class, failure.getCause());
        }
    }

    // The text of such a failure sends the user to the log
    @Test
    void aReadWhichThrowsIsLogged() {
        SharedRead<String> throwing = new SharedRead<>(deadline -> {
            throw new NoClassDefFoundError("thrown");
        });
        Logger logger = (Logger) LoggerFactory.getLogger(SharedRead.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        try {
            assertThrows(CompletionException.class, () -> throwing.request(LONG).join());
        } finally {
            logger.detachAppender(appender);
            appender.stop();
        }

        assertEquals(1, appender.list.size());
        assertEquals(Level.ERROR, appender.list.get(0).getLevel());
        assertEquals(NoClassDefFoundError.class.getName(), appender.list.get(0).getThrowableProxy().getClassName());
    }
}

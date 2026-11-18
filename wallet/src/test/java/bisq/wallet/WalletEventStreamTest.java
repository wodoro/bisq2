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

import bisq.wallet.protobuf.WalletEvent;
import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

class WalletEventStreamTest {
    private final List<WalletGrpcClient.WalletEventListener> listeners = new ArrayList<>();
    private final List<Integer> cancelledStreams = new ArrayList<>();
    private final FakeTimer timer = new FakeTimer();
    private final List<WalletEvent> received = new ArrayList<>();
    private final WalletEventStream stream = new WalletEventStream(listener -> {
        int index = listeners.size();
        listeners.add(listener);
        return () -> cancelledStreams.add(index);
    }, timer, received::add);

    @Test
    void eventsOfTheStreamReachTheConsumer() {
        stream.start();
        stream.start();

        assertThat(listeners).hasSize(1);
        assertThat(stream.isReceiving()).isFalse();
        listeners.get(0).onEvent(event(1));

        assertThat(received).containsExactly(event(1));
        assertThat(stream.isReceiving()).isTrue();
    }

    @Test
    void aFailedStreamIsOpenedAgainWithADelayWhichDoublesUpToSixtySeconds() {
        stream.start();
        for (int i = 0; i < 8; i++) {
            listeners.get(i).onError(failure());
            assertThat(stream.isReceiving()).isFalse();
            timer.runNext();
        }

        assertThat(timer.delays).containsExactly(Duration.ofSeconds(1), Duration.ofSeconds(2), Duration.ofSeconds(4),
                Duration.ofSeconds(8), Duration.ofSeconds(16), Duration.ofSeconds(32), Duration.ofSeconds(60),
                Duration.ofSeconds(60));
        assertThat(listeners).hasSize(9);
    }

    @Test
    void anEventResetsTheDelayAndAnEndedStreamIsOpenedAgain() {
        stream.start();
        listeners.get(0).onError(failure());
        timer.runNext();
        listeners.get(1).onError(failure());
        timer.runNext();
        listeners.get(2).onEvent(event(5));
        listeners.get(2).onCompleted();

        assertThat(timer.delays).containsExactly(Duration.ofSeconds(1), Duration.ofSeconds(2), Duration.ofSeconds(1));
    }

    // A daemon without the stream fails every retry; only the first failure after a delivering stream is an info line
    @Test
    void aStreamWhichStaysDownIsLoggedAtInfoLevelOnce() {
        Logger logger = (Logger) LoggerFactory.getLogger(WalletEventStream.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        try {
            stream.start();
            for (int i = 0; i < 3; i++) {
                listeners.get(i).onError(failure());
                timer.runNext();
            }
            listeners.get(3).onEvent(event(1));
            listeners.get(3).onError(failure());
        } finally {
            logger.detachAppender(appender);
        }

        assertThat(appender.list.stream().filter(event -> event.getLevel() == Level.INFO)).hasSize(2);
    }

    @Test
    void anOpenedWalletOpensAWaitingStreamAtOnce() {
        stream.start();
        listeners.get(0).onError(failure());

        stream.reconnectNowIfDown();

        assertThat(listeners).hasSize(2);
        assertThat(timer.cancelled).isEqualTo(1);
        // The cancelled timer task would open no second stream
        timer.runNext();
        assertThat(listeners).hasSize(2);
    }

    @Test
    void aStreamWhichIsUpIsNotOpenedAgain() {
        stream.start();
        listeners.get(0).onEvent(event(1));

        stream.reconnectNowIfDown();

        assertThat(listeners).hasSize(1);
    }

    @Test
    void stopCancelsTheStreamAndIgnoresItsLateCallbacks() {
        stream.start();
        stream.stop();

        assertThat(cancelledStreams).containsExactly(0);
        listeners.get(0).onEvent(event(1));
        listeners.get(0).onError(failure());
        assertThat(received).isEmpty();
        assertThat(timer.delays).isEmpty();
        assertThat(stream.isReceiving()).isFalse();
    }

    @Test
    void stopCancelsAWaitingReconnect() {
        stream.start();
        listeners.get(0).onError(failure());

        stream.stop();
        timer.runNext();

        assertThat(timer.cancelled).isEqualTo(1);
        assertThat(listeners).hasSize(1);
    }

    @Test
    void eventsOfAnEarlierStreamAreIgnored() {
        stream.start();
        listeners.get(0).onError(failure());
        timer.runNext();

        listeners.get(0).onEvent(event(1));
        listeners.get(1).onEvent(event(2));

        assertThat(received).containsExactly(event(2));
    }

    private static WalletEvent event(long sequence) {
        return WalletEvent.newBuilder().setSequence(sequence).build();
    }

    private static WalletException failure() {
        return new WalletException(WalletException.Reason.WALLET_NOT_OPEN, "not open", Optional.empty(), null);
    }

    // A timer which runs the retry before schedule returns leaves no waiting retry behind, so an opened wallet does
    // not open a second stream next to the running one
    @Test
    void aRetryWhichRanAtOnceIsNotTakenForAWaitingOne() {
        List<WalletGrpcClient.WalletEventListener> opened = new ArrayList<>();
        WalletEventStream immediate = new WalletEventStream(listener -> {
            opened.add(listener);
            return () -> {
            };
        }, (delay, task) -> {
            task.run();
            return () -> {
            };
        }, received::add);
        immediate.start();
        opened.get(0).onError(failure());
        assertThat(opened).hasSize(2);

        immediate.reconnectNowIfDown();

        assertThat(opened).hasSize(2);
    }

    private static class FakeTimer implements WalletEventStream.Timer {
        private final List<Duration> delays = new ArrayList<>();
        private final List<Runnable> tasks = new ArrayList<>();
        private int cancelled;
        private int next;

        @Override
        public Runnable schedule(Duration delay, Runnable task) {
            delays.add(delay);
            tasks.add(task);
            return () -> cancelled++;
        }

        // Runs the oldest task not run yet, also a cancelled one: the stream must ignore it then
        void runNext() {
            if (next < tasks.size()) {
                tasks.get(next++).run();
            }
        }
    }
}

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
import lombok.extern.slf4j.Slf4j;

import javax.annotation.Nullable;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

/**
 * Keeps one SubscribeWalletEvents stream open (BI-15). A stream which fails or ends is opened again after a delay
 * which starts at {@link #MIN_RECONNECT_DELAY} and doubles up to {@link #MAX_RECONNECT_DELAY}; the first event of a
 * stream resets it. While no stream delivers events the wallet service polls as before.
 * <p>
 * Events reach the consumer outside the lock of this class, so the consumer may take its own locks. The same holds for
 * the action which runs when a stream that delivered events fails or ends: the stream of a daemon which stops drops at
 * once, while a refused stream (wallet not open, older daemon) never delivered and says nothing about the daemon.
 */
@Slf4j
class WalletEventStream {
    static final Duration MIN_RECONNECT_DELAY = Duration.ofSeconds(1);
    static final Duration MAX_RECONNECT_DELAY = Duration.ofSeconds(60);

    interface Subscriber {
        // Returns the action which cancels the stream
        Runnable subscribe(WalletGrpcClient.WalletEventListener listener);
    }

    interface Timer {
        // Returns the action which cancels the task
        Runnable schedule(Duration delay, Runnable task);
    }

    private final Subscriber subscriber;
    private final Timer timer;
    private final Consumer<WalletEvent> consumer;
    private final Runnable onDeliveringStreamLost;

    private boolean started;
    // Every subscription and every stop gets a new generation, so callbacks of an older stream are ignored
    private long generation;
    @Nullable
    private Runnable cancelStream;
    @Nullable
    private Runnable cancelReconnect;
    private boolean receiving;
    private Duration nextDelay = MIN_RECONNECT_DELAY;

    WalletEventStream(Subscriber subscriber,
                      Timer timer,
                      Consumer<WalletEvent> consumer,
                      Runnable onDeliveringStreamLost) {
        this.subscriber = subscriber;
        this.timer = timer;
        this.consumer = consumer;
        this.onDeliveringStreamLost = onDeliveringStreamLost;
    }

    void start() {
        long subscription;
        synchronized (this) {
            if (started) {
                return;
            }
            started = true;
            subscription = nextSubscription();
        }
        subscribe(subscription);
    }

    void stop() {
        Runnable stream;
        Runnable reconnect;
        synchronized (this) {
            started = false;
            generation++;
            receiving = false;
            nextDelay = MIN_RECONNECT_DELAY;
            stream = cancelStream;
            reconnect = cancelReconnect;
            cancelStream = null;
            cancelReconnect = null;
        }
        runIfPresent(stream);
        runIfPresent(reconnect);
    }

    // The wallet just opened: a stream which waits for its next attempt, for example after WALLET_NOT_OPEN, is opened
    // now instead of after the delay
    void reconnectNowIfDown() {
        long subscription;
        Runnable reconnect;
        synchronized (this) {
            if (!started || cancelReconnect == null) {
                return;
            }
            reconnect = cancelReconnect;
            cancelReconnect = null;
            subscription = nextSubscription();
        }
        reconnect.run();
        subscribe(subscription);
    }

    // True while the current stream has delivered an event and has not failed or ended
    synchronized boolean isReceiving() {
        return receiving;
    }

    private long nextSubscription() {
        generation++;
        receiving = false;
        return generation;
    }

    private void subscribe(long subscription) {
        Runnable cancel = subscriber.subscribe(new WalletGrpcClient.WalletEventListener() {
            @Override
            public void onEvent(WalletEvent event) {
                if (markReceiving(subscription)) {
                    consumer.accept(event);
                }
            }

            @Override
            public void onError(WalletException exception) {
                onStreamEnded(subscription);
            }

            @Override
            public void onCompleted() {
                onStreamEnded(subscription);
            }
        });
        boolean current;
        synchronized (this) {
            current = subscription == generation;
            if (current) {
                cancelStream = cancel;
            }
        }
        if (!current) {
            cancel.run();
        }
    }

    private synchronized boolean markReceiving(long subscription) {
        if (subscription != generation) {
            return false;
        }
        receiving = true;
        nextDelay = MIN_RECONNECT_DELAY;
        return true;
    }

    private void onStreamEnded(long subscription) {
        Duration delay;
        boolean firstFailure;
        boolean wasReceiving;
        long next;
        synchronized (this) {
            if (subscription != generation || !started) {
                return;
            }
            wasReceiving = receiving;
            receiving = false;
            cancelStream = null;
            delay = nextDelay;
            firstFailure = delay.equals(MIN_RECONNECT_DELAY);
            nextDelay = nextDelay.multipliedBy(2).compareTo(MAX_RECONNECT_DELAY) > 0
                    ? MAX_RECONNECT_DELAY
                    : nextDelay.multipliedBy(2);
            // The generation of the retry is reserved now, so that a stop or a reconnectNowIfDown before the timer
            // fires makes the timer task a no-op
            next = nextSubscription();
        }
        if (wasReceiving) {
            // A failure of the action must not keep the stream down
            try {
                onDeliveringStreamLost.run();
            } catch (RuntimeException e) {
                log.error("The action for a lost wallet event stream failed", e);
            }
        }
        // Each failure after the stream delivered, or after the start, is logged once; the retries at the capped delay,
        // for example against a daemon without the stream, would repeat the line every minute
        if (firstFailure) {
            log.info("The wallet event stream is down; it is opened again in {} s", delay.toSeconds());
        } else {
            log.debug("The wallet event stream is still down; it is opened again in {} s", delay.toSeconds());
        }
        // A timer may run the task before schedule returns; the handle of a task that ran must not be kept, or a later
        // reconnectNowIfDown would take the open stream for a waiting one and open a second
        AtomicBoolean ran = new AtomicBoolean();
        Runnable cancel = timer.schedule(delay, () -> {
            synchronized (this) {
                if (next != generation || !started) {
                    return;
                }
                ran.set(true);
                cancelReconnect = null;
            }
            subscribe(next);
        });
        synchronized (this) {
            if (ran.get()) {
                return;
            }
            if (next == generation && started) {
                cancelReconnect = cancel;
                return;
            }
        }
        cancel.run();
    }

    private static void runIfPresent(@Nullable Runnable action) {
        if (action != null) {
            action.run();
        }
    }
}

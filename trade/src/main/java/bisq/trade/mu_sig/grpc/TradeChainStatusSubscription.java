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

package bisq.trade.mu_sig.grpc;

import bisq.common.mu_sig.MusigdException;
import bisq.common.mu_sig.MusigdOutcome;
import bisq.common.util.StringUtils;
import bisq.trade.mu_sig.MuSigDepositTxStatus;
import bisq.trade.protobuf.MusigGrpc;
import bisq.trade.protobuf.SubscribeTradeChainStatusRequest;
import bisq.trade.protobuf.TradeChainStatus;
import bisq.trade.protobuf.TradeOutputSpend;
import bisq.wallet.musigd.MusigdErrors;
import io.grpc.stub.ClientCallStreamObserver;
import io.grpc.stub.ClientResponseObserver;
import lombok.extern.slf4j.Slf4j;

import java.time.Duration;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;
import java.util.regex.Pattern;

/**
 * The chain status stream of one trade (SubscribeTradeChainStatus, bisq-musig ADR-0005 D5). Every message is a complete
 * snapshot, so a new stream after a failure loses nothing. The subscription opens the stream again after it failed or
 * ended, after 1 s doubling to 60 s, and when the first message does not arrive within the first-message deadline
 * (INV-0009-17). A permanent refusal, for example of a daemon whose chain engine is not up yet (ILLEGAL_STATE), of a
 * daemon without the RPC (UNIMPLEMENTED) or of one which does not know the trade yet, is asked again after 5 min, or
 * at once when the owner starts the subscription again, for example for a new daemon instance.
 * <p>
 * The listener runs on a gRPC thread and must not block.
 */
@Slf4j
public final class TradeChainStatusSubscription {
    public static final Duration FIRST_MESSAGE_DEADLINE = Duration.ofSeconds(60);
    static final Duration MIN_RECONNECT_DELAY = Duration.ofSeconds(1);
    static final Duration MAX_RECONNECT_DELAY = Duration.ofSeconds(60);
    static final Duration PERMANENT_ERROR_RETRY_DELAY = Duration.ofMinutes(5);
    // The daemon repeats its alerts in every snapshot; more than these are not kept
    static final int MAX_ALERTS = 16;
    private static final int MAX_ALERT_LENGTH = 200;
    private static final String DEPOSIT_CONFLICTED = "DepositConflicted";
    private static final Set<String> WARNING_SPEND_CLASSES = Set.of("Warning(Buyer)", "Warning(Seller)");
    // Shown and logged, so without control or bidi characters
    private static final Pattern NOT_PRINTABLE = Pattern.compile("[\\p{Cc}\\p{Cf}\\u2028\\u2029]");

    public interface Listener {
        void onDepositTxStatus(MuSigDepositTxStatus status);

        /**
         * @param willRetry false if the daemon refused the stream for good, for example without chain watch; it is
         *                  then asked again only after {@link #PERMANENT_ERROR_RETRY_DELAY}
         */
        void onUnavailable(MusigdException error, boolean willRetry);
    }

    /**
     * Runs a task after a delay and returns the action that cancels it.
     */
    @FunctionalInterface
    public interface Delayer {
        Runnable schedule(Duration delay, Runnable task);
    }

    private final String tradeId;
    private final Supplier<MusigGrpc.MusigStub> stub;
    private final Listener listener;
    private final Delayer delayer;

    // Guarded by this
    private boolean running;
    // Whether the stream waits for the slow retry after a permanent refusal
    private boolean refused;
    private int generation;
    private Duration nextDelay = MIN_RECONNECT_DELAY;
    private Optional<ClientCallStreamObserver<SubscribeTradeChainStatusRequest>> call = Optional.empty();
    private Optional<Runnable> cancelTimer = Optional.empty();

    public TradeChainStatusSubscription(String tradeId,
                                        Supplier<MusigGrpc.MusigStub> stub,
                                        Listener listener,
                                        Delayer delayer) {
        this.tradeId = tradeId;
        this.stub = stub;
        this.listener = listener;
        this.delayer = delayer;
    }

    /**
     * Opens the stream, or opens it again at once while it waits after a permanent refusal.
     */
    public synchronized void start() {
        if (running && !refused) {
            return;
        }
        running = true;
        nextDelay = MIN_RECONNECT_DELAY;
        open();
    }

    public synchronized void stop() {
        running = false;
        generation++;
        cancelCall();
        cancelTimer();
    }

    public synchronized boolean isRunning() {
        return running;
    }

    // Called with the lock
    private void open() {
        refused = false;
        int myGeneration = ++generation;
        cancelTimer();
        cancelTimer = Optional.of(delayer.schedule(FIRST_MESSAGE_DEADLINE, () -> onFirstMessageDeadline(myGeneration)));
        stub.get().subscribeTradeChainStatus(SubscribeTradeChainStatusRequest.newBuilder().setTradeId(tradeId).build(),
                new ClientResponseObserver<SubscribeTradeChainStatusRequest, TradeChainStatus>() {
                    @Override
                    public void beforeStart(ClientCallStreamObserver<SubscribeTradeChainStatusRequest> requestStream) {
                        synchronized (TradeChainStatusSubscription.this) {
                            if (myGeneration == generation) {
                                call = Optional.of(requestStream);
                            }
                        }
                    }

                    @Override
                    public void onNext(TradeChainStatus snapshot) {
                        onSnapshot(myGeneration, snapshot);
                    }

                    @Override
                    public void onError(Throwable throwable) {
                        onEnd(myGeneration, MusigdErrors.toMusigdException("SubscribeTradeChainStatus", throwable, false));
                    }

                    @Override
                    public void onCompleted() {
                        onEnd(myGeneration, null);
                    }
                });
    }

    private void onSnapshot(int myGeneration, TradeChainStatus snapshot) {
        synchronized (this) {
            if (myGeneration != generation) {
                return;
            }
            cancelTimer();
            nextDelay = MIN_RECONNECT_DELAY;
        }
        toDepositTxStatus(snapshot).ifPresentOrElse(status -> {
            try {
                listener.onDepositTxStatus(status);
            } catch (RuntimeException e) {
                log.error("Handling the chain status of trade {} failed", tradeId, e);
            }
        }, () -> log.warn("musigd sent a chain status of trade {} without a valid deposit txid", tradeId));
    }

    private void onEnd(int myGeneration, MusigdException error) {
        boolean willRetry;
        synchronized (this) {
            if (myGeneration != generation || !running) {
                return;
            }
            call = Optional.empty();
            cancelTimer();
            willRetry = error == null || isRetryable(error);
            Duration delay;
            if (willRetry) {
                delay = nextDelay;
                nextDelay = nextDelay.multipliedBy(2).compareTo(MAX_RECONNECT_DELAY) > 0
                        ? MAX_RECONNECT_DELAY
                        : nextDelay.multipliedBy(2);
            } else {
                // One call per trade every few minutes; a stop would leave the trade unwatched until a restart
                delay = PERMANENT_ERROR_RETRY_DELAY;
                refused = true;
            }
            int retryGeneration = ++generation;
            cancelTimer = Optional.of(delayer.schedule(delay, () -> reopen(retryGeneration)));
        }
        if (error != null) {
            log.warn("The chain status stream of trade {} failed: {}. Retry: {}", tradeId, error.getSummary(),
                    willRetry);
            try {
                listener.onUnavailable(error, willRetry);
            } catch (RuntimeException e) {
                log.error("Handling the failed chain status stream of trade {} failed", tradeId, e);
            }
        } else {
            log.info("The chain status stream of trade {} ended. We open it again.", tradeId);
        }
    }

    private synchronized void onFirstMessageDeadline(int myGeneration) {
        if (myGeneration != generation || !running) {
            return;
        }
        log.warn("The chain status stream of trade {} sent no message within {} s. We open it again.", tradeId,
                FIRST_MESSAGE_DEADLINE.toSeconds());
        // The cancelled call ends with an error of an older generation, which is then ignored
        generation++;
        cancelCall();
        open();
    }

    private synchronized void reopen(int retryGeneration) {
        if (retryGeneration == generation && running) {
            open();
        }
    }

    // Without chain watch the daemon answers ILLEGAL_STATE, a daemon without the RPC UNIMPLEMENTED, and a daemon which
    // lost the trade TRADE_NOT_FOUND: all permanent until the daemon changes, so they get the slow retry
    private static boolean isRetryable(MusigdException error) {
        return error.getOutcome() != MusigdOutcome.NOT_APPLIED_PERMANENT;
    }

    private void cancelCall() {
        call.ifPresent(observer -> observer.cancel("The trade no longer needs the chain status", null));
        call = Optional.empty();
    }

    private void cancelTimer() {
        cancelTimer.ifPresent(Runnable::run);
        cancelTimer = Optional.empty();
    }

    /**
     * The txid arrives in the byte order of the tx encoding, the reverse of the hex of block explorers.
     */
    static Optional<MuSigDepositTxStatus> toDepositTxStatus(TradeChainStatus snapshot) {
        byte[] txId = snapshot.getDepositTxId().toByteArray();
        if (txId.length != 32) {
            return Optional.empty();
        }
        byte[] reversed = new byte[32];
        for (int i = 0; i < 32; i++) {
            reversed[i] = txId[31 - i];
        }
        int confirmations = (int) Math.min(Integer.toUnsignedLong(snapshot.getDepositConfirmations()), Integer.MAX_VALUE);
        int tipHeight = (int) Math.min(Integer.toUnsignedLong(snapshot.getTipHeight()), Integer.MAX_VALUE);
        List<String> alerts = snapshot.getAlertsList().stream()
                .limit(MAX_ALERTS)
                .map(alert -> StringUtils.truncate(NOT_PRINTABLE.matcher(alert).replaceAll("?"),
                        MAX_ALERT_LENGTH))
                .toList();
        boolean depositConflicted = snapshot.getSpendsList().stream()
                .map(TradeOutputSpend::getSpendClass)
                .anyMatch(DEPOSIT_CONFLICTED::equals);
        // The two Warning Txs conflict, so at most one confirms. A count above the blocks up to the tip is dropped
        int warningTxConfirmations = (int) snapshot.getSpendsList().stream()
                .filter(spend -> WARNING_SPEND_CLASSES.contains(spend.getSpendClass()))
                .mapToLong(spend -> Integer.toUnsignedLong(spend.getNumConfirmations()))
                .filter(value -> value <= tipHeight)
                .max()
                .orElse(0);
        return Optional.of(new MuSigDepositTxStatus(HexFormat.of().formatHex(reversed), confirmations, tipHeight,
                alerts, depositConflicted, warningTxConfirmations));
    }
}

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

import bisq.common.mu_sig.MusigdException;
import bisq.common.mu_sig.MusigdReason;
import bisq.trade.exceptions.TradeProtocolFailure;
import bisq.trade.mu_sig.protocol.MuSigStepFailurePolicy;
import bisq.trade.mu_sig.protocol.MuSigTradeState;
import bisq.trade.protobuf.AbortTradeSetupRequest;
import bisq.trade.protobuf.AbortTradeSetupResponse;
import bisq.trade.protobuf.MusigGrpc;
import bisq.wallet.musigd.MusigdErrors;
import io.grpc.StatusRuntimeException;
import lombok.extern.slf4j.Slf4j;

import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import java.util.function.BiFunction;
import java.util.function.BooleanSupplier;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * Asks musigd to abort a trade setup which this node ended, so that the daemon unlocks the coins which the setup
 * reserved (AbortTradeSetup, bisq-musig ADR-0004 D5 and D7, musigd-client.md rule 34). musigd decides from its own
 * record under the lock of the trade and refuses a trade whose SignDepositTx committed (TRADE_COMMITTED), so the call
 * never unlocks a coin of a committed trade. The call is idempotent. This class makes one call per trade at a time on
 * its own executor, so a slow daemon holds no worker of the trade lanes; it retries an answer which can still change
 * and leaves a trade whose retries ran out to the next {@link #resume()}.
 */
@Slf4j
public final class MuSigSetupRelease {
    // Not derived: 1 s doubling to 60 s gives about four minutes of retries. musigd also retries a refused unlock at
    // each of its sweeps and aborts every uncommitted setup at its SETUP_TTL, so a longer client retry adds little
    static final int MAX_ATTEMPTS = 10;
    static final String RPC_NAME = "AbortTradeSetup";

    public enum Outcome {
        // musigd aborted the setup, now or before, and no coin of it stays locked
        RELEASED(true),
        // musigd aborted the setup, but the wallet refused an unlock or a stored record which does not load holds coins
        // back; musigd retries them itself
        PENDING(false),
        // musigd never had the trade, so it holds no coin for it
        NOTHING_RESERVED(true),
        // The own SignDepositTx committed in musigd: nothing changed, the coins stay reserved for the trade
        COMMITTED(true),
        // A refusal which a repeat does not change, for example a daemon without the call (UNIMPLEMENTED) or a trade
        // whose record does not load (TRADE_QUARANTINED)
        REFUSED(true),
        // The call may succeed later: musigd was not reachable or busy, or the abort may not be stored yet
        RETRY(false);

        private final boolean isFinal;

        Outcome(boolean isFinal) {
            this.isFinal = isFinal;
        }

        public boolean isFinal() {
            return isFinal;
        }
    }

    /**
     * The answer of one call: its outcome, the numbers of coins which it unlocked and which stay locked, and the error
     * of a failed call. The coins themselves are not kept: bisq2 decides nothing by them.
     */
    public record Answer(Outcome outcome,
                         boolean alreadyAborted,
                         int releasedCoins,
                         int pendingCoins,
                         Optional<MusigdException> error) {
        public static Answer of(AbortTradeSetupResponse response) {
            int pending = response.getPendingCoinsCount();
            return new Answer(pending == 0 ? Outcome.RELEASED : Outcome.PENDING, response.getAlreadyAborted(),
                    response.getReleasedCoinsCount(), pending, Optional.empty());
        }

        public static Answer of(MusigdException error) {
            Outcome outcome;
            if (error.getReason() == MusigdReason.TRADE_NOT_FOUND) {
                outcome = Outcome.NOTHING_RESERVED;
            } else if (error.getReason() == MusigdReason.TRADE_COMMITTED) {
                outcome = Outcome.COMMITTED;
            } else {
                outcome = switch (error.getOutcome()) {
                    case NOT_APPLIED_PERMANENT -> Outcome.REFUSED;
                    case NOT_APPLIED_RETRYABLE, MAYBE_APPLIED -> Outcome.RETRY;
                };
            }
            return new Answer(outcome, false, 0, 0, Optional.of(error));
        }
    }

    /**
     * Whether the trade is a setup which this node ended: FAILED or FAILED_AT_PEER, whatever the failure. A trade with
     * the write-ahead marker fails only on musigd's word that its SignDepositTx did not commit (SETUP_ABORTED, or the
     * status aborted, or setup with a refused step, with the open exception of step-failures.md rule 11), and a peer's
     * report does not fail it. The one failure of a committed trade is DEPOSIT_TIMED_OUT, whose deposit inputs musigd
     * reclaimed, which gets no call.
     * {@link #release} still asks musigd's status for a trade with the marker before it calls.
     */
    public static boolean isEndedSetup(MuSigTrade trade) {
        MuSigTradeState state = trade.getTradeState();
        return (state == MuSigTradeState.FAILED || state == MuSigTradeState.FAILED_AT_PEER)
                && trade.getTradeProtocolFailure() != TradeProtocolFailure.DEPOSIT_TIMED_OUT;
    }

    /**
     * Releases the setup of an ended trade, outside of any monitor. A trade without the write-ahead marker did not ask
     * musigd for its SignDepositTx as far as the trade store shows, so the call is made at once; musigd refuses it with
     * TRADE_COMMITTED if its own record shows the signing. With the marker the trade's SignDepositTx may have
     * reached musigd, so musigd's status (GetTradeStatus) decides first: only a setup which musigd holds as SETUP or
     * ABORTED is aborted, and no call is made for a trade which musigd holds as committed.
     */
    public static Answer release(String tradeId,
                                 boolean isMarkerWritten,
                                 Function<String, Optional<MuSigDaemonTradeStatus>> readStatus,
                                 Supplier<MusigGrpc.MusigBlockingStub> stub) {
        if (isMarkerWritten) {
            Optional<MuSigDaemonTradeStatus> status;
            try {
                status = readStatus.apply(tradeId);
            } catch (MusigdException e) {
                return Answer.of(e);
            }
            Optional<Outcome> withoutCall = outcomeWithoutCall(status);
            if (withoutCall.isPresent()) {
                String reported = status.map(MuSigDaemonTradeStatus::status).map(Enum::name).orElse("TRADE_NOT_FOUND");
                if (withoutCall.get() == Outcome.COMMITTED) {
                    // Not expected: the failure policy fails a trade with the marker only on musigd's word that its
                    // SignDepositTx did not commit (step-failures.md rule 11 has the open exception). No call is made,
                    // so nothing is lost, and musigd keeps the coins for the trade. A warning, as the stored trade
                    // gets it again at each start
                    log.warn("We do not ask musigd to abort the setup of trade {}, as it reports the trade as {}, "
                            + "which its SignDepositTx committed, although the trade failed before its commit point",
                            tradeId, reported);
                } else {
                    log.info("We do not ask musigd to abort the setup of trade {}, as it reports the trade as {}",
                            tradeId, reported);
                }
                return new Answer(withoutCall.get(), false, 0, 0, Optional.empty());
            }
        }
        return abortTradeSetup(stub.get(), tradeId);
    }

    // Empty if the setup is to be aborted
    static Optional<Outcome> outcomeWithoutCall(Optional<MuSigDaemonTradeStatus> status) {
        if (status.isEmpty()) {
            return Optional.of(Outcome.NOTHING_RESERVED);
        }
        return switch (status.get().status()) {
            case SETUP, ABORTED -> Optional.empty();
            case LIVE, DEGRADED -> Optional.of(Outcome.COMMITTED);
            // A record which does not load, or a status which this client does not know, decides nothing; musigd's
            // own SETUP_TTL abort and restart still end an uncommitted setup
            case UNLOADABLE, UNKNOWN -> Optional.of(Outcome.REFUSED);
        };
    }

    /**
     * Calls AbortTradeSetup for the trade, outside of any monitor.
     */
    public static Answer abortTradeSetup(MusigGrpc.MusigBlockingStub stub, String tradeId) {
        try {
            return Answer.of(stub.abortTradeSetup(AbortTradeSetupRequest.newBuilder().setTradeId(tradeId).build()));
        } catch (StatusRuntimeException e) {
            // An error without a detail may have applied: the call changes state (musigd-client.md rule 20)
            return Answer.of(MusigdErrors.toMusigdException(RPC_NAME, e, true));
        }
    }

    private enum State {
        // Waits for a ready daemon or for the next resume
        WAITING,
        // A call is queued or runs
        CALLING,
        // A retry timer runs
        SCHEDULED
    }

    private static final class Release {
        private final Supplier<Answer> call;
        private State state = State.WAITING;
        private int attempts;
        private Runnable cancelRetry = () -> {
        };

        private Release(Supplier<Answer> call) {
            this.call = call;
        }
    }

    private final BooleanSupplier isDaemonReady;
    private final Executor executor;
    // Runs the task after the delay and returns what cancels it
    private final BiFunction<Duration, Runnable, Runnable> scheduler;
    // Guarded by this. A trade is in it from its request until a final answer
    private final Map<String, Release> releaseByTradeId = new HashMap<>();
    // Guarded by this
    private boolean isShutDown;

    public MuSigSetupRelease(BooleanSupplier isDaemonReady,
                             Executor executor,
                             BiFunction<Duration, Runnable, Runnable> scheduler) {
        this.isDaemonReady = isDaemonReady;
        this.executor = executor;
        this.scheduler = scheduler;
    }

    /**
     * Asks for the release of the trade's setup with the given call. A trade whose release is requested already keeps
     * its first request. Without a ready daemon the call waits for {@link #resume()}, as the trade service calls no
     * trade RPC on its own then (step-failures.md rule 15).
     */
    public void request(String tradeId, Supplier<Answer> call) {
        synchronized (this) {
            if (isShutDown || releaseByTradeId.containsKey(tradeId)) {
                return;
            }
            releaseByTradeId.put(tradeId, new Release(call));
        }
        submitIfReady(tradeId);
    }

    /**
     * Calls again for every trade whose release waits, with a new count of attempts. The trade service runs it when
     * the daemon becomes ready, at the other resumes of its trades and at each setup expiry sweep.
     */
    public void resume() {
        List<String> waiting;
        synchronized (this) {
            waiting = releaseByTradeId.entrySet().stream()
                    .filter(entry -> entry.getValue().state == State.WAITING)
                    .map(Map.Entry::getKey)
                    .toList();
            waiting.forEach(tradeId -> releaseByTradeId.get(tradeId).attempts = 0);
        }
        waiting.forEach(this::submitIfReady);
    }

    public void shutdown() {
        synchronized (this) {
            isShutDown = true;
            releaseByTradeId.values().forEach(release -> release.cancelRetry.run());
            releaseByTradeId.clear();
        }
    }

    public synchronized boolean isRequested(String tradeId) {
        return releaseByTradeId.containsKey(tradeId);
    }

    private void submitIfReady(String tradeId) {
        if (!isDaemonReady.getAsBoolean()) {
            log.info("The release of the setup of trade {} waits until musigd is ready for trades", tradeId);
            return;
        }
        synchronized (this) {
            Release release = releaseByTradeId.get(tradeId);
            if (isShutDown || release == null || release.state != State.WAITING) {
                return;
            }
            release.state = State.CALLING;
        }
        try {
            executor.execute(() -> call(tradeId));
        } catch (RejectedExecutionException e) {
            log.warn("The release of the setup of trade {} waits for the next resume: {}", tradeId, e.getMessage());
            synchronized (this) {
                Optional.ofNullable(releaseByTradeId.get(tradeId)).ifPresent(release -> release.state = State.WAITING);
            }
        }
    }

    private void call(String tradeId) {
        Release release;
        synchronized (this) {
            release = releaseByTradeId.get(tradeId);
            if (isShutDown || release == null) {
                return;
            }
        }
        Answer answer;
        try {
            answer = release.call.get();
        } catch (RuntimeException e) {
            // For example a client which is not initialized yet; a repeat can succeed
            log.warn("The release of the setup of trade {} failed: {}", tradeId, e.getClass().getSimpleName());
            answer = new Answer(Outcome.RETRY, false, 0, 0, Optional.empty());
        }
        logAnswer(tradeId, answer);
        synchronized (this) {
            if (isShutDown || releaseByTradeId.get(tradeId) != release) {
                return;
            }
            if (answer.outcome().isFinal()) {
                releaseByTradeId.remove(tradeId);
                return;
            }
            release.attempts++;
            if (release.attempts >= MAX_ATTEMPTS) {
                log.warn("The release of the setup of trade {} stays open after {} calls. The next resume of the "
                        + "trades or the next setup expiry sweep calls again, and musigd aborts the setup at its "
                        + "SETUP_TTL itself.", tradeId, release.attempts);
                release.state = State.WAITING;
                return;
            }
            release.state = State.SCHEDULED;
            Duration delay = MuSigStepFailurePolicy.retryDelay(release.attempts);
            release.cancelRetry = scheduler.apply(delay, () -> retry(tradeId, release));
        }
    }

    private void retry(String tradeId, Release release) {
        synchronized (this) {
            if (isShutDown || releaseByTradeId.get(tradeId) != release || release.state != State.SCHEDULED) {
                return;
            }
            release.state = State.WAITING;
        }
        submitIfReady(tradeId);
    }

    // The coins are counted, not named: bisq2 decides nothing by them
    private static void logAnswer(String tradeId, Answer answer) {
        String error = answer.error().map(MusigdException::getSummary).orElse("no detail");
        switch (answer.outcome()) {
            case RELEASED -> log.info("musigd released the setup of trade {} (aborted before: {}, coins unlocked: {})",
                    tradeId, answer.alreadyAborted(), answer.releasedCoins());
            case PENDING -> log.info("musigd aborted the setup of trade {} (aborted before: {}), but {} coins stay "
                            + "locked for now; musigd retries them, and so do we (coins unlocked: {})", tradeId,
                    answer.alreadyAborted(), answer.pendingCoins(), answer.releasedCoins());
            case NOTHING_RESERVED -> log.info("musigd does not know trade {}, so it reserved no coin for it", tradeId);
            // Only musigd's own refusal is an error, with the marker or without: bisq2 took the trade as ended before
            // the commit point. Normally the trade has no marker, for example a trade store older than musigd's. A
            // status which shows the trade as committed was logged where it was read
            case COMMITTED -> answer.error().ifPresent(refusal -> log.error("We ended trade {} before the commit "
                    + "point, but musigd refused its abort as its SignDepositTx committed ({}). musigd keeps the trade "
                    + "and its coins reserved until its DepositTx or a conflicting spend is final, and reclaims the "
                    + "coins at the deposit timeout. A mediator can help with the funds of the trade.", tradeId,
                    refusal.getSummary()));
            case REFUSED -> log.warn("musigd refused the release of the setup of trade {} ({}). musigd aborts an "
                    + "uncommitted setup at its SETUP_TTL and at its restart itself.", tradeId, error);
            case RETRY -> log.info("The release of the setup of trade {} is tried again later ({})", tradeId, error);
        }
    }
}

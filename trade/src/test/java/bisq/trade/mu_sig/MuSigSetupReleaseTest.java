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

import bisq.common.mu_sig.MusigdReason;
import bisq.trade.exceptions.TradeProtocolFailure;
import bisq.trade.mu_sig.protocol.MuSigTradeState;
import bisq.musigd.protobuf.ErrorDetail;
import bisq.musigd.protobuf.Outcome;
import bisq.musigd.protobuf.Reason;
import bisq.trade.mu_sig.MuSigSetupRelease.Answer;
import bisq.trade.protobuf.AbortTradeSetupRequest;
import bisq.trade.protobuf.AbortTradeSetupResponse;
import bisq.trade.protobuf.MusigGrpc;
import bisq.wallet.musigd.MusigdErrors;
import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import io.grpc.Grpc;
import io.grpc.InsecureChannelCredentials;
import io.grpc.InsecureServerCredentials;
import io.grpc.ManagedChannel;
import io.grpc.Server;
import io.grpc.Status;
import io.grpc.StatusRuntimeException;
import io.grpc.stub.StreamObserver;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.slf4j.LoggerFactory;

import java.time.Duration;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Queue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

import static bisq.trade.TestLogs.loggedEvents;
import static bisq.trade.mu_sig.MusigdTestFailures.failure;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class MuSigSetupReleaseTest {
    private static final String TRADE_ID = "trade-1";

    // bisq-musig ADR-0004 D7: the answers of AbortTradeSetup and what bisq2 makes of them
    @ParameterizedTest
    @CsvSource({
            "NOT_FOUND, REASON_TRADE_NOT_FOUND, OUTCOME_NOT_APPLIED_PERMANENT, NOTHING_RESERVED",
            "FAILED_PRECONDITION, REASON_TRADE_COMMITTED, OUTCOME_NOT_APPLIED_PERMANENT, COMMITTED",
            "FAILED_PRECONDITION, REASON_TRADE_QUARANTINED, OUTCOME_NOT_APPLIED_PERMANENT, REFUSED",
            "INVALID_ARGUMENT, REASON_INVALID_REQUEST, OUTCOME_NOT_APPLIED_PERMANENT, REFUSED",
            "INTERNAL, REASON_STORE_FAILURE, OUTCOME_MAYBE_APPLIED, RETRY",
            "UNAVAILABLE, REASON_STORE_LOCKED, OUTCOME_NOT_APPLIED_RETRYABLE, RETRY",
            "UNAVAILABLE, REASON_DAEMON_NOT_READY, OUTCOME_NOT_APPLIED_RETRYABLE, RETRY",
            "UNAVAILABLE, REASON_SHUTTING_DOWN, OUTCOME_NOT_APPLIED_RETRYABLE, RETRY"})
    void eachDaemonAnswerHasItsOutcome(Status.Code code, Reason reason, Outcome outcome,
                                       MuSigSetupRelease.Outcome expected) {
        Answer answer = Answer.of(MusigdErrors.toMusigdException(MuSigSetupRelease.RPC_NAME,
                failure(code, reason, outcome), true));

        assertThat(answer.outcome()).isEqualTo(expected);
        assertThat(answer.error()).isPresent();
    }

    // musigd-client.md rules 19 and 20: a daemon without AbortTradeSetup (an older musigd) has no such call, so a repeat would not
    // change its answer. An error of the transport and a reason unknown to bisq2 may have applied, so they are repeated
    @Test
    void onlyADaemonWithoutTheCallEndsTheReleaseWithoutAReason() {
        Answer unimplemented = Answer.of(MusigdErrors.toMusigdException(MuSigSetupRelease.RPC_NAME,
                Status.UNIMPLEMENTED.asRuntimeException(), true));
        Answer deadline = Answer.of(MusigdErrors.toMusigdException(MuSigSetupRelease.RPC_NAME,
                Status.DEADLINE_EXCEEDED.asRuntimeException(), true));
        Answer unknownReason = Answer.of(MusigdErrors.toMusigdException(MuSigSetupRelease.RPC_NAME,
                failure(Status.Code.FAILED_PRECONDITION, ErrorDetail.newBuilder().setReasonValue(9999)
                        .setOutcome(Outcome.OUTCOME_MAYBE_APPLIED).build()), true));

        assertThat(unimplemented.outcome()).isEqualTo(MuSigSetupRelease.Outcome.REFUSED);
        assertThat(deadline.outcome()).isEqualTo(MuSigSetupRelease.Outcome.RETRY);
        assertThat(unknownReason.outcome()).isEqualTo(MuSigSetupRelease.Outcome.RETRY);
    }

    @Test
    void aResponseWithoutPendingCoinsIsReleasedAndOneWithPendingCoinsIsRetried() {
        Answer released = Answer.of(AbortTradeSetupResponse.newBuilder()
                .addReleasedCoins(coin(1)).addReleasedCoins(coin(2)).build());
        Answer repeat = Answer.of(AbortTradeSetupResponse.newBuilder().setAlreadyAborted(true).build());
        Answer pending = Answer.of(AbortTradeSetupResponse.newBuilder()
                .addReleasedCoins(coin(1)).addPendingCoins(coin(2)).build());

        assertThat(released).isEqualTo(new Answer(MuSigSetupRelease.Outcome.RELEASED, false, 2, 0,
                Optional.empty()));
        assertThat(repeat.outcome()).isEqualTo(MuSigSetupRelease.Outcome.RELEASED);
        assertThat(repeat.alreadyAborted()).isTrue();
        assertThat(pending.outcome()).isEqualTo(MuSigSetupRelease.Outcome.PENDING);
        assertThat(pending.outcome().isFinal()).isFalse();
        assertThat(pending.pendingCoins()).isEqualTo(1);
    }

    // The call sends the trade ID and reads the answer and an error with its detail
    @Test
    void theCallSendsTheTradeIdAndReadsTheAnswer() throws Exception {
        List<String> requested = new ArrayList<>();
        Queue<Object> answers = new ArrayDeque<>(List.of(
                AbortTradeSetupResponse.newBuilder().addReleasedCoins(coin(1)).build(),
                failure(Status.Code.FAILED_PRECONDITION, Reason.REASON_TRADE_COMMITTED,
                        Outcome.OUTCOME_NOT_APPLIED_PERMANENT)));
        Server server = Grpc.newServerBuilderForPort(0, InsecureServerCredentials.create())
                .addService(new MusigGrpc.MusigImplBase() {
                    @Override
                    public void abortTradeSetup(AbortTradeSetupRequest request,
                                                StreamObserver<AbortTradeSetupResponse> responseObserver) {
                        requested.add(request.getTradeId());
                        Object answer = answers.remove();
                        if (answer instanceof AbortTradeSetupResponse response) {
                            responseObserver.onNext(response);
                            responseObserver.onCompleted();
                        } else {
                            responseObserver.onError((StatusRuntimeException) answer);
                        }
                    }
                })
                .build()
                .start();
        ManagedChannel channel = Grpc.newChannelBuilderForAddress("127.0.0.1", server.getPort(),
                InsecureChannelCredentials.create()).build();
        try {
            MusigGrpc.MusigBlockingStub stub = MusigGrpc.newBlockingStub(channel);

            Answer first = MuSigSetupRelease.abortTradeSetup(stub, TRADE_ID);
            Answer second = MuSigSetupRelease.abortTradeSetup(stub, TRADE_ID);

            assertThat(requested).containsExactly(TRADE_ID, TRADE_ID);
            assertThat(first.outcome()).isEqualTo(MuSigSetupRelease.Outcome.RELEASED);
            assertThat(first.releasedCoins()).isEqualTo(1);
            assertThat(second.outcome()).isEqualTo(MuSigSetupRelease.Outcome.COMMITTED);
            assertThat(second.error().orElseThrow().getReason()).isEqualTo(MusigdReason.TRADE_COMMITTED);
        } finally {
            channel.shutdownNow();
            server.shutdownNow();
            server.awaitTermination(5, TimeUnit.SECONDS);
        }
    }

    @Test
    void aSecondRequestForATradeWhoseReleaseRunsMakesNoSecondCall() {
        Fixture fixture = new Fixture();
        fixture.request(released());
        fixture.request(released());

        fixture.runQueuedCalls();

        assertThat(fixture.calls.get()).isEqualTo(1);
        assertThat(fixture.release.isRequested(TRADE_ID)).isFalse();
    }

    // ADR-0004 D7: a repeat after STORE_FAILURE completes the abort
    @Test
    void aStoreFailureIsRetriedAfterTheBackoffAndTheRepeatCompletesTheRelease() {
        Fixture fixture = new Fixture();
        fixture.request(error(Status.Code.INTERNAL, Reason.REASON_STORE_FAILURE, Outcome.OUTCOME_MAYBE_APPLIED),
                released());

        fixture.runQueuedCalls();
        assertThat(fixture.calls.get()).isEqualTo(1);
        assertThat(fixture.delays).containsExactly(Duration.ofSeconds(1));

        fixture.runRetryTimers();
        fixture.runQueuedCalls();

        assertThat(fixture.calls.get()).isEqualTo(2);
        assertThat(fixture.release.isRequested(TRADE_ID)).isFalse();
    }

    @Test
    void anUnreachableDaemonAndPendingCoinsAreRetriedWithABackoff() {
        Fixture fixture = new Fixture();
        fixture.request(error(Status.Code.UNAVAILABLE, Reason.REASON_STORE_LOCKED,
                        Outcome.OUTCOME_NOT_APPLIED_RETRYABLE),
                () -> Answer.of(AbortTradeSetupResponse.newBuilder().addPendingCoins(coin(1)).build()),
                released());

        for (int i = 0; i < 3; i++) {
            fixture.runQueuedCalls();
            fixture.runRetryTimers();
        }

        assertThat(fixture.calls.get()).isEqualTo(3);
        assertThat(fixture.delays).containsExactly(Duration.ofSeconds(1), Duration.ofSeconds(2));
        assertThat(fixture.release.isRequested(TRADE_ID)).isFalse();
    }

    @ParameterizedTest
    @CsvSource({
            "NOT_FOUND, REASON_TRADE_NOT_FOUND, OUTCOME_NOT_APPLIED_PERMANENT",
            "FAILED_PRECONDITION, REASON_TRADE_COMMITTED, OUTCOME_NOT_APPLIED_PERMANENT",
            "FAILED_PRECONDITION, REASON_TRADE_QUARANTINED, OUTCOME_NOT_APPLIED_PERMANENT"})
    void aFinalRefusalEndsTheRelease(Status.Code code, Reason reason, Outcome outcome) {
        Fixture fixture = new Fixture();
        fixture.request(error(code, reason, outcome), released());

        fixture.runQueuedCalls();
        fixture.runRetryTimers();
        fixture.runQueuedCalls();

        assertThat(fixture.calls.get()).isEqualTo(1);
        assertThat(fixture.delays).isEmpty();
        assertThat(fixture.release.isRequested(TRADE_ID)).isFalse();
    }

    // Only musigd's refusal is an error, normally of a trade without the marker. A status which shows a failed trade
    // with the marker as committed is not expected, but the trade gets no call and asks again at each start, so it is
    // a warning
    @Test
    void onlyMusigdsRefusalOfACommittedTradeIsLoggedAsAnError() {
        Logger logger = (Logger) LoggerFactory.getLogger(MuSigSetupRelease.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        try {
            Fixture byStatus = new Fixture();
            byStatus.request(() -> MuSigSetupRelease.release(TRADE_ID, true,
                    tradeId -> Optional.of(status(MuSigDaemonTradeStatus.Status.LIVE)), () -> {
                        throw new AssertionError("no call");
                    }));
            byStatus.runQueuedCalls();
            assertThat(errors(appender)).isEmpty();
            assertThat(loggedEvents(appender)).anySatisfy(event -> {
                assertThat(event.getLevel()).isEqualTo(Level.WARN);
                assertThat(event.getFormattedMessage()).contains(TRADE_ID, "LIVE");
            });

            Fixture byRefusal = new Fixture();
            byRefusal.request(error(Status.Code.FAILED_PRECONDITION, Reason.REASON_TRADE_COMMITTED,
                    Outcome.OUTCOME_NOT_APPLIED_PERMANENT));
            byRefusal.runQueuedCalls();
            assertThat(errors(appender)).singleElement()
                    .satisfies(event -> assertThat(event.getFormattedMessage()).contains(TRADE_ID));
            assertThat(byStatus.release.isRequested(TRADE_ID)).isFalse();
            assertThat(byRefusal.release.isRequested(TRADE_ID)).isFalse();
        } finally {
            logger.detachAppender(appender);
        }
    }

    private static List<ILoggingEvent> errors(ListAppender<ILoggingEvent> appender) {
        return loggedEvents(appender).stream().filter(event -> event.getLevel() == Level.ERROR).toList();
    }

    @Test
    void aDaemonWithoutTheCallIsNotAskedAgain() {
        Fixture fixture = new Fixture();
        fixture.request(() -> Answer.of(MusigdErrors.toMusigdException(MuSigSetupRelease.RPC_NAME,
                Status.UNIMPLEMENTED.asRuntimeException(), true)), released());

        fixture.runQueuedCalls();
        fixture.release.resume();
        fixture.runQueuedCalls();

        assertThat(fixture.calls.get()).isEqualTo(1);
        assertThat(fixture.delays).isEmpty();
    }

    // step-failures.md rule 15: no trade RPC on its own while musigd is not ready
    @Test
    void withoutAReadyDaemonTheCallWaitsForTheResume() {
        Fixture fixture = new Fixture();
        fixture.ready.set(false);
        fixture.request(released());

        fixture.runQueuedCalls();
        assertThat(fixture.calls.get()).isZero();

        fixture.ready.set(true);
        fixture.release.resume();
        fixture.runQueuedCalls();

        assertThat(fixture.calls.get()).isEqualTo(1);
        assertThat(fixture.release.isRequested(TRADE_ID)).isFalse();
    }

    @Test
    void aRetryWhileTheDaemonIsNotReadyWaitsForTheResume() {
        Fixture fixture = new Fixture();
        fixture.request(error(Status.Code.UNAVAILABLE, Reason.REASON_STORE_LOCKED,
                Outcome.OUTCOME_NOT_APPLIED_RETRYABLE), released());
        fixture.runQueuedCalls();

        fixture.ready.set(false);
        fixture.runRetryTimers();
        fixture.runQueuedCalls();
        assertThat(fixture.calls.get()).isEqualTo(1);

        fixture.ready.set(true);
        fixture.release.resume();
        fixture.runQueuedCalls();
        assertThat(fixture.calls.get()).isEqualTo(2);
    }

    @Test
    void theRetriesStopAfterTheirBoundAndTheNextResumeCallsAgain() {
        Fixture fixture = new Fixture();
        Supplier<Answer> unreachable = error(Status.Code.UNAVAILABLE, Reason.REASON_STORE_LOCKED,
                Outcome.OUTCOME_NOT_APPLIED_RETRYABLE);
        fixture.requestAlways(unreachable);

        for (int i = 0; i < 2 * MuSigSetupRelease.MAX_ATTEMPTS; i++) {
            fixture.runQueuedCalls();
            fixture.runRetryTimers();
        }
        assertThat(fixture.calls.get()).isEqualTo(MuSigSetupRelease.MAX_ATTEMPTS);
        assertThat(fixture.delays).hasSize(MuSigSetupRelease.MAX_ATTEMPTS - 1);
        assertThat(fixture.delays.get(fixture.delays.size() - 1)).isEqualTo(Duration.ofSeconds(60));
        assertThat(fixture.release.isRequested(TRADE_ID)).isTrue();

        fixture.release.resume();
        fixture.runQueuedCalls();
        assertThat(fixture.calls.get()).isEqualTo(MuSigSetupRelease.MAX_ATTEMPTS + 1);
    }

    @Test
    void aRuntimeExceptionOfTheCallIsRetried() {
        Fixture fixture = new Fixture();
        fixture.request(() -> {
            throw new IllegalStateException("no stub");
        }, released());

        fixture.runQueuedCalls();
        fixture.runRetryTimers();
        fixture.runQueuedCalls();

        assertThat(fixture.calls.get()).isEqualTo(2);
        assertThat(fixture.release.isRequested(TRADE_ID)).isFalse();
    }

    @Test
    void aRejectedCallWaitsForTheResume() {
        Fixture fixture = new Fixture();
        fixture.rejectCalls.set(true);
        fixture.request(released());
        assertThat(fixture.release.isRequested(TRADE_ID)).isTrue();

        fixture.rejectCalls.set(false);
        fixture.release.resume();
        fixture.runQueuedCalls();

        assertThat(fixture.calls.get()).isEqualTo(1);
    }

    @Test
    void theShutdownStopsTheRetriesAndTakesNoNewRequest() {
        Fixture fixture = new Fixture();
        fixture.request(error(Status.Code.UNAVAILABLE, Reason.REASON_STORE_LOCKED,
                Outcome.OUTCOME_NOT_APPLIED_RETRYABLE), released());
        fixture.runQueuedCalls();

        fixture.release.shutdown();
        fixture.runRetryTimers();
        fixture.runQueuedCalls();
        fixture.release.request("trade-2", released());
        fixture.runQueuedCalls();

        assertThat(fixture.calls.get()).isEqualTo(1);
        assertThat(fixture.cancelled.get()).isEqualTo(1);
        assertThat(fixture.release.isRequested(TRADE_ID)).isFalse();
        assertThat(fixture.release.isRequested("trade-2")).isFalse();
    }

    // mu-sig-pending-setups.md rule 8: FAILED and FAILED_AT_PEER are never past the commit point; the reclaim of the
    // deposit inputs fails a committed trade
    @ParameterizedTest
    @CsvSource({
            "FAILED, SETUP_EXPIRED, true",
            "FAILED, UNKNOWN, true",
            "FAILED_AT_PEER, UNKNOWN, true",
            "FAILED, DEPOSIT_TIMED_OUT, false",
            "MAKER_INITIALIZED_TRADE_AND_CREATED_NONCE_SHARES, UNKNOWN, false",
            "DEPOSIT_TX_CONFIRMED, UNKNOWN, false",
            "BUYER_CLOSED_TRADE, UNKNOWN, false"})
    void onlyAFailedSetupIsAnEndedSetup(MuSigTradeState state, TradeProtocolFailure failure, boolean expected) {
        MuSigTrade trade = mock(MuSigTrade.class);
        when(trade.getTradeState()).thenReturn(state);
        when(trade.getTradeProtocolFailure()).thenReturn(failure);

        assertThat(MuSigSetupRelease.isEndedSetup(trade)).isEqualTo(expected);
    }

    @Test
    void aTradeWithoutTheMarkerIsReleasedWithoutAStatusRead() {
        AtomicInteger statusReads = new AtomicInteger();

        Answer answer = MuSigSetupRelease.release(TRADE_ID, false, tradeId -> {
            statusReads.incrementAndGet();
            return Optional.empty();
        }, () -> stubAnswering(AbortTradeSetupResponse.newBuilder().addReleasedCoins(coin(0)).build()));

        assertThat(statusReads.get()).isZero();
        assertThat(answer.outcome()).isEqualTo(MuSigSetupRelease.Outcome.RELEASED);
    }

    // With the marker musigd's status decides: only a setup or an aborted setup is aborted, and no call is made for a
    // trade which musigd holds as committed
    @ParameterizedTest
    @CsvSource({
            "SETUP, RELEASED",
            "ABORTED, RELEASED",
            "LIVE, COMMITTED",
            "DEGRADED, COMMITTED",
            "UNLOADABLE, REFUSED",
            "UNKNOWN, REFUSED"})
    void aTradeWithTheMarkerIsReleasedOnlyWhenMusigdHoldsItAsASetup(MuSigDaemonTradeStatus.Status status,
                                                                   MuSigSetupRelease.Outcome expected) {
        AtomicInteger calls = new AtomicInteger();

        Answer answer = MuSigSetupRelease.release(TRADE_ID, true, tradeId -> Optional.of(status(status)), () -> {
            calls.incrementAndGet();
            return stubAnswering(AbortTradeSetupResponse.newBuilder().addReleasedCoins(coin(0)).build());
        });

        assertThat(answer.outcome()).isEqualTo(expected);
        assertThat(calls.get()).isEqualTo(expected == MuSigSetupRelease.Outcome.RELEASED ? 1 : 0);
    }

    @Test
    void aTradeWithTheMarkerWhichMusigdDoesNotKnowOrWhoseStatusFailedGetsNoCall() {
        AtomicInteger calls = new AtomicInteger();
        Supplier<MusigGrpc.MusigBlockingStub> stub = () -> {
            calls.incrementAndGet();
            throw new AssertionError("no call");
        };

        Answer notFound = MuSigSetupRelease.release(TRADE_ID, true, tradeId -> Optional.empty(), stub);
        Answer busy = MuSigSetupRelease.release(TRADE_ID, true, tradeId -> {
            throw MusigdErrors.toMusigdException("GetTradeStatus", MusigdTestFailures.retryable(), false);
        }, stub);

        assertThat(notFound.outcome()).isEqualTo(MuSigSetupRelease.Outcome.NOTHING_RESERVED);
        assertThat(busy.outcome()).isEqualTo(MuSigSetupRelease.Outcome.RETRY);
        assertThat(calls.get()).isZero();
    }

    private static MuSigDaemonTradeStatus status(MuSigDaemonTradeStatus.Status status) {
        return new MuSigDaemonTradeStatus(status, "", Optional.empty(), 0, 0,
                MuSigDaemonTradeStatus.DepositTimeout.NONE, 0);
    }

    // A stub whose AbortTradeSetup answers with the response
    private static MusigGrpc.MusigBlockingStub stubAnswering(AbortTradeSetupResponse response) {
        MusigGrpc.MusigBlockingStub stub = mock(MusigGrpc.MusigBlockingStub.class);
        when(stub.abortTradeSetup(org.mockito.ArgumentMatchers.any())).thenReturn(response);
        return stub;
    }

    private static String coin(int vout) {
        return "00".repeat(32) + ":" + vout;
    }

    private static Supplier<Answer> released() {
        return () -> Answer.of(AbortTradeSetupResponse.newBuilder().addReleasedCoins(coin(0)).build());
    }

    private static Supplier<Answer> error(Status.Code code, Reason reason, Outcome outcome) {
        return () -> Answer.of(MusigdErrors.toMusigdException(MuSigSetupRelease.RPC_NAME,
                failure(code, reason, outcome), true));
    }

    // A manual executor and scheduler, so that a test runs each call and each retry timer itself
    private static final class Fixture {
        private final AtomicBoolean ready = new AtomicBoolean(true);
        private final AtomicBoolean rejectCalls = new AtomicBoolean();
        private final AtomicInteger calls = new AtomicInteger();
        private final AtomicInteger cancelled = new AtomicInteger();
        private final Queue<Runnable> queuedCalls = new ArrayDeque<>();
        private final Queue<Runnable> retryTimers = new ArrayDeque<>();
        private final List<Duration> delays = new ArrayList<>();
        private final MuSigSetupRelease release = new MuSigSetupRelease(ready::get,
                task -> {
                    if (rejectCalls.get()) {
                        throw new RejectedExecutionException("test");
                    }
                    queuedCalls.add(task);
                },
                (delay, task) -> {
                    delays.add(delay);
                    retryTimers.add(task);
                    return cancelled::incrementAndGet;
                });

        // Each call gives the next answer; the last one repeats
        @SafeVarargs
        private void request(Supplier<Answer>... answers) {
            Queue<Supplier<Answer>> scripted = new ArrayDeque<>(List.of(answers));
            release.request(TRADE_ID, () -> {
                calls.incrementAndGet();
                Supplier<Answer> next = scripted.size() > 1 ? scripted.remove() : scripted.element();
                return next.get();
            });
        }

        private void requestAlways(Supplier<Answer> answer) {
            request(answer);
        }

        private void runQueuedCalls() {
            while (!queuedCalls.isEmpty()) {
                queuedCalls.remove().run();
            }
        }

        private void runRetryTimers() {
            List<Runnable> due = new ArrayList<>(retryTimers);
            retryTimers.clear();
            due.forEach(Runnable::run);
        }
    }
}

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

import bisq.musigd.protobuf.Outcome;
import bisq.musigd.protobuf.Reason;
import bisq.persistence.PersistenceService;
import bisq.wallet.musigd.MusigdTestErrors;
import bisq.wallet.protobuf.GetBalanceRequest;
import bisq.wallet.protobuf.GetBalanceResponse;
import bisq.wallet.protobuf.GetUnusedAddressRequest;
import bisq.wallet.protobuf.GetUnusedAddressResponse;
import bisq.wallet.protobuf.IsWalletReadyRequest;
import bisq.wallet.protobuf.IsWalletReadyResponse;
import bisq.wallet.protobuf.ListTransactionsRequest;
import bisq.wallet.protobuf.ListTransactionsResponse;
import bisq.wallet.protobuf.ListUtxosRequest;
import bisq.wallet.protobuf.ListUtxosResponse;
import bisq.wallet.protobuf.OpenOrCreateWalletRequest;
import bisq.wallet.protobuf.OpenOrCreateWalletResponse;
import bisq.wallet.protobuf.PubAddressInfo;
import bisq.wallet.protobuf.WalletGrpc;
import bisq.wallet.receive_address.ReceiveAddressEntry;
import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import io.grpc.ManagedChannel;
import io.grpc.Server;
import io.grpc.Status;
import io.grpc.StatusRuntimeException;
import io.grpc.inprocess.InProcessChannelBuilder;
import io.grpc.inprocess.InProcessServerBuilder;
import io.grpc.stub.StreamObserver;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.slf4j.LoggerFactory;

import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.List;
import java.util.Optional;
import java.util.Queue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

// wallet-state.md, Receive address while the wallet recovers
class WalletServiceUnusedAddressTest {
    private static final String PASSWORD = "Wallet-Pa55!";
    private static final String ADDRESS = "bcrt1p8wpt9v4frpf3tkn0srd97pksgsxc5hs52lafxwru9kgeephvs7rqjeprhg";

    @TempDir
    private Path tempDirPath;
    private final AddressDaemon daemon = new AddressDaemon();
    private final List<DelayedTask> delayedTasks = new CopyOnWriteArrayList<>();
    // Runs once inside the next schedule() of a delayed task, after the task is stored and before its handle returns
    private final AtomicReference<Runnable> insideNextSchedule = new AtomicReference<>();
    private Server server;
    private ManagedChannel channel;
    private PersistenceService persistenceService;
    private WalletService walletService;

    private record DelayedTask(Duration delay, Runnable task) {
    }

    @BeforeEach
    void setUp() throws Exception {
        String serverName = InProcessServerBuilder.generateName();
        server = InProcessServerBuilder.forName(serverName).directExecutor().addService(daemon).build().start();
        channel = InProcessChannelBuilder.forName(serverName).directExecutor().build();
        WalletGrpcClient client = new WalletGrpcClient(channel);
        client.initialize();
        persistenceService = new PersistenceService(tempDirPath);
        WalletEventStream.Timer timer = (delay, task) -> {
            if (delay.isZero()) {
                task.run();
                return () -> {
                };
            }
            DelayedTask delayedTask = new DelayedTask(delay, task);
            delayedTasks.add(delayedTask);
            Optional.ofNullable(insideNextSchedule.getAndSet(null)).ifPresent(Runnable::run);
            return () -> delayedTasks.remove(delayedTask);
        };
        walletService = new WalletService(new WalletService.Config(true, false), persistenceService, client,
                Duration.ofMinutes(10), (delay, task) -> () -> {
        }, System::nanoTime, timer);
        walletService.openOrCreateWallet(PASSWORD).get(5, TimeUnit.SECONDS);
    }

    @AfterEach
    void tearDown() {
        persistenceService.persistAllClients().join();
        channel.shutdownNow();
        server.shutdownNow();
    }

    @Test
    void aRecoveringWalletIsAskedAgainWithABoundedBackoffUntilItGivesAnAddress() throws Exception {
        daemon.ready = false;
        for (int i = 0; i < 6; i++) {
            daemon.answers.add(recovering());
        }
        AtomicInteger recoveringReports = new AtomicInteger();

        CompletableFuture<ReceiveAddressEntry> address =
                walletService.getUnusedAddressWhileRecovering(recoveringReports::incrementAndGet);

        // The probe which the first refusal starts reads the wallet open and not ready: syncing, not unavailable
        assertEquals(WalletService.State.OPEN, walletService.getState().get());
        assertTrue(walletService.getWalletSyncing().get());
        List<Duration> delays = new java.util.ArrayList<>();
        while (!address.isDone()) {
            assertEquals(1, delayedTasks.size(), "one retry waits at a time");
            DelayedTask next = delayedTasks.remove(0);
            delays.add(next.delay());
            if (delays.size() == 6) {
                daemon.ready = true;
            }
            next.task().run();
        }
        assertEquals(List.of(Duration.ofSeconds(1), Duration.ofSeconds(2), Duration.ofSeconds(4),
                Duration.ofSeconds(8), Duration.ofSeconds(10), Duration.ofSeconds(10)), delays);
        assertEquals(ADDRESS, address.get(5, TimeUnit.SECONDS).getAddress());
        assertEquals(6, recoveringReports.get());
        assertEquals(7, daemon.addressRequests.get());
        assertEquals(WalletService.State.OPEN, walletService.getState().get(),
                "a recovering wallet is not an unavailable daemon");
    }

    @Test
    void aWalletWithoutAChainSourceIsNotAskedAgain() {
        daemon.answers.add(noChainSource());
        AtomicInteger recoveringReports = new AtomicInteger();

        CompletableFuture<ReceiveAddressEntry> address =
                walletService.getUnusedAddressWhileRecovering(recoveringReports::incrementAndGet);

        ExecutionException failure = assertThrows(ExecutionException.class, () -> address.get(5, TimeUnit.SECONDS));
        assertEquals(Optional.of(UnusedAddressRefusal.NO_CHAIN_SOURCE), UnusedAddressRefusal.find(failure.getCause()));
        assertTrue(delayedTasks.isEmpty());
        assertEquals(0, recoveringReports.get());
        assertEquals(1, daemon.addressRequests.get());
        assertEquals(WalletService.State.OPEN, walletService.getState().get());
    }

    @Test
    void anotherFailureEndsTheRequestWithoutARefusalOfItsOwn() {
        daemon.answers.add(MusigdTestErrors.failure(Status.Code.INTERNAL, "store failure",
                Reason.REASON_STORE_FAILURE, Outcome.OUTCOME_MAYBE_APPLIED));

        CompletableFuture<ReceiveAddressEntry> address = walletService.getUnusedAddressWhileRecovering(() -> {
        });

        ExecutionException failure = assertThrows(ExecutionException.class, () -> address.get(5, TimeUnit.SECONDS));
        assertEquals(Optional.empty(), UnusedAddressRefusal.find(failure.getCause()));
        assertTrue(delayedTasks.isEmpty());
        assertEquals(1, daemon.addressRequests.get());
    }

    @Test
    void aCallbackWhichThrowsEndsTheRequestInsteadOfLeavingItOpen() {
        daemon.answers.add(recovering());
        IllegalStateException callbackFailure = new IllegalStateException("callback failed");

        CompletableFuture<ReceiveAddressEntry> address = walletService.getUnusedAddressWhileRecovering(() -> {
            throw callbackFailure;
        });

        ExecutionException failure = assertThrows(ExecutionException.class, () -> address.get(5, TimeUnit.SECONDS));
        assertEquals(callbackFailure, failure.getCause());
        assertTrue(delayedTasks.isEmpty(), "no retry waits for a request which ended");
        assertEquals(1, daemon.addressRequests.get());
    }

    @Test
    void aCancelledRequestIsNotAskedAgain() {
        daemon.answers.add(recovering());
        CompletableFuture<ReceiveAddressEntry> address = walletService.getUnusedAddressWhileRecovering(() -> {
        });
        assertEquals(1, delayedTasks.size());

        address.cancel(false);

        assertTrue(delayedTasks.isEmpty(), "the waiting retry is cancelled with the request");
        assertEquals(1, daemon.addressRequests.get());
    }

    @Test
    void aRetryWhichRunsAfterTheCancelSendsNothing() {
        daemon.answers.add(recovering());
        CompletableFuture<ReceiveAddressEntry> address = walletService.getUnusedAddressWhileRecovering(() -> {
        });
        DelayedTask retry = delayedTasks.get(0);

        address.cancel(false);
        retry.task().run();

        assertEquals(1, daemon.addressRequests.get());
    }

    // The answer thread has passed the done check and schedules the next try when the cancel comes. The cancel runs the
    // handle stored before, so the service itself has to stop the handle it stores afterwards
    @Test
    void aCancelWhileTheNextTryIsScheduledStopsThatTry() {
        daemon.answers.add(recovering());
        daemon.answers.add(recovering());
        CompletableFuture<ReceiveAddressEntry> address = walletService.getUnusedAddressWhileRecovering(() -> {
        });
        DelayedTask firstRetry = delayedTasks.remove(0);
        insideNextSchedule.set(() -> address.cancel(false));

        firstRetry.task().run();

        assertTrue(address.isCancelled());
        assertTrue(delayedTasks.isEmpty(), "the try scheduled during the cancel waits no more");
        assertEquals(2, daemon.addressRequests.get());
    }

    // A window kept open during a long scan would otherwise write a warning every 10 s for an expected state
    @Test
    void onlyTheFirstRefusalOfARecoveringWalletInARequestIsAWarning() {
        Logger logger = (Logger) LoggerFactory.getLogger("bisq.wallet");
        Level formerLevel = logger.getLevel();
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        logger.setLevel(Level.TRACE);
        try {
            for (int i = 0; i < 3; i++) {
                daemon.answers.add(recovering());
            }
            daemon.answers.add(MusigdTestErrors.failure(Status.Code.INTERNAL, "store failure",
                    Reason.REASON_STORE_FAILURE, Outcome.OUTCOME_MAYBE_APPLIED));
            CompletableFuture<ReceiveAddressEntry> first = walletService.getUnusedAddressWhileRecovering(() -> {
            });
            while (!first.isDone()) {
                delayedTasks.remove(0).task().run();
            }
            daemon.answers.add(recovering());
            CompletableFuture<ReceiveAddressEntry> second = walletService.getUnusedAddressWhileRecovering(() -> {
            });
            second.cancel(false);
        } finally {
            logger.setLevel(formerLevel);
            logger.detachAppender(appender);
        }

        assertEquals(5, daemon.addressRequests.get());
        assertEquals(List.of(Level.WARN, Level.DEBUG, Level.DEBUG, Level.WARN), levelsOf(appender, "DAEMON_NOT_READY"),
                "the first refusal of each request is a warning, the further ones of the same request are not");
        assertEquals(List.of(Level.WARN), levelsOf(appender, "STORE_FAILURE"),
                "another failure after the refusals stays a warning");
    }

    private static List<Level> levelsOf(ListAppender<ILoggingEvent> appender, String reason) {
        return appender.list.stream()
                .filter(event -> event.getFormattedMessage().startsWith("GetUnusedAddress failed"))
                .filter(event -> event.getFormattedMessage().contains(reason))
                .map(ILoggingEvent::getLevel)
                .toList();
    }

    @Test
    void theRefusalsOfARecoveringWalletAndOfAWalletWithoutAChainSourceAreToldApart() {
        assertEquals(Optional.of(UnusedAddressRefusal.RECOVERING), UnusedAddressRefusal.find(exception(recovering())));
        assertEquals(Optional.of(UnusedAddressRefusal.NO_CHAIN_SOURCE),
                UnusedAddressRefusal.find(exception(noChainSource())));
        assertEquals(Optional.empty(), UnusedAddressRefusal.find(new RuntimeException("other")));
        assertFalse(UnusedAddressRefusal.find(exception(MusigdTestErrors.failure(Status.Code.FAILED_PRECONDITION,
                "not open", Reason.REASON_WALLET_NOT_OPEN, Outcome.OUTCOME_NOT_APPLIED_RETRYABLE))).isPresent());
    }

    private Throwable exception(StatusRuntimeException answer) {
        daemon.answers.add(answer);
        return assertThrows(ExecutionException.class,
                () -> walletService.getUnusedAddress().get(5, TimeUnit.SECONDS)).getCause();
    }

    // bisq-musig 361659d: a wallet whose recovery scan after a restore is not applied yet
    private static StatusRuntimeException recovering() {
        return MusigdTestErrors.failure(Status.Code.UNAVAILABLE,
                "the wallet is still scanning the chain for the history of its seed words; try again once the scan "
                        + "has finished", Reason.REASON_DAEMON_NOT_READY, Outcome.OUTCOME_NOT_APPLIED_RETRYABLE);
    }

    // bisq-musig 361659d: a recovering wallet of a daemon without a chain data source, which no scan recovers
    private static StatusRuntimeException noChainSource() {
        return MusigdTestErrors.failure(Status.Code.FAILED_PRECONDITION,
                "the wallet has no chain data source: start musigd with --wallet-peer",
                Reason.REASON_ILLEGAL_STATE, Outcome.OUTCOME_NOT_APPLIED_PERMANENT);
    }

    private static class AddressDaemon extends WalletGrpc.WalletImplBase {
        private final Queue<StatusRuntimeException> answers = new ArrayDeque<>();
        private final AtomicInteger addressRequests = new AtomicInteger();
        private volatile boolean ready = true;

        @Override
        public void openOrCreateWallet(OpenOrCreateWalletRequest request,
                                       StreamObserver<OpenOrCreateWalletResponse> responseObserver) {
            reply(responseObserver, OpenOrCreateWalletResponse.newBuilder().setSuccess(true).build());
        }

        @Override
        public void isWalletReady(IsWalletReadyRequest request, StreamObserver<IsWalletReadyResponse> responseObserver) {
            reply(responseObserver, IsWalletReadyResponse.newBuilder()
                    .setOpen(true).setExists(true).setReady(ready).build());
        }

        @Override
        public void getBalance(GetBalanceRequest request, StreamObserver<GetBalanceResponse> responseObserver) {
            reply(responseObserver, GetBalanceResponse.newBuilder().setBalance(0).build());
        }

        @Override
        public void listTransactions(ListTransactionsRequest request,
                                     StreamObserver<ListTransactionsResponse> responseObserver) {
            reply(responseObserver, ListTransactionsResponse.newBuilder().build());
        }

        @Override
        public void listUtxos(ListUtxosRequest request, StreamObserver<ListUtxosResponse> responseObserver) {
            reply(responseObserver, ListUtxosResponse.newBuilder().build());
        }

        @Override
        public void getUnusedAddress(GetUnusedAddressRequest request,
                                     StreamObserver<GetUnusedAddressResponse> responseObserver) {
            addressRequests.incrementAndGet();
            StatusRuntimeException failure = answers.poll();
            if (failure != null) {
                responseObserver.onError(failure);
                return;
            }
            reply(responseObserver, GetUnusedAddressResponse.newBuilder()
                    .setAddress(PubAddressInfo.newBuilder().setAddress(ADDRESS).build()).build());
        }

        private static <T> void reply(StreamObserver<T> responseObserver, T response) {
            responseObserver.onNext(response);
            responseObserver.onCompleted();
        }
    }
}

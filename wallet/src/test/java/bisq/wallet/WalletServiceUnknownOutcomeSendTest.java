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

import bisq.musigd.protobuf.ErrorDetail;
import bisq.musigd.protobuf.Outcome;
import bisq.musigd.protobuf.Reason;
import bisq.persistence.PersistenceService;
import bisq.wallet.musigd.MusigdTestErrors;
import bisq.wallet.protobuf.GetBalanceRequest;
import bisq.wallet.protobuf.GetBalanceResponse;
import bisq.wallet.protobuf.GetWalletAddressesRequest;
import bisq.wallet.protobuf.GetWalletAddressesResponse;
import bisq.wallet.protobuf.IsWalletReadyRequest;
import bisq.wallet.protobuf.IsWalletReadyResponse;
import bisq.wallet.protobuf.ListTransactionsRequest;
import bisq.wallet.protobuf.ListTransactionsResponse;
import bisq.wallet.protobuf.ListUtxosRequest;
import bisq.wallet.protobuf.ListUtxosResponse;
import bisq.wallet.protobuf.OpenOrCreateWalletRequest;
import bisq.wallet.protobuf.OpenOrCreateWalletResponse;
import bisq.wallet.protobuf.PubAddressInfo;
import bisq.wallet.protobuf.RebroadcastTransactionRequest;
import bisq.wallet.protobuf.RebroadcastTransactionResponse;
import bisq.wallet.protobuf.RestoreWalletRequest;
import bisq.wallet.protobuf.RestoreWalletResponse;
import bisq.wallet.protobuf.SendToAddressRequest;
import bisq.wallet.protobuf.SendToAddressResponse;
import bisq.wallet.protobuf.Transaction;
import bisq.wallet.protobuf.TransactionOutput;
import bisq.wallet.protobuf.WalletGrpc;
import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.classic.spi.IThrowableProxy;
import ch.qos.logback.core.read.ListAppender;
import io.grpc.Context;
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
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.slf4j.LoggerFactory;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * wallet-state.md, Broadcast failure of a send rule 8: a send of unknown outcome blocks another send until the wallet
 * shows what became of it. The real WalletService against an in-process daemon stand-in which answers with musigd's
 * error details, a clock which moves only when a test moves it, and a timer whose delayed tasks run only when a test
 * runs them.
 */
class WalletServiceUnknownOutcomeSendTest {
    private static final String ADDRESS = "bcrt1qw508d6qejxtdg4y5r3zarvary0c5xw7kygt080";
    private static final long AMOUNT = 10_000_000;
    private static final String PASSWORD = "Wallet-Pa55!";
    private static final String CANDIDATE = "a".repeat(64);
    private static final String OTHER = "b".repeat(64);
    private static final String EARLIER = "c".repeat(64);
    private static final String RECORDED = "e".repeat(64);
    private static final String OTHER_ADDRESS = "bcrt1qrp33g0q5c5txsp9arysrx4k6zdkfs4nce4xj0gdcccefvpysxf3qzf4jry";
    private static final long FEE = 141;

    @TempDir
    private Path tempDirPath;
    private final List<Object> requests = new CopyOnWriteArrayList<>();
    private final ScriptedWallet daemon = new ScriptedWallet();
    private final AtomicLong clockNanos = new AtomicLong(1_000_000_000L);
    private final List<DelayedTask> delayedTasks = new CopyOnWriteArrayList<>();
    private Server server;
    private ManagedChannel channel;
    private WalletGrpcClient client;
    private WalletEventStream.Timer timer;
    private PersistenceService persistenceService;
    private WalletService walletService;

    private record DelayedTask(Duration delay, Runnable task) {
    }

    @BeforeEach
    void setUp() throws Exception {
        String serverName = InProcessServerBuilder.generateName();
        server = InProcessServerBuilder.forName(serverName).directExecutor().addService(daemon).build().start();
        channel = InProcessChannelBuilder.forName(serverName).directExecutor().build();
        client = new WalletGrpcClient(channel);
        client.initialize();
        persistenceService = new PersistenceService(tempDirPath);
        timer = (delay, task) -> {
            if (delay.isZero()) {
                task.run();
                return () -> {
                };
            }
            DelayedTask delayedTask = new DelayedTask(delay, task);
            delayedTasks.add(delayedTask);
            return () -> delayedTasks.remove(delayedTask);
        };
        walletService = new WalletService(new WalletService.Config(true, false), persistenceService, client,
                Duration.ofMinutes(10), (delay, task) -> () -> {
        }, clockNanos::get, timer);
        walletService.openOrCreateWallet(PASSWORD).get();
        awaitSynced(true);
    }

    @AfterEach
    void tearDown() {
        persistenceService.persistAllClients().join();
        channel.shutdownNow();
        server.shutdownNow();
    }

    // --- The gate ---

    @Test
    void aSendOfUnknownOutcomeHoldsItsAddressAndAmountButNoPasswordAndRefusesAnotherSend() throws Exception {
        daemon.candidates = List.of(payment(CANDIDATE, ADDRESS, AMOUNT));
        daemon.rebroadcastHeld = true;

        sendWithUnknownOutcome();

        UnknownOutcomeSend unresolved = walletService.getUnknownOutcomeSend().get();
        assertNotNull(unresolved);
        assertEquals(UnknownOutcomeSend.Phase.CHECKING, unresolved.phase(), "its rebroadcast has no answer yet");
        assertEquals(ADDRESS, unresolved.address());
        assertEquals(AMOUNT, unresolved.amount());
        assertTrue(unresolved.blocksSend());
        assertFalse(unresolved.toString().contains(PASSWORD), "the unresolved send names no password");
        long sendsBefore = count(SendToAddressRequest.class);

        assertRefusedAsUnresolved(send());
        assertEquals(sendsBefore, count(SendToAddressRequest.class), "the refused send never reached the daemon");
    }

    @Test
    void ofTwoSendsAtTheSameTimeOnlyOneStarts() throws Exception {
        for (int i = 0; i < 500; i++) {
            daemon.holdList = true;
            CyclicBarrier barrier = new CyclicBarrier(2);
            List<CompletableFuture<CompletableFuture<String>>> sends = Stream.generate(() -> CompletableFuture.supplyAsync(() -> {
                try {
                    barrier.await(5, TimeUnit.SECONDS);
                } catch (Exception e) {
                    throw new IllegalStateException(e);
                }
                return send();
            }, task -> new Thread(task).start())).limit(2).toList();
            List<CompletableFuture<String>> started = sends.stream().map(CompletableFuture::join).toList();

            assertEquals(1, started.stream().filter(CompletableFuture::isCompletedExceptionally).count(), "round " + i);
            daemon.releaseList();
            for (CompletableFuture<String> send : started) {
                if (!send.isCompletedExceptionally()) {
                    assertEquals("sent_tx_id", send.get(5, TimeUnit.SECONDS));
                }
            }
            assertEquals(i + 1, count(SendToAddressRequest.class));
        }
    }

    // Two sends in flight could both end without a known outcome, and only one of them would be held and checked
    @Test
    void aSecondSendIsRefusedWhileOneIsInFlight() throws Exception {
        daemon.holdSend = true;
        CompletableFuture<String> first = send();
        assertEquals(1, count(SendToAddressRequest.class));

        assertRefusedAsUnresolved(send());

        assertEquals(1, count(SendToAddressRequest.class), "the refused send never reached the daemon");
        daemon.releaseSend(storeFailure());
        assertThrows(ExecutionException.class, () -> first.get(5, TimeUnit.SECONDS));
        assertNotNull(walletService.getUnknownOutcomeSend().get(), "the first send is held");
    }

    @Test
    void aSecondSendIsRefusedWhileTheListOfTheFirstRuns() throws Exception {
        daemon.holdList = true;
        CompletableFuture<String> first = send();

        assertRefusedAsUnresolved(send());

        daemon.releaseList();
        assertEquals("sent_tx_id", first.get(5, TimeUnit.SECONDS));
        assertEquals(1, count(SendToAddressRequest.class));
        assertEquals("sent_tx_id", send().get(5, TimeUnit.SECONDS), "a send after the first has ended");
    }

    // The snapshot comes from a fresh list, asked before the request leaves
    @Test
    void theTransactionsAreListedBeforeTheSendLeaves() throws Exception {
        requests.clear();

        sendWithUnknownOutcome();

        int list = indexOf(ListTransactionsRequest.class);
        int send = indexOf(SendToAddressRequest.class);
        assertTrue(list >= 0 && list < send, "ListTransactions at " + list + ", SendToAddress at " + send);
        assertEquals(Set.of(EARLIER), walletService.getUnknownOutcomeSend().get().txIdsBefore());
    }

    @Test
    void aKnownOutcomeHoldsNothing() throws Exception {
        daemon.sendFailure = MusigdTestErrors.failure(Status.Code.PERMISSION_DENIED, "invalid wallet password",
                Reason.REASON_WRONG_PASSWORD, Outcome.OUTCOME_NOT_APPLIED_PERMANENT);
        assertThrows(ExecutionException.class, () -> send().get(5, TimeUnit.SECONDS));
        assertNull(walletService.getUnknownOutcomeSend().get());

        daemon.sendFailure = MusigdTestErrors.failure(Status.Code.FAILED_PRECONDITION, "refused by the node",
                Reason.REASON_BROADCAST_REJECTED, Outcome.OUTCOME_NOT_APPLIED_PERMANENT);
        assertThrows(ExecutionException.class, () -> send().get(5, TimeUnit.SECONDS));
        assertNull(walletService.getUnknownOutcomeSend().get());

        daemon.sendFailure = MusigdTestErrors.failure(Status.Code.FAILED_PRECONDITION, "more is needed",
                Reason.REASON_INSUFFICIENT_FUNDS, Outcome.OUTCOME_NOT_APPLIED_RETRYABLE);
        assertThrows(ExecutionException.class, () -> send().get(5, TimeUnit.SECONDS));
        assertNull(walletService.getUnknownOutcomeSend().get());

        // The wait limit of the daemon: nothing was built or recorded
        daemon.sendFailure = MusigdTestErrors.failure(Status.Code.UNAVAILABLE, "the wallet stayed busy",
                Reason.REASON_DAEMON_NOT_READY, Outcome.OUTCOME_NOT_APPLIED_RETRYABLE);
        assertThrows(ExecutionException.class, () -> send().get(5, TimeUnit.SECONDS));
        assertNull(walletService.getUnknownOutcomeSend().get());

        daemon.sendFailure = null;
        assertEquals("sent_tx_id", send().get(5, TimeUnit.SECONDS));
        assertNull(walletService.getUnknownOutcomeSend().get());
    }

    // Broadcast failure of a send rule 3: the daemon named the recorded transaction, which may still confirm, so nothing
    // is checked and nothing blocked, but a repeated payment needs the confirmation
    @Test
    void aFailedBroadcastWithItsTxIdIsHeldForAConfirmation() throws Exception {
        UnknownOutcomeSend held = sendWithRecord();

        assertEquals(UnknownOutcomeSend.Phase.RECORDED_UNBLOCKED, held.phase());
        assertEquals(List.of(RECORDED), held.candidateTxIds());
        assertFalse(held.blocksSend());
        assertEquals(List.of(), daemon.rebroadcastTxIds, "no check broadcasts it");
        daemon.sendFailure = null;
        assertRefusedAsUnresolved(send());
        assertRefusedAsUnresolved(walletService.sendToAddress(Optional.of(PASSWORD), ADDRESS, AMOUNT + 1));
        assertEquals(1, count(SendToAddressRequest.class), "no other send reached the daemon");
        assertEquals("sent_tx_id", sendAfterConfirmation().get(5, TimeUnit.SECONDS));
        assertNull(walletService.getUnknownOutcomeSend().get(), "the accepted payment ended it");
        assertEquals("sent_tx_id", send().get(5, TimeUnit.SECONDS));
    }

    @Test
    void aRecordedPaymentWhichIsRefusedWhenRepeatedStaysHeld() throws Exception {
        UnknownOutcomeSend held = sendWithRecord();
        daemon.sendFailure = MusigdTestErrors.failure(Status.Code.PERMISSION_DENIED, "denied",
                Reason.REASON_WRONG_PASSWORD, Outcome.OUTCOME_NOT_APPLIED_PERMANENT);

        assertThrows(ExecutionException.class, () -> sendAfterConfirmation().get(5, TimeUnit.SECONDS));

        assertEquals(held, walletService.getUnknownOutcomeSend().get());
    }

    // The second payment is recorded as well, so a third one is asked for with both
    @Test
    void aRecordedPaymentWhichIsRecordedAgainNamesBothTransactions() throws Exception {
        UnknownOutcomeSend first = sendWithRecord();
        daemon.sendFailure = broadcastFailed();

        assertThrows(ExecutionException.class, () -> sendAfterConfirmation().get(5, TimeUnit.SECONDS));

        UnknownOutcomeSend both = walletService.getUnknownOutcomeSend().get();
        assertEquals(List.of(CANDIDATE, RECORDED), both.candidateTxIds());
        assertNotEquals(first.id(), both.id(), "the user has not confirmed the second transaction");
    }

    // --- One rebroadcast of the one candidate, mapped by the wire reason ---

    // Case (b) of the decision: the record failed to persist (STORE_FAILURE, no txid), the list shows it in memory, it
    // was never broadcast; the rebroadcast sends it
    @Test
    void aCandidateWhoseRebroadcastSucceedsWasSentAndIsNotConfirmed() throws Exception {
        daemon.candidates = List.of(payment(CANDIDATE, ADDRESS, AMOUNT));

        UnknownOutcomeSend settled = sendWithUnknownOutcomeAndAwaitSettled();

        assertEquals(UnknownOutcomeSend.Phase.SENT, settled.phase());
        assertEquals(List.of(CANDIDATE), settled.candidateTxIds());
        assertEquals(List.of(CANDIDATE), daemon.rebroadcastTxIds);
        assertEquals(UnknownOutcomeSend.Phase.SENT, walletService.getUnknownOutcomeSend().get().phase(),
                "held for a screen which opens later");
        daemon.sendFailure = null;
        assertEquals("sent_tx_id", send().get(5, TimeUnit.SECONDS));
        assertNull(walletService.getUnknownOutcomeSend().get(), "an accepted send ends it");
    }

    @Test
    void aCandidateWhichTheDaemonReportsAsConfirmedIsConfirmed() throws Exception {
        daemon.candidates = List.of(payment(CANDIDATE, ADDRESS, AMOUNT));
        daemon.rebroadcastFailure = MusigdTestErrors.failure(Status.Code.FAILED_PRECONDITION, "already confirmed",
                Reason.REASON_TX_ALREADY_CONFIRMED, Outcome.OUTCOME_NOT_APPLIED_PERMANENT);

        UnknownOutcomeSend settled = sendWithUnknownOutcomeAndAwaitSettled();

        assertEquals(UnknownOutcomeSend.Phase.CONFIRMED, settled.phase());
        assertEquals(List.of(CANDIDATE), settled.candidateTxIds());
        assertFalse(walletService.getUnknownOutcomeSend().get().blocksSend());
    }

    // Rules 3 and 4: the wallet holds the transaction, its broadcast failed; the rebroadcast stays the way to send it,
    // and Send stays disabled
    @Test
    void aCandidateWhoseRebroadcastFailsIsRecordedWithItsTxIdAndKeepsSendDisabled() throws Exception {
        daemon.candidates = List.of(payment(CANDIDATE, ADDRESS, AMOUNT));
        daemon.rebroadcastFailure = broadcastFailed();

        UnknownOutcomeSend settled = sendWithUnknownOutcomeAndAwaitSettled();

        assertEquals(UnknownOutcomeSend.Phase.RECORDED, settled.phase());
        assertEquals(List.of(CANDIDATE), settled.candidateTxIds());
        assertTrue(settled.blocksSend());
        assertEquals(1, daemon.rebroadcastTxIds.size(), "one rebroadcast only");
        assertThrows(ExecutionException.class, () -> send().get(5, TimeUnit.SECONDS));

        // "Check again" rebroadcasts it once more
        daemon.rebroadcastFailure = null;
        walletService.checkUnknownOutcomeSendAgain();

        assertEquals(UnknownOutcomeSend.Phase.SENT, walletService.getUnknownOutcomeSend().get().phase());
        assertEquals(List.of(CANDIDATE, CANDIDATE), daemon.rebroadcastTxIds);
    }

    // The listed record lived in memory only and is gone, for example after a restart of the daemon: never broadcast
    @Test
    void aCandidateWhichTheDaemonNoLongerKnowsWasNotSent() throws Exception {
        daemon.candidates = List.of(payment(CANDIDATE, ADDRESS, AMOUNT));
        daemon.rebroadcastFailure = txNotFound();

        UnknownOutcomeSend settled = sendWithUnknownOutcomeAndAwaitSettled();

        assertEquals(UnknownOutcomeSend.Phase.NOT_SENT, settled.phase());
        UnknownOutcomeSend held = walletService.getUnknownOutcomeSend().get();
        assertEquals(UnknownOutcomeSend.Phase.NOT_SENT, held.phase(), "kept for the confirmation of another send");
        assertFalse(held.blocksSend());
        daemon.sendFailure = null;
        daemon.candidates = List.of();
        assertEquals("sent_tx_id", sendAfterConfirmation().get(5, TimeUnit.SECONDS));
        assertNull(walletService.getUnknownOutcomeSend().get(), "an accepted send ends it");
    }

    // ILLEGAL_STATE carries TransactionNotPending, among other states: taken back, abandoned elsewhere, or pushed out by
    // a conflict. It is not proof that nothing was sent.
    @Test
    void aCandidateWhichTheWalletNoLongerTracksIsSettledWithItsTxId() throws Exception {
        daemon.candidates = List.of(payment(CANDIDATE, ADDRESS, AMOUNT));
        daemon.rebroadcastFailure = notPending();

        UnknownOutcomeSend settled = sendWithUnknownOutcomeAndAwaitSettled();

        assertEquals(UnknownOutcomeSend.Phase.NO_LONGER_TRACKED, settled.phase());
        assertEquals(List.of(CANDIDATE), settled.candidateTxIds());
        assertFalse(walletService.getUnknownOutcomeSend().get().blocksSend());
    }

    @Test
    void aRebroadcastReasonWhichTheAppDoesNotMapKeepsSendDisabled() throws Exception {
        daemon.candidates = List.of(payment(CANDIDATE, ADDRESS, AMOUNT));
        daemon.rebroadcastFailure = MusigdTestErrors.failure(Status.Code.FAILED_PRECONDITION, "fee too low",
                Reason.REASON_FEE_TOO_LOW, Outcome.OUTCOME_NOT_APPLIED_PERMANENT);

        sendWithUnknownOutcome();

        assertCheckFailed();
        assertEquals(List.of(CANDIDATE), walletService.getUnknownOutcomeSend().get().candidateTxIds());
    }

    // A reason number of a newer daemon, which this client does not know (MusigdReason.UNKNOWN)
    @Test
    void anUnknownRebroadcastReasonKeepsSendDisabled() throws Exception {
        daemon.candidates = List.of(payment(CANDIDATE, ADDRESS, AMOUNT));
        daemon.rebroadcastFailure = MusigdTestErrors.failure(Status.Code.FAILED_PRECONDITION, "new reason",
                ErrorDetail.newBuilder().setReasonValue(999).setOutcome(Outcome.OUTCOME_NOT_APPLIED_PERMANENT).build());

        sendWithUnknownOutcome();

        assertCheckFailed();
    }

    // --- A candidate which an earlier check found ---

    // The rebroadcast of the first check may have put the transaction on the network, although the daemon no longer
    // lists it: a record in memory only which a restart lost, an abandoned or a replaced one. It is never "not sent".
    @Test
    void aRecordedPaymentWhichTheListNoLongerShowsIsNoLongerTracked() throws Exception {
        daemon.sendAdvancesClock = Duration.ofSeconds(90);
        daemon.candidates = List.of(payment(CANDIDATE, ADDRESS, AMOUNT));
        daemon.rebroadcastFailure = broadcastFailed();
        assertEquals(UnknownOutcomeSend.Phase.RECORDED, sendWithUnknownOutcomeAndAwaitSettled().phase());
        daemon.candidates = List.of();

        walletService.checkUnknownOutcomeSendAgain();

        assertNoLongerTracked();
    }

    @Test
    void aRebroadcastWithoutAnAnswerWhoseCandidateIsGoneAfterTheUnlockIsNoLongerTracked() throws Exception {
        daemon.sendAdvancesClock = Duration.ofSeconds(90);
        daemon.candidates = List.of(payment(CANDIDATE, ADDRESS, AMOUNT));
        daemon.rebroadcastFailure = Status.DEADLINE_EXCEEDED.asRuntimeException();
        sendWithUnknownOutcome();
        assertCheckFailed();
        // The daemon restarts without its record in memory
        daemon.open = false;
        daemon.candidates = List.of();
        walletService.refreshState().get(5, TimeUnit.SECONDS);

        walletService.openOrCreateWallet(PASSWORD).get(5, TimeUnit.SECONDS);

        assertNoLongerTracked();
    }

    // Before the first rebroadcast, TX_NOT_FOUND means that the transaction was never broadcast; after one it does not
    @Test
    void aCandidateWhichTheDaemonNoLongerKnowsAfterAnEarlierRebroadcastIsNoLongerTracked() throws Exception {
        daemon.candidates = List.of(payment(CANDIDATE, ADDRESS, AMOUNT));
        daemon.rebroadcastFailure = Status.DEADLINE_EXCEEDED.asRuntimeException();
        sendWithUnknownOutcome();
        assertCheckFailed();
        daemon.rebroadcastFailure = txNotFound();

        walletService.checkUnknownOutcomeSendAgain();

        assertNoLongerTracked();
    }

    // A candidate of an earlier check is not lost by a check which waits or fails in between
    @Test
    void aFailedCheckInBetweenDoesNotForgetTheCandidate() throws Exception {
        daemon.sendAdvancesClock = Duration.ofSeconds(90);
        daemon.candidates = List.of(payment(CANDIDATE, ADDRESS, AMOUNT));
        daemon.rebroadcastFailure = Status.UNAVAILABLE.asRuntimeException();
        sendWithUnknownOutcome();
        assertCheckFailed();
        daemon.listFailureAfterSend = Status.DEADLINE_EXCEEDED.asRuntimeException();
        walletService.checkUnknownOutcomeSendAgain();
        assertCheckFailed();
        daemon.listFailureAfterSend = null;
        daemon.candidates = List.of();

        walletService.checkUnknownOutcomeSendAgain();

        assertNoLongerTracked();
    }

    // The common path of a restarted daemon: the user asks for the check again while the wallet is locked
    @Test
    void aCheckWhichWaitsForTheSyncInBetweenDoesNotForgetTheCandidate() throws Exception {
        daemon.sendAdvancesClock = Duration.ofSeconds(90);
        daemon.candidates = List.of(payment(CANDIDATE, ADDRESS, AMOUNT));
        daemon.rebroadcastFailure = broadcastFailed();
        assertEquals(UnknownOutcomeSend.Phase.RECORDED, sendWithUnknownOutcomeAndAwaitSettled().phase());
        daemon.open = false;
        daemon.candidates = List.of();
        walletService.checkUnknownOutcomeSendAgain();
        assertEquals(UnknownOutcomeSend.Phase.WAITING_FOR_SYNC, walletService.getUnknownOutcomeSend().get().phase());

        walletService.openOrCreateWallet(PASSWORD).get(5, TimeUnit.SECONDS);

        assertNoLongerTracked();
    }

    // A transaction which one check found and a later one did not can still confirm
    @Test
    void aCandidateWhichVanishedEarlierIsStillNamedOnceNoneIsLeft() throws Exception {
        daemon.sendAdvancesClock = Duration.ofSeconds(90);
        daemon.candidates = List.of(payment(OTHER, ADDRESS, AMOUNT), payment(CANDIDATE, ADDRESS, AMOUNT));
        sendWithUnknownOutcome();
        daemon.candidates = List.of(payment(CANDIDATE, ADDRESS, AMOUNT));
        daemon.rebroadcastFailure = broadcastFailed();
        walletService.checkUnknownOutcomeSendAgain();
        UnknownOutcomeSend recorded = walletService.getUnknownOutcomeSend().get();
        assertEquals(UnknownOutcomeSend.Phase.RECORDED, recorded.phase());
        assertEquals(List.of(CANDIDATE), recorded.candidateTxIds(), "the one which the wallet holds");
        daemon.candidates = List.of();

        walletService.checkUnknownOutcomeSendAgain();

        UnknownOutcomeSend held = walletService.getUnknownOutcomeSend().get();
        assertEquals(UnknownOutcomeSend.Phase.NO_LONGER_TRACKED, held.phase());
        assertEquals(List.of(CANDIDATE, OTHER), held.candidateTxIds());
    }

    // --- No candidate ---

    @Test
    void noCandidateBeforeTheWaitLimitOfTheDaemonWaitsAndChecksAgain() throws Exception {
        daemon.sendAdvancesClock = Duration.ofSeconds(20);

        sendWithUnknownOutcome();

        assertEquals(UnknownOutcomeSend.Phase.WAITING_FOR_WAIT_LIMIT, walletService.getUnknownOutcomeSend().get().phase());
        assertEquals(1, delayedTasks.size());
        assertEquals(Duration.ofSeconds(45), delayedTasks.get(0).delay(), "65 s from the send");
        CompletableFuture<UnknownOutcomeSend> settled = firstAnswer();
        assertFalse(settled.isDone(), "waiting is no answer");

        runDelayedCheckAfter(Duration.ofSeconds(45));

        assertEquals(UnknownOutcomeSend.Phase.NOT_SENT, settled.get(5, TimeUnit.SECONDS).phase());
        assertTrue(daemon.rebroadcastTxIds.isEmpty());
    }

    // Only a list which was asked for after the wait limit proves that nothing was sent: the send may have recorded
    // between the list and its late answer
    @Test
    void aListRequestedBeforeTheWaitLimitDoesNotDecideAfterIt() throws Exception {
        daemon.sendAdvancesClock = Duration.ofSeconds(58);
        daemon.checkListAdvancesClock = Duration.ofSeconds(8);
        daemon.candidatesAfterCheckLists = 1;
        daemon.candidates = List.of(payment(CANDIDATE, ADDRESS, AMOUNT));

        UnknownOutcomeSend settled = sendWithUnknownOutcomeAndAwaitSettled();

        assertEquals(UnknownOutcomeSend.Phase.SENT, settled.phase(), "the second list finds the payment");
        assertEquals(List.of(CANDIDATE), daemon.rebroadcastTxIds);
    }

    // The parked send records while the check waits for the wait limit
    @Test
    void aPaymentRecordedWhileTheCheckWaitsIsFoundAtTheWaitLimit() throws Exception {
        daemon.sendAdvancesClock = Duration.ofSeconds(20);
        sendWithUnknownOutcome();
        assertEquals(UnknownOutcomeSend.Phase.WAITING_FOR_WAIT_LIMIT, walletService.getUnknownOutcomeSend().get().phase());
        daemon.candidates = List.of(payment(CANDIDATE, ADDRESS, AMOUNT));

        runDelayedCheckAfter(Duration.ofSeconds(45));

        assertEquals(UnknownOutcomeSend.Phase.SENT, walletService.getUnknownOutcomeSend().get().phase());
        assertEquals(List.of(CANDIDATE), daemon.rebroadcastTxIds);
    }

    @Test
    void aFailedListAtTheWaitLimitIsNoProofThatNothingWasSent() throws Exception {
        daemon.sendAdvancesClock = Duration.ofSeconds(20);
        sendWithUnknownOutcome();
        daemon.listFailureAfterSend = Status.DEADLINE_EXCEEDED.asRuntimeException();

        runDelayedCheckAfter(Duration.ofSeconds(45));

        assertCheckFailed();
    }

    @Test
    void aCheckJustBeforeTheWaitLimitStillWaits() throws Exception {
        daemon.sendAdvancesClock = Duration.ofSeconds(65).minusNanos(1);

        sendWithUnknownOutcome();

        assertEquals(UnknownOutcomeSend.Phase.WAITING_FOR_WAIT_LIMIT, walletService.getUnknownOutcomeSend().get().phase());
        assertEquals(Duration.ofNanos(1), delayedTasks.get(0).delay());
    }

    // The client deadline of 90 s ended the send: the wait limit has passed when the check runs
    @Test
    void noCandidateAfterTheWaitLimitOfTheDaemonWasNotSent() throws Exception {
        daemon.sendAdvancesClock = Duration.ofSeconds(90);
        daemon.sendFailure = Status.DEADLINE_EXCEEDED.asRuntimeException();

        UnknownOutcomeSend settled = sendAndAwaitSettled();

        assertEquals(UnknownOutcomeSend.Phase.NOT_SENT, settled.phase());
        assertTrue(delayedTasks.isEmpty());
    }

    // --- The matching rule, through the service ---

    @Test
    void anEarlierIdenticalPaymentInTheSnapshotIsNoCandidate() throws Exception {
        daemon.sendAdvancesClock = Duration.ofSeconds(90);
        daemon.before = List.of(payment(EARLIER, ADDRESS, AMOUNT));

        UnknownOutcomeSend settled = sendWithUnknownOutcomeAndAwaitSettled();

        assertEquals(UnknownOutcomeSend.Phase.NOT_SENT, settled.phase());
        assertTrue(daemon.rebroadcastTxIds.isEmpty(), "the earlier payment is not rebroadcast");
    }

    @Test
    void theFeeInTheAmountOfTheTransactionDoesNotHideTheCandidate() throws Exception {
        Transaction withChange = payment(CANDIDATE, ADDRESS, AMOUNT).toBuilder()
                .setAmount(AMOUNT + FEE)
                .addOutputs(TransactionOutput.newBuilder().setValue(5_000_000)
                        .setAddress(PubAddressInfo.newBuilder().setAddress("bcrt1qchange")))
                .build();
        daemon.candidates = List.of(withChange);

        UnknownOutcomeSend settled = sendWithUnknownOutcomeAndAwaitSettled();

        assertEquals(UnknownOutcomeSend.Phase.SENT, settled.phase());
    }

    @Test
    void twoCandidatesKeepSendDisabledAndAreBothShown() throws Exception {
        daemon.candidates = List.of(payment(OTHER, ADDRESS, AMOUNT), payment(CANDIDATE, ADDRESS, AMOUNT));

        sendWithUnknownOutcome();

        UnknownOutcomeSend held = walletService.getUnknownOutcomeSend().get();
        assertEquals(UnknownOutcomeSend.Phase.SEVERAL_CANDIDATES, held.phase());
        assertEquals(List.of(CANDIDATE, OTHER), held.candidateTxIds());
        assertTrue(held.blocksSend());
        assertTrue(daemon.rebroadcastTxIds.isEmpty(), "no candidate is rebroadcast");
    }

    // For example a replaced or abandoned one, which the list no longer shows
    @Test
    void aCheckAgainDecidesOnceOneOfSeveralCandidatesIsLeft() throws Exception {
        daemon.candidates = List.of(payment(OTHER, ADDRESS, AMOUNT), payment(CANDIDATE, ADDRESS, AMOUNT));
        sendWithUnknownOutcome();
        walletService.checkUnknownOutcomeSendAgain();
        assertEquals(UnknownOutcomeSend.Phase.SEVERAL_CANDIDATES, walletService.getUnknownOutcomeSend().get().phase());
        daemon.candidates = List.of(payment(CANDIDATE, ADDRESS, AMOUNT));

        walletService.checkUnknownOutcomeSendAgain();

        UnknownOutcomeSend held = walletService.getUnknownOutcomeSend().get();
        assertEquals(UnknownOutcomeSend.Phase.SENT, held.phase());
        assertEquals(List.of(CANDIDATE), held.candidateTxIds());
    }

    // Confirmed transactions never leave the list, so waiting for one of them to go would block every send
    @Test
    void severalCandidatesWhichAreAllConfirmedEndTheBlockAfterTheWaitLimit() throws Exception {
        daemon.sendAdvancesClock = Duration.ofSeconds(20);
        daemon.candidates = List.of(confirmed(payment(OTHER, ADDRESS, AMOUNT)), payment(CANDIDATE, ADDRESS, AMOUNT));
        sendWithUnknownOutcome();
        clockNanos.addAndGet(Duration.ofSeconds(90).toNanos());
        walletService.checkUnknownOutcomeSendAgain();
        assertEquals(UnknownOutcomeSend.Phase.SEVERAL_CANDIDATES, walletService.getUnknownOutcomeSend().get().phase(),
                "one is not confirmed");
        daemon.candidates = List.of(confirmed(payment(OTHER, ADDRESS, AMOUNT)), confirmed(payment(CANDIDATE, ADDRESS, AMOUNT)));

        walletService.checkUnknownOutcomeSendAgain();

        UnknownOutcomeSend held = walletService.getUnknownOutcomeSend().get();
        assertEquals(UnknownOutcomeSend.Phase.CONFIRMED, held.phase());
        assertEquals(List.of(CANDIDATE, OTHER), held.candidateTxIds());
        assertTrue(daemon.rebroadcastTxIds.isEmpty());
    }

    // Until the wait limit the daemon can still record one more
    @Test
    void severalConfirmedCandidatesKeepSendDisabledBeforeTheWaitLimit() throws Exception {
        daemon.sendAdvancesClock = Duration.ofSeconds(20);
        daemon.candidates = List.of(confirmed(payment(OTHER, ADDRESS, AMOUNT)), confirmed(payment(CANDIDATE, ADDRESS, AMOUNT)));

        sendWithUnknownOutcome();

        assertEquals(UnknownOutcomeSend.Phase.SEVERAL_CANDIDATES, walletService.getUnknownOutcomeSend().get().phase());
    }

    @Test
    void severalCandidatesOfWhichNoneIsLeftAreNoLongerTracked() throws Exception {
        daemon.sendAdvancesClock = Duration.ofSeconds(90);
        daemon.candidates = List.of(payment(OTHER, ADDRESS, AMOUNT), payment(CANDIDATE, ADDRESS, AMOUNT));
        sendWithUnknownOutcome();
        daemon.candidates = List.of();

        walletService.checkUnknownOutcomeSendAgain();

        UnknownOutcomeSend held = walletService.getUnknownOutcomeSend().get();
        assertEquals(UnknownOutcomeSend.Phase.NO_LONGER_TRACKED, held.phase());
        assertEquals(List.of(CANDIDATE, OTHER), held.candidateTxIds());
    }

    // Without the list from before, an earlier identical payment could be taken for this one, or this one missed
    @Test
    void aSendWhoseListFailsBeforehandNeverLeaves() throws Exception {
        for (StatusRuntimeException failure : List.of(Status.DEADLINE_EXCEEDED.asRuntimeException(),
                Status.UNAVAILABLE.asRuntimeException(), Status.INTERNAL.withDescription("no list").asRuntimeException())) {
            daemon.listFailureBeforeSend = failure;

            ExecutionException refused = assertThrows(ExecutionException.class, () -> send().get(5, TimeUnit.SECONDS));

            assertEquals(Optional.of(WalletException.Reason.SEND_NOT_STARTED),
                    WalletCallOutcome.findWalletException(refused.getCause()).map(WalletException::getReason));
            assertFalse(WalletCallOutcome.isUnknown(refused.getCause()), "nothing was sent: " + failure);
            assertEquals(0, count(SendToAddressRequest.class));
            assertNull(walletService.getUnknownOutcomeSend().get());
        }
        daemon.listFailureBeforeSend = null;
        assertEquals("sent_tx_id", send().get(5, TimeUnit.SECONDS));
    }

    // The user waits for this list before anything is sent. A password change holds the wallet lock for up to 30 s.
    @Test
    void theListBeforeASendHasItsOwnDeadline() throws Exception {
        requests.clear();
        daemon.listDeadlines.clear();

        send().get(5, TimeUnit.SECONDS);

        long remaining = daemon.listDeadlines.get(0);
        assertTrue(remaining > 40 && remaining <= 45, "remaining deadline at the daemon: " + remaining + " s");
    }

    // The history which is read at the time may be older than the send
    @Test
    void theListBeforeASendIsReadAfterTheSendWasAskedFor() throws Exception {
        requests.clear();
        daemon.holdList = true;
        CompletableFuture<List<bisq.wallet.vo.Transaction>> history = walletService.listTransactions();
        CompletableFuture<String> send = send();
        assertEquals(1, count(ListTransactionsRequest.class), "not while the history is read");
        assertFalse(send.isDone());

        daemon.heldList.run();

        history.get(5, TimeUnit.SECONDS);
        assertEquals("sent_tx_id", send.get(5, TimeUnit.SECONDS));
        assertTrue(count(ListTransactionsRequest.class) >= 2);
        assertEquals(ListTransactionsRequest.class, requests.get(indexOf(SendToAddressRequest.class) - 1).getClass());
    }

    static Stream<Throwable> thrownByACall() {
        return Stream.of(new IllegalStateException("thrown by the call"), new NoClassDefFoundError("thrown by the call"));
    }

    // Otherwise every later send would be refused as one in flight
    @ParameterizedTest
    @MethodSource("thrownByACall")
    void aCallWhichThrowsBeforeItReturnsEndsTheSendOrTheCheck(Throwable thrown) throws Exception {
        AtomicBoolean throwsInList = new AtomicBoolean();
        AtomicBoolean throwsInSend = new AtomicBoolean();
        AtomicBoolean throwsInReport = new AtomicBoolean();
        WalletService throwing = new WalletService(new WalletService.Config(true, false), persistenceService, client,
                Duration.ofMinutes(10), (delay, task) -> () -> {
        }, clockNanos::get, timer) {
            @Override
            protected CompletableFuture<List<bisq.wallet.vo.Transaction>> listTransactionsBeforeSend() {
                throwIf(throwsInList);
                return super.listTransactionsBeforeSend();
            }

            @Override
            protected CompletableFuture<String> submitSend(SendToAddressRequest request) {
                throwIf(throwsInSend);
                return super.submitSend(request);
            }

            @Override
            protected CompletableFuture<Boolean> requestWalletSynced() {
                throwIf(throwsInReport);
                return super.requestWalletSynced();
            }

            private void throwIf(AtomicBoolean throwsOnce) {
                if (throwsOnce.getAndSet(false)) {
                    WalletServiceUnknownOutcomeSendTest.<RuntimeException>throwUnchecked(thrown);
                }
            }
        };
        throwing.openOrCreateWallet(PASSWORD).get(5, TimeUnit.SECONDS);

        throwsInList.set(true);
        ExecutionException refused = assertThrows(ExecutionException.class, () -> send(throwing).get(5, TimeUnit.SECONDS));
        assertEquals(Optional.of(WalletException.Reason.SEND_NOT_STARTED),
                WalletCallOutcome.findWalletException(refused.getCause()).map(WalletException::getReason));
        assertEquals("sent_tx_id", send(throwing).get(5, TimeUnit.SECONDS));

        // It may have left, so it is held and checked; the check throws as well
        throwsInSend.set(true);
        throwsInReport.set(true);
        assertThrows(ExecutionException.class, () -> send(throwing).get(5, TimeUnit.SECONDS));
        assertEquals(UnknownOutcomeSend.Phase.CHECK_FAILED, throwing.getUnknownOutcomeSend().get().phase());
        clockNanos.addAndGet(Duration.ofSeconds(90).toNanos());
        throwing.checkUnknownOutcomeSendAgain();
        UnknownOutcomeSend notSent = throwing.getUnknownOutcomeSend().get();
        assertEquals(UnknownOutcomeSend.Phase.NOT_SENT, notSent.phase());
        assertEquals("sent_tx_id", throwing.sendToAddressAfterConfirmation(Optional.of(PASSWORD), ADDRESS, AMOUNT,
                notSent.id(), throwing.getLastSendId()).get(5, TimeUnit.SECONDS));
    }

    // The text of such a failure sends the user to the log
    @ParameterizedTest
    @MethodSource("thrownByACall")
    void aCallWhichThrowsIsLogged(Throwable thrown) throws Exception {
        WalletService throwing = new WalletService(new WalletService.Config(true, false), persistenceService, client,
                Duration.ofMinutes(10), (delay, task) -> () -> {
        }, clockNanos::get, timer) {
            @Override
            protected CompletableFuture<String> submitSend(SendToAddressRequest request) {
                WalletServiceUnknownOutcomeSendTest.<RuntimeException>throwUnchecked(thrown);
                return null;
            }
        };
        throwing.openOrCreateWallet(PASSWORD).get(5, TimeUnit.SECONDS);
        Logger logger = (Logger) LoggerFactory.getLogger(WalletService.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        try {
            assertThrows(ExecutionException.class, () -> send(throwing).get(5, TimeUnit.SECONDS));
        } finally {
            logger.detachAppender(appender);
            appender.stop();
        }

        List<ILoggingEvent> errors = List.copyOf(appender.list).stream()
                .filter(event -> event.getLevel() == Level.ERROR && event.getThrowableProxy() != null)
                .filter(event -> thrown.getClass().getName().equals(event.getThrowableProxy().getClassName()))
                .toList();
        assertEquals(1, errors.size());
    }

    // The check found the candidate before, and the rebroadcast may have left
    @ParameterizedTest
    @MethodSource("thrownByACall")
    void aRebroadcastWhichThrowsBeforeItReturnsKeepsTheCandidate(Throwable thrown) throws Exception {
        daemon.candidates = List.of(payment(CANDIDATE, ADDRESS, AMOUNT));
        WalletService throwing = new WalletService(new WalletService.Config(true, false), persistenceService, client,
                Duration.ofMinutes(10), (delay, task) -> () -> {
        }, clockNanos::get, timer) {
            @Override
            public CompletableFuture<List<String>> rebroadcastTransaction(String txId) {
                WalletServiceUnknownOutcomeSendTest.<RuntimeException>throwUnchecked(thrown);
                return null;
            }
        };
        throwing.openOrCreateWallet(PASSWORD).get(5, TimeUnit.SECONDS);
        daemon.sendFailure = storeFailure();

        assertThrows(ExecutionException.class, () -> send(throwing).get(5, TimeUnit.SECONDS));

        UnknownOutcomeSend held = throwing.getUnknownOutcomeSend().get();
        assertEquals(UnknownOutcomeSend.Phase.CHECK_FAILED, held.phase());
        assertEquals(List.of(CANDIDATE), held.candidateTxIds());
    }

    // Otherwise every later restore would be refused as one which still runs
    @ParameterizedTest
    @MethodSource("thrownByACall")
    void aRestoreWhichThrowsBeforeItReturnsEnds(Throwable thrown) throws Exception {
        AtomicBoolean throwsOnce = new AtomicBoolean(true);
        WalletGrpcClient throwingClient = new WalletGrpcClient(channel) {
            @Override
            public CompletableFuture<RestoreWalletResponse> restoreWallet(List<String> seedWords, String password) {
                if (throwsOnce.getAndSet(false)) {
                    WalletServiceUnknownOutcomeSendTest.<RuntimeException>throwUnchecked(thrown);
                }
                return super.restoreWallet(seedWords, password);
            }
        };
        throwingClient.initialize();
        WalletService throwing = new WalletService(new WalletService.Config(true, false), persistenceService,
                throwingClient, Duration.ofMinutes(10), (delay, task) -> () -> {
        }, clockNanos::get, timer);
        List<String> words = Collections.nCopies(12, "zoo");

        assertEquals(thrown, assertThrows(Throwable.class, () -> throwing.restoreWallet(words, PASSWORD)));

        throwing.restoreWallet(words, PASSWORD).get(5, TimeUnit.SECONDS);
    }

    @Test
    void aSendFromALockedWalletSaysThatItIsLocked() {
        daemon.open = false;

        ExecutionException refused = assertThrows(ExecutionException.class, () -> send().get(5, TimeUnit.SECONDS));

        assertEquals(Optional.of(WalletException.Reason.WALLET_NOT_OPEN),
                WalletCallOutcome.findWalletException(refused.getCause()).map(WalletException::getReason));
        assertEquals(0, count(SendToAddressRequest.class));
    }

    // Neither the list before the send nor the one of the check needs the wallet's addresses
    @Test
    void theListsOfASendDoNotDependOnTheWalletAddresses() throws Exception {
        daemon.addressesFailure = Status.DEADLINE_EXCEEDED.asRuntimeException();
        daemon.before = List.of(payment(EARLIER, ADDRESS, AMOUNT));
        daemon.candidates = List.of(payment(CANDIDATE, ADDRESS, AMOUNT));

        UnknownOutcomeSend settled = sendWithUnknownOutcomeAndAwaitSettled();

        assertEquals(UnknownOutcomeSend.Phase.SENT, settled.phase());
        assertEquals(List.of(CANDIDATE), daemon.rebroadcastTxIds);
    }

    // --- A check which fails, fails closed ---

    // ListTransactions waits for the wallet lock, which a sync can hold past the deadline
    @Test
    void aTimedOutCheckKeepsSendDisabledUntilACheckAgainSucceeds() throws Exception {
        daemon.listFailureAfterSend = Status.DEADLINE_EXCEEDED.asRuntimeException();

        sendWithUnknownOutcome();

        assertCheckFailed();
        assertEquals(Optional.of(WalletException.Reason.CALL_TIMED_OUT), failureReason());

        assertEquals(UnknownOutcomeSend.Phase.CHECK_FAILED, firstAnswer().get(5, TimeUnit.SECONDS).phase());

        daemon.listFailureAfterSend = null;
        daemon.candidates = List.of(payment(CANDIDATE, ADDRESS, AMOUNT));
        walletService.checkUnknownOutcomeSendAgain();

        assertEquals(UnknownOutcomeSend.Phase.SENT, walletService.getUnknownOutcomeSend().get().phase());
    }

    @Test
    void anUnavailableDaemonKeepsSendDisabled() throws Exception {
        daemon.listFailureAfterSend = Status.UNAVAILABLE.withDescription("connection refused").asRuntimeException();

        sendWithUnknownOutcome();

        assertCheckFailed();
        assertEquals(Optional.of(WalletException.Reason.DAEMON_UNAVAILABLE), failureReason());
    }

    // After a restart of the daemon the wallet is locked: the check waits, and runs once the unlocked wallet is synced
    @Test
    void aWalletWhichIsNotOpenKeepsSendDisabledAndIsCheckedAgainAfterTheUnlock() throws Exception {
        daemon.closeWalletAtSend = true;
        daemon.candidates = List.of(payment(CANDIDATE, ADDRESS, AMOUNT));

        sendWithUnknownOutcome();

        UnknownOutcomeSend held = walletService.getUnknownOutcomeSend().get();
        assertEquals(UnknownOutcomeSend.Phase.WAITING_FOR_SYNC, held.phase());
        assertTrue(held.blocksSend());
        assertTrue(daemon.rebroadcastTxIds.isEmpty());

        walletService.openOrCreateWallet(PASSWORD).get(5, TimeUnit.SECONDS);

        assertEquals(UnknownOutcomeSend.Phase.SENT, firstAnswer().get(5, TimeUnit.SECONDS).phase());
    }

    // A wallet which the daemon closed between the report and the list: the list fails, and the unlock checks again
    @Test
    void aListWhichFindsTheWalletClosedIsCheckedAgainAfterTheUnlock() throws Exception {
        daemon.listFailureAfterSend = MusigdTestErrors.failure(Status.Code.FAILED_PRECONDITION, "wallet is not open",
                Reason.REASON_WALLET_NOT_OPEN, Outcome.OUTCOME_NOT_APPLIED_RETRYABLE);

        sendWithUnknownOutcome();

        assertCheckFailed();
        assertEquals(Optional.of(WalletException.Reason.WALLET_NOT_OPEN), failureReason());
        daemon.listFailureAfterSend = null;
        daemon.candidates = List.of(payment(CANDIDATE, ADDRESS, AMOUNT));

        walletService.openOrCreateWallet(PASSWORD).get(5, TimeUnit.SECONDS);

        assertEquals(UnknownOutcomeSend.Phase.SENT, walletService.getUnknownOutcomeSend().get().phase());
    }

    // No daemon answer, so the transaction may be on the network
    static Stream<StatusRuntimeException> rebroadcastsWithoutAnAnswer() {
        return Stream.of(Status.DEADLINE_EXCEEDED.asRuntimeException(),
                Status.UNAVAILABLE.withDescription("connection reset").asRuntimeException(),
                Status.INTERNAL.withDescription("stream closed").asRuntimeException(),
                MusigdTestErrors.failure(Status.Code.FAILED_PRECONDITION, "wallet is not open",
                        Reason.REASON_WALLET_NOT_OPEN, Outcome.OUTCOME_NOT_APPLIED_RETRYABLE));
    }

    @ParameterizedTest
    @MethodSource("rebroadcastsWithoutAnAnswer")
    void aRebroadcastWhichTheDaemonDidNotDecideKeepsSendDisabled(StatusRuntimeException failure) throws Exception {
        daemon.sendAdvancesClock = Duration.ofSeconds(90);
        daemon.candidates = List.of(payment(CANDIDATE, ADDRESS, AMOUNT));
        daemon.rebroadcastFailure = failure;

        sendWithUnknownOutcome();

        assertCheckFailed();
        assertEquals(List.of(CANDIDATE), walletService.getUnknownOutcomeSend().get().candidateTxIds());
    }

    @Test
    void aFailedReadyReportKeepsSendDisabled() throws Exception {
        daemon.sendAdvancesClock = Duration.ofSeconds(90);
        daemon.readyFailureAfterSend = Status.DEADLINE_EXCEEDED.asRuntimeException();

        sendWithUnknownOutcome();

        assertCheckFailed();
        assertEquals(Optional.of(WalletException.Reason.CALL_TIMED_OUT), failureReason());
    }

    @Test
    void anUnansweredCheckRunsAgainOnceTheWalletIsSynced() throws Exception {
        daemon.listFailureAfterSend = Status.DEADLINE_EXCEEDED.asRuntimeException();
        sendWithUnknownOutcome();
        assertCheckFailed();
        daemon.ready = false;
        walletService.refreshState().get(5, TimeUnit.SECONDS);
        assertCheckFailed();
        daemon.listFailureAfterSend = null;
        daemon.candidates = List.of(payment(CANDIDATE, ADDRESS, AMOUNT));

        daemon.ready = true;
        walletService.refreshState().get(5, TimeUnit.SECONDS);

        assertEquals(UnknownOutcomeSend.Phase.SENT, walletService.getUnknownOutcomeSend().get().phase());
    }

    // The report of the check says not synced, but a newer one which said synced was applied before the wait: no later
    // report would start the check
    @Test
    void aSyncReportedBeforeTheWaitIsAppliedStartsTheCheck() throws Exception {
        daemon.candidates = List.of(payment(CANDIDATE, ADDRESS, AMOUNT));
        daemon.holdReadyAfterSend = true;
        sendWithUnknownOutcome();
        assertEquals(UnknownOutcomeSend.Phase.CHECKING, walletService.getUnknownOutcomeSend().get().phase());
        walletService.refreshState().get(5, TimeUnit.SECONDS);
        assertEquals(UnknownOutcomeSend.Phase.CHECKING, walletService.getUnknownOutcomeSend().get().phase());

        daemon.releaseReady(false);

        assertEquals(UnknownOutcomeSend.Phase.SENT, walletService.getUnknownOutcomeSend().get().phase());
    }

    @Test
    void aCheckAgainWhileACheckRunsStartsNoSecondOne() throws Exception {
        daemon.candidates = List.of(payment(CANDIDATE, ADDRESS, AMOUNT));
        daemon.rebroadcastHeld = true;
        sendWithUnknownOutcome();

        walletService.checkUnknownOutcomeSendAgain();

        assertEquals(1, daemon.rebroadcastTxIds.size());
        assertEquals(UnknownOutcomeSend.Phase.CHECKING, walletService.getUnknownOutcomeSend().get().phase());
    }

    // The answer came for a check which another event ended meanwhile
    @Test
    void aLateAnswerOfAnEndedCheckIsDropped() throws Exception {
        daemon.candidates = List.of(payment(CANDIDATE, ADDRESS, AMOUNT));
        daemon.rebroadcastHeld = true;
        sendWithUnknownOutcome();
        restore();
        UnknownOutcomeSend ended = walletService.getUnknownOutcomeSend().get();
        assertEquals(UnknownOutcomeSend.Phase.OUTCOME_UNKNOWN, ended.phase());
        assertEquals(List.of(CANDIDATE), ended.candidateTxIds(), "the check had found it, and may have broadcast it");

        daemon.releaseRebroadcast(txNotFound());

        assertEquals(ended, walletService.getUnknownOutcomeSend().get());
    }

    @Test
    void aLateListOfAnEndedCheckDoesNotStartItAgain() throws Exception {
        daemon.candidates = List.of(payment(CANDIDATE, ADDRESS, AMOUNT));
        daemon.holdReadyAfterSend = true;
        sendWithUnknownOutcome();
        daemon.holdList = true;
        daemon.releaseReady(true);
        restore();
        UnknownOutcomeSend ended = walletService.getUnknownOutcomeSend().get();
        assertEquals(UnknownOutcomeSend.Phase.OUTCOME_UNKNOWN, ended.phase());

        daemon.releaseList();

        assertEquals(ended, walletService.getUnknownOutcomeSend().get());
    }

    // A rebroadcast which the daemon answered is not repeated by a sync, only by "Check again"
    @Test
    void anAnsweredRebroadcastIsNotRepeatedAfterASync() throws Exception {
        daemon.candidates = List.of(payment(CANDIDATE, ADDRESS, AMOUNT));
        daemon.rebroadcastFailure = MusigdTestErrors.failure(Status.Code.FAILED_PRECONDITION, "fee too low",
                Reason.REASON_FEE_TOO_LOW, Outcome.OUTCOME_NOT_APPLIED_PERMANENT);
        sendWithUnknownOutcome();
        assertCheckFailed();

        daemon.ready = false;
        walletService.refreshState().get(5, TimeUnit.SECONDS);
        daemon.ready = true;
        walletService.refreshState().get(5, TimeUnit.SECONDS);

        assertEquals(1, daemon.rebroadcastTxIds.size());
        assertEquals(UnknownOutcomeSend.Phase.CHECK_FAILED, walletService.getUnknownOutcomeSend().get().phase());
    }

    // --- Another send after a settled check ---

    // Each settled phase: the earlier payment stays held, so the next click on Send asks again
    @ParameterizedTest
    @EnumSource(value = UnknownOutcomeSend.Phase.class, names = {"NOT_SENT", "NO_LONGER_TRACKED"})
    void aRefusedSendAfterASettledCheckKeepsTheEarlierPayment(UnknownOutcomeSend.Phase phase) throws Exception {
        UnknownOutcomeSend settled = settle(phase);
        for (StatusRuntimeException refusal : List.of(
                MusigdTestErrors.failure(Status.Code.PERMISSION_DENIED, "denied", Reason.REASON_WRONG_PASSWORD,
                        Outcome.OUTCOME_NOT_APPLIED_PERMANENT),
                MusigdTestErrors.failure(Status.Code.UNAVAILABLE, "busy", Reason.REASON_DAEMON_NOT_READY,
                        Outcome.OUTCOME_NOT_APPLIED_RETRYABLE))) {
            daemon.sendFailure = refusal;

            assertThrows(ExecutionException.class, () -> sendAfterConfirmation().get(5, TimeUnit.SECONDS));

            assertEquals(settled, walletService.getUnknownOutcomeSend().get(), "held for the next confirmation");
        }
        daemon.sendFailure = null;
        daemon.listFailureAfterSend = Status.DEADLINE_EXCEEDED.asRuntimeException();
        assertThrows(ExecutionException.class, () -> sendAfterConfirmation().get(5, TimeUnit.SECONDS));
        assertEquals(settled, walletService.getUnknownOutcomeSend().get(), "the send never left");
    }

    // The confirmation is for one earlier payment: without it, or after another one took its place, nothing is sent
    @ParameterizedTest
    @EnumSource(value = UnknownOutcomeSend.Phase.class, names = {"NOT_SENT", "NO_LONGER_TRACKED"})
    void aSendWithoutTheConfirmationOfTheSettledOneNeverLeaves(UnknownOutcomeSend.Phase phase) throws Exception {
        UnknownOutcomeSend settled = settle(phase);
        daemon.sendFailure = null;

        assertRefusedAsUnresolved(send());
        assertRefusedAsUnresolved(walletService.sendToAddressAfterConfirmation(Optional.of(PASSWORD), ADDRESS, AMOUNT,
                settled.id() + 1, walletService.getLastSendId()));

        assertEquals(1, count(SendToAddressRequest.class), "only the first send reached the daemon");
        assertEquals(settled, walletService.getUnknownOutcomeSend().get());
    }

    @Test
    void aConfirmationOfASendWhichIsNoLongerHeldSendsNothing() {
        assertRefusedAsUnresolved(walletService.sendToAddressAfterConfirmation(Optional.of(PASSWORD), ADDRESS, AMOUNT, 1,
                walletService.getLastSendId()));

        assertEquals(0, count(SendToAddressRequest.class));
    }

    // The transaction of the retry can still confirm, and so can the one of the payment before it: a third send needs a
    // confirmation which names both
    @ParameterizedTest
    @EnumSource(value = UnknownOutcomeSend.Phase.class, names = {"NOT_SENT", "NO_LONGER_TRACKED"})
    void aRecordedSendAfterASettledCheckKeepsTheConfirmationWithItsTransaction(UnknownOutcomeSend.Phase phase)
            throws Exception {
        UnknownOutcomeSend settled = settle(phase);
        daemon.sendFailure = recordedSend();

        assertThrows(ExecutionException.class, () -> sendAfterConfirmation().get(5, TimeUnit.SECONDS));

        daemon.sendFailure = null;
        assertRefusedAsUnresolved(send());
        assertRefusedAsUnresolved(sendAfterConfirmation(AMOUNT, settled.id()));
        assertEquals(2, count(SendToAddressRequest.class), "the third send never left");
        UnknownOutcomeSend held = walletService.getUnknownOutcomeSend().get();
        assertEquals(phase == UnknownOutcomeSend.Phase.NOT_SENT ? List.of(RECORDED) : List.of(CANDIDATE, RECORDED),
                held.candidateTxIds());
        assertEquals("sent_tx_id", sendAfterConfirmation().get(5, TimeUnit.SECONDS));
        assertNull(walletService.getUnknownOutcomeSend().get(), "the accepted payment ended it");
        assertEquals("sent_tx_id", send().get(5, TimeUnit.SECONDS));
    }

    // The settled payment is not the held one any more, as another payment took its place
    @Test
    void aRecordedRetryOfAReplacedPaymentKeepsItsConfirmationToo() throws Exception {
        UnknownOutcomeSend settled = settle(UnknownOutcomeSend.Phase.NO_LONGER_TRACKED);
        daemon.sendFailure = null;
        assertEquals("sent_tx_id", sendAfterConfirmation(OTHER_ADDRESS, settled.id()).get(5, TimeUnit.SECONDS));
        daemon.sendFailure = recordedSend();
        assertThrows(ExecutionException.class,
                () -> sendAfterConfirmation(AMOUNT, settled.id()).get(5, TimeUnit.SECONDS));
        daemon.sendFailure = null;

        assertRefusedAsUnresolved(send());

        assertEquals(List.of(CANDIDATE, RECORDED), walletService.getUnknownOutcomeSend().get().candidateTxIds());
    }

    // A retry without a known outcome after the recorded one can still be joined by the transaction of that one
    @Test
    void aRetryAfterARecordedRetryIsNeverReportedAsNotSent() throws Exception {
        settle(UnknownOutcomeSend.Phase.NOT_SENT);
        daemon.sendFailure = recordedSend();
        assertThrows(ExecutionException.class, () -> sendAfterConfirmation().get(5, TimeUnit.SECONDS));
        daemon.candidates = List.of();
        daemon.sendAdvancesClock = Duration.ofSeconds(90);
        daemon.sendFailure = storeFailure();

        assertThrows(ExecutionException.class, () -> sendAfterConfirmation().get(5, TimeUnit.SECONDS));

        UnknownOutcomeSend held = walletService.getUnknownOutcomeSend().get();
        assertNotEquals(UnknownOutcomeSend.Phase.NOT_SENT, held.phase());
        assertTrue(held.needsConfirmation());
        assertEquals(List.of(RECORDED), held.candidateTxIds());
    }

    // The earlier payment may still confirm. A second payment of it without a known outcome which leaves no record is
    // not proof that nothing was paid.
    @Test
    void aSendOfUnknownOutcomeKeepsTheTransactionOfTheSamePaymentBefore() throws Exception {
        settle(UnknownOutcomeSend.Phase.NO_LONGER_TRACKED);
        daemon.candidates = List.of();
        daemon.rebroadcastFailure = null;
        daemon.sendAdvancesClock = Duration.ofSeconds(20);
        daemon.sendFailure = storeFailure();

        assertThrows(ExecutionException.class, () -> sendAfterConfirmation().get(5, TimeUnit.SECONDS));

        UnknownOutcomeSend waiting = walletService.getUnknownOutcomeSend().get();
        assertEquals(UnknownOutcomeSend.Phase.WAITING_FOR_WAIT_LIMIT, waiting.phase(), "the new send may still record");
        assertEquals(List.of(), waiting.candidateTxIds(), "the wallet lists none");
        assertEquals(List.of(CANDIDATE), waiting.earlier().orElseThrow().candidateTxIds());
        runDelayedCheckAfter(Duration.ofSeconds(45));
        assertNoLongerTracked();
    }

    // Until the wait limit the retry can still record, and nothing would tell the user of the second payment
    @Test
    void aReappearedEarlierPaymentDoesNotSettleAParkedRetry() throws Exception {
        settle(UnknownOutcomeSend.Phase.NO_LONGER_TRACKED);
        daemon.rebroadcastFailure = null;
        daemon.sendAdvancesClock = Duration.ofSeconds(20);
        daemon.sendFailure = storeFailure();
        // Not listed when the retry starts, as the wallet no longer tracked it
        daemon.before = List.of();
        daemon.listsCandidatesOnlyForTheCheck = true;

        assertThrows(ExecutionException.class, () -> sendAfterConfirmation().get(5, TimeUnit.SECONDS));

        UnknownOutcomeSend waiting = walletService.getUnknownOutcomeSend().get();
        assertEquals(UnknownOutcomeSend.Phase.WAITING_FOR_WAIT_LIMIT, waiting.phase());
        int rebroadcasts = daemon.rebroadcastTxIds.size();
        daemon.candidates = List.of(payment(OTHER, ADDRESS, AMOUNT), payment(CANDIDATE, ADDRESS, AMOUNT));
        runDelayedCheckAfter(Duration.ofSeconds(45));
        UnknownOutcomeSend held = walletService.getUnknownOutcomeSend().get();
        assertEquals(UnknownOutcomeSend.Phase.SEVERAL_CANDIDATES, held.phase());
        assertEquals(List.of(CANDIDATE, OTHER), held.candidateTxIds());
        assertEquals(rebroadcasts, daemon.rebroadcastTxIds.size());
    }

    // After the wait limit the retry was not recorded, so the one listed transaction is the only payment
    @Test
    void aReappearedEarlierPaymentIsRebroadcastAfterTheWaitLimit() throws Exception {
        settle(UnknownOutcomeSend.Phase.NO_LONGER_TRACKED);
        daemon.rebroadcastFailure = null;
        daemon.sendAdvancesClock = Duration.ofSeconds(20);
        daemon.sendFailure = storeFailure();
        daemon.listsCandidatesOnlyForTheCheck = true;
        assertThrows(ExecutionException.class, () -> sendAfterConfirmation().get(5, TimeUnit.SECONDS));

        runDelayedCheckAfter(Duration.ofSeconds(45));

        UnknownOutcomeSend held = walletService.getUnknownOutcomeSend().get();
        assertEquals(UnknownOutcomeSend.Phase.SENT, held.phase());
        assertEquals(List.of(CANDIDATE), held.candidateTxIds());
    }

    @Test
    void aSendOfUnknownOutcomeForAnotherPaymentDoesNotTakeOverTheEarlierTransaction() throws Exception {
        settle(UnknownOutcomeSend.Phase.NO_LONGER_TRACKED);
        daemon.candidates = List.of();
        daemon.sendFailure = storeFailure();

        assertThrows(ExecutionException.class, () -> sendAfterConfirmation(AMOUNT + 1).get(5, TimeUnit.SECONDS));

        assertEquals(Optional.empty(), walletService.getUnknownOutcomeSend().get().earlier());
    }

    // The confirmation of another payment is no confirmation of a retry of this one
    @ParameterizedTest
    @EnumSource(value = UnknownOutcomeSend.Phase.class, names = {"NOT_SENT", "NO_LONGER_TRACKED"})
    void anAcceptedSendOfAnotherPaymentKeepsTheConfirmationOfTheEarlierOne(UnknownOutcomeSend.Phase phase) throws Exception {
        UnknownOutcomeSend settled = settle(phase);
        daemon.sendFailure = null;
        assertEquals("sent_tx_id", sendAfterConfirmation(OTHER_ADDRESS, settled.id()).get(5, TimeUnit.SECONDS));

        assertRefusedAsUnresolved(send());

        assertEquals("sent_tx_id", walletService.sendToAddress(Optional.of(PASSWORD), OTHER_ADDRESS, AMOUNT)
                .get(5, TimeUnit.SECONDS), "another payment is not asked for again");
        assertEquals("sent_tx_id", sendAfterConfirmation(AMOUNT, settled.id()).get(5, TimeUnit.SECONDS));
        assertEquals("sent_tx_id", send().get(5, TimeUnit.SECONDS), "the repeated payment ended it");
    }

    // An invoice which is paid again with another fee share, for example
    @ParameterizedTest
    @EnumSource(value = UnknownOutcomeSend.Phase.class, names = {"NOT_SENT", "NO_LONGER_TRACKED"})
    void aPaymentOfAnotherAmountToTheSameReceiverNeedsTheConfirmation(UnknownOutcomeSend.Phase phase) throws Exception {
        UnknownOutcomeSend settled = settle(phase);
        daemon.sendFailure = null;
        assertEquals("sent_tx_id", sendAfterConfirmation(OTHER_ADDRESS, settled.id()).get(5, TimeUnit.SECONDS));

        assertRefusedAsUnresolved(walletService.sendToAddress(Optional.of(PASSWORD), ADDRESS, AMOUNT + 1));
        assertRefusedAsUnresolved(walletService.sendToAddress(Optional.of(PASSWORD), ADDRESS.toUpperCase(), AMOUNT - 1));

        assertEquals("sent_tx_id", sendAfterConfirmation(AMOUNT + 1, settled.id()).get(5, TimeUnit.SECONDS));
        assertRefusedAsUnresolved(walletService.sendToAddress(Optional.of(PASSWORD), ADDRESS, AMOUNT + 1));
        assertEquals("sent_tx_id", sendAfterConfirmation(AMOUNT, settled.id()).get(5, TimeUnit.SECONDS));
        assertEquals("sent_tx_id", walletService.sendToAddress(Optional.of(PASSWORD), ADDRESS, AMOUNT + 1)
                .get(5, TimeUnit.SECONDS), "the repeated payment ended it");
    }

    // Each payment has its own confirmation: the same payment first, then the same receiver, then the one on the screen
    @Test
    void theSendToConfirmIsTheOneNearestToTheNewPayment() throws Exception {
        UnknownOutcomeSend first = settle(UnknownOutcomeSend.Phase.NO_LONGER_TRACKED);
        daemon.candidates = List.of();
        daemon.sendAdvancesClock = Duration.ofSeconds(90);
        daemon.sendFailure = storeFailure();
        assertThrows(ExecutionException.class,
                () -> sendAfterConfirmation(AMOUNT + 1, first.id()).get(5, TimeUnit.SECONDS));
        UnknownOutcomeSend second = walletService.getUnknownOutcomeSend().get();
        assertThrows(ExecutionException.class,
                () -> sendAfterConfirmation(OTHER_ADDRESS, second.id()).get(5, TimeUnit.SECONDS));
        UnknownOutcomeSend held = walletService.getUnknownOutcomeSend().get();
        assertEquals(OTHER_ADDRESS, held.address());

        assertEquals(Optional.of(first), walletService.findSendToConfirm(ADDRESS, AMOUNT));
        assertEquals(Optional.of(second), walletService.findSendToConfirm(ADDRESS, AMOUNT + 1));
        assertEquals(Optional.of(second), walletService.findSendToConfirm(ADDRESS, AMOUNT + 2),
                "the latest to this receiver");
        assertEquals(Optional.of(held), walletService.findSendToConfirm(OTHER_ADDRESS, AMOUNT + 2));
        assertEquals(Optional.of(held), walletService.findSendToConfirm("bcrt1qsomeoneelse", AMOUNT));
    }

    // The daemon recorded the other payment, so each of the two needs its own confirmation
    @Test
    void aRecordedSendOfAnotherPaymentKeepsTheConfirmationOfTheEarlierOne() throws Exception {
        UnknownOutcomeSend settled = settle(UnknownOutcomeSend.Phase.NO_LONGER_TRACKED);
        daemon.sendFailure = recordedSend();
        assertThrows(ExecutionException.class,
                () -> sendAfterConfirmation(OTHER_ADDRESS, settled.id()).get(5, TimeUnit.SECONDS));
        daemon.sendFailure = null;

        assertRefusedAsUnresolved(send());
        assertRefusedAsUnresolved(walletService.sendToAddress(Optional.of(PASSWORD), OTHER_ADDRESS, AMOUNT));
        assertEquals(List.of(RECORDED),
                walletService.findSendToConfirm(OTHER_ADDRESS, AMOUNT).orElseThrow().candidateTxIds());

        assertEquals("sent_tx_id", sendAfterConfirmation(AMOUNT, settled.id()).get(5, TimeUnit.SECONDS));
    }

    @Test
    void aRecordedPaymentOfAnotherAmountToTheSameReceiverIsHeldBesideTheEarlierOne() throws Exception {
        UnknownOutcomeSend settled = settle(UnknownOutcomeSend.Phase.NO_LONGER_TRACKED);
        daemon.sendFailure = recordedSend();
        assertThrows(ExecutionException.class, () -> sendAfterConfirmation(AMOUNT + 1).get(5, TimeUnit.SECONDS));

        assertEquals(List.of(RECORDED),
                walletService.findSendToConfirm(ADDRESS, AMOUNT + 1).map(UnknownOutcomeSend::candidateTxIds).orElseThrow());
        assertEquals(Optional.of(settled), walletService.findSendToConfirm(ADDRESS, AMOUNT));
    }

    // Each of them can still be made, so the question before a third payment to the receiver names all of them
    @Test
    void theOtherSettledPaymentsToAReceiverAreFound() throws Exception {
        UnknownOutcomeSend first = settle(UnknownOutcomeSend.Phase.NO_LONGER_TRACKED);
        daemon.sendFailure = recordedSend();
        assertThrows(ExecutionException.class, () -> sendAfterConfirmation(AMOUNT + 1).get(5, TimeUnit.SECONDS));
        UnknownOutcomeSend second = walletService.getUnknownOutcomeSend().get();
        assertEquals(List.of(second), walletService.findOtherSettledSendsTo(ADDRESS, first), "the held one");
        assertThrows(ExecutionException.class,
                () -> sendAfterConfirmation(OTHER_ADDRESS, second.id()).get(5, TimeUnit.SECONDS));
        UnknownOutcomeSend other = walletService.getUnknownOutcomeSend().get();

        assertEquals(Optional.of(second), walletService.findSendToConfirm(ADDRESS, AMOUNT + 2));
        assertEquals(List.of(first), walletService.findOtherSettledSendsTo(ADDRESS.toUpperCase(), second));
        assertEquals(List.of(second), walletService.findOtherSettledSendsTo(ADDRESS, first));
        assertEquals(List.of(), walletService.findOtherSettledSendsTo(OTHER_ADDRESS, other));
    }

    @Test
    void aPaymentWhichWasSentIsNotAmongTheOtherSettledOnes() throws Exception {
        UnknownOutcomeSend settled = settle(UnknownOutcomeSend.Phase.NO_LONGER_TRACKED);
        daemon.listsCandidatesOnlyForTheCheck = true;
        daemon.candidates = List.of(payment(OTHER, ADDRESS, AMOUNT + 1));
        daemon.rebroadcastFailure = null;
        daemon.sendFailure = storeFailure();
        assertThrows(ExecutionException.class, () -> sendAfterConfirmation(AMOUNT + 1).get(5, TimeUnit.SECONDS));
        assertEquals(UnknownOutcomeSend.Phase.SENT, awaitSettled().phase());

        assertEquals(Optional.of(settled), walletService.findSendToConfirm(ADDRESS, AMOUNT));
        assertEquals(List.of(), walletService.findOtherSettledSendsTo(ADDRESS, settled));
    }

    // Only one send is held and checked, so another payment of unknown outcome takes the place of the earlier one
    @Test
    void aSendOfUnknownOutcomeForAnotherPaymentKeepsTheConfirmationOfTheEarlierOne() throws Exception {
        UnknownOutcomeSend settled = settle(UnknownOutcomeSend.Phase.NO_LONGER_TRACKED);
        daemon.candidates = List.of();
        daemon.sendAdvancesClock = Duration.ofSeconds(90);
        daemon.sendFailure = storeFailure();
        assertThrows(ExecutionException.class, () -> sendAfterConfirmation(AMOUNT + 1).get(5, TimeUnit.SECONDS));
        UnknownOutcomeSend other = walletService.getUnknownOutcomeSend().get();
        assertEquals(UnknownOutcomeSend.Phase.NOT_SENT, other.phase());

        assertRefusedAsUnresolved(send());
        assertRefusedAsUnresolved(sendAfterConfirmation(AMOUNT, other.id()));

        // The retry which has no known outcome either is a retry of the first payment
        assertThrows(ExecutionException.class, () -> sendAfterConfirmation(AMOUNT, settled.id()).get(5, TimeUnit.SECONDS));
        assertNoLongerTracked();
        assertRefusedAsUnresolved(walletService.sendToAddress(Optional.of(PASSWORD), ADDRESS, AMOUNT + 1));
        daemon.sendFailure = null;
        assertEquals("sent_tx_id", sendAfterConfirmation(AMOUNT + 1, other.id()).get(5, TimeUnit.SECONDS));
    }

    // A late answer of a check never changes the send which replaced it
    @Test
    void theNextSendAfterASettledCheckIsHeldOnItsOwn() throws Exception {
        daemon.candidates = List.of(payment(CANDIDATE, ADDRESS, AMOUNT));
        daemon.rebroadcastFailure = notPending();
        UnknownOutcomeSend first = sendWithUnknownOutcomeAndAwaitSettled();
        daemon.rebroadcastHeld = true;

        assertThrows(ExecutionException.class, () -> sendAfterConfirmation().get(5, TimeUnit.SECONDS));

        UnknownOutcomeSend second = walletService.getUnknownOutcomeSend().get();
        assertTrue(second.id() > first.id());
        assertTrue(second.blocksSend());
        assertEquals(List.of(), second.candidateTxIds(), "the first candidate was listed before the second send");
        walletService.dismissUnknownOutcomeSend(second.id());
        assertEquals(second, walletService.getUnknownOutcomeSend().get(), "a blocking send cannot be dismissed");
    }

    // Its confirmation would be lost
    @ParameterizedTest
    @EnumSource(value = UnknownOutcomeSend.Phase.class, names = {"NOT_SENT", "NO_LONGER_TRACKED"})
    void aSettledSendCannotBeDismissed(UnknownOutcomeSend.Phase phase) throws Exception {
        UnknownOutcomeSend settled = settle(phase);

        walletService.dismissUnknownOutcomeSend(settled.id());

        assertEquals(settled, walletService.getUnknownOutcomeSend().get());
        daemon.sendFailure = null;
        assertRefusedAsUnresolved(send());
    }

    @Test
    void aResolvedSendIsDismissed() throws Exception {
        daemon.candidates = List.of(payment(CANDIDATE, ADDRESS, AMOUNT));
        UnknownOutcomeSend sent = sendWithUnknownOutcomeAndAwaitSettled();
        assertEquals(UnknownOutcomeSend.Phase.SENT, sent.phase());

        walletService.dismissUnknownOutcomeSend(sent.id());

        assertNull(walletService.getUnknownOutcomeSend().get());
    }

    // --- The user ends the wait ---

    private static Stream<UnknownOutcomeSend.Phase> stoppablePhases() {
        return Stream.of(UnknownOutcomeSend.Phase.values()).filter(UnknownOutcomeSend.Phase::canStopWaiting);
    }

    // Until the wait limit the daemon can still make the payment
    @ParameterizedTest
    @MethodSource("stoppablePhases")
    void beforeTheWaitLimitTheWaitCannotBeStopped(UnknownOutcomeSend.Phase phase) throws Exception {
        UnknownOutcomeSend blocked = block(phase);
        clockNanos.addAndGet(WalletService.SEND_WAIT_LIMIT.toNanos() - 1);
        assertEquals(Duration.ofNanos(1), walletService.getWaitLimitRemaining(blocked));

        assertFalse(walletService.stopWaitingForUnknownOutcomeSend(blocked));

        assertEquals(blocked, walletService.getUnknownOutcomeSend().get());
        assertRefusedAsUnresolved(send());
    }

    // Other payments go out after one confirmation, and a repeated one keeps its own
    @ParameterizedTest
    @MethodSource("stoppablePhases")
    void afterTheWaitLimitTheUserEndsTheWaitAndEachPaymentKeepsItsConfirmation(UnknownOutcomeSend.Phase phase)
            throws Exception {
        UnknownOutcomeSend blocked = block(phase);
        clockNanos.addAndGet(WalletService.SEND_WAIT_LIMIT.toNanos());

        assertTrue(walletService.stopWaitingForUnknownOutcomeSend(blocked));

        UnknownOutcomeSend stopped = walletService.getUnknownOutcomeSend().get();
        assertTrue(stopped.needsConfirmation());
        assertTrue(stopped.mayStillConfirm());
        assertEquals(phase == UnknownOutcomeSend.Phase.RECORDED
                ? UnknownOutcomeSend.Phase.RECORDED_UNBLOCKED
                : UnknownOutcomeSend.Phase.OUTCOME_UNKNOWN, stopped.phase(), "no more than is known");
        assertEquals(switch (phase) {
            case RECORDED -> List.of(CANDIDATE);
            case SEVERAL_CANDIDATES -> List.of(CANDIDATE, OTHER);
            default -> List.of();
        }, stopped.candidateTxIds());
        daemon.recover();
        assertRefusedAsUnresolved(walletService.sendToAddress(Optional.of(PASSWORD), OTHER_ADDRESS, AMOUNT));
        assertEquals("sent_tx_id", sendAfterConfirmation(OTHER_ADDRESS, stopped.id()).get(5, TimeUnit.SECONDS));
        assertEquals("sent_tx_id", walletService.sendToAddress(Optional.of(PASSWORD), OTHER_ADDRESS, AMOUNT)
                .get(5, TimeUnit.SECONDS));
        assertRefusedAsUnresolved(send());
        assertEquals("sent_tx_id", sendAfterConfirmation(AMOUNT, stopped.id()).get(5, TimeUnit.SECONDS));
        assertEquals("sent_tx_id", send().get(5, TimeUnit.SECONDS));
    }

    @Test
    void aCheckWhichRunsOrWaitsForTheWaitLimitCannotBeStopped() throws Exception {
        daemon.sendAdvancesClock = Duration.ofSeconds(20);
        sendWithUnknownOutcome();
        UnknownOutcomeSend waiting = walletService.getUnknownOutcomeSend().get();
        assertEquals(UnknownOutcomeSend.Phase.WAITING_FOR_WAIT_LIMIT, waiting.phase());
        clockNanos.addAndGet(Duration.ofDays(1).toNanos());

        assertFalse(walletService.stopWaitingForUnknownOutcomeSend(waiting));

        daemon.candidates = List.of(payment(CANDIDATE, ADDRESS, AMOUNT));
        daemon.rebroadcastHeld = true;
        delayedTasks.remove(0).task().run();
        UnknownOutcomeSend checking = walletService.getUnknownOutcomeSend().get();
        assertEquals(UnknownOutcomeSend.Phase.CHECKING, checking.phase());
        assertFalse(walletService.stopWaitingForUnknownOutcomeSend(checking));
        assertEquals(checking, walletService.getUnknownOutcomeSend().get());
    }

    // The user decided on what they saw
    @Test
    void anAnswerSinceTheUserDecidedKeepsTheWait() throws Exception {
        UnknownOutcomeSend failed = block(UnknownOutcomeSend.Phase.CHECK_FAILED);
        clockNanos.addAndGet(WalletService.SEND_WAIT_LIMIT.toNanos());
        daemon.recover();
        daemon.candidates = List.of(payment(CANDIDATE, ADDRESS, AMOUNT));
        daemon.rebroadcastFailure = broadcastFailed();
        walletService.checkUnknownOutcomeSendAgain();
        UnknownOutcomeSend recorded = walletService.getUnknownOutcomeSend().get();
        assertEquals(UnknownOutcomeSend.Phase.RECORDED, recorded.phase());

        assertFalse(walletService.stopWaitingForUnknownOutcomeSend(failed));

        assertEquals(recorded, walletService.getUnknownOutcomeSend().get());
    }

    @Test
    void aStoppedWaitIsNotTakenUpAgainByASyncOrALateAnswer() throws Exception {
        UnknownOutcomeSend waiting = block(UnknownOutcomeSend.Phase.WAITING_FOR_SYNC);
        clockNanos.addAndGet(WalletService.SEND_WAIT_LIMIT.toNanos());
        assertTrue(walletService.stopWaitingForUnknownOutcomeSend(waiting));
        UnknownOutcomeSend stopped = walletService.getUnknownOutcomeSend().get();
        daemon.recover();

        walletService.refreshState().get(5, TimeUnit.SECONDS);
        walletService.checkUnknownOutcomeSendAgain();

        assertEquals(stopped, walletService.getUnknownOutcomeSend().get());
        assertTrue(daemon.rebroadcastTxIds.isEmpty());
        assertFalse(walletService.stopWaitingForUnknownOutcomeSend(waiting), "stopped once");
    }

    // A later check of the retry proves nothing about the payment whose wait was stopped
    @Test
    void aRetryAfterAStoppedWaitIsNeverReportedAsNotSent() throws Exception {
        UnknownOutcomeSend failed = block(UnknownOutcomeSend.Phase.CHECK_FAILED);
        clockNanos.addAndGet(WalletService.SEND_WAIT_LIMIT.toNanos());
        assertTrue(walletService.stopWaitingForUnknownOutcomeSend(failed));
        daemon.recover();
        daemon.sendAdvancesClock = Duration.ofSeconds(90);
        daemon.sendFailure = storeFailure();

        assertThrows(ExecutionException.class, () -> sendAfterConfirmation().get(5, TimeUnit.SECONDS));

        UnknownOutcomeSend retry = walletService.getUnknownOutcomeSend().get();
        assertTrue(retry.id() > failed.id());
        assertEquals(UnknownOutcomeSend.Phase.OUTCOME_UNKNOWN, retry.phase());
    }

    // The user confirmed that the outcome was not known, not that the wallet lists the payment
    @Test
    void aRetryIsRefusedIfTheListBeforeItShowsTheEarlierPayment() throws Exception {
        UnknownOutcomeSend stopped = stopAfterAFailedCheck();
        daemon.sendFailure = null;
        daemon.candidates = List.of(payment(CANDIDATE, ADDRESS, AMOUNT));

        assertRefusedAsUnresolved(sendAfterConfirmation());

        assertEquals(1, count(SendToAddressRequest.class), "the retry never left");
        UnknownOutcomeSend held = walletService.getUnknownOutcomeSend().get();
        assertTrue(held.id() > stopped.id());
        assertEquals(List.of(CANDIDATE), held.candidateTxIds());
        assertRefusedAsUnresolved(sendAfterConfirmation(AMOUNT, stopped.id()));
        assertEquals("sent_tx_id", sendAfterConfirmation().get(5, TimeUnit.SECONDS));
        assertNull(walletService.getUnknownOutcomeSend().get(), "the accepted payment ended it");
    }

    @Test
    void aRetryIsRefusedIfTheListBeforeItShowsThePaymentCalledNotSentAsConfirmed() throws Exception {
        daemon.sendAdvancesClock = Duration.ofSeconds(90);
        assertEquals(UnknownOutcomeSend.Phase.NOT_SENT, sendWithUnknownOutcomeAndAwaitSettled().phase());
        daemon.sendFailure = null;
        daemon.candidates = List.of(confirmed(payment(CANDIDATE, ADDRESS, AMOUNT)));

        assertRefusedAsUnresolved(sendAfterConfirmation());

        assertEquals(1, count(SendToAddressRequest.class), "the retry never left");
        UnknownOutcomeSend held = walletService.getUnknownOutcomeSend().get();
        assertEquals(UnknownOutcomeSend.Phase.OUTCOME_UNKNOWN, held.phase());
        assertEquals(List.of(CANDIDATE), held.candidateTxIds());
        assertEquals("sent_tx_id", sendAfterConfirmation().get(5, TimeUnit.SECONDS));
    }

    // What the question said of the earlier payment is out of date for every payment which needed it
    @Test
    void aPaymentToAnotherReceiverIsRefusedAsWellIfTheListBeforeItShowsTheEarlierOne() throws Exception {
        UnknownOutcomeSend stopped = stopAfterAFailedCheck();
        daemon.sendFailure = null;
        daemon.candidates = List.of(payment(CANDIDATE, ADDRESS, AMOUNT));

        assertRefusedAsUnresolved(sendAfterConfirmation(OTHER_ADDRESS, stopped.id()));

        assertEquals(1, count(SendToAddressRequest.class));
        assertEquals("sent_tx_id", sendAfterConfirmation(OTHER_ADDRESS, walletService.getUnknownOutcomeSend().get().id())
                .get(5, TimeUnit.SECONDS));
    }

    // The list before the first attempt shows it, so it is no candidate of the retry
    @Test
    void aRetryNamesTheTransactionOfTheEarlierPaymentWhichTheListBeforeItShows() throws Exception {
        UnknownOutcomeSend stopped = stopAfterAFailedCheck();
        daemon.candidates = List.of(payment(CANDIDATE, ADDRESS, AMOUNT));
        daemon.sendAdvancesClock = Duration.ofSeconds(90);
        daemon.sendFailure = storeFailure();
        assertRefusedAsUnresolved(sendAfterConfirmation());

        assertThrows(ExecutionException.class, () -> sendAfterConfirmation().get(5, TimeUnit.SECONDS));

        assertEquals(2, count(SendToAddressRequest.class));
        UnknownOutcomeSend retry = walletService.getUnknownOutcomeSend().get();
        assertTrue(retry.id() > stopped.id());
        assertEquals(UnknownOutcomeSend.Phase.OUTCOME_UNKNOWN, retry.phase());
        assertEquals(List.of(CANDIDATE), retry.candidateTxIds());
    }

    @Test
    void aRecordedRetryNamesTheTransactionOfTheEarlierPaymentWhichTheListBeforeItShows() throws Exception {
        stopAfterAFailedCheck();
        daemon.candidates = List.of(payment(CANDIDATE, ADDRESS, AMOUNT));
        daemon.sendFailure = recordedSend();
        assertRefusedAsUnresolved(sendAfterConfirmation());

        assertThrows(ExecutionException.class, () -> sendAfterConfirmation().get(5, TimeUnit.SECONDS));

        assertEquals(List.of(CANDIDATE, RECORDED), walletService.getUnknownOutcomeSend().get().candidateTxIds());
    }

    // The next question names it, so the confirmation of the question before does not cover it
    @Test
    void aRefusedRetryKeepsTheTransactionWhichTheListBeforeItShows() throws Exception {
        UnknownOutcomeSend stopped = stopAfterAFailedCheck();
        daemon.candidates = List.of(payment(CANDIDATE, ADDRESS, AMOUNT));
        daemon.sendFailure = MusigdTestErrors.failure(Status.Code.PERMISSION_DENIED, "denied",
                Reason.REASON_WRONG_PASSWORD, Outcome.OUTCOME_NOT_APPLIED_PERMANENT);
        assertRefusedAsUnresolved(sendAfterConfirmation());

        assertThrows(ExecutionException.class, () -> sendAfterConfirmation().get(5, TimeUnit.SECONDS));

        assertEquals(2, count(SendToAddressRequest.class));
        UnknownOutcomeSend held = walletService.getUnknownOutcomeSend().get();
        assertEquals(List.of(CANDIDATE), held.candidateTxIds());
        daemon.sendFailure = null;
        assertRefusedAsUnresolved(sendAfterConfirmation(AMOUNT, stopped.id()));
        assertEquals("sent_tx_id", sendAfterConfirmation().get(5, TimeUnit.SECONDS));
    }

    // A payment which another one replaced is found as well
    @Test
    void aReplacedPaymentNamesTheTransactionWhichALaterListShows() throws Exception {
        UnknownOutcomeSend stopped = stopAfterAFailedCheck();
        assertEquals("sent_tx_id", sendAfterConfirmation(OTHER_ADDRESS, stopped.id()).get(5, TimeUnit.SECONDS));
        daemon.candidates = List.of(payment(CANDIDATE, ADDRESS, AMOUNT));

        assertEquals("sent_tx_id", walletService.sendToAddress(Optional.of(PASSWORD), OTHER_ADDRESS, AMOUNT)
                .get(5, TimeUnit.SECONDS));

        UnknownOutcomeSend replaced = walletService.findSendToConfirm(ADDRESS, AMOUNT).orElseThrow();
        assertEquals(List.of(CANDIDATE), replaced.candidateTxIds());
        assertEquals("sent_tx_id", sendAfterConfirmation(AMOUNT, replaced.id()).get(5, TimeUnit.SECONDS));
        assertEquals("sent_tx_id", send().get(5, TimeUnit.SECONDS), "the repeated payment ended it");
    }

    // The daemon recorded it after all
    @Test
    void aPaymentWhichALaterListShowsIsNoLongerCalledNotSent() throws Exception {
        daemon.sendAdvancesClock = Duration.ofSeconds(90);
        assertEquals(UnknownOutcomeSend.Phase.NOT_SENT, sendWithUnknownOutcomeAndAwaitSettled().phase());
        daemon.candidates = List.of(payment(CANDIDATE, ADDRESS, AMOUNT));
        assertRefusedAsUnresolved(sendAfterConfirmation());

        assertThrows(ExecutionException.class, () -> sendAfterConfirmation().get(5, TimeUnit.SECONDS));

        UnknownOutcomeSend retry = walletService.getUnknownOutcomeSend().get();
        assertEquals(UnknownOutcomeSend.Phase.OUTCOME_UNKNOWN, retry.phase());
        assertEquals(List.of(CANDIDATE), retry.candidateTxIds());
    }

    // A check found it and the daemon did not hold it, so no text names it until it is listed again
    @Test
    void aPaymentCalledNotSentIsNamedIfTheTransactionWhichTheCheckFoundIsListedAgain() throws Exception {
        UnknownOutcomeSend notSent = settle(UnknownOutcomeSend.Phase.NOT_SENT);
        daemon.listsCandidatesOnlyForTheCheck = false;
        daemon.sendFailure = null;

        assertRefusedAsUnresolved(sendAfterConfirmation());

        UnknownOutcomeSend held = walletService.getUnknownOutcomeSend().get();
        assertTrue(held.id() > notSent.id());
        assertEquals(UnknownOutcomeSend.Phase.OUTCOME_UNKNOWN, held.phase());
        assertEquals(List.of(CANDIDATE), held.candidateTxIds());
        assertEquals("sent_tx_id", sendAfterConfirmation().get(5, TimeUnit.SECONDS));
    }

    // The daemon named the first one as its record, so that one stays known as well
    @Test
    void aRecordedPaymentKeepsItsTransactionWithOneWhichALaterListShows() {
        sendWithRecord();
        daemon.candidates = List.of(payment(OTHER, ADDRESS, AMOUNT));

        assertRefusedAsUnresolved(sendAfterConfirmation(AMOUNT + 1));

        UnknownOutcomeSend recorded = walletService.findSendToConfirm(ADDRESS, AMOUNT).orElseThrow();
        assertEquals(UnknownOutcomeSend.Phase.RECORDED_UNBLOCKED, recorded.phase());
        assertEquals(List.of(OTHER, RECORDED), recorded.knownTxIds());
    }

    @Test
    void aPaymentWhichWasSentStaysSentAfterALaterList() throws Exception {
        daemon.candidates = List.of(payment(CANDIDATE, ADDRESS, AMOUNT));
        UnknownOutcomeSend sent = sendWithUnknownOutcomeAndAwaitSettled();
        assertEquals(UnknownOutcomeSend.Phase.SENT, sent.phase());
        daemon.candidates = List.of(payment(CANDIDATE, ADDRESS, AMOUNT), payment(OTHER, ADDRESS, AMOUNT));
        daemon.sendFailure = MusigdTestErrors.failure(Status.Code.PERMISSION_DENIED, "denied",
                Reason.REASON_WRONG_PASSWORD, Outcome.OUTCOME_NOT_APPLIED_PERMANENT);

        assertThrows(ExecutionException.class, () -> send().get(5, TimeUnit.SECONDS));

        assertEquals(sent, walletService.getUnknownOutcomeSend().get());
    }

    // The question of a send names the payment to confirm and the other settled payments to the same receiver. The list
    // before the send can be the first one which shows a transaction of the other one, so the user confirmed less than
    // the wallet then knows (wallet-state.md, Broadcast failure of a send rule 8).
    @Test
    void aListWhichShowsATransactionOfTheOtherNamedPaymentRefusesTheSend() throws Exception {
        stopTwoPaymentsToOneReceiver();
        daemon.candidates = List.of(payment(OTHER, ADDRESS, AMOUNT + 5));
        long sends = count(SendToAddressRequest.class);

        assertRefusedAsUnresolved(sendAfterTheConfirmationOfItsQuestion(AMOUNT));

        assertEquals(sends, count(SendToAddressRequest.class));
    }

    // The question reads the send to confirm, the other settled sends to the receiver and the last id together
    @Test
    void theQuestionNamesTheSendToConfirmTheOtherSendsAndTheLastId() throws Exception {
        stopTwoPaymentsToOneReceiver();
        UnknownOutcomeSend toConfirm = walletService.findSendToConfirm(ADDRESS, AMOUNT).orElseThrow();

        SendQuestion question = walletService.findSendQuestion(ADDRESS, AMOUNT).orElseThrow();

        assertEquals(toConfirm, question.toConfirm());
        assertEquals(walletService.findOtherSettledSendsTo(ADDRESS, toConfirm), question.others());
        assertFalse(question.others().isEmpty());
        assertEquals(walletService.getLastSendId(), question.lastSendId());
        assertTrue(Stream.concat(Stream.of(question.toConfirm()), question.others().stream())
                .allMatch(send -> send.id() <= question.lastSendId()));
    }

    // The question names the same payments, but a send to another receiver between the question and its confirmation
    // listed a transaction of the other named payment. The confirmation is bound to the question, not to the start of
    // the send, so it does not cover that transaction
    @Test
    void aChangeOfANamedPaymentBetweenTheQuestionAndItsConfirmationRefusesTheSend() throws Exception {
        stopTwoPaymentsToOneReceiver();
        SendQuestion question = walletService.findSendQuestion(ADDRESS, AMOUNT).orElseThrow();
        long lastSendIdOfQuestion = question.lastSendId();
        UnknownOutcomeSend toConfirm = question.toConfirm();
        List<UnknownOutcomeSend> others = question.others();
        daemon.candidates = List.of(payment(OTHER, ADDRESS, AMOUNT + 5));
        long heldId = walletService.findSendToConfirm(OTHER_ADDRESS, AMOUNT).orElseThrow().id();
        assertThrows(ExecutionException.class, () -> sendAfterConfirmation(OTHER_ADDRESS, heldId)
                .get(5, TimeUnit.SECONDS));
        daemon.candidates = List.of();
        assertNotEquals(others, walletService.findOtherSettledSendsTo(ADDRESS, toConfirm),
                "the send to the other receiver changed the other named payment");
        long sends = count(SendToAddressRequest.class);

        assertRefusedAsUnresolved(walletService.sendToAddressAfterConfirmation(Optional.of(PASSWORD), ADDRESS, AMOUNT,
                toConfirm.id(), lastSendIdOfQuestion));

        assertEquals(sends, count(SendToAddressRequest.class));
    }

    // The counterpart of the test above: a send to another receiver between the question and its confirmation ends as
    // a settled send of its own, with an id after the question. The question named no payment to that receiver, so
    // the change does not refuse the confirmed send
    @Test
    void aChangeOfAPaymentToAnotherReceiverBetweenTheQuestionAndItsConfirmationDoesNotRefuseTheSend()
            throws Exception {
        stopTwoPaymentsToOneReceiver();
        SendQuestion question = walletService.findSendQuestion(ADDRESS, AMOUNT).orElseThrow();
        long lastSendIdOfQuestion = question.lastSendId();
        UnknownOutcomeSend toConfirm = question.toConfirm();
        List<UnknownOutcomeSend> others = question.others();
        long heldId = walletService.findSendToConfirm(OTHER_ADDRESS, AMOUNT).orElseThrow().id();
        daemon.sendFailure = storeFailure();
        daemon.candidates = List.of(payment(OTHER, OTHER_ADDRESS, AMOUNT));
        daemon.ready = false;
        assertThrows(ExecutionException.class, () -> sendAfterConfirmation(OTHER_ADDRESS, heldId)
                .get(5, TimeUnit.SECONDS));
        clockNanos.addAndGet(WalletService.SEND_WAIT_LIMIT.toNanos());
        assertTrue(walletService.stopWaitingForUnknownOutcomeSend(walletService.getUnknownOutcomeSend().get()));
        daemon.recover();
        // A settled send which needs confirmation, not a held send which blocks every send for its own reason
        UnknownOutcomeSend toOtherReceiver = walletService.getUnknownOutcomeSend().get();
        assertTrue(toOtherReceiver.isPaymentTo(OTHER_ADDRESS));
        assertTrue(toOtherReceiver.needsConfirmation());
        assertFalse(toOtherReceiver.blocksSend());
        assertTrue(toOtherReceiver.id() > lastSendIdOfQuestion);
        assertTrue(walletService.getLastSendId() > lastSendIdOfQuestion);
        assertEquals(toConfirm.id(), walletService.findSendToConfirm(ADDRESS, AMOUNT).orElseThrow().id());
        assertEquals(others, walletService.findOtherSettledSendsTo(ADDRESS, toConfirm));
        long sends = count(SendToAddressRequest.class);

        walletService.sendToAddressAfterConfirmation(Optional.of(PASSWORD), ADDRESS, AMOUNT, toConfirm.id(),
                lastSendIdOfQuestion).get(5, TimeUnit.SECONDS);

        assertEquals(sends + 1, count(SendToAddressRequest.class));
    }

    @Test
    void aListWhichShowsATransactionOfTheEarlierNamedPaymentRefusesTheSend() throws Exception {
        stopTwoPaymentsToOneReceiver();
        daemon.candidates = List.of(payment(CANDIDATE, ADDRESS, AMOUNT));
        long sends = count(SendToAddressRequest.class);

        assertRefusedAsUnresolved(sendAfterTheConfirmationOfItsQuestion(AMOUNT + 5));

        assertEquals(sends, count(SendToAddressRequest.class));
    }

    // The start caps the id of the question at the last id given, so a confirmation which passes a later id still
    // sees the transaction of a named payment which the list before the send shows
    @Test
    void aQuestionIdAboveTheLastIdIsCappedAtTheStart() throws Exception {
        stopTwoPaymentsToOneReceiver();
        daemon.candidates = List.of(payment(CANDIDATE, ADDRESS, AMOUNT));
        SendQuestion question = walletService.findSendQuestion(ADDRESS, AMOUNT + 5).orElseThrow();
        long sends = count(SendToAddressRequest.class);

        assertRefusedAsUnresolved(walletService.sendToAddressAfterConfirmation(Optional.of(PASSWORD), ADDRESS,
                AMOUNT + 5, question.toConfirm().id(), question.lastSendId() + 100));

        assertEquals(sends, count(SendToAddressRequest.class));
    }

    @Test
    void aListWhichShowsATransactionOfANamedPaymentRefusesASendOfAThirdAmount() throws Exception {
        stopTwoPaymentsToOneReceiver();
        daemon.candidates = List.of(payment(CANDIDATE, ADDRESS, AMOUNT));
        long sends = count(SendToAddressRequest.class);

        assertRefusedAsUnresolved(sendAfterTheConfirmationOfItsQuestion(AMOUNT + 9));

        assertEquals(sends, count(SendToAddressRequest.class));
    }

    // The payment of AMOUNT, stopped without a transaction, and the payment of AMOUNT + 5 which took its place, stopped
    // in the same way: both are settled and need a confirmation
    private void stopTwoPaymentsToOneReceiver() throws Exception {
        UnknownOutcomeSend first = stopAfterAFailedCheck();
        daemon.listFailureAfterSend = null;
        daemon.sendFailure = storeFailure();
        daemon.candidates = List.of();
        daemon.ready = false;
        assertThrows(ExecutionException.class,
                () -> sendAfterConfirmation(AMOUNT + 5, first.id()).get(5, TimeUnit.SECONDS));
        clockNanos.addAndGet(WalletService.SEND_WAIT_LIMIT.toNanos());
        assertTrue(walletService.stopWaitingForUnknownOutcomeSend(walletService.getUnknownOutcomeSend().get()));
        daemon.recover();
        assertEquals(2, walletService.findOtherSettledSendsTo(ADDRESS,
                walletService.findSendToConfirm(ADDRESS, AMOUNT).orElseThrow()).size() + 1);
    }

    private CompletableFuture<String> sendAfterTheConfirmationOfItsQuestion(long amount) {
        long toConfirm = walletService.findSendToConfirm(ADDRESS, amount).orElseThrow().id();
        return sendAfterConfirmation(amount, toConfirm);
    }

    private UnknownOutcomeSend stopAfterAFailedCheck() throws Exception {
        UnknownOutcomeSend failed = block(UnknownOutcomeSend.Phase.CHECK_FAILED);
        clockNanos.addAndGet(WalletService.SEND_WAIT_LIMIT.toNanos());
        assertTrue(walletService.stopWaitingForUnknownOutcomeSend(failed));
        daemon.recover();
        UnknownOutcomeSend stopped = walletService.getUnknownOutcomeSend().get();
        assertEquals(List.of(), stopped.knownTxIds());
        return stopped;
    }

    // Every transaction which was found can be the payment, also one of the earlier send or one which is not listed now
    @Test
    void aStoppedWaitNamesEveryTransactionWhichWasFound() throws Exception {
        settle(UnknownOutcomeSend.Phase.NO_LONGER_TRACKED);
        daemon.before = List.of();
        daemon.listsCandidatesOnlyForTheCheck = true;
        daemon.candidates = List.of(payment(OTHER, ADDRESS, AMOUNT));
        daemon.sendAdvancesClock = Duration.ofSeconds(90);
        daemon.rebroadcastFailure = broadcastFailed();
        assertThrows(ExecutionException.class, () -> sendAfterConfirmation().get(5, TimeUnit.SECONDS));
        assertEquals(UnknownOutcomeSend.Phase.RECORDED, walletService.getUnknownOutcomeSend().get().phase());

        assertTrue(walletService.stopWaitingForUnknownOutcomeSend(walletService.getUnknownOutcomeSend().get()));

        UnknownOutcomeSend stopped = walletService.getUnknownOutcomeSend().get();
        assertEquals(List.of(CANDIDATE, OTHER), stopped.candidateTxIds());
        assertEquals(UnknownOutcomeSend.Phase.OUTCOME_UNKNOWN, stopped.phase(), "the wallet holds one of the two only");
    }

    // A send of unknown outcome just now, whose check ended in the given phase
    private UnknownOutcomeSend block(UnknownOutcomeSend.Phase phase) throws Exception {
        switch (phase) {
            case WAITING_FOR_SYNC -> daemon.ready = false;
            case CHECK_FAILED -> daemon.listFailureAfterSend = Status.DEADLINE_EXCEEDED.asRuntimeException();
            case SEVERAL_CANDIDATES ->
                    daemon.candidates = List.of(payment(CANDIDATE, ADDRESS, AMOUNT), payment(OTHER, ADDRESS, AMOUNT));
            case RECORDED -> {
                daemon.candidates = List.of(payment(CANDIDATE, ADDRESS, AMOUNT));
                daemon.rebroadcastFailure = broadcastFailed();
            }
            default -> throw new IllegalArgumentException(phase.name());
        }
        sendWithUnknownOutcome();
        UnknownOutcomeSend blocked = walletService.getUnknownOutcomeSend().get();
        assertEquals(phase, blocked.phase());
        return blocked;
    }

    // --- A restore from seed words ---

    // The restored wallet does not hold the local records of the lost one, so it cannot tell what became of the payment
    @Test
    void aRestoreEndsTheCheckWithoutAClaimWhatBecameOfThePayment() throws Exception {
        daemon.ready = false;
        sendWithUnknownOutcome();
        assertEquals(UnknownOutcomeSend.Phase.WAITING_FOR_SYNC, walletService.getUnknownOutcomeSend().get().phase());
        clockNanos.addAndGet(Duration.ofSeconds(90).toNanos());
        daemon.ready = true;

        restore();

        assertEquals(UnknownOutcomeSend.Phase.OUTCOME_UNKNOWN, walletService.getUnknownOutcomeSend().get().phase());
        awaitSynced(true);
        assertEquals(UnknownOutcomeSend.Phase.OUTCOME_UNKNOWN, walletService.getUnknownOutcomeSend().get().phase());
    }

    // A lost answer: the daemon may hold the restored wallet, which the next unlock opens
    @Test
    void aRestoreOfUnknownOutcomeEndsTheCheckWithoutAClaimWhatBecameOfThePayment() throws Exception {
        daemon.candidates = List.of(payment(CANDIDATE, ADDRESS, AMOUNT));
        daemon.rebroadcastFailure = broadcastFailed();
        assertEquals(UnknownOutcomeSend.Phase.RECORDED, sendWithUnknownOutcomeAndAwaitSettled().phase());
        daemon.restoreFailure = Status.UNAVAILABLE.asRuntimeException();

        assertThrows(ExecutionException.class, this::restore);

        UnknownOutcomeSend held = walletService.getUnknownOutcomeSend().get();
        assertEquals(UnknownOutcomeSend.Phase.OUTCOME_UNKNOWN, held.phase());
        assertEquals(List.of(CANDIDATE), held.candidateTxIds(), "the transaction which may still confirm");
    }

    // The list before the send, the send and its check were then about two wallets
    @Test
    void aSendWhichWasInFlightAtARestoreIsNeverReportedAsNotSent() throws Exception {
        daemon.holdSend = true;
        CompletableFuture<String> send = send();
        restore();
        awaitSynced(true);
        clockNanos.addAndGet(Duration.ofSeconds(90).toNanos());

        daemon.releaseSend(Status.DEADLINE_EXCEEDED.asRuntimeException());

        assertThrows(ExecutionException.class, () -> send.get(5, TimeUnit.SECONDS));
        UnknownOutcomeSend held = walletService.getUnknownOutcomeSend().get();
        assertNotEquals(UnknownOutcomeSend.Phase.NOT_SENT, held.phase());
        assertTrue(held.mayStillConfirm());
        daemon.sendFailure = null;
        assertRefusedAsUnresolved(send());
        assertEquals("sent_tx_id", sendAfterConfirmation().get(5, TimeUnit.SECONDS));
    }

    @Test
    void aSendWhichWasInFlightAtARestoreOfUnknownOutcomeIsNeverReportedAsNotSent() throws Exception {
        daemon.holdSend = true;
        CompletableFuture<String> send = send();
        daemon.restoreFailure = Status.UNAVAILABLE.asRuntimeException();
        assertThrows(ExecutionException.class, this::restore);
        clockNanos.addAndGet(Duration.ofSeconds(90).toNanos());

        daemon.releaseSend(Status.DEADLINE_EXCEEDED.asRuntimeException());

        assertThrows(ExecutionException.class, () -> send.get(5, TimeUnit.SECONDS));
        assertTrue(walletService.getUnknownOutcomeSend().get().mayStillConfirm());
    }

    @Test
    void aSendWhichWasInFlightAtARefusedRestoreIsChecked() throws Exception {
        daemon.holdSend = true;
        CompletableFuture<String> send = send();
        daemon.restoreFailure = walletExists();
        assertThrows(ExecutionException.class, this::restore);
        clockNanos.addAndGet(Duration.ofSeconds(90).toNanos());

        daemon.releaseSend(Status.DEADLINE_EXCEEDED.asRuntimeException());

        assertThrows(ExecutionException.class, () -> send.get(5, TimeUnit.SECONDS));
        assertEquals(UnknownOutcomeSend.Phase.NOT_SENT, walletService.getUnknownOutcomeSend().get().phase());
    }

    // The daemon may hold the restored wallet already, while its answer is on the way
    @Test
    void aCheckWhichEndsWhileARestoreRunsDoesNotSayThatThePaymentWasNotSent() throws Exception {
        daemon.sendAdvancesClock = Duration.ofSeconds(20);
        sendWithUnknownOutcome();
        assertEquals(UnknownOutcomeSend.Phase.WAITING_FOR_WAIT_LIMIT,
                walletService.getUnknownOutcomeSend().get().phase());
        daemon.holdRestore = true;
        CompletableFuture<WalletService.RestoreResult> restore =
                walletService.restoreWallet(Collections.nCopies(12, "zoo"), PASSWORD);

        runDelayedCheckAfter(Duration.ofSeconds(45));

        assertTrue(walletService.getUnknownOutcomeSend().get().mayStillConfirm());
        daemon.releaseRestore();
        restore.get(5, TimeUnit.SECONDS);
        assertTrue(walletService.getUnknownOutcomeSend().get().mayStillConfirm());
    }

    static Stream<Optional<StatusRuntimeException>> answersOfARestoredWallet() {
        return Stream.of(Optional.empty(), Optional.of(MusigdTestErrors.failure(Status.Code.FAILED_PRECONDITION,
                "already confirmed", Reason.REASON_TX_ALREADY_CONFIRMED, Outcome.OUTCOME_NOT_APPLIED_PERMANENT)));
    }

    // An older payment like it, which the lost wallet did not list: sent or confirmed would end the hold
    @ParameterizedTest
    @MethodSource("answersOfARestoredWallet")
    void aCheckWhichEndsWhileARestoreRunsDoesNotSayThatThePaymentWasMade(Optional<StatusRuntimeException> answer)
            throws Exception {
        daemon.sendAdvancesClock = Duration.ofSeconds(20);
        sendWithUnknownOutcome();
        daemon.holdRestore = true;
        CompletableFuture<WalletService.RestoreResult> restore =
                walletService.restoreWallet(Collections.nCopies(12, "zoo"), PASSWORD);
        daemon.candidates = List.of(payment(OTHER, ADDRESS, AMOUNT));
        daemon.rebroadcastFailure = answer.orElse(null);

        runDelayedCheckAfter(Duration.ofSeconds(45));

        daemon.releaseRestore();
        restore.get(5, TimeUnit.SECONDS);
        UnknownOutcomeSend held = walletService.getUnknownOutcomeSend().get();
        assertEquals(UnknownOutcomeSend.Phase.OUTCOME_UNKNOWN, held.phase());
        assertEquals(List.of(OTHER), held.candidateTxIds());
        daemon.sendFailure = null;
        assertRefusedAsUnresolved(send());
    }

    // The restore can still be refused, and nothing but the check ends the block then
    @Test
    void aCheckWhichFailsWhileARestoreRunsStillBlocksEverySend() throws Exception {
        daemon.sendAdvancesClock = Duration.ofSeconds(20);
        sendWithUnknownOutcome();
        daemon.holdRestore = true;
        CompletableFuture<WalletService.RestoreResult> restore =
                walletService.restoreWallet(Collections.nCopies(12, "zoo"), PASSWORD);
        daemon.listFailureAfterSend = Status.DEADLINE_EXCEEDED.asRuntimeException();

        runDelayedCheckAfter(Duration.ofSeconds(45));

        assertCheckFailed();
        assertRefusedAsUnresolved(send());
        daemon.releaseRestore();
        restore.get(5, TimeUnit.SECONDS);
    }

    // The daemon named its record, so there is nothing to check in another wallet
    @Test
    void aRecordedSendWhichWasInFlightAtARestoreIsHeldWithItsTransaction() throws Exception {
        daemon.holdSend = true;
        CompletableFuture<String> send = send();
        restore();
        awaitSynced(true);

        daemon.releaseSend(recordedSend());

        assertThrows(ExecutionException.class, () -> send.get(5, TimeUnit.SECONDS));
        UnknownOutcomeSend held = walletService.getUnknownOutcomeSend().get();
        assertTrue(held.mayStillConfirm());
        assertEquals(List.of(RECORDED), held.candidateTxIds());
    }

    // The restored wallet held no transaction of the first payment, so only the fact is left that it can still confirm
    @Test
    void aRetryAfterARestoreIsNeverReportedAsNotSent() throws Exception {
        daemon.ready = false;
        sendWithUnknownOutcome();
        daemon.ready = true;
        restore();
        awaitSynced(true);
        UnknownOutcomeSend first = walletService.getUnknownOutcomeSend().get();
        assertEquals(UnknownOutcomeSend.Phase.OUTCOME_UNKNOWN, first.phase());
        assertEquals(List.of(), first.candidateTxIds());
        daemon.sendAdvancesClock = Duration.ofSeconds(90);

        assertThrows(ExecutionException.class, () -> sendAfterConfirmation().get(5, TimeUnit.SECONDS));

        UnknownOutcomeSend retry = walletService.getUnknownOutcomeSend().get();
        assertTrue(retry.id() > first.id());
        assertEquals(UnknownOutcomeSend.Phase.OUTCOME_UNKNOWN, retry.phase(), "no more is known of the first one");
    }

    // The restored wallet can list the transaction of the lost one only after the retry left
    @Test
    void aPaymentWhichTheRestoredWalletFindsDoesNotSettleAParkedRetry() throws Exception {
        daemon.ready = false;
        sendWithUnknownOutcome();
        daemon.ready = true;
        restore();
        awaitSynced(true);
        // The report after the restore is not the one of the check
        requests.clear();
        daemon.sendAdvancesClock = Duration.ofSeconds(20);
        daemon.candidates = List.of(payment(CANDIDATE, ADDRESS, AMOUNT));
        daemon.listsCandidatesOnlyForTheCheck = true;

        assertThrows(ExecutionException.class, () -> sendAfterConfirmation().get(5, TimeUnit.SECONDS));

        assertEquals(UnknownOutcomeSend.Phase.WAITING_FOR_WAIT_LIMIT, walletService.getUnknownOutcomeSend().get().phase());
        assertTrue(daemon.rebroadcastTxIds.isEmpty());
    }

    // The check which waited is the only one which saw the transaction
    @Test
    void aTransactionFoundDuringTheWaitLimitIsNamedIfItIsGoneAfterIt() throws Exception {
        daemon.ready = false;
        sendWithUnknownOutcome();
        daemon.ready = true;
        restore();
        awaitSynced(true);
        // The report after the restore is not the one of the check
        requests.clear();
        daemon.sendAdvancesClock = Duration.ofSeconds(20);
        daemon.candidates = List.of(payment(CANDIDATE, ADDRESS, AMOUNT));
        daemon.listsCandidatesOnlyForTheCheck = true;
        assertThrows(ExecutionException.class, () -> sendAfterConfirmation().get(5, TimeUnit.SECONDS));
        daemon.candidates = List.of();

        runDelayedCheckAfter(Duration.ofSeconds(45));

        UnknownOutcomeSend held = walletService.getUnknownOutcomeSend().get();
        assertEquals(UnknownOutcomeSend.Phase.OUTCOME_UNKNOWN, held.phase());
        assertEquals(List.of(CANDIDATE), held.candidateTxIds());
    }

    @Test
    void aRefusedRestoreChangesNothing() throws Exception {
        daemon.candidates = List.of(payment(CANDIDATE, ADDRESS, AMOUNT));
        daemon.rebroadcastFailure = broadcastFailed();
        UnknownOutcomeSend recorded = sendWithUnknownOutcomeAndAwaitSettled();
        daemon.restoreFailure = walletExists();

        assertThrows(ExecutionException.class, this::restore);

        assertEquals(recorded, walletService.getUnknownOutcomeSend().get());
    }

    // The proof that the lost wallet had not sent it stays one
    @Test
    void aRestoreDoesNotChangeASettledSend() throws Exception {
        UnknownOutcomeSend settled = settle(UnknownOutcomeSend.Phase.NOT_SENT);

        restore();

        assertEquals(settled, walletService.getUnknownOutcomeSend().get());
    }

    // --- The timer of the check ---

    @Test
    void theShutdownCancelsACheckWhichWaits() throws Exception {
        daemon.sendAdvancesClock = Duration.ofSeconds(20);
        sendWithUnknownOutcome();
        assertEquals(1, delayedTasks.size());

        walletService.shutdown().get(5, TimeUnit.SECONDS);

        assertEquals(List.of(), delayedTasks);
    }

    @Test
    void aCheckWhichEndsAfterTheShutdownSchedulesNoFurtherOne() throws Exception {
        daemon.sendAdvancesClock = Duration.ofSeconds(20);
        daemon.holdReadyAfterSend = true;
        sendWithUnknownOutcome();
        walletService.stopWaitingSendCheck();

        daemon.releaseReady(true);

        assertEquals(UnknownOutcomeSend.Phase.WAITING_FOR_WAIT_LIMIT, walletService.getUnknownOutcomeSend().get().phase());
        assertEquals(List.of(), delayedTasks);
    }

    // The first sync holds the wallet lock, so a check would only time out: it starts once the wallet is synced
    @Test
    void theCheckStartsOnlyAfterTheFirstSync() throws Exception {
        daemon.candidates = List.of(payment(CANDIDATE, ADDRESS, AMOUNT));
        daemon.ready = false;

        sendWithUnknownOutcome();

        assertEquals(UnknownOutcomeSend.Phase.WAITING_FOR_SYNC, walletService.getUnknownOutcomeSend().get().phase());
        assertTrue(daemon.rebroadcastTxIds.isEmpty());
        CompletableFuture<UnknownOutcomeSend> settled = firstAnswer();
        assertFalse(settled.isDone());

        daemon.ready = true;
        walletService.refreshState().get(5, TimeUnit.SECONDS);

        assertEquals(UnknownOutcomeSend.Phase.SENT, settled.get(5, TimeUnit.SECONDS).phase());
    }

    // --- Secrets in logs (secrets-in-logs.md rule 1 holds at any level) ---

    @Test
    void noSendAndNoCheckLogsThePassword() throws Exception {
        Logger logger = (Logger) LoggerFactory.getLogger("bisq.wallet");
        Level formerLevel = logger.getLevel();
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        logger.setLevel(Level.TRACE);
        try {
            daemon.sendFailure = Status.INTERNAL.withDescription("echo " + PASSWORD).asRuntimeException();
            daemon.rebroadcastFailure = txNotFound();
            daemon.candidates = List.of(payment(CANDIDATE, ADDRESS, AMOUNT));
            assertEquals(UnknownOutcomeSend.Phase.NOT_SENT, sendWithUnknownOutcomeAndAwaitSettled().phase());
            daemon.sendFailure = MusigdTestErrors.failure(Status.Code.PERMISSION_DENIED, "wrong password " + PASSWORD,
                    Reason.REASON_WRONG_PASSWORD, Outcome.OUTCOME_NOT_APPLIED_PERMANENT);
            assertThrows(ExecutionException.class, () -> sendAfterConfirmation().get(5, TimeUnit.SECONDS));
            daemon.listFailureAfterSend = Status.UNAVAILABLE.asRuntimeException();
            assertThrows(ExecutionException.class, () -> sendAfterConfirmation().get(5, TimeUnit.SECONDS));
        } finally {
            logger.setLevel(formerLevel);
            logger.detachAppender(appender);
        }

        assertFalse(appender.list.isEmpty());
        for (ILoggingEvent event : appender.list) {
            StringBuilder text = new StringBuilder(event.getFormattedMessage());
            for (IThrowableProxy cause = event.getThrowableProxy(); cause != null; cause = cause.getCause()) {
                text.append(' ').append(cause.getMessage());
            }
            assertFalse(text.toString().contains(PASSWORD), text.toString());
        }
    }

    // --- Helpers ---

    private CompletableFuture<String> send() {
        return send(walletService);
    }

    private static CompletableFuture<String> send(WalletService walletService) {
        return walletService.sendToAddress(Optional.of(PASSWORD), ADDRESS, AMOUNT);
    }

    // The send which the user confirmed after they saw the held one
    private CompletableFuture<String> sendAfterConfirmation() {
        return sendAfterConfirmation(AMOUNT);
    }

    // The question is asked right before its confirmation, so the last id of a settled send is read here
    private CompletableFuture<String> sendAfterConfirmation(long amount, long confirmed) {
        return walletService.sendToAddressAfterConfirmation(Optional.of(PASSWORD), ADDRESS, amount, confirmed,
                walletService.getLastSendId());
    }

    // Another payment, which the user confirmed after they saw the given one
    private CompletableFuture<String> sendAfterConfirmation(String address, long confirmed) {
        return walletService.sendToAddressAfterConfirmation(Optional.of(PASSWORD), address, AMOUNT, confirmed,
                walletService.getLastSendId());
    }

    private CompletableFuture<String> sendAfterConfirmation(long amount) {
        return sendAfterConfirmation(amount, walletService.getUnknownOutcomeSend().get().id());
    }

    // A send of unknown outcome whose check ended in the given settled phase
    private UnknownOutcomeSend settle(UnknownOutcomeSend.Phase phase) throws Exception {
        daemon.candidates = List.of(payment(CANDIDATE, ADDRESS, AMOUNT));
        boolean notSent = phase == UnknownOutcomeSend.Phase.NOT_SENT;
        daemon.rebroadcastFailure = notSent ? txNotFound() : notPending();
        // A payment which the daemon does not hold is not in a later list
        daemon.listsCandidatesOnlyForTheCheck = notSent;
        UnknownOutcomeSend settled = sendWithUnknownOutcomeAndAwaitSettled();
        assertEquals(phase, settled.phase());
        return settled;
    }

    // Case (b) of the decision: STORE_FAILURE without a txid, maybe applied
    private void sendWithUnknownOutcome() {
        if (daemon.sendFailure == null) {
            daemon.sendFailure = storeFailure();
        }
        ExecutionException failure = assertThrows(ExecutionException.class, () -> send().get(5, TimeUnit.SECONDS));
        assertTrue(WalletCallOutcome.isUnknown(failure.getCause()), "the send has an unknown outcome");
    }

    // The daemon recorded the first send of a payment, but could not broadcast it
    private UnknownOutcomeSend sendWithRecord() {
        daemon.sendFailure = recordedSend();
        assertThrows(ExecutionException.class, () -> send().get(5, TimeUnit.SECONDS));
        UnknownOutcomeSend held = walletService.getUnknownOutcomeSend().get();
        assertNotNull(held);
        return held;
    }

    @SuppressWarnings("unchecked")
    private static <T extends Throwable> void throwUnchecked(Throwable throwable) throws T {
        throw (T) throwable;
    }

    private UnknownOutcomeSend sendWithUnknownOutcomeAndAwaitSettled() throws Exception {
        sendWithUnknownOutcome();
        return awaitSettled();
    }

    private UnknownOutcomeSend sendAndAwaitSettled() throws Exception {
        assertThrows(ExecutionException.class, () -> send().get(5, TimeUnit.SECONDS));
        return awaitSettled();
    }

    private UnknownOutcomeSend awaitSettled() throws Exception {
        return firstAnswer().get(5, TimeUnit.SECONDS);
    }

    private CompletableFuture<UnknownOutcomeSend> firstAnswer() {
        CompletableFuture<UnknownOutcomeSend> answer = new CompletableFuture<>();
        walletService.getUnknownOutcomeSend().addObserver(send -> {
            if (send != null && send.phase().isAnswered()) {
                answer.complete(send);
            }
        });
        return answer;
    }

    private void restore() throws Exception {
        walletService.restoreWallet(Collections.nCopies(12, "zoo"), PASSWORD).get(5, TimeUnit.SECONDS);
    }

    private static StatusRuntimeException walletExists() {
        return MusigdTestErrors.failure(Status.Code.ALREADY_EXISTS, "exists", Reason.REASON_WALLET_ALREADY_EXISTS,
                Outcome.OUTCOME_NOT_APPLIED_PERMANENT);
    }

    private void assertCheckFailed() {
        UnknownOutcomeSend held = walletService.getUnknownOutcomeSend().get();
        assertNotNull(held);
        assertEquals(UnknownOutcomeSend.Phase.CHECK_FAILED, held.phase());
        assertTrue(held.blocksSend());
        assertTrue(held.failure().isPresent());
        assertThrows(ExecutionException.class, () -> send().get(5, TimeUnit.SECONDS), "Send stays disabled");
    }

    private void runDelayedCheckAfter(Duration duration) {
        clockNanos.addAndGet(duration.toNanos());
        assertEquals(1, delayedTasks.size());
        delayedTasks.remove(0).task().run();
    }

    private void assertNoLongerTracked() {
        UnknownOutcomeSend held = walletService.getUnknownOutcomeSend().get();
        assertEquals(UnknownOutcomeSend.Phase.NO_LONGER_TRACKED, held.phase());
        assertEquals(List.of(CANDIDATE), held.candidateTxIds(), "the transaction which may still confirm");
    }

    private static void assertRefusedAsUnresolved(CompletableFuture<String> send) {
        ExecutionException refused = assertThrows(ExecutionException.class, () -> send.get(5, TimeUnit.SECONDS));
        WalletException walletException = assertInstanceOf(WalletException.class, refused.getCause());
        assertEquals(WalletException.Reason.SEND_UNRESOLVED, walletException.getReason());
        assertFalse(WalletCallOutcome.isUnknown(walletException));
    }

    private static StatusRuntimeException storeFailure() {
        return MusigdTestErrors.failure(Status.Code.INTERNAL, "store failure",
                Reason.REASON_STORE_FAILURE, Outcome.OUTCOME_MAYBE_APPLIED);
    }

    private static StatusRuntimeException broadcastFailed() {
        return MusigdTestErrors.failure(Status.Code.INTERNAL, "node not reachable",
                ErrorDetail.newBuilder().setReason(Reason.REASON_BROADCAST_FAILED)
                        .setOutcome(Outcome.OUTCOME_MAYBE_APPLIED).setTxid(CANDIDATE).build());
    }

    // The daemon recorded the send, but could not broadcast it
    private static StatusRuntimeException recordedSend() {
        return MusigdTestErrors.failure(Status.Code.INTERNAL, "broadcast failed",
                ErrorDetail.newBuilder().setReason(Reason.REASON_BROADCAST_FAILED)
                        .setOutcome(Outcome.OUTCOME_MAYBE_APPLIED).setTxid(RECORDED).build());
    }

    private static StatusRuntimeException notPending() {
        return MusigdTestErrors.failure(Status.Code.FAILED_PRECONDITION, "not pending", Reason.REASON_ILLEGAL_STATE,
                Outcome.OUTCOME_NOT_APPLIED_PERMANENT);
    }

    private static StatusRuntimeException txNotFound() {
        return MusigdTestErrors.failure(Status.Code.NOT_FOUND, "transaction not found",
                Reason.REASON_TX_NOT_FOUND, Outcome.OUTCOME_NOT_APPLIED_PERMANENT);
    }

    private Optional<WalletException.Reason> failureReason() {
        return walletService.getUnknownOutcomeSend().get().failure()
                .flatMap(WalletCallOutcome::findWalletException)
                .map(WalletException::getReason);
    }

    private long count(Class<?> type) {
        return requests.stream().filter(type::isInstance).count();
    }

    private int indexOf(Class<?> type) {
        List<Object> snapshot = new ArrayList<>(requests);
        for (int i = 0; i < snapshot.size(); i++) {
            if (type.isInstance(snapshot.get(i))) {
                return i;
            }
        }
        return -1;
    }

    private void awaitSynced(boolean expected) throws InterruptedException {
        long deadline = System.currentTimeMillis() + 5_000;
        while (walletService.getWalletSynced().get() != expected && System.currentTimeMillis() < deadline) {
            Thread.sleep(20);
        }
        assertEquals(expected, walletService.getWalletSynced().get());
    }

    private static Transaction confirmed(Transaction transaction) {
        return transaction.toBuilder().setNumConfirmations(1).build();
    }

    private static Transaction payment(String txId, String address, long value) {
        return Transaction.newBuilder()
                .setTxId(txId)
                .addOutputs(TransactionOutput.newBuilder().setValue(value)
                        .setAddress(PubAddressInfo.newBuilder().setAddress(address)))
                .setAmount(value)
                .build();
    }

    // The daemon's answers which the check reads. The list before the send is `before`; after a send it adds
    // `candidates`, as the daemon may have recorded the payment.
    private class ScriptedWallet extends WalletGrpc.WalletImplBase {
        private volatile boolean open = true;
        private volatile boolean ready = true;
        private volatile List<Transaction> before = List.of(payment(EARLIER, "bcrt1qsomeoneelse", AMOUNT));
        private volatile List<Transaction> candidates = List.of();
        // How many lists of the check do not show the candidates yet, as the daemon records them later
        private volatile int candidatesAfterCheckLists;
        private volatile Duration checkListAdvancesClock = Duration.ZERO;
        // The list before a later send does not show the candidates, for example as the wallet no longer tracks them
        private volatile boolean listsCandidatesOnlyForTheCheck;
        private volatile boolean sent;
        private volatile StatusRuntimeException sendFailure;
        private volatile Duration sendAdvancesClock = Duration.ZERO;
        private volatile boolean closeWalletAtSend;
        private volatile StatusRuntimeException listFailureBeforeSend;
        private volatile StatusRuntimeException addressesFailure;
        private volatile StatusRuntimeException listFailureAfterSend;
        private volatile StatusRuntimeException rebroadcastFailure;
        private volatile StatusRuntimeException restoreFailure;
        private volatile boolean holdRestore;
        private volatile StreamObserver<RestoreWalletResponse> heldRestore;
        private volatile boolean rebroadcastHeld;
        private volatile StreamObserver<RebroadcastTransactionResponse> heldRebroadcast;
        private volatile StatusRuntimeException readyFailureAfterSend;
        // The next report after the send is answered by releaseReady
        private volatile boolean holdReadyAfterSend;
        private volatile StreamObserver<IsWalletReadyResponse> heldReady;
        private volatile boolean holdSend;
        private volatile StreamObserver<SendToAddressResponse> heldSend;
        // The next list is answered by releaseList
        private volatile boolean holdList;
        private volatile Runnable heldList;
        private final List<String> rebroadcastTxIds = new CopyOnWriteArrayList<>();
        private final List<Long> listDeadlines = new CopyOnWriteArrayList<>();

        @Override
        public void openOrCreateWallet(OpenOrCreateWalletRequest request,
                                       StreamObserver<OpenOrCreateWalletResponse> responseObserver) {
            requests.add(request);
            open = true;
            reply(responseObserver, OpenOrCreateWalletResponse.newBuilder().setSuccess(true).build());
        }

        @Override
        public void restoreWallet(RestoreWalletRequest request, StreamObserver<RestoreWalletResponse> responseObserver) {
            requests.add(request);
            if (restoreFailure != null) {
                responseObserver.onError(restoreFailure);
                return;
            }
            open = true;
            if (holdRestore) {
                heldRestore = responseObserver;
                return;
            }
            reply(responseObserver, RestoreWalletResponse.newBuilder().build());
        }

        @Override
        public void isWalletReady(IsWalletReadyRequest request, StreamObserver<IsWalletReadyResponse> responseObserver) {
            requests.add(request);
            if (sent && readyFailureAfterSend != null) {
                responseObserver.onError(readyFailureAfterSend);
            } else if (sent && holdReadyAfterSend) {
                holdReadyAfterSend = false;
                heldReady = responseObserver;
            } else {
                replyReady(responseObserver, open && ready);
            }
        }

        private void replyReady(StreamObserver<IsWalletReadyResponse> responseObserver, boolean walletReady) {
            reply(responseObserver, IsWalletReadyResponse.newBuilder()
                    .setOpen(open).setExists(true).setReady(walletReady).build());
        }

        @Override
        public void getBalance(GetBalanceRequest request, StreamObserver<GetBalanceResponse> responseObserver) {
            requests.add(request);
            if (notOpen(responseObserver)) {
                return;
            }
            reply(responseObserver, GetBalanceResponse.newBuilder().setBalance(1000).build());
        }

        @Override
        public void sendToAddress(SendToAddressRequest request, StreamObserver<SendToAddressResponse> responseObserver) {
            requests.add(request);
            sent = true;
            clockNanos.addAndGet(sendAdvancesClock.toNanos());
            if (closeWalletAtSend) {
                open = false;
            }
            if (holdSend) {
                heldSend = responseObserver;
                return;
            }
            if (sendFailure != null) {
                responseObserver.onError(sendFailure);
                return;
            }
            reply(responseObserver, SendToAddressResponse.newBuilder().setTxId("sent_tx_id").build());
        }

        @Override
        public void listTransactions(ListTransactionsRequest request,
                                     StreamObserver<ListTransactionsResponse> responseObserver) {
            requests.add(request);
            listDeadlines.add(Context.current().getDeadline().timeRemaining(TimeUnit.SECONDS));
            if (holdList) {
                holdList = false;
                heldList = () -> answerList(responseObserver);
                return;
            }
            answerList(responseObserver);
        }

        private void answerList(StreamObserver<ListTransactionsResponse> responseObserver) {
            if (sent) {
                if (listFailureAfterSend != null) {
                    responseObserver.onError(listFailureAfterSend);
                    return;
                }
            } else if (listFailureBeforeSend != null) {
                responseObserver.onError(listFailureBeforeSend);
                return;
            }
            if (notOpen(responseObserver)) {
                return;
            }
            List<Transaction> listed = new ArrayList<>(before);
            if (sent && isListOfTheCheck()) {
                clockNanos.addAndGet(checkListAdvancesClock.toNanos());
                if (candidatesAfterCheckLists > 0) {
                    candidatesAfterCheckLists--;
                    reply(responseObserver, ListTransactionsResponse.newBuilder().addAllTransactions(listed).build());
                    return;
                }
            }
            if (sent && (isListOfTheCheck() || !listsCandidatesOnlyForTheCheck)) {
                listed.addAll(candidates);
            }
            reply(responseObserver, ListTransactionsResponse.newBuilder().addAllTransactions(listed).build());
        }

        @Override
        public void getWalletAddresses(GetWalletAddressesRequest request,
                                       StreamObserver<GetWalletAddressesResponse> responseObserver) {
            requests.add(request);
            if (addressesFailure != null) {
                responseObserver.onError(addressesFailure);
                return;
            }
            if (notOpen(responseObserver)) {
                return;
            }
            reply(responseObserver, GetWalletAddressesResponse.newBuilder().build());
        }

        @Override
        public void listUtxos(ListUtxosRequest request, StreamObserver<ListUtxosResponse> responseObserver) {
            requests.add(request);
            reply(responseObserver, ListUtxosResponse.newBuilder().build());
        }

        @Override
        public void rebroadcastTransaction(RebroadcastTransactionRequest request,
                                           StreamObserver<RebroadcastTransactionResponse> responseObserver) {
            requests.add(request);
            rebroadcastTxIds.add(request.getTxId());
            if (rebroadcastHeld) {
                heldRebroadcast = responseObserver;
                return;
            }
            if (rebroadcastFailure != null) {
                responseObserver.onError(rebroadcastFailure);
                return;
            }
            reply(responseObserver, RebroadcastTransactionResponse.newBuilder().addBroadcastTxIds(request.getTxId()).build());
        }

        // Sends are accepted and the wallet is listed from now on
        private void recover() {
            ready = true;
            sendFailure = null;
            listFailureAfterSend = null;
            candidates = List.of();
        }

        private void releaseSend(StatusRuntimeException failure) {
            holdSend = false;
            heldSend.onError(failure);
        }

        private void releaseRestore() {
            reply(heldRestore, RestoreWalletResponse.newBuilder().build());
        }

        private void releaseRebroadcast(StatusRuntimeException failure) {
            heldRebroadcast.onError(failure);
        }

        private void releaseReady(boolean walletReady) {
            replyReady(heldReady, walletReady);
        }

        private void releaseList() {
            heldList.run();
        }

        // The check asks for the list right after the wallet report; the refresh after a send asks for the balance first
        private boolean isListOfTheCheck() {
            return requests.size() > 1 && requests.get(requests.size() - 2) instanceof IsWalletReadyRequest;
        }

        private boolean notOpen(StreamObserver<?> responseObserver) {
            if (open) {
                return false;
            }
            responseObserver.onError(MusigdTestErrors.failure(Status.Code.FAILED_PRECONDITION, "wallet is not open",
                    Reason.REASON_WALLET_NOT_OPEN, Outcome.OUTCOME_NOT_APPLIED_RETRYABLE));
            return true;
        }

        private <T> void reply(StreamObserver<T> responseObserver, T response) {
            responseObserver.onNext(response);
            responseObserver.onCompleted();
        }
    }
}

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

import bisq.common.monetary.Coin;
import bisq.common.mu_sig.MusigdOutcome;
import bisq.common.observable.Pin;
import bisq.musigd.protobuf.Outcome;
import bisq.musigd.protobuf.Reason;
import bisq.persistence.PersistableStoreFileManager;
import bisq.persistence.PersistenceService;
import bisq.wallet.musigd.MusigdTestErrors;
import bisq.wallet.protobuf.ChangePasswordRequest;
import bisq.wallet.protobuf.ChangePasswordResponse;
import bisq.wallet.protobuf.GetBalanceRequest;
import bisq.wallet.protobuf.GetBalanceResponse;
import bisq.wallet.protobuf.GetSeedWordsRequest;
import bisq.wallet.protobuf.GetSeedWordsResponse;
import bisq.wallet.protobuf.GetUnusedAddressRequest;
import bisq.wallet.protobuf.GetUnusedAddressResponse;
import bisq.wallet.protobuf.IsWalletReadyRequest;
import bisq.wallet.protobuf.IsWalletReadyResponse;
import bisq.wallet.protobuf.GetWalletAddressesRequest;
import bisq.wallet.protobuf.GetWalletAddressesResponse;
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
import bisq.wallet.protobuf.SubscribeWalletEventsRequest;
import bisq.wallet.protobuf.TransactionOutput;
import bisq.wallet.protobuf.Utxo;
import bisq.wallet.protobuf.WalletEvent;
import bisq.wallet.protobuf.WalletGrpc;
import bisq.wallet.receive_address.ReceiveAddressEntry;
import bisq.wallet.vo.BalanceBreakdown;
import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.classic.spi.IThrowableProxy;
import ch.qos.logback.core.read.ListAppender;
import io.grpc.ManagedChannel;
import io.grpc.Server;
import io.grpc.Status;
import io.grpc.StatusRuntimeException;
import io.grpc.inprocess.InProcessChannelBuilder;
import io.grpc.inprocess.InProcessServerBuilder;
import io.grpc.stub.ServerCallStreamObserver;
import io.grpc.stub.StreamObserver;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.junit.jupiter.api.io.TempDir;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.lang.management.ManagementFactory;
import java.lang.management.ThreadInfo;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

// The real WalletService against an in-process daemon stand-in: what goes into the requests, what comes out of
// the responses.
class WalletServiceGrpcTest {
    @TempDir
    private Path tempDirPath;

    private final List<Object> requests = new CopyOnWriteArrayList<>();
    private final List<String> unusedAddresses = new ArrayList<>();
    private final RecordingWallet daemon = new RecordingWallet();
    private Server server;
    private ManagedChannel channel;
    private WalletGrpcClient client;
    private PersistenceService persistenceService;
    private WalletService walletService;
    private WalletService pollingService;
    private final List<Runnable> reconnectTasks = new CopyOnWriteArrayList<>();
    // The clock of the streaming services; it moves only when a test moves it
    private final AtomicLong clockNanos = new AtomicLong();

    @BeforeEach
    void setUp() throws Exception {
        String serverName = InProcessServerBuilder.generateName();
        server = InProcessServerBuilder.forName(serverName)
                .directExecutor()
                .addService(daemon)
                .build()
                .start();
        channel = InProcessChannelBuilder.forName(serverName).directExecutor().build();
        client = new WalletGrpcClient(channel);
        client.initialize();
        persistenceService = new PersistenceService(tempDirPath);
        walletService = new WalletService(new WalletService.Config(true, false), persistenceService, client);
    }

    // The store writes asynchronously and JUnit fails when a write still creates files in the temp dir after the test.
    // A write queued now completes after all earlier ones.
    @AfterEach
    void tearDown() {
        if (pollingService != null) {
            pollingService.shutdown().join();
        }
        persistenceService.persistAllClients().join();
        channel.shutdownNow();
        server.shutdownNow();
    }

    @Test
    void openOrCreateWalletSendsThePassword() throws ExecutionException, InterruptedException {
        walletService.openOrCreateWallet("Wallet-Pa55!").get();

        assertEquals("Wallet-Pa55!", ((OpenOrCreateWalletRequest) requests.get(0)).getPassword());
    }

    // BI-13: the restored wallet is recorded and open, and its seed backup counts as verified
    @Test
    void restoreWalletSendsTheWordsAndThePasswordAndOpensTheWallet() throws ExecutionException, InterruptedException {
        walletService.initialize().get();
        daemon.walletOpen = false;
        List<String> words = Collections.nCopies(12, "zoo");

        WalletService.RestoreResult result = walletService.restoreWallet(words, "Wallet-Pa55!").get();

        RestoreWalletRequest request = (RestoreWalletRequest) requests.get(0);
        assertEquals(words, request.getSeedWordsList());
        assertEquals("Wallet-Pa55!", request.getPassword());
        assertFalse(result.importedKeysRestored());
        assertEquals(WalletService.State.OPEN, walletService.getState().get());
        assertTrue(walletService.getSeedBackupVerified().get());
        awaitStoredWalletRecord();
        assertTrue(isWalletRecordStored());
    }

    @Test
    void restoreWalletOverAnExistingWalletFailsAndRecordsNothing() throws Exception {
        daemon.reportsWalletDirectory = true;
        daemon.walletOpen = false;
        walletService.initialize().get();
        assertEquals(WalletService.State.NOT_SET_UP, walletService.getState().get());
        daemon.restoreFailure = Status.ALREADY_EXISTS.withDescription("a wallet exists");

        ExecutionException failure = assertThrows(ExecutionException.class,
                () -> walletService.restoreWallet(Collections.nCopies(12, "zoo"), "Wallet-Pa55!").get());

        WalletException walletException = assertInstanceOf(WalletException.class, failure.getCause());
        assertEquals(WalletException.Reason.WALLET_ALREADY_EXISTS, walletException.getReason());
        persistenceService.persistAllClients().join();
        assertFalse(isWalletRecordStored());
        assertFalse(walletService.getSeedBackupVerified().get());
        // The probe after the refusal shows the wallet of the daemon
        awaitState(WalletService.State.LOCKED);
    }

    // One restore at a time: a second restore while the first runs is not sent; after the first ended, one is sent again
    @Test
    void aSecondRestoreWhileOneRunsIsNotSent() throws Exception {
        daemon.walletOpen = false;
        walletService.initialize().get();
        daemon.holdRestoreReply = true;
        List<String> words = Collections.nCopies(12, "zoo");
        CompletableFuture<WalletService.RestoreResult> first = walletService.restoreWallet(words, "Wallet-Pa55!");

        ExecutionException failure = assertThrows(ExecutionException.class,
                () -> walletService.restoreWallet(words, "Wallet-Pa55!").get());

        WalletException walletException = assertInstanceOf(WalletException.class, failure.getCause());
        assertEquals(WalletException.Reason.RESTORE_IN_PROGRESS, walletException.getReason());
        assertEquals(1, requests.stream().filter(RestoreWalletRequest.class::isInstance).count());
        daemon.holdRestoreReply = false;
        daemon.heldRestoreReply.onError(Status.ALREADY_EXISTS.withDescription("a wallet exists").asRuntimeException());
        assertThrows(ExecutionException.class, first::get);

        daemon.restoreFailure = Status.ALREADY_EXISTS.withDescription("a wallet exists");
        assertThrows(ExecutionException.class, () -> walletService.restoreWallet(words, "Wallet-Pa55!").get());
        assertEquals(2, requests.stream().filter(RestoreWalletRequest.class::isInstance).count());
    }

    // A lost answer may hide a done restore: the probe after the failure shows the wallet which the daemon now holds
    @Test
    void aRestoreWhoseAnswerIsLostShowsTheRestoredWallet() throws Exception {
        daemon.reportsWalletDirectory = true;
        daemon.walletOpen = false;
        daemon.walletOnDisk = false;
        walletService.initialize().get();
        assertEquals(WalletService.State.NOT_SET_UP, walletService.getState().get());
        daemon.restoreAnswerLost = true;

        ExecutionException failure = assertThrows(ExecutionException.class,
                () -> walletService.restoreWallet(Collections.nCopies(12, "zoo"), "Wallet-Pa55!").get());

        WalletException walletException = assertInstanceOf(WalletException.class, failure.getCause());
        assertEquals(WalletException.Reason.DAEMON_UNAVAILABLE, walletException.getReason());
        assertEquals(Optional.empty(), walletException.getDaemonOutcome());
        awaitState(WalletService.State.OPEN);
    }

    // No log line of a restore names a seed word or the password, whatever the result, also not in a logged cause
    @Test
    void noRestoreLogsTheWordsOrThePassword() throws Exception {
        // Words of the seed word form which no log text of the app uses by chance, so a match is a leak
        List<String> words = List.of("zebra", "walnut", "oyster", "jaguar", "giraffe", "ketchup", "pudding", "quiz",
                "lizard", "mushroom", "penguin", "dolphin");
        String password = "Restore-Pa55!";
        Logger logger = (Logger) LoggerFactory.getLogger("bisq.wallet");
        Level formerLevel = logger.getLevel();
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        logger.setLevel(Level.TRACE);
        try {
            daemon.walletOpen = false;
            walletService.initialize().get();
            List<Status> failures = List.of(
                    Status.INVALID_ARGUMENT.withDescription("unknown word: " + words.get(3)),
                    Status.ALREADY_EXISTS.withDescription("a wallet exists"));
            for (Status restoreFailure : failures) {
                daemon.restoreFailure = restoreFailure;
                assertThrows(ExecutionException.class, () -> walletService.restoreWallet(words, password).get());
            }
            daemon.restoreFailure = null;
            assertThrows(ExecutionException.class,
                    () -> walletService.restoreWallet(List.of(words.get(0), words.get(1)), password).get());
            daemon.restoreAnswerLost = true;
            assertThrows(ExecutionException.class, () -> walletService.restoreWallet(words, password).get());
            daemon.restoreAnswerLost = false;
            walletService.restoreWallet(words, password).get();
            persistenceService.persistAllClients().join();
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
            assertFalse(text.toString().contains(password), text.toString());
            for (String word : words) {
                assertFalse(text.toString().matches("(?s).*\\b" + word + "\\b.*"), word + " in: " + text);
            }
        }
    }

    // BU-29: both passwords reach the daemon; the wallet stays open with its record and seed backup flag
    @Test
    void aPasswordChangeSendsBothPasswordsAndKeepsTheWalletAsItIs() throws Exception {
        openWallet();
        boolean seedBackupVerified = walletService.getSeedBackupVerified().get();

        walletService.changePassword("Wallet-Pa55!", "Wallet-Pa55!new").get();

        ChangePasswordRequest request = requests.stream()
                .filter(ChangePasswordRequest.class::isInstance)
                .map(ChangePasswordRequest.class::cast)
                .findFirst()
                .orElseThrow();
        assertEquals("Wallet-Pa55!", request.getOldPassword());
        assertEquals("Wallet-Pa55!new", request.getNewPassword());
        assertEquals(WalletService.State.OPEN, walletService.getState().get());
        assertEquals(seedBackupVerified, walletService.getSeedBackupVerified().get());
        awaitStoredWalletRecord();
        assertTrue(isWalletRecordStored());
    }

    // The desktop decides by the reason and the daemon's outcome, so the service passes both on unchanged
    @Test
    void aFailedPasswordChangePassesTheReasonOnAndKeepsTheWalletOpen() throws Exception {
        openWallet();
        Map<StatusRuntimeException, WalletException.Reason> failures = Map.of(
                MusigdTestErrors.failure(Status.Code.PERMISSION_DENIED, "wrong password",
                        Reason.REASON_WRONG_PASSWORD, Outcome.OUTCOME_NOT_APPLIED_PERMANENT),
                WalletException.Reason.WRONG_PASSWORD,
                MusigdTestErrors.failure(Status.Code.INVALID_ARGUMENT, "weak password",
                        Reason.REASON_WEAK_PASSWORD, Outcome.OUTCOME_NOT_APPLIED_PERMANENT),
                WalletException.Reason.INVALID_REQUEST,
                MusigdTestErrors.failure(Status.Code.UNAVAILABLE, "store locked",
                        Reason.REASON_STORE_LOCKED, Outcome.OUTCOME_NOT_APPLIED_RETRYABLE),
                WalletException.Reason.DAEMON_UNAVAILABLE,
                Status.DEADLINE_EXCEEDED.asRuntimeException(), WalletException.Reason.CALL_TIMED_OUT,
                Status.UNAVAILABLE.asRuntimeException(), WalletException.Reason.DAEMON_UNAVAILABLE,
                Status.INTERNAL.asRuntimeException(), WalletException.Reason.DAEMON_ERROR);

        for (Map.Entry<StatusRuntimeException, WalletException.Reason> failure : failures.entrySet()) {
            daemon.changePasswordFailure = failure.getKey();

            ExecutionException thrown = assertThrows(ExecutionException.class,
                    () -> walletService.changePassword("Wallet-Pa55!", "Wallet-Pa55!new").get());

            WalletException walletException = assertInstanceOf(WalletException.class, thrown.getCause());
            assertEquals(failure.getValue(), walletException.getReason(), failure.getKey().getStatus().toString());
            // A failure which means that the daemon state changed is answered with a probe; the wallet is still open
            awaitState(WalletService.State.OPEN);
        }
    }

    // When neither key of a failed re-key proves, musigd 0a07b80 closes the wallet and fails with STORE_FAILURE,
    // maybe applied. The app must not keep showing an open wallet: it asks the daemon at once, shows the unlock, and the
    // wallet opens with the password which the file is on, the old or the new one (password-protection.md, Change of
    // the wallet password).
    @ParameterizedTest
    @ValueSource(strings = {"Wallet-Pa55!", "Wallet-Pa55!new"})
    void aPasswordChangeWhichClosedTheWalletLeadsToTheUnlockWhichOpensWithEitherPassword(String password)
            throws Exception {
        daemon.reportsWalletDirectory = true;
        openWallet();
        daemon.changePasswordFailure = MusigdTestErrors.failure(Status.Code.INTERNAL, "the wallet could not be stored",
                Reason.REASON_STORE_FAILURE, Outcome.OUTCOME_MAYBE_APPLIED);
        daemon.changePasswordFailureClosesTheWallet = true;
        daemon.openingPasswords = Set.of("Wallet-Pa55!", "Wallet-Pa55!new");

        ExecutionException thrown = assertThrows(ExecutionException.class,
                () -> walletService.changePassword("Wallet-Pa55!", "Wallet-Pa55!new").get());

        WalletException walletException = assertInstanceOf(WalletException.class, thrown.getCause());
        assertEquals(Optional.of(MusigdOutcome.MAYBE_APPLIED), walletException.getDaemonOutcome());
        awaitState(WalletService.State.LOCKED);
        // The user tries what they know; a third password changes nothing
        assertThrows(ExecutionException.class,
                () -> walletService.openOrCreateWallet("Wallet-Pa55!other").get(5, TimeUnit.SECONDS));
        assertEquals(WalletService.State.LOCKED, walletService.getState().get());

        walletService.openOrCreateWallet(password).get(5, TimeUnit.SECONDS);

        assertEquals(WalletService.State.OPEN, walletService.getState().get());
    }

    // The old key proved: musigd reopened the wallet with it, so the probe finds it open
    @Test
    void aPasswordChangeWhoseOldKeyProvedKeepsTheWalletOpenAfterTheProbe() throws Exception {
        daemon.reportsWalletDirectory = true;
        openWallet();
        daemon.changePasswordFailure = MusigdTestErrors.failure(Status.Code.INTERNAL, "the wallet could not be stored",
                Reason.REASON_STORE_FAILURE, Outcome.OUTCOME_MAYBE_APPLIED);
        requests.clear();
        List<WalletService.State> states = new CopyOnWriteArrayList<>();
        Pin pin = walletService.getState().addObserver(states::add);

        assertThrows(ExecutionException.class,
                () -> walletService.changePassword("Wallet-Pa55!", "Wallet-Pa55!new").get());

        awaitRequest(IsWalletReadyRequest.class);
        walletService.refreshState().get(5, TimeUnit.SECONDS);
        pin.unbind();
        assertEquals(Set.of(WalletService.State.OPEN), Set.copyOf(states), "never shown as locked");
    }

    // musigd answers a refusal with an error; a success flag of false must not read as a changed password
    @Test
    void aPasswordChangeAnsweredWithoutSuccessHasAnUnknownOutcome() throws Exception {
        openWallet();
        daemon.changePasswordUnsuccessful = true;

        ExecutionException thrown = assertThrows(ExecutionException.class,
                () -> walletService.changePassword("Wallet-Pa55!", "Wallet-Pa55!new").get());

        WalletException walletException = assertInstanceOf(WalletException.class, thrown.getCause());
        assertEquals(WalletException.Reason.DAEMON_ERROR, walletException.getReason());
        assertEquals(Optional.empty(), walletException.getDaemonOutcome());
    }

    // No log line and no error of a password change names a password, whatever the result, also when the daemon
    // quotes the request in its description
    @Test
    void noPasswordChangeLogsOrReportsAPassword() throws Exception {
        String oldPassword = "Old-Pa55word!";
        String newPassword = "New-Pa55word!";
        Logger logger = (Logger) LoggerFactory.getLogger("bisq.wallet");
        Level formerLevel = logger.getLevel();
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        // secrets-in-logs.md rule 1 holds at any level
        logger.setLevel(Level.TRACE);
        List<Throwable> errors = new ArrayList<>();
        try {
            openWallet();
            String echo = "old " + oldPassword + ", new " + newPassword;
            List<StatusRuntimeException> failures = List.of(
                    MusigdTestErrors.failure(Status.Code.PERMISSION_DENIED, "wrong password " + oldPassword,
                            Reason.REASON_WRONG_PASSWORD, Outcome.OUTCOME_NOT_APPLIED_PERMANENT),
                    MusigdTestErrors.failure(Status.Code.INVALID_ARGUMENT, "weak password " + newPassword,
                            Reason.REASON_WEAK_PASSWORD, Outcome.OUTCOME_NOT_APPLIED_PERMANENT),
                    MusigdTestErrors.failure(Status.Code.INTERNAL, echo,
                            Reason.REASON_INTERNAL_ERROR, Outcome.OUTCOME_MAYBE_APPLIED),
                    Status.UNAVAILABLE.withDescription(echo).asRuntimeException(),
                    Status.DEADLINE_EXCEEDED.withDescription(echo).asRuntimeException(),
                    Status.INTERNAL.withDescription(echo).asRuntimeException(),
                    Status.UNKNOWN.withDescription(echo).asRuntimeException());
            for (StatusRuntimeException failure : failures) {
                daemon.changePasswordFailure = failure;
                ExecutionException thrown = assertThrows(ExecutionException.class,
                        () -> walletService.changePassword(oldPassword, newPassword).get());
                errors.add(thrown.getCause());
                awaitState(WalletService.State.OPEN);
            }
            daemon.changePasswordFailure = null;
            daemon.changePasswordUnsuccessful = true;
            errors.add(assertThrows(ExecutionException.class,
                    () -> walletService.changePassword(oldPassword, newPassword).get()).getCause());
            daemon.changePasswordUnsuccessful = false;
            walletService.changePassword(oldPassword, newPassword).get();
            persistenceService.persistAllClients().join();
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
            assertFalse(text.toString().contains(oldPassword), text.toString());
            assertFalse(text.toString().contains(newPassword), text.toString());
        }
        for (Throwable error : errors) {
            WalletException walletException = assertInstanceOf(WalletException.class, error);
            assertFalse(walletException.getDetail().orElse("").contains(oldPassword));
            assertFalse(walletException.getDetail().orElse("").contains(newPassword));
            for (Throwable t = walletException; t != null; t = t.getCause()) {
                assertFalse(String.valueOf(t.getMessage()).contains(oldPassword), t.getClass().getName());
                assertFalse(String.valueOf(t.getMessage()).contains(newPassword), t.getClass().getName());
            }
        }
    }

    @Test
    void malformedSeedWordsNeverReachTheDaemon() {
        ExecutionException failure = assertThrows(ExecutionException.class,
                () -> walletService.restoreWallet(List.of("zoo", "zoo"), "Wallet-Pa55!").get());

        WalletException walletException = assertInstanceOf(WalletException.class, failure.getCause());
        assertEquals(WalletException.Reason.INVALID_REQUEST, walletException.getReason());
        assertTrue(requests.stream().noneMatch(RestoreWalletRequest.class::isInstance));
    }

    @Test
    void getSeedWordsSendsThePassword() throws ExecutionException, InterruptedException {
        List<String> seedWords = walletService.getSeedWords("Wallet-Pa55!").get();

        assertEquals("Wallet-Pa55!", ((GetSeedWordsRequest) requests.get(0)).getPassword());
        assertEquals(List.of("word1", "word2"), seedWords);
    }

    @Test
    void sendToAddressWrapsTheAddressAndSendsThePassphrase() throws ExecutionException, InterruptedException {
        String txId = walletService.sendToAddress(Optional.of("Wallet-Pa55!"), "bcrt1qreceiver", 1234L).get();

        // The transactions are listed first, for the check of a send of unknown outcome
        assertInstanceOf(ListTransactionsRequest.class, requests.get(0));
        SendToAddressRequest request = firstRequest(SendToAddressRequest.class);
        assertEquals("Wallet-Pa55!", request.getPassphrase());
        assertEquals("bcrt1qreceiver", request.getAddress().getAddress());
        assertEquals(1234L, request.getAmount());
        assertEquals("sent_tx_id", txId);
    }

    @Test
    void aFeeRateGoesOutOnlyWhenGiven() throws ExecutionException, InterruptedException {
        walletService.sendToAddress(Optional.of("Wallet-Pa55!"), "bcrt1qreceiver", 1234L, OptionalLong.of(750L)).get();
        walletService.sendToAddress(Optional.of("Wallet-Pa55!"), "bcrt1qreceiver", 1234L).get();

        List<SendToAddressRequest> sends = requests.stream()
                .filter(SendToAddressRequest.class::isInstance)
                .map(SendToAddressRequest.class::cast)
                .toList();
        SendToAddressRequest withFeeRate = sends.get(0);
        SendToAddressRequest withoutFeeRate = sends.get(1);
        assertTrue(withFeeRate.hasFeeRatePerKwu());
        assertEquals(750L, withFeeRate.getFeeRatePerKwu());
        assertFalse(withoutFeeRate.hasFeeRatePerKwu());
    }

    @Test
    void requestBalanceKeepsTheSpendableTotalAndPublishesTheBreakdown() throws ExecutionException, InterruptedException {
        Coin total = walletService.requestBalance().get();

        assertEquals(2000L, total.getValue());
        assertEquals(Coin.asBtcFromValue(2000), walletService.getBalance().get());
        assertEquals(new BalanceBreakdown(2000, 1500, 500, 7, 3, 40), walletService.getBalanceBreakdown().get());
    }

    @Test
    void utxosSayWhetherTheDaemonReservedThemForATrade() throws ExecutionException, InterruptedException {
        List<bisq.wallet.vo.Utxo> utxos = walletService.listUtxos().get();

        assertTrue(utxos.get(0).isLocked());
        assertFalse(utxos.get(1).isLocked());
    }

    @Test
    void rebroadcastTransactionSendsTheTxIdAndRefreshesTheTransactions() throws Exception {
        openWallet();
        requests.clear();

        List<String> broadcast = walletService.rebroadcastTransaction("tx_to_rebroadcast").get();

        assertEquals(List.of("parent_tx", "tx_to_rebroadcast"), broadcast);
        assertEquals("tx_to_rebroadcast", requests.stream()
                .filter(RebroadcastTransactionRequest.class::isInstance)
                .map(RebroadcastTransactionRequest.class::cast)
                .findFirst().orElseThrow().getTxId());
        awaitRequest(ListTransactionsRequest.class);
    }

    @Test
    void anAbsentPassphraseIsSentEmpty() throws ExecutionException, InterruptedException {
        walletService.sendToAddress(Optional.empty(), "bcrt1qreceiver", 1234L).get();

        assertEquals("", firstRequest(SendToAddressRequest.class).getPassphrase());
    }

    @Test
    void getUnusedAddressStoresTheAddressOnce() throws ExecutionException, InterruptedException {
        unusedAddresses.add("bcrt1qfirst");
        unusedAddresses.add("bcrt1qfirst");

        ReceiveAddressEntry first = walletService.getUnusedAddress().get();
        ReceiveAddressEntry again = walletService.getUnusedAddress().get();

        assertEquals("bcrt1qfirst", first.getAddress());
        assertSame(first, again);
        assertEquals(Optional.of(first), walletService.findReceiveAddressEntry("bcrt1qfirst"));
    }

    @Test
    void createReceiveAddressKeepsTheNoteOfAnAddressTheDaemonHandsOutAgain() throws ExecutionException, InterruptedException {
        unusedAddresses.add("bcrt1qcycled");
        unusedAddresses.add("bcrt1qcycled");
        ReceiveAddressEntry first = walletService.createReceiveAddress().get();
        walletService.updateReceiveAddress(first, Optional.of("rent"));

        ReceiveAddressEntry again = walletService.createReceiveAddress().get();

        assertEquals("bcrt1qcycled", again.getAddress());
        assertEquals(Optional.of("rent"), again.getNote());
    }

    @Test
    void requestWalletAddressesUnwrapsTheAddresses() throws ExecutionException, InterruptedException {
        var addresses = walletService.requestWalletAddresses().get();

        assertTrue(addresses.contains("bcrt1qone"));
        assertTrue(addresses.contains("bcrt1qtwo"));
        assertEquals(2, addresses.size());
    }

    // The daemon serves one transaction: an output to a foreign address, one without address, one to the wallet address bcrt1qone
    @Test
    void listedTransactionsMarkTheOutputsPaidToWalletAddresses() throws ExecutionException, InterruptedException {
        List<bisq.wallet.vo.Transaction> transactions = walletService.listTransactions().get();

        assertEquals(List.of(false, false, true), ownership(transactions.get(0)));
    }

    @Test
    void publishedTransactionsMarkTheOutputsPaidToWalletAddresses() throws ExecutionException, InterruptedException {
        walletService.requestTransactions().get();

        assertEquals(List.of(false, false, true), ownership(walletService.getTransactions().iterator().next()));
    }

    @Test
    void theAddressesAreRequestedAfterTheTransactionList() throws ExecutionException, InterruptedException {
        walletService.requestTransactions().get();

        assertEquals(2, requests.size());
        assertInstanceOf(ListTransactionsRequest.class, requests.get(0));
        assertInstanceOf(GetWalletAddressesRequest.class, requests.get(1));
    }

    @Test
    void aFailedTransactionListSkipsTheAddressRequest() {
        daemon.failure = Status.INTERNAL;

        assertThrows(ExecutionException.class, () -> walletService.requestTransactions().get());

        assertTrue(requests.stream().noneMatch(GetWalletAddressesRequest.class::isInstance));
    }

    @Test
    void aFailedAddressRequestKeepsThePublishedTransactions() throws ExecutionException, InterruptedException {
        walletService.requestTransactions().get();
        daemon.transactionId = "tx2";
        daemon.addressesFailure = Status.INTERNAL;

        assertThrows(ExecutionException.class, () -> walletService.requestTransactions().get());

        assertEquals(List.of("tx1"), walletService.getTransactions().stream().map(bisq.wallet.vo.Transaction::getTxId).toList());
    }

    @Test
    void outputsAndUtxosWithoutAStandardAddressHaveAnEmptyAddress() throws ExecutionException, InterruptedException {
        List<bisq.wallet.vo.Transaction> transactions = walletService.listTransactions().get();
        List<bisq.wallet.vo.Utxo> utxos = walletService.listUtxos().get();

        assertEquals("bcrt1qpaid", transactions.get(0).getOutputs().get(0).getAddress());
        assertEquals("", transactions.get(0).getOutputs().get(1).getAddress());
        assertEquals("bcrt1qowned", utxos.get(0).getAddress());
        assertEquals("", utxos.get(1).getAddress());
    }

    @Test
    void aNewInstallIsNotSetUpAndOnlyAsksWhetherTheDaemonHasAWallet() throws ExecutionException, InterruptedException {
        walletService.initialize().get();
        walletService.refreshState().get();

        assertEquals(WalletService.State.NOT_SET_UP, walletService.getState().get());
        assertTrue(requests.stream().allMatch(IsWalletReadyRequest.class::isInstance));
    }

    @Test
    void aWalletWhichTheDaemonNoLongerFindsIsMissing() throws ExecutionException, InterruptedException {
        openWallet();
        daemon.reportsWalletDirectory = true;
        daemon.walletOpen = false;
        daemon.walletOnDisk = false;

        walletService.refreshState().get();

        assertEquals(WalletService.State.MISSING, walletService.getState().get());
    }

    @Test
    void aMissingWalletIsNotCreatedAgain() throws Exception {
        openWallet();
        daemon.reportsWalletDirectory = true;
        daemon.walletOpen = false;
        daemon.walletOnDisk = false;
        requests.clear();

        ExecutionException exception = assertThrows(ExecutionException.class,
                () -> walletService.openOrCreateWallet("Wallet-Pa55!").get());

        WalletException walletException = assertInstanceOf(WalletException.class, exception.getCause());
        assertEquals(WalletException.Reason.WALLET_MISSING, walletException.getReason());
        assertFalse(requests.stream().anyMatch(OpenOrCreateWalletRequest.class::isInstance));
        assertFalse(daemon.walletOnDisk);
        awaitState(WalletService.State.MISSING);
    }

    @Test
    void aWalletOnTheDaemonWithoutALocalRecordIsLocked() throws ExecutionException, InterruptedException {
        walletService.initialize().get();
        daemon.reportsWalletDirectory = true;
        daemon.walletOpen = false;

        walletService.refreshState().get();

        assertEquals(WalletService.State.LOCKED, walletService.getState().get());
    }

    @Test
    void anEmptyWalletDirectoryWithoutALocalRecordIsNotSetUp() throws ExecutionException, InterruptedException {
        walletService.initialize().get();
        daemon.reportsWalletDirectory = true;
        daemon.walletOpen = false;
        daemon.walletOnDisk = false;

        walletService.refreshState().get();

        assertEquals(WalletService.State.NOT_SET_UP, walletService.getState().get());
    }

    @Test
    void theSetupCreatesAWalletInAnEmptyWalletDirectory() throws ExecutionException, InterruptedException {
        walletService.initialize().get();
        daemon.reportsWalletDirectory = true;
        daemon.walletOpen = false;
        daemon.walletOnDisk = false;

        walletService.openOrCreateWallet("Wallet-Pa55!").get();

        assertTrue(daemon.walletOnDisk);
        assertEquals(WalletService.State.OPEN, walletService.getState().get());
    }

    @Test
    void aWalletWhichTheDaemonReportsClosedIsLockedWithoutABalanceCall() throws ExecutionException, InterruptedException {
        openWallet();
        daemon.reportsWalletDirectory = true;
        daemon.walletOpen = false;
        requests.clear();

        walletService.refreshState().get();

        assertEquals(WalletService.State.LOCKED, walletService.getState().get());
        assertFalse(requests.stream().anyMatch(GetBalanceRequest.class::isInstance));
    }

    @Test
    void aWalletWhichTheDaemonReportsOpenIsOpenWhileItSyncs() throws ExecutionException, InterruptedException {
        openWallet();
        daemon.reportsWalletDirectory = true;
        daemon.ready = false;

        walletService.refreshState().get();

        assertEquals(WalletService.State.OPEN, walletService.getState().get());
    }

    @Test
    void anOpenWalletWhoseDatabaseWasRemovedStaysOpenAndWarns() throws ExecutionException, InterruptedException {
        openWallet();
        daemon.reportsWalletDirectory = true;
        daemon.walletOnDisk = false;

        walletService.refreshState().get();

        assertEquals(WalletService.State.OPEN, walletService.getState().get());
        assertTrue(walletService.getWalletDatabaseRemoved().get());

        daemon.walletOnDisk = true;
        walletService.refreshState().get();

        assertFalse(walletService.getWalletDatabaseRemoved().get());
    }

    // BI-24: an open wallet which has not completed its first sync, for example after a restore, reports it
    @Test
    void anOpenWalletWhichSyncsReportsIt() throws ExecutionException, InterruptedException {
        openWallet();
        daemon.reportsWalletDirectory = true;
        daemon.ready = false;

        walletService.refreshState().get();

        assertEquals(WalletService.State.OPEN, walletService.getState().get());
        assertTrue(walletService.getWalletSyncing().get());

        daemon.ready = true;
        walletService.refreshState().get();

        assertFalse(walletService.getWalletSyncing().get());
    }

    // A failed IsWalletReady call says nothing about the sync, so the hint is hidden (HenrikJannsen-r2-4)
    @Test
    void aFailedReportHidesTheSyncHint() throws ExecutionException, InterruptedException {
        openWallet();
        daemon.reportsWalletDirectory = true;
        daemon.ready = false;
        walletService.refreshState().get();
        assertTrue(walletService.getWalletSyncing().get());

        daemon.failure = Status.UNAVAILABLE;
        walletService.refreshState().get();

        assertFalse(walletService.getWalletSyncing().get());
    }

    // BI-24: the trades wait for a report that the wallet completed its sync, and an unknown value is no such report
    @Test
    void aFailedReportKeepsTheWalletNotSynced() throws ExecutionException, InterruptedException {
        openWallet();
        daemon.reportsWalletDirectory = true;
        daemon.ready = false;
        walletService.refreshState().get();
        assertFalse(walletService.getWalletSynced().get());

        daemon.failure = Status.UNAVAILABLE;
        walletService.refreshState().get();

        assertFalse(walletService.getWalletSynced().get());
    }

    // BI-24: a failed call is an unknown value, also after a report of the completed sync, for example while musigd
    // restarts and may have lost its wallet (wallet-state.md rule 9)
    @Test
    void aFailedReportMakesASyncedWalletNotSynced() throws ExecutionException, InterruptedException {
        openWallet();
        daemon.reportsWalletDirectory = true;
        daemon.ready = true;
        walletService.refreshState().get();
        assertTrue(walletService.getWalletSynced().get());

        daemon.failure = Status.UNAVAILABLE;
        walletService.refreshState().get();

        assertFalse(walletService.getWalletSynced().get());
    }

    // BI-24: musigd forgets its open wallet at a restart, so the report of the old daemon process says nothing about the
    // new one. The wallet counts as not synced at once and the new daemon is asked (wallet-state.md rule 9)
    @Test
    void aNewDaemonInstanceMarksTheWalletNotSyncedUntilTheNewDaemonReports() throws Exception {
        openWallet();
        daemon.reportsWalletDirectory = true;
        daemon.ready = true;
        walletService.refreshState().get();
        assertTrue(walletService.getWalletSynced().get());
        daemon.holdWalletReadyReply = true;

        CompletableFuture<Void> report = walletService.onDaemonInstanceChanged();

        assertFalse(walletService.getWalletSynced().get());
        awaitHeldWalletReadyReply();
        daemon.heldWalletReadyReply.onNext(IsWalletReadyResponse.newBuilder()
                .setOpen(true).setExists(true).setReady(true).build());
        daemon.heldWalletReadyReply.onCompleted();
        report.get(5, TimeUnit.SECONDS);
        assertTrue(walletService.getWalletSynced().get());
        assertEquals(WalletService.State.OPEN, walletService.getState().get());
    }

    // An answer of the old daemon process which arrives after the change must not mark the wallet synced again
    @Test
    void aReportOfTheOldDaemonInstanceDoesNotMarkTheWalletSynced() throws Exception {
        openWallet();
        daemon.reportsWalletDirectory = true;
        daemon.ready = true;
        walletService.refreshState().get();
        daemon.holdWalletReadyReply = true;
        CompletableFuture<Void> reportOfOldDaemon = walletService.refreshState();
        awaitHeldWalletReadyReply();
        StreamObserver<IsWalletReadyResponse> replyOfOldDaemon = daemon.heldWalletReadyReply;

        CompletableFuture<Void> reportOfNewDaemon = walletService.onDaemonInstanceChanged();
        long deadline = System.currentTimeMillis() + 5_000;
        while (daemon.heldWalletReadyReply == replyOfOldDaemon && System.currentTimeMillis() < deadline) {
            Thread.sleep(20);
        }
        StreamObserver<IsWalletReadyResponse> replyOfNewDaemon = daemon.heldWalletReadyReply;
        assertNotSame(replyOfOldDaemon, replyOfNewDaemon, "The new daemon was not asked within 5 s");
        // The answer of the old daemon process arrives first
        replyOfOldDaemon.onNext(IsWalletReadyResponse.newBuilder().setOpen(true).setExists(true).setReady(true).build());
        replyOfOldDaemon.onCompleted();
        reportOfOldDaemon.get(5, TimeUnit.SECONDS);
        assertFalse(walletService.getWalletSynced().get());

        // The new daemon process has not opened the wallet
        replyOfNewDaemon.onNext(IsWalletReadyResponse.newBuilder().setOpen(false).setExists(true).setReady(false).build());
        replyOfNewDaemon.onCompleted();
        reportOfNewDaemon.get(5, TimeUnit.SECONDS);

        assertFalse(walletService.getWalletSynced().get());
        assertEquals(WalletService.State.LOCKED, walletService.getState().get());
    }

    // The other order: the new daemon process answered, and a late answer of the old one must not overwrite it
    @Test
    void aLateReportOfTheOldDaemonInstanceDoesNotOverwriteTheReportOfTheNewOne() throws Exception {
        openWallet();
        daemon.reportsWalletDirectory = true;
        daemon.ready = true;
        walletService.refreshState().get();
        daemon.holdWalletReadyReply = true;
        CompletableFuture<Void> reportOfOldDaemon = walletService.refreshState();
        awaitHeldWalletReadyReply();
        StreamObserver<IsWalletReadyResponse> replyOfOldDaemon = daemon.heldWalletReadyReply;
        daemon.holdWalletReadyReply = false;
        // The new daemon process has not opened the wallet
        daemon.walletOpen = false;

        walletService.onDaemonInstanceChanged().get(5, TimeUnit.SECONDS);
        assertFalse(walletService.getWalletSynced().get());
        assertEquals(WalletService.State.LOCKED, walletService.getState().get());
        replyOfOldDaemon.onNext(IsWalletReadyResponse.newBuilder().setOpen(true).setExists(true).setReady(true).build());
        replyOfOldDaemon.onCompleted();
        reportOfOldDaemon.get(5, TimeUnit.SECONDS);

        assertFalse(walletService.getWalletSynced().get());
        assertEquals(WalletService.State.LOCKED, walletService.getState().get());
    }

    // The reset at a new daemon instance waits for the service lock while a poll answer is applied under it. The reset
    // must still change the flag to false: the trade service resumes the setups only on a change back to synced, so a
    // dropped reset would hold them without a log line. The answers are applied on the thread which completes them,
    // and the service lock is reentrant, so the test thread applies the poll answer while it holds the lock
    @Test
    void aPollAnswerAppliedWhileTheResetWaitsForTheLockDoesNotDropTheReset() throws Exception {
        List<CompletableFuture<IsWalletReadyResponse>> asked = new CopyOnWriteArrayList<>();
        WalletGrpcClient answeredByTheTest = new WalletGrpcClient(channel) {
            @Override
            public CompletableFuture<IsWalletReadyResponse> isWalletReady() {
                CompletableFuture<IsWalletReadyResponse> answer = new CompletableFuture<>();
                asked.add(answer);
                return answer;
            }
        };
        WalletService service = new WalletService(new WalletService.Config(true, false), persistenceService,
                answeredByTheTest);
        IsWalletReadyResponse synced = IsWalletReadyResponse.newBuilder()
                .setOpen(true).setExists(true).setReady(true).build();
        CompletableFuture<Void> firstReport = service.refreshState();
        asked.get(0).complete(synced);
        firstReport.get(5, TimeUnit.SECONDS);
        assertTrue(service.getWalletSynced().get());
        List<Boolean> reported = new CopyOnWriteArrayList<>();
        Pin reportedPin = service.getWalletSynced().addObserver(reported::add);

        Thread reset = new Thread(service::onDaemonInstanceChanged, "reset");
        synchronized (service) {
            reset.start();
            awaitWaitingForLockOf(reset, Thread.currentThread());
            CompletableFuture<Void> poll = service.refreshState();
            asked.get(1).complete(synced);
            poll.get(5, TimeUnit.SECONDS);
        }
        reset.join(TimeUnit.SECONDS.toMillis(10));

        assertFalse(reset.isAlive(), "The reset did not finish within 10 s");
        assertEquals(3, asked.size(), "The reset did not ask the daemon again");
        assertEquals(List.of(true, false), reported);
        assertFalse(service.getWalletSynced().get());
        reportedPin.unbind();
    }

    // A failed ask after a new daemon instance stays fail closed, and the poll asks again without a user action
    @Test
    void aFailedReportAfterANewDaemonInstanceKeepsTheWalletNotSyncedUntilThePollAsksAgain() throws Exception {
        WalletService polling = pollingService(Duration.ofMillis(50));
        polling.initialize().get();
        polling.startPolling();
        polling.openOrCreateWallet("Wallet-Pa55!").get();
        daemon.reportsWalletDirectory = true;
        awaitWalletSynced(polling, true);
        daemon.failure = Status.UNAVAILABLE;

        polling.onDaemonInstanceChanged().get(5, TimeUnit.SECONDS);
        assertFalse(polling.getWalletSynced().get());
        daemon.failure = null;

        awaitWalletSynced(polling, true);
        // The poll applies the wallet report and the state in separate calls, so the state can follow a moment later
        awaitState(polling, WalletService.State.OPEN);
    }

    // BI-24: the event stream of a daemon which stops drops at once, up to one GetInfo poll before the trade service sees
    // a restarted instance. The report counts as unknown until the daemon answers again (wallet-state.md rule 9)
    @Test
    void aLostEventStreamMarksTheWalletNotSyncedUntilTheDaemonAnswersAgain() throws Exception {
        WalletService streaming = openStreamingService(Duration.ofHours(1));
        daemon.reportsWalletDirectory = true;
        StreamObserver<WalletEvent> events = awaitEventSubscriber(1);
        events.onNext(WalletEvent.newBuilder()
                .setSequence(1)
                .setBalanceChanged(true)
                .setBalance(GetBalanceResponse.newBuilder().setBalance(4321))
                .build());
        awaitBalance(streaming, 4321);
        streaming.refreshState().get(5, TimeUnit.SECONDS);
        assertTrue(streaming.getWalletSynced().get());
        daemon.holdWalletReadyReply = true;

        events.onError(Status.UNAVAILABLE.asRuntimeException());

        awaitHeldWalletReadyReply();
        assertFalse(streaming.getWalletSynced().get());
        daemon.heldWalletReadyReply.onNext(IsWalletReadyResponse.newBuilder()
                .setOpen(true).setExists(true).setReady(true).build());
        daemon.heldWalletReadyReply.onCompleted();
        awaitWalletSynced(streaming, true);
    }

    // A restart of musigd usually fires both signals: the stream drops at once, and GetInfo reports the new instance up
    // to one poll later. Each resets the report and asks again, also when the answer to the first probe said synced
    // (wallet-state.md rule 9)
    @Test
    void aLostEventStreamAndThenANewDaemonInstanceEachResetTheReport() throws Exception {
        WalletService streaming = openStreamingService(Duration.ofHours(1));
        daemon.reportsWalletDirectory = true;
        StreamObserver<WalletEvent> events = awaitEventSubscriber(1);
        events.onNext(WalletEvent.newBuilder()
                .setSequence(1)
                .setBalanceChanged(true)
                .setBalance(GetBalanceResponse.newBuilder().setBalance(4321))
                .build());
        awaitBalance(streaming, 4321);
        streaming.refreshState().get(5, TimeUnit.SECONDS);
        List<Boolean> reported = new CopyOnWriteArrayList<>();
        Pin reportedPin = streaming.getWalletSynced().addObserver(reported::add);
        assertEquals(List.of(true), reported);

        events.onError(Status.UNAVAILABLE.asRuntimeException());
        long deadline = System.currentTimeMillis() + 5_000;
        while (reported.size() < 3 && System.currentTimeMillis() < deadline) {
            Thread.sleep(20);
        }
        assertEquals(List.of(true, false, true), reported, "The probe after the lost stream did not answer within 5 s");

        streaming.onDaemonInstanceChanged().get(5, TimeUnit.SECONDS);

        assertEquals(List.of(true, false, true, false, true), reported);
        reportedPin.unbind();
    }

    // The daemon refuses the stream until the wallet is open, and an older daemon has none, so the failure of a stream
    // which never delivered says nothing about the daemon
    @Test
    void aStreamWhichNeverDeliveredLeavesTheWalletReport() throws Exception {
        WalletService streaming = openStreamingService(Duration.ofHours(1));
        daemon.reportsWalletDirectory = true;
        StreamObserver<WalletEvent> events = awaitEventSubscriber(1);
        streaming.refreshState().get(5, TimeUnit.SECONDS);
        assertTrue(streaming.getWalletSynced().get());
        requests.clear();

        events.onError(Status.FAILED_PRECONDITION.withDescription("wallet not open").asRuntimeException());

        // The stream schedules its retry after it decided about the lost stream
        long deadline = System.currentTimeMillis() + 5_000;
        while (reconnectTasks.isEmpty() && System.currentTimeMillis() < deadline) {
            Thread.sleep(20);
        }
        assertEquals(1, reconnectTasks.size());
        assertTrue(streaming.getWalletSynced().get());
        assertTrue(requests.stream().noneMatch(IsWalletReadyRequest.class::isInstance));
    }

    @Test
    void aReportOfTheCompletedSyncMarksTheOpenWalletSynced() throws ExecutionException, InterruptedException {
        openWallet();
        daemon.reportsWalletDirectory = true;
        daemon.ready = true;

        walletService.refreshState().get();

        assertEquals(WalletService.State.OPEN, walletService.getState().get());
        assertTrue(walletService.getWalletSynced().get());
    }

    // The open asks for the report itself, so a synced wallet does not wait for the next poll
    @Test
    void theOpenOfAWalletAsksWhetherItIsSynced() throws Exception {
        daemon.reportsWalletDirectory = true;
        daemon.walletOnDisk = false;
        daemon.walletOpen = false;
        walletService.initialize().get();
        assertEquals(WalletService.State.NOT_SET_UP, walletService.getState().get());
        assertFalse(walletService.getWalletSynced().get());

        walletService.openOrCreateWallet("Wallet-Pa55!").get();

        long deadline = System.currentTimeMillis() + 5_000;
        while (!walletService.getWalletSynced().get() && System.currentTimeMillis() < deadline) {
            Thread.sleep(20);
        }
        assertEquals(WalletService.State.OPEN, walletService.getState().get());
        assertTrue(walletService.getWalletSynced().get());
    }

    // The state can still be OPEN and synced from a wallet which the daemon lost at a restart. The restored wallet
    // starts to scan, so it is not synced until the daemon says so.
    @Test
    void aRestoredWalletIsNotSyncedUntilTheDaemonReportsIt() throws Exception {
        openWallet();
        daemon.reportsWalletDirectory = true;
        daemon.ready = true;
        walletService.refreshState().get();
        assertTrue(walletService.getWalletSynced().get());
        daemon.walletOpen = false;
        daemon.ready = false;
        daemon.holdWalletReadyReply = true;

        walletService.restoreWallet(Collections.nCopies(12, "zoo"), "Wallet-Pa55!").get();

        assertEquals(WalletService.State.OPEN, walletService.getState().get());
        assertFalse(walletService.getWalletSynced().get());
        awaitHeldWalletReadyReply();
        daemon.heldWalletReadyReply.onNext(IsWalletReadyResponse.newBuilder().setOpen(true).setReady(false).build());
        daemon.heldWalletReadyReply.onCompleted();
        // The answer is applied asynchronously; the syncing hint shows when it was
        long deadline = System.currentTimeMillis() + 5_000;
        while (!walletService.getWalletSyncing().get() && System.currentTimeMillis() < deadline) {
            Thread.sleep(20);
        }
        assertTrue(walletService.getWalletSyncing().get());
        assertFalse(walletService.getWalletSynced().get());

        // The end of the scan
        daemon.holdWalletReadyReply = false;
        daemon.ready = true;
        walletService.refreshState().get();

        assertTrue(walletService.getWalletSynced().get());
        assertFalse(walletService.getWalletSyncing().get());
    }

    @Test
    void aWalletWhichIsNoLongerOpenIsNotSynced() throws ExecutionException, InterruptedException {
        openWallet();
        daemon.reportsWalletDirectory = true;
        daemon.ready = true;
        walletService.refreshState().get();
        assertTrue(walletService.getWalletSynced().get());

        daemon.walletOpen = false;
        walletService.refreshState().get();

        assertEquals(WalletService.State.LOCKED, walletService.getState().get());
        assertFalse(walletService.getWalletSynced().get());
    }

    // An older daemon cannot report the sync, and the trades must not wait for it forever
    @Test
    void aWalletOfAnOlderDaemonCountsAsSynced() throws ExecutionException, InterruptedException {
        openWallet();
        daemon.reportsWalletDirectory = false;

        walletService.refreshState().get();

        assertTrue(walletService.getWalletSynced().get());
    }

    // Unknown must block: an older daemon which says that its wallet is not ready does not open the gate
    @Test
    void aWalletOfAnOlderDaemonWhichIsNotReadyIsNotSynced() throws ExecutionException, InterruptedException {
        openWallet();
        daemon.reportsWalletDirectory = false;
        daemon.ready = true;
        walletService.refreshState().get();
        assertTrue(walletService.getWalletSynced().get());

        daemon.ready = false;
        walletService.refreshState().get();

        assertFalse(walletService.getWalletSynced().get());
    }

    // An older daemon does not report whether its wallet is open, so it is never shown as syncing
    @Test
    void aWalletOfAnOlderDaemonIsNotShownAsSyncing() throws ExecutionException, InterruptedException {
        openWallet();
        daemon.reportsWalletDirectory = false;
        daemon.ready = false;

        walletService.refreshState().get();

        assertFalse(walletService.getWalletSyncing().get());
    }

    @Test
    void thePollNoticesThatTheDatabaseOfTheOpenWalletWasRemoved() throws Exception {
        WalletService polling = pollingService(Duration.ofMillis(50));
        polling.initialize().get();
        polling.startPolling();
        polling.openOrCreateWallet("Wallet-Pa55!").get();
        awaitBalance(polling, 2000);
        assertFalse(polling.getWalletDatabaseRemoved().get());

        daemon.reportsWalletDirectory = true;
        daemon.walletOnDisk = false;

        long deadline = System.currentTimeMillis() + 5_000;
        while (!polling.getWalletDatabaseRemoved().get() && System.currentTimeMillis() < deadline) {
            Thread.sleep(20);
        }
        assertTrue(polling.getWalletDatabaseRemoved().get());
        assertEquals(WalletService.State.OPEN, polling.getState().get());

        // The user restored the wallet directory
        daemon.walletOnDisk = true;

        deadline = System.currentTimeMillis() + 5_000;
        while (polling.getWalletDatabaseRemoved().get() && System.currentTimeMillis() < deadline) {
            Thread.sleep(20);
        }
        assertFalse(polling.getWalletDatabaseRemoved().get());
    }

    @Test
    void aLateWalletReportDoesNotOverwriteANewerOne() throws Exception {
        openWallet();
        daemon.reportsWalletDirectory = true;
        daemon.walletOnDisk = false;
        daemon.holdWalletReadyReply = true;
        CompletableFuture<Void> slow = walletService.refreshState();
        awaitHeldWalletReadyReply();
        daemon.holdWalletReadyReply = false;
        daemon.walletOnDisk = true;
        walletService.refreshState().get();
        assertFalse(walletService.getWalletDatabaseRemoved().get());

        daemon.heldWalletReadyReply.onNext(IsWalletReadyResponse.newBuilder().setOpen(true).setExists(false).build());
        daemon.heldWalletReadyReply.onCompleted();
        slow.get();

        assertFalse(walletService.getWalletDatabaseRemoved().get());
    }

    @Test
    void aClosedWalletInADirectoryWhichTheDaemonCannotCheckIsLocked() throws ExecutionException, InterruptedException {
        openWallet();
        daemon.reportsWalletDirectory = true;
        daemon.walletDirectoryReadable = false;
        daemon.walletOpen = false;

        walletService.refreshState().get();

        assertEquals(WalletService.State.LOCKED, walletService.getState().get());
    }

    @Test
    void aRecordedWalletIsNotOpenedWhileTheDaemonCannotCheckItsWalletDirectory() throws Exception {
        openWallet();
        daemon.reportsWalletDirectory = true;
        daemon.walletDirectoryReadable = false;
        daemon.walletOpen = false;
        requests.clear();

        ExecutionException failure = assertThrows(ExecutionException.class,
                () -> walletService.openOrCreateWallet("Wallet-Pa55!").get());

        WalletException walletException = assertInstanceOf(WalletException.class, failure.getCause());
        assertEquals(WalletException.Reason.WALLET_DIRECTORY_UNCHECKED, walletException.getReason());
        assertFalse(requests.stream().anyMatch(OpenOrCreateWalletRequest.class::isInstance));
        assertFalse(daemon.walletOpen);
    }

    @Test
    void openingTheWalletRecordsItAndTheRecordSurvivesARestart() throws ExecutionException, InterruptedException {
        walletService.initialize().get();
        walletService.openOrCreateWallet("Wallet-Pa55!").get();
        assertEquals(WalletService.State.OPEN, walletService.getState().get());

        awaitStoredWalletRecord();
        PersistenceService restartedPersistenceService = new PersistenceService(tempDirPath);
        WalletService restarted = new WalletService(new WalletService.Config(true, false),
                restartedPersistenceService, client);
        restartedPersistenceService.readAllPersisted().join();
        requests.clear();

        restarted.initialize().get();
        restarted.refreshState().get();

        assertEquals(WalletService.State.OPEN, restarted.getState().get());
        assertTrue(requests.stream().anyMatch(GetBalanceRequest.class::isInstance));
    }

    @Test
    void aVerifiedSeedBackupIsRecordedAndSurvivesARestart() throws Exception {
        openWallet();
        assertFalse(walletService.getSeedBackupVerified().get());

        walletService.markSeedBackupVerified();

        assertTrue(walletService.getSeedBackupVerified().get());
        long deadline = System.currentTimeMillis() + 5_000;
        while (!isSeedBackupRecordStored() && System.currentTimeMillis() < deadline) {
            Thread.sleep(20);
        }
        PersistenceService restartedPersistenceService = new PersistenceService(tempDirPath);
        WalletService restarted = new WalletService(new WalletService.Config(true, false),
                restartedPersistenceService, client);
        restartedPersistenceService.readAllPersisted().join();
        restarted.initialize().get();

        assertTrue(restarted.getSeedBackupVerified().get());
    }

    @Test
    void aFailedWriteOfTheWalletRecordIsRepeatedAtTheNextOpen() throws Exception {
        Path block = blockWritesOfTheWalletRecord();
        openWallet();
        assertEquals(WalletService.State.OPEN, walletService.getState().get());
        assertFalse(persistenceService.persistAllClients().join());
        assertFalse(isWalletRecordStored());
        Files.delete(block);

        walletService.openOrCreateWallet("Wallet-Pa55!").get();

        awaitStoredWalletRecord();
        PersistenceService restartedPersistenceService = new PersistenceService(tempDirPath);
        WalletService restarted = new WalletService(new WalletService.Config(true, false),
                restartedPersistenceService, client);
        restartedPersistenceService.readAllPersisted().join();
        restarted.refreshState().get();
        assertEquals(WalletService.State.OPEN, restarted.getState().get());
    }

    @Test
    void aFailedWriteOfTheWalletRecordIsRepeatedAtShutdown() throws Exception {
        Path block = blockWritesOfTheWalletRecord();
        openWallet();
        assertFalse(persistenceService.persistAllClients().join());
        assertFalse(isWalletRecordStored());
        Files.delete(block);

        walletService.shutdown().get();

        assertTrue(isWalletRecordStored());
    }

    @Test
    void shutdownCompletesWhenTheWalletRecordCannotBeWritten() throws Exception {
        blockWritesOfTheWalletRecord();
        openWallet();
        assertFalse(persistenceService.persistAllClients().join());

        assertTrue(walletService.shutdown().get());

        assertFalse(isWalletRecordStored());
    }

    @Test
    void openingTheWalletFetchesTheBalance() throws ExecutionException, InterruptedException {
        walletService.initialize().get();

        walletService.openOrCreateWallet("Wallet-Pa55!").get();

        awaitBalance();
        assertEquals(Coin.asBtcFromValue(2000), walletService.getBalance().get());
    }

    @Test
    void aClosedWalletOnTheDaemonIsLocked() throws ExecutionException, InterruptedException {
        openWallet();
        daemon.walletOpen = false;

        walletService.refreshState().get();

        assertEquals(WalletService.State.LOCKED, walletService.getState().get());
    }

    @Test
    void anOpenWalletThatIsStillSyncingIsOpenAndNeedsNoPassword() throws ExecutionException, InterruptedException {
        openWallet();
        daemon.ready = false;
        requests.clear();

        walletService.refreshState().get();

        assertEquals(WalletService.State.OPEN, walletService.getState().get());
        assertFalse(requests.stream().anyMatch(OpenOrCreateWalletRequest.class::isInstance));
    }

    @Test
    void anUnreachableDaemonIsUnavailable() throws ExecutionException, InterruptedException {
        openWallet();
        daemon.failure = Status.UNAVAILABLE;

        walletService.refreshState().get();

        assertEquals(WalletService.State.UNAVAILABLE, walletService.getState().get());
    }

    @Test
    void aDaemonWithoutTheWalletServiceIsUnavailable() throws ExecutionException, InterruptedException {
        openWallet();
        daemon.failure = Status.UNIMPLEMENTED;

        walletService.refreshState().get();

        assertEquals(WalletService.State.UNAVAILABLE, walletService.getState().get());
    }

    @Test
    void anUnclassifiedProbeErrorOnAnInstallWithAWalletIsUnavailableNotSetup() throws ExecutionException, InterruptedException {
        openWallet();
        awaitStoredWalletRecord();
        PersistenceService restartedPersistenceService = new PersistenceService(tempDirPath);
        WalletService restarted = new WalletService(new WalletService.Config(true, false),
                restartedPersistenceService, client);
        restartedPersistenceService.readAllPersisted().join();
        daemon.failure = Status.INTERNAL;

        restarted.initialize().get();
        restarted.refreshState().get();

        assertEquals(WalletService.State.UNAVAILABLE, restarted.getState().get());
    }

    // BI-12: until the first probe NOT_SET_UP is only the initial value, so the state is not known yet
    @Test
    void theStateIsNotKnownBeforeTheFirstProbe() throws ExecutionException, InterruptedException {
        walletService.initialize().get();

        assertFalse(walletService.getStateKnown().get());
    }

    // A fresh install answers NOT_SET_UP, equal to the initial state: only the flag tells that the answer came
    @Test
    void aFreshInstallAnswerMakesTheStateKnownAndNotifiesTheFlag() throws ExecutionException, InterruptedException {
        daemon.reportsWalletDirectory = true;
        daemon.walletOpen = false;
        daemon.walletOnDisk = false;
        walletService.initialize().get();
        List<WalletService.State> states = new CopyOnWriteArrayList<>();
        List<Boolean> flags = new CopyOnWriteArrayList<>();
        walletService.getState().addObserver(states::add);
        walletService.getStateKnown().addObserver(flags::add);

        walletService.refreshState().get();

        assertEquals(WalletService.State.NOT_SET_UP, walletService.getState().get());
        assertTrue(walletService.getStateKnown().get());
        assertEquals(List.of(WalletService.State.NOT_SET_UP), states);
        assertEquals(List.of(false, true), flags);
    }

    @Test
    void aFailedProbeWithoutARecordMakesTheStateKnown() throws ExecutionException, InterruptedException {
        daemon.failure = Status.UNAVAILABLE;
        walletService.initialize().get();

        walletService.refreshState().get();

        assertEquals(WalletService.State.NOT_SET_UP, walletService.getState().get());
        assertTrue(walletService.getStateKnown().get());
    }

    @Test
    void aFailedProbeWithARecordMakesTheStateKnownAsUnavailable() throws Exception {
        WalletService restarted = restartWithTheWalletRecord();
        daemon.failure = Status.UNAVAILABLE;

        restarted.refreshState().get();

        assertEquals(WalletService.State.UNAVAILABLE, restarted.getState().get());
        assertTrue(restarted.getStateKnown().get());
    }

    // The flag is written after the state: an observer of the flag never reads the initial NOT_SET_UP of a recorded
    // wallet, which the wallet page would take for a new install
    @Test
    void anObserverOfTheFlagReadsTheFinalState() throws Exception {
        WalletService restarted = restartWithTheWalletRecord();
        daemon.walletOpen = false;
        List<WalletService.State> statesSeenByTheFlag = new CopyOnWriteArrayList<>();
        restarted.getStateKnown().addObserver(known -> {
            if (known) {
                statesSeenByTheFlag.add(restarted.getState().get());
            }
        });

        restarted.refreshState().get();

        assertEquals(List.of(WalletService.State.LOCKED), statesSeenByTheFlag);
    }

    @Test
    void theStateNeverBecomesUnknownAgain() throws ExecutionException, InterruptedException {
        openWallet();
        List<Boolean> flags = new CopyOnWriteArrayList<>();
        walletService.getStateKnown().addObserver(flags::add);

        daemon.failure = Status.UNAVAILABLE;
        walletService.refreshState().get();
        assertEquals(WalletService.State.UNAVAILABLE, walletService.getState().get());
        daemon.failure = null;
        daemon.walletOpen = false;
        walletService.refreshState().get();
        assertEquals(WalletService.State.LOCKED, walletService.getState().get());
        walletService.onDaemonInstanceChanged().get();

        assertEquals(List.of(true), flags);
        assertTrue(walletService.getStateKnown().get());
    }

    @Test
    void aWrongPasswordOnALockedWalletKeepsItLocked() throws ExecutionException, InterruptedException {
        openWallet();
        daemon.walletOpen = false;
        walletService.refreshState().get();
        assertEquals(WalletService.State.LOCKED, walletService.getState().get());

        assertThrows(ExecutionException.class, () -> walletService.openOrCreateWallet("wrong").get());

        assertEquals(WalletService.State.LOCKED, walletService.getState().get());
    }

    @Test
    void anOpenAttemptAgainstAnUnreachableDaemonBeforeSetupStaysNotSetUp() throws ExecutionException, InterruptedException {
        walletService.initialize().get();
        daemon.failure = Status.UNAVAILABLE;

        assertThrows(ExecutionException.class, () -> walletService.openOrCreateWallet("Wallet-Pa55!").get());

        awaitState(WalletService.State.NOT_SET_UP);
    }

    @Test
    void anOpenAttemptAgainstAnUnreachableDaemonOnALockedWalletIsUnavailable() throws ExecutionException, InterruptedException {
        openWallet();
        daemon.walletOpen = false;
        walletService.refreshState().get();
        assertEquals(WalletService.State.LOCKED, walletService.getState().get());
        daemon.failure = Status.UNAVAILABLE;

        assertThrows(ExecutionException.class, () -> walletService.openOrCreateWallet("Wallet-Pa55!").get());

        awaitState(WalletService.State.UNAVAILABLE);
    }

    @Test
    void aRefusedPasswordLeavesTheStateAndTheRecordUntouched() throws ExecutionException, InterruptedException {
        walletService.initialize().get();
        daemon.walletOpen = false;

        assertThrows(ExecutionException.class, () -> walletService.openOrCreateWallet("wrong").get());
        walletService.refreshState().get();

        assertEquals(WalletService.State.NOT_SET_UP, walletService.getState().get());
        assertFalse(requests.stream().anyMatch(GetBalanceRequest.class::isInstance));
    }

    @Test
    void aNotOpenFailureOfAnOrdinaryCallIsAnsweredWithAProbe() throws Exception {
        openWallet();
        daemon.walletOpen = false;

        assertThrows(ExecutionException.class, () -> walletService.requestTransactions().get());

        awaitState(WalletService.State.LOCKED);
    }

    @Test
    void aProbeStartedBeforeTheUnlockCannotLockTheWalletAgain() throws ExecutionException, InterruptedException {
        openWallet();
        daemon.walletOpen = false;
        daemon.holdBalanceReply = true;
        CompletableFuture<Void> probe = walletService.refreshState();
        daemon.holdBalanceReply = false;

        walletService.openOrCreateWallet("Wallet-Pa55!").get();
        assertEquals(WalletService.State.OPEN, walletService.getState().get());
        daemon.heldBalanceReply.onError(Status.FAILED_PRECONDITION.asRuntimeException());
        probe.get();

        assertEquals(WalletService.State.OPEN, walletService.getState().get());
    }

    @Test
    void aTimedOutProbeKeepsTheState() throws Exception {
        openWallet();
        awaitStoredWalletRecord();
        WalletGrpcClient shortDeadlineClient = new WalletGrpcClient(channel, Duration.ofMillis(200));
        shortDeadlineClient.initialize();
        PersistenceService restartedPersistenceService = new PersistenceService(tempDirPath);
        WalletService slowDaemonService = new WalletService(new WalletService.Config(true, false),
                restartedPersistenceService, shortDeadlineClient);
        restartedPersistenceService.readAllPersisted().join();
        slowDaemonService.refreshState().get();
        assertEquals(WalletService.State.OPEN, slowDaemonService.getState().get());
        daemon.holdBalanceReply = true;

        slowDaemonService.refreshState().get(5, TimeUnit.SECONDS);

        assertEquals(WalletService.State.OPEN, slowDaemonService.getState().get());
    }

    @Test
    void aFirstProbeWhichTimesOutOnAnInstallWithAWalletIsUnavailable() throws Exception {
        openWallet();
        awaitStoredWalletRecord();
        WalletGrpcClient shortDeadlineClient = new WalletGrpcClient(channel, Duration.ofMillis(200));
        shortDeadlineClient.initialize();
        PersistenceService restartedPersistenceService = new PersistenceService(tempDirPath);
        WalletService restarted = new WalletService(new WalletService.Config(true, false),
                restartedPersistenceService, shortDeadlineClient);
        restartedPersistenceService.readAllPersisted().join();
        daemon.holdBalanceReply = true;

        restarted.refreshState().get(5, TimeUnit.SECONDS);

        assertEquals(WalletService.State.UNAVAILABLE, restarted.getState().get());
    }

    @Test
    void theBalanceIsPolledWhileTheWalletIsOpenAndTransactionsFollowAChange() throws Exception {
        WalletService polling = pollingService(Duration.ofMillis(50));
        polling.initialize().get();
        polling.startPolling();
        polling.openOrCreateWallet("Wallet-Pa55!").get();
        awaitBalance(polling, 2000);
        requests.clear();
        daemon.balance = 3000;

        awaitBalance(polling, 3000);
        awaitRequest(ListTransactionsRequest.class);
    }

    // BI-15: the events of SubscribeWalletEvents replace the balance poll while they arrive
    @Test
    void anEventSetsTheBalanceAndFetchesOnlyTheChangedLists() throws Exception {
        WalletService streaming = openStreamingService(Duration.ofHours(1));
        StreamObserver<WalletEvent> events = awaitEventSubscriber(1);
        requests.clear();

        events.onNext(WalletEvent.newBuilder()
                .setSequence(1)
                .setBalanceChanged(true)
                .setUtxosChanged(true)
                .setBalance(GetBalanceResponse.newBuilder().setBalance(4321))
                .build());

        awaitBalance(streaming, 4321);
        awaitRequest(ListUtxosRequest.class);
        assertTrue(requests.stream().noneMatch(GetBalanceRequest.class::isInstance));
        assertTrue(requests.stream().noneMatch(ListTransactionsRequest.class::isInstance));
    }

    // The UTXOs carry their confirmations as well (the coin list shows them), and musigd sets no utxosChanged for a
    // confirmation
    @Test
    void anEventWithoutAFlagRefreshesTheConfirmationsOfTheTransactionsAndTheUtxos() throws Exception {
        openStreamingService(Duration.ofHours(1));
        StreamObserver<WalletEvent> events = awaitEventSubscriber(1);
        requests.clear();

        events.onNext(WalletEvent.newBuilder().setSequence(2).setTipHeight(101).build());

        awaitRequest(ListTransactionsRequest.class);
        awaitRequest(ListUtxosRequest.class);
        assertTrue(requests.stream().noneMatch(GetBalanceRequest.class::isInstance));
    }

    @Test
    void aTransactionsEventRefreshesTheUtxosAsWell() throws Exception {
        openStreamingService(Duration.ofHours(1));
        StreamObserver<WalletEvent> events = awaitEventSubscriber(1);
        requests.clear();

        events.onNext(WalletEvent.newBuilder().setSequence(2).setTransactionsChanged(true).build());

        awaitRequest(ListTransactionsRequest.class);
        awaitRequest(ListUtxosRequest.class);
    }

    @Test
    void whileEventsArriveThePollAsksOnlyIsWalletReady() throws Exception {
        openStreamingService(Duration.ofMillis(50));
        awaitEventSubscriber(1).onNext(WalletEvent.newBuilder().setSequence(1).build());

        awaitSettledPoll();
        awaitSettledPoll();

        assertTrue(requests.stream().noneMatch(GetBalanceRequest.class::isInstance));
    }

    // A stream which stays open but sends nothing must not freeze the balance: the poll runs in full again after a while
    @Test
    void anOpenStreamWithoutEventsStillGetsAFullPollAfterAMinute() throws Exception {
        WalletService streaming = openStreamingService(Duration.ofMillis(50));
        awaitEventSubscriber(1).onNext(WalletEvent.newBuilder().setSequence(1).build());
        awaitSettledPoll();
        daemon.balance = 3000;

        clockNanos.addAndGet(WalletService.FULL_POLL_WHILE_RECEIVING.toNanos());

        awaitBalance(streaming, 3000);
    }

    @Test
    void aFailedStreamLeavesTheBalanceToThePoll() throws Exception {
        WalletService streaming = openStreamingService(Duration.ofMillis(50));
        StreamObserver<WalletEvent> events = awaitEventSubscriber(1);
        events.onNext(WalletEvent.newBuilder().setSequence(1).build());

        events.onError(Status.UNAVAILABLE.asRuntimeException());
        daemon.balance = 3000;

        awaitBalance(streaming, 3000);
        assertEquals(1, reconnectTasks.size());
    }

    @Test
    void aStreamRefusedBeforeTheOpenIsOpenedAgainWhenTheWalletOpens() throws Exception {
        daemon.servesEvents = true;
        daemon.walletOpen = false;
        WalletService streaming = streamingService(Duration.ofHours(1));
        streaming.initialize().get();
        streaming.startPolling();
        awaitEventSubscriber(1);
        assertEquals(1, reconnectTasks.size());

        streaming.openOrCreateWallet("Wallet-Pa55!").get();

        awaitEventSubscriber(2).onNext(WalletEvent.newBuilder()
                .setSequence(1)
                .setBalance(GetBalanceResponse.newBuilder().setBalance(777))
                .setBalanceChanged(true)
                .build());
        awaitBalance(streaming, 777);
    }

    @Test
    void stoppingThePollCancelsTheEventStream() throws Exception {
        WalletService streaming = openStreamingService(Duration.ofHours(1));
        ServerCallStreamObserver<WalletEvent> events = (ServerCallStreamObserver<WalletEvent>) awaitEventSubscriber(1);

        streaming.stopPolling();

        long deadline = System.currentTimeMillis() + 5_000;
        while (!events.isCancelled() && System.currentTimeMillis() < deadline) {
            Thread.sleep(20);
        }
        assertTrue(events.isCancelled());
    }

    @Test
    void aChangedBreakdownAlsoRefreshesTheUtxos() throws Exception {
        WalletService polling = pollingService(Duration.ofMillis(50));
        polling.initialize().get();
        polling.startPolling();
        polling.openOrCreateWallet("Wallet-Pa55!").get();
        awaitBalance(polling, 2000);
        awaitSettledPoll();
        daemon.untrustedPending = 500;

        awaitRequest(ListUtxosRequest.class);
        long deadline = System.currentTimeMillis() + 5_000;
        while (polling.getUtxos().isEmpty() && System.currentTimeMillis() < deadline) {
            Thread.sleep(20);
        }
        assertEquals(2, polling.getUtxos().size());
    }

    @Test
    void anIncomingPaymentThatIsStillPendingRefreshesTheTransactions() throws Exception {
        WalletService polling = pollingService(Duration.ofMillis(50));
        polling.initialize().get();
        polling.startPolling();
        polling.openOrCreateWallet("Wallet-Pa55!").get();
        awaitBalance(polling, 2000);
        awaitSettledPoll();
        daemon.untrustedPending = 500;

        awaitRequest(ListTransactionsRequest.class);
    }

    @Test
    void anUnreachableDaemonIsProbedByThePollUntilItIsBack() throws Exception {
        WalletService polling = pollingService(Duration.ofMillis(50));
        polling.initialize().get();
        polling.startPolling();
        polling.openOrCreateWallet("Wallet-Pa55!").get();
        awaitBalance(polling, 2000);
        daemon.failure = Status.UNAVAILABLE;
        awaitState(polling, WalletService.State.UNAVAILABLE);

        daemon.failure = null;
        daemon.walletOpen = false;

        awaitState(polling, WalletService.State.LOCKED);
    }

    @Test
    void aMissingWalletIsProbedByThePollUntilItIsBack() throws Exception {
        WalletService polling = pollingService(Duration.ofMillis(50));
        polling.initialize().get();
        polling.startPolling();
        polling.openOrCreateWallet("Wallet-Pa55!").get();
        awaitBalance(polling, 2000);
        daemon.reportsWalletDirectory = true;
        daemon.walletOpen = false;
        daemon.walletOnDisk = false;
        awaitState(polling, WalletService.State.MISSING);

        daemon.walletOnDisk = true;

        awaitState(polling, WalletService.State.LOCKED);
    }

    @Test
    void aSlowDaemonStillUpdatesTheBalance() throws Exception {
        openWallet();
        daemon.holdBalanceReply = true;
        CompletableFuture<Coin> first = walletService.requestBalance();
        StreamObserver<GetBalanceResponse> firstReply = daemon.heldBalanceReply;
        CompletableFuture<Coin> second = walletService.requestBalance();
        StreamObserver<GetBalanceResponse> secondReply = daemon.heldBalanceReply;
        daemon.holdBalanceReply = false;

        firstReply.onNext(GetBalanceResponse.newBuilder().setBalance(3000).build());
        firstReply.onCompleted();
        first.get();
        assertEquals(Coin.asBtcFromValue(3000), walletService.getBalance().get());

        secondReply.onNext(GetBalanceResponse.newBuilder().setBalance(4000).build());
        secondReply.onCompleted();
        second.get();
        assertEquals(Coin.asBtcFromValue(4000), walletService.getBalance().get());
    }

    @Test
    void nothingIsPolledWhileTheWalletIsNotSetUp() throws Exception {
        WalletService polling = pollingService(Duration.ofMillis(50));
        polling.initialize().get();
        polling.startPolling();

        Thread.sleep(300);

        assertFalse(requests.stream().anyMatch(GetBalanceRequest.class::isInstance));
    }

    @Test
    void aRestartedDaemonIsNoticedByThePollWithoutAUserAction() throws Exception {
        WalletService polling = pollingService(Duration.ofMillis(50));
        polling.initialize().get();
        polling.startPolling();
        polling.openOrCreateWallet("Wallet-Pa55!").get();
        awaitBalance(polling, 2000);

        daemon.walletOpen = false;

        awaitState(polling, WalletService.State.LOCKED);
    }

    @Test
    void theDaemonIsNotPolledUntilPollingIsStarted() throws Exception {
        WalletService polling = pollingService(Duration.ofMillis(50));
        polling.initialize().get();
        polling.openOrCreateWallet("Wallet-Pa55!").get();
        awaitBalance(polling, 2000);
        requests.clear();
        Thread.sleep(300);
        assertFalse(requests.stream().anyMatch(GetBalanceRequest.class::isInstance));
    }

    @Test
    void startingThePollTwiceProbesOnce() throws Exception {
        WalletService polling = pollingService(Duration.ofSeconds(30));
        polling.initialize().get();
        polling.openOrCreateWallet("Wallet-Pa55!").get();
        awaitBalance(polling, 2000);
        requests.clear();
        polling.startPolling();
        polling.startPolling();
        Thread.sleep(300);
        assertEquals(1, requests.stream().filter(GetBalanceRequest.class::isInstance).count());
    }

    @Test
    void thePollCanBeStartedAgainAfterAStop() throws Exception {
        WalletService polling = pollingService(Duration.ofMillis(50));
        polling.initialize().get();
        polling.startPolling();
        polling.openOrCreateWallet("Wallet-Pa55!").get();
        awaitBalance(polling, 2000);
        polling.stopPolling();
        daemon.balance = 3000;
        polling.startPolling();
        awaitBalance(polling, 3000);
    }

    @Test
    void aPollAnswerWhichArrivesAfterTheStopTriggersNoFollowUp() throws Exception {
        WalletService polling = pollingService(Duration.ofMillis(50));
        polling.initialize().get();
        polling.startPolling();
        polling.openOrCreateWallet("Wallet-Pa55!").get();
        awaitBalance(polling, 2000);
        daemon.holdBalanceReply = true;
        awaitHeldBalanceReply();
        polling.stopPolling();
        requests.clear();
        daemon.holdBalanceReply = false;
        daemon.heldBalanceReply.onNext(GetBalanceResponse.newBuilder().setBalance(3000).build());
        daemon.heldBalanceReply.onCompleted();
        Thread.sleep(300);
        assertTrue(requests.isEmpty());
    }

    @Test
    void aPollFailureWhichArrivesAfterTheStopTriggersNoProbe() throws Exception {
        WalletService polling = pollingService(Duration.ofMillis(50));
        polling.initialize().get();
        polling.startPolling();
        polling.openOrCreateWallet("Wallet-Pa55!").get();
        awaitBalance(polling, 2000);
        daemon.holdBalanceReply = true;
        awaitHeldBalanceReply();
        polling.stopPolling();
        requests.clear();
        daemon.holdBalanceReply = false;
        daemon.heldBalanceReply.onError(Status.UNAVAILABLE.asRuntimeException());
        Thread.sleep(300);
        assertTrue(requests.isEmpty());
    }

    @Test
    void aPollAnswerOfAStoppedPollTriggersNoFollowUpAfterARestart() throws Exception {
        WalletService polling = pollingService(Duration.ofMillis(50));
        polling.initialize().get();
        polling.startPolling();
        polling.openOrCreateWallet("Wallet-Pa55!").get();
        awaitBalance(polling, 2000);
        daemon.holdBalanceReply = true;
        awaitHeldBalanceReply();
        StreamObserver<GetBalanceResponse> replyOfTheStoppedPoll = daemon.heldBalanceReply;
        polling.stopPolling();
        daemon.holdBalanceReply = false;
        daemon.balance = 3000;
        daemon.untrustedPending = 500;
        polling.startPolling();
        awaitBalance(polling, 3000);
        requests.clear();

        replyOfTheStoppedPoll.onNext(GetBalanceResponse.newBuilder()
                .setBalance(3000)
                .setConfirmed(1500)
                .setTrustedPending(500)
                .setUntrustedPending(500)
                .setImmature(3)
                .build());
        replyOfTheStoppedPoll.onCompleted();

        awaitRequest(GetBalanceRequest.class);
        assertFalse(requests.stream().anyMatch(ListTransactionsRequest.class::isInstance));
    }

    @Test
    void shutdownEndsThePoll() throws Exception {
        WalletService polling = pollingService(Duration.ofMillis(50));
        polling.initialize().get();
        polling.startPolling();
        polling.openOrCreateWallet("Wallet-Pa55!").get();
        awaitBalance(polling, 2000);
        polling.shutdown().join();
        // A poll that survived the shutdown would fail on the closed channel and turn the state UNAVAILABLE.
        Thread.sleep(300);
        assertEquals(WalletService.State.OPEN, polling.getState().get());
    }

    @Test
    void startingThePollProbesTheStateAtOnce() throws Exception {
        WalletService polling = pollingService(Duration.ofSeconds(30));
        polling.initialize().get();
        polling.openOrCreateWallet("Wallet-Pa55!").get();
        daemon.walletOpen = false;
        polling.startPolling();
        awaitState(polling, WalletService.State.LOCKED);
    }

    @Test
    void stoppingThePollEndsTheDaemonCalls() throws Exception {
        WalletService polling = pollingService(Duration.ofMillis(50));
        polling.initialize().get();
        polling.startPolling();
        polling.openOrCreateWallet("Wallet-Pa55!").get();
        awaitBalance(polling, 2000);
        polling.stopPolling();
        Thread.sleep(100);
        requests.clear();
        Thread.sleep(300);
        assertTrue(requests.isEmpty());
    }

    @Test
    void aSendRefreshesTheBalanceAndTheTransactions() throws Exception {
        openWallet();
        awaitBalance();
        requests.clear();

        walletService.sendToAddress(Optional.of("Wallet-Pa55!"), "bcrt1qsomeone", 1000).get();

        awaitRequest(GetBalanceRequest.class);
        awaitRequest(ListTransactionsRequest.class);
    }

    @Test
    void aSendWhoseBroadcastFailedStillRefreshesTheBalanceAndTheTransactions() throws Exception {
        openWallet();
        awaitBalance();
        requests.clear();
        daemon.broadcastFailedTxId = "ab".repeat(32);

        ExecutionException failure = assertThrows(ExecutionException.class,
                () -> walletService.sendToAddress(Optional.of("Wallet-Pa55!"), "bcrt1qsomeone", 1000).get());

        WalletException walletException = assertInstanceOf(WalletException.class, failure.getCause());
        assertEquals(WalletException.Reason.BROADCAST_FAILED, walletException.getReason());
        assertEquals(Optional.of("ab".repeat(32)), walletException.getUnbroadcastTxId());
        awaitRequest(GetBalanceRequest.class);
        awaitRequest(ListTransactionsRequest.class);
    }

    // grpc-java ends a call with CANCELLED when the connection breaks, also after the daemon sent the payment
    @Test
    void aSendWithAnUnknownOutcomeStillRefreshesTheBalanceAndTheTransactions() throws Exception {
        openWallet();
        awaitBalance();
        requests.clear();
        daemon.sendFailure = Status.CANCELLED.withDescription("connection reset");

        ExecutionException failure = assertThrows(ExecutionException.class,
                () -> walletService.sendToAddress(Optional.of("Wallet-Pa55!"), "bcrt1qsomeone", 1000).get());

        WalletException walletException = assertInstanceOf(WalletException.class, failure.getCause());
        assertEquals(WalletException.Reason.DAEMON_ERROR, walletException.getReason());
        assertEquals(Optional.empty(), walletException.getDetail());
        assertEquals(Optional.empty(), walletException.getUnbroadcastTxId());
        awaitRequest(GetBalanceRequest.class);
        awaitRequest(ListTransactionsRequest.class);
    }

    @Test
    void aFailedRebroadcastReportsTheDaemonError() throws Exception {
        openWallet();
        daemon.rebroadcastFailure = Status.INTERNAL.withDescription("node not reachable");

        ExecutionException failure = assertThrows(ExecutionException.class,
                () -> walletService.rebroadcastTransaction("ab".repeat(32)).get());

        WalletException walletException = assertInstanceOf(WalletException.class, failure.getCause());
        assertEquals(WalletException.Reason.DAEMON_ERROR, walletException.getReason());
        assertEquals(Optional.of("node not reachable"), walletException.getDetail());
    }

    @Test
    void aLateBalanceAnswerDoesNotOverwriteANewerOne() throws Exception {
        openWallet();
        daemon.holdBalanceReply = true;
        CompletableFuture<Coin> slow = walletService.requestBalance();
        daemon.holdBalanceReply = false;
        daemon.balance = 5000;
        walletService.requestBalance().get();
        assertEquals(Coin.asBtcFromValue(5000), walletService.getBalance().get());

        daemon.heldBalanceReply.onNext(GetBalanceResponse.newBuilder().setBalance(2000).build());
        daemon.heldBalanceReply.onCompleted();
        slow.get();

        assertEquals(Coin.asBtcFromValue(5000), walletService.getBalance().get());
    }

    @Test
    void aLateUtxoAnswerDoesNotOverwriteANewerOne() throws Exception {
        openWallet();
        daemon.holdUtxosReply = true;
        CompletableFuture<?> slow = walletService.requestUtxos();
        awaitHeldUtxosReply();
        daemon.holdUtxosReply = false;
        daemon.firstUtxoLocked = false;
        walletService.requestUtxos().get();
        assertFalse(lockedOf(walletService, "tx1"));

        daemon.heldUtxosReply.onNext(daemon.utxosResponse(true));
        daemon.heldUtxosReply.onCompleted();
        slow.get();

        assertFalse(lockedOf(walletService, "tx1"));
    }

    @Test
    void initializingTwiceKeepsTheWalletOpen() throws ExecutionException, InterruptedException {
        openWallet();

        walletService.initialize().get();
        walletService.initialize().get();
        walletService.refreshState().get();

        assertEquals(WalletService.State.OPEN, walletService.getState().get());
    }

    private static List<Boolean> ownership(bisq.wallet.vo.Transaction transaction) {
        return transaction.getOutputs().stream().map(bisq.wallet.vo.TransactionOutput::isMine).toList();
    }

    private void openWallet() throws ExecutionException, InterruptedException {
        walletService.initialize().get();
        walletService.openOrCreateWallet("Wallet-Pa55!").get();
    }

    // A restart of an install which set up its wallet: a new service which read the wallet record, before its first probe
    private WalletService restartWithTheWalletRecord() throws Exception {
        openWallet();
        awaitStoredWalletRecord();
        PersistenceService restartedPersistenceService = new PersistenceService(tempDirPath);
        WalletService restarted = new WalletService(new WalletService.Config(true, false),
                restartedPersistenceService, client);
        restartedPersistenceService.readAllPersisted().join();
        restarted.initialize().get();
        assertFalse(restarted.getStateKnown().get());
        return restarted;
    }

    // The record is written asynchronously by the persistence service; a restart reads it from disk.
    private void awaitStoredWalletRecord() throws InterruptedException {
        long deadline = System.currentTimeMillis() + 5_000;
        while (!isWalletRecordStored() && System.currentTimeMillis() < deadline) {
            Thread.sleep(20);
        }
    }

    private boolean isSeedBackupRecordStored() {
        return new WalletStoreService(new PersistenceService(tempDirPath)).readPersisted()
                .map(WalletStore::isSeedBackupVerified).orElse(false);
    }

    private boolean isWalletRecordStored() {
        return new WalletStoreService(new PersistenceService(tempDirPath)).readPersisted()
                .map(WalletStore::isWalletExists).orElse(false);
    }

    // The writer creates a temporary file next to the store file first; a directory at that path makes every write
    // of the wallet record fail until it is deleted.
    private Path blockWritesOfTheWalletRecord() throws IOException {
        Path storePath = new WalletStoreService(new PersistenceService(tempDirPath)).getPersistence().getStorePath();
        Files.createDirectories(storePath.getParent());
        return Files.createDirectory(storePath.resolveSibling(PersistableStoreFileManager.TEMP_FILE_PREFIX
                + storePath.getFileName()));
    }

    private WalletService streamingService(Duration interval) {
        pollingService = new WalletService(new WalletService.Config(true, false), persistenceService, client, interval,
                (delay, task) -> {
                    reconnectTasks.add(task);
                    return () -> {
                    };
                }, clockNanos::get);
        return pollingService;
    }

    private WalletService openStreamingService(Duration interval) throws Exception {
        daemon.servesEvents = true;
        WalletService streaming = streamingService(interval);
        streaming.initialize().get();
        streaming.openOrCreateWallet("Wallet-Pa55!").get();
        // The open fetches the balance without chaining it to its future. Once the answer is applied, its request was
        // recorded, so a test which clears the requests afterwards cannot see it arrive late.
        long deadline = System.currentTimeMillis() + 5_000;
        while (streaming.getBalance().get() == null && System.currentTimeMillis() < deadline) {
            Thread.sleep(20);
        }
        assertNotNull(streaming.getBalance().get(), "The balance of the open did not arrive");
        streaming.startPolling();
        return streaming;
    }

    private StreamObserver<WalletEvent> awaitEventSubscriber(int count) throws InterruptedException {
        long deadline = System.currentTimeMillis() + 5_000;
        while (daemon.eventSubscribers.size() < count && System.currentTimeMillis() < deadline) {
            Thread.sleep(20);
        }
        assertEquals(count, daemon.eventSubscribers.size());
        return daemon.eventSubscribers.get(count - 1);
    }

    private WalletService pollingService(Duration interval) {
        pollingService = new WalletService(new WalletService.Config(true, false), persistenceService, client, interval);
        return pollingService;
    }

    private void awaitHeldBalanceReply() throws InterruptedException {
        long deadline = System.currentTimeMillis() + 5_000;
        while (daemon.heldBalanceReply == null && System.currentTimeMillis() < deadline) {
            Thread.sleep(20);
        }
        assertNotNull(daemon.heldBalanceReply, "no balance request was held");
    }

    private static boolean lockedOf(WalletService service, String txId) {
        return service.getUtxos().stream().filter(utxo -> utxo.getTxId().equals(txId)).findFirst().orElseThrow().isLocked();
    }

    private void awaitHeldWalletReadyReply() throws InterruptedException {
        long deadline = System.currentTimeMillis() + 5_000;
        while (daemon.heldWalletReadyReply == null && System.currentTimeMillis() < deadline) {
            Thread.sleep(20);
        }
        assertNotNull(daemon.heldWalletReadyReply, "no IsWalletReady request was held");
    }

    private void awaitHeldUtxosReply() throws InterruptedException {
        long deadline = System.currentTimeMillis() + 5_000;
        while (daemon.heldUtxosReply == null && System.currentTimeMillis() < deadline) {
            Thread.sleep(20);
        }
        assertNotNull(daemon.heldUtxosReply, "no UTXO request was held");
    }

    private void awaitBalance() throws InterruptedException {
        long deadline = System.currentTimeMillis() + 5_000;
        while (walletService.getBalance().get() == null && System.currentTimeMillis() < deadline) {
            Thread.sleep(20);
        }
    }

    private void awaitBalance(WalletService service, long expected) throws InterruptedException {
        long deadline = System.currentTimeMillis() + 5_000;
        while (!Coin.asBtcFromValue(expected).equals(service.getBalance().get()) && System.currentTimeMillis() < deadline) {
            Thread.sleep(20);
        }
        assertEquals(Coin.asBtcFromValue(expected), service.getBalance().get());
    }

    // A poll which started before the open's balance answer can still see a change and refresh. The poll asks
    // IsWalletReady after each balance answer, so after two of them every earlier poll has compared its breakdown.
    private void awaitSettledPoll() throws InterruptedException {
        requests.clear();
        long deadline = System.currentTimeMillis() + 5_000;
        while (requests.stream().filter(IsWalletReadyRequest.class::isInstance).count() < 2
                && System.currentTimeMillis() < deadline) {
            Thread.sleep(20);
        }
        assertTrue(requests.stream().filter(IsWalletReadyRequest.class::isInstance).count() >= 2,
                "The poll did not run twice");
        requests.clear();
    }

    private <T> T firstRequest(Class<T> requestType) {
        return requests.stream().filter(requestType::isInstance).map(requestType::cast).findFirst().orElseThrow();
    }

    private void awaitRequest(Class<?> requestType) throws InterruptedException {
        long deadline = System.currentTimeMillis() + 5_000;
        while (requests.stream().noneMatch(requestType::isInstance) && System.currentTimeMillis() < deadline) {
            Thread.sleep(20);
        }
        assertTrue(requests.stream().anyMatch(requestType::isInstance), requestType.getSimpleName() + " was not requested");
    }

    // Returns when the waiter waits for a monitor which the owner holds. Thread.State.BLOCKED alone is not enough: the
    // waiter can block for a moment on another monitor, for example of a logger. The same wait as LockWaits in the trade
    // and offer tests and the inline one of MuSigOpenTradeChannelServiceTest, which the wallet module cannot use; a fix
    // belongs in all
    private static void awaitWaitingForLockOf(Thread waiter, Thread owner) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (System.nanoTime() < deadline) {
            if (!waiter.isAlive()) {
                throw new AssertionError(waiter.getName() + " finished without waiting for " + owner.getName());
            }
            ThreadInfo info = ManagementFactory.getThreadMXBean().getThreadInfo(waiter.threadId());
            if (info != null && info.getLockOwnerId() == owner.threadId()) {
                return;
            }
            Thread.sleep(5);
        }
        throw new AssertionError(waiter.getName() + " did not wait for a lock of " + owner.getName());
    }

    private static void awaitWalletSynced(WalletService service, boolean expected) throws InterruptedException {
        long deadline = System.currentTimeMillis() + 5_000;
        while (service.getWalletSynced().get() != expected && System.currentTimeMillis() < deadline) {
            Thread.sleep(20);
        }
        assertEquals(expected, service.getWalletSynced().get());
    }

    private void awaitState(WalletService.State expected) throws InterruptedException {
        awaitState(walletService, expected);
    }

    private void awaitState(WalletService service, WalletService.State expected) throws InterruptedException {
        long deadline = System.currentTimeMillis() + 5_000;
        while (service.getState().get() != expected && System.currentTimeMillis() < deadline) {
            Thread.sleep(20);
        }
        assertEquals(expected, service.getState().get());
    }

    // The daemon's rules in miniature: a closed wallet refuses everything but open and ready, open needs the password,
    // a configured failure fails every call.
    private class RecordingWallet extends WalletGrpc.WalletImplBase {
        private volatile boolean walletOpen = true;
        private volatile boolean ready = true;
        // An older daemon reports only whether the wallet is ready
        private volatile boolean reportsWalletDirectory;
        private volatile boolean walletOnDisk = true;
        private volatile boolean walletDirectoryReadable = true;
        private volatile long balance = 2000;
        private volatile long untrustedPending = 7;
        private volatile Status failure;
        private volatile Status restoreFailure;
        // The daemon restores and opens the wallet, but the answer is lost
        private volatile boolean restoreAnswerLost;
        // An older daemon does not serve SubscribeWalletEvents
        private volatile boolean servesEvents;
        private final List<StreamObserver<WalletEvent>> eventSubscribers = new CopyOnWriteArrayList<>();
        private volatile Status addressesFailure;
        private volatile String transactionId = "tx1";
        private volatile boolean holdBalanceReply;
        private volatile StreamObserver<GetBalanceResponse> heldBalanceReply;
        private volatile boolean holdUtxosReply;
        private volatile String broadcastFailedTxId;
        private volatile Status sendFailure;
        private volatile Status rebroadcastFailure;
        private volatile StreamObserver<ListUtxosResponse> heldUtxosReply;
        private volatile boolean firstUtxoLocked = true;
        private volatile boolean holdWalletReadyReply;
        private volatile boolean holdRestoreReply;
        private volatile StreamObserver<RestoreWalletResponse> heldRestoreReply;
        private volatile StreamObserver<IsWalletReadyResponse> heldWalletReadyReply;
        private volatile StatusRuntimeException changePasswordFailure;
        private volatile boolean changePasswordUnsuccessful;
        // musigd 0a07b80 closes the wallet when neither key of a failed re-key proves
        private volatile boolean changePasswordFailureClosesTheWallet;
        // The passwords which open a closed wallet; after such a failure either one can be the one the file is on
        private volatile Set<String> openingPasswords = Set.of("Wallet-Pa55!");

        @Override
        public void openOrCreateWallet(OpenOrCreateWalletRequest request, StreamObserver<OpenOrCreateWalletResponse> responseObserver) {
            requests.add(request);
            if (failure != null) {
                responseObserver.onError(failure.asRuntimeException());
                return;
            }
            if (reportsWalletDirectory && !walletOnDisk) {
                walletOnDisk = true;
                walletOpen = true;
            }
            if (!walletOpen) {
                if (!openingPasswords.contains(request.getPassword())) {
                    responseObserver.onError(Status.PERMISSION_DENIED.asRuntimeException());
                    return;
                }
                walletOpen = true;
            }
            reply(responseObserver, OpenOrCreateWalletResponse.newBuilder().setSuccess(true).build());
        }

        @Override
        public void subscribeWalletEvents(SubscribeWalletEventsRequest request, StreamObserver<WalletEvent> responseObserver) {
            if (!servesEvents) {
                super.subscribeWalletEvents(request, responseObserver);
                return;
            }
            eventSubscribers.add(responseObserver);
            if (!walletOpen) {
                responseObserver.onError(Status.FAILED_PRECONDITION.withDescription("wallet not open").asRuntimeException());
            }
        }

        @Override
        public void changePassword(ChangePasswordRequest request, StreamObserver<ChangePasswordResponse> responseObserver) {
            requests.add(request);
            if (changePasswordFailure != null) {
                if (changePasswordFailureClosesTheWallet) {
                    walletOpen = false;
                }
                responseObserver.onError(changePasswordFailure);
                return;
            }
            if (!canServe(responseObserver)) {
                return;
            }
            reply(responseObserver, ChangePasswordResponse.newBuilder().setSuccess(!changePasswordUnsuccessful).build());
        }

        @Override
        public void restoreWallet(RestoreWalletRequest request, StreamObserver<RestoreWalletResponse> responseObserver) {
            requests.add(request);
            if (holdRestoreReply) {
                heldRestoreReply = responseObserver;
                return;
            }
            if (restoreFailure != null) {
                responseObserver.onError(restoreFailure.asRuntimeException());
                return;
            }
            walletOnDisk = true;
            walletOpen = true;
            if (restoreAnswerLost) {
                responseObserver.onError(Status.UNAVAILABLE.withDescription("connection reset").asRuntimeException());
                return;
            }
            reply(responseObserver, RestoreWalletResponse.newBuilder().setSuccess(true).build());
        }

        @Override
        public void isWalletReady(IsWalletReadyRequest request, StreamObserver<IsWalletReadyResponse> responseObserver) {
            requests.add(request);
            if (holdWalletReadyReply) {
                heldWalletReadyReply = responseObserver;
                return;
            }
            if (failure != null) {
                responseObserver.onError(failure.asRuntimeException());
                return;
            }
            IsWalletReadyResponse.Builder response = IsWalletReadyResponse.newBuilder().setReady(walletOpen && ready);
            if (reportsWalletDirectory) {
                response.setOpen(walletOpen);
                if (walletDirectoryReadable) {
                    response.setExists(walletOnDisk);
                }
            }
            reply(responseObserver, response.build());
        }

        @Override
        public void getSeedWords(GetSeedWordsRequest request, StreamObserver<GetSeedWordsResponse> responseObserver) {
            requests.add(request);
            if (!canServe(responseObserver)) {
                return;
            }
            reply(responseObserver, GetSeedWordsResponse.newBuilder().addSeedWords("word1").addSeedWords("word2").build());
        }

        @Override
        public void getBalance(GetBalanceRequest request, StreamObserver<GetBalanceResponse> responseObserver) {
            requests.add(request);
            if (holdBalanceReply) {
                heldBalanceReply = responseObserver;
                return;
            }
            if (!canServe(responseObserver)) {
                return;
            }
            reply(responseObserver, GetBalanceResponse.newBuilder()
                    .setBalance(balance)
                    .setConfirmed(1500)
                    .setTrustedPending(500)
                    .setUntrustedPending(untrustedPending)
                    .setImmature(3)
                    .setLocked(40)
                    .build());
        }

        @Override
        public void sendToAddress(SendToAddressRequest request, StreamObserver<SendToAddressResponse> responseObserver) {
            requests.add(request);
            if (!canServe(responseObserver)) {
                return;
            }
            if (sendFailure != null) {
                responseObserver.onError(sendFailure.asRuntimeException());
                return;
            }
            if (broadcastFailedTxId != null) {
                // The daemon records the transaction before the broadcast and names it in this trailer
                io.grpc.Metadata trailers = new io.grpc.Metadata();
                trailers.put(io.grpc.Metadata.Key.of("x-broadcast-failed-txid", io.grpc.Metadata.ASCII_STRING_MARSHALLER),
                        broadcastFailedTxId);
                responseObserver.onError(Status.INTERNAL.withDescription("broadcast failed").asRuntimeException(trailers));
                return;
            }
            reply(responseObserver, SendToAddressResponse.newBuilder().setTxId("sent_tx_id").build());
        }

        @Override
        public void rebroadcastTransaction(RebroadcastTransactionRequest request,
                                           StreamObserver<RebroadcastTransactionResponse> responseObserver) {
            requests.add(request);
            if (rebroadcastFailure != null) {
                responseObserver.onError(rebroadcastFailure.asRuntimeException());
                return;
            }
            if (!canServe(responseObserver)) {
                return;
            }
            reply(responseObserver, RebroadcastTransactionResponse.newBuilder()
                    .addBroadcastTxIds("parent_tx")
                    .addBroadcastTxIds(request.getTxId())
                    .build());
        }

        @Override
        public void getUnusedAddress(GetUnusedAddressRequest request, StreamObserver<GetUnusedAddressResponse> responseObserver) {
            requests.add(request);
            if (!canServe(responseObserver)) {
                return;
            }
            reply(responseObserver, GetUnusedAddressResponse.newBuilder()
                    .setAddress(PubAddressInfo.newBuilder().setAddress(unusedAddresses.remove(0)))
                    .build());
        }

        @Override
        public void getWalletAddresses(GetWalletAddressesRequest request, StreamObserver<GetWalletAddressesResponse> responseObserver) {
            requests.add(request);
            if (addressesFailure != null) {
                responseObserver.onError(addressesFailure.asRuntimeException());
                return;
            }
            if (!canServe(responseObserver)) {
                return;
            }
            reply(responseObserver, GetWalletAddressesResponse.newBuilder()
                    .addAddresses(PubAddressInfo.newBuilder().setAddress("bcrt1qone"))
                    .addAddresses(PubAddressInfo.newBuilder().setAddress("bcrt1qtwo"))
                    .build());
        }

        @Override
        public void listTransactions(ListTransactionsRequest request, StreamObserver<ListTransactionsResponse> responseObserver) {
            requests.add(request);
            if (!canServe(responseObserver)) {
                return;
            }
            reply(responseObserver, ListTransactionsResponse.newBuilder()
                    .addTransactions(bisq.wallet.protobuf.Transaction.newBuilder()
                            .setTxId(transactionId)
                            .addOutputs(TransactionOutput.newBuilder().setValue(1L)
                                    .setAddress(PubAddressInfo.newBuilder().setAddress("bcrt1qpaid")))
                            .addOutputs(TransactionOutput.newBuilder().setValue(2L))
                            .addOutputs(TransactionOutput.newBuilder().setValue(3L)
                                    .setAddress(PubAddressInfo.newBuilder().setAddress("bcrt1qone"))))
                    .build());
        }

        @Override
        public void listUtxos(ListUtxosRequest request, StreamObserver<ListUtxosResponse> responseObserver) {
            requests.add(request);
            if (holdUtxosReply) {
                heldUtxosReply = responseObserver;
                return;
            }
            if (!canServe(responseObserver)) {
                return;
            }
            reply(responseObserver, utxosResponse(firstUtxoLocked));
        }

        private ListUtxosResponse utxosResponse(boolean firstLocked) {
            return ListUtxosResponse.newBuilder()
                    .addUtxos(Utxo.newBuilder().setTxId("tx1").setAmount(1L).setIsLocked(firstLocked)
                            .setAddress(PubAddressInfo.newBuilder().setAddress("bcrt1qowned")))
                    .addUtxos(Utxo.newBuilder().setTxId("tx2").setAmount(2L))
                    .build();
        }

        private boolean canServe(StreamObserver<?> responseObserver) {
            if (failure != null) {
                responseObserver.onError(failure.asRuntimeException());
                return false;
            }
            if (!walletOpen) {
                responseObserver.onError(Status.FAILED_PRECONDITION.withDescription("wallet not open").asRuntimeException());
                return false;
            }
            return true;
        }

        private <T> void reply(StreamObserver<T> responseObserver, T response) {
            responseObserver.onNext(response);
            responseObserver.onCompleted();
        }
    }
}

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

import bisq.common.mu_sig.MusigdOutcome;
import bisq.common.mu_sig.MusigdReason;
import bisq.musigd.protobuf.ErrorDetail;
import bisq.musigd.protobuf.Outcome;
import bisq.musigd.protobuf.Reason;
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
import bisq.wallet.protobuf.RestoreWalletRequest;
import bisq.wallet.protobuf.RestoreWalletResponse;
import bisq.wallet.protobuf.SendToAddressRequest;
import bisq.wallet.protobuf.SendToAddressResponse;
import bisq.wallet.protobuf.Transaction;
import bisq.wallet.protobuf.WalletGrpc;
import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.google.common.util.concurrent.MoreExecutors;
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
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.Answers;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.slf4j.LoggerFactory;

import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.verify;

@ExtendWith(MockitoExtension.class)
class WalletGrpcClientTest {

    private final List<ManagedChannel> channels = new ArrayList<>();

    @Mock(answer = Answers.CALLS_REAL_METHODS)
    private WalletGrpc.WalletImplBase serviceImpl;

    private String serverName;
    private Server server;
    private WalletGrpcClient client;

    @BeforeEach
    void setUp() throws Exception {
        serverName = InProcessServerBuilder.generateName();
        server = InProcessServerBuilder.forName(serverName)
                .directExecutor()
                .addService(serviceImpl)
                .build()
                .start();

        client = new WalletGrpcClient(createChannel(serverName));
        client.initialize();
    }

    @AfterEach
    void tearDown() {
        channels.forEach(ManagedChannel::shutdownNow);
        server.shutdownNow();
    }

    @Test
    void aCallWhichOutlastsTheDeadlineFailsAsTimedOut() {
        doAnswer(invocation -> null).when(serviceImpl).getBalance(any(), any());
        WalletGrpcClient shortDeadlineClient = new WalletGrpcClient(createChannel(serverName), Duration.ofMillis(200));
        shortDeadlineClient.initialize();

        CompletableFuture<GetBalanceResponse> future = shortDeadlineClient.requestBalance();
        ExecutionException exception = assertThrows(ExecutionException.class, () -> future.get(5, TimeUnit.SECONDS));

        WalletException walletException = assertInstanceOf(WalletException.class, exception.getCause());
        assertEquals(WalletException.Reason.CALL_TIMED_OUT, walletException.getReason());
    }

    // musigd records a send within 60 s of its arrival or never (bisq-musig 0a07b80, SendToAddress), and the
    // broadcast follows the record. A deadline below that would end a send which the daemon still makes cleanly, or
    // turn its clean refusal at the wait limit into an unknown outcome.
    @Test
    void aSendHasItsOwnDeadlineAboveTheWaitLimitOfTheDaemonPlusABroadcast() throws Exception {
        AtomicReference<Long> remainingSeconds = new AtomicReference<>();
        doAnswer(invocation -> {
            io.grpc.Deadline deadline = Context.current().getDeadline();
            remainingSeconds.set(deadline == null ? null : deadline.timeRemaining(TimeUnit.SECONDS));
            StreamObserver<SendToAddressResponse> responseObserver = invocation.getArgument(1);
            responseObserver.onNext(SendToAddressResponse.newBuilder().setTxId("tx").build());
            responseObserver.onCompleted();
            return null;
        }).when(serviceImpl).sendToAddress(any(), any());

        client.sendToAddress(SendToAddressRequest.newBuilder().build()).get(5, TimeUnit.SECONDS);

        assertEquals(Duration.ofSeconds(90), WalletGrpcClient.SEND_DEADLINE);
        assertTrue(remainingSeconds.get() != null && remainingSeconds.get() > 85 && remainingSeconds.get() <= 90,
                "remaining deadline of the send at the daemon: " + remainingSeconds.get() + " s");
    }

    // A send which outlasts its deadline may still have paid: CALL_TIMED_OUT, no stated outcome
    @Test
    void aSendWhichOutlastsItsDeadlineFailsAsTimedOutWithoutAKnownOutcome() {
        doAnswer(invocation -> null).when(serviceImpl).sendToAddress(any(), any());
        WalletGrpcClient shortDeadlineClient = new WalletGrpcClient(createChannel(serverName), Duration.ofSeconds(60),
                Duration.ofMillis(200));
        shortDeadlineClient.initialize();

        CompletableFuture<SendToAddressResponse> future = shortDeadlineClient.sendToAddress(SendToAddressRequest.newBuilder().build());
        ExecutionException exception = assertThrows(ExecutionException.class, () -> future.get(5, TimeUnit.SECONDS));

        WalletException walletException = assertInstanceOf(WalletException.class, exception.getCause());
        assertEquals(WalletException.Reason.CALL_TIMED_OUT, walletException.getReason());
        assertEquals(Optional.empty(), walletException.getDaemonOutcome());
        assertTrue(WalletCallOutcome.isUnknown(walletException));
    }

    @Test
    void getUnusedAddress() throws ExecutionException, InterruptedException {
        var response = GetUnusedAddressResponse.newBuilder()
                .setAddress(PubAddressInfo.newBuilder().setAddress("test_address"))
                .build();
        doAnswer(invocation -> {
            StreamObserver<GetUnusedAddressResponse> responseObserver = invocation.getArgument(1);
            responseObserver.onNext(response);
            responseObserver.onCompleted();
            return null;
        }).when(serviceImpl).getUnusedAddress(any(GetUnusedAddressRequest.class), any());

        var result = client.getUnusedAddress().get();
        assertEquals("test_address", result.getAddress().getAddress());
    }

    @Test
    void requestBalance() throws ExecutionException, InterruptedException {
        var response = GetBalanceResponse.newBuilder()
                .setBalance(1000L)
                .build();
        doAnswer(invocation -> {
            StreamObserver<GetBalanceResponse> responseObserver = invocation.getArgument(1);
            responseObserver.onNext(response);
            responseObserver.onCompleted();
            return null;
        }).when(serviceImpl).getBalance(any(GetBalanceRequest.class), any());

        var result = client.requestBalance().get();
        assertEquals(1000L, result.getBalance());
    }

    @Test
    void getSeedWords() throws ExecutionException, InterruptedException {
        var response = GetSeedWordsResponse.newBuilder()
                .addSeedWords("word1")
                .addSeedWords("word2")
                .build();
        doAnswer(invocation -> {
            StreamObserver<GetSeedWordsResponse> responseObserver = invocation.getArgument(1);
            responseObserver.onNext(response);
            responseObserver.onCompleted();
            return null;
        }).when(serviceImpl).getSeedWords(any(GetSeedWordsRequest.class), any());

        var result = client.getSeedWords("Wallet-Pa55!").get();
        ArgumentCaptor<GetSeedWordsRequest> request = ArgumentCaptor.forClass(GetSeedWordsRequest.class);
        verify(serviceImpl).getSeedWords(request.capture(), any());
        assertEquals("Wallet-Pa55!", request.getValue().getPassword());
        assertEquals(2, result.getSeedWordsList().size());
        assertEquals("word1", result.getSeedWords(0));
        assertEquals("word2", result.getSeedWords(1));
    }

    @Test
    void listTransactions() throws ExecutionException, InterruptedException {
        var response = ListTransactionsResponse.newBuilder()
                .addTransactions(Transaction.newBuilder().setTxId("tx1").build())
                .build();
        doAnswer(invocation -> {
            StreamObserver<ListTransactionsResponse> responseObserver = invocation.getArgument(1);
            responseObserver.onNext(response);
            responseObserver.onCompleted();
            return null;
        }).when(serviceImpl).listTransactions(any(ListTransactionsRequest.class), any());

        var result = client.listTransactions().get();
        assertEquals(1, result.getTransactionsList().size());
        assertEquals("tx1", result.getTransactions(0).getTxId());
    }

    // Each answer can have the size of the message limit, so no two are read at the same time
    @Test
    void oneTransactionListIsReadAtATime() throws Exception {
        List<StreamObserver<ListTransactionsResponse>> calls = holdTransactionLists();
        CompletableFuture<ListTransactionsResponse> first = client.listTransactions();
        CompletableFuture<ListTransactionsResponse> second = client.listTransactions();
        CompletableFuture<ListTransactionsResponse> third = client.listTransactions(Duration.ofSeconds(45));
        assertEquals(1, calls.size());

        answer(calls.get(0), "tx1");

        assertEquals("tx1", first.get(5, TimeUnit.SECONDS).getTransactions(0).getTxId());
        assertEquals(2, calls.size(), "the others share one list, which is read after their request");
        answer(calls.get(1), "tx2");
        assertEquals("tx2", second.get(5, TimeUnit.SECONDS).getTransactions(0).getTxId());
        assertEquals("tx2", third.get(5, TimeUnit.SECONDS).getTransactions(0).getTxId());
        assertEquals(2, calls.size());
    }

    @Test
    void aTransactionListWhichWaitsForAnotherOneTimesOutAtItsOwnDeadline() throws Exception {
        List<StreamObserver<ListTransactionsResponse>> calls = holdTransactionLists();
        client.listTransactions();

        CompletableFuture<ListTransactionsResponse> waiting = client.listTransactions(Duration.ofMillis(20));

        WalletException exception = getWalletException(waiting);
        assertEquals(WalletException.Reason.CALL_TIMED_OUT, exception.getReason());
        assertEquals(1, calls.size());
    }

    private List<StreamObserver<ListTransactionsResponse>> holdTransactionLists() {
        List<StreamObserver<ListTransactionsResponse>> calls = new CopyOnWriteArrayList<>();
        doAnswer(invocation -> {
            calls.add(invocation.getArgument(1));
            return null;
        }).when(serviceImpl).listTransactions(any(ListTransactionsRequest.class), any());
        return calls;
    }

    private static void answer(StreamObserver<ListTransactionsResponse> call, String txId) {
        call.onNext(ListTransactionsResponse.newBuilder()
                .addTransactions(Transaction.newBuilder().setTxId(txId)).build());
        call.onCompleted();
    }

    @Test
    void listUtxos() throws ExecutionException, InterruptedException {
        var response = ListUtxosResponse.newBuilder()
                .addUtxos(bisq.wallet.protobuf.Utxo.newBuilder().setTxId("utxo1").build())
                .build();
        doAnswer(invocation -> {
            StreamObserver<ListUtxosResponse> responseObserver = invocation.getArgument(1);
            responseObserver.onNext(response);
            responseObserver.onCompleted();
            return null;
        }).when(serviceImpl).listUtxos(any(ListUtxosRequest.class), any());

        var result = client.listUtxos().get();
        assertEquals(1, result.getUtxosList().size());
        assertEquals("utxo1", result.getUtxos(0).getTxId());
    }

    @Test
    void requestWalletAddresses() throws ExecutionException, InterruptedException {
        var response = GetWalletAddressesResponse.newBuilder()
                .addAddresses(PubAddressInfo.newBuilder().setAddress("address1"))
                .addAddresses(PubAddressInfo.newBuilder().setAddress("address2"))
                .build();
        doAnswer(invocation -> {
            StreamObserver<GetWalletAddressesResponse> responseObserver = invocation.getArgument(1);
            responseObserver.onNext(response);
            responseObserver.onCompleted();
            return null;
        }).when(serviceImpl).getWalletAddresses(any(GetWalletAddressesRequest.class), any());

        var result = client.requestWalletAddresses().get();
        assertEquals(2, result.getAddressesList().size());
        assertEquals("address1", result.getAddresses(0).getAddress());
        assertEquals("address2", result.getAddresses(1).getAddress());
    }

    @Test
    void openOrCreateWalletSendsThePassword() throws ExecutionException, InterruptedException {
        doAnswer(invocation -> {
            StreamObserver<OpenOrCreateWalletResponse> responseObserver = invocation.getArgument(1);
            responseObserver.onNext(OpenOrCreateWalletResponse.newBuilder().setSuccess(true).build());
            responseObserver.onCompleted();
            return null;
        }).when(serviceImpl).openOrCreateWallet(any(OpenOrCreateWalletRequest.class), any());

        var result = client.openOrCreateWallet("Wallet-Pa55!").get();

        ArgumentCaptor<OpenOrCreateWalletRequest> request = ArgumentCaptor.forClass(OpenOrCreateWalletRequest.class);
        verify(serviceImpl).openOrCreateWallet(request.capture(), any());
        assertEquals("Wallet-Pa55!", request.getValue().getPassword());
        assertTrue(result.getSuccess());
    }

    @Test
    void changePasswordSendsBothPasswords() throws ExecutionException, InterruptedException {
        doAnswer(invocation -> {
            StreamObserver<ChangePasswordResponse> responseObserver = invocation.getArgument(1);
            responseObserver.onNext(ChangePasswordResponse.newBuilder().setSuccess(true).build());
            responseObserver.onCompleted();
            return null;
        }).when(serviceImpl).changePassword(any(ChangePasswordRequest.class), any());

        var result = client.changePassword("Old-Pa55!", "New-Pa55!").get();

        ArgumentCaptor<ChangePasswordRequest> request = ArgumentCaptor.forClass(ChangePasswordRequest.class);
        verify(serviceImpl).changePassword(request.capture(), any());
        assertEquals("Old-Pa55!", request.getValue().getOldPassword());
        assertEquals("New-Pa55!", request.getValue().getNewPassword());
        assertTrue(result.getSuccess());
    }

    @Test
    void isWalletReady() throws ExecutionException, InterruptedException {
        var response = IsWalletReadyResponse.newBuilder().setReady(true).build();
        doAnswer(invocation -> {
            StreamObserver<IsWalletReadyResponse> responseObserver = invocation.getArgument(1);
            responseObserver.onNext(response);
            responseObserver.onCompleted();
            return null;
        }).when(serviceImpl).isWalletReady(any(IsWalletReadyRequest.class), any());

        var result = client.isWalletReady().get();
        assertTrue(result.getReady());
    }

    @Test
    void sendToAddress() throws ExecutionException, InterruptedException {
        var response = SendToAddressResponse.newBuilder().setTxId("sent_tx_id").build();
        doAnswer(invocation -> {
            StreamObserver<SendToAddressResponse> responseObserver = invocation.getArgument(1);
            responseObserver.onNext(response);
            responseObserver.onCompleted();
            return null;
        }).when(serviceImpl).sendToAddress(any(SendToAddressRequest.class), any());

        var request = SendToAddressRequest.newBuilder().build();
        var result = client.sendToAddress(request).get();
        assertEquals("sent_tx_id", result.getTxId());
    }

    @Test
    void closedWalletFailsWithWalletNotOpen() {
        doAnswer(invocation -> {
            StreamObserver<GetBalanceResponse> responseObserver = invocation.getArgument(1);
            responseObserver.onError(Status.FAILED_PRECONDITION
                    .withDescription("wallet is not open; call OpenOrCreateWallet first")
                    .asRuntimeException());
            return null;
        }).when(serviceImpl).getBalance(any(GetBalanceRequest.class), any());

        WalletException exception = getWalletException(client.requestBalance());

        assertEquals(WalletException.Reason.WALLET_NOT_OPEN, exception.getReason());
        StatusRuntimeException cause = assertInstanceOf(StatusRuntimeException.class, exception.getCause());
        assertEquals(Status.Code.FAILED_PRECONDITION, cause.getStatus().getCode());
    }

    @Test
    void rejectedPasswordFailsWithWrongPassword() {
        doAnswer(invocation -> {
            StreamObserver<SendToAddressResponse> responseObserver = invocation.getArgument(1);
            responseObserver.onError(Status.PERMISSION_DENIED
                    .withDescription("invalid wallet password")
                    .asRuntimeException());
            return null;
        }).when(serviceImpl).sendToAddress(any(SendToAddressRequest.class), any());

        var request = SendToAddressRequest.newBuilder().setPassphrase("wrong").build();
        WalletException exception = getWalletException(client.sendToAddress(request));

        assertEquals(WalletException.Reason.WRONG_PASSWORD, exception.getReason());
    }

    // A call without a password keeps the daemon's reason; OpenOrCreateWallet, which used to be the example here, keeps
    // none (theDescriptionOfAFailedOpenIsNeitherLoggedNorKept)
    @Test
    void refusedRequestFailsWithInvalidRequestAndTheDaemonsReason() {
        doAnswer(invocation -> {
            StreamObserver<ListTransactionsResponse> responseObserver = invocation.getArgument(1);
            responseObserver.onError(Status.INVALID_ARGUMENT
                    .withDescription("page size out of range")
                    .asRuntimeException());
            return null;
        }).when(serviceImpl).listTransactions(any(ListTransactionsRequest.class), any());

        WalletException exception = getWalletException(client.listTransactions());

        assertEquals(WalletException.Reason.INVALID_REQUEST, exception.getReason());
        assertEquals(Optional.of("page size out of range"), exception.getDetail());
    }

    @Test
    void internalDaemonErrorFailsWithDaemonError() {
        doAnswer(invocation -> {
            StreamObserver<ListTransactionsResponse> responseObserver = invocation.getArgument(1);
            responseObserver.onError(Status.INTERNAL.withDescription("sync failed").asRuntimeException());
            return null;
        }).when(serviceImpl).listTransactions(any(ListTransactionsRequest.class), any());

        WalletException exception = getWalletException(client.listTransactions());

        assertEquals(WalletException.Reason.DAEMON_ERROR, exception.getReason());
        assertEquals(Optional.of("sync failed"), exception.getDetail());
    }

    // A send which ends like this may have reached the daemon, so the error must not read as the daemon's refusal
    @ParameterizedTest
    @EnumSource(value = Status.Code.class, names = {"CANCELLED", "UNKNOWN"})
    void aStatusWhichTheClientLibrarySetsCarriesNoDaemonDetail(Status.Code code) {
        doAnswer(invocation -> {
            StreamObserver<ListTransactionsResponse> responseObserver = invocation.getArgument(1);
            responseObserver.onError(Status.fromCode(code).withDescription("connection reset").asRuntimeException());
            return null;
        }).when(serviceImpl).listTransactions(any(ListTransactionsRequest.class), any());

        WalletException exception = getWalletException(client.listTransactions());

        assertEquals(WalletException.Reason.DAEMON_ERROR, exception.getReason());
        assertEquals(Optional.empty(), exception.getDetail());
    }

    @Test
    void aSendWhoseBroadcastFailedNamesTheRecordedTransaction() {
        String txId = "a".repeat(64);
        doAnswer(invocation -> {
            StreamObserver<SendToAddressResponse> responseObserver = invocation.getArgument(1);
            io.grpc.Metadata trailers = new io.grpc.Metadata();
            trailers.put(io.grpc.Metadata.Key.of("x-broadcast-failed-txid", io.grpc.Metadata.ASCII_STRING_MARSHALLER), txId);
            responseObserver.onError(Status.INTERNAL.withDescription("broadcast failed").asRuntimeException(trailers));
            return null;
        }).when(serviceImpl).sendToAddress(any(SendToAddressRequest.class), any());

        WalletException exception = getWalletException(client.sendToAddress(SendToAddressRequest.newBuilder().build()));

        assertEquals(WalletException.Reason.BROADCAST_FAILED, exception.getReason());
        assertEquals(Optional.of(txId), exception.getUnbroadcastTxId());
    }

    @Test
    void aMalformedBroadcastFailureTxIdIsAnOrdinaryDaemonError() {
        doAnswer(invocation -> {
            StreamObserver<SendToAddressResponse> responseObserver = invocation.getArgument(1);
            io.grpc.Metadata trailers = new io.grpc.Metadata();
            trailers.put(io.grpc.Metadata.Key.of("x-broadcast-failed-txid", io.grpc.Metadata.ASCII_STRING_MARSHALLER), "not-a-txid");
            responseObserver.onError(Status.INTERNAL.withDescription("broadcast failed").asRuntimeException(trailers));
            return null;
        }).when(serviceImpl).sendToAddress(any(SendToAddressRequest.class), any());

        WalletException exception = getWalletException(client.sendToAddress(SendToAddressRequest.newBuilder().build()));

        assertEquals(WalletException.Reason.DAEMON_ERROR, exception.getReason());
        assertEquals(Optional.empty(), exception.getUnbroadcastTxId());
    }

    @Test
    void unreachableDaemonFailsWithDaemonUnavailable() {
        WalletGrpcClient unreachableClient = new WalletGrpcClient(createChannel(InProcessServerBuilder.generateName()));
        unreachableClient.initialize();

        WalletException exception = getWalletException(unreachableClient.requestBalance());

        assertEquals(WalletException.Reason.DAEMON_UNAVAILABLE, exception.getReason());
    }

    @Test
    void unstubbedCallFailsWithUnsupportedCall() {
        WalletException exception = getWalletException(client.changePassword("Old-Pa55!", "New-Pa55!"));
        assertEquals(WalletException.Reason.UNSUPPORTED_CALL, exception.getReason());
    }

    @Test
    void callsBeforeInitializeFailWithClientNotReady() {
        WalletGrpcClient uninitializedClient = new WalletGrpcClient(createChannel(serverName));

        assertEquals(WalletException.Reason.CLIENT_NOT_READY,
                getWalletException(uninitializedClient.requestBalance()).getReason());
        assertEquals(WalletException.Reason.CLIENT_NOT_READY,
                getWalletException(uninitializedClient.openOrCreateWallet("Wallet-Pa55!")).getReason());
    }

    @Test
    void callsAfterShutdownFailWithClientNotReady() {
        client.shutdown();

        assertEquals(WalletException.Reason.CLIENT_NOT_READY,
                getWalletException(client.requestBalance()).getReason());
        assertEquals(WalletException.Reason.CLIENT_NOT_READY,
                getWalletException(client.openOrCreateWallet("Wallet-Pa55!")).getReason());
    }

    @Test
    void cancellingTheReturnedFutureCancelsTheCall() throws InterruptedException {
        CountDownLatch callCancelled = new CountDownLatch(1);
        doAnswer(invocation -> {
            Context.current().addListener(context -> callCancelled.countDown(), MoreExecutors.directExecutor());
            return null;
        }).when(serviceImpl).getBalance(any(GetBalanceRequest.class), any());

        CompletableFuture<GetBalanceResponse> future = client.requestBalance();
        future.cancel(true);

        assertTrue(future.isCancelled());
        assertTrue(callCancelled.await(5, TimeUnit.SECONDS));
    }

    @Test
    void cancelledStatusFromTheDaemonFailsWithDaemonError() {
        doAnswer(invocation -> {
            StreamObserver<GetBalanceResponse> responseObserver = invocation.getArgument(1);
            responseObserver.onError(Status.CANCELLED.asRuntimeException());
            return null;
        }).when(serviceImpl).getBalance(any(GetBalanceRequest.class), any());

        CompletableFuture<GetBalanceResponse> future = client.requestBalance();

        assertEquals(WalletException.Reason.DAEMON_ERROR, getWalletException(future).getReason());
        assertFalse(future.isCancelled());
    }

    @Test
    void dependentStagesSeeTheWalletExceptionAsCause() {
        doAnswer(invocation -> {
            StreamObserver<GetBalanceResponse> responseObserver = invocation.getArgument(1);
            responseObserver.onError(Status.FAILED_PRECONDITION.asRuntimeException());
            return null;
        }).when(serviceImpl).getBalance(any(GetBalanceRequest.class), any());

        CompletableFuture<Long> balance = client.requestBalance().thenApply(GetBalanceResponse::getBalance);

        CompletionException exception = assertThrows(CompletionException.class, balance::join);
        WalletException walletException = assertInstanceOf(WalletException.class, exception.getCause());
        assertEquals(WalletException.Reason.WALLET_NOT_OPEN, walletException.getReason());
    }

    @Test
    void eachFailedCallLogsOneWarningWithoutTheRequest() {
        doAnswer(invocation -> {
            StreamObserver<SendToAddressResponse> responseObserver = invocation.getArgument(1);
            responseObserver.onError(Status.PERMISSION_DENIED.withDescription("invalid wallet password").asRuntimeException());
            return null;
        }).when(serviceImpl).sendToAddress(any(SendToAddressRequest.class), any());
        doAnswer(invocation -> {
            StreamObserver<GetBalanceResponse> responseObserver = invocation.getArgument(1);
            responseObserver.onNext(GetBalanceResponse.newBuilder().setBalance(1000L).build());
            responseObserver.onCompleted();
            return null;
        }).when(serviceImpl).getBalance(any(GetBalanceRequest.class), any());
        doAnswer(invocation -> null).when(serviceImpl).isWalletReady(any(IsWalletReadyRequest.class), any());

        Logger logger = (Logger) LoggerFactory.getLogger(WalletGrpcClient.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        try {
            var request = SendToAddressRequest.newBuilder()
                    .setPassphrase("secret-passphrase")
                    .setAddress(PubAddressInfo.newBuilder().setAddress("bcrt1qaddress"))
                    .build();
            getWalletException(client.sendToAddress(request));
            client.requestBalance().join();
            client.isWalletReady().cancel(true);
            getWalletException(client.sendToAddress(request));
        } finally {
            logger.detachAppender(appender);
        }

        List<String> warnings = appender.list.stream()
                .filter(event -> event.getLevel() == Level.WARN)
                .map(ILoggingEvent::getFormattedMessage)
                .toList();
        assertEquals(2, warnings.size());
        warnings.forEach(warning -> {
            assertTrue(warning.contains("SendToAddress"));
            assertFalse(warning.contains("secret-passphrase"));
        });
    }

    // Without a cookie no call leaves the client, so the outcome is known also for a call which changes state
    @Test
    void aCallWhichWasNeverSentHasAKnownOutcome(@TempDir Path appDataDir) {
        WalletGrpcClient withoutCookie = new WalletGrpcClient(appDataDir.resolve("musigd.cookie"));
        withoutCookie.initialize();
        try {
            WalletException exception = getWalletException(
                    withoutCookie.restoreWallet(List.of("zoo", "zoo"), "Wallet-Pa55!"));

            assertEquals(WalletException.Reason.DAEMON_UNAVAILABLE, exception.getReason());
            assertEquals(Optional.of(MusigdOutcome.NOT_APPLIED_RETRYABLE), exception.getDaemonOutcome());
        } finally {
            withoutCookie.shutdown();
        }
    }

    // A daemon could quote a seed word in the description of a refused restore: it is neither logged nor kept, also not
    // in the cause, while the daemon's reason still decides
    @Test
    void theDescriptionOfAFailedRestoreIsNeitherLoggedNorKept() {
        String quotedWord = "unknown word: abandonx";
        doAnswer(invocation -> {
            StreamObserver<RestoreWalletResponse> responseObserver = invocation.getArgument(1);
            responseObserver.onError(MusigdTestErrors.failure(Status.Code.INVALID_ARGUMENT, quotedWord,
                    Reason.REASON_INVALID_REQUEST, Outcome.OUTCOME_NOT_APPLIED_PERMANENT));
            return null;
        }).when(serviceImpl).restoreWallet(any(RestoreWalletRequest.class), any());

        Logged<WalletException> logged = walletLogsOf(() ->
                getWalletException(client.restoreWallet(List.of("abandonx", "zoo"), "Wallet-Pa55!")));
        WalletException exception = logged.result();
        List<ILoggingEvent> logs = logged.logs();

        assertEquals(WalletException.Reason.INVALID_REQUEST, exception.getReason());
        assertEquals(Optional.of(MusigdOutcome.NOT_APPLIED_PERMANENT), exception.getDaemonOutcome());
        assertEquals(Optional.empty(), exception.getDetail());
        for (Throwable t = exception; t != null; t = t.getCause()) {
            assertFalse(String.valueOf(t.getMessage()).contains("abandonx"), t.getClass().getName());
        }
        assertFalse(logs.isEmpty());
        logs.forEach(event -> {
            assertFalse(event.getFormattedMessage().contains("abandonx"));
            assertFalse(event.getFormattedMessage().contains("Wallet-Pa55!"));
        });
    }

    // The same for a refused password change, whose request carries the current and the new wallet password
    @Test
    void theDescriptionOfAFailedPasswordChangeIsNeitherLoggedNorKept() {
        String oldPassword = "Old-Pa55word!";
        String newPassword = "New-Pa55word!";
        doAnswer(invocation -> {
            StreamObserver<ChangePasswordResponse> responseObserver = invocation.getArgument(1);
            responseObserver.onError(MusigdTestErrors.failure(Status.Code.INVALID_ARGUMENT,
                    "new password " + newPassword + " breaks the rules; old password " + oldPassword,
                    Reason.REASON_WEAK_PASSWORD, Outcome.OUTCOME_NOT_APPLIED_PERMANENT));
            return null;
        }).when(serviceImpl).changePassword(any(ChangePasswordRequest.class), any());

        Logged<WalletException> logged = walletLogsOf(() -> getWalletException(client.changePassword(oldPassword, newPassword)));
        WalletException exception = logged.result();
        List<ILoggingEvent> logs = logged.logs();

        assertEquals(WalletException.Reason.INVALID_REQUEST, exception.getReason());
        assertEquals(Optional.of(MusigdOutcome.NOT_APPLIED_PERMANENT), exception.getDaemonOutcome());
        assertEquals(Optional.empty(), exception.getDetail());
        for (Throwable t = exception; t != null; t = t.getCause()) {
            assertFalse(String.valueOf(t.getMessage()).contains(oldPassword), t.getClass().getName());
            assertFalse(String.valueOf(t.getMessage()).contains(newPassword), t.getClass().getName());
        }
        assertFalse(logs.isEmpty());
        logs.forEach(event -> {
            assertFalse(event.getFormattedMessage().contains(oldPassword));
            assertFalse(event.getFormattedMessage().contains(newPassword));
        });
    }

    // The same for GetSeedWords, whose request carries the wallet password; its texts in the app are fixed
    // (WalletSeedWordsErrors)
    @Test
    void theDescriptionOfAFailedSeedWordsCallIsNeitherLoggedNorKept() {
        String password = "Seed-Pa55word!";
        doAnswer(invocation -> {
            StreamObserver<GetSeedWordsResponse> responseObserver = invocation.getArgument(1);
            responseObserver.onError(MusigdTestErrors.failure(Status.Code.PERMISSION_DENIED,
                    "password " + password + " does not open the wallet",
                    Reason.REASON_WRONG_PASSWORD, Outcome.OUTCOME_NOT_APPLIED_PERMANENT));
            return null;
        }).when(serviceImpl).getSeedWords(any(GetSeedWordsRequest.class), any());

        Logged<WalletException> logged = walletLogsOf(() -> getWalletException(client.getSeedWords(password)));
        WalletException exception = logged.result();
        List<ILoggingEvent> logs = logged.logs();

        assertEquals(WalletException.Reason.WRONG_PASSWORD, exception.getReason());
        assertEquals(Optional.empty(), exception.getDetail());
        for (Throwable t = exception; t != null; t = t.getCause()) {
            assertFalse(String.valueOf(t.getMessage()).contains(password), t.getClass().getName());
        }
        assertFalse(logs.isEmpty());
        logs.forEach(event -> assertFalse(event.getFormattedMessage().contains(password)));
    }

    // The same for OpenOrCreateWallet, whose request carries the wallet password; its texts in the app are fixed
    // (WalletOpenErrors)
    @Test
    void theDescriptionOfAFailedOpenIsNeitherLoggedNorKept() {
        String password = "Open-Pa55word!";
        doAnswer(invocation -> {
            StreamObserver<OpenOrCreateWalletResponse> responseObserver = invocation.getArgument(1);
            responseObserver.onError(MusigdTestErrors.failure(Status.Code.INVALID_ARGUMENT,
                    "password " + password + " breaks the rules",
                    Reason.REASON_WEAK_PASSWORD, Outcome.OUTCOME_NOT_APPLIED_PERMANENT));
            return null;
        }).when(serviceImpl).openOrCreateWallet(any(OpenOrCreateWalletRequest.class), any());

        Logged<WalletException> logged = walletLogsOf(() -> getWalletException(client.openOrCreateWallet(password)));
        WalletException exception = logged.result();
        List<ILoggingEvent> logs = logged.logs();

        assertEquals(WalletException.Reason.INVALID_REQUEST, exception.getReason());
        assertEquals(Optional.of(MusigdOutcome.NOT_APPLIED_PERMANENT), exception.getDaemonOutcome());
        assertEquals(Optional.empty(), exception.getDetail());
        for (Throwable t = exception; t != null; t = t.getCause()) {
            assertFalse(String.valueOf(t.getMessage()).contains(password), t.getClass().getName());
        }
        assertFalse(logs.isEmpty());
        logs.forEach(event -> assertFalse(event.getFormattedMessage().contains(password)));
    }

    // SendToAddress keeps the daemon's description, the node's reason of a refused payment, unless it quotes the
    // passphrase of the request; the reason and the outcome still decide (password-protection.md rule 6)
    @Test
    void aSendFailureWhichQuotesThePassphraseIsNeitherLoggedNorKept() {
        String passphrase = "Send-Pa55word!";
        AtomicReference<String> description = new AtomicReference<>("bad passphrase " + passphrase + " in request");
        doAnswer(invocation -> {
            StreamObserver<SendToAddressResponse> responseObserver = invocation.getArgument(1);
            responseObserver.onError(MusigdTestErrors.failure(Status.Code.FAILED_PRECONDITION, description.get(),
                    Reason.REASON_INSUFFICIENT_FUNDS, Outcome.OUTCOME_NOT_APPLIED_RETRYABLE));
            return null;
        }).when(serviceImpl).sendToAddress(any(SendToAddressRequest.class), any());
        var request = SendToAddressRequest.newBuilder().setPassphrase(passphrase).build();

        Logged<WalletException> logged = walletLogsOf(() -> getWalletException(client.sendToAddress(request)));
        WalletException exception = logged.result();

        assertEquals(WalletException.Reason.DAEMON_ERROR, exception.getReason());
        assertEquals(Optional.of(MusigdOutcome.NOT_APPLIED_RETRYABLE), exception.getDaemonOutcome());
        assertEquals(Optional.of(MusigdReason.INSUFFICIENT_FUNDS), exception.getDaemonReason());
        assertEquals(Optional.empty(), exception.getDetail());
        for (Throwable t = exception; t != null; t = t.getCause()) {
            assertFalse(String.valueOf(t.getMessage()).contains(passphrase), t.getClass().getName());
        }
        assertFalse(logged.logs().isEmpty());
        logged.logs().forEach(event -> assertFalse(event.getFormattedMessage().contains(passphrase)));

        description.set("insufficient funds");
        WalletException withoutQuote = getWalletException(client.sendToAddress(request));
        assertEquals(Optional.of("insufficient funds"), withoutQuote.getDetail());
    }

    // Every reason of daemon.proto has a row, so a new reason forces a decision. The detail decides over the status code,
    // which is the same for every row here. BROADCAST_FAILED without a txid is a daemon error; with one it is
    // BROADCAST_FAILED (aBroadcastFailureDetailNamesTheRecordedTransaction).
    private static final Map<MusigdReason, WalletException.Reason> WALLET_REASON_OF_DAEMON_REASON = Map.ofEntries(
            Map.entry(MusigdReason.UNSPECIFIED, WalletException.Reason.DAEMON_ERROR),
            Map.entry(MusigdReason.STORE_LOCKED, WalletException.Reason.DAEMON_UNAVAILABLE),
            Map.entry(MusigdReason.DAEMON_NOT_READY, WalletException.Reason.DAEMON_UNAVAILABLE),
            Map.entry(MusigdReason.CHAIN_BACKEND_UNAVAILABLE, WalletException.Reason.DAEMON_UNAVAILABLE),
            Map.entry(MusigdReason.SHUTTING_DOWN, WalletException.Reason.DAEMON_UNAVAILABLE),
            Map.entry(MusigdReason.UNAUTHENTICATED, WalletException.Reason.DAEMON_UNAVAILABLE),
            Map.entry(MusigdReason.WALLET_NOT_OPEN, WalletException.Reason.WALLET_NOT_OPEN),
            Map.entry(MusigdReason.TX_NOT_YET_VALID, WalletException.Reason.DAEMON_ERROR),
            Map.entry(MusigdReason.INSUFFICIENT_FUNDS, WalletException.Reason.DAEMON_ERROR),
            Map.entry(MusigdReason.FEE_ESTIMATE_STALE, WalletException.Reason.DAEMON_ERROR),
            Map.entry(MusigdReason.TRADE_UNRECONCILED, WalletException.Reason.DAEMON_ERROR),
            Map.entry(MusigdReason.ILLEGAL_STATE, WalletException.Reason.DAEMON_ERROR),
            Map.entry(MusigdReason.CONFLICTING_REPLAY, WalletException.Reason.DAEMON_ERROR),
            Map.entry(MusigdReason.SETUP_ABORTED, WalletException.Reason.DAEMON_ERROR),
            Map.entry(MusigdReason.TRADE_DEGRADED, WalletException.Reason.DAEMON_ERROR),
            Map.entry(MusigdReason.TRADE_QUARANTINED, WalletException.Reason.DAEMON_ERROR),
            Map.entry(MusigdReason.FEE_TOO_LOW, WalletException.Reason.DAEMON_ERROR),
            Map.entry(MusigdReason.FEE_RATE_MISMATCH, WalletException.Reason.DAEMON_ERROR),
            Map.entry(MusigdReason.PAYOUT_NOT_BUILDABLE, WalletException.Reason.DAEMON_ERROR),
            Map.entry(MusigdReason.INPUTS_SPENT, WalletException.Reason.DAEMON_ERROR),
            Map.entry(MusigdReason.TX_ALREADY_CONFIRMED, WalletException.Reason.DAEMON_ERROR),
            Map.entry(MusigdReason.BROADCAST_REJECTED, WalletException.Reason.DAEMON_ERROR),
            Map.entry(MusigdReason.TRADE_WALLET_NOT_CONFIGURED, WalletException.Reason.DAEMON_UNAVAILABLE),
            Map.entry(MusigdReason.TRADES_DISABLED_ON_NETWORK, WalletException.Reason.DAEMON_ERROR),
            Map.entry(MusigdReason.PROTOCOL_VERSION_UNSUPPORTED, WalletException.Reason.DAEMON_ERROR),
            Map.entry(MusigdReason.INVALID_REQUEST, WalletException.Reason.INVALID_REQUEST),
            Map.entry(MusigdReason.INVALID_PEER_DATA, WalletException.Reason.DAEMON_ERROR),
            Map.entry(MusigdReason.PEER_SIGNATURE_INVALID, WalletException.Reason.DAEMON_ERROR),
            Map.entry(MusigdReason.PEER_PSBT_INVALID, WalletException.Reason.DAEMON_ERROR),
            Map.entry(MusigdReason.INVALID_RECEIVER_LIST, WalletException.Reason.DAEMON_ERROR),
            Map.entry(MusigdReason.INVALID_EVIDENCE, WalletException.Reason.DAEMON_ERROR),
            Map.entry(MusigdReason.NONCE_REUSE_REFUSED, WalletException.Reason.DAEMON_ERROR),
            Map.entry(MusigdReason.INVALID_TRADE_PARAMETERS, WalletException.Reason.DAEMON_ERROR),
            Map.entry(MusigdReason.WEAK_PASSWORD, WalletException.Reason.INVALID_REQUEST),
            Map.entry(MusigdReason.TRADE_NOT_FOUND, WalletException.Reason.DAEMON_ERROR),
            Map.entry(MusigdReason.TX_NOT_FOUND, WalletException.Reason.DAEMON_ERROR),
            Map.entry(MusigdReason.TRADE_ALREADY_EXISTS, WalletException.Reason.DAEMON_ERROR),
            Map.entry(MusigdReason.WALLET_ALREADY_EXISTS, WalletException.Reason.WALLET_ALREADY_EXISTS),
            Map.entry(MusigdReason.WRONG_PASSWORD, WalletException.Reason.WRONG_PASSWORD),
            Map.entry(MusigdReason.INTERNAL_ERROR, WalletException.Reason.DAEMON_ERROR),
            Map.entry(MusigdReason.STORE_FAILURE, WalletException.Reason.DAEMON_ERROR),
            Map.entry(MusigdReason.BROADCAST_FAILED, WalletException.Reason.DAEMON_ERROR),
            Map.entry(MusigdReason.RECORD_FAILED, WalletException.Reason.DAEMON_ERROR),
            Map.entry(MusigdReason.FEES_TOO_HIGH, WalletException.Reason.DAEMON_ERROR),
            Map.entry(MusigdReason.DEPOSIT_TIMED_OUT, WalletException.Reason.DAEMON_ERROR),
            Map.entry(MusigdReason.DEPOSIT_RECLAIMING, WalletException.Reason.DAEMON_ERROR),
            Map.entry(MusigdReason.TRADE_COMMITTED, WalletException.Reason.DAEMON_ERROR));

    @Test
    void everyDaemonReasonHasItsWalletReason() {
        AtomicReference<Reason> sent = new AtomicReference<>();
        doAnswer(invocation -> {
            StreamObserver<GetBalanceResponse> responseObserver = invocation.getArgument(1);
            responseObserver.onError(MusigdTestErrors.failure(Status.Code.FAILED_PRECONDITION, "refused", sent.get(),
                    Outcome.OUTCOME_NOT_APPLIED_PERMANENT));
            return null;
        }).when(serviceImpl).getBalance(any(GetBalanceRequest.class), any());

        int rows = 0;
        for (Reason reason : Reason.values()) {
            if (reason == Reason.UNRECOGNIZED) {
                continue;
            }
            MusigdReason javaReason = MusigdReason.fromNumber(reason.getNumber());
            assertTrue(WALLET_REASON_OF_DAEMON_REASON.containsKey(javaReason), "no row for " + reason);
            sent.set(reason);

            WalletException exception = getWalletException(client.requestBalance());

            assertEquals(WALLET_REASON_OF_DAEMON_REASON.get(javaReason), exception.getReason(), reason.name());
            assertEquals(Optional.of(MusigdOutcome.NOT_APPLIED_PERMANENT), exception.getDaemonOutcome(), reason.name());
            rows++;
        }
        assertEquals(WALLET_REASON_OF_DAEMON_REASON.size(), rows);
    }

    // INV-0009-12: a FAILED_PRECONDITION which is not WALLET_NOT_OPEN is a refusal with the daemon's description
    @Test
    void theDaemonsReasonDecidesOverTheStatusCode() {
        doAnswer(invocation -> {
            StreamObserver<SendToAddressResponse> responseObserver = invocation.getArgument(1);
            responseObserver.onError(MusigdTestErrors.failure(Status.Code.FAILED_PRECONDITION, "insufficient funds",
                    Reason.REASON_INSUFFICIENT_FUNDS, Outcome.OUTCOME_NOT_APPLIED_RETRYABLE));
            return null;
        }).when(serviceImpl).sendToAddress(any(SendToAddressRequest.class), any());

        WalletException exception = getWalletException(client.sendToAddress(SendToAddressRequest.newBuilder().build()));

        assertEquals(WalletException.Reason.DAEMON_ERROR, exception.getReason());
        assertEquals(Optional.of("insufficient funds"), exception.getDetail());
        assertEquals(Optional.of(MusigdOutcome.NOT_APPLIED_RETRYABLE), exception.getDaemonOutcome());
    }

    @Test
    void theDaemonsWalletNotOpenReasonIsWalletNotOpen() {
        doAnswer(invocation -> {
            StreamObserver<GetBalanceResponse> responseObserver = invocation.getArgument(1);
            responseObserver.onError(MusigdTestErrors.failure(Status.Code.FAILED_PRECONDITION, "not open",
                    Reason.REASON_WALLET_NOT_OPEN, Outcome.OUTCOME_NOT_APPLIED_RETRYABLE));
            return null;
        }).when(serviceImpl).getBalance(any(GetBalanceRequest.class), any());

        assertEquals(WalletException.Reason.WALLET_NOT_OPEN, getWalletException(client.requestBalance()).getReason());
    }

    @Test
    void aBroadcastFailureDetailNamesTheRecordedTransaction() {
        String txId = "c".repeat(64);
        doAnswer(invocation -> {
            StreamObserver<SendToAddressResponse> responseObserver = invocation.getArgument(1);
            responseObserver.onError(MusigdTestErrors.failure(Status.Code.INTERNAL, "broadcast failed",
                    ErrorDetail.newBuilder().setReason(Reason.REASON_BROADCAST_FAILED)
                            .setOutcome(Outcome.OUTCOME_MAYBE_APPLIED).setTxid(txId).build()));
            return null;
        }).when(serviceImpl).sendToAddress(any(SendToAddressRequest.class), any());

        WalletException exception = getWalletException(client.sendToAddress(SendToAddressRequest.newBuilder().build()));

        assertEquals(WalletException.Reason.BROADCAST_FAILED, exception.getReason());
        assertEquals(Optional.of(txId), exception.getUnbroadcastTxId());
        assertEquals(Optional.of(MusigdOutcome.MAYBE_APPLIED), exception.getDaemonOutcome());
    }

    // RW-07: musigd c6b980a's refusal of a payment by the node, as status_from sends it: the description of
    // BroadcastRejected, the txid in the detail and in the x-broadcast-failed-txid trailer. The client must read it as
    // taken back (no recorded transaction, the stated outcome), and the dev-mode mock must give the same exception.
    @ParameterizedTest
    @EnumSource(value = WalletService.Config.MockSendRefusal.class, names = {"REJECTED", "WARMUP"})
    void aPaymentTheNodeRefusedIsReadAsTakenBackAndMatchesTheMock(WalletService.Config.MockSendRefusal refusal,
                                                                  @TempDir Path appDataDir) {
        boolean warmup = refusal == WalletService.Config.MockSendRefusal.WARMUP;
        String txId = MockWalletService.MOCK_REFUSED_TX_ID;
        String description = "transaction " + txId + " was refused by the node and not recorded: "
                + (warmup ? "Loading block index..." : "min relay fee not met, 110 < 141");
        doAnswer(invocation -> {
            StreamObserver<SendToAddressResponse> responseObserver = invocation.getArgument(1);
            StatusRuntimeException error = MusigdTestErrors.failure(
                    warmup ? Status.Code.UNAVAILABLE : Status.Code.FAILED_PRECONDITION, description,
                    ErrorDetail.newBuilder()
                            .setReason(warmup ? Reason.REASON_CHAIN_BACKEND_UNAVAILABLE : Reason.REASON_BROADCAST_REJECTED)
                            .setOutcome(warmup ? Outcome.OUTCOME_NOT_APPLIED_RETRYABLE : Outcome.OUTCOME_NOT_APPLIED_PERMANENT)
                            .setTxid(txId)
                            .build());
            error.getTrailers().put(io.grpc.Metadata.Key.of("x-broadcast-failed-txid",
                    io.grpc.Metadata.ASCII_STRING_MARSHALLER), txId);
            responseObserver.onError(error);
            return null;
        }).when(serviceImpl).sendToAddress(any(SendToAddressRequest.class), any());

        WalletException exception = getWalletException(client.sendToAddress(SendToAddressRequest.newBuilder().build()));

        assertEquals(warmup ? WalletException.Reason.DAEMON_UNAVAILABLE : WalletException.Reason.DAEMON_ERROR,
                exception.getReason());
        assertEquals(Optional.empty(), exception.getUnbroadcastTxId());
        assertEquals(Optional.of(warmup ? MusigdOutcome.NOT_APPLIED_RETRYABLE : MusigdOutcome.NOT_APPLIED_PERMANENT),
                exception.getDaemonOutcome());
        assertEquals(Optional.of(warmup ? MusigdReason.CHAIN_BACKEND_UNAVAILABLE : MusigdReason.BROADCAST_REJECTED),
                exception.getDaemonReason());
        assertEquals(Optional.of(description), exception.getDetail());

        WalletException mock = assertInstanceOf(WalletException.class, assertThrows(ExecutionException.class,
                () -> new MockWalletService(WalletService.Config.builder().enabled(true).mock(true)
                        .mockSendRefusal(refusal).build(), new PersistenceService(appDataDir))
                        .sendToAddress(Optional.empty(), "bcrt1qaddress", 10_000L, OptionalLong.empty()).get())
                .getCause());
        assertEquals(exception.getReason(), mock.getReason());
        assertEquals(exception.getMessage(), mock.getMessage());
        assertEquals(exception.getDetail(), mock.getDetail());
        assertEquals(exception.getUnbroadcastTxId(), mock.getUnbroadcastTxId());
        assertEquals(exception.getDaemonOutcome(), mock.getDaemonOutcome());
        assertEquals(exception.getDaemonReason(), mock.getDaemonReason());
    }

    // The screens are checked against the dev-mode mock, so its refusals of a receive address must be what the client
    // makes of musigd's
    @ParameterizedTest
    @EnumSource(value = WalletService.Config.MockAddressRefusal.class, names = "NONE",
            mode = EnumSource.Mode.EXCLUDE)
    void anAddressRefusalIsReadAsTheMockGivesIt(WalletService.Config.MockAddressRefusal refusal,
                                                @TempDir Path appDataDir) {
        StatusRuntimeException error = switch (refusal) {
            case RECOVERING -> MusigdTestErrors.failure(Status.Code.UNAVAILABLE,
                    MockWalletService.MOCK_RECOVERING_DESCRIPTION, Reason.REASON_DAEMON_NOT_READY,
                    Outcome.OUTCOME_NOT_APPLIED_RETRYABLE);
            case NO_CHAIN_SOURCE -> MusigdTestErrors.failure(Status.Code.FAILED_PRECONDITION,
                    MockWalletService.MOCK_NO_CHAIN_SOURCE_DESCRIPTION, Reason.REASON_ILLEGAL_STATE,
                    Outcome.OUTCOME_NOT_APPLIED_PERMANENT);
            case STORE_FAILURE -> MusigdTestErrors.failure(Status.Code.INTERNAL,
                    MockWalletService.MOCK_STORE_FAILURE_DESCRIPTION, Reason.REASON_STORE_FAILURE,
                    Outcome.OUTCOME_MAYBE_APPLIED);
            case NONE -> throw new IllegalArgumentException("not a refusal");
        };
        doAnswer(invocation -> {
            StreamObserver<GetUnusedAddressResponse> responseObserver = invocation.getArgument(1);
            responseObserver.onError(error);
            return null;
        }).when(serviceImpl).getUnusedAddress(any(GetUnusedAddressRequest.class), any());

        WalletException exception = getWalletException(client.getUnusedAddress());

        WalletException mock = assertInstanceOf(WalletException.class, assertThrows(ExecutionException.class,
                () -> new MockWalletService(WalletService.Config.builder().enabled(true).mock(true)
                        .mockAddressRefusal(refusal).build(), new PersistenceService(appDataDir))
                        .getUnusedAddress().get())
                .getCause());
        assertEquals(exception.getReason(), mock.getReason());
        assertEquals(exception.getMessage(), mock.getMessage());
        assertEquals(exception.getDetail(), mock.getDetail());
        assertEquals(exception.getDaemonOutcome(), mock.getDaemonOutcome());
        assertEquals(exception.getDaemonReason(), mock.getDaemonReason());
        assertEquals(UnusedAddressRefusal.find(exception), UnusedAddressRefusal.find(mock));
    }

    @Test
    void theDaemonsWrongPasswordAndUnavailableReasonsKeepTheirMeaning() {
        doAnswer(invocation -> {
            StreamObserver<GetBalanceResponse> responseObserver = invocation.getArgument(1);
            responseObserver.onError(MusigdTestErrors.failure(Status.Code.UNAVAILABLE, "store locked",
                    Reason.REASON_STORE_LOCKED, Outcome.OUTCOME_NOT_APPLIED_RETRYABLE));
            return null;
        }).when(serviceImpl).getBalance(any(GetBalanceRequest.class), any());
        doAnswer(invocation -> {
            StreamObserver<GetSeedWordsResponse> responseObserver = invocation.getArgument(1);
            responseObserver.onError(MusigdTestErrors.failure(Status.Code.PERMISSION_DENIED, "wrong password",
                    Reason.REASON_WRONG_PASSWORD, Outcome.OUTCOME_NOT_APPLIED_PERMANENT));
            return null;
        }).when(serviceImpl).getSeedWords(any(GetSeedWordsRequest.class), any());

        assertEquals(WalletException.Reason.DAEMON_UNAVAILABLE, getWalletException(client.requestBalance()).getReason());
        assertEquals(WalletException.Reason.WRONG_PASSWORD, getWalletException(client.getSeedWords("x")).getReason());
    }

    private ManagedChannel createChannel(String name) {
        ManagedChannel channel = InProcessChannelBuilder.forName(name).directExecutor().build();
        channels.add(channel);
        return channel;
    }

    // On the wallet package at TRACE, so a line of any level and of any wallet class which quotes a secret is caught
    // (secrets-in-logs.md rule 1 holds at any level)
    private static <T> Logged<T> walletLogsOf(Supplier<T> call) {
        Logger logger = (Logger) LoggerFactory.getLogger("bisq.wallet");
        Level formerLevel = logger.getLevel();
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        logger.setLevel(Level.TRACE);
        try {
            return new Logged<>(call.get(), appender.list);
        } finally {
            logger.setLevel(formerLevel);
            logger.detachAppender(appender);
        }
    }

    private record Logged<T>(T result, List<ILoggingEvent> logs) {
    }

    private static WalletException getWalletException(CompletableFuture<?> future) {
        ExecutionException executionException = assertThrows(ExecutionException.class, future::get);
        return assertInstanceOf(WalletException.class, executionException.getCause());
    }
}

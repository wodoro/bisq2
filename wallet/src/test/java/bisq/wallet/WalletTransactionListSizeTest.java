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

import bisq.musigd.protobuf.DaemonGrpc;
import bisq.musigd.protobuf.GetInfoRequest;
import bisq.musigd.protobuf.GetInfoResponse;
import bisq.persistence.PersistenceService;
import bisq.wallet.musigd.MusigdChannel;
import bisq.wallet.musigd.MusigdCookie;
import bisq.wallet.protobuf.GetBalanceRequest;
import bisq.wallet.protobuf.GetBalanceResponse;
import bisq.wallet.protobuf.GetWalletAddressesRequest;
import bisq.wallet.protobuf.GetWalletAddressesResponse;
import bisq.wallet.protobuf.IsWalletReadyRequest;
import bisq.wallet.protobuf.IsWalletReadyResponse;
import bisq.wallet.protobuf.ListTransactionsRequest;
import bisq.wallet.protobuf.ListTransactionsResponse;
import bisq.wallet.protobuf.PubAddressInfo;
import bisq.wallet.protobuf.RebroadcastTransactionRequest;
import bisq.wallet.protobuf.RebroadcastTransactionResponse;
import bisq.wallet.protobuf.SendToAddressRequest;
import bisq.wallet.protobuf.SendToAddressResponse;
import bisq.wallet.protobuf.Transaction;
import bisq.wallet.protobuf.TransactionInput;
import bisq.wallet.protobuf.TransactionOutput;
import bisq.wallet.protobuf.WalletGrpc;
import com.google.protobuf.ByteString;
import io.grpc.Grpc;
import io.grpc.InsecureServerCredentials;
import io.grpc.Server;
import io.grpc.Status;
import io.grpc.stub.StreamObserver;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * Whoever pays the wallet decides how large its transactions are, and a send needs their list
 * (wallet-state.md, Broadcast failure of a send rule 8). On the production transport, which enforces the message limit
 * of the gRPC client; the in-process one of the other tests does not.
 */
class WalletTransactionListSizeTest {
    private static final String ADDRESS = "bcrt1qw508d6qejxtdg4y5r3zarvary0c5xw7kygt080";
    private static final long AMOUNT = 10_000_000;
    private static final int GRPC_DEFAULT_LIMIT = 4 * 1024 * 1024;
    private static final byte[] INSTANCE_ID = new byte[16];

    @TempDir
    private Path tempDirPath;
    private final AtomicInteger sends = new AtomicInteger();
    private volatile ListTransactionsResponse transactions;
    private volatile boolean losesTheAnswerOfASend;
    private volatile int infoPadding;
    private Server server;
    private PersistenceService persistenceService;
    private WalletService walletService;

    @BeforeEach
    void setUp() throws Exception {
        // Seven incoming payments whose inputs carry a witness of the standard size
        ListTransactionsResponse.Builder list = ListTransactionsResponse.newBuilder();
        for (int i = 0; i < 7; i++) {
            list.addTransactions(Transaction.newBuilder().setTxId(String.valueOf(i).repeat(64)).setIncoming(true)
                    .addInputs(TransactionInput.newBuilder().setWitness("ab".repeat(390_000))));
        }
        transactions = list.build();
        assertEquals(1, transactions.getSerializedSize() / GRPC_DEFAULT_LIMIT, "above the default limit");

        server = Grpc.newServerBuilderForPort(0, InsecureServerCredentials.create())
                .addService(new InfoDaemon())
                .addService(new ListingWallet())
                .build()
                .start();
        persistenceService = new PersistenceService(tempDirPath);
        writeCookie(server.getPort());
        walletService = new WalletService(new WalletService.Config(true, false), persistenceService);
        walletService.initialize().get(5, TimeUnit.SECONDS);
        walletService.refreshState().get(10, TimeUnit.SECONDS);
    }

    @AfterEach
    void tearDown() throws Exception {
        walletService.shutdown().get(5, TimeUnit.SECONDS);
        persistenceService.persistAllClients().join();
        server.shutdownNow().awaitTermination(5, TimeUnit.SECONDS);
    }

    @Test
    void aSendLeavesAWalletWhoseTransactionListExceedsTheDefaultMessageLimit() throws Exception {
        assertEquals("sent_tx_id", send().get(30, TimeUnit.SECONDS));

        assertEquals(1, sends.get());
        assertEquals(transactions.getTransactionsCount(),
                walletService.listTransactions().get(30, TimeUnit.SECONDS).size(), "the history is read as well");
    }

    @Test
    void theCheckOfASendReadsAListWhichExceedsTheDefaultMessageLimit() throws Exception {
        losesTheAnswerOfASend = true;
        CompletableFuture<UnknownOutcomeSend> answer = new CompletableFuture<>();
        walletService.getUnknownOutcomeSend().addObserver(held -> {
            if (held != null && held.phase().isAnswered()) {
                answer.complete(held);
            }
        });

        assertThrows(ExecutionException.class, () -> send().get(30, TimeUnit.SECONDS));

        assertEquals(UnknownOutcomeSend.Phase.SENT, answer.get(30, TimeUnit.SECONDS).phase());
    }

    // A limit which a wallet with a few large payments reaches would end every send of it
    @Test
    void theLimitOfTheListIsFarAboveTheDefault() {
        assertEquals(64 * 1024 * 1024, WalletGrpcClient.MAX_TRANSACTION_LIST_SIZE);
    }

    // GetInfo goes to a process which is not checked yet, so its answer keeps the small limit
    @Test
    void anUncheckedProcessCannotAnswerWithALargeMessage() throws Exception {
        infoPadding = GRPC_DEFAULT_LIMIT;
        MusigdChannel channel = MusigdChannel.forCookieFile(MusigdCookie.defaultFile(tempDirPath));
        try {
            assertThrows(Exception.class, channel::requestInfo);
        } finally {
            channel.shutdown();
        }
    }

    private CompletableFuture<String> send() {
        return walletService.sendToAddress(Optional.of("Wallet-Pa55!"), ADDRESS, AMOUNT);
    }

    private void writeCookie(int port) throws Exception {
        Path cookie = MusigdCookie.defaultFile(tempDirPath);
        Files.createDirectories(cookie.getParent());
        Files.createFile(cookie, PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------")));
        Files.write(cookie, List.of("version=1", "pid=1", "port=" + port, "instance-id=" + "00".repeat(16),
                "token=" + "01".repeat(32)));
    }

    private static <T> void reply(StreamObserver<T> responseObserver, T response) {
        responseObserver.onNext(response);
        responseObserver.onCompleted();
    }

    private class InfoDaemon extends DaemonGrpc.DaemonImplBase {
        @Override
        public void getInfo(GetInfoRequest request, StreamObserver<GetInfoResponse> responseObserver) {
            reply(responseObserver, GetInfoResponse.newBuilder()
                    .setApiMajor(MusigdChannel.SUPPORTED_API_MAJOR)
                    .setApiMinor(MusigdChannel.REQUIRED_API_MINOR)
                    .setInstanceId(ByteString.copyFrom(INSTANCE_ID))
                    .setDaemonVersion("v".repeat(infoPadding))
                    .build());
        }
    }

    private class ListingWallet extends WalletGrpc.WalletImplBase {
        @Override
        public void isWalletReady(IsWalletReadyRequest request, StreamObserver<IsWalletReadyResponse> responseObserver) {
            reply(responseObserver, IsWalletReadyResponse.newBuilder().setOpen(true).setExists(true).setReady(true).build());
        }

        @Override
        public void getBalance(GetBalanceRequest request, StreamObserver<GetBalanceResponse> responseObserver) {
            reply(responseObserver, GetBalanceResponse.newBuilder().setBalance(1000).build());
        }

        @Override
        public void getWalletAddresses(GetWalletAddressesRequest request,
                                       StreamObserver<GetWalletAddressesResponse> responseObserver) {
            reply(responseObserver, GetWalletAddressesResponse.getDefaultInstance());
        }

        @Override
        public void listTransactions(ListTransactionsRequest request,
                                     StreamObserver<ListTransactionsResponse> responseObserver) {
            reply(responseObserver, transactions);
        }

        @Override
        public void sendToAddress(SendToAddressRequest request, StreamObserver<SendToAddressResponse> responseObserver) {
            sends.incrementAndGet();
            if (losesTheAnswerOfASend) {
                transactions = transactions.toBuilder()
                        .addTransactions(Transaction.newBuilder().setTxId("f".repeat(64)).setAmount(AMOUNT)
                                .addOutputs(TransactionOutput.newBuilder().setValue(AMOUNT)
                                        .setAddress(PubAddressInfo.newBuilder().setAddress(ADDRESS))))
                        .build();
                responseObserver.onError(Status.UNAVAILABLE.withDescription("connection reset").asRuntimeException());
                return;
            }
            reply(responseObserver, SendToAddressResponse.newBuilder().setTxId("sent_tx_id").build());
        }

        @Override
        public void rebroadcastTransaction(RebroadcastTransactionRequest request,
                                           StreamObserver<RebroadcastTransactionResponse> responseObserver) {
            reply(responseObserver, RebroadcastTransactionResponse.newBuilder().addBroadcastTxIds(request.getTxId()).build());
        }
    }
}

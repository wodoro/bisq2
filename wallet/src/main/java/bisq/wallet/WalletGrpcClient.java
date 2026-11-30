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

import bisq.common.application.Service;
import bisq.common.mu_sig.MusigdException;
import bisq.common.mu_sig.MusigdOutcome;
import bisq.common.mu_sig.MusigdReason;
import bisq.wallet.musigd.MusigdChannel;
import bisq.wallet.musigd.MusigdErrors;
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
import bisq.wallet.protobuf.RebroadcastTransactionRequest;
import bisq.wallet.protobuf.RebroadcastTransactionResponse;
import bisq.wallet.protobuf.RestoreWalletRequest;
import bisq.wallet.protobuf.RestoreWalletResponse;
import bisq.wallet.protobuf.SendToAddressRequest;
import bisq.wallet.protobuf.SendToAddressResponse;
import bisq.wallet.protobuf.SubscribeWalletEventsRequest;
import bisq.wallet.protobuf.WalletEvent;
import bisq.wallet.protobuf.WalletGrpc;
import com.google.common.annotations.VisibleForTesting;
import com.google.common.util.concurrent.ListenableFuture;
import io.grpc.Channel;
import io.grpc.ManagedChannel;
import io.grpc.Metadata;
import io.grpc.Status;
import io.grpc.stub.ClientCallStreamObserver;
import io.grpc.stub.ClientResponseObserver;
import lombok.extern.slf4j.Slf4j;

import javax.annotation.Nullable;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.regex.Pattern;

import static bisq.common.util.CompletableFutureUtils.toCompletableFuture;

@Slf4j
public class WalletGrpcClient implements Service {
    // The daemon holds its wallet lock while it syncs (bisq-network/bisq-musig#185), so a call may wait for a whole sync
    // tick. A call which outlasts the deadline fails with CALL_TIMED_OUT instead of hanging the caller.
    private static final Duration DEFAULT_CALL_DEADLINE = Duration.ofSeconds(60);
    // The daemon names the recorded transaction of a send whose broadcast failed in this trailer
    private static final Metadata.Key<String> BROADCAST_FAILED_TXID =
            Metadata.Key.of("x-broadcast-failed-txid", Metadata.ASCII_STRING_MARSHALLER);
    private static final Pattern TX_ID = Pattern.compile("[0-9a-f]{64}");
    // musigd records a send within 60 s of its arrival or never, and then broadcasts it (bisq-musig 0a07b80,
    // SendToAddress). The deadline is above both, so it does not end a send which the daemon still makes, and the
    // daemon's own refusal at its wait limit arrives as a stated not-applied outcome, not as a timeout.
    static final Duration SEND_DEADLINE = Duration.ofSeconds(90);
    // Whoever pays the wallet decides how large its transactions are, and ListTransactions returns each in full, the
    // witness as hex. With the gRPC default of 4 MiB a few payments could make the list unreadable, and a send needs it.
    // For this call only: GetInfo, which goes to a process that is not checked yet, keeps the default. One list is read
    // at a time.
    static final int MAX_TRANSACTION_LIST_SIZE = 64 * 1024 * 1024;

    // The cookie channel in production; a test channel otherwise
    @Nullable
    private Channel channel;
    private final SharedRead<ListTransactionsResponse> transactionLists = new SharedRead<>(this::readTransactionList);
    private WalletGrpc.WalletFutureStub futureStub;
    @Nullable
    private WalletGrpc.WalletStub asyncStub;
    @Nullable
    private final Path cookieFile;
    private final Duration callDeadline;
    private final Duration sendDeadline;

    public WalletGrpcClient(Path cookieFile) {
        this.cookieFile = cookieFile;
        this.callDeadline = DEFAULT_CALL_DEADLINE;
        this.sendDeadline = SEND_DEADLINE;
    }

    @VisibleForTesting
    WalletGrpcClient(ManagedChannel managedChannel) {
        this(managedChannel, DEFAULT_CALL_DEADLINE);
    }

    @VisibleForTesting
    WalletGrpcClient(ManagedChannel managedChannel, Duration callDeadline) {
        this(managedChannel, callDeadline, SEND_DEADLINE);
    }

    @VisibleForTesting
    WalletGrpcClient(ManagedChannel managedChannel, Duration callDeadline, Duration sendDeadline) {
        this.channel = managedChannel;
        this.cookieFile = null;
        this.callDeadline = callDeadline;
        this.sendDeadline = sendDeadline;
    }


    @Override
    public CompletableFuture<Boolean> initialize() {
        if (channel == null) {
            channel = MusigdChannel.forCookieFile(Objects.requireNonNull(cookieFile, "cookieFile"));
        }
        this.futureStub = WalletGrpc.newFutureStub(channel);
        this.asyncStub = WalletGrpc.newStub(channel);

        return CompletableFuture.completedFuture(true);
    }

    @Override
    public CompletableFuture<Boolean> shutdown() {
        if (channel instanceof MusigdChannel musigdChannel) {
            musigdChannel.shutdown();
            channel = null;
            futureStub = null;
            asyncStub = null;
        } else if (channel instanceof ManagedChannel managedChannel) {
            managedChannel.shutdown();
            try {
                if (!managedChannel.awaitTermination(1000, TimeUnit.MILLISECONDS)) {
                    managedChannel.shutdownNow();
                }
            } catch (InterruptedException e) {
                log.warn("Thread got interrupted at while shutting down WalletGrpcClient", e);
                Thread.currentThread().interrupt(); // Restore interrupted state

                managedChannel.shutdownNow();
            }
            channel = null;
            futureStub = null;
            asyncStub = null;
        }
        return CompletableFuture.completedFuture(true);
    }

    public CompletableFuture<OpenOrCreateWalletResponse> openOrCreateWallet(String password) {
        var request = OpenOrCreateWalletRequest.newBuilder().setPassword(password).build();
        return call("OpenOrCreateWallet", stub -> stub.openOrCreateWallet(request), callDeadline, true);
    }

    // The request holds the seed words and the password; neither is logged here or by musigd (redacted serializers)
    public CompletableFuture<RestoreWalletResponse> restoreWallet(List<String> seedWords, String password) {
        var request = RestoreWalletRequest.newBuilder()
                .addAllSeedWords(seedWords)
                .setPassword(password)
                .build();
        return call("RestoreWallet", stub -> stub.restoreWallet(request), callDeadline, true);
    }

    public CompletableFuture<ChangePasswordResponse> changePassword(String oldPassword, String newPassword) {
        var request = ChangePasswordRequest.newBuilder()
                .setOldPassword(oldPassword)
                .setNewPassword(newPassword)
                .build();
        return call("ChangePassword", stub -> stub.changePassword(request), callDeadline, true);
    }

    public CompletableFuture<GetSeedWordsResponse> getSeedWords(String password) {
        var request = GetSeedWordsRequest.newBuilder().setPassword(password).build();
        return call("GetSeedWords", stub -> stub.getSeedWords(request));
    }

    public CompletableFuture<IsWalletReadyResponse> isWalletReady() {
        var request = IsWalletReadyRequest.newBuilder().build();
        return call("IsWalletReady", stub -> stub.isWalletReady(request));
    }

    public CompletableFuture<GetUnusedAddressResponse> getUnusedAddress() {
        return getUnusedAddress(false);
    }

    /**
     * @param refusedAsRecoveringBefore an earlier try of the same request was refused because the wallet recovers, so
     *                                  this refusal is expected and logged at DEBUG; another failure stays a warning
     */
    public CompletableFuture<GetUnusedAddressResponse> getUnusedAddress(boolean refusedAsRecoveringBefore) {
        var request = GetUnusedAddressRequest.newBuilder().build();
        return call("GetUnusedAddress", stub -> stub.getUnusedAddress(request), callDeadline, false,
                description -> false,
                refusedAsRecoveringBefore ? Set.of(MusigdReason.DAEMON_NOT_READY) : Set.of());
    }

    public CompletableFuture<GetWalletAddressesResponse> requestWalletAddresses() {
        var request = GetWalletAddressesRequest.newBuilder().build();
        return call("GetWalletAddresses", stub -> stub.getWalletAddresses(request));
    }

    public CompletableFuture<ListTransactionsResponse> listTransactions() {
        return listTransactions(callDeadline);
    }

    /**
     * A list which is read after this call. While another one is read, the call waits and shares the next one with the
     * other waiting calls. The deadline counts from the call.
     */
    public CompletableFuture<ListTransactionsResponse> listTransactions(Duration deadline) {
        return transactionLists.request(deadline).exceptionallyCompose(failure -> CompletableFuture.failedFuture(
                failure instanceof TimeoutException ? timedOutWhileWaiting(failure) : failure));
    }

    private static WalletException timedOutWhileWaiting(Throwable cause) {
        return new WalletException(WalletException.Reason.CALL_TIMED_OUT,
                "ListTransactions timed out while another one was read", Optional.empty(), cause);
    }

    private CompletableFuture<ListTransactionsResponse> readTransactionList(Duration deadline) {
        var request = ListTransactionsRequest.newBuilder().build();
        return call("ListTransactions",
                stub -> stub.withMaxInboundMessageSize(MAX_TRANSACTION_LIST_SIZE).listTransactions(request),
                deadline, false);
    }

    public CompletableFuture<ListUtxosResponse> listUtxos() {
        var request = ListUtxosRequest.newBuilder().build();
        return call("ListUtxos", stub -> stub.listUtxos(request));
    }

    // Once the daemon holds the lock it builds and broadcasts the transaction without a cancellation point, so a send
    // which timed out on the client may still have paid: a timeout is an unknown outcome, which WalletService checks
    // before it offers another send.
    // Its description is kept, as the app shows it as the reason of a refused payment, unless it quotes the passphrase
    public CompletableFuture<SendToAddressResponse> sendToAddress(SendToAddressRequest request) {
        String passphrase = request.getPassphrase();
        return call("SendToAddress", stub -> stub.sendToAddress(request), sendDeadline, true,
                description -> !passphrase.isEmpty() && description.contains(passphrase));
    }

    // Rebroadcasting the same transaction again is harmless, so this call keeps the deadline
    public CompletableFuture<RebroadcastTransactionResponse> rebroadcastTransaction(String txId) {
        var request = RebroadcastTransactionRequest.newBuilder().setTxId(txId).build();
        return call("RebroadcastTransaction", stub -> stub.rebroadcastTransaction(request));
    }

    public CompletableFuture<GetBalanceResponse> requestBalance() {
        var request = GetBalanceRequest.newBuilder().build();
        return call("GetBalance", stub -> stub.getBalance(request));
    }

    public interface WalletEventListener {
        void onEvent(WalletEvent event);

        void onError(WalletException exception);

        void onCompleted();
    }

    /**
     * Opens a SubscribeWalletEvents stream, which has no deadline. The listener gets the events in order, then either
     * onError or onCompleted, once. A cancel from the returned action ends the stream without a further callback.
     */
    public Runnable subscribeWalletEvents(WalletEventListener listener) {
        WalletGrpc.WalletStub stub = asyncStub;
        if (stub == null) {
            listener.onError(clientNotReady("SubscribeWalletEvents"));
            return () -> {
            };
        }
        AtomicReference<ClientCallStreamObserver<SubscribeWalletEventsRequest>> call = new AtomicReference<>();
        AtomicBoolean cancelled = new AtomicBoolean();
        ClientResponseObserver<SubscribeWalletEventsRequest, WalletEvent> observer = new ClientResponseObserver<>() {
            @Override
            public void beforeStart(ClientCallStreamObserver<SubscribeWalletEventsRequest> requestStream) {
                call.set(requestStream);
            }

            @Override
            public void onNext(WalletEvent event) {
                if (!cancelled.get()) {
                    listener.onEvent(event);
                }
            }

            @Override
            public void onError(Throwable throwable) {
                if (!cancelled.get()) {
                    listener.onError(toWalletException("SubscribeWalletEvents", throwable, false, description -> false,
                            Set.of()));
                }
            }

            @Override
            public void onCompleted() {
                if (!cancelled.get()) {
                    listener.onCompleted();
                }
            }
        };
        try {
            stub.subscribeWalletEvents(SubscribeWalletEventsRequest.newBuilder().build(), observer);
        } catch (RuntimeException e) {
            listener.onError(toWalletException("SubscribeWalletEvents", e, false, description -> false, Set.of()));
        }
        return () -> {
            if (cancelled.compareAndSet(false, true)) {
                ClientCallStreamObserver<SubscribeWalletEventsRequest> requestStream = call.get();
                if (requestStream != null) {
                    requestStream.cancel("unsubscribed", null);
                }
            }
        };
    }

    private <T> CompletableFuture<T> call(String rpcName,
                                          Function<WalletGrpc.WalletFutureStub, ListenableFuture<T>> invocation) {
        return call(rpcName, invocation, callDeadline, false);
    }

    private <T> CompletableFuture<T> call(String rpcName,
                                          Function<WalletGrpc.WalletFutureStub, ListenableFuture<T>> invocation,
                                          Duration deadline,
                                          boolean changesState) {
        return call(rpcName, invocation, deadline, changesState, description -> false);
    }

    private <T> CompletableFuture<T> call(String rpcName,
                                          Function<WalletGrpc.WalletFutureStub, ListenableFuture<T>> invocation,
                                          Duration deadline,
                                          boolean changesState,
                                          Predicate<String> quotesSecret) {
        return call(rpcName, invocation, deadline, changesState, quotesSecret, Set.of());
    }

    private <T> CompletableFuture<T> call(String rpcName,
                                          Function<WalletGrpc.WalletFutureStub, ListenableFuture<T>> invocation,
                                          Duration deadline,
                                          boolean changesState,
                                          Predicate<String> quotesSecret,
                                          Set<MusigdReason> expectedReasons) {
        WalletGrpc.WalletFutureStub stub = futureStub;
        if (stub == null) {
            return CompletableFuture.failedFuture(clientNotReady(rpcName));
        }
        stub = stub.withDeadlineAfter(deadline.toMillis(), TimeUnit.MILLISECONDS);
        CompletableFuture<T> source;
        try {
            source = toCompletableFuture(invocation.apply(stub));
        } catch (RuntimeException e) {
            return CompletableFuture.failedFuture(toWalletException(rpcName, e, changesState, quotesSecret,
                    expectedReasons));
        }
        CompletableFuture<T> result = new CompletableFuture<>();
        source.whenComplete((response, throwable) -> {
            if (throwable == null) {
                result.complete(response);
            } else if (source.isCancelled()) {
                result.cancel(false);
            } else {
                result.completeExceptionally(toWalletException(rpcName, throwable, changesState, quotesSecret,
                        expectedReasons));
            }
        });
        result.whenComplete((response, throwable) -> {
            if (result.isCancelled()) {
                source.cancel(true);
            }
        });
        return result;
    }

    private static WalletException clientNotReady(String rpcName) {
        String message = rpcName + " called while the wallet client is not initialized";
        log.warn(message);
        return new WalletException(WalletException.Reason.CLIENT_NOT_READY, message, Optional.empty(), null);
    }

    // The daemon's description of these calls is neither logged nor shown: bisq2 cannot rule out that a daemon quotes a
    // seed word or a password of the request in it. The user gets a fixed text for the reason instead.
    // SendToAddress carries the password too, but the app shows its description, the node's reason of a refused payment,
    // to the user, so it is dropped only if it quotes the passphrase (password-protection.md rule 6).
    private static final Set<String> SECRETS_IN_REQUEST = Set.of("RestoreWallet", "ChangePassword", "GetSeedWords",
            "OpenOrCreateWallet");

    // musigd's error detail decides where it sent one (ADR-0009 D3). The status code alone decides only for statuses
    // without a detail: those of the gRPC library, of the transport, and of daemons before ADR-0009.
    // A failure whose daemon reason the caller expects is logged at DEBUG instead of WARN.
    private static WalletException toWalletException(String rpcName,
                                                     Throwable throwable,
                                                     boolean changesState,
                                                     Predicate<String> quotesSecret,
                                                     Set<MusigdReason> expectedReasons) {
        Status status = Status.fromThrowable(throwable);
        boolean quotedSecret = status.getDescription() != null && quotesSecret.test(status.getDescription());
        boolean dropDescription = quotedSecret
                || (SECRETS_IN_REQUEST.contains(rpcName) && status.getDescription() != null);
        if (dropDescription) {
            status = status.withDescription(null);
        }
        MusigdException daemonError = MusigdErrors.toMusigdException(rpcName, throwable, changesState);
        WalletException.Reason reason = daemonError.isHasDaemonDetail()
                ? toReason(daemonError.getReason())
                : toReason(status.getCode());
        // musigd never sends CANCELLED or UNKNOWN; grpc-java sets them itself, for example when the call is cancelled or
        // the connection breaks. Their description is no answer of the daemon, so the request may have taken effect.
        Optional<String> detail = status.getCode() == Status.Code.CANCELLED || status.getCode() == Status.Code.UNKNOWN
                ? Optional.empty()
                : Optional.ofNullable(status.getDescription());
        Optional<String> unbroadcastTxId = findUnbroadcastTxId(throwable, status, daemonError);
        if (unbroadcastTxId.isPresent()) {
            reason = WalletException.Reason.BROADCAST_FAILED;
        }
        // The txid is public, and the log is the place where the recorded transaction can be found again
        String message = rpcName + " failed with " + status.getCode()
                + (daemonError.isHasDaemonDetail()
                ? " (" + daemonError.getReason() + ", " + daemonError.getOutcome() + ")"
                : "")
                + Optional.ofNullable(status.getDescription()).map(d -> ": " + d).orElse("")
                + unbroadcastTxId.map(txId -> "; the daemon recorded the transaction " + txId).orElse("")
                + (quotedSecret ? "; its description quoted the password of the request and was dropped" : "");
        if (daemonError.isHasDaemonDetail() && expectedReasons.contains(daemonError.getReason())) {
            log.debug(message);
        } else {
            log.warn(message);
        }
        // Known if the daemon stated it, or if the client never sent the call (no usable cookie or daemon)
        Optional<MusigdOutcome> daemonOutcome = daemonError.isHasDaemonDetail()
                || daemonError.getReason() == MusigdReason.NOT_SENT
                ? Optional.of(daemonError.getOutcome())
                : Optional.empty();
        Optional<MusigdReason> daemonReason = daemonError.isHasDaemonDetail()
                ? Optional.of(daemonError.getReason())
                : Optional.empty();
        // The cause would carry the description again
        Throwable cause = dropDescription || SECRETS_IN_REQUEST.contains(rpcName) ? status.asRuntimeException() : throwable;
        return new WalletException(reason, message, detail, cause, unbroadcastTxId, daemonOutcome, daemonReason);
    }

    // INV-0009-12: only WALLET_NOT_OPEN means that the wallet is not open; another FAILED_PRECONDITION reason such as
    // TX_ALREADY_CONFIRMED or INSUFFICIENT_FUNDS is a refusal with the daemon's description
    private static WalletException.Reason toReason(MusigdReason reason) {
        return switch (reason) {
            case WALLET_NOT_OPEN -> WalletException.Reason.WALLET_NOT_OPEN;
            case WRONG_PASSWORD -> WalletException.Reason.WRONG_PASSWORD;
            case WALLET_ALREADY_EXISTS -> WalletException.Reason.WALLET_ALREADY_EXISTS;
            case INVALID_REQUEST, WEAK_PASSWORD -> WalletException.Reason.INVALID_REQUEST;
            case STORE_LOCKED, DAEMON_NOT_READY, CHAIN_BACKEND_UNAVAILABLE, SHUTTING_DOWN, UNAUTHENTICATED,
                 TRADE_WALLET_NOT_CONFIGURED -> WalletException.Reason.DAEMON_UNAVAILABLE;
            default -> WalletException.Reason.DAEMON_ERROR;
        };
    }

    private static WalletException.Reason toReason(Status.Code code) {
        return switch (code) {
            case FAILED_PRECONDITION -> WalletException.Reason.WALLET_NOT_OPEN;
            case PERMISSION_DENIED -> WalletException.Reason.WRONG_PASSWORD;
            case INVALID_ARGUMENT -> WalletException.Reason.INVALID_REQUEST;
            case ALREADY_EXISTS -> WalletException.Reason.WALLET_ALREADY_EXISTS;
            case UNAVAILABLE -> WalletException.Reason.DAEMON_UNAVAILABLE;
            case UNIMPLEMENTED -> WalletException.Reason.UNSUPPORTED_CALL;
            case DEADLINE_EXCEEDED -> WalletException.Reason.CALL_TIMED_OUT;
            default -> WalletException.Reason.DAEMON_ERROR;
        };
    }

    // The daemon names the recorded transaction of a failed broadcast in the BROADCAST_FAILED detail, and in the
    // trailer of daemons before ADR-0009. A value which is not a txid is ignored rather than shown to the user.
    private static Optional<String> findUnbroadcastTxId(Throwable throwable, Status status, MusigdException daemonError) {
        Optional<String> txId;
        if (daemonError.isHasDaemonDetail()) {
            txId = daemonError.getReason() == MusigdReason.BROADCAST_FAILED ? daemonError.getTxId() : Optional.empty();
        } else if (status.getCode() == Status.Code.INTERNAL) {
            txId = Optional.ofNullable(Status.trailersFromThrowable(throwable))
                    .map(trailers -> trailers.get(BROADCAST_FAILED_TXID));
        } else {
            txId = Optional.empty();
        }
        return txId.filter(value -> TX_ID.matcher(value).matches());
    }
}

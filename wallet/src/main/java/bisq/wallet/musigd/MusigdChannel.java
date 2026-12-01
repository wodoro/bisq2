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

package bisq.wallet.musigd;

import bisq.musigd.protobuf.DaemonGrpc;
import bisq.musigd.protobuf.GetInfoRequest;
import bisq.musigd.protobuf.GetInfoResponse;
import com.google.common.annotations.VisibleForTesting;
import io.grpc.Attributes;
import io.grpc.CallCredentials;
import io.grpc.CallOptions;
import io.grpc.Channel;
import io.grpc.ClientCall;
import io.grpc.ForwardingClientCall;
import io.grpc.ForwardingClientCallListener;
import io.grpc.Grpc;
import io.grpc.InsecureChannelCredentials;
import io.grpc.ManagedChannel;
import io.grpc.Metadata;
import io.grpc.MethodDescriptor;
import io.grpc.Status;
import io.grpc.StatusRuntimeException;
import io.grpc.stub.ClientCalls;
import io.grpc.stub.StreamObserver;
import lombok.extern.slf4j.Slf4j;

import javax.annotation.Nullable;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Arrays;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.IntFunction;

import static com.google.common.base.Preconditions.checkArgument;

/**
 * The channel to the local musigd (bisq-musig ADR-0009 D2). It dials only {@code 127.0.0.1}, on the port of the cookie,
 * and sends the cookie's bearer token with every call. A call which musigd refuses as UNAUTHENTICATED, or which finds
 * no daemon, makes the channel read the cookie again for the next call, as a restarted daemon has a new port and token.
 * Stubs created once on this channel therefore follow daemon restarts.
 * <p>
 * On every connection the channel first calls GetInfo and sends nothing else on it until the daemon's instance id
 * equals the cookie's, its API major version is {@link #SUPPORTED_API_MAJOR} and its API minor version is at least
 * {@link #REQUIRED_API_MINOR} (daemon.proto). The check is bound to the connection, not to the port: after a lost
 * connection gRPC connects again, and another process may then listen at the port, so a new connection is checked
 * again. A daemon which fails the check gets no call; the next call reads the cookie again.
 * <p>
 * Waiting for the check never blocks the thread which starts a call: a call waits inside gRPC (as for call
 * credentials) until the GetInfo answer arrived, then it is sent or fails as never sent.
 * <p>
 * The plaintext transport is safe only because the target is the loopback interface: the token and the trade data
 * never leave the host.
 */
@Slf4j
public final class MusigdChannel extends Channel {
    public static final String LOOPBACK_HOST = "127.0.0.1";
    public static final int SUPPORTED_API_MAJOR = 1;
    // Minor 1 adds two behaviours without a schema change: no custom payout signature later than 60 s after the call
    // arrived, and the status "unsettled" for a stored row in doubt. The trade service takes a status without a payout
    // as proof only from such a daemon, so an older one is refused like another major (ADR-0009 D5)
    public static final int REQUIRED_API_MINOR = 1;
    // GetInfo is answered from memory; on the loopback interface it takes milliseconds
    private static final Duration GET_INFO_DEADLINE = Duration.ofSeconds(5);
    public static final Metadata.Key<String> AUTHORIZATION =
            Metadata.Key.of("authorization", Metadata.ASCII_STRING_MARSHALLER);
    // Present on every error musigd produces; a status without it comes from the gRPC library or the transport
    static final Metadata.Key<byte[]> STATUS_DETAILS =
            Metadata.Key.of("grpc-status-details-bin", Metadata.BINARY_BYTE_MARSHALLER);

    @FunctionalInterface
    public interface CookieSource {
        MusigdCookie read() throws MusigdCookieException;
    }

    // A GetInfo answer which passed the check, and the connection it came on (the attributes object of the
    // transport, which gRPC creates once per connection)
    private record CheckedConnection(GetInfoResponse info, Attributes transport) {
    }

    private static final class Endpoint {
        private final MusigdCookie cookie;
        private final ManagedChannel managedChannel;
        // Guarded by the MusigdChannel
        @Nullable
        private Attributes checkedTransport;
        // Guarded by the MusigdChannel: the check which waiting calls share
        @Nullable
        private CompletableFuture<CheckedConnection> pendingCheck;

        private Endpoint(MusigdCookie cookie, ManagedChannel managedChannel) {
            this.cookie = cookie;
            this.managedChannel = managedChannel;
        }
    }

    private final CookieSource cookieSource;
    private final IntFunction<ManagedChannel> channelFactory;
    @Nullable
    private Endpoint endpoint;
    private boolean isShutdown;

    public static MusigdChannel forCookieFile(Path cookieFile) {
        return new MusigdChannel(() -> MusigdCookie.read(cookieFile), MusigdChannel::loopbackChannel);
    }

    @VisibleForTesting
    MusigdChannel(CookieSource cookieSource, IntFunction<ManagedChannel> channelFactory) {
        this.cookieSource = cookieSource;
        this.channelFactory = channelFactory;
    }

    // The only way to the daemon: the host is a constant, so no configuration can point the token elsewhere
    @VisibleForTesting
    static ManagedChannel loopbackChannel(int port) {
        checkArgument(port > 0 && port <= 65535, "Port out of range");
        return Grpc.newChannelBuilderForAddress(LOOPBACK_HOST, port, InsecureChannelCredentials.create()).build();
    }

    /**
     * Calls GetInfo on the current endpoint, reading the cookie first if needed, and checks the answer. It blocks for
     * at most the GetInfo deadline, so it must not run on a thread which has to return promptly.
     *
     * @throws MusigdCookieException if no cookie leads to a daemon which passes the check; nothing else was sent
     */
    public GetInfoResponse requestInfo() throws MusigdCookieException {
        Endpoint current = currentEndpoint();
        if (current == null) {
            throw new MusigdCookieException(MusigdCookieException.Reason.NO_DAEMON, "The musigd channel is shut down");
        }
        try {
            return check(current, true).get(GET_INFO_DEADLINE.toMillis() + 1000, TimeUnit.MILLISECONDS).info();
        } catch (ExecutionException e) {
            throw toCookieException(e.getCause());
        } catch (TimeoutException e) {
            throw new MusigdCookieException(MusigdCookieException.Reason.NO_DAEMON, "musigd did not answer GetInfo", e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new MusigdCookieException(MusigdCookieException.Reason.NO_DAEMON, "Interrupted during GetInfo", e);
        }
    }

    @Override
    public <Q, R> ClientCall<Q, R> newCall(MethodDescriptor<Q, R> method, CallOptions callOptions) {
        Endpoint current;
        try {
            current = currentEndpoint();
        } catch (MusigdCookieException e) {
            log.debug("musigd is not reachable: {}", e.getMessage());
            return new FailedClientCall<>(notSent(e));
        }
        if (current == null) {
            return new FailedClientCall<>(Status.UNAVAILABLE
                    .withDescription("The musigd channel is shut down"));
        }
        // GetInfo is the check itself; every other call waits for a checked connection
        CallOptions options = isGetInfo(method)
                ? callOptions
                : callOptions.withCallCredentials(new CheckedConnectionCredentials(current));
        return authenticated(current, method, options);
    }

    private <Q, R> ClientCall<Q, R> authenticated(Endpoint current, MethodDescriptor<Q, R> method, CallOptions callOptions) {
        ClientCall<Q, R> call = current.managedChannel.newCall(method, callOptions);
        return new ForwardingClientCall.SimpleForwardingClientCall<>(call) {
            @Override
            public void start(Listener<R> listener, Metadata headers) {
                headers.put(AUTHORIZATION, current.cookie.bearerHeaderValue());
                super.start(new ForwardingClientCallListener.SimpleForwardingClientCallListener<>(listener) {
                    @Override
                    public void onClose(Status status, Metadata trailers) {
                        if (needsNewCookie(status, trailers)) {
                            forget(current);
                        }
                        super.onClose(status, trailers);
                    }
                }, headers);
            }
        };
    }

    // gRPC asks for the call's credentials once it chose the connection, and sends nothing of the call before they
    // are applied. The call goes out only on a connection on which GetInfo passed the check.
    private final class CheckedConnectionCredentials extends CallCredentials {
        private final Endpoint current;

        private CheckedConnectionCredentials(Endpoint current) {
            this.current = current;
        }

        @Override
        public void applyRequestMetadata(RequestInfo requestInfo, Executor appExecutor, MetadataApplier applier) {
            Attributes transport = requestInfo.getTransportAttrs();
            if (!identifiesConnection(transport)) {
                // No check can be bound to such a connection, so nothing but GetInfo goes out on it
                applier.fail(notSent(new MusigdCookieException(MusigdCookieException.Reason.NO_DAEMON,
                        "The connection to musigd has no transport attributes to bind the GetInfo check to")));
                return;
            }
            checkedConnection(current, transport).whenComplete((checked, error) -> {
                if (error != null) {
                    applier.fail(notSent(toCookieException(error)));
                } else if (checked.transport() != transport) {
                    // The connection changed while GetInfo ran; a new call checks the new one
                    applier.fail(notSent(new MusigdCookieException(MusigdCookieException.Reason.NO_DAEMON,
                            "The connection to musigd changed during the GetInfo check")));
                } else {
                    applier.apply(new Metadata());
                }
            });
        }
    }

    // gRPC creates the attributes object once per connection (Netty and in-process transports). Attributes.EMPTY is
    // shared by every connection without attributes, so it identifies none.
    @VisibleForTesting
    static boolean identifiesConnection(Attributes transport) {
        return transport != Attributes.EMPTY;
    }

    private CompletableFuture<CheckedConnection> checkedConnection(Endpoint current, Attributes transport) {
        synchronized (this) {
            if (current.checkedTransport == transport) {
                return CompletableFuture.completedFuture(new CheckedConnection(GetInfoResponse.getDefaultInstance(),
                        transport));
            }
        }
        return check(current, false);
    }

    // Sends GetInfo without blocking. A fresh check is sent even if another one is pending, for an up to date answer.
    private CompletableFuture<CheckedConnection> check(Endpoint current, boolean fresh) {
        CompletableFuture<CheckedConnection> result = new CompletableFuture<>();
        synchronized (this) {
            if (!fresh && current.pendingCheck != null) {
                return current.pendingCheck;
            }
            current.pendingCheck = result;
        }
        AtomicReference<Attributes> transportOfGetInfo = new AtomicReference<>(Attributes.EMPTY);
        CallCredentials recordTransport = new CallCredentials() {
            @Override
            public void applyRequestMetadata(RequestInfo requestInfo, Executor appExecutor, MetadataApplier applier) {
                transportOfGetInfo.set(requestInfo.getTransportAttrs());
                applier.apply(new Metadata());
            }
        };
        CallOptions options = CallOptions.DEFAULT
                .withDeadlineAfter(GET_INFO_DEADLINE.toMillis(), TimeUnit.MILLISECONDS)
                .withCallCredentials(recordTransport);
        ClientCalls.asyncUnaryCall(authenticated(current, DaemonGrpc.getGetInfoMethod(), options),
                GetInfoRequest.getDefaultInstance(),
                new StreamObserver<>() {
                    @Nullable
                    private GetInfoResponse response;

                    @Override
                    public void onNext(GetInfoResponse value) {
                        response = value;
                    }

                    @Override
                    public void onError(Throwable error) {
                        Status.Code code = error instanceof StatusRuntimeException e
                                ? e.getStatus().getCode()
                                : Status.Code.UNKNOWN;
                        finishCheck(current, result, new MusigdCookieException(MusigdCookieException.Reason.NO_DAEMON,
                                "musigd did not answer GetInfo: " + code, error));
                    }

                    @Override
                    public void onCompleted() {
                        if (response == null) {
                            onError(Status.INTERNAL.withDescription("GetInfo without an answer").asRuntimeException());
                            return;
                        }
                        try {
                            checkAnswer(current, response);
                        } catch (MusigdCookieException e) {
                            finishCheck(current, result, e);
                            return;
                        }
                        CheckedConnection checked = new CheckedConnection(response, transportOfGetInfo.get());
                        if (identifiesConnection(checked.transport())) {
                            synchronized (MusigdChannel.this) {
                                current.checkedTransport = checked.transport();
                            }
                        }
                        finishCheck(current, result, checked);
                    }
                });
        return result;
    }

    private void checkAnswer(Endpoint current, GetInfoResponse info) throws MusigdCookieException {
        if (!Arrays.equals(info.getInstanceId().toByteArray(), current.cookie.getInstanceId())) {
            // Another daemon run answers at the port of an old cookie
            forget(current);
            throw new MusigdCookieException(MusigdCookieException.Reason.INSTANCE_MISMATCH,
                    "The daemon at port " + current.cookie.getPort() + " is not the one of the cookie");
        }
        if (info.getApiMajor() != SUPPORTED_API_MAJOR || Integer.compareUnsigned(info.getApiMinor(),
                REQUIRED_API_MINOR) < 0) {
            forget(current);
            throw new MusigdCookieException(MusigdCookieException.Reason.API_VERSION_UNSUPPORTED,
                    "musigd API " + Integer.toUnsignedString(info.getApiMajor()) + "."
                            + Integer.toUnsignedString(info.getApiMinor()) + " is not supported; bisq2 needs "
                            + SUPPORTED_API_MAJOR + "." + REQUIRED_API_MINOR + " or a later " + SUPPORTED_API_MAJOR
                            + ".x");
        }
    }

    private void finishCheck(Endpoint current, CompletableFuture<CheckedConnection> check, Object outcome) {
        synchronized (this) {
            if (current.pendingCheck == check) {
                current.pendingCheck = null;
            }
        }
        if (outcome instanceof CheckedConnection checked) {
            check.complete(checked);
        } else {
            check.completeExceptionally((Throwable) outcome);
        }
    }

    private static MusigdCookieException toCookieException(Throwable error) {
        Throwable cause = error instanceof CompletionException && error.getCause() != null ? error.getCause() : error;
        return cause instanceof MusigdCookieException cookieException
                ? cookieException
                : new MusigdCookieException(MusigdCookieException.Reason.NO_DAEMON, "GetInfo check failed", cause);
    }

    // The cause marks the call as never sent (MusigdErrors); a Status cause never crosses the wire
    private static Status notSent(MusigdCookieException e) {
        return Status.UNAVAILABLE.withDescription("musigd is not reachable: " + e.getMessage()).withCause(e);
    }

    private static boolean isGetInfo(MethodDescriptor<?, ?> method) {
        return DaemonGrpc.getGetInfoMethod().getFullMethodName().equals(method.getFullMethodName());
    }

    @Override
    public String authority() {
        return LOOPBACK_HOST;
    }

    public synchronized void shutdown() {
        isShutdown = true;
        if (endpoint != null) {
            endpoint.managedChannel.shutdown();
            endpoint = null;
        }
    }

    @Nullable
    private synchronized Endpoint currentEndpoint() throws MusigdCookieException {
        if (isShutdown) {
            return null;
        }
        if (endpoint == null) {
            MusigdCookie cookie = cookieSource.read();
            endpoint = new Endpoint(cookie, channelFactory.apply(cookie.getPort()));
            log.info("Connecting to musigd at {}:{} (pid {})", LOOPBACK_HOST, cookie.getPort(), cookie.getPid());
        }
        return endpoint;
    }

    private synchronized void forget(Endpoint stale) {
        if (endpoint == stale) {
            endpoint = null;
            // Calls still running on the old channel complete; only new calls use the next endpoint
            stale.managedChannel.shutdown();
        }
    }

    // UNAUTHENTICATED: another daemon run has another token. UNAVAILABLE without musigd's error detail: the
    // transport found no daemon at the port. An UNAVAILABLE with a detail (store locked, not ready) is the daemon's
    // own answer and keeps the endpoint.
    private static boolean needsNewCookie(Status status, Metadata trailers) {
        return status.getCode() == Status.Code.UNAUTHENTICATED
                || (status.getCode() == Status.Code.UNAVAILABLE && !trailers.containsKey(STATUS_DETAILS));
    }

    // A call that is never sent: its listener gets the status as soon as the caller starts the call
    private static final class FailedClientCall<Q, R> extends ClientCall<Q, R> {
        private final Status status;

        private FailedClientCall(Status status) {
            this.status = status;
        }

        @Override
        public void start(Listener<R> listener, Metadata headers) {
            listener.onClose(status, new Metadata());
        }

        @Override
        public void request(int numMessages) {
        }

        @Override
        public void cancel(@Nullable String message, @Nullable Throwable cause) {
        }

        @Override
        public void halfClose() {
        }

        @Override
        public void sendMessage(Q message) {
        }
    }
}

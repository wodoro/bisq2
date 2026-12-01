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

import bisq.common.mu_sig.MusigdException;
import bisq.common.mu_sig.MusigdOutcome;
import bisq.common.mu_sig.MusigdReason;
import bisq.musigd.protobuf.DaemonGrpc;
import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.classic.spi.IThrowableProxy;
import ch.qos.logback.core.read.ListAppender;
import bisq.musigd.protobuf.GetInfoRequest;
import bisq.musigd.protobuf.GetInfoResponse;
import bisq.musigd.protobuf.Outcome;
import bisq.musigd.protobuf.Reason;
import bisq.wallet.protobuf.IsWalletReadyRequest;
import bisq.wallet.protobuf.IsWalletReadyResponse;
import bisq.wallet.protobuf.WalletGrpc;
import com.google.common.util.concurrent.ListenableFuture;
import com.google.protobuf.ByteString;
import io.grpc.Attributes;
import io.grpc.ConnectivityState;
import io.grpc.Grpc;
import io.grpc.InsecureServerCredentials;
import io.grpc.ManagedChannel;
import io.grpc.Metadata;
import io.grpc.Server;
import io.grpc.ServerCall;
import io.grpc.ServerCallHandler;
import io.grpc.ServerInterceptor;
import io.grpc.ServerBuilder;
import io.grpc.ServerInterceptors;
import io.grpc.ServerServiceDefinition;
import io.grpc.Status;
import io.grpc.StatusRuntimeException;
import io.grpc.inprocess.InProcessChannelBuilder;
import io.grpc.inprocess.InProcessServerBuilder;
import io.grpc.stub.StreamObserver;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowable;

class MusigdChannelTest {
    private static final String TOKEN_A = "a".repeat(64);
    private static final String TOKEN_B = "b".repeat(64);
    private static final byte[] INSTANCE_ID = filled(16, 7);
    private static final byte[] OTHER_INSTANCE_ID = filled(16, 8);

    private final List<Server> servers = new ArrayList<>();
    private final Map<Integer, String> serverNames = new ConcurrentHashMap<>();
    private final Map<Integer, Server> serverByPort = new ConcurrentHashMap<>();
    private final List<String> receivedAuthorization = new CopyOnWriteArrayList<>();
    private final List<Integer> servedPorts = new CopyOnWriteArrayList<>();
    private final AtomicInteger infoRequests = new AtomicInteger();
    // Full method names received by any server, auth or not, in order
    private final List<String> receivedMethods = new CopyOnWriteArrayList<>();
    private final AtomicReference<StreamObserver<GetInfoResponse>> heldInfoAnswer = new AtomicReference<>();
    private volatile boolean holdInfoAnswers;
    // The API minor version which the test daemons report
    private volatile int answeredApiMinor = MusigdChannel.REQUIRED_API_MINOR;
    private volatile StatusRuntimeException walletFailure;
    private MusigdChannel channel;

    @AfterEach
    void tearDown() {
        if (channel != null) {
            channel.shutdown();
        }
        servers.forEach(Server::shutdownNow);
    }

    @Test
    void everyCallCarriesTheBearerTokenOfTheCookie() throws Exception {
        startDaemon(50001, TOKEN_A);
        channel = new MusigdChannel(() -> cookie(50001, TOKEN_A), this::inProcessChannel);

        WalletGrpc.newBlockingStub(channel).isWalletReady(IsWalletReadyRequest.getDefaultInstance());
        WalletGrpc.newBlockingStub(channel).isWalletReady(IsWalletReadyRequest.getDefaultInstance());

        // GetInfo first, then the two calls
        assertThat(receivedAuthorization).hasSize(3).containsOnly("Bearer " + TOKEN_A);
        assertThat(infoRequests.get()).isEqualTo(1);
    }

    // A restarted daemon has a new port and token: the call that gets UNAUTHENTICATED or finds no daemon makes the
    // channel read the cookie again, so the next call reaches the new daemon. Here the first cookie names the old
    // port with the new token, so the GetInfo check of the first call is refused and the call is never sent.
    @Test
    void aRestartedDaemonIsReachedAfterTheCookieChanges() throws Exception {
        startDaemon(50001, TOKEN_A);
        startDaemon(50002, TOKEN_B);
        AtomicInteger reads = new AtomicInteger();
        channel = new MusigdChannel(() -> reads.incrementAndGet() == 1 ? cookie(50001, TOKEN_B) : cookie(50002, TOKEN_B),
                this::inProcessChannel);
        WalletGrpc.WalletBlockingStub stub = WalletGrpc.newBlockingStub(channel);

        assertThatThrownBy(() -> stub.isWalletReady(IsWalletReadyRequest.getDefaultInstance()))
                .isInstanceOfSatisfying(StatusRuntimeException.class,
                        e -> assertThat(e.getStatus().getCode()).isEqualTo(Status.Code.UNAVAILABLE));
        stub.isWalletReady(IsWalletReadyRequest.getDefaultInstance());

        assertThat(servedPorts).containsExactly(50002);
        assertThat(reads.get()).isEqualTo(2);
    }

    // The case after a verified call: the daemon stops, the next call finds no daemon at the old port and makes the
    // channel read the cookie again, and the call after that reaches the restarted daemon at its new port.
    @Test
    void aDaemonWhichRestartsAfterTheFirstCallIsReachedAgain() throws Exception {
        startDaemon(50001, TOKEN_A);
        AtomicInteger reads = new AtomicInteger();
        channel = new MusigdChannel(() -> reads.incrementAndGet() == 1 ? cookie(50001, TOKEN_A) : cookie(50002, TOKEN_B),
                this::inProcessChannel);
        WalletGrpc.WalletBlockingStub stub = WalletGrpc.newBlockingStub(channel);
        stub.isWalletReady(IsWalletReadyRequest.getDefaultInstance());

        stopDaemon(50001);
        startDaemon(50002, TOKEN_B);
        assertThatThrownBy(() -> stub.isWalletReady(IsWalletReadyRequest.getDefaultInstance()))
                .isInstanceOfSatisfying(StatusRuntimeException.class,
                        e -> assertThat(e.getStatus().getCode()).isEqualTo(Status.Code.UNAVAILABLE));
        stub.isWalletReady(IsWalletReadyRequest.getDefaultInstance());

        assertThat(servedPorts).containsExactly(50001, 50002);
        assertThat(reads.get()).isEqualTo(2);
    }

    // The token is a secret of the daemon: no log line of a session names it, at any level, also not in a logged cause
    @Test
    void noLogLineNamesTheToken() throws Exception {
        Logger logger = (Logger) LoggerFactory.getLogger("bisq.wallet");
        Level formerLevel = logger.getLevel();
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        logger.setLevel(Level.TRACE);
        try {
            startDaemon(50001, TOKEN_A);
            AtomicInteger reads = new AtomicInteger();
            channel = new MusigdChannel(() -> reads.incrementAndGet() == 1 ? cookie(50001, TOKEN_A) : cookie(50002, TOKEN_B),
                    this::inProcessChannel);
            WalletGrpc.WalletBlockingStub stub = WalletGrpc.newBlockingStub(channel);
            stub.isWalletReady(IsWalletReadyRequest.getDefaultInstance());
            stopDaemon(50001);
            startDaemon(50002, TOKEN_B, OTHER_INSTANCE_ID, 1);
            for (int i = 0; i < 2; i++) {
                assertThatThrownBy(() -> stub.isWalletReady(IsWalletReadyRequest.getDefaultInstance()))
                        .isInstanceOf(StatusRuntimeException.class);
            }
            // requestInfo refuses the daemon of another run
            assertThatThrownBy(() -> channel.requestInfo()).isInstanceOf(MusigdCookieException.class);
        } finally {
            logger.setLevel(formerLevel);
            logger.detachAppender(appender);
        }

        assertThat(appender.list).isNotEmpty();
        for (ILoggingEvent event : appender.list) {
            StringBuilder text = new StringBuilder(event.getFormattedMessage());
            for (IThrowableProxy cause = event.getThrowableProxy(); cause != null; cause = cause.getCause()) {
                text.append(' ').append(cause.getMessage());
            }
            assertThat(text.toString()).doesNotContain(TOKEN_A).doesNotContain(TOKEN_B);
        }
    }

    // An UNAVAILABLE with musigd's error detail (here: the store is locked) is the daemon's own answer, so the
    // channel keeps the endpoint and does not read the cookie again.
    @Test
    void aDetailedUnavailableKeepsTheEndpoint() throws Exception {
        startDaemon(50001, TOKEN_A);
        walletFailure = MusigdTestErrors.failure(Status.Code.UNAVAILABLE, "store locked",
                Reason.REASON_STORE_LOCKED, Outcome.OUTCOME_NOT_APPLIED_RETRYABLE);
        AtomicInteger reads = new AtomicInteger();
        channel = new MusigdChannel(() -> {
            reads.incrementAndGet();
            return cookie(50001, TOKEN_A);
        }, this::inProcessChannel);
        WalletGrpc.WalletBlockingStub stub = WalletGrpc.newBlockingStub(channel);

        for (int i = 0; i < 2; i++) {
            assertThatThrownBy(() -> stub.isWalletReady(IsWalletReadyRequest.getDefaultInstance()))
                    .isInstanceOf(StatusRuntimeException.class);
        }

        assertThat(reads.get()).isEqualTo(1);
        assertThat(infoRequests.get()).isEqualTo(1);
    }

    // The GetInfo check runs inside gRPC: starting a call returns at once, and the call goes out when the answer
    // arrived. A caller on the UI thread or under a lock therefore never waits for the daemon.
    @Test
    void startingACallNeverWaitsForTheGetInfoCheck() throws Exception {
        startDaemon(50001, TOKEN_A);
        holdInfoAnswers = true;
        channel = new MusigdChannel(() -> cookie(50001, TOKEN_A), this::inProcessChannel);

        ListenableFuture<IsWalletReadyResponse> answer = WalletGrpc.newFutureStub(channel)
                .isWalletReady(IsWalletReadyRequest.getDefaultInstance());

        assertThat(answer.isDone()).isFalse();
        assertThat(servedPorts).isEmpty();
        StreamObserver<GetInfoResponse> held = heldInfoAnswer.get();
        assertThat(held).isNotNull();
        held.onNext(infoAnswer(INSTANCE_ID, 1));
        held.onCompleted();
        answer.get(5, TimeUnit.SECONDS);
        assertThat(servedPorts).containsExactly(50001);
    }

    // After a lost connection gRPC connects again to the same port. Another process may listen there by then (the
    // daemon's port is free after it ended), so the check runs again on the new connection and that process gets
    // GetInfo only, never a call with a secret in its request.
    @Test
    void anotherProcessAtThePortOfACheckedDaemonGetsOnlyGetInfo() throws Exception {
        startDaemon(50001, TOKEN_A);
        channel = new MusigdChannel(() -> cookie(50001, TOKEN_A), this::inProcessChannel);
        WalletGrpc.WalletBlockingStub stub = WalletGrpc.newBlockingStub(channel);
        stub.isWalletReady(IsWalletReadyRequest.getDefaultInstance());
        String name = serverNames.get(50001);

        stopDaemon(50001);
        receivedMethods.clear();
        startServer(name, 50001, TOKEN_A, OTHER_INSTANCE_ID, 1);

        assertThatThrownBy(() -> stub.isWalletReady(IsWalletReadyRequest.getDefaultInstance()))
                .isInstanceOfSatisfying(StatusRuntimeException.class,
                        e -> assertThat(e.getStatus().getCode()).isEqualTo(Status.Code.UNAVAILABLE));
        assertThat(receivedMethods).containsOnly(DaemonGrpc.getGetInfoMethod().getFullMethodName());
        assertThat(servedPorts).containsExactly(50001);
    }

    // The production transport carries the bearer header and musigd's binary error detail: a detailed UNAVAILABLE
    // keeps the endpoint (the trailer arrived) and decodes to the daemon's reason and outcome
    @Test
    void onTheProductionTransportTheTokenAndTheErrorDetailArrive() throws Exception {
        Server server = startNettyServer(0, 1, TOKEN_A, INSTANCE_ID);
        int port = server.getPort();
        walletFailure = MusigdTestErrors.failure(Status.Code.UNAVAILABLE, "store locked",
                Reason.REASON_STORE_LOCKED, Outcome.OUTCOME_NOT_APPLIED_RETRYABLE);
        AtomicInteger reads = new AtomicInteger();
        channel = new MusigdChannel(() -> {
            reads.incrementAndGet();
            return cookie(port, TOKEN_A);
        }, MusigdChannel::loopbackChannel);
        WalletGrpc.WalletBlockingStub stub = WalletGrpc.newBlockingStub(channel);

        for (int i = 0; i < 2; i++) {
            Throwable thrown = catchThrowable(() -> stub.isWalletReady(IsWalletReadyRequest.getDefaultInstance()));

            MusigdException decoded = MusigdErrors.toMusigdException("IsWalletReady", thrown, false);
            assertThat(decoded.getReason()).isEqualTo(MusigdReason.STORE_LOCKED);
            assertThat(decoded.getOutcome()).isEqualTo(MusigdOutcome.NOT_APPLIED_RETRYABLE);
        }

        assertThat(reads.get()).isEqualTo(1);
        assertThat(infoRequests.get()).isEqualTo(1);
        assertThat(receivedAuthorization).hasSize(3).containsOnly("Bearer " + TOKEN_A);
    }

    // As anotherProcessAtThePortOfACheckedDaemonGetsOnlyGetInfo, on the production transport: the attributes of a
    // Netty connection identify it, so when the same gRPC channel connects to the port again the new connection is
    // checked again
    @Test
    void onTheProductionTransportAnotherProcessAtThePortGetsOnlyGetInfo() throws Exception {
        Server daemon = startNettyServer(0, 1, TOKEN_A, INSTANCE_ID);
        int port = daemon.getPort();
        List<ManagedChannel> created = new CopyOnWriteArrayList<>();
        channel = new MusigdChannel(() -> cookie(port, TOKEN_A), cookiePort -> {
            ManagedChannel loopback = MusigdChannel.loopbackChannel(cookiePort);
            created.add(loopback);
            return loopback;
        });
        WalletGrpc.WalletBlockingStub stub = WalletGrpc.newBlockingStub(channel);
        stub.isWalletReady(IsWalletReadyRequest.getDefaultInstance());
        assertThat(servedPorts).containsExactly(1);

        daemon.shutdownNow().awaitTermination(5, TimeUnit.SECONDS);
        // Wait until the channel saw the connection end, so the next call connects again on the same gRPC channel
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (created.get(0).getState(false) == ConnectivityState.READY && System.nanoTime() - deadline < 0) {
            Thread.sleep(20);
        }
        assertThat(created.get(0).getState(false)).isNotEqualTo(ConnectivityState.READY);
        receivedMethods.clear();
        startNettyServer(port, 2, TOKEN_A, OTHER_INSTANCE_ID);

        assertThatThrownBy(() -> stub.isWalletReady(IsWalletReadyRequest.getDefaultInstance()))
                .isInstanceOfSatisfying(StatusRuntimeException.class,
                        e -> assertThat(e.getStatus().getCode()).isEqualTo(Status.Code.UNAVAILABLE));

        assertThat(created).hasSize(1);
        assertThat(receivedMethods).containsExactly(DaemonGrpc.getGetInfoMethod().getFullMethodName());
        assertThat(servedPorts).containsExactly(1);
    }

    // A transport without attributes cannot tell its connections apart, so no check is bound to it
    @Test
    void aConnectionWithoutTransportAttributesIsNotIdentified() {
        assertThat(MusigdChannel.identifiesConnection(Attributes.EMPTY)).isFalse();
        assertThat(MusigdChannel.identifiesConnection(Attributes.newBuilder()
                .set(Attributes.Key.create("connection"), new Object()).build())).isTrue();
    }

    @Test
    void theCookieIsReadOnceWhileCallsSucceed() throws Exception {
        startDaemon(50001, TOKEN_A);
        AtomicInteger reads = new AtomicInteger();
        channel = new MusigdChannel(() -> {
            reads.incrementAndGet();
            return cookie(50001, TOKEN_A);
        }, this::inProcessChannel);

        for (int i = 0; i < 3; i++) {
            WalletGrpc.newBlockingStub(channel).isWalletReady(IsWalletReadyRequest.getDefaultInstance());
        }

        assertThat(reads.get()).isEqualTo(1);
    }

    @Test
    void withoutACookieTheCallFailsAsUnavailableAndNothingIsSent() throws Exception {
        startDaemon(50001, TOKEN_A);
        channel = new MusigdChannel(() -> {
            throw new MusigdCookieException(MusigdCookieException.Reason.MISSING, "no cookie");
        }, this::inProcessChannel);

        assertThatThrownBy(() -> WalletGrpc.newBlockingStub(channel).isWalletReady(IsWalletReadyRequest.getDefaultInstance()))
                .isInstanceOfSatisfying(StatusRuntimeException.class,
                        e -> assertThat(e.getStatus().getCode()).isEqualTo(Status.Code.UNAVAILABLE));
        assertThat(receivedAuthorization).isEmpty();
    }

    @Test
    void aDaemonOfAnotherRunGetsNoCallAndTheCookieIsReadAgain() throws Exception {
        startDaemon(50001, TOKEN_A, OTHER_INSTANCE_ID, 1);
        AtomicInteger reads = new AtomicInteger();
        channel = new MusigdChannel(() -> {
            reads.incrementAndGet();
            return cookie(50001, TOKEN_A);
        }, this::inProcessChannel);
        WalletGrpc.WalletBlockingStub stub = WalletGrpc.newBlockingStub(channel);

        for (int i = 0; i < 2; i++) {
            assertThatThrownBy(() -> stub.isWalletReady(IsWalletReadyRequest.getDefaultInstance()))
                    .isInstanceOfSatisfying(StatusRuntimeException.class, e -> {
                        assertThat(e.getStatus().getCode()).isEqualTo(Status.Code.UNAVAILABLE);
                        assertThat(e.getStatus().getCause()).isInstanceOfSatisfying(MusigdCookieException.class,
                                cause -> assertThat(cause.getReason())
                                        .isEqualTo(MusigdCookieException.Reason.INSTANCE_MISMATCH));
                    });
        }

        assertThat(servedPorts).isEmpty();
        assertThat(reads.get()).isEqualTo(2);
    }

    @Test
    void aDaemonWithAnotherApiMajorVersionGetsNoCall() throws Exception {
        startDaemon(50001, TOKEN_A, INSTANCE_ID, 2);
        channel = new MusigdChannel(() -> cookie(50001, TOKEN_A), this::inProcessChannel);

        assertThatThrownBy(channel::requestInfo)
                .isInstanceOfSatisfying(MusigdCookieException.class,
                        e -> assertThat(e.getReason()).isEqualTo(MusigdCookieException.Reason.API_VERSION_UNSUPPORTED));
        assertThatThrownBy(() -> WalletGrpc.newBlockingStub(channel).isWalletReady(IsWalletReadyRequest.getDefaultInstance()))
                .isInstanceOf(StatusRuntimeException.class);
        assertThat(servedPorts).isEmpty();
    }

    // The required minor stands for behaviours which the schema does not show, so an older daemon of the same major is
    // refused like another major (bisq-musig ADR-0009 D5, INV-0009-18)
    @Test
    void aDaemonBelowTheRequiredApiMinorVersionGetsNoCall() throws Exception {
        answeredApiMinor = MusigdChannel.REQUIRED_API_MINOR - 1;
        startDaemon(50001, TOKEN_A);
        channel = new MusigdChannel(() -> cookie(50001, TOKEN_A), this::inProcessChannel);

        assertThatThrownBy(channel::requestInfo)
                .isInstanceOfSatisfying(MusigdCookieException.class,
                        e -> assertThat(e.getReason()).isEqualTo(MusigdCookieException.Reason.API_VERSION_UNSUPPORTED));
        assertThatThrownBy(() -> WalletGrpc.newBlockingStub(channel)
                .isWalletReady(IsWalletReadyRequest.getDefaultInstance()))
                .isInstanceOf(StatusRuntimeException.class);
        assertThat(servedPorts).isEmpty();
    }

    // The minor is a uint32 on the wire, which Java reads as a signed int: 2^31 and the largest value arrive negative
    // and are later minors all the same
    @ParameterizedTest
    @ValueSource(ints = {MusigdChannel.REQUIRED_API_MINOR + 1, Integer.MIN_VALUE, -1})
    void aDaemonWithALaterApiMinorVersionGetsItsCalls(int apiMinor) throws Exception {
        answeredApiMinor = apiMinor;
        startDaemon(50001, TOKEN_A);
        channel = new MusigdChannel(() -> cookie(50001, TOKEN_A), this::inProcessChannel);

        assertThat(channel.requestInfo().getApiMinor()).isEqualTo(apiMinor);
        WalletGrpc.newBlockingStub(channel).isWalletReady(IsWalletReadyRequest.getDefaultInstance());
        assertThat(servedPorts).containsExactly(50001);
    }

    @Test
    void theRequiredApiMinorVersionIsOne() {
        assertThat(MusigdChannel.REQUIRED_API_MINOR).isEqualTo(1);
    }

    @Test
    void requestInfoReturnsTheCheckedAnswer() throws Exception {
        startDaemon(50001, TOKEN_A);
        channel = new MusigdChannel(() -> cookie(50001, TOKEN_A), this::inProcessChannel);

        GetInfoResponse info = channel.requestInfo();

        assertThat(info.getApiMajor()).isEqualTo(1);
        assertThat(info.getInstanceId().toByteArray()).isEqualTo(INSTANCE_ID);
    }

    @Test
    void theProductionChannelDialsOnlyTheIpv4LoopbackAddress() {
        ManagedChannel loopback = MusigdChannel.loopbackChannel(50123);
        try {
            assertThat(loopback.authority()).isEqualTo("127.0.0.1:50123");
        } finally {
            loopback.shutdownNow();
        }
    }

    @Test
    void theLoopbackChannelRefusesAPortOutsideTheRange() {
        assertThatThrownBy(() -> MusigdChannel.loopbackChannel(0)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> MusigdChannel.loopbackChannel(65536)).isInstanceOf(IllegalArgumentException.class);
    }

    private static MusigdCookie cookie(int port, String token) throws MusigdCookieException {
        return MusigdCookie.parse("version=1\npid=1\nport=" + port + "\ninstance-id=" + "07".repeat(16)
                + "\ntoken=" + token + "\n");
    }

    private ManagedChannel inProcessChannel(int port) {
        return InProcessChannelBuilder.forName(serverNames.get(port)).directExecutor().build();
    }

    private void startDaemon(int port, String token) throws Exception {
        startDaemon(port, token, INSTANCE_ID, 1);
    }

    private void startDaemon(int port, String token, byte[] instanceId, int apiMajor) throws Exception {
        startServer(InProcessServerBuilder.generateName(), port, token, instanceId, apiMajor);
    }

    private void stopDaemon(int port) throws InterruptedException {
        serverByPort.get(port).shutdownNow().awaitTermination(5, TimeUnit.SECONDS);
    }

    private GetInfoResponse infoAnswer(byte[] instanceId, int apiMajor) {
        return GetInfoResponse.newBuilder()
                .setApiMajor(apiMajor)
                .setApiMinor(answeredApiMinor)
                .setInstanceId(ByteString.copyFrom(instanceId))
                .build();
    }

    private void startServer(String name, int port, String token, byte[] instanceId, int apiMajor) throws Exception {
        InProcessServerBuilder builder = InProcessServerBuilder.forName(name).directExecutor();
        services(port, token, instanceId, apiMajor).forEach(builder::addService);
        Server server = builder.build().start();
        serverNames.put(port, name);
        servers.add(server);
        serverByPort.put(port, server);
    }

    // A daemon on the production transport (plaintext HTTP/2 over Netty). Port 0 binds a free port; another port is
    // retried for a while, as the port of a server which just stopped can stay busy for a moment.
    private Server startNettyServer(int port, int servedPort, String token, byte[] instanceId) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (true) {
            ServerBuilder<?> builder = Grpc.newServerBuilderForPort(port, InsecureServerCredentials.create());
            services(servedPort, token, instanceId, 1).forEach(builder::addService);
            try {
                Server server = builder.build().start();
                servers.add(server);
                return server;
            } catch (IOException e) {
                if (port == 0 || System.nanoTime() - deadline >= 0) {
                    throw e;
                }
                Thread.sleep(50);
            }
        }
    }

    private List<ServerServiceDefinition> services(int port, String token, byte[] instanceId, int apiMajor) {
        DaemonGrpc.DaemonImplBase daemon = new DaemonGrpc.DaemonImplBase() {
            @Override
            public void getInfo(GetInfoRequest request, StreamObserver<GetInfoResponse> observer) {
                infoRequests.incrementAndGet();
                if (holdInfoAnswers) {
                    heldInfoAnswer.set(observer);
                    return;
                }
                observer.onNext(infoAnswer(instanceId, apiMajor));
                observer.onCompleted();
            }
        };
        WalletGrpc.WalletImplBase wallet = new WalletGrpc.WalletImplBase() {
            @Override
            public void isWalletReady(IsWalletReadyRequest request, StreamObserver<IsWalletReadyResponse> observer) {
                servedPorts.add(port);
                if (walletFailure != null) {
                    observer.onError(walletFailure);
                    return;
                }
                observer.onNext(IsWalletReadyResponse.getDefaultInstance());
                observer.onCompleted();
            }
        };
        ServerInterceptor auth = new ServerInterceptor() {
            @Override
            public <Q, R> ServerCall.Listener<Q> interceptCall(ServerCall<Q, R> call, Metadata headers,
                                                               ServerCallHandler<Q, R> next) {
                receivedMethods.add(call.getMethodDescriptor().getFullMethodName());
                String value = headers.get(MusigdChannel.AUTHORIZATION);
                receivedAuthorization.add(String.valueOf(value));
                if (!("Bearer " + token).equals(value)) {
                    call.close(Status.UNAUTHENTICATED, new Metadata());
                    return new ServerCall.Listener<>() {
                    };
                }
                return next.startCall(call, headers);
            }
        };
        return List.of(ServerInterceptors.intercept(wallet, auth), ServerInterceptors.intercept(daemon, auth));
    }

    private static byte[] filled(int length, int value) {
        byte[] bytes = new byte[length];
        java.util.Arrays.fill(bytes, (byte) value);
        return bytes;
    }
}

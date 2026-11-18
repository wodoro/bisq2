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

import bisq.wallet.protobuf.IsWalletReadyRequest;
import bisq.wallet.protobuf.IsWalletReadyResponse;
import bisq.wallet.protobuf.SubscribeWalletEventsRequest;
import bisq.wallet.protobuf.WalletEvent;
import bisq.wallet.protobuf.WalletGrpc;
import io.grpc.ClientInterceptors;
import io.grpc.Context;
import io.grpc.Deadline;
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

import java.io.IOException;
import java.time.Duration;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class MusigdCallDeadlinesTest {
    private static final Duration DEADLINE = Duration.ofMillis(300);

    private final AtomicReference<Optional<Deadline>> deadlineSeenByDaemon = new AtomicReference<>();
    private volatile boolean answer;
    private Server server;
    private ManagedChannel channel;
    private WalletGrpc.WalletBlockingStub stub;

    @BeforeEach
    void setUp() throws IOException {
        String name = InProcessServerBuilder.generateName();
        server = InProcessServerBuilder.forName(name)
                .directExecutor()
                .addService(new WalletGrpc.WalletImplBase() {
                    @Override
                    public void isWalletReady(IsWalletReadyRequest request,
                                              StreamObserver<IsWalletReadyResponse> responseObserver) {
                        deadlineSeenByDaemon.set(Optional.ofNullable(Context.current().getDeadline()));
                        if (answer) {
                            responseObserver.onNext(IsWalletReadyResponse.getDefaultInstance());
                            responseObserver.onCompleted();
                        }
                    }

                    @Override
                    public void subscribeWalletEvents(SubscribeWalletEventsRequest request,
                                                      StreamObserver<WalletEvent> responseObserver) {
                        deadlineSeenByDaemon.set(Optional.ofNullable(Context.current().getDeadline()));
                        responseObserver.onCompleted();
                    }
                })
                .build()
                .start();
        channel = InProcessChannelBuilder.forName(name).build();
        String longLivedStream = WalletGrpc.getSubscribeWalletEventsMethod().getFullMethodName();
        stub = WalletGrpc.newBlockingStub(ClientInterceptors.intercept(channel,
                new MusigdCallDeadlines(DEADLINE, Set.of(longLivedStream))));
    }

    @AfterEach
    void tearDown() {
        channel.shutdownNow();
        server.shutdownNow();
    }

    @Test
    void aCallWhichTheDaemonNeverAnswersEndsAtTheDeadline() {
        answer = false;
        long start = System.nanoTime();

        assertThatThrownBy(() -> stub.isWalletReady(IsWalletReadyRequest.getDefaultInstance()))
                .isInstanceOfSatisfying(StatusRuntimeException.class,
                        e -> assertThat(e.getStatus().getCode()).isEqualTo(Status.Code.DEADLINE_EXCEEDED));
        assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(10));
    }

    @Test
    void aCallWithoutDeadlineGetsTheDefaultOne() {
        answer = true;

        stub.isWalletReady(IsWalletReadyRequest.getDefaultInstance());

        assertThat(deadlineSeenByDaemon.get()).hasValueSatisfying(deadline ->
                assertThat(deadline.timeRemaining(TimeUnit.MILLISECONDS)).isLessThanOrEqualTo(DEADLINE.toMillis()));
    }

    @Test
    void theDeadlineOfTheCallerIsKept() {
        answer = true;

        stub.withDeadlineAfter(30, TimeUnit.SECONDS).isWalletReady(IsWalletReadyRequest.getDefaultInstance());

        assertThat(deadlineSeenByDaemon.get()).hasValueSatisfying(deadline ->
                assertThat(deadline.timeRemaining(TimeUnit.SECONDS)).isGreaterThan(20));
    }

    @Test
    void aLongLivedStreamGetsNoDeadline() {
        stub.subscribeWalletEvents(SubscribeWalletEventsRequest.getDefaultInstance()).forEachRemaining(event -> {
        });

        assertThat(deadlineSeenByDaemon.get()).isEmpty();
    }

    @Test
    void aDeadlineMustBePositive() {
        assertThatThrownBy(() -> new MusigdCallDeadlines(Duration.ZERO, Set.of()))
                .isInstanceOf(IllegalArgumentException.class);
    }
}

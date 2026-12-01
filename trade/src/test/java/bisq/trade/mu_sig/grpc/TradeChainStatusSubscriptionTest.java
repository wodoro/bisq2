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

package bisq.trade.mu_sig.grpc;

import bisq.common.mu_sig.MusigdException;
import bisq.trade.mu_sig.MuSigDepositTxStatus;
import bisq.trade.mu_sig.MusigdTestFailures;
import bisq.trade.protobuf.MusigGrpc;
import bisq.trade.protobuf.SubscribeTradeChainStatusRequest;
import bisq.trade.protobuf.TradeChainStatus;
import bisq.trade.protobuf.TradeOutputSpend;
import bisq.musigd.protobuf.Outcome;
import bisq.musigd.protobuf.Reason;
import com.google.protobuf.ByteString;
import io.grpc.Status;
import io.grpc.stub.ClientCallStreamObserver;
import io.grpc.stub.ClientResponseObserver;
import io.grpc.stub.StreamObserver;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

class TradeChainStatusSubscriptionTest {
    private static final byte[] TX_ID_BYTES = new byte[32];

    static {
        for (int i = 0; i < 32; i++) {
            TX_ID_BYTES[i] = (byte) i;
        }
    }

    // The explorer hex is the reverse of the bytes: 1f1e...00
    private static final String EXPLORER_TX_ID = "1f1e1d1c1b1a191817161514131211100f0e0d0c0b0a09080706050403020100";

    private final List<StreamObserver<TradeChainStatus>> streams = new ArrayList<>();
    private final List<ClientCallStreamObserver<SubscribeTradeChainStatusRequest>> calls = new ArrayList<>();
    private final List<Timer> timers = new ArrayList<>();
    private final List<MuSigDepositTxStatus> statuses = new ArrayList<>();
    private final List<Boolean> unavailable = new ArrayList<>();
    private TradeChainStatusSubscription subscription;

    private record Timer(Duration delay, Runnable task, boolean[] cancelled) {
        void fire() {
            if (!cancelled[0]) {
                task.run();
            }
        }
    }

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        MusigGrpc.MusigStub stub = mock(MusigGrpc.MusigStub.class);
        doAnswer(invocation -> {
            ClientResponseObserver<SubscribeTradeChainStatusRequest, TradeChainStatus> observer = invocation.getArgument(1);
            ClientCallStreamObserver<SubscribeTradeChainStatusRequest> call = mock(ClientCallStreamObserver.class);
            observer.beforeStart(call);
            calls.add(call);
            streams.add(observer);
            return null;
        }).when(stub).subscribeTradeChainStatus(any(), any());
        subscription = new TradeChainStatusSubscription("trade-id", () -> stub,
                new TradeChainStatusSubscription.Listener() {
                    @Override
                    public void onDepositTxStatus(MuSigDepositTxStatus status) {
                        statuses.add(status);
                    }

                    @Override
                    public void onUnavailable(MusigdException error, boolean willRetry) {
                        unavailable.add(willRetry);
                    }
                },
                (delay, task) -> {
                    boolean[] cancelled = {false};
                    timers.add(new Timer(delay, task, cancelled));
                    return () -> cancelled[0] = true;
                });
    }

    @Test
    void aSnapshotReachesTheListenerWithTheExplorerTxId() {
        subscription.start();
        streams.get(0).onNext(snapshot(2, 800_000));

        assertThat(statuses).containsExactly(new MuSigDepositTxStatus(EXPLORER_TX_ID, 2, 800_000));
    }

    @Test
    void aSnapshotWithoutValidTxIdIsDropped() {
        subscription.start();
        streams.get(0).onNext(TradeChainStatus.newBuilder().setDepositTxId(ByteString.copyFrom(new byte[31])).build());

        assertThat(statuses).isEmpty();
    }

    @Test
    void aFailedStreamIsOpenedAgainWithBackoff() {
        subscription.start();
        streams.get(0).onError(Status.UNAVAILABLE.asRuntimeException());
        Timer firstRetry = lastTimer();
        firstRetry.fire();
        streams.get(1).onError(Status.UNAVAILABLE.asRuntimeException());
        Timer secondRetry = lastTimer();

        assertThat(unavailable).containsExactly(true, true);
        assertThat(firstRetry.delay()).isEqualTo(Duration.ofSeconds(1));
        assertThat(secondRetry.delay()).isEqualTo(Duration.ofSeconds(2));
        secondRetry.fire();
        assertThat(streams).hasSize(3);

        // A message resets the backoff
        streams.get(2).onNext(snapshot(0, 1));
        streams.get(2).onCompleted();
        assertThat(lastTimer().delay()).isEqualTo(Duration.ofSeconds(1));
    }

    // INV-0009-17: a stream has a deadline for its first message
    @Test
    void aStreamWithoutFirstMessageIsOpenedAgain() {
        subscription.start();
        Timer firstMessageDeadline = timers.get(0);
        assertThat(firstMessageDeadline.delay()).isEqualTo(TradeChainStatusSubscription.FIRST_MESSAGE_DEADLINE);

        firstMessageDeadline.fire();

        verify(calls.get(0)).cancel(any(), any());
        assertThat(streams).hasSize(2);
        // The error of the cancelled stream is ignored
        streams.get(0).onError(Status.CANCELLED.asRuntimeException());
        assertThat(unavailable).isEmpty();
        assertThat(streams).hasSize(2);
    }

    @Test
    void theFirstMessageStopsTheDeadline() {
        subscription.start();
        streams.get(0).onNext(snapshot(0, 1));
        timers.get(0).fire();

        assertThat(streams).hasSize(1);
    }

    // A permanent refusal, for example while the daemon's chain engine is not up, is asked again slowly instead of in a
    // loop or never (the trade would stay unwatched until a restart), and at once when the owner starts it again
    @Test
    void aRefusedStreamIsAskedAgainSlowlyOrWhenStartedAgain() {
        subscription.start();
        streams.get(0).onError(MusigdTestFailures.failure(Status.Code.FAILED_PRECONDITION,
                Reason.REASON_ILLEGAL_STATE, Outcome.OUTCOME_NOT_APPLIED_PERMANENT));

        assertThat(unavailable).containsExactly(false);
        assertThat(subscription.isRunning()).isTrue();
        Timer slowRetry = lastTimer();
        assertThat(slowRetry.delay()).isEqualTo(TradeChainStatusSubscription.PERMANENT_ERROR_RETRY_DELAY);
        slowRetry.fire();
        assertThat(streams).hasSize(2);

        streams.get(1).onError(MusigdTestFailures.failure(Status.Code.FAILED_PRECONDITION,
                Reason.REASON_ILLEGAL_STATE, Outcome.OUTCOME_NOT_APPLIED_PERMANENT));
        Timer secondSlowRetry = lastTimer();
        // The owner starts it again, for example for a new daemon instance; the slow retry is then void
        subscription.start();
        assertThat(streams).hasSize(3);
        secondSlowRetry.fire();
        assertThat(streams).hasSize(3);

        // A started stream which has not failed is not opened twice
        subscription.start();
        assertThat(streams).hasSize(3);
    }

    @Test
    void aStoppedSubscriptionCancelsItsStreamAndIgnoresLateMessages() {
        subscription.start();
        subscription.stop();

        verify(calls.get(0)).cancel(any(), any());
        streams.get(0).onNext(snapshot(1, 1));
        streams.get(0).onError(Status.CANCELLED.asRuntimeException());
        timers.forEach(Timer::fire);

        assertThat(statuses).isEmpty();
        assertThat(unavailable).isEmpty();
        assertThat(streams).hasSize(1);
    }

    @Test
    void aFailingListenerDoesNotEndTheStream() {
        List<MuSigDepositTxStatus> seen = new ArrayList<>();
        MusigGrpc.MusigStub stub = mock(MusigGrpc.MusigStub.class);
        List<StreamObserver<TradeChainStatus>> ownStreams = new ArrayList<>();
        doAnswer(invocation -> {
            ownStreams.add(invocation.getArgument(1));
            return null;
        }).when(stub).subscribeTradeChainStatus(any(), any());
        TradeChainStatusSubscription failing = new TradeChainStatusSubscription("trade-id", () -> stub,
                new TradeChainStatusSubscription.Listener() {
                    @Override
                    public void onDepositTxStatus(MuSigDepositTxStatus status) {
                        seen.add(status);
                        throw new IllegalStateException("listener failure");
                    }

                    @Override
                    public void onUnavailable(MusigdException error, boolean willRetry) {
                    }
                },
                (delay, task) -> () -> {
                });
        failing.start();

        ownStreams.get(0).onNext(snapshot(0, 1));
        ownStreams.get(0).onNext(snapshot(1, 2));

        assertThat(seen).hasSize(2);
        assertThat(failing.isRunning()).isTrue();
    }

    @Test
    void theTxIdIsReversedIntoExplorerOrder() {
        assertThat(TradeChainStatusSubscription.toDepositTxStatus(snapshot(0, 0)))
                .hasValueSatisfying(status -> assertThat(status.txId()).isEqualTo(EXPLORER_TX_ID));
        assertThat(HexFormat.of().formatHex(TX_ID_BYTES)).isNotEqualTo(EXPLORER_TX_ID);
    }

    // bisq-musig ADR-0005 D5: the alerts and a conflicted deposit reach the trade, bounded and without control
    // characters
    @Test
    void theAlertsAndAConflictedDepositAreKept() {
        TradeChainStatus.Builder builder = snapshot(0, 1).toBuilder()
                .addSpends(TradeOutputSpend.newBuilder().setWatchedOutput("DepositInput")
                        .setSpendClass("DepositConflicted").setNumConfirmations(2))
                .addAlerts("conflicted\ndeposit\u202e")
                .addAlerts("x".repeat(500));
        for (int i = 0; i < 40; i++) {
            builder.addAlerts("alert " + i);
        }

        MuSigDepositTxStatus status = TradeChainStatusSubscription.toDepositTxStatus(builder.build()).orElseThrow();

        assertThat(status.depositConflicted()).isTrue();
        assertThat(status.hasChainAlert()).isTrue();
        assertThat(status.alerts()).hasSize(TradeChainStatusSubscription.MAX_ALERTS);
        assertThat(status.alerts().get(0)).isEqualTo("conflicted?deposit?");
        assertThat(status.alerts().get(1)).hasSizeLessThanOrEqualTo(200);
        MuSigDepositTxStatus plain = TradeChainStatusSubscription.toDepositTxStatus(snapshot(1, 1)).orElseThrow();
        assertThat(plain.hasChainAlert()).isFalse();
        assertThat(TradeChainStatusSubscription.toDepositTxStatus(snapshot(0, 1).toBuilder()
                .addSpends(TradeOutputSpend.newBuilder().setSpendClass("Deposit")).build()).orElseThrow()
                .depositConflicted()).isFalse();
    }

    // warning-path.md: the height of a confirmed Warning Tx of either trader, h_W = tip - confirmations + 1, from which
    // the Redirect and Claim locks count. A count above the tip is no chain fact and is dropped
    @Test
    void theHeightOfAConfirmedWarningTxIsKept() {
        for (String spendClass : new String[]{"Warning(Buyer)", "Warning(Seller)"}) {
            MuSigDepositTxStatus status = TradeChainStatusSubscription.toDepositTxStatus(snapshot(10, 800_100)
                    .toBuilder()
                    .addSpends(TradeOutputSpend.newBuilder().setWatchedOutput("DepositOutput")
                            .setSpendClass(spendClass).setNumConfirmations(3))
                    .build()).orElseThrow();
            assertThat(status.warningTxConfirmations()).as(spendClass).isEqualTo(3);
            assertThat(status.findWarningTxHeight()).as(spendClass).contains(800_098);
        }
        assertThat(TradeChainStatusSubscription.toDepositTxStatus(snapshot(10, 800_100)).orElseThrow()
                .findWarningTxHeight()).isEmpty();
        assertThat(TradeChainStatusSubscription.toDepositTxStatus(snapshot(10, 800_100).toBuilder()
                .addSpends(TradeOutputSpend.newBuilder().setSpendClass("Redirect(Seller)").setNumConfirmations(2))
                .build()).orElseThrow().findWarningTxHeight()).isEmpty();
        assertThat(TradeChainStatusSubscription.toDepositTxStatus(snapshot(10, 5).toBuilder()
                .addSpends(TradeOutputSpend.newBuilder().setSpendClass("Warning(Buyer)").setNumConfirmations(-1))
                .build()).orElseThrow().findWarningTxHeight()).isEmpty();
    }

    // A known answer: the txid of the genesis coinbase is the reversed double SHA-256 of its raw transaction
    @Test
    void theTxIdOfAKnownTransactionComesOutInExplorerOrder() throws Exception {
        byte[] rawGenesisCoinbase = HexFormat.of().parseHex("01000000010000000000000000000000000000000000000000000000"
                + "000000000000000000ffffffff4d04ffff001d0104455468652054696d65732030332f4a616e2f32303039204368616e"
                + "63656c6c6f72206f6e206272696e6b206f66207365636f6e64206261696c6f757420666f722062616e6b73ffffffff01"
                + "00f2052a01000000434104678afdb0fe5548271967f1a67130b7105cd6a828e03909a67962e0ea1f61deb649f6bc3f4cef"
                + "38c4f35504e51ec112de5c384df7ba0b8d578a4c702b6bf11d5fac00000000");
        java.security.MessageDigest sha256 = java.security.MessageDigest.getInstance("SHA-256");
        byte[] txIdInTxOrder = sha256.digest(sha256.digest(rawGenesisCoinbase));
        TradeChainStatus snapshot = TradeChainStatus.newBuilder()
                .setDepositTxId(ByteString.copyFrom(txIdInTxOrder))
                .build();

        assertThat(TradeChainStatusSubscription.toDepositTxStatus(snapshot)).hasValueSatisfying(status ->
                assertThat(status.txId())
                        .isEqualTo("4a5e1e4baab89f3a32518a88c31bc87f618f76673e2cc77ab2127b7afdeda33b"));
    }

    private Timer lastTimer() {
        return timers.get(timers.size() - 1);
    }

    private static TradeChainStatus snapshot(int confirmations, int tipHeight) {
        return TradeChainStatus.newBuilder()
                .setDepositTxId(ByteString.copyFrom(TX_ID_BYTES))
                .setDepositConfirmations(confirmations)
                .setTipHeight(tipHeight)
                .build();
    }
}

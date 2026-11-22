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

package bisq.trade.mu_sig;

import bisq.common.data.ByteArray;
import bisq.common.proto.UnresolvableProtobufException;
import bisq.offer.Direction;
import bisq.persistence.Persistence;
import bisq.persistence.WriteWithoutDropPersistenceClient;
import bisq.persistence.backup.MaxBackupSize;
import bisq.persistence.backup.RestoreService;
import bisq.trade.ServiceProvider;
import bisq.trade.mu_sig.events.buyer.BuyersCloseTradeTimeoutEvent;
import bisq.trade.mu_sig.messages.network.CooperativeClosureMessage_G;
import bisq.trade.mu_sig.messages.network.PaymentReceivedMessage_F;
import bisq.trade.mu_sig.protocol.MuSigBuyerAsMakerProtocol;
import bisq.trade.mu_sig.protocol.MuSigProtocol;
import bisq.trade.mu_sig.protocol.MuSigTradeState;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * The write of a trade which reaches a final state while a write of the store runs: the old rate limited client dropped
 * it, so the file kept the queued messages and the processed types until a later change (record BT-13, A2, built with
 * the client without drop instead of a hook of its own). The persistence double serializes a copy when the test runs
 * its write, as the real write does, because the copy shares the live trades.
 */
class MuSigTradeStoreWriteWithoutDropTest {
    @TempDir
    Path tempDir;

    private TestClient client;
    private MuSigTrade trade;
    private MuSigProtocol protocol;
    private MuSigTradeService tradeService;

    @BeforeEach
    void setUp() throws UnresolvableProtobufException {
        client = new TestClient(tempDir);
        MuSigTrade created = MuSigTestTrades.createTrade(100_000, 0.25, Direction.BUY, true);
        CooperativeClosureMessage_G queued = new CooperativeClosureMessage_G("queued-message",
                created.getId(),
                MuSigProtocol.VERSION,
                created.getPeer().getNetworkId(),
                created.getMyself().getNetworkId(),
                new ByteArray(MuSigTestKeys.scalar(5)));
        trade = MuSigTrade.fromProto(created.toProto(false).toBuilder()
                .setState(MuSigTradeState.CUSTOM_PAYOUT_SIGNED.name())
                .addQueuedTradeMessages(queued.toValueProto(false))
                .addProcessedEventTypes(PaymentReceivedMessage_F.class.getName())
                .build());
        trade.setProtocolVersion(MuSigProtocol.VERSION);
        client.store.addTrade(trade);
        ServiceProvider serviceProvider = mock(ServiceProvider.class, RETURNS_DEEP_STUBS);
        tradeService = mock(MuSigTradeService.class);
        when(serviceProvider.getMuSigTradeService()).thenReturn(tradeService);
        when(tradeService.persist()).thenAnswer(invocation -> client.persist());
        protocol = new MuSigBuyerAsMakerProtocol(serviceProvider, trade);
        assertThat(trade.getEventQueue()).hasSize(1);
        assertThat(trade.getProcessedEventTypes()).isNotEmpty();
    }

    @Test
    void aFinalStateDuringARunningWriteIsInTheNextWrite() throws UnresolvableProtobufException {
        client.persist();

        protocol.handle(new BuyersCloseTradeTimeoutEvent());

        assertThat(trade.getTradeState()).isEqualTo(MuSigTradeState.BUYER_FORCE_CLOSED_TRADE);
        assertThat(client.persistence.writes).hasSize(1);
        client.persistence.run(0);
        assertThat(client.persistence.writes).hasSize(2);
        bisq.trade.protobuf.Trade written = client.persistence.run(1);
        assertThat(written.getState()).isEqualTo(MuSigTradeState.BUYER_FORCE_CLOSED_TRADE.name());
        assertThat(written.getQueuedTradeMessagesList()).isEmpty();
        assertThat(written.getProcessedEventTypesList()).isEmpty();
        assertThat(client.isUnsaved()).isFalse();
    }

    @Test
    void aFailedWriteOfTheFinalStateStaysUnsavedAndTheNextCallWritesIt() throws UnresolvableProtobufException {
        client.persist();
        protocol.handle(new BuyersCloseTradeTimeoutEvent());
        client.persistence.run(0);

        client.persistence.fail(1);

        assertThat(client.isUnsaved()).isTrue();
        client.persist();
        bisq.trade.protobuf.Trade written = client.persistence.run(2);
        assertThat(written.getState()).isEqualTo(MuSigTradeState.BUYER_FORCE_CLOSED_TRADE.name());
        assertThat(written.getQueuedTradeMessagesList()).isEmpty();
        assertThat(client.isUnsaved()).isFalse();
    }

    // Fsm.handle calls persist() under the monitor of the protocol, so the call must not wait for a write
    @Test
    void theWriteAtTheFinalStateDoesNotWaitUnderTheMonitorOfTheProtocol() {
        client.persist();

        assertTimeoutPreemptively(Duration.ofSeconds(10), () -> {
            synchronized (protocol) {
                protocol.handle(new BuyersCloseTradeTimeoutEvent());
            }
        });

        assertThat(trade.getTradeState()).isEqualTo(MuSigTradeState.BUYER_FORCE_CLOSED_TRADE);
        assertThat(client.persistence.writes).hasSize(1);
    }

    // A peer can send any number of messages with other message IDs, and Fsm.handle asks for a write after each, also
    // when the trade is in a final state and ignores it. The rate limited client wrote at most once per second; the
    // client without drop must bound the writes as well, so that the peer does not decide how often the whole store is
    // written on the persistence thread which all stores share. The timer and the clock are the test's, so a stall of
    // the host cannot end the interval within the loop.
    @Test
    void copiesOfAPeerMessageForATradeInAFinalStateCauseABoundedNumberOfWrites() {
        ImmediateClient immediateClient = new ImmediateClient(tempDir.resolve("immediate"));
        when(tradeService.persist()).thenAnswer(invocation -> immediateClient.persist());
        protocol.handle(new BuyersCloseTradeTimeoutEvent());
        assertThat(trade.getTradeState()).isEqualTo(MuSigTradeState.BUYER_FORCE_CLOSED_TRADE);
        assertThat(immediateClient.written).hasSize(1);

        for (int i = 0; i < 100; i++) {
            protocol.handle(new CooperativeClosureMessage_G("copy-" + i,
                    trade.getId(),
                    MuSigProtocol.VERSION,
                    trade.getPeer().getNetworkId(),
                    trade.getMyself().getNetworkId(),
                    new ByteArray(MuSigTestKeys.scalar(5))));
        }

        // Within the interval: no more write, and the calls joined one write which waits for the end of the interval
        assertThat(immediateClient.written).hasSize(1);
        assertThat(immediateClient.scheduled).hasSize(1);
        assertThat(immediateClient.isWritePending()).isTrue();

        immediateClient.scheduled.get(0).run();

        // The waiting write holds the final state, so no state of the calls is dropped
        assertThat(immediateClient.written).hasSize(2);
        assertThat(immediateClient.written.get(1).getState()).isEqualTo(MuSigTradeState.BUYER_FORCE_CLOSED_TRADE.name());
        assertThat(immediateClient.written.get(1).getQueuedTradeMessagesList()).isEmpty();
        assertThat(immediateClient.isWritePending()).isFalse();
    }

    private final class ControlledPersistence extends Persistence<MuSigTradeStore> {
        private final List<Write> writes = new CopyOnWriteArrayList<>();

        private record Write(MuSigTradeStore copy, CompletableFuture<Void> future) {
        }

        ControlledPersistence(Path dir) {
            super(dir, "ControlledMuSigTradeStore", MaxBackupSize.ZERO, new RestoreService());
        }

        @Override
        public CompletableFuture<Void> persistAsync(MuSigTradeStore copy) {
            Write write = new Write(copy, new CompletableFuture<>());
            writes.add(write);
            return write.future();
        }

        // Serializes the trade of the copy as the write would, then completes the write
        bisq.trade.protobuf.Trade run(int index) {
            Write write = writes.get(index);
            bisq.trade.protobuf.MuSigTradeStore proto = write.copy().toProto(false);
            write.future().complete(null);
            return proto.getTradeByIdOrThrow(trade.getId());
        }

        void fail(int index) {
            writes.get(index).future().completeExceptionally(new IOException("disk full"));
        }
    }

    // Completes each write at once, as a fast disk would, and records the trade of each write. The scheduled start of a
    // write runs only when the test runs it, and the clock stands still.
    private final class ImmediateClient extends WriteWithoutDropPersistenceClient<MuSigTradeStore> {
        private final List<bisq.trade.protobuf.Trade> written = new CopyOnWriteArrayList<>();
        private final List<Runnable> scheduled = new CopyOnWriteArrayList<>();
        private final Persistence<MuSigTradeStore> persistence;

        ImmediateClient(Path dir) {
            persistence = new Persistence<>(dir, "ImmediateMuSigTradeStore", MaxBackupSize.ZERO, new RestoreService()) {
                @Override
                public CompletableFuture<Void> persistAsync(MuSigTradeStore copy) {
                    written.add(copy.toProto(false).getTradeByIdOrThrow(trade.getId()));
                    return CompletableFuture.completedFuture(null);
                }
            };
        }

        @Override
        protected void scheduleWaitingWrite(Runnable task, long delayMs) {
            scheduled.add(task);
        }

        @Override
        protected long nanoTime() {
            return 0;
        }

        @Override
        public Persistence<MuSigTradeStore> getPersistence() {
            return persistence;
        }

        @Override
        public MuSigTradeStore getPersistableStore() {
            return client.store;
        }
    }

    private final class TestClient extends WriteWithoutDropPersistenceClient<MuSigTradeStore> {
        private final MuSigTradeStore store = new MuSigTradeStore();
        private final ControlledPersistence persistence;

        TestClient(Path dir) {
            persistence = new ControlledPersistence(dir);
        }

        // Without the interval, so that the tests control each write start
        @Override
        protected long getMinWriteIntervalInMs() {
            return 0;
        }

        // The test double completes no write by itself, so the shutdown hook of the client would wait for the full
        // bound at the end of the test JVM
        @Override
        protected long getShutdownWriteTimeoutInMs() {
            return 200;
        }

        @Override
        public Persistence<MuSigTradeStore> getPersistence() {
            return persistence;
        }

        @Override
        public MuSigTradeStore getPersistableStore() {
            return store;
        }
    }
}

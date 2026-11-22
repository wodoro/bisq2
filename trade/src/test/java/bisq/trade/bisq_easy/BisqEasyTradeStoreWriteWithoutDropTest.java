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

package bisq.trade.bisq_easy;

import bisq.common.util.StringUtils;
import bisq.identity.Identity;
import bisq.network.identity.NetworkId;
import bisq.offer.bisq_easy.BisqEasyOffer;
import bisq.persistence.Persistence;
import bisq.persistence.PersistenceClient;
import bisq.persistence.RateLimitedPersistenceClient;
import bisq.persistence.WriteWithoutDropPersistenceClient;
import bisq.persistence.backup.MaxBackupSize;
import bisq.persistence.backup.RestoreService;
import bisq.trade.ServiceProvider;
import bisq.trade.bisq_easy.protocol.BisqEasyBuyerAsTakerProtocol;
import bisq.trade.bisq_easy.protocol.BisqEasyProtocol;
import bisq.trade.bisq_easy.protocol.BisqEasyTradeState;
import bisq.trade.bisq_easy.protocol.messages.BisqEasyConfirmFiatReceiptMessage;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;

import static bisq.trade.bisq_easy.BisqEasyTradeTestData.QUOTE_AMOUNT;
import static bisq.trade.bisq_easy.BisqEasyTradeTestData.buyerAsTakerTrade;
import static bisq.trade.bisq_easy.BisqEasyTradeTestData.contract;
import static bisq.trade.bisq_easy.BisqEasyTradeTestData.identity;
import static bisq.trade.bisq_easy.BisqEasyTradeTestData.inState;
import static bisq.trade.bisq_easy.BisqEasyTradeTestData.offer;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * A state change of a Bisq Easy trade while a write of the store runs is in the next write. The rate limited client
 * dropped it (bisq2#5126 trade-store-dropped-write). The persistence double serializes a copy when the test runs its
 * write, as the real write does, because the copy shares the live trades.
 */
class BisqEasyTradeStoreWriteWithoutDropTest {
    @TempDir
    Path tempDir;

    @Test
    void aStateChangeDuringARunningWriteIsInTheNextWrite() {
        ControlledPersistence persistence = new ControlledPersistence(tempDir);
        BisqEasyTradeStore store = new BisqEasyTradeStore();
        WriteWithoutDropTestClient client = new WriteWithoutDropTestClient(persistence, store);

        assertThat(changeStateDuringARunningWrite(client, store, persistence))
                .isEqualTo(BisqEasyTradeState.BUYER_RECEIVED_SELLERS_FIAT_RECEIPT_CONFIRMATION.name());
    }

    // The same steps with the rate limited client: the call during the write is dropped, so no second write happens
    @Test
    void theRateLimitedClientDropsTheStateChangeDuringARunningWrite() {
        ControlledPersistence persistence = new ControlledPersistence(tempDir);
        BisqEasyTradeStore store = new BisqEasyTradeStore();
        RateLimitedTestClient client = new RateLimitedTestClient(persistence, store);

        assertThat(changeStateDuringARunningWrite(client, store, persistence)).isNull();
    }

    // Returns the state of the trade in the second write, or null without one
    private static String changeStateDuringARunningWrite(PersistenceClient<BisqEasyTradeStore> client,
                                                         BisqEasyTradeStore store,
                                                         ControlledPersistence persistence) {
        Identity makerIdentity = identity("maker");
        NetworkId makerNetworkId = makerIdentity.getNetworkId();
        Identity takerIdentity = identity("taker");
        NetworkId takerNetworkId = takerIdentity.getNetworkId();
        BisqEasyOffer offer = offer("offer-id", makerNetworkId, QUOTE_AMOUNT);
        BisqEasyTrade trade = inState(buyerAsTakerTrade(contract(offer, takerNetworkId, Optional.empty()),
                takerIdentity), BisqEasyTradeState.BUYER_SENT_FIAT_SENT_CONFIRMATION);
        store.addTrade(trade);
        ServiceProvider serviceProvider = mock(ServiceProvider.class, RETURNS_DEEP_STUBS);
        BisqEasyTradeService tradeService = mock(BisqEasyTradeService.class);
        when(serviceProvider.getBisqEasyTradeService()).thenReturn(tradeService);
        when(tradeService.persist()).thenAnswer(invocation -> client.persist());
        BisqEasyProtocol protocol = new BisqEasyBuyerAsTakerProtocol(serviceProvider, trade);
        client.persist();
        // The first write has serialized the store and still runs
        assertThat(persistence.serialize(0, trade.getId()))
                .isEqualTo(BisqEasyTradeState.BUYER_SENT_FIAT_SENT_CONFIRMATION.name());

        protocol.handle(new BisqEasyConfirmFiatReceiptMessage(StringUtils.createUid(),
                trade.getId(),
                BisqEasyProtocol.VERSION,
                makerNetworkId,
                takerNetworkId));

        assertThat(trade.getState()).isEqualTo(BisqEasyTradeState.BUYER_RECEIVED_SELLERS_FIAT_RECEIPT_CONFIRMATION);
        persistence.complete(0);
        if (persistence.writes.size() == 1) {
            return null;
        }
        String secondState = persistence.serialize(1, trade.getId());
        persistence.complete(1);
        return secondState;
    }

    private static final class ControlledPersistence extends Persistence<BisqEasyTradeStore> {
        private final List<Write> writes = new CopyOnWriteArrayList<>();

        private record Write(BisqEasyTradeStore copy, CompletableFuture<Void> future) {
        }

        ControlledPersistence(Path dir) {
            super(dir, "ControlledBisqEasyTradeStore", MaxBackupSize.ZERO, new RestoreService());
        }

        @Override
        public CompletableFuture<Void> persistAsync(BisqEasyTradeStore copy) {
            Write write = new Write(copy, new CompletableFuture<>());
            writes.add(write);
            return write.future();
        }

        // The state of the trade in the bytes of the write, serialized now as the write would
        String serialize(int index, String tradeId) {
            return writes.get(index).copy().toProto(false).getTradesList().stream()
                    .filter(trade -> trade.getId().equals(tradeId))
                    .findAny()
                    .orElseThrow()
                    .getState();
        }

        void complete(int index) {
            writes.get(index).future().complete(null);
        }
    }

    private static final class WriteWithoutDropTestClient
            extends WriteWithoutDropPersistenceClient<BisqEasyTradeStore> {
        private final ControlledPersistence persistence;
        private final BisqEasyTradeStore store;

        WriteWithoutDropTestClient(ControlledPersistence persistence, BisqEasyTradeStore store) {
            this.persistence = persistence;
            this.store = store;
        }

        // Without the interval, so that the test controls each write start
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
        public Persistence<BisqEasyTradeStore> getPersistence() {
            return persistence;
        }

        @Override
        public BisqEasyTradeStore getPersistableStore() {
            return store;
        }
    }

    private static final class RateLimitedTestClient extends RateLimitedPersistenceClient<BisqEasyTradeStore> {
        private final ControlledPersistence persistence;
        private final BisqEasyTradeStore store;

        RateLimitedTestClient(ControlledPersistence persistence, BisqEasyTradeStore store) {
            this.persistence = persistence;
            this.store = store;
        }

        @Override
        protected long getMaxWriteRateInMs() {
            return 0;
        }

        @Override
        public Persistence<BisqEasyTradeStore> getPersistence() {
            return persistence;
        }

        @Override
        public BisqEasyTradeStore getPersistableStore() {
            return store;
        }
    }
}

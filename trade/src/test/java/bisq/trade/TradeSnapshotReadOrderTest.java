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

package bisq.trade;

import bisq.common.fsm.Event;
import bisq.common.fsm.State;
import bisq.common.proto.UnresolvableProtobufException;
import bisq.contract.bisq_easy.BisqEasyContract;
import bisq.identity.Identity;
import bisq.network.identity.NetworkId;
import bisq.offer.Direction;
import bisq.offer.bisq_easy.BisqEasyOffer;
import bisq.trade.bisq_easy.BisqEasyTrade;
import bisq.trade.bisq_easy.BisqEasyTradeParty;
import bisq.trade.bisq_easy.BisqEasyTradeTestData;
import bisq.trade.bisq_easy.protocol.BisqEasyProtocol;
import bisq.trade.bisq_easy.protocol.BisqEasyTradeState;
import bisq.trade.bisq_easy.protocol.messages.BisqEasyConfirmFiatReceiptMessage;
import bisq.trade.bisq_easy.protocol.messages.BisqEasyConfirmFiatSentMessage;
import bisq.trade.mu_sig.MuSigTestTrades;
import bisq.trade.mu_sig.MuSigTrade;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The trade store writes a trade in another thread than its protocol. Fsm.handle sets the new state before the applied
 * event leaves the queue and records its type after that. A write reads the queue, then the processed types, then the
 * state, and the parties after them, so that it never stores the state before an event without the event
 * (docs/specifications/trade/queued-trade-messages.md, "State and event queue of one write").
 */
class TradeSnapshotReadOrderTest {
    @Test
    void aWriteReadsTheQueueThenTheTypesThenTheStateThenTheParties() {
        List<String> reads = new ArrayList<>();
        Identity makerIdentity = BisqEasyTradeTestData.identity("maker");
        Identity takerIdentity = BisqEasyTradeTestData.identity("taker");
        BisqEasyOffer offer = BisqEasyTradeTestData.offer("offer-id", makerIdentity.getNetworkId(),
                BisqEasyTradeTestData.QUOTE_AMOUNT);
        BisqEasyContract contract = BisqEasyTradeTestData.contract(offer, takerIdentity.getNetworkId(),
                Optional.empty());
        RecordingTrade trade = new RecordingTrade(contract, takerIdentity,
                new RecordingParty(takerIdentity.getNetworkId(), "taker", reads),
                new RecordingParty(makerIdentity.getNetworkId(), "maker", reads),
                reads);

        trade.getBuilder(false);

        assertThat(reads).containsExactly("queue", "types", "state", "taker", "maker");
    }

    // The write copies the queue in its iteration order, so an unchanged trade with several queued messages is written
    // with the same bytes each time, and a restored trade writes the bytes which it was read from
    @Test
    void anUnchangedTradeWithQueuedMessagesIsWrittenWithTheSameBytes() throws Exception {
        Identity makerIdentity = BisqEasyTradeTestData.identity("maker");
        Identity takerIdentity = BisqEasyTradeTestData.identity("taker");
        NetworkId makerNetworkId = makerIdentity.getNetworkId();
        NetworkId takerNetworkId = takerIdentity.getNetworkId();
        BisqEasyOffer offer = BisqEasyTradeTestData.offer("offer-id", makerNetworkId, BisqEasyTradeTestData.QUOTE_AMOUNT);
        BisqEasyTrade trade = BisqEasyTradeTestData.buyerAsTakerTrade(
                BisqEasyTradeTestData.contract(offer, takerNetworkId, Optional.empty()), takerIdentity);
        String tradeId = trade.getId();
        BisqEasyTrade stored = BisqEasyTrade.fromProto(trade.toProto(false).toBuilder()
                .setState(BisqEasyTradeState.TAKER_SENT_TAKE_OFFER_REQUEST.name())
                .addProcessedEventTypes("b.Processed")
                .addProcessedEventTypes("a.Processed")
                .addQueuedTradeMessages(new BisqEasyConfirmFiatReceiptMessage("message-1", tradeId,
                        BisqEasyProtocol.VERSION, makerNetworkId, takerNetworkId).toValueProto(false))
                .addQueuedTradeMessages(new BisqEasyConfirmFiatSentMessage("message-2", tradeId,
                        BisqEasyProtocol.VERSION, takerNetworkId, makerNetworkId).toValueProto(false))
                .build());
        assertThat(stored.getEventQueue()).hasSize(2);

        byte[] first = stored.toProto(false).toByteArray();
        byte[] second = stored.toProto(false).toByteArray();
        byte[] afterRestore = BisqEasyTrade.fromProto(stored.toProto(false)).toProto(false).toByteArray();

        assertThat(second).isEqualTo(first);
        assertThat(afterRestore).hasSize(first.length);
        assertThat(BisqEasyTrade.fromProto(bisq.trade.protobuf.Trade.parseFrom(afterRestore)).getEventQueue())
                .isEqualTo(stored.getEventQueue());
        assertThat(stored.toProto(false).getProcessedEventTypesList()).containsExactly("a.Processed", "b.Processed");
    }

    @Test
    void anUnchangedMuSigTradeIsWrittenWithTheSameBytes() throws UnresolvableProtobufException {
        MuSigTrade trade = MuSigTestTrades.createTrade(100_000, 0.25, Direction.BUY, true);

        byte[] first = trade.toProto(false).toByteArray();

        assertThat(trade.toProto(false).toByteArray()).isEqualTo(first);
        assertThat(MuSigTrade.fromProto(trade.toProto(false)).toProto(false).toByteArray()).isEqualTo(first);
    }

    private static final class RecordingTrade extends Trade<BisqEasyOffer, BisqEasyContract, BisqEasyTradeParty> {
        private final List<String> reads;

        private RecordingTrade(BisqEasyContract contract,
                               Identity myIdentity,
                               BisqEasyTradeParty taker,
                               BisqEasyTradeParty maker,
                               List<String> reads) {
            super(contract, BisqEasyTradeState.INIT, "trade-id", TradeRole.BUYER_AS_TAKER, myIdentity, taker, maker,
                    TradeLifecycleState.ACTIVE, Set.of(), Set.of());
            this.reads = reads;
        }

        @Override
        public Set<Event> getEventQueue() {
            reads.add("queue");
            return super.getEventQueue();
        }

        @Override
        public Set<String> getProcessedEventTypes() {
            reads.add("types");
            return super.getProcessedEventTypes();
        }

        @Override
        public State getState() {
            reads.add("state");
            return super.getState();
        }

        @Override
        public bisq.trade.protobuf.Trade.Builder getBuilder(boolean serializeForHash) {
            return getTradeBuilder(serializeForHash);
        }
    }

    private static final class RecordingParty extends BisqEasyTradeParty {
        private final String name;
        private final List<String> reads;

        private RecordingParty(NetworkId networkId, String name, List<String> reads) {
            super(networkId);
            this.name = name;
            this.reads = reads;
        }

        @Override
        public bisq.trade.protobuf.TradeParty toProto(boolean serializeForHash) {
            reads.add(name);
            return super.toProto(serializeForHash);
        }
    }
}

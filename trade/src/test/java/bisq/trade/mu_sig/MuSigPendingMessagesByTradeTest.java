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

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class MuSigPendingMessagesByTradeTest {
    // Equal by value, as the buffered message classes are
    private record Message(String id) {
    }

    // A message class whose hash code fails must not fail the buffer, which compares with equals only
    private record MessageWithoutHashCode(String id) {
        @Override
        public int hashCode() {
            throw new UnsupportedOperationException("no hash code");
        }
    }

    @Test
    void overThePerTradeBoundTheOldestMessageOfTheTradeIsDropped() {
        MuSigPendingMessagesByTrade<Message> buffer = new MuSigPendingMessagesByTrade<>(2, 10);
        buffer.add("trade", new Message("1"));
        buffer.add("trade", new Message("2"));
        buffer.add("trade", new Message("3"));

        assertThat(buffer.get("trade")).containsExactly(new Message("2"), new Message("3"));
    }

    @Test
    void overTheTradeBoundTheTradeWithTheOldestFirstMessageIsDropped() {
        MuSigPendingMessagesByTrade<Message> buffer = new MuSigPendingMessagesByTrade<>(5, 2);
        buffer.add("first", new Message("1"));
        buffer.add("second", new Message("2"));
        buffer.add("first", new Message("3"));
        buffer.add("third", new Message("4"));

        assertThat(buffer.get("first")).isEmpty();
        assertThat(buffer.get("second")).containsExactly(new Message("2"));
        assertThat(buffer.get("third")).containsExactly(new Message("4"));
    }

    // A replayed equal copy would otherwise fill the per-trade bound and push the real messages out
    @Test
    void anEqualMessageIsKeptOnceAtItsFirstPosition() {
        MuSigPendingMessagesByTrade<Message> buffer = new MuSigPendingMessagesByTrade<>(2, 10);
        buffer.add("trade", new Message("1"));
        buffer.add("trade", new Message("2"));
        buffer.add("trade", new Message("1"));
        buffer.add("trade", new Message("1"));

        assertThat(buffer.get("trade")).containsExactly(new Message("1"), new Message("2"));
    }

    @Test
    void removingTheLastMessageOfATradeRemovesTheTrade() {
        MuSigPendingMessagesByTrade<Message> buffer = new MuSigPendingMessagesByTrade<>(5, 1);
        buffer.add("trade", new Message("1"));
        buffer.remove("trade", new Message("1"));
        // The trade no longer counts against the trade bound
        buffer.add("other", new Message("2"));
        buffer.add("other", new Message("3"));

        assertThat(buffer.get("trade")).isEmpty();
        assertThat(buffer.get("other")).containsExactly(new Message("2"), new Message("3"));
    }

    @Test
    void removeTradeReturnsTheMessagesInArrivalOrderAndEmptiesTheTrade() {
        MuSigPendingMessagesByTrade<Message> buffer = new MuSigPendingMessagesByTrade<>(5, 10);
        buffer.add("trade", new Message("2"));
        buffer.add("trade", new Message("1"));

        assertThat(buffer.removeTrade("trade")).containsExactly(new Message("2"), new Message("1"));
        assertThat(buffer.removeTrade("trade")).isEmpty();
        assertThat(buffer.get("trade")).isEmpty();
    }

    @Test
    void noHashCodeOfAMessageIsComputed() {
        MuSigPendingMessagesByTrade<MessageWithoutHashCode> buffer = new MuSigPendingMessagesByTrade<>(5, 10);
        buffer.add("trade", new MessageWithoutHashCode("1"));
        buffer.add("trade", new MessageWithoutHashCode("1"));
        buffer.remove("trade", new MessageWithoutHashCode("1"));

        assertThat(buffer.get("trade")).isEmpty();
    }
}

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

import bisq.common.util.StringUtils;
import lombok.extern.slf4j.Slf4j;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Messages which a trade cannot take yet, by trade ID, in arrival order. A sender can choose made-up trade IDs, so the
 * number of messages of a trade and the number of trades are bounded. Over a bound the oldest message of the trade, or
 * the trade whose first message is the oldest, is dropped. Messages carry private data of the traders, so the log
 * names only the type of a message and its sanitized trade ID. The messages of a trade are a list compared with equals
 * only, so that no hash code of a message of another user is computed (startup-replay.md, "No hash codes"); a trade
 * holds at most maxMessagesPerTrade of them.
 */
@Slf4j
final class MuSigPendingMessagesByTrade<M> {
    private final int maxMessagesPerTrade;
    private final int maxTrades;
    // Insertion order is the arrival order. All access is guarded by the monitor of this object.
    private final Map<String, List<M>> messagesByTradeId = new LinkedHashMap<>();

    MuSigPendingMessagesByTrade(int maxMessagesPerTrade, int maxTrades) {
        this.maxMessagesPerTrade = maxMessagesPerTrade;
        this.maxTrades = maxTrades;
    }

    /**
     * Keeps the message. A message which is pending already changes neither the number nor the order of the messages.
     */
    synchronized void add(String tradeId, M message) {
        if (!messagesByTradeId.containsKey(tradeId) && messagesByTradeId.size() >= maxTrades) {
            Iterator<Map.Entry<String, List<M>>> oldestTrade = messagesByTradeId.entrySet().iterator();
            String droppedTradeId = oldestTrade.next().getKey();
            oldestTrade.remove();
            log.warn("Dropping the pending messages of trade {}: messages of {} trades are pending.",
                    StringUtils.sanitizeForLog(droppedTradeId), maxTrades);
        }
        List<M> messages = messagesByTradeId.computeIfAbsent(tradeId, key -> new ArrayList<>());
        if (messages.contains(message)) {
            return;
        }
        if (messages.size() >= maxMessagesPerTrade) {
            M dropped = messages.remove(0);
            log.warn("Dropping the oldest pending message {} of trade {}: {} messages are pending.",
                    dropped.getClass().getSimpleName(), StringUtils.sanitizeForLog(tradeId), maxMessagesPerTrade);
        }
        messages.add(message);
    }

    synchronized void remove(String tradeId, M message) {
        List<M> messages = messagesByTradeId.get(tradeId);
        if (messages != null) {
            messages.remove(message);
            if (messages.isEmpty()) {
                messagesByTradeId.remove(tradeId);
            }
        }
    }

    /**
     * Removes the messages of the trade and returns them in arrival order, so that two callers never get the same one.
     */
    synchronized List<M> removeTrade(String tradeId) {
        List<M> messages = messagesByTradeId.remove(tradeId);
        return messages == null ? List.of() : List.copyOf(messages);
    }

    /**
     * A copy of the messages of the trade in arrival order.
     */
    synchronized List<M> get(String tradeId) {
        return new ArrayList<>(messagesByTradeId.getOrDefault(tradeId, List.of()));
    }

    synchronized void clear() {
        messagesByTradeId.clear();
    }
}

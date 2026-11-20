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

import bisq.trade.mu_sig.messages.network.MuSigCustomPayoutPsbtMessage;
import bisq.trade.mu_sig.messages.network.MuSigMediationResultRejectionMessage;
import bisq.trade.mu_sig.messages.network.MuSigTradeMessage;
import lombok.extern.slf4j.Slf4j;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

@Slf4j
final class MuSigMediationCustomPayoutService {
    private final Map<String, CopyOnWriteArrayList<MuSigTradeMessage>> pendingMessagesByTradeId =
            new ConcurrentHashMap<>();

    boolean canSignCustomPayout(MuSigTrade trade) {
        return MuSigCustomPayoutEligibility.canSign(trade);
    }

    boolean canFinalizeCustomPayout(MuSigTrade trade) {
        return MuSigCustomPayoutEligibility.canFinalize(trade);
    }

    boolean hasRequiredMessageContext(MuSigTrade trade) {
        MuSigTradeDispute tradeDispute = trade.getTradeDispute();
        return trade.getProtocolVersion() != null &&
                tradeDispute.getMuSigMediationResult().isPresent() &&
                tradeDispute.getMediationResultSignature().isPresent();
    }

    // Must be called while holding the trade's protocol monitor.
    List<MuSigTradeMessage> getPendingMessagesInReplayOrder(String tradeId) {
        List<MuSigTradeMessage> messages = pendingMessagesByTradeId.get(tradeId);
        if (messages == null) {
            return List.of();
        }

        // A buffered rejection wins over a buffered PSBT, while arrival order is preserved
        // between messages of the same type.
        List<MuSigTradeMessage> orderedMessages = new ArrayList<>(messages.size());
        messages.stream()
                .filter(MuSigMediationResultRejectionMessage.class::isInstance)
                .forEach(orderedMessages::add);
        messages.stream()
                .filter(MuSigCustomPayoutPsbtMessage.class::isInstance)
                .forEach(orderedMessages::add);
        return List.copyOf(orderedMessages);
    }

    void clear() {
        pendingMessagesByTradeId.clear();
    }

    void clearTrade(String tradeId) {
        pendingMessagesByTradeId.remove(tradeId);
    }

    // Before protocol registration, the caller holds pendingMessagesLock; afterwards it holds
    // the trade's protocol monitor. Registration coordinates the handoff between those locks.
    void addPendingMessage(MuSigTradeMessage message) {
        pendingMessagesByTradeId
                .computeIfAbsent(message.getTradeId(), ignored -> new CopyOnWriteArrayList<>())
                .addIfAbsent(message);
    }

    // Must be called while holding the trade's protocol monitor.
    void removePendingMessage(MuSigTradeMessage message) {
        pendingMessagesByTradeId.computeIfPresent(message.getTradeId(), (tradeId, messages) -> {
            messages.remove(message);
            return messages.isEmpty() ? null : messages;
        });
    }


}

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

package bisq.support.dispute.mu_sig;

import bisq.chat.mu_sig.open_trades.MuSigOpenTradeChannel;
import bisq.chat.mu_sig.open_trades.MuSigOpenTradeMessage;
import bisq.common.util.StringUtils;
import bisq.contract.mu_sig.MuSigContract;
import lombok.extern.slf4j.Slf4j;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * The lines of a MuSig trade chat which a trader sends to a dispute agent and which the agent takes into its channel
 * (rule 12 of docs/specifications/support/mu-sig-dispute-agents.md): lines of the trade and its channel, written and
 * signed by one of the two traders of the contract. Each request, and each copy of the peer, comes from an interested
 * party, so only the signature tells the lines of a trader from lines added in the trader's name.
 */
@Slf4j
public final class MuSigDisputeChatMessages {
    private MuSigDisputeChatMessages() {
    }

    public static List<MuSigOpenTradeMessage> selectLinesOfTheTraders(Collection<MuSigOpenTradeMessage> messages,
                                                                      String tradeId,
                                                                      MuSigContract contract) {
        String channelId = MuSigOpenTradeChannel.createId(tradeId);
        Set<String> traderIds = Set.copyOf(List.of(contract.getMaker().getNetworkId().getId(),
                contract.getTaker().getNetworkId().getId()));
        List<MuSigOpenTradeMessage> lines = messages.stream()
                .filter(message -> isLineOfATrader(message, tradeId, channelId, traderIds))
                .collect(Collectors.toCollection(ArrayList::new));
        if (lines.size() != messages.size()) {
            log.info("Skipped {} of {} chat messages of trade {} which are no signed line of a trader",
                    messages.size() - lines.size(), messages.size(), StringUtils.sanitizeForLog(tradeId));
        }
        return lines;
    }

    private static boolean isLineOfATrader(MuSigOpenTradeMessage message,
                                           String tradeId,
                                           String channelId,
                                           Set<String> traderIds) {
        if (!message.getTradeId().equals(tradeId) || !message.getChannelId().equals(channelId)) {
            log.warn("Skipping chat message {} of trade {}: it belongs to another trade or channel",
                    StringUtils.sanitizeForLog(message.getId()), StringUtils.sanitizeForLog(tradeId));
            return false;
        }
        if (!traderIds.contains(message.getSenderUserProfile().getId())) {
            // A dispute agent's lines and the notes which a node adds in an agent's name
            log.debug("Skipping chat message {} of trade {}: its sender is no trader",
                    StringUtils.sanitizeForLog(message.getId()), StringUtils.sanitizeForLog(tradeId));
            return false;
        }
        if (!message.hasValidSenderSignature()) {
            log.warn("Skipping chat message {} of trade {}: it has no valid signature of its sender {}",
                    StringUtils.sanitizeForLog(message.getId()), StringUtils.sanitizeForLog(tradeId),
                    StringUtils.sanitizeForLog(message.getSenderUserProfile().getId()));
            return false;
        }
        return true;
    }
}

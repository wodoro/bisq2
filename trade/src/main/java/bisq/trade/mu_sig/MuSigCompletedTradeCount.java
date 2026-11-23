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
 * FITNESS FOR A PARTICULAR PURPOSE. See the GNU Affero General Public License
 * for more details.
 *
 * You should have received a copy of the GNU Affero General Public License
 * along with Bisq. If not, see <http://www.gnu.org/licenses/>.
 */

package bisq.trade.mu_sig;

import bisq.trade.mu_sig.protocol.MuSigTradeState;

import java.util.Collection;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.Set;

/**
 * The number of MuSig trades which this node completed with one peer, from the open and the closed trades
 * (closed-trades.md, "Completed trades with a peer"). It shows familiarity with a profile on this node, not trust.
 */
public final class MuSigCompletedTradeCount {
    // The completed states of closed-trades.md rule 7. Not MuSigTrade.isCompleted, which also counts the closures of
    // the Warning path: a peer who took the user's funds with a Claim Tx must not look like a good counterparty
    private static final Set<MuSigTradeState> COUNTED_STATES = EnumSet.of(
            MuSigTradeState.BUYER_CLOSED_TRADE,
            MuSigTradeState.SELLER_CLOSED_TRADE,
            MuSigTradeState.BUYER_FORCE_CLOSED_TRADE,
            MuSigTradeState.SELLER_FORCE_CLOSED_TRADE,
            MuSigTradeState.CUSTOM_PAYOUT_CLOSED_TRADE);

    private MuSigCompletedTradeCount() {
    }

    static boolean isCounted(MuSigTradeState state) {
        return COUNTED_STATES.contains(state);
    }

    /**
     * Each trade counts once: a store written between the two steps of a close holds a trade as open and as closed
     * (MuSigTradeStore), and the closed record wins.
     */
    public static int count(Collection<MuSigTrade> openTrades,
                            Collection<MuSigClosedTrade> closedTrades,
                            String peerUserProfileId) {
        Set<String> countedTradeIds = new HashSet<>();
        Set<String> closedTradeIds = new HashSet<>();
        for (MuSigClosedTrade closedTrade : closedTrades) {
            closedTradeIds.add(closedTrade.getTradeId());
            if (closedTrade.getPeerUserProfile().getId().equals(peerUserProfileId)
                    && isCounted(closedTrade.getTradeState())) {
                countedTradeIds.add(closedTrade.getTradeId());
            }
        }
        for (MuSigTrade openTrade : openTrades) {
            if (!closedTradeIds.contains(openTrade.getId())
                    && openTrade.getPeer().getNetworkId().getId().equals(peerUserProfileId)
                    && isCounted(openTrade.getClosureState())) {
                countedTradeIds.add(openTrade.getId());
            }
        }
        return countedTradeIds.size();
    }
}

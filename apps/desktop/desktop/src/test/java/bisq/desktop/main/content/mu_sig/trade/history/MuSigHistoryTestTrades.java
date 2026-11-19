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

package bisq.desktop.main.content.mu_sig.trade.history;

import bisq.desktop.main.content.mu_sig.MuSigDesktopTestTrades;
import bisq.network.identity.NetworkId;
import bisq.security.pow.ProofOfWork;
import bisq.trade.mu_sig.MuSigClosedTrade;
import bisq.trade.mu_sig.MuSigTrade;
import bisq.trade.mu_sig.protocol.MuSigTradeState;
import bisq.user.profile.UserProfile;

import java.util.Optional;

import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.spy;

// The closed trade of MuSigDesktopTestTrades.takersTrade in a given state
final class MuSigHistoryTestTrades {
    static final long TAKE_OFFER_DATE = MuSigDesktopTestTrades.TAKE_OFFER_DATE;

    private MuSigHistoryTestTrades() {
    }

    static MuSigClosedTrade closedTrade(String offerId, MuSigTradeState state, Optional<Long> completedDate,
                                        String peerNickname) {
        MuSigTrade trade = MuSigDesktopTestTrades.takersTrade(offerId);
        completedDate.ifPresent(trade::setTradeCompletedDate);
        // The trade's state machine is driven by the protocol only; the history reads the state
        MuSigTrade closedTrade = spy(trade);
        doReturn(state).when(closedTrade).getTradeState();
        return new MuSigClosedTrade(closedTrade,
                userProfile(trade.getMyself().getNetworkId(), "me"),
                userProfile(trade.getPeer().getNetworkId(), peerNickname));
    }

    private static UserProfile userProfile(NetworkId networkId, String nickname) {
        ProofOfWork proofOfWork = new ProofOfWork(networkId.getPubKey().getHash(), 0, null, 1.0, new byte[72], 0);
        // The user name of a profile comes from the application's UserProfileService, which a unit test has not
        UserProfile userProfile = spy(new UserProfile(1, nickname, proofOfWork, 0, networkId, "", "", "1.0.0"));
        doReturn(nickname).when(userProfile).getUserName();
        return userProfile;
    }
}

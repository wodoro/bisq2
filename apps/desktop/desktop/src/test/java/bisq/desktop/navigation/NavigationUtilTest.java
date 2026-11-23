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

package bisq.desktop.navigation;

import bisq.chat.ChatChannelDomain;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

// The left navigation finds the button of a chat notification and counts its badge through these two mappings
class NavigationUtilTest {
    @Test
    void aMuSigTradeChatNotificationBelongsToTheMuSigButton() {
        assertThat(NavigationUtil.fromChatChannelDomain(ChatChannelDomain.MU_SIG_OPEN_TRADES))
                .contains(NavigationTarget.MU_SIG);
    }

    @Test
    void theMuSigButtonAndItsOpenTradesTabCountTheMuSigTradeChat() {
        assertThat(NavigationUtil.fromNavigationTarget(NavigationTarget.MU_SIG))
                .containsExactly(ChatChannelDomain.MU_SIG_OPEN_TRADES);
        assertThat(NavigationUtil.fromNavigationTarget(NavigationTarget.MU_SIG_OPEN_TRADES))
                .containsExactly(ChatChannelDomain.MU_SIG_OPEN_TRADES);
    }

    @Test
    void theBisqEasyMappingsAreUnchanged() {
        assertThat(NavigationUtil.fromChatChannelDomain(ChatChannelDomain.BISQ_EASY_OPEN_TRADES))
                .contains(NavigationTarget.BISQ_EASY);
        assertThat(NavigationUtil.fromChatChannelDomain(ChatChannelDomain.BISQ_EASY_OFFERBOOK))
                .contains(NavigationTarget.BISQ_EASY);
        assertThat(NavigationUtil.fromNavigationTarget(NavigationTarget.BISQ_EASY))
                .containsExactlyInAnyOrder(ChatChannelDomain.BISQ_EASY_OFFERBOOK, ChatChannelDomain.BISQ_EASY_OPEN_TRADES);
        assertThat(NavigationUtil.fromNavigationTarget(NavigationTarget.MU_SIG_OFFERBOOK)).isEmpty();
    }
}

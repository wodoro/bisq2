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

package bisq.trade.protocol.handler;

import bisq.network.NetworkService;
import bisq.network.SendMessageResult;
import bisq.network.identity.NetworkId;
import bisq.trade.ServiceProvider;
import bisq.trade.Trade;
import bisq.trade.protocol.messages.TradeMessage;
import bisq.user.banned.BannedUserService;
import bisq.user.banned.UserProfileBannedException;
import org.junit.jupiter.api.Test;

import java.util.concurrent.CompletableFuture;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * A trade message from or to a banned profile is refused before the confidential send, so the network keeps no copy
 * of it to send again later. A step which committed before the send moves only the own trade
 * (trade-restrictions.md, known limitation "A confirmation under a ban moves only the own trade").
 */
class TradeMessageSenderTest {
    private final ServiceProvider serviceProvider = mock(ServiceProvider.class, RETURNS_DEEP_STUBS);
    private final BannedUserService bannedUserService = mock(BannedUserService.class);
    private final NetworkService networkService = mock(NetworkService.class);
    private final Trade<?, ?, ?> trade = mock(Trade.class, RETURNS_DEEP_STUBS);
    private final TradeMessage message = mock(TradeMessage.class);
    private final NetworkId sender = mock(NetworkId.class);
    private final NetworkId peer = mock(NetworkId.class);
    private final TradeMessageSender<Trade<?, ?, ?>> tradeMessageSender = new TradeMessageSender<>() {
    };

    TradeMessageSenderTest() {
        when(serviceProvider.getUserService().getBannedUserService()).thenReturn(bannedUserService);
        when(serviceProvider.getNetworkService()).thenReturn(networkService);
        when(message.getSender()).thenReturn(sender);
        when(trade.getPeer().getNetworkId()).thenReturn(peer);
        when(sender.getId()).thenReturn("sender-id");
        when(peer.getId()).thenReturn("peer-id");
    }

    @Test
    void aMessageToABannedPeerIsRefusedBeforeTheConfidentialSend() {
        when(bannedUserService.isUserProfileBanned(peer)).thenReturn(true);

        CompletableFuture<SendMessageResult> result = tradeMessageSender.sendMessage(message, serviceProvider, trade);

        assertRefusedWithoutSend(result);
    }

    @Test
    void aMessageOfABannedSenderIsRefusedBeforeTheConfidentialSend() {
        when(bannedUserService.isUserProfileBanned(sender)).thenReturn(true);

        CompletableFuture<SendMessageResult> result = tradeMessageSender.sendMessage(message, serviceProvider, trade);

        assertRefusedWithoutSend(result);
    }

    private void assertRefusedWithoutSend(CompletableFuture<SendMessageResult> result) {
        assertThat(result).isCompletedExceptionally();
        assertThat(result.handle((value, throwable) -> throwable).join())
                .isInstanceOf(UserProfileBannedException.class);
        verify(networkService, never()).confidentialSend(any(), any(), any());
    }
}

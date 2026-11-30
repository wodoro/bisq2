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

package bisq.chat.priv;

import bisq.chat.ChatChannel;
import bisq.chat.ChatChannelDomain;
import bisq.chat.ChatChannelSelectionService;
import bisq.chat.ChatMessage;
import bisq.chat.bisq_easy.open_trades.BisqEasyOpenTradeChannelService;
import bisq.chat.mu_sig.open_trades.MuSigOpenTradeChannelService;
import bisq.chat.notifications.ChatNotificationService;
import bisq.chat.two_party.TwoPartyPrivateChatChannel;
import bisq.chat.two_party.TwoPartyPrivateChatChannelService;
import bisq.common.observable.Observable;
import bisq.common.observable.collection.ObservableSet;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * The selection is shared with the desktop's Discussion page. The desktop only ever leaves the channel
 * it is showing, so it never saw the difference; the API leaves any channel by id, and moving the
 * selection for a background one would switch or clear what the desktop displays.
 */
class LeavePrivateChatManagerTest {
    private TwoPartyPrivateChatChannelService channelService;
    private ChatChannelSelectionService selectionService;
    private ChatNotificationService chatNotificationService;
    private final Observable<ChatChannel<? extends ChatMessage>> selectedChannel = new Observable<>();
    private TwoPartyPrivateChatChannel leaving;
    private TwoPartyPrivateChatChannel remaining;
    private LeavePrivateChatManager manager;

    @BeforeEach
    void setUp() {
        leaving = channel("discussion.a-b");
        remaining = channel("discussion.a-c");

        channelService = mock(TwoPartyPrivateChatChannelService.class);
        when(channelService.findChannel("discussion.a-b")).thenReturn(Optional.of(leaving));
        // What is left after the leave, which is what a successor is picked from.
        when(channelService.getChannels()).thenReturn(new ObservableSet<>(Set.of(remaining)));

        selectionService = mock(ChatChannelSelectionService.class);
        when(selectionService.getSelectedChannel()).thenReturn(selectedChannel);
        chatNotificationService = mock(ChatNotificationService.class);

        manager = new LeavePrivateChatManager(mock(BisqEasyOpenTradeChannelService.class),
                mock(MuSigOpenTradeChannelService.class),
                Map.of(ChatChannelDomain.DISCUSSION, channelService),
                Map.of(ChatChannelDomain.DISCUSSION, selectionService),
                chatNotificationService);
    }

    @Test
    void leavingTheSelectedChannelMovesTheSelectionToTheNextOne() {
        // The persisted selection is a different instance under the same id, so the comparison is by id.
        selectedChannel.set(channel("discussion.a-b"));

        manager.leaveChannel(leaving);

        verify(selectionService).selectChannel(remaining);
    }

    @Test
    void leavingABackgroundChannelLeavesTheSelectionAlone() {
        selectedChannel.set(remaining);

        manager.leaveChannel(leaving);

        verify(selectionService, never()).selectChannel(any());
        verify(channelService).leaveChannel("discussion.a-b");
        verify(chatNotificationService).consume(leaving);
    }

    @Test
    void leavingWithNothingSelectedSelectsNothing() {
        manager.leaveChannel(leaving);

        verify(selectionService, never()).selectChannel(any());
        verify(channelService).leaveChannel("discussion.a-b");
    }

    // The toString of a channel prints its chat messages, and a trade chat can carry payment account data
    // (secrets-in-logs.md rule 8), so a channel which is not found is logged by its ID and domain only
    @Test
    void aChannelWhichIsNotFoundIsLoggedWithoutItsChatMessages() {
        TwoPartyPrivateChatChannel unknown = channel("discussion.a-x");
        when(unknown.toString()).thenReturn("chatMessages=[IBAN DE00 SENTINEL]");
        when(channelService.findChannel("discussion.a-x")).thenReturn(Optional.empty());
        Logger logger = (Logger) LoggerFactory.getLogger(LeavePrivateChatManager.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        try {
            manager.leaveChannel(unknown);
        } finally {
            logger.detachAppender(appender);
            appender.stop();
        }

        verify(channelService, never()).leaveChannel(any(String.class));
        assertThat(appender.list).hasSize(1);
        assertThat(appender.list.get(0).getFormattedMessage())
                .contains("discussion.a-x")
                .contains("DISCUSSION")
                .doesNotContain("SENTINEL");
    }

    private static TwoPartyPrivateChatChannel channel(String id) {
        TwoPartyPrivateChatChannel channel = mock(TwoPartyPrivateChatChannel.class, RETURNS_DEEP_STUBS);
        when(channel.getId()).thenReturn(id);
        when(channel.getChatChannelDomain()).thenReturn(ChatChannelDomain.DISCUSSION);
        return channel;
    }
}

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
package bisq.chat;

import bisq.network.NetworkService;
import bisq.notifications.NotificationService;
import bisq.persistence.PersistenceService;
import bisq.settings.SettingsService;
import bisq.user.UserService;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

// The text of a channel can print its chat messages, so the error of an unknown channel type names its ID and its type
class ChatServiceUnknownChannelTest {
    private static final String PRIVATE_TEXT = "private-sentinel-text";

    @Test
    void anUnknownChannelTypeIsNamedByItsIdAndItsTypeOnly() {
        ChatService chatService = new ChatService(mock(PersistenceService.class, RETURNS_DEEP_STUBS),
                mock(NetworkService.class, RETURNS_DEEP_STUBS),
                mock(UserService.class, RETURNS_DEEP_STUBS),
                mock(SettingsService.class, RETURNS_DEEP_STUBS),
                mock(NotificationService.class, RETURNS_DEEP_STUBS));
        ChatChannel<?> unknown = mock(ChatChannel.class);
        when(unknown.getId()).thenReturn("unknown-channel-id");
        when(unknown.toString()).thenReturn("UnknownChannel{chatMessages=[" + PRIVATE_TEXT + "]}");

        assertThatThrownBy(() -> chatService.findChatChannelService(unknown))
                .hasMessageContaining("unknown-channel-id")
                .hasMessageContaining(unknown.getClass().getSimpleName())
                .hasMessageNotContaining(PRIVATE_TEXT);
    }
}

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

package bisq.chat.notifications;

import bisq.chat.ChatChannelDomain;
import bisq.chat.ChatMessageType;
import bisq.chat.ChatService;
import bisq.chat.two_party.TwoPartyPrivateChatChannel;
import bisq.chat.two_party.TwoPartyPrivateChatChannelService;
import bisq.chat.two_party.TwoPartyPrivateChatMessage;
import bisq.common.observable.collection.ObservableSet;
import bisq.i18n.Res;
import bisq.network.NetworkService;
import bisq.network.identity.NetworkId;
import bisq.notifications.NotificationService;
import bisq.persistence.Persistence;
import bisq.persistence.PersistenceService;
import bisq.settings.SettingsService;
import bisq.user.identity.UserIdentity;
import bisq.user.identity.UserIdentityService;
import bisq.user.profile.UserProfile;
import bisq.user.profile.UserProfileService;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.HashSet;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Rules of docs/specifications/chat/notifications.md which hold for every chat domain, checked on the two-party chat.
 * The channel and the message are real, the services around them are mocks.
 */
class ChatNotificationServiceTwoPartyChatTest {
    private static final String MY_PROFILE_ID = "1111111111111111111111111111111111111111";
    private static final String PEER_PROFILE_ID = "2222222222222222222222222222222222222222";

    // The text of the line is chosen by its sender, the notification shows the fixed text and the local name of the peer
    @ParameterizedTest
    @ValueSource(strings = {"chat.privateChannel.message.leave\u001ePeer",
            "chat.privateChannel.message.leave\u001eModerator",
            "authorizedRole.mediator.message.mediationCaseClosed"})
    void aLeaveLineOfThePeerNamesThePeer(String text) {
        Res.setAndApplyLanguageTag("en");
        PersistenceService persistenceService = mock(PersistenceService.class);
        @SuppressWarnings("unchecked")
        Persistence<ChatNotificationsStore> persistence = mock(Persistence.class);
        when(persistenceService.<ChatNotificationsStore>getOrCreatePersistence(any(), any(), any()))
                .thenReturn(persistence);
        when(persistence.persistAsync(any())).thenReturn(CompletableFuture.completedFuture(null));
        NetworkService networkService = mock(NetworkService.class);
        when(networkService.getDataService()).thenReturn(Optional.empty());
        ObservableSet<TwoPartyPrivateChatChannel> channels = new ObservableSet<>();
        TwoPartyPrivateChatChannelService channelService = mock(TwoPartyPrivateChatChannelService.class);
        when(channelService.getChannels()).thenReturn(channels);
        ChatService chatService = mock(ChatService.class, RETURNS_DEEP_STUBS);
        when(chatService.getTwoPartyPrivateChatChannelServices()).thenAnswer(invocation -> Stream.of(channelService));
        NotificationService notificationService = mock(NotificationService.class);
        UserIdentityService userIdentityService = mock(UserIdentityService.class);
        when(userIdentityService.hasUserIdentities()).thenReturn(true);
        when(userIdentityService.isUserIdentityPresent(MY_PROFILE_ID)).thenReturn(true);
        UserProfile peer = userProfile(PEER_PROFILE_ID, "Peer");
        UserProfile myUserProfile = userProfile(MY_PROFILE_ID, "Me");
        UserIdentity myUserIdentity = mock(UserIdentity.class);
        when(myUserIdentity.getId()).thenReturn(MY_PROFILE_ID);
        when(myUserIdentity.getUserProfile()).thenReturn(myUserProfile);
        UserProfileService userProfileService = mock(UserProfileService.class, RETURNS_DEEP_STUBS);
        when(userProfileService.findUserProfile(PEER_PROFILE_ID)).thenReturn(Optional.of(peer));
        ChatNotificationService chatNotificationService = new ChatNotificationService(persistenceService,
                networkService,
                chatService,
                notificationService,
                mock(SettingsService.class),
                userIdentityService,
                userProfileService);
        chatNotificationService.initialize();
        TwoPartyPrivateChatChannel channel = new TwoPartyPrivateChatChannel(peer, myUserIdentity,
                ChatChannelDomain.DISCUSSION);
        channels.add(channel);
        NetworkId myNetworkId = mock(NetworkId.class);
        when(myNetworkId.getId()).thenReturn(MY_PROFILE_ID);

        channel.addChatMessage(new TwoPartyPrivateChatMessage("leave-1",
                ChatChannelDomain.DISCUSSION,
                channel.getId(),
                peer,
                MY_PROFILE_ID,
                myNetworkId,
                text,
                Optional.empty(),
                System.currentTimeMillis() + 1,
                false,
                ChatMessageType.LEAVE,
                new HashSet<>()));

        assertThat(chatNotificationService.getNotConsumedNotifications(channel))
                .extracting(ChatNotification::getMessage)
                .containsExactly(Res.get("chat.privateChannel.message.leave", "Peer"));
        verify(notificationService).dispatchNotification(any(ChatNotification.class), eq(false));
    }

    private static UserProfile userProfile(String id, String userName) {
        UserProfile userProfile = mock(UserProfile.class);
        when(userProfile.getId()).thenReturn(id);
        when(userProfile.getUserName()).thenReturn(userName);
        return userProfile;
    }
}

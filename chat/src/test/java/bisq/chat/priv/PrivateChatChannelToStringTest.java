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

import bisq.chat.ChatChannelDomain;
import bisq.chat.bisq_easy.open_trades.BisqEasyOpenTradeChannel;
import bisq.chat.bisq_easy.open_trades.BisqEasyOpenTradeMessage;
import bisq.chat.mu_sig.open_trades.MuSigDisputeAgentType;
import bisq.chat.mu_sig.open_trades.MuSigOpenTradeChannel;
import bisq.chat.mu_sig.open_trades.MuSigOpenTradeMessage;
import bisq.chat.two_party.TwoPartyPrivateChatChannel;
import bisq.chat.two_party.TwoPartyPrivateChatMessage;
import bisq.offer.bisq_easy.BisqEasyOffer;
import bisq.user.identity.UserIdentity;
import bisq.user.profile.UserProfile;
import org.junit.jupiter.api.Named;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import java.util.Optional;
import java.util.Set;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * The text of a private chat message can carry payment account data. The text of a private chat channel leaves its
 * messages out, so that a log line which prints a channel does not print them. Every private channel type prints the
 * fields of PrivateChatChannel through callSuper; the open trade channels carry the payment account data of trades.
 */
class PrivateChatChannelToStringTest {
    private static final String PRIVATE_TEXT = "IBAN DE00 private-sentinel-text";

    @SuppressWarnings({"unchecked", "rawtypes"})
    @ParameterizedTest
    @MethodSource("privateChannels")
    void theTextOfAPrivateChannelLeavesItsMessagesOut(PrivateChatChannel channel,
                                                      Class<? extends PrivateChatMessage<?>> messageType) {
        PrivateChatMessage<?> message = mock(messageType);
        when(message.toString()).thenReturn(messageType.getSimpleName() + "{text=" + PRIVATE_TEXT + "}");
        channel.getChatMessages().add(message);

        assertThat(channel.toString()).doesNotContain(PRIVATE_TEXT).contains(channel.getId());
    }

    // Each concrete private channel type
    private static Stream<Arguments> privateChannels() {
        UserProfile peer = mock(UserProfile.class);
        when(peer.getId()).thenReturn("peer-profile-id");
        UserIdentity myUserIdentity = mock(UserIdentity.class);
        when(myUserIdentity.getId()).thenReturn("my-identity-id");
        return Stream.of(
                Arguments.of(Named.of("two party", channel()), TwoPartyPrivateChatMessage.class),
                Arguments.of(Named.of("Bisq Easy open trade", BisqEasyOpenTradeChannel.create("trade-id",
                        mock(BisqEasyOffer.class), myUserIdentity, Set.of(peer), Optional.empty(), false)),
                        BisqEasyOpenTradeMessage.class),
                Arguments.of(Named.of("MuSig open trade", MuSigOpenTradeChannel.create("trade-id", myUserIdentity,
                        Set.of(peer), Optional.empty(), Optional.empty(), MuSigDisputeAgentType.NONE)),
                        MuSigOpenTradeMessage.class));
    }

    // The messages were never part of the equality, which compares the ID
    @Test
    void theMessagesStayOutOfTheEquality() {
        TwoPartyPrivateChatChannel withMessage = channel();
        withMessage.getChatMessages().add(mock(TwoPartyPrivateChatMessage.class));

        assertThat(withMessage).isEqualTo(channel()).hasSameHashCodeAs(channel());
    }

    private static TwoPartyPrivateChatChannel channel() {
        UserProfile peer = mock(UserProfile.class);
        when(peer.getId()).thenReturn("peer-profile-id");
        UserIdentity myUserIdentity = mock(UserIdentity.class);
        when(myUserIdentity.getId()).thenReturn("my-identity-id");
        return new TwoPartyPrivateChatChannel(peer, myUserIdentity, ChatChannelDomain.DISCUSSION);
    }
}

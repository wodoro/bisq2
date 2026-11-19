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

package bisq.desktop.main.content.mu_sig.trade.pending;

import bisq.user.profile.UserProfile;
import org.junit.jupiter.api.Test;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class MuSigPendingTradeListItemTest {
    private static final UserProfile MEDIATOR = profile("mediator-id");
    private static final UserProfile PEER = profile("peer-id");

    // ChatNotification.getMediator() is empty for a MuSig channel, so a check against it never counted a message of
    // the mediator as one (BU-40)
    @Test
    void aMessageOfTheMediatorOfTheChannelIsFromTheMediator() {
        assertThat(MuSigPendingTradeListItem.isFromMediator(Optional.of(profile("mediator-id")), Optional.of(MEDIATOR)))
                .isTrue();
    }

    @Test
    void aMessageOfThePeerIsNotFromTheMediator() {
        assertThat(MuSigPendingTradeListItem.isFromMediator(Optional.of(PEER), Optional.of(MEDIATOR))).isFalse();
    }

    @Test
    void noMessageIsFromTheMediatorBeforeAMediatorIsKnown() {
        assertThat(MuSigPendingTradeListItem.isFromMediator(Optional.of(PEER), Optional.empty())).isFalse();
        assertThat(MuSigPendingTradeListItem.isFromMediator(Optional.empty(), Optional.empty())).isFalse();
    }

    private static UserProfile profile(String id) {
        UserProfile userProfile = mock(UserProfile.class);
        when(userProfile.getId()).thenReturn(id);
        return userProfile;
    }
}

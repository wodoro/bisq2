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

package bisq.user;

import bisq.bonded_roles.BondedRolesService;
import bisq.identity.IdentityService;
import bisq.network.NetworkService;
import bisq.network.identity.NetworkId;
import bisq.network.p2p.services.confidential.resend.ResendMessageService;
import bisq.persistence.PersistenceService;
import bisq.security.SecurityService;
import bisq.user.banned.BannedUserProfileData;
import bisq.user.profile.UserProfile;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.Optional;
import java.util.function.Predicate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

// The resend of the network layer reads the bans of the moderators, which only the user layer knows
class UserServiceResendBanCheckTest {
    @Test
    void theResendServiceReadsTheBannedProfiles() {
        ResendMessageService resendMessageService = mock(ResendMessageService.class);
        NetworkService networkService = mock(NetworkService.class, RETURNS_DEEP_STUBS);
        when(networkService.getResendMessageService()).thenReturn(Optional.of(resendMessageService));

        UserService userService = new UserService(mock(PersistenceService.class, RETURNS_DEEP_STUBS),
                mock(SecurityService.class, RETURNS_DEEP_STUBS),
                mock(IdentityService.class, RETURNS_DEEP_STUBS),
                networkService,
                mock(BondedRolesService.class, RETURNS_DEEP_STUBS),
                new UserService.Config(true));

        @SuppressWarnings("unchecked")
        ArgumentCaptor<Predicate<NetworkId>> banCheck = ArgumentCaptor.forClass(Predicate.class);
        verify(resendMessageService).setBanCheck(banCheck.capture());
        NetworkId networkId = mock(NetworkId.class);
        when(networkId.getId()).thenReturn("banned-profile-id");
        assertThat(banCheck.getValue().test(networkId)).isFalse();

        UserProfile userProfile = mock(UserProfile.class);
        when(userProfile.getId()).thenReturn("banned-profile-id");
        userService.getBannedUserService().getBannedUserProfileDataSet()
                .add(new BannedUserProfileData(userProfile, false));

        assertThat(banCheck.getValue().test(networkId)).isTrue();
    }
}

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

package bisq.support.moderator;

import bisq.bonded_roles.BondedRoleType;
import bisq.bonded_roles.BondedRolesService;
import bisq.bonded_roles.bonded_role.AuthorizedBondedRole;
import bisq.bonded_roles.bonded_role.AuthorizedBondedRolesService;
import bisq.network.NetworkService;
import bisq.network.identity.NetworkId;
import bisq.user.UserService;
import bisq.user.banned.BannedUserService;
import bisq.user.identity.UserIdentity;
import bisq.user.identity.UserIdentityService;
import bisq.user.profile.UserProfile;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

// The caller learns whether a report was sent to anyone, so that it can try again once a moderator is known
class ModerationRequestServiceTest {
    private final NetworkService networkService = mock(NetworkService.class);
    private final AuthorizedBondedRolesService authorizedBondedRolesService = mock(AuthorizedBondedRolesService.class);
    private final UserProfile accused = mock(UserProfile.class);
    private ModerationRequestService service;

    @BeforeEach
    void setUp() {
        UserProfile reporter = mock(UserProfile.class);
        when(reporter.getId()).thenReturn("1".repeat(40));
        UserIdentity userIdentity = mock(UserIdentity.class);
        when(userIdentity.getUserProfile()).thenReturn(reporter);
        UserIdentityService userIdentityService = mock(UserIdentityService.class);
        when(userIdentityService.getSelectedUserIdentity()).thenReturn(userIdentity);
        UserService userService = mock(UserService.class);
        when(userService.getUserIdentityService()).thenReturn(userIdentityService);
        when(userService.getBannedUserService()).thenReturn(mock(BannedUserService.class));
        BondedRolesService bondedRolesService = mock(BondedRolesService.class);
        when(bondedRolesService.getAuthorizedBondedRolesService()).thenReturn(authorizedBondedRolesService);
        service = new ModerationRequestService(networkService, userService, bondedRolesService);
    }

    @Test
    void theReportGoesToEachModeratorAndReturnsTheirNumber() {
        when(authorizedBondedRolesService.getAuthorizedBondedRoleStream()).thenAnswer(invocation -> Stream.of(
                role(BondedRoleType.MODERATOR), role(BondedRoleType.MEDIATOR), role(BondedRoleType.MODERATOR)));

        assertThat(service.reportUserProfile(accused, "report")).isEqualTo(2);

        verify(networkService, times(2)).confidentialSend(any(ReportToModeratorMessage.class), any(), any());
    }

    @Test
    void withoutAKnownModeratorNothingIsSentAndTheCountIsZero() {
        when(authorizedBondedRolesService.getAuthorizedBondedRoleStream())
                .thenAnswer(invocation -> Stream.of(role(BondedRoleType.MEDIATOR)));

        assertThat(service.reportUserProfile(accused, "report")).isZero();

        verify(networkService, never()).confidentialSend(any(), any(), any());
    }

    private static AuthorizedBondedRole role(BondedRoleType type) {
        AuthorizedBondedRole role = mock(AuthorizedBondedRole.class);
        when(role.getBondedRoleType()).thenReturn(type);
        when(role.getNetworkId()).thenReturn(mock(NetworkId.class));
        return role;
    }
}

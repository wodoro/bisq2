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

package bisq.burningman;

import bisq.bonded_roles.BondedRoleType;
import bisq.bonded_roles.bonded_role.AuthorizedBondedRolesService;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class BurningmanServiceTest {
    // bisq-musig ADR-0007 oracle trust: a list kept in the set after its key lost the authorization is not used.
    // The service reads the lists from AuthorizedBondedRolesService.getAuthorizedPublishedData, which
    // checks each stored publication's key at the call. The roles service is mocked here, so this test
    // shows the delegation, not the key check itself.
    @Test
    void currentlyAuthorizedListsAreReadFromTheRolesServiceNotFromTheSet() {
        AuthorizedBondedRolesService rolesService = mock(AuthorizedBondedRolesService.class);
        BurningmanService service = new BurningmanService(rolesService);
        AuthorizedBurningmanListByBlock revoked = new AuthorizedBurningmanListByBlock(false, 5,
                List.of(new BurningmanData("bc1p0xlxvlhemja6c4dqv22uapctqupfhlxm9h8z3k2e72q4k9hcz7vqzk5jj0", 1.0)));
        AuthorizedBurningmanListByBlock authorized = new AuthorizedBurningmanListByBlock(false, 6,
                List.of(new BurningmanData("1BvBMSEYstWetqTFn5Au4m4GFg7xJaNVN2", 1.0)));
        service.getAuthorizedBurningmanListByBlockSet().add(revoked);
        when(rolesService.getAuthorizedPublishedData(AuthorizedBurningmanListByBlock.class, BondedRoleType.ORACLE_NODE))
                .thenReturn(Stream.of(authorized));

        assertThat(service.getCurrentlyAuthorizedBurningmanLists()).containsExactly(authorized);
    }
}

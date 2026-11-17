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

package bisq.support.dispute.mu_sig;

import bisq.support.arbitration.mu_sig.NoMuSigArbitratorAvailableException;
import bisq.support.mediation.mu_sig.NoMuSigMediatorAvailableException;
import bisq.user.profile.UserProfile;
import org.junit.jupiter.api.Test;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

// INV-0008-11 (taker part): without the dev shortcuts a take without a mediator or an arbitrator is refused.
class MuSigDisputeAgentRequirementTest {
    private final Optional<UserProfile> agent = Optional.of(mock(UserProfile.class));

    @Test
    void missingMediatorIsRefusedWithoutDevShortcuts() {
        assertThatThrownBy(() -> MuSigDisputeAgentRequirement.requireMediator(Optional.empty(), false))
                .isInstanceOf(NoMuSigMediatorAvailableException.class);
    }

    @Test
    void missingArbitratorIsRefusedWithoutDevShortcuts() {
        assertThatThrownBy(() -> MuSigDisputeAgentRequirement.requireArbitrator(Optional.empty(), false))
                .isInstanceOf(NoMuSigArbitratorAvailableException.class);
    }

    @Test
    void devShortcutsAllowATakeWithoutDisputeAgents() {
        assertThatCode(() -> MuSigDisputeAgentRequirement.requireMediator(Optional.empty(), true)).doesNotThrowAnyException();
        assertThatCode(() -> MuSigDisputeAgentRequirement.requireArbitrator(Optional.empty(), true)).doesNotThrowAnyException();
    }

    @Test
    void presentAgentsAreAlwaysAccepted() {
        for (boolean devShortcutsAllowed : new boolean[]{true, false}) {
            assertThatCode(() -> MuSigDisputeAgentRequirement.requireMediator(agent, devShortcutsAllowed)).doesNotThrowAnyException();
            assertThatCode(() -> MuSigDisputeAgentRequirement.requireArbitrator(agent, devShortcutsAllowed)).doesNotThrowAnyException();
        }
    }
}

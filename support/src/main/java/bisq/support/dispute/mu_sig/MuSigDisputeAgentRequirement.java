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

import java.util.Optional;

/**
 * A MuSig trade needs a mediator and an arbitrator, else its mediation and arbitration requests have no recipient.
 * Only the dev shortcuts (dev mode with a test network daemon, bisq-musig ADR-0008 D5) allow a trade without them.
 */
public final class MuSigDisputeAgentRequirement {
    private MuSigDisputeAgentRequirement() {
    }

    public static void requireMediator(Optional<UserProfile> mediator, boolean devShortcutsAllowed)
            throws NoMuSigMediatorAvailableException {
        if (mediator.isEmpty() && !devShortcutsAllowed) {
            throw new NoMuSigMediatorAvailableException();
        }
    }

    public static void requireArbitrator(Optional<UserProfile> arbitrator, boolean devShortcutsAllowed)
            throws NoMuSigArbitratorAvailableException {
        if (arbitrator.isEmpty() && !devShortcutsAllowed) {
            throw new NoMuSigArbitratorAvailableException();
        }
    }
}

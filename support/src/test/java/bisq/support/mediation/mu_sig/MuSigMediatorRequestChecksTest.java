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

package bisq.support.mediation.mu_sig;

import bisq.contract.ContractService;
import bisq.contract.mu_sig.MuSigContract;
import bisq.security.keys.KeyGeneration;
import bisq.support.dispute.mu_sig.MuSigContractSignatures;
import bisq.user.banned.BannedUserService;
import bisq.user.profile.UserProfile;
import org.junit.jupiter.api.Test;

import java.security.KeyPair;
import java.util.List;
import java.util.Optional;

import static bisq.support.mu_sig.MuSigRequestSizeTestFixtures.createContract;
import static bisq.support.mu_sig.MuSigRequestSizeTestFixtures.createUserProfile;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

// DR-11: the acceptance chain which the mediator service runs on a request before a case exists
class MuSigMediatorRequestChecksTest {
    private final KeyPair makerKeyPair = KeyGeneration.generateDefaultEcKeyPair();
    private final KeyPair takerKeyPair = KeyGeneration.generateDefaultEcKeyPair();
    private final UserProfile maker = createUserProfile("maker", makerKeyPair);
    private final UserProfile taker = createUserProfile("taker", takerKeyPair);
    private final UserProfile mediator = createUserProfile("mediator");
    private final MuSigContract contract = createContract(maker, taker, Optional.of(mediator),
            Optional.of(createUserProfile("arbitrator")), "offer-mediation-checks");

    @Test
    void aRequestPassesOnlyWithTheContractSignaturesOfBothTraders() throws Exception {
        ContractService contractService = new ContractService(null);
        MuSigContractSignatures signatures = new MuSigContractSignatures(
                contractService.signContract(contract, makerKeyPair),
                contractService.signContract(contract, takerKeyPair));
        BannedUserService notBanned = mock(BannedUserService.class);

        assertThat(MuSigMediatorService.acceptMediationRequest(new MuSigMediationRequest("trade-mediation-checks",
                contract, taker, maker, List.of(), mediator.getNetworkId(), Optional.of(signatures)), notBanned))
                .contains(taker);
        assertThat(MuSigMediatorService.acceptMediationRequest(new MuSigMediationRequest("trade-mediation-checks",
                contract, taker, maker, List.of(), mediator.getNetworkId()), notBanned)).isEmpty();
    }
}

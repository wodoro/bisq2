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

package bisq.support.arbitration.mu_sig;

import bisq.contract.ContractService;
import bisq.contract.mu_sig.MuSigContract;
import bisq.security.keys.KeyGeneration;
import bisq.support.mediation.MediationPayoutDistributionType;
import bisq.support.mediation.MediationResultReason;
import bisq.support.mediation.mu_sig.MuSigMediationPayoutResolver;
import bisq.support.mediation.mu_sig.MuSigMediationResult;
import bisq.support.mediation.mu_sig.MuSigMediationResultService;
import bisq.user.profile.UserProfile;
import org.junit.jupiter.api.Test;

import java.security.KeyPair;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import static bisq.support.mu_sig.MuSigRequestSizeTestFixtures.createContract;
import static bisq.support.mu_sig.MuSigRequestSizeTestFixtures.createUserProfile;
import static org.assertj.core.api.Assertions.assertThat;

// DR-10, SR-30: the arbitrator takes a mediation result only from an authorized bonded mediator which is not a party
// of the trade. DR-12: and only with amounts which the mediator's close would have accepted.
class MuSigArbitratorRequestChecksTest {
    private final KeyPair mediatorKeyPair = KeyGeneration.generateDefaultEcKeyPair();
    private final UserProfile maker = createUserProfile("maker");
    private final UserProfile taker = createUserProfile("taker");
    private final UserProfile mediator = createUserProfile("mediator", mediatorKeyPair);
    private final UserProfile arbitrator = createUserProfile("arbitrator");
    private final MuSigContract contract = createContract(maker, taker, Optional.of(mediator), Optional.of(arbitrator),
            "offer-arbitration-checks");

    @Test
    void anAuthorizedMediatorWhichIsNoPartyOfTheTradeCounts() {
        assertThat(MuSigArbitratorService.hasAuthorizedMediator(contract, Set.of(mediator.getId()))).isTrue();
    }

    @Test
    void aMediatorWithoutTheRoleDoesNotCount() {
        assertThat(MuSigArbitratorService.hasAuthorizedMediator(contract, Set.of())).isFalse();
        assertThat(MuSigArbitratorService.hasAuthorizedMediator(contract, Set.of(arbitrator.getId()))).isFalse();
    }

    // A trader which holds a mediator role mediates no trade of its own, nor does the arbitrator
    @Test
    void aMediatorWhichIsATraderOrTheArbitratorDoesNotCount() {
        MuSigContract mediatedByTheMaker = createContract(maker, taker, Optional.of(maker), Optional.of(arbitrator),
                "offer-maker-mediates");
        MuSigContract mediatedByTheTaker = createContract(maker, taker, Optional.of(taker), Optional.of(arbitrator),
                "offer-taker-mediates");
        MuSigContract mediatedByTheArbitrator = createContract(maker, taker, Optional.of(arbitrator),
                Optional.of(arbitrator), "offer-arbitrator-mediates");
        Set<String> allAuthorized = Set.of(maker.getId(), taker.getId(), arbitrator.getId());

        assertThat(MuSigArbitratorService.hasAuthorizedMediator(mediatedByTheMaker, allAuthorized)).isFalse();
        assertThat(MuSigArbitratorService.hasAuthorizedMediator(mediatedByTheTaker, allAuthorized)).isFalse();
        assertThat(MuSigArbitratorService.hasAuthorizedMediator(mediatedByTheArbitrator, allAuthorized)).isFalse();
    }

    @Test
    void aContractWithoutMediatorDoesNotCount() {
        MuSigContract withoutMediator = createContract(maker, taker, Optional.empty(), Optional.of(arbitrator),
                "offer-without-mediator");

        assertThat(MuSigArbitratorService.hasAuthorizedMediator(withoutMediator, Set.of(mediator.getId()))).isFalse();
    }

    @Test
    void aSignedResultWithValidAmountsIsValid() throws Exception {
        MuSigMediationResult noPayout = result(MediationPayoutDistributionType.NO_PAYOUT, Optional.empty(),
                Optional.empty());

        assertThat(MuSigArbitratorService.isMediationResultValid(request(noPayout))).isTrue();
    }

    // The mediator signed a custom payout of more than the pot; its own close would have refused it
    @Test
    void aSignedResultWhichPaysMoreThanThePotIsRefused() throws Exception {
        long total = MuSigMediationPayoutResolver.createPayoutContext(contract).orElseThrow().totalPayoutAmount();
        MuSigMediationResult overpaying = result(MediationPayoutDistributionType.CUSTOM_PAYOUT, Optional.of(total),
                Optional.of(1L));

        assertThat(MuSigArbitratorService.isMediationResultValid(request(overpaying))).isFalse();
    }

    private MuSigMediationResult result(MediationPayoutDistributionType type,
                                        Optional<Long> buyer,
                                        Optional<Long> seller) {
        return new MuSigMediationResult(ContractService.getContractHash(contract), MediationResultReason.OTHER, type,
                buyer, seller, Optional.empty(), Optional.empty());
    }

    private MuSigArbitrationRequest request(MuSigMediationResult result) throws Exception {
        return new MuSigArbitrationRequest("trade-arbitration-checks", contract, result,
                MuSigMediationResultService.signMediationResult(result, mediatorKeyPair), maker, taker, List.of(),
                arbitrator.getNetworkId());
    }
}

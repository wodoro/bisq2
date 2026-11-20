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

import bisq.contract.ContractService;
import bisq.contract.ContractSignatureData;
import bisq.contract.mu_sig.MuSigContract;
import bisq.security.keys.KeyGeneration;
import bisq.support.arbitration.mu_sig.MuSigArbitrationRequest;
import bisq.support.mediation.MediationPayoutDistributionType;
import bisq.support.mediation.MediationResultReason;
import bisq.support.mediation.mu_sig.MuSigMediationRequest;
import bisq.support.mediation.mu_sig.MuSigMediationResult;
import bisq.user.profile.UserProfile;
import org.junit.jupiter.api.Test;

import java.security.KeyPair;
import java.util.List;
import java.util.Optional;

import static bisq.support.mu_sig.MuSigRequestSizeTestFixtures.createContract;
import static bisq.support.mu_sig.MuSigRequestSizeTestFixtures.createUserProfile;
import static org.assertj.core.api.Assertions.assertThat;

// DR-11: a dispute agent accepts a contract only with the signatures of both traders, each under the key of its
// contract party
class MuSigContractSignaturesTest {
    private final ContractService contractService = new ContractService(null);
    private final KeyPair makerKeyPair = KeyGeneration.generateDefaultEcKeyPair();
    private final KeyPair takerKeyPair = KeyGeneration.generateDefaultEcKeyPair();
    private final UserProfile maker = createUserProfile("maker", makerKeyPair);
    private final UserProfile taker = createUserProfile("taker", takerKeyPair);
    private final UserProfile mediator = createUserProfile("mediator");
    private final UserProfile arbitrator = createUserProfile("arbitrator");
    private final MuSigContract contract = createContract(maker, taker, Optional.of(mediator), Optional.of(arbitrator),
            "offer-signatures");

    @Test
    void theSignaturesOfBothTradersAreValid() throws Exception {
        assertThat(MuSigContractSignatures.areValidFor(Optional.of(signatures(contract)), contract)).isTrue();
    }

    @Test
    void aContractWithoutSignaturesIsNotConfirmed() {
        assertThat(MuSigContractSignatures.areValidFor(Optional.empty(), contract)).isFalse();
    }

    @Test
    void theSignaturesInSwappedRolesAreRefused() throws Exception {
        MuSigContractSignatures valid = signatures(contract);
        MuSigContractSignatures swapped = new MuSigContractSignatures(valid.getTakerSignature(),
                valid.getMakerSignature());

        assertThat(MuSigContractSignatures.areValidFor(Optional.of(swapped), contract)).isFalse();
    }

    // A trader which signs the peer's part with a key of its own
    @Test
    void aSignatureUnderAKeyOtherThanThePartysIsRefused() throws Exception {
        ContractSignatureData forgedTakerSignature = contractService.signContract(contract,
                KeyGeneration.generateDefaultEcKeyPair());
        MuSigContractSignatures forged = new MuSigContractSignatures(signatures(contract).getMakerSignature(),
                forgedTakerSignature);

        assertThat(MuSigContractSignatures.areValidFor(Optional.of(forged), contract)).isFalse();
    }

    // The peer signed the real contract; the requester sends another one of the same parties
    @Test
    void theSignaturesOfAnotherContractAreRefused() throws Exception {
        MuSigContract otherContract = createContract(maker, taker, Optional.of(mediator), Optional.of(arbitrator),
                "offer-other");

        assertThat(MuSigContractSignatures.areValidFor(Optional.of(signatures(otherContract)), contract)).isFalse();
    }

    @Test
    void aTamperedSignatureIsRefused() throws Exception {
        MuSigContractSignatures valid = signatures(contract);
        ContractSignatureData taker = valid.getTakerSignature();
        byte[] signature = taker.getSignature().clone();
        signature[signature.length - 1] ^= 1;
        MuSigContractSignatures tampered = new MuSigContractSignatures(valid.getMakerSignature(),
                new ContractSignatureData(taker.getContractHash(), signature, taker.getPublicKey()));

        assertThat(MuSigContractSignatures.areValidFor(Optional.of(tampered), contract)).isFalse();
    }

    @Test
    void bothRequestsKeepTheSignaturesAndReadThoseOfAnEarlierVersionAsAbsent() throws Exception {
        MuSigContractSignatures signatures = signatures(contract);
        MuSigMediationRequest mediationRequest = new MuSigMediationRequest("trade-signatures", contract, maker, taker,
                List.of(), mediator.getNetworkId(), Optional.of(signatures));
        MuSigMediationRequest earlierMediationRequest = new MuSigMediationRequest("trade-signatures", contract, maker,
                taker, List.of(), mediator.getNetworkId());
        MuSigMediationResult mediationResult = new MuSigMediationResult(ContractService.getContractHash(contract),
                MediationResultReason.OTHER, MediationPayoutDistributionType.NO_PAYOUT, Optional.empty(),
                Optional.empty(), Optional.empty(), Optional.empty());
        MuSigArbitrationRequest arbitrationRequest = new MuSigArbitrationRequest("trade-signatures", contract,
                mediationResult, new byte[70], maker, taker, List.of(), arbitrator.getNetworkId(),
                Optional.of(signatures));

        assertThat(MuSigMediationRequest.fromProto(mediationRequest.toValueProto(false)).getContractSignatures())
                .contains(signatures);
        assertThat(MuSigMediationRequest.fromProto(earlierMediationRequest.toValueProto(false))
                .getContractSignatures()).isEmpty();
        assertThat(earlierMediationRequest.toValueProto(false).hasContractSignatures()).isFalse();
        assertThat(MuSigArbitrationRequest.fromProto(arbitrationRequest.toValueProto(false)).getContractSignatures())
                .contains(signatures);
    }

    private MuSigContractSignatures signatures(MuSigContract signedContract) throws Exception {
        return new MuSigContractSignatures(contractService.signContract(signedContract, makerKeyPair),
                contractService.signContract(signedContract, takerKeyPair));
    }
}

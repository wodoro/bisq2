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

import bisq.common.proto.NetworkProto;
import bisq.common.proto.UnresolvableProtobufException;
import bisq.contract.ContractService;
import bisq.contract.ContractSignatureData;
import bisq.contract.mu_sig.MuSigContract;
import bisq.security.SignatureUtil;
import lombok.EqualsAndHashCode;
import lombok.Getter;
import lombok.ToString;
import lombok.extern.slf4j.Slf4j;

import java.security.GeneralSecurityException;
import java.security.PublicKey;
import java.util.Arrays;
import java.util.Optional;

/**
 * The contract signatures of both traders, which a dispute request carries (DR-11). With them a dispute agent knows
 * that both traders agreed to the contract of the request: a trader cannot open a dispute with a contract of its own
 * making, nor with a contract which the trade's peer did not sign, and so cannot lock out the peer's request of the
 * same trade.
 */
@Slf4j
@Getter
@ToString
@EqualsAndHashCode
public final class MuSigContractSignatures implements NetworkProto {
    private final ContractSignatureData makerSignature;
    private final ContractSignatureData takerSignature;

    public MuSigContractSignatures(ContractSignatureData makerSignature, ContractSignatureData takerSignature) {
        this.makerSignature = makerSignature;
        this.takerSignature = takerSignature;

        verify();
    }

    @Override
    public void verify() {
        makerSignature.verify();
        takerSignature.verify();
    }

    @Override
    public bisq.support.protobuf.MuSigContractSignatures.Builder getBuilder(boolean serializeForHash) {
        return bisq.support.protobuf.MuSigContractSignatures.newBuilder()
                .setMakerSignature(makerSignature.toProto(serializeForHash))
                .setTakerSignature(takerSignature.toProto(serializeForHash));
    }

    @Override
    public bisq.support.protobuf.MuSigContractSignatures toProto(boolean serializeForHash) {
        return unsafeToProto(serializeForHash);
    }

    public static MuSigContractSignatures fromProto(bisq.support.protobuf.MuSigContractSignatures proto)
            throws UnresolvableProtobufException {
        return new MuSigContractSignatures(ContractSignatureData.fromProto(proto.getMakerSignature()),
                ContractSignatureData.fromProto(proto.getTakerSignature()));
    }

    // A damaged value is dropped, so that it does not make a stored case unreadable. The agent refuses a request
    // without valid signatures at its receipt (areValidFor).
    public static Optional<MuSigContractSignatures> fromProtoOrEmpty(bisq.support.protobuf.MuSigContractSignatures proto) {
        try {
            return Optional.of(fromProto(proto));
        } catch (UnresolvableProtobufException | RuntimeException e) {
            log.warn("Dropping unreadable contract signatures: {}", e.toString());
            return Optional.empty();
        }
    }

    /**
     * Whether both traders of the contract signed it: each signature is over the hash of this contract, under the key
     * of the network id of its contract party, and verifies. Untrusted input: any failure is a false.
     */
    public static boolean areValidFor(Optional<MuSigContractSignatures> signatures, MuSigContract contract) {
        if (signatures.isEmpty()) {
            return false;
        }
        try {
            byte[] contractHash = ContractService.getContractHash(contract);
            return isValid(signatures.get().getMakerSignature(), contractHash,
                    contract.getMaker().getNetworkId().getPubKey().getPublicKey()) &&
                    isValid(signatures.get().getTakerSignature(), contractHash,
                            contract.getTaker().getNetworkId().getPubKey().getPublicKey());
        } catch (GeneralSecurityException | RuntimeException e) {
            // Peer data: no stack trace, so that repeated garbage does not flood the log
            log.warn("Contract signatures could not be verified: {}", e.toString());
            return false;
        }
    }

    private static boolean isValid(ContractSignatureData signature, byte[] contractHash, PublicKey partyKey)
            throws GeneralSecurityException {
        return Arrays.equals(signature.getContractHash(), contractHash) &&
                Arrays.equals(signature.getPublicKey().getEncoded(), partyKey.getEncoded()) &&
                SignatureUtil.verify(contractHash, signature.getSignature(), signature.getPublicKey());
    }
}

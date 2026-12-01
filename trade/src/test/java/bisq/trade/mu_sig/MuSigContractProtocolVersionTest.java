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

package bisq.trade.mu_sig;

import bisq.common.proto.UnresolvableProtobufException;
import bisq.contract.mu_sig.MuSigContract;
import bisq.offer.Direction;
import bisq.trade.mu_sig.protocol.MuSigProtocol;
import com.google.protobuf.Descriptors;
import org.junit.jupiter.api.Test;

import java.util.Arrays;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

// bisq-musig ADR-0008 D5, INV-0008-14 (contract part): the contract field 11 pins the trade protocol version as signed
// data.
class MuSigContractProtocolVersionTest {
    // The number of the ADR-0009 D5 field registry. An older reader skips an unknown field, so the field is additive.
    @Test
    void tradeProtocolVersionIsTheStringFieldEleven() {
        Descriptors.FieldDescriptor field = bisq.contract.protobuf.MuSigContract.getDescriptor()
                .findFieldByName("tradeProtocolVersion");
        assertThat(field.getNumber()).isEqualTo(11);
        assertThat(field.getType()).isEqualTo(Descriptors.FieldDescriptor.Type.STRING);
    }

    @Test
    void contractPinsTheVersionOfItsOffer() {
        MuSigContract contract = contract();
        assertThat(contract.getTradeProtocolVersion())
                .isEqualTo(contract.getOffer().getTradeProtocolVersion())
                .isEqualTo(MuSigProtocol.VERSION);
    }

    @Test
    void pinnedVersionSurvivesTheRoundTrip() throws UnresolvableProtobufException {
        MuSigContract contract = contract();
        bisq.contract.protobuf.Contract proto = contract.toProto(false);
        assertThat(proto.getTwoPartyContract().getMuSigContract().getTradeProtocolVersion()).isEqualTo(MuSigProtocol.VERSION);

        MuSigContract restored = MuSigContract.fromProto(proto);
        assertThat(restored).isEqualTo(contract);
        assertThat(restored.getTradeProtocolVersion()).isEqualTo(MuSigProtocol.VERSION);
        assertThat(restored.serializeForHash()).isEqualTo(contract.serializeForHash());
    }

    // The offer's own version is excluded from the hash, so only field 11 binds the version into the signed contract.
    @Test
    void contractHashCoversThePinnedVersion() throws UnresolvableProtobufException {
        MuSigContract contract = contract();
        bisq.contract.protobuf.Contract proto = contract.toProto(false);
        bisq.contract.protobuf.Contract otherVersion = withVersions(proto, "3.0.0", "3.0.0");

        MuSigContract other = MuSigContract.fromProto(otherVersion);
        assertThat(other.getTradeProtocolVersion()).isEqualTo("3.0.0");
        assertThat(Arrays.equals(other.serializeForHash(), contract.serializeForHash())).isFalse();
    }

    @Test
    void contractWithoutAPinnedVersionIsRefused() {
        bisq.contract.protobuf.Contract proto = contract().toProto(false);
        bisq.contract.protobuf.Contract withoutVersion = proto.toBuilder()
                .setTwoPartyContract(proto.getTwoPartyContract().toBuilder()
                        .setMuSigContract(proto.getTwoPartyContract().getMuSigContract().toBuilder()
                                .clearTradeProtocolVersion()))
                .build();
        assertThatThrownBy(() -> MuSigContract.fromProto(withoutVersion))
                .isInstanceOf(UnresolvableProtobufException.class);
    }

    @Test
    void contractWhosePinnedVersionDiffersFromItsOfferIsRefused() {
        bisq.contract.protobuf.Contract proto = contract().toProto(false);
        assertThatThrownBy(() -> MuSigContract.fromProto(withVersions(proto, MuSigProtocol.VERSION, "3.0.0")))
                .isInstanceOf(UnresolvableProtobufException.class);
        assertThatThrownBy(() -> MuSigContract.fromProto(withVersions(proto, "3.0.0", MuSigProtocol.VERSION)))
                .isInstanceOf(UnresolvableProtobufException.class);
    }

    @Test
    void pinnedVersionMustBeAValidVersionString() {
        bisq.contract.protobuf.Contract proto = contract().toProto(false);
        for (String invalid : new String[]{"x", "1.0.0\n", "12345678.0.0"}) {
            assertThatThrownBy(() -> MuSigContract.fromProto(withVersions(proto, invalid, invalid)))
                    .as(invalid)
                    .isInstanceOf(UnresolvableProtobufException.class);
        }
    }

    private static MuSigContract contract() {
        return MuSigTestTrades.createTrade(1_000_000, 0.25, Direction.SELL, true).getContract();
    }

    private static bisq.contract.protobuf.Contract withVersions(bisq.contract.protobuf.Contract proto,
                                                                String offerVersion,
                                                                String contractVersion) {
        return proto.toBuilder()
                .setOffer(proto.getOffer().toBuilder().setTradeProtocolVersion(offerVersion))
                .setTwoPartyContract(proto.getTwoPartyContract().toBuilder()
                        .setMuSigContract(proto.getTwoPartyContract().getMuSigContract().toBuilder()
                                .setTradeProtocolVersion(contractVersion)))
                .build();
    }
}

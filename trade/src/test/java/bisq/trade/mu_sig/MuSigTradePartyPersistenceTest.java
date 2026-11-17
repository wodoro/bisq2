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

import bisq.common.network.AddressByTransportTypeMap;
import bisq.common.network.ClearnetAddress;
import bisq.common.network.TransportType;
import bisq.common.proto.UnresolvableProtobufException;
import bisq.network.identity.NetworkId;
import bisq.security.keys.KeyGeneration;
import bisq.security.keys.PubKey;
import bisq.trade.mu_sig.messages.grpc.DepositPsbt;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

// The taker persists its deposit PSBT with the trade party, so that it can send it after a restart. Trades which were
// persisted before the field existed have none.
class MuSigTradePartyPersistenceTest {
    @Test
    void aPersistedDepositPsbtIsRestored() throws UnresolvableProtobufException {
        MuSigTradeParty party = new MuSigTradeParty(createNetworkId());
        byte[] psbt = new byte[]{0x70, 0x73, 0x62, 0x74, (byte) 0xff};
        party.setMyDepositPsbt(new DepositPsbt(psbt));

        MuSigTradeParty restored = MuSigTradeParty.fromProto(party.toProto(false));

        assertThat(restored.getMyDepositPsbt()).hasValueSatisfying(depositPsbt ->
                assertThat(depositPsbt.getDepositPsbt()).isEqualTo(psbt));
    }

    @Test
    void aTradePartyWithoutADepositPsbtIsRestoredWithout() throws UnresolvableProtobufException {
        MuSigTradeParty party = new MuSigTradeParty(createNetworkId());

        bisq.trade.protobuf.TradeParty proto = party.toProto(false);
        MuSigTradeParty restored = MuSigTradeParty.fromProto(proto);

        assertThat(proto.getMuSigTradeParty().hasMyDepositPsbt()).isFalse();
        assertThat(restored.getMyDepositPsbt()).isEmpty();
    }

    private static NetworkId createNetworkId() {
        AddressByTransportTypeMap addresses = new AddressByTransportTypeMap(Map.of(
                TransportType.CLEAR, new ClearnetAddress("127.0.0.1", 9999)));
        PubKey pubKey = new PubKey(KeyGeneration.generateDefaultEcKeyPair().getPublic(), "key-id");
        return new NetworkId(addresses, pubKey);
    }
}

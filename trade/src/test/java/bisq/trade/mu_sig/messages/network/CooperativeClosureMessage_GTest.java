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

package bisq.trade.mu_sig.messages.network;

import bisq.common.data.ByteArray;
import bisq.common.network.AddressByTransportTypeMap;
import bisq.common.network.ClearnetAddress;
import bisq.common.network.TransportType;
import bisq.common.proto.UnresolvableProtobufException;
import bisq.network.identity.NetworkId;
import bisq.security.keys.KeyGeneration;
import bisq.security.keys.PubKey;
import bisq.trade.mu_sig.MuSigTestKeys;
import bisq.trade.protocol.messages.TradeMessage;
import com.google.common.base.Throwables;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.HexFormat;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

// SR-24: the seller passes the buyer's key share of message G to CloseTrade, so it must be a musigd Scalar when the
// message is read
class CooperativeClosureMessage_GTest {
    // The secp256k1 group order n
    private static final String GROUP_ORDER_HEX = "FFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFEBAAEDCE6AF48A03BBFD25E8CD0364141";

    @Test
    void aValidKeyShareSurvivesTheProtoRoundTrip() throws UnresolvableProtobufException {
        CooperativeClosureMessage_G message = createMessage(MuSigTestKeys.scalar(1));

        TradeMessage restored = TradeMessage.fromProto(message.resolveValueProto(false));

        assertThat(restored).isEqualTo(message);
    }

    @Test
    void aKeyShareWhichIsNoScalarIsRefusedWhenTheMessageIsRead() {
        byte[] groupOrder = HexFormat.of().parseHex(GROUP_ORDER_HEX);
        byte[] allOnes = new byte[32];
        Arrays.fill(allOnes, (byte) 0xff);
        byte[][] invalid = {new byte[0], new byte[31], new byte[33], new byte[32], groupOrder, allOnes};
        for (byte[] keyShare : invalid) {
            Throwable thrown = catchThrowable(() -> TradeMessage.fromProto(withKeyShare(keyShare)));

            assertThat(thrown).as("%s bytes", keyShare.length).isInstanceOf(UnresolvableProtobufException.class);
            assertThat(Throwables.getRootCause(thrown).getMessage()).contains("peerOutputPrvKeyShare");
        }
    }

    // A log line which prints the message, for example of a send which failed, must not reveal the key share
    @Test
    void theTextOfTheMessageDoesNotRevealTheKeyShare() {
        byte[] keyShare = MuSigTestKeys.scalar(1);
        CooperativeClosureMessage_G message = createMessage(keyShare);

        assertThat(message.toString())
                .contains("trade-id")
                .doesNotContainIgnoringCase(HexFormat.of().formatHex(keyShare));
    }

    // The proto of a valid message with the key share replaced, as a peer could send it
    private static bisq.trade.protobuf.TradeMessage withKeyShare(byte[] keyShare) {
        bisq.trade.protobuf.TradeMessage valid = createMessage(MuSigTestKeys.scalar(1)).resolveValueProto(false);
        bisq.trade.protobuf.MuSigTradeMessage.Builder muSigMessage = valid.getMuSigTradeMessage().toBuilder();
        muSigMessage.setCooperativeClosureMessageG(muSigMessage.getCooperativeClosureMessageG().toBuilder()
                .setPeerOutputPrvKeyShare(new ByteArray(keyShare).toProto(false)));
        return valid.toBuilder().setMuSigTradeMessage(muSigMessage).build();
    }

    private static CooperativeClosureMessage_G createMessage(byte[] keyShare) {
        return new CooperativeClosureMessage_G("message-id",
                "trade-id",
                "1",
                createNetworkId(9998, "sender-key"),
                createNetworkId(9999, "receiver-key"),
                new ByteArray(keyShare));
    }

    private static NetworkId createNetworkId(int port, String keyId) {
        AddressByTransportTypeMap addresses = new AddressByTransportTypeMap(Map.of(
                TransportType.CLEAR, new ClearnetAddress("127.0.0.1", port)));
        PubKey pubKey = new PubKey(KeyGeneration.generateDefaultEcKeyPair().getPublic(), keyId);
        return new NetworkId(addresses, pubKey);
    }
}

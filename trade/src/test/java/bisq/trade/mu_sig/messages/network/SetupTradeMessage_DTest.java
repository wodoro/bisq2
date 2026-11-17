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

import bisq.common.network.AddressByTransportTypeMap;
import bisq.common.network.ClearnetAddress;
import bisq.common.network.TransportType;
import bisq.common.proto.UnresolvableProtobufException;
import bisq.network.identity.NetworkId;
import bisq.security.keys.KeyGeneration;
import bisq.security.keys.PubKey;
import bisq.trade.mu_sig.messages.grpc.DepositPsbt;
import bisq.trade.mu_sig.messages.network.mu_sig_data.PartialSignatures;
import bisq.trade.protocol.messages.TradeMessage;
import com.google.protobuf.ByteString;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

// The maker's deposit PSBT enters at this message and is forwarded to the daemon, so the bound must hold here, also for
// a message which arrives as protobuf
class SetupTradeMessage_DTest {
    @Test
    void anEmptyDepositPsbtIsRejected() throws UnresolvableProtobufException {
        assertThatThrownBy(() -> createMessage(new byte[0])).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> TradeMessage.fromProto(withDepositPsbt(new byte[0])))
                .isInstanceOf(UnresolvableProtobufException.class);
    }

    @Test
    void aDepositPsbtAboveTheLimitIsRejected() throws UnresolvableProtobufException {
        byte[] oversized = new byte[DepositPsbt.MAX_LENGTH + 1];
        assertThatThrownBy(() -> createMessage(oversized)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> TradeMessage.fromProto(withDepositPsbt(oversized)))
                .isInstanceOf(UnresolvableProtobufException.class);
    }

    @Test
    void aDepositPsbtAtTheLimitSurvivesTheProtoRoundTrip() throws UnresolvableProtobufException {
        SetupTradeMessage_D message = createMessage(new byte[DepositPsbt.MAX_LENGTH]);

        TradeMessage restored = TradeMessage.fromProto(message.resolveValueProto(false));

        assertThat(restored).isEqualTo(message);
    }

    // The proto of a valid message with the PSBT replaced, as a peer could send it
    private static bisq.trade.protobuf.TradeMessage withDepositPsbt(byte[] depositPsbt) {
        bisq.trade.protobuf.TradeMessage valid = createMessage(new byte[]{1}).resolveValueProto(false);
        bisq.trade.protobuf.MuSigTradeMessage.Builder muSigMessage = valid.getMuSigTradeMessage().toBuilder();
        muSigMessage.setSetupTradeMessageD(muSigMessage.getSetupTradeMessageD().toBuilder()
                .setDepositPsbt(ByteString.copyFrom(depositPsbt)));
        return valid.toBuilder().setMuSigTradeMessage(muSigMessage).build();
    }

    private static SetupTradeMessage_D createMessage(byte[] depositPsbt) {
        return new SetupTradeMessage_D("message-id",
                "trade-id",
                "1",
                createNetworkId(9998, "sender-key"),
                createNetworkId(9999, "receiver-key"),
                partialSignatures(),
                depositPsbt);
    }

    private static PartialSignatures partialSignatures() {
        try {
            return PartialSignatures.fromProto(bisq.trade.protobuf.PartialSignatures.newBuilder()
                    .setPeersWarningTxBuyerInputPartialSignature(ByteString.copyFrom(new byte[32]))
                    .setPeersWarningTxSellerInputPartialSignature(ByteString.copyFrom(new byte[32]))
                    .setPeersRedirectTxInputPartialSignature(ByteString.copyFrom(new byte[32]))
                    .setPeersClaimTxInputPartialSignature(ByteString.copyFrom(new byte[32]))
                    .build());
        } catch (UnresolvableProtobufException e) {
            throw new IllegalStateException(e);
        }
    }

    private static NetworkId createNetworkId(int port, String keyId) {
        AddressByTransportTypeMap addresses = new AddressByTransportTypeMap(Map.of(
                TransportType.CLEAR, new ClearnetAddress("127.0.0.1", port)));
        PubKey pubKey = new PubKey(KeyGeneration.generateDefaultEcKeyPair().getPublic(), keyId);
        return new NetworkId(addresses, pubKey);
    }
}

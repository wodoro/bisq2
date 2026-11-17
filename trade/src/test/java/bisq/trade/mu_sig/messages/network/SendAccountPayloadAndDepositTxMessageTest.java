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

import bisq.account.accounts.AccountPayload;
import bisq.account.accounts.fiat.NationalBankAccountPayload;
import bisq.common.data.ByteArray;
import bisq.common.network.AddressByTransportTypeMap;
import bisq.common.network.ClearnetAddress;
import bisq.common.network.TransportType;
import bisq.common.proto.UnresolvableProtobufException;
import bisq.network.identity.NetworkId;
import bisq.security.keys.KeyGeneration;
import bisq.security.keys.PubKey;
import bisq.trade.mu_sig.messages.grpc.DepositPsbt;
import bisq.trade.protocol.messages.TradeMessage;
import com.google.protobuf.ByteString;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class SendAccountPayloadAndDepositTxMessageTest {
    @Test
    void anEmptyDepositTxIsRejected() {
        assertThatThrownBy(() -> createMessage(new byte[0])).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> TradeMessage.fromProto(withDepositTx(new byte[0])))
                .isInstanceOf(UnresolvableProtobufException.class);
    }

    @Test
    void aDepositTxAboveTheLimitIsRejected() {
        byte[] oversized = new byte[DepositPsbt.MAX_LENGTH + 1];
        assertThatThrownBy(() -> createMessage(oversized)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> TradeMessage.fromProto(withDepositTx(oversized)))
                .isInstanceOf(UnresolvableProtobufException.class);
    }

    @Test
    void aDepositTxAtTheLimitSurvivesTheProtoRoundTrip() throws UnresolvableProtobufException {
        SendAccountPayloadAndDepositTxMessage message = createMessage(new byte[DepositPsbt.MAX_LENGTH]);

        TradeMessage restored = TradeMessage.fromProto(message.resolveValueProto(false));

        assertThat(restored).isEqualTo(message);
    }

    // The proto of a valid message with the deposit tx replaced, as a peer could send it
    private static bisq.trade.protobuf.TradeMessage withDepositTx(byte[] depositTx) {
        bisq.trade.protobuf.TradeMessage valid = createMessage(new byte[]{1}).resolveValueProto(false);
        bisq.trade.protobuf.MuSigTradeMessage.Builder muSigMessage = valid.getMuSigTradeMessage().toBuilder();
        bisq.trade.protobuf.SendAccountPayloadAndDepositTxMessage.Builder message =
                muSigMessage.getSendAccountPayloadAndDepositTxMessage().toBuilder();
        message.setDepositTx(message.getDepositTx().toBuilder().setBytes(ByteString.copyFrom(depositTx)));
        muSigMessage.setSendAccountPayloadAndDepositTxMessage(message);
        return valid.toBuilder().setMuSigTradeMessage(muSigMessage).build();
    }

    private static SendAccountPayloadAndDepositTxMessage createMessage(byte[] depositTx) {
        return new SendAccountPayloadAndDepositTxMessage("message-id",
                "trade-id",
                "1",
                createNetworkId(9998, "sender-key"),
                createNetworkId(9999, "receiver-key"),
                new ByteArray(depositTx),
                accountPayload());
    }

    private static AccountPayload<?> accountPayload() {
        return new NationalBankAccountPayload("account-id",
                "DE",
                "EUR",
                Optional.empty(),
                Optional.empty(),
                Optional.empty(),
                Optional.empty(),
                Optional.empty(),
                "12345678",
                Optional.empty(),
                Optional.empty());
    }

    private static NetworkId createNetworkId(int port, String keyId) {
        AddressByTransportTypeMap addresses = new AddressByTransportTypeMap(Map.of(
                TransportType.CLEAR, new ClearnetAddress("127.0.0.1", port)));
        PubKey pubKey = new PubKey(KeyGeneration.generateDefaultEcKeyPair().getPublic(), keyId);
        return new NetworkId(addresses, pubKey);
    }
}

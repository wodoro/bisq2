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

import bisq.account.accounts.fiat.ZelleAccountPayload;
import bisq.common.data.ByteArray;
import bisq.common.encoding.Hex;
import bisq.common.network.AddressByTransportTypeMap;
import bisq.common.network.ClearnetAddress;
import bisq.common.network.TransportType;
import bisq.network.identity.NetworkId;
import bisq.security.keys.KeyGeneration;
import bisq.security.keys.PubKey;
import bisq.trade.mu_sig.messages.network.mu_sig_data.PartialSignatures;
import bisq.trade.mu_sig.messages.network.mu_sig_data.SwapTxSignature;
import com.google.protobuf.ByteString;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

/**
 * Log statements and exceptions can print a trade message. Its toString leaves out the payment account data of the
 * user, the bytes of a deposit PSBT and a private key share, also if the holder of the key share gets a printing
 * toString later.
 */
class MuSigTradeMessageToStringTest {
    private static final byte[] PSBT = {0x70, 0x73, 0x62, 0x74, (byte) 0xff, 0x01, 0x02, 0x03};
    private static final String HOLDER_NAME = "Private Holder Name";
    private static final String EMAIL = "private.holder@example.com";

    @Test
    void theDepositPsbtOfMessageDIsNotPrinted() {
        SetupTradeMessage_D message = new SetupTradeMessage_D("message-id", "trade-id", "1",
                createNetworkId(9998, "sender-key"), createNetworkId(9999, "receiver-key"),
                mock(PartialSignatures.class), PSBT.clone());

        assertNoPsbt(message.toString());
        assertThat(message.toString()).contains("trade-id");
    }

    @Test
    void theAccountDataAndTheDepositTxOfTheTakerAreNotPrinted() {
        SendAccountPayloadAndDepositTxMessage message = new SendAccountPayloadAndDepositTxMessage("message-id",
                "trade-id", "1", createNetworkId(9998, "sender-key"), createNetworkId(9999, "receiver-key"),
                new ByteArray(PSBT.clone()), accountPayload());

        assertNoPsbt(message.toString());
        assertNoAccountData(message.toString());
        assertThat(message.toString()).contains("trade-id");
    }

    @Test
    void theAccountDataOfTheMakerIsNotPrinted() {
        SendAccountPayloadMessage message = new SendAccountPayloadMessage("message-id", "trade-id", "1",
                createNetworkId(9998, "sender-key"), createNetworkId(9999, "receiver-key"), accountPayload());

        assertNoAccountData(message.toString());
        assertThat(message.toString()).contains("trade-id");
    }

    @Test
    void theKeyShareOfMessageFIsNotPrinted() throws Exception {
        // A valid scalar whose bytes are easy to find in a text: 0x01 to 0x20
        byte[] keyShare = new byte[32];
        for (int i = 0; i < keyShare.length; i++) {
            keyShare[i] = (byte) (i + 1);
        }
        SwapTxSignature swapTxSignature = SwapTxSignature.fromProto(bisq.trade.protobuf.SwapTxSignature.newBuilder()
                .setPeerOutputPrvKeyShare(ByteString.copyFrom(keyShare))
                .build());
        PaymentReceivedMessage_F message = new PaymentReceivedMessage_F("message-id", "trade-id", "1",
                createNetworkId(9998, "sender-key"), createNetworkId(9999, "receiver-key"), swapTxSignature);

        assertNoBytes(message.toString(), keyShare);
        assertThat(message.toString()).contains("trade-id");
    }

    // The partial signature of the Swap Tx is the one value which the buyer withholds until the payment. It does not
    // spend the output on its own, but a support log does not need it either
    @Test
    void theSwapTxPartialSignatureOfMessageEIsNotPrinted() {
        byte[] partialSignature = new byte[32];
        for (int i = 0; i < partialSignature.length; i++) {
            partialSignature[i] = (byte) (0x40 + i);
        }
        PaymentInitiatedMessage_E message = new PaymentInitiatedMessage_E("message-id", "trade-id", "1",
                createNetworkId(9998, "sender-key"), createNetworkId(9999, "receiver-key"), partialSignature.clone());

        assertNoBytes(message.toString(), partialSignature);
        assertThat(message.toString()).contains("trade-id");
    }

    private static void assertNoBytes(String text, byte[] bytes) {
        String decimal = Arrays.toString(bytes);
        assertThat(text).doesNotContainIgnoringCase(Hex.encode(bytes))
                .doesNotContain(decimal.substring(1, decimal.length() - 1));
    }

    private static void assertNoPsbt(String text) {
        assertThat(text).doesNotContain(Hex.encode(PSBT))
                .doesNotContain(Arrays.toString(PSBT).substring(1, Arrays.toString(PSBT).length() - 1));
    }

    private static void assertNoAccountData(String text) {
        assertThat(text).doesNotContain(HOLDER_NAME).doesNotContain(EMAIL);
    }

    private static ZelleAccountPayload accountPayload() {
        return new ZelleAccountPayload("account-id", HOLDER_NAME, EMAIL);
    }

    private static NetworkId createNetworkId(int port, String keyId) {
        AddressByTransportTypeMap addresses = new AddressByTransportTypeMap(Map.of(
                TransportType.CLEAR, new ClearnetAddress("127.0.0.1", port)));
        PubKey pubKey = new PubKey(KeyGeneration.generateDefaultEcKeyPair().getPublic(), keyId);
        return new NetworkId(addresses, pubKey);
    }
}

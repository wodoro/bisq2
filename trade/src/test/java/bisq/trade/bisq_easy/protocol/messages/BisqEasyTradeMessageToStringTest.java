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
package bisq.trade.bisq_easy.protocol.messages;

import bisq.common.network.AddressByTransportTypeMap;
import bisq.common.network.ClearnetAddress;
import bisq.common.network.TransportType;
import bisq.network.identity.NetworkId;
import bisq.offer.bisq_easy.BisqEasyOffer;
import bisq.security.keys.KeyGeneration;
import bisq.security.keys.PubKey;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

/**
 * Log statements and exceptions can print a trade message. Its toString leaves out the payment account data, the
 * Bitcoin address or invoice of the user and the payment proof.
 */
class BisqEasyTradeMessageToStringTest {
    private static final String PRIVATE_VALUE = "private-sentinel-value";

    @Test
    void thePaymentAccountDataIsNotPrinted() {
        BisqEasyAccountDataMessage message = new BisqEasyAccountDataMessage("message-id", "trade-id", "1",
                createNetworkId(9998, "sender-key"), createNetworkId(9999, "receiver-key"), PRIVATE_VALUE,
                mock(BisqEasyOffer.class));

        assertThat(message.toString()).doesNotContain(PRIVATE_VALUE).contains("trade-id");
    }

    @Test
    void theBitcoinPaymentDataIsNotPrinted() {
        BisqEasyBtcAddressMessage message = new BisqEasyBtcAddressMessage("message-id", "trade-id", "1",
                createNetworkId(9998, "sender-key"), createNetworkId(9999, "receiver-key"), PRIVATE_VALUE,
                mock(BisqEasyOffer.class));

        assertThat(message.toString()).doesNotContain(PRIVATE_VALUE).contains("trade-id");
    }

    // The proof is the txId of the payment, which leads to the Bitcoin address of the buyer, or the preimage of the
    // Lightning invoice
    @Test
    void thePaymentProofIsNotPrinted() {
        BisqEasyConfirmBtcSentMessage message = new BisqEasyConfirmBtcSentMessage("message-id", "trade-id", "1",
                createNetworkId(9998, "sender-key"), createNetworkId(9999, "receiver-key"), Optional.of(PRIVATE_VALUE));

        assertThat(message.toString()).doesNotContain(PRIVATE_VALUE).contains("trade-id");
    }

    private static NetworkId createNetworkId(int port, String keyId) {
        AddressByTransportTypeMap addresses = new AddressByTransportTypeMap(Map.of(
                TransportType.CLEAR, new ClearnetAddress("127.0.0.1", port)));
        PubKey pubKey = new PubKey(KeyGeneration.generateDefaultEcKeyPair().getPublic(), keyId);
        return new NetworkId(addresses, pubKey);
    }
}

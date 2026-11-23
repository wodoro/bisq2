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

import bisq.account.accounts.crypto.MoneroAccountPayload;
import bisq.common.data.ByteArray;
import bisq.common.network.AddressByTransportTypeMap;
import bisq.common.network.ClearnetAddress;
import bisq.common.network.TransportType;
import bisq.network.identity.NetworkId;
import bisq.security.keys.KeyGeneration;
import bisq.security.keys.PubKey;
import bisq.trade.protocol.messages.TradeMessage;
import com.google.common.primitives.Bytes;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Record BT-31 action 2: a Monero account with subaddresses stores the private view key (PVK) in its payload. The
 * MuSig handlers send the stored payload as it is (PublishDepositTxEventHandler.sendMessage passes the taker's stored
 * payload, MakersAccountPayloadSender.send passes the maker's own stored payload at the maker's confirmation of the
 * DepositTx and at the resend of a resume), so this test shows what the peer receives and what the salted account
 * payload hash covers. The tests build the two messages with such a payload and do not run the handlers: that the
 * handlers pass the payload unchanged is read from their code. A PVK shows every incoming transaction of the wallet,
 * so it is a privacy finding, not a fund loss.
 */
class MoneroPrivateViewKeyPeerExposureTest {
    private static final String PRIVATE_VIEW_KEY = "a1b2c3d4e5f60718293a4b5c6d7e8f90a1b2c3d4e5f60718293a4b5c6d7e8f9";

    @Test
    void theAccountPayloadMessageOfTheMakerCarriesThePrivateViewKeyToThePeer() throws Exception {
        SendAccountPayloadMessage message = new SendAccountPayloadMessage("message-id", "trade-id", "1",
                createNetworkId(9998, "sender-key"), createNetworkId(9999, "receiver-key"), subAddressAccount());

        byte[] wire = message.resolveValueProto(false).toByteArray();
        SendAccountPayloadMessage received = (SendAccountPayloadMessage) TradeMessage.fromProto(
                bisq.trade.protobuf.TradeMessage.parseFrom(wire));

        assertThat(contains(wire, PRIVATE_VIEW_KEY)).isTrue();
        assertThat(((MoneroAccountPayload) received.getAccountPayload()).getPrivateViewKey())
                .contains(PRIVATE_VIEW_KEY);
    }

    @Test
    void theAccountPayloadAndDepositTxMessageOfTheTakerCarriesThePrivateViewKeyToThePeer()
            throws Exception {
        SendAccountPayloadAndDepositTxMessage message = new SendAccountPayloadAndDepositTxMessage("message-id",
                "trade-id", "1", createNetworkId(9998, "sender-key"), createNetworkId(9999, "receiver-key"),
                new ByteArray(new byte[]{1}), subAddressAccount());

        byte[] wire = message.resolveValueProto(false).toByteArray();
        SendAccountPayloadAndDepositTxMessage received = (SendAccountPayloadAndDepositTxMessage)
                TradeMessage.fromProto(bisq.trade.protobuf.TradeMessage.parseFrom(wire));

        assertThat(contains(wire, PRIVATE_VIEW_KEY)).isTrue();
        assertThat(((MoneroAccountPayload) received.getAccountPayload()).getPrivateViewKey())
                .contains(PRIVATE_VIEW_KEY);
    }

    // The contract party hash and the offer's account option hash are salted hashes of serializeForHash, so stripping
    // the key from the message alone would break the peer's hash check: the peer view is a contract decision
    @Test
    void theBytesOfTheSaltedAccountPayloadHashContainThePrivateViewKey() {
        assertThat(contains(subAddressAccount().serializeForHash(), PRIVATE_VIEW_KEY)).isTrue();
    }

    private static boolean contains(byte[] bytes, String value) {
        return Bytes.indexOf(bytes, value.getBytes(StandardCharsets.UTF_8)) >= 0;
    }

    // As a Bisq 1 import stores a subaddress account: the main address, the PVK, the derived subaddress and indexes
    private static MoneroAccountPayload subAddressAccount() {
        return new MoneroAccountPayload("account-id",
                "86vDmX8UaXdaj9eqKm7nX4xMS3H6tdFRoDGyDXQSk1JTSqN7c8XD8eCxxSAXcUjUF9vv7uDyhXJ6p8FpyKWT7GfnVD7Y3Uj",
                false,
                Optional.empty(),
                Optional.empty(),
                Optional.empty(),
                Optional.empty(),
                true,
                Optional.of("44AFFq5kSiGBoZ4NMDwYtN18obc8AemS33DBLWs3H7otXft3XjrpDtQGv7SqSsaBYBb98uNbr2VBBEt7f2wfn3RVGQBEP3A"),
                Optional.of(PRIVATE_VIEW_KEY),
                Optional.of("86vDmX8UaXdaj9eqKm7nX4xMS3H6tdFRoDGyDXQSk1JTSqN7c8XD8eCxxSAXcUjUF9vv7uDyhXJ6p8FpyKWT7GfnVD7Y3Uj"),
                Optional.of(0),
                Optional.of(1));
    }

    private static NetworkId createNetworkId(int port, String keyId) {
        AddressByTransportTypeMap addresses = new AddressByTransportTypeMap(Map.of(
                TransportType.CLEAR, new ClearnetAddress("127.0.0.1", port)));
        PubKey pubKey = new PubKey(KeyGeneration.generateDefaultEcKeyPair().getPublic(), keyId);
        return new NetworkId(addresses, pubKey);
    }
}

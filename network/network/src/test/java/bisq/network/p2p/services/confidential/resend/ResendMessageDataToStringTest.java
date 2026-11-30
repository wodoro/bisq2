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

package bisq.network.p2p.services.confidential.resend;

import bisq.common.encoding.Hex;
import bisq.network.identity.NetworkId;
import bisq.network.p2p.services.confidential.ack.AckRequestingMessage;
import bisq.network.p2p.services.confidential.ack.MessageDeliveryStatus;
import bisq.security.keys.KeyGeneration;
import org.junit.jupiter.api.Test;

import java.security.KeyPair;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * The data of a resend holds the whole message, which can carry the payment account data of the user, and the key pair
 * of the sending identity. Its text names the message only by type and ID.
 */
class ResendMessageDataToStringTest {
    private static final String PRIVATE_VALUE = "private-sentinel-value";
    private static final String MESSAGE_ID = "message-id-of-the-test";

    @Test
    void theMessageIsNamedByTypeAndIdWithoutItsContent() {
        AckRequestingMessage message = mock(AckRequestingMessage.class);
        when(message.getAckRequestingMessageId()).thenReturn(MESSAGE_ID);
        when(message.toString()).thenReturn("PrivateMessage{accountData=" + PRIVATE_VALUE + "}");
        ResendMessageData data = new ResendMessageData(message,
                mock(NetworkId.class),
                KeyGeneration.generateDefaultEcKeyPair(),
                mock(NetworkId.class),
                MessageDeliveryStatus.FAILED,
                System.currentTimeMillis());

        assertThat(data.toString()).doesNotContain(PRIVATE_VALUE).contains(MESSAGE_ID);
    }

    // The key pair of the sending identity holds its private key. KeyPair prints no key today, but the text leaves the
    // field out, so that a type which prints its key cannot write it to the log
    @Test
    void theKeyPairOfTheSenderIsNotPrinted() {
        AckRequestingMessage message = mock(AckRequestingMessage.class);
        when(message.getAckRequestingMessageId()).thenReturn(MESSAGE_ID);
        KeyPair keyPair = KeyGeneration.generateDefaultEcKeyPair();
        ResendMessageData data = new ResendMessageData(message,
                mock(NetworkId.class),
                keyPair,
                mock(NetworkId.class),
                MessageDeliveryStatus.FAILED,
                System.currentTimeMillis());

        assertThat(data.toString())
                .doesNotContain("senderKeyPair")
                .doesNotContainIgnoringCase(Hex.encode(keyPair.getPrivate().getEncoded()))
                .contains(MESSAGE_ID);
    }
}

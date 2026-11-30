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

package bisq.network.p2p.services.confidential;

import bisq.common.network.Address;
import bisq.network.identity.NetworkId;
import bisq.network.p2p.message.EnvelopePayloadMessage;
import bisq.network.p2p.node.NodesById;
import bisq.network.p2p.services.confidential.ack.AckRequestingMessage;
import bisq.network.p2p.services.confidential.ack.MessageDeliveryStatus;
import bisq.network.p2p.services.data.storage.MetaData;
import bisq.network.p2p.services.data.storage.mailbox.MailboxMessage;
import bisq.security.keys.KeyBundleService;
import bisq.security.keys.KeyGeneration;
import bisq.security.keys.PubKey;
import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.classic.spi.ThrowableProxyUtil;
import ch.qos.logback.core.read.ListAppender;
import com.google.protobuf.Message;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Isolated;
import org.slf4j.LoggerFactory;

import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * A message which the service does not send is logged by its type and ID only: a trade message can carry the payment
 * account data of the user or the bytes of a deposit PSBT.
 */
@Isolated("Captures the log of ConfidentialMessageService")
class ConfidentialMessageServiceLoggingTest {
    private static final String PRIVATE_VALUE = "private-sentinel-value";
    private static final String MESSAGE_ID = "message-id-of-the-test";

    private final Logger logger = (Logger) LoggerFactory.getLogger(ConfidentialMessageService.class);
    private final ListAppender<ILoggingEvent> appender = new ListAppender<>();
    private final KeyPair receiverKeyPair = KeyGeneration.generateDefaultEcKeyPair();
    private final KeyPair senderKeyPair = KeyGeneration.generateDefaultEcKeyPair();
    private ConfidentialMessageService service;
    private Level levelBefore;

    @BeforeEach
    void setUp() {
        appender.start();
        logger.addAppender(appender);
        // Every level, so that a debug or trace line with the whole message fails the test too
        levelBefore = logger.getLevel();
        logger.setLevel(Level.TRACE);
        // Without a node of the sender the service stores the message in the mailbox
        service = new ConfidentialMessageService(mock(NodesById.class),
                mock(KeyBundleService.class),
                Optional.empty(),
                Optional.empty());
    }

    @AfterEach
    void tearDown() {
        logger.setLevel(levelBefore);
        logger.detachAppender(appender);
        appender.stop();
    }

    // The shutdown can start while the message is encrypted for the mailbox, between the two checks of the shutdown.
    // The test message starts it at its serialization. ConfidentialMessageService.shutdown would also stop the static
    // executor of the service for the other tests of this JVM, so the test sets only the flag of the shutdown.
    @Test
    void aMessageIgnoredAtTheShutdownIsLoggedWithoutItsContent() {
        PrivateMailboxMessage message = new PrivateMailboxMessage(this::startShutdown);

        SendConfidentialMessageResult result = send(message);

        assertEquals(MessageDeliveryStatus.FAILED, result.getMessageDeliveryStatus());
        assertTrue(message.serialized);
        assertLoggedWithoutPrivateValue("We started already the shutdown process", "PrivateMailboxMessage with ID "
                + MESSAGE_ID);
    }

    @Test
    void aMessageWhichIsNoMailboxMessageIsLoggedWithoutItsContent() {
        SendConfidentialMessageResult result = send(new PrivateMessage());

        assertEquals(MessageDeliveryStatus.FAILED, result.getMessageDeliveryStatus());
        assertFalse(result.getErrorMsg().orElseThrow().contains(PRIVATE_VALUE));
        assertLoggedWithoutPrivateValue("message is not type of MailboxMessage", "PrivateMessage with ID " + MESSAGE_ID);
    }

    // A message without an ID of its own is named by its type only
    @Test
    void aMessageWithoutAnAckIdIsLoggedByItsTypeOnly() {
        SendConfidentialMessageResult result = send(new PlainPrivateMessage());

        assertEquals(MessageDeliveryStatus.FAILED, result.getMessageDeliveryStatus());
        assertLoggedWithoutPrivateValue("message is not type of MailboxMessage", "message=PlainPrivateMessage");
        String line = appender.list.stream()
                .map(ILoggingEvent::getFormattedMessage)
                .filter(message -> message.contains("message is not type of MailboxMessage"))
                .findFirst()
                .orElseThrow();
        assertTrue(line.endsWith("message=PlainPrivateMessage"), line);
    }

    private SendConfidentialMessageResult send(EnvelopePayloadMessage message) {
        NetworkId receiverNetworkId = mock(NetworkId.class);
        when(receiverNetworkId.getAddresses()).thenReturn("127.0.0.1:9999");
        return service.send(message,
                receiverNetworkId,
                Address.from("127.0.0.1", 9999),
                new PubKey(receiverKeyPair.getPublic(), "receiver-key-id"),
                senderKeyPair,
                mock(NetworkId.class));
    }

    private void startShutdown() {
        try {
            Field isShutdownInProgress = ConfidentialMessageService.class.getDeclaredField("isShutdownInProgress");
            isShutdownInProgress.setAccessible(true);
            isShutdownInProgress.setBoolean(service, true);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    private void assertLoggedWithoutPrivateValue(String logLine, String description) {
        ILoggingEvent event = appender.list.stream()
                .filter(e -> e.getFormattedMessage().contains(logLine))
                .findFirst()
                .orElseThrow(() -> new AssertionError("No log line containing: " + logLine));
        assertTrue(event.getFormattedMessage().contains(description), event.getFormattedMessage());
        for (ILoggingEvent logged : appender.list) {
            assertFalse(logged.getFormattedMessage().contains(PRIVATE_VALUE), logged.getFormattedMessage());
            if (logged.getThrowableProxy() != null) {
                String stackTrace = ThrowableProxyUtil.asString(logged.getThrowableProxy());
                assertFalse(stackTrace.contains(PRIVATE_VALUE), stackTrace);
            }
        }
    }

    private static class PlainPrivateMessage implements EnvelopePayloadMessage {
        @Override
        public byte[] serialize() {
            return PRIVATE_VALUE.getBytes(StandardCharsets.UTF_8);
        }

        @Override
        public bisq.network.protobuf.EnvelopePayloadMessage.Builder getBuilder(boolean serializeForHash) {
            throw new UnsupportedOperationException();
        }

        @Override
        public Message.Builder getValueBuilder(boolean serializeForHash) {
            throw new UnsupportedOperationException();
        }

        @Override
        public void verify() {
        }

        @Override
        public String toString() {
            return getClass().getSimpleName() + "{accountData=" + PRIVATE_VALUE + "}";
        }
    }

    private static class PrivateMessage extends PlainPrivateMessage implements AckRequestingMessage {
        @Override
        public String getAckRequestingMessageId() {
            return MESSAGE_ID;
        }

        @Override
        public NetworkId getSender() {
            return mock(NetworkId.class);
        }

        @Override
        public NetworkId getReceiver() {
            return mock(NetworkId.class);
        }
    }

    private static final class PrivateMailboxMessage extends PrivateMessage implements MailboxMessage {
        private final Runnable onSerialize;
        private boolean serialized;

        private PrivateMailboxMessage(Runnable onSerialize) {
            this.onSerialize = onSerialize;
        }

        @Override
        public byte[] serialize() {
            serialized = true;
            onSerialize.run();
            return super.serialize();
        }

        @Override
        public MetaData getMetaData() {
            return new MetaData(PrivateMailboxMessage.class.getSimpleName());
        }
    }
}

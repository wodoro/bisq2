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

import bisq.common.network.TransportType;
import bisq.common.observable.Observable;
import bisq.common.observable.map.ObservableHashMap;
import bisq.network.NetworkService;
import bisq.network.identity.NetworkId;
import bisq.network.p2p.node.Node;
import bisq.network.p2p.services.confidential.ack.AckRequestingMessage;
import bisq.network.p2p.services.confidential.ack.MessageDeliveryStatus;
import bisq.network.p2p.services.confidential.ack.MessageDeliveryStatusService;
import bisq.persistence.Persistence;
import bisq.persistence.PersistenceService;
import bisq.security.keys.KeyGeneration;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.security.KeyPair;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.after;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * A message of a banned sender or to a banned receiver is not sent again, as the first send refuses it too
 * (TradeMessageSender, the private chat services). The entry stays, as a ban can be mistaken, and the refusal does not
 * use up the resends, so the message goes out once the ban has ended while it has an automatic resend left and is not
 * expired.
 */
class ResendMessageServiceBanTest {
    private static final String MESSAGE_ID = "resend-ban-message";
    private static final String PENDING_MESSAGE_ID = "resend-ban-pending-message";
    private static final long SHORT_INTERVAL_MS = 50;
    // ResendMessageData.MAX_AGE
    private static final long MAX_AGE_MS = TimeUnit.DAYS.toMillis(2);

    private final Set<NetworkId> banned = ConcurrentHashMap.newKeySet();
    // Refused checks of the timers, counted on their threads
    private final AtomicInteger refusals = new AtomicInteger();
    private PersistenceService persistenceService;
    private NetworkService networkService;
    private ResendMessageService service;
    private ResendMessageService timerService;
    private AckRequestingMessage message;
    private NetworkId sender;
    private NetworkId receiver;

    @BeforeEach
    void setUp() {
        @SuppressWarnings("unchecked")
        Persistence<ResendMessageStore> persistence = mock(Persistence.class);
        when(persistence.persistAsync(any())).thenReturn(CompletableFuture.completedFuture(null));
        persistenceService = mock(PersistenceService.class);
        when(persistenceService.getOrCreatePersistence(any(), any(), any(ResendMessageStore.class)))
                .thenReturn(persistence);
        networkService = mock(NetworkService.class);
        service = new ResendMessageService(persistenceService, networkService,
                mock(MessageDeliveryStatusService.class));
        service.setBanCheck(banned::contains);
        sender = mock(NetworkId.class);
        receiver = mock(NetworkId.class);
        message = mock(AckRequestingMessage.class);
        when(message.getAckRequestingMessageId()).thenReturn(MESSAGE_ID);
        service.registerResendMessageData(new ResendMessageData(message,
                receiver,
                KeyGeneration.generateDefaultEcKeyPair(),
                sender,
                MessageDeliveryStatus.FAILED,
                System.currentTimeMillis()));
    }

    @AfterEach
    void tearDown() {
        service.shutdown();
        if (timerService != null) {
            timerService.shutdown();
        }
    }

    @Test
    void aFailedMessageIsSentAgainWhileNeitherSideIsBanned() {
        assertThat(service.canManuallyResendMessage(MESSAGE_ID)).isTrue();

        service.manuallyResendMessage(MESSAGE_ID);

        verify(networkService).confidentialSend(any(), eq(receiver), any());
    }

    @Test
    void aMessageToABannedReceiverIsNotSentAgain() {
        banned.add(receiver);

        service.manuallyResendMessage(MESSAGE_ID);

        verify(networkService, never()).confidentialSend(any(), any(), any());
        assertThat(service.canManuallyResendMessage(MESSAGE_ID)).isFalse();
    }

    @Test
    void aMessageOfABannedSenderIsNotSentAgain() {
        banned.add(sender);

        service.manuallyResendMessage(MESSAGE_ID);

        verify(networkService, never()).confidentialSend(any(), any(), any());
        assertThat(service.canManuallyResendMessage(MESSAGE_ID)).isFalse();
    }

    // More refused attempts than the resend limit, then the ban ends
    @Test
    void refusedResendsDoNotUseUpTheResendsAndTheMessageGoesOutAfterTheBan() {
        banned.add(receiver);
        for (int i = 0; i < 5; i++) {
            service.manuallyResendMessage(MESSAGE_ID);
        }
        // A later check is armed, so that the message goes out after the ban without a restart or a click
        assertThat(service.getSchedulerByMessageId()).containsKey(MESSAGE_ID);

        banned.clear();
        assertThat(service.canManuallyResendMessage(MESSAGE_ID)).isTrue();
        service.manuallyResendMessage(MESSAGE_ID);

        verify(networkService, times(1)).confidentialSend(any(), eq(receiver), any());
    }

    // The check under a ban makes automatic resends only, so none is armed for a message which used them up before the
    // ban. The user can still send it by hand once the ban has ended.
    @Test
    void underABanNoCheckIsArmedForAMessageWhichUsedUpItsAutomaticResends() {
        service.manuallyResendMessage(MESSAGE_ID);
        service.manuallyResendMessage(MESSAGE_ID);
        banned.add(receiver);

        service.manuallyResendMessage(MESSAGE_ID);

        assertThat(service.getSchedulerByMessageId()).doesNotContainKey(MESSAGE_ID);
        banned.clear();
        assertThat(service.canManuallyResendMessage(MESSAGE_ID)).isTrue();
        service.manuallyResendMessage(MESSAGE_ID);
        verify(networkService, times(3)).confidentialSend(any(), eq(receiver), any());
    }

    // The path the node takes by itself: a FAILED status arms the resend, and its check under the ban arms the next one
    @Test
    void theAutomaticResendWaitsForTheEndOfTheBanAndThenSendsTheMessage() {
        banned.add(receiver);
        startTimers(0);

        waitUntil(() -> refusals.get() >= 3, "three refused checks");
        verify(networkService, never()).confidentialSend(any(), any(), any());

        banned.clear();
        verify(networkService, timeout(5000)).confidentialSend(any(), eq(receiver), any());
    }

    // The checks stop once the message is expired (2 days after it was created), so a ban which outlasts the age of
    // the message drops it for good
    @Test
    void aMessageWhichExpiresWhileItsReceiverIsBannedIsNotSentAfterTheBan() {
        banned.add(receiver);
        startTimers(MAX_AGE_MS - 1000);

        waitUntil(() -> refusals.get() >= 1, "a refused check");
        waitUntilNoFurtherCheck();
        banned.clear();

        verify(networkService, after(500).never()).confidentialSend(any(), any(), any());
        assertThat(timerService.canManuallyResendMessage(MESSAGE_ID)).isFalse();
    }

    // After a start, the pass over the failed messages which have no timer (a FAILED status from before the start, which
    // no status change reports) meets the ban, arms the next check and sends the message once the ban has ended
    @Test
    void theResendOfTheFailedMessagesAfterAStartWaitsForTheEndOfTheBan() {
        banned.add(receiver);
        Observable<Node.State> nodeState = new Observable<>(Node.State.STARTING);
        when(networkService.getDefaultNodeStateByTransportType()).thenReturn(Map.of(TransportType.CLEAR, nodeState));
        // No status is reported, so only the pass after the start reaches the message
        MessageDeliveryStatusService messageDeliveryStatusService = mock(MessageDeliveryStatusService.class);
        when(messageDeliveryStatusService.getMessageDeliveryStatusByMessageId()).thenReturn(new ObservableHashMap<>());
        createTimerService(messageDeliveryStatusService, 0);
        assertThat(timerService.getSchedulerByMessageId()).doesNotContainKey(MESSAGE_ID);

        nodeState.set(Node.State.RUNNING);

        // The ban check counts the refusal before the refused resend arms the next check, so the test waits for both
        waitUntil(() -> refusals.get() >= 1, "the refused check of the pass after the start");
        waitUntil(() -> timerService.getSchedulerByMessageId().containsKey(MESSAGE_ID), "the next check armed");
        verify(networkService, never()).confidentialSend(any(), any(), any());

        banned.clear();
        verify(networkService, timeout(5000)).confidentialSend(any(), eq(receiver), any());
    }

    // The node stores its pending messages in the mailbox at shutdown (BisqEasyService), which would deliver during the
    // ban what no resend sends; the message stays and is checked again after the next start
    @Test
    void thePendingMessagesForTheMailboxAtShutdownLeaveOutAMessageWhileItsSenderOrReceiverIsBanned() {
        registerPendingMessage();
        assertThat(service.getPendingResendMessageDataSet()).extracting(ResendMessageData::getId)
                .containsExactly(PENDING_MESSAGE_ID);

        banned.add(receiver);
        assertThat(service.getPendingResendMessageDataSet()).isEmpty();
        banned.clear();
        banned.add(sender);
        assertThat(service.getPendingResendMessageDataSet()).isEmpty();

        banned.clear();
        assertThat(service.getPendingResendMessageDataSet()).extracting(ResendMessageData::getId)
                .containsExactly(PENDING_MESSAGE_ID);
    }

    // A resend which runs while the node shuts down, as a timer task on its own thread can: the shutdown comes during
    // the ban check, after the check at the entry of the resend. Nothing is sent and no check is armed after it
    @Test
    void aResendWhichMeetsTheShutdownSendsNothingAndArmsNoCheck() {
        service.setBanCheck(networkId -> {
            service.shutdown();
            return false;
        });

        service.manuallyResendMessage(MESSAGE_ID);

        verify(networkService, never()).confidentialSend(any(), any(), any());
        assertThat(service.getSchedulerByMessageId()).isEmpty();
    }

    @Test
    void aResendHeldByABanWhichMeetsTheShutdownArmsNoCheck() {
        service.setBanCheck(networkId -> {
            service.shutdown();
            return true;
        });

        service.manuallyResendMessage(MESSAGE_ID);

        verify(networkService, never()).confidentialSend(any(), any(), any());
        assertThat(service.getSchedulerByMessageId()).isEmpty();
    }

    // A second service with short timer intervals, whose message of the given age turns FAILED as the delivery status
    // service reports. The age is applied right before the message is registered, after its key pair exists.
    private void startTimers(long messageAgeMs) {
        ObservableHashMap<String, Observable<MessageDeliveryStatus>> statusByMessageId = new ObservableHashMap<>();
        MessageDeliveryStatusService messageDeliveryStatusService = mock(MessageDeliveryStatusService.class);
        when(messageDeliveryStatusService.getMessageDeliveryStatusByMessageId()).thenReturn(statusByMessageId);
        createTimerService(messageDeliveryStatusService, messageAgeMs);
        statusByMessageId.put(MESSAGE_ID, new Observable<>(MessageDeliveryStatus.FAILED));
    }

    // A service with short timer intervals and a FAILED message of the given age, registered after its key pair exists
    private void createTimerService(MessageDeliveryStatusService messageDeliveryStatusService, long messageAgeMs) {
        timerService = new ResendMessageService(persistenceService, networkService, messageDeliveryStatusService,
                SHORT_INTERVAL_MS, SHORT_INTERVAL_MS, SHORT_INTERVAL_MS);
        timerService.setBanCheck(networkId -> {
            boolean isBanned = banned.contains(networkId);
            if (isBanned) {
                refusals.incrementAndGet();
            }
            return isBanned;
        });
        timerService.initialize();
        KeyPair senderKeyPair = KeyGeneration.generateDefaultEcKeyPair();
        timerService.registerResendMessageData(new ResendMessageData(message,
                receiver,
                senderKeyPair,
                sender,
                MessageDeliveryStatus.FAILED,
                System.currentTimeMillis() - messageAgeMs));
    }

    private void registerPendingMessage() {
        AckRequestingMessage pending = mock(AckRequestingMessage.class);
        when(pending.getAckRequestingMessageId()).thenReturn(PENDING_MESSAGE_ID);
        service.registerResendMessageData(new ResendMessageData(pending,
                receiver,
                KeyGeneration.generateDefaultEcKeyPair(),
                sender,
                MessageDeliveryStatus.SENT,
                System.currentTimeMillis()));
    }

    private static void waitUntil(BooleanSupplier condition, String description) {
        long deadline = System.currentTimeMillis() + 5000;
        while (!condition.getAsBoolean()) {
            assertThat(System.currentTimeMillis()).as("waiting for %s", description).isLessThan(deadline);
            sleep(10);
        }
    }

    // No check during 10 timer intervals
    private void waitUntilNoFurtherCheck() {
        long deadline = System.currentTimeMillis() + 5000;
        while (true) {
            int before = refusals.get();
            sleep(10 * SHORT_INTERVAL_MS);
            if (refusals.get() == before) {
                return;
            }
            assertThat(System.currentTimeMillis()).as("waiting for the checks to stop").isLessThan(deadline);
        }
    }

    private static void sleep(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }
}

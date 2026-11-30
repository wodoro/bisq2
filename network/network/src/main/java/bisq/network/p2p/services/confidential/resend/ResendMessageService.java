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

import bisq.common.observable.Observable;
import bisq.common.observable.Pin;
import bisq.common.observable.map.HashMapObserver;
import bisq.common.timer.Scheduler;
import bisq.network.NetworkService;
import bisq.network.identity.NetworkId;
import bisq.network.identity.NetworkIdWithKeyPair;
import bisq.network.p2p.node.Node;
import bisq.network.p2p.services.confidential.ack.MessageDeliveryStatus;
import bisq.network.p2p.services.confidential.ack.MessageDeliveryStatusService;
import bisq.persistence.DbSubDirectory;
import bisq.persistence.Persistence;
import bisq.persistence.RateLimitedPersistenceClient;
import bisq.persistence.PersistenceService;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.extern.slf4j.Slf4j;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Predicate;
import java.util.stream.Collectors;

@Slf4j
@Getter
public class ResendMessageService extends RateLimitedPersistenceClient<ResendMessageStore> {
    private static final long RESEND_INTERVAL = TimeUnit.MINUTES.toMillis(2);
    private static final long RESEND_ON_FAILURE_INTERVAL = TimeUnit.SECONDS.toMillis(15);
    private static final int MAX_AUTO_RESENDS = 2;
    private static final int MAX_MANUAL_RESENDS = 3;
    private static final long RESEND_FAILED_MESSAGES_AFTER_START_DELAY = TimeUnit.SECONDS.toMillis(10);

    private final ResendMessageStore persistableStore = new ResendMessageStore();
    private final Persistence<ResendMessageStore> persistence;
    private final NetworkService networkService;
    private final MessageDeliveryStatusService messageDeliveryStatusService;
    private final Map<String, Pin> messageDeliveryStatusPinByMessageId = new HashMap<>();
    // Written from the status observers, the resend timers and the user thread of a manual resend
    private final Map<String, Scheduler> schedulerByMessageId = new ConcurrentHashMap<>();
    private final Set<Pin> nodeStatePins = new HashSet<>();
    @Nullable
    private Pin messageDeliveryStatusByMessageIdPin;
    @Nullable
    private Scheduler resendMessageAllFailedMessagesScheduler;
    private volatile boolean isShutdown;
    // The network layer does not know user profiles, so the user layer sets the check of a ban
    private volatile Predicate<NetworkId> isBanned = networkId -> false;
    // Messages whose resend a ban refused since the last resend, so that only the first refusal logs at info
    @Getter(AccessLevel.NONE)
    private final Set<String> messageIdsHeldByBan = ConcurrentHashMap.newKeySet();

    @Getter(AccessLevel.NONE)
    private final long resendInterval;
    @Getter(AccessLevel.NONE)
    private final long resendOnFailureInterval;
    @Getter(AccessLevel.NONE)
    private final long resendFailedMessagesAfterStartDelay;

    public ResendMessageService(PersistenceService persistenceService,
                                NetworkService networkService,
                                MessageDeliveryStatusService messageDeliveryStatusService) {
        this(persistenceService, networkService, messageDeliveryStatusService,
                RESEND_INTERVAL, RESEND_ON_FAILURE_INTERVAL, RESEND_FAILED_MESSAGES_AFTER_START_DELAY);
    }

    // Tests run the timers with short intervals
    ResendMessageService(PersistenceService persistenceService,
                         NetworkService networkService,
                         MessageDeliveryStatusService messageDeliveryStatusService,
                         long resendInterval,
                         long resendOnFailureInterval,
                         long resendFailedMessagesAfterStartDelay) {

        persistence = persistenceService.getOrCreatePersistence(this, DbSubDirectory.PRIVATE, persistableStore);
        this.networkService = networkService;
        this.messageDeliveryStatusService = messageDeliveryStatusService;
        this.resendInterval = resendInterval;
        this.resendOnFailureInterval = resendOnFailureInterval;
        this.resendFailedMessagesAfterStartDelay = resendFailedMessagesAfterStartDelay;
    }

    @Override
    public ResendMessageStore prunePersisted(ResendMessageStore persisted) {
        Map<String, ResendMessageData> pruned = persisted.getResendMessageDataByMessageId().entrySet().stream()
                .filter(e -> !e.getValue().isExpired())
                .collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue));
        return new ResendMessageStore(pruned, persisted.getNumResendsByMessageId());
    }

    public void initialize() {
        messageDeliveryStatusByMessageIdPin = messageDeliveryStatusService.getMessageDeliveryStatusByMessageId().addObserver(
                new HashMapObserver<>() {
                    @Override
                    public void put(String messageId, Observable<MessageDeliveryStatus> status) {
                        addMessageDeliveryStatusObserver(messageId);
                    }

                    @Override
                    public void putAll(Map<? extends String, ? extends Observable<MessageDeliveryStatus>> map) {
                        map.forEach((key, value) -> addMessageDeliveryStatusObserver(key));
                    }

                    @Override
                    public void remove(Object messageId) {
                    }

                    @Override
                    public void clear() {
                    }
                });

        networkService.getDefaultNodeStateByTransportType().forEach((key, value) -> {
            Pin pin = value.addObserver(state -> {
                if (state == Node.State.RUNNING) {
                    if (resendMessageAllFailedMessagesScheduler != null) {
                        resendMessageAllFailedMessagesScheduler.stop();
                    }

                    // We get messages with CONNECTING, SENT or TRY_ADD_TO_MAILBOX converted to FAILED and thus
                    // get a resend triggered. After 1 sec after init we get the state update and a 15 sec scheduler
                    // for resend gets started. We delay here 10 sec. and filter out those which got already scheduled.
                    // For messages which have been in FAILED and no change got triggered we run the resend if the
                    // MAX_RESENDS has not got exceeded.
                    resendMessageAllFailedMessagesScheduler = Scheduler.run(this::resendMessageAllFailedMessages)
                            .host(this)
                            .runnableName("resendMessageAllFailedMessages")
                            .after(resendFailedMessagesAfterStartDelay);
                }
            });
            nodeStatePins.add(pin);
        });
    }

    public void shutdown() {
        if (isShutdown) {
            return;
        }
        isShutdown = true;
        if (resendMessageAllFailedMessagesScheduler != null) {
            resendMessageAllFailedMessagesScheduler.stop();
            resendMessageAllFailedMessagesScheduler = null;
        }
        if (messageDeliveryStatusByMessageIdPin != null) {
            messageDeliveryStatusByMessageIdPin.unbind();
            messageDeliveryStatusByMessageIdPin = null;
        }
        messageDeliveryStatusPinByMessageId.values().forEach(Pin::unbind);
        messageDeliveryStatusPinByMessageId.clear();
        nodeStatePins.forEach(Pin::unbind);
        nodeStatePins.clear();
        // Clone to avoid ConcurrentModificationException
        List<Scheduler> schedulers = new ArrayList<>(schedulerByMessageId.values());
        schedulers.forEach(Scheduler::stop);
        schedulerByMessageId.clear();
    }


    /* --------------------------------------------------------------------- */
    // API
    /* --------------------------------------------------------------------- */

    /**
     * Sets the check whether a network ID belongs to a profile which a moderator banned. No message is sent again while
     * its sender or its receiver is banned (docs/specifications/network/confidential-messages.md rule 6). Without this
     * call no network ID counts as banned, which fits only a node without user profiles.
     */
    public void setBanCheck(Predicate<NetworkId> isBanned) {
        this.isBanned = Objects.requireNonNull(isBanned, "isBanned");
    }

    public void registerResendMessageData(ResendMessageData resendMessageData) {
        if (isShutdown) {
            return;
        }
        String messageId = resendMessageData.getId();
        getResendMessageDataByMessageId().putIfAbsent(messageId, resendMessageData);
        messageDeliveryStatusService.applyMessageDeliveryStatus(messageId, resendMessageData.getMessageDeliveryStatus().get());
    }

    public void manuallyResendMessage(String messageId) {
        if (isShutdown) {
            return;
        }
        findResendMessageData(messageId).ifPresent(data -> resendMessage(data, MAX_MANUAL_RESENDS));
    }

    public boolean canManuallyResendMessage(String messageId) {
        return hasResendLeft(messageId, MAX_MANUAL_RESENDS) &&
                findResendMessageData(messageId).filter(data -> !isSenderOrReceiverBanned(data)).isPresent();
    }

    /**
     * The pending messages which the node stores in the mailbox at shutdown. A message whose sender or receiver is
     * banned is left out, as no resend sends it during the ban; it stays and is checked again after the next start.
     */
    public Set<ResendMessageData> getPendingResendMessageDataSet() {
        return getResendMessageDataByMessageId().values().stream()
                .filter(e -> e.getMessageDeliveryStatus().get().isPending())
                .filter(e -> !isSenderOrReceiverBanned(e))
                .collect(Collectors.toSet());
    }


    /* --------------------------------------------------------------------- */
    // Private
    /* --------------------------------------------------------------------- */

    private void resendMessage(ResendMessageData data, int maxResends) {
        String messageId = data.getId();
        if (isSenderOrReceiverBanned(data)) {
            // Neither counted nor dropped: a ban can be mistaken, and the receiver holds the messages of a banned
            // trade peer until the ban ends. The later check makes an automatic resend, so it is armed only while one
            // is left; it sends the message once the ban has ended.
            if (messageIdsHeldByBan.add(messageId)) {
                log.info("Do not resend message with ID {} while its sender or its receiver is banned", messageId);
            } else {
                log.debug("Do not resend message with ID {} while its sender or its receiver is banned", messageId);
            }
            if (!data.isExpired() && hasResendLeft(messageId, MAX_AUTO_RESENDS)) {
                restartResendTimer(data, resendInterval);
            } else {
                messageIdsHeldByBan.remove(messageId);
            }
            return;
        }
        // A timer task runs on its own thread and can meet the shutdown; checked after the ban check, right before
        // the send
        if (isShutdown) {
            return;
        }
        messageIdsHeldByBan.remove(messageId);
        if (!hasResendLeft(messageId, maxResends)) {
            log.warn("Do not resend message with ID {} because we have already sent {} times", messageId, maxResends);
            return;
        }
        getNumResendsByMessageId().putIfAbsent(messageId, new AtomicInteger(1));
        getNumResendsByMessageId().get(messageId).getAndIncrement();
        persist();

        log.info("Resending message with ID {}; status={}", messageId, data.getMessageDeliveryStatus());
        NetworkIdWithKeyPair senderNetworkIdWithKeyPair = new NetworkIdWithKeyPair(data.getSenderNetworkId(), data.getSenderKeyPair());
        networkService.confidentialSend(data.getEnvelopePayloadMessage(),
                data.getReceiverNetworkId(),
                senderNetworkIdWithKeyPair);
    }

    // The counter of a message starts at 1 with its first resend
    private boolean hasResendLeft(String messageId, int maxResends) {
        return Optional.ofNullable(getNumResendsByMessageId().get(messageId))
                .map(AtomicInteger::get)
                .orElse(1) <= maxResends;
    }

    private boolean isSenderOrReceiverBanned(ResendMessageData data) {
        return isBanned.test(data.getSenderNetworkId()) || isBanned.test(data.getReceiverNetworkId());
    }

    private void addMessageDeliveryStatusObserver(String messageId) {
        Observable<MessageDeliveryStatus> messageDeliveryStatus = messageDeliveryStatusService.getMessageDeliveryStatusByMessageId().get(messageId);
        if (messageDeliveryStatus == null) {
            return;
        }

        findResendMessageData(messageId).ifPresent(resendMessageData -> {
            Optional.ofNullable(messageDeliveryStatusPinByMessageId.get(messageId)).ifPresent(Pin::unbind);
            Pin pin = messageDeliveryStatus.addObserver(status -> {
                // Update our status
                resendMessageData.getMessageDeliveryStatus().set(status);

                switch (status) {
                    case CONNECTING:
                    case SENT:
                    case TRY_ADD_TO_MAILBOX:
                        restartResendTimer(resendMessageData, resendInterval);
                        break;

                    case FAILED:
                        restartResendTimer(resendMessageData, resendOnFailureInterval);
                        break;

                    case ADDED_TO_MAILBOX:
                        // We get the ADDED_TO_MAILBOX state once we have broadcast successfully after the
                        // TRY_ADD_TO_MAILBOX state was set.
                        // We do not try to resend as it's in the mailbox system. Though we keep the data in case
                        // we want to resend later manually in case the peer never received it.
                        stopResendTimer(resendMessageData);
                        break;
                    case ACK_RECEIVED:
                    case MAILBOX_MSG_RECEIVED:
                        stopResendTimer(resendMessageData);
                        getResendMessageDataByMessageId().remove(messageId);
                        getNumResendsByMessageId().remove(messageId);
                        messageIdsHeldByBan.remove(messageId);
                        Optional.ofNullable(messageDeliveryStatusPinByMessageId.get(messageId)).ifPresent(Pin::unbind);
                        messageDeliveryStatusPinByMessageId.remove(messageId);
                        break;
                }
                persist();
            });
            messageDeliveryStatusPinByMessageId.put(messageId, pin);
        });
    }

    private Optional<ResendMessageData> findResendMessageData(String messageId) {
        return getResendMessageDataByMessageId().entrySet().stream()
                .filter(entry -> entry.getKey().equals(messageId))
                .filter(entry -> !entry.getValue().isExpired())
                .map(Map.Entry::getValue)
                .filter(data -> data.getId().equals(messageId))
                .findAny();
    }

    private void resendMessageAllFailedMessages() {
        if (isShutdown) {
            return;
        }
        getResendMessageDataByMessageId().values().stream()
                .filter(e -> !schedulerByMessageId.containsKey(e.getId())) // If we have a resend scheduled we skip it
                .filter(e -> !e.getMessageDeliveryStatus().get().isReceived() &&
                        e.getMessageDeliveryStatus().get() != MessageDeliveryStatus.ADDED_TO_MAILBOX)
                .forEach(data -> resendMessage(data, MAX_AUTO_RESENDS));
    }

    private void restartResendTimer(ResendMessageData resendMessageData, long interval) {
        if (isShutdown) {
            return;
        }
        String messageId = resendMessageData.getId();
        log.debug("restartResendTimer {}; status={}", messageId, resendMessageData.getMessageDeliveryStatus());
        if (resendMessageData.getMessageDeliveryStatus().get().isReceived() ||
                resendMessageData.getMessageDeliveryStatus().get() == MessageDeliveryStatus.ADDED_TO_MAILBOX) {
            stopResendTimer(resendMessageData);
            log.warn("We got called startResendTimer with an unexpected messageDeliveryStatus: {}",
                    resendMessageData.getMessageDeliveryStatus());
            return;
        }
        Scheduler scheduler = Scheduler.run(() -> resendMessage(resendMessageData, MAX_AUTO_RESENDS))
                .host(this)
                .runnableName("resendMessage");
        // Replaced in one step, so that two concurrent restarts leave one live timer. It starts once it is in the map,
        // so that a re-arm from its own run replaces it and is not replaced by it.
        Optional.ofNullable(schedulerByMessageId.put(messageId, scheduler)).ifPresent(Scheduler::stop);
        scheduler.after(interval);
        // A shutdown between the check above and the put cleared the map before this timer was in it
        if (isShutdown) {
            scheduler.stop();
            schedulerByMessageId.remove(messageId, scheduler);
        }
    }

    private void stopResendTimer(ResendMessageData resendMessageData) {
        if (isShutdown) {
            return;
        }
        Optional.ofNullable(schedulerByMessageId.remove(resendMessageData.getId())).ifPresent(Scheduler::stop);
    }

    private Map<String, AtomicInteger> getNumResendsByMessageId() {
        return persistableStore.getNumResendsByMessageId();
    }

    private Map<String, ResendMessageData> getResendMessageDataByMessageId() {
        return persistableStore.getResendMessageDataByMessageId();
    }
}

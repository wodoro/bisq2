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

package bisq.chat.mu_sig.open_trades;

import bisq.chat.ChatChannelDomain;
import bisq.chat.ChatMessage;
import bisq.chat.ChatMessageType;
import bisq.chat.priv.PendingTradeChatMessages;
import bisq.common.data.ByteArray;
import bisq.network.NetworkService;
import bisq.network.identity.NetworkId;
import bisq.offer.mu_sig.MuSigOffer;
import bisq.persistence.DbSubDirectory;
import bisq.persistence.PersistableStore;
import bisq.persistence.Persistence;
import bisq.persistence.PersistenceService;
import bisq.security.SignatureUtil;
import bisq.security.keys.KeyGeneration;
import bisq.user.UserService;
import bisq.user.banned.BannedUserService;
import bisq.user.contact_list.ContactListService;
import bisq.user.identity.UserIdentity;
import bisq.user.identity.UserIdentityService;
import bisq.user.profile.UserProfile;
import bisq.user.profile.UserProfileService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;

import java.lang.management.ManagementFactory;
import java.lang.management.ThreadInfo;
import java.security.GeneralSecurityException;
import java.security.KeyPair;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Rules 1, 5 and 7 of docs/specifications/chat/private-channel-membership.md and rule 4 of
 * docs/specifications/trade/pending-trade-messages.md for the MuSig trade chat.
 */
class MuSigOpenTradeChannelServiceTest {
    private static final String MAKER_PROFILE_ID = "1111111111111111111111111111111111111111";
    private static final String TAKER_PROFILE_ID = "2222222222222222222222222222222222222222";
    private static final String THIRD_USER_PROFILE_ID = "3333333333333333333333333333333333333333";
    private static final String OTHER_OWN_PROFILE_ID = "4444444444444444444444444444444444444444";
    private static final String TRADE_ID = "tradeId";
    private static final Map<String, KeyPair> KEY_PAIRS = new ConcurrentHashMap<>();

    private MuSigOpenTradeChannelService service;
    private NetworkService networkService;
    private UserIdentity makerIdentity;
    private UserProfile taker;
    private UserProfile thirdUser;

    @BeforeEach
    @SuppressWarnings({"unchecked", "rawtypes"})
    void setUp() {
        PersistenceService persistenceService = mock(PersistenceService.class);
        Persistence persistence = mock(Persistence.class);
        when(persistenceService.getOrCreatePersistence(any(), any(DbSubDirectory.class), any(PersistableStore.class)))
                .thenReturn(persistence);
        when(persistence.persistAsync(any())).thenReturn(CompletableFuture.completedFuture(null));

        UserService userService = mock(UserService.class);
        when(userService.getUserIdentityService()).thenReturn(mock(UserIdentityService.class));
        when(userService.getUserProfileService()).thenReturn(mock(UserProfileService.class));
        when(userService.getBannedUserService()).thenReturn(mock(BannedUserService.class));
        when(userService.getContactListService()).thenReturn(mock(ContactListService.class));

        makerIdentity = mock(UserIdentity.class);
        when(makerIdentity.getId()).thenReturn(MAKER_PROFILE_ID);
        taker = userProfile(TAKER_PROFILE_ID);
        thirdUser = userProfile(THIRD_USER_PROFILE_ID);

        networkService = mock(NetworkService.class);
        service = new MuSigOpenTradeChannelService(persistenceService, networkService, userService);
    }

    @Test
    void messageOfThePeerIsAdded() {
        MuSigOpenTradeChannel channel = createChannel();
        MuSigOpenTradeMessage message = textMessage(taker, TRADE_ID, "message");

        service.onMessage(message);

        assertEquals(Set.of(message), channel.getChatMessages());
    }

    // The trade service can create the channel after the lookup of a message found none, and process the pending
    // messages before the message became pending. The message must still reach the channel
    // (rule 4 of docs/specifications/trade/pending-trade-messages.md).
    @Test
    void messageWhoseChannelIsCreatedWhileItBecomesPendingIsAdded() {
        MuSigOpenTradeChannel channel = createChannel();
        MuSigOpenTradeChannelService spiedService = spy(service);
        AtomicBoolean firstLookup = new AtomicBoolean(true);
        doAnswer(invocation -> firstLookup.getAndSet(false) ? Optional.empty() : invocation.callRealMethod())
                .when(spiedService).findChannel(any(ChatMessage.class));
        MuSigOpenTradeMessage message = textMessage(taker, TRADE_ID, "message");

        spiedService.onMessage(message);

        assertEquals(Set.of(message), channel.getChatMessages());
        assertEquals(0, spiedService.getNumPendingMessages());
    }

    // Two calls for one trade can overlap on different threads, for example two mediation requests of the traders. The
    // second call must get the channel of the first one, not a second channel which the set of channels does not keep.
    @Test
    void overlappingCallsForOneTradeGetTheSameChannel() throws Exception {
        MuSigOpenTradeChannelService spiedService = spy(service);
        AtomicReference<MuSigOpenTradeChannel> secondChannel = new AtomicReference<>();
        Thread second = new Thread(() -> secondChannel.set(spiedService.traderFindOrCreatesChannel(TRADE_ID,
                makerIdentity, taker, Optional.empty(), Optional.empty())), "second-call");
        AtomicBoolean firstLookup = new AtomicBoolean(true);
        doAnswer(invocation -> {
            Object result = invocation.callRealMethod();
            if (firstLookup.getAndSet(false)) {
                // The first call found no channel. The second call runs now, before the first one creates its channel.
                second.start();
                awaitFinishedOrWaitingFor(second, Thread.currentThread());
            }
            return result;
        }).when(spiedService).findChannelByTradeId(TRADE_ID);

        MuSigOpenTradeChannel firstChannel = spiedService.traderFindOrCreatesChannel(TRADE_ID,
                makerIdentity, taker, Optional.empty(), Optional.empty());
        second.join(10_000);

        assertFalse(second.isAlive());
        assertSame(firstChannel, secondChannel.get());
        assertEquals(Set.of(firstChannel), spiedService.getChannels().getUnmodifiableSet());
        assertSame(firstChannel, spiedService.findChannelByTradeId(TRADE_ID).orElseThrow());
    }

    // A leave removes the channel and tells the peer once. A second leave of the same channel, for example the
    // startup recovery of an interrupted close next to a leave of the user, finds nothing to remove and sends nothing
    @Test
    void aSecondLeaveOfTheSameChannelSendsNoSecondLeaveMessage() {
        UserIdentity me = MuSigOpenTradeMessageSenderSignatureTest.createUserIdentity("maker",
                KeyGeneration.generateDefaultEcKeyPair());
        UserProfile peer = MuSigOpenTradeMessageSenderSignatureTest.createUserIdentity("taker",
                KeyGeneration.generateDefaultEcKeyPair()).getUserProfile();
        when(networkService.confidentialSend(any(), any(), any()))
                .thenReturn(CompletableFuture.completedFuture(null));
        MuSigOpenTradeChannel channel = service.traderFindOrCreatesChannel(TRADE_ID, me, peer, Optional.empty(),
                Optional.empty());

        // The leave line names the user, which UserProfile reads from the static profile service
        UserProfileService userProfileService = mock(UserProfileService.class);
        when(userProfileService.evaluateUserName(any(), any())).thenReturn("maker");
        try (MockedStatic<UserProfileService> profileService = mockStatic(UserProfileService.class)) {
            profileService.when(UserProfileService::getInstance).thenReturn(userProfileService);
            service.leaveChannel(channel);
            service.leaveChannel(channel);
        }

        verify(networkService, times(1)).confidentialSend(any(), eq(peer.getNetworkId()), any());
        assertTrue(service.findChannelByTradeId(TRADE_ID).isEmpty());
    }

    // A line which the user writes carries the signature of its identity key, so that a dispute agent can check it
    @Test
    void aLineOfTheUserIsSignedWithItsIdentityKey() {
        UserIdentity me = MuSigOpenTradeMessageSenderSignatureTest.createUserIdentity("maker",
                KeyGeneration.generateDefaultEcKeyPair());
        UserIdentity peer = MuSigOpenTradeMessageSenderSignatureTest.createUserIdentity("taker",
                KeyGeneration.generateDefaultEcKeyPair());
        MuSigOpenTradeChannel channel = MuSigOpenTradeChannel.create(TRADE_ID, me,
                Set.of(me.getUserProfile(), peer.getUserProfile()), Optional.empty(), Optional.empty(),
                MuSigDisputeAgentType.NONE);

        MuSigOpenTradeMessage message = service.createAndGetNewPrivateChatMessage("message-1", channel,
                me.getUserProfile(), peer.getUserProfile(), "I paid", Optional.empty(), System.currentTimeMillis(), false,
                ChatMessageType.TEXT);

        assertTrue(message.getSenderSignature().isPresent());
        assertTrue(message.hasValidSenderSignature());
    }

    // In a channel with a dispute agent a line goes to each receiver as its own message with the same ID, signed
    // for that receiver. The copies stay one line in the sender's channel, as in the agent's channel which gets the
    // copy of the peer later. A line with the same ID but another text stays a line of its own, so a sender who says
    // one thing to the peer and another to the agent is seen
    @Test
    void theCopiesOfALineForEachReceiverOfAnAgentChannelAreOneLine() {
        UserIdentity me = MuSigOpenTradeMessageSenderSignatureTest.createUserIdentity("maker",
                KeyGeneration.generateDefaultEcKeyPair());
        UserProfile peer = MuSigOpenTradeMessageSenderSignatureTest.createUserIdentity("taker",
                KeyGeneration.generateDefaultEcKeyPair()).getUserProfile();
        UserProfile mediator = MuSigOpenTradeMessageSenderSignatureTest.createUserIdentity("mediator",
                KeyGeneration.generateDefaultEcKeyPair()).getUserProfile();
        MuSigOpenTradeChannel channel = MuSigOpenTradeChannel.create(TRADE_ID, me,
                Set.of(me.getUserProfile(), peer), Optional.of(mediator), Optional.empty(),
                MuSigDisputeAgentType.MEDIATOR);
        long date = System.currentTimeMillis();
        // The channel of a mediation holds earlier lines, so no copy carries the agents of a first message
        service.addMessage(service.createAndGetNewPrivateChatMessage("earlier", channel, me.getUserProfile(), peer,
                "earlier line", Optional.empty(), date - 1, false, ChatMessageType.TEXT), channel);

        MuSigOpenTradeMessage toPeer = service.createAndGetNewPrivateChatMessage("line", channel, me.getUserProfile(),
                peer, "I paid", Optional.empty(), date, false, ChatMessageType.TEXT);
        service.addMessage(toPeer, channel);
        MuSigOpenTradeMessage toMediator = service.createAndGetNewPrivateChatMessage("line", channel,
                me.getUserProfile(), mediator, "I paid", Optional.empty(), date, false, ChatMessageType.TEXT);
        service.addMessage(toMediator, channel);

        assertTrue(toPeer.hasValidSenderSignature());
        assertTrue(toMediator.hasValidSenderSignature());
        assertFalse(toPeer.getSenderSignature().equals(toMediator.getSenderSignature()));
        assertEquals(toPeer, toMediator);
        assertEquals(2, channel.getChatMessages().size());

        MuSigOpenTradeMessage otherText = service.createAndGetNewPrivateChatMessage("line", channel,
                me.getUserProfile(), mediator, "I did not pay", Optional.empty(), date, false, ChatMessageType.TEXT);
        assertFalse(toPeer.equals(otherText));
        service.addMessage(otherText, channel);
        assertEquals(3, channel.getChatMessages().size());
    }

    // Rule 7 of docs/specifications/chat/mu-sig-trade-chat-signature.md: the identity of a line is its signed
    // content. A requester can embed a genuine line of its peer several times, each copy changed only in fields which
    // the signature does not cover; every copy verifies, and the agent's channel keeps one line. The copies which the
    // peer signed for the agent and for the requester are one line too. Another text stays a line of its own
    @Test
    void copiesOfASignedLineWhichDifferOnlyInUnsignedFieldsAreOneLineInTheAgentsChannel()
            throws GeneralSecurityException {
        KeyPair peerKeyPair = KeyGeneration.generateDefaultEcKeyPair();
        UserProfile peer = MuSigOpenTradeMessageSenderSignatureTest.createUserIdentity("taker", peerKeyPair)
                .getUserProfile();
        UserProfile requester = MuSigOpenTradeMessageSenderSignatureTest.createUserIdentity("maker",
                KeyGeneration.generateDefaultEcKeyPair()).getUserProfile();
        UserIdentity mediator = MuSigOpenTradeMessageSenderSignatureTest.createUserIdentity("mediator",
                KeyGeneration.generateDefaultEcKeyPair());
        MuSigOpenTradeChannel agentChannel = service.mediatorFindOrCreatesChannel(TRADE_ID, mediator, requester,
                peer);
        long date = System.currentTimeMillis();
        MuSigOpenTradeMessage forTheAgent = lineOf(peer, mediator.getUserProfile(), "I have not paid yet", date,
                Optional.empty(), Optional.empty(), Optional.empty()).withSenderSignature(peerKeyPair);
        MuSigOpenTradeMessage forTheRequester = lineOf(peer, requester, "I have not paid yet", date,
                Optional.empty(), Optional.empty(), Optional.empty()).withSenderSignature(peerKeyPair);
        UserProfile peerWithOtherProfileFields = new UserProfile(0, "not the taker", peer.getProofOfWork(), 0,
                peer.getNetworkId(), "other terms", "other statement", "");
        List<MuSigOpenTradeMessage> copies = List.of(forTheAgent,
                forTheRequester,
                withTheSignatureOf(forTheAgent, peer, Optional.of(requester), Optional.empty(), Optional.empty()),
                withTheSignatureOf(forTheAgent, peer, Optional.empty(), Optional.of(requester), Optional.empty()),
                withTheSignatureOf(forTheAgent, peer, Optional.empty(), Optional.empty(),
                        Optional.of(mock(MuSigOffer.class))),
                withTheSignatureOf(forTheAgent, peerWithOtherProfileFields, Optional.empty(), Optional.empty(),
                        Optional.empty()));

        copies.forEach(copy -> service.addMessage(copy, agentChannel));

        assertTrue(copies.stream().allMatch(MuSigOpenTradeMessage::hasValidSenderSignature));
        assertEquals(1, agentChannel.getChatMessages().size());
        assertEquals(peer.getId(), agentChannel.getChatMessages().iterator().next().getSenderUserProfile().getId());

        MuSigOpenTradeMessage otherText = lineOf(peer, mediator.getUserProfile(), "I paid", date,
                Optional.empty(), Optional.empty(), Optional.empty()).withSenderSignature(peerKeyPair);
        service.addMessage(otherText, agentChannel);
        assertEquals(2, agentChannel.getChatMessages().size());
    }

    // The peer's line "line" in the channel of TRADE_ID
    private static MuSigOpenTradeMessage lineOf(UserProfile sender,
                                                UserProfile receiver,
                                                String text,
                                                long date,
                                                Optional<UserProfile> mediator,
                                                Optional<UserProfile> arbitrator,
                                                Optional<MuSigOffer> muSigOffer) {
        return new MuSigOpenTradeMessage(TRADE_ID, "line", MuSigOpenTradeChannel.createId(TRADE_ID), sender,
                receiver.getId(), receiver.getNetworkId(), text, Optional.empty(), date, false, mediator, arbitrator,
                ChatMessageType.TEXT, muSigOffer, new HashSet<>());
    }

    // A copy of the signed line with other values in the fields which the signature does not cover, as a requester
    // can make it without the key of the sender
    private static MuSigOpenTradeMessage withTheSignatureOf(MuSigOpenTradeMessage signed,
                                                            UserProfile sender,
                                                            Optional<UserProfile> mediator,
                                                            Optional<UserProfile> arbitrator,
                                                            Optional<MuSigOffer> muSigOffer) {
        return new MuSigOpenTradeMessage(signed.getTradeId(), signed.getId(), signed.getChatChannelDomain(),
                signed.getChannelId(), sender, signed.getReceiverUserProfileId(), signed.getReceiverNetworkId(),
                signed.getText().orElse(null), signed.getCitation(), signed.getDate(), signed.isWasEdited(), mediator,
                arbitrator, signed.getChatMessageType(), muSigOffer, new HashSet<>(), signed.getSenderSignature());
    }

    @Test
    void messageOfAUserWhoIsNotAPeerIsNotAdded() {
        MuSigOpenTradeChannel channel = createChannel();

        service.onMessage(textMessage(thirdUser, TRADE_ID, "message"));

        assertTrue(channel.getChatMessages().isEmpty());
    }

    // Rule 6 of docs/specifications/chat/mu-sig-trade-chat-signature.md: a line of the peer without a valid
    // signature is dropped on receipt, also before its channel exists, so the trader never sees a line which a dispute
    // agent would drop from its copy
    @Test
    void lineOfThePeerWithoutAValidSignatureIsNotAdded() throws GeneralSecurityException {
        MuSigOpenTradeMessage signedLine = textMessage(taker, TRADE_ID, "signed");
        MuSigOpenTradeMessage unsigned = unsigned(textMessage(taker, TRADE_ID, "unsigned"));
        MuSigOpenTradeMessage signedByAnotherKey = new MuSigOpenTradeMessage(TRADE_ID,
                "signedByAnotherKey",
                ChatChannelDomain.MU_SIG_OPEN_TRADES,
                MuSigOpenTradeChannel.createId(TRADE_ID),
                taker,
                MAKER_PROFILE_ID,
                networkIdOf(MAKER_PROFILE_ID),
                "text",
                Optional.empty(),
                signedLine.getDate(),
                false,
                Optional.empty(),
                Optional.empty(),
                ChatMessageType.TEXT,
                Optional.empty(),
                new HashSet<>(),
                Optional.of(new ByteArray(SignatureUtil.sign(signedLine.getSenderSignaturePreimage(),
                        KEY_PAIRS.get(THIRD_USER_PROFILE_ID).getPrivate()))));

        service.onMessage(unsigned);
        service.onMessage(signedByAnotherKey);
        assertEquals(0, service.getNumPendingMessages());
        MuSigOpenTradeChannel channel = createChannel();
        service.onMessage(signedLine);

        assertEquals(Set.of(signedLine), channel.getChatMessages());
    }

    private static MuSigOpenTradeMessage unsigned(MuSigOpenTradeMessage message) {
        return new MuSigOpenTradeMessage(message.getTradeId(),
                message.getId(),
                message.getChannelId(),
                message.getSenderUserProfile(),
                message.getReceiverUserProfileId(),
                message.getReceiverNetworkId(),
                message.getText().orElse(null),
                message.getCitation(),
                message.getDate(),
                message.isWasEdited(),
                message.getMediator(),
                message.getArbitrator(),
                message.getChatMessageType(),
                message.getMuSigOffer(),
                new HashSet<>());
    }

    @Test
    void messageWithTheTradeIdOfAnotherTradeIsNotAdded() {
        MuSigOpenTradeChannel channel = createChannel();

        service.onMessage(textMessage(taker, "otherTradeId", "message"));

        assertTrue(channel.getChatMessages().isEmpty());
    }

    @Test
    void pendingMessageOfAUserWhoIsNotAPeerIsNotAddedWhenTheChannelIsCreated() {
        MuSigOpenTradeMessage messageOfPeer = textMessage(taker, TRADE_ID, "messageOfPeer");
        service.onMessage(textMessage(thirdUser, TRADE_ID, "messageOfThirdUser"));
        service.onMessage(messageOfPeer);

        MuSigOpenTradeChannel channel = createChannel();

        assertEquals(Set.of(messageOfPeer), channel.getChatMessages());
    }

    // The network layer decrypted the message with the key of its receiver network ID, which belongs to another of our
    // identities. The message must not be added to the trade chat of the identity which it names as receiver. Such a
    // message fails at parsing (PrivateChatMessage.verify), so it never reaches the service.
    @Test
    void messageWhoseReceiverProfileIdIsNotTheIdOfItsReceiverNetworkIdIsNotAdded() {
        MuSigOpenTradeChannel channel = createChannel();

        assertThrows(IllegalArgumentException.class,
                () -> textMessage(taker, TRADE_ID, "message", networkIdOf(OTHER_OWN_PROFILE_ID)));

        assertTrue(channel.getChatMessages().isEmpty());
    }

    @Test
    void pendingMessageWhoseReceiverProfileIdIsNotTheIdOfItsReceiverNetworkIdIsNotAddedWhenTheChannelIsCreated() {
        MuSigOpenTradeMessage messageOfPeer = textMessage(taker, TRADE_ID, "messageOfPeer");
        assertThrows(IllegalArgumentException.class,
                () -> textMessage(taker, TRADE_ID, "messageToOtherIdentity", networkIdOf(OTHER_OWN_PROFILE_ID)));
        service.onMessage(messageOfPeer);

        MuSigOpenTradeChannel channel = createChannel();

        assertEquals(Set.of(messageOfPeer), channel.getChatMessages());
    }

    // Every node processes MuSig trade chat messages, also when MuSig is not activated. Anybody can send messages for
    // made-up trade IDs, and such a message never gets a channel.
    @Test
    void pendingMessagesAreBounded() {
        for (int i = 0; i < PendingTradeChatMessages.MAX_PENDING_MESSAGES + 20; i++) {
            service.onMessage(messageOfMadeUpTrade(thirdUser, "madeUpTradeId" + i));
        }

        assertEquals(PendingTradeChatMessages.MAX_PENDING_MESSAGES, service.getNumPendingMessages());
    }

    @Test
    void newestPendingMessageIsKeptWhenTheBoundIsReached() {
        for (int i = 0; i < PendingTradeChatMessages.MAX_PENDING_MESSAGES; i++) {
            service.onMessage(messageOfMadeUpTrade(thirdUser, "madeUpTradeId" + i));
        }
        MuSigOpenTradeMessage messageOfPeer = textMessage(taker, TRADE_ID, "messageOfPeer");
        service.onMessage(messageOfPeer);

        MuSigOpenTradeChannel channel = createChannel();

        assertEquals(Set.of(messageOfPeer), channel.getChatMessages());
        assertEquals(PendingTradeChatMessages.MAX_PENDING_MESSAGES - 1, service.getNumPendingMessages());
    }

    private MuSigOpenTradeChannel createChannel() {
        return service.traderFindOrCreatesChannel(TRADE_ID, makerIdentity, taker, Optional.empty(), Optional.empty());
    }

    // Returns when the thread has finished, or when it waits for a monitor which the owner thread holds
    // The same wait as LockWaits in the trade and offer tests and the inline one of WalletServiceGrpcTest, which the
    // chat module cannot use; a fix belongs in all
    private static void awaitFinishedOrWaitingFor(Thread thread, Thread owner) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (System.nanoTime() < deadline) {
            if (!thread.isAlive()) {
                return;
            }
            ThreadInfo info = ManagementFactory.getThreadMXBean().getThreadInfo(thread.threadId());
            if (info != null && info.getLockOwnerId() == owner.threadId()) {
                return;
            }
            Thread.sleep(5);
        }
        throw new AssertionError(thread.getName() + " neither finished nor waited for " + owner.getName());
    }

    // A profile with a key of its own, so that its lines carry a valid signature
    private static UserProfile userProfile(String id) {
        KeyPair keyPair = KeyGeneration.generateDefaultEcKeyPair();
        UserProfile userProfile = mock(UserProfile.class);
        when(userProfile.getId()).thenReturn(id);
        when(userProfile.getPublicKey()).thenReturn(keyPair.getPublic());
        KEY_PAIRS.put(id, keyPair);
        return userProfile;
    }

    private static MuSigOpenTradeMessage signed(MuSigOpenTradeMessage message) {
        try {
            return message.withSenderSignature(KEY_PAIRS.get(message.getSenderUserProfile().getId()));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    // A text message to the maker in the channel of TRADE_ID which carries the given trade ID
    private static MuSigOpenTradeMessage textMessage(UserProfile sender, String tradeId, String messageId) {
        return textMessage(sender, tradeId, messageId, networkIdOf(MAKER_PROFILE_ID));
    }

    private static MuSigOpenTradeMessage textMessage(UserProfile sender,
                                                     String tradeId,
                                                     String messageId,
                                                     NetworkId receiverNetworkId) {
        return signed(new MuSigOpenTradeMessage(tradeId,
                messageId,
                MuSigOpenTradeChannel.createId(TRADE_ID),
                sender,
                MAKER_PROFILE_ID,
                receiverNetworkId,
                "text",
                Optional.empty(),
                System.currentTimeMillis(),
                false,
                Optional.empty(),
                Optional.empty(),
                ChatMessageType.TEXT,
                Optional.empty(),
                new HashSet<>()));
    }

    // A text message to the maker in the channel of the made-up trade ID, for which no channel exists
    private static MuSigOpenTradeMessage messageOfMadeUpTrade(UserProfile sender, String tradeId) {
        return signed(new MuSigOpenTradeMessage(tradeId,
                "messageId-" + tradeId,
                MuSigOpenTradeChannel.createId(tradeId),
                sender,
                MAKER_PROFILE_ID,
                networkIdOf(MAKER_PROFILE_ID),
                "text",
                Optional.empty(),
                System.currentTimeMillis(),
                false,
                Optional.empty(),
                Optional.empty(),
                ChatMessageType.TEXT,
                Optional.empty(),
                new HashSet<>()));
    }

    // The ID of a network ID is the hash of its public key, which is also the profile ID of that key
    private static NetworkId networkIdOf(String userProfileId) {
        NetworkId networkId = mock(NetworkId.class);
        when(networkId.getId()).thenReturn(userProfileId);
        return networkId;
    }
}

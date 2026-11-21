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
import bisq.chat.ChatMessageType;
import bisq.chat.Citation;
import bisq.chat.priv.PrivateChatMessage;
import bisq.chat.reactions.ChatMessageReaction;
import bisq.chat.reactions.MuSigOpenTradeMessageReaction;
import bisq.common.data.ByteArray;
import bisq.common.encoding.canonical.CanonicalEncoder;
import bisq.common.encoding.canonical.CanonicalSchema;
import bisq.common.encoding.canonical.EncodingPurpose;
import bisq.common.proto.ProtobufUtils;
import bisq.common.proto.UnresolvableProtobufException;
import bisq.common.util.StringUtils;
import bisq.common.validation.NetworkDataValidation;
import bisq.network.identity.NetworkId;
import bisq.network.p2p.services.data.storage.MetaData;
import bisq.network.p2p.services.data.storage.StoragePriority;
import bisq.offer.mu_sig.MuSigOffer;
import bisq.security.SignatureUtil;
import bisq.user.profile.UserProfile;
import com.google.common.annotations.VisibleForTesting;
import com.google.protobuf.ByteString;
import lombok.Getter;
import lombok.ToString;
import lombok.extern.slf4j.Slf4j;

import javax.annotation.Nullable;
import java.security.GeneralSecurityException;
import java.security.KeyPair;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

import static bisq.network.p2p.services.data.storage.MetaData.MAX_MAP_SIZE_100;
import static bisq.network.p2p.services.data.storage.MetaData.TTL_10_DAYS;

@Slf4j
@Getter
@ToString(callSuper = true)
public final class MuSigOpenTradeMessage extends PrivateChatMessage<MuSigOpenTradeMessageReaction> {
    public static final String ACK_REQUESTING_MESSAGE_ID_SEPARATOR = "_";
    private static final Set<ChatMessageType> SUPPORTED_CHAT_MESSAGE_TYPES = EnumSet.of(ChatMessageType.TEXT,
            ChatMessageType.LEAVE,
            ChatMessageType.PROTOCOL_LOG_MESSAGE);

    // Metadata needs to be symmetric with MuSigOpenTradeMessageReaction.
    public static final MetaData META_DATA = new MetaData(TTL_10_DAYS, StoragePriority.HIGH, MuSigOpenTradeMessage.class.getSimpleName(), MAX_MAP_SIZE_100);

    private final String tradeId;
    private final Optional<UserProfile> mediator;
    private final Optional<UserProfile> arbitrator;
    private final Optional<MuSigOffer> muSigOffer;
    // The signature of the sender's identity key over SENDER_SIGNATURE_SCHEMA, so that a dispute agent can tell the
    // lines of a trader from lines added in its name (docs/specifications/chat/mu-sig-trade-chat-signature.md). Absent in
    // messages of earlier versions and in the local messages which a node adds in the name of a dispute agent.
    @ToString.Exclude
    private final Optional<ByteArray> senderSignature;

    public MuSigOpenTradeMessage(String tradeId,
                                 String messageId,
                                 String channelId,
                                 UserProfile senderUserProfile,
                                 String receiverUserProfileId,
                                 NetworkId receiverNetworkId,
                                 @Nullable String text,
                                 Optional<Citation> citation,
                                 long date,
                                 boolean wasEdited,
                                 Optional<UserProfile> mediator,
                                 Optional<UserProfile> arbitrator,
                                 ChatMessageType chatMessageType,
                                 Optional<MuSigOffer> muSigOffer,
                                 Set<MuSigOpenTradeMessageReaction> chatMessageReactions) {
        this(tradeId,
                messageId,
                ChatChannelDomain.MU_SIG_OPEN_TRADES,
                channelId,
                senderUserProfile,
                receiverUserProfileId,
                receiverNetworkId,
                text,
                citation,
                date,
                wasEdited,
                mediator,
                arbitrator,
                chatMessageType,
                muSigOffer,
                chatMessageReactions);
    }

    public MuSigOpenTradeMessage(String tradeId,
                                 String messageId,
                                 ChatChannelDomain chatChannelDomain,
                                 String channelId,
                                 UserProfile senderUserProfile,
                                 String receiverUserProfileId,
                                 NetworkId receiverNetworkId,
                                 @Nullable String text,
                                 Optional<Citation> citation,
                                 long date,
                                 boolean wasEdited,
                                 Optional<UserProfile> mediator,
                                 Optional<UserProfile> arbitrator,
                                 ChatMessageType chatMessageType,
                                 Optional<MuSigOffer> muSigOffer,
                                 Set<MuSigOpenTradeMessageReaction> chatMessageReactions) {
        this(tradeId,
                messageId,
                chatChannelDomain,
                channelId,
                senderUserProfile,
                receiverUserProfileId,
                receiverNetworkId,
                text,
                citation,
                date,
                wasEdited,
                mediator,
                arbitrator,
                chatMessageType,
                muSigOffer,
                chatMessageReactions,
                Optional.empty());
    }

    public MuSigOpenTradeMessage(String tradeId,
                                 String messageId,
                                 ChatChannelDomain chatChannelDomain,
                                 String channelId,
                                 UserProfile senderUserProfile,
                                 String receiverUserProfileId,
                                 NetworkId receiverNetworkId,
                                 @Nullable String text,
                                 Optional<Citation> citation,
                                 long date,
                                 boolean wasEdited,
                                 Optional<UserProfile> mediator,
                                 Optional<UserProfile> arbitrator,
                                 ChatMessageType chatMessageType,
                                 Optional<MuSigOffer> muSigOffer,
                                 Set<MuSigOpenTradeMessageReaction> chatMessageReactions,
                                 Optional<ByteArray> senderSignature) {
        super(messageId, chatChannelDomain, channelId, senderUserProfile, receiverUserProfileId,
                receiverNetworkId, text, citation, date, wasEdited, chatMessageType, chatMessageReactions);
        this.tradeId = tradeId;
        this.mediator = mediator;
        this.arbitrator = arbitrator;
        this.muSigOffer = muSigOffer;
        this.senderSignature = senderSignature;

        verify();
        senderSignature.ifPresent(signature -> NetworkDataValidation.validateECSignature(signature.getBytes()));
    }

    private MuSigOpenTradeMessage(String tradeId,
                                  String channelId,
                                  UserProfile senderUserProfile,
                                  String receiverUserProfileId,
                                  NetworkId receiverNetworkId,
                                  Optional<UserProfile> mediator,
                                  Optional<UserProfile> arbitrator,
                                  ChatMessageType chatMessageType,
                                  MuSigOffer muSigOffer) {
        super(StringUtils.createUid(),
                ChatChannelDomain.MU_SIG_OPEN_TRADES,
                channelId,
                senderUserProfile,
                receiverUserProfileId,
                receiverNetworkId,
                Optional.empty(),
                Optional.empty(),
                System.currentTimeMillis(),
                false,
                chatMessageType,
                new HashSet<>());
        this.tradeId = tradeId;
        this.mediator = mediator;
        this.arbitrator = arbitrator;
        this.muSigOffer = Optional.of(muSigOffer);
        this.senderSignature = Optional.empty();

        verify();
    }

    @Override
    public bisq.chat.protobuf.ChatMessage.Builder getValueBuilder(boolean serializeForHash) {
        return getChatMessageBuilder(serializeForHash)
                .setMuSigOpenTradeMessage(toMuSigOpenTradeMessageProto(serializeForHash));
    }

    private bisq.chat.protobuf.MuSigOpenTradeMessage toMuSigOpenTradeMessageProto(boolean serializeForHash) {
        return resolveBuilder(getMuSigOpenTradeMessageBuilder(serializeForHash), serializeForHash).build();
    }

    private bisq.chat.protobuf.MuSigOpenTradeMessage.Builder getMuSigOpenTradeMessageBuilder(boolean serializeForHash) {
        var builder = bisq.chat.protobuf.MuSigOpenTradeMessage.newBuilder()
                .setTradeId(tradeId)
                .setReceiverUserProfileId(receiverUserProfileId)
                .setReceiverNetworkId(receiverNetworkId.toProto(serializeForHash))
                .setSender(senderUserProfile.toProto(serializeForHash))
                .addAllChatMessageReactions(chatMessageReactions.stream()
                        .map(reaction -> reaction.getValueBuilder(serializeForHash).build())
                        .collect(Collectors.toList()));
        mediator.ifPresent(mediator -> builder.setMediator(mediator.toProto(serializeForHash)));
        arbitrator.ifPresent(arbitrator -> builder.setArbitrator(arbitrator.toProto(serializeForHash)));
        muSigOffer.ifPresent(offer -> builder.setMuSigOffer(offer.toProto(serializeForHash)));
        senderSignature.ifPresent(signature -> builder.setSenderSignature(ByteString.copyFrom(signature.getBytes())));
        return builder;
    }

    public static MuSigOpenTradeMessage fromProto(bisq.chat.protobuf.ChatMessage baseProto)
            throws UnresolvableProtobufException {
        try {
            Optional<Citation> citation = baseProto.hasCitation() ?
                    Optional.of(Citation.fromProto(baseProto.getCitation())) :
                    Optional.empty();
            bisq.chat.protobuf.MuSigOpenTradeMessage protoMessage = baseProto.getMuSigOpenTradeMessage();
            Optional<UserProfile> mediator = protoMessage.hasMediator() ?
                    Optional.of(UserProfile.fromProto(protoMessage.getMediator())) :
                    Optional.empty();
            Optional<UserProfile> arbitrator = protoMessage.hasArbitrator() ?
                    Optional.of(UserProfile.fromProto(protoMessage.getArbitrator())) :
                    Optional.empty();
            Optional<MuSigOffer> muSigOffer = protoMessage.hasMuSigOffer() ?
                    Optional.of(MuSigOffer.fromProto(protoMessage.getMuSigOffer())) :
                    Optional.empty();
            Optional<ByteArray> senderSignature = protoMessage.hasSenderSignature() ?
                    Optional.of(new ByteArray(protoMessage.getSenderSignature().toByteArray())) :
                    Optional.empty();
            return new MuSigOpenTradeMessage(
                    protoMessage.getTradeId(),
                    baseProto.getId(),
                    ChatChannelDomain.fromProto(baseProto.getChatChannelDomain()),
                    baseProto.getChannelId(),
                    UserProfile.fromProto(protoMessage.getSender()),
                    protoMessage.getReceiverUserProfileId(),
                    NetworkId.fromProto(protoMessage.getReceiverNetworkId()),
                    baseProto.getText(),
                    citation,
                    baseProto.getDate(),
                    baseProto.getWasEdited(),
                    mediator,
                    arbitrator,
                    ChatMessageType.fromProto(baseProto.getChatMessageType()),
                    muSigOffer,
                    // An invalid reaction must not remove its message
                    ProtobufUtils.fromProtoStreamSkippingInvalid(protoMessage.getChatMessageReactionsList(),
                                    MuSigOpenTradeMessageReaction::fromProto)
                            .collect(Collectors.toSet()),
                    senderSignature
            );
        } catch (RuntimeException e) {
            throw new UnresolvableProtobufException(e);
        }
    }

    /* --------------------------------------------------------------------- */
    // Sender signature
    /* --------------------------------------------------------------------- */

    private static final CanonicalSchema<Citation> CITATION_SCHEMA = CanonicalSchema.<Citation>newBuilder()
            .string(1, Citation::getAuthorUserProfileId)
            .string(2, Citation::getText)
            .string(3, citation -> citation.getChatMessageId().orElse(null))
            .build();

    // The preimage of the sender signature. It is a new message, not the protobuf message: a domain separation tag, then
    // the fields which the sender sets and on which a reader of the line relies. Left out, for the reasons in
    // docs/specifications/chat/mu-sig-trade-chat-signature.md: receiverNetworkId (routing; receiverUserProfileId names
    // the receiver), the sender profile except its ID (the ID is the hash of the key which verifies the signature),
    // mediator, arbitrator and muSigOffer (channel setup of the receiver, which no dispute agent reads), the reactions
    // (added by their own authors later) and the signature itself.
    @VisibleForTesting
    static final CanonicalSchema<MuSigOpenTradeMessage> SENDER_SIGNATURE_SCHEMA =
            CanonicalSchema.<MuSigOpenTradeMessage>newBuilder()
                    .string(1, ignore -> "bisq.MuSigOpenTradeMessage.senderSignatureV1")
                    .string(2, MuSigOpenTradeMessage::getTradeId)
                    .string(3, MuSigOpenTradeMessage::getId)
                    .string(4, message -> message.getChatChannelDomain().name())
                    .string(5, MuSigOpenTradeMessage::getChannelId)
                    .string(6, message -> message.getSenderUserProfile().getId())
                    .string(7, MuSigOpenTradeMessage::getReceiverUserProfileId)
                    .string(8, message -> message.getText().orElse(null))
                    .compose(9, message -> message.getCitation().orElse(null), CITATION_SCHEMA)
                    .sint64(10, MuSigOpenTradeMessage::getDate)
                    .bool(11, MuSigOpenTradeMessage::isWasEdited)
                    .string(12, message -> message.getChatMessageType().name())
                    .build();

    public byte[] getSenderSignaturePreimage() {
        return CanonicalEncoder.DEFAULT.encode(this, SENDER_SIGNATURE_SCHEMA, EncodingPurpose.SIGNATURE);
    }

    /**
     * A copy of this message, signed with the identity key of its sender.
     */
    public MuSigOpenTradeMessage withSenderSignature(KeyPair senderKeyPair) throws GeneralSecurityException {
        if (!Arrays.equals(senderKeyPair.getPublic().getEncoded(), senderUserProfile.getPublicKey().getEncoded())) {
            throw new IllegalArgumentException("The key pair is not the key of the sender of message " + id);
        }
        byte[] signature = SignatureUtil.sign(getSenderSignaturePreimage(), senderKeyPair.getPrivate());
        return new MuSigOpenTradeMessage(tradeId,
                id,
                chatChannelDomain,
                channelId,
                senderUserProfile,
                receiverUserProfileId,
                receiverNetworkId,
                text.orElse(null),
                citation,
                date,
                wasEdited,
                mediator,
                arbitrator,
                chatMessageType,
                muSigOffer,
                new HashSet<>(chatMessageReactions),
                Optional.of(new ByteArray(signature)));
    }

    /**
     * Whether the sender of the message signed it: the signature is in the low-S form and verifies under the key of
     * the sender profile, whose ID is the hash of that key. So a line in the name of a trader verifies only if that
     * trader wrote it.
     */
    public boolean hasValidSenderSignature() {
        if (senderSignature.isEmpty()) {
            return false;
        }
        try {
            return SignatureUtil.verifyLowS(getSenderSignaturePreimage(),
                    senderSignature.get().getBytes(),
                    senderUserProfile.getPublicKey());
        } catch (GeneralSecurityException | RuntimeException e) {
            log.warn("The sender signature of message {} could not be verified", StringUtils.sanitizeForLog(id), e);
            return false;
        }
    }

    /* --------------------------------------------------------------------- */
    // Identity
    /* --------------------------------------------------------------------- */

    // The identity of a line is its signed content without the receiver (rule 7 of
    // docs/specifications/chat/mu-sig-trade-chat-signature.md): the fields of SENDER_SIGNATURE_SCHEMA except
    // receiverUserProfileId, and the sender by its profile ID only. So the copies of one line for each receiver of an
    // agent channel are one line, and so are the copies which a requester changes in fields which the signature does
    // not cover (the sender profile except its ID, mediator, arbitrator, muSigOffer, the receiver network ID, the
    // reactions and the signature itself). An absent text or cited message ID equals an empty one, as in the preimage.
    // A line with an invalid signature never reaches a channel (rule 6), so the copy which a channel keeps verifies.
    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof MuSigOpenTradeMessage other)) {
            return false;
        }
        return date == other.date
                && wasEdited == other.wasEdited
                && tradeId.equals(other.tradeId)
                && id.equals(other.id)
                && chatChannelDomain == other.chatChannelDomain
                && channelId.equals(other.channelId)
                && authorUserProfileId.equals(other.authorUserProfileId)
                && text.orElse("").equals(other.text.orElse(""))
                && citationIdentity().equals(other.citationIdentity())
                && chatMessageType == other.chatMessageType;
    }

    @Override
    public int hashCode() {
        return Objects.hash(tradeId, id, chatChannelDomain, channelId, authorUserProfileId, text.orElse(""),
                citationIdentity(), date, wasEdited, chatMessageType);
    }

    // Citation.equals leaves out the cited message ID, which the signature covers
    private Optional<List<String>> citationIdentity() {
        return citation.map(value -> List.of(value.getAuthorUserProfileId(),
                value.getText(),
                value.getChatMessageId().orElse("")));
    }

    @Override
    public MetaData getMetaData() {
        return META_DATA;
    }

    @Override
    public boolean hasSupportedChatMessageType() {
        return SUPPORTED_CHAT_MESSAGE_TYPES.contains(chatMessageType);
    }

    @Override
    public boolean canShowReactions() {
        return true;
    }

    @Override
    public boolean addChatMessageReaction(ChatMessageReaction chatMessageReaction) {
        if (!(chatMessageReaction instanceof MuSigOpenTradeMessageReaction reaction)) {
            log.warn("Ignoring unsupported reaction type {} for message {}",
                    chatMessageReaction.getClass().getSimpleName(), getId());
            return false;
        }
        return addPrivateChatMessageReaction(reaction);
    }

    @Override
    public String getAckRequestingMessageId() {
        return id + ACK_REQUESTING_MESSAGE_ID_SEPARATOR + receiverUserProfileId;
    }
}

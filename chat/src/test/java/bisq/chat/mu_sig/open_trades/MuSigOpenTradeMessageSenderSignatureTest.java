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
import bisq.chat.reactions.MuSigOpenTradeMessageReaction;
import bisq.common.data.ByteArray;
import bisq.common.network.Address;
import bisq.common.network.AddressByTransportTypeMap;
import bisq.identity.Identity;
import bisq.network.identity.NetworkId;
import bisq.security.SignatureUtil;
import bisq.security.keys.I2PKeyGeneration;
import bisq.security.keys.KeyBundle;
import bisq.security.keys.KeyGeneration;
import bisq.security.keys.KeyPairUtils;
import bisq.security.keys.PubKey;
import bisq.security.keys.TorKeyGeneration;
import bisq.security.pow.ProofOfWork;
import bisq.user.identity.UserIdentity;
import bisq.user.profile.UserProfile;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The sender signature of a MuSig trade chat message (docs/specifications/chat/mu-sig-trade-chat-signature.md).
 */
class MuSigOpenTradeMessageSenderSignatureTest {
    private static final String TRADE_ID = "trade-chat-signature";
    private static final String CHANNEL_ID = MuSigOpenTradeChannel.createId(TRADE_ID);
    private static final long DATE = System.currentTimeMillis();
    private static final String GOLDEN_PREIMAGE_WITH_TEXT_AND_CITATION =
            "0a2c626973712e4d755369674f70656e54726164654d6573736167652e73656e6465725369676e61747572655631120c"
            + "676f6c64656e2d74726164651a0e676f6c64656e2d6d65737361676522124d555f5349475f4f50454e5f545241444553"
            + "2a1f6d755f7369675f6f70656e5f7472616465732e676f6c64656e2d7472616465322865666335386637306131363335"
            + "6134626661653365313062663333663437323230613735376366323a2864313530613033653162373231666537323334"
            + "38626638363032363166343036323233343362646142064920706169644a420a28643135306130336531623732316665"
            + "37323334386266383630323631663430363232333433626461120753656e642069741a0d63697465642d6d6573736167"
            + "655080a0abfef962620454455854";
    private static final String GOLDEN_PREIMAGE_WITHOUT_TEXT_AND_CITATION =
            "0a2c626973712e4d755369674f70656e54726164654d6573736167652e73656e6465725369676e61747572655631120c"
            + "676f6c64656e2d74726164651a0c676f6c64656e2d6c6561766522124d555f5349475f4f50454e5f5452414445532a1f"
            + "6d755f7369675f6f70656e5f7472616465732e676f6c64656e2d74726164653228656663353866373061313633356134"
            + "626661653365313062663333663437323230613735376366323a28643135306130336531623732316665373233343862"
            + "663836303236316634303632323334336264615080a0abfef96262054c45415645";

    private final KeyPair buyerKeyPair = KeyGeneration.generateDefaultEcKeyPair();
    private final KeyPair sellerKeyPair = KeyGeneration.generateDefaultEcKeyPair();
    private final UserIdentity buyer = createUserIdentity("buyer", buyerKeyPair);
    private final UserIdentity seller = createUserIdentity("seller", sellerKeyPair);

    @Test
    void aLineSignedByItsSenderVerifiesAlsoAfterTheNetworkCarriedIt() throws Exception {
        MuSigOpenTradeMessage signed = line(buyer.getUserProfile(), seller.getUserProfile(), "I paid")
                .withSenderSignature(buyerKeyPair);

        MuSigOpenTradeMessage received = MuSigOpenTradeMessage.fromProto(signed.getValueBuilder(false).build());

        assertThat(signed.hasValidSenderSignature()).isTrue();
        assertThat(received).isEqualTo(signed);
        // The equality covers the signed content only (rule 7), so the round trip of the other fields is checked on
        // their own
        assertThat(received.getSenderSignature()).isPresent().isEqualTo(signed.getSenderSignature());
        assertThat(received.getSenderUserProfile()).isEqualTo(signed.getSenderUserProfile());
        assertThat(received.getReceiverUserProfileId()).isEqualTo(signed.getReceiverUserProfileId());
        assertThat(received.hasValidSenderSignature()).isTrue();
    }

    // A message of an earlier version has no field 9; it parses and counts as unsigned
    @Test
    void aLineWithoutASignatureDoesNotVerify() throws Exception {
        MuSigOpenTradeMessage signed = line(buyer.getUserProfile(), seller.getUserProfile(), "I paid")
                .withSenderSignature(buyerKeyPair);
        bisq.chat.protobuf.ChatMessage.Builder withoutSignature = signed.getValueBuilder(false);
        withoutSignature.getMuSigOpenTradeMessageBuilder().clearSenderSignature();

        MuSigOpenTradeMessage parsed = MuSigOpenTradeMessage.fromProto(withoutSignature.build());

        assertThat(parsed.getSenderSignature()).isEmpty();
        assertThat(parsed.hasValidSenderSignature()).isFalse();
        assertThat(line(buyer.getUserProfile(), seller.getUserProfile(), "I paid").hasValidSenderSignature()).isFalse();
    }

    // The forger holds its own key only: a line in the peer's name signed with it does not verify, and the client
    // refuses to sign a line of another sender
    @Test
    void aLineInTheNameOfThePeerDoesNotVerify() throws Exception {
        MuSigOpenTradeMessage inTheNameOfTheSeller = line(seller.getUserProfile(), buyer.getUserProfile(),
                "I received the payment");
        MuSigOpenTradeMessage signedByTheBuyer = withSignatureOf(inTheNameOfTheSeller,
                line(buyer.getUserProfile(), seller.getUserProfile(), "I received the payment")
                        .withSenderSignature(buyerKeyPair));
        MuSigOpenTradeMessage preimageSignedByTheBuyer = new MuSigOpenTradeMessage(TRADE_ID, inTheNameOfTheSeller.getId(),
                ChatChannelDomain.MU_SIG_OPEN_TRADES, CHANNEL_ID, seller.getUserProfile(), buyer.getId(),
                buyer.getUserProfile().getNetworkId(), "I received the payment", Optional.empty(),
                inTheNameOfTheSeller.getDate(), false, Optional.empty(), Optional.empty(), ChatMessageType.TEXT,
                Optional.empty(), new HashSet<>(), Optional.of(new ByteArray(SignatureUtil.sign(
                inTheNameOfTheSeller.getSenderSignaturePreimage(), buyerKeyPair.getPrivate()))));

        assertThat(signedByTheBuyer.hasValidSenderSignature()).isFalse();
        assertThat(preimageSignedByTheBuyer.hasValidSenderSignature()).isFalse();
        assertThatThrownBy(() -> inTheNameOfTheSeller.withSenderSignature(buyerKeyPair))
                .isInstanceOf(IllegalArgumentException.class);
    }

    // Every field which the sender sets and a reader relies on is covered: a change of one breaks the signature
    @Test
    void aChangeOfACoveredFieldBreaksTheSignature() throws Exception {
        MuSigOpenTradeMessage original = line(buyer.getUserProfile(), seller.getUserProfile(), "I paid")
                .withSenderSignature(buyerKeyPair);
        List<Function<MuSigOpenTradeMessage, MuSigOpenTradeMessage>> changes = List.of(
                m -> copy(m, "other-trade", m.getId(), CHANNEL_ID, seller.getUserProfile(), "I paid",
                        Optional.empty(), m.getDate(), false, ChatMessageType.TEXT),
                m -> copy(m, TRADE_ID, "other-id", CHANNEL_ID, seller.getUserProfile(), "I paid",
                        Optional.empty(), m.getDate(), false, ChatMessageType.TEXT),
                m -> copy(m, TRADE_ID, m.getId(), MuSigOpenTradeChannel.createId("other-trade"),
                        seller.getUserProfile(), "I paid", Optional.empty(), m.getDate(), false,
                        ChatMessageType.TEXT),
                m -> copy(m, TRADE_ID, m.getId(), CHANNEL_ID, buyer.getUserProfile(), "I paid", Optional.empty(),
                        m.getDate(), false, ChatMessageType.TEXT),
                m -> copy(m, TRADE_ID, m.getId(), CHANNEL_ID, seller.getUserProfile(), "I did not pay",
                        Optional.empty(), m.getDate(), false, ChatMessageType.TEXT),
                m -> copy(m, TRADE_ID, m.getId(), CHANNEL_ID, seller.getUserProfile(), "I paid",
                        Optional.of(new Citation(seller.getId(), "send it", Optional.empty())), m.getDate(), false,
                        ChatMessageType.TEXT),
                m -> copy(m, TRADE_ID, m.getId(), CHANNEL_ID, seller.getUserProfile(), "I paid",
                        Optional.empty(), m.getDate() + 1, false, ChatMessageType.TEXT),
                m -> copy(m, TRADE_ID, m.getId(), CHANNEL_ID, seller.getUserProfile(), "I paid",
                        Optional.empty(), m.getDate(), true, ChatMessageType.TEXT),
                m -> copy(m, TRADE_ID, m.getId(), CHANNEL_ID, seller.getUserProfile(), "I paid",
                        Optional.empty(), m.getDate(), false, ChatMessageType.PROTOCOL_LOG_MESSAGE));

        assertThat(original.hasValidSenderSignature()).isTrue();
        assertThat(changes).allSatisfy(change -> assertThat(change.apply(original).hasValidSenderSignature())
                .isFalse());
    }

    @Test
    void aChangeOfTheCitationBreaksTheSignature() throws Exception {
        Citation citation = new Citation(seller.getId(), "send it", Optional.of("message-1"));
        MuSigOpenTradeMessage original = copy(line(buyer.getUserProfile(), seller.getUserProfile(), "done"),
                TRADE_ID, "message-2", CHANNEL_ID, seller.getUserProfile(), "done", Optional.of(citation), DATE, false,
                ChatMessageType.TEXT).withSenderSignature(buyerKeyPair);
        List<Citation> otherCitations = List.of(
                new Citation(buyer.getId(), "send it", Optional.of("message-1")),
                new Citation(seller.getId(), "do not send it", Optional.of("message-1")),
                new Citation(seller.getId(), "send it", Optional.of("message-0")));

        assertThat(original.hasValidSenderSignature()).isTrue();
        assertThat(otherCitations).allSatisfy(other -> assertThat(copy(original, TRADE_ID, "message-2", CHANNEL_ID,
                seller.getUserProfile(), "done", Optional.of(other), DATE, false, ChatMessageType.TEXT)
                .hasValidSenderSignature()).isFalse());
    }

    // Reactions are added later by their own authors, and the channel setup fields are not read from a line
    @Test
    void theReactionsAndTheChannelSetupFieldsAreNotSigned() throws Exception {
        MuSigOpenTradeMessage signed = line(buyer.getUserProfile(), seller.getUserProfile(), "I paid")
                .withSenderSignature(buyerKeyPair);
        MuSigOpenTradeMessageReaction reaction = new MuSigOpenTradeMessageReaction("reaction-1",
                seller.getUserProfile(), buyer.getId(), buyer.getUserProfile().getNetworkId(), CHANNEL_ID,
                ChatChannelDomain.MU_SIG_OPEN_TRADES, signed.getId(), 0, DATE + 1, false);
        MuSigOpenTradeMessage withSetupFields = new MuSigOpenTradeMessage(TRADE_ID, signed.getId(),
                ChatChannelDomain.MU_SIG_OPEN_TRADES, CHANNEL_ID, buyer.getUserProfile(), seller.getId(),
                seller.getUserProfile().getNetworkId(), "I paid", Optional.empty(), signed.getDate(), false,
                Optional.of(seller.getUserProfile()), Optional.empty(), ChatMessageType.TEXT, Optional.empty(),
                Set.of(reaction), signed.getSenderSignature());

        assertThat(withSetupFields.hasValidSenderSignature()).isTrue();
        MuSigOpenTradeMessage received = MuSigOpenTradeMessage.fromProto(withSetupFields.getValueBuilder(false).build());
        assertThat(received.getMediator()).isEqualTo(withSetupFields.getMediator());
        assertThat(received.getChatMessageReactions()).isEqualTo(withSetupFields.getChatMessageReactions());
        // Not signed, so not part of the identity of the line (rule 7)
        assertThat(withSetupFields).isEqualTo(signed);
    }

    @Test
    void thePreimageStartsWithTheDomainTagAndDoesNotDependOnTheObject() throws Exception {
        MuSigOpenTradeMessage message = line(buyer.getUserProfile(), seller.getUserProfile(), "I paid");
        MuSigOpenTradeMessage received = MuSigOpenTradeMessage.fromProto(message.getValueBuilder(false).build());
        byte[] tag = "bisq.MuSigOpenTradeMessage.senderSignatureV1".getBytes(StandardCharsets.UTF_8);

        assertThat(received.getSenderSignaturePreimage()).isEqualTo(message.getSenderSignaturePreimage());
        // Field 1, wire type 2, then the length of the tag
        assertThat(message.getSenderSignaturePreimage()).startsWith((byte) 0x0a, (byte) tag.length);
    }

    // Golden vectors of the preimage (canonical encoding: every node version must build the same bytes, or a peer of
    // another version drops every line). Fixed keys, IDs and date; a change of the schema, the tag or the encoder
    // changes them and needs a new tag
    @Test
    void thePreimageOfALineWithTextAndCitationIsFixed() {
        UserProfile sender = createUserIdentity("golden-sender",
                KeyPairUtils.fromPrivateKey("01".repeat(32))).getUserProfile();
        UserProfile receiver = createUserIdentity("golden-receiver",
                KeyPairUtils.fromPrivateKey("02".repeat(32))).getUserProfile();
        MuSigOpenTradeMessage message = new MuSigOpenTradeMessage("golden-trade", "golden-message",
                MuSigOpenTradeChannel.createId("golden-trade"), sender, receiver.getId(), receiver.getNetworkId(),
                "I paid", Optional.of(new Citation(receiver.getId(), "Send it", Optional.of("cited-message"))),
                1_700_000_000_000L, false, Optional.empty(), Optional.empty(), ChatMessageType.TEXT,
                Optional.empty(), new HashSet<>());

        assertThat(HexFormat.of().formatHex(message.getSenderSignaturePreimage()))
                .isEqualTo(GOLDEN_PREIMAGE_WITH_TEXT_AND_CITATION);
    }

    // An absent text and an absent citation are left out of the preimage, as empty ones would be
    @Test
    void thePreimageOfALineWithoutTextAndCitationIsFixed() {
        UserProfile sender = createUserIdentity("golden-sender",
                KeyPairUtils.fromPrivateKey("01".repeat(32))).getUserProfile();
        UserProfile receiver = createUserIdentity("golden-receiver",
                KeyPairUtils.fromPrivateKey("02".repeat(32))).getUserProfile();
        MuSigOpenTradeMessage message = new MuSigOpenTradeMessage("golden-trade", "golden-leave",
                MuSigOpenTradeChannel.createId("golden-trade"), sender, receiver.getId(), receiver.getNetworkId(),
                null, Optional.empty(), 1_700_000_000_000L, false, Optional.empty(), Optional.empty(),
                ChatMessageType.LEAVE, Optional.empty(), new HashSet<>());

        assertThat(HexFormat.of().formatHex(message.getSenderSignaturePreimage()))
                .isEqualTo(GOLDEN_PREIMAGE_WITHOUT_TEXT_AND_CITATION);
    }

    private MuSigOpenTradeMessage line(UserProfile sender, UserProfile receiver, String text) {
        return new MuSigOpenTradeMessage(TRADE_ID,
                "message-" + text.hashCode(),
                CHANNEL_ID,
                sender,
                receiver.getId(),
                receiver.getNetworkId(),
                text,
                Optional.empty(),
                DATE,
                false,
                Optional.empty(),
                Optional.empty(),
                ChatMessageType.TEXT,
                Optional.empty(),
                new HashSet<>());
    }

    // The message with the given fields and the signature of the other message
    private static MuSigOpenTradeMessage copy(MuSigOpenTradeMessage signed,
                                              String tradeId,
                                              String messageId,
                                              String channelId,
                                              UserProfile receiver,
                                              String text,
                                              Optional<Citation> citation,
                                              long date,
                                              boolean wasEdited,
                                              ChatMessageType type) {
        return new MuSigOpenTradeMessage(tradeId, messageId, ChatChannelDomain.MU_SIG_OPEN_TRADES, channelId,
                signed.getSenderUserProfile(), receiver.getId(), receiver.getNetworkId(), text, citation,
                date, wasEdited, Optional.empty(), Optional.empty(), type, Optional.empty(), new HashSet<>(),
                signed.getSenderSignature());
    }

    private static MuSigOpenTradeMessage withSignatureOf(MuSigOpenTradeMessage message, MuSigOpenTradeMessage signed) {
        return new MuSigOpenTradeMessage(message.getTradeId(), message.getId(), ChatChannelDomain.MU_SIG_OPEN_TRADES,
                message.getChannelId(), message.getSenderUserProfile(), message.getReceiverUserProfileId(),
                message.getReceiverNetworkId(), message.getText().orElse(null), message.getCitation(),
                message.getDate(), false, Optional.empty(), Optional.empty(), message.getChatMessageType(),
                Optional.empty(), new HashSet<>(), signed.getSenderSignature());
    }

    static UserIdentity createUserIdentity(String nickName, KeyPair keyPair) {
        Address address = Address.from("127.0.0.1", 1000);
        NetworkId networkId = new NetworkId(new AddressByTransportTypeMap(Map.of(address.getTransportType(), address)),
                new PubKey(keyPair.getPublic(), nickName));
        KeyBundle keyBundle = new KeyBundle(nickName, keyPair, TorKeyGeneration.generateKeyPair(),
                I2PKeyGeneration.generateKeyPair());
        UserProfile userProfile = new UserProfile(0,
                nickName,
                new ProofOfWork(networkId.getPubKeyHash(), 0, null, 1, new byte[72], 0),
                0,
                networkId,
                "",
                "",
                "");
        return new UserIdentity(new Identity(nickName, networkId, keyBundle), userProfile);
    }
}

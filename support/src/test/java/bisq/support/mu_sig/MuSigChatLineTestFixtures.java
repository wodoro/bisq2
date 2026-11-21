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

package bisq.support.mu_sig;

import bisq.chat.ChatMessageType;
import bisq.chat.mu_sig.open_trades.MuSigOpenTradeChannel;
import bisq.chat.mu_sig.open_trades.MuSigOpenTradeMessage;
import bisq.common.data.ByteArray;
import bisq.security.SignatureUtil;
import bisq.user.profile.UserProfile;

import java.security.GeneralSecurityException;
import java.security.KeyPair;
import java.util.HashSet;
import java.util.Optional;

// Lines of a MuSig trade chat for the tests of the dispute agents (SR-32)
public final class MuSigChatLineTestFixtures {
    private MuSigChatLineTestFixtures() {
    }

    public static MuSigOpenTradeMessage line(String tradeId,
                                             String messageId,
                                             UserProfile sender,
                                             UserProfile receiver,
                                             String text) {
        return new MuSigOpenTradeMessage(tradeId,
                messageId,
                MuSigOpenTradeChannel.createId(tradeId),
                sender,
                receiver.getId(),
                receiver.getNetworkId(),
                text,
                Optional.empty(),
                System.currentTimeMillis(),
                false,
                Optional.empty(),
                Optional.empty(),
                ChatMessageType.TEXT,
                Optional.empty(),
                new HashSet<>());
    }

    public static MuSigOpenTradeMessage signed(MuSigOpenTradeMessage line, KeyPair senderKeyPair) {
        try {
            return line.withSenderSignature(senderKeyPair);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    // The line in the sender's name with a signature of another key over its preimage: a trader who forges a line of
    // its peer holds only its own key
    public static MuSigOpenTradeMessage signedWithAnotherKey(MuSigOpenTradeMessage line, KeyPair otherKeyPair) {
        try {
            byte[] signature = SignatureUtil.sign(line.getSenderSignaturePreimage(), otherKeyPair.getPrivate());
            return new MuSigOpenTradeMessage(line.getTradeId(), line.getId(), line.getChatChannelDomain(),
                    line.getChannelId(), line.getSenderUserProfile(), line.getReceiverUserProfileId(),
                    line.getReceiverNetworkId(), line.getText().orElse(null), line.getCitation(), line.getDate(),
                    line.isWasEdited(), line.getMediator(), line.getArbitrator(), line.getChatMessageType(),
                    line.getMuSigOffer(), new HashSet<>(), Optional.of(new ByteArray(signature)));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }
}

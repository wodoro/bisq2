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

package bisq.trade.mu_sig.messages.network.mu_sig_data;

import bisq.common.encoding.Hex;
import bisq.common.proto.UnresolvableProtobufException;
import bisq.trade.mu_sig.MuSigTestKeys;
import bisq.trade.mu_sig.messages.grpc.DepositPsbt;
import bisq.trade.mu_sig.messages.grpc.NonceSharesMessage;
import com.google.protobuf.ByteString;
import org.junit.jupiter.api.Test;

import java.util.Arrays;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

// The nonce shares arrive from the peer in SetupTradeMessage_B and SetupTradeMessage_C
class NonceSharesTest {
    @Test
    void anEmptyHalfDepositPsbtIsRejected() {
        assertThatThrownBy(() -> NonceShares.fromProto(withHalfDepositPsbt(new byte[0])))
                .isInstanceOf(UnresolvableProtobufException.class);
    }

    @Test
    void aHalfDepositPsbtAboveTheLimitIsRejected() {
        assertThatThrownBy(() -> NonceShares.fromProto(withHalfDepositPsbt(new byte[DepositPsbt.MAX_LENGTH + 1])))
                .isInstanceOf(UnresolvableProtobufException.class);
    }

    @Test
    void aHalfDepositPsbtAtTheLimitSurvivesTheProtoRoundTrip() throws UnresolvableProtobufException {
        NonceShares nonceShares = NonceShares.fromProto(withHalfDepositPsbt(new byte[DepositPsbt.MAX_LENGTH]));

        assertThat(NonceShares.fromProto(nonceShares.toProto(false))).isEqualTo(nonceShares);
    }

    // Our own daemon's answer goes through the same check before it is sent to the peer. musigd always serializes the
    // half deposit PSBT into NonceSharesMessage, so an empty one is a daemon fault and stops the setup step at once.
    @Test
    void anAnswerOfTheDaemonWithoutAHalfDepositPsbtIsRejected() throws UnresolvableProtobufException {
        NonceSharesMessage message = NonceSharesMessage.fromProto(daemonAnswer(new byte[0]));

        assertThatThrownBy(() -> NonceShares.from(message))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void anAnswerOfTheDaemonWithAHalfDepositPsbtIsAccepted() throws UnresolvableProtobufException {
        NonceShares nonceShares = NonceShares.from(NonceSharesMessage.fromProto(daemonAnswer(new byte[100])));

        assertThat(nonceShares.getHalfDepositPsbt()).hasSize(100);
    }

    private static bisq.trade.protobuf.NonceSharesMessage daemonAnswer(byte[] halfDepositPsbt) {
        ByteString nonce = ByteString.copyFrom(MuSigTestKeys.pubNonce());
        return bisq.trade.protobuf.NonceSharesMessage.newBuilder()
                .setWarningTxFeeBumpAddress(MuSigTestKeys.ADDRESS)
                .setRedirectTxFeeBumpAddress(MuSigTestKeys.ADDRESS)
                .setClaimTxPayoutAddress(MuSigTestKeys.ADDRESS)
                .setHalfDepositPsbt(ByteString.copyFrom(halfDepositPsbt))
                .setSwapTxInputNonceShare(nonce)
                .setBuyersWarningTxBuyerInputNonceShare(nonce)
                .setBuyersWarningTxSellerInputNonceShare(nonce)
                .setSellersWarningTxBuyerInputNonceShare(nonce)
                .setSellersWarningTxSellerInputNonceShare(nonce)
                .setBuyersRedirectTxInputNonceShare(nonce)
                .setSellersRedirectTxInputNonceShare(nonce)
                .setBuyersClaimTxInputNonceShare(nonce)
                .setSellersClaimTxInputNonceShare(nonce)
                .build();
    }

    // Messages B and C print their nonce shares, so the half deposit PSBT and the addresses of the trader stay out of
    // the text of the nonce shares, also if the class gets a printing toString later
    @Test
    void theHalfDepositPsbtAndTheAddressesAreNotPrinted() throws UnresolvableProtobufException {
        byte[] psbt = {0x70, 0x73, 0x62, 0x74, (byte) 0xff, 0x11, 0x22, 0x33};
        NonceShares nonceShares = NonceShares.fromProto(withHalfDepositPsbt(psbt));

        String decimal = Arrays.toString(psbt);
        assertThat(nonceShares.toString())
                .doesNotContainIgnoringCase(Hex.encode(psbt))
                .doesNotContain(decimal.substring(1, decimal.length() - 1))
                .doesNotContain(nonceShares.getWarningTxFeeBumpAddress())
                .doesNotContain(nonceShares.getRedirectTxFeeBumpAddress())
                .doesNotContain(nonceShares.getClaimTxPayoutAddress());
    }

    // A valid peer message with the given half deposit PSBT
    static bisq.trade.protobuf.NonceShares withHalfDepositPsbt(byte[] halfDepositPsbt) {
        try {
            return NonceShares.from(NonceSharesMessage.fromProto(daemonAnswer(new byte[1]))).toProto(false).toBuilder()
                    .setHalfDepositPsbt(ByteString.copyFrom(halfDepositPsbt))
                    .build();
        } catch (UnresolvableProtobufException e) {
            throw new IllegalStateException(e);
        }
    }
}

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

import bisq.common.proto.UnresolvableProtobufException;
import bisq.trade.mu_sig.messages.grpc.DepositPsbt;
import bisq.trade.mu_sig.messages.grpc.NonceSharesMessage;
import com.google.protobuf.ByteString;
import org.junit.jupiter.api.Test;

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

    // The shape of MockMusigServer.getNonceShares
    @Test
    void anAnswerOfTheDaemonWithAHalfDepositPsbtIsAccepted() throws UnresolvableProtobufException {
        NonceShares nonceShares = NonceShares.from(NonceSharesMessage.fromProto(daemonAnswer(new byte[100])));

        assertThat(nonceShares.getHalfDepositPsbt()).hasSize(100);
    }

    private static bisq.trade.protobuf.NonceSharesMessage daemonAnswer(byte[] halfDepositPsbt) {
        return bisq.trade.protobuf.NonceSharesMessage.newBuilder()
                .setWarningTxFeeBumpAddress("tb1qexamplewarning")
                .setRedirectTxFeeBumpAddress("tb1qexampleredirect")
                .setHalfDepositPsbt(ByteString.copyFrom(halfDepositPsbt))
                .setSwapTxInputNonceShare(ByteString.copyFrom(new byte[32]))
                .build();
    }

    private static bisq.trade.protobuf.NonceShares withHalfDepositPsbt(byte[] halfDepositPsbt) {
        return bisq.trade.protobuf.NonceShares.newBuilder()
                .setHalfDepositPsbt(ByteString.copyFrom(halfDepositPsbt))
                .build();
    }
}

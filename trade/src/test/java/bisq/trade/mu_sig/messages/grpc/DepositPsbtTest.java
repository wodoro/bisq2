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

package bisq.trade.mu_sig.messages.grpc;

import bisq.common.proto.UnresolvableProtobufException;
import com.google.protobuf.ByteString;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class DepositPsbtTest {
    @Test
    void anEmptyDepositPsbtIsRejected() {
        assertThrows(IllegalArgumentException.class, () -> new DepositPsbt(new byte[0]));
        assertThrows(UnresolvableProtobufException.class,
                () -> DepositPsbt.fromProto(bisq.trade.protobuf.DepositPsbt.newBuilder().build()));
    }

    @Test
    void aDepositPsbtAboveTheSizeLimitIsRejected() {
        assertThrows(IllegalArgumentException.class, () -> new DepositPsbt(new byte[DepositPsbt.MAX_LENGTH + 1]));
    }

    // About the size of a signed deposit PSBT at the daemon's limit of 126 inputs and 126 outputs per half PSBT, by the
    // estimate behind MAX_LENGTH. The first bound of 100 000 bytes did not fit it.
    @Test
    void aDepositPsbtOfTheDaemonsInputLimitSurvivesTheProtoRoundTrip() throws UnresolvableProtobufException {
        byte[] bytes = new byte[110_000];
        bytes[0] = 0x70;

        DepositPsbt restored = DepositPsbt.fromProto(new DepositPsbt(bytes).toProto(false));

        assertArrayEquals(bytes, restored.getDepositPsbt());
    }

    @Test
    void aDepositPsbtWithinTheLimitsSurvivesTheProtoRoundTrip() throws UnresolvableProtobufException {
        byte[] bytes = new byte[DepositPsbt.MAX_LENGTH];
        bytes[0] = 0x70;

        DepositPsbt restored = DepositPsbt.fromProto(bisq.trade.protobuf.DepositPsbt.newBuilder()
                .setDepositPsbt(ByteString.copyFrom(bytes))
                .build());

        assertArrayEquals(bytes, restored.getDepositPsbt());
    }
}

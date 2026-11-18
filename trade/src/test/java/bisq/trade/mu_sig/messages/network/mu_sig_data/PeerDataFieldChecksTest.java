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
import bisq.trade.mu_sig.MuSigTestKeys;
import bisq.trade.mu_sig.messages.grpc.PartialSignaturesMessage;
import com.google.common.base.Throwables;
import com.google.protobuf.ByteString;
import com.google.protobuf.Descriptors.FieldDescriptor;
import com.google.protobuf.Message;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.catchThrowable;

// SR-24: every field of the peer data classes is wired to its own structural check. The primitives are tested in
// Secp256k1EncodingsTest; here each field of a valid message is broken alone, so a field which is checked twice while
// another is never checked fails a case named after that field.
class PeerDataFieldChecksTest {
    // Fields whose check accepts any value of the valid length (a hash, the PSBT bounded by size only)
    private static final Set<String> ANY_VALUE_OF_ITS_LENGTH = Set.of("swapTxInputSighash", "swapTxOutputsHash",
            "halfDepositPsbt");

    private interface Resolver {
        void resolve(Message proto) throws UnresolvableProtobufException;
    }

    @Test
    void everyFieldOfNonceSharesIsChecked() {
        checkEveryField(NonceSharesTest.withHalfDepositPsbt(new byte[1]),
                proto -> NonceShares.fromProto((bisq.trade.protobuf.NonceShares) proto));
    }

    @Test
    void everyFieldOfPubKeySharesIsChecked() {
        checkEveryField(bisq.trade.protobuf.PubKeyShares.newBuilder()
                        .setBuyerOutputPubKeyShare(ByteString.copyFrom(MuSigTestKeys.point()))
                        .setSellerOutputPubKeyShare(ByteString.copyFrom(MuSigTestKeys.point()))
                        .setMultisigScriptKey(ByteString.copyFrom(MuSigTestKeys.xOnlyKey()))
                        .build(),
                proto -> PubKeyShares.fromProto((bisq.trade.protobuf.PubKeyShares) proto));
    }

    @Test
    void everyFieldOfPartialSignaturesIsChecked() throws UnresolvableProtobufException {
        checkEveryField(sellersPartialSignatures(),
                proto -> PartialSignatures.fromProto((bisq.trade.protobuf.PartialSignatures) proto));
    }

    @Test
    void everyFieldOfSwapTxSignatureIsChecked() {
        checkEveryField(bisq.trade.protobuf.SwapTxSignature.newBuilder()
                        .setPeerOutputPrvKeyShare(ByteString.copyFrom(MuSigTestKeys.scalar(1)))
                        .build(),
                proto -> SwapTxSignature.fromProto((bisq.trade.protobuf.SwapTxSignature) proto));
    }

    // The Swap Tx fields are absent where the protocol omits them, so an absent optional field is accepted
    @Test
    void theOptionalFieldsOfPartialSignaturesMayBeAbsent() throws UnresolvableProtobufException {
        bisq.trade.protobuf.PartialSignatures valid = sellersPartialSignatures();
        for (String name : List.of("swapTxInputPartialSignature", "swapTxInputSighash", "swapTxOutputsHash")) {
            FieldDescriptor field = valid.getDescriptorForType().findFieldByName(name);
            bisq.trade.protobuf.PartialSignatures without = valid.toBuilder().clearField(field).build();

            assertThatCode(() -> PartialSignatures.fromProto(without)).as(name).doesNotThrowAnyException();
        }
    }

    private static void checkEveryField(Message valid, Resolver resolver) {
        assertThatCode(() -> resolver.resolve(valid)).doesNotThrowAnyException();
        List<FieldDescriptor> fields = valid.getDescriptorForType().getFields();
        assertThat(fields).isNotEmpty();
        for (FieldDescriptor field : fields) {
            String name = field.getName();
            if (field.getType() == FieldDescriptor.Type.STRING) {
                assertRefused(resolver, valid.toBuilder().setField(field, "").build(), name, "empty");
                assertRefused(resolver, valid.toBuilder().setField(field, "bc1q wk").build(), name, "with a space");
                assertRefused(resolver, valid.toBuilder()
                                .setField(field, "a".repeat(Secp256k1Encodings.MAX_ADDRESS_LENGTH + 1)).build(),
                        name, "above the maximum length");
                continue;
            }
            assertThat(field.getType()).as(name).isEqualTo(FieldDescriptor.Type.BYTES);
            assertRefused(resolver, valid.toBuilder().setField(field, ByteString.EMPTY).build(), name, "empty");
            if (!name.equals("halfDepositPsbt")) {
                // One byte short and one byte long of a valid value: each field checks its own length
                ByteString validValue = (ByteString) valid.getField(field);
                assertRefused(resolver, valid.toBuilder().setField(field, validValue.substring(1)).build(),
                        name, "one byte short");
                assertRefused(resolver, valid.toBuilder()
                                .setField(field, validValue.concat(ByteString.copyFrom(new byte[1]))).build(),
                        name, "one byte long");
            }
            if (!ANY_VALUE_OF_ITS_LENGTH.contains(name)) {
                // All 0xff: an invalid prefix for a point, above the field size for a coordinate, at or above the
                // group order for a scalar
                byte[] outOfRange = new byte[((ByteString) valid.getField(field)).size()];
                Arrays.fill(outOfRange, (byte) 0xff);
                assertRefused(resolver, valid.toBuilder().setField(field, ByteString.copyFrom(outOfRange)).build(),
                        name, "out of range");
            }
        }
    }

    private static void assertRefused(Resolver resolver, Message broken, String field, String how) {
        Throwable thrown = catchThrowable(() -> resolver.resolve(broken));

        assertThat(thrown).as("%s %s", field, how).isInstanceOf(UnresolvableProtobufException.class);
        if (!field.equals("halfDepositPsbt")) {
            // The check that refused is the one of this field
            assertThat(Throwables.getRootCause(thrown).getMessage()).as("%s %s", field, how).contains(field);
        }
    }

    private static bisq.trade.protobuf.PartialSignatures sellersPartialSignatures() throws UnresolvableProtobufException {
        return PartialSignatures.from(PartialSignaturesMessage.fromProto(PartialSignaturesTest.sellersDaemonAnswer()),
                false).toProto(false);
    }
}

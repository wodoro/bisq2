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
import com.google.protobuf.ByteString;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;

import java.util.HexFormat;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;

// SR-24: the peer's keys, nonces, signatures and key share must have the form musigd decodes, and no stricter one
class Secp256k1EncodingsTest {
    private static final String P_HEX = "fffffffffffffffffffffffffffffffffffffffffffffffffffffffefffffc2f";
    private static final String N_HEX = "fffffffffffffffffffffffffffffffebaaedce6af48a03bbfd25e8cd0364141";
    private static final String N_MINUS_ONE_HEX = "fffffffffffffffffffffffffffffffebaaedce6af48a03bbfd25e8cd0364140";
    // x = 5 has no y on secp256k1; x = 1 has one
    private static final String OFF_CURVE_X = "00".repeat(31) + "05";
    private static final String ON_CURVE_X = "00".repeat(31) + "01";

    @Test
    void everyPublicKeyEncodingOfAPointIsAccepted() {
        String x = MuSigTestKeys.GENERATOR_HEX.substring(2);
        String y = MuSigTestKeys.GENERATOR_Y_HEX;
        accept(() -> Secp256k1Encodings.checkPoint(hex("02" + x), "key"));
        accept(() -> Secp256k1Encodings.checkPoint(hex("03" + x), "key"));
        accept(() -> Secp256k1Encodings.checkPoint(hex("02" + ON_CURVE_X), "key"));
        accept(() -> Secp256k1Encodings.checkPoint(hex("04" + x + y), "key"));
        // The generator's y is even, so its hybrid prefix is 06
        accept(() -> Secp256k1Encodings.checkPoint(hex("06" + x + y), "key"));
    }

    @Test
    void anythingButAPointIsRefusedAsPublicKey() {
        String x = MuSigTestKeys.GENERATOR_HEX.substring(2);
        String y = MuSigTestKeys.GENERATOR_Y_HEX;
        refuse(() -> Secp256k1Encodings.checkPoint(new byte[33], "key"));
        refuse(() -> Secp256k1Encodings.checkPoint(hex("05" + x), "key"));
        refuse(() -> Secp256k1Encodings.checkPoint(hex("02" + OFF_CURVE_X), "key"));
        refuse(() -> Secp256k1Encodings.checkPoint(hex("02" + P_HEX), "key"));
        refuse(() -> Secp256k1Encodings.checkPoint(hex(x), "key"));
        refuse(() -> Secp256k1Encodings.checkPoint(hex("07" + x + y), "key"));
        refuse(() -> Secp256k1Encodings.checkPoint(hex("04" + x + x), "key"));
        refuse(() -> Secp256k1Encodings.checkPoint(new byte[0], "key"));
    }

    @Test
    void anXOnlyKeyMustBeAnXCoordinateOnTheCurve() {
        accept(() -> Secp256k1Encodings.checkXOnlyKey(MuSigTestKeys.xOnlyKey(), "key"));
        accept(() -> Secp256k1Encodings.checkXOnlyKey(hex(ON_CURVE_X), "key"));
        refuse(() -> Secp256k1Encodings.checkXOnlyKey(hex(OFF_CURVE_X), "key"));
        refuse(() -> Secp256k1Encodings.checkXOnlyKey(hex(P_HEX), "key"));
        refuse(() -> Secp256k1Encodings.checkXOnlyKey(MuSigTestKeys.point(), "key"));
    }

    @Test
    void aPublicNonceIsTwoCompressedPoints() {
        accept(() -> Secp256k1Encodings.checkPubNonce(MuSigTestKeys.pubNonce(), "nonce"));
        refuse(() -> Secp256k1Encodings.checkPubNonce(new byte[66], "nonce"));
        refuse(() -> Secp256k1Encodings.checkPubNonce(hex(MuSigTestKeys.GENERATOR_HEX + "02" + OFF_CURVE_X), "nonce"));
        refuse(() -> Secp256k1Encodings.checkPubNonce(MuSigTestKeys.point(), "nonce"));
        refuse(() -> Secp256k1Encodings.checkPubNonce(new byte[32], "nonce"));
    }

    @Test
    void aPartialSignatureIsAScalarBelowTheOrderAndMayBeZero() {
        accept(() -> Secp256k1Encodings.checkMaybeScalar(new byte[32], "sig"));
        accept(() -> Secp256k1Encodings.checkMaybeScalar(hex(N_MINUS_ONE_HEX), "sig"));
        refuse(() -> Secp256k1Encodings.checkMaybeScalar(hex(N_HEX), "sig"));
        refuse(() -> Secp256k1Encodings.checkMaybeScalar(new byte[31], "sig"));
        refuse(() -> Secp256k1Encodings.checkMaybeScalar(new byte[64], "sig"));
    }

    @Test
    void aPrivateKeyShareMustNotBeZero() {
        accept(() -> Secp256k1Encodings.checkScalar(MuSigTestKeys.scalar(1), "share"));
        refuse(() -> Secp256k1Encodings.checkScalar(new byte[32], "share"));
        refuse(() -> Secp256k1Encodings.checkScalar(hex(N_HEX), "share"));
    }

    @Test
    void anAddressIsBoundedAscii() {
        accept(() -> Secp256k1Encodings.checkAddress(MuSigTestKeys.ADDRESS, "address"));
        accept(() -> Secp256k1Encodings.checkAddress("2N2x2bA28AsLZZEHss4SjFoyToQV5YYZsJM", "address"));
        refuse(() -> Secp256k1Encodings.checkAddress("", "address"));
        refuse(() -> Secp256k1Encodings.checkAddress("b".repeat(91), "address"));
        refuse(() -> Secp256k1Encodings.checkAddress("bcrt1q wk6p", "address"));
        refuse(() -> Secp256k1Encodings.checkAddress("bcrt1q\u00e9", "address"));
    }

    // The checks run in the constructors, so a peer message with such a value does not resolve
    @Test
    void thePeerDataClassesRefuseAnInvalidValueAtTheTrustBoundary() {
        assertThatThrownBy(() -> PubKeyShares.fromProto(bisq.trade.protobuf.PubKeyShares.newBuilder()
                .setBuyerOutputPubKeyShare(ByteString.copyFrom(MuSigTestKeys.point()))
                .setSellerOutputPubKeyShare(ByteString.copyFrom(new byte[33]))
                .setMultisigScriptKey(ByteString.copyFrom(MuSigTestKeys.xOnlyKey()))
                .build())).isInstanceOf(UnresolvableProtobufException.class);
        assertThatThrownBy(() -> SwapTxSignature.fromProto(bisq.trade.protobuf.SwapTxSignature.newBuilder()
                .setPeerOutputPrvKeyShare(ByteString.copyFrom(new byte[32])).build()))
                .isInstanceOf(UnresolvableProtobufException.class);
        assertThatThrownBy(() -> NonceShares.fromProto(NonceSharesTest.withHalfDepositPsbt(new byte[1]).toBuilder()
                .setSellersClaimTxInputNonceShare(ByteString.copyFrom(new byte[66])).build()))
                .isInstanceOf(UnresolvableProtobufException.class);
        assertThatThrownBy(() -> PartialSignatures.fromProto(PartialSignatures.from(
                        bisq.trade.mu_sig.messages.grpc.PartialSignaturesMessage.fromProto(
                                PartialSignaturesTest.sellersDaemonAnswer()), false).toProto(false).toBuilder()
                .setPeersRedirectTxInputPartialSignature(ByteString.copyFrom(hex(N_HEX))).build()))
                .isInstanceOf(UnresolvableProtobufException.class);
    }

    @Test
    void validPeerDataResolves() throws UnresolvableProtobufException {
        PubKeyShares.fromProto(bisq.trade.protobuf.PubKeyShares.newBuilder()
                .setBuyerOutputPubKeyShare(ByteString.copyFrom(MuSigTestKeys.point()))
                .setSellerOutputPubKeyShare(ByteString.copyFrom(MuSigTestKeys.point()))
                .setMultisigScriptKey(ByteString.copyFrom(MuSigTestKeys.xOnlyKey()))
                .build());
        SwapTxSignature.fromProto(bisq.trade.protobuf.SwapTxSignature.newBuilder()
                .setPeerOutputPrvKeyShare(ByteString.copyFrom(MuSigTestKeys.scalar(1))).build());
        NonceShares.fromProto(NonceSharesTest.withHalfDepositPsbt(new byte[1]));
    }

    private static byte[] hex(String value) {
        return HexFormat.of().parseHex(value);
    }

    private static void accept(Executable check) {
        assertDoesNotThrow(check);
    }

    private static void refuse(Executable check) {
        assertThatThrownBy(check::execute).isInstanceOf(IllegalArgumentException.class);
    }
}

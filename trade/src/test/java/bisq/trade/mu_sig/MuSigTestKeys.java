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

package bisq.trade.mu_sig;

import bisq.common.proto.UnresolvableProtobufException;
import bisq.security.keys.I2PKeyPair;
import bisq.security.keys.KeyGeneration;
import bisq.security.keys.TorKeyGeneration;
import bisq.security.keys.TorKeyPair;
import com.google.protobuf.ByteString;

import java.security.GeneralSecurityException;
import java.security.KeyPair;
import java.security.PrivateKey;
import java.security.interfaces.ECPublicKey;
import java.security.spec.ECPoint;
import java.util.Arrays;
import java.util.HexFormat;

// Values which pass the structural checks of the MuSig data classes (SR-24), as a real daemon would send them
public final class MuSigTestKeys {
    // The secp256k1 generator point, compressed
    public static final String GENERATOR_HEX = "0279be667ef9dcbbac55a06295ce870b07029bfcdb2dce28d959f2815b16f81798";
    public static final String GENERATOR_Y_HEX = "483ada7726a3c4655da4fbfc0e1108a8fd17b448a68554199c47d08ffb10d4b8";
    public static final String ADDRESS = "bcrt1qwk6p86mzqmstcsg99qlu2mhsp3766u68jktv6k";

    private MuSigTestKeys() {
    }

    public static byte[] point() {
        return HexFormat.of().parseHex(GENERATOR_HEX);
    }

    public static byte[] xOnlyKey() {
        return HexFormat.of().parseHex(GENERATOR_HEX.substring(2));
    }

    public static byte[] pubNonce() {
        return HexFormat.of().parseHex(GENERATOR_HEX + GENERATOR_HEX);
    }

    public static byte[] scalar(int lastByte) {
        byte[] bytes = new byte[32];
        bytes[31] = (byte) lastByte;
        return bytes;
    }

    // Another point per seed, for data in which each field needs a value of its own
    public static byte[] point(int seed) {
        ECPoint point = ((ECPublicKey) ecKeyPair(seed).getPublic()).getW();
        byte[] compressed = new byte[33];
        compressed[0] = (byte) (point.getAffineY().testBit(0) ? 3 : 2);
        byte[] x = point.getAffineX().toByteArray();
        // BigInteger adds a sign byte or drops leading zeros
        int length = Math.min(x.length, 32);
        System.arraycopy(x, x.length - length, compressed, 33 - length, length);
        return compressed;
    }

    public static byte[] xOnlyKey(int seed) {
        return Arrays.copyOfRange(point(seed), 1, 33);
    }

    public static byte[] pubNonce(int seed) {
        byte[] nonce = Arrays.copyOf(point(2 * seed), 66);
        System.arraycopy(point(2 * seed + 1), 0, nonce, 33, 33);
        return nonce;
    }

    // Only the form of an address is checked, so this one has no valid checksum
    public static String address(int seed) {
        return "bcrt1qthrowaway" + seed;
    }

    // The PKCS#8 form of a secp256k1 private key without the optional public key; the 32 bytes of the scalar follow
    private static final String EC_PRIVATE_KEY_PREFIX_HEX =
            "303e020100301006072a8648ce3d020106052b8104000a042730250201010420";

    /**
     * Throwaway keys which are the same in every run, for stored test data such as the golden trades. The private key
     * is the scalar {@code seed}, which anyone can derive, so it must never protect anything.
     */
    public static KeyPair ecKeyPair(int seed) {
        try {
            PrivateKey privateKey = KeyGeneration.generatePrivate(
                    HexFormat.of().parseHex(EC_PRIVATE_KEY_PREFIX_HEX + HexFormat.of().formatHex(scalar(seed))));
            return new KeyPair(KeyGeneration.deriveEcPublicKey(privateKey), privateKey);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    public static TorKeyPair torKeyPair(int seed) {
        return TorKeyGeneration.generateKeyPair(hash(seed));
    }

    // The I2P key bytes are not checked when a trade is read, so fixed bytes stand in for them
    public static I2PKeyPair i2pKeyPair(int seed) {
        try {
            return I2PKeyPair.fromProto(bisq.security.protobuf.I2PKeyPair.newBuilder()
                    .setIdentityBytes(ByteString.copyFrom(hash(seed)))
                    .setDestinationBytes(ByteString.copyFrom(hash(seed + 1)))
                    .build());
        } catch (UnresolvableProtobufException e) {
            throw new IllegalStateException(e);
        }
    }

    public static byte[] hash(int value) {
        byte[] bytes = new byte[32];
        Arrays.fill(bytes, (byte) value);
        return bytes;
    }
}

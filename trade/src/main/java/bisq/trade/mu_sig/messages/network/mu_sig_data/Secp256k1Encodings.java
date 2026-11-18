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

import java.math.BigInteger;

import static com.google.common.base.Preconditions.checkArgument;

/**
 * Structural checks of the secp256k1 encodings which the peer sends in the MuSig setup messages (SR-24). They accept
 * exactly what musigd's decoders accept (bisq-musig rpc/src/pb/convert.rs: secp256k1 Point, XOnlyPublicKey,
 * musig2 PubNonce, Scalar and MaybeScalar), so that a value bisq2 accepts is never refused later by its own daemon,
 * and a value bisq2 refuses would also be refused there. They do not check signatures.
 */
public final class Secp256k1Encodings {
    // The field prime p = 2^256 - 2^32 - 977 and the group order n
    private static final BigInteger P = new BigInteger(
            "FFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFEFFFFFC2F", 16);
    private static final BigInteger N = new BigInteger(
            "FFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFEBAAEDCE6AF48A03BBFD25E8CD0364141", 16);
    private static final BigInteger SEVEN = BigInteger.valueOf(7);
    private static final BigInteger EULER_EXPONENT = P.subtract(BigInteger.ONE).shiftRight(1);
    static final int SCALAR_LENGTH = 32;
    static final int X_ONLY_LENGTH = 32;
    static final int COMPRESSED_POINT_LENGTH = 33;
    static final int UNCOMPRESSED_POINT_LENGTH = 65;
    static final int PUB_NONCE_LENGTH = 2 * COMPRESSED_POINT_LENGTH;
    static final int HASH_LENGTH = 32;
    // Bech32 addresses have at most 90 characters, base58 ones less
    static final int MAX_ADDRESS_LENGTH = 90;

    private Secp256k1Encodings() {
    }

    /**
     * A public key (secp256k1 PublicKey::from_slice): 33 bytes compressed (02, 03), or 65 bytes uncompressed (04) or
     * hybrid (06, 07), of a point on the curve. The point at infinity has no such encoding.
     */
    static void checkPoint(byte[] encoded, String name) {
        checkArgument(encoded.length == COMPRESSED_POINT_LENGTH || encoded.length == UNCOMPRESSED_POINT_LENGTH,
                "%s must be a public key of 33 or 65 bytes", name);
        checkArgument(isPoint(encoded), "%s is not a point on secp256k1", name);
    }

    // A BIP340 x-only public key: 32 bytes, an x coordinate below p of a point on the curve
    static void checkXOnlyKey(byte[] encoded, String name) {
        checkArgument(encoded.length == X_ONLY_LENGTH, "%s must be an x-only key of 32 bytes", name);
        BigInteger x = new BigInteger(1, encoded);
        checkArgument(x.compareTo(P) < 0 && hasY(x), "%s is not an x coordinate on secp256k1", name);
    }

    // A MuSig2 public nonce (BIP327): two compressed points
    static void checkPubNonce(byte[] encoded, String name) {
        checkArgument(encoded.length == PUB_NONCE_LENGTH, "%s must be a public nonce of 66 bytes", name);
        byte[] first = new byte[COMPRESSED_POINT_LENGTH];
        byte[] second = new byte[COMPRESSED_POINT_LENGTH];
        System.arraycopy(encoded, 0, first, 0, COMPRESSED_POINT_LENGTH);
        System.arraycopy(encoded, COMPRESSED_POINT_LENGTH, second, 0, COMPRESSED_POINT_LENGTH);
        checkArgument(isPoint(first) && isPoint(second), "%s holds a point which is not on secp256k1", name);
    }

    // A partial signature (MaybeScalar): 32 bytes below n; zero is allowed
    static void checkMaybeScalar(byte[] encoded, String name) {
        checkArgument(encoded.length == SCALAR_LENGTH, "%s must be a scalar of 32 bytes", name);
        checkArgument(new BigInteger(1, encoded).compareTo(N) < 0, "%s is not below the group order", name);
    }

    // A private key share (Scalar): 32 bytes, not zero and below n
    public static void checkScalar(byte[] encoded, String name) {
        checkMaybeScalar(encoded, name);
        checkArgument(new BigInteger(1, encoded).signum() != 0, "%s must not be zero", name);
    }

    static void checkHash(byte[] encoded, String name) {
        checkArgument(encoded.length == HASH_LENGTH, "%s must be a hash of 32 bytes", name);
    }

    // The daemon parses the address for any network (Address<NetworkUnchecked>) and checks it later against the
    // trade's network; here only the form is bounded, so that no unbounded or non-ASCII text is stored or sent
    static void checkAddress(String address, String name) {
        checkArgument(!address.isEmpty() && address.length() <= MAX_ADDRESS_LENGTH,
                "%s must be an address of 1 to %s characters", name, MAX_ADDRESS_LENGTH);
        for (int i = 0; i < address.length(); i++) {
            char c = address.charAt(i);
            checkArgument((c >= '0' && c <= '9') || (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z'),
                    "%s holds a character which no Bitcoin address has", name);
        }
    }

    private static boolean isPoint(byte[] encoded) {
        int prefix = encoded[0] & 0xff;
        if (encoded.length == COMPRESSED_POINT_LENGTH) {
            if (prefix != 0x02 && prefix != 0x03) {
                return false;
            }
            BigInteger x = coordinate(encoded, 1);
            return x.compareTo(P) < 0 && hasY(x);
        }
        if (prefix != 0x04 && prefix != 0x06 && prefix != 0x07) {
            return false;
        }
        BigInteger x = coordinate(encoded, 1);
        BigInteger y = coordinate(encoded, 33);
        if (x.compareTo(P) >= 0 || y.compareTo(P) >= 0) {
            return false;
        }
        // A hybrid encoding states the parity of y in its prefix
        if (prefix != 0x04 && y.testBit(0) != (prefix == 0x07)) {
            return false;
        }
        return y.multiply(y).mod(P).equals(rightHandSide(x));
    }

    // y^2 = x^3 + 7 has a solution if the right side is a square mod p (Euler's criterion); it is never zero on
    // secp256k1, which has no point of order two
    private static boolean hasY(BigInteger x) {
        return rightHandSide(x).modPow(EULER_EXPONENT, P).equals(BigInteger.ONE);
    }

    private static BigInteger rightHandSide(BigInteger x) {
        return x.modPow(BigInteger.valueOf(3), P).add(SEVEN).mod(P);
    }

    private static BigInteger coordinate(byte[] encoded, int offset) {
        byte[] value = new byte[32];
        System.arraycopy(encoded, offset, value, 0, 32);
        return new BigInteger(1, value);
    }
}

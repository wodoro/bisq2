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

package bisq.wallet;

import javax.crypto.Mac;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;
import javax.crypto.spec.SecretKeySpec;
import java.io.ByteArrayOutputStream;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.text.Normalizer;
import java.util.Arrays;
import java.util.List;

/**
 * Test-only derivation of the BIP39 seed and the BIP32 master key of seed words, as an independent check of the keys
 * which musigd derives. The child keys of BIP86 are left to Bitcoin Core: {@link #externalDescriptor} gives the
 * descriptor which `deriveaddresses` expands, so this class needs no elliptic curve code. The master key is as secret
 * as the seed words: callers never log it or put it into a message.
 */
final class Bip39Bip86Derivation {
    static final byte[] MAINNET_PRIVATE = {0x04, (byte) 0x88, (byte) 0xAD, (byte) 0xE4};
    static final byte[] TESTNET_PRIVATE = {0x04, 0x35, (byte) 0x83, (byte) 0x94};
    private static final BigInteger SECP256K1_ORDER =
            new BigInteger("FFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFEBAAEDCE6AF48A03BBFD25E8CD0364141", 16);
    private static final String BASE58 = "123456789ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz";

    private Bip39Bip86Derivation() {
    }

    // BIP39: PBKDF2-HMAC-SHA512 over the NFKD phrase, salt "mnemonic" plus the passphrase, 2048 rounds, 64 bytes
    static byte[] seed(List<String> words, String passphrase) {
        char[] phrase = Normalizer.normalize(String.join(" ", words), Normalizer.Form.NFKD).toCharArray();
        byte[] salt = ("mnemonic" + Normalizer.normalize(passphrase, Normalizer.Form.NFKD))
                .getBytes(StandardCharsets.UTF_8);
        PBEKeySpec spec = new PBEKeySpec(phrase, salt, 2048, 512);
        try {
            return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA512").generateSecret(spec).getEncoded();
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("PBKDF2WithHmacSHA512 is not available", e);
        } finally {
            spec.clearPassword();
            Arrays.fill(phrase, '\0');
        }
    }

    // BIP32: the master key of a seed, serialized with the given version bytes and Base58Check encoded
    static String masterKey(byte[] seed, byte[] version) {
        byte[] digest;
        try {
            Mac mac = Mac.getInstance("HmacSHA512");
            mac.init(new SecretKeySpec("Bitcoin seed".getBytes(StandardCharsets.US_ASCII), "HmacSHA512"));
            digest = mac.doFinal(seed);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("HmacSHA512 is not available", e);
        }
        byte[] key = Arrays.copyOfRange(digest, 0, 32);
        byte[] chainCode = Arrays.copyOfRange(digest, 32, 64);
        BigInteger keyValue = new BigInteger(1, key);
        if (keyValue.signum() == 0 || keyValue.compareTo(SECP256K1_ORDER) >= 0) {
            throw new IllegalArgumentException("The seed gives no valid master key");
        }
        ByteArrayOutputStream serialized = new ByteArrayOutputStream(78);
        serialized.writeBytes(version);
        serialized.write(0); // depth
        serialized.writeBytes(new byte[4]); // parent fingerprint
        serialized.writeBytes(new byte[4]); // child number
        serialized.writeBytes(chainCode);
        serialized.write(0);
        serialized.writeBytes(key);
        return base58Check(serialized.toByteArray());
    }

    // BIP86 external chain of account 0 for a coin type: 0 is mainnet, 1 every test network
    static String externalDescriptor(String masterKey, int coinType) {
        return "tr(" + masterKey + "/86h/" + coinType + "h/0h/0/*)";
    }

    private static String base58Check(byte[] payload) {
        byte[] checksum;
        try {
            MessageDigest sha256 = MessageDigest.getInstance("SHA-256");
            checksum = sha256.digest(sha256.digest(payload));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("SHA-256 is not available", e);
        }
        byte[] data = Arrays.copyOf(payload, payload.length + 4);
        System.arraycopy(checksum, 0, data, payload.length, 4);

        StringBuilder encoded = new StringBuilder();
        BigInteger value = new BigInteger(1, data);
        BigInteger base = BigInteger.valueOf(58);
        while (value.signum() > 0) {
            BigInteger[] quotientAndRemainder = value.divideAndRemainder(base);
            encoded.append(BASE58.charAt(quotientAndRemainder[1].intValue()));
            value = quotientAndRemainder[0];
        }
        for (int i = 0; i < data.length && data[i] == 0; i++) {
            encoded.append(BASE58.charAt(0));
        }
        return encoded.reverse().toString();
    }
}

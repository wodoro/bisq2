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

package bisq.common.bitcoin;

import java.io.ByteArrayOutputStream;
import java.math.BigInteger;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;
import java.util.Locale;
import java.util.Optional;

/**
 * Decodes a Bitcoin address into its scriptPubKey with checksum and network checks: Base58Check
 * for P2PKH and P2SH, bech32 (BIP 173) for witness version 0 and bech32m (BIP 350) for witness
 * versions 1 to 16. It accepts every validly encoded address, also of types that
 * {@link BitcoinScriptType} does not allow; callers classify the script separately.
 */
public final class BitcoinAddressDecoder {
    private static final String BECH32_CHARSET = "qpzry9x8gf2tvdw0s3jn54khce6mua7l";
    private static final int BECH32_CONST = 1;
    private static final int BECH32M_CONST = 0x2bc830a3;
    private static final int BECH32_MAX_LENGTH = 90;
    private static final int CHECKSUM_LENGTH = 6;
    private static final String BASE58_ALPHABET = "123456789ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz";
    private static final int BASE58_MAX_LENGTH = 35;
    private static final BigInteger FIFTY_EIGHT = BigInteger.valueOf(58);

    private BitcoinAddressDecoder() {
    }

    /**
     * @return the scriptPubKey, or empty if the address is not valid for the network
     */
    public static Optional<byte[]> decode(String address, BitcoinNetwork network) {
        if (address == null || address.isEmpty()) {
            return Optional.empty();
        }
        Optional<byte[]> segwit = decodeSegwit(address, network);
        if (segwit.isPresent()) {
            return segwit;
        }
        return decodeBase58(address, network);
    }

    private static Optional<byte[]> decodeSegwit(String address, BitcoinNetwork network) {
        if (address.length() > BECH32_MAX_LENGTH) {
            return Optional.empty();
        }
        boolean hasLower = false;
        boolean hasUpper = false;
        for (int i = 0; i < address.length(); i++) {
            char c = address.charAt(i);
            if (c < 33 || c > 126) {
                return Optional.empty();
            }
            hasLower |= c >= 'a' && c <= 'z';
            hasUpper |= c >= 'A' && c <= 'Z';
        }
        if (hasLower && hasUpper) {
            return Optional.empty();
        }
        String lower = address.toLowerCase(Locale.ROOT);
        int separator = lower.lastIndexOf('1');
        if (separator < 1 || separator + 1 + CHECKSUM_LENGTH > lower.length()) {
            return Optional.empty();
        }
        String hrp = lower.substring(0, separator);
        if (!hrp.equals(network.getBech32Hrp())) {
            return Optional.empty();
        }
        int[] data = new int[lower.length() - separator - 1];
        for (int i = 0; i < data.length; i++) {
            int value = BECH32_CHARSET.indexOf(lower.charAt(separator + 1 + i));
            if (value < 0) {
                return Optional.empty();
            }
            data[i] = value;
        }
        int checksum = polymod(hrp, data);
        boolean isBech32 = checksum == BECH32_CONST;
        boolean isBech32m = checksum == BECH32M_CONST;
        if (!isBech32 && !isBech32m) {
            return Optional.empty();
        }
        int payloadLength = data.length - CHECKSUM_LENGTH;
        if (payloadLength < 1) {
            return Optional.empty();
        }
        int witnessVersion = data[0];
        if (witnessVersion > 16) {
            return Optional.empty();
        }
        Optional<byte[]> program = convertBits(Arrays.copyOfRange(data, 1, payloadLength));
        if (program.isEmpty() || program.get().length < 2 || program.get().length > 40) {
            return Optional.empty();
        }
        int programLength = program.get().length;
        if (witnessVersion == 0 && programLength != 20 && programLength != 32) {
            return Optional.empty();
        }
        if ((witnessVersion == 0) != isBech32) {
            return Optional.empty();
        }
        byte[] scriptPubKey = new byte[programLength + 2];
        scriptPubKey[0] = (byte) (witnessVersion == 0 ? 0 : 0x50 + witnessVersion);
        scriptPubKey[1] = (byte) programLength;
        System.arraycopy(program.get(), 0, scriptPubKey, 2, programLength);
        return Optional.of(scriptPubKey);
    }

    private static int polymod(String hrp, int[] data) {
        int[] generator = {0x3b6a57b2, 0x26508e6d, 0x1ea119fa, 0x3d4233dd, 0x2a1462b3};
        int checksum = 1;
        int[] values = new int[hrp.length() * 2 + 1 + data.length];
        int index = 0;
        for (int i = 0; i < hrp.length(); i++) {
            values[index++] = hrp.charAt(i) >> 5;
        }
        values[index++] = 0;
        for (int i = 0; i < hrp.length(); i++) {
            values[index++] = hrp.charAt(i) & 31;
        }
        System.arraycopy(data, 0, values, index, data.length);
        for (int value : values) {
            int top = checksum >>> 25;
            checksum = ((checksum & 0x1ffffff) << 5) ^ value;
            for (int i = 0; i < 5; i++) {
                if (((top >>> i) & 1) != 0) {
                    checksum ^= generator[i];
                }
            }
        }
        return checksum;
    }

    // 5-bit groups to bytes without padding, as BIP 173 requires for the witness program.
    private static Optional<byte[]> convertBits(int[] fiveBitGroups) {
        int accumulator = 0;
        int bits = 0;
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        for (int value : fiveBitGroups) {
            accumulator = ((accumulator << 5) | value) & 0xfff;
            bits += 5;
            while (bits >= 8) {
                bits -= 8;
                out.write((accumulator >>> bits) & 0xff);
            }
        }
        if (bits >= 5 || ((accumulator << (8 - bits)) & 0xff) != 0) {
            return Optional.empty();
        }
        return Optional.of(out.toByteArray());
    }

    private static Optional<byte[]> decodeBase58(String address, BitcoinNetwork network) {
        if (address.length() > BASE58_MAX_LENGTH) {
            return Optional.empty();
        }
        BigInteger value = BigInteger.ZERO;
        int leadingZeros = 0;
        boolean countingZeros = true;
        for (int i = 0; i < address.length(); i++) {
            int digit = BASE58_ALPHABET.indexOf(address.charAt(i));
            if (digit < 0) {
                return Optional.empty();
            }
            if (countingZeros && digit == 0) {
                leadingZeros++;
            } else {
                countingZeros = false;
            }
            value = value.multiply(FIFTY_EIGHT).add(BigInteger.valueOf(digit));
        }
        byte[] magnitude = value.signum() == 0 ? new byte[0] : value.toByteArray();
        if (magnitude.length > 0 && magnitude[0] == 0) {
            magnitude = Arrays.copyOfRange(magnitude, 1, magnitude.length);
        }
        byte[] raw = new byte[leadingZeros + magnitude.length];
        System.arraycopy(magnitude, 0, raw, leadingZeros, magnitude.length);
        if (raw.length != 25) {
            return Optional.empty();
        }
        byte[] payload = Arrays.copyOfRange(raw, 0, 21);
        byte[] checksum = Arrays.copyOfRange(sha256(sha256(payload)), 0, 4);
        if (!Arrays.equals(checksum, Arrays.copyOfRange(raw, 21, 25))) {
            return Optional.empty();
        }
        byte version = payload[0];
        byte[] hash = Arrays.copyOfRange(payload, 1, 21);
        if (version == network.getP2pkhVersion()) {
            byte[] scriptPubKey = new byte[25];
            scriptPubKey[0] = (byte) 0x76;
            scriptPubKey[1] = (byte) 0xa9;
            scriptPubKey[2] = 20;
            System.arraycopy(hash, 0, scriptPubKey, 3, 20);
            scriptPubKey[23] = (byte) 0x88;
            scriptPubKey[24] = (byte) 0xac;
            return Optional.of(scriptPubKey);
        }
        if (version == network.getP2shVersion()) {
            byte[] scriptPubKey = new byte[23];
            scriptPubKey[0] = (byte) 0xa9;
            scriptPubKey[1] = 20;
            System.arraycopy(hash, 0, scriptPubKey, 2, 20);
            scriptPubKey[22] = (byte) 0x87;
            return Optional.of(scriptPubKey);
        }
        return Optional.empty();
    }

    private static byte[] sha256(byte[] data) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(data);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is not available", e);
        }
    }

}

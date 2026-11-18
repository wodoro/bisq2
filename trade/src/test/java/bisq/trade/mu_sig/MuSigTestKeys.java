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

    public static byte[] hash(int value) {
        byte[] bytes = new byte[32];
        java.util.Arrays.fill(bytes, (byte) value);
        return bytes;
    }
}

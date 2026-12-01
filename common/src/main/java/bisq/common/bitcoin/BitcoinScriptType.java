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

import java.util.Optional;

/**
 * The output script types that MuSig receiver outputs may use (bisq-musig ADR-0007 D4 and D6).
 */
public enum BitcoinScriptType {
    P2PKH,
    P2SH,
    P2WPKH,
    P2WSH,
    P2TR;

    /**
     * Names the type of a scriptPubKey, or none if it is not one of the allowed types.
     */
    public static Optional<BitcoinScriptType> classify(byte[] scriptPubKey) {
        int length = scriptPubKey.length;
        if (length == 25 && (scriptPubKey[0] & 0xff) == 0x76 && (scriptPubKey[1] & 0xff) == 0xa9
                && scriptPubKey[2] == 20 && (scriptPubKey[23] & 0xff) == 0x88 && (scriptPubKey[24] & 0xff) == 0xac) {
            return Optional.of(P2PKH);
        }
        if (length == 23 && (scriptPubKey[0] & 0xff) == 0xa9 && scriptPubKey[1] == 20
                && (scriptPubKey[22] & 0xff) == 0x87) {
            return Optional.of(P2SH);
        }
        if (length == 22 && scriptPubKey[0] == 0 && scriptPubKey[1] == 20) {
            return Optional.of(P2WPKH);
        }
        if (length == 34 && scriptPubKey[0] == 0 && scriptPubKey[1] == 32) {
            return Optional.of(P2WSH);
        }
        if (length == 34 && (scriptPubKey[0] & 0xff) == 0x51 && scriptPubKey[1] == 32) {
            return Optional.of(P2TR);
        }
        return Optional.empty();
    }
}

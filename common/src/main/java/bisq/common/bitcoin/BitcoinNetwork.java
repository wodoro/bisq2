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

import lombok.Getter;

/**
 * The Bitcoin networks as far as address encoding distinguishes them. Testnet3, testnet4 and
 * signet share one encoding, so they are one value here.
 */
@Getter
public enum BitcoinNetwork {
    MAINNET("bc", (byte) 0x00, (byte) 0x05),
    TESTNET("tb", (byte) 0x6f, (byte) 0xc4),
    REGTEST("bcrt", (byte) 0x6f, (byte) 0xc4);

    private final String bech32Hrp;
    private final byte p2pkhVersion;
    private final byte p2shVersion;

    BitcoinNetwork(String bech32Hrp, byte p2pkhVersion, byte p2shVersion) {
        this.bech32Hrp = bech32Hrp;
        this.p2pkhVersion = p2pkhVersion;
        this.p2shVersion = p2shVersion;
    }
}

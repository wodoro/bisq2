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

package bisq.burningman.mu_sig;

import bisq.common.bitcoin.BitcoinNetwork;
import lombok.EqualsAndHashCode;
import lombok.Getter;

import java.util.HexFormat;

import static com.google.common.base.Preconditions.checkArgument;

/**
 * One usable receiver of a burningman snapshot: a decoded address of an allowed script type, its
 * merged share and its fee pick weight floor(share x 10,000).
 */
@Getter
@EqualsAndHashCode
public final class BurningmanReceiver {
    private final String address;
    private final byte[] scriptPubKey;
    private final double share;
    private final int weight;

    /**
     * @throws IllegalArgumentException if the address is not an allowed type for the network or
     *                                  the share is not finite and positive
     */
    public static BurningmanReceiver create(String address, BitcoinNetwork network, double share) {
        byte[] scriptPubKey = BurningmanSnapshots.decodeAllowed(address, network)
                .orElseThrow(() -> new IllegalArgumentException("Not an allowed receiver address for " + network));
        return new BurningmanReceiver(address, scriptPubKey, share, BurningmanSnapshots.toWeight(share));
    }

    BurningmanReceiver(String address, byte[] scriptPubKey, double share, int weight) {
        checkArgument(Double.isFinite(share) && share > 0, "share must be finite and positive");
        this.address = address;
        this.scriptPubKey = scriptPubKey.clone();
        this.share = share;
        this.weight = weight;
    }

    public byte[] getScriptPubKey() {
        return scriptPubKey.clone();
    }

    @Override
    public String toString() {
        return "BurningmanReceiver{address=" + address + ", scriptPubKey=" + HexFormat.of().formatHex(scriptPubKey)
                + ", share=" + share + ", weight=" + weight + '}';
    }
}

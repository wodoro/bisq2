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

package bisq.wallet.musigd;

import bisq.common.bitcoin.BitcoinNetwork;
import bisq.common.mu_sig.MuSigDaemonInfo;
import bisq.musigd.protobuf.GetInfoResponse;

import java.util.HexFormat;
import java.util.Optional;
import java.util.Set;

/**
 * Turns the GetInfo answer of musigd into the {@link MuSigDaemonInfo} of the activation gate (bisq-musig ADR-0009 D5).
 */
public final class MusigdDaemonInfos {
    private MusigdDaemonInfos() {
    }

    /**
     * @return empty for a network this client does not know, so that the gate treats the daemon as unknown
     */
    public static Optional<MuSigDaemonInfo> toDaemonInfo(GetInfoResponse info) {
        Optional<BitcoinNetwork> network = switch (info.getNetwork()) {
            case NETWORK_MAINNET -> Optional.of(BitcoinNetwork.MAINNET);
            // Testnet3, testnet4 and signet share one address encoding
            case NETWORK_TESTNET3, NETWORK_TESTNET4, NETWORK_SIGNET -> Optional.of(BitcoinNetwork.TESTNET);
            case NETWORK_REGTEST -> Optional.of(BitcoinNetwork.REGTEST);
            case NETWORK_UNSPECIFIED, UNRECOGNIZED -> Optional.empty();
        };
        boolean readyForTrades = info.getReadiness().getTradeWalletConfigured() && info.getReadiness().getTradesAllowed();
        // MusigdChannel checks it against the 16 bytes of the cookie
        String instanceId = HexFormat.of().formatHex(info.getInstanceId().toByteArray());
        return network.map(value -> new MuSigDaemonInfo(value, Set.copyOf(info.getSupportedProtocolVersionsList()),
                readyForTrades, instanceId));
    }
}

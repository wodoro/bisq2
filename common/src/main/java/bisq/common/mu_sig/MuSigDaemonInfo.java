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

package bisq.common.mu_sig;

import bisq.common.application.DevMode;
import bisq.common.bitcoin.BitcoinNetwork;
import lombok.EqualsAndHashCode;
import lombok.Getter;
import lombok.ToString;

import javax.annotation.Nullable;
import java.util.Optional;
import java.util.Set;

import static com.google.common.base.Preconditions.checkNotNull;

/**
 * What musigd reports about itself and what the MuSig activation gate needs from it (bisq-musig ADR-0008 D5, ADR-0009
 * D5 GetInfo): the Bitcoin network of its trade wallet, the trade protocol versions it supports, and whether it can run
 * trades at all (started with a trade wallet, on a network where it allows trades). An unknown daemon, one that is not
 * reachable or cannot report, is represented by an empty Optional.
 * <p>
 * Whether the wallet is open or synced is not part of it: the user opens the wallet in the MuSig UI, which exists only
 * while MuSig is available, and a trade step that needs the open wallet fails with the daemon's WALLET_NOT_OPEN.
 */
@Getter
@EqualsAndHashCode
@ToString
public final class MuSigDaemonInfo {
    private final BitcoinNetwork network;
    private final Set<String> supportedProtocolVersions;
    private final boolean readyForTrades;
    // New on every start of the daemon (GetInfo instanceId, hex); empty if not known. A new value means that the
    // daemon restarted and reloaded its trades (ADR-0009 D5)
    private final String instanceId;

    public MuSigDaemonInfo(BitcoinNetwork network, Set<String> supportedProtocolVersions, boolean readyForTrades) {
        this(network, supportedProtocolVersions, readyForTrades, "");
    }

    public MuSigDaemonInfo(BitcoinNetwork network,
                           Set<String> supportedProtocolVersions,
                           boolean readyForTrades,
                           String instanceId) {
        this.network = checkNotNull(network, "network must not be null");
        this.supportedProtocolVersions = Set.copyOf(supportedProtocolVersions);
        this.readyForTrades = readyForTrades;
        this.instanceId = checkNotNull(instanceId, "instanceId must not be null");
    }

    /**
     * @return false for a missing version, which the immutable set would answer with a NullPointerException
     */
    public boolean supports(@Nullable String protocolVersion) {
        return protocolVersion != null && supportedProtocolVersions.contains(protocolVersion);
    }

    /**
     * The one place that stands in for the daemon report before any daemon answered GetInfo in this run (ADR-0009
     * D5). Dev mode is the local regtest setup with a daemon of this client's protocol version, which is what the code
     * assumed before GetInfo existed; it keeps UI work without a daemon possible. Outside dev mode nothing is assumed:
     * the daemon is unknown and MuSig stays unavailable. A report always replaces the assumption.
     */
    public static Optional<MuSigDaemonInfo> untilReported(String protocolVersion) {
        return untilReported(DevMode.isDevMode(), protocolVersion);
    }

    static Optional<MuSigDaemonInfo> untilReported(boolean devMode, String protocolVersion) {
        return devMode
                ? Optional.of(new MuSigDaemonInfo(BitcoinNetwork.REGTEST, Set.of(protocolVersion), true))
                : Optional.empty();
    }

    /**
     * The network the trade data of this node belongs to (burningman receivers, addresses). An unknown daemon gets
     * mainnet, the network without any test fixture.
     */
    public static BitcoinNetwork tradeNetwork(Optional<MuSigDaemonInfo> daemonInfo) {
        return daemonInfo.map(MuSigDaemonInfo::getNetwork).orElse(BitcoinNetwork.MAINNET);
    }
}

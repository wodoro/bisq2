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
 * What musigd reports about itself and what the MuSig activation gate needs from it (ADR-0008 D5, ADR-0009 D5
 * GetInfo): the Bitcoin network of its trade wallet and the trade protocol versions it supports. An unknown daemon,
 * one that is not reachable or cannot report, is represented by an empty Optional.
 */
@Getter
@EqualsAndHashCode
@ToString
public final class MuSigDaemonInfo {
    private final BitcoinNetwork network;
    private final Set<String> supportedProtocolVersions;

    public MuSigDaemonInfo(BitcoinNetwork network, Set<String> supportedProtocolVersions) {
        this.network = checkNotNull(network, "network must not be null");
        this.supportedProtocolVersions = Set.copyOf(supportedProtocolVersions);
    }

    /**
     * @return false for a missing version, which the immutable set would answer with a NullPointerException
     */
    public boolean supports(@Nullable String protocolVersion) {
        return protocolVersion != null && supportedProtocolVersions.contains(protocolVersion);
    }

    /**
     * The one place that stands in for the daemon report while musigd has no GetInfo (ADR-0009 D5, bisq-musig
     * WP-07). Dev mode is the local regtest setup with a daemon of this client's protocol version, which is what the
     * code assumed before. Outside dev mode nothing is assumed: the daemon is unknown and MuSig stays unavailable.
     * Replace the callers' use of this method by the GetInfo answer when it exists.
     */
    public static Optional<MuSigDaemonInfo> untilReported(String protocolVersion) {
        return untilReported(DevMode.isDevMode(), protocolVersion);
    }

    static Optional<MuSigDaemonInfo> untilReported(boolean devMode, String protocolVersion) {
        return devMode
                ? Optional.of(new MuSigDaemonInfo(BitcoinNetwork.REGTEST, Set.of(protocolVersion)))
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

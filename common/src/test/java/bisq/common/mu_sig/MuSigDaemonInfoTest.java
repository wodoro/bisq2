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

import bisq.common.bitcoin.BitcoinNetwork;
import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class MuSigDaemonInfoTest {
    // Until musigd reports GetInfo, dev mode keeps the local regtest assumption the code had before.
    @Test
    void devModeAssumesARegtestDaemonOfThisVersionUntilTheDaemonReports() {
        Optional<MuSigDaemonInfo> info = MuSigDaemonInfo.untilReported(true, "2.0.0");
        assertThat(info).contains(new MuSigDaemonInfo(BitcoinNetwork.REGTEST, Set.of("2.0.0"), true));
    }

    // Outside dev mode nothing is assumed, so the activation gate fails closed.
    @Test
    void outsideDevModeTheDaemonIsUnknownUntilItReports() {
        assertThat(MuSigDaemonInfo.untilReported(false, "2.0.0")).isEmpty();
    }

    @Test
    void tradeNetworkIsTheReportedNetwork() {
        assertThat(MuSigDaemonInfo.tradeNetwork(Optional.of(new MuSigDaemonInfo(BitcoinNetwork.REGTEST, Set.of("2.0.0"), true))))
                .isEqualTo(BitcoinNetwork.REGTEST);
        assertThat(MuSigDaemonInfo.tradeNetwork(Optional.of(new MuSigDaemonInfo(BitcoinNetwork.TESTNET, Set.of("2.0.0"), true))))
                .isEqualTo(BitcoinNetwork.TESTNET);
    }

    // Mainnet has no regtest receiver fixture, so an unknown daemon gets the strictest network.
    @Test
    void tradeNetworkOfAnUnknownDaemonIsMainnet() {
        assertThat(MuSigDaemonInfo.tradeNetwork(Optional.empty())).isEqualTo(BitcoinNetwork.MAINNET);
    }

    @Test
    void supportedVersionsAreCopiedAndMatchedExactly() {
        Set<String> versions = new HashSet<>(Set.of("2.0.0"));
        MuSigDaemonInfo info = new MuSigDaemonInfo(BitcoinNetwork.MAINNET, versions, true);
        versions.add("3.0.0");
        assertThat(info.supports("2.0.0")).isTrue();
        assertThat(info.supports(null)).isFalse();
        assertThat(info.supports("3.0.0")).isFalse();
        assertThat(info.supports("2.0")).isFalse();
        assertThatThrownBy(() -> info.getSupportedProtocolVersions().add("4.0.0"))
                .isInstanceOf(UnsupportedOperationException.class);
    }
}

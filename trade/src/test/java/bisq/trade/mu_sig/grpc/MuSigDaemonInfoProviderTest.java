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

package bisq.trade.mu_sig.grpc;

import bisq.common.application.DevMode;
import bisq.common.bitcoin.BitcoinNetwork;
import bisq.common.mu_sig.MuSigDaemonInfo;
import bisq.trade.mu_sig.protocol.MuSigProtocol;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

// The provider is the one place that replaces the former "DevMode ? REGTEST : MAINNET" of TradeService, until musigd
// reports its info (ADR-0009 D5). These tests pin its answers in both modes.
class MuSigDaemonInfoProviderTest {
    private final MuSigDaemonInfoProvider provider = new MuSigDaemonInfoProvider();
    private boolean wasDevMode;

    @BeforeEach
    void saveDevMode() {
        wasDevMode = DevMode.isDevMode();
    }

    @AfterEach
    void restoreDevMode() {
        DevMode.setDevMode(wasDevMode);
    }

    @Test
    void devModeAssumesARegtestDaemonOfThisProtocolVersion() {
        DevMode.setDevMode(true);

        MuSigDaemonInfo daemonInfo = provider.findDaemonInfo().orElseThrow();

        assertThat(daemonInfo.getNetwork()).isEqualTo(BitcoinNetwork.REGTEST);
        assertThat(daemonInfo.supports(MuSigProtocol.VERSION)).isTrue();
        assertThat(provider.getTradeNetwork()).isEqualTo(BitcoinNetwork.REGTEST);
    }

    @Test
    void outsideDevModeTheDaemonIsUnknownAndTheTradeNetworkIsMainnet() {
        DevMode.setDevMode(false);

        assertThat(provider.findDaemonInfo()).isEmpty();
        assertThat(provider.getTradeNetwork()).isEqualTo(BitcoinNetwork.MAINNET);
    }
}

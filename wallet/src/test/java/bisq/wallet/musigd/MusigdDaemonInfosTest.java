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
import bisq.common.mu_sig.MuSigActivation;
import bisq.common.mu_sig.MuSigDaemonInfo;
import bisq.common.mu_sig.MuSigReleasePhase;
import bisq.musigd.protobuf.GetInfoResponse;
import bisq.musigd.protobuf.Network;
import bisq.musigd.protobuf.Readiness;
import com.google.protobuf.ByteString;
import org.junit.jupiter.api.Test;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

// The GetInfo answer drives the activation gate (bisq-musig ADR-0009 D5): network, protocol versions and readiness
class MusigdDaemonInfosTest {
    private static final String VERSION = "2.0.0";

    @Test
    void theReportedNetworkIsTheTradeNetwork() {
        assertThat(network(Network.NETWORK_MAINNET)).isEqualTo(BitcoinNetwork.MAINNET);
        assertThat(network(Network.NETWORK_TESTNET3)).isEqualTo(BitcoinNetwork.TESTNET);
        assertThat(network(Network.NETWORK_TESTNET4)).isEqualTo(BitcoinNetwork.TESTNET);
        assertThat(network(Network.NETWORK_SIGNET)).isEqualTo(BitcoinNetwork.TESTNET);
        assertThat(network(Network.NETWORK_REGTEST)).isEqualTo(BitcoinNetwork.REGTEST);
    }

    @Test
    void aDaemonWithoutAKnownNetworkIsUnknown() {
        assertThat(MusigdDaemonInfos.toDaemonInfo(answer(Network.NETWORK_UNSPECIFIED, VERSION, true, true))).isEmpty();
        assertThat(MusigdDaemonInfos.toDaemonInfo(answer(Network.NETWORK_REGTEST, VERSION, true, true).toBuilder()
                .setNetworkValue(99).build())).isEmpty();
        assertThat(blocker(Optional.empty(), true)).hasValue(MuSigActivation.Blocker.DAEMON_UNKNOWN);
    }

    @Test
    void aMainnetDaemonIsRefusedInDevModeAndATestNetworkOutsideIt() {
        assertThat(blocker(MusigdDaemonInfos.toDaemonInfo(answer(Network.NETWORK_MAINNET, VERSION, true, true)), true))
                .hasValue(MuSigActivation.Blocker.MAINNET_IN_DEV_MODE);
        assertThat(blocker(MusigdDaemonInfos.toDaemonInfo(answer(Network.NETWORK_SIGNET, VERSION, true, true)), true))
                .isEmpty();
        // Outside dev mode, with every other release criterion met, only a mainnet daemon passes
        for (Network testNetwork : new Network[]{Network.NETWORK_SIGNET, Network.NETWORK_TESTNET4, Network.NETWORK_REGTEST}) {
            assertThat(releaseBlocker(MusigdDaemonInfos.toDaemonInfo(answer(testNetwork, VERSION, true, true))))
                    .as(testNetwork.name())
                    .hasValue(MuSigActivation.Blocker.NETWORK_NOT_MAINNET);
        }
        assertThat(releaseBlocker(MusigdDaemonInfos.toDaemonInfo(answer(Network.NETWORK_MAINNET, VERSION, true, true))))
                .isEmpty();
    }

    @Test
    void aDaemonWithoutThisProtocolVersionIsRefused() {
        Optional<MuSigDaemonInfo> info = MusigdDaemonInfos.toDaemonInfo(answer(Network.NETWORK_REGTEST, "1.9.0", true, true));

        assertThat(blocker(info, true)).hasValue(MuSigActivation.Blocker.PROTOCOL_VERSION_NOT_SUPPORTED);
    }

    @Test
    void aDaemonWhichCannotRunTradesIsNotReady() {
        Optional<MuSigDaemonInfo> noWallet = MusigdDaemonInfos.toDaemonInfo(answer(Network.NETWORK_REGTEST, VERSION, false, true));
        Optional<MuSigDaemonInfo> refused = MusigdDaemonInfos.toDaemonInfo(answer(Network.NETWORK_REGTEST, VERSION, true, false));

        assertThat(blocker(noWallet, true)).hasValue(MuSigActivation.Blocker.DAEMON_NOT_READY);
        assertThat(blocker(refused, true)).hasValue(MuSigActivation.Blocker.DAEMON_NOT_READY);
    }

    // The user opens the wallet in the MuSig UI, which exists only while MuSig is available
    @Test
    void aClosedOrUnsyncedWalletDoesNotBlock() {
        GetInfoResponse closed = answer(Network.NETWORK_REGTEST, VERSION, true, true).toBuilder()
                .setReadiness(Readiness.newBuilder().setTradeWalletConfigured(true).setTradesAllowed(true)
                        .setWalletOpen(false).setChainSynced(false)).build();

        assertThat(blocker(MusigdDaemonInfos.toDaemonInfo(closed), true)).isEmpty();
    }

    // A new instance ID tells the client that the daemon restarted (ADR-0009 D5)
    @Test
    void theInstanceIdIsKeptAsHex() {
        GetInfoResponse withId = answer(Network.NETWORK_REGTEST, VERSION, true, true).toBuilder()
                .setInstanceId(ByteString.copyFrom(new byte[]{0x01, (byte) 0xab})).build();

        assertThat(MusigdDaemonInfos.toDaemonInfo(withId).orElseThrow().getInstanceId()).isEqualTo("01ab");
        assertThat(MusigdDaemonInfos.toDaemonInfo(answer(Network.NETWORK_REGTEST, VERSION, true, true))
                .orElseThrow().getInstanceId()).isEmpty();
    }

    private static BitcoinNetwork network(Network network) {
        return MusigdDaemonInfos.toDaemonInfo(answer(network, VERSION, true, true)).orElseThrow().getNetwork();
    }

    private static Optional<MuSigActivation.Blocker> blocker(Optional<MuSigDaemonInfo> info, boolean devMode) {
        return MuSigActivation.findBlocker(new MuSigActivation.Inputs(devMode, MuSigReleasePhase.BETA, Optional.empty(),
                0, info, VERSION, true, Optional.empty()));
    }

    private static Optional<MuSigActivation.Blocker> releaseBlocker(Optional<MuSigDaemonInfo> info) {
        long activationDate = 1_700_000_000_000L;
        return MuSigActivation.findBlocker(new MuSigActivation.Inputs(false, MuSigReleasePhase.BETA,
                Optional.of(activationDate), activationDate, info, VERSION, true, Optional.of(MuSigReleasePhase.BETA)));
    }

    private static GetInfoResponse answer(Network network, String version, boolean tradeWallet, boolean tradesAllowed) {
        return GetInfoResponse.newBuilder()
                .setApiMajor(1)
                .setApiMinor(MusigdChannel.REQUIRED_API_MINOR)
                .setNetwork(network)
                .addSupportedProtocolVersions(version)
                .setReadiness(Readiness.newBuilder().setTradeWalletConfigured(tradeWallet).setTradesAllowed(tradesAllowed))
                .build();
    }
}

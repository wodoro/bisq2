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

import bisq.common.bitcoin.BitcoinNetwork;
import bisq.trade.mu_sig.protocol.MuSigProtocol;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class MuSigTimelocksTest {
    // A copy of TIMELOCK_PROFILE_DIGEST of bisq-musig 8996871 (protocol/src/timelocks.rs), made by hand. This test
    // cannot see a change in musigd; it fails when the pin in MuSigTimelocks no longer gives this copy. New locks in
    // musigd need a new pin and a new copy here, and a bump of PROTOCOL_VERSION (INV-0002-06)
    private static final String MUSIGD_TIMELOCK_PROFILE_DIGEST =
            "40be0b970fb84a0b8db4751487613d005a822ec924f3efdfcf82f8eb3ccafe62";
    // The protocol version which goes with the digest above (INV-0002-06). A bump of MuSigProtocol.VERSION fails here
    // until this pair is updated, and a new copy of the digest is written next to the version it goes with, so a
    // change of either one shows in review together with the other
    private static final String PROTOCOL_VERSION = "2.0.0";

    // The digest is SHA-256 of, per network of musigd in its order, the bitcoind -chain name, a zero byte and W, R and
    // C as big-endian 16 bit values (profile_encoding). musigd's testnet, testnet4 and signet use the mainnet locks
    @Test
    void thePinMatchesTheTimelockProfileOfMusigd() throws Exception {
        Map<String, MuSigTimelocks> profile = new LinkedHashMap<>();
        profile.put("main", MuSigTimelocks.of(BitcoinNetwork.MAINNET));
        profile.put("test", MuSigTimelocks.of(BitcoinNetwork.TESTNET));
        profile.put("testnet4", MuSigTimelocks.of(BitcoinNetwork.TESTNET));
        profile.put("signet", MuSigTimelocks.of(BitcoinNetwork.TESTNET));
        profile.put("regtest", MuSigTimelocks.of(BitcoinNetwork.REGTEST));
        ByteArrayOutputStream encoding = new ByteArrayOutputStream();
        profile.forEach((name, locks) -> {
            encoding.writeBytes(name.getBytes(StandardCharsets.US_ASCII));
            encoding.write(0);
            for (int lock : new int[]{locks.warning(), locks.redirect(), locks.claim()}) {
                encoding.write(lock >> 8);
                encoding.write(lock & 0xff);
            }
        });

        byte[] digest = MessageDigest.getInstance("SHA-256").digest(encoding.toByteArray());

        assertThat(HexFormat.of().formatHex(digest)).isEqualTo(MUSIGD_TIMELOCK_PROFILE_DIGEST);
    }

    // INV-0002-06 of bisq-musig ADR-0002: the version and the digest are pinned as a pair, so that a change of either
    // one shows in review together with the other
    @Test
    void theProtocolVersionIsPinnedWithTheDigest() {
        assertThat(MuSigProtocol.VERSION).isEqualTo(PROTOCOL_VERSION);
    }

    // The response margin is not in the digest, so it is pinned by value (MAINNET_TIMING, REGTEST_TIMING). No check
    // across the two repositories covers it
    @Test
    void theResponseMarginIsThatOfMusigd() {
        assertThat(MuSigTimelocks.of(BitcoinNetwork.MAINNET).responseMargin()).isEqualTo(144);
        assertThat(MuSigTimelocks.of(BitcoinNetwork.REGTEST).responseMargin()).isEqualTo(2);
    }

    // The late release margin is musigd's swap_margin (MAINNET_TIMING 144, REGTEST_TIMING 1). It is a policy value of
    // musigd, not in the digest, so it is pinned by value. The opt-in e2e test checks the regtest cutoff against a real
    // musigd; no check across the two repositories covers the mainnet value
    @Test
    void theLateReleaseMarginIsTheSwapMarginOfMusigd() {
        assertThat(MuSigTimelocks.of(BitcoinNetwork.MAINNET).lateReleaseMargin()).isEqualTo(144);
        assertThat(MuSigTimelocks.of(BitcoinNetwork.TESTNET).lateReleaseMargin()).isEqualTo(144);
        assertThat(MuSigTimelocks.of(BitcoinNetwork.REGTEST).lateReleaseMargin()).isEqualTo(1);
    }

    // ADR-0002 D4: the swap cutoff is h_D + W - 1 - swap_margin, as musigd's swap_cutoff asserts in its tests (h_D + 1295
    // on mainnet, h_D + 3 on regtest). Testnet and signet run the mainnet profile
    @Test
    void theSwapCutoffTipIsTheFirstWarningTipLessTheLateReleaseMargin() {
        assertThat(MuSigTimelocks.of(BitcoinNetwork.MAINNET).swapCutoffTip(800_000)).isEqualTo(801_295);
        assertThat(MuSigTimelocks.of(BitcoinNetwork.TESTNET).swapCutoffTip(800_000)).isEqualTo(801_295);
        assertThat(MuSigTimelocks.of(BitcoinNetwork.REGTEST).swapCutoffTip(100)).isEqualTo(103);
        assertThat(MuSigTimelocks.of(BitcoinNetwork.REGTEST).firstWarningTip(100)).isEqualTo(104);
    }

    // ADR-0002 D5 at regtest: a Warning Tx in block 100 can be claimed from tip 104 (h_W + C - 1), and musigd aims to
    // send the Redirect Tx by tip 102 (h_W + C - 1 - response margin, a local policy of musigd)
    @Test
    void theClaimTipAndTheResponseDeadlineCountFromTheWarningTx() {
        MuSigTimelocks regtest = MuSigTimelocks.of(BitcoinNetwork.REGTEST);
        assertThat(regtest.firstClaimTip(100)).isEqualTo(104);
        assertThat(regtest.responseDeadline(100)).isEqualTo(102);
        MuSigTimelocks mainnet = MuSigTimelocks.of(BitcoinNetwork.MAINNET);
        assertThat(mainnet.firstClaimTip(800_000)).isEqualTo(801_439);
        assertThat(mainnet.responseDeadline(800_000)).isEqualTo(801_295);
    }
}

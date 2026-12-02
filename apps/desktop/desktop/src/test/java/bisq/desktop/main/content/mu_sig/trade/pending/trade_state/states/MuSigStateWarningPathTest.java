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

package bisq.desktop.main.content.mu_sig.trade.pending.trade_state.states;

import bisq.common.bitcoin.BitcoinNetwork;
import bisq.i18n.Res;
import bisq.trade.mu_sig.MuSigDepositTxStatus;
import bisq.trade.mu_sig.protocol.MuSigTradeState;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

// warning-path.md rule 16: the Warning path screen says from or until which block musigd claims or answers
class MuSigStateWarningPathTest {
    private static final String TX_ID = "1a".repeat(32);

    @BeforeEach
    void setUp() {
        Res.setAndApplyLanguageTag("en");
    }

    // Mainnet: a Warning Tx in block 800000 (3 confirmations at tip 800002) can be claimed from tip 801439
    @Test
    void theOwnWarningTxShowsTheFirstBlockOfTheClaim() {
        assertThat(MuSigStateWarningPath.timingText(MuSigTradeState.OWN_WARNING_TX_POSTED,
                warningTxIn(800_000, 800_002), Optional.of(BitcoinNetwork.MAINNET)))
                .hasValueSatisfying(text -> assertThat(text)
                        .contains("from block 801439", "blocks left: 1437")
                        .doesNotContain("801,439"));
        assertThat(MuSigStateWarningPath.timingText(MuSigTradeState.OWN_WARNING_TX_POSTED,
                warningTxIn(800_000, 801_439), Optional.of(BitcoinNetwork.MAINNET)))
                .hasValueSatisfying(text -> assertThat(text).contains("can be published now"));
    }

    // Regtest: musigd aims to answer a peer's Warning Tx in block 100 by tip 102, and it is claimable from tip 104. At
    // the deadline the screen does not know whether the answer left, so it says what is due and what to check
    @Test
    void thePeersWarningTxShowsTheResponseDeadlineAndTheClaim() {
        assertThat(MuSigStateWarningPath.timingText(MuSigTradeState.PEERS_WARNING_TX_SEEN,
                warningTxIn(100, 100), Optional.of(BitcoinNetwork.REGTEST)))
                .hasValueSatisfying(text -> assertThat(text)
                        .contains("aims to send the answer by block 102", "blocks left: 2", "From block 104")
                        .doesNotContain("at the latest"));
        assertThat(MuSigStateWarningPath.timingText(MuSigTradeState.PEERS_WARNING_TX_SEEN,
                warningTxIn(100, 102), Optional.of(BitcoinNetwork.REGTEST)))
                .hasValueSatisfying(text -> assertThat(text)
                        .contains("was due by block 102", "confirmed by block 104", "request mediation")
                        .doesNotContain("has sent"));
    }

    // Regtest: a peer's Warning Tx in block 100 is claimable from tip 104. From then on the screen says that the claim
    // is possible now, and no longer names a future block for it
    @Test
    void thePeersClaimWindowIsShownAsOpen() {
        assertThat(MuSigStateWarningPath.timingText(MuSigTradeState.PEERS_WARNING_TX_SEEN,
                warningTxIn(100, 103), Optional.of(BitcoinNetwork.REGTEST)))
                .hasValueSatisfying(text -> assertThat(text).contains("confirmed by block 104"));
        for (int tip : new int[]{104, 110}) {
            assertThat(MuSigStateWarningPath.timingText(MuSigTradeState.PEERS_WARNING_TX_SEEN,
                    warningTxIn(100, tip), Optional.of(BitcoinNetwork.REGTEST)))
                    .hasValueSatisfying(text -> assertThat(text)
                            .contains("can publish its Claim transaction now", "request mediation")
                            .doesNotContain("If it has not confirmed by block"));
        }
    }

    // musigd commits its own Warning state before the own Warning Tx leaves, so the own step says "confirmed" only with
    // the height of the tx; the peer's Warning state follows a confirmed tx
    @Test
    void theOwnWarningTxIsConfirmedOnlyWithItsHeight() {
        MuSigTradeState own = MuSigTradeState.OWN_WARNING_TX_POSTED;
        assertThat(MuSigStateWarningPath.headline(own, warningTxIn(800_000, 800_002))).contains("is confirmed");
        assertThat(MuSigStateWarningPath.info(own, warningTxIn(800_000, 800_002))).contains("is on the blockchain");
        for (Optional<MuSigDepositTxStatus> unconfirmed : List.of(Optional.<MuSigDepositTxStatus>empty(),
                Optional.of(new MuSigDepositTxStatus(TX_ID, 20, 800_002)))) {
            assertThat(MuSigStateWarningPath.headline(own, unconfirmed)).contains("not confirmed yet");
            assertThat(MuSigStateWarningPath.info(own, unconfirmed))
                    .contains("not confirmed on the blockchain yet", "starts at its first confirmation")
                    .doesNotContain("is on the blockchain");
        }
        assertThat(MuSigStateWarningPath.headline(MuSigTradeState.PEERS_WARNING_TX_SEEN, Optional.empty()))
                .isEqualTo(Res.get("muSig.trade.state.warningPath.peers.headline"));
    }

    // Without the height of the Warning Tx or the network of musigd the screen shows no block
    @Test
    void noBlockIsShownWithoutTheWarningTxHeightOrTheNetwork() {
        assertThat(MuSigStateWarningPath.timingText(MuSigTradeState.PEERS_WARNING_TX_SEEN, Optional.empty(),
                Optional.of(BitcoinNetwork.REGTEST))).isEmpty();
        assertThat(MuSigStateWarningPath.timingText(MuSigTradeState.PEERS_WARNING_TX_SEEN,
                Optional.of(new MuSigDepositTxStatus(TX_ID, 20, 120)), Optional.of(BitcoinNetwork.REGTEST))).isEmpty();
        assertThat(MuSigStateWarningPath.timingText(MuSigTradeState.PEERS_WARNING_TX_SEEN,
                warningTxIn(100, 100), Optional.empty())).isEmpty();
        assertThat(MuSigStateWarningPath.timingText(MuSigTradeState.DEPOSIT_TX_CONFIRMED,
                warningTxIn(100, 100), Optional.of(BitcoinNetwork.REGTEST))).isEmpty();
    }

    private static Optional<MuSigDepositTxStatus> warningTxIn(int warningTxHeight, int tipHeight) {
        return Optional.of(new MuSigDepositTxStatus(TX_ID, 20, tipHeight, List.of(), false,
                tipHeight - warningTxHeight + 1));
    }
}

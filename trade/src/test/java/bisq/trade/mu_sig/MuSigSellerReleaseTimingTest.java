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
import bisq.trade.mu_sig.MuSigSellerReleaseTiming.Assessment;
import bisq.trade.mu_sig.MuSigSellerReleaseTiming.Stage;
import org.junit.jupiter.api.Test;

import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

// seller-release-cutoff.md: the stage of the seller's receipt confirmation (message F) relative to the swap cutoff
// t_cut = h_D + W - 1 - swap_margin and the first Warning tip h_D + W - 1 (bisq-musig ADR-0002 D4)
class MuSigSellerReleaseTimingTest {
    private static final String DEPOSIT_TX_ID = "aa".repeat(32);
    private static final Optional<BitcoinNetwork> MAINNET = Optional.of(BitcoinNetwork.MAINNET);
    private static final Optional<BitcoinNetwork> TESTNET = Optional.of(BitcoinNetwork.TESTNET);
    private static final Optional<BitcoinNetwork> REGTEST = Optional.of(BitcoinNetwork.REGTEST);

    // Mainnet, h_D 1000: t_cut 2295, first Warning tip 2439, blocks left to the cutoff 2295 - tip
    @Test
    void theStageOfEachTipOnMainnet() {
        Map<Integer, Stage> expected = Map.of(
                1862, Stage.ON_TIME,
                1863, Stage.DEADLINE_AHEAD,
                2150, Stage.DEADLINE_AHEAD,
                2151, Stage.DEADLINE_NEAR,
                2294, Stage.DEADLINE_NEAR,
                2295, Stage.PAST_CUTOFF,
                2438, Stage.PAST_CUTOFF,
                2439, Stage.WARNING_DUE,
                2440, Stage.WARNING_DUE);
        expected.forEach((tip, stage) -> assertThat(assess(snapshot(1000, tip), MAINNET).stage())
                .as("tip %s", tip)
                .isEqualTo(stage));
    }

    // Testnet, testnet4 and signet run the mainnet profile in musigd
    @Test
    void theTestNetworksUseTheMainnetCutoff() {
        assertThat(assess(snapshot(1000, 2294), TESTNET).stage()).isEqualTo(Stage.DEADLINE_NEAR);
        assertThat(assess(snapshot(1000, 2295), TESTNET).stage()).isEqualTo(Stage.PAST_CUTOFF);
        assertThat(assess(snapshot(1000, 2439), TESTNET).stage()).isEqualTo(Stage.WARNING_DUE);
    }

    // Regtest, h_D 100: t_cut 103, first Warning tip 104. The cooperative flows release at h_D + 2 (three
    // confirmations), which needs no acknowledgement. ON_TIME and DEADLINE_AHEAD cannot happen on regtest
    @Test
    void theStageOfEachTipOnRegtest() {
        assertThat(assess(snapshot(100, 100), REGTEST).stage()).isEqualTo(Stage.DEADLINE_NEAR);
        Assessment release = assess(snapshot(100, 102), REGTEST);
        assertThat(release.stage()).isEqualTo(Stage.DEADLINE_NEAR);
        assertThat(release.stage().needsAcknowledgement()).isFalse();
        assertThat(assess(snapshot(100, 103), REGTEST).stage()).isEqualTo(Stage.PAST_CUTOFF);
        assertThat(assess(snapshot(100, 104), REGTEST).stage()).isEqualTo(Stage.WARNING_DUE);
    }

    @Test
    void theAssessmentGivesTheCutoffTheFirstWarningTipAndTheBlocksLeft() {
        Assessment ahead = assess(snapshot(1000, 2000), MAINNET);
        assertThat(ahead.cutoffTip()).contains(2295);
        assertThat(ahead.firstWarningTip()).contains(2439);
        assertThat(ahead.tip()).contains(2000);
        assertThat(ahead.findBlocksToCutoff()).contains(295);
        assertThat(ahead.findBlocksToWarning()).contains(439);

        Assessment late = assess(snapshot(1000, 2439), MAINNET);
        assertThat(late.findBlocksToCutoff()).contains(0);
        assertThat(late.findBlocksToWarning()).contains(0);

        Assessment unknown = assess(null, MAINNET);
        assertThat(unknown.cutoffTip()).isEmpty();
        assertThat(unknown.firstWarningTip()).isEmpty();
        assertThat(unknown.findBlocksToCutoff()).isEmpty();
    }

    // Without current chain data the stage cannot be told, which the seller acknowledges as a late stage
    @Test
    void withoutCurrentChainDataTheStageIsUnknown() {
        assertThat(assess(null, MAINNET).stage()).as("no snapshot of this run").isEqualTo(Stage.UNKNOWN);
        assertThat(assess(null, REGTEST).stage()).as("no snapshot on regtest").isEqualTo(Stage.UNKNOWN);
        assertThat(MuSigSellerReleaseTiming.assess(Optional.of(snapshot(1000, 1500)), false, true, MAINNET, Optional.empty())
                .stage()).as("observation unavailable").isEqualTo(Stage.UNKNOWN);
        assertThat(MuSigSellerReleaseTiming.assess(Optional.of(snapshot(100, 100)), false, true, REGTEST, Optional.empty())
                .stage()).as("observation unavailable on regtest").isEqualTo(Stage.UNKNOWN);
        assertThat(assess(snapshot(1000, 1500), Optional.empty()).stage()).as("network not reported")
                .isEqualTo(Stage.UNKNOWN);
        assertThat(assess(new MuSigDepositTxStatus(DEPOSIT_TX_ID, 1501, 1500), MAINNET).stage())
                .as("more confirmations than blocks").isEqualTo(Stage.UNKNOWN);
        assertThat(assess(new MuSigDepositTxStatus(DEPOSIT_TX_ID, 1, Integer.MAX_VALUE), MAINNET).stage())
                .as("a tip whose Warning tip is no int").isEqualTo(Stage.UNKNOWN);
    }

    // A snapshot older than the stale limit reads as a view of the past (a stalled stream or chain source, also after
    // a retryable failure which keeps the observation available), except on regtest, where blocks come on demand
    @Test
    void aStaleSnapshotIsUnknownExceptOnRegtest() {
        assertThat(MuSigSellerReleaseTiming.assess(Optional.of(snapshot(1000, 1500)), true, false, MAINNET, Optional.empty())
                .stage()).isEqualTo(Stage.UNKNOWN);
        assertThat(MuSigSellerReleaseTiming.assess(Optional.of(snapshot(1000, 1500)), true, false, TESTNET, Optional.empty())
                .stage()).isEqualTo(Stage.UNKNOWN);
        assertThat(MuSigSellerReleaseTiming.assess(Optional.of(snapshot(100, 103)), true, false, REGTEST, Optional.empty())
                .stage()).isEqualTo(Stage.PAST_CUTOFF);
    }

    // A current snapshot which says that the DepositTx is not in the chain refuses the release, as the buyer's payment
    // step does; it heals with a block, or the trade is void
    @Test
    void aDepositWhichIsNotInTheChainRefusesTheRelease() {
        Assessment reorgedBack = assess(new MuSigDepositTxStatus(DEPOSIT_TX_ID, 0, 1500), MAINNET);
        assertThat(reorgedBack.stage()).isEqualTo(Stage.REORGED_BACK);
        assertThat(reorgedBack.stage().refusesRelease()).isTrue();
        Assessment conflicted = assess(new MuSigDepositTxStatus(DEPOSIT_TX_ID, 3, 1500, List.of(), true), MAINNET);
        assertThat(conflicted.stage()).isEqualTo(Stage.CONFLICTED);
        assertThat(conflicted.stage().refusesRelease()).isTrue();
        assertThat(assess(new MuSigDepositTxStatus(DEPOSIT_TX_ID, 0, 1500), Optional.empty()).stage())
                .as("the network is not needed to see the reorg").isEqualTo(Stage.REORGED_BACK);
    }

    // A view which is not current says nothing about the chain now, so the reorg or the conflict of its last snapshot
    // gives UNKNOWN, as findDepositPaymentBlocker gives NOT_KNOWN first
    @Test
    void anOldReorgOrConflictIsUnknown() {
        MuSigDepositTxStatus reorgedBack = new MuSigDepositTxStatus(DEPOSIT_TX_ID, 0, 1500);
        MuSigDepositTxStatus conflicted = new MuSigDepositTxStatus(DEPOSIT_TX_ID, 3, 1500, List.of(), true);
        for (MuSigDepositTxStatus last : List.of(reorgedBack, conflicted)) {
            assertThat(MuSigSellerReleaseTiming.assess(Optional.of(last), true, false, MAINNET, Optional.empty()).stage())
                    .as("stale %s", last).isEqualTo(Stage.UNKNOWN);
            assertThat(MuSigSellerReleaseTiming.assess(Optional.of(last), false, true, MAINNET, Optional.empty()).stage())
                    .as("unavailable %s", last).isEqualTo(Stage.UNKNOWN);
        }
    }

    // h_D is read from each snapshot: a reorg which takes the DepositTx out refuses, and a later block of the same
    // DepositTx moves the cutoff later, so the stage can get better
    @Test
    void aReorgMovesTheCutoffWithTheDepositBlock() {
        assertThat(assess(snapshot(1000, 2300), MAINNET).stage()).isEqualTo(Stage.PAST_CUTOFF);
        assertThat(assess(new MuSigDepositTxStatus(DEPOSIT_TX_ID, 0, 2300), MAINNET).stage())
                .isEqualTo(Stage.REORGED_BACK);
        Assessment remined = assess(snapshot(1010, 2301), MAINNET);
        assertThat(remined.cutoffTip()).contains(2305);
        assertThat(remined.stage()).isEqualTo(Stage.DEADLINE_NEAR);
    }

    // A daemon which already reports the release (the answer of a release call was lost and the click comes back)
    // needs no stage: the click only fetches the key share again
    @Test
    void aReleaseWhichTheDaemonAlreadyMadeNeedsNoStage() {
        for (String state : List.of("SellerReadyToRelease", "TradeClosed:Forced")) {
            Assessment assessment = MuSigSellerReleaseTiming.assess(Optional.of(snapshot(1000, 2439)), true, true, MAINNET,
                    Optional.of(daemonStatus(state)));
            assertThat(assessment.stage()).as(state).isEqualTo(Stage.RELEASED_IN_DAEMON);
            assertThat(assessment.stage().needsAcknowledgement()).isFalse();
            assertThat(MuSigSellerReleaseTiming.assess(Optional.empty(), false, false, Optional.empty(),
                    Optional.of(daemonStatus(state))).stage()).as(state + " without chain data")
                    .isEqualTo(Stage.RELEASED_IN_DAEMON);
        }
        assertThat(MuSigSellerReleaseTiming.assess(Optional.of(snapshot(1000, 2439)), true, true, MAINNET,
                Optional.of(daemonStatus("BuyerReadyToRelease"))).stage()).isEqualTo(Stage.WARNING_DUE);
    }

    // A stage which shows blocks carries the cutoff, the first Warning tip and the tip, and a stage without chain heights
    // carries none, so that a reader of the heights of a timed stage never finds one missing
    @Test
    void anAssessmentCarriesTheHeightsExactlyForTheStagesWhichShowBlocks() {
        EnumSet<Stage> timed = EnumSet.of(Stage.ON_TIME, Stage.DEADLINE_AHEAD, Stage.DEADLINE_NEAR, Stage.PAST_CUTOFF,
                Stage.WARNING_DUE);
        for (Stage stage : Stage.values()) {
            Optional<Integer> height = Optional.of(2000);
            if (timed.contains(stage)) {
                assertThat(new Assessment(stage, Optional.of(2295), Optional.of(2439), height).stage()).isEqualTo(stage);
                assertThatThrownBy(() -> new Assessment(stage, Optional.empty(), Optional.empty(), Optional.empty()))
                        .as(stage.name()).isInstanceOf(IllegalArgumentException.class);
                assertThatThrownBy(() -> new Assessment(stage, Optional.of(2295), Optional.empty(), height))
                        .as(stage.name()).isInstanceOf(IllegalArgumentException.class);
            } else {
                assertThat(new Assessment(stage, Optional.empty(), Optional.empty(), Optional.empty()).stage())
                        .isEqualTo(stage);
                assertThatThrownBy(() -> new Assessment(stage, Optional.of(2295), Optional.of(2439), height))
                        .as(stage.name()).isInstanceOf(IllegalArgumentException.class);
            }
        }
    }

    // The late stages and UNKNOWN need the acknowledgement of exactly that stage; a stage which got better than the
    // acknowledged one needs none, and one which got worse needs a new one
    @Test
    void anAcknowledgementMatchesTheLateStageExactly() {
        EnumSet<Stage> late = EnumSet.of(Stage.PAST_CUTOFF, Stage.WARNING_DUE, Stage.UNKNOWN);
        for (Stage current : Stage.values()) {
            assertThat(current.needsAcknowledgement()).as(current.name()).isEqualTo(late.contains(current));
            for (Stage acknowledged : Stage.values()) {
                boolean expected = !late.contains(current) || current == acknowledged;
                assertThat(MuSigSellerReleaseTiming.isAcknowledged(current, acknowledged))
                        .as("%s acknowledged as %s", current, acknowledged)
                        .isEqualTo(expected);
            }
        }
        assertThat(EnumSet.allOf(Stage.class).stream().filter(Stage::refusesRelease))
                .containsExactlyInAnyOrder(Stage.REORGED_BACK, Stage.CONFLICTED);
    }

    private static Assessment assess(MuSigDepositTxStatus snapshot, Optional<BitcoinNetwork> network) {
        return MuSigSellerReleaseTiming.assess(Optional.ofNullable(snapshot), true, true, network, Optional.empty());
    }

    // The DepositTx in block depositHeight, seen at the tip
    private static MuSigDepositTxStatus snapshot(int depositHeight, int tip) {
        return new MuSigDepositTxStatus(DEPOSIT_TX_ID, tip - depositHeight + 1, tip);
    }

    private static MuSigDaemonTradeStatus daemonStatus(String state) {
        return new MuSigDaemonTradeStatus(MuSigDaemonTradeStatus.Status.LIVE, state, Optional.empty(), 1, 0,
                MuSigDaemonTradeStatus.DepositTimeout.NONE, 0);
    }
}

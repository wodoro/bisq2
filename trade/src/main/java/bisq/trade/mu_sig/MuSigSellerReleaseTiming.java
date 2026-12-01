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

import java.util.Optional;

import static com.google.common.base.Preconditions.checkArgument;

/**
 * How late the seller's receipt confirmation (message F) would be, from the daemon's chain snapshot
 * (seller-release-cutoff.md). F gives the buyer the seller's key share, and the seller's only exit is then the Swap
 * Tx. From the swap cutoff t_cut = h_D + W - 1 - swap_margin on, musigd sends the Swap Tx at once and it has at most
 * swap_margin blocks before the buyer's Warning Tx can confirm (exactly swap_margin at t_cut); a buyer's Warning Tx
 * confirmed first is answered with the Redirect Tx, which pays the escrow to the Burningman receivers (bisq-musig
 * ADR-0002 D4). Not confirming does not protect a seller who was paid: the buyer can post the Warning Tx from h_D + W -
 * 1 either way. So a late release is never refused; it needs the acknowledgement of its stage.
 */
public final class MuSigSellerReleaseTiming {
    // Judgment values of the stage windows, in blocks before the cutoff, the same on every network: the last day
    // (musigd's g_wait on mainnet), and three days before it
    static final int NEAR_WINDOW = 144;
    static final int AHEAD_WINDOW = 432;

    /**
     * The acknowledgement of no late stage, which the usual question of the receipt step gives: a call with it runs
     * only while the current stage needs no acknowledgement (isAcknowledged).
     */
    public static final Stage NO_LATE_ACKNOWLEDGEMENT = Stage.ON_TIME;

    public enum Stage {
        // More than AHEAD_WINDOW blocks before the cutoff
        ON_TIME,
        // At most AHEAD_WINDOW blocks before the cutoff
        DEADLINE_AHEAD,
        // At most NEAR_WINDOW blocks before the cutoff
        DEADLINE_NEAR,
        // At or after the cutoff, before the first Warning tip (zone B of ADR-0002 D4)
        PAST_CUTOFF,
        // At or after the first Warning tip h_D + W - 1: the buyer's Warning Tx can be in the next block (zone C)
        WARNING_DUE,
        // No current chain data: no snapshot of this run, the observation is unavailable, the snapshot is stale, the
        // network is not reported, or the snapshot holds no chain fact
        UNKNOWN,
        // A current snapshot shows the DepositTx in no block
        REORGED_BACK,
        // A current snapshot shows a confirmed tx which spends an input of the DepositTx
        CONFLICTED,
        // The daemon already released the key share (SellerReadyToRelease, or its Swap Tx closed the trade): a click
        // only fetches the key share again
        RELEASED_IN_DAEMON;

        public boolean needsAcknowledgement() {
            return this == PAST_CUTOFF || this == WARNING_DUE || this == UNKNOWN;
        }

        public boolean refusesRelease() {
            return this == REORGED_BACK || this == CONFLICTED;
        }

        // The stages which follow from the heights of a current snapshot and show them
        boolean hasHeights() {
            return this == ON_TIME || this == DEADLINE_AHEAD || this == DEADLINE_NEAR || this == PAST_CUTOFF
                    || this == WARNING_DUE;
        }
    }

    /**
     * The heights are present exactly for the stages ON_TIME to WARNING_DUE, which follow from them, so a reader of
     * those stages can rely on them.
     *
     * @param cutoffTip       t_cut, once the deposit height and the network are known
     * @param firstWarningTip h_D + W - 1, the first tip from which the buyer can publish its Warning Tx
     * @param tip             The chain tip of the snapshot which gave the stage
     */
    public record Assessment(Stage stage,
                             Optional<Integer> cutoffTip,
                             Optional<Integer> firstWarningTip,
                             Optional<Integer> tip) {
        public Assessment {
            boolean allHeights = cutoffTip.isPresent() && firstWarningTip.isPresent() && tip.isPresent();
            boolean noHeights = cutoffTip.isEmpty() && firstWarningTip.isEmpty() && tip.isEmpty();
            checkArgument(stage.hasHeights() ? allHeights : noHeights,
                    "Stage %s needs all heights if it shows blocks and none otherwise", stage);
        }

        private static Assessment of(Stage stage) {
            return new Assessment(stage, Optional.empty(), Optional.empty(), Optional.empty());
        }

        /**
         * The blocks from the tip to the cutoff, 0 at or after it. Empty while the cutoff is unknown.
         */
        public Optional<Integer> findBlocksToCutoff() {
            return cutoffTip.flatMap(cutoff -> tip.map(current -> Math.max(0, cutoff - current)));
        }

        /**
         * The blocks from the tip to the first Warning tip, 0 at or after it. Empty while it is unknown.
         */
        public Optional<Integer> findBlocksToWarning() {
            return firstWarningTip.flatMap(first -> tip.map(current -> Math.max(0, first - current)));
        }
    }

    private MuSigSellerReleaseTiming() {
    }

    /**
     * @param snapshot             The newest chain snapshot of this run, empty before the first
     * @param observationAvailable Whether the daemon can watch the chain of the trade
     * @param freshSnapshot        Whether the tip of the snapshot is younger than the stale limit of the trade
     *                             service, counted from the first snapshot of this run which showed that tip height
     *                             (MuSigTradeService), not from the receipt of the last snapshot
     * @param network              The network of the own musigd, which sets the locks and the margin
     * @param daemonStatus         The daemon's last trade status
     */
    public static Assessment assess(Optional<MuSigDepositTxStatus> snapshot,
                                    boolean observationAvailable,
                                    boolean freshSnapshot,
                                    Optional<BitcoinNetwork> network,
                                    Optional<MuSigDaemonTradeStatus> daemonStatus) {
        if (daemonStatus.filter(MuSigSellerReleaseTiming::isReleasedInDaemon).isPresent()) {
            return Assessment.of(Stage.RELEASED_IN_DAEMON);
        }
        // Blocks come on demand on regtest, so an old snapshot there is no stalled view
        boolean current = freshSnapshot || network.filter(net -> net == BitcoinNetwork.REGTEST).isPresent();
        if (snapshot.isEmpty() || !observationAvailable || !current) {
            return Assessment.of(Stage.UNKNOWN);
        }
        MuSigDepositTxStatus chain = snapshot.get();
        if (chain.depositConflicted()) {
            return Assessment.of(Stage.CONFLICTED);
        }
        if (!chain.isConfirmed()) {
            return Assessment.of(Stage.REORGED_BACK);
        }
        if (network.isEmpty()) {
            return Assessment.of(Stage.UNKNOWN);
        }
        MuSigTimelocks locks = MuSigTimelocks.of(network.get());
        int tip = chain.tipHeight();
        // A tx with more confirmations than blocks up to the tip is no chain fact, and a tip whose first Warning tip
        // is above the int range would overflow
        if (chain.confirmations() > tip || tip > Integer.MAX_VALUE - locks.warning()) {
            return Assessment.of(Stage.UNKNOWN);
        }
        // A tx with one confirmation is in the tip block
        int depositTxHeight = tip - chain.confirmations() + 1;
        int firstWarningTip = locks.firstWarningTip(depositTxHeight);
        int cutoffTip = locks.swapCutoffTip(depositTxHeight);
        int blocksToCutoff = cutoffTip - tip;
        Stage stage;
        if (tip >= firstWarningTip) {
            stage = Stage.WARNING_DUE;
        } else if (blocksToCutoff <= 0) {
            stage = Stage.PAST_CUTOFF;
        } else if (blocksToCutoff <= NEAR_WINDOW) {
            stage = Stage.DEADLINE_NEAR;
        } else if (blocksToCutoff <= AHEAD_WINDOW) {
            stage = Stage.DEADLINE_AHEAD;
        } else {
            stage = Stage.ON_TIME;
        }
        return new Assessment(stage, Optional.of(cutoffTip), Optional.of(firstWarningTip), Optional.of(tip));
    }

    /**
     * Whether a release acknowledged for one stage may run in the current one: a late stage or UNKNOWN needs the
     * acknowledgement of exactly that stage, so a stage which got worse while the user read the dialog asks again,
     * and a stage which got better needs none. Only PAST_CUTOFF, WARNING_DUE and UNKNOWN acknowledge anything; any
     * other value acknowledges no late stage.
     */
    public static boolean isAcknowledged(Stage current, Stage acknowledged) {
        return !current.needsAcknowledgement() || current == acknowledged;
    }

    private static boolean isReleasedInDaemon(MuSigDaemonTradeStatus status) {
        return status.isSellerReadyToRelease() || status.isForceClosed();
    }
}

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

/**
 * The relative timelocks of the Warning, Redirect and Claim Tx and the response timing of musigd, in blocks (ADR-0002
 * D2 and D5). musigd does not report them (GetInfo carries the network only), so bisq2 pins the values of
 * bisq-musig 8996871 (`protocol/src/timelocks.rs`, profile digest TIMELOCK_PROFILE_DIGEST) per network.
 * MuSigTimelocksTest pins a copy of that digest together with MuSigProtocol.VERSION (INV-0002-06): it fails when this
 * pin no longer gives the copy, not when musigd changes. New locks in musigd need a new pin, a new copy of the digest
 * and a bump of MuSigProtocol.VERSION.
 *
 * @param warning        W, the lock of the Warning Tx on the DepositTx
 * @param redirect       R, the lock of the Redirect Tx on the Warning Tx
 * @param claim          C, the lock of the Claim Tx on the Warning Tx
 * @param responseMargin The blocks before the first Claim tip by which musigd aims to send the Redirect Tx (a local
 *                       policy of musigd, not a guarantee)
 * @param lateReleaseMargin The blocks before the first Warning tip from which the seller's receipt confirmation
 *                          (message F) is late: musigd's swap_margin (MAINNET_TIMING, REGTEST_TIMING), the blocks which
 *                          a Swap Tx sent at the swap cutoff has before the buyer's Warning Tx can confirm. Like the
 *                          response margin it is a policy value of musigd, not in the digest, so it can change in musigd
 *                          without a failing test here, and musigd keeps the margins of a stored trade. Only a value
 *                          below musigd's margin under-warns (seller-release-cutoff.md). Read at bisq-musig 43716b5
 *                          (`protocol/src/timelocks.rs`, unchanged at 1e82d66), later than the pin of the locks
 */
public record MuSigTimelocks(int warning, int redirect, int claim, int responseMargin, int lateReleaseMargin) {
    static final MuSigTimelocks MAINNET = new MuSigTimelocks(1440, 1, 1440, 144, 144);
    static final MuSigTimelocks REGTEST = new MuSigTimelocks(5, 1, 5, 2, 1);

    /**
     * The locks of the network of musigd. Testnet and signet use the locks of mainnet, as in musigd.
     */
    public static MuSigTimelocks of(BitcoinNetwork network) {
        return switch (network) {
            case MAINNET, TESTNET -> MAINNET;
            case REGTEST -> REGTEST;
        };
    }

    /**
     * The first tip at which a node accepts a Warning Tx of a DepositTx confirmed at the given height, so the Warning Tx
     * can be in the next block (BIP68: height + W - 1, musigd first_warning_tip).
     */
    public int firstWarningTip(int depositTxHeight) {
        return depositTxHeight + warning - 1;
    }

    /**
     * The swap cutoff t_cut of a DepositTx confirmed at the given height (h_D + W - 1 - swap_margin, musigd
     * swap_cutoff, ADR-0002 D4). From this tip on, a released key share makes musigd send the Swap Tx at once, and the
     * Swap Tx has at most the margin's number of blocks before the buyer's Warning Tx can confirm (exactly the margin
     * at this tip, fewer after it).
     */
    public int swapCutoffTip(int depositTxHeight) {
        return firstWarningTip(depositTxHeight) - lateReleaseMargin;
    }

    /**
     * The first tip at which a node accepts the poster's Claim Tx of a Warning Tx confirmed at the given height, so the
     * Claim Tx can be in the next block (BIP68: height + C - 1).
     */
    public int firstClaimTip(int warningTxHeight) {
        return warningTxHeight + claim - 1;
    }

    /**
     * The last tip at which musigd first sends the Redirect Tx in answer to the peer's Warning Tx confirmed at the given
     * height (h_W + C - 1 - response margin, ADR-0002 D5).
     */
    public int responseDeadline(int warningTxHeight) {
        return firstClaimTip(warningTxHeight) - responseMargin;
    }
}

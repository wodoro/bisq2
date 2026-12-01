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

import bisq.burningman.mu_sig.BurningmanReceiver;
import bisq.burningman.mu_sig.BurningmanSnapshots;
import bisq.trade.protobuf.ReceiverAddressAndAmount;
import com.google.common.annotations.VisibleForTesting;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.stream.IntStream;

/**
 * Computes the burningman receivers of the RedirectTx. This is the one production implementation;
 * the Rust compute_receivers_from_shares is a test oracle. Its rules and constants are frozen per
 * MuSigProtocol.VERSION (bisq-musig ADR-0007 D5, D6).
 */
public final class DelayedPayoutTxReceiverService {
    // At most floor((40,000 - 444) / 172) receivers, so that a RedirectTx of any allowed output
    // types stays within 40,000 wu and its output count fits in one byte (ADR-0007 D6).
    public static final int MAX_REDIRECT_RECEIVERS = 229;
    // The largest output count encoded as a one byte CompactSize.
    static final int MAX_ONE_BYTE_COMPACT_SIZE = 252;
    // The anchor output of the RedirectTx.
    static final int NON_RECEIVER_OUTPUTS = 1;
    // Value (8 bytes) and script length (1 byte) of an output, beside the scriptPubKey.
    private static final int OUTPUT_OVERHEAD_BYTES = 9;
    // Growth of the output count CompactSize from one to three bytes.
    private static final int COMPACT_SIZE_GROWTH_BYTES = 2;
    private static final int WITNESS_SCALE_FACTOR = 4;

    // Outputs paying less than this absolute satoshi amount are excluded:
    private static final long MIN_OUTPUT_AMOUNT = 1000;
    // Twice the cost (32 bytes) of a P2SH output -- outputs paying less than this weight-equivalent are excluded:
    private static final long MIN_OUTPUT_EQUIVALENT_WEIGHT = 256;

    private DelayedPayoutTxReceiverService() {
    }

    /**
     * The redirectReceiverBound of NonceSharesRequest (ADR-0003 D4 (e)): the most receivers which
     * {@link #computeReceivers(List, long, long)} can return for these candidates, whatever amount
     * and fee rate the trade later uses. musigd sizes the Redirect reserve for it, refuses a longer
     * list and refuses 0, so an empty list gives 1. That case is defensive only: a BurningmanSnapshot
     * rejects an empty list, and there is no fallback receiver, so if it ever came the trade would
     * fail later in {@link #computeReceivers(List, long, long)}, after both nonce halves were sent.
     */
    public static int redirectReceiverBound(List<BurningmanReceiver> receivers) {
        return Math.max(1, Math.min(receivers.size(), MAX_REDIRECT_RECEIVERS));
    }

    /**
     * @param receivers the usable receivers of the trade's burningman snapshot
     * @throws IllegalArgumentException if no receiver can be included economically, or the included
     *                                  shares sum below {@link BurningmanSnapshots#MIN_INCLUDED_SHARE_SUM}
     */
    public static List<ReceiverAddressAndAmount> computeReceivers(List<BurningmanReceiver> receivers,
                                                                  long availableAmountMsat,
                                                                  long feeRateSatPerKwu) {
        return computeReceivers(receivers, availableAmountMsat, feeRateSatPerKwu,
                MAX_REDIRECT_RECEIVERS, BurningmanSnapshots.MIN_INCLUDED_SHARE_SUM);
    }

    @VisibleForTesting
    static List<ReceiverAddressAndAmount> computeReceivers(List<BurningmanReceiver> receivers,
                                                           long availableAmountMsat,
                                                           long feeRateSatPerKwu,
                                                           int maxReceivers,
                                                           double minIncludedShareSum) {
        // The total order of ADR-0007 D4 (share descending, then scriptPubKey bytes) makes the
        // result independent of the input order.
        var sortedBM = new ArrayList<>(receivers);
        sortedBM.sort(BurningmanSnapshots.COMPUTATION_ORDER);

        // Compute the total to receive after subtracting the tx fee, and which receivers can be economically included.
        long minOutputAmount = minOutputAmount(feeRateSatPerKwu);
        long totalToReceiveMsat = availableAmountMsat;
        double totalShare = 0.0;
        int numReceivers = 0;
        for (var bm : sortedBM) {
            if (numReceivers == maxReceivers) {
                break;
            }
            double newTotalShare = totalShare + bm.getShare();
            long newTotalToReceiveMsat = totalToReceiveMsat - outputCostMsat(bm.getScriptPubKey().length, numReceivers, feeRateSatPerKwu);
            long newTotalToReceive = newTotalToReceiveMsat / 1000;
            long outputAmount = Math.round(newTotalToReceive * (bm.getShare() / newTotalShare));
            if (outputAmount < minOutputAmount) {
                // No further receivers with this share size or smaller can be economically added.
                break;
            }
            if (minOutputAmount * (numReceivers + 1) > newTotalToReceive) {
                // We would get stuck if we include any more outputs, since there are insufficient funds for all of
                // them, even paying each the allowed minimum.
                break;
            }
            totalShare = newTotalShare;
            totalToReceiveMsat = newTotalToReceiveMsat;
            numReceivers++;
        }
        if (numReceivers == 0) {
            throw new IllegalArgumentException("Could not economically include any receivers: " +
                    "availableAmountMsat=" + availableAmountMsat + ", feeRateSatPerKwu=" + feeRateSatPerKwu);
        }
        if (totalShare < minIncludedShareSum) {
            // Renormalising over too few receivers would hand them more than share / bound (ADR-0007 D7).
            throw new IllegalArgumentException("The included receivers hold only " + totalShare
                    + " of the shares, below the bound " + minIncludedShareSum + ": availableAmountMsat="
                    + availableAmountMsat + ", feeRateSatPerKwu=" + feeRateSatPerKwu);
        }

        // Convert the included shares into absolute satoshi amounts, subject to rounding errors.
        double finalTotalShare = totalShare;
        long totalToReceive = totalToReceiveMsat / 1000;
        long[] outputAmounts = sortedBM.stream()
                .limit(numReceivers)
                .mapToLong(bm -> Math.round(totalToReceive * (bm.getShare() / finalTotalShare)))
                .toArray();

        // Correct any slight total overpayment/underpayment to the receivers (likely just a few satoshis), by
        // subtracting/adding a uniform (or as close to uniform as possible) amount from/to each output, favoring the
        // bigger receivers and making sure that no receiver amount dips below the fee dependent 'minOutputAmount'.
        long underpayment = totalToReceive - Arrays.stream(outputAmounts).sum();
        for (int i = numReceivers; i-- > 0; ) {
            long correction = Math.max(Math.floorDiv(underpayment, i + 1), minOutputAmount - outputAmounts[i]);
            outputAmounts[i] += correction;
            underpayment -= correction;
        }
        return IntStream.range(0, numReceivers)
                .mapToObj(i -> ReceiverAddressAndAmount.newBuilder()
                        .setAddress(sortedBM.get(i).getAddress())
                        .setAmount(outputAmounts[i])
                        .build())
                .toList();
    }

    @VisibleForTesting
    static long minOutputAmount(long feeRateSatPerKwu) {
        return Math.max(MIN_OUTPUT_AMOUNT, (MIN_OUTPUT_EQUIVALENT_WEIGHT * feeRateSatPerKwu + 999) / 1000);
    }

    /**
     * The fee cost of the receiver output at the zero-based index. The output that takes the output
     * count past {@link #MAX_ONE_BYTE_COMPACT_SIZE} also pays for the longer count.
     */
    @VisibleForTesting
    static long outputCostMsat(int scriptPubKeyLength, int index, long feeRateSatPerKwu) {
        return outputWeight(scriptPubKeyLength, index, NON_RECEIVER_OUTPUTS) * feeRateSatPerKwu;
    }

    @VisibleForTesting
    static int outputWeight(int scriptPubKeyLength, int index, int nonReceiverOutputs) {
        int bytes = scriptPubKeyLength + OUTPUT_OVERHEAD_BYTES;
        if (index == MAX_ONE_BYTE_COMPACT_SIZE - nonReceiverOutputs) {
            bytes += COMPACT_SIZE_GROWTH_BYTES;
        }
        return WITNESS_SCALE_FACTOR * bytes;
    }
}

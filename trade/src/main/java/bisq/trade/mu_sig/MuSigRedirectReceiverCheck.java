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
import bisq.burningman.mu_sig.BurningmanSnapshot;
import bisq.trade.protobuf.ReceiverAddressAndAmount;
import com.google.common.math.LongMath;

import java.math.RoundingMode;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.LongStream;

import static com.google.common.base.Preconditions.checkArgument;

/**
 * The arbitrator's check that a confirmed RedirectTx paid the burningmen of the trade's snapshot
 * (ADR-0007 D8 (c)), before any nonzero arbitration result. It uses only the arbitrator's own copy
 * of the snapshot and data of the confirmed tx, nothing a trader reports: in a self trade both
 * clients may be modified. The snapshot must come from oracle-signed data
 * (MuSigBurningmanSnapshotService or signed data kept with the dispute); this check does not verify
 * signatures.
 */
// TODO ADR-0007 D8 (c), INV-0007-12, task BT-20: no production caller yet. The arbitration flow in
//  support needs the confirmed Redirect from a chain view (ADR-0005 D9) and the snapshot kept for open
//  disputes, and support cannot see this module. WP-16 activation gate item: no MuSig activation with
//  burningman receivers before an arbitrator refuses a nonzero result for a wrong Redirect.
public final class MuSigRedirectReceiverCheck {
    // The anchor output of the RedirectTx.
    static final long ANCHOR_OUTPUT_SATS = 330;
    // The RedirectTx weight without its receiver outputs: 4 x 94 non-witness bytes (one P2TR key-path
    // input, the P2TR anchor output) plus 68 witness bytes (bisq-musig protocol/src/transaction.rs).
    static final long REDIRECT_TX_BASE_WEIGHT = 444;

    public record ReceiverOutput(byte[] scriptPubKey, long amount) {
        public ReceiverOutput {
            scriptPubKey = scriptPubKey.clone();
        }

        @Override
        public byte[] scriptPubKey() {
            return scriptPubKey.clone();
        }
    }

    private MuSigRedirectReceiverCheck() {
    }

    /**
     * @param redirectInputSats the input value E of the confirmed RedirectTx
     * @param receiverOutputs   its receiver outputs in tx order, without the anchor
     * @param minFeeRate        the lowest acceptable fee rate in sat/kwu
     * @param maxFeeRate        the highest acceptable fee rate in sat/kwu
     * @return true only if, for one fee rate the tx paid within the bounds, the list recomputed from
     * the snapshot equals the outputs in order, script and amount
     */
    public static boolean isPaidAsComputed(BurningmanSnapshot snapshot,
                                           long redirectInputSats,
                                           List<ReceiverOutput> receiverOutputs,
                                           long minFeeRate,
                                           long maxFeeRate) {
        checkArgument(minFeeRate > 0 && minFeeRate <= maxFeeRate, "Invalid fee rate bounds");
        if (receiverOutputs.isEmpty() || receiverOutputs.size() > DelayedPayoutTxReceiverService.MAX_REDIRECT_RECEIVERS
                || redirectInputSats <= ANCHOR_OUTPUT_SATS) {
            return false;
        }
        long receiverSum = 0;
        long weight = REDIRECT_TX_BASE_WEIGHT;
        for (int i = 0; i < receiverOutputs.size(); i++) {
            ReceiverOutput output = receiverOutputs.get(i);
            if (output.amount() <= 0) {
                return false;
            }
            receiverSum = Math.addExact(receiverSum, output.amount());
            weight += DelayedPayoutTxReceiverService.outputWeight(output.scriptPubKey().length, i,
                    DelayedPayoutTxReceiverService.NON_RECEIVER_OUTPUTS);
        }
        long fee = redirectInputSats - ANCHOR_OUTPUT_SATS - receiverSum;
        if (fee < 0) {
            return false;
        }
        long redirectedSats = redirectInputSats - ANCHOR_OUTPUT_SATS;
        return feeRateCandidates(fee, weight)
                .filter(rate -> rate >= minFeeRate && rate <= maxFeeRate)
                .anyMatch(rate -> reproduces(snapshot, redirectedSats, rate, receiverOutputs));
    }

    /**
     * The rates r in sat/kwu with r x W <= 1000 x F <= r x W + 999, because fees round up to whole
     * satoshis. At most two for W of 568 wu or more.
     */
    static LongStream feeRateCandidates(long fee, long weight) {
        long feeMsat = Math.multiplyExact(fee, 1000);
        long lowest = Math.max(1, LongMath.divide(feeMsat - 999, weight, RoundingMode.CEILING));
        long highest = Math.floorDiv(feeMsat, weight);
        return LongStream.rangeClosed(lowest, highest);
    }

    private static boolean reproduces(BurningmanSnapshot snapshot,
                                      long redirectedSats,
                                      long feeRate,
                                      List<ReceiverOutput> receiverOutputs) {
        long availableMsat = Math.subtractExact(Math.multiplyExact(redirectedSats, 1000),
                Math.multiplyExact(feeRate, REDIRECT_TX_BASE_WEIGHT));
        List<ReceiverAddressAndAmount> expected;
        try {
            expected = DelayedPayoutTxReceiverService.computeReceivers(snapshot.getReceivers(), availableMsat, feeRate);
        } catch (IllegalArgumentException e) {
            return false;
        }
        if (expected.size() != receiverOutputs.size()) {
            return false;
        }
        Map<String, BurningmanReceiver> receiverByAddress = snapshot.getReceivers().stream()
                .collect(Collectors.toMap(BurningmanReceiver::getAddress, Function.identity(), (a, b) -> a));
        for (int i = 0; i < expected.size(); i++) {
            ReceiverAddressAndAmount expectedOutput = expected.get(i);
            ReceiverOutput output = receiverOutputs.get(i);
            byte[] expectedScript = receiverByAddress.get(expectedOutput.getAddress()).getScriptPubKey();
            if (expectedOutput.getAmount() != output.amount() || !Arrays.equals(expectedScript, output.scriptPubKey())) {
                return false;
            }
        }
        return true;
    }
}

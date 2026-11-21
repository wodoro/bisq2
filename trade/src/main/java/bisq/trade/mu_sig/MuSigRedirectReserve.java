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

import static com.google.common.base.Preconditions.checkArgument;

/**
 * The Redirect reserve of a trader (ADR-0003 D4 (e)): a coin of the own wallet which the DepositTx creates and which
 * stays held until the trade ends, so that a CPFP child can lift the largest Redirect Tx of the trade. musigd sizes it
 * and refuses a setup which the wallet cannot fund with it (INSUFFICIENT_FUNDS). The client computes it only to refuse
 * a setup early which musigd would refuse anyway (BT-55).
 * <p>
 * R = ceil(T x (444 + 172 n + 674) / 1000) sats, with the reserve rate T = min(cap, max(12,500, 4 x prepared rate))
 * sat/kwu and n the redirect receiver bound. The constants and the rounding must equal bisq-musig protocol/src/fees.rs
 * (reserve_fee_rate, reserve_amount, REDIRECT_TX_BASE_WEIGHT, P2TR_OUTPUT_WEIGHT, CPFP_CHILD_WEIGHT); a re-pin of the
 * musigd protos must re-check them.
 */
public final class MuSigRedirectReserve {
    static final long RESERVE_FEE_RATE_MULTIPLIER = 4;
    // sat/kwu
    static final long RESERVE_MIN_FEE_RATE = 12_500;
    // The signed Redirect Tx without receivers, one P2TR output, and the signed CPFP child (weight units)
    static final long REDIRECT_TX_BASE_WEIGHT = 444;
    static final long P2TR_OUTPUT_WEIGHT = 172;
    static final long CPFP_CHILD_WEIGHT = 674;

    private MuSigRedirectReserve() {
    }

    /**
     * @param preparedTxFeeRate the prepared tx fee rate of the trade in sat/kwu
     */
    public static long reserveFeeRate(long preparedTxFeeRate) {
        checkArgument(preparedTxFeeRate >= 0, "preparedTxFeeRate must not be negative");
        long scaled = preparedTxFeeRate > MuSigFeeRateNegotiation.FEE_RATE_CAP
                ? MuSigFeeRateNegotiation.FEE_RATE_CAP
                : preparedTxFeeRate * RESERVE_FEE_RATE_MULTIPLIER;
        return Math.min(MuSigFeeRateNegotiation.FEE_RATE_CAP, Math.max(RESERVE_MIN_FEE_RATE, scaled));
    }

    /**
     * @param preparedTxFeeRate the prepared tx fee rate of the trade in sat/kwu
     * @param receiverBound     the redirect receiver bound of the trade (NonceSharesRequest), 1 to 229
     * @return the reserve in sats
     */
    public static long amount(long preparedTxFeeRate, int receiverBound) {
        checkArgument(receiverBound >= 1 && receiverBound <= DelayedPayoutTxReceiverService.MAX_REDIRECT_RECEIVERS,
                "receiverBound must be 1 to " + DelayedPayoutTxReceiverService.MAX_REDIRECT_RECEIVERS);
        long weight = REDIRECT_TX_BASE_WEIGHT + P2TR_OUTPUT_WEIGHT * receiverBound + CPFP_CHILD_WEIGHT;
        long fee = Math.multiplyExact(reserveFeeRate(preparedTxFeeRate), weight);
        // Rounded up, as rust-bitcoin FeeRate::fee_wu
        return Math.addExact(fee, 999) / 1000;
    }

    /**
     * The least reserve of a trade with this receiver bound, whatever its prepared tx fee rate: the reserve at the
     * minimum reserve rate. A wallet which cannot fund it cannot fund the trade.
     */
    public static long minimumAmount(int receiverBound) {
        return amount(0, receiverBound);
    }
}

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

/**
 * The agreement of the DepositTx and the prepared tx fee rates between taker and maker (ADR-0003 D2). The taker sends
 * a range for each rate in message A, the maker answers with one rate of each range in message B, and both pass these
 * rates to musigd. All rates are in sat/kwu.
 * <p>
 * musigd computes the ranges and the accepted rates from its own fee estimate, so the application only checks the
 * values it receives: {@link Range#isWellFormed} and {@link #areRatesInRanges} (through {@link MuSigFeeRateAgreement}).
 */
public final class MuSigFeeRateNegotiation {
    // ADR-0003 Constants (needs maintainer ratification). The bounds of every peer value; they must equal FEE_RATE_FLOOR
    // and FEE_RATE_CAP of bisq-musig protocol/src/fees.rs, which a re-pin of the musigd protos must re-check
    public static final long FEE_RATE_FLOOR = 250;
    public static final long FEE_RATE_CAP = 250_000;

    public record Range(long min, long max) {
        public boolean contains(long rate) {
            return rate >= min && rate <= max;
        }

        /**
         * A range of a peer is well formed if it is not empty and lies within [floor, cap].
         */
        public boolean isWellFormed() {
            return min <= max && min >= FEE_RATE_FLOOR && max <= FEE_RATE_CAP;
        }
    }

    public record Ranges(Range depositTxFeeRateRange, Range preparedTxFeeRateRange) {
    }

    public record Rates(long depositTxFeeRate, long preparedTxFeeRate) {
    }

    private MuSigFeeRateNegotiation() {
    }

    /**
     * The taker accepts the maker's rates of message B only if each lies in the range the taker sent.
     */
    public static boolean areRatesInRanges(Rates makersRates, Ranges takersRanges) {
        return takersRanges.depositTxFeeRateRange().contains(makersRates.depositTxFeeRate())
                && takersRanges.preparedTxFeeRateRange().contains(makersRates.preparedTxFeeRate());
    }

    public static boolean isWithinBounds(long rate) {
        return rate >= FEE_RATE_FLOOR && rate <= FEE_RATE_CAP;
    }
}

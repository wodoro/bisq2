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

import com.google.common.math.LongMath;

import java.math.RoundingMode;
import java.util.Optional;

import static com.google.common.base.Preconditions.checkArgument;

/**
 * The agreement of the DepositTx and the prepared tx fee rates between taker and maker (ADR-0003 D2). The taker sends
 * a range for each rate in message A, the maker answers with one rate of each range in message B, and both pass these
 * rates to musigd. All rates are in sat/kwu.
 * <p>
 * Not wired yet: no flow calls it, and both traders use the constant of {@link MuSigFeeRateProvider} until messages A
 * and B carry the fields (docs/specifications/trade/mu-sig/fee-rate-agreement.md, residual risks).
 */
public final class MuSigFeeRateNegotiation {
    // ADR-0003 Constants (needs maintainer ratification)
    public static final long FEE_RATE_FLOOR = 250;
    public static final long FEE_RATE_CAP = 250_000;
    static final long DEPOSIT_FEE_MARGIN_PERMILLE = 1200;
    static final long FEE_TOLERANCE_LOW_PERMILLE = 800;
    static final long FEE_TOLERANCE_HIGH_PERMILLE = 1500;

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

        long clamp(long rate) {
            return Math.min(Math.max(rate, min), max);
        }
    }

    public record Ranges(Range depositTxFeeRateRange, Range preparedTxFeeRateRange) {
    }

    public record Rates(long depositTxFeeRate, long preparedTxFeeRate) {
    }

    public enum Refusal {
        MALFORMED_RANGE,
        NO_COMMON_RATE
    }

    private MuSigFeeRateNegotiation() {
    }

    /**
     * The deposit estimate: the estimate plus the DepositTx margin, at most the cap.
     */
    public static long depositEstimate(long estimate) {
        return Math.min(FEE_RATE_CAP, permille(clampToBounds(estimate), DEPOSIT_FEE_MARGIN_PERMILLE, RoundingMode.CEILING));
    }

    /**
     * The own range around an estimate: [floor(e x 0.8), ceil(e x 1.5)] within [floor, min(cap, user maximum)].
     *
     * @param userMaximum the highest rate the user accepts; the cap if the user set none
     */
    public static Range ownRange(long estimate, long userMaximum) {
        checkArgument(userMaximum >= FEE_RATE_FLOOR, "The user maximum must be at least the floor");
        long upper = Math.min(FEE_RATE_CAP, userMaximum);
        long e = clampToBounds(estimate);
        long min = Math.max(FEE_RATE_FLOOR, permille(e, FEE_TOLERANCE_LOW_PERMILLE, RoundingMode.FLOOR));
        long max = Math.min(upper, permille(e, FEE_TOLERANCE_HIGH_PERMILLE, RoundingMode.CEILING));
        return new Range(Math.min(min, max), max);
    }

    /**
     * The ranges of the taker's message A, both around the taker's prepared estimate.
     */
    public static Ranges takersRanges(long preparedEstimate, long userMaximum) {
        return new Ranges(ownRange(depositEstimate(preparedEstimate), userMaximum),
                ownRange(preparedEstimate, userMaximum));
    }

    /**
     * The maker's answer to the taker's ranges: for each, the maker's own estimate clamped into the taker's range, if
     * that rate also lies in the maker's own range.
     */
    public static Answer makersAnswer(Ranges takersRanges, long makersPreparedEstimate, long userMaximum) {
        Range deposit = takersRanges.depositTxFeeRateRange();
        Range prepared = takersRanges.preparedTxFeeRateRange();
        if (!deposit.isWellFormed() || !prepared.isWellFormed()) {
            return Answer.refused(Refusal.MALFORMED_RANGE);
        }
        Ranges own = takersRanges(makersPreparedEstimate, userMaximum);
        long depositRate = deposit.clamp(depositEstimate(makersPreparedEstimate));
        long preparedRate = prepared.clamp(clampToBounds(makersPreparedEstimate));
        if (!own.depositTxFeeRateRange().contains(depositRate) || !own.preparedTxFeeRateRange().contains(preparedRate)) {
            return Answer.refused(Refusal.NO_COMMON_RATE);
        }
        return Answer.accepted(new Rates(depositRate, preparedRate));
    }

    /**
     * The taker accepts the maker's rates of message B only if each lies in the range the taker sent.
     */
    public static boolean areRatesInRanges(Rates makersRates, Ranges takersRanges) {
        return takersRanges.depositTxFeeRateRange().contains(makersRates.depositTxFeeRate())
                && takersRanges.preparedTxFeeRateRange().contains(makersRates.preparedTxFeeRate());
    }

    /**
     * Either the accepted rates or the reason of the refusal.
     */
    public record Answer(Optional<Rates> rates, Optional<Refusal> refusal) {
        static Answer accepted(Rates rates) {
            return new Answer(Optional.of(rates), Optional.empty());
        }

        static Answer refused(Refusal refusal) {
            return new Answer(Optional.empty(), Optional.of(refusal));
        }
    }

    private static long clampToBounds(long rate) {
        return Math.min(Math.max(rate, FEE_RATE_FLOOR), FEE_RATE_CAP);
    }

    private static long permille(long value, long permille, RoundingMode roundingMode) {
        return LongMath.divide(Math.multiplyExact(value, permille), 1000, roundingMode);
    }
}

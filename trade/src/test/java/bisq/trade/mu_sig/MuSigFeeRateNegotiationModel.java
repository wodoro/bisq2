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

import bisq.trade.mu_sig.MuSigFeeRateNegotiation.Range;
import bisq.trade.mu_sig.MuSigFeeRateNegotiation.Ranges;
import bisq.trade.mu_sig.MuSigFeeRateNegotiation.Rates;
import com.google.common.math.LongMath;

import java.math.RoundingMode;
import java.util.Optional;

import static bisq.trade.mu_sig.MuSigFeeRateNegotiation.FEE_RATE_CAP;
import static bisq.trade.mu_sig.MuSigFeeRateNegotiation.FEE_RATE_FLOOR;
import static com.google.common.base.Preconditions.checkArgument;

/**
 * A model of musigd's fee rate negotiation (ADR-0003 D2, fee-rate-agreement.md rule 1), for tests only: musigd
 * computes the ranges and the accepted rates, and the application never does. The constants are those of bisq-musig
 * protocol/src/fees.rs.
 */
final class MuSigFeeRateNegotiationModel {
    static final long DEPOSIT_FEE_MARGIN_PERMILLE = 1200;
    static final long FEE_TOLERANCE_LOW_PERMILLE = 800;
    static final long FEE_TOLERANCE_HIGH_PERMILLE = 1500;

    enum Refusal {
        MALFORMED_RANGE,
        NO_COMMON_RATE
    }

    /**
     * Either the accepted rates or the reason of the refusal.
     */
    record Answer(Optional<Rates> rates, Optional<Refusal> refusal) {
        static Answer accepted(Rates rates) {
            return new Answer(Optional.of(rates), Optional.empty());
        }

        static Answer refused(Refusal refusal) {
            return new Answer(Optional.empty(), Optional.of(refusal));
        }
    }

    private MuSigFeeRateNegotiationModel() {
    }

    /**
     * The deposit estimate: the estimate plus the DepositTx margin, at most the cap.
     */
    static long depositEstimate(long estimate) {
        return Math.min(FEE_RATE_CAP, permille(clampToBounds(estimate), DEPOSIT_FEE_MARGIN_PERMILLE, RoundingMode.CEILING));
    }

    /**
     * The own range around an estimate: [floor(e x 0.8), ceil(e x 1.5)] within [floor, min(cap, user maximum)].
     *
     * @param userMaximum the highest rate the user accepts; the cap if the user set none
     */
    static Range ownRange(long estimate, long userMaximum) {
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
    static Ranges takersRanges(long preparedEstimate, long userMaximum) {
        return new Ranges(ownRange(depositEstimate(preparedEstimate), userMaximum),
                ownRange(preparedEstimate, userMaximum));
    }

    /**
     * The maker's answer to the taker's ranges: for each, the maker's own estimate clamped into the taker's range, if
     * that rate also lies in the maker's own range.
     */
    static Answer makersAnswer(Ranges takersRanges, long makersPreparedEstimate, long userMaximum) {
        Range deposit = takersRanges.depositTxFeeRateRange();
        Range prepared = takersRanges.preparedTxFeeRateRange();
        if (!deposit.isWellFormed() || !prepared.isWellFormed()) {
            return Answer.refused(Refusal.MALFORMED_RANGE);
        }
        Ranges own = takersRanges(makersPreparedEstimate, userMaximum);
        long depositRate = clamp(depositEstimate(makersPreparedEstimate), deposit);
        long preparedRate = clamp(clampToBounds(makersPreparedEstimate), prepared);
        if (!own.depositTxFeeRateRange().contains(depositRate) || !own.preparedTxFeeRateRange().contains(preparedRate)) {
            return Answer.refused(Refusal.NO_COMMON_RATE);
        }
        return Answer.accepted(new Rates(depositRate, preparedRate));
    }

    private static long clamp(long rate, Range range) {
        return Math.min(Math.max(rate, range.min()), range.max());
    }

    private static long clampToBounds(long rate) {
        return Math.min(Math.max(rate, FEE_RATE_FLOOR), FEE_RATE_CAP);
    }

    private static long permille(long value, long permille, RoundingMode roundingMode) {
        return LongMath.divide(Math.multiplyExact(value, permille), 1000, roundingMode);
    }
}

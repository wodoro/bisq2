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
import bisq.trade.mu_sig.MuSigFeeRateNegotiationModel.Refusal;
import org.junit.jupiter.api.Test;

import static bisq.trade.mu_sig.MuSigFeeRateNegotiation.FEE_RATE_CAP;
import static bisq.trade.mu_sig.MuSigFeeRateNegotiation.FEE_RATE_FLOOR;
import static org.assertj.core.api.Assertions.assertThat;

class MuSigFeeRateNegotiationTest {
    private static final long NO_USER_MAXIMUM = FEE_RATE_CAP;

    @Test
    void theOwnRangeSpansMinus20AndPlus50Percent() {
        assertThat(MuSigFeeRateNegotiationModel.ownRange(2_500, NO_USER_MAXIMUM)).isEqualTo(new Range(2_000, 3_750));
        // floor(1001 x 0.8) = 800, ceil(1001 x 1.5) = 1502
        assertThat(MuSigFeeRateNegotiationModel.ownRange(1_001, NO_USER_MAXIMUM)).isEqualTo(new Range(800, 1_502));
    }

    @Test
    void theOwnRangeStaysWithinFloorCapAndUserMaximum() {
        assertThat(MuSigFeeRateNegotiationModel.ownRange(250, NO_USER_MAXIMUM)).isEqualTo(new Range(FEE_RATE_FLOOR, 375));
        assertThat(MuSigFeeRateNegotiationModel.ownRange(1, NO_USER_MAXIMUM)).isEqualTo(new Range(FEE_RATE_FLOOR, 375));
        assertThat(MuSigFeeRateNegotiationModel.ownRange(FEE_RATE_CAP * 2, NO_USER_MAXIMUM))
                .isEqualTo(new Range(200_000, FEE_RATE_CAP));
        assertThat(MuSigFeeRateNegotiationModel.ownRange(2_500, 3_000)).isEqualTo(new Range(2_000, 3_000));
        // A user maximum below the low end leaves the one rate of the user maximum
        assertThat(MuSigFeeRateNegotiationModel.ownRange(2_500, 1_000)).isEqualTo(new Range(1_000, 1_000));
    }

    @Test
    void theDepositRangeIsAroundTheEstimatePlus20Percent() {
        assertThat(MuSigFeeRateNegotiationModel.depositEstimate(2_500)).isEqualTo(3_000);
        assertThat(MuSigFeeRateNegotiationModel.depositEstimate(FEE_RATE_CAP)).isEqualTo(FEE_RATE_CAP);

        Ranges ranges = MuSigFeeRateNegotiationModel.takersRanges(2_500, NO_USER_MAXIMUM);

        assertThat(ranges.depositTxFeeRateRange()).isEqualTo(new Range(2_400, 4_500));
        assertThat(ranges.preparedTxFeeRateRange()).isEqualTo(new Range(2_000, 3_750));
    }

    // Inside: the maker's estimate lies in the taker's range and is taken as it is
    @Test
    void aMakerEstimateInsideTheTakersRangeIsTheAgreedRate() {
        Ranges takers = MuSigFeeRateNegotiationModel.takersRanges(2_500, NO_USER_MAXIMUM);

        MuSigFeeRateNegotiationModel.Answer answer = MuSigFeeRateNegotiationModel.makersAnswer(takers, 3_000, NO_USER_MAXIMUM);

        assertThat(answer.refusal()).isEmpty();
        assertThat(answer.rates()).contains(new Rates(3_600, 3_000));
        assertThat(MuSigFeeRateNegotiation.areRatesInRanges(answer.rates().orElseThrow(), takers)).isTrue();
    }

    // The maker's estimate is above the taker's range, but the range's upper end is still in the maker's own range
    @Test
    void aMakerEstimateNearTheTakersRangeIsClampedIntoIt() {
        Ranges takers = MuSigFeeRateNegotiationModel.takersRanges(2_500, NO_USER_MAXIMUM);

        MuSigFeeRateNegotiationModel.Answer answer = MuSigFeeRateNegotiationModel.makersAnswer(takers, 4_000, NO_USER_MAXIMUM);

        // prepared: clamp(4000, 2000, 3750) = 3750 in [3200, 6000]; deposit: clamp(4800, 2400, 4500) = 4500 in [3840, 7200]
        assertThat(answer.rates()).contains(new Rates(4_500, 3_750));
    }

    // Boundary: the clamped rate equals the low end of the maker's own range
    @Test
    void aClampedRateOnTheBoundaryOfTheMakersRangeIsAccepted() {
        Ranges takers = new Ranges(new Range(1_000, 3_840), new Range(1_000, 3_200));

        MuSigFeeRateNegotiationModel.Answer answer = MuSigFeeRateNegotiationModel.makersAnswer(takers, 4_000, NO_USER_MAXIMUM);

        assertThat(answer.rates()).contains(new Rates(3_840, 3_200));
    }

    @Test
    void aClampedRateOneBelowTheMakersRangeIsRefused() {
        Ranges takers = new Ranges(new Range(1_000, 3_840), new Range(1_000, 3_199));

        MuSigFeeRateNegotiationModel.Answer answer = MuSigFeeRateNegotiationModel.makersAnswer(takers, 4_000, NO_USER_MAXIMUM);

        assertThat(answer.rates()).isEmpty();
        assertThat(answer.refusal()).contains(Refusal.NO_COMMON_RATE);
    }

    // Outside: the estimates are too far apart for any common rate
    @Test
    void estimatesTooFarApartAreRefused() {
        Ranges takers = MuSigFeeRateNegotiationModel.takersRanges(1_000, NO_USER_MAXIMUM);

        assertThat(MuSigFeeRateNegotiationModel.makersAnswer(takers, 10_000, NO_USER_MAXIMUM).refusal())
                .contains(Refusal.NO_COMMON_RATE);
        assertThat(MuSigFeeRateNegotiationModel.makersAnswer(takers, 300, NO_USER_MAXIMUM).refusal())
                .contains(Refusal.NO_COMMON_RATE);
    }

    @Test
    void theMakersUserMaximumLimitsTheAgreedRate() {
        Ranges takers = MuSigFeeRateNegotiationModel.takersRanges(2_500, NO_USER_MAXIMUM);

        assertThat(MuSigFeeRateNegotiationModel.makersAnswer(takers, 2_500, 1_500).refusal())
                .contains(Refusal.NO_COMMON_RATE);
    }

    @Test
    void aMalformedRangeOfTheTakerIsRefused() {
        Range valid = new Range(1_000, 2_000);
        for (Range malformed : new Range[]{
                new Range(2_000, 1_000),
                new Range(FEE_RATE_FLOOR - 1, 2_000),
                new Range(1_000, FEE_RATE_CAP + 1),
                new Range(Long.MIN_VALUE, Long.MAX_VALUE)}) {
            assertThat(MuSigFeeRateNegotiationModel.makersAnswer(new Ranges(malformed, valid), 1_500, NO_USER_MAXIMUM)
                    .refusal()).as("deposit %s", malformed).contains(Refusal.MALFORMED_RANGE);
            assertThat(MuSigFeeRateNegotiationModel.makersAnswer(new Ranges(valid, malformed), 1_500, NO_USER_MAXIMUM)
                    .refusal()).as("prepared %s", malformed).contains(Refusal.MALFORMED_RANGE);
        }
        assertThat(new Range(FEE_RATE_FLOOR, FEE_RATE_CAP).isWellFormed()).isTrue();
    }

    @Test
    void theTakerRefusesRatesOutsideItsRanges() {
        Ranges takers = new Ranges(new Range(2_400, 4_500), new Range(2_000, 3_750));

        assertThat(MuSigFeeRateNegotiation.areRatesInRanges(new Rates(2_400, 3_750), takers)).isTrue();
        assertThat(MuSigFeeRateNegotiation.areRatesInRanges(new Rates(2_399, 3_000), takers)).isFalse();
        assertThat(MuSigFeeRateNegotiation.areRatesInRanges(new Rates(3_000, 3_751), takers)).isFalse();
    }
}

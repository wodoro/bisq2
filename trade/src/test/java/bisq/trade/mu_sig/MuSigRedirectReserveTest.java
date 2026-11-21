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

import org.junit.jupiter.api.Test;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

// BT-55: the Java copy of bisq-musig protocol/src/fees.rs reserve_amount, with its vectors and the rounding
class MuSigRedirectReserveTest {
    // bisq-musig fees.rs: 24,725 sat for n = 5 and 56,975 sat for n = 20 at a prepared rate of 2,500 sat/kwu
    @Test
    void theReserveMatchesTheVectorsOfMusigd() {
        assertThat(MuSigRedirectReserve.amount(2_500, 5)).isEqualTo(24_725);
        assertThat(MuSigRedirectReserve.amount(2_500, 20)).isEqualTo(56_975);
    }

    // T = min(cap, max(12,500, 4 x prepared)), as the table of fees.rs
    @Test
    void theReserveRateIsFourTimesThePreparedRateBetweenItsMinimumAndTheCap() {
        assertThat(MuSigRedirectReserve.reserveFeeRate(0)).isEqualTo(12_500);
        assertThat(MuSigRedirectReserve.reserveFeeRate(250)).isEqualTo(12_500);
        assertThat(MuSigRedirectReserve.reserveFeeRate(3_125)).isEqualTo(12_500);
        assertThat(MuSigRedirectReserve.reserveFeeRate(3_126)).isEqualTo(12_504);
        assertThat(MuSigRedirectReserve.reserveFeeRate(62_500)).isEqualTo(250_000);
        assertThat(MuSigRedirectReserve.reserveFeeRate(250_000)).isEqualTo(250_000);
        assertThat(MuSigRedirectReserve.reserveFeeRate(Long.MAX_VALUE)).isEqualTo(250_000);
    }

    // The two vectors of musigd are exact; a fractional fee is rounded up as rust-bitcoin FeeRate::fee_wu
    @Test
    void aFractionalReserveIsRoundedUpAndTheBoundsAreCovered() {
        // 12,504 x 1,290 / 1,000 = 16,130.16
        assertThat(MuSigRedirectReserve.amount(3_126, 1)).isEqualTo(16_131);
        // 12,500 x 1,290 / 1,000
        assertThat(MuSigRedirectReserve.amount(2_500, 1)).isEqualTo(16_125);
        assertThat(MuSigRedirectReserve.minimumAmount(1)).isEqualTo(16_125);
        // The cap on the largest Redirect Tx: 250,000 x (444 + 172 x 229 + 674) / 1,000
        assertThat(MuSigRedirectReserve.amount(250_000, 229)).isEqualTo(10_126_500);
        assertThat(MuSigRedirectReserve.minimumAmount(229)).isEqualTo(506_325);
    }

    // Rows of the table of fees.rs (the_reserve_over_every_bound_and_rates_on_both_sides_of_its_minimum and
    // the_reserve_covers_a_child_of_the_largest_redirect_at_the_reserve_rate), above the minimum rate and at the cap
    @Test
    void theReserveMatchesTheTableOfMusigdAboveItsMinimumRate() {
        assertThat(MuSigRedirectReserve.reserveFeeRate(5_000)).isEqualTo(20_000);
        // 20,000 x (444 + 172 x 5 + 674) / 1,000
        assertThat(MuSigRedirectReserve.amount(5_000, 5)).isEqualTo(39_560);
        // 250,000 x (444 + 172 x 20 + 674) / 1,000
        assertThat(MuSigRedirectReserve.amount(62_500, 20)).isEqualTo(1_139_500);
        // 12,500 x (444 + 172 x 229 + 674) / 1,000 = 506,325: below 3,125 sat/kwu the rate is the minimum
        assertThat(MuSigRedirectReserve.amount(3_125, 229)).isEqualTo(506_325);
        assertThat(MuSigRedirectReserve.amount(250, 1)).isEqualTo(16_125);
    }

    // The take offer review counts the reserve at the minimum rate for the bound of the newest usable snapshot, the
    // one which the take fixes. Without one the take fails anyway, and the bound is 1
    @Test
    void theMinimumReserveOfANewTakeUsesTheReceiverBoundOfTheNewestUsableSnapshot() {
        int bound = DelayedPayoutTxReceiverService.redirectReceiverBound(MuSigTestTrades.SNAPSHOT.getReceivers());

        assertThat(MuSigTradeService.minimumRedirectReserveOfANewTake(Optional.of(MuSigTestTrades.SNAPSHOT)))
                .isEqualTo(MuSigRedirectReserve.minimumAmount(bound));
        assertThat(MuSigTradeService.minimumRedirectReserveOfANewTake(Optional.empty())).isEqualTo(16_125);
    }

    @Test
    void aBoundOutsideOneTo229IsRefused() {
        assertThatThrownBy(() -> MuSigRedirectReserve.amount(2_500, 0)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> MuSigRedirectReserve.amount(2_500, 230)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> MuSigRedirectReserve.amount(-1, 5)).isInstanceOf(IllegalArgumentException.class);
    }
}

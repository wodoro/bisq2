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

package bisq.offer.mu_sig;

import bisq.offer.options.CollateralOption;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.math.BigInteger;
import java.util.List;
import java.util.Random;

import static bisq.offer.mu_sig.MuSigSecurityDeposits.MIN_DEPOSIT_SATS;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

// INV-0008-01
class MuSigSecurityDepositsTest {
    private static final long MAX_SATS = 2_100_000_000_000_000L;

    @Test
    void depositMatchesExactFormulaForRandomAmountsAndEveryAllowedFraction() {
        Random random = new Random(8_001);
        for (int i = 0; i < 20_000; i++) {
            long amount = 1 + Math.floorMod(random.nextLong(), MAX_SATS);
            int bps = 2_500 + random.nextInt(2_501);
            assertThat(MuSigSecurityDeposits.computeDeposit(amount, bps))
                    .as("amount=%s bps=%s", amount, bps)
                    .isEqualTo(reference(amount, bps));
        }
    }

    @Test
    void depositAtTheBitcoinSupplyDoesNotOverflow() {
        assertThat(MuSigSecurityDeposits.computeDeposit(MAX_SATS, 5_000)).isEqualTo(MAX_SATS / 2);
        assertThat(MuSigSecurityDeposits.computeDeposit(MAX_SATS, 2_500)).isEqualTo(MAX_SATS / 4);
    }

    @ParameterizedTest
    @CsvSource({
            // floor crossover at 25%: 200,000 sat gives exactly the floor
            "200000, 2500, 50000",
            "199998, 2500, 50000",
            "200002, 2500, 50001",
            "200006, 2500, 50002",
            // exact halves round up
            "1000002, 2500, 250001",
            "1000006, 2500, 250002",
            // tiny trades get the floor, also above the trade amount
            "1, 2500, 50000",
            "1230000, 2500, 307500",
            "1230000, 5000, 615000",
    })
    void boundaryCases(long amount, int bps, long expected) {
        assertThat(MuSigSecurityDeposits.computeDeposit(amount, bps)).isEqualTo(expected);
    }

    @ParameterizedTest
    @CsvSource({"0.25, 2500", "0.5, 5000", "0.2501, 2501", "0.3333, 3333", "0, 0", "1, 10000"})
    void wholeBasisPointFractionsConvert(double fraction, int expected) {
        assertThat(MuSigSecurityDeposits.toBasisPoints(fraction)).isEqualTo(expected);
        assertThat(MuSigSecurityDeposits.isWholeNumberOfBasisPoints(fraction)).isTrue();
    }

    @ParameterizedTest
    @CsvSource({"0.25005", "0.123456", "0.00001"})
    void fractionsBetweenBasisPointsAreRejected(double fraction) {
        assertThat(MuSigSecurityDeposits.isWholeNumberOfBasisPoints(fraction)).isFalse();
        assertThatThrownBy(() -> MuSigSecurityDeposits.toBasisPoints(fraction))
                .isInstanceOf(IllegalArgumentException.class);
    }

    // The predicate accepts exactly what toBasisPoints accepts, so a guarded caller cannot throw.
    @ParameterizedTest
    @CsvSource({"-0.25", "1.5", "2", "NaN", "Infinity"})
    void fractionsOutsideZeroToOneAreRejected(double fraction) {
        assertThat(MuSigSecurityDeposits.isWholeNumberOfBasisPoints(fraction)).isFalse();
        assertThatThrownBy(() -> MuSigSecurityDeposits.toBasisPoints(fraction))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void nonPositiveAmountIsRejected() {
        assertThatThrownBy(() -> MuSigSecurityDeposits.computeDeposit(0, 2_500))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> MuSigSecurityDeposits.computeDeposit(-1, 2_500))
                .isInstanceOf(IllegalArgumentException.class);
    }

    // The policy refuses different fractions in every phase, but the rule itself keeps each side's own one.
    @Test
    void eachTraderGetsTheDepositOfTheirOwnFraction() {
        MuSigOffer offer = mock(MuSigOffer.class);
        when(offer.getOfferOptions()).thenReturn(List.of(new CollateralOption(0.25, 0.30)));

        MuSigSecurityDeposits deposits = MuSigSecurityDeposits.compute(offer, 1_000_000);

        assertThat(deposits.getBuyerSecurityDeposit()).isEqualTo(250_000);
        assertThat(deposits.getSellerSecurityDeposit()).isEqualTo(300_000);
    }

    private static long reference(long amount, int bps) {
        long deposit = BigInteger.valueOf(amount)
                .multiply(BigInteger.valueOf(bps))
                .add(BigInteger.valueOf(5_000))
                .divide(BigInteger.valueOf(10_000))
                .longValueExact();
        return Math.max(deposit, MIN_DEPOSIT_SATS);
    }
}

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

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.math.BigInteger;
import java.util.Random;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

// INV-0007-08 (fee part): integers only, deterministic, zero rates give no fee.
class MuSigTradeFeeTest {
    @Test
    void currentScheduleChargesNoFee() {
        MuSigTradeFee fee = MuSigTradeFee.compute(1_230_000, true, MuSigTradeFee.SCHEDULE);
        assertThat(fee.getTotalFee()).isZero();
    }

    @ParameterizedTest
    @CsvSource({
            // amount, maker bps, taker bps, min fee, cap bps, maker is buyer, buyer fee, seller fee
            "1230000, 15, 115, 546, 200, true, 1845, 14145",
            "1230000, 15, 115, 546, 200, false, 14145, 1845",
            "100000, 15, 115, 546, 200, true, 546, 1150",
            "100000, 0, 115, 546, 200, true, 0, 1150",
            "2100000000000000, 15, 115, 546, 200, true, 3150000000000, 24150000000000",
            "10001, 5000, 0, 546, 10000, true, 5001, 0"
    })
    void feesFollowTheScheduleAndTheDirection(long amount, int makerBps, int takerBps, long minFee, int capBps,
                                              boolean isMakerBuyer, long buyerFee, long sellerFee) {
        MuSigTradeFee fee = MuSigTradeFee.compute(amount, isMakerBuyer,
                new MuSigTradeFee.Schedule(makerBps, takerBps, minFee, capBps));
        assertThat(fee.getBuyerFee()).isEqualTo(buyerFee);
        assertThat(fee.getSellerFee()).isEqualTo(sellerFee);
        assertThat(fee.getTotalFee()).isEqualTo(buyerFee + sellerFee);
        assertThat(fee.getFee(true)).isEqualTo(isMakerBuyer ? buyerFee : sellerFee);
        assertThat(fee.getFee(false)).isEqualTo(isMakerBuyer ? sellerFee : buyerFee);
    }

    // The offer direction is the maker's Bitcoin side direction on every market, so a BUY maker is
    // the buyer and pays the maker fee as the buyer fee.
    @ParameterizedTest
    @CsvSource({"BUY, 1845, 14145", "SELL, 14145, 1845"})
    void offerDirectionDecidesWhoPaysTheMakerFee(bisq.offer.Direction direction, long buyerFee, long sellerFee) {
        MuSigOffer offer = org.mockito.Mockito.mock(MuSigOffer.class);
        org.mockito.Mockito.when(offer.getDirection()).thenReturn(direction);
        MuSigTradeFee fee = MuSigTradeFee.compute(offer, 1_230_000, new MuSigTradeFee.Schedule(15, 115, 546, 200));
        assertThat(fee.getFee(true)).isEqualTo(1845);
        assertThat(fee.getFee(false)).isEqualTo(14145);
        assertThat(fee.getBuyerFee()).isEqualTo(buyerFee);
        assertThat(fee.getSellerFee()).isEqualTo(sellerFee);
    }

    @Test
    void nonZeroFeesAreAtLeastTheDustLimitAndMatchExactArithmetic() {
        Random random = new Random(3);
        for (int i = 0; i < 10_000; i++) {
            long amount = 1 + (long) (random.nextDouble() * 2_100_000_000_000_000L);
            int makerBps = random.nextInt(200);
            int takerBps = random.nextInt(200);
            MuSigTradeFee fee = MuSigTradeFee.compute(amount, random.nextBoolean(),
                    new MuSigTradeFee.Schedule(makerBps, takerBps, 546, 10_000));
            assertThat(fee.getMakerFee()).isEqualTo(reference(amount, makerBps));
            assertThat(fee.getTakerFee()).isEqualTo(reference(amount, takerBps));
            if (fee.getTotalFee() > 0) {
                assertThat(fee.getTotalFee()).isGreaterThanOrEqualTo(MuSigTradeFee.MIN_FEE_OUTPUT_SATS);
            }
        }
    }

    @Test
    void feesAboveTheCapAreRefused() {
        MuSigTradeFee.Schedule schedule = new MuSigTradeFee.Schedule(15, 115, 546, 200);
        // 546 + 546 floors on 50,000 sat exceed 2% (1,000 sat).
        assertThatThrownBy(() -> MuSigTradeFee.compute(50_000, true, schedule))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(MuSigTradeFee.compute(100_000, true, schedule).getTotalFee()).isEqualTo(1_696);
    }

    @Test
    void scheduleRejectsAFloorBelowTheDustLimit() {
        assertThatThrownBy(() -> new MuSigTradeFee.Schedule(15, 115, 545, 200))
                .isInstanceOf(IllegalArgumentException.class);
    }

    private static long reference(long amount, int bps) {
        if (bps == 0) {
            return 0;
        }
        long rounded = BigInteger.valueOf(amount).multiply(BigInteger.valueOf(bps)).add(BigInteger.valueOf(5_000))
                .divide(BigInteger.valueOf(10_000)).longValueExact();
        return Math.max(rounded, 546);
    }
}

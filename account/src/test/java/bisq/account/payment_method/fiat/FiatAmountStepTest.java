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

package bisq.account.payment_method.fiat;

import bisq.account.payment_method.BitcoinPaymentRail;
import bisq.common.market.Market;
import bisq.common.market.MarketRepository;
import bisq.common.monetary.Fiat;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.Set;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

// Rule 1 of docs/specifications/offer/mu-sig/payment-method-amount-step.md
class FiatAmountStepTest {
    private static final long STEP = 100_000;

    @Test
    void theHalCashStepIsTenEuroAtPrecisionFour() {
        Fiat step = FiatAmountStep.find(FiatPaymentRail.HAL_CASH).orElseThrow();

        assertThat(step.getValue()).isEqualTo(STEP);
        assertThat(step.getCode()).isEqualTo("EUR");
        assertThat(step.getPrecision()).isEqualTo(4);
    }

    // A new entry must be a conscious change of this test and of the specification
    @Test
    void onlyHalCashHasAStep() {
        Set<FiatPaymentRail> stepped = Arrays.stream(FiatPaymentRail.values())
                .filter(rail -> FiatAmountStep.find(rail).isPresent())
                .collect(Collectors.toSet());

        assertThat(stepped).containsExactly(FiatPaymentRail.HAL_CASH);
        assertThat(FiatAmountStep.find(FiatPaymentRail.PIN_4)).isEmpty();
        assertThat(FiatAmountStep.find(BitcoinPaymentRail.MAIN_CHAIN)).isEmpty();
    }

    @Test
    void theStepAppliesOnlyInABitcoinFiatMarketOfItsCurrency() {
        Market btcEur = new Market("BTC", "EUR", "Bitcoin", "Euro");

        assertThat(FiatAmountStep.find(FiatPaymentRail.HAL_CASH, btcEur)).contains(Fiat.fromFaceValue(10, "EUR"));
        assertThat(FiatAmountStep.find(FiatPaymentRail.SEPA, btcEur)).isEmpty();
        assertThat(FiatAmountStep.find(FiatPaymentRail.HAL_CASH, MarketRepository.getUSDBitcoinMarket())).isEmpty();
        assertThat(FiatAmountStep.find(FiatPaymentRail.HAL_CASH, MarketRepository.getXmrBtcMarket())).isEmpty();
    }

    @Test
    void roundingAndMultiplesAtTheEdgesOfAStep() {
        assertThat(FiatAmountStep.roundUp(0, STEP)).isEqualTo(0);
        assertThat(FiatAmountStep.roundDown(0, STEP)).isEqualTo(0);
        assertThat(FiatAmountStep.isMultiple(0, STEP)).isTrue();

        // 9.9999 EUR
        assertThat(FiatAmountStep.roundUp(99_999, STEP)).isEqualTo(100_000);
        assertThat(FiatAmountStep.roundDown(99_999, STEP)).isEqualTo(0);
        assertThat(FiatAmountStep.roundToNearest(99_999, STEP)).isEqualTo(100_000);
        assertThat(FiatAmountStep.isMultiple(99_999, STEP)).isFalse();

        // 10 EUR
        assertThat(FiatAmountStep.roundUp(100_000, STEP)).isEqualTo(100_000);
        assertThat(FiatAmountStep.roundDown(100_000, STEP)).isEqualTo(100_000);
        assertThat(FiatAmountStep.roundToNearest(100_000, STEP)).isEqualTo(100_000);
        assertThat(FiatAmountStep.isMultiple(100_000, STEP)).isTrue();

        // 10.0001 EUR
        assertThat(FiatAmountStep.roundUp(100_001, STEP)).isEqualTo(200_000);
        assertThat(FiatAmountStep.roundDown(100_001, STEP)).isEqualTo(100_000);
        assertThat(FiatAmountStep.roundToNearest(100_001, STEP)).isEqualTo(100_000);
        assertThat(FiatAmountStep.isMultiple(100_001, STEP)).isFalse();

        // 20 EUR
        assertThat(FiatAmountStep.isMultiple(200_000, STEP)).isTrue();
    }

    @Test
    void aHalfStepRoundsUpToTheNearestMultiple() {
        // 35 EUR, 37 EUR and 34.9999 EUR
        assertThat(FiatAmountStep.roundToNearest(350_000, STEP)).isEqualTo(400_000);
        assertThat(FiatAmountStep.roundToNearest(370_000, STEP)).isEqualTo(400_000);
        assertThat(FiatAmountStep.roundToNearest(349_999, STEP)).isEqualTo(300_000);
    }

    @Test
    void largeValuesBelowTheOverflowBound() {
        long largestMultiple = Long.MAX_VALUE / STEP * STEP;

        assertThat(FiatAmountStep.roundDown(Long.MAX_VALUE, STEP)).isEqualTo(largestMultiple);
        assertThat(FiatAmountStep.roundUp(largestMultiple, STEP)).isEqualTo(largestMultiple);
        assertThat(FiatAmountStep.roundUp(largestMultiple - 1, STEP)).isEqualTo(largestMultiple);
        assertThat(FiatAmountStep.isMultiple(largestMultiple, STEP)).isTrue();
    }

    // A rounding which would wrap throws instead of returning a negative amount
    @Test
    void aRoundingUpAboveTheLargestMultipleThrows() {
        long largestMultiple = Long.MAX_VALUE / STEP * STEP;

        assertThatThrownBy(() -> FiatAmountStep.roundUp(Long.MAX_VALUE, STEP))
                .isInstanceOf(ArithmeticException.class);
        assertThatThrownBy(() -> FiatAmountStep.roundUp(largestMultiple + 1, STEP))
                .isInstanceOf(ArithmeticException.class);
        assertThatThrownBy(() -> FiatAmountStep.roundToNearest(Long.MAX_VALUE, STEP))
                .isInstanceOf(ArithmeticException.class);
    }

    @Test
    void negativeValuesAndNonPositiveStepsAreRefused() {
        assertThatThrownBy(() -> FiatAmountStep.roundUp(-1, STEP)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> FiatAmountStep.roundDown(-1, STEP)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> FiatAmountStep.isMultiple(-1, STEP)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> FiatAmountStep.isMultiple(100_000, 0)).isInstanceOf(IllegalArgumentException.class);
    }
}

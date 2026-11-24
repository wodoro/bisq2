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

import bisq.account.payment_method.PaymentRail;
import bisq.common.market.Market;
import bisq.common.monetary.Fiat;

import java.util.Map;
import java.util.Optional;

import static com.google.common.base.Preconditions.checkArgument;

/**
 * The whole fiat amount which a payment rail requires the fiat amount of a trade to be a multiple of
 * (docs/specifications/offer/mu-sig/payment-method-amount-step.md, rule 1). Values are in the smallest unit of
 * {@link Fiat}, precision 4.
 */
public final class FiatAmountStep {
    // HalCash withdrawals are made in multiples of 10 EUR. Pin4 has no stated rule (rule 12).
    private static final Map<FiatPaymentRail, Fiat> STEP_BY_RAIL = Map.of(
            FiatPaymentRail.HAL_CASH, Fiat.fromFaceValue(10, "EUR"));

    private FiatAmountStep() {
    }

    public static Optional<Fiat> find(PaymentRail paymentRail) {
        return paymentRail instanceof FiatPaymentRail fiatPaymentRail
                ? Optional.ofNullable(STEP_BY_RAIL.get(fiatPaymentRail))
                : Optional.empty();
    }

    /**
     * The step of the rail in the fiat amounts of the market. Empty outside Bitcoin-Fiat markets. Also empty for a rail
     * of another currency, which the payment method rule refuses before: its step would be another unit.
     */
    public static Optional<Fiat> find(PaymentRail paymentRail, Market market) {
        return market.isBtcFiatMarket()
                ? find(paymentRail).filter(step -> step.getCode().equals(market.getQuoteCurrencyCode()))
                : Optional.empty();
    }

    public static boolean isMultiple(long value, long step) {
        checkArguments(value, step);
        return value % step == 0;
    }

    public static long roundDown(long value, long step) {
        checkArguments(value, step);
        return value - value % step;
    }

    /**
     * @throws ArithmeticException if the next multiple does not fit a long
     */
    public static long roundUp(long value, long step) {
        checkArguments(value, step);
        long remainder = value % step;
        return remainder == 0 ? value : Math.addExact(value - remainder, step);
    }

    /**
     * Rounds to the nearest multiple, a half step up.
     *
     * @throws ArithmeticException if the next multiple does not fit a long
     */
    public static long roundToNearest(long value, long step) {
        checkArguments(value, step);
        long remainder = value % step;
        return remainder >= step - remainder ? roundUp(value, step) : value - remainder;
    }

    private static void checkArguments(long value, long step) {
        checkArgument(value >= 0, "value must not be negative but was %s", value);
        checkArgument(step > 0, "step must be positive but was %s", step);
    }
}

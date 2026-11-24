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

package bisq.offer.mu_sig.use_case.create_offer.amount;

import bisq.account.payment_method.PaymentMethod;
import bisq.account.payment_method.fiat.FiatPaymentMethod;
import bisq.account.payment_method.fiat.FiatPaymentRail;
import bisq.common.market.Market;
import bisq.common.market.MarketRepository;
import bisq.common.monetary.Coin;
import bisq.common.monetary.Fiat;
import bisq.common.monetary.PriceQuote;
import bisq.offer.amount.spec.AmountSpec;
import bisq.offer.amount.spec.BaseSideFixedAmountSpec;
import bisq.offer.amount.spec.BaseSideRangeAmountSpec;
import bisq.offer.amount.spec.QuoteSideRangeAmountSpec;
import bisq.offer.mu_sig.PaymentMethodAmountStep;
import bisq.offer.mu_sig.use_case.create_offer.amount.AmountStepViolation.Reason;
import bisq.offer.price.spec.FixPriceSpec;
import bisq.offer.price.spec.FloatPriceSpec;
import bisq.offer.price.spec.MarketPriceSpec;
import bisq.offer.price.spec.PriceSpec;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;

// Rule 10 of docs/specifications/offer/mu-sig/payment-method-amount-step.md
public class AmountStepViolationTest {
    private static final Market BTC_EUR = new Market("BTC", "EUR", "Bitcoin", "Euro");
    // 10 EUR are 20,000 sat and 9.99 EUR are 19,980 sat
    private static final PriceQuote PRICE = PriceQuote.fromFiatPrice(50_000, "EUR");

    private final PaymentMethod<?> halCash = FiatPaymentMethod.fromPaymentRail(FiatPaymentRail.HAL_CASH);
    private final PaymentMethod<?> sepa = FiatPaymentMethod.fromPaymentRail(FiatPaymentRail.SEPA);

    @Test
    void aFixedAmountIsRefusedAlsoIfItIsAMultiple() {
        Optional<AmountStepViolation> violation = find(new BaseSideFixedAmountSpec(40_000), new MarketPriceSpec(),
                Optional.of(PRICE), halCash, sepa);

        assertEquals(Optional.of(new AmountStepViolation(
                new PaymentMethodAmountStep(halCash, Fiat.fromFaceValue(10, "EUR")), Reason.FIXED_AMOUNT)), violation);
    }

    // The market price is ten times the fixed price, so at the market price the narrow range would be wide enough
    @Test
    void theRangeOfAFixedPriceOfferIsValuedAtItsFixedPrice() {
        PriceSpec fixedPrice = new FixPriceSpec(PRICE);
        Optional<PriceQuote> marketPrice = Optional.of(PriceQuote.fromFiatPrice(500_000, "EUR"));

        assertReason(Reason.RANGE_TOO_NARROW,
                find(new BaseSideRangeAmountSpec(30_000, 49_980), fixedPrice, marketPrice, halCash));
        assertEquals(Optional.empty(),
                find(new BaseSideRangeAmountSpec(30_000, 50_000), fixedPrice, marketPrice, halCash));
    }

    // With the markup the price is 62,500 EUR, where 10 EUR are 16,000 sat
    @Test
    void theRangeOfAMarketBasedOfferIsValuedAtTheMarketPriceWithItsMarkup() {
        PriceSpec floatPrice = new FloatPriceSpec(0.25);

        assertReason(Reason.RANGE_TOO_NARROW,
                find(new BaseSideRangeAmountSpec(30_000, 45_984), floatPrice, Optional.of(PRICE), halCash));
        assertEquals(Optional.empty(),
                find(new BaseSideRangeAmountSpec(30_000, 46_000), floatPrice, Optional.of(PRICE), halCash));
        assertReason(Reason.RANGE_TOO_NARROW,
                find(new BaseSideRangeAmountSpec(30_000, 46_000), new MarketPriceSpec(), Optional.of(PRICE), halCash));
        assertEquals(Optional.empty(),
                find(new BaseSideRangeAmountSpec(30_000, 50_000), new MarketPriceSpec(), Optional.of(PRICE), halCash));
    }

    @Test
    void anAmountStoredInFiatIsComparedInFiat() {
        assertReason(Reason.RANGE_TOO_NARROW,
                find(new QuoteSideRangeAmountSpec(150_000, 249_999), new MarketPriceSpec(), Optional.of(PRICE), halCash));
        assertEquals(Optional.empty(),
                find(new QuoteSideRangeAmountSpec(150_000, 250_000), new MarketPriceSpec(), Optional.of(PRICE), halCash));
    }

    @Test
    void aMarketBasedOfferWithoutAMarketPriceIsNotChecked() {
        assertEquals(Optional.empty(),
                find(new BaseSideRangeAmountSpec(30_000, 30_001), new MarketPriceSpec(), Optional.empty(), halCash));
        assertEquals(Optional.empty(),
                find(new BaseSideRangeAmountSpec(30_000, 30_001), new FloatPriceSpec(0.1), Optional.empty(), halCash));
    }

    @Test
    void aFixedPriceOfferWithoutAMarketPriceIsChecked() {
        assertReason(Reason.RANGE_TOO_NARROW,
                find(new BaseSideRangeAmountSpec(30_000, 49_980), new FixPriceSpec(PRICE), Optional.empty(), halCash));
        assertReason(Reason.FIXED_AMOUNT,
                find(new BaseSideFixedAmountSpec(40_000), new FixPriceSpec(PRICE), Optional.empty(), halCash));
    }

    @Test
    void methodsWithoutAStepAllowEveryAmount() {
        assertEquals(Optional.empty(),
                find(new BaseSideFixedAmountSpec(40_000), new MarketPriceSpec(), Optional.of(PRICE), sepa));
        assertEquals(Optional.empty(),
                find(new BaseSideRangeAmountSpec(30_000, 30_001), new MarketPriceSpec(), Optional.of(PRICE), sepa));
    }

    // The step is an amount of another currency there
    @Test
    void theStepDoesNotApplyInAnotherMarket() {
        assertEquals(Optional.empty(), AmountStepViolation.find(MarketRepository.getUSDBitcoinMarket(),
                new BaseSideFixedAmountSpec(Coin.asBtcFromValue(40_000).getValue()), new MarketPriceSpec(),
                Optional.of(PriceQuote.fromFiatPrice(50_000, "USD")), List.of(halCash)));
    }

    private static Optional<AmountStepViolation> find(AmountSpec amountSpec,
                                                      PriceSpec priceSpec,
                                                      Optional<PriceQuote> marketPriceQuote,
                                                      PaymentMethod<?>... paymentMethods) {
        return AmountStepViolation.find(BTC_EUR, amountSpec, priceSpec, marketPriceQuote, Arrays.asList(paymentMethods));
    }

    private static void assertReason(Reason expected, Optional<AmountStepViolation> violation) {
        assertEquals(Optional.of(expected), violation.map(AmountStepViolation::reason));
    }
}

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
import bisq.common.market.Market;
import bisq.common.monetary.PriceQuote;
import bisq.common.monetary.TradeAmountRange;
import bisq.offer.amount.spec.AmountSpec;
import bisq.offer.amount.spec.AmountSpecUtil;
import bisq.offer.amount.spec.RangeAmountSpec;
import bisq.offer.mu_sig.PaymentMethodAmountStep;
import bisq.offer.price.PriceUtil;
import bisq.offer.price.spec.FixPriceSpec;
import bisq.offer.price.spec.PriceSpec;

import java.util.Collection;
import java.util.Optional;

/**
 * An amount with which a new offer cannot be made as a selected payment method has an amount step (rule 10 of
 * docs/specifications/offer/mu-sig/payment-method-amount-step.md).
 */
public record AmountStepViolation(PaymentMethodAmountStep amountStep, Reason reason) {
    public enum Reason {
        FIXED_AMOUNT,
        RANGE_TOO_NARROW
    }

    /**
     * Compares the stored amounts at the price of the offer, not the typed ones: the fiat value of a range which was
     * typed one step wide can be below one step once its ends are whole satoshis, and it can then hold no multiple.
     */
    public static Optional<AmountStepViolation> find(Market market,
                                                     AmountSpec amountSpec,
                                                     PriceSpec priceSpec,
                                                     Optional<PriceQuote> marketPriceQuote,
                                                     Collection<? extends PaymentMethod<?>> paymentMethods) {
        Optional<PriceQuote> resolvedPriceQuote = priceSpec instanceof FixPriceSpec fixPriceSpec
                ? Optional.of(fixPriceSpec.getPriceQuote())
                : marketPriceQuote.map(quote -> PriceUtil.resolvePriceQuote(priceSpec, quote));
        return resolvedPriceQuote.flatMap(priceQuote -> paymentMethods.stream()
                .flatMap(paymentMethod -> PaymentMethodAmountStep.find(paymentMethod, market).stream())
                .flatMap(amountStep -> findReason(amountSpec, priceQuote, amountStep)
                        .map(reason -> new AmountStepViolation(amountStep, reason)).stream())
                .findFirst());
    }

    private static Optional<Reason> findReason(AmountSpec amountSpec,
                                               PriceQuote priceQuote,
                                               PaymentMethodAmountStep amountStep) {
        if (!(amountSpec instanceof RangeAmountSpec rangeAmountSpec)) {
            return Optional.of(Reason.FIXED_AMOUNT);
        }
        TradeAmountRange range = AmountSpecUtil.toTradeAmountRange(rangeAmountSpec, priceQuote);
        long width = Math.subtractExact(range.getMax().getQuoteSideAmount().getValue(),
                range.getMin().getQuoteSideAmount().getValue());
        return width < amountStep.step().getValue() ? Optional.of(Reason.RANGE_TOO_NARROW) : Optional.empty();
    }
}

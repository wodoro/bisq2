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

package bisq.offer.mu_sig.use_case.take_offer;

import bisq.offer.mu_sig.PaymentMethodAmountStep;
import lombok.Getter;

import java.util.Optional;

/**
 * Thrown when an offer fails the take-offer trust-boundary validation
 * (take-offer.md, "Offer as root input").
 */
@Getter
public class TakeOfferValidationException extends RuntimeException {
    public enum Reason {
        OWN_OFFER,
        PROTOCOL_TYPE_NOT_SUPPORTED,
        NO_MARKET_PRICE,
        FLOAT_PRICE_OUT_OF_BOUNDS,
        FIXED_PRICE_MARKET_MISMATCH,
        INVALID_OFFER,
        INVALID_PAYMENT_METHOD_SPECS,
        INVALID_OFFER_OPTIONS,
        MARKET_NOT_SUPPORTED,
        SECURITY_DEPOSIT_NOT_SUPPORTED,
        AMOUNT_OUTSIDE_LIMITS,
        // The amount steps of the payment methods exclude the amount (payment-method-amount-step.md, rules 6 and 9)
        NO_MULTIPLE_OF_AMOUNT_STEP,
        // The amount steps exclude some payment methods and the amount limits exclude the others
        NO_PAYMENT_METHOD_FOR_AMOUNT,
        // The fixed price is outside the price bound of the current market price (take-offer.md, "Price")
        FIXED_PRICE_OUT_OF_BOUNDS,
        PAYMENT_METHOD_NOT_SUPPORTED,
        // The price of the offer market is usable, but the BTC/USD price which converts the USD-defined amount limits is
        // missing or too old, so the amount limits cannot be checked (take-offer.md, "Price")
        NO_BTC_USD_MARKET_PRICE
    }

    private final Reason reason;
    // Only with NO_MULTIPLE_OF_AMOUNT_STEP
    private final Optional<PaymentMethodAmountStep> amountStep;

    public TakeOfferValidationException(Reason reason, String message) {
        this(reason, Optional.empty(), message);
    }

    public TakeOfferValidationException(Reason reason, Optional<PaymentMethodAmountStep> amountStep, String message) {
        super(message);
        this.reason = reason;
        this.amountStep = amountStep;
    }
}

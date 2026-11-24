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

import bisq.account.payment_method.PaymentMethod;
import bisq.account.payment_method.fiat.FiatAmountStep;
import bisq.common.market.Market;
import bisq.common.monetary.Fiat;

import java.util.Optional;

/**
 * A payment method with the amount step which applies to it in a market
 * (docs/specifications/offer/mu-sig/payment-method-amount-step.md).
 */
public record PaymentMethodAmountStep(PaymentMethod<?> paymentMethod, Fiat step) {
    public static Optional<PaymentMethodAmountStep> find(PaymentMethod<?> paymentMethod, Market market) {
        return FiatAmountStep.find(paymentMethod.getPaymentRail(), market)
                .map(step -> new PaymentMethodAmountStep(paymentMethod, step));
    }
}

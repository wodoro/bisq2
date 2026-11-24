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

package bisq.desktop.main.content.mu_sig.offer.draft.take_offer;

import bisq.desktop.main.content.mu_sig.offer.MuSigOfferPolicyTexts;
import bisq.desktop.main.content.mu_sig.offer.MuSigOfferUtil;
import bisq.desktop.main.content.mu_sig.offer.draft.MuSigAmountStepFormatter;
import bisq.i18n.Res;
import bisq.offer.mu_sig.MuSigOfferPolicy.Rejection;
import bisq.offer.mu_sig.PaymentMethodAmountStep;
import bisq.offer.mu_sig.use_case.take_offer.TakeOfferValidationException.Reason;

import java.util.Optional;

/**
 * The texts of the take offer wizard for the reasons why an offer cannot be taken, shared by the wizard and its review
 * step.
 */
public final class MuSigTakeOfferWarnings {
    private MuSigTakeOfferWarnings() {
    }

    /**
     * @param amountStep The payment method and the amount step of the reason NO_MULTIPLE_OF_AMOUNT_STEP
     */
    public static String validationWarning(Reason reason, Optional<PaymentMethodAmountStep> amountStep) {
        return switch (reason) {
            case OWN_OFFER -> Res.get("muSig.takeOffer.validation.ownOffer");
            case NO_MARKET_PRICE -> Res.get("muSig.takeOffer.validation.noMarketPrice");
            case NO_BTC_USD_MARKET_PRICE -> Res.get("muSig.takeOffer.validation.noBtcUsdMarketPrice");
            case AMOUNT_OUTSIDE_LIMITS -> Res.get("muSig.takeOffer.validation.amountOutsideLimits");
            case NO_MULTIPLE_OF_AMOUNT_STEP -> amountStep.map(MuSigAmountStepFormatter::formatTakeRefusal)
                    .orElseGet(() -> Res.get("muSig.takeOffer.validation.noPaymentMethodForAmount"));
            case NO_PAYMENT_METHOD_FOR_AMOUNT -> Res.get("muSig.takeOffer.validation.noPaymentMethodForAmount");
            case FIXED_PRICE_OUT_OF_BOUNDS ->
                    MuSigOfferUtil.getPriceBoundText("muSig.takeOffer.validation.priceOutsideBounds");
            case MARKET_NOT_SUPPORTED -> MuSigOfferPolicyTexts.get(Rejection.MARKET_NOT_SUPPORTED);
            case SECURITY_DEPOSIT_NOT_SUPPORTED -> MuSigOfferPolicyTexts.get(Rejection.SECURITY_DEPOSIT_NOT_SUPPORTED);
            case PAYMENT_METHOD_NOT_SUPPORTED -> MuSigOfferPolicyTexts.get(Rejection.PAYMENT_METHOD_NOT_SUPPORTED);
            case PROTOCOL_TYPE_NOT_SUPPORTED, FLOAT_PRICE_OUT_OF_BOUNDS, FIXED_PRICE_MARKET_MISMATCH, INVALID_OFFER,
                 INVALID_PAYMENT_METHOD_SPECS, INVALID_OFFER_OPTIONS ->
                    Res.get("muSig.takeOffer.validation.invalidOffer");
        };
    }

    /**
     * The text when the use case has no hand-off. Without a block reason the cause is unknown, so the text does not
     * name the amount.
     */
    public static String handoffUnavailableWarning(Optional<Reason> blockReason,
                                                   Optional<PaymentMethodAmountStep> amountStep) {
        return blockReason.map(reason -> validationWarning(reason, amountStep))
                .orElseGet(() -> Res.get("muSig.takeOffer.validation.invalidOffer"));
    }

    // A deviation warning would invite the taker to continue with an offer which cannot be taken
    public static boolean isPriceDeviationWarningAllowed(Optional<Reason> blockReason) {
        return blockReason.filter(reason -> reason == Reason.FIXED_PRICE_OUT_OF_BOUNDS).isEmpty();
    }
}

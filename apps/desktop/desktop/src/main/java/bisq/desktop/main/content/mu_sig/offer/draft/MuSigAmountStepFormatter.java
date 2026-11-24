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

package bisq.desktop.main.content.mu_sig.offer.draft;

import bisq.common.monetary.Monetary;
import bisq.i18n.Res;
import bisq.offer.mu_sig.PaymentMethodAmountStep;
import bisq.offer.mu_sig.use_case.create_offer.amount.AmountStepViolation;
import bisq.presentation.formatters.AmountFormatter;

public final class MuSigAmountStepFormatter {
    private MuSigAmountStepFormatter() {
    }

    // A step is a whole fiat amount, shown without decimals, for example 10 EUR
    public static String format(Monetary step) {
        return AmountFormatter.formatAmount(step, 0) + " " + step.getCode();
    }

    public static String formatMakerNote(PaymentMethodAmountStep amountStep) {
        return get("muSig.offer.create.amount.amountStep.note", amountStep);
    }

    // The reason next to the amount
    public static String formatViolation(AmountStepViolation violation) {
        return switch (violation.reason()) {
            case FIXED_AMOUNT -> get("muSig.offer.create.amount.amountStep.fixedAmount", violation.amountStep());
            case RANGE_TOO_NARROW -> get("muSig.offer.create.amount.amountStep.rangeTooNarrow", violation.amountStep());
        };
    }

    // The reason with the remedies
    public static String formatViolationWarning(AmountStepViolation violation) {
        return switch (violation.reason()) {
            case FIXED_AMOUNT -> get("muSig.offer.create.amount.amountStep.fixedAmount.warning", violation.amountStep());
            case RANGE_TOO_NARROW ->
                    get("muSig.offer.create.amount.amountStep.rangeTooNarrow.warning", violation.amountStep());
        };
    }

    // The review has no amount which the maker could change
    public static String formatViolationWarningAtReview(AmountStepViolation violation) {
        return get("muSig.offer.create.review.amountStep", violation.amountStep());
    }

    public static String formatTakeRefusal(PaymentMethodAmountStep amountStep) {
        return get("muSig.takeOffer.validation.noMultipleOfAmountStep", amountStep);
    }

    private static String get(String key, PaymentMethodAmountStep amountStep) {
        return Res.get(key, amountStep.paymentMethod().getShortDisplayString(), format(amountStep.step()),
                amountStep.step().getCode());
    }
}

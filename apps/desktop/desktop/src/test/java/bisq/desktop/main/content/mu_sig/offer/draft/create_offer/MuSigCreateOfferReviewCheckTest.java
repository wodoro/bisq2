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

package bisq.desktop.main.content.mu_sig.offer.draft.create_offer;

import bisq.account.payment_method.fiat.FiatPaymentMethod;
import bisq.account.payment_method.fiat.FiatPaymentRail;
import bisq.common.monetary.Fiat;
import bisq.i18n.Res;
import bisq.offer.mu_sig.PaymentMethodAmountStep;
import bisq.offer.mu_sig.use_case.create_offer.CreateOfferUseCase;
import bisq.offer.mu_sig.use_case.create_offer.amount.AmountStepViolation;
import bisq.offer.mu_sig.use_case.create_offer.amount.AmountStepViolation.Reason;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class MuSigCreateOfferReviewCheckTest {
    private final CreateOfferUseCase createOfferUseCase = mock(CreateOfferUseCase.class);

    @BeforeAll
    static void setUp() {
        Res.setAndApplyLanguageTag("en");
    }

    @Test
    void aDraftWithoutAPriceIsNotReviewed() {
        when(createOfferUseCase.isDraftReadyForReview()).thenReturn(false);

        assertThat(MuSigCreateOfferReviewCheck.findWarning(createOfferUseCase))
                .hasValue(Res.get("muSig.offer.create.validation.noMarketPrice"));
    }

    // Rule 10 of payment-method-amount-step.md: the warning names the method, the step and how to go on
    @Test
    void aDraftWhoseAmountDoesNotFitTheStepIsNotReviewed() {
        when(createOfferUseCase.isDraftReadyForReview()).thenReturn(true);
        when(createOfferUseCase.findAmountStepViolation()).thenReturn(violation(Reason.FIXED_AMOUNT));
        assertThat(MuSigCreateOfferReviewCheck.findWarning(createOfferUseCase))
                .hasValue(Res.get("muSig.offer.create.amount.amountStep.fixedAmount.warning", "HalCash", "10 EUR", "EUR"))
                .get().asString().contains("wider than 10 EUR", "the EUR amount", "payment methods other than HalCash");

        when(createOfferUseCase.findAmountStepViolation()).thenReturn(violation(Reason.RANGE_TOO_NARROW));
        assertThat(MuSigCreateOfferReviewCheck.findWarning(createOfferUseCase))
                .hasValue(Res.get("muSig.offer.create.amount.amountStep.rangeTooNarrow.warning", "HalCash", "10 EUR", "EUR"));
    }

    @Test
    void aCompleteDraftIsReviewed() {
        when(createOfferUseCase.isDraftReadyForReview()).thenReturn(true);
        when(createOfferUseCase.findAmountStepViolation()).thenReturn(Optional.empty());

        assertThat(MuSigCreateOfferReviewCheck.findWarning(createOfferUseCase)).isEmpty();
    }

    private static Optional<AmountStepViolation> violation(Reason reason) {
        return Optional.of(new AmountStepViolation(new PaymentMethodAmountStep(
                FiatPaymentMethod.fromPaymentRail(FiatPaymentRail.HAL_CASH), Fiat.fromFaceValue(10, "EUR")), reason));
    }
}

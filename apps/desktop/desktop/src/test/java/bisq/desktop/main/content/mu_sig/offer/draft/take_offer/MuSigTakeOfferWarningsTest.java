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

import bisq.account.payment_method.fiat.FiatPaymentMethod;
import bisq.account.payment_method.fiat.FiatPaymentRail;
import bisq.common.monetary.Fiat;
import bisq.desktop.main.content.mu_sig.offer.MuSigOfferPolicyTexts;
import bisq.i18n.Res;
import bisq.offer.mu_sig.MuSigOfferPolicy.Rejection;
import bisq.offer.mu_sig.PaymentMethodAmountStep;
import bisq.offer.mu_sig.use_case.take_offer.TakeOfferValidationException.Reason;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MuSigTakeOfferWarningsTest {
    @BeforeAll
    static void loadEnglishBundles() {
        Res.setAndApplyLanguageTag("en");
    }

    @Test
    void everyReasonHasAResolvedWarning() {
        for (Reason reason : Reason.values()) {
            String warning = MuSigTakeOfferWarnings.validationWarning(reason, Optional.empty());
            assertFalse(warning.isBlank(), reason.name());
            assertFalse(warning.startsWith("MISSING") || warning.startsWith("["), reason + ": " + warning);
        }
    }

    // Res.get(key) returns a value as written; only a value read with arguments needs '' for an apostrophe
    @Test
    void noWarningShowsADoubledApostrophe() {
        for (Reason reason : Reason.values()) {
            String warning = MuSigTakeOfferWarnings.validationWarning(reason, Optional.empty());
            assertFalse(warning.contains("''"), reason + ": " + warning);
        }
    }

    // The taker learns the cause and the bound, not a generic invalid offer text
    @Test
    void aFixedPriceOutsideTheBoundNamesTheBound() {
        String warning = MuSigTakeOfferWarnings.validationWarning(Reason.FIXED_PRICE_OUT_OF_BOUNDS, Optional.empty());

        assertNotEquals(Res.get("muSig.takeOffer.validation.invalidOffer"), warning);
        assertTrue(warning.contains("10%"), warning);
        assertTrue(warning.contains("50%"), warning);
    }

    @Test
    void anUnavailableHandoffExplainsItsBlockReason() {
        assertEquals(MuSigTakeOfferWarnings.validationWarning(Reason.FIXED_PRICE_OUT_OF_BOUNDS, Optional.empty()),
                MuSigTakeOfferWarnings.handoffUnavailableWarning(Optional.of(Reason.FIXED_PRICE_OUT_OF_BOUNDS), Optional.empty()));
        assertEquals(Res.get("muSig.takeOffer.validation.noMarketPrice"),
                MuSigTakeOfferWarnings.handoffUnavailableWarning(Optional.of(Reason.NO_MARKET_PRICE), Optional.empty()));
        assertEquals(Res.get("muSig.takeOffer.validation.amountOutsideLimits"),
                MuSigTakeOfferWarnings.handoffUnavailableWarning(Optional.of(Reason.AMOUNT_OUTSIDE_LIMITS), Optional.empty()));
    }

    // The header and the review show a current price of the offer market, so the text must not say that this market
    // has no current price
    @Test
    void anOldBtcUsdPriceOfTheAmountLimitsHasItsOwnText() {
        String warning = MuSigTakeOfferWarnings.validationWarning(Reason.NO_BTC_USD_MARKET_PRICE, Optional.empty());

        assertEquals(Res.get("muSig.takeOffer.validation.noBtcUsdMarketPrice"), warning);
        assertNotEquals(Res.get("muSig.takeOffer.validation.noMarketPrice"), warning);
        assertTrue(warning.contains("BTC/USD"), warning);
        assertEquals(warning, MuSigTakeOfferWarnings.handoffUnavailableWarning(Optional.of(Reason.NO_BTC_USD_MARKET_PRICE), Optional.empty()));
    }

    // The text of the limits is false for an amount which the step of its payment method excludes
    @Test
    void aRefusalByTheAmountStepNamesThePaymentMethodAndTheStep() {
        Optional<PaymentMethodAmountStep> halCash = Optional.of(new PaymentMethodAmountStep(
                FiatPaymentMethod.fromPaymentRail(FiatPaymentRail.HAL_CASH), Fiat.fromFaceValue(10, "EUR")));
        String warning = MuSigTakeOfferWarnings.validationWarning(Reason.NO_MULTIPLE_OF_AMOUNT_STEP, halCash);

        assertEquals(Res.get("muSig.takeOffer.validation.noMultipleOfAmountStep", "HalCash", "10 EUR"), warning);
        assertTrue(warning.contains("HalCash") && warning.contains("10 EUR"), warning);
        assertEquals(warning,
                MuSigTakeOfferWarnings.handoffUnavailableWarning(Optional.of(Reason.NO_MULTIPLE_OF_AMOUNT_STEP), halCash));
        assertEquals(Res.get("muSig.takeOffer.validation.noPaymentMethodForAmount"),
                MuSigTakeOfferWarnings.validationWarning(Reason.NO_PAYMENT_METHOD_FOR_AMOUNT, Optional.empty()));
    }

    // Without a known reason the text must not send the taker to the amount, which may be fine
    @Test
    void anUnavailableHandoffWithoutReasonIsNotReportedAsAnAmountProblem() {
        String warning = MuSigTakeOfferWarnings.handoffUnavailableWarning(Optional.empty(), Optional.empty());

        assertEquals(Res.get("muSig.takeOffer.validation.invalidOffer"), warning);
        assertNotEquals(Res.get("muSig.takeOffer.validation.amountOutsideLimits"), warning);
    }

    @Test
    void thePolicyReasonsShowThePolicyTextOfTheCreateFlow() {
        assertEquals(MuSigOfferPolicyTexts.get(Rejection.PAYMENT_METHOD_NOT_SUPPORTED),
                MuSigTakeOfferWarnings.validationWarning(Reason.PAYMENT_METHOD_NOT_SUPPORTED, Optional.empty()));
        assertEquals(MuSigOfferPolicyTexts.get(Rejection.MARKET_NOT_SUPPORTED),
                MuSigTakeOfferWarnings.validationWarning(Reason.MARKET_NOT_SUPPORTED, Optional.empty()));
        assertEquals(MuSigOfferPolicyTexts.get(Rejection.SECURITY_DEPOSIT_NOT_SUPPORTED),
                MuSigTakeOfferWarnings.validationWarning(Reason.SECURITY_DEPOSIT_NOT_SUPPORTED, Optional.empty()));
    }

    // A deviation warning would invite the taker to continue an offer which cannot be taken
    @Test
    void thePriceDeviationWarningIsSuppressedOnlyWhileThePriceIsOutsideTheBound() {
        assertFalse(MuSigTakeOfferWarnings.isPriceDeviationWarningAllowed(Optional.of(Reason.FIXED_PRICE_OUT_OF_BOUNDS)));
        assertTrue(MuSigTakeOfferWarnings.isPriceDeviationWarningAllowed(Optional.empty()));
        assertTrue(MuSigTakeOfferWarnings.isPriceDeviationWarningAllowed(Optional.of(Reason.AMOUNT_OUTSIDE_LIMITS)));
    }
}

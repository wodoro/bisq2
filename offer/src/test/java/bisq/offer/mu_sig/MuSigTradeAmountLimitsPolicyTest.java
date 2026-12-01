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

import bisq.account.payment_method.BitcoinPaymentRail;
import bisq.account.payment_method.fiat.FiatPaymentMethodChargebackRisk;
import bisq.account.payment_method.fiat.FiatPaymentRail;
import bisq.common.monetary.Fiat;
import bisq.common.mu_sig.MuSigReleasePhase;
import bisq.offer.mu_sig.use_case.create_offer.amount.limits.AbsoluteAmountLimitsProvider;
import bisq.offer.mu_sig.use_case.create_offer.amount.limits.PaymentMethodBasedAmountLimitsProvider;
import bisq.offer.mu_sig.use_case.create_offer.amount.limits.UserSpecificAmountLimitsProvider;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class MuSigTradeAmountLimitsPolicyTest {
    @Test
    void railDependentLimitsFollowTheChargebackRiskTiers() {
        assertThat(MuSigTradeAmountLimitsPolicy.getMaxTradeLimitInUsd(FiatPaymentRail.ADVANCED_CASH, MuSigReleasePhase.GA))
                .isEqualTo(Fiat.fromFaceValue(10000, "USD"));
        assertThat(MuSigTradeAmountLimitsPolicy.getMaxTradeLimitInUsd(FiatPaymentRail.ALI_PAY, MuSigReleasePhase.GA))
                .isEqualTo(Fiat.fromFaceValue(8000, "USD"));
        assertThat(MuSigTradeAmountLimitsPolicy.getMaxTradeLimitInUsd(FiatPaymentRail.MONEY_GRAM, MuSigReleasePhase.GA))
                .isEqualTo(Fiat.fromFaceValue(6500, "USD"));
        assertThat(MuSigTradeAmountLimitsPolicy.getMaxTradeLimitInUsd(FiatPaymentRail.WISE, MuSigReleasePhase.GA))
                .isEqualTo(Fiat.fromFaceValue(5000, "USD"));
    }

    @Test
    void nonFiatRailsGetTheProtocolLimit() {
        assertThat(MuSigTradeAmountLimitsPolicy.getMaxTradeLimitInUsd(BitcoinPaymentRail.MAIN_CHAIN, MuSigReleasePhase.GA))
                .isEqualTo(MuSigTradeAmountLimitsPolicy.GA_MAX_USD_TRADE_AMOUNT);
    }

    // The new-user tier is the only user tier: the trade limits pages must keep saying that the account age tiers and
    // the trade rate limit they describe are not active. Change this test together with the flag once #4164 lands.
    @Test
    void accountAgeTiersAreNotActiveWhileTheNewUserTierIsTheOnlyUserTier() {
        assertThat(MuSigTradeAmountLimitsPolicy.ACCOUNT_AGE_TIERS_ACTIVE).isFalse();
        assertThat(MuSigTradeAmountLimitsPolicy.getNewUserLimitInUsd(FiatPaymentRail.SEPA))
                .isEqualTo(Fiat.fromFaceValue(500, "USD"));
    }

    // The limit which the create and the take flow apply takes no account, so no account age can raise it above the
    // new-user tier. An account age tier changes this method, and then this test and the flag together (#4164).
    @ParameterizedTest
    @EnumSource(FiatPaymentRail.class)
    void theAppliedUserSpecificLimitIsTheNewUserTierWhileAccountAgeTiersAreNotActive(FiatPaymentRail rail) {
        assertThat(MuSigTradeAmountLimitsPolicy.ACCOUNT_AGE_TIERS_ACTIVE).isFalse();
        assertThat(UserSpecificAmountLimitsProvider.getUserSpecificLimitInUsd(List.of(rail)))
                .isEqualTo(MuSigTradeAmountLimitsPolicy.getNewUserLimitInUsd(rail));
    }

    // INV-0008-07: the phase sets the cap; DEV keeps the GA value for testing.
    @Test
    void phaseMaximumIsOneThousandUsdInBetaAndTenThousandOtherwise() {
        assertThat(MuSigTradeAmountLimitsPolicy.getMaxUsdTradeAmount(MuSigReleasePhase.BETA))
                .isEqualTo(Fiat.fromFaceValue(1000, "USD"));
        assertThat(MuSigTradeAmountLimitsPolicy.getMaxUsdTradeAmount(MuSigReleasePhase.GA))
                .isEqualTo(Fiat.fromFaceValue(10000, "USD"));
        assertThat(MuSigTradeAmountLimitsPolicy.getMaxUsdTradeAmount(MuSigReleasePhase.DEV))
                .isEqualTo(Fiat.fromFaceValue(10000, "USD"));
        assertThat(MuSigTradeAmountLimitsPolicy.getMaxUsdTradeAmount())
                .isEqualTo(MuSigTradeAmountLimitsPolicy.getMaxUsdTradeAmount(MuSigReleasePhase.current()));
    }

    @Test
    void betaRailCapIsThePhaseCapTimesTheRailFactor() {
        // SEPA and Zelle carry the MODERATE factor 0.5: 500 USD in BETA (bisq-musig ADR-0008 D1).
        assertThat(MuSigTradeAmountLimitsPolicy.getMaxTradeLimitInUsd(FiatPaymentRail.SEPA, MuSigReleasePhase.BETA))
                .isEqualTo(Fiat.fromFaceValue(500, "USD"));
        assertThat(MuSigTradeAmountLimitsPolicy.getMaxTradeLimitInUsd(FiatPaymentRail.ZELLE, MuSigReleasePhase.BETA))
                .isEqualTo(Fiat.fromFaceValue(500, "USD"));
        assertThat(MuSigTradeAmountLimitsPolicy.getMaxTradeLimitInUsd(FiatPaymentRail.ADVANCED_CASH, MuSigReleasePhase.BETA))
                .isEqualTo(Fiat.fromFaceValue(1000, "USD"));
    }

    // INV-0008-07: create flow, take flow and maker validator read the same maximum. Tests run
    // outside dev mode, so the providers apply the release phase.
    @ParameterizedTest
    @EnumSource(FiatPaymentRail.class)
    void createAndTakeProvidersReturnThePolicyMaximum(FiatPaymentRail rail) {
        assertThat(PaymentMethodBasedAmountLimitsProvider.evaluateLimitInUsd(rail))
                .isEqualTo(MuSigTradeAmountLimitsPolicy.getMaxTradeLimitInUsd(rail, MuSigReleasePhase.RELEASE));
        assertThat(AbsoluteAmountLimitsProvider.MIN_TRADE_AMOUNT_IN_USD)
                .isEqualTo(MuSigTradeAmountLimitsPolicy.MIN_USD_TRADE_AMOUNT);
    }

    // INV-0008-08: without an attested account age the limit is 10% of the GA rail cap, and it
    // never exceeds the rail cap of any phase.
    @ParameterizedTest
    @EnumSource(FiatPaymentRail.class)
    void newUserLimitIsTenPercentOfTheGaRailCap(FiatPaymentRail rail) {
        Fiat gaRailCap = MuSigTradeAmountLimitsPolicy.getMaxTradeLimitInUsd(rail, MuSigReleasePhase.GA);
        Fiat newUserLimit = MuSigTradeAmountLimitsPolicy.getNewUserLimitInUsd(rail);
        assertThat(newUserLimit.getValue()).isEqualTo(gaRailCap.getValue() / 10);
        for (MuSigReleasePhase phase : MuSigReleasePhase.values()) {
            assertThat(newUserLimit.getValue())
                    .isLessThanOrEqualTo(MuSigTradeAmountLimitsPolicy.getMaxTradeLimitInUsd(rail, phase).getValue());
        }
        // In BETA the phase cap equals the new-user tier on every rail (ADR-0008 D4).
        assertThat(newUserLimit).isEqualTo(MuSigTradeAmountLimitsPolicy.getMaxTradeLimitInUsd(rail, MuSigReleasePhase.BETA));
    }

    @Test
    void sepaNewUserLimitIsFiveHundredUsd() {
        assertThat(MuSigTradeAmountLimitsPolicy.getNewUserLimitInUsd(FiatPaymentRail.SEPA))
                .isEqualTo(Fiat.fromFaceValue(500, "USD"));
    }

    // PIX is an instant transfer that a bank can still reverse (proposals#478), so it stays in the strictest rail
    // class: half of the phase cap, and never above a national bank transfer
    @Test
    void pixIsInTheStrictestRailClass() {
        assertThat(FiatPaymentRail.PIX.getChargebackRisk()).isEqualTo(FiatPaymentMethodChargebackRisk.MODERATE);
        assertThat(MuSigTradeAmountLimitsPolicy.getMaxTradeLimitInUsd(FiatPaymentRail.PIX, MuSigReleasePhase.BETA))
                .isEqualTo(Fiat.fromFaceValue(500, "USD"));
        assertThat(MuSigTradeAmountLimitsPolicy.getMaxTradeLimitInUsd(FiatPaymentRail.PIX, MuSigReleasePhase.GA))
                .isEqualTo(Fiat.fromFaceValue(5000, "USD"));
        assertThat(MuSigTradeAmountLimitsPolicy.getNewUserLimitInUsd(FiatPaymentRail.PIX))
                .isEqualTo(Fiat.fromFaceValue(500, "USD"));
        for (MuSigReleasePhase phase : MuSigReleasePhase.values()) {
            assertThat(MuSigTradeAmountLimitsPolicy.getMaxTradeLimitInUsd(FiatPaymentRail.PIX, phase).getValue())
                    .as("PIX cap in %s", phase)
                    .isLessThanOrEqualTo(MuSigTradeAmountLimitsPolicy.getMaxTradeLimitInUsd(FiatPaymentRail.NATIONAL_BANK,
                            phase).getValue());
        }
    }
}

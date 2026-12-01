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

import bisq.account.payment_method.PaymentRail;
import bisq.account.payment_method.fiat.FiatPaymentRail;
import bisq.common.monetary.Fiat;
import bisq.common.mu_sig.MuSigReleasePhase;

/**
 * The one source of the MuSig trade amount limits (bisq-musig ADR-0008 D1). The create flow, the take flow
 * and the maker's validation of a take request read the cap from here. Lives in the offer module
 * so that the offer-side consumers and the trade protocol validation share it without a cycle.
 */
public class MuSigTradeAmountLimitsPolicy {
    public static final Fiat MIN_USD_TRADE_AMOUNT = Fiat.fromFaceValue(10, "USD");
    // Needs maintainer ratification (ADR-0008 Open point 1).
    public static final Fiat BETA_MAX_USD_TRADE_AMOUNT = Fiat.fromFaceValue(1000, "USD");
    public static final Fiat GA_MAX_USD_TRADE_AMOUNT = Fiat.fromFaceValue(10000, "USD");
    // Without an attested account age the buyer gets this share of the GA rail cap (ADR-0008 D4).
    static final double NEW_USER_SHARE_OF_GA_RAIL_CAP = 0.1;
    // False while the new-user tier is the only user tier: the account age and an imported Bisq 1 signed account age
    // witness do not raise the limit and no trade rate limit applies (#4164, ADR-0008 D4). The trade limits pages
    // describe the planned design and show a note while this is false.
    public static final boolean ACCOUNT_AGE_TIERS_ACTIVE = false;

    public static Fiat getMaxUsdTradeAmount() {
        return getMaxUsdTradeAmount(MuSigReleasePhase.current());
    }

    public static Fiat getMaxUsdTradeAmount(MuSigReleasePhase phase) {
        return switch (phase) {
            case BETA -> BETA_MAX_USD_TRADE_AMOUNT;
            case DEV, GA -> GA_MAX_USD_TRADE_AMOUNT;
        };
    }

    public static Fiat getMaxTradeLimitInUsd(PaymentRail paymentRail) {
        return getMaxTradeLimitInUsd(paymentRail, MuSigReleasePhase.current());
    }

    public static Fiat getMaxTradeLimitInUsd(PaymentRail paymentRail, MuSigReleasePhase phase) {
        return applyRailFactor(paymentRail, getMaxUsdTradeAmount(phase));
    }

    /**
     * The limit of a BTC buyer without an attested account age in a BTC/fiat market: 10% of the GA
     * rail cap. Account-age tiers above it wait for the account-age concept (#4164).
     */
    public static Fiat getNewUserLimitInUsd(PaymentRail paymentRail) {
        return applyRailFactor(paymentRail, GA_MAX_USD_TRADE_AMOUNT).multiply(NEW_USER_SHARE_OF_GA_RAIL_CAP);
    }

    private static Fiat applyRailFactor(PaymentRail paymentRail, Fiat maxTradeLimitByProtocol) {
        if (paymentRail instanceof FiatPaymentRail fiatPaymentRail) {
            return switch (fiatPaymentRail.getChargebackRisk()) {
                case VERY_LOW -> maxTradeLimitByProtocol;
                case LOW -> maxTradeLimitByProtocol.multiply(0.8);
                case MEDIUM -> maxTradeLimitByProtocol.multiply(0.65);
                case MODERATE -> maxTradeLimitByProtocol.multiply(0.5);
            };
        } else {
            return maxTradeLimitByProtocol;
        }
    }
}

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

import bisq.account.payment_method.fiat.FiatPaymentMethodSpec;
import bisq.common.asset.CryptoAssetRepository;
import bisq.common.market.Market;
import bisq.common.mu_sig.MuSigReleasePhase;
import bisq.offer.options.CollateralOption;
import bisq.offer.options.OfferOptionUtil;

import java.util.Optional;

/**
 * Which MuSig offers this client creates and takes in a release phase (bisq-musig ADR-0008 D1 and D2). This
 * is acceptance policy, not a protocol rule: parsing accepts every fraction in [0, 1], so a release
 * that widens a range keeps trading with older clients on the offers both accept.
 */
public final class MuSigOfferPolicy {
    static final int MIN_DEPOSIT_BASIS_POINTS = 2_500;
    static final int MAX_DEPOSIT_BASIS_POINTS = 5_000;

    public enum Rejection {
        MARKET_NOT_SUPPORTED,
        SECURITY_DEPOSIT_NOT_SUPPORTED,
        PAYMENT_METHOD_NOT_SUPPORTED
    }

    private MuSigOfferPolicy() {
    }

    public static Optional<Rejection> findRejection(MuSigOffer offer) {
        return findRejection(offer, MuSigReleasePhase.current());
    }

    public static void validate(MuSigOffer offer) {
        MuSigReleasePhase phase = MuSigReleasePhase.current();
        findRejection(offer, phase).ifPresent(rejection -> {
            throw new MuSigOfferPolicyException(rejection, "Offer " + offer.getId() + " is not allowed in release phase "
                    + phase + ": " + rejection);
        });
    }

    public static Optional<Rejection> findRejection(MuSigOffer offer, MuSigReleasePhase phase) {
        if (!isMarketAllowed(offer.getMarket(), phase)) {
            return Optional.of(Rejection.MARKET_NOT_SUPPORTED);
        }
        if (!arePaymentMethodsAllowed(offer, phase)) {
            return Optional.of(Rejection.PAYMENT_METHOD_NOT_SUPPORTED);
        }
        Optional<CollateralOption> collateralOption = OfferOptionUtil.findCollateralOption(offer.getOfferOptions());
        if (collateralOption.isEmpty() || !isDepositAllowed(collateralOption.get(), phase)) {
            return Optional.of(Rejection.SECURITY_DEPOSIT_NOT_SUPPORTED);
        }
        return Optional.empty();
    }

    /**
     * Every phase needs Bitcoin on one leg: the deposits, the fee and the musigd amounts are sats of
     * the Bitcoin side, and a market without one would read another currency's amount as sats.
     * BETA and GA allow BTC/fiat markets only: outside them no user-specific limit applies and a
     * non-fiat rail gets the full cap. DEV allows every market with a Bitcoin leg for tests, so
     * moving RELEASE to GA opens no altcoin or stable coin market (fail closed).
     */
    public static boolean isMarketAllowed(Market market, MuSigReleasePhase phase) {
        if (!hasBitcoinLeg(market)) {
            return false;
        }
        return phase == MuSigReleasePhase.DEV || market.isBtcFiatMarket();
    }

    /**
     * BETA and GA allow fiat payment methods only on the fiat side of a BTC/fiat offer: the trade amount limits are
     * defined per fiat rail, so a non-fiat method would get the full cap. Rule 1 of offer/payment-methods.md refuses
     * the non-fiat methods of today, as their currency is their own asset; this rule also holds for a future non-fiat
     * method which lists a fiat currency. DEV allows every method for tests.
     */
    public static boolean arePaymentMethodsAllowed(MuSigOffer offer, MuSigReleasePhase phase) {
        if (phase == MuSigReleasePhase.DEV || !offer.getMarket().isBtcFiatMarket()) {
            return true;
        }
        return MuSigOffer.takerSidePaymentMethodSpecs(offer).stream()
                .allMatch(FiatPaymentMethodSpec.class::isInstance);
    }

    public static boolean hasBitcoinLeg(Market market) {
        return market.isBaseCurrencyBitcoin()
                || market.getQuoteCurrencyCode().equals(CryptoAssetRepository.BITCOIN.getCode());
    }

    /**
     * Deposits must be equal and a whole number of basis points: exactly 25% in BETA, 25% to 50%
     * otherwise. A crafted offer with a tiny deposit would remove the taker's protection.
     */
    public static boolean isDepositAllowed(CollateralOption collateralOption, MuSigReleasePhase phase) {
        double buyer = collateralOption.getBuyerSecurityDeposit();
        double seller = collateralOption.getSellerSecurityDeposit();
        if (Double.compare(buyer, seller) != 0 || !MuSigSecurityDeposits.isWholeNumberOfBasisPoints(buyer)) {
            return false;
        }
        int basisPoints = MuSigSecurityDeposits.toBasisPoints(buyer);
        return switch (phase) {
            case BETA -> basisPoints == MIN_DEPOSIT_BASIS_POINTS;
            case DEV, GA -> basisPoints >= MIN_DEPOSIT_BASIS_POINTS && basisPoints <= MAX_DEPOSIT_BASIS_POINTS;
        };
    }
}

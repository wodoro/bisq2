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

import bisq.offer.options.CollateralOption;
import bisq.offer.options.OfferOptionUtil;
import com.google.common.annotations.VisibleForTesting;
import lombok.EqualsAndHashCode;
import lombok.Getter;
import lombok.ToString;

import java.math.BigDecimal;

import static com.google.common.base.Preconditions.checkArgument;

/**
 * The one derivation of the MuSig security deposits (bisq-musig ADR-0008 D3). Setup, mediation,
 * arbitration and the UI use it, so all of them see the same sats the DepositTx locks.
 * The floor and the formula belong to the trade protocol: changing either changes the
 * DepositTx and needs a new MuSigProtocol.VERSION. The accepted fraction range does not.
 */
@Getter
@ToString
@EqualsAndHashCode
public final class MuSigSecurityDeposits {
    // Needs maintainer ratification (ADR-0008 Open point 2). Mediation and arbitration recompute the
    // deposits of a disputed trade from this value, so changing it once trades exist needs the rule set
    // to be chosen by the trade's protocol version first (contract field tradeProtocolVersion).
    public static final long MIN_DEPOSIT_SATS = 50_000;
    static final int BASIS_POINTS_PER_UNIT = 10_000;

    private final long buyerSecurityDeposit;
    private final long sellerSecurityDeposit;

    private MuSigSecurityDeposits(long buyerSecurityDeposit, long sellerSecurityDeposit) {
        this.buyerSecurityDeposit = buyerSecurityDeposit;
        this.sellerSecurityDeposit = sellerSecurityDeposit;
    }

    /**
     * @param btcSideAmount the Bitcoin side amount of the trade in sats
     * @throws IllegalArgumentException if the offer has no collateral option, if a fraction
     *                                  is not a whole number of basis points, or if the amount
     *                                  is not positive
     */
    public static MuSigSecurityDeposits compute(MuSigOffer offer, long btcSideAmount) {
        CollateralOption collateralOption = OfferOptionUtil.findCollateralOption(offer.getOfferOptions())
                .orElseThrow(() -> new IllegalArgumentException("The offer has no collateral option"));
        return new MuSigSecurityDeposits(
                computeDeposit(btcSideAmount, toBasisPoints(collateralOption.getBuyerSecurityDeposit())),
                computeDeposit(btcSideAmount, toBasisPoints(collateralOption.getSellerSecurityDeposit())));
    }

    /**
     * max((amount x bps + 5,000) div 10,000, MIN_DEPOSIT_SATS) in exact integer arithmetic.
     * The amount is split at 10,000 so that the product cannot overflow for any amount up to
     * the Bitcoin supply.
     */
    public static long computeDeposit(long btcSideAmount, int basisPoints) {
        checkArgument(btcSideAmount > 0, "The Bitcoin side amount must be positive but was %s", btcSideAmount);
        checkArgument(basisPoints >= 0 && basisPoints <= BASIS_POINTS_PER_UNIT,
                "The deposit must be between 0 and 10000 basis points but was %s", basisPoints);
        long quotient = btcSideAmount / BASIS_POINTS_PER_UNIT;
        long remainder = btcSideAmount % BASIS_POINTS_PER_UNIT;
        long deposit = quotient * basisPoints
                + (remainder * basisPoints + BASIS_POINTS_PER_UNIT / 2) / BASIS_POINTS_PER_UNIT;
        return Math.max(deposit, MIN_DEPOSIT_SATS);
    }

    /**
     * Converts a fraction from a CollateralOption to basis points. The shortest decimal form
     * of the double is used, so 0.2501 gives 2501 and not a neighbouring binary value.
     *
     * @throws IllegalArgumentException if the fraction is not a whole number of basis points
     *                                  in [0, 1]
     */
    public static int toBasisPoints(double fraction) {
        checkArgument(Double.isFinite(fraction) && fraction >= 0 && fraction <= 1,
                "The deposit fraction must be in [0, 1] but was %s", fraction);
        BigDecimal basisPoints = BigDecimal.valueOf(fraction).movePointRight(4);
        checkArgument(isWholeNumber(basisPoints),
                "The deposit fraction must be a whole number of basis points but was %s", fraction);
        return basisPoints.intValueExact();
    }

    /**
     * Whether {@link #toBasisPoints} accepts the fraction: a whole number of basis points in [0, 1].
     */
    public static boolean isWholeNumberOfBasisPoints(double fraction) {
        return Double.isFinite(fraction) && fraction >= 0 && fraction <= 1
                && isWholeNumber(BigDecimal.valueOf(fraction).movePointRight(4));
    }

    @VisibleForTesting
    static boolean isWholeNumber(BigDecimal value) {
        return value.signum() == 0 || value.stripTrailingZeros().scale() <= 0;
    }
}

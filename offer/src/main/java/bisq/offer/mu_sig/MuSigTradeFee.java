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

import lombok.EqualsAndHashCode;
import lombok.Getter;
import lombok.ToString;

import static com.google.common.base.Preconditions.checkArgument;

/**
 * The maker and taker trade fee of a MuSig trade (bisq-musig ADR-0007 D2), derived from the contract's Bitcoin
 * amount in integer arithmetic and not stored in the contract. The schedule is a trade protocol
 * constant: changing it needs a new MuSigProtocol.VERSION.
 */
@Getter
@ToString
@EqualsAndHashCode
public final class MuSigTradeFee {
    // The highest dust limit of the allowed receiver types; a non-zero fee output is at least this.
    public static final long MIN_FEE_OUTPUT_SATS = 546;
    // Needs maintainer ratification (ADR-0007 Open point 2). Zero rates mean no fee output, so no
    // fee is charged before maintainers set the values. The fee of a trade is recomputed from this value
    // when it is read, so changing it once trades exist needs the rule set to be chosen by the trade's
    // protocol version first (contract field tradeProtocolVersion).
    public static final Schedule SCHEDULE = new Schedule(0, 0, MIN_FEE_OUTPUT_SATS, 0);

    private static final int BASIS_POINTS_PER_UNIT = 10_000;

    /**
     * @param minFeeSats            the floor of each non-zero fee
     * @param maxTotalBasisPoints   the largest allowed sum of both fees as a fraction of the amount
     */
    public record Schedule(int makerBasisPoints, int takerBasisPoints, long minFeeSats, int maxTotalBasisPoints) {
        public Schedule {
            checkArgument(makerBasisPoints >= 0 && makerBasisPoints <= BASIS_POINTS_PER_UNIT, "makerBasisPoints out of range");
            checkArgument(takerBasisPoints >= 0 && takerBasisPoints <= BASIS_POINTS_PER_UNIT, "takerBasisPoints out of range");
            checkArgument(maxTotalBasisPoints >= 0 && maxTotalBasisPoints <= BASIS_POINTS_PER_UNIT, "maxTotalBasisPoints out of range");
            checkArgument(minFeeSats >= MIN_FEE_OUTPUT_SATS, "minFeeSats must be at least the fee output dust limit");
        }
    }

    private final long makerFee;
    private final long takerFee;
    private final long buyerFee;
    private final long sellerFee;

    private MuSigTradeFee(long makerFee, long takerFee, boolean isMakerBuyer) {
        this.makerFee = makerFee;
        this.takerFee = takerFee;
        this.buyerFee = isMakerBuyer ? makerFee : takerFee;
        this.sellerFee = isMakerBuyer ? takerFee : makerFee;
    }

    public long getFee(boolean isMaker) {
        return isMaker ? makerFee : takerFee;
    }

    public long getTotalFee() {
        return makerFee + takerFee;
    }

    /**
     * @param btcSideAmount the contract's Bitcoin amount in sats
     * @throws IllegalArgumentException if the fees exceed the schedule's cap for this amount
     */
    public static MuSigTradeFee compute(MuSigOffer offer, long btcSideAmount) {
        return compute(offer, btcSideAmount, SCHEDULE);
    }

    /**
     * As {@link #compute(MuSigOffer, long)} with another schedule, so that the fee path can be tested
     * before the schedule is ratified.
     */
    public static MuSigTradeFee compute(MuSigOffer offer, long btcSideAmount, Schedule schedule) {
        // The offer direction is expressed from the Bitcoin side on every market (create-offer.md).
        return compute(btcSideAmount, offer.getDirection().isBuy(), schedule);
    }

    public static MuSigTradeFee compute(long btcSideAmount, boolean isMakerBuyer, Schedule schedule) {
        checkArgument(btcSideAmount > 0, "btcSideAmount must be positive");
        long makerFee = fee(btcSideAmount, schedule.makerBasisPoints(), schedule.minFeeSats());
        long takerFee = fee(btcSideAmount, schedule.takerBasisPoints(), schedule.minFeeSats());
        long cap = fraction(btcSideAmount, schedule.maxTotalBasisPoints(), false);
        checkArgument(makerFee + takerFee <= cap,
                "Trade fees " + (makerFee + takerFee) + " exceed the cap " + cap + " for amount " + btcSideAmount);
        return new MuSigTradeFee(makerFee, takerFee, isMakerBuyer);
    }

    private static long fee(long amount, int basisPoints, long minFeeSats) {
        return basisPoints == 0 ? 0 : Math.max(fraction(amount, basisPoints, true), minFeeSats);
    }

    // amount x basisPoints / 10,000, split at 10,000 so that amounts up to the Bitcoin supply cannot overflow.
    private static long fraction(long amount, int basisPoints, boolean roundHalfUp) {
        long quotient = amount / BASIS_POINTS_PER_UNIT;
        long remainder = amount % BASIS_POINTS_PER_UNIT;
        long rounding = roundHalfUp ? BASIS_POINTS_PER_UNIT / 2 : 0;
        return quotient * basisPoints + (remainder * basisPoints + rounding) / BASIS_POINTS_PER_UNIT;
    }
}

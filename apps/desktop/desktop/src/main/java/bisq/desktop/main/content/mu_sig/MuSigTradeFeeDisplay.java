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

package bisq.desktop.main.content.mu_sig;

import bisq.common.monetary.Coin;
import bisq.i18n.Res;
import bisq.offer.mu_sig.MuSigOffer;
import bisq.offer.mu_sig.MuSigTradeFee;
import bisq.presentation.formatters.AmountFormatter;
import bisq.presentation.formatters.PercentageFormatter;
import com.google.common.annotations.VisibleForTesting;

import java.util.Optional;

/**
 * Shows the trade fee from the same rule the trade protocol pays (MuSigTradeFee), so the review
 * and the trade details never show a value the DepositTx does not pay.
 */
public final class MuSigTradeFeeDisplay {
    private MuSigTradeFeeDisplay() {
    }

    public static String formatFee(MuSigOffer offer, long btcSideAmount, boolean isMaker) {
        return formatFee(offer, btcSideAmount, isMaker, MuSigTradeFee.SCHEDULE);
    }

    // The overloads with a schedule let the tests of callers reach non-zero fees before the schedule is ratified.
    public static String formatFee(MuSigOffer offer, long btcSideAmount, boolean isMaker,
                                   MuSigTradeFee.Schedule schedule) {
        return findFee(offer, btcSideAmount, isMaker, schedule)
                .map(MuSigTradeFeeDisplay::formatSats)
                .orElseGet(() -> Res.get("data.na"));
    }

    /**
     * The fees of the smallest and the largest amount of a range offer, one fee if both are equal, or N/A if one of
     * them has no valid fee.
     */
    public static String formatFeeRange(MuSigOffer offer, long minBtcSideAmount, long maxBtcSideAmount, boolean isMaker) {
        return formatFeeRange(offer, minBtcSideAmount, maxBtcSideAmount, isMaker, MuSigTradeFee.SCHEDULE);
    }

    public static String formatFeeRange(MuSigOffer offer, long minBtcSideAmount, long maxBtcSideAmount,
                                        boolean isMaker, MuSigTradeFee.Schedule schedule) {
        Optional<Long> minFee = findFee(offer, minBtcSideAmount, isMaker, schedule);
        Optional<Long> maxFee = findFee(offer, maxBtcSideAmount, isMaker, schedule);
        if (minFee.isEmpty() || maxFee.isEmpty()) {
            return Res.get("data.na");
        }
        return minFee.get().equals(maxFee.get())
                ? formatSats(minFee.get())
                : formatSats(minFee.get()) + " - " + formatSats(maxFee.get());
    }

    public static String formatFeeAsPercent(MuSigOffer offer, long btcSideAmount, boolean isMaker) {
        return formatFeeAsPercent(offer, btcSideAmount, isMaker, MuSigTradeFee.SCHEDULE);
    }

    // The schedule is a parameter so that tests reach non-zero fees before the schedule is ratified.
    @VisibleForTesting
    static String formatFeeAsPercent(MuSigOffer offer, long btcSideAmount, boolean isMaker,
                                     MuSigTradeFee.Schedule schedule) {
        return findFee(offer, btcSideAmount, isMaker, schedule)
                .map(fee -> PercentageFormatter.formatToPercentWithSymbol((double) fee / btcSideAmount, 2))
                .orElseGet(() -> Res.get("data.na"));
    }

    private static String formatSats(long fee) {
        if (fee == 0) {
            return Res.get("muSig.tradeFee.none");
        }
        return AmountFormatter.formatAmountWithCode(Coin.asBtcFromValue(fee), false);
    }

    // Empty for an amount without a valid fee, for example no amount yet or fees above the cap; such
    // a take is refused at handoff.
    @VisibleForTesting
    static Optional<Long> findFee(MuSigOffer offer, long btcSideAmount, boolean isMaker,
                                  MuSigTradeFee.Schedule schedule) {
        try {
            return Optional.of(MuSigTradeFee.compute(offer, btcSideAmount, schedule).getFee(isMaker));
        } catch (IllegalArgumentException e) {
            return Optional.empty();
        }
    }
}

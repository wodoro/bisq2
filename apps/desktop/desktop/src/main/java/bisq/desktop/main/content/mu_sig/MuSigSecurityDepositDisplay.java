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
import bisq.common.monetary.Monetary;
import bisq.i18n.Res;
import bisq.offer.amount.OfferAmountFormatter;
import bisq.offer.mu_sig.MuSigSecurityDeposits;

/**
 * Shows a MuSig security deposit with the floor of the protocol rule (MuSigSecurityDeposits.MIN_DEPOSIT_SATS). For a
 * small trade the floor is larger than the percentage of the offer, so a percentage alone would understate the
 * deposit.
 */
public final class MuSigSecurityDepositDisplay {
    private MuSigSecurityDepositDisplay() {
    }

    /**
     * The deposit in BTC, marked when it is the minimum deposit, which is then more than the percentage of the offer.
     *
     * @param deposit the deposit from MuSigSecurityDeposits.computeDeposit, in BTC
     */
    public static String formatAmount(Monetary deposit) {
        String amount = OfferAmountFormatter.formatDepositAmountAsBTC(deposit);
        return deposit.getValue() == MuSigSecurityDeposits.MIN_DEPOSIT_SATS
                ? Res.get("muSig.offer.securityDeposit.minimum", amount)
                : amount;
    }

    // For a place which shows only the percentage of the offer
    public static String percentageTooltip() {
        return Res.get("muSig.offer.securityDeposit.percentage.tooltip",
                OfferAmountFormatter.formatDepositAmountAsBTC(Coin.asBtcFromValue(MuSigSecurityDeposits.MIN_DEPOSIT_SATS)));
    }
}

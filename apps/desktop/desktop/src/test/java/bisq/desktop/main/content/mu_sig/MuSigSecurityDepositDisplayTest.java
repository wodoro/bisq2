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
import bisq.offer.mu_sig.MuSigSecurityDeposits;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

// javafx-r2-4: "25%" next to a deposit of 0.0005 BTC on a 0.0009 BTC trade understated the deposit
class MuSigSecurityDepositDisplayTest {
    @BeforeAll
    static void loadTexts() {
        Res.setAndApplyLanguageTag("en");
    }

    @Test
    void aDepositRaisedToTheFloorIsMarkedAsTheMinimum() {
        // 25% of 89,772 sats is 22,443 sats, below the floor
        long deposit = MuSigSecurityDeposits.computeDeposit(89_772, 2_500);

        assertThat(deposit).isEqualTo(MuSigSecurityDeposits.MIN_DEPOSIT_SATS);
        assertThat(MuSigSecurityDepositDisplay.formatAmount(Coin.asBtcFromValue(deposit)))
                .isEqualTo("0.00050000 BTC (minimum deposit)");
    }

    @Test
    void aDepositAboveTheFloorIsShownAsItIs() {
        long deposit = MuSigSecurityDeposits.computeDeposit(1_000_000, 2_500);

        assertThat(MuSigSecurityDepositDisplay.formatAmount(Coin.asBtcFromValue(deposit)))
                .isEqualTo("0.00250000 BTC");
    }

    @Test
    void theTooltipOfAPercentageNamesTheFloor() {
        assertThat(MuSigSecurityDepositDisplay.percentageTooltip())
                .isEqualTo("A percentage of the trade amount, but at least 0.00050000 BTC.");
    }
}

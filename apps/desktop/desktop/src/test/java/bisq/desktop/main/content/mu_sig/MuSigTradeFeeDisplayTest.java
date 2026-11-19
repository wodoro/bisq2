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
import bisq.offer.Direction;
import bisq.offer.mu_sig.MuSigOffer;
import bisq.offer.mu_sig.MuSigTradeFee;
import bisq.presentation.formatters.AmountFormatter;
import bisq.presentation.formatters.PercentageFormatter;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

// BT-17, BU-14: the reviews and the trade details show the fee of the protocol rule.
class MuSigTradeFeeDisplayTest {
    // Distinct maker and taker rates, so that a swapped role shows the wrong number.
    private static final MuSigTradeFee.Schedule SCHEDULE = new MuSigTradeFee.Schedule(15, 115, 546, 200);

    @BeforeAll
    static void loadTexts() {
        Res.setAndApplyLanguageTag("en");
    }

    @ParameterizedTest
    @EnumSource(Direction.class)
    void shownFeeIsTheFeeOfTheTradersRole(Direction offerDirection) {
        MuSigOffer offer = offer(offerDirection);

        // 15 and 115 basis points of 1,230,000 sats, rounded half up.
        assertThat(MuSigTradeFeeDisplay.findFee(offer, 1_230_000, true, SCHEDULE)).contains(1_845L);
        assertThat(MuSigTradeFeeDisplay.findFee(offer, 1_230_000, false, SCHEDULE)).contains(14_145L);
    }

    @Test
    void shownPercentIsTheFeeOfTheTradersRoleOverTheAmount() {
        MuSigOffer offer = offer(Direction.SELL);

        assertThat(MuSigTradeFeeDisplay.formatFeeAsPercent(offer, 1_230_000, true, SCHEDULE))
                .isEqualTo(PercentageFormatter.formatToPercentWithSymbol(1_845d / 1_230_000, 2));
        assertThat(MuSigTradeFeeDisplay.formatFeeAsPercent(offer, 1_230_000, false, SCHEDULE))
                .isEqualTo(PercentageFormatter.formatToPercentWithSymbol(14_145d / 1_230_000, 2));
    }

    // The create review of a range offer shows the maker's fee of the smallest and the largest amount.
    @Test
    void rangeShowsTheFeesOfBothEnds() {
        MuSigOffer offer = offer(Direction.BUY);

        assertThat(MuSigTradeFeeDisplay.formatFeeRange(offer, 1_230_000, 2_460_000, true, SCHEDULE))
                .isEqualTo(sats(1_845) + " - " + sats(3_690));
    }

    // The minimum fee output makes both ends equal for small amounts; one value is shown
    @Test
    void rangeWithEqualFeesShowsTheFeeOnce() {
        MuSigOffer offer = offer(Direction.BUY);

        assertThat(MuSigTradeFeeDisplay.formatFeeRange(offer, 100_000, 200_000, true, SCHEDULE)).isEqualTo(sats(546));
    }

    // The current schedule has no fee; a zero amount of BTC read as an unfinished value
    @Test
    void noFeeIsSaidInWords() {
        MuSigOffer offer = offer(Direction.SELL);
        MuSigTradeFee.Schedule noFee = new MuSigTradeFee.Schedule(0, 0, 546, 0);

        // The literal: comparing with Res.get would also pass with a missing key
        assertThat(MuSigTradeFeeDisplay.formatFee(offer, 1_230_000, false, noFee)).isEqualTo("No fee");
        assertThat(MuSigTradeFeeDisplay.formatFeeRange(offer, 1_230_000, 2_460_000, true, noFee)).isEqualTo("No fee");
    }

    @Test
    void currentScheduleShowsTheFeeOfTheProtocolRule() {
        MuSigOffer offer = offer(Direction.SELL);
        MuSigTradeFee fee = MuSigTradeFee.compute(1_230_000, false, MuSigTradeFee.SCHEDULE);

        assertThat(MuSigTradeFeeDisplay.findFee(offer, 1_230_000, true, MuSigTradeFee.SCHEDULE))
                .contains(fee.getMakerFee());
        assertThat(MuSigTradeFeeDisplay.findFee(offer, 1_230_000, false, MuSigTradeFee.SCHEDULE))
                .contains(fee.getTakerFee());
    }

    @Test
    void amountWithoutAValidFeeShowsNoFee() {
        MuSigOffer offer = offer(Direction.BUY);

        assertThat(MuSigTradeFeeDisplay.findFee(offer, 0, false, SCHEDULE)).isEmpty();
        // 200 basis points cap: 600 sats of fees on 6,000 sats are above it.
        assertThat(MuSigTradeFeeDisplay.findFee(offer, 6_000, false, SCHEDULE)).isEmpty();
    }

    private static String sats(long value) {
        return AmountFormatter.formatAmountWithCode(Coin.asBtcFromValue(value), false);
    }

    private static MuSigOffer offer(Direction direction) {
        MuSigOffer offer = mock(MuSigOffer.class);
        when(offer.getDirection()).thenReturn(direction);
        return offer;
    }
}

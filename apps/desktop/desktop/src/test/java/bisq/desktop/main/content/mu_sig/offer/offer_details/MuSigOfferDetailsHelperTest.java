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

package bisq.desktop.main.content.mu_sig.offer.offer_details;

import bisq.common.market.Market;
import bisq.common.monetary.Coin;
import bisq.common.monetary.Monetary;
import bisq.desktop.main.content.mu_sig.MuSigTradeFeeDisplay;
import bisq.desktop.main.content.mu_sig.offer.offer_details.MuSigOfferDetailsRecords.FixedAmount;
import bisq.desktop.main.content.mu_sig.offer.offer_details.MuSigOfferDetailsRecords.FixedOfferAmounts;
import bisq.desktop.main.content.mu_sig.offer.offer_details.MuSigOfferDetailsRecords.OfferAmounts;
import bisq.desktop.main.content.mu_sig.offer.offer_details.MuSigOfferDetailsRecords.RangeAmount;
import bisq.desktop.main.content.mu_sig.offer.offer_details.MuSigOfferDetailsRecords.RangeOfferAmounts;
import bisq.desktop.main.content.mu_sig.offer.offer_details.MuSigOfferDetailsRecords.SecurityDepositInfo;
import bisq.i18n.Res;
import bisq.offer.Direction;
import bisq.offer.mu_sig.MuSigOffer;
import bisq.offer.mu_sig.MuSigSecurityDeposits;
import bisq.offer.mu_sig.MuSigTradeFee;
import bisq.offer.options.CollateralOption;
import bisq.offer.options.OfferOption;
import bisq.presentation.formatters.AmountFormatter;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

// KimStrand-r1-2: the details of an offer that a peer published never throw; a deposit the rule
// refuses shows no amount.
class MuSigOfferDetailsHelperTest {
    private static final Market BTC_EUR = new Market("BTC", "EUR", "Bitcoin", "Euro");
    private static final Market XMR_USD = new Market("XMR", "USD", "Monero", "US Dollar");
    private static final Market XMR_BTC = new Market("XMR", "BTC", "Monero", "Bitcoin");
    private static final MuSigTradeFee.Schedule SCHEDULE = new MuSigTradeFee.Schedule(15, 115, 546, 200);

    @BeforeAll
    static void setUp() {
        Res.setAndApplyLanguageTag("en");
    }

    @Test
    void depositOfABtcMarketIsTheAmountOfTheProtocolRule() {
        MuSigOffer offer = offer(BTC_EUR, List.of(new CollateralOption(0.25, 0.25)));

        SecurityDepositInfo info = MuSigOfferDetailsHelper.createSecurityDepositInfo(offer,
                Optional.of(fixed(Monetary.from(1_000_000, "BTC"), Monetary.from(5_000_000, "EUR")))).orElseThrow();

        long expected = MuSigSecurityDeposits.computeDeposit(1_000_000, 2_500);
        assertThat(info.amount()).contains(new FixedAmount(Monetary.from(expected, "BTC")));
    }

    @Test
    void marketWithoutABitcoinLegShowsNoDepositAmount() {
        MuSigOffer offer = offer(XMR_USD, List.of(new CollateralOption(0.25, 0.25)));
        OfferAmounts fixed = fixed(Monetary.from(1_000_000, "XMR"), Monetary.from(5_000_000, "USD"));
        OfferAmounts range = new RangeOfferAmounts(
                new RangeAmount(Monetary.from(1_000_000, "XMR"), Monetary.from(2_000_000, "XMR")),
                new RangeAmount(Monetary.from(5_000_000, "USD"), Monetary.from(9_000_000, "USD")));

        for (OfferAmounts amounts : List.of(fixed, range)) {
            SecurityDepositInfo info = MuSigOfferDetailsHelper.createSecurityDepositInfo(offer, Optional.of(amounts))
                    .orElseThrow();
            assertThat(info.amount()).isEmpty();
        }
    }

    @Test
    void offerWithoutOneCollateralFractionHasNoDepositInfo() {
        OfferAmounts amounts = fixed(Monetary.from(1_000_000, "BTC"), Monetary.from(5_000_000, "EUR"));

        assertThat(MuSigOfferDetailsHelper.createSecurityDepositInfo(offer(BTC_EUR, List.of()), Optional.of(amounts)))
                .isEmpty();
        assertThat(MuSigOfferDetailsHelper.createSecurityDepositInfo(
                offer(BTC_EUR, List.of(new CollateralOption(0.25, 0.30))), Optional.of(amounts)))
                .isEmpty();
    }

    // The offer details showed the literal "TODO" as fee; they show the fee of the protocol rule for the
    // viewer's role, from the Bitcoin side of the offer. Distinct maker and taker rates, so a swapped role fails.
    @Test
    void ownOfferShowsTheMakerFeeAndAnyOtherOfferTheTakerFee() {
        MuSigOffer offer = offer(BTC_EUR, List.of());
        OfferAmounts amounts = fixed(Monetary.from(1_230_000, "BTC"), Monetary.from(5_000_000, "EUR"));

        // 15 and 115 basis points of 1,230,000 sats
        assertThat(MuSigOfferDetailsHelper.formatTradeFeeLine(offer, Optional.of(amounts), true, SCHEDULE))
                .isEqualTo(Res.get("muSig.offer.details.tradeFee.maker", sats(1_845)));
        assertThat(MuSigOfferDetailsHelper.formatTradeFeeLine(offer, Optional.of(amounts), false, SCHEDULE))
                .isEqualTo(Res.get("muSig.offer.details.tradeFee.taker", sats(14_145)));
    }

    @Test
    void tradeFeeLineUsesTheRatifiedSchedule() {
        MuSigOffer offer = offer(BTC_EUR, List.of());
        OfferAmounts amounts = fixed(Monetary.from(1_000_000, "BTC"), Monetary.from(5_000_000, "EUR"));

        assertThat(MuSigOfferDetailsHelper.formatTradeFeeLine(offer, Optional.of(amounts), false))
                .isEqualTo(Res.get("muSig.offer.details.tradeFee.taker",
                        MuSigTradeFeeDisplay.formatFee(offer, 1_000_000, false)));
    }

    @Test
    void tradeFeeOfARangeOfferInAnAltcoinMarketUsesTheBitcoinQuoteSide() {
        MuSigOffer offer = offer(XMR_BTC, List.of());
        OfferAmounts amounts = new RangeOfferAmounts(
                new RangeAmount(Monetary.from(1_000_000, "XMR"), Monetary.from(2_000_000, "XMR")),
                new RangeAmount(Monetary.from(300_000, "BTC"), Monetary.from(600_000, "BTC")));

        assertThat(MuSigOfferDetailsHelper.findBtcSideAmount(XMR_BTC, amounts)).contains(amounts.quoteSide());
        assertThat(MuSigOfferDetailsHelper.formatTradeFee(offer, Optional.of(amounts), false, SCHEDULE))
                .isEqualTo(MuSigTradeFeeDisplay.formatFeeRange(offer, 300_000, 600_000, false, SCHEDULE))
                .isEqualTo(sats(3_450) + " - " + sats(6_900));
    }

    @Test
    void tradeFeeWithoutABitcoinLegOrAmountsIsNotAvailable() {
        MuSigOffer offer = offer(XMR_USD, List.of());
        OfferAmounts amounts = fixed(Monetary.from(1_000_000, "XMR"), Monetary.from(5_000_000, "USD"));

        assertThat(MuSigOfferDetailsHelper.findBtcSideAmount(XMR_USD, amounts)).isEmpty();
        assertThat(MuSigOfferDetailsHelper.formatTradeFee(offer, Optional.of(amounts), true, SCHEDULE))
                .isEqualTo(Res.get("data.na"));
        assertThat(MuSigOfferDetailsHelper.formatTradeFee(offer(BTC_EUR, List.of()), Optional.empty(), true, SCHEDULE))
                .isEqualTo(Res.get("data.na"));
    }

    private static MuSigOffer offer(Market market, List<OfferOption> offerOptions) {
        MuSigOffer offer = mock(MuSigOffer.class);
        when(offer.getMarket()).thenReturn(market);
        when(offer.getDirection()).thenReturn(Direction.SELL);
        when(offer.getOfferOptions()).thenReturn(offerOptions);
        return offer;
    }

    private static String sats(long sats) {
        return AmountFormatter.formatAmountWithCode(Coin.asBtcFromValue(sats), false);
    }

    private static OfferAmounts fixed(Monetary baseSide, Monetary quoteSide) {
        return new FixedOfferAmounts(new FixedAmount(baseSide), new FixedAmount(quoteSide));
    }
}

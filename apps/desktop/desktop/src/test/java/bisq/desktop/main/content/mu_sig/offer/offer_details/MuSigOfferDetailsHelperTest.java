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

import bisq.account.payment_method.PaymentMethod;
import bisq.account.payment_method.PaymentMethodSpecFormatter;
import bisq.account.payment_method.crypto.CryptoPaymentMethod;
import bisq.account.payment_method.fiat.FiatPaymentMethod;
import bisq.account.payment_method.fiat.FiatPaymentRail;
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
import bisq.network.identity.NetworkId;
import bisq.offer.Direction;
import bisq.offer.amount.spec.QuoteSideFixedAmountSpec;
import bisq.offer.mu_sig.MuSigOffer;
import bisq.offer.mu_sig.MuSigSecurityDeposits;
import bisq.offer.mu_sig.MuSigTradeFee;
import bisq.offer.options.CollateralOption;
import bisq.offer.options.OfferOption;
import bisq.offer.price.spec.MarketPriceSpec;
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
    private static final Market BTC_USD = new Market("BTC", "USD", "Bitcoin", "US Dollar");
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

    // BT-29#2: a BTC/fiat offer keeps the texts of the fiat side, as before the change
    @Test
    void aBtcFiatOfferShowsItsFiatPaymentMethodsAsBefore() {
        MuSigOffer single = realOffer(BTC_USD, List.of(FiatPaymentMethod.fromPaymentRail(FiatPaymentRail.ZELLE)));
        MuSigOffer two = realOffer(BTC_USD, List.of(FiatPaymentMethod.fromPaymentRail(FiatPaymentRail.ZELLE),
                FiatPaymentMethod.fromPaymentRail(FiatPaymentRail.ACH_TRANSFER)));

        assertThat(MuSigOfferDetailsHelper.formatTakerSidePaymentMethods(single))
                .isEqualTo(PaymentMethodSpecFormatter.fromPaymentMethodSpecs(single.getQuoteSidePaymentMethodSpecs()))
                .isEqualTo("Zelle");
        assertThat(MuSigOfferDetailsHelper.getTakerSidePaymentMethodDescription(single))
                .isEqualTo(Res.get("muSig.offer.details.quoteSidePaymentMethodDescription"));
        assertThat(MuSigOfferDetailsHelper.formatTakerSidePaymentMethods(two))
                .isEqualTo(PaymentMethodSpecFormatter.fromPaymentMethodSpecs(two.getQuoteSidePaymentMethodSpecs()));
        assertThat(MuSigOfferDetailsHelper.getTakerSidePaymentMethodDescription(two))
                .isEqualTo(Res.get("muSig.offer.details.quoteSidePaymentMethodDescriptions"));
    }

    // BT-29#2: on XMR/BTC the taker chooses an XMR method; the Bitcoin side and the word fiat are not shown
    @Test
    void anXmrOfferShowsItsXmrPaymentMethodWithANeutralDescription() {
        MuSigOffer offer = realOffer(XMR_BTC, List.of(new CryptoPaymentMethod("XMR")));

        String paymentMethods = MuSigOfferDetailsHelper.formatTakerSidePaymentMethods(offer);
        assertThat(paymentMethods)
                .isEqualTo(PaymentMethodSpecFormatter.fromPaymentMethodSpecs(offer.getBaseSidePaymentMethodSpecs()))
                .isNotEqualTo(PaymentMethodSpecFormatter.fromPaymentMethodSpecs(offer.getQuoteSidePaymentMethodSpecs()));
        assertThat(MuSigOfferDetailsHelper.getTakerSidePaymentMethodDescription(offer))
                .isEqualTo(Res.get("muSig.offer.details.takerSidePaymentMethodDescription"))
                .doesNotContainIgnoringCase("fiat");
    }

    // The static helper of MuSigOffer reads only the market and the two lists, so a mock with those works
    @Test
    void aMockedOfferWithTheMarketAndTheTwoListsWorks() {
        MuSigOffer real = realOffer(XMR_BTC, List.of(new CryptoPaymentMethod("XMR")));
        MuSigOffer mocked = offer(XMR_BTC, List.of());
        when(mocked.getBaseSidePaymentMethodSpecs()).thenReturn(real.getBaseSidePaymentMethodSpecs());
        when(mocked.getQuoteSidePaymentMethodSpecs()).thenReturn(real.getQuoteSidePaymentMethodSpecs());

        assertThat(MuSigOfferDetailsHelper.formatTakerSidePaymentMethods(mocked))
                .isEqualTo(MuSigOfferDetailsHelper.formatTakerSidePaymentMethods(real));
        when(mocked.getBaseSidePaymentMethodSpecs()).thenReturn(List.of(real.getBaseSidePaymentMethodSpecs().get(0),
                real.getBaseSidePaymentMethodSpecs().get(0)));
        assertThat(MuSigOfferDetailsHelper.getTakerSidePaymentMethodDescription(mocked))
                .isEqualTo(Res.get("muSig.offer.details.takerSidePaymentMethodDescriptions"));
    }

    private static MuSigOffer realOffer(Market market, List<PaymentMethod<?>> paymentMethods) {
        return new MuSigOffer("offer-id",
                mock(NetworkId.class),
                Direction.SELL,
                market,
                new QuoteSideFixedAmountSpec(1_000_000),
                new MarketPriceSpec(),
                paymentMethods,
                List.of(new CollateralOption(0.25, 0.25)),
                "1.0.0");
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

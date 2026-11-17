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
import bisq.common.monetary.Monetary;
import bisq.desktop.main.content.mu_sig.offer.offer_details.MuSigOfferDetailsRecords.FixedAmount;
import bisq.desktop.main.content.mu_sig.offer.offer_details.MuSigOfferDetailsRecords.FixedOfferAmounts;
import bisq.desktop.main.content.mu_sig.offer.offer_details.MuSigOfferDetailsRecords.OfferAmounts;
import bisq.desktop.main.content.mu_sig.offer.offer_details.MuSigOfferDetailsRecords.RangeAmount;
import bisq.desktop.main.content.mu_sig.offer.offer_details.MuSigOfferDetailsRecords.RangeOfferAmounts;
import bisq.desktop.main.content.mu_sig.offer.offer_details.MuSigOfferDetailsRecords.SecurityDepositInfo;
import bisq.offer.mu_sig.MuSigOffer;
import bisq.offer.mu_sig.MuSigSecurityDeposits;
import bisq.offer.options.CollateralOption;
import bisq.offer.options.OfferOption;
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

    private static MuSigOffer offer(Market market, List<OfferOption> offerOptions) {
        MuSigOffer offer = mock(MuSigOffer.class);
        when(offer.getMarket()).thenReturn(market);
        when(offer.getOfferOptions()).thenReturn(offerOptions);
        return offer;
    }

    private static OfferAmounts fixed(Monetary baseSide, Monetary quoteSide) {
        return new FixedOfferAmounts(new FixedAmount(baseSide), new FixedAmount(quoteSide));
    }
}

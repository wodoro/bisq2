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


package bisq.desktop.main.content.mu_sig.offer.draft.take_offer.review;

import bisq.common.market.Market;
import bisq.common.market.MarketRepository;
import bisq.i18n.Res;
import bisq.offer.Direction;
import bisq.offer.mu_sig.MuSigOffer;
import bisq.offer.options.CollateralOption;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

// BU-33: the take review names what the taker locks in the escrow. The role comes from the Bitcoin-side offer direction
// and the amount is the Bitcoin amount of the trade, on every market.
class MuSigEscrowNoticeTest {
    private static final long AMOUNT = 1_000_000;

    @BeforeAll
    static void setUpRes() {
        Res.setAndApplyLanguageTag("en");
    }

    // The maker sells Bitcoin, so the taker buys: only the deposit, without an amount
    @Test
    void aBuyingTakerIsToldThatItLocksItsDeposit() {
        assertThat(MuSigEscrowNotice.find(offer(MarketRepository.getUSDBitcoinMarket(), Direction.SELL), AMOUNT))
                .contains(Res.get("muSig.offer.taker.review.escrowNotice.buyer"));
    }

    // The maker buys Bitcoin, so the taker sells: 30 % seller deposit plus the amount
    @Test
    void aSellingTakerIsToldTheAmountAndDepositItLocks() {
        assertThat(MuSigEscrowNotice.find(offer(MarketRepository.getUSDBitcoinMarket(), Direction.BUY), AMOUNT))
                .contains(Res.get("muSig.offer.taker.review.escrowNotice.seller", "0.01300000 BTC"));
    }

    // In XMR/BTC the Bitcoin amount is the quote side, and the offer direction is still the Bitcoin-side one
    @Test
    void theRoleAndAmountFollowTheBitcoinSideInAnAltcoinMarket() {
        Market xmr = MarketRepository.getXmrBtcMarket();

        assertThat(MuSigEscrowNotice.find(offer(xmr, Direction.SELL), AMOUNT))
                .contains(Res.get("muSig.offer.taker.review.escrowNotice.buyer"));
        assertThat(MuSigEscrowNotice.find(offer(xmr, Direction.BUY), AMOUNT))
                .contains(Res.get("muSig.offer.taker.review.escrowNotice.seller", "0.01300000 BTC"));
    }

    @Test
    void anAmountWhoseEscrowCannotBeComputedHasNoNotice() {
        MuSigOffer offer = offer(MarketRepository.getUSDBitcoinMarket(), Direction.BUY);

        assertThat(MuSigEscrowNotice.find(offer, 0)).isEmpty();
        assertThat(MuSigEscrowNotice.find(offer, Long.MAX_VALUE)).isEmpty();
    }

    private static MuSigOffer offer(Market market, Direction makersDirection) {
        MuSigOffer offer = mock(MuSigOffer.class);
        when(offer.getMarket()).thenReturn(market);
        when(offer.getOfferOptions()).thenReturn(List.of(new CollateralOption(0.25, 0.30)));
        when(offer.getDirection()).thenReturn(makersDirection);
        return offer;
    }
}

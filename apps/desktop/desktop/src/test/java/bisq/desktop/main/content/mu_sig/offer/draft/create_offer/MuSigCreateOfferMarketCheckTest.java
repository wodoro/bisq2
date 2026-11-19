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

package bisq.desktop.main.content.mu_sig.offer.draft.create_offer;

import bisq.common.market.Market;
import bisq.i18n.Res;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

// An offer is priced from the market price, so the create offer screens failed with an exception for a market without
// a market price (#4271, ported from #4869)
class MuSigCreateOfferMarketCheckTest {
    private static final Market BTC_USD = new Market("BTC", "USD", "Bitcoin", "US Dollar");
    private static final Market BTC_BGN = new Market("BTC", "BGN", "Bitcoin", "Bulgarian Lev");

    @BeforeAll
    static void setUp() {
        Res.setAndApplyLanguageTag("en");
    }

    @Test
    void aMarketWithAPriceCanBeUsed() {
        assertThat(MuSigCreateOfferMarketCheck.findWarning(BTC_USD, BTC_USD::equals)).isEmpty();
    }

    @Test
    void aMarketWithoutAPriceIsRefusedWithItsName() {
        assertThat(MuSigCreateOfferMarketCheck.findWarning(BTC_BGN, BTC_USD::equals))
                .hasValue(Res.get("muSig.offer.listing.createOffer.noPricedMarketItem", BTC_BGN))
                .get().asString().contains("BTC/BGN");
    }

    @Test
    void noMarketIsRefused() {
        assertThat(MuSigCreateOfferMarketCheck.findWarning(null, market -> true))
                .hasValue(Res.get("muSig.offer.listing.createOffer.noSelectedMarketItem"));
    }
}

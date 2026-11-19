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

import javax.annotation.Nullable;
import java.util.Optional;
import java.util.function.Predicate;

/**
 * An offer is priced from the market price, so the create offer screens fail for a market without one (#4271). The
 * screens which open the create offer flow check the market first.
 */
public final class MuSigCreateOfferMarketCheck {
    private MuSigCreateOfferMarketCheck() {
    }

    /**
     * @return the warning to show instead of opening the create offer flow, or empty when the market can be used
     */
    public static Optional<String> findWarning(@Nullable Market market, Predicate<Market> hasMarketPrice) {
        if (market == null) {
            return Optional.of(Res.get("muSig.offer.listing.createOffer.noSelectedMarketItem"));
        }
        if (!hasMarketPrice.test(market)) {
            return Optional.of(Res.get("muSig.offer.listing.createOffer.noPricedMarketItem", market));
        }
        return Optional.empty();
    }
}

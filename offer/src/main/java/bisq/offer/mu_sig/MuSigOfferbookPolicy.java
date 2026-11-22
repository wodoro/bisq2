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

package bisq.offer.mu_sig;

import bisq.bonded_roles.market_price.MarketPrice;
import bisq.bonded_roles.market_price.MarketPriceService;
import bisq.common.monetary.PriceQuote;
import bisq.identity.IdentityService;
import bisq.offer.mu_sig.use_case.create_offer.price.limits.PriceLimits;
import bisq.offer.price.PriceUtil;

import java.util.Optional;

/**
 * Which MuSig offers the offer lists show (take-offer.md, "Price"). The take refuses an offer whose price is outside
 * the bound, so the lists do not show such an offer of another user. The user's own offers are always shown, so the
 * maker sees and can remove them. Without a usable market price (PriceUtil.findUsableMarketPrice) the bound is not
 * decided and hides nothing; the take fails closed in that case. Every client which lists MuSig offers applies this rule.
 */
public final class MuSigOfferbookPolicy {
    private MuSigOfferbookPolicy() {
    }

    // Private, so that every caller goes through the usable market price lookup and its age rule
    private static boolean isOutsideBound(MuSigOffer offer, Optional<PriceQuote> marketPriceQuote) {
        return switch (PriceLimits.evaluate(offer.getPriceSpec(), offer.getMarket(), marketPriceQuote)) {
            case WITHIN_BOUNDS, NO_USABLE_MARKET_PRICE -> false;
            case STRUCTURAL_VIOLATION, FIXED_PRICE_OUT_OF_BOUNDS -> true;
        };
    }

    public static boolean isOutsideBound(MuSigOffer offer, MarketPriceService marketPriceService) {
        return isOutsideBound(offer, PriceUtil.findUsableMarketPrice(marketPriceService, offer.getMarket())
                .map(MarketPrice::getPriceQuote));
    }

    // Any own identity, also a retired one, as for the OWN_OFFER refusal of the take. Found by the key ID, as the
    // addresses of an identity's network ID change when the user adds a transport, while its offers keep the earlier ones.
    public static boolean isListed(MuSigOffer offer, MarketPriceService marketPriceService, IdentityService identityService) {
        return !isOutsideBound(offer, marketPriceService)
                || identityService.findAnyIdentityById(offer.getMakerNetworkId().getId()).isPresent();
    }
}

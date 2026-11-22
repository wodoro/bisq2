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

package bisq.desktop.main.content.mu_sig.offer.listing;

import bisq.common.market.Market;
import bisq.common.market.MarketRepository;
import bisq.common.mu_sig.MuSigReleasePhase;
import bisq.offer.mu_sig.MuSigOfferPolicy;

import java.util.List;
import java.util.Optional;

/**
 * The markets which the MuSig offer screens offer: those which MuSigOfferPolicy allows in the current release phase.
 * Every phase allows the BTC/fiat markets. The phase is read at each call, as dev mode is set at startup.
 */
public final class MuSigAllowedMarkets {
    private MuSigAllowedMarkets() {
    }

    public static List<Market> getMarkets(MarketType marketType) {
        List<Market> markets = marketType == MarketType.FIAT
                ? MarketRepository.getAllFiatMarkets()
                : MarketRepository.getAllCryptoAssetMarkets();
        MuSigReleasePhase phase = MuSigReleasePhase.current();
        return markets.stream()
                .filter(market -> MuSigOfferPolicy.isMarketAllowed(market, phase))
                .toList();
    }

    // With the BTC/fiat markets only, there is nothing to choose
    public static boolean isMarketTypeSelectable() {
        return !getMarkets(MarketType.OTHER).isEmpty();
    }

    public static boolean isAllowed(Market market) {
        return MuSigOfferPolicy.isMarketAllowed(market, MuSigReleasePhase.current());
    }

    /** The market which replaces a stored market that is not allowed: the last BTC/fiat market, or the default one. */
    public static Market getFallbackMarket(Optional<Market> lastSelectedFiatMarket) {
        return lastSelectedFiatMarket.filter(Market::isBtcFiatMarket)
                .orElseGet(MarketRepository::getDefaultBtcFiatMarket);
    }
}

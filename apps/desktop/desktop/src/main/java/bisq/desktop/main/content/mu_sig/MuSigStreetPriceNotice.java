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

import bisq.common.market.Market;
import bisq.common.market.StreetPriceMarkets;
import bisq.i18n.Res;

import java.util.Optional;

/**
 * The notice of the MuSig offer screens for a market whose market price may be a street rate. Each such market has its
 * own text (key muSig.offer.streetPrice.notice.CODE of the quote currency), as the street rate differs per market.
 */
public final class MuSigStreetPriceNotice {
    static final String KEY_PREFIX = "muSig.offer.streetPrice.notice.";

    private MuSigStreetPriceNotice() {
    }

    public static Optional<String> find(Market market) {
        if (!StreetPriceMarkets.isStreetPriceMarket(market)) {
            return Optional.empty();
        }
        return Optional.of(Res.get(KEY_PREFIX + market.getQuoteCurrencyCode()));
    }
}

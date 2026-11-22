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
import bisq.common.market.Market;
import bisq.common.market.MarketRepository;
import bisq.common.monetary.PriceQuote;
import bisq.identity.Identity;
import bisq.identity.IdentityService;
import bisq.network.identity.NetworkId;
import bisq.offer.price.spec.FixPriceSpec;
import bisq.offer.price.spec.FloatPriceSpec;
import bisq.offer.price.spec.PriceSpec;
import org.junit.jupiter.api.Test;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

public class MuSigOfferbookPolicyTest {
    private static final String MAKER_KEY_ID = "maker-key-id";
    private final Market market = MarketRepository.getUSDBitcoinMarket();
    private final MarketPriceService marketPriceService = mock(MarketPriceService.class);
    private final IdentityService identityService = mock(IdentityService.class);

    @Test
    public void aFixedPriceInsideTheBoundAndAtItsEdgesIsListed() {
        setMarketPrice(100_000);

        for (double usd : new double[]{100_000, 90_000, 150_000}) {
            MuSigOffer offer = foreignOffer(fixedUsd(usd));
            assertFalse(MuSigOfferbookPolicy.isOutsideBound(offer, marketPriceService));
            assertTrue(MuSigOfferbookPolicy.isListed(offer, marketPriceService, identityService));
        }
    }

    @Test
    public void aFixedPriceOneTickOutsideEitherEdgeOfAnotherUserIsNotListed() {
        setMarketPrice(100_000);
        long lowerEdge = PriceQuote.fromFiatPrice(90_000, "USD").getValue();
        long upperEdge = PriceQuote.fromFiatPrice(150_000, "USD").getValue();

        for (long value : new long[]{lowerEdge - 1, upperEdge + 1}) {
            MuSigOffer offer = foreignOffer(new FixPriceSpec(PriceQuote.fromPrice(value, market)));
            assertTrue(MuSigOfferbookPolicy.isOutsideBound(offer, marketPriceService));
            assertFalse(MuSigOfferbookPolicy.isListed(offer, marketPriceService, identityService));
        }
    }

    @Test
    public void aFloatingPercentageOutsideTheCreateBoundIsNotListed() {
        setMarketPrice(100_000);

        MuSigOffer offer = foreignOffer(new FloatPriceSpec(0.6));

        assertTrue(MuSigOfferbookPolicy.isOutsideBound(offer, marketPriceService));
        assertFalse(MuSigOfferbookPolicy.isListed(offer, marketPriceService, identityService));
    }

    // Any identity of the user, also a retired one, as for the OWN_OFFER refusal of the take
    @Test
    public void anOwnOfferOutsideTheBoundIsListed() {
        setMarketPrice(100_000);
        MuSigOffer offer = foreignOffer(fixedUsd(200_000));
        when(identityService.findAnyIdentityById(MAKER_KEY_ID)).thenReturn(Optional.of(mock(Identity.class)));

        assertTrue(MuSigOfferbookPolicy.isOutsideBound(offer, marketPriceService));
        assertTrue(MuSigOfferbookPolicy.isListed(offer, marketPriceService, identityService));
    }

    // The offer keeps the network ID of its creation; the identity gets new addresses when the user adds a transport.
    // The lookup by the whole network ID then finds nothing, the lookup by the key ID finds the identity.
    @Test
    public void anOwnOfferWhoseNetworkIdHasEarlierAddressesIsListed() {
        setMarketPrice(100_000);
        MuSigOffer offer = foreignOffer(fixedUsd(200_000));
        when(identityService.findAnyIdentityByNetworkId(offer.getMakerNetworkId())).thenReturn(Optional.empty());
        when(identityService.findAnyIdentityById(MAKER_KEY_ID)).thenReturn(Optional.of(mock(Identity.class)));

        assertTrue(MuSigOfferbookPolicy.isListed(offer, marketPriceService, identityService));
    }

    // The identity lookup takes a lock; an offer inside the bound needs no lookup
    @Test
    public void anOfferInsideTheBoundIsListedWithoutAnIdentityLookup() {
        setMarketPrice(100_000);
        MuSigOffer offer = foreignOffer(fixedUsd(100_000));

        assertTrue(MuSigOfferbookPolicy.isListed(offer, marketPriceService, identityService));
        verify(identityService, never()).findAnyIdentityById(MAKER_KEY_ID);
    }

    // The bound is not decided without a market price; the take fails closed then
    @Test
    public void withoutAMarketPriceAFixedPriceOfferIsListed() {
        when(marketPriceService.findMarketPrice(market)).thenReturn(Optional.empty());

        MuSigOffer offer = foreignOffer(fixedUsd(200_000));

        assertFalse(MuSigOfferbookPolicy.isOutsideBound(offer, marketPriceService));
        assertTrue(MuSigOfferbookPolicy.isListed(offer, marketPriceService, identityService));
    }

    // A persisted price of a node which was offline can be far from the market; it leaves the bound undecided
    @Test
    public void aMarketPriceOlderThanTwelveHoursHidesNoOffer() {
        setMarketPrice(100_000, false);

        MuSigOffer offer = foreignOffer(fixedUsd(200_000));

        assertFalse(MuSigOfferbookPolicy.isOutsideBound(offer, marketPriceService));
        assertTrue(MuSigOfferbookPolicy.isListed(offer, marketPriceService, identityService));
    }

    @Test
    public void aZeroMarketPriceHidesNoOffer() {
        setMarketPrice(0, true);

        MuSigOffer offer = foreignOffer(fixedUsd(200_000));

        assertTrue(MuSigOfferbookPolicy.isListed(offer, marketPriceService, identityService));
    }

    private void setMarketPrice(double usd) {
        setMarketPrice(usd, true);
    }

    private void setMarketPrice(double usd, boolean validDate) {
        MarketPrice marketPrice = mock(MarketPrice.class);
        when(marketPrice.getPriceQuote()).thenReturn(PriceQuote.fromFiatPrice(usd, "USD"));
        when(marketPrice.isValidDate()).thenReturn(validDate);
        when(marketPriceService.findMarketPrice(market)).thenReturn(Optional.of(marketPrice));
    }

    private static PriceSpec fixedUsd(double usd) {
        return new FixPriceSpec(PriceQuote.fromFiatPrice(usd, "USD"));
    }

    private MuSigOffer foreignOffer(PriceSpec priceSpec) {
        MuSigOffer offer = mock(MuSigOffer.class);
        when(offer.getMarket()).thenReturn(market);
        when(offer.getPriceSpec()).thenReturn(priceSpec);
        NetworkId makerNetworkId = mock(NetworkId.class);
        when(makerNetworkId.getId()).thenReturn(MAKER_KEY_ID);
        when(offer.getMakerNetworkId()).thenReturn(makerNetworkId);
        when(identityService.findAnyIdentityById(MAKER_KEY_ID)).thenReturn(Optional.empty());
        return offer;
    }
}

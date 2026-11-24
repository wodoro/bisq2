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

package bisq.offer.mu_sig.use_case.create_offer.price;

import bisq.bonded_roles.market_price.MarketPrice;
import bisq.bonded_roles.market_price.MarketPriceProviderInfo;
import bisq.bonded_roles.market_price.MarketPriceService;
import bisq.common.market.Market;
import bisq.common.market.MarketRepository;
import bisq.common.monetary.PriceQuote;
import bisq.common.observable.map.ObservableHashMap;
import bisq.offer.Direction;
import bisq.offer.mu_sig.MuSigTriggerPriceException.Reason;
import bisq.offer.mu_sig.TriggerPriceRefusal;
import bisq.offer.mu_sig.use_case.create_offer.direction.DirectionSelection;
import bisq.offer.mu_sig.use_case.create_offer.market.MarketSelection;
import bisq.offer.mu_sig.use_case.dependencies.CreateOfferDraftCookieStore;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

// Rule 19 of docs/specifications/offer/mu-sig/trigger-price.md. The draft sells Bitcoin at a market price of 65,000 USD.
public class TriggerPriceSelectionTest {
    private static final Market BTC_USD = MarketRepository.getUSDBitcoinMarket();
    private static final Market BTC_EUR = new Market("BTC", "EUR", "Bitcoin", "Euro");
    private static final Market XMR_BTC = MarketRepository.getXmrBtcMarket();
    private static final Optional<PriceQuote> TRIGGER = Optional.of(PriceQuote.fromFiatPrice(60_000, "USD"));
    private static final Optional<PriceQuote> MET_TRIGGER = Optional.of(PriceQuote.fromFiatPrice(66_000, "USD"));

    private final Object draftLock = new Object();
    private final Map<Market, PriceQuote> quotes = new HashMap<>();
    private final MarketPriceService marketPriceService = mock(MarketPriceService.class);
    private final CreateOfferDraftCookieStore cookieStore = mock(CreateOfferDraftCookieStore.class);
    private final MarketSelection marketSelection = new MarketSelection(draftLock);
    private final DirectionSelection directionSelection = new DirectionSelection(cookieStore, draftLock);
    private final PriceSelection priceSelection = new PriceSelection(marketPriceService, marketSelection, cookieStore, draftLock);
    private final TriggerPriceSelection selection = new TriggerPriceSelection(marketPriceService, marketSelection,
            directionSelection, priceSelection, draftLock);

    @BeforeEach
    void setUp() {
        quotes.put(BTC_USD, PriceQuote.fromFiatPrice(65_000, "USD"));
        quotes.put(BTC_EUR, PriceQuote.fromFiatPrice(60_000, "EUR"));
        quotes.put(XMR_BTC, PriceQuote.fromAltCoinPrice(0.003, "XMR"));
        when(marketPriceService.getMarketPriceByCurrencyMap()).thenReturn(new ObservableHashMap<>());
        when(marketPriceService.findMarketPriceQuote(any())).thenAnswer(invocation ->
                Optional.ofNullable(quotes.get(invocation.getArgument(0, Market.class))));
        when(marketPriceService.findMarketPrice(any())).thenAnswer(invocation ->
                Optional.ofNullable(quotes.get(invocation.getArgument(0, Market.class)))
                        .map(quote -> new MarketPrice(quote, System.currentTimeMillis(),
                                mock(MarketPriceProviderInfo.class))));
        marketSelection.onSetMarket(BTC_USD);
        directionSelection.onSetDisplayDirection(Direction.SELL);
        priceSelection.initialize();
        selection.initialize();
    }

    @Test
    void aDraftStartsWithoutATriggerPrice() {
        assertEquals(Optional.empty(), selection.getTriggerPrice());
        assertEquals(Optional.empty(), selection.findRefusal().map(TriggerPriceRefusal::reason));
    }

    @Test
    void aTriggerPriceIsSetAndCleared() {
        selection.onSetTriggerPrice(TRIGGER);
        assertEquals(TRIGGER, selection.getTriggerPrice());
        assertEquals(Optional.empty(), selection.findRefusal().map(TriggerPriceRefusal::reason));

        selection.onSetTriggerPrice(Optional.empty());
        assertEquals(Optional.empty(), selection.getTriggerPrice());
    }

    @Test
    void aFixedPriceHasNoTriggerPrice() {
        priceSelection.onSetUseFixPrice(true);
        selection.onSetTriggerPrice(TRIGGER);
        assertEquals(Optional.empty(), selection.getTriggerPrice());

        priceSelection.onSetUseFixPrice(false);
        assertEquals(Optional.empty(), selection.getTriggerPrice());
    }

    @Test
    void theRelativePriceHasTheTriggerPriceAgain() {
        selection.onSetTriggerPrice(MET_TRIGGER);

        priceSelection.onSetUseFixPrice(true);
        assertEquals(Optional.empty(), selection.getTriggerPrice());
        assertEquals(Optional.empty(), selection.findRefusal().map(TriggerPriceRefusal::reason));

        priceSelection.onSetUseFixPrice(false);
        assertEquals(MET_TRIGGER, selection.getTriggerPrice());
        assertEquals(Optional.of(Reason.ALREADY_MET), selection.findRefusal().map(TriggerPriceRefusal::reason));
    }

    @Test
    void theTriggerPriceOfAnotherMarketOrDirectionIsNotBackWithTheRelativePrice() {
        selection.onSetTriggerPrice(TRIGGER);
        priceSelection.onSetUseFixPrice(true);
        directionSelection.onSetDisplayDirection(Direction.BUY);
        priceSelection.onSetUseFixPrice(false);
        assertEquals(Optional.empty(), selection.getTriggerPrice());

        selection.onSetTriggerPrice(TRIGGER);
        priceSelection.onSetUseFixPrice(true);
        marketSelection.onSetMarket(BTC_EUR);
        priceSelection.onSetUseFixPrice(false);
        assertEquals(Optional.empty(), selection.getTriggerPrice());
    }

    @Test
    void anotherMarketClearsTheTriggerPrice() {
        selection.onSetTriggerPrice(TRIGGER);
        marketSelection.onSetMarket(BTC_USD);
        assertEquals(TRIGGER, selection.getTriggerPrice());

        marketSelection.onSetMarket(BTC_EUR);
        assertEquals(Optional.empty(), selection.getTriggerPrice());
        marketSelection.onSetMarket(BTC_USD);
        assertEquals(Optional.empty(), selection.getTriggerPrice());
    }

    // A market whose draft was left at a fixed price
    @Test
    void aMarketWithAFixedPriceKeepsNoTriggerPrice() {
        when(cookieStore.getUseFixPrice(BTC_EUR)).thenReturn(true);
        marketSelection.onSetMarket(BTC_EUR);

        selection.onSetTriggerPrice(Optional.of(PriceQuote.fromFiatPrice(50_000, "EUR")));

        assertEquals(Optional.empty(), selection.getTriggerPrice());
    }

    // 60,000 USD protects a selling offer from a falling price and a buying offer from a rising one
    @Test
    void theOtherDirectionClearsTheTriggerPrice() {
        selection.onSetTriggerPrice(TRIGGER);
        directionSelection.onSetDisplayDirection(Direction.SELL);
        assertEquals(TRIGGER, selection.getTriggerPrice());
        assertTrue(selection.isMetBelow());

        directionSelection.onSetDisplayDirection(Direction.BUY);
        assertFalse(selection.isMetBelow());
        assertEquals(Optional.empty(), selection.getTriggerPrice());
    }

    @Test
    void aDraftWhichIsOpenedAgainStartsWithoutATriggerPrice() {
        selection.onSetTriggerPrice(TRIGGER);

        selection.dispose();
        selection.initialize();

        assertEquals(Optional.empty(), selection.getTriggerPrice());
    }

    @Test
    void aRefusedTriggerPriceIsKeptWithItsReason() {
        Optional<PriceQuote> met = Optional.of(PriceQuote.fromFiatPrice(66_000, "USD"));
        selection.onSetTriggerPrice(met);
        assertEquals(met, selection.getTriggerPrice());
        assertEquals(Optional.of(Reason.ALREADY_MET), selection.findRefusal().map(TriggerPriceRefusal::reason));

        selection.onSetTriggerPrice(Optional.of(PriceQuote.fromPrice(0L, BTC_USD)));
        assertEquals(Optional.of(Reason.NOT_POSITIVE), selection.findRefusal().map(TriggerPriceRefusal::reason));
    }

    // The market price can move after the trigger price was typed
    @Test
    void theReasonFollowsTheMarketPrice() {
        selection.onSetTriggerPrice(TRIGGER);

        quotes.put(BTC_USD, PriceQuote.fromFiatPrice(59_999, "USD"));
        assertEquals(Optional.of(Reason.ALREADY_MET), selection.findRefusal().map(TriggerPriceRefusal::reason));

        quotes.remove(BTC_USD);
        assertEquals(Optional.empty(), selection.findRefusal().map(TriggerPriceRefusal::reason));
    }

    // A draft which buys XMR sells Bitcoin, and it is met above the trigger price
    @Test
    void theRuleTakesTheDirectionOfTheOfferAndNotTheShownDirection() {
        marketSelection.onSetMarket(XMR_BTC);
        directionSelection.onSetDisplayDirection(Direction.BUY);

        assertFalse(selection.isMetBelow());
        selection.onSetTriggerPrice(Optional.of(PriceQuote.fromAltCoinPrice(0.0029, "XMR")));
        assertEquals(Optional.of(Reason.ALREADY_MET), selection.findRefusal().map(TriggerPriceRefusal::reason));
        selection.onSetTriggerPrice(Optional.of(PriceQuote.fromAltCoinPrice(0.0031, "XMR")));
        assertEquals(Optional.empty(), selection.findRefusal().map(TriggerPriceRefusal::reason));
    }
}

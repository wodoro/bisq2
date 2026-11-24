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

import bisq.bonded_roles.market_price.MarketPriceService;
import bisq.common.application.LifecycleScope;
import bisq.common.market.Market;
import bisq.common.monetary.PriceQuote;
import bisq.offer.Direction;
import bisq.offer.mu_sig.TriggerPrice;
import bisq.offer.mu_sig.TriggerPriceRefusal;
import bisq.offer.mu_sig.use_case.create_offer.direction.DirectionSelection;
import bisq.offer.mu_sig.use_case.create_offer.market.MarketSelection;

import java.util.Optional;

import static com.google.common.base.Preconditions.checkNotNull;

/**
 * The optional trigger price of the create-offer draft (docs/specifications/offer/mu-sig/trigger-price.md, rule 19). It
 * is cleared by another market, where it would be refused, and by the other direction, for which it would mean the
 * opposite. While the draft has a fixed price it is kept, but getTriggerPrice is empty. It is private to the maker, so it
 * is not part of the draft snapshot and the handoff, which describe the offer, and it must not be logged.
 */
public class TriggerPriceSelection extends LifecycleScope {
    private final MarketPriceService marketPriceService;
    private final MarketSelection marketSelection;
    private final DirectionSelection directionSelection;
    private final PriceSelection priceSelection;
    private final Object draftLock;
    // Guarded by the draft lock
    private Optional<PriceQuote> triggerPrice = Optional.empty();
    private int clearCount;

    public TriggerPriceSelection(MarketPriceService marketPriceService,
                                 MarketSelection marketSelection,
                                 DirectionSelection directionSelection,
                                 PriceSelection priceSelection,
                                 Object draftLock) {
        this.marketPriceService = checkNotNull(marketPriceService, "marketPriceService must not be null");
        this.marketSelection = checkNotNull(marketSelection, "marketSelection must not be null");
        this.directionSelection = checkNotNull(directionSelection, "directionSelection must not be null");
        this.priceSelection = checkNotNull(priceSelection, "priceSelection must not be null");
        this.draftLock = checkNotNull(draftLock, "draftLock must not be null");
    }

    @Override
    public void initialize() {
        synchronized (draftLock) {
            // A draft which is opened again starts without the trigger price of the earlier one
            clear();
            addDisposable(marketSelection.addMarketListener(market -> clear()));
            addDisposable(directionSelection.addDisplayDirectionListener(displayDirection -> clear()));
        }
    }

    // Also keeps a price which findRefusal refuses, as the market price can change until the offer is published. With a
    // fixed price no trigger price can be set.
    public void onSetTriggerPrice(Optional<PriceQuote> triggerPrice) {
        checkNotNull(triggerPrice, "triggerPrice must not be null");
        synchronized (draftLock) {
            if (!priceSelection.getUseFixPrice()) {
                this.triggerPrice = triggerPrice;
            }
        }
    }

    /**
     * Why the trigger price of the draft cannot be set. Empty without a trigger price.
     */
    public Optional<TriggerPriceRefusal> findRefusal() {
        synchronized (draftLock) {
            Market market = marketSelection.getMarket();
            Direction displayDirection = directionSelection.getDisplayDirection();
            if (market == null || displayDirection == null) {
                return Optional.empty();
            }
            return getTriggerPrice().flatMap(triggerPrice -> TriggerPrice.findRefusal(
                    Direction.displayDirectionToOfferDirection(displayDirection, market),
                    market,
                    priceSelection.createAndGetPriceSpec(),
                    triggerPrice,
                    marketPriceService.findMarketPrice(market)));
        }
    }

    /**
     * The market price of the draft if it is fresh, as only a fresh one decides about a trigger price.
     */
    public Optional<PriceQuote> findFreshMarketPriceQuote() {
        synchronized (draftLock) {
            return TriggerPrice.findFreshMarketPriceQuote(marketPriceService.findMarketPrice(marketSelection.getMarket()));
        }
    }

    /**
     * Whether a market price below the trigger price deactivates the offer of the draft. Otherwise one above it does.
     */
    public boolean isMetBelow() {
        synchronized (draftLock) {
            Market market = marketSelection.getMarket();
            return TriggerPrice.isMetBelow(
                    Direction.displayDirectionToOfferDirection(directionSelection.getDisplayDirection(), market),
                    market);
        }
    }

    /**
     * Empty while the draft has a fixed price. The trigger price is back with the relative price, as a protection of the
     * maker must not go away without a message.
     */
    public Optional<PriceQuote> getTriggerPrice() {
        synchronized (draftLock) {
            return priceSelection.getUseFixPrice() ? Optional.empty() : triggerPrice;
        }
    }

    /**
     * How often the draft dropped its trigger price. A text of the user which is no price is not in the draft, and must
     * not outlive the price which it would have been: a market or a direction can change and change back.
     */
    public int getClearCount() {
        synchronized (draftLock) {
            return clearCount;
        }
    }

    private void clear() {
        synchronized (draftLock) {
            triggerPrice = Optional.empty();
            clearCount++;
        }
    }
}

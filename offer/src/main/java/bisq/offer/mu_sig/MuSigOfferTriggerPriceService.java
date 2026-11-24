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

import bisq.bonded_roles.market_price.MarketPriceService;
import bisq.common.application.Service;
import bisq.common.monetary.PriceQuote;
import bisq.common.observable.Pin;
import bisq.common.util.ExceptionUtil;
import lombok.extern.slf4j.Slf4j;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArraySet;
import java.util.function.Consumer;
import java.util.stream.Collectors;

/**
 * Sets the trigger prices of own MuSig offers and deactivates an activated own offer when the fresh market price meets
 * its trigger price (docs/specifications/offer/mu-sig/trigger-price.md, rules 11 to 14). The trigger prices are stored
 * in My offers and never published. {@link MuSigOfferService} owns this service and initializes it before it publishes
 * the own offers again at start.
 */
@Slf4j
public class MuSigOfferTriggerPriceService implements Service {
    private final MuSigOfferService muSigOfferService;
    private final MyMuSigOffersService myMuSigOffersService;
    private final MarketPriceService marketPriceService;
    private final Set<Consumer<MuSigOffer>> triggerPriceMetListeners = new CopyOnWriteArraySet<>();
    private final Set<String> offerIdsOfFailedEvaluation = ConcurrentHashMap.newKeySet();
    // Guards the pin. Not the evaluation monitor: the observer runs the evaluation and its listeners at registration,
    // and the listeners must not run under the evaluation monitor. So at start they run under this lock instead
    private final Object pinLock = new Object();
    @Nullable
    private Pin marketPricesPin;

    MuSigOfferTriggerPriceService(MuSigOfferService muSigOfferService,
                                  MyMuSigOffersService myMuSigOffersService,
                                  MarketPriceService marketPriceService) {
        this.muSigOfferService = muSigOfferService;
        this.myMuSigOffersService = myMuSigOffersService;
        this.marketPriceService = marketPriceService;
    }


    /* --------------------------------------------------------------------- */
    // Service
    /* --------------------------------------------------------------------- */

    // The observer runs once at registration, so a trigger price met by a fresh price at start is evaluated at once
    @Override
    public CompletableFuture<Boolean> initialize() {
        synchronized (pinLock) {
            if (marketPricesPin == null) {
                marketPricesPin = marketPriceService.getMarketPriceByCurrencyMap().addObserver(this::evaluate);
            }
        }
        return CompletableFuture.completedFuture(true);
    }

    @Override
    public CompletableFuture<Boolean> shutdown() {
        synchronized (pinLock) {
            if (marketPricesPin != null) {
                marketPricesPin.unbind();
                marketPricesPin = null;
            }
        }
        return CompletableFuture.completedFuture(true);
    }


    /* --------------------------------------------------------------------- */
    // API
    /* --------------------------------------------------------------------- */

    /**
     * @throws MuSigTriggerPriceException if the offer is not one of the own offers, has a fixed price, or the trigger
     *                                    price is of another market, not positive, or met by a fresh market price
     */
    public void setTriggerPrice(MuSigOffer offer, PriceQuote triggerPrice) {
        MuSigOffer myOffer = myMuSigOffersService.findOffer(offer.getId())
                .orElseThrow(() -> unknownOffer(offer));
        verifyTriggerPriceCanBeSet(myOffer, triggerPrice);
        // The store checks again under its lock, so a removal of the offer in between leaves no trigger price
        if (!myMuSigOffersService.setTriggerPrice(myOffer, triggerPrice)) {
            throw unknownOffer(myOffer);
        }
    }

    /**
     * Adds a new own offer with its trigger price in one change of My offers. Under the lock of the evaluation, so that
     * a market price which meets the trigger price is either seen by the check, which refuses, or evaluated after the
     * offer was added.
     *
     * @throws MuSigTriggerPriceException if the trigger price cannot be set (rule 11). The offer is not added.
     */
    synchronized void addOffer(MuSigOffer offer, PriceQuote triggerPrice) {
        verifyTriggerPriceCanBeSet(offer, triggerPrice);
        myMuSigOffersService.addOffer(offer, triggerPrice);
    }

    public void clearTriggerPrice(MuSigOffer offer) {
        myMuSigOffersService.clearTriggerPrice(offer);
    }

    public Optional<PriceQuote> findTriggerPrice(String offerId) {
        return myMuSigOffersService.findTriggerPrice(offerId);
    }

    /**
     * Whether the offer has a trigger price which a fresh market price meets. False without a fresh market price.
     */
    public boolean isTriggerPriceMet(MuSigOffer offer) {
        return findTriggerPrice(offer.getId())
                .map(triggerPrice -> isMetByFreshMarketPrice(offer, triggerPrice))
                .orElse(false);
    }

    enum Activation {
        ACTIVATED,
        TRIGGER_PRICE_MET,
        NOT_IN_MY_OFFERS
    }

    /**
     * Activates the offer in My offers unless a fresh market price meets its trigger price (rule 17) or the offer is no
     * longer in My offers. Under the lock of the evaluation, so that a price change between the first check of
     * MuSigOfferService.activateOffer and the flip is not missed.
     */
    synchronized Activation activateUnlessTriggerPriceMet(MuSigOffer offer) {
        if (isTriggerPriceMet(offer)) {
            return Activation.TRIGGER_PRICE_MET;
        }
        return myMuSigOffersService.activateOffer(offer) ? Activation.ACTIVATED : Activation.NOT_IN_MY_OFFERS;
    }

    /**
     * The listener is called once for each deactivation of an offer by its trigger price, on the thread which updated
     * the market prices, after the evaluation has released its lock. A listener which updates a screen hands off to
     * the UI thread. At start the first evaluation runs on the thread which calls {@link #initialize()}, under the lock
     * which initialize and {@link #shutdown()} share, so a listener must not wait for a thread which calls shutdown.
     */
    public Pin addTriggerPriceMetListener(Consumer<MuSigOffer> listener) {
        triggerPriceMetListeners.add(listener);
        return () -> triggerPriceMetListeners.remove(listener);
    }


    /* --------------------------------------------------------------------- */
    // Private
    /* --------------------------------------------------------------------- */

    // Rule 14. The listeners are called after the lock is released, so that a slow listener does not hold up the
    // evaluation or an activation. At start the listeners run under the pin lock (see addTriggerPriceMetListener).
    private void evaluate() {
        deactivateOffersWithMetTriggerPrice().forEach(this::notifyListeners);
    }

    // Synchronized, so that two price updates cannot deactivate one offer twice: the second one finds the offer
    // deactivated and skips it. No blocking IO: the store does not wait for its write and the removal from the network
    // is a future.
    private synchronized List<MuSigOffer> deactivateOffersWithMetTriggerPrice() {
        List<MuSigOffer> deactivatedOffers = new ArrayList<>();
        Set<MuSigOffer> activatedOffers = myMuSigOffersService.getActivatedOffers();
        // An offer which left the evaluation ends its row of failures, so it is warned again when it fails after its
        // next activation, and a removed offer leaves no id behind
        Set<String> activatedOfferIds = activatedOffers.stream().map(MuSigOffer::getId).collect(Collectors.toSet());
        offerIdsOfFailedEvaluation.retainAll(activatedOfferIds);
        for (MuSigOffer offer : activatedOffers) {
            boolean met = false;
            try {
                met = isTriggerPriceMet(offer);
                if (met) {
                    log.info("The trigger price of my MuSig offer is met, the offer is deactivated. offerId={}",
                            offer.getId());
                    muSigOfferService.deactivateOffer(offer);
                }
                offerIdsOfFailedEvaluation.remove(offer.getId());
            } catch (RuntimeException e) {
                logEvaluationFailure(offer, e);
            }
            // Also after a deactivation which threw after its flag flipped: the offer is deactivated, and it is not
            // evaluated again, so this is the one notification for it
            if (met && myMuSigOffersService.isDeactivated(offer)) {
                deactivatedOffers.add(offer);
            }
        }
        return deactivatedOffers;
    }

    // An offer which fails at every price update is logged with its stack trace once in a row
    private void logEvaluationFailure(MuSigOffer offer, RuntimeException e) {
        if (offerIdsOfFailedEvaluation.add(offer.getId())) {
            log.warn("Evaluating the trigger price of my MuSig offer failed. offerId={}", offer.getId(), e);
        } else {
            log.debug("Evaluating the trigger price of my MuSig offer failed again. offerId={}, error={}",
                    offer.getId(), ExceptionUtil.getRootCauseMessage(e));
        }
    }

    private void verifyTriggerPriceCanBeSet(MuSigOffer offer, PriceQuote triggerPrice) {
        TriggerPrice.findRefusal(offer, triggerPrice, marketPriceService.findMarketPrice(offer.getMarket()))
                .ifPresent(refusal -> {
                    throw new MuSigTriggerPriceException(refusal, offer.getId());
                });
    }

    private boolean isMetByFreshMarketPrice(MuSigOffer offer, PriceQuote triggerPrice) {
        return TriggerPrice.isMetByFreshMarketPrice(offer, triggerPrice,
                marketPriceService.findMarketPrice(offer.getMarket()));
    }

    private void notifyListeners(MuSigOffer offer) {
        triggerPriceMetListeners.forEach(listener -> {
            try {
                listener.accept(offer);
            } catch (RuntimeException e) {
                log.warn("A trigger price listener failed. offerId={}", offer.getId(), e);
            }
        });
    }

    private static MuSigTriggerPriceException unknownOffer(MuSigOffer offer) {
        return new MuSigTriggerPriceException(
                TriggerPriceRefusal.of(MuSigTriggerPriceException.Reason.UNKNOWN_OFFER), offer.getId());
    }
}

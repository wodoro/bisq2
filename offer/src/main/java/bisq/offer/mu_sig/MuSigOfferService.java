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
import bisq.common.proto.UnresolvableProtobufException;
import bisq.common.timer.Scheduler;
import bisq.common.util.CompletableFutureUtils;
import bisq.common.util.ExceptionUtil;
import bisq.identity.IdentityService;
import bisq.network.NetworkService;
import bisq.network.p2p.services.data.BroadcastResult;
import bisq.offer.mu_sig.MuSigOfferTriggerPriceService.Activation;
import bisq.persistence.PersistenceService;
import com.google.common.annotations.VisibleForTesting;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.extern.slf4j.Slf4j;

import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;

@Slf4j
@Getter
public class MuSigOfferService implements Service {
    private final MuSigOfferbookService muSigOfferbookService;
    private final MyMuSigOffersService myMuSigOffersService;
    private final MuSigOfferTriggerPriceService triggerPriceService;
    private Scheduler republishMyOffersScheduler;
    // A stored offer which breaks a rule of the offer message fails at every hourly republish, so only the first
    // failure in a row is logged as a warning
    @Getter(AccessLevel.NONE)
    private final Set<String> offerIdsOfFailedRepublish = ConcurrentHashMap.newKeySet();

    public MuSigOfferService(PersistenceService persistenceService,
                             NetworkService networkService,
                             IdentityService identityService,
                             MarketPriceService marketPriceService) {
        this(new MuSigOfferbookService(networkService, identityService),
                new MyMuSigOffersService(persistenceService),
                marketPriceService);
    }

    @VisibleForTesting
    MuSigOfferService(MuSigOfferbookService muSigOfferbookService,
                      MyMuSigOffersService myMuSigOffersService,
                      MarketPriceService marketPriceService) {
        this.muSigOfferbookService = muSigOfferbookService;
        this.myMuSigOffersService = myMuSigOffersService;
        triggerPriceService = new MuSigOfferTriggerPriceService(this, myMuSigOffersService, marketPriceService);
    }


    /* --------------------------------------------------------------------- */
    // Service
    /* --------------------------------------------------------------------- */

    public CompletableFuture<Boolean> initialize() {
        // The trigger prices are evaluated before the own offers are published again (rule 14 of trigger-price.md)
        return muSigOfferbookService.initialize()
                .thenCompose(e -> myMuSigOffersService.initialize())
                .whenComplete((result, throwable) -> {
                    initializeTriggerPriceService();
                    restoreMyOffersToNetwork();
                });
    }

    public CompletableFuture<Boolean> shutdown() {
        triggerPriceService.shutdown();
        stopRepublishMyOffersScheduler();
        return muSigOfferbookService.shutdown()
                .thenCompose(e -> myMuSigOffersService.shutdown());
    }


    /* --------------------------------------------------------------------- */
    // API
    /* --------------------------------------------------------------------- */

    public CompletableFuture<BroadcastResult> publishAndAddOffer(String offerId) {
        return findOffer(offerId)
                .map(this::publishAndAddOffer)
                .orElseGet(() -> CompletableFuture.failedFuture(new RuntimeException("Offer not found. OfferID=" + offerId)));
    }

    // Once the offer is in My offers, a failure of the broadcast is reported only through the future, so that a caller
    // can tell "nothing added" (an exception) from "added, not published" (a failed future).
    public CompletableFuture<BroadcastResult> publishAndAddOffer(MuSigOffer offer) {
        myMuSigOffersService.addOffer(offer);
        try {
            return muSigOfferbookService.publishToNetwork(offer);
        } catch (RuntimeException e) {
            return CompletableFuture.failedFuture(e);
        }
    }

    /**
     * Publishes a new own offer and checks newTradesAllowed again once the publish is done. MuSig may have started to
     * wind down after the caller's check, and its withdraw of the activated offers may have run before this publish.
     * In that case the offer is removed from the network again but stays activated, as the withdrawn offers do
     * (ADR-0008 D6). If the wind-down starts after this check, its withdraw finds the offer among the activated ones.
     */
    public CompletableFuture<BroadcastResult> publishAndAddOffer(MuSigOffer offer, BooleanSupplier newTradesAllowed) {
        return publishAndAddOffer(offer).whenComplete((result, throwable) -> {
            if (!newTradesAllowed.getAsBoolean()) {
                muSigOfferbookService.removeFromNetwork(offer).whenComplete((removeResult, removeThrowable) -> {
                    if (removeThrowable != null) {
                        log.warn("Removing a MuSig offer published during a wind-down failed. offerId={}",
                                offer.getId(), removeThrowable);
                    }
                });
            }
        });
    }

    // Publish offer to network after it had been deactivated. A stored offer can break a rule of the offer message
    // (payment-methods.md, rule 5); building the message first keeps such an offer deactivated, so that a refused
    // activation does not leave an activated offer which every republish fails for. For the same reason a publish
    // which fails, at once or later, puts a deactivated offer back to deactivated. If a part of a failed publish
    // reached the network, the maker refuses takes of the deactivated offer and the entry expires with its TTL, as
    // deactivated offers are not republished.
    // The first statement refuses an offer whose trigger price is met (rule 17 of trigger-price.md); it changes nothing.
    // The flip checks the trigger price again under the lock of its evaluation: a price which meets it after the first
    // check is either evaluated before the flip, which then refuses, or after it, when the evaluation finds the offer
    // activated and deactivates it. The flip also refuses an offer which was removed after the first check, so nothing
    // is published for it; the returned future fails. A deactivation, by the trigger price or the maker, or a removal
    // after the flip can send its removal while the publish is in flight, so the publish could reach the network after
    // it; the offer is removed again once the publish is done, when it is no longer among the activated offers.
    // Only the trigger price is checked here; MuSigService.activateOffer is the entry with the publish gates.
    public CompletableFuture<BroadcastResult> activateOffer(MuSigOffer offer) {
        if (triggerPriceService.isTriggerPriceMet(offer)) {
            throw new MuSigTriggerPriceMetException(offer.getId());
        }
        try {
            new MuSigOfferMessage(offer);
        } catch (RuntimeException e) {
            return CompletableFuture.failedFuture(e);
        }
        boolean wasDeactivated = myMuSigOffersService.isDeactivated(offer);
        Activation activation = triggerPriceService.activateUnlessTriggerPriceMet(offer);
        if (activation == Activation.TRIGGER_PRICE_MET) {
            throw new MuSigTriggerPriceMetException(offer.getId());
        }
        if (activation == Activation.NOT_IN_MY_OFFERS) {
            return CompletableFuture.failedFuture(
                    new IllegalStateException("Offer not in My offers. OfferID=" + offer.getId()));
        }
        CompletableFuture<BroadcastResult> publish;
        try {
            publish = muSigOfferbookService.publishToNetwork(offer);
        } catch (RuntimeException e) {
            publish = CompletableFuture.failedFuture(e);
        }
        return publish.whenComplete((result, throwable) -> {
            if (throwable != null && wasDeactivated) {
                myMuSigOffersService.deactivateOffer(offer);
                log.warn("Activating my MuSig offer failed, it stays deactivated. offerId={}, error={}",
                        offer.getId(), ExceptionUtil.getRootCauseMessage(throwable));
            } else if (throwable == null && !myMuSigOffersService.isActivated(offer)) {
                removeFromNetworkAndLogFailure(offer);
            }
        });
    }

    /**
     * Activates an own offer and checks newTradesAllowed again once the publish is done, for the same wind-down race
     * as {@link #publishAndAddOffer(MuSigOffer, BooleanSupplier)}: the offer is removed from the network again and
     * stays activated (ADR-0008 D6). It applies the trigger price guard only; MuSigService.activateOffer is the entry
     * which also applies the publish gates.
     */
    public CompletableFuture<BroadcastResult> activateOffer(MuSigOffer offer, BooleanSupplier newTradesAllowed) {
        return activateOffer(offer).whenComplete((result, throwable) -> {
            if (throwable == null && !newTradesAllowed.getAsBoolean()) {
                removeFromNetworkAndLogFailure(offer);
            }
        });
    }

    // Removes offer from network but leaves it in my offers. A throw of this method comes from the flip of the flag,
    // and no removal was sent
    public CompletableFuture<BroadcastResult> deactivateOffer(MuSigOffer offer) {
        myMuSigOffersService.deactivateOffer(offer);
        return removeFromNetworkAndLogFailure(offer);
    }

    public CompletableFuture<BroadcastResult> removeOffer(String offerId) {
        return findOffer(offerId)
                .map(this::removeOffer)
                .orElseGet(() -> CompletableFuture.failedFuture(new RuntimeException("Offer not found. OfferID=" + offerId)));
    }

    public CompletableFuture<BroadcastResult> removeOffer(MuSigOffer offer) {
        myMuSigOffersService.removeOffer(offer);
        return removeFromNetworkAndLogFailure(offer);
    }

    public Optional<MuSigOffer> findOffer(String offerId) {
        return muSigOfferbookService.findOffer(offerId);
    }

    // Reads My offers, so that it also finds a deactivated own offer, which the offerbook does not hold
    public Optional<MuSigOffer> findMyOffer(String offerId) {
        return myMuSigOffersService.findOffer(offerId);
    }

    public void republishMyOffers() {
        // No caller sees the result of the periodic republish, so a failure is logged here. A publish can throw before
        // it returns its future, for example for a stored fixed price which is not canonical; thenCompose turns that
        // into a failed future, so that the other offers are still published
        myMuSigOffersService.getActivatedOffers().forEach(offer -> CompletableFuture.completedFuture(offer)
                .thenCompose(this::publishAndAddOffer)
                .whenComplete((result, throwable) -> {
                    if (throwable == null) {
                        offerIdsOfFailedRepublish.remove(offer.getId());
                    } else if (offerIdsOfFailedRepublish.add(offer.getId())) {
                        log.warn("Republishing my MuSig offer failed. offerId={}, error={}",
                                offer.getId(), ExceptionUtil.getRootCauseMessage(throwable));
                    } else {
                        log.debug("Republishing my MuSig offer failed again. offerId={}, error={}",
                                offer.getId(), ExceptionUtil.getRootCauseMessage(throwable));
                    }
                }));
    }

    /**
     * Takes the activated own offers off the network and stops republishing them, but keeps them activated, so that
     * {@link #restoreMyOffersToNetwork()} or the next initialize publishes them again. Used when MuSig winds down
     * (ADR-0008 D6).
     */
    public CompletableFuture<List<BroadcastResult>> withdrawMyOffersFromNetwork() {
        stopRepublishMyOffersScheduler();
        return CompletableFutureUtils.allOf(myMuSigOffersService.getActivatedOffers().stream()
                .map(this::removeFromNetworkAndLogFailure));
    }

    public void restoreMyOffersToNetwork() {
        republishMyOffers();
        stopRepublishMyOffersScheduler();
        republishMyOffersScheduler = Scheduler.run(this::republishMyOffers)
                .host(this)
                .runnableName("republishMyOffers")
                .periodically(1, 60, TimeUnit.MINUTES);
    }

    public MuSigOffer cloneOffer(MuSigOffer offer) {
        try {
            return MuSigOffer.fromProto(offer.toProto(true));
        } catch (UnresolvableProtobufException e) {
            throw new RuntimeException(e);
        }
    }


    /* --------------------------------------------------------------------- */
    // Private
    /* --------------------------------------------------------------------- */

    // The root cause message of a rule of the offer message names the rule and the side; it carries no payment data
    private static CompletableFuture<BroadcastResult> logRemoveFailure(MuSigOffer offer,
                                                                       CompletableFuture<BroadcastResult> remove) {
        return remove.whenComplete((result, throwable) -> {
            if (throwable != null) {
                log.warn("Removing my MuSig offer from the network failed. offerId={}, error={}",
                        offer.getId(), ExceptionUtil.getRootCauseMessage(throwable));
            }
        });
    }

    // A removal can throw before it returns a future. It then gives a failed future, so that the step before it, which
    // happened, does not throw: a deactivation or removal of My offers, or a publish in whose completion it runs
    private CompletableFuture<BroadcastResult> removeFromNetworkAndLogFailure(MuSigOffer offer) {
        CompletableFuture<BroadcastResult> remove;
        try {
            remove = muSigOfferbookService.removeFromNetwork(offer);
        } catch (RuntimeException e) {
            remove = CompletableFuture.failedFuture(e);
        }
        return logRemoveFailure(offer, remove);
    }

    // A failure must not keep the own offers off the network for the whole session. Without the evaluation the maker
    // check at take time still refuses every take while a trigger price is met (rule 15 of trigger-price.md)
    private void initializeTriggerPriceService() {
        try {
            triggerPriceService.initialize();
        } catch (RuntimeException e) {
            log.error("Starting the evaluation of the trigger prices of my MuSig offers failed", e);
        }
    }

    private void stopRepublishMyOffersScheduler() {
        if (republishMyOffersScheduler != null) {
            republishMyOffersScheduler.stop();
            republishMyOffersScheduler = null;
        }
    }
}
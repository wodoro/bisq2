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

import bisq.account.AccountService;
import bisq.account.accounts.util.AccountUtils;
import bisq.bonded_roles.market_price.MarketPriceService;
import bisq.common.application.Service;
import bisq.common.monetary.PriceQuote;
import bisq.common.proto.UnresolvableProtobufException;
import bisq.common.timer.Scheduler;
import bisq.common.util.CompletableFutureUtils;
import bisq.common.util.ExceptionUtil;
import bisq.identity.IdentityService;
import bisq.network.NetworkService;
import bisq.network.p2p.services.data.BroadcastResult;
import bisq.offer.mu_sig.MuSigOfferTriggerPriceService.Activation;
import bisq.offer.options.OfferOptionUtil;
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
    @Getter(AccessLevel.NONE)
    private final AccountService accountService;
    private Scheduler republishMyOffersScheduler;
    // A stored offer which breaks a rule of the offer message fails at every hourly republish, so only the first
    // failure in a row is logged as a warning
    @Getter(AccessLevel.NONE)
    private final Set<String> offerIdsOfFailedRepublish = ConcurrentHashMap.newKeySet();
    // The offers removed from the network at a republish refused by the account rule, since their last successful
    // republish; a failure of another cause neither sends a removal nor counts
    @Getter(AccessLevel.NONE)
    private final Set<String> offerIdsRemovedAtRefusedRepublish = ConcurrentHashMap.newKeySet();
    // A removal at a refused republish which keeps failing is sent every hour, so only its first failure in a row is
    // logged as a warning
    @Getter(AccessLevel.NONE)
    private final Set<String> offerIdsOfFailedRemovalAtRefusedRepublish = ConcurrentHashMap.newKeySet();

    public MuSigOfferService(PersistenceService persistenceService,
                             NetworkService networkService,
                             IdentityService identityService,
                             MarketPriceService marketPriceService,
                             AccountService accountService) {
        this(new MuSigOfferbookService(networkService, identityService),
                new MyMuSigOffersService(persistenceService),
                marketPriceService,
                accountService);
    }

    @VisibleForTesting
    MuSigOfferService(MuSigOfferbookService muSigOfferbookService,
                      MyMuSigOffersService myMuSigOffersService,
                      MarketPriceService marketPriceService,
                      AccountService accountService) {
        this.muSigOfferbookService = muSigOfferbookService;
        this.myMuSigOffersService = myMuSigOffersService;
        this.accountService = accountService;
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

    /**
     * Publishes without any gate. MuSigService.publishOffer is the entry for a new offer: it applies the trade
     * restriction, the release phase policy, the burningman snapshot and the account checks first (trade-restrictions.md
     * rule 1d, create-offer.md).
     */
    public CompletableFuture<BroadcastResult> publishAndAddOffer(String offerId) {
        return findOffer(offerId)
                .map(this::publishAndAddOffer)
                .orElseGet(() -> CompletableFuture.failedFuture(new RuntimeException("Offer not found. OfferID=" + offerId)));
    }

    // Without any gate, as publishAndAddOffer(String)
    public CompletableFuture<BroadcastResult> publishAndAddOffer(MuSigOffer offer) {
        return addAndPublish(offer, () -> myMuSigOffersService.addOffer(offer));
    }

    /**
     * Publishes a new own offer and checks newTradesAllowed again once the publish is done. MuSig may have started to
     * wind down after the caller's check, and its withdraw of the activated offers may have run before this publish.
     * In that case the offer is removed from the network again but stays activated, as the withdrawn offers do
     * (bisq-musig ADR-0008 D6). If the wind-down starts after this check, its withdraw finds the offer among the
     * activated ones.
     * <p>
     * The offer is in My offers while the publish is in flight. If it is deactivated or removed then, that removal from
     * the network can be sent before the publish reaches it, so the offer is removed again once the publish is done.
     */
    public CompletableFuture<BroadcastResult> publishAndAddOffer(MuSigOffer offer, BooleanSupplier newTradesAllowed) {
        return removeAgainIfNotOffered(offer, publishAndAddOffer(offer), newTradesAllowed);
    }

    /**
     * As {@link #publishAndAddOffer(MuSigOffer, BooleanSupplier)} for an offer with a trigger price, which is stored
     * together with the offer and never published. A trigger price which is met while the publish is in flight
     * deactivates the offer.
     *
     * @throws MuSigTriggerPriceException if the trigger price cannot be set (rule 11 of trigger-price.md). Nothing is
     *                                    added or published.
     */
    public CompletableFuture<BroadcastResult> publishAndAddOffer(MuSigOffer offer,
                                                                 PriceQuote triggerPrice,
                                                                 BooleanSupplier newTradesAllowed) {
        return removeAgainIfNotOffered(offer,
                addAndPublish(offer, () -> triggerPriceService.addOffer(offer, triggerPrice)),
                newTradesAllowed);
    }

    // Publish offer to network after it had been deactivated. A stored offer can break a rule of the offer message
    // (payment-methods.md, rule 5); building the message first keeps such an offer deactivated, so that a refused
    // activation does not leave an activated offer which every republish fails for. For the same reason a publish
    // which fails, at once or later, puts a deactivated offer back to deactivated. If a part of a failed publish
    // reached the network, the maker refuses takes of the deactivated offer and the entry expires with its TTL, as
    // deactivated offers are not republished.
    // The first statement refuses an offer whose trigger price is met (rule 17 of trigger-price.md), the second one an
    // offer backed by an account which cannot go to the peer (create-offer.md, "Accounts which cannot go to the
    // peer"); both change nothing.
    // The flip checks the trigger price again under the lock of its evaluation: a price which meets it after the first
    // check is either evaluated before the flip, which then refuses, or after it, when the evaluation finds the offer
    // activated and deactivates it. The flip also refuses an offer which was removed after the first check, so nothing
    // is published for it; the returned future fails. A deactivation, by the trigger price or the maker, or a removal
    // after the flip can send its removal while the publish is in flight, so the publish could reach the network after
    // it; the offer is removed again once the publish is done, when it is no longer among the activated offers.
    // Only the trigger price and the account rule are checked here; MuSigService.activateOffer is the entry with the
    // publish gates.
    public CompletableFuture<BroadcastResult> activateOffer(MuSigOffer offer) {
        if (triggerPriceService.isTriggerPriceMet(offer)) {
            throw new MuSigTriggerPriceMetException(offer.getId());
        }
        verifyAccountsCanBeSharedWithPeer(offer);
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
        return publishToNetwork(offer).whenComplete((result, throwable) -> {
            if (throwable != null && wasDeactivated) {
                myMuSigOffersService.deactivateOffer(offer);
                log.warn("Activating my MuSig offer failed, it stays deactivated. offerId={}, error={}",
                        offer.getId(), ExceptionUtil.getRootCauseMessage(throwable));
            } else if (throwable == null && !myMuSigOffersService.isActivated(offer)) {
                removeFromNetworkAndLogFailure(offer);
            } else if (throwable == null) {
                // The offer is on the network again, so a later refusal at the republish removes it again
                offerIdsRemovedAtRefusedRepublish.remove(offer.getId());
                offerIdsOfFailedRemovalAtRefusedRepublish.remove(offer.getId());
            }
        });
    }

    /**
     * Activates an own offer and checks newTradesAllowed again once the publish is done, for the same wind-down race
     * as {@link #publishAndAddOffer(MuSigOffer, BooleanSupplier)}: the offer is removed from the network again and
     * stays activated (ADR-0008 D6). It applies the trigger price guard and the account rule only;
     * MuSigService.activateOffer is the entry which also applies the publish gates.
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

    /**
     * Whether every account which an account option of the offer resolves to can go to the trade peer
     * ({@link AccountUtils#canShareWithPeer}). The maker sends the account payload of the take's payment method to the
     * taker, so an offer with an account which cannot go to the peer is not published. An option which resolves to no
     * account has nothing to send and is left to the account check of the activation and of the take.
     */
    public boolean canShareAccountsWithPeer(MuSigOffer offer) {
        return OfferOptionUtil.findAccountOptions(offer.getOfferOptions()).stream()
                .map(accountOption -> OfferOptionUtil.findAccountFromSaltedAccountId(
                        accountService.getAccounts(accountOption.getPaymentMethod()),
                        accountOption.getSaltedAccountId(),
                        offer.getId()))
                .flatMap(Optional::stream)
                .allMatch(account -> AccountUtils.canShareWithPeer(account.getAccountPayload()));
    }

    public void republishMyOffers() {
        // No caller sees the result of the periodic republish, so a failure is logged here. A publish can throw before
        // it returns its future, for example for a stored fixed price which is not canonical; thenCompose turns that
        // into a failed future, so that the other offers are still published.
        // An offer refused by the account rule may still be on the network from an earlier publish, for example by a
        // build before the rule. Takers would see it until its TTL ends and every take fails at the maker, so the first
        // refusal by that rule since the last successful republish also sends a removal, whatever failed before it. A
        // removal which fails or reaches no peer is sent again at the next refused republish. A failure of another
        // cause, for example a failed broadcast, does not withdraw the offer. The offer stays activated in My offers,
        // where the maker sees why.
        myMuSigOffersService.getActivatedOffers().forEach(offer -> CompletableFuture.completedFuture(offer)
                .thenCompose(this::republishOffer)
                .whenComplete((result, throwable) -> {
                    String offerId = offer.getId();
                    if (throwable == null) {
                        offerIdsOfFailedRepublish.remove(offerId);
                        offerIdsRemovedAtRefusedRepublish.remove(offerId);
                        offerIdsOfFailedRemovalAtRefusedRepublish.remove(offerId);
                        return;
                    }
                    if (offerIdsOfFailedRepublish.add(offerId)) {
                        log.warn("Republishing my MuSig offer failed. offerId={}, error={}",
                                offerId, ExceptionUtil.getRootCauseMessage(throwable));
                    } else {
                        log.debug("Republishing my MuSig offer failed again. offerId={}, error={}",
                                offerId, ExceptionUtil.getRootCauseMessage(throwable));
                    }
                    if (ExceptionUtil.getRootCause(throwable) instanceof MuSigOfferAccountNotShareableException
                            && offerIdsRemovedAtRefusedRepublish.add(offerId)) {
                        removeRefusedOfferFromNetwork(offer);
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

    // Once the offer is in My offers, a failure of the broadcast is reported only through the future, so that a caller
    // can tell "nothing added" (an exception) from "added, not published" (a failed future).
    // The publish of a new own offer passes here, so the account rule is checked here first: such an offer is neither
    // added nor broadcast. The republish of the scheduler and of the start (republishOffer) and the activation check
    // the rule themselves.
    private CompletableFuture<BroadcastResult> addAndPublish(MuSigOffer offer, Runnable addOffer) {
        verifyAccountsCanBeSharedWithPeer(offer);
        addOffer.run();
        return publishToNetwork(offer);
    }

    // The republish works on a snapshot of the activated offers, which are in My offers already. An add would bring
    // back an offer which the maker removed meanwhile, without its trigger price, which the removal deleted. An offer
    // removed or deactivated while the publish is in flight is removed from the network again once it is done.
    private CompletableFuture<BroadcastResult> republishOffer(MuSigOffer offer) {
        verifyAccountsCanBeSharedWithPeer(offer);
        return removeAgainIfNotOffered(offer, publishToNetwork(offer), () -> true);
    }

    private void verifyAccountsCanBeSharedWithPeer(MuSigOffer offer) {
        if (!canShareAccountsWithPeer(offer)) {
            throw new MuSigOfferAccountNotShareableException(offer.getId());
        }
    }

    // The first republish after a start can run before the node has peers, and a broadcast reaches no peer then; a
    // removal can also fail. In both cases the offer id leaves the set, so the next refused republish sends the removal
    // again. A successful republish clears the id too, which ends the removals.
    private void removeRefusedOfferFromNetwork(MuSigOffer offer) {
        String offerId = offer.getId();
        removeFromNetwork(offer)
                .thenCompose(MuSigOfferService::countPeersReached)
                .whenComplete((numPeersReached, throwable) -> {
                    if (throwable == null && numPeersReached > 0) {
                        offerIdsOfFailedRemovalAtRefusedRepublish.remove(offerId);
                        return;
                    }
                    offerIdsRemovedAtRefusedRepublish.remove(offerId);
                    if (throwable == null) {
                        log.info("The removal of my refused MuSig offer reached no peer. It is sent again at the next "
                                + "refused republish. offerId={}", offerId);
                    } else if (offerIdsOfFailedRemovalAtRefusedRepublish.add(offerId)) {
                        log.warn("Removing my refused MuSig offer from the network failed. It is sent again at the "
                                        + "next refused republish. offerId={}, error={}",
                                offerId, ExceptionUtil.getRootCauseMessage(throwable));
                    } else {
                        log.debug("Removing my refused MuSig offer from the network failed again. offerId={}, error={}",
                                offerId, ExceptionUtil.getRootCauseMessage(throwable));
                    }
                });
    }

    // A broadcast which times out or fails on one transport counts as no peer reached there
    private static CompletableFuture<Integer> countPeersReached(BroadcastResult broadcastResult) {
        return CompletableFutureUtils.allOf(broadcastResult.stream()
                        .map(future -> future.handle((result, throwable) -> result == null ? 0 : result.getNumSuccess())))
                .thenApply(numPeersPerTransport -> numPeersPerTransport.stream().mapToInt(Integer::intValue).sum());
    }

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

    // A publish can throw before it returns a future. It then gives a failed future, as the step before it, which added
    // or activated the offer, happened
    private CompletableFuture<BroadcastResult> publishToNetwork(MuSigOffer offer) {
        try {
            return muSigOfferbookService.publishToNetwork(offer);
        } catch (RuntimeException e) {
            return CompletableFuture.failedFuture(e);
        }
    }

    private CompletableFuture<BroadcastResult> removeAgainIfNotOffered(MuSigOffer offer,
                                                                       CompletableFuture<BroadcastResult> publish,
                                                                       BooleanSupplier newTradesAllowed) {
        return publish.whenComplete((result, throwable) -> {
            if (!newTradesAllowed.getAsBoolean() || !myMuSigOffersService.isActivated(offer)) {
                removeFromNetworkAndLogFailure(offer);
            }
        });
    }

    private CompletableFuture<BroadcastResult> removeFromNetworkAndLogFailure(MuSigOffer offer) {
        return logRemoveFailure(offer, removeFromNetwork(offer));
    }

    // A removal can throw before it returns a future. It then gives a failed future, so that the step before it, which
    // happened, does not throw: a deactivation or removal of My offers, or a publish in whose completion it runs
    private CompletableFuture<BroadcastResult> removeFromNetwork(MuSigOffer offer) {
        try {
            return muSigOfferbookService.removeFromNetwork(offer);
        } catch (RuntimeException e) {
            return CompletableFuture.failedFuture(e);
        }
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
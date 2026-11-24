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

import bisq.common.application.Service;
import bisq.common.monetary.PriceQuote;
import bisq.common.observable.collection.ReadOnlyObservableSet;
import bisq.persistence.DbSubDirectory;
import bisq.persistence.Persistence;
import bisq.persistence.PersistenceService;
import bisq.persistence.WriteWithoutDropPersistenceClient;
import lombok.Getter;
import lombok.extern.slf4j.Slf4j;

import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;

// Without drop, so that no change of the own offers waits for a later change or the shutdown to reach the disk
// (docs/specifications/persistence/store-write-results.md, "Own MuSig offers store")
@Slf4j
public class MyMuSigOffersService extends WriteWithoutDropPersistenceClient<MyMuSigOffersStore> implements Service {
    @Getter
    private final MyMuSigOffersStore persistableStore = new MyMuSigOffersStore();
    @Getter
    private final Persistence<MyMuSigOffersStore> persistence;

    public MyMuSigOffersService(PersistenceService persistenceService) {
        persistence = persistenceService.getOrCreatePersistence(this, DbSubDirectory.PRIVATE, persistableStore);
    }


    /* --------------------------------------------------------------------- */
    // API
    /* --------------------------------------------------------------------- */

    public synchronized void addOffer(MuSigOffer offer) {
        persistableStore.addOffer(offer);
        persist();
    }

    /**
     * Adds an own offer together with its trigger price, so that the offer is never in My offers without it.
     *
     * @throws IllegalArgumentException if the trigger price is not one of rule 9 of trigger-price.md. Nothing is added.
     */
    public synchronized void addOffer(MuSigOffer offer, PriceQuote triggerPrice) {
        persistableStore.addOffer(offer, triggerPrice);
        persist();
    }

    public synchronized void removeOffer(MuSigOffer offer) {
        persistableStore.removeOffer(offer);
        persistAtOnce();
    }

    /**
     * Activates an own offer. Returns false and changes nothing when the offer is not one of the own offers, for
     * example because it was removed meanwhile.
     */
    public synchronized boolean activateOffer(MuSigOffer offer) {
        boolean activated = persistableStore.activateOffer(offer);
        if (activated) {
            persist();
        }
        return activated;
    }

    public synchronized void deactivateOffer(MuSigOffer offer) {
        persistableStore.deactivateOffer(offer);
        persistAtOnce();
    }

    /**
     * Stores the trigger price of an own offer (trigger-price.md rules 8 to 10). Returns false and stores nothing when
     * the offer is not one of the own offers, has a fixed price, or the price is of another market or not positive.
     * The trigger price is never published.
     */
    public synchronized boolean setTriggerPrice(MuSigOffer offer, PriceQuote triggerPrice) {
        boolean stored = persistableStore.setTriggerPrice(offer, triggerPrice);
        if (stored) {
            persist();
        }
        return stored;
    }

    public synchronized void clearTriggerPrice(MuSigOffer offer) {
        if (persistableStore.clearTriggerPrice(offer)) {
            persist();
        }
    }

    public Optional<PriceQuote> findTriggerPrice(String offerId) {
        return persistableStore.findTriggerPrice(offerId);
    }

    public Set<MuSigOffer> getOffers() {
        return persistableStore.getOffers();
    }

    public synchronized Set<MuSigOffer> getActivatedOffers() {
        return persistableStore.getActivatedOffers();
    }

    // The observers of both sets run on the thread which changes the set, under the lock of this service. An activation
    // and the add of an offer with a trigger price also hold the store lock and the lock of the trigger price evaluation,
    // a removal the store lock, and a deactivation by the trigger price the lock of its evaluation. An observer must not
    // block or call into the activation or the trigger price; a screen hands off to the UI thread.
    // The load of the persisted store changes the sets under the store lock only, before anything observes them.
    public ReadOnlyObservableSet<MuSigOffer> getObservableOffers() {
        return persistableStore.getOffersAsObservableSet();
    }

    // A removed offer is also added here (MyMuSigOffersStore.removeOffer), so an id without an offer is not a row.
    public ReadOnlyObservableSet<String> getObservableDeactivatedOfferIds() {
        return persistableStore.getDeactivatedOfferIdsAsObservableSet();
    }

    public boolean isDeactivated(MuSigOffer offer) {
        return persistableStore.getDeactivatedOfferIds().contains(offer.getId());
    }

    // Takes no lock, so that the completion of a publish can call it
    public boolean isActivated(MuSigOffer offer) {
        return getOffers().contains(offer) && !isDeactivated(offer);
    }

    public Optional<MuSigOffer> findOffer(String offerId) {
        return getOffers().stream()
                .filter(offer -> offer.getId().equals(offerId))
                .findAny();
    }

    // A deactivation and a removal reduce the exposure of the maker. A lost one would publish the offer again at the
    // next start (rule 9 of offer/mu-sig/trigger-price.md), so they do not wait for the write interval of persist().
    // The ordered write keeps them in order with the writes of persist() and the write at shutdown. A failed copy or
    // write is handed to persist(), which keeps the state as unsaved and logs a failed copy. It does not wait for the
    // write, as the callers hold the lock of this service and can hold the lock of the trigger price evaluation.
    private void persistAtOnce() {
        CompletableFuture<MyMuSigOffersStore> write;
        try {
            write = persistOrdered();
        } catch (RuntimeException e) {
            persist();
            return;
        }
        write.whenComplete((written, throwable) -> {
            if (throwable != null) {
                persist();
            }
        });
    }

    // A claim authorizes one take without consuming the offer; active MuSig offers support
    // multiple trades until the maker deactivates or removes them.
    public synchronized Optional<MuSigOffer> claimActivatedOffer(String offerId) {
        return getActivatedOffers().stream()
                .filter(offer -> offer.getId().equals(offerId))
                .findAny();
    }
}

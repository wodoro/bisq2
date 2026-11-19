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
import bisq.common.observable.Pin;
import bisq.common.observable.collection.CollectionObserver;
import bisq.common.observable.collection.ReadOnlyObservableSet;
import bisq.common.observable.map.HashMapObserver;
import bisq.common.observable.map.ReadOnlyObservableMap;
import bisq.desktop.main.content.mu_sig.offer.MuSigOfferListItem;
import bisq.offer.mu_sig.MuSigOffer;
import bisq.user.profile.UserProfile;
import lombok.extern.slf4j.Slf4j;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Predicate;

/**
 * The offer items of the offerbook. An offer whose maker profile is not known yet waits until the profile arrives
 * and is listed then. Runs on the UI thread, except {@link #waitsForMaker}, which the profile observer asks on the
 * thread that added the profile.
 * <p>
 * The observers post their updates to the UI thread, so an update can run after {@link #deactivate}. It is dropped:
 * the observers are gone, so a later removal of its offer would not be seen, and the next activation lists all
 * offers again.
 */
@Slf4j
final class MuSigOfferbookListing {
    private final List<MuSigOfferListItem> items;
    // Empty while the maker's profile is unknown
    private final Function<MuSigOffer, Optional<MuSigOfferListItem>> createItem;
    private final Predicate<String> isMakerKnown;
    private final Runnable onChange;
    private final Set<String> listedOfferIds = new HashSet<>();
    private final MuSigOffersOfUnknownMakers offersOfUnknownMakers = new MuSigOffersOfUnknownMakers();
    private final List<Pin> pins = new ArrayList<>();
    private boolean active;

    MuSigOfferbookListing(List<MuSigOfferListItem> items,
                          Function<MuSigOffer, Optional<MuSigOfferListItem>> createItem,
                          Predicate<String> isMakerKnown,
                          Runnable onChange) {
        this.items = items;
        this.createItem = createItem;
        this.isMakerKnown = isMakerKnown;
        this.onChange = onChange;
    }

    /**
     * Lists the offers and follows their changes and the arriving maker profiles. Both observers replay the current
     * entries at registration and post each update with {@code uiThread}.
     */
    void activate(ReadOnlyObservableSet<MuSigOffer> offers,
                  ReadOnlyObservableMap<String, UserProfile> userProfileById,
                  Consumer<Runnable> uiThread) {
        active = true;
        pins.add(offers.addObserver(new CollectionObserver<>() {
            @Override
            public void onAdded(MuSigOffer offer) {
                uiThread.accept(() -> add(offer));
            }

            @Override
            public void onRemoved(Object element) {
                if (element instanceof MuSigOffer offer) {
                    uiThread.accept(() -> remove(offer));
                }
            }

            @Override
            public void onCleared() {
                uiThread.accept(MuSigOfferbookListing.this::clear);
            }
        }));
        // Called on the thread which added the profile
        pins.add(userProfileById.addObserver(new HashMapObserver<>() {
            @Override
            public void put(String userProfileId, UserProfile userProfile) {
                if (waitsForMaker(userProfileId)) {
                    uiThread.accept(() -> onMakerKnown(userProfileId));
                }
            }
        }));
    }

    void add(MuSigOffer offer) {
        if (!active || listedOfferIds.contains(offer.getId()) || listUnlessMakerUnknown(offer)) {
            return;
        }
        offersOfUnknownMakers.addAndTakeIfMakerKnown(offer, isMakerKnown).forEach(this::listOrWait);
        onChange.run();
    }

    void onMakerKnown(String makerId) {
        if (!active) {
            return;
        }
        offersOfUnknownMakers.takeOffersOf(makerId).forEach(this::listOrWait);
    }

    boolean waitsForMaker(String makerId) {
        return offersOfUnknownMakers.hasOffersOf(makerId);
    }

    // Matched by currency codes, as the offer count of the market list
    long numWaitingOffersOf(Market market) {
        return offersOfUnknownMakers.count(offer -> {
            Market offerMarket = offer.getMarket();
            return offerMarket.getBaseCurrencyCode().equals(market.getBaseCurrencyCode())
                    && offerMarket.getQuoteCurrencyCode().equals(market.getQuoteCurrencyCode());
        });
    }

    void remove(MuSigOffer offer) {
        if (!active) {
            return;
        }
        offersOfUnknownMakers.remove(offer);
        String offerId = offer.getId();
        items.stream()
                .filter(item -> item.getOffer().getId().equals(offerId))
                .findAny()
                .ifPresent(item -> {
                    items.remove(item);
                    listedOfferIds.remove(offerId);
                    item.dispose();
                });
        onChange.run();
    }

    void clear() {
        if (!active) {
            return;
        }
        offersOfUnknownMakers.clear();
        items.forEach(MuSigOfferListItem::dispose);
        items.clear();
        listedOfferIds.clear();
        onChange.run();
    }

    void deactivate() {
        active = false;
        pins.forEach(Pin::unbind);
        pins.clear();
        items.forEach(MuSigOfferListItem::dispose);
        items.clear();
        listedOfferIds.clear();
        offersOfUnknownMakers.clear();
    }

    // Without a second lookup, so that an offer whose item stays empty waits instead of being tried again
    private void listOrWait(MuSigOffer offer) {
        if (!listedOfferIds.contains(offer.getId()) && !listUnlessMakerUnknown(offer)) {
            offersOfUnknownMakers.add(offer);
        }
    }

    // False if the offer waits for the profile of its maker
    private boolean listUnlessMakerUnknown(MuSigOffer offer) {
        Optional<MuSigOfferListItem> item;
        try {
            item = createItem.apply(offer);
        } catch (ArithmeticException e) {
            // The item formats the offer amounts at construction; an offer whose amounts overflow at the current
            // price is not listed instead of failing on the JavaFX thread.
            log.warn("Skipping offer {}: its amounts cannot be converted at the current market price",
                    offer.getId());
            return true;
        }
        if (item.isEmpty()) {
            return false;
        }
        items.add(item.get());
        listedOfferIds.add(offer.getId());
        onChange.run();
        return true;
    }
}

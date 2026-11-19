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
import bisq.common.observable.collection.ObservableSet;
import bisq.common.observable.map.ObservableHashMap;
import bisq.desktop.main.content.mu_sig.offer.MuSigOfferListItem;
import bisq.offer.mu_sig.MuSigOffer;
import bisq.user.profile.UserProfile;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

// BU-34, BU-39: the offerbook lists an offer once the profile of its maker is known
class MuSigOfferbookListingTest {
    private final List<MuSigOfferListItem> items = new ArrayList<>();
    private final Set<String> knownMakers = new HashSet<>();
    private final AtomicInteger numCreateCalls = new AtomicInteger();
    private final ObservableSet<MuSigOffer> offers = new ObservableSet<>();
    private final ObservableHashMap<String, UserProfile> userProfileById = new ObservableHashMap<>();
    // The posts of the observers to the UI thread, run by the test
    private final List<Runnable> uiThreadTasks = new ArrayList<>();
    private final MuSigOfferbookListing listing = new MuSigOfferbookListing(items,
            this::createItem,
            knownMakers::contains,
            () -> {
            });

    @BeforeEach
    void activate() {
        activate(listing);
    }

    @Test
    void anOfferOfAKnownMakerIsListedOnce() {
        knownMakers.add("maker-a");
        MuSigOffer offer = offer("offer-1", "maker-a");

        listing.add(offer);
        listing.add(offer);

        assertThat(listedOfferIds()).containsExactly("offer-1");
        assertThat(numCreateCalls).hasValue(1);
    }

    @Test
    void anOfferOfAnUnknownMakerIsListedWhenItsProfileArrives() {
        listing.add(offer("offer-1", "maker-a"));
        assertThat(items).isEmpty();
        assertThat(listing.waitsForMaker("maker-a")).isTrue();

        knownMakers.add("maker-a");
        listing.onMakerKnown("maker-a");

        assertThat(listedOfferIds()).containsExactly("offer-1");
        assertThat(listing.waitsForMaker("maker-a")).isFalse();
    }

    @Test
    void aProfileWhichArrivesListsTheWaitingOffersOfItsMakerOnly() {
        listing.add(offer("offer-1", "maker-a"));
        listing.add(offer("offer-2", "maker-b"));

        knownMakers.add("maker-a");
        listing.onMakerKnown("maker-a");

        assertThat(listedOfferIds()).containsExactly("offer-1");
        assertThat(listing.waitsForMaker("maker-b")).isTrue();
    }

    @Test
    void anOfferRemovedWhileWaitingIsNotListedWhenTheProfileArrives() {
        MuSigOffer offer = offer("offer-1", "maker-a");
        listing.add(offer);

        listing.remove(offer);
        knownMakers.add("maker-a");
        listing.onMakerKnown("maker-a");

        assertThat(items).isEmpty();
    }

    // The profile arrived after the lookup of the item but before the offer was added to the waiting offers
    @Test
    void aProfileWhichArrivesDuringTheAddListsTheOfferAtOnce() {
        MuSigOfferbookListing racingListing = new MuSigOfferbookListing(items,
                offer -> {
                    if (numCreateCalls.getAndIncrement() == 0) {
                        knownMakers.add(offer.getMakersUserProfileId());
                        return Optional.empty();
                    }
                    return createItem(offer);
                },
                knownMakers::contains,
                () -> {
                });

        activate(racingListing);
        racingListing.add(offer("offer-1", "maker-a"));

        assertThat(listedOfferIds()).containsExactly("offer-1");
        assertThat(racingListing.waitsForMaker("maker-a")).isFalse();
    }

    // The second lookup does not repeat forever when the item stays empty although the maker counts as known
    @Test
    void anOfferWhoseItemStaysEmptyWaitsInsteadOfBeingTriedAgain() {
        knownMakers.add("maker-a");
        MuSigOfferbookListing emptyListing = new MuSigOfferbookListing(items,
                offer -> {
                    numCreateCalls.incrementAndGet();
                    return Optional.empty();
                },
                knownMakers::contains,
                () -> {
                });

        activate(emptyListing);
        emptyListing.add(offer("offer-1", "maker-a"));

        assertThat(items).isEmpty();
        assertThat(numCreateCalls).hasValue(2);
        assertThat(emptyListing.waitsForMaker("maker-a")).isTrue();
    }

    @Test
    void anOfferWhoseAmountsCannotBeConvertedIsSkipped() {
        knownMakers.add("maker-a");
        MuSigOfferbookListing overflowListing = new MuSigOfferbookListing(items,
                offer -> {
                    throw new ArithmeticException("overflow");
                },
                knownMakers::contains,
                () -> {
                });

        activate(overflowListing);
        overflowListing.add(offer("offer-1", "maker-a"));

        assertThat(items).isEmpty();
        assertThat(overflowListing.waitsForMaker("maker-a")).isFalse();
    }

    @Test
    void aRemovedOfferIsNoLongerListedAndCanBeListedAgain() {
        knownMakers.add("maker-a");
        MuSigOffer offer = offer("offer-1", "maker-a");
        listing.add(offer);

        MuSigOfferListItem item = items.get(0);
        listing.remove(offer);
        assertThat(items).isEmpty();
        verify(item).dispose();

        listing.add(offer);
        assertThat(listedOfferIds()).containsExactly("offer-1");
    }

    @Test
    void clearRemovesTheListedAndTheWaitingOffers() {
        knownMakers.add("maker-a");
        listing.add(offer("offer-1", "maker-a"));
        listing.add(offer("offer-2", "maker-b"));

        MuSigOfferListItem item = items.get(0);
        listing.clear();

        verify(item).dispose();
        assertThat(items).isEmpty();
        assertThat(listing.waitsForMaker("maker-b")).isFalse();
    }

    @Test
    void deactivateDisposesTheItemsAndForgetsTheWaitingOffers() {
        knownMakers.add("maker-a");
        listing.add(offer("offer-1", "maker-a"));
        listing.add(offer("offer-2", "maker-b"));
        MuSigOfferListItem item = items.get(0);

        listing.deactivate();

        verify(item).dispose();
        assertThat(items).isEmpty();
        assertThat(listing.waitsForMaker("maker-b")).isFalse();
    }

    // The offer and profile observers post to the UI thread; a post which runs after the tab was left is dropped
    @Test
    void anUpdateWhichRunsAfterTheTabWasLeftIsDropped() {
        knownMakers.add("maker-a");
        MuSigOffer waiting = offer("offer-1", "maker-b");
        listing.add(waiting);
        listing.deactivate();

        listing.add(offer("offer-2", "maker-a"));
        knownMakers.add("maker-b");
        listing.onMakerKnown("maker-b");

        assertThat(items).isEmpty();
        assertThat(listing.waitsForMaker("maker-b")).isFalse();

        // The next activation lists the offers again
        activate(listing);
        listing.add(waiting);
        assertThat(listedOfferIds()).containsExactly("offer-1");
    }

    // The table says why the market list counts more offers than it shows
    @Test
    void theWaitingOffersAreCountedPerMarket() {
        Market usd = MarketRepository.getUSDBitcoinMarket();
        Market eur = MarketRepository.findAnyFiatMarketByMarketCodes("BTC/EUR").orElseThrow();
        AtomicInteger numChanges = new AtomicInteger();
        MuSigOfferbookListing countingListing = new MuSigOfferbookListing(items, this::createItem, knownMakers::contains,
                numChanges::incrementAndGet);
        activate(countingListing);
        MuSigOffer usdOffer = offer("offer-1", "maker-a");
        when(usdOffer.getMarket()).thenReturn(usd);
        MuSigOffer secondUsdOffer = offer("offer-2", "maker-b");
        when(secondUsdOffer.getMarket()).thenReturn(usd);
        MuSigOffer eurOffer = offer("offer-3", "maker-a");
        when(eurOffer.getMarket()).thenReturn(eur);

        countingListing.add(usdOffer);
        assertThat(numChanges).hasValue(1);
        countingListing.add(secondUsdOffer);
        countingListing.add(eurOffer);

        assertThat(countingListing.numWaitingOffersOf(usd)).isEqualTo(2);
        assertThat(countingListing.numWaitingOffersOf(eur)).isEqualTo(1);

        knownMakers.add("maker-a");
        countingListing.onMakerKnown("maker-a");
        assertThat(countingListing.numWaitingOffersOf(usd)).isEqualTo(1);
        assertThat(countingListing.numWaitingOffersOf(eur)).isZero();
    }

    // The registration of the observers in the offerbook
    @Test
    void theObserversListAnOfferOnceTheProfileOfItsMakerArrives() {
        offers.add(offer("offer-1", "maker-a"));
        runUiThreadTasks();
        assertThat(items).isEmpty();

        knownMakers.add("maker-a");
        userProfileById.put("maker-a", mock(UserProfile.class));
        runUiThreadTasks();

        assertThat(listedOfferIds()).containsExactly("offer-1");
    }

    @Test
    void theObserversListTheOffersWhichExistAtActivation() {
        listing.deactivate();
        MuSigOfferbookListing laterListing = new MuSigOfferbookListing(items, this::createItem, knownMakers::contains,
                () -> {
                });
        knownMakers.add("maker-a");
        offers.add(offer("offer-1", "maker-a"));
        offers.add(offer("offer-2", "maker-b"));

        activate(laterListing);
        runUiThreadTasks();

        assertThat(listedOfferIds()).containsExactly("offer-1");
        assertThat(laterListing.waitsForMaker("maker-b")).isTrue();
    }

    @Test
    void theObserversRemoveARemovedOfferAndClearTheList() {
        knownMakers.add("maker-a");
        MuSigOffer offer = offer("offer-1", "maker-a");
        offers.add(offer);
        offers.add(offer("offer-2", "maker-b"));
        runUiThreadTasks();

        offers.remove(offer);
        runUiThreadTasks();
        assertThat(items).isEmpty();

        offers.clear();
        runUiThreadTasks();
        assertThat(listing.waitsForMaker("maker-b")).isFalse();
    }

    @Test
    void deactivateRemovesTheObservers() {
        offers.add(offer("offer-1", "maker-a"));
        runUiThreadTasks();

        listing.deactivate();
        knownMakers.add("maker-a");
        offers.add(offer("offer-2", "maker-a"));

        assertThat(uiThreadTasks).isEmpty();
    }

    // The offer was added before deactivate, its post to the UI thread runs after it
    @Test
    void aPostWhichRunsAfterDeactivateIsDropped() {
        knownMakers.add("maker-a");
        offers.add(offer("offer-1", "maker-a"));

        listing.deactivate();
        runUiThreadTasks();

        assertThat(items).isEmpty();
    }

    private void activate(MuSigOfferbookListing listing) {
        listing.activate(offers, userProfileById, uiThreadTasks::add);
    }

    private void runUiThreadTasks() {
        List<Runnable> tasks = List.copyOf(uiThreadTasks);
        uiThreadTasks.clear();
        tasks.forEach(Runnable::run);
    }

    private Optional<MuSigOfferListItem> createItem(MuSigOffer offer) {
        numCreateCalls.incrementAndGet();
        if (!knownMakers.contains(offer.getMakersUserProfileId())) {
            return Optional.empty();
        }
        MuSigOfferListItem item = mock(MuSigOfferListItem.class);
        when(item.getOffer()).thenReturn(offer);
        return Optional.of(item);
    }

    private List<String> listedOfferIds() {
        return items.stream().map(item -> item.getOffer().getId()).toList();
    }

    private static MuSigOffer offer(String offerId, String makerId) {
        MuSigOffer offer = mock(MuSigOffer.class);
        when(offer.getId()).thenReturn(offerId);
        when(offer.getMakersUserProfileId()).thenReturn(makerId);
        return offer;
    }
}

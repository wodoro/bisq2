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

import bisq.offer.mu_sig.MuSigOffer;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Predicate;

/**
 * The offers of the offerbook which wait for the profile of their maker. Offer and profile are separate network data,
 * so an offer can arrive before the profile of its maker, and the offerbook lists it once the profile arrived. The
 * offerbook adds and takes offers on the UI thread; the profile observer asks from the network thread whether a maker
 * has waiting offers. Each change of the offers of a maker is one atomic step of the outer map, so an add cannot
 * write into the offers of a maker which a take has just removed.
 */
final class MuSigOffersOfUnknownMakers {
    private final Map<String, Map<String, MuSigOffer>> offersByMakerId = new ConcurrentHashMap<>();

    void add(MuSigOffer offer) {
        offersByMakerId.compute(offer.getMakersUserProfileId(), (makerId, offers) -> {
            Map<String, MuSigOffer> offersOfMaker = offers == null ? new HashMap<>() : offers;
            offersOfMaker.put(offer.getId(), offer);
            return offersOfMaker;
        });
    }

    /**
     * Adds an offer whose maker was not known at the lookup. The profile can arrive between that lookup and the add;
     * its observer then found nothing waiting. So the maker is checked again after the add, and if it is known now,
     * the waiting offers of the maker are returned to be listed.
     */
    List<MuSigOffer> addAndTakeIfMakerKnown(MuSigOffer offer, Predicate<String> isMakerKnown) {
        add(offer);
        String makerId = offer.getMakersUserProfileId();
        return isMakerKnown.test(makerId) ? takeOffersOf(makerId) : List.of();
    }

    void remove(MuSigOffer offer) {
        offersByMakerId.computeIfPresent(offer.getMakersUserProfileId(), (makerId, offers) -> {
            offers.remove(offer.getId());
            return offers.isEmpty() ? null : offers;
        });
    }

    boolean hasOffersOf(String makerId) {
        return offersByMakerId.containsKey(makerId);
    }

    // The waiting offers of the maker, which no longer wait
    List<MuSigOffer> takeOffersOf(String makerId) {
        Map<String, MuSigOffer> offers = offersByMakerId.remove(makerId);
        return offers == null ? List.of() : List.copyOf(offers.values());
    }

    // On the UI thread, which also makes every change of the inner maps
    long count(Predicate<MuSigOffer> filter) {
        return offersByMakerId.values().stream()
                .mapToLong(offers -> offers.values().stream().filter(filter).count())
                .sum();
    }

    void clear() {
        offersByMakerId.clear();
    }
}

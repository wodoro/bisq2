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
import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

// BU-34, BU-39: an offer which arrives before the profile of its maker is listed once the profile arrives
class MuSigOffersOfUnknownMakersTest {
    private final MuSigOffersOfUnknownMakers offersOfUnknownMakers = new MuSigOffersOfUnknownMakers();

    @Test
    void theOffersOfAMakerWaitUntilTheProfileArrivesAndAreTakenOnce() {
        MuSigOffer first = offer("offer-1", "maker-a");
        MuSigOffer second = offer("offer-2", "maker-a");
        MuSigOffer other = offer("offer-3", "maker-b");
        offersOfUnknownMakers.add(first);
        offersOfUnknownMakers.add(second);
        offersOfUnknownMakers.add(other);

        assertThat(offersOfUnknownMakers.hasOffersOf("maker-a")).isTrue();
        assertThat(offersOfUnknownMakers.takeOffersOf("maker-a")).containsExactlyInAnyOrder(first, second);
        assertThat(offersOfUnknownMakers.hasOffersOf("maker-a")).isFalse();
        assertThat(offersOfUnknownMakers.takeOffersOf("maker-a")).isEmpty();
        assertThat(offersOfUnknownMakers.hasOffersOf("maker-b")).isTrue();
    }

    // The profile arrived after the offerbook's lookup but before the add, so its observer found nothing waiting
    @Test
    void anOfferWhoseMakerArrivedDuringTheAddIsReturnedAtOnce() {
        MuSigOffer offer = offer("offer-1", "maker-a");

        assertThat(offersOfUnknownMakers.addAndTakeIfMakerKnown(offer, "maker-a"::equals)).containsExactly(offer);
        assertThat(offersOfUnknownMakers.hasOffersOf("maker-a")).isFalse();
    }

    @Test
    void anOfferOfAStillUnknownMakerWaits() {
        MuSigOffer offer = offer("offer-1", "maker-a");

        assertThat(offersOfUnknownMakers.addAndTakeIfMakerKnown(offer, makerId -> false)).isEmpty();
        assertThat(offersOfUnknownMakers.takeOffersOf("maker-a")).containsExactly(offer);
    }

    // An offer which was removed from the network before its maker's profile arrived is not listed
    @Test
    void aRemovedOfferNoLongerWaits() {
        MuSigOffer offer = offer("offer-1", "maker-a");
        offersOfUnknownMakers.add(offer);

        offersOfUnknownMakers.remove(offer);

        assertThat(offersOfUnknownMakers.hasOffersOf("maker-a")).isFalse();
        assertThat(offersOfUnknownMakers.takeOffersOf("maker-a")).isEmpty();
    }

    @Test
    void anOfferWhichArrivesAgainWaitsOnce() {
        offersOfUnknownMakers.add(offer("offer-1", "maker-a"));
        offersOfUnknownMakers.add(offer("offer-1", "maker-a"));

        assertThat(offersOfUnknownMakers.takeOffersOf("maker-a")).hasSize(1);
    }

    // An offer which is added while a take of its maker runs is either taken or still waits, never lost
    @Test
    void anOfferAddedDuringATakeIsTakenOrStillWaits() throws Exception {
        int numOffers = 2_000;
        List<MuSigOffer> offers = IntStream.range(0, numOffers)
                .mapToObj(i -> offer("offer-" + i, "maker-a"))
                .toList();
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService executor = Executors.newFixedThreadPool(2);
        try {
            Future<?> adder = executor.submit(() -> {
                start.await();
                offers.forEach(offersOfUnknownMakers::add);
                return null;
            });
            Future<Set<MuSigOffer>> taker = executor.submit(() -> {
                start.await();
                Set<MuSigOffer> taken = new HashSet<>();
                while (!adder.isDone()) {
                    taken.addAll(offersOfUnknownMakers.takeOffersOf("maker-a"));
                }
                return taken;
            });
            start.countDown();
            adder.get(10, TimeUnit.SECONDS);
            Set<MuSigOffer> taken = taker.get(10, TimeUnit.SECONDS);
            taken.addAll(offersOfUnknownMakers.takeOffersOf("maker-a"));

            assertThat(taken).containsExactlyInAnyOrderElementsOf(offers);
        } finally {
            executor.shutdownNow();
        }
    }

    private static MuSigOffer offer(String offerId, String makerId) {
        MuSigOffer offer = mock(MuSigOffer.class);
        when(offer.getId()).thenReturn(offerId);
        when(offer.getMakersUserProfileId()).thenReturn(makerId);
        return offer;
    }
}

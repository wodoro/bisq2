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

import bisq.common.monetary.PriceQuote;
import bisq.offer.Direction;
import bisq.offer.LockWaits;
import bisq.offer.price.spec.MarketPriceSpec;
import bisq.persistence.DbSubDirectory;
import bisq.persistence.Persistence;
import bisq.persistence.PersistenceService;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class MyMuSigOffersServiceTest {
    @Test
    void claimingDoesNotConsumeTheActivatedOffer() {
        MyMuSigOffersService service = createService();
        MuSigOffer offer = mock(MuSigOffer.class);
        when(offer.getId()).thenReturn("offer-id");
        service.addOffer(offer);

        assertThat(service.claimActivatedOffer("offer-id").orElseThrow()).isSameAs(offer);
        assertThat(service.claimActivatedOffer("offer-id").orElseThrow()).isSameAs(offer);
    }

    @Test
    void removedOfferCannotBeClaimed() {
        MyMuSigOffersService service = createService();
        MuSigOffer offer = mock(MuSigOffer.class);
        when(offer.getId()).thenReturn("offer-id");
        service.addOffer(offer);

        service.removeOffer(offer);

        assertThat(service.claimActivatedOffer("offer-id")).isEmpty();
    }

    // Rule 17: a removal can come between the first check of an activation and its flip
    @Test
    void aRemovedOfferIsNotActivated() {
        MyMuSigOffersService service = createService();
        MuSigOffer offer = mock(MuSigOffer.class);
        when(offer.getId()).thenReturn("offer-id");
        service.addOffer(offer);
        service.removeOffer(offer);

        assertThat(service.activateOffer(offer)).isFalse();

        assertThat(service.getActivatedOffers()).isEmpty();
        assertThat(service.isActivated(offer)).isFalse();
    }

    @Test
    void deactivationThatWinsTheStateLockPreventsClaim() throws Exception {
        MyMuSigOffersService service = createService();
        MuSigOffer offer = mock(MuSigOffer.class);
        when(offer.getId()).thenReturn("offer-id");
        service.addOffer(offer);

        CountDownLatch claimThreadStarted = new CountDownLatch(1);
        AtomicReference<Optional<MuSigOffer>> result = new AtomicReference<>();
        Thread claimThread = new Thread(() -> {
            claimThreadStarted.countDown();
            result.set(service.claimActivatedOffer("offer-id"));
        });

        synchronized (service) {
            claimThread.start();
            assertThat(claimThreadStarted.await(5, TimeUnit.SECONDS)).isTrue();
            LockWaits.awaitWaitingForLockOf(claimThread, Thread.currentThread());
            service.deactivateOffer(offer);
        }

        claimThread.join(TimeUnit.SECONDS.toMillis(5));
        assertThat(claimThread.isAlive()).isFalse();
        assertThat(result.get()).isEmpty();
    }

    // Rule 9: a deactivation reduces exposure, so it is written at once, also while another write runs. A lost
    // deactivation would publish the offer again at the next start
    @Test
    void aDeactivationIsWrittenAtOnceWhileAnotherWriteRuns() {
        Persistence<MyMuSigOffersStore> persistence = persistenceWithARunningFirstWrite();
        MyMuSigOffersService service = createService(persistence);
        MuSigOffer offer = mock(MuSigOffer.class);
        when(offer.getId()).thenReturn("offer-id");
        service.addOffer(offer);

        service.deactivateOffer(offer);

        MyMuSigOffersStore written = lastWrittenCopy(persistence, 2);
        assertThat(written.getOffers()).containsExactly(offer);
        assertThat(written.getDeactivatedOfferIds()).containsExactly("offer-id");
    }

    // After a crash there is no offer without its trigger price
    @Test
    void anOfferAddedWithATriggerPriceIsWrittenTogetherWithIt() {
        Persistence<MyMuSigOffersStore> persistence = persistenceWithARunningFirstWrite();
        MyMuSigOffersService service = createService(persistence);
        MuSigOffer offer = mock(MuSigOffer.class);
        PriceQuote triggerPrice = PriceQuote.fromFiatPrice(60_000, "USD");
        when(offer.getId()).thenReturn("offer-id");
        when(offer.getDirection()).thenReturn(Direction.SELL);
        when(offer.getMarket()).thenReturn(triggerPrice.getMarket());
        when(offer.getPriceSpec()).thenReturn(new MarketPriceSpec());

        service.addOffer(offer, triggerPrice);

        MyMuSigOffersStore written = lastWrittenCopy(persistence, 1);
        assertThat(written.getOffers()).containsExactly(offer);
        assertThat(written.findTriggerPrice("offer-id")).contains(triggerPrice);
    }

    @Test
    void aRemovalIsWrittenAtOnceWhileAnotherWriteRuns() {
        Persistence<MyMuSigOffersStore> persistence = persistenceWithARunningFirstWrite();
        MyMuSigOffersService service = createService(persistence);
        MuSigOffer offer = mock(MuSigOffer.class);
        when(offer.getId()).thenReturn("offer-id");
        service.addOffer(offer);

        service.removeOffer(offer);

        assertThat(lastWrittenCopy(persistence, 2).getOffers()).isEmpty();
    }

    // A failed ordered write is handed to the client, which writes the state again. The third write does not end, so
    // the client stays in a write whether its interval has passed or not
    @Test
    void aFailedWriteOfADeactivationIsWrittenAgain() {
        @SuppressWarnings("unchecked")
        Persistence<MyMuSigOffersStore> persistence = mock(Persistence.class);
        when(persistence.persistAsync(any(MyMuSigOffersStore.class)))
                .thenReturn(CompletableFuture.completedFuture(null),
                        CompletableFuture.failedFuture(new IllegalStateException("disk full")),
                        new CompletableFuture<>());
        MyMuSigOffersService service = createService(persistence);
        MuSigOffer offer = mock(MuSigOffer.class);
        when(offer.getId()).thenReturn("offer-id");
        service.addOffer(offer);
        assertThat(service.isWritePending()).isFalse();

        service.deactivateOffer(offer);

        assertThat(service.isWritePending()).isTrue();
    }

    // The first write does not end, so a write which waits for it or is dropped does not reach the persistence
    private static Persistence<MyMuSigOffersStore> persistenceWithARunningFirstWrite() {
        @SuppressWarnings("unchecked")
        Persistence<MyMuSigOffersStore> persistence = mock(Persistence.class);
        when(persistence.persistAsync(any(MyMuSigOffersStore.class)))
                .thenReturn(new CompletableFuture<>(), CompletableFuture.completedFuture(null));
        return persistence;
    }

    private static MyMuSigOffersStore lastWrittenCopy(Persistence<MyMuSigOffersStore> persistence, int expectedWrites) {
        ArgumentCaptor<MyMuSigOffersStore> written = ArgumentCaptor.forClass(MyMuSigOffersStore.class);
        verify(persistence, times(expectedWrites)).persistAsync(written.capture());
        List<MyMuSigOffersStore> copies = written.getAllValues();
        return copies.get(copies.size() - 1);
    }

    private static MyMuSigOffersService createService(Persistence<MyMuSigOffersStore> persistence) {
        PersistenceService persistenceService = mock(PersistenceService.class);
        when(persistenceService.getOrCreatePersistence(any(), eq(DbSubDirectory.PRIVATE),
                any(MyMuSigOffersStore.class)))
                .thenReturn(persistence);
        return new MyMuSigOffersService(persistenceService);
    }

    private static MyMuSigOffersService createService() {
        PersistenceService persistenceService = mock(PersistenceService.class);
        @SuppressWarnings("unchecked")
        Persistence<MyMuSigOffersStore> persistence = mock(Persistence.class);
        when(persistence.persistAsync(any(MyMuSigOffersStore.class)))
                .thenReturn(CompletableFuture.completedFuture(null));
        when(persistenceService.getOrCreatePersistence(any(), eq(DbSubDirectory.PRIVATE),
                any(MyMuSigOffersStore.class)))
                .thenReturn(persistence);
        return new MyMuSigOffersService(persistenceService);
    }
}

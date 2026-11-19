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

import bisq.network.p2p.services.data.BroadcastResult;
import bisq.persistence.DbSubDirectory;
import bisq.persistence.Persistence;
import bisq.persistence.PersistenceService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.concurrent.CompletableFuture;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

// ADR-0008 D6: a MuSig wind-down takes the own offers off the network but keeps them, so that they return when MuSig is
// available again.
class MuSigOfferServiceTest {
    private MuSigOfferbookService offerbookService;
    private MyMuSigOffersService myOffersService;
    private MuSigOfferService service;
    private MuSigOffer activeOffer;
    private MuSigOffer deactivatedOffer;

    @BeforeEach
    void setUp() {
        offerbookService = mock(MuSigOfferbookService.class);
        when(offerbookService.removeFromNetwork(any()))
                .thenReturn(CompletableFuture.completedFuture(mock(BroadcastResult.class)));
        when(offerbookService.publishToNetwork(any()))
                .thenReturn(CompletableFuture.completedFuture(mock(BroadcastResult.class)));
        myOffersService = createMyOffersService();
        activeOffer = offer("active-offer");
        deactivatedOffer = offer("deactivated-offer");
        myOffersService.addOffer(activeOffer);
        myOffersService.addOffer(deactivatedOffer);
        myOffersService.deactivateOffer(deactivatedOffer);
        service = new MuSigOfferService(offerbookService, myOffersService);
    }

    @Test
    void withdrawRemovesTheActivatedOffersFromTheNetworkAndKeepsThemActivated() {
        service.withdrawMyOffersFromNetwork().join();

        verify(offerbookService).removeFromNetwork(activeOffer);
        verify(offerbookService, never()).removeFromNetwork(deactivatedOffer);
        assertThat(myOffersService.getActivatedOffers()).containsExactly(activeOffer);
        assertThat(myOffersService.getOffers()).containsExactlyInAnyOrder(activeOffer, deactivatedOffer);
    }

    @Test
    void restorePublishesTheActivatedOffersAgain() {
        service.withdrawMyOffersFromNetwork().join();
        service.restoreMyOffersToNetwork();
        try {
            verify(offerbookService).publishToNetwork(activeOffer);
            verify(offerbookService, never()).publishToNetwork(deactivatedOffer);
        } finally {
            // Stops the republish scheduler which the restore started
            service.withdrawMyOffersFromNetwork().join();
        }
    }

    // The activation gate closed new trades and withdrew the activated offers while a new offer was published
    @Test
    void anOfferPublishedWhenNewTradesAreClosedIsRemovedFromTheNetworkAndStaysActivated() {
        MuSigOffer newOffer = offer("new-offer");

        service.publishAndAddOffer(newOffer, () -> false).join();

        verify(offerbookService).publishToNetwork(newOffer);
        verify(offerbookService).removeFromNetwork(newOffer);
        assertThat(myOffersService.getActivatedOffers()).contains(newOffer);
    }

    // The offer is in My offers then, so the create review must take the failure as a failed broadcast, not as a
    // refused publish which the user may try again
    @Test
    void aBroadcastWhichThrowsAfterTheOfferWasAddedFailsTheFuture() {
        MuSigOffer newOffer = offer("new-offer");
        when(offerbookService.publishToNetwork(newOffer)).thenThrow(new IllegalStateException("not connected"));

        CompletableFuture<BroadcastResult> publish = service.publishAndAddOffer(newOffer, () -> true);

        assertThat(publish).isCompletedExceptionally();
        assertThat(myOffersService.getActivatedOffers()).contains(newOffer);
    }

    @Test
    void anOfferPublishedWhileNewTradesAreAllowedStaysOnTheNetwork() {
        MuSigOffer newOffer = offer("new-offer");

        service.publishAndAddOffer(newOffer, () -> true).join();

        verify(offerbookService).publishToNetwork(newOffer);
        verify(offerbookService, never()).removeFromNetwork(newOffer);
        assertThat(myOffersService.getActivatedOffers()).contains(newOffer);
    }

    private static MuSigOffer offer(String id) {
        MuSigOffer offer = mock(MuSigOffer.class);
        when(offer.getId()).thenReturn(id);
        return offer;
    }

    private static MyMuSigOffersService createMyOffersService() {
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

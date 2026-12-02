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
import bisq.bonded_roles.market_price.MarketPriceService;
import bisq.common.observable.collection.CollectionObserver;
import bisq.network.p2p.services.data.BroadcastResult;
import bisq.persistence.DbSubDirectory;
import bisq.persistence.Persistence;
import bisq.persistence.PersistenceService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.description;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

// bisq-musig ADR-0008 D6: a MuSig wind-down takes the own offers off the network but keeps them, so that they return
// when MuSig is available again.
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
        service = new MuSigOfferService(offerbookService, myOffersService, mock(MarketPriceService.class),
                mock(AccountService.class));
    }

    @Test
    void withdrawRemovesTheActivatedOffersFromTheNetworkAndKeepsThemActivated() {
        service.withdrawMyOffersFromNetwork().join();

        verify(offerbookService).removeFromNetwork(activeOffer);
        verify(offerbookService, never()).removeFromNetwork(deactivatedOffer);
        assertThat(myOffersService.getActivatedOffers()).containsExactly(activeOffer);
        assertThat(myOffersService.getOffers()).containsExactlyInAnyOrder(activeOffer, deactivatedOffer);
    }

    // The republish works on a snapshot of the activated offers. An offer which the maker removes while the republish
    // runs must stay removed: an add would bring it back to My offers, without the trigger price, which the removal
    // deleted. Each publish removes the other offer, so whichever comes second was removed before its publish.
    @Test
    void aRepublishDoesNotAddAnOfferRemovedMeanwhile() {
        MuSigOffer otherOffer = offer("other-offer");
        myOffersService.addOffer(otherOffer);
        doAnswer(invocation -> {
            service.removeOffer(otherOffer);
            return CompletableFuture.completedFuture(mock(BroadcastResult.class));
        }).when(offerbookService).publishToNetwork(activeOffer);
        doAnswer(invocation -> {
            service.removeOffer(activeOffer);
            return CompletableFuture.completedFuture(mock(BroadcastResult.class));
        }).when(offerbookService).publishToNetwork(otherOffer);

        service.republishMyOffers();

        assertThat(myOffersService.getOffers()).containsExactly(deactivatedOffer);
        for (MuSigOffer offer : List.of(activeOffer, otherOffer)) {
            InOrder inOrder = inOrder(offerbookService);
            inOrder.verify(offerbookService).publishToNetwork(offer);
            inOrder.verify(offerbookService, atLeastOnce()).removeFromNetwork(offer);
        }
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

    // The removal of the deactivation or of the offer can reach the network before the publish. A part of a failed publish
    // can reach it too.
    @Test
    void aNewOfferWhichIsDeactivatedOrRemovedWhileItsPublishIsInFlightIsRemovedAgainAfterThePublish() {
        Map<String, Consumer<MuSigOffer>> actions = new LinkedHashMap<>();
        actions.put("deactivated", offer -> service.deactivateOffer(offer).join());
        actions.put("removed", offer -> service.removeOffer(offer).join());
        Map<String, Consumer<CompletableFuture<BroadcastResult>>> outcomes = new LinkedHashMap<>();
        outcomes.put("published", publishing -> publishing.complete(mock(BroadcastResult.class)));
        outcomes.put("failed", publishing -> publishing.completeExceptionally(new IllegalStateException("not connected")));
        actions.forEach((actionName, action) -> outcomes.forEach((outcomeName, outcome) -> {
            String name = actionName + " and " + outcomeName;
            MuSigOffer newOffer = offer(actionName + "-" + outcomeName + "-new-offer");
            CompletableFuture<BroadcastResult> publishing = new CompletableFuture<>();
            when(offerbookService.publishToNetwork(newOffer)).thenReturn(publishing);
            CompletableFuture<BroadcastResult> publish = service.publishAndAddOffer(newOffer, () -> true);
            action.accept(newOffer);
            clearInvocations(offerbookService);

            outcome.accept(publishing);

            assertThat(publish).as(name).isDone();
            assertThat(publish.isCompletedExceptionally()).as(name).isEqualTo(outcomeName.equals("failed"));
            verify(offerbookService, description(name)).removeFromNetwork(newOffer);
            assertThat(myOffersService.getActivatedOffers()).as(name).containsExactly(activeOffer);
        }));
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

    // A failed publish must not leave an activated offer which every hourly republish fails for
    @Test
    void anActivationWhosePublishThrowsLeavesTheOfferDeactivated() {
        when(offerbookService.publishToNetwork(deactivatedOffer)).thenThrow(new IllegalStateException("not connected"));

        CompletableFuture<BroadcastResult> activate = service.activateOffer(deactivatedOffer);

        assertThat(activate).isCompletedExceptionally();
        assertThat(myOffersService.getActivatedOffers()).containsExactly(activeOffer);
    }

    @Test
    void anActivationWhosePublishFailsLaterLeavesTheOfferDeactivated() {
        CompletableFuture<BroadcastResult> publish = new CompletableFuture<>();
        when(offerbookService.publishToNetwork(deactivatedOffer)).thenReturn(publish);

        CompletableFuture<BroadcastResult> activate = service.activateOffer(deactivatedOffer);
        assertThat(myOffersService.getActivatedOffers()).contains(deactivatedOffer);
        publish.completeExceptionally(new IllegalStateException("No identity found"));

        assertThat(activate).isCompletedExceptionally();
        assertThat(myOffersService.getActivatedOffers()).containsExactly(activeOffer);
    }

    // An activation of an offer which is activated already only publishes it again; its failure keeps the offer
    // activated, as the republish does
    @Test
    void aFailedPublishOfAnActivatedOfferKeepsItActivated() {
        when(offerbookService.publishToNetwork(activeOffer)).thenThrow(new IllegalStateException("not connected"));

        CompletableFuture<BroadcastResult> activate = service.activateOffer(activeOffer);

        assertThat(activate).isCompletedExceptionally();
        assertThat(myOffersService.getActivatedOffers()).containsExactly(activeOffer);
    }

    // A removal sent while the publish of the activation is in flight could reach the network before the publish
    @Test
    void anOfferRemovedWhileThePublishOfItsActivationIsInFlightIsRemovedAgainAfterThePublish() {
        CompletableFuture<BroadcastResult> publish = new CompletableFuture<>();
        when(offerbookService.publishToNetwork(deactivatedOffer)).thenReturn(publish);
        CompletableFuture<BroadcastResult> activate = service.activateOffer(deactivatedOffer);
        service.removeOffer(deactivatedOffer).join();
        clearInvocations(offerbookService);

        publish.complete(mock(BroadcastResult.class));

        assertThat(activate.isCompletedExceptionally()).isFalse();
        verify(offerbookService).removeFromNetwork(deactivatedOffer);
        assertThat(myOffersService.getOffers()).containsExactly(activeOffer);
    }

    // Rule 17: a removal after the first check of the activation and before its flip. The flip must not activate the
    // removed offer, and nothing may be published, as no removal would follow that publish
    @Test
    void anOfferRemovedBeforeTheFlipOfItsActivationIsNotPublished() {
        MyMuSigOffersService spiedOffers = spy(myOffersService);
        MuSigOfferService offerService = new MuSigOfferService(offerbookService, spiedOffers,
                mock(MarketPriceService.class), mock(AccountService.class));
        doAnswer(invocation -> {
            offerService.removeOffer(deactivatedOffer).join();
            return invocation.callRealMethod();
        }).when(spiedOffers).activateOffer(deactivatedOffer);

        CompletableFuture<BroadcastResult> activate = offerService.activateOffer(deactivatedOffer);

        assertThat(activate).isCompletedExceptionally();
        verify(offerbookService, never()).publishToNetwork(deactivatedOffer);
        assertThat(spiedOffers.getActivatedOffers()).containsExactly(activeOffer);
        assertThat(spiedOffers.getOffers()).containsExactly(activeOffer);
    }

    // Rule 17: the removal again after the publish is decided by "not among the activated offers", not by the id which
    // a removal also adds to the deactivated ids. The spy hides that id, so only the missing offer can decide
    @Test
    void anOfferRemovedWhileThePublishIsInFlightIsRemovedAgainAlsoWithoutItsDeactivatedId() {
        MyMuSigOffersService spiedOffers = spy(myOffersService);
        MuSigOfferService offerService = new MuSigOfferService(offerbookService, spiedOffers,
                mock(MarketPriceService.class), mock(AccountService.class));
        CompletableFuture<BroadcastResult> publish = new CompletableFuture<>();
        when(offerbookService.publishToNetwork(deactivatedOffer)).thenReturn(publish);
        CompletableFuture<BroadcastResult> activate = offerService.activateOffer(deactivatedOffer);
        offerService.removeOffer(deactivatedOffer).join();
        doReturn(false).when(spiedOffers).isDeactivated(deactivatedOffer);
        clearInvocations(offerbookService);

        publish.complete(mock(BroadcastResult.class));

        assertThat(activate.isCompletedExceptionally()).isFalse();
        verify(offerbookService).removeFromNetwork(deactivatedOffer);
    }

    // A throw of the deactivation then means that no removal was sent (the facade logs it so)
    @Test
    void aRemovalWhichThrowsAtOnceFailsTheFutureOfTheDeactivationInsteadOfThrowing() {
        when(offerbookService.removeFromNetwork(activeOffer)).thenThrow(new IllegalStateException("not connected"));

        CompletableFuture<BroadcastResult> deactivate = service.deactivateOffer(activeOffer);

        assertThat(deactivate).isCompletedExceptionally();
        assertThat(myOffersService.isDeactivated(activeOffer)).isTrue();
    }

    // The offer is removed from My offers, so the removal of the own offer must not throw
    @Test
    void aNetworkRemovalWhichThrowsAtOnceFailsTheFutureOfTheRemovalOfAnOwnOffer() {
        when(offerbookService.removeFromNetwork(activeOffer)).thenThrow(new IllegalStateException("not connected"));

        CompletableFuture<BroadcastResult> remove = service.removeOffer(activeOffer);

        assertThat(remove).isCompletedExceptionally();
        assertThat(myOffersService.getOffers()).containsExactly(deactivatedOffer);
    }

    @Test
    void deactivateThenActivateReturnsTheOfferToTheActivatedOffers() {
        service.deactivateOffer(activeOffer).join();
        assertThat(myOffersService.getActivatedOffers()).isEmpty();
        verify(offerbookService).removeFromNetwork(activeOffer);

        service.activateOffer(activeOffer).join();

        assertThat(myOffersService.getActivatedOffers()).containsExactly(activeOffer);
        verify(offerbookService).publishToNetwork(activeOffer);
    }

    // The activation gate closed new trades while a deactivated offer was activated
    @Test
    void anOfferActivatedWhenNewTradesAreClosedIsRemovedFromTheNetworkAndStaysActivated() {
        service.activateOffer(deactivatedOffer, () -> false).join();

        verify(offerbookService).publishToNetwork(deactivatedOffer);
        verify(offerbookService).removeFromNetwork(deactivatedOffer);
        assertThat(myOffersService.getActivatedOffers()).containsExactlyInAnyOrder(activeOffer, deactivatedOffer);
    }

    @Test
    void anOfferActivatedWhileNewTradesAreAllowedStaysOnTheNetwork() {
        service.activateOffer(deactivatedOffer, () -> true).join();

        verify(offerbookService).publishToNetwork(deactivatedOffer);
        verify(offerbookService, never()).removeFromNetwork(deactivatedOffer);
    }

    // The offerbook holds only what is on the network, so a deactivated own offer is found in My offers only
    @Test
    void findMyOfferFindsADeactivatedOfferWhichFindOfferDoesNotFind() {
        when(offerbookService.findOffer(anyString())).thenReturn(Optional.empty());

        assertThat(service.findOffer("deactivated-offer")).isEmpty();
        assertThat(service.findMyOffer("deactivated-offer")).contains(deactivatedOffer);
        assertThat(service.findMyOffer("unknown-offer")).isEmpty();
    }

    @Test
    void theObservableOfDeactivatedOfferIdsEmitsOnDeactivationAndActivation() {
        List<String> added = new ArrayList<>();
        List<String> removed = new ArrayList<>();
        myOffersService.getObservableDeactivatedOfferIds().addObserver(new CollectionObserver<>() {
            @Override
            public void onAdded(String element) {
                added.add(element);
            }

            @Override
            public void onRemoved(Object element) {
                removed.add((String) element);
            }

            @Override
            public void onCleared() {
            }
        });
        assertThat(added).containsExactly("deactivated-offer");

        service.deactivateOffer(activeOffer).join();
        service.activateOffer(activeOffer).join();

        assertThat(added).containsExactly("deactivated-offer", "active-offer");
        assertThat(removed).containsExactly("active-offer");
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

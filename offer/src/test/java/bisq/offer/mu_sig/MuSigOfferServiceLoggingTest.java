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
import bisq.persistence.DbSubDirectory;
import bisq.persistence.Persistence;
import bisq.persistence.PersistenceService;
import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Isolated;
import org.slf4j.LoggerFactory;

import java.util.concurrent.CompletableFuture;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

// The periodic republish of the own offers has no caller which sees its result (BT-37)
@Isolated("Captures the log of MuSigOfferService")
class MuSigOfferServiceLoggingTest {
    private final Logger serviceLogger = (Logger) LoggerFactory.getLogger(MuSigOfferService.class);
    private final ListAppender<ILoggingEvent> appender = new ListAppender<>();

    private MuSigOfferbookService offerbookService;
    private MyMuSigOffersService myOffersService;
    private MuSigOffer myOffer;
    private MuSigOfferService service;

    @BeforeEach
    void setUp() {
        appender.start();
        serviceLogger.addAppender(appender);
        offerbookService = mock(MuSigOfferbookService.class);
        myOffersService = createMyOffersService();
        myOffer = mock(MuSigOffer.class);
        when(myOffer.getId()).thenReturn("my-offer");
        myOffersService.addOffer(myOffer);
        service = new MuSigOfferService(offerbookService, myOffersService, mock(MarketPriceService.class),
                mock(AccountService.class));
    }

    @AfterEach
    void tearDown() {
        serviceLogger.detachAppender(appender);
        appender.stop();
    }

    @Test
    void aFailedRepublishOfAnOwnOfferIsLogged() {
        when(offerbookService.publishToNetwork(any())).thenReturn(CompletableFuture.failedFuture(
                new RuntimeException("No identity found for networkNodeId used in the muSigOffer")));

        service.republishMyOffers();

        assertThat(appender.list)
                .filteredOn(event -> event.getLevel() == Level.WARN)
                .extracting(ILoggingEvent::getFormattedMessage)
                .anySatisfy(message -> assertThat(message).contains("my-offer").contains("No identity found"));
    }

    // The offer message verifies the offer in its constructor, so a publish can throw before it returns its future
    @Test
    void anOfferWhosePublishThrowsDoesNotStopTheRepublishOfTheOtherOffers() {
        MuSigOffer otherOffer = mock(MuSigOffer.class);
        when(otherOffer.getId()).thenReturn("other-offer");
        myOffersService.addOffer(otherOffer);
        when(offerbookService.publishToNetwork(any())).thenReturn(CompletableFuture.completedFuture(null));
        doThrow(new IllegalArgumentException("Fixed price is not canonical"))
                .when(offerbookService).publishToNetwork(myOffer);

        service.republishMyOffers();

        verify(offerbookService).publishToNetwork(otherOffer);
        assertThat(appender.list)
                .filteredOn(event -> event.getLevel() == Level.WARN)
                .extracting(ILoggingEvent::getFormattedMessage)
                .anySatisfy(message -> assertThat(message).contains("my-offer").contains("not canonical"));
    }

    @Test
    void aSuccessfulRepublishLogsNoWarning() {
        when(offerbookService.publishToNetwork(any())).thenReturn(CompletableFuture.completedFuture(null));

        service.republishMyOffers();

        assertThat(appender.list).noneMatch(event -> event.getLevel() == Level.WARN);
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

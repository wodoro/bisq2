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

package bisq.trade.bisq_easy;

import bisq.bonded_roles.release.AppType;
import bisq.chat.bisq_easy.open_trades.BisqEasyOpenTradeChannelService;
import bisq.common.observable.Observable;
import bisq.common.observable.collection.ObservableSet;
import bisq.common.util.StringUtils;
import bisq.i18n.Res;
import bisq.identity.Identity;
import bisq.network.identity.NetworkId;
import bisq.offer.bisq_easy.BisqEasyOffer;
import bisq.account.payment_method.BitcoinPaymentRail;
import bisq.persistence.Persistence;
import bisq.trade.ServiceProvider;
import bisq.trade.bisq_easy.protocol.BisqEasyProtocol;
import bisq.trade.bisq_easy.protocol.messages.BisqEasyAccountDataMessage;
import bisq.trade.bisq_easy.protocol.messages.BisqEasyConfirmBtcSentMessage;
import bisq.trade.bisq_easy.protocol.messages.BisqEasyRejectTradeMessage;
import bisq.trade.protocol.messages.TradeMessage;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import static bisq.trade.StoreWriteWaits.awaitNoWritePending;
import static bisq.trade.bisq_easy.BisqEasyTradeTestData.QUOTE_AMOUNT;
import static bisq.trade.bisq_easy.BisqEasyTradeTestData.buyerAsTakerTrade;
import static bisq.trade.bisq_easy.BisqEasyTradeTestData.contract;
import static bisq.trade.bisq_easy.BisqEasyTradeTestData.identity;
import static bisq.trade.bisq_easy.BisqEasyTradeTestData.offer;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * The redaction of trade data also removes a queued account data message of the peer, which holds the payment account
 * data which the redaction removes from the trade (queued-trade-messages.md, "Redaction of trade data"; record BT-12).
 * The default of 90 days applies to a trade which never completed.
 */
class BisqEasyTradeRedactionTest {
    private static final long PAST_THE_BOUND = System.currentTimeMillis() - TimeUnit.DAYS.toMillis(100);

    private final List<BisqEasyTradeService> services = new ArrayList<>();
    private final Observable<Integer> numDaysAfterRedactingTradeData = new Observable<>(90);
    private NetworkId makerNetworkId;
    private NetworkId takerNetworkId;
    private Identity takerIdentity;
    private BisqEasyOffer offer;
    private Persistence<?> persistence;

    // The pass reads the redaction marker from the English bundle. The other tests of the module run without bundles,
    // so they are emptied again afterwards
    @BeforeAll
    static void loadBundles() {
        Res.setAndApplyLanguageTag("en");
    }

    @AfterAll
    static void emptyBundles() {
        Res.setLanguageTag("en-US");
        Res.setAndApplyBundleNames(List.of());
        Res.setBundleNames(Res.DEFAULT_BUNDLE_NAMES);
    }

    @BeforeEach
    void setUp() {
        Identity makerIdentity = identity("maker");
        makerNetworkId = makerIdentity.getNetworkId();
        takerIdentity = identity("taker");
        takerNetworkId = takerIdentity.getNetworkId();
        offer = offer("offer-id", makerNetworkId, QUOTE_AMOUNT);
    }

    @AfterEach
    void tearDown() {
        services.forEach(service -> service.shutdown().join());
    }

    @Test
    void anOpenTradePastTheBoundLosesItsQueuedAccountDataMessageAndIsWritten() {
        BisqEasyTrade trade = buyerTrade(PAST_THE_BOUND);
        assertThat(trade.getPaymentAccountData()).isEmpty();
        BisqEasyTradeService service = startServiceWith(trade);
        queue(service, trade, accountData(trade));
        clearInvocations(persistence);

        redact();

        assertThat(trade.getEventQueue()).isEmpty();
        verify(persistence).persistAsync(any());
    }

    @Test
    void theRedactionKeepsTheQueuedMessagesWithoutAccountData() {
        BisqEasyTrade trade = buyerTrade(PAST_THE_BOUND);
        BisqEasyTradeService service = startServiceWith(trade);
        BisqEasyRejectTradeMessage reject = new BisqEasyRejectTradeMessage(StringUtils.createUid(), trade.getId(),
                BisqEasyProtocol.VERSION, makerNetworkId, takerNetworkId);
        BisqEasyConfirmBtcSentMessage btcSent = new BisqEasyConfirmBtcSentMessage(StringUtils.createUid(),
                trade.getId(), BisqEasyProtocol.VERSION, makerNetworkId, takerNetworkId, Optional.empty());
        queue(service, trade, accountData(trade));
        queue(service, trade, reject);
        queue(service, trade, btcSent);

        redact();

        assertThat(trade.getEventQueue()).containsExactlyInAnyOrder(reject, btcSent);
    }

    @Test
    void aTradeInsideTheBoundKeepsItsQueuedAccountDataMessage() throws InterruptedException {
        BisqEasyTrade trade = buyerTrade(System.currentTimeMillis());
        BisqEasyTradeService service = startServiceWith(trade);
        BisqEasyAccountDataMessage accountData = accountData(trade);
        queue(service, trade, accountData);
        awaitNoWritePending(service);
        clearInvocations(persistence);

        redact();

        assertThat(trade.getEventQueue()).containsExactly(accountData);
        assertThat(service.isWritePending()).isFalse();
        verify(persistence, never()).persistAsync(any());
    }

    // Before, the pass skipped a trade whose data was empty or redacted, so it never reached the queued message
    @Test
    void aTradeWithRedactedDataStillLosesItsQueuedAccountDataMessage() {
        BisqEasyTrade trade = buyerTrade(PAST_THE_BOUND);
        trade.setPaymentAccountData(Optional.of(Res.get("data.redacted")));
        BisqEasyTradeService service = startServiceWith(trade);
        queue(service, trade, accountData(trade));

        redact();

        assertThat(trade.getEventQueue()).isEmpty();
    }

    @Test
    void aCompletedTradePastTheDateHasItsDataRedactedAsBefore() {
        BisqEasyTrade trade = buyerTrade(PAST_THE_BOUND);
        trade.setPaymentAccountData(Optional.of("account data of the peer"));
        trade.setTradeCompletedDate(Optional.of(PAST_THE_BOUND));

        // The start runs the pass
        startServiceWith(trade);

        assertThat(trade.getPaymentAccountData()).contains(Res.get("data.redacted"));
        verify(persistence, atLeastOnce()).persistAsync(any());
    }

    // The pass runs every hour; it writes the store only when it changed a trade
    @Test
    void aPassWhichChangesNothingDoesNotWriteTheStore() throws InterruptedException {
        BisqEasyTrade trade = buyerTrade(PAST_THE_BOUND);
        trade.setPaymentAccountData(Optional.of(Res.get("data.redacted")));
        BisqEasyTradeService service = startServiceWith(trade);
        awaitNoWritePending(service);
        clearInvocations(persistence);

        redact();

        assertThat(service.isWritePending()).isFalse();
        verify(persistence, never()).persistAsync(any());
    }

    private BisqEasyTrade buyerTrade(long takeOfferDate) {
        return buyerAsTakerTrade(contract(offer, takerNetworkId, Optional.empty(), BitcoinPaymentRail.MAIN_CHAIN,
                takeOfferDate), takerIdentity);
    }

    private BisqEasyAccountDataMessage accountData(BisqEasyTrade trade) {
        return new BisqEasyAccountDataMessage(StringUtils.createUid(), trade.getId(), BisqEasyProtocol.VERSION,
                makerNetworkId, takerNetworkId, "account data of the peer", offer);
    }

    // The trade is in INIT, which has no transition for these messages, so the protocol queues them
    private static void queue(BisqEasyTradeService service, BisqEasyTrade trade, TradeMessage message) {
        service.findProtocol(trade.getId()).orElseThrow().handle(message);
        assertThat(trade.getEventQueue()).contains(message);
    }

    // A change of the setting runs the pass, as the hourly scheduler does
    private void redact() {
        numDaysAfterRedactingTradeData.set(numDaysAfterRedactingTradeData.get() + 1);
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private BisqEasyTradeService startServiceWith(BisqEasyTrade storedTrade) {
        ServiceProvider serviceProvider = mock(ServiceProvider.class, RETURNS_DEEP_STUBS);
        when(serviceProvider.getBondedRolesService().getAlertService().getAuthorizedAlertDataSet())
                .thenReturn(new ObservableSet<>());
        BisqEasyOpenTradeChannelService channelService = mock(BisqEasyOpenTradeChannelService.class);
        when(serviceProvider.getChatService().getBisqEasyOpenTradeChannelService()).thenReturn(channelService);
        when(channelService.getChannels()).thenReturn(new ObservableSet<>());
        when(serviceProvider.getSettingsService().getNumDaysAfterRedactingTradeData())
                .thenReturn(numDaysAfterRedactingTradeData);
        persistence = mock(Persistence.class);
        when(persistence.persistAsync(any())).thenReturn(CompletableFuture.completedFuture(null));
        when(serviceProvider.getPersistenceService().getOrCreatePersistence(any(), any(), any()))
                .thenReturn((Persistence) persistence);
        BisqEasyTradeService service = new BisqEasyTradeService(serviceProvider, AppType.DESKTOP);
        services.add(service);
        service.getPersistableStore().addTrade(storedTrade);
        service.initialize().join();
        return service;
    }
}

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
import bisq.account.accounts.Account;
import bisq.account.accounts.AccountPayload;
import bisq.account.accounts.crypto.MoneroAccountPayload;
import bisq.account.payment_method.PaymentMethod;
import bisq.account.payment_method.crypto.CryptoPaymentMethod;
import bisq.account.payment_method.fiat.FiatPaymentMethod;
import bisq.account.payment_method.fiat.FiatPaymentRail;
import bisq.bonded_roles.market_price.MarketPriceService;
import bisq.common.market.MarketRepository;
import bisq.common.monetary.PriceQuote;
import bisq.common.network.Address;
import bisq.common.network.AddressByTransportTypeMap;
import bisq.common.network.TransportType;
import bisq.network.identity.NetworkId;
import bisq.network.p2p.services.data.BroadcastResult;
import bisq.offer.Direction;
import bisq.offer.amount.spec.QuoteSideFixedAmountSpec;
import bisq.offer.options.AccountOption;
import bisq.offer.options.CollateralOption;
import bisq.offer.options.OfferOptionUtil;
import bisq.offer.price.spec.MarketPriceSpec;
import bisq.persistence.DbSubDirectory;
import bisq.persistence.Persistence;
import bisq.persistence.PersistenceService;
import bisq.security.keys.KeyGeneration;
import bisq.security.keys.PubKey;
import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Isolated;
import org.slf4j.LoggerFactory;

import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

// BT-31: the whole account payload of the maker goes to the taker (MoneroPrivateViewKeyPeerExposureTest). An offer
// backed by an account whose payload cannot be shared (AccountUtils.canShareWithPeer: a Monero account with a stored
// private view key) is not published, republished or activated, and nothing reaches the network.
@Isolated("Captures the log of MuSigOfferService")
class MuSigOfferServiceAccountShareTest {
    private static final CryptoPaymentMethod XMR = new CryptoPaymentMethod("XMR");
    private static final FiatPaymentMethod ZELLE = FiatPaymentMethod.fromPaymentRail(FiatPaymentRail.ZELLE);
    private static final String ZELLE_ACCOUNT_ID = "zelle-account";
    private static final NetworkId MAKER_NETWORK_ID = new NetworkId(new AddressByTransportTypeMap(
            Map.of(TransportType.CLEAR, Address.from("127.0.0.1", 9999))),
            new PubKey(KeyGeneration.generateDefaultEcKeyPair().getPublic(), "maker"));
    private static final String KEY_ACCOUNT_ID = "monero-account-with-key";
    private static final String PLAIN_ACCOUNT_ID = "monero-account";
    private static final PriceQuote TRIGGER_PRICE = PriceQuote.fromAltCoinPrice(0.003, "XMR");

    private final MuSigOfferbookService offerbookService = mock(MuSigOfferbookService.class);
    private final AccountService accountService = mock(AccountService.class);
    private final Set<Account<? extends PaymentMethod<?>, ?>> moneroAccounts = new HashSet<>();
    private MyMuSigOffersService myOffersService;
    private MuSigOfferService service;

    @BeforeEach
    void setUp() {
        when(offerbookService.publishToNetwork(any()))
                .thenReturn(CompletableFuture.completedFuture(mock(BroadcastResult.class)));
        when(offerbookService.removeFromNetwork(any())).thenReturn(removalReaching(1));
        when(offerbookService.initialize()).thenReturn(CompletableFuture.completedFuture(true));
        moneroAccounts.add(moneroAccount(KEY_ACCOUNT_ID, Optional.of("viewkey")));
        moneroAccounts.add(moneroAccount(PLAIN_ACCOUNT_ID, Optional.empty()));
        when(accountService.getAccounts(XMR)).thenReturn(moneroAccounts);
        myOffersService = createMyOffersService();
        service = new MuSigOfferService(offerbookService, myOffersService,
                mock(MarketPriceService.class, RETURNS_DEEP_STUBS), accountService);
    }

    @Test
    void aPublishOfAnOfferWithAnAccountWhichCannotBeSharedIsRefusedBeforeItIsAdded() {
        MuSigOffer offer = offer("offer-1", KEY_ACCOUNT_ID);

        assertThatThrownBy(() -> service.publishAndAddOffer(offer, () -> true))
                .isInstanceOf(MuSigOfferAccountNotShareableException.class)
                .hasMessageContaining("offer-1");

        assertThat(myOffersService.getOffers()).isEmpty();
        verify(offerbookService, never()).publishToNetwork(any());
    }

    @Test
    void aPublishOfAnOfferWithATriggerPriceAndAnAccountWhichCannotBeSharedIsRefusedBeforeItIsAdded() {
        MuSigOffer offer = offer("offer-1", KEY_ACCOUNT_ID);

        assertThatThrownBy(() -> service.publishAndAddOffer(offer, TRIGGER_PRICE, () -> true))
                .isInstanceOf(MuSigOfferAccountNotShareableException.class)
                .hasMessageContaining("offer-1");

        assertThat(myOffersService.getOffers()).isEmpty();
        verify(offerbookService, never()).publishToNetwork(any());

        // The trigger price itself is no reason for a refusal
        MuSigOffer plain = offer("offer-2", PLAIN_ACCOUNT_ID);
        service.publishAndAddOffer(plain, TRIGGER_PRICE, () -> true).join();
        assertThat(myOffersService.getActivatedOffers()).containsExactly(plain);
        verify(offerbookService).publishToNetwork(plain);
    }

    @Test
    void aPublishOfAnOfferWithAnAccountWhichCanBeSharedGoesAhead() {
        MuSigOffer offer = offer("offer-1", PLAIN_ACCOUNT_ID);

        service.publishAndAddOffer(offer, () -> true).join();

        assertThat(myOffersService.getActivatedOffers()).containsExactly(offer);
        verify(offerbookService).publishToNetwork(offer);
    }

    // An option which resolves to no account has no payload to share; the activation refuses a missing account
    // (MuSigService.activateOffer) and the maker refuses its takes
    @Test
    void anAccountOptionWithoutAnAccountIsNotRefusedByThisRule() {
        MuSigOffer offer = offer("offer-1", "deleted-account");

        assertThat(service.canShareAccountsWithPeer(offer)).isTrue();
    }

    @Test
    void theRepublishSkipsAnOfferWithAnAccountWhichCannotBeSharedAndPublishesTheOthers() {
        MuSigOffer withKey = offer("offer-with-key", KEY_ACCOUNT_ID);
        MuSigOffer plain = offer("plain-offer", PLAIN_ACCOUNT_ID);
        myOffersService.addOffer(withKey);
        myOffersService.addOffer(plain);

        service.republishMyOffers();

        verify(offerbookService).publishToNetwork(plain);
        verify(offerbookService, never()).publishToNetwork(withKey);
        // It stays in My offers, where the maker sees why it is not published
        assertThat(myOffersService.getActivatedOffers()).containsExactlyInAnyOrder(withKey, plain);
    }

    // A copy from an earlier publish, for example by a build before the rule, would stay on the network until its TTL
    // ends, and every take of it would fail at the maker. The first refusal in a row removes it; the next ones do not
    // send the removal again.
    @Test
    void theFirstRefusedRepublishRemovesAnEarlierCopyOfTheOfferFromTheNetwork() {
        MuSigOffer withKey = offer("offer-with-key", KEY_ACCOUNT_ID);
        MuSigOffer plain = offer("plain-offer", PLAIN_ACCOUNT_ID);
        myOffersService.addOffer(withKey);
        myOffersService.addOffer(plain);

        service.republishMyOffers();
        service.republishMyOffers();

        verify(offerbookService, times(1)).removeFromNetwork(withKey);
        verify(offerbookService, never()).removeFromNetwork(plain);
        assertThat(myOffersService.getActivatedOffers()).containsExactlyInAnyOrder(withKey, plain);
    }

    // The removal belongs to the account refusal, not to the first failure of any cause: a republish which failed on
    // the network does not withdraw the offer, and an account refusal right after such a failure still removes it
    @Test
    void anAccountRefusalAfterARepublishWhichFailedForAnotherCauseRemovesTheOffer() {
        MuSigOffer offer = offer("offer-1", PLAIN_ACCOUNT_ID);
        myOffersService.addOffer(offer);
        when(offerbookService.publishToNetwork(offer))
                .thenReturn(CompletableFuture.failedFuture(new RuntimeException("network down")));

        service.republishMyOffers();
        verify(offerbookService, never()).removeFromNetwork(any());

        replaceMoneroAccount(PLAIN_ACCOUNT_ID, Optional.of("viewkey"));
        service.republishMyOffers();

        verify(offerbookService, times(1)).removeFromNetwork(offer);
    }

    // A successful republish ends the run of refusals, so the next refusal removes the offer again
    @Test
    void aRefusedRepublishAfterASuccessRemovesTheOfferAgain() {
        MuSigOffer offer = offer("offer-1", PLAIN_ACCOUNT_ID);
        myOffersService.addOffer(offer);

        replaceMoneroAccount(PLAIN_ACCOUNT_ID, Optional.of("viewkey"));
        service.republishMyOffers();
        replaceMoneroAccount(PLAIN_ACCOUNT_ID, Optional.empty());
        service.republishMyOffers();
        replaceMoneroAccount(PLAIN_ACCOUNT_ID, Optional.of("viewkey"));
        service.republishMyOffers();

        verify(offerbookService, times(2)).removeFromNetwork(offer);
        verify(offerbookService, times(1)).publishToNetwork(offer);
    }

    // A successful activation puts the offer on the network again, so a later refusal at the republish removes it
    // again, as after a successful republish
    @Test
    void aRefusedRepublishAfterASuccessfulActivationRemovesTheOfferAgain() {
        MuSigOffer offer = offer("offer-1", PLAIN_ACCOUNT_ID);
        myOffersService.addOffer(offer);

        replaceMoneroAccount(PLAIN_ACCOUNT_ID, Optional.of("viewkey"));
        service.republishMyOffers();
        // Deactivated in My offers only, so that the deactivation sends no removal of its own
        myOffersService.deactivateOffer(offer);
        replaceMoneroAccount(PLAIN_ACCOUNT_ID, Optional.empty());
        service.activateOffer(offer, () -> true).join();
        replaceMoneroAccount(PLAIN_ACCOUNT_ID, Optional.of("viewkey"));
        service.republishMyOffers();

        verify(offerbookService, times(1)).publishToNetwork(offer);
        verify(offerbookService, times(2)).removeFromNetwork(offer);
    }

    // The first republish after a start can run before the node has peers, and a failed removal is only logged, so
    // the removal is sent again at the next refused republish until a peer received it
    @Test
    void aRemovalWhichReachedNoPeerIsSentAgainAtTheNextRefusedRepublish() {
        MuSigOffer withKey = offer("offer-with-key", KEY_ACCOUNT_ID);
        myOffersService.addOffer(withKey);
        when(offerbookService.removeFromNetwork(withKey)).thenReturn(removalReaching(0), removalReaching(2));

        service.republishMyOffers();
        service.republishMyOffers();
        service.republishMyOffers();

        verify(offerbookService, times(2)).removeFromNetwork(withKey);
    }

    @Test
    void aRemovalWhichFailedIsSentAgainAtTheNextRefusedRepublish() {
        MuSigOffer withKey = offer("offer-with-key", KEY_ACCOUNT_ID);
        myOffersService.addOffer(withKey);
        when(offerbookService.removeFromNetwork(withKey))
                .thenReturn(CompletableFuture.failedFuture(new RuntimeException("not connected")), removalReaching(1));

        service.republishMyOffers();
        service.republishMyOffers();
        service.republishMyOffers();

        verify(offerbookService, times(2)).removeFromNetwork(withKey);
    }

    // A removal which keeps failing, for example as no identity is found for the offer, is sent again every hour; only
    // the first failure in a row is a warning
    @Test
    void aRemovalWhichKeepsFailingIsLoggedAsAWarningOnce() {
        MuSigOffer withKey = offer("offer-with-key", KEY_ACCOUNT_ID);
        myOffersService.addOffer(withKey);
        when(offerbookService.removeFromNetwork(withKey))
                .thenReturn(CompletableFuture.failedFuture(new RuntimeException("No identity found")));
        Logger serviceLogger = (Logger) LoggerFactory.getLogger(MuSigOfferService.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        serviceLogger.addAppender(appender);
        try {
            service.republishMyOffers();
            service.republishMyOffers();
            service.republishMyOffers();
        } finally {
            serviceLogger.detachAppender(appender);
            appender.stop();
        }

        verify(offerbookService, times(3)).removeFromNetwork(withKey);
        assertThat(appender.list)
                .filteredOn(event -> event.getLevel() == Level.WARN)
                .extracting(ILoggingEvent::getFormattedMessage)
                .filteredOn(message -> message.contains("Removing my refused MuSig offer"))
                .singleElement()
                .satisfies(message -> assertThat(message).contains("failed").contains("offer-with-key")
                        .contains("No identity found"));
        assertThat(appender.list)
                .filteredOn(event -> event.getLevel() == Level.WARN || event.getLevel() == Level.INFO)
                .extracting(ILoggingEvent::getFormattedMessage)
                .noneMatch(message -> message.contains("reached no peer"))
                .noneMatch(message -> message.startsWith("Removing my MuSig offer from the network failed"));
    }

    // A broadcast on one transport which fails or times out counts as no peer; a peer on another transport is enough
    @Test
    void aRemovalWhichReachedAPeerOnOneTransportIsNotSentAgain() {
        MuSigOffer withKey = offer("offer-with-key", KEY_ACCOUNT_ID);
        myOffersService.addOffer(withKey);
        when(offerbookService.removeFromNetwork(withKey)).thenReturn(CompletableFuture.completedFuture(
                new BroadcastResult(List.of(
                        CompletableFuture.failedFuture(new RuntimeException("timeout")),
                        CompletableFuture.completedFuture(
                                new bisq.network.p2p.services.data.broadcast.BroadcastResult(1, 0, 0))))));

        service.republishMyOffers();
        service.republishMyOffers();

        verify(offerbookService, times(1)).removeFromNetwork(withKey);
    }

    // The start publishes the stored activated offers again (restoreMyOffersToNetwork), before any screen shows
    @Test
    void theStartPublishesNoOfferWithAnAccountWhichCannotBeShared() {
        MuSigOffer withKey = offer("offer-with-key", KEY_ACCOUNT_ID);
        MuSigOffer plain = offer("plain-offer", PLAIN_ACCOUNT_ID);
        myOffersService.addOffer(withKey);
        myOffersService.addOffer(plain);

        try {
            service.initialize().join();

            verify(offerbookService).publishToNetwork(plain);
            verify(offerbookService, never()).publishToNetwork(withKey);
            verify(offerbookService).removeFromNetwork(withKey);
        } finally {
            // Stops the republish scheduler which the start began
            service.withdrawMyOffersFromNetwork().join();
        }
    }

    @Test
    void anActivationOfAnOfferWithAnAccountWhichCannotBeSharedIsRefusedAndChangesNothing() {
        MuSigOffer offer = offer("offer-1", KEY_ACCOUNT_ID);
        myOffersService.addOffer(offer);
        myOffersService.deactivateOffer(offer);

        assertThatThrownBy(() -> service.activateOffer(offer, () -> true))
                .isInstanceOf(MuSigOfferAccountNotShareableException.class);

        assertThat(myOffersService.isDeactivated(offer)).isTrue();
        verify(offerbookService, never()).publishToNetwork(any());
    }

    // Every account of the offer counts, not any one of them: a take of the Monero payment method would send the
    // payload with the private view key
    @Test
    void anOfferWithAShareableAndAnUnshareableAccountIsRefusedOnPublishRepublishAndActivation() {
        Account<? extends PaymentMethod<?>, ?> zelleAccount = zelleAccount(ZELLE_ACCOUNT_ID);
        when(accountService.getAccounts(ZELLE)).thenReturn(Set.of(zelleAccount));
        MuSigOffer offer = offerWithZelleAndXmr("offer-two-accounts", ZELLE_ACCOUNT_ID, KEY_ACCOUNT_ID);

        assertThat(service.canShareAccountsWithPeer(offer)).isFalse();
        assertThatThrownBy(() -> service.publishAndAddOffer(offer, () -> true))
                .isInstanceOf(MuSigOfferAccountNotShareableException.class);
        assertThat(myOffersService.getOffers()).isEmpty();

        myOffersService.addOffer(offer);
        service.republishMyOffers();
        verify(offerbookService, never()).publishToNetwork(offer);

        myOffersService.deactivateOffer(offer);
        assertThatThrownBy(() -> service.activateOffer(offer, () -> true))
                .isInstanceOf(MuSigOfferAccountNotShareableException.class);
        assertThat(myOffersService.isDeactivated(offer)).isTrue();
        verify(offerbookService, never()).publishToNetwork(any());
    }

    @Test
    void anOfferWithAnAccountWhichCanBeSharedCanBeSharedWithThePeer() {
        assertThat(service.canShareAccountsWithPeer(offer("offer-1", PLAIN_ACCOUNT_ID))).isTrue();
        assertThat(service.canShareAccountsWithPeer(offer("offer-1", KEY_ACCOUNT_ID))).isFalse();
    }

    // The removal of the offer was broadcast on one transport and reached the given number of peers
    private static CompletableFuture<BroadcastResult> removalReaching(int numPeers) {
        return CompletableFuture.completedFuture(new BroadcastResult(List.of(CompletableFuture.completedFuture(
                new bisq.network.p2p.services.data.broadcast.BroadcastResult(numPeers, 0, 0)))));
    }

    // The same account id with or without a stored private view key, as after an edit of the account
    private void replaceMoneroAccount(String accountId, Optional<String> privateViewKey) {
        moneroAccounts.removeIf(account -> account.getId().equals(accountId));
        moneroAccounts.add(moneroAccount(accountId, privateViewKey));
    }

    @SuppressWarnings("unchecked")
    private static Account<? extends PaymentMethod<?>, ?> zelleAccount(String accountId) {
        @SuppressWarnings("rawtypes")
        Account account = mock(Account.class);
        when(account.getId()).thenReturn(accountId);
        when(account.getAccountPayload()).thenReturn(mock(AccountPayload.class));
        return account;
    }

    @SuppressWarnings("unchecked")
    private static Account<? extends PaymentMethod<?>, ?> moneroAccount(String accountId,
                                                                        Optional<String> privateViewKey) {
        MoneroAccountPayload payload = new MoneroAccountPayload("payload-" + accountId, new byte[32], "XMR", "address",
                false, Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty(),
                privateViewKey.isPresent(), Optional.empty(), privateViewKey, Optional.empty(), Optional.empty(),
                Optional.empty());
        @SuppressWarnings("rawtypes")
        Account account = mock(Account.class);
        when(account.getId()).thenReturn(accountId);
        when(account.getAccountPayload()).thenReturn(payload);
        return account;
    }

    private static MuSigOffer offer(String offerId, String accountId) {
        return new MuSigOffer(offerId,
                MAKER_NETWORK_ID,
                Direction.SELL,
                MarketRepository.getXmrBtcMarket(),
                new QuoteSideFixedAmountSpec(500_000),
                new MarketPriceSpec(),
                List.of(XMR),
                List.of(new AccountOption(XMR,
                                OfferOptionUtil.createdSaltedAccountId(accountId, offerId),
                                Optional.empty(), List.of(), Optional.empty(), List.of(), new byte[20]),
                        new CollateralOption(0.25, 0.25)),
                "1.0.0");
    }

    private static MuSigOffer offerWithZelleAndXmr(String offerId, String zelleAccountId, String xmrAccountId) {
        return new MuSigOffer(offerId,
                MAKER_NETWORK_ID,
                Direction.SELL,
                MarketRepository.getXmrBtcMarket(),
                new QuoteSideFixedAmountSpec(500_000),
                new MarketPriceSpec(),
                List.of(ZELLE, XMR),
                List.of(new AccountOption(ZELLE,
                                OfferOptionUtil.createdSaltedAccountId(zelleAccountId, offerId),
                                Optional.empty(), List.of(), Optional.empty(), List.of(), new byte[20]),
                        new AccountOption(XMR,
                                OfferOptionUtil.createdSaltedAccountId(xmrAccountId, offerId),
                                Optional.empty(), List.of(), Optional.empty(), List.of(), new byte[20]),
                        new CollateralOption(0.25, 0.25)),
                "1.0.0");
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

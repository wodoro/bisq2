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

package bisq.mu_sig;

import bisq.account.AccountService;
import bisq.account.accounts.Account;
import bisq.account.accounts.AccountPayload;
import bisq.account.accounts.crypto.MoneroAccountPayload;
import bisq.account.payment_method.PaymentMethod;
import bisq.account.payment_method.fiat.FiatPaymentMethod;
import bisq.account.payment_method.fiat.FiatPaymentRail;
import bisq.bonded_roles.BondedRolesService;
import bisq.bonded_roles.market_price.MarketPrice;
import bisq.bonded_roles.market_price.MarketPriceProviderInfo;
import bisq.bonded_roles.market_price.MarketPriceService;
import bisq.chat.ChatService;
import bisq.common.market.Market;
import bisq.common.monetary.PriceQuote;
import bisq.common.network.Address;
import bisq.common.network.AddressByTransportTypeMap;
import bisq.common.network.TransportType;
import bisq.contract.ContractService;
import bisq.identity.Identity;
import bisq.identity.IdentityService;
import bisq.network.NetworkService;
import bisq.network.identity.NetworkId;
import bisq.network.p2p.services.data.BroadcastResult;
import bisq.network.p2p.services.data.storage.OwnershipVerifiableData;
import bisq.notifications.NotificationService;
import bisq.offer.Direction;
import bisq.offer.OfferService;
import bisq.offer.amount.spec.BaseSideFixedAmountSpec;
import bisq.offer.mu_sig.MuSigOffer;
import bisq.offer.mu_sig.MuSigOfferAccountNotShareableException;
import bisq.offer.mu_sig.MuSigOfferMessage;
import bisq.offer.mu_sig.MuSigOfferPolicy;
import bisq.offer.mu_sig.MuSigOfferPolicyException;
import bisq.offer.mu_sig.MuSigOfferService;
import bisq.offer.mu_sig.MuSigTriggerPriceMetException;
import bisq.offer.mu_sig.MyMuSigOffersService;
import bisq.offer.options.AccountOption;
import bisq.offer.options.CollateralOption;
import bisq.offer.options.OfferOption;
import bisq.offer.options.OfferOptionUtil;
import bisq.offer.price.spec.MarketPriceSpec;
import bisq.persistence.DbSubDirectory;
import bisq.persistence.PersistableStore;
import bisq.persistence.Persistence;
import bisq.persistence.PersistenceService;
import bisq.security.SecurityService;
import bisq.security.keys.KeyGeneration;
import bisq.security.keys.PubKey;
import bisq.settings.SettingsService;
import bisq.support.SupportService;
import bisq.trade.TradeService;
import bisq.trade.mu_sig.MuSigNewTradesNotAllowedException;
import bisq.trade.mu_sig.MuSigTradeService;
import bisq.trade.mu_sig.NoUsableBurningmanSnapshotException;
import bisq.user.UserService;
import bisq.user.banned.BannedUserService;
import bisq.user.banned.RateLimitExceededException;
import bisq.user.banned.UserProfileBannedException;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.slf4j.LoggerFactory;

import java.security.KeyPair;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * MuSigService.activateOffer applies the gates of a publish before the store flag flips, so that a refused activation
 * changes nothing and publishes nothing. MuSigService.deactivateOffer reduces exposure and needs only an activated
 * MuSig (BU-20). The offer services and the offer are real; the trade service is a fake.
 */
class MuSigServiceActivateOfferTest {
    private static final Market BTC_USD = new Market("BTC", "USD", "Bitcoin", "US Dollar");
    private static final String ZELLE_ACCOUNT_ID = "zelle-account";

    private final KeyPair makerKeyPair = KeyGeneration.generateDefaultEcKeyPair();
    private final NetworkId makerNetworkId = new NetworkId(new AddressByTransportTypeMap(Map.of(TransportType.CLEAR,
            Address.from("127.0.0.1", 9999))), new PubKey(makerKeyPair.getPublic(), "maker"));
    private NetworkService networkService;
    private MuSigTradeService muSigTradeService;
    private BannedUserService bannedUserService;
    private AccountService accountService;
    private MyMuSigOffersService myOffersService;
    private MarketPriceService marketPriceService;
    private MuSigOfferService muSigOfferService;
    private MuSigService service;
    private MuSigOffer offer;

    @BeforeEach
    void setUp() {
        networkService = mock(NetworkService.class);
        when(networkService.publishAuthenticatedData(any(), any()))
                .thenReturn(CompletableFuture.completedFuture(mock(BroadcastResult.class)));
        when(networkService.removeAuthenticatedData(any(), any()))
                .thenReturn(CompletableFuture.completedFuture(mock(BroadcastResult.class)));
        IdentityService identityService = mock(IdentityService.class);
        Identity makerIdentity = mock(Identity.class, RETURNS_DEEP_STUBS);
        when(makerIdentity.getNetworkIdWithKeyPair().getKeyPair()).thenReturn(makerKeyPair);
        when(identityService.findActiveIdentity(makerNetworkId)).thenReturn(Optional.of(makerIdentity));
        when(identityService.findAnyIdentityByNetworkId(makerNetworkId)).thenReturn(Optional.of(makerIdentity));
        marketPriceService = mock(MarketPriceService.class);
        accountService = mock(AccountService.class);
        // A spy, so that a test can make the deactivation throw
        muSigOfferService = spy(new MuSigOfferService(createPersistenceService(), networkService,
                identityService, marketPriceService, accountService));
        myOffersService = muSigOfferService.getMyMuSigOffersService();

        OfferService offerService = mock(OfferService.class);
        when(offerService.getMuSigOfferService()).thenReturn(muSigOfferService);
        TradeService tradeService = mock(TradeService.class, RETURNS_DEEP_STUBS);
        muSigTradeService = mock(MuSigTradeService.class, RETURNS_DEEP_STUBS);
        when(tradeService.getMuSigTradeService()).thenReturn(muSigTradeService);
        when(muSigTradeService.isNewTradesAllowed()).thenReturn(true);
        UserService userService = mock(UserService.class, RETURNS_DEEP_STUBS);
        bannedUserService = mock(BannedUserService.class);
        when(userService.getBannedUserService()).thenReturn(bannedUserService);

        service = spy(new MuSigService(mock(PersistenceService.class),
                mock(SecurityService.class),
                networkService,
                identityService,
                mock(BondedRolesService.class, RETURNS_DEEP_STUBS),
                accountService,
                offerService,
                mock(ContractService.class),
                userService,
                mock(ChatService.class, RETURNS_DEEP_STUBS),
                mock(SettingsService.class),
                mock(SupportService.class),
                mock(NotificationService.class),
                tradeService));
        doReturn(true).when(service).isActivated();

        offer = offer("offer-1", List.of(FiatPaymentRail.ZELLE), List.of(ZELLE_ACCOUNT_ID));
        myOffersService.addOffer(offer);
        myOffersService.deactivateOffer(offer);
        givenAccounts(FiatPaymentRail.ZELLE, ZELLE_ACCOUNT_ID);
    }

    @Test
    void anActivationWithAllGatesPassingPublishesOnce() throws Exception {
        assertThat(service.activateOffer(offer)).isCompleted();

        assertThat(myOffersService.getActivatedOffers()).containsExactly(offer);
        verify(networkService, times(1)).publishAuthenticatedData(any(), any());
        verify(networkService, never()).removeAuthenticatedData(any(), any());
    }

    // The first gate of both calls (BU-20#1): nothing is checked, flipped or sent while MuSig is not activated
    @Test
    void anActivationAndADeactivationAreRefusedWhileMuSigIsNotActivated() {
        doReturn(false).when(service).isActivated();

        assertRefusedAndUnchanged(IllegalArgumentException.class);
        verify(muSigTradeService, never()).verifyOfferCanBePublished(any());
        verify(bannedUserService, never()).isUserProfileBanned(anyString());

        myOffersService.activateOffer(offer);
        assertThatThrownBy(() -> service.deactivateOffer(offer)).isInstanceOf(IllegalArgumentException.class);
        assertThat(myOffersService.getActivatedOffers()).containsExactly(offer);
        verify(networkService, never()).removeAuthenticatedData(any(), any());
    }

    // Gate order of BU-20#1: the profile is checked before the publish rules, so a banned maker gets the ban and not a
    // refusal of a later gate
    @Test
    void aBannedProfileIsReportedBeforeClosedNewTrades() {
        when(bannedUserService.isUserProfileBanned(offer.getMakersUserProfileId())).thenReturn(true);
        doThrow(new MuSigNewTradesNotAllowedException())
                .when(muSigTradeService).verifyOfferCanBePublished(offer);

        assertRefusedAndUnchanged(UserProfileBannedException.class);
        verify(muSigTradeService, never()).verifyOfferCanBePublished(any());
    }

    // The account gate comes after the publish rules
    @Test
    void closedNewTradesAreReportedBeforeAMissingAccount() {
        givenAccounts(FiatPaymentRail.ZELLE, "another-account");
        doThrow(new MuSigNewTradesNotAllowedException())
                .when(muSigTradeService).verifyOfferCanBePublished(offer);

        assertRefusedAndUnchanged(MuSigNewTradesNotAllowedException.class);
    }

    @Test
    void anActivationIsRefusedWhileNewTradesAreClosed() {
        doThrow(new MuSigNewTradesNotAllowedException())
                .when(muSigTradeService).verifyOfferCanBePublished(offer);

        assertRefusedAndUnchanged(MuSigNewTradesNotAllowedException.class);
    }

    @Test
    void anActivationIsRefusedForABannedProfile() {
        when(bannedUserService.isUserProfileBanned(offer.getMakersUserProfileId())).thenReturn(true);

        assertRefusedAndUnchanged(UserProfileBannedException.class);
    }

    @Test
    void anActivationIsRefusedForARateLimitedProfile() {
        when(bannedUserService.isRateLimitExceeding(offer.getMakersUserProfileId())).thenReturn(true);

        assertRefusedAndUnchanged(RateLimitExceededException.class);
    }

    @Test
    void anActivationIsRefusedWhenThePolicyRefusesTheOffer() {
        doThrow(new MuSigOfferPolicyException(MuSigOfferPolicy.Rejection.MARKET_NOT_SUPPORTED, "market"))
                .when(muSigTradeService).verifyOfferCanBePublished(offer);

        assertRefusedAndUnchanged(MuSigOfferPolicyException.class);
    }

    @Test
    void anActivationIsRefusedWithoutAUsableBurningmanSnapshot() {
        doThrow(new NoUsableBurningmanSnapshotException("No usable burningman snapshot is available"))
                .when(muSigTradeService).verifyOfferCanBePublished(offer);

        assertRefusedAndUnchanged(NoUsableBurningmanSnapshotException.class);
    }

    // The maker refuses every take at makerCreatesProtocol then; the gate keeps such an offer off the network
    @Test
    void anActivationIsRefusedWhenNoOfferedPaymentMethodHasAnAccount() {
        givenAccounts(FiatPaymentRail.ZELLE, "another-account");

        assertRefusedAndUnchanged(MuSigOfferAccountMissingException.class);
    }

    // My offers names the offer with the same lookup as the refusal
    @Test
    void theOfferHasAnAccountOnlyWhenAnOfferedPaymentMethodResolvesToOne() {
        assertThat(service.hasAccountForAnOfferedPaymentMethod(offer)).isTrue();

        givenAccounts(FiatPaymentRail.ZELLE, "another-account");

        assertThat(service.hasAccountForAnOfferedPaymentMethod(offer)).isFalse();
    }

    // The maker refuses a take only for the method without an account, so the offer can still be taken
    @Test
    void anActivationOfAnOfferWithAnAccountForOneOfTwoMethodsIsAllowed() throws Exception {
        MuSigOffer twoMethods = offer("offer-2", List.of(FiatPaymentRail.ZELLE, FiatPaymentRail.STRIKE),
                List.of(ZELLE_ACCOUNT_ID, "strike-account"));
        myOffersService.addOffer(twoMethods);
        myOffersService.deactivateOffer(twoMethods);
        when(accountService.getAccounts(FiatPaymentMethod.fromPaymentRail(FiatPaymentRail.STRIKE)))
                .thenReturn(Set.of());

        assertThat(service.activateOffer(twoMethods)).isCompleted();

        assertThat(myOffersService.getActivatedOffers()).containsExactly(twoMethods);
    }

    @Test
    void anActivationOfAnOfferWhichIsNotInMyOffersIsRefused() {
        MuSigOffer unknown = offer("unknown", List.of(FiatPaymentRail.ZELLE), List.of(ZELLE_ACCOUNT_ID));

        assertThatThrownBy(() -> service.activateOffer(unknown)).isInstanceOf(IllegalArgumentException.class);

        verify(networkService, never()).publishAuthenticatedData(any(), any());
    }

    // The takes are checked against the offer in My offers (validateOffer), so the gates and the publish use that offer
    // and not an instance with the same id and other content
    @Test
    void anActivationPublishesTheOfferInMyOffersAndNotTheArgument() throws Exception {
        MuSigOffer sameIdOtherContent = offer(offer.getId(), List.of(FiatPaymentRail.STRIKE), List.of("strike-account"));
        assertThat(sameIdOtherContent).isNotEqualTo(offer);

        assertThat(service.activateOffer(sameIdOtherContent)).isCompleted();

        ArgumentCaptor<OwnershipVerifiableData> published = ArgumentCaptor.forClass(OwnershipVerifiableData.class);
        verify(networkService).publishAuthenticatedData(published.capture(), any());
        assertThat(((MuSigOfferMessage) published.getValue()).getOffer()).isEqualTo(offer);
        verify(muSigTradeService).verifyOfferCanBePublished(offer);
        verify(muSigTradeService, never()).verifyOfferCanBePublished(sameIdOtherContent);
        assertThat(myOffersService.getActivatedOffers()).containsExactly(offer);
    }

    // MuSig started to wind down after the check: the offer leaves the network again and stays activated (ADR-0008 D6)
    @Test
    void aWindDownBetweenTheCheckAndThePublishRemovesTheOfferAndKeepsItActivated() throws Exception {
        when(muSigTradeService.isNewTradesAllowed()).thenReturn(false);

        service.activateOffer(offer).join();

        verify(networkService).publishAuthenticatedData(any(), any());
        verify(networkService).removeAuthenticatedData(any(), any());
        assertThat(myOffersService.getActivatedOffers()).containsExactly(offer);
    }

    @Test
    void aDeactivationSucceedsWhileNewTradesAreClosedAndTheRateLimitIsExceeded() {
        myOffersService.activateOffer(offer);
        doThrow(new MuSigNewTradesNotAllowedException())
                .when(muSigTradeService).verifyOfferCanBePublished(any());
        when(muSigTradeService.isNewTradesAllowed()).thenReturn(false);
        when(bannedUserService.isRateLimitExceeding(offer.getMakersUserProfileId())).thenReturn(true);

        service.deactivateOffer(offer).join();

        assertThat(myOffersService.getActivatedOffers()).isEmpty();
        verify(networkService).removeAuthenticatedData(any(), any());
    }

    // The offer is deactivated and the maker refuses its takes; the entry expires with its TTL
    @Test
    void aFailedNetworkRemovalDoesNotFailTheDeactivation() {
        myOffersService.activateOffer(offer);
        when(networkService.removeAuthenticatedData(any(), any()))
                .thenReturn(CompletableFuture.failedFuture(new IllegalStateException("not connected")));

        CompletableFuture<Void> deactivate = service.deactivateOffer(offer);

        assertThat(deactivate).isCompleted();
        assertThat(deactivate.isCompletedExceptionally()).isFalse();
        assertThat(myOffersService.getActivatedOffers()).isEmpty();
    }

    // A removal which throws before it returns a future leaves the offer deactivated, so the deactivation succeeds too
    @Test
    void aNetworkRemovalWhichThrowsAtOnceDoesNotFailTheDeactivation() {
        myOffersService.activateOffer(offer);
        when(networkService.removeAuthenticatedData(any(), any()))
                .thenThrow(new IllegalStateException("not connected"));

        CompletableFuture<Void> deactivate = service.deactivateOffer(offer);

        assertThat(deactivate).isCompleted();
        assertThat(deactivate.isCompletedExceptionally()).isFalse();
        assertThat(myOffersService.getActivatedOffers()).isEmpty();
    }

    // Only a throw before the flag flipped is the caller's error, as the offer is still activated then
    @Test
    void aDeactivationWhichThrowsBeforeTheFlagFlipsFails() {
        myOffersService.activateOffer(offer);
        doThrow(new IllegalStateException("test failure")).when(muSigOfferService).deactivateOffer(offer);

        assertThatThrownBy(() -> service.deactivateOffer(offer)).isInstanceOf(IllegalStateException.class);
        assertThat(myOffersService.getActivatedOffers()).containsExactly(offer);
    }

    // The offer is deactivated, so the deactivation succeeds, and the log says that no removal was sent
    @Test
    void aDeactivationWhichThrowsAfterTheFlagFlippedSucceedsAndLogsThatNoRemovalWasSent() {
        myOffersService.activateOffer(offer);
        doAnswer(invocation -> {
            myOffersService.deactivateOffer(offer);
            throw new IllegalStateException("test failure");
        }).when(muSigOfferService).deactivateOffer(offer);
        Logger serviceLogger = (Logger) LoggerFactory.getLogger(MuSigService.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        serviceLogger.addAppender(appender);
        CompletableFuture<Void> deactivate;
        try {
            deactivate = service.deactivateOffer(offer);
        } finally {
            serviceLogger.detachAppender(appender);
        }

        assertThat(deactivate).isCompleted();
        assertThat(deactivate.isCompletedExceptionally()).isFalse();
        assertThat(myOffersService.getActivatedOffers()).isEmpty();
        verify(networkService, never()).removeAuthenticatedData(any(), any());
        assertThat(appender.list).anySatisfy(event -> assertThat(event.getFormattedMessage())
                .contains("removal from the network was not sent", offer.getId()));
    }

    // As for the activation: an id which is not in My offers is refused, and nothing is added to the deactivated ids
    @Test
    void aDeactivationOfAnOfferWhichIsNotInMyOffersIsRefused() {
        MuSigOffer unknown = offer("unknown", List.of(FiatPaymentRail.ZELLE), List.of(ZELLE_ACCOUNT_ID));

        assertThatThrownBy(() -> service.deactivateOffer(unknown)).isInstanceOf(IllegalArgumentException.class);

        assertThat(myOffersService.getObservableDeactivatedOfferIds().getUnmodifiableSet())
                .doesNotContain(unknown.getId());
        verify(networkService, never()).removeAuthenticatedData(any(), any());
    }

    @Test
    void aDeactivationRemovesTheOfferInMyOffersAndNotTheArgument() {
        myOffersService.activateOffer(offer);
        MuSigOffer sameIdOtherContent = offer(offer.getId(), List.of(FiatPaymentRail.STRIKE), List.of("strike-account"));

        service.deactivateOffer(sameIdOtherContent).join();

        ArgumentCaptor<OwnershipVerifiableData> removed = ArgumentCaptor.forClass(OwnershipVerifiableData.class);
        verify(networkService).removeAuthenticatedData(removed.capture(), any());
        assertThat(((MuSigOfferMessage) removed.getValue()).getOffer()).isEqualTo(offer);
        assertThat(myOffersService.getActivatedOffers()).isEmpty();
    }

    // Rule 17 of trigger-price.md: the guard of MuSigOfferService.activateOffer is reached through the facade, and its
    // refusal changes nothing
    @Test
    void anActivationIsRefusedWhileTheTriggerPriceOfTheOfferIsMet() {
        muSigOfferService.getTriggerPriceService().setTriggerPrice(offer, PriceQuote.fromFiatPrice(60_000, "USD"));
        MarketPrice freshPrice = new MarketPrice(PriceQuote.fromFiatPrice(59_000, "USD"), System.currentTimeMillis(),
                mock(MarketPriceProviderInfo.class));
        when(marketPriceService.findMarketPrice(BTC_USD)).thenReturn(Optional.of(freshPrice));

        assertRefusedAndUnchanged(MuSigTriggerPriceMetException.class);
    }

    // BT-31: the maker would send the account payload with the Monero private view key to every taker. The rule reads
    // only the payload of the account which the option resolves to.
    @Test
    void anActivationIsRefusedForAnOfferBackedByAnAccountWhichCannotBeSharedWithThePeer() {
        givenAccountWithPayload(FiatPaymentRail.ZELLE, ZELLE_ACCOUNT_ID, moneroPayloadWithPrivateViewKey());

        assertRefusedAndUnchanged(MuSigOfferAccountNotShareableException.class);
    }

    // The account reason does not go away, so it is reported before a met trigger price, which would tell the maker
    // to wait for the market price
    @Test
    void anAccountWhichCannotGoToThePeerIsReportedBeforeAMetTriggerPrice() {
        givenAccountWithPayload(FiatPaymentRail.ZELLE, ZELLE_ACCOUNT_ID, moneroPayloadWithPrivateViewKey());
        muSigOfferService.getTriggerPriceService().setTriggerPrice(offer, PriceQuote.fromFiatPrice(60_000, "USD"));
        MarketPrice freshPrice = new MarketPrice(PriceQuote.fromFiatPrice(59_000, "USD"), System.currentTimeMillis(),
                mock(MarketPriceProviderInfo.class));
        when(marketPriceService.findMarketPrice(BTC_USD)).thenReturn(Optional.of(freshPrice));
        assertThat(muSigOfferService.getTriggerPriceService().isTriggerPriceMet(offer)).isTrue();

        assertRefusedAndUnchanged(MuSigOfferAccountNotShareableException.class);
    }

    private void assertRefusedAndUnchanged(Class<? extends Exception> expected) {
        assertThatThrownBy(() -> service.activateOffer(offer)).isInstanceOf(expected);

        assertThat(myOffersService.getActivatedOffers()).isEmpty();
        assertThat(myOffersService.getOffers()).containsExactly(offer);
        verify(networkService, never()).publishAuthenticatedData(any(), any());
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private void givenAccounts(FiatPaymentRail paymentRail, String... accountIds) {
        Set accounts = new java.util.HashSet<>();
        for (String accountId : accountIds) {
            Account<?, ?> account = mock(Account.class);
            when(account.getId()).thenReturn(accountId);
            accounts.add(account);
        }
        when(accountService.getAccounts(FiatPaymentMethod.fromPaymentRail(paymentRail))).thenReturn(accounts);
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private void givenAccountWithPayload(FiatPaymentRail paymentRail, String accountId, AccountPayload<?> payload) {
        Account account = mock(Account.class);
        when(account.getId()).thenReturn(accountId);
        when(account.getAccountPayload()).thenReturn(payload);
        Set accounts = new java.util.HashSet<>();
        accounts.add(account);
        when(accountService.getAccounts(FiatPaymentMethod.fromPaymentRail(paymentRail))).thenReturn(accounts);
    }

    private static MoneroAccountPayload moneroPayloadWithPrivateViewKey() {
        return new MoneroAccountPayload("payload-1", new byte[32], "XMR", "address", false, Optional.empty(),
                Optional.empty(), Optional.empty(), Optional.empty(), false, Optional.empty(), Optional.of("viewkey"),
                Optional.empty(), Optional.empty(), Optional.empty());
    }

    private MuSigOffer offer(String offerId, List<FiatPaymentRail> paymentRails, List<String> accountIds) {
        List<PaymentMethod<?>> paymentMethods = new ArrayList<>();
        List<OfferOption> offerOptions = new ArrayList<>();
        offerOptions.add(new CollateralOption(0.25, 0.25));
        for (int i = 0; i < paymentRails.size(); i++) {
            PaymentMethod<?> paymentMethod = FiatPaymentMethod.fromPaymentRail(paymentRails.get(i));
            paymentMethods.add(paymentMethod);
            offerOptions.add(new AccountOption(paymentMethod,
                    OfferOptionUtil.createdSaltedAccountId(accountIds.get(i), offerId),
                    Optional.empty(), List.of(), Optional.empty(), List.of(), new byte[20]));
        }
        return new MuSigOffer(offerId,
                makerNetworkId,
                Direction.SELL,
                BTC_USD,
                new BaseSideFixedAmountSpec(1_000_000),
                new MarketPriceSpec(),
                paymentMethods,
                offerOptions,
                "1.0.0");
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private static PersistenceService createPersistenceService() {
        PersistenceService persistenceService = mock(PersistenceService.class);
        Persistence persistence = mock(Persistence.class);
        when(persistence.persistAsync(any())).thenReturn(CompletableFuture.completedFuture(null));
        when(persistenceService.getOrCreatePersistence(any(), eq(DbSubDirectory.PRIVATE), any(PersistableStore.class)))
                .thenReturn(persistence);
        return persistenceService;
    }
}

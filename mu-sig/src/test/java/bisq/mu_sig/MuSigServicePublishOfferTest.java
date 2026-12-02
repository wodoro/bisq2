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
import bisq.offer.mu_sig.MuSigOfferService;
import bisq.offer.options.AccountOption;
import bisq.offer.options.CollateralOption;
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
import bisq.trade.mu_sig.MuSigTradeService;
import bisq.user.UserService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.security.KeyPair;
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
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * MuSigService.publishOffer runs the create-side checks before the new offer is added to My offers, so that a refused
 * offer leaves My offers unchanged and nothing reaches the network (payment-methods.md, rule 2). The offer services
 * and the offer are real; the trade service is a fake whose publish check applies the payment method rule.
 */
class MuSigServicePublishOfferTest {
    private static final Market BTC_USD = new Market("BTC", "USD", "Bitcoin", "US Dollar");
    private static final String ACCOUNT_ID = "a1b2c3d4e5f6a7b8c9d0a1b2c3d4e5f6a7b8c9d0";

    private final KeyPair makerKeyPair = KeyGeneration.generateDefaultEcKeyPair();
    private final NetworkId makerNetworkId = new NetworkId(new AddressByTransportTypeMap(Map.of(TransportType.CLEAR,
            Address.from("127.0.0.1", 9999))), new PubKey(makerKeyPair.getPublic(), "maker"));
    private NetworkService networkService;
    private MuSigOfferService muSigOfferService;
    private AccountService accountService;
    private MuSigService service;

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
        when(identityService.findActiveIdentityById(makerNetworkId.getId())).thenReturn(Optional.of(makerIdentity));
        accountService = mock(AccountService.class);
        muSigOfferService = new MuSigOfferService(createPersistenceService(), networkService, identityService,
                mock(MarketPriceService.class), accountService);

        OfferService offerService = mock(OfferService.class);
        when(offerService.getMuSigOfferService()).thenReturn(muSigOfferService);
        TradeService tradeService = mock(TradeService.class, RETURNS_DEEP_STUBS);
        MuSigTradeService muSigTradeService = mock(MuSigTradeService.class, RETURNS_DEEP_STUBS);
        when(tradeService.getMuSigTradeService()).thenReturn(muSigTradeService);
        when(muSigTradeService.isNewTradesAllowed()).thenReturn(true);
        // The real check (MuSigTradeService.verifyOfferCanBePublished) ends with this rule; it is pinned by
        // MuSigTradeServicePendingMessageHandoffTest, this fake only proves the order of the calls
        doAnswer(invocation -> {
            invocation.getArgument(0, MuSigOffer.class).verifyPaymentMethodsSupportMarket();
            return null;
        }).when(muSigTradeService).verifyOfferCanBePublished(any());

        service = spy(new MuSigService(mock(PersistenceService.class),
                mock(SecurityService.class),
                networkService,
                identityService,
                mock(BondedRolesService.class, RETURNS_DEEP_STUBS),
                accountService,
                offerService,
                mock(ContractService.class),
                mock(UserService.class, RETURNS_DEEP_STUBS),
                mock(ChatService.class, RETURNS_DEEP_STUBS),
                mock(SettingsService.class),
                mock(SupportService.class),
                mock(NotificationService.class),
                tradeService));
        doReturn(true).when(service).isActivated();
    }

    @Test
    void anOfferWhichBreaksThePaymentMethodRuleIsRefusedBeforeItIsAdded() {
        MuSigOffer sepaInUsd = offer(FiatPaymentRail.SEPA);

        assertThatThrownBy(() -> service.publishOffer(sepaInUsd))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("quote side");
        assertThat(muSigOfferService.getMyMuSigOffersService().getOffers()).isEmpty();
        verify(networkService, never()).publishAuthenticatedData(any(), any());
    }

    @Test
    void anOfferWhichFollowsTheRuleIsAddedAndPublished() throws Exception {
        MuSigOffer zelle = offer(FiatPaymentRail.ZELLE);

        assertThat(service.publishOffer(zelle)).isCompleted();
        assertThat(muSigOfferService.getMyMuSigOffersService().getActivatedOffers()).containsExactly(zelle);
        verify(networkService).publishAuthenticatedData(any(), any());
    }

    @Test
    void anOfferWithATriggerPriceIsStoredWithItAndPublishedWithoutIt() throws Exception {
        MuSigOffer zelle = offer(FiatPaymentRail.ZELLE);
        PriceQuote triggerPrice = PriceQuote.fromFiatPrice(60_000, "USD");

        assertThat(service.publishOffer(zelle, triggerPrice)).isCompleted();

        assertThat(service.findTriggerPrice(zelle.getId())).contains(triggerPrice);
        ArgumentCaptor<OwnershipVerifiableData> published = ArgumentCaptor.forClass(OwnershipVerifiableData.class);
        verify(networkService).publishAuthenticatedData(published.capture(), any());
        assertThat(published.getValue()).isEqualTo(new MuSigOfferMessage(zelle));
    }

    // The gates of the publish come first
    @Test
    void anOfferWithATriggerPriceWhichBreaksThePaymentMethodRuleIsRefusedBeforeItIsAdded() {
        assertThatThrownBy(() -> service.publishOffer(offer(FiatPaymentRail.SEPA),
                PriceQuote.fromFiatPrice(60_000, "USD")))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("quote side");
        assertThat(muSigOfferService.getMyMuSigOffersService().getOffers()).isEmpty();
        verify(networkService, never()).publishAuthenticatedData(any(), any());
    }

    // The maker would send the account payload with the Monero private view key to every taker
    @Test
    void anOfferBackedByAnAccountWhichCannotBeSharedWithThePeerIsRefusedBeforeItIsAddedAndNothingIsBroadcast() {
        MuSigOffer offer = offerBackedBy("monero-account");
        givenZelleAccountWithPayload("monero-account", moneroPayloadWithPrivateViewKey());

        assertThatThrownBy(() -> service.publishOffer(offer))
                .isInstanceOf(MuSigOfferAccountNotShareableException.class);
        assertThat(muSigOfferService.getMyMuSigOffersService().getOffers()).isEmpty();
        verify(networkService, never()).publishAuthenticatedData(any(), any());
    }

    // The shareable offer is the control: the republish ran and broadcast that offer only
    @Test
    void theRepublishBroadcastsNoOfferBackedByAnAccountWhichCannotBeSharedWithThePeer() {
        MuSigOffer offer = offerBackedBy("monero-account");
        MuSigOffer shareable = offerBackedBy("zelle-account");
        muSigOfferService.getMyMuSigOffersService().addOffer(offer);
        muSigOfferService.getMyMuSigOffersService().addOffer(shareable);
        givenZelleAccountsWithPayloads(Map.of("monero-account", moneroPayloadWithPrivateViewKey(),
                "zelle-account", mock(AccountPayload.class)));

        service.republishMyOffers();

        ArgumentCaptor<OwnershipVerifiableData> published = ArgumentCaptor.forClass(OwnershipVerifiableData.class);
        verify(networkService, times(1)).publishAuthenticatedData(published.capture(), any());
        assertThat(((MuSigOfferMessage) published.getValue()).getOffer()).isEqualTo(shareable);
        // The refused offer may be on the network from an earlier publish, so it is removed once
        verify(networkService, times(1)).removeAuthenticatedData(any(), any());
        assertThat(muSigOfferService.getMyMuSigOffersService().getActivatedOffers())
                .containsExactlyInAnyOrder(offer, shareable);
    }

    private MuSigOffer offerBackedBy(String accountId) {
        PaymentMethod<?> paymentMethod = FiatPaymentMethod.fromPaymentRail(FiatPaymentRail.ZELLE);
        String offerId = "offer-backed-by-" + accountId;
        return new MuSigOffer(offerId,
                makerNetworkId,
                Direction.SELL,
                BTC_USD,
                new BaseSideFixedAmountSpec(1_000_000),
                new MarketPriceSpec(),
                List.of(paymentMethod),
                List.of(new CollateralOption(0.25, 0.25),
                        new AccountOption(paymentMethod, OfferOptionUtil.createdSaltedAccountId(accountId, offerId),
                                Optional.empty(), List.of(), Optional.empty(), List.of(), new byte[20])),
                "1.0.0");
    }

    private void givenZelleAccountWithPayload(String accountId, AccountPayload<?> payload) {
        givenZelleAccountsWithPayloads(Map.of(accountId, payload));
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private void givenZelleAccountsWithPayloads(Map<String, AccountPayload<?>> payloadByAccountId) {
        Set accounts = new HashSet<>();
        payloadByAccountId.forEach((accountId, payload) -> {
            Account account = mock(Account.class);
            when(account.getId()).thenReturn(accountId);
            when(account.getAccountPayload()).thenReturn(payload);
            accounts.add(account);
        });
        when(accountService.getAccounts(FiatPaymentMethod.fromPaymentRail(FiatPaymentRail.ZELLE))).thenReturn(accounts);
    }

    private static MoneroAccountPayload moneroPayloadWithPrivateViewKey() {
        return new MoneroAccountPayload("payload-1", new byte[32], "XMR", "address", false, Optional.empty(),
                Optional.empty(), Optional.empty(), Optional.empty(), false, Optional.empty(), Optional.of("viewkey"),
                Optional.empty(), Optional.empty(), Optional.empty());
    }

    private MuSigOffer offer(FiatPaymentRail paymentRail) {
        PaymentMethod<?> paymentMethod = FiatPaymentMethod.fromPaymentRail(paymentRail);
        return new MuSigOffer("offer-" + paymentRail.name(),
                makerNetworkId,
                Direction.SELL,
                BTC_USD,
                new BaseSideFixedAmountSpec(1_000_000),
                new MarketPriceSpec(),
                List.of(paymentMethod),
                List.of(new CollateralOption(0.25, 0.25),
                        new AccountOption(paymentMethod, ACCOUNT_ID, Optional.empty(), List.of(), Optional.empty(),
                                List.of(), new byte[20])),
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

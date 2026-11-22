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
import bisq.account.accounts.AccountPayload;
import bisq.account.accounts.crypto.MoneroAccountPayload;
import bisq.account.accounts.fiat.NationalBankAccountPayload;
import bisq.bonded_roles.BondedRolesService;
import bisq.bonded_roles.release.AppType;
import bisq.bonded_roles.security_manager.alert.AlertService;
import bisq.bonded_roles.security_manager.alert.AlertType;
import bisq.bonded_roles.security_manager.alert.AuthorizedAlertData;
import bisq.chat.ChatService;
import bisq.common.observable.collection.ObservableSet;
import bisq.contract.ContractService;
import bisq.i18n.Res;
import bisq.identity.IdentityService;
import bisq.network.NetworkService;
import bisq.notifications.NotificationService;
import bisq.offer.OfferService;
import bisq.persistence.PersistenceService;
import bisq.security.SecurityService;
import bisq.settings.SettingsService;
import bisq.support.SupportService;
import bisq.support.moderator.ModerationRequestService;
import bisq.trade.TradeService;
import bisq.trade.mu_sig.MuSigTrade;
import bisq.trade.mu_sig.MuSigTradeParty;
import bisq.user.UserService;
import bisq.user.profile.UserProfile;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.List;
import java.util.MissingResourceException;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.endsWith;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

// Record BT-35: the buyer's node checks the seller's account data against the security manager's bans and reports a
// match to the moderators once per trade
class MuSigServiceBannedAccountDataTest {
    private static final String PRIVATE_VIEW_KEY = "a1b2c3d4e5f60718293a4b5c6d7e8f90a1b2c3d4e5f60718293a4b5c6d7e8f9";

    private final ObservableSet<AuthorizedAlertData> alerts = new ObservableSet<>();
    private ModerationRequestService moderationRequestService;
    private MuSigService service;
    private UserProfile peer;

    // The account data display strings read the English bundle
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
        BondedRolesService bondedRolesService = mock(BondedRolesService.class, RETURNS_DEEP_STUBS);
        AlertService alertService = mock(AlertService.class);
        when(alertService.getAuthorizedAlertDataSet()).thenReturn(alerts);
        when(bondedRolesService.getAlertService()).thenReturn(alertService);
        SupportService supportService = mock(SupportService.class);
        moderationRequestService = mock(ModerationRequestService.class);
        when(supportService.getModerationRequestService()).thenReturn(moderationRequestService);
        when(moderationRequestService.reportUserProfile(any(), anyString())).thenReturn(1);
        service = new MuSigService(mock(PersistenceService.class),
                mock(SecurityService.class),
                mock(NetworkService.class),
                mock(IdentityService.class),
                bondedRolesService,
                mock(AccountService.class),
                mock(OfferService.class, RETURNS_DEEP_STUBS),
                mock(ContractService.class),
                mock(UserService.class, RETURNS_DEEP_STUBS),
                mock(ChatService.class, RETURNS_DEEP_STUBS),
                mock(SettingsService.class),
                supportService,
                mock(NotificationService.class),
                mock(TradeService.class, RETURNS_DEEP_STUBS));
        peer = mock(UserProfile.class);
        when(peer.getUserName()).thenReturn("Peter");
    }

    @Test
    void theReportNamesThePeerTheTradeAndTheDisplayedAccountData() {
        NationalBankAccountPayload payload = bankAccount();
        MuSigTrade trade = trade("trade-1", "short-1", payload);

        service.reportBannedAccountData(trade, peer);

        verify(moderationRequestService).reportUserProfile(peer, "Account data of Peter is banned. Trade short-1. "
                + "Account data: " + payload.getAccountDataDisplayString());
    }

    // The report goes to a moderator; the private view key of a Monero account is not part of the displayed data
    @Test
    void theReportOfAMoneroAccountCarriesNoPrivateViewKey() {
        MoneroAccountPayload payload = moneroAccountWithViewKey();
        MuSigTrade trade = trade("trade-1", "short-1", payload);

        service.reportBannedAccountData(trade, peer);

        ArgumentCaptor<String> message = ArgumentCaptor.forClass(String.class);
        verify(moderationRequestService).reportUserProfile(eq(peer), message.capture());
        assertThat(payload.getAccountDataDisplayString()).isNotBlank();
        assertThat(message.getValue())
                .endsWith("Account data: " + payload.getAccountDataDisplayString())
                .doesNotContain(PRIVATE_VIEW_KEY)
                .doesNotContain("AccountPayload(");
    }

    @Test
    void eachTradeIsReportedOnce() {
        MuSigTrade first = trade("trade-1", "short-1", bankAccount());
        MuSigTrade second = trade("trade-2", "short-2", bankAccount());

        service.reportBannedAccountData(first, peer);
        service.reportBannedAccountData(first, peer);
        service.reportBannedAccountData(second, peer);

        verify(moderationRequestService, times(2)).reportUserProfile(eq(peer), anyString());
    }

    // A failed report does not fail the step which shows the ban, and the next call tries again
    @Test
    void aFailedReportReturnsNormallyAndIsTriedAgain() {
        MuSigTrade trade = trade("trade-1", "short-1", bankAccount());
        doThrow(new IllegalArgumentException("no selected identity"))
                .doReturn(1)
                .when(moderationRequestService).reportUserProfile(any(), anyString());

        service.reportBannedAccountData(trade, peer);
        service.reportBannedAccountData(trade, peer);
        service.reportBannedAccountData(trade, peer);

        verify(moderationRequestService, times(2)).reportUserProfile(eq(peer), anyString());
    }

    // A report which reached no moderator is not counted, so the next call reports once a moderator is known
    @Test
    void aReportWithoutAKnownModeratorIsTriedAgain() {
        MuSigTrade trade = trade("trade-1", "short-1", bankAccount());
        when(moderationRequestService.reportUserProfile(any(), anyString())).thenReturn(0).thenReturn(1);

        service.reportBannedAccountData(trade, peer);
        service.reportBannedAccountData(trade, peer);
        service.reportBannedAccountData(trade, peer);

        verify(moderationRequestService, times(2)).reportUserProfile(eq(peer), anyString());
    }

    // Without the i18n bundles the display string throws; the call returns normally and the next call reports
    @Test
    void aFailingDisplayStringIsNotCountedAsAReport() {
        AccountPayload<?> payload = mock(AccountPayload.class);
        when(payload.getAccountDataDisplayString())
                .thenThrow(new MissingResourceException("no bundle", "Res", "key"))
                .thenReturn("IBAN DE902");
        MuSigTrade trade = trade("trade-1", "short-1", payload);

        service.reportBannedAccountData(trade, peer);
        verify(moderationRequestService, never()).reportUserProfile(any(), anyString());

        service.reportBannedAccountData(trade, peer);
        verify(moderationRequestService).reportUserProfile(eq(peer), endsWith("Account data: IBAN DE902"));
    }

    // Two steps of one trade which call at the same time send one report, and the second call does not wait for the
    // send of the first
    @Test
    void concurrentCallsOfOneTradeSendOneReportWithoutWaitingForTheSend() throws Exception {
        MuSigTrade trade = trade("trade-1", "short-1", bankAccount());
        CountDownLatch sending = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        when(moderationRequestService.reportUserProfile(any(), anyString())).thenAnswer(invocation -> {
            sending.countDown();
            release.await(10, TimeUnit.SECONDS);
            return 1;
        });
        ExecutorService executor = Executors.newFixedThreadPool(2);
        try {
            Future<?> first = executor.submit(() -> service.reportBannedAccountData(trade, peer));
            assertThat(sending.await(10, TimeUnit.SECONDS)).isTrue();

            executor.submit(() -> service.reportBannedAccountData(trade, peer)).get(10, TimeUnit.SECONDS);
            release.countDown();
            first.get(10, TimeUnit.SECONDS);
        } finally {
            release.countDown();
            executor.shutdownNow();
        }

        verify(moderationRequestService, times(1)).reportUserProfile(eq(peer), anyString());
    }

    @Test
    void aTradeWithoutThePeersAccountDataReportsNothing() {
        MuSigTrade trade = trade("trade-1", "short-1", null);

        service.reportBannedAccountData(trade, peer);

        verify(moderationRequestService, never()).reportUserProfile(any(), anyString());
    }

    // The check reads the live alerts: a ban counts while its alert is in the set
    @Test
    void theAccountDataIsBannedWhileItsAlertIsInTheSet() {
        NationalBankAccountPayload payload = bankAccount();
        AuthorizedAlertData ban = banOfAccountData("DE902");
        assertThat(service.isAccountDataBanned(payload)).isFalse();

        alerts.add(ban);
        assertThat(service.isAccountDataBanned(payload)).isTrue();

        alerts.remove(ban);
        assertThat(service.isAccountDataBanned(payload)).isFalse();
    }

    private static MuSigTrade trade(String id, String shortId, AccountPayload<?> peersAccountPayload) {
        MuSigTrade trade = mock(MuSigTrade.class);
        when(trade.getId()).thenReturn(id);
        when(trade.getShortId()).thenReturn(shortId);
        MuSigTradeParty peerParty = mock(MuSigTradeParty.class);
        when(peerParty.getAccountPayload()).thenReturn(Optional.ofNullable(peersAccountPayload));
        when(trade.getPeer()).thenReturn(peerParty);
        return trade;
    }

    private static NationalBankAccountPayload bankAccount() {
        return new NationalBankAccountPayload("peer-account", "DE", "EUR", Optional.empty(), Optional.empty(),
                Optional.empty(), Optional.empty(), Optional.empty(), "DE902", Optional.empty(), Optional.empty());
    }

    private static MoneroAccountPayload moneroAccountWithViewKey() {
        String address = "86vDmX8UaXdaj9eqKm7nX4xMS3H6tdFRoDGyDXQSk1JTSqN7c8XD8eCxxSAXcUjUF9vv7uDyhXJ6p8FpyKWT7GfnVD7Y3Uj";
        return new MoneroAccountPayload("peer-account", address, false, Optional.empty(), Optional.empty(),
                Optional.empty(), Optional.empty(), true, Optional.of(address), Optional.of(PRIVATE_VIEW_KEY),
                Optional.of(address), Optional.of(0), Optional.of(1));
    }

    private static AuthorizedAlertData banOfAccountData(String bannedAccountData) {
        return new AuthorizedAlertData("ban-1", System.currentTimeMillis(), AlertType.BANNED_ACCOUNT_DATA,
                Optional.empty(), Optional.empty(), false, false, Optional.empty(), Optional.empty(), "1".repeat(40),
                false, Optional.of(bannedAccountData), AppType.DESKTOP);
    }
}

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

import bisq.account.AccountService;
import bisq.bonded_roles.BondedRolesService;
import bisq.bonded_roles.market_price.MarketPriceService;
import bisq.common.application.DevMode;
import bisq.common.market.Market;
import bisq.common.market.MarketRepository;
import bisq.common.observable.Observable;
import bisq.common.observable.collection.ObservableSet;
import bisq.common.observable.map.ObservableHashMap;
import bisq.desktop.ServiceProvider;
import bisq.desktop.testutil.JavaFxToolkitExtension;
import bisq.identity.IdentityService;
import bisq.mu_sig.MuSigService;
import bisq.persistence.DbSubDirectory;
import bisq.persistence.PersistableStore;
import bisq.persistence.Persistence;
import bisq.persistence.PersistenceService;
import bisq.settings.SettingsService;
import bisq.settings.SettingsStore;
import bisq.user.UserService;
import bisq.user.identity.UserIdentityService;
import bisq.user.profile.UserProfileService;
import bisq.user.reputation.ReputationService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;

import java.util.List;
import java.util.concurrent.CompletableFuture;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockingDetails;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

// BU-26 (#4408): the MuSig offerbook after a restart shows the market type, the market and the favourites which the
// user selected before. The first session writes through the persistence of the settings. The second session starts
// from the store which that write handed over, applied as the persistence applies a loaded store. That these fields
// survive the proto bytes of the store is shown by SettingsStoreCompatibilityTest.
// The settings run with their production rate limit: a write within one second of the previous one is skipped and
// written about one second later (store-write-results.md). The restart therefore waits for that trailing write and
// does not depend on the write at shutdown, which a kill or a crash skips.
@ExtendWith(JavaFxToolkitExtension.class)
class MuSigOfferbookRestartTest {
    // A fresh profile starts with XMR/BTC as last other market and as favourite, so the test uses another one
    private static final Market XMR_BTC = MarketRepository.getXmrBtcMarket();
    private static final Market OTHER_MARKET = MarketRepository.getAllNonXMRCryptoCurrencyMarkets().get(0);
    private static final Market BTC_EUR = fiatMarket("EUR");
    private static final Market BTC_CHF = fiatMarket("CHF");

    private boolean wasDevMode;

    @BeforeEach
    void rememberDevMode() {
        wasDevMode = DevMode.isDevMode();
    }

    @AfterEach
    void restoreDevMode() {
        DevMode.setDevMode(wasDevMode);
    }

    // Only dev mode allows the other markets (BT-28#2); outside it a stored other market falls back to a fiat market
    @Test
    void aMarketOfOtherMarketsAndTheFavouritesOfBothTypesSurviveARestart() {
        DevMode.setDevMode(true);
        Persistence<SettingsStore> persistence = persistence();
        SettingsService firstSession = settingsService(persistence);
        firstSession.initialize().join();
        MuSigOfferbookController before = controller(firstSession);
        JavaFxToolkitExtension.runOnFxThread(() -> {
            before.onActivate();
            before.onSelectMarketItem(marketItem(before, BTC_EUR));
            marketItem(before, BTC_EUR).toggleFavourite();
            before.onSelectMarketType(MarketType.OTHER);
            before.onSelectMarketItem(marketItem(before, OTHER_MARKET));
            marketItem(before, OTHER_MARKET).toggleFavourite();
            before.onDeactivate();
        });

        MuSigOfferbookModel model = activatedAfterRestart(firstSession, persistence);

        assertThat(model.getSelectedMarketType().get()).isEqualTo(MarketType.OTHER);
        assertThat(model.getSelectedMarketItem().get().getMarket()).isEqualTo(OTHER_MARKET);
        assertThat(model.getSelectedMarket().get()).isEqualTo(OTHER_MARKET);
        assertThat(model.getFavouriteMarketItems()).extracting(MuSigMarketItem::getMarket)
                .containsExactlyInAnyOrder(XMR_BTC, OTHER_MARKET);
        assertThat(marketItemOf(model, OTHER_MARKET).getIsFavourite().get()).isTrue();

        // Back to the fiat markets of the restarted offerbook: the favourite and the market of that type are kept
        JavaFxToolkitExtension.runOnFxThread(() -> model.getSelectedMarketType().set(MarketType.FIAT));
        assertThat(model.getSelectedMarketItem().get().getMarket()).isEqualTo(BTC_EUR);
        assertThat(model.getFavouriteMarketItems()).extracting(MuSigMarketItem::getMarket).containsExactly(BTC_EUR);
    }

    @Test
    void aFiatMarketSurvivesARestart() {
        Persistence<SettingsStore> persistence = persistence();
        SettingsService firstSession = settingsService(persistence);
        firstSession.initialize().join();
        MuSigOfferbookController before = controller(firstSession);
        JavaFxToolkitExtension.runOnFxThread(() -> {
            before.onActivate();
            before.onSelectMarketItem(marketItem(before, BTC_CHF));
            before.onDeactivate();
        });

        MuSigOfferbookModel model = activatedAfterRestart(firstSession, persistence);

        assertThat(model.getSelectedMarketType().get()).isEqualTo(MarketType.FIAT);
        assertThat(model.getSelectedMarketItem().get().getMarket()).isEqualTo(BTC_CHF);
        assertThat(model.getFavouriteMarketItems()).isEmpty();
    }

    // The session ends without the write at shutdown. A session whose last change was skipped (the usual case, as all
    // changes of a session happen within one second) waits for the trailing write of the settings.
    private static MuSigOfferbookModel activatedAfterRestart(SettingsService firstSession,
                                                             Persistence<SettingsStore> persistence) {
        long writesOfTheSession = mockingDetails(persistence).getInvocations().stream()
                .filter(invocation -> invocation.getMethod().getName().equals("persistAsync"))
                .count();
        int expectedWrites = (int) writesOfTheSession + (firstSession.isDropped() ? 1 : 0);
        @SuppressWarnings("unchecked")
        ArgumentCaptor<SettingsStore> written = ArgumentCaptor.forClass(SettingsStore.class);
        verify(persistence, timeout(10_000).times(expectedWrites)).persistAsync(written.capture());
        List<SettingsStore> writes = written.getAllValues();
        SettingsStore lastWrite = writes.get(writes.size() - 1);

        SettingsService secondSession = settingsService(persistence());
        secondSession.getPersistableStore().applyPersisted(lastWrite);
        secondSession.initialize().join();
        MuSigOfferbookController after = controller(secondSession);
        JavaFxToolkitExtension.runOnFxThread(after::onActivate);
        return after.getModel();
    }

    private static MuSigMarketItem marketItem(MuSigOfferbookController controller, Market market) {
        return marketItemOf(controller.getModel(), market);
    }

    private static MuSigMarketItem marketItemOf(MuSigOfferbookModel model, Market market) {
        return model.getMarketItems().stream()
                .filter(item -> item.getMarket().equals(market))
                .findAny()
                .orElseThrow();
    }

    private static Market fiatMarket(String quoteCurrencyCode) {
        return MarketRepository.getAllFiatMarkets().stream()
                .filter(market -> market.getQuoteCurrencyCode().equals(quoteCurrencyCode))
                .findAny()
                .orElseThrow();
    }

    @SuppressWarnings("unchecked")
    private static Persistence<SettingsStore> persistence() {
        Persistence<SettingsStore> persistence = mock(Persistence.class);
        when(persistence.persistAsync(any())).thenReturn(CompletableFuture.completedFuture(null));
        return persistence;
    }

    @SuppressWarnings("unchecked")
    private static SettingsService settingsService(Persistence<SettingsStore> persistence) {
        PersistenceService persistenceService = mock(PersistenceService.class);
        when(persistenceService.getOrCreatePersistence(any(), eq(DbSubDirectory.SETTINGS), any(PersistableStore.class)))
                .thenReturn((Persistence) persistence);
        return new SettingsService(persistenceService);
    }

    private static MuSigOfferbookController controller(SettingsService settingsService) {
        MuSigService muSigService = mock(MuSigService.class);
        when(muSigService.getObservableOffers()).thenReturn(new ObservableSet<>());
        when(muSigService.getSelectedMuSigOffer()).thenReturn(new Observable<>());
        MarketPriceService marketPriceService = mock(MarketPriceService.class);
        when(marketPriceService.getMarketPriceByCurrencyMap()).thenReturn(new ObservableHashMap<>());
        BondedRolesService bondedRolesService = mock(BondedRolesService.class);
        when(bondedRolesService.getMarketPriceService()).thenReturn(marketPriceService);
        UserProfileService userProfileService = mock(UserProfileService.class);
        when(userProfileService.getUserProfileById()).thenReturn(new ObservableHashMap<>());
        when(userProfileService.getIgnoredUserProfileIds()).thenReturn(new ObservableSet<>());
        UserService userService = mock(UserService.class);
        when(userService.getUserProfileService()).thenReturn(userProfileService);
        when(userService.getUserIdentityService()).thenReturn(mock(UserIdentityService.class));
        when(userService.getReputationService()).thenReturn(mock(ReputationService.class));
        ServiceProvider serviceProvider = mock(ServiceProvider.class);
        when(serviceProvider.getMuSigService()).thenReturn(muSigService);
        when(serviceProvider.getBondedRolesService()).thenReturn(bondedRolesService);
        when(serviceProvider.getUserService()).thenReturn(userService);
        when(serviceProvider.getIdentityService()).thenReturn(mock(IdentityService.class));
        when(serviceProvider.getSettingsService()).thenReturn(settingsService);
        when(serviceProvider.getAccountService()).thenReturn(mock(AccountService.class));
        MuSigOfferbookController[] controller = new MuSigOfferbookController[1];
        JavaFxToolkitExtension.runOnFxThread(() -> controller[0] = new MuSigOfferbookController(serviceProvider));
        return controller[0];
    }
}

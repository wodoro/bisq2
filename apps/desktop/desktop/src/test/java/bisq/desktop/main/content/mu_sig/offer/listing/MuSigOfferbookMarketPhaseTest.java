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
import bisq.desktop.common.Transitions;
import bisq.desktop.testutil.JavaFxToolkitExtension;
import bisq.i18n.Res;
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
import javafx.scene.Scene;
import javafx.scene.control.MenuItem;
import javafx.scene.layout.Pane;
import javafx.stage.Stage;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.parallel.ResourceAccessMode;
import org.junit.jupiter.api.parallel.ResourceLock;

import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

// BT-28#2 and BU-23#0: outside dev mode (BETA) MuSig allows the BTC/fiat markets only (MuSigOfferPolicy), so the
// offerbook lists no other market and shows the market type as a plain title. A stored market or market type of
// another kind falls back to the last fiat market. Dev mode (DEV) keeps both market types.
@ExtendWith(JavaFxToolkitExtension.class)
@ResourceLock(value = "Transitions.settingsService", mode = ResourceAccessMode.READ_WRITE)
class MuSigOfferbookMarketPhaseTest {
    private static final Market XMR_BTC = MarketRepository.getXmrBtcMarket();
    private static final Market BTC_CHF = fiatMarket("CHF");

    private boolean wasDevMode;
    private SettingsService settingsService;
    private MuSigOfferbookController controller;
    private Stage stage;

    @BeforeAll
    static void loadTexts() {
        Res.setAndApplyLanguageTag("en");
    }

    @BeforeEach
    void setUp() {
        wasDevMode = DevMode.isDevMode();
        settingsService = settingsService();
    }

    @AfterEach
    void tearDown() {
        if (stage != null) {
            // Detaching the root deactivates the controller through the view
            JavaFxToolkitExtension.runOnFxThread(() -> {
                stage.getScene().setRoot(new Pane());
                stage.hide();
            });
        } else if (controller != null) {
            JavaFxToolkitExtension.runOnFxThread(controller::onDeactivate);
        }
        DevMode.setDevMode(wasDevMode);
        Transitions.setSettingsService(null);
    }

    @Test
    void inBetaOnlyFiatMarketsAreListedAndTheMarketTypeIsNotSelectable() {
        DevMode.setDevMode(false);
        MuSigOfferbookModel model = activate();

        assertThat(model.getMarketTypeSelectable().get()).isFalse();
        assertThat(model.getSelectedMarketType().get()).isEqualTo(MarketType.FIAT);
        assertThat(model.getMarketItems()).isNotEmpty()
                .allSatisfy(item -> assertThat(item.getMarket().isBtcFiatMarket()).isTrue());

        JavaFxToolkitExtension.runOnFxThread(() -> controller.onSelectMarketType(MarketType.OTHER));

        assertThat(model.getSelectedMarketType().get()).isEqualTo(MarketType.FIAT);
        assertThat(model.getMarketItems())
                .allSatisfy(item -> assertThat(item.getMarket().isBtcFiatMarket()).isTrue());
    }

    @Test
    void inBetaAStoredOtherMarketFallsBackToTheLastFiatMarket() {
        DevMode.setDevMode(false);
        settingsService.setMuSigLastSelectedFiatMarket(BTC_CHF);
        settingsService.setSelectedMuSigMarket(XMR_BTC);

        MuSigOfferbookModel model = activate();

        assertThat(model.getSelectedMarketType().get()).isEqualTo(MarketType.FIAT);
        assertThat(model.getSelectedMarketItem().get().getMarket()).isEqualTo(BTC_CHF);
        assertThat(settingsService.getSelectedMuSigMarket().get()).isEqualTo(BTC_CHF);
    }

    @Test
    void inDevBothMarketTypesAreSelectableAndAStoredOtherMarketIsKept() {
        DevMode.setDevMode(true);
        settingsService.setSelectedMuSigMarket(XMR_BTC);

        MuSigOfferbookModel model = activate();

        assertThat(model.getMarketTypeSelectable().get()).isTrue();
        assertThat(model.getSelectedMarketType().get()).isEqualTo(MarketType.OTHER);
        assertThat(model.getSelectedMarketItem().get().getMarket()).isEqualTo(XMR_BTC);
        assertThat(model.getMarketItems()).extracting(MuSigMarketItem::getMarket)
                .containsExactlyInAnyOrderElementsOf(MarketRepository.getAllCryptoAssetMarkets());
    }

    // The view applies the phase to the market type menu: in BETA a title without popup and without the other markets
    @Test
    void inBetaTheViewShowsTheMarketTypeAsATitleWithoutOtherMarkets() {
        DevMode.setDevMode(false);
        MuSigOfferbookView view = showView();

        JavaFxToolkitExtension.runOnFxThread(() -> {
            assertThat(view.marketTypeMenu().isMouseTransparent()).isTrue();
            assertThat(visibleMarketTypeItems(view)).singleElement()
                    .isInstanceOf(MarketsTypeMenuItem.class)
                    .extracting(item -> ((MarketsTypeMenuItem) item).getMarketType())
                    .isEqualTo(MarketType.FIAT);
        });
    }

    @Test
    void inDevTheViewOffersBothMarketTypes() {
        DevMode.setDevMode(true);
        MuSigOfferbookView view = showView();

        JavaFxToolkitExtension.runOnFxThread(() -> {
            assertThat(view.marketTypeMenu().isMouseTransparent()).isFalse();
            assertThat(visibleMarketTypeItems(view)).hasSize(2);
        });
    }

    @Test
    void theFallbackIsTheLastFiatMarketOrTheDefaultBtcFiatMarket() {
        assertThat(MuSigAllowedMarkets.getFallbackMarket(Optional.of(BTC_CHF))).isEqualTo(BTC_CHF);
        assertThat(MuSigAllowedMarkets.getFallbackMarket(Optional.empty()))
                .isEqualTo(MarketRepository.getDefaultBtcFiatMarket());
        assertThat(MuSigAllowedMarkets.getFallbackMarket(Optional.of(XMR_BTC)))
                .isEqualTo(MarketRepository.getDefaultBtcFiatMarket());
    }

    private MuSigOfferbookModel activate() {
        controller = controller(settingsService);
        JavaFxToolkitExtension.runOnFxThread(controller::onActivate);
        return controller.getModel();
    }

    private MuSigOfferbookView showView() {
        controller = controller(settingsService);
        // The view starts transitions, which read the animation setting. Without animations no transition timer can
        // run after tearDown resets the static setting.
        settingsService.setUseAnimations(false);
        Transitions.setSettingsService(settingsService);
        JavaFxToolkitExtension.runOnFxThread(() -> {
            stage = new Stage();
            stage.setScene(new Scene(controller.getView().getRoot()));
            stage.show();
        });
        return controller.getView();
    }

    private static List<MenuItem> visibleMarketTypeItems(MuSigOfferbookView view) {
        return view.marketTypeMenu().getContextMenu().getItems().stream()
                .filter(MenuItem::isVisible)
                .toList();
    }

    private static Market fiatMarket(String quoteCurrencyCode) {
        return MarketRepository.getAllFiatMarkets().stream()
                .filter(market -> market.getQuoteCurrencyCode().equals(quoteCurrencyCode))
                .findAny()
                .orElseThrow();
    }

    @SuppressWarnings("unchecked")
    private static SettingsService settingsService() {
        Persistence<SettingsStore> persistence = mock(Persistence.class);
        when(persistence.persistAsync(any())).thenReturn(CompletableFuture.completedFuture(null));
        PersistenceService persistenceService = mock(PersistenceService.class);
        when(persistenceService.getOrCreatePersistence(any(), eq(DbSubDirectory.SETTINGS), any(PersistableStore.class)))
                .thenReturn((Persistence) persistence);
        SettingsService settingsService = new SettingsService(persistenceService);
        settingsService.initialize().join();
        return settingsService;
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

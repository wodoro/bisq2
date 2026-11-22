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

package bisq.desktop.main.content.mu_sig.offer.draft.create_offer.direction_and_market;

import bisq.account.AccountService;
import bisq.bonded_roles.market_price.MarketPrice;
import bisq.bonded_roles.market_price.MarketPriceProvider;
import bisq.bonded_roles.market_price.MarketPriceProviderInfo;
import bisq.bonded_roles.market_price.MarketPriceService;
import bisq.common.application.DevMode;
import bisq.common.market.Market;
import bisq.common.market.MarketRepository;
import bisq.common.monetary.PriceQuote;
import bisq.common.observable.Observable;
import bisq.common.observable.map.ObservableHashMap;
import bisq.desktop.ServiceProvider;
import bisq.desktop.main.content.mu_sig.offer.listing.MarketType;
import bisq.desktop.testutil.JavaFxToolkitExtension;
import bisq.i18n.Res;
import bisq.network.identity.NetworkId;
import bisq.offer.mu_sig.MuSigOffer;
import bisq.offer.mu_sig.MuSigOfferbookService;
import bisq.offer.mu_sig.use_case.create_offer.CreateOfferUseCase;
import bisq.offer.price.spec.FixPriceSpec;
import bisq.settings.SettingsService;
import javafx.scene.Scene;
import javafx.scene.layout.Pane;
import javafx.stage.Stage;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

// BT-28#2 and BU-23#0: outside dev mode (BETA) the create offer wizard offers the BTC/fiat markets only and shows no
// market type table with a single row. A market of another kind falls back to the last fiat market.
@ExtendWith(JavaFxToolkitExtension.class)
class MuSigCreateOfferDirectionAndMarketPhaseTest {
    private static final Market XMR_BTC = MarketRepository.getXmrBtcMarket();
    private static final Market BTC_CHF = MarketRepository.getAllFiatMarkets().stream()
            .filter(market -> market.getQuoteCurrencyCode().equals("CHF"))
            .findAny()
            .orElseThrow();

    private boolean wasDevMode;
    private Set<MuSigOffer> offers = Set.of();
    private CreateOfferUseCase createOfferUseCase;
    private MuSigCreateOfferDirectionAndMarketController controller;
    private Stage stage;

    @BeforeAll
    static void loadTexts() {
        Res.setAndApplyLanguageTag("en");
    }

    @BeforeEach
    void setUp() {
        wasDevMode = DevMode.isDevMode();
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
    }

    @Test
    void inBetaTheMarketTypeTableIsHiddenAndOnlyFiatMarketsAreListed() {
        DevMode.setDevMode(false);
        MuSigCreateOfferDirectionAndMarketModel model = activate(BTC_CHF);

        assertThat(model.getMarketTypeSelectable().get()).isFalse();
        assertThat(model.getSelectedMarketTypeListItem().get().getMarketType()).isEqualTo(MarketType.FIAT);

        JavaFxToolkitExtension.runOnFxThread(() ->
                controller.onSelectMarketTypeListItem(new MarketTypeListItem(MarketType.OTHER)));

        assertThat(model.getSelectedMarketTypeListItem().get().getMarketType()).isEqualTo(MarketType.FIAT);
        assertThat(model.getMarketListItems()).isNotEmpty()
                .allSatisfy(item -> assertThat(item.getMarket().isBtcFiatMarket()).isTrue());
    }

    @Test
    void inBetaAMarketOfAnotherKindFallsBackToTheLastFiatMarket() {
        DevMode.setDevMode(false);
        MuSigCreateOfferDirectionAndMarketModel model = activate(XMR_BTC);

        assertThat(createOfferUseCase.getMarketSelection().getMarket()).isEqualTo(BTC_CHF);
        assertThat(model.getSelectedMarketTypeListItem().get().getMarketType()).isEqualTo(MarketType.FIAT);
    }

    @Test
    void inDevBothMarketTypesAreSelectable() {
        DevMode.setDevMode(true);
        MuSigCreateOfferDirectionAndMarketModel model = activate(XMR_BTC);

        assertThat(model.getMarketTypeSelectable().get()).isTrue();
        assertThat(createOfferUseCase.getMarketSelection().getMarket()).isEqualTo(XMR_BTC);
        assertThat(model.getSelectedMarketTypeListItem().get().getMarketType()).isEqualTo(MarketType.OTHER);
        assertThat(model.getMarketListItems()).extracting(MarketListItem::getMarket)
                .containsExactlyInAnyOrderElementsOf(MarketRepository.getAllCryptoAssetMarkets());
    }

    // The view binds the market type table of the market selector popup; the harness cannot open that popup in BETA
    @Test
    void inBetaTheViewHidesTheMarketTypeTable() {
        DevMode.setDevMode(false);
        showView(BTC_CHF);

        JavaFxToolkitExtension.runOnFxThread(() -> {
            assertThat(controller.getView().marketTypeTable().isVisible()).isFalse();
            assertThat(controller.getView().marketTypeTable().isManaged()).isFalse();
        });
    }

    @Test
    void inDevTheViewShowsTheMarketTypeTable() {
        DevMode.setDevMode(true);
        showView(XMR_BTC);

        JavaFxToolkitExtension.runOnFxThread(() -> {
            assertThat(controller.getView().marketTypeTable().isVisible()).isTrue();
            assertThat(controller.getView().marketTypeTable().isManaged()).isTrue();
        });
    }

    // The market table counts the offers which the offerbook lists. An offer of another user outside the price bound
    // is hidden there, so it is not counted here either.
    @Test
    void theMarketTableCountsOnlyListedOffers() {
        DevMode.setDevMode(false);
        offers = Set.of(foreignOffer(100_000), foreignOffer(200_000));

        MuSigCreateOfferDirectionAndMarketModel model = activate(BTC_CHF);

        assertThat(model.getMarketListItems())
                .filteredOn(item -> item.getMarket().equals(BTC_CHF))
                .singleElement()
                .extracting(MarketListItem::getNumOffersAsInteger)
                .isEqualTo(1L);
    }

    private static MuSigOffer foreignOffer(double chf) {
        MuSigOffer offer = mock(MuSigOffer.class);
        when(offer.getMarket()).thenReturn(BTC_CHF);
        when(offer.getPriceSpec()).thenReturn(new FixPriceSpec(PriceQuote.fromFiatPrice(chf, "CHF")));
        when(offer.getMakerNetworkId()).thenReturn(mock(NetworkId.class));
        return offer;
    }

    private void showView(Market market) {
        createController(market);
        JavaFxToolkitExtension.runOnFxThread(() -> {
            stage = new Stage();
            stage.setScene(new Scene(controller.getView().getRoot()));
            stage.show();
        });
    }

    private MuSigCreateOfferDirectionAndMarketModel activate(Market market) {
        createController(market);
        JavaFxToolkitExtension.runOnFxThread(controller::onActivate);
        return controller.getModel();
    }

    private void createController(Market market) {
        MarketPriceService marketPriceService = mock(MarketPriceService.class);
        when(marketPriceService.getMarketPriceByCurrencyMap()).thenReturn(new ObservableHashMap<>());
        when(marketPriceService.hasMarketPrice(any())).thenReturn(true);
        MarketPrice chfPrice = new MarketPrice(PriceQuote.fromFiatPrice(100_000, "CHF"), System.currentTimeMillis(),
                new MarketPriceProviderInfo(MarketPriceProvider.BISQAGGREGATE));
        when(marketPriceService.findMarketPrice(BTC_CHF)).thenReturn(Optional.of(chfPrice));
        MuSigOfferbookService muSigOfferbookService = mock(MuSigOfferbookService.class);
        when(muSigOfferbookService.getOffers()).thenReturn(offers);
        SettingsService settingsService = mock(SettingsService.class, RETURNS_DEEP_STUBS);
        when(settingsService.getMuSigLastSelectedFiatMarket()).thenReturn(new Observable<>(BTC_CHF));
        ServiceProvider serviceProvider = mock(ServiceProvider.class, RETURNS_DEEP_STUBS);
        when(serviceProvider.getBondedRolesService().getMarketPriceService()).thenReturn(marketPriceService);
        when(serviceProvider.getOfferService().getMuSigOfferService().getMuSigOfferbookService())
                .thenReturn(muSigOfferbookService);
        when(serviceProvider.getSettingsService()).thenReturn(settingsService);
        when(serviceProvider.getIdentityService().findAnyIdentityById(any())).thenReturn(Optional.empty());

        createOfferUseCase = new CreateOfferUseCase(marketPriceService,
                settingsService,
                mock(AccountService.class, RETURNS_DEEP_STUBS));
        createOfferUseCase.initialize();
        createOfferUseCase.getMarketSelection().onSetMarket(market);
        JavaFxToolkitExtension.runOnFxThread(() ->
                controller = new MuSigCreateOfferDirectionAndMarketController(serviceProvider, createOfferUseCase, () -> {
                }));
    }
}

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

package bisq.desktop.main.content.mu_sig.offer.draft.create_offer;

import bisq.account.AccountService;
import bisq.account.accounts.Account;
import bisq.account.payment_method.fiat.FiatPaymentMethod;
import bisq.account.payment_method.fiat.FiatPaymentRail;
import bisq.bonded_roles.market_price.MarketPrice;
import bisq.bonded_roles.market_price.MarketPriceProviderInfo;
import bisq.bonded_roles.market_price.MarketPriceService;
import bisq.common.market.Market;
import bisq.common.market.MarketRepository;
import bisq.common.monetary.Fiat;
import bisq.common.monetary.PriceQuote;
import bisq.common.observable.Observable;
import bisq.common.observable.map.ObservableHashMap;
import bisq.desktop.ServiceProvider;
import bisq.desktop.common.Browser;
import bisq.desktop.common.Transitions;
import bisq.desktop.common.view.NavigationTestHost;
import bisq.desktop.components.overlay.Overlay;
import bisq.desktop.navigation.NavigationTarget;
import bisq.desktop.testutil.JavaFxToolkitExtension;
import bisq.offer.Direction;
import bisq.offer.mu_sig.use_case.create_offer.CreateOfferUseCase;
import bisq.offer.mu_sig.use_case.create_offer.amount.AmountSelection;
import bisq.settings.Cookie;
import bisq.settings.DontShowAgainService;
import bisq.settings.SettingsService;
import javafx.scene.Scene;
import javafx.scene.layout.StackPane;
import javafx.stage.Stage;
import javafx.stage.Window;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.parallel.ResourceAccessMode;
import org.junit.jupiter.api.parallel.ResourceLock;
import org.testfx.util.WaitForAsyncUtils;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

// The draft sells Bitcoin for euros with HalCash at a market price of 50,000 EUR and is in the amount and price step
@ExtendWith(JavaFxToolkitExtension.class)
@ResourceLock(value = "Transitions.settingsService", mode = ResourceAccessMode.READ_WRITE)
@ResourceLock(value = "Navigation", mode = ResourceAccessMode.READ_WRITE)
@ResourceLock(value = "Browser", mode = ResourceAccessMode.READ_WRITE)
class MuSigCreateOfferControllerTest {
    private static final Market BTC_EUR = new Market("BTC", "EUR", "Bitcoin", "Euro");

    private CreateOfferUseCase createOfferUseCase;
    private MuSigCreateOfferController controller;
    private NavigationTestHost navigationHost;

    @BeforeEach
    void setUp() {
        SettingsService settingsService = mock(SettingsService.class, RETURNS_DEEP_STUBS);
        when(settingsService.getCookie()).thenReturn(new Cookie());
        when(settingsService.getUseAnimations()).thenReturn(new Observable<>(false));
        Transitions.setSettingsService(settingsService);
        Overlay.settingsService = settingsService;
        // The wiki link of the amount step asks the browser settings
        Browser.initialize(null, settingsService, mock(DontShowAgainService.class));
        MarketPriceService marketPriceService = marketPriceService();
        createOfferUseCase = new CreateOfferUseCase(marketPriceService, settingsService, accountServiceWithHalCash());
        createOfferUseCase.initialize();
        createOfferUseCase.getMarketSelection().onSetMarket(BTC_EUR);
        createOfferUseCase.getDirectionSelection().onSetDisplayDirection(Direction.SELL);
        createOfferUseCase.getAmountSelection().onSetUseBaseCurrencyForAmountInput(false);
        ServiceProvider serviceProvider = mock(ServiceProvider.class, RETURNS_DEEP_STUBS);
        when(serviceProvider.getBondedRolesService().getMarketPriceService()).thenReturn(marketPriceService);
        navigationHost = NavigationTestHost.register(NavigationTarget.MU_SIG_CREATE_OFFER);
        JavaFxToolkitExtension.runOnFxThread(() -> {
            StackPane owner = new StackPane();
            Stage stage = new Stage();
            stage.setScene(new Scene(owner, 600, 600));
            stage.show();
            Overlay.primaryStageOwner = owner;
            controller = new MuSigCreateOfferController(serviceProvider, createOfferUseCase);
            controller.getModel().getCurrentIndex().set(2);
            controller.getModel().getSelectedChildTarget().set(NavigationTarget.MU_SIG_CREATE_OFFER_AMOUNT_AND_PRICE);
        });
    }

    @AfterEach
    void tearDown() {
        JavaFxToolkitExtension.runOnFxThread(() -> List.copyOf(Window.getWindows()).forEach(Window::hide));
        WaitForAsyncUtils.waitForFxEvents();
        navigationHost.close();
        createOfferUseCase.dispose();
        Overlay.primaryStageOwner = null;
        Overlay.settingsService = null;
        Browser.initialize(null, null, null);
        Transitions.setSettingsService(null);
    }

    // Rule 10 of payment-method-amount-step.md
    @Test
    void nextToTheReviewIsRefusedWhileTheAmountDoesNotFitTheStep() {
        AmountSelection amountSelection = createOfferUseCase.getAmountSelection();
        JavaFxToolkitExtension.runOnFxThread(() -> {
            assertRefusedWithAPopup(controller::navigateNext);

            amountSelection.onSetUseRangeAmount(true);
            amountSelection.onSetMinTradeAmountFromInputAmount(Fiat.fromFaceValue(100, "EUR"));
            amountSelection.onSetMaxTradeAmountFromInputAmount(Fiat.fromFaceValue(105, "EUR"));
            assertRefusedWithAPopup(controller::navigateNext);

            amountSelection.onSetMaxTradeAmountFromInputAmount(Fiat.fromFaceValue(110, "EUR"));
            assertNavigatedTo(NavigationTarget.MU_SIG_CREATE_OFFER_REVIEW_OFFER, controller::navigateNext);
        });
    }

    // Rule 19 of trigger-price.md: the market price is already below the trigger price of the selling offer
    @Test
    void backIsNotRefusedByARefusedTriggerPrice() {
        selectRangeWhichFitsTheStep();
        createOfferUseCase.getTriggerPriceSelection().onSetTriggerPrice(Optional.of(PriceQuote.fromFiatPrice(60_000, "EUR")));
        JavaFxToolkitExtension.runOnFxThread(() -> {
            // Its popup needs the wizard in a scene; MuSigTriggerPriceInputTest covers it
            assertNotNavigated(controller::navigateNext);

            assertNavigatedTo(NavigationTarget.MU_SIG_CREATE_OFFER_PAYMENT_METHODS, controller::onBack);
        });
    }

    // A draft which the step and the trigger price allow
    @Test
    void nextToTheReviewIsNotRefusedByATriggerPriceWhichIsNotMet() {
        selectRangeWhichFitsTheStep();
        createOfferUseCase.getTriggerPriceSelection().onSetTriggerPrice(Optional.of(PriceQuote.fromFiatPrice(40_000, "EUR")));

        JavaFxToolkitExtension.runOnFxThread(() ->
                assertNavigatedTo(NavigationTarget.MU_SIG_CREATE_OFFER_REVIEW_OFFER, controller::navigateNext));
        assertThat(createOfferUseCase.getTriggerPrice()).contains(PriceQuote.fromFiatPrice(40_000, "EUR"));
    }

    private void selectRangeWhichFitsTheStep() {
        AmountSelection amountSelection = createOfferUseCase.getAmountSelection();
        amountSelection.onSetUseRangeAmount(true);
        amountSelection.onSetMinTradeAmountFromInputAmount(Fiat.fromFaceValue(100, "EUR"));
        amountSelection.onSetMaxTradeAmountFromInputAmount(Fiat.fromFaceValue(200, "EUR"));
    }

    private void assertRefusedWithAPopup(Runnable navigation) {
        int windows = Window.getWindows().size();
        assertNotNavigated(navigation);
        assertThat(Window.getWindows()).hasSize(windows + 1);
    }

    private void assertNotNavigated(Runnable navigation) {
        navigation.run();
        assertThat(navigationHost.received()).isEmpty();
        assertThat(controller.getModel().getSelectedChildTarget().get())
                .isEqualTo(NavigationTarget.MU_SIG_CREATE_OFFER_AMOUNT_AND_PRICE);
    }

    private void assertNavigatedTo(NavigationTarget target, Runnable navigation) {
        int windows = Window.getWindows().size();
        navigation.run();
        assertThat(Window.getWindows()).hasSize(windows);
        assertThat(navigationHost.received()).containsExactly(target);
    }

    private static MarketPriceService marketPriceService() {
        Map<Market, PriceQuote> quotes = Map.of(MarketRepository.getUSDBitcoinMarket(), PriceQuote.fromFiatPrice(100_000, "USD"),
                BTC_EUR, PriceQuote.fromFiatPrice(50_000, "EUR"));
        MarketPriceService marketPriceService = mock(MarketPriceService.class);
        when(marketPriceService.getMarketPriceByCurrencyMap()).thenReturn(new ObservableHashMap<>());
        when(marketPriceService.findMarketPriceQuote(any())).thenAnswer(invocation ->
                Optional.ofNullable(quotes.get(invocation.getArgument(0, Market.class))));
        when(marketPriceService.getMarketPriceQuoteOrThrow(any())).thenAnswer(invocation ->
                quotes.get(invocation.getArgument(0, Market.class)));
        when(marketPriceService.findMarketPrice(any())).thenAnswer(invocation ->
                Optional.ofNullable(quotes.get(invocation.getArgument(0, Market.class)))
                        .map(quote -> new MarketPrice(quote, System.currentTimeMillis(), mock(MarketPriceProviderInfo.class))));
        return marketPriceService;
    }

    private static AccountService accountServiceWithHalCash() {
        Account<?, ?> account = mock(Account.class);
        when(account.getId()).thenReturn("account-id");
        when(account.getPaymentMethod()).thenAnswer(invocation -> FiatPaymentMethod.fromPaymentRail(FiatPaymentRail.HAL_CASH));
        AccountService accountService = mock(AccountService.class);
        when(accountService.findAccountsForMarket(any())).thenReturn(List.of(account));
        return accountService;
    }
}

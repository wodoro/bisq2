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

package bisq.desktop.main.content.mu_sig.offer.draft.create_offer.amount_and_price.amount;

import bisq.account.AccountService;
import bisq.account.accounts.Account;
import bisq.account.payment_method.fiat.FiatPaymentMethod;
import bisq.account.payment_method.fiat.FiatPaymentRail;
import bisq.bonded_roles.market_price.MarketPriceService;
import bisq.common.market.Market;
import bisq.common.market.MarketRepository;
import bisq.common.monetary.Coin;
import bisq.common.monetary.Fiat;
import bisq.common.monetary.PriceQuote;
import bisq.common.monetary.TradeAmount;
import bisq.common.observable.Observable;
import bisq.common.observable.map.ObservableHashMap;
import bisq.desktop.common.Browser;
import bisq.desktop.testutil.JavaFxToolkitExtension;
import bisq.desktop.testutil.ViewSnapshots;
import bisq.i18n.Res;
import bisq.offer.Direction;
import bisq.offer.mu_sig.PaymentMethodAmountStep;
import bisq.offer.mu_sig.use_case.create_offer.CreateOfferUseCase;
import bisq.offer.mu_sig.use_case.create_offer.amount.AmountSelection;
import bisq.offer.mu_sig.use_case.create_offer.amount.AmountStepViolation;
import bisq.offer.mu_sig.use_case.create_offer.amount.AmountStepViolation.Reason;
import bisq.offer.mu_sig.use_case.create_offer.price.PriceSelection;
import bisq.settings.Cookie;
import bisq.settings.DontShowAgainService;
import bisq.settings.SettingsService;
import javafx.scene.layout.Region;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import javafx.scene.paint.Color;
import javafx.stage.Stage;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.parallel.ResourceAccessMode;
import org.junit.jupiter.api.parallel.ResourceLock;
import org.testfx.util.WaitForAsyncUtils;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.when;

// The note and the reason of rule 10 of payment-method-amount-step.md in the amount column
@ExtendWith(JavaFxToolkitExtension.class)
@ResourceLock(value = "Browser", mode = ResourceAccessMode.READ_WRITE)
class MuSigCreateOfferAmountStepInfoTest {
    private static final PaymentMethodAmountStep HAL_CASH_STEP = new PaymentMethodAmountStep(
            FiatPaymentMethod.fromPaymentRail(FiatPaymentRail.HAL_CASH), Fiat.fromFaceValue(10, "EUR"));

    private final Observable<Boolean> useRangeAmount = new Observable<>(false);
    private Optional<PaymentMethodAmountStep> amountStep = Optional.of(HAL_CASH_STEP);
    private Optional<AmountStepViolation> violation = Optional.empty();

    // The overlay's wiki link asks the browser settings
    @BeforeEach
    void setUp() {
        SettingsService settingsService = mock(SettingsService.class);
        when(settingsService.getCookie()).thenReturn(new Cookie());
        Browser.initialize(null, settingsService, mock(DontShowAgainService.class));
    }

    @AfterEach
    void tearDown() {
        Browser.initialize(null, null, null);
    }

    @Test
    void theInfoFollowsTheDraft() {
        CreateOfferUseCase createOfferUseCase = mock(CreateOfferUseCase.class, RETURNS_DEEP_STUBS);
        doAnswer(invocation -> amountStep).when(createOfferUseCase).findSelectedAmountStep();
        doAnswer(invocation -> violation).when(createOfferUseCase).findAmountStepViolation();
        AmountSelection amountSelection = createOfferUseCase.getAmountSelection();
        doReturn(useRangeAmount).when(amountSelection).useRangeAmountObservable();
        doReturn(Optional.empty()).when(amountSelection).getUserSpecificTradeAmountLimit();
        MuSigCreateOfferAmountController[] controller = new MuSigCreateOfferAmountController[1];
        JavaFxToolkitExtension.runOnFxThread(() -> {
            controller[0] = new MuSigCreateOfferAmountController(createOfferUseCase, new StackPane(), visible -> {
            }, target -> {
            });
            violation = Optional.of(new AmountStepViolation(HAL_CASH_STEP, Reason.FIXED_AMOUNT));
            controller[0].onActivate();
        });
        WaitForAsyncUtils.waitForFxEvents();
        MuSigCreateOfferAmountModel model = controller[0].getModel();
        assertInfo(model, Res.get("muSig.offer.create.amount.amountStep.fixedAmount", "HalCash", "10 EUR"), true);

        violation = Optional.of(new AmountStepViolation(HAL_CASH_STEP, Reason.RANGE_TOO_NARROW));
        useRangeAmount.set(true);
        WaitForAsyncUtils.waitForFxEvents();
        assertInfo(model, Res.get("muSig.offer.create.amount.amountStep.rangeTooNarrow", "HalCash", "10 EUR"), true);

        violation = Optional.empty();
        useRangeAmount.set(false);
        WaitForAsyncUtils.waitForFxEvents();
        assertInfo(model, Res.get("muSig.offer.create.amount.amountStep.note", "HalCash", "10 EUR"), false);

        amountStep = Optional.empty();
        useRangeAmount.set(true);
        WaitForAsyncUtils.waitForFxEvents();
        assertInfo(model, "", false);

        JavaFxToolkitExtension.runOnFxThread(() -> controller[0].onDeactivate());
    }

    // Each of them can change whether the amount fits the step while the step is shown
    @Test
    void aChangeOfEachInputOfTheCheckUpdatesTheInfo() {
        Observable<TradeAmount> fixAmount = new Observable<>(tradeAmount(100));
        Observable<TradeAmount> minAmount = new Observable<>(tradeAmount(100));
        Observable<TradeAmount> maxAmount = new Observable<>(tradeAmount(100));
        Observable<Boolean> useFixPrice = new Observable<>(false);
        Observable<PriceQuote> priceQuote = new Observable<>(PriceQuote.fromFiatPrice(50_000, "EUR"));
        CreateOfferUseCase createOfferUseCase = mock(CreateOfferUseCase.class, RETURNS_DEEP_STUBS);
        doAnswer(invocation -> amountStep).when(createOfferUseCase).findSelectedAmountStep();
        doAnswer(invocation -> violation).when(createOfferUseCase).findAmountStepViolation();
        AmountSelection amountSelection = createOfferUseCase.getAmountSelection();
        doReturn(useRangeAmount).when(amountSelection).useRangeAmountObservable();
        doReturn(fixAmount).when(amountSelection).fixTradeAmountObservable();
        doReturn(minAmount).when(amountSelection).minTradeAmountObservable();
        doReturn(maxAmount).when(amountSelection).maxTradeAmountObservable();
        doReturn(Optional.empty()).when(amountSelection).getUserSpecificTradeAmountLimit();
        PriceSelection priceSelection = createOfferUseCase.getPriceSelection();
        doReturn(useFixPrice).when(priceSelection).useFixPriceObservable();
        doReturn(priceQuote).when(priceSelection).priceQuoteObservable();
        MuSigCreateOfferAmountController controller = activate(createOfferUseCase);

        Map<String, Runnable> changes = new LinkedHashMap<>();
        changes.put("range", () -> useRangeAmount.set(true));
        changes.put("fixed amount", () -> fixAmount.set(tradeAmount(200)));
        changes.put("minimum", () -> minAmount.set(tradeAmount(200)));
        changes.put("maximum", () -> maxAmount.set(tradeAmount(200)));
        changes.put("fixed price", () -> useFixPrice.set(true));
        changes.put("price", () -> priceQuote.set(PriceQuote.fromFiatPrice(51_000, "EUR")));
        changes.forEach((input, change) -> {
            boolean wasViolated = controller.getModel().getIsAmountStepViolated().get();
            violation = wasViolated
                    ? Optional.empty()
                    : Optional.of(new AmountStepViolation(HAL_CASH_STEP, Reason.RANGE_TOO_NARROW));
            JavaFxToolkitExtension.runOnFxThread(change);
            assertThat(controller.getModel().getIsAmountStepViolated().get()).as(input).isNotEqualTo(wasViolated);
        });

        // An update which is queued when the step is left is not applied
        boolean wasViolated = controller.getModel().getIsAmountStepViolated().get();
        JavaFxToolkitExtension.runOnFxThread(() -> {
            violation = wasViolated
                    ? Optional.empty()
                    : Optional.of(new AmountStepViolation(HAL_CASH_STEP, Reason.RANGE_TOO_NARROW));
            maxAmount.set(tradeAmount(300));
            controller.onDeactivate();
        });
        assertThat(controller.getModel().getIsAmountStepViolated().get()).isEqualTo(wasViolated);
    }

    // A typed end beyond the other one drags it along, and a price change converts the ends one after the other. In
    // between, the range is inverted, and a snapshot of such a draft throws.
    @Test
    void theCheckWaitsUntilATransitionOfTheDraftIsDone() {
        CreateOfferUseCase createOfferUseCase = spy(euroDraftWithHalCash());
        List<Throwable> failures = new ArrayList<>();
        doAnswer(invocation -> {
            try {
                return invocation.callRealMethod();
            } catch (Throwable e) {
                failures.add(e);
                throw e;
            }
        }).when(createOfferUseCase).findAmountStepViolation();
        AmountSelection amountSelection = createOfferUseCase.getAmountSelection();
        JavaFxToolkitExtension.runOnFxThread(() -> {
            amountSelection.onSetUseRangeAmount(true);
            amountSelection.onSetMinTradeAmountFromInputAmount(eur(100));
            amountSelection.onSetMaxTradeAmountFromInputAmount(eur(105));
        });
        MuSigCreateOfferAmountController controller = activate(createOfferUseCase);
        MuSigCreateOfferAmountModel model = controller.getModel();
        assertInfo(model, Res.get("muSig.offer.create.amount.amountStep.rangeTooNarrow", "HalCash", "10 EUR"), true);

        JavaFxToolkitExtension.runOnFxThread(() -> amountSelection.onSetMinTradeAmountFromInputAmount(eur(150)));
        JavaFxToolkitExtension.runOnFxThread(() -> amountSelection.onSetMaxTradeAmountFromInputAmount(eur(120)));
        JavaFxToolkitExtension.runOnFxThread(() -> amountSelection.onSetMaxTradeAmountFromInputAmount(eur(125)));
        JavaFxToolkitExtension.runOnFxThread(() -> createOfferUseCase.getPriceSelection().onSetPricePercentage(-0.1));
        JavaFxToolkitExtension.runOnFxThread(() -> createOfferUseCase.getPriceSelection().onSetPricePercentage(0.3));
        assertInfo(model, Res.get("muSig.offer.create.amount.amountStep.rangeTooNarrow", "HalCash", "10 EUR"), true);
        JavaFxToolkitExtension.runOnFxThread(() -> amountSelection.onSetMaxTradeAmountFromInputAmount(eur(200)));
        assertInfo(model, Res.get("muSig.offer.create.amount.amountStep.note", "HalCash", "10 EUR"), false);

        assertThat(failures).isEmpty();
        JavaFxToolkitExtension.runOnFxThread(controller::onDeactivate);
    }

    @Test
    void theInfoIsWrappedWithinTheAmountColumn() {
        JavaFxToolkitExtension.runOnFxThread(() -> {
            MuSigCreateOfferAmountModel model = new MuSigCreateOfferAmountModel();
            VBox amountComponents = new VBox();
            amountComponents.setMinSize(340, 150);
            amountComponents.setMaxSize(340, 150);
            MuSigCreateOfferAmountView view = new MuSigCreateOfferAmountView(model,
                    mock(MuSigCreateOfferAmountController.class), amountComponents);
            view.getRoot().setMaxWidth(340);
            Stage stage = ViewSnapshots.show(view.getRoot(), "bisq-content-bg", 400, 420);
            try {
                assertThat(view.amountStepInfo().getParent().isVisible()).isFalse();
                assertThat(view.amountStepInfo().getParent().isManaged()).isFalse();

                model.getAmountStepInfo().set(Res.get("muSig.offer.create.amount.amountStep.fixedAmount", "HalCash", "10 EUR"));
                model.getIsAmountStepViolated().set(true);
                ViewSnapshots.layout(stage.getScene());

                assertThat(view.amountStepWarningIcon().isVisible()).isTrue();
                // As the reason of the trigger price
                assertThat(view.amountStepInfo().getTextFill()).isEqualTo(Color.web("#e48490"));
                assertThat(ViewSnapshots.isShownInFull(view.amountStepInfo())).isTrue();
                assertThat(((Region) view.amountStepInfo().getParent()).getWidth()).isLessThanOrEqualTo(340);

                // A translation which is 40 percent longer
                String info = model.getAmountStepInfo().get();
                model.getAmountStepInfo().set(info + " " + info.substring(0, info.length() * 2 / 5));
                ViewSnapshots.layout(stage.getScene());
                assertThat(ViewSnapshots.isShownInFull(view.amountStepInfo())).isTrue();

                model.getIsAmountStepViolated().set(false);
                ViewSnapshots.layout(stage.getScene());
                assertThat(view.amountStepWarningIcon().isManaged()).isFalse();
                assertThat(view.amountStepInfo().getTextFill()).isNotEqualTo(Color.web("#e48490"));

                // No single word in a second line
                model.getAmountStepInfo().set("One line");
                ViewSnapshots.layout(stage.getScene());
                double lineHeight = view.amountStepInfo().getHeight();
                model.getAmountStepInfo().set(Res.get("muSig.offer.create.amount.amountStep.note", "HalCash", "10 EUR"));
                ViewSnapshots.layout(stage.getScene());
                assertThat(view.amountStepInfo().getHeight()).isEqualTo(lineHeight);
            } finally {
                ((StackPane) view.getRoot().getParent()).getChildren().clear();
                stage.close();
            }
        });
    }

    // Otherwise the limit is right above the wizard buttons
    @Test
    void theLimitIsCloseBelowTheInfo() {
        JavaFxToolkitExtension.runOnFxThread(() -> {
            MuSigCreateOfferAmountModel model = new MuSigCreateOfferAmountModel();
            model.setAmountLimitInfoLink("Learn more");
            VBox amountComponents = new VBox();
            amountComponents.setMinSize(340, 200);
            amountComponents.setMaxSize(340, 200);
            MuSigCreateOfferAmountView view = new MuSigCreateOfferAmountView(model,
                    mock(MuSigCreateOfferAmountController.class), amountComponents);
            Stage stage = ViewSnapshots.show(view.getRoot(), "bisq-content-bg", 340, 420);
            try {
                model.getShouldShowAmountLimitInfo().set(true);
                model.getAmountLimitInfo().set("You can trade up to 448.86 EUR.");
                model.getLearnMoreVisible().set(true);
                for (String key : List.of("note", "fixedAmount", "rangeTooNarrow")) {
                    String text = Res.get("muSig.offer.create.amount.amountStep." + key, "HalCash", "10 EUR", "EUR");
                    // A translation has room for 40 percent more
                    model.getAmountStepInfo().set(text + " " + text.substring(0, text.length() * 2 / 5));
                    model.getIsAmountStepViolated().set(!key.equals("note"));
                    ViewSnapshots.layout(stage.getScene());

                    Region limit = view.amountLimitInfoBox();
                    Region info = (Region) view.amountStepInfo().getParent();
                    double infoBottom = info.localToScene(info.getLayoutBounds()).getMaxY();
                    double limitTop = limit.localToScene(limit.getLayoutBounds()).getMinY();
                    assertThat(limitTop - infoBottom).as(key).isBetween(-2d, 4d);
                    assertThat(ViewSnapshots.isShownInFull(view.amountStepInfo())).as(key).isTrue();
                    // The room between the slider and the wizard buttons
                    assertThat(limit.localToScene(limit.getLayoutBounds()).getMaxY()
                            - info.localToScene(info.getLayoutBounds()).getMinY()).as(key).isLessThanOrEqualTo(74);
                }
            } finally {
                ((StackPane) view.getRoot().getParent()).getChildren().clear();
                stage.close();
            }
        });
    }

    private static MuSigCreateOfferAmountController activate(CreateOfferUseCase createOfferUseCase) {
        MuSigCreateOfferAmountController[] controller = new MuSigCreateOfferAmountController[1];
        JavaFxToolkitExtension.runOnFxThread(() -> {
            controller[0] = new MuSigCreateOfferAmountController(createOfferUseCase, new StackPane(), visible -> {
            }, target -> {
            });
            controller[0].onActivate();
        });
        return controller[0];
    }

    // At a market price of 50,000 EUR
    private static CreateOfferUseCase euroDraftWithHalCash() {
        Market usdMarket = MarketRepository.getUSDBitcoinMarket();
        Market eurMarket = new Market("BTC", "EUR", "Bitcoin", "Euro");
        Map<Market, PriceQuote> quotes = Map.of(usdMarket, PriceQuote.fromFiatPrice(100_000, "USD"),
                eurMarket, PriceQuote.fromFiatPrice(50_000, "EUR"));
        MarketPriceService marketPriceService = mock(MarketPriceService.class);
        when(marketPriceService.getMarketPriceByCurrencyMap()).thenReturn(new ObservableHashMap<>());
        when(marketPriceService.findMarketPriceQuote(any())).thenAnswer(invocation ->
                Optional.ofNullable(quotes.get(invocation.getArgument(0, Market.class))));
        when(marketPriceService.getMarketPriceQuoteOrThrow(any())).thenAnswer(invocation ->
                quotes.get(invocation.getArgument(0, Market.class)));
        SettingsService settingsService = mock(SettingsService.class);
        when(settingsService.getCookie()).thenReturn(new Cookie());
        AccountService accountService = mock(AccountService.class);
        Account<?, ?> account = mock(Account.class);
        when(account.getId()).thenReturn("account-id");
        when(account.getPaymentMethod()).thenAnswer(invocation -> HAL_CASH_STEP.paymentMethod());
        when(accountService.findAccountsForMarket(any())).thenReturn(List.of(account));
        CreateOfferUseCase createOfferUseCase = new CreateOfferUseCase(marketPriceService, settingsService, accountService);
        createOfferUseCase.initialize();
        createOfferUseCase.getMarketSelection().onSetMarket(eurMarket);
        createOfferUseCase.getDirectionSelection().onSetDisplayDirection(Direction.BUY);
        createOfferUseCase.getAmountSelection().onSetUseBaseCurrencyForAmountInput(false);
        return createOfferUseCase;
    }

    private static TradeAmount tradeAmount(long euros) {
        return new TradeAmount(Coin.asBtcFromValue(2_000 * euros), eur(euros));
    }

    private static Fiat eur(long faceValue) {
        return Fiat.fromFaceValue(faceValue, "EUR");
    }

    private static void assertInfo(MuSigCreateOfferAmountModel model, String info, boolean violated) {
        assertThat(model.getAmountStepInfo().get()).isEqualTo(info);
        assertThat(model.getIsAmountStepViolated().get()).isEqualTo(violated);
    }
}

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

package bisq.desktop.main.content.mu_sig.offer.draft.create_offer.amount_and_price.price;

import bisq.bonded_roles.market_price.MarketPriceService;
import bisq.common.locale.LocaleRepository;
import bisq.common.market.Market;
import bisq.common.market.MarketRepository;
import bisq.common.monetary.PriceQuote;
import bisq.common.observable.Observable;
import bisq.common.observable.map.ObservableHashMap;
import bisq.desktop.CssConfig;
import bisq.desktop.ServiceProvider;
import bisq.desktop.common.Transitions;
import bisq.desktop.components.overlay.Overlay;
import bisq.desktop.testutil.DesktopUiTest;
import bisq.i18n.Res;
import bisq.offer.Direction;
import bisq.offer.mu_sig.use_case.create_offer.CreateOfferUseCase;
import bisq.offer.mu_sig.use_case.create_offer.direction.DirectionSelection;
import bisq.offer.mu_sig.use_case.create_offer.market.MarketSelection;
import bisq.offer.mu_sig.use_case.create_offer.price.PriceSelection;
import bisq.offer.mu_sig.use_case.create_offer.price.TriggerPriceSelection;
import bisq.offer.mu_sig.use_case.dependencies.CreateOfferDraftCookieStore;
import bisq.presentation.formatters.DefaultNumberFormatter;
import bisq.presentation.formatters.PercentageFormatter;
import bisq.presentation.formatters.PriceFormatter;
import bisq.settings.SettingsService;
import javafx.css.PseudoClass;
import javafx.event.Event;
import javafx.geometry.Bounds;
import javafx.scene.Scene;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.Slider;
import javafx.scene.control.TextInputControl;
import javafx.scene.input.KeyCode;
import javafx.scene.layout.Region;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import javafx.stage.Stage;
import javafx.stage.Window;
import javafx.stage.WindowEvent;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.ResourceAccessMode;
import org.junit.jupiter.api.parallel.ResourceLock;
import org.testfx.api.FxRobot;
import org.testfx.framework.junit5.Start;
import org.testfx.util.WaitForAsyncUtils;

import java.lang.reflect.Field;
import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.function.Consumer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

// The inputs of the price of the offer, with the real draft. The market price is 65,000 USD, so the lower limit of the price
// is 58,500 USD.
@DesktopUiTest
@ResourceLock(value = "Transitions.settingsService", mode = ResourceAccessMode.READ_WRITE)
class MuSigCreateOfferPriceStepTest {
    private static final Market BTC_USD = MarketRepository.getUSDBitcoinMarket();
    private static final Market XMR_BTC = MarketRepository.getXmrBtcMarket();
    private static final List<String> NO_NUMBERS = List.of("66k", "60k", "6e4", "1e5", "1/2", "0x1p3", "66000d", "NaN",
            "Infinity", "$66000", "$66,000", "-66000", "+66000", "66000 USD", "66000\u066b50", "66000\u00b750",
            "\u0666\u0666\u0660", "6\u0666", "\uff16\uff16", "abc", ".", ",", "..", "  ");
    private static final List<String> AMBIGUOUS_NUMBERS = List.of("66.000", "66,000", "0066,000", "66.000,00", "66,000.00",
            "66 000", "66\u00a0000", "66'000", "66\u2019000", "1.2.3");
    private static final List<String> TOO_LONG_NUMBERS = List.of("6666666666666666", "123456789012345678901", "6".repeat(50));
    private static final List<String> NOT_POSITIVE_NUMBERS = List.of("0", "0.00");

    private MarketSelection marketSelection;
    private PriceSelection priceSelection;
    private MuSigCreateOfferPriceController controller;
    private TextInputControl textField;
    private Button otherFocusTarget;
    private Locale previousLocale;
    private DecimalFormatSymbols previousPercentageSymbols;
    private DecimalFormatSymbols previousParserSymbols;

    @Start
    void start(Stage stage) {
        previousLocale = LocaleRepository.getDefaultLocale();
        LocaleRepository.setDefaultLocale(Locale.US);
        previousPercentageSymbols = percentageFormat().getDecimalFormatSymbols();
        previousParserSymbols = DefaultNumberFormatter.DEFAULT_NUMBER_FORMAT.getDecimalFormatSymbols();
        showPercentagesIn(Locale.US);
        SettingsService settingsService = mock(SettingsService.class);
        when(settingsService.getUseAnimations()).thenReturn(new Observable<>(false));
        Transitions.setSettingsService(settingsService);
        Overlay.settingsService = settingsService;

        MarketPriceService marketPriceService = mock(MarketPriceService.class);
        when(marketPriceService.getMarketPriceByCurrencyMap()).thenReturn(new ObservableHashMap<>());
        when(marketPriceService.findMarketPrice(any())).thenReturn(Optional.empty());
        when(marketPriceService.findMarketPriceQuote(any())).thenAnswer(invocation -> Optional.of(
                BTC_USD.equals(invocation.getArgument(0))
                        ? PriceQuote.fromFiatPrice(65_000, "USD")
                        : PriceQuote.fromAltCoinPrice(0.004, "XMR")));
        Object draftLock = new Object();
        CreateOfferDraftCookieStore cookieStore = mock(CreateOfferDraftCookieStore.class);
        marketSelection = new MarketSelection(draftLock);
        DirectionSelection directionSelection = new DirectionSelection(cookieStore, draftLock);
        priceSelection = new PriceSelection(marketPriceService, marketSelection, cookieStore, draftLock);
        TriggerPriceSelection triggerPriceSelection = new TriggerPriceSelection(marketPriceService, marketSelection,
                directionSelection, priceSelection, draftLock);
        marketSelection.onSetMarket(BTC_USD);
        directionSelection.onSetDisplayDirection(Direction.SELL);
        priceSelection.initialize();
        triggerPriceSelection.initialize();
        CreateOfferUseCase createOfferUseCase = mock(CreateOfferUseCase.class);
        when(createOfferUseCase.getMarket()).thenAnswer(invocation -> marketSelection.getMarket());
        when(createOfferUseCase.getMarketSelection()).thenReturn(marketSelection);
        when(createOfferUseCase.getDirectionSelection()).thenReturn(directionSelection);
        when(createOfferUseCase.getPriceSelection()).thenReturn(priceSelection);
        when(createOfferUseCase.getTriggerPriceSelection()).thenReturn(triggerPriceSelection);
        ServiceProvider serviceProvider = mock(ServiceProvider.class, RETURNS_DEEP_STUBS);
        when(serviceProvider.getBondedRolesService().getMarketPriceService()).thenReturn(marketPriceService);

        StackPane owner = new StackPane();
        controller = new MuSigCreateOfferPriceController(serviceProvider, createOfferUseCase, owner, visible -> {
        });
        textField = controller.getView().fixedPriceInput();
        otherFocusTarget = new Button("elsewhere");
        owner.getChildren().add(new VBox(otherFocusTarget, controller.getView().getRoot()));
        stage.setScene(new Scene(owner, 640, 480));
        stage.show();
        stage.toFront();
        Overlay.primaryStageOwner = owner;
    }

    @AfterEach
    void tearDown(FxRobot robot) {
        robot.interact(() -> {
            ((StackPane) otherFocusTarget.getScene().getRoot()).getChildren().clear();
            List.copyOf(Window.getWindows()).forEach(Window::hide);
        });
        LocaleRepository.setDefaultLocale(previousLocale);
        percentageFormat().setDecimalFormatSymbols(previousPercentageSymbols);
        DefaultNumberFormatter.DEFAULT_NUMBER_FORMAT.setDecimalFormatSymbols(previousParserSymbols);
        Overlay.primaryStageOwner = null;
        Overlay.settingsService = null;
        Transitions.setSettingsService(null);
    }

    // The parser would take 66,000 as 66, and the limits would change that to a price 10 percent below the market price
    @Test
    void aThousandsSeparatorIsNotTakenAsADecimalSeparator(FxRobot robot) {
        useFixedPrice(robot);
        for (String text : List.of("66,000", "66.000", "0066,000")) {
            edit(robot, text);
            leave(robot);

            assertThat(priceSelection.getPriceQuote()).as(text).isEqualTo(PriceQuote.fromFiatPrice(65_000, "USD"));
            assertThat(textField.getText()).as(text).isEqualTo(text);
            assertThat(errorLabel().isVisible()).as(text).isTrue();
            assertThat(errorLabel().getText()).as(text).isEqualTo(Res.get("muSig.offer.create.price.ambiguous"));
            int windows = Window.getWindows().size();
            robot.interact(() -> assertThat(controller.validate(true)).as(text).isFalse());
            assertThat(Window.getWindows()).as(text).hasSize(windows + 1);
            assertThat(isLabelShown(Res.get("muSig.offer.create.price.ambiguous.warning"))).as(text).isTrue();
            closePopup(robot);
        }

        edit(robot, "66000");
        leave(robot);
        assertThat(priceSelection.getPriceQuote()).isEqualTo(PriceQuote.fromFiatPrice(66_000, "USD"));
        assertThat(textField.getText()).isEqualTo("66000.00");
        assertThat(errorLabel().isVisible()).isFalse();
        robot.interact(() -> assertThat(controller.validate(true)).isTrue());
    }

    // Without the dropped characters 66k would read as 66, which the limits change to 58,500, and 1e5 as 15
    @Test
    void aTypedTextWhichIsNoPlainNumberIsRefusedWithItsReason(FxRobot robot) {
        useFixedPrice(robot);
        SoftAssertions softly = new SoftAssertions();
        assertRefused(softly, robot, NO_NUMBERS, text -> typeText(robot, text), "noNumber");
        assertRefused(softly, robot, AMBIGUOUS_NUMBERS, text -> typeText(robot, text), "ambiguous");
        assertRefused(softly, robot, TOO_LONG_NUMBERS, text -> typeText(robot, text), "tooLong");
        assertRefused(softly, robot, NOT_POSITIVE_NUMBERS, text -> typeText(robot, text), "notPositive");
        softly.assertAll();
    }

    @Test
    void aPastedTextWhichIsNoPlainNumberIsRefusedWithItsReason(FxRobot robot) {
        useFixedPrice(robot);
        SoftAssertions softly = new SoftAssertions();
        assertRefused(softly, robot, NO_NUMBERS, text -> pasteText(robot, text), "noNumber");
        assertRefused(softly, robot, AMBIGUOUS_NUMBERS, text -> pasteText(robot, text), "ambiguous");
        assertRefused(softly, robot, TOO_LONG_NUMBERS, text -> pasteText(robot, text), "tooLong");
        assertRefused(softly, robot, NOT_POSITIVE_NUMBERS, text -> pasteText(robot, text), "notPositive");
        softly.assertAll();
    }

    @Test
    void aPlainNumberIsTakenAsItIsMeant(FxRobot robot) {
        useFixedPrice(robot);
        SoftAssertions softly = new SoftAssertions();
        Map<String, Double> priceByText = Map.of("66000", 66_000d, "66000,5", 66_000.5, "66000.", 66_000d,
                " 66000 ", 66_000d, "66000.00", 66_000d, "066000", 66_000d, "66000.129", 66_000.129);
        for (boolean pasted : List.of(false, true)) {
            priceByText.forEach((text, price) -> {
                resetDraftPrice(robot);
                if (pasted) {
                    pasteText(robot, text);
                } else {
                    typeText(robot, text);
                }
                leave(robot);
                softly.assertThat(priceSelection.getPriceQuote()).as(text).isEqualTo(PriceQuote.fromFiatPrice(price, "USD"));
                softly.assertThat(errorLabel().isVisible()).as(text).isFalse();
                robot.interact(() -> softly.assertThat(controller.validate(true)).as(text).isTrue());
            });
        }
        softly.assertAll();
    }

    // Without its last characters it would read as another price
    @Test
    void aTextWhichIsLongerThanAPriceIsRefusedWithItsReason(FxRobot robot) {
        useFixedPrice(robot);
        SoftAssertions softly = new SoftAssertions();
        assertRefused(softly, robot, () -> pasteText(robot, "6".repeat(500)), "6".repeat(51), "tooLong");
        assertRefused(softly, robot, () -> pasteText(robot, "0".repeat(46) + "66000"), "0".repeat(46) + "66000", "tooLong");
        assertRefused(softly, robot, () -> pasteText(robot, "a".repeat(500)), "a".repeat(51), "noNumber");
        softly.assertAll();
    }

    // The text control drops a line break, which would join the digits of two lines
    @Test
    void aPastedLineBreakIsNoPartOfAPrice(FxRobot robot) {
        useFixedPrice(robot);
        SoftAssertions softly = new SoftAssertions();
        assertRefused(softly, robot, () -> pasteText(robot, "66\n000"), "66 000", "ambiguous");
        softly.assertAll();

        pasteText(robot, "66000\r\n");
        leave(robot);
        assertThat(priceSelection.getPriceQuote()).isEqualTo(PriceQuote.fromFiatPrice(66_000, "USD"));
    }

    @Test
    void aRefusedPriceCanBeCorrected(FxRobot robot) {
        useFixedPrice(robot);
        typeText(robot, "66000k");
        leave(robot);
        robot.interact(textField::requestFocus);
        robot.interact(() -> textField.deleteText(5, 6));
        leave(robot);

        assertThat(priceSelection.getPriceQuote()).isEqualTo(PriceQuote.fromFiatPrice(66_000, "USD"));
        assertThat(textField.getText()).isEqualTo("66000.00");
        assertThat(errorLabel().isVisible()).isFalse();
        robot.interact(() -> assertThat(controller.validate(true)).isTrue());
    }

    @Test
    void aTextWithTwoSeparatorsIsNoPriceInBitcoin(FxRobot robot) {
        showMarket(robot, XMR_BTC);
        useFixedPrice(robot);
        PriceQuote price = priceSelection.getPriceQuote();
        typeText(robot, "0.003.1");
        leave(robot);

        assertThat(priceSelection.getPriceQuote()).isEqualTo(price);
        assertThat(textField.getText()).isEqualTo("0.003.1");
        assertThat(errorLabel().getText()).isEqualTo(Res.get("muSig.offer.create.price.noNumber", "0.0035"));
    }

    // The field and the parser take ASCII digits with a point or a comma only
    @Test
    void aLocaleWithOtherDigitsShowsThePriceWithTheDigitsOfTheField(FxRobot robot) {
        SoftAssertions softly = new SoftAssertions();
        for (String tag : List.of("ar-EG", "fa-IR", "bn", "mr-IN", "ne-NP")) {
            LocaleRepository.setDefaultLocale(Locale.forLanguageTag(tag));
            useFixedPrice(robot);
            softly.assertThat(textField.getText()).as(tag).isEqualTo("65000.00");
            robot.interact(textField::requestFocus);
            leave(robot);
            softly.assertThat(textField.getText()).as(tag).isEqualTo("65000.00");
            softly.assertThat(priceSelection.getPriceQuote()).as(tag).isEqualTo(PriceQuote.fromFiatPrice(65_000, "USD"));
            for (boolean calledFromNext : List.of(true, false)) {
                int windows = Window.getWindows().size();
                robot.interact(() -> softly.assertThat(controller.validate(calledFromNext)).as(tag).isTrue());
                if (Window.getWindows().size() > windows) {
                    closePopup(robot);
                }
            }
            typeText(robot, "66001");
            leave(robot);
            softly.assertThat(textField.getText()).as(tag).isEqualTo("66001.00");
            for (boolean calledFromNext : List.of(true, false)) {
                int windows = Window.getWindows().size();
                robot.interact(() -> softly.assertThat(controller.validate(calledFromNext)).as(tag).isTrue());
                if (Window.getWindows().size() > windows) {
                    closePopup(robot);
                }
            }
            resetDraftPrice(robot);
            robot.interact(() -> controller.usePercentagePrice());
            WaitForAsyncUtils.waitForFxEvents();
        }
        softly.assertAll();
    }

    // As the trigger price, a decimal comma of the locale is no other separator
    @Test
    void aLocaleWithADecimalCommaShowsThePriceWithIt(FxRobot robot) {
        LocaleRepository.setDefaultLocale(Locale.GERMANY);
        useFixedPrice(robot);
        assertThat(textField.getText()).isEqualTo("65000,00");
        robot.interact(() -> assertThat(controller.validate(true)).isTrue());
    }

    // The percentage has its own input rule. The field keeps a typed letter, so that the user sees it, and the text is
    // no percentage: the draft keeps its percentage. A text longer than the field is not taken
    @Test
    void thePercentageTakesNoLetter(FxRobot robot) {
        TextInputControl percentageInput = controller.getView().percentageInput();
        double percentage = priceSelection.getPricePercentage();
        robot.interact(() -> {
            percentageInput.requestFocus();
            percentageInput.selectAll();
        });
        robot.write("5k");
        WaitForAsyncUtils.waitForFxEvents();
        assertThat(percentageInput.getText()).isEqualTo("5k");
        robot.interact(() -> percentageInput.setText("1".repeat(15)));
        assertThat(percentageInput.getText()).isEqualTo("5k");
        robot.interact(() -> otherFocusTarget.requestFocus());
        WaitForAsyncUtils.waitForFxEvents();

        assertThat(priceSelection.getPricePercentage()).isEqualTo(percentage);
        robot.interact(() -> assertThat(controller.validate(false)).isFalse());
    }

    // A minus sign which the field does not take (U+2212 of a keyboard layout) would leave the positive number, which
    // then became the percentage. The text stays as typed, and the draft keeps its percentage
    @Test
    void aMinusSignWhichIsNoPartOfAPercentageIsShownAndRefused(FxRobot robot) {
        TextInputControl percentageInput = controller.getView().percentageInput();
        double percentage = priceSelection.getPricePercentage();
        robot.interact(() -> {
            percentageInput.requestFocus();
            percentageInput.selectAll();
        });
        robot.write("\u22123", 0);
        WaitForAsyncUtils.waitForFxEvents();
        assertThat(percentageInput.getText()).isEqualTo("\u22123");
        robot.interact(() -> otherFocusTarget.requestFocus());
        WaitForAsyncUtils.waitForFxEvents();

        assertThat(percentageInput.getText()).isEqualTo("\u22123");
        assertThat(priceSelection.getPricePercentage()).isEqualTo(percentage);
        robot.interact(() -> assertThat(controller.validate(false)).isFalse());
    }

    // A refused text would be replaced by the one before it, which becomes the percentage when the focus leaves the field
    @Test
    void aLocaleWithOtherDigitsShowsThePercentageOfTheDraft(FxRobot robot) {
        SoftAssertions softly = new SoftAssertions();
        for (String tag : List.of("bn", "ar-EG", "fa-IR", "sv", "hr")) {
            showPercentagesIn(Locale.forLanguageTag(tag));
            showMarket(robot, BTC_USD);
            softly.assertThat(controller.getView().percentageInput().getText()).as(tag).isNotEmpty();
            assertPercentageIsKept(softly, robot, tag, 0);

            typePercentage(robot, "5");
            assertPercentageIsKept(softly, robot, tag, 0.05);
            robot.interact(() -> controller.getView().priceSlider().requestFocus());
            robot.push(KeyCode.LEFT).push(KeyCode.LEFT).push(KeyCode.LEFT).push(KeyCode.LEFT);
            WaitForAsyncUtils.waitForFxEvents();
            assertPercentageIsKept(softly, robot, tag, 0.01);

            useFixedPrice(robot);
            typeText(robot, "65000");
            leave(robot);
            robot.interact(() -> controller.usePercentagePrice());
            WaitForAsyncUtils.waitForFxEvents();
            assertPercentageIsKept(softly, robot, tag, 0);
            softly.assertThat(priceSelection.getPriceQuote()).as(tag).isEqualTo(PriceQuote.fromFiatPrice(65_000, "USD"));

            typePercentage(robot, "-3");
            assertPercentageIsKept(softly, robot, tag, -0.03);
            robot.interact(() -> priceSelection.onSetPricePercentage(0));
            WaitForAsyncUtils.waitForFxEvents();
        }
        softly.assertAll();
    }

    @Test
    void aLocaleWithADecimalCommaShowsThePercentageWithIt(FxRobot robot) {
        showPercentagesIn(Locale.GERMANY);
        typePercentage(robot, "-3.5");
        assertThat(controller.getView().percentageInput().getText()).isEqualTo("-3,50");
        assertThat(priceSelection.getPricePercentage()).isCloseTo(-0.035, within(0.000001));
        robot.interact(() -> assertThat(controller.validate(true)).isTrue());
    }

    // The language of the system can be another one than the language of the app
    @Test
    void aSystemWithOtherDigitsReadsThePercentageOfTheField(FxRobot robot) {
        SoftAssertions softly = new SoftAssertions();
        for (String tag : List.of("bn", "sv")) {
            parseNumbersIn(Locale.forLanguageTag(tag));
            typePercentage(robot, "5,5");
            assertPercentageIsKept(softly, robot, tag, 0.055);
            typePercentage(robot, "-3");
            assertPercentageIsKept(softly, robot, tag, -0.03);
        }
        softly.assertAll();
    }

    // As the percentage, a cleared field is an aborted edit
    @Test
    void aClearedFieldShowsThePriceOfTheDraftAgain(FxRobot robot) {
        useFixedPrice(robot);
        edit(robot, "66,000");
        leave(robot);
        robot.interact(() -> {
            textField.requestFocus();
            textField.clear();
        });
        leave(robot);

        assertThat(textField.getText()).isEqualTo("65000.00");
        assertThat(errorLabel().isVisible()).isFalse();
        robot.interact(() -> assertThat(controller.validate(true)).isTrue());
    }

    @Test
    void aDecimalCommaIsUnderstood(FxRobot robot) {
        useFixedPrice(robot);
        edit(robot, "66000,5");
        leave(robot);

        assertThat(priceSelection.getPriceQuote()).isEqualTo(PriceQuote.fromFiatPrice(66_000.5, "USD"));
        robot.interact(() -> assertThat(controller.validate(true)).isTrue());
    }

    // A refused fixed price must not stop the maker from creating an offer with a market based price
    @Test
    void theRelativePriceDropsARefusedFixedPrice(FxRobot robot) {
        useFixedPrice(robot);
        edit(robot, "66,000");
        leave(robot);

        robot.interact(() -> controller.usePercentagePrice());
        WaitForAsyncUtils.waitForFxEvents();
        robot.interact(() -> assertThat(controller.validate(true)).isTrue());

        useFixedPrice(robot);
        assertThat(textField.getText()).isEqualTo("65000.00");
        robot.interact(() -> assertThat(controller.validate(true)).isTrue());
    }

    // A price in Bitcoin has no thousands, and it needs its decimals
    @Test
    void aPriceInBitcoinCanHaveThreeAndMoreDecimals(FxRobot robot) {
        showMarket(robot, XMR_BTC);
        useFixedPrice(robot);
        edit(robot, "0,00412");
        leave(robot);

        assertThat(priceSelection.getPriceQuote()).isEqualTo(PriceQuote.fromAltCoinPrice(0.00412, "XMR"));
        robot.interact(() -> assertThat(controller.validate(true)).isTrue());
    }

    // The value of the slider goes from 0 to 1, so the increment of 10 which a slider has by default would go to a limit
    @Test
    void anArrowKeyChangesThePercentageByOnePercentPoint(FxRobot robot) {
        robot.interact(() -> controller.getView().priceSlider().requestFocus());

        robot.push(KeyCode.RIGHT);
        WaitForAsyncUtils.waitForFxEvents();
        assertThat(priceSelection.getPricePercentage()).isCloseTo(0.01, within(0.000001));
        assertThat(controller.getView().percentageInput().getText()).isEqualTo("1.00");

        robot.push(KeyCode.LEFT).push(KeyCode.LEFT);
        WaitForAsyncUtils.waitForFxEvents();
        assertThat(priceSelection.getPricePercentage()).isCloseTo(-0.01, within(0.000001));
        assertThat(controller.getView().percentageInput().getText()).isEqualTo("-1.00");
    }

    // The focus leaves the percentage field for the slider. The slider then shows the typed percentage, and an arrow
    // key moves on from it
    @Test
    void theSliderShowsATypedPercentageWhenItGetsTheFocus(FxRobot robot) {
        TextInputControl percentageInput = controller.getView().percentageInput();
        robot.interact(() -> {
            percentageInput.requestFocus();
            percentageInput.selectAll();
        });
        robot.write("5");
        robot.interact(() -> controller.getView().priceSlider().requestFocus());
        WaitForAsyncUtils.waitForFxEvents();
        assertThat(priceSelection.getPricePercentage()).isCloseTo(0.05, within(0.000001));
        Slider slider = controller.getView().priceSlider();
        // The slider spans -10 % to 50 %
        double sliderValueForFivePercent = slider.getMin() + 0.25 * (slider.getMax() - slider.getMin());
        assertThat(slider.getValue()).isCloseTo(sliderValueForFivePercent, within(0.000001));

        robot.push(KeyCode.RIGHT);
        WaitForAsyncUtils.waitForFxEvents();
        assertThat(priceSelection.getPricePercentage()).isCloseTo(0.06, within(0.000001));
    }

    // The price limits change a price outside of them to the nearest limit. A notice names the limit, and the step
    // can still be left
    @Test
    void aPriceOutsideTheLimitsIsSetToTheLimitWithANotice(FxRobot robot) {
        useFixedPrice(robot);
        edit(robot, "66");
        leave(robot);

        PriceQuote lowerLimit = PriceQuote.fromFiatPrice(58_500, "USD");
        assertThat(priceSelection.getPriceQuote()).isEqualTo(lowerLimit);
        assertThat(controller.getView().limitNotice().isVisible()).isTrue();
        assertThat(controller.getView().limitNotice().getText())
                .isEqualTo(Res.get("muSig.offer.create.price.limited", PriceFormatter.format(lowerLimit)));
        assertThat(textField.getText()).isEqualTo("58500.00");
        robot.interact(() -> assertThat(controller.validate(true)).isTrue());

        edit(robot, "66000");
        leave(robot);
        assertThat(controller.getView().limitNotice().isVisible()).isFalse();
    }

    // A refused text replaces the notice of the earlier text. The step has no height to spare, so the notice does not
    // change its height
    @Test
    void aPercentageOutsideTheLimitsIsSetToTheLimitWithANotice(FxRobot robot) {
        useTheStylesheetsOfTheApp(robot);
        double stepHeight = stepHeight(robot);
        typePercentage(robot, "60");

        Label notice = controller.getView().limitNotice();
        assertThat(priceSelection.getPricePercentage()).isEqualTo(0.5);
        assertThat(notice.isVisible()).isTrue();
        assertThat(notice.getText())
                .isEqualTo(Res.get("muSig.offer.create.price.limited", "+50.00%"));
        assertThat(controller.getView().percentageInput().getText()).isEqualTo("50.00");
        assertThat(stepHeight(robot)).isEqualTo(stepHeight);
        robot.interact(() -> assertThat(controller.validate(true)).isTrue());

        typePercentage(robot, "5k");
        assertThat(notice.isVisible()).isFalse();

        typePercentage(robot, "60");
        typePercentage(robot, "5");
        assertThat(notice.isVisible()).isFalse();
    }

    // The notice takes one line of the stylesheet's height above the slider, and the thumb, which the stylesheet moves
    // above its track, does not cover it
    @Test
    void theNoticeTakesOneLineWhichTheThumbOfTheSliderDoesNotCover(FxRobot robot) {
        useTheStylesheetsOfTheApp(robot);
        typePercentage(robot, "60");
        robot.interact(() -> controller.getView().getRoot().getScene().getRoot().layout());

        Label notice = controller.getView().limitNotice();
        assertThat(notice.isVisible()).isTrue();
        assertThat(notice.isWrapText()).isFalse();
        assertThat(notice.getHeight()).isEqualTo(17);
        // The thumb paints its shape inside the background insets of the stylesheet
        Region thumb = (Region) controller.getView().priceSlider().lookup(".thumb");
        double paintedTop = thumb.localToScene(0, thumb.getBackground().getFills().getFirst().getInsets().getTop())
                .getY();
        Bounds noticeBounds = notice.localToScene(notice.getBoundsInLocal());
        assertThat(paintedTop).isGreaterThanOrEqualTo(noticeBounds.getMaxY());
    }

    // The wizard moves the focus off the input before Next
    @Test
    void theFocusIsBackInTheRefusedTriggerPriceAfterThePopup(FxRobot robot) {
        TextInputControl triggerPriceInput = controller.getView().triggerPriceInput();
        Label info = controller.getView().triggerPriceInfo();
        robot.interact(triggerPriceInput::requestFocus);
        robot.write("60k");
        robot.interact(() -> otherFocusTarget.requestFocus());
        robot.interact(() -> assertThat(controller.validate(true)).isFalse());
        WaitForAsyncUtils.waitForFxEvents();

        robot.push(KeyCode.ENTER);
        WaitForAsyncUtils.waitForFxEvents();

        assertThat(triggerPriceInput.isFocused()).isTrue();
        assertThat(triggerPriceInput.getSelectedText()).isEqualTo("60k");
        assertThat(info.getStyleClass()).contains("material-text-field-error");
        assertThat(triggerPriceInput.getPseudoClassStates()).contains(PseudoClass.getPseudoClass("error"));

        robot.write("6");
        assertThat(triggerPriceInput.getText()).isEqualTo("6");
        assertThat(info.getStyleClass()).doesNotContain("material-text-field-error");
        assertThat(triggerPriceInput.getPseudoClassStates()).doesNotContain(PseudoClass.getPseudoClass("error"));
    }

    // Without it, Enter would press Next again
    @Test
    void theFocusIsBackInTheRefusedPriceAfterThePopup(FxRobot robot) {
        useFixedPrice(robot);
        for (boolean calledFromNext : List.of(true, false)) {
            typeText(robot, "66k");
            leave(robot);
            robot.interact(() -> assertThat(controller.validate(calledFromNext)).isFalse());
            WaitForAsyncUtils.waitForFxEvents();

            robot.push(KeyCode.ENTER);
            WaitForAsyncUtils.waitForFxEvents();

            assertThat(textField.isFocused()).isTrue();
            assertThat(textField.getSelectedText()).isEqualTo("66k");
            leave(robot);
            assertThat(errorLabel().isVisible()).isTrue();
        }
    }

    @Test
    void theFocusIsBackInTheRefusedPercentageAfterThePopup(FxRobot robot) {
        TextInputControl percentageInput = controller.getView().percentageInput();
        robot.interact(() -> {
            percentageInput.requestFocus();
            percentageInput.selectAll();
        });
        robot.write("-");
        robot.interact(() -> otherFocusTarget.requestFocus());
        robot.interact(() -> assertThat(controller.validate(true)).isFalse());
        WaitForAsyncUtils.waitForFxEvents();

        robot.push(KeyCode.ENTER);
        WaitForAsyncUtils.waitForFxEvents();

        assertThat(percentageInput.isFocused()).isTrue();
        assertThat(percentageInput.getSelectedText()).isEqualTo("-");
    }

    private void typePercentage(FxRobot robot, String text) {
        TextInputControl percentageInput = controller.getView().percentageInput();
        robot.interact(() -> {
            percentageInput.requestFocus();
            percentageInput.selectAll();
        });
        robot.write(text, 0);
        robot.interact(() -> otherFocusTarget.requestFocus());
        WaitForAsyncUtils.waitForFxEvents();
    }

    // The field shows the percentage of the draft, and the focus in it changes nothing
    private void assertPercentageIsKept(SoftAssertions softly, FxRobot robot, String tag, double percentage) {
        TextInputControl percentageInput = controller.getView().percentageInput();
        for (int i = 0; i < 2; i++) {
            softly.assertThat(priceSelection.getPricePercentage()).as(tag).isCloseTo(percentage, within(0.000001));
            softly.assertThat(percentageInput.getText().replace(',', '.')).as(tag)
                    .isEqualTo(String.format(Locale.US, "%.2f", percentage * 100));
            softly.assertThat(percentageInput.getPseudoClassStates()).as(tag)
                    .doesNotContain(PseudoClass.getPseudoClass("error"));
            robot.interact(percentageInput::requestFocus);
            robot.interact(() -> otherFocusTarget.requestFocus());
            WaitForAsyncUtils.waitForFxEvents();
        }
        for (boolean calledFromNext : List.of(true, false)) {
            int windows = Window.getWindows().size();
            robot.interact(() -> softly.assertThat(controller.validate(calledFromNext)).as(tag).isTrue());
            if (Window.getWindows().size() > windows) {
                closePopup(robot);
            }
        }
    }

    // The formats are made once, from the language of the app and of the system when they are first used
    private static void showPercentagesIn(Locale locale) {
        percentageFormat().setDecimalFormatSymbols(DecimalFormatSymbols.getInstance(locale));
    }

    private static void parseNumbersIn(Locale locale) {
        DecimalFormatSymbols symbols = DecimalFormatSymbols.getInstance(locale);
        symbols.setGroupingSeparator(' ');
        symbols.setDecimalSeparator('.');
        DefaultNumberFormatter.DEFAULT_NUMBER_FORMAT.setDecimalFormatSymbols(symbols);
    }

    private static DecimalFormat percentageFormat() {
        try {
            Field field = PercentageFormatter.class.getDeclaredField("DEFAULT_FORMAT");
            field.setAccessible(true);
            return (DecimalFormat) field.get(null);
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
    }

    private void useTheStylesheetsOfTheApp(FxRobot robot) {
        robot.interact(() -> {
            Scene scene = controller.getView().getRoot().getScene();
            CssConfig.addAllCss(scene);
            scene.getRoot().applyCss();
            scene.getRoot().layout();
        });
        WaitForAsyncUtils.waitForFxEvents();
    }

    // The field is made editable by a timer of the view
    private double stepHeight(FxRobot robot) {
        double[] height = new double[1];
        robot.interact(() -> height[0] = controller.getView().getRoot().prefHeight(-1));
        return height[0];
    }

    private void useFixedPrice(FxRobot robot) {
        robot.interact(() -> controller.useFixedPrice());
        robot.sleep(300);
        WaitForAsyncUtils.waitForFxEvents();
        assertThat(textField.isEditable()).isTrue();
    }

    private void showMarket(FxRobot robot, Market market) {
        robot.interact(() -> {
            StackPane parent = (StackPane) otherFocusTarget.getScene().getRoot();
            VBox content = (VBox) parent.getChildren().getFirst();
            content.getChildren().remove(controller.getView().getRoot());
            marketSelection.onSetMarket(market);
            content.getChildren().add(controller.getView().getRoot());
        });
    }

    private void resetDraftPrice(FxRobot robot) {
        robot.interact(() -> priceSelection.onSetFixedPriceQuote(PriceQuote.fromFiatPrice(65_000, "USD")));
        WaitForAsyncUtils.waitForFxEvents();
    }

    private void assertRefused(SoftAssertions softly, FxRobot robot, List<String> texts, Consumer<String> input, String reason) {
        texts.forEach(text -> assertRefused(softly, robot, () -> input.accept(text), text, reason, false));
        String text = texts.getFirst();
        assertRefused(softly, robot, () -> input.accept(text), text, reason, true);
    }

    private void assertRefused(SoftAssertions softly, FxRobot robot, Runnable input, String text, String reason) {
        assertRefused(softly, robot, input, text, reason, false);
    }

    // The popup of Next and Back takes time, so it is checked for one text of each reason
    private void assertRefused(SoftAssertions softly, FxRobot robot, Runnable input, String text, String reason, boolean withPopup) {
        resetDraftPrice(robot);
        input.run();
        leave(robot);

        String key = "muSig.offer.create.price." + reason;
        softly.assertThat(priceSelection.getPriceQuote()).as(text).isEqualTo(PriceQuote.fromFiatPrice(65_000, "USD"));
        softly.assertThat(textField.getText()).as(text).isEqualTo(text);
        softly.assertThat(errorLabel().isVisible()).as(text).isTrue();
        softly.assertThat(errorLabel().getText()).as(text).isEqualTo(Res.get(key, "60000.50"));
        if (!withPopup) {
            return;
        }
        for (boolean calledFromNext : List.of(true, false)) {
            int windows = Window.getWindows().size();
            robot.interact(() -> softly.assertThat(controller.validate(calledFromNext)).as(text).isFalse());
            softly.assertThat(isLabelShown(Res.get(key + ".warning", "60000.50"))).as(text).isTrue();
            if (Window.getWindows().size() > windows) {
                closePopup(robot);
            }
        }
    }

    private void edit(FxRobot robot, String text) {
        typeText(robot, text);
        assertThat(textField.isFocused()).isTrue();
        assertThat(textField.getText()).isEqualTo(text);
    }

    private void typeText(FxRobot robot, String text) {
        selectText(robot);
        robot.write(text, 0);
        WaitForAsyncUtils.waitForFxEvents();
    }

    private void pasteText(FxRobot robot, String text) {
        selectText(robot);
        robot.interact(() -> textField.replaceSelection(text));
        WaitForAsyncUtils.waitForFxEvents();
    }

    private void selectText(FxRobot robot) {
        robot.interact(() -> {
            textField.requestFocus();
            textField.selectAll();
        });
    }

    private void leave(FxRobot robot) {
        robot.interact(() -> otherFocusTarget.requestFocus());
        WaitForAsyncUtils.waitForFxEvents();
        assertThat(textField.isFocused()).isFalse();
    }

    // As a popup removes its listeners of the stage only when it is closed, and all tests have the same stage
    private static void closePopup(FxRobot robot) {
        Window popup = Window.getWindows().getLast();
        robot.interact(() -> Event.fireEvent(popup, new WindowEvent(popup, WindowEvent.WINDOW_CLOSE_REQUEST)));
        WaitForAsyncUtils.waitForFxEvents();
        assertThat(popup.isShowing()).isFalse();
    }

    private Label errorLabel() {
        return (Label) textField.getParent().getParent().lookup(".material-text-field-error");
    }

    private static boolean isLabelShown(String text) {
        return Window.getWindows().stream()
                .flatMap(window -> window.getScene().getRoot().lookupAll(".label").stream())
                .anyMatch(node -> node instanceof Label label && text.equals(label.getText()));
    }
}

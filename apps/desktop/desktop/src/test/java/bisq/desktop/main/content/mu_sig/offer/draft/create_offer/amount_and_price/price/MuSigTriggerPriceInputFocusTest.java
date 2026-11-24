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

import bisq.bonded_roles.market_price.MarketPrice;
import bisq.bonded_roles.market_price.MarketPriceProviderInfo;
import bisq.bonded_roles.market_price.MarketPriceService;
import bisq.common.locale.LocaleRepository;
import bisq.common.market.Market;
import bisq.common.market.MarketRepository;
import bisq.common.monetary.PriceQuote;
import bisq.common.observable.Observable;
import bisq.common.observable.map.ObservableHashMap;
import bisq.desktop.CssConfig;
import bisq.desktop.common.Transitions;
import bisq.desktop.components.controls.MaterialTextField;
import bisq.desktop.testutil.DesktopUiTest;
import bisq.i18n.Res;
import bisq.offer.Direction;
import bisq.offer.mu_sig.use_case.create_offer.CreateOfferUseCase;
import bisq.offer.mu_sig.use_case.create_offer.direction.DirectionSelection;
import bisq.offer.mu_sig.use_case.create_offer.market.MarketSelection;
import bisq.offer.mu_sig.use_case.create_offer.price.PriceSelection;
import bisq.offer.mu_sig.use_case.create_offer.price.TriggerPriceSelection;
import bisq.offer.mu_sig.use_case.dependencies.CreateOfferDraftCookieStore;
import bisq.settings.SettingsService;
import com.sun.javafx.stage.WindowHelper;
import javafx.css.PseudoClass;
import javafx.scene.Scene;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.TextInputControl;
import javafx.scene.layout.VBox;
import javafx.scene.paint.Color;
import javafx.stage.Stage;
import javafx.stage.Window;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.ResourceAccessMode;
import org.junit.jupiter.api.parallel.ResourceLock;
import org.testfx.api.FxRobot;
import org.testfx.framework.junit5.Start;
import org.testfx.util.WaitForAsyncUtils;

import java.util.Locale;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

// Rule 19 of docs/specifications/offer/mu-sig/trigger-price.md: what the field does when the focus enters and leaves it.
// The draft sells Bitcoin at a market price of 65,000 USD.
@DesktopUiTest
@ResourceLock(value = "Transitions.settingsService", mode = ResourceAccessMode.READ_WRITE)
class MuSigTriggerPriceInputFocusTest {
    private static final Market BTC_USD = MarketRepository.getUSDBitcoinMarket();
    private static final PseudoClass ERROR = PseudoClass.getPseudoClass("error");

    private TriggerPriceSelection selection;
    private MuSigTriggerPriceInput triggerPriceInput;
    private TextInputControl textField;
    private Button otherFocusTarget;
    private Locale previousLocale;
    private volatile long marketPriceDate = System.currentTimeMillis();

    @Start
    void start(Stage stage) {
        previousLocale = LocaleRepository.getDefaultLocale();
        LocaleRepository.setDefaultLocale(Locale.US);
        SettingsService settingsService = mock(SettingsService.class);
        when(settingsService.getUseAnimations()).thenReturn(new Observable<>(false));
        Transitions.setSettingsService(settingsService);

        PriceQuote marketPrice = PriceQuote.fromFiatPrice(65_000, "USD");
        MarketPriceService marketPriceService = mock(MarketPriceService.class);
        when(marketPriceService.getMarketPriceByCurrencyMap()).thenReturn(new ObservableHashMap<>());
        when(marketPriceService.findMarketPriceQuote(any())).thenReturn(Optional.of(marketPrice));
        when(marketPriceService.findMarketPrice(any())).thenAnswer(invocation -> Optional.of(
                new MarketPrice(marketPrice, marketPriceDate, mock(MarketPriceProviderInfo.class))));
        Object draftLock = new Object();
        CreateOfferDraftCookieStore cookieStore = mock(CreateOfferDraftCookieStore.class);
        MarketSelection marketSelection = new MarketSelection(draftLock);
        DirectionSelection directionSelection = new DirectionSelection(cookieStore, draftLock);
        PriceSelection priceSelection = new PriceSelection(marketPriceService, marketSelection, cookieStore, draftLock);
        selection = new TriggerPriceSelection(marketPriceService, marketSelection, directionSelection, priceSelection,
                draftLock);
        marketSelection.onSetMarket(BTC_USD);
        directionSelection.onSetDisplayDirection(Direction.SELL);
        priceSelection.initialize();
        selection.initialize();
        CreateOfferUseCase createOfferUseCase = mock(CreateOfferUseCase.class);
        when(createOfferUseCase.getMarketSelection()).thenReturn(marketSelection);
        when(createOfferUseCase.getPriceSelection()).thenReturn(priceSelection);
        when(createOfferUseCase.getTriggerPriceSelection()).thenReturn(selection);

        triggerPriceInput = new MuSigTriggerPriceInput(createOfferUseCase, marketPriceService, 100);
        textField = triggerPriceInput.getTextInputControl();
        otherFocusTarget = new Button("elsewhere");
        stage.setScene(new Scene(new VBox(otherFocusTarget, triggerPriceInput.getRoot()), 640, 480));
        stage.show();
        stage.toFront();
    }

    @AfterEach
    void tearDown() {
        LocaleRepository.setDefaultLocale(previousLocale);
        Transitions.setSettingsService(null);
    }

    @Test
    void leavingTheFieldShowsThePriceAsItWasUnderstood(FxRobot robot) {
        edit(robot, "60000.129");
        assertThat(textField.getText()).as("an edit in progress is not rendered").isEqualTo("60000.129");

        leave(robot);

        assertThat(textField.getText()).isEqualTo("60000.13");
        assertThat(selection.getTriggerPrice()).contains(PriceQuote.fromPrice(600_001_300L, BTC_USD));
        assertNoReason();
    }

    @Test
    void theReasonShowsOnlyWhileTheFieldHasNoFocus(FxRobot robot) {
        edit(robot, "66000");
        assertNoReason();
        leave(robot);
        assertReason("muSig.offer.create.price.triggerPrice.alreadyMet.below", "65000.00");

        robot.interact(textField::requestFocus);
        assertNoReason();

        edit(robot, "60,000");
        assertNoReason();
        leave(robot);
        assertReason("muSig.offer.create.price.ambiguous");
        assertThat(textField.getText()).isEqualTo("60,000");
        assertThat(selection.getTriggerPrice()).isEmpty();
    }

    // The wizard moves the focus off the field before Next. The check of Next must not depend on that.
    @Test
    void nextTakesTheTextOfAFieldWhichHasTheFocus(FxRobot robot) {
        edit(robot, "66000");

        robot.interact(() -> assertThat(triggerPriceInput.commitAndFindRejection())
                .map(MuSigTriggerPriceInput.Rejection::message)
                .contains(Res.get("muSig.offer.create.price.triggerPrice.alreadyMet.warning.below", "65000.00 BTC/USD")));
        assertThat(textField.getText()).isEqualTo("66000.00");
        assertReason("muSig.offer.create.price.triggerPrice.alreadyMet.below", "65000.00");

        // The field is not left, so a later edit is in progress again
        edit(robot, "67000");
        assertNoReason();
        edit(robot, "60000.129");
        assertThat(textField.getText()).isEqualTo("60000.129");
        assertNoReason();
        leave(robot);
        assertThat(textField.getText()).isEqualTo("60000.13");
        assertNoReason();
    }

    @Test
    void aTypedLetterStaysInTheFieldAndIsRefusedWithItsReason(FxRobot robot) {
        edit(robot, "60k");
        assertThat(textField.getText()).isEqualTo("60k");

        leave(robot);

        assertThat(textField.getText()).isEqualTo("60k");
        assertThat(selection.getTriggerPrice()).isEmpty();
        assertReason("muSig.offer.create.price.noNumber", "60000.50");
        robot.interact(() -> assertThat(triggerPriceInput.commitAndFindRejection()).isPresent());
    }

    // The background of a field is brighter while it has the focus
    @Test
    void theLabelOfARefusedPriceWhichHasTheFocusCanBeRead(FxRobot robot) {
        robot.interact(() -> CssConfig.addAllCss(textField.getScene()));
        edit(robot, "60k");
        robot.interact(() -> {
            assertThat(triggerPriceInput.commitAndFindRejection()).isPresent();
            textField.getScene().getRoot().applyCss();
        });

        Label label = ((MaterialTextField) textField.getParent()).getDescriptionLabel();
        assertThat(label.getStyleClass()).contains("material-text-field-description-selected");
        assertThat(contrast((Color) label.getTextFill(), Color.web("#3f3f3f"))).isGreaterThan(4.5);
    }

    // The text of an edit in progress would be rendered as a price: 6, and after the rest 6.000000
    @Test
    void aSwitchOfTheWindowDoesNotEndAnEdit(FxRobot robot) {
        edit(robot, "6");
        Window window = textField.getScene().getWindow();
        // Headless, a window keeps its focus when another one is shown
        robot.interact(() -> {
            WindowHelper.setFocused(window, false);
            assertThat(textField.isFocused()).isFalse();
            assertThat(textField.getText()).isEqualTo("6");
            assertNoReason();
            WindowHelper.setFocused(window, true);
        });
        WaitForAsyncUtils.waitForFxEvents();
        robot.interact(() -> textField.end());
        robot.write("0000");
        leave(robot);
        assertThat(textField.getText()).isEqualTo("60000.00");
        assertNoReason();
    }

    // Without an event of the market price
    @Test
    void aMarketPriceWhichTurnsStaleIsNamedWhileTheStepIsShown(FxRobot robot) {
        edit(robot, "60000");
        leave(robot);
        assertNoReason();

        marketPriceDate = System.currentTimeMillis() - 10 * 60_000;
        robot.sleep(300);
        WaitForAsyncUtils.waitForFxEvents();

        assertThat(triggerPriceInput.getInfoLabel().getText())
                .isEqualTo(Res.get("muSig.offer.create.price.triggerPrice.noMarketPrice"));
    }

    private static double contrast(Color text, Color background) {
        return (luminance(text) + 0.05) / (luminance(background) + 0.05);
    }

    private static double luminance(Color color) {
        return 0.2126 * linear(color.getRed()) + 0.7152 * linear(color.getGreen()) + 0.0722 * linear(color.getBlue());
    }

    private static double linear(double value) {
        return value <= 0.04045 ? value / 12.92 : Math.pow((value + 0.055) / 1.055, 2.4);
    }

    private void edit(FxRobot robot, String text) {
        robot.interact(() -> {
            textField.requestFocus();
            textField.selectAll();
        });
        robot.write(text);
        WaitForAsyncUtils.waitForFxEvents();
        assertThat(textField.isFocused()).isTrue();
    }

    private void leave(FxRobot robot) {
        robot.interact(() -> otherFocusTarget.requestFocus());
        WaitForAsyncUtils.waitForFxEvents();
        assertThat(textField.isFocused()).isFalse();
    }

    private void assertReason(String key, Object... arguments) {
        assertThat(triggerPriceInput.getInfoLabel().getText()).isEqualTo(Res.get(key, arguments));
        assertThat(triggerPriceInput.getInfoLabel().getStyleClass()).contains("material-text-field-error");
        assertThat(textField.getPseudoClassStates()).contains(ERROR);
    }

    private void assertNoReason() {
        assertThat(triggerPriceInput.getInfoLabel().getText())
                .isEqualTo(Res.get("muSig.offer.create.price.triggerPrice.info.below", "65000.00"));
        assertThat(triggerPriceInput.getInfoLabel().getStyleClass()).doesNotContain("material-text-field-error");
        assertThat(textField.getPseudoClassStates()).doesNotContain(ERROR);
    }
}

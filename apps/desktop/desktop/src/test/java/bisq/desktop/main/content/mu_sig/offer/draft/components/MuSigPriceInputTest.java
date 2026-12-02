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

package bisq.desktop.main.content.mu_sig.offer.draft.components;

import bisq.common.market.MarketRepository;
import bisq.common.monetary.PriceQuote;
import bisq.common.observable.Observable;
import bisq.desktop.common.Transitions;
import bisq.desktop.testutil.DesktopUiTest;
import bisq.offer.mu_sig.use_case.create_offer.CreateOfferUseCase;
import bisq.offer.mu_sig.use_case.create_offer.price.PriceSelection;
import bisq.settings.SettingsService;
import javafx.scene.Scene;
import javafx.scene.control.Button;
import javafx.scene.control.TextInputControl;
import javafx.scene.layout.VBox;
import javafx.stage.Stage;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.ResourceAccessMode;
import org.junit.jupiter.api.parallel.ResourceLock;
import org.testfx.api.FxRobot;
import org.testfx.framework.junit5.Start;
import org.testfx.util.WaitForAsyncUtils;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

// #4440: the fixed price field parses its own text when it loses the focus. A text which shows fewer decimals than
// the price would hand a rounded price to the offer.
@DesktopUiTest
@ResourceLock(value = "Transitions.settingsService", mode = ResourceAccessMode.READ_WRITE)
class MuSigPriceInputTest {
    private static final PriceQuote XMR_BTC_PRICE = PriceQuote.fromAltCoinPrice(0.00360900, "XMR");

    private final Observable<PriceQuote> priceQuote = new Observable<>(XMR_BTC_PRICE);
    private final List<PriceQuote> committedQuotes = new ArrayList<>();
    private RuntimeException failure;
    private MuSigPriceInput priceInput;
    private Button otherFocusTarget;

    @Start
    void start(Stage stage) {
        SettingsService settingsService = mock(SettingsService.class);
        when(settingsService.getUseAnimations()).thenReturn(new Observable<>(false));
        Transitions.setSettingsService(settingsService);
        PriceSelection priceSelection = mock(PriceSelection.class);
        when(priceSelection.priceQuoteObservable()).thenReturn(priceQuote);
        when(priceSelection.getPriceQuote()).thenAnswer(invocation -> priceQuote.get());
        doAnswer(invocation -> {
            if (failure != null) {
                throw failure;
            }
            PriceQuote quote = invocation.getArgument(0);
            committedQuotes.add(quote);
            priceQuote.set(quote);
            return Optional.empty();
        }).when(priceSelection).onSetFixedPriceQuote(any());
        CreateOfferUseCase createOfferUseCase = mock(CreateOfferUseCase.class);
        when(createOfferUseCase.getPriceSelection()).thenReturn(priceSelection);
        when(createOfferUseCase.getMarket()).thenReturn(MarketRepository.getXmrBtcMarket());

        priceInput = new MuSigPriceInput(createOfferUseCase);
        otherFocusTarget = new Button("elsewhere");
        stage.setScene(new Scene(new VBox(priceInput.getRoot(), otherFocusTarget), 640, 480));
        stage.show();
        stage.toFront();
    }

    @AfterEach
    void tearDown() {
        Transitions.setSettingsService(null);
    }

    @Test
    void leavingTheFieldOfAPriceInBitcoinKeepsThePrice(FxRobot robot) {
        TextInputControl textField = priceInput.getTextInputControl();
        robot.interact(() -> priceInput.activate(false));
        WaitForAsyncUtils.waitForFxEvents();
        assertThat(textField.getText()).isEqualTo("0.00360900");

        robot.interact(textField::requestFocus);
        robot.interact(() -> otherFocusTarget.requestFocus());
        WaitForAsyncUtils.waitForFxEvents();

        assertThat(committedQuotes).as("the focus loss parsed the text of the field").isNotEmpty();
        assertThat(committedQuotes).allSatisfy(quote -> assertThat(quote.getValue()).isEqualTo(XMR_BTC_PRICE.getValue()));
        assertThat(priceQuote.get().getValue()).isEqualTo(XMR_BTC_PRICE.getValue());
        assertThat(textField.getText()).isEqualTo("0.00360900");
    }

    // The price of the draft instead of the text would look like a price which was taken
    @Test
    void aPriceWhichTheDraftCannotTakeIsAnError(FxRobot robot) {
        TextInputControl textField = priceInput.getTextInputControl();
        robot.interact(() -> priceInput.activate(false));
        failure = new ArithmeticException("overflow");
        robot.interact(() -> {
            textField.requestFocus();
            textField.setText("0.004");
        });
        robot.interact(() -> otherFocusTarget.requestFocus());
        WaitForAsyncUtils.waitForFxEvents();

        assertThat(textField.getText()).isEqualTo("0.004");
        assertThat(priceInput.errorMessageProperty().get()).isNotBlank();
    }
}

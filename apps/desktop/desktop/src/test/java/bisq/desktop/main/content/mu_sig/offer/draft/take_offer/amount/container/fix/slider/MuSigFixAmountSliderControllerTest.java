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

package bisq.desktop.main.content.mu_sig.offer.draft.take_offer.amount.container.fix.slider;

import bisq.common.monetary.Fiat;
import bisq.common.monetary.MonetaryRange;
import bisq.desktop.testutil.JavaFxToolkitExtension;
import bisq.desktop.testutil.ViewSnapshots;
import bisq.offer.mu_sig.use_case.take_offer.TakeOfferUseCase;
import bisq.offer.mu_sig.use_case.take_offer.amount.TakeOfferAmountService;
import javafx.scene.control.Slider;
import javafx.stage.Stage;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.testfx.util.WaitForAsyncUtils;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

@ExtendWith(JavaFxToolkitExtension.class)
class MuSigFixAmountSliderControllerTest {
    private static final double ONE_STEP = 10d / 70;

    private final TakeOfferAmountService amountService = new TakeOfferAmountService();
    private final TakeOfferUseCase takeOfferUseCase = mock(TakeOfferUseCase.class, RETURNS_DEEP_STUBS);
    private Optional<Double> stepDistance = Optional.of(ONE_STEP);
    private Slider slider;
    private Stage stage;

    @AfterEach
    void tearDown() {
        if (stage != null) {
            JavaFxToolkitExtension.runOnFxThread(() -> stage.close());
        }
        WaitForAsyncUtils.waitForFxEvents();
    }

    // The arrow keys call Slider.increment and decrement
    @Test
    void anArrowKeyMovesTheSliderByOneAmountStep() {
        show();

        JavaFxToolkitExtension.runOnFxThread(() -> slider.increment());

        ArgumentCaptor<Double> value = ArgumentCaptor.forClass(Double.class);
        verify(takeOfferUseCase).setFixTradeAmountFromSliderValue(value.capture());
        assertThat(value.getValue()).isCloseTo(ONE_STEP, within(1e-9));
    }

    // The limits are published again when another payment method is selected
    @Test
    void withoutAStepAnArrowKeyMovesTheSliderByATenthOfTheRange() {
        show();

        stepDistance = Optional.empty();
        amountService.setInputAmountLimits(new MonetaryRange(Fiat.fromFaceValue(15, "EUR"), Fiat.fromFaceValue(95, "EUR")));
        WaitForAsyncUtils.waitForFxEvents();

        JavaFxToolkitExtension.runOnFxThread(() -> assertThat(slider.getBlockIncrement()).isEqualTo(0.1));
    }

    private void show() {
        doReturn(amountService).when(takeOfferUseCase).getAmountService();
        doAnswer(invocation -> stepDistance).when(takeOfferUseCase).findAmountStepAsSliderDistance();
        JavaFxToolkitExtension.runOnFxThread(() -> {
            MuSigFixAmountSliderController controller = new MuSigFixAmountSliderController(takeOfferUseCase);
            slider = controller.getView().slider();
            stage = ViewSnapshots.show(controller.getView().getRoot(), "bisq-content-bg", 840, 423);
        });
        WaitForAsyncUtils.waitForFxEvents();
    }
}

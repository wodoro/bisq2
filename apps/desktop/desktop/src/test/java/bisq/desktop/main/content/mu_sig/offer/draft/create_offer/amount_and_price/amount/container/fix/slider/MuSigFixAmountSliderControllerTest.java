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

package bisq.desktop.main.content.mu_sig.offer.draft.create_offer.amount_and_price.amount.container.fix.slider;

import bisq.common.observable.Observable;
import bisq.desktop.testutil.JavaFxToolkitExtension;
import bisq.desktop.testutil.ViewSnapshots;
import bisq.offer.mu_sig.use_case.create_offer.CreateOfferUseCase;
import bisq.offer.mu_sig.use_case.create_offer.amount.AmountSelection;
import javafx.scene.control.Slider;
import javafx.stage.Stage;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import java.util.Optional;

import static org.mockito.AdditionalMatchers.eq;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

@ExtendWith(JavaFxToolkitExtension.class)
class MuSigFixAmountSliderControllerTest {
    private final CreateOfferUseCase createOfferUseCase = mock(CreateOfferUseCase.class, RETURNS_DEEP_STUBS);
    private final AmountSelection amountSelection = createOfferUseCase.getAmountSelection();

    // The arrow keys call Slider.increment and decrement
    @Test
    void anArrowKeyMovesTheSliderByATenthOfTheRange() {
        doReturn(new Observable<>(0.3)).when(amountSelection).fixAmountSliderValueObservable();
        doReturn(0.3).when(amountSelection).getFixAmountSliderValue();
        doReturn(Optional.empty()).when(amountSelection).getUserSpecificTradeAmountLimitAsSliderValue();
        JavaFxToolkitExtension.runOnFxThread(() -> {
            MuSigFixAmountSliderController controller = new MuSigFixAmountSliderController(createOfferUseCase);
            Slider slider = controller.getView().slider();
            Stage stage = ViewSnapshots.show(controller.getView().getRoot(), "bisq-content-bg", 840, 423);
            try {
                slider.increment();
            } finally {
                stage.close();
            }
        });

        verify(amountSelection).onSetFixTradeAmountFromSliderValue(eq(0.4, 1e-9));
    }
}

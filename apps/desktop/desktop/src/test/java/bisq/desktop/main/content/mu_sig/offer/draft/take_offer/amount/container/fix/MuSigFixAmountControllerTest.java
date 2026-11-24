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

package bisq.desktop.main.content.mu_sig.offer.draft.take_offer.amount.container.fix;

import bisq.desktop.testutil.JavaFxToolkitExtension;
import bisq.desktop.testutil.ViewSnapshots;
import bisq.offer.mu_sig.use_case.take_offer.TakeOfferUseCase;
import bisq.offer.mu_sig.use_case.take_offer.amount.TakeOfferAmountService;
import javafx.scene.Node;
import javafx.stage.Stage;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.testfx.util.WaitForAsyncUtils;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;

@ExtendWith(JavaFxToolkitExtension.class)
class MuSigFixAmountControllerTest {
    private final TakeOfferAmountService amountService = new TakeOfferAmountService();
    private boolean inputSideLocked;
    private Node inputModeAction;
    private Stage stage;

    @AfterEach
    void tearDown() {
        if (stage != null) {
            JavaFxToolkitExtension.runOnFxThread(() -> stage.close());
        }
        WaitForAsyncUtils.waitForFxEvents();
    }

    // Rule 8 of payment-method-amount-step.md: the toggle has no effect while the input side is locked, so it is hidden.
    // It keeps its place, so that the passive amount does not move.
    @Test
    void theInputModeToggleIsHiddenWhileTheInputSideIsLocked() {
        inputSideLocked = true;
        show();
        JavaFxToolkitExtension.runOnFxThread(() -> {
            assertThat(inputModeAction.isVisible()).isFalse();
            assertThat(inputModeAction.isManaged()).isTrue();
        });

        inputSideLocked = false;
        amountService.markConstraintsRecomputed();
        WaitForAsyncUtils.waitForFxEvents();

        JavaFxToolkitExtension.runOnFxThread(() -> assertThat(inputModeAction.isVisible()).isTrue());
    }

    private void show() {
        JavaFxToolkitExtension.runOnFxThread(() -> {
            TakeOfferUseCase takeOfferUseCase = mock(TakeOfferUseCase.class, RETURNS_DEEP_STUBS);
            doReturn(amountService).when(takeOfferUseCase).getAmountService();
            doAnswer(invocation -> inputSideLocked).when(takeOfferUseCase).isAmountInputSideLocked();
            doReturn(Optional.empty()).when(takeOfferUseCase).findAmountStepAsSliderDistance();
            MuSigFixAmountController controller = new MuSigFixAmountController(takeOfferUseCase);
            inputModeAction = controller.getView().inputModeAction();
            stage = ViewSnapshots.show(controller.getView().getRoot(), "bisq-content-bg", 840, 423);
        });
        WaitForAsyncUtils.waitForFxEvents();
    }
}

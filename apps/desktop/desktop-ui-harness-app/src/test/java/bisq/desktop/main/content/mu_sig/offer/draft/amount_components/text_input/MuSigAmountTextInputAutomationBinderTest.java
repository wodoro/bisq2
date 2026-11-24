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

package bisq.desktop.main.content.mu_sig.offer.draft.amount_components.text_input;

import bisq.desktop_ui_harness_app.DesktopAutomationBinderTestSupport;
import javafx.scene.control.TextFormatter;
import org.junit.jupiter.api.Test;

import static org.mockito.Mockito.mock;

class MuSigAmountTextInputAutomationBinderTest extends DesktopAutomationBinderTestSupport {
    @Test
    void bindsSelectorsOutsideProductionView() {
        MuSigAmountTextInputView view = view(true, false);
        assertNoScope(view.getRoot());
        assertNoId(view.amountInput());

        new MuSigAmountTextInputAutomationBinder().bind(view);

        assertScope(view.getRoot(), "mu-sig-fixed-amount-input");
        assertId(view.amountInput(), "amount");
    }

    // A range shows two of these inputs
    @Test
    void theInputsOfARangeHaveScopesOfTheirOwn() {
        MuSigAmountTextInputView min = view(false, true);
        MuSigAmountTextInputView max = view(false, false);

        new MuSigAmountTextInputAutomationBinder().bind(min);
        new MuSigAmountTextInputAutomationBinder().bind(max);

        assertScope(min.getRoot(), "mu-sig-min-amount-input");
        assertScope(max.getRoot(), "mu-sig-max-amount-input");
    }

    private static MuSigAmountTextInputView view(boolean fixedAmount, boolean leftSideRangeAmount) {
        return new MuSigAmountTextInputView(new MuSigAmountTextInputModel(new TextFormatter<>(change -> change), fixedAmount, leftSideRangeAmount),
                mock(MuSigAmountTextInputController.class));
    }
}

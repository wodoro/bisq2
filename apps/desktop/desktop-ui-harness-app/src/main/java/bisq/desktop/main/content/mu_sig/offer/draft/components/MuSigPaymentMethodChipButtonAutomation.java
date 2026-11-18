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
 * FITNESS FOR A PARTICULAR PURPOSE. See the GNU Affero General Public License
 * for more details.
 *
 * You should have received a copy of the GNU Affero General Public License
 * along with Bisq. If not, see <http://www.gnu.org/licenses/>.
 */

package bisq.desktop.main.content.mu_sig.offer.draft.components;

import javafx.scene.Node;

/**
 * The chip reacts to the mouse on its inner ChipButton, not on the wrapping pane, so a selector must sit on the inner
 * node. Its accessor is package-private here; binders of other packages reach it through this class.
 */
public final class MuSigPaymentMethodChipButtonAutomation {
    private MuSigPaymentMethodChipButtonAutomation() {
    }

    public static Node chipAction(MuSigPaymentMethodChipButton chipButton) {
        return chipButton.chipAction();
    }
}

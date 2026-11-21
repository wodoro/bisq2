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

package bisq.desktop.main.content.authorized_role;

import bisq.desktop.components.overlay.Popup;
import bisq.i18n.Res;

import java.util.function.BooleanSupplier;

/**
 * The close of a MuSig mediation or arbitration case signs the agent's result and sends it to both traders, who act
 * on it. It cannot be changed afterwards, so the agent confirms it each time (no "do not show again").
 */
public final class DisputeCaseCloseConfirmation {
    private DisputeCaseCloseConfirmation() {
    }

    public static Popup popup(Runnable onClose) {
        return new Popup().headline(Res.get("authorizedRole.disputeActor.close.confirmation.headline"))
                .warning(Res.get("authorizedRole.disputeActor.close.confirmation"))
                .actionButtonText(Res.get("authorizedRole.disputeActor.close"))
                .onAction(onClose)
                .closeButtonText(Res.get("action.cancel"));
    }

    /**
     * Runs {@code onClosed} only if {@code closeCase} reports a closed case. Otherwise the agent learns that the case
     * is still open, and the close screen stays, so that they can check the result and close it again.
     */
    public static void close(BooleanSupplier closeCase, Runnable onClosed) {
        if (closeCase.getAsBoolean()) {
            onClosed.run();
        } else {
            new Popup().warning(Res.get("authorizedRole.disputeActor.close.failed")).show();
        }
    }
}

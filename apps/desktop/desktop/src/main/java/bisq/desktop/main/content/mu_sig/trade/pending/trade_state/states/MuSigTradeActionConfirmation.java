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

package bisq.desktop.main.content.mu_sig.trade.pending.trade_state.states;

import bisq.desktop.components.overlay.Popup;
import bisq.i18n.Res;

/**
 * Asks before a trade step which the user cannot take back: the buyer's payment confirmation, on which the seller
 * checks the account, and the seller's receipt confirmation, after which the buyer can complete the trade.
 */
final class MuSigTradeActionConfirmation {
    private MuSigTradeActionConfirmation() {
    }

    static Popup create(String message, Runnable onConfirmed) {
        return new Popup().confirmation(message)
                .actionButtonText(Res.get("confirmation.yes"))
                .onAction(onConfirmed)
                .closeButtonText(Res.get("confirmation.no"));
    }
}

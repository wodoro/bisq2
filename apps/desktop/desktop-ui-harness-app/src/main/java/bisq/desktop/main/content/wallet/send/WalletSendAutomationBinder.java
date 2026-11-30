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

package bisq.desktop.main.content.wallet.send;

import bisq.desktop_ui_harness_app.AbstractDesktopAutomationViewBinder;

public final class WalletSendAutomationBinder extends AbstractDesktopAutomationViewBinder<WalletSendView> {
    @Override
    public Class<WalletSendView> viewType() {
        return WalletSendView.class;
    }

    @Override
    public void bind(WalletSendView view) {
        scope(view.getRoot(), "wallet-send");
        id(view.addressInput(), "address");
        id(view.amountInput(), "amount");
        id(view.passwordInput(), "password");
        id(view.sendAction(), "send");
        id(view.closeAction(), "close");
        id(view.checkAgainAction(), "check-again");
        id(view.stopWaitingAction(), "stop-waiting");
        id(view.checkStatus(), "check-status");
        id(view.checkTransactions(), "check-transactions");
        id(view.syncingInfo(), "syncing-info");
    }
}

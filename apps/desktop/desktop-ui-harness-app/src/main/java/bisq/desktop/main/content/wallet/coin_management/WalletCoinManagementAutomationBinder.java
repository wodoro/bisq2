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

package bisq.desktop.main.content.wallet.coin_management;

import bisq.desktop_ui_harness_app.AbstractDesktopAutomationViewBinder;

// A scenario opens the copy menu of the selected row with press-key CONTEXT_MENU on wallet-coins/table; the view
// handles that key itself
public final class WalletCoinManagementAutomationBinder extends AbstractDesktopAutomationViewBinder<WalletCoinManagementView> {
    @Override
    public Class<WalletCoinManagementView> viewType() {
        return WalletCoinManagementView.class;
    }

    @Override
    public void bind(WalletCoinManagementView view) {
        scope(view.getRoot(), "wallet-coins");
        id(view.coinTable(), "table");
        id(view.syncingInfo(), "syncing");
    }
}

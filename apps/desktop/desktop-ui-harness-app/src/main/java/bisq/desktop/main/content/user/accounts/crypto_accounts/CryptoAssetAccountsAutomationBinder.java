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

package bisq.desktop.main.content.user.accounts.crypto_accounts;

import bisq.desktop_ui_harness_app.AbstractDesktopAutomationViewBinder;

public final class CryptoAssetAccountsAutomationBinder extends AbstractDesktopAutomationViewBinder<CryptoAssetAccountsView> {
    @Override
    public Class<CryptoAssetAccountsView> viewType() {
        return CryptoAssetAccountsView.class;
    }

    @Override
    public void bind(CryptoAssetAccountsView view) {
        scope(view.getRoot(), "crypto-asset-accounts");
        // Only one of the two create buttons is visible: the first without accounts, the second next to the list
        id(view.createFirstAccountAction(), "create-account");
        id(view.createAnotherAccountAction(), "create-another-account");
    }
}

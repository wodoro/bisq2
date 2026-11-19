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

package bisq.desktop.main.content.user.accounts.crypto_accounts.create.data.form;

import bisq.desktop_ui_harness_app.AbstractDesktopAutomationViewBinder;

public final class MoneroFormAutomationBinder extends AbstractDesktopAutomationViewBinder<MoneroFormView> {
    @Override
    public Class<MoneroFormView> viewType() {
        return MoneroFormView.class;
    }

    @Override
    public void bind(MoneroFormView view) {
        scope(view.getRoot(), "monero-form");
        id(view.addressInput(), "address");
        // Shown instead of the address with subaddresses
        id(view.mainAddressInput(), "main-address");
        id(view.privateViewKeyInput(), "private-view-key");
        id(view.useSubAddressesAction(), "use-sub-addresses");
    }
}

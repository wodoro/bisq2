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

package bisq.desktop.main.content.wallet.receive.address;

import bisq.desktop_ui_harness_app.AbstractDesktopAutomationViewBinder;

public final class WalletReceiveAddressAutomationBinder extends AbstractDesktopAutomationViewBinder<WalletReceiveAddressView> {
    @Override
    public Class<WalletReceiveAddressView> viewType() {
        return WalletReceiveAddressView.class;
    }

    @Override
    public void bind(WalletReceiveAddressView view) {
        scope(view.getRoot(), "wallet-receive-address");
        id(view.confirmationInfoLabel(), "confirmation-info");
        id(view.addNoteAction(), "add-note");
        id(view.addressStatusLabel(), "address-status");
        id(view.tryAgainAction(), "try-again");
    }
}

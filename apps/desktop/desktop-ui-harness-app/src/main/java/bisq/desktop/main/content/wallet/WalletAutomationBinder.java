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

package bisq.desktop.main.content.wallet;

import bisq.desktop.common.view.TabViewAutomationBinder;
import bisq.desktop_ui_harness_app.AbstractDesktopAutomationViewBinder;

/**
 * The state pages (checking, not set up, locked, unavailable, missing) build their controls when the state is shown. A state
 * change while the wallet screen stays attached is not bound: scenarios leave the screen and come back.
 */
public final class WalletAutomationBinder extends AbstractDesktopAutomationViewBinder<WalletView> {
    private final TabViewAutomationBinder tabViewAutomationBinder = new TabViewAutomationBinder();

    @Override
    public Class<WalletView> viewType() {
        return WalletView.class;
    }

    @Override
    public void bind(WalletView view) {
        tabViewAutomationBinder.bind(view);
        scope(view.getRoot(), "wallet");
        view.checkingHeadline().ifPresent(node -> id(node, "checking"));
        view.setupWalletAction().ifPresent(node -> id(node, "setup"));
        view.restoreWalletAction().ifPresent(node -> id(node, "restore"));
        view.unlockPasswordInput().ifPresent(node -> id(node, "unlock-password"));
        view.unlockAction().ifPresent(node -> id(node, "unlock"));
        view.retryAction().ifPresent(node -> id(node, "retry"));
        view.restoreMissingWalletAction().ifPresent(node -> id(node, "restore-missing"));
    }
}

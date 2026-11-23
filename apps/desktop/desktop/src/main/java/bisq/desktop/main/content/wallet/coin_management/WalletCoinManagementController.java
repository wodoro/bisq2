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

import bisq.common.observable.Pin;
import bisq.desktop.ServiceProvider;
import bisq.desktop.common.observable.FxBindings;
import bisq.desktop.common.utils.ClipboardUtil;
import bisq.desktop.common.view.Controller;
import bisq.wallet.WalletService;
import bisq.wallet.vo.Utxo;
import lombok.Getter;

public class WalletCoinManagementController implements Controller {
    @Getter
    private final WalletCoinManagementView view;
    private final WalletCoinManagementModel model;
    private final WalletService walletService;
    private Pin utxosPin, walletSyncingPin;

    public WalletCoinManagementController(ServiceProvider serviceProvider) {
        walletService = serviceProvider.getWalletService().orElseThrow();
        model = new WalletCoinManagementModel();
        view = new WalletCoinManagementView(model, this);
    }

    @Override
    public void onActivate() {
        utxosPin = FxBindings.<Utxo, WalletUtxoListItem>bind(model.getListItems())
                .map(WalletUtxoListItem::new)
                .to(walletService.getUtxos());
        // A wallet which syncs may not know all its coins yet. An unknown sync report hides the hint, as
        // getWalletSyncing is false then; the hint is never derived from getWalletSynced.
        walletSyncingPin = FxBindings.bind(model.getWalletSyncing()).to(walletService.getWalletSyncing());

        walletService.requestUtxos();
    }

    @Override
    public void onDeactivate() {
        utxosPin.unbind();
        walletSyncingPin.unbind();
    }

    void onCopyAddress(WalletUtxoListItem item) {
        if (item.isAddressKnown()) {
            ClipboardUtil.copyToClipboard(item.getUtxo().getAddress());
        }
    }

    void onCopyOutput(WalletUtxoListItem item) {
        ClipboardUtil.copyToClipboard(item.getOutput());
    }
}

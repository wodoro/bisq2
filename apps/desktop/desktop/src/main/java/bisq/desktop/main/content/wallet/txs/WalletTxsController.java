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

package bisq.desktop.main.content.wallet.txs;

import bisq.common.observable.Pin;
import bisq.common.proto.ProtobufUtils;
import bisq.desktop.ServiceProvider;
import bisq.desktop.common.observable.FxBindings;
import bisq.desktop.common.threading.UIThread;
import bisq.desktop.common.view.Controller;
import bisq.desktop.components.overlay.Popup;
import bisq.desktop.main.content.wallet.WalletSendErrors;
import bisq.desktop.main.content.wallet.WalletTxListItem;
import bisq.i18n.Res;
import bisq.settings.CookieKey;
import bisq.settings.SettingsService;
import bisq.wallet.WalletService;
import bisq.wallet.vo.Transaction;
import bisq.wallet.vo.Utxo;
import lombok.Getter;
import lombok.extern.slf4j.Slf4j;
import org.fxmisc.easybind.EasyBind;
import org.fxmisc.easybind.Subscription;

import java.util.Collection;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import java.util.function.Predicate;
import java.util.stream.Collectors;

@Slf4j
public class WalletTxsController implements Controller {
    @Getter
    private final WalletTxsView view;
    private final WalletTxsModel model;
    private final WalletService walletService;
    private final SettingsService settingsService;
    private Pin transactionsPin, utxosPin;
    private Subscription selectedFilterPin, searchTextPin;
    private boolean activated;
    // Accessed on the UI thread only
    private final Set<String> rebroadcastsInFlight = new HashSet<>();

    public WalletTxsController(ServiceProvider serviceProvider) {
        walletService = serviceProvider.getWalletService().orElseThrow();
        settingsService = serviceProvider.getSettingsService();

        model = new WalletTxsModel();
        view = new WalletTxsView(model, this);
    }

    @Override
    public void onActivate() {
        activated = true;
        model.getSearchText().set("");

        transactionsPin = FxBindings.<Transaction, WalletTxListItem>bind(model.getListItems())
                .map(WalletTxListItem::new)
                .to(walletService.getTransactions());

        TxsFilter persistedFilter = settingsService.getCookie().asString(CookieKey.WALLET_TXS_FILTER).map(name ->
                ProtobufUtils.enumFromProto(TxsFilter.class, name, TxsFilter.ALL)).map(WalletTxsController::toAvailableFilter)
                .orElse(TxsFilter.ALL);
        model.getSelectedFilter().set(persistedFilter);
        selectedFilterPin = EasyBind.subscribe(model.getSelectedFilter(), filter -> {
           if (filter != null) {
               model.setFilterPredicate(getFilterPredicate(filter));
               settingsService.setCookie(CookieKey.WALLET_TXS_FILTER, filter.name());
               updateFilteredListItems();
           }
        });

        searchTextPin = EasyBind.subscribe(model.getSearchText(), searchText -> {
            if (searchText == null || searchText.trim().isEmpty()) {
                model.setSearchTextPredicate(item -> true);
            } else {
                String search = searchText.trim().toLowerCase(Locale.ROOT);
                model.setSearchTextPredicate(item ->
                        item != null &&
                                (item.getTrade().toLowerCase().contains(search)
                                        || item.getDestinationAddress().toLowerCase().contains(search)
                                        || item.getTxId().toLowerCase().contains(search)
                                        || item.getAmountAsString().toLowerCase().contains(search))
                );
            }
            updateFilteredListItems();
        });

        // The reserved filter depends on the UTXOs, which can change while the filter stays selected
        utxosPin = walletService.getUtxos().addObserver(() -> UIThread.run(() -> {
            TxsFilter filter = model.getSelectedFilter().get();
            if (filter != null) {
                model.setFilterPredicate(getFilterPredicate(filter));
                updateFilteredListItems();
            }
        }));

        walletService.requestTransactions();
        walletService.requestUtxos();
    }

    @Override
    public void onDeactivate() {
        activated = false;
        transactionsPin.unbind();
        utxosPin.unbind();
        selectedFilterPin.unsubscribe();
        searchTextPin.unsubscribe();
    }

    // The recovery after a failed broadcast once the popup of the send is gone. The user may leave the screen while
    // the daemon works; the result must still reach them. A second click while the first call runs sends nothing.
    void onRebroadcast(WalletTxListItem item) {
        String txId = item.getTxId();
        if (!rebroadcastsInFlight.add(txId)) {
            return;
        }
        walletService.rebroadcastTransaction(txId)
                .whenComplete((broadcastTxIds, throwable) -> UIThread.run(() -> {
                    rebroadcastsInFlight.remove(txId);
                    Popup popup;
                    if (throwable == null) {
                        popup = new Popup().feedback(Res.get("wallet.send.rebroadcast.success", txId));
                    } else if (WalletSendErrors.isAlreadyConfirmed(throwable)) {
                        popup = new Popup().feedback(Res.get("wallet.send.rebroadcast.alreadyConfirmed", txId));
                    } else {
                        popup = new Popup().warning(WalletSendErrors.toRebroadcastFailureMessage(txId, throwable));
                    }
                    // A root outside the scene keeps the popup from showing
                    if (activated) {
                        popup.owner(view.getRoot());
                    }
                    popup.show();
                }));
    }

    private void updateFilteredListItems() {
        model.getFilteredListItems().setPredicate(null);
        model.getFilteredListItems().setPredicate(model.getListItemsPredicate());
    }

    private Predicate<WalletTxListItem> getFilterPredicate(TxsFilter filter) {
        return switch (filter) {
            case ALL -> item -> true;
            case LOCKED_FUNDS -> item -> false;
            case RESERVED_FUNDS -> {
                Set<String> reserved = reservedTxIds(walletService.getUtxos());
                yield item -> reserved.contains(item.getTxId());
            }
        };
    }

    // The transactions which created the outputs that the daemon reserved, for example for a trade deposit
    static Set<String> reservedTxIds(Collection<Utxo> utxos) {
        return utxos.stream()
                .filter(Utxo::isLocked)
                .map(Utxo::getTxId)
                .collect(Collectors.toSet());
    }

    // Funds locked in trades sit in the deposit outputs, which the wallet daemon does not report, so that filter is
    // hidden until transactions are linked to trades.
    static TxsFilter toAvailableFilter(TxsFilter filter) {
        return filter == TxsFilter.LOCKED_FUNDS ? TxsFilter.ALL : filter;
    }
}

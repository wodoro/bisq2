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

package bisq.desktop.main.content.mu_sig.trade.history;

import bisq.common.observable.Pin;
import bisq.common.observable.collection.CollectionObserver;
import bisq.common.observable.collection.ReadOnlyObservableSet;
import bisq.desktop.ServiceProvider;
import bisq.desktop.common.threading.UIThread;
import bisq.desktop.common.view.Controller;
import bisq.i18n.Res;
import bisq.trade.mu_sig.MuSigClosedTrade;
import lombok.Getter;
import lombok.extern.slf4j.Slf4j;

import java.util.Locale;

@Slf4j
public class MuSigHistoryController implements Controller {
    @Getter
    private final MuSigHistoryView view;
    private final MuSigHistoryModel model;
    private final ReadOnlyObservableSet<MuSigClosedTrade> closedTrades;
    private Pin closedTradesPin;
    // The observer posts its updates to the UI thread; one which runs after onDeactivate must not fill the cleared list
    private boolean active;

    public MuSigHistoryController(ServiceProvider serviceProvider) {
        this(serviceProvider.getTradeService().getMuSigTradeService().getClosedTrades());
    }

    MuSigHistoryController(ReadOnlyObservableSet<MuSigClosedTrade> closedTrades) {
        this.closedTrades = closedTrades;
        model = new MuSigHistoryModel();
        view = new MuSigHistoryView(model, this);
    }

    @Override
    public void onActivate() {
        active = true;
        // The trade service adds a closed trade on the thread of the close
        closedTradesPin = closedTrades.addObserver(new CollectionObserver<>() {
            @Override
            public void onAdded(MuSigClosedTrade closedTrade) {
                UIThread.run(() -> {
                    if (active) {
                        addItem(closedTrade);
                    }
                });
            }

            @Override
            public void onRemoved(Object element) {
                if (element instanceof MuSigClosedTrade closedTrade) {
                    UIThread.run(() -> {
                        model.getListItems().removeIf(item -> item.getTradeId().equals(closedTrade.trade().getId()));
                        updatePlaceholderText();
                    });
                }
            }

            @Override
            public void onCleared() {
                UIThread.run(() -> {
                    model.getListItems().clear();
                    updatePlaceholderText();
                });
            }
        });
        updatePlaceholderText();
    }

    @Override
    public void onDeactivate() {
        active = false;
        closedTradesPin.unbind();
        model.getListItems().clear();
    }

    MuSigHistoryModel getModel() {
        return model;
    }

    void applySearchPredicate(String searchText) {
        String text = searchText == null ? "" : searchText.trim().toLowerCase(Locale.ROOT);
        model.getFilteredListItems().setPredicate(item -> item.matches(text));
        updatePlaceholderText();
    }

    private void addItem(MuSigClosedTrade closedTrade) {
        String tradeId = closedTrade.trade().getId();
        if (model.getListItems().stream().anyMatch(item -> item.getTradeId().equals(tradeId))) {
            return;
        }
        try {
            model.getListItems().add(new MuSigTradeHistoryListItem(closedTrade));
        } catch (RuntimeException e) {
            // One unreadable trade must not hide the others
            log.error("The closed MuSig trade {} cannot be shown", closedTrade.trade().getShortId(), e);
        }
        updatePlaceholderText();
    }

    private void updatePlaceholderText() {
        if (model.getListItems().isEmpty()) {
            model.getPlaceholderText().set(Res.get("muSig.trade.history.noTrades"));
        } else if (model.getFilteredListItems().isEmpty()) {
            model.getPlaceholderText().set(Res.get("muSig.trade.history.noMatchingTrades"));
        } else {
            // The table shows rows, so it shows no placeholder
            model.getPlaceholderText().set("");
        }
    }
}

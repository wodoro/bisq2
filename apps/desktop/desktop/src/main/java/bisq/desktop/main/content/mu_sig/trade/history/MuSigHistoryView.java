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

import bisq.desktop.common.view.View;
import bisq.desktop.components.table.BisqTableColumn;
import bisq.desktop.components.table.DateColumnUtil;
import bisq.desktop.components.table.RichTableView;
import bisq.i18n.Res;
import javafx.geometry.Insets;
import javafx.scene.control.Label;
import javafx.scene.layout.VBox;

import java.util.Comparator;

public class MuSigHistoryView extends View<VBox, MuSigHistoryModel, MuSigHistoryController> {
    private final RichTableView<MuSigTradeHistoryListItem> tableView;
    private final Label placeholderLabel = new Label();

    public MuSigHistoryView(MuSigHistoryModel model, MuSigHistoryController controller) {
        super(new VBox(), model, controller);

        tableView = new RichTableView<>(model.getSortedListItems(),
                Res.get("muSig.trade.history.headline"),
                Res.get("muSig.trade.history.numTrades"),
                controller::applySearchPredicate);
        tableView.getTableView().setPlaceholder(placeholderLabel);
        configTableView();
        tableView.getTableView().scrollHorizontallyWhenColumnsDoNotFit();

        root.setPadding(new Insets(0, 40, 0, 40));
        root.getChildren().add(tableView);
    }

    @Override
    protected void onViewAttached() {
        placeholderLabel.textProperty().bind(model.getPlaceholderText());
        tableView.initialize();
    }

    @Override
    protected void onViewDetached() {
        placeholderLabel.textProperty().unbind();
        tableView.dispose();
    }

    RichTableView<MuSigTradeHistoryListItem> getTableView() {
        return tableView;
    }

    private void configTableView() {
        // At the smallest window (DesktopModel.MIN_WIDTH) the table is about 720 px wide and scrolls to the columns
        // which do not fit. The columns which tell what happened in a trade come first; the CSV export has all columns.
        // Each minimum width fits its header and the usual texts of its cells (a price of six digits or with eight
        // decimals, a short trade ID), except long user names and payment methods.
        // Together they fit the table of a window of 1440 px with its vertical scroll bar, so that the table only
        // scrolls sideways in smaller windows.
        tableView.getColumns().add(DateColumnUtil.getDateColumn(Res.get("muSig.trade.history.table.date"),
                tableView.getSortOrder()));
        tableView.getColumns().add(new BisqTableColumn.Builder<MuSigTradeHistoryListItem>()
                .title(Res.get("muSig.trade.history.table.outcome"))
                .minWidth(90)
                .comparator(Comparator.comparing(MuSigTradeHistoryListItem::getOutcome))
                .valueSupplier(MuSigTradeHistoryListItem::getOutcome)
                // A translation can be longer than the column, and a Warning path closure needs its full sentence
                .tooltipSupplier(MuSigTradeHistoryListItem::getOutcomeDetails)
                .build());
        tableView.getColumns().add(new BisqTableColumn.Builder<MuSigTradeHistoryListItem>()
                .title(Res.get("muSig.trade.history.table.market"))
                .minWidth(75)
                .comparator(Comparator.comparing(item -> item.getMarket().getMarketCodes()))
                .valueSupplier(item -> item.getMarket().getMarketCodes())
                .build());
        tableView.getColumns().add(new BisqTableColumn.Builder<MuSigTradeHistoryListItem>()
                .minWidth(95)
                .left()
                .comparator(Comparator.comparing(MuSigTradeHistoryListItem::getDirectionalTitle))
                .valueSupplier(MuSigTradeHistoryListItem::getDirectionalTitle)
                .build());
        tableView.getColumns().add(new BisqTableColumn.Builder<MuSigTradeHistoryListItem>()
                .title(Res.get("muSig.trade.history.table.peerProfile"))
                .minWidth(102)
                .left()
                .comparator(Comparator.comparing(MuSigTradeHistoryListItem::getPeersUserName))
                .valueSupplier(MuSigTradeHistoryListItem::getPeersUserName)
                .build());
        tableView.getColumns().add(new BisqTableColumn.Builder<MuSigTradeHistoryListItem>()
                .title(Res.get("muSig.trade.history.table.quoteAmount"))
                .minWidth(110)
                .comparator(Comparator.comparing(MuSigTradeHistoryListItem::getNonBtcAmount))
                .valueSupplier(MuSigTradeHistoryListItem::getNonBtcAmountString)
                .build());
        tableView.getColumns().add(new BisqTableColumn.Builder<MuSigTradeHistoryListItem>()
                .title(Res.get("muSig.trade.history.table.baseAmount"))
                .minWidth(111)
                .comparator(Comparator.comparing(MuSigTradeHistoryListItem::getBtcAmount))
                .valueSupplier(MuSigTradeHistoryListItem::getBtcAmountString)
                .build());
        tableView.getColumns().add(new BisqTableColumn.Builder<MuSigTradeHistoryListItem>()
                .title(Res.get("muSig.trade.history.table.price"))
                .minWidth(152)
                .comparator(Comparator.comparing(MuSigTradeHistoryListItem::getPrice))
                .valueSupplier(MuSigTradeHistoryListItem::getPriceString)
                .build());
        tableView.getColumns().add(new BisqTableColumn.Builder<MuSigTradeHistoryListItem>()
                .title(Res.get("muSig.trade.history.table.payment"))
                .minWidth(78)
                .comparator(Comparator.comparing(MuSigTradeHistoryListItem::getPaymentMethodString))
                .valueSupplier(MuSigTradeHistoryListItem::getPaymentMethodString)
                .build());
        tableView.getColumns().add(new BisqTableColumn.Builder<MuSigTradeHistoryListItem>()
                .title(Res.get("muSig.trade.history.table.tradeId"))
                .minWidth(84)
                .comparator(Comparator.comparing(MuSigTradeHistoryListItem::getTradeId))
                .valueSupplier(MuSigTradeHistoryListItem::getShortTradeId)
                .tooltipSupplier(MuSigTradeHistoryListItem::getTradeId)
                .build());
        tableView.getColumns().add(new BisqTableColumn.Builder<MuSigTradeHistoryListItem>()
                .title(Res.get("muSig.trade.history.table.myRole"))
                .minWidth(72)
                .comparator(Comparator.comparing(MuSigTradeHistoryListItem::getMyRole))
                .valueSupplier(MuSigTradeHistoryListItem::getMyRole)
                .build());
        tableView.getColumns().add(new BisqTableColumn.Builder<MuSigTradeHistoryListItem>()
                .title(Res.get("muSig.trade.history.table.myProfile"))
                .minWidth(96)
                .left()
                .comparator(Comparator.comparing(MuSigTradeHistoryListItem::getMyUserName))
                .valueSupplier(MuSigTradeHistoryListItem::getMyUserName)
                .build());
    }
}

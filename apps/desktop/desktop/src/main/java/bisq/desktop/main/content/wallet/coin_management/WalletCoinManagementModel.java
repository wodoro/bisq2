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

import bisq.desktop.common.view.Model;
import javafx.beans.property.BooleanProperty;
import javafx.beans.property.SimpleBooleanProperty;
import javafx.collections.FXCollections;
import javafx.collections.ObservableList;
import javafx.collections.transformation.SortedList;
import lombok.Getter;

@Getter
public class WalletCoinManagementModel implements Model {
    private final ObservableList<WalletUtxoListItem> listItems = FXCollections.observableArrayList();
    // The table sorts this list by the selected column; without one it keeps this order
    private final SortedList<WalletUtxoListItem> orderedListItems = new SortedList<>(listItems, WalletUtxoListItem.ORDER);
    private final SortedList<WalletUtxoListItem> sortedList = new SortedList<>(orderedListItems);
    private final BooleanProperty walletSyncing = new SimpleBooleanProperty();
}

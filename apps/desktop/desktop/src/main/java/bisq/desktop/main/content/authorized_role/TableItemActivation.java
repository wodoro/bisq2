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

package bisq.desktop.main.content.authorized_role;

import bisq.desktop.components.table.ActivatableTableItem;
import javafx.collections.ListChangeListener;

/**
 * Activates the items of a list as long as they are in it, so that an item which left the list observes nothing. The
 * listener of a TableList does this for the filtered items, but takes only the first part of a change.
 */
public final class TableItemActivation implements ListChangeListener<ActivatableTableItem> {
    @Override
    public void onChanged(Change<? extends ActivatableTableItem> change) {
        while (change.next()) {
            change.getRemoved().forEach(ActivatableTableItem::onDeactivate);
            change.getAddedSubList().forEach(ActivatableTableItem::onActivate);
        }
    }
}

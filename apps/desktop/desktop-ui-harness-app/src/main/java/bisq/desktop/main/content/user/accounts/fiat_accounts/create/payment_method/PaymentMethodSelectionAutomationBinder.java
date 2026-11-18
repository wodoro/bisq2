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

package bisq.desktop.main.content.user.accounts.fiat_accounts.create.payment_method;

import bisq.desktop_ui_harness_app.AbstractDesktopAutomationViewBinder;

/**
 * Table rows are recycled, so they get no selectors. Scenarios filter with the search input and select the first row
 * with the keyboard on the table.
 */
public final class PaymentMethodSelectionAutomationBinder extends AbstractDesktopAutomationViewBinder<PaymentMethodSelectionView> {
    @Override
    public Class<PaymentMethodSelectionView> viewType() {
        return PaymentMethodSelectionView.class;
    }

    @Override
    public void bind(PaymentMethodSelectionView view) {
        scope(view.getRoot(), "payment-method-selection");
        id(view.searchInput(), "search");
        id(view.paymentMethodTable(), "table");
    }
}

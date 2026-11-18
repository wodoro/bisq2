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

import bisq.desktop_ui_harness_app.DesktopAutomationBinderTestSupport;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.mockito.Mockito.mock;

class PaymentMethodSelectionAutomationBinderTest extends DesktopAutomationBinderTestSupport {
    @Test
    void bindsSelectorsOutsideProductionView() {
        PaymentMethodSelectionView view = new PaymentMethodSelectionView(new PaymentMethodSelectionModel(List.of()), mock(PaymentMethodSelectionController.class));

        assertNoScope(view.getRoot());

        new PaymentMethodSelectionAutomationBinder().bind(view);

        assertScope(view.getRoot(), "payment-method-selection");
        assertId(view.searchInput(), "search");
        assertId(view.paymentMethodTable(), "table");
    }
}

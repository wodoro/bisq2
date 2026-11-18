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

package bisq.desktop.main.content.user.accounts.fiat_accounts;

import bisq.desktop_ui_harness_app.DesktopAutomationBinderTestSupport;
import org.junit.jupiter.api.Test;

import static org.mockito.Mockito.mock;

class FiatPaymentAccountsAutomationBinderTest extends DesktopAutomationBinderTestSupport {
    @Test
    void bindsSelectorsOutsideProductionView() {
        FiatPaymentAccountsView view = new FiatPaymentAccountsView(new FiatPaymentAccountsModel(), mock(FiatPaymentAccountsController.class));

        assertNoScope(view.getRoot());

        new FiatPaymentAccountsAutomationBinder().bind(view);

        assertScope(view.getRoot(), "fiat-payment-accounts");
        assertId(view.createFirstAccountAction(), "create-account");
        assertId(view.createAnotherAccountAction(), "create-another-account");
    }
}

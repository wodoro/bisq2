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

package bisq.desktop.main.content.user.accounts.crypto_accounts.create.data.form;

import bisq.account.payment_method.crypto.CryptoPaymentMethod;
import bisq.desktop_ui_harness_app.DesktopAutomationBinderTestSupport;
import org.junit.jupiter.api.Test;

import static org.mockito.Mockito.mock;

class MoneroFormAutomationBinderTest extends DesktopAutomationBinderTestSupport {
    @Test
    void bindsSelectorsOutsideProductionView() {
        MoneroFormView view = new MoneroFormView(new MoneroFormModel("monero", new CryptoPaymentMethod("XMR")),
                mock(MoneroFormController.class));

        assertNoScope(view.getRoot());

        new MoneroFormAutomationBinder().bind(view);

        assertScope(view.getRoot(), "monero-form");
        assertId(view.addressInput(), "address");
        assertId(view.mainAddressInput(), "main-address");
        assertId(view.privateViewKeyInput(), "private-view-key");
        assertId(view.useSubAddressesAction(), "use-sub-addresses");
    }
}

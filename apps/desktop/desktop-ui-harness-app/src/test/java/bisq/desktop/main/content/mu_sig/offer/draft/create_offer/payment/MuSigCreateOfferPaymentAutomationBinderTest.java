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

package bisq.desktop.main.content.mu_sig.offer.draft.create_offer.payment;

import bisq.desktop_ui_harness_app.DesktopAutomationBinderTestSupport;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class MuSigCreateOfferPaymentAutomationBinderTest extends DesktopAutomationBinderTestSupport {
    @Test
    void bindsTheOverlayControlsOutsideProductionView() {
        MuSigCreateOfferPaymentView view = new MuSigCreateOfferPaymentView(new MuSigCreateOfferPaymentModel(),
                mock(MuSigCreateOfferPaymentController.class));

        assertNoScope(view.getRoot());
        assertNoId(view.createAccountAction());

        new MuSigCreateOfferPaymentAutomationBinder().bind(view);

        assertScope(view.getRoot(), "mu-sig-create-offer-payment");
        assertId(view.noAccountOverlayCloseAction(), "no-account-close");
        assertId(view.createAccountAction(), "create-account");
        assertId(view.multipleAccountsOverlayCloseAction(), "multiple-accounts-close");
        assertId(view.accountSelection(), "account-selection");
        assertId(view.noPaymentMethodSelectedOverlayCloseAction(), "no-method-close");
    }

    @Test
    void methodIdsComeFromThePaymentRail() {
        assertThat(MuSigCreateOfferPaymentAutomationBinder.methodId("ZELLE")).isEqualTo("method-zelle");
        assertThat(MuSigCreateOfferPaymentAutomationBinder.methodId("NATIONAL_BANK")).isEqualTo("method-national-bank");
    }
}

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

package bisq.desktop.main.content.mu_sig.offer.draft.create_offer.amount_and_price.amount;

import bisq.desktop.common.Browser;
import bisq.desktop_ui_harness_app.DesktopAutomationBinderTestSupport;
import bisq.settings.Cookie;
import bisq.settings.DontShowAgainService;
import bisq.settings.SettingsService;
import javafx.scene.layout.VBox;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class MuSigCreateOfferAmountAutomationBinderTest extends DesktopAutomationBinderTestSupport {
    // The overlay's wiki link asks the browser settings
    @BeforeEach
    void initializeBrowser() {
        SettingsService settingsService = mock(SettingsService.class);
        when(settingsService.getCookie()).thenReturn(new Cookie());
        Browser.initialize(null, settingsService, mock(DontShowAgainService.class));
    }

    @AfterEach
    void resetBrowser() {
        Browser.initialize(null, null, null);
    }

    @Test
    void bindsAmountStepSelectorsOutsideProductionView() {
        MuSigCreateOfferAmountView view = new MuSigCreateOfferAmountView(new MuSigCreateOfferAmountModel(),
                mock(MuSigCreateOfferAmountController.class),
                new VBox());

        assertNoScope(view.getRoot());
        assertNoId(view.learnMoreAction());

        new MuSigCreateOfferAmountAutomationBinder().bind(view);

        assertScope(view.getRoot(), "mu-sig-create-offer-amount");
        assertId(view.learnMoreAction(), "learn-more");
        assertId(view.fixedAmountAction(), "fixed-amount");
        assertId(view.rangeAmountAction(), "range-amount");
        assertId(view.amountStepInfo(), "amount-step-info");
    }
}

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


package bisq.desktop.main.content.mu_sig.offer.draft.take_offer.amount;

import bisq.desktop.common.Browser;
import bisq.desktop_ui_harness_app.DesktopAutomationBinderTestSupport;
import bisq.settings.Cookie;
import bisq.settings.DontShowAgainService;
import bisq.settings.SettingsService;
import javafx.scene.layout.VBox;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.ResourceAccessMode;
import org.junit.jupiter.api.parallel.ResourceLock;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@ResourceLock(value = "Browser", mode = ResourceAccessMode.READ_WRITE)
class MuSigTakeOfferAmountAutomationBinderTest extends DesktopAutomationBinderTestSupport {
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
    void bindsSelectorsOutsideProductionView() {
        MuSigTakeOfferAmountView view = new MuSigTakeOfferAmountView(new MuSigTakeOfferAmountModel(),
                mock(MuSigTakeOfferAmountController.class), new VBox());

        assertNoScope(view.getRoot());

        new MuSigTakeOfferAmountAutomationBinder().bind(view);

        assertScope(view.getRoot(), "mu-sig-take-offer-amount");
        assertId(view.amountStepNote(), "amount-step-note");
        assertId(view.learnMoreAction(), "learn-more");
        assertId(view.getOverlay(), "limit-overlay");
        assertId(view.closeOverlayButton(), "overlay-close");
    }
}

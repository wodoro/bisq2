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

package bisq.desktop.main.content.user.accounts.fiat_accounts.create.data.form;

import bisq.desktop.common.Browser;
import bisq.desktop_ui_harness_app.DesktopAutomationBinderTestSupport;
import bisq.settings.Cookie;
import bisq.settings.DontShowAgainService;
import bisq.settings.SettingsService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ZelleFormAutomationBinderTest extends DesktopAutomationBinderTestSupport {
    // The form's hyperlink box asks the browser settings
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
        ZelleFormView view = new ZelleFormView(new ZelleFormModel("zelle"), mock(ZelleFormController.class));

        assertNoScope(view.getRoot());

        new ZelleFormAutomationBinder().bind(view);

        assertScope(view.getRoot(), "zelle-form");
        assertId(view.holderNameInput(), "holder-name");
        assertId(view.emailOrMobileNrInput(), "email-or-mobile");
        assertId(view.overlayCloseAction(), "overlay-close");
    }
}

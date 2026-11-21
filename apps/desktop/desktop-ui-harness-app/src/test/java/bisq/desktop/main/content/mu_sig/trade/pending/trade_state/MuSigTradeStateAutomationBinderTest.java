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
package bisq.desktop.main.content.mu_sig.trade.pending.trade_state;

import bisq.desktop_ui_harness_app.DesktopAutomationBinderTestSupport;
import javafx.scene.layout.HBox;
import javafx.scene.layout.VBox;
import org.junit.jupiter.api.Test;

import static org.mockito.Mockito.mock;

class MuSigTradeStateAutomationBinderTest extends DesktopAutomationBinderTestSupport {
    @Test
    void bindsTheAlertBannerAndTheFailureText() {
        MuSigTradeStateView view = new MuSigTradeStateView(new MuSigTradeStateModel(),
                mock(MuSigTradeStateController.class), new VBox(), new HBox());

        assertNoScope(view.getRoot());
        assertNoId(view.tradeAlertLabel());
        assertNoId(view.errorMessageLabel());
        assertNoId(view.mediationBannerLabel());
        assertNoId(view.acceptMediationResultButton());
        assertNoId(view.rejectMediationResultButton());
        assertNoId(view.ownWarningTxLabel());
        assertNoId(view.publishOwnWarningTxButton());

        new MuSigTradeStateAutomationBinder().bind(view);

        assertScope(view.getRoot(), "mu-sig-trade-state");
        assertId(view.tradeAlertLabel(), "trade-alert");
        assertId(view.errorMessageLabel(), "error-message");
        assertId(view.mediationBannerLabel(), "mediation-banner");
        assertId(view.acceptMediationResultButton(), "accept-mediation-result");
        assertId(view.rejectMediationResultButton(), "reject-mediation-result");
        assertId(view.ownWarningTxLabel(), "own-warning-tx");
        assertId(view.publishOwnWarningTxButton(), "publish-own-warning-tx");
    }
}

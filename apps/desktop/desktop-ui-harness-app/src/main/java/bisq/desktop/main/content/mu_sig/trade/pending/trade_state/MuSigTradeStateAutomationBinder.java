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

import bisq.desktop_ui_harness_app.AbstractDesktopAutomationViewBinder;

public final class MuSigTradeStateAutomationBinder extends AbstractDesktopAutomationViewBinder<MuSigTradeStateView> {
    @Override
    public Class<MuSigTradeStateView> viewType() {
        return MuSigTradeStateView.class;
    }

    @Override
    public void bind(MuSigTradeStateView view) {
        scope(view.getRoot(), "mu-sig-trade-state");
        // The banner of a MuSigTradeAlert and the text of a failed trade
        id(view.tradeAlertLabel(), "trade-alert");
        id(view.errorMessageLabel(), "error-message");
        // The mediation banner, which also shows the state of a signed custom payout
        id(view.mediationBannerLabel(), "mediation-banner");
        // Accept of a mediation result, which asks for a confirmation before it signs
        id(view.acceptMediationResultButton(), "accept-mediation-result");
        // Reject of a mediation result, which asks for a confirmation before it stores the rejection
        id(view.rejectMediationResultButton(), "reject-mediation-result");
        // The own Warning Tx: its text and the button, which asks for a confirmation before it posts
        id(view.ownWarningTxLabel(), "own-warning-tx");
        id(view.publishOwnWarningTxButton(), "publish-own-warning-tx");
    }
}

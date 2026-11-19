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

package bisq.desktop.main.content.bisq_easy.trade_wizard.direction_and_market;

import bisq.desktop_ui_harness_app.AbstractDesktopAutomationViewBinder;

public final class TradeWizardDirectionAndMarketAutomationBinder extends AbstractDesktopAutomationViewBinder<TradeWizardDirectionAndMarketView> {
    @Override
    public Class<TradeWizardDirectionAndMarketView> viewType() {
        return TradeWizardDirectionAndMarketView.class;
    }

    @Override
    public void bind(TradeWizardDirectionAndMarketView view) {
        scope(view.getRoot(), "bisq-easy-trade-wizard-direction-market");
        id(view.buyAction(), "buy");
        id(view.sellAction(), "sell");
    }
}

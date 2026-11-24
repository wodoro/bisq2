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

import bisq.desktop_ui_harness_app.AbstractDesktopAutomationViewBinder;

public final class MuSigCreateOfferAmountAutomationBinder extends AbstractDesktopAutomationViewBinder<MuSigCreateOfferAmountView> {
    @Override
    public Class<MuSigCreateOfferAmountView> viewType() {
        return MuSigCreateOfferAmountView.class;
    }

    @Override
    public void bind(MuSigCreateOfferAmountView view) {
        scope(view.getRoot(), "mu-sig-create-offer-amount");
        id(view.learnMoreAction(), "learn-more");
        id(view.fixedAmountAction(), "fixed-amount");
        id(view.rangeAmountAction(), "range-amount");
        id(view.amountStepInfo(), "amount-step-info");
    }
}

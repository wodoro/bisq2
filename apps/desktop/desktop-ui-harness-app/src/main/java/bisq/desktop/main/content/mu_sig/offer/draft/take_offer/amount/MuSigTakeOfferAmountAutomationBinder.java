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

import bisq.desktop_ui_harness_app.AbstractDesktopAutomationViewBinder;

public final class MuSigTakeOfferAmountAutomationBinder extends AbstractDesktopAutomationViewBinder<MuSigTakeOfferAmountView> {
    @Override
    public Class<MuSigTakeOfferAmountView> viewType() {
        return MuSigTakeOfferAmountView.class;
    }

    @Override
    public void bind(MuSigTakeOfferAmountView view) {
        scope(view.getRoot(), "mu-sig-take-offer-amount");
        id(view.amountStepNote(), "amount-step-note");
        id(view.learnMoreAction(), "learn-more");
        id(view.getOverlay(), "limit-overlay");
        id(view.closeOverlayButton(), "overlay-close");
    }
}

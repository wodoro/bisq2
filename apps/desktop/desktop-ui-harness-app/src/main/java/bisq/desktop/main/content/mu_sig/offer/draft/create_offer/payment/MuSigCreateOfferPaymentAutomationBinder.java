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

import bisq.desktop.main.content.mu_sig.offer.draft.components.MuSigPaymentMethodChipButtonAutomation;
import bisq.desktop_ui_harness_app.AbstractDesktopAutomationViewBinder;

import java.util.Locale;

/**
 * One id per payment method chip from its payment rail (ZELLE: method-zelle). The chips are rebuilt when the market
 * changes; scenarios re-enter the step after such a change.
 */
public final class MuSigCreateOfferPaymentAutomationBinder extends AbstractDesktopAutomationViewBinder<MuSigCreateOfferPaymentView> {
    @Override
    public Class<MuSigCreateOfferPaymentView> viewType() {
        return MuSigCreateOfferPaymentView.class;
    }

    @Override
    public void bind(MuSigCreateOfferPaymentView view) {
        scope(view.getRoot(), "mu-sig-create-offer-payment");
        view.paymentMethodActions().forEach((paymentRailName, chipButton) ->
                id(MuSigPaymentMethodChipButtonAutomation.chipAction(chipButton), methodId(paymentRailName)));
        id(view.noAccountOverlayCloseAction(), "no-account-close");
        id(view.createAccountAction(), "create-account");
        id(view.multipleAccountsOverlayCloseAction(), "multiple-accounts-close");
        id(view.accountSelection(), "account-selection");
        id(view.noPaymentMethodSelectedOverlayCloseAction(), "no-method-close");
    }

    static String methodId(String paymentRailName) {
        return "method-" + paymentRailName.toLowerCase(Locale.ROOT).replace('_', '-');
    }
}

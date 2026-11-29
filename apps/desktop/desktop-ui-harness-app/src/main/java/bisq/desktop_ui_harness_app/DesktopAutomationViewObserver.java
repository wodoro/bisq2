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

package bisq.desktop_ui_harness_app;

import bisq.desktop.common.view.TabViewAutomationBinder;
import bisq.desktop.common.view.View;
import bisq.desktop.common.view.ViewLifecycleObserver;
import bisq.desktop.main.content.academy.overview.OverviewAcademyAutomationBinder;
import bisq.desktop.main.content.authorized_role.arbitrator.mu_sig.MuSigArbitrationCaseHeaderAutomationBinder;
import bisq.desktop.main.content.authorized_role.arbitrator.mu_sig.MuSigArbitratorAutomationBinder;
import bisq.desktop.main.content.authorized_role.mediator.mu_sig.MuSigMediationCaseHeaderAutomationBinder;
import bisq.desktop.main.content.authorized_role.mediator.mu_sig.MuSigMediatorAutomationBinder;
import bisq.desktop.main.content.bisq_easy.onboarding.BisqEasyOnboardingAutomationBinder;
import bisq.desktop.main.content.bisq_easy.trade_wizard.TradeWizardAutomationBinder;
import bisq.desktop.main.content.bisq_easy.trade_wizard.direction_and_market.TradeWizardDirectionAndMarketAutomationBinder;
import bisq.desktop.main.content.chat.message_container.ChatMessageContainerAutomationBinder;
import bisq.desktop.main.content.mu_sig.offer.draft.create_offer.MuSigCreateOfferAutomationBinder;
import bisq.desktop.main.content.mu_sig.offer.draft.create_offer.amount_and_price.MuSigCreateOfferAmountAndPriceAutomationBinder;
import bisq.desktop.main.content.mu_sig.offer.draft.create_offer.amount_and_price.amount.MuSigCreateOfferAmountAutomationBinder;
import bisq.desktop.main.content.mu_sig.offer.draft.create_offer.amount_and_price.amount.container.fix.MuSigFixAmountAutomationBinder;
import bisq.desktop.main.content.mu_sig.offer.draft.create_offer.amount_and_price.amount.container.range.MuSigRangeAmountAutomationBinder;
import bisq.desktop.main.content.mu_sig.offer.draft.create_offer.amount_and_price.price.MuSigCreateOfferPriceAutomationBinder;
import bisq.desktop.main.content.mu_sig.offer.draft.create_offer.direction_and_market.MuSigCreateOfferDirectionAndMarketAutomationBinder;
import bisq.desktop.main.content.mu_sig.offer.draft.create_offer.payment.MuSigCreateOfferPaymentAutomationBinder;
import bisq.desktop.main.content.mu_sig.offer.draft.create_offer.review.MuSigCreateOfferReviewAutomationBinder;
import bisq.desktop.main.content.mu_sig.offer.draft.take_offer.MuSigTakeOfferAutomationBinder;
import bisq.desktop.main.content.mu_sig.offer.draft.take_offer.amount.container.fix.slider.MuSigTakeOfferFixAmountSliderAutomationBinder;
import bisq.desktop.main.content.mu_sig.offer.draft.take_offer.payment.MuSigTakeOfferPaymentAutomationBinder;
import bisq.desktop.main.content.mu_sig.offer.draft.amount_components.text_input.MuSigAmountTextInputAutomationBinder;
import bisq.desktop.main.content.mu_sig.offer.draft.take_offer.amount.MuSigTakeOfferAmountAutomationBinder;
import bisq.desktop.main.content.mu_sig.offer.draft.take_offer.amount.container.fix.MuSigTakeOfferFixAmountAutomationBinder;
import bisq.desktop.main.content.mu_sig.offer.draft.take_offer.review.MuSigTakeOfferReviewAutomationBinder;
import bisq.desktop.main.content.mu_sig.offer.listing.MuSigOfferbookAutomationBinder;
import bisq.desktop.main.content.mu_sig.offer.my_offers.MuSigMyOffersAutomationBinder;
import bisq.desktop.main.content.mu_sig.onboarding.MuSigDashboardAutomationBinder;
import bisq.desktop.main.content.mu_sig.trade.pending.trade_state.MuSigTradeStateAutomationBinder;
import bisq.desktop.main.content.mu_sig.trade.pending.trade_state.states.MuSigBuyerSendPaymentAutomationBinder;
import bisq.desktop.main.content.mu_sig.trade.pending.trade_state.states.MuSigDepositWaitAutomationBinder;
import bisq.desktop.main.content.mu_sig.trade.pending.trade_state.states.MuSigSellerCloseWaitAutomationBinder;
import bisq.desktop.main.content.mu_sig.trade.pending.trade_state.states.MuSigSellerConfirmPaymentReceiptAutomationBinder;
import bisq.desktop.main.content.mu_sig.trade.pending.trade_state.states.MuSigTradeClosedAutomationBinder;
import bisq.desktop.main.content.mu_sig.trade.pending.trade_state.states.MuSigWarningPathAutomationBinder;
import bisq.desktop.main.content.support.resources.ResourcesAutomationBinder;
import bisq.desktop.main.content.trade_apps.overview.TradeOverviewAutomationBinder;
import bisq.desktop.main.content.user.accounts.crypto_accounts.CryptoAssetAccountsAutomationBinder;
import bisq.desktop.main.content.user.accounts.crypto_accounts.create.CreateCryptoAssetAccountAutomationBinder;
import bisq.desktop.main.content.user.accounts.crypto_accounts.create.currency.CryptoAssetSelectionAutomationBinder;
import bisq.desktop.main.content.user.accounts.crypto_accounts.create.data.form.MoneroFormAutomationBinder;
import bisq.desktop.main.content.user.accounts.crypto_accounts.create.summary.CryptoAssetPaymentSummaryAutomationBinder;
import bisq.desktop.main.content.user.accounts.fiat_accounts.FiatPaymentAccountsAutomationBinder;
import bisq.desktop.main.content.user.accounts.fiat_accounts.create.CreatePaymentAccountAutomationBinder;
import bisq.desktop.main.content.user.accounts.fiat_accounts.create.data.form.ZelleFormAutomationBinder;
import bisq.desktop.main.content.user.accounts.fiat_accounts.create.payment_method.PaymentMethodSelectionAutomationBinder;
import bisq.desktop.main.content.user.accounts.fiat_accounts.create.summary.PaymentSummaryAutomationBinder;
import bisq.desktop.main.content.wallet.WalletAutomationBinder;
import bisq.desktop.main.content.wallet.coin_management.WalletCoinManagementAutomationBinder;
import bisq.desktop.main.content.wallet.dashboard.WalletDashboardAutomationBinder;
import bisq.desktop.main.content.wallet.receive.address.WalletReceiveAddressAutomationBinder;
import bisq.desktop.main.content.wallet.send.WalletSendAutomationBinder;
import bisq.desktop.main.content.wallet.settings.WalletSettingsAutomationBinder;
import bisq.desktop.main.content.wallet.setup_wallet_wizard.SetupWalletWizardAutomationBinder;
import bisq.desktop.main.content.wallet.setup_wallet_wizard.protect.SetupWalletWizardProtectAutomationBinder;
import bisq.desktop.main.content.wallet.setup_wallet_wizard.verify.SetupWalletWizardVerifyAutomationBinder;
import bisq.desktop.main.left.LeftNavAutomationBinder;
import bisq.desktop.overlay.onboarding.create_profile.CreateProfileAutomationBinder;
import bisq.desktop.overlay.onboarding.welcome.WelcomeAutomationBinder;
import bisq.desktop.overlay.tac.TacAutomationBinder;
import bisq.desktop.overlay.tac.legal_terms.TacLegalTermsAutomationBinder;
import bisq.desktop.overlay.tac.risk_ack.TacRiskAckAutomationBinder;
import bisq.desktop.splash.SplashAutomationBinder;

import java.util.List;

final class DesktopAutomationViewObserver implements ViewLifecycleObserver {
    private final List<DesktopAutomationViewBinder<?>> binders;

    DesktopAutomationViewObserver() {
        this(defaultBinders());
    }

    // A binder missing here binds nothing, and its selectors only fail in a scenario run
    static List<DesktopAutomationViewBinder<?>> defaultBinders() {
        return List.of(
                new ChatMessageContainerAutomationBinder(),
                new LeftNavAutomationBinder(),
                new MuSigOfferbookAutomationBinder(),
                new MuSigMyOffersAutomationBinder(),
                new MuSigCreateOfferAutomationBinder(),
                new MuSigCreateOfferDirectionAndMarketAutomationBinder(),
                new BisqEasyOnboardingAutomationBinder(),
                new TradeWizardAutomationBinder(),
                new TradeWizardDirectionAndMarketAutomationBinder(),
                new MuSigCreateOfferAmountAndPriceAutomationBinder(),
                new MuSigCreateOfferAmountAutomationBinder(),
                new MuSigFixAmountAutomationBinder(),
                new MuSigRangeAmountAutomationBinder(),
                new MuSigTakeOfferFixAmountAutomationBinder(),
                new MuSigCreateOfferPriceAutomationBinder(),
                new MuSigTakeOfferAutomationBinder(),
                new MuSigTakeOfferReviewAutomationBinder(),
                new MuSigTakeOfferAmountAutomationBinder(),
                new MuSigTakeOfferFixAmountSliderAutomationBinder(),
                new MuSigTakeOfferPaymentAutomationBinder(),
                new MuSigAmountTextInputAutomationBinder(),
                new MuSigDashboardAutomationBinder(),
                new SplashAutomationBinder(),
                new TacAutomationBinder(),
                new TacRiskAckAutomationBinder(),
                new TacLegalTermsAutomationBinder(),
                new WelcomeAutomationBinder(),
                new CreateProfileAutomationBinder(),
                new WalletAutomationBinder(),
                new WalletCoinManagementAutomationBinder(),
                new WalletSettingsAutomationBinder(),
                new WalletDashboardAutomationBinder(),
                new WalletReceiveAddressAutomationBinder(),
                new WalletSendAutomationBinder(),
                new SetupWalletWizardAutomationBinder(),
                new SetupWalletWizardProtectAutomationBinder(),
                new SetupWalletWizardVerifyAutomationBinder(),
                new MuSigCreateOfferPaymentAutomationBinder(),
                new MuSigCreateOfferReviewAutomationBinder(),
                new FiatPaymentAccountsAutomationBinder(),
                new CreatePaymentAccountAutomationBinder(),
                new PaymentMethodSelectionAutomationBinder(),
                new ZelleFormAutomationBinder(),
                new PaymentSummaryAutomationBinder(),
                new CryptoAssetAccountsAutomationBinder(),
                new CreateCryptoAssetAccountAutomationBinder(),
                new CryptoAssetSelectionAutomationBinder(),
                new MoneroFormAutomationBinder(),
                new CryptoAssetPaymentSummaryAutomationBinder(),
                new TradeOverviewAutomationBinder(),
                new OverviewAcademyAutomationBinder(),
                new ResourcesAutomationBinder(),
                new MuSigTradeStateAutomationBinder(),
                new MuSigDepositWaitAutomationBinder(),
                new MuSigSellerCloseWaitAutomationBinder(),
                new MuSigSellerConfirmPaymentReceiptAutomationBinder(),
                new MuSigWarningPathAutomationBinder(),
                new MuSigBuyerSendPaymentAutomationBinder(),
                new MuSigTradeClosedAutomationBinder(),
                new MuSigMediatorAutomationBinder(),
                new MuSigMediationCaseHeaderAutomationBinder(),
                new MuSigArbitratorAutomationBinder(),
                new MuSigArbitrationCaseHeaderAutomationBinder(),
                // Generic binders last: only the first matching binder binds a view
                new TabViewAutomationBinder()
        );
    }

    DesktopAutomationViewObserver(List<DesktopAutomationViewBinder<?>> binders) {
        this.binders = List.copyOf(binders);
    }

    @Override
    public void onViewAttached(View<?, ?, ?> view) {
        bind(view);
    }

    private void bind(View<?, ?, ?> view) {
        for (DesktopAutomationViewBinder<?> binder : binders) {
            if (binder.tryBind(view)) {
                return;
            }
        }
    }
}

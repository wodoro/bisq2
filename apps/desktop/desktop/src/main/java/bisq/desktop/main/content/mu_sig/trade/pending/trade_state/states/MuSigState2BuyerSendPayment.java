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

package bisq.desktop.main.content.mu_sig.trade.pending.trade_state.states;

import bisq.account.accounts.Account;
import bisq.account.accounts.AccountPayload;
import bisq.account.accounts.util.AccountUtils;
import bisq.account.payment_method.PaymentMethod;
import bisq.account.payment_method.PaymentRail;
import bisq.chat.mu_sig.open_trades.MuSigOpenTradeChannel;
import bisq.common.observable.Pin;
import bisq.desktop.ServiceProvider;
import bisq.desktop.common.Icons;
import bisq.desktop.common.threading.UIThread;
import bisq.desktop.common.utils.ClipboardUtil;
import bisq.desktop.common.utils.TradeExceptionHandler;
import bisq.desktop.components.controls.MaterialTextArea;
import bisq.desktop.components.controls.MaterialTextField;
import bisq.desktop.components.controls.WrappingText;
import bisq.desktop.components.controls.validator.SettableErrorValidator;
import bisq.desktop.components.overlay.Popup;
import bisq.i18n.Res;
import bisq.trade.mu_sig.MuSigDepositTxNotConfirmedException;
import bisq.trade.mu_sig.MuSigPeerAccountDataMissingException;
import bisq.trade.mu_sig.MuSigTrade;
import bisq.trade.mu_sig.MuSigWarningPathException;
import bisq.trade.mu_sig.events.buyer.PaymentInitiatedEvent;
import com.google.common.annotations.VisibleForTesting;
import de.jensd.fx.fontawesome.AwesomeIcon;
import javafx.beans.binding.Bindings;
import javafx.beans.binding.BooleanBinding;
import javafx.beans.property.BooleanProperty;
import javafx.beans.property.SimpleBooleanProperty;
import javafx.geometry.Insets;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.layout.HBox;
import javafx.scene.layout.VBox;
import lombok.Getter;
import lombok.Setter;
import lombok.extern.slf4j.Slf4j;
import org.fxmisc.easybind.EasyBind;
import org.fxmisc.easybind.Subscription;

import javax.annotation.Nullable;
import java.util.Optional;
import java.util.Set;

@Slf4j
public class MuSigState2BuyerSendPayment extends MuSigBaseState {
    private final Controller controller;

    public MuSigState2BuyerSendPayment(ServiceProvider serviceProvider,
                                       MuSigTrade trade,
                                       MuSigOpenTradeChannel channel) {
        controller = new Controller(serviceProvider, trade, channel);
    }

    public VBox getRoot() {
        return controller.getView().getRoot();
    }

    @VisibleForTesting
    Controller getController() {
        return controller;
    }

    @VisibleForTesting
    static class Controller extends MuSigBaseState.Controller<Model, View> {
        private static final RestrictedConfirmation CONFIRMATION = new RestrictedConfirmation(
                PaymentInitiatedEvent.class,
                "muSig.trade.state.phase2a.restrictedConfirmation.refused",
                "muSig.trade.state.phase2a.restrictedConfirmation.kept");

        // The seller's account data is missing or banned
        private boolean peersAccountBlocked;
        private Pin daemonTradeStatusPin;

        private Controller(ServiceProvider serviceProvider,
                           MuSigTrade trade,
                           MuSigOpenTradeChannel channel) {
            super(serviceProvider, trade, channel);
        }

        @Override
        protected Model createModel(MuSigTrade trade, MuSigOpenTradeChannel channel) {
            return new Model(trade, channel);
        }

        @Override
        protected View createView() {
            return new View(model, this);
        }

        @Override
        public void onActivate() {
            super.onActivate();

            MuSigTrade trade = model.getTrade();

            AccountPayload<?> peersAccountPayload = trade.getPeer().getAccountPayload().orElse(null);
            // A taker can get here before the maker's account data, and a maker which moved on by its own confirmation
            // before the taker's message (deposit-confirmation.md rules 8 and 8b). This is a normal wait, shown as
            // information and not as an error. Without the seller's account data the buyer cannot pay, so the
            // confirmation stays disabled until the trade view builds the step again with the data.
            model.setPeersAccountDataMissing(peersAccountPayload == null);
            if (peersAccountPayload == null) {
                log.info("The peer's account data of trade {} has not arrived yet", trade.getShortId());
                peersAccountBlocked = true;
                model.getAccountDataBannedValidator().setIsInvalid(false);
                model.setSellersAccountData(Res.get("muSig.trade.details.dataNotYetProvided"));
            } else if (muSigService.isAccountDataBanned(peersAccountPayload)) {
                peersAccountBlocked = true;
                model.getAccountDataBannedValidator().setIsInvalid(true);

                // The service reports the displayed account data once per trade, not the stored payload, which can
                // hold private data
                muSigService.reportBannedAccountData(trade, model.getChannel().getPeer());

                new Popup().warning(Res.get("muSig.trade.state.phase2a.accountDataBanned.popup.warning.buyer")).show();
            } else {
                peersAccountBlocked = false;
                model.getAccountDataBannedValidator().setIsInvalid(false);
            }

            if (peersAccountPayload != null) {
                model.setSellersAccountData(peersAccountPayload.getAccountDataDisplayString());
            }
            // A Warning Tx of either trader can come while the step is shown
            daemonTradeStatusPin = trade.daemonTradeStatusObservable().addObserver(status ->
                    UIThread.run(this::updateConfirmFiatSentButtonDisabled));

            Optional<AccountPayload<?>> optionalMyAccountPayload = trade.getMyself().getAccountPayload();
            if (optionalMyAccountPayload.isPresent()) {
                AccountPayload<?> myAccountPayload = optionalMyAccountPayload.get();
                PaymentRail paymentRail = myAccountPayload.getPaymentMethod().getPaymentRail();
                Set<Account<? extends PaymentMethod<?>, ?>> accountsWithSamePaymentRail = accountService.findAccountsForPaymentRail(paymentRail);
                Optional<Account<? extends PaymentMethod<?>, ?>> myAccount = accountService.findAccount(myAccountPayload);
                if (accountsWithSamePaymentRail.size() > 1) {
                    String myAccountName = myAccount
                            .map(Account::getAccountName)
                            .orElse(Res.get("data.na"));
                    model.setMyAccountName(Optional.of(myAccountName));
                } else {
                    model.setMyAccountName(Optional.empty());
                }
                // The hint belongs to a transfer which the buyer must not start before the seller's data arrived
                model.setPaymentReasonVisible(peersAccountPayload != null
                        && AccountUtils.showReasonForPayment(myAccountPayload));
            } else {
                log.error("My account data of trade {} is missing", trade.getShortId());
                model.setMyAccountName(Optional.of(Res.get("data.na")));
                model.setPaymentReasonVisible(false);
            }

            // While the seller's data is missing the headline says to wait, so that no line of the step reads as an
            // instruction to pay. The amount stays in its field below
            String formattedNonBtcAmount = model.getFormattedNonBtcAmount();
            if (model.getMarket().isBaseCurrencyBitcoin()) {
                String paymentMethodName = trade.getContract().getNonBtcSidePaymentMethodSpec().getShortDisplayString();
                model.setHeadline(peersAccountPayload == null
                        ? Res.get("muSig.trade.state.phase2a.headline.waitingForAccountData.fiat")
                        : Res.get("muSig.trade.state.phase2a.headline.fiat", formattedNonBtcAmount, paymentMethodName));
                model.setPeersAccountDataDescription(Res.get("muSig.trade.state.phase2a.sellersAccount.fiat"));
            } else {
                String nonBtcCurrencyCode = model.getNonBtcCurrencyCode();
                model.setHeadline(peersAccountPayload == null
                        ? Res.get("muSig.trade.state.phase2a.headline.waitingForAccountData.crypto", nonBtcCurrencyCode)
                        : Res.get("muSig.trade.state.phase2a.headline.crypto", formattedNonBtcAmount,
                        nonBtcCurrencyCode));
                model.setPeersAccountDataDescription(Res.get("muSig.trade.state.phase2a.sellersAccount.crypto",
                        nonBtcCurrencyCode));
            }
        }

        @Override
        public void onDeactivate() {
            super.onDeactivate();
            Optional.ofNullable(daemonTradeStatusPin).ifPresent(Pin::unbind);
            daemonTradeStatusPin = null;
        }

        @Override
        protected void onConfirmationKeptChanged() {
            updateConfirmFiatSentButtonDisabled();
        }

        // On the Warning path the trade ends on the chain without the cooperative close, so a payment sent now could not
        // be settled by the trade; the domain refuses it as well (MuSigTradeService.paymentInitiated)
        private void updateConfirmFiatSentButtonDisabled() {
            boolean onTheWarningPath = model.getTrade().isOnTheWarningPath();
            model.getConfirmFiatSentButtonDisabled()
                    .set(peersAccountBlocked || onTheWarningPath || isConfirmationKept());
            model.getWarningPathHintVisible().set(onTheWarningPath);
        }

        // The domain refuses the payment while the deposit is not confirmed (MuSigTradeService.paymentInitiated). The
        // question "did you send" would then only lead into that refusal, or let a buyer who has not paid think the
        // step is open, so the reason is shown instead of the question.
        void onConfirmFiatSent() {
            // The disabled button is not the only way into this handler (the Enter key of a default button, a harness
            // or a later shortcut), so the handler checks the same state
            if (model.getConfirmFiatSentButtonDisabled().get()) {
                log.warn("The payment of trade {} cannot be confirmed: the seller's account data is missing or banned, "
                        + "the trade is on the Warning path, or the accepted payment is kept",
                        model.getTrade().getShortId());
                return;
            }
            Optional<MuSigDepositTxNotConfirmedException.Reason> blocker = model.getTrade().findDepositPaymentBlocker();
            if (blocker.isPresent()) {
                showDepositNotConfirmedWarning(blocker.get());
                return;
            }
            MuSigTradeActionConfirmation.create(
                            Res.get("muSig.trade.state.phase2a.confirmPaymentSent.popup", model.getFormattedNonBtcAmount()),
                            this::confirmFiatSent)
                    .show();
        }

        private void confirmFiatSent() {
            try {
                if (TradeExceptionHandler.run(() -> muSigTradeService.paymentInitiated(model.getTrade()))) {
                    onConfirmationAccepted(CONFIRMATION);
                    sendTradeLogMessage(Res.encode("muSig.trade.state.phase2a.tradeLogMessage.buyer",
                            model.getChannel().getMyUserIdentity().getUserName(), model.getQuoteCode()));
                }
            } catch (MuSigDepositTxNotConfirmedException e) {
                // The chain status changed while the question was shown
                showDepositNotConfirmedWarning(e.getReason());
            } catch (MuSigPeerAccountDataMissingException e) {
                // The step checks it before the question; the domain refuses it as well
                new Popup().warning(model.getMarket().isBaseCurrencyBitcoin()
                        ? Res.get("muSig.trade.state.phase2a.sellersAccountMissing.buyer")
                        : Res.get("muSig.trade.state.phase2a.sellersAccountMissing.buyer.crypto",
                        model.getNonBtcCurrencyCode())).show();
            } catch (MuSigWarningPathException e) {
                // The daemon status changed while the question was shown
                new Popup().warning(Res.get("muSig.trade.state.paymentStep.warningPath")).show();
            }
        }

        private static void showDepositNotConfirmedWarning(MuSigDepositTxNotConfirmedException.Reason reason) {
            String key = switch (reason) {
                case REORGED_BACK -> "muSig.trade.state.phase2a.depositReorged.popup.warning";
                case NOT_KNOWN -> "muSig.trade.state.phase2a.depositNotKnown.popup.warning";
                case CONFLICTED -> "muSig.trade.state.phase2a.depositConflicted.popup.warning";
            };
            new Popup().warning(Res.get(key)).show();
        }
    }

    @Getter
    @VisibleForTesting
    static class Model extends MuSigBaseState.Model {
        private final BooleanProperty confirmFiatSentButtonDisabled = new SimpleBooleanProperty();
        // A disabled button takes no mouse event, so a tooltip would not show; the reason is shown below it
        private final BooleanProperty warningPathHintVisible = new SimpleBooleanProperty();
        private final SettableErrorValidator accountDataBannedValidator = new SettableErrorValidator(Res.get("muSig.trade.state.phase2a.accountDataBannedError.buyer"));
        @Setter
        private boolean peersAccountDataMissing;
        @Setter
        private String sellersAccountData;
        @Setter
        private Optional<String> myAccountName = Optional.empty();
        @Setter
        private boolean paymentReasonVisible;
        @Setter
        private String peersAccountDataDescription;
        @Setter
        private String headline;

        protected Model(MuSigTrade trade, MuSigOpenTradeChannel channel) {
            super(trade, channel);
        }
    }

    public static class View extends MuSigBaseState.View<Model, Controller> {
        private final Button confirmFiatSentButton;
        private final MaterialTextArea sellersAccountData;
        private final MaterialTextField quoteAmount, myAccountName;
        private final WrappingText headline, accountDataWaitInfo;
        private final HBox paymentReasonHbox;
        private final Label warningPathHint, refusedByRestrictionHint;
        @Nullable
        private Subscription copyIconsSubscription;

        private View(Model model, Controller controller) {
            super(model, controller);

            headline = MuSigFormUtils.getHeadline();
            // Right below the headline, so that it is seen in a small window, and wrapped for longer translations. The
            // headline names what the buyer waits for, in the words of the market, so the info does not repeat it
            accountDataWaitInfo = MuSigFormUtils.getInfo(Res.get("muSig.trade.state.phase2a.accountDataWaitInfo"));
            // The space of the with-data screen between the headline and the first field
            VBox.setMargin(accountDataWaitInfo, new Insets(0, 0, 10, 0));

            quoteAmount = MuSigFormUtils.getTextField(Res.get("muSig.trade.state.phase2a.quoteAmount.buyer"), "", false);
            myAccountName = MuSigFormUtils.getTextField(Res.get("muSig.trade.state.phase2a.myAccountName.buyer"), "", false);
            sellersAccountData = MuSigFormUtils.addTextArea("", "", false);
            sellersAccountData.setValidator(model.getAccountDataBannedValidator());

            Label paymentReason = new Label(Res.get("muSig.trade.state.phase2a.paymentReason"));
            paymentReason.setWrapText(true);
            paymentReason.getStyleClass().add("text-fill-grey-dimmed");

            Label warningIcon = new Label();
            warningIcon.getStyleClass().add("text-fill-grey-dimmed");
            Icons.getIconForLabel(AwesomeIcon.WARNING_SIGN, warningIcon, "0.85em");

            HBox.setMargin(warningIcon, new Insets(2.5, 0, 0, 0));
            paymentReasonHbox = new HBox(7.5, warningIcon, paymentReason);

            confirmFiatSentButton = new Button();
            confirmFiatSentButton.setDefaultButton(true);
            warningPathHint = MuSigFormUtils.getWarningPathHint();
            refusedByRestrictionHint = MuSigFormUtils.getStepHint(null);

            VBox.setMargin(confirmFiatSentButton, new Insets(10, 0, 5, 0));
            root.getChildren().addAll(
                    headline,
                    accountDataWaitInfo,
                    quoteAmount,
                    myAccountName,
                    sellersAccountData,
                    paymentReasonHbox,
                    confirmFiatSentButton,
                    warningPathHint,
                    refusedByRestrictionHint);
        }

        @Override
        protected void onViewAttached() {
            super.onViewAttached();

            headline.textProperty().bind(Bindings.when(model.getWarningPathHintVisible())
                    .then(Res.get("muSig.trade.state.paymentStep.warningPath.headline"))
                    .otherwise(model.getHeadline()));
            quoteAmount.setText(model.getFormattedNonBtcAmount());
            quoteAmount.getIconButton().setOnAction(e -> ClipboardUtil.copyToClipboard(model.getNonBtcAmount()));
            model.getMyAccountName().ifPresent(myAccountName::setText);
            myAccountName.setVisible(model.getMyAccountName().isPresent());
            myAccountName.setManaged(myAccountName.isVisible());
            sellersAccountData.setDescription(model.getPeersAccountDataDescription());
            sellersAccountData.setText(model.getSellersAccountData());
            sellersAccountData.validate();
            boolean accountDataMissing = model.isPeersAccountDataMissing();
            copyIconsSubscription = EasyBind.subscribe(model.getWarningPathHintVisible(),
                    warningPath -> updateCopyIcons(accountDataMissing || warningPath));
            accountDataWaitInfo.setVisible(accountDataMissing);
            accountDataWaitInfo.setManaged(accountDataMissing);
            paymentReasonHbox.setVisible(model.isPaymentReasonVisible());
            paymentReasonHbox.setManaged(model.isPaymentReasonVisible());
            confirmFiatSentButton.setText(Res.get("muSig.trade.state.phase2a.confirmFiatSent"));
            confirmFiatSentButton.setOnAction(e -> controller.onConfirmFiatSent());
            confirmFiatSentButton.disableProperty().bind(model.getConfirmFiatSentButtonDisabled());
            warningPathHint.visibleProperty().bind(model.getWarningPathHintVisible());
            warningPathHint.managedProperty().bind(model.getWarningPathHintVisible());
            // A disabled button shows no tooltip; a screen reader reads the reason with the button: the Warning path or the
            // line of a restriction
            confirmFiatSentButton.accessibleHelpProperty().bind(Bindings.when(model.getWarningPathHintVisible())
                    .then(warningPathHint.getText())
                    .otherwise(model.getRestrictedConfirmationHint()));
            refusedByRestrictionHint.textProperty().bind(model.getRestrictedConfirmationHint());
            // On the Warning path the step does not run, so the line of a restriction would tell something untrue
            BooleanBinding restrictedConfirmationHintVisible = model.getRestrictedConfirmationHint().isNotNull()
                    .and(model.getWarningPathHintVisible().not());
            refusedByRestrictionHint.visibleProperty().bind(restrictedConfirmationHintVisible);
            refusedByRestrictionHint.managedProperty().bind(restrictedConfirmationHintVisible);
        }

        // Without the seller's data there is nothing to copy. On the Warning path, and while the data is missing, a
        // copy of the amount or the data would invite the transfer which the step says not to make
        private void updateCopyIcons(boolean hidden) {
            if (hidden) {
                sellersAccountData.hideIcon();
                quoteAmount.hideIcon();
            } else {
                sellersAccountData.showIcon();
                quoteAmount.showIcon();
            }
        }

        @VisibleForTesting
        Label warningPathHint() {
            return warningPathHint;
        }

        @VisibleForTesting
        Label refusedByRestrictionHint() {
            return refusedByRestrictionHint;
        }

        @VisibleForTesting
        Button confirmFiatSentButton() {
            return confirmFiatSentButton;
        }

        @VisibleForTesting
        MaterialTextArea sellersAccountData() {
            return sellersAccountData;
        }

        @VisibleForTesting
        WrappingText accountDataWaitInfo() {
            return accountDataWaitInfo;
        }

        @VisibleForTesting
        WrappingText headline() {
            return headline;
        }

        @VisibleForTesting
        MaterialTextField quoteAmount() {
            return quoteAmount;
        }

        @VisibleForTesting
        HBox paymentReasonHbox() {
            return paymentReasonHbox;
        }

        @Override
        protected void onViewDetached() {
            super.onViewDetached();

            headline.textProperty().unbind();
            confirmFiatSentButton.disableProperty().unbind();
            confirmFiatSentButton.accessibleHelpProperty().unbind();
            if (copyIconsSubscription != null) {
                copyIconsSubscription.unsubscribe();
                copyIconsSubscription = null;
            }
            warningPathHint.visibleProperty().unbind();
            warningPathHint.managedProperty().unbind();
            refusedByRestrictionHint.textProperty().unbind();
            refusedByRestrictionHint.visibleProperty().unbind();
            refusedByRestrictionHint.managedProperty().unbind();
            confirmFiatSentButton.setOnAction(null);
            quoteAmount.getIconButton().setOnAction(null);
        }
    }
}

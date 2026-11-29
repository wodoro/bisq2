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
import bisq.account.accounts.crypto.CryptoAssetAccountPayload;
import bisq.account.payment_method.PaymentMethod;
import bisq.chat.mu_sig.open_trades.MuSigOpenTradeChannel;
import bisq.common.observable.Pin;
import bisq.desktop.ServiceProvider;
import bisq.desktop.common.threading.UIThread;
import bisq.desktop.common.utils.TradeExceptionHandler;
import bisq.desktop.components.controls.MaterialTextArea;
import bisq.desktop.components.controls.WrappingText;
import bisq.desktop.components.overlay.Popup;
import bisq.i18n.Res;
import bisq.trade.mu_sig.MuSigCustomPayoutSignaturePendingException;
import bisq.trade.mu_sig.MuSigPeerAccountDataMissingException;
import bisq.trade.mu_sig.MuSigTrade;
import bisq.trade.mu_sig.MuSigWarningPathException;
import bisq.trade.mu_sig.events.seller.PaymentReceiptConfirmedEvent;
import com.google.common.annotations.VisibleForTesting;
import javafx.beans.property.BooleanProperty;
import javafx.beans.property.SimpleBooleanProperty;
import javafx.geometry.Insets;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.layout.VBox;
import lombok.Getter;
import lombok.Setter;
import lombok.extern.slf4j.Slf4j;

import java.util.Optional;

@Slf4j
public class MuSigState3aSellerConfirmPaymentReceipt extends MuSigBaseState {
    private final Controller controller;

    public MuSigState3aSellerConfirmPaymentReceipt(ServiceProvider serviceProvider,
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
                PaymentReceiptConfirmedEvent.class,
                "muSig.trade.state.phase3a.restrictedConfirmation.refused",
                "muSig.trade.state.phase3a.restrictedConfirmation.kept");

        private boolean peersAccountDataMissing;
        private Pin daemonTradeStatusPin;

        private Controller(ServiceProvider serviceProvider, MuSigTrade trade, MuSigOpenTradeChannel channel) {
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

            Optional<Account<? extends PaymentMethod<?>, ?>> account = trade.getMyself().getAccountPayload()
                    .flatMap(accountService::findAccount);
            AccountPayload<?> peersAccountPayload = trade.getPeer().getAccountPayload().orElse(null);
            // A taker can get here before the maker's account data, and a maker which moved on by its own confirmation
            // before the taker's message (deposit-confirmation.md rules 8 and 8b). This is a normal wait, shown as
            // information and not as an error. Without the buyer's account data the seller cannot check who paid, and
            // the confirmation releases the seller's side for good, so it stays disabled, as on the buyer's side,
            // until the trade view builds the step again.
            boolean peersAccountDataMissing = peersAccountPayload == null;
            if (peersAccountDataMissing) {
                log.info("The peer's account data of trade {} has not arrived yet", trade.getShortId());
            }
            model.setPeersAccountDataMissing(peersAccountDataMissing);
            this.peersAccountDataMissing = peersAccountDataMissing;
            updateConfirmPaymentReceiptButtonDisabled();
            // A Warning Tx of either trader can come while the step is shown (BU-91)
            daemonTradeStatusPin = trade.daemonTradeStatusObservable().addObserver(status ->
                    UIThread.run(this::updateConfirmPaymentReceiptButtonDisabled));
            // While the data is missing the market decides the layout, so that it does not change when the data arrives
            boolean isBaseCurrencyBitcoin = model.getMarket().isBaseCurrencyBitcoin();
            model.setAccountDataWaitInfo(isBaseCurrencyBitcoin
                    ? Res.get("muSig.trade.state.phase3a.buyersAccountMissing.seller")
                    : Res.get("muSig.trade.state.phase3a.buyersAccountMissing.seller.crypto"));
            if (!isBaseCurrencyBitcoin) {
                // The crypto comes to the address of the own account; the peer's address is where the peer receives.
                // The confirmation waits for the peer's data, so the question waits with it
                String ownAddress = trade.getMyself().getAccountPayload()
                        .filter(CryptoAssetAccountPayload.class::isInstance)
                        .map(payload -> ((CryptoAssetAccountPayload) payload).getAddress())
                        .orElse(Res.get("data.na"));
                model.setVerifyReceiptInfo(peersAccountDataMissing
                        ? ""
                        : Res.get("muSig.trade.state.phase3a.verifyReceipt.account.crypto",
                        model.getNonBtcCurrencyCode(), ownAddress));
                model.setPeersAccountDataDescription("");
                model.setBuyersAccountData("");
                model.setFiatAccount(false);
            } else {
                String accountName = account
                        .map(Account::getAccountName)
                        .orElse(Res.get("data.na"));
                model.setVerifyReceiptInfo(Res.get("muSig.trade.state.phase3a.verifyReceipt.account.fiat", accountName));
                model.setPeersAccountDataDescription(Res.get("muSig.trade.state.phase3a.buyersAccount.fiat"));
                model.setBuyersAccountData(peersAccountPayload == null
                        ? Res.get("muSig.trade.details.dataNotYetProvided")
                        : peersAccountPayload.getAccountDataDisplayString());
                model.setFiatAccount(true);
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
            updateConfirmPaymentReceiptButtonDisabled();
        }

        // On the Warning path the trade ends on the chain without the cooperative close, so the confirmation would
        // release the seller's side for nothing; the domain refuses it as well (MuSigTradeService.paymentReceiptConfirmed)
        private void updateConfirmPaymentReceiptButtonDisabled() {
            boolean onTheWarningPath = model.getTrade().isOnTheWarningPath();
            model.getConfirmPaymentReceiptButtonDisabled()
                    .set(peersAccountDataMissing || onTheWarningPath || isConfirmationKept());
            model.getWarningPathHintVisible().set(onTheWarningPath);
        }

        void onPaymentReceiptConfirmed() {
            // The disabled button is not the only way into this handler (the Enter key of a default button, a harness
            // or a later shortcut), so the handler checks the same state
            if (model.getConfirmPaymentReceiptButtonDisabled().get()) {
                log.warn("The receipt of trade {} cannot be confirmed: the buyer's account data is missing, the trade "
                        + "is on the Warning path, or the accepted confirmation is kept", model.getTrade().getShortId());
                return;
            }
            MuSigTradeActionConfirmation.create(
                            Res.get("muSig.trade.state.phase3a.confirmPaymentReceipt.popup",
                                    model.getFormattedNonBtcAmount()),
                            this::confirmPaymentReceipt)
                    .show();
        }

        private void confirmPaymentReceipt() {
            try {
                if (TradeExceptionHandler.run(() -> muSigTradeService.paymentReceiptConfirmed(model.getTrade()))) {
                    onConfirmationAccepted(CONFIRMATION);
                    sendTradeLogMessage(Res.encode("muSig.trade.state.phase3a.logMessage",
                            model.getChannel().getMyUserIdentity().getUserName(), model.getFormattedNonBtcAmount()));
                }
            } catch (MuSigPeerAccountDataMissingException e) {
                // The step checks it before the question; the domain refuses it as well
                new Popup().warning(model.getAccountDataWaitInfo()).show();
            } catch (MuSigCustomPayoutSignaturePendingException e) {
                new Popup().warning(Res.get("muSig.trade.state.phase3a.customPayoutSignaturePending")).show();
            } catch (MuSigWarningPathException e) {
                // The daemon status changed while the question was shown
                new Popup().warning(Res.get("muSig.trade.state.paymentStep.warningPath")).show();
            }
        }
    }

    @Getter
    @VisibleForTesting
    static class Model extends MuSigBaseState.Model {
        @Setter
        private String verifyReceiptInfo;
        @Setter
        private String buyersAccountData;
        @Setter
        private String peersAccountDataDescription;
        @Setter
        private boolean isFiatAccount;
        @Setter
        private boolean peersAccountDataMissing;
        @Setter
        private String accountDataWaitInfo;
        private final BooleanProperty confirmPaymentReceiptButtonDisabled = new SimpleBooleanProperty();
        // A disabled button takes no mouse event, so a tooltip would not show; the reason is shown below it
        private final BooleanProperty warningPathHintVisible = new SimpleBooleanProperty();

        protected Model(MuSigTrade trade, MuSigOpenTradeChannel channel) {
            super(trade, channel);
        }
    }

    public static class View extends MuSigBaseState.View<Model, Controller> {
        private final WrappingText headline;
        private final Button confirmPaymentReceiptButton;
        private final Label warningPathHint, refusedByRestrictionHint;
        private final WrappingText accountDataWaitInfo, verifyBuyersAccountInfo, verifyReceiptInfo;
        private final MaterialTextArea buyersAccountData;

        private View(Model model, Controller controller) {
            super(model, controller);

            headline = MuSigFormUtils.getHeadline();
            // Right below the headline, so that it is seen in a small window, and wrapped for longer translations
            accountDataWaitInfo = MuSigFormUtils.getInfo();
            verifyBuyersAccountInfo = MuSigFormUtils.getInfo(Res.get("muSig.trade.state.phase3a.verifyBuyersAccount.fiat"));
            verifyReceiptInfo = MuSigFormUtils.getInfo();
            buyersAccountData = MuSigFormUtils.addTextArea("", "", false);

            confirmPaymentReceiptButton = new Button();
            confirmPaymentReceiptButton.setDefaultButton(true);

            // The space of the with-data screen between the verify line and the field
            VBox.setMargin(accountDataWaitInfo, new Insets(0, 0, 10, 0));
            VBox.setMargin(verifyBuyersAccountInfo, new Insets(10, 0, 0, 0));
            VBox.setMargin(verifyReceiptInfo, new Insets(10, 0, 0, 0));
            VBox.setMargin(confirmPaymentReceiptButton, new Insets(5, 0, 10, 0));
            warningPathHint = MuSigFormUtils.getWarningPathHint();
            refusedByRestrictionHint = MuSigFormUtils.getStepHint(null);
            root.getChildren().addAll(headline, accountDataWaitInfo, verifyBuyersAccountInfo, buyersAccountData,
                    verifyReceiptInfo,
                    confirmPaymentReceiptButton, warningPathHint,
                    refusedByRestrictionHint);
        }

        @Override
        protected void onViewAttached() {
            super.onViewAttached();

            boolean fiatAccount = model.isFiatAccount();
            // Without the buyer's data there is nothing to compare with the receipt yet
            boolean showVerifyBuyersAccount = fiatAccount && !model.isPeersAccountDataMissing();
            verifyBuyersAccountInfo.setVisible(showVerifyBuyersAccount);
            verifyBuyersAccountInfo.setManaged(showVerifyBuyersAccount);
            buyersAccountData.setVisible(fiatAccount);
            buyersAccountData.setManaged(fiatAccount);

            headline.setText(Res.get("muSig.trade.state.phase3a.headline", model.getFormattedNonBtcAmount()));
            verifyReceiptInfo.setText(model.getVerifyReceiptInfo());
            buyersAccountData.setText(model.getBuyersAccountData());
            buyersAccountData.setDescription(model.getPeersAccountDataDescription());
            // Without the buyer's data there is nothing to copy, and the question would contradict the wait line
            boolean accountDataMissing = model.isPeersAccountDataMissing();
            accountDataWaitInfo.setText(model.getAccountDataWaitInfo());
            accountDataWaitInfo.setVisible(accountDataMissing);
            accountDataWaitInfo.setManaged(accountDataMissing);
            if (accountDataMissing) {
                buyersAccountData.hideIcon();
            } else {
                buyersAccountData.showIcon();
            }
            verifyReceiptInfo.setVisible(!accountDataMissing);
            verifyReceiptInfo.setManaged(!accountDataMissing);
            confirmPaymentReceiptButton.setText(Res.get("muSig.trade.state.phase3a.fiatReceivedButton"));
            confirmPaymentReceiptButton.setOnAction(e -> controller.onPaymentReceiptConfirmed());
            confirmPaymentReceiptButton.disableProperty().bind(model.getConfirmPaymentReceiptButtonDisabled());
            warningPathHint.visibleProperty().bind(model.getWarningPathHintVisible());
            warningPathHint.managedProperty().bind(model.getWarningPathHintVisible());
            refusedByRestrictionHint.textProperty().bind(model.getRestrictedConfirmationHint());
            refusedByRestrictionHint.visibleProperty().bind(model.getRestrictedConfirmationHint().isNotNull());
            refusedByRestrictionHint.managedProperty().bind(model.getRestrictedConfirmationHint().isNotNull());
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
        Button confirmPaymentReceiptButton() {
            return confirmPaymentReceiptButton;
        }

        @VisibleForTesting
        MaterialTextArea buyersAccountData() {
            return buyersAccountData;
        }

        @VisibleForTesting
        WrappingText verifyReceiptInfo() {
            return verifyReceiptInfo;
        }

        @VisibleForTesting
        WrappingText accountDataWaitInfo() {
            return accountDataWaitInfo;
        }

        @VisibleForTesting
        WrappingText verifyBuyersAccountInfo() {
            return verifyBuyersAccountInfo;
        }

        @Override
        protected void onViewDetached() {
            super.onViewDetached();

            confirmPaymentReceiptButton.disableProperty().unbind();
            warningPathHint.visibleProperty().unbind();
            warningPathHint.managedProperty().unbind();
            refusedByRestrictionHint.textProperty().unbind();
            refusedByRestrictionHint.visibleProperty().unbind();
            refusedByRestrictionHint.managedProperty().unbind();
            confirmPaymentReceiptButton.setOnAction(null);
        }
    }
}

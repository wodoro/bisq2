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

package bisq.desktop.main.content.wallet.send;

import bisq.common.monetary.Coin;
import bisq.common.observable.Pin;
import bisq.desktop.ServiceProvider;
import bisq.desktop.common.observable.FxBindings;
import bisq.desktop.common.threading.UIScheduler;
import bisq.desktop.common.threading.UIThread;
import bisq.desktop.common.utils.ClipboardUtil;
import bisq.desktop.common.view.Controller;
import bisq.desktop.components.overlay.Popup;
import bisq.desktop.main.content.wallet.WalletSendErrors;
import bisq.desktop.overlay.OverlayController;
import bisq.i18n.Res;
import bisq.mu_sig.MuSigService;
import bisq.presentation.formatters.AmountFormatter;
import bisq.wallet.SendQuestion;
import bisq.wallet.UnknownOutcomeSend;
import bisq.wallet.WalletCallOutcome;
import bisq.wallet.WalletService;
import lombok.Getter;
import lombok.extern.slf4j.Slf4j;

import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;

@Slf4j
public class WalletSendController implements Controller {
    @Getter
    private final WalletSendView view;
    @Getter
    private final WalletSendModel model;
    private final WalletService walletService;
    private final MuSigService muSigService;
    private boolean activated;
    private Pin unknownOutcomeSendPin, walletSyncingPin;
    private Optional<SeenAnswer> seenAnswer = Optional.empty();
    // Shows "Stop waiting" once the daemon can no longer record the send
    private Optional<UIScheduler> waitLimitTimer = Optional.empty();
    // The popup does not block the screen, so its button can be pressed again
    private Optional<Popup> stopWaitingQuestion = Optional.empty();

    // An answer of the check which the user has seen, on the screen or as a popup
    private record SeenAnswer(long sendId, String message) {
        private static Optional<SeenAnswer> of(UnknownOutcomeSend send) {
            return Optional.ofNullable(send)
                    .filter(answered -> answered.phase().isAnswered())
                    .map(answered -> new SeenAnswer(answered.id(), WalletSendCheckTexts.message(answered)));
        }
    }

    public WalletSendController(ServiceProvider serviceProvider) {
        walletService = serviceProvider.getWalletService().orElseThrow();
        // TODO Take the network of the addresses from the wallet service once it reports it; the MuSig dev shortcuts
        //  stand in for it while the only wallet is the musigd trade wallet.
        muSigService = serviceProvider.getMuSigService();
        model = new WalletSendModel(muSigService::devShortcutsAllowed);
        view = new WalletSendView(model, this);
    }

    @Override
    public void onActivate() {
        activated = true;
        walletSyncingPin = FxBindings.bind(model.getWalletSyncing()).to(walletService.getWalletSyncing());
        walletService.isWalletEncrypted()
                .thenAccept(isWalletEncrypted -> UIThread.run(() -> model.getIsPasswordVisible().set(isWalletEncrypted)));
        // WalletService holds a send of unknown outcome beyond this screen, so a reopened screen shows it again
        if (unknownOutcomeSendPin == null) {
            unknownOutcomeSendPin = walletService.getUnknownOutcomeSend()
                    .addObserver(send -> UIThread.run(this::onUnknownOutcomeSendChanged));
        } else {
            onUnknownOutcomeSendChanged();
        }
    }

    // The overlay keeps the controller, so a reopened screen starts empty and no password stays in memory. A send of
    // unknown outcome whose result the screen showed is done with; one which still blocks or needs a confirmation stays.
    // While a send runs or its check blocks, its answers still reach the user, as popups.
    @Override
    public void onDeactivate() {
        activated = false;
        walletSyncingPin.unbind();
        UnknownOutcomeSend shown = model.getUnknownOutcomeSend().get();
        if (shown != null && shown.phase().isResolved()) {
            walletService.dismissUnknownOutcomeSend(shown.id());
        }
        model.getAddress().set("");
        model.getAmount().set("");
        model.getPassword().set("");
        model.getSentTxIds().clear();
        model.getSentHeadline().set(Res.get("wallet.send.sent.headline"));
        model.getSentDescription().set("");
        model.getSentWarning().set(false);
        model.getSentOtherTxIds().clear();
        applyUnknownOutcomeSend(null);
        reportAnswerAfterClose();
    }

    void onSend() {
        if (!maySend()) {
            return;
        }
        boolean addressValid = model.getAddressValidator().validateAndGet();
        boolean amountValid = model.getAmountValidator().validateAndGet();
        if (!addressValid || !amountValid) {
            return;
        }
        Coin amount = WalletSendAmountValidator.parse(model.getAmount().get()).orElseThrow();
        String address = WalletSendAddressValidator.canonical(model.getAddress().get(), muSigService.devShortcutsAllowed()).orElseThrow();
        // An earlier payment whose outcome is not known may still be made or confirm. The confirmation carries the
        // last id of the question, so that the wallet refuses it when a payment which the question names changed later
        Optional<SendQuestion> question = walletService.findSendQuestion(address, amount.getValue());
        if (question.isPresent()) {
            UnknownOutcomeSend earlier = question.get().toConfirm();
            List<UnknownOutcomeSend> others = question.get().others();
            show(withCopyAction(new Popup(), WalletSendCheckTexts.txIds(earlier, others))
                    .headline(WalletSendCheckTexts.confirmSendAgainHeadline(earlier, address))
                    .warning(WalletSendCheckTexts.confirmSendAgain(earlier, others, address, amount))
                    .useCloseButtonAsDefault()
                    .actionButtonText(Res.get("wallet.send.confirmAgain.button"))
                    .onAction(() -> sendAfterConfirmation(earlier, question.get().lastSendId(), address, amount))
                    .closeButtonText(Res.get("action.cancel")));
            return;
        }
        submit(walletService.sendToAddress(password(), address, amount.getValue()), address, Optional.empty());
    }

    // The popup does not block the screen, so it can be confirmed after the screen moved on. WalletService refuses the
    // confirmation of a send which is no longer the one to confirm, and of a question whose payments changed since.
    private void sendAfterConfirmation(UnknownOutcomeSend earlier,
                                       long lastSendIdOfQuestion,
                                       String address,
                                       Coin amount) {
        if (activated && maySend()) {
            submit(walletService.sendToAddressAfterConfirmation(password(), address, amount.getValue(), earlier.id(),
                    lastSendIdOfQuestion), address, Optional.of(earlier));
        }
    }

    private boolean maySend() {
        return !model.getSendInProgress().get() && model.getSentTxIds().isEmpty() && !model.getSendBlocked().get();
    }

    private Optional<String> password() {
        return Optional.ofNullable(model.getPassword().get());
    }

    private void submit(CompletableFuture<String> sent, String address, Optional<UnknownOutcomeSend> earlier) {
        model.getSendInProgress().set(true);
        sent.whenComplete((txId, throwable) -> UIThread.run(() -> handleSendResult(txId, throwable, address, earlier)));
    }

    void onCopyTxId(String txId) {
        ClipboardUtil.copyToClipboard(txId);
    }

    // The text of a popup cannot be selected. Copying is not its main action, also if there is no other one.
    private static Popup withCopyAction(Popup popup, List<String> txIds) {
        if (!txIds.isEmpty()) {
            String key = txIds.size() > 1 ? "wallet.send.copyTxIds" : "wallet.send.copyTxId";
            popup.secondaryActionButtonText(Res.get(key))
                    .onSecondaryAction(() -> ClipboardUtil.copyToClipboard(String.join("\n", txIds)))
                    .doCloseOnSecondaryAction(false);
        }
        return popup;
    }

    void onRebroadcast(String txId, String earlierPayment, boolean canPayTwice) {
        walletService.rebroadcastTransaction(txId)
                .whenComplete((broadcastTxIds, throwable) -> UIThread.run(() -> {
                    if (throwable == null) {
                        show(withCopyAction(new Popup(), List.of(txId))
                                .useCloseButtonAsDefault()
                                .feedback(Res.get("wallet.send.rebroadcast.success", txId)));
                    } else if (WalletSendErrors.isAlreadyConfirmed(throwable)) {
                        show(withCopyAction(new Popup(), List.of(txId))
                                .useCloseButtonAsDefault()
                                .feedback(Res.get("wallet.send.rebroadcast.alreadyConfirmed", txId)));
                    } else {
                        // The transaction stays recorded, so the user can try again
                        show(rebroadcastOffer(WalletSendErrors.toRebroadcastFailureMessage(txId, throwable), txId,
                                earlierPayment, canPayTwice));
                    }
                }));
    }

    void onCheckAgain() {
        UnknownOutcomeSend send = walletService.getUnknownOutcomeSend().get();
        // The popup of an answer stays open while the check goes on by itself
        if (send == null || !send.phase().isCheckable()) {
            return;
        }
        // The user waits for this answer, also if it is the same as before
        seenAnswer = Optional.empty();
        model.getCheckAgainRunning().set(activated);
        walletService.checkUnknownOutcomeSendAgain();
    }

    // The user decides on what they see, so the confirmation ends the wait of this send only as long as nothing changed
    void onStopWaiting() {
        UnknownOutcomeSend seen = model.getUnknownOutcomeSend().get();
        if (seen == null || !seen.phase().canStopWaiting()
                || stopWaitingQuestion.filter(question -> !question.getIsHiddenProperty().get()).isPresent()) {
            return;
        }
        Popup question = withCopyAction(new Popup(), seen.knownTxIds())
                .warning(WalletSendCheckTexts.stopWaiting(seen))
                .useCloseButtonAsDefault()
                .actionButtonText(Res.get("wallet.send.stopWaiting.button"))
                .onAction(() -> stopWaiting(seen))
                .closeButtonText(Res.get("action.cancel"));
        stopWaitingQuestion = Optional.of(question);
        show(question);
    }

    private void stopWaiting(UnknownOutcomeSend seen) {
        // The form holds the payment of the ended wait. Sending that one again is the user's own decision.
        if (walletService.stopWaitingForUnknownOutcomeSend(seen)) {
            clearForm();
        } else {
            show(new Popup().warning(Res.get("wallet.send.stopWaiting.changed")));
        }
    }

    void onClose() {
        OverlayController.hide();
    }

    // The user may have left the screen while the daemon worked; the result must still reach them.
    private void handleSendResult(String txId,
                                  Throwable throwable,
                                  String address,
                                  Optional<UnknownOutcomeSend> earlier) {
        model.getSendInProgress().set(false);
        Optional<String> unbroadcastTxId = throwable == null
                ? Optional.empty()
                : WalletSendErrors.findUnbroadcastTxId(throwable);
        if (unbroadcastTxId.isPresent()) {
            // The wallet recorded the payment. Sending the form again would pay a second time if it still confirms.
            clearForm();
            markRecordedAsSeen(unbroadcastTxId.get());
            boolean canPayTwice = earlier.filter(send -> send.isPaymentTo(address)).isPresent();
            String message = canPayTwice
                    ? Res.get("wallet.send.error.broadcastFailed.others", unbroadcastTxId.get())
                    : WalletSendErrors.toMessage(throwable);
            show(rebroadcastOffer(message, unbroadcastTxId.get(), earlierOfRecorded(earlier, address), canPayTwice));
        } else if (throwable != null && WalletCallOutcome.isUnknown(throwable)) {
            // The payment may have been made. Address and amount show what; the screen shows the check, which keeps
            // Send disabled (wallet-state.md, Broadcast failure of a send rule 8).
            // The popup keeps the reason of the failure, which the check text does not repeat
            model.getPassword().set("");
            show(new Popup().warning(WalletSendErrors.toSendFailureMessage(throwable, walletService.getWalletSyncing().get())));
        } else if (throwable != null) {
            show(new Popup().warning(WalletSendErrors.toSendFailureMessage(throwable, walletService.getWalletSyncing().get())
                    + earlier.map(send -> "\n\n" + WalletSendCheckTexts.earlierPayment(send)).orElse("")));
        } else if (activated) {
            clearForm();
            model.getSentTxIds().setAll(txId);
        } else {
            show(withCopyAction(new Popup(), List.of(txId))
                    .useCloseButtonAsDefault()
                    .feedback(Res.get("wallet.send.sent.popup", txId)));
        }
        if (!activated) {
            reportAnswerAfterClose();
        }
    }

    // The popup of a recorded payment says all that is held of it, unless an earlier payment may be made as well
    private void markRecordedAsSeen(String txId) {
        UnknownOutcomeSend send = walletService.getUnknownOutcomeSend().get();
        if (send != null && send.phase() == UnknownOutcomeSend.Phase.RECORDED_UNBLOCKED
                && send.knownTxIds().equals(List.of(txId))) {
            seenAnswer = SeenAnswer.of(send);
        }
    }

    // The screen may have been closed or opened again since the change, so the current value counts
    private void onUnknownOutcomeSendChanged() {
        if (activated) {
            UnknownOutcomeSend send = walletService.getUnknownOutcomeSend().get();
            seenAnswer = SeenAnswer.of(send);
            applyUnknownOutcomeSend(send);
        } else {
            reportAnswerAfterClose();
        }
    }

    // Each answer is shown once, as the check of a blocked send can run again and answer differently. A running send is
    // reported by handleSendResult first.
    private void reportAnswerAfterClose() {
        if (model.getSendInProgress().get()) {
            return;
        }
        UnknownOutcomeSend send = walletService.getUnknownOutcomeSend().get();
        Optional<SeenAnswer> answer = SeenAnswer.of(send);
        if (answer.isPresent() && !answer.equals(seenAnswer)) {
            seenAnswer = answer;
            showAnswer(send);
        }
        if (unknownOutcomeSendPin != null && (send == null || !send.blocksSend())) {
            unknownOutcomeSendPin.unbind();
            unknownOutcomeSendPin = null;
        }
    }

    private void showAnswer(UnknownOutcomeSend send) {
        Popup popup = withCopyAction(new Popup(), WalletSendCheckTexts.allTxIds(send));
        String text = WalletSendCheckTexts.message(send);
        if (WalletSendCheckTexts.isWarning(send)) {
            popup.warning(text);
        } else {
            popup.feedback(text);
        }
        if (send.phase().isResolved()) {
            // Shown once is enough: a reopened screen offers a new send. A settled send stays held for its confirmation.
            walletService.dismissUnknownOutcomeSend(send.id());
        }
        WalletSendCheckTexts.checkAgainAction(send).ifPresentOrElse(
                action -> popup.actionButtonText(action).onAction(this::onCheckAgain),
                popup::useCloseButtonAsDefault);
        if (WalletSendCheckTexts.canBroadcastPayTwice(send)) {
            popup.useCloseButtonAsDefault();
        }
        show(popup);
    }

    private void applyUnknownOutcomeSend(UnknownOutcomeSend send) {
        model.getUnknownOutcomeSend().set(send);
        updateStopWaiting(send);
        if (send == null || send.phase().isResolved()) {
            model.getSendBlocked().set(false);
            model.getCheckVisible().set(false);
            model.getCheckRunning().set(false);
            model.getCheckAgainVisible().set(false);
            model.getCheckAgainRunning().set(false);
            model.getCheckTxIds().clear();
            model.getCheckOtherTxIds().clear();
            if (send != null) {
                clearForm();
                model.getSentHeadline().set(WalletSendCheckTexts.headline(send));
                model.getSentDescription().set(WalletSendCheckTexts.status(send));
                model.getSentWarning().set(WalletSendCheckTexts.isWarning(send));
                model.getSentOtherTxIds().setAll(WalletSendCheckTexts.otherTxIds(send));
                model.getSentTxIds().setAll(send.candidateTxIds());
            }
            return;
        }
        if (send.blocksSend()) {
            model.getPassword().set("");
            // A reopened screen starts empty. Once the check no longer blocks, the form shows again what was sent.
            if (isEmpty(model.getAddress().get())) {
                model.getAddress().set(send.address());
                model.getAmount().set(AmountFormatter.formatBaseAmount(Coin.asBtcFromValue(send.amount())));
            }
        }
        model.getSendBlocked().set(send.blocksSend());
        model.getCheckHeadline().set(WalletSendCheckTexts.headline(send));
        model.getCheckText().set(WalletSendCheckTexts.status(send));
        model.getCheckTxIds().setAll(WalletSendCheckTexts.txIds(send));
        model.getCheckOtherTxIds().setAll(WalletSendCheckTexts.otherTxIds(send));
        model.getCheckWarning().set(WalletSendCheckTexts.isWarning(send));
        model.getCheckRunning().set(send.phase() == UnknownOutcomeSend.Phase.CHECKING);
        if (send.phase().isAnswered()) {
            model.getCheckAgainRunning().set(false);
        }
        Optional<String> checkAgainAction = WalletSendCheckTexts.checkAgainAction(send);
        checkAgainAction.ifPresent(model.getCheckAgainText()::set);
        // The button of a check which the user asked for stays visible, disabled, until its answer
        model.getCheckAgainVisible().set(checkAgainAction.isPresent() || model.getCheckAgainRunning().get());
        model.getCheckVisible().set(true);
    }

    private void updateStopWaiting(UnknownOutcomeSend send) {
        waitLimitTimer.ifPresent(UIScheduler::stop);
        waitLimitTimer = Optional.empty();
        if (send == null || !send.phase().canStopWaiting()) {
            model.getStopWaitingVisible().set(false);
            return;
        }
        Duration remaining = walletService.getWaitLimitRemaining(send);
        model.getStopWaitingVisible().set(remaining.isZero());
        if (!remaining.isZero()) {
            waitLimitTimer = Optional.of(UIScheduler.run(() -> updateStopWaiting(model.getUnknownOutcomeSend().get()))
                    .after(remaining.toMillis() + 1));
        }
    }

    private static boolean isEmpty(String value) {
        return value == null || value.isEmpty();
    }

    private void clearForm() {
        model.getAddress().set("");
        model.getAmount().set("");
        model.getPassword().set("");
    }

    private static String earlierOfRecorded(Optional<UnknownOutcomeSend> earlier, String address) {
        return earlier.map(send -> "\n\n" + WalletSendCheckTexts.earlierPaymentOfRecorded(send, address)).orElse("");
    }

    // A failed rebroadcast offers it again, so what is known of an earlier payment is passed on to that offer
    private Popup rebroadcastOffer(String message, String txId, String earlierPayment, boolean canPayTwice) {
        Popup offer = withCopyAction(new Popup(), List.of(txId))
                .warning(message + earlierPayment)
                .actionButtonText(Res.get("wallet.send.rebroadcast.button"))
                .onAction(() -> onRebroadcast(txId, earlierPayment, canPayTwice));
        return canPayTwice ? offer.useCloseButtonAsDefault() : offer;
    }

    private void show(Popup popup) {
        if (activated) {
            popup.owner(view.getRoot());
        }
        popup.show();
    }
}

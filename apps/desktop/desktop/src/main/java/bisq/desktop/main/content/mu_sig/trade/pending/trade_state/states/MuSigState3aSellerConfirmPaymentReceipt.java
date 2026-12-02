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
import bisq.desktop.common.threading.UIScheduler;
import bisq.desktop.common.threading.UIThread;
import bisq.desktop.common.utils.TradeExceptionHandler;
import bisq.desktop.components.controls.MaterialTextArea;
import bisq.desktop.components.controls.WrappingText;
import bisq.desktop.components.overlay.Popup;
import bisq.i18n.Res;
import bisq.trade.mu_sig.MuSigCustomPayoutSignaturePendingException;
import bisq.trade.mu_sig.MuSigDaemonProblem;
import bisq.trade.mu_sig.MuSigDepositTxNotConfirmedException;
import bisq.trade.mu_sig.MuSigLateReleaseException;
import bisq.trade.mu_sig.MuSigPeerAccountDataMissingException;
import bisq.trade.mu_sig.MuSigSellerReleaseTiming;
import bisq.trade.mu_sig.MuSigTrade;
import bisq.trade.mu_sig.MuSigWarningPathException;
import bisq.trade.mu_sig.events.seller.PaymentReceiptConfirmedEvent;
import com.google.common.annotations.VisibleForTesting;
import javafx.beans.binding.Bindings;
import javafx.beans.binding.BooleanBinding;
import javafx.beans.property.BooleanProperty;
import javafx.beans.property.SimpleBooleanProperty;
import javafx.beans.property.SimpleStringProperty;
import javafx.beans.property.StringProperty;
import javafx.geometry.Insets;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.layout.VBox;
import lombok.Getter;
import lombok.Setter;
import lombok.extern.slf4j.Slf4j;
import org.fxmisc.easybind.EasyBind;
import org.fxmisc.easybind.Subscription;

import javax.annotation.Nullable;
import java.util.List;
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

        // A snapshot goes stale without an event, so the stage is assessed again while the step is shown. Not derived
        // from a figure: well below a block interval and the stale limit of the trade service
        private static final long RELEASE_TIMING_CHECK_INTERVAL_MS = 30_000;

        private long releaseTimingCheckIntervalMs = RELEASE_TIMING_CHECK_INTERVAL_MS;

        private boolean peersAccountDataMissing;
        // One confirmation per step: from the acceptance by the trade service until the trade view replaces the step,
        // a restriction refuses it, or its step fails. A second one would pass the trade service once the daemon
        // released (as for a restart) and post a second trade log line
        private boolean confirmationSent;
        private Pin daemonTradeStatusPin, daemonProblemPin;
        private List<Pin> releaseTimingPins = List.of();
        @Nullable
        private UIScheduler releaseTimingScheduler;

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
            updateConfirmation();
            // A Warning Tx of either trader can come while the step is shown
            daemonTradeStatusPin = trade.daemonTradeStatusObservable().addObserver(status ->
                    UIThread.run(this::updateConfirmation));
            releaseTimingPins = List.of(
                    trade.depositTxStatusObservable().addObserver(status -> UIThread.run(this::updateConfirmation)),
                    trade.depositTxObservationAvailableObservable().addObserver(available ->
                            UIThread.run(this::updateConfirmation)));
            daemonProblemPin = trade.daemonProblemObservable().addObserver(problem ->
                    UIThread.run(() -> onDaemonProblem(problem)));
            // seller-release-cutoff.md: the stage is assessed again on each snapshot and periodically, as a snapshot
            // goes stale without an event; the domain assesses it again at the click
            releaseTimingScheduler = UIScheduler.run(this::updateConfirmation)
                    .periodically(releaseTimingCheckIntervalMs);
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
            Optional.ofNullable(daemonProblemPin).ifPresent(Pin::unbind);
            daemonProblemPin = null;
            releaseTimingPins.forEach(Pin::unbind);
            releaseTimingPins = List.of();
            if (releaseTimingScheduler != null) {
                releaseTimingScheduler.stop();
                releaseTimingScheduler = null;
            }
        }

        // A confirmation whose daemon call was under way when a restriction began shows the refused hint first and is
        // kept once the call fails: the kept step runs by itself at the end of the restriction
        @Override
        protected void onConfirmationKeptChanged() {
            if (isConfirmationKept()) {
                confirmationSent = true;
            }
            updateConfirmation();
        }

        // A failed step of the sent confirmation is recorded on the trade, and its trade alert asks the seller to
        // repeat the step with the button (STEP_DELAYED)
        private void onDaemonProblem(@Nullable MuSigDaemonProblem problem) {
            if (confirmationSent && problem != null
                    && problem.getStep().equals(PaymentReceiptConfirmedEvent.class.getSimpleName())) {
                confirmationSent = false;
                updateConfirmation();
            }
        }

        @Override
        protected void onConfirmationRefusedByRestriction() {
            if (confirmationSent) {
                confirmationSent = false;
                updateConfirmation();
            }
        }

        // The button, the Warning path hint and the line of the stage of the release. On the Warning path the trade
        // ends on the chain without the cooperative close, so the confirmation would release the seller's side for
        // nothing; the domain refuses it as well (MuSigTradeService.paymentReceiptConfirmed)
        @VisibleForTesting
        void updateConfirmation() {
            MuSigTrade trade = model.getTrade();
            boolean onTheWarningPath = trade.isOnTheWarningPath();
            MuSigSellerReleaseTiming.Assessment timing = muSigTradeService.assessSellerRelease(trade);
            boolean disabledForAnotherReason = peersAccountDataMissing || onTheWarningPath || isConfirmationKept()
                    || confirmationSent;
            model.getConfirmPaymentReceiptButtonDisabled()
                    .set(disabledForAnotherReason || timing.stage().refusesRelease());
            model.getWarningPathHintVisible().set(onTheWarningPath);
            // While the button is disabled for another reason, the step says that reason and not the stage
            model.getReleaseTimingLine().set(disabledForAnotherReason
                    ? null
                    : releaseTimingLine(timing, muSigTradeService.isTradeRestricted()).orElse(null));
            model.getReleaseTimingWarning().set(timing.stage() != MuSigSellerReleaseTiming.Stage.DEADLINE_AHEAD);
        }

        @VisibleForTesting
        boolean isReleaseTimingCheckRunning() {
            return releaseTimingScheduler != null;
        }

        // Set before the activation, so that a test sees the periodic check run
        @VisibleForTesting
        void setReleaseTimingCheckIntervalMs(long releaseTimingCheckIntervalMs) {
            this.releaseTimingCheckIntervalMs = releaseTimingCheckIntervalMs;
        }

        // A restricted seller cannot confirm, so the lines then do not tell it to confirm now
        private static Optional<String> releaseTimingLine(MuSigSellerReleaseTiming.Assessment timing,
                                                          boolean restricted) {
            String suffix = restricted ? ".restricted" : "";
            return switch (timing.stage()) {
                case ON_TIME, RELEASED_IN_DAEMON -> Optional.empty();
                case DEADLINE_AHEAD, DEADLINE_NEAR -> {
                    int blocksLeft = timing.findBlocksToCutoff().orElseThrow();
                    String key = timing.stage() == MuSigSellerReleaseTiming.Stage.DEADLINE_AHEAD
                            ? "muSig.trade.state.phase3a.releaseTiming.deadlineAhead"
                            : "muSig.trade.state.phase3a.releaseTiming.deadlineNear";
                    yield Optional.of(Res.get(key + suffix, String.valueOf(timing.cutoffTip().orElseThrow()),
                            String.valueOf(blocksLeft), MuSigFormUtils.approximateTimeForBlocks(blocksLeft)));
                }
                case PAST_CUTOFF -> {
                    int blocksLeft = timing.findBlocksToWarning().orElseThrow();
                    yield Optional.of(Res.get("muSig.trade.state.phase3a.releaseTiming.pastCutoff" + suffix,
                            String.valueOf(timing.cutoffTip().orElseThrow()),
                            String.valueOf(timing.firstWarningTip().orElseThrow()), String.valueOf(blocksLeft),
                            MuSigFormUtils.approximateTimeForBlocks(blocksLeft)));
                }
                case WARNING_DUE -> Optional.of(Res.get("muSig.trade.state.phase3a.releaseTiming.warningDue" + suffix,
                        String.valueOf(timing.cutoffTip().orElseThrow())));
                case UNKNOWN -> Optional.of(Res.get("muSig.trade.state.phase3a.releaseTiming.unknown"));
                case REORGED_BACK -> Optional.of(Res.get("muSig.trade.state.phase3a.releaseTiming.reorgedBack"));
                case CONFLICTED -> Optional.of(Res.get("muSig.trade.state.phase3a.releaseTiming.conflicted"));
            };
        }

        void onPaymentReceiptConfirmed() {
            // The disabled button is not the only way into this handler (the Enter key of a default button, a harness
            // or a later shortcut), so the handler checks the same state
            if (model.getConfirmPaymentReceiptButtonDisabled().get()) {
                log.warn("The receipt of trade {} cannot be confirmed: the buyer's account data is missing, the trade "
                        + "is on the Warning path, the confirmation was sent or is kept, or the DepositTx is not in "
                        + "the chain", model.getTrade().getShortId());
                return;
            }
            MuSigSellerReleaseTiming.Assessment timing = muSigTradeService.assessSellerRelease(model.getTrade());
            String question;
            if (timing.stage() == MuSigSellerReleaseTiming.Stage.DEADLINE_NEAR) {
                int blocksLeft = timing.findBlocksToCutoff().orElseThrow();
                question = Res.get("muSig.trade.state.phase3a.confirmPaymentReceipt.popup.deadlineNear",
                        model.getFormattedNonBtcAmount(), String.valueOf(timing.cutoffTip().orElseThrow()),
                        String.valueOf(blocksLeft), MuSigFormUtils.approximateTimeForBlocks(blocksLeft));
            } else {
                question = Res.get("muSig.trade.state.phase3a.confirmPaymentReceipt.popup",
                        model.getFormattedNonBtcAmount());
            }
            // The usual question acknowledges no late stage. The trade service checks its refusals first (account data,
            // Warning path, custom payout signature, restriction, deposit) and then asks for a late stage with
            // MuSigLateReleaseException, which opens the late dialog: a refused seller acknowledges nothing for nothing.
            // The trade service assesses the stage again at the call, as the question can stay open for long
            MuSigTradeActionConfirmation.create(question,
                    () -> confirmPaymentReceipt(MuSigSellerReleaseTiming.NO_LATE_ACKNOWLEDGEMENT)).show();
        }

        // A late stage, or one which cannot be told, asks a second time. A paid seller is told to confirm now, as
        // waiting does not protect it, and an unpaid one not to confirm. Cancel is the default (MuSigLateReleasePopup).
        // The app stays usable while the dialog shows, so it names the trade and the amount
        private void showLateReleaseDialog(MuSigSellerReleaseTiming.Assessment timing) {
            MuSigSellerReleaseTiming.Stage stage = timing.stage();
            String headline = Res.get(stage == MuSigSellerReleaseTiming.Stage.UNKNOWN
                    ? "muSig.trade.state.phase3a.lateRelease.unknown.headline"
                    : "muSig.trade.state.phase3a.lateRelease.headline");
            String stageText = switch (stage) {
                case PAST_CUTOFF -> {
                    int blocksLeft = timing.findBlocksToWarning().orElseThrow();
                    yield Res.get("muSig.trade.state.phase3a.lateRelease.pastCutoff",
                            String.valueOf(timing.firstWarningTip().orElseThrow()), String.valueOf(blocksLeft),
                            MuSigFormUtils.approximateTimeForBlocks(blocksLeft));
                }
                case WARNING_DUE -> Res.get("muSig.trade.state.phase3a.lateRelease.warningDue");
                case UNKNOWN -> Res.get("muSig.trade.state.phase3a.lateRelease.unknown");
                // The trade service asks only for a stage which needs the acknowledgement
                case ON_TIME, DEADLINE_AHEAD, DEADLINE_NEAR, REORGED_BACK, CONFLICTED, RELEASED_IN_DAEMON ->
                        throw new IllegalStateException("No late dialog for stage " + stage);
            };
            String tradeLine = Res.get("muSig.trade.state.phase3a.lateRelease.trade", model.getTrade().getShortId(),
                    model.getFormattedNonBtcAmount());
            new MuSigLateReleasePopup(headline, tradeLine + "\n\n" + stageText, () -> confirmLateRelease(timing))
                    .show();
        }

        // The trade service asks again for a stage which changed while the dialog was shown. The blocks left change
        // without a change of the stage, and the seller weighs them, so a dialog whose numbers are no longer current
        // asks again here with the current ones
        private void confirmLateRelease(MuSigSellerReleaseTiming.Assessment shown) {
            if (isConfirmationSent()) {
                return;
            }
            MuSigSellerReleaseTiming.Assessment current = muSigTradeService.assessSellerRelease(model.getTrade());
            if (current.stage() == shown.stage() && !lateDialogNumbers(current).equals(lateDialogNumbers(shown))) {
                showLateReleaseDialog(current);
                return;
            }
            confirmPaymentReceipt(shown.stage());
        }

        // The heights which the late dialog of a stage shows
        private static List<Integer> lateDialogNumbers(MuSigSellerReleaseTiming.Assessment timing) {
            return timing.stage() == MuSigSellerReleaseTiming.Stage.PAST_CUTOFF
                    ? List.of(timing.firstWarningTip().orElseThrow(), timing.findBlocksToWarning().orElseThrow())
                    : List.of();
        }

        // A second dialog of this step, which the usable app can open next to the first, confirms nothing
        private boolean isConfirmationSent() {
            if (confirmationSent) {
                log.info("The receipt confirmation of trade {} was sent already", model.getTrade().getShortId());
            }
            return confirmationSent;
        }

        private void confirmPaymentReceipt(MuSigSellerReleaseTiming.Stage acknowledgedStage) {
            if (isConfirmationSent()) {
                return;
            }
            try {
                if (TradeExceptionHandler.run(() -> muSigTradeService.paymentReceiptConfirmed(model.getTrade(),
                        acknowledgedStage))) {
                    confirmationSent = true;
                    onConfirmationAccepted(CONFIRMATION);
                    updateConfirmation();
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
            } catch (MuSigLateReleaseException e) {
                // A late stage which the seller has not acknowledged, or one which got worse while the dialog was
                // shown: ask with the stage of the gate
                showLateReleaseDialog(e.getAssessment());
            } catch (MuSigDepositTxNotConfirmedException e) {
                new Popup().warning(Res.get(e.getReason() == MuSigDepositTxNotConfirmedException.Reason.CONFLICTED
                        ? "muSig.trade.state.phase3a.releaseTiming.conflicted"
                        : "muSig.trade.state.phase3a.releaseTiming.reorgedBack")).show();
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
        // The line of the stage of the release above the button, null while it is hidden (seller-release-cutoff.md)
        private final StringProperty releaseTimingLine = new SimpleStringProperty();
        private final BooleanProperty releaseTimingWarning = new SimpleBooleanProperty();

        protected Model(MuSigTrade trade, MuSigOpenTradeChannel channel) {
            super(trade, channel);
        }
    }

    public static class View extends MuSigBaseState.View<Model, Controller> {
        private static final String WARNING_STYLE = "bisq-text-yellow";
        private static final String INFO_STYLE = "bisq-text-grey-9";

        private final WrappingText headline;
        private final Button confirmPaymentReceiptButton;
        private final Label releaseTimingLine, warningPathHint, refusedByRestrictionHint;
        private final WrappingText accountDataWaitInfo, verifyBuyersAccountInfo, verifyReceiptInfo;
        private final MaterialTextArea buyersAccountData;
        @Nullable
        private Subscription releaseTimingWarningSubscription;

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
            // Above the button, so that the seller reads the stage before the click. It takes no focus, so the
            // default button keeps the Enter key
            releaseTimingLine = MuSigFormUtils.getStepHint(null);
            releaseTimingLine.setFocusTraversable(false);
            VBox.setMargin(releaseTimingLine, new Insets(5, 0, 0, 0));
            root.getChildren().addAll(headline, accountDataWaitInfo, verifyBuyersAccountInfo, buyersAccountData,
                    verifyReceiptInfo, releaseTimingLine,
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

            headline.textProperty().bind(Bindings.when(model.getWarningPathHintVisible())
                    .then(Res.get("muSig.trade.state.paymentStep.warningPath.headline"))
                    .otherwise(Res.get("muSig.trade.state.phase3a.headline", model.getFormattedNonBtcAmount())));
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
            // A disabled button shows no tooltip; a screen reader reads the reason with the button: the Warning path or the
            // line of a restriction
            confirmPaymentReceiptButton.accessibleHelpProperty().bind(Bindings.when(model.getWarningPathHintVisible())
                    .then(warningPathHint.getText())
                    .otherwise(model.getRestrictedConfirmationHint()));
            refusedByRestrictionHint.textProperty().bind(model.getRestrictedConfirmationHint());
            // On the Warning path the step does not run, so the line of a restriction would tell something untrue
            BooleanBinding restrictedConfirmationHintVisible = model.getRestrictedConfirmationHint().isNotNull()
                    .and(model.getWarningPathHintVisible().not());
            refusedByRestrictionHint.visibleProperty().bind(restrictedConfirmationHintVisible);
            refusedByRestrictionHint.managedProperty().bind(restrictedConfirmationHintVisible);
            releaseTimingLine.textProperty().bind(model.getReleaseTimingLine());
            releaseTimingLine.visibleProperty().bind(model.getReleaseTimingLine().isNotNull());
            releaseTimingLine.managedProperty().bind(model.getReleaseTimingLine().isNotNull());
            releaseTimingWarningSubscription = EasyBind.subscribe(model.getReleaseTimingWarning(),
                    this::applyReleaseTimingStyle);
        }

        // A warning from the last day before the cutoff on, information before it
        private void applyReleaseTimingStyle(boolean warning) {
            releaseTimingLine.getStyleClass().removeAll(WARNING_STYLE, INFO_STYLE);
            releaseTimingLine.getStyleClass().add(warning ? WARNING_STYLE : INFO_STYLE);
        }

        @VisibleForTesting
        Label releaseTimingLine() {
            return releaseTimingLine;
        }

        @VisibleForTesting
        WrappingText headline() {
            return headline;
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

            headline.textProperty().unbind();
            confirmPaymentReceiptButton.disableProperty().unbind();
            confirmPaymentReceiptButton.accessibleHelpProperty().unbind();
            warningPathHint.visibleProperty().unbind();
            warningPathHint.managedProperty().unbind();
            refusedByRestrictionHint.textProperty().unbind();
            refusedByRestrictionHint.visibleProperty().unbind();
            refusedByRestrictionHint.managedProperty().unbind();
            releaseTimingLine.textProperty().unbind();
            releaseTimingLine.visibleProperty().unbind();
            releaseTimingLine.managedProperty().unbind();
            if (releaseTimingWarningSubscription != null) {
                releaseTimingWarningSubscription.unsubscribe();
                releaseTimingWarningSubscription = null;
            }
            confirmPaymentReceiptButton.setOnAction(null);
        }
    }
}

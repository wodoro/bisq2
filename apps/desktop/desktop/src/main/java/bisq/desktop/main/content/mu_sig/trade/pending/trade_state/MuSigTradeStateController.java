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

import bisq.chat.ChatService;
import bisq.chat.mu_sig.open_trades.MuSigOpenTradeChannel;
import bisq.common.bitcoin.BitcoinNetwork;
import bisq.common.monetary.Coin;
import bisq.common.mu_sig.MusigdReason;
import bisq.common.mu_sig.MusigdReserveShortfall;
import bisq.common.observable.Observable;
import bisq.common.observable.Pin;
import bisq.common.observable.map.HashMapObserver;
import bisq.common.util.StringUtils;
import bisq.desktop.ServiceProvider;
import bisq.desktop.common.threading.UIScheduler;
import bisq.desktop.common.threading.UIThread;
import bisq.desktop.common.utils.TradeExceptionHandler;
import bisq.desktop.common.view.Controller;
import bisq.desktop.common.view.Navigation;
import bisq.desktop.components.overlay.Popup;
import bisq.desktop.main.content.mu_sig.trade.pending.trade_details.MuSigTradeDetailsController;
import bisq.desktop.main.content.mu_sig.trade.pending.trade_state.states.MuSigFormUtils;
import bisq.desktop.main.content.mu_sig.trade.pending.trade_state.states.MuSigState1aSetupDepositTx;
import bisq.desktop.main.content.mu_sig.trade.pending.trade_state.states.MuSigState1bWaitForDepositTxConfirmation;
import bisq.desktop.main.content.mu_sig.trade.pending.trade_state.states.MuSigState2BuyerSendPayment;
import bisq.desktop.main.content.mu_sig.trade.pending.trade_state.states.MuSigState2SellerWaitForPayment;
import bisq.desktop.main.content.mu_sig.trade.pending.trade_state.states.MuSigState3BuyerWaitForSellersPaymentReceiptConfirmation;
import bisq.desktop.main.content.mu_sig.trade.pending.trade_state.states.MuSigState3aSellerConfirmPaymentReceipt;
import bisq.desktop.main.content.mu_sig.trade.pending.trade_state.states.MuSigState3bSellerWaitForBuyerToCloseTrade;
import bisq.desktop.main.content.mu_sig.trade.pending.trade_state.states.MuSigState4TradeClosed;
import bisq.desktop.main.content.mu_sig.trade.pending.trade_state.states.MuSigStateWarningPath;
import bisq.desktop.navigation.NavigationTarget;
import bisq.i18n.Res;
import bisq.mu_sig.MuSigService;
import bisq.network.NetworkService;
import bisq.network.p2p.services.confidential.ack.MessageDeliveryStatus;
import bisq.network.p2p.services.confidential.resend.ResendMessageService;
import bisq.presentation.formatters.AmountFormatter;
import bisq.settings.DontShowAgainService;
import bisq.support.arbitration.mu_sig.MuSigArbitrationRequest;
import bisq.support.mediation.MediationPayoutDistributionType;
import bisq.support.mediation.mu_sig.MuSigMediationRequest;
import bisq.support.mediation.mu_sig.MuSigMediationResult;
import bisq.trade.MuSigDisputeState;
import bisq.trade.exceptions.TradeProtocolFailure;
import bisq.trade.mu_sig.MuSigCustomPayoutAcceptance;
import bisq.trade.mu_sig.MuSigCustomPayoutEligibility;
import bisq.trade.mu_sig.MuSigCustomPayoutPartyData;
import bisq.trade.mu_sig.MuSigDaemonClosure;
import bisq.trade.mu_sig.MuSigDaemonProblem;
import bisq.trade.mu_sig.MuSigDaemonTradeStatus;
import bisq.trade.mu_sig.MuSigDepositTxStatus;
import bisq.trade.mu_sig.MuSigOwnWarningTxEligibility;
import bisq.trade.mu_sig.MuSigOwnWarningTxOutcome;
import bisq.trade.mu_sig.MuSigStepDecision;
import bisq.trade.mu_sig.MuSigTimelocks;
import bisq.trade.mu_sig.MuSigTrade;
import bisq.trade.mu_sig.MuSigTradeAlert;
import bisq.trade.mu_sig.MuSigTradeService;
import bisq.trade.mu_sig.PeerCustomPayoutPsbt;
import bisq.trade.mu_sig.events.mediation.MediationResultAcceptedEvent;
import bisq.trade.mu_sig.messages.grpc.CustomPayoutPsbt;
import bisq.trade.mu_sig.protocol.MuSigHeldPeerMessageCause;
import bisq.trade.mu_sig.protocol.MuSigHeldPeerMessages;
import bisq.trade.mu_sig.protocol.MuSigTradeState;
import bisq.wallet.WalletService;
import com.google.common.annotations.VisibleForTesting;
import javafx.beans.binding.Bindings;
import javafx.beans.binding.BooleanBinding;
import lombok.Getter;
import lombok.extern.slf4j.Slf4j;
import org.fxmisc.easybind.EasyBind;
import org.fxmisc.easybind.Subscription;

import javax.annotation.Nullable;
import java.math.BigDecimal;
import java.util.EnumSet;
import java.util.Optional;
import java.util.Set;

import static com.google.common.base.Preconditions.checkNotNull;

@Slf4j
public class MuSigTradeStateController implements Controller {
    private static final Set<TradeProtocolFailure> FAILURES_WITH_OWN_TEXT = EnumSet.of(
            TradeProtocolFailure.DEPOSIT_TIMED_OUT, TradeProtocolFailure.INSUFFICIENT_FUNDS,
            TradeProtocolFailure.SETUP_EXPIRED);
    private static final long CAUSE_CHECK_INTERVAL_MS = 2000;

    @Getter
    private final MuSigTradeStateView view;
    private final MuSigTradeStateModel model;
    private final ServiceProvider serviceProvider;
    private final MuSigTradePhaseBox muSigTradePhaseBox;
    private final MuSigTradeDataHeader muSigTradeDataHeader;
    private final NetworkService networkService;
    private final MuSigTradeService tradeService;
    private final MuSigService muSigService;
    private final DontShowAgainService dontShowAgainService;
    private final Optional<ResendMessageService> resendMessageService;

    private Pin tradeStatePin, errorMessagePin, peersErrorMessagePin, disputeStatePin,
            requestMediationDeliveryStatusPin, requestArbitrationDeliveryStatusPin,
            messageDeliveryStatusByMessageIdPin, myMediationResultRejectedPin, peerMediationResultRejectedPin,
            peerAccountPayloadPin,
            daemonProblemPin, daemonStatusAlertPin, daemonTradeStatusPin, depositTxStatusPin, closeTradeDelayedPin,
            walletSyncingPin, depositTxConfirmationOverduePin, customPayoutAcceptancePin, ownWarningTxOutcomePin;
    private Subscription channelPin;
    private BooleanBinding closureReadPending;
    private long tradeSelectionVersion;
    private final Optional<WalletService> walletService;
    // Read and written on the UI thread
    private Optional<MuSigTradeAlert> tradeAlert = Optional.empty();
    private boolean tradeOnTheWarningPath;
    private boolean walletSyncing;
    // Whether the shown step read the peer's account data while it was missing
    private boolean stepBuiltWithoutPeersAccountData;
    private SetupScreen shownSetupScreen = SetupScreen.NONE;
    @Nullable
    private UIScheduler causeCheckScheduler;

    public MuSigTradeStateController(ServiceProvider serviceProvider) {
        this.serviceProvider = serviceProvider;
        networkService = serviceProvider.getNetworkService();
        tradeService = serviceProvider.getTradeService().getMuSigTradeService();
        muSigService = serviceProvider.getMuSigService();
        ChatService chatService = serviceProvider.getChatService();
        dontShowAgainService = serviceProvider.getDontShowAgainService();
        resendMessageService = serviceProvider.getNetworkService().getResendMessageService();
        walletService = serviceProvider.getWalletService();

        muSigTradePhaseBox = new MuSigTradePhaseBox(serviceProvider);
        muSigTradeDataHeader = new MuSigTradeDataHeader(serviceProvider, Res.get("muSig.trade.pending.header.peer").toUpperCase());
        model = new MuSigTradeStateModel();
        view = new MuSigTradeStateView(model, this,
                muSigTradePhaseBox.getRoot(),
                muSigTradeDataHeader.getRoot());
    }

    public void setSelectedChannel(MuSigOpenTradeChannel channel) {
        model.getChannel().set(channel);
    }

    @VisibleForTesting
    MuSigTradeStateModel getModel() {
        return model;
    }

    @VisibleForTesting
    MuSigTradePhaseBox getMuSigTradePhaseBox() {
        return muSigTradePhaseBox;
    }

    @Override
    public void onActivate() {
        closureReadPending = Bindings.createBooleanBinding(() -> {
            MuSigTrade trade = model.getTrade().get();
            return trade != null && model.getTradeIdsOfClosureReads().contains(trade.getId());
        }, model.getTrade(), model.getTradeIdsOfClosureReads());
        model.getClosureReadPending().bind(closureReadPending);
        walletService.ifPresent(wallet -> walletSyncingPin = wallet.getWalletSyncing().addObserver(syncing ->
                UIThread.run(() -> {
                    walletSyncing = Boolean.TRUE.equals(syncing);
                    updateAlertBanner();
                })));
        channelPin = EasyBind.subscribe(model.getChannel(), channel -> {
            muSigTradeDataHeader.setSelectedChannel(channel);
            muSigTradePhaseBox.setSelectedChannel(channel);
            muSigTradePhaseBox.setMyProfileBanned(false);
            muSigTradePhaseBox.setPeerBanned(false);

            removeChannelRelatedBindings();

            if (channel == null) {
                model.resetAll();
                return;
            }

            Optional<MuSigTrade> optionalMuSigTrade = tradeService.findOpenTrade(channel.getTradeId());
            if (optionalMuSigTrade.isEmpty()) {
                model.resetAll();
                return;
            }

            model.reset();

            MuSigTrade trade = optionalMuSigTrade.get();
            model.getTrade().set(trade);
            updateDisputePresentation();
            long selectionVersion = tradeSelectionVersion;
            updateCauseLines();
            causeCheckScheduler = UIScheduler.run(this::updateCauseLines)
                    .periodically(CAUSE_CHECK_INTERVAL_MS);

            disputeStatePin = trade.getTradeDispute().disputeStateObservable().addObserver(disputeState -> {
                MuSigMediationResult result = trade.getTradeDispute().getMuSigMediationResult().orElse(null);
                UIThread.run(() -> {
                    if (!isSelectedTrade(trade, selectionVersion)) {
                        return;
                    }
                    model.getMediationResult().set(result);
                    model.getDisputeState().set(disputeState);
                    model.getIsInMediation().set(shouldShowMediationBanner(disputeState));
                    model.getIsInArbitration().set(shouldShowArbitrationBanner(disputeState));
                    updateDisputePresentation();
                });
            });

            muSigTradePhaseBox.setMuSigTrade(trade);

            // Each pin runs at once and on every change of an input of the alert
            daemonProblemPin = trade.daemonProblemObservable().addObserver(problem -> {
                updateTradeAlert(trade, selectionVersion);
                Optional<MuSigStepDecision> keptAcceptanceDecision = findKeptAcceptanceDecision(trade.findDaemonProblem());
                UIThread.run(() -> {
                    if (isSelectedTrade(trade, selectionVersion)) {
                        model.getCustomPayoutAcceptanceKept().set(keptAcceptanceDecision.isPresent());
                        model.getKeptCustomPayoutAcceptanceDecision().set(keptAcceptanceDecision.orElse(null));
                        updateDisputePresentation();
                    }
                });
            });
            customPayoutAcceptancePin = trade.customPayoutAcceptanceObservable().addObserver(acceptance ->
                    UIThread.run(() -> {
                        if (isSelectedTrade(trade, selectionVersion)) {
                            model.getCustomPayoutAcceptance().set(acceptance);
                            updateDisputePresentation();
                        }
                    }));
            daemonStatusAlertPin = trade.daemonStatusAlertObservable().addObserver(alert ->
                    updateTradeAlert(trade, selectionVersion));
            daemonTradeStatusPin = trade.daemonTradeStatusObservable().addObserver(status -> {
                updateTradeAlert(trade, selectionVersion);
                updateOwnWarningTx(trade, selectionVersion);
                // The custom payout text follows the daemon's sending and closure of the payout
                UIThread.run(() -> {
                    if (isSelectedTrade(trade, selectionVersion)) {
                        updateMediationBannerText();
                    }
                });
            });
            depositTxStatusPin = trade.depositTxStatusObservable().addObserver(status -> {
                updateTradeAlert(trade, selectionVersion);
                updateOwnWarningTx(trade, selectionVersion);
                // A confirmation, or a reorg back, changes which screen a setup state shows
                UIThread.run(() -> {
                    MuSigTradeState state = model.getTradeState().get();
                    if (isSelectedTrade(trade, selectionVersion) && shownSetupScreen != SetupScreen.NONE
                            && state != null && shownSetupScreen != SetupScreen.of(state, status)) {
                        handleStateChange(state);
                    }
                });
            });
            ownWarningTxOutcomePin = trade.ownWarningTxOutcomeObservable().addObserver(outcome ->
                    updateOwnWarningTx(trade, selectionVersion));
            closeTradeDelayedPin = trade.closeTradeDelayedObservable().addObserver(delayed ->
                    updateTradeAlert(trade, selectionVersion));
            depositTxConfirmationOverduePin = trade.depositTxConfirmationOverdueObservable().addObserver(overdue ->
                    updateTradeAlert(trade, selectionVersion));

            tradeStatePin = trade.tradeStateObservable().addObserver(state -> {
                updateOwnWarningTx(trade, selectionVersion);
                boolean myCustomPayoutSigned = trade.getMyself().getCustomPayoutData().isPresent();
                UIThread.run(() -> {
                    if (!isSelectedTrade(trade, selectionVersion)) {
                        return;
                    }
                    model.getTradeState().set(state);
                    applyTradeAlert(MuSigTradeAlert.find(trade), isBehindTheWarningPath(trade));
                    if (myCustomPayoutSigned) {
                        model.getMyMediationResultDecisionMade().set(true);
                    }
                    handleStateChange(state);
                    updateDisputePresentation();
                    updateCauseLines();
                });
            });
            myMediationResultRejectedPin = trade.getMyself().mediationResultRejectedObservable().addObserver(rejected ->
                    UIThread.run(() -> {
                        if (!isSelectedTrade(trade, selectionVersion)) {
                            return;
                        }
                        // The local decision also covers custom payout signing, so false must not clear it.
                        // The peer flag below only tracks rejection.
                        if (rejected) {
                            model.getMyMediationResultDecisionMade().set(true);
                        }
                        updateDisputePresentation();
                    }));
            // The taker can get the maker's account data after the state which built the screen (deposit-confirmation.md
            // rule 8). The payment steps read it when they are built, so the step is built again once it arrives. The
            // check runs on the UI thread, after the build which it follows, and asks what that build read, so data
            // which arrives during a build is not missed and a screen which does not read the data is not rebuilt
            peerAccountPayloadPin = trade.getPeer().accountPayloadPresentObservable().addObserver(present -> {
                if (present) {
                    UIThread.run(() -> {
                        if (isSelectedTrade(trade, selectionVersion) && stepBuiltWithoutPeersAccountData) {
                            handleStateChange(model.getTradeState().get());
                        }
                    });
                }
            });
            peerMediationResultRejectedPin = trade.getPeer().mediationResultRejectedObservable().addObserver(rejected ->
                    UIThread.run(() -> {
                        if (!isSelectedTrade(trade, selectionVersion)) {
                            return;
                        }
                        model.getPeerMediationResultRejected().set(rejected);
                        updateDisputePresentation();
                    }));

            errorMessagePin = trade.errorMessageObservable().addObserver(errorMessage -> {
                        if (errorMessage != null) {
                            String key = "errorMessage_" + trade.getId();
                            if (dontShowAgainService.showAgain(key)) {
                                UIThread.run(() -> {
                                    if (trade.getTradeProtocolFailure() == null || trade.getTradeProtocolFailure().isUnexpected()) {
                                        String errorStackTrace = trade.getErrorStackTrace() != null ? StringUtils.truncate(trade.getErrorStackTrace(), 2000) : "";
                                        new Popup().error(Res.get("muSig.trade.pending.failed.errorPopup.message",
                                                        errorMessage,
                                                        errorStackTrace))
                                                .dontShowAgainId(key)
                                                .show();
                                    } else {
                                        showFailurePopup(Res.get("muSig.trade.pending.failure.popup.headline"),
                                                findFailureText(trade.getTradeProtocolFailure(), false), errorMessage,
                                                key);
                                    }
                                });
                            }
                        }
                    }
            );
            peersErrorMessagePin = trade.peersErrorMessageObservable().addObserver(peersErrorMessage -> {
                        if (peersErrorMessage != null) {
                            String key = "peersErrorMessage_" + trade.getId();
                            if (dontShowAgainService.showAgain(key)) {
                                UIThread.run(() -> {
                                    if (trade.getPeersTradeProtocolFailure() == null || trade.getPeersTradeProtocolFailure().isUnexpected()) {
                                        String errorStackTrace = trade.getPeersErrorStackTrace() != null ? StringUtils.truncate(trade.getPeersErrorStackTrace(), 2000) : "";
                                        new Popup().error(Res.get("muSig.trade.pending.failedAtPeer.errorPopup.message",
                                                        peersErrorMessage,
                                                        errorStackTrace))
                                                .dontShowAgainId(key)
                                                .show();
                                    } else {
                                        // The peer's report is unverified and can reach a trade past the commit point,
                                        // so the hint to request mediation stays, also for a failure with its own text
                                        new Popup().headline(Res.get("muSig.trade.pending.failure.popup.headline.atPeer"))
                                                .failure(Res.get("muSig.trade.pending.failure.popup.message.header"),
                                                        findFailureText(trade.getPeersTradeProtocolFailure(), true).orElse(peersErrorMessage),
                                                        Res.get("muSig.trade.pending.failure.popup.message.footer"))
                                                .dontShowAgainId(key)
                                                .show();
                                    }
                                });
                            }
                        }
                    }
            );

            messageDeliveryStatusByMessageIdPin = networkService.getMessageDeliveryStatusByMessageId().addObserver(new HashMapObserver<>() {
                @Override
                public void put(String messageId, Observable<MessageDeliveryStatus> value) {
                    handleNewMessageDeliveryStatus(messageId, value);
                }
            });
        });
    }

    @Override
    public void onDeactivate() {
        model.getClosureReadPending().unbind();
        // The set of closure reads outlives this screen, so its listener goes with the screen, not with a GC
        Optional.ofNullable(closureReadPending).ifPresent(BooleanBinding::dispose);
        closureReadPending = null;
        if (walletSyncingPin != null) {
            walletSyncingPin.unbind();
            walletSyncingPin = null;
        }
        channelPin.unsubscribe();
        removeChannelRelatedBindings();
        if (requestMediationDeliveryStatusPin != null) {
            requestMediationDeliveryStatusPin.unbind();
            requestMediationDeliveryStatusPin = null;
        }
        model.resetAll();
    }

    void onShowTradeDetails() {
        MuSigOpenTradeChannel channel = model.getChannel().get();
        Optional<MuSigTrade> optionalMuSigTrade = tradeService.findOpenTrade(channel.getTradeId());
        if (optionalMuSigTrade.isEmpty()) {
            model.resetAll();
            return;
        }

        MuSigTrade trade = optionalMuSigTrade.get();
        Navigation.navigateTo(NavigationTarget.MU_SIG_TRADE_DETAILS,
                new MuSigTradeDetailsController.InitData(trade, channel));
    }

    // The trade and the channel are taken at the click: the user can select another trade during the read
    void onCloseTrade() {
        MuSigTrade trade = model.getTrade().get();
        MuSigOpenTradeChannel channel = model.getChannel().get();
        MuSigPendingTTradesUtils.readClosureAndConfirmClose(trade, tradeService, model.getTradeIdsOfClosureReads(),
                () -> doCloseTrade(trade, channel));
    }

    private void doCloseTrade(MuSigTrade trade, MuSigOpenTradeChannel channel) {
        muSigService.closeTrade(trade, channel);
        goToTradeHistory();
    }

    private void goToTradeHistory() {
        Navigation.navigateTo(NavigationTarget.MU_SIG_HISTORY);
    }

    void onExportTrade() {
        MuSigPendingTTradesUtils.exportTrade(model.getTrade().get(), getView().getRoot().getScene());
    }

    void onRequestMediation() {
        MuSigPendingTTradesUtils.requestMediation(model.getTrade().get(), tradeService);
    }

    public void onResendMediationRequest() {
        MuSigTrade trade = model.getTrade().get();
        if (trade != null && model.getTryRequestMediationAgainAvailable().get()) {
            String mediationRequestId = MuSigMediationRequest.createMessageId(trade.getId());
            resendMessageService.ifPresent(service -> service.manuallyResendMessage(mediationRequestId));
        }
    }

    // The signature cannot be taken back, so the user confirms it with the amounts and the fee rate it signs. The trade
    // never replaces a stored mediation result, so the step signs the result which the popup shows
    public void onAcceptMediationResult() {
        MuSigTrade trade = model.getTrade().get();
        MuSigMediationResult result = model.getMediationResult().get();
        if (trade != null && result != null && !model.getIsTradeCompleted().get() &&
                model.getMediationResultAcceptanceAvailable().get()) {
            long preparedTxFeeRate;
            try {
                preparedTxFeeRate = trade.getFeeRates().preparedTxFeeRate();
            } catch (IllegalStateException e) {
                // Damaged stored rates: the user is not asked to sign at a rate which the screen cannot show
                new Popup().warning(Res.get("muSig.mediation.result.accept.feeRateUnavailable")).show();
                return;
            }
            new Popup().headline(Res.get("muSig.mediation.result.accept.confirm.headline"))
                    .information(acceptConfirmationText(trade.isBuyer(), result, preparedTxFeeRate))
                    .actionButtonText(Res.get("muSig.mediation.result.accept.confirm.sign"))
                    .onAction(() -> TradeExceptionHandler.run(() -> tradeService.acceptMediationResult(trade)))
                    .closeButtonText(Res.get("action.cancel"))
                    .show();
        }
    }

    @VisibleForTesting
    static String acceptConfirmationText(boolean isBuyer,
                                         MuSigMediationResult result,
                                         long preparedTxFeeRate) {
        String myAmount = formatPayout(isBuyer ? result.getProposedBuyerPayoutAmount()
                : result.getProposedSellerPayoutAmount());
        String peerAmount = formatPayout(isBuyer ? result.getProposedSellerPayoutAmount()
                : result.getProposedBuyerPayoutAmount());
        // The daemon takes the rate in sat/kwu. 1 vB is 4 wu, so sat/vB = sat/kwu * 4 / 1000
        String feeRate = BigDecimal.valueOf(preparedTxFeeRate * 4, 3).stripTrailingZeros().toPlainString()
                + " sat/vB";
        return Res.get("muSig.mediation.result.accept.confirm.msg", myAmount, peerAmount, feeRate);
    }

    private static String formatPayout(Optional<Long> amount) {
        return amount.map(sats -> AmountFormatter.formatBaseAmountWithCode(Coin.asBtcFromValue(sats)))
                .orElse(Res.get("data.na"));
    }

    // The decision of a kept signing step of the acceptance, also of one from before a restart
    private static Optional<MuSigStepDecision> findKeptAcceptanceDecision(Optional<MuSigDaemonProblem> problem) {
        return problem.filter(kept -> kept.getStep().equals(MediationResultAcceptedEvent.class.getSimpleName()))
                .map(MuSigDaemonProblem::getDecision);
    }

    // What the user learns after Accept and before the signature: it is being signed (also while the step waits for its
    // retry or its reconciliation), the wallet cannot sign now (a kept step with the alert, which runs again only at the
    // next start or with a new daemon), or why nothing was signed. An alert while musigd may still hold a signature of
    // an earlier call holds the rejection back until its reconciliation ends the doubt (step-failures.md rules 11b and
    // 11c)
    @VisibleForTesting
    static Optional<String> customPayoutAcceptanceText(MuSigCustomPayoutAcceptance acceptance,
                                                       Optional<MuSigStepDecision> keptDecision,
                                                       boolean alertInDoubt) {
        if (keptDecision.filter(decision -> decision == MuSigStepDecision.ALERT).isPresent()) {
            return Optional.of(Res.get(alertInDoubt
                    ? "muSig.trade.pending.customPayout.acceptance.alertInDoubt"
                    : "muSig.trade.pending.customPayout.acceptance.alert"));
        }
        if (keptDecision.isPresent() || acceptance == MuSigCustomPayoutAcceptance.SIGNING) {
            return Optional.of(Res.get("muSig.trade.pending.customPayout.acceptance.signing"));
        }
        return switch (acceptance) {
            case REFUSED -> Optional.of(Res.get("muSig.trade.pending.customPayout.acceptance.refused"));
            case REFUSED_FEE_TOO_LOW ->
                    Optional.of(Res.get("muSig.trade.pending.customPayout.acceptance.refusedFeeTooLow"));
            case NONE, SIGNING -> Optional.empty();
        };
    }

    // warning-path.md rule 25: the user learns what follows and what it costs before the step, which cannot be taken
    // back. The trade service checks the rule of the screen again (rule 21)
    void onPublishOwnWarningTx() {
        MuSigTrade trade = model.getTrade().get();
        Optional<BitcoinNetwork> network = tradeService.findDaemonNetwork();
        if (trade == null || network.isEmpty() || !model.getOwnWarningTxActionEnabled().get()) {
            return;
        }
        new Popup().headline(Res.get("muSig.trade.pending.ownWarningTx.confirm.headline"))
                .warning(ownWarningTxConfirmationText(MuSigTimelocks.of(network.get()),
                        hasMediationPayout(trade.getTradeState(), model.getDisputeState().get()),
                        tradeBan()))
                .actionButtonText(Res.get("muSig.trade.pending.ownWarningTx.confirm.publish"))
                .onAction(() -> TradeExceptionHandler.run(() -> tradeService.publishOwnWarningTx(trade)))
                .closeButtonText(Res.get("action.cancel"))
                .show();
    }

    // Called on the thread which changed the trade. The box is computed on the UI thread, so that the update which
    // runs last shows the latest state, also when two threads changed the trade at once
    private void updateOwnWarningTx(MuSigTrade trade, long selectionVersion) {
        UIThread.run(() -> {
            if (isSelectedTrade(trade, selectionVersion)) {
                MuSigOwnWarningTxEligibility.Eligibility eligibility =
                        MuSigOwnWarningTxEligibility.check(trade, tradeService.findDaemonNetwork());
                Optional<OwnWarningTxBox> box = ownWarningTxBox(trade.getTradeState(), trade.isBuyer(), eligibility,
                        trade.ownWarningTxOutcomeObservable().get(), tradeBan());
                model.getShowOwnWarningTx().set(box.isPresent());
                model.getOwnWarningTxText().set(box.map(OwnWarningTxBox::text).orElse(null));
                model.getOwnWarningTxActionEnabled().set(box.filter(OwnWarningTxBox::actionEnabled).isPresent());
            }
        });
    }

    /**
     * @param text          What the trader can do now, or what became of the request
     * @param actionEnabled Whether the button asks to publish the own Warning Tx
     */
    @VisibleForTesting
    record OwnWarningTxBox(String text, boolean actionEnabled) {
    }

    /**
     * A ban which changes the advice before the own Warning Tx (trade-restrictions.md rule 1c). Under either ban no
     * message passes between the two nodes, so the user cannot see whether the peer still answers. A banned profile
     * cannot request mediation either; under a ban of the peer mediation works, the trade chat does not.
     */
    @VisibleForTesting
    enum TradeBan {
        NONE(""),
        OWN_PROFILE(".myProfileBanned"),
        PEER(".peerBanned");

        private final String keySuffix;

        TradeBan(String keySuffix) {
            this.keySuffix = keySuffix;
        }
    }

    // The own ban outranks a ban of the peer, as the own profile can neither chat nor request mediation
    private TradeBan tradeBan() {
        if (model.getMyProfileBanned().get()) {
            return TradeBan.OWN_PROFILE;
        }
        return model.getPeerBanned().get() ? TradeBan.PEER : TradeBan.NONE;
    }

    // The reasons of a refusal of musigd which the screen explains with a next step of their own
    private static final Set<MusigdReason> OWN_WARNING_TX_REFUSALS_WITH_OWN_TEXT = EnumSet.of(
            MusigdReason.TX_NOT_YET_VALID,
            MusigdReason.INPUTS_SPENT,
            MusigdReason.INSUFFICIENT_FUNDS,
            MusigdReason.FEES_TOO_HIGH,
            MusigdReason.CHAIN_BACKEND_UNAVAILABLE,
            MusigdReason.TRADE_DEGRADED);

    // warning-path.md rule 20: shown in the states from which musigd moves to the own Warning state, also before the
    // warning lock ends, so that the trader knows the block. A request in this run tells its outcome instead, until a
    // block lifts a refusal which only a block could lift (rule 26). Under a ban, the texts before the request name only
    // the advice which still works (trade-restrictions.md rule 1c)
    @VisibleForTesting
    static Optional<OwnWarningTxBox> ownWarningTxBox(@Nullable MuSigTradeState state,
                                                     boolean isBuyer,
                                                     MuSigOwnWarningTxEligibility.Eligibility eligibility,
                                                     MuSigOwnWarningTxOutcome requestOutcome,
                                                     TradeBan ban) {
        if (state == null || !MuSigOwnWarningTxEligibility.isPossibleInState(state, isBuyer)) {
            return Optional.empty();
        }
        MuSigOwnWarningTxOutcome outcome = requestOutcome.isRefusalPastAt(eligibility.tip())
                ? MuSigOwnWarningTxOutcome.NONE
                : requestOutcome;
        boolean actionEnabled = eligibility.isEligible() && outcome.status() != MuSigOwnWarningTxOutcome.Status.PUBLISHING;
        String text = switch (outcome.status()) {
            case PUBLISHING -> Res.get("muSig.trade.pending.ownWarningTx.publishing");
            case MAYBE_POSTED -> Res.get("muSig.trade.pending.ownWarningTx.maybePosted");
            case REFUSED -> outcome.reason()
                    .filter(OWN_WARNING_TX_REFUSALS_WITH_OWN_TEXT::contains)
                    .map(reason -> Res.get("muSig.trade.pending.ownWarningTx.refused." + reason.name()))
                    .orElseGet(() -> Res.get("muSig.trade.pending.ownWarningTx.refused"));
            case NONE, POSTED -> eligibilityText(eligibility, ban);
        };
        return Optional.of(new OwnWarningTxBox(text, actionEnabled));
    }

    private static String eligibilityText(MuSigOwnWarningTxEligibility.Eligibility eligibility, TradeBan ban) {
        if (eligibility.isEligible()) {
            return Res.get("muSig.trade.pending.ownWarningTx.available" + ban.keySuffix);
        }
        return switch (eligibility.blocker().orElseThrow()) {
            case WARNING_LOCK_NOT_ENDED -> {
                int blocksLeft = eligibility.findBlocksLeft().orElseThrow();
                yield Res.get("muSig.trade.pending.ownWarningTx.lockNotEnded" + ban.keySuffix,
                        String.valueOf(eligibility.firstTip().orElseThrow()), String.valueOf(blocksLeft),
                        MuSigFormUtils.approximateTimeForBlocks(blocksLeft));
            }
            case DEPOSIT_NOT_CONFIRMED -> Res.get("muSig.trade.pending.ownWarningTx.depositNotKnown" + ban.keySuffix);
            case NETWORK_UNKNOWN -> Res.get("muSig.trade.pending.ownWarningTx.networkUnknown" + ban.keySuffix);
            case DAEMON_STATUS, NOT_IN_THIS_STATE -> Res.get("muSig.trade.pending.ownWarningTx.daemonStatus");
        };
    }

    private static final Set<MuSigDisputeState> MEDIATION_STATES = EnumSet.of(MuSigDisputeState.MEDIATION_REQUESTED,
            MuSigDisputeState.MEDIATION_OPEN, MuSigDisputeState.MEDIATION_CLOSED, MuSigDisputeState.MEDIATION_RE_OPENED);

    // A mediation which runs, or a payout of the mediator which the trader signed: the Warning Tx spends the same
    // escrow as that payout
    @VisibleForTesting
    static boolean hasMediationPayout(@Nullable MuSigTradeState state, @Nullable MuSigDisputeState disputeState) {
        return state == MuSigTradeState.CUSTOM_PAYOUT_SIGNED
                || (disputeState != null && MEDIATION_STATES.contains(disputeState));
    }

    @VisibleForTesting
    static String ownWarningTxConfirmationText(MuSigTimelocks timelocks,
                                               boolean hasMediationPayout,
                                               TradeBan ban) {
        String intro = Res.get("muSig.trade.pending.ownWarningTx.confirm.intro" + ban.keySuffix);
        String details = Res.get("muSig.trade.pending.ownWarningTx.confirm.details",
                String.valueOf(timelocks.claim()), MuSigFormUtils.approximateTimeForBlocks(timelocks.claim()));
        String text = intro + "\n\n" + details;
        return hasMediationPayout
                ? text + "\n\n" + Res.get("muSig.trade.pending.ownWarningTx.confirm.mediation")
                : text;
    }

    public void onRejectMediationResult() {
        MuSigTrade trade = model.getTrade().get();
        if (trade != null && !model.getIsTradeCompleted().get() &&
                model.getDisputeState().get() == MuSigDisputeState.MEDIATION_CLOSED) {
            MuSigPendingTTradesUtils.rejectMediationResultAndRequestArbitration(trade, tradeService);
        }
    }

    public boolean canManuallyResendMessage(String messageId) {
        return resendMessageService.map(service -> service.canManuallyResendMessage(messageId)).orElse(false);
    }

    private void handleNewMessageDeliveryStatus(String messageId, Observable<MessageDeliveryStatus> observableStatus) {
        MuSigTrade trade = model.getTrade().get();
        if (trade == null) {
            return;
        }
        String mediationRequestId = MuSigMediationRequest.createMessageId(trade.getId());
        String arbitrationRequestId = MuSigArbitrationRequest.createMessageId(trade.getId());
        if (!mediationRequestId.equals(messageId) && !arbitrationRequestId.equals(messageId)) {
            return;
        }
        if (mediationRequestId.equals(messageId)) {
            if (requestMediationDeliveryStatusPin != null) {
                requestMediationDeliveryStatusPin.unbind();
            }
            requestMediationDeliveryStatusPin = observableStatus.addObserver(status -> UIThread.run(() -> {
                model.getRequestMediationDeliveryStatus().set(status);

                if (status == MessageDeliveryStatus.FAILED) {
                    model.getShouldShowTryRequestMediationAgain().set(resendMessageService
                            .map(service -> service.canManuallyResendMessage(messageId))
                            .orElse(false));
                } else {
                    model.getShouldShowTryRequestMediationAgain().set(false);
                }
                updateMediationBannerText();
            }));
        } else {
            if (requestArbitrationDeliveryStatusPin != null) {
                requestArbitrationDeliveryStatusPin.unbind();
            }
            requestArbitrationDeliveryStatusPin = observableStatus.addObserver(status -> UIThread.run(() -> {
                model.getRequestArbitrationDeliveryStatus().set(status);
                updateArbitrationBannerText();
            }));
        }
    }

    private void updateDisputePresentation() {
        updateMediationResultControls(model);
        updateMediationBannerText();
        updateArbitrationBannerText();
    }

    static void updateMediationResultControls(MuSigTradeStateModel model) {
        boolean canDecide = model.getDisputeState().get() == MuSigDisputeState.MEDIATION_CLOSED &&
                hasPayoutResult(model.getMediationResult().get()) && !model.getMyMediationResultDecisionMade().get();
        model.getShowMediationResultDecisionButtons().set(model.getTrade().get() != null && canDecide);

        // Presentation only: accepting the result still requires the service's full signing validation.
        MuSigTradeState state = model.getTradeState().get();
        boolean signingState = state == MuSigTradeState.DEPOSIT_TX_CONFIRMED ||
                state == MuSigTradeState.BUYER_INITIATED_PAYMENT ||
                state == MuSigTradeState.SELLER_RECEIVED_INITIATED_PAYMENT_MESSAGE;
        // One acceptance at a time: Accept stays off while one is signed or kept for its retry
        boolean acceptancePending = model.getCustomPayoutAcceptanceKept().get() ||
                model.getCustomPayoutAcceptance().get() == MuSigCustomPayoutAcceptance.SIGNING;
        model.getMediationResultAcceptanceAvailable().set(signingState && canDecide &&
                !model.getPeerMediationResultRejected().get() && !acceptancePending);
    }

    private static boolean hasPayoutResult(@Nullable MuSigMediationResult result) {
        return result != null && result.getMediationPayoutDistributionType() != MediationPayoutDistributionType.NO_PAYOUT;
    }

    private void updateMediationBannerText() {
        MuSigTrade trade = model.getTrade().get();
        if (trade != null) {
            Optional<String> customPayoutText = customPayoutBannerText(trade.getTradeState(),
                    Optional.ofNullable(trade.daemonTradeStatusObservable().get()),
                    trade.getMyself().getCustomPayoutData()
                            .flatMap(MuSigCustomPayoutPartyData::getMyCustomPayoutPsbt)
                            .map(CustomPayoutPsbt::getTxId),
                    trade.getPeer().getCustomPayoutData()
                            .flatMap(MuSigCustomPayoutPartyData::getPeersCustomPayoutPsbt)
                            .map(PeerCustomPayoutPsbt::getTxId));
            if (customPayoutText.isPresent()) {
                model.getMediationBannerText().set(customPayoutText.get());
                return;
            }
            MuSigDisputeState disputeState = model.getDisputeState().get();
            MuSigMediationResult result = model.getMediationResult().get();
            if (disputeState == MuSigDisputeState.MEDIATION_CLOSED) {
                String details = result != null ? getMediationResultDetailsText(trade, result) : Res.get("data.na");
                model.getMediationBannerText().set(customPayoutAcceptanceText(model.getCustomPayoutAcceptance().get(),
                        Optional.ofNullable(model.getKeptCustomPayoutAcceptanceDecision().get()),
                        MuSigCustomPayoutEligibility.isAcceptanceAlertInDoubt(trade))
                        .map(acceptance -> Res.get("muSig.trade.pending.inMediation.closed.withAcceptance", details,
                                acceptance))
                        .orElseGet(() -> Res.get("muSig.trade.pending.inMediation.closed", details)));
                return;
            } else if (disputeState == MuSigDisputeState.MEDIATION_RE_OPENED) {
                String details = result != null ? getMediationResultDetailsText(trade, result) : Res.get("data.na");
                model.getMediationBannerText().set(Res.get("muSig.trade.pending.inMediation.reOpened", details));
                return;
            } else if (disputeState == MuSigDisputeState.MEDIATION_OPEN) {
                model.getMediationBannerText().set(Res.get("muSig.trade.pending.inMediation.info"));
                return;
            } else if (disputeState != MuSigDisputeState.MEDIATION_REQUESTED) {
                model.getMediationBannerText().set(Res.get("muSig.trade.pending.inMediation.info"));
                return;
            }
        }

        // In MEDIATION_REQUESTED we reflect transport status of the request message.
        // If the peer had sent the request we do not get any requestMediationDeliveryStatus; status is null.
        MessageDeliveryStatus status = model.getRequestMediationDeliveryStatus().get();
        if (status == null || status == MessageDeliveryStatus.ACK_RECEIVED || status == MessageDeliveryStatus.MAILBOX_MSG_RECEIVED) {
            model.getMediationBannerText().set(Res.get("muSig.trade.pending.inMediation.requested"));
        } else {
            String deliveryStatus = getMessageDeliveryStatusDisplayString(status);
            if (status == MessageDeliveryStatus.FAILED) {
                String resendRequest = model.getTryRequestMediationAgainAvailable().get()
                        ? " " + Res.get("muSig.trade.requestMediation.resendRequest")
                        : "";
                model.getMediationBannerText().set(deliveryStatus + resendRequest);
            } else {
                model.getMediationBannerText().set(Res.get("muSig.trade.pending.inMediation.requestSent", deliveryStatus));
            }
        }
    }

    // The state of the custom payout which this trader signed (bisq-musig ADR-0006), from the daemon's send state, or
    // how the trade ended when the payout lost a conflict. The trade's own txid stands in for a status which did not
    // arrive yet. The daemon reads an unknown send state as QUEUED, which never claims a published payout. A peer's
    // PSBT of another transaction cannot complete this trader's payout: the trade sends and finalizes nothing, and the
    // user needs to tell the mediator.
    @VisibleForTesting
    static Optional<String> customPayoutBannerText(@Nullable MuSigTradeState state,
                                                   Optional<MuSigDaemonTradeStatus> daemonStatus,
                                                   Optional<String> myCustomPayoutTxId,
                                                   Optional<String> peersCustomPayoutTxId) {
        if (daemonStatus.filter(MuSigDaemonTradeStatus::isConflictingSwap).isPresent()) {
            return Optional.of(Res.get("muSig.trade.pending.customPayout.conflictingSwap"));
        }
        if (daemonStatus.filter(MuSigDaemonTradeStatus::isConflictingCustomPayout).isPresent()) {
            return Optional.of(Res.get("muSig.trade.pending.customPayout.conflictingCustomPayout"));
        }
        if (state != MuSigTradeState.CUSTOM_PAYOUT_SIGNED && state != MuSigTradeState.CUSTOM_PAYOUT_CLOSED_TRADE) {
            return Optional.empty();
        }
        Optional<MuSigDaemonTradeStatus.CustomPayout> customPayout = daemonStatus
                .flatMap(MuSigDaemonTradeStatus::customPayout);
        String txId = customPayout.map(MuSigDaemonTradeStatus.CustomPayout::txId)
                .or(() -> myCustomPayoutTxId)
                .orElse(Res.get("data.na"));
        if (state == MuSigTradeState.CUSTOM_PAYOUT_CLOSED_TRADE) {
            return Optional.of(Res.get("muSig.trade.pending.customPayout.closed", txId));
        }
        boolean finalized = customPayout.filter(payout -> payout.sendState() != MuSigDaemonTradeStatus.SendState.SIGNED)
                .isPresent();
        if (!finalized && myCustomPayoutTxId.isPresent() && peersCustomPayoutTxId.isPresent()
                && !myCustomPayoutTxId.equals(peersCustomPayoutTxId)) {
            return Optional.of(Res.get("muSig.trade.pending.customPayout.mismatch", myCustomPayoutTxId.get(),
                    peersCustomPayoutTxId.get()));
        }
        String key = customPayout.map(payout -> switch (payout.sendState()) {
            case SIGNED -> "muSig.trade.pending.customPayout.signed";
            case QUEUED -> "muSig.trade.pending.customPayout.queued";
            case SENT -> "muSig.trade.pending.customPayout.sent";
            case REFUSED -> "muSig.trade.pending.customPayout.refused";
            case BEATEN -> "muSig.trade.pending.customPayout.beaten";
        }).orElse("muSig.trade.pending.customPayout.signed");
        return Optional.of(Res.get(key, txId));
    }

    private void updateArbitrationBannerText() {
        MuSigTrade trade = model.getTrade().get();
        if (trade == null) {
            model.getArbitrationBannerText().set("");
            return;
        }

        MuSigDisputeState disputeState = model.getDisputeState().get();
        if (disputeState == MuSigDisputeState.ARBITRATION_OPEN) {
            model.getArbitrationBannerText().set(Res.get("muSig.trade.pending.inArbitration.open"));
            return;
        } else if (disputeState == MuSigDisputeState.ARBITRATION_CLOSED) {
            model.getArbitrationBannerText().set(Res.get("muSig.trade.pending.inArbitration.closed"));
            return;
        } else if (disputeState != MuSigDisputeState.ARBITRATION_REQUESTED) {
            model.getArbitrationBannerText().set("");
            return;
        }

        MessageDeliveryStatus status = model.getRequestArbitrationDeliveryStatus().get();
        if (status == null || status == MessageDeliveryStatus.ACK_RECEIVED || status == MessageDeliveryStatus.MAILBOX_MSG_RECEIVED) {
            model.getArbitrationBannerText().set(Res.get("muSig.trade.pending.inArbitration.requested"));
        } else {
            String deliveryStatus = getMessageDeliveryStatusDisplayString(status);
            model.getArbitrationBannerText().set(Res.get("muSig.trade.pending.inArbitration.requestSent", deliveryStatus));
        }
    }

    private static String getMessageDeliveryStatusDisplayString(MessageDeliveryStatus status) {
        return switch (status) {
            case CONNECTING -> Res.get("muSig.trade.requestMediation.deliveryState.CONNECTING");
            case SENT -> Res.get("muSig.trade.requestMediation.deliveryState.SENT");
            case ACK_RECEIVED -> Res.get("muSig.trade.requestMediation.deliveryState.ACK_RECEIVED");
            case TRY_ADD_TO_MAILBOX -> Res.get("muSig.trade.requestMediation.deliveryState.TRY_ADD_TO_MAILBOX");
            case ADDED_TO_MAILBOX -> Res.get("muSig.trade.requestMediation.deliveryState.ADDED_TO_MAILBOX");
            case MAILBOX_MSG_RECEIVED -> Res.get("muSig.trade.requestMediation.deliveryState.MAILBOX_MSG_RECEIVED");
            case FAILED -> Res.get("muSig.trade.requestMediation.deliveryState.FAILED");
        };
    }

    private static String getMediationResultDetailsText(MuSigTrade trade, MuSigMediationResult result) {
        if (result.getProposedBuyerPayoutAmount().isEmpty() || result.getProposedSellerPayoutAmount().isEmpty()) {
            if (result.getMediationPayoutDistributionType() == MediationPayoutDistributionType.NO_PAYOUT) {
                return Res.get("muSig.trade.pending.inMediation.resultDetails.noPayout");
            }
            return Res.get("muSig.trade.pending.inMediation.resultDetails", Res.get("data.na"), Res.get("data.na"));
        }

        String myPayoutAmount = trade.isBuyer()
                ? AmountFormatter.formatBaseAmountWithCode(Coin.asBtcFromValue(result.getProposedBuyerPayoutAmount().orElseThrow()))
                : AmountFormatter.formatBaseAmountWithCode(Coin.asBtcFromValue(result.getProposedSellerPayoutAmount().orElseThrow()));
        String peerPayoutAmount = trade.isBuyer()
                ? AmountFormatter.formatBaseAmountWithCode(Coin.asBtcFromValue(result.getProposedSellerPayoutAmount().orElseThrow()))
                : AmountFormatter.formatBaseAmountWithCode(Coin.asBtcFromValue(result.getProposedBuyerPayoutAmount().orElseThrow()));
        return Res.get("muSig.trade.pending.inMediation.resultDetails", myPayoutAmount, peerPayoutAmount);
    }

    // The DepositTx is on the network: the screen shows its txid, confirmations and deadline. The taker's published
    // DepositTx counts, as the taker no longer waits for the maker's account data (deposit-confirmation.md rules 8
    // and 13)
    private static final Set<MuSigTradeState> DEPOSIT_WAIT_STATES = EnumSet.of(
            MuSigTradeState.TAKER_SIGNED_AND_PUBLISHED_DEPOSIT_TX,
            MuSigTradeState.MAKER_RECEIVED_ACCOUNT_PAYLOAD_AND_DEPOSIT_TX,
            MuSigTradeState.TAKER_RECEIVED_ACCOUNT_PAYLOAD);

    @VisibleForTesting
    static boolean isDepositWait(MuSigTradeState state) {
        return DEPOSIT_WAIT_STATES.contains(state);
    }

    /**
     * Whether a setup state shows the deposit wait: from the publish of the DepositTx on, and once the chain watch of
     * this run reports the DepositTx confirmed. A maker whose signing step has not completed keeps its confirmation
     * queued in its setup state (deposit-confirmation.md rule 8), where the setup screen would tell that the deposit is
     * still being created although the escrow is locked. A confirmed snapshot with a conflicted deposit input also
     * shows the deposit wait, which keeps its waiting texts then, as the DepositTx was seen in a block.
     */
    @VisibleForTesting
    static boolean showsDepositWait(MuSigTradeState state, @Nullable MuSigDepositTxStatus depositTxStatus) {
        return isDepositWait(state) || (depositTxStatus != null && depositTxStatus.isConfirmed());
    }

    // The screen of the shown step of a setup state; NONE for a step of another phase
    private enum SetupScreen {
        NONE,
        SETUP,
        DEPOSIT_WAIT;

        static SetupScreen of(MuSigTradeState state, @Nullable MuSigDepositTxStatus depositTxStatus) {
            return showsDepositWait(state, depositTxStatus) ? DEPOSIT_WAIT : SETUP;
        }
    }

    /**
     * The line for messages of the peer which a restriction or a ban of the peer holds in the event queue of a
     * committed trade (trade-restrictions.md rule 1c). The trade service decides by the rule which holds the message.
     * A held payment report of the buyer is named, as the step of the seller still waits for the payment.
     */
    @VisibleForTesting
    static String heldPeerMessageText(MuSigHeldPeerMessages held) {
        boolean paymentReport = held.holdsPaymentReport();
        return Res.get(switch (held.cause()) {
            case RESTRICTION -> paymentReport
                    ? "muSig.trade.pending.heldPeerMessage.restriction.paymentReport"
                    : "muSig.trade.pending.heldPeerMessage.restriction";
            case BAN -> paymentReport
                    ? "muSig.trade.pending.heldPeerMessage.ban.paymentReport"
                    : "muSig.trade.pending.heldPeerMessage.ban";
        });
    }

    // The payment and mediation advice of the ban lines. On the Warning path the trade sends no more trade message, so
    // a held message of a banned peer is only named there
    private static String heldPeerMessageText(MuSigHeldPeerMessages held, @Nullable MuSigTradeState state) {
        return held.cause() == MuSigHeldPeerMessageCause.BAN && !runsTheNormalWay(state)
                ? Res.get("muSig.trade.pending.heldPeerMessage.ban.warningPath")
                : heldPeerMessageText(held);
    }

    // A banned peer sends no message, so none is held, and the own node sends none to it (TradeMessageSender). The
    // advice of the line applies while the trade runs the normal way. Before the contract signature of the peer
    // arrived, MuSigTradeDisputeService sends no mediation request, so that form does not advise one
    private static Optional<String> peerBannedText(MuSigTrade trade, boolean peerBanned) {
        MuSigTradeState state = trade.getTradeState();
        if (!peerBanned || !runsTheNormalWay(state)) {
            return Optional.empty();
        }
        return Optional.of(Res.get(state.hasPeersContractSignature()
                ? "muSig.trade.pending.peerBanned"
                : "muSig.trade.pending.peerBanned.setup"));
    }

    // A trade which ended, or which is on the Warning path, sends no more trade message
    private static boolean runsTheNormalWay(@Nullable MuSigTradeState state) {
        return state != null && !state.isFinalState() && !state.isWarningState();
    }

    @VisibleForTesting
    boolean isCauseCheckRunning() {
        return causeCheckScheduler != null;
    }

    // On the UI thread. A hold changes no state, and neither the event queue nor the ban check of a profile has an
    // observable, so the selected trade is read again periodically (trade-restrictions.md rule 1c)
    @VisibleForTesting
    void updateCauseLines() {
        MuSigTrade trade = model.getTrade().get();
        updateBans(trade);
        updateHeldPeerMessageLine(trade);
    }

    // A ban of the own profile disables the mediation request, which the node refuses. Either ban changes the text of
    // the own Warning Tx and the offer to send a failed mediation request again
    private void updateBans(@Nullable MuSigTrade trade) {
        boolean myProfileBanned = trade != null && tradeService.isMyProfileBanned(trade);
        boolean peerBanned = trade != null && tradeService.isSenderBanned(trade.getPeer().getNetworkId());
        boolean banChanged = model.getMyProfileBanned().get() != myProfileBanned
                || model.getPeerBanned().get() != peerBanned;
        model.getMyProfileBanned().set(myProfileBanned);
        model.getPeerBanned().set(peerBanned);
        muSigTradePhaseBox.setMyProfileBanned(myProfileBanned);
        muSigTradePhaseBox.setPeerBanned(peerBanned);
        if (banChanged && trade != null) {
            updateOwnWarningTx(trade, tradeSelectionVersion);
            updateMediationBannerText();
        }
    }

    // Without a held message, a ban of the peer gets its own text in the same line. The own ban line replaces it, as a
    // banned profile cannot follow its advice
    private void updateHeldPeerMessageLine(@Nullable MuSigTrade trade) {
        Optional<String> text = trade == null || model.getMyProfileBanned().get()
                ? Optional.empty()
                : tradeService.findHeldPeerMessages(trade)
                .map(held -> heldPeerMessageText(held, trade.getTradeState()))
                .or(() -> peerBannedText(trade, model.getPeerBanned().get()));
        model.getShowHeldPeerMessage().set(text.isPresent());
        model.getHeldPeerMessageText().set(text.orElse(null));
    }

    /**
     * Whether the step of the state reads the peer's account data when it is built: the buyer's payment step, the
     * seller's wait for the payment and the seller's receipt step (deposit-confirmation.md rule 9).
     */
    @VisibleForTesting
    static boolean readsPeersAccountData(MuSigTradeState state, boolean isBuyer) {
        return state == MuSigTradeState.DEPOSIT_TX_CONFIRMED
                || (!isBuyer && state == MuSigTradeState.SELLER_RECEIVED_INITIATED_PAYMENT_MESSAGE);
    }

    private void handleStateChange(@Nullable MuSigTradeState state) {
        if (state == null) {
            stepBuiltWithoutPeersAccountData = false;
            model.getStateInfoVBox().set(null);
            return;
        }

        MuSigTrade trade = checkNotNull(model.getTrade().get());
        MuSigOpenTradeChannel channel = checkNotNull(model.getChannel().get());
        boolean isSeller = trade.isSeller();
        // Read before the step is built, so that data which arrives during the build leads to a new build
        stepBuiltWithoutPeersAccountData = readsPeersAccountData(state, trade.isBuyer())
                && trade.getPeer().getAccountPayload().isEmpty();
        shownSetupScreen = SetupScreen.NONE;

        model.getPhaseAndInfoVisible().set(true);
        model.getError().set(false);
        model.getIsTradeCompleted().set(state.isFinalState());
        switch (state) {
            case INIT -> {
            }

            // Deposit tx setup phase, then the wait for its confirmation
            case TAKER_INITIALIZED_TRADE,
                 MAKER_INITIALIZED_TRADE_AND_CREATED_NONCE_SHARES,
                 TAKER_CREATED_NONCE_SHARES_AND_PARTIAL_SIGNATURES,
                 MAKER_CREATED_PARTIAL_SIGNATURES_AND_SIGNED_DEPOSIT_TX,
                 TAKER_SIGNED_DEPOSIT_TX,
                 TAKER_SIGNED_AND_PUBLISHED_DEPOSIT_TX,
                 MAKER_RECEIVED_ACCOUNT_PAYLOAD_AND_DEPOSIT_TX,
                 TAKER_RECEIVED_ACCOUNT_PAYLOAD -> {
                shownSetupScreen = SetupScreen.of(state, trade.depositTxStatusObservable().get());
                model.getStateInfoVBox().set(shownSetupScreen == SetupScreen.DEPOSIT_WAIT
                        ? new MuSigState1bWaitForDepositTxConfirmation(serviceProvider, trade, channel).getRoot()
                        : new MuSigState1aSetupDepositTx(serviceProvider, trade, channel).getRoot());
            }

            // Deposit tx confirmed, settlement phase starts
            case DEPOSIT_TX_CONFIRMED -> {
                if (isSeller) {
                    model.getStateInfoVBox().set(new MuSigState2SellerWaitForPayment(serviceProvider, trade, channel,
                            model.getKnownCauseShown()).getRoot());
                } else {
                    model.getStateInfoVBox().set(new MuSigState2BuyerSendPayment(serviceProvider, trade, channel).getRoot());
                }
            }

            case BUYER_INITIATED_PAYMENT -> {
                model.getStateInfoVBox().set(new MuSigState3BuyerWaitForSellersPaymentReceiptConfirmation(serviceProvider, trade,
                        channel, model.getKnownCauseShown()).getRoot());
            }
            case SELLER_RECEIVED_INITIATED_PAYMENT_MESSAGE -> {
                model.getStateInfoVBox().set(new MuSigState3aSellerConfirmPaymentReceipt(serviceProvider, trade, channel).getRoot());
            }
            case SELLER_CONFIRMED_PAYMENT_RECEIPT -> {
                model.getStateInfoVBox().set(new MuSigState3bSellerWaitForBuyerToCloseTrade(serviceProvider, trade, channel).getRoot());
            }
            case CUSTOM_PAYOUT_SIGNED -> model.getPhaseAndInfoVisible().set(false);

            // The daemon follows the chain on the Warning path (warning-path.md)
            case OWN_WARNING_TX_POSTED,
                 PEERS_WARNING_TX_SEEN -> {
                model.getStateInfoVBox().set(new MuSigStateWarningPath(serviceProvider, trade, channel).getRoot());
            }

            case BUYER_CLOSED_TRADE,
                 SELLER_CLOSED_TRADE,
                 BUYER_FORCE_CLOSED_TRADE,
                 SELLER_FORCE_CLOSED_TRADE,
                 CUSTOM_PAYOUT_CLOSED_TRADE,
                 OWN_REDIRECT_CLOSED_TRADE,
                 PEERS_REDIRECT_CLOSED_TRADE,
                 OWN_CLAIM_CLOSED_TRADE,
                 PEERS_CLAIM_CLOSED_TRADE,
                 PENALTY_CLOSED_TRADE -> {
                model.getStateInfoVBox().set(new MuSigState4TradeClosed(serviceProvider, trade, channel,
                        model.getTradeIdsOfClosureReads()).getRoot());
            }
            case FAILED -> {
                model.getPhaseAndInfoVisible().set(false);
                model.getError().set(true);
                model.getShowReportToMediatorButton().set(false);
                model.getErrorMessage().set(findFailureText(trade.getTradeProtocolFailure(), false)
                        .orElseGet(() -> Res.get("muSig.trade.pending.failed.errorMessage", trade.getErrorMessage())));
            }
            case FAILED_AT_PEER -> {
                model.getPhaseAndInfoVisible().set(false);
                model.getShowReportToMediatorButton().set(false);
                model.getError().set(true);
                model.getErrorMessage().set(findFailureText(trade.getPeersTradeProtocolFailure(), true)
                        .orElseGet(() -> Res.get("muSig.trade.pending.failedAtPeer.errorMessage",
                                trade.getPeersErrorMessage())));
            }

            default -> log.error("State {} not handled", state.name());
        }
    }

    // Called on the thread which changed the trade
    private void updateTradeAlert(MuSigTrade trade, long selectionVersion) {
        Optional<MuSigTradeAlert> alert = MuSigTradeAlert.find(trade);
        boolean onTheWarningPath = isBehindTheWarningPath(trade);
        UIThread.run(() -> {
            if (isSelectedTrade(trade, selectionVersion)) {
                applyTradeAlert(alert, onTheWarningPath);
            }
        });
    }

    // musigd reports the Warning path, and the trade has not followed it yet (warning-path.md rule 9), decided as the
    // trade service decides it (MuSigDaemonClosure.isFollowing), so that a replaced closure counts as followed. A trade
    // which followed shows the path in its own state, so an alert there has the general text
    @VisibleForTesting
    static boolean isBehindTheWarningPath(MuSigTrade trade) {
        MuSigTradeState state = trade.getTradeState();
        return state != null && Optional.ofNullable(trade.daemonTradeStatusObservable().get())
                .filter(MuSigDaemonTradeStatus::isOnTheWarningPath)
                .filter(status -> !MuSigDaemonClosure.isFollowing(state, trade.findWarningPathClosure(),
                        trade.isBuyer(), status))
                .isPresent();
    }

    private void applyTradeAlert(Optional<MuSigTradeAlert> alert, boolean onTheWarningPath) {
        tradeAlert = alert;
        tradeOnTheWarningPath = onTheWarningPath;
        updateAlertBanner();
    }

    // An own failure with a text of its own is a known situation which the text explains, not an error: the popup shows
    // the text without the error frame and without the hint to request mediation. Other expected failures keep both
    private static void showFailurePopup(String headline,
                                         Optional<String> ownText,
                                         String errorMessage,
                                         String dontShowAgainId) {
        Popup popup = new Popup().headline(headline);
        ownText.map(popup::warning)
                .orElseGet(() -> popup.failure(Res.get("muSig.trade.pending.failure.popup.message.header"),
                        errorMessage,
                        Res.get("muSig.trade.pending.failure.popup.message.footer")))
                .dontShowAgainId(dontShowAgainId)
                .show();
    }

    // The text of a failure which the user should understand without the technical message: the trade service writes
    // the message of a reclaimed deposit (deposit-confirmation.md rule 13) and of an unfunded setup (step-failures.md
    // rule 5) in English for the log
    @VisibleForTesting
    static Optional<String> findFailureText(@Nullable TradeProtocolFailure failure, boolean atPeer) {
        if (failure == null || !FAILURES_WITH_OWN_TEXT.contains(failure)) {
            return Optional.empty();
        }
        return Optional.of(Res.get((atPeer ? "muSig.trade.pending.failedAtPeer." : "muSig.trade.pending.failed.")
                + failure.name()));
    }

    static String alertTextKey(MuSigTradeAlert alert) {
        return "muSig.trade.pending.alert." + alert.name();
    }

    // The Warning path has next steps of its own, which the general daemon status text (a problem after a restart)
    // does not give
    @VisibleForTesting
    static String alertTextKey(MuSigTradeAlert alert, boolean onTheWarningPath) {
        return alertTextKey(alert) + (alert == MuSigTradeAlert.DAEMON_STATUS && onTheWarningPath ? ".warningPath" : "");
    }

    private void updateAlertBanner() {
        MuSigTrade trade = model.getTrade().get();
        boolean tradeOpen = trade != null && trade.getTradeState() != null && !trade.getTradeState().isFinalState();
        Optional<MusigdReserveShortfall> reserveShortfall = Optional.ofNullable(trade)
                .flatMap(MuSigTrade::findDaemonProblem)
                .flatMap(MuSigDaemonProblem::getReserveShortfall);
        Optional<String> text = alertBannerText(tradeAlert, tradeOnTheWarningPath, tradeOpen, walletSyncing,
                reserveShortfall);
        model.getShowTradeAlert().set(text.isPresent());
        model.getTradeAlertText().set(text.orElse(null));
    }

    // An unfunded setup names the reserve and what the wallet lacks, when the daemon gave them
    @VisibleForTesting
    static Optional<String> alertBannerText(Optional<MuSigTradeAlert> tradeAlert,
                                            boolean onTheWarningPath,
                                            boolean tradeOpen,
                                            boolean walletSyncing,
                                            Optional<MusigdReserveShortfall> reserveShortfall) {
        if (tradeAlert.filter(MuSigTradeAlert.INSUFFICIENT_FUNDS::equals).isPresent() && reserveShortfall.isPresent()) {
            MusigdReserveShortfall shortfall = reserveShortfall.get();
            return Optional.of(Res.get("muSig.trade.pending.alert.INSUFFICIENT_FUNDS.amounts",
                    AmountFormatter.formatBaseAmountWithCode(Coin.asBtcFromValue(shortfall.missing())),
                    AmountFormatter.formatBaseAmountWithCode(Coin.asBtcFromValue(shortfall.reserve()))));
        }
        return alertBannerTextKey(tradeAlert, onTheWarningPath, tradeOpen, walletSyncing).map(Res::get);
    }

    // A trade alert comes first; otherwise an open trade tells that the wallet still syncs
    @VisibleForTesting
    static Optional<String> alertBannerTextKey(Optional<MuSigTradeAlert> tradeAlert,
                                               boolean tradeOpen,
                                               boolean walletSyncing) {
        return alertBannerTextKey(tradeAlert, false, tradeOpen, walletSyncing);
    }

    @VisibleForTesting
    static Optional<String> alertBannerTextKey(Optional<MuSigTradeAlert> tradeAlert,
                                               boolean onTheWarningPath,
                                               boolean tradeOpen,
                                               boolean walletSyncing) {
        return tradeAlert.map(alert -> alertTextKey(alert, onTheWarningPath))
                .or(() -> tradeOpen && walletSyncing
                        ? Optional.of("muSig.trade.pending.walletSyncing")
                        : Optional.empty());
    }

    private void removeChannelRelatedBindings() {
        // Ignore queued observer callbacks from a previous selection.
        tradeSelectionVersion++;
        if (causeCheckScheduler != null) {
            causeCheckScheduler.stop();
            causeCheckScheduler = null;
        }
        tradeAlert = Optional.empty();
        tradeOnTheWarningPath = false;
        // The deposit status observer of the next trade fires at its registration and compares with this
        shownSetupScreen = SetupScreen.NONE;
        if (daemonProblemPin != null) {
            daemonProblemPin.unbind();
            daemonProblemPin = null;
        }
        if (customPayoutAcceptancePin != null) {
            customPayoutAcceptancePin.unbind();
            customPayoutAcceptancePin = null;
        }
        if (daemonStatusAlertPin != null) {
            daemonStatusAlertPin.unbind();
            daemonStatusAlertPin = null;
        }
        if (daemonTradeStatusPin != null) {
            daemonTradeStatusPin.unbind();
            daemonTradeStatusPin = null;
        }
        if (depositTxStatusPin != null) {
            depositTxStatusPin.unbind();
            depositTxStatusPin = null;
        }
        if (ownWarningTxOutcomePin != null) {
            ownWarningTxOutcomePin.unbind();
            ownWarningTxOutcomePin = null;
        }
        if (closeTradeDelayedPin != null) {
            closeTradeDelayedPin.unbind();
            closeTradeDelayedPin = null;
        }
        if (depositTxConfirmationOverduePin != null) {
            depositTxConfirmationOverduePin.unbind();
            depositTxConfirmationOverduePin = null;
        }
        if (tradeStatePin != null) {
            tradeStatePin.unbind();
            tradeStatePin = null;
        }
        if (errorMessagePin != null) {
            errorMessagePin.unbind();
            errorMessagePin = null;
        }
        if (peersErrorMessagePin != null) {
            peersErrorMessagePin.unbind();
            peersErrorMessagePin = null;
        }
        if (disputeStatePin != null) {
            disputeStatePin.unbind();
            disputeStatePin = null;
        }
        if (myMediationResultRejectedPin != null) {
            myMediationResultRejectedPin.unbind();
            myMediationResultRejectedPin = null;
        }
        if (peerMediationResultRejectedPin != null) {
            peerMediationResultRejectedPin.unbind();
            peerMediationResultRejectedPin = null;
        }
        if (peerAccountPayloadPin != null) {
            peerAccountPayloadPin.unbind();
            peerAccountPayloadPin = null;
        }
        if (messageDeliveryStatusByMessageIdPin != null) {
            messageDeliveryStatusByMessageIdPin.unbind();
            messageDeliveryStatusByMessageIdPin = null;
        }
        if (requestMediationDeliveryStatusPin != null) {
            requestMediationDeliveryStatusPin.unbind();
            requestMediationDeliveryStatusPin = null;
        }
        if (requestArbitrationDeliveryStatusPin != null) {
            requestArbitrationDeliveryStatusPin.unbind();
            requestArbitrationDeliveryStatusPin = null;
        }
    }

    private static boolean shouldShowMediationBanner(MuSigDisputeState disputeState) {
        return MuSigDisputeState.isMediationState(disputeState);
    }

    private boolean isSelectedTrade(MuSigTrade trade, long selectionVersion) {
        return tradeSelectionVersion == selectionVersion && model.getTrade().get() == trade;
    }

    private static boolean shouldShowArbitrationBanner(MuSigDisputeState disputeState) {
        return MuSigDisputeState.isArbitrationState(disputeState);
    }
}

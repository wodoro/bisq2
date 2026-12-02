package bisq.desktop.main.content.mu_sig.trade.pending.trade_state;

import bisq.common.encoding.Csv;
import bisq.common.file.FileMutatorUtils;
import bisq.common.monetary.Monetary;
import bisq.contract.mu_sig.MuSigContract;
import bisq.desktop.common.threading.UIThread;
import bisq.desktop.common.utils.FileChooserUtil;
import bisq.desktop.common.utils.TradeExceptionHandler;
import bisq.desktop.components.overlay.Popup;
import bisq.i18n.Res;
import bisq.presentation.formatters.AmountFormatter;
import bisq.trade.TradeRestrictedException;
import bisq.trade.mu_sig.MuSigArbitrationRequestFailedException;
import bisq.trade.mu_sig.MuSigClosedTrade;
import bisq.trade.mu_sig.MuSigCustomPayoutSignaturePendingException;
import bisq.trade.mu_sig.MuSigTrade;
import bisq.trade.mu_sig.MuSigTradeService;
import bisq.trade.mu_sig.MuSigTradeUtils;
import bisq.trade.mu_sig.protocol.MuSigTradeState;
import bisq.user.profile.UserProfile;
import com.google.common.annotations.VisibleForTesting;
import javafx.collections.ObservableSet;
import javafx.scene.Scene;
import lombok.extern.slf4j.Slf4j;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

@Slf4j
public class MuSigPendingTTradesUtils {
    // The close keeps a failed trade with the write-ahead marker in full and reduces every other trade
    // (closed-trades.md rule 13), so the confirmation says what stays on this device
    // The headline names the trade, as the user can select another trade while the closure is read
    public static Popup closeTradeConfirmation(MuSigTrade trade, Runnable onArchive) {
        return new Popup().headline(Res.get("muSig.trade.closeTrade.headline", trade.getShortId()))
                .information(closeTradeInfo(trade))
                .actionButtonText(Res.get("muSig.trade.closeTrade.info.actionButton"))
                .onAction(onArchive)
                .closeButtonText(Res.get("action.cancel"));
    }

    // A daemon which takes the call but does not answer would hold the confirmation until the call deadline
    static final Duration CLOSURE_READ_WAIT = Duration.ofSeconds(5);
    // musigd can replace a cooperative, forced or custom closure from the chain (warning-path.md rule 11), and a
    // running node sees that only with a new read. The confirmation waits for it, up to CLOSURE_READ_WAIT, so that its
    // text and the record of the history take a replacing closure. After a failed or slow read it shows the stored
    // closure, whose text says that it can still change; the record takes the closure at the archive click.
    // tradeIdsOfClosureReads holds the trade ID during the wait, so that a screen which shows that trade disables its
    // archive button. A second click during the wait would otherwise stack a second confirmation, and both could run
    // the close. It outlives the screen of a closed trade, which is built again when the user selects the trade again.
    // Only the UI thread reads and writes it
    public static void readClosureAndConfirmClose(MuSigTrade trade,
                                                  MuSigTradeService tradeService,
                                                  ObservableSet<String> tradeIdsOfClosureReads,
                                                  Runnable onArchive) {
        readClosureAndConfirmClose(trade, tradeService, tradeIdsOfClosureReads, onArchive, CLOSURE_READ_WAIT);
    }

    @VisibleForTesting
    static void readClosureAndConfirmClose(MuSigTrade trade,
                                           MuSigTradeService tradeService,
                                           ObservableSet<String> tradeIdsOfClosureReads,
                                           Runnable onArchive,
                                           Duration wait) {
        String tradeId = trade.getId();
        if (!tradeIdsOfClosureReads.add(tradeId)) {
            return;
        }
        CompletableFuture<Void> read;
        try {
            read = tradeService.rereadClosureOfClosedTrade(trade);
        } catch (RuntimeException e) {
            log.warn("The closure of trade {} is not read again before the archive", tradeId, e);
            read = CompletableFuture.completedFuture(null);
        }
        read.copy()
                .completeOnTimeout(null, wait.toMillis(), TimeUnit.MILLISECONDS)
                .whenComplete((nil, throwable) -> UIThread.run(() -> {
                    tradeIdsOfClosureReads.remove(tradeId);
                    closeTradeConfirmation(trade, onArchive).show();
                }));
    }

    static String closeTradeInfo(MuSigTrade trade) {
        MuSigTradeState closure = trade.getClosureState();
        if (closure == MuSigTradeState.OWN_REDIRECT_CLOSED_TRADE
                || closure == MuSigTradeState.PEERS_REDIRECT_CLOSED_TRADE) {
            return Res.get("muSig.trade.closeTrade.info.redirected");
        }
        if (closure == MuSigTradeState.PEERS_CLAIM_CLOSED_TRADE) {
            return Res.get("muSig.trade.closeTrade.info.claimedByThePeer");
        }
        if (MuSigClosedTrade.isDisputeEvidence(trade)) {
            return Res.get("muSig.trade.closeTrade.info.disputeEvidence");
        }
        return trade.mayClosureStillChange()
                ? Res.get("muSig.trade.closeTrade.info.mayChange")
                : Res.get("muSig.trade.closeTrade.info");
    }

    static Popup exportWriteFailedWarning(Path file) {
        return new Popup().warning(Res.get("muSig.trade.pending.exportTrade.writeFailed", file));
    }

    static Popup exportFailedWarning() {
        return new Popup().warning(Res.get("muSig.trade.pending.exportTrade.failed"));
    }

    public static void exportTrade(MuSigTrade trade, Scene scene) {
        try {
            String tradeId = trade.getId();
            MuSigContract contract = trade.getContract();
            Monetary baseSideMonetary = MuSigTradeUtils.getBaseSideMonetary(contract);
            Monetary quoteSideMonetary = MuSigTradeUtils.getQuoteSideMonetary(contract);
            String formattedBaseAmount = AmountFormatter.formatBaseAmountWithCode(baseSideMonetary);
            String formattedQuoteAmount = AmountFormatter.formatQuoteAmountWithCode(quoteSideMonetary);
            String paymentProof = Optional.ofNullable(trade.getDepositTxId()).orElseGet(() -> Res.get("data.na"));
            String baseSideMethod = contract.getBaseSidePaymentMethodSpec().getDisplayString();
            String quoteSideMethod = contract.getQuoteSidePaymentMethodSpec().getDisplayString();
            String paymentMethod = baseSideMethod + " / " + quoteSideMethod;
            List<String> headers = List.of(
                    Res.get("muSig.trade.pending.table.tradeId"),
                    Res.get("muSig.trade.pending.csv.amount", baseSideMonetary.getCode()),
                    Res.get("muSig.trade.pending.csv.amount", quoteSideMonetary.getCode()),
                    Res.get("muSig.trade.pending.csv.txIdOrPreimage"),
                    Res.get("muSig.trade.pending.csv.paymentMethod")
            );
            List<List<String>> tradeData = List.of(
                    List.of(
                            tradeId,
                            formattedBaseAmount,
                            formattedQuoteAmount,
                            paymentProof,
                            paymentMethod
                    )
            );
            String csv = Csv.toCsv(headers, tradeData);
            String initialFileName = "MuSig-trade-" + trade.getShortId() + ".csv";
            FileChooserUtil.saveFile(scene, initialFileName)
                    .ifPresent(file -> {
                        try {
                            FileMutatorUtils.writeToPath(csv, file);
                        } catch (IOException e) {
                            log.error("Writing the CSV export of trade {} failed", trade.getShortId(), e);
                            exportWriteFailedWarning(file).show();
                        }
                    });
        } catch (Exception e) {
            // The user can do nothing about this cause, so the text asks for the log file and does not show it
            log.error("Error exporting trade {}", trade.getShortId(), e);
            exportFailedWarning().show();
        }
    }

    public static void requestMediation(MuSigTrade trade, MuSigTradeService tradeService) {
        Optional<UserProfile> mediator = trade.getContract().getMediator();
        if (mediator.isPresent()) {
            new Popup().headline(Res.get("muSig.mediation.request.confirm.headline"))
                    .information(Res.get("muSig.mediation.request.confirm.msg"))
                    .actionButtonText(Res.get("muSig.mediation.request.confirm.openMediation"))
                    .onAction(() -> tradeService.requestMediation(trade))
                    .closeButtonText(Res.get("action.cancel"))
                    .show();
        } else {
            new Popup().warning(Res.get("muSig.mediation.request.feedback.noMediatorAvailable")).show();
        }
    }

    // A rejection is final and ends a kept acceptance, so the user confirms it, also when no arbitrator is available
    public static void rejectMediationResultAndRequestArbitration(MuSigTrade trade,
                                                                MuSigTradeService tradeService) {
        boolean hasArbitrator = trade.getContract().getArbitrator().isPresent();
        rejectConfirmation(hasArbitrator, () -> {
            if (hasArbitrator) {
                reject(() -> tradeService.rejectMediationResultAndRequestArbitration(trade), () -> {
                });
            } else {
                reject(() -> tradeService.rejectMediationResult(trade), () ->
                        new Popup().warning(Res.get("muSig.arbitration.request.feedback.noArbitratorAvailable"))
                                .show());
            }
        }).show();
    }

    static Popup rejectConfirmation(boolean hasArbitrator, Runnable onReject) {
        Popup popup = hasArbitrator
                ? new Popup().headline(Res.get("muSig.arbitration.request.confirm.headline"))
                .warning(Res.get("muSig.arbitration.request.confirm.msg"))
                .actionButtonText(Res.get("muSig.arbitration.request.confirm.openArbitration"))
                : new Popup().headline(Res.get("muSig.mediation.result.reject.confirm.headline"))
                .warning(Res.get("muSig.mediation.result.reject.confirm.msg"))
                .actionButtonText(Res.get("muSig.mediation.result.reject"));
        return popup.onAction(onReject)
                .closeButtonText(Res.get("action.cancel"));
    }

    // musigd may hold the user's signature of the payout, which the wallet records first; the rejection waits. The
    // rejection handler checks the same again under the trade's monitor, and its refusal is shown as well, so the user
    // never takes a refused rejection for a stored one. onRejected follows only a stored rejection. A rejection which
    // is stored while its arbitration request failed is final, so it is not reported as failed
    static void reject(Supplier<CompletableFuture<Boolean>> rejection, Runnable onRejected) {
        CompletableFuture<Boolean> isRejected;
        try {
            isRejected = rejection.get();
        } catch (MuSigCustomPayoutSignaturePendingException e) {
            new Popup().warning(Res.get("muSig.mediation.result.reject.signaturePending")).show();
            return;
        } catch (TradeRestrictedException e) {
            // A rejection which waits for the signature waits for the end of the restriction
            new Popup().warning(TradeExceptionHandler.localizedMessage(e)).show();
            return;
        } catch (RuntimeException e) {
            // For example the executor refused the task while the application shuts down
            log.error("The rejection of the mediation result was not started", e);
            new Popup().warning(Res.get("muSig.mediation.result.reject.failed")).show();
            return;
        }
        isRejected.whenComplete((rejected, throwable) -> UIThread.run(() -> {
            if (throwable instanceof MuSigArbitrationRequestFailedException) {
                new Popup().warning(Res.get("muSig.mediation.result.reject.arbitrationRequestFailed")).show();
            } else if (throwable != null) {
                log.error("The rejection of the mediation result failed", throwable);
                new Popup().warning(Res.get("muSig.mediation.result.reject.failed")).show();
            } else if (rejected) {
                onRejected.run();
            } else {
                new Popup().warning(Res.get("muSig.mediation.result.reject.refused")).show();
            }
        }));
    }
}

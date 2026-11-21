package bisq.desktop.main.content.mu_sig.trade.pending.trade_state;

import bisq.common.encoding.Csv;
import bisq.common.file.FileMutatorUtils;
import bisq.common.monetary.Monetary;
import bisq.contract.mu_sig.MuSigContract;
import bisq.desktop.common.utils.FileChooserUtil;
import bisq.desktop.components.overlay.Popup;
import bisq.i18n.Res;
import bisq.presentation.formatters.AmountFormatter;
import bisq.trade.mu_sig.MuSigClosedTrade;
import bisq.trade.mu_sig.MuSigCustomPayoutSignaturePendingException;
import bisq.trade.mu_sig.MuSigTrade;
import bisq.trade.mu_sig.MuSigTradeService;
import bisq.trade.mu_sig.MuSigTradeUtils;
import bisq.user.profile.UserProfile;
import javafx.scene.Scene;
import lombok.extern.slf4j.Slf4j;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;

@Slf4j
public class MuSigPendingTTradesUtils {
    // The close keeps a failed trade with the write-ahead marker in full and reduces every other trade
    // (closed-trades.md rule 13), so the confirmation says what stays on this device
    public static Popup closeTradeConfirmation(MuSigTrade trade, Runnable onArchive) {
        return new Popup().information(closeTradeInfo(trade))
                .actionButtonText(Res.get("muSig.trade.closeTrade.info.actionButton"))
                .onAction(onArchive)
                .closeButtonText(Res.get("action.cancel"));
    }

    static String closeTradeInfo(MuSigTrade trade) {
        return MuSigClosedTrade.isDisputeEvidence(trade)
                ? Res.get("muSig.trade.closeTrade.info.disputeEvidence")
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
                rejectUnlessSignaturePending(() -> tradeService.rejectMediationResultAndRequestArbitration(trade));
            } else if (rejectUnlessSignaturePending(() -> tradeService.rejectMediationResult(trade))) {
                new Popup().warning(Res.get("muSig.arbitration.request.feedback.noArbitratorAvailable")).show();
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

    // musigd may hold the user's signature of the payout, which the wallet records first; the rejection waits
    static boolean rejectUnlessSignaturePending(Runnable rejection) {
        try {
            rejection.run();
            return true;
        } catch (MuSigCustomPayoutSignaturePendingException e) {
            new Popup().warning(Res.get("muSig.mediation.result.reject.signaturePending")).show();
            return false;
        }
    }
}

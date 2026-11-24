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
import bisq.desktop.main.content.wallet.WalletSendErrors;
import bisq.i18n.Res;
import bisq.presentation.formatters.AmountFormatter;
import bisq.wallet.UnknownOutcomeSend;
import bisq.wallet.WalletCallOutcome;

import java.util.List;
import java.util.Optional;
import java.util.stream.Collectors;
import java.util.stream.Stream;

// What the send screen says about the check of a send of unknown outcome (wallet-state.md, Broadcast failure of a send
// rule 8). Every text names the address and the amount of the earlier payment.
final class WalletSendCheckTexts {
    private static final int MAX_DAEMON_TEXT_LENGTH = 200;

    private WalletSendCheckTexts() {
    }

    static String headline(UnknownOutcomeSend send) {
        return Res.get(switch (send.phase()) {
            case CHECKING, WAITING_FOR_WAIT_LIMIT -> "wallet.send.check.headline.pending";
            case WAITING_FOR_SYNC -> "wallet.send.check.headline.waitingForSync";
            case CHECK_FAILED, SEVERAL_CANDIDATES -> "wallet.send.check.headline.blocked";
            case RECORDED -> "wallet.send.check.headline.recorded";
            case NOT_SENT -> "wallet.send.check.headline.notSent";
            case NO_LONGER_TRACKED, RECORDED_UNBLOCKED -> "wallet.send.check.headline.mayStillConfirm";
            case OUTCOME_UNKNOWN -> "wallet.send.check.headline.outcomeUnknown";
            case SENT -> "wallet.send.check.headline.sent";
            case CONFIRMED -> isSeveral(send)
                    ? "wallet.send.check.headline.severalConfirmed"
                    : "wallet.send.check.headline.confirmed";
        });
    }

    // Without the transaction ids, which the screen shows apart from it
    static String status(UnknownOutcomeSend send) {
        String amount = amount(send);
        String address = send.address();
        return switch (send.phase()) {
            case CHECKING -> Res.get("wallet.send.check.checking", amount, address);
            case WAITING_FOR_SYNC -> Res.get("wallet.send.check.waitingForSync", amount, address);
            case WAITING_FOR_WAIT_LIMIT -> Res.get("wallet.send.check.waitingForWaitLimit", amount, address);
            case CHECK_FAILED -> Res.get(byCandidates(send, "wallet.send.check.failed"),
                    amount, address, failureReason(send));
            case SEVERAL_CANDIDATES -> Res.get("wallet.send.check.severalCandidates", amount, address);
            case RECORDED -> Res.get(canBroadcastPayTwice(send)
                    ? "wallet.send.check.recorded.others"
                    : "wallet.send.check.recorded", amount, address);
            case NOT_SENT -> Res.get("wallet.send.check.notSent", amount, address);
            // These two have a transaction
            case NO_LONGER_TRACKED -> Res.get(isSeveral(send)
                    ? "wallet.send.check.noLongerTracked.candidates"
                    : "wallet.send.check.noLongerTracked.candidate", amount, address);
            case RECORDED_UNBLOCKED -> Res.get(isSeveral(send)
                    ? "wallet.send.check.recordedUnblocked.candidates"
                    : "wallet.send.check.recordedUnblocked.candidate", amount, address);
            case OUTCOME_UNKNOWN -> Res.get(byCandidates(send, "wallet.send.check.outcomeUnknown"), amount, address);
            case SENT -> Res.get("wallet.send.check.sent", amount, address);
            case CONFIRMED -> Res.get(isSeveral(send)
                    ? "wallet.send.check.severalConfirmed"
                    : "wallet.send.check.confirmed", amount, address);
        };
    }

    // With another transaction, or with an earlier payment, which may have a transaction that no check found
    static boolean canBroadcastPayTwice(UnknownOutcomeSend send) {
        return send.phase() == UnknownOutcomeSend.Phase.RECORDED
                && (!send.otherTxIds().isEmpty() || send.earlier().isPresent());
    }

    // The status with the transaction ids
    static String message(UnknownOutcomeSend send) {
        List<String> otherTxIds = otherTxIds(send);
        return status(send) + txIdLines(txIds(send))
                + otherTxIdsText(otherTxIds).map(text -> "\n\n" + text + txIdLines(otherTxIds)).orElse("");
    }

    // The check blocks, or the payment can be made more than once
    static boolean isWarning(UnknownOutcomeSend send) {
        return send.phase().isAnswered()
                && (!send.phase().isResolved() || isSeveral(send) || !otherTxIds(send).isEmpty());
    }

    private static String txIdLines(List<String> txIds) {
        return txIds.isEmpty()
                ? ""
                : "\n\n" + Res.get(txIds.size() > 1 ? "wallet.send.check.txIds" : "wallet.send.check.txId",
                String.join("\n", txIds));
    }

    private static String byCandidates(UnknownOutcomeSend send, String key) {
        return send.candidateTxIds().isEmpty() ? key : key + (isSeveral(send) ? ".candidates" : ".candidate");
    }

    // How to find out what became of the payment
    private static String howToCheck(List<String> txIds) {
        return Res.get(txIds.isEmpty()
                ? "wallet.send.howToCheck"
                : txIds.size() > 1 ? "wallet.send.howToCheck.txIds" : "wallet.send.howToCheck.txId");
    }

    // Those which the check found beside the ones of which the status speaks
    static List<String> otherTxIds(UnknownOutcomeSend send) {
        return send.phase().isAnswered() && send.phase() != UnknownOutcomeSend.Phase.NOT_SENT
                ? send.otherTxIds()
                : List.of();
    }

    static Optional<String> otherTxIdsText(List<String> otherTxIds) {
        return otherTxIds.isEmpty()
                ? Optional.empty()
                : Optional.of(Res.get(otherTxIds.size() > 1
                ? "wallet.send.check.otherTxIds"
                : "wallet.send.check.otherTxId"));
    }

    static List<String> allTxIds(UnknownOutcomeSend send) {
        return Stream.concat(txIds(send).stream(), otherTxIds(send).stream()).toList();
    }

    // Those of which the status speaks: a pending check names none, and the wallet does not hold a payment not sent
    static List<String> txIds(UnknownOutcomeSend send) {
        return send.phase().isAnswered() && send.phase() != UnknownOutcomeSend.Phase.NOT_SENT
                ? send.candidateTxIds()
                : List.of();
    }

    // Why a call of the check failed
    private static String failureReason(UnknownOutcomeSend send) {
        return send.failure()
                .flatMap(WalletCallOutcome::findWalletException)
                .flatMap(failure -> switch (failure.getReason()) {
                    case CALL_TIMED_OUT -> Optional.of(Res.get("wallet.send.check.reason.timedOut"));
                    case WALLET_NOT_OPEN -> Optional.of(Res.get("wallet.send.check.reason.locked"));
                    case DAEMON_UNAVAILABLE, CLIENT_NOT_READY ->
                            Optional.of(Res.get("wallet.protectWallet.error.daemonUnavailable"));
                    default -> failure.getDetail().map(detail -> Res.get("wallet.send.check.reason.daemonError",
                            WalletSendErrors.toDetailText(detail, MAX_DAEMON_TEXT_LENGTH)));
                })
                .orElseGet(() -> Res.get("wallet.protectWallet.error.daemonError"));
    }

    // The action of a check which can run again: the rebroadcast of a recorded payment, or the check itself
    static Optional<String> checkAgainAction(UnknownOutcomeSend send) {
        return Optional.of(send)
                .filter(checked -> checked.phase().isCheckable())
                .map(checked -> Res.get(checked.phase() == UnknownOutcomeSend.Phase.RECORDED
                        ? "wallet.send.rebroadcast.button"
                        : "wallet.send.check.checkAgain"));
    }

    static String confirmSendAgainHeadline(UnknownOutcomeSend earlier, String address) {
        return Res.get(earlier.isPaymentTo(address)
                ? "wallet.send.confirmAgain.headline.sameReceiver"
                : "wallet.send.confirmAgain.headline.otherReceiver");
    }

    // Asked before a send while an earlier payment may have been made or may still be. The screen may show the check of
    // another payment, so the transactions are named here as well.
    static String confirmSendAgain(UnknownOutcomeSend earlier,
                                   List<UnknownOutcomeSend> others,
                                   String address,
                                   Coin amount) {
        return Res.get(switch (earlier.phase()) {
                    case NO_LONGER_TRACKED -> "wallet.send.confirmAgain.noLongerTracked";
                    case RECORDED_UNBLOCKED -> "wallet.send.confirmAgain.recordedUnblocked";
                    case OUTCOME_UNKNOWN -> "wallet.send.confirmAgain.outcomeUnknown";
                    default -> "wallet.send.confirmAgain.notSent";
                }, amount(earlier), earlier.address())
                + txIdLines(txIds(earlier))
                + otherPayments(others)
                + "\n\n" + howToCheck(txIds(earlier, others))
                + "\n\n" + relation(earlier, others, address, amount)
                + "\n\n" + Res.get(isSamePayment(earlier, address, amount)
                        ? "wallet.send.confirmAgain.question.samePayment"
                        : "wallet.send.confirmAgain.question",
                AmountFormatter.formatBaseAmountWithCode(amount), address);
    }

    static List<String> txIds(UnknownOutcomeSend earlier, List<UnknownOutcomeSend> others) {
        return Stream.concat(Stream.of(earlier), others.stream())
                .flatMap(send -> txIds(send).stream())
                .distinct()
                .toList();
    }

    // To the same receiver
    private static String otherPayments(List<UnknownOutcomeSend> others) {
        return others.isEmpty()
                ? ""
                : "\n\n" + Res.get(others.size() > 1 ? "wallet.send.confirmAgain.others" : "wallet.send.confirmAgain.other")
                + others.stream()
                .map(other -> "\n" + amount(other) + txIds(other).stream().map(txId -> "\n" + txId).collect(Collectors.joining()))
                .collect(Collectors.joining());
    }

    private static String relation(UnknownOutcomeSend earlier,
                                   List<UnknownOutcomeSend> others,
                                   String address,
                                   Coin amount) {
        if (!earlier.isPaymentTo(address)) {
            return Res.get("wallet.send.confirmAgain.otherReceiver");
        }
        String key = isSamePayment(earlier, address, amount)
                ? "wallet.send.confirmAgain.samePayment"
                : "wallet.send.confirmAgain.sameReceiver";
        return Res.get(others.isEmpty() ? key : key + ".others");
    }

    private static boolean isSamePayment(UnknownOutcomeSend earlier, String address, Coin amount) {
        return earlier.isPaymentOf(address, amount.getValue());
    }

    // A refused retry says that nothing was sent, which is not true of the earlier payment
    static String earlierPayment(UnknownOutcomeSend earlier) {
        return Res.get("wallet.send.error.earlierPayment", amount(earlier), earlier.address());
    }

    // What a recorded payment means after an earlier one which the user confirmed: to broadcast it again can pay twice
    static String earlierPaymentOfRecorded(UnknownOutcomeSend earlier, String address) {
        return earlier.isPaymentTo(address)
                ? Res.get("wallet.send.error.recordedRetry", amount(earlier), earlier.address())
                : earlierPayment(earlier);
    }

    // Asked before the user ends the wait for the check, with what is known then
    static String stopWaiting(UnknownOutcomeSend send) {
        return Res.get(send.phase() == UnknownOutcomeSend.Phase.RECORDED
                        ? "wallet.send.stopWaiting.recorded"
                        : "wallet.send.stopWaiting.outcomeUnknown", amount(send), send.address())
                + txIdLines(send.knownTxIds())
                + "\n\n" + howToCheck(send.knownTxIds())
                + "\n\n" + Res.get("wallet.send.stopWaiting.consequence");
    }

    private static boolean isSeveral(UnknownOutcomeSend send) {
        return send.candidateTxIds().size() > 1;
    }

    private static String amount(UnknownOutcomeSend send) {
        return AmountFormatter.formatBaseAmountWithCode(Coin.asBtcFromValue(send.amount()));
    }
}

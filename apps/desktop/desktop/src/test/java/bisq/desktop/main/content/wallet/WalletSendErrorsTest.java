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

package bisq.desktop.main.content.wallet;

import bisq.common.mu_sig.MusigdOutcome;
import bisq.common.mu_sig.MusigdReason;
import bisq.i18n.Res;
import bisq.wallet.WalletCallOutcome;
import bisq.wallet.WalletException;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.util.Optional;
import java.util.concurrent.CompletionException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class WalletSendErrorsTest {
    @BeforeAll
    static void setUp() {
        Res.setAndApplyLanguageTag("en");
    }

    @Test
    void wrongPasswordNamesThePassword() {
        WalletException exception = new WalletException(WalletException.Reason.WRONG_PASSWORD, "denied", Optional.empty(), null);

        assertEquals(Res.get("wallet.send.error.wrongPassword"), WalletSendErrors.toMessage(exception));
        assertEquals(Res.get("wallet.send.error.wrongPassword"), WalletSendErrors.toMessage(new CompletionException(exception)));
    }

    @Test
    void refusedRequestCarriesTheDaemonsDetail() {
        WalletException withDetail = new WalletException(WalletException.Reason.INVALID_REQUEST, "invalid",
                Optional.of("insufficient funds"), null);
        WalletException withoutDetail = new WalletException(WalletException.Reason.INVALID_REQUEST, "invalid",
                Optional.empty(), null);

        assertEquals(Res.get("wallet.send.error.refused", "insufficient funds"), WalletSendErrors.toMessage(withDetail));
        assertEquals(Res.get("wallet.send.error.refused.noDetails"), WalletSendErrors.toMessage(withoutDetail));
    }

    // The client drops a description which quotes the passphrase and says so in its log line, the exception's message.
    // That line is for the log only: the popup shows a fixed text.
    @Test
    void aRefusedRequestWithoutDetailsNeverShowsTheLogLine() {
        String logLine = "SendToAddress failed with INVALID_ARGUMENT (INVALID_REQUEST, NOT_APPLIED_PERMANENT); "
                + "its description quoted the password of the request and was dropped";
        WalletException refused = new WalletException(WalletException.Reason.INVALID_REQUEST, logLine,
                Optional.empty(), null, Optional.empty(), Optional.of(MusigdOutcome.NOT_APPLIED_PERMANENT),
                Optional.of(MusigdReason.INVALID_REQUEST));

        assertEquals(Res.get("wallet.send.error.refused.noDetails"), WalletSendErrors.toSendFailureMessage(refused, false));
        assertEquals(Res.get("wallet.send.error.refused.noDetails"), WalletSendErrors.toMessage(refused));
        assertFalse(WalletSendErrors.toSendFailureMessage(refused, false).contains("SendToAddress"));
        assertFalse(WalletSendErrors.toSendFailureMessage(refused, false).contains("password"));
    }

    @Test
    void aLockedWalletAsksToUnlockIt() {
        WalletException locked = new WalletException(WalletException.Reason.WALLET_NOT_OPEN, "not open",
                Optional.of("wallet not open"), null, Optional.empty(), Optional.of(MusigdOutcome.NOT_APPLIED_PERMANENT),
                Optional.of(MusigdReason.WALLET_NOT_OPEN));

        assertEquals(Res.get("wallet.send.error.walletNotOpen"), WalletSendErrors.toMessage(locked));
        assertEquals(Res.get("wallet.send.error.walletNotOpen"), WalletSendErrors.toSendFailureMessage(locked, false));
        assertEquals(Res.get("wallet.send.error.walletNotOpen"), WalletSendErrors.toSendFailureMessage(
                new WalletException(WalletException.Reason.WALLET_NOT_OPEN, "not open", Optional.empty(), null), false));
    }

    @Test
    void anInternalErrorWithADescriptionShowsTheDescription() {
        WalletException insufficientFunds = new WalletException(WalletException.Reason.DAEMON_ERROR, "internal",
                Optional.of("Insufficient funds: 49.24999430 BTC available of 100.00000199 BTC needed"), null);

        assertEquals(Res.get("wallet.send.error.failed", "Insufficient funds: 49.24999430 BTC available of 100.00000199 BTC needed"),
                WalletSendErrors.toMessage(insufficientFunds));
    }

    @Test
    void aFailedBroadcastNamesTheTransactionAndWarnsAgainstASecondSend() {
        String txId = "b".repeat(64);
        WalletException exception = new WalletException(WalletException.Reason.BROADCAST_FAILED, "broadcast failed",
                Optional.of("node rejected"), null, Optional.of(txId));

        assertEquals(Res.get("wallet.send.error.broadcastFailed", txId), WalletSendErrors.toMessage(exception));
    }

    @Test
    void aSendWithAnUnknownOutcomeAsksToCheckTheTransactionsBeforeASecondSend() {
        WalletException unavailable = new WalletException(WalletException.Reason.DAEMON_UNAVAILABLE, "down", Optional.empty(), null);
        WalletException undescribed = new WalletException(WalletException.Reason.DAEMON_ERROR, "boom", Optional.empty(), null);
        // The daemon's insufficient funds error and a broken connection which grpc-java reports as INTERNAL look alike
        WalletException described = new WalletException(WalletException.Reason.DAEMON_ERROR, "internal",
                Optional.of("Insufficient funds"), null);

        assertEquals(Res.get("wallet.send.error.outcomeUnknown", Res.get("wallet.protectWallet.error.daemonUnavailable")),
                WalletSendErrors.toSendFailureMessage(unavailable, false));
        assertEquals(Res.get("wallet.send.error.outcomeUnknown", Res.get("wallet.protectWallet.error.daemonError")),
                WalletSendErrors.toSendFailureMessage(new CompletionException(undescribed), false));
        assertEquals(Res.get("wallet.send.error.outcomeUnknown", "Details from the wallet daemon: Insufficient funds"),
                WalletSendErrors.toSendFailureMessage(described, false));
        assertEquals(Res.get("wallet.send.error.outcomeUnknown", Res.get("wallet.protectWallet.error.daemonError")),
                WalletSendErrors.toSendFailureMessage(new RuntimeException("boom"), false));
    }

    // A popup cuts a long message at its end
    @Test
    void theConsequenceOfAnUnknownOutcomeComesBeforeTheBoundedTextOfTheDaemon() {
        WalletException described = new WalletException(WalletException.Reason.DAEMON_ERROR, "internal",
                Optional.of("x".repeat(5_000) + "\n\u202E"), null);

        String text = WalletSendErrors.toSendFailureMessage(described, false);

        assertTrue(text.startsWith("The payment may have been sent."));
        assertTrue(text.length() < 1_000, "length " + text.length());
        assertTrue(WalletSendErrors.toSendFailureMessage(new WalletException(WalletException.Reason.CALL_TIMED_OUT,
                "deadline", Optional.empty(), null), false).endsWith("The wallet daemon did not answer in time."));
    }

    @ParameterizedTest
    @EnumSource(value = WalletException.Reason.class, names = {"INVALID_REQUEST", "DAEMON_ERROR"})
    void theTextOfTheDaemonIsBoundedInEveryMessage(WalletException.Reason reason) {
        WalletException described = new WalletException(reason, "internal",
                Optional.of("a\nb" + "x".repeat(5_000)), null);

        assertTrue(WalletSendErrors.toMessage(described).length() < 1_000);
        assertTrue(WalletSendErrors.toMessage(described).contains("a b"));
    }

    @Test
    void aSendWhichTheDaemonRefusedNeedsNoCheckBeforeASecondSend() {
        WalletException wrongPassword = new WalletException(WalletException.Reason.WRONG_PASSWORD, "denied", Optional.empty(), null);
        WalletException invalidAddress = new WalletException(WalletException.Reason.INVALID_REQUEST, "invalid",
                Optional.of("invalid address"), null);
        WalletException locked = new WalletException(WalletException.Reason.WALLET_NOT_OPEN, "not open",
                Optional.of("wallet not open"), null);

        assertEquals(WalletSendErrors.toMessage(wrongPassword), WalletSendErrors.toSendFailureMessage(wrongPassword, false));
        assertEquals(WalletSendErrors.toMessage(invalidAddress), WalletSendErrors.toSendFailureMessage(invalidAddress, false));
        assertEquals(WalletSendErrors.toMessage(locked), WalletSendErrors.toSendFailureMessage(locked, false));
    }

    @Test
    void otherFailuresFallBackToTheDaemonError() {
        WalletException daemonError = new WalletException(WalletException.Reason.DAEMON_ERROR, "boom", Optional.empty(), null);

        assertEquals(Res.get("wallet.protectWallet.error.daemonError"), WalletSendErrors.toMessage(daemonError));
        assertEquals(Res.get("wallet.protectWallet.error.daemonError"), WalletSendErrors.toMessage(new RuntimeException("boom")));
        assertEquals(Res.get("wallet.protectWallet.error.daemonUnavailable"), WalletSendErrors.toMessage(
                new WalletException(WalletException.Reason.DAEMON_UNAVAILABLE, "down", Optional.empty(), null)));
    }

    // musigd's error detail states the outcome (ADR-0009 D3), which decides over the reason
    @Test
    void theOutcomeOfTheDaemonDecidesWhetherTheSendMayHavePaid() {
        WalletException refusedInternal = new WalletException(WalletException.Reason.DAEMON_ERROR, "insufficient funds",
                Optional.of("insufficient funds"), null, Optional.empty(), Optional.of(MusigdOutcome.NOT_APPLIED_RETRYABLE));
        WalletException maybePaid = new WalletException(WalletException.Reason.DAEMON_UNAVAILABLE, "store failure",
                Optional.of("store failure"), null, Optional.empty(), Optional.of(MusigdOutcome.MAYBE_APPLIED));

        assertEquals(Res.get("wallet.send.error.notSent", "insufficient funds"),
                WalletSendErrors.toSendFailureMessage(refusedInternal, false));
        assertEquals(Res.get("wallet.send.error.outcomeUnknown", WalletSendErrors.toMessage(maybePaid)),
                WalletSendErrors.toSendFailureMessage(maybePaid, false));
    }

    // wallet-state.md, broadcast failure rule 1: the daemon took a payment back which the node refused
    // (BROADCAST_REJECTED, mapped to DAEMON_ERROR), or the node still starts up (-28, CHAIN_BACKEND_UNAVAILABLE, mapped
    // to DAEMON_UNAVAILABLE). Both say that nothing was sent and name the node, not the daemon.
    @Test
    void aRefusedBroadcastWhichTheDaemonTookBackSaysThatNothingWasSent() {
        WalletException takenBack = new WalletException(WalletException.Reason.DAEMON_ERROR, "payment refused by the node",
                Optional.of("payment refused by the node"), null, Optional.empty(),
                Optional.of(MusigdOutcome.NOT_APPLIED_PERMANENT), Optional.of(MusigdReason.BROADCAST_REJECTED));
        WalletException nodeStarting = new WalletException(WalletException.Reason.DAEMON_UNAVAILABLE, "node starts up",
                Optional.of("node starts up"), null, Optional.empty(), Optional.of(MusigdOutcome.NOT_APPLIED_RETRYABLE),
                Optional.of(MusigdReason.CHAIN_BACKEND_UNAVAILABLE));

        assertEquals(Res.get("wallet.send.error.notSent.nodeRefused", "payment refused by the node"),
                WalletSendErrors.toSendFailureMessage(takenBack, false));
        assertEquals(Res.get("wallet.send.error.notSent.nodeStartingUp"),
                WalletSendErrors.toSendFailureMessage(nodeStarting, false));
        assertTrue(WalletSendErrors.findUnbroadcastTxId(takenBack).isEmpty(), "no recorded transaction to rebroadcast");
    }

    // A send which outlasted its deadline: the text of a timeout must not ask to try again, as the payment may be made
    @Test
    void aTimedOutSendSaysThatItMayStillHaveBeenSentWithoutAskingToTryAgain() {
        WalletException timedOut = new WalletException(WalletException.Reason.CALL_TIMED_OUT, "deadline",
                Optional.empty(), null);

        String message = WalletSendErrors.toSendFailureMessage(timedOut, false);

        assertEquals(Res.get("wallet.send.error.outcomeUnknown", Res.get("wallet.send.error.timedOut")), message);
        assertFalse(message.toLowerCase().contains("try again"), message);
    }

    // The wallet service refused a send while an earlier one of unknown outcome is checked: nothing was sent
    @Test
    void aSendRefusedForAnUnresolvedEarlierSendSaysSo() {
        WalletException refused = new WalletException(WalletException.Reason.SEND_UNRESOLVED, "unresolved",
                Optional.empty(), null);

        assertEquals(Res.get("wallet.send.error.sendUnresolved"), WalletSendErrors.toSendFailureMessage(refused, false));
    }

    // musigd refuses a send which waited 60 s for the locks of other wallet operations (bisq-musig 0a07b80,
    // SendToAddress): DAEMON_NOT_READY, not applied. The daemon was busy, not unreachable, and nothing was sent.
    @Test
    void aSendRefusedAtTheWaitLimitSaysThatTheWalletWasBusyAndNothingWasSent() {
        String detail = "the wallet stayed busy with another operation for 60 s; the payment was not made";
        WalletException busy = new WalletException(WalletException.Reason.DAEMON_UNAVAILABLE,
                "SendToAddress failed with UNAVAILABLE (DAEMON_NOT_READY, NOT_APPLIED_RETRYABLE): " + detail,
                Optional.of(detail), null, Optional.empty(), Optional.of(MusigdOutcome.NOT_APPLIED_RETRYABLE),
                Optional.of(MusigdReason.DAEMON_NOT_READY));

        assertEquals(Res.get("wallet.send.error.notSent.walletBusy"), WalletSendErrors.toSendFailureMessage(busy, false));
        assertEquals(Res.get("wallet.send.error.notSent.walletBusy"),
                WalletSendErrors.toSendFailureMessage(busy, false));
        assertFalse(WalletCallOutcome.isUnknown(busy));
    }

    // bisq-musig 361659d: a restored wallet whose scan is not applied yet refuses a send with DAEMON_NOT_READY as well.
    // The reason alone cannot tell it from the wait limit, so while the wallet syncs the text names the sync, which
    // also holds for a sync which kept the wallet busy
    @Test
    void aSendRefusedWithDaemonNotReadyWhileTheWalletSyncsSaysThatItSyncs() {
        String detail = "the wallet is still scanning the chain for the history of its seed words";
        WalletException recovering = new WalletException(WalletException.Reason.DAEMON_UNAVAILABLE,
                "SendToAddress failed with UNAVAILABLE (DAEMON_NOT_READY, NOT_APPLIED_RETRYABLE): " + detail,
                Optional.of(detail), null, Optional.empty(), Optional.of(MusigdOutcome.NOT_APPLIED_RETRYABLE),
                Optional.of(MusigdReason.DAEMON_NOT_READY));

        assertEquals(Res.get("wallet.send.error.notSent.walletSyncing"),
                WalletSendErrors.toSendFailureMessage(recovering, true));
    }

    // bisq-musig 361659d: a restored wallet of a daemon without a chain data source refuses a send for good with
    // ILLEGAL_STATE, whose description names --wallet-peer. The send text says that nothing was sent and gives it
    @Test
    void aSendOfAWalletWithoutAChainSourceSaysThatNothingWasSentWithTheDaemonsText() {
        String detail = "the wallet has no chain data source: start musigd with --wallet-peer";
        WalletException noChainSource = new WalletException(WalletException.Reason.DAEMON_ERROR,
                "SendToAddress failed with FAILED_PRECONDITION (ILLEGAL_STATE, NOT_APPLIED_PERMANENT): " + detail,
                Optional.of(detail), null, Optional.empty(), Optional.of(MusigdOutcome.NOT_APPLIED_PERMANENT),
                Optional.of(MusigdReason.ILLEGAL_STATE));

        assertEquals(Res.get("wallet.send.error.notSent", detail),
                WalletSendErrors.toSendFailureMessage(noChainSource, false));
        assertEquals(Res.get("wallet.send.error.notSent", detail),
                WalletSendErrors.toSendFailureMessage(noChainSource, true));
        assertFalse(WalletCallOutcome.isUnknown(noChainSource));
    }

    // Without musigd's reason the stated outcome alone still says that nothing was sent, without naming the node
    @Test
    void aStatedNotAppliedOutcomeWithoutADaemonReasonSaysThatNothingWasSent() {
        WalletException unavailable = new WalletException(WalletException.Reason.DAEMON_UNAVAILABLE, "store locked",
                Optional.of("store locked"), null, Optional.empty(), Optional.of(MusigdOutcome.NOT_APPLIED_RETRYABLE),
                Optional.of(MusigdReason.STORE_LOCKED));
        WalletException neverSent = new WalletException(WalletException.Reason.DAEMON_UNAVAILABLE, "no cookie",
                Optional.empty(), null, Optional.empty(), Optional.of(MusigdOutcome.NOT_APPLIED_RETRYABLE));
        WalletException undescribed = new WalletException(WalletException.Reason.DAEMON_ERROR, "refused",
                Optional.empty(), null, Optional.empty(), Optional.of(MusigdOutcome.NOT_APPLIED_PERMANENT));

        assertEquals(Res.get("wallet.send.error.notSent.daemonUnavailable"),
                WalletSendErrors.toSendFailureMessage(unavailable, false));
        assertEquals(Res.get("wallet.send.error.notSent.daemonUnavailable"),
                WalletSendErrors.toSendFailureMessage(neverSent, false));
        assertEquals(Res.get("wallet.send.error.notSent.noReason"), WalletSendErrors.toSendFailureMessage(undescribed, false));
    }

    // A refusal with its own text keeps it, also with a stated outcome
    @Test
    void aRefusalWithItsOwnTextKeepsItWithAStatedOutcome() {
        WalletException wrongPassword = new WalletException(WalletException.Reason.WRONG_PASSWORD, "denied",
                Optional.of("invalid wallet password"), null, Optional.empty(),
                Optional.of(MusigdOutcome.NOT_APPLIED_PERMANENT), Optional.of(MusigdReason.WRONG_PASSWORD));
        WalletException invalidAddress = new WalletException(WalletException.Reason.INVALID_REQUEST, "invalid",
                Optional.of("invalid address: base58 error"), null, Optional.empty(),
                Optional.of(MusigdOutcome.NOT_APPLIED_PERMANENT), Optional.of(MusigdReason.INVALID_REQUEST));

        assertEquals(Res.get("wallet.send.error.wrongPassword"), WalletSendErrors.toSendFailureMessage(wrongPassword, false));
        assertEquals(Res.get("wallet.send.error.refused", "invalid address: base58 error"),
                WalletSendErrors.toSendFailureMessage(invalidAddress, false));
    }

    // RW-07: the texts of musigd c6b980a for a payment the node refused, as the client receives them
    @Test
    void aPaymentTheNodeRefusedShowsTheNodesReasonWithoutAskingToCheckForASend() {
        String detail = "transaction " + "c".repeat(64)
                + " was refused by the node and not recorded: min relay fee not met, 110 < 141";
        WalletException refused = new WalletException(WalletException.Reason.DAEMON_ERROR,
                "SendToAddress failed with FAILED_PRECONDITION (BROADCAST_REJECTED, NOT_APPLIED_PERMANENT): " + detail,
                Optional.of(detail), null, Optional.empty(), Optional.of(MusigdOutcome.NOT_APPLIED_PERMANENT),
                Optional.of(MusigdReason.BROADCAST_REJECTED));

        assertEquals(Res.get("wallet.send.error.notSent.nodeRefused", detail), WalletSendErrors.toSendFailureMessage(refused, false));
        assertTrue(WalletSendErrors.findUnbroadcastTxId(refused).isEmpty());
    }

    // The rebroadcast of a recorded transaction uses toMessage: "not sent, balance unchanged" would be wrong there
    @Test
    void theTextOfARefusalForARebroadcastSaysNothingAboutTheBalance() {
        WalletException refused = new WalletException(WalletException.Reason.DAEMON_ERROR, "refused",
                Optional.of("transaction rejected"), null, Optional.empty(),
                Optional.of(MusigdOutcome.NOT_APPLIED_PERMANENT), Optional.of(MusigdReason.BROADCAST_REJECTED));

        assertEquals(Res.get("wallet.send.error.failed", "transaction rejected"), WalletSendErrors.toMessage(refused));
    }

    // The list before a send failed: nothing left the app, so "try again" is safe and nothing may still have been sent
    @Test
    void aSendWhichNeverLeftSaysThatNothingWasSentAndWhy() {
        WalletException timedOut = new WalletException(WalletException.Reason.SEND_NOT_STARTED, "not listed",
                Optional.empty(), new WalletException(WalletException.Reason.CALL_TIMED_OUT, "deadline", Optional.empty(), null));
        WalletException daemonError = new WalletException(WalletException.Reason.SEND_NOT_STARTED, "not listed",
                Optional.empty(), new WalletException(WalletException.Reason.DAEMON_ERROR, "internal",
                Optional.of("raw text of the daemon"), null));

        assertEquals(Res.get("wallet.send.error.notStarted", Res.get("wallet.send.error.notStarted.timedOut")),
                WalletSendErrors.toSendFailureMessage(timedOut, false));
        assertEquals(Res.get("wallet.send.error.notStarted", Res.get("wallet.protectWallet.error.daemonError")),
                WalletSendErrors.toSendFailureMessage(daemonError, false));
        assertFalse(WalletCallOutcome.isUnknown(timedOut));
    }

    // A send which a restore of the wallet overtook is held without a check
    @Test
    void anUnknownOutcomeDoesNotPromiseTheResultOfACheck() {
        assertTrue(Res.get("wallet.send.error.outcomeUnknown", "reason").contains("the send screen shows what is known"));
    }

    // The outcome of the broadcast can be unknown to the daemon as well
    @Test
    void theTextOfARecordedSendDoesNotSayThatItWasNotBroadcast() {
        assertTrue(Res.get("wallet.send.error.broadcastFailed", "txid")
                .contains("Bisq does not know whether it reached the Bitcoin network"));
    }
}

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
import bisq.wallet.WalletException;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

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

        assertEquals(Res.get("wallet.send.error.refused.noDetails"), WalletSendErrors.toSendFailureMessage(refused));
        assertEquals(Res.get("wallet.send.error.refused.noDetails"), WalletSendErrors.toMessage(refused));
        assertFalse(WalletSendErrors.toSendFailureMessage(refused).contains("SendToAddress"));
        assertFalse(WalletSendErrors.toSendFailureMessage(refused).contains("password"));
    }

    @Test
    void aLockedWalletAsksToUnlockIt() {
        WalletException locked = new WalletException(WalletException.Reason.WALLET_NOT_OPEN, "not open",
                Optional.of("wallet not open"), null, Optional.empty(), Optional.of(MusigdOutcome.NOT_APPLIED_PERMANENT),
                Optional.of(MusigdReason.WALLET_NOT_OPEN));

        assertEquals(Res.get("wallet.send.error.walletNotOpen"), WalletSendErrors.toMessage(locked));
        assertEquals(Res.get("wallet.send.error.walletNotOpen"), WalletSendErrors.toSendFailureMessage(locked));
        assertEquals(Res.get("wallet.send.error.walletNotOpen"), WalletSendErrors.toSendFailureMessage(
                new WalletException(WalletException.Reason.WALLET_NOT_OPEN, "not open", Optional.empty(), null)));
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
                WalletSendErrors.toSendFailureMessage(unavailable));
        assertEquals(Res.get("wallet.send.error.outcomeUnknown", Res.get("wallet.protectWallet.error.daemonError")),
                WalletSendErrors.toSendFailureMessage(new CompletionException(undescribed)));
        assertEquals(Res.get("wallet.send.error.outcomeUnknown", Res.get("wallet.send.error.failed", "Insufficient funds")),
                WalletSendErrors.toSendFailureMessage(described));
        assertEquals(Res.get("wallet.send.error.outcomeUnknown", Res.get("wallet.protectWallet.error.daemonError")),
                WalletSendErrors.toSendFailureMessage(new RuntimeException("boom")));
    }

    @Test
    void aSendWhichTheDaemonRefusedNeedsNoCheckBeforeASecondSend() {
        WalletException wrongPassword = new WalletException(WalletException.Reason.WRONG_PASSWORD, "denied", Optional.empty(), null);
        WalletException invalidAddress = new WalletException(WalletException.Reason.INVALID_REQUEST, "invalid",
                Optional.of("invalid address"), null);
        WalletException locked = new WalletException(WalletException.Reason.WALLET_NOT_OPEN, "not open",
                Optional.of("wallet not open"), null);

        assertEquals(WalletSendErrors.toMessage(wrongPassword), WalletSendErrors.toSendFailureMessage(wrongPassword));
        assertEquals(WalletSendErrors.toMessage(invalidAddress), WalletSendErrors.toSendFailureMessage(invalidAddress));
        assertEquals(WalletSendErrors.toMessage(locked), WalletSendErrors.toSendFailureMessage(locked));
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
                WalletSendErrors.toSendFailureMessage(refusedInternal));
        assertEquals(Res.get("wallet.send.error.outcomeUnknown", WalletSendErrors.toMessage(maybePaid)),
                WalletSendErrors.toSendFailureMessage(maybePaid));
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
                WalletSendErrors.toSendFailureMessage(takenBack));
        assertEquals(Res.get("wallet.send.error.notSent.nodeStartingUp"),
                WalletSendErrors.toSendFailureMessage(nodeStarting));
        assertTrue(WalletSendErrors.findUnbroadcastTxId(takenBack).isEmpty(), "no recorded transaction to rebroadcast");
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
                WalletSendErrors.toSendFailureMessage(unavailable));
        assertEquals(Res.get("wallet.send.error.notSent.daemonUnavailable"),
                WalletSendErrors.toSendFailureMessage(neverSent));
        assertEquals(Res.get("wallet.send.error.notSent.noReason"), WalletSendErrors.toSendFailureMessage(undescribed));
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

        assertEquals(Res.get("wallet.send.error.wrongPassword"), WalletSendErrors.toSendFailureMessage(wrongPassword));
        assertEquals(Res.get("wallet.send.error.refused", "invalid address: base58 error"),
                WalletSendErrors.toSendFailureMessage(invalidAddress));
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

        assertEquals(Res.get("wallet.send.error.notSent.nodeRefused", detail), WalletSendErrors.toSendFailureMessage(refused));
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
}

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
import bisq.i18n.Res;
import bisq.wallet.WalletException;
import bisq.wallet.WalletPasswordValidation;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.Collections;
import java.util.Optional;
import java.util.concurrent.CompletionException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class WalletRestoreFormTest {
    private static final String WORDS = String.join(" ", Collections.nCopies(12, "zoo"));
    private static final String PASSWORD = "Wallet-Pa55!";

    @BeforeAll
    static void setUp() {
        Res.setAndApplyLanguageTag("en");
    }

    @Test
    void validWordsAndMatchingPasswordsGiveTheInput() {
        WalletRestoreForm.Result result = WalletRestoreForm.validate(" " + WORDS.toUpperCase() + "\n", PASSWORD, PASSWORD);

        assertEquals(Collections.nCopies(12, "zoo"), result.input().orElseThrow().seedWords());
        assertEquals(PASSWORD, result.input().orElseThrow().password());
        assertFalse(result.error().isPresent());
    }

    @Test
    void theInputNeverPrintsItsWords() {
        WalletRestoreForm.Input input = WalletRestoreForm.validate(WORDS, PASSWORD, PASSWORD).input().orElseThrow();

        assertFalse(input.toString().contains("zoo"));
        assertFalse(input.toString().contains(PASSWORD));
    }

    @Test
    void aWrongWordCountNamesTheAllowedCounts() {
        WalletRestoreForm.Result result = WalletRestoreForm.validate("zoo zoo", PASSWORD, PASSWORD);

        assertEquals(Optional.of(Res.get("wallet.restore.error.seedWords")), result.error());
        assertTrue(result.input().isEmpty());
    }

    @Test
    void aPasswordBreakingTheRulesIsRefused() {
        assertEquals(Optional.of(Res.get("wallet.protectWallet.password.rules")),
                WalletRestoreForm.validate(WORDS, "password", "password").error());
        String tooLong = "Aa1!" + "a".repeat(WalletPasswordValidation.MAX_LENGTH);
        assertEquals(Optional.of(Res.get("wallet.protectWallet.password.rules")),
                WalletRestoreForm.validate(WORDS, tooLong, tooLong).error());
    }

    @Test
    void passwordsWhichDoNotMatchAreRefused() {
        assertEquals(Optional.of(Res.get("wallet.protectWallet.error.passwordsDontMatch")),
                WalletRestoreForm.validate(WORDS, PASSWORD, PASSWORD + "x").error());
    }

    @Test
    void anExistingWalletSaysThatNothingWasRestored() {
        WalletException exception = new WalletException(WalletException.Reason.WALLET_ALREADY_EXISTS, "exists",
                Optional.empty(), null);

        assertEquals(Res.get("wallet.restore.error.walletExists"),
                WalletRestoreForm.toErrorMessage(new CompletionException(exception)));
    }

    @Test
    void aRestoreWhichWasNotSentBecauseAnotherRunsSaysSo() {
        WalletException exception = new WalletException(WalletException.Reason.RESTORE_IN_PROGRESS, "runs",
                Optional.empty(), null);

        assertEquals(Res.get("wallet.restore.error.inProgress"),
                WalletRestoreForm.toErrorMessage(new CompletionException(exception)));
    }

    // The daemon's text could quote a seed word, so a refusal gets a fixed text even if a description is present
    @Test
    void aRefusedRestoreShowsAFixedTextWithoutTheDaemonText() {
        WalletException exception = new WalletException(WalletException.Reason.INVALID_REQUEST, "refused",
                Optional.of("unknown word: abandonx"), null);

        String message = WalletRestoreForm.toErrorMessage(exception);

        assertEquals(Res.get("wallet.restore.error.refused"), message);
        assertFalse(message.contains("abandonx"));
    }

    // A restore creates the wallet, so a lost answer may hide a done restore: the user must not restore again
    @Test
    void aRestoreWithAnUnknownOutcomeSaysThatItMayBeDone() {
        WalletException noDetail = new WalletException(WalletException.Reason.DAEMON_UNAVAILABLE, "down",
                Optional.empty(), null);
        WalletException maybeApplied = new WalletException(WalletException.Reason.DAEMON_ERROR, "internal",
                Optional.empty(), null, Optional.empty(), Optional.of(MusigdOutcome.MAYBE_APPLIED));
        WalletException timedOut = new WalletException(WalletException.Reason.CALL_TIMED_OUT, "deadline",
                Optional.empty(), null);

        assertEquals(Res.get("wallet.restore.error.outcomeUnknown"), WalletRestoreForm.toErrorMessage(noDetail));
        assertEquals(Res.get("wallet.restore.error.outcomeUnknown"),
                WalletRestoreForm.toErrorMessage(new CompletionException(maybeApplied)));
        assertEquals(Res.get("wallet.restore.error.outcomeUnknown"), WalletRestoreForm.toErrorMessage(timedOut));
    }

    // The form is closed, so the text must neither call a possibly done restore a failure nor refer to the form
    @Test
    void anUnknownOutcomeAfterTheCloseSaysThatTheRestoreMayBeDone() {
        WalletException maybeApplied = new WalletException(WalletException.Reason.DAEMON_ERROR, "internal",
                Optional.empty(), null, Optional.empty(), Optional.of(MusigdOutcome.MAYBE_APPLIED));
        WalletException timedOut = new WalletException(WalletException.Reason.CALL_TIMED_OUT, "deadline",
                Optional.empty(), null);

        for (WalletException exception : new WalletException[]{maybeApplied, timedOut}) {
            String message = WalletRestoreForm.toAfterCloseMessage(new CompletionException(exception));

            assertEquals(Res.get("wallet.restore.error.afterClose.outcomeUnknown"), message);
            assertFalse(message.contains("not succeed"));
            assertFalse(message.contains("Close this window"));
        }
    }

    @Test
    void aDefiniteFailureAfterTheCloseKeepsItsOwnText() {
        WalletException exception = new WalletException(WalletException.Reason.WALLET_ALREADY_EXISTS, "exists",
                Optional.empty(), null);

        assertEquals(Res.get("wallet.restore.error.afterClose", Res.get("wallet.restore.error.walletExists")),
                WalletRestoreForm.toAfterCloseMessage(exception));
    }

    @Test
    void theSuccessTextNamesMissingImportedKeysOnlyWhenTheyAreMissing() {
        assertEquals(Res.get("wallet.restore.success"), WalletRestoreForm.toSuccessMessage(true));
        assertTrue(WalletRestoreForm.toSuccessMessage(false)
                .endsWith(Res.get("wallet.restore.success.missingImportedKeys")));
    }

    // A call which the client never sent (no usable cookie) did nothing, so the usual text applies
    @Test
    void otherErrorsUseTheOpenErrorTexts() {
        WalletException exception = new WalletException(WalletException.Reason.DAEMON_UNAVAILABLE, "down",
                Optional.empty(), null, Optional.empty(), Optional.of(MusigdOutcome.NOT_APPLIED_RETRYABLE));

        assertEquals(Res.get("wallet.protectWallet.error.daemonUnavailable"),
                WalletRestoreForm.toErrorMessage(exception));
    }
}

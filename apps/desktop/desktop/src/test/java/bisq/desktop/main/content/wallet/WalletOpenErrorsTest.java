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

class WalletOpenErrorsTest {
    @BeforeAll
    static void setUp() {
        Res.setAndApplyLanguageTag("en");
    }

    @Test
    void aMissingWalletSaysThatNoNewWalletIsCreated() {
        WalletException exception = new WalletException(WalletException.Reason.WALLET_MISSING, "missing",
                Optional.empty(), null);

        assertEquals(Res.get("wallet.protectWallet.error.walletMissing"),
                WalletOpenErrors.toMessage(new CompletionException(exception)));
    }

    @Test
    void aWalletDirectoryWhichTheDaemonCannotCheckSaysWhyTheWalletIsNotOpened() {
        WalletException exception = new WalletException(WalletException.Reason.WALLET_DIRECTORY_UNCHECKED, "unchecked",
                Optional.empty(), null);

        assertEquals(Res.get("wallet.protectWallet.error.walletDirectoryUnchecked"),
                WalletOpenErrors.toMessage(new CompletionException(exception)));
    }

    @Test
    void aWrongPasswordNamesThePassword() {
        WalletException exception = new WalletException(WalletException.Reason.WRONG_PASSWORD, "denied",
                Optional.empty(), null);

        assertEquals(Res.get("wallet.protectWallet.error.wrongPassword"), WalletOpenErrors.toMessage(exception));
    }

    // The client keeps no description of a failed open, so the text is fixed and gives the rules of a new password
    @Test
    void aRefusedPasswordGivesTheRulesAndNeverTheErrorMessage() {
        WalletException exception = new WalletException(WalletException.Reason.INVALID_REQUEST,
                "OpenOrCreateWallet failed with INVALID_ARGUMENT (WEAK_PASSWORD, NOT_APPLIED_PERMANENT)",
                Optional.empty(), null);

        String message = WalletOpenErrors.toMessage(new CompletionException(exception));

        assertEquals(Res.get("wallet.protectWallet.error.openRefused", Res.get("wallet.protectWallet.password.rules")),
                message);
        assertFalse(message.contains("OpenOrCreateWallet"));
    }

    // musigd states WEAK_PASSWORD for a password which breaks its rules; another stated reason of an invalid request
    // says nothing about the rules, so the text does not point the user at them
    @Test
    void onlyAPasswordWhichBreaksTheRulesGivesTheRules() {
        String rulesText = Res.get("wallet.protectWallet.error.openRefused", Res.get("wallet.protectWallet.password.rules"));

        assertEquals(rulesText, WalletOpenErrors.toMessage(invalidRequest(Optional.of(MusigdReason.WEAK_PASSWORD))));
        assertEquals(Res.get("wallet.protectWallet.error.daemonError"),
                WalletOpenErrors.toMessage(invalidRequest(Optional.of(MusigdReason.INVALID_REQUEST))));
    }

    private static WalletException invalidRequest(Optional<MusigdReason> daemonReason) {
        return new WalletException(WalletException.Reason.INVALID_REQUEST, "OpenOrCreateWallet failed",
                Optional.empty(), null, Optional.empty(), Optional.of(MusigdOutcome.NOT_APPLIED_PERMANENT), daemonReason);
    }
}

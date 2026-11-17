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

import bisq.i18n.Res;
import bisq.wallet.WalletException;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.Optional;
import java.util.concurrent.CompletionException;

import static org.junit.jupiter.api.Assertions.assertEquals;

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
}

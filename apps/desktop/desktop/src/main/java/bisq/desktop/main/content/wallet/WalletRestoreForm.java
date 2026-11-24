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
import bisq.wallet.WalletCallOutcome;
import bisq.wallet.WalletException;
import bisq.wallet.WalletPasswordValidation;
import bisq.wallet.WalletSeedWords;

import java.util.List;
import java.util.Optional;

/**
 * The checks of the restore form and the texts of its errors (BU-05). No text names a seed word.
 */
public final class WalletRestoreForm {
    private WalletRestoreForm() {
    }

    public record Input(List<String> seedWords, String password) {
        // The words must not reach a log through toString
        @Override
        public String toString() {
            return "Input[" + seedWords.size() + " seed words]";
        }
    }

    /**
     * @return the parsed input, or the error text for the user
     */
    public static Result validate(String seedWordsText, String password, String confirmPassword) {
        List<String> words;
        try {
            words = WalletSeedWords.parse(seedWordsText);
        } catch (IllegalArgumentException e) {
            return Result.error(Res.get("wallet.restore.error.seedWords"));
        }
        if (password.length() > WalletPasswordValidation.MAX_LENGTH
                || !new WalletPasswordValidation().getPattern().matcher(password).matches()) {
            return Result.error(Res.get("wallet.protectWallet.password.rules"));
        }
        if (!password.equals(confirmPassword)) {
            return Result.error(Res.get("wallet.protectWallet.error.passwordsDontMatch"));
        }
        return new Result(Optional.of(new Input(words, password)), Optional.empty());
    }

    public record Result(Optional<Input> input, Optional<String> error) {
        static Result error(String error) {
            return new Result(Optional.empty(), Optional.of(error));
        }
    }

    /**
     * A restore creates a wallet, so an error whose outcome is not known may hide a done restore: the user is told not
     * to restore again and to check the wallet screen. The daemon's description is never shown, as the client does
     * not keep it for RestoreWallet (it could quote a seed word).
     */
    public static String toErrorMessage(Throwable throwable) {
        Optional<WalletException> walletException = WalletCallOutcome.findWalletException(throwable);
        if (walletException.isPresent()) {
            switch (walletException.get().getReason()) {
                case WALLET_ALREADY_EXISTS:
                    return Res.get("wallet.restore.error.walletExists");
                case INVALID_REQUEST:
                    return Res.get("wallet.restore.error.refused");
                case RESTORE_IN_PROGRESS:
                    return Res.get("wallet.restore.error.inProgress");
                default:
                    break;
            }
        }
        if (isOutcomeUnknown(throwable)) {
            return Res.get("wallet.restore.error.outcomeUnknown");
        }
        return WalletOpenErrors.toMessage(throwable);
    }

    /**
     * The text of an error which arrives after the user closed the form. Its lead states neither success nor failure,
     * as the restore may have been done, and an unknown outcome has a text of its own which does not refer to the
     * closed form.
     */
    public static String toAfterCloseMessage(Throwable throwable) {
        if (isOutcomeUnknown(throwable)) {
            return Res.get("wallet.restore.error.afterClose.outcomeUnknown");
        }
        return Res.get("wallet.restore.error.afterClose", toErrorMessage(throwable));
    }

    // A refusal and an existing wallet are definite answers of the daemon
    private static boolean isOutcomeUnknown(Throwable throwable) {
        Optional<WalletException.Reason> reason = WalletCallOutcome.findWalletException(throwable)
                .map(WalletException::getReason);
        boolean definite = reason.filter(value -> value == WalletException.Reason.WALLET_ALREADY_EXISTS
                || value == WalletException.Reason.INVALID_REQUEST).isPresent();
        return !definite && WalletCallOutcome.isUnknown(throwable);
    }

    public static String toSuccessMessage(boolean importedKeysRestored) {
        return importedKeysRestored
                ? Res.get("wallet.restore.success")
                : Res.get("wallet.restore.success") + "\n\n" + Res.get("wallet.restore.success.missingImportedKeys");
    }
}

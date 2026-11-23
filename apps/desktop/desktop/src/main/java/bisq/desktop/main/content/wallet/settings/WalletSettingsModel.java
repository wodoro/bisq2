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

package bisq.desktop.main.content.wallet.settings;

import bisq.desktop.common.view.Model;
import bisq.wallet.WalletPasswordValidation;
import javafx.beans.binding.Bindings;
import javafx.beans.binding.BooleanBinding;
import javafx.beans.binding.StringBinding;
import javafx.beans.property.BooleanProperty;
import javafx.beans.property.ObjectProperty;
import javafx.beans.property.SimpleBooleanProperty;
import javafx.beans.property.SimpleObjectProperty;
import javafx.beans.property.SimpleStringProperty;
import javafx.beans.property.StringProperty;
import lombok.Getter;
import lombok.extern.slf4j.Slf4j;

import java.util.Optional;

@Slf4j
@Getter
public class WalletSettingsModel implements Model {
    public enum SeedBackupStep {
        START,
        SHOW_WORDS,
        VERIFY
    }

    private final BooleanProperty seedBackupVerified = new SimpleBooleanProperty();
    private final ObjectProperty<SeedBackupStep> seedBackupStep = new SimpleObjectProperty<>(SeedBackupStep.START);
    private final StringProperty password = new SimpleStringProperty("");
    private final BooleanProperty verifyButtonVisible = new SimpleBooleanProperty();

    // The wallet password card. The status is the inline text of the last failed change.
    private final StringProperty currentPassword = new SimpleStringProperty("");
    private final StringProperty newPassword = new SimpleStringProperty("");
    private final StringProperty confirmPassword = new SimpleStringProperty("");
    private final BooleanProperty passwordChangeRunning = new SimpleBooleanProperty();
    // The daemon holds its wallet lock for the whole first sync, so a change would wait for it and time out. An unknown
    // sync state counts as not synced, so the card offers no change until an answer says that the sync is done.
    private final BooleanProperty walletSynced = new SimpleBooleanProperty();
    private final StringProperty passwordChangeStatus = new SimpleStringProperty("");
    private final BooleanBinding passwordChangeAllowed = Bindings.createBooleanBinding(
            () -> !passwordChangeRunning.get()
                    && walletSynced.get()
                    && isPasswordChangeValid(currentPassword.get(), newPassword.get(), confirmPassword.get()),
            currentPassword, newPassword, confirmPassword, passwordChangeRunning, walletSynced);
    private final StringBinding passwordChangeFormHintKey = Bindings.createStringBinding(
            () -> passwordChangeFormHintKey(currentPassword.get(), newPassword.get(), confirmPassword.get()).orElse(""),
            currentPassword, newPassword, confirmPassword);

    public WalletSettingsModel() {
    }

    // The new password follows the rules of a new wallet (the setup wizard and the restore), so the card accepts no
    // password which the daemon would refuse for a new wallet
    static boolean isPasswordChangeValid(String current, String newPassword, String confirm) {
        return !current.isEmpty()
                && newPassword.length() >= WalletPasswordValidation.MIN_LENGTH
                && newPassword.length() <= WalletPasswordValidation.MAX_LENGTH
                && new WalletPasswordValidation().isValid(newPassword)
                && !newPassword.equals(current)
                && newPassword.equals(confirm);
    }

    // The two mistakes the rule hint of the new field does not name
    static Optional<String> passwordChangeFormHintKey(String current, String newPassword, String confirm) {
        if (!confirm.isEmpty() && !confirm.equals(newPassword)) {
            return Optional.of("wallet.settings.password.mismatch");
        }
        if (!newPassword.isEmpty() && newPassword.equals(current)) {
            return Optional.of("wallet.settings.password.same");
        }
        return Optional.empty();
    }

    // A Java String cannot be wiped, so this removes the references only
    void clearPasswordFields() {
        currentPassword.set("");
        newPassword.set("");
        confirmPassword.set("");
    }
}

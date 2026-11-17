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
import javafx.beans.property.BooleanProperty;
import javafx.beans.property.ObjectProperty;
import javafx.beans.property.SimpleBooleanProperty;
import javafx.beans.property.SimpleObjectProperty;
import javafx.beans.property.SimpleStringProperty;
import javafx.beans.property.StringProperty;
import lombok.Getter;
import lombok.extern.slf4j.Slf4j;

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

    public WalletSettingsModel() {
    }
}

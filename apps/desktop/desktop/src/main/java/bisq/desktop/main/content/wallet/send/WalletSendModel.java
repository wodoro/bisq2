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

import bisq.desktop.common.view.Model;
import bisq.i18n.Res;
import bisq.wallet.UnknownOutcomeSend;
import javafx.beans.property.BooleanProperty;
import javafx.beans.property.ObjectProperty;
import javafx.beans.property.SimpleBooleanProperty;
import javafx.beans.property.SimpleObjectProperty;
import javafx.beans.property.SimpleStringProperty;
import javafx.beans.property.StringProperty;
import javafx.collections.FXCollections;
import javafx.collections.ObservableList;
import lombok.Getter;
import lombok.extern.slf4j.Slf4j;

import java.util.function.BooleanSupplier;

@Slf4j
@Getter
public class WalletSendModel implements Model {
    private final StringProperty address = new SimpleStringProperty();
    private final StringProperty amount = new SimpleStringProperty();
    private final StringProperty password = new SimpleStringProperty();
    private final BooleanProperty isPasswordVisible = new SimpleBooleanProperty();
    private final BooleanProperty sendInProgress = new SimpleBooleanProperty();
    private final BooleanProperty walletSyncing = new SimpleBooleanProperty();
    // Filled once the daemon accepted the transaction, or the check found the payment; the view then shows the result
    // instead of the form.
    private final ObservableList<String> sentTxIds = FXCollections.observableArrayList();
    private final StringProperty sentHeadline = new SimpleStringProperty(Res.get("wallet.send.sent.headline"));
    // Which payment it was, for one which the check found. Empty for the send which the screen just made.
    private final StringProperty sentDescription = new SimpleStringProperty("");
    // The payment may have been made more than once
    private final BooleanProperty sentWarning = new SimpleBooleanProperty();
    // Transactions which the check found beside those of the result, each of which may still confirm
    private final ObservableList<String> sentOtherTxIds = FXCollections.observableArrayList();
    // The latest send of unknown outcome which WalletService holds, and what the screen shows of its check
    private final ObjectProperty<UnknownOutcomeSend> unknownOutcomeSend = new SimpleObjectProperty<>();
    private final BooleanProperty sendBlocked = new SimpleBooleanProperty();
    private final BooleanProperty checkVisible = new SimpleBooleanProperty();
    private final StringProperty checkHeadline = new SimpleStringProperty();
    private final StringProperty checkText = new SimpleStringProperty();
    // The transactions which can be the payment, shown apart from the text so that each can be copied
    private final ObservableList<String> checkTxIds = FXCollections.observableArrayList();
    private final ObservableList<String> checkOtherTxIds = FXCollections.observableArrayList();
    // The check blocks, or another send can pay twice
    private final BooleanProperty checkWarning = new SimpleBooleanProperty();
    private final BooleanProperty checkRunning = new SimpleBooleanProperty();
    private final BooleanProperty checkAgainVisible = new SimpleBooleanProperty();
    // A check which the user asked for runs
    private final BooleanProperty checkAgainRunning = new SimpleBooleanProperty();
    private final StringProperty checkAgainText = new SimpleStringProperty();
    private final BooleanProperty stopWaitingVisible = new SimpleBooleanProperty();
    private final WalletSendAddressValidator addressValidator;
    private final WalletSendAmountValidator amountValidator = new WalletSendAmountValidator();

    public WalletSendModel(BooleanSupplier testNetworkAddressesAllowed) {
        addressValidator = new WalletSendAddressValidator(testNetworkAddressesAllowed);
    }
}

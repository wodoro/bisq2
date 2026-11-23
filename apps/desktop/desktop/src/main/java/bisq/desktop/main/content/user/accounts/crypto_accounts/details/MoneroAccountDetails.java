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

package bisq.desktop.main.content.user.accounts.crypto_accounts.details;

import bisq.account.accounts.crypto.MoneroAccount;
import bisq.account.accounts.crypto.MoneroAccountPayload;
import bisq.account.timestamp.AccountTimestampService;
import bisq.desktop.components.controls.BisqTooltip;
import bisq.i18n.Res;
import bisq.presentation.formatters.BooleanFormatter;
import javafx.geometry.Insets;
import javafx.scene.control.Label;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.Region;

import java.util.Optional;

public class MoneroAccountDetails extends CryptoAccountDetails<MoneroAccount> {
    public MoneroAccountDetails(MoneroAccount account, AccountTimestampService accountTimestampService) {
        super(account, accountTimestampService);
    }

    @Override
    protected void addDetails( ) {
        super.addDetails();

        MoneroAccountPayload accountPayload = account.getAccountPayload();
        boolean isUseSubAddresses = accountPayload.isUseSubAddresses();
        Optional<String> privateViewKey = accountPayload.getPrivateViewKey();
        // While no form creates subaddress accounts, the section is shown only for an account which uses them (an
        // import from Bisq 1) or which stores a private view key (an earlier build accepted one without subaddresses);
        // for any other account it would name a switch nobody can see. The MuSig screens refuse an account with a
        // private view key, so the user must be able to see that this account stores one.
        if (!MoneroAccountPayload.SUB_ADDRESS_CREATION_AVAILABLE && !isUseSubAddresses && privateViewKey.isEmpty()) {
            return;
        }

        Label subAddressesHeadline = new Label(Res.get("paymentAccounts.crypto.address.xmr.useSubAddresses").toUpperCase());
        subAddressesHeadline.getStyleClass().add("trade-wizard-review-details-headline");
        GridPane.setMargin(subAddressesHeadline, new Insets(20, 0, 0, 0));
        gridPane.add(subAddressesHeadline, 0, ++rowIndex, 3, 1);
        Region subAddressesLine = getLine();
        GridPane.setMargin(subAddressesLine, new Insets(-10, 0, -5, 0));
        gridPane.add(subAddressesLine, 0, ++rowIndex, 3, 1);

        String isUseSubAddressesString = BooleanFormatter.toEnabledDisabled(isUseSubAddresses);
        addDescriptionAndValue(Res.get("state.enabled"), isUseSubAddressesString);
        if (isUseSubAddresses) {
            addressDescriptionLabel.setText(Res.get("paymentAccounts.crypto.address.xmr.mainAddress"));
        }
        privateViewKey.ifPresent(key -> {
            Label privateViewKeyLabel = addDescriptionAndValue(Res.get("paymentAccounts.crypto.address.xmr.privateViewKey"), key);
            // A key has 64 hex characters, which the value column cuts at a narrow window
            privateViewKeyLabel.setTooltip(new BisqTooltip(key));
        });
        if (isUseSubAddresses) {
            // An earlier build stored what a REST request sent, so the indices can be missing
            accountPayload.getAccountIndex().ifPresent(accountIndex ->
                    addDescriptionAndValue(Res.get("paymentAccounts.crypto.address.xmr.accountIndex"), String.valueOf(accountIndex)));
            accountPayload.getInitialSubAddressIndex().ifPresent(initialSubAddressIndex ->
                    addDescriptionAndValue(Res.get("paymentAccounts.crypto.address.xmr.initialSubAddressIndex"), String.valueOf(initialSubAddressIndex)));
        }
    }
}

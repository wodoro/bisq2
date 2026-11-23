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

package bisq.desktop.main.content.user.accounts.crypto_accounts.create.summary.details;

import bisq.account.accounts.crypto.MoneroAccountPayload;
import bisq.i18n.Res;
import bisq.presentation.formatters.BooleanFormatter;

import java.util.Optional;

public class MoneroSummaryDetails extends SummaryDetails<MoneroAccountPayload> {
    public MoneroSummaryDetails(MoneroAccountPayload accountPayload) {
        super(accountPayload);
    }

    protected void addDetails(MoneroAccountPayload accountPayload) {
        super.addDetails(accountPayload);

        // While no form creates subaddress accounts, a "Disabled" row would name a switch nobody can see. As in the
        // account details, a stored private view key is always shown.
        boolean isUseSubAddresses = accountPayload.isUseSubAddresses();
        Optional<String> privateViewKey = accountPayload.getPrivateViewKey();
        if (!MoneroAccountPayload.SUB_ADDRESS_CREATION_AVAILABLE && !isUseSubAddresses && privateViewKey.isEmpty()) {
            return;
        }
        addDescriptionAndValue(Res.get("paymentAccounts.crypto.address.xmr.useSubAddresses"),
                BooleanFormatter.toEnabledDisabled(isUseSubAddresses));
        privateViewKey.ifPresent(key ->
                addDescriptionAndValue(Res.get("paymentAccounts.crypto.address.xmr.privateViewKey"), key));

        if (isUseSubAddresses && accountPayload.getAccountIndex().isPresent()
                && accountPayload.getInitialSubAddressIndex().isPresent()) {
            String accountIndex = String.valueOf(accountPayload.getAccountIndex().get());
            String initialSubAddressIndex = String.valueOf(accountPayload.getInitialSubAddressIndex().get());
            String combined = Res.get("paymentAccounts.crypto.summary.details.xmr.indices.value", accountIndex, initialSubAddressIndex);
            addDescriptionAndValue(Res.get("paymentAccounts.crypto.summary.details.xmr.indices.description"), combined);
        }
    }
}

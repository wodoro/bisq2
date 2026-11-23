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

package bisq.desktop.main.content.wallet.coin_management;

import bisq.common.monetary.Coin;
import bisq.i18n.Res;
import bisq.presentation.formatters.AmountFormatter;
import bisq.wallet.vo.Utxo;
import lombok.EqualsAndHashCode;
import lombok.Getter;

import java.util.Comparator;

@Getter
@EqualsAndHashCode(onlyExplicitlyIncluded = true)
public final class WalletUtxoListItem {
    // The order of the list while no column is sorted: one total order, so that a refresh does not move rows
    static final Comparator<WalletUtxoListItem> ORDER = Comparator.comparing((WalletUtxoListItem item) -> item.getUtxo().getAddress())
            .thenComparing(item -> item.getUtxo().getTxId())
            .thenComparingInt(item -> item.getUtxo().getVout());

    @EqualsAndHashCode.Include
    private final Utxo utxo;

    private final String address, output, amountAsString, numConfirmationsAsString, status;
    private final Coin amount;
    private final int numConfirmations;
    private final boolean reserved, addressKnown;

    public WalletUtxoListItem(Utxo utxo) {
        this.utxo = utxo;

        // The daemon sends no address for an output whose script has no address form
        addressKnown = !utxo.getAddress().isEmpty();
        address = !addressKnown
                ? Res.get("wallet.coinManagement.nonStandardOutput")
                : utxo.getAddress();
        output = utxo.getTxId() + ":" + utxo.getVout();
        amount = Coin.asBtcFromValue(utxo.getAmount());
        amountAsString = AmountFormatter.formatBaseAmount(amount);
        numConfirmations = utxo.getNumConfirmations();
        numConfirmationsAsString = String.valueOf(numConfirmations);
        reserved = utxo.isLocked();
        // The daemon's payment coin selection also leaves out some unconfirmed coins which are not locked, for example
        // one on an address which a trade holds, so a coin without a confirmation is not called available
        status = Res.get(reserved
                ? "wallet.coinManagement.status.reserved"
                : numConfirmations == 0 ? "wallet.coinManagement.status.unconfirmed" : "wallet.coinManagement.status.available");
    }
}

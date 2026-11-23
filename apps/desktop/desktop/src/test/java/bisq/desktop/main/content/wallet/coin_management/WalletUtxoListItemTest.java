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

import bisq.i18n.Res;
import bisq.wallet.vo.Utxo;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class WalletUtxoListItemTest {
    private static final String ADDRESS = "bcrt1p5cyxnuxmeuwuvkwfem96lqzszd02n6xdcjrs20cac6yqjjwudpxqvg32hk";
    private static final String TX_ID = "a20a6c8b56700ddede93fc13a304befcd70b519ff773df9750331b9cccc8138a";

    @BeforeAll
    static void setUp() {
        Res.setAndApplyLanguageTag("en");
    }

    @Test
    void aLockedCoinIsReserved() {
        WalletUtxoListItem item = new WalletUtxoListItem(new Utxo(TX_ID, 1, 750_000L, ADDRESS, 3, true));

        assertThat(item.isReserved()).isTrue();
        assertThat(item.getStatus()).isEqualTo("Reserved");
    }

    @Test
    void aConfirmedCoinWhichIsNotLockedIsAvailable() {
        WalletUtxoListItem item = new WalletUtxoListItem(new Utxo(TX_ID, 1, 750_000L, ADDRESS, 3, false));

        assertThat(item.getStatus()).isEqualTo("Available");
    }

    // The daemon may leave an unconfirmed coin out of a payment although it is not locked
    @Test
    void anUnconfirmedCoinIsNeverCalledAvailable() {
        assertThat(new WalletUtxoListItem(new Utxo(TX_ID, 1, 750_000L, ADDRESS, 0, false)).getStatus())
                .isEqualTo("Unconfirmed");
        assertThat(new WalletUtxoListItem(new Utxo(TX_ID, 1, 750_000L, ADDRESS, 0, true)).getStatus())
                .isEqualTo("Reserved");
    }

    @Test
    void anOutputWithoutAddressSaysSo() {
        WalletUtxoListItem item = new WalletUtxoListItem(new Utxo(TX_ID, 2, 10_000L, "", 12, false));

        assertThat(item.getAddress()).isEqualTo("Non-standard output");
        assertThat(item.isAddressKnown()).isFalse();
        assertThat(new WalletUtxoListItem(new Utxo(TX_ID, 2, 10_000L, ADDRESS, 12, false)).isAddressKnown()).isTrue();
    }

    @Test
    void theAmountIsShownInBtcAndTheOutputAsTxIdAndIndex() {
        WalletUtxoListItem item = new WalletUtxoListItem(new Utxo(TX_ID, 1, 750_000L, ADDRESS, 0, false));

        assertThat(item.getAmountAsString()).isEqualTo("0.00750000");
        assertThat(item.getOutput()).isEqualTo(TX_ID + ":1");
        assertThat(item.getNumConfirmationsAsString()).isEqualTo("0");
    }

    @Test
    void theOrderIsAddressThenTxIdThenOutputIndex() {
        WalletUtxoListItem b10 = item("b", "t1", 0);
        WalletUtxoListItem a21 = item("a", "t2", 1);
        WalletUtxoListItem a12 = item("a", "t1", 2);
        WalletUtxoListItem a10 = item("a", "t1", 0);
        List<WalletUtxoListItem> items = new ArrayList<>(List.of(b10, a21, a12, a10));

        items.sort(WalletUtxoListItem.ORDER);

        assertThat(items).containsExactly(a10, a12, a21, b10);
    }

    private static WalletUtxoListItem item(String address, String txId, int vout) {
        return new WalletUtxoListItem(new Utxo(txId, vout, 1000L, address, 1, false));
    }
}

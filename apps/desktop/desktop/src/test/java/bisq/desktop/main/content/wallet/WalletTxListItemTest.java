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
import bisq.wallet.vo.Transaction;
import bisq.wallet.vo.TransactionOutput;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.Date;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class WalletTxListItemTest {
    private static final String OWN = "bcrt1qown";
    private static final String CHANGE = "bcrt1qchange";
    private static final String RECIPIENT = "bcrt1qrecipient";

    @BeforeAll
    static void setUp() {
        Res.setAndApplyLanguageTag("en");
    }

    @Test
    void anIncomingPaymentShowsTheOwnAddressItPaidTo() {
        WalletTxListItem item = new WalletTxListItem(transaction(true, 1_700_000_000L,
                output(RECIPIENT, false), output(OWN, true)));

        assertEquals(OWN, item.getDestinationAddress());
        assertEquals(Res.get("wallet.txs.type.received"), item.getType());
    }

    @Test
    void aSendShowsTheRecipientAndNotTheChange() {
        WalletTxListItem item = new WalletTxListItem(transaction(false, 1_700_000_000L,
                output(CHANGE, true), output(RECIPIENT, false)));

        assertEquals(RECIPIENT, item.getDestinationAddress());
        assertEquals(Res.get("wallet.txs.type.sent"), item.getType());
    }

    @Test
    void aSendToAnOwnAddressShowsThatAddress() {
        WalletTxListItem item = new WalletTxListItem(transaction(false, 1_700_000_000L, output(OWN, true)));

        assertEquals(OWN, item.getDestinationAddress());
    }

    @Test
    void aTransactionWithoutOutputsHasNoDestination() {
        WalletTxListItem item = new WalletTxListItem(transaction(false, 1_700_000_000L));

        assertEquals("", item.getDestinationAddress());
    }

    @Test
    void anUnconfirmedTransactionWithoutADateSaysSoAndSortsAsNewest() {
        WalletTxListItem unconfirmed = new WalletTxListItem(transaction(true, 0L, output(OWN, true)));
        WalletTxListItem confirmed = new WalletTxListItem(transaction(true, 1_700_000_000L, output(OWN, true)));

        assertEquals(Res.get("wallet.txs.unconfirmed"), unconfirmed.getDateTimeString());
        assertEquals(Res.get("wallet.txs.unconfirmed"), unconfirmed.getDateString());
        assertEquals("", unconfirmed.getTimeString());
        assertEquals(WalletTxListItem.UNCONFIRMED_DATE, unconfirmed.getDate());
        assertTrue(unconfirmed.getDate() > confirmed.getDate());
    }

    @Test
    void onlyASendWithoutAConfirmationCanBeBroadcastAgain() {
        assertTrue(new WalletTxListItem(transaction(false, 0L, output(RECIPIENT, false))).isRebroadcastable());
        assertFalse(new WalletTxListItem(transaction(false, 1_700_000_000L, output(RECIPIENT, false))).isRebroadcastable());
        assertFalse(new WalletTxListItem(transaction(true, 0L, output(OWN, true))).isRebroadcastable());
    }

    @Test
    void noTradeIsNamedWhileTransactionsAreNotLinkedToTrades() {
        WalletTxListItem item = new WalletTxListItem(transaction(true, 1_700_000_000L, output(OWN, true)));

        assertEquals("", item.getTrade());
    }

    private static TransactionOutput output(String address, boolean mine) {
        return new TransactionOutput(1000, address, new byte[0], mine);
    }

    private static Transaction transaction(boolean incoming, long dateInSeconds, TransactionOutput... outputs) {
        return new Transaction("txid", List.of(), List.of(outputs), 0, 0, new Date(dateInSeconds * 1000),
                dateInSeconds == 0 ? 0 : 3, 1000, incoming);
    }
}

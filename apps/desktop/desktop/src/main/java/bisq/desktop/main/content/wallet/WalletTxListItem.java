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

import bisq.common.monetary.Coin;
import bisq.desktop.components.table.DateTableItem;
import bisq.i18n.Res;
import bisq.presentation.formatters.AmountFormatter;
import bisq.presentation.formatters.DateFormatter;
import bisq.wallet.vo.Transaction;
import bisq.wallet.vo.TransactionOutput;
import lombok.EqualsAndHashCode;
import lombok.Getter;
import lombok.extern.slf4j.Slf4j;

import java.util.List;
import java.util.function.Predicate;

@Slf4j
@Getter
@EqualsAndHashCode(onlyExplicitlyIncluded = true)
public final class WalletTxListItem implements DateTableItem {
    // The sort key of a transaction without a block, so that it sorts as the newest. It is no point in time; the
    // date strings say "Unconfirmed" instead.
    public static final long UNCONFIRMED_DATE = Long.MAX_VALUE;

    @EqualsAndHashCode.Include
    private final Transaction transaction;

    private final long date;
    private final String dateTimeString, dateString, timeString, txId, amountAsString, numConfirmationsAsString,
            trade, type, destinationAddress;
    private final Coin amount;
    private final int numConfirmations;
    // A send without a confirmation may not have reached the network, for example after a failed broadcast.
    // Broadcasting it again is harmless while it is in the mempool.
    private final boolean rebroadcastable;

    public WalletTxListItem(Transaction transaction) {
        this.transaction = transaction;

        // The daemon sends no date for a transaction which is not in a block yet. Such a transaction is the newest.
        long transactionDate = transaction.getDate().getTime();
        if (transactionDate > 0) {
            date = transactionDate;
            dateTimeString = DateFormatter.formatDateTimeNoSeconds(date);
            dateString = DateFormatter.formatDate(date);
            timeString = DateFormatter.formatTime(date);
        } else {
            date = UNCONFIRMED_DATE;
            dateTimeString = Res.get("wallet.txs.unconfirmed");
            dateString = dateTimeString;
            timeString = "";
        }
        txId = transaction.getTxId();
        amount = Coin.asBtcFromValue(transaction.getAmount());
        amountAsString = AmountFormatter.formatBaseAmount(amount);
        numConfirmations = transaction.getNumConfirmations();
        numConfirmationsAsString = String.valueOf(numConfirmations);

        // Transactions are not linked to trades yet
        trade = "";
        type = Res.get(transaction.isIncoming() ? "wallet.txs.type.received" : "wallet.txs.type.sent");
        destinationAddress = destinationOf(transaction);
        rebroadcastable = !transaction.isIncoming() && numConfirmations == 0;
    }

    // A payment we received shows our address it paid to, a send shows the recipient rather than our change. A send to
    // one of our own addresses has only our outputs and shows the first one.
    private static String destinationOf(Transaction transaction) {
        List<TransactionOutput> outputs = transaction.getOutputs();
        Predicate<TransactionOutput> destination = transaction.isIncoming()
                ? TransactionOutput::isMine
                : output -> !output.isMine();
        return outputs.stream()
                .filter(destination)
                .findFirst()
                .or(() -> outputs.stream().findFirst())
                .map(TransactionOutput::getAddress)
                .orElse("");
    }
}

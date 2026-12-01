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

package bisq.trade.mu_sig;

import java.util.List;
import java.util.Optional;
import java.util.regex.Pattern;

import static com.google.common.base.Preconditions.checkArgument;
import static com.google.common.base.Preconditions.checkNotNull;

/**
 * The DepositTx as the daemon's chain watch sees it (SubscribeTradeChainStatus, bisq-musig ADR-0005 D5).
 *
 * @param txId              The txid in the hex of block explorers
 * @param confirmations     0 while the DepositTx is in no block of the scanned chain
 * @param tipHeight         The height of the daemon's chain tip
 * @param alerts            The daemon's alerts of the trade, such as an unknown spend, a conflicted deposit or a
 *                          Warning of the peer which the daemon does not answer; repeated in every snapshot while the
 *                          cause lasts
 * @param depositConflicted Whether a confirmed tx spends an input of the DepositTx (spend class DepositConflicted)
 * @param warningTxConfirmations The confirmations of the Warning Tx of either trader (spend class Warning(Buyer) or
 *                               Warning(Seller)), 0 while none is in a block
 */
public record MuSigDepositTxStatus(String txId,
                                   int confirmations,
                                   int tipHeight,
                                   List<String> alerts,
                                   boolean depositConflicted,
                                   int warningTxConfirmations) {
    private static final Pattern TX_ID = Pattern.compile("[0-9a-f]{64}");

    public MuSigDepositTxStatus {
        checkArgument(isTxId(txId), "Invalid txid");
        checkArgument(confirmations >= 0 && tipHeight >= 0, "Negative chain values");
        // A tx with more confirmations than blocks up to the tip is no chain fact
        checkArgument(warningTxConfirmations >= 0 && warningTxConfirmations <= tipHeight,
                "Invalid confirmations of the Warning Tx");
        alerts = List.copyOf(checkNotNull(alerts, "alerts must not be null"));
    }

    public MuSigDepositTxStatus(String txId, int confirmations, int tipHeight) {
        this(txId, confirmations, tipHeight, List.of(), false);
    }

    public MuSigDepositTxStatus(String txId,
                                int confirmations,
                                int tipHeight,
                                List<String> alerts,
                                boolean depositConflicted) {
        this(txId, confirmations, tipHeight, alerts, depositConflicted, 0);
    }

    /**
     * The height of the block of the confirmed Warning Tx, h_W, from which its Redirect and Claim locks count
     * (MuSigTimelocks). Empty while no Warning Tx is in a block.
     */
    public Optional<Integer> findWarningTxHeight() {
        return warningTxConfirmations >= 1
                ? Optional.of(tipHeight - warningTxConfirmations + 1)
                : Optional.empty();
    }

    public static boolean isTxId(String txId) {
        return txId != null && TX_ID.matcher(txId).matches();
    }

    /**
     * Whether the DepositTx is in a block of the scanned chain. The trade moves on from the first confirmation
     * (ADR-0005) only if the snapshot does not also report a conflicted deposit input (deposit-confirmation.md rule 8),
     * which this method does not read.
     */
    public boolean isConfirmed() {
        return confirmations >= 1;
    }

    /**
     * Whether the daemon reports something about the trade's outputs which needs the attention of the user.
     */
    public boolean hasChainAlert() {
        return depositConflicted || !alerts.isEmpty();
    }
}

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

package bisq.trade.mu_sig.messages.network.handler;

import bisq.burningman.mu_sig.BurningmanSnapshot;
import bisq.trade.mu_sig.DelayedPayoutTxReceiverService;
import bisq.trade.mu_sig.MuSigTrade;
import bisq.trade.protobuf.ReceiverAddressAndAmount;

public class PartialSignaturesRequestUtil {
    /**
     * The Redirect receivers from the burningman snapshot the trade fixed at take time, so that both
     * traders pay the same list however the oracle data changed since (bisq-musig ADR-0007 D5). The fee rate is
     * the agreed prepared tx rate, which both traders hold.
     *
     * @throws IllegalStateException if the trade holds no snapshot
     */
    public static Iterable<ReceiverAddressAndAmount> getBurningMenDPTReceivers(MuSigTrade trade,
                                                                               long redirectionAmountMsat,
                                                                               long preparedTxFeeRate) {
        BurningmanSnapshot snapshot = trade.getBurningmanSnapshot()
                .orElseThrow(() -> new IllegalStateException("The trade holds no burningman snapshot. tradeId=" + trade.getId()));
        return DelayedPayoutTxReceiverService.computeReceivers(snapshot.getReceivers(), redirectionAmountMsat,
                preparedTxFeeRate);
    }
}

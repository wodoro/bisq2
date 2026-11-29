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

package bisq.trade.mu_sig.protocol;

import bisq.trade.mu_sig.messages.network.PaymentInitiatedMessage_E;
import bisq.trade.protocol.messages.TradeMessage;

import java.util.Set;

/**
 * The messages of the peer which a restriction or a ban holds in the event queue of a committed trade beyond the order
 * of the protocol (docs/specifications/trade/trade-restrictions.md rule 1c).
 *
 * @param cause The hold which is named: a ban over a restriction
 * @param types The types of the messages which the named hold holds. A message which only the other hold holds runs
 *              at the end of that one, so the named hold does not claim it
 */
public record MuSigHeldPeerMessages(MuSigHeldPeerMessageCause cause, Set<Class<? extends TradeMessage>> types) {
    public MuSigHeldPeerMessages {
        types = Set.copyOf(types);
    }

    /**
     * Whether the named hold holds the buyer's payment report, for which the seller's step still waits.
     */
    public boolean holdsPaymentReport() {
        return types.contains(PaymentInitiatedMessage_E.class);
    }
}

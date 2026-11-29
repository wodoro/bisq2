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

import bisq.common.fsm.Event;
import bisq.common.fsm.Transition;
import bisq.trade.mu_sig.handler.MuSigStoreOnlyHandler;
import bisq.trade.mu_sig.messages.network.MuSigReportErrorMessage;

import java.util.Optional;

/**
 * What a trade restriction does with a peer's message of a committed trade (docs/specifications/trade/
 * trade-restrictions.md rule 1a). The class follows from the message type and the transition which the message
 * takes from the current state, so a new type or a new transition is held unless it is shown to only store: an
 * internal transition whose handler is a {@link MuSigStoreOnlyHandler}, or an internal transition without a handler.
 * The Fsm applies the latter by taking the message off the queue, so it calls no daemon, moves no state and sends
 * nothing; holding it would only keep the message queued.
 */
public enum MuSigRestrictedMessageClass {
    // An internal transition whose handler only stores, or which has no handler and so only takes the message
    APPLIED,
    // Kept in the event queue, one per type, and applied when the restriction ends
    HELD,
    // A peer's error report carries nothing which the trade needs past the commit point
    DROPPED;

    static MuSigRestrictedMessageClass of(Class<? extends Event> type, Optional<Transition> fromCurrentState) {
        if (type == MuSigReportErrorMessage.class) {
            return DROPPED;
        }
        boolean onlyStores = fromCurrentState
                .filter(Transition::isInternal)
                .filter(transition -> transition.getEventHandlerClass()
                        .map(MuSigStoreOnlyHandler.class::isAssignableFrom)
                        .orElse(true))
                .isPresent();
        return onlyStores ? APPLIED : HELD;
    }
}

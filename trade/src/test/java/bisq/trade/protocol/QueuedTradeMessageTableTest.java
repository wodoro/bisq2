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

package bisq.trade.protocol;

import bisq.common.fsm.Event;
import bisq.common.fsm.State;
import bisq.common.fsm.Transition;
import bisq.trade.protocol.messages.TradeMessage;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Fsm.handle sets the new state before the applied event leaves the queue, so a write of a trade can store the new
 * state with the applied trade message still queued and its type not recorded (FsmModel.snapshot). After a restart
 * that message is stale: it must never be applied again. That holds as long as no state which the trade can reach from
 * the target of the message's state-changing transition, the target included, has a transition for the message's type.
 * A final target clears the queue. A transition which breaks this rule needs another write order or a decision
 * (docs/specifications/trade/queued-trade-messages.md, "State and event queue of one write").
 */
class QueuedTradeMessageTableTest {
    static Stream<TradeProtocolTables.Table> tables() {
        return TradeProtocolTables.all();
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("tables")
    void noTradeMessageCanBeAppliedAgainFromTheTargetOfItsStateChangingTransition(TradeProtocolTables.Table table) {
        List<String> violations = new ArrayList<>();
        int checked = 0;
        for (Transition transition : table.transitions()) {
            Class<? extends Event> eventClass = transition.getEventClass();
            State target = transition.getTargetState().orElse(null);
            if (transition.isInternal() || !TradeMessage.class.isAssignableFrom(eventClass) || target.isFinalState()) {
                continue;
            }
            checked++;
            for (State reachable : table.reachableFrom(target)) {
                if (table.hasTransitionFrom(reachable, eventClass)) {
                    violations.add(eventClass.getSimpleName() + " from " + table.sourcesOf(transition) + " to "
                            + target + " can be applied again in " + reachable);
                }
            }
        }

        assertThat(checked).as("state-changing transitions of trade messages to a non-final state").isPositive();
        assertThat(violations).isEmpty();
    }
}

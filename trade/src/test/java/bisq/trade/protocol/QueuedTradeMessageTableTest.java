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
import bisq.trade.mu_sig.messages.network.SendAccountPayloadMessage;
import bisq.trade.mu_sig.messages.network.handler.taker.SendAccountPayloadMessage_AfterDepositConfirmationHandler;
import bisq.trade.mu_sig.protocol.MuSigBuyerAsTakerProtocol;
import bisq.trade.mu_sig.protocol.MuSigSellerAsTakerProtocol;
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
 * <p>
 * The one decided exception: the MuSig taker takes the maker's account data early, with a change of the state, and
 * late, from DEPOSIT_TX_CONFIRMED on, with an internal transition whose handler keeps the first valid data
 * (deposit-confirmation.md rule 8). A stale copy which the late handler applies again changes nothing
 * (MuSigAccountPayloadExchangeTest).
 */
class QueuedTradeMessageTableTest {
    private static final Class<? extends Event> LATE_ACCOUNT_DATA = SendAccountPayloadMessage.class;
    private static final Class<?> LATE_ACCOUNT_DATA_HANDLER =
            SendAccountPayloadMessage_AfterDepositConfirmationHandler.class;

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
                if (table.hasTransitionFrom(reachable, eventClass)
                        && !isLateAccountData(table, reachable, eventClass)) {
                    violations.add(eventClass.getSimpleName() + " from " + table.sourcesOf(transition) + " to "
                            + target + " can be applied again in " + reachable);
                }
            }
        }

        assertThat(checked).as("state-changing transitions of trade messages to a non-final state").isPositive();
        assertThat(violations).isEmpty();
    }

    // The exception must stay in use and narrow: in both MuSig taker tables, the early transition of the maker's
    // account data reaches states with the late handler, and only there
    @ParameterizedTest(name = "{0}")
    @MethodSource("takerTables")
    void theLateAccountDataIsTheOnlyExceptionAndIsInUse(TradeProtocolTables.Table table) {
        Transition early = table.transitions().stream()
                .filter(transition -> transition.getEventClass() == LATE_ACCOUNT_DATA && !transition.isInternal())
                .findFirst()
                .orElseThrow();
        State target = early.getTargetState().orElseThrow();

        long exempted = table.reachableFrom(target).stream()
                .filter(reachable -> isLateAccountData(table, reachable, LATE_ACCOUNT_DATA))
                .count();

        assertThat(exempted).isPositive();
    }

    static Stream<TradeProtocolTables.Table> takerTables() {
        return TradeProtocolTables.muSig().stream()
                .filter(table -> table.name().equals(MuSigBuyerAsTakerProtocol.class.getSimpleName())
                        || table.name().equals(MuSigSellerAsTakerProtocol.class.getSimpleName()));
    }

    // Every transition of the type from the state is internal and runs the late handler
    private static boolean isLateAccountData(TradeProtocolTables.Table table,
                                             State state,
                                             Class<? extends Event> eventClass) {
        if (eventClass != LATE_ACCOUNT_DATA) {
            return false;
        }
        List<Transition> fromState = table.transitions().stream()
                .filter(transition -> transition.getEventClass() == eventClass)
                .filter(transition -> table.sourcesOf(transition).contains(state))
                .toList();
        return !fromState.isEmpty() && fromState.stream().allMatch(transition -> transition.isInternal()
                && transition.getEventHandlerClass().filter(LATE_ACCOUNT_DATA_HANDLER::equals).isPresent());
    }
}

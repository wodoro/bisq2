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
import bisq.trade.mu_sig.messages.network.SendAccountPayloadAndDepositTxMessage;
import bisq.trade.mu_sig.messages.network.SendAccountPayloadMessage;
import bisq.trade.mu_sig.messages.network.handler.maker.SendAccountPayloadAndDepositTxMessage_AfterDepositConfirmationHandler;
import bisq.trade.mu_sig.messages.network.handler.taker.SendAccountPayloadMessage_AfterDepositConfirmationHandler;
import bisq.trade.mu_sig.protocol.MuSigBuyerAsMakerProtocol;
import bisq.trade.mu_sig.protocol.MuSigBuyerAsTakerProtocol;
import bisq.trade.mu_sig.protocol.MuSigSellerAsMakerProtocol;
import bisq.trade.mu_sig.protocol.MuSigSellerAsTakerProtocol;
import bisq.trade.protocol.messages.TradeMessage;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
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
 * The two decided exceptions are the account data of the MuSig traders, each in the tables of its receiver. The taker
 * takes the maker's data early, with a change of the state, and late, from DEPOSIT_TX_CONFIRMED on, with an internal
 * transition (deposit-confirmation.md rule 8). The maker takes the taker's data in its setup, with a change of the
 * state, and from DEPOSIT_TX_CONFIRMED on with an internal transition (rule 8b). Both late handlers keep the first
 * valid data, so a stale copy which they apply again changes nothing (MuSigAccountPayloadExchangeTest).
 */
class QueuedTradeMessageTableTest {
    private record LateAccountData(Class<? extends Event> eventClass, Class<?> handlerClass) {
    }

    private static final LateAccountData OF_THE_MAKER = new LateAccountData(SendAccountPayloadMessage.class,
            SendAccountPayloadMessage_AfterDepositConfirmationHandler.class);
    private static final LateAccountData OF_THE_TAKER = new LateAccountData(SendAccountPayloadAndDepositTxMessage.class,
            SendAccountPayloadAndDepositTxMessage_AfterDepositConfirmationHandler.class);
    private static final Map<String, LateAccountData> EXCEPTION_BY_TABLE = Map.of(
            MuSigBuyerAsTakerProtocol.class.getSimpleName(), OF_THE_MAKER,
            MuSigSellerAsTakerProtocol.class.getSimpleName(), OF_THE_MAKER,
            MuSigBuyerAsMakerProtocol.class.getSimpleName(), OF_THE_TAKER,
            MuSigSellerAsMakerProtocol.class.getSimpleName(), OF_THE_TAKER);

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

    // The exceptions must stay in use and narrow: in each MuSig table, the early transition of the account data reaches
    // states with the late handler of its receiver, and only there
    @ParameterizedTest(name = "{0}")
    @MethodSource("muSigTables")
    void theLateAccountDataIsTheOnlyExceptionOfItsTableAndIsInUse(TradeProtocolTables.Table table) {
        Class<? extends Event> lateAccountData = EXCEPTION_BY_TABLE.get(table.name()).eventClass();
        Transition early = table.transitions().stream()
                .filter(transition -> transition.getEventClass() == lateAccountData && !transition.isInternal())
                .findFirst()
                .orElseThrow();
        State target = early.getTargetState().orElseThrow();

        long exempted = table.reachableFrom(target).stream()
                .filter(reachable -> isLateAccountData(table, reachable, lateAccountData))
                .count();

        assertThat(exempted).isPositive();
    }

    static Stream<TradeProtocolTables.Table> muSigTables() {
        return TradeProtocolTables.muSig().stream();
    }

    // Every transition of the type of this table from the state is internal and runs the late handler
    private static boolean isLateAccountData(TradeProtocolTables.Table table,
                                             State state,
                                             Class<? extends Event> eventClass) {
        LateAccountData exception = EXCEPTION_BY_TABLE.get(table.name());
        if (exception == null || eventClass != exception.eventClass()) {
            return false;
        }
        List<Transition> fromState = table.transitions().stream()
                .filter(transition -> transition.getEventClass() == eventClass)
                .filter(transition -> table.sourcesOf(transition).contains(state))
                .toList();
        return !fromState.isEmpty() && fromState.stream().allMatch(transition -> transition.isInternal()
                && transition.getEventHandlerClass().filter(exception.handlerClass()::equals).isPresent());
    }
}

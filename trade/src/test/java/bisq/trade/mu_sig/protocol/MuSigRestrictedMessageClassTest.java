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
import bisq.common.fsm.State;
import bisq.common.fsm.Transition;
import bisq.trade.mu_sig.handler.MuSigDaemonStep;
import bisq.trade.mu_sig.handler.MuSigStoreOnlyHandler;
import bisq.trade.mu_sig.messages.network.CooperativeClosureMessage_G;
import bisq.trade.mu_sig.messages.network.MuSigCustomPayoutPsbtMessage;
import bisq.trade.mu_sig.messages.network.MuSigMediationResultRejectionMessage;
import bisq.trade.mu_sig.messages.network.MuSigReportErrorMessage;
import bisq.trade.mu_sig.messages.network.MuSigTradeMessage;
import bisq.trade.mu_sig.messages.network.PaymentInitiatedMessage_E;
import bisq.trade.mu_sig.messages.network.PaymentReceivedMessage_F;
import bisq.trade.mu_sig.messages.network.SendAccountPayloadAndDepositTxMessage;
import bisq.trade.mu_sig.messages.network.SendAccountPayloadMessage;
import bisq.trade.mu_sig.messages.network.SetupTradeMessage_A;
import bisq.trade.mu_sig.messages.network.SetupTradeMessage_B;
import bisq.trade.mu_sig.messages.network.SetupTradeMessage_C;
import bisq.trade.mu_sig.messages.network.SetupTradeMessage_D;
import bisq.trade.mu_sig.messages.network.handler.MuSigCustomPayoutPsbtMessageHandler;
import bisq.trade.mu_sig.messages.network.handler.MuSigMediationResultRejectionMessageHandler;
import bisq.trade.mu_sig.messages.network.handler.maker.SendAccountPayloadAndDepositTxMessage_AfterDepositConfirmationHandler;
import bisq.trade.mu_sig.messages.network.handler.taker.SendAccountPayloadMessage_AfterDepositConfirmationHandler;
import bisq.trade.protocol.TradeProtocolTables;
import bisq.trade.protocol.handler.TradeMessageSender;
import bisq.trade.protocol.messages.TradeMessage;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import java.io.IOException;
import java.lang.reflect.Modifier;
import java.net.URISyntaxException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.BiPredicate;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The classes of a peer's message of a committed trade while trading is restricted
 * (docs/specifications/trade/trade-restrictions.md rule 1a): every MuSig trade message type has exactly one
 * rule, in every state of the receiver's role, and a type which no rule names is held. The rule of each type is
 * written here on its own, not derived from the code: the late account data of each trader is applied from the
 * receiver's confirmation on, the two settlement messages wherever the role takes them, a peer's error report is
 * dropped, and every other message is held.
 */
class MuSigRestrictedMessageClassTest {
    private static final Set<Class<?>> STORE_ONLY_HANDLERS = Set.of(
            SendAccountPayloadMessage_AfterDepositConfirmationHandler.class,
            SendAccountPayloadAndDepositTxMessage_AfterDepositConfirmationHandler.class,
            MuSigCustomPayoutPsbtMessageHandler.class,
            MuSigMediationResultRejectionMessageHandler.class);

    // The rule of each MuSig trade message type: the expected class in a committed open state of a table
    private static final Map<Class<? extends MuSigTradeMessage>, BiPredicate<TradeProtocolTables.Table, State>>
            APPLIED_WHEN = Map.ofEntries(
            Map.entry(SetupTradeMessage_A.class, MuSigRestrictedMessageClassTest::never),
            Map.entry(SetupTradeMessage_B.class, MuSigRestrictedMessageClassTest::never),
            Map.entry(SetupTradeMessage_C.class, MuSigRestrictedMessageClassTest::never),
            Map.entry(SetupTradeMessage_D.class, MuSigRestrictedMessageClassTest::never),
            Map.entry(PaymentInitiatedMessage_E.class, MuSigRestrictedMessageClassTest::never),
            Map.entry(PaymentReceivedMessage_F.class, MuSigRestrictedMessageClassTest::never),
            Map.entry(CooperativeClosureMessage_G.class, MuSigRestrictedMessageClassTest::never),
            Map.entry(SendAccountPayloadMessage.class, MuSigRestrictedMessageClassTest::fromTheConfirmationOn),
            Map.entry(SendAccountPayloadAndDepositTxMessage.class,
                    MuSigRestrictedMessageClassTest::fromTheConfirmationOn),
            Map.entry(MuSigCustomPayoutPsbtMessage.class, MuSigRestrictedMessageClassTest::whereTheRoleTakesThePsbt),
            Map.entry(MuSigMediationResultRejectionMessage.class,
                    MuSigRestrictedMessageClassTest::whereTheRoleTakesTheRejection),
            Map.entry(MuSigReportErrorMessage.class, MuSigRestrictedMessageClassTest::never));

    // The events of the tables which no peer sends. The trade service decides on them while trading is restricted:
    // it refuses a user action, follows a closure or a timeout after the restriction, and lets a chain fact and the
    // own steps of the protocol run
    private static final Set<String> NOT_FROM_THE_PEER = Set.of(
            "DepositTxConfirmedEvent", "PublishDepositTxEvent", "MuSigTakeOfferEvent", "PaymentInitiatedEvent",
            "PaymentReceiptConfirmedEvent", "MediationResultAcceptedEvent", "MediationResultRejectedEvent",
            "CustomPayoutFinalizationEvent", "CustomPayoutClosedEvent", "BuyersCloseTradeTimeoutEvent",
            "SellersCloseTradeTimeoutEvent", "PublishOwnWarningTxEvent", "OwnWarningTxPostedEvent",
            "PeersWarningTxSeenEvent", "OwnRedirectClosedEvent", "PeersRedirectClosedEvent", "OwnClaimClosedEvent",
            "PeersClaimClosedEvent", "PenaltyClosedEvent", "MuSigPeerErrorReportAfterMarkerEvent", "FsmErrorEvent");

    static Stream<TradeProtocolTables.Table> tables() {
        return TradeProtocolTables.muSig().stream();
    }

    @Test
    void everyMuSigTradeMessageTypeHasARule() {
        List<Class<?>> types = classesOfTheModule().stream()
                .filter(MuSigTradeMessage.class::isAssignableFrom)
                .filter(type -> !Modifier.isAbstract(type.getModifiers()))
                .toList();

        assertThat(types).isNotEmpty();
        assertThat(types).allSatisfy(type -> assertThat(APPLIED_WHEN).as(type.getSimpleName()).containsKey(
                type.asSubclass(MuSigTradeMessage.class)));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("tables")
    void everyEventOfATableIsAPeerMessageWithARuleOrIsNotFromThePeer(TradeProtocolTables.Table table) {
        for (Class<? extends Event> type : table.eventTypes()) {
            boolean isPeerMessage = TradeMessage.class.isAssignableFrom(type);
            assertThat(isPeerMessage && APPLIED_WHEN.containsKey(type)
                    || !isPeerMessage && NOT_FROM_THE_PEER.contains(type.getSimpleName()))
                    .as(type.getSimpleName())
                    .isTrue();
        }
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("tables")
    void everyPeerMessageHasTheClassOfItsRuleInEveryCommittedState(TradeProtocolTables.Table table) {
        List<String> violations = new ArrayList<>();
        int checked = 0;
        for (State state : committedOpenStates()) {
            for (Class<? extends Event> type : table.eventTypes()) {
                if (!TradeMessage.class.isAssignableFrom(type)) {
                    continue;
                }
                MuSigRestrictedMessageClass expected = type == MuSigReportErrorMessage.class
                        ? MuSigRestrictedMessageClass.DROPPED
                        : APPLIED_WHEN.get(type).test(table, state)
                        ? MuSigRestrictedMessageClass.APPLIED
                        : MuSigRestrictedMessageClass.HELD;
                MuSigRestrictedMessageClass actual = MuSigRestrictedMessageClass.of(type,
                        transitionFrom(table, state, type));
                checked++;
                if (actual != expected) {
                    violations.add(type.getSimpleName() + " in " + state + ": " + actual + ", expected " + expected);
                }
            }
        }

        assertThat(checked).isPositive();
        assertThat(violations).isEmpty();
    }

    // The gate classifies a peer message by the transition which the Fsm applies from the current state. A type with
    // a transition from any state beside one from that state would give the Fsm two candidates, and the class could
    // follow the other one than the one which runs. The Fsm refuses two transitions of one state and type, so without
    // a transition from any state the lookup is unique and this table test checks the transition which runs
    @ParameterizedTest(name = "{0}")
    @MethodSource("tables")
    void noPeerMessageHasATransitionFromAnyState(TradeProtocolTables.Table table) {
        assertThat(table.transitions())
                .filteredOn(transition -> TradeMessage.class.isAssignableFrom(transition.getEventClass()))
                .isNotEmpty()
                .allSatisfy(transition -> assertThat(transition.getSourceStates())
                        .as(transition.getEventClass().getSimpleName())
                        .noneMatch(State::isAnyState));
    }

    // A new type, or a new transition of a type, runs under a restriction only once it is shown to only store (or to
    // run no handler, see the test below)
    @Test
    void aTypeWhichNoRuleNamesIsHeld() {
        TradeProtocolTables.Table table = TradeProtocolTables.muSig(MuSigSellerAsMakerProtocol.class);
        Optional<Transition> stateChanging = transitionFrom(table, MuSigTradeState.DEPOSIT_TX_CONFIRMED,
                PaymentInitiatedMessage_E.class);
        Optional<Transition> internalWithAHandlerWhichDoesMore = transitionFrom(table,
                MuSigTradeState.DEPOSIT_TX_CONFIRMED, MuSigReportErrorMessage.class);
        assertThat(stateChanging).isPresent();
        assertThat(internalWithAHandlerWhichDoesMore).hasValueSatisfying(transition ->
                assertThat(transition.isInternal()).isTrue());

        assertThat(MuSigRestrictedMessageClass.of(UnknownMessage.class, Optional.empty()))
                .isEqualTo(MuSigRestrictedMessageClass.HELD);
        assertThat(MuSigRestrictedMessageClass.of(UnknownMessage.class, stateChanging))
                .isEqualTo(MuSigRestrictedMessageClass.HELD);
        assertThat(MuSigRestrictedMessageClass.of(UnknownMessage.class, internalWithAHandlerWhichDoesMore))
                .isEqualTo(MuSigRestrictedMessageClass.HELD);
    }

    // An internal transition without a handler only takes the message, whatever its type, so it is applied: the
    // seller drops a late PSBT from its receipt confirmation on this way
    @Test
    void anInternalTransitionWithoutAHandlerIsAppliedForAnyType() {
        TradeProtocolTables.Table table = TradeProtocolTables.muSig(MuSigSellerAsMakerProtocol.class);
        Optional<Transition> withoutAHandler = transitionFrom(table, MuSigTradeState.SELLER_CONFIRMED_PAYMENT_RECEIPT,
                MuSigCustomPayoutPsbtMessage.class);
        assertThat(withoutAHandler).hasValueSatisfying(transition -> {
            assertThat(transition.isInternal()).isTrue();
            assertThat(transition.getEventHandlerClass()).isEmpty();
        });

        assertThat(MuSigRestrictedMessageClass.of(UnknownMessage.class, withoutAHandler))
                .isEqualTo(MuSigRestrictedMessageClass.APPLIED);
        assertThat(MuSigRestrictedMessageClass.of(MuSigCustomPayoutPsbtMessage.class, withoutAHandler))
                .isEqualTo(MuSigRestrictedMessageClass.APPLIED);
    }

    // A restriction cannot stop a store-only handler, so the marker stays on the handlers which the rules name. Each
    // calls no daemon, sends no trade message and keeps the state wherever a table runs it
    @Test
    void exactlyTheFourNamedHandlersAreStoreOnly() {
        Set<Class<?>> marked = classesOfTheModule().stream()
                .filter(MuSigStoreOnlyHandler.class::isAssignableFrom)
                .filter(type -> !type.isInterface())
                .collect(Collectors.toSet());

        assertThat(marked).containsExactlyInAnyOrderElementsOf(STORE_ONLY_HANDLERS);
        for (Class<?> handler : marked) {
            assertThat(MuSigDaemonStep.class.isAssignableFrom(handler)).as(handler.getSimpleName()).isFalse();
            assertThat(TradeMessageSender.class.isAssignableFrom(handler)).as(handler.getSimpleName()).isFalse();
        }
        List<Transition> runs = TradeProtocolTables.muSig().stream()
                .flatMap(table -> table.transitions().stream())
                .filter(transition -> transition.getEventHandlerClass().filter(marked::contains).isPresent())
                .toList();
        assertThat(runs).isNotEmpty().allSatisfy(transition -> assertThat(transition.isInternal())
                .as(transition.getEventClass().getSimpleName()).isTrue());
    }

    // The order in which the held messages run at the end of the restriction does not matter: past the commit point
    // no state takes two peer messages which move the state (the queue is a set without an order). Reports excluded,
    // they keep the state
    @ParameterizedTest(name = "{0}")
    @MethodSource("tables")
    void noCommittedStateTakesTwoPeerMessagesWhichMoveTheState(TradeProtocolTables.Table table) {
        List<String> violations = new ArrayList<>();
        for (State state : committedOpenStates()) {
            List<String> moving = table.transitions().stream()
                    .filter(transition -> !transition.isInternal())
                    .filter(transition -> TradeMessage.class.isAssignableFrom(transition.getEventClass()))
                    .filter(transition -> transition.getEventClass() != MuSigReportErrorMessage.class)
                    .filter(transition -> table.sourcesOf(transition).contains(state))
                    .map(transition -> transition.getEventClass().getSimpleName())
                    .toList();
            if (moving.size() > 1) {
                violations.add(state + ": " + moving);
            }
        }

        assertThat(violations).isEmpty();
    }

    private static boolean never(TradeProtocolTables.Table table, State state) {
        return false;
    }

    private static boolean fromTheConfirmationOn(TradeProtocolTables.Table table, State state) {
        return ((MuSigTradeState) state).isAfterDepositConfirmation();
    }

    private static boolean whereTheRoleTakesThePsbt(TradeProtocolTables.Table table, State state) {
        return table.hasTransitionFrom(state, MuSigCustomPayoutPsbtMessage.class);
    }

    private static boolean whereTheRoleTakesTheRejection(TradeProtocolTables.Table table, State state) {
        return table.hasTransitionFrom(state, MuSigMediationResultRejectionMessage.class);
    }

    // Past the commit point, and the two states in which the write-ahead marker commits the trade before its state
    private static Set<State> committedOpenStates() {
        Set<State> states = new LinkedHashSet<>(Arrays.asList(MuSigTradeState.nonFinalStates(true)));
        states.add(MuSigTradeState.MAKER_INITIALIZED_TRADE_AND_CREATED_NONCE_SHARES);
        states.add(MuSigTradeState.TAKER_CREATED_NONCE_SHARES_AND_PARTIAL_SIGNATURES);
        return states;
    }

    private static Optional<Transition> transitionFrom(TradeProtocolTables.Table table,
                                                       State state,
                                                       Class<? extends Event> type) {
        return table.transitions().stream()
                .filter(transition -> transition.getEventClass() == type)
                .filter(transition -> table.sourcesOf(transition).contains(state))
                .findFirst();
    }

    // The classes of the trade module which the test runtime loads from its build directory
    private static List<Class<?>> classesOfTheModule() {
        try {
            // The main classes, not the test classes, which have the same package directories
            Path classRoot = Paths.get(MuSigProtocol.class.getProtectionDomain().getCodeSource().getLocation().toURI());
            Path packageRoot = classRoot.resolve("bisq/trade");
            try (Stream<Path> files = Files.walk(packageRoot)) {
                return files.filter(file -> file.toString().endsWith(".class"))
                        .map(file -> classRoot.relativize(file).toString())
                        .map(name -> name.substring(0, name.length() - ".class".length()).replace('/', '.'))
                        .map(MuSigRestrictedMessageClassTest::load)
                        .toList();
            }
        } catch (IOException | URISyntaxException e) {
            throw new IllegalStateException(e);
        }
    }

    private static Class<?> load(String name) {
        try {
            return Class.forName(name, false, MuSigProtocol.class.getClassLoader());
        } catch (ClassNotFoundException e) {
            throw new IllegalStateException(e);
        }
    }

    private static final class UnknownMessage implements Event {
    }
}

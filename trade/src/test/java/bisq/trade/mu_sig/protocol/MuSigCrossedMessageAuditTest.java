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
import bisq.common.fsm.EventHandler;
import bisq.common.fsm.Fsm;
import bisq.common.fsm.FsmErrorEvent;
import bisq.common.fsm.FsmModel;
import bisq.common.fsm.State;
import bisq.trade.protocol.TradeProtocolTables;
import bisq.trade.protocol.TradeProtocolTables.StateAndType;
import bisq.trade.protocol.messages.TradeMessage;
import lombok.Getter;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A peer message without a transition from the current state waits in the persisted event queue until a later state
 * has one, or until a final state clears the queue. A message which crossed a decision of the trader (the reject of
 * a Bisq Easy trade which arrives after the trader's own cancel is the known case) can never apply and leaves the trade
 * waiting for nothing. The audit finds every such pair of a state and a message type in the MuSig tables which the
 * paths of a table allow: a state which a trade reaches without the message and in which the message is dead. It
 * reads the tables only, so it does not see which messages a peer sends on which path. Each pair must be on the
 * allowlist of its role with the reason why waiting is right there, or with the question which is open for the
 * maintainers, and the allowlist must not hold a pair which the tables no longer produce. A new pair needs a decision:
 * if the message can hold back a step which moves funds, the default stays fail closed (it waits) and the pair goes to
 * the maintainers.
 */
class MuSigCrossedMessageAuditTest {
    @Test
    void theAuditFindsTheCrossedMessageAndNotTheCopyOfAnAppliedOne() {
        TradeProtocolTables.Table table = new TradeProtocolTables.Table("synthetic",
                new SyntheticFsm().getTransitions(), List.of(Synthetic.values()));

        // Hello moved INIT to ACCEPTED, so a copy in ACCEPTED was applied before; in DECLINED it crossed the decline.
        // MEDIATED follows ACCEPTED, the state after Hello, but a trade also reaches it from INIT without Hello, so a
        // first Hello there crossed the mediation
        assertThat(table.findCrossedPairs(Synthetic.INIT, Message.class::isAssignableFrom))
                .containsExactlyInAnyOrder(new StateAndType(Synthetic.DECLINED, Hello.class),
                        new StateAndType(Synthetic.MEDIATED, Hello.class));
        assertThat(table.findLateInternalOnlyPairs(Synthetic.INIT, Message.class::isAssignableFrom))
                .containsExactlyInAnyOrder(new StateAndType(Synthetic.ACCEPTED, Note.class),
                        new StateAndType(Synthetic.DECLINED, Note.class),
                        new StateAndType(Synthetic.MEDIATED, Note.class));
        // The error transition from any state reaches only the final FAILED, which is no candidate and has no edge
        assertThat(table.reachableFrom(Synthetic.FAILED)).containsExactly(Synthetic.FAILED);
        assertThat(table.sourcesOf(FsmErrorEvent.class)).containsAll(List.of(Synthetic.values()));
    }

    static Stream<Arguments> muSigTables() {
        return TradeProtocolTables.muSig().stream().map(table -> Arguments.of(table.name(), table));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("muSigTables")
    void everyCrossedPeerMessageOfARoleIsOnItsAllowlist(String name, TradeProtocolTables.Table table) {
        Set<String> found = table.findCrossedPairs(MuSigTradeState.INIT, TradeMessage.class::isAssignableFrom)
                .stream()
                .map(StateAndType::toString)
                .collect(Collectors.toSet());

        assertThat(found)
                .as("The crossed pairs of %s. A new pair needs a decision: put it on the allowlist with the reason why "
                        + "waiting is right, or change the table. Remove a pair which the table no longer produces",
                        table.name())
                .containsExactlyInAnyOrderElementsOf(CROSSED.getOrDefault(table.name(), Map.of()).keySet());
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("muSigTables")
    void everyLatePeerMessageWithOnlyInternalTransitionsIsOnItsAllowlist(String name,
                                                                         TradeProtocolTables.Table table) {
        Set<String> found = table.findLateInternalOnlyPairs(MuSigTradeState.INIT, TradeMessage.class::isAssignableFrom)
                .stream()
                .map(StateAndType::toString)
                .collect(Collectors.toSet());

        assertThat(found)
                .as("The late messages with only internal transitions of %s. A new pair needs a decision: put it on "
                        + "the allowlist with the reason why waiting is right, or change the table. Remove a pair "
                        + "which the table no longer produces", table.name())
                .containsExactlyInAnyOrderElementsOf(LATE_INTERNAL_ONLY.getOrDefault(table.name(), Map.of()).keySet());
    }

    // An entry says why waiting is right and names the rule, or it is marked as open and names where the question is
    // recorded. An entry without a reference is a mistake of the list
    @Test
    void everyAllowlistEntryNamesItsRuleOrItsOpenQuestion() {
        Stream.concat(CROSSED.values().stream(), LATE_INTERNAL_ONLY.values().stream())
                .flatMap(entries -> entries.entrySet().stream())
                .forEach(entry -> assertThat(entry.getValue()).as(entry.getKey())
                        .matches("(open: )?[a-z][^(]+ \\([a-z-]+\\.md, [^)]+\\)"));
        Set<String> names = TradeProtocolTables.muSig().stream()
                .map(TradeProtocolTables.Table::name)
                .collect(Collectors.toSet());
        assertThat(names).containsAll(new HashSet<>(CROSSED.keySet()));
        assertThat(names).containsAll(new HashSet<>(LATE_INTERNAL_ONLY.keySet()));
    }

    // Found, not intended, and open for the maintainers: a maker which followed the Warning path before the taker's
    // message arrived never applies the message (MuSigAccountPayloadExchangeTest). The Warning path itself needs neither
    // the taker's account data nor its signed deposit PSBT. But a trader answers the payment details request of the
    // mediator and the arbitrator only with both account payloads (MuSigTradeDisputeService), and after a Redirect Tx
    // the maker gets its funds back only through arbitration. The entry keeps the behavior visible; it does not say
    // that the wait is right
    private static final String TAKERS_DEPOSIT_MESSAGE_ON_THE_WARNING_PATH =
            "open: the maker cannot answer the arbitrator without the taker's account data "
                    + "(deposit-confirmation.md, Residual risks)";
    // A seller leaves DEPOSIT_TX_CONFIRMED by its acceptance of the mediation result or for the Warning path before the
    // buyer's E arrives. E carries the buyer's partial signature of the swap input, for the SwapTx. A trade in
    // CUSTOM_PAYOUT_SIGNED ends by the custom payout, which needs the buyer's signature too, or on the Warning path. It
    // signs no SwapTx: musigd refuses it once it signed a custom payout, and a late confirmation of the receipt is an
    // internal transition without a handler. The Warning states have no transition which signs one, and musigd refuses
    // it there too
    private static final String E_AFTER_THE_CUSTOM_PAYOUT_SIGNATURE =
            "musigd signs no SwapTx after the custom payout (custom-payout-settlement.md, Rejection)";
    private static final String E_ON_THE_WARNING_PATH =
            "a trade on the Warning path ends on the chain, without the payment steps (step-failures.md, rule 13b)";
    private static final Map<String, String> MAKER_CROSSED = Map.of(
            "OWN_WARNING_TX_POSTED SendAccountPayloadAndDepositTxMessage", TAKERS_DEPOSIT_MESSAGE_ON_THE_WARNING_PATH,
            "PEERS_WARNING_TX_SEEN SendAccountPayloadAndDepositTxMessage", TAKERS_DEPOSIT_MESSAGE_ON_THE_WARNING_PATH);
    private static final Map<String, String> SELLER_CROSSED = Map.of(
            "CUSTOM_PAYOUT_SIGNED PaymentInitiatedMessage_E", E_AFTER_THE_CUSTOM_PAYOUT_SIGNATURE,
            "OWN_WARNING_TX_POSTED PaymentInitiatedMessage_E", E_ON_THE_WARNING_PATH,
            "PEERS_WARNING_TX_SEEN PaymentInitiatedMessage_E", E_ON_THE_WARNING_PATH);
    private static final Map<String, Map<String, String>> CROSSED = Map.of(
            "MuSigBuyerAsMakerProtocol", MAKER_CROSSED,
            "MuSigSellerAsMakerProtocol", Stream.concat(MAKER_CROSSED.entrySet().stream(),
                            SELLER_CROSSED.entrySet().stream())
                    .collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue)),
            "MuSigSellerAsTakerProtocol", SELLER_CROSSED);

    // On the Warning path the trader no longer signs or rejects the custom payout of the mediation (the acceptance has
    // no source there), so a late custom payout PSBT or rejection of the peer waits until musigd closes the trade from
    // the chain, and the final state clears the queue (queued-trade-messages.md rule 8). No funds step waits for it:
    // a custom payout which the peer finalized still closes the own Warning state (warning-path.md rule 5)
    private static final String CUSTOM_PAYOUT_ON_THE_WARNING_PATH =
            "the trader takes no custom payout step on the Warning path (queued-trade-messages.md, rule 8)";
    private static final Map<String, String> WARNING_PATH_LATE_SETTLEMENT = Map.of(
            "OWN_WARNING_TX_POSTED MuSigCustomPayoutPsbtMessage", CUSTOM_PAYOUT_ON_THE_WARNING_PATH,
            "PEERS_WARNING_TX_SEEN MuSigCustomPayoutPsbtMessage", CUSTOM_PAYOUT_ON_THE_WARNING_PATH,
            "OWN_WARNING_TX_POSTED MuSigMediationResultRejectionMessage", CUSTOM_PAYOUT_ON_THE_WARNING_PATH,
            "PEERS_WARNING_TX_SEEN MuSigMediationResultRejectionMessage", CUSTOM_PAYOUT_ON_THE_WARNING_PATH);
    private static final Map<String, Map<String, String>> LATE_INTERNAL_ONLY = Map.of(
            "MuSigBuyerAsMakerProtocol", WARNING_PATH_LATE_SETTLEMENT,
            "MuSigBuyerAsTakerProtocol", WARNING_PATH_LATE_SETTLEMENT,
            "MuSigSellerAsMakerProtocol", WARNING_PATH_LATE_SETTLEMENT,
            "MuSigSellerAsTakerProtocol", WARNING_PATH_LATE_SETTLEMENT);

    private enum Synthetic implements State {
        INIT, ACCEPTED, DECLINED, MEDIATED, DONE(true), FAILED(true);

        @Getter
        private final boolean isFinalState;

        Synthetic() {
            this(false);
        }

        Synthetic(boolean isFinalState) {
            this.isFinalState = isFinalState;
        }

        @Override
        public int getOrdinal() {
            return ordinal();
        }
    }

    // The peer messages of the synthetic table; its local events are not audited
    private interface Message extends Event {
    }

    private static final class Hello implements Message {
    }

    private static final class Note implements Message {
    }

    private static final class Decline implements Event {
    }

    private static final class Close implements Event {
    }

    private static final class Mediate implements Event {
    }

    private static final class SyntheticFsm extends Fsm<FsmModel> {
        private SyntheticFsm() {
            super(new FsmModel(Synthetic.INIT, Set.of()));
        }

        @Override
        protected void configErrorHandling() {
            fromAny().on(FsmErrorEvent.class).to(Synthetic.FAILED);
        }

        @Override
        protected void configTransitions() {
            from(Synthetic.INIT).on(Hello.class).to(Synthetic.ACCEPTED);
            from(Synthetic.INIT).on(Decline.class).to(Synthetic.DECLINED);
            from(Synthetic.INIT).on(Note.class).stay();
            fromStates(Synthetic.INIT, Synthetic.ACCEPTED).on(Mediate.class).to(Synthetic.MEDIATED);
            fromStates(Synthetic.ACCEPTED, Synthetic.DECLINED, Synthetic.MEDIATED).on(Close.class).to(Synthetic.DONE);
        }

        @Override
        protected void persist() {
        }

        @Override
        protected <E extends Event> EventHandler<E> newEventHandlerFromClass(
                Class<? extends EventHandler<E>> handlerClass) {
            throw new UnsupportedOperationException();
        }
    }
}

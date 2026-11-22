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
import bisq.common.fsm.Fsm;
import bisq.common.fsm.State;
import bisq.common.fsm.Transition;
import bisq.contract.bisq_easy.BisqEasyContract;
import bisq.identity.Identity;
import bisq.offer.Direction;
import bisq.offer.bisq_easy.BisqEasyOffer;
import bisq.offer.price.spec.MarketPriceSpec;
import bisq.trade.ServiceProvider;
import bisq.trade.bisq_easy.BisqEasyTrade;
import bisq.trade.bisq_easy.BisqEasyTradeTestData;
import bisq.trade.bisq_easy.protocol.BisqEasyBuyerAsMakerProtocol;
import bisq.trade.bisq_easy.protocol.BisqEasyBuyerAsTakerProtocol;
import bisq.trade.bisq_easy.protocol.BisqEasySellerAsMakerProtocol;
import bisq.trade.bisq_easy.protocol.BisqEasySellerAsTakerProtocol;
import bisq.trade.bisq_easy.protocol.BisqEasyTradeState;
import bisq.trade.mu_sig.MuSigTestTrades;
import bisq.trade.mu_sig.protocol.MuSigBuyerAsMakerProtocol;
import bisq.trade.mu_sig.protocol.MuSigBuyerAsTakerProtocol;
import bisq.trade.mu_sig.protocol.MuSigProtocol;
import bisq.trade.mu_sig.protocol.MuSigSellerAsMakerProtocol;
import bisq.trade.mu_sig.protocol.MuSigSellerAsTakerProtocol;
import bisq.trade.mu_sig.protocol.MuSigTradeState;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Stream;

import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.mock;

/**
 * The transition tables of the four MuSig and the four Bisq Easy protocols, read through Fsm.getTransitions, and the
 * queries which tests of the tables need. A source state ANY of a transition stands for every state.
 */
public final class TradeProtocolTables {
    public record Table(String name, Set<Transition> transitions, List<State> states) {
        public boolean hasTransitionFrom(State state, Class<? extends Event> eventClass) {
            return transitions.stream()
                    .filter(transition -> transition.getEventClass() == eventClass)
                    .anyMatch(transition -> appliesTo(transition, state));
        }

        // The states which state-changing transitions reach from the given state, the state itself included
        public Set<State> reachableFrom(State from) {
            Set<State> reached = new LinkedHashSet<>();
            Deque<State> open = new ArrayDeque<>(List.of(from));
            while (!open.isEmpty()) {
                State state = open.pop();
                if (reached.add(state)) {
                    transitions.stream()
                            .filter(transition -> !transition.isInternal() && appliesTo(transition, state))
                            .map(Transition::getTargetState)
                            .flatMap(Optional::stream)
                            .forEach(open::push);
                }
            }
            return reached;
        }

        public Set<State> sourcesOf(Transition transition) {
            return transition.getSourceStates().stream().anyMatch(State::isAnyState)
                    ? Set.copyOf(states)
                    : transition.getSourceStates();
        }

        private static boolean appliesTo(Transition transition, State state) {
            return transition.getSourceStates().contains(state)
                    || transition.getSourceStates().stream().anyMatch(State::isAnyState);
        }
    }

    private TradeProtocolTables() {
    }

    public static Stream<Table> all() {
        return Stream.concat(muSig().stream(), bisqEasy().stream());
    }

    public static List<Table> muSig() {
        return muSigProtocols().stream()
                .map(protocol -> table(protocol.getClass().getSimpleName(), protocol,
                        List.of(MuSigTradeState.values())))
                .toList();
    }

    public static List<MuSigProtocol> muSigProtocols() {
        ServiceProvider serviceProvider = mock(ServiceProvider.class, RETURNS_DEEP_STUBS);
        return List.of(
                new MuSigBuyerAsMakerProtocol(serviceProvider,
                        MuSigTestTrades.createTrade(100_000, 0.25, Direction.BUY, true)),
                new MuSigBuyerAsTakerProtocol(serviceProvider,
                        MuSigTestTrades.createTrade(100_000, 0.25, Direction.SELL, false)),
                new MuSigSellerAsMakerProtocol(serviceProvider,
                        MuSigTestTrades.createTrade(100_000, 0.25, Direction.SELL, true)),
                new MuSigSellerAsTakerProtocol(serviceProvider,
                        MuSigTestTrades.createTrade(100_000, 0.25, Direction.BUY, false)));
    }

    public static List<Table> bisqEasy() {
        ServiceProvider serviceProvider = mock(ServiceProvider.class, RETURNS_DEEP_STUBS);
        Identity makerIdentity = BisqEasyTradeTestData.identity("maker");
        Identity takerIdentity = BisqEasyTradeTestData.identity("taker");
        BisqEasyContract sellContract = contract(makerIdentity, takerIdentity, Direction.SELL);
        BisqEasyContract buyContract = contract(makerIdentity, takerIdentity, Direction.BUY);
        List<State> states = List.of(BisqEasyTradeState.values());
        return List.of(
                table("BisqEasyBuyerAsTakerProtocol", new BisqEasyBuyerAsTakerProtocol(serviceProvider,
                        trade(sellContract, true, true, takerIdentity)), states),
                table("BisqEasySellerAsMakerProtocol", new BisqEasySellerAsMakerProtocol(serviceProvider,
                        trade(sellContract, false, false, makerIdentity)), states),
                table("BisqEasyBuyerAsMakerProtocol", new BisqEasyBuyerAsMakerProtocol(serviceProvider,
                        trade(buyContract, true, false, makerIdentity)), states),
                table("BisqEasySellerAsTakerProtocol", new BisqEasySellerAsTakerProtocol(serviceProvider,
                        trade(buyContract, false, true, takerIdentity)), states));
    }

    private static Table table(String name, Fsm<?> protocol, List<State> states) {
        return new Table(name, protocol.getTransitions(), states);
    }

    private static BisqEasyContract contract(Identity makerIdentity, Identity takerIdentity, Direction direction) {
        BisqEasyOffer offer = BisqEasyTradeTestData.offer("offer-" + direction, makerIdentity.getNetworkId(),
                direction, BisqEasyTradeTestData.QUOTE_AMOUNT, new MarketPriceSpec(), "2.1.13");
        return BisqEasyTradeTestData.contract(offer, takerIdentity.getNetworkId(), Optional.empty());
    }

    private static BisqEasyTrade trade(BisqEasyContract contract, boolean isBuyer, boolean isTaker, Identity identity) {
        return new BisqEasyTrade(contract,
                isBuyer,
                isTaker,
                identity,
                contract.getOffer(),
                contract.getTaker().getNetworkId(),
                contract.getMaker().getNetworkId());
    }
}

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
import bisq.common.fsm.Transition;
import bisq.offer.Direction;
import bisq.trade.ServiceProvider;
import bisq.trade.mu_sig.MuSigTestTrades;
import bisq.trade.mu_sig.MuSigTrade;
import bisq.trade.mu_sig.events.MuSigFsmErrorEventHandler;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import java.lang.reflect.Field;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.BiFunction;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.mock;

/**
 * The protocol creates the handler of a transition by reflection, with the constructor (ServiceProvider, MuSigTrade),
 * only when the event arrives (TC-12). A handler without that constructor fails only then, in the middle of a trade.
 * This test creates every handler which the transitions of each role name.
 */
class MuSigProtocolHandlersTest {
    static Stream<Arguments> roles() {
        return Stream.of(
                Arguments.of("buyer as maker", Direction.BUY, true,
                        (BiFunction<ServiceProvider, MuSigTrade, MuSigProtocol>) MuSigBuyerAsMakerProtocol::new),
                Arguments.of("buyer as taker", Direction.SELL, false,
                        (BiFunction<ServiceProvider, MuSigTrade, MuSigProtocol>) MuSigBuyerAsTakerProtocol::new),
                Arguments.of("seller as maker", Direction.SELL, true,
                        (BiFunction<ServiceProvider, MuSigTrade, MuSigProtocol>) MuSigSellerAsMakerProtocol::new),
                Arguments.of("seller as taker", Direction.BUY, false,
                        (BiFunction<ServiceProvider, MuSigTrade, MuSigProtocol>) MuSigSellerAsTakerProtocol::new));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("roles")
    void everyHandlerOfTheRoleCanBeCreated(String role,
                                           Direction makersDirection,
                                           boolean isMaker,
                                           BiFunction<ServiceProvider, MuSigTrade, MuSigProtocol> protocolFactory)
            throws Exception {
        MuSigTrade trade = MuSigTestTrades.createTrade(100_000, 0.25, makersDirection, isMaker);
        MuSigProtocol protocol = protocolFactory.apply(mock(ServiceProvider.class, RETURNS_DEEP_STUBS), trade);

        Set<Class<? extends EventHandler<? extends Event>>> handlerClasses = handlerClassesOf(protocol);

        // The error handler is in every role; a role with only a few handlers means the lookup broke
        assertThat(handlerClasses).contains(MuSigFsmErrorEventHandler.class).hasSizeGreaterThan(10);
        for (Class<? extends EventHandler<? extends Event>> handlerClass : handlerClasses) {
            assertThat(newHandler(protocol, handlerClass)).as(handlerClass.getSimpleName()).isInstanceOf(handlerClass);
        }
    }

    @SuppressWarnings("unchecked")
    private static Set<Class<? extends EventHandler<? extends Event>>> handlerClassesOf(MuSigProtocol protocol)
            throws ReflectiveOperationException {
        // The FSM keeps its transitions private; a renamed field fails this test instead of passing it
        Field field = Fsm.class.getDeclaredField("transitionMap");
        field.setAccessible(true);
        Map<?, Transition> transitionMap = (Map<?, Transition>) field.get(protocol);
        return transitionMap.values().stream()
                .map(Transition::getEventHandlerClass)
                .flatMap(Optional::stream)
                .collect(Collectors.toSet());
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private static EventHandler<?> newHandler(MuSigProtocol protocol, Class<?> handlerClass) {
        return protocol.newEventHandlerFromClass((Class) handlerClass);
    }
}

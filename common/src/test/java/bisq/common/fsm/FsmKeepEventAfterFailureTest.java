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

package bisq.common.fsm;

import bisq.common.fsm.FsmTest.MockEvent1;
import bisq.common.fsm.FsmTest.MockModel;
import bisq.common.fsm.FsmTest.MockState;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class FsmKeepEventAfterFailureTest {
    // The handler runs on the thread of the test, which keeps parallel test methods apart
    private static final ThreadLocal<Boolean> FAIL = ThreadLocal.withInitial(() -> false);

    public static class SwitchableHandler implements EventHandler<MockEvent1> {
        @Override
        public void handle(MockEvent1 event) {
            if (FAIL.get()) {
                throw new IllegalStateException("daemon unavailable");
            }
        }
    }

    private static final class KeepingFsm extends SimpleFsm<MockModel> {
        private final FailedEventHandling handling;
        private final List<Event> applied = new ArrayList<>();

        private KeepingFsm(MockModel model, FailedEventHandling handling) {
            super(model);
            this.handling = handling;
        }

        @Override
        protected FailedEventHandling decideFailedEvent(Event event, Exception exception) {
            return handling;
        }

        @Override
        protected void onEventApplied(Event event) {
            applied.add(event);
        }
    }

    private static KeepingFsm createFsm(FailedEventHandling handling) {
        MockModel model = new MockModel(MockState.INIT);
        KeepingFsm fsm = new KeepingFsm(model, handling);
        fsm.addTransition()
                .from(MockState.INIT)
                .on(MockEvent1.class)
                .run(SwitchableHandler.class)
                .to(MockState.S1);
        return fsm;
    }

    @Test
    void aKeptFailureKeepsTheStateAndQueuesTheEvent() {
        KeepingFsm fsm = createFsm(FailedEventHandling.KEEP);
        MockEvent1 event = new MockEvent1(fsm.getModel(), "");
        FAIL.set(true);

        fsm.handle(event);

        assertThat(fsm.getModel().getState()).isEqualTo(MockState.INIT);
        assertThat(fsm.getModel().getEventQueue()).containsExactly(event);
        assertThat(fsm.applied).isEmpty();
    }

    @Test
    void aKeptEventIsAppliedByTheNextHandlingOfTheQueue() {
        KeepingFsm fsm = createFsm(FailedEventHandling.KEEP);
        MockEvent1 event = new MockEvent1(fsm.getModel(), "");
        FAIL.set(true);
        fsm.handle(event);

        FAIL.set(false);
        fsm.handleQueuedEvents();

        assertThat(fsm.getModel().getState()).isEqualTo(MockState.S1);
        assertThat(fsm.getModel().getEventQueue()).isEmpty();
        assertThat(fsm.applied).containsExactly(event);
    }

    @Test
    void withoutTheHookAFailureFiresTheErrorTransition() {
        KeepingFsm fsm = createFsm(FailedEventHandling.FAIL);
        FAIL.set(true);

        fsm.handle(new MockEvent1(fsm.getModel(), ""));

        assertThat(fsm.getModel().getState()).isEqualTo(State.FsmState.ERROR);
        assertThat(fsm.getModel().getEventQueue()).isEmpty();
    }

    @Test
    void aDroppedFailureKeepsTheStateAndDiscardsTheEvent() {
        KeepingFsm fsm = createFsm(FailedEventHandling.DROP);
        FAIL.set(true);

        fsm.handle(new MockEvent1(fsm.getModel(), ""));

        assertThat(fsm.getModel().getState()).isEqualTo(MockState.INIT);
        assertThat(fsm.getModel().getEventQueue()).isEmpty();
        assertThat(fsm.applied).isEmpty();
    }

    @Test
    void aDroppedFailureOfAQueuedEventRemovesItFromTheQueue() {
        MockModel model = new MockModel(MockState.INIT);
        MockEvent1 event = new MockEvent1(model, "");
        model.eventQueue.add(event);
        KeepingFsm fsm = new KeepingFsm(model, FailedEventHandling.DROP);
        fsm.addTransition()
                .from(MockState.INIT)
                .on(MockEvent1.class)
                .run(SwitchableHandler.class)
                .to(MockState.S1);
        FAIL.set(true);

        fsm.handleQueuedEvents();

        assertThat(model.getState()).isEqualTo(MockState.INIT);
        assertThat(model.getEventQueue()).isEmpty();
    }
}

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
import bisq.common.fsm.FsmTest.MockEvent2;
import bisq.common.fsm.FsmTest.MockModel;
import bisq.common.fsm.FsmTest.MockState;
import org.junit.jupiter.api.Test;

import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The owner of a model holds an event which it must not apply now, for example a peer's message while trading is
 * restricted. The queue keeps it by the rules of the events which wait for a state: one per type, the first one, no
 * event of a processed type.
 */
class FsmHoldEventTest {
    private final MockModel model = new MockModel(MockState.INIT);
    private final AtomicInteger persists = new AtomicInteger();
    private final SimpleFsm<MockModel> fsm = new SimpleFsm<>(model) {
        @Override
        protected void persist() {
            persists.incrementAndGet();
        }
    };

    FsmHoldEventTest() {
        fsm.addTransition()
                .from(MockState.INIT)
                .on(MockEvent1.class)
                .to(MockState.S1);
        fsm.addTransition()
                .from(MockState.S1)
                .on(MockEvent2.class)
                .to(MockState.S2);
    }

    @Test
    void anEventWithATransitionFromTheCurrentStateIsHeldAndNotApplied() {
        MockEvent1 event = new MockEvent1(model, "1");

        assertThat(fsm.holdEvent(event)).isTrue();

        assertThat(model.getState()).isEqualTo(MockState.INIT);
        assertThat(model.getEventQueue()).containsExactly(event);
        assertThat(persists).hasValue(1);
    }

    @Test
    void theFirstEventOfATypeWins() {
        MockEvent1 first = new MockEvent1(model, "1");
        fsm.holdEvent(first);

        assertThat(fsm.holdEvent(new MockEvent1(model, "2"))).isFalse();
        assertThat(fsm.holdEvent(first)).as("the same event again").isTrue();

        assertThat(model.getEventQueue()).containsExactly(first);
        assertThat(persists).as("only the first hold changed the queue").hasValue(1);
    }

    @Test
    void anEventOfAProcessedTypeIsNotHeld() {
        fsm.handle(new MockEvent1(model, "1"));

        assertThat(fsm.holdEvent(new MockEvent1(model, "2"))).isFalse();

        assertThat(model.getEventQueue()).isEmpty();
    }

    @Test
    void anEventWithoutAnyTransitionIsNotHeld() {
        assertThat(fsm.holdEvent(new FsmTest.MockEvent3(model, "1"))).isFalse();

        assertThat(model.getEventQueue()).isEmpty();
        assertThat(persists).hasValue(0);
    }

    @Test
    void nothingIsHeldInAFinalState() {
        MockModel finalModel = new MockModel(MockState.COMPLETED);
        SimpleFsm<MockModel> finalFsm = new SimpleFsm<>(finalModel);
        finalFsm.addTransition()
                .from(MockState.INIT)
                .on(MockEvent1.class)
                .to(MockState.S1);

        assertThat(finalFsm.holdEvent(new MockEvent1(finalModel, "1"))).isFalse();

        assertThat(finalModel.getEventQueue()).isEmpty();
    }

    // The queued events run as before: the held event is applied by the next run of the queue
    @Test
    void theNextRunOfTheQueueAppliesTheHeldEvents() {
        fsm.holdEvent(new MockEvent2(model, "2"));
        fsm.holdEvent(new MockEvent1(model, "1"));

        fsm.handleQueuedEvents();

        assertThat(model.getState()).isEqualTo(MockState.S2);
        assertThat(model.getEventQueue()).isEmpty();
    }
}

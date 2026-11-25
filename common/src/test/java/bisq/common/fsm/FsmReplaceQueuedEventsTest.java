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
import bisq.common.fsm.FsmTest.SnapshotOnHashEvent;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class FsmReplaceQueuedEventsTest {
    private final MockModel model = new MockModel(MockState.INIT);
    private final SimpleFsm<MockModel> fsm = new SimpleFsm<>(model);

    @Test
    void itQueuesTheEventIfNoneOfItsTypeIsQueued() {
        MockEvent1 event = new MockEvent1(model, "1");

        fsm.replaceQueuedEvents(event);

        assertThat(model.getEventQueue()).containsExactly(event);
    }

    @Test
    void itRemovesEveryOtherQueuedEventOfExactlyItsType() {
        MockEvent2 otherType = new MockEvent2(model, "other type");
        model.eventQueue.addAll(Set.of(new MockEvent1(model, "1"), new MockEvent1(model, "2"), otherType));
        MockEvent1 event = new MockEvent1(model, "3");

        fsm.replaceQueuedEvents(event);

        assertThat(model.getEventQueue()).containsExactlyInAnyOrder(event, otherType);
    }

    @Test
    void itKeepsAnEventWhichIsQueuedAlready() {
        MockEvent1 event = new MockEvent1(model, "1");
        model.eventQueue.add(event);

        fsm.replaceQueuedEvents(event);

        assertThat(model.getEventQueue()).containsExactly(event);
    }

    // A write of the model in another thread copies the queue at any moment (FsmModel.snapshot). The event takes a copy
    // each time the set hashes it, which it does before each change of its entry
    @Test
    void aWriteNeverFindsTheQueueWithoutAnEventOfTheType() {
        List<FsmModel.Snapshot> copies = new ArrayList<>();
        SnapshotOnHashEvent queued = new SnapshotOnHashEvent(model, copies);
        model.eventQueue.add(queued);
        copies.clear();

        fsm.replaceQueuedEvents(queued);
        fsm.replaceQueuedEvents(new SnapshotOnHashEvent(model, copies));

        assertThat(copies).isNotEmpty().allSatisfy(copy -> assertThat(copy.eventQueue()).isNotEmpty());
        assertThat(model.getEventQueue()).hasSize(1).doesNotContain(queued);
    }

    @Test
    void theReplacedEventIsAppliedByTheNextHandlingOfTheQueue() {
        fsm.addTransition()
                .from(MockState.INIT)
                .on(MockEvent1.class)
                .to(MockState.S1);
        model.eventQueue.add(new MockEvent1(model, "1"));
        fsm.replaceQueuedEvents(new MockEvent1(model, "2"));

        fsm.handleQueuedEvents();

        assertThat(model.getState()).isEqualTo(MockState.S1);
        assertThat(model.getEventQueue()).isEmpty();
    }
}

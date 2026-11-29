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

import lombok.Getter;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

public class FsmTest {

    @Test
    void testTransitions() {
        MockModel model = new MockModel(MockState.INIT);
        SimpleFsm<MockModel> fsm = new SimpleFsm<>(model);

        fsm.addTransition()
                .from(MockState.INIT)
                .on(MockEvent1.class)
                .run(MockEventHandler.class)
                .to(MockState.S1);
        fsm.addTransition()
                .from(MockState.S1)
                .on(MockEvent1.class)
                .run(MockEventHandler.class)
                .to(MockState.S2);
        fsm.addTransition()
                .from(MockState.S2)
                .on(MockEvent1.class)
                .run(MockEventHandler.class)
                .to(MockState.S3);
        fsm.addTransition()
                .from(MockState.S3)
                .on(MockEvent1.class)
                .run(MockEventHandler.class)
                .to(MockState.COMPLETED);

        fsm.handle(new MockEvent1(model, "test1"));
        assertEquals(MockState.S1, fsm.getModel().getState());
        assertEquals("test1", model.data);

        fsm.handle(new MockEvent1(model, "test2"));
        assertEquals(MockState.S2, fsm.getModel().getState());
        assertEquals("test2", model.data);

        fsm.handle(new MockEvent1(model, "test3"));
        assertEquals(MockState.S3, fsm.getModel().getState());
        assertEquals("test3", model.data);

        fsm.handle(new MockEvent1(model, "test4"));
        assertEquals(MockState.COMPLETED, fsm.getModel().getState());
        assertEquals("test4", model.data);

        model = new MockModel(MockState.INIT);
        fsm = new SimpleFsm<>(model);

        // No change in data as no handler was defined
        fsm.addTransition()
                .from(MockState.INIT)
                .on(MockEvent1.class)
                .to(MockState.S1);

        assertEquals(MockState.INIT, fsm.getModel().getState());
        fsm.handle(new MockEvent1(model, "test1"));
        assertEquals(MockState.S1, fsm.getModel().getState());
        assertNull(fsm.getModel().data);

        // Transit with event handler called
        fsm.addTransition()
                .from(MockState.S1)
                .on(MockEvent2.class)
                .run(MockEventHandler.class)
                .to(MockState.S2);
        assertEquals(MockState.S1, fsm.getModel().getState());
        fsm.handle(new MockEvent2(model, "test2"));
        assertEquals(MockState.S2, fsm.getModel().getState());
        assertEquals("test2", fsm.getModel().data);

        // Different source state, same event.
        fsm.addTransition()
                .from(MockState.S2)
                .on(MockEvent2.class)
                .run(MockEventHandler.class)
                .to(MockState.S3);
        fsm.handle(new MockEvent2(model, "test3"));
        assertEquals(MockState.S3, fsm.getModel().getState());
        assertEquals("test3", fsm.getModel().data);
    }

    @Test
    void findEventHandlerClassNamesTheHandlerOfTheTransitionFromTheCurrentState() {
        MockModel model = new MockModel(MockState.INIT);
        SimpleFsm<MockModel> fsm = new SimpleFsm<>(model);
        fsm.addTransition()
                .from(MockState.INIT)
                .on(MockEvent1.class)
                .run(MockEventHandler.class)
                .to(MockState.S1);
        fsm.addTransition()
                .from(MockState.S1)
                .on(MockEvent1.class)
                .to(MockState.COMPLETED);
        fsm.addTransition()
                .from(MockState.S1)
                .on(MockEvent2.class)
                .run(MockEventHandler.class)
                .to(MockState.S2);

        assertEquals(Optional.of(MockEventHandler.class), fsm.findEventHandlerClass(new MockEvent1(model, "test")));
        assertEquals(Optional.empty(), fsm.findEventHandlerClass(new MockEvent2(model, "test")));
        // The lookup handles nothing
        assertEquals(MockState.INIT, model.getState());
        assertNull(model.data);

        fsm.handle(new MockEvent1(model, "test"));

        assertEquals(Optional.empty(), fsm.findEventHandlerClass(new MockEvent1(model, "test")));
        assertEquals(Optional.of(MockEventHandler.class), fsm.findEventHandlerClass(new MockEvent2(model, "test")));

        fsm.handle(new MockEvent1(model, "test"));

        assertEquals(MockState.COMPLETED, model.getState());
        assertEquals(Optional.empty(), fsm.findEventHandlerClass(new MockEvent2(model, "test")));
    }

    @Test
    void findTransitionNamesTheTransitionWhichHandleAppliesFromTheCurrentState() {
        MockModel model = new MockModel(MockState.INIT);
        SimpleFsm<MockModel> fsm = new SimpleFsm<>(model);
        fsm.addTransition()
                .from(MockState.INIT)
                .on(MockEvent1.class)
                .to(MockState.S1);
        fsm.addTransition()
                .from(MockState.S1)
                .on(MockEvent1.class)
                .to(MockState.COMPLETED);

        assertEquals(Optional.of(MockState.S1),
                fsm.findTransition(new MockEvent1(model, "test")).flatMap(Transition::getTargetState));
        assertEquals(Optional.empty(), fsm.findTransition(new MockEvent2(model, "test")));
        assertEquals(MockState.INIT, model.getState());

        fsm.handle(new MockEvent1(model, "test"));

        assertEquals(Optional.of(MockState.COMPLETED),
                fsm.findTransition(new MockEvent1(model, "test")).flatMap(Transition::getTargetState));

        fsm.handle(new MockEvent1(model, "test"));

        assertEquals(MockState.COMPLETED, model.getState());
        assertEquals(Optional.empty(), fsm.findTransition(new MockEvent1(model, "test")));
    }

    // The Bisq Easy redaction removes the queued messages with account data and keeps the others (record BT-12)
    @Test
    void removeQueuedEventsRemovesTheEventsOfTheTypeOnly() {
        MockModel model = new MockModel(MockState.INIT);
        SimpleFsm<MockModel> fsm = new SimpleFsm<>(model);
        fsm.addTransition()
                .from(MockState.S1)
                .on(MockEvent2.class)
                .to(MockState.S2);
        fsm.addTransition()
                .from(MockState.S1)
                .on(MockEvent3.class)
                .to(MockState.S3);
        MockEvent3 kept = new MockEvent3(model, "kept");
        fsm.handle(new MockEvent2(model, "removed"));
        fsm.handle(kept);
        assertEquals(2, model.getEventQueue().size());

        assertTrue(fsm.removeQueuedEvents(MockEvent2.class));

        assertEquals(Set.of(kept), model.getEventQueue());
        assertFalse(fsm.removeQueuedEvents(MockEvent2.class));
        assertFalse(fsm.removeQueuedEvents(MockEvent1.class));
        assertEquals(Set.of(kept), model.getEventQueue());
    }

    // The queue is changed under the monitor of the Fsm, so a handle in progress never sees a half-changed queue
    @Test
    void removeQueuedEventsWaitsForTheMonitorOfTheFsm() throws Exception {
        MockModel model = new MockModel(MockState.INIT);
        SimpleFsm<MockModel> fsm = new SimpleFsm<>(model);
        fsm.addTransition()
                .from(MockState.S1)
                .on(MockEvent2.class)
                .to(MockState.S2);
        fsm.handle(new MockEvent2(model, "queued"));
        CompletableFuture<Boolean> removal = new CompletableFuture<>();
        Thread remover = new Thread(() -> removal.complete(fsm.removeQueuedEvents(MockEvent2.class)));
        synchronized (fsm) {
            remover.start();
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
            while (remover.getState() != Thread.State.BLOCKED && !removal.isDone() && System.nanoTime() < deadline) {
                Thread.onSpinWait();
            }
            assertFalse(removal.isDone());
            assertEquals(Thread.State.BLOCKED, remover.getState());
            assertEquals(1, model.getEventQueue().size());
        }

        assertTrue(removal.get(5, TimeUnit.SECONDS));
        assertTrue(model.getEventQueue().isEmpty());
    }

    // A handler runs under the monitor of the Fsm, so a reader of the transitions, which are fixed once configured,
    // must not wait for it
    @Test
    void getTransitionsDoesNotWaitForTheMonitorOfTheFsm() throws Exception {
        MockModel model = new MockModel(MockState.INIT);
        SimpleFsm<MockModel> fsm = new SimpleFsm<>(model);
        fsm.addTransition()
                .from(MockState.INIT)
                .on(MockEvent1.class)
                .to(MockState.S1);
        CompletableFuture<Set<Transition>> transitions = new CompletableFuture<>();
        Thread reader = new Thread(() -> transitions.complete(fsm.getTransitions()));
        synchronized (fsm) {
            reader.start();

            // The error transition of SimpleFsm and the one above
            assertEquals(2, transitions.get(5, TimeUnit.SECONDS).size());
        }
        reader.join(TimeUnit.SECONDS.toMillis(5));
        assertFalse(reader.isAlive());
    }

    // The accessor is read only: the tests which pin the transition tables of the protocols must not be able to
    // change them
    @Test
    void getTransitionsListsEachConfiguredTransitionOnce() {
        MockModel model = new MockModel(MockState.INIT);
        SimpleFsm<MockModel> fsm = new SimpleFsm<>(model);
        fsm.addTransition()
                .fromStates(MockState.INIT, MockState.S1)
                .on(MockEvent1.class)
                .run(MockEventHandler.class)
                .to(MockState.S2);
        fsm.addTransition()
                .from(MockState.S2)
                .on(MockEvent2.class)
                .stay();
        fsm.fromAny()
                .on(MockEvent3.class)
                .to(MockState.COMPLETED);

        Set<Transition> transitions = fsm.getTransitions();

        // The three above and the error transition of SimpleFsm
        assertEquals(4, transitions.size());
        Transition stateChanging = transitions.stream()
                .filter(transition -> transition.getEventClass() == MockEvent1.class)
                .findFirst()
                .orElseThrow();
        assertEquals(Set.of(MockState.INIT, MockState.S1), stateChanging.getSourceStates());
        assertEquals(Optional.of(MockState.S2), stateChanging.getTargetState());
        assertEquals(Optional.of(MockEventHandler.class), stateChanging.getEventHandlerClass());
        Transition internal = transitions.stream()
                .filter(transition -> transition.getEventClass() == MockEvent2.class)
                .findFirst()
                .orElseThrow();
        assertTrue(internal.isInternal());
        assertEquals(Optional.empty(), internal.getTargetState());
        Transition fromAny = transitions.stream()
                .filter(transition -> transition.getEventClass() == MockEvent3.class)
                .findFirst()
                .orElseThrow();
        assertEquals(Set.of(State.FsmState.ANY), fromAny.getSourceStates());
        Assertions.assertThrows(UnsupportedOperationException.class, transitions::clear);
        Assertions.assertThrows(UnsupportedOperationException.class,
                () -> stateChanging.getSourceStates().add(MockState.S3));
    }

    @Test
    void testInternalTransition() {
        MockModel model = new MockModel(MockState.INIT);
        SimpleFsm<MockModel> fsm = new SimpleFsm<>(model);

        fsm.addTransition()
                .from(MockState.INIT)
                .on(MockEvent1.class)
                .run(MockEventHandler.class)
                .stay();

        fsm.handle(new MockEvent1(model, "test1"));
        assertEquals(MockState.INIT, model.getState());
        assertEquals("test1", model.data);
        assertEquals(0, model.eventQueue.size());
        assertEquals(0, model.processedEventTypes.size());

        fsm.handle(new MockEvent1(model, "test2"));
        assertEquals(MockState.INIT, model.getState());
        assertEquals("test2", model.data);
        assertEquals(0, model.eventQueue.size());
        assertEquals(0, model.processedEventTypes.size());
    }

    @Test
    void testOutOfOrderInternalTransition() {
        MockModel model = new MockModel(MockState.INIT);
        SimpleFsm<MockModel> fsm = new SimpleFsm<>(model);

        fsm.addTransition()
                .from(MockState.INIT)
                .on(MockEvent1.class)
                .to(MockState.S1);
        fsm.addTransition()
                .from(MockState.S1)
                .on(MockEvent2.class)
                .run(MockEventHandler.class)
                .stay();

        fsm.handle(new MockEvent2(model, "internal"));
        assertEquals(MockState.INIT, model.getState());
        assertNull(model.data);
        assertEquals(1, model.eventQueue.size());

        fsm.handle(new MockEvent1(model, "forward"));
        assertEquals(MockState.S1, model.getState());
        assertEquals("internal", model.data);
        assertEquals(0, model.eventQueue.size());
        assertEquals(1, model.processedEventTypes.size());
    }

    // The owner of a persisted model restores it with its processed event types, for example a trade after a restart.
    // An event of such a type which has no transition from the current state is not queued, as before the restart.
    @Test
    void eventOfARestoredProcessedTypeIsNotQueued() {
        MockModel model = new MockModel(MockState.S1, Set.of(), Set.of(MockEvent1.class.getName()));
        SimpleFsm<MockModel> fsm = new SimpleFsm<>(model);
        fsm.addTransition()
                .from(MockState.INIT)
                .on(MockEvent1.class)
                .run(MockEventHandler.class)
                .to(MockState.S1);

        fsm.handle(new MockEvent1(model, "copy"));

        assertEquals(MockState.S1, model.getState());
        assertNull(model.data);
        assertEquals(0, model.eventQueue.size());
    }

    @Test
    void testInternalTransitionDoesNotRetryPendingEvents() {
        MockModel model = new MockModel(MockState.INIT);
        SimpleFsm<MockModel> fsm = new SimpleFsm<>(model);

        fsm.addTransition()
                .from(MockState.INIT)
                .on(MockEvent1.class)
                .run(MockEventHandler.class)
                .stay();
        fsm.addTransition()
                .from(MockState.S1)
                .on(MockEvent2.class)
                .run(MockEventHandler.class)
                .to(MockState.S2);
        fsm.addTransition()
                .from(MockState.INIT)
                .on(MockEvent3.class)
                .to(MockState.S1);

        fsm.handle(new MockEvent2(model, "pending"));
        fsm.handle(new MockEvent1(model, "internal"));

        assertEquals(MockState.INIT, model.getState());
        assertEquals("internal", model.data);
        assertEquals(1, model.eventQueue.size());

        fsm.handle(new MockEvent3(model, "forward"));
        assertEquals(MockState.S2, model.getState());
        assertEquals("pending", model.data);
        assertEquals(0, model.eventQueue.size());
    }

    @Test
    void testOutOfOrderEvents() {
        MockModel model = new MockModel(MockState.INIT);
        SimpleFsm<MockModel> fsm = new SimpleFsm<>(model);

        fsm.addTransition()
                .from(MockState.INIT)
                .on(MockEvent1.class)
                .run(MockEventHandler.class)
                .to(MockState.S1);
        fsm.addTransition()
                .from(MockState.S1)
                .on(MockEvent2.class)
                .run(MockEventHandler.class)
                .to(MockState.S2);
        fsm.addTransition()
                .from(MockState.S2)
                .on(MockEvent3.class)
                .run(MockEventHandler.class)
                .to(MockState.S3);
        fsm.addTransition()
                .from(MockState.S3)
                .on(MockEvent4.class)
                .run(MockEventHandler.class)
                .to(MockState.COMPLETED);

        fsm.handle(new MockEvent3(model, "test3"));
        assertEquals(MockState.INIT, fsm.getModel().getState());
        assertNull((fsm.getModel()).data);
        assertEquals(1, model.eventQueue.size());
        assertEquals(0, model.processedEventTypes.size());

        fsm.handle(new MockEvent2(model, "test2"));
        assertEquals(MockState.INIT, fsm.getModel().getState());
        assertNull((fsm.getModel()).data);
        assertEquals(2, model.eventQueue.size());
        assertEquals(0, model.processedEventTypes.size());

        // Now we trigger transition from INIT state and process the queued events
        // to arrive at S3
        fsm.handle(new MockEvent1(model, "test1"));
        assertEquals(MockState.S3, fsm.getModel().getState());
        assertEquals("test3", fsm.getModel().data);
        assertEquals(0, model.eventQueue.size());
        assertEquals(3, model.processedEventTypes.size());

        // At a final state we clear the eventQueue and processedEventTypes
        fsm.handle(new MockEvent4(model, "test_comp"));
        assertEquals(MockState.COMPLETED, fsm.getModel().getState());
        assertEquals("test_comp", fsm.getModel().data);
        assertEquals(0, model.eventQueue.size());
        assertEquals(0, model.processedEventTypes.size());
    }

    @Test
    void testHandleQueuedEventsOfRestoredModel() {
        // The events have no handler, so they need no model
        MockEvent2 eventWithTransitionFromRestoredState = new MockEvent2(null, "");
        MockEvent3 eventWithTransitionFromLaterState = new MockEvent3(null, "");
        MockModel model = new MockModel(MockState.S1,
                Set.of(eventWithTransitionFromRestoredState, eventWithTransitionFromLaterState));
        SimpleFsm<MockModel> fsm = new SimpleFsm<>(model);

        fsm.addTransition()
                .from(MockState.S1)
                .on(MockEvent2.class)
                .to(MockState.S2);
        fsm.addTransition()
                .from(MockState.S3)
                .on(MockEvent3.class)
                .to(MockState.COMPLETED);

        fsm.handleQueuedEvents();
        assertEquals(MockState.S2, model.getState());
        assertEquals(Set.of(eventWithTransitionFromLaterState), model.getEventQueue());
    }

    @Test
    void testEventQueueKeepsOnlyFirstEventOfStateChangingType() {
        MockModel model = new MockModel(MockState.INIT);
        SimpleFsm<MockModel> fsm = new SimpleFsm<>(model);

        fsm.addTransition()
                .from(MockState.INIT)
                .on(MockEvent1.class)
                .to(MockState.S1);
        fsm.addTransition()
                .from(MockState.S1)
                .on(MockEvent2.class)
                .run(MockEventHandler.class)
                .to(MockState.S2);

        MockEvent2 first = new MockEvent2(model, "first");
        fsm.handle(first);
        fsm.handle(new MockEvent2(model, "second"));
        assertEquals(Set.of(first), model.getEventQueue());

        fsm.handle(new MockEvent1(model, "forward"));
        assertEquals(MockState.S2, model.getState());
        assertEquals("first", model.data);
        assertEquals(0, model.eventQueue.size());
    }

    // An internal transition does not record its type, so without the one-event-per-type rule the peer could grow the
    // queue with copies of such a message which carry other message IDs
    @Test
    void testEventQueueKeepsOnlyFirstEventOfTypeWithInternalTransition() {
        MockModel model = new MockModel(MockState.INIT);
        SimpleFsm<MockModel> fsm = new SimpleFsm<>(model);

        fsm.addTransition()
                .from(MockState.INIT)
                .on(MockEvent1.class)
                .to(MockState.S1);
        fsm.addTransition()
                .from(MockState.S1)
                .on(CountingEvent.class)
                .run(CountingEventHandler.class)
                .stay();

        AtomicInteger firstApplied = new AtomicInteger();
        AtomicInteger secondApplied = new AtomicInteger();
        CountingEvent first = new CountingEvent(firstApplied);
        fsm.handle(first);
        fsm.handle(new CountingEvent(secondApplied));
        assertEquals(Set.of(first), model.getEventQueue());

        fsm.handle(new MockEvent1(model, "forward"));
        assertEquals(MockState.S1, model.getState());
        assertEquals(1, firstApplied.get());
        assertEquals(0, secondApplied.get());
        assertEquals(0, model.eventQueue.size());
    }

    @Test
    void testProcessedTypeRemovesQueuedEventOfThatType() {
        // A restored model can hold a queued event for which the restored state has a transition, until its owner
        // calls handleQueuedEvents. A new event of that type can arrive before.
        MockEvent2 queuedEvent = new MockEvent2(null, "");
        MockModel model = new MockModel(MockState.S1, Set.of(queuedEvent));
        SimpleFsm<MockModel> fsm = new SimpleFsm<>(model);

        fsm.addTransition()
                .from(MockState.S1)
                .on(MockEvent2.class)
                .to(MockState.S2);
        fsm.addTransition()
                .from(MockState.S2)
                .on(MockEvent3.class)
                .to(MockState.S3);

        fsm.handle(new MockEvent2(null, ""));
        assertEquals(MockState.S2, model.getState());
        assertEquals(0, model.eventQueue.size());
    }

    @Test
    void testHandleQueuedEventsSkipsEventRemovedByNestedCall() {
        // The queue keeps one event of each type, but a model stored by an earlier version can hold several
        MockModel model = new MockModel(MockState.INIT);
        MockModel restoredModel = new MockModel(MockState.INIT,
                Set.of(new MockEvent2(model, "first"), new MockEvent2(model, "second")));
        SimpleFsm<MockModel> fsm = new SimpleFsm<>(restoredModel);

        fsm.addTransition()
                .from(MockState.INIT)
                .on(MockEvent1.class)
                .to(MockState.S1);
        fsm.addTransition()
                .from(MockState.S1)
                .on(MockEvent2.class)
                .to(MockState.S2);
        fsm.addTransition()
                .from(MockState.S2)
                .on(MockEvent2.class)
                .run(MockEventHandler.class)
                .stay();

        assertEquals(2, restoredModel.eventQueue.size());

        // One queued MockEvent2 changes the state to S2, and the Fsm removes the other one. The replay must not apply
        // the removed event with the internal transition from S2, whose handler would set the data of the model.
        fsm.handle(new MockEvent1(model, "forward"));
        assertEquals(MockState.S2, restoredModel.getState());
        assertNull(model.data);
        assertEquals(0, restoredModel.eventQueue.size());
    }

    // A write of the model copies the queue, then the types, then the state (FsmModel.snapshot). A copy taken between
    // two steps of Fsm.handle must not hold the state before the applied event without the event: after a crash the
    // stored trade would wait for an event which it had received
    @Test
    void noSnapshotHoldsTheStateBeforeTheAppliedEventWithoutTheEvent() {
        MockModel model = new MockModel(MockState.INIT);
        List<FsmModel.Snapshot> snapshots = new ArrayList<>();
        SnapshottingFsm fsm = new SnapshottingFsm(model, snapshots);
        model.stateObservable().addObserver(state -> snapshots.add(model.snapshot()));
        fsm.addTransition()
                .from(MockState.INIT)
                .on(MockEvent1.class)
                .to(MockState.S1);
        fsm.addTransition()
                .from(MockState.S1)
                .on(MockEvent2.class)
                .run(MockEventHandler.class)
                .to(MockState.S2);
        MockEvent2 queued = new MockEvent2(model, "queued");
        fsm.handle(queued);
        assertEquals(Set.of(queued), model.getEventQueue());

        fsm.handle(new MockEvent1(model, "forward"));

        assertEquals(MockState.S2, model.getState());
        assertTrue(snapshots.size() >= 4, "snapshots in onEventApplied and in the state observer");
        String type = MockEvent2.class.getName();
        for (FsmModel.Snapshot snapshot : snapshots) {
            boolean lost = snapshot.state() == MockState.S1
                    && !snapshot.eventQueue().contains(queued)
                    && !snapshot.processedEventTypes().contains(type);
            assertFalse(lost, "the queued event is lost in " + snapshot);
        }
        assertEquals(List.of(), model.snapshot().eventQueue());
        assertTrue(model.snapshot().processedEventTypes().contains(type));
    }

    // A write which reads the queue after the removal of the applied event must find its type, or after a restart a
    // copy of the message is queued again instead of ignored. The event takes a snapshot when the queue hashes it,
    // which it does in the removal, between the change of the state and the change of the queue.
    @Test
    void theTypeOfTheAppliedEventIsRecordedBeforeTheEventLeavesTheQueue() {
        MockModel model = new MockModel(MockState.INIT);
        List<FsmModel.Snapshot> snapshots = new ArrayList<>();
        SimpleFsm<MockModel> fsm = new SimpleFsm<>(model);
        fsm.addTransition()
                .from(MockState.INIT)
                .on(MockEvent1.class)
                .to(MockState.S1);
        fsm.addTransition()
                .from(MockState.S1)
                .on(SnapshotOnHashEvent.class)
                .to(MockState.S2);
        SnapshotOnHashEvent queued = new SnapshotOnHashEvent(model, snapshots);
        fsm.handle(queued);
        assertEquals(Set.of(queued), model.getEventQueue());

        fsm.handle(new MockEvent1(model, "forward"));

        assertEquals(MockState.S2, model.getState());
        assertEquals(Set.of(), model.getEventQueue());
        String type = SnapshotOnHashEvent.class.getName();
        List<FsmModel.Snapshot> inTheNewState = snapshots.stream()
                .filter(snapshot -> snapshot.state() == MockState.S2)
                .toList();
        assertFalse(inTheNewState.isEmpty(), "the removal from the queue hashes the event");
        for (FsmModel.Snapshot snapshot : inTheNewState) {
            assertTrue(snapshot.processedEventTypes().contains(type), "type not recorded in " + snapshot);
        }
    }

    // At a final state the observer sees the final state first; the queue and the types are cleared right after
    @Test
    void theSnapshotAfterAFinalStateHoldsNoQueueAndNoTypes() {
        MockModel model = new MockModel(MockState.INIT);
        List<FsmModel.Snapshot> observed = new ArrayList<>();
        SimpleFsm<MockModel> fsm = new SimpleFsm<>(model);
        fsm.addTransition()
                .from(MockState.INIT)
                .on(MockEvent1.class)
                .to(MockState.S1);
        fsm.addTransition()
                .from(MockState.S1)
                .on(MockEvent2.class)
                .to(MockState.COMPLETED);
        fsm.addTransition()
                .from(MockState.S2)
                .on(MockEvent3.class)
                .to(MockState.S3);
        fsm.handle(new MockEvent2(model, "queued"));
        fsm.handle(new MockEvent3(model, "never applied"));
        model.stateObservable().addObserver(state -> {
            if (state == MockState.COMPLETED) {
                observed.add(model.snapshot());
            }
        });

        fsm.handle(new MockEvent1(model, "forward"));

        assertEquals(1, observed.size());
        assertEquals(MockState.COMPLETED, observed.get(0).state());
        FsmModel.Snapshot after = model.snapshot();
        assertEquals(MockState.COMPLETED, after.state());
        assertEquals(List.of(), after.eventQueue());
        assertEquals(List.of(), after.processedEventTypes());
    }

    // A write which read the queue before the removal and the state after the transition stores the new state with
    // the applied event still queued and its type not recorded. The event is stale, not a replay: no state reachable
    // from the new state has a transition for its type (guarded for the trade protocols by a table test), so it is
    // never applied again, and the final state clears it
    @Test
    void aRestoredStaleEventOfTheNewStateIsNeverAppliedAndClearedAtTheFinalState() {
        AtomicInteger appliedCount = new AtomicInteger();
        MockModel model = new MockModel(MockState.S2,
                Set.of(new CountingEvent(appliedCount)),
                Set.of());
        SimpleFsm<MockModel> fsm = new SimpleFsm<>(model);
        fsm.addTransition()
                .from(MockState.S1)
                .on(CountingEvent.class)
                .run(CountingEventHandler.class)
                .to(MockState.S2);
        fsm.addTransition()
                .from(MockState.S2)
                .on(MockEvent3.class)
                .to(MockState.S3);
        fsm.addTransition()
                .from(MockState.S3)
                .on(MockEvent4.class)
                .to(MockState.COMPLETED);

        fsm.handleQueuedEvents();
        assertEquals(MockState.S2, model.getState());
        fsm.handle(new MockEvent3(model, "next"));
        assertEquals(MockState.S3, model.getState());
        assertEquals(1, model.getEventQueue().size());
        fsm.handle(new MockEvent4(model, "final"));

        assertEquals(MockState.COMPLETED, model.getState());
        assertEquals(0, appliedCount.get());
        assertEquals(0, model.getEventQueue().size());
    }

    // A reader thread copies the model while the Fsm applies a chain of queued events. Not deterministic by design, but
    // the 200 rounds give it a high rate: on the old order (remove before the new state) it failed in 50 of 50 runs,
    // on the new order it never fails. The deterministic guard of the order is
    // noSnapshotHoldsTheStateBeforeTheAppliedEventWithoutTheEvent.
    @Test
    void concurrentSnapshotsNeverLoseTheAppliedEvent() throws Exception {
        String type2 = MockEvent2.class.getName();
        String type3 = MockEvent3.class.getName();
        for (int round = 0; round < 200; round++) {
            MockModel model = new MockModel(MockState.INIT);
            SimpleFsm<MockModel> fsm = new SimpleFsm<>(model);
            fsm.addTransition().from(MockState.INIT).on(MockEvent1.class).to(MockState.S1);
            fsm.addTransition().from(MockState.S1).on(MockEvent2.class).to(MockState.S2);
            fsm.addTransition().from(MockState.S2).on(MockEvent3.class).to(MockState.S3);
            MockEvent2 event2 = new MockEvent2(model, "2");
            MockEvent3 event3 = new MockEvent3(model, "3");
            fsm.handle(event3);
            fsm.handle(event2);
            AtomicBoolean done = new AtomicBoolean();
            List<FsmModel.Snapshot> lost = new CopyOnWriteArrayList<>();
            CountDownLatch readerStarted = new CountDownLatch(1);
            Thread reader = new Thread(() -> {
                readerStarted.countDown();
                while (!done.get()) {
                    FsmModel.Snapshot snapshot = model.snapshot();
                    boolean lost2 = snapshot.state() == MockState.S1 && !snapshot.eventQueue().contains(event2)
                            && !snapshot.processedEventTypes().contains(type2);
                    boolean lost3 = snapshot.state() == MockState.S2 && !snapshot.eventQueue().contains(event3)
                            && !snapshot.processedEventTypes().contains(type3);
                    if (lost2 || lost3) {
                        lost.add(snapshot);
                    }
                }
            });
            reader.start();
            assertTrue(readerStarted.await(5, TimeUnit.SECONDS));

            fsm.handle(new MockEvent1(model, "1"));
            done.set(true);
            reader.join(5000);

            assertEquals(MockState.S3, model.getState());
            assertEquals(List.of(), lost);
        }
    }

    @Test
    void testFromAny() {
        MockModel model = new MockModel(MockState.INIT);
        SimpleFsm<MockModel> fsm = new SimpleFsm<>(model);

        fsm.addTransition()
                .fromAny()
                .on(MockEvent2.class)
                .to(MockState.S2);
        fsm.addTransition()
                .fromAny()
                .on(MockEvent1.class)
                .to(MockState.S1);
        fsm.addTransition()
                .fromAny()
                .on(MockEvent3.class)
                .to(MockState.S3);

        fsm.handle(new MockEvent1(model, ""));
        assertEquals(MockState.S1, fsm.getModel().getState());
        fsm.handle(new MockEvent2(model, ""));
        assertEquals(MockState.S2, fsm.getModel().getState());
        fsm.handle(new MockEvent3(model, ""));
        assertEquals(MockState.S3, fsm.getModel().getState());

        // Trying to go to a prev state leads to an error
        fsm.handle(new MockEvent1(model, ""));
        assertEquals(State.FsmState.ERROR, fsm.getModel().getState());
    }

    @Test
    void testFromStates() {
        MockModel model = new MockModel(MockState.INIT);
        SimpleFsm<MockModel> fsm = new SimpleFsm<>(model);
        fsm.addTransition()
                .fromStates(MockState.INIT, MockState.S1, MockState.S2)
                .on(MockEvent2.class)
                .to(MockState.S3);

        fsm.handle(new MockEvent2(model, ""));
        assertEquals(MockState.S3, fsm.getModel().getState());

        model = new MockModel(MockState.S1);
        fsm = new SimpleFsm<>(model);
        fsm.addTransition()
                .fromStates(MockState.INIT, MockState.S1, MockState.S2)
                .on(MockEvent2.class)
                .to(MockState.S3);

        fsm.handle(new MockEvent2(model, ""));
        assertEquals(MockState.S3, fsm.getModel().getState());

        model = new MockModel(MockState.S2);
        fsm = new SimpleFsm<>(model);
        fsm.addTransition()
                .fromStates(MockState.INIT, MockState.S1, MockState.S2)
                .on(MockEvent2.class)
                .to(MockState.S3);

        fsm.handle(new MockEvent2(model, ""));
        assertEquals(MockState.S3, fsm.getModel().getState());
    }

    @Test
    void testErrorState() {
        MockModel model = new MockModel(MockState.INIT);
        SimpleFsm<MockModel> fsm = new SimpleFsm<>(model);
        // FailingMockEventHandler thrown an error
        fsm.addTransition()
                .from(MockState.INIT)
                .on(MockEvent1.class)
                .run(FailingMockEventHandler.class)
                .to(MockState.S1);
        fsm.handle(new MockEvent1(model, ""));
        assertEquals(State.FsmState.ERROR, fsm.getModel().getState());
        assertEquals(State.FsmState.ERROR, fsm.getModel().getState());
    }

    @Test
    void testCyclicGraphFailing() {
        MockModel model = new MockModel(MockState.S1);
        SimpleFsm<MockModel> fsm = new SimpleFsm<>(model);

        fsm.addTransition()
                .from(MockState.S1)
                .on(MockEvent1.class)
                .to(MockState.S2);
        fsm.addTransition()
                .from(MockState.S2)
                .on(MockEvent2.class)
                .to(MockState.S1);

        fsm.handle(new MockEvent1(model, ""));
        assertEquals(MockState.S2, fsm.getModel().getState());

        // Going to a lower state is not permitted
        fsm.handle(new MockEvent2(model, ""));
        assertEquals(State.FsmState.ERROR, fsm.getModel().getState());
    }

    @Test
    void testTransitionToLowerState() {
        MockModel model = new MockModel(MockState.INIT);
        SimpleFsm<MockModel> fsm = new SimpleFsm<>(model);

        fsm.addTransition()
                .from(MockState.INIT)
                .on(MockEvent1.class)
                .to(MockState.S2);
        fsm.addTransition()
                .from(MockState.S2)
                .on(MockEvent2.class)
                .to(MockState.S1);

        fsm.handle(new MockEvent1(model, ""));
        assertEquals(MockState.S2, fsm.getModel().getState());

        // Going to a lower state is not permitted (S2->S1)
        fsm.handle(new MockEvent2(model, ""));
        assertEquals(State.FsmState.ERROR, fsm.getModel().getState());
    }

    @Test
    void testNoStateTransition() {
        // No such event defined: No state change, no handler call
        MockModel model1 = new MockModel(MockState.INIT);
        Fsm<MockModel> fsm1 = new SimpleFsm<>(model1);
        fsm1.addTransition()
                .from(MockState.INIT)
                .on(MockEvent1.class)
                .to(MockState.S1);
        fsm1.handle(new MockEvent2(model1, "test1"));
        assertEquals(State.FsmState.ERROR, fsm1.getModel().getState());
        assertNull((fsm1.getModel()).data);

        // No transition got added
        // If no target state is set we do not create the transition, so no exception is thrown but no transition if
        // found at handle.
        MockModel model2 = new MockModel(MockState.INIT);
        Fsm<MockModel> fsm2 = new SimpleFsm<>(model2);
        fsm2.addTransition()
                .from(MockState.INIT)
                .on(MockEvent1.class)
                .run(MockEventHandler.class);
        fsm2.handle(new MockEvent1(model2, "test2"));
        assertEquals(State.FsmState.ERROR, fsm2.getModel().getState());
        assertNull((fsm2.getModel()).data);

        // If source state is already final we do not transit
        MockModel model3 = new MockModel(MockState.COMPLETED);
        Fsm<MockModel> fsm3 = new SimpleFsm<>(model3);
        fsm3.addTransition()
                .from(MockState.COMPLETED)
                .on(MockEvent1.class)
                .run(MockEventHandler.class)
                .to(MockState.POST);
        fsm3.handle(new MockEvent1(model3, "test3"));
        assertEquals(MockState.COMPLETED, fsm3.getModel().getState());
        assertNull((fsm3.getModel()).data);

        // Same event and state combination: No state change, no handler call
        MockModel model4 = new MockModel(MockState.INIT);
        Fsm<MockModel> fsm4 = new SimpleFsm<>(model4);
        fsm4.addTransition()
                .from(MockState.INIT)
                .on(MockEvent1.class)
                .run(MockEventHandler.class)
                .to(MockState.S1);
        fsm4.handle(new MockEvent1(model4, "test4"));
        assertEquals(MockState.S1, fsm4.getModel().getState());
        assertEquals("test4", fsm4.getModel().data);
        fsm4.handle(new MockEvent1(model4, "test5"));
        assertEquals(MockState.S1, fsm4.getModel().getState());
        assertEquals("test4", fsm4.getModel().data);

        // No state change as wrong event fired, no transition found for event
        MockModel model5 = new MockModel(MockState.INIT);
        Fsm<MockModel> fsm5 = new SimpleFsm<>(model5);
        fsm5.addTransition()
                .from(MockState.INIT)
                .on(MockEvent1.class)
                .run(MockEventHandler.class)
                .to(MockState.S1);
        fsm5.handle(new MockEvent2(model5, "test4"));
        assertEquals(State.FsmState.ERROR, fsm5.getModel().getState());
        assertNull((fsm5.getModel()).data);
    }

    @Test
    void testEventHandlerNotCalled() {
        // No EventHandlerClass defined
        MockModel model1 = new MockModel(MockState.INIT);
        Fsm<MockModel> fsm1 = new SimpleFsm<>(model1);
        fsm1.addTransition()
                .from(MockState.INIT)
                .on(MockEvent1.class)
                .to(MockState.S1);
        fsm1.handle(new MockEvent1(model1, "test1"));
        assertEquals(MockState.S1, fsm1.getModel().getState());
        assertNull((fsm1.getModel()).data);
    }

    @Test
    void testInvalidConfigs() {
        // fromStates empty
        Assertions.assertThrows(FsmConfigException.class, () -> {
            MockModel model = new MockModel(MockState.INIT);
            SimpleFsm<MockModel> fsm = new SimpleFsm<>(model);
            fsm.addTransition()
                    .fromStates()
                    .on(MockEvent1.class)
                    .run(MockEventHandler.class)
                    .to(MockState.S1);
            fsm.handle(new MockEvent1(model, ""));
        });

        // fromStates empty
        Assertions.assertThrows(FsmConfigException.class, () -> {
            MockModel model = new MockModel(MockState.INIT);
            SimpleFsm<MockModel> fsm = new SimpleFsm<>(model);
            //noinspection ConfusingArgumentToVarargsMethod
            fsm.addTransition()
                    .fromStates()
                    .on(MockEvent1.class)
                    .run(MockEventHandler.class)
                    .to(MockState.S1);
            fsm.handle(new MockEvent1(model, ""));
        });

        // from null
        Assertions.assertThrows(FsmConfigException.class, () -> {
            MockModel model = new MockModel(MockState.INIT);
            SimpleFsm<MockModel> fsm = new SimpleFsm<>(model);
            fsm.addTransition()
                    .from(null)
                    .on(MockEvent1.class)
                    .run(MockEventHandler.class)
                    .to(MockState.S1);
            fsm.handle(new MockEvent1(model, ""));
        });

        // missing from
        Assertions.assertThrows(FsmConfigException.class, () -> {
            MockModel model = new MockModel(MockState.INIT);
            SimpleFsm<MockModel> fsm = new SimpleFsm<>(model);
            fsm.addTransition()
                    .on(MockEvent1.class)
                    .run(MockEventHandler.class)
                    .to(MockState.S1);
            fsm.handle(new MockEvent1(model, ""));
        });

        // on null
        Assertions.assertThrows(FsmConfigException.class, () -> {
            MockModel model = new MockModel(MockState.INIT);
            SimpleFsm<MockModel> fsm = new SimpleFsm<>(model);
            fsm.addTransition()
                    .from(MockState.INIT)
                    .on(null)
                    .run(MockEventHandler.class)
                    .to(MockState.S1);
            fsm.handle(new MockEvent1(model, ""));
        });

        // missing on
        Assertions.assertThrows(FsmConfigException.class, () -> {
            MockModel model = new MockModel(MockState.INIT);
            SimpleFsm<MockModel> fsm = new SimpleFsm<>(model);
            fsm.addTransition()
                    .from(MockState.INIT)
                    .run(MockEventHandler.class)
                    .to(MockState.S1);
            fsm.handle(new MockEvent1(model, ""));
        });

        // run null
        Assertions.assertThrows(FsmConfigException.class, () -> {
            MockModel model = new MockModel(MockState.INIT);
            SimpleFsm<MockModel> fsm = new SimpleFsm<>(model);
            fsm.addTransition()
                    .from(MockState.INIT)
                    .on(MockEvent1.class)
                    .run(null)
                    .to(MockState.S1);
            fsm.handle(new MockEvent1(model, ""));
        });

        // to null
        Assertions.assertThrows(FsmConfigException.class, () -> {
            MockModel model = new MockModel(MockState.INIT);
            SimpleFsm<MockModel> fsm = new SimpleFsm<>(model);
            fsm.addTransition()
                    .from(MockState.INIT)
                    .on(MockEvent1.class)
                    .run(MockEventHandler.class)
                    .to(null);
            fsm.handle(new MockEvent1(model, ""));
        });

        // to missing (not added as transition to fsm). We do not throw an error in the handle method but create an error state
        MockModel model1 = new MockModel(MockState.INIT);
        SimpleFsm<MockModel> fsm1 = new SimpleFsm<>(model1);
        fsm1.addTransition()
                .from(MockState.INIT)
                .on(MockEvent1.class)
                .run(MockEventHandler.class);
        fsm1.handle(new MockEvent1(model1, ""));
        assertEquals(State.FsmState.ERROR, fsm1.getModel().getState());

        // Initial state is null
        Assertions.assertThrows(FsmConfigException.class, () -> {
            MockModel model = new MockModel(null);
            SimpleFsm<MockModel> fsm = new SimpleFsm<>(model);
            fsm.addTransition()
                    .from(MockState.INIT)
                    .on(MockEvent1.class)
                    .run(MockEventHandler.class)
                    .to(MockState.S1);
            fsm.handle(new MockEvent1(model, ""));
        });

        // Same source and target state
        Assertions.assertThrows(FsmConfigException.class, () -> {
            MockModel model = new MockModel(MockState.INIT);
            SimpleFsm<MockModel> fsm = new SimpleFsm<>(model);
            fsm.addTransition()
                    .from(MockState.INIT)
                    .on(MockEvent1.class)
                    .run(MockEventHandler.class)
                    .to(MockState.INIT);
            fsm.handle(new MockEvent1(model, ""));
        });

        // InvalidMockEventHandler constructor not matching defined constructor signature in newEventHandlerFromClass
        Assertions.assertThrows(FsmConfigException.class, () -> {
            MockModel model = new MockModel(MockState.INIT);
            SimpleFsm<MockModel> fsm = new SimpleFsm<>(model);
            fsm.addTransition()
                    .from(MockState.INIT)
                    .on(MockEvent1.class)
                    .run(InvalidMockEventHandler.class)
                    .to(MockState.INIT);
            fsm.handle(new MockEvent1(model, ""));
        });

        // same pair sourceState/event added
        Assertions.assertThrows(FsmConfigException.class, () -> {
            MockModel model = new MockModel(MockState.INIT);
            SimpleFsm<MockModel> fsm = new SimpleFsm<>(model);
            fsm.addTransition()
                    .from(MockState.INIT)
                    .on(MockEvent1.class)
                    .run(MockEventHandler.class)
                    .to(MockState.S1);
            fsm.addTransition()
                    .from(MockState.INIT)
                    .on(MockEvent1.class)
                    .run(MockEventHandler.class)
                    .to(MockState.S2);
            fsm.handle(new MockEvent1(model, ""));
        });
    }


    @Getter
    public enum MockState implements State {
        INIT,
        S1,
        S2,
        S3,
        COMPLETED(true),
        POST;
        private final boolean isFinalState;
        private final int ordinal;

        MockState() {
            this(false);
        }

        MockState(boolean isFinalState) {
            this.isFinalState = isFinalState;
            ordinal = ordinal();
        }
    }

    public static class MockEvent1 implements Event {
        private final MockModel model;
        private final String data;

        public MockEvent1(MockModel model, String data) {
            this.model = model;
            this.data = data;
        }
    }

    // Takes a snapshot of its model each time a set hashes it
    public static class SnapshotOnHashEvent implements Event {
        private final FsmModel model;
        private final List<FsmModel.Snapshot> snapshots;

        public SnapshotOnHashEvent(FsmModel model, List<FsmModel.Snapshot> snapshots) {
            this.model = model;
            this.snapshots = snapshots;
        }

        @Override
        public boolean equals(Object other) {
            return this == other;
        }

        @Override
        public int hashCode() {
            snapshots.add(model.snapshot());
            return System.identityHashCode(this);
        }
    }

    public static class MockEvent2 extends MockEvent1 {
        public MockEvent2(MockModel model, String data) {
            super(model, data);
        }
    }

    public static class MockEvent3 extends MockEvent1 {
        public MockEvent3(MockModel model, String data) {
            super(model, data);
        }
    }

    public static class MockEvent4 extends MockEvent1 {
        public MockEvent4(MockModel model, String data) {
            super(model, data);
        }
    }

    public static class MockEventHandler implements EventHandler<MockEvent1> {
        @Override
        public void handle(MockEvent1 event) {
            event.model.data = event.data;
        }
    }

    public static class InvalidMockEventHandler implements EventHandler<Event> {
        public InvalidMockEventHandler(String test) {
        }

        @Override
        public void handle(Event event) {
            if (event instanceof MockEvent1 mockEvent) {
                mockEvent.model.data = mockEvent.data;
            }
        }
    }

    public static class FailingMockEventHandler implements EventHandler<Event> {
        public FailingMockEventHandler() {
        }

        @Override
        public void handle(Event event) {
            throw new RuntimeException("event is FsmException");
        }
    }

    // Takes a snapshot in onEventApplied, where the protocols of the trade run their own code after the handler
    private static class SnapshottingFsm extends SimpleFsm<MockModel> {
        private final List<FsmModel.Snapshot> snapshots;

        SnapshottingFsm(MockModel model, List<FsmModel.Snapshot> snapshots) {
            super(model);
            this.snapshots = snapshots;
        }

        @Override
        protected void onEventApplied(Event event) {
            snapshots.add(getModel().snapshot());
        }
    }

    public static class CountingEvent implements Event {
        private final AtomicInteger appliedCount;

        public CountingEvent(AtomicInteger appliedCount) {
            this.appliedCount = appliedCount;
        }
    }

    public static class CountingEventHandler implements EventHandler<CountingEvent> {
        @Override
        public void handle(CountingEvent event) {
            event.appliedCount.incrementAndGet();
        }
    }

    public static class MockModel extends FsmModel {
        public MockModel(MockState state) {
            super(state);
        }

        public MockModel(MockState state, String data) {
            super(state);
            this.data = data;
        }

        public MockModel(MockState state, Set<Event> eventQueue) {
            super(state, eventQueue);
        }

        public MockModel(MockState state, Set<Event> eventQueue, Set<String> processedEventTypes) {
            super(state, eventQueue, processedEventTypes);
        }

        private String data = null;
    }

}

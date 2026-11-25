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

import bisq.common.observable.Observable;
import bisq.common.observable.ReadOnlyObservable;
import com.google.common.annotations.VisibleForTesting;
import lombok.EqualsAndHashCode;
import lombok.ToString;
import lombok.extern.slf4j.Slf4j;

import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

@Slf4j
@ToString
@EqualsAndHashCode
public class FsmModel {
    private final Observable<State> state = new Observable<>();

    // Package visibility for access from Fsm mutating the collections
    // The persistence of a model reads both sets in its own thread while the Fsm changes them, for example the snapshot
    // of a trade which the persistence thread writes. A concurrent set does not throw a
    // ConcurrentModificationException in this case.
    @ToString.Exclude
    final Set<Event> eventQueue = ConcurrentHashMap.newKeySet();
    // The class names of the processed events. The owner of a persisted model can store the names with the model. A
    // name of a class which no longer exists matches no event.
    final Set<String> processedEventTypes = ConcurrentHashMap.newKeySet();

    public FsmModel(State initialState, Set<Event> eventQueue) {
        this(initialState, eventQueue, Set.of());
    }

    @VisibleForTesting
    FsmModel(State initialState) {
        this(initialState, Set.of(), Set.of());
    }

    public FsmModel(State initialState, Set<Event> eventQueue, Set<String> processedEventTypes) {
        if (initialState == null) {
            throw new FsmConfigException("initialState must not be null");
        }
        state.set(initialState);
        this.eventQueue.addAll(eventQueue);
        this.processedEventTypes.addAll(processedEventTypes);
    }

    public ReadOnlyObservable<State> stateObservable() {
        return state;
    }

    public State getState() {
        return state.get();
    }

    // Only called from FSM
    void setNewState(State newState) {
        state.set(newState);
    }

    public Set<Event> getEventQueue() {
        return Collections.unmodifiableSet(eventQueue);
    }

    public Set<String> getProcessedEventTypes() {
        return Collections.unmodifiableSet(processedEventTypes);
    }

    /**
     * Copies the event queue, then the processed event types, then the state, for a write of the model in another
     * thread than its Fsm. Fsm.handle sets the new state and records the type before the applied event leaves the
     * queue, so a copy which no longer holds a queued event has the new state or a later one and the type, and neither
     * the event nor the record of its type is lost (the happens-before of the concurrent sets). An event which handle
     * applies directly was never queued unless its owner wrote it ahead (Fsm.replaceQueuedEvents): a copy taken while
     * the observers of the new state run can have that state without the type, and after a restart a copy of the event
     * is then queued instead of ignored. The state is a plain field, so a copy which still holds the event can have the
     * state before or after the transition, and the data of a subclass read after the copy is not made consistent with
     * it.
     */
    public Snapshot snapshot() {
        // Each set is copied in its iteration order, so that a write of an unchanged model has the same bytes
        List<Event> queue = List.copyOf(getEventQueue());
        List<String> types = List.copyOf(getProcessedEventTypes());
        State currentState = getState();
        return new Snapshot(queue, types, currentState);
    }

    /**
     * @param eventQueue          The queued events in the iteration order of the queue
     * @param processedEventTypes The class names of the processed events in the iteration order of the set
     */
    public record Snapshot(List<Event> eventQueue, List<String> processedEventTypes, State state) {
    }
}
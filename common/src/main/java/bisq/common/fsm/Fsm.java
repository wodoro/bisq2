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

import bisq.common.data.Pair;
import lombok.Getter;
import lombok.extern.slf4j.Slf4j;

import java.lang.reflect.InvocationTargetException;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

import static com.google.common.base.Preconditions.checkArgument;
import static com.google.common.base.Preconditions.checkNotNull;

/**
 * Minimalistic finite state machine implementation inspired by <a href="https://github.com/j-easy/easy-states">easy-states</a>
 * <br/>
 * In case of out-of-order events we store the un-handled events in the event queue of the model and retry to apply
 * those pending events after the next state transition. The owner of a persisted model can persist the event queue and
 * the processed event types with the model (a trade persists its queued trade messages and its processed event types).
 * The queue keeps at most one event of each type (see addToEventQueue, replaceQueuedEvents and, for kept events,
 * decideFailedEvent).
 * The handling of out-of-order events only support unique event/state pairs. The out-of-order handling does not
 * support the use of the same event for multiple transitions. Though that is not a restriction of the transition config.
 * <br/>
 * State-changing transitions do not allow cycle graphs or transitions to previous states. For determining the order
 * of the states we use getOrdinal() which returns in case of enums the ordinal. Internal transitions can process an
 * event without changing the current state.
 */
@Slf4j
public abstract class Fsm<M extends FsmModel> {
    private final Map<Pair<State, Class<? extends Event>>, Transition> transitionMap = new HashMap<>();
    @Getter
    protected final M model;

    protected Fsm(M model) {
        this.model = model;

        configErrorHandling();
        configTransitions();
    }

    abstract protected void configErrorHandling();

    abstract protected void configTransitions();

    public <E extends Event> void handle(E event) {
        synchronized (this) {
            try {
                checkNotNull(event, "event must not be null");
                State currentState = model.getState();
                checkNotNull(currentState, "currentState must not be null");
                if (currentState.isFinalState()) {
                    log.warn("We have reached the final state and do not allow further state transition. New event was: {}",
                            describe(event));
                    return;
                }
                log.info("Start transition from currentState {}", currentState);
                Class<? extends Event> eventClass = event.getClass();
                var transitionMapEntriesForEvent = findTransitionMapEntriesForEvent(eventClass);
                checkArgument(!transitionMapEntriesForEvent.isEmpty(), "No transition found for given event " + describe(event));
                Optional<Transition> transition = findTransition(currentState, transitionMapEntriesForEvent);
                if (transition.isPresent()) {
                    Transition selectedTransition = transition.orElseThrow();
                    Optional<State> targetState = selectedTransition.getTargetState();
                    if (!selectedTransition.isInternal()) {
                        State newState = targetState.orElseThrow();
                        checkArgument(newState.getOrdinal() > currentState.getOrdinal(),
                                "The target state ordinal must be higher than the current state ordinal. " +
                                        "currentState=%s, targetState=%s", currentState, newState);
                    }
                    Optional<Class<? extends EventHandler<? extends Event>>> eventHandlerClass =
                            selectedTransition.getEventHandlerClass();
                    if (eventHandlerClass.isPresent()) {
                        @SuppressWarnings("unchecked")
                        EventHandler<E> eventHandler = newEventHandlerFromClass((Class<? extends EventHandler<E>>) eventHandlerClass.get());
                        String eventHandlerName = eventHandler.getClass().getSimpleName();
                        log.info("Handle {} at {}", event.getClass().getSimpleName(), eventHandlerName);
                        eventHandler.handle(event);
                    }

                    if (selectedTransition.isInternal()) {
                        model.eventQueue.remove(event);
                        onEventApplied(event);
                        log.info("Internal transition completed at state {}", currentState);
                    } else {
                        State newState = targetState.orElseThrow();
                        onEventApplied(event);
                        log.info("Transition completed to new state {}", newState);
                        // The new state and the type are set before the event leaves the queue, so a write which no
                        // longer finds a queued event finds the new state and the type (FsmModel.snapshot). An event
                        // which handle applies directly was never queued unless its owner wrote it ahead
                        // (replaceQueuedEvents), so a write while the observers of the new state run can hold that
                        // state without the type. It does not cover the other data of the model, which the handler
                        // changed before. An observer of the state runs while the event is still queued, so it must
                        // not call handle or handleQueuedEvents: they could apply the event again if it has a
                        // transition from the new state.
                        model.setNewState(newState);
                        if (!newState.isFinalState()) {
                            model.processedEventTypes.add(eventClass.getName());
                        }
                        model.eventQueue.remove(event);
                        if (newState.isFinalState()) {
                            model.processedEventTypes.clear();
                            model.eventQueue.clear();
                        } else {
                            // We do not queue an event of a processed type (addToEventQueue), so we remove a queued
                            // one as well. It remains when a new event of the type was applied before the queued
                            // events, for example after the model was restored with its event queue.
                            model.eventQueue.removeIf(queuedEvent -> queuedEvent.getClass().equals(eventClass));
                            // Apply all pending events to see if any of those match our current state.
                            // If an exception is thrown by the processed pending event it will get thrown to the
                            // caller. This would be a different triggering event as the event which cause
                            // the exception (the one from the queue).
                            handleQueuedEvents();
                        }
                    }
                } else {
                    addToEventQueue(event, currentState);
                }
            } catch (Exception exception) {
                FailedEventHandling handling = event instanceof FsmErrorEvent
                        ? FailedEventHandling.FAIL
                        : decideFailedEvent(event, exception);
                if (handling == FailedEventHandling.KEEP) {
                    // The state stays and the event waits in the queue for a later handleQueuedEvents. A handler
                    // changes the model only after all its checks and calls passed, except for data which its owner
                    // writes ahead on purpose, such as the write-ahead marker of a MuSig trade.
                    log.warn("Handling {} failed. We keep the state and the event for a retry.", describe(event),
                            exception);
                    model.eventQueue.add(event);
                    return;
                }
                if (handling == FailedEventHandling.DROP) {
                    // A dropped event can come from a peer, so the warning names the exception type only
                    log.warn("Handling {} failed with {}. We keep the state and drop the event.", describe(event),
                            exception.getClass().getSimpleName());
                    log.debug("Handling {} failed", describe(event), exception);
                    model.eventQueue.remove(event);
                    return;
                }
                log.error("Error at handling {}.", describe(event), exception);
                FsmException fsmException = new FsmException(exception, event);
                // In case of an exception we fire the FsmErrorEvent to trigger an error state.
                // We apply that only if the event which triggered the exception was not the FsmErrorEvent itself
                // to avoid potential recursive calls if the error handling code causes a follow-up exception.
                if (!(event instanceof FsmErrorEvent)) {
                    persist();
                    handle(new FsmErrorEvent(fsmException));
                }
                // We throw the exception to allow specific error handling to the implementation class.
                throw fsmException;
            } finally {
                persist();
            }
        }
    }

    /**
     * Applies the queued events to the current state. An event which has no transition from the current state stays in
     * the queue. The Fsm calls it after each change of the state. The owner of a persisted model calls it after it
     * restored the model with its event queue, as the restored state can already have a transition for a queued event.
     */
    public void handleQueuedEvents() {
        synchronized (this) {
            // We iterate over a copy, as handle changes the queue. A nested call, which runs after each change of the
            // state, can have applied or removed an event of the copy. Such an event is no longer queued, so we skip it.
            for (Event event : new HashSet<>(model.getEventQueue())) {
                if (model.eventQueue.contains(event)) {
                    handle(event);
                }
            }
        }
    }

    /**
     * Removes the queued events. The owner of the model calls it when the model will not be handled anymore, for
     * example when a trade is closed, so that the model does not keep events which it can never apply.
     */
    public void clearEventQueue() {
        synchronized (this) {
            model.eventQueue.clear();
        }
    }

    /**
     * Removes the queued events of exactly the given type and keeps the others, for example a queued message whose data
     * the owner of the model redacts. Returns whether it removed an event.
     */
    public boolean removeQueuedEvents(Class<? extends Event> eventClass) {
        synchronized (this) {
            return model.eventQueue.removeIf(event -> event.getClass().equals(eventClass));
        }
    }

    /**
     * Puts the event into the event queue and removes the other queued events of its type. For an owner which writes
     * the event of a running handler ahead, before the handler has an effect which a restart must not lose. The event
     * is added first, so a write of the model in another thread never finds the queue without an event of the type
     * which was queued before.
     */
    protected void replaceQueuedEvents(Event event) {
        synchronized (this) {
            model.eventQueue.add(event);
            model.eventQueue.removeIf(queued -> queued.getClass().equals(event.getClass()) && !queued.equals(event));
        }
    }

    /**
     * Puts the event into the event queue without handling it, by the rules of the queue: at most one event of a type,
     * the first one, and no event of a processed type. For an owner which must not apply an event now, for example a
     * peer's message while trading is restricted; a later run of the queue applies it. Nothing is held in a final state
     * or for a type without any transition. Writes the model if the queue changed. Returns whether the event is queued.
     */
    protected boolean holdEvent(Event event) {
        synchronized (this) {
            Class<? extends Event> eventClass = event.getClass();
            if (model.getState().isFinalState() || findTransitionMapEntriesForEvent(eventClass).isEmpty()) {
                return false;
            }
            if (model.eventQueue.contains(event)) {
                return true;
            }
            if (model.processedEventTypes.contains(eventClass.getName()) || isOtherEventOfTypeQueued(event)) {
                return false;
            }
            model.eventQueue.add(event);
            persist();
            return true;
        }
    }

    protected abstract void persist();

    /**
     * The configured transitions, each once, also when it has several source states. A source of a transition which
     * {@link #fromAny()} configured is {@link State.FsmState#ANY}. Read only: for checks of the transition tables, for
     * example in tests which pin them. The transitions are configured before the Fsm handles an event, so this does
     * not take the monitor, which a handler holds while it runs. So call it only after the Fsm is configured: adding a
     * transition while another thread reads them is not supported.
     */
    public Set<Transition> getTransitions() {
        return Set.copyOf(transitionMap.values());
    }

    /**
     * The handler class of the transition which the event would take from the current state, without handling the
     * event. Empty if the current state is final, if no transition from the current state matches, or if the matching
     * transition has no handler. A subclass uses it to run a handler in steps of its own before it hands the event to
     * {@link #handle}.
     */
    protected Optional<Class<? extends EventHandler<? extends Event>>> findEventHandlerClass(Event event) {
        return findTransition(event).flatMap(Transition::getEventHandlerClass);
    }

    /**
     * The transition which the event would take from the current state, the one which {@link #handle} applies, without
     * handling the event. Empty if the current state is final or if no transition from the current state matches. A
     * subclass uses it to decide about an event by the transition it would take.
     */
    protected Optional<Transition> findTransition(Event event) {
        synchronized (this) {
            State currentState = model.getState();
            if (event == null || currentState == null || currentState.isFinalState()) {
                return Optional.empty();
            }
            return findTransition(currentState, findTransitionMapEntriesForEvent(event.getClass()));
        }
    }

    /**
     * Decides what a failed event does. FAIL is the error transition. KEEP and DROP keep the current state, fire no
     * {@link FsmErrorEvent} and throw no exception: KEEP puts the event into the event queue, and the owner applies it
     * later with {@link #handleQueuedEvents()}; DROP discards it, also from the queue. KEEP adds the event without the
     * bound of one event per type, so an override which returns KEEP must return DROP instead for a further event of a
     * queued type. The default is FAIL for every failure. Not called for a failed FsmErrorEvent. Called under the
     * monitor of the Fsm; it must not block.
     */
    protected FailedEventHandling decideFailedEvent(Event event, Exception exception) {
        return FailedEventHandling.FAIL;
    }

    /**
     * Called under the monitor of the Fsm after the handler of a transition completed and before the new state and the
     * queued events are applied. For a state-changing transition the event is still in the queue if it came from
     * there; for an internal transition it was removed. So an override must not call {@link #handle} or
     * {@link #handleQueuedEvents()}, and neither must an observer of the state of the model.
     */
    protected void onEventApplied(Event event) {
    }

    /**
     * Adds an event which has no transition from the current state to the event queue, so that a later state can apply
     * it. A state-changing transition records the type of its event as processed, and an event of a processed type is
     * not queued. The queue holds at most one event of each type: it keeps the first, also for a type with an internal
     * transition, which does not record its type. The sender of an event, for example the peer of a trade, can send
     * copies with other content or other message IDs. Without that rule the copies would grow the queue without limit.
     * The protocols accept one valid event of such a type (docs/specifications/trade/queued-trade-messages.md, rule 6).
     */
    private void addToEventQueue(Event event, State currentState) {
        Class<? extends Event> eventClass = event.getClass();
        if (model.processedEventTypes.contains(eventClass.getName())) {
            log.info("We did not find a transition with state {} and event {}. An event of that type was processed " +
                    "already, so we do not add it to the eventQueue.", currentState, eventClass.getSimpleName());
            return;
        }
        if (isOtherEventOfTypeQueued(event)) {
            log.info("We did not find a transition with state {} and event {}. The eventQueue holds an event of " +
                    "that type already, so we do not add it.", currentState, eventClass.getSimpleName());
            return;
        }
        log.info("We did not find a transition with state {} and event {}. " +
                        "We add the event to the eventQueue for potential later processing.",
                currentState, eventClass.getSimpleName());
        model.eventQueue.add(event);
    }

    private boolean isOtherEventOfTypeQueued(Event event) {
        return model.eventQueue.stream()
                .anyMatch(queuedEvent -> queuedEvent.getClass().equals(event.getClass()) && !queuedEvent.equals(event));
    }

    public TransitionBuilder<M> addTransition() {
        return new TransitionBuilder<>(this);
    }

    public TransitionBuilder<M> fromAny() {
        return new TransitionBuilder<>(this).from(State.FsmState.ANY);
    }

    public TransitionBuilder<M> from(State sourceState) {
        return new TransitionBuilder<>(this).fromStates(sourceState);
    }

    public TransitionBuilder<M> fromStates(State... sourceStates) {
        return new TransitionBuilder<>(this).fromStates(sourceStates);
    }

    // The description parma is not used, it serves in the protocol config to give additional context info about the path
    public TransitionBuilder<M> path(String description) {
        return new TransitionBuilder<>(this);
    }

    abstract protected <E extends Event> EventHandler<E> newEventHandlerFromClass(Class<? extends EventHandler<E>> handlerClass)
            throws NoSuchMethodException, InvocationTargetException, InstantiationException, IllegalAccessException;

    private Set<Map.Entry<Pair<State, Class<? extends Event>>, Transition>> findTransitionMapEntriesForEvent(Class<? extends Event> eventClass) {
        return transitionMap.entrySet().stream()
                .filter(e -> e.getKey().getSecond().equals(eventClass))
                .collect(Collectors.toSet());
    }

    private Optional<Transition> findTransition(State currentState,
                                                Set<Map.Entry<Pair<State, Class<? extends Event>>, Transition>> transitionMapEntriesForEvent) {
        return transitionMapEntriesForEvent.stream()
                .filter(e -> e.getKey().getFirst().equals(currentState) || e.getKey().getFirst().isAnyState())
                .map(Map.Entry::getValue)
                .findAny();
    }

    private void insertTransition(Transition transition) {
        try {
            checkArgument(transition.isValid(), "Invalid transition. transition=%s", transition);
            transition.getSourceStates().forEach(sourceState -> {
                Pair<State, Class<? extends Event>> pair = new Pair<>(sourceState, transition.getEventClass());
                checkArgument(!transitionMap.containsKey(pair),
                        "A transition exists already with the state/event pair. pair=%s", pair);
                transitionMap.put(pair, transition);
            });
        } catch (IllegalArgumentException e) {
            throw new FsmConfigException(e);
        }
    }

    public static class TransitionBuilder<M extends FsmModel> {
        private final Transition transition;
        private final Fsm<M> fsm;

        private TransitionBuilder(Fsm<M> fsm) {
            this.fsm = fsm;
            transition = new Transition();
        }

        public TransitionBuilder<M> from(State sourceState) {
            if (sourceState == null) {
                throw new FsmConfigException("sourceState must not be null");
            }
            return fromStates(sourceState);
        }

        public TransitionBuilder<M> fromAny() {
            from(State.FsmState.ANY);
            return this;
        }

        public TransitionBuilder<M> fromStates(State... sourceStates) {
            if (sourceStates == null) {
                throw new FsmConfigException("sourceStates must not be null");
            }
            if (sourceStates.length == 0) {
                throw new FsmConfigException("sourceStates must not be empty");
            }
            transition.setSourceStates(Set.of(sourceStates));
            return this;
        }

        public TransitionBuilder<M> on(Class<? extends Event> eventClass) {
            transition.setEventClass(eventClass);
            return this;
        }

        public TransitionBuilder<M> run(Class<? extends EventHandler<? extends Event>> eventHandlerClass) {
            if (eventHandlerClass == null) {
                throw new FsmConfigException("eventHandlerClass must not be null");
            }
            transition.setEventHandlerClass(Optional.of(eventHandlerClass));
            return this;
        }

        public TransitionBuilder<M> to(State targetState) {
            transition.setTargetState(targetState);
            fsm.insertTransition(transition);
            return this;
        }

        /**
         * Runs an internal transition without changing the current state. The event is consumed without recording its
         * class as processed, so later events of the same class can still be handled.
         */
        public TransitionBuilder<M> stay() {
            transition.markInternal();
            fsm.insertTransition(transition);
            return this;
        }

        // The paths param is not used. It is just to allow nesting the paths inside the branch for better readability.
        public TransitionBuilder<M> branch(Object... paths) {
            return this;
        }

        public TransitionBuilder<M> then() {
            return new TransitionBuilder<>(fsm);
        }
    }

    // Events can be network messages, for example trade messages with the payment account data of the peer. Users
    // share their log files, and exception messages reach the logs and error reports. So we name only the type.
    private static String describe(Event event) {
        return event == null ? "null" : event.getClass().getSimpleName();
    }
}

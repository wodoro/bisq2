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
import bisq.common.fsm.FailedEventHandling;
import bisq.common.fsm.FsmErrorEvent;
import bisq.common.fsm.FsmException;
import bisq.common.fsm.Transition;
import bisq.common.mu_sig.MusigdException;
import bisq.common.mu_sig.MusigdOutcome;
import bisq.common.mu_sig.MusigdReason;
import bisq.common.util.StringUtils;
import bisq.trade.ServiceProvider;
import bisq.trade.exceptions.TradeProtocolException;
import bisq.trade.exceptions.TradeProtocolFailure;
import bisq.trade.mu_sig.MuSigCommitPosition;
import bisq.trade.mu_sig.MuSigCustomPayoutAcceptance;
import bisq.trade.mu_sig.MuSigCustomPayoutEligibility;
import bisq.trade.mu_sig.MuSigDaemonProblem;
import bisq.trade.mu_sig.MuSigDepositTxStatus;
import bisq.trade.mu_sig.MuSigOwnWarningTxEligibility;
import bisq.trade.mu_sig.MuSigOwnWarningTxOutcome;
import bisq.trade.mu_sig.MuSigStepDecision;
import bisq.trade.mu_sig.MuSigTrade;
import bisq.trade.mu_sig.MuSigTradeService;
import bisq.trade.mu_sig.MuSigTradeTaskLanes;
import bisq.trade.mu_sig.events.MuSigPeerErrorReportAfterMarkerEvent;
import bisq.trade.mu_sig.events.MuSigPeerErrorReportAfterMarkerEventHandler;
import bisq.trade.mu_sig.events.MuSigReportErrorMessageHandler;
import bisq.trade.mu_sig.events.MuSigTradeEvent;
import bisq.trade.mu_sig.events.blockchain.MakersAccountPayloadSender;
import bisq.trade.mu_sig.events.buyer.PaymentInitiatedEvent;
import bisq.trade.mu_sig.events.mediation.CustomPayoutClosedEvent;
import bisq.trade.mu_sig.events.mediation.CustomPayoutClosedEventHandler;
import bisq.trade.mu_sig.events.mediation.CustomPayoutFinalizationEvent;
import bisq.trade.mu_sig.events.mediation.MediationResultAcceptedEvent;
import bisq.trade.mu_sig.events.seller.PaymentReceiptConfirmedEvent;
import bisq.trade.mu_sig.events.taker.MuSigTakeOfferEvent;
import bisq.trade.mu_sig.events.taker.PublishDepositTxEvent;
import bisq.trade.mu_sig.events.taker.TakersDepositMessageSender;
import bisq.trade.mu_sig.events.warning_path.MuSigWarningPathEvent;
import bisq.trade.mu_sig.events.warning_path.MuSigWarningPathEventHandler;
import bisq.trade.mu_sig.events.warning_path.OwnClaimClosedEvent;
import bisq.trade.mu_sig.events.warning_path.OwnRedirectClosedEvent;
import bisq.trade.mu_sig.events.warning_path.OwnWarningTxPostedEvent;
import bisq.trade.mu_sig.events.warning_path.PeersClaimClosedEvent;
import bisq.trade.mu_sig.events.warning_path.PeersRedirectClosedEvent;
import bisq.trade.mu_sig.events.warning_path.PeersWarningTxSeenEvent;
import bisq.trade.mu_sig.events.warning_path.PenaltyClosedEvent;
import bisq.trade.mu_sig.events.warning_path.PublishOwnWarningTxEvent;
import bisq.trade.mu_sig.events.warning_path.PublishOwnWarningTxEventHandler;
import bisq.trade.mu_sig.handler.MuSigDaemonStep;
import bisq.trade.mu_sig.handler.MuSigStepGuard;
import bisq.trade.mu_sig.messages.network.CooperativeClosureMessage_G;
import bisq.trade.mu_sig.messages.network.MuSigReportErrorMessage;
import bisq.trade.mu_sig.messages.network.PaymentReceivedMessage_F;
import bisq.trade.mu_sig.messages.network.SendAccountPayloadAndDepositTxMessage;
import bisq.trade.mu_sig.messages.network.SendAccountPayloadMessage;
import bisq.trade.mu_sig.messages.network.SetupTradeMessage_C;
import bisq.trade.mu_sig.messages.network.SetupTradeMessage_D;
import bisq.trade.mu_sig.messages.network.handler.buyer.PaymentReceivedMessage_F_OnTheWarningPathHandler;
import bisq.trade.mu_sig.messages.network.handler.maker.SendAccountPayloadAndDepositTxMessage_AfterDepositConfirmationHandler;
import bisq.trade.mu_sig.messages.network.handler.seller.CooperativeClosureMessage_G_OnTheWarningPathHandler;
import bisq.trade.mu_sig.messages.network.handler.taker.SendAccountPayloadMessage_AfterDepositConfirmationHandler;
import bisq.trade.protocol.TradeProtocol;
import bisq.trade.protocol.messages.TradeMessage;
import com.google.common.annotations.VisibleForTesting;
import lombok.extern.slf4j.Slf4j;

import javax.annotation.Nullable;

import java.lang.reflect.InvocationTargetException;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.function.BooleanSupplier;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static com.google.common.base.Preconditions.checkState;

/**
 * The monitor of a protocol instance (its {@code synchronized (this)}, the Fsm monitor) guards the trade state and the
 * event queue. The desktop also takes it on the JavaFX thread: {@link #findHeldPeerMessages} and {@link #isStepKept}
 * read under it at each state change and every 1 to 2 seconds while a trade is shown. So code under the monitor must
 * not block: daemon calls, waits for store writes and other blocking I/O run outside of it (step-failures.md rules 22
 * to 25), and a wait under it uses {@code wait()}, which releases the monitor ({@code awaitNoStepInFlight}).
 */
@Slf4j
public abstract class MuSigProtocol extends TradeProtocol<MuSigTrade> {
    // Peers must use the same version (exact match), so bump it only when a fee, deposit or receiver
    // rule changes, not for a change that keeps peers compatible. 2.0.0 is not released yet and is still
    // open: the fee rate agreement of messages A and B came within it, so builds of 2.0.0 before and after
    // it cannot set up a trade with each other (FEE_RATE_NOT_AGREED). From the first release on the
    // rules of a version are frozen; musigd accepts only the versions of its SUPPORTED_PROTOCOL_VERSIONS,
    // so a bump needs that list raised in bisq-musig first (fee-rate-agreement.md, wire format).
    // A committed trade drops a peer message whose type no state of the role takes (queued-trade-messages.md rule 9),
    // so a new message type of a role needs a bump as well and is sent only in trades of the new version.
    public static final String VERSION = "2.0.0";
    // The states of the taker's copies of its deposit message (deposit-confirmation.md rule 8c). Not
    // SELLER_RECEIVED_INITIATED_PAYMENT_MESSAGE: message E comes only from a maker which took the deposit message
    private static final Set<MuSigTradeState> TAKERS_DEPOSIT_MESSAGE_COPY_STATES = EnumSet.of(
            MuSigTradeState.DEPOSIT_TX_CONFIRMED,
            MuSigTradeState.CUSTOM_PAYOUT_SIGNED,
            MuSigTradeState.OWN_WARNING_TX_POSTED,
            MuSigTradeState.PEERS_WARNING_TX_SEEN);
    // Not derived: about 30 minutes on mainnet, so that a normal trade, whose maker answers within about a block,
    // sends no copy, and only a reorg of three blocks takes back the DepositTx which a copy names
    static final int TAKERS_DEPOSIT_MESSAGE_COPY_CONFIRMATIONS = 3;

    /**
     * The contract which both traders signed pins the version of the trade (INV-0008-14), so every setup message of the
     * peer must carry it (INV-0007-09). Checked before the message is read further or musigd is called.
     *
     * @throws IllegalArgumentException if the peer uses another version
     * @throws TradeProtocolException   if this build does not run the pinned one
     */
    public static void verifyPinnedVersion(MuSigTrade trade, String peersVersion) {
        if (!trade.getContract().getTradeProtocolVersion().equals(peersVersion)) {
            throw new IllegalArgumentException("The peer uses another MuSig protocol version than the contract: "
                    + StringUtils.sanitizeForLog(peersVersion));
        }
        verifyBuildRunsPinnedVersion(trade);
    }

    /**
     * The fee, deposit and receiver rules are frozen per released version (see {@link #VERSION}), and an update of the
     * app to another version can come between two steps of a setup. A trade before the commit point ends then, so that
     * no message leaves with a version whose rules this build does not run. A committed trade keeps its pinned version.
     *
     * @throws TradeProtocolException if the trade is not committed and its contract pins another version
     */
    public static void verifyBuildRunsPinnedVersion(MuSigTrade trade) {
        String pinnedVersion = trade.getContract().getTradeProtocolVersion();
        if (!trade.isCommitted() && !VERSION.equals(pinnedVersion)) {
            // The text goes to the trade peer as well
            throw new TradeProtocolException("The trader who ended the trade runs another MuSig protocol version ("
                    + VERSION + ") than the trade (" + StringUtils.sanitizeForLog(pinnedVersion)
                    + "). Before a new trade, both traders have to run the same version.",
                    TradeProtocolFailure.PROTOCOL_VERSION_MISMATCH);
        }
    }

    // Over all states of the role. Set after the constructor of Fsm, which configures the transitions
    private final Set<Class<? extends Event>> eventTypesWithTransition;
    // Guarded by this. The step whose daemon calls run outside of the monitor, null if none
    @Nullable
    private PreparedStep stepInFlight;
    // Guarded by this. The daemon steps which arrived under the monitor or while a step was in flight, in their order
    private final Set<Event> deferredSteps = new LinkedHashSet<>();
    // Guarded by this. The messages whose step ran and which wait behind an acceptance in doubt without a record of
    // their own (step-failures.md rule 8a), so that a later ban does not hold them. Memory only
    private final Set<Event> messagesKeptBehindTheDoubt = new LinkedHashSet<>();
    // Guarded by this. The queued steps whose refusal behind an acceptance in doubt was logged as an error. The
    // reconciliation runs the queue once per minute while the doubt lasts, so a refusal of a later run is logged at
    // info. Memory only
    private final Set<Event> refusalsLoggedBehindTheDoubt = new LinkedHashSet<>();
    // Under the monitor. Every entry of an acceptance of the mediation result into the protocol counts (the user's, the
    // replay, a queued one, and one whose result was discarded; a deferred one counts again when it runs), so that the
    // reconciliation of an acceptance in doubt sees one which ran between its status reads, also one which left no
    // record. A second count of one acceptance only starts the wait of the fence again
    private long mediationResultAcceptanceRuns;
    // Guarded by this. The handler which Fsm.handle uses for the transition of the event in applyEvent
    @Nullable
    private EventHandler<? extends Event> preparedHandler;
    // Guarded by this
    private boolean retired;

    public MuSigProtocol(ServiceProvider serviceProvider, MuSigTrade model) {
        super(VERSION, serviceProvider, model);

        eventTypesWithTransition = getTransitions().stream()
                .map(Transition::getEventClass)
                .collect(Collectors.toUnmodifiableSet());
    }

    /**
     * A peer's error report ends the trade in FAILED_AT_PEER only before the commit point. After it the peer can
     * publish the DepositTx, so the report is recorded and the trade goes on (ADR-0009 D3 R4, INV-0009-29).
     */
    protected void configPeerErrorReport() {
        fromStates(MuSigTradeState.nonFinalStates(false))
                .on(MuSigReportErrorMessage.class)
                .run(MuSigReportErrorMessageHandler.class)
                .to(MuSigTradeState.FAILED_AT_PEER);

        fromStates(MuSigTradeState.nonFinalStates(true))
                .on(MuSigReportErrorMessage.class)
                .run(MuSigReportErrorMessageHandler.class)
                .stay();

        // The write-ahead marker makes the trade committed before its state shows it (ADR-0009 R1, see handle)
        fromStates(MuSigTradeState.nonFinalStates(false))
                .on(MuSigPeerErrorReportAfterMarkerEvent.class)
                .run(MuSigPeerErrorReportAfterMarkerEventHandler.class)
                .stay();
    }

    /**
     * The taker's late account data of the maker (deposit-confirmation.md rule 8). The taker moves to
     * DEPOSIT_TX_CONFIRMED on its own confirmation of the DepositTx, so the maker's data can arrive in any open state
     * from there on. The trade keeps its state and stores the data once. Taker tables only: the maker sends this
     * message and takes none (QueuedTradeMessageTableTest).
     */
    protected void configTakersLateAccountPayload() {
        checkState(!getModel().isMaker(), "Only a taker takes the maker's account data after the confirmation");
        MuSigTradeState[] sources = Arrays.stream(MuSigTradeState.values())
                .filter(MuSigTradeState::isAfterDepositConfirmation)
                .toArray(MuSigTradeState[]::new);
        fromStates(sources)
                .on(SendAccountPayloadMessage.class)
                .run(SendAccountPayloadMessage_AfterDepositConfirmationHandler.class)
                .stay();
    }

    /**
     * The taker's late account data of the maker (deposit-confirmation.md rule 8b). The maker moves to
     * DEPOSIT_TX_CONFIRMED on its own confirmation of the DepositTx, and can follow the Warning path before, so the
     * taker's message can arrive in any open state from there on. The trade keeps its state and stores the account data
     * once. Maker tables only: the taker sends this message and takes none (QueuedTradeMessageTableTest).
     */
    protected void configMakersLateAccountPayload() {
        checkState(getModel().isMaker(), "Only a maker takes the taker's account data after the confirmation");
        MuSigTradeState[] sources = Arrays.stream(MuSigTradeState.values())
                .filter(MuSigTradeState::isAfterDepositConfirmation)
                .toArray(MuSigTradeState[]::new);
        fromStates(sources)
                .on(SendAccountPayloadAndDepositTxMessage.class)
                .run(SendAccountPayloadAndDepositTxMessage_AfterDepositConfirmationHandler.class)
                .stay();
    }

    /**
     * The Warning path (ADR-0004 D6, warning-path.md): musigd posts, answers and claims from the chain, and the trade
     * follows it from every open state past the commit point (MuSigDaemonClosure). A trade can learn the daemon's state
     * late, after a restart, so every target is reachable from every lower open state. The one move between the
     * Warning states is from the own to the peer's (ConflictingWarning), and the signed custom payout which confirmed
     * instead of the own Warning Tx (ConflictingCustomPayout) closes the trade Custom.
     */
    protected void configWarningPath() {
        List<MuSigWarningPathEvent> events = List.of(new OwnWarningTxPostedEvent(), new PeersWarningTxSeenEvent(),
                new OwnRedirectClosedEvent(), new PeersRedirectClosedEvent(), new OwnClaimClosedEvent(),
                new PeersClaimClosedEvent(), new PenaltyClosedEvent());
        for (MuSigWarningPathEvent event : events) {
            MuSigTradeState target = event.getTargetState();
            MuSigTradeState[] sources = Arrays.stream(MuSigTradeState.nonFinalStates(true))
                    .filter(source -> source.getOrdinal() < target.getOrdinal())
                    .toArray(MuSigTradeState[]::new);
            fromStates(sources)
                    .on(event.getClass())
                    .run(MuSigWarningPathEventHandler.class)
                    .to(target);
        }

        // The own Warning Tx (warning-path.md rule 20): from the states in which musigd moves to the own Warning state,
        // and in that state to submit the decided tx again. In every other open state past the commit point the
        // step's check refuses it, so that the event is dropped instead of waiting in the event queue
        boolean isBuyer = getModel().isBuyer();
        for (MuSigTradeState source : MuSigTradeState.nonFinalStates(true)) {
            if (MuSigOwnWarningTxEligibility.isPossibleInState(source, isBuyer)) {
                from(source)
                        .on(PublishOwnWarningTxEvent.class)
                        .run(PublishOwnWarningTxEventHandler.class)
                        .to(MuSigTradeState.OWN_WARNING_TX_POSTED);
            } else {
                from(source)
                        .on(PublishOwnWarningTxEvent.class)
                        .run(PublishOwnWarningTxEventHandler.class)
                        .stay();
            }
        }

        from(MuSigTradeState.OWN_WARNING_TX_POSTED)
                .on(CustomPayoutClosedEvent.class)
                .run(CustomPayoutClosedEventHandler.class)
                .to(MuSigTradeState.CUSTOM_PAYOUT_CLOSED_TRADE);

        // The peer's key share of a late closing message lets musigd answer the peer's Warning Tx with the Penalty Tx
        // (MuSigKeyShareOnTheWarningPath). Also in the own Warning state, as ConflictingWarning moves it to the peer's
        if (getModel().isBuyer()) {
            fromStates(MuSigTradeState.OWN_WARNING_TX_POSTED, MuSigTradeState.PEERS_WARNING_TX_SEEN)
                    .on(PaymentReceivedMessage_F.class)
                    .run(PaymentReceivedMessage_F_OnTheWarningPathHandler.class)
                    .stay();
        } else {
            fromStates(MuSigTradeState.OWN_WARNING_TX_POSTED, MuSigTradeState.PEERS_WARNING_TX_SEEN)
                    .on(CooperativeClosureMessage_G.class)
                    .run(CooperativeClosureMessage_G_OnTheWarningPathHandler.class)
                    .stay();
        }
    }

    @Override
    protected <E extends Event> EventHandler<E> newEventHandlerFromClass(Class<? extends EventHandler<E>> handlerClass) {
        if (preparedHandler != null) {
            // The handler of a step whose daemon calls ran outside of the monitor (applyEvent)
            @SuppressWarnings("unchecked")
            EventHandler<E> handler = (EventHandler<E>) preparedHandler;
            preparedHandler = null;
            return handler;
        }
        try {
            return handlerClass.getDeclaredConstructor(ServiceProvider.class, MuSigTrade.class).newInstance(serviceProvider, model);
        } catch (InstantiationException | IllegalAccessException | InvocationTargetException |
                 NoSuchMethodException e) {
            throw new MuSigProtocolException(e);
        }
    }

    /**
     * Handles the event. The handler of a {@link MuSigDaemonStep} runs in three parts (step-failures.md rules 22 to
     * 25): its checks under the monitor, its daemon calls after the monitor and the lane of the trade are released,
     * and its commit under the monitor again, only if the trade is still in the state in which the step started.
     * Otherwise the result of the calls is discarded and the event is handled again from the new state. One step of a
     * trade runs its calls at a time; a step which arrives meanwhile, or under the monitor, waits and runs after it.
     */
    @Override
    public void handle(Event event) {
        if (Thread.holdsLock(this)) {
            // From the queued events or the automatic step of a transition, or from a caller which holds the monitor
            handleOrPrepare(event, true);
            return;
        }
        Optional<PreparedStep> step;
        synchronized (this) {
            step = handleOrPrepare(event, false);
        }
        step.ifPresent(this::runStep);
        runDeferredSteps();
    }

    /**
     * Runs the steps which waited for the monitor or for the step in flight. The trade service calls it at the end of
     * each task of the trade, after a monitor which it held is released. Does nothing under the monitor.
     */
    public void runDeferredSteps() {
        if (Thread.holdsLock(this)) {
            return;
        }
        while (true) {
            Optional<PreparedStep> step;
            synchronized (this) {
                if (stepInFlight != null || deferredSteps.isEmpty()) {
                    return;
                }
                Iterator<Event> iterator = deferredSteps.iterator();
                Event next = iterator.next();
                iterator.remove();
                step = handleOrPrepare(next, false);
            }
            step.ifPresent(this::runStep);
        }
    }

    /**
     * The trade service removed the trade. A step in flight discards its result, and no deferred or new step calls
     * the daemon.
     */
    public void retire() {
        synchronized (this) {
            retired = true;
            deferredSteps.clear();
        }
    }

    /**
     * Waits until no step has its daemon calls in flight, so that the caller, which then checks the trade and acts on
     * it, sees the result of the step. For the trade service, which holds the monitor once and runs no handler of the
     * protocol meanwhile, as the wait releases the monitor. The thread of the step in flight does not wait.
     */
    public void awaitNoStepInFlight() {
        checkState(Thread.holdsLock(this), "The caller must hold the monitor of the protocol");
        while (stepInFlight != null && stepInFlight.thread() != Thread.currentThread()) {
            try {
                wait();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException("Interrupted while trade " + getModel().getId() +
                        " waited for its step in flight", e);
            }
        }
    }

    @Override
    public void handleQueuedEvents() {
        super.handleQueuedEvents();
        runDeferredSteps();
    }

    // Under the monitor. Handles the event, defers it, or returns the step whose daemon calls the caller runs next. A
    // peer's message passes the gate first, before a handler without daemon calls applies it at once
    private Optional<PreparedStep> handleOrPrepare(Event event, boolean nested) {
        if (event instanceof MediationResultAcceptedEvent) {
            mediationResultAcceptanceRuns++;
        }
        Event routedEvent = toEventOfCommitPosition(event);
        if (event instanceof TradeMessage && retired) {
            // A late task must not write into a trade which the trade service removed
            log.info("We drop the {} of trade {}, which was removed.", describe(event), getModel().getId());
            return Optional.empty();
        }
        if (isPeerMessageWithoutTransition(routedEvent)) {
            dropPeerMessageWithoutTransition(routedEvent);
            return Optional.empty();
        }
        // The drop above reads the routed event, the gate the raw one: a report at the marker is routed to an event
        // which is no trade message, and the raw report is the one in the queue
        if (event instanceof TradeMessage message && !passesTheGate(message)) {
            return Optional.empty();
        }
        Optional<Class<? extends EventHandler<? extends Event>>> handlerClass = findEventHandlerClass(routedEvent);
        boolean isDaemonStep = handlerClass.filter(MuSigDaemonStep.class::isAssignableFrom).isPresent();
        if (!isDaemonStep) {
            applyEvent(routedEvent, null);
            // The Fsm removes the routed event, which was never queued. The raw one would run again at each run of the
            // queue
            if (routedEvent != event && removeQueuedEvents(event.getClass())) {
                persist();
            }
            return Optional.empty();
        }
        MuSigTrade trade = getModel();
        if (retired) {
            log.info("We do not start the step {} of trade {}, which was removed.", describe(event), trade.getId());
            return Optional.empty();
        }
        if (stepInFlight != null || nested) {
            // The raw event, so that it is routed by the commit position when it runs
            if (canWait(event)) {
                deferredSteps.add(event);
            }
            return Optional.empty();
        }
        if (isHeldBackByTradeRestriction(event)) {
            return Optional.empty();
        }
        @SuppressWarnings("unchecked")
        MuSigDaemonStep<Event> handler = (MuSigDaemonStep<Event>) (MuSigDaemonStep<?>)
                newEventHandlerFromClass((Class<? extends EventHandler<Event>>) handlerClass.get());
        try {
            handler.prepare(routedEvent);
        } catch (RuntimeException e) {
            // The failure policy decides on failed checks as on any failed handler
            applyEvent(routedEvent, failedEvent -> {
                throw e;
            });
            return Optional.empty();
        }
        PreparedStep step = new PreparedStep(event, routedEvent, handler, trade.getTradeState(), Thread.currentThread());
        stepInFlight = step;
        return Optional.of(step);
    }

    // Under the monitor. Whether a committed trade got a peer message which no state of its role ever takes
    // (queued-trade-messages.md rule 9). Before the commit point such a message fails the setup as any failed check.
    private boolean isPeerMessageWithoutTransition(Event event) {
        MuSigTrade trade = getModel();
        return event instanceof TradeMessage
                && trade.isCommitted()
                && !trade.getTradeState().isFinalState()
                && !eventTypesWithTransition.contains(event.getClass());
    }

    // Under the monitor. In Fsm the missing transition is a failure, which the policy alerts past the commit point. The
    // peer would choose when that alert replaces the record and cancels the retry of a kept step, and would add a
    // stored copy with each message ID. The drop also removes what an earlier build stored of the type.
    private void dropPeerMessageWithoutTransition(Event event) {
        MuSigTrade trade = getModel();
        Class<? extends Event> type = event.getClass();
        log.warn("We drop the {} of trade {}, which no state of our role takes.", type.getSimpleName(), trade.getId());
        boolean changed = removeQueuedEvents(type);
        if (trade.findDaemonProblem().filter(problem -> problem.getStep().equals(type.getSimpleName())).isPresent()) {
            getServiceProvider().getMuSigTradeService().cancelKeptStep(trade);
            changed = true;
        }
        if (changed) {
            persist();
        }
    }

    // Under the monitor. A daemon step changes the state, so a second one of its type which waits for it would run
    // from the new state and be dropped. Keeping one per type, as the event queue of Fsm does, bounds the steps which
    // copies of a peer message with other message IDs can defer. A queued event waits beside a copy which is not
    // queued as well: a copy which fails is dropped without a retry (decideFailedEvent), so skipping the run of the
    // queued one would leave it without an armed retry.
    private boolean canWait(Event event) {
        Set<Event> eventQueue = getModel().getEventQueue();
        boolean isQueued = eventQueue.contains(event);
        return stepsWaitingOrInFlight(event.getClass())
                .noneMatch(other -> !isQueued || eventQueue.contains(other));
    }

    /**
     * Under the monitor, right before the step starts. The trade service refuses an action of the user under a trade
     * restriction, and fires the automatic steps of a custom payout and a lost take offer step only without one. A step which waited for the
     * monitor or for the step in flight reads the restriction again here, as a restriction can begin meanwhile
     * (trade-restrictions.md rule 1b). A queued one is a kept step: it stays with its record, and the end of the
     * restriction runs it. Another one is refused: the user acts again, and the end of the restriction fires an
     * automatic step again.
     */
    private boolean isHeldBackByTradeRestriction(Event event) {
        MuSigTrade trade = getModel();
        if (!isStepWhichATradeRestrictionHoldsBack(event)
                || !getServiceProvider().getMuSigTradeService().isTradeRestricted()) {
            return false;
        }
        if (trade.getEventQueue().contains(event)) {
            log.info("We keep the {} of trade {} queued, as trading is currently not allowed.", describe(event),
                    trade.getId());
            return true;
        }
        log.warn("We do not run the {} of trade {}, as trading is currently not allowed.", describe(event),
                trade.getId());
        // The state which the trade service set for the screen when it accepted the action
        if (event instanceof MediationResultAcceptedEvent
                && trade.customPayoutAcceptanceObservable().get() == MuSigCustomPayoutAcceptance.SIGNING) {
            trade.setCustomPayoutAcceptance(MuSigCustomPayoutAcceptance.NONE);
        }
        if (event instanceof PublishOwnWarningTxEvent
                && trade.ownWarningTxOutcomeObservable().get().equals(MuSigOwnWarningTxOutcome.PUBLISHING)) {
            trade.setOwnWarningTxOutcome(MuSigOwnWarningTxOutcome.refused(Optional.empty(), Optional.empty()));
        }
        return true;
    }

    // The resubmission of an own Warning Tx which musigd decided is chain work, which no restriction holds back
    private boolean isStepWhichATradeRestrictionHoldsBack(Event event) {
        return event instanceof MuSigTakeOfferEvent
                || event instanceof PaymentInitiatedEvent
                || event instanceof PaymentReceiptConfirmedEvent
                || event instanceof MediationResultAcceptedEvent
                || event instanceof CustomPayoutFinalizationEvent
                || (event instanceof PublishOwnWarningTxEvent
                && getModel().getTradeState() != MuSigTradeState.OWN_WARNING_TX_POSTED);
    }

    /**
     * Under the monitor. Whether the peer's message runs now (docs/specifications/trade/trade-restrictions.md rule
     * 1a, queued-trade-messages.md rules 4a and 4b). Every path of a message ends here: its task, the run of the queue
     * after a change of the state, a deferred step, the pending messages and the run again after a step in flight. So
     * the restriction and the ban are read at the moment of applying, and a message which is not applied stays queued,
     * is held in the queue, or is dropped.
     */
    private boolean passesTheGate(TradeMessage message) {
        MuSigTrade trade = getModel();
        MuSigTradeService tradeService = getServiceProvider().getMuSigTradeService();
        boolean isQueued = trade.getEventQueue().contains(message);
        boolean isRestricted = tradeService.isTradeRestricted();
        String type = describe(message);
        if (!trade.isCommitted() && isRestricted) {
            // Before the commit point nothing is lost: the setup ends by its expiry, and a held setup message would
            // sign after the lift against a stale setup. One which was queued before the restriction stays
            if (!isQueued) {
                log.warn("We drop the {} of trade {}, which is not committed, as trading is currently not allowed.",
                        type, trade.getId());
            }
            return false;
        }
        if (isHeldByTheBan(message, isQueued)) {
            // A ban can end, so the message waits in the queue; the final state clears it. A trade before its commit
            // point holds nothing new
            if (isQueued) {
                // Each run of the queue reads the ban again, so this is expected while the ban lasts
                log.info("We keep the {} of trade {} queued, as its sender is banned.", type, trade.getId());
            } else if (trade.isCommitted()) {
                hold(message);
            } else {
                log.warn("We drop the {} of trade {}, which is not committed, as its sender is banned.", type,
                        trade.getId());
            }
            return false;
        }
        if (!isRestricted) {
            return true;
        }
        switch (restrictedClassOf(message)) {
            case APPLIED -> {
                return true;
            }
            case DROPPED -> {
                log.warn("We drop the {} of trade {}, as trading is currently not allowed.", type, trade.getId());
                if (isQueued && removeQueuedEvents(message.getClass())) {
                    persist();
                }
                return false;
            }
            default -> {
                if (!isQueued) {
                    hold(message);
                }
                return false;
            }
        }
    }

    // Under the monitor. The gate and the screen read the ban and the restriction of a message here, so that both
    // apply one rule
    private boolean isHeldByTheBan(TradeMessage message, boolean isQueued) {
        return getServiceProvider().getMuSigTradeService().isSenderBanned(message.getSender())
                && !hasStarted(message, isQueued);
    }

    // Under the monitor
    private MuSigRestrictedMessageClass restrictedClassOf(TradeMessage message) {
        return MuSigRestrictedMessageClass.of(message.getClass(), findTransition(message));
    }

    // Under the monitor. A message which is held runs at the end of the restriction or the ban
    private void hold(TradeMessage message) {
        MuSigTrade trade = getModel();
        String type = describe(message);
        if (isWaitingOrInFlight(message.getClass())) {
            // The first one of its type runs or waits, and keeps its place and the record of its failure
            log.info("We drop the {} of trade {}, as one of its type runs or waits.", type, trade.getId());
        } else if (holdEvent(message)) {
            log.info("We hold the {} of trade {} until the restriction or the ban of its sender ends.", type,
                    trade.getId());
        } else if (trade.getTradeState().isFinalState()) {
            log.info("We drop the {} of trade {}, which has ended.", type, trade.getId());
        } else {
            // A committed trade drops a type which no state of its role takes before the gate, so the queue refused
            // the message by its rule of one event per type
            log.info("We drop the {} of trade {}, as one of its type is held or was processed.", type, trade.getId());
        }
    }

    // Under the monitor. The ban stops a message which never ran. A step of this node which started goes on, so that a
    // ban, which can be hostile, does not decide whether a committed trade keeps its exit: the message C or D which
    // the write-ahead marker belongs to, the kept step which the daemon problem record names (one per type), and a
    // message kept behind an acceptance in doubt, which has no record of its own
    private boolean hasStarted(TradeMessage message, boolean isQueued) {
        MuSigTrade trade = getModel();
        if (!isQueued) {
            return false;
        }
        boolean isWrittenAhead = trade.getCommitPosition() == MuSigCommitPosition.MARKER_WRITTEN
                && (message instanceof SetupTradeMessage_C || message instanceof SetupTradeMessage_D);
        boolean isKept = trade.findDaemonProblem()
                .filter(problem -> problem.getStep().equals(describe(message)))
                .isPresent();
        return isWrittenAhead || isKept || messagesKeptBehindTheDoubt.contains(message);
    }

    /**
     * Whether an accepted action of the user of this type waits in the event queue as a kept step. A trade restriction
     * keeps such a step queued and its end runs it, while it refuses an action which is not queued
     * ({@link #isHeldBackByTradeRestriction}). For the screen, which reads it on its thread; the monitor is held only
     * for the scan of the queue.
     */
    public boolean isStepKept(Class<? extends MuSigTradeEvent> stepEvent) {
        synchronized (this) {
            return getModel().getEventQueue().stream().anyMatch(stepEvent::isInstance);
        }
    }

    /**
     * The messages of the peer which wait in the event queue of this committed trade by the rule of
     * {@link #passesTheGate}: a ban of its sender holds a message which has not started, and a restriction holds a
     * message of the class HELD. A message which passes the gate only waits for the order of the protocol. A ban is
     * named over a restriction: a message which both hold runs when both have ended. The result lists only the
     * messages of the named hold. For the screen, which reads it on
     * its thread: the daemon calls and the waits for store writes run outside of the monitor (step-failures.md rules
     * 22 and 24), so the monitor is held only briefly.
     */
    public Optional<MuSigHeldPeerMessages> findHeldPeerMessages() {
        synchronized (this) {
            MuSigTrade trade = getModel();
            MuSigTradeState state = trade.getTradeState();
            if (retired || !trade.isCommitted() || state == null || state.isFinalState()) {
                return Optional.empty();
            }
            MuSigTradeService tradeService = getServiceProvider().getMuSigTradeService();
            boolean isRestricted = tradeService.isTradeRestricted();
            Set<Class<? extends TradeMessage>> heldByTheBan = new LinkedHashSet<>();
            Set<Class<? extends TradeMessage>> heldByTheRestriction = new LinkedHashSet<>();
            for (Event event : trade.getEventQueue()) {
                if (!(event instanceof TradeMessage message)) {
                    continue;
                }
                if (isHeldByTheBan(message, true)) {
                    heldByTheBan.add(message.getClass());
                }
                if (isRestricted && restrictedClassOf(message) == MuSigRestrictedMessageClass.HELD) {
                    heldByTheRestriction.add(message.getClass());
                }
            }
            if (!heldByTheBan.isEmpty()) {
                return Optional.of(new MuSigHeldPeerMessages(MuSigHeldPeerMessageCause.BAN, heldByTheBan));
            }
            if (!heldByTheRestriction.isEmpty()) {
                return Optional.of(new MuSigHeldPeerMessages(MuSigHeldPeerMessageCause.RESTRICTION,
                        heldByTheRestriction));
            }
            return Optional.empty();
        }
    }

    // Under the monitor
    private boolean isWaitingOrInFlight(Class<? extends Event> type) {
        return stepsWaitingOrInFlight(type).findAny().isPresent();
    }

    // Under the monitor
    private Stream<Event> stepsWaitingOrInFlight(Class<? extends Event> type) {
        return Stream.concat(Stream.ofNullable(stepInFlight).map(PreparedStep::event), deferredSteps.stream())
                .filter(step -> step.getClass() == type);
    }

    // Under the monitor. Whether an acceptance of the mediation result runs, waits or is kept for its retry
    public boolean isMediationResultAcceptancePending() {
        return isPending(MediationResultAcceptedEvent.class);
    }

    // Under the monitor. The number of acceptances of the mediation result which entered the protocol
    public long getMediationResultAcceptanceRuns() {
        return mediationResultAcceptanceRuns;
    }

    // Under the monitor. Whether a request of the own Warning Tx runs or waits
    public boolean isOwnWarningTxPending() {
        return isPending(PublishOwnWarningTxEvent.class);
    }

    // Under the monitor. Whether an event of the type waits in the queue of the Fsm or for the monitor, or runs
    private boolean isPending(Class<? extends Event> type) {
        return isWaitingOrInFlight(type) || getModel().getEventQueue().stream().anyMatch(type::isInstance);
    }

    @VisibleForTesting
    synchronized int countDeferredSteps() {
        return deferredSteps.size();
    }

    // Without the monitor
    private void runStep(PreparedStep step) {
        boolean applied = false;
        try {
            // The later tasks of the trade, such as a peer's error report, run meanwhile on another worker
            MuSigTradeTaskLanes.releaseCurrentLane();
            step.handler().callDaemon(step.routedEvent(), new StepGuard(step));
            synchronized (this) {
                stepInFlight = null;
                notifyAll();
                if (isCurrent(step)) {
                    applyEvent(step.routedEvent(), step.handler());
                    applied = true;
                }
            }
        } finally {
            if (!applied) {
                synchronized (this) {
                    if (stepInFlight == step) {
                        stepInFlight = null;
                        notifyAll();
                    }
                }
            }
        }
        if (!applied) {
            MuSigTrade trade = getModel();
            log.info("Trade {} left the state {} during the daemon calls of {}. We discard their result.",
                    trade.getId(), step.state(), describe(step.event()));
            // From the new state the event may have another transition, wait in the queue, or be dropped
            handle(step.event());
        }
    }

    // Under the monitor
    private void applyEvent(Event event, @Nullable EventHandler<? extends Event> handler) {
        MuSigTradeState previousState = getModel().getTradeState();
        preparedHandler = handler;
        try {
            super.handle(event);
        } catch (FsmException fsmException) {
            // We ignore the exception as we handle FsmExceptions in the base class as an error state.
            // The client need to listen for that state for error handling.
        } finally {
            preparedHandler = null;
        }
        // Only the transition into the state fires its automatic step; continueTrade fires it for a restored trade
        if (getModel().getTradeState() != previousState) {
            fireAutomaticStep();
        }
    }

    // Under the monitor. The state only moves forward, so a step which is not current never becomes current again.
    private boolean isCurrent(PreparedStep step) {
        return !retired && getModel().getTradeState() == step.state();
    }

    private static String describe(Event event) {
        return event.getClass().getSimpleName();
    }

    private Event toEventOfCommitPosition(Event event) {
        MuSigTrade trade = getModel();
        if (event instanceof MuSigReportErrorMessage report
                && trade.getCommitPosition() == MuSigCommitPosition.MARKER_WRITTEN) {
            return new MuSigPeerErrorReportAfterMarkerEvent(report);
        }
        return event;
    }

    // For tests which run the protocol without trade restrictions. A caller in production passes them, so that a halt
    // is checked under the monitor
    @VisibleForTesting
    void continueTrade() {
        continueTrade(() -> false);
    }

    /**
     * Runs the queued events and the step which the protocol fires itself. The trade service calls it for a retry, and
     * after it restored the trade, as the automatic step is not stored. The trade restrictions are checked under the
     * monitor, right before the queued events run: a halt which began after the caller checked keeps them in the event
     * queue, and the end of that halt resumes the trade (rule 4 of docs/specifications/trade/queued-trade-messages.md).
     */
    public void continueTrade(BooleanSupplier isTradingRestricted) {
        synchronized (this) {
            // Chain work, which no trading restriction holds back (ADR-0008 D6)
            resubmitOwnWarningTx();
            if (isTradingRestricted.getAsBoolean()) {
                log.warn("We do not apply the queued events of trade {} as trading is currently not allowed",
                        getModel().getId());
            } else {
                handleQueuedEvents();
                fireAutomaticStep();
            }
        }
        runDeferredSteps();
    }

    /**
     * deposit-confirmation.md rule 8a: the maker sends its account data again, as the message of its confirmation can
     * be lost, for example by a restart before the network took it, or held back by a trading restriction. Only a
     * maker in an open state from its confirmation on which holds the taker's account data: a maker moves on with its
     * confirmation also without the taker's message, and a taker which withholds the message must get nothing of the
     * maker. Only while the chain watch of this run shows the DepositTx confirmed without a conflict, so that a reorg
     * back or a conflicting spend after the confirmation does not release the data. The trade service calls it at a
     * resume, on a confirmed snapshot and after the taker's late message stored the data (rule 8b), at most once per
     * run of the app and trade. Returns whether the data was handed to the network; a failed send is logged and does
     * not hold the kept step back.
     */
    public boolean resendMakersAccountPayload() {
        synchronized (this) {
            MuSigTrade trade = getModel();
            // The set holds open states only
            if (!trade.isMaker()
                    || !trade.getTradeState().isAfterDepositConfirmation()
                    || trade.getPeer().getAccountPayload().isEmpty()
                    || trade.findDepositPaymentBlocker().isPresent()) {
                return false;
            }
            try {
                return new MakersAccountPayloadSender(serviceProvider, trade).send();
            } catch (RuntimeException e) {
                log.warn("The resend of the account data of trade {} failed", trade.getShortId(), e);
                return false;
            }
        }
    }

    /**
     * deposit-confirmation.md rule 8c: whether the taker may send its deposit message again now. Only a taker in a
     * confirmed state in which the maker can still lack the message, as a received message E proves that the maker
     * had it and the payment states need the maker's data; only while the taker does not hold the maker's account
     * data, which the maker sends only after it took the message; only while the latest snapshot of this run shows the
     * DepositTx confirmed without a conflict, with at least TAKERS_DEPOSIT_MESSAGE_COPY_CONFIRMATIONS confirmations;
     * and only while trading is not restricted. The trade service adds the cadence.
     */
    public boolean isTakersDepositMessageResendable() {
        synchronized (this) {
            MuSigTrade trade = getModel();
            // One read, as the stream thread sets the snapshot outside of this monitor
            MuSigDepositTxStatus status = trade.depositTxStatusObservable().get();
            return !retired
                    && trade.isTaker()
                    && TAKERS_DEPOSIT_MESSAGE_COPY_STATES.contains(trade.getTradeState())
                    && trade.getPeer().getAccountPayload().isEmpty()
                    && trade.findDepositPaymentBlocker(status).isEmpty()
                    && status.confirmations() >= TAKERS_DEPOSIT_MESSAGE_COPY_CONFIRMATIONS
                    && !getServiceProvider().getMuSigTradeService().isTradeRestricted();
        }
    }

    /**
     * Sends a copy of the taker's deposit message if {@link #isTakersDepositMessageResendable()} holds. Returns
     * whether it held, so whether a copy was tried: the try uses the slot of the copy whatever its outcome, so that a
     * fault which persists logs once per slot and not at every block. A send which fails is logged and fails nothing.
     */
    public boolean resendTakersDepositMessage() {
        synchronized (this) {
            if (!isTakersDepositMessageResendable()) {
                return false;
            }
            try {
                new TakersDepositMessageSender(serviceProvider, getModel()).send();
            } catch (RuntimeException e) {
                log.warn("The copy of the deposit message of trade {} failed", getModel().getShortId(), e);
            }
            return true;
        }
    }

    /**
     * Fires the step which the protocol runs by itself in the current state, unless one of its type is pending: the
     * taker publishes in a step of its own after signing (ADR-0009 R1), and a trader finalizes the custom payout once
     * both PSBTs of the same tx are stored (ADR-0006 D5), which happens on the commit of its own signature or on the
     * peer's PSBT. A kept step waits in the queue for the retry, so it is not fired a second time. A restart loses the
     * kept take offer step of a taker, as the queue stores only trade messages, so its stored problem fires it again.
     * The publish is not checked for a trade restriction, as the transition into TAKER_SIGNED_DEPOSIT_TX must fire it,
     * so a caller outside a transition and continueTrade uses {@link #fireAutomaticStepAfterPeerMessage()}.
     */
    synchronized void fireAutomaticStep() {
        MuSigTrade trade = getModel();
        if (trade.isTaker()
                && trade.getTradeState() == MuSigTradeState.TAKER_SIGNED_DEPOSIT_TX
                && !isPending(PublishDepositTxEvent.class)) {
            handle(new PublishDepositTxEvent());
        }
        if (hasLostItsKeptTakeOfferStep(trade)
                && !isPending(MuSigTakeOfferEvent.class)
                && !isHeldByTradeRestriction(MuSigTakeOfferEvent.class)) {
            handle(new MuSigTakeOfferEvent());
        }
        // musigd signed a custom payout which the trade has not stored, as a restart or a state change lost the
        // response: the step replays the stored PSBT (ADR-0006 D4). It does not sign anew, so it needs no user action
        if (MuSigCustomPayoutEligibility.hasUnrecordedSignature(trade)
                && !isPending(MediationResultAcceptedEvent.class)
                && !isHeldByTradeRestriction(MediationResultAcceptedEvent.class)) {
            handle(new MediationResultAcceptedEvent());
        }
        if (trade.getTradeState() == MuSigTradeState.CUSTOM_PAYOUT_SIGNED
                && MuSigCustomPayoutEligibility.canFinalize(trade)
                && !isPending(CustomPayoutFinalizationEvent.class)
                && !isHeldByTradeRestriction(CustomPayoutFinalizationEvent.class)) {
            handle(new CustomPayoutFinalizationEvent());
        }
    }

    /**
     * Fires the automatic step after a peer message which changed the trade without a transition. Under a trade
     * restriction it fires nothing, as a start under a restriction fires nothing: the end of the restriction resumes
     * the trade, which fires it (trade-restrictions.md rule 1a). The restriction is read under the monitor.
     */
    public synchronized void fireAutomaticStepAfterPeerMessage() {
        if (getServiceProvider().getMuSigTradeService().isTradeRestricted()) {
            return;
        }
        fireAutomaticStep();
    }

    // The take offer step only creates the key shares and sends message A, so running it again needs no new user action.
    // Without a kept problem a taker in INIT is left alone: only the user takes an offer
    private static boolean hasLostItsKeptTakeOfferStep(MuSigTrade trade) {
        return trade.isTaker()
                && trade.getTradeState() == MuSigTradeState.INIT
                && trade.findDaemonProblem()
                .filter(problem -> problem.getStep().equals(MuSigTakeOfferEvent.class.getSimpleName()))
                .isPresent();
    }

    // musigd decided the own Warning Tx, and it is in no block yet: each resume and retry submits it again, which musigd
    // answers from its queued entry (warning-path.md rule 23). It covers a daemon which stopped between the commit of
    // its own Warning state and its queue. Not on the transition into the state, so that following the daemon calls
    // no daemon
    private void resubmitOwnWarningTx() {
        MuSigTrade trade = getModel();
        boolean confirmed = Optional.ofNullable(trade.depositTxStatusObservable().get())
                .flatMap(MuSigDepositTxStatus::findWarningTxHeight)
                .isPresent();
        if (trade.getTradeState() == MuSigTradeState.OWN_WARNING_TX_POSTED
                && !confirmed
                && !isPending(PublishOwnWarningTxEvent.class)) {
            handle(new PublishOwnWarningTxEvent());
        }
    }

    // The custom payout steps send the PSBT to the peer or broadcast the payout without a user action, so a halt of
    // trading or a raised minimum version holds them back, as it holds back the user's acceptance and a kept step. The
    // end of the restriction resumes the trade, which fires them again
    private boolean isHeldByTradeRestriction(Class<? extends Event> step) {
        if (!getServiceProvider().getMuSigTradeService().isTradeRestricted()) {
            return false;
        }
        log.warn("We do not run the {} of trade {} as trading is currently not allowed", step.getSimpleName(),
                getModel().getId());
        return true;
    }

    /**
     * Ends the trade after the reconciliation of a kept step found that it cannot go on (ADR-0009 R1). Does nothing
     * if the trade is already in a final state.
     */
    public void failAfterReconciliation(String reason) {
        failAfterReconciliation(reason, new IllegalStateException(reason));
    }

    /**
     * As {@link #failAfterReconciliation(String)}, with the cause which names the failure, for example a
     * {@link bisq.trade.exceptions.TradeProtocolException} with the reason the trade and the peer's report get.
     */
    public void failAfterReconciliation(String reason, Exception cause) {
        synchronized (this) {
            if (getModel().getTradeState().isFinalState()) {
                return;
            }
            Event step = new MuSigReconciliationFailure(reason);
            handle(new FsmErrorEvent(new FsmException(new MuSigProtocolException(cause), step)));
        }
    }

    /**
     * ADR-0009 R1 to R3: a failure keeps the state and the event unless the policy fails the trade or drops a refused
     * peer message. The protocol records the daemon problem of a kept step and the trade service retries the step
     * later, outside of the monitor. A new event is not kept while another one of its type is queued.
     */
    @Override
    protected FailedEventHandling decideFailedEvent(Event event, Exception exception) {
        MuSigTrade trade = getModel();
        long now = System.currentTimeMillis();
        Optional<Long> unfundedSince = MuSigStepFailurePolicy.findUnfundedSince(trade.findDaemonProblem(),
                event.getClass().getSimpleName(),
                MuSigStepFailurePolicy.findMusigdException(exception).map(MusigdException::getReason),
                now);
        boolean setupExpired = MuSigStepFailurePolicy.isSetupExpired(trade.getTakeOfferDate(), unfundedSince, now);
        MuSigStepDecision decision = MuSigStepFailurePolicy.decide(trade.getCommitPosition(), exception, setupExpired);
        if (decision == MuSigStepDecision.FAIL) {
            return FailedEventHandling.FAIL;
        }
        // A rerun of an acceptance whose earlier signing call is in doubt: that call can still sign in musigd, so no
        // failure of the rerun ends the doubt by itself (step-failures.md rule 11b)
        boolean rerunOverDoubt = event instanceof MediationResultAcceptedEvent
                && (MuSigCustomPayoutEligibility.isAcceptanceKeptInDoubt(trade)
                || MuSigCustomPayoutEligibility.isAcceptanceAlertInDoubt(trade));
        if (decision == MuSigStepDecision.DROP) {
            log.warn("We drop the {} of trade {}, which failed its checks past the commit point. The trade keeps its "
                    + "state and reports nothing to the peer.", event.getClass().getSimpleName(), trade.getId());
            // The user accepted; the UI tells why nothing was signed
            if (event instanceof MediationResultAcceptedEvent) {
                boolean feeTooLow = MuSigStepFailurePolicy.findMusigdException(exception)
                        .filter(error -> error.getReason() == MusigdReason.FEE_TOO_LOW)
                        .isPresent();
                trade.setCustomPayoutAcceptance(feeTooLow
                        ? MuSigCustomPayoutAcceptance.REFUSED_FEE_TOO_LOW
                        : MuSigCustomPayoutAcceptance.REFUSED);
            }
            if (event instanceof PublishOwnWarningTxEvent) {
                onOwnWarningTxRefused(trade, exception);
            }
            if (rerunOverDoubt) {
                // The rerun signed nothing; the record counts it, so that a status read from before it does not
                // count after it, and arms the reconciliation
                MuSigDaemonProblem kept = trade.findDaemonProblem().orElseThrow().withAnotherAttempt(now);
                trade.setDaemonProblem(kept);
                getServiceProvider().getMuSigTradeService().onStepKept(trade, kept);
            }
            return FailedEventHandling.DROP;
        }
        if (isOtherEventOfTypeQueued(event)) {
            // The daemon problem record does not show this failure
            log.warn("We drop the {} of trade {}, which failed (decision {}, reason {}) and would be kept. The event "
                            + "queue holds another event of its type.", event.getClass().getSimpleName(), trade.getId(),
                    decision, MuSigStepFailurePolicy.findMusigdException(exception)
                            .map(MusigdException::getReason)
                            .map(Enum::name)
                            .orElse("none"));
            return FailedEventHandling.DROP;
        }
        if (!(event instanceof MediationResultAcceptedEvent) && isAcceptanceHeldInDoubt(trade)) {
            keepBehindAcceptanceInDoubt(trade, event, exception, decision);
            return FailedEventHandling.KEEP;
        }
        // A trade has one problem slot, so an alert replaces the record and the retry of another kept step; that
        // step runs again at the next resume (a restart, a new daemon instance or the open wallet)
        trade.findDaemonProblem()
                .filter(previous -> decision == MuSigStepDecision.ALERT
                        && previous.getDecision() != MuSigStepDecision.ALERT
                        && !previous.getStep().equals(event.getClass().getSimpleName()))
                .ifPresent(previous -> log.warn("The alert of {} of trade {} replaces the kept step {}, which waits "
                                + "for the next resume.", event.getClass().getSimpleName(), trade.getId(),
                        previous.getStep()));
        MuSigDaemonProblem problem = MuSigDaemonProblem.next(trade.findDaemonProblem(),
                event.getClass().getSimpleName(),
                MuSigStepFailurePolicy.findMusigdException(exception),
                decision,
                now);
        if (rerunOverDoubt && decision == MuSigStepDecision.RETRY) {
            // Reason, attempts and delay follow this failure. The outcome stays the doubt's, so that the reconciliation
            // does not take the step as refused (DEPOSIT_TIMED_OUT is permanent and kept with RETRY)
            problem = problem.withDecisionAndOutcome(MuSigStepDecision.RECONCILE, MusigdOutcome.MAYBE_APPLIED);
        } else if (rerunOverDoubt && decision == MuSigStepDecision.ALERT
                && problem.getReason() != MusigdReason.CONFLICTING_REPLAY) {
            // bisq2 cannot tell an answer from behind the wallet lock from a failure before it, and over a stored row
            // in doubt even such an answer can come while musigd holds the signature
            problem = problem.withDecisionAndOutcome(MuSigStepDecision.ALERT, MusigdOutcome.MAYBE_APPLIED);
        }
        if (event instanceof MediationResultAcceptedEvent
                && MuSigCustomPayoutEligibility.isAlertInDoubt(problem)
                && MuSigCustomPayoutEligibility.hasUnrecordableSignature(trade)) {
            // musigd reports the one signature which it holds, and no replay can record it, so nothing is in doubt.
            // The alert stays without the hold, as the reconciliation's alert of a signature which the trade can
            // never use; an alert in doubt would hold the rejection for good, as each replay fails the same way
            problem = problem.withDecisionAndOutcome(MuSigStepDecision.ALERT, MusigdOutcome.NOT_APPLIED_PERMANENT);
        }
        boolean alertInDoubt = MuSigCustomPayoutEligibility.isAlertInDoubt(problem);
        // A broadcast in doubt of another tx than the own daemon's DepositTx is a daemon fault; the trade still
        // reconciles with the daemon, which is the authority on what it broadcast
        String depositTxId = trade.getDepositTxId();
        if (event instanceof PublishDepositTxEvent && depositTxId != null && problem.namesAnotherTxThan(depositTxId)) {
            log.error("musigd names the tx {} for the publish of the DepositTx {} of trade {}.",
                    problem.getTxId().orElseThrow(), depositTxId, trade.getId());
        }
        trade.setDaemonProblem(problem);
        getServiceProvider().getMuSigTradeService().onStepKept(trade, problem);
        if (!alertInDoubt) {
            return FailedEventHandling.KEEP;
        }
        // The reconciliation which onStepKept armed ends the alert in doubt. A kept event would run again with each of
        // its passes, and a pending acceptance keeps the fence of step-failures.md rule 11c from ending the doubt. The
        // dropped event signs nothing any more; the record tells the user about the doubt
        trade.setCustomPayoutAcceptance(MuSigCustomPayoutAcceptance.NONE);
        return FailedEventHandling.DROP;
    }

    // The record of an acceptance whose signature musigd may hold, which holds back the rejection and the receipt
    // confirmation, while the trader can still sign (step-failures.md rule 8a). Past the signing states it means
    // nothing
    private static boolean isAcceptanceHeldInDoubt(MuSigTrade trade) {
        return MuSigCustomPayoutEligibility.SIGNING_STATES.contains(trade.getTradeState())
                && (MuSigCustomPayoutEligibility.isAcceptanceKeptInDoubt(trade)
                || MuSigCustomPayoutEligibility.isAcceptanceAlertInDoubt(trade));
    }

    // The step stays queued without a record of its own, so the record and its hold stay. A step which can run again
    // gets a retry if none is armed, which runs the reconciliation of the record and then the queue
    private void keepBehindAcceptanceInDoubt(MuSigTrade trade,
                                             Event event,
                                             Exception exception,
                                             MuSigStepDecision decision) {
        String reason = MuSigStepFailurePolicy.findMusigdException(exception)
                .map(MusigdException::getReason)
                .map(Enum::name)
                .orElse("none");
        boolean armsRetry = decision != MuSigStepDecision.ALERT;
        if (decision == MuSigStepDecision.ALERT) {
            refusalsLoggedBehindTheDoubt.retainAll(getModel().getEventQueue());
            if (refusalsLoggedBehindTheDoubt.add(event)) {
                log.error("The {} of trade {} cannot complete past the commit point (reason {}). It stays queued and "
                                + "does not replace the kept acceptance of the mediation result, whose signature "
                                + "musigd may hold.",
                        event.getClass().getSimpleName(), trade.getId(), reason);
            } else {
                log.info("The {} of trade {} was refused again (reason {}). It stays queued behind the kept acceptance "
                        + "of the mediation result.", event.getClass().getSimpleName(), trade.getId(), reason);
            }
        } else {
            log.warn("The {} of trade {} failed (decision {}, reason {}). It stays queued behind the kept acceptance "
                            + "of the mediation result, whose signature musigd may hold.",
                    event.getClass().getSimpleName(), trade.getId(), decision, reason);
        }
        if (armsRetry) {
            getServiceProvider().getMuSigTradeService().armKeptStepRetryIfNone(trade);
        }
        if (event instanceof TradeMessage) {
            // Only a queued message is asked for, so one which left the queue is no longer needed
            messagesKeptBehindTheDoubt.retainAll(getModel().getEventQueue());
            messagesKeptBehindTheDoubt.add(event);
        }
    }

    // Fsm adds a kept event to the queue without its bound (queued-trade-messages.md rule 6). An event which is queued
    // itself is the one to keep: a message C which wrote itself ahead, or one of the stored copies of an earlier build,
    // where dropping it would leave the other ones without a record and a retry.
    private boolean isOtherEventOfTypeQueued(Event event) {
        Set<Event> eventQueue = getModel().getEventQueue();
        return !eventQueue.contains(event)
                && eventQueue.stream().anyMatch(queued -> queued.getClass().equals(event.getClass()));
    }

    // The user's request is never run again by itself (PublishOwnWarningTxEventHandler). An answer which may have
    // applied asks for the daemon's status, so that the trade follows a decided Warning Tx soon
    private void onOwnWarningTxRefused(MuSigTrade trade, Exception exception) {
        Optional<MusigdException> daemonError = MuSigStepFailurePolicy.findMusigdException(exception);
        boolean mayHaveApplied = daemonError.filter(MusigdException::mayHaveApplied).isPresent();
        Optional<MusigdReason> reason = daemonError.map(MusigdException::getReason);
        if (trade.getTradeState() == MuSigTradeState.OWN_WARNING_TX_POSTED) {
            // musigd keeps a decided Warning Tx queued, unless the reason says otherwise (for example INPUTS_SPENT
            // when a conflicting spend won); the trade follows the daemon's state then
            log.warn("The resubmission of the own Warning Tx of trade {} failed with reason {}.",
                    trade.getId(), reason.map(Enum::name).orElse("none"), exception);
        } else {
            trade.setOwnWarningTxOutcome(mayHaveApplied
                    ? new MuSigOwnWarningTxOutcome(MuSigOwnWarningTxOutcome.Status.MAYBE_POSTED, reason)
                    : MuSigOwnWarningTxOutcome.refused(reason, Optional.ofNullable(
                    trade.depositTxStatusObservable().get()).map(MuSigDepositTxStatus::tipHeight)));
        }
        if (mayHaveApplied) {
            getServiceProvider().getMuSigTradeService().requestTradeStatusCheck(trade);
        }
    }

    @Override
    protected void onEventApplied(Event event) {
        MuSigTrade trade = getModel();
        if (event instanceof MediationResultAcceptedEvent) {
            trade.setCustomPayoutAcceptance(MuSigCustomPayoutAcceptance.NONE);
        }
        trade.findDaemonProblem()
                .filter(problem -> problem.getStep().equals(event.getClass().getSimpleName()))
                .ifPresent(problem -> trade.clearDaemonProblem());
    }

    @Override
    protected void persist() {
        getServiceProvider().getMuSigTradeService().persist();
    }

    public MuSigTrade getTrade() {
        return getModel();
    }

    private record PreparedStep(Event event,
                                Event routedEvent,
                                MuSigDaemonStep<Event> handler,
                                MuSigTradeState state,
                                Thread thread) {
    }

    private final class StepGuard implements MuSigStepGuard {
        private final PreparedStep step;

        private StepGuard(PreparedStep step) {
            this.step = step;
        }

        @Override
        public boolean runIfCurrent(Runnable action) {
            synchronized (MuSigProtocol.this) {
                if (!isCurrent(step)) {
                    return false;
                }
                action.run();
                return true;
            }
        }

        @Override
        public void runUnderMonitor(Runnable action) {
            synchronized (MuSigProtocol.this) {
                action.run();
            }
        }

        @Override
        public void queueStepEvent() {
            checkState(Thread.holdsLock(MuSigProtocol.this) && isCurrent(step),
                    "The step event is queued only in an action of the guard of a current step");
            replaceQueuedEvents(step.routedEvent());
        }
    }
}

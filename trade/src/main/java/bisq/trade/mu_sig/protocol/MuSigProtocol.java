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
import bisq.common.util.StringUtils;
import bisq.trade.ServiceProvider;
import bisq.trade.mu_sig.MuSigCommitPosition;
import bisq.trade.mu_sig.MuSigDaemonProblem;
import bisq.trade.mu_sig.MuSigStepDecision;
import bisq.trade.mu_sig.MuSigTrade;
import bisq.trade.mu_sig.events.MuSigPeerErrorReportAfterMarkerEvent;
import bisq.trade.mu_sig.events.MuSigPeerErrorReportAfterMarkerEventHandler;
import bisq.trade.mu_sig.events.MuSigReportErrorMessageHandler;
import bisq.trade.mu_sig.events.taker.PublishDepositTxEvent;
import bisq.trade.mu_sig.messages.network.MuSigReportErrorMessage;
import bisq.trade.protocol.TradeProtocol;
import lombok.extern.slf4j.Slf4j;

import java.lang.reflect.InvocationTargetException;

@Slf4j
public abstract class MuSigProtocol extends TradeProtocol<MuSigTrade> {
    // Peers must use the same version (exact match), so bump it only when a fee, deposit or receiver
    // rule changes, not for a change that keeps peers compatible.
    public static final String VERSION = "2.0.0";

    /**
     * The fee, deposit and receiver rules are frozen per version, so every setup message of the peer
     * must carry ours (INV-0007-09). Checked before the message is read further or musigd is called.
     *
     * @throws IllegalArgumentException if the peer uses another version
     */
    public static void verifyPeersVersion(String peersVersion) {
        if (!VERSION.equals(peersVersion)) {
            throw new IllegalArgumentException("The peer uses another MuSig protocol version: "
                    + StringUtils.sanitizeForLog(peersVersion));
        }
    }

    public MuSigProtocol(ServiceProvider serviceProvider, MuSigTrade model) {
        super(VERSION, serviceProvider, model);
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

    @Override
    protected <E extends Event> EventHandler<E> newEventHandlerFromClass(Class<? extends EventHandler<E>> handlerClass) {
        try {
            return handlerClass.getDeclaredConstructor(ServiceProvider.class, MuSigTrade.class).newInstance(serviceProvider, model);
        } catch (InstantiationException | IllegalAccessException | InvocationTargetException |
                 NoSuchMethodException e) {
            throw new MuSigProtocolException(e);
        }
    }

    // TODO(BI-22) The monitor is held across the daemon calls of the handlers (60 s deadline each) and the marker write
    //  (10 s); step-failures.md residual risks. A handler split into verify, call outside the monitor and commit
    //  removes it.
    @Override
    public void handle(Event event) {
        synchronized (this) {
            MuSigTradeState previousState = getModel().getTradeState();
            try {
                super.handle(toEventOfCommitPosition(event));
            } catch (FsmException fsmException) {
                // We ignore the exception as we handle FsmExceptions in the base class as an error state.
                // The client need to listen for that state for error handling.
            }
            // Only the transition into the state fires its automatic step; continueTrade fires it for a restored trade
            if (getModel().getTradeState() != previousState) {
                fireAutomaticStep();
            }
        }
    }

    private Event toEventOfCommitPosition(Event event) {
        MuSigTrade trade = getModel();
        if (event instanceof MuSigReportErrorMessage report
                && trade.getCommitPosition() == MuSigCommitPosition.MARKER_WRITTEN) {
            return new MuSigPeerErrorReportAfterMarkerEvent(report);
        }
        return event;
    }

    /**
     * Runs the queued events and the step which the protocol fires itself. The trade service calls it for a retry, and
     * after it restored the trade, as the automatic step is not stored.
     */
    public void continueTrade() {
        synchronized (this) {
            handleQueuedEvents();
            fireAutomaticStep();
        }
    }

    // The taker publishes in a step of its own after signing (ADR-0009 R1). A kept PublishDepositTxEvent waits in the
    // queue for the retry, so it is not fired a second time.
    private void fireAutomaticStep() {
        MuSigTrade trade = getModel();
        if (trade.isTaker()
                && trade.getTradeState() == MuSigTradeState.TAKER_SIGNED_DEPOSIT_TX
                && trade.getEventQueue().stream().noneMatch(PublishDepositTxEvent.class::isInstance)) {
            handle(new PublishDepositTxEvent());
        }
    }

    /**
     * Ends the trade after the reconciliation of a kept step found that it cannot go on (ADR-0009 R1). Does nothing
     * if the trade is already in a final state.
     */
    public void failAfterReconciliation(String reason) {
        synchronized (this) {
            if (getModel().getTradeState().isFinalState()) {
                return;
            }
            Event step = new MuSigReconciliationFailure(reason);
            handle(new FsmErrorEvent(new FsmException(new MuSigProtocolException(new IllegalStateException(reason)),
                    step)));
        }
    }

    /**
     * ADR-0009 R1 to R3: a failure keeps the state and the event unless the policy fails the trade or drops a refused
     * peer message. The protocol records the daemon problem of a kept step and the trade service retries the step
     * later, outside of the monitor.
     */
    @Override
    protected FailedEventHandling decideFailedEvent(Event event, Exception exception) {
        MuSigTrade trade = getModel();
        long now = System.currentTimeMillis();
        boolean setupExpired = MuSigStepFailurePolicy.isSetupExpired(trade.getTakeOfferDate(), now);
        MuSigStepDecision decision = MuSigStepFailurePolicy.decide(trade.getCommitPosition(), exception, setupExpired);
        if (decision == MuSigStepDecision.FAIL) {
            return FailedEventHandling.FAIL;
        }
        if (decision == MuSigStepDecision.DROP) {
            log.warn("We drop the {} of trade {}, which failed its checks past the commit point. The trade keeps its "
                    + "state and reports nothing to the peer.", event.getClass().getSimpleName(), trade.getId());
            return FailedEventHandling.DROP;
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
        // A broadcast in doubt of another tx than the own daemon's DepositTx is a daemon fault; the trade still
        // reconciles with the daemon, which is the authority on what it broadcast
        String depositTxId = trade.getDepositTxId();
        if (event instanceof PublishDepositTxEvent && depositTxId != null && problem.namesAnotherTxThan(depositTxId)) {
            log.error("musigd names the tx {} for the publish of the DepositTx {} of trade {}.",
                    problem.getTxId().orElseThrow(), depositTxId, trade.getId());
        }
        trade.setDaemonProblem(problem);
        getServiceProvider().getMuSigTradeService().onStepKept(trade, problem);
        return FailedEventHandling.KEEP;
    }

    @Override
    protected void onEventApplied(Event event) {
        MuSigTrade trade = getModel();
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
}

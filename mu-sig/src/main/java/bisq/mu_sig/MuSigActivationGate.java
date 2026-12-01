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

package bisq.mu_sig;

import bisq.common.application.LifecycleService.State;
import bisq.common.mu_sig.MuSigActivation;
import bisq.common.observable.map.HashMapObserver;
import lombok.extern.slf4j.Slf4j;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;

/**
 * Applies the activation gate (bisq-musig ADR-0008 D5, D6) to the MuSig services of this node. Available: new offers
 * and takes are allowed and the services run. Not available with open trades: MuSig winds down; own offers leave the
 * network, new offers, takes and take requests are refused, and open trades run on until they are closed. Not available
 * without open trades: the services stop. A transition that is still running evaluates the gate again when it
 * completes. The decisions are the pure functions of {@link MuSigActivation}; this class keeps the state between
 * evaluations.
 */
@Slf4j
final class MuSigActivationGate {
    /**
     * What the gate reads and changes on this node.
     */
    interface Port {
        State getState();

        boolean isMuSigAvailable();

        int getNumOpenTrades();

        void setNewTradesAllowed(boolean newTradesAllowed);

        void setMuSigRuns(boolean muSigRuns);

        void withdrawMyOffersFromNetwork();

        void restoreMyOffersToNetwork();

        CompletableFuture<Boolean> activate();

        CompletableFuture<Boolean> deactivate();
    }

    private final Port port;
    // Runs the evaluations that events request, so that no caller thread waits for the lock or a transition.
    private final Executor executor;
    // Every evaluation and the shutdown hold it, so that each sees and changes the fields below in one step.
    private final Object lock = new Object();
    private MuSigActivation.RunMode runMode = MuSigActivation.RunMode.STOP;
    // The own offers were withdrawn while the offer service keeps running. A stop clears it, because the next start of
    // the offer service publishes the activated own offers itself.
    private boolean myOffersWithdrawn;
    private boolean isShutDown;

    MuSigActivationGate(Port port, Executor executor) {
        this.port = port;
        this.executor = executor;
    }

    /**
     * Evaluates the gate on the executor. A request after the shutdown of the executor is dropped, as the gate ignores
     * every evaluation after its own shutdown.
     */
    void requestEvaluation() {
        try {
            executor.execute(this::evaluate);
        } catch (RejectedExecutionException e) {
            log.debug("Dropping a MuSig activation gate evaluation after the shutdown");
        }
    }

    /**
     * Requests an evaluation when a trade leaves the observed trades, so that a wind-down stops once the last open trade
     * is closed. A new trade requests none: it cannot end a wind-down.
     */
    <K, V> HashMapObserver<K, V> evaluationOnTradeRemoval() {
        return new HashMapObserver<>() {
            @Override
            public void put(K key, V value) {
            }

            @Override
            public void remove(Object key) {
                requestEvaluation();
            }

            @Override
            public void clear() {
                requestEvaluation();
            }
        };
    }

    void evaluate() {
        synchronized (lock) {
            if (isShutDown) {
                return;
            }
            State state = port.getState();
            if (state == State.ACTIVATING || state == State.DEACTIVATING) {
                return;
            }
            boolean startFailed = state == State.ACTIVATING_FAILED;
            boolean running = state == State.ACTIVATED || startFailed;
            boolean available = port.isMuSigAvailable();
            if (!available || startFailed) {
                // Closes new trades before it counts the open trades: a take that registers its trade at the same
                // time is then counted, or it is refused.
                port.setNewTradesAllowed(false);
            }
            int numOpenTrades = port.getNumOpenTrades();
            MuSigActivation.RunMode next = MuSigActivation.decideRunMode(available,
                    running,
                    startFailed,
                    numOpenTrades > 0);
            MuSigActivation.Actions actions = MuSigActivation.decideActions(next, running, myOffersWithdrawn);
            if (next != runMode) {
                log.info("MuSig run mode changes from {} to {}; {} open trades", runMode, next, numOpenTrades);
                runMode = next;
            }
            port.setNewTradesAllowed(actions.newTradesAllowed());
            port.setMuSigRuns(actions.muSigRuns());
            if (actions.withdrawOffers()) {
                myOffersWithdrawn = true;
                // A failed withdraw is not retried, and it must not skip the deactivation below
                try {
                    port.withdrawMyOffersFromNetwork();
                } catch (RuntimeException e) {
                    log.warn("Withdrawing my MuSig offers from the network failed", e);
                }
            }
            if (actions.restoreOffers()) {
                myOffersWithdrawn = false;
                port.restoreMyOffersToNetwork();
            }
            if (actions.activate()) {
                port.activate().whenComplete((result, throwable) -> requestEvaluation());
            }
            if (actions.deactivate()) {
                // A STOP of a running node withdraws first. The withdraw has issued its removals through the network
                // service when it returns, and they do not need the offer services that the stop shuts down, so the
                // stop does not wait for them.
                myOffersWithdrawn = false;
                port.deactivate().whenComplete((result, throwable) -> requestEvaluation());
            }
        }
    }

    void shutdown() {
        synchronized (lock) {
            isShutDown = true;
            runMode = MuSigActivation.RunMode.STOP;
            port.setNewTradesAllowed(false);
            State state = port.getState();
            if (state == State.ACTIVATED || state == State.ACTIVATING_FAILED) {
                port.deactivate();
            }
        }
    }
}

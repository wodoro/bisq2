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

import bisq.common.application.LifecycleService;
import bisq.common.application.LifecycleService.State;
import bisq.common.observable.map.ObservableHashMap;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

/**
 * INV-0008-13: the sequencing of the activation gate on this node, with the lifecycle of a real
 * {@link LifecycleService} whose activation and deactivation the test completes.
 */
class MuSigActivationGateTest {
    private final FakePort port = new FakePort();
    // Runs each requested evaluation at once, so that the test sees its result
    private final MuSigActivationGate gate = new MuSigActivationGate(port, Runnable::run);

    // The trade service replays at its start the take requests it received earlier, for example from the mailbox. New
    // trades are therefore allowed before the gate starts the services, or the replayed take requests would be refused.
    @Test
    void switchingOnAllowsNewTradesBeforeItStartsTheServices() {
        port.available = true;
        gate.evaluate();

        assertThat(port.numActivations).isEqualTo(1);
        assertThat(port.muSigRuns).isTrue();
        assertThat(port.newTradesAllowedWhenActivated).isTrue();
        assertThat(port.newTradesAllowed).isTrue();

        port.services.completeActivation(true);

        assertThat(port.services.getState()).isEqualTo(State.ACTIVATED);
        assertThat(port.newTradesAllowed).isTrue();
        assertThat(port.numActivations).isEqualTo(1);
        assertThat(port.numRestores).isZero();
        assertThat(port.numWithdrawals).isZero();
    }

    @Test
    void switchingOffWithoutOpenTradesWithdrawsTheOffersAndStops() {
        startRunning();

        port.available = false;
        gate.evaluate();

        assertThat(port.numWithdrawals).isEqualTo(1);
        assertThat(port.numDeactivations).isEqualTo(1);
        assertThat(port.newTradesAllowed).isFalse();
        assertThat(port.muSigRuns).isFalse();

        port.services.completeDeactivation(true);

        assertThat(port.services.getState()).isEqualTo(State.DEACTIVATED);
        assertThat(port.numWithdrawals).isEqualTo(1);
        assertThat(port.numDeactivations).isEqualTo(1);
    }

    // A withdraw which throws, for example for a stored own offer that an offer message refuses, must not skip the
    // stop, and the gate does not retry it (BT-15)
    @Test
    void aWithdrawWhichThrowsStillStopsAndIsNotRetried() {
        startRunning();
        port.withdrawFailure = new IllegalArgumentException("Each quote side payment method of an offer must support "
                + "the quote currency of the market of the offer");

        port.available = false;
        assertThatCode(gate::evaluate).doesNotThrowAnyException();

        assertThat(port.numWithdrawals).isEqualTo(1);
        assertThat(port.numDeactivations).isEqualTo(1);
        assertThat(port.newTradesAllowed).isFalse();
        assertThat(port.muSigRuns).isFalse();

        port.services.completeDeactivation(true);
        gate.evaluate();

        assertThat(port.services.getState()).isEqualTo(State.DEACTIVATED);
        assertThat(port.numWithdrawals).isEqualTo(1);
        assertThat(port.numDeactivations).isEqualTo(1);
    }

    @Test
    void switchingOffWithAnOpenTradeWindsDownAndKeepsTheServicesRunning() {
        startRunning();
        port.numOpenTrades = 1;

        port.available = false;
        gate.evaluate();
        gate.evaluate();

        assertThat(port.numWithdrawals).isEqualTo(1);
        assertThat(port.numDeactivations).isZero();
        assertThat(port.newTradesAllowed).isFalse();
        assertThat(port.muSigRuns).isTrue();
    }

    @Test
    void closingTheLastTradeOfAWindDownStopsWithoutWithdrawingAgain() {
        startRunning();
        port.numOpenTrades = 1;
        port.available = false;
        gate.evaluate();

        port.numOpenTrades = 0;
        gate.evaluate();

        assertThat(port.numWithdrawals).isEqualTo(1);
        assertThat(port.numDeactivations).isEqualTo(1);
        assertThat(port.muSigRuns).isFalse();
    }

    @Test
    void switchingBackOnDuringAWindDownRestoresTheOffersWithoutARestart() {
        startRunning();
        port.numOpenTrades = 1;
        port.available = false;
        gate.evaluate();

        port.available = true;
        gate.evaluate();

        assertThat(port.numRestores).isEqualTo(1);
        assertThat(port.numActivations).isEqualTo(1);
        assertThat(port.newTradesAllowed).isTrue();
        assertThat(port.muSigRuns).isTrue();
    }

    @Test
    void anEvaluationDuringAnActivationRunsAgainWhenTheActivationCompletes() {
        port.available = true;
        gate.evaluate();

        port.available = false;
        gate.evaluate();
        assertThat(port.numDeactivations).isZero();

        port.services.completeActivation(true);

        assertThat(port.numWithdrawals).isEqualTo(1);
        assertThat(port.numDeactivations).isEqualTo(1);
        assertThat(port.newTradesAllowed).isFalse();
    }

    @Test
    void switchingBackOnAfterAStopStartsTheServicesAgain() {
        startRunning();
        port.available = false;
        gate.evaluate();
        port.services.completeDeactivation(true);

        port.available = true;
        gate.evaluate();
        port.services.completeActivation(true);

        assertThat(port.numActivations).isEqualTo(2);
        assertThat(port.services.getState()).isEqualTo(State.ACTIVATED);
        assertThat(port.newTradesAllowed).isTrue();
        // The start of the offer service publishes the activated offers, so the gate does not restore them again.
        assertThat(port.numRestores).isZero();
    }

    @Test
    void aFailedStartAllowsNoNewTradesWithdrawsTheOffersAndIsNotRetriedByItself() {
        port.available = true;
        gate.evaluate();

        port.services.completeActivation(false);

        assertThat(port.services.getState()).isEqualTo(State.ACTIVATING_FAILED);
        assertThat(port.newTradesAllowed).isFalse();
        assertThat(port.muSigRuns).isTrue();
        assertThat(port.numWithdrawals).isEqualTo(1);
        assertThat(port.numActivations).isEqualTo(1);
        assertThat(port.numDeactivations).isZero();

        gate.evaluate();
        assertThat(port.numActivations).isEqualTo(1);
        assertThat(port.numDeactivations).isZero();
    }

    @Test
    void switchingOffAndOnAfterAFailedStartStartsTheServicesAgain() {
        port.available = true;
        gate.evaluate();
        port.services.completeActivation(false);

        port.available = false;
        gate.evaluate();
        assertThat(port.numDeactivations).isEqualTo(1);
        port.services.completeDeactivation(true);

        port.available = true;
        gate.evaluate();
        port.services.completeActivation(true);

        assertThat(port.numActivations).isEqualTo(2);
        assertThat(port.services.getState()).isEqualTo(State.ACTIVATED);
        assertThat(port.newTradesAllowed).isTrue();
    }

    // A stop that fails counts as not running: no new trades, the MuSig UI is hidden, and the gate does not stop again
    @Test
    void aFailedStopWhileUnavailableAllowsNoNewTradesAndIsNotRetriedByItself() {
        startRunning();
        port.available = false;
        gate.evaluate();

        port.services.completeDeactivation(false);

        assertThat(port.services.getState()).isEqualTo(State.DEACTIVATING_FAILED);
        assertThat(port.newTradesAllowed).isFalse();
        assertThat(port.muSigRuns).isFalse();
        gate.evaluate();
        assertThat(port.numDeactivations).isEqualTo(1);
        assertThat(port.numActivations).isEqualTo(1);
    }

    @Test
    void aFailedStopThenAvailableStartsTheServicesAgain() {
        startRunning();
        port.available = false;
        gate.evaluate();
        port.services.completeDeactivation(false);

        port.available = true;
        gate.evaluate();
        port.services.completeActivation(true);

        assertThat(port.numActivations).isEqualTo(2);
        assertThat(port.services.getState()).isEqualTo(State.ACTIVATED);
        assertThat(port.newTradesAllowed).isTrue();
    }

    @Test
    void aStartThatFailsWithAnExceptionIsTreatedLikeAFailedStart() {
        port.available = true;
        gate.evaluate();

        port.services.failActivation(new IllegalStateException("The start failed"));

        assertThat(port.services.getState()).isEqualTo(State.ACTIVATING_FAILED);
        assertThat(port.newTradesAllowed).isFalse();
        assertThat(port.muSigRuns).isTrue();
        assertThat(port.numWithdrawals).isEqualTo(1);
        assertThat(port.numActivations).isEqualTo(1);
        assertThat(port.numDeactivations).isZero();
    }

    // A trade registered while the services started keeps them running after a failed start until it is closed
    @Test
    void aFailedStartWithAnOpenTradeWindsDownWhenSwitchedOffAndStopsAfterTheLastTrade() {
        port.available = true;
        gate.evaluate();
        port.services.completeActivation(false);
        port.numOpenTrades = 1;

        port.available = false;
        gate.evaluate();

        assertThat(port.numDeactivations).isZero();
        assertThat(port.muSigRuns).isTrue();
        assertThat(port.newTradesAllowed).isFalse();
        assertThat(port.numWithdrawals).isEqualTo(1);

        port.numOpenTrades = 0;
        gate.evaluate();

        assertThat(port.numDeactivations).isEqualTo(1);
        assertThat(port.muSigRuns).isFalse();
        assertThat(port.numWithdrawals).isEqualTo(1);
    }

    @Test
    void shutdownDisallowsNewTradesStopsTheServicesAndIgnoresLaterEvaluations() {
        startRunning();

        gate.shutdown();

        assertThat(port.newTradesAllowed).isFalse();
        assertThat(port.numDeactivations).isEqualTo(1);

        port.available = false;
        port.services.completeDeactivation(true);
        gate.evaluate();

        assertThat(port.numWithdrawals).isZero();
        assertThat(port.numDeactivations).isEqualTo(1);
        assertThat(port.numActivations).isEqualTo(1);
    }

    @Test
    void anEvaluationRequestedAfterTheShutdownOfTheExecutorIsDropped() {
        MuSigActivationGate gateWithClosedExecutor = new MuSigActivationGate(port, task -> {
            throw new RejectedExecutionException("shut down");
        });
        port.available = true;

        gateWithClosedExecutor.requestEvaluation();

        assertThat(port.numActivations).isZero();
    }

    @Test
    void newTradesAreClosedBeforeTheOpenTradesAreCounted() {
        startRunning();
        assertThat(port.newTradesAllowed).isTrue();

        port.available = false;
        gate.evaluate();

        assertThat(port.newTradesAllowedWhenCounted).isFalse();
    }

    @Test
    void removingOrClearingTradesRequestsAnEvaluationAndAddingOneRequestsNone() {
        AtomicInteger numRequests = new AtomicInteger();
        MuSigActivationGate countingGate = new MuSigActivationGate(port, task -> numRequests.incrementAndGet());
        ObservableHashMap<String, String> tradeById = new ObservableHashMap<>();
        tradeById.addObserver(countingGate.<String, String>evaluationOnTradeRemoval());

        tradeById.put("trade-1", "trade");
        tradeById.putAll(Map.of("trade-2", "trade"));
        assertThat(numRequests).hasValue(0);

        tradeById.remove("trade-1");
        assertThat(numRequests).hasValue(1);

        tradeById.clear();
        assertThat(numRequests).hasValue(2);
    }

    private void startRunning() {
        port.available = true;
        gate.evaluate();
        port.services.completeActivation(true);
        assertThat(port.services.getState()).isEqualTo(State.ACTIVATED);
    }

    private static final class Services extends LifecycleService {
        private CompletableFuture<Boolean> pendingActivation;
        private CompletableFuture<Boolean> pendingDeactivation;

        @Override
        protected CompletableFuture<Boolean> doActivate() {
            pendingActivation = new CompletableFuture<>();
            return pendingActivation;
        }

        @Override
        protected CompletableFuture<Boolean> doDeactivate() {
            pendingDeactivation = new CompletableFuture<>();
            return pendingDeactivation;
        }

        void completeActivation(boolean result) {
            pendingActivation.complete(result);
        }

        void completeDeactivation(boolean result) {
            pendingDeactivation.complete(result);
        }

        void failActivation(Throwable throwable) {
            pendingActivation.completeExceptionally(throwable);
        }
    }

    private static final class FakePort implements MuSigActivationGate.Port {
        private final Services services = new Services();
        private boolean available;
        private int numOpenTrades;
        private boolean newTradesAllowed;
        private boolean newTradesAllowedWhenCounted;
        private boolean newTradesAllowedWhenActivated;
        private boolean muSigRuns;
        private int numActivations;
        private int numDeactivations;
        private int numWithdrawals;
        private int numRestores;
        private RuntimeException withdrawFailure;

        @Override
        public State getState() {
            return services.getState();
        }

        @Override
        public boolean isMuSigAvailable() {
            return available;
        }

        @Override
        public int getNumOpenTrades() {
            newTradesAllowedWhenCounted = newTradesAllowed;
            return numOpenTrades;
        }

        @Override
        public void setNewTradesAllowed(boolean newTradesAllowed) {
            this.newTradesAllowed = newTradesAllowed;
        }

        @Override
        public void setMuSigRuns(boolean muSigRuns) {
            this.muSigRuns = muSigRuns;
        }

        @Override
        public void withdrawMyOffersFromNetwork() {
            numWithdrawals++;
            if (withdrawFailure != null) {
                throw withdrawFailure;
            }
        }

        @Override
        public void restoreMyOffersToNetwork() {
            numRestores++;
        }

        @Override
        public CompletableFuture<Boolean> activate() {
            numActivations++;
            newTradesAllowedWhenActivated = newTradesAllowed;
            return services.activate();
        }

        @Override
        public CompletableFuture<Boolean> deactivate() {
            numDeactivations++;
            return services.deactivate();
        }
    }
}

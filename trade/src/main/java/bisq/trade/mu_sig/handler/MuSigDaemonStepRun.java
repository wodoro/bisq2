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

package bisq.trade.mu_sig.handler;

import static com.google.common.base.Preconditions.checkState;

// The state of a handler which runs as a MuSigDaemonStep, shared by the MuSig handler base classes
final class MuSigDaemonStepRun {
    private boolean prepared;
    private MuSigStepGuard guard = MuSigStepGuard.UNGUARDED;
    private RuntimeException failure;

    void prepare(Runnable checks) {
        checks.run();
        prepared = true;
    }

    void callDaemon(MuSigStepGuard guard, Runnable calls) {
        checkState(prepared, "The step must be prepared before its daemon calls");
        this.guard = guard;
        try {
            calls.run();
        } catch (RuntimeException e) {
            failure = e;
        }
    }

    boolean isPrepared() {
        return prepared;
    }

    void throwFailure() {
        if (failure != null) {
            throw failure;
        }
    }

    MuSigStepGuard getGuard() {
        return guard;
    }
}

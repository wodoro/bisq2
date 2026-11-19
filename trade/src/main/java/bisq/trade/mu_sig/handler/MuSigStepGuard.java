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

/**
 * Lets the daemon calls of a protocol step check, under the monitor of the protocol, that the step is still the
 * current one of the trade, and change the trade there (step-failures.md rule 23).
 */
public interface MuSigStepGuard {
    // For a handler which runs outside of a protocol, as in a test of the handler alone
    MuSigStepGuard UNGUARDED = new MuSigStepGuard() {
        @Override
        public boolean runIfCurrent(Runnable action) {
            action.run();
            return true;
        }

        @Override
        public void runUnderMonitor(Runnable action) {
            action.run();
        }
    };

    /**
     * Runs the action under the monitor of the protocol if the trade is still in the state in which the step started
     * and its protocol was not retired.
     *
     * @return false, without running the action, if the step is not current anymore
     */
    boolean runIfCurrent(Runnable action);

    void runUnderMonitor(Runnable action);
}

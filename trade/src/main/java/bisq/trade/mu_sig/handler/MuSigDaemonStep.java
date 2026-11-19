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

import bisq.common.fsm.Event;
import bisq.common.fsm.EventHandler;

/**
 * A handler whose daemon calls run outside of the monitor of the protocol (BI-22, step-failures.md rules 22 to 25).
 * The protocol calls {@link #prepare} under the monitor, then {@link #callDaemon} without it, and then
 * {@link #handle} under the monitor again, if the step is still the current one. handle then throws the failure of
 * the earlier calls, so that the failure policy of the protocol applies, or commits and sends.
 */
public interface MuSigDaemonStep<E extends Event> extends EventHandler<E> {
    // The checks of the event. They change nothing; a failure is thrown and ends the step.
    void prepare(E event);

    /**
     * The daemon calls. They do not change the trade, except through the guard. A failure is kept for handle.
     */
    void callDaemon(E event, MuSigStepGuard guard);
}

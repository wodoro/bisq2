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


package bisq.trade.mu_sig;

/**
 * What a failed trade step does to the trade (bisq-musig ADR-0009 D3, FSM rules R1 to R3). Persisted by name in a
 * {@link MuSigDaemonProblem}, so a constant must not be renamed.
 */
public enum MuSigStepDecision {
    // The trade moves to FAILED
    FAIL,
    // The state and the event stay; the step runs again after a delay and when the daemon becomes ready
    RETRY,
    // The state and the event stay; the step may have taken effect, so the daemon's trade status decides first
    RECONCILE,
    // The state and the event stay, and the user is alerted: past the commit point the daemon refused the step for
    // good, a local step failed, or the resume found the trade degraded or unknown to the daemon. The step runs again
    // only at the next resume (ADR-0009 R2, step-failures.md rule 14)
    ALERT,
    // The state stays and the event is discarded: a peer message or a local event that failed its checks past the
    // commit point. Never stored in a daemon problem
    DROP
}

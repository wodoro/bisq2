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
 * A step failed its checks before its handler changed anything or called musigd: a peer message failed its
 * verification, or a local event its preconditions. The failure policy tells it from a failure of the processing by
 * this type (step-failures.md rule 6). A step which called the daemon is a refusal only when that call stored nothing
 * and the daemon refused it for good, the preview of a custom payout (rule 6b), or when it is a user's request which
 * must never run again by itself, the own Warning Tx (warning-path.md rule 22); MuSigStepObsoleteException marks one
 * which the daemon's state made obsolete.
 */
public final class MuSigStepRefusedException extends RuntimeException {
    public MuSigStepRefusedException(RuntimeException cause) {
        super(cause.getMessage(), cause);
    }

    /**
     * Runs the checks of a step and reports their failure as a refusal.
     */
    public static void wrap(Runnable checks) {
        try {
            checks.run();
        } catch (RuntimeException e) {
            throw new MuSigStepRefusedException(e);
        }
    }
}

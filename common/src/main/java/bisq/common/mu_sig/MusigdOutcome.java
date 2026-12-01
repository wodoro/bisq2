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

package bisq.common.mu_sig;

/**
 * Whether a failed musigd call had an effect (bisq-musig ADR-0009 D3). The client decides a retry by the outcome, not
 * by the reason, so that a reason added by a newer daemon is handled safely.
 */
public enum MusigdOutcome {
    // Nothing was applied and the unchanged request fails again
    NOT_APPLIED_PERMANENT,
    // Nothing was applied and the unchanged request can succeed once the named condition changes
    NOT_APPLIED_RETRYABLE,
    // The request may have taken effect: the client reconciles before it sends any other request for the same object
    MAYBE_APPLIED
}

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
 * What became of the trader's acceptance of a mediation result in this run, so the UI can tell (custom payout
 * settlement spec, "What the trader sees"). Not persisted: after a restart a kept acceptance shows as its kept step.
 */
public enum MuSigCustomPayoutAcceptance {
    // No acceptance of this run waits or failed
    NONE,
    // The signing step runs or is kept for its retry
    SIGNING,
    // The daemon refused the payout for good or it failed the trader's checks. The trade never replaces a stored
    // mediation result (bisq-musig ADR-0006 D2), so the trader's way on is the rejection with arbitration
    REFUSED,
    // The daemon refused the agreed fee rate of the trade as below the relay floor of the payout
    REFUSED_FEE_TOO_LOW
}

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
 * How far a trade is relative to the commit point of bisq-musig ADR-0009 R1. The write-ahead marker is written before
 * the first SignDepositTx call, so a trade with the marker counts as committed even if its state is still before the
 * commit point.
 */
public enum MuSigCommitPosition {
    BEFORE_COMMIT_POINT,
    MARKER_WRITTEN,
    PAST_COMMIT_POINT
}

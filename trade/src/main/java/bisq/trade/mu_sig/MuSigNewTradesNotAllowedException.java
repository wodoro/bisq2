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
 * MuSig is winding down or not available: this node publishes no new offer and takes no offer (bisq-musig ADR-0008 D6).
 * Open trades are not affected.
 */
public class MuSigNewTradesNotAllowedException extends RuntimeException {
    public MuSigNewTradesNotAllowedException() {
        super("MuSig accepts no new trades on this node");
    }
}

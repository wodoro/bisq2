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
 * A payment step needs the account data of the peer: the buyer pays to the seller's account, and the seller checks the
 * receipt against the buyer's account. The data arrives with the deposit messages, so it is missing only after a
 * defect. The step is refused, and the user is asked to request mediation (deposit-confirmation.md rule 9).
 */
public class MuSigPeerAccountDataMissingException extends IllegalStateException {
    public MuSigPeerAccountDataMissingException(String message) {
        super(message);
    }
}

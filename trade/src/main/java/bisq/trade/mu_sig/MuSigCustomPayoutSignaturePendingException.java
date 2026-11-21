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
 * musigd may hold the trader's custom payout signature which the trade has not recorded yet. A rejection of the
 * mediation result or a payment receipt confirmation is refused until the wallet recorded it or knows it did not sign
 * (custom payout settlement spec, "Rejection").
 */
public class MuSigCustomPayoutSignaturePendingException extends IllegalStateException {
    public MuSigCustomPayoutSignaturePendingException(String message) {
        super(message);
    }
}

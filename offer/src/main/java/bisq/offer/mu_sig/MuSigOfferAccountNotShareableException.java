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

package bisq.offer.mu_sig;

/**
 * Thrown when an own offer is backed by a payment account whose payload cannot go to the trade peer
 * ({@link bisq.account.accounts.util.AccountUtils#canShareWithPeer}), for example a Monero account which stores the
 * private view key of the wallet. Such an offer is not published, republished or activated. Nothing was changed.
 */
public class MuSigOfferAccountNotShareableException extends RuntimeException {
    public MuSigOfferAccountNotShareableException(String offerId) {
        super("An account of the offer cannot be shared with the trade peer. offerId=" + offerId);
    }
}

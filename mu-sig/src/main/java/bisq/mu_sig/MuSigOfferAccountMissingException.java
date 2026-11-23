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

package bisq.mu_sig;

/**
 * Thrown when an own offer is activated but none of its payment methods resolves to an account of the maker. The maker
 * would refuse every take of such an offer, so it is kept off the network.
 */
public class MuSigOfferAccountMissingException extends RuntimeException {
    public MuSigOfferAccountMissingException(String offerId) {
        super("No payment method of the offer resolves to an account. offerId=" + offerId);
    }
}

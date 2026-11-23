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
 * Thrown by {@link MuSigOfferService#activateOffer(MuSigOffer)} while the trigger price of the offer is met by a fresh
 * market price (rule 17 of trigger-price.md). Nothing was changed or published.
 */
public class MuSigTriggerPriceMetException extends RuntimeException {
    public MuSigTriggerPriceMetException(String offerId) {
        super("The trigger price of the offer is met by the market price. offerId=" + offerId);
    }
}

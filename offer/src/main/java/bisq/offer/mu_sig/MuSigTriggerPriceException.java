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

import lombok.Getter;

/**
 * Thrown when a trigger price cannot be set (rule 11 of trigger-price.md). Nothing was stored.
 */
@Getter
public class MuSigTriggerPriceException extends RuntimeException {
    public enum Reason {
        UNKNOWN_OFFER,
        FIXED_PRICE_OFFER,
        OTHER_MARKET,
        NOT_POSITIVE,
        ALREADY_MET
    }

    private final TriggerPriceRefusal refusal;

    public MuSigTriggerPriceException(TriggerPriceRefusal refusal, String offerId) {
        super("The trigger price cannot be set. reason=" + refusal.reason() + ", offerId=" + offerId);
        this.refusal = refusal;
    }

    public Reason getReason() {
        return refusal.reason();
    }
}

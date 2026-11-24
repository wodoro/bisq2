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

import bisq.common.monetary.PriceQuote;

import java.util.Optional;

import static com.google.common.base.Preconditions.checkArgument;

/**
 * Why a trigger price cannot be set. It never holds the trigger price, which is private to the maker.
 *
 * @param marketPriceQuote The market price which meets the trigger price. Only with the reason ALREADY_MET
 */
public record TriggerPriceRefusal(MuSigTriggerPriceException.Reason reason, Optional<PriceQuote> marketPriceQuote) {
    public TriggerPriceRefusal {
        checkArgument(marketPriceQuote.isPresent() == (reason == MuSigTriggerPriceException.Reason.ALREADY_MET),
                "The market price belongs to the reason ALREADY_MET");
    }

    static TriggerPriceRefusal of(MuSigTriggerPriceException.Reason reason) {
        return new TriggerPriceRefusal(reason, Optional.empty());
    }
}

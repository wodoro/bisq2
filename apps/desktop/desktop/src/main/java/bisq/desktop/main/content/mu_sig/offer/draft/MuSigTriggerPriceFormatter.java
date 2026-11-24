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

package bisq.desktop.main.content.mu_sig.offer.draft;

import bisq.common.monetary.PriceQuote;
import bisq.i18n.Res;
import bisq.offer.mu_sig.TriggerPriceRefusal;
import bisq.presentation.formatters.PriceFormatter;

import java.util.Optional;

// The texts never hold the trigger price itself, as the text of a popup can reach the log
public final class MuSigTriggerPriceFormatter {
    private MuSigTriggerPriceFormatter() {
    }

    public static String formatCondition(boolean metBelow) {
        return get("muSig.offer.create.price.triggerPrice.condition", metBelow);
    }

    /**
     * The condition with the market price which decides, as the price of the offer can differ from it.
     *
     * @param marketPriceQuote The fresh market price
     */
    public static String formatInfo(boolean metBelow, Optional<PriceQuote> marketPriceQuote, boolean hasTriggerPrice) {
        if (marketPriceQuote.isPresent()) {
            return get("muSig.offer.create.price.triggerPrice.info", metBelow, PriceFormatter.format(marketPriceQuote.get()));
        }
        return hasTriggerPrice
                ? Res.get("muSig.offer.create.price.triggerPrice.noMarketPrice")
                : get("muSig.offer.create.price.triggerPrice.infoWithoutMarketPrice", metBelow);
    }

    public static String formatExplanation(boolean metBelow) {
        return get("muSig.offer.create.price.triggerPrice.explanation", metBelow);
    }

    // The reason next to the input
    public static String formatRefusal(TriggerPriceRefusal refusal, boolean metBelow) {
        return switch (refusal.reason()) {
            case NOT_POSITIVE -> Res.get("muSig.offer.create.price.triggerPrice.invalid");
            case ALREADY_MET -> get("muSig.offer.create.price.triggerPrice.alreadyMet", metBelow,
                    PriceFormatter.format(refusal.marketPriceQuote().orElseThrow()));
            case UNKNOWN_OFFER, FIXED_PRICE_OFFER, OTHER_MARKET -> formatUnexpectedRefusal();
        };
    }

    // The reason with the remedy, at the field
    public static String formatRefusalWarning(TriggerPriceRefusal refusal, boolean metBelow) {
        return switch (refusal.reason()) {
            case NOT_POSITIVE -> Res.get("muSig.offer.create.price.triggerPrice.invalid.warning");
            case ALREADY_MET -> get("muSig.offer.create.price.triggerPrice.alreadyMet.warning", metBelow,
                    formatMarketPrice(refusal));
            case UNKNOWN_OFFER, FIXED_PRICE_OFFER, OTHER_MARKET -> formatUnexpectedRefusal();
        };
    }

    // The review has no field in which the maker could change the trigger price, and only the market price can change
    // after the price step
    public static String formatRefusalWarningAtReview(TriggerPriceRefusal refusal, boolean metBelow) {
        return switch (refusal.reason()) {
            case ALREADY_MET -> get("muSig.offer.create.review.triggerPrice.alreadyMet", metBelow,
                    formatMarketPrice(refusal));
            case NOT_POSITIVE, UNKNOWN_OFFER, FIXED_PRICE_OFFER, OTHER_MARKET -> formatUnexpectedRefusal();
        };
    }

    private static String formatMarketPrice(TriggerPriceRefusal refusal) {
        return PriceFormatter.formatWithCode(refusal.marketPriceQuote().orElseThrow());
    }

    // A new offer is none of these: the draft has no trigger price with a fixed price and clears it with another market
    private static String formatUnexpectedRefusal() {
        return Res.get("muSig.offer.create.publishError.warning");
    }

    private static String get(String key, boolean metBelow, Object... arguments) {
        return Res.get(key + (metBelow ? ".below" : ".above"), arguments);
    }
}

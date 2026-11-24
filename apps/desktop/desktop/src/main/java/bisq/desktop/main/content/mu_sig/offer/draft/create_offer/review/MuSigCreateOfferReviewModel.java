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

package bisq.desktop.main.content.mu_sig.offer.draft.create_offer.review;

import bisq.account.payment_method.PaymentMethod;
import bisq.common.monetary.Monetary;
import bisq.common.monetary.PriceQuote;
import bisq.desktop.common.view.Model;
import bisq.offer.mu_sig.MuSigOffer;
import bisq.offer.mu_sig.use_case.create_offer.amount.AmountStepViolation;
import bisq.offer.price.spec.PriceSpec;
import javafx.beans.property.BooleanProperty;
import javafx.beans.property.SimpleBooleanProperty;
import lombok.Getter;
import lombok.Setter;

import java.util.List;
import java.util.Optional;

@Getter
class MuSigCreateOfferReviewModel implements Model {
    @Setter
    private MuSigOffer offer;
    // From the accounts of the reviewed draft; the trade service rejects every take of an offer whose account payload
    // must not go to the peer. False until initialize() checked the accounts, so a review without that check does not
    // publish.
    @Setter
    private boolean accountsShareableWithPeer;
    // A price move between the amount step and the review can leave the reviewed amount below the amount step of a
    // payment method
    @Setter
    private Optional<AmountStepViolation> amountStepViolation = Optional.empty();
    // Private to the maker: only stored in My offers and shown here
    @Setter
    private Optional<PriceQuote> triggerPrice = Optional.empty();
    @Setter
    private String triggerPriceWithCode;
    @Setter
    private String triggerPriceDetails;
    @Setter
    private PaymentMethod<?> takersSelectedPaymentMethod;
    @Setter
    private Monetary minBaseSideAmount;
    @Setter
    private Monetary maxBaseSideAmount;
    @Setter
    private Monetary fixBaseSideAmount;
    @Setter
    private Monetary minQuoteSideAmount;
    @Setter
    private Monetary maxQuoteSideAmount;
    @Setter
    private Monetary fixQuoteSideAmount;
    @Setter
    private PriceSpec priceSpec;
    @Setter
    private List<PaymentMethod<?>> paymentMethods;
    @Setter
    private String headline;
    @Setter
    private String headerPaymentMethod;
    @Setter
    private String detailsHeadline;
    @Setter
    private boolean isRangeAmount;
    @Setter
    private String paymentMethodDescription;
    @Setter
    private String paymentMethodsDisplayString;
    @Setter
    private String paymentMethodDetails;
    @Setter
    private String priceDescription;
    @Setter
    private String priceWithCode;
    @Setter
    private String priceDetails;
    @Setter
    private String price;
    @Setter
    private String priceCode;
    @Setter
    private double securityDepositAsPercent;
    @Setter
    private String formattedSecurityDepositAsPercent;
    @Setter
    private String securityDepositAsBtc;
    @Setter
    private String fee;
    @Setter
    private String feeDetails;
    @Setter
    private long marketPrice;
    @Setter
    private boolean isCrypto;
    private final BooleanProperty showCreateOfferSuccess = new SimpleBooleanProperty();
    @Setter
    private boolean publishInFlight;

    void reset() {
        offer = null;
        publishInFlight = false;
        accountsShareableWithPeer = false;
        amountStepViolation = Optional.empty();
        triggerPrice = Optional.empty();
        triggerPriceWithCode = null;
        triggerPriceDetails = null;
        takersSelectedPaymentMethod = null;
        minBaseSideAmount = null;
        maxBaseSideAmount = null;
        fixBaseSideAmount = null;
        minQuoteSideAmount = null;
        maxQuoteSideAmount = null;
        fixQuoteSideAmount = null;
        priceSpec = null;
        paymentMethods = null;
        headline = null;
        headerPaymentMethod = null;
        detailsHeadline = null;
        isRangeAmount = false;
        paymentMethodDescription = null;
        paymentMethodsDisplayString = null;
        priceDescription = null;
        priceWithCode = null;
        priceDetails = null;
        price = null;
        priceCode = null;
        formattedSecurityDepositAsPercent = null;
        securityDepositAsBtc = null;
        fee = null;
        feeDetails = null;
        marketPrice = 0;
        showCreateOfferSuccess.set(false);
    }
}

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

import bisq.account.payment_method.fiat.FiatPaymentMethod;
import bisq.account.payment_method.fiat.FiatPaymentRail;
import bisq.common.market.Market;
import bisq.offer.Direction;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The payment method rule is a rule of the offerbook message, not of the offer (rule 3 of
 * docs/specifications/offer/payment-methods.md): a stored trade whose offer breaks it, for example after a payment
 * rail dropped a currency, still loads (BT-15).
 */
class MuSigTradeStoredOfferPaymentMethodTest {
    @Test
    void storedTradeWithAnOfferWhichBreaksThePaymentMethodRuleLoads() throws Exception {
        MuSigTrade trade = MuSigTestTrades.createTrade(1_000_000, 0.25, Direction.SELL, true,
                new Market("BTC", "USD", "Bitcoin", "US Dollar"),
                FiatPaymentMethod.fromPaymentRail(FiatPaymentRail.SEPA));
        bisq.trade.protobuf.Trade stored = bisq.trade.protobuf.Trade.parseFrom(trade.toProto(false).toByteArray());

        MuSigTrade loaded = MuSigTrade.fromProto(stored);

        assertThat(loaded.getId()).isEqualTo(trade.getId());
        assertThat(loaded.getOffer()).isEqualTo(trade.getOffer());
        assertThatThrownBy(() -> loaded.getOffer().verifyPaymentMethodsSupportMarket())
                .isInstanceOf(IllegalArgumentException.class);
    }
}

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

package bisq.support.mediation.mu_sig;

import bisq.account.payment_method.fiat.FiatPaymentMethod;
import bisq.account.payment_method.fiat.FiatPaymentRail;
import bisq.common.market.Market;
import bisq.contract.mu_sig.MuSigContract;
import bisq.user.profile.UserProfile;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;

import static bisq.support.mu_sig.MuSigRequestSizeTestFixtures.TRADE_ID;
import static bisq.support.mu_sig.MuSigRequestSizeTestFixtures.createContract;
import static bisq.support.mu_sig.MuSigRequestSizeTestFixtures.createUserProfile;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The payment method rule is a rule of the offerbook message, not of the offer (rule 3 of
 * docs/specifications/offer/payment-methods.md): a stored mediation case whose offer breaks it still loads (BT-15).
 */
class MuSigMediationCaseStoredOfferPaymentMethodTest {
    @Test
    void storedMediationCaseWithAnOfferWhichBreaksThePaymentMethodRuleLoads() throws Exception {
        UserProfile requester = createUserProfile("requester");
        UserProfile peer = createUserProfile("peer");
        UserProfile mediator = createUserProfile("mediator");
        MuSigContract contract = createContract(requester, peer, Optional.of(mediator), Optional.empty(),
                "offer-sepa-in-usd", new Market("BTC", "USD", "Bitcoin", "US Dollar"),
                FiatPaymentMethod.fromPaymentRail(FiatPaymentRail.SEPA));
        MuSigMediationCase mediationCase = new MuSigMediationCase(new MuSigMediationRequest(TRADE_ID,
                contract,
                requester,
                peer,
                List.of(),
                mediator.getNetworkId()));
        bisq.support.protobuf.MuSigMediationCase stored =
                bisq.support.protobuf.MuSigMediationCase.parseFrom(mediationCase.toProto(false).toByteArray());

        MuSigMediationCase loaded = MuSigMediationCase.fromProto(stored);

        assertThat(loaded.getMuSigMediationRequest().getContract()).isEqualTo(contract);
        assertThatThrownBy(() -> loaded.getMuSigMediationRequest().getContract().getOffer()
                .verifyPaymentMethodsSupportMarket())
                .isInstanceOf(IllegalArgumentException.class);
    }
}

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

package bisq.offer.mu_sig.use_case.create_offer.amount.limits;

import bisq.account.payment_method.fiat.FiatPaymentRail;
import bisq.common.monetary.Fiat;
import bisq.offer.mu_sig.MuSigTradeAmountLimitsPolicy;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.util.Arrays;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

// INV-0008-08: the user-specific limit is the fail-closed new-user tier, not a constant.
class UserSpecificAmountLimitsProviderTest {
    @ParameterizedTest
    @EnumSource(FiatPaymentRail.class)
    void limitOfOneRailIsItsNewUserTier(FiatPaymentRail rail) {
        Fiat limit = UserSpecificAmountLimitsProvider.getUserSpecificLimitInUsd(List.of(rail));
        assertThat(limit).isEqualTo(MuSigTradeAmountLimitsPolicy.getNewUserLimitInUsd(rail));
        assertThat(limit).isNotEqualTo(Fiat.fromFaceValue(4000, "USD"));
        assertThat(limit.getValue()).isLessThanOrEqualTo(MuSigTradeAmountLimitsPolicy.getMaxTradeLimitInUsd(rail).getValue());
    }

    @Test
    void severalRailsGiveTheMostRestrictiveTier() {
        Fiat limit = UserSpecificAmountLimitsProvider.getUserSpecificLimitInUsd(
                List.of(FiatPaymentRail.ADVANCED_CASH, FiatPaymentRail.SEPA));
        assertThat(limit).isEqualTo(Fiat.fromFaceValue(500, "USD"));
    }

    @Test
    void noRailFallsBackToTheMostRestrictiveFiatTier() {
        long mostRestrictive = Arrays.stream(FiatPaymentRail.values())
                .map(MuSigTradeAmountLimitsPolicy::getNewUserLimitInUsd)
                .mapToLong(Fiat::getValue)
                .min()
                .orElseThrow();
        assertThat(UserSpecificAmountLimitsProvider.getUserSpecificLimitInUsd(List.of()).getValue())
                .isEqualTo(mostRestrictive);
    }
}

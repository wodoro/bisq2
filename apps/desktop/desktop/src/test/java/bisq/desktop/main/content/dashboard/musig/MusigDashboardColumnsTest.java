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

package bisq.desktop.main.content.dashboard.musig;

import bisq.common.monetary.Fiat;
import bisq.common.mu_sig.MuSigReleasePhase;
import bisq.i18n.Res;
import bisq.offer.mu_sig.MuSigTradeAmountLimitsPolicy;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.math.BigDecimal;

import static org.assertj.core.api.Assertions.assertThat;

// BU-45: the dashboard showed a fixed "10 000 USD" as the MuSig trade limit, also in the beta release, whose limit
// (MuSigTradeAmountLimitsPolicy) is 1000 USD
class MusigDashboardColumnsTest {
    @BeforeAll
    static void setUp() {
        Res.setAndApplyLanguageTag("en");
    }

    @Test
    void theMuSigTradeLimitIsTheLimitOfTheReleasePhase() {
        String beta = MusigDashboardColumns.Controller.formatMuSigMaxTradeLimit(MuSigReleasePhase.BETA);
        String ga = MusigDashboardColumns.Controller.formatMuSigMaxTradeLimit(MuSigReleasePhase.GA);

        assertThat(beta.replaceAll("[^0-9]", "")).isEqualTo("1000");
        assertThat(ga.replaceAll("[^0-9]", "")).isEqualTo("10000");
        assertThat(beta).endsWith(" USD");
    }

    // A phase which a later build adds is covered as well
    @ParameterizedTest
    @EnumSource(MuSigReleasePhase.class)
    void everyReleasePhaseShowsTheLimitOfThePolicy(MuSigReleasePhase phase) {
        Fiat limit = MuSigTradeAmountLimitsPolicy.getMaxUsdTradeAmount(phase);
        String wholeUsd = BigDecimal.valueOf(limit.getValue(), limit.getPrecision()).toBigInteger().toString();

        String shown = MusigDashboardColumns.Controller.formatMuSigMaxTradeLimit(phase);

        assertThat(shown.replaceAll("[^0-9]", "")).isEqualTo(wholeUsd);
        assertThat(shown).endsWith(" USD");
    }
}

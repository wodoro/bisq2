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

package bisq.desktop.main.content.trade_apps.roadmap;

import bisq.account.protocol_type.TradeProtocolType;
import bisq.i18n.Res;
import bisq.presentation.formatters.DateFormatter;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

class ProtocolRoadmapControllerTest {
    @BeforeAll
    static void setUp() {
        Res.setAndApplyLanguageTag("en");
    }

    // The page said "not released yet" also on the day a release sets the activation date
    @Test
    void theMuSigPageNamesTheActivationDate() {
        long activationDate = 1_790_000_000_000L;

        assertThat(ProtocolRoadmapController.releaseText(TradeProtocolType.MU_SIG, Optional.of(activationDate)))
                .isEqualTo(Res.get("tradeApps.MU_SIG.release.activationDate", DateFormatter.formatDate(activationDate)))
                .contains(DateFormatter.formatDate(activationDate));
    }

    @Test
    void theMuSigPageSaysNoReleaseEnabledItWhileTheActivationDateIsNotSet() {
        assertThat(ProtocolRoadmapController.releaseText(TradeProtocolType.MU_SIG, Optional.empty()))
                .isEqualTo(Res.get("tradeApps.MU_SIG.release.notActivated"))
                .doesNotContain("Q1", "Q2", "Q3", "Q4");
    }

    @Test
    void otherProtocolsKeepTheirRoadmapText() {
        assertThat(ProtocolRoadmapController.releaseText(TradeProtocolType.SUBMARINE, Optional.of(1L)))
                .isEqualTo(Res.get("tradeApps.SUBMARINE.release"));
    }
}

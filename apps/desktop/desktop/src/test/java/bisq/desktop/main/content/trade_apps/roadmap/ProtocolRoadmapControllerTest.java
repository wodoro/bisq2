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
import bisq.common.locale.LanguageRepository;
import bisq.i18n.Res;
import bisq.presentation.formatters.DateFormatter;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;

import java.util.List;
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

    @ParameterizedTest
    @EnumSource(value = TradeProtocolType.class, names = {"LIQUID_MU_SIG", "BISQ_LIGHTNING"})
    void thePageOfAProtocolBuiltOnMuSigNamesNoDateWhileTheActivationDateIsNotSet(TradeProtocolType tradeProtocolType) {
        assertThat(ProtocolRoadmapController.releaseText(tradeProtocolType, Optional.empty()))
                .isEqualTo(Res.get("tradeApps.builtOnMuSig.release.notActivated"))
                .startsWith("No release date is set. This protocol builds on")
                .contains("no Bisq release has enabled")
                .doesNotContain("Q1", "Q2", "Q3", "Q4");
    }

    // The date is the one of MuSig, and the page must not claim anymore that no release has enabled MuSig
    @ParameterizedTest
    @EnumSource(value = TradeProtocolType.class, names = {"LIQUID_MU_SIG", "BISQ_LIGHTNING"})
    void thePageOfAProtocolBuiltOnMuSigNamesTheActivationDateOfMuSig(TradeProtocolType tradeProtocolType) {
        long activationDate = 1_790_000_000_000L;

        assertThat(ProtocolRoadmapController.releaseText(tradeProtocolType, Optional.of(activationDate)))
                .isEqualTo(Res.get("tradeApps.builtOnMuSig.release.activationDate", DateFormatter.formatDate(activationDate)))
                .startsWith("No release date is set. This protocol builds on")
                .contains(DateFormatter.formatDate(activationDate))
                .doesNotContain("no Bisq release has enabled", "Q1", "Q2", "Q3", "Q4");
    }

    // The translated files still have the old estimates, which name a quarter and a year
    @ParameterizedTest
    @MethodSource("languageTags")
    void thePageOfAProtocolBuiltOnMuSigNamesNoEstimateInAnyLanguage(String languageTag) {
        Res.setAndApplyLanguageTag(languageTag);
        try {
            List.of(TradeProtocolType.LIQUID_MU_SIG, TradeProtocolType.BISQ_LIGHTNING).forEach(tradeProtocolType ->
                    assertThat(ProtocolRoadmapController.releaseText(tradeProtocolType, Optional.empty()))
                            .isNotBlank()
                            .doesNotContainPattern("\\p{Nd}"));
        } finally {
            Res.setAndApplyLanguageTag("en");
        }
    }

    static List<String> languageTags() {
        return LanguageRepository.LANGUAGE_TAGS;
    }

    @ParameterizedTest
    @EnumSource(value = TradeProtocolType.class,
            names = {"SUBMARINE", "LIQUID_SWAP", "BSQ_SWAP", "LIGHTNING_ESCROW", "MONERO_SWAP"})
    void otherProtocolsKeepTheirRoadmapText(TradeProtocolType tradeProtocolType) {
        assertThat(ProtocolRoadmapController.releaseText(tradeProtocolType, Optional.of(1L)))
                .isEqualTo(Res.get("tradeApps." + tradeProtocolType.name() + ".release"))
                .containsPattern("Q[1-4]/20\\d{2}");
    }
}

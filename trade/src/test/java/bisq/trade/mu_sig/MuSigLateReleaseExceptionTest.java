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

import bisq.trade.mu_sig.MuSigSellerReleaseTiming.Assessment;
import bisq.trade.mu_sig.MuSigSellerReleaseTiming.Stage;
import org.junit.jupiter.api.Test;

import java.util.EnumSet;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class MuSigLateReleaseExceptionTest {
    // The caller opens the late dialog with the stage of the refusal, and that dialog has a text only for the stages
    // which need the acknowledgement, so a refusal with another stage is a programming error at its origin
    @Test
    void aLateReleaseRefusalCarriesOnlyAStageWhichNeedsTheAcknowledgement() {
        for (Stage stage : Stage.values()) {
            Assessment assessment = assessment(stage);
            if (stage.needsAcknowledgement()) {
                assertThat(new MuSigLateReleaseException(assessment, "late").getStage()).isEqualTo(stage);
            } else {
                assertThatThrownBy(() -> new MuSigLateReleaseException(assessment, "late")).as(stage.name())
                        .isInstanceOf(IllegalArgumentException.class);
            }
        }
    }

    private static Assessment assessment(Stage stage) {
        boolean heights = EnumSet.of(Stage.ON_TIME, Stage.DEADLINE_AHEAD, Stage.DEADLINE_NEAR, Stage.PAST_CUTOFF,
                Stage.WARNING_DUE).contains(stage);
        return heights
                ? new Assessment(stage, Optional.of(2295), Optional.of(2439), Optional.of(2300))
                : new Assessment(stage, Optional.empty(), Optional.empty(), Optional.empty());
    }
}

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

import bisq.common.mu_sig.MusigdReason;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * warning-path.md rule 26: which refusal of the own Warning Tx a later block lifts.
 */
class MuSigOwnWarningTxOutcomeTest {
    @Test
    void aRefusalBeforeTheValidBlockAndARefusalOfTheTradesCheckArePastAfterTheNextBlock() {
        for (Optional<MusigdReason> reason : List.of(Optional.of(MusigdReason.TX_NOT_YET_VALID),
                Optional.<MusigdReason>empty())) {
            MuSigOwnWarningTxOutcome refused = MuSigOwnWarningTxOutcome.refused(reason, Optional.of(104));

            assertThat(refused.isRefusalPastAt(Optional.of(104))).as(reason.toString()).isFalse();
            assertThat(refused.isRefusalPastAt(Optional.of(103))).as(reason.toString()).isFalse();
            assertThat(refused.isRefusalPastAt(Optional.empty())).as(reason.toString()).isFalse();
            assertThat(refused.isRefusalPastAt(Optional.of(105))).as(reason.toString()).isTrue();
        }
    }

    // These need an action of the trader, or say that the path is closed
    @Test
    void otherRefusalsAndOtherOutcomesStay() {
        for (MusigdReason reason : MusigdReason.values()) {
            if (reason != MusigdReason.TX_NOT_YET_VALID) {
                assertThat(MuSigOwnWarningTxOutcome.refused(Optional.of(reason), Optional.of(104))
                        .isRefusalPastAt(Optional.of(200))).as(reason.name()).isFalse();
            }
        }
        assertThat(MuSigOwnWarningTxOutcome.refused(Optional.of(MusigdReason.TX_NOT_YET_VALID), Optional.empty())
                .isRefusalPastAt(Optional.of(200))).isFalse();
        assertThat(new MuSigOwnWarningTxOutcome(MuSigOwnWarningTxOutcome.Status.MAYBE_POSTED,
                Optional.of(MusigdReason.TX_NOT_YET_VALID)).isRefusalPastAt(Optional.of(200))).isFalse();
        assertThat(MuSigOwnWarningTxOutcome.PUBLISHING.isRefusalPastAt(Optional.of(200))).isFalse();
    }
}

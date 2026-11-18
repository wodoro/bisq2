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

import bisq.trade.mu_sig.MuSigDepositTxTracker.Change;
import org.junit.jupiter.api.Test;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class MuSigDepositTxTrackerTest {
    private static final String TX_ID = "ab".repeat(32);
    private static final String OTHER_TX_ID = "cd".repeat(32);

    @Test
    void theDepositIsSeenThenConfirmedOnce() {
        MuSigDepositTxTracker tracker = new MuSigDepositTxTracker(false);

        assertThat(tracker.apply(Optional.of(TX_ID), status(0))).isEqualTo(Change.SEEN);
        assertThat(tracker.apply(Optional.of(TX_ID), status(0))).isEqualTo(Change.NONE);
        assertThat(tracker.apply(Optional.of(TX_ID), status(1))).isEqualTo(Change.CONFIRMED);
        assertThat(tracker.apply(Optional.of(TX_ID), status(2))).isEqualTo(Change.NONE);
    }

    // The first snapshot can already carry the depth, for example after a restart of bisq2
    @Test
    void aDepositConfirmedAtDepthConfirmsAtTheFirstSnapshot() {
        MuSigDepositTxTracker tracker = new MuSigDepositTxTracker(false);

        assertThat(tracker.apply(Optional.of(TX_ID), status(6))).isEqualTo(Change.CONFIRMED);
        assertThat(tracker.getLast()).hasValueSatisfying(last -> assertThat(last.confirmations()).isEqualTo(6));
    }

    // INV-0005-22 and INV-0005-28: a reorg back changes no state and fires no second confirmation
    @Test
    void aReorgBackIsReportedButDoesNotConfirmAgain() {
        MuSigDepositTxTracker tracker = new MuSigDepositTxTracker(false);
        tracker.apply(Optional.of(TX_ID), status(1));

        assertThat(tracker.apply(Optional.of(TX_ID), status(0))).isEqualTo(Change.REORGED_BACK);
        assertThat(tracker.apply(Optional.of(TX_ID), status(0))).isEqualTo(Change.NONE);
        assertThat(tracker.apply(Optional.of(TX_ID), status(1))).isEqualTo(Change.NONE);
    }

    @Test
    void aTradeConfirmedBeforeARestartIsNotConfirmedAgain() {
        MuSigDepositTxTracker tracker = new MuSigDepositTxTracker(true);

        assertThat(tracker.apply(Optional.of(TX_ID), status(3))).isEqualTo(Change.NONE);
    }

    // The trade's own txid decides; a snapshot of another tx never confirms the trade
    @Test
    void aSnapshotOfAnotherTxIsIgnored() {
        MuSigDepositTxTracker tracker = new MuSigDepositTxTracker(false);

        assertThat(tracker.apply(Optional.of(TX_ID), new MuSigDepositTxStatus(OTHER_TX_ID, 5, 100)))
                .isEqualTo(Change.OTHER_TX);
        assertThat(tracker.getLast()).isEmpty();
        assertThat(tracker.apply(Optional.of(TX_ID), status(1))).isEqualTo(Change.CONFIRMED);
    }

    @Test
    void withoutOwnTxIdTheDaemonsTxIdIsUsed() {
        MuSigDepositTxTracker tracker = new MuSigDepositTxTracker(false);

        assertThat(tracker.apply(Optional.empty(), status(1))).isEqualTo(Change.CONFIRMED);
    }

    @Test
    void aStatusNeedsAValidTxId() {
        assertThat(MuSigDepositTxStatus.isTxId(TX_ID)).isTrue();
        assertThat(MuSigDepositTxStatus.isTxId("TODO")).isFalse();
        assertThat(MuSigDepositTxStatus.isTxId(TX_ID.toUpperCase())).isFalse();
        assertThat(MuSigDepositTxStatus.isTxId(null)).isFalse();
        assertThatThrownBy(() -> new MuSigDepositTxStatus("TODO", 0, 0)).isInstanceOf(IllegalArgumentException.class);
    }

    private static MuSigDepositTxStatus status(int confirmations) {
        return new MuSigDepositTxStatus(TX_ID, confirmations, 800_000 + confirmations);
    }
}

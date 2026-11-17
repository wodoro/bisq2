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

package bisq.trade.mu_sig.protocol;

import bisq.burningman.mu_sig.BurningmanSnapshots;
import bisq.offer.mu_sig.MuSigSecurityDeposits;
import bisq.offer.mu_sig.MuSigTradeFee;
import bisq.trade.mu_sig.DelayedPayoutTxReceiverService;
import org.junit.jupiter.api.Test;

import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * INV-0008-15. The deposit floor and formula, the trade fee schedule and formula, the snapshot
 * acceptance constants and the Redirect receiver cap are part of the trade protocol: both peers
 * must compute the same DepositTx and Redirect and accept the same snapshots. A change of any of
 * them must come with a new MuSigProtocol.VERSION, and then this record is updated together with
 * the version.
 */
class MuSigProtocolPinnedRulesTest {
    private static final String PINNED_VERSION = "2.0.0";

    @Test
    void depositRuleIsPinnedToTheProtocolVersion() {
        assertThat(MuSigProtocol.VERSION).isEqualTo(PINNED_VERSION);
        assertThat(MuSigSecurityDeposits.MIN_DEPOSIT_SATS).isEqualTo(50_000);
        assertThat(MuSigSecurityDeposits.computeDeposit(1_230_000, 2_500)).isEqualTo(307_500);
        assertThat(MuSigSecurityDeposits.computeDeposit(1_000_002, 2_500)).isEqualTo(250_001);
        assertThat(MuSigSecurityDeposits.computeDeposit(150_000, 5_000)).isEqualTo(75_000);
    }

    @Test
    void feeAndReceiverRulesArePinnedToTheProtocolVersion() {
        assertThat(MuSigProtocol.VERSION).isEqualTo(PINNED_VERSION);
        assertThat(MuSigTradeFee.SCHEDULE).isEqualTo(new MuSigTradeFee.Schedule(0, 0, 546, 0));
        assertThat(DelayedPayoutTxReceiverService.MAX_REDIRECT_RECEIVERS).isEqualTo(229);

        // The fee formula for a non-zero schedule: maker 50 bp, taker 100 bp, minimum 546 sats.
        MuSigTradeFee fee = MuSigTradeFee.compute(1_230_000, true, new MuSigTradeFee.Schedule(50, 100, 546, 300));
        assertThat(fee.getFee(true)).isEqualTo(6_150);
        assertThat(fee.getFee(false)).isEqualTo(12_300);
        assertThat(fee.getBuyerFee()).isEqualTo(6_150);
        assertThat(MuSigTradeFee.compute(50_000, false, new MuSigTradeFee.Schedule(50, 100, 546, 300)).getFee(true))
                .isEqualTo(546);
    }

    // Which snapshots peers accept and how their receivers are weighted.
    @Test
    void snapshotRulesArePinnedToTheProtocolVersion() {
        assertThat(MuSigProtocol.VERSION).isEqualTo(PINNED_VERSION);
        assertThat(BurningmanSnapshots.WEIGHT_SCALE).isEqualTo(10_000);
        assertThat(BurningmanSnapshots.MIN_INCLUDED_SHARE_SUM).isEqualTo(0.9);
        assertThat(BurningmanSnapshots.MAX_SNAPSHOT_AGE_MS).isEqualTo(TimeUnit.DAYS.toMillis(7));
        assertThat(BurningmanSnapshots.NUM_ACCEPTED_HEIGHTS).isEqualTo(2);
    }
}

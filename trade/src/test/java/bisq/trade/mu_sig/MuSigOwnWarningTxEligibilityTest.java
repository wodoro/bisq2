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

import bisq.account.payment_method.TradeDuration;
import bisq.common.bitcoin.BitcoinNetwork;
import bisq.trade.mu_sig.MuSigOwnWarningTxEligibility.Blocker;
import bisq.trade.mu_sig.MuSigOwnWarningTxEligibility.Eligibility;
import bisq.trade.mu_sig.protocol.MuSigTradeState;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

class MuSigOwnWarningTxEligibilityTest {
    private static final String DEPOSIT_TX_ID = "aa".repeat(32);

    // warning-path.md rule 20: from h_D + W - 1 on (regtest W 5), and the block is known before
    @Test
    void theWarningTxIsOfferedFromTheFirstTipOfItsLock() {
        Eligibility before = check(snapshot(100, 103));
        assertThat(before.blocker()).contains(Blocker.WARNING_LOCK_NOT_ENDED);
        assertThat(before.firstTip()).contains(104);
        assertThat(before.findBlocksLeft()).contains(1);

        Eligibility at = check(snapshot(100, 104));
        assertThat(at.isEligible()).isTrue();
        assertThat(at.findBlocksLeft()).contains(0);
    }

    @Test
    void withoutAConfirmedDepositOrTheNetworkNothingIsOffered() {
        assertThat(check(null).blocker()).contains(Blocker.DEPOSIT_NOT_CONFIRMED);
        assertThat(check(new MuSigDepositTxStatus(DEPOSIT_TX_ID, 0, 200)).blocker())
                .contains(Blocker.DEPOSIT_NOT_CONFIRMED);
        assertThat(check(new MuSigDepositTxStatus(DEPOSIT_TX_ID, 50, 200, List.of(), true)).blocker())
                .contains(Blocker.DEPOSIT_NOT_CONFIRMED);
        assertThat(MuSigOwnWarningTxEligibility.check(MuSigTradeState.DEPOSIT_TX_CONFIRMED, true, snapshot(100, 200),
                Optional.empty(), Optional.empty()).blocker()).contains(Blocker.NETWORK_UNKNOWN);
    }

    // musigd refuses the step on the Warning path, for a degraded trade and in an error state
    @Test
    void aDaemonStatusWhichMusigdRefusesBlocksIt() {
        for (MuSigDaemonTradeStatus status : List.of(status(MuSigDaemonTradeStatus.Status.LIVE, "SellersWarning",
                        Optional.empty()),
                status(MuSigDaemonTradeStatus.Status.DEGRADED, "Deposit", Optional.empty()),
                status(MuSigDaemonTradeStatus.Status.LIVE, "Deposit", Optional.of("Reorged")))) {
            assertThat(MuSigOwnWarningTxEligibility.check(MuSigTradeState.DEPOSIT_TX_CONFIRMED, true,
                    snapshot(100, 200), Optional.of(status), Optional.of(BitcoinNetwork.REGTEST)).blocker())
                    .as("%s", status).contains(Blocker.DAEMON_STATUS);
        }
    }

    // bisq-musig ADR-0002 D4: a seller who released its key share never posts its Warning Tx
    @Test
    void theSellerAfterTheReceiptConfirmationAndEveryOtherStateAreRefused() {
        assertThat(MuSigOwnWarningTxEligibility.isPossibleInState(MuSigTradeState.SELLER_CONFIRMED_PAYMENT_RECEIPT,
                false)).isFalse();
        long buyers = Stream.of(MuSigTradeState.values())
                .filter(state -> MuSigOwnWarningTxEligibility.isPossibleInState(state, true)).count();
        long sellers = Stream.of(MuSigTradeState.values())
                .filter(state -> MuSigOwnWarningTxEligibility.isPossibleInState(state, false)).count();
        assertThat(buyers).isEqualTo(3);
        assertThat(sellers).isEqualTo(3);
    }

    // warning-path.md rule 20: no trade period timer is needed, as the mainnet warning lock outlasts every trade period
    @Test
    void theMainnetWarningLockIsLongerThanEveryTradePeriod() {
        Duration lock = Duration.ofMinutes(10L * MuSigTimelocks.of(BitcoinNetwork.MAINNET).warning());
        for (TradeDuration duration : TradeDuration.values()) {
            assertThat(lock).as("%s", duration).isGreaterThan(Duration.ofMillis(duration.getTime()));
        }
    }

    private static Eligibility check(MuSigDepositTxStatus snapshot) {
        return MuSigOwnWarningTxEligibility.check(MuSigTradeState.BUYER_INITIATED_PAYMENT, true, snapshot,
                Optional.empty(), Optional.of(BitcoinNetwork.REGTEST));
    }

    private static MuSigDepositTxStatus snapshot(int depositHeight, int tip) {
        return new MuSigDepositTxStatus(DEPOSIT_TX_ID, tip - depositHeight + 1, tip);
    }

    private static MuSigDaemonTradeStatus status(MuSigDaemonTradeStatus.Status status, String state,
                                                 Optional<String> errorState) {
        return new MuSigDaemonTradeStatus(status, state, errorState, 1, 0, MuSigDaemonTradeStatus.DepositTimeout.NONE,
                0);
    }
}

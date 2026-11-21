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

import bisq.common.bitcoin.BitcoinNetwork;
import bisq.trade.mu_sig.protocol.MuSigTradeState;

import javax.annotation.Nullable;
import java.util.EnumSet;
import java.util.Optional;
import java.util.Set;

/**
 * Whether the trader may post its own Warning Tx now (warning-path.md rules 20 to 22, ADR-0006: the client offers the
 * action from the warning lock on and shows the block before). musigd decides; this check keeps the user from an action
 * which musigd would refuse, and the screen from offering it.
 * <p>
 * The states are those from which musigd moves to the trader's own Warning state (bisq-musig protocol/src/state.rs):
 * the confirmed deposit, the buyer after message E, the seller after it got message E, and a signed custom payout. A
 * seller who confirmed the receipt released its key share with message F and can never post its Warning Tx: the buyer
 * would hold the full key of the escrow and take it with a Penalty Tx (ADR-0002 D4).
 * <p>
 * The check does not depend on the release phase. While the Redirect has no return path, BETA criterion 13 of
 * activation.md is open: the maintainers decide whether the button stays in a release (see
 * MuSigActivation.ACTIVATION_DATE).
 */
public final class MuSigOwnWarningTxEligibility {
    private static final Set<MuSigTradeState> BUYERS_STATES = EnumSet.of(
            MuSigTradeState.DEPOSIT_TX_CONFIRMED,
            MuSigTradeState.BUYER_INITIATED_PAYMENT,
            MuSigTradeState.CUSTOM_PAYOUT_SIGNED);
    private static final Set<MuSigTradeState> SELLERS_STATES = EnumSet.of(
            MuSigTradeState.DEPOSIT_TX_CONFIRMED,
            MuSigTradeState.SELLER_RECEIVED_INITIATED_PAYMENT_MESSAGE,
            MuSigTradeState.CUSTOM_PAYOUT_SIGNED);

    public enum Blocker {
        // The state has no move to the own Warning state of musigd
        NOT_IN_THIS_STATE,
        // musigd reports the trade on the Warning path, degraded, or in an error state, where it refuses the step
        DAEMON_STATUS,
        // The chain watch of this run has not shown the DepositTx confirmed
        DEPOSIT_NOT_CONFIRMED,
        // The network of musigd, and so the warning lock, is not known
        NETWORK_UNKNOWN,
        // The Warning Tx cannot be in a block before the warning lock W ended (BIP68: h_D + W)
        WARNING_LOCK_NOT_ENDED
    }

    /**
     * @param blocker  Empty if the trader may post its Warning Tx now
     * @param firstTip The first chain tip at which musigd takes the Warning Tx (h_D + W - 1), once the deposit height
     *                 and the network are known
     * @param tip      The chain tip of the latest snapshot
     */
    public record Eligibility(Optional<Blocker> blocker, Optional<Integer> firstTip, Optional<Integer> tip) {
        public boolean isEligible() {
            return blocker.isEmpty();
        }

        /**
         * The blocks until musigd takes the Warning Tx, 0 once it does. Empty while the first tip is unknown.
         */
        public Optional<Integer> findBlocksLeft() {
            return firstTip.flatMap(first -> tip.map(current -> Math.max(0, first - current)));
        }
    }

    private MuSigOwnWarningTxEligibility() {
    }

    /**
     * Whether a trade in the state may move to its own Warning state at all, whatever the chain shows.
     */
    public static boolean isPossibleInState(MuSigTradeState state, boolean isBuyer) {
        return (isBuyer ? BUYERS_STATES : SELLERS_STATES).contains(state);
    }

    public static Eligibility check(MuSigTrade trade, Optional<BitcoinNetwork> network) {
        return check(trade.getTradeState(), trade.isBuyer(), trade.depositTxStatusObservable().get(),
                Optional.ofNullable(trade.daemonTradeStatusObservable().get()), network);
    }

    public static Eligibility check(MuSigTradeState state,
                                    boolean isBuyer,
                                    @Nullable MuSigDepositTxStatus snapshot,
                                    Optional<MuSigDaemonTradeStatus> daemonStatus,
                                    Optional<BitcoinNetwork> network) {
        Optional<Integer> tip = Optional.ofNullable(snapshot).map(MuSigDepositTxStatus::tipHeight);
        Optional<Integer> firstTip = network.flatMap(net -> Optional.ofNullable(snapshot)
                .filter(MuSigDepositTxStatus::isConfirmed)
                .map(status -> MuSigTimelocks.of(net).firstWarningTip(depositHeight(status))));
        Optional<Blocker> blocker = findBlocker(state, isBuyer, snapshot, daemonStatus, network, firstTip);
        return new Eligibility(blocker, firstTip, tip);
    }

    private static Optional<Blocker> findBlocker(MuSigTradeState state,
                                                 boolean isBuyer,
                                                 @Nullable MuSigDepositTxStatus snapshot,
                                                 Optional<MuSigDaemonTradeStatus> daemonStatus,
                                                 Optional<BitcoinNetwork> network,
                                                 Optional<Integer> firstTip) {
        if (!isPossibleInState(state, isBuyer)) {
            return Optional.of(Blocker.NOT_IN_THIS_STATE);
        }
        boolean refusedByTheDaemon = daemonStatus
                .filter(status -> status.isOnTheWarningPath()
                        || status.status() == MuSigDaemonTradeStatus.Status.DEGRADED
                        || status.errorState().isPresent())
                .isPresent();
        if (refusedByTheDaemon) {
            return Optional.of(Blocker.DAEMON_STATUS);
        }
        if (snapshot == null || !snapshot.isConfirmed() || snapshot.depositConflicted()) {
            return Optional.of(Blocker.DEPOSIT_NOT_CONFIRMED);
        }
        if (network.isEmpty()) {
            return Optional.of(Blocker.NETWORK_UNKNOWN);
        }
        return snapshot.tipHeight() < firstTip.orElseThrow()
                ? Optional.of(Blocker.WARNING_LOCK_NOT_ENDED)
                : Optional.empty();
    }

    // The block of the DepositTx, h_D: a tx with one confirmation is in the tip block
    private static int depositHeight(MuSigDepositTxStatus snapshot) {
        return snapshot.tipHeight() - snapshot.confirmations() + 1;
    }
}

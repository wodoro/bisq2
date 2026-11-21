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

import java.util.Optional;

/**
 * What became of the user's request to post the own Warning Tx in this run (warning-path.md rule 22), for the screen.
 * Not persisted: after a restart the trade state and the daemon status tell whether musigd posted it.
 *
 * @param reason       The daemon's reason of a refusal or of an answer which may have applied; empty otherwise
 * @param refusedAtTip The chain tip of the trade's latest snapshot at a refusal; empty otherwise or while unknown
 */
public record MuSigOwnWarningTxOutcome(Status status, Optional<MusigdReason> reason, Optional<Integer> refusedAtTip) {
    public enum Status {
        NONE,
        // The step runs
        PUBLISHING,
        // musigd decided the Warning Tx and sent it to the network
        POSTED,
        // Nothing changed: the check of the trade or musigd refused it
        REFUSED,
        // musigd may have decided it (for example, the node did not take the tx, or the answer was lost); the trade
        // follows the daemon's state
        MAYBE_POSTED
    }

    public static final MuSigOwnWarningTxOutcome NONE = new MuSigOwnWarningTxOutcome(Status.NONE, Optional.empty());
    public static final MuSigOwnWarningTxOutcome PUBLISHING =
            new MuSigOwnWarningTxOutcome(Status.PUBLISHING, Optional.empty());
    public static final MuSigOwnWarningTxOutcome POSTED = new MuSigOwnWarningTxOutcome(Status.POSTED, Optional.empty());

    public MuSigOwnWarningTxOutcome(Status status, Optional<MusigdReason> reason) {
        this(status, reason, Optional.empty());
    }

    public static MuSigOwnWarningTxOutcome refused(Optional<MusigdReason> reason, Optional<Integer> tip) {
        return new MuSigOwnWarningTxOutcome(Status.REFUSED, reason, tip);
    }

    /**
     * Whether this is a refusal which only a later block could lift, and a block came since (warning-path.md rule
     * 26): musigd had not seen the block from which the Warning Tx is valid (TX_NOT_YET_VALID), or the trade's own
     * check refused it (no reason). The trader can try again, so the screen no longer shows the refusal. Other
     * refusals need an action of the trader or end the path, so they stay until the next request.
     */
    public boolean isRefusalPastAt(Optional<Integer> tip) {
        boolean liftedByABlock = reason.isEmpty() || reason.get() == MusigdReason.TX_NOT_YET_VALID;
        return status == Status.REFUSED
                && liftedByABlock
                && refusedAtTip.isPresent()
                && tip.filter(current -> current > refusedAtTip.get()).isPresent();
    }
}

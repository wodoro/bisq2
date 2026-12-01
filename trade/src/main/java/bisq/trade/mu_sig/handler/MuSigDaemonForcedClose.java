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
package bisq.trade.mu_sig.handler;

import bisq.common.mu_sig.MusigdException;
import bisq.common.mu_sig.MusigdReason;
import bisq.trade.mu_sig.MuSigDaemonTradeStatus;
import bisq.trade.protobuf.GetTradeStatusRequest;
import bisq.trade.protobuf.MusigGrpc;
import bisq.wallet.musigd.MusigdErrors;
import io.grpc.StatusRuntimeException;

/**
 * musigd sends the seller's Swap Tx itself when it is due and closes the trade Forced (bisq-musig ADR-0002 D4). A
 * CloseTrade of the seller after that is refused with ILLEGAL_STATE if it carries the buyer's key share of a late
 * message G, or if such a share is stored: musigd stores the share first, and the forced and the cooperative closure do
 * not follow each other (close-timeouts.md rule 11). Only the daemon's own forced close makes such a refusal expected.
 */
public final class MuSigDaemonForcedClose {
    private MuSigDaemonForcedClose() {
    }

    /**
     * Called by the handler of the step after the refused CloseTrade, so an ILLEGAL_STATE refusal holds the trade's
     * monitor for two deadline-bounded calls (CloseTrade, then GetTradeStatus) instead of one.
     *
     * @throws MusigdException if GetTradeStatus fails, so that the step runs again instead of being alerted
     */
    public static boolean isRefusalAfterTheDaemonsForcedClose(MusigGrpc.MusigBlockingStub blockingStub,
                                                             String tradeId,
                                                             StatusRuntimeException refusal) {
        MusigdException error = MusigdErrors.toMusigdException("CloseTrade", refusal, true);
        if (error.getReason() != MusigdReason.ILLEGAL_STATE) {
            return false;
        }
        try {
            return MuSigDaemonTradeStatus.fromProto(blockingStub.getTradeStatus(GetTradeStatusRequest.newBuilder()
                    .setTradeId(tradeId)
                    .build())).isForceClosed();
        } catch (StatusRuntimeException e) {
            throw MusigdErrors.toMusigdException("GetTradeStatus", e, false);
        }
    }
}

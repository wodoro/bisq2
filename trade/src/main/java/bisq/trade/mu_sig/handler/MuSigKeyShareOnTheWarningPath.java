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
import bisq.trade.protobuf.CloseTradeRequest;
import bisq.trade.protobuf.GetTradeStatusRequest;
import bisq.trade.protobuf.MusigGrpc;
import bisq.wallet.musigd.MusigdErrors;
import com.google.protobuf.ByteString;
import io.grpc.StatusRuntimeException;
import lombok.extern.slf4j.Slf4j;

/**
 * The peer's key share of a closing message (message F for the buyer, G for the seller) which arrives after a Warning
 * Tx confirmed (warning-path.md). musigd stores the share before it tries the cooperative close, which it then refuses
 * with ILLEGAL_STATE, as no cooperative close follows a Warning state. With the share musigd answers a Warning Tx of the
 * peer with the Penalty Tx instead of the Redirect Tx, so the trade hands it over instead of dropping the message.
 */
@Slf4j
public final class MuSigKeyShareOnTheWarningPath {
    private MuSigKeyShareOnTheWarningPath() {
    }

    /**
     * Called by the handler of the step outside of the monitor (MuSigDaemonStep).
     *
     * @throws StatusRuntimeException if musigd refused the call for another reason than the Warning path
     * @throws MusigdException        if GetTradeStatus fails, so that the step runs again
     */
    public static void handOver(MusigGrpc.MusigBlockingStub blockingStub, String tradeId, byte[] peersKeyShare) {
        CloseTradeRequest request = CloseTradeRequest.newBuilder()
                .setTradeId(tradeId)
                .setMyOutputPeersPrvKeyShare(ByteString.copyFrom(peersKeyShare))
                .build();
        try {
            blockingStub.closeTrade(request);
            // No cooperative close follows a Warning state in musigd, so the trade does not send its own key share
            log.error("musigd closed trade {} cooperatively, although it reported a Warning Tx. The trade does not "
                    + "send its own key share.", tradeId);
        } catch (StatusRuntimeException e) {
            if (!isRefusalOnTheWarningPath(blockingStub, tradeId, e)) {
                throw e;
            }
            log.info("musigd stored the peer's key share of trade {}, which came after a Warning Tx", tradeId);
        }
    }

    private static boolean isRefusalOnTheWarningPath(MusigGrpc.MusigBlockingStub blockingStub,
                                                     String tradeId,
                                                     StatusRuntimeException refusal) {
        // ILLEGAL_STATE also refuses a CloseTrade in other states (MuSigDaemonForcedClose), so GetTradeStatus confirms
        // the Warning path. musigd commits the share before it tries the close and keeps it when the close fails.
        // CloseTrade signs nothing with the wallet, so the ILLEGAL_STATE of a wallet whose seed words do not give its
        // descriptors cannot be the cause here
        MusigdException error = MusigdErrors.toMusigdException("CloseTrade", refusal, true);
        if (error.getReason() != MusigdReason.ILLEGAL_STATE) {
            return false;
        }
        try {
            return MuSigDaemonTradeStatus.fromProto(blockingStub.getTradeStatus(GetTradeStatusRequest.newBuilder()
                    .setTradeId(tradeId)
                    .build())).isOnTheWarningPath();
        } catch (StatusRuntimeException e) {
            throw MusigdErrors.toMusigdException("GetTradeStatus", e, false);
        }
    }
}

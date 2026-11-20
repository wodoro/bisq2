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

package bisq.trade.mu_sig.messages.network.handler.seller;

import bisq.common.data.ByteArray;
import bisq.common.proto.UnresolvableProtobufException;
import bisq.trade.ServiceProvider;
import bisq.trade.mu_sig.MuSigTrade;
import bisq.trade.mu_sig.MuSigTradeParty;
import bisq.trade.mu_sig.handler.MuSigDaemonForcedClose;
import bisq.trade.mu_sig.handler.MuSigDaemonStep;
import bisq.trade.mu_sig.handler.MuSigStepObsoleteException;
import bisq.trade.mu_sig.handler.MuSigTradeMessageHandler;
import bisq.trade.mu_sig.messages.grpc.CloseTradeResponse;
import bisq.trade.mu_sig.messages.network.CooperativeClosureMessage_G;
import bisq.trade.mu_sig.protocol.MuSigProtocolException;
import bisq.trade.protobuf.CloseTradeRequest;
import com.google.protobuf.ByteString;
import io.grpc.StatusRuntimeException;
import lombok.extern.slf4j.Slf4j;

@Slf4j
public final class CooperativeClosureMessage_G_Handler extends MuSigTradeMessageHandler<MuSigTrade, CooperativeClosureMessage_G>
        implements MuSigDaemonStep<CooperativeClosureMessage_G> {
    private ByteArray peersOutputPrvKeyShare;
    private CloseTradeResponse myCloseTradeResponse;

    public CooperativeClosureMessage_G_Handler(ServiceProvider serviceProvider, MuSigTrade model) {
        super(serviceProvider, model);
    }

    @Override
    protected void verify(CooperativeClosureMessage_G message) {
    }

    @Override
    protected void process(CooperativeClosureMessage_G message) {
        try {
            peersOutputPrvKeyShare = message.getPeerOutputPrvKeyShare();

            // ClosureType.COOPERATIVE
            // *** SELLER CLOSES TRADE ***
            CloseTradeRequest closeTradeRequest = CloseTradeRequest.newBuilder()
                    .setTradeId(trade.getId())
                    .setMyOutputPeersPrvKeyShare(ByteString.copyFrom(peersOutputPrvKeyShare.getBytes()))
                    .build();
            myCloseTradeResponse = CloseTradeResponse.fromProto(closeTrade(closeTradeRequest));
        } catch (UnresolvableProtobufException e) {
            throw new MuSigProtocolException(e);
        }
    }

    // A G which comes after the daemon's own forced close changes nothing. It is dropped without an alert or a report,
    // and the status check moves the trade to the forced closure
    private bisq.trade.protobuf.CloseTradeResponse closeTrade(CloseTradeRequest closeTradeRequest) {
        try {
            return blockingStub.closeTrade(closeTradeRequest);
        } catch (StatusRuntimeException e) {
            if (!MuSigDaemonForcedClose.isRefusalAfterTheDaemonsForcedClose(blockingStub, trade.getId(), e)) {
                throw e;
            }
            log.info("Message G of trade {} came after musigd closed the trade Forced. We drop it.", trade.getId());
            tradeService.requestTradeStatusCheck(trade);
            throw new MuSigStepObsoleteException("musigd closed the trade Forced before message G arrived");
        }
    }

    @Override
    protected void commit() {
        MuSigTradeParty mySelf = trade.getMyself();
        MuSigTradeParty peer = trade.getPeer();

        mySelf.setMyCloseTradeResponse(myCloseTradeResponse);
        peer.setPeersOutputPrvKeyShare(peersOutputPrvKeyShare);
    }

    @Override
    protected void sendLogMessage() {
        sendLogMessage("Seller received peersOutputPrvKeyShare.\n" +
                "Seller closed trade.");
    }
}

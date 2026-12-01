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

package bisq.trade.mu_sig.messages.network.handler.taker;

import bisq.common.proto.UnresolvableProtobufException;
import bisq.trade.ServiceProvider;
import bisq.trade.mu_sig.MuSigTrade;
import bisq.trade.mu_sig.MuSigTradeParty;
import bisq.trade.mu_sig.handler.MuSigDaemonStep;
import bisq.trade.mu_sig.handler.MuSigTradeMessageHandler;
import bisq.trade.mu_sig.messages.grpc.DepositPsbt;
import bisq.trade.mu_sig.messages.grpc.PartialSignaturesMessage;
import bisq.trade.mu_sig.messages.network.SetupTradeMessage_D;
import bisq.trade.mu_sig.messages.network.mu_sig_data.PartialSignatures;
import bisq.trade.mu_sig.protocol.MuSigProtocol;
import bisq.trade.mu_sig.protocol.MuSigProtocolException;
import bisq.trade.protobuf.DepositTxSignatureRequest;
import lombok.extern.slf4j.Slf4j;

/**
 * The taker signs the DepositTx with the maker's partial signatures. The publish is the next step
 * (PublishDepositTxEvent), so that a failed publish is retried without signing again (bisq-musig ADR-0009 R1).
 */
@Slf4j
public abstract class BaseSetupTradeMessage_D_Handler extends MuSigTradeMessageHandler<MuSigTrade, SetupTradeMessage_D>
        implements MuSigDaemonStep<SetupTradeMessage_D> {
    protected PartialSignatures peersPartialSignatures;
    protected DepositPsbt peersDepositPsbt;
    protected DepositPsbt myDepositPsbt;

    public BaseSetupTradeMessage_D_Handler(ServiceProvider serviceProvider, MuSigTrade model) {
        super(serviceProvider, model);
    }

    @Override
    protected void verify(SetupTradeMessage_D message) {
        MuSigProtocol.verifyPinnedVersion(trade, message.getProtocolVersion());
    }

    @Override
    protected void process(SetupTradeMessage_D message) {
        try {
            peersPartialSignatures = message.getPartialSignatures();
            peersDepositPsbt = new DepositPsbt(message.getDepositPsbt());

            PartialSignaturesMessage peersPartialSignaturesMessage = PartialSignaturesMessage.from(peersPartialSignatures);
            DepositTxSignatureRequest depositTxSignatureRequest = DepositTxSignatureRequest.newBuilder()
                    .setTradeId(trade.getId())
                    .setPeersPartialSignatures(peersPartialSignaturesMessage.toProto(true))
                    .build();
            // The write-ahead marker is on disk before the daemon can sign (ADR-0009 R1, INV-0009-31)
            tradeService.persistDepositSigningMarker(trade, stepGuard());
            myDepositPsbt = DepositPsbt.fromProto(blockingStub.signDepositTx(depositTxSignatureRequest));
        } catch (UnresolvableProtobufException e) {
            throw new MuSigProtocolException(e);
        }
    }

    @Override
    protected void commit() {
        MuSigTradeParty mySelf = trade.getMyself();
        MuSigTradeParty peer = trade.getPeer();

        mySelf.setMyDepositPsbt(myDepositPsbt);
        peer.setPeersPartialSignatures(peersPartialSignatures);
        peer.setMyDepositPsbt(peersDepositPsbt);
    }

    @Override
    protected void sendLogMessage() {
        sendLogMessage("Taker received peers partialSignatures and depositPsbt.\n" +
                "Taker created depositPsbt.");
    }
}

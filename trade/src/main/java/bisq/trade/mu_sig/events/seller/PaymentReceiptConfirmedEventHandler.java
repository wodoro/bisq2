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

package bisq.trade.mu_sig.events.seller;

import bisq.common.proto.UnresolvableProtobufException;
import bisq.common.util.StringUtils;
import bisq.trade.ServiceProvider;
import bisq.trade.mu_sig.MuSigTrade;
import bisq.trade.mu_sig.handler.MuSigDaemonStep;
import bisq.trade.mu_sig.handler.MuSigTradeEventHandlerAsMessageSender;
import bisq.trade.mu_sig.messages.grpc.SwapTxSignatureResponse;
import bisq.trade.mu_sig.messages.network.PaymentReceivedMessage_F;
import bisq.trade.mu_sig.messages.network.mu_sig_data.SwapTxSignature;
import bisq.trade.mu_sig.protocol.MuSigProtocolException;
import bisq.trade.protobuf.SwapTxSignatureRequest;
import lombok.extern.slf4j.Slf4j;

import static com.google.common.base.Preconditions.checkState;

@Slf4j
public final class PaymentReceiptConfirmedEventHandler extends MuSigTradeEventHandlerAsMessageSender<MuSigTrade, PaymentReceiptConfirmedEvent>
        implements MuSigDaemonStep<PaymentReceiptConfirmedEvent> {
    private SwapTxSignatureResponse mySwapTxSignatureResponse;
    private SwapTxSignature swapTxSignature;

    public PaymentReceiptConfirmedEventHandler(ServiceProvider serviceProvider, MuSigTrade model) {
        super(serviceProvider, model);
    }

    // The seller cannot check who paid without the buyer's account data. The trade service refuses the step without
    // it; the handler checks it again for a step which runs as a retry or after a restart (deposit-confirmation.md
    // rule 9)
    @Override
    protected void verifyIntegrity(PaymentReceiptConfirmedEvent event) {
        checkState(trade.getPeer().getAccountPayload().isPresent(),
                "The buyer's account data of trade %s is missing. The receipt confirmation is refused.", trade.getId());
    }

    @Override
    public void process(PaymentReceiptConfirmedEvent event) {
        try {
            mySwapTxSignatureResponse = SwapTxSignatureResponse.fromProto(blockingStub.signSwapTx(SwapTxSignatureRequest.newBuilder()
                    .setTradeId(trade.getId())
                    .setSellerReadyToRelease(true)
                    .build()));
            // A response without the key share cannot become message F; it fails here, before commit() stores the
            // response and starts the close timeout
            swapTxSignature = SwapTxSignature.from(mySwapTxSignatureResponse);
        } catch (UnresolvableProtobufException e) {
            throw new MuSigProtocolException(e);
        }
    }

    @Override
    protected void commit() {
        trade.getMyself().setMySwapTxSignatureResponse(mySwapTxSignatureResponse);
        tradeService.startCloseTradeTimeout(trade, new SellersCloseTradeTimeoutEvent());
    }

    @Override
    protected void sendMessage() {
        // TODO simulate storage of swapTx in blockchain
      /*  byte[] swapTx = mySwapTxSignatureResponse.getSwapTx();
        Path path = PlatformUtils.getUserDataDir().resolve("swapTx_" + trade.getId());
        try {
            FileUtils.write(path.toString(), swapTx);
        } catch (IOException e) {
            throw new MuSigProtocolException(e);
        }*/

        send(new PaymentReceivedMessage_F(StringUtils.createUid(),
                trade.getId(),
                trade.getProtocolVersion(),
                trade.getMyIdentity().getNetworkId(),
                trade.getPeer().getNetworkId(),
                swapTxSignature));
    }

    @Override
    protected void sendLogMessage() {
        sendLogMessage("Seller confirmed payment receipt.\n" +
                "Seller sends swapTxSignature to buyer.");
    }
}

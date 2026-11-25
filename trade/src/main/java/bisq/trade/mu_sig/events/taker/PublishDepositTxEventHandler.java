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

package bisq.trade.mu_sig.events.taker;

import bisq.account.accounts.AccountPayload;
import bisq.common.data.ByteArray;
import bisq.common.util.StringUtils;
import bisq.trade.ServiceProvider;
import bisq.trade.mu_sig.MuSigTrade;
import bisq.trade.mu_sig.grpc.MusigdStreams;
import bisq.trade.mu_sig.handler.MuSigDaemonStep;
import bisq.trade.mu_sig.handler.MuSigTradeEventHandlerAsMessageSender;
import bisq.trade.mu_sig.messages.grpc.DepositPsbt;
import bisq.trade.mu_sig.messages.network.SendAccountPayloadAndDepositTxMessage;
import bisq.trade.protobuf.PublishDepositTxRequest;
import lombok.extern.slf4j.Slf4j;

/**
 * The taker publishes the DepositTx which both traders signed, then sends the maker the DepositTx and the payment
 * account data. The request is built from the stored peer PSBT only, so a retry sends the same request. musigd signs
 * nothing for it: it combines the stored signatures and sends the same tx again (step-failures.md rule 3).
 */
@Slf4j
public final class PublishDepositTxEventHandler extends MuSigTradeEventHandlerAsMessageSender<MuSigTrade, PublishDepositTxEvent>
        implements MuSigDaemonStep<PublishDepositTxEvent> {
    private DepositPsbt myDepositPsbt;
    private AccountPayload<?> accountPayload;

    public PublishDepositTxEventHandler(ServiceProvider serviceProvider, MuSigTrade model) {
        super(serviceProvider, model);
    }

    @Override
    public void process(PublishDepositTxEvent event) {
        // The signed trade is on disk before the daemon can publish
        tradeService.persistBeforeDepositPublish(trade, stepGuard());
        DepositPsbt peersDepositPsbt = trade.getPeer().getMyDepositPsbt()
                .orElseThrow(() -> new IllegalStateException("The peer's deposit PSBT is not stored"));
        myDepositPsbt = trade.getMyself().getMyDepositPsbt()
                .orElseThrow(() -> new IllegalStateException("Our deposit PSBT is not stored"));
        // Checked before the publish, so that nothing fails after it
        accountPayload = trade.getTaker().getAccountPayload()
                .orElseThrow(() -> new IllegalStateException("Our account payload is not stored"));
        PublishDepositTxRequest publishDepositTxRequest = PublishDepositTxRequest.newBuilder()
                .setTradeId(trade.getId())
                .setPeersDepositPsbt(peersDepositPsbt.toProto(true))
                .build();
        MusigdStreams.firstMessage(() -> blockingStub.publishDepositTx(publishDepositTxRequest));
    }

    @Override
    protected void commit() {
    }

    @Override
    protected void sendMessage() {
        // We send the deposit transaction even the maker could find it on the blockchain.
        ByteArray depositTx = new ByteArray(myDepositPsbt.getDepositPsbt());
        // Now we published the deposit transaction we send our payment account data.
        // We require that both peers exchange the account data to allow verification
        // that the buyer used the account defined in the contract to avoid fraud.
        send(new SendAccountPayloadAndDepositTxMessage(StringUtils.createUid(),
                trade.getId(),
                trade.getProtocolVersion(),
                trade.getMyself().getNetworkId(),
                trade.getPeer().getNetworkId(),
                depositTx,
                accountPayload));
    }

    @Override
    protected void sendLogMessage() {
        sendLogMessage("Taker published deposit tx.\n" +
                "Taker sends deposit tx and account payload to maker");
    }
}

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

package bisq.trade.mu_sig.messages.network.handler.maker;

import bisq.common.proto.UnresolvableProtobufException;
import bisq.common.util.StringUtils;
import bisq.trade.ServiceProvider;
import bisq.trade.mu_sig.MuSigTrade;
import bisq.trade.mu_sig.MuSigTradeParty;
import bisq.trade.mu_sig.handler.MuSigDaemonStep;
import bisq.trade.mu_sig.handler.MuSigTradeMessageHandlerAsMessageSender;
import bisq.trade.mu_sig.messages.grpc.DepositPsbt;
import bisq.trade.mu_sig.messages.grpc.NonceSharesMessage;
import bisq.trade.mu_sig.messages.grpc.PartialSignaturesMessage;
import bisq.trade.mu_sig.messages.network.SetupTradeMessage_C;
import bisq.trade.mu_sig.messages.network.SetupTradeMessage_D;
import bisq.trade.mu_sig.messages.network.handler.PartialSignaturesRequestUtil;
import bisq.trade.mu_sig.messages.network.mu_sig_data.NonceShares;
import bisq.trade.mu_sig.messages.network.mu_sig_data.PartialSignatures;
import bisq.trade.mu_sig.protocol.MuSigProtocol;
import bisq.trade.mu_sig.protocol.MuSigProtocolException;
import bisq.trade.protobuf.DepositTxSignatureRequest;
import bisq.trade.protobuf.PartialSignaturesRequest;
import lombok.extern.slf4j.Slf4j;

import java.util.Optional;

import static com.google.common.base.Preconditions.checkArgument;

@Slf4j
public abstract class BaseSetupTradeMessage_C_Handler extends MuSigTradeMessageHandlerAsMessageSender<MuSigTrade, SetupTradeMessage_C>
        implements MuSigDaemonStep<SetupTradeMessage_C> {
    protected NonceShares peersNonceShares;
    protected PartialSignaturesMessage myPartialSignaturesMessage;
    protected PartialSignatures peersPartialSignatures;
    protected DepositPsbt myDepositPsbt;

    public BaseSetupTradeMessage_C_Handler(ServiceProvider serviceProvider, MuSigTrade model) {
        super(serviceProvider, model);
    }

    @Override
    protected void verify(SetupTradeMessage_C message) {
        MuSigProtocol.verifyPinnedVersion(trade, message.getProtocolVersion());
        // The daemon may have signed for the message C which the marker write holds, and it refuses another one
        if (trade.isCommitted() && !trade.getEventQueue().contains(message)) {
            checkArgument(trade.getEventQueue().stream().noneMatch(SetupTradeMessage_C.class::isInstance),
                    "The trade signs for an earlier message C");
        }
    }

    @Override
    protected void process(SetupTradeMessage_C message) {
        // Before GetPartialSignatures, so that a hold sends nothing; the marker step checks again
        tradeService.verifyWalletSyncedForSetup(trade);
        tradeService.verifyDepositNotReclaimed(trade, stepGuard());
        try {
            peersNonceShares = message.getNonceShares();
            peersPartialSignatures = message.getPartialSignatures();
            long redirectionAmountMsat = trade.getMyself().getMyNonceSharesMessage()
                    .orElseThrow().getRedirectionAmountMsat();

            NonceSharesMessage peersNonceSharesMessage = NonceSharesMessage.from(peersNonceShares);

            long preparedTxFeeRate = trade.getFeeRates().preparedTxFeeRate();
            PartialSignaturesRequest partialSignaturesRequest = PartialSignaturesRequest.newBuilder()
                    .setTradeId(trade.getId())
                    .setPeersNonceShares(peersNonceSharesMessage.toProto(true))
                    .addAllRedirectionReceivers(PartialSignaturesRequestUtil.getBurningMenDPTReceivers(trade,
                            redirectionAmountMsat, preparedTxFeeRate))
                    .build();
            PartialSignaturesMessage answer = PartialSignaturesMessage.fromProto(
                    blockingStub.getPartialSignatures(partialSignaturesRequest));
            // The first answer is kept, as message D was made from it; a repeated one only has to agree with it
            // (step-failures.md rule 24a). Not a check of verify, whose refusal drops message C
            Optional<PartialSignaturesMessage> keptAnswer = trade.getMyself().getMyPartialSignaturesMessage();
            keptAnswer.ifPresent(first -> first.verifyRepeatedSetupAnswer(answer, trade.isBuyer()));
            myPartialSignaturesMessage = keptAnswer.orElse(answer);

            PartialSignaturesMessage peersPartialSignaturesMessage = PartialSignaturesMessage.from(peersPartialSignatures);
            DepositTxSignatureRequest depositTxSignatureRequest = DepositTxSignatureRequest.newBuilder()
                    .setTradeId(trade.getId())
                    .setPeersPartialSignatures(peersPartialSignaturesMessage.toProto(true))
                    .build();

            // The write-ahead marker is on disk before the daemon can sign (bisq-musig ADR-0009 R1, INV-0009-31), with
            // message C and the own answer (step-failures.md rule 24a). A retry of this step sends GetPartialSignatures
            // again, which musigd answers from the stored response, or from the restored trade once the daemon
            // restarted. A repeated SignDepositTx does not need that call; it stays as the check that the daemon which
            // signs has the signatures of the kept answer.
            tradeService.persistDepositSigningMarker(trade, stepGuard(), this::writeAhead);
            myDepositPsbt = DepositPsbt.fromProto(blockingStub.signDepositTx(depositTxSignatureRequest));
        } catch (UnresolvableProtobufException e) {
            throw new MuSigProtocolException(e);
        }
    }

    // Under the monitor, in the action which sets the marker. A write of the store which another trade starts meanwhile
    // can hold a part of it, also the marker without message C, as it copies the queue before it reads the marker. The
    // completed write of the marker step comes after it and before SignDepositTx
    private void writeAhead() {
        trade.getMyself().setMyPartialSignaturesMessage(myPartialSignaturesMessage);
        stepGuard().queueStepEvent();
    }

    @Override
    protected void commit() {
        MuSigTradeParty mySelf = trade.getMyself();
        MuSigTradeParty peer = trade.getPeer();

        mySelf.setMyPartialSignaturesMessage(myPartialSignaturesMessage);
        trade.setDepositTxIdOfContractualTxIds(myPartialSignaturesMessage.getContractualTxIds());
        mySelf.setMyDepositPsbt(myDepositPsbt);

        peer.setPeersNonceShares(peersNonceShares);
        peer.setPeersPartialSignatures(peersPartialSignatures);
    }

    @Override
    protected void sendMessage() {
        send(new SetupTradeMessage_D(StringUtils.createUid(),
                trade.getId(),
                trade.getProtocolVersion(),
                trade.getMyIdentity().getNetworkId(),
                trade.getPeer().getNetworkId(),
                getPartialSignatures(),
                myDepositPsbt.getDepositPsbt()));
    }

    protected abstract PartialSignatures getPartialSignatures();

    @Override
    protected void sendLogMessage() {
        String role = trade.isBuyer() ? "Maker (as buyer)" : "Maker (as seller)";
        sendLogMessage(role + " received peers nonceShares and partialSignatures.\n" +
                role + " created his partialSignatures and depositPsbt.\n" +
                role + " sent his partialSignatures and depositPsbt to buyer.");
    }
}

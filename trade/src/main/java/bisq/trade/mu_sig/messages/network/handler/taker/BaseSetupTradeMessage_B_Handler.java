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

import bisq.common.mu_sig.MusigdReason;
import bisq.common.proto.UnresolvableProtobufException;
import bisq.common.util.StringUtils;
import bisq.contract.ContractService;
import bisq.contract.ContractSignatureData;
import bisq.contract.mu_sig.MuSigContract;
import bisq.trade.ServiceProvider;
import bisq.trade.mu_sig.MuSigDepositParams;
import bisq.trade.mu_sig.MuSigFeeRateAgreement;
import bisq.trade.mu_sig.MuSigFeeRateNegotiation.Ranges;
import bisq.trade.mu_sig.MuSigFeeRateNegotiation.Rates;
import bisq.trade.mu_sig.MuSigTrade;
import bisq.trade.mu_sig.MuSigTradeParty;
import bisq.trade.mu_sig.handler.MuSigDaemonStep;
import bisq.trade.mu_sig.handler.MuSigTradeMessageHandlerAsMessageSender;
import bisq.trade.mu_sig.messages.grpc.NonceSharesMessage;
import bisq.trade.mu_sig.messages.grpc.PartialSignaturesMessage;
import bisq.trade.mu_sig.messages.grpc.PubKeySharesResponse;
import bisq.trade.mu_sig.messages.network.SetupTradeMessage_B;
import bisq.trade.mu_sig.messages.network.SetupTradeMessage_C;
import bisq.trade.mu_sig.messages.network.handler.MuSigContractVerifier;
import bisq.trade.mu_sig.messages.network.handler.NonceSharesRequestUtil;
import bisq.trade.mu_sig.messages.network.handler.PartialSignaturesRequestUtil;
import bisq.trade.mu_sig.messages.network.mu_sig_data.NonceShares;
import bisq.trade.mu_sig.messages.network.mu_sig_data.PartialSignatures;
import bisq.trade.mu_sig.messages.network.mu_sig_data.PubKeyShares;
import bisq.trade.mu_sig.protocol.MuSigProtocol;
import bisq.trade.mu_sig.protocol.MuSigProtocolException;
import bisq.trade.protobuf.NonceSharesRequest;
import bisq.trade.protobuf.PartialSignaturesRequest;
import lombok.extern.slf4j.Slf4j;

import java.util.Set;

import static com.google.common.base.Preconditions.checkArgument;

@Slf4j
public abstract class BaseSetupTradeMessage_B_Handler extends MuSigTradeMessageHandlerAsMessageSender<MuSigTrade, SetupTradeMessage_B>
        implements MuSigDaemonStep<SetupTradeMessage_B> {
    protected ContractSignatureData peersContractSignatureData;
    protected NonceSharesMessage myNonceSharesMessage;
    protected PubKeyShares peersPubKeyShares;
    protected PartialSignaturesMessage myPartialSignaturesMessage;
    protected NonceShares peersNonceShares;
    protected Rates agreedFeeRates;

    public BaseSetupTradeMessage_B_Handler(ServiceProvider serviceProvider, MuSigTrade model) {
        super(serviceProvider, model);
    }

    @Override
    protected void verify(SetupTradeMessage_B message) {
        MuSigProtocol.verifyPinnedVersion(trade, message.getProtocolVersion());
        MuSigContract peersContract = message.getContract();
        ContractSignatureData peersContractSignatureData = message.getContractSignatureData();
        MuSigContract myContract = trade.getContract();
        ContractSignatureData myContractSignatureData = trade.getMyself().getContractSignatureData().get();
        checkArgument(myContractSignatureData != null,
                "myContractSignatureData must not be null before handling SetupTradeMessage_B");
        ContractService contractService = serviceProvider.getContractService();
        MuSigContractVerifier.verifyPeer(contractService,
                myContract,
                myContractSignatureData,
                peersContract,
                peersContractSignatureData,
                myContract.getMaker().getNetworkId().getPubKey().getPublicKey());

        // The ranges which the taker's daemon gave for message A. A trade which sent message A before the agreement
        // has none and cannot agree
        PubKeySharesResponse myPubKeySharesResponse = trade.getMyself().getMyPubKeySharesResponse()
                .orElseThrow(() -> new IllegalStateException("The taker holds no InitTrade answer before message B"));
        Ranges myFeeRateRanges = MuSigFeeRateAgreement.toRanges(myPubKeySharesResponse.getDepositTxFeeRateRange(),
                myPubKeySharesResponse.getPreparedTxFeeRateRange());
        agreedFeeRates = MuSigFeeRateAgreement.toRatesInRanges(myFeeRateRanges,
                message.getDepositTxFeeRate(),
                message.getPreparedTxFeeRate());
        MuSigFeeRateAgreement.checkFeesFit(MuSigDepositParams.fromContract(myContract),
                agreedFeeRates.preparedTxFeeRate());
    }

    @Override
    protected void process(SetupTradeMessage_B message) {
        // GetNonceShares selects the inputs of the own half deposit (BI-24)
        tradeService.verifyWalletSyncedForSetup(trade);
        try {
            peersNonceShares = message.getNonceShares();
            peersPubKeyShares = message.getPubKeyShares();
            MuSigContract peersContract = message.getContract(); //todo needed?
            peersContractSignatureData = message.getContractSignatureData();

            NonceSharesRequest nonceSharesRequest = NonceSharesRequestUtil.createNonceSharesRequest(trade,
                    peersPubKeyShares,
                    agreedFeeRates);
            myNonceSharesMessage = NonceSharesMessage.fromProto(MuSigFeeRateAgreement.refusingDisagreement(
                    "GetNonceShares",
                    Set.of(MusigdReason.FEE_RATE_MISMATCH),
                    () -> blockingStub.getNonceShares(nonceSharesRequest)));
            long redirectionAmountMsat = myNonceSharesMessage.getRedirectionAmountMsat();

            NonceSharesMessage peersNonceSharesMessage = NonceSharesMessage.from(peersNonceShares);
            PartialSignaturesRequest partialSignaturesRequest = PartialSignaturesRequest.newBuilder()
                    .setTradeId(trade.getId())
                    .setPeersNonceShares(peersNonceSharesMessage.toProto(true))
                    .addAllRedirectionReceivers(PartialSignaturesRequestUtil.getBurningMenDPTReceivers(trade,
                            redirectionAmountMsat, agreedFeeRates.preparedTxFeeRate()))
                    .build();
            myPartialSignaturesMessage = PartialSignaturesMessage.fromProto(blockingStub.getPartialSignatures(partialSignaturesRequest));
        } catch (UnresolvableProtobufException e) {
            throw new MuSigProtocolException(e);
        }
    }

    @Override
    protected void commit() {
        MuSigTradeParty mySelf = trade.getMyself();
        MuSigTradeParty peer = trade.getPeer();

        mySelf.setMyNonceSharesMessage(myNonceSharesMessage);
        mySelf.setMyPartialSignaturesMessage(myPartialSignaturesMessage);
        trade.setDepositTxIdOfContractualTxIds(myPartialSignaturesMessage.getContractualTxIds());
        trade.setAgreedFeeRates(agreedFeeRates);

        peer.getContractSignatureData().set(peersContractSignatureData);
        peer.setPeersPubKeyShares(peersPubKeyShares);
        peer.setPeersNonceShares(peersNonceShares);
    }

    @Override
    protected void sendMessage() {
        NonceShares nonceShares = NonceShares.from(myNonceSharesMessage);
        send(new SetupTradeMessage_C(StringUtils.createUid(),
                trade.getId(),
                trade.getProtocolVersion(),
                trade.getMyself().getNetworkId(),
                trade.getPeer().getNetworkId(),
                nonceShares,
                getPartialSignatures()));
    }

    protected abstract PartialSignatures getPartialSignatures();

    @Override
    protected void sendLogMessage() {
        String role = trade.isBuyer() ? "Taker (as buyer)" : "Taker (as seller)";
        String peerRole = trade.isBuyer() ? "seller" : "buyer";
        sendLogMessage(role + " received peers pubKeyShares and nonceShares.\n" +
                role + " created his nonceShares and partialSignatures.\n" +
                role + " sent his nonceShares and his partialSignatures to " + peerRole + ".");
    }
}

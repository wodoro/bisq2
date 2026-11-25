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

import bisq.chat.mu_sig.open_trades.MuSigOpenTradeChannelService;
import bisq.common.mu_sig.MusigdReason;
import bisq.common.proto.UnresolvableProtobufException;
import bisq.common.util.StringUtils;
import bisq.contract.ContractService;
import bisq.contract.ContractSignatureData;
import bisq.contract.mu_sig.MuSigContract;
import bisq.trade.ServiceProvider;
import bisq.trade.exceptions.TradeProtocolException;
import bisq.trade.exceptions.TradeProtocolFailure;
import bisq.trade.mu_sig.MuSigDepositParams;
import bisq.trade.mu_sig.MuSigFeeRateAgreement;
import bisq.trade.mu_sig.MuSigFeeRateNegotiation.Ranges;
import bisq.trade.mu_sig.MuSigFeeRateNegotiation.Rates;
import bisq.trade.mu_sig.MuSigTrade;
import bisq.trade.mu_sig.MuSigTradeParty;
import bisq.trade.mu_sig.handler.MuSigDaemonStep;
import bisq.trade.mu_sig.handler.MuSigTradeMessageHandlerAsMessageSender;
import bisq.trade.mu_sig.messages.grpc.NonceSharesMessage;
import bisq.trade.mu_sig.messages.grpc.PubKeySharesResponse;
import bisq.trade.mu_sig.messages.network.SetupTradeMessage_A;
import bisq.trade.mu_sig.messages.network.SetupTradeMessage_B;
import bisq.trade.mu_sig.messages.network.handler.MuSigContractVerifier;
import bisq.trade.mu_sig.messages.network.handler.NonceSharesRequestUtil;
import bisq.trade.mu_sig.messages.network.mu_sig_data.NonceShares;
import bisq.trade.mu_sig.messages.network.mu_sig_data.PubKeyShares;
import bisq.trade.mu_sig.protocol.MuSigProtocol;
import bisq.trade.mu_sig.protocol.MuSigProtocolException;
import bisq.trade.protobuf.NonceSharesRequest;
import bisq.trade.protobuf.PubKeySharesRequest;
import bisq.trade.protobuf.Role;
import bisq.user.identity.UserIdentity;
import bisq.user.profile.UserProfile;
import lombok.extern.slf4j.Slf4j;

import java.security.GeneralSecurityException;
import java.util.Optional;
import java.util.Set;

@Slf4j
public final class SetupTradeMessage_A_Handler extends MuSigTradeMessageHandlerAsMessageSender<MuSigTrade, SetupTradeMessage_A>
        implements MuSigDaemonStep<SetupTradeMessage_A> {
    private PubKeySharesResponse myPubKeySharesResponse;
    private PubKeyShares peersPubKeyShares;
    private NonceSharesMessage myNonceSharesMessage;
    private ContractSignatureData peersContractSignatureData;
    private ContractSignatureData myContractSignatureData;
    private UserIdentity myUserIdentity;
    private UserProfile peersUserProfile;
    private Ranges takersFeeRateRanges;
    private Rates agreedFeeRates;

    public SetupTradeMessage_A_Handler(ServiceProvider serviceProvider, MuSigTrade model) {
        super(serviceProvider, model);
    }

    @Override
    protected void verify(SetupTradeMessage_A message) {
        MuSigProtocol.verifyPinnedVersion(trade, message.getProtocolVersion());
        if (serviceProvider.getUserService().getUserProfileService().isChatUserIgnored(message.getSender().getId())) {
            log.warn("We reject the take offer request because we have ignored the taker's user profile. " +
                    "We do not disclose that to the taker but send a generic rejection reason. tradeId={}", trade.getId());
            throw new TradeProtocolException("The maker has rejected the take offer request because the offer is not available anymore.",
                    TradeProtocolFailure.OFFER_NOT_AVAILABLE);
        }

        // Before any daemon call: a taker without the agreement, or with a malformed range, gets no keys
        takersFeeRateRanges = MuSigFeeRateAgreement.toRanges(message.getDepositTxFeeRateRange(),
                message.getPreparedTxFeeRateRange());

        MuSigContract peersContract = message.getContract();
        peersContractSignatureData = message.getContractSignatureData();
        ContractService contractService = serviceProvider.getContractService();
        MuSigContract myContract = trade.getContract();
        try {
            myContractSignatureData = contractService.signContract(myContract,
                    trade.getMyIdentity().getKeyBundle().getKeyPair());
        } catch (GeneralSecurityException e) {
            log.error("Signing contract failed", e);
            throw new MuSigProtocolException(e);
        }
        MuSigContractVerifier.verifyPeer(contractService,
                myContract,
                myContractSignatureData,
                peersContract,
                peersContractSignatureData,
                myContract.getTaker().getNetworkId().getPubKey().getPublicKey());
    }

    @Override
    protected void process(SetupTradeMessage_A message) {
        // GetNonceShares selects the inputs of the own half deposit (BI-24)
        tradeService.verifyWalletSyncedForSetup(trade);
        try {
            peersPubKeyShares = message.getPubKeyShares();

            myUserIdentity = serviceProvider.getUserService().getUserIdentityService().findUserIdentity(trade.getMyIdentity().getId())
                    .orElseThrow();
            peersUserProfile = serviceProvider.getUserService().getUserProfileService().findUserProfile(message.getSender().getId())
                    .orElseThrow();

            // Checked first, so that refused deposits, or fees which no rate of the taker's range can fit, fail before
            // musigd creates keys for the trade. The fees at the agreed rate are checked after InitTrade, before any
            // nonce
            MuSigDepositParams depositParams = MuSigDepositParams.fromContract(trade.getContract());
            MuSigFeeRateAgreement.checkFeesFitSomeRate(depositParams, takersFeeRateRanges);

            Role role = trade.isBuyer() ? Role.BUYER_AS_MAKER : Role.SELLER_AS_MAKER;
            PubKeySharesRequest pubKeySharesRequest = PubKeySharesRequest.newBuilder()
                    .setTradeId(trade.getId())
                    .setMyRole(role)
                    .setFeeRateNegotiation(MuSigFeeRateAgreement.toMakersNegotiation(takersFeeRateRanges))
                    .build();
            myPubKeySharesResponse = PubKeySharesResponse.fromProto(MuSigFeeRateAgreement.refusingDisagreement(
                    "InitTrade",
                    Set.of(MusigdReason.FEE_RATE_MISMATCH, MusigdReason.INVALID_PEER_DATA),
                    () -> blockingStub.initTrade(pubKeySharesRequest)));
            // The daemon's answer is checked as well, so that message B never carries a rate outside the ranges
            agreedFeeRates = MuSigFeeRateAgreement.toRatesInRanges(takersFeeRateRanges,
                    myPubKeySharesResponse.getDepositTxFeeRate(),
                    myPubKeySharesResponse.getPreparedTxFeeRate());
            MuSigFeeRateAgreement.checkFeesFit(depositParams, agreedFeeRates.preparedTxFeeRate());

            NonceSharesRequest nonceSharesRequest = NonceSharesRequestUtil.createNonceSharesRequest(trade,
                    peersPubKeyShares,
                    agreedFeeRates);
            myNonceSharesMessage = NonceSharesMessage.fromProto(MuSigFeeRateAgreement.refusingDisagreement(
                    "GetNonceShares",
                    Set.of(MusigdReason.FEE_RATE_MISMATCH),
                    () -> blockingStub.getNonceShares(nonceSharesRequest)));
        } catch (UnresolvableProtobufException e) {
            throw new MuSigProtocolException(e);
        }
    }

    @Override
    protected void commit() {
        MuSigTradeParty mySelf = trade.getMyself();
        MuSigTradeParty peer = trade.getPeer();

        peer.getContractSignatureData().set(peersContractSignatureData);
        mySelf.getContractSignatureData().set(myContractSignatureData);

        peer.setPeersPubKeyShares(peersPubKeyShares);
        mySelf.setMyPubKeySharesResponse(myPubKeySharesResponse);
        mySelf.setMyNonceSharesMessage(myNonceSharesMessage);
        trade.setAgreedFeeRates(agreedFeeRates);

        MuSigOpenTradeChannelService openTradeChannelService = serviceProvider.getChatService().getMuSigOpenTradeChannelService();
        openTradeChannelService.traderFindOrCreatesChannel(trade.getId(),
                myUserIdentity,
                peersUserProfile,
                trade.getContract().getMediator(),
                trade.getContract().getArbitrator());

        // Best-effort and last, so this auxiliary action cannot turn an accepted trade into a failed one.
        try {
            serviceProvider.getMuSigTradeService().maybeAddPeerToContactList(
                    trade.getPeer().getNetworkId().getId(),
                    trade.getMyIdentity().getId());
        } catch (RuntimeException e) {
            log.warn("Adding the peer to the contact list failed for tradeId={}. The trade is unaffected.",
                    StringUtils.sanitizeForLog(trade.getId()), e);
        }
    }

    @Override
    protected void sendMessage() {
        PubKeyShares pubKeyShares = PubKeyShares.from(myPubKeySharesResponse);
        NonceShares nonceShares = NonceShares.from(myNonceSharesMessage);

        send(new SetupTradeMessage_B(StringUtils.createUid(),
                trade.getId(),
                trade.getProtocolVersion(),
                trade.getMyIdentity().getNetworkId(),
                trade.getPeer().getNetworkId(),
                trade.getContract(),
                myContractSignatureData,
                pubKeyShares,
                nonceShares,
                Optional.of(agreedFeeRates.depositTxFeeRate()),
                Optional.of(agreedFeeRates.preparedTxFeeRate())));
    }

    @Override
    protected void sendLogMessage() {
        String role = trade.isBuyer() ? "Maker (as buyer)" : "Maker (as seller)";
        sendLogMessage(role + " received peers pubKeyShares.\n" +
                role + " created his pubKeyShares and nonceShares.\n" +
                role + " sent his pubKeyShares and his nonceShares to taker.");
    }
}

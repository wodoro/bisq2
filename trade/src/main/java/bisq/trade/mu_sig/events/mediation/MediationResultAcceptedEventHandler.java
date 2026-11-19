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

package bisq.trade.mu_sig.events.mediation;

import bisq.chat.mu_sig.open_trades.MuSigOpenTradeChannelService;
import bisq.common.proto.UnresolvableProtobufException;
import bisq.common.util.StringUtils;
import bisq.i18n.Res;
import bisq.support.mediation.mu_sig.MuSigMediationResult;
import bisq.support.mediation.mu_sig.MuSigMediationResultService;
import bisq.trade.ServiceProvider;
import bisq.trade.mu_sig.MuSigCustomPayoutPartyData;
import bisq.trade.mu_sig.MuSigCustomPayoutValidation;
import bisq.trade.mu_sig.MuSigFeeRateProvider;
import bisq.trade.mu_sig.MuSigTrade;
import bisq.trade.mu_sig.PeerCustomPayoutPsbt;
import bisq.trade.mu_sig.handler.MuSigDaemonCallUnderMonitor;
import bisq.trade.mu_sig.handler.MuSigTradeEventHandlerAsMessageSender;
import bisq.trade.mu_sig.messages.grpc.CustomPayoutPsbt;
import bisq.trade.mu_sig.messages.grpc.CustomPayoutPsbtRequest;
import bisq.trade.mu_sig.messages.network.MuSigCustomPayoutPsbtMessage;
import bisq.trade.mu_sig.protocol.MuSigProtocolException;
import lombok.extern.slf4j.Slf4j;

import static com.google.common.base.Preconditions.checkState;

// TODO(WP-14): SignCustomPayoutTx still runs under the monitor of the trade (BI-22 residual, step-failures.md); split
//  this handler into a MuSigDaemonStep
@Slf4j
public final class MediationResultAcceptedEventHandler
        extends MuSigTradeEventHandlerAsMessageSender<MuSigTrade, MediationResultAcceptedEvent>
        implements MuSigDaemonCallUnderMonitor {
    private CustomPayoutPsbt customPayoutPsbt;

    public MediationResultAcceptedEventHandler(ServiceProvider serviceProvider, MuSigTrade model) {
        super(serviceProvider, model);
    }

    @Override
    protected void verifyIntegrity(MediationResultAcceptedEvent event) {
        checkState(!trade.getMyself().isMediationResultRejected(),
                "Cannot sign custom payout after rejecting the mediation result");
        checkState(trade.getMyself().getCustomPayoutData().isEmpty(),
                "Cannot sign custom payout when local custom-payout data already exists");
        MuSigCustomPayoutValidation.checkBeforeSigning(trade.getContract(),
                trade.getTradeDispute().getMuSigMediationResult().orElseThrow(
                        () -> new IllegalStateException("Cannot sign custom payout without a mediation result")));
    }

    @Override
    protected void process(MediationResultAcceptedEvent event) {
        try {
            MuSigMediationResult mediationResult = trade.getTradeDispute()
                    .getMuSigMediationResult()
                    .orElseThrow();
            long sellersPayoutAmountExcludingFee = mediationResult.getProposedSellerPayoutAmount().orElseThrow();
            CustomPayoutPsbtRequest request = new CustomPayoutPsbtRequest(
                    trade.getId(),
                    sellersPayoutAmountExcludingFee,
                    MuSigFeeRateProvider.getPreparedTxFeeRate());
            customPayoutPsbt = CustomPayoutPsbt.fromProto(
                    blockingStub.signCustomPayoutTx(request.toProto(false)));
            MuSigCustomPayoutValidation.checkSigningResponse(customPayoutPsbt, trade.getContract(), mediationResult);
        } catch (UnresolvableProtobufException e) {
            throw new MuSigProtocolException(e);
        }
    }

    @Override
    protected void commit() {
        trade.getMyself().setMyCustomPayoutPsbt(customPayoutPsbt);
    }

    @Override
    protected void sendMessage() {
        MuSigMediationResult mediationResult = trade.getTradeDispute()
                .getMuSigMediationResult()
                .orElseThrow();
        trade.getPeer().getCustomPayoutData()
                .flatMap(MuSigCustomPayoutPartyData::getPeersCustomPayoutPsbt)
                .map(PeerCustomPayoutPsbt::getTxId)
                .filter(peerTxId -> !peerTxId.equals(customPayoutPsbt.getTxId()))
                .ifPresent(peerTxId -> log.warn(
                        "Sending custom payout PSBT for trade {} despite mismatching peer transaction ID {}.",
                        trade.getId(), peerTxId));
        send(new MuSigCustomPayoutPsbtMessage(
                StringUtils.createUid(),
                trade.getId(),
                trade.getProtocolVersion(),
                trade.getMyself().getNetworkId(),
                trade.getPeer().getNetworkId(),
                MuSigMediationResultService.getMediationResultHash(mediationResult),
                customPayoutPsbt.getTxId(),
                customPayoutPsbt.getPsbt()));
    }

    @Override
    protected void sendLogMessage() {
        MuSigOpenTradeChannelService openTradeChannelService =
                serviceProvider.getChatService().getMuSigOpenTradeChannelService();
        openTradeChannelService.findChannelByTradeId(trade.getId())
                .ifPresent(channel -> {
                    String encoded = Res.encode("muSig.mediation.result.accepted.tradeLogMessage",
                            channel.getMyUserIdentity().getUserName());
                    openTradeChannelService.sendTradeLogMessage(encoded, channel);
                });
    }
}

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
import bisq.common.mu_sig.MusigdException;
import bisq.common.mu_sig.MusigdOutcome;
import bisq.common.mu_sig.MusigdReason;
import bisq.common.proto.UnresolvableProtobufException;
import bisq.common.util.StringUtils;
import bisq.contract.mu_sig.MuSigContract;
import bisq.i18n.Res;
import bisq.support.mediation.mu_sig.MuSigMediationResult;
import bisq.support.mediation.mu_sig.MuSigMediationResultService;
import bisq.trade.ServiceProvider;
import bisq.trade.mu_sig.MuSigCustomPayoutEligibility;
import bisq.trade.mu_sig.MuSigCustomPayoutPartyData;
import bisq.trade.mu_sig.MuSigCustomPayoutValidation;
import bisq.trade.mu_sig.MuSigDaemonTradeStatus;
import bisq.trade.mu_sig.MuSigTrade;
import bisq.trade.mu_sig.PeerCustomPayoutPsbt;
import bisq.trade.mu_sig.handler.MuSigDaemonStep;
import bisq.trade.mu_sig.handler.MuSigStepRefusedException;
import bisq.trade.mu_sig.handler.MuSigTradeEventHandlerAsMessageSender;
import bisq.trade.mu_sig.messages.grpc.CustomPayoutPsbt;
import bisq.trade.mu_sig.messages.grpc.CustomPayoutPsbtRequest;
import bisq.trade.mu_sig.messages.network.MuSigCustomPayoutPsbtMessage;
import bisq.trade.mu_sig.protocol.MuSigProtocolException;
import bisq.trade.protobuf.CustomPayoutPreview;
import bisq.wallet.musigd.MusigdErrors;
import io.grpc.StatusRuntimeException;
import lombok.extern.slf4j.Slf4j;

import java.util.Optional;
import java.util.Set;

import static com.google.common.base.Preconditions.checkArgument;
import static com.google.common.base.Preconditions.checkState;

/**
 * The trader signs the custom payout of the accepted mediation result (bisq-musig ADR-0006 D1 to D4, A1) in a step
 * whose daemon calls run outside of the monitor of the trade. It previews the payout first and signs only a payout
 * which passes the checks, so that a refused result does not use up the single signature. A daemon which signed already
 * answers the same request with its stored PSBT, also after a restart (D4), so the step can always run again.
 */
@Slf4j
public final class MediationResultAcceptedEventHandler
        extends MuSigTradeEventHandlerAsMessageSender<MuSigTrade, MediationResultAcceptedEvent>
        implements MuSigDaemonStep<MediationResultAcceptedEvent> {
    private static final String PREVIEW_RPC = "PreviewCustomPayoutTx";
    // The refusals of PreviewCustomPayoutTx for the split or the rate (rpc.proto): a rate outside the floor and cap or
    // a fee above the presigned budget, a dust or negative output, a fee under the node's relay floor
    private static final Set<MusigdReason> PAYOUT_VALUE_REFUSALS = Set.of(
            MusigdReason.INVALID_REQUEST,
            MusigdReason.PAYOUT_NOT_BUILDABLE,
            MusigdReason.FEE_TOO_LOW);

    // Read under the monitor in prepare, used by the daemon calls without it
    private MuSigContract contract;
    private MuSigMediationResult mediationResult;
    private CustomPayoutPsbtRequest request;
    private boolean daemonSignedAlready;
    private CustomPayoutPsbt customPayoutPsbt;

    public MediationResultAcceptedEventHandler(ServiceProvider serviceProvider, MuSigTrade model) {
        super(serviceProvider, model);
    }

    @Override
    protected void verifyIntegrity(MediationResultAcceptedEvent event) {
        checkState(trade.getTradeDispute().getMuSigMediationResult().isPresent(),
                "Cannot sign custom payout without a mediation result");
        checkState(!trade.getMyself().isMediationResultRejected(),
                "Cannot sign custom payout after rejecting the mediation result");
        checkState(trade.getMyself().getCustomPayoutData().isEmpty(),
                "Cannot sign custom payout when local custom-payout data already exists");
        contract = trade.getContract();
        mediationResult = trade.getTradeDispute().getMuSigMediationResult().orElseThrow();
        long sellersPayoutAmountExcludingFee = MuSigCustomPayoutValidation.checkBeforeSigning(contract,
                mediationResult);
        // The rules of the trade service, also for a step which runs as a retry or after a restart
        checkState(MuSigCustomPayoutEligibility.canSign(trade), "The custom payout cannot be signed now");
        // ADR-0003 D7: the prepared tx rate which both traders agreed at the setup, so both sign the same tx
        request = new CustomPayoutPsbtRequest(trade.getId(),
                sellersPayoutAmountExcludingFee,
                trade.getFeeRates().preparedTxFeeRate());
        // The daemon's status says that it signed, for example before a restart which lost the response: the request
        // only replays the stored PSBT, which a preview could refuse after a change of the relay floor
        daemonSignedAlready = Optional.ofNullable(trade.daemonTradeStatusObservable().get())
                .flatMap(MuSigDaemonTradeStatus::customPayout)
                .isPresent();
    }

    @Override
    protected void process(MediationResultAcceptedEvent event) {
        try {
            Optional<String> previewTxId = Optional.empty();
            if (!daemonSignedAlready) {
                // Nothing is signed yet, so a preview which the daemon refuses for good, or one which fails the checks,
                // is dropped like a refused event: the trade keeps its state and nothing is kept which would sign later
                // without the user. The single signature is not used up, so the user can still reject the result and
                // request arbitration (ADR-0006 A1)
                CustomPayoutPreview preview = previewCustomPayoutTx();
                MuSigStepRefusedException.wrap(() ->
                        MuSigCustomPayoutValidation.checkPreview(preview, contract, mediationResult,
                                request.getFeeRate()));
                previewTxId = Optional.of(preview.getTxId());
            }
            customPayoutPsbt = CustomPayoutPsbt.fromProto(blockingStub.signCustomPayoutTx(request.toProto(false)));
            MuSigCustomPayoutValidation.checkSigningResponse(customPayoutPsbt, contract, mediationResult,
                    request.getFeeRate());
            previewTxId.ifPresent(txId -> checkArgument(txId.equals(customPayoutPsbt.getTxId()),
                    "musigd signed another custom payout tx than it previewed"));
        } catch (UnresolvableProtobufException e) {
            throw new MuSigProtocolException(e);
        }
    }

    // Only a refusal of the payout's values is a refused step, which the trader answers with the rejection: a preview
    // which may succeed later (a daemon or chain backend which is not ready, a transport failure) keeps the step for
    // its retry, and a permanent refusal for another reason (the trade itself, such as ILLEGAL_STATE, TRADE_DEGRADED or
    // TRADE_NOT_FOUND) is a failed daemon call, which the failure policy keeps with the alert (step-failures.md)
    private CustomPayoutPreview previewCustomPayoutTx() {
        try {
            return blockingStub.previewCustomPayoutTx(request.toProto(false));
        } catch (StatusRuntimeException e) {
            // The preview stores nothing in the daemon, so a failure without a daemon outcome did not apply
            MusigdException error = MusigdErrors.toMusigdException(PREVIEW_RPC, e, false);
            if (error.getOutcome() == MusigdOutcome.NOT_APPLIED_PERMANENT
                    && PAYOUT_VALUE_REFUSALS.contains(error.getReason())) {
                throw new MuSigStepRefusedException(error);
            }
            throw error;
        }
    }

    @Override
    protected void commit() {
        trade.getMyself().setMyCustomPayoutPsbt(customPayoutPsbt);
    }

    // ADR-0006 D1: a peer PSBT of another tx means that the two traders signed different payouts. The local PSBT is
    // stored, but not sent, as it could only give the peer a second payout to choose from; the screen shows the
    // mismatch and the exit is D6
    @Override
    protected void sendMessage() {
        Optional<String> peersTxId = trade.getPeer().getCustomPayoutData()
                .flatMap(MuSigCustomPayoutPartyData::getPeersCustomPayoutPsbt)
                .map(PeerCustomPayoutPsbt::getTxId);
        if (peersTxId.filter(txId -> !txId.equals(customPayoutPsbt.getTxId())).isPresent()) {
            log.warn("We do not send our custom payout PSBT of trade {}, as the peer signed another transaction ({}).",
                    trade.getId(), peersTxId.get());
            return;
        }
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

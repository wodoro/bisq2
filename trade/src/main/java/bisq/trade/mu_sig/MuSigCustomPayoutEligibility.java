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

package bisq.trade.mu_sig;

import bisq.support.mediation.MediationPayoutDistributionType;
import bisq.support.mediation.mu_sig.MuSigMediationPayoutResolver;
import bisq.support.mediation.mu_sig.MuSigMediationResult;
import bisq.support.mediation.mu_sig.MuSigMediationResultService;
import bisq.trade.MuSigDisputeState;
import bisq.trade.mu_sig.protocol.MuSigTradeState;
import bisq.user.profile.UserProfile;
import lombok.extern.slf4j.Slf4j;

import java.security.GeneralSecurityException;
import java.util.Optional;
import java.util.Set;

/**
 * When a trader may sign and finalize the custom payout of a mediation result. Read under the monitor of the trade, by
 * the trade service before it starts a step and by the steps themselves, so that a step which runs later, as a retry
 * or after a restart, checks the same rules.
 */
@Slf4j
public final class MuSigCustomPayoutEligibility {
    public static final Set<MuSigTradeState> SIGNING_STATES = Set.of(
            MuSigTradeState.DEPOSIT_TX_CONFIRMED,
            MuSigTradeState.BUYER_INITIATED_PAYMENT,
            MuSigTradeState.SELLER_RECEIVED_INITIATED_PAYMENT_MESSAGE);

    private MuSigCustomPayoutEligibility() {
    }

    /**
     * Whether the trader may sign the custom payout of the mediation result now: the trade is in a signing state, the
     * mediation is closed with a valid signed result which pays out the contract pot, nobody rejected it and the
     * trader has not signed yet (ADR-0006 D1, D2).
     */
    public static boolean canSign(MuSigTrade trade) {
        if (!SIGNING_STATES.contains(trade.getTradeState())) {
            return false;
        }

        MuSigTradeDispute tradeDispute = trade.getTradeDispute();
        if (tradeDispute.getDisputeState() != MuSigDisputeState.MEDIATION_CLOSED) {
            return false;
        }

        Optional<MuSigMediationResult> optionalMediationResult = tradeDispute.getMuSigMediationResult();
        Optional<byte[]> optionalMediationResultSignature = tradeDispute.getMediationResultSignature();
        if (optionalMediationResult.isEmpty() || optionalMediationResultSignature.isEmpty()) {
            return false;
        }

        MuSigMediationResult mediationResult = optionalMediationResult.orElseThrow();
        if (mediationResult.getMediationPayoutDistributionType() == MediationPayoutDistributionType.NO_PAYOUT ||
                trade.getMyself().isMediationResultRejected() ||
                trade.getPeer().isMediationResultRejected() ||
                trade.getMyself().getCustomPayoutData().isPresent()) {
            return false;
        }

        Optional<UserProfile> optionalMediator = trade.getContract().getMediator();
        if (optionalMediator.isEmpty()) {
            log.warn("Cannot sign custom payout for trade {} because the mediator is missing from the contract.",
                    trade.getId());
            return false;
        }
        if (!isMediationResultValid(
                trade,
                mediationResult,
                optionalMediationResultSignature.orElseThrow(),
                optionalMediator.orElseThrow())) {
            return false;
        }

        try {
            Optional<MuSigMediationPayoutResolver.PayoutContext> optionalPayoutContext =
                    MuSigMediationPayoutResolver.createPayoutContext(trade.getContract());
            if (optionalPayoutContext.isEmpty()) {
                log.warn("Cannot sign custom payout for trade {} because the payout context is unavailable.",
                        trade.getId());
                return false;
            }
            MuSigMediationPayoutResolver.checkPayoutAmounts(
                    mediationResult.getMediationPayoutDistributionType(),
                    optionalPayoutContext.orElseThrow(),
                    mediationResult.getProposedBuyerPayoutAmount(),
                    mediationResult.getProposedSellerPayoutAmount(),
                    mediationResult.getPayoutAdjustmentPercentage());
        } catch (IllegalArgumentException e) {
            log.warn("Cannot sign custom payout for trade {} because the mediation payout is invalid.",
                    trade.getId(), e);
            return false;
        }

        return true;
    }

    /**
     * Whether musigd reports a custom payout which it signed while the trade stores no PSBT of its own, and the trade
     * could sign: the response of the signing step was lost, by a restart or by a state change during the call.
     */
    public static boolean hasUnrecordedSignature(MuSigTrade trade) {
        return Optional.ofNullable(trade.daemonTradeStatusObservable().get())
                .flatMap(MuSigDaemonTradeStatus::customPayout)
                .isPresent()
                && canSign(trade);
    }

    /**
     * Whether the trader may finalize the custom payout: both PSBTs of the same transaction are stored, nobody
     * rejected the result and the trader has no close response yet (ADR-0006 D5).
     */
    public static boolean canFinalize(MuSigTrade trade) {
        if (trade.getTradeState() != MuSigTradeState.CUSTOM_PAYOUT_SIGNED) {
            return false;
        }

        MuSigTradeDispute tradeDispute = trade.getTradeDispute();
        if (tradeDispute.getDisputeState() != MuSigDisputeState.MEDIATION_CLOSED ||
                tradeDispute.getMediationResultSignature().isEmpty()) {
            return false;
        }

        Optional<MuSigMediationResult> optionalMediationResult = tradeDispute.getMuSigMediationResult();
        if (optionalMediationResult.isEmpty() ||
                optionalMediationResult.orElseThrow().getMediationPayoutDistributionType() ==
                        MediationPayoutDistributionType.NO_PAYOUT ||
                trade.getMyself().isMediationResultRejected() ||
                trade.getPeer().isMediationResultRejected()) {
            return false;
        }

        Optional<MuSigCustomPayoutPartyData> optionalLocalData = trade.getMyself().getCustomPayoutData();
        Optional<MuSigCustomPayoutPartyData> optionalPeerData = trade.getPeer().getCustomPayoutData();
        if (optionalLocalData.isEmpty() || optionalPeerData.isEmpty()) {
            return false;
        }

        MuSigCustomPayoutPartyData localData = optionalLocalData.orElseThrow();
        MuSigCustomPayoutPartyData peerData = optionalPeerData.orElseThrow();
        if (localData.getMyCustomCloseTradeResponse().isPresent()) {
            return false;
        }

        Optional<String> optionalLocalTxId = localData.getMyCustomPayoutPsbt()
                .map(customPayoutPsbt -> customPayoutPsbt.getTxId());
        Optional<String> optionalPeerTxId = peerData.getPeersCustomPayoutPsbt()
                .map(peersCustomPayoutPsbt -> peersCustomPayoutPsbt.getTxId());
        if (optionalLocalTxId.isEmpty() || optionalPeerTxId.isEmpty()) {
            return false;
        }
        return optionalLocalTxId.orElseThrow().equals(optionalPeerTxId.orElseThrow());
    }

    private static boolean isMediationResultValid(MuSigTrade trade,
                                                  MuSigMediationResult mediationResult,
                                                  byte[] mediationResultSignature,
                                                  UserProfile mediator) {
        try {
            if (MuSigMediationResultService.verifyMediationResult(
                    mediationResult,
                    mediationResultSignature,
                    trade.getContract(),
                    mediator.getPublicKey())) {
                return true;
            }
        } catch (GeneralSecurityException | IllegalArgumentException e) {
            log.warn("Cannot sign custom payout for trade {} because mediation result verification failed.",
                    trade.getId(), e);
            return false;
        }

        log.warn("Cannot sign custom payout for trade {} because the mediation result is invalid.", trade.getId());
        return false;
    }
}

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

import bisq.common.mu_sig.MusigdOutcome;
import bisq.common.mu_sig.MusigdReason;
import bisq.support.mediation.MediationPayoutDistributionType;
import bisq.support.mediation.mu_sig.MuSigMediationPayoutResolver;
import bisq.support.mediation.mu_sig.MuSigMediationResult;
import bisq.support.mediation.mu_sig.MuSigMediationResultService;
import bisq.trade.MuSigDisputeState;
import bisq.trade.mu_sig.events.mediation.MediationResultAcceptedEvent;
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
     * trader has not signed yet (bisq-musig ADR-0006 D1, D2).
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
     * Whether musigd may hold the trader's signature of the custom payout of the current mediation result which the
     * trade has not recorded: its status reports the custom payout which the replay of this result would sign, which
     * the replay records ({@link #hasUnrecordedSignature}), or the signing step is kept with an outcome in doubt
     * (RECONCILE, or the alert of {@link #isAcceptanceAlertInDoubt}). musigd then closes the trade only with this
     * payout or on the Warning path (its state CustomPayoutSigned refuses the Swap Tx), so a rejection, which would end
     * the replay for good, waits until the signature is recorded or the doubt is resolved.
     * <p>
     * Only a payout which the replay can record counts: the result's payouts at the agreed prepared fee rate, which is
     * the rate of the replay's request. musigd refuses a replay with another request (CONFLICTING_REPLAY), so a payout
     * with other payouts or at another rate (from other trade data, for example a restored data directory; the trade
     * never replaces a stored mediation result) does not count, nor does any payout of a trade whose stored rates are
     * damaged, as every replay of it fails before its call. A replay which musigd refused as a conflicting replay does
     * not count either: it is kept with the alert and can never record the signature. For all of these the rejection
     * is the trader's way on in bisq2, as accepting again gives the same refusal. It does not finish the trade: musigd
     * in CustomPayoutSigned closes only with the signed payout or on the Warning path, and bisq2 does not post a
     * Warning Tx yet (warning-path.md), so such a trade waits for that step or for support. A doubt does not outlast
     * such a payout either: once musigd reports it, the reconciliation ends the doubt, and a failed replay of it is no
     * alert in doubt ({@link #hasUnrecordableSignature}).
     */
    public static boolean mayHoldUnrecordedSignatureOfTheResult(MuSigTrade trade) {
        if (trade.getMyself().getCustomPayoutData().isPresent()) {
            return false;
        }
        if (isAcceptanceKeptInDoubt(trade) || isAcceptanceAlertInDoubt(trade)) {
            return true;
        }
        if (isReplayRefusedAsConflicting(trade)) {
            if (isReplayableDaemonPayout(trade)) {
                // musigd refuses a replay only for a request which differs from the signed one, so the two reports
                // contradict each other. The rejection is not held back (the replay cannot record the signature)
                log.warn("musigd refused the replay of the custom payout signature of trade {} as a conflicting "
                        + "replay, but its status reports a payout of this result at the agreed rate. The rejection "
                        + "is not held back. This points to a defect of musigd.", trade.getId());
            }
            return false;
        }
        return isReplayableDaemonPayout(trade);
    }

    /**
     * Whether musigd reports a custom payout which the trade could sign but which no replay can record: another rate,
     * other payouts, payouts which fail the checks of this build, or damaged stored rates. musigd keeps one custom
     * payout signature per trade, so it holds no other one which a replay could record, and no signature of the result
     * is in doubt.
     */
    public static boolean hasUnrecordableSignature(MuSigTrade trade) {
        return hasUnrecordedSignature(trade) && !isReplayableDaemonPayout(trade);
    }

    // The daemon's payout is the one the replay of this result would sign: the result's payouts at the agreed prepared
    // rate, within the fee bound of that rate
    private static boolean isReplayableDaemonPayout(MuSigTrade trade) {
        Optional<MuSigDaemonTradeStatus.CustomPayout> customPayout = findDaemonsCustomPayout(trade);
        Optional<MuSigMediationResult> mediationResult = trade.getTradeDispute().getMuSigMediationResult();
        Optional<Long> replayFeeRate = findPreparedTxFeeRate(trade);
        return customPayout.isPresent() && mediationResult.isPresent() && replayFeeRate.isPresent() && canSign(trade)
                && customPayout.get().feeRate() == replayFeeRate.get()
                && MuSigCustomPayoutValidation.isPayoutOf(customPayout.get().buyersPayoutAmountIncludingFee(),
                customPayout.get().sellersPayoutAmountIncludingFee(), trade.getContract(), mediationResult.get(),
                replayFeeRate.get());
    }

    /**
     * Whether musigd may hold a custom payout signature of the trader: its status reports one (of any result), or the
     * signing step is kept with an outcome in doubt (also the alert of {@link #isAcceptanceAlertInDoubt}). musigd then
     * refuses the Swap Tx signature (SignSwapTx is ILLEGAL_STATE once the trader signed a custom payout), so the
     * seller's payment receipt confirmation could not complete.
     */
    public static boolean mayHoldSignature(MuSigTrade trade) {
        return findDaemonsCustomPayout(trade).isPresent() || isAcceptanceKeptInDoubt(trade)
                || isAcceptanceAlertInDoubt(trade);
    }

    private static Optional<MuSigDaemonTradeStatus.CustomPayout> findDaemonsCustomPayout(MuSigTrade trade) {
        return Optional.ofNullable(trade.daemonTradeStatusObservable().get())
                .flatMap(MuSigDaemonTradeStatus::customPayout);
    }

    /**
     * Whether the signing call may have reached musigd: the step failed with an outcome in doubt and waits for its
     * reconciliation with the daemon's status.
     */
    public static boolean isAcceptanceKeptInDoubt(MuSigTrade trade) {
        return trade.findDaemonProblem()
                .filter(problem -> problem.getStep().equals(MediationResultAcceptedEvent.class.getSimpleName()))
                .filter(problem -> problem.getDecision() == MuSigStepDecision.RECONCILE)
                .isPresent();
    }

    /**
     * Whether the signing step is kept with the alert while its signature may exist ({@link #isAlertInDoubt}). Only
     * the reconciliation of the record ends it, by clearing or rewriting the record (step-failures.md rules 11b and
     * 11c): its read is sent after the record was written and is applied only to that record, while a stored status
     * can come from a read sent before the failure.
     */
    public static boolean isAcceptanceAlertInDoubt(MuSigTrade trade) {
        return trade.findDaemonProblem().filter(MuSigCustomPayoutEligibility::isAlertInDoubt).isPresent();
    }

    /**
     * Whether the record is an alert of the signing step whose signature may exist: it replaced a step in doubt and
     * keeps that outcome, or a local failure after the call left it in doubt. A replay refused as conflicting has its
     * own rule.
     */
    public static boolean isAlertInDoubt(MuSigDaemonProblem problem) {
        return problem.getStep().equals(MediationResultAcceptedEvent.class.getSimpleName())
                && problem.getDecision() == MuSigStepDecision.ALERT
                && problem.getOutcome() == MusigdOutcome.MAYBE_APPLIED
                && problem.getReason() != MusigdReason.CONFLICTING_REPLAY;
    }

    private static boolean isReplayRefusedAsConflicting(MuSigTrade trade) {
        return trade.findDaemonProblem()
                .filter(problem -> problem.getStep().equals(MediationResultAcceptedEvent.class.getSimpleName()))
                .filter(problem -> problem.getDecision() == MuSigStepDecision.ALERT)
                .filter(problem -> problem.getReason() == MusigdReason.CONFLICTING_REPLAY)
                .isPresent();
    }

    // The rate of every signing request of the trade (MediationResultAcceptedEventHandler); empty when the stored rates
    // are damaged, which fails every signing step before its call
    private static Optional<Long> findPreparedTxFeeRate(MuSigTrade trade) {
        try {
            return Optional.of(trade.getFeeRates().preparedTxFeeRate());
        } catch (IllegalStateException e) {
            return Optional.empty();
        }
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

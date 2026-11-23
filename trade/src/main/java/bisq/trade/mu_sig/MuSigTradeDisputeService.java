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

import bisq.chat.mu_sig.open_trades.MuSigOpenTradeChannel;
import bisq.chat.mu_sig.open_trades.MuSigOpenTradeChannelService;
import bisq.common.util.StringUtils;
import bisq.contract.ContractSignatureData;
import bisq.contract.mu_sig.MuSigContract;
import bisq.network.identity.NetworkId;
import bisq.network.p2p.message.EnvelopePayloadMessage;
import bisq.support.arbitration.ArbitrationCaseState;
import bisq.support.arbitration.mu_sig.MuSigArbitrationPayoutResolver;
import bisq.support.arbitration.mu_sig.MuSigArbitrationResult;
import bisq.support.arbitration.mu_sig.MuSigArbitrationResultService;
import bisq.support.arbitration.mu_sig.MuSigArbitrationStateChangeMessage;
import bisq.support.dispute.mu_sig.MuSigContractSignatures;
import bisq.support.dispute.mu_sig.MuSigDisputeCasePaymentDetailsRequest;
import bisq.support.mediation.MediationCaseState;
import bisq.support.mediation.mu_sig.MuSigMediationResult;
import bisq.support.mediation.mu_sig.MuSigMediationResultService;
import bisq.support.mediation.mu_sig.MuSigMediationStateChangeMessage;
import bisq.trade.MuSigDisputeState;
import bisq.trade.mu_sig.arbitration.MuSigTraderArbitrationService;
import bisq.trade.mu_sig.mediation.MuSigTraderMediationService;
import bisq.user.banned.BannedUserService;
import bisq.user.profile.UserProfile;
import com.google.common.annotations.VisibleForTesting;
import lombok.extern.slf4j.Slf4j;

import java.security.GeneralSecurityException;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.function.Function;
import java.util.function.Predicate;

import static bisq.trade.MuSigDisputeState.isArbitrationState;
import static bisq.trade.MuSigDisputeState.isMediationState;
import static com.google.common.base.Preconditions.checkArgument;

@Slf4j
final class MuSigTradeDisputeService {
    private final BannedUserService bannedUserService;
    private final MuSigOpenTradeChannelService muSigOpenTradeChannelService;
    private final MuSigTraderMediationService muSigTraderMediationService;
    private final MuSigTraderArbitrationService muSigTraderArbitrationService;
    private final Function<String, Optional<MuSigTrade>> findTrade;
    private final Predicate<NetworkId> isDisputeAgent;
    private final Runnable persist;

    // Any peer can send a dispute message of any trade id, and the node keeps a message of a trade it does not know
    // yet. The buffer is bounded per trade and in trades; the oldest message or trade goes first.
    static final int MAX_PENDING_DISPUTE_MESSAGES_PER_TRADE = 20;
    static final int MAX_TRADES_WITH_PENDING_DISPUTE_MESSAGES = 100;
    // Its monitor is the innermost lock: no code runs under it which takes another lock
    private final MuSigPendingMessagesByTrade<EnvelopePayloadMessage> pendingDisputeMessages =
            new MuSigPendingMessagesByTrade<>(MAX_PENDING_DISPUTE_MESSAGES_PER_TRADE,
                    MAX_TRADES_WITH_PENDING_DISPUTE_MESSAGES);

    MuSigTradeDisputeService(BannedUserService bannedUserService,
                             MuSigOpenTradeChannelService muSigOpenTradeChannelService,
                             MuSigTraderMediationService muSigTraderMediationService,
                             MuSigTraderArbitrationService muSigTraderArbitrationService,
                             Function<String, Optional<MuSigTrade>> findTrade,
                             Predicate<NetworkId> isDisputeAgent,
                             Runnable persist) {
        this.bannedUserService = bannedUserService;
        this.muSigOpenTradeChannelService = muSigOpenTradeChannelService;
        this.muSigTraderMediationService = muSigTraderMediationService;
        this.muSigTraderArbitrationService = muSigTraderArbitrationService;
        this.findTrade = findTrade;
        this.isDisputeAgent = isDisputeAgent;
        this.persist = persist;
    }

    public void requestMediation(MuSigTrade trade) {
        checkArgument(!bannedUserService.isUserProfileBanned(trade.getMyIdentity().getNetworkId()));
        MuSigContract contract = trade.getContract();
        Optional<UserProfile> mediator = contract.getMediator();
        if (mediator.isPresent()) {
            MuSigTradeDispute tradeDispute = trade.getTradeDispute();
            MuSigDisputeState current = tradeDispute.getDisputeState();
            if (current != MuSigDisputeState.NO_DISPUTE) {
                log.warn("Cannot request mediation for trade {} because not in the right state.",
                        trade.getId());
                return;
            }

            // The mediator refuses a request without both signatures, so it is not sent and the state stays
            Optional<MuSigContractSignatures> contractSignatures = findContractSignatures(trade);
            if (contractSignatures.isEmpty()) {
                log.warn("Cannot request mediation for trade {} because it has not both valid contract signatures.",
                        trade.getId());
                return;
            }
            MuSigOpenTradeChannel channel = findChannelByTradeId(trade.getId()).orElseThrow();

            tradeDispute.setDisputeState(MuSigDisputeState.MEDIATION_REQUESTED);
            persist.run();
            muSigTraderMediationService.requestMediation(trade.getId(), trade.getMyIdentity(),
                    trade.getPeer(), mediator.get(), contract, contractSignatures, channel);
        } else {
            // DR-24: the UI offers no request without a mediator; a call without one is a bug, not a silent no-op
            log.warn("Cannot request mediation for trade {} because its contract has no mediator.", trade.getId());
        }
    }

    public void requestArbitration(MuSigTrade trade) {
        checkArgument(!bannedUserService.isUserProfileBanned(trade.getMyIdentity().getNetworkId()));
        MuSigContract contract = trade.getContract();
        Optional<UserProfile> arbitrator = contract.getArbitrator();
        if (arbitrator.isPresent()) {
            MuSigTradeDispute tradeDispute = trade.getTradeDispute();
            MuSigDisputeState current = tradeDispute.getDisputeState();
            if (current != MuSigDisputeState.MEDIATION_CLOSED) {
                log.warn("Cannot request arbitration for trade {} because not in the right state.",
                        trade.getId());
                return;
            }

            // The arbitrator refuses a request without both signatures, so it is not sent and the state stays
            Optional<MuSigContractSignatures> contractSignatures = findContractSignatures(trade);
            if (contractSignatures.isEmpty()) {
                log.warn("Cannot request arbitration for trade {} because it has not both valid contract signatures.",
                        trade.getId());
                return;
            }
            MuSigOpenTradeChannel channel = findChannelByTradeId(trade.getId()).orElseThrow();

            tradeDispute.setDisputeState(MuSigDisputeState.ARBITRATION_REQUESTED);
            persist.run();
            muSigTraderArbitrationService.requestArbitration(
                    trade.getId(), trade.getMyIdentity(), trade.getPeer(),
                    arbitrator.get(), contract,
                    tradeDispute.getMuSigMediationResult().orElseThrow(),
                    tradeDispute.getMediationResultSignature().orElseThrow(),
                    contractSignatures,
                    channel);
        } else {
            log.warn("Cannot request arbitration for trade {} because its contract has no arbitrator.", trade.getId());
        }
    }

    // The dispute agents require the contract signatures of both traders. A trade which lost them (a restart on a build
    // before they were restored), or holds a malformed one, has none to send
    static Optional<MuSigContractSignatures> findContractSignatures(MuSigTrade trade) {
        ContractSignatureData mine = trade.getMyself().getContractSignatureData().get();
        ContractSignatureData peers = trade.getPeer().getContractSignatureData().get();
        if (mine == null || peers == null) {
            return Optional.empty();
        }
        try {
            return Optional.of(trade.isMaker()
                    ? new MuSigContractSignatures(mine, peers)
                    : new MuSigContractSignatures(peers, mine));
        } catch (IllegalArgumentException e) {
            log.warn("The stored contract signatures of trade {} are malformed: {}", trade.getId(), e.getMessage());
            return Optional.empty();
        }
    }

    // Must be called while holding the trade's protocol monitor.
    public void onDisputeMessage(EnvelopePayloadMessage envelopePayloadMessage) {
        if (envelopePayloadMessage instanceof MuSigMediationStateChangeMessage message) {
            findTradeAndChannelOrQueue(message.getTradeId(), envelopePayloadMessage)
                    .flatMap(tradeAndChannel -> verifyMediationStateChangeMessage(message, tradeAndChannel, bannedUserService))
                    .ifPresent(tradeAndChannel -> processMediationStateChangeMessage(message, tradeAndChannel));
        } else if (envelopePayloadMessage instanceof MuSigDisputeCasePaymentDetailsRequest message) {
            findTradeAndChannelOrQueue(message.getTradeId(), envelopePayloadMessage)
                    .flatMap(tradeAndChannel -> verifyDisputeCasePaymentDetailsRequest(message, tradeAndChannel, bannedUserService))
                    .ifPresent(tradeAndChannel -> processDisputeCasePaymentDetailsRequest(message, tradeAndChannel));
        } else if (envelopePayloadMessage instanceof MuSigArbitrationStateChangeMessage message) {
            findTradeAndChannelOrQueue(message.getTradeId(), envelopePayloadMessage)
                    .flatMap(tradeAndChannel -> verifyArbitrationStateChangeMessage(message, tradeAndChannel, bannedUserService))
                    .ifPresent(tradeAndChannel -> processArbitrationStateChangeMessage(message, tradeAndChannel));
        }
    }

    // Must be called while holding the trade's protocol monitor.
    public void maybeProcessPendingDisputeMessages(String tradeId) {
        pendingDisputeMessages.removeTrade(tradeId).forEach(this::onDisputeMessage);
    }

    private static Optional<MuSigTradeAndChannel> verifyMediationStateChangeMessage(
            MuSigMediationStateChangeMessage message,
            MuSigTradeAndChannel tradeAndChannel,
            BannedUserService bannedUserService) {
        MuSigTrade trade = tradeAndChannel.trade();
        Optional<UserProfile> mediator = trade.getContract().getMediator();
        if (mediator.isEmpty()) {
            log.warn("Ignoring MuSigMediationStateChangeMessage for trade {} because mediator is missing in contract.",
                    message.getTradeId());
            return Optional.empty();
        }
        if (!mediator.orElseThrow().getId().equals(message.getSenderNetworkId().getId())) {
            log.warn("Ignoring MuSigMediationStateChangeMessage for trade {} with unexpected senderNetworkId {}.",
                    message.getTradeId(), message.getSenderNetworkId());
            return Optional.empty();
        }

        if (bannedUserService.isUserProfileBanned(message.getSenderNetworkId())) {
            log.warn("Ignoring MuSigMediationStateChangeMessage as sender is banned");
            return Optional.empty();
        }
        return Optional.of(tradeAndChannel);
    }

    private void processMediationStateChangeMessage(MuSigMediationStateChangeMessage message,
                                                    MuSigTradeAndChannel tradeAndChannel) {
        MuSigTrade trade = tradeAndChannel.trade();
        MuSigTradeDispute tradeDispute = trade.getTradeDispute();
        MuSigDisputeState current = tradeDispute.getDisputeState();
        if (isArbitrationState(current)) {
            return;
        }

        MediationCaseState mediationCaseState = message.getMediationCaseState();
        boolean shouldSendPeerReport = false;
        MuSigDisputeState next = current;

        if (mediationCaseState == MediationCaseState.OPEN) {
            if (current == MuSigDisputeState.NO_DISPUTE || current == MuSigDisputeState.MEDIATION_REQUESTED) {
                next = MuSigDisputeState.MEDIATION_OPEN;
                shouldSendPeerReport = current == MuSigDisputeState.NO_DISPUTE;
            } else if (current == MuSigDisputeState.MEDIATION_OPEN) {
                return;
            }
        } else if (mediationCaseState == MediationCaseState.RE_OPENED) {
            if (current == MuSigDisputeState.MEDIATION_CLOSED) {
                next = MuSigDisputeState.MEDIATION_RE_OPENED;
            } else if (current == MuSigDisputeState.MEDIATION_RE_OPENED) {
                return;
            } else {
                addPendingDisputeMessage(trade.getId(), message);
                return;
            }
        } else if (mediationCaseState == MediationCaseState.CLOSED) {
            if (current == MuSigDisputeState.MEDIATION_OPEN || current == MuSigDisputeState.MEDIATION_RE_OPENED) {
                next = MuSigDisputeState.MEDIATION_CLOSED;
                Optional<MuSigMediationResult> incomingResult = message.getMuSigMediationResult();
                Optional<byte[]> incomingResultSignature = message.getMediationResultSignature();
                if (incomingResult.isEmpty() || incomingResultSignature.isEmpty()) {
                    log.warn("Ignoring CLOSED MuSigMediationStateChangeMessage without MuSigMediationResult/Signature for trade {}.",
                            message.getTradeId());
                    return;
                }

                Optional<MuSigMediationResult> currentResult = tradeDispute.getMuSigMediationResult();
                Optional<byte[]> currentResultSignature = tradeDispute.getMediationResultSignature();
                if (!isMediationResultMessageValid(trade.getContract(), message)) {
                    return;
                }
                if (currentResult.isEmpty() && currentResultSignature.isEmpty()) {
                    tradeDispute.setMuSigMediationResult(incomingResult.orElseThrow());
                    tradeDispute.setMediationResultSignature(incomingResultSignature.orElseThrow());
                } else if (!currentResult.orElseThrow().equals(incomingResult.orElseThrow()) ||
                        !Arrays.equals(currentResultSignature.orElseThrow(), incomingResultSignature.orElseThrow())) {
                    log.warn("Ignoring changed MuSigMediationResult/Signature for trade {} because result/signature cannot be changed once set.",
                            message.getTradeId());
                }
            } else if (current == MuSigDisputeState.MEDIATION_CLOSED) {
                return;
            } else {
                addPendingDisputeMessage(trade.getId(), message);
                return;
            }
        }

        if (next != current) {
            tradeDispute.setDisputeState(next);
            persist.run();
            muSigTraderMediationService.applyMediationStateToChannel(trade.getId(), next, current, tradeAndChannel.channel());

            if (shouldSendPeerReport) {
                MuSigContract contract = trade.getContract();
                muSigTraderMediationService.sendDisputeCaseDataMessage(
                        trade.getId(), trade.getMyIdentity(), contract.getMediator().orElseThrow(), contract);
            }
            maybeProcessPendingDisputeMessages(trade.getId());
        }
    }

    private boolean isMediationResultMessageValid(MuSigContract contract,
                                                  MuSigMediationStateChangeMessage message) {
        try {
            if (message.getMediationResultSignature().isEmpty()) {
                log.warn("Ignoring MuSigMediationResult for trade {} because mediator signature is missing.",
                        message.getTradeId());
                return false;
            }
            if (!MuSigMediationResultService.verifyMediationResult(message.getMuSigMediationResult().orElseThrow(),
                    message.getMediationResultSignature().orElseThrow(),
                    contract,
                    contract.getMediator().orElseThrow().getPublicKey())) {
                log.warn("Ignoring MuSigMediationResult for trade {} because mediator signature verification failed.",
                        message.getTradeId());
                return false;
            }
            return true;
        } catch (GeneralSecurityException | IllegalArgumentException e) {
            log.warn("Ignoring MuSigMediationResult for trade {} because mediator signature verification failed.",
                    message.getTradeId(), e);
            return false;
        }
    }

    private static Optional<MuSigTradeAndChannel> verifyDisputeCasePaymentDetailsRequest(
            MuSigDisputeCasePaymentDetailsRequest message,
            MuSigTradeAndChannel tradeAndChannel,
            BannedUserService bannedUserService) {
        MuSigTrade trade = tradeAndChannel.trade();
        NetworkId sender = message.getSenderNetworkId();
        if (!isSenderMediator(sender, trade) && !isSenderArbitrator(sender, trade)) {
            log.warn("Ignoring MuSigDisputeCasePaymentDetailsRequest for trade {} with unexpected senderNetworkId {}.",
                    message.getTradeId(), message.getSenderNetworkId());
            return Optional.empty();
        }

        if (bannedUserService.isUserProfileBanned(message.getSenderNetworkId())) {
            log.warn("Ignoring MuSigDisputeCasePaymentDetailsRequest as sender is banned");
            return Optional.empty();
        }
        return Optional.of(tradeAndChannel);
    }

    private void processDisputeCasePaymentDetailsRequest(MuSigDisputeCasePaymentDetailsRequest message,
                                                         MuSigTradeAndChannel tradeAndChannel) {
        MuSigTrade trade = tradeAndChannel.trade();
        MuSigTradeDispute tradeDispute = trade.getTradeDispute();
        NetworkId sender = message.getSenderNetworkId();

        if (isSenderMediator(sender, trade)) {
            if (isArbitrationState(tradeDispute.getDisputeState())) {
                log.warn("Ignoring MuSigDisputeCasePaymentDetailsRequest for trade {} from mediator {} because trade is already in arbitration state {}.",
                        message.getTradeId(), sender, tradeDispute.getDisputeState());
                return;
            }
            if (!isMediationState(tradeDispute.getDisputeState())) {
                addPendingDisputeMessage(trade.getId(), message);
                return;
            }
        } else if (isSenderArbitrator(sender, trade)) {
            if (!isArbitrationState(tradeDispute.getDisputeState())) {
                addPendingDisputeMessage(trade.getId(), message);
                return;
            }
        } else {
            log.warn("Ignoring MuSigDisputeCasePaymentDetailsRequest for trade {} with unexpected senderNetworkId {}.",
                    message.getTradeId(), sender);
            return;
        }

        if (trade.getMyself().getAccountPayload().isEmpty() || trade.getPeer().getAccountPayload().isEmpty()) {
            log.warn("Ignoring MuSigDisputeCasePaymentDetailsRequest for trade {} because account payloads are incomplete.",
                    message.getTradeId());
            return;
        }
        muSigTraderMediationService.sendDisputeCasePaymentDetailsResponse(
                trade.getId(), trade.getMyIdentity(), message.getSenderNetworkId(),
                trade.getTaker().getAccountPayload().orElseThrow(),
                trade.getMaker().getAccountPayload().orElseThrow());
    }

    private static Optional<MuSigTradeAndChannel> verifyArbitrationStateChangeMessage(
            MuSigArbitrationStateChangeMessage message,
            MuSigTradeAndChannel tradeAndChannel,
            BannedUserService bannedUserService) {
        MuSigTrade trade = tradeAndChannel.trade();
        Optional<UserProfile> arbitrator = trade.getContract().getArbitrator();
        if (arbitrator.isEmpty()) {
            log.warn("Ignoring MuSigArbitrationStateChangeMessage for trade {} because arbitrator is missing in contract.",
                    message.getTradeId());
            return Optional.empty();
        }
        if (!arbitrator.orElseThrow().getId().equals(message.getSenderNetworkId().getId())) {
            log.warn("Ignoring MuSigArbitrationStateChangeMessage for trade {} with unexpected senderNetworkId {}.",
                    message.getTradeId(), message.getSenderNetworkId());
            return Optional.empty();
        }

        if (bannedUserService.isUserProfileBanned(message.getSenderNetworkId())) {
            log.warn("Ignoring MuSigArbitrationStateChangeMessage as sender is banned");
            return Optional.empty();
        }
        return Optional.of(tradeAndChannel);
    }

    private void processArbitrationStateChangeMessage(MuSigArbitrationStateChangeMessage message,
                                                      MuSigTradeAndChannel tradeAndChannel) {
        MuSigTrade trade = tradeAndChannel.trade();
        MuSigTradeDispute tradeDispute = trade.getTradeDispute();
        MuSigDisputeState current = tradeDispute.getDisputeState();

        ArbitrationCaseState arbitrationCaseState = message.getArbitrationCaseState();
        MuSigDisputeState next = current;

        if (arbitrationCaseState == ArbitrationCaseState.OPEN) {
            if (current == MuSigDisputeState.ARBITRATION_REQUESTED || current == MuSigDisputeState.MEDIATION_CLOSED) {
                next = MuSigDisputeState.ARBITRATION_OPEN;
            } else if (current == MuSigDisputeState.ARBITRATION_OPEN) {
                return;
            } else {
                addPendingDisputeMessage(trade.getId(), message);
                return;
            }
        } else if (arbitrationCaseState == ArbitrationCaseState.CLOSED) {
            if (current == MuSigDisputeState.ARBITRATION_OPEN) {
                next = MuSigDisputeState.ARBITRATION_CLOSED;
                Optional<MuSigArbitrationResult> incomingResult = message.getMuSigArbitrationResult();
                Optional<byte[]> incomingResultSignature = message.getArbitrationResultSignature();
                if (incomingResult.isEmpty() || incomingResultSignature.isEmpty()) {
                    log.warn("Ignoring CLOSED MuSigArbitrationStateChangeMessage without MuSigArbitrationResult/Signature for trade {}.",
                            message.getTradeId());
                    return;
                }

                Optional<MuSigArbitrationResult> currentResult = tradeDispute.getMuSigArbitrationResult();
                Optional<byte[]> currentResultSignature = tradeDispute.getArbitrationResultSignature();
                if (!isArbitrationResultMessageValid(trade.getContract(), message)) {
                    return;
                }
                if (currentResult.isEmpty() && currentResultSignature.isEmpty()) {
                    tradeDispute.setMuSigArbitrationResult(incomingResult.orElseThrow());
                    tradeDispute.setArbitrationResultSignature(incomingResultSignature.orElseThrow());
                } else if (!currentResult.orElseThrow().equals(incomingResult.orElseThrow()) ||
                        !Arrays.equals(currentResultSignature.orElseThrow(), incomingResultSignature.orElseThrow())) {
                    log.warn("Ignoring changed MuSigArbitrationResult/Signature for trade {} because result/signature cannot be changed once set.",
                            message.getTradeId());
                }
            } else if (current == MuSigDisputeState.ARBITRATION_CLOSED) {
                return;
            } else {
                addPendingDisputeMessage(trade.getId(), message);
                return;
            }
        }

        if (next != current) {
            tradeDispute.setDisputeState(next);
            persist.run();
            muSigTraderArbitrationService.applyArbitrationStateToChannel(trade.getId(), next, current, tradeAndChannel.channel());
            maybeProcessPendingDisputeMessages(trade.getId());
        }
    }

    static boolean isArbitrationResultMessageValid(MuSigContract contract,
                                                   MuSigArbitrationStateChangeMessage message) {
        try {
            if (message.getArbitrationResultSignature().isEmpty()) {
                log.warn("Ignoring MuSigArbitrationResult for trade {} because arbitrator signature is missing.",
                        message.getTradeId());
                return false;
            }
            if (!MuSigArbitrationResultService.verifyArbitrationResult(message.getMuSigArbitrationResult().orElseThrow(),
                    message.getArbitrationResultSignature().orElseThrow(),
                    contract,
                    contract.getArbitrator().orElseThrow().getPublicKey())) {
                log.warn("Ignoring MuSigArbitrationResult for trade {} because arbitrator signature verification failed.",
                        message.getTradeId());
                return false;
            }
            // DR-12: the arbitrator's close checked the amounts; the trader does not trust that the arbitrator did
            if (!MuSigArbitrationPayoutResolver.hasValidPayouts(contract, message.getMuSigArbitrationResult().orElseThrow())) {
                log.warn("Ignoring MuSigArbitrationResult for trade {} because its payouts are invalid.",
                        message.getTradeId());
                return false;
            }
            return true;
        } catch (GeneralSecurityException | IllegalArgumentException e) {
            log.warn("Ignoring MuSigArbitrationResult for trade {} because arbitrator signature verification failed.",
                    message.getTradeId(), e);
            return false;
        }
    }

    private static boolean isSenderMediator(NetworkId sender, MuSigTrade trade) {
        return trade.getContract().getMediator()
                .map(profile -> profile.getId().equals(sender.getId()))
                .orElse(false);
    }

    private static boolean isSenderArbitrator(NetworkId sender, MuSigTrade trade) {
        return trade.getContract().getArbitrator()
                .map(profile -> profile.getId().equals(sender.getId()))
                .orElse(false);
    }

    private Optional<MuSigOpenTradeChannel> findChannelByTradeId(String tradeId) {
        return muSigOpenTradeChannelService.findChannelByTradeId(tradeId);
    }

    private Optional<MuSigTradeAndChannel> findTradeAndChannelOrQueue(String tradeId,
                                                                      EnvelopePayloadMessage message) {
        Optional<MuSigTrade> trade = findTrade.apply(tradeId);
        Optional<MuSigOpenTradeChannel> channel = findChannelByTradeId(tradeId);
        if (trade.isPresent() && channel.isPresent()) {
            removePendingDisputeMessage(tradeId, message);
            return Optional.of(new MuSigTradeAndChannel(trade.get(), channel.get()));
        }
        if (trade.isPresent()) {
            keepPendingDisputeMessageOfContractAgent(trade.get(), message);
        } else {
            keepPendingDisputeMessageOfAgent(tradeId, message);
        }
        return Optional.empty();
    }

    /**
     * Keeps a dispute message whose trade the node does not have yet (rule 9 of mu-sig-dispute-agents.md). No contract
     * can check its sender yet, so only a message of an authorized mediator or arbitrator is kept: another peer cannot
     * push the message of an agent out of the bounded buffer. The network layer binds the stated sender to the key
     * which signed the message.
     */
    void keepPendingDisputeMessageOfAgent(String tradeId, EnvelopePayloadMessage message) {
        if (findSender(message).filter(isDisputeAgent).isEmpty()) {
            log.warn("We drop a {} of trade {}, which no trade takes yet, as its sender is no dispute agent.",
                    message.getClass().getSimpleName(), StringUtils.sanitizeForLog(tradeId));
            return;
        }
        addPendingDisputeMessage(tradeId, message);
    }

    // The trade exists but its channel not yet: the contract names the agents, so the role store, which can lack or
    // have banned the contract's agent meanwhile, does not decide
    private void keepPendingDisputeMessageOfContractAgent(MuSigTrade trade, EnvelopePayloadMessage message) {
        boolean ofContractAgent = findSender(message)
                .filter(sender -> isSenderMediator(sender, trade) || isSenderArbitrator(sender, trade))
                .isPresent();
        if (!ofContractAgent) {
            log.warn("We drop a {} of trade {}, which has no channel yet, as its sender is no dispute agent of the "
                    + "contract.", message.getClass().getSimpleName(), trade.getId());
            return;
        }
        addPendingDisputeMessage(trade.getId(), message);
    }

    private static Optional<NetworkId> findSender(EnvelopePayloadMessage message) {
        if (message instanceof MuSigMediationStateChangeMessage mediationStateChange) {
            return Optional.of(mediationStateChange.getSenderNetworkId());
        } else if (message instanceof MuSigDisputeCasePaymentDetailsRequest paymentDetailsRequest) {
            return Optional.of(paymentDetailsRequest.getSenderNetworkId());
        } else if (message instanceof MuSigArbitrationStateChangeMessage arbitrationStateChange) {
            return Optional.of(arbitrationStateChange.getSenderNetworkId());
        }
        return Optional.empty();
    }

    // Before protocol registration, the caller holds pendingMessagesLock; afterwards it holds
    // the trade's protocol monitor. Registration coordinates the handoff between those locks.
    void addPendingDisputeMessage(String tradeId, EnvelopePayloadMessage message) {
        pendingDisputeMessages.add(tradeId, message);
    }

    // A held message of a dispute agent, such as a payment details request before the agent's state change, shows that
    // a case of the trade still needs its data
    boolean hasPendingDisputeMessages(String tradeId) {
        return !pendingDisputeMessages.get(tradeId).isEmpty();
    }

    @VisibleForTesting
    List<EnvelopePayloadMessage> getPendingDisputeMessages(String tradeId) {
        return pendingDisputeMessages.get(tradeId);
    }

    private void removePendingDisputeMessage(String tradeId, EnvelopePayloadMessage message) {
        pendingDisputeMessages.remove(tradeId, message);
    }

    private record MuSigTradeAndChannel(MuSigTrade trade, MuSigOpenTradeChannel channel) {
    }
}

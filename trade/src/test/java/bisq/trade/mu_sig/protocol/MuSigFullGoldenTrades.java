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

package bisq.trade.mu_sig.protocol;

import bisq.account.accounts.fiat.NationalBankAccountPayload;
import bisq.common.mu_sig.MusigdOutcome;
import bisq.common.mu_sig.MusigdReason;
import bisq.common.proto.UnresolvableProtobufException;
import bisq.contract.ContractService;
import bisq.contract.TradeId;
import bisq.network.identity.NetworkId;
import bisq.security.pow.ProofOfWork;
import bisq.support.arbitration.ArbitrationPayoutDistributionType;
import bisq.support.arbitration.ArbitrationResultReason;
import bisq.support.mediation.MediationPayoutDistributionType;
import bisq.support.mediation.MediationResultReason;
import bisq.trade.MuSigDisputeState;
import bisq.trade.TradeLifecycleState;
import bisq.trade.exceptions.TradeProtocolFailure;
import bisq.trade.mu_sig.MuSigClosedTrade;
import bisq.trade.mu_sig.MuSigStepDecision;
import bisq.trade.mu_sig.MuSigTestKeys;
import bisq.trade.mu_sig.MuSigTestPsbts;
import bisq.trade.mu_sig.MuSigTrade;
import bisq.trade.mu_sig.events.mediation.CustomPayoutFinalizationEvent;
import bisq.trade.mu_sig.events.mediation.MediationResultAcceptedEvent;
import bisq.trade.mu_sig.messages.network.SetupTradeMessage_C;
import bisq.trade.mu_sig.messages.network.mu_sig_data.NonceShares;
import bisq.trade.mu_sig.messages.network.mu_sig_data.PartialSignatures;
import bisq.trade.mu_sig.protocol.MuSigPersistedForms.Role;
import bisq.user.profile.UserProfile;
import com.google.protobuf.ByteString;

import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;

/**
 * Golden stored trades whose MuSig data is set in full, with throwaway values which pass the checks of the data
 * classes. A golden trade per state holds little more than a new trade, so a field which the stored trade reads and
 * writes wrongly would show nowhere else. The schema pin shows a renumbered field; these show that every field of the
 * MuSig messages survives a read and a write of the current code. The fields of a message hold different values, so
 * that a read which exchanges two of them shows as well:
 * <ul>
 *     <li>per role a trade in {@link #FULL_STATE} with the data of a trade which signed its custom payout;</li>
 *     <li>per maker role a trade restored between the write-ahead marker and the answer of its SignDepositTx call;</li>
 *     <li>per maker role a trade restored from the completed write of that marker, which also holds message C in the
 *     queue and the own partial signatures;</li>
 *     <li>closed trades: a failed and a redirected trade, which are kept in full as dispute evidence, and a reduced
 *     one.</li>
 * </ul>
 * Their data need not be one which a real trade reaches in every detail: a closed record is never driven, so it holds
 * the data which only a closed trade or a failed one carries.
 */
public final class MuSigFullGoldenTrades {
    public static final MuSigTradeState FULL_STATE = MuSigTradeState.CUSTOM_PAYOUT_SIGNED;
    public static final MuSigTradeState MARKER_STATE = MuSigTradeState.MAKER_INITIALIZED_TRADE_AND_CREATED_NONCE_SHARES;
    public static final List<String> CLOSED_TRADES = List.of("failed", "redirected", "reduced");

    private static final long DATE = 1_700_000_200_000L;
    private static final long MARKER_DATE = 1_700_000_100_000L;
    private static final long COMPLETED_DATE = 1_700_000_300_000L;
    static final long DEPOSIT_TX_FEE_RATE = 2_500;
    static final long PREPARED_TX_FEE_RATE = 2_600;

    private MuSigFullGoldenTrades() {
    }

    public static List<Role> markerRoles() {
        return List.of(Role.MuSigBuyerAsMakerProtocol, Role.MuSigSellerAsMakerProtocol);
    }

    /**
     * The trade of the role in {@link #FULL_STATE}: the setup data of both parties, the DepositTx, both account
     * payloads and contract signatures, both custom payout PSBTs, the closed mediation with its signed result, the start
     * of the close timeout, a kept finalization step, the write-ahead marker, the agreed fee rates and the processed
     * event types of the way to the state.
     */
    public static bisq.trade.protobuf.Trade fullTrade(Role role) {
        MuSigTrade trade = newTrade(role);
        bisq.trade.protobuf.Trade.Builder builder = baseBuilder(trade, FULL_STATE)
                .addAllProcessedEventTypes(MuSigPersistedForms.eventTypesOnTheWayTo(
                        MuSigPersistedForms.currentRows(role), FULL_STATE.name()));
        bisq.trade.protobuf.TradeParty.Builder myself = myselfBuilder(trade, builder);
        bisq.trade.protobuf.TradeParty.Builder peer = peerBuilder(trade, builder);
        myself.setContractSignatureData(contractSignatureData(trade, 1));
        peer.setContractSignatureData(contractSignatureData(trade, 2));
        setSetupData(trade, myself.getMuSigTradePartyBuilder(), peer.getMuSigTradePartyBuilder());
        myself.getMuSigTradePartyBuilder().setCustomPayoutData(bisq.trade.protobuf.MuSigCustomPayoutPartyData.newBuilder()
                .setMyCustomPayoutPsbt(customPayoutPsbt()));
        peer.getMuSigTradePartyBuilder().setCustomPayoutData(bisq.trade.protobuf.MuSigCustomPayoutPartyData.newBuilder()
                .setPeersCustomPayoutPsbt(bisq.trade.protobuf.PeerCustomPayoutPsbt.newBuilder()
                        .setTxId(MuSigTestPsbts.TX_ID)
                        .setPsbt(bytes(MuSigTestPsbts.psbtOfOtherSigner()))));
        builder.getMuSigTradeBuilder()
                .setDepositTxId(MuSigTestPsbts.TX_ID)
                .setTradeDispute(bisq.trade.protobuf.MuSigTradeDispute.newBuilder()
                        .setDisputeState(MuSigDisputeState.MEDIATION_CLOSED.toProtoEnum())
                        .setMuSigMediationResult(mediationResult(trade))
                        .setMediationResultSignature(signature(41)))
                .setDepositSigningStartedDate(MARKER_DATE)
                .setCloseTradeTimeoutStartDate(DATE)
                .setDaemonProblem(daemonProblem(CustomPayoutFinalizationEvent.class.getSimpleName(),
                        MusigdReason.CHAIN_BACKEND_UNAVAILABLE, MusigdOutcome.NOT_APPLIED_RETRYABLE,
                        MuSigStepDecision.RETRY))
                .setAgreedDepositTxFeeRate(DEPOSIT_TX_FEE_RATE)
                .setAgreedPreparedTxFeeRate(PREPARED_TX_FEE_RATE);
        return normalized(builder, role + " full");
    }

    // A maker which wrote the marker before its SignDepositTx call, with the shares of the setup so far
    public static bisq.trade.protobuf.Trade markerTrade(Role role) {
        MuSigTrade trade = newTrade(role);
        bisq.trade.protobuf.Trade.Builder builder = baseBuilder(trade, MARKER_STATE)
                .addAllProcessedEventTypes(MuSigPersistedForms.eventTypesOnTheWayTo(
                        MuSigPersistedForms.currentRows(role), MARKER_STATE.name()));
        myselfBuilder(trade, builder).getMuSigTradePartyBuilder()
                .setMyPubKeySharesResponse(pubKeySharesResponse(trade.isMaker()))
                .setMyNonceSharesMessage(nonceSharesMessage());
        peerBuilder(trade, builder).getMuSigTradePartyBuilder()
                .setPeersPubKeyShares(pubKeyShares())
                .setPeersNonceShares(nonceShares());
        builder.getMuSigTradeBuilder()
                .setDepositSigningStartedDate(MARKER_DATE)
                .setAgreedDepositTxFeeRate(DEPOSIT_TX_FEE_RATE)
                .setAgreedPreparedTxFeeRate(PREPARED_TX_FEE_RATE);
        return normalized(builder, role + " marker");
    }

    // The store of the completed marker write: message C in the queue and the own partial signatures with the
    // contractual txids (step-failures.md rule 24a)
    public static bisq.trade.protobuf.Trade writeAheadTrade(Role role) {
        MuSigTrade trade = newTrade(role);
        // musigd gives the Swap Tx fields of the setup to the seller only
        bisq.trade.protobuf.PartialSignaturesMessage.Builder ownAnswer = partialSignaturesMessage().toBuilder();
        if (trade.isBuyer()) {
            ownAnswer.clearSwapTxInputPartialSignature().clearSwapTxInputSighash().clearSwapTxOutputsHash();
        }
        bisq.trade.protobuf.Trade.Builder builder = baseBuilder(trade, MARKER_STATE)
                .addAllProcessedEventTypes(MuSigPersistedForms.eventTypesOnTheWayTo(
                        MuSigPersistedForms.currentRows(role), MARKER_STATE.name()))
                .addQueuedTradeMessages(messageC(trade).toValueProto(false));
        myselfBuilder(trade, builder).getMuSigTradePartyBuilder()
                .setMyPubKeySharesResponse(pubKeySharesResponse(trade.isMaker()))
                .setMyNonceSharesMessage(nonceSharesMessage())
                .setMyPartialSignaturesMessage(ownAnswer);
        peerBuilder(trade, builder).getMuSigTradePartyBuilder()
                .setPeersPubKeyShares(pubKeyShares());
        builder.getMuSigTradeBuilder()
                .setDepositSigningStartedDate(MARKER_DATE)
                .setAgreedDepositTxFeeRate(DEPOSIT_TX_FEE_RATE)
                .setAgreedPreparedTxFeeRate(PREPARED_TX_FEE_RATE);
        return normalized(builder, role + " write-ahead");
    }

    // A buyer as taker redacts its Swap Tx signature, a seller sends it with the hashes of its Swap Tx
    private static SetupTradeMessage_C messageC(MuSigTrade trade) {
        bisq.trade.protobuf.PartialSignatures.Builder partialSignatures = partialSignatures().toBuilder();
        if (trade.isSeller()) {
            partialSignatures.clearSwapTxInputPartialSignature().clearSwapTxInputSighash().clearSwapTxOutputsHash();
        }
        try {
            return new SetupTradeMessage_C("golden-message-c", trade.getId(), MuSigProtocol.VERSION,
                    trade.getPeer().getNetworkId(), trade.getMyself().getNetworkId(),
                    NonceShares.fromProto(nonceShares()), PartialSignatures.fromProto(partialSignatures.build()));
        } catch (UnresolvableProtobufException e) {
            throw new IllegalStateException(e);
        }
    }

    public static bisq.trade.protobuf.MuSigClosedTrade closedTrade(String name) {
        // The store keeps one closed trade per trade ID, so each record takes the offer at another date
        MuSigTrade trade = tradeTakenAt(1 + CLOSED_TRADES.indexOf(name));
        bisq.trade.protobuf.Trade stored = switch (name) {
            case "failed" -> failedTrade(trade);
            case "redirected" -> redirectedTrade(trade);
            case "reduced" -> {
                bisq.trade.protobuf.Trade.Builder builder = baseBuilder(trade, MuSigTradeState.SELLER_CLOSED_TRADE);
                builder.getMuSigTradeBuilder().setTradeCompletedDate(COMPLETED_DATE);
                yield normalized(builder, "reduced");
            }
            default -> throw new IllegalArgumentException("No closed golden trade " + name);
        };
        try {
            MuSigClosedTrade closedTrade = MuSigClosedTrade.of(MuSigTrade.fromProto(stored),
                    userProfile(trade.getMyself().getNetworkId(), "me"),
                    userProfile(trade.getPeer().getNetworkId(), "peer"));
            return MuSigClosedTrade.fromProto(closedTrade.toProto(false)).toProto(false);
        } catch (Exception e) {
            throw new IllegalStateException("The closed golden trade " + name + " cannot be read", e);
        }
    }

    private static MuSigTrade tradeTakenAt(long offset) {
        MuSigTrade trade = newTrade(Role.MuSigSellerAsTakerProtocol);
        long takeOfferDate = trade.getContract().getTakeOfferDate() + offset;
        bisq.trade.protobuf.Trade.Builder builder = trade.toProto(false).toBuilder()
                .setId(TradeId.create(trade.getContract().getOffer().getId(),
                        trade.getContract().getTaker().getNetworkId().getId(), takeOfferDate));
        builder.getContractBuilder().setTakeOfferDate(takeOfferDate);
        try {
            return MuSigTrade.fromProto(builder.build());
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    // A committed trade which failed: the errors of both sides, an arbitration after a rejected mediation and the
    // shortfall of the wallet which a kept step recorded
    private static bisq.trade.protobuf.Trade failedTrade(MuSigTrade trade) {
        bisq.trade.protobuf.Trade.Builder builder = baseBuilder(trade, MuSigTradeState.FAILED)
                .setErrorMessage("golden error")
                .setErrorStackTrace("golden stack trace")
                .setPeersErrorMessage("golden peer error")
                .setPeersErrorStackTrace("golden peer stack trace")
                .setTradeProtocolFailure(TradeProtocolFailure.UNKNOWN.toProtoEnum())
                .setPeersTradeProtocolFailure(TradeProtocolFailure.INSUFFICIENT_FUNDS.toProtoEnum())
                .setLifecycleState(TradeLifecycleState.FAILED.toProtoEnum());
        bisq.trade.protobuf.TradeParty.Builder myself = myselfBuilder(trade, builder);
        bisq.trade.protobuf.TradeParty.Builder peer = peerBuilder(trade, builder);
        setSetupData(trade, myself.getMuSigTradePartyBuilder(), peer.getMuSigTradePartyBuilder());
        myself.getMuSigTradePartyBuilder().setMediationResultRejected(true);
        bisq.trade.protobuf.MuSigDaemonProblem.Builder problem = daemonProblem(
                MediationResultAcceptedEvent.class.getSimpleName(), MusigdReason.INSUFFICIENT_FUNDS,
                MusigdOutcome.NOT_APPLIED_RETRYABLE, MuSigStepDecision.RECONCILE).toBuilder()
                .setReserveShortfall(bisq.trade.protobuf.MuSigReserveShortfall.newBuilder()
                        .setReserve(30_000)
                        .setMissing(1_200));
        builder.getMuSigTradeBuilder()
                .setDepositTxId(MuSigTestPsbts.TX_ID)
                .setTradeCompletedDate(COMPLETED_DATE)
                .setTradeDispute(bisq.trade.protobuf.MuSigTradeDispute.newBuilder()
                        .setDisputeState(MuSigDisputeState.ARBITRATION_CLOSED.toProtoEnum())
                        .setMuSigMediationResult(mediationResult(trade))
                        .setMediationResultSignature(signature(41))
                        .setMuSigArbitrationResult(bisq.support.protobuf.MuSigArbitrationResult.newBuilder()
                                .setDate(DATE)
                                .setContractHash(bytes(ContractService.getContractHash(trade.getContract())))
                                .setArbitrationResultReason(ArbitrationResultReason.OTHER.toProtoEnum())
                                .setArbitrationPayoutDistributionType(
                                        ArbitrationPayoutDistributionType.CUSTOM_PAYOUT.toProtoEnum())
                                .setBuyerPayoutAmount(110_000)
                                .setSellerPayoutAmount(90_000)
                                .setSummaryNotes("golden arbitration"))
                        .setArbitrationResultSignature(signature(43)))
                .setDepositSigningStartedDate(MARKER_DATE)
                .setDaemonProblem(problem)
                .setAgreedDepositTxFeeRate(DEPOSIT_TX_FEE_RATE)
                .setAgreedPreparedTxFeeRate(PREPARED_TX_FEE_RATE);
        return normalized(builder, "failed");
    }

    // A seller whose cooperative close the peer's Redirect Tx replaced in the daemon: the data of the close, the swap
    // signatures and the closure of the Warning path
    private static bisq.trade.protobuf.Trade redirectedTrade(MuSigTrade trade) {
        bisq.trade.protobuf.Trade.Builder builder = baseBuilder(trade, MuSigTradeState.SELLER_CLOSED_TRADE)
                .setLifecycleState(TradeLifecycleState.HISTORICAL.toProtoEnum());
        bisq.trade.protobuf.TradeParty.Builder myself = myselfBuilder(trade, builder);
        bisq.trade.protobuf.TradeParty.Builder peer = peerBuilder(trade, builder);
        setSetupData(trade, myself.getMuSigTradePartyBuilder(), peer.getMuSigTradePartyBuilder());
        myself.getMuSigTradePartyBuilder()
                .setMySwapTxSignatureResponse(bisq.trade.protobuf.SwapTxSignatureResponse.newBuilder()
                        .setPeerOutputPrvKeyShare(bytes(MuSigTestKeys.scalar(4))))
                .setMyCloseTradeResponse(bisq.trade.protobuf.CloseTradeResponse.newBuilder()
                        .setPeerOutputPrvKeyShare(bytes(MuSigTestKeys.scalar(9)))
                        .setSwapTx(bytes(MuSigTestPsbts.signedTx()))
                        .setPenaltyTx(bytes(MuSigTestPsbts.otherSignedTx())))
                .setCustomPayoutData(bisq.trade.protobuf.MuSigCustomPayoutPartyData.newBuilder()
                        .setMyCustomPayoutPsbt(customPayoutPsbt())
                        .setMyCustomCloseTradeResponse(bisq.trade.protobuf.CustomCloseTradeResponse.newBuilder()
                                .setCustomPayoutTx(bytes(MuSigTestPsbts.signedTx()))));
        peer.getMuSigTradePartyBuilder()
                .setPeersSwapTxSignature(bisq.trade.protobuf.SwapTxSignature.newBuilder()
                        .setPeerOutputPrvKeyShare(bytes(MuSigTestKeys.scalar(5))))
                .setPeersOutputPrvKeyShare(bisq.common.protobuf.ByteArray.newBuilder()
                        .setBytes(bytes(MuSigTestKeys.scalar(6))));
        builder.getMuSigTradeBuilder()
                .setDepositTxId(MuSigTestPsbts.TX_ID)
                .setTradeCompletedDate(COMPLETED_DATE)
                .setDepositSigningStartedDate(MARKER_DATE)
                .setCloseTradeTimeoutStartDate(DATE)
                .setAgreedDepositTxFeeRate(DEPOSIT_TX_FEE_RATE)
                .setAgreedPreparedTxFeeRate(PREPARED_TX_FEE_RATE)
                .setWarningPathClosure(MuSigTradeState.PEERS_REDIRECT_CLOSED_TRADE.name());
        return normalized(builder, "redirected");
    }

    // The contract hash covers the offer, so the offer is fixed before any value is derived from the contract
    private static MuSigTrade newTrade(Role role) {
        bisq.trade.protobuf.Trade.Builder builder = role.newTrade().toProto(false).toBuilder();
        MuSigPersistedForms.fixOfferOfThisRun(builder);
        try {
            return MuSigTrade.fromProto(builder.build());
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static bisq.trade.protobuf.Trade.Builder baseBuilder(MuSigTrade trade, MuSigTradeState state) {
        return trade.toProto(false).toBuilder().setState(state.name());
    }

    private static bisq.trade.protobuf.TradeParty.Builder myselfBuilder(MuSigTrade trade,
                                                                       bisq.trade.protobuf.Trade.Builder builder) {
        return trade.isMaker() ? builder.getMakerBuilder() : builder.getTakerBuilder();
    }

    private static bisq.trade.protobuf.TradeParty.Builder peerBuilder(MuSigTrade trade,
                                                                     bisq.trade.protobuf.Trade.Builder builder) {
        return trade.isMaker() ? builder.getTakerBuilder() : builder.getMakerBuilder();
    }

    // The data of a completed setup: the own daemon answers on the own side, the peer's shares on the peer's side, the
    // DepositTx and both account payloads
    private static void setSetupData(MuSigTrade trade,
                                     bisq.trade.protobuf.MuSigTradeParty.Builder myself,
                                     bisq.trade.protobuf.MuSigTradeParty.Builder peer) {
        myself.setMyPubKeySharesResponse(pubKeySharesResponse(trade.isMaker()))
                .setMyNonceSharesMessage(nonceSharesMessage())
                .setMyPartialSignaturesMessage(partialSignaturesMessage())
                .setMyDepositPsbt(bisq.trade.protobuf.DepositPsbt.newBuilder()
                        .setDepositPsbt(bytes(MuSigTestPsbts.psbt())))
                .setDepositTx(bisq.common.protobuf.ByteArray.newBuilder().setBytes(bytes(MuSigTestPsbts.signedTx())))
                .setAccountPayload(accountPayload(trade.isMaker() ? "maker-account" : "taker-account", 51));
        peer.setPeersPubKeyShares(pubKeyShares())
                .setPeersNonceShares(nonceShares())
                .setPeersPartialSignatures(partialSignatures())
                .setAccountPayload(accountPayload(trade.isMaker() ? "taker-account" : "maker-account", 52));
    }

    // A maker answers with the agreed rates, a taker with its own ranges (rpc.proto PubKeySharesResponse)
    private static bisq.trade.protobuf.PubKeySharesResponse pubKeySharesResponse(boolean isMaker) {
        bisq.trade.protobuf.PubKeySharesResponse.Builder builder = bisq.trade.protobuf.PubKeySharesResponse.newBuilder()
                .setBuyerOutputPubKeyShare(bytes(MuSigTestKeys.point(11)))
                .setSellerOutputPubKeyShare(bytes(MuSigTestKeys.point(12)))
                .setMultisigScriptKey(bytes(MuSigTestKeys.xOnlyKey(13)))
                .setCurrentBlockHeight(850_000);
        if (isMaker) {
            return builder.setDepositTxFeeRate(DEPOSIT_TX_FEE_RATE)
                    .setPreparedTxFeeRate(PREPARED_TX_FEE_RATE)
                    .build();
        }
        return builder.setDepositTxFeeRateRange(bisq.trade.protobuf.FeeRateBounds.newBuilder()
                        .setMinSatPerKwu(1_000).setMaxSatPerKwu(5_000))
                .setPreparedTxFeeRateRange(bisq.trade.protobuf.FeeRateBounds.newBuilder()
                        .setMinSatPerKwu(1_100).setMaxSatPerKwu(5_100))
                .build();
    }

    private static bisq.trade.protobuf.PubKeyShares pubKeyShares() {
        return bisq.trade.protobuf.PubKeyShares.newBuilder()
                .setBuyerOutputPubKeyShare(bytes(MuSigTestKeys.point(14)))
                .setSellerOutputPubKeyShare(bytes(MuSigTestKeys.point(15)))
                .setMultisigScriptKey(bytes(MuSigTestKeys.xOnlyKey(16)))
                .build();
    }

    private static bisq.trade.protobuf.NonceSharesMessage nonceSharesMessage() {
        return bisq.trade.protobuf.NonceSharesMessage.newBuilder()
                .setWarningTxFeeBumpAddress(MuSigTestKeys.address(1))
                .setRedirectTxFeeBumpAddress(MuSigTestKeys.address(2))
                .setClaimTxPayoutAddress(MuSigTestKeys.address(3))
                .setHalfDepositPsbt(bytes(MuSigTestPsbts.psbt()))
                .setRedirectionAmountMsat(30_000_000)
                .setSwapTxInputNonceShare(bytes(MuSigTestKeys.pubNonce(21)))
                .setBuyersWarningTxBuyerInputNonceShare(bytes(MuSigTestKeys.pubNonce(22)))
                .setBuyersWarningTxSellerInputNonceShare(bytes(MuSigTestKeys.pubNonce(23)))
                .setSellersWarningTxBuyerInputNonceShare(bytes(MuSigTestKeys.pubNonce(24)))
                .setSellersWarningTxSellerInputNonceShare(bytes(MuSigTestKeys.pubNonce(25)))
                .setBuyersRedirectTxInputNonceShare(bytes(MuSigTestKeys.pubNonce(26)))
                .setSellersRedirectTxInputNonceShare(bytes(MuSigTestKeys.pubNonce(27)))
                .setBuyersClaimTxInputNonceShare(bytes(MuSigTestKeys.pubNonce(28)))
                .setSellersClaimTxInputNonceShare(bytes(MuSigTestKeys.pubNonce(29)))
                .build();
    }

    private static bisq.trade.protobuf.NonceShares nonceShares() {
        return bisq.trade.protobuf.NonceShares.newBuilder()
                .setWarningTxFeeBumpAddress(MuSigTestKeys.address(4))
                .setRedirectTxFeeBumpAddress(MuSigTestKeys.address(5))
                .setClaimTxPayoutAddress(MuSigTestKeys.address(6))
                .setHalfDepositPsbt(bytes(MuSigTestPsbts.psbt()))
                .setSwapTxInputNonceShare(bytes(MuSigTestKeys.pubNonce(30)))
                .setBuyersWarningTxBuyerInputNonceShare(bytes(MuSigTestKeys.pubNonce(31)))
                .setBuyersWarningTxSellerInputNonceShare(bytes(MuSigTestKeys.pubNonce(32)))
                .setSellersWarningTxBuyerInputNonceShare(bytes(MuSigTestKeys.pubNonce(33)))
                .setSellersWarningTxSellerInputNonceShare(bytes(MuSigTestKeys.pubNonce(34)))
                .setBuyersRedirectTxInputNonceShare(bytes(MuSigTestKeys.pubNonce(35)))
                .setSellersRedirectTxInputNonceShare(bytes(MuSigTestKeys.pubNonce(36)))
                .setBuyersClaimTxInputNonceShare(bytes(MuSigTestKeys.pubNonce(37)))
                .setSellersClaimTxInputNonceShare(bytes(MuSigTestKeys.pubNonce(38)))
                .build();
    }

    private static bisq.trade.protobuf.PartialSignaturesMessage partialSignaturesMessage() {
        return bisq.trade.protobuf.PartialSignaturesMessage.newBuilder()
                .setPeersWarningTxBuyerInputPartialSignature(bytes(MuSigTestKeys.scalar(21)))
                .setPeersWarningTxSellerInputPartialSignature(bytes(MuSigTestKeys.scalar(22)))
                .setPeersRedirectTxInputPartialSignature(bytes(MuSigTestKeys.scalar(23)))
                .setPeersClaimTxInputPartialSignature(bytes(MuSigTestKeys.scalar(24)))
                .setSwapTxInputPartialSignature(bytes(MuSigTestKeys.scalar(25)))
                .setSwapTxInputSighash(bytes(MuSigTestKeys.hash(31)))
                .setContractualTxIds(bisq.trade.protobuf.ContractualTxIds.newBuilder()
                        .setDepositTxId(MuSigTestPsbts.TX_ID)
                        .setBuyersWarningTxId(txId(32))
                        .setSellersWarningTxId(txId(33))
                        .setBuyersRedirectTxId(txId(34))
                        .setSellersRedirectTxId(txId(35)))
                .setSwapTxOutputsHash(bytes(MuSigTestKeys.hash(36)))
                .build();
    }

    private static bisq.trade.protobuf.PartialSignatures partialSignatures() {
        return bisq.trade.protobuf.PartialSignatures.newBuilder()
                .setPeersWarningTxBuyerInputPartialSignature(bytes(MuSigTestKeys.scalar(26)))
                .setPeersWarningTxSellerInputPartialSignature(bytes(MuSigTestKeys.scalar(27)))
                .setPeersRedirectTxInputPartialSignature(bytes(MuSigTestKeys.scalar(28)))
                .setPeersClaimTxInputPartialSignature(bytes(MuSigTestKeys.scalar(29)))
                .setSwapTxInputPartialSignature(bytes(MuSigTestKeys.scalar(30)))
                .setSwapTxInputSighash(bytes(MuSigTestKeys.hash(37)))
                .setSwapTxOutputsHash(bytes(MuSigTestKeys.hash(38)))
                .build();
    }

    private static bisq.trade.protobuf.CustomPayoutPsbt customPayoutPsbt() {
        return bisq.trade.protobuf.CustomPayoutPsbt.newBuilder()
                .setPsbt(bytes(MuSigTestPsbts.psbt()))
                .setTxId(MuSigTestPsbts.TX_ID)
                .setBuyersPayoutAmountIncludingFee(MuSigTestPsbts.BUYER_OUTPUT)
                .setSellersPayoutAmountIncludingFee(MuSigTestPsbts.SELLER_OUTPUT)
                .build();
    }

    private static bisq.support.protobuf.MuSigMediationResult mediationResult(MuSigTrade trade) {
        return bisq.support.protobuf.MuSigMediationResult.newBuilder()
                .setDate(DATE)
                .setContractHash(bytes(ContractService.getContractHash(trade.getContract())))
                .setMediationResultReason(MediationResultReason.OTHER.toProtoEnum())
                .setMediationPayoutDistributionType(MediationPayoutDistributionType.CUSTOM_PAYOUT.toProtoEnum())
                .setProposedBuyerPayoutAmount(120_000)
                .setProposedSellerPayoutAmount(80_000)
                .setPayoutAdjustmentPercentage(0.5)
                .setSummaryNotes("golden mediation")
                .build();
    }

    private static bisq.trade.protobuf.MuSigDaemonProblem daemonProblem(String step,
                                                                        MusigdReason reason,
                                                                        MusigdOutcome outcome,
                                                                        MuSigStepDecision decision) {
        return bisq.trade.protobuf.MuSigDaemonProblem.newBuilder()
                .setStep(step)
                .setReason(reason.name())
                .setOutcome(outcome.name())
                .setDecision(decision.name())
                .setAttempts(3)
                .setFirstDate(DATE - 3_000)
                .setLastDate(DATE)
                .setTxId(MuSigTestPsbts.TX_ID)
                .setReasonFirstDate(DATE - 2_000)
                .build();
    }

    private static bisq.contract.protobuf.ContractSignatureData contractSignatureData(MuSigTrade trade, int seed) {
        return bisq.contract.protobuf.ContractSignatureData.newBuilder()
                .setContractHash(bytes(ContractService.getContractHash(trade.getContract())))
                .setSignature(signature(seed + 60))
                .setPublicKeyBytes(bytes(MuSigTestKeys.ecKeyPair(seed).getPublic().getEncoded()))
                .build();
    }

    // With a fixed salt, as the salt of a new account payload is random
    private static bisq.account.protobuf.AccountPayload accountPayload(String id, int salt) {
        return new NationalBankAccountPayload(id, MuSigTestKeys.hash(salt), "DE", "EUR", Optional.of("Holder " + id),
                Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty(), "DE" + salt, Optional.empty(),
                Optional.empty()).toProto(false);
    }

    private static UserProfile userProfile(NetworkId networkId, String nickname) {
        ProofOfWork proofOfWork = new ProofOfWork(networkId.getPubKey().getHash(), 0, null, 1.0, new byte[72], 0);
        return new UserProfile(1, nickname, proofOfWork, 0, networkId, "", "", "1.0.0");
    }

    // The stored form is the one the current code writes for the trade it reads
    private static bisq.trade.protobuf.Trade normalized(bisq.trade.protobuf.Trade.Builder builder, String name) {
        try {
            return MuSigTrade.fromProto(builder.build()).toProto(false);
        } catch (Exception e) {
            throw new IllegalStateException("The golden trade " + name + " cannot be read", e);
        }
    }

    // Fixed bytes of the length of an EC signature; a signature is not checked when a trade is read
    private static ByteString signature(int value) {
        byte[] bytes = new byte[71];
        Arrays.fill(bytes, (byte) value);
        return bytes(bytes);
    }

    private static String txId(int value) {
        return HexFormat.of().formatHex(MuSigTestKeys.hash(value));
    }

    private static ByteString bytes(byte[] value) {
        return ByteString.copyFrom(value);
    }
}

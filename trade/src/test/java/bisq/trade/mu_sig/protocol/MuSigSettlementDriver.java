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

import bisq.chat.ChatService;
import bisq.chat.mu_sig.open_trades.MuSigOpenTradeChannelService;
import bisq.common.data.ByteArray;
import bisq.common.fsm.Event;
import bisq.common.observable.Observable;
import bisq.common.proto.UnresolvableProtobufException;
import bisq.network.NetworkService;
import bisq.network.SendMessageResult;
import bisq.network.identity.NetworkId;
import bisq.settings.SettingsService;
import bisq.support.mediation.mu_sig.MuSigMediationResultService;
import bisq.trade.ServiceProvider;
import bisq.trade.mu_sig.MuSigTestKeys;
import bisq.trade.mu_sig.MuSigTestPsbts;
import bisq.trade.mu_sig.MuSigTrade;
import bisq.trade.mu_sig.MuSigTradeService;
import bisq.trade.mu_sig.MusigdTestFailures;
import bisq.trade.mu_sig.events.blockchain.DepositTxConfirmedEvent;
import bisq.trade.mu_sig.events.buyer.PaymentInitiatedEvent;
import bisq.trade.mu_sig.events.mediation.MediationResultAcceptedEvent;
import bisq.trade.mu_sig.events.seller.PaymentReceiptConfirmedEvent;
import bisq.trade.mu_sig.messages.grpc.CloseTradeResponse;
import bisq.trade.mu_sig.messages.grpc.CustomCloseTradeResponse;
import bisq.trade.mu_sig.messages.grpc.CustomPayoutPsbt;
import bisq.trade.mu_sig.messages.network.CooperativeClosureMessage_G;
import bisq.trade.mu_sig.messages.network.MuSigCustomPayoutPsbtMessage;
import bisq.trade.mu_sig.messages.network.PaymentInitiatedMessage_E;
import bisq.trade.mu_sig.messages.network.PaymentReceivedMessage_F;
import bisq.trade.mu_sig.messages.network.mu_sig_data.PartialSignatures;
import bisq.trade.mu_sig.messages.network.mu_sig_data.SwapTxSignature;
import bisq.trade.protobuf.CloseTradeRequest;
import bisq.trade.protobuf.CustomCloseTradeRequest;
import bisq.trade.protobuf.CustomPayoutPreview;
import bisq.trade.protobuf.CustomPayoutPsbtRequest;
import bisq.trade.protobuf.GetTradeStatusRequest;
import bisq.trade.protobuf.MusigGrpc;
import bisq.trade.protobuf.PartialSignaturesRequest;
import bisq.trade.protobuf.SwapTxSignatureRequest;
import bisq.trade.protobuf.TradeStatus;
import bisq.trade.protocol.TradeProtocolTables;
import bisq.trade.protocol.messages.TradeMessage;
import bisq.user.UserService;
import bisq.user.banned.BannedUserService;
import com.google.protobuf.ByteString;
import org.mockito.invocation.Invocation;
import org.mockito.stubbing.Answer;

import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BiFunction;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockingDetails;
import static org.mockito.Mockito.when;

/**
 * Runs a scenario of MuSigSettlementCharacterizationTest against the protocols of the current line, through the
 * protocol entry points (handle, handleQueuedEvents) with a musigd stub which answers every settlement call. It
 * observes the outputs: the musigd calls, the messages sent to the peer, and the persisted trade.
 */
final class MuSigSettlementDriver {
    enum Role {
        BUYER_AS_MAKER(true, false, MuSigBuyerAsMakerProtocol.class, MuSigBuyerAsMakerProtocol::new),
        BUYER_AS_TAKER(true, true, MuSigBuyerAsTakerProtocol.class, MuSigBuyerAsTakerProtocol::new),
        SELLER_AS_MAKER(false, false, MuSigSellerAsMakerProtocol.class, MuSigSellerAsMakerProtocol::new),
        SELLER_AS_TAKER(false, true, MuSigSellerAsTakerProtocol.class, MuSigSellerAsTakerProtocol::new);

        final boolean isBuyer;
        final boolean isTaker;
        final Class<? extends MuSigProtocol> protocolClass;
        final BiFunction<ServiceProvider, MuSigTrade, MuSigProtocol> factory;

        Role(boolean isBuyer,
             boolean isTaker,
             Class<? extends MuSigProtocol> protocolClass,
             BiFunction<ServiceProvider, MuSigTrade, MuSigProtocol> factory) {
            this.isBuyer = isBuyer;
            this.isTaker = isTaker;
            this.protocolClass = protocolClass;
            this.factory = factory;
        }

        // The role of the peer of the same trade
        Role otherSide() {
            return switch (this) {
                case BUYER_AS_MAKER -> SELLER_AS_TAKER;
                case BUYER_AS_TAKER -> SELLER_AS_MAKER;
                case SELLER_AS_MAKER -> BUYER_AS_TAKER;
                case SELLER_AS_TAKER -> BUYER_AS_MAKER;
            };
        }

        TradeProtocolTables.Table table() {
            return TradeProtocolTables.muSig(protocolClass);
        }

        static Role ofProtocol(String protocolName) {
            return Arrays.stream(values())
                    .filter(role -> role.protocolClass.getSimpleName().equals(protocolName))
                    .findFirst()
                    .orElseThrow();
        }
    }

    enum PeerMessage {
        E(PaymentInitiatedMessage_E.class, "signSwapTx"),
        F(PaymentReceivedMessage_F.class, "closeTrade"),
        G(CooperativeClosureMessage_G.class, "closeTrade");

        final Class<? extends TradeMessage> type;
        final String daemonCall;

        PeerMessage(Class<? extends TradeMessage> type, String daemonCall) {
            this.type = type;
            this.daemonCall = daemonCall;
        }
    }

    enum LocalStep {
        DEPOSIT_TX_CONFIRMED,
        PAYMENT_INITIATED,
        PAYMENT_RECEIPT_CONFIRMED,
        MEDIATION_RESULT_ACCEPTED
    }

    /**
     * The outputs of a run which a second run must repeat: the state, the queue, the processed event types, the
     * musigd calls with their requests (musigd refuses a repeated request with another content), the messages sent to
     * the peer without their random message ID, and the persisted trade without its completion date, which is the time
     * of the close.
     */
    record Observation(MuSigTradeState state,
                       int queuedEvents,
                       List<String> processedEventTypes,
                       List<DaemonCall> daemonCalls,
                       List<SentMessage> sentMessages,
                       bisq.trade.protobuf.Trade persisted) {
    }

    record DaemonCall(String method, Object request) {
    }

    record SentMessage(bisq.trade.protobuf.TradeMessage message, String receiverId) {
    }

    private final MusigGrpc.MusigBlockingStub blockingStub = mock(MusigGrpc.MusigBlockingStub.class);
    private final NetworkService networkService = mock(NetworkService.class);
    private final ServiceProvider serviceProvider = mock(ServiceProvider.class);
    final MuSigTradeService tradeService = mock(MuSigTradeService.class);

    MuSigSettlementDriver() {
        UserService userService = mock(UserService.class);
        ChatService chatService = mock(ChatService.class);
        MuSigOpenTradeChannelService channelService = mock(MuSigOpenTradeChannelService.class);
        when(serviceProvider.getMuSigTradeService()).thenReturn(tradeService);
        when(serviceProvider.getNetworkService()).thenReturn(networkService);
        when(serviceProvider.getUserService()).thenReturn(userService);
        when(serviceProvider.getChatService()).thenReturn(chatService);
        when(userService.getBannedUserService()).thenReturn(mock(BannedUserService.class));
        when(chatService.getMuSigOpenTradeChannelService()).thenReturn(channelService);
        when(channelService.findChannelByTradeId(any())).thenReturn(Optional.empty());
        when(tradeService.getMusigBlockingStub()).thenReturn(blockingStub);
        when(networkService.confidentialSend(any(), any(), any()))
                .thenReturn(CompletableFuture.completedFuture(new SendMessageResult()));
        SettingsService settingsService = mock(SettingsService.class);
        when(serviceProvider.getSettingsService()).thenReturn(settingsService);
        when(settingsService.getCloseMyOfferWhenTaken()).thenReturn(new Observable<>(false));
        stubDaemon();
    }

    record Run(MuSigTrade trade, MuSigProtocol protocol) {
    }

    // A trade of the role in the state, with the data of a trade past the commit point which the payment steps need:
    // the peer's account data and the peer's partial signatures, which the peer sends redacted in the setup. It holds
    // the processed event types of the shortest way to the state, as a trade which reached the state by its events
    MuSigTrade newTrade(Role role, MuSigTradeState state) throws UnresolvableProtobufException {
        MuSigTrade copy = MuSigProtocolTest.copyTradeWithState(MuSigProtocolTest.createTrade(role.isBuyer, role.isTaker),
                state);
        MuSigTrade trade = MuSigProtocolTest.withPeersAccountData(MuSigTrade.fromProto(copy.toProto(false).toBuilder()
                .addAllProcessedEventTypes(MuSigPersistedForms.eventTypesOnTheWayTo(
                        MuSigPersistedForms.currentRows(MuSigPersistedForms.Role.valueOf(
                                role.protocolClass.getSimpleName())), state.name()))
                .build()));
        ByteString scalar = ByteString.copyFrom(MuSigTestKeys.scalar(1));
        trade.getPeer().setPeersPartialSignatures(PartialSignatures.fromProto(
                bisq.trade.protobuf.PartialSignatures.newBuilder()
                        .setPeersWarningTxBuyerInputPartialSignature(scalar)
                        .setPeersWarningTxSellerInputPartialSignature(scalar)
                        .setPeersRedirectTxInputPartialSignature(scalar)
                        .setPeersClaimTxInputPartialSignature(scalar)
                        .build()));
        return trade;
    }

    // The same with a closed mediation and its signed custom payout result, which the user can accept
    MuSigTrade newMediatedTrade(Role role, MuSigTradeState state) throws UnresolvableProtobufException {
        MuSigTrade trade = newTrade(role, state);
        MuSigProtocolTest.setCustomPayoutMediationResult(trade);
        return trade;
    }

    // As the trade service creates the protocol of a trade
    MuSigProtocol protocol(Role role, MuSigTrade trade) {
        MuSigProtocol protocol = role.factory.apply(serviceProvider, trade);
        trade.setProtocolVersion(protocol.getVersion());
        return protocol;
    }

    // The trade as the store writes it and reads it back, with a new protocol, as after a restart of the app. The
    // restored protocol applies the queued events, as the trade service does at the resume
    Run restart(Role role, MuSigTrade trade) throws UnresolvableProtobufException {
        MuSigTrade restored = MuSigTrade.fromProto(trade.toProto(false));
        MuSigProtocol protocol = protocol(role, restored);
        protocol.handleQueuedEvents();
        return new Run(restored, protocol);
    }

    TradeMessage peerMessage(PeerMessage message, MuSigTrade trade, String messageId)
            throws UnresolvableProtobufException {
        return peerMessage(message, trade, messageId, false);
    }

    // The message with another value of what the peer releases at that step: E the partial signature of the swap
    // input, F the swap signature, G the output key share
    TradeMessage peerMessage(PeerMessage message, MuSigTrade trade, String messageId, boolean otherPayload)
            throws UnresolvableProtobufException {
        NetworkId sender = trade.getPeer().getNetworkId();
        NetworkId receiver = trade.getMyself().getNetworkId();
        return switch (message) {
            case E -> new PaymentInitiatedMessage_E(messageId, trade.getId(), MuSigProtocol.VERSION, sender, receiver,
                    MuSigTestKeys.scalar(otherPayload ? 7 : 2));
            case F -> new PaymentReceivedMessage_F(messageId, trade.getId(), MuSigProtocol.VERSION, sender, receiver,
                    SwapTxSignature.fromProto(bisq.trade.protobuf.SwapTxSignature.newBuilder()
                            .setPeerOutputPrvKeyShare(ByteString.copyFrom(MuSigTestKeys.scalar(otherPayload ? 7 : 4)))
                            .build()));
            case G -> new CooperativeClosureMessage_G(messageId, trade.getId(), trade.getProtocolVersion(), sender,
                    receiver, new ByteArray(MuSigTestKeys.scalar(otherPayload ? 7 : 5)));
        };
    }

    // The peer's custom payout PSBT of the closed mediation of the trade
    MuSigCustomPayoutPsbtMessage peersCustomPayoutPsbtMessage(MuSigTrade trade) {
        return new MuSigCustomPayoutPsbtMessage("peers-custom-payout", trade.getId(), MuSigProtocol.VERSION,
                trade.getPeer().getNetworkId(), trade.getMyself().getNetworkId(),
                MuSigMediationResultService.getMediationResultHash(
                        trade.getTradeDispute().getMuSigMediationResult().orElseThrow()),
                MuSigTestPsbts.TX_ID, MuSigTestPsbts.psbtOfOtherSigner());
    }

    static Event localEvent(LocalStep step) {
        return switch (step) {
            case DEPOSIT_TX_CONFIRMED -> new DepositTxConfirmedEvent();
            case PAYMENT_INITIATED -> new PaymentInitiatedEvent();
            case PAYMENT_RECEIPT_CONFIRMED -> new PaymentReceiptConfirmedEvent();
            case MEDIATION_RESULT_ACCEPTED -> new MediationResultAcceptedEvent();
        };
    }

    Observation observe(MuSigTrade trade) {
        bisq.trade.protobuf.Trade.Builder persisted = trade.toProto(false).toBuilder();
        persisted.getMuSigTradeBuilder().clearTradeCompletedDate();
        return new Observation(trade.getTradeState(),
                trade.getEventQueue().size(),
                List.copyOf(trade.getProcessedEventTypes()),
                daemonCalls(),
                sentMessages(),
                persisted.build());
    }

    List<DaemonCall> daemonCalls() {
        return mockingDetails(blockingStub).getInvocations().stream()
                .map(invocation -> new DaemonCall(invocation.getMethod().getName(), invocation.getArgument(0)))
                .toList();
    }

    List<Object> daemonRequests(String method) {
        return daemonCalls().stream()
                .filter(call -> call.method().equals(method))
                .map(DaemonCall::request)
                .toList();
    }

    List<ByteString> keySharesHandedOver() {
        return daemonRequests("closeTrade").stream()
                .map(request -> ((CloseTradeRequest) request).getMyOutputPeersPrvKeyShare())
                .toList();
    }

    private List<SentMessage> sentMessages() {
        return mockingDetails(networkService).getInvocations().stream()
                .filter(invocation -> invocation.getMethod().getName().equals("confidentialSend"))
                .map(Invocation::getArguments)
                .map(arguments -> new SentMessage(
                        ((TradeMessage) arguments[0]).toValueProto(false).toBuilder().clearId().build(),
                        ((NetworkId) arguments[1]).getId()))
                .toList();
    }

    void failDaemonCallOf(PeerMessage message, RuntimeException failure) {
        switch (message) {
            case E -> doThrow(failure).when(blockingStub).signSwapTx(any(SwapTxSignatureRequest.class));
            case F, G -> doThrow(failure).when(blockingStub).closeTrade(any(CloseTradeRequest.class));
        }
    }

    interface DuringDaemonCall {
        void run() throws Exception;
    }

    // The next daemon call of the message runs the action before it fails, the later ones fail at once
    void failDaemonCallOf(PeerMessage message, DuringDaemonCall duringTheNextCall, RuntimeException failure) {
        Answer<Object> answer = runOnceAndFail(duringTheNextCall, failure);
        switch (message) {
            case E -> doAnswer(answer).when(blockingStub).signSwapTx(any(SwapTxSignatureRequest.class));
            case F, G -> doAnswer(answer).when(blockingStub).closeTrade(any(CloseTradeRequest.class));
        }
    }

    void failPreviewOfTheCustomPayout(DuringDaemonCall duringTheNextCall, RuntimeException failure) {
        doAnswer(runOnceAndFail(duringTheNextCall, failure))
                .when(blockingStub).previewCustomPayoutTx(any(CustomPayoutPsbtRequest.class));
    }

    private static Answer<Object> runOnceAndFail(DuringDaemonCall action, RuntimeException failure) {
        AtomicBoolean ran = new AtomicBoolean();
        return invocation -> {
            if (ran.compareAndSet(false, true)) {
                action.run();
            }
            throw failure;
        };
    }

    void failPartialSignaturesOfThePayment(RuntimeException failure) {
        doThrow(failure).when(blockingStub).getPartialSignatures(any(PartialSignaturesRequest.class));
    }

    void failSigningOfTheCustomPayout(RuntimeException failure) {
        doThrow(failure).when(blockingStub).signCustomPayoutTx(any(CustomPayoutPsbtRequest.class));
    }

    void letDaemonCallsOfThePeerMessagesSucceed() {
        doReturn(new CloseTradeResponse(Optional.of(MuSigTestKeys.scalar(9)), Optional.empty(), Optional.empty())
                .toProto(false)).when(blockingStub).closeTrade(any(CloseTradeRequest.class));
        doReturn(bisq.trade.protobuf.SwapTxSignatureResponse.newBuilder()
                .setPeerOutputPrvKeyShare(ByteString.copyFrom(MuSigTestKeys.scalar(4)))
                .build()).when(blockingStub).signSwapTx(any(SwapTxSignatureRequest.class));
    }

    // musigd takes the peer's key share and refuses the cooperative close (MuSigKeyShareOnTheWarningPath)
    void letTheDaemonTakeKeySharesOnTheWarningPath(Role role, MuSigTradeState warningState) {
        boolean isOwnWarning = warningState == MuSigTradeState.OWN_WARNING_TX_POSTED;
        doReturn(TradeStatus.newBuilder()
                .setStatus("live")
                .setState(role.isBuyer == isOwnWarning ? "BuyersWarning" : "SellersWarning")
                .build()).when(blockingStub).getTradeStatus(any(GetTradeStatusRequest.class));
        doThrow(MusigdTestFailures.permanent()).when(blockingStub).closeTrade(any(CloseTradeRequest.class));
    }

    private void stubDaemon() {
        letDaemonCallsOfThePeerMessagesSucceed();
        when(blockingStub.customCloseTrade(any(CustomCloseTradeRequest.class)))
                .thenReturn(new CustomCloseTradeResponse(MuSigTestPsbts.signedTx()).toProto(false));
        when(blockingStub.getPartialSignatures(any(PartialSignaturesRequest.class)))
                .thenReturn(bisq.trade.protobuf.PartialSignaturesMessage.newBuilder()
                        .setPeersWarningTxBuyerInputPartialSignature(ByteString.copyFrom(MuSigTestKeys.scalar(1)))
                        .setPeersWarningTxSellerInputPartialSignature(ByteString.copyFrom(MuSigTestKeys.scalar(1)))
                        .setPeersRedirectTxInputPartialSignature(ByteString.copyFrom(MuSigTestKeys.scalar(1)))
                        .setPeersClaimTxInputPartialSignature(ByteString.copyFrom(MuSigTestKeys.scalar(1)))
                        .setSwapTxInputPartialSignature(ByteString.copyFrom(MuSigTestKeys.scalar(3)))
                        .build());
        CustomPayoutPsbt customPayoutPsbt = new CustomPayoutPsbt(MuSigTestPsbts.psbt(), MuSigTestPsbts.TX_ID,
                MuSigTestPsbts.BUYER_OUTPUT, MuSigTestPsbts.SELLER_OUTPUT);
        when(blockingStub.signCustomPayoutTx(any(CustomPayoutPsbtRequest.class)))
                .thenReturn(customPayoutPsbt.toProto(false));
        when(blockingStub.previewCustomPayoutTx(any(CustomPayoutPsbtRequest.class)))
                .thenReturn(CustomPayoutPreview.newBuilder()
                        .setTxId(customPayoutPsbt.getTxId())
                        .setBuyersPayoutAmountIncludingFee(customPayoutPsbt.getBuyersPayoutAmountIncludingFee())
                        .setSellersPayoutAmountIncludingFee(customPayoutPsbt.getSellersPayoutAmountIncludingFee())
                        .setFee(200_000 - customPayoutPsbt.getBuyersPayoutAmountIncludingFee()
                                - customPayoutPsbt.getSellersPayoutAmountIncludingFee())
                        .build());
    }
}

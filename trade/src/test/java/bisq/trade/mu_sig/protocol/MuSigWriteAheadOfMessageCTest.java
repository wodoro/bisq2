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
import bisq.common.bitcoin.BitcoinNetwork;
import bisq.musigd.protobuf.Outcome;
import bisq.musigd.protobuf.Reason;
import bisq.network.NetworkService;
import bisq.network.SendMessageResult;
import bisq.network.p2p.message.EnvelopePayloadMessage;
import bisq.offer.Direction;
import bisq.trade.ServiceProvider;
import bisq.trade.mu_sig.MuSigDepositTxStatus;
import bisq.trade.mu_sig.MuSigFeeRateNegotiation;
import bisq.trade.mu_sig.MuSigStepDecision;
import bisq.trade.mu_sig.MuSigTestKeys;
import bisq.trade.mu_sig.MuSigTestPsbts;
import bisq.trade.mu_sig.MuSigTestTrades;
import bisq.trade.mu_sig.MuSigTrade;
import bisq.trade.mu_sig.MuSigTradeService;
import bisq.trade.mu_sig.MuSigWalletNotSyncedException;
import bisq.trade.mu_sig.MusigdTestFailures;
import bisq.trade.mu_sig.events.warning_path.PublishOwnWarningTxEvent;
import bisq.trade.mu_sig.handler.MuSigStepGuard;
import bisq.trade.mu_sig.messages.grpc.NonceSharesMessage;
import bisq.trade.mu_sig.messages.network.SetupTradeMessage_C;
import bisq.trade.mu_sig.messages.network.SetupTradeMessage_D;
import bisq.trade.mu_sig.messages.network.mu_sig_data.NonceShares;
import bisq.trade.mu_sig.messages.network.mu_sig_data.PartialSignatures;
import bisq.trade.protobuf.DepositPsbt;
import bisq.trade.protobuf.DepositTxSignatureRequest;
import bisq.trade.protobuf.MusigGrpc;
import bisq.trade.protobuf.PartialSignaturesMessage;
import bisq.trade.protobuf.PartialSignaturesRequest;
import bisq.trade.protobuf.PublishWarningTxRequest;
import bisq.user.UserService;
import bisq.user.banned.BannedUserService;
import com.google.protobuf.ByteString;
import io.grpc.Status;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.mockito.ArgumentCaptor;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Stream;

import static bisq.trade.mu_sig.protocol.MuSigTradeState.DEPOSIT_TX_CONFIRMED;
import static bisq.trade.mu_sig.protocol.MuSigTradeState.FAILED;
import static bisq.trade.mu_sig.protocol.MuSigTradeState.MAKER_CREATED_PARTIAL_SIGNATURES_AND_SIGNED_DEPOSIT_TX;
import static bisq.trade.mu_sig.protocol.MuSigTradeState.MAKER_INITIALIZED_TRADE_AND_CREATED_NONCE_SHARES;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * The maker writes message C and its own partial signatures ahead with the marker of the deposit signing
 * (step-failures.md rule 24a), so that a crash after the marker runs the step again. The trade service is a mock whose
 * marker step sets the marker as the real one does and keeps what its completed write holds; MuSigTradeServiceTest
 * runs the real one. The daemon is a stub which answers as musigd: after its own restart the answer of the repeated
 * GetPartialSignatures has no contractual txids, and the one of a buyer has the sighash of message C.
 */
class MuSigWriteAheadOfMessageCTest {
    private static final String DEPOSIT_TX_ID = "01".repeat(32);
    private static final String BUYERS_WARNING_TX_ID = "02".repeat(32);
    private static final String SELLERS_WARNING_TX_ID = "03".repeat(32);
    private static final ByteString SIGNED_CLAIM_SIGNATURE = ByteString.copyFrom(MuSigTestKeys.scalar(1));
    private static final ByteString OTHER_CLAIM_SIGNATURE = ByteString.copyFrom(MuSigTestKeys.scalar(5));

    private final AtomicReference<bisq.trade.protobuf.Trade> onDisk = new AtomicReference<>();
    private ServiceProvider serviceProvider;
    private MuSigTradeService tradeService;
    private MusigGrpc.MusigBlockingStub blockingStub;
    private NetworkService networkService;

    @BeforeEach
    void setUp() {
        tradeService = mock(MuSigTradeService.class);
        blockingStub = mock(MusigGrpc.MusigBlockingStub.class);
        when(tradeService.getMusigBlockingStub()).thenReturn(blockingStub);
        when(tradeService.findDaemonNetwork()).thenReturn(Optional.of(BitcoinNetwork.REGTEST));
        networkService = mock(NetworkService.class);
        when(networkService.confidentialSend(any(), any(), any()))
                .thenReturn(CompletableFuture.completedFuture(new SendMessageResult()));
        UserService userService = mock(UserService.class);
        when(userService.getBannedUserService()).thenReturn(mock(BannedUserService.class));
        ChatService chatService = mock(ChatService.class);
        MuSigOpenTradeChannelService openTradeChannelService = mock(MuSigOpenTradeChannelService.class);
        when(chatService.getMuSigOpenTradeChannelService()).thenReturn(openTradeChannelService);
        when(openTradeChannelService.findChannelByTradeId(any())).thenReturn(Optional.empty());

        serviceProvider = mock(ServiceProvider.class);
        when(serviceProvider.getMuSigTradeService()).thenReturn(tradeService);
        when(serviceProvider.getNetworkService()).thenReturn(networkService);
        when(serviceProvider.getUserService()).thenReturn(userService);
        when(serviceProvider.getChatService()).thenReturn(chatService);
        when(blockingStub.signDepositTx(any(DepositTxSignatureRequest.class))).thenReturn(depositPsbt());
    }

    // The store which a restart reads is the one of the marker write: message D left in the handler of message C, before
    // the state was written. The restart runs the step from the queue, and message D, which a taker that has it drops
    // by its type, leaves again
    @ParameterizedTest(name = "maker {0}")
    @EnumSource(Direction.class)
    void aMakerWhichCrashedAfterMessageDLeftRunsTheStepAgainAtItsRestart(Direction makersDirection) throws Exception {
        MuSigTrade trade = makerWaitingForMessageC(makersDirection);
        SetupTradeMessage_C messageC = messageC(trade, "message-c", SIGNED_CLAIM_SIGNATURE);

        MuSigTrade restored = crashAfterMessageDLeft(trade, messageC);

        assertThat(restored.getTradeState()).isEqualTo(MAKER_INITIALIZED_TRADE_AND_CREATED_NONCE_SHARES);
        assertThat(restored.isCommitted()).isTrue();
        assertThat(restored.getEventQueue()).containsExactly(messageC);
        assertThat(restored.findOwnWarningTxId()).contains(ownWarningTxId(makersDirection));
        assertTheRestartCompletesTheStep(restored);
    }

    // The mechanism alone: a message C which the written store holds in its queue is replayed by the restart
    @Test
    void aMessageCWhichTheMarkerWriteHeldInTheQueueIsReplayedAtTheRestart() throws Exception {
        MuSigTrade trade = makerWaitingForMessageC(Direction.SELL);
        trade.markDepositSigningStarted(1);
        MuSigTrade restored = restore(trade.toProto(false).toBuilder()
                .addQueuedTradeMessages(messageC(trade, "message-c", SIGNED_CLAIM_SIGNATURE).toValueProto(false))
                .build());

        assertTheRestartCompletesTheStep(restored);
    }

    // musigd answers a repeated request only if it is the same one, so the request is built from stored data: the agreed
    // rates and the stored burningman snapshot
    @ParameterizedTest(name = "maker {0}")
    @EnumSource(Direction.class)
    void theReplayAfterTheRestartSendsTheSameRequests(Direction makersDirection) throws Exception {
        MuSigTrade trade = makerWaitingForMessageC(makersDirection);
        trade.setAgreedFeeRates(new MuSigFeeRateNegotiation.Rates(1_200, 1_000));
        MuSigTrade restored = crashAfterMessageDLeft(trade, messageC(trade, "message-c", SIGNED_CLAIM_SIGNATURE));

        continueAfterRestart(restored);

        ArgumentCaptor<PartialSignaturesRequest> partial = ArgumentCaptor.forClass(PartialSignaturesRequest.class);
        verify(blockingStub, times(2)).getPartialSignatures(partial.capture());
        assertThat(partial.getAllValues().get(1)).isEqualTo(partial.getAllValues().get(0));
        ArgumentCaptor<DepositTxSignatureRequest> sign = ArgumentCaptor.forClass(DepositTxSignatureRequest.class);
        verify(blockingStub, times(2)).signDepositTx(sign.capture());
        assertThat(sign.getAllValues().get(1)).isEqualTo(sign.getAllValues().get(0));
    }

    // Both processes crashed and restarted. The answer of the daemon differs from its first one, and a taker whose daemon
    // signed for the first message D refuses one with other signatures
    @ParameterizedTest(name = "maker {0}")
    @EnumSource(Direction.class)
    void aReplayAnsweredByARestartedDaemonSendsTheFirstMessageDAgain(Direction makersDirection) throws Exception {
        MuSigTrade trade = makerWaitingForMessageC(makersDirection);
        MuSigTrade restored = crashAfterMessageDLeft(trade, messageC(trade, "message-c", SIGNED_CLAIM_SIGNATURE));
        SetupTradeMessage_D first = onlyMessageD();
        clearInvocations(networkService);
        answerGetPartialSignatures(answerAfterARestartOfTheDaemon(makersDirection));

        continueAfterRestart(restored);

        assertThat(restored.getTradeState()).isEqualTo(MAKER_CREATED_PARTIAL_SIGNATURES_AND_SIGNED_DEPOSIT_TX);
        SetupTradeMessage_D replayed = onlyMessageD();
        assertThat(replayed.getPartialSignatures().toProto(false)).isEqualTo(first.getPartialSignatures().toProto(false));
        assertThat(replayed.getDepositPsbt()).isEqualTo(first.getDepositPsbt());
        assertThat(restored.getMyself().toProto(false)).isEqualTo(trade.getMyself().toProto(false));
        assertThat(restored.getDepositTxId()).isEqualTo(DEPOSIT_TX_ID);
        assertTheOwnWarningTxReachesTheDaemon(restored, makersDirection);
    }

    // Without a crash of bisq2: the step is kept past the marker, as SignDepositTx failed, and its retry is answered by
    // a restarted daemon. A copy of message C which the network delivers again takes the same way
    @ParameterizedTest(name = "maker {0}, copy from the network {1}")
    @CsvSource({"BUY, false", "BUY, true", "SELL, false", "SELL, true"})
    void aKeptStepAnsweredByARestartedDaemonKeepsItsFirstAnswer(Direction makersDirection, boolean isCopy)
            throws Exception {
        MuSigTrade trade = makerWaitingForMessageC(makersDirection);
        MuSigProtocol protocol = createProtocol(trade);
        stubMarkerStep(trade);
        when(blockingStub.signDepositTx(any(DepositTxSignatureRequest.class)))
                .thenThrow(MusigdTestFailures.retryable())
                .thenReturn(depositPsbt());
        answerGetPartialSignatures(firstAnswer(makersDirection), answerAfterARestartOfTheDaemon(makersDirection));

        protocol.handle(messageC(trade, "message-c", SIGNED_CLAIM_SIGNATURE));
        assertThat(trade.getTradeState()).isEqualTo(MAKER_INITIALIZED_TRADE_AND_CREATED_NONCE_SHARES);
        assertThat(trade.isCommitted()).isTrue();

        if (isCopy) {
            protocol.handle(messageC(trade, "message-c", SIGNED_CLAIM_SIGNATURE));
        } else {
            protocol.continueTrade();
        }

        assertThat(trade.getTradeState()).isEqualTo(MAKER_CREATED_PARTIAL_SIGNATURES_AND_SIGNED_DEPOSIT_TX);
        assertThat(trade.getDepositTxId()).isEqualTo(DEPOSIT_TX_ID);
        assertThat(trade.getMyself().getMyPartialSignaturesMessage())
                .contains(bisq.trade.mu_sig.messages.grpc.PartialSignaturesMessage.fromProto(firstAnswer(makersDirection)));
        assertThat(onlyMessageD().getPartialSignatures()).isEqualTo(PartialSignatures.from(
                bisq.trade.mu_sig.messages.grpc.PartialSignaturesMessage.fromProto(firstAnswer(makersDirection)), makersDirection.isBuy()));
    }

    // A failed marker write was taken back, and the own answer of that attempt stays. The daemon is asked again and has
    // the same answer, here without the txids, as it restarted
    @ParameterizedTest(name = "maker {0}")
    @EnumSource(Direction.class)
    void anAnswerWhichIsKeptWithoutTheMarkerStaysToo(Direction makersDirection) throws Exception {
        MuSigTrade trade = makerWaitingForMessageC(makersDirection);
        trade.getMyself().setMyPartialSignaturesMessage(
                bisq.trade.mu_sig.messages.grpc.PartialSignaturesMessage.fromProto(firstAnswer(makersDirection)));
        answerGetPartialSignatures(answerAfterARestartOfTheDaemon(makersDirection));
        stubMarkerStep(trade);

        createProtocol(trade).handle(messageC(trade, "message-c", SIGNED_CLAIM_SIGNATURE));

        assertThat(trade.getTradeState()).isEqualTo(MAKER_CREATED_PARTIAL_SIGNATURES_AND_SIGNED_DEPOSIT_TX);
        assertThat(trade.getMyself().getMyPartialSignaturesMessage())
                .contains(bisq.trade.mu_sig.messages.grpc.PartialSignaturesMessage.fromProto(firstAnswer(makersDirection)));
        assertTheOwnWarningTxReachesTheDaemon(trade, makersDirection);
    }

    // Before the marker nothing is signed, so a daemon which answers with other signatures ends the setup
    @Test
    void beforeTheMarkerAnAnswerWhichDiffersFromTheKeptOneEndsTheSetup() throws Exception {
        MuSigTrade trade = makerWaitingForMessageC(Direction.SELL);
        trade.getMyself().setMyPartialSignaturesMessage(
                bisq.trade.mu_sig.messages.grpc.PartialSignaturesMessage.fromProto(firstAnswer(Direction.SELL)));
        answerGetPartialSignatures(firstAnswer(Direction.SELL).toBuilder()
                .setPeersClaimTxInputPartialSignature(OTHER_CLAIM_SIGNATURE)
                .build());
        stubMarkerStep(trade);

        createProtocol(trade).handle(messageC(trade, "message-c", SIGNED_CLAIM_SIGNATURE));

        assertThat(trade.getTradeState()).isEqualTo(FAILED);
        assertThat(trade.isCommitted()).isFalse();
        verify(blockingStub, never()).signDepositTx(any(DepositTxSignatureRequest.class));
        verify(networkService, never()).confidentialSend(any(SetupTradeMessage_D.class), any(), any());
    }

    // One daemon signs once for a message C. An answer with other data is not the daemon of the marker or a fault of it,
    // so the step ends before it changes or signs anything, and message C waits for the user
    @ParameterizedTest(name = "maker {0}, {1}, copy from the network {2}")
    @MethodSource("repeatedAnswersWhichDiffer")
    void aReplayAnsweredWithOtherDataKeepsMessageCAndAlerts(Direction makersDirection,
                                                            String field,
                                                            boolean isCopy) throws Exception {
        MuSigTrade trade = makerWaitingForMessageC(makersDirection);
        SetupTradeMessage_C messageC = messageC(trade, "message-c", SIGNED_CLAIM_SIGNATURE);
        MuSigTrade restored = crashAfterMessageDLeft(trade, messageC);
        bisq.trade.protobuf.Trade stored = restored.toProto(false);
        clearInvocations(blockingStub, networkService, tradeService);
        stubMarkerStep(restored);
        answerGetPartialSignatures(withOtherValue(firstAnswer(makersDirection), field));
        MuSigProtocol protocol = createProtocol(restored);

        if (isCopy) {
            protocol.handle(messageC);
        } else {
            protocol.continueTrade();
        }

        assertThat(restored.getTradeState()).isEqualTo(MAKER_INITIALIZED_TRADE_AND_CREATED_NONCE_SHARES);
        assertThat(restored.getEventQueue()).containsExactly(messageC);
        assertThat(restored.findDaemonProblem().orElseThrow().getDecision()).isEqualTo(MuSigStepDecision.ALERT);
        assertThat(restored.getMyself().toProto(false)).isEqualTo(MuSigTrade.fromProto(stored).getMyself().toProto(false));
        verify(tradeService, never()).persistDepositSigningMarker(any(), any(), any());
        verify(blockingStub, never()).signDepositTx(any(DepositTxSignatureRequest.class));
        verify(networkService, never()).confidentialSend(any(), any(), any());
    }

    private static Stream<Arguments> repeatedAnswersWhichDiffer() {
        List<String> ofBothRoles = List.of("peersWarningTxBuyerInputPartialSignature",
                "peersWarningTxSellerInputPartialSignature",
                "peersRedirectTxInputPartialSignature",
                "peersClaimTxInputPartialSignature",
                "swapTxOutputsHash",
                "contractualTxIds");
        List<String> ofTheSeller = List.of("swapTxInputPartialSignature", "swapTxInputSighash");
        return Stream.of(
                ofBothRoles.stream().map(field -> Arguments.of(Direction.BUY, field, false)),
                ofBothRoles.stream().map(field -> Arguments.of(Direction.SELL, field, false)),
                ofTheSeller.stream().map(field -> Arguments.of(Direction.SELL, field, false)),
                Stream.of(Arguments.of(Direction.BUY, "peersClaimTxInputPartialSignature", true),
                        Arguments.of(Direction.SELL, "peersClaimTxInputPartialSignature", true))
        ).flatMap(arguments -> arguments);
    }

    // A buyer's daemon which is past the release of its Swap Tx signature has it in each answer, and it never goes out
    // in message D
    @Test
    void theSwapTxFieldsOfABuyersRepeatedAnswerAreNeitherComparedNorTakenOver() throws Exception {
        MuSigTrade trade = makerWaitingForMessageC(Direction.BUY);
        MuSigTrade restored = crashAfterMessageDLeft(trade, messageC(trade, "message-c", SIGNED_CLAIM_SIGNATURE));
        clearInvocations(networkService);
        answerGetPartialSignatures(answerAfterARestartOfTheDaemon(Direction.BUY).toBuilder()
                .setSwapTxInputPartialSignature(ByteString.copyFrom(MuSigTestKeys.scalar(3)))
                .build());

        continueAfterRestart(restored);

        assertThat(restored.getMyself().toProto(false)).isEqualTo(trade.getMyself().toProto(false));
        assertNoSwapTxFields(onlyMessageD().getPartialSignatures());
    }

    // A store of a build without the write-ahead has the marker and no own answer. The answer of the daemon is taken
    // then, and message D of a buyer has none of the Swap Tx fields, as its first one
    @ParameterizedTest(name = "maker {0}")
    @EnumSource(Direction.class)
    void aMakerWithTheMarkerAndNoOwnAnswerTakesTheOneOfTheDaemon(Direction makersDirection) throws Exception {
        MuSigTrade trade = makerWaitingForMessageC(makersDirection);
        trade.markDepositSigningStarted(1);
        answerGetPartialSignatures(answerAfterARestartOfTheDaemon(makersDirection));
        stubMarkerStep(trade);

        createProtocol(trade).handle(messageC(trade, "message-c", SIGNED_CLAIM_SIGNATURE));

        assertThat(trade.getTradeState()).isEqualTo(MAKER_CREATED_PARTIAL_SIGNATURES_AND_SIGNED_DEPOSIT_TX);
        assertThat(trade.findOwnWarningTxId()).isEmpty();
        PartialSignatures sent = onlyMessageD().getPartialSignatures();
        if (makersDirection.isBuy()) {
            assertNoSwapTxFields(sent);
        } else {
            sent.verifySellersSwapTxHashes();
            assertThat(sent.getSwapTxInputPartialSignature()).isPresent();
        }
    }

    private static void assertNoSwapTxFields(PartialSignatures partialSignatures) {
        assertThat(partialSignatures.getSwapTxInputPartialSignature()).isEmpty();
        assertThat(partialSignatures.getSwapTxInputSighash()).isEmpty();
        assertThat(partialSignatures.getSwapTxOutputsHash()).isEmpty();
    }

    // The taker's earlier message C waits in the queue, as the wallet was not synced. The marker belongs to the message
    // of the step which signs, so the restart must not find the earlier one, which the daemon refuses then. Repeated, as
    // the order of a queue with both would be that of their hashes
    @Test
    void aKeptMessageCWithOtherContentIsReplacedByTheOneWhichIsSigned() throws Exception {
        stubDaemonWhichSignedForTheOneMessage();
        for (int i = 0; i < 16; i++) {
            MuSigTrade trade = makerWaitingForMessageC(Direction.SELL);
            MuSigProtocol protocol = createProtocol(trade);
            doThrow(new MuSigWalletNotSyncedException("wallet syncs")).doNothing()
                    .when(tradeService).verifyWalletSyncedForSetup(trade);
            SetupTradeMessage_C kept = messageC(trade, "kept-" + i, OTHER_CLAIM_SIGNATURE);
            protocol.handle(kept);
            assertThat(trade.getEventQueue()).containsExactly(kept);
            stubMarkerStep(trade);
            SetupTradeMessage_C signed = messageC(trade, "signed-" + i, SIGNED_CLAIM_SIGNATURE);

            protocol.handle(signed);

            assertThat(trade.getTradeState()).isEqualTo(MAKER_CREATED_PARTIAL_SIGNATURES_AND_SIGNED_DEPOSIT_TX);
            assertThat(trade.getEventQueue()).isEmpty();
            MuSigTrade restored = restore(onDisk.get());
            assertThat(restored.getEventQueue()).containsExactly(signed);
            assertTheRestartCompletesTheStep(restored);
        }
    }

    // From the marker on the daemon may have signed for the queued message C. Another one of the taker must not take
    // its place in the queue, also one which differs only in the signatures, which GetPartialSignatures does not read
    @Test
    void fromTheMarkerOnAnotherMessageCIsDroppedAndTheQueuedOneStays() throws Exception {
        MuSigTrade trade = makerWaitingForMessageC(Direction.SELL);
        SetupTradeMessage_C signed = messageC(trade, "signed", SIGNED_CLAIM_SIGNATURE);
        MuSigTrade restored = crashAfterMessageDLeft(trade, signed);
        stubDaemonWhichSignedForTheOneMessage();
        stubMarkerStep(restored);
        clearInvocations(blockingStub, networkService);
        MuSigProtocol protocol = createProtocol(restored);

        protocol.handle(messageC(restored, "other", OTHER_CLAIM_SIGNATURE));

        assertThat(restored.getEventQueue()).containsExactly(signed);
        assertThat(restored.findDaemonProblem()).isEmpty();
        verifyNoInteractions(blockingStub, networkService);
        assertTheRestartCompletesTheStep(restored);
    }

    // A maker with the marker and an empty queue, as a build without the write-ahead left it, takes a message C
    @Test
    void aMakerWithTheMarkerAndNoQueuedMessageCTakesOne() throws Exception {
        MuSigTrade trade = makerWaitingForMessageC(Direction.SELL);
        trade.markDepositSigningStarted(1);
        stubMarkerStep(trade);

        createProtocol(trade).handle(messageC(trade, "message-c", SIGNED_CLAIM_SIGNATURE));

        assertThat(trade.getTradeState()).isEqualTo(MAKER_CREATED_PARTIAL_SIGNATURES_AND_SIGNED_DEPOSIT_TX);
    }

    // Nothing is written ahead before the marker step, and the handler does it through the guard of the step
    @Test
    void theHandlerWritesAheadOnlyInTheMarkerStep() throws Exception {
        MuSigTrade trade = makerWaitingForMessageC(Direction.SELL);
        MuSigProtocol protocol = createProtocol(trade);
        List<String> found = new ArrayList<>();
        doAnswer(invocation -> {
            MuSigStepGuard guard = invocation.getArgument(1);
            Runnable writeAhead = invocation.getArgument(2);
            found.add("before: " + describeWriteAhead(trade));
            guard.runIfCurrent(() -> {
                writeAhead.run();
                found.add("after: " + describeWriteAhead(trade));
                trade.markDepositSigningStarted(1);
            });
            return null;
        }).when(tradeService).persistDepositSigningMarker(eq(trade), any(), any());

        protocol.handle(messageC(trade, "message-c", SIGNED_CLAIM_SIGNATURE));

        assertThat(found).containsExactly("before: queue 0, txids false", "after: queue 1, txids true");
        assertThat(trade.getTradeState()).isEqualTo(MAKER_CREATED_PARTIAL_SIGNATURES_AND_SIGNED_DEPOSIT_TX);
        assertThat(trade.getEventQueue()).isEmpty();
    }

    private static String describeWriteAhead(MuSigTrade trade) {
        return "queue " + trade.getEventQueue().size() + ", txids " + trade.findOwnWarningTxId().isPresent();
    }

    // Outside of its action the guard refuses, so that no other thread can end the trade between the check and the queue
    @Test
    void theGuardQueuesTheEventOfAStepOnlyInItsAction() throws Exception {
        MuSigTrade trade = makerWaitingForMessageC(Direction.SELL);
        MuSigProtocol protocol = createProtocol(trade);
        AtomicReference<Throwable> outside = new AtomicReference<>();
        doAnswer(invocation -> {
            MuSigStepGuard guard = invocation.getArgument(1);
            try {
                guard.queueStepEvent();
            } catch (IllegalStateException e) {
                outside.set(e);
            }
            assertThat(trade.getEventQueue()).isEmpty();
            throw new MuSigWalletNotSyncedException("wallet syncs");
        }).when(tradeService).persistDepositSigningMarker(eq(trade), any(), any());

        protocol.handle(messageC(trade, "message-c", SIGNED_CLAIM_SIGNATURE));

        assertThat(outside.get()).isInstanceOf(IllegalStateException.class);
        verify(blockingStub, never()).signDepositTx(any(DepositTxSignatureRequest.class));
    }

    // Without a protocol there is no queue. A write-ahead which silently kept nothing would leave a marker without its
    // message C
    @Test
    void aHandlerWithoutAProtocolCannotQueueItsEvent() {
        assertThatThrownBy(MuSigStepGuard.UNGUARDED::queueStepEvent).isInstanceOf(IllegalStateException.class);
    }

    // The pinned store of the marker write is one which a restart completes
    @ParameterizedTest(name = "{0}")
    @EnumSource(value = MuSigPersistedForms.Role.class,
            names = {"MuSigBuyerAsMakerProtocol", "MuSigSellerAsMakerProtocol"})
    void thePinnedStoreOfTheMarkerWriteCompletesTheStepAtTheRestart(MuSigPersistedForms.Role role) throws Exception {
        MuSigTrade restored = restore(MuSigPersistedForms.readWriteAheadFixture(role));
        bisq.trade.mu_sig.messages.grpc.PartialSignaturesMessage kept = restored.getMyself().getMyPartialSignaturesMessage().orElseThrow();
        PartialSignaturesMessage.Builder answer = kept.toProto(false).toBuilder().clearContractualTxIds();
        if (restored.isBuyer()) {
            assertNoSwapTxFields(PartialSignatures.from(kept, false));
            answer.setSwapTxInputSighash(ByteString.copyFrom(MuSigTestKeys.hash(1)));
        }
        answerGetPartialSignatures(answer.build());

        assertTheRestartCompletesTheStep(restored);

        assertThat(restored.findOwnWarningTxId()).isPresent();
        assertThat(restored.getMyself().getMyPartialSignaturesMessage()).contains(kept);
        assertThat(onlyMessageD().getPartialSignatures()).isEqualTo(PartialSignatures.from(kept, restored.isBuyer()));
        assertThat(restored.getDepositTxId()).isEqualTo(MuSigTestPsbts.TX_ID);
    }

    // A replay which fails keeps message C, for a failure of the daemon as for a local one
    @Test
    void aFailedReplayKeepsMessageCInTheQueue() throws Exception {
        MuSigTrade trade = makerWaitingForMessageC(Direction.SELL);
        SetupTradeMessage_C messageC = messageC(trade, "message-c", SIGNED_CLAIM_SIGNATURE);
        MuSigTrade restored = crashAfterMessageDLeft(trade, messageC);
        when(blockingStub.getPartialSignatures(any(PartialSignaturesRequest.class)))
                .thenThrow(MusigdTestFailures.retryable())
                .thenReturn(answerAfterARestartOfTheDaemon(Direction.SELL));
        when(blockingStub.signDepositTx(any(DepositTxSignatureRequest.class)))
                .thenReturn(DepositPsbt.getDefaultInstance())
                .thenReturn(depositPsbt());

        MuSigProtocol protocol = continueAfterRestart(restored);

        assertThat(restored.getEventQueue()).containsExactly(messageC);
        assertThat(restored.findDaemonProblem().orElseThrow().getDecision()).isEqualTo(MuSigStepDecision.RETRY);

        protocol.continueTrade();

        assertThat(restored.getEventQueue()).containsExactly(messageC);
        assertThat(restored.findDaemonProblem().orElseThrow().getDecision()).isEqualTo(MuSigStepDecision.ALERT);

        protocol.continueTrade();

        assertThat(restored.getTradeState()).isEqualTo(MAKER_CREATED_PARTIAL_SIGNATURES_AND_SIGNED_DEPOSIT_TX);
        assertThat(restored.findOwnWarningTxId()).contains(SELLERS_WARNING_TX_ID);
    }

    // Returns the trade which a restart reads from the store of the marker write
    private MuSigTrade crashAfterMessageDLeft(MuSigTrade trade, SetupTradeMessage_C messageC) throws Exception {
        stubMarkerStep(trade);
        createProtocol(trade).handle(messageC);
        assertThat(trade.getTradeState()).isEqualTo(MAKER_CREATED_PARTIAL_SIGNATURES_AND_SIGNED_DEPOSIT_TX);
        verify(networkService, times(1)).confidentialSend(any(SetupTradeMessage_D.class), any(), any());
        return restore(onDisk.get());
    }

    private void assertTheRestartCompletesTheStep(MuSigTrade restored) {
        clearInvocations(blockingStub, networkService);

        continueAfterRestart(restored);

        assertThat(restored.getTradeState()).isEqualTo(MAKER_CREATED_PARTIAL_SIGNATURES_AND_SIGNED_DEPOSIT_TX);
        assertThat(restored.getEventQueue()).isEmpty();
        assertThat(restored.getMyself().getMyDepositPsbt()).isPresent();
        assertThat(restored.getPeer().getPeersPartialSignatures()).isPresent();
        assertThat(restored.getPeer().getPeersNonceShares()).isPresent();
        verify(networkService, times(1)).confidentialSend(any(SetupTradeMessage_D.class), any(), any());
    }

    private MuSigProtocol continueAfterRestart(MuSigTrade restored) {
        stubMarkerStep(restored);
        MuSigProtocol protocol = createProtocol(restored);
        protocol.continueTrade();
        return protocol;
    }

    // The trade once its DepositTx confirmed, at the first tip of its own Warning Tx
    private void assertTheOwnWarningTxReachesTheDaemon(MuSigTrade trade, Direction makersDirection) throws Exception {
        MuSigTrade confirmed = restore(trade.toProto(false).toBuilder().setState(DEPOSIT_TX_CONFIRMED.name()).build());
        confirmed.setDepositTxStatus(new MuSigDepositTxStatus(DEPOSIT_TX_ID, 5, 104));
        assertThat(confirmed.findOwnWarningTxId()).contains(ownWarningTxId(makersDirection));

        createProtocol(confirmed).handle(new PublishOwnWarningTxEvent());

        verify(blockingStub).publishWarningTx(any(PublishWarningTxRequest.class));
    }

    private static String ownWarningTxId(Direction makersDirection) {
        return makersDirection.isBuy() ? BUYERS_WARNING_TX_ID : SELLERS_WARNING_TX_ID;
    }

    // The marker step, then the completed write
    private void stubMarkerStep(MuSigTrade trade) {
        doAnswer(invocation -> {
            MuSigMarkerStepStub.writeAheadAndSetMarker(invocation);
            onDisk.set(trade.toProto(false));
            return null;
        }).when(tradeService).persistDepositSigningMarker(eq(trade), any(), any());
    }

    // musigd refuses SignDepositTx with other peer values than the stored ones
    private void stubDaemonWhichSignedForTheOneMessage() {
        doAnswer(invocation -> {
            DepositTxSignatureRequest request = invocation.getArgument(0);
            if (!request.getPeersPartialSignatures().getPeersClaimTxInputPartialSignature()
                    .equals(SIGNED_CLAIM_SIGNATURE)) {
                throw MusigdTestFailures.failure(Status.Code.ALREADY_EXISTS, Reason.REASON_CONFLICTING_REPLAY,
                        Outcome.OUTCOME_NOT_APPLIED_PERMANENT);
            }
            return depositPsbt();
        }).when(blockingStub).signDepositTx(any(DepositTxSignatureRequest.class));
    }

    private MuSigProtocol createProtocol(MuSigTrade trade) {
        return trade.isBuyer()
                ? new MuSigBuyerAsMakerProtocol(serviceProvider, trade)
                : new MuSigSellerAsMakerProtocol(serviceProvider, trade);
    }

    // The daemon answers the first GetPartialSignatures of the trade, unless the test replaces the answer
    private MuSigTrade makerWaitingForMessageC(Direction makersDirection) throws Exception {
        answerGetPartialSignatures(firstAnswer(makersDirection));
        bisq.trade.protobuf.Trade.Builder stored = MuSigTestTrades.createTradeWithFixedKeys(makersDirection, true)
                .toProto(false).toBuilder()
                .setState(MAKER_INITIALIZED_TRADE_AND_CREATED_NONCE_SHARES.name());
        // Within SETUP_TTL, so that a step which is kept before the marker does not end the setup
        stored.getContractBuilder().setTakeOfferDate(System.currentTimeMillis());
        MuSigTrade trade = restore(stored.build());
        trade.getMyself().setMyNonceSharesMessage(
                NonceSharesMessage.fromProto(MuSigMakerSetupPathTest.nonceSharesMessage()));
        return trade;
    }

    private static MuSigTrade restore(bisq.trade.protobuf.Trade stored) throws Exception {
        MuSigTrade restored = MuSigTrade.fromProto(stored);
        // As the trade service does when it creates the protocol of the trade
        restored.setProtocolVersion(restored.getContract().getTradeProtocolVersion());
        return restored;
    }

    // A buyer as taker redacts its Swap Tx signature, a seller sends it with the hashes of its Swap Tx
    private static SetupTradeMessage_C messageC(MuSigTrade trade, String messageId, ByteString claimSignature)
            throws Exception {
        ByteString scalar = ByteString.copyFrom(MuSigTestKeys.scalar(1));
        bisq.trade.protobuf.PartialSignatures.Builder partialSignatures =
                bisq.trade.protobuf.PartialSignatures.newBuilder()
                        .setPeersWarningTxBuyerInputPartialSignature(scalar)
                        .setPeersWarningTxSellerInputPartialSignature(scalar)
                        .setPeersRedirectTxInputPartialSignature(scalar)
                        .setPeersClaimTxInputPartialSignature(claimSignature);
        if (trade.isBuyer()) {
            partialSignatures.setSwapTxInputPartialSignature(scalar)
                    .setSwapTxInputSighash(ByteString.copyFrom(MuSigTestKeys.hash(1)))
                    .setSwapTxOutputsHash(ByteString.copyFrom(MuSigTestKeys.hash(2)));
        }
        return new SetupTradeMessage_C(messageId,
                trade.getId(),
                MuSigProtocol.VERSION,
                trade.getPeer().getNetworkId(),
                trade.getMyself().getNetworkId(),
                NonceShares.from(NonceSharesMessage.fromProto(MuSigMakerSetupPathTest.nonceSharesMessage())),
                PartialSignatures.fromProto(partialSignatures.build()));
    }

    private void answerGetPartialSignatures(PartialSignaturesMessage first, PartialSignaturesMessage... next) {
        when(blockingStub.getPartialSignatures(any(PartialSignaturesRequest.class))).thenReturn(first, next);
    }

    private SetupTradeMessage_D onlyMessageD() {
        ArgumentCaptor<EnvelopePayloadMessage> message = ArgumentCaptor.forClass(EnvelopePayloadMessage.class);
        verify(networkService, times(1)).confidentialSend(message.capture(), any(), any());
        return (SetupTradeMessage_D) message.getValue();
    }

    // musigd gives the Swap Tx signature of the setup and the hashes of the Swap Tx to the seller only, and the
    // contractual txids only while the trade is in Init
    private static PartialSignaturesMessage firstAnswer(Direction makersDirection) {
        ByteString scalar = ByteString.copyFrom(MuSigTestKeys.scalar(1));
        PartialSignaturesMessage.Builder answer = PartialSignaturesMessage.newBuilder()
                .setPeersWarningTxBuyerInputPartialSignature(scalar)
                .setPeersWarningTxSellerInputPartialSignature(scalar)
                .setPeersRedirectTxInputPartialSignature(scalar)
                .setPeersClaimTxInputPartialSignature(scalar)
                .setContractualTxIds(bisq.trade.protobuf.ContractualTxIds.newBuilder()
                        .setDepositTxId(DEPOSIT_TX_ID)
                        .setBuyersWarningTxId(BUYERS_WARNING_TX_ID)
                        .setSellersWarningTxId(SELLERS_WARNING_TX_ID)
                        .setBuyersRedirectTxId("04".repeat(32))
                        .setSellersRedirectTxId("05".repeat(32)));
        if (makersDirection.isSell()) {
            answer.setSwapTxInputPartialSignature(ByteString.copyFrom(MuSigTestKeys.scalar(3)))
                    .setSwapTxInputSighash(ByteString.copyFrom(MuSigTestKeys.hash(3)))
                    .setSwapTxOutputsHash(ByteString.copyFrom(MuSigTestKeys.hash(4)));
        }
        return answer.build();
    }

    // The trade is in Deposit and the stored responses are gone: no contractual txids, and a buyer has the sighash of
    // the seller's message C since its SignDepositTx
    private static PartialSignaturesMessage answerAfterARestartOfTheDaemon(Direction makersDirection) {
        PartialSignaturesMessage.Builder answer = firstAnswer(makersDirection).toBuilder().clearContractualTxIds();
        if (makersDirection.isBuy()) {
            answer.setSwapTxInputSighash(ByteString.copyFrom(MuSigTestKeys.hash(1)));
        }
        return answer.build();
    }

    private static PartialSignaturesMessage withOtherValue(PartialSignaturesMessage answer, String field) {
        PartialSignaturesMessage.Builder builder = answer.toBuilder();
        switch (field) {
            case "contractualTxIds" -> builder.getContractualTxIdsBuilder().setSellersWarningTxId("09".repeat(32));
            case "swapTxInputSighash", "swapTxOutputsHash" ->
                    builder.setField(PartialSignaturesMessage.getDescriptor().findFieldByName(field),
                            ByteString.copyFrom(MuSigTestKeys.hash(9)));
            default -> builder.setField(PartialSignaturesMessage.getDescriptor().findFieldByName(field),
                    OTHER_CLAIM_SIGNATURE);
        }
        return builder.build();
    }

    private static DepositPsbt depositPsbt() {
        return DepositPsbt.newBuilder()
                .setDepositPsbt(ByteString.copyFrom(MuSigTestPsbts.psbt()))
                .build();
    }
}

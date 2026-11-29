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

import bisq.account.accounts.AccountPayload;
import bisq.account.accounts.fiat.NationalBankAccountPayload;
import bisq.chat.ChatService;
import bisq.chat.mu_sig.open_trades.MuSigOpenTradeChannel;
import bisq.chat.mu_sig.open_trades.MuSigOpenTradeChannelService;
import bisq.common.bitcoin.BitcoinNetwork;
import bisq.common.data.ByteArray;
import bisq.common.observable.Observable;
import bisq.common.proto.UnresolvableProtobufException;
import bisq.network.NetworkService;
import bisq.network.SendMessageResult;
import bisq.network.identity.NetworkId;
import bisq.network.p2p.message.EnvelopePayloadMessage;
import bisq.offer.Direction;
import bisq.offer.OfferService;
import bisq.offer.mu_sig.MuSigOffer;
import bisq.offer.mu_sig.MuSigOfferService;
import bisq.settings.SettingsService;
import bisq.trade.ServiceProvider;
import bisq.trade.mu_sig.MuSigCustomPayoutPartyData;
import bisq.trade.mu_sig.MuSigDepositTxStatus;
import bisq.trade.mu_sig.MuSigOwnWarningTxEligibility;
import bisq.trade.mu_sig.MuSigTestKeys;
import bisq.trade.mu_sig.MuSigTestTrades;
import bisq.trade.mu_sig.MuSigTimelocks;
import bisq.trade.mu_sig.MuSigTrade;
import bisq.trade.mu_sig.MuSigTradeService;
import bisq.trade.mu_sig.PeerCustomPayoutPsbt;
import bisq.trade.mu_sig.events.blockchain.DepositTxConfirmedEvent;
import bisq.trade.mu_sig.events.buyer.PaymentInitiatedEvent;
import bisq.trade.mu_sig.events.mediation.MediationResultAcceptedEvent;
import bisq.trade.mu_sig.events.seller.PaymentReceiptConfirmedEvent;
import bisq.trade.mu_sig.events.warning_path.MuSigWarningPathEvent;
import bisq.trade.mu_sig.events.warning_path.OwnRedirectClosedEvent;
import bisq.trade.mu_sig.events.warning_path.OwnWarningTxPostedEvent;
import bisq.trade.mu_sig.events.warning_path.PeersRedirectClosedEvent;
import bisq.trade.mu_sig.events.warning_path.PeersWarningTxSeenEvent;
import bisq.trade.mu_sig.messages.grpc.CloseTradeResponse;
import bisq.trade.mu_sig.messages.grpc.DepositPsbt;
import bisq.trade.mu_sig.messages.network.CooperativeClosureMessage_G;
import bisq.trade.mu_sig.messages.network.PaymentInitiatedMessage_E;
import bisq.trade.mu_sig.messages.network.PaymentReceivedMessage_F;
import bisq.trade.mu_sig.messages.network.SendAccountPayloadAndDepositTxMessage;
import bisq.trade.mu_sig.messages.network.SendAccountPayloadMessage;
import bisq.trade.mu_sig.messages.network.mu_sig_data.PartialSignatures;
import bisq.trade.mu_sig.messages.network.mu_sig_data.SwapTxSignature;
import bisq.trade.protobuf.CloseTradeRequest;
import bisq.trade.protobuf.MusigGrpc;
import bisq.trade.protobuf.PartialSignaturesRequest;
import bisq.trade.protobuf.SwapTxSignatureRequest;
import bisq.trade.protocol.messages.TradeMessage;
import bisq.user.UserService;
import bisq.user.banned.BannedUserService;
import com.google.protobuf.ByteString;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;

import java.util.EnumSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.atLeast;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * deposit-confirmation.md rules 8 and 9: the exchange of the payment account data around the confirmation of the
 * DepositTx. The taker moves to DEPOSIT_TX_CONFIRMED on its own confirmation, so its own Warning Tx and the mediation
 * do not depend on a message of the maker, and it takes the maker's account data later in every open state from
 * there on. The payment steps stay refused while the data is missing.
 */
class MuSigAccountPayloadExchangeTest {
    // Regtest warning lock W 5: a Warning Tx is valid from tip depositHeight + W - 1
    private static final int DEPOSIT_HEIGHT = 100;
    private static final String DEPOSIT_TX_ID = "4d".repeat(32);
    private static final byte[] TAKERS_DEPOSIT_PSBT = {1, 2, 3};
    // The states in which the taker sends its deposit message again (deposit-confirmation.md rule 8c)
    private static final Set<MuSigTradeState> TAKERS_STATES_OF_THE_COPY = EnumSet.of(
            MuSigTradeState.DEPOSIT_TX_CONFIRMED,
            MuSigTradeState.CUSTOM_PAYOUT_SIGNED,
            MuSigTradeState.OWN_WARNING_TX_POSTED,
            MuSigTradeState.PEERS_WARNING_TX_SEEN);

    private MuSigTradeService tradeService;
    private MusigGrpc.MusigBlockingStub blockingStub;
    private ServiceProvider serviceProvider;
    private NetworkService networkService;
    private MuSigOpenTradeChannelService openTradeChannelService;
    private final Observable<Boolean> closeMyOfferWhenTaken = new Observable<>(false);

    @BeforeEach
    void setUp() {
        tradeService = mock(MuSigTradeService.class);
        blockingStub = mock(MusigGrpc.MusigBlockingStub.class);
        serviceProvider = mock(ServiceProvider.class);
        networkService = mock(NetworkService.class);
        UserService userService = mock(UserService.class);
        ChatService chatService = mock(ChatService.class);
        openTradeChannelService = mock(MuSigOpenTradeChannelService.class);
        when(serviceProvider.getMuSigTradeService()).thenReturn(tradeService);
        when(tradeService.getMusigBlockingStub()).thenReturn(blockingStub);
        when(serviceProvider.getNetworkService()).thenReturn(networkService);
        when(serviceProvider.getUserService()).thenReturn(userService);
        when(userService.getBannedUserService()).thenReturn(mock(BannedUserService.class));
        when(serviceProvider.getChatService()).thenReturn(chatService);
        when(chatService.getMuSigOpenTradeChannelService()).thenReturn(openTradeChannelService);
        when(openTradeChannelService.findChannelByTradeId(any())).thenReturn(Optional.empty());
        when(networkService.confidentialSend(any(), any(), any()))
                .thenReturn(CompletableFuture.completedFuture(new SendMessageResult()));
        SettingsService settingsService = mock(SettingsService.class);
        when(serviceProvider.getSettingsService()).thenReturn(settingsService);
        when(settingsService.getCloseMyOfferWhenTaken()).thenReturn(closeMyOfferWhenTaken);
    }

    // --- The taker without the maker's account data ---

    // BT-65: the confirmed DepositTx ends the deposit timeout, so a taker which waited for the maker's message would
    // have no deadline and no exit of its own. With the confirmation alone it reaches the state of its own Warning Tx,
    // which becomes eligible at the end of the warning lock, as for any trade
    @ParameterizedTest(name = "buyer {0}")
    @ValueSource(booleans = {true, false})
    void aConfirmedDepositWithoutTheMakersAccountDataMovesTheTakerToItsWarningExit(boolean isBuyer)
            throws UnresolvableProtobufException {
        Fixture fixture = new Fixture(isBuyer);
        MuSigTrade trade = fixture.takersTrade(MuSigTradeState.TAKER_SIGNED_AND_PUBLISHED_DEPOSIT_TX);
        MuSigProtocol protocol = takersProtocol(trade);

        protocol.handle(new DepositTxConfirmedEvent());

        assertThat(trade.getTradeState()).isEqualTo(MuSigTradeState.DEPOSIT_TX_CONFIRMED);
        assertThat(trade.getPeer().getAccountPayload()).isEmpty();
        assertThat(trade.getEventQueue()).isEmpty();
        int firstWarningTip = MuSigTimelocks.of(BitcoinNetwork.REGTEST).firstWarningTip(DEPOSIT_HEIGHT);
        assertThat(firstWarningTip).as("after the deposit block").isGreaterThan(DEPOSIT_HEIGHT);
        trade.setDepositTxStatus(snapshotAtTip(firstWarningTip - 1));
        assertThat(MuSigOwnWarningTxEligibility.check(trade, Optional.of(BitcoinNetwork.REGTEST)).blocker())
                .contains(MuSigOwnWarningTxEligibility.Blocker.WARNING_LOCK_NOT_ENDED);
        trade.setDepositTxStatus(snapshotAtTip(firstWarningTip));
        assertThat(MuSigOwnWarningTxEligibility.check(trade, Optional.of(BitcoinNetwork.REGTEST)).isEligible())
                .isTrue();
    }

    // The payment needs the seller's account data: the handler refuses the step before it calls musigd, also for a
    // caller which passes the trade service's check (MuSigTradeService.paymentInitiated)
    @Test
    void theBuyerAsTakerPaysOnlyOnceTheSellersAccountDataArrived() throws UnresolvableProtobufException {
        Fixture fixture = new Fixture(true);
        MuSigTrade trade = fixture.takersTrade(MuSigTradeState.TAKER_SIGNED_AND_PUBLISHED_DEPOSIT_TX);
        MuSigProtocol protocol = takersProtocol(trade);
        protocol.handle(new DepositTxConfirmedEvent());

        protocol.handle(new PaymentInitiatedEvent());

        assertThat(trade.getTradeState()).isEqualTo(MuSigTradeState.DEPOSIT_TX_CONFIRMED);
        assertThat(trade.getEventQueue()).isEmpty();
        verify(blockingStub, never()).getPartialSignatures(any(PartialSignaturesRequest.class));
        verify(networkService, never()).confidentialSend(any(), any(), any());

        SendAccountPayloadMessage message = fixture.makersAccountPayloadMessage("payload-1");
        protocol.handle(message);
        assertThat(trade.getTradeState()).isEqualTo(MuSigTradeState.DEPOSIT_TX_CONFIRMED);
        assertThat(trade.getPeer().getAccountPayload()).containsSame(message.getAccountPayload());

        stubPaymentRelease();
        protocol.handle(new PaymentInitiatedEvent());
        assertThat(trade.getTradeState()).isEqualTo(MuSigTradeState.BUYER_INITIATED_PAYMENT);
    }

    // The buyer's message E can come before the maker's account data. The seller as taker then waits in
    // SELLER_RECEIVED_INITIATED_PAYMENT_MESSAGE and cannot confirm the receipt, as it cannot check who paid. The
    // handler refuses the receipt before SignSwapTx, which would release the seller's key share, also for a caller
    // which passes the trade service's check (MuSigTradeService.paymentReceiptConfirmed)
    @Test
    void theSellerAsTakerConfirmsTheReceiptOnlyOnceTheBuyersAccountDataArrived() throws UnresolvableProtobufException {
        Fixture fixture = new Fixture(false);
        MuSigTrade trade = fixture.takersTrade(MuSigTradeState.TAKER_SIGNED_AND_PUBLISHED_DEPOSIT_TX);
        trade.getPeer().setPeersPartialSignatures(redactedPartialSignatures());
        MuSigProtocol protocol = takersProtocol(trade);
        protocol.handle(new DepositTxConfirmedEvent());
        when(blockingStub.signSwapTx(any(SwapTxSignatureRequest.class)))
                .thenReturn(bisq.trade.protobuf.SwapTxSignatureResponse.getDefaultInstance());

        protocol.handle(fixture.paymentInitiatedMessage());
        assertThat(trade.getTradeState()).isEqualTo(MuSigTradeState.SELLER_RECEIVED_INITIATED_PAYMENT_MESSAGE);
        // The handler of message E calls SignSwapTx without the release; from here on only the receipt may call it,
        // with an answer which would let the step complete
        clearInvocations(blockingStub);
        when(blockingStub.signSwapTx(any(SwapTxSignatureRequest.class)))
                .thenReturn(bisq.trade.protobuf.SwapTxSignatureResponse.newBuilder()
                        .setPeerOutputPrvKeyShare(ByteString.copyFrom(MuSigTestKeys.scalar(4)))
                        .build());

        protocol.handle(new PaymentReceiptConfirmedEvent());
        assertThat(trade.getTradeState()).isEqualTo(MuSigTradeState.SELLER_RECEIVED_INITIATED_PAYMENT_MESSAGE);
        assertThat(trade.getMyself().getMySwapTxSignatureResponse()).isEmpty();
        verify(blockingStub, never()).signSwapTx(any(SwapTxSignatureRequest.class));
        verify(networkService, never()).confidentialSend(any(), any(), any());

        protocol.handle(fixture.makersAccountPayloadMessage("payload-1"));
        assertThat(trade.getPeer().getAccountPayload()).contains(fixture.makersAccount);

        protocol.handle(new PaymentReceiptConfirmedEvent());
        assertThat(trade.getTradeState()).isEqualTo(MuSigTradeState.SELLER_CONFIRMED_PAYMENT_RECEIPT);
    }

    // --- The late account data ---

    // In every open state from the confirmation on, so that a taker on the Warning path or after a mediation still
    // gets the data which a mediator or an arbitrator asks for. The source states come from the state enum, so a new
    // state cannot be missed. Each role also gets the states of the other role, which it cannot reach, so that the
    // table holds for every state of the set; their names say so
    @ParameterizedTest(name = "{0}")
    @MethodSource("statesAfterTheConfirmation")
    void theMakersLateAccountDataIsStoredInEveryOpenStateAfterTheConfirmation(String description,
                                                                              boolean isBuyer,
                                                                              MuSigTradeState state)
            throws UnresolvableProtobufException {
        Fixture fixture = new Fixture(isBuyer);
        MuSigTrade trade = fixture.takersTrade(state);
        MuSigProtocol protocol = takersProtocol(trade);
        SendAccountPayloadMessage message = fixture.makersAccountPayloadMessage("payload-1");

        protocol.handle(message);

        assertThat(trade.getTradeState()).isEqualTo(state);
        assertThat(trade.getPeer().getAccountPayload()).containsSame(message.getAccountPayload());
        assertThat(trade.getEventQueue()).isEmpty();
    }

    // A copy of the maker's data, for example of a resume, can reach the taker after its trade closed and the account
    // data was removed (closed-trades.md rule 13g). A final state takes no message, so nothing is stored again
    @ParameterizedTest(name = "{0}")
    @MethodSource("takersFinalStates")
    void theMakersAccountDataAfterTheTradeClosedIsNotStored(String description, MuSigTradeState state)
            throws UnresolvableProtobufException {
        Fixture fixture = new Fixture(true);
        MuSigTrade trade = fixture.takersTrade(state);
        trade.getPeer().setAccountPayload(fixture.makersAccount);
        trade.getPeer().redactAccountPayload();

        takersProtocol(trade).handle(fixture.makersAccountPayloadMessage("payload-1"));

        assertThat(trade.getTradeState()).isEqualTo(state);
        assertThat(trade.getPeer().getAccountPayload()).isEmpty();
        assertThat(trade.getEventQueue()).isEmpty();
    }

    static Stream<Arguments> takersFinalStates() {
        return Stream.of(MuSigTradeState.values())
                .filter(MuSigTradeState::isFinalState)
                .map(state -> Arguments.of("taker in " + state.name(), state));
    }

    static Stream<Arguments> statesAfterTheConfirmation() {
        return Stream.of(true, false).flatMap(isBuyer -> Stream.of(MuSigTradeState.values())
                .filter(MuSigTradeState::isAfterDepositConfirmation)
                .map(state -> Arguments.of((isBuyer ? "buyer" : "seller") + " as taker in " + state.name()
                        + (isReachableByTheRole(state, isBuyer) ? "" : " (not reachable for this role)"), isBuyer,
                        state)));
    }

    // A state named for the other role, such as SELLER_RECEIVED_INITIATED_PAYMENT_MESSAGE for the buyer
    private static boolean isReachableByTheRole(MuSigTradeState state, boolean isBuyer) {
        return !state.name().startsWith(isBuyer ? "SELLER_" : "BUYER_");
    }

    // The maker sends its data again after a restart, so a copy must change nothing: the first payload stays
    @ParameterizedTest(name = "buyer {0}")
    @ValueSource(booleans = {true, false})
    void aCopyOfTheMakersAccountDataChangesNothing(boolean isBuyer) throws UnresolvableProtobufException {
        Fixture fixture = new Fixture(isBuyer);
        MuSigTrade trade = fixture.takersTrade(MuSigTradeState.DEPOSIT_TX_CONFIRMED);
        MuSigProtocol protocol = takersProtocol(trade);
        SendAccountPayloadMessage first = fixture.makersAccountPayloadMessage("payload-1");
        protocol.handle(first);

        protocol.handle(fixture.makersAccountPayloadMessage("payload-2"));

        assertThat(trade.getTradeState()).isEqualTo(MuSigTradeState.DEPOSIT_TX_CONFIRMED);
        assertThat(trade.getPeer().getAccountPayload()).containsSame(first.getAccountPayload());
        assertThat(trade.getEventQueue()).isEmpty();
    }

    // The data must match the maker's salted hash in the contract. Past the commit point a refused message is dropped
    // and the trade goes on, so a valid message can still follow
    @Test
    void lateAccountDataWhichDoesNotMatchTheContractIsDropped() throws UnresolvableProtobufException {
        Fixture fixture = new Fixture(true);
        MuSigTrade trade = fixture.takersTrade(MuSigTradeState.DEPOSIT_TX_CONFIRMED);
        MuSigProtocol protocol = takersProtocol(trade);

        protocol.handle(fixture.accountPayloadMessage("payload-1", MuSigTestTrades.TAKERS_ACCOUNT));

        assertThat(trade.getTradeState()).isEqualTo(MuSigTradeState.DEPOSIT_TX_CONFIRMED);
        assertThat(trade.getPeer().getAccountPayload()).isEmpty();
        assertThat(trade.getEventQueue()).isEmpty();

        protocol.handle(fixture.makersAccountPayloadMessage("payload-2"));
        assertThat(trade.getPeer().getAccountPayload()).contains(fixture.makersAccount);
    }

    // The data which comes before the confirmation, as from a maker which sent it on the taker's message, takes the
    // transition of the setup as before
    @ParameterizedTest(name = "buyer {0}")
    @ValueSource(booleans = {true, false})
    void accountDataBeforeTheConfirmationKeepsTheSetupPath(boolean isBuyer) throws UnresolvableProtobufException {
        Fixture fixture = new Fixture(isBuyer);
        MuSigTrade trade = fixture.takersTrade(MuSigTradeState.TAKER_SIGNED_AND_PUBLISHED_DEPOSIT_TX);
        MuSigProtocol protocol = takersProtocol(trade);

        protocol.handle(fixture.makersAccountPayloadMessage("payload-1"));
        assertThat(trade.getTradeState()).isEqualTo(MuSigTradeState.TAKER_RECEIVED_ACCOUNT_PAYLOAD);

        protocol.handle(new DepositTxConfirmedEvent());
        assertThat(trade.getTradeState()).isEqualTo(MuSigTradeState.DEPOSIT_TX_CONFIRMED);
        assertThat(trade.getPeer().getAccountPayload()).contains(fixture.makersAccount);
    }

    // A taker whose publish is kept has not sent its own message yet, so the confirmation waits for the publish
    // (deposit-confirmation.md rule 13: the queued confirmation applies after the kept step)
    @Test
    void aConfirmationBeforeThePublishWaitsForIt() throws UnresolvableProtobufException {
        Fixture fixture = new Fixture(true);
        MuSigTrade trade = fixture.takersTrade(MuSigTradeState.TAKER_SIGNED_DEPOSIT_TX);
        MuSigProtocol protocol = takersProtocol(trade);

        protocol.handle(new DepositTxConfirmedEvent());

        assertThat(trade.getTradeState()).isEqualTo(MuSigTradeState.TAKER_SIGNED_DEPOSIT_TX);
        assertThat(trade.getEventQueue()).singleElement().isInstanceOf(DepositTxConfirmedEvent.class);
    }

    // The account data which arrives after a restart of the taker in the confirmed state is stored as well
    @Test
    void theMakersAccountDataAfterARestartIsStored() throws UnresolvableProtobufException {
        Fixture fixture = new Fixture(true);
        MuSigTrade trade = fixture.takersTrade(MuSigTradeState.TAKER_SIGNED_AND_PUBLISHED_DEPOSIT_TX);
        takersProtocol(trade).handle(new DepositTxConfirmedEvent());
        MuSigTrade restored = restore(trade);
        MuSigProtocol restoredProtocol = takersProtocol(restored);

        restoredProtocol.handle(fixture.makersAccountPayloadMessage("payload-1"));

        assertThat(restored.getTradeState()).isEqualTo(MuSigTradeState.DEPOSIT_TX_CONFIRMED);
        assertThat(restored.getPeer().getAccountPayload()).contains(fixture.makersAccount);
    }

    // queued-trade-messages.md, "State and event queue of one write": a write can store TAKER_RECEIVED_ACCOUNT_PAYLOAD
    // with the applied message still queued. After a restart the confirmation applies that stale copy through the
    // late handler, which keeps the stored data and the state
    @ParameterizedTest(name = "buyer {0}")
    @ValueSource(booleans = {true, false})
    void aStaleQueuedCopyAfterARestartChangesNothing(boolean isBuyer) throws UnresolvableProtobufException {
        Fixture fixture = new Fixture(isBuyer);
        SendAccountPayloadMessage applied = fixture.makersAccountPayloadMessage("payload-1");
        MuSigTrade stored = fixture.storedTakersTrade(MuSigTradeState.TAKER_RECEIVED_ACCOUNT_PAYLOAD, true, applied);
        AccountPayload<?> storedAccountPayload = stored.getPeer().getAccountPayload().orElseThrow();
        MuSigProtocol protocol = takersProtocol(stored);

        protocol.handle(new DepositTxConfirmedEvent());

        assertThat(stored.getTradeState()).isEqualTo(MuSigTradeState.DEPOSIT_TX_CONFIRMED);
        assertThat(stored.getPeer().getAccountPayload()).containsSame(storedAccountPayload);
        assertThat(stored.getEventQueue()).isEmpty();
    }

    // The other write order: the state with the queued message but without the data which its handler set. The
    // late handler stores the data then
    @ParameterizedTest(name = "buyer {0}")
    @ValueSource(booleans = {true, false})
    void aStaleQueuedCopyWithoutTheStoredDataStoresIt(boolean isBuyer) throws UnresolvableProtobufException {
        Fixture fixture = new Fixture(isBuyer);
        MuSigTrade stored = fixture.storedTakersTrade(MuSigTradeState.TAKER_RECEIVED_ACCOUNT_PAYLOAD, false,
                fixture.makersAccountPayloadMessage("payload-1"));
        MuSigProtocol protocol = takersProtocol(stored);

        protocol.handle(new DepositTxConfirmedEvent());

        assertThat(stored.getTradeState()).isEqualTo(MuSigTradeState.DEPOSIT_TX_CONFIRMED);
        assertThat(stored.getPeer().getAccountPayload()).contains(fixture.makersAccount);
        assertThat(stored.getEventQueue()).isEmpty();
    }

    // --- The maker's account data ---

    // --- The maker without the taker's message ---

    // The confirmed DepositTx ends the deposit timeout, so a maker which waited for the taker's message would have no
    // deadline and no exit of its own when the taker withholds the message. Its own confirmation alone moves it to the
    // state of its own Warning Tx, which becomes eligible at the end of the warning lock, as for any trade. It sends
    // no account data, as it holds none of the taker's (deposit-confirmation.md rules 8 and 8a), and only the trade
    // log line
    @ParameterizedTest(name = "buyer {0}")
    @ValueSource(booleans = {true, false})
    void aConfirmedDepositWithoutTheTakersMessageMovesTheMakerToItsWarningExit(boolean isMakerBuyer)
            throws UnresolvableProtobufException {
        Fixture fixture = new Fixture(!isMakerBuyer);
        MuSigTrade trade = fixture.makersTrade(MuSigTradeState.MAKER_CREATED_PARTIAL_SIGNATURES_AND_SIGNED_DEPOSIT_TX);
        MuSigOpenTradeChannel channel = mock(MuSigOpenTradeChannel.class);
        when(openTradeChannelService.findChannelByTradeId(trade.getId())).thenReturn(Optional.of(channel));
        MuSigProtocol protocol = makersProtocol(trade);

        protocol.handle(new DepositTxConfirmedEvent());

        assertThat(trade.getTradeState()).isEqualTo(MuSigTradeState.DEPOSIT_TX_CONFIRMED);
        assertThat(trade.getPeer().getAccountPayload()).isEmpty();
        assertThat(trade.getEventQueue()).isEmpty();
        assertThat(sentAccountPayloadMessages()).isEmpty();
        verify(networkService, never()).confidentialSend(any(), any(), any());
        verifyNoInteractions(blockingStub);
        ArgumentCaptor<String> logMessage = ArgumentCaptor.forClass(String.class);
        verify(openTradeChannelService, times(1)).sendTradeLogMessage(logMessage.capture(), any());
        assertThat(logMessage.getValue()).startsWith("Maker saw the deposit transaction confirmed")
                .doesNotContain("sends account payload");
        int firstWarningTip = MuSigTimelocks.of(BitcoinNetwork.REGTEST).firstWarningTip(DEPOSIT_HEIGHT);
        trade.setDepositTxStatus(snapshotAtTip(firstWarningTip - 1));
        assertThat(MuSigOwnWarningTxEligibility.check(trade, Optional.of(BitcoinNetwork.REGTEST)).blocker())
                .contains(MuSigOwnWarningTxEligibility.Blocker.WARNING_LOCK_NOT_ENDED);
        trade.setDepositTxStatus(snapshotAtTip(firstWarningTip));
        assertThat(MuSigOwnWarningTxEligibility.check(trade, Optional.of(BitcoinNetwork.REGTEST)).isEligible())
                .isTrue();
    }

    // A maker without the taker's account data never sends its own, whatever moved it on: neither its confirmation
    // nor the resend of rule 8a with a current confirmed snapshot, so that a taker which withholds its message gets
    // nothing of the maker
    @ParameterizedTest(name = "buyer {0}")
    @ValueSource(booleans = {true, false})
    void aMakerMovedOnByItsConfirmationAloneNeverSendsItsAccountData(boolean isMakerBuyer)
            throws UnresolvableProtobufException {
        Fixture fixture = new Fixture(!isMakerBuyer);
        MuSigTrade trade = fixture.makersTrade(MuSigTradeState.MAKER_CREATED_PARTIAL_SIGNATURES_AND_SIGNED_DEPOSIT_TX);
        MuSigProtocol protocol = makersProtocol(withConfirmedSnapshot(trade));
        protocol.handle(new DepositTxConfirmedEvent());

        for (int i = 0; i < 3; i++) {
            protocol.handle(new DepositTxConfirmedEvent());
            assertThat(protocol.resendMakersAccountPayload()).isFalse();
        }

        assertThat(trade.getTradeState()).isEqualTo(MuSigTradeState.DEPOSIT_TX_CONFIRMED);
        assertThat(sentAccountPayloadMessages()).isEmpty();
    }

    // The maker's taken offer goes when the trade is sure to go on: with the taker's message in the setup, or with
    // the maker's confirmation when that comes first. Once in both orders and in the table of each maker; the late
    // store never removes it
    @ParameterizedTest(name = "maker buyer {0}, confirmation first {1}")
    @CsvSource({"true, true", "true, false", "false, true", "false, false"})
    void theMakersOfferIsRemovedOnceInBothOrders(boolean isMakerBuyer, boolean isConfirmationFirst)
            throws UnresolvableProtobufException {
        MuSigOfferService muSigOfferService = stubOfferRemoval();
        Fixture fixture = new Fixture(!isMakerBuyer);
        MuSigTrade trade = fixture.makersTrade(MuSigTradeState.MAKER_CREATED_PARTIAL_SIGNATURES_AND_SIGNED_DEPOSIT_TX);
        MuSigProtocol protocol = makersProtocol(trade);
        verify(muSigOfferService, never()).removeOffer(any(MuSigOffer.class));

        if (isConfirmationFirst) {
            protocol.handle(new DepositTxConfirmedEvent());
            verify(muSigOfferService, times(1)).removeOffer(any(MuSigOffer.class));
            protocol.handle(fixture.takersDepositTxMessage());
        } else {
            protocol.handle(fixture.takersDepositTxMessage());
            verify(muSigOfferService, times(1)).removeOffer(any(MuSigOffer.class));
            protocol.handle(new DepositTxConfirmedEvent());
        }
        protocol.handle(fixture.takersDepositTxMessage("copy", MuSigTestTrades.TAKERS_ACCOUNT));

        assertThat(trade.getTradeState()).isEqualTo(MuSigTradeState.DEPOSIT_TX_CONFIRMED);
        assertThat(trade.getPeer().getAccountPayload()).contains(MuSigTestTrades.TAKERS_ACCOUNT);
        verify(muSigOfferService, times(1)).removeOffer(any(MuSigOffer.class));
    }

    // The setting is the user's: without it the confirmation leaves the offer alone
    @Test
    void theMakersConfirmationKeepsTheOfferWithoutTheSetting() throws UnresolvableProtobufException {
        MuSigOfferService muSigOfferService = stubOfferRemoval();
        closeMyOfferWhenTaken.set(false);
        Fixture fixture = new Fixture(true);
        MuSigTrade trade = fixture.makersTrade(MuSigTradeState.MAKER_CREATED_PARTIAL_SIGNATURES_AND_SIGNED_DEPOSIT_TX);

        makersProtocol(trade).handle(new DepositTxConfirmedEvent());

        assertThat(trade.getTradeState()).isEqualTo(MuSigTradeState.DEPOSIT_TX_CONFIRMED);
        verify(muSigOfferService, never()).removeOffer(any(MuSigOffer.class));
    }

    // deposit-confirmation.md rule 8b: in every open state from the confirmation on, the maker stores the taker's
    // account data which the contract's hash checks, and nothing else of the message: the DepositTx bytes, which no
    // code reads, stay out, the offer stays as it is, the state stays, no daemon is called and no trade message is
    // sent. The trade service is told, so that it sends the maker's own data under rule 8a
    @ParameterizedTest(name = "{0}")
    @MethodSource("makersStatesAfterTheConfirmation")
    void theTakersLateMessageIsStoredInEveryOpenStateAfterTheConfirmation(String description, boolean isMakerBuyer,
                                                                         MuSigTradeState state)
            throws UnresolvableProtobufException {
        MuSigOfferService muSigOfferService = stubOfferRemoval();
        Fixture fixture = new Fixture(!isMakerBuyer);
        MuSigTrade trade = fixture.storedMakersTrade(state, false);
        MuSigProtocol protocol = makersProtocol(trade);

        protocol.handle(fixture.takersDepositTxMessage());

        assertThat(trade.getTradeState()).isEqualTo(state);
        assertThat(trade.getPeer().getAccountPayload()).contains(MuSigTestTrades.TAKERS_ACCOUNT);
        assertThat(trade.getPeer().getDepositTx()).isEmpty();
        assertThat(trade.getEventQueue()).isEmpty();
        assertThat(trade.findDaemonProblem()).isEmpty();
        assertThat(restore(trade).getPeer().getAccountPayload()).contains(MuSigTestTrades.TAKERS_ACCOUNT);
        verify(muSigOfferService, never()).removeOffer(any(MuSigOffer.class));
        verify(networkService, never()).confidentialSend(any(), any(), any());
        verifyNoInteractions(blockingStub);
    }

    // A message whose account data does not match the contract is dropped after the confirmation as well: nothing is
    // stored or queued and the trade does not fail
    @ParameterizedTest(name = "buyer {0}")
    @ValueSource(booleans = {true, false})
    void theTakersLateMessageWithOtherDataThanTheContractHoldsIsDropped(boolean isMakerBuyer)
            throws UnresolvableProtobufException {
        Fixture fixture = new Fixture(!isMakerBuyer);
        MuSigTrade trade = fixture.makersTrade(MuSigTradeState.MAKER_CREATED_PARTIAL_SIGNATURES_AND_SIGNED_DEPOSIT_TX);
        MuSigProtocol protocol = makersProtocol(trade);
        protocol.handle(new DepositTxConfirmedEvent());

        protocol.handle(fixture.takersDepositTxMessage("other-data", MuSigTestTrades.MAKERS_ACCOUNT));

        assertThat(trade.getTradeState()).isEqualTo(MuSigTradeState.DEPOSIT_TX_CONFIRMED);
        assertThat(trade.getPeer().getAccountPayload()).isEmpty();
        assertThat(trade.getEventQueue()).isEmpty();
        assertThat(trade.findDaemonProblem()).isEmpty();
    }

    // The trade log names the late store once. The log goes to the peer too, and a peer can send any number of copies,
    // so a copy is verified and ignored without a line, in each open state from the confirmation on
    @ParameterizedTest(name = "{0}")
    @MethodSource("makersStatesAfterTheConfirmation")
    void aCopyOfTheTakersLateMessageKeepsTheFirstDataAndStaysSilent(String description, boolean isMakerBuyer,
                                                                    MuSigTradeState state)
            throws UnresolvableProtobufException {
        Fixture fixture = new Fixture(!isMakerBuyer);
        MuSigTrade trade = fixture.storedMakersTrade(state, false);
        MuSigOpenTradeChannel channel = mock(MuSigOpenTradeChannel.class);
        when(openTradeChannelService.findChannelByTradeId(trade.getId())).thenReturn(Optional.of(channel));
        MuSigProtocol protocol = makersProtocol(trade);
        protocol.handle(fixture.takersDepositTxMessage());
        verify(openTradeChannelService, times(1)).sendTradeLogMessage(any(), any());
        AccountPayload<?> stored = trade.getPeer().getAccountPayload().orElseThrow();

        for (int i = 0; i < 5; i++) {
            protocol.handle(fixture.takersDepositTxMessage("copy-" + i, MuSigTestTrades.TAKERS_ACCOUNT));
        }

        assertThat(trade.getTradeState()).isEqualTo(state);
        assertThat(trade.getPeer().getAccountPayload()).containsSame(stored);
        assertThat(trade.getEventQueue()).isEmpty();
        verify(openTradeChannelService, times(1)).sendTradeLogMessage(any(), any());
        verify(networkService, never()).confidentialSend(any(), any(), any());
        verifyNoInteractions(blockingStub);
    }

    // A buyer as maker which moved on without the seller's account data cannot pay: the handler refuses the step
    // before it calls musigd. Once the late message stored the data, the payment goes through
    @Test
    void theBuyerAsMakerWithoutTheSellersAccountDataPaysOnlyOnceTheLateMessageArrived()
            throws UnresolvableProtobufException {
        Fixture fixture = new Fixture(false);
        MuSigTrade trade = fixture.makersTrade(MuSigTradeState.MAKER_CREATED_PARTIAL_SIGNATURES_AND_SIGNED_DEPOSIT_TX);
        MuSigProtocol protocol = makersProtocol(trade);
        protocol.handle(new DepositTxConfirmedEvent());

        protocol.handle(new PaymentInitiatedEvent());

        assertThat(trade.getTradeState()).isEqualTo(MuSigTradeState.DEPOSIT_TX_CONFIRMED);
        assertThat(trade.getEventQueue()).isEmpty();
        verify(blockingStub, never()).getPartialSignatures(any(PartialSignaturesRequest.class));
        verify(networkService, never()).confidentialSend(any(), any(), any());

        protocol.handle(fixture.takersDepositTxMessage());
        assertThat(trade.getPeer().getAccountPayload()).contains(MuSigTestTrades.TAKERS_ACCOUNT);
        stubPaymentRelease();
        protocol.handle(new PaymentInitiatedEvent());
        assertThat(trade.getTradeState()).isEqualTo(MuSigTradeState.BUYER_INITIATED_PAYMENT);
    }

    // A buyer as taker which withheld its message can still send message E to a seller as maker which moved on by its
    // confirmation. The seller then waits in SELLER_RECEIVED_INITIATED_PAYMENT_MESSAGE and cannot confirm the receipt,
    // as it cannot check who paid: the handler refuses the receipt before SignSwapTx, which would release the seller's
    // key share. The late message then lets the receipt go through
    @Test
    void theSellerAsMakerConfirmsTheReceiptOnlyOnceTheBuyersLateMessageArrived() throws UnresolvableProtobufException {
        Fixture fixture = new Fixture(true);
        MuSigTrade trade = fixture.makersTrade(MuSigTradeState.MAKER_CREATED_PARTIAL_SIGNATURES_AND_SIGNED_DEPOSIT_TX);
        trade.getPeer().setPeersPartialSignatures(redactedPartialSignatures());
        MuSigProtocol protocol = makersProtocol(trade);
        protocol.handle(new DepositTxConfirmedEvent());
        when(blockingStub.signSwapTx(any(SwapTxSignatureRequest.class)))
                .thenReturn(bisq.trade.protobuf.SwapTxSignatureResponse.getDefaultInstance());

        protocol.handle(fixture.takersPaymentInitiatedMessage());
        assertThat(trade.getTradeState()).isEqualTo(MuSigTradeState.SELLER_RECEIVED_INITIATED_PAYMENT_MESSAGE);
        // The handler of message E calls SignSwapTx without the release; from here on only the receipt may call it,
        // with an answer which would let the step complete
        verify(blockingStub).signSwapTx(argThat(request -> !request.getSellerReadyToRelease()));
        clearInvocations(blockingStub);
        when(blockingStub.signSwapTx(any(SwapTxSignatureRequest.class)))
                .thenReturn(bisq.trade.protobuf.SwapTxSignatureResponse.newBuilder()
                        .setPeerOutputPrvKeyShare(ByteString.copyFrom(MuSigTestKeys.scalar(4)))
                        .build());

        protocol.handle(new PaymentReceiptConfirmedEvent());
        assertThat(trade.getTradeState()).isEqualTo(MuSigTradeState.SELLER_RECEIVED_INITIATED_PAYMENT_MESSAGE);
        assertThat(trade.getMyself().getMySwapTxSignatureResponse()).isEmpty();
        verify(blockingStub, never()).signSwapTx(any(SwapTxSignatureRequest.class));
        verify(networkService, never()).confidentialSend(any(), any(), any());
        // The refused receipt is dropped, not kept: a kept one would release the key share by itself once the data
        // arrives, without a new confirmation of the user
        assertThat(trade.getEventQueue()).isEmpty();
        assertThat(trade.findDaemonProblem()).isEmpty();

        protocol.handle(fixture.takersDepositTxMessage());
        assertThat(trade.getPeer().getAccountPayload()).contains(MuSigTestTrades.TAKERS_ACCOUNT);
        assertThat(trade.getTradeState()).isEqualTo(MuSigTradeState.SELLER_RECEIVED_INITIATED_PAYMENT_MESSAGE);
        verify(blockingStub, never()).signSwapTx(any(SwapTxSignatureRequest.class));

        protocol.handle(new PaymentReceiptConfirmedEvent());
        assertThat(trade.getTradeState()).isEqualTo(MuSigTradeState.SELLER_CONFIRMED_PAYMENT_RECEIPT);
        verify(blockingStub).signSwapTx(argThat(SwapTxSignatureRequest::getSellerReadyToRelease));
    }

    // A maker which moved on by its confirmation has no taker's message among its processed events and no DepositTx
    // bytes of the taker. Once the late message stored the taker's data, it pays or confirms the receipt and closes
    // the trade cooperatively, as a maker which got the message in its setup
    @ParameterizedTest(name = "maker buyer {0}")
    @ValueSource(booleans = {true, false})
    void aMakerMovedOnByItsConfirmationClosesCooperativelyOnceTheLateMessageArrived(boolean isMakerBuyer)
            throws UnresolvableProtobufException {
        Fixture fixture = new Fixture(!isMakerBuyer);
        MuSigTrade trade = fixture.makersTrade(MuSigTradeState.MAKER_CREATED_PARTIAL_SIGNATURES_AND_SIGNED_DEPOSIT_TX);
        trade.getPeer().setPeersPartialSignatures(redactedPartialSignatures());
        MuSigProtocol protocol = makersProtocol(trade);
        protocol.handle(new DepositTxConfirmedEvent());
        protocol.handle(fixture.takersDepositTxMessage());
        assertThat(trade.getTradeState()).isEqualTo(MuSigTradeState.DEPOSIT_TX_CONFIRMED);
        assertThat(trade.getPeer().getAccountPayload()).contains(MuSigTestTrades.TAKERS_ACCOUNT);
        assertThat(trade.getProcessedEventTypes())
                .doesNotContain(SendAccountPayloadAndDepositTxMessage.class.getName());
        doReturn(new CloseTradeResponse(Optional.of(MuSigTestKeys.scalar(9)), Optional.empty(), Optional.empty())
                .toProto(false)).when(blockingStub).closeTrade(any(CloseTradeRequest.class));

        if (isMakerBuyer) {
            stubPaymentRelease();
            protocol.handle(new PaymentInitiatedEvent());
            assertThat(trade.getTradeState()).isEqualTo(MuSigTradeState.BUYER_INITIATED_PAYMENT);
            protocol.handle(fixture.takersPaymentReceivedMessage());
            assertThat(trade.getTradeState()).isEqualTo(MuSigTradeState.BUYER_CLOSED_TRADE);
        } else {
            when(blockingStub.signSwapTx(any(SwapTxSignatureRequest.class)))
                    .thenReturn(bisq.trade.protobuf.SwapTxSignatureResponse.newBuilder()
                            .setPeerOutputPrvKeyShare(ByteString.copyFrom(MuSigTestKeys.scalar(4)))
                            .build());
            protocol.handle(fixture.takersPaymentInitiatedMessage());
            protocol.handle(new PaymentReceiptConfirmedEvent());
            assertThat(trade.getTradeState()).isEqualTo(MuSigTradeState.SELLER_CONFIRMED_PAYMENT_RECEIPT);
            protocol.handle(fixture.takersCooperativeClosureMessage());
            assertThat(trade.getTradeState()).isEqualTo(MuSigTradeState.SELLER_CLOSED_TRADE);
        }
        assertThat(trade.getEventQueue()).isEmpty();
        assertThat(trade.getPeer().getDepositTx()).isEmpty();
    }

    // A maker without the taker's message can settle by the mediation: the taker's custom payout PSBT which waited in
    // the queue applies with the maker's confirmation, and the maker's acceptance of the result signs its custom
    // payout and, with the taker's PSBT, closes the trade by it, without the taker's account data
    @ParameterizedTest(name = "{0}")
    @EnumSource(value = MuSigSettlementDriver.Role.class, names = {"BUYER_AS_MAKER", "SELLER_AS_MAKER"})
    void aMakerWithoutTheTakersMessageClosesByTheCustomPayoutOfTheMediation(MuSigSettlementDriver.Role role)
            throws UnresolvableProtobufException {
        MuSigSettlementDriver driver = new MuSigSettlementDriver();
        MuSigTrade trade = driver.newMediatedTrade(role,
                MuSigTradeState.MAKER_CREATED_PARTIAL_SIGNATURES_AND_SIGNED_DEPOSIT_TX);
        trade.getPeer().redactAccountPayload();
        MuSigProtocol protocol = driver.protocol(role, trade);
        protocol.handle(driver.peersCustomPayoutPsbtMessage(trade));
        assertThat(trade.getPeer().getCustomPayoutData()).isEmpty();

        protocol.handle(new DepositTxConfirmedEvent());

        assertThat(trade.getTradeState()).isEqualTo(MuSigTradeState.DEPOSIT_TX_CONFIRMED);
        assertThat(trade.getPeer().getCustomPayoutData()).isPresent();
        assertThat(trade.getEventQueue()).isEmpty();

        protocol.handle(new MediationResultAcceptedEvent());

        assertThat(trade.getTradeState()).isEqualTo(MuSigTradeState.CUSTOM_PAYOUT_CLOSED_TRADE);
        assertThat(trade.getMyself().getCustomPayoutData())
                .flatMap(MuSigCustomPayoutPartyData::getMyCustomCloseTradeResponse)
                .isPresent();
        assertThat(trade.getPeer().getAccountPayload()).isEmpty();
    }

    // The maker cannot check the DepositTx of the taker's message, so it sends its account data only at its own
    // confirmation of the DepositTx: a taker which sends a message with a DepositTx that never confirms gets no
    // account data (deposit-confirmation.md rule 8a)
    @ParameterizedTest(name = "buyer {0}")
    @ValueSource(booleans = {true, false})
    void theMakerSendsItsAccountDataOnlyAtItsConfirmation(boolean isMakerBuyer) throws UnresolvableProtobufException {
        Fixture fixture = new Fixture(!isMakerBuyer);
        MuSigTrade trade = fixture.makersTrade(MuSigTradeState.MAKER_CREATED_PARTIAL_SIGNATURES_AND_SIGNED_DEPOSIT_TX);
        MuSigProtocol protocol = makersProtocol(trade);

        protocol.handle(fixture.takersDepositTxMessage());

        assertThat(trade.getTradeState()).isEqualTo(MuSigTradeState.MAKER_RECEIVED_ACCOUNT_PAYLOAD_AND_DEPOSIT_TX);
        assertThat(trade.getPeer().getAccountPayload()).contains(MuSigTestTrades.TAKERS_ACCOUNT);
        assertThat(sentAccountPayloadMessages()).isEmpty();

        protocol.handle(new DepositTxConfirmedEvent());

        assertThat(trade.getTradeState()).isEqualTo(MuSigTradeState.DEPOSIT_TX_CONFIRMED);
        assertThat(sentAccountPayloadMessages()).singleElement().satisfies(message -> {
            assertThat(message.getAccountPayload()).isEqualTo(fixture.makersAccount);
            assertThat(message.getReceiver()).isEqualTo(trade.getPeer().getNetworkId());
        });
    }

    // The chain watch can report the confirmation before the taker's message arrives. The maker moves on with its
    // confirmation and sends nothing; the message then stores the taker's data, and the maker's own data goes out
    // under rule 8a, which the trade service runs right after the store
    @ParameterizedTest(name = "buyer {0}")
    @ValueSource(booleans = {true, false})
    void aConfirmationBeforeTheTakersMessageMovesTheMakerOnAndTheMessageThenStoresTheData(boolean isMakerBuyer)
            throws UnresolvableProtobufException {
        Fixture fixture = new Fixture(!isMakerBuyer);
        MuSigTrade trade = fixture.makersTrade(MuSigTradeState.MAKER_CREATED_PARTIAL_SIGNATURES_AND_SIGNED_DEPOSIT_TX);
        MuSigProtocol protocol = makersProtocol(withConfirmedSnapshot(trade));

        protocol.handle(new DepositTxConfirmedEvent());

        assertThat(trade.getTradeState()).isEqualTo(MuSigTradeState.DEPOSIT_TX_CONFIRMED);
        assertThat(sentAccountPayloadMessages()).isEmpty();

        protocol.handle(fixture.takersDepositTxMessage());

        assertThat(trade.getTradeState()).isEqualTo(MuSigTradeState.DEPOSIT_TX_CONFIRMED);
        assertThat(trade.getPeer().getAccountPayload()).contains(MuSigTestTrades.TAKERS_ACCOUNT);
        assertThat(trade.getEventQueue()).isEmpty();
        assertThat(sentAccountPayloadMessages()).isEmpty();
        assertThat(protocol.resendMakersAccountPayload()).isTrue();
        assertThat(sentAccountPayloadMessages()).singleElement()
                .satisfies(message -> assertThat(message.getAccountPayload()).isEqualTo(fixture.makersAccount));
    }

    // A restart between the taker's message and the confirmation loses nothing: the stored state waits for the
    // confirmation, which sends the data once
    @Test
    void aRestartBetweenTheTakersMessageAndTheConfirmationSendsTheDataOnce() throws UnresolvableProtobufException {
        Fixture fixture = new Fixture(true);
        MuSigTrade trade = fixture.makersTrade(MuSigTradeState.MAKER_CREATED_PARTIAL_SIGNATURES_AND_SIGNED_DEPOSIT_TX);
        makersProtocol(trade).handle(fixture.takersDepositTxMessage());
        assertThat(sentAccountPayloadMessages()).isEmpty();
        MuSigTrade restored = restore(trade);

        makersProtocol(restored).handle(new DepositTxConfirmedEvent());

        assertThat(restored.getTradeState()).isEqualTo(MuSigTradeState.DEPOSIT_TX_CONFIRMED);
        assertThat(sentAccountPayloadMessages()).hasSize(1);
    }

    // The chain watch reports every snapshot of the confirmed DepositTx; only the first confirmation sends
    @ParameterizedTest(name = "buyer {0}")
    @ValueSource(booleans = {true, false})
    void aSecondConfirmationSendsNothing(boolean isMakerBuyer) throws UnresolvableProtobufException {
        Fixture fixture = new Fixture(!isMakerBuyer);
        MuSigTrade trade = fixture.makersTrade(MuSigTradeState.MAKER_CREATED_PARTIAL_SIGNATURES_AND_SIGNED_DEPOSIT_TX);
        MuSigProtocol protocol = makersProtocol(trade);
        protocol.handle(fixture.takersDepositTxMessage());
        assertThat(sentAccountPayloadMessages()).isEmpty();
        protocol.handle(new DepositTxConfirmedEvent());
        assertThat(sentAccountPayloadMessages()).hasSize(1);

        protocol.handle(new DepositTxConfirmedEvent());

        assertThat(trade.getTradeState()).isEqualTo(MuSigTradeState.DEPOSIT_TX_CONFIRMED);
        assertThat(sentAccountPayloadMessages()).hasSize(1);
    }

    // A maker whose own account data is missing still moves on, so that its trade keeps the steps of the confirmed
    // state; it sends nothing
    @Test
    void aMakerWithoutItsOwnAccountDataMovesOnAndSendsNothing() throws UnresolvableProtobufException {
        Fixture fixture = new Fixture(true);
        MuSigTrade trade = fixture.makersTradeWithoutOwnAccountData(
                MuSigTradeState.MAKER_RECEIVED_ACCOUNT_PAYLOAD_AND_DEPOSIT_TX);

        makersProtocol(trade).handle(new DepositTxConfirmedEvent());

        assertThat(trade.getTradeState()).isEqualTo(MuSigTradeState.DEPOSIT_TX_CONFIRMED);
        assertThat(sentAccountPayloadMessages()).isEmpty();
    }

    // deposit-confirmation.md rule 8a: a trading restriction holds back the send, not the confirmation; the resume at
    // the lift of the restriction sends the data
    @Test
    void aTradingRestrictionHoldsBackTheMakersAccountDataButNotItsConfirmation()
            throws UnresolvableProtobufException {
        Fixture fixture = new Fixture(true);
        MuSigTrade trade = fixture.makersTrade(MuSigTradeState.MAKER_RECEIVED_ACCOUNT_PAYLOAD_AND_DEPOSIT_TX);
        MuSigProtocol protocol = makersProtocol(trade);
        when(tradeService.isTradeRestricted()).thenReturn(true);

        protocol.handle(new DepositTxConfirmedEvent());
        withConfirmedSnapshot(trade);
        assertThat(protocol.resendMakersAccountPayload()).isFalse();

        assertThat(trade.getTradeState()).isEqualTo(MuSigTradeState.DEPOSIT_TX_CONFIRMED);
        assertThat(sentAccountPayloadMessages()).isEmpty();

        when(tradeService.isTradeRestricted()).thenReturn(false);
        assertThat(protocol.resendMakersAccountPayload()).isTrue();
        assertThat(sentAccountPayloadMessages()).hasSize(1);
    }

    // The trade log, which both traders and the mediator read, names the send only when the data went out
    @ParameterizedTest(name = "own account data {0}")
    @ValueSource(booleans = {true, false})
    void theMakersTradeLogNamesTheSendOnlyWhenTheDataWentOut(boolean withOwnAccountData)
            throws UnresolvableProtobufException {
        Fixture fixture = new Fixture(true);
        MuSigTrade trade = withOwnAccountData
                ? fixture.makersTrade(MuSigTradeState.MAKER_RECEIVED_ACCOUNT_PAYLOAD_AND_DEPOSIT_TX)
                : fixture.makersTradeWithoutOwnAccountData(MuSigTradeState.MAKER_RECEIVED_ACCOUNT_PAYLOAD_AND_DEPOSIT_TX);
        MuSigOpenTradeChannel channel = mock(MuSigOpenTradeChannel.class);
        when(openTradeChannelService.findChannelByTradeId(trade.getId())).thenReturn(Optional.of(channel));

        makersProtocol(trade).handle(new DepositTxConfirmedEvent());

        ArgumentCaptor<String> logMessage = ArgumentCaptor.forClass(String.class);
        verify(openTradeChannelService).sendTradeLogMessage(logMessage.capture(), any());
        assertThat(logMessage.getValue()).startsWith("Maker saw the deposit transaction confirmed.");
        assertThat(logMessage.getValue().contains("Maker sends account payload to taker."))
                .isEqualTo(withOwnAccountData);
        assertThat(sentAccountPayloadMessages()).hasSize(withOwnAccountData ? 1 : 0);
    }

    // deposit-confirmation.md rule 8b: the Warning path can overtake the taker's message, for example when the maker
    // was offline while a Warning Tx confirmed. The maker then stores the taker's account data, which its answer to the
    // payment details request of the mediator or the arbitrator needs, and nothing else of the message: the Warning
    // path needs no deposit PSBT of the taker, and the offer of a disputed trade stays the user's decision
    @ParameterizedTest(name = "buyer {0}, {1}")
    @MethodSource("makersWarningStates")
    void theMakerOnTheWarningPathStoresTheTakersAccountDataAlone(boolean isMakerBuyer, MuSigWarningPathEvent warning)
            throws UnresolvableProtobufException {
        closeMyOfferWhenTaken.set(true);
        Fixture fixture = new Fixture(!isMakerBuyer);
        MuSigTrade trade = fixture.makersTrade(MuSigTradeState.MAKER_CREATED_PARTIAL_SIGNATURES_AND_SIGNED_DEPOSIT_TX);
        withConfirmedSnapshot(trade);
        MuSigProtocol protocol = makersProtocol(trade);
        protocol.handle(warning);
        assertThat(trade.getTradeState()).isEqualTo(warning.getTargetState());

        protocol.handle(fixture.takersDepositTxMessage());

        assertThat(trade.getTradeState()).isEqualTo(warning.getTargetState());
        assertThat(trade.getPeer().getAccountPayload()).contains(MuSigTestTrades.TAKERS_ACCOUNT);
        assertThat(trade.getPeer().getDepositTx()).isEmpty();
        assertThat(trade.getEventQueue()).isEmpty();
        assertThat(trade.findDaemonProblem()).isEmpty();
        assertThat(restore(trade).getPeer().getAccountPayload()).contains(MuSigTestTrades.TAKERS_ACCOUNT);
        verify(serviceProvider, never()).getOfferService();
        verify(networkService, never()).confidentialSend(any(), any(), any());
        verifyNoInteractions(blockingStub);
    }

    // The trade log names the store once. The log goes to the peer too, and a peer can send any number of copies
    @ParameterizedTest(name = "buyer {0}, {1}")
    @MethodSource("makersWarningStates")
    void aCopyOfTheTakersMessageOnTheWarningPathKeepsTheFirstDataAndStaysSilent(boolean isMakerBuyer,
                                                                                 MuSigWarningPathEvent warning)
            throws UnresolvableProtobufException {
        Fixture fixture = new Fixture(!isMakerBuyer);
        MuSigTrade trade = fixture.makersTradeOnTheWarningPath(warning);
        MuSigOpenTradeChannel channel = mock(MuSigOpenTradeChannel.class);
        when(openTradeChannelService.findChannelByTradeId(trade.getId())).thenReturn(Optional.of(channel));
        MuSigProtocol protocol = makersProtocol(trade);
        SendAccountPayloadAndDepositTxMessage first = fixture.takersDepositTxMessage();
        protocol.handle(first);
        verify(openTradeChannelService, times(1)).sendTradeLogMessage(any(), any());

        for (int i = 0; i < 20; i++) {
            protocol.handle(fixture.takersDepositTxMessage("copy-" + i, MuSigTestTrades.TAKERS_ACCOUNT));
        }

        assertThat(trade.getPeer().getAccountPayload()).containsSame(first.getAccountPayload());
        assertThat(trade.getEventQueue()).isEmpty();
        assertThat(trade.getTradeState()).isEqualTo(warning.getTargetState());
        verify(openTradeChannelService, times(1)).sendTradeLogMessage(any(), any());
    }

    // Data which does not match the salted hash in the contract is refused, and a valid message can still follow
    @ParameterizedTest(name = "buyer {0}, {1}")
    @MethodSource("makersWarningStates")
    void accountDataOfTheTakerOnTheWarningPathWhichDoesNotMatchTheContractIsDropped(boolean isMakerBuyer,
                                                                                     MuSigWarningPathEvent warning)
            throws UnresolvableProtobufException {
        Fixture fixture = new Fixture(!isMakerBuyer);
        MuSigTrade trade = fixture.makersTradeOnTheWarningPath(warning);
        MuSigProtocol protocol = makersProtocol(trade);

        protocol.handle(fixture.takersDepositTxMessage("other-data", MuSigTestTrades.MAKERS_ACCOUNT));

        assertThat(trade.getPeer().getAccountPayload()).isEmpty();
        assertThat(trade.getTradeState()).isEqualTo(warning.getTargetState());
        assertThat(trade.getEventQueue()).isEmpty();
        assertThat(trade.findDaemonProblem()).isEmpty();

        protocol.handle(fixture.takersDepositTxMessage());
        assertThat(trade.getPeer().getAccountPayload()).contains(MuSigTestTrades.TAKERS_ACCOUNT);
    }

    @ParameterizedTest(name = "buyer {0}, {1}")
    @MethodSource("makersWarningStates")
    void theTakersMessageOnTheWarningPathFromAnotherSenderIsDropped(boolean isMakerBuyer,
                                                                    MuSigWarningPathEvent warning)
            throws UnresolvableProtobufException {
        Fixture fixture = new Fixture(!isMakerBuyer);
        MuSigTrade trade = fixture.makersTradeOnTheWarningPath(warning);
        NetworkId myself = trade.getMyself().getNetworkId();

        makersProtocol(trade).handle(new SendAccountPayloadAndDepositTxMessage("foreign", trade.getId(),
                MuSigProtocol.VERSION, myself, myself, new ByteArray(new byte[]{1}),
                AccountPayload.fromProto(MuSigTestTrades.TAKERS_ACCOUNT.toProto(false))));

        assertThat(trade.getPeer().getAccountPayload()).isEmpty();
        assertThat(trade.getEventQueue()).isEmpty();
        assertThat(trade.findDaemonProblem()).isEmpty();
    }

    // The maker which took the message before the Warning path keeps what it stored, the bytes of the DepositTx
    // included
    @ParameterizedTest(name = "buyer {0}, {1}")
    @MethodSource("makersWarningStates")
    void aCopyAfterTheMessageOfTheSetupChangesNothingOnTheWarningPath(boolean isMakerBuyer,
                                                                      MuSigWarningPathEvent warning)
            throws UnresolvableProtobufException {
        Fixture fixture = new Fixture(!isMakerBuyer);
        MuSigTrade trade = fixture.makersTrade(MuSigTradeState.MAKER_CREATED_PARTIAL_SIGNATURES_AND_SIGNED_DEPOSIT_TX);
        MuSigProtocol protocol = makersProtocol(trade);
        SendAccountPayloadAndDepositTxMessage first = fixture.takersDepositTxMessage();
        protocol.handle(first);
        assertThat(trade.getTradeState())
                .isEqualTo(MuSigTradeState.MAKER_RECEIVED_ACCOUNT_PAYLOAD_AND_DEPOSIT_TX);
        protocol.handle(warning);
        assertThat(trade.getTradeState()).isEqualTo(warning.getTargetState());

        protocol.handle(new SendAccountPayloadAndDepositTxMessage("copy", trade.getId(), MuSigProtocol.VERSION,
                first.getSender(), first.getReceiver(), new ByteArray(new byte[]{2}),
                AccountPayload.fromProto(MuSigTestTrades.TAKERS_ACCOUNT.toProto(false))));

        assertThat(trade.getPeer().getAccountPayload()).containsSame(first.getAccountPayload());
        assertThat(trade.getPeer().getDepositTx()).containsSame(first.getDepositTx());
        assertThat(trade.getEventQueue()).isEmpty();
        assertThat(trade.getTradeState()).isEqualTo(warning.getTargetState());
    }

    // queued-trade-messages.md, "State and event queue of one write": a write can store
    // MAKER_RECEIVED_ACCOUNT_PAYLOAD_AND_DEPOSIT_TX with the applied message still queued, with or without the data
    // which its handler set. After a restart the Warning path applies the stale copy, which keeps the stored data or
    // stores it
    @ParameterizedTest(name = "buyer {0}, data stored {1}")
    @CsvSource({"true, true", "true, false", "false, true", "false, false"})
    void aStaleQueuedCopyOfTheTakersMessageLeavesTheDataStoredOnTheWarningPath(boolean isMakerBuyer,
                                                                               boolean isDataStored)
            throws UnresolvableProtobufException {
        Fixture fixture = new Fixture(!isMakerBuyer);
        MuSigTrade stored = fixture.storedMakersTrade(
                MuSigTradeState.MAKER_RECEIVED_ACCOUNT_PAYLOAD_AND_DEPOSIT_TX, isDataStored,
                fixture.takersDepositTxMessage());
        Optional<AccountPayload<?>> storedData = stored.getPeer().getAccountPayload();

        makersProtocol(stored).handle(new PeersWarningTxSeenEvent());

        assertThat(stored.getTradeState()).isEqualTo(MuSigTradeState.PEERS_WARNING_TX_SEEN);
        assertThat(stored.getPeer().getAccountPayload()).contains(MuSigTestTrades.TAKERS_ACCOUNT);
        if (isDataStored) {
            assertThat(stored.getPeer().getAccountPayload()).containsSame(storedData.orElseThrow());
        }
        assertThat(stored.getEventQueue()).isEmpty();
    }

    // An earlier build left the message in the queue of a trade on the Warning path. A run of the queue stores the data
    @ParameterizedTest(name = "buyer {0}, {1}")
    @MethodSource("makersWarningStates")
    void aMessageOfTheTakerWhichWaitsInTheQueueOnTheWarningPathIsStored(boolean isMakerBuyer,
                                                                        MuSigWarningPathEvent warning)
            throws UnresolvableProtobufException {
        Fixture fixture = new Fixture(!isMakerBuyer);
        MuSigTrade restored = fixture.makersTradeOnTheWarningPath(warning, fixture.takersDepositTxMessage());
        assertThat(restored.getEventQueue()).hasSize(1);

        makersProtocol(restored).continueTrade();

        assertThat(restored.getTradeState()).isEqualTo(warning.getTargetState());
        assertThat(restored.getPeer().getAccountPayload()).contains(MuSigTestTrades.TAKERS_ACCOUNT);
        assertThat(restored.getEventQueue()).isEmpty();
        verify(networkService, never()).confidentialSend(any(), any(), any());
    }

    // The closure of the Warning path keeps the stored data, also over a restart, and clears the queue. The maker
    // followed the Warning path from its setup, so its confirmation waits in the queue
    @ParameterizedTest(name = "buyer {0}, {1}")
    @MethodSource("makersWarningStates")
    void theAccountDataStoredOnTheWarningPathOutlastsItsClosure(boolean isMakerBuyer, MuSigWarningPathEvent warning)
            throws UnresolvableProtobufException {
        for (MuSigWarningPathEvent closure : List.of(new PeersRedirectClosedEvent(), new OwnRedirectClosedEvent())) {
            Fixture fixture = new Fixture(!isMakerBuyer);
            MuSigTrade trade = fixture.makersTrade(
                    MuSigTradeState.MAKER_CREATED_PARTIAL_SIGNATURES_AND_SIGNED_DEPOSIT_TX);
            MuSigProtocol protocol = makersProtocol(trade);
            protocol.handle(warning);
            protocol.handle(new DepositTxConfirmedEvent());
            protocol.handle(fixture.takersDepositTxMessage());
            assertThat(trade.getPeer().getAccountPayload()).contains(MuSigTestTrades.TAKERS_ACCOUNT);
            assertThat(trade.getEventQueue()).singleElement().isInstanceOf(DepositTxConfirmedEvent.class);

            protocol.handle(closure);

            assertThat(trade.getTradeState()).isEqualTo(closure.getTargetState());
            assertThat(trade.getEventQueue()).isEmpty();
            assertThat(restore(trade).getPeer().getAccountPayload()).contains(MuSigTestTrades.TAKERS_ACCOUNT);
        }
    }

    // deposit-confirmation.md rule 8a does not change on the Warning path: the store itself sends nothing, and the
    // maker sends its own data only through the resend, which the trade service runs right after the first store or at
    // a confirmed snapshot, in both cases only with a confirmed snapshot without a conflict while trading is not
    // restricted
    @ParameterizedTest(name = "buyer {0}, {1}")
    @MethodSource("makersWarningStates")
    void theMakerOnTheWarningPathSendsItsOwnDataOnlyUnderTheRuleOfTheResend(boolean isMakerBuyer,
                                                                            MuSigWarningPathEvent warning)
            throws UnresolvableProtobufException {
        Fixture fixture = new Fixture(!isMakerBuyer);
        MuSigTrade trade = fixture.makersTradeOnTheWarningPath(warning);
        MuSigProtocol protocol = makersProtocol(withConfirmedSnapshot(trade));
        assertThat(protocol.resendMakersAccountPayload()).as("without the taker's data").isFalse();

        protocol.handle(fixture.takersDepositTxMessage());
        assertThat(sentAccountPayloadMessages()).isEmpty();

        trade.setDepositTxStatus(new MuSigDepositTxStatus(DEPOSIT_TX_ID, 0, DEPOSIT_HEIGHT));
        assertThat(protocol.resendMakersAccountPayload()).as("unconfirmed").isFalse();
        trade.setDepositTxStatus(new MuSigDepositTxStatus(DEPOSIT_TX_ID, 1, DEPOSIT_HEIGHT, List.of(), true));
        assertThat(protocol.resendMakersAccountPayload()).as("conflicted").isFalse();
        withConfirmedSnapshot(trade);
        when(tradeService.isTradeRestricted()).thenReturn(true);
        assertThat(protocol.resendMakersAccountPayload()).as("restricted").isFalse();
        assertThat(sentAccountPayloadMessages()).isEmpty();
        when(tradeService.isTradeRestricted()).thenReturn(false);

        assertThat(protocol.resendMakersAccountPayload()).isTrue();
        assertThat(sentAccountPayloadMessages()).singleElement()
                .satisfies(message -> assertThat(message.getAccountPayload()).isEqualTo(fixture.makersAccount));
    }

    // deposit-confirmation.md, Residual risks: a closure of the Warning path before the message. A final state takes no
    // message
    @ParameterizedTest(name = "buyer {0}")
    @ValueSource(booleans = {true, false})
    void theTakersMessageAfterTheMakersTradeClosedOnTheWarningPathIsNotStored(boolean isMakerBuyer)
            throws UnresolvableProtobufException {
        Fixture fixture = new Fixture(!isMakerBuyer);
        MuSigTrade trade = fixture.makersTrade(MuSigTradeState.MAKER_CREATED_PARTIAL_SIGNATURES_AND_SIGNED_DEPOSIT_TX);
        MuSigProtocol protocol = makersProtocol(trade);
        protocol.handle(new OwnRedirectClosedEvent());

        protocol.handle(fixture.takersDepositTxMessage());

        assertThat(trade.getTradeState()).isEqualTo(MuSigTradeState.OWN_REDIRECT_CLOSED_TRADE);
        assertThat(trade.getPeer().getAccountPayload()).isEmpty();
        assertThat(trade.getEventQueue()).isEmpty();
        assertThat(sentAccountPayloadMessages()).isEmpty();
    }

    static Stream<Arguments> makersWarningStates() {
        return Stream.of(true, false).flatMap(isBuyer -> Stream.of(new OwnWarningTxPostedEvent(),
                new PeersWarningTxSeenEvent()).map(warning -> Arguments.of(isBuyer, warning)));
    }

    // The buyer as maker can start the payment right after its confirmation, so its message E can reach the seller as
    // taker before the account data. The seller then waits in SELLER_RECEIVED_INITIATED_PAYMENT_MESSAGE and confirms
    // the receipt only once the data which the maker sent arrived
    @Test
    void theBuyerAsMakersMessageEBeforeItsAccountDataHoldsTheReceiptUntilTheDataArrived()
            throws UnresolvableProtobufException {
        Fixture fixture = new Fixture(false);
        MuSigTrade makersTrade = fixture.makersTrade(MuSigTradeState.MAKER_RECEIVED_ACCOUNT_PAYLOAD_AND_DEPOSIT_TX);
        makersProtocol(makersTrade).handle(new DepositTxConfirmedEvent());
        assertThat(makersTrade.getTradeState()).isEqualTo(MuSigTradeState.DEPOSIT_TX_CONFIRMED);
        SendAccountPayloadMessage sent = sentAccountPayloadMessages().stream().reduce((a, b) -> b).orElseThrow();

        MuSigTrade takersTrade = fixture.takersTrade(MuSigTradeState.TAKER_SIGNED_AND_PUBLISHED_DEPOSIT_TX);
        takersTrade.getPeer().setPeersPartialSignatures(redactedPartialSignatures());
        MuSigProtocol takersProtocol = takersProtocol(takersTrade);
        takersProtocol.handle(new DepositTxConfirmedEvent());
        when(blockingStub.signSwapTx(any(SwapTxSignatureRequest.class)))
                .thenReturn(bisq.trade.protobuf.SwapTxSignatureResponse.newBuilder()
                        .setPeerOutputPrvKeyShare(ByteString.copyFrom(MuSigTestKeys.scalar(4)))
                        .build());

        takersProtocol.handle(fixture.paymentInitiatedMessage());
        takersProtocol.handle(new PaymentReceiptConfirmedEvent());

        assertThat(takersTrade.getTradeState()).isEqualTo(MuSigTradeState.SELLER_RECEIVED_INITIATED_PAYMENT_MESSAGE);
        assertThat(takersTrade.getMyself().getMySwapTxSignatureResponse()).isEmpty();

        takersProtocol.handle(TradeMessage.fromProto(sent.toValueProto(false)));
        assertThat(takersTrade.getPeer().getAccountPayload()).contains(fixture.makersAccount);
        takersProtocol.handle(new PaymentReceiptConfirmedEvent());
        assertThat(takersTrade.getTradeState()).isEqualTo(MuSigTradeState.SELLER_CONFIRMED_PAYMENT_RECEIPT);
    }

    // deposit-confirmation.md rule 8a: the message of the confirmation can be lost, so a resume sends the data once
    // more, in every open state from the confirmation on
    @ParameterizedTest(name = "{0}")
    @MethodSource("makersStatesAfterTheConfirmation")
    void theResumeSendsTheMakersAccountDataAgainInEveryOpenStateAfterTheConfirmation(String description,
                                                                                     boolean isMakerBuyer,
                                                                                     MuSigTradeState state)
            throws UnresolvableProtobufException {
        Fixture fixture = new Fixture(!isMakerBuyer);
        MuSigProtocol protocol = makersProtocol(withConfirmedSnapshot(fixture.makersTrade(state)));

        assertThat(protocol.resendMakersAccountPayload()).isTrue();

        assertThat(sentAccountPayloadMessages()).singleElement()
                .satisfies(message -> assertThat(message.getAccountPayload()).isEqualTo(fixture.makersAccount));
    }

    static Stream<Arguments> makersStatesAfterTheConfirmation() {
        return Stream.of(true, false).flatMap(isBuyer -> Stream.of(MuSigTradeState.values())
                .filter(MuSigTradeState::isAfterDepositConfirmation)
                .map(state -> Arguments.of((isBuyer ? "buyer" : "seller") + " as maker in " + state.name(), isBuyer,
                        state)));
    }

    // deposit-confirmation.md rule 8a: the resend needs a snapshot of this run which shows the DepositTx confirmed
    // without a conflict. A restart has none before the first snapshot, and a reorg back or a conflicting spend after
    // the confirmation must not release the data
    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"no snapshot", "observation unavailable", "unconfirmed", "conflicted"})
    void theResumeSendsNothingWithoutACurrentConfirmedSnapshot(String snapshot) throws UnresolvableProtobufException {
        Fixture fixture = new Fixture(true);
        MuSigTrade trade = fixture.makersTrade(MuSigTradeState.DEPOSIT_TX_CONFIRMED);
        switch (snapshot) {
            case "observation unavailable" -> {
                withConfirmedSnapshot(trade);
                trade.setDepositTxObservationAvailable(false);
            }
            case "unconfirmed" -> {
                trade.setDepositTxStatus(new MuSigDepositTxStatus(DEPOSIT_TX_ID, 0, DEPOSIT_HEIGHT + 1));
                trade.setDepositTxObservationAvailable(true);
            }
            case "conflicted" -> {
                trade.setDepositTxStatus(new MuSigDepositTxStatus(DEPOSIT_TX_ID, 1, DEPOSIT_HEIGHT, List.of(), true));
                trade.setDepositTxObservationAvailable(true);
            }
            default -> {
            }
        }

        assertThat(makersProtocol(trade).resendMakersAccountPayload()).isFalse();

        assertThat(sentAccountPayloadMessages()).isEmpty();
    }

    // A maker whose taker published and withheld its message moves on with its own confirmation, or reaches a
    // Warning state of the set through the taker's Warning Tx, without the taker's data. A resume with a current
    // confirmed snapshot must not make the first send to a taker which never gave its own data
    @ParameterizedTest(name = "{0}")
    @MethodSource("makersStatesAfterTheConfirmation")
    void theResumeOfAMakerWithoutTheTakersAccountDataSendsNothing(String description,
                                                                  boolean isMakerBuyer,
                                                                  MuSigTradeState state)
            throws UnresolvableProtobufException {
        Fixture fixture = new Fixture(!isMakerBuyer);
        MuSigTrade trade = withConfirmedSnapshot(fixture.makersTrade(state));
        trade.getPeer().redactAccountPayload();

        assertThat(makersProtocol(trade).resendMakersAccountPayload()).isFalse();

        assertThat(sentAccountPayloadMessages()).isEmpty();
    }

    // Before the confirmation the data must not go out, and a closed trade has no use for it
    @ParameterizedTest(name = "{0}")
    @EnumSource(value = MuSigTradeState.class, names = {"MAKER_CREATED_PARTIAL_SIGNATURES_AND_SIGNED_DEPOSIT_TX",
            "MAKER_RECEIVED_ACCOUNT_PAYLOAD_AND_DEPOSIT_TX", "SELLER_CLOSED_TRADE", "CUSTOM_PAYOUT_CLOSED_TRADE",
            "FAILED"})
    void theResumeSendsNothingBeforeTheConfirmationOrInAFinalState(MuSigTradeState state)
            throws UnresolvableProtobufException {
        Fixture fixture = new Fixture(true);

        makersProtocol(fixture.makersTrade(state)).resendMakersAccountPayload();

        assertThat(sentAccountPayloadMessages()).isEmpty();
    }

    @Test
    void theResumeOfATakerSendsNoAccountData() throws UnresolvableProtobufException {
        Fixture fixture = new Fixture(true);

        takersProtocol(fixture.takersTrade(MuSigTradeState.DEPOSIT_TX_CONFIRMED)).resendMakersAccountPayload();

        assertThat(sentAccountPayloadMessages()).isEmpty();
    }

    // The data of the confirmation and the copy of a resume both reach the taker, which keeps the first
    @Test
    void theTakerKeepsTheFirstOfTheMakersMessagesAndIgnoresTheCopyOfAResume() throws UnresolvableProtobufException {
        Fixture fixture = new Fixture(true);
        MuSigTrade makersTrade = fixture.makersTrade(MuSigTradeState.MAKER_RECEIVED_ACCOUNT_PAYLOAD_AND_DEPOSIT_TX);
        MuSigProtocol makersProtocol = makersProtocol(makersTrade);
        makersProtocol.handle(new DepositTxConfirmedEvent());
        withConfirmedSnapshot(makersTrade);
        makersProtocol.resendMakersAccountPayload();
        List<SendAccountPayloadMessage> sent = sentAccountPayloadMessages();
        assertThat(sent).hasSize(2);
        MuSigTrade takersTrade = fixture.takersTrade(MuSigTradeState.TAKER_SIGNED_AND_PUBLISHED_DEPOSIT_TX);
        MuSigProtocol takersProtocol = takersProtocol(takersTrade);
        takersProtocol.handle(new DepositTxConfirmedEvent());

        SendAccountPayloadMessage first =
                (SendAccountPayloadMessage) TradeMessage.fromProto(sent.get(0).toValueProto(false));
        takersProtocol.handle(first);
        takersProtocol.handle(TradeMessage.fromProto(sent.get(1).toValueProto(false)));

        assertThat(takersTrade.getTradeState()).isEqualTo(MuSigTradeState.DEPOSIT_TX_CONFIRMED);
        assertThat(takersTrade.getPeer().getAccountPayload()).containsSame(first.getAccountPayload());
        assertThat(takersTrade.getEventQueue()).isEmpty();
    }

    // --- The taker's copy of its deposit message (deposit-confirmation.md rule 8c) ---

    // The copy carries the data of the first message. It gets a new id, as the maker's network layer drops a message
    // which equals one that it processed in its run, and a trade message is equal by all its fields, its id included
    @ParameterizedTest(name = "buyer {0}")
    @ValueSource(booleans = {true, false})
    void theTakersCopyCarriesTheDataOfItsFirstMessageUnderANewId(boolean isBuyer)
            throws UnresolvableProtobufException {
        Fixture fixture = new Fixture(isBuyer);
        MuSigTrade trade = fixture.takersTradeForTheCopy(MuSigTradeState.DEPOSIT_TX_CONFIRMED);
        MuSigProtocol protocol = takersProtocol(trade);

        assertThat(protocol.resendTakersDepositMessage()).isTrue();
        assertThat(protocol.resendTakersDepositMessage()).isTrue();

        List<SendAccountPayloadAndDepositTxMessage> copies = sentDepositMessages();
        assertThat(copies).hasSize(2).allSatisfy(copy -> {
            assertThat(copy.getTradeId()).isEqualTo(trade.getId());
            assertThat(copy.getProtocolVersion()).isEqualTo(trade.getProtocolVersion());
            assertThat(copy.getSender()).isEqualTo(trade.getMyself().getNetworkId());
            assertThat(copy.getReceiver()).isEqualTo(trade.getPeer().getNetworkId());
            assertThat(copy.getDepositTx().getBytes()).isEqualTo(TAKERS_DEPOSIT_PSBT);
            assertThat(copy.getAccountPayload()).isEqualTo(MuSigTestTrades.TAKERS_ACCOUNT);
        });
        assertThat(copies.get(0).getId()).isNotEqualTo(copies.get(1).getId());
        assertThat(copies.get(0)).isNotEqualTo(copies.get(1));
    }

    // The copies go out in the confirmed states in which the maker can still lack the message. A received message E
    // proves that the maker had it, and the payment states cannot be reached without the maker's data
    @ParameterizedTest(name = "{0}")
    @MethodSource("takersStatesOfTheCopy")
    void theTakerSendsACopyInEachStateOfTheCopyWithoutTheMakersAccountData(String description, boolean isBuyer,
                                                                          MuSigTradeState state)
            throws UnresolvableProtobufException {
        MuSigTrade trade = new Fixture(isBuyer).takersTradeForTheCopy(state);

        assertThat(takersProtocol(trade).resendTakersDepositMessage()).isTrue();

        assertThat(sentDepositMessages()).hasSize(1);
        assertThat(trade.getTradeState()).isEqualTo(state);
    }

    // A stored custom payout PSBT of the maker does not stop the copies; only the maker's account data shows that the
    // maker had the message
    @Test
    void aStoredCustomPayoutPsbtOfTheMakerDoesNotStopTheCopy() throws UnresolvableProtobufException {
        MuSigTrade trade = new Fixture(true).takersTradeForTheCopy(MuSigTradeState.CUSTOM_PAYOUT_SIGNED);
        trade.getPeer().setPeersCustomPayoutPsbt(new PeerCustomPayoutPsbt("ab".repeat(32), new byte[]{4, 5, 6}));

        assertThat(takersProtocol(trade).resendTakersDepositMessage()).isTrue();

        assertThat(sentDepositMessages()).hasSize(1);
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("takersStatesWithoutTheCopy")
    void theTakerSendsNoCopyInAnyOtherState(String description, boolean isBuyer, MuSigTradeState state)
            throws UnresolvableProtobufException {
        MuSigTrade trade = new Fixture(isBuyer).takersTradeForTheCopy(state);
        MuSigProtocol protocol = takersProtocol(trade);

        assertThat(protocol.isTakersDepositMessageResendable()).isFalse();
        assertThat(protocol.resendTakersDepositMessage()).isFalse();

        assertThat(sentDepositMessages()).isEmpty();
    }

    static Stream<Arguments> takersStatesOfTheCopy() {
        return Stream.of(true, false).flatMap(isBuyer -> TAKERS_STATES_OF_THE_COPY.stream()
                .map(state -> Arguments.of((isBuyer ? "buyer" : "seller") + " as taker in " + state.name(), isBuyer,
                        state)));
    }

    static Stream<Arguments> takersStatesWithoutTheCopy() {
        return Stream.of(true, false).flatMap(isBuyer -> Stream.of(MuSigTradeState.values())
                .filter(state -> state != MuSigTradeState.UNSPECIFIED && !TAKERS_STATES_OF_THE_COPY.contains(state))
                .map(state -> Arguments.of((isBuyer ? "buyer" : "seller") + " as taker in " + state.name(), isBuyer,
                        state)));
    }

    // Each condition of the copy alone stops it
    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"maker's account data held", "2 confirmations", "no snapshot", "observation unavailable",
            "reorged back", "conflicted", "trading restricted", "maker trade"})
    void theTakerSendsNoCopyWhenOneConditionFails(String condition) throws UnresolvableProtobufException {
        Fixture fixture = new Fixture(true);
        MuSigTrade trade = fixture.takersTradeForTheCopy(MuSigTradeState.DEPOSIT_TX_CONFIRMED);
        switch (condition) {
            case "maker's account data held" -> trade.getPeer().setAccountPayload(fixture.makersAccount);
            case "2 confirmations" -> trade.setDepositTxStatus(snapshotAtTip(DEPOSIT_HEIGHT + 1));
            case "no snapshot" -> {
                trade.setDepositTxStatus(null);
                trade.setDepositTxObservationAvailable(false);
            }
            case "observation unavailable" -> trade.setDepositTxObservationAvailable(false);
            case "reorged back" -> trade.setDepositTxStatus(new MuSigDepositTxStatus(DEPOSIT_TX_ID, 0,
                    DEPOSIT_HEIGHT + 5));
            case "conflicted" -> trade.setDepositTxStatus(new MuSigDepositTxStatus(DEPOSIT_TX_ID, 3,
                    DEPOSIT_HEIGHT + 2, List.of(), true));
            case "trading restricted" -> when(tradeService.isTradeRestricted()).thenReturn(true);
            case "maker trade" -> {
                trade = withSnapshotOfTheCopy(fixture.makersTrade(MuSigTradeState.DEPOSIT_TX_CONFIRMED));
                trade.getPeer().redactAccountPayload();
                trade.getMyself().setMyDepositPsbt(new DepositPsbt(TAKERS_DEPOSIT_PSBT));
            }
            default -> {
            }
        }
        MuSigProtocol protocol = trade.isTaker() ? takersProtocol(trade) : makersProtocol(trade);

        assertThat(protocol.resendTakersDepositMessage()).isFalse();

        assertThat(sentDepositMessages()).isEmpty();
        verify(networkService, never()).confidentialSend(any(), any(), any());
        assertThat(trade.getTradeState()).isEqualTo(MuSigTradeState.DEPOSIT_TX_CONFIRMED);
    }

    // A missing own PSBT or account data, which only a damaged store can cause, is logged and sends nothing. The
    // conditions held, so the copy counts as tried and uses its slot: the error repeats once per slot, not per block
    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"own account data missing", "own deposit PSBT missing"})
    void aTakerWithoutItsOwnDataSendsNothingAndTheCopyCountsAsTried(String fault)
            throws UnresolvableProtobufException {
        Fixture fixture = new Fixture(true);
        MuSigTrade trade = fault.equals("own deposit PSBT missing")
                ? withSnapshotOfTheCopy(fixture.takersTrade(MuSigTradeState.DEPOSIT_TX_CONFIRMED))
                : fixture.takersTradeForTheCopy(MuSigTradeState.DEPOSIT_TX_CONFIRMED);
        if (fault.equals("own account data missing")) {
            trade.getMyself().redactAccountPayload();
        }

        assertThat(takersProtocol(trade).resendTakersDepositMessage()).isTrue();

        verify(networkService, never()).confidentialSend(any(), any(), any());
        assertThat(trade.getTradeState()).isEqualTo(MuSigTradeState.DEPOSIT_TX_CONFIRMED);
    }

    // The trade log of the first message names the send. A copy adds no line, as the maker can be offline for days
    @Test
    void aCopyAddsNoLineToTheTradeLog() throws UnresolvableProtobufException {
        MuSigTrade trade = new Fixture(true).takersTradeForTheCopy(MuSigTradeState.DEPOSIT_TX_CONFIRMED);
        MuSigOpenTradeChannel channel = mock(MuSigOpenTradeChannel.class);
        when(openTradeChannelService.findChannelByTradeId(trade.getId())).thenReturn(Optional.of(channel));

        assertThat(takersProtocol(trade).resendTakersDepositMessage()).isTrue();

        assertThat(sentDepositMessages()).hasSize(1);
        verify(openTradeChannelService, never()).sendTradeLogMessage(any(), any());
    }

    // The maker which never got the taker's message moved on with its own confirmation, which removed its offer. The
    // first copy stores the taker's data, and the maker's own data then goes out once under rule 8a, which the trade
    // service runs right after the store. The taker stores the data and sends no copy after it; the copies which were
    // already on the way change nothing at the maker, also after a restart of the maker
    @ParameterizedTest(name = "taker buyer {0}")
    @ValueSource(booleans = {true, false})
    void theTakersCopyReachesAMakerWhichNeverGotTheFirstMessageAndTheCopiesThenStop(boolean isTakerBuyer)
            throws UnresolvableProtobufException {
        closeMyOfferWhenTaken.set(true);
        OfferService offerService = mock(OfferService.class);
        MuSigOfferService muSigOfferService = mock(MuSigOfferService.class);
        when(serviceProvider.getOfferService()).thenReturn(offerService);
        when(offerService.getMuSigOfferService()).thenReturn(muSigOfferService);
        when(muSigOfferService.removeOffer(any(MuSigOffer.class))).thenReturn(new CompletableFuture<>());
        Fixture fixture = new Fixture(isTakerBuyer);
        MuSigTrade takersTrade = fixture.takersTradeForTheCopy(MuSigTradeState.DEPOSIT_TX_CONFIRMED);
        MuSigProtocol takersProtocol = takersProtocol(takersTrade);
        MuSigTrade makersTrade = fixture.makersTradeWithoutOwnAccountData(
                MuSigTradeState.MAKER_CREATED_PARTIAL_SIGNATURES_AND_SIGNED_DEPOSIT_TX);
        makersTrade.getMyself().setAccountPayload(fixture.makersAccount);
        MuSigProtocol makersProtocol = makersProtocol(withConfirmedSnapshot(makersTrade));
        makersProtocol.handle(new DepositTxConfirmedEvent());
        assertThat(makersTrade.getTradeState()).isEqualTo(MuSigTradeState.DEPOSIT_TX_CONFIRMED);
        verify(muSigOfferService, times(1)).removeOffer(any(MuSigOffer.class));
        for (int i = 0; i < 3; i++) {
            assertThat(takersProtocol.resendTakersDepositMessage()).isTrue();
        }
        List<SendAccountPayloadAndDepositTxMessage> copies = sentDepositMessages();
        assertThat(copies).hasSize(3);

        makersProtocol.handle(throughTheWire(copies.get(0)));

        assertThat(makersTrade.getTradeState()).isEqualTo(MuSigTradeState.DEPOSIT_TX_CONFIRMED);
        assertThat(makersTrade.getPeer().getAccountPayload()).contains(MuSigTestTrades.TAKERS_ACCOUNT);
        assertThat(makersTrade.getEventQueue()).isEmpty();
        assertThat(sentAccountPayloadMessages()).isEmpty();
        assertThat(makersProtocol.resendMakersAccountPayload()).isTrue();
        assertThat(sentAccountPayloadMessages()).hasSize(1);
        verify(muSigOfferService, times(1)).removeOffer(any(MuSigOffer.class));

        makersProtocol.handle(throughTheWire(copies.get(1)));
        MuSigTrade restartedMaker = restore(makersTrade);
        makersProtocol(restartedMaker).handle(throughTheWire(copies.get(2)));

        assertThat(makersTrade.getTradeState()).isEqualTo(MuSigTradeState.DEPOSIT_TX_CONFIRMED);
        assertThat(makersTrade.getEventQueue()).isEmpty();
        assertThat(restartedMaker.getTradeState()).isEqualTo(MuSigTradeState.DEPOSIT_TX_CONFIRMED);
        assertThat(restartedMaker.getEventQueue()).isEmpty();
        assertThat(sentAccountPayloadMessages()).hasSize(1);
        verify(muSigOfferService, times(1)).removeOffer(any(MuSigOffer.class));

        takersProtocol.handle(throughTheWire(sentAccountPayloadMessages().get(0)));

        assertThat(takersTrade.getPeer().getAccountPayload()).isPresent();
        assertThat(takersProtocol.resendTakersDepositMessage()).isFalse();
        assertThat(sentDepositMessages()).hasSize(3);
    }

    // What a maker does with a copy, in each of its states. It has no change of its own for the copies: the setup
    // state applies the first one, the queue of the setup keeps one, MAKER_RECEIVED_ACCOUNT_PAYLOAD_AND_DEPOSIT_TX
    // drops it as a processed type, the open states from the confirmation on store the account data once and ignore
    // a copy after it (rule 8b), and a final state drops it
    @ParameterizedTest(name = "{0}")
    @MethodSource("makersStatesForACopy")
    void aCopyOfTheTakersMessageInEachStateOfTheMaker(String description, boolean isMakerBuyer,
                                                       MuSigTradeState state)
            throws UnresolvableProtobufException {
        Fixture fixture = new Fixture(!isMakerBuyer);
        List<SendAccountPayloadAndDepositTxMessage> copies = copiesOfTheTaker(fixture, 2);
        MuSigTrade trade = makersTradeForACopy(fixture, state, copies.get(0));
        MuSigProtocol protocol = makersProtocol(trade);
        boolean dataBefore = trade.getPeer().getAccountPayload().isPresent();

        protocol.handle(throughTheWire(copies.get(1)));
        protocol.handle(throughTheWire(copies.get(0)));

        long queuedCopies = trade.getEventQueue().stream()
                .filter(SendAccountPayloadAndDepositTxMessage.class::isInstance)
                .count();
        if (state == MuSigTradeState.INIT
                || state == MuSigTradeState.MAKER_INITIALIZED_TRADE_AND_CREATED_NONCE_SHARES) {
            assertThat(trade.getTradeState()).isEqualTo(state);
            assertThat(queuedCopies).isEqualTo(1);
        } else if (state == MuSigTradeState.MAKER_CREATED_PARTIAL_SIGNATURES_AND_SIGNED_DEPOSIT_TX) {
            assertThat(trade.getTradeState()).isEqualTo(MuSigTradeState.MAKER_RECEIVED_ACCOUNT_PAYLOAD_AND_DEPOSIT_TX);
            assertThat(trade.getPeer().getAccountPayload()).contains(MuSigTestTrades.TAKERS_ACCOUNT);
            assertThat(queuedCopies).isZero();
        } else if (state.isFinalState()) {
            assertThat(trade.getTradeState()).isEqualTo(state);
            assertThat(trade.getPeer().getAccountPayload().isPresent()).isEqualTo(dataBefore);
            assertThat(trade.getEventQueue()).isEmpty();
        } else {
            // The Warning states reached from the setup store the data of the copy, the other states hold the data of
            // the first message
            assertThat(trade.getTradeState()).isEqualTo(state);
            assertThat(trade.getPeer().getAccountPayload()).contains(MuSigTestTrades.TAKERS_ACCOUNT);
            assertThat(trade.getEventQueue()).isEmpty();
        }
        assertThat(trade.findDaemonProblem()).isEmpty();
        assertThat(sentAccountPayloadMessages()).isEmpty();
        verifyNoInteractions(blockingStub);
    }

    static Stream<Arguments> makersStatesForACopy() {
        return Stream.of(true, false).flatMap(isBuyer -> Stream.of(MuSigTradeState.values())
                .filter(state -> state != MuSigTradeState.UNSPECIFIED && !state.name().startsWith("TAKER_"))
                .map(state -> Arguments.of((isBuyer ? "buyer" : "seller") + " as maker in " + state.name(), isBuyer,
                        state)));
    }

    // A copy whose account data does not match the contract, from another sender, or for another trade is dropped in
    // the maker's setup and fails nothing, so a valid copy which follows still moves the maker on
    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"other account data", "other sender", "other trade"})
    void aBadCopyInTheMakersSetupIsDroppedAndAValidCopyStillApplies(String fault)
            throws UnresolvableProtobufException {
        Fixture fixture = new Fixture(true);
        SendAccountPayloadAndDepositTxMessage valid = throughTheWire(copiesOfTheTaker(fixture, 1).get(0));
        MuSigTrade trade = fixture.makersTrade(MuSigTradeState.MAKER_CREATED_PARTIAL_SIGNATURES_AND_SIGNED_DEPOSIT_TX);
        MuSigProtocol protocol = makersProtocol(trade);
        AccountPayload<?> takersAccount = AccountPayload.fromProto(MuSigTestTrades.TAKERS_ACCOUNT.toProto(false));
        SendAccountPayloadAndDepositTxMessage bad = switch (fault) {
            case "other account data" -> new SendAccountPayloadAndDepositTxMessage("bad", valid.getTradeId(),
                    valid.getProtocolVersion(), valid.getSender(), valid.getReceiver(), valid.getDepositTx(),
                    AccountPayload.fromProto(MuSigTestTrades.MAKERS_ACCOUNT.toProto(false)));
            case "other sender" -> new SendAccountPayloadAndDepositTxMessage("bad", valid.getTradeId(),
                    valid.getProtocolVersion(), trade.getMyself().getNetworkId(), valid.getReceiver(),
                    valid.getDepositTx(), takersAccount);
            default -> new SendAccountPayloadAndDepositTxMessage("bad", "other-trade", valid.getProtocolVersion(),
                    valid.getSender(), valid.getReceiver(), valid.getDepositTx(), takersAccount);
        };

        protocol.handle(bad);

        assertThat(trade.getTradeState())
                .isEqualTo(MuSigTradeState.MAKER_CREATED_PARTIAL_SIGNATURES_AND_SIGNED_DEPOSIT_TX);
        assertThat(trade.getPeer().getAccountPayload()).isEmpty();
        assertThat(trade.getEventQueue()).isEmpty();
        assertThat(trade.findDaemonProblem()).isEmpty();

        protocol.handle(valid);

        assertThat(trade.getTradeState()).isEqualTo(MuSigTradeState.MAKER_RECEIVED_ACCOUNT_PAYLOAD_AND_DEPOSIT_TX);
        assertThat(trade.getPeer().getAccountPayload()).contains(MuSigTestTrades.TAKERS_ACCOUNT);
    }

    // A flood of copies with distinct ids costs the maker at most one queued event and no growth of its store, and
    // no daemon call
    @ParameterizedTest(name = "{0}")
    @EnumSource(value = MuSigTradeState.class, names = {"MAKER_INITIALIZED_TRADE_AND_CREATED_NONCE_SHARES",
            "MAKER_RECEIVED_ACCOUNT_PAYLOAD_AND_DEPOSIT_TX", "DEPOSIT_TX_CONFIRMED"})
    void twoHundredCopiesQueueAtMostOneEventAndDoNotGrowTheMakersStore(MuSigTradeState state)
            throws UnresolvableProtobufException {
        Fixture fixture = new Fixture(true);
        List<SendAccountPayloadAndDepositTxMessage> copies = copiesOfTheTaker(fixture, 200);
        MuSigTrade trade = makersTradeForACopy(fixture, state, copies.get(0));
        MuSigProtocol protocol = makersProtocol(trade);
        protocol.handle(throughTheWire(copies.get(0)));
        int storedSizeAfterOne = trade.toProto(false).getSerializedSize();

        for (SendAccountPayloadAndDepositTxMessage copy : copies.subList(1, copies.size())) {
            protocol.handle(throughTheWire(copy));
        }

        assertThat(trade.getEventQueue().stream()
                .filter(SendAccountPayloadAndDepositTxMessage.class::isInstance)).hasSizeLessThanOrEqualTo(1);
        assertThat(trade.toProto(false).getSerializedSize()).isEqualTo(storedSizeAfterOne);
        assertThat(trade.getTradeState()).isEqualTo(state);
        verifyNoInteractions(blockingStub);
    }

    // Copies of the taker's message as the taker's resend sends them, each with its own id
    private List<SendAccountPayloadAndDepositTxMessage> copiesOfTheTaker(Fixture fixture, int count)
            throws UnresolvableProtobufException {
        MuSigTrade takersTrade = fixture.takersTradeForTheCopy(MuSigTradeState.DEPOSIT_TX_CONFIRMED);
        MuSigProtocol takersProtocol = takersProtocol(takersTrade);
        for (int i = 0; i < count; i++) {
            assertThat(takersProtocol.resendTakersDepositMessage()).isTrue();
        }
        List<SendAccountPayloadAndDepositTxMessage> copies = sentDepositMessages();
        assertThat(copies).hasSize(count);
        clearInvocations(networkService);
        return copies;
    }

    // The taker's messages to the maker which the trader sent, in their order
    private List<SendAccountPayloadAndDepositTxMessage> sentDepositMessages() {
        ArgumentCaptor<EnvelopePayloadMessage> sent = ArgumentCaptor.forClass(EnvelopePayloadMessage.class);
        verify(networkService, atLeast(0)).confidentialSend(sent.capture(), any(), any());
        return sent.getAllValues().stream()
                .filter(SendAccountPayloadAndDepositTxMessage.class::isInstance)
                .map(SendAccountPayloadAndDepositTxMessage.class::cast)
                .toList();
    }

    // A copy as the network delivers it
    @SuppressWarnings("unchecked")
    private static <M extends TradeMessage> M throughTheWire(M message) throws UnresolvableProtobufException {
        return (M) TradeMessage.fromProto(message.toValueProto(false));
    }

    // The snapshot which the copy needs: confirmed without a conflict, with 3 confirmations
    private static MuSigTrade withSnapshotOfTheCopy(MuSigTrade trade) {
        trade.setDepositTxStatus(snapshotAtTip(DEPOSIT_HEIGHT + 2));
        trade.setDepositTxObservationAvailable(true);
        return trade;
    }

    // The maker's trade in the state as a maker reaches it: a state after the setup message holds the taker's data
    // and the processed type of the message, and a Warning state reached from the setup holds neither
    private MuSigTrade makersTradeForACopy(Fixture fixture, MuSigTradeState state,
                                           SendAccountPayloadAndDepositTxMessage first)
            throws UnresolvableProtobufException {
        if (state.isWarningState()) {
            return fixture.storedMakersTrade(state, false);
        }
        if (state.isFinalState()
                || state.ordinal() < MuSigTradeState.MAKER_RECEIVED_ACCOUNT_PAYLOAD_AND_DEPOSIT_TX.ordinal()) {
            return fixture.makersTrade(state);
        }
        MuSigTrade trade = fixture.makersTrade(MuSigTradeState.MAKER_CREATED_PARTIAL_SIGNATURES_AND_SIGNED_DEPOSIT_TX);
        makersProtocol(trade).handle(throughTheWire(first));
        assertThat(trade.getTradeState()).isEqualTo(MuSigTradeState.MAKER_RECEIVED_ACCOUNT_PAYLOAD_AND_DEPOSIT_TX);
        return Fixture.withState(trade.toProto(false).toBuilder(), state);
    }

    // The user's setting to close a taken offer is on, and the offer service of the maker takes the removal
    private MuSigOfferService stubOfferRemoval() {
        closeMyOfferWhenTaken.set(true);
        OfferService offerService = mock(OfferService.class);
        MuSigOfferService muSigOfferService = mock(MuSigOfferService.class);
        when(serviceProvider.getOfferService()).thenReturn(offerService);
        when(offerService.getMuSigOfferService()).thenReturn(muSigOfferService);
        when(muSigOfferService.removeOffer(any(MuSigOffer.class))).thenReturn(new CompletableFuture<>());
        return muSigOfferService;
    }

    // --- Fixture ---

    private MuSigProtocol makersProtocol(MuSigTrade trade) {
        return trade.isBuyer()
                ? new MuSigBuyerAsMakerProtocol(serviceProvider, trade)
                : new MuSigSellerAsMakerProtocol(serviceProvider, trade);
    }

    // The account data messages which the trader sent, in their order
    private List<SendAccountPayloadMessage> sentAccountPayloadMessages() {
        ArgumentCaptor<EnvelopePayloadMessage> sent = ArgumentCaptor.forClass(EnvelopePayloadMessage.class);
        verify(networkService, atLeast(0)).confidentialSend(sent.capture(), any(), any());
        return sent.getAllValues().stream()
                .filter(SendAccountPayloadMessage.class::isInstance)
                .map(SendAccountPayloadMessage.class::cast)
                .toList();
    }

    private MuSigProtocol takersProtocol(MuSigTrade trade) {
        return trade.isBuyer()
                ? new MuSigBuyerAsTakerProtocol(serviceProvider, trade)
                : new MuSigSellerAsTakerProtocol(serviceProvider, trade);
    }

    private void stubPaymentRelease() {
        ByteString scalar = ByteString.copyFrom(MuSigTestKeys.scalar(1));
        when(blockingStub.getPartialSignatures(any(PartialSignaturesRequest.class)))
                .thenReturn(bisq.trade.protobuf.PartialSignaturesMessage.newBuilder()
                        .setPeersWarningTxBuyerInputPartialSignature(scalar)
                        .setPeersWarningTxSellerInputPartialSignature(scalar)
                        .setPeersRedirectTxInputPartialSignature(scalar)
                        .setPeersClaimTxInputPartialSignature(scalar)
                        .setSwapTxInputPartialSignature(ByteString.copyFrom(MuSigTestKeys.scalar(3)))
                        .build());
    }

    // The snapshot of this run which a resend needs (deposit-confirmation.md rule 8a)
    private static MuSigTrade withConfirmedSnapshot(MuSigTrade trade) {
        trade.setDepositTxStatus(snapshotAtTip(DEPOSIT_HEIGHT));
        trade.setDepositTxObservationAvailable(true);
        return trade;
    }

    private static MuSigDepositTxStatus snapshotAtTip(int tip) {
        return new MuSigDepositTxStatus(DEPOSIT_TX_ID, tip - DEPOSIT_HEIGHT + 1, tip);
    }

    // The buyer's signatures of the setup, with the Swap Tx signature withheld until message E
    private static PartialSignatures redactedPartialSignatures() throws UnresolvableProtobufException {
        ByteString scalar = ByteString.copyFrom(MuSigTestKeys.scalar(1));
        return PartialSignatures.fromProto(bisq.trade.protobuf.PartialSignatures.newBuilder()
                .setPeersWarningTxBuyerInputPartialSignature(scalar)
                .setPeersWarningTxSellerInputPartialSignature(scalar)
                .setPeersRedirectTxInputPartialSignature(scalar)
                .setPeersClaimTxInputPartialSignature(scalar)
                .build());
    }

    private static MuSigTrade restore(MuSigTrade trade) throws UnresolvableProtobufException {
        MuSigTrade restored = MuSigTrade.fromProto(trade.toProto(false));
        restored.setProtocolVersion(MuSigProtocol.VERSION);
        return restored;
    }

    /**
     * One trade of the taker, whose contract holds the salted hashes of both account payloads, so that the handlers
     * of the account data accept the real payloads.
     */
    private static final class Fixture {
        private final NationalBankAccountPayload makersAccount = MuSigTestTrades.MAKERS_ACCOUNT;
        private final MuSigTrade base;
        private final MuSigTrade makersBase;

        private Fixture(boolean isTakerBuyer) {
            base = MuSigTestTrades.createTradeWithAccountData(100_000, 0.25,
                    isTakerBuyer ? Direction.SELL : Direction.BUY, false);
            base.getTaker().setAccountPayload(MuSigTestTrades.TAKERS_ACCOUNT);
            base.setDepositTxId(DEPOSIT_TX_ID);
            makersBase = MuSigTestTrades.createPeersTrade(base);
            makersBase.setDepositTxId(DEPOSIT_TX_ID);
        }

        private MuSigTrade takersTrade(MuSigTradeState state) throws UnresolvableProtobufException {
            return withState(base.toProto(false).toBuilder(), state);
        }

        // The taker without the maker's data, with its own deposit PSBT and the snapshot which the copy needs
        private MuSigTrade takersTradeForTheCopy(MuSigTradeState state) throws UnresolvableProtobufException {
            MuSigTrade trade = withSnapshotOfTheCopy(takersTrade(state));
            trade.getMyself().setMyDepositPsbt(new DepositPsbt(TAKERS_DEPOSIT_PSBT));
            return trade;
        }

        // The maker's trade of the same contract with its own account data, and the taker's from
        // MAKER_RECEIVED_ACCOUNT_PAYLOAD_AND_DEPOSIT_TX on
        private MuSigTrade makersTrade(MuSigTradeState state) throws UnresolvableProtobufException {
            MuSigTrade trade = makersTradeWithoutOwnAccountData(state);
            trade.getMyself().setAccountPayload(makersAccount);
            return trade;
        }

        private MuSigTrade makersTradeWithoutOwnAccountData(MuSigTradeState state)
                throws UnresolvableProtobufException {
            MuSigTrade trade = withState(makersBase.toProto(false).toBuilder(), state);
            if (state.ordinal() >= MuSigTradeState.MAKER_RECEIVED_ACCOUNT_PAYLOAD_AND_DEPOSIT_TX.ordinal()) {
                trade.getPeer().setAccountPayload(MuSigTestTrades.TAKERS_ACCOUNT);
            }
            return trade;
        }

        // The taker's message with its real account data and a DepositTx which the maker does not check
        private SendAccountPayloadAndDepositTxMessage takersDepositTxMessage() throws UnresolvableProtobufException {
            return takersDepositTxMessage("deposit-message", MuSigTestTrades.TAKERS_ACCOUNT);
        }

        private SendAccountPayloadAndDepositTxMessage takersDepositTxMessage(String messageId,
                                                                             AccountPayload<?> accountPayload)
                throws UnresolvableProtobufException {
            return new SendAccountPayloadAndDepositTxMessage(messageId,
                    base.getId(),
                    MuSigProtocol.VERSION,
                    base.getMyself().getNetworkId(),
                    base.getPeer().getNetworkId(),
                    new ByteArray(new byte[]{1}),
                    AccountPayload.fromProto(accountPayload.toProto(false)));
        }

        // The maker which followed the Warning path before it took the taker's message
        private MuSigTrade makersTradeOnTheWarningPath(MuSigWarningPathEvent warning, TradeMessage... queued)
                throws UnresolvableProtobufException {
            return storedMakersTrade(warning.getTargetState(), false, queued);
        }

        private MuSigTrade storedMakersTrade(MuSigTradeState state, boolean withPeersAccountData,
                                             TradeMessage... queued) throws UnresolvableProtobufException {
            MuSigTrade trade = withState(makersBase.toProto(false).toBuilder(), state);
            trade.getMyself().setAccountPayload(makersAccount);
            if (withPeersAccountData) {
                trade.getPeer().setAccountPayload(MuSigTestTrades.TAKERS_ACCOUNT);
            }
            return withQueued(trade, state, queued);
        }

        // The trade as a restart loads it, with the given trade messages in its event queue
        private MuSigTrade storedTakersTrade(MuSigTradeState state, boolean withPeersAccountData,
                                             TradeMessage... queued) throws UnresolvableProtobufException {
            MuSigTrade trade = takersTrade(state);
            if (withPeersAccountData) {
                trade.getPeer().setAccountPayload(makersAccount);
            }
            return withQueued(trade, state, queued);
        }

        private static MuSigTrade withQueued(MuSigTrade trade, MuSigTradeState state, TradeMessage... queued)
                throws UnresolvableProtobufException {
            bisq.trade.protobuf.Trade.Builder stored = trade.toProto(false).toBuilder();
            for (TradeMessage message : queued) {
                stored.addQueuedTradeMessages(message.toValueProto(false));
            }
            return withState(stored, state);
        }

        private SendAccountPayloadMessage makersAccountPayloadMessage(String messageId)
                throws UnresolvableProtobufException {
            // A copy through the wire format, as the network delivers it
            return accountPayloadMessage(messageId, AccountPayload.fromProto(makersAccount.toProto(false)));
        }

        private SendAccountPayloadMessage accountPayloadMessage(String messageId, AccountPayload<?> accountPayload) {
            return new SendAccountPayloadMessage(messageId,
                    base.getId(),
                    MuSigProtocol.VERSION,
                    base.getPeer().getNetworkId(),
                    base.getMyself().getNetworkId(),
                    accountPayload);
        }

        private PaymentInitiatedMessage_E paymentInitiatedMessage() {
            return new PaymentInitiatedMessage_E("message-e",
                    base.getId(),
                    MuSigProtocol.VERSION,
                    base.getPeer().getNetworkId(),
                    base.getMyself().getNetworkId(),
                    MuSigTestKeys.scalar(2));
        }

        // Message E of the buyer as taker to the seller as maker
        private PaymentInitiatedMessage_E takersPaymentInitiatedMessage() {
            return new PaymentInitiatedMessage_E("takers-message-e",
                    base.getId(),
                    MuSigProtocol.VERSION,
                    base.getMyself().getNetworkId(),
                    base.getPeer().getNetworkId(),
                    MuSigTestKeys.scalar(2));
        }

        // Message F of the seller as taker to the buyer as maker
        private PaymentReceivedMessage_F takersPaymentReceivedMessage() throws UnresolvableProtobufException {
            return new PaymentReceivedMessage_F("takers-message-f",
                    base.getId(),
                    MuSigProtocol.VERSION,
                    base.getMyself().getNetworkId(),
                    base.getPeer().getNetworkId(),
                    SwapTxSignature.fromProto(bisq.trade.protobuf.SwapTxSignature.newBuilder()
                            .setPeerOutputPrvKeyShare(ByteString.copyFrom(MuSigTestKeys.scalar(4)))
                            .build()));
        }

        // Message G of the buyer as taker to the seller as maker
        private CooperativeClosureMessage_G takersCooperativeClosureMessage() {
            return new CooperativeClosureMessage_G("takers-message-g",
                    base.getId(),
                    MuSigProtocol.VERSION,
                    base.getMyself().getNetworkId(),
                    base.getPeer().getNetworkId(),
                    new ByteArray(MuSigTestKeys.scalar(5)));
        }

        private static MuSigTrade withState(bisq.trade.protobuf.Trade.Builder proto, MuSigTradeState state)
                throws UnresolvableProtobufException {
            MuSigTrade trade = MuSigTrade.fromProto(proto.setState(state.name()).build());
            trade.setProtocolVersion(MuSigProtocol.VERSION);
            return trade;
        }
    }
}

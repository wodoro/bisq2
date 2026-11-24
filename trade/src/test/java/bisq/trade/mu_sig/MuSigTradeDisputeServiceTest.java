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

import bisq.account.accounts.AccountPayload;
import bisq.account.accounts.fiat.NationalBankAccountPayload;
import bisq.account.payment_method.PaymentMethod;
import bisq.account.payment_method.PaymentMethodSpec;
import bisq.account.payment_method.PaymentMethodSpecUtil;
import bisq.account.payment_method.fiat.FiatPaymentMethod;
import bisq.account.payment_method.fiat.FiatPaymentRail;
import bisq.chat.mu_sig.open_trades.MuSigDisputeAgentType;
import bisq.chat.mu_sig.open_trades.MuSigOpenTradeChannel;
import bisq.chat.mu_sig.open_trades.MuSigOpenTradeChannelService;
import bisq.common.market.Market;
import bisq.common.network.AddressByTransportTypeMap;
import bisq.common.network.TransportType;
import bisq.common.network.clear_net_address_types.LocalHostAddressTypeFacade;
import bisq.contract.ContractService;
import bisq.contract.ContractSignatureData;
import bisq.contract.mu_sig.MuSigContract;
import bisq.identity.Identity;
import bisq.network.identity.NetworkId;
import bisq.network.p2p.message.EnvelopePayloadMessage;
import bisq.offer.Direction;
import bisq.offer.amount.spec.BaseSideFixedAmountSpec;
import bisq.offer.mu_sig.MuSigOffer;
import bisq.offer.options.AccountOption;
import bisq.offer.options.CollateralOption;
import bisq.offer.options.OfferOption;
import bisq.offer.options.OfferOptionUtil;
import bisq.offer.price.spec.MarketPriceSpec;
import bisq.offer.price.spec.PriceSpec;
import bisq.security.SignatureUtil;
import bisq.security.keys.I2PKeyGeneration;
import bisq.security.keys.KeyBundle;
import bisq.security.keys.KeyGeneration;
import bisq.security.keys.PubKey;
import bisq.security.keys.TorKeyGeneration;
import bisq.security.pow.ProofOfWork;
import bisq.support.arbitration.ArbitrationCaseState;
import bisq.support.arbitration.ArbitrationPayoutDistributionType;
import bisq.support.arbitration.ArbitrationResultReason;
import bisq.support.arbitration.mu_sig.MuSigArbitrationPayoutResolver;
import bisq.support.arbitration.mu_sig.MuSigArbitrationResult;
import bisq.support.arbitration.mu_sig.MuSigArbitrationResultService;
import bisq.support.arbitration.mu_sig.MuSigArbitrationStateChangeMessage;
import bisq.support.dispute.mu_sig.MuSigContractSignatures;
import bisq.support.dispute.mu_sig.MuSigDisputeCasePaymentDetailsRequest;
import bisq.support.mediation.MediationCaseState;
import bisq.support.mediation.MediationPayoutDistributionType;
import bisq.support.mediation.MediationResultReason;
import bisq.support.mediation.mu_sig.MuSigMediationResult;
import bisq.support.mediation.mu_sig.MuSigMediationStateChangeMessage;
import bisq.trade.MuSigDisputeState;
import bisq.trade.mu_sig.arbitration.MuSigTraderArbitrationService;
import bisq.trade.mu_sig.mediation.MuSigTraderMediationService;
import bisq.trade.mu_sig.protocol.MuSigTradeState;
import bisq.user.banned.BannedUserService;
import bisq.user.identity.UserIdentity;
import bisq.user.profile.UserProfile;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.security.KeyPair;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Predicate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class MuSigTradeDisputeServiceTest {
    private static final AtomicInteger FIXTURE_SEQUENCE = new AtomicInteger();

    private BannedUserService bannedUserService;
    private MuSigOpenTradeChannelService muSigOpenTradeChannelService;
    private MuSigTraderMediationService muSigTraderMediationService;
    private MuSigTraderArbitrationService muSigTraderArbitrationService;
    private AtomicInteger persistCalls;
    private Map<String, MuSigTrade> tradeById;
    // Whether a sender holds an authorized mediator or arbitrator role; every sender does unless a test says otherwise
    private Predicate<NetworkId> isDisputeAgent;
    private MuSigTradeDisputeService service;

    @BeforeEach
    void setUp() {
        bannedUserService = mock(BannedUserService.class);
        muSigOpenTradeChannelService = mock(MuSigOpenTradeChannelService.class);
        muSigTraderMediationService = mock(MuSigTraderMediationService.class);
        muSigTraderArbitrationService = mock(MuSigTraderArbitrationService.class);
        persistCalls = new AtomicInteger();
        tradeById = new HashMap<>();
        isDisputeAgent = networkId -> true;

        service = new MuSigTradeDisputeService(
                bannedUserService,
                muSigOpenTradeChannelService,
                muSigTraderMediationService,
                muSigTraderArbitrationService,
                tradeId -> Optional.ofNullable(tradeById.get(tradeId)),
                networkId -> isDisputeAgent.test(networkId),
                persistCalls::incrementAndGet
        );
    }

    @Test
    void givenTradeWithMediatorAndNoDispute_whenRequestMediation_thenSetsRequestedPersistsAndDelegates()
            throws Exception {
        TradeFixture fixture = createTradeFixture(MuSigDisputeState.NO_DISPUTE, true, false);
        MuSigOpenTradeChannel channel = stubOpenTradeChannel(fixture);
        MuSigContractSignatures signatures = setContractSignatures(fixture);

        service.requestMediation(fixture.trade());

        assertThat(fixture.tradeDispute().getDisputeState()).isEqualTo(MuSigDisputeState.MEDIATION_REQUESTED);
        assertThat(persistCalls.get()).isEqualTo(1);
        verify(muSigTraderMediationService).requestMediation(
                fixture.tradeId(),
                fixture.identity(),
                fixture.peer(),
                fixture.mediator().orElseThrow(),
                fixture.contract(),
                Optional.of(signatures),
                channel);
    }

    // The mediator refuses a request without both contract signatures, so the trade neither sends one nor shows a
    // request which no mediator answers
    @Test
    void givenTradeWithoutBothContractSignatures_whenRequestMediation_thenKeepsStateAndDoesNotDelegate()
            throws Exception {
        TradeFixture fixture = createTradeFixture(MuSigDisputeState.NO_DISPUTE, true, false);
        stubOpenTradeChannel(fixture);
        fixture.myself().getContractSignatureData().set(contractSignature());

        service.requestMediation(fixture.trade());

        assertThat(fixture.tradeDispute().getDisputeState()).isEqualTo(MuSigDisputeState.NO_DISPUTE);
        assertThat(persistCalls.get()).isZero();
        verifyNoInteractions(muSigTraderMediationService);
    }

    // The signatures of both traders, the maker's first
    private static MuSigContractSignatures setContractSignatures(TradeFixture fixture) throws Exception {
        ContractSignatureData mine = contractSignature();
        ContractSignatureData peers = contractSignature();
        fixture.myself().getContractSignatureData().set(mine);
        fixture.peer().getContractSignatureData().set(peers);
        return fixture.trade().isMaker()
                ? new MuSigContractSignatures(mine, peers)
                : new MuSigContractSignatures(peers, mine);
    }

    // DR-11: the request carries the contract signatures of both traders, the maker's first
    @Test
    void givenBothContractSignatures_whenRequestMediation_thenTheRequestCarriesThemByRole() throws Exception {
        TradeFixture fixture = createTradeFixture(MuSigDisputeState.NO_DISPUTE, true, false);
        MuSigOpenTradeChannel channel = stubOpenTradeChannel(fixture);
        ContractSignatureData makers = contractSignature();
        ContractSignatureData takers = contractSignature();
        fixture.myself().getContractSignatureData().set(makers);
        assertThat(MuSigTradeDisputeService.findContractSignatures(fixture.trade())).isEmpty();
        fixture.peer().getContractSignatureData().set(takers);

        service.requestMediation(fixture.trade());

        verify(muSigTraderMediationService).requestMediation(
                fixture.tradeId(),
                fixture.identity(),
                fixture.peer(),
                fixture.mediator().orElseThrow(),
                fixture.contract(),
                Optional.of(new MuSigContractSignatures(makers, takers)),
                channel);
    }

    private static ContractSignatureData contractSignature() throws Exception {
        KeyPair keyPair = KeyGeneration.generateDefaultEcKeyPair();
        byte[] contractHash = new byte[20];
        return new ContractSignatureData(contractHash, SignatureUtil.sign(contractHash, keyPair.getPrivate()),
                keyPair.getPublic());
    }

    @Test
    void givenTradeWithoutMediator_whenRequestMediation_thenKeepsStateAndDoesNotDelegate() {
        TradeFixture fixture = createTradeFixture(MuSigDisputeState.NO_DISPUTE, false, false);
        stubOpenTradeChannel(fixture);

        service.requestMediation(fixture.trade());

        assertThat(fixture.tradeDispute().getDisputeState()).isEqualTo(MuSigDisputeState.NO_DISPUTE);
        assertThat(persistCalls.get()).isZero();
        verifyNoInteractions(muSigTraderMediationService);
    }

    @Test
    void givenTradeAlreadyInDispute_whenRequestMediation_thenKeepsStateAndDoesNotDelegate() {
        TradeFixture fixture = createTradeFixture(MuSigDisputeState.MEDIATION_OPEN, true, false);
        stubOpenTradeChannel(fixture);

        service.requestMediation(fixture.trade());

        assertThat(fixture.tradeDispute().getDisputeState()).isEqualTo(MuSigDisputeState.MEDIATION_OPEN);
        assertThat(persistCalls.get()).isZero();
        verifyNoInteractions(muSigTraderMediationService);
    }

    @Test
    void givenTradeWithArbitratorAndClosedMediation_whenRequestArbitration_thenSetsRequestedPersistsAndDelegates()
            throws Exception {
        TradeFixture fixture = createTradeFixture(MuSigDisputeState.MEDIATION_CLOSED, true, true);
        MuSigOpenTradeChannel channel = stubOpenTradeChannel(fixture);
        MuSigContractSignatures signatures = setContractSignatures(fixture);
        fixture.tradeDispute().setMuSigMediationResult(createMediationResult());
        byte[] mediationResultSignature = signatureBytes();
        fixture.tradeDispute().setMediationResultSignature(mediationResultSignature);

        service.requestArbitration(fixture.trade());

        assertThat(fixture.tradeDispute().getDisputeState()).isEqualTo(MuSigDisputeState.ARBITRATION_REQUESTED);
        assertThat(persistCalls.get()).isEqualTo(1);
        verify(muSigTraderArbitrationService).requestArbitration(
                fixture.tradeId(),
                fixture.identity(),
                fixture.peer(),
                fixture.arbitrator().orElseThrow(),
                fixture.contract(),
                fixture.tradeDispute().getMuSigMediationResult().orElseThrow(),
                mediationResultSignature,
                Optional.of(signatures),
                channel);
    }

    @Test
    void givenTradeWithoutBothContractSignatures_whenRequestArbitration_thenKeepsStateAndDoesNotDelegate() {
        TradeFixture fixture = createTradeFixture(MuSigDisputeState.MEDIATION_CLOSED, true, true);
        stubOpenTradeChannel(fixture);
        fixture.tradeDispute().setMuSigMediationResult(createMediationResult());
        fixture.tradeDispute().setMediationResultSignature(signatureBytes());

        service.requestArbitration(fixture.trade());

        assertThat(fixture.tradeDispute().getDisputeState()).isEqualTo(MuSigDisputeState.MEDIATION_CLOSED);
        assertThat(persistCalls.get()).isZero();
        verifyNoInteractions(muSigTraderArbitrationService);
    }

    @Test
    void givenTradeNotMediationClosed_whenRequestArbitration_thenKeepsStateAndDoesNotDelegate() {
        TradeFixture fixture = createTradeFixture(MuSigDisputeState.MEDIATION_OPEN, true, true);
        stubOpenTradeChannel(fixture);

        service.requestArbitration(fixture.trade());

        assertThat(fixture.tradeDispute().getDisputeState()).isEqualTo(MuSigDisputeState.MEDIATION_OPEN);
        assertThat(persistCalls.get()).isZero();
        verifyNoInteractions(muSigTraderArbitrationService);
    }

    @Test
    void givenAuthorizedOpenMediationMessage_whenOnDisputeMessage_thenTransitionsToMediationOpenAndPersists() {
        TradeFixture fixture = createTradeFixture(MuSigDisputeState.MEDIATION_REQUESTED, true, false);
        tradeById.put(fixture.tradeId(), fixture.trade());
        MuSigOpenTradeChannel channel = stubOpenTradeChannel(fixture);

        MuSigMediationStateChangeMessage message = new MuSigMediationStateChangeMessage(
                "msg-8",
                fixture.tradeId(),
                fixture.mediator().orElseThrow().getNetworkId(),
                MediationCaseState.OPEN,
                Optional.empty(),
                Optional.empty()
        );

        service.onDisputeMessage(message);

        assertThat(fixture.tradeDispute().getDisputeState()).isEqualTo(MuSigDisputeState.MEDIATION_OPEN);
        assertThat(persistCalls.get()).isEqualTo(1);
        verify(muSigTraderMediationService).applyMediationStateToChannel(
                fixture.tradeId(),
                MuSigDisputeState.MEDIATION_OPEN,
                MuSigDisputeState.MEDIATION_REQUESTED,
                channel);
    }

    @Test
    void givenQueuedPaymentDetailsRequestWithoutChannel_whenMaybeProcessPendingDisputeMessages_thenReplaysAndSendsResponse() {
        TradeFixture fixture = createTradeFixture(MuSigDisputeState.MEDIATION_OPEN, true, false);
        fixture.taker().setAccountPayload(createNationalBankPayload("taker-9", "DE901"));
        fixture.maker().setAccountPayload(createNationalBankPayload("maker-9", "DE902"));
        tradeById.put(fixture.tradeId(), fixture.trade());
        when(muSigOpenTradeChannelService.findChannelByTradeId(fixture.tradeId()))
                .thenReturn(Optional.empty())
                .thenReturn(Optional.of(createOpenTradeChannel(fixture)));

        MuSigDisputeCasePaymentDetailsRequest message =
                new MuSigDisputeCasePaymentDetailsRequest(fixture.tradeId(), fixture.mediator().orElseThrow().getNetworkId());

        service.onDisputeMessage(message);
        assertThat(persistCalls.get()).isZero();

        service.maybeProcessPendingDisputeMessages(fixture.tradeId());

        verify(muSigTraderMediationService).sendDisputeCasePaymentDetailsResponse(
                fixture.tradeId(),
                fixture.identity(),
                fixture.mediator().orElseThrow().getNetworkId(),
                fixture.taker().getAccountPayload().orElseThrow(),
                fixture.maker().getAccountPayload().orElseThrow());
    }

    // deposit-confirmation.md, residual risks: a taker can move on without the maker's account data (rule 8). A request
    // which arrives while the peer's data is missing gets no answer and is not kept, so the data which arrives later
    // answers nothing; a new request of the agent after the data arrived gets both payloads. The mediator asks in a
    // mediation, the arbitrator in a dispute of the Warning path, for which the taker takes the late data
    @ParameterizedTest(name = "arbitrator {0}")
    @ValueSource(booleans = {false, true})
    void givenMissingPeerAccountData_whenPaymentDetailsRequest_thenOnlyARequestAfterItsArrivalIsAnswered(
            boolean byArbitrator) {
        TradeFixture fixture = createTradeFixture(byArbitrator
                ? MuSigDisputeState.ARBITRATION_OPEN
                : MuSigDisputeState.MEDIATION_OPEN, true, byArbitrator);
        fixture.myself().setAccountPayload(createNationalBankPayload("myself-12", "DE901"));
        tradeById.put(fixture.tradeId(), fixture.trade());
        stubOpenTradeChannel(fixture);
        NetworkId agent = (byArbitrator ? fixture.arbitrator() : fixture.mediator()).orElseThrow().getNetworkId();

        service.onDisputeMessage(new MuSigDisputeCasePaymentDetailsRequest(fixture.tradeId(), agent));

        verifyNoInteractions(muSigTraderMediationService);
        assertThat(service.getPendingDisputeMessages(fixture.tradeId())).isEmpty();

        fixture.peer().setAccountPayload(createNationalBankPayload("peer-12", "DE902"));
        service.onDisputeMessage(new MuSigDisputeCasePaymentDetailsRequest(fixture.tradeId(), agent));

        verify(muSigTraderMediationService).sendDisputeCasePaymentDetailsResponse(
                fixture.tradeId(),
                fixture.identity(),
                agent,
                fixture.taker().getAccountPayload().orElseThrow(),
                fixture.maker().getAccountPayload().orElseThrow());
    }

    // deposit-confirmation.md rule 8b: a maker in a Warning state answers once its trade holds the taker's data.
    // Characterization of the answer, which the state does not change: the test sets the data itself.
    // MuSigAccountPayloadExchangeTest shows that the message of the taker stores it in a Warning state
    @ParameterizedTest(name = "{0}, arbitrator {1}")
    @CsvSource({"OWN_WARNING_TX_POSTED, false", "OWN_WARNING_TX_POSTED, true",
            "PEERS_WARNING_TX_SEEN, false", "PEERS_WARNING_TX_SEEN, true"})
    void givenAMakerOnTheWarningPath_whenPaymentDetailsRequest_thenItIsAnsweredOnlyWithTheTakersData(
            MuSigTradeState state,
            boolean byArbitrator) throws Exception {
        TradeFixture fixture = createTradeFixture(byArbitrator
                ? MuSigDisputeState.ARBITRATION_OPEN
                : MuSigDisputeState.MEDIATION_OPEN, true, byArbitrator);
        MuSigTrade trade = MuSigTrade.fromProto(fixture.trade().toProto(false).toBuilder()
                .setState(state.name())
                .build());
        assertThat(trade.isMaker()).isTrue();
        trade.getMyself().setAccountPayload(createNationalBankPayload("maker-14", "DE901"));
        tradeById.put(fixture.tradeId(), trade);
        stubOpenTradeChannel(fixture);
        NetworkId agent = (byArbitrator ? fixture.arbitrator() : fixture.mediator()).orElseThrow().getNetworkId();

        service.onDisputeMessage(new MuSigDisputeCasePaymentDetailsRequest(fixture.tradeId(), agent));

        verifyNoInteractions(muSigTraderMediationService);

        trade.getPeer().setAccountPayload(createNationalBankPayload("taker-14", "DE902"));
        service.onDisputeMessage(new MuSigDisputeCasePaymentDetailsRequest(fixture.tradeId(), agent));

        verify(muSigTraderMediationService).sendDisputeCasePaymentDetailsResponse(
                fixture.tradeId(),
                trade.getMyIdentity(),
                agent,
                trade.getTaker().getAccountPayload().orElseThrow(),
                trade.getMaker().getAccountPayload().orElseThrow());
    }

    // closed-trades.md rule 13g: a request after the removal of the account data gets no payment details, and the
    // handler neither throws on the message thread nor keeps the request
    @Test
    void givenRedactedAccountData_whenPaymentDetailsRequest_thenIgnoredWithoutResponse() {
        TradeFixture fixture = createTradeFixture(MuSigDisputeState.MEDIATION_OPEN, true, false);
        fixture.taker().setAccountPayload(createNationalBankPayload("taker-10", "DE901"));
        fixture.maker().setAccountPayload(createNationalBankPayload("maker-10", "DE902"));
        fixture.taker().redactAccountPayload();
        fixture.maker().redactAccountPayload();
        tradeById.put(fixture.tradeId(), fixture.trade());
        stubOpenTradeChannel(fixture);

        service.onDisputeMessage(new MuSigDisputeCasePaymentDetailsRequest(fixture.tradeId(),
                fixture.mediator().orElseThrow().getNetworkId()));

        verifyNoInteractions(muSigTraderMediationService);
        assertThat(service.getPendingDisputeMessages(fixture.tradeId())).isEmpty();
        assertThat(persistCalls.get()).isZero();
    }

    @Test
    void givenAuthorizedOpenArbitrationMessage_whenOnDisputeMessage_thenTransitionsToArbitrationOpenAndPersists() {
        TradeFixture fixture = createTradeFixture(MuSigDisputeState.MEDIATION_CLOSED, true, true);
        tradeById.put(fixture.tradeId(), fixture.trade());
        MuSigOpenTradeChannel channel = stubOpenTradeChannel(fixture);

        MuSigArbitrationStateChangeMessage message = new MuSigArbitrationStateChangeMessage(
                "msg-11",
                fixture.tradeId(),
                fixture.arbitrator().orElseThrow().getNetworkId(),
                ArbitrationCaseState.OPEN,
                Optional.empty(),
                Optional.empty()
        );

        service.onDisputeMessage(message);

        assertThat(fixture.tradeDispute().getDisputeState()).isEqualTo(MuSigDisputeState.ARBITRATION_OPEN);
        assertThat(persistCalls.get()).isEqualTo(1);
        verify(muSigTraderArbitrationService).applyArbitrationStateToChannel(
                fixture.tradeId(),
                MuSigDisputeState.ARBITRATION_OPEN,
                MuSigDisputeState.MEDIATION_CLOSED,
                channel);
    }

    // Before a trade or its channel exists, no contract can check the sender of a dispute message. Only a message of
    // an authorized mediator or arbitrator is kept, so that another peer cannot push it out of the bounded buffer
    @Test
    void givenDisputeMessageOfAnUnknownTrade_whenItsSenderIsNoDisputeAgent_thenItIsNotKept() {
        TradeFixture fixture = createTradeFixture(MuSigDisputeState.MEDIATION_REQUESTED, true, false);
        NetworkId agent = fixture.mediator().orElseThrow().getNetworkId();
        NetworkId otherPeer = fixture.taker().getNetworkId();
        isDisputeAgent = networkId -> networkId.getId().equals(agent.getId());

        service.onDisputeMessage(new MuSigMediationStateChangeMessage("msg-junk", "unknown-trade", otherPeer,
                MediationCaseState.CLOSED, Optional.empty(), Optional.empty()));
        service.onDisputeMessage(new MuSigDisputeCasePaymentDetailsRequest("unknown-trade", otherPeer));
        service.keepPendingDisputeMessageOfAgent("unknown-trade",
                new MuSigArbitrationStateChangeMessage("msg-junk-arbitration", "unknown-trade", otherPeer,
                        ArbitrationCaseState.OPEN, Optional.empty(), Optional.empty()));

        assertThat(service.getPendingDisputeMessages("unknown-trade")).isEmpty();

        MuSigMediationStateChangeMessage ofTheAgent = new MuSigMediationStateChangeMessage("msg-agent",
                "unknown-trade", agent, MediationCaseState.OPEN, Optional.empty(), Optional.empty());
        service.onDisputeMessage(ofTheAgent);

        assertThat(service.getPendingDisputeMessages("unknown-trade")).containsExactly(ofTheAgent);
    }

    // A trade whose channel is not there yet names its agents in the contract: their message is kept also when the
    // node's role store lacks the agent, and the message of another sender is dropped also when it holds a role
    @Test
    void givenTradeWithoutChannel_whenADisputeMessageArrives_thenOnlyTheContractsAgentIsKept() {
        TradeFixture fixture = createTradeFixture(MuSigDisputeState.MEDIATION_REQUESTED, true, true);
        tradeById.put(fixture.tradeId(), fixture.trade());
        when(muSigOpenTradeChannelService.findChannelByTradeId(fixture.tradeId())).thenReturn(Optional.empty());
        NetworkId mediator = fixture.mediator().orElseThrow().getNetworkId();
        NetworkId arbitrator = fixture.arbitrator().orElseThrow().getNetworkId();
        NetworkId otherAgent = fixture.taker().getNetworkId();
        isDisputeAgent = networkId -> networkId.getId().equals(otherAgent.getId());

        MuSigMediationStateChangeMessage ofTheMediator = new MuSigMediationStateChangeMessage("msg-mediator",
                fixture.tradeId(), mediator, MediationCaseState.OPEN, Optional.empty(), Optional.empty());
        MuSigArbitrationStateChangeMessage ofTheArbitrator = new MuSigArbitrationStateChangeMessage(
                "msg-arbitrator", fixture.tradeId(), arbitrator, ArbitrationCaseState.OPEN, Optional.empty(),
                Optional.empty());
        service.onDisputeMessage(ofTheMediator);
        service.onDisputeMessage(ofTheArbitrator);
        service.onDisputeMessage(new MuSigMediationStateChangeMessage("msg-other", fixture.tradeId(), otherAgent,
                MediationCaseState.CLOSED, Optional.empty(), Optional.empty()));
        service.onDisputeMessage(new MuSigDisputeCasePaymentDetailsRequest(fixture.tradeId(), otherAgent));

        assertThat(service.getPendingDisputeMessages(fixture.tradeId()))
                .containsExactly(ofTheMediator, ofTheArbitrator);
    }

    // Agents can still send dispute messages of made-up trade ids; the buffer of messages of unknown trades is bounded
    @Test
    void givenManyPendingDisputeMessages_whenTheBoundsAreReached_thenTheOldestAreDropped() {
        List<EnvelopePayloadMessage> messages = new ArrayList<>();
        for (int i = 0; i <= MuSigTradeDisputeService.MAX_PENDING_DISPUTE_MESSAGES_PER_TRADE; i++) {
            EnvelopePayloadMessage message = mock(EnvelopePayloadMessage.class);
            messages.add(message);
            service.addPendingDisputeMessage("trade-flooded", message);
        }
        service.addPendingDisputeMessage("trade-flooded", messages.getLast());

        assertThat(service.getPendingDisputeMessages("trade-flooded"))
                .hasSize(MuSigTradeDisputeService.MAX_PENDING_DISPUTE_MESSAGES_PER_TRADE)
                .doesNotContain(messages.getFirst())
                .endsWith(messages.getLast());

        for (int i = 0; i < MuSigTradeDisputeService.MAX_TRADES_WITH_PENDING_DISPUTE_MESSAGES; i++) {
            service.addPendingDisputeMessage("trade-" + i, mock(EnvelopePayloadMessage.class));
        }

        assertThat(service.getPendingDisputeMessages("trade-flooded")).isEmpty();
        assertThat(service.getPendingDisputeMessages("trade-0")).hasSize(1);
        assertThat(service.getPendingDisputeMessages("trade-"
                + (MuSigTradeDisputeService.MAX_TRADES_WITH_PENDING_DISPUTE_MESSAGES - 1))).hasSize(1);
    }

    // DR-12: a trader takes an arbitration result only with amounts which the arbitrator's close would have accepted:
    // at most the pot (ADR-0006 D10), never more
    @Test
    void givenSignedArbitrationResult_whenItPaysMoreThanThePot_thenItIsInvalid() throws Exception {
        KeyPair arbitratorKeyPair = KeyGeneration.generateDefaultEcKeyPair();
        UserProfile arbitrator = createUserProfile(24_001, arbitratorKeyPair);
        MuSigContract contract = createContract(createUserProfile(24_002), createUserProfile(24_003),
                Optional.of(createUserProfile(24_004)), Optional.of(arbitrator), "offer-arbitration-result",
                createNationalBankPayload("taker-dr12", "DE2401"), createNationalBankPayload("maker-dr12", "DE2402"));
        long pot = MuSigArbitrationPayoutResolver.createPayoutContext(contract).orElseThrow().totalPayoutAmount();

        assertThat(MuSigTradeDisputeService.isArbitrationResultMessageValid(contract,
                closedMessage(contract, arbitrator, arbitratorKeyPair, pot / 2, pot / 4))).isTrue();
        assertThat(MuSigTradeDisputeService.isArbitrationResultMessageValid(contract,
                closedMessage(contract, arbitrator, arbitratorKeyPair, pot, 1))).isFalse();
    }

    private static MuSigArbitrationStateChangeMessage closedMessage(MuSigContract contract,
                                                                    UserProfile arbitrator,
                                                                    KeyPair arbitratorKeyPair,
                                                                    long buyerPayout,
                                                                    long sellerPayout) throws Exception {
        MuSigArbitrationResult result = new MuSigArbitrationResult(ContractService.getContractHash(contract),
                ArbitrationResultReason.OTHER, ArbitrationPayoutDistributionType.CUSTOM_PAYOUT, buyerPayout,
                sellerPayout, Optional.empty());
        return new MuSigArbitrationStateChangeMessage("msg-dr12", "trade-dr12", arbitrator.getNetworkId(),
                ArbitrationCaseState.CLOSED, Optional.of(result),
                Optional.of(MuSigArbitrationResultService.signArbitrationResult(result, arbitratorKeyPair)));
    }

    private TradeFixture createTradeFixture(MuSigDisputeState disputeState,
                                            boolean includeMediator,
                                            boolean includeArbitrator) {
        int index = FIXTURE_SEQUENCE.incrementAndGet();
        String tradeId = UUID.randomUUID().toString();
        int offset = 100 + index;
        UserProfile maker = createUserProfile(20_000 + offset);
        UserProfile taker = createUserProfile(21_000 + offset);
        Optional<UserProfile> mediator = includeMediator ? Optional.of(createUserProfile(22_000 + offset)) : Optional.empty();
        Optional<UserProfile> arbitrator = includeArbitrator ? Optional.of(createUserProfile(23_000 + offset)) : Optional.empty();

        AccountPayload<?> takerPayload = createNationalBankPayload("taker-" + index, "DE" + offset + "01");
        AccountPayload<?> makerPayload = createNationalBankPayload("maker-" + index, "DE" + offset + "02");
        MuSigContract contract = createContract(maker, taker, mediator, arbitrator, "offer-" + tradeId, takerPayload, makerPayload);

        Identity identity = createIdentity(maker.getNetworkId(), "identity-" + tradeId);
        MuSigTrade trade = new MuSigTrade(
                contract,
                true,
                false,
                identity,
                contract.getOffer(),
                taker.getNetworkId(),
                maker.getNetworkId()
        );
        MuSigTradeDispute tradeDispute = trade.getTradeDispute();
        tradeDispute.setDisputeState(disputeState);
        MuSigTradeParty myself = trade.getMyself();
        MuSigTradeParty peer = trade.getPeer();
        MuSigTradeParty takerParty = trade.getTaker();
        MuSigTradeParty makerParty = trade.getMaker();

        return new TradeFixture(trade.getId(), trade, tradeDispute, contract, identity, myself, peer, takerParty, makerParty, maker, taker, mediator, arbitrator);
    }

    private MuSigContract createContract(UserProfile maker,
                                         UserProfile taker,
                                         Optional<UserProfile> mediator,
                                         Optional<UserProfile> arbitrator,
                                         String offerId,
                                         AccountPayload<?> takerPayloadForHash,
                                         AccountPayload<?> makerPayloadForHash) {
        Market market = new Market("BTC", "EUR", "Bitcoin", "Euro");
        PaymentMethod<?> paymentMethod = FiatPaymentMethod.fromPaymentRail(FiatPaymentRail.NATIONAL_BANK);
        List<OfferOption> accountOptions = List.of(
                new CollateralOption(0.25, 0.25),
                new AccountOption(
                        paymentMethod,
                        "0123456789abcdef0123456789abcdef01234567",
                        Optional.empty(),
                        List.of(),
                        Optional.empty(),
                        List.of(),
                        OfferOptionUtil.createSaltedAccountPayloadHash(makerPayloadForHash, offerId)
                ));
        MuSigOffer offer = new MuSigOffer(
                offerId,
                maker.getNetworkId(),
                Direction.BUY,
                market,
                new BaseSideFixedAmountSpec(100_000L),
                new MarketPriceSpec(),
                List.of(paymentMethod),
                accountOptions,
                "1.0.0"
        );
        PaymentMethodSpec<?> quoteSidePaymentMethodSpec = PaymentMethodSpecUtil.createPaymentMethodSpec(paymentMethod, "EUR");
        return new MuSigContract(
                System.currentTimeMillis(),
                offer,
                taker.getNetworkId(),
                100_000L,
                3_500_000L,
                quoteSidePaymentMethodSpec,
                OfferOptionUtil.createSaltedAccountPayloadHash(takerPayloadForHash, offerId),
                mediator,
                arbitrator,
                createPriceSpec(),
                0
        ,
        1,
        new byte[32]);
    }

    private PriceSpec createPriceSpec() {
        return new MarketPriceSpec();
    }

    private UserProfile createUserProfile(int port) {
        return createUserProfile(port, KeyGeneration.generateDefaultEcKeyPair());
    }

    private UserProfile createUserProfile(int port, KeyPair keyPair) {
        PubKey pubKey = new PubKey(keyPair.getPublic(), "key-" + port);
        AddressByTransportTypeMap addresses = new AddressByTransportTypeMap(
                Map.of(TransportType.CLEAR, LocalHostAddressTypeFacade.toLocalHostAddress(port))
        );
        NetworkId networkId = new NetworkId(addresses, pubKey);
        ProofOfWork proofOfWork = new ProofOfWork(pubKey.getHash(), 0, null, 1.0, new byte[72], 0);
        return new UserProfile(1, "nick-" + port, proofOfWork, 0, networkId, "", "", "1.0.0");
    }

    private Identity createIdentity(NetworkId networkId, String tag) {
        KeyPair keyPair = KeyGeneration.generateDefaultEcKeyPair();
        KeyBundle keyBundle = new KeyBundle(
                tag,
                keyPair,
                TorKeyGeneration.generateKeyPair(),
                I2PKeyGeneration.generateKeyPair()
        );
        return new Identity(tag, networkId, keyBundle);
    }

    private MuSigOpenTradeChannel createOpenTradeChannel(TradeFixture fixture) {
        return MuSigOpenTradeChannel.create(
                fixture.tradeId(),
                new UserIdentity(fixture.identity(), fixture.makerProfile()),
                java.util.Set.of(fixture.makerProfile(), fixture.takerProfile()),
                fixture.mediator(),
                fixture.arbitrator(),
                MuSigDisputeAgentType.NONE
        );
    }

    private MuSigOpenTradeChannel stubOpenTradeChannel(TradeFixture fixture) {
        MuSigOpenTradeChannel channel = createOpenTradeChannel(fixture);
        when(muSigOpenTradeChannelService.findChannelByTradeId(fixture.tradeId())).thenReturn(Optional.of(channel));
        return channel;
    }

    private AccountPayload<?> createNationalBankPayload(String id, String accountNr) {
        return new NationalBankAccountPayload(
                id,
                "DE",
                "EUR",
                Optional.empty(),
                Optional.empty(),
                Optional.empty(),
                Optional.empty(),
                Optional.empty(),
                accountNr,
                Optional.empty(),
                Optional.empty()
        );
    }

    private MuSigMediationResult createMediationResult() {
        return new MuSigMediationResult(
                new byte[20],
                MediationResultReason.OTHER,
                MediationPayoutDistributionType.CUSTOM_PAYOUT,
                Optional.of(60_000L),
                Optional.of(40_000L),
                Optional.empty(),
                Optional.empty()
        );
    }

    private byte[] signatureBytes() {
        return new byte[70];
    }

    private record TradeFixture(String tradeId,
                                MuSigTrade trade,
                                MuSigTradeDispute tradeDispute,
                                MuSigContract contract,
                                Identity identity,
                                MuSigTradeParty myself,
                                MuSigTradeParty peer,
                                MuSigTradeParty taker,
                                MuSigTradeParty maker,
                                UserProfile makerProfile,
                                UserProfile takerProfile,
                                Optional<UserProfile> mediator,
                                Optional<UserProfile> arbitrator) {
    }
}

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

package bisq.support.arbitration.mu_sig;

import bisq.bonded_roles.BondedRoleType;
import bisq.bonded_roles.BondedRolesService;
import bisq.bonded_roles.bonded_role.AuthorizedBondedRole;
import bisq.bonded_roles.bonded_role.AuthorizedBondedRolesService;
import bisq.chat.ChatService;
import bisq.chat.mu_sig.open_trades.MuSigOpenTradeChannel;
import bisq.chat.mu_sig.open_trades.MuSigOpenTradeChannelService;
import bisq.chat.mu_sig.open_trades.MuSigOpenTradeMessage;
import bisq.chat.priv.LeavePrivateChatManager;
import bisq.contract.ContractService;
import bisq.contract.mu_sig.MuSigContract;
import bisq.i18n.Res;
import bisq.network.NetworkService;
import bisq.network.identity.NetworkIdWithKeyPair;
import bisq.network.p2p.message.EnvelopePayloadMessage;
import bisq.persistence.DbSubDirectory;
import bisq.persistence.Persistence;
import bisq.persistence.PersistenceService;
import bisq.security.keys.KeyGeneration;
import bisq.support.arbitration.ArbitrationCaseState;
import bisq.support.arbitration.ArbitrationPayoutDistributionType;
import bisq.support.arbitration.ArbitrationResultReason;
import bisq.support.dispute.mu_sig.MuSigContractSignatures;
import bisq.support.mediation.MediationPayoutDistributionType;
import bisq.support.mediation.MediationResultReason;
import bisq.support.mediation.mu_sig.MuSigMediationPayoutResolver;
import bisq.support.mediation.mu_sig.MuSigMediationResult;
import bisq.support.mediation.mu_sig.MuSigMediationResultService;
import bisq.user.UserService;
import bisq.user.banned.BannedUserService;
import bisq.user.identity.UserIdentity;
import bisq.user.identity.UserIdentityService;
import bisq.user.profile.UserProfile;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.security.KeyPair;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.stream.Stream;

import static bisq.support.mu_sig.MuSigChatLineTestFixtures.line;
import static bisq.support.mu_sig.MuSigChatLineTestFixtures.signed;
import static bisq.support.mu_sig.MuSigChatLineTestFixtures.signedWithAnotherKey;
import static bisq.support.mu_sig.MuSigRequestSizeTestFixtures.createContract;
import static bisq.support.mu_sig.MuSigRequestSizeTestFixtures.createUserProfile;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

// The arbitrator's processing of a request and its close, through the service with stubbed network, chat and role
// services: a case is stored once, the flag of a mediation result over the pot is on the case, and the close
// signs the result which the traders check
class MuSigArbitratorServiceCaseTest {
    private static final String TRADE_ID = "trade-arbitrator-case";

    private final KeyPair mediatorKeyPair = KeyGeneration.generateDefaultEcKeyPair();
    private final KeyPair makerKeyPair = KeyGeneration.generateDefaultEcKeyPair();
    private final KeyPair takerKeyPair = KeyGeneration.generateDefaultEcKeyPair();
    private final KeyPair arbitratorKeyPair = KeyGeneration.generateDefaultEcKeyPair();
    private static final String MAKERS_USER_NAME = "maker [nym of the maker]";
    private final UserProfile maker = withUserName(createUserProfile("maker", makerKeyPair), MAKERS_USER_NAME);
    private final UserProfile taker = createUserProfile("taker", takerKeyPair);
    private final UserProfile mediator = createUserProfile("mediator", mediatorKeyPair);
    private final UserProfile arbitrator = createUserProfile("arbitrator", arbitratorKeyPair);
    private final MuSigContract contract = createContract(maker, taker, Optional.of(mediator), Optional.of(arbitrator),
            "offer-arbitrator-case");

    private NetworkService networkService;
    private MuSigOpenTradeChannelService channelService;
    private MuSigArbitratorService service;

    @BeforeEach
    void setUp() {
        PersistenceService persistenceService = mock(PersistenceService.class);
        @SuppressWarnings("unchecked")
        Persistence<MuSigArbitratorStore> persistence = mock(Persistence.class);
        when(persistence.persistAsync(any())).thenReturn(CompletableFuture.completedFuture(null));
        doReturn(persistence).when(persistenceService)
                .getOrCreatePersistence(any(), any(DbSubDirectory.class), any(MuSigArbitratorStore.class));

        networkService = mock(NetworkService.class);

        channelService = mock(MuSigOpenTradeChannelService.class);
        MuSigOpenTradeChannel channel = mock(MuSigOpenTradeChannel.class);
        when(channelService.arbitratorFindOrCreatesChannel(eq(TRADE_ID), any(), any(), any())).thenReturn(channel);
        when(channelService.findChannelByTradeId(TRADE_ID)).thenReturn(Optional.of(channel));
        ChatService chatService = mock(ChatService.class);
        when(chatService.getMuSigOpenTradeChannelService()).thenReturn(channelService);
        when(chatService.getLeavePrivateChatManager()).thenReturn(mock(LeavePrivateChatManager.class));

        UserIdentity arbitratorIdentity = mock(UserIdentity.class);
        when(arbitratorIdentity.getUserProfile()).thenReturn(arbitrator);
        when(arbitratorIdentity.getId()).thenReturn(arbitrator.getId());
        when(arbitratorIdentity.getNetworkIdWithKeyPair())
                .thenReturn(new NetworkIdWithKeyPair(arbitrator.getNetworkId(), arbitratorKeyPair));
        UserIdentityService userIdentityService = mock(UserIdentityService.class);
        when(userIdentityService.findUserIdentity(arbitrator.getId())).thenReturn(Optional.of(arbitratorIdentity));
        UserService userService = mock(UserService.class);
        when(userService.getUserIdentityService()).thenReturn(userIdentityService);
        when(userService.getBannedUserService()).thenReturn(mock(BannedUserService.class));

        AuthorizedBondedRolesService rolesService = mock(AuthorizedBondedRolesService.class);
        when(rolesService.getAuthorizedBondedRoleStream(true)).thenAnswer(invocation -> Stream.of(
                role(BondedRoleType.MEDIATOR, mediator), role(BondedRoleType.ARBITRATOR, arbitrator)));
        BondedRolesService bondedRolesService = mock(BondedRolesService.class);
        when(bondedRolesService.getAuthorizedBondedRolesService()).thenReturn(rolesService);

        service = new MuSigArbitratorService(persistenceService, networkService, chatService, userService,
                bondedRolesService);
    }

    // The arbitrator's own chat gets one line which names the requester by the user name, as the other lines of a case
    // do: a nickname is not unique, the user name adds the nym to a shared one. The lines for the traders ("You
    // requested...", "Your trade peer requested...") are written in the view of a trader and do not fit the arbitrator
    @Test
    void aRequestAddsOneLineToTheAgentsChatWhichNamesTheRequesterByTheUserName() throws Exception {
        Res.setAndApplyLanguageTag("en");

        service.onMessage(signedRequest(noPayout()));

        ArgumentCaptor<String> text = ArgumentCaptor.forClass(String.class);
        verify(channelService).addArbitrationOpenedMessage(any(), text.capture());
        assertThat(Res.decode(text.getValue())).isEqualTo(Res.get("authorizedRole.arbitrator.message.caseOpened", MAKERS_USER_NAME));
    }

    @Test
    void givenAcceptedRequest_whenProcessed_thenTheCaseIsStoredOnceAndTheDuplicateIsIgnored() throws Exception {
        MuSigArbitrationRequest request = signedRequest(noPayout());

        service.onMessage(request);
        service.onMessage(request);

        assertThat(service.getArbitrationCases()).hasSize(1);
        MuSigArbitrationCase arbitrationCase = storedCase();
        assertThat(arbitrationCase.getArbitrationCaseState()).isEqualTo(ArbitrationCaseState.OPEN);
        assertThat(arbitrationCase.isMediationPayoutsValid()).isTrue();
        // The open message to the requester and to the peer, once
        verify(networkService, times(2)).confidentialSend(any(MuSigArbitrationStateChangeMessage.class), any(),
                any(NetworkIdWithKeyPair.class));
    }

    // The appeal can be against a mediator who signed more than the pot. The case opens, with the flag on it
    @Test
    void givenMediationResultOverThePot_whenTheCaseOpens_thenTheCaseIsFlagged() throws Exception {
        long total = MuSigMediationPayoutResolver.createPayoutContext(contract).orElseThrow().totalPayoutAmount();
        MuSigMediationResult overpaying = mediationResult(MediationPayoutDistributionType.CUSTOM_PAYOUT,
                Optional.of(total), Optional.of(1L));

        service.onMessage(signedRequest(overpaying));

        assertThat(storedCase().isMediationPayoutsValid()).isFalse();
    }

    @Test
    void givenRequestWithoutTheTradersSignatures_whenReceived_thenNoCaseIsStored() throws Exception {
        MuSigMediationResult result = noPayout();
        MuSigArbitrationRequest unsigned = new MuSigArbitrationRequest(TRADE_ID, contract, result,
                MuSigMediationResultService.signMediationResult(result, mediatorKeyPair), maker, taker, List.of(),
                arbitrator.getNetworkId());

        service.onMessage(unsigned);

        assertThat(service.getArbitrationCases()).isEmpty();
    }

    @Test
    void givenOpenCase_whenTheArbitratorCloses_thenTheResultIsSignedAndSent() throws Exception {
        service.onMessage(signedRequest(noPayout()));
        MuSigArbitrationCase arbitrationCase = storedCase();
        long total = MuSigMediationPayoutResolver.createPayoutContext(contract).orElseThrow().totalPayoutAmount();
        MuSigArbitrationResult result = MuSigArbitratorService.createMuSigArbitrationResult(contract,
                ArbitrationResultReason.OTHER, ArbitrationPayoutDistributionType.CUSTOM_PAYOUT, total - 1_000, 1_000,
                Optional.empty());

        service.closeArbitrationCase(arbitrationCase, result);

        assertThat(arbitrationCase.getArbitrationCaseState()).isEqualTo(ArbitrationCaseState.CLOSED);
        assertThat(arbitrationCase.getMuSigArbitrationResult()).contains(result);
        byte[] signature = arbitrationCase.getArbitrationResultSignature().orElseThrow();
        assertThat(MuSigArbitrationResultService.verifyArbitrationResult(result, signature, contract,
                arbitratorKeyPair.getPublic())).isTrue();
        ArgumentCaptor<EnvelopePayloadMessage> sent = ArgumentCaptor.forClass(EnvelopePayloadMessage.class);
        // Two open messages and two close messages
        verify(networkService, times(4)).confidentialSend(sent.capture(), any(), any(NetworkIdWithKeyPair.class));
        assertThat(sent.getAllValues()).map(MuSigArbitrationStateChangeMessage.class::cast)
                .filteredOn(message -> message.getArbitrationCaseState() == ArbitrationCaseState.CLOSED)
                .hasSize(2)
                .allSatisfy(message -> assertThat(message.getMuSigArbitrationResult()).contains(result));
    }

    // The arbitrator takes only the signed lines of the traders into its channel. A request carries the chat as
    // the requester saw it, so a requester could otherwise add lines in the name of the peer.
    @Test
    void givenLinesInTheNameOfThePeer_whenTheCaseOpens_thenOnlyTheSignedLinesOfTheTradersAreImported()
            throws Exception {
        MuSigOpenTradeMessage makersLine = signed(line(TRADE_ID, "line-1", maker, taker, "I paid"), makerKeyPair);
        MuSigOpenTradeMessage takersLine = signed(line(TRADE_ID, "line-2", taker, maker, "Nothing arrived"),
                takerKeyPair);
        MuSigOpenTradeMessage unsignedInTheTakersName = line(TRADE_ID, "line-3", taker, maker, "It arrived");
        MuSigOpenTradeMessage forgedInTheTakersName = signedWithAnotherKey(
                line(TRADE_ID, "line-4", taker, maker, "It arrived"), makerKeyPair);

        service.onMessage(signedRequest(noPayout(),
                List.of(makersLine, takersLine, unsignedInTheTakersName, forgedInTheTakersName)));

        assertThat(service.getArbitrationCases()).hasSize(1);
        ArgumentCaptor<MuSigOpenTradeMessage> imported = ArgumentCaptor.forClass(MuSigOpenTradeMessage.class);
        verify(channelService, times(2)).addMessage(imported.capture(), any());
        assertThat(imported.getAllValues()).containsExactlyInAnyOrder(makersLine, takersLine);
    }

    private MuSigArbitrationCase storedCase() {
        return service.getArbitrationCases().stream()
                .filter(arbitrationCase -> arbitrationCase.getMuSigArbitrationRequest().getTradeId().equals(TRADE_ID))
                .findAny()
                .orElseThrow();
    }

    private MuSigArbitrationRequest signedRequest(MuSigMediationResult result) throws Exception {
        return signedRequest(result, List.of());
    }

    private MuSigArbitrationRequest signedRequest(MuSigMediationResult result,
                                                  List<MuSigOpenTradeMessage> chatMessages) throws Exception {
        ContractService contractService = new ContractService(null);
        return new MuSigArbitrationRequest(TRADE_ID, contract, result,
                MuSigMediationResultService.signMediationResult(result, mediatorKeyPair), maker, taker, chatMessages,
                arbitrator.getNetworkId(),
                Optional.of(new MuSigContractSignatures(contractService.signContract(contract, makerKeyPair),
                        contractService.signContract(contract, takerKeyPair))));
    }

    private MuSigMediationResult noPayout() {
        return mediationResult(MediationPayoutDistributionType.NO_PAYOUT, Optional.empty(), Optional.empty());
    }

    private MuSigMediationResult mediationResult(MediationPayoutDistributionType type,
                                                 Optional<Long> buyer,
                                                 Optional<Long> seller) {
        return new MuSigMediationResult(ContractService.getContractHash(contract), MediationResultReason.OTHER, type,
                buyer, seller, Optional.empty(), Optional.empty());
    }

    private static AuthorizedBondedRole role(BondedRoleType type, UserProfile profile) {
        AuthorizedBondedRole role = mock(AuthorizedBondedRole.class);
        when(role.getBondedRoleType()).thenReturn(type);
        when(role.getProfileId()).thenReturn(profile.getId());
        return role;
    }

    // The user name of a real profile comes from the profile service, which these tests do not start
    private static UserProfile withUserName(UserProfile profile, String userName) {
        UserProfile withUserName = spy(profile);
        doReturn(userName).when(withUserName).getUserName();
        return withUserName;
    }
}

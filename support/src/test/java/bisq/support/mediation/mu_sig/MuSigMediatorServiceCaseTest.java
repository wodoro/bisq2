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

package bisq.support.mediation.mu_sig;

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
import bisq.persistence.DbSubDirectory;
import bisq.persistence.Persistence;
import bisq.persistence.PersistenceService;
import bisq.security.keys.KeyGeneration;
import bisq.support.dispute.mu_sig.MuSigContractSignatures;
import bisq.support.dispute.mu_sig.MuSigDisputeCaseDataMessage;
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
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

// The mediator takes only the signed lines of the two traders into its channel, from the requester's request and
// from the peer's case data. Each copy of the chat comes from an interested party, through the service with stubbed
// network, chat and role services.
class MuSigMediatorServiceCaseTest {
    private static final String TRADE_ID = "trade-mediator-case";

    private final KeyPair makerKeyPair = KeyGeneration.generateDefaultEcKeyPair();
    private final KeyPair takerKeyPair = KeyGeneration.generateDefaultEcKeyPair();
    private final KeyPair mediatorKeyPair = KeyGeneration.generateDefaultEcKeyPair();
    private static final String MAKERS_USER_NAME = "maker [nym of the maker]";
    private final UserProfile maker = withUserName(createUserProfile("maker", makerKeyPair), MAKERS_USER_NAME);
    private final UserProfile taker = createUserProfile("taker", takerKeyPair);
    private final UserProfile mediator = createUserProfile("mediator", mediatorKeyPair);
    private final MuSigContract contract = createContract(maker, taker, Optional.of(mediator), Optional.empty(),
            "offer-mediator-case");

    private MuSigOpenTradeChannelService channelService;
    private MuSigMediatorService service;

    @BeforeEach
    void setUp() {
        PersistenceService persistenceService = mock(PersistenceService.class);
        @SuppressWarnings("unchecked")
        Persistence<MuSigMediatorStore> persistence = mock(Persistence.class);
        when(persistence.persistAsync(any())).thenReturn(CompletableFuture.completedFuture(null));
        doReturn(persistence).when(persistenceService)
                .getOrCreatePersistence(any(), any(DbSubDirectory.class), any(MuSigMediatorStore.class));

        channelService = mock(MuSigOpenTradeChannelService.class);
        MuSigOpenTradeChannel channel = mock(MuSigOpenTradeChannel.class);
        when(channel.getMediator()).thenReturn(Optional.of(mediator));
        when(channelService.mediatorFindOrCreatesChannel(eq(TRADE_ID), any(), any(), any())).thenReturn(channel);
        when(channelService.findChannelByTradeId(TRADE_ID)).thenReturn(Optional.of(channel));
        ChatService chatService = mock(ChatService.class);
        when(chatService.getMuSigOpenTradeChannelService()).thenReturn(channelService);
        when(chatService.getLeavePrivateChatManager()).thenReturn(mock(LeavePrivateChatManager.class));

        UserIdentity mediatorIdentity = mock(UserIdentity.class);
        when(mediatorIdentity.getUserProfile()).thenReturn(mediator);
        when(mediatorIdentity.getId()).thenReturn(mediator.getId());
        when(mediatorIdentity.getNetworkIdWithKeyPair())
                .thenReturn(new NetworkIdWithKeyPair(mediator.getNetworkId(), mediatorKeyPair));
        UserIdentityService userIdentityService = mock(UserIdentityService.class);
        when(userIdentityService.findUserIdentity(mediator.getId())).thenReturn(Optional.of(mediatorIdentity));
        UserService userService = mock(UserService.class);
        when(userService.getUserIdentityService()).thenReturn(userIdentityService);
        when(userService.getBannedUserService()).thenReturn(mock(BannedUserService.class));

        AuthorizedBondedRole mediatorRole = mock(AuthorizedBondedRole.class);
        when(mediatorRole.getBondedRoleType()).thenReturn(BondedRoleType.MEDIATOR);
        when(mediatorRole.getProfileId()).thenReturn(mediator.getId());
        AuthorizedBondedRolesService rolesService = mock(AuthorizedBondedRolesService.class);
        when(rolesService.getAuthorizedBondedRoleStream(true)).thenAnswer(invocation -> Stream.of(mediatorRole));
        BondedRolesService bondedRolesService = mock(BondedRolesService.class);
        when(bondedRolesService.getAuthorizedBondedRolesService()).thenReturn(rolesService);

        service = new MuSigMediatorService(persistenceService, mock(NetworkService.class), chatService, userService,
                bondedRolesService);
    }

    // The mediator's own chat gets one line which names the requester by the user name, as the other lines of a case
    // do: a nickname is not unique, the user name adds the nym to a shared one. The lines for the traders ("You
    // requested...", "Your trade peer requested...") are written in the view of a trader and do not fit the mediator
    @Test
    void aRequestAddsOneLineToTheAgentsChatWhichNamesTheRequesterByTheUserName() throws Exception {
        Res.setAndApplyLanguageTag("en");

        service.onMessage(request(List.of()));

        ArgumentCaptor<String> text = ArgumentCaptor.forClass(String.class);
        verify(channelService).addMediationOpenedMessage(any(), text.capture());
        assertThat(Res.decode(text.getValue())).isEqualTo(Res.get("authorizedRole.mediator.message.caseOpened", MAKERS_USER_NAME));
    }

    @Test
    void theRequestersLinesInThePeersNameAreNotImported() throws Exception {
        MuSigOpenTradeMessage makersLine = signed(line(TRADE_ID, "line-1", maker, taker, "I paid"), makerKeyPair);
        MuSigOpenTradeMessage takersLine = signed(line(TRADE_ID, "line-2", taker, maker, "Nothing arrived"),
                takerKeyPair);
        MuSigOpenTradeMessage unsignedInTheTakersName = line(TRADE_ID, "line-3", taker, maker, "It arrived");
        MuSigOpenTradeMessage forgedInTheTakersName = signedWithAnotherKey(
                line(TRADE_ID, "line-4", taker, maker, "It arrived"), makerKeyPair);

        service.onMessage(request(List.of(makersLine, takersLine, unsignedInTheTakersName, forgedInTheTakersName)));

        assertThat(service.getMediationCases()).hasSize(1);
        assertThat(importedLines(2)).containsExactlyInAnyOrder(makersLine, takersLine);
    }

    // The peer's copy holds the mediator's own lines and the notes which the peer's node added in the mediator's name
    @Test
    void thePeersCopyAddsOnlyItsSignedLinesOfTheTraders() throws Exception {
        service.onMessage(request(List.of()));
        clearInvocations(channelService);
        MuSigOpenTradeMessage takersLine = signed(line(TRADE_ID, "line-5", taker, maker, "Nothing arrived"),
                takerKeyPair);
        MuSigOpenTradeMessage unsignedInTheMakersName = line(TRADE_ID, "line-6", maker, taker, "I did not pay");
        MuSigOpenTradeMessage forgedInTheMakersName = signedWithAnotherKey(
                line(TRADE_ID, "line-7", maker, taker, "I did not pay"), takerKeyPair);
        MuSigOpenTradeMessage inTheMediatorsName = line(TRADE_ID, "line-8", mediator, taker, "Pay the taker");
        MuSigOpenTradeMessage signedByTheMediator = signed(line(TRADE_ID, "line-9", mediator, taker, "Hello"),
                mediatorKeyPair);

        service.onMessage(new MuSigDisputeCaseDataMessage(TRADE_ID, taker.getNetworkId(),
                ContractService.getContractHash(contract),
                List.of(takersLine, unsignedInTheMakersName, forgedInTheMakersName, inTheMediatorsName,
                        signedByTheMediator)));

        assertThat(importedLines(1)).containsExactly(takersLine);
    }

    private List<MuSigOpenTradeMessage> importedLines(int count) {
        ArgumentCaptor<MuSigOpenTradeMessage> imported = ArgumentCaptor.forClass(MuSigOpenTradeMessage.class);
        verify(channelService, times(count)).addMessage(imported.capture(), any());
        return imported.getAllValues();
    }

    // The maker requests, the taker is the peer
    private MuSigMediationRequest request(List<MuSigOpenTradeMessage> chatMessages) throws Exception {
        ContractService contractService = new ContractService(null);
        return new MuSigMediationRequest(TRADE_ID, contract, maker, taker, chatMessages, mediator.getNetworkId(),
                Optional.of(new MuSigContractSignatures(contractService.signContract(contract, makerKeyPair),
                        contractService.signContract(contract, takerKeyPair))));
    }

    // The user name of a real profile comes from the profile service, which these tests do not start
    private static UserProfile withUserName(UserProfile profile, String userName) {
        UserProfile withUserName = spy(profile);
        doReturn(userName).when(withUserName).getUserName();
        return withUserName;
    }
}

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

package bisq.desktop.main.content.authorized_role;

import bisq.chat.notifications.ChatNotificationService;
import bisq.common.observable.Observable;
import bisq.contract.mu_sig.MuSigContract;
import bisq.desktop.ServiceProvider;
import bisq.desktop.common.Transitions;
import bisq.desktop.components.cathash.CatHash;
import bisq.desktop.components.cathash.JavaFxCatHashService;
import bisq.desktop.main.content.mu_sig.MuSigDesktopTestTrades;
import bisq.network.identity.NetworkId;
import bisq.security.pow.ProofOfWork;
import bisq.settings.SettingsService;
import bisq.support.arbitration.ArbitrationCaseState;
import bisq.support.arbitration.mu_sig.MuSigArbitrationCase;
import bisq.support.arbitration.mu_sig.MuSigArbitrationRequest;
import bisq.support.mediation.MediationCaseState;
import bisq.support.mediation.mu_sig.MuSigMediationCase;
import bisq.support.mediation.mu_sig.MuSigMediationRequest;
import bisq.user.profile.UserProfile;

import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;

import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.when;

/**
 * MuSig dispute cases for tests of the agent screens: the taker of {@link MuSigDesktopTestTrades} requested the case.
 * A case has the state, the result and the chat membership which the screens observe.
 */
public final class DisputeCaseTestData {
    private DisputeCaseTestData() {
    }

    // The app sets these services at its start; the tests show no animations, and profiles without icon
    public static void setUpServices() {
        SettingsService settingsService = mock(SettingsService.class);
        when(settingsService.getUseAnimations()).thenReturn(new Observable<>(false));
        Transitions.setSettingsService(settingsService);
        CatHash.setDelegate(mock(JavaFxCatHashService.class));
    }

    public static void resetServices() {
        CatHash.setDelegate(null);
        Transitions.setSettingsService(null);
    }

    // The notifications which a list item observes. A mock would keep each observer it is called with, and with it the
    // view which shows the item.
    public static ServiceProvider serviceProvider() {
        ServiceProvider serviceProvider = mock(ServiceProvider.class, RETURNS_DEEP_STUBS);
        ChatNotificationService chatNotificationService = serviceProvider.getChatService().getChatNotificationService();
        when(chatNotificationService.getNotConsumedNotifications()).thenAnswer(invocation -> Stream.empty());
        doReturn(new Observable<>()).when(chatNotificationService).getChangedNotification();
        return serviceProvider;
    }

    public static MuSigMediationCase mediationCase(String tradeId,
                                                   String makerName,
                                                   String takerName,
                                                   Observable<MediationCaseState> state,
                                                   Observable<Boolean> hasLeftChat) {
        MuSigContract contract = MuSigDesktopTestTrades.takersTrade("offer-" + tradeId).getContract();
        UserProfile maker = userProfile(contract.getMaker().getNetworkId(), makerName);
        UserProfile taker = userProfile(contract.getTaker().getNetworkId(), takerName);
        MuSigMediationRequest request = mock(MuSigMediationRequest.class);
        when(request.getTradeId()).thenReturn(tradeId);
        when(request.getContract()).thenReturn(contract);
        when(request.getRequester()).thenReturn(taker);
        when(request.getPeer()).thenReturn(maker);
        MuSigMediationCase mediationCase = mock(MuSigMediationCase.class);
        when(mediationCase.getMuSigMediationRequest()).thenReturn(request);
        when(mediationCase.getMediationCaseState()).thenAnswer(invocation -> state.get());
        doReturn(state).when(mediationCase).mediationCaseStateObservable();
        doReturn(new Observable<>(Optional.empty())).when(mediationCase).muSigMediationResultObservable();
        doReturn(new Observable<>(Optional.empty())).when(mediationCase).takerAccountPayloadObservable();
        doReturn(new Observable<>(Optional.empty())).when(mediationCase).makerAccountPayloadObservable();
        doReturn(new Observable<>(List.of())).when(mediationCase).issuesObservable();
        when(mediationCase.hasMediatorLeftChat()).thenAnswer(invocation -> hasLeftChat.get());
        doReturn(hasLeftChat).when(mediationCase).mediatorHasLeftChatObservable();
        return mediationCase;
    }

    public static MuSigArbitrationCase arbitrationCase(String tradeId,
                                                       String makerName,
                                                       String takerName,
                                                       Observable<ArbitrationCaseState> state,
                                                       Observable<Boolean> hasLeftChat) {
        MuSigContract contract = MuSigDesktopTestTrades.takersTrade("offer-" + tradeId).getContract();
        UserProfile maker = userProfile(contract.getMaker().getNetworkId(), makerName);
        UserProfile taker = userProfile(contract.getTaker().getNetworkId(), takerName);
        MuSigArbitrationRequest request = mock(MuSigArbitrationRequest.class);
        when(request.getTradeId()).thenReturn(tradeId);
        when(request.getContract()).thenReturn(contract);
        when(request.getRequester()).thenReturn(taker);
        when(request.getPeer()).thenReturn(maker);
        MuSigArbitrationCase arbitrationCase = mock(MuSigArbitrationCase.class);
        when(arbitrationCase.getMuSigArbitrationRequest()).thenReturn(request);
        when(arbitrationCase.getArbitrationCaseState()).thenAnswer(invocation -> state.get());
        doReturn(state).when(arbitrationCase).arbitrationCaseStateObservable();
        doReturn(new Observable<>(Optional.empty())).when(arbitrationCase).muSigArbitrationResultObservable();
        doReturn(new Observable<>(Optional.empty())).when(arbitrationCase).takerAccountPayloadObservable();
        doReturn(new Observable<>(Optional.empty())).when(arbitrationCase).makerAccountPayloadObservable();
        doReturn(new Observable<>(List.of())).when(arbitrationCase).issuesObservable();
        when(arbitrationCase.hasArbitratorLeftChat()).thenAnswer(invocation -> hasLeftChat.get());
        doReturn(hasLeftChat).when(arbitrationCase).arbitratorHasLeftChatObservable();
        return arbitrationCase;
    }

    private static UserProfile userProfile(NetworkId networkId, String name) {
        ProofOfWork proofOfWork = new ProofOfWork(networkId.getPubKey().getHash(), 0, null, 1.0, new byte[72], 0);
        // The user name of a profile comes from the application's UserProfileService, which a unit test has not
        UserProfile userProfile = spy(new UserProfile(1, name, proofOfWork, 0, networkId, "", "", "1.0.0"));
        doReturn(name).when(userProfile).getUserName();
        return userProfile;
    }
}

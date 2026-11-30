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

package bisq.trade.bisq_easy;

import bisq.bonded_roles.release.AppType;
import bisq.bonded_roles.security_manager.alert.AlertType;
import bisq.bonded_roles.security_manager.alert.AuthorizedAlertData;
import bisq.chat.bisq_easy.open_trades.BisqEasyOpenTradeChannelService;
import bisq.common.observable.collection.ObservableSet;
import bisq.network.NetworkService;
import bisq.network.identity.NetworkId;
import bisq.network.p2p.services.confidential.ConfidentialMessageService;
import bisq.trade.ServiceProvider;
import bisq.trade.bisq_easy.protocol.messages.BisqEasyTradeMessage;
import bisq.user.banned.BannedUserService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.stubbing.Answer;

import java.util.List;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockingDetails;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * "Same restrictions as a new message" in docs/specifications/network/startup-replay.md: the trade service subscribes
 * to confidential messages at startup, and the subscription replays the messages which the node processed before, for
 * example from its mailbox. A replayed trade message must not pass a halt of trading which the node knows.
 */
class BisqEasyTradeServiceStartupReplayRestrictionTest {
    private ServiceProvider serviceProvider;
    private ObservableSet<AuthorizedAlertData> alerts;
    private BannedUserService bannedUserService;
    private BisqEasyTradeMessage replayedMessage;
    private BisqEasyTradeService service;

    @BeforeEach
    void setUp() {
        serviceProvider = mock(ServiceProvider.class, RETURNS_DEEP_STUBS);
        alerts = new ObservableSet<>();
        when(serviceProvider.getBondedRolesService().getAlertService().getAuthorizedAlertDataSet()).thenReturn(alerts);
        BisqEasyOpenTradeChannelService channelService = mock(BisqEasyOpenTradeChannelService.class);
        when(serviceProvider.getChatService().getBisqEasyOpenTradeChannelService()).thenReturn(channelService);
        when(channelService.getChannels()).thenReturn(new ObservableSet<>());
        bannedUserService = mock(BannedUserService.class);
        when(serviceProvider.getUserService().getBannedUserService()).thenReturn(bannedUserService);

        NetworkId sender = mock(NetworkId.class);
        replayedMessage = mock(BisqEasyTradeMessage.class);
        when(replayedMessage.getTradeId()).thenReturn("tradeId");
        when(replayedMessage.getSender()).thenReturn(sender);
        // The subscription replays the processed messages to the new listener before it returns
        NetworkService networkService = serviceProvider.getNetworkService();
        doAnswer(invocation -> {
            invocation.<ConfidentialMessageService.Listener>getArgument(0).onMessage(replayedMessage);
            return null;
        }).when(networkService).subscribeToConfidentialMessages(any());

        service = new BisqEasyTradeService(serviceProvider, AppType.DESKTOP);
    }

    @AfterEach
    void tearDown() {
        service.shutdown();
    }

    @Test
    void replayedTradeMessageIsIgnoredDuringAStoredHaltOfTrading() {
        alerts.add(haltOfTrading());

        service.initialize();

        // The service checks the sender only after the trade restrictions
        verify(bannedUserService, never()).isUserProfileBanned(any(NetworkId.class));
    }

    @Test
    void replayedTradeMessageIsProcessedWithoutRestriction() {
        service.initialize();

        verify(bannedUserService).isUserProfileBanned(replayedMessage.getSender());
    }

    // The restriction is read at the arrival of a message, without the lock of the recompute. One change of the
    // alerts which ends a halt and starts a minimum version above the running version must never read as
    // unrestricted while the recompute runs, so a message which arrives meanwhile is dropped
    @Test
    void aMessageArrivingDuringAChangeFromAHaltToAMinimumVersionIsIgnored() {
        service.initialize();
        alerts.add(haltOfTrading());
        NetworkId probeSender = mock(NetworkId.class);
        BisqEasyTradeMessage probe = mock(BisqEasyTradeMessage.class);
        when(probe.getTradeId()).thenReturn("probeTradeId");
        when(probe.getSender()).thenReturn(probeSender);
        List<Boolean> passedTheRestriction = new CopyOnWriteArrayList<>();
        AuthorizedAlertData minimumVersion = spy(minimumVersionForTrading("99.0.0"));
        // The recompute reads the halt and the minimum version of the alert, in either order, so each read shows what
        // an arriving message would see at that moment. The service checks the sender only after the restrictions.
        Answer<Object> probeTheRestriction = invocation -> {
            long before = senderChecksOf(probeSender);
            try {
                service.onMessage(probe);
            } catch (RuntimeException ignore) {
                // A message which passed the restriction may fail later at the mocks; the probe only reads the check
            }
            passedTheRestriction.add(senderChecksOf(probeSender) > before);
            return invocation.callRealMethod();
        };
        doAnswer(probeTheRestriction).when(minimumVersion).isHaltTrading();
        doAnswer(probeTheRestriction).when(minimumVersion).getMinVersion();

        alerts.setAll(List.of(minimumVersion));

        assertThat(passedTheRestriction).isNotEmpty().containsOnly(false);
        service.onMessage(probe);
        assertThat(senderChecksOf(probeSender)).isZero();
    }

    // The halt and the minimum version come from one copy of the alerts. A set which shows its content to its first
    // stream only stands for a change between two reads: two reads would combine no halt with no minimum version
    @Test
    void theRestrictionIsComputedFromOneReadOfTheAlerts() {
        ObservableSet<AuthorizedAlertData> changingAlerts = new ObservableSet<>(List.of(
                minimumVersionForTrading("99.0.0"))) {
            private final AtomicInteger streams = new AtomicInteger();

            @Override
            public Stream<AuthorizedAlertData> stream() {
                return streams.getAndIncrement() == 0 ? super.stream() : Stream.empty();
            }
        };
        when(serviceProvider.getBondedRolesService().getAlertService().getAuthorizedAlertDataSet())
                .thenReturn(changingAlerts);

        service.initialize();

        verify(bannedUserService, never()).isUserProfileBanned(any(NetworkId.class));
    }

    private long senderChecksOf(NetworkId sender) {
        return mockingDetails(bannedUserService).getInvocations().stream()
                .filter(invocation -> invocation.getMethod().getName().equals("isUserProfileBanned"))
                .filter(invocation -> invocation.getArguments()[0] == sender)
                .count();
    }

    private static AuthorizedAlertData haltOfTrading() {
        return new AuthorizedAlertData("alertId",
                System.currentTimeMillis(),
                AlertType.EMERGENCY,
                Optional.empty(),
                Optional.of("Trading is halted"),
                true,
                false,
                Optional.empty(),
                Optional.empty(),
                "1".repeat(40),
                false,
                Optional.empty(),
                AppType.DESKTOP);
    }

    private static AuthorizedAlertData minimumVersionForTrading(String minVersion) {
        return new AuthorizedAlertData("minVersionAlertId",
                System.currentTimeMillis() + 1,
                AlertType.EMERGENCY,
                Optional.empty(),
                Optional.of("Update to trade"),
                false,
                true,
                Optional.of(minVersion),
                Optional.empty(),
                "1".repeat(40),
                false,
                Optional.empty(),
                AppType.DESKTOP);
    }
}

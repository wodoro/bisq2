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

package bisq.trade.mu_sig.grpc;

import bisq.common.application.DevMode;
import bisq.common.bitcoin.BitcoinNetwork;
import bisq.common.mu_sig.MuSigDaemonInfo;
import bisq.musigd.protobuf.GetInfoResponse;
import bisq.musigd.protobuf.Network;
import bisq.musigd.protobuf.Readiness;
import bisq.trade.mu_sig.protocol.MuSigProtocol;
import bisq.wallet.musigd.MusigdChannel;
import bisq.wallet.musigd.MusigdCookieException;
import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static bisq.trade.TestLogs.loggedEvents;
import static org.assertj.core.api.Assertions.assertThat;

// The provider is the one place that replaces the former "DevMode ? REGTEST : MAINNET" of TradeService, until musigd
// reports its info (bisq-musig ADR-0009 D5). These tests pin its answers in both modes.
class MuSigDaemonInfoProviderTest {
    // A provider whose daemon never answers keeps the assumption
    private final MuSigDaemonInfoProvider provider = new MuSigDaemonInfoProvider(MuSigDaemonInfoProvider.Reply::silent);
    private boolean wasDevMode;

    @BeforeEach
    void saveDevMode() {
        wasDevMode = DevMode.isDevMode();
    }

    @AfterEach
    void restoreDevMode() {
        DevMode.setDevMode(wasDevMode);
    }

    @Test
    void devModeAssumesARegtestDaemonOfThisProtocolVersion() {
        DevMode.setDevMode(true);

        MuSigDaemonInfo daemonInfo = provider.findDaemonInfo().orElseThrow();

        assertThat(daemonInfo.getNetwork()).isEqualTo(BitcoinNetwork.REGTEST);
        assertThat(daemonInfo.supports(MuSigProtocol.VERSION)).isTrue();
        assertThat(provider.getTradeNetwork()).isEqualTo(BitcoinNetwork.REGTEST);
    }

    @Test
    void outsideDevModeTheDaemonIsUnknownAndTheTradeNetworkIsMainnet() {
        DevMode.setDevMode(false);

        assertThat(provider.findDaemonInfo()).isEmpty();
        assertThat(provider.getTradeNetwork()).isEqualTo(BitcoinNetwork.MAINNET);
    }

    @Test
    void aReportReplacesTheDevModeAssumption() {
        DevMode.setDevMode(true);
        MuSigDaemonInfo signet = new MuSigDaemonInfo(BitcoinNetwork.TESTNET, Set.of(MuSigProtocol.VERSION), false);
        MuSigDaemonInfoProvider reporting = new MuSigDaemonInfoProvider(() -> MuSigDaemonInfoProvider.Reply.reported(signet));

        reporting.poll();

        assertThat(reporting.findDaemonInfo()).contains(signet);
        assertThat(reporting.getTradeNetwork()).isEqualTo(BitcoinNetwork.TESTNET);
    }

    @Test
    void outsideDevModeOnlyAReportMakesTheDaemonKnown() {
        DevMode.setDevMode(false);
        MuSigDaemonInfo mainnet = new MuSigDaemonInfo(BitcoinNetwork.MAINNET, Set.of(MuSigProtocol.VERSION), true);
        MuSigDaemonInfoProvider reporting = new MuSigDaemonInfoProvider(() -> MuSigDaemonInfoProvider.Reply.reported(mainnet));

        assertThat(reporting.findDaemonInfo()).isEmpty();
        reporting.poll();

        assertThat(reporting.findDaemonInfo()).contains(mainnet);
    }

    // After a report the assumption no longer applies: a daemon which stops answering is unknown, also in dev mode,
    // but only after SILENT_POLLS_UNTIL_UNKNOWN polls in a row without an answer
    @Test
    void aDaemonWhichStopsAnsweringIsUnknownAfterSeveralSilentPollsAndEachChangeIsAnnounced() {
        DevMode.setDevMode(true);
        MuSigDaemonInfo regtest = new MuSigDaemonInfo(BitcoinNetwork.REGTEST, Set.of(MuSigProtocol.VERSION), true);
        AtomicReference<MuSigDaemonInfoProvider.Reply> answer =
                new AtomicReference<>(MuSigDaemonInfoProvider.Reply.reported(regtest));
        MuSigDaemonInfoProvider reporting = new MuSigDaemonInfoProvider(answer::get);
        AtomicInteger changes = new AtomicInteger();
        reporting.addChangeListener(changes::incrementAndGet);
        int afterRegistration = changes.get();

        reporting.poll();
        reporting.poll();
        answer.set(MuSigDaemonInfoProvider.Reply.silent());
        for (int i = 1; i < MuSigDaemonInfoProvider.SILENT_POLLS_UNTIL_UNKNOWN; i++) {
            reporting.poll();
            assertThat(reporting.findDaemonInfo()).as("silent poll %d", i).contains(regtest);
        }
        reporting.poll();

        assertThat(reporting.findDaemonInfo()).isEmpty();
        assertThat(changes.get() - afterRegistration).isEqualTo(2);
    }

    // One lost answer keeps the last report, so the gate does not close and withdraw the offers
    @Test
    void anAnswerBetweenSilentPollsStartsTheCountAgain() {
        DevMode.setDevMode(false);
        MuSigDaemonInfo mainnet = new MuSigDaemonInfo(BitcoinNetwork.MAINNET, Set.of(MuSigProtocol.VERSION), true);
        AtomicReference<MuSigDaemonInfoProvider.Reply> answer =
                new AtomicReference<>(MuSigDaemonInfoProvider.Reply.reported(mainnet));
        MuSigDaemonInfoProvider reporting = new MuSigDaemonInfoProvider(answer::get);
        reporting.poll();

        for (int round = 0; round < 3; round++) {
            answer.set(MuSigDaemonInfoProvider.Reply.silent());
            for (int i = 1; i < MuSigDaemonInfoProvider.SILENT_POLLS_UNTIL_UNKNOWN; i++) {
                reporting.poll();
            }
            answer.set(MuSigDaemonInfoProvider.Reply.reported(mainnet));
            reporting.poll();
        }

        assertThat(reporting.findDaemonInfo()).contains(mainnet);
    }

    // A refused cookie, another daemon run or an unusable answer is definite and takes effect at once
    @Test
    void aDefiniteRefusalMakesTheDaemonUnknownAtOnce() {
        DevMode.setDevMode(false);
        MuSigDaemonInfo mainnet = new MuSigDaemonInfo(BitcoinNetwork.MAINNET, Set.of(MuSigProtocol.VERSION), true);
        AtomicReference<MuSigDaemonInfoProvider.Reply> answer =
                new AtomicReference<>(MuSigDaemonInfoProvider.Reply.reported(mainnet));
        MuSigDaemonInfoProvider reporting = new MuSigDaemonInfoProvider(answer::get);
        reporting.poll();

        answer.set(MuSigDaemonInfoProvider.Reply.refused());
        reporting.poll();

        assertThat(reporting.findDaemonInfo()).isEmpty();
    }

    // A poll which the scheduler started before stop() must not open a new channel which nobody closes
    @Test
    void aPollAfterStopAsksNothing() {
        AtomicInteger requests = new AtomicInteger();
        MuSigDaemonInfoProvider provider = new MuSigDaemonInfoProvider(() -> {
            requests.incrementAndGet();
            return MuSigDaemonInfoProvider.Reply.silent();
        });

        provider.stop();
        provider.poll();

        assertThat(requests.get()).isZero();
    }

    // A restarted daemon which got the port of the old cookie answers with another instance id; the channel dropped
    // the old cookie, so the second request of the same poll reads the new one
    @Test
    void anotherDaemonRunIsAskedAgainWithTheNewCookieInTheSamePoll() {
        AtomicInteger requests = new AtomicInteger();
        MuSigDaemonInfoProvider.ChannelSource source = new MuSigDaemonInfoProvider.ChannelSource(() -> {
            if (requests.incrementAndGet() == 1) {
                throw new MusigdCookieException(MusigdCookieException.Reason.INSTANCE_MISMATCH, "test");
            }
            return regtestAnswer();
        });

        MuSigDaemonInfoProvider.Reply reply = source.requestInfo();

        assertThat(requests.get()).isEqualTo(2);
        assertThat(reply.info()).contains(new MuSigDaemonInfo(BitcoinNetwork.REGTEST, Set.of(MuSigProtocol.VERSION),
                true));
    }

    @Test
    void anotherDaemonRunOnBothRequestsIsARefusal() {
        AtomicInteger requests = new AtomicInteger();
        MuSigDaemonInfoProvider.ChannelSource source = new MuSigDaemonInfoProvider.ChannelSource(() -> {
            requests.incrementAndGet();
            throw new MusigdCookieException(MusigdCookieException.Reason.INSTANCE_MISMATCH, "test");
        });

        MuSigDaemonInfoProvider.Reply reply = source.requestInfo();

        assertThat(requests.get()).isEqualTo(2);
        assertThat(reply.answered()).isTrue();
        assertThat(reply.info()).isEmpty();
    }

    @Test
    void anyOtherRefusalIsNotAskedAgain() {
        AtomicInteger requests = new AtomicInteger();
        MuSigDaemonInfoProvider.ChannelSource source = new MuSigDaemonInfoProvider.ChannelSource(() -> {
            requests.incrementAndGet();
            throw new MusigdCookieException(MusigdCookieException.Reason.API_VERSION_UNSUPPORTED, "test");
        });

        source.requestInfo();

        assertThat(requests.get()).isEqualTo(1);
    }

    private static GetInfoResponse regtestAnswer() {
        return GetInfoResponse.newBuilder()
                .setApiMajor(1)
                .setApiMinor(MusigdChannel.REQUIRED_API_MINOR)
                .setNetwork(Network.NETWORK_REGTEST)
                .addSupportedProtocolVersions(MuSigProtocol.VERSION)
                .setReadiness(Readiness.newBuilder().setTradeWalletConfigured(true).setTradesAllowed(true))
                .build();
    }

    // An unreadable cookie counts as no answer, but a lasting one must show in the log, once
    @Test
    void anUnreadableCookieIsLoggedAtWarnOnce() {
        Logger logger = (Logger) LoggerFactory.getLogger(MuSigDaemonInfoProvider.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        try {
            MuSigDaemonInfoProvider.ChannelSource source = new MuSigDaemonInfoProvider.ChannelSource(() -> {
                throw new MusigdCookieException(MusigdCookieException.Reason.UNREADABLE, "unreadable-once");
            });

            for (int i = 0; i < 3; i++) {
                assertThat(source.requestInfo().answered()).isFalse();
            }

            assertThat(loggedEvents(appender)).filteredOn(event -> event.getLevel() == Level.WARN
                    && event.getFormattedMessage().contains("unreadable-once")).hasSize(1);
        } finally {
            logger.detachAppender(appender);
        }
    }

    @Test
    void onlyAMissingCookieOrASilentDaemonCountsAsNoAnswer() {
        MuSigDaemonInfoProvider.ChannelSource source = new MuSigDaemonInfoProvider.ChannelSource(null);

        for (MusigdCookieException.Reason reason : MusigdCookieException.Reason.values()) {
            boolean silent = reason == MusigdCookieException.Reason.MISSING
                    || reason == MusigdCookieException.Reason.UNREADABLE
                    || reason == MusigdCookieException.Reason.NO_DAEMON;
            MuSigDaemonInfoProvider.Reply reply = source.toReply(new MusigdCookieException(reason, "test"));

            assertThat(reply.answered()).as(reason.name()).isEqualTo(!silent);
            assertThat(reply.info()).isEmpty();
        }
    }
}

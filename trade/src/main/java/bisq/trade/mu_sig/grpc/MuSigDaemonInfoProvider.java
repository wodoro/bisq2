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

import bisq.common.bitcoin.BitcoinNetwork;
import bisq.common.mu_sig.MuSigDaemonInfo;
import bisq.common.observable.Observable;
import bisq.common.observable.Pin;
import bisq.common.timer.Scheduler;
import bisq.musigd.protobuf.GetInfoResponse;
import bisq.trade.mu_sig.protocol.MuSigProtocol;
import bisq.wallet.musigd.MusigdChannel;
import bisq.wallet.musigd.MusigdCookieException;
import bisq.wallet.musigd.MusigdDaemonInfos;
import com.google.common.annotations.VisibleForTesting;
import lombok.extern.slf4j.Slf4j;

import javax.annotation.Nullable;
import java.nio.file.Path;
import java.time.Duration;
import java.util.EnumSet;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

/**
 * The one source of the musigd info for this node: the activation gate, the dev shortcuts and the trade network read
 * it here (bisq-musig ADR-0008 D5, ADR-0009 D5). It asks musigd GetInfo periodically, independent of the MuSig trade
 * service, which starts only after the gate allows MuSig. {@link #findDaemonInfo()} answers from the last report and
 * never calls the daemon, as the gate calls it while it holds its lock.
 * <p>
 * Until a daemon answered in this run, dev mode assumes a regtest daemon of this client's version
 * ({@link MuSigDaemonInfo#untilReported}); a report always replaces the assumption. After a report, a daemon is unknown
 * once it did not answer {@link #SILENT_POLLS_UNTIL_UNKNOWN} polls in a row: one lost or slow answer must not close the
 * gate and withdraw the user's offers. A definite answer (a refused cookie, another daemon run, another API version, a
 * daemon that answered) takes effect at once.
 */
@Slf4j
public class MuSigDaemonInfoProvider {
    static final Duration POLL_INTERVAL = Duration.ofSeconds(10);
    static final int SILENT_POLLS_UNTIL_UNKNOWN = 3;

    /**
     * The result of one GetInfo request.
     *
     * @param answered false if no daemon answered (no cookie, no answer in time), which can be a short gap such as a
     *                 daemon restart; true for a daemon which answered or a definite refusal
     * @param info     the reported info; empty if nothing answered or the answer is not usable
     */
    public record Reply(boolean answered, Optional<MuSigDaemonInfo> info) {
        public static Reply reported(MuSigDaemonInfo info) {
            return new Reply(true, Optional.of(info));
        }

        public static Reply refused() {
            return new Reply(true, Optional.empty());
        }

        public static Reply silent() {
            return new Reply(false, Optional.empty());
        }
    }

    @FunctionalInterface
    public interface InfoSource {
        Reply requestInfo();
    }

    // What this provider knows: nothing yet (answeredOnce false, the assumption applies), or the last known info
    private record Report(boolean answeredOnce, Optional<MuSigDaemonInfo> info) {
        private static final Report NO_ANSWER_YET = new Report(false, Optional.empty());
    }

    private final Supplier<InfoSource> sourceFactory;
    @Nullable
    private InfoSource source;
    @Nullable
    private Runnable closeSource;
    private final Observable<Report> report = new Observable<>(Report.NO_ANSWER_YET);
    // Guarded by this; the scheduler runs one poll at a time
    private int silentPolls;
    @Nullable
    private Scheduler scheduler;
    // Guarded by this: after stop() a poll which the scheduler started already creates no new source
    private boolean stopped;

    public MuSigDaemonInfoProvider(Path cookieFile) {
        this.sourceFactory = () -> {
            MusigdChannel channel = MusigdChannel.forCookieFile(cookieFile);
            closeSource = channel::shutdown;
            return new ChannelSource(channel::requestInfo);
        };
    }

    @VisibleForTesting
    public MuSigDaemonInfoProvider(InfoSource source) {
        this.sourceFactory = () -> source;
    }

    public synchronized void start() {
        if (scheduler != null) {
            return;
        }
        stopped = false;
        source = sourceFactory.get();
        scheduler = Scheduler.run(this::poll)
                .host(this)
                .runnableName("requestMusigdInfo")
                .periodically(0, POLL_INTERVAL.toMillis(), TimeUnit.MILLISECONDS);
    }

    public synchronized void stop() {
        stopped = true;
        if (scheduler != null) {
            scheduler.stop();
            scheduler = null;
        }
        if (closeSource != null) {
            closeSource.run();
            closeSource = null;
        }
        source = null;
    }

    @VisibleForTesting
    void poll() {
        InfoSource current;
        synchronized (this) {
            if (stopped) {
                return;
            }
            current = source != null ? source : sourceFactory.get();
            source = current;
        }
        Reply reply = current.requestInfo();
        Report next;
        synchronized (this) {
            if (reply.answered()) {
                silentPolls = 0;
                next = new Report(true, reply.info());
            } else {
                silentPolls++;
                if (!report.get().answeredOnce() || silentPolls < SILENT_POLLS_UNTIL_UNKNOWN) {
                    return;
                }
                next = new Report(true, Optional.empty());
            }
        }
        if (!report.get().equals(next)) {
            log.info("musigd reports {}", next.info().map(Object::toString).orElse("nothing: the daemon is unknown"));
            report.set(next);
        }
    }

    /**
     * @return the daemon info, empty while the daemon is unknown
     */
    public Optional<MuSigDaemonInfo> findDaemonInfo() {
        Report current = report.get();
        return current.answeredOnce() ? current.info() : MuSigDaemonInfo.untilReported(MuSigProtocol.VERSION);
    }

    public BitcoinNetwork getTradeNetwork() {
        return MuSigDaemonInfo.tradeNetwork(findDaemonInfo());
    }

    /**
     * @param onChange runs after each changed report, on the thread of the request
     */
    public Pin addChangeListener(Runnable onChange) {
        return report.addObserver(value -> onChange.run());
    }

    // Asks the daemon through the cookie channel. A refused cookie is a security relevant answer (permissions, owner,
    // link, format), so it is logged at WARN, once per changed reason; "no cookie" is the normal case without a daemon.
    // An unreadable cookie counts as no answer, as the daemon may be writing it, but is logged at WARN once as well: a
    // cookie that stays unreadable (for example a temp directory where the owner check cannot create its file) keeps
    // the daemon unknown and must be visible in the log.
    @VisibleForTesting
    static final class ChannelSource implements InfoSource {
        private static final Set<MusigdCookieException.Reason> SILENT = EnumSet.of(
                MusigdCookieException.Reason.MISSING,
                MusigdCookieException.Reason.UNREADABLE,
                MusigdCookieException.Reason.NO_DAEMON);
        private static final Set<MusigdCookieException.Reason> LOGGED_AT_WARN = EnumSet.of(
                MusigdCookieException.Reason.NOT_A_REGULAR_FILE,
                MusigdCookieException.Reason.INSECURE_PERMISSIONS,
                MusigdCookieException.Reason.WRONG_OWNER,
                MusigdCookieException.Reason.MALFORMED,
                MusigdCookieException.Reason.UNREADABLE,
                MusigdCookieException.Reason.INSTANCE_MISMATCH,
                MusigdCookieException.Reason.API_VERSION_UNSUPPORTED);

        @FunctionalInterface
        interface InfoRequest {
            GetInfoResponse requestInfo() throws MusigdCookieException;
        }

        private final InfoRequest channel;
        @Nullable
        private MusigdCookieException.Reason lastReason;

        ChannelSource(InfoRequest channel) {
            this.channel = channel;
        }

        // Another daemon run at the port of the cookie is what a restart which got the same port looks like: the
        // channel dropped that cookie, so a second request reads the new one. Only a second mismatch is a refusal.
        @Override
        public Reply requestInfo() {
            try {
                return reported(channel.requestInfo());
            } catch (MusigdCookieException e) {
                if (e.getReason() != MusigdCookieException.Reason.INSTANCE_MISMATCH) {
                    return toReply(e);
                }
                log.debug("musigd of another run answered; reading the cookie again: {}", e.getMessage());
            }
            try {
                return reported(channel.requestInfo());
            } catch (MusigdCookieException e) {
                return toReply(e);
            }
        }

        private Reply reported(GetInfoResponse response) {
            lastReason = null;
            return MusigdDaemonInfos.toDaemonInfo(response).map(Reply::reported).orElseGet(Reply::refused);
        }

        @VisibleForTesting
        Reply toReply(MusigdCookieException e) {
            MusigdCookieException.Reason reason = e.getReason();
            if (reason != lastReason && LOGGED_AT_WARN.contains(reason)) {
                log.warn("musigd is not used ({}): {}", reason, e.getMessage());
            } else {
                log.debug("musigd did not report ({}): {}", reason, e.getMessage());
            }
            lastReason = reason;
            return SILENT.contains(reason) ? Reply.silent() : Reply.refused();
        }
    }
}

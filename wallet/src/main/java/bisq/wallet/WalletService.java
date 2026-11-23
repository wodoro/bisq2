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

package bisq.wallet;

import bisq.common.application.DevMode;
import bisq.common.application.Service;
import bisq.common.monetary.Coin;
import bisq.common.observable.Observable;
import bisq.common.observable.Pin;
import bisq.common.observable.ReadOnlyObservable;
import bisq.common.observable.collection.ObservableSet;
import bisq.common.observable.collection.ReadOnlyObservableSet;
import bisq.common.proto.ProtobufUtils;
import bisq.common.proto.UnresolvableProtobufException;
import bisq.common.timer.Scheduler;
import bisq.persistence.PersistenceService;
import bisq.wallet.musigd.MusigdCookie;
import bisq.wallet.protobuf.GetBalanceResponse;
import bisq.wallet.protobuf.GetSeedWordsResponse;
import bisq.wallet.protobuf.IsWalletReadyResponse;
import bisq.wallet.protobuf.PubAddressInfo;
import bisq.wallet.protobuf.RestoreWalletResponse;
import bisq.wallet.protobuf.SendToAddressRequest;
import bisq.wallet.protobuf.SendToAddressResponse;
import bisq.wallet.protobuf.WalletEvent;
import bisq.wallet.receive_address.ReceiveAddressService;
import bisq.wallet.vo.Transaction;
import bisq.wallet.vo.Utxo;
import bisq.wallet.vo.AddressBalance;
import bisq.wallet.vo.BalanceBreakdown;
import bisq.wallet.receive_address.ReceiveAddressEntry;

import com.google.common.annotations.VisibleForTesting;
import com.typesafe.config.ConfigException;
import lombok.Builder;
import lombok.Getter;
import lombok.extern.slf4j.Slf4j;

import javax.annotation.Nullable;
import java.time.Duration;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;
import java.util.function.LongSupplier;
import java.util.stream.Collectors;

@Slf4j
public class WalletService implements Service {
    private static final Duration DEFAULT_REFRESH_INTERVAL = Duration.ofSeconds(30);
    static final Duration FULL_POLL_WHILE_RECEIVING = Duration.ofMinutes(1);

    private final WalletGrpcClient client;
    protected final ReceiveAddressService receiveAddressService;
    protected final Observable<Coin> balance = new Observable<>();
    protected final Observable<BalanceBreakdown> balanceBreakdown = new Observable<>();
    protected final ObservableSet<Transaction> transactions = new ObservableSet<>();
    protected final ObservableSet<String> walletAddresses = new ObservableSet<>();
    protected final ObservableSet<AddressBalance> addressBalances = new ObservableSet<>();
    protected final ObservableSet<Utxo> utxos = new ObservableSet<>();
    protected final Config config;
    private final WalletStoreService walletStoreService;
    private final Observable<State> state = new Observable<>(State.NOT_SET_UP);
    private final Observable<Boolean> stateKnown = new Observable<>(false);
    protected final Observable<Boolean> seedBackupVerified = new Observable<>(false);
    private final Observable<Boolean> walletDatabaseRemoved = new Observable<>(false);
    // TODO: the hint and the gate are one fact with three values (synced, syncing, unknown) held in two flags.
    //  After a failed report the view hides its hint while the gate holds the trades (wallet-state.md rules 8, 9);
    //  one three-valued state needs a view change with a screenshot.
    protected final Observable<Boolean> walletSyncing = new Observable<>(false);
    protected final Observable<Boolean> walletSynced = new Observable<>(false);
    private final Duration refreshInterval;
    private final LongSupplier nanoClock;
    private final AtomicBoolean restoreRunning = new AtomicBoolean();
    // Read and written by the poll only, which runs one at a time
    private volatile long lastFullPollNanos;
    private final AtomicInteger balanceSequence = new AtomicInteger();
    private final AtomicInteger transactionsSequence = new AtomicInteger();
    private final AtomicInteger utxosSequence = new AtomicInteger();
    private final AtomicInteger walletReportSequence = new AtomicInteger();
    private int stateGeneration;
    private int appliedBalanceSequence;
    private int appliedTransactionsSequence;
    private int appliedUtxosSequence;
    // The list behind `utxos`, for readers which must not see the set while it is cleared and filled again
    private List<Utxo> appliedUtxos = List.of();
    private int appliedWalletReportSequence;
    @Nullable
    private volatile Scheduler refreshScheduler;
    @Nullable
    private volatile CompletableFuture<?> pollInFlight;
    private final WalletEventStream eventStream;
    @Nullable
    private Pin walletOpenPin;

    public enum State {
        NOT_SET_UP,
        LOCKED,
        OPEN,
        UNAVAILABLE,
        MISSING
    }

    // The daemon is found through its cookie (MusigdChannel), always on 127.0.0.1. Former host and port keys of the
    // config are ignored: the port changes with every daemon start and the host must not be configurable, as the
    // channel is plaintext and carries the wallet password and the seed words.
    @Getter
    public static class Config {
        private final boolean enabled;
        private final boolean mock;
        // The mock opens without a completed sync, so the syncing popups and hints can be shown without musigd
        private final boolean mockSyncing;
        // The mock answers the first probe only after this time, so the page of an unknown wallet state can be shown
        private final Duration mockFirstProbeDelay;
        // The coins which the mock lists
        private final MockCoins mockCoins;
        // How the mock answers a send
        private final MockSendRefusal mockSendRefusal;
        // How the mock answers a password change with the right current password
        private final MockPasswordChange mockPasswordChange;
        // A mock wallet of devModeWalletSetup records no verified backup of its seed words
        private final boolean mockSeedBackupUnverified;

        public Config(boolean enabled, boolean mock) {
            this(enabled, mock, false);
        }

        public Config(boolean enabled, boolean mock, boolean mockSyncing) {
            this(enabled, mock, mockSyncing, Duration.ZERO, MockCoins.DEFAULT, MockSendRefusal.NONE,
                    MockPasswordChange.CHECK, false);
        }

        // Every fixture is ignored without the mock
        @Builder
        private Config(boolean enabled,
                       boolean mock,
                       boolean mockSyncing,
                       Duration mockFirstProbeDelay,
                       MockCoins mockCoins,
                       MockSendRefusal mockSendRefusal,
                       MockPasswordChange mockPasswordChange,
                       boolean mockSeedBackupUnverified) {
            Objects.requireNonNull(mockFirstProbeDelay, "mockFirstProbeDelay");
            Objects.requireNonNull(mockCoins, "mockCoins");
            Objects.requireNonNull(mockSendRefusal, "mockSendRefusal");
            Objects.requireNonNull(mockPasswordChange, "mockPasswordChange");
            this.enabled = enabled;
            this.mock = mock;
            this.mockSyncing = mock && mockSyncing;
            this.mockFirstProbeDelay = mock && !mockFirstProbeDelay.isNegative() ? mockFirstProbeDelay : Duration.ZERO;
            this.mockCoins = mock ? mockCoins : MockCoins.DEFAULT;
            this.mockSendRefusal = mock ? mockSendRefusal : MockSendRefusal.NONE;
            this.mockPasswordChange = mock ? mockPasswordChange : MockPasswordChange.CHECK;
            this.mockSeedBackupUnverified = mock && mockSeedBackupUnverified;
        }

        // Lombok completes this builder. A fixture left out of it keeps its default.
        public static class ConfigBuilder {
            private Duration mockFirstProbeDelay = Duration.ZERO;
            private MockCoins mockCoins = MockCoins.DEFAULT;
            private MockSendRefusal mockSendRefusal = MockSendRefusal.NONE;
            private MockPasswordChange mockPasswordChange = MockPasswordChange.CHECK;
        }

        public enum MockCoins {
            // A mixed list of mainnet-style addresses with short transaction IDs
            DEFAULT,
            NONE,
            // Regtest taproot addresses with full transaction IDs, including a reserved and an unconfirmed coin, an
            // output without address and two coins on one address
            TAPROOT;

            static MockCoins from(String name) {
                for (MockCoins value : values()) {
                    if (value.name().equalsIgnoreCase(name)) {
                        return value;
                    }
                }
                log.warn("Unknown value of the config key wallet.mockCoins; the mock lists its default coins");
                return DEFAULT;
            }
        }

        // The refusals of a payment by the node, as musigd reports them (RW-07): the node refused the transaction
        // and musigd took its record back, or the node is still starting up
        public enum MockSendRefusal {
            NONE,
            // BROADCAST_REJECTED, not applied, with the node's reject reason
            REJECTED,
            // CHAIN_BACKEND_UNAVAILABLE, not applied, for a node which answers -28 (RPC_IN_WARMUP)
            WARMUP;

            static MockSendRefusal from(String name) {
                for (MockSendRefusal value : values()) {
                    if (value.name().equalsIgnoreCase(name)) {
                        return value;
                    }
                }
                log.warn("Unknown value of the config key wallet.mockSendRefusal; the mock sends");
                return NONE;
            }
        }

        // A wrong current password is always refused at once. The slow answers come after MockWalletService's
        // password change delay, so the running change can be shown.
        public enum MockPasswordChange {
            // The mock replaces the password at once
            CHECK,
            // The mock replaces the password after the delay
            SLOW,
            // WEAK_PASSWORD, not applied, as musigd refuses a weak new password
            REFUSED,
            // CALL_TIMED_OUT after the delay, without an outcome: the app cannot tell which password is in force
            UNKNOWN;

            static MockPasswordChange from(String name) {
                for (MockPasswordChange value : values()) {
                    if (value.name().equalsIgnoreCase(name)) {
                        return value;
                    }
                }
                log.warn("Unknown value of the config key wallet.mockPasswordChange; the mock changes the password");
                return CHECK;
            }
        }

        public static Config from(com.typesafe.config.Config config) {
            return from(config, DevMode.isDevMode());
        }

        // The mock shows a funded wallet and transactions that never happened. Outside dev mode it is ignored, so
        // a start option cannot turn a release into a tool for fake proof of funds.
        @VisibleForTesting
        static Config from(com.typesafe.config.Config config, boolean devMode) {
            if (config.hasPath("host") || config.hasPath("port")) {
                log.warn("The config keys wallet.host and wallet.port are ignored. bisq2 finds musigd through the "
                        + "cookie in <app data dir>/musigd/data");
            }
            boolean mockRequested = config.hasPath("mock") && config.getBoolean("mock");
            if (mockRequested && !devMode) {
                log.warn("The config key wallet.mock is ignored outside dev mode");
            }
            boolean mock = mockRequested && devMode;
            ConfigBuilder builder = Config.builder()
                    .enabled(config.getBoolean("enabled"))
                    .mock(mock);
            // Without the mock the fixtures are not read, so no value of theirs can stop the start
            if (mock) {
                builder.mockSyncing(mockFlag(config, "mockSyncing"))
                        .mockFirstProbeDelay(mockFirstProbeDelay(config))
                        .mockCoins(mockFixture(config, "mockCoins", MockCoins::from, MockCoins.DEFAULT))
                        .mockSendRefusal(mockFixture(config, "mockSendRefusal", MockSendRefusal::from,
                                MockSendRefusal.NONE))
                        .mockPasswordChange(mockFixture(config, "mockPasswordChange", MockPasswordChange::from,
                                MockPasswordChange.CHECK))
                        .mockSeedBackupUnverified(mockFlag(config, "mockSeedBackupUnverified"));
            }
            return builder.build();
        }

        private static boolean mockFlag(com.typesafe.config.Config config, String key) {
            if (!config.hasPath(key)) {
                return false;
            }
            try {
                return config.getBoolean(key);
            } catch (ConfigException e) {
                log.warn("Malformed value of the config key wallet.{}; the mock ignores it", key);
                return false;
            }
        }

        // A value which is not a string, for example an object, is ignored like an unknown name
        private static <T> T mockFixture(com.typesafe.config.Config config,
                                         String key,
                                         Function<String, T> parse,
                                         T fallback) {
            if (!config.hasPath(key)) {
                return fallback;
            }
            try {
                return parse.apply(config.getString(key));
            } catch (ConfigException e) {
                log.warn("Malformed value of the config key wallet.{}; the mock ignores it", key);
                return fallback;
            }
        }

        private static Duration mockFirstProbeDelay(com.typesafe.config.Config config) {
            if (!config.hasPath("mockFirstProbeDelay")) {
                return Duration.ZERO;
            }
            try {
                return config.getDuration("mockFirstProbeDelay");
            } catch (ConfigException e) {
                log.warn("Malformed value of the config key wallet.mockFirstProbeDelay; the mock answers at once");
                return Duration.ZERO;
            }
        }
    }

    public WalletService(Config config,
                         PersistenceService persistenceService) {
        this(config, persistenceService,
                new WalletGrpcClient(MusigdCookie.defaultFile(persistenceService.getAppDataDirPath())));
    }

    WalletService(Config config,
                  PersistenceService persistenceService,
                  WalletGrpcClient client) {
        this(config, persistenceService, client, DEFAULT_REFRESH_INTERVAL);
    }

    WalletService(Config config,
                  PersistenceService persistenceService,
                  WalletGrpcClient client,
                  Duration refreshInterval) {
        this(config, persistenceService, client, refreshInterval, WalletService::scheduleReconnect);
    }

    WalletService(Config config,
                  PersistenceService persistenceService,
                  WalletGrpcClient client,
                  Duration refreshInterval,
                  WalletEventStream.Timer reconnectTimer) {
        this(config, persistenceService, client, refreshInterval, reconnectTimer, System::nanoTime);
    }

    @VisibleForTesting
    WalletService(Config config,
                  PersistenceService persistenceService,
                  WalletGrpcClient client,
                  Duration refreshInterval,
                  WalletEventStream.Timer reconnectTimer,
                  LongSupplier nanoClock) {
        this.nanoClock = nanoClock;
        this.lastFullPollNanos = nanoClock.getAsLong();
        this.eventStream = new WalletEventStream(client::subscribeWalletEvents, reconnectTimer, this::applyWalletEvent,
                this::onWalletEventStreamLost);
        this.config = config;
        this.client = client;
        this.refreshInterval = refreshInterval;
        this.receiveAddressService = new ReceiveAddressService(persistenceService);
        this.walletStoreService = new WalletStoreService(persistenceService);
    }

    @Override
    public CompletableFuture<Boolean> initialize() {
        // The persisted stores are read before the services initialize
        seedBackupVerified.set(walletStoreService.isSeedBackupVerified());
        if (!config.enabled) {
            log.info("WalletService was disabled");
            return CompletableFuture.completedFuture(false);
        }
        return client.initialize();
    }

    @Override
    public CompletableFuture<Boolean> shutdown() {
        stopPolling();
        return walletStoreService.persistIfUnsaved().thenCompose(saved -> client.shutdown());
    }

    // The periodic poll and the wallet event stream run only while started; the desktop starts them with the MuSig
    // setting, as the wallet UI exists only then. Until the first probe the state keeps its initial value.
    // The stream fails with WALLET_NOT_OPEN until the wallet opens; the open then opens the stream at once.
    public synchronized void startPolling() {
        if (refreshScheduler != null) {
            return;
        }
        refreshState();
        refreshScheduler = Scheduler.run(this::refreshWhileOpen)
                .host(this)
                .runnableName("refreshWallet")
                .periodically(refreshInterval.toMillis());
        eventStream.start();
        // The observer runs under the lock of applyState and takes the lock of the stream. The stream calls this service
        // only outside its own lock, so the order is always service then stream. Opening the stream does not block, as
        // MusigdChannel checks a connection without blocking the caller.
        walletOpenPin = state.addObserver(newState -> {
            if (newState == State.OPEN) {
                eventStream.reconnectNowIfDown();
            }
        });
    }

    // The scheduler is cleared first, so a poll in flight sees the stop and triggers no further call. The stop waits
    // for that poll outside the lock of this service: the poll takes the lock to apply its answers.
    public void stopPolling() {
        Scheduler scheduler;
        Pin pin;
        synchronized (this) {
            scheduler = refreshScheduler;
            refreshScheduler = null;
            pin = walletOpenPin;
            walletOpenPin = null;
        }
        if (scheduler != null) {
            scheduler.stop();
        }
        if (pin != null) {
            pin.unbind();
        }
        eventStream.stop();
    }

    public ReadOnlyObservable<State> getState() {
        return state;
    }

    // False until the state was determined for the first time (wallet-state.md rule 10); until then NOT_SET_UP is only
    // the initial value. In memory only, and never false again. It turns true after the state, so an observer of this
    // flag reads the final state.
    public ReadOnlyObservable<Boolean> getStateKnown() {
        return stateKnown;
    }

    // The state and the flag of getStateKnown in one snapshot, read under the lock of their writes (setState): empty
    // until the state was determined for the first time. A reader of the two observables one after the other could
    // pair the initial NOT_SET_UP with a true flag.
    public synchronized Optional<State> getKnownState() {
        return stateKnown.get() ? Optional.of(state.get()) : Optional.empty();
    }

    // Until the user verified a backup of the seed words, the wallet reminds them to do it
    public ReadOnlyObservable<Boolean> getSeedBackupVerified() {
        return seedBackupVerified;
    }

    // The daemon reports an open wallet whose database was removed from its wallet directory. The open wallet keeps
    // working until the daemon stops; then it is gone from the daemon, so the user is warned while the state stays OPEN.
    // Showing MISSING instead would hide the wallet screens while they may be the last way to the seed words.
    // The value is meaningful only while the state is OPEN. A failed IsWalletReady call keeps the last value.
    public ReadOnlyObservable<Boolean> getWalletDatabaseRemoved() {
        return walletDatabaseRemoved;
    }

    // The open wallet has not completed its first sync, for example the scan of the chain after a restore
    // (IsWalletReady.ready). False for an older daemon which does not report whether the wallet is open, after a failed
    // IsWalletReady call and while the state is not OPEN: the flag only shows a hint, so an unknown value hides it.
    public ReadOnlyObservable<Boolean> getWalletSyncing() {
        return walletSyncing;
    }

    // True only after an IsWalletReady answer said that the open wallet has completed its sync, or came from an older
    // daemon which does not report it. Unlike getWalletSyncing, an unknown value counts as not synced: a failed call,
    // leaving OPEN, a direct open, a lost event stream and a new daemon instance set it to false until the next answer.
    // musigd reports the first sync of its process only (ready never turns false again), so a wallet which falls behind
    // the chain later stays synced here.
    // Steps which fund or sign from the wallet wait for it (BI-24): a wallet which syncs may still count a spent coin.
    public ReadOnlyObservable<Boolean> getWalletSynced() {
        return walletSynced;
    }

    public void markSeedBackupVerified() {
        walletStoreService.setSeedBackupVerified();
        seedBackupVerified.set(true);
    }

    // While the wallet event stream delivers events, they carry the balance, the transactions and the UTXOs, and the poll
    // only asks IsWalletReady, which the stream does not report. A stream can stay open and send nothing (a wedged
    // server task, a half-open connection), so the poll still runs in full once per FULL_POLL_WHILE_RECEIVING.
    // Otherwise the poll is the fallback:
    // the daemon sees new blocks on its own poll, so the balance is polled here, and the transactions and UTXOs follow a
    // changed breakdown (an incoming payment is untrusted pending first, which leaves the spendable balance alone; a
    // reservation for a trade changes the locked part).
    // A failing call re-probes the state, which is how a restarted daemon shows up as LOCKED; while the daemon is
    // unreachable the tick probes, so it comes back without a user action. One poll in flight at a time.
    private void refreshWhileOpen() {
        CompletableFuture<?> previous = pollInFlight;
        if (previous != null && !previous.isDone()) {
            return;
        }
        State current = state.get();
        if (current == State.UNAVAILABLE || current == State.MISSING) {
            pollInFlight = refreshState();
            return;
        }
        if (current != State.OPEN) {
            return;
        }
        long now = nanoClock.getAsLong();
        if (eventStream.isReceiving() && now - lastFullPollNanos < FULL_POLL_WHILE_RECEIVING.toNanos()) {
            pollInFlight = tracked(fetchWalletReport()).handle((response, reportFailure) -> (Void) null);
            return;
        }
        lastFullPollNanos = now;
        Scheduler scheduler = refreshScheduler;
        BalanceBreakdown previousBreakdown = balanceBreakdown.get();
        pollInFlight = fetchBalance().handle((newBalance, throwable) -> {
            // An answer which arrives after the poll was stopped triggers no further call.
            if (refreshScheduler != scheduler) {
                return CompletableFuture.<Void>completedFuture(null);
            }
            if (throwable != null) {
                if (findState(throwable).isPresent()) {
                    refreshState();
                }
                return CompletableFuture.<Void>completedFuture(null);
            }
            if (!Objects.equals(balanceBreakdown.get(), previousBreakdown)) {
                requestTransactions();
                requestUtxos();
            }
            // IsWalletReady takes no wallet lock, so it does not wait for a sync. A failure which means that the
            // daemon state changed re-probes the state.
            return tracked(fetchWalletReport()).handle((response, reportFailure) -> (Void) null);
        }).thenCompose(next -> next);
    }

    // The daemon reports whether its wallet directory holds a wallet and whether it is open. Together with the
    // persisted record this tells a new install, a wallet to unlock and a wallet that disappeared from the daemon.
    // The `ready` flag does not decide the state: it stays false while an open wallet syncs (getWalletSyncing).
    public CompletableFuture<Void> refreshState() {
        boolean recorded = walletStoreService.isWalletExists();
        int generation = nextProbeGeneration();
        return fetchWalletReport()
                .thenCompose(response -> reportedState(recorded, response)
                        .map(CompletableFuture::completedFuture)
                        .orElseGet(() -> probeWithoutWalletDirectoryReport(recorded)))
                .handle((probed, throwable) -> {
                    if (throwable == null) {
                        applyProbeResult(generation, probed);
                    } else if (!recorded) {
                        // Without a record and without an answer nothing says that a wallet exists
                        applyProbeResult(generation, State.NOT_SET_UP);
                    } else {
                        // An error the probe cannot classify keeps the state, except that an install with a wallet
                        // must not be shown the setup page
                        findState(throwable)
                                .or(() -> state.get() == State.NOT_SET_UP ? Optional.of(State.UNAVAILABLE) : Optional.empty())
                                .ifPresent(classified -> applyProbeResult(generation, classified));
                    }
                    return null;
                });
    }

    // Empty for an older daemon which does not report the wallet directory. If the directory cannot be checked, a
    // closed wallet with a record is LOCKED as with an older daemon.
    static Optional<State> reportedState(boolean recorded, IsWalletReadyResponse response) {
        if (!response.hasOpen()) {
            return Optional.empty();
        }
        if (response.getOpen()) {
            return Optional.of(State.OPEN);
        }
        boolean exists = response.hasExists() ? response.getExists() : recorded;
        if (exists) {
            return Optional.of(State.LOCKED);
        }
        return Optional.of(recorded ? State.MISSING : State.NOT_SET_UP);
    }

    /**
     * The application calls it when musigd answers GetInfo with a new instance ID, before the trades resume (BI-24).
     * musigd forgets its open wallet at a restart, so the last report came from the old daemon process: the wallet
     * counts as not synced at once, answers to requests sent before are dropped, and the new daemon is asked. The
     * probe also corrects an OPEN state which the old daemon reported (wallet-state.md rule 9). The reset comes first
     * and cannot throw (Observable logs the exceptions of its observers), so a caller which sees an exception still
     * sees the reset. The returned future cannot fail.
     */
    public CompletableFuture<Void> onDaemonInstanceChanged() {
        return markWalletReportUnknownAndAskAgain();
    }

    // The stream of a daemon which stops drops at once, up to one GetInfo poll before the new instance is seen. A
    // network error of a running daemon costs one more IsWalletReady call (wallet-state.md rule 9). The future is
    // dropped: it cannot fail, as refreshState ends in handle.
    private void onWalletEventStreamLost() {
        markWalletReportUnknownAndAskAgain();
    }

    private CompletableFuture<Void> markWalletReportUnknownAndAskAgain() {
        markWalletReportUnknown();
        return refreshState();
    }

    // The number is taken under the lock which applies the answers. Taken outside, an answer to a request sent after
    // it could be applied first and turn this reset into a no-op; the trade service, which counts the wallet as not
    // synced at a new daemon instance, would then never see the change back to synced
    private synchronized void markWalletReportUnknown() {
        applyFailedWalletReport(walletReportSequence.incrementAndGet());
    }

    // The poll and the state probe both ask, so an answer older than the last applied one is dropped
    private CompletableFuture<IsWalletReadyResponse> fetchWalletReport() {
        int sequence = walletReportSequence.incrementAndGet();
        return client.isWalletReady()
                .whenComplete((response, failure) -> {
                    if (failure != null) {
                        applyFailedWalletReport(sequence);
                    }
                })
                .thenApply(response -> {
                    applyWalletDatabaseReport(sequence, response);
                    return response;
                });
    }

    // Also the reset at a new daemon instance and a lost event stream: an unknown report counts as not synced
    private synchronized void applyFailedWalletReport(int sequence) {
        if (sequence > appliedWalletReportSequence) {
            appliedWalletReportSequence = sequence;
            walletSyncing.set(false);
            walletSynced.set(false);
        }
    }

    private synchronized void applyWalletDatabaseReport(int sequence, IsWalletReadyResponse response) {
        if (sequence > appliedWalletReportSequence) {
            appliedWalletReportSequence = sequence;
            walletDatabaseRemoved.set(isWalletDatabaseRemoved(response));
            walletSyncing.set(isWalletSyncing(response));
            walletSynced.set(isWalletSynced(response));
        }
    }

    // An older daemon reports only ready, so ready false from it counts as not synced too (wallet-state.md rule 9)
    static boolean isWalletSynced(IsWalletReadyResponse response) {
        return response.getReady() && (!response.hasOpen() || response.getOpen());
    }

    static boolean isWalletSyncing(IsWalletReadyResponse response) {
        return response.hasOpen() && response.getOpen() && !response.getReady();
    }

    static boolean isWalletDatabaseRemoved(IsWalletReadyResponse response) {
        return response.hasOpen() && response.getOpen() && response.hasExists() && !response.getExists();
    }

    // GetBalance needs an open wallet and has no side effect, which makes it the probe for an older daemon. Such a
    // daemon cannot say whether a wallet exists, so the persisted record decides about NOT_SET_UP.
    private CompletableFuture<State> probeWithoutWalletDirectoryReport(boolean recorded) {
        if (!recorded) {
            return CompletableFuture.completedFuture(State.NOT_SET_UP);
        }
        return fetchBalance().thenApply(balance -> State.OPEN);
    }

    // Creates the wallet at the first call and opens it afterwards. Success is the only place the record is set.
    // With a record, the daemon must still hold the wallet: OpenOrCreateWallet on an empty wallet directory would
    // create a new wallet, and the user would take it for the wallet holding their funds.
    public CompletableFuture<Void> openOrCreateWallet(String password) {
        CompletableFuture<Void> recordedWalletCheck = walletStoreService.isWalletExists()
                ? client.isWalletReady().thenAccept(WalletService::requireWalletOnDaemon)
                : CompletableFuture.completedFuture(null);
        return recordedWalletCheck
                .thenCompose(nothing -> client.openOrCreateWallet(password))
                .whenComplete((response, throwable) -> {
                    if (throwable == null) {
                        walletStoreService.setWalletExists();
                        // The state may still be OPEN from a wallet which the daemon lost, for example at a restart
                        walletSynced.set(false);
                        applyState(State.OPEN);
                        // The screens bound to the balance may already be attached, so give them a value right away
                        fetchBalance();
                        // The answer tells whether the opened wallet syncs
                        fetchWalletReport();
                    } else if (findState(throwable).isPresent()) {
                        refreshState();
                    }
                })
                .thenApply(response -> null);
    }

    // Only an explicit exists=true lets a recorded wallet be opened: if the daemon cannot check its wallet directory,
    // the open could create a new wallet as well. An older daemon reports neither field; then the open goes ahead as
    // before.
    private static void requireWalletOnDaemon(IsWalletReadyResponse response) {
        if (reportedState(true, response).orElse(State.LOCKED) == State.MISSING) {
            String message = "The wallet daemon has no wallet in its wallet directory, but this install created one";
            log.warn(message);
            throw new WalletException(WalletException.Reason.WALLET_MISSING, message, Optional.empty(), null);
        }
        if (response.hasOpen() && !response.getOpen() && !response.hasExists()) {
            String message = "The wallet daemon cannot check whether its wallet directory holds the wallet";
            log.warn(message);
            throw new WalletException(WalletException.Reason.WALLET_DIRECTORY_UNCHECKED, message, Optional.empty(), null);
        }
    }

    /**
     * Whether the restored wallet got back the keys imported for trade payouts. musigd says false for now: the seed
     * words do not hold them and no backup carries them yet (ADR-0004 D8, D10), so the unswept payouts of closed trades
     * are missing and the user must be told.
     */
    public record RestoreResult(boolean importedKeysRestored) {
    }

    /**
     * Creates and opens the wallet of the seed words on the daemon (RestoreWallet), in place of openOrCreateWallet.
     * musigd never overwrites a wallet: one which is open or in its wallet directory fails as WALLET_ALREADY_EXISTS. The
     * words are not logged and not kept: a Java String cannot be cleared, so the caller drops its references.
     * Success records the wallet and its seed backup as verified, as the user just entered the words.
     */
    public CompletableFuture<RestoreResult> restoreWallet(List<String> seedWords, String password) {
        List<String> words;
        try {
            words = WalletSeedWords.parse(String.join(" ", seedWords));
        } catch (IllegalArgumentException e) {
            return CompletableFuture.failedFuture(new WalletException(WalletException.Reason.INVALID_REQUEST,
                    e.getMessage(), Optional.of(e.getMessage()), null));
        }
        // Two forms (the user closed one while its restore ran) must not send two restores: the daemon would refuse
        // the second with WALLET_ALREADY_EXISTS, and the user would see an error for a restore which worked
        if (!restoreRunning.compareAndSet(false, true)) {
            return CompletableFuture.failedFuture(new WalletException(WalletException.Reason.RESTORE_IN_PROGRESS,
                    "Another restore still runs", Optional.empty(), null));
        }
        CompletableFuture<RestoreWalletResponse> call;
        try {
            call = client.restoreWallet(words, password);
        } catch (RuntimeException e) {
            restoreRunning.set(false);
            throw e;
        }
        return call
                .whenComplete((response, throwable) -> {
                    restoreRunning.set(false);
                    if (throwable == null) {
                        walletStoreService.setWalletExists();
                        markSeedBackupVerified();
                        walletSynced.set(false);
                        applyState(State.OPEN);
                        fetchBalance();
                        fetchWalletReport();
                    } else {
                        // The daemon may hold a wallet which this install does not know: one that existed before, or
                        // the restored one if the answer was lost. The probe shows it as LOCKED.
                        refreshState();
                    }
                })
                .thenApply(response -> new RestoreResult(response.getImportedKeysRestored()));
    }

    public CompletableFuture<List<String>> getSeedWords(String password) {
        return tracked(client.getSeedWords(password)
                .thenApply(GetSeedWordsResponse::getSeedWordsList));
    }

    // Replaces the wallet password (password-protection.md, Change of the wallet password). The state, the wallet record
    // and the seed backup flag stay as they are: the wallet stays open, and its seed does not change.
    public CompletableFuture<Void> changePassword(String oldPassword, String newPassword) {
        return tracked(client.changePassword(oldPassword, newPassword).thenApply(response -> {
            // musigd answers a refusal with an error. A success flag of false says nothing about which password is in
            // force, so it is an unknown outcome, never a success.
            if (!response.getSuccess()) {
                throw new WalletException(WalletException.Reason.DAEMON_ERROR,
                        "ChangePassword answered without success", Optional.empty(), null);
            }
            return null;
        }));
    }

    public CompletableFuture<ReceiveAddressEntry> getUnusedAddress() {
        return tracked(client.getUnusedAddress()
                .thenApply(response -> response.getAddress().getAddress())
                .thenApply(receiveAddressService::findOrAddReceiveAddressEntry));
    }

    public CompletableFuture<ReadOnlyObservableSet<String>> requestWalletAddresses() {
        return tracked(client.requestWalletAddresses()
                .thenApply(response -> {
                    walletAddresses.setAll(response.getAddressesList().stream()
                            .map(PubAddressInfo::getAddress)
                            .toList());
                    return walletAddresses;
                }));
    }

    public CompletableFuture<List<Transaction>> listTransactions() {
        return tracked(fetchTransactions());
    }

    // The daemon's transaction outputs carry no ownership information. The wallet's addresses are requested after
    // the transaction list, so they include every address a listed transaction pays to.
    private CompletableFuture<List<Transaction>> fetchTransactions() {
        return client.listTransactions()
                .thenCompose(response -> client.requestWalletAddresses()
                        .thenApply(addressesResponse -> {
                            Set<String> ownAddresses = addressesResponse.getAddressesList().stream()
                                    .map(PubAddressInfo::getAddress)
                                    .collect(Collectors.toSet());
                            try {
                                return ProtobufUtils.fromProtoStream(response.getTransactionsList(),
                                        tx -> Transaction.fromProto(tx, ownAddresses)).toList();
                            } catch (UnresolvableProtobufException e) {
                                throw new CompletionException(e);
                            }
                        }));
    }

    public CompletableFuture<List<Utxo>> listUtxos() {
        return tracked(client.listUtxos()
                .thenApply(response -> {
                    try {
                        return ProtobufUtils.fromProtoStream(response.getUtxosList(), Utxo::fromProto).toList();
                    } catch (UnresolvableProtobufException e) {
                        throw new CompletionException(e);
                    }
                }));
    }

    // The poll, the transaction screen and the coin management ask for the UTXOs, so an answer older than the last
    // applied one is dropped, as for the balance. A late answer could otherwise show a reservation as released.
    public CompletableFuture<ReadOnlyObservableSet<Utxo>> requestUtxos() {
        int sequence = utxosSequence.incrementAndGet();
        return listUtxos().thenApply(latest -> {
            applyUtxos(sequence, latest);
            return utxos;
        });
    }

    private synchronized void applyUtxos(int sequence, List<Utxo> latest) {
        if (sequence > appliedUtxosSequence) {
            appliedUtxosSequence = sequence;
            appliedUtxos = List.copyOf(latest);
            utxos.setAll(appliedUtxos);
        }
    }

    // Also refreshes the UTXOs which getUtxos publishes, and groups the newest ones which the service holds
    public CompletableFuture<ReadOnlyObservableSet<AddressBalance>> requestAddressBalances() {
        return requestUtxos().thenApply(current -> applyAddressBalances());
    }

    // Under the lock of applyUtxos, so the grouping sees one complete UTXO list and the newest grouping is set last
    private synchronized ReadOnlyObservableSet<AddressBalance> applyAddressBalances() {
        var items = appliedUtxos.stream()
                .collect(Collectors.groupingBy(Utxo::getAddress))
                .entrySet().stream()
                .map(e -> {
                    String address = e.getKey();
                    var list = e.getValue();
                    long total = list.stream().mapToLong(Utxo::getAmount).sum();
                    int numUsage = list.size();
                    int numConfirmations = list.stream().mapToInt(Utxo::getNumConfirmations).min().orElse(0);
                    return new AddressBalance(address, total, numUsage, numConfirmations);
                })
                .toList();
        addressBalances.setAll(items);
        return addressBalances;
    }

    // The daemon hands out a fresh unused address per call, but cycles through them once 50 are unused, so an
    // address can come back together with its stored note.
    public CompletableFuture<ReceiveAddressEntry> createReceiveAddress() {
        return getUnusedAddress();
    }

    public boolean updateReceiveAddress(ReceiveAddressEntry receiveAddressEntry,
                                        Optional<String> note) {
        return receiveAddressService.updateReceiveAddressEntry(receiveAddressEntry, note);
    }

    public CompletableFuture<String> sendToAddress(Optional<String> passphrase, String address, long amount) {
        return sendToAddress(passphrase, address, amount, OptionalLong.empty());
    }

    // Without a fee rate the daemon applies its default rate.
    public CompletableFuture<String> sendToAddress(Optional<String> passphrase,
                                                   String address,
                                                   long amount,
                                                   OptionalLong feeRatePerKwu) {
        // The daemon requires the passphrase; an absent one is sent empty and refused as a wrong password.
        var request = SendToAddressRequest.newBuilder()
                .setPassphrase(passphrase.orElse(""))
                .setAddress(PubAddressInfo.newBuilder().setAddress(address))
                .setAmount(amount);
        feeRatePerKwu.ifPresent(request::setFeeRatePerKwu);

        return tracked(client.sendToAddress(request.build())
                .thenApply(SendToAddressResponse::getTxId)
                .whenComplete((txId, throwable) -> {
                    // Balance and transactions change after a sent payment, and after a failed broadcast, which leaves
                    // the transaction recorded with its inputs spent. After any other failure the payment may still have
                    // been sent, and the user is asked to check the transaction list, so it must be current as well.
                    requestBalance();
                    requestTransactions();
                }));
    }

    // For a send whose broadcast failed: the daemon broadcasts the recorded transaction and its unconfirmed parents
    // again. Returns the ids the node accepted, the requested one last.
    public CompletableFuture<List<String>> rebroadcastTransaction(String txId) {
        return tracked(client.rebroadcastTransaction(txId)
                .thenApply(response -> List.copyOf(response.getBroadcastTxIdsList()))
                .whenComplete((broadcastTxIds, throwable) -> {
                    if (throwable == null) {
                        requestBalance();
                        requestTransactions();
                    }
                }));
    }

    // The daemon's wallet always has a password.
    public CompletableFuture<Boolean> isWalletEncrypted() {
        return CompletableFuture.completedFuture(true);
    }

    public CompletableFuture<Coin> requestBalance() {
        return tracked(fetchBalance());
    }

    // An event states what changed since the previous event of its stream; the first event of a stream sets every flag.
    // An event without a flag means that only the tip moved, which changes the confirmations of the transactions and of
    // the UTXOs. musigd sets utxosChanged only for an added, spent, locked or unlocked UTXO, so a confirmation of a
    // listed UTXO comes with transactionsChanged or with the tip alone. ListUtxos is a local call of the daemon.
    private void applyWalletEvent(WalletEvent event) {
        if (event.hasBalance()) {
            applyBalance(balanceSequence.incrementAndGet(), event.getBalance());
        }
        boolean tipOnly = !event.getBalanceChanged() && !event.getTransactionsChanged() && !event.getUtxosChanged();
        if (event.getTransactionsChanged() || tipOnly) {
            requestTransactions();
        }
        if (event.getUtxosChanged() || event.getTransactionsChanged() || tipOnly) {
            requestUtxos();
        }
    }

    private static Runnable scheduleReconnect(Duration delay, Runnable task) {
        Scheduler scheduler = Scheduler.run(task)
                .host(WalletService.class)
                .runnableName("reconnectWalletEvents")
                .after(delay.toMillis());
        return scheduler::stop;
    }

    // An answer older than the last applied one is dropped: with the poll and the dashboard both asking, a slow
    // answer can arrive after a newer one. The caller gets the balance the service holds afterwards.
    private CompletableFuture<Coin> fetchBalance() {
        int sequence = balanceSequence.incrementAndGet();
        return client.requestBalance()
                .thenApply(response -> applyBalance(sequence, response));
    }

    private synchronized Coin applyBalance(int sequence, GetBalanceResponse response) {
        Coin newBalance = Coin.asBtcFromValue(response.getBalance());
        if (sequence > appliedBalanceSequence) {
            appliedBalanceSequence = sequence;
            balance.set(newBalance);
            balanceBreakdown.set(new BalanceBreakdown(response.getBalance(),
                    response.getConfirmed(),
                    response.getTrustedPending(),
                    response.getUntrustedPending(),
                    response.getImmature(),
                    response.getLocked()));
            return newBalance;
        }
        return Optional.ofNullable(balance.get()).orElse(newBalance);
    }

    public CompletableFuture<ReadOnlyObservableSet<Transaction>> requestTransactions() {
        int sequence = transactionsSequence.incrementAndGet();
        return tracked(fetchTransactions()
                .thenApply(latest -> {
                    applyTransactions(sequence, latest);
                    return transactions;
                }));
    }

    private synchronized void applyTransactions(int sequence, List<Transaction> latest) {
        if (sequence > appliedTransactionsSequence) {
            appliedTransactionsSequence = sequence;
            transactions.setAll(latest);
        }
    }

    public ReadOnlyObservableSet<String> getWalletAddresses() {
        return walletAddresses;
    }

    public ReadOnlyObservable<Coin> getBalance() {
        return balance;
    }

    public ReadOnlyObservable<BalanceBreakdown> getBalanceBreakdown() {
        return balanceBreakdown;
    }

    public ReadOnlyObservableSet<Transaction> getTransactions() {
        return transactions;
    }

    public ReadOnlyObservableSet<Utxo> getUtxos() {
        return utxos;
    }

    public ReadOnlyObservableSet<AddressBalance> getAddressBalances() {
        return addressBalances;
    }

    public Optional<ReceiveAddressEntry> findReceiveAddressEntry(String receiveAddress) {
        return receiveAddressService.getReceiveAddressEntries().stream()
                .filter(entry -> entry.getAddress().equals(receiveAddress))
                .findFirst();
    }

    // A failure that means the daemon state changed (musigd restarted or went away) is answered with a new probe,
    // not with a direct state write, so a stale result of a call issued earlier cannot undo a later open.
    private <T> CompletableFuture<T> tracked(CompletableFuture<T> future) {
        return future.whenComplete((result, throwable) -> {
            if (throwable != null && findState(throwable).isPresent()) {
                refreshState();
            }
        });
    }

    private static Optional<State> findState(Throwable throwable) {
        Throwable cause = throwable instanceof CompletionException && throwable.getCause() != null
                ? throwable.getCause()
                : throwable;
        if (cause instanceof WalletException walletException) {
            return switch (walletException.getReason()) {
                case WALLET_NOT_OPEN -> Optional.of(State.LOCKED);
                case WALLET_MISSING -> Optional.of(State.MISSING);
                case DAEMON_UNAVAILABLE, UNSUPPORTED_CALL, CLIENT_NOT_READY -> Optional.of(State.UNAVAILABLE);
                // A timeout says nothing about the wallet, the daemon may hold its lock for a sync
                default -> Optional.empty();
            };
        }
        return Optional.empty();
    }

    // A direct write and every new probe invalidate the probes still in flight, so only the newest answer counts.
    protected synchronized void applyState(State newState) {
        stateGeneration++;
        setState(newState);
    }

    private synchronized int nextProbeGeneration() {
        return ++stateGeneration;
    }

    private synchronized void applyProbeResult(int generation, State newState) {
        if (generation == stateGeneration) {
            setState(newState);
        }
    }

    private void setState(State newState) {
        if (newState != State.OPEN) {
            walletSyncing.set(false);
            walletSynced.set(false);
        }
        state.set(newState);
        stateKnown.set(true);
    }
}

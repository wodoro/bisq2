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
import bisq.common.mu_sig.MusigdReason;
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
import bisq.wallet.protobuf.ListTransactionsResponse;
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
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;
import java.util.function.LongFunction;
import java.util.function.LongSupplier;
import java.util.function.Predicate;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static com.google.common.base.Preconditions.checkState;

@Slf4j
public class WalletService implements Service {
    private static final Duration DEFAULT_REFRESH_INTERVAL = Duration.ofSeconds(30);
    // GetUnusedAddress is a local call, so a short wait shows the address soon after the first scan of the chain ended
    private static final Duration RECOVERY_RETRY_MAX_DELAY = Duration.ofSeconds(10);
    // musigd records a send within 60 s of its arrival or never (bisq-musig 0a07b80, SendToAddress). The 5 s more cover
    // the way of the request to the daemon, on a new connection with the check of it. Until then a check which finds no
    // candidate cannot say that nothing was sent.
    static final Duration SEND_WAIT_LIMIT = Duration.ofSeconds(65);
    // The list before a send waits for the same wallet lock as the send. A shorter deadline than the one of the other
    // calls, as the user waits for it before anything is sent, and a refused send can be repeated. Longer than the
    // daemon holds that lock for a password change (20 to 30 s).
    static final Duration LIST_BEFORE_SEND_DEADLINE = Duration.ofSeconds(45);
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
    // The checks of unknown outcome sends and the retries of a receive address while the wallet recovers
    private final WalletEventStream.Timer taskTimer;
    private final Observable<UnknownOutcomeSend> unknownOutcomeSend = new Observable<>();
    private final AtomicLong unknownOutcomeSendIds = new AtomicLong();
    // Settled sends whose place another payment took, at most one per payment. Guarded by this
    private final List<UnknownOutcomeSend> replacedSettledSends = new ArrayList<>();
    // Guarded by this
    private boolean sendInFlight;
    // The last id of a settled send when the user was asked to confirm the send in flight, or when it started if it
    // needed no confirmation. A named settled send with a later id changed after the user confirmed it. Guarded by this
    private long lastSendIdOfQuestion;
    // Another wallet may be open after a restore. Guarded by this
    private int restoreGeneration;
    // The generation at the start of the send in flight. Guarded by this
    private int restoreGenerationOfSend;
    // Guarded by this
    private Runnable cancelWaitingSendCheck = () -> {
    };
    // Guarded by this
    private boolean waitingSendCheckStopped;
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
        // The mock answers a send only after this time, so the running send can be shown
        private final Duration mockSendDelay;
        // A first send of unknown outcome, and what the check of it finds
        private final MockSendUnknown mockSendUnknown;
        // The mock answers each check of that send only after this time, so the running check can be shown
        private final Duration mockSendCheckDelay;
        // How the mock answers a password change with the right current password
        private final MockPasswordChange mockPasswordChange;
        // A mock wallet of devModeWalletSetup records no verified backup of its seed words
        private final boolean mockSeedBackupUnverified;
        // How the mock answers a request of a receive address
        private final MockAddressRefusal mockAddressRefusal;

        public Config(boolean enabled, boolean mock) {
            this(enabled, mock, false);
        }

        public Config(boolean enabled, boolean mock, boolean mockSyncing) {
            this(enabled, mock, mockSyncing, Duration.ZERO, MockCoins.DEFAULT, MockSendRefusal.NONE,
                    Duration.ZERO, MockSendUnknown.NONE, Duration.ZERO, MockPasswordChange.CHECK, false,
                    MockAddressRefusal.NONE);
        }

        // Every fixture is ignored without the mock
        @Builder
        private Config(boolean enabled,
                       boolean mock,
                       boolean mockSyncing,
                       Duration mockFirstProbeDelay,
                       MockCoins mockCoins,
                       MockSendRefusal mockSendRefusal,
                       Duration mockSendDelay,
                       MockSendUnknown mockSendUnknown,
                       Duration mockSendCheckDelay,
                       MockPasswordChange mockPasswordChange,
                       boolean mockSeedBackupUnverified,
                       MockAddressRefusal mockAddressRefusal) {
            Objects.requireNonNull(mockFirstProbeDelay, "mockFirstProbeDelay");
            Objects.requireNonNull(mockCoins, "mockCoins");
            Objects.requireNonNull(mockSendRefusal, "mockSendRefusal");
            Objects.requireNonNull(mockSendDelay, "mockSendDelay");
            Objects.requireNonNull(mockSendUnknown, "mockSendUnknown");
            Objects.requireNonNull(mockSendCheckDelay, "mockSendCheckDelay");
            Objects.requireNonNull(mockPasswordChange, "mockPasswordChange");
            Objects.requireNonNull(mockAddressRefusal, "mockAddressRefusal");
            this.enabled = enabled;
            this.mock = mock;
            this.mockSyncing = mock && mockSyncing;
            this.mockFirstProbeDelay = mock && !mockFirstProbeDelay.isNegative() ? mockFirstProbeDelay : Duration.ZERO;
            this.mockCoins = mock ? mockCoins : MockCoins.DEFAULT;
            this.mockSendRefusal = mock ? mockSendRefusal : MockSendRefusal.NONE;
            this.mockSendDelay = mock && !mockSendDelay.isNegative() ? mockSendDelay : Duration.ZERO;
            this.mockSendUnknown = mock ? mockSendUnknown : MockSendUnknown.NONE;
            this.mockSendCheckDelay = mock && !mockSendCheckDelay.isNegative() ? mockSendCheckDelay : Duration.ZERO;
            this.mockPasswordChange = mock ? mockPasswordChange : MockPasswordChange.CHECK;
            this.mockSeedBackupUnverified = mock && mockSeedBackupUnverified;
            this.mockAddressRefusal = mock ? mockAddressRefusal : MockAddressRefusal.NONE;
        }

        // Lombok completes this builder. A fixture left out of it keeps its default.
        public static class ConfigBuilder {
            private Duration mockFirstProbeDelay = Duration.ZERO;
            private MockCoins mockCoins = MockCoins.DEFAULT;
            private MockSendRefusal mockSendRefusal = MockSendRefusal.NONE;
            private Duration mockSendDelay = Duration.ZERO;
            private MockSendUnknown mockSendUnknown = MockSendUnknown.NONE;
            private Duration mockSendCheckDelay = Duration.ZERO;
            private MockPasswordChange mockPasswordChange = MockPasswordChange.CHECK;
            private MockAddressRefusal mockAddressRefusal = MockAddressRefusal.NONE;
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

        // The refusals of a receive address, as musigd 361659d reports them for a wallet whose first scan of the
        // chain is not done: after a restore, or reloaded before its first sync
        public enum MockAddressRefusal {
            NONE,
            // DAEMON_NOT_READY, not applied, retryable: the recovery scan is not applied yet, for every request
            RECOVERING,
            // ILLEGAL_STATE, not applied, permanent: the daemon has no chain data source
            NO_CHAIN_SOURCE,
            // STORE_FAILURE, maybe applied: a failure which neither asks again nor has a text of its own
            STORE_FAILURE;

            static MockAddressRefusal from(String name) {
                for (MockAddressRefusal value : values()) {
                    if (value.name().equalsIgnoreCase(name)) {
                        return value;
                    }
                }
                log.warn("Unknown value of the config key wallet.mockAddressRefusal; the mock gives an address");
                return NONE;
            }
        }

        // The refusals of a payment by the node, as musigd reports them: the node refused the transaction
        // and musigd took its record back, or the node is still starting up
        public enum MockSendRefusal {
            NONE,
            // BROADCAST_REJECTED, not applied, with the node's reject reason
            REJECTED,
            // CHAIN_BACKEND_UNAVAILABLE, not applied, for a node which answers -28 (RPC_IN_WARMUP)
            WARMUP,
            // DAEMON_NOT_READY, not applied: the send waited 60 s for the locks of other wallet operations
            BUSY,
            // The list of the transactions before the send timed out, so it was not sent
            NOT_STARTED,
            // BROADCAST_FAILED with the txid: the wallet recorded the payment
            BROADCAST_FAILED;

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

        // The first send of the mock fails without a known outcome (STORE_FAILURE, maybe applied, no txid), so the
        // check of WalletService runs against the mock: what the wallet then lists and how the one rebroadcast of the
        // candidate ends. Later sends succeed.
        public enum MockSendUnknown {
            NONE,
            // The list shows the payment and its rebroadcast succeeds
            SENT,
            // TX_ALREADY_CONFIRMED
            CONFIRMED,
            // BROADCAST_FAILED with the txid
            RECORDED,
            // TX_NOT_FOUND
            NOT_SENT,
            // TX_NOT_FOUND, then the list before the next send shows the payment
            LISTED_AGAIN,
            // ILLEGAL_STATE
            NO_LONGER_TRACKED,
            // A reason number which the client does not know
            UNKNOWN_REASON,
            // Two listed transactions pay the amount to the address
            SEVERAL,
            // As SEVERAL at the first check, then only one of the two is listed and its rebroadcast succeeds
            ONE_LEFT,
            // As SEVERAL, and both are confirmed, which ends the check once the daemon's wait limit has passed
            SEVERAL_CONFIRMED,
            // The list times out (CALL_TIMED_OUT)
            CHECK_FAILED,
            // The list is refused, as the wallet was locked (WALLET_NOT_OPEN)
            CHECK_LOCKED,
            // As UNKNOWN_REASON, and the daemon's texts of the send and of the check are long
            LONG_REASON,
            // The list does not show the payment: the check waits for the daemon's wait limit, then says not sent
            WAITING;

            static MockSendUnknown from(String name) {
                for (MockSendUnknown value : values()) {
                    if (value.name().equalsIgnoreCase(name)) {
                        return value;
                    }
                }
                log.warn("Unknown value of the config key wallet.mockSendUnknown; the mock sends");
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
            UNKNOWN,
            // STORE_FAILURE, maybe applied, after the delay, with the wallet closed, as musigd 0a07b80 answers a
            // re-key whose new and old key both fail to prove. The wallet then opens with the old or the new password.
            CLOSED;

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
                        .mockFirstProbeDelay(mockDelay(config, "mockFirstProbeDelay"))
                        .mockCoins(mockFixture(config, "mockCoins", MockCoins::from, MockCoins.DEFAULT))
                        .mockSendRefusal(mockFixture(config, "mockSendRefusal", MockSendRefusal::from,
                                MockSendRefusal.NONE))
                        .mockSendDelay(mockDelay(config, "mockSendDelay"))
                        .mockSendUnknown(mockFixture(config, "mockSendUnknown", MockSendUnknown::from,
                                MockSendUnknown.NONE))
                        .mockSendCheckDelay(mockDelay(config, "mockSendCheckDelay"))
                        .mockPasswordChange(mockFixture(config, "mockPasswordChange", MockPasswordChange::from,
                                MockPasswordChange.CHECK))
                        .mockSeedBackupUnverified(mockFlag(config, "mockSeedBackupUnverified"))
                        .mockAddressRefusal(mockFixture(config, "mockAddressRefusal", MockAddressRefusal::from,
                                MockAddressRefusal.NONE));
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

        private static Duration mockDelay(com.typesafe.config.Config config, String key) {
            if (!config.hasPath(key)) {
                return Duration.ZERO;
            }
            try {
                return config.getDuration(key);
            } catch (ConfigException e) {
                log.warn("Malformed value of the config key wallet.{}; the mock answers at once", key);
                return Duration.ZERO;
            }
        }
    }

    public WalletService(Config config,
                         PersistenceService persistenceService) {
        this(config, persistenceService,
                new WalletGrpcClient(MusigdCookie.defaultFile(persistenceService.getAppDataDirPath())));
    }

    @VisibleForTesting
    WalletService(Config config, PersistenceService persistenceService, WalletEventStream.Timer taskTimer) {
        this(config, persistenceService,
                new WalletGrpcClient(MusigdCookie.defaultFile(persistenceService.getAppDataDirPath())),
                DEFAULT_REFRESH_INTERVAL, WalletService::scheduleReconnect, System::nanoTime, taskTimer);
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
        this(config, persistenceService, client, refreshInterval, reconnectTimer, nanoClock,
                WalletService::scheduleTask);
    }

    @VisibleForTesting
    WalletService(Config config,
                  PersistenceService persistenceService,
                  WalletGrpcClient client,
                  Duration refreshInterval,
                  WalletEventStream.Timer reconnectTimer,
                  LongSupplier nanoClock,
                  WalletEventStream.Timer taskTimer) {
        this.nanoClock = nanoClock;
        this.taskTimer = taskTimer;
        this.lastFullPollNanos = nanoClock.getAsLong();
        this.eventStream = new WalletEventStream(client::subscribeWalletEvents, reconnectTimer, this::applyWalletEvent,
                this::onWalletEventStreamLost);
        this.config = config;
        this.client = client;
        this.refreshInterval = refreshInterval;
        this.receiveAddressService = new ReceiveAddressService(persistenceService);
        this.walletStoreService = new WalletStoreService(persistenceService);
        walletSynced.addObserver(synced -> {
            if (Boolean.TRUE.equals(synced)) {
                onWalletSynced();
            }
        });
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
        stopWaitingSendCheck();
        return walletStoreService.persistIfUnsaved().thenCompose(saved -> client.shutdown());
    }

    // A check which still runs then schedules no further one
    protected synchronized void stopWaitingSendCheck() {
        waitingSendCheckStopped = true;
        cancelWaitingSendCheck.run();
    }

    private synchronized void scheduleWaitingSendCheck(UnknownOutcomeSend send) {
        if (!waitingSendCheckStopped) {
            cancelWaitingSendCheck = taskTimer.schedule(getWaitLimitRemaining(send),
                    () -> startCheck(send.id(), send.phase()));
        }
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
    // Steps which fund or sign from the wallet wait for it: a wallet which syncs may still count a spent coin.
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
     * The application calls it when musigd answers GetInfo with a new instance ID, before the trades resume.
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
     * words do not hold them and no backup carries them yet (ADR-0004 D8), so the unswept payouts of closed trades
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
        } catch (RuntimeException | Error e) {
            restoreRunning.set(false);
            throw e;
        }
        return call
                .whenComplete((response, throwable) -> {
                    if (throwable == null || WalletCallOutcome.isUnknown(throwable)) {
                        stopTrackingUnknownOutcomeSend();
                    }
                    // Until here no check may say what became of a payment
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
    // and the seed backup flag stay as they are: the wallet stays open, and its seed does not change. A failed change of
    // unknown outcome may have closed the wallet: musigd 0a07b80 closes it when neither the new nor the old key proves
    // after the re-key, so the state is asked from the daemon, which then shows the unlock.
    public CompletableFuture<Void> changePassword(String oldPassword, String newPassword) {
        return tracked(client.changePassword(oldPassword, newPassword).<Void>thenApply(response -> {
            // musigd answers a refusal with an error. A success flag of false says nothing about which password is in
            // force, so it is an unknown outcome, never a success.
            if (!response.getSuccess()) {
                throw new WalletException(WalletException.Reason.DAEMON_ERROR,
                        "ChangePassword answered without success", Optional.empty(), null);
            }
            return null;
        })).whenComplete((nothing, throwable) -> {
            // tracked has already asked for a failure which names a state
            if (throwable != null && WalletCallOutcome.isUnknown(throwable) && findState(throwable).isEmpty()) {
                refreshState();
            }
        });
    }

    public CompletableFuture<ReceiveAddressEntry> getUnusedAddress() {
        return getUnusedAddress(false);
    }

    // refusedAsRecoveringBefore: see WalletGrpcClient.getUnusedAddress(boolean)
    protected CompletableFuture<ReceiveAddressEntry> getUnusedAddress(boolean refusedAsRecoveringBefore) {
        return tracked(client.getUnusedAddress(refusedAsRecoveringBefore)
                .thenApply(response -> response.getAddress().getAddress())
                .thenApply(receiveAddressService::findOrAddReceiveAddressEntry));
    }

    /**
     * {@link #getUnusedAddress()}, asked again while the wallet recovers after a restore, or after a reload before its
     * first sync ({@link UnusedAddressRefusal#RECOVERING}): 1 s after the first refusal, then twice as long after each
     * further one, at most 10 s, until the daemon gives an address or fails for another reason.
     * A restore can scan for hours, so there is no limit on the number of tries; the caller cancels the returned future
     * when it no longer needs the address, which stops the retries. onRecovering runs at each such refusal, on the
     * thread of the answer; if it throws, the returned future completes with that exception. Each refusal also starts
     * a probe of the wallet state, as every call whose failure names an unavailable daemon does: one IsWalletReady call
     * per retry, which supersedes the probe of the regular poll then in flight.
     * {@link #shutdown()} does not end such a request, so the caller cancels it before (the receive address screen
     * cancels it when it is left or closed). A retry which still runs after the shutdown fails at the closed client
     * and ends the request with that failure.
     */
    public CompletableFuture<ReceiveAddressEntry> getUnusedAddressWhileRecovering(Runnable onRecovering) {
        CompletableFuture<ReceiveAddressEntry> result = new CompletableFuture<>();
        AtomicReference<Runnable> cancelWaitingRetry = new AtomicReference<>(() -> {
        });
        result.whenComplete((entry, throwable) -> cancelWaitingRetry.get().run());
        requestUnusedAddress(result, onRecovering, cancelWaitingRetry, 0);
        return result;
    }

    private void requestUnusedAddress(CompletableFuture<ReceiveAddressEntry> result,
                                      Runnable onRecovering,
                                      AtomicReference<Runnable> cancelWaitingRetry,
                                      int refusals) {
        if (result.isDone()) {
            return;
        }
        // Only the first refusal of a request is a warning: a window kept open during a long scan would otherwise log one
        // every 10 s for an expected state
        getUnusedAddress(refusals > 0).whenComplete((entry, throwable) -> {
            if (throwable == null) {
                result.complete(entry);
            } else if (UnusedAddressRefusal.find(throwable).filter(UnusedAddressRefusal.RECOVERING::equals).isEmpty()) {
                result.completeExceptionally(throwable);
            } else if (!result.isDone()) {
                // An exception here would end in the dropped future of whenComplete and leave the request open
                try {
                    onRecovering.run();
                    cancelWaitingRetry.set(taskTimer.schedule(recoveryRetryDelay(refusals),
                            () -> requestUnusedAddress(result, onRecovering, cancelWaitingRetry, refusals + 1)));
                } catch (RuntimeException e) {
                    result.completeExceptionally(e);
                }
                // A cancel between the check and the set found the earlier action
                if (result.isDone()) {
                    cancelWaitingRetry.get().run();
                }
            }
        });
    }

    private static Duration recoveryRetryDelay(int refusals) {
        Duration delay = Duration.ofSeconds(1L << Math.min(refusals, 4));
        return delay.compareTo(RECOVERY_RETRY_MAX_DELAY) > 0 ? RECOVERY_RETRY_MAX_DELAY : delay;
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
                            return toTransactions(response, ownAddresses);
                        }));
    }

    // The check of a send reads no ownership, so it asks for no addresses, whose call could delay or fail the list. The
    // mock answers from its fixture.
    protected CompletableFuture<List<Transaction>> listTransactionsForSendCheck() {
        return tracked(client.listTransactions().thenApply(response -> toTransactions(response, Set.of())));
    }

    // A fresh list, not the held one: a transaction which the event stream has not reported yet must not count as the
    // payment
    protected CompletableFuture<List<Transaction>> listTransactionsBeforeSend() {
        return tracked(client.listTransactions(LIST_BEFORE_SEND_DEADLINE)
                .thenApply(response -> toTransactions(response, Set.of())));
    }

    private static List<Transaction> toTransactions(ListTransactionsResponse response, Set<String> ownAddresses) {
        try {
            return ProtobufUtils.fromProtoStream(response.getTransactionsList(),
                    tx -> Transaction.fromProto(tx, ownAddresses)).toList();
        } catch (UnresolvableProtobufException e) {
            throw new CompletionException(e);
        }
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

    // The last id given to a settled send. A question reads it with the sends it names (findSendQuestion)
    @VisibleForTesting
    long getLastSendId() {
        return unknownOutcomeSendIds.get();
    }

    /**
     * The question to ask before a send of this payment, if a settled send needs a confirmation. The last id and the
     * named sends are read under one lock, so a caller cannot read them in an order which misses a change.
     */
    public synchronized Optional<SendQuestion> findSendQuestion(String address, long amount) {
        long lastSendId = unknownOutcomeSendIds.get();
        return findSendToConfirm(address, amount).map(toConfirm ->
                new SendQuestion(toConfirm, findOtherSettledSendsTo(address, toConfirm), lastSendId));
    }

    /**
     * Sends after the user confirmed that the settled send of the given id (findSendToConfirm) may have paid as well.
     * Fails with SEND_UNRESOLVED if that send is no longer the one to confirm, as the user then confirmed something else,
     * or if a settled send which the question named changed after lastSendIdOfQuestion (SendQuestion.lastSendId):
     * another send can change it between the question and its confirmation, and so can the list before this send.
     */
    public CompletableFuture<String> sendToAddressAfterConfirmation(Optional<String> passphrase,
                                                                    String address,
                                                                    long amount,
                                                                    long confirmedSendId,
                                                                    long lastSendIdOfQuestion) {
        return sendToAddress(passphrase, address, amount, OptionalLong.empty(),
                Optional.of(new SendConfirmation(confirmedSendId, lastSendIdOfQuestion)));
    }

    // What the user confirmed: the settled send to confirm, and the last id of a settled send when they were asked
    private record SendConfirmation(long sendId, long lastSendIdOfQuestion) {
    }

    /**
     * Without a fee rate the daemon applies its default rate. A send of unknown outcome is held as UnknownOutcomeSend
     * and checked (wallet-state.md, Broadcast failure of a send rule 8); one which the daemon recorded but could not
     * broadcast is held without a check (rule 3). While a check blocks, a send fails with
     * SEND_UNRESOLVED and never reaches the daemon; so does one while another is in flight, and one which needs
     * sendToAddressAfterConfirmation. The address must be the canonical one, as the check compares it with the
     * addresses which the daemon lists. The returned future fails after the unknown outcome is held, so a caller which
     * sees the failure finds it in getUnknownOutcomeSend.
     */
    public CompletableFuture<String> sendToAddress(Optional<String> passphrase,
                                                   String address,
                                                   long amount,
                                                   OptionalLong feeRatePerKwu) {
        return sendToAddress(passphrase, address, amount, feeRatePerKwu, Optional.empty());
    }

    private CompletableFuture<String> sendToAddress(Optional<String> passphrase,
                                                    String address,
                                                    long amount,
                                                    OptionalLong feeRatePerKwu,
                                                    Optional<SendConfirmation> confirmation) {
        // The daemon requires the passphrase; an absent one is sent empty and refused as a wrong password.
        var request = SendToAddressRequest.newBuilder()
                .setPassphrase(passphrase.orElse(""))
                .setAddress(PubAddressInfo.newBuilder().setAddress(address))
                .setAmount(amount);
        feeRatePerKwu.ifPresent(request::setFeeRatePerKwu);
        SendToAddressRequest sendRequest = request.build();

        Optional<WalletException> blocked = startSend(address, amount, confirmation);
        if (blocked.isPresent()) {
            return CompletableFuture.failedFuture(blocked.get());
        }
        CompletableFuture<String> result = new CompletableFuture<>();
        startCall(this::listTransactionsBeforeSend).thenApply(this::toTxIdsBefore).whenComplete((txIdsBefore, listFailure) -> {
            if (listFailure != null) {
                endSend();
                result.completeExceptionally(toSendNotStarted(listFailure));
                return;
            }
            Optional<WalletException> notConfirmed = endSendIfNotConfirmed(address, amount, confirmation);
            if (notConfirmed.isPresent()) {
                result.completeExceptionally(notConfirmed.get());
                return;
            }
            long startNanos = nanoClock.getAsLong();
            startCall(() -> submitSend(sendRequest)).whenComplete((txId, failure) -> {
                if (failure == null) {
                    endAcceptedSend(address, amount);
                    result.complete(txId);
                } else if (isUnknownWithoutRecord(failure)) {
                    UnknownOutcomeSend held = holdUnknownOutcomeSend(id -> UnknownOutcomeSend.startCheck(id, address,
                            amount, startNanos, txIdsBefore));
                    result.completeExceptionally(failure);
                    if (held.phase() == UnknownOutcomeSend.Phase.CHECKING) {
                        runCheck(held);
                    }
                } else {
                    findRecord(failure).ifPresentOrElse(recordedTxId -> endRecordedSend(id -> UnknownOutcomeSend.recorded(
                                    id, address, amount, startNanos, txIdsBefore, recordedTxId), recordedTxId),
                            this::endSend);
                    result.completeExceptionally(failure);
                }
            });
        });

        return tracked(result
                .whenComplete((txId, throwable) -> {
                    // Balance and transactions change after a sent payment, and after a failed broadcast, which leaves
                    // the transaction recorded with its inputs spent. After a send of unknown outcome the check reads
                    // them, and the user may look at them.
                    requestBalance();
                    requestTransactions();
                }));
    }

    // A call which throws before it returns its future, also an Error, must still end the send, or the check
    private static <T> CompletableFuture<T> startCall(Supplier<CompletableFuture<T>> call) {
        try {
            return call.get();
        } catch (Throwable e) {
            log.error("A call of a send or of its check threw", e);
            return CompletableFuture.failedFuture(e);
        }
    }

    // Without the list, an earlier identical payment could not be told from this one after an unknown outcome, so the
    // request does not leave. A locked wallet keeps its own reason, which the user can act on.
    private static Throwable toSendNotStarted(Throwable failure) {
        boolean locked = WalletCallOutcome.findWalletException(failure)
                .filter(walletException -> walletException.getReason() == WalletException.Reason.WALLET_NOT_OPEN)
                .isPresent();
        return locked ? failure : new WalletException(WalletException.Reason.SEND_NOT_STARTED,
                "The transactions could not be listed before a send, so it was not sent", Optional.empty(), failure);
    }

    // A failed broadcast which names its recorded transaction has a known outcome (Broadcast failure of a send rule 3),
    // although the daemon states it as maybe applied, so there is nothing to check
    private static boolean isUnknownWithoutRecord(Throwable failure) {
        return WalletCallOutcome.isUnknown(failure) && findRecord(failure).isEmpty();
    }

    private static Optional<String> findRecord(Throwable failure) {
        return WalletCallOutcome.findWalletException(failure).flatMap(WalletException::getUnbroadcastTxId);
    }

    // The mock replaces the daemon call
    protected CompletableFuture<String> submitSend(SendToAddressRequest request) {
        return client.sendToAddress(request).thenApply(SendToAddressResponse::getTxId);
    }

    /**
     * The latest send of unknown outcome of this session and where its check stands, or the latest which the daemon
     * recorded but could not broadcast; the value is null if there is none.
     * A resolved one stays until dismissUnknownOutcomeSend or the next send which took effect, so a screen opened after
     * the check shows its result. A settled one stays until a later send of another payment took effect, which takes
     * its place, or until one of the same payment was accepted. An app restart loses it.
     */
    public ReadOnlyObservable<UnknownOutcomeSend> getUnknownOutcomeSend() {
        return unknownOutcomeSend;
    }

    // "Check again": only an answered check which still blocks runs again
    public void checkUnknownOutcomeSendAgain() {
        Optional.ofNullable(unknownOutcomeSend.get())
                .filter(send -> send.phase().isCheckable())
                .ifPresent(send -> startCheck(send.id(), send.phase()));
    }

    /**
     * The user no longer waits for the check of this send, which they confirmed with what they saw of it. The send is
     * settled then, with every transaction which a check found and without a claim what became of it: other payments go
     * out after one confirmation, and a repeated one keeps its own. Returns false and changes nothing if the check went
     * on since, or while the daemon can still record the send (getWaitLimitRemaining).
     */
    public synchronized boolean stopWaitingForUnknownOutcomeSend(UnknownOutcomeSend seen) {
        UnknownOutcomeSend current = unknownOutcomeSend.get();
        if (!seen.equals(current) || !current.phase().canStopWaiting() || !getWaitLimitRemaining(current).isZero()) {
            return false;
        }
        unknownOutcomeSend.set(current.waitStopped());
        log.info("The user stopped waiting for the check of a send of unknown outcome in {}", current.phase());
        return true;
    }

    // Until then the daemon can still record the send, so a check which finds nothing cannot say that it was not sent,
    // and the wait for it cannot be stopped
    public Duration getWaitLimitRemaining(UnknownOutcomeSend send) {
        Duration remaining = SEND_WAIT_LIMIT.minusNanos(nanoClock.getAsLong() - send.startNanos());
        return remaining.isNegative() ? Duration.ZERO : remaining;
    }

    // The user has seen that the payment was made. A send which still blocks, or whose retry needs a confirmation, stays.
    public synchronized void dismissUnknownOutcomeSend(long id) {
        UnknownOutcomeSend current = unknownOutcomeSend.get();
        if (current != null && current.id() == id && current.phase().isResolved()) {
            unknownOutcomeSend.set(null);
        }
    }

    /**
     * The settled send which a send of this payment has to confirm (sendToAddressAfterConfirmation): an earlier one of
     * the same payment, or of any amount to the same address, also after another payment took its place, otherwise the
     * held one.
     */
    public synchronized Optional<UnknownOutcomeSend> findSendToConfirm(String address, long amount) {
        Optional<UnknownOutcomeSend> held = Optional.ofNullable(unknownOutcomeSend.get())
                .filter(UnknownOutcomeSend::needsConfirmation);
        return findSettledSend(held, send -> send.isPaymentOf(address, amount))
                .or(() -> findSettledSend(held, send -> send.isPaymentTo(address)))
                .or(() -> held);
    }

    /**
     * The other settled sends to this address, the latest last. The one to confirm is the nearest to the new payment,
     * but each of them may still be made.
     */
    public synchronized List<UnknownOutcomeSend> findOtherSettledSendsTo(String address, UnknownOutcomeSend toConfirm) {
        return Stream.concat(replacedSettledSends.stream(),
                        Stream.ofNullable(unknownOutcomeSend.get()).filter(UnknownOutcomeSend::needsConfirmation))
                .filter(send -> send.isPaymentTo(address) && send.id() != toConfirm.id())
                .toList();
    }

    // The held one, else the latest of those whose place another payment took
    private Optional<UnknownOutcomeSend> findSettledSend(Optional<UnknownOutcomeSend> held,
                                                         Predicate<UnknownOutcomeSend> condition) {
        return held.filter(condition)
                .or(() -> replacedSettledSends.stream().filter(condition).reduce((earlier, later) -> later));
    }

    private Optional<WalletException> findSendBlock(String address,
                                                    long amount,
                                                    Optional<SendConfirmation> confirmation) {
        OptionalLong confirmedSendId = confirmation.map(confirmed -> OptionalLong.of(confirmed.sendId()))
                .orElse(OptionalLong.empty());
        UnknownOutcomeSend held = unknownOutcomeSend.get();
        OptionalLong sendIdToConfirm = findSendToConfirm(address, amount)
                .map(send -> OptionalLong.of(send.id()))
                .orElse(OptionalLong.empty());
        String message;
        if (sendInFlight) {
            message = "Another send is in flight";
        } else if (held != null && held.blocksSend()) {
            message = "An earlier send of unknown outcome is not resolved";
        } else if (!confirmedSendId.equals(sendIdToConfirm)) {
            message = "The earlier send of unknown outcome was not confirmed";
        } else {
            return Optional.empty();
        }
        return Optional.of(new WalletException(WalletException.Reason.SEND_UNRESOLVED, message, Optional.empty(), null));
    }

    // One send at a time: of two in flight, both can end without a known outcome, and only one is held and checked.
    // A send which needs no confirmation names no settled send, so its start is the moment of its question.
    private synchronized Optional<WalletException> startSend(String address,
                                                             long amount,
                                                             Optional<SendConfirmation> confirmation) {
        // An id from after this moment would cover changes which no question named
        long lastSendId = Math.min(confirmation.map(SendConfirmation::lastSendIdOfQuestion)
                .orElse(Long.MAX_VALUE), unknownOutcomeSendIds.get());
        Optional<WalletException> blocked = findSendBlock(address, amount, confirmation)
                .or(() -> findNamedSendChangedSince(address, amount, lastSendId));
        if (blocked.isEmpty()) {
            sendInFlight = true;
            lastSendIdOfQuestion = lastSendId;
            restoreGenerationOfSend = restoreGeneration;
        }
        return blocked;
    }

    // The list before the send can show a transaction of a settled payment which the question named: the one to
    // confirm or another one to the same receiver. The user who confirmed did not know it, and the payment then has
    // a later id than every id at the time of the question.
    private synchronized Optional<WalletException> endSendIfNotConfirmed(String address,
                                                                         long amount,
                                                                         Optional<SendConfirmation> confirmation) {
        sendInFlight = false;
        Optional<WalletException> blocked = findSendBlock(address, amount, confirmation)
                .or(() -> findNamedSendChangedSince(address, amount, lastSendIdOfQuestion));
        sendInFlight = blocked.isEmpty();
        return blocked;
    }

    private Optional<WalletException> findNamedSendChangedSince(String address, long amount, long lastSendId) {
        boolean isChanged = findSendToConfirm(address, amount).stream()
                .flatMap(toConfirm -> Stream.concat(Stream.of(toConfirm),
                        findOtherSettledSendsTo(address, toConfirm).stream()))
                .anyMatch(send -> send.id() > lastSendId);
        if (!isChanged) {
            return Optional.empty();
        }
        return Optional.of(new WalletException(WalletException.Reason.SEND_UNRESOLVED,
                "A settled send to the same address changed after the confirmation", Optional.empty(), null));
    }

    // A refused send has no effect, so the next one needs the confirmation of the settled one again
    private synchronized void endSend() {
        sendInFlight = false;
    }

    // Only a repeated payment ends the earlier one. Another payment takes its place, but the user confirmed the risk of
    // that payment, not of a retry of the earlier one.
    private synchronized void endAcceptedSend(String address, long amount) {
        sendInFlight = false;
        replaceHeldSend(address, amount);
        unknownOutcomeSend.set(null);
    }

    // The wallet holds the payment whose broadcast failed, and it may still confirm, so a repeated one is asked for. As
    // a retry it does not end the earlier send of the same payment: a third one could pay a third time.
    private synchronized void endRecordedSend(LongFunction<UnknownOutcomeSend> recordedOfId, String txId) {
        sendInFlight = false;
        UnknownOutcomeSend recorded = recordedOfId.apply(nextSendId());
        unknownOutcomeSend.set(replaceHeldSend(recorded.address(), recorded.amount())
                .map(earlier -> earlier.withRecordedRetry(recorded.id(), txId))
                .orElse(recorded));
    }

    // The hold starts under the lock which ends the send, so no other send starts in between
    private synchronized UnknownOutcomeSend holdUnknownOutcomeSend(LongFunction<UnknownOutcomeSend> sendOfId) {
        sendInFlight = false;
        UnknownOutcomeSend send = sendOfId.apply(nextSendId());
        UnknownOutcomeSend linked = replaceHeldSend(send.address(), send.amount()).map(send::after).orElse(send);
        UnknownOutcomeSend held = restoreGenerationOfSend == restoreGeneration ? linked : linked.outcomeUnknown();
        unknownOutcomeSend.set(held);
        log.warn("A send ended without a known outcome; the wallet is checked before another send");
        return held;
    }

    // A transaction which the daemon recorded after the last check of a settled send is listed before a later send, so
    // it is no candidate of that one. Without this no question would name it.
    private synchronized Set<String> toTxIdsBefore(List<Transaction> listed) {
        replacedSettledSends.replaceAll(send -> addListed(send, listed));
        Optional.ofNullable(unknownOutcomeSend.get())
                .filter(UnknownOutcomeSend::needsConfirmation)
                .ifPresent(held -> unknownOutcomeSend.set(addListed(held, listed)));
        return listed.stream().map(Transaction::getTxId).collect(Collectors.toUnmodifiableSet());
    }

    private UnknownOutcomeSend addListed(UnknownOutcomeSend settled, List<Transaction> listed) {
        // No text of a payment not sent names what its check found
        List<String> known = settled.phase() == UnknownOutcomeSend.Phase.NOT_SENT ? List.of() : settled.knownTxIds();
        List<String> added = settled.findCandidates(listed).stream()
                .map(Transaction::getTxId)
                .filter(txId -> !known.contains(txId))
                .toList();
        return added.isEmpty() ? settled : settled.withListed(nextSendId(), added);
    }

    // Under the lock which publishes the send of the id, so that a question which reads the last id (getLastSendId)
    // also finds every send up to it
    private long nextSendId() {
        checkState(Thread.holdsLock(this), "A send id is given under the lock of the wallet service");
        return unknownOutcomeSendIds.incrementAndGet();
    }

    // Returns the settled send of the same payment, which the new one ends
    private Optional<UnknownOutcomeSend> replaceHeldSend(String address, long amount) {
        Optional.ofNullable(unknownOutcomeSend.get())
                .filter(UnknownOutcomeSend::needsConfirmation)
                .ifPresent(replacedSettledSends::add);
        Optional<UnknownOutcomeSend> samePayment = replacedSettledSends.stream()
                .filter(send -> send.isPaymentOf(address, amount))
                .findFirst();
        samePayment.ifPresent(replacedSettledSends::remove);
        return samePayment;
    }

    // A restored wallet does not hold the records of the lost one. A check against it could call a payment not sent which
    // the lost wallet made. That goes for a send which is in flight as well.
    private synchronized void stopTrackingUnknownOutcomeSend() {
        restoreGeneration++;
        Optional.ofNullable(unknownOutcomeSend.get())
                .filter(UnknownOutcomeSend::blocksSend)
                .ifPresent(send -> unknownOutcomeSend.set(send.outcomeUnknown()));
    }

    private void onWalletSynced() {
        Optional.ofNullable(unknownOutcomeSend.get())
                .filter(UnknownOutcomeSend::checksAgainAfterSync)
                .ifPresent(send -> taskTimer.schedule(Duration.ZERO, () -> startCheck(send.id(), send.phase())));
    }

    // Starts a check of the held send if it is still in the given phase, so two triggers never run two checks
    private void startCheck(long id, UnknownOutcomeSend.Phase expected) {
        UnknownOutcomeSend checking;
        synchronized (this) {
            UnknownOutcomeSend current = unknownOutcomeSend.get();
            if (current == null || current.id() != id || current.phase() != expected) {
                return;
            }
            checking = current.with(UnknownOutcomeSend.Phase.CHECKING, Optional.empty());
            unknownOutcomeSend.set(checking);
        }
        runCheck(checking);
    }

    /**
     * The check of a send of unknown outcome (wallet-state.md, Broadcast failure of a send rule 8). It runs once the
     * wallet reports that it is synced, as ListTransactions waits for the wallet lock which a sync holds. A listed
     * transaction is only a candidate: one RebroadcastTransaction of it decides, by the daemon's reason, never by its
     * description. A failed call fails closed.
     */
    private void runCheck(UnknownOutcomeSend send) {
        startCall(this::requestWalletSynced)
                .thenCompose(synced -> {
                    if (!synced) {
                        return CompletableFuture.completedFuture(send.with(
                                UnknownOutcomeSend.Phase.WAITING_FOR_SYNC, Optional.empty()));
                    }
                    // Read before the list is asked for: the daemon can record the payment between a list which it took
                    // before its wait limit and the answer which arrives after it
                    boolean waitLimitPassed = getWaitLimitRemaining(send).isZero();
                    return listTransactionsForSendCheck()
                            .thenCompose(listed -> decide(send, send.findCandidates(listed), waitLimitPassed));
                })
                .exceptionally(failure -> send.with(UnknownOutcomeSend.Phase.CHECK_FAILED, Optional.of(failure)))
                .thenAccept(this::applyCheck);
    }

    private CompletableFuture<UnknownOutcomeSend> decide(UnknownOutcomeSend send,
                                                         List<Transaction> listedCandidates,
                                                         boolean waitLimitPassed) {
        List<String> candidates = listedCandidates.stream().map(Transaction::getTxId).toList();
        keepFound(send, candidates);
        // Until the wait limit the daemon can still record this send. A candidate can then be the transaction of an
        // earlier send of the same payment which the wallet lists again, and the second payment would go unnoticed.
        if (!waitLimitPassed && (candidates.isEmpty() || send.earlier().isPresent())) {
            return CompletableFuture.completedFuture(send.with(UnknownOutcomeSend.Phase.WAITING_FOR_WAIT_LIMIT,
                    candidates, Optional.empty()));
        }
        if (candidates.isEmpty()) {
            return CompletableFuture.completedFuture(send.notHeld(candidates));
        }
        if (candidates.size() > 1) {
            // Which of them is this send cannot be told. Once all are confirmed nothing is left to wait for: none will
            // leave the list, and the daemon records no further one.
            boolean allConfirmed = waitLimitPassed
                    && listedCandidates.stream().allMatch(transaction -> transaction.getNumConfirmations() > 0);
            return CompletableFuture.completedFuture(send.with(allConfirmed
                    ? UnknownOutcomeSend.Phase.CONFIRMED
                    : UnknownOutcomeSend.Phase.SEVERAL_CANDIDATES, candidates, Optional.empty()));
        }
        return startCall(() -> rebroadcastTransaction(candidates.get(0))).handle((broadcastTxIds, failure) -> failure == null
                ? send.with(UnknownOutcomeSend.Phase.SENT, candidates, Optional.empty())
                : afterFailedRebroadcast(send, candidates, failure));
    }

    // Another event can end the check before its answer, and what it found may be the payment
    private synchronized void keepFound(UnknownOutcomeSend checking, List<String> candidates) {
        if (!candidates.isEmpty() && checking.equals(unknownOutcomeSend.get())) {
            unknownOutcomeSend.set(checking.with(checking.phase(), candidates, Optional.empty()));
        }
    }

    private static UnknownOutcomeSend afterFailedRebroadcast(UnknownOutcomeSend send,
                                                             List<String> candidates,
                                                             Throwable failure) {
        UnknownOutcomeSend checkFailed = send.with(UnknownOutcomeSend.Phase.CHECK_FAILED, candidates,
                Optional.of(failure));
        return WalletCallOutcome.findWalletException(failure)
                .flatMap(WalletException::getDaemonReason)
                .map(reason -> switch (reason) {
                    case TX_ALREADY_CONFIRMED ->
                            send.with(UnknownOutcomeSend.Phase.CONFIRMED, candidates, Optional.empty());
                    case BROADCAST_FAILED ->
                            send.with(UnknownOutcomeSend.Phase.RECORDED, candidates, Optional.of(failure));
                    // A record which lived in memory only and is gone, for example after a restart of the daemon
                    case TX_NOT_FOUND -> send.notHeld(candidates);
                    // TransactionNotPending among other states: taken back, abandoned or replaced. It may still confirm.
                    case ILLEGAL_STATE -> send.noLongerTracked(candidates);
                    default -> checkFailed;
                })
                .orElse(checkFailed);
    }

    // An answer for a send which is no longer held, or which another check replaced, is dropped
    private void applyCheck(UnknownOutcomeSend result) {
        boolean recheck;
        UnknownOutcomeSend checked;
        synchronized (this) {
            // While a restore runs the daemon may already hold the restored wallet, which proves nothing: it can list
            // an older payment like this one which the lost wallet did not list
            checked = !result.blocksSend() && restoreRunning.get()
                    ? result.outcomeUnknown()
                    : result;
            UnknownOutcomeSend current = unknownOutcomeSend.get();
            if (current == null || current.id() != checked.id() || current.phase() != UnknownOutcomeSend.Phase.CHECKING) {
                return;
            }
            unknownOutcomeSend.set(checked);
            // The report which this check read may be older than one which arrived meanwhile and said synced
            recheck = checked.phase() == UnknownOutcomeSend.Phase.WAITING_FOR_SYNC && Boolean.TRUE.equals(walletSynced.get());
        }
        log.info("The check of a send of unknown outcome ended in {}", checked.phase());
        if (checked.phase() == UnknownOutcomeSend.Phase.WAITING_FOR_WAIT_LIMIT) {
            scheduleWaitingSendCheck(checked);
        } else if (recheck) {
            taskTimer.schedule(Duration.ZERO, () -> startCheck(checked.id(), checked.phase()));
        }
    }

    // A fresh report: the check runs only after a call of the channel succeeded. The mock answers from its state.
    protected CompletableFuture<Boolean> requestWalletSynced() {
        return fetchWalletReport().thenApply(WalletService::isWalletSynced);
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

    private static Runnable scheduleTask(Duration delay, Runnable task) {
        Scheduler scheduler = Scheduler.run(task)
                .host(WalletService.class)
                .runnableName("walletServiceTask")
                .after(delay.toMillis());
        return scheduler::stop;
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
        return WalletCallOutcome.findWalletException(throwable)
                .flatMap(walletException -> switch (walletException.getReason()) {
                    case WALLET_NOT_OPEN -> Optional.of(State.LOCKED);
                    case WALLET_MISSING -> Optional.of(State.MISSING);
                    case DAEMON_UNAVAILABLE, UNSUPPORTED_CALL, CLIENT_NOT_READY -> Optional.of(State.UNAVAILABLE);
                    // A timeout says nothing about the wallet, the daemon may hold its lock for a sync
                    default -> Optional.empty();
                });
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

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

import bisq.account.accounts.Account;
import bisq.account.accounts.AccountPayload;
import bisq.account.accounts.util.AccountUtils;
import bisq.account.payment_method.PaymentMethod;
import bisq.account.payment_method.PaymentMethodSpec;
import bisq.bonded_roles.BondedRoleType;
import bisq.bonded_roles.BondedRolesService;
import bisq.bonded_roles.bonded_role.AuthorizedBondedRolesService;
import bisq.bonded_roles.release.AppType;
import bisq.bonded_roles.security_manager.alert.AlertService;
import bisq.bonded_roles.security_manager.alert.AuthorizedAlertDataUtils;
import bisq.burningman.mu_sig.BurningmanSnapshot;
import bisq.chat.mu_sig.open_trades.MuSigOpenTradeChannel;
import bisq.chat.mu_sig.open_trades.MuSigOpenTradeChannelService;
import bisq.common.application.Service;
import bisq.common.bitcoin.BitcoinNetwork;
import bisq.common.monetary.Monetary;
import bisq.common.mu_sig.MuSigActivation;
import bisq.common.mu_sig.MuSigDaemonInfo;
import bisq.common.mu_sig.MusigdException;
import bisq.common.mu_sig.MusigdOutcome;
import bisq.common.mu_sig.MusigdReason;
import bisq.common.observable.Pin;
import bisq.common.observable.collection.ReadOnlyObservableSet;
import bisq.common.observable.map.ObservableHashMap;
import bisq.common.threading.AbortPolicyWithLogging;
import bisq.common.threading.ExecutorFactory;
import bisq.common.util.ExceptionUtil;
import bisq.common.util.StringUtils;
import bisq.common.timer.Scheduler;
import bisq.contract.mu_sig.MuSigContract;
import bisq.identity.Identity;
import bisq.identity.IdentityService;
import bisq.network.NetworkService;
import bisq.network.StartupReplay;
import bisq.network.identity.NetworkId;
import bisq.network.p2p.message.EnvelopePayloadMessage;
import bisq.network.p2p.services.confidential.ConfidentialMessageService;
import bisq.offer.mu_sig.MuSigOffer;
import bisq.offer.mu_sig.MuSigOfferPolicy;
import bisq.offer.mu_sig.MuSigOfferPolicyException;
import bisq.offer.options.AccountOption;
import bisq.offer.options.OfferOptionUtil;
import bisq.offer.price.spec.PriceSpec;
import bisq.persistence.DbSubDirectory;
import bisq.persistence.Persistence;
import bisq.persistence.WriteWithoutDropPersistenceClient;
import bisq.persistence.backup.BackupFileInfo;
import bisq.settings.SettingsService;
import bisq.support.arbitration.mu_sig.MuSigArbitrationStateChangeMessage;
import bisq.support.dispute.mu_sig.MuSigDisputeCasePaymentDetailsRequest;
import bisq.support.mediation.mu_sig.MuSigMediationStateChangeMessage;
import bisq.trade.ServiceProvider;
import bisq.trade.TradeRestrictedException;
import bisq.trade.TradeRestriction;
import bisq.trade.mu_sig.arbitration.MuSigTraderArbitrationService;
import bisq.trade.exceptions.TradeProtocolException;
import bisq.trade.exceptions.TradeProtocolFailure;
import bisq.chat.ChatService;
import bisq.common.observable.collection.CollectionObserver;
import bisq.common.observable.map.HashMapObserver;
import bisq.trade.mu_sig.events.MuSigTradeEvent;
import bisq.trade.mu_sig.events.blockchain.DepositTxConfirmedEvent;
import bisq.trade.mu_sig.events.buyer.BuyersCloseTradeTimeoutEvent;
import bisq.trade.mu_sig.events.buyer.PaymentInitiatedEvent;
import bisq.trade.mu_sig.events.mediation.MediationResultAcceptedEvent;
import bisq.trade.mu_sig.events.mediation.MediationResultRejectedEvent;
import bisq.trade.mu_sig.events.seller.PaymentReceiptConfirmedEvent;
import bisq.trade.mu_sig.events.seller.SellersCloseTradeTimeoutEvent;
import bisq.trade.mu_sig.events.taker.MuSigTakeOfferEvent;
import bisq.trade.mu_sig.events.warning_path.PublishOwnWarningTxEvent;
import bisq.trade.mu_sig.grpc.MuSigDaemonInfoProvider;
import bisq.trade.mu_sig.grpc.MusigGrpcClient;
import bisq.trade.mu_sig.grpc.TradeChainStatusSubscription;
import bisq.trade.mu_sig.handler.MuSigStepGuard;
import bisq.trade.mu_sig.mediation.MuSigTraderMediationService;
import bisq.trade.mu_sig.messages.network.MuSigCustomPayoutPsbtMessage;
import bisq.trade.mu_sig.messages.network.MuSigMediationResultRejectionMessage;
import bisq.trade.mu_sig.messages.network.MuSigReportErrorMessage;
import bisq.trade.mu_sig.messages.network.MuSigTradeMessage;
import bisq.trade.mu_sig.messages.network.SetupTradeMessage_A;
import bisq.trade.mu_sig.messages.network.handler.maker.MuSigTakeOfferRequestValidator;
import bisq.trade.mu_sig.protocol.MuSigBuyerAsMakerProtocol;
import bisq.trade.mu_sig.protocol.MuSigBuyerAsTakerProtocol;
import bisq.trade.mu_sig.protocol.MuSigAcceptanceDoubt;
import bisq.trade.mu_sig.protocol.MuSigHeldPeerMessages;
import bisq.trade.mu_sig.protocol.MuSigProtocol;
import bisq.trade.mu_sig.protocol.MuSigSellerAsMakerProtocol;
import bisq.trade.mu_sig.protocol.MuSigSellerAsTakerProtocol;
import bisq.trade.mu_sig.protocol.MuSigSetupExpiry;
import bisq.trade.mu_sig.protocol.MuSigStepFailurePolicy;
import bisq.trade.mu_sig.protocol.MuSigTradeState;
import bisq.trade.protobuf.GetTradeStatusRequest;
import bisq.trade.protobuf.MusigGrpc;
import bisq.trade.protocol.handler.TradeMessageHandler;
import bisq.trade.protocol.messages.PendingTradeMessages;
import bisq.user.UserService;
import bisq.user.banned.BannedUserProfileData;
import bisq.user.banned.BannedUserService;
import bisq.user.contact_list.ContactListService;
import bisq.user.contact_list.ContactReason;
import bisq.user.profile.UserProfile;
import bisq.user.profile.UserProfileService;
import bisq.wallet.musigd.MusigdCookie;
import bisq.wallet.musigd.MusigdErrors;
import com.google.common.annotations.VisibleForTesting;
import io.grpc.Status;
import io.grpc.StatusRuntimeException;
import lombok.Getter;
import lombok.extern.slf4j.Slf4j;

import javax.annotation.Nullable;
import java.io.IOException;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BiFunction;
import java.util.function.LongSupplier;
import java.util.function.Predicate;

import static bisq.offer.options.OfferOptionUtil.createSaltedAccountPayloadHash;
import static com.google.common.base.Preconditions.checkArgument;
import static com.google.common.base.Preconditions.checkNotNull;
import static com.google.common.base.Preconditions.checkState;

@Slf4j
public final class MuSigTradeService extends WriteWithoutDropPersistenceClient<MuSigTradeStore> implements Service, ConfidentialMessageService.Listener {
    // musigd is found through the cookie in its data directory, always on 127.0.0.1 (MusigdChannel)
    @Getter
    public static class Config {
        private final Path musigdCookieFile;

        public Config(Path musigdCookieFile) {
            this.musigdCookieFile = musigdCookieFile;
        }

        /**
         * A former {@code grpcServer} host and port is ignored, with one warning, as a developer who still starts
         * musigd with a fixed port would otherwise only see that no cookie is found.
         */
        public static Config from(com.typesafe.config.Config config, Path appDataDir) {
            Path cookieFile = MusigdCookie.defaultFile(appDataDir);
            if (config.hasPath("grpcServer")) {
                log.warn("The config key trade.muSig.grpcServer is ignored. bisq2 finds musigd through its cookie {}; "
                        + "start musigd with --data-dir {}", cookieFile, cookieFile.getParent());
            }
            return new Config(cookieFile);
        }
    }

    private final ServiceProvider serviceProvider;
    private final NetworkService networkService;
    private final IdentityService identityService;
    private final SettingsService settingsService;
    private final BannedUserService bannedUserService;
    private final AlertService alertService;
    private final MuSigOpenTradeChannelService muSigOpenTradeChannelService;
    private final ContactListService contactListService;
    private final UserProfileService userProfileService;

    @Getter
    private final MuSigTraderMediationService muSigTraderMediationService;
    @Getter
    private final MuSigTraderArbitrationService muSigTraderArbitrationService;
    private final MuSigTradeDisputeService muSigTradeDisputeService;
    private final MuSigMediationCustomPayoutService muSigMediationCustomPayoutService;

    @Getter
    private final MuSigTradeStore persistableStore = new MuSigTradeStore();
    private volatile boolean persistAfterLoad;
    @Getter
    private final Persistence<MuSigTradeStore> persistence;
    @Getter
    private final MusigGrpcClient musigGrpcClient;
    @Getter
    private final MuSigDaemonInfoProvider muSigDaemonInfoProvider;
    private final AppType appType;

    // We don't persist the protocol, only the model.
    private final Map<String, MuSigProtocol> tradeProtocolById = new ConcurrentHashMap<>();

    // Set by MuSigService from the activation gate. False also while MuSig winds down: open trades run on, but no new
    // offer, take or take request is accepted (bisq-musig ADR-0008 D6). Starts false, so a node never takes before the
    // gate allowed it.
    @Getter
    private volatile boolean newTradesAllowed;
    // Written from the alert-set observer thread, read from trade calls on other threads. One value, replaced whole,
    // so that a recompute which ends one restriction and starts another never reads as unrestricted in between
    private volatile TradeRestriction tradeRestriction = TradeRestriction.NONE;

    private Pin authorizedAlertDataSetPin, numDaysAfterRedactingTradeDataPin;
    private Pin tradeByIdPin, muSigOpenTradeChannelPin, bannedUserProfileDataSetPin;
    private Scheduler numDaysAfterRedactingTradeDataScheduler;
    static final Duration ACCOUNT_DATA_REDACTION_INTERVAL = Duration.ofHours(1);
    private volatile Duration accountDataRedactionInterval = ACCOUNT_DATA_REDACTION_INTERVAL;
    // The text field of the setting stores each value which the user types, so 36 on the way to 365. A value counts
    // once it stayed unchanged for this delay. Not derived: well above the time it takes to type a number of days, and
    // the removal is not urgent
    static final Duration SETTING_CHANGE_REDACTION_DELAY = Duration.ofMinutes(1);
    // Runs the pass after a change of the setting once its delay passed, and returns what cancels it
    private volatile BiFunction<Duration, Runnable, Runnable> settingChangeRedactionScheduler = (delay, task) -> {
        Scheduler scheduler = Scheduler.run(task).host(this).runnableName("redactAfterSettingChange")
                .after(delay.toMillis());
        // Without waiting: the user's thread changes the setting
        return scheduler::shutdownNow;
    };
    private final Object settingChangeRedactionLock = new Object();
    // Guarded by settingChangeRedactionLock: cancels the run which the last change of the setting scheduled
    private Optional<Runnable> cancelSettingChangeRedaction = Optional.empty();
    // Guarded by settingChangeRedactionLock. Set by the shutdown when it cancels the scheduled run, before isShutDown:
    // a call of the setting observer which is already in flight then schedules no new run
    private boolean isSettingChangeRedactionStopped;
    // The value at the start, then each value of the setting which stayed unchanged for SETTING_CHANGE_REDACTION_DELAY.
    // A pass uses the higher of it and the current value. Null before the start, when the pass reads the setting
    @Nullable
    private volatile Integer settledNumDaysAfterRedactingTradeData;
    private final Object accountDataRedactionPassLock = new Object();
    // Guarded by accountDataRedactionPassLock: the pass which runs or waits last, and whether it waits
    private CompletableFuture<Void> lastAccountDataRedactionPass = CompletableFuture.completedFuture(null);
    private boolean isAccountDataRedactionPassWaiting;
    private final PendingTradeMessages<MuSigTradeMessage> pendingTradeMessages = new PendingTradeMessages<>();
    // The time a trader waits for the cooperative closure before it closes alone. Not derived: a day leaves the peer
    // time across time zones; to be reviewed with the timelocks of ADR-0001
    static final Duration CLOSE_TRADE_TIMEOUT = Duration.ofHours(24);
    // Not derived: one cheap GetTradeStatus per hour, against a closure which can take days
    static final Duration CLOSE_TRADE_RECHECK = Duration.ofHours(1);
    // Above the 60 s call deadline of GetTradeStatus (MusigdCallDeadlines)
    static final Duration SNAPSHOT_STATUS_CHECK_STALE_AFTER = Duration.ofMinutes(2);
    private final Map<String, Scheduler> closeTradeTimeoutSchedulerByTradeId = new ConcurrentHashMap<>();
    // The retry of a kept step per trade (ADR-0009 R3)
    private final Map<String, StepRetry> stepRetryByTradeId = new ConcurrentHashMap<>();
    // The first status read without a payout of an unbroken run, per trade whose acceptance is in doubt. Memory only:
    // a restart of the app starts a new run with its first read
    private final Map<String, MuSigAcceptanceDoubt.AbsentRead> absentReadByTradeId = new ConcurrentHashMap<>();
    private final Map<String, TradeChainStatusSubscription> depositObservationByTradeId = new ConcurrentHashMap<>();
    // The trades whose maker's account data a resume or a confirmed snapshot of this run of the app sent again, and
    // those whose confirmation in this run sent it (deposit-confirmation.md rule 8a)
    private final Set<String> makersAccountPayloadResentTradeIds = ConcurrentHashMap.newKeySet();
    private final Set<String> makersAccountPayloadSentAtConfirmationTradeIds = ConcurrentHashMap.newKeySet();
    // The taker's copies of its deposit message in this run of the app, per trade (deposit-confirmation.md rule 8c)
    private final Map<String, MuSigTakersDepositMessageCopies> takersDepositMessageCopiesByTradeId =
            new ConcurrentHashMap<>();
    // Not derived from a fee model: 12 blocks at the 10 min target. The taker publishes right after it signed, so a
    // DepositTx without a confirmation after that time was not published or pays a fee rate below the market. Until
    // the deposit timeout of ADR-0005 D7 exists, the user is only told (deposit-confirmation.md rule 12)
    static final Duration DEPOSIT_CONFIRMATION_OVERDUE_AFTER = Duration.ofHours(2);
    private final Map<String, Scheduler> depositConfirmationOverdueSchedulerByTradeId = new ConcurrentHashMap<>();
    // When the trade status check of a chain snapshot was requested, per trade, while it has not run
    private final Map<String, Long> snapshotStatusCheckRequestDateByTradeId = new ConcurrentHashMap<>();
    // The tip of the last chain snapshot of this run and when a snapshot first showed it, per trade (close-timeouts.md
    // rule 7). musigd sends an unchanged tip again (with a stale alert, or on a reopened stream), so the date of a
    // snapshot is the date of its tip, not of its receipt
    private final Map<String, TipReceipt> tipReceiptByTradeId = new ConcurrentHashMap<>();
    // About 12 block intervals: a new tip comes with each block, so an older one means a stalled stream or chain view.
    // The seller does not wait for the daemon's SwapTx on it, and its receipt confirmation is assessed without chain
    // data (seller-release-cutoff.md)
    static final Duration SWAP_DUE_SNAPSHOT_STALE_AFTER = Duration.ofHours(2);
    // The instance ID of the daemon for which the open trades were resumed, null while no daemon is ready
    // The instance ID that the last resume saw; the provider holds only the newest report, so a change needs this copy
    private final AtomicReference<String> readyDaemonInstanceId = new AtomicReference<>();
    // A memory bound against a peer who makes the executor reject its messages, not derived from a load figure
    static final int MAX_RESUBMISSIONS = 1000;
    // An abort at the marker can wait for musigd's wallet lock, and its one thread also runs the releases
    private static final Duration MARKER_ABORT_DEADLINE = Duration.ofSeconds(10);
    // The local actions of the user which a kept payment step runs again; no state of the Warning path takes them
    private static final List<Class<? extends MuSigTradeEvent>> KEPT_PAYMENT_STEP_EVENTS =
            List.of(PaymentInitiatedEvent.class, PaymentReceiptConfirmedEvent.class);
    // A daemon call holds its worker for up to its deadline, so the workers bound the trades which wait for musigd at
    // the same time; the trades above wait in the executor queue (step-failures.md rule 21). One trade holds at most two
    // workers while its call waits: the call, and one task of the trade which waits for the step (awaitNoStepInFlight).
    // So four trades with a call to a daemon which does not answer hold every worker until their deadline, and then
    // every trade waits. Not derived from a load figure; a pool of its own for the daemon calls would remove the bound
    // and needs a commit which runs after the call without a worker (a decision of the bisq2 developers).
    static final int TRADE_TASK_WORKERS = 8;
    // The waiting tasks of all lanes, as the queue of the former single-worker executor
    static final int TRADE_TASK_CAPACITY = 100;
    private final AtomicInteger waitingResubmissions = new AtomicInteger();
    // Two changes of the alerts can run at the same time. The lock lets each change compare the restrictions before and
    // after its own update, so that no change misses the end of a restriction.
    private final Object tradeRestrictionsLock = new Object();
    private volatile boolean isShutDown;
    // The wallet reported that it completed its sync (WalletService.getWalletSynced); the application passes it. False
    // until the application passed it, so an application which forgets the wiring holds the trades instead of funding
    // from an unknown wallet. An application without a wallet service passes true itself, as musigd then refuses an
    // unfunded deposit on its own (step-failures.md rule 16).
    // A mirror of the wallet report, which stays the source of truth; the trade module cannot read it. Its writers are
    // onWalletSyncedChanged (the report) and markWalletReportUnknown (false at a new daemon instance). So it is true
    // only while the last passed report was true. It is false while the report is true only before the first report
    // and between a new instance and the next change of the report. Add no other writer.
    private final AtomicBoolean walletSynced = new AtomicBoolean(false);
    // The spendable balance which the wallet reported last (BalanceBreakdown.spendable); the application passes it.
    // Empty before the first report and without a wallet service: then the maker does not check its funds
    private final AtomicReference<Optional<Long>> spendableSats = new AtomicReference<>(Optional.empty());
    // Set once by the application which passes the wallet sync report; null in an application without a wallet
    // service, whose report a restart of musigd does not make stale
    @Nullable
    private volatile Runnable newDaemonInstanceHandler;
    private Pin daemonInfoPin;
    private final Map<String, Pin> tradeStatePinByTradeId = new ConcurrentHashMap<>();
    // The maker's own clock for the bound of pending setups (mu-sig-pending-setups.md rule 4): the take offer date is
    // chosen by the taker. Memory only; a stored setup counts from the start of the service
    private final Map<String, Long> setupAdmissionDateByTradeId = new ConcurrentHashMap<>();
    private volatile long startDate;
    // The clock of the setup expiry, of the admission dates, of the start date, of the bound of pending setups and of
    // the dates and the age of the chain snapshots
    private volatile LongSupplier clock = System::currentTimeMillis;
    // The monotonic clock of the status reads which prove that musigd holds no signature of an acceptance in doubt
    // (MuSigAcceptanceDoubt.FENCE): a suspended host or a stepped wall clock cannot shorten their distance
    private volatile LongSupplier nanoClock = System::nanoTime;
    // Not derived: a setup ends at most this long after SETUP_TTL, at the cost of one lock-free pass over the trades
    static final Duration SETUP_EXPIRY_SWEEP_INTERVAL = Duration.ofMinutes(10);
    private volatile Duration setupExpirySweepInterval = SETUP_EXPIRY_SWEEP_INTERVAL;
    private Scheduler setupExpirySweepScheduler;
    // Asks musigd to unlock the coins of each setup which ended before the commit point (mu-sig-pending-setups.md rule
    // 8). Its calls run on an executor of their own, so a daemon which does not answer holds no worker of the lanes.
    // Null before the start and after the shutdown
    @Nullable
    private volatile MuSigSetupRelease setupRelease;
    @Nullable
    private volatile ExecutorService setupReleaseExecutor;
    // The trades whose abort at the marker runs or waits for the executor
    private final Set<String> tradeIdsWithMarkerAbort = ConcurrentHashMap.newKeySet();
    // Runs a retry of a release after its delay and returns what cancels it
    private volatile BiFunction<Duration, Runnable, Runnable> setupReleaseRetryScheduler = (delay, task) -> {
        Scheduler scheduler = Scheduler.run(task).host(this).runnableName("setupRelease").after(delay.toMillis());
        return scheduler::stop;
    };
    // Coordinates early-message buffering with protocol registration: the decision "no protocol, so the
    // message is pending" and the registration of a protocol are one step, for trade, dispute and
    // settlement messages. Never acquire a protocol monitor or process messages while holding this lock;
    // those operations can call blocking RPCs.
    private final Object pendingMessagesLock = new Object();
    // Serializes maker-side trade creation so two concurrent take requests for the same trade id
    // cannot race a second trade or protocol into the registries, and so that the bound of one pending setup for an
    // offer and a taker sees every trade created before it. It also makes a change of newTradesAllowed and the
    // registration of a new trade (maker and taker) one step each: a trade registered after the flag was cleared would
    // not be counted by the activation gate, which counts the open trades after it cleared the flag. The gate waits for
    // this lock while it holds its own, so no daemon call or other blocking call may run inside it. The validation of a
    // take offer request runs inside (#5124: a copy of a handled request must find its trade before it is validated).
    // It only reads memory (the cached daemon report, market prices, burningman lists, own offers) and checks the
    // contract signature, so its time is bounded CPU work per request.
    private final Object tradeCreationLock = new Object();

    private volatile ExecutorService executor;
    // The tasks of a trade run in order in its lane; the lanes of the trades share the workers of the executor
    private volatile MuSigTradeTaskLanes tradeTaskLanes;

    // A completed write of the trade store before a call that needs it on disk (ADR-0009 D4). Not derived: far above a
    // normal write, and short enough that a stuck disk fails the step instead of holding the monitor of the trade
    private static final Duration COMPLETED_WRITE_TIMEOUT = Duration.ofSeconds(10);

    public MuSigTradeService(Config config, ServiceProvider serviceProvider, AppType appType) {
        this.serviceProvider = serviceProvider;
        networkService = serviceProvider.getNetworkService();
        identityService = serviceProvider.getIdentityService();
        settingsService = serviceProvider.getSettingsService();
        bannedUserService = serviceProvider.getUserService().getBannedUserService();
        alertService = serviceProvider.getBondedRolesService().getAlertService();
        ChatService chatService = serviceProvider.getChatService();
        muSigOpenTradeChannelService = chatService.getMuSigOpenTradeChannelService();
        contactListService = serviceProvider.getUserService().getContactListService();
        userProfileService = serviceProvider.getUserService().getUserProfileService();

        UserService userService = serviceProvider.getUserService();
        BondedRolesService bondedRolesService = serviceProvider.getBondedRolesService();
        musigGrpcClient = new MusigGrpcClient(config.getMusigdCookieFile());
        muSigDaemonInfoProvider = new MuSigDaemonInfoProvider(config.getMusigdCookieFile());

        muSigTraderMediationService = new MuSigTraderMediationService(
                networkService,
                chatService,
                userService,
                bondedRolesService);

        muSigTraderArbitrationService = new MuSigTraderArbitrationService(
                networkService,
                chatService,
                userService,
                bondedRolesService);
        muSigTradeDisputeService = new MuSigTradeDisputeService(
                bannedUserService,
                muSigOpenTradeChannelService,
                muSigTraderMediationService,
                muSigTraderArbitrationService,
                this::findOpenTrade,
                networkId -> isDisputeAgent(bondedRolesService.getAuthorizedBondedRolesService(), networkId),
                this::persist);
        muSigMediationCustomPayoutService = new MuSigMediationCustomPayoutService();

        persistence = serviceProvider.getPersistenceService().getOrCreatePersistence(
                this, DbSubDirectory.PRIVATE, persistableStore);

        this.appType = appType;
    }


    /* --------------------------------------------------------------------- */
    // Service
    /* --------------------------------------------------------------------- */

    public CompletableFuture<Boolean> initialize() {
        log.info("initialize");
        startDate = clock.getAsLong();

        ExecutorService workers = ExecutorFactory.boundedCachedPool("MuSigTradeService",
                TRADE_TASK_WORKERS,
                TRADE_TASK_WORKERS,
                30,
                TRADE_TASK_CAPACITY,
                new AbortPolicyWithLogging("MuSigTradeService", TRADE_TASK_CAPACITY, TRADE_TASK_WORKERS));
        ((ThreadPoolExecutor) workers).allowCoreThreadTimeOut(true);
        // The lanes first: a caller on another thread which sees the executor (resumeTrades) also sees its lanes
        tradeTaskLanes = new MuSigTradeTaskLanes(workers, TRADE_TASK_CAPACITY);
        executor = workers;
        // Before the stored trades: the observer of a stored failed trade asks for its release at its registration
        ExecutorService releaseExecutor = ExecutorFactory.newSingleThreadExecutor("MuSigSetupRelease");
        setupReleaseExecutor = releaseExecutor;
        setupRelease = new MuSigSetupRelease(this::isDaemonReady, releaseExecutor, setupReleaseRetryScheduler);

        return musigGrpcClient.initialize()
                .thenApply(result -> {
                    persistableStore.getTrades().forEach(this::createAndAddTradeProtocol);

                    // The trade restrictions of the stored alerts must be known before the replay of the messages
                    // which the node processed earlier in this run, for example from the mailbox (see
                    // docs/specifications/network/startup-replay.md).
                    authorizedAlertDataSetPin = alertService.getAuthorizedAlertDataSet().addObserver(this::updateTradeRestrictions);

                    // Before the resume, which the daemon listener can start at once, and before any message: a setup
                    // which expired while the node was off, or a trade which lost the first step of its setup at the
                    // restart, ends first in its lane, so the resume finds it final (mu-sig-pending-setups.md rules 5
                    // and 7)
                    sweepExpiredSetups();
                    endStoredSetupsWhichLostTheirFirstStep();

                    // The listener runs at once with the current report, so a ready daemon resumes the stored trades
                    // now; otherwise they wait until musigd reports that it is ready for trades
                    daemonInfoPin = muSigDaemonInfoProvider.addChangeListener(this::onDaemonInfoChanged);
                    if (readyDaemonInstanceId.get() == null) {
                        log.info("The open trades resume once musigd reports that it is ready for trades");
                    }

                    tradeByIdPin = getTradeById().addObserver(new HashMapObserver<>() {
                        @Override
                        public void put(String key, MuSigTrade value) {
                            processPendingDisputeAndSettlementMessages(key);
                        }
                    });
                    muSigOpenTradeChannelPin = muSigOpenTradeChannelService.getChannels().addObserver(new CollectionObserver<>() {
                        @Override
                        public void onAdded(MuSigOpenTradeChannel element) {
                            processPendingDisputeAndSettlementMessages(element.getTradeId());
                        }

                        @Override
                        public void onRemoved(Object element) {
                        }

                        @Override
                        public void onCleared() {
                        }
                    });

                    // A queued message of a peer whose ban ended waits for nothing else that runs the queue again
                    // (queued-trade-messages.md rule 4b). Moderators ban users for reasons unrelated to trades, so
                    // only the trades of the peer whose ban ended resume. A clear of all bans resumes every trade with
                    // a queued message; the protocol reads the ban again for each message
                    bannedUserProfileDataSetPin = bannedUserService.getBannedUserProfileDataSet()
                            .addObserver(new CollectionObserver<>() {
                                @Override
                                public void onAdded(BannedUserProfileData element) {
                                }

                                @Override
                                public void onRemoved(Object element) {
                                    if (element instanceof BannedUserProfileData ban) {
                                        String userProfileId = ban.getUserProfile().getId();
                                        resumeTradesWithQueuedMessages(trade ->
                                                        trade.getPeer().getNetworkId().getId().equals(userProfileId),
                                                "a ban of the trade peer ended");
                                    }
                                }

                                @Override
                                public void onCleared() {
                                    resumeTradesWithQueuedMessages(trade -> true, "the bans of users ended");
                                }
                            });

                    // Replays the messages which the node processed earlier in this run, and registers this service in
                    // one step, so that no message is lost or arrives twice in between
                    // (docs/specifications/network/startup-replay.md).
                    networkService.subscribeToConfidentialMessages(this);

                    // The state observer of each protocol starts the deposit observation of a committed trade

                    numDaysAfterRedactingTradeDataScheduler = Scheduler.run(this::redactAccountDataOfFinishedTrades)
                            .host(this)
                            .periodically(accountDataRedactionInterval.toMillis());
                    setupExpirySweepScheduler = Scheduler.run(this::sweepSetups)
                            .host(this)
                            .runnableName("sweepExpiredSetups")
                            .periodically(setupExpirySweepInterval.toMillis());
                    // The observer is called at once with the stored value: that call runs the pass at the start
                    AtomicBoolean isFirstCall = new AtomicBoolean(true);
                    numDaysAfterRedactingTradeDataPin = settingsService.getNumDaysAfterRedactingTradeData().addObserver(numDays -> {
                        if (isFirstCall.getAndSet(false)) {
                            settledNumDaysAfterRedactingTradeData = numDays;
                            redactAccountDataOfFinishedTrades();
                        } else {
                            scheduleRedactionAfterSettingChange(numDays);
                        }
                    });
                    return true;
                });
    }

    public CompletableFuture<Boolean> shutdown() {
        log.info("shutdown");
        if (authorizedAlertDataSetPin != null) {
            authorizedAlertDataSetPin.unbind();
            authorizedAlertDataSetPin = null;
        }
        if (bannedUserProfileDataSetPin != null) {
            bannedUserProfileDataSetPin.unbind();
            bannedUserProfileDataSetPin = null;
        }
        if (numDaysAfterRedactingTradeDataPin != null) {
            numDaysAfterRedactingTradeDataPin.unbind();
            numDaysAfterRedactingTradeDataPin = null;
        }
        synchronized (settingChangeRedactionLock) {
            isSettingChangeRedactionStopped = true;
            cancelSettingChangeRedaction.ifPresent(Runnable::run);
            cancelSettingChangeRedaction = Optional.empty();
        }
        if (tradeByIdPin != null) {
            tradeByIdPin.unbind();
            tradeByIdPin = null;
        }
        if (muSigOpenTradeChannelPin != null) {
            muSigOpenTradeChannelPin.unbind();
            muSigOpenTradeChannelPin = null;
        }
        if (numDaysAfterRedactingTradeDataScheduler != null) {
            numDaysAfterRedactingTradeDataScheduler.stop();
            numDaysAfterRedactingTradeDataScheduler = null;
        }
        if (setupExpirySweepScheduler != null) {
            setupExpirySweepScheduler.stop();
            setupExpirySweepScheduler = null;
        }

        if (daemonInfoPin != null) {
            daemonInfoPin.unbind();
            daemonInfoPin = null;
        }
        depositObservationByTradeId.values().forEach(TradeChainStatusSubscription::stop);
        depositObservationByTradeId.clear();
        tradeStatePinByTradeId.values().forEach(Pin::unbind);
        tradeStatePinByTradeId.clear();

        networkService.removeConfidentialMessageListener(this);
        isShutDown = true;

        closeTradeTimeoutSchedulerByTradeId.values().forEach(Scheduler::stop);
        closeTradeTimeoutSchedulerByTradeId.clear();
        stepRetryByTradeId.values().forEach(retry -> retry.scheduler().stop());
        stepRetryByTradeId.clear();
        // A release which did not end is asked again at the next start, as its trade is stored as failed
        Optional.ofNullable(setupRelease).ifPresent(MuSigSetupRelease::shutdown);
        setupRelease = null;
        Optional.ofNullable(setupReleaseExecutor).ifPresent(e -> ExecutorFactory.shutdownAndAwaitTermination(e, 100));
        setupReleaseExecutor = null;

        tradeProtocolById.clear();
        pendingTradeMessages.clear();
        muSigMediationCustomPayoutService.clear();

        ExecutorFactory.shutdownAndAwaitTermination(executor, 100);
        executor = null;
        tradeTaskLanes = null;

        return musigGrpcClient.shutdown();
    }


    /* --------------------------------------------------------------------- */
    // ConfidentialMessageService.Listener
    /* --------------------------------------------------------------------- */

    @Override
    public void onMessage(EnvelopePayloadMessage envelopePayloadMessage) {
        if (envelopePayloadMessage instanceof MuSigTradeMessage muSigTradeMessage) {
            if (bannedUserService.isUserProfileBanned(muSigTradeMessage.getSender())
                    && !isMessageOfThePeerOfACommittedTrade(muSigTradeMessage)) {
                log.warn("Message ignored as sender is banned");
                return;
            }

            if (muSigTradeMessage instanceof SetupTradeMessage_A message) {
                try {
                    verifyTradingAllowed();
                } catch (TradeRestrictedException e) {
                    log.warn("Ignoring a take offer request as trading is currently not allowed: {}", e.getMessage());
                    return;
                }
                handleMuSigTakeOfferMessage(message);
            } else {
                // While trading is restricted, the protocol decides under its monitor whether the message runs, waits
                // in the event queue for the end of the restriction, or is dropped (trade-restrictions.md rule
                // 1a)
                handleMuSigTradeMessage(muSigTradeMessage);
            }
        } else if (envelopePayloadMessage instanceof MuSigMediationStateChangeMessage message) {
            handleDisputeMessage(message.getTradeId(), message);
        } else if (envelopePayloadMessage instanceof MuSigDisputeCasePaymentDetailsRequest message) {
            handleDisputeMessage(message.getTradeId(), message);
        } else if (envelopePayloadMessage instanceof MuSigArbitrationStateChangeMessage message) {
            handleDisputeMessage(message.getTradeId(), message);
        }
    }


    /* --------------------------------------------------------------------- */
    // Message event
    /* --------------------------------------------------------------------- */

    private void handleMuSigTakeOfferMessage(SetupTradeMessage_A message) {
        if (userProfileService.isChatUserIgnored(message.getSender().getId())) {
            // Checked before anything is created or persisted: a request from an ignored taker
            // must not leave a trade, a protocol entry or a contact-list entry behind. The
            // handler keeps its own check as defense in depth.
            log.warn("Dropping a take offer request from an ignored taker. tradeId={}",
                    StringUtils.sanitizeForLog(message.getTradeId()));
            return;
        }
        String tradeId = message.getTradeId();
        Optional<MuSigProtocol> protocol;
        TradeProtocolException rejection = null;
        // The check, the validation and the creation of the trade are one step, because the maker can process two
        // copies of a request at the same time. The check comes first: a rejection of a copy of a request which we
        // have handled would fail the trade at the taker, for example when the offer was closed when it was taken
        // (docs/specifications/trade/take-offer-request-validation.md).
        synchronized (tradeCreationLock) {
            // A request of a trade that exists is a resend or a replay at startup. It is dropped before the check of
            // newTradesAllowed and before the validation, so that the peer's open trade never receives an error
            // report.
            if (isExistingTrade(tradeId)) {
                log.warn("Dropping a copy of the MuSig take offer request of an existing trade. tradeId={}",
                        StringUtils.sanitizeForLog(tradeId));
                return;
            }
            // A trade whose take offer request could not be handled now would stay in INIT. Nothing is created,
            // and the taker gets no report: its take times out, and it can take again.
            if (!canRunTaskNow()) {
                log.warn("Dropping a MuSig take offer request as the trade executor is busy or not running. tradeId={}",
                        StringUtils.sanitizeForLog(tradeId));
                return;
            }
            try {
                // The request is validated before any trade is created or persisted; a rejected
                // request must not leave a failed trade, a protocol entry or a contact-list entry.
                ValidatedTakeOfferRequest validated = validateTakeOfferRequest(message);
                protocol = makerCreatesProtocol(message.getContract(),
                        validated.burningmanSnapshot(),
                        validated.offer(),
                        tradeId,
                        message.getSender(),
                        message.getReceiver());
            } catch (TradeProtocolException e) {
                // The trade of a rejected request has no protocol, as the check above found none under this lock,
                // and gets none. So nothing would pass its pending messages to a protocol (rule 7 of
                // docs/specifications/trade/pending-trade-messages.md). They are dropped under the lock, so a later
                // copy of the request is checked after the drop.
                pendingTradeMessages.removeMessagesOfTrade(tradeId).forEach(pendingMessage ->
                        log.info("We drop the pending message of type {} of trade {}, whose request we rejected.",
                                pendingMessage.getClass().getSimpleName(), StringUtils.sanitizeForLog(tradeId)));
                rejection = e;
                protocol = Optional.empty();
            }
        }
        if (rejection != null) {
            // The report goes over the network, so it is sent after the lock was released
            log.warn("Dropping an invalid MuSig take offer request. tradeId={}", StringUtils.sanitizeForLog(tradeId));
            reportTakeOfferRejection(networkService, identityService, message, rejection);
            return;
        }
        protocol.ifPresent(muSigProtocol -> handleMuSigTradeMessage(message, muSigProtocol));
    }

    private record ValidatedTakeOfferRequest(MuSigOffer offer, BurningmanSnapshot burningmanSnapshot) {
    }

    // Returns the offer and the burningman snapshot of the request, or throws a TradeProtocolException with the reason
    // for the rejection
    private ValidatedTakeOfferRequest validateTakeOfferRequest(SetupTradeMessage_A message) {
        try {
            if (!newTradesAllowed) {
                // The own offers are already off the network; a peer may still hold a copy.
                throw new TradeProtocolException(
                        "The maker has rejected the take offer request because the maker accepts no new trades.",
                        TradeProtocolFailure.OFFER_NOT_AVAILABLE);
            }
            MuSigTakeOfferRequestValidator.validateProtocolVersion(message);
            MuSigTakeOfferRequestValidator.validateIdentity(serviceProvider.getContractService(), message);
            MuSigTakeOfferRequestValidator.validateTakerProfileKnown(userProfileService, message);
            // The maker funds the DepositTx at GetNonceShares, from a wallet which may still count a spent coin
            // while it syncs. A sync can take long, so the taker gets an answer: its trade ends, and it can take the
            // offer again later, instead of waiting for an answer which never comes (step-failures.md rule 16). Only
            // after the sender proved that it is the taker of the signed contract, so that the answer does not tell
            // any peer that the maker's wallet syncs
            if (!walletSynced.get()) {
                log.warn("Rejecting a MuSig take offer request as the wallet has not completed its sync. tradeId={}",
                        StringUtils.sanitizeForLog(message.getTradeId()));
                throw new TradeProtocolException(
                        "The maker has rejected the take offer request because the maker cannot accept trades at the "
                                + "moment. Try again later.",
                        TradeProtocolFailure.OFFER_NOT_AVAILABLE);
            }
            MuSigTakeOfferRequestValidator.validateEconomics(
                    serviceProvider.getBondedRolesService().getMarketPriceService(),
                    settingsService,
                    muSigTraderMediationService,
                    muSigTraderArbitrationService,
                    message,
                    muSigDaemonInfoProvider.findDaemonInfo(),
                    clock.getAsLong());
            // After the economics, which check that the contract's deposits can start a trade
            MuSigTakeOfferRequestValidator.validateFeeRateRanges(message);
            // Before the offer is claimed, so that a retry with another snapshot can still take it.
            BurningmanSnapshot burningmanSnapshot = MuSigTakeOfferRequestValidator.validateBurningmanSnapshot(
                    serviceProvider.getMuSigBurningmanSnapshotService(), message.getContract());
            MuSigOffer claimedOffer = MuSigTakeOfferRequestValidator.validateOffer(
                    serviceProvider.getOfferService().getMuSigOfferService().getMyMuSigOffersService(), message);
            MuSigTakeOfferRequestValidator.validateTriggerNotMet(
                    serviceProvider.getBondedRolesService().getMarketPriceService(),
                    serviceProvider.getOfferService().getMuSigOfferService().getMyMuSigOffersService(),
                    claimedOffer);
            // Before any trade, key or daemon call, so that a maker which cannot fund the setup answers at once
            // instead of after UNFUNDED_SETUP_GRACE. After validateOffer, so that the maker computes its commitment from
            // its own offer; the claim does not consume the offer
            MuSigTakeOfferRequestValidator.validateMakerFunds(claimedOffer, message, burningmanSnapshot,
                    spendableSats.get());
            return new ValidatedTakeOfferRequest(claimedOffer, burningmanSnapshot);
        } catch (TradeProtocolException e) {
            throw e;
        } catch (RuntimeException e) {
            log.warn("Unexpected failure while validating a MuSig take offer request. tradeId={}",
                    StringUtils.sanitizeForLog(message.getTradeId()), e);
            throw new TradeProtocolException(
                    "The maker has rejected the take offer request because the offer is not available anymore.",
                    TradeProtocolFailure.OFFER_NOT_AVAILABLE,
                    e);
        }
    }

    static void reportTakeOfferRejection(NetworkService networkService,
                                         IdentityService identityService,
                                         SetupTradeMessage_A message,
                                         TradeProtocolException exception) {
        try {
            Optional<Identity> receivingIdentity = identityService.findAnyIdentityByNetworkId(message.getReceiver());
            if (receivingIdentity.isEmpty()) {
                log.warn("Cannot report a MuSig take offer rejection because the receiving identity is unavailable. tradeId={}",
                        StringUtils.sanitizeForLog(message.getTradeId()));
                return;
            }
            Identity identity = receivingIdentity.orElseThrow();
            String errorMessage = Optional.ofNullable(exception.getMessage())
                    .orElse(exception.getTradeProtocolFailure().name());
            MuSigReportErrorMessage error = new MuSigReportErrorMessage(
                    StringUtils.createUid(),
                    message.getTradeId(),
                    MuSigProtocol.VERSION,
                    identity.getNetworkId(),
                    message.getSender(),
                    StringUtils.truncate(errorMessage, MuSigReportErrorMessage.MAX_LENGTH_ERROR_MESSAGE),
                    "",
                    exception.getTradeProtocolFailure());
            networkService.confidentialSend(error, message.getSender(), identity.getNetworkIdWithKeyPair())
                    .exceptionally(throwable -> {
                        log.warn("Sending a MuSig take offer rejection failed. tradeId={}",
                                StringUtils.sanitizeForLog(message.getTradeId()), throwable);
                        return null;
                    });
        } catch (RuntimeException e) {
            log.warn("Creating or sending a MuSig take offer rejection failed. tradeId={}",
                    StringUtils.sanitizeForLog(message.getTradeId()), e);
        }
    }

    private void handleMuSigTradeMessage(MuSigTradeMessage message) {
        String tradeId = message.getTradeId();
        if (isMediationSettlementMessage(message)) {
            Optional<MuSigProtocol> protocol;
            synchronized (pendingMessagesLock) {
                protocol = findProtocol(tradeId);
                if (protocol.isEmpty()) {
                    keepSettlementMessageOfStoredTrade(message);
                    return;
                }
            }
            handleMuSigTradeMessage(message, protocol.orElseThrow());
            return;
        }
        // A message which became pending after the take offer request processed the pending messages would not reach
        // the protocol (rule 1 of docs/specifications/trade/pending-trade-messages.md)
        Optional<MuSigProtocol> protocol;
        synchronized (pendingMessagesLock) {
            protocol = findProtocol(tradeId);
            if (protocol.isEmpty()) {
                if (isClosedTrade(tradeId)) {
                    // A closed trade never gets a protocol again, so nothing would pass the message to one (rule 7 of
                    // docs/specifications/trade/pending-trade-messages.md). A late message of a trade is normal, for
                    // example one which the peer sent before it learned that the trade ended.
                    log.info("We drop the message of type {} of the closed trade {}.",
                            message.getClass().getSimpleName(), StringUtils.sanitizeForLog(tradeId));
                    return;
                }
                pendingTradeMessages.add(message);
            }
        }
        protocol.ifPresentOrElse(existingProtocol -> {
                    if (isMessageOfTradePeer(message, existingProtocol)) {
                        handleMuSigTradeMessage(message, existingProtocol);
                    }
                },
                () -> {
                    // Trade messages carry private data of the traders, so the log names only the message type.
                    log.info("Protocol with tradeId {} not found. We add the message of type {} to pendingMessages " +
                                    "for processing when the protocol of the trade handles its next message.",
                            StringUtils.sanitizeForLog(tradeId), message.getClass().getSimpleName());
                });
    }

    // The state machine turns an exception of a message handler into a failure of the trade (Fsm.handle), and the
    // handlers throw for a message which is not from the trade peer. So such a message must not reach the protocol:
    // anybody who knows a trade ID could end the trade otherwise. The check runs when a message is processed, also for
    // a message which was queued before the protocol existed. The take offer request creates the trade and keeps its
    // own checks.
    // A settlement message follows a mediation result, so its trade is in the store long before; it waits only for the
    // protocol, which the start creates after the store is read. A message of a trade the store does not hold as open
    // (closed, or a made-up id), or of another sender than the stored trade's peer, is dropped: otherwise any peer could
    // push the real peer's PSBT out of the bounded buffer with messages of made-up trade ids. Under pendingMessagesLock
    private void keepSettlementMessageOfStoredTrade(MuSigTradeMessage message) {
        String tradeId = message.getTradeId();
        Optional<MuSigTrade> storedTrade = persistableStore.findOpenTrade(tradeId);
        if (storedTrade.isEmpty()) {
            // As any trade message of a closed trade (rule 7 of pending-trade-messages.md)
            log.info("We drop the message of type {} of trade {}, which is not an open trade of this node.",
                    message.getClass().getSimpleName(), StringUtils.sanitizeForLog(tradeId));
            return;
        }
        if (!TradeMessageHandler.isMessageOfTradePeer(message, storedTrade.get())) {
            log.warn("We drop a trade message of type {} which the trade peer did not send.",
                    message.getClass().getSimpleName());
            return;
        }
        muSigMediationCustomPayoutService.addPendingMessage(message);
    }

    // The protocol holds a message of a banned trade peer of a committed trade until the ban ends (rule 4b of
    // docs/specifications/trade/queued-trade-messages.md). Any other message of a banned sender is dropped here, so a
    // banned user cannot fill the pending messages or reach a setup. The protocol checks the ban and the commit point
    // again when it would apply the message
    private boolean isMessageOfThePeerOfACommittedTrade(MuSigTradeMessage message) {
        return findProtocol(message.getTradeId())
                .map(MuSigProtocol::getTrade)
                .filter(MuSigTrade::isCommitted)
                .filter(trade -> TradeMessageHandler.isMessageOfTradePeer(message, trade))
                .isPresent();
    }

    private static boolean isMessageOfTradePeer(MuSigTradeMessage message, MuSigProtocol protocol) {
        boolean isMessageOfTradePeer = TradeMessageHandler.isMessageOfTradePeer(message, protocol.getTrade());
        if (!isMessageOfTradePeer) {
            log.warn("We drop a trade message of type {} which the trade peer did not send.",
                    message.getClass().getSimpleName());
        }
        return isMessageOfTradePeer;
    }

    /**
     * Compares every open trade with the daemon's trade status, runs its kept step once, fires the automatic step of
     * a restored state (ADR-0009 R3) and opens the chain observation of a committed trade again. It runs at startup,
     * when musigd becomes ready or restarted with a new instance ID, when the wallet opens, because a step
     * which needs the open wallet waits for it, and when a trade restriction is lifted. Without a ready daemon it
     * does nothing. While trading is restricted it only opens the chain observation, which reads chain facts.
     * <p>
     * A stored trade keeps its queued trade messages, and the stored state can already have a transition for one of
     * them, for example after a later version added the transition. Such a message would otherwise wait for a change
     * of the state which only the message itself causes. The queued messages come from the trade peer, so the trade
     * restrictions of the stored alerts apply as for a new message (docs/specifications/trade/queued-trade-messages.md).
     */
    public void resumeTrades(String reason) {
        if (executor == null) {
            return;
        }
        if (!isDaemonReady()) {
            log.info("We resume the open trades ({}) once musigd reports that it is ready for trades", reason);
            return;
        }
        // The release signs nothing and selects no coin, so neither the sync of the wallet nor a trade restriction
        // holds it back
        Optional.ofNullable(setupRelease).ifPresent(MuSigSetupRelease::resume);
        // The peer can publish the DepositTx of a committed trade also while trading is restricted
        tradeProtocolById.values().stream()
                .map(MuSigProtocol::getTrade)
                .filter(trade -> !trade.getTradeState().isFinalState() && trade.isCommitted())
                .forEach(this::startDepositObservation);
        // A closed trade which the user has not moved to the history yet reads its closure again, which the daemon can
        // replace from the chain (ADR-0004 D6). A read of a chain fact, so the trade restrictions do not hold it back
        tradeProtocolById.values().stream()
                .filter(protocol -> MuSigDaemonClosure.mayChangeClosure(protocol.getTrade().getTradeState()))
                .forEach(protocol -> submitTradeTaskOrResubmit(protocol.getTrade().getId(),
                        () -> readClosureOfClosedTrade(protocol)));
        try {
            verifyTradingAllowed();
        } catch (TradeRestrictedException e) {
            log.warn("We do not resume the open trades ({}) as trading is currently not allowed: {}. They resume when "
                    + "the restriction is lifted.", reason, e.getMessage());
            return;
        }
        // A setup step funds or signs from the wallet and could use a coin which a block that the wallet has not
        // scanned yet spent, so a setup resumes at the end of the sync. The steps of a committed trade select no
        // wallet coin (step-failures.md rule 16)
        boolean synced = walletSynced.get();
        if (synced) {
            log.info("We resume the open trades ({})", reason);
        } else {
            log.info("We resume the committed trades ({}); the setups resume once the wallet has completed its sync",
                    reason);
        }
        StartupReplay.forEach(tradeProtocolById.values().stream()
                        .filter(protocol -> !protocol.getTrade().getTradeState().isFinalState())
                        .filter(protocol -> synced || protocol.getTrade().isCommitted()),
                protocol -> submitTradeTaskOrResubmit(protocol.getTrade().getId(), () -> resumeTrade(protocol)));
    }

    // The end of a ban resumes, as at the end of a restriction, the open trades of the peer whose queue holds a
    // message, which the ban held (queued-trade-messages.md rule 4b). The queue is read in the task of the trade under
    // its monitor: a message which the gate held while it still read the ban is in the queue before this task runs,
    // and a later run of the gate reads the ban as ended. While musigd is not ready or trading is restricted, nothing
    // runs here: musigd's report of its readiness and the end of the restriction resume every trade
    private void resumeTradesWithQueuedMessages(Predicate<MuSigTrade> isTradeOfThePeer, String reason) {
        if (executor == null || !isDaemonReady() || isTradeRestricted()) {
            return;
        }
        // A setup resumes at the end of the sync of the wallet, as in resumeTrades
        boolean synced = walletSynced.get();
        tradeProtocolById.values().stream()
                .filter(protocol -> !protocol.getTrade().getTradeState().isFinalState())
                .filter(protocol -> synced || protocol.getTrade().isCommitted())
                .filter(protocol -> isTradeOfThePeer.test(protocol.getTrade()))
                .forEach(protocol -> submitTradeTaskOrResubmit(protocol.getTrade().getId(), () -> {
                    boolean hasQueuedMessage;
                    synchronized (protocol) {
                        hasQueuedMessage = !protocol.getTrade().getEventQueue().isEmpty();
                    }
                    if (hasQueuedMessage) {
                        log.info("We resume trade {} ({})", protocol.getTrade().getId(), reason);
                        resumeTrade(protocol);
                    }
                }));
    }

    /**
     * The application passes the spendable balance of the wallet (BalanceBreakdown.spendable, which excludes the coins
     * which musigd reserved), so that the maker can refuse a take which its wallet cannot fund.
     */
    public void onSpendableBalanceChanged(Optional<Long> spendableSats) {
        this.spendableSats.set(spendableSats);
    }

    /**
     * The least Redirect reserve of a take of now: the reserve at its minimum rate for the receiver bound of the newest
     * usable burningman snapshot, the one which a take fixes. The taker does not know the prepared tx fee rate before
     * the fee rate agreement, so the take offer review counts this lower bound (take-offer.md). Without a
     * usable snapshot the take fails anyway; the bound is then 1.
     */
    public long getMinimumRedirectReserveOfANewTake() {
        return minimumRedirectReserveOfANewTake(
                serviceProvider.getMuSigBurningmanSnapshotService().findNewestUsableSnapshot());
    }

    @VisibleForTesting
    static long minimumRedirectReserveOfANewTake(Optional<BurningmanSnapshot> newestUsableSnapshot) {
        int receiverBound = newestUsableSnapshot
                .map(snapshot -> DelayedPayoutTxReceiverService.redirectReceiverBound(snapshot.getReceivers()))
                .orElse(1);
        return MuSigRedirectReserve.minimumAmount(receiverBound);
    }

    /**
     * The application passes WalletService.getWalletSynced (wallet-state.md rule 9). The report that the open wallet
     * completed its sync resumes the open trades (step-failures.md rule 16). In the desktop application it runs on the
     * thread which applied the report, under the lock of the wallet service, also on a gRPC callback thread. So it
     * must not block: it sets the flag, and the resume submits its steps to the trade executor and opens the chain
     * observation streams without waiting for them.
     */
    public void onWalletSyncedChanged(boolean synced, boolean walletOpen) {
        boolean wasSynced = walletSynced.getAndSet(synced);
        if (!wasSynced && synced && walletOpen) {
            resumeTrades("wallet synced");
        }
    }

    /**
     * musigd forgets its open wallet at a restart. For a new ready daemon instance the trade service counts the
     * wallet as not synced, runs the handler and then resumes the committed trades. The handler makes the wallet ask
     * the new daemon and reset its own report, so that the next synced report reaches {@link #onWalletSyncedChanged}
     * as a change and resumes the setups (step-failures.md rule 16). The hold does not depend on when the handler
     * resets. The handler resets the report before anything which can throw: a handler which fails before the reset
     * leaves the report at synced, and the setups wait until the report changes for another reason. Set once; the
     * application sets it before the service starts, so that the first resume holds the setups too.
     */
    public void setNewDaemonInstanceHandler(Runnable handler) {
        checkNotNull(handler, "handler must not be null");
        checkState(newDaemonInstanceHandler == null, "The handler of a new musigd instance is set already");
        newDaemonInstanceHandler = handler;
    }

    // Runs on the thread of the GetInfo poll, and once at registration
    private void onDaemonInfoChanged() {
        onDaemonInfoChanged(muSigDaemonInfoProvider.findDaemonInfo());
    }

    @VisibleForTesting
    void onDaemonInfoChanged(Optional<MuSigDaemonInfo> daemonInfo) {
        Optional<String> readyInstanceId = daemonInfo
                .filter(MuSigDaemonInfo::isReadyForTrades)
                .map(MuSigDaemonInfo::getInstanceId);
        Optional<String> previous = Optional.ofNullable(readyDaemonInstanceId.getAndSet(readyInstanceId.orElse(null)));
        if (isNewReadyDaemon(previous, readyInstanceId)) {
            // The daemon was unknown or not ready before, or restarted: in each case the wallet report may come from
            // another daemon process
            markWalletReportUnknown();
            resumeTrades(previous.isEmpty() ? "musigd is ready for trades" : "musigd restarted");
        }
    }

    private void markWalletReportUnknown() {
        Runnable handler = newDaemonInstanceHandler;
        if (handler == null) {
            return;
        }
        walletSynced.set(false);
        try {
            handler.run();
        } catch (RuntimeException e) {
            // Still closed: a wallet report which the handler did not reset reaches this service only once it changes
            log.error("The handler of a new musigd instance failed. The setups resume once the wallet report changes "
                    + "to synced", e);
        }
    }

    // A restarted daemon reloaded its trades from its store and may have lost the watch of one (ADR-0009 D5)
    @VisibleForTesting
    static boolean isNewReadyDaemon(Optional<String> previousInstanceId, Optional<String> readyInstanceId) {
        return readyInstanceId.isPresent() && !readyInstanceId.equals(previousInstanceId);
    }

    // GetInfo readiness: musigd is known and reports a trade wallet on a network where it allows trades
    private boolean isDaemonReady() {
        return muSigDaemonInfoProvider.findDaemonInfo().filter(MuSigDaemonInfo::isReadyForTrades).isPresent();
    }

    private void handleMuSigTradeMessage(MuSigTradeMessage message, MuSigProtocol protocol) {
        submitTradeTaskOrResubmit(message.getTradeId(), () -> {
            boolean hadPeersAccountPayload = protocol.getTrade().getPeer().getAccountPayload().isPresent();
            if (isMediationSettlementMessage(message) && !isMessageOfTradePeer(message, protocol)) {
                // Before the wait for a step in flight, so that the message of another sender does not hold a worker
                // for up to the deadline of the step's daemon call. The peer of the trade is fixed with the trade
                muSigMediationCustomPayoutService.removePendingMessage(message);
            } else if (isMediationSettlementMessage(message)) {
                synchronized (protocol) {
                    protocol.awaitNoStepInFlight();
                    processPendingDisputeAndSettlementMessages(protocol);
                    handleMediationSettlementMessage(protocol, message);
                }
            } else {
                protocol.handle(message);
            }
            processPendingTradeMessages(protocol);
            sendMakersAccountPayloadAfterLateStore(protocol, hadPeersAccountPayload);
        });
    }

    // Runs in the task which handled a message of the trade, after that message, so the protocol does not run on the
    // network thread. All trades share the executor of these tasks. The pending messages of the trade became pending
    // before the protocol existed (see pendingMessagesLock), so a maker processes them right after the take offer
    // request. A call before the registration of the protocol could miss a message which becomes pending later (rule 1
    // of docs/specifications/trade/pending-trade-messages.md). We take them out of the pending messages in one step. So
    // two tasks which process messages of the trade never pass the same pending message to the protocol. Mediation
    // settlement messages wait in their own pending messages.
    private void processPendingTradeMessages(MuSigProtocol protocol) {
        String tradeId = protocol.getTrade().getId();
        pendingTradeMessages.removeMessagesOfTrade(tradeId).forEach(pendingMessage -> {
            log.info("We remove the message of type {} with tradeId {} from pendingMessages.",
                    pendingMessage.getClass().getSimpleName(), StringUtils.sanitizeForLog(tradeId));
            if (isMessageOfTradePeer(pendingMessage, protocol)) {
                protocol.handle(pendingMessage);
            }
        });
    }

    /* --------------------------------------------------------------------- */
    // User events
    /* --------------------------------------------------------------------- */

    public void takeOffer(MuSigTrade trade) {
        handleMuSigTradeEvent(trade, new MuSigTakeOfferEvent());
    }

    /**
     * Trades without dispute agents and test network addresses are allowed only in dev mode with a daemon on a test
     * network (ADR-0008 D5).
     */
    public boolean devShortcutsAllowed() {
        return MuSigActivation.devShortcutsAllowed(muSigDaemonInfoProvider.findDaemonInfo());
    }

    /**
     * @throws MuSigPeerAccountDataMissingException without the seller's account data, as the buyer cannot know whom to pay
     * @throws MuSigPeerAccountDataBannedException  while a BANNED_ACCOUNT_DATA alert matches the seller's account data,
     *                                              as the buyer must not pay to it
     * @throws MuSigDepositTxNotConfirmedException  while the chain watch of this run does not show the DepositTx
     *                                              confirmed, for example after a reorg or before the first snapshot
     * @throws MuSigWarningPathException            while the daemon reports the trade on the Warning path
     */
    public void paymentInitiated(MuSigTrade trade) {
        checkPeersAccountData(trade);
        checkPeersAccountDataNotBanned(trade);
        checkNotOnTheWarningPath(trade);
        Optional<MuSigDepositTxNotConfirmedException.Reason> blocker = trade.findDepositPaymentBlocker();
        if (blocker.isPresent()) {
            throw new MuSigDepositTxNotConfirmedException(blocker.get(), "The chain watch does not show the DepositTx "
                    + "of trade " + trade.getId() + " confirmed (" + blocker.get() + "). The payment waits.");
        }
        handleMuSigTradeEvent(trade, new PaymentInitiatedEvent());
    }

    /**
     * The seller's receipt confirmation, which releases the seller's key share (message F) and cannot be taken back.
     * The stage of the release is computed again at the call (seller-release-cutoff.md): a late stage or UNKNOWN runs
     * only with the acknowledgement of exactly that stage, so a stage which got worse while the user read the dialog
     * asks again. This is the gate of the user's click only: a kept step of an accepted confirmation runs again without
     * it, as a later release is not worse than none.
     *
     * @param acknowledgedStage The late stage which the user acknowledged (PAST_CUTOFF, WARNING_DUE or UNKNOWN). Any
     *                          other value, such as MuSigSellerReleaseTiming.NO_LATE_ACKNOWLEDGEMENT, acknowledges no
     *                          late stage, so the call then runs only while the current stage needs no acknowledgement
     * @throws MuSigPeerAccountDataMissingException without the buyer's account data, as the seller cannot check who paid
     * @throws MuSigWarningPathException            while the daemon reports the trade on the Warning path
     * @throws TradeRestrictedException             while trading is halted or a newer version is required, before the
     *                                              stage, so that a restricted seller acknowledges nothing for nothing,
     *                                              and before a signature which musigd may hold, as the app neither
     *                                              checks nor records that signature while trading is restricted
     * @throws MuSigCustomPayoutSignaturePendingException while musigd may hold the seller's custom payout signature,
     *                                                    which makes it refuse the Swap Tx signature
     * @throws MuSigDepositTxNotConfirmedException  while a current snapshot shows the DepositTx in no block or with a
     *                                              conflicted input, whatever was acknowledged
     * @throws MuSigLateReleaseException            in a late stage or without current chain data, unless exactly that
     *                                              stage was acknowledged
     */
    public void paymentReceiptConfirmed(MuSigTrade trade, MuSigSellerReleaseTiming.Stage acknowledgedStage) {
        checkPeersAccountData(trade);
        checkNotOnTheWarningPath(trade);
        verifyTradingAllowed();
        if (MuSigCustomPayoutEligibility.mayHoldSignature(trade)) {
            recordUnrecordedCustomPayoutSignature(trade);
            throw new MuSigCustomPayoutSignaturePendingException("musigd may hold the custom payout signature of "
                    + "trade " + trade.getId() + ", so it would refuse the Swap Tx. The receipt confirmation waits.");
        }
        MuSigSellerReleaseTiming.Assessment timing = assessSellerRelease(trade);
        MuSigSellerReleaseTiming.Stage stage = timing.stage();
        if (stage.refusesRelease()) {
            MuSigDepositTxNotConfirmedException.Reason reason = stage == MuSigSellerReleaseTiming.Stage.CONFLICTED
                    ? MuSigDepositTxNotConfirmedException.Reason.CONFLICTED
                    : MuSigDepositTxNotConfirmedException.Reason.REORGED_BACK;
            throw new MuSigDepositTxNotConfirmedException(reason, "The chain watch does not show the DepositTx of "
                    + "trade " + trade.getId() + " confirmed (" + reason + "). The receipt confirmation waits.");
        }
        if (!MuSigSellerReleaseTiming.isAcknowledged(stage, acknowledgedStage)) {
            String acknowledged = acknowledgedStage.needsAcknowledgement()
                    ? "the acknowledged stage was " + acknowledgedStage
                    : "no late stage was acknowledged";
            throw new MuSigLateReleaseException(timing, "The receipt confirmation of trade " + trade.getId()
                    + " is in stage " + stage + ", " + acknowledged + ". It waits for the acknowledgement of the "
                    + "current stage.");
        }
        handleMuSigTradeEvent(trade, new PaymentReceiptConfirmedEvent());
    }

    // The replay of a daemon signature which the trade did not store runs in continueTrade (fireAutomaticStep), under
    // the trade restrictions
    private void recordUnrecordedCustomPayoutSignature(MuSigTrade trade) {
        if (!MuSigCustomPayoutEligibility.hasUnrecordedSignature(trade)) {
            return;
        }
        submitTradeTask(trade.getId(), () -> findProtocol(trade.getId())
                .ifPresent(protocol -> protocol.continueTrade(this::isTradeRestricted)));
    }

    // A payment sent or confirmed while a Warning Tx is posted could not be settled by the trade, which ends on the
    // chain (step-failures.md rule 13b). The daemon status decides, not the state of the trade
    private static void checkNotOnTheWarningPath(MuSigTrade trade) {
        if (trade.isOnTheWarningPath()) {
            throw new MuSigWarningPathException("musigd reports trade " + trade.getId() + " on the Warning path. "
                    + "The payment step is refused.");
        }
    }

    // Both payment steps are irreversible, so they fail closed in the domain and not only in the desktop steps
    // (deposit-confirmation.md rule 9)
    private static void checkPeersAccountData(MuSigTrade trade) {
        if (trade.getPeer().getAccountPayload().isEmpty()) {
            throw new MuSigPeerAccountDataMissingException("The peer's account data of trade " + trade.getId()
                    + " is missing. The payment step is refused.");
        }
    }

    // The alerts are read at call time, so a ban which arrives while the step is shown refuses the
    // payment. Only the buyer's payment is gated: a seller whose payment arrived can still confirm the receipt
    private void checkPeersAccountDataNotBanned(MuSigTrade trade) {
        String peersAccountData = trade.getPeer().getAccountPayload().orElseThrow().getAccountDataDisplayString();
        if (AuthorizedAlertDataUtils.isAccountDataBanned(alertService.getAuthorizedAlertDataSet().stream(),
                peersAccountData)) {
            throw new MuSigPeerAccountDataBannedException("The security manager banned the peer's account data of "
                    + "trade " + trade.getId() + ". The payment step is refused.");
        }
    }

    /**
     * Moves the trade to the closed trades of the trade history. A closed trade has no protocol, so it can never apply a
     * queued event, and a queued trade message can carry private data of the peer, so the queue is cleared (rule 8 of
     * docs/specifications/trade/queued-trade-messages.md). The closed trade is added before the open trade is removed;
     * see MuSigTradeStore.addClosedTrade.
     * <p>
     * Only a trade in a final state is closed (rule 1 of docs/specifications/trade/mu-sig/closed-trades.md). Its
     * protocol takes no event anymore (Fsm.handle), so no event is queued after the clear, and nothing of a running
     * trade (deposit observation, close timeout) is dropped. A trade which is not open, as it was closed already, is
     * left as it is, so that a repeated close adds no second closed trade. The store moves the trade in one step
     * (MuSigTradeStore.moveToClosedTrades), as a second close can find the trade open while the first one moves it;
     * a trade without a protocol has no monitor which orders the two.
     *
     * @return whether this call closed the trade
     * @throws IllegalArgumentException if the trade is not in a final state
     */
    public boolean closeTrade(MuSigTrade trade, UserProfile myUserProfile, UserProfile peerUserProfile) {
        if (persistableStore.findOpenTrade(trade.getId()).isEmpty()) {
            log.info("Trade {} is not open, so it is not closed again", trade.getShortId());
            return false;
        }
        MuSigTradeState state = trade.getTradeState();
        checkArgument(state != null && state.isFinalState(),
                "Only a trade in a final state can be closed. tradeId=%s, state=%s", trade.getId(), state);
        // A read of the closure writes a replaced closure under the monitor of the protocol (readClosureOfClosedTrade),
        // so the closed trade is built and the trade retired under the same monitor. No step of a final state runs a
        // daemon call under it, so the wait is short.
        Optional<MuSigProtocol> protocol = findProtocol(trade.getId());
        boolean closed;
        if (protocol.isPresent()) {
            synchronized (protocol.get()) {
                protocol.get().clearEventQueue();
                closed = moveToClosedTrades(trade, myUserProfile, peerUserProfile);
            }
        } else {
            closed = moveToClosedTrades(trade, myUserProfile, peerUserProfile);
        }
        if (!closed) {
            log.info("Trade {} was closed meanwhile, so it is not closed again", trade.getShortId());
            return false;
        }
        persistWithoutRateLimit();
        return true;
    }

    private boolean moveToClosedTrades(MuSigTrade trade, UserProfile myUserProfile, UserProfile peerUserProfile) {
        if (!persistableStore.moveToClosedTrades(MuSigClosedTrade.of(trade, myUserProfile, peerUserProfile))) {
            return false;
        }
        retireTrade(trade);
        return true;
    }

    public ReadOnlyObservableSet<MuSigClosedTrade> getClosedTrades() {
        return persistableStore.getClosedTrades();
    }

    /**
     * The number of completed MuSig trades with the peer of this profile ID, open and closed (closed-trades.md,
     * "Completed trades with a peer"). The collections are copied, as trade tasks change them while a UI thread counts.
     */
    public int getNumCompletedTradesWithPeer(String peerUserProfileId) {
        return MuSigCompletedTradeCount.count(List.copyOf(getTrades()), List.copyOf(getClosedTrades()),
                peerUserProfileId);
    }

    // A store written between the two steps of closeTrade contains the trade also as an open trade
    @Override
    public MuSigTradeStore prunePersisted(MuSigTradeStore persisted) {
        MuSigTradeStore pruned = persisted.withoutOpenCopiesOfClosedTrades();
        // The open copy holds the key and signature material which the close removed
        persistAfterLoad = persisted.hasClosedTradesReducedAtLoad() || pruned != persisted;
        return pruned;
    }

    // A store of an earlier build holds full closed trades, which the load reduced, and a store written between the two
    // steps of closeTrade holds an open copy of a closed trade, which the load removed. The file is written at once, so
    // that it does not keep their key and signature material until the next change (closed-trades.md rule 13).
    // TODO Open for the persistence owners (closed-trades.md rule 13c): a load of a store which holds the history only
    //  deletes no backup, so backups with key material stay when a shutdown cut off the deletion after the last close
    @Override
    public void onPersistedApplied(MuSigTradeStore persisted) {
        if (persistAfterLoad) {
            persistAfterLoad = false;
            log.info("We write the MuSig trade store without the key and signature material of closed trades");
            persistWithoutRateLimit();
        }
    }

    // With this write the store loses the key and signature material of closed trades (closed-trades.md rule 13). It is
    // a write of its own, so that the service knows the written copy: if that copy holds the history only, the backups
    // with key material are deleted after it. It is ordered with the writes of the client and the write at shutdown,
    // so no older copy of the client is written after it. A failed write is handed to persist(), which keeps the state
    // as unsaved (store-write-results.md, "Trade stores"). It does not wait, as the close runs on the UI thread.
    private void persistWithoutRateLimit() {
        persistOrdered()
                .whenComplete((written, throwable) -> {
                    if (throwable != null) {
                        // The backups stay: while the file is not written, they are its recovery copies
                        persist();
                    } else if (written.holdsHistoryOnly()) {
                        deleteBackupsWithKeyMaterial();
                    } else {
                        persist();
                    }
                });
    }

    // Each write first copies the previous file into the backups, which are kept for a year and longer, so they still
    // hold the key and signature material which the close or the load removed (closed-trades.md rule 13c). The written
    // store holds no open trade and no dispute evidence, so the backups protect only the history. A write then seeds a
    // backup of the written store. The persistence runs the deletion after every write submitted before it.
    private void deleteBackupsWithKeyMaterial() {
        log.info("We delete the backups of the MuSig trade store, as they hold key material of closed trades");
        persistence.deleteBackups()
                .thenCompose(nil -> {
                    List<Path> remaining = persistence.getBackups().stream().map(BackupFileInfo::getPath).toList();
                    if (!remaining.isEmpty()) {
                        log.error("Backups of the MuSig trade store with key material of closed trades could not be "
                                + "deleted, remove them manually: {}", remaining);
                    }
                    return persistOrdered();
                })
                .whenComplete((nil, throwable) -> {
                    if (throwable != null) {
                        // Persistence logs a failed write itself, but not a failed deletion. The message of the cause
                        // can contain values of the store, so the log contains only its type and stack trace.
                        log.error("Deleting the backups of the MuSig trade store with key material of closed trades "
                                        + "or the write after it failed. Check the backups and remove them manually. "
                                        + "Cause: {}", ExceptionUtil.getSafeStackTraceAsString(throwable));
                    }
                    persist();
                });
    }

    public void requestMediation(MuSigTrade trade) {
        submitTradeTask(trade.getId(), () -> findProtocol(trade.getId()).ifPresent(protocol -> {
            synchronized (protocol) {
                protocol.awaitNoStepInFlight();
                processPendingDisputeAndSettlementMessages(protocol);
                muSigTradeDisputeService.requestMediation(protocol.getTrade());
            }
        }));
    }

    public void acceptMediationResult(MuSigTrade trade) {
        verifyTradingAllowed();
        submitTradeTask(trade.getId(), () -> {
            Optional<MuSigProtocol> optionalProtocol = findProtocol(trade.getId());
            if (optionalProtocol.isEmpty()) {
                log.info("Protocol with tradeId {} not found. This is expected if the trade has been closed already",
                        trade.getId());
                return;
            }
            MuSigProtocol protocol = optionalProtocol.orElseThrow();
            synchronized (protocol) {
                protocol.awaitNoStepInFlight();
                processPendingDisputeAndSettlementMessages(protocol);
                MuSigTrade protocolTrade = protocol.getTrade();
                if (!muSigMediationCustomPayoutService.canSignCustomPayout(protocolTrade)) {
                    log.info("Ignoring MediationResultAcceptedEvent for trade {} in state {} because " +
                                    "custom-payout signing is not available.",
                            protocolTrade.getId(), protocolTrade.getTradeState());
                    return;
                }
                // A second click while the step runs or is kept would sign nothing new (the daemon replays)
                if (protocol.isMediationResultAcceptancePending()) {
                    log.info("Ignoring MediationResultAcceptedEvent for trade {} because an acceptance is pending.",
                            protocolTrade.getId());
                    return;
                }
                protocolTrade.setCustomPayoutAcceptance(MuSigCustomPayoutAcceptance.SIGNING);
                // A daemon step, deferred to the end of the task; its commit fires the finalization when the peer's
                // PSBT is stored already
                protocol.handle(new MediationResultAcceptedEvent());
            }
        });
    }

    /**
     * @return completes with whether the trader's rejection of the result is stored: false when the rejection handler
     * refused it under the monitor (for example as the trade recorded its signature in the meantime, or musigd may
     * hold one), or when the trade was closed already
     * @throws MuSigCustomPayoutSignaturePendingException while musigd may hold the trader's signature of this result's
     *                                                    custom payout, which the trade has not recorded yet
     * @throws TradeRestrictedException                   instead, in that case, while trading is restricted: the app
     *                                                    then neither checks nor records the signature, so only the
     *                                                    end of the restriction ends the wait. A rejection which does
     *                                                    not wait is not refused
     */
    public CompletableFuture<Boolean> rejectMediationResult(MuSigTrade trade) {
        return rejectMediationResult(trade, false);
    }

    /**
     * Arbitration is requested only together with a stored rejection.
     *
     * @return as {@link #rejectMediationResult}; completes exceptionally with a
     * {@link MuSigArbitrationRequestFailedException} when the rejection is stored but the arbitration request failed
     * @throws MuSigCustomPayoutSignaturePendingException as {@link #rejectMediationResult}
     */
    public CompletableFuture<Boolean> rejectMediationResultAndRequestArbitration(MuSigTrade trade) {
        return rejectMediationResult(trade, true);
    }

    // A rejection ends the replay of a daemon signature for good, while musigd closes a trade whose trader signed only
    // with that payout or on the Warning path. So the rejection waits, and the replay records the signature, after
    // which the trade waits for the peer's signature (custom payout settlement spec, "Rejection"). The handler checks
    // it again under the monitor, and the returned outcome tells the caller when that check refused it
    private CompletableFuture<Boolean> rejectMediationResult(MuSigTrade trade, boolean requestArbitration) {
        if (MuSigCustomPayoutEligibility.mayHoldUnrecordedSignatureOfTheResult(trade)) {
            verifyTradingAllowed();
            recordUnrecordedCustomPayoutSignature(trade);
            throw new MuSigCustomPayoutSignaturePendingException("musigd may hold the custom payout signature of "
                    + "trade " + trade.getId() + ". The rejection waits until it is recorded.");
        }
        CompletableFuture<Boolean> isRejected = new CompletableFuture<>();
        submitTradeTask(trade.getId(), () -> {
            try {
                isRejected.complete(handleRejection(trade, requestArbitration));
            } catch (RuntimeException e) {
                isRejected.completeExceptionally(e);
                throw e;
            }
        });
        return isRejected;
    }

    private boolean handleRejection(MuSigTrade trade, boolean requestArbitration) {
        Optional<MuSigProtocol> protocol = findProtocol(trade.getId());
        if (protocol.isEmpty()) {
            log.info("Protocol with tradeId {} not found. This is expected if the trade has been closed already",
                    trade.getId());
            return false;
        }
        MuSigProtocol muSigProtocol = protocol.orElseThrow();
        synchronized (muSigProtocol) {
            muSigProtocol.awaitNoStepInFlight();
            processPendingDisputeAndSettlementMessages(muSigProtocol);
            muSigProtocol.handle(new MediationResultRejectedEvent());
            boolean isRejected = muSigProtocol.getTrade().getMyself().isMediationResultRejected();
            // The rejection ends a kept acceptance (and the record of a refused one)
            if (isRejected) {
                muSigProtocol.getTrade().setCustomPayoutAcceptance(MuSigCustomPayoutAcceptance.NONE);
            }
            // Keep rejection and the arbitration request in the same task and critical section.
            if (requestArbitration && isRejected) {
                try {
                    muSigTradeDisputeService.requestArbitration(muSigProtocol.getTrade());
                } catch (RuntimeException e) {
                    log.error("The mediation result of trade {} is rejected, but its arbitration request failed",
                            trade.getId(), e);
                    throw new MuSigArbitrationRequestFailedException("The arbitration request of trade "
                            + trade.getId() + " failed after the rejection was stored", e);
                }
            }
            return isRejected;
        }
    }

    /**
     * The trader posts its own Warning Tx, as its peer stopped answering (warning-path.md rules 20 to 25). musigd
     * decides; the trade follows the daemon into its own Warning state, and the screen reads the outcome of the request
     * from MuSigTrade.ownWarningTxOutcomeObservable. Only from the states and the chain tip of
     * MuSigOwnWarningTxEligibility, which the step checks again under the monitor, after the pending dispute and
     * settlement messages of the trade.
     *
     * @throws TradeRestrictedException while trading is halted or a newer version is required: the request is refused
     *                                  and nothing is held back (warning-path.md rule 21, trade-restrictions.md rule
     *                                  1b)
     */
    public void publishOwnWarningTx(MuSigTrade trade) {
        verifyTradingAllowed();
        submitTradeTask(trade.getId(), () -> findProtocol(trade.getId()).ifPresent(protocol -> {
            synchronized (protocol) {
                protocol.awaitNoStepInFlight();
                processPendingDisputeAndSettlementMessages(protocol);
                MuSigTrade protocolTrade = protocol.getTrade();
                // A second click while the step runs, or after it, posts nothing new
                if (protocol.isOwnWarningTxPending()
                        || protocolTrade.getTradeState() == MuSigTradeState.OWN_WARNING_TX_POSTED) {
                    log.info("The own Warning Tx of trade {} is requested or posted already.", protocolTrade.getId());
                    return;
                }
                MuSigOwnWarningTxEligibility.Eligibility eligibility =
                        MuSigOwnWarningTxEligibility.check(protocolTrade, findDaemonNetwork());
                if (!eligibility.isEligible()) {
                    log.info("The own Warning Tx of trade {} in state {} cannot be posted now: {}",
                            protocolTrade.getId(), protocolTrade.getTradeState(), eligibility.blocker());
                    protocolTrade.setOwnWarningTxOutcome(MuSigOwnWarningTxOutcome.refused(Optional.empty(),
                            eligibility.tip()));
                    return;
                }
                protocolTrade.setOwnWarningTxOutcome(MuSigOwnWarningTxOutcome.PUBLISHING);
                // A daemon step, run at the end of the task outside of the monitor
                protocol.handle(new PublishOwnWarningTxEvent());
            }
        }));
    }

    /**
     * The stage of the seller's receipt confirmation now (seller-release-cutoff.md), from the newest chain snapshot of
     * this run and its age, the observation, the network of the own musigd and the daemon's last trade status. The step
     * and the gate of paymentReceiptConfirmed read the same function.
     */
    public MuSigSellerReleaseTiming.Assessment assessSellerRelease(MuSigTrade trade) {
        // The date first: a snapshot which arrives in between then counts as older, not as younger, than it is
        Optional<Long> snapshotDate = findSnapshotDate(trade.getId());
        Optional<MuSigDepositTxStatus> snapshot = Optional.ofNullable(trade.depositTxStatusObservable().get());
        return MuSigSellerReleaseTiming.assess(snapshot,
                Boolean.TRUE.equals(trade.depositTxObservationAvailableObservable().get()),
                isFreshSnapshot(snapshotDate, clock.getAsLong()),
                findDaemonNetwork(),
                Optional.ofNullable(trade.daemonTradeStatusObservable().get()));
    }

    private Optional<Long> findSnapshotDate(String tradeId) {
        return Optional.ofNullable(tipReceiptByTradeId.get(tradeId)).map(TipReceipt::date);
    }

    private record TipReceipt(int tipHeight, long date) {
    }

    // A snapshot of this run whose tip is younger than SWAP_DUE_SNAPSHOT_STALE_AFTER. A date after now means that the
    // wall clock went back, so the age is not known; the wall clock stays, as it counts a sleep of the machine
    @VisibleForTesting
    static boolean isFreshSnapshot(Optional<Long> snapshotDate, long now) {
        return snapshotDate.filter(date -> now >= date && now - date < SWAP_DUE_SNAPSHOT_STALE_AFTER.toMillis())
                .isPresent();
    }

    /**
     * The network of the own musigd, which sets the timelocks of the trade (MuSigTimelocks). Empty while the daemon
     * has not reported it.
     */
    public Optional<BitcoinNetwork> findDaemonNetwork() {
        return muSigDaemonInfoProvider.findDaemonInfo().map(MuSigDaemonInfo::getNetwork);
    }

    public void removeTrade(MuSigTrade trade) {
        retireTrade(trade);
        persist();
    }

    private void retireTrade(MuSigTrade trade) {
        cancelStepRetry(trade.getId());
        absentReadByTradeId.remove(trade.getId());
        stopDepositObservation(trade.getId());
        stopCloseTradeTimeout(trade);
        Optional.ofNullable(tradeStatePinByTradeId.remove(trade.getId())).ifPresent(Pin::unbind);
        persistableStore.removeTrade(trade.getId());
        setupAdmissionDateByTradeId.remove(trade.getId());
        snapshotStatusCheckRequestDateByTradeId.remove(trade.getId());
        tipReceiptByTradeId.remove(trade.getId());
        Optional.ofNullable(tradeProtocolById.remove(trade.getId())).ifPresent(MuSigProtocol::retire);
        makersAccountPayloadResentTradeIds.remove(trade.getId());
        makersAccountPayloadSentAtConfirmationTradeIds.remove(trade.getId());
        takersDepositMessageCopiesByTradeId.remove(trade.getId());
        muSigMediationCustomPayoutService.clearTrade(trade.getId());
    }

    // The tasks of a trade run one after the other in its lane, in the order of submission, and the lanes of the trades
    // share the workers. A protocol step which a task starts runs its daemon calls after it released the lane
    // (MuSigProtocol.handle). A step which a task deferred while it held the monitor of the protocol runs at the end of
    // the task. Callers must never wait for a protocol lock held by a blocking RPC.
    private void submitTradeTask(String tradeId, Runnable task) {
        MuSigTradeTaskLanes lanes = tradeTaskLanes;
        if (lanes == null) {
            throw new IllegalStateException("MuSig trade service is not initialized");
        }
        try {
            lanes.submit(tradeId, () -> {
                try {
                    task.run();
                } finally {
                    findProtocol(tradeId).ifPresent(MuSigProtocol::runDeferredSteps);
                }
            });
        } catch (RejectedExecutionException e) {
            log.error("Executor rejected task for trade {}", tradeId, e);
            throw e;
        }
    }

    /**
     * For a task which nobody waits for: a peer message, a chain fact, a timer or a retry. A rejected task is
     * submitted again later, after 1 s doubling to 60 s, also while the service is not initialized yet. The
     * network layer does not see an exception of a message listener, so a rejected message would otherwise be lost.
     * At most MAX_RESUBMISSIONS tasks wait, so that a peer cannot fill the memory with messages; a task above the
     * bound is dropped and logged. A user action uses submitTradeTask and gets the rejection.
     */
    private void submitTradeTaskOrResubmit(String tradeId, Runnable task) {
        submitTradeTaskOrResubmit(tradeId, task, 1);
    }

    private void submitTradeTaskOrResubmit(String tradeId, Runnable task, int attempt) {
        if (isShutDown) {
            return;
        }
        if (executor != null) {
            try {
                submitTradeTask(tradeId, task);
                return;
            } catch (RejectedExecutionException ignored) {
                // Logged by submitTradeTask
            }
        }
        if (waitingResubmissions.incrementAndGet() > MAX_RESUBMISSIONS) {
            waitingResubmissions.decrementAndGet();
            log.error("We drop a task of trade {} as {} tasks wait for the executor already", tradeId,
                    MAX_RESUBMISSIONS);
            return;
        }
        Scheduler.run(() -> {
                    waitingResubmissions.decrementAndGet();
                    submitTradeTaskOrResubmit(tradeId, task, attempt + 1);
                })
                .host(this)
                .runnableName("resubmitTradeTask")
                .after(MuSigStepFailurePolicy.retryDelay(attempt).toMillis());
    }

    @VisibleForTesting
    int getWaitingResubmissions() {
        return waitingResubmissions.get();
    }

    // A take offer request creates and persists a trade, so it is refused before that if its task could not run now
    private boolean canRunTaskNow() {
        // Read once: shutDown sets the field to null
        ExecutorService current = executor;
        MuSigTradeTaskLanes lanes = tradeTaskLanes;
        return current != null && lanes != null && canRunTaskNow(current) && lanes.hasCapacity();
    }

    @VisibleForTesting
    int countWaitingTradeTasks(String tradeId) {
        MuSigTradeTaskLanes lanes = tradeTaskLanes;
        return lanes == null ? 0 : lanes.countWaitingTasks(tradeId);
    }

    // For tests, which check the results of the tasks of the trades
    @VisibleForTesting
    void awaitTradeTasks(Duration timeout) throws InterruptedException {
        MuSigTradeTaskLanes lanes = tradeTaskLanes;
        if (lanes != null && !lanes.awaitIdle(timeout.toMillis())) {
            throw new IllegalStateException("The trade tasks did not finish within " + timeout);
        }
    }

    // The service changes its protocols and its buffers only under its locks and the monitors of the protocols, so this
    // group has no public getter (MuSigTradeServiceApiSurfaceTest). Tests of the package read the members here
    @VisibleForTesting
    Map<String, MuSigProtocol> getTradeProtocolById() {
        return tradeProtocolById;
    }

    @VisibleForTesting
    PendingTradeMessages<MuSigTradeMessage> getPendingTradeMessages() {
        return pendingTradeMessages;
    }

    @VisibleForTesting
    Object getPendingMessagesLock() {
        return pendingMessagesLock;
    }

    @VisibleForTesting
    MuSigMediationCustomPayoutService getMuSigMediationCustomPayoutService() {
        return muSigMediationCustomPayoutService;
    }

    @VisibleForTesting
    MuSigTradeDisputeService getMuSigTradeDisputeService() {
        return muSigTradeDisputeService;
    }

    @VisibleForTesting
    ExecutorService getExecutor() {
        return executor;
    }

    @VisibleForTesting
    AlertService getAlertService() {
        return alertService;
    }

    // Only the executor's own queue counts: tasks of other trades which wait for a new submission must not make the
    // maker drop every new taker (step-failures.md rule 19)
    @VisibleForTesting
    static boolean canRunTaskNow(ExecutorService executorService) {
        if (executorService.isShutdown()) {
            return false;
        }
        return !(executorService instanceof ThreadPoolExecutor pool) || pool.getQueue().remainingCapacity() > 0;
    }

    private void handleMuSigTradeEvent(MuSigTrade trade, MuSigTradeEvent event) {
        verifyTradingAllowed();
        String tradeId = trade.getId();
        findProtocol(tradeId).ifPresentOrElse(protocol -> submitTradeTask(tradeId, () -> protocol.handle(event)),
                () -> log.info("Protocol with tradeId {} not found. This is expected if the trade have been closed already", tradeId));
    }

    /* --------------------------------------------------------------------- */
    // Setup
    /* --------------------------------------------------------------------- */

    /**
     * The create-side checks of a MuSig offer, in one place so that the publish path has one call to
     * make (INV-0008-04, ADR-0007 D4). The release phase must allow the offer, and a usable burningman
     * snapshot must exist, because without one nobody could take the offer. The lookup reads only
     * stored oracle data and makes no network call, so it may run on the caller's thread. A node which a halt of
     * trading or a minimum version restricts publishes no offer: its takes would end only by the setup expiry, as the
     * restricted maker ignores them (trade-restrictions.md rule 1d).
     *
     * @throws TradeRestrictedException           if a halt of trading or a minimum version restricts this node
     * @throws MuSigNewTradesNotAllowedException  if MuSig winds down or is not available
     * @throws MuSigOfferPolicyException          if the release phase does not allow the offer
     * @throws IllegalArgumentException            if a payment method does not support the currency of its side
     *                                             of the market (rule 2 of offer/payment-methods.md)
     * @throws NoUsableBurningmanSnapshotException if no usable snapshot exists
     */
    public void verifyOfferCanBePublished(MuSigOffer muSigOffer) {
        verifyTradingAllowed();
        verifyNewTradesAllowed();
        MuSigOfferPolicy.validate(muSigOffer);
        muSigOffer.verifyPaymentMethodsSupportMarket();
        if (serviceProvider.getMuSigBurningmanSnapshotService().findNewestUsableSnapshot().isEmpty()) {
            throw new NoUsableBurningmanSnapshotException("No usable burningman snapshot is available");
        }
    }

    public MuSigProtocol takerCreatesProtocol(Identity takerIdentity,
                                              MuSigOffer muSigOffer,
                                              Monetary baseSideAmount,
                                              Monetary quoteSideAmount,
                                              PaymentMethodSpec<?> paymentMethodSpec,
                                              AccountPayload<?> takersAccountPayload,
                                              Optional<UserProfile> mediator,
                                              Optional<UserProfile> arbitrator,
                                              PriceSpec priceSpec,
                                              long marketPrice) {
        // One read, so that the own check and the check of the maker see the same alerts
        TradeRestriction restriction = tradeRestriction;
        restriction.verifyTradingAllowed();
        restriction.verifyMakerMeetsMinVersion(muSigOffer,
                userProfileService.findUserProfile(muSigOffer.getMakersUserProfileId()));
        verifyNewTradesAllowed();
        // The fund-safety rule lives here; the take offer review checks it first only to explain it
        if (!walletSynced.get()) {
            throw new MuSigTakeOfferRefusedException(MuSigTakeOfferRefusedException.Reason.WALLET_NOT_SYNCED,
                    "The wallet has not completed its sync");
        }
        if (!MuSigProtocol.VERSION.equals(muSigOffer.getTradeProtocolVersion())) {
            throw new MuSigTakeOfferRefusedException(MuSigTakeOfferRefusedException.Reason.PROTOCOL_VERSION_NOT_SUPPORTED,
                    "The offer uses another MuSig trade protocol version");
        }
        // The payload goes to the maker whole and into the contract hash
        if (!AccountUtils.canShareWithPeer(takersAccountPayload)) {
            throw new MuSigTakeOfferRefusedException(MuSigTakeOfferRefusedException.Reason.ACCOUNT_SECRET_NOT_SHAREABLE,
                    "The account carries a secret which must not go to the peer");
        }

        // The taker names its newest usable snapshot; the maker accepts it if it is one of its own two
        // newest (ADR-0007 D5). Without one there is no receiver to pay, so no trade starts.
        BurningmanSnapshot burningmanSnapshot = serviceProvider.getMuSigBurningmanSnapshotService()
                .findNewestUsableSnapshot()
                .orElseThrow(() -> new MuSigTakeOfferRefusedException(MuSigTakeOfferRefusedException.Reason.NO_BURNINGMAN_SNAPSHOT,
                        "No usable burningman snapshot is available"));
        NetworkId takerNetworkId = takerIdentity.getNetworkId();
        MuSigContract contract = new MuSigContract(
                System.currentTimeMillis(),
                muSigOffer,
                takerNetworkId,
                baseSideAmount.getValue(),
                quoteSideAmount.getValue(),
                paymentMethodSpec,
                createSaltedAccountPayloadHash(takersAccountPayload, muSigOffer.getId()),
                mediator,
                arbitrator,
                priceSpec,
                marketPrice,
                burningmanSnapshot.getHeight(),
                burningmanSnapshot.getHash());
        // Fails before the take request leaves and before any key exists (ADR-0007 D2, ADR-0008 D2).
        try {
            MuSigDepositParams.fromContract(contract).checkSwapTxCoverage(MuSigFeeRateProvider.getPreparedTxFeeRate());
        } catch (IllegalArgumentException e) {
            throw new MuSigTakeOfferRefusedException(MuSigTakeOfferRefusedException.Reason.TRADE_AMOUNTS_NOT_SUPPORTED,
                    e.getMessage(), e);
        }
        boolean isBuyer = muSigOffer.getTakersDirection().isBuy();
        NetworkId makerNetworkId = contract.getMaker().getNetworkId();
        MuSigTrade muSigTrade = new MuSigTrade(contract, isBuyer, true, takerIdentity, muSigOffer, takerNetworkId, makerNetworkId);
        muSigTrade.setBurningmanSnapshot(burningmanSnapshot);
        checkArgument(findProtocol(muSigTrade.getId()).isEmpty(),
                "We received the MuSigTakeOfferRequest for an already existing protocol");

        muSigTrade.getMyself().setAccountPayload(takersAccountPayload);

        synchronized (tradeCreationLock) {
            // The gate may have closed new trades since the check at the start (ADR-0008 D6).
            verifyNewTradesAllowed();
            checkArgument(!persistableStore.wasTradeIdUsed(muSigTrade.getId()),
                    "A trade with that ID exists or existed already");
            persistableStore.addTrade(muSigTrade);
        }
        persist();

        maybeAddPeerToContactList(makerNetworkId.getId(), takerNetworkId.getId());

        return createAndAddTradeProtocol(muSigTrade);
    }

    /* --------------------------------------------------------------------- */
    // Deposit observation (ADR-0005)
    /* --------------------------------------------------------------------- */

    // A trade watches the chain from the write-ahead marker on (MuSigTrade.isCommitted). Before its state is past the
    // commit point the peer can publish only if a signature message left this node before a restart which lost the
    // new state; the stream is read only, so it starts as early as the marker
    private void onTradeStateChanged(MuSigTrade trade, MuSigTradeState state) {
        if (state == null) {
            return;
        }
        if (state.isFinalState()) {
            // A kept step of a final trade has nothing left to do, for example a publish kept past the deposit
            // deadline after the reclaim failed the trade
            cancelStepRetry(trade.getId());
            stopDepositObservation(trade.getId());
            stopCloseTradeTimeout(trade);
            if (MuSigSetupRelease.isEndedSetup(trade)) {
                requestSetupRelease(trade);
            }
        } else if (trade.isCommitted()) {
            startDepositObservation(trade);
            armCloseTradeTimeoutOfStoredTrade(trade);
        }
    }

    /**
     * Asks musigd to abort the setup of a trade which ended before the commit point and to unlock the coins which the
     * setup reserved (mu-sig-pending-setups.md rule 8). The lane task waits for the step in flight under the monitor of
     * the protocol: a SignDepositTx in flight then has written its marker, and an InitTrade in flight has created the
     * setup, before the release decides, so TRADE_NOT_FOUND is final. The wait matters for an end which does not wait
     * itself, such as a peer's report during the step. The check of the state and the read of the marker after it are
     * defence in depth: the trade's end is final, and no step writes the marker after it (the step guard). The call
     * itself runs outside of the lane. A failed or refused release changes nothing of the trade. The stored failed
     * trade is the record across a restart: its observer asks again at the next start, and musigd's call is idempotent.
     */
    private void requestSetupRelease(MuSigTrade trade) {
        MuSigSetupRelease release = setupRelease;
        String tradeId = trade.getId();
        if (release == null || release.isRequested(tradeId)) {
            return;
        }
        submitTradeTaskOrResubmit(tradeId, () -> findProtocol(tradeId).ifPresent(protocol -> {
            boolean isMarkerWritten;
            synchronized (protocol) {
                protocol.awaitNoStepInFlight();
                if (!MuSigSetupRelease.isEndedSetup(trade)) {
                    return;
                }
                isMarkerWritten = trade.isCommitted();
            }
            release.request(tradeId, () -> MuSigSetupRelease.release(tradeId, isMarkerWritten,
                    this::requestDaemonTradeStatus, this::getMusigBlockingStub));
        }));
    }

    @VisibleForTesting
    boolean isSetupReleaseRequested(String tradeId) {
        MuSigSetupRelease release = setupRelease;
        return release != null && release.isRequested(tradeId);
    }

    // For tests: waits until the release calls which were requested so far have run once
    @VisibleForTesting
    void awaitSetupReleaseCalls(Duration timeout) throws Exception {
        ExecutorService releaseExecutor = setupReleaseExecutor;
        if (releaseExecutor != null) {
            releaseExecutor.submit(() -> {
            }).get(timeout.toMillis(), TimeUnit.MILLISECONDS);
        }
    }

    @VisibleForTesting
    void startDepositObservation(MuSigTrade trade) {
        String tradeId = trade.getId();
        // A daemon which is not ready has no chain status; resumeTrades opens the stream when it is ready
        if (executor == null || !tradeProtocolById.containsKey(tradeId) || !isDaemonReady()) {
            return;
        }
        TradeChainStatusSubscription subscription = depositObservationByTradeId.computeIfAbsent(tradeId, id -> {
            MuSigDepositTxTracker tracker = new MuSigDepositTxTracker(!isBeforeDepositConfirmation(trade));
            return new TradeChainStatusSubscription(id, this::getMusigAsyncStub,
                    new TradeChainStatusSubscription.Listener() {
                        @Override
                        public void onDepositTxStatus(MuSigDepositTxStatus status) {
                            MuSigTradeService.this.onDepositTxStatus(trade, tracker, status);
                        }

                        @Override
                        public void onUnavailable(MusigdException error, boolean willRetry) {
                            trade.setDepositTxObservationAvailable(willRetry);
                        }
                    },
                    (delay, task) -> {
                        Scheduler scheduler = Scheduler.run(task).host(this).runnableName("depositObservation")
                                .after(delay.toMillis());
                        return scheduler::stop;
                    });
        });
        trade.setDepositTxObservationAvailable(true);
        subscription.start();
        armDepositConfirmationOverdue(trade);
    }

    private void stopDepositObservation(String tradeId) {
        Optional.ofNullable(depositObservationByTradeId.remove(tradeId)).ifPresent(TradeChainStatusSubscription::stop);
        Optional.ofNullable(depositConfirmationOverdueSchedulerByTradeId.remove(tradeId)).ifPresent(Scheduler::stop);
    }

    // The marker date is stored, so a restart keeps the deadline. A trade without a marker (signed by an older build)
    // gets no deadline
    private void armDepositConfirmationOverdue(MuSigTrade trade) {
        Optional<Long> signingStartedDate = trade.getDepositSigningStartedDate();
        String tradeId = trade.getId();
        MuSigDepositTxStatus status = trade.depositTxStatusObservable().get();
        boolean decided = Boolean.TRUE.equals(trade.depositTxConfirmationOverdueObservable().get())
                || (status != null && status.isConfirmed());
        if (signingStartedDate.isEmpty() || !isBeforeDepositConfirmation(trade) || decided
                || depositConfirmationOverdueSchedulerByTradeId.containsKey(tradeId)) {
            return;
        }
        long delay = depositConfirmationOverdueDelay(signingStartedDate.get(), System.currentTimeMillis());
        AtomicReference<Scheduler> self = new AtomicReference<>();
        Scheduler scheduler = Scheduler.run(() -> {
                    if (depositConfirmationOverdueSchedulerByTradeId.remove(tradeId, self.get())) {
                        onDepositConfirmationOverdue(trade);
                    }
                })
                .host(this)
                .runnableName("depositConfirmationOverdue");
        // Registered before it starts: a deadline which already passed runs at once, and the task finds itself
        self.set(scheduler);
        Optional.ofNullable(depositConfirmationOverdueSchedulerByTradeId.put(tradeId, scheduler))
                .ifPresent(Scheduler::stop);
        scheduler.after(delay);
    }

    @VisibleForTesting
    static long depositConfirmationOverdueDelay(long signingStartedDate, long now) {
        return Math.max(0, signingStartedDate + DEPOSIT_CONFIRMATION_OVERDUE_AFTER.toMillis() - now);
    }

    @VisibleForTesting
    boolean hasDepositConfirmationOverdueCheck(String tradeId) {
        return depositConfirmationOverdueSchedulerByTradeId.containsKey(tradeId);
    }

    // Runs on the timer thread: it only sets the observable data of the trade
    private void onDepositConfirmationOverdue(MuSigTrade trade) {
        MuSigDepositTxStatus status = trade.depositTxStatusObservable().get();
        if (!isBeforeDepositConfirmation(trade) || (status != null && status.isConfirmed())) {
            return;
        }
        log.warn("The DepositTx {} of trade {} has no confirmation {} h after the deposit signing started. It may not "
                        + "be published, or its fee rate is below the market.", trade.getDepositTxId(), trade.getId(),
                DEPOSIT_CONFIRMATION_OVERDUE_AFTER.toHours());
        trade.setDepositTxConfirmationOverdue(true);
    }

    // Runs on a gRPC thread: it only updates the trade's observable data and hands the event to a trade task
    @VisibleForTesting
    void onDepositTxStatus(MuSigTrade trade, MuSigDepositTxTracker tracker, MuSigDepositTxStatus status) {
        String tradeId = trade.getId();
        Optional<String> tradesTxId = Optional.ofNullable(trade.getDepositTxId()).filter(MuSigDepositTxStatus::isTxId);
        Optional<MuSigDepositTxStatus> previous = tracker.getLast();
        MuSigDepositTxTracker.Change change = tracker.apply(tradesTxId, status);
        switch (change) {
            case OTHER_TX -> {
                log.error("musigd reports the DepositTx {} for trade {}, which has the DepositTx {}. We ignore it.",
                        status.txId(), tradeId, tradesTxId.orElse(""));
                return;
            }
            case REORGED_BACK -> log.warn("The DepositTx {} of trade {} lost its confirmations (reorg). The trade " +
                    "keeps its state.", status.txId(), tradeId);
            case CONFIRMED -> log.info("The DepositTx {} of trade {} is confirmed.", status.txId(), tradeId);
            default -> {
            }
        }
        if (tradesTxId.isEmpty()) {
            trade.setDepositTxId(status.txId());
            // Learned again from the next snapshot, so a lost write costs nothing; it shows the txid after a restart
            persist();
        }
        boolean alertsChanged = previous.map(last -> last.depositConflicted() != status.depositConflicted()
                        || !last.alerts().equals(status.alerts()))
                .orElse(status.hasChainAlert());
        if (alertsChanged) {
            log.warn("musigd reports for trade {}: deposit conflicted {}, alerts {}", tradeId,
                    status.depositConflicted(), status.alerts());
        }
        // The snapshot before its date: assessSellerRelease reads the date first, so a read in between sees the new
        // snapshot with the older date or none, which is older or UNKNOWN, never younger. The step's observer of the
        // snapshot may then show UNKNOWN until its next check
        trade.setDepositTxStatus(status);
        long receivedAt = clock.getAsLong();
        tipReceiptByTradeId.compute(tradeId, (id, last) -> last != null && last.tipHeight() == status.tipHeight()
                ? last
                : new TipReceipt(status.tipHeight(), receivedAt));
        trade.setDepositTxObservationAvailable(true);
        if (status.isConfirmed()) {
            Optional.ofNullable(depositConfirmationOverdueSchedulerByTradeId.remove(tradeId)).ifPresent(Scheduler::stop);
            trade.setDepositTxConfirmationOverdue(false);
        }
        // A confirmed tx which spends an input of the DepositTx contradicts its confirmation (a stale count during a
        // reorg or a daemon fault), and the state never goes back (INV-0005-28), so the trade waits for a clean one
        if (status.isConfirmed() && status.depositConflicted() && isBeforeDepositConfirmation(trade)) {
            log.warn("The DepositTx {} of trade {} has {} confirmation(s), but musigd reports a conflicted deposit. "
                    + "The trade waits for a snapshot without the conflict.", status.txId(), tradeId,
                    status.confirmations());
        }
        // Every confirmed snapshot fires it until the trade moved on, so a dropped task does not lose the confirmation
        // (INV-0005-22); the Fsm keeps at most one queued event of the type and none after it applied one
        boolean confirmedWithoutConflict = isConfirmedWithoutConflict(status);
        if (confirmedWithoutConflict && isBeforeDepositConfirmation(trade)) {
            // A chain fact, not a user action: the trade restrictions do not hold it back. A maker moves on with it
            // also without the taker's message; the Fsm queues the event only for a maker whose signing step has not
            // completed or while a kept publish of the taker waits (deposit-confirmation.md rule 8). A later snapshot
            // without the confirmation can come before the task runs (a resubmitted task), so the task reads the latest
            // snapshot
            findProtocol(tradeId).ifPresent(protocol -> submitTradeTaskOrResubmit(tradeId, () -> {
                if (isConfirmedWithoutConflict(trade.depositTxStatusObservable().get())) {
                    protocol.handle(new DepositTxConfirmedEvent());
                }
            }));
            // A publish kept past the deposit deadline, or a message C held for the reclaim, waits a block interval for
            // its retry. The DepositTx in a block ends the timeout, so the kept step runs now instead of up to 10 min
            // later with the DEPOSIT_TIMED_OUT alert ("do not pay") still shown; the queued confirmation applies after
            // it (deposit-confirmation.md rule 13). At most once per confirmed snapshot until the trade moves on
            if (isKeptForTheDepositTimeout(trade)) {
                runKeptStepNow(tradeId);
            }
        }
        // A maker whose signing step has not completed (held, or replayed after a restart) queues the confirmation. A
        // later snapshot without the confirmation (a reorg back, a conflicting spend) drops it, so that it waits for
        // the next confirmed snapshot, which fires the event again (deposit-confirmation.md rule 8a). The task runs
        // after the task of an earlier snapshot of the trade, which queued the event. A resubmitted task can run after
        // a newer confirmed snapshot, so it reads the latest snapshot
        if (!confirmedWithoutConflict && trade.isMaker() && isBeforeDepositConfirmation(trade)) {
            findProtocol(tradeId).ifPresent(protocol -> submitTradeTaskOrResubmit(tradeId, () -> {
                if (isBeforeDepositConfirmation(trade)
                        && !isConfirmedWithoutConflict(trade.depositTxStatusObservable().get())
                        && protocol.removeQueuedEvents(DepositTxConfirmedEvent.class)) {
                    log.warn("The DepositTx {} of trade {} is no longer confirmed without a conflict. We drop the "
                            + "queued confirmation.", status.txId(), tradeId);
                }
            }));
        }
        // A maker past its confirmation which has not sent its account data in this run, as a restriction held back
        // the send at the confirmation, a restart came after it or the taker's late message came under a reorg back,
        // sends it with a confirmed snapshot: a resume without one sends nothing, and no later resume needs to come
        // (deposit-confirmation.md rule 8a). Also a maker before its confirmation: the task runs after the confirmation
        // task which this snapshot submitted above, whose run of the queue can move the maker on and store the taker's
        // queued message (rule 8b). The Fsm applies that message at once in MAKER_CREATED_..., and every change of
        // state runs the queue, so the confirmation finds it queued there only after a restart from a store write taken
        // in the middle of a run of the queue, when this snapshot comes before the resume runs the queue. A kept step
        // releases the lane during its daemon calls, so it sends after its own run of the queue (runKeptStep). The
        // protocol checks the state and the taker's data in the task
        if (confirmedWithoutConflict && trade.isMaker() && !trade.getTradeState().isFinalState()
                && !makersAccountPayloadSentAtConfirmationTradeIds.contains(tradeId)
                && !makersAccountPayloadResentTradeIds.contains(tradeId)) {
            findProtocol(tradeId).ifPresent(protocol -> submitTradeTaskOrResubmit(tradeId,
                    () -> resendMakersAccountPayloadOnce(protocol, true)));
        }
        // A taker without the maker's account data sends its deposit message again, as the maker can have lost it
        // (deposit-confirmation.md rule 8c). The protocol checks the conditions on the latest snapshot
        if (confirmedWithoutConflict && trade.isTaker() && trade.getTradeState().isAfterDepositConfirmation()
                && trade.getPeer().getAccountPayload().isEmpty()) {
            findProtocol(tradeId).ifPresent(protocol ->
                    submitTradeTaskOrResubmit(tradeId, () -> resendTakersDepositMessageIfDue(protocol)));
        }
        // The stream has no deadline fields, no daemon closure and no Warning path, so the trade status gives them
        // (deposit-confirmation.md rule 13, close-timeouts.md rule 10, step-failures.md rule 13). Every open trade,
        // so that a Warning Tx of the peer during the payment wait is shown at the next block
        if (!trade.getTradeState().isFinalState()) {
            requestTradeStatusCheck(trade);
        }
    }

    /**
     * Asks the daemon for the trade status in a task of the trade, as after a chain snapshot: the deposit timeout
     * before the confirmation, the Warning path, and a forced close of the daemon while the trade waits for the
     * closure. A snapshot can come with each block, so one check per trade waits at a time; a request whose task never
     * ran (a dropped task) gives way after SNAPSHOT_STATUS_CHECK_STALE_AFTER.
     */
    public void requestTradeStatusCheck(MuSigTrade trade) {
        String tradeId = trade.getId();
        long now = System.currentTimeMillis();
        if (!claimStatusCheck(snapshotStatusCheckRequestDateByTradeId, tradeId, now)) {
            return;
        }
        submitTradeTaskOrResubmit(tradeId, () -> {
            snapshotStatusCheckRequestDateByTradeId.remove(tradeId, now);
            checkTradeStatusOfSnapshot(trade);
        });
    }

    // Whether this request runs the check: no check of the trade waits, or the waiting one is stale (its task was
    // dropped). Atomic per trade, so two snapshots never both claim it
    @VisibleForTesting
    static boolean claimStatusCheck(Map<String, Long> requestDateByTradeId, String tradeId, long now) {
        Long requested = requestDateByTradeId.get(tradeId);
        if (requested == null) {
            return requestDateByTradeId.putIfAbsent(tradeId, now) == null;
        }
        boolean pending = now - requested < SNAPSHOT_STATUS_CHECK_STALE_AFTER.toMillis();
        return !pending && requestDateByTradeId.replace(tradeId, requested, now);
    }

    // Runs in a task of the trade, outside of the monitor of the trade
    private void checkTradeStatusOfSnapshot(MuSigTrade trade) {
        String tradeId = trade.getId();
        Optional<MuSigProtocol> protocol = findProtocol(tradeId);
        if (protocol.isEmpty() || trade.getTradeState().isFinalState()) {
            return;
        }
        Optional<MuSigDaemonTradeStatus> status;
        try {
            status = requestDaemonTradeStatus(tradeId);
        } catch (RuntimeException e) {
            log.warn("GetTradeStatus for trade {} after a chain snapshot failed: {}. The next snapshot asks again.",
                    tradeId, e.getClass().getSimpleName());
            return;
        }
        // A trade unknown to the daemon is the matter of the resume and of the next step (step-failures.md)
        if (status.isEmpty()) {
            return;
        }
        MuSigDaemonTradeStatus known = status.get();
        boolean reportedReclaimedBefore = Optional.ofNullable(trade.daemonTradeStatusObservable().get())
                .filter(MuSigDaemonTradeStatus::isDepositReclaimed)
                .isPresent();
        trade.setDaemonTradeStatus(known);
        if (known.depositTimeout() == MuSigDaemonTradeStatus.DepositTimeout.UNKNOWN) {
            log.warn("musigd reports an unknown deposit timeout value for trade {}. The trade treats it as pending.",
                    tradeId);
        }
        boolean beforeDepositConfirmation = isBeforeDepositConfirmation(trade);
        if (known.isDepositReclaimed() && !beforeDepositConfirmation) {
            // The trade saw its DepositTx confirmed, which the daemon's RECLAIMED contradicts (a reorg which dropped
            // the DepositTx, or a daemon fault). A confirmed trade is never failed by a daemon report, but the user
            // must not pay on it unseen (deposit-confirmation.md rule 13). Snapshots come with each block, so the
            // error is logged when the report starts
            trade.setDaemonStatusAlert(true);
            if (!reportedReclaimedBefore) {
                log.error("musigd reports the deposit inputs of trade {} as spent by a final tx other than the "
                        + "DepositTx, but the trade saw its DepositTx confirmed and is in state {}. The trade keeps "
                        + "its state and shows the daemon status alert.", tradeId, trade.getTradeState());
            }
        }
        // A confirmed trade is never failed by the report; failTradeWithReclaimedDeposit checks it again under the monitor
        if (known.isDepositReclaimed() && beforeDepositConfirmation) {
            failTradeWithReclaimedDeposit(protocol.get(), known);
        } else {
            followTheDaemonsClosure(protocol.get(), known);
            updateWarningPathAlert(trade, known);
        }
    }

    // The trade follows the Warning path in states of its own, which show it (warning-path.md). The alert tells the user
    // of a Warning path which the trade cannot follow now, for example while a trading restriction holds it back. Once
    // the trade follows, the alert stays only for a cause of the resume rule, a degraded trade or an error state
    // (step-failures.md rule 13)
    private static void updateWarningPathAlert(MuSigTrade trade, MuSigDaemonTradeStatus status) {
        if (!status.isOnTheWarningPath()) {
            return;
        }
        boolean following = MuSigDaemonClosure.isFollowing(trade.getTradeState(), trade.findWarningPathClosure(),
                trade.isBuyer(), status);
        trade.setDaemonStatusAlert(!following || MuSigStepFailurePolicy.decideOnResume(trade.getCommitPosition(),
                Optional.of(status)) == MuSigStepDecision.ALERT);
    }

    // The daemon closed the trade from the chain, and the waiting trade follows (MuSigDaemonClosure): the Forced close
    // of the buyer from the seller's Swap Tx and of the seller when it sent the Swap Tx itself at swapDueTip (ADR-0002
    // D4), and the Custom close of a signed custom payout (ADR-0006 D5). The buyer's handlers call nothing, the
    // seller's keyless CloseTrade gets the stored Swap Tx. The trade restrictions hold it back as they hold back the
    // close timeout; the next snapshot or resume asks again. Checked again under the monitor, so that a step which
    // moved the trade meanwhile is not followed by a stale closure
    private void followTheDaemonsClosure(MuSigProtocol protocol, MuSigDaemonTradeStatus status) {
        MuSigTrade trade = protocol.getTrade();
        if (MuSigDaemonClosure.findClosureEvent(trade.getTradeState(), trade.isBuyer(), status).isEmpty()) {
            return;
        }
        try {
            verifyTradingAllowed();
        } catch (TradeRestrictedException e) {
            log.warn("musigd closed trade {} ({}), which the trade follows once trading is allowed: {}",
                    trade.getId(), status.state(), e.getMessage());
            return;
        }
        synchronized (protocol) {
            protocol.awaitNoStepInFlight();
            MuSigDaemonClosure.findClosureEvent(trade.getTradeState(), trade.isBuyer(), status).ifPresent(event -> {
                log.info("musigd closed trade {} ({}). The trade in state {} follows with {}.", trade.getId(),
                        status.state(), trade.getTradeState(), event.getClass().getSimpleName());
                protocol.handle(event);
            });
        }
    }

    // RECLAIMED: a spend of an own deposit input which conflicts with the DepositTx is final (ADR-0005 D7), so the
    // DepositTx can never confirm and no funds stay in the trade. Usually the daemon's own reclaim after the deadline,
    // but the daemon reports a spend which it did not build the same way. The daemon released its reserve and locks
    // itself
    private void failTradeWithReclaimedDeposit(MuSigProtocol protocol, MuSigDaemonTradeStatus status) {
        MuSigTrade trade = protocol.getTrade();
        synchronized (protocol) {
            protocol.awaitNoStepInFlight();
            if (trade.getTradeState().isFinalState()) {
                return;
            }
            if (!isBeforeDepositConfirmation(trade)) {
                // The trade saw its DepositTx confirmed, which the daemon's RECLAIMED contradicts. A confirmed trade
                // is never failed by a daemon report
                log.error("musigd reports the deposit inputs of trade {} as reclaimed, but the trade is in state {}. "
                        + "The trade keeps its state.", trade.getId(), trade.getTradeState());
                return;
            }
            String reason = "musigd reports a final spend of the deposit inputs other than the deposit transaction "
                    + "(its reclaim after the deadline at block " + status.depositDeadline()
                    + ", or another spend), so the deposit transaction can never confirm.";
            log.warn("Trade {} fails: {}", trade.getId(), reason);
            protocol.failAfterReconciliation(reason,
                    new TradeProtocolException(reason, TradeProtocolFailure.DEPOSIT_TIMED_OUT));
        }
    }

    private static boolean isKeptForTheDepositTimeout(MuSigTrade trade) {
        return trade.findDaemonProblem()
                .filter(problem -> problem.getDecision() == MuSigStepDecision.RETRY)
                .filter(problem -> MuSigStepFailurePolicy.isDepositTimeout(problem.getReason()))
                .isPresent();
    }

    // Replaces the armed timer; the step runs in a task of the trade as the timer would run it
    private void runKeptStepNow(String tradeId) {
        cancelStepRetry(tradeId);
        findProtocol(tradeId).ifPresent(protocol -> submitTradeTaskOrResubmit(tradeId, () -> retryKeptStep(protocol)));
    }

    private static boolean isConfirmedWithoutConflict(@Nullable MuSigDepositTxStatus status) {
        return status != null && status.isConfirmed() && !status.depositConflicted();
    }

    private static boolean isBeforeDepositConfirmation(MuSigTrade trade) {
        MuSigTradeState state = trade.getTradeState();
        return !state.isFinalState() && !state.isAfterDepositConfirmation();
    }

    /* --------------------------------------------------------------------- */
    // Close trade timeouts
    /* --------------------------------------------------------------------- */

    /**
     * Starts the close timeout of the trade: 24 h after the start the seller force-closes, and the buyer checks
     * whether musigd closed the trade from the seller's SwapTx. The start date is stored with the trade, so a restart
     * keeps the deadline. The event names the role; the timeout fires the event of the trade's role.
     */
    public void startCloseTradeTimeout(MuSigTrade trade, MuSigTradeEvent event) {
        checkArgument(trade.isBuyer() ? event instanceof BuyersCloseTradeTimeoutEvent
                : event instanceof SellersCloseTradeTimeoutEvent, "The close timeout event does not match the role");
        trade.markCloseTradeTimeoutStarted(System.currentTimeMillis());
        armCloseTradeTimeout(trade);
    }

    public void stopCloseTradeTimeout(MuSigTrade trade) {
        Optional.ofNullable(closeTradeTimeoutSchedulerByTradeId.remove(trade.getId())).ifPresent(Scheduler::stop);
    }

    @VisibleForTesting
    boolean hasCloseTradeTimeout(String tradeId) {
        return closeTradeTimeoutSchedulerByTradeId.containsKey(tradeId);
    }

    // A failed call gives no status: the seller then closes alone, its only own exit
    private Optional<MuSigDaemonTradeStatus> findDaemonTradeStatusForSellersClose(String tradeId) {
        try {
            return requestDaemonTradeStatus(tradeId);
        } catch (RuntimeException e) {
            log.warn("GetTradeStatus for the close timeout of trade {} failed: {}. The seller closes alone.", tradeId,
                    e.getClass().getSimpleName());
            return Optional.empty();
        }
    }

    // From swapDueTip on the daemon sends the seller's Swap Tx itself, at a tip derived from the timelocks (ADR-0002
    // D4), so the seller waits for it while that tip is ahead of the last snapshot. Every other case falls back to the
    // seller's own keyless close: no obligation or no chain engine (0), a daemon not synced yet, no snapshot of this
    // run, a tip older than SWAP_DUE_SNAPSHOT_STALE_AFTER (a stalled stream would make the wait endless), a due
    // tip which passed, no status
    @VisibleForTesting
    static boolean waitsForTheDaemonsSwapTx(MuSigTrade trade,
                                            Optional<MuSigDaemonTradeStatus> status,
                                            Optional<Long> snapshotDate,
                                            long now) {
        boolean freshSnapshot = isFreshSnapshot(snapshotDate, now);
        Optional<MuSigDepositTxStatus> snapshot = Optional.ofNullable(trade.depositTxStatusObservable().get())
                .filter(last -> freshSnapshot);
        return status.filter(value -> !value.isClosed() && value.swapDueTip() > 0)
                .filter(value -> snapshot.filter(last -> last.tipHeight() < value.swapDueTip()).isPresent())
                .isPresent();
    }

    private static boolean isWaitingForClosure(MuSigTrade trade) {
        return MuSigDaemonClosure.isWaitingForClosure(trade.getTradeState(), trade.isBuyer());
    }

    // A stored trade which waits for the closure gets its timeout again after a restart
    private void armCloseTradeTimeoutOfStoredTrade(MuSigTrade trade) {
        if (isWaitingForClosure(trade) && trade.getCloseTradeTimeoutStartDate().isPresent()
                && !hasCloseTradeTimeout(trade.getId())) {
            armCloseTradeTimeout(trade);
        }
    }

    private void armCloseTradeTimeout(MuSigTrade trade) {
        long start = trade.getCloseTradeTimeoutStartDate().orElseGet(System::currentTimeMillis);
        long remaining = Math.max(0, start + CLOSE_TRADE_TIMEOUT.toMillis() - System.currentTimeMillis());
        scheduleCloseTradeTimeout(trade, Duration.ofMillis(remaining));
    }

    private void scheduleCloseTradeTimeout(MuSigTrade trade, Duration delay) {
        String tradeId = trade.getId();
        AtomicReference<Scheduler> self = new AtomicReference<>();
        Scheduler scheduler = Scheduler.run(() -> {
                    if (closeTradeTimeoutSchedulerByTradeId.remove(tradeId, self.get()) && executor != null) {
                        submitTradeTaskOrResubmit(tradeId, () -> onCloseTradeTimeout(trade));
                    }
                })
                .host(this)
                .runnableName("closeTradeTimeout")
                .after(delay.toMillis());
        self.set(scheduler);
        Optional.ofNullable(closeTradeTimeoutSchedulerByTradeId.put(tradeId, scheduler)).ifPresent(Scheduler::stop);
    }

    /**
     * The seller force-closes with its SwapTx. The buyer cannot close alone: musigd's chain watch closes the buyer's
     * trade from the seller's SwapTx on the chain (ADR-0005 D1), so the buyer asks musigd and moves to the forced
     * closure only once musigd reports it. Until then, and while the daemon or trading is not available, the check
     * runs again after CLOSE_TRADE_RECHECK.
     */
    @VisibleForTesting
    void onCloseTradeTimeout(MuSigTrade trade) {
        String tradeId = trade.getId();
        if (!isWaitingForClosure(trade)) {
            return;
        }
        Optional<MuSigProtocol> protocol = findProtocol(tradeId);
        if (protocol.isEmpty()) {
            return;
        }
        try {
            verifyTradingAllowed();
            if (trade.isBuyer()) {
                Optional<MuSigDaemonTradeStatus> status = requestDaemonTradeStatus(tradeId);
                status.ifPresent(trade::setDaemonTradeStatus);
                boolean closedFromSwapTx = status.filter(MuSigDaemonTradeStatus::isForceClosed).isPresent();
                boolean onTheWarningPath = status.filter(MuSigDaemonTradeStatus::isOnTheWarningPath).isPresent();
                status.filter(value -> value.isClosed() && !value.isForceClosed() && !value.isOnTheWarningPath())
                        .ifPresent(value -> log.warn("musigd closed trade {} as {}, which the buyer's close timeout "
                                + "does not handle. The trade keeps its state.", tradeId, value.state()));
                // The trade follows the Warning path, whose handler ends the close timeout (warning-path.md)
                if (onTheWarningPath && followTheWarningPath(protocol.get(), status.get())) {
                    return;
                }
                trade.setCloseTradeDelayed(!closedFromSwapTx && !onTheWarningPath);
                if (!closedFromSwapTx) {
                    log.warn("The close timeout of trade {} passed, but musigd has not closed the trade from the " +
                            "seller's SwapTx yet. We check again in {} min.", tradeId, CLOSE_TRADE_RECHECK.toMinutes());
                    scheduleCloseTradeTimeout(trade, CLOSE_TRADE_RECHECK);
                    return;
                }
                protocol.get().handle(new BuyersCloseTradeTimeoutEvent());
            } else {
                Optional<MuSigDaemonTradeStatus> status = findDaemonTradeStatusForSellersClose(tradeId);
                status.ifPresent(trade::setDaemonTradeStatus);
                if (status.filter(MuSigDaemonTradeStatus::isOnTheWarningPath).isPresent()) {
                    if (followTheWarningPath(protocol.get(), status.get())) {
                        return;
                    }
                    log.warn("musigd reports trade {} as {}, which the trade cannot follow now. We check again in {} "
                            + "min.", tradeId, status.get().state(), CLOSE_TRADE_RECHECK.toMinutes());
                    scheduleCloseTradeTimeout(trade, CLOSE_TRADE_RECHECK);
                    return;
                }
                if (waitsForTheDaemonsSwapTx(trade, status, findSnapshotDate(tradeId),
                        clock.getAsLong())) {
                    log.info("musigd sends the Swap Tx of trade {} itself from block {} on. We check again in {} min.",
                            tradeId, status.get().swapDueTip(), CLOSE_TRADE_RECHECK.toMinutes());
                    scheduleCloseTradeTimeout(trade, CLOSE_TRADE_RECHECK);
                    return;
                }
                protocol.get().handle(new SellersCloseTradeTimeoutEvent());
            }
        } catch (TradeRestrictedException | MusigdException e) {
            log.warn("The close timeout of trade {} cannot be handled now: {}. We check again in {} min.", tradeId,
                    e.getMessage(), CLOSE_TRADE_RECHECK.toMinutes());
            scheduleCloseTradeTimeout(trade, CLOSE_TRADE_RECHECK);
        } catch (RuntimeException e) {
            // The timer of this run is gone, so without a new one the check would stop until the next start
            log.error("The close timeout of trade {} failed. We check again in {} min.", tradeId,
                    CLOSE_TRADE_RECHECK.toMinutes(), e);
            scheduleCloseTradeTimeout(trade, CLOSE_TRADE_RECHECK);
        }
    }

    /**
     * Reads the closure of a closed trade which the user has not moved to the history yet again from musigd, which can
     * replace it from the chain (ADR-0004 D6, warning-path.md rule 11). A closed trade has no chain stream, so besides
     * the resume only this read sees a replacement while the application runs: the trade screen asks for it when it
     * shows the closed trade and before the archive confirmation, so that the confirmation and the reduced record of
     * the history take a replacing closure. It runs in a task of the trade. The future completes after the read, also
     * when the read failed (logged, the closure stays as it is) and at once for a trade whose closure cannot change.
     */
    public CompletableFuture<Void> rereadClosureOfClosedTrade(MuSigTrade trade) {
        Optional<MuSigProtocol> protocol = findProtocol(trade.getId());
        if (protocol.isEmpty() || !MuSigDaemonClosure.mayChangeClosure(trade.getTradeState())) {
            return CompletableFuture.completedFuture(null);
        }
        CompletableFuture<Void> read = new CompletableFuture<>();
        try {
            submitTradeTask(trade.getId(), () -> {
                try {
                    readClosureOfClosedTrade(protocol.get());
                } finally {
                    read.complete(null);
                }
            });
        } catch (RuntimeException e) {
            log.warn("The closure of trade {} is not read again: {}", trade.getId(), e.getClass().getSimpleName());
            read.complete(null);
        }
        return read;
    }

    // Runs in a task of the trade, outside of the monitor. A closed trade takes no event (Fsm.handle), so the replaced
    // closure is kept beside its state (MuSigTrade.getClosureState). Returns the status which it read, empty when the
    // read failed, musigd does not know the trade or the user closed the trade during the read
    private Optional<MuSigDaemonTradeStatus> readClosureOfClosedTrade(MuSigProtocol protocol) {
        MuSigTrade trade = protocol.getTrade();
        Optional<MuSigDaemonTradeStatus> status;
        try {
            status = requestDaemonTradeStatus(trade.getId());
        } catch (RuntimeException e) {
            log.warn("GetTradeStatus for the closed trade {} failed: {}. The next start, the next view of the trade "
                    + "or the next run of the account data removal asks again.", trade.getId(),
                    e.getClass().getSimpleName());
            return Optional.empty();
        }
        if (status.isEmpty()) {
            return status;
        }
        MuSigDaemonTradeStatus known = status.get();
        synchronized (protocol) {
            if (tradeProtocolById.get(trade.getId()) != protocol) {
                // The user closed the trade during the read; the closed trade keeps the closure which the user saw.
                // The log is then the only trace on this node of a closure which the chain replaced.
                MuSigDaemonClosure.findChangedClosure(trade.getTradeState(), trade.isBuyer(), known)
                        .filter(closure -> !Optional.of(closure).equals(trade.findWarningPathClosure()))
                        .ifPresent(closure -> log.warn("musigd replaced the closure {} of the closed trade {} with {} "
                                        + "from the chain after the close; the closed trade keeps its closure",
                                trade.getTradeState(), trade.getId(), closure));
                return Optional.empty();
            }
            trade.setDaemonTradeStatus(known);
            Optional<MuSigTradeState> closure = MuSigDaemonClosure.findChangedClosure(trade.getTradeState(),
                    trade.isBuyer(), known);
            if (closure.isPresent() && !closure.equals(trade.findWarningPathClosure())) {
                log.warn("musigd replaced the closure {} of trade {} with {} from the chain (ADR-0004 D6)",
                        trade.getTradeState(), trade.getId(), closure.get());
                trade.setWarningPathClosure(closure.get());
                persist();
            }
        }
        return status;
    }

    // Whether the trade followed the daemon on the Warning path (MuSigDaemonClosure), as the snapshot check does; the
    // alert tells the user when it cannot
    private boolean followTheWarningPath(MuSigProtocol protocol, MuSigDaemonTradeStatus status) {
        MuSigTrade trade = protocol.getTrade();
        followTheDaemonsClosure(protocol, status);
        updateWarningPathAlert(trade, status);
        return MuSigDaemonClosure.isFollowing(trade.getTradeState(), trade.findWarningPathClosure(), trade.isBuyer(),
                status);
    }

    /* --------------------------------------------------------------------- */
    // Misc
    /* --------------------------------------------------------------------- */

    /* --------------------------------------------------------------------- */
    // Kept steps (ADR-0009 R1 to R3)
    /* --------------------------------------------------------------------- */

    /**
     * A setup step calls it before its first daemon call. musigd selects the inputs of the own half deposit at
     * GetNonceShares, and SignDepositTx later signs exactly these, so the inputs must come from a wallet which has
     * completed its sync. A step which a peer message starts passes no other gate (step-failures.md rule 16).
     *
     * @throws MuSigWalletNotSyncedException if the wallet has not completed its sync; the step is kept
     */
    public void verifyWalletSyncedForSetup(MuSigTrade trade) {
        if (!walletSynced.get()) {
            throw new MuSigWalletNotSyncedException("The setup step of trade " + trade.getId()
                    + " waits until the wallet has completed its sync");
        }
    }

    /**
     * A repeated run of message C signs for the DepositTx and sends message D, which must not happen while the trader's
     * deposit inputs go into another tx (step-failures.md rule 24a). The handler calls it before its first daemon call
     * in each run, so also in one which a copy of the message starts. The daemon is asked each time, as a status which
     * the trade holds can be old, and the trade keeps the answer. Does nothing before the marker, where the daemon has
     * not signed. Called outside of the monitor of the protocol.
     *
     * @throws MusigdException       if the daemon reports a reclaim, or if it does not answer; the step is kept
     * @throws IllegalStateException if the step is not current anymore; the handler then does not call the daemon
     *                               again, and the protocol discards the step
     */
    public void verifyDepositNotReclaimed(MuSigTrade trade, MuSigStepGuard guard) {
        if (trade.getCommitPosition() != MuSigCommitPosition.MARKER_WRITTEN) {
            return;
        }
        Optional<MuSigDaemonTradeStatus> status = requestDaemonTradeStatus(trade.getId());
        if (!guard.runIfCurrent(() -> status.ifPresent(trade::setDaemonTradeStatus))) {
            throw new IllegalStateException("The deposit signing step of trade " + trade.getId() + " is not current anymore");
        }
        if (status.filter(MuSigDaemonTradeStatus::isDepositReclaimStarted).isPresent()) {
            // The reason gives the delay of the retry
            throw MusigdException.decidedByClient("GetTradeStatus",
                    MusigdReason.DEPOSIT_RECLAIMING,
                    MusigdOutcome.NOT_APPLIED_RETRYABLE,
                    Optional.of("The trade does not sign for a DepositTx whose inputs are reclaimed"),
                    null);
        }
    }

    /**
     * Writes the write-ahead marker of ADR-0009 R1 and waits until the store is on disk. A handler calls it right before
     * SignDepositTx, so from then on the trade counts as committed, also after a restart. It runs outside of the
     * monitor of the protocol and changes the trade only under it, through the guard of the step
     * (step-failures.md rule 24).
     *
     * @throws MuSigTradePersistenceException if the write failed; the handler then does not call the daemon
     * @throws MuSigWalletNotSyncedException   if the trade is not committed and the wallet has not completed its sync;
     *                                        the handler then does not call the daemon, and the step is kept
     * @throws IllegalStateException          if the step is not current anymore; the handler then does not call the
     *                                        daemon, and the protocol discards the step
     */
    public void persistDepositSigningMarker(MuSigTrade trade, MuSigStepGuard guard) {
        persistDepositSigningMarker(trade, guard, () -> {
        });
    }

    /**
     * As {@link #persistDepositSigningMarker(MuSigTrade, MuSigStepGuard)}, with data of the step which a restart needs
     * to run it again. The write-ahead runs in the guarded action which sets the marker, so the completed write of the
     * marker holds it. It does not run if the step waits for the wallet sync.
     */
    public void persistDepositSigningMarker(MuSigTrade trade, MuSigStepGuard guard, Runnable writeAhead) {
        // Set under the monitor before the write, so that a peer's error report during the write and the signing
        // finds the marker (peer-error-reports.md) and the failure policy sees the commit position of the write
        AtomicBoolean newMarker = new AtomicBoolean();
        AtomicBoolean heldForSync = new AtomicBoolean();
        if (!guard.runIfCurrent(() -> {
            // The first signature of the DepositTx is the last point before the commit at which an input which
            // an unscanned block spent can be kept out. A step which a peer message starts passes no other gate, and
            // a committed trade signs what it committed to (step-failures.md rule 16)
            if (!trade.isCommitted() && !walletSynced.get()) {
                heldForSync.set(true);
                return;
            }
            writeAhead.run();
            newMarker.set(trade.markDepositSigningStarted(System.currentTimeMillis()));
        })) {
            throw new IllegalStateException("The deposit signing step of trade " + trade.getId() + " is not current anymore");
        }
        if (heldForSync.get()) {
            throw new MuSigWalletNotSyncedException("The deposit signing step of trade " + trade.getId()
                    + " waits until the wallet has completed its sync");
        }
        try {
            persistNow(guard);
        } catch (MuSigTradePersistenceException e) {
            // Nothing signed yet, so after a failed write the trade stays before the commit point and SETUP_TTL can
            // still end it. A write which only timed out may still reach the disk, so its marker stays: memory and disk
            // then agree that the trade may be committed, and the retry writes it again. A marker of an earlier
            // attempt was written and stays, as the daemon may have signed then
            if (newMarker.get() && !e.isWriteInDoubt()) {
                AtomicBoolean peerReported = new AtomicBoolean();
                guard.runUnderMonitor(() -> {
                    trade.clearDepositSigningMarker();
                    peerReported.set(trade.hasPeersErrorReport());
                });
                if (peerReported.get()) {
                    // The peer's report arrived after the marker was set, so it was kept as one past the commit point
                    // (peer-error-reports.md). Without the marker it ends the setup, as it would have before the
                    // marker. Not a write failure, so that the policy does not retry the signing
                    IllegalStateException peerFailed = new IllegalStateException("The peer reported an error while "
                            + "the deposit signing marker of trade " + trade.getId() + " was written, and the write "
                            + "failed");
                    peerFailed.addSuppressed(e);
                    throw peerFailed;
                }
            }
            throw e;
        }
        // From the marker on the daemon may sign, and a kept signing step changes no state (deposit-confirmation.md
        // rule 4). A step which is not current anymore does not sign; its marker is on disk and stays.
        if (!guard.runIfCurrent(() -> startDepositObservation(trade))) {
            throw new IllegalStateException("The deposit signing step of trade " + trade.getId() + " is not current anymore");
        }
    }

    /**
     * Writes the trade store and waits until it is on disk. The taker's publish step calls it before PublishDepositTx,
     * in each of its runs, so that after a kill of the process the next start has the signed trade and publishes again
     * (step-failures.md rule 3). A store from before the signing has nothing from which the trade could go on. It runs
     * outside of the monitor of the protocol.
     *
     * @throws MuSigTradePersistenceException if the write failed or is in doubt; the handler then does not call the
     *                                        daemon, and the step is kept
     * @throws IllegalStateException          if the step is not current anymore; the handler then does not call the
     *                                        daemon, and the protocol discards the step
     */
    public void persistBeforeDepositPublish(MuSigTrade trade, MuSigStepGuard guard) {
        persistNow(guard);
        if (!guard.runIfCurrent(() -> {
        })) {
            throw new IllegalStateException("The publish step of trade " + trade.getId() + " is not current anymore");
        }
    }

    // A completed write, with its own bounded wait and failure (ADR-0009 D4 "bisq2 durability"). The copy of the store
    // is shallow: taken under the monitor of the trade, it fixes which trades the store holds, and the write serializes
    // the live trades later, outside of the monitor, so it can contain a later change of the trade. The write is
    // correct for the marker because the marker is set before the copy and cleared only after a failed write, and for
    // the publish step because the state and the data of the signing are set before the step starts and do not go back.
    // The write is ordered with the writes of the client and the write at shutdown (store-write-results.md, "Trade
    // stores"). Its lock is taken under the monitor of the trade, in the same order as a persist() under that monitor;
    // the reverse order could deadlock against such a call.
    private void persistNow(MuSigStepGuard guard) {
        try {
            AtomicReference<CompletableFuture<MuSigTradeStore>> write = new AtomicReference<>();
            guard.runUnderMonitor(() -> write.set(persistOrdered()));
            write.get().get(COMPLETED_WRITE_TIMEOUT.toMillis(), TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new MuSigTradePersistenceException("Waiting for the write of the trade store was interrupted", e, true);
        } catch (TimeoutException e) {
            throw new MuSigTradePersistenceException("Writing the trade store timed out", e, true);
        } catch (ExecutionException | RuntimeException e) {
            throw new MuSigTradePersistenceException("Writing the trade store failed", withoutValuesOfTheStore(e));
        }
        persist();
    }

    // The failed step is logged with its cause. Only the message of a file system error is safe to log, the one of
    // another cause can contain values of the store (store-write-results.md, "Failed writes")
    private static Throwable withoutValuesOfTheStore(Throwable writeFailure) {
        Throwable rootCause = ExceptionUtil.getRootCause(writeFailure);
        if (rootCause instanceof IOException) {
            return rootCause;
        }
        return new FailedStoreWriteException(rootCause);
    }

    // The type and the stack trace of the cause of a failed write. A class of its own, as the peer gets the message of
    // an IllegalStateException as the text of a protocol check (peer-error-reports.md rule 8)
    private static final class FailedStoreWriteException extends RuntimeException {
        private FailedStoreWriteException(Throwable cause) {
            super(cause.getClass().getName());
            setStackTrace(cause.getStackTrace());
        }
    }

    /**
     * Called by the protocol of the trade under its monitor after it kept a failed step, so it only schedules the retry.
     * An alert waits for a new daemon instance or the next start (ADR-0009 R2), except the alert of an acceptance in
     * doubt, which its reconciliation ends (step-failures.md rule 11b).
     */
    public void onStepKept(MuSigTrade trade, MuSigDaemonProblem problem) {
        String tradeId = trade.getId();
        if (problem.getDecision() == MuSigStepDecision.ALERT) {
            log.error("The step {} of trade {} cannot complete past the commit point (reason {}, outcome {}). " +
                            "The trade keeps its state and asks the trader to report it to the mediator.",
                    problem.getStep(), tradeId, problem.getReason(), problem.getOutcome());
            if (MuSigCustomPayoutEligibility.isAlertInDoubt(problem)) {
                scheduleStepRetry(tradeId, MuSigStepFailurePolicy.retryDelay(problem.getReason(),
                        problem.getAttempts()));
            } else {
                cancelStepRetry(tradeId);
            }
            return;
        }
        Duration delay = MuSigStepFailurePolicy.retryDelay(problem.getReason(), problem.getAttempts());
        log.warn("The step {} of trade {} failed (reason {}, outcome {}, attempt {}). We keep the state and {} in {} s.",
                problem.getStep(), tradeId, problem.getReason(), problem.getOutcome(), problem.getAttempts(),
                problem.getDecision() == MuSigStepDecision.RECONCILE ? "reconcile" : "retry",
                delay.toSeconds());
        scheduleStepRetry(tradeId, delay);
    }

    /**
     * Arms the retry of the kept steps of the trade with the longest delay, unless a retry is armed. For a step which
     * the protocol keeps without its own record, as the record of an acceptance in doubt holds the slot
     * (step-failures.md rule 8a): an armed retry runs the queue, which runs the step too. Under the monitor of the
     * trade.
     */
    public void armKeptStepRetryIfNone(MuSigTrade trade) {
        if (!stepRetryByTradeId.containsKey(trade.getId())) {
            scheduleStepRetry(trade.getId(), MuSigStepFailurePolicy.retryDelay(Integer.MAX_VALUE));
        }
    }

    // The timer of a kept step, the delay it was armed with and when it is due on the monotonic clock
    private record StepRetry(Scheduler scheduler, Duration delay, long dueNanos) {
    }

    private void scheduleStepRetry(String tradeId, Duration delay) {
        AtomicReference<StepRetry> self = new AtomicReference<>();
        Scheduler scheduler = Scheduler.run(() -> {
                    stepRetryByTradeId.remove(tradeId, self.get());
                    if (executor != null) {
                        findProtocol(tradeId).ifPresent(protocol -> submitTradeTaskOrResubmit(tradeId,
                                () -> retryKeptStep(protocol)));
                    }
                })
                .host(this)
                .runnableName("retryKeptStep")
                .after(delay.toMillis());
        StepRetry retry = new StepRetry(scheduler, delay, nanoClock.getAsLong() + delay.toNanos());
        self.set(retry);
        Optional.ofNullable(stepRetryByTradeId.put(tradeId, retry)).ifPresent(old -> old.scheduler().stop());
    }

    // By the time the armed retry is due, not by its delay: a long retry which is due soon stays
    private void armStepRetryUnlessSooner(String tradeId, Duration delay) {
        StepRetry armed = stepRetryByTradeId.get(tradeId);
        if (armed == null || armed.dueNanos() - (nanoClock.getAsLong() + delay.toNanos()) > 0) {
            scheduleStepRetry(tradeId, delay);
        }
    }

    @VisibleForTesting
    boolean hasStepRetry(String tradeId) {
        return stepRetryByTradeId.containsKey(tradeId);
    }

    @VisibleForTesting
    Optional<Duration> findStepRetryDelay(String tradeId) {
        return Optional.ofNullable(stepRetryByTradeId.get(tradeId)).map(StepRetry::delay);
    }

    /**
     * Ends the kept step of the trade, which the user withdrew (an acceptance of a mediation result which the user
     * rejected then) or which can no longer complete (the trade followed the Warning path, or no state of the role
     * takes the message). Under the monitor of the trade. A kept payment step also leaves the event queue, as no later
     * state takes its event; the queued message of a kept peer step stays, as its data can still be used.
     */
    public void cancelKeptStep(MuSigTrade trade) {
        trade.findDaemonProblem()
                .flatMap(problem -> KEPT_PAYMENT_STEP_EVENTS.stream()
                        .filter(event -> event.getSimpleName().equals(problem.getStep()))
                        .findFirst())
                .ifPresent(event -> findProtocol(trade.getId())
                        .ifPresent(protocol -> protocol.removeQueuedEvents(event)));
        trade.clearDaemonProblem();
        cancelStepRetry(trade.getId());
        absentReadByTradeId.remove(trade.getId());
    }

    private void cancelStepRetry(String tradeId) {
        Optional.ofNullable(stepRetryByTradeId.remove(tradeId)).ifPresent(retry -> retry.scheduler().stop());
    }

    // The resume of a trade without a kept step compares it with the daemon's status first (step-failures.md rule 13)
    private void resumeTrade(MuSigProtocol protocol) {
        // The sweep or the start can have ended the trade after this task was submitted
        if (protocol.getTrade().getTradeState().isFinalState()) {
            return;
        }
        if (protocol.getTrade().findDaemonProblem().isEmpty()) {
            if (isDaemonReady() && !checkDaemonTradeStatus(protocol)) {
                return;
            }
        } else if (!followTheWarningPathBeforeTheKeptStep(protocol)) {
            return;
        }
        // The maker's account data of the confirmation can have been lost before the network took it, which only a
        // new run of the app repairs, or held back by a restriction; the network layer resends a send which failed
        // (deposit-confirmation.md rule 8a)
        resendMakersAccountPayloadOnce(protocol, false);
        runKeptStep(protocol);
    }

    // The retry timer reaches the kept step without the resume, so a kept payment step follows the Warning path first
    // here too. A step which waits for the follow takes the timer again, as the timer removed itself
    private void retryKeptStep(MuSigProtocol protocol) {
        if (followTheWarningPathBeforeTheKeptStep(protocol)) {
            runKeptStep(protocol);
        } else {
            String tradeId = protocol.getTrade().getId();
            protocol.getTrade().findDaemonProblem().ifPresent(problem -> armStepRetryUnlessSooner(tradeId,
                    MuSigStepFailurePolicy.retryDelay(Integer.MAX_VALUE)));
        }
    }

    // A kept step cannot complete on the Warning path (warning-path.md rule 7). A resume during the run, after a
    // restart of musigd or at the lift of a restriction, and the retry timer run a kept step with its queued event, so a
    // kept payment step would call musigd for a payment of a trade which ends on the chain, and fail. After a restart of the app the step
    // has only its record, which stays until a snapshot follows. A daemon on the Warning path is followed first, which
    // ends the step and its record (step-failures.md rule 13). The other kept steps make no status call of their own
    // here: in a Warning state musigd refuses them or they belong to the Warning path, and a step kept for RECONCILE
    // reads the status in its reconciliation. Returns false if the trade cannot follow: the step then waits, and the
    // alert of the Warning path tells the user. A restriction which holds the follow back holds the step back too, as
    // a restriction can end before the step runs; the retry stays armed and the end of the restriction resumes the trade
    @VisibleForTesting
    boolean followTheWarningPathBeforeTheKeptStep(MuSigProtocol protocol) {
        MuSigTrade trade = protocol.getTrade();
        boolean keptPaymentStep = trade.findDaemonProblem()
                .map(MuSigDaemonProblem::getStep)
                .filter(step -> KEPT_PAYMENT_STEP_EVENTS.stream()
                        .anyMatch(event -> event.getSimpleName().equals(step)))
                .isPresent();
        if (!keptPaymentStep || !isDaemonReady()) {
            return true;
        }
        Optional<MuSigDaemonTradeStatus> status;
        try {
            status = requestDaemonTradeStatus(trade.getId());
        } catch (RuntimeException e) {
            log.warn("GetTradeStatus for trade {} before its kept payment step failed. We go on without it: {}",
                    trade.getId(), e.getClass().getSimpleName());
            return true;
        }
        Optional<MuSigDaemonTradeStatus> onTheWarningPath = status.filter(MuSigDaemonTradeStatus::isOnTheWarningPath);
        if (onTheWarningPath.isEmpty()) {
            return true;
        }
        trade.setDaemonTradeStatus(onTheWarningPath.get());
        return followTheWarningPath(protocol, onTheWarningPath.get());
    }

    /**
     * The maker's confirmation calls it once it handed its account data to the network, so that the confirmed
     * snapshots of this run send no copy (deposit-confirmation.md rule 8a).
     */
    public void onMakersAccountPayloadSentAtConfirmation(String tradeId) {
        makersAccountPayloadSentAtConfirmationTradeIds.add(tradeId);
    }

    // In a task of the trade. The first snapshot of the run which allows a copy starts its cadence
    private void resendTakersDepositMessageIfDue(MuSigProtocol protocol) {
        String tradeId = protocol.getTrade().getId();
        if (!protocol.isTakersDepositMessageResendable()) {
            return;
        }
        long now = clock.getAsLong();
        MuSigTakersDepositMessageCopies copies = takersDepositMessageCopiesByTradeId.computeIfAbsent(tradeId,
                id -> new MuSigTakersDepositMessageCopies(now));
        // retireTrade removes the protocol before the record, so a record put after it is removed here
        if (tradeProtocolById.get(tradeId) != protocol) {
            takersDepositMessageCopiesByTradeId.remove(tradeId, copies);
            return;
        }
        if (copies.isDue(now) && protocol.resendTakersDepositMessage()) {
            copies.onCopyTried(now);
        }
    }

    // After the task of a message, or after a kept step, whose tail runs outside of the lane once its daemon calls
    // released it. The taker's message which a maker past its confirmation stored releases the maker's own data under
    // rule 8a at once instead of at the next confirmed snapshot, unless the confirmation of this run sent it
    // (deposit-confirmation.md rule 8b). A copy stores nothing, so it sends nothing
    private void sendMakersAccountPayloadAfterLateStore(MuSigProtocol protocol, boolean hadPeersAccountPayload) {
        MuSigTrade trade = protocol.getTrade();
        if (!hadPeersAccountPayload
                && trade.isMaker()
                && trade.getTradeState().isAfterDepositConfirmation()
                && trade.getPeer().getAccountPayload().isPresent()) {
            resendMakersAccountPayloadOnce(protocol, true);
        }
    }

    // A resume, the snapshots of a run and the tail of a kept step, which runs beside the tasks of the trade, send at
    // most one copy: the checks of both records, the send and its record are one step under the monitor of the
    // protocol. The confirmation sends and records under the same monitor, also in the run of the queue of a kept step
    // outside of the lane. unlessSentAtConfirmation: no copy when the confirmation of this run sent the data
    private void resendMakersAccountPayloadOnce(MuSigProtocol protocol, boolean unlessSentAtConfirmation) {
        String tradeId = protocol.getTrade().getId();
        synchronized (protocol) {
            if (unlessSentAtConfirmation && makersAccountPayloadSentAtConfirmationTradeIds.contains(tradeId)) {
                return;
            }
            if (!makersAccountPayloadResentTradeIds.contains(tradeId) && protocol.resendMakersAccountPayload()) {
                makersAccountPayloadResentTradeIds.add(tradeId);
            }
        }
    }

    // Whether a record of the account data copies of this run holds the trade
    @VisibleForTesting
    boolean hasAccountDataCopyRecord(String tradeId) {
        return makersAccountPayloadResentTradeIds.contains(tradeId)
                || makersAccountPayloadSentAtConfirmationTradeIds.contains(tradeId)
                || takersDepositMessageCopiesByTradeId.containsKey(tradeId);
    }

    // Returns whether the trade goes on. Called outside of the monitor of the trade
    private boolean checkDaemonTradeStatus(MuSigProtocol protocol) {
        MuSigTrade trade = protocol.getTrade();
        String tradeId = trade.getId();
        MuSigTradeState stateOfStatus;
        MuSigCommitPosition positionOfStatus;
        synchronized (protocol) {
            stateOfStatus = trade.getTradeState();
            positionOfStatus = trade.getCommitPosition();
        }
        Optional<MuSigDaemonTradeStatus> status;
        try {
            status = requestDaemonTradeStatus(tradeId);
        } catch (RuntimeException e) {
            log.warn("GetTradeStatus for trade {} failed at its resume. We go on without it: {}", tradeId,
                    e.getClass().getSimpleName());
            return true;
        }
        synchronized (protocol) {
            protocol.awaitNoStepInFlight();
            if (trade.getTradeState().isFinalState() || trade.findDaemonProblem().isPresent()) {
                return true;
            }
            // A step which ran meanwhile changed the trade, so the status belongs to an older state. The marker moves
            // the commit position without a new state
            if (trade.getTradeState() != stateOfStatus || trade.getCommitPosition() != positionOfStatus) {
                log.info("Trade {} went on while its daemon status was requested. We go on without the status.",
                        tradeId);
                return true;
            }
            String statusText = status.map(MuSigDaemonTradeStatus::toString).orElse("TRADE_NOT_FOUND");
            MuSigStepDecision decision = MuSigStepFailurePolicy.decideOnResume(trade.getCommitPosition(), status);
            // Kept with the alert, so that the screen tells the Warning path from another daemon problem
            status.ifPresent(trade::setDaemonTradeStatus);
            trade.setDaemonStatusAlert(decision == MuSigStepDecision.ALERT);
            switch (decision) {
                case FAIL -> {
                    log.info("musigd ended the setup of trade {} ({}), which we end too", tradeId, statusText);
                    protocol.failAfterReconciliation("musigd reported trade status " + statusText + " at the resume");
                    return false;
                }
                case ALERT -> {
                    log.error("musigd reports trade {} as {}. The trade keeps its state. A mediator can help with "
                            + "the funds of the trade.", tradeId, statusText);
                    status.ifPresent(value -> followTheDaemonsClosure(protocol, value));
                    status.ifPresent(value -> updateWarningPathAlert(trade, value));
                    return true;
                }
                default -> {
                    // A closure which the daemon reached while the trade was not running, as no snapshot follows it
                    status.ifPresent(value -> followTheDaemonsClosure(protocol, value));
                    status.ifPresent(value -> updateWarningPathAlert(trade, value));
                    return true;
                }
            }
        }
    }

    /**
     * Runs a kept step again, outside of the monitor of the trade (ADR-0009 R3). A step whose outcome is in doubt is
     * reconciled with the daemon's trade status first, which can also end the setup or raise the alert.
     */
    @VisibleForTesting
    void runKeptStep(MuSigProtocol protocol) {
        MuSigTrade trade = protocol.getTrade();
        String tradeId = trade.getId();
        // One read, so that the own check and the check of the maker see the same alerts
        TradeRestriction restriction = tradeRestriction;
        try {
            restriction.verifyTradingAllowed();
        } catch (TradeRestrictedException e) {
            log.warn("We do not run the kept step of trade {} as trading is currently not allowed: {}", tradeId,
                    e.getMessage());
            trade.findDaemonProblem().ifPresent(problem -> scheduleStepRetry(tradeId,
                    MuSigStepFailurePolicy.retryDelay(Integer.MAX_VALUE)));
            return;
        }
        if (endTakeOfAMakerBelowMinVersion(protocol, restriction)) {
            return;
        }
        // A daemon which is unknown or not ready would fail the step again; the trade resumes when it is ready
        if (!isDaemonReady()) {
            log.info("We do not run the kept step of trade {} as musigd is not ready for trades", tradeId);
            return;
        }
        // ADR-0002 D2: retries before the commit point end at SETUP_TTL, and those of a step refused for wallet funds
        // at UNFUNDED_SETUP_GRACE. The failure policy checks it when a step fails; a step held for the sync
        // does not fail again, so the retry checks it too and does not let the step sign for a peer which ended its
        // side
        if (endExpiredSetup(protocol)) {
            return;
        }
        // As in resumeTrades: the retry timer reaches this without the resume, and the end of the sync resumes the
        // setup, which runs the kept step then (step-failures.md rule 16). The timer stays armed, so that a setup
        // still ends at SETUP_TTL during a long sync
        if (!trade.isCommitted() && !walletSynced.get()) {
            log.info("We do not run the kept step of trade {} as the wallet has not completed its sync", tradeId);
            trade.findDaemonProblem().ifPresent(problem -> scheduleStepRetry(tradeId,
                    MuSigStepFailurePolicy.retryDelay(Integer.MAX_VALUE)));
            return;
        }
        Optional<MuSigDaemonProblem> problemToReconcile = trade.findDaemonProblem()
                .filter(problem -> problem.getDecision() == MuSigStepDecision.RECONCILE
                        || MuSigCustomPayoutEligibility.isAlertInDoubt(problem));
        if (problemToReconcile.isPresent() && !reconcileKeptStep(protocol, problemToReconcile.get())) {
            return;
        }
        // The pending messages of the trade wait for the next message of the peer, as before (rule 1 of
        // docs/specifications/trade/pending-trade-messages.md). The restrictions are checked again under the monitor:
        // a halt can begin after the check at the start of this method
        boolean hadPeersAccountPayload = trade.getPeer().getAccountPayload().isPresent();
        protocol.continueTrade(this::isTradeRestricted);
        // The step runs its daemon calls outside of the lane, so the resend task of a snapshot can run before its run
        // of the queue stored the taker's message
        sendMakersAccountPayloadAfterLateStore(protocol, hadPeersAccountPayload);
    }

    // The periodic sweep. A release whose retries ran out waits for a resume (musigd-client.md rule 34); the sweep
    // also resumes it, so that its wait is bounded by the interval of the sweep while musigd stays up
    @VisibleForTesting
    void sweepSetups() {
        sweepExpiredSetups();
        resumeSetupReleases();
    }

    private void resumeSetupReleases() {
        MuSigSetupRelease release = setupRelease;
        if (release != null && isDaemonReady()) {
            release.resume();
        }
    }

    /**
     * Ends each setup which has not reached the commit point within SETUP_TTL (mu-sig-pending-setups.md rule 5). The
     * selection reads without a lock; the lane task of each selected trade checks again under the monitor of its
     * protocol. The end signs nothing and selects no coin, so no wallet sync, daemon readiness or trade restriction
     * holds it back. A rejected lane task is left to the next sweep, as the trade stays selected.
     *
     * @return the IDs of the trades whose lane task was submitted
     */
    @VisibleForTesting
    Set<String> sweepExpiredSetups() {
        long now = clock.getAsLong();
        Set<String> submitted = new HashSet<>();
        List.copyOf(tradeProtocolById.values()).forEach(protocol -> {
            MuSigTrade trade = protocol.getTrade();
            if (!MuSigSetupExpiry.isCandidate(trade, expiryStart(trade), now)) {
                return;
            }
            try {
                submitTradeTask(trade.getId(), () -> endExpiredSetup(protocol));
                submitted.add(trade.getId());
            } catch (RejectedExecutionException | IllegalStateException e) {
                log.warn("The end of the expired setup of trade {} waits for the next sweep: {}", trade.getId(),
                        e.getMessage());
            }
        });
        return submitted;
    }

    // Only at the start: in a running service a new trade waits in INIT for its first step
    private void endStoredSetupsWhichLostTheirFirstStep() {
        tradeProtocolById.values().stream()
                .filter(protocol -> MuSigSetupExpiry.hasLostItsFirstSetupStep(protocol.getTrade()))
                .forEach(protocol -> submitTradeTaskOrResubmit(protocol.getTrade().getId(), () -> {
                    if (MuSigSetupExpiry.endIfFirstSetupStepLost(protocol)) {
                        pendingTradeMessages.removeMessagesOfTrade(protocol.getTrade().getId());
                    }
                }));
    }

    // Under the monitor of the protocol after the step in flight, so that a marker which that step writes is seen
    private boolean endExpiredSetup(MuSigProtocol protocol) {
        MuSigTrade trade = protocol.getTrade();
        if (!MuSigSetupExpiry.endIfExpired(protocol, expiryStart(trade), clock.getAsLong())) {
            return false;
        }
        // No protocol ever takes them: the trade is final
        pendingTradeMessages.removeMessagesOfTrade(trade.getId());
        return true;
    }

    // trade-restrictions.md rule 3a: a minimum version which came after the take refuses a maker below it before the
    // kept take offer step sends the take offer request, which the maker's node would drop. A taker in INIT has not
    // sent it yet. The end is that of any setup before the commit point, so the release of its coins follows
    private boolean endTakeOfAMakerBelowMinVersion(MuSigProtocol protocol, TradeRestriction restriction) {
        MuSigTrade trade = protocol.getTrade();
        if (!trade.isTaker() || trade.getTradeState() != MuSigTradeState.INIT) {
            return false;
        }
        MuSigOffer offer = trade.getOffer();
        try {
            restriction.verifyMakerMeetsMinVersion(offer,
                    userProfileService.findUserProfile(offer.getMakersUserProfileId()));
            return false;
        } catch (TradeRestrictedException refusal) {
            synchronized (protocol) {
                protocol.awaitNoStepInFlight();
                if (trade.getTradeState() != MuSigTradeState.INIT) {
                    return false;
                }
                log.info("We end the setup of trade {} before its take offer request: {}", trade.getId(),
                        refusal.getMessage());
                // No failure of its own without a proto change: the maker runs a version which cannot trade with us
                protocol.failAfterReconciliation(refusal.getMessage(), new TradeProtocolException(refusal.getMessage(),
                        TradeProtocolFailure.PROTOCOL_VERSION_MISMATCH));
            }
            pendingTradeMessages.removeMessagesOfTrade(trade.getId());
            return true;
        }
    }

    private long expiryStart(MuSigTrade trade) {
        return MuSigSetupExpiry.expiryStart(trade, Optional.ofNullable(setupAdmissionDateByTradeId.get(trade.getId())),
                startDate);
    }

    // Returns whether the step is to run again
    private boolean reconcileKeptStep(MuSigProtocol protocol, MuSigDaemonProblem problem) {
        MuSigTrade trade = protocol.getTrade();
        String tradeId = trade.getId();
        boolean isAcceptance = isAcceptance(problem);
        long acceptanceRunsBeforeSend = 0;
        boolean acceptancePendingBeforeSend = false;
        if (isAcceptance) {
            synchronized (protocol) {
                if (trade.getTradeState().isFinalState()) {
                    return false;
                }
                if (!trade.findDaemonProblem().filter(problem::equals).isPresent()) {
                    return true;
                }
                // Uses no daemon fact, so neither a daemon which cannot answer nor an unsettled row holds a record
                // which nothing needs any more (step-failures.md rule 11c)
                if (MuSigAcceptanceDoubt.isImpossibleForGood(trade)) {
                    releaseAcceptanceInDoubt(trade, "it can no longer be signed");
                    return true;
                }
                acceptanceRunsBeforeSend = protocol.getMediationResultAcceptanceRuns();
                acceptancePendingBeforeSend = protocol.isMediationResultAcceptancePending();
            }
        }
        long sentNanos = nanoClock.getAsLong();
        Optional<MuSigDaemonTradeStatus> status;
        try {
            status = requestDaemonTradeStatus(tradeId);
        } catch (RuntimeException e) {
            log.warn("GetTradeStatus for trade {} failed. We reconcile the kept step later: {}", tradeId,
                    e.getClass().getSimpleName());
            // The attempts do not grow here, so an acceptance in doubt, which holds the rejection until the status
            // answers, asks once per minute and not at the first step of the backoff
            scheduleStepRetry(tradeId, isAcceptance
                    ? MuSigStepFailurePolicy.retryDelay(Integer.MAX_VALUE)
                    : MuSigStepFailurePolicy.retryDelay(problem.getAttempts()));
            return false;
        }
        long answeredNanos = nanoClock.getAsLong();
        synchronized (protocol) {
            protocol.awaitNoStepInFlight();
            if (trade.getTradeState().isFinalState()) {
                // It ended meanwhile and keeps its record, so nothing is left to reconcile
                return false;
            }
            if (!trade.findDaemonProblem().filter(problem::equals).isPresent()) {
                // The trade went on meanwhile, so the status belongs to an older step
                return true;
            }
            // As at the resume: a custom payout which the status reports holds the rejection and is replayed in this
            // pass (fireAutomaticStep), and the rerun skips its preview
            status.ifPresent(trade::setDaemonTradeStatus);
            MuSigStepDecision decision = MuSigStepFailurePolicy.decideAfterStatus(trade.getCommitPosition(),
                    status,
                    problem.getOutcome() == MusigdOutcome.NOT_APPLIED_PERMANENT);
            boolean isSetup = status.map(MuSigDaemonTradeStatus::status)
                    .filter(MuSigDaemonTradeStatus.Status.SETUP::equals)
                    .isPresent();
            boolean abortDecides = decision == MuSigStepDecision.FAIL
                    && isSetup
                    && trade.getCommitPosition() == MuSigCommitPosition.MARKER_WRITTEN;
            log.info("Reconciled the kept step {} of trade {} with daemon status {}: {}", problem.getStep(), tradeId,
                    status.map(MuSigDaemonTradeStatus::status).map(Enum::name).orElse("TRADE_NOT_FOUND"),
                    abortDecides ? "the trade waits for the abort of its setup" : decision);
            if (abortDecides) {
                // Another call of the step can still wait in musigd and commit, so the status is no word. The record
                // and the timer come first, so that they do not depend on the answer of the abort
                MuSigDaemonProblem waiting = problem.withAnotherAttempt(System.currentTimeMillis());
                trade.setDaemonProblem(waiting);
                persist();
                scheduleStepRetry(tradeId, MuSigStepFailurePolicy.retryDelay(waiting.getAttempts()));
                abortSetupAtTheMarker(tradeId, problem.getStep());
                return false;
            }
            switch (decision) {
                case FAIL -> {
                    protocol.failAfterReconciliation("musigd reported trade status " +
                            status.map(MuSigDaemonTradeStatus::status).map(Enum::name).orElse("TRADE_NOT_FOUND") +
                            " for the kept step " + problem.getStep());
                    return false;
                }
                case ALERT -> {
                    // For the acceptance the daemon has not signed in a form which the trade can ever use: it does
                    // not know the trade, cannot load it, aborted it or refused the step. Its alert does not hold the
                    // rejection, which is the way to an agent (MuSigCustomPayoutEligibility.isAlertInDoubt)
                    MuSigDaemonProblem alert = isAcceptance
                            ? problem.withDecisionAndOutcome(MuSigStepDecision.ALERT,
                            MusigdOutcome.NOT_APPLIED_PERMANENT)
                            : problem.withDecision(MuSigStepDecision.ALERT);
                    trade.setDaemonProblem(alert);
                    persist();
                    onStepKept(trade, alert);
                    return false;
                }
                default -> {
                    // decideAfterStatus gives RETRY only for a known trade. Every outcome lets the queue run, so that
                    // a step which waits behind the doubt runs in this pass
                    if (isAcceptance) {
                        decideAcceptanceInDoubt(protocol, problem, new MuSigAcceptanceDoubt.Read(status.orElseThrow(),
                                sentNanos, answeredNanos, acceptanceRunsBeforeSend, acceptancePendingBeforeSend));
                    }
                    return true;
                }
            }
        }
    }

    // Under the monitor of the trade, with the record still the one the read reconciled (step-failures.md rule 11c)
    private void decideAcceptanceInDoubt(MuSigProtocol protocol,
                                         MuSigDaemonProblem record,
                                         MuSigAcceptanceDoubt.Read read) {
        MuSigTrade trade = protocol.getTrade();
        String tradeId = trade.getId();
        // The status was stored before. A payout which no replay can record is the one signature musigd holds, so
        // nothing is in doubt and the rejection is the way on; the replay of it in this pass leaves an alert only
        MuSigDaemonTradeStatus.Status readStatus = read.status().status();
        boolean isRead = readStatus == MuSigDaemonTradeStatus.Status.LIVE
                || readStatus == MuSigDaemonTradeStatus.Status.DEGRADED;
        if (isRead && read.status().customPayout().isPresent()
                && MuSigCustomPayoutEligibility.hasUnrecordableSignature(trade)) {
            releaseAcceptanceInDoubt(trade, "musigd holds a custom payout signature which no replay can record");
            return;
        }
        MuSigAcceptanceDoubt.Decision decision = MuSigAcceptanceDoubt.decide(read,
                record,
                protocol.getMediationResultAcceptanceRuns(),
                protocol.isMediationResultAcceptancePending(),
                Optional.ofNullable(absentReadByTradeId.get(tradeId)));
        log.info("The acceptance in doubt of trade {} with daemon status {} in state {}: {}", tradeId,
                read.status().status(), read.status().state(), decision);
        if (decision == MuSigAcceptanceDoubt.Decision.KEEP && isRead && read.status().customPayout().isEmpty()
                && !read.status().isCustomPayoutSignable() && !read.status().isPastCustomPayoutSigning()) {
            // Fail closed, for example CustomPayoutSigned, which musigd sends with the payout only when it can build
            // the PSBT: nothing in such a read ends the doubt, so the wait would otherwise look like an ordinary one
            log.info("The acceptance in doubt of trade {} waits, as musigd reports state {} without a custom payout, "
                    + "from which bisq2 cannot tell whether musigd holds a signature. A later read decides.", tradeId,
                    read.status().state());
        }
        switch (decision) {
            case RELEASE -> {
                releaseAcceptanceInDoubt(trade, "musigd holds no signature of it and signs none any more");
                return;
            }
            case KEEP_AS_FIRST_ABSENT_READ -> absentReadByTradeId.put(tradeId, new MuSigAcceptanceDoubt.AbsentRead(
                    read.answeredNanos(), read.acceptanceRunsBeforeSend(), record));
            case KEEP_AND_FORGET_ABSENT_READ -> absentReadByTradeId.remove(tradeId);
            case KEEP -> {
            }
        }
        // A queued acceptance or the replay of a reported payout runs in this pass and arms its own timer if it fails.
        // Otherwise the next read comes after the longest delay, also after a restart, which lost the timer
        boolean acceptanceRunsInThisPass = protocol.isMediationResultAcceptancePending()
                || MuSigCustomPayoutEligibility.hasUnrecordedSignature(trade);
        if (!acceptanceRunsInThisPass) {
            armStepRetryUnlessSooner(tradeId, MuSigStepFailurePolicy.retryDelay(Integer.MAX_VALUE));
        }
    }

    // Under the monitor of the trade. The user may accept again or reject, and a step which waited behind the doubt
    // records its own failure again. An alert in doubt ends as RECONCILE does: its event is gone and nothing is
    // signed, so a kept record would only keep Accept off and promise a retry which nothing runs
    private void releaseAcceptanceInDoubt(MuSigTrade trade, String why) {
        log.info("We end the doubt of the acceptance of the mediation result of trade {}, as {}.", trade.getId(), why);
        cancelKeptStep(trade);
        persist();
    }

    private static boolean isAcceptance(MuSigDaemonProblem problem) {
        return problem.getStep().equals(MediationResultAcceptedEvent.class.getSimpleName());
    }

    // Asks musigd for its word on the commit point (step-failures.md rule 11a): the abort takes the locks of
    // SignDepositTx, so either that committed before, or nothing of the trade commits any more. Only OK decides
    private void abortSetupAtTheMarker(String tradeId, String refusedStep) {
        ExecutorService releaseExecutor = setupReleaseExecutor;
        if (releaseExecutor == null) {
            return;
        }
        if (!tradeIdsWithMarkerAbort.add(tradeId)) {
            log.info("The abort of the setup of trade {} still waits or runs", tradeId);
            return;
        }
        try {
            releaseExecutor.execute(() -> {
                MuSigSetupRelease.Answer answer;
                try {
                    if (!mayAbortSetupAtTheMarker(tradeId)) {
                        log.info("We do not ask musigd to abort the setup of trade {} any more. It went on, "
                                + "musigd is not ready, or trading is restricted.", tradeId);
                        return;
                    }
                    log.info("We ask musigd to abort the setup of trade {}. Only OK ends the trade.", tradeId);
                    answer = MuSigSetupRelease.abortTradeSetup(getMusigBlockingStub()
                            .withDeadlineAfter(MARKER_ABORT_DEADLINE.toMillis(), TimeUnit.MILLISECONDS), tradeId);
                } catch (RuntimeException e) {
                    // For example a client which is not initialized yet
                    log.warn("The abort of the setup of trade {} failed: {}", tradeId, e.getClass().getSimpleName());
                    return;
                } finally {
                    tradeIdsWithMarkerAbort.remove(tradeId);
                }
                switch (answer.outcome()) {
                    case RELEASED, PENDING -> submitTradeTaskOrResubmit(tradeId,
                            () -> findProtocol(tradeId).ifPresent(protocol ->
                                    failTradeWithAbortedSetup(protocol, refusedStep)));
                    case COMMITTED, RETRY, REFUSED, NOTHING_RESERVED -> log.info("musigd did not abort the setup of "
                                    + "trade {} ({}). The next reconciliation decides by its status.", tradeId,
                            answer.error().map(MusigdException::getSummary).orElse("no detail"));
                }
            });
        } catch (RejectedExecutionException e) {
            tradeIdsWithMarkerAbort.remove(tradeId);
            log.warn("The abort of the setup of trade {} waits for the next reconciliation: {}", tradeId,
                    e.getMessage());
        }
    }

    // The abort is irreversible, and it can wait behind the calls of other trades. So what the pass checked is checked
    // again right before the call. Not after the step in flight, as musigd serializes the abort with its call
    private boolean mayAbortSetupAtTheMarker(String tradeId) {
        if (!isDaemonReady() || isTradeRestricted()) {
            return false;
        }
        Optional<MuSigProtocol> protocol = findProtocol(tradeId);
        if (protocol.isEmpty()) {
            return false;
        }
        MuSigTrade trade = protocol.get().getTrade();
        synchronized (protocol.get()) {
            return !trade.getTradeState().isFinalState()
                    && trade.getCommitPosition() == MuSigCommitPosition.MARKER_WRITTEN
                    && trade.findDaemonProblem()
                    .filter(problem -> problem.getDecision() == MuSigStepDecision.RECONCILE)
                    .filter(problem -> problem.getOutcome() == MusigdOutcome.NOT_APPLIED_PERMANENT)
                    .isPresent();
        }
    }

    private void failTradeWithAbortedSetup(MuSigProtocol protocol, String refusedStep) {
        MuSigTrade trade = protocol.getTrade();
        synchronized (protocol) {
            protocol.awaitNoStepInFlight();
            if (trade.getTradeState().isFinalState()) {
                return;
            }
            MuSigCommitPosition position = trade.getCommitPosition();
            if (position != MuSigCommitPosition.MARKER_WRITTEN) {
                log.error("musigd aborted the setup of trade {}, which is not at the marker ({}) but in state {}. The "
                        + "trade keeps its state.", trade.getId(), position, trade.getTradeState());
                if (position == MuSigCommitPosition.PAST_COMMIT_POINT) {
                    // The trade is the authority on what left the node, so only the reclaim ends it. The user must not
                    // pay on it unseen, as for a status aborted at the resume (step-failures.md rule 13)
                    trade.setDaemonStatusAlert(true);
                }
                return;
            }
            protocol.failAfterReconciliation("musigd aborted the setup on our request, as it refused the step "
                    + refusedStep);
        }
    }

    /**
     * The daemon's status of the trade (GetTradeStatus), called outside of the monitor of the trade.
     *
     * @return empty if the daemon does not know the trade; UNKNOWN for a daemon without GetTradeStatus
     * @throws MusigdException if the daemon could not answer
     */
    public Optional<MuSigDaemonTradeStatus> requestDaemonTradeStatus(String tradeId) {
        try {
            return Optional.of(MuSigDaemonTradeStatus.fromProto(getMusigBlockingStub()
                    .getTradeStatus(GetTradeStatusRequest.newBuilder().setTradeId(tradeId).build())));
        } catch (StatusRuntimeException e) {
            if (e.getStatus().getCode() == Status.Code.UNIMPLEMENTED) {
                return Optional.of(MuSigDaemonTradeStatus.unknown());
            }
            MusigdException error = MusigdErrors.toMusigdException("GetTradeStatus", e, false);
            if (error.getReason() == MusigdReason.TRADE_NOT_FOUND) {
                return Optional.empty();
            }
            throw error;
        }
    }

    public Optional<MuSigProtocol> findProtocol(String id) {
        return Optional.ofNullable(tradeProtocolById.get(id));
    }

    // closeTrade removes a trade from the store, so only an open trade is found. Unlike the Bisq Easy trade store, the
    // MuSig trade store keeps no IDs of closed trades, so it cannot tell whether we ever had a trade with an ID.
    public Optional<MuSigTrade> findOpenTrade(String tradeId) {
        return persistableStore.findOpenTrade(tradeId);
    }

    // Also a closed trade: a late copy of its take offer request must not create a second trade with its ID
    private boolean isExistingTrade(String tradeId) {
        return findProtocol(tradeId).isPresent() || persistableStore.wasTradeIdUsed(tradeId);
    }

    // The store adds an open trade before its ID, so a used ID without an open trade is a closed trade, also while the
    // maker creates a trade (MuSigTradeStore.addTrade). The order of the two reads matters.
    private boolean isClosedTrade(String tradeId) {
        return persistableStore.wasTradeIdUsed(tradeId) && persistableStore.findOpenTrade(tradeId).isEmpty();
    }

    @VisibleForTesting
    boolean wasTradeIdUsed(String tradeId) {
        return persistableStore.wasTradeIdUsed(tradeId);
    }

    public boolean wasOfferAlreadyTaken(MuSigOffer muSigOffer, NetworkId takerNetworkId) {
        return getTrades().stream().anyMatch(trade ->
                trade.getOffer().getId().equals(muSigOffer.getId()) &&
                        trade.getTaker().getNetworkId().getId().equals(takerNetworkId.getId())
        );
    }

    // Taker trades share the store but never count: the bound is a maker-side admission rule. It counts on the maker's
    // admission date alone, never on the take offer date, which the taker chooses: a taker could otherwise date its
    // first take back and so open a second setup while the first still waits (mu-sig-pending-setups.md rule 4). The
    // maker's setup expires on the same admission date (MuSigSetupExpiry.expiryStart), so the sweep does not end it,
    // and free the bound, before SETUP_TTL after the admission. The bound ends then, so a setup does not lock its
    // taker out of the offer, also before the sweep has ended it
    private Optional<MuSigTrade> findPendingSetup(String offerId, String takerId) {
        long now = clock.getAsLong();
        return List.copyOf(getTrades()).stream()
                .filter(trade -> !trade.isTaker())
                .filter(trade -> trade.getOffer().getId().equals(offerId))
                .filter(trade -> trade.getTaker().getNetworkId().getId().equals(takerId))
                .filter(trade -> trade.getTradeState().isMakerSetupPhase())
                .filter(trade -> now - setupAdmissionDateByTradeId.getOrDefault(trade.getId(), startDate)
                        < MuSigStepFailurePolicy.SETUP_TTL.toMillis())
                .findAny();
    }

    @VisibleForTesting
    void setSetupAdmissionDate(String tradeId, long date) {
        setupAdmissionDateByTradeId.put(tradeId, date);
    }

    @VisibleForTesting
    Optional<Long> findSetupAdmissionDate(String tradeId) {
        return Optional.ofNullable(setupAdmissionDateByTradeId.get(tradeId));
    }

    @VisibleForTesting
    void setClock(LongSupplier clock) {
        this.clock = clock;
    }

    @VisibleForTesting
    void setNanoClock(LongSupplier nanoClock) {
        this.nanoClock = nanoClock;
    }

    // Before initialize(), which creates the release of ended setups
    @VisibleForTesting
    void setSetupReleaseRetryScheduler(BiFunction<Duration, Runnable, Runnable> scheduler) {
        this.setupReleaseRetryScheduler = scheduler;
    }

    // Before initialize(), which schedules the sweep
    @VisibleForTesting
    void setSetupExpirySweepInterval(Duration interval) {
        this.setupExpirySweepInterval = interval;
    }

    // Before initialize(), which schedules the removal of the account data of finished trades
    @VisibleForTesting
    void setAccountDataRedactionInterval(Duration interval) {
        this.accountDataRedactionInterval = interval;
    }

    @VisibleForTesting
    void setSettingChangeRedactionScheduler(BiFunction<Duration, Runnable, Runnable> scheduler) {
        this.settingChangeRedactionScheduler = scheduler;
    }

    @VisibleForTesting
    Optional<Scheduler> findSetupExpirySweepScheduler() {
        return Optional.ofNullable(setupExpirySweepScheduler);
    }

    public Collection<MuSigTrade> getTrades() {
        return persistableStore.getTrades();
    }

    public ObservableHashMap<String, MuSigTrade> getTradeById() {
        return persistableStore.getTradeById();
    }

    public MusigGrpc.MusigBlockingStub getMusigBlockingStub() {
        return musigGrpcClient.getBlockingStub();
    }

    public MusigGrpc.MusigStub getMusigAsyncStub() {
        return musigGrpcClient.getAsyncStub();
    }

    // The maker has added the salted account id to the AccountOptions.
    // We will use the payment method chosen by the taker to determine which account we had assigned to that offer.
    public Optional<Account<? extends PaymentMethod<?>, ?>> findMyAccount(MuSigTrade trade) {
        return findMyAccount(trade, trade.getOffer());
    }

    private Optional<Account<? extends PaymentMethod<?>, ?>> findMyAccount(MuSigTrade trade,
                                                                           MuSigOffer claimedOffer) {
        MuSigContract contract = trade.getContract();
        PaymentMethod<?> selectedPaymentMethod = contract.getNonBtcSidePaymentMethodSpec().getPaymentMethod();
        Set<Account<? extends PaymentMethod<?>, ?>> matchingAccounts = serviceProvider.getAccountService().getAccounts(selectedPaymentMethod);
        Set<AccountOption> accountOptions = OfferOptionUtil.findAccountOptions(claimedOffer.getOfferOptions());
        return accountOptions.stream()
                .filter(accountOption -> accountOption.getPaymentMethod().equals(selectedPaymentMethod))
                .map(AccountOption::getSaltedAccountId)
                .flatMap(saltedAccountId -> OfferOptionUtil.findAccountFromSaltedAccountId(
                        matchingAccounts, saltedAccountId, claimedOffer.getId()).stream())
                .findAny();
    }

    /* --------------------------------------------------------------------- */
    // TradeProtocol factory
    /* --------------------------------------------------------------------- */

    private Optional<MuSigProtocol> makerCreatesProtocol(MuSigContract contract,
                                                         BurningmanSnapshot burningmanSnapshot,
                                                         MuSigOffer claimedOffer,
                                                         String tradeId,
                                                         NetworkId sender,
                                                         NetworkId receiver) {
        // The handler performs its FSM-level verification after protocol creation. tradeId is the
        // validated message trade id.
        synchronized (tradeCreationLock) {
            // Serialize creation and drop a duplicate cleanly instead of racing or throwing. The
            // check runs before the identity/account lookups so a late removal also drops cleanly,
            // and before the check of newTradesAllowed, so that a duplicate is never reported to the peer.
            // Resuming a persisted INIT trade on a resend is a follow-up.
            if (isExistingTrade(tradeId)) {
                log.warn("Dropping a duplicate MuSig take offer request for an existing trade. tradeId={}",
                        StringUtils.sanitizeForLog(tradeId));
                return Optional.empty();
            }
            // The gate may have closed new trades while the request was validated (ADR-0008 D6).
            if (!newTradesAllowed) {
                throw new TradeProtocolException(
                        "The maker has rejected the take offer request because the maker accepts no new trades.",
                        TradeProtocolFailure.OFFER_NOT_AVAILABLE);
            }
            Optional<MuSigTrade> pendingSetup = findPendingSetup(claimedOffer.getId(), sender.getId());
            if (pendingSetup.isPresent()) {
                // The trade id hashes the taker-chosen take offer date, so the duplicate check
                // above cannot bound how many setups one taker opens for one offer.
                log.warn("Rejecting a take offer request: a setup for the same offer and taker is still pending. tradeId={}, pendingTradeId={}",
                        StringUtils.sanitizeForLog(tradeId), StringUtils.sanitizeForLog(pendingSetup.get().getId()));
                throw new TradeProtocolException(
                        "The maker has rejected the take offer request because your previous take of this offer is still being set up.",
                        TradeProtocolFailure.SETUP_ALREADY_PENDING);
            }
            boolean isBuyer = claimedOffer.getDirection().isBuy();
            // The maker's own identity/account can be gone while the offer is still active; reject
            // before creating partial state.
            Optional<Identity> myIdentity = identityService.findAnyIdentityByNetworkId(claimedOffer.getMakerNetworkId());
            if (myIdentity.isEmpty()) {
                log.warn("Rejecting a take offer request: no local identity backs the offer's maker. tradeId={}",
                        StringUtils.sanitizeForLog(tradeId));
                throw new TradeProtocolException("The maker can no longer take this offer.",
                        TradeProtocolFailure.OFFER_NOT_AVAILABLE);
            }
            // findAnyIdentityByNetworkId includes retired identities, but the handler needs an
            // active user identity, so require one here.
            if (serviceProvider.getUserService().getUserIdentityService().findUserIdentity(myIdentity.get().getId()).isEmpty()) {
                log.warn("Rejecting a take offer request: the offer's maker is no longer an active user identity. tradeId={}",
                        StringUtils.sanitizeForLog(tradeId));
                throw new TradeProtocolException("The maker can no longer take this offer.",
                        TradeProtocolFailure.OFFER_NOT_AVAILABLE);
            }
            MuSigTrade trade = new MuSigTrade(
                    contract, isBuyer, false, myIdentity.get(), claimedOffer, sender, receiver);
            trade.setBurningmanSnapshot(burningmanSnapshot);

            Optional<Account<? extends PaymentMethod<?>, ?>> myAccount = findMyAccount(trade, claimedOffer);
            if (myAccount.isEmpty()) {
                log.warn("Rejecting a take offer request: no maker account backs the offer's payment method anymore. tradeId={}",
                        StringUtils.sanitizeForLog(tradeId));
                throw new TradeProtocolException("The maker can no longer take this offer.",
                        TradeProtocolFailure.OFFER_NOT_AVAILABLE);
            }
            // The payload goes to the taker whole. The taker gets the generic answer, as for a removed account;
            // the log names the cause but not the payload, which holds account data the log does not need.
            if (!AccountUtils.canShareWithPeer(myAccount.get().getAccountPayload())) {
                log.warn("Rejecting a take offer request: the maker account carries a secret which must not go to the peer, such as a Monero private view key. tradeId={}",
                        StringUtils.sanitizeForLog(tradeId));
                throw new TradeProtocolException("The maker can no longer take this offer.",
                        TradeProtocolFailure.OFFER_NOT_AVAILABLE);
            }
            trade.getMyself().setAccountPayload(myAccount.get().getAccountPayload());

            persistableStore.addTrade(trade);
            setupAdmissionDateByTradeId.put(tradeId, clock.getAsLong());
            persist();
            // The contact-list add is done by the handler after it verifies and processes the request.
            return Optional.of(createAndAddTradeProtocol(trade));
        }
    }

    private MuSigProtocol createAndAddTradeProtocol(MuSigTrade trade) {
        String id = trade.getId();
        MuSigProtocol tradeProtocol;
        boolean isBuyer = trade.isBuyer();
        if (trade.isTaker()) {
            if (isBuyer) {
                tradeProtocol = new MuSigBuyerAsTakerProtocol(serviceProvider, trade);
            } else {
                tradeProtocol = new MuSigSellerAsTakerProtocol(serviceProvider, trade);
            }
        } else {
            if (isBuyer) {
                tradeProtocol = new MuSigBuyerAsMakerProtocol(serviceProvider, trade);
            } else {
                tradeProtocol = new MuSigSellerAsMakerProtocol(serviceProvider, trade);
            }
        }
        // The contract pins the version (INV-0008-14). The one of the running build differs from it after an update
        trade.setProtocolVersion(trade.getContract().getTradeProtocolVersion());
        synchronized (pendingMessagesLock) {
            tradeProtocolById.put(id, tradeProtocol);
        }
        processPendingDisputeAndSettlementMessages(id);
        Optional.ofNullable(tradeStatePinByTradeId.put(id,
                        trade.tradeStateObservable().addObserver(state -> onTradeStateChanged(trade, state))))
                .ifPresent(Pin::unbind);
        return tradeProtocol;
    }

    private void updateTradeRestrictions() {
        boolean hasRestrictionEnded;
        synchronized (tradeRestrictionsLock) {
            boolean wasRestricted = tradeRestriction.isRestricted();
            TradeRestriction restriction = TradeRestriction.of(alertService.getAuthorizedAlertDataSet(), appType);
            tradeRestriction = restriction;
            hasRestrictionEnded = wasRestricted && !restriction.isRestricted();
        }
        // A resume which the restriction held back has nothing else that runs it again. The resume applies the queued
        // events of the trades (rule 4 of docs/specifications/trade/queued-trade-messages.md)
        if (hasRestrictionEnded) {
            resumeTrades("the trade restriction was lifted");
        }
    }

    /**
     * Whether the sender of a trade message is banned. The protocol reads it again when it would apply a queued
     * message, as a ban which came after the arrival stops a message which never ran (queued-trade-messages.md rule
     * 4b).
     */
    public boolean isSenderBanned(NetworkId sender) {
        return bannedUserService.isUserProfileBanned(sender);
    }

    /**
     * Whether a moderator banned the profile with which the user trades this trade. Its node then sends no trade
     * message (TradeMessageSender), no chat message and no mediation request of that profile (trade-restrictions.md
     * rule 1c).
     */
    public boolean isMyProfileBanned(MuSigTrade trade) {
        return bannedUserService.isUserProfileBanned(trade.getMyIdentity().getNetworkId());
    }

    /**
     * The messages of the peer which a restriction or a ban holds in the event queue of the trade, with the hold which
     * is named (trade-restrictions.md rule 1c). Empty if none is held or the trade has no protocol.
     */
    public Optional<MuSigHeldPeerMessages> findHeldPeerMessages(MuSigTrade trade) {
        return findProtocol(trade.getId()).flatMap(MuSigProtocol::findHeldPeerMessages);
    }

    /**
     * Whether the accepted action of this type waits in the event queue of the trade as a kept step, which the end of
     * a trade restriction runs (trade-restrictions.md rule 1b). False if the trade has no protocol.
     */
    public boolean isStepKept(MuSigTrade trade, Class<? extends MuSigTradeEvent> stepEvent) {
        return findProtocol(trade.getId()).map(protocol -> protocol.isStepKept(stepEvent)).orElse(false);
    }

    /**
     * Whether a halt of trading or a minimum version which this version does not reach holds back the trade steps.
     */
    public boolean isTradeRestricted() {
        return tradeRestriction.isRestricted();
    }

    /**
     * The refusal of {@link #verifyTradingAllowed()} without throwing it, for a screen which shows the restriction.
     */
    public Optional<TradeRestrictedException> findTradeRestriction() {
        return tradeRestriction.findViolation();
    }

    private void handleDisputeMessage(String tradeId, EnvelopePayloadMessage message) {
        Optional<MuSigProtocol> optionalProtocol;
        synchronized (pendingMessagesLock) {
            optionalProtocol = findProtocol(tradeId);
            if (optionalProtocol.isEmpty()) {
                muSigTradeDisputeService.keepPendingDisputeMessageOfAgent(tradeId, message);
                return;
            }
        }
        MuSigProtocol protocol = optionalProtocol.orElseThrow();
        submitTradeTaskOrResubmit(tradeId, () -> {
            synchronized (protocol) {
                protocol.awaitNoStepInFlight();
                processPendingDisputeAndSettlementMessages(protocol);
                muSigTradeDisputeService.onDisputeMessage(message);
                processPendingMediationSettlementMessages(protocol);
            }
        });
    }

    // Only a mediator or an arbitrator sends dispute messages to a trader. A banned role counts, as the arbitrator
    // counts it (MuSigArbitratorService.findAuthorizedMediatorProfileIds): a ban after the trade started must not drop
    // the agent's result of that trade
    @VisibleForTesting
    static boolean isDisputeAgent(AuthorizedBondedRolesService authorizedBondedRolesService, NetworkId networkId) {
        return authorizedBondedRolesService.getAuthorizedBondedRoleStream(true)
                .anyMatch(role -> (role.getBondedRoleType() == BondedRoleType.MEDIATOR
                        || role.getBondedRoleType() == BondedRoleType.ARBITRATOR)
                        && role.getProfileId().equals(networkId.getId()));
    }

    private void processPendingDisputeAndSettlementMessages(String tradeId) {
        findProtocol(tradeId).ifPresent(protocol -> submitTradeTaskOrResubmit(tradeId, () -> {
            synchronized (protocol) {
                protocol.awaitNoStepInFlight();
                processPendingDisputeAndSettlementMessages(protocol);
            }
        }));
    }

    // Must be called while holding the protocol monitor. A live input can arrive before the
    // registration callback runs, so process earlier buffered messages before that input too.
    private void processPendingDisputeAndSettlementMessages(MuSigProtocol protocol) {
        muSigTradeDisputeService.maybeProcessPendingDisputeMessages(protocol.getTrade().getId());
        processPendingMediationSettlementMessages(protocol);
    }

    // Must be called while holding the protocol monitor, including the entire replay batch.
    private void processPendingMediationSettlementMessages(MuSigProtocol protocol) {
        muSigMediationCustomPayoutService.getPendingMessagesInReplayOrder(protocol.getTrade().getId())
                .forEach(message -> handleMediationSettlementMessage(protocol, message));
    }

    private void handleMediationSettlementMessage(MuSigProtocol protocol,
                                                   MuSigTradeMessage message) {
        synchronized (protocol) {
            if (!isMessageOfTradePeer(message, protocol)) {
                muSigMediationCustomPayoutService.removePendingMessage(message);
                return;
            }

            if (!muSigMediationCustomPayoutService.hasRequiredMessageContext(protocol.getTrade())) {
                muSigMediationCustomPayoutService.addPendingMessage(message);
                return;
            }

            muSigMediationCustomPayoutService.removePendingMessage(message);
            protocol.handle(message);
            // The peer's PSBT changes no state, so the finalization is fired here
            protocol.fireAutomaticStepAfterPeerMessage();
        }
    }

    private static boolean isMediationSettlementMessage(MuSigTradeMessage message) {
        return message instanceof MuSigMediationResultRejectionMessage ||
                message instanceof MuSigCustomPayoutPsbtMessage;
    }

    /**
     * Waits for a trade registration in progress, so that after this returns with false every new trade is either in
     * the store or refused.
     */
    public void setNewTradesAllowed(boolean newTradesAllowed) {
        synchronized (tradeCreationLock) {
            this.newTradesAllowed = newTradesAllowed;
        }
    }

    private void verifyNewTradesAllowed() {
        if (!newTradesAllowed) {
            throw new MuSigNewTradesNotAllowedException();
        }
    }

    private void verifyTradingAllowed() {
        tradeRestriction.verifyTradingAllowed();
    }


    /* --------------------------------------------------------------------- */
    // Redact sensible data
    /* --------------------------------------------------------------------- */

    /**
     * Removes the payment account data of both traders and the queued trade messages of the finished trades which are
     * older than the user's setting and which the user has not closed yet (closed-trades.md rule 13g). The start, the
     * hourly scheduler and a change of the setting run it. A change runs it once the new value stayed unchanged for
     * {@link #SETTING_CHANGE_REDACTION_DELAY}, on the thread of that delay, and every run uses the higher of the
     * current value and the last value which stayed unchanged, so that a value on the way to the one the user types
     * removes nothing and a raise counts at once, also for the trades of a pass which already runs. Each trade is
     * decided and changed in a task of its own lane under the monitor of its protocol, so that a dispute message of the
     * same trade cannot interleave. A trade whose closure musigd can still replace is read first and keeps its data
     * unless the read is a positive report. A trade keeps its data in this run while this node holds a dispute message
     * of it, or while a task of the trade waits behind the redaction task in its lane. The trades run one after the
     * other, each task submitted when the one before it ended: the workers and the queue of the trade tasks also serve
     * peer messages, chain facts and user actions, so a pass holds at most one worker, and a read waits at most the
     * deadline of the musigd calls (MusigdCallDeadlines). A task which cannot be submitted is skipped and not submitted
     * again: the next run tries again. One pass runs at a time: a run which starts while a pass runs waits behind it, a
     * further run joins the waiting one, and the waiting pass reads the setting and the trades when it starts.
     *
     * @return completes when the pass which this run started or joined has run
     */
    @VisibleForTesting
    CompletableFuture<Void> redactAccountDataOfFinishedTrades() {
        synchronized (accountDataRedactionPassLock) {
            if (!isAccountDataRedactionPassWaiting) {
                isAccountDataRedactionPassWaiting = true;
                lastAccountDataRedactionPass = lastAccountDataRedactionPass
                        .exceptionally(e -> null)
                        .thenCompose(previous -> {
                            synchronized (accountDataRedactionPassLock) {
                                isAccountDataRedactionPassWaiting = false;
                            }
                            return runAccountDataRedactionPass();
                        })
                        .whenComplete((nil, throwable) -> {
                            if (throwable != null) {
                                // Only the class: a message can hold values of the trades
                                Throwable cause = throwable instanceof CompletionException
                                        && throwable.getCause() != null ? throwable.getCause() : throwable;
                                log.warn("The removal of the account data of finished trades failed with {}. The next "
                                        + "run tries again.", cause.getClass().getSimpleName());
                            }
                        });
            }
            return lastAccountDataRedactionPass;
        }
    }

    private CompletableFuture<Void> runAccountDataRedactionPass() {
        int numDays = getNumDaysAfterRedactingTradeData();
        long now = clock.getAsLong();
        boolean daemonReady = isDaemonReady();
        // Read without the monitors of the trades, so only a preselection: each task decides again under its monitor
        List<MuSigTrade> candidates = List.copyOf(getTrades()).stream()
                .filter(trade -> isAccountDataRedactionCandidate(trade, numDays, now, daemonReady))
                .toList();
        List<String> shortIds = new CopyOnWriteArrayList<>();
        AtomicInteger numSkipped = new AtomicInteger();
        CompletableFuture<Void> pass = CompletableFuture.completedFuture(null);
        for (MuSigTrade trade : candidates) {
            pass = pass.thenCompose(previous -> redactAccountDataInTradeTask(trade, numDays, now)
                    .thenAccept(redacted -> redacted.ifPresent(shortIds::add))
                    .exceptionally(e -> {
                        numSkipped.incrementAndGet();
                        return null;
                    }));
        }
        return pass.thenRun(() -> {
            if (numSkipped.get() > 0) {
                log.warn("The removal of the account data of finished trades skips {} trades, as their tasks could "
                        + "not be submitted. The next run tries again.", numSkipped.get());
            }
            if (!shortIds.isEmpty()) {
                log.info("We removed the account data of {} finished trades after {} days: {}",
                        shortIds.size(), numDays, shortIds);
            }
        });
    }

    // More days keep more data, so only a lower value waits for the delay; a raise counts at once
    private int getNumDaysAfterRedactingTradeData() {
        int currentNumDays = settingsService.getNumDaysAfterRedactingTradeData().get();
        return Math.max(currentNumDays,
                Optional.ofNullable(settledNumDaysAfterRedactingTradeData).orElse(currentNumDays));
    }

    // The run at the start runs on the start of the service, so a trade whose gate cannot be read keeps its data and
    // stops neither the start nor the other trades
    private static boolean isAccountDataRedactionCandidate(MuSigTrade trade, int numDays, long now,
                                                           boolean daemonReady) {
        try {
            return MuSigAccountDataRedaction.isDue(trade, numDays, now)
                    && (daemonReady || !MuSigAccountDataRedaction.needsClosureRead(trade));
        } catch (RuntimeException e) {
            log.warn("The removal of the account data of finished trades skips trade {}, as its gate failed with {}",
                    trade.getShortId(), e.getClass().getSimpleName());
            return false;
        }
    }

    // A later change within the delay replaces the scheduled run, so only the value which the user keeps runs a pass.
    // The run settles the value of its change, not the value when it fires: a keystroke at that moment has not stayed
    // unchanged for the delay
    private void scheduleRedactionAfterSettingChange(int numDays) {
        synchronized (settingChangeRedactionLock) {
            if (isSettingChangeRedactionStopped) {
                return;
            }
            cancelSettingChangeRedaction.ifPresent(Runnable::run);
            AtomicReference<Runnable> self = new AtomicReference<>();
            Runnable cancel = settingChangeRedactionScheduler.apply(SETTING_CHANGE_REDACTION_DELAY, () -> {
                synchronized (settingChangeRedactionLock) {
                    // A run which a later change replaced, or which the shutdown ended, while it waited for the lock
                    if (cancelSettingChangeRedaction.filter(current -> current == self.get()).isEmpty()) {
                        return;
                    }
                    cancelSettingChangeRedaction = Optional.empty();
                    settledNumDaysAfterRedactingTradeData = numDays;
                }
                redactAccountDataOfFinishedTrades();
            });
            self.set(cancel);
            cancelSettingChangeRedaction = Optional.of(cancel);
        }
    }

    // Completes with the short ID of the trade when its data was removed, exceptionally when the task could not be
    // submitted
    private CompletableFuture<Optional<String>> redactAccountDataInTradeTask(MuSigTrade trade, int numDays, long now) {
        String tradeId = trade.getId();
        CompletableFuture<Optional<String>> redaction = new CompletableFuture<>();
        try {
            submitTradeTask(tradeId, () -> {
                boolean redacted = false;
                try {
                    redacted = redactAccountDataIfDue(tradeId, numDays, now);
                } finally {
                    redaction.complete(redacted ? Optional.of(trade.getShortId()) : Optional.empty());
                }
            });
        } catch (IllegalStateException | RejectedExecutionException e) {
            redaction.completeExceptionally(e);
        }
        return redaction;
    }

    // Must be called while holding the monitor of the trade's protocol. A dispute message which this node holds, or a
    // task of the trade which waits behind the redaction task in its lane (the user's mediation request or a dispute
    // message which arrived during the read), may need the data, so the trade keeps it and the next run decides again
    private boolean isDisputeOfTradeWaiting(String tradeId) {
        MuSigTradeTaskLanes lanes = tradeTaskLanes;
        return muSigTradeDisputeService.hasPendingDisputeMessages(tradeId)
                || lanes == null
                || lanes.hasWaitingTasks(tradeId);
    }

    // Runs in a task of the trade. The read runs outside of the monitor, the decision and the change under it.
    private boolean redactAccountDataIfDue(String tradeId, int numDays, long now) {
        Optional<MuSigProtocol> found = findProtocol(tradeId);
        if (found.isEmpty()) {
            return false;
        }
        MuSigProtocol protocol = found.get();
        MuSigTrade trade = protocol.getTrade();
        if (!MuSigAccountDataRedaction.isDue(trade, numDays, now)) {
            return false;
        }
        // Only a status of this read counts, never one which an earlier read stored with the trade
        Optional<MuSigDaemonTradeStatus> status = MuSigAccountDataRedaction.needsClosureRead(trade)
                ? readClosureOfClosedTrade(protocol)
                : Optional.empty();
        synchronized (protocol) {
            // A raise of the setting during the pass counts for the trades which the pass has not decided yet
            int numDaysNow = Math.max(numDays, getNumDaysAfterRedactingTradeData());
            if (persistableStore.findOpenTrade(tradeId).isEmpty()
                    || !MuSigAccountDataRedaction.isDue(trade, numDaysNow, now)
                    || (MuSigAccountDataRedaction.needsClosureRead(trade)
                    && status.filter(MuSigDaemonClosure::isFinalClosureReport).isEmpty())
                    || isDisputeOfTradeWaiting(tradeId)) {
                return false;
            }
            boolean changed = trade.getMyself().redactAccountPayload();
            changed |= trade.getPeer().redactAccountPayload();
            if (!trade.getEventQueue().isEmpty()) {
                protocol.clearEventQueue();
                changed = true;
            }
            if (changed) {
                persist();
            }
            return changed;
        }
    }


    /* --------------------------------------------------------------------- */
    // Misc
    /* --------------------------------------------------------------------- */

    public void maybeAddPeerToContactList(String peersProfileId, String myProfileId) {
        if (settingsService.getDoAutoAddToContactList()) {
            Optional<UserProfile> peersProfile = userProfileService.findUserProfile(peersProfileId);
            Optional<UserProfile> myProfile = userProfileService.findUserProfile(myProfileId);
            if (peersProfile.isPresent() && myProfile.isPresent()) {
                contactListService.addContactListEntry(peersProfile.get(), myProfile.get(), ContactReason.MUSIG_TRADE);
            }
        }
    }

}

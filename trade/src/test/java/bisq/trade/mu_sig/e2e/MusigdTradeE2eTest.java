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

package bisq.trade.mu_sig.e2e;

import bisq.account.accounts.fiat.NationalBankAccountPayload;
import bisq.account.payment_method.PaymentMethod;
import bisq.account.payment_method.PaymentMethodSpec;
import bisq.account.payment_method.PaymentMethodSpecUtil;
import bisq.account.payment_method.fiat.FiatPaymentMethod;
import bisq.account.payment_method.fiat.FiatPaymentRail;
import bisq.bonded_roles.BondedRolesService;
import bisq.bonded_roles.release.AppType;
import bisq.bonded_roles.security_manager.alert.AlertService;
import bisq.chat.ChatService;
import bisq.chat.mu_sig.open_trades.MuSigOpenTradeChannelService;
import bisq.common.bitcoin.BitcoinNetwork;
import bisq.common.data.ByteArray;
import bisq.common.market.Market;
import bisq.common.mu_sig.MuSigDaemonInfo;
import bisq.common.mu_sig.MusigdException;
import bisq.common.mu_sig.MusigdOutcome;
import bisq.common.mu_sig.MusigdReason;
import bisq.common.network.AddressByTransportTypeMap;
import bisq.common.network.ClearnetAddress;
import bisq.common.network.TransportType;
import bisq.common.observable.Observable;
import bisq.common.observable.Pin;
import bisq.common.observable.collection.ObservableSet;
import bisq.common.util.StringUtils;
import bisq.contract.ContractService;
import bisq.contract.mu_sig.MuSigContract;
import bisq.identity.Identity;
import bisq.musigd.protobuf.Outcome;
import bisq.musigd.protobuf.Reason;
import bisq.network.NetworkService;
import bisq.network.SendMessageResult;
import bisq.network.identity.NetworkId;
import bisq.network.p2p.message.EnvelopePayloadMessage;
import bisq.offer.Direction;
import bisq.offer.amount.spec.BaseSideFixedAmountSpec;
import bisq.offer.mu_sig.MuSigOffer;
import bisq.offer.options.AccountOption;
import bisq.offer.options.CollateralOption;
import bisq.offer.options.OfferOptionUtil;
import bisq.offer.price.spec.MarketPriceSpec;
import bisq.persistence.Persistence;
import bisq.persistence.PersistenceService;
import bisq.security.SecurityService;
import bisq.security.keys.I2PKeyGeneration;
import bisq.security.keys.KeyBundle;
import bisq.security.keys.KeyGeneration;
import bisq.security.keys.PubKey;
import bisq.security.keys.TorKeyGeneration;
import bisq.security.pow.ProofOfWork;
import bisq.settings.SettingsService;
import bisq.support.mediation.MediationPayoutDistributionType;
import bisq.support.mediation.MediationResultReason;
import bisq.support.mediation.mu_sig.MuSigMediationResult;
import bisq.support.mediation.mu_sig.MuSigMediationResultService;
import bisq.trade.MuSigDisputeState;
import bisq.trade.ServiceProvider;
import bisq.trade.exceptions.TradeProtocolFailure;
import bisq.trade.mu_sig.DelayedPayoutTxReceiverService;
import bisq.trade.mu_sig.MuSigCommitPosition;
import bisq.trade.mu_sig.MuSigDaemonClosure;
import bisq.trade.mu_sig.MuSigDaemonProblem;
import bisq.trade.mu_sig.MuSigDaemonTradeStatus;
import bisq.trade.mu_sig.MuSigDepositTxStatus;
import bisq.trade.mu_sig.MuSigOwnWarningTxOutcome;
import bisq.trade.mu_sig.MuSigSellerReleaseTiming;
import bisq.trade.mu_sig.MuSigSetupRelease;
import bisq.trade.mu_sig.MuSigStepDecision;
import bisq.trade.mu_sig.MuSigTestKeys;
import bisq.trade.mu_sig.MuSigTestTrades;
import bisq.trade.mu_sig.MuSigTrade;
import bisq.trade.mu_sig.MuSigTradeService;
import bisq.trade.mu_sig.MuSigWalletNotSyncedException;
import bisq.trade.mu_sig.MusigdTestFailures;
import bisq.trade.mu_sig.events.blockchain.DepositTxConfirmedEvent;
import bisq.trade.mu_sig.events.buyer.PaymentInitiatedEvent;
import bisq.trade.mu_sig.events.mediation.MediationResultAcceptedEvent;
import bisq.trade.mu_sig.events.seller.PaymentReceiptConfirmedEvent;
import bisq.trade.mu_sig.events.taker.MuSigTakeOfferEvent;
import bisq.trade.mu_sig.events.warning_path.PublishOwnWarningTxEvent;
import bisq.trade.mu_sig.grpc.MuSigDaemonInfoProvider;
import bisq.trade.mu_sig.grpc.MusigGrpcClient;
import bisq.trade.mu_sig.grpc.TradeChainStatusSubscription;
import bisq.trade.mu_sig.handler.MuSigStepGuard;
import bisq.trade.mu_sig.messages.grpc.NonceSharesMessage;
import bisq.trade.mu_sig.messages.network.PaymentInitiatedMessage_E;
import bisq.trade.mu_sig.messages.network.PaymentReceivedMessage_F;
import bisq.trade.mu_sig.messages.network.SendAccountPayloadAndDepositTxMessage;
import bisq.trade.mu_sig.messages.network.SendAccountPayloadMessage;
import bisq.trade.mu_sig.messages.network.SetupTradeMessage_C;
import bisq.trade.mu_sig.messages.network.SetupTradeMessage_D;
import bisq.trade.mu_sig.messages.network.handler.NonceSharesRequestUtil;
import bisq.trade.mu_sig.messages.network.mu_sig_data.PartialSignatures;
import bisq.trade.mu_sig.protocol.MuSigAcceptanceDoubt;
import bisq.trade.mu_sig.protocol.MuSigBuyerAsMakerProtocol;
import bisq.trade.mu_sig.protocol.MuSigBuyerAsTakerProtocol;
import bisq.trade.mu_sig.protocol.MuSigProtocol;
import bisq.trade.mu_sig.protocol.MuSigSellerAsMakerProtocol;
import bisq.trade.mu_sig.protocol.MuSigSellerAsTakerProtocol;
import bisq.trade.mu_sig.protocol.MuSigSetupExpiry;
import bisq.trade.mu_sig.protocol.MuSigStepFailurePolicy;
import bisq.trade.mu_sig.protocol.MuSigTradeState;
import bisq.trade.protobuf.CloseTradeRequest;
import bisq.trade.protobuf.CustomCloseTradeRequest;
import bisq.trade.protobuf.CustomCloseTradeResponse;
import bisq.trade.protobuf.CustomPayoutPsbt;
import bisq.trade.protobuf.CustomPayoutPsbtRequest;
import bisq.trade.protobuf.DepositPsbt;
import bisq.trade.protobuf.DepositTxSignatureRequest;
import bisq.trade.protobuf.GetTradeStatusRequest;
import bisq.trade.protobuf.NonceSharesRequest;
import bisq.trade.protobuf.PartialSignaturesMessage;
import bisq.trade.protobuf.PartialSignaturesRequest;
import bisq.trade.protobuf.PubKeySharesRequest;
import bisq.trade.protobuf.PublishDepositTxRequest;
import bisq.trade.protobuf.PublishWarningTxRequest;
import bisq.trade.protobuf.PublishWarningTxResponse;
import bisq.trade.protobuf.ReceiverAddressAndAmount;
import bisq.trade.protobuf.Role;
import bisq.trade.protobuf.SwapTxSignatureRequest;
import bisq.trade.protobuf.SwapTxSignatureResponse;
import bisq.trade.protobuf.TxConfirmationStatus;
import bisq.trade.protocol.messages.TradeMessage;
import bisq.user.UserService;
import bisq.user.banned.BannedUserService;
import bisq.user.identity.UserIdentity;
import bisq.user.identity.UserIdentityService;
import bisq.user.profile.UserProfile;
import bisq.user.profile.UserProfileService;
import bisq.wallet.WalletGrpcClient;
import bisq.wallet.musigd.MusigdErrors;
import bisq.wallet.protobuf.GetBalanceResponse;
import bisq.wallet.protobuf.IsWalletReadyResponse;
import bisq.wallet.protobuf.OpenOrCreateWalletResponse;
import bisq.wallet.protobuf.Utxo;
import com.google.common.math.LongMath;
import com.google.protobuf.ByteString;
import io.grpc.CallOptions;
import io.grpc.Channel;
import io.grpc.ClientCall;
import io.grpc.ClientInterceptor;
import io.grpc.ForwardingClientCall;
import io.grpc.ForwardingClientCallListener;
import io.grpc.Metadata;
import io.grpc.MethodDescriptor;
import io.grpc.Status;
import io.grpc.StatusRuntimeException;
import lombok.extern.slf4j.Slf4j;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.TestMethodOrder;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.security.KeyPair;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Queue;
import java.util.Base64;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doCallRealMethod;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * A seller as maker and a buyer as taker run a trade with the real bisq2 protocol classes, setup handlers,
 * request builders and gRPC clients ({@link MusigGrpcClient}, {@link WalletGrpcClient}, {@link TradeChainStatusSubscription})
 * against two real musigd on a regtest chain. Only the services around the protocol are mocks (network, user,
 * chat, settings, and the {@link MuSigTradeService} whose stub getters return the real stubs). The network messages
 * between the traders go through their protobuf encoding. Stages 21 and 22 kill and restart the maker's musigd, one of
 * them with a buyer as maker. Stage 23 runs the production trade service. Stages 24 and 25 kill and restart the taker's
 * musigd after it broadcast the DepositTx, with each role of a taker. Stage 26 withholds the taker's message from a
 * maker, which moves on with its own confirmation and posts its own Warning Tx. Stage 27 holds message E at the seller
 * and message F at the buyer under a trade restriction and runs each at the lift.
 * <p>
 * It runs only when {@value MusigdE2eEnvironment#DIR_VARIABLE} names a run of the toolchain script
 * {@code e2e-java-musigd.sh}, which starts the node and the daemons. That script is the only supported entry: it
 * runs Gradle with {@code --rerun}, since Gradle does not track the variable as an input and could restore a cached
 * result of a skipped run, and it fails a run in which the class was skipped. Each stage is a test of its own, in
 * order, on one shared trade; a stage after a failed one is skipped, so a stage cannot run alone
 * ({@code --tests ...#method}).
 */
@Slf4j
@EnabledIfEnvironmentVariable(named = MusigdE2eEnvironment.DIR_VARIABLE, matches = ".+")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
// Each stage waits at most a few times WAIT; a hang fails the stage instead of holding the run
@Timeout(value = 5, unit = TimeUnit.MINUTES)
class MusigdTradeE2eTest {
    private static final String PASSWORD = "Trade-Passw0rd";
    private static final long FUNDING = 10_000_000;
    private static final long TRADE_AMOUNT = 1_000_000;
    // The contract's quote side amount, any positive value; no request to musigd carries it
    private static final long QUOTE_AMOUNT = TRADE_AMOUNT * 35;
    private static final double DEPOSIT_FRACTION = 0.25;
    private static final Duration WAIT = Duration.ofSeconds(90);
    // bisq-musig rpc/src/chain_driver.rs RESERVE_RELEASED_LOG, logged with the released coin as coin=<txid>:<vout>
    private static final String RESERVE_RELEASED_LOG = "Redirect reserve released.";
    // An input of the unsigned tx in the output of decodepsbt
    private static final Pattern PSBT_INPUT = Pattern.compile(
            "\"txid\"\\s*:\\s*\"([0-9a-f]{64})\"\\s*,\\s*\"vout\"\\s*:\\s*(\\d+)");
    // A trader's share of the deposit tx fee at the regtest rate (230 to 370 sat in the recorded runs); the payout fee
    // is checked exactly, so this bound only has to hold the deposit tx fee share
    private static final long DEPOSIT_TX_FEE_SHARE_BOUND = 2_000;
    // The regtest developer snapshot of MuSigBurningmanSnapshotService (MuSigTestTrades.SNAPSHOT): three receivers,
    // so the bound is 3. Written out, so that a change of the bound rule or of the fixture fails here
    private static final int EXPECTED_REDIRECT_RECEIVER_BOUND = 3;
    // The fixture's receivers by share, descending (ADR-0007 D4 order)
    private static final List<String> SNAPSHOT_ADDRESSES_BY_SHARE = List.of(
            "bcrt1phc8m8vansnl4utths947mjquprw20puwrrdfrwx8akeeu2tqwklsnxsvf0",
            "bcrt1qwk6p86mzqmstcsg99qlu2mhsp3766u68jktv6k",
            "2N2x2bA28AsLZZEHss4SjFoyToQV5YYZsJM");

    private MusigdE2eEnvironment env;
    private Trader maker;
    private Trader taker;
    private boolean previousStagePassed = true;
    private long makersBalanceBeforeTrade;
    private long takersBalanceBeforeTrade;
    // The mediator of the second trade, whose result the traders settle with a custom payout
    private final KeyPair mediatorKeyPair = KeyGeneration.generateDefaultEcKeyPair();
    private MuSigMediationResult mediationResult;
    // The committed setup of stage 18, whose deposit deadline stages 18 and 19 need unreached, and the maker's locked
    // balance before it
    private String committedSetupTradeId;
    private Set<String> makersCoinsOfCommittedSetup = Set.of();

    @BeforeAll
    void startClients() {
        env = MusigdE2eEnvironment.fromEnvironment();
        maker = new Trader("maker", env.cookieFile("maker"));
        taker = new Trader("taker", env.cookieFile("taker"));
        maker.peer = taker;
        taker.peer = maker;
    }

    @AfterAll
    void stopClients() {
        for (Trader trader : List.of(maker, taker)) {
            if (trader != null) {
                trader.stop();
            }
        }
    }

    // --- Stages ---

    @Test
    @Order(1)
    void bothWalletsOpenThroughTheWalletClient() throws Exception {
        stage("wallet ready", () -> {
            for (Trader trader : List.of(maker, taker)) {
                IsWalletReadyResponse before = trader.wallet.isWalletReady().get(30, TimeUnit.SECONDS);
                log.info("TC02 {} IsWalletReady before open: {}", trader.role, oneLine(before));
                assertThat(before.getExists()).as("%s wallet exists before the first open", trader.role).isFalse();
                assertThat(before.getOpen()).isFalse();

                assertThat(trader.wallet.openOrCreateWallet(PASSWORD).get(60, TimeUnit.SECONDS).getSuccess()).isTrue();

                IsWalletReadyResponse after = MusigdE2eEnvironment.await(trader.role + " wallet ready", WAIT,
                        () -> Optional.of(join(trader.wallet.isWalletReady())).filter(IsWalletReadyResponse::getReady));
                log.info("TC02 {} IsWalletReady after open: {}", trader.role, oneLine(after));
                assertThat(after.getExists()).isTrue();
                assertThat(after.getOpen()).isTrue();
            }
        });
    }

    @Test
    @Order(2)
    void bothWalletsAreFundedOnRegtest() throws Exception {
        stage("funding", () -> {
            for (Trader trader : List.of(maker, taker)) {
                String address = join(trader.wallet.getUnusedAddress()).getAddress().getAddress();
                log.info("TC02 {} funding address {}", trader.role, address);
                assertThat(address).startsWith("bcrt1");
                env.sendToAddress(address, FUNDING);
            }
            env.mine(1);
            for (Trader trader : List.of(maker, taker)) {
                GetBalanceResponse balance = MusigdE2eEnvironment.await(trader.role + " funds confirmed", WAIT,
                        () -> Optional.of(join(trader.wallet.requestBalance()))
                                .filter(b -> b.getConfirmed() == FUNDING));
                log.info("TC02 {} balance {}", trader.role, oneLine(balance));
                assertThat(balance.getBalance()).isEqualTo(FUNDING);
            }
            // MuSigTradeService admits a setup only on a daemon which reports itself ready for trades
            for (Trader trader : List.of(maker, taker)) {
                MuSigDaemonInfo info = MusigdE2eEnvironment.await(trader.role + " daemon ready for trades", WAIT,
                        () -> trader.daemonInfo.findDaemonInfo().filter(MuSigDaemonInfo::isReadyForTrades));
                log.info("TC02 {} daemon info {}", trader.role, info);
                assertThat(info.supports(MuSigProtocol.VERSION)).as("musigd supports bisq2's protocol version %s",
                        MuSigProtocol.VERSION).isTrue();
            }
            makersBalanceBeforeTrade = join(maker.wallet.requestBalance()).getConfirmed();
            takersBalanceBeforeTrade = join(taker.wallet.requestBalance()).getConfirmed();
        });
    }

    // The setup through GetNonceShares, GetPartialSignatures and SignDepositTx on both sides, then the taker's
    // automatic PublishDepositTx and the exchange of the account data
    @Test
    @Order(3)
    void theSetupRunsUntilTheTakerPublishedTheDeposit() throws Exception {
        stage("setup and deposit publish", () -> {
            createTrades();
            // The maker's deposit signing marker is held once, after its GetPartialSignatures and before its
            // SignDepositTx (a wallet which stopped reporting its sync). The kept step C then runs again and sends
            // GetPartialSignatures a second time, which musigd must answer from its store (BaseSetupTradeMessage_C_Handler)
            maker.holdDepositSigningMarkerOnce = true;

            taker.protocol.handle(new MuSigTakeOfferEvent());
            // Without the fail-fast of the pump, as the held marker keeps its step with RETRY on purpose
            deliverMessages();
            retryChainBackendKeptSteps(this::deliverMessages);
            assertThat(maker.trade.getTradeState()).as(describe(maker))
                    .isEqualTo(MuSigTradeState.MAKER_INITIALIZED_TRADE_AND_CREATED_NONCE_SHARES);
            assertThat(maker.trade.findDaemonProblem()).as(describe(maker)).hasValueSatisfying(problem ->
                    assertThat(problem.getDecision()).isEqualTo(MuSigStepDecision.RETRY));
            // What the retry timer of MuSigTradeService runs
            maker.protocol.continueTrade(() -> false);
            pumpMessages();
            assertThat(maker.trade.findDaemonProblem()).as(describe(maker)).isEmpty();

            assertThat(maker.trade.getTradeState()).as(describe(maker))
                    .isEqualTo(MuSigTradeState.MAKER_RECEIVED_ACCOUNT_PAYLOAD_AND_DEPOSIT_TX);
            // The maker sends its account data only at its confirmation of the DepositTx (deposit-confirmation.md
            // rule 8a)
            assertThat(taker.trade.getTradeState()).as(describe(taker))
                    .isEqualTo(MuSigTradeState.TAKER_SIGNED_AND_PUBLISHED_DEPOSIT_TX);
            assertThat(taker.received).noneMatch(SendAccountPayloadMessage.class::isInstance);

            // Both traders sent musigd the bound of the snapshot which they fixed at take time (ADR-0003 D4 (e)),
            // as captured on the channel
            for (Trader trader : List.of(maker, taker)) {
                List<NonceSharesRequest> sent = trader.sentRequests("GetNonceShares", NonceSharesRequest.class);
                log.info("TC02 {} sent GetNonceShares with redirect receiver bound {}", trader.role,
                        sent.stream().map(NonceSharesRequest::getRedirectReceiverBound).toList());
                assertThat(sent).as("%s GetNonceShares calls", trader.role).hasSize(1);
                assertThat(sent.get(0).getRedirectReceiverBound()).as("%s redirect receiver bound sent", trader.role)
                        .isEqualTo(EXPECTED_REDIRECT_RECEIVER_BOUND);
            }
            assertRedirectReceiversSent();

            // The kept step C asked the maker's musigd a second time; the answer comes from its store
            var makersAnswers = maker.answers("GetPartialSignatures", PartialSignaturesMessage.class);
            assertThat(makersAnswers).as("maker's GetPartialSignatures answers").hasSize(2);
            log.info("TC02 maker GetPartialSignatures answers carry contractual txids: {}",
                    makersAnswers.stream().map(a -> a.hasContractualTxIds()).toList());
            // musigd stores the whole first answer, the contractual txids included (R1-S8: they are not dropped)
            assertThat(makersAnswers.get(1).hasContractualTxIds()).as("txids in the repeated answer").isTrue();
            assertThat(makersAnswers.get(1)).as("maker's repeated GetPartialSignatures answer")
                    .isEqualTo(makersAnswers.get(0));
            assertThat(maker.sentRequests("GetPartialSignatures", PartialSignaturesRequest.class).get(1))
                    .isEqualTo(maker.sentRequests("GetPartialSignatures", PartialSignaturesRequest.class).get(0));

            // Both daemons computed the same contractual txs
            String depositTxId = maker.trade.getDepositTxId();
            assertThat(MuSigDepositTxStatus.isTxId(depositTxId)).as("maker's deposit txid %s", depositTxId).isTrue();
            assertThat(taker.trade.getDepositTxId()).isEqualTo(depositTxId);
            MusigdE2eEnvironment.await("deposit tx " + depositTxId + " in the mempool", WAIT,
                    () -> Optional.of(env.isInMempool(depositTxId)).filter(Boolean::booleanValue));

            for (Trader trader : List.of(maker, taker)) {
                MuSigDaemonTradeStatus status = trader.tradeStatus();
                log.info("TC02 {} daemon trade status after publish: {}", trader.role, status);
                assertThat(status.status()).isEqualTo(MuSigDaemonTradeStatus.Status.LIVE);
            }
        });
    }

    // A restored trade (through its persisted form) builds the same NonceSharesRequest, which musigd answers with the
    // stored response (NonceSharesRequestUtil: "a retry or a restored trade sends the same bound")
    @Test
    @Order(4)
    void aRestoredTradeSendsTheSameNonceSharesRequest() throws Exception {
        stage("restored trade replays GetNonceShares", () -> {
            for (Trader trader : List.of(maker, taker)) {
                MuSigTrade restored = MuSigTrade.fromProto(trader.trade.toProto(false));
                NonceSharesRequest request = NonceSharesRequestUtil.createNonceSharesRequest(restored,
                        restored.getPeer().getPeersPubKeyShares().orElseThrow(),
                        restored.getAgreedFeeRates().orElseThrow());
                NonceSharesMessage stored = trader.trade.getMyself().getMyNonceSharesMessage().orElseThrow();
                NonceSharesMessage replayed = NonceSharesMessage.fromProto(trader.musig.getBlockingStub()
                        .getNonceShares(request));
                log.info("TC02 {} GetNonceShares replay of the restored trade: bound {}, same answer {}", trader.role,
                        request.getRedirectReceiverBound(), replayed.toProto(false).equals(stored.toProto(false)));
                assertThat(request.getRedirectReceiverBound()).as("%s bound of the restored trade", trader.role)
                        .isEqualTo(EXPECTED_REDIRECT_RECEIVER_BOUND);
                assertThat(request).as("%s request of the restored trade equals the one sent at setup", trader.role)
                        .isEqualTo(trader.sentRequests("GetNonceShares", NonceSharesRequest.class).get(0));
                assertThat(replayed.toProto(false)).as("%s replayed GetNonceShares answer", trader.role)
                        .isEqualTo(stored.toProto(false));
            }
        });
    }

    // bisq2 reads musigd's structured error (google.rpc.Status with musigd.ErrorDetail) from the real trailers
    @Test
    @Order(5)
    void bisq2ReadsTheDaemonsErrorDetails() throws Exception {
        stage("error details", () -> {
            MusigdException unknownTrade = toMusigdException("GetTradeStatus", () -> maker.musig.getBlockingStub()
                    .getTradeStatus(GetTradeStatusRequest.newBuilder().setTradeId("e2e-no-such-trade").build()));
            log.info("TC02 unknown trade: {}", unknownTrade.toString());
            assertThat(unknownTrade.isHasDaemonDetail()).as(unknownTrade.toString()).isTrue();
            assertThat(unknownTrade.getReason()).isEqualTo(MusigdReason.TRADE_NOT_FOUND);
            assertThat(unknownTrade.getStatusCode()).isEqualTo("NOT_FOUND");

            MusigdException emptyId = toMusigdException("InitTrade", () -> maker.musig.getBlockingStub()
                    .initTrade(PubKeySharesRequest.newBuilder().setMyRole(Role.SELLER_AS_MAKER).build()));
            log.info("TC02 empty trade id: {}", emptyId.toString());
            assertThat(emptyId.getReason()).isEqualTo(MusigdReason.INVALID_REQUEST);
            assertThat(emptyId.getOutcome()).isEqualTo(MusigdOutcome.NOT_APPLIED_PERMANENT);
            assertThat(emptyId.getField()).contains("tradeId");
        });
    }

    // The Redirect receivers which each trader sent with its setup GetPartialSignatures: the fixture's receivers in
    // share order, at most the bound, the same list from both traders, and the list which the snapshot gives for the
    // redirection amount which both daemons reported
    private void assertRedirectReceiversSent() {
        List<ReceiverAddressAndAmount> makersReceivers = setupReceivers(maker);
        List<ReceiverAddressAndAmount> takersReceivers = setupReceivers(taker);
        log.info("TC02 Redirect receivers sent: {}", makersReceivers.stream()
                .map(r -> r.getAddress() + "=" + r.getAmount()).toList());
        assertThat(makersReceivers).extracting(ReceiverAddressAndAmount::getAddress)
                .containsExactlyElementsOf(SNAPSHOT_ADDRESSES_BY_SHARE);
        assertThat(makersReceivers).hasSizeLessThanOrEqualTo(EXPECTED_REDIRECT_RECEIVER_BOUND);
        assertThat(takersReceivers).as("both traders send the same Redirect receivers").isEqualTo(makersReceivers);

        long makersAmountMsat = maker.trade.getMyself().getMyNonceSharesMessage().orElseThrow().getRedirectionAmountMsat();
        long takersAmountMsat = taker.trade.getMyself().getMyNonceSharesMessage().orElseThrow().getRedirectionAmountMsat();
        assertThat(takersAmountMsat).as("redirection amount of both daemons").isEqualTo(makersAmountMsat);
        long preparedTxFeeRate = maker.trade.getAgreedFeeRates().orElseThrow().preparedTxFeeRate();
        assertThat(makersReceivers).isEqualTo(DelayedPayoutTxReceiverService.computeReceivers(
                MuSigTestTrades.SNAPSHOT.getReceivers(), makersAmountMsat, preparedTxFeeRate));
        assertThat(makersReceivers.stream().mapToLong(ReceiverAddressAndAmount::getAmount).sum())
                .isLessThanOrEqualTo(makersAmountMsat / 1000);
    }

    // The receivers of the first GetPartialSignatures, the one with the peer's nonce shares
    private static List<ReceiverAddressAndAmount> setupReceivers(Trader trader) {
        List<PartialSignaturesRequest> sent = trader.sentRequests("GetPartialSignatures", PartialSignaturesRequest.class);
        assertThat(sent).as("%s GetPartialSignatures calls", trader.role).isNotEmpty();
        assertThat(sent.get(0).hasPeersNonceShares()).isTrue();
        return sent.get(0).getRedirectionReceiversList();
    }

    private static boolean contains(byte[] data, byte[] part) {
        for (int i = 0; i + part.length <= data.length; i++) {
            if (Arrays.equals(data, i, i + part.length, part, 0, part.length)) {
                return true;
            }
        }
        return false;
    }

    private static MusigdException toMusigdException(String rpcName, Runnable call) {
        try {
            call.run();
        } catch (StatusRuntimeException e) {
            return MusigdErrors.toMusigdException(rpcName, e, false);
        }
        throw new AssertionError(rpcName + " succeeded");
    }

    @Test
    @Order(6)
    void bothTradersSeeTheDepositConfirmedThroughTheChainStatusStream() throws Exception {
        stage("deposit confirmation", () -> {
            String depositTxId = maker.trade.getDepositTxId();
            for (Trader trader : List.of(maker, taker)) {
                trader.startChainStatusSubscription();
            }
            env.mine(1);
            int tip = env.blockCount();
            for (Trader trader : List.of(maker, taker)) {
                MuSigDepositTxStatus confirmed = MusigdE2eEnvironment.await(trader.role + " deposit confirmed",
                        WAIT, () -> trader.depositStatuses.stream().filter(MuSigDepositTxStatus::isConfirmed)
                                .reduce((first, second) -> second));
                log.info("TC02 {} chain status {}", trader.role, confirmed);
                assertThat(confirmed.txId()).as("%s stream txid", trader.role).isEqualTo(depositTxId);
                assertThat(confirmed.tipHeight()).isEqualTo(tip);
                assertThat(confirmed.depositConflicted()).isFalse();
                assertThat(confirmed.alerts()).isEmpty();
                assertThat(trader.chainStatusErrors).as("%s stream errors", trader.role).isEmpty();
            }
            // What MuSigTradeService does on a confirmed snapshot, with the taker's snapshot first: the taker moves on
            // without the maker's account data (deposit-confirmation.md rule 8), and the maker's confirmation then
            // sends the data, which the taker takes without a change of its state. The later stages run this trade to
            // its closure; the other trades of this test confirm the maker first, so both orders run
            taker.protocol.handle(new DepositTxConfirmedEvent());
            assertThat(taker.trade.getTradeState()).as(describe(taker))
                    .isEqualTo(MuSigTradeState.DEPOSIT_TX_CONFIRMED);
            assertThat(taker.trade.getPeer().getAccountPayload()).as(describe(taker)).isEmpty();
            maker.protocol.handle(new DepositTxConfirmedEvent());
            pumpMessages();
            assertThat(maker.trade.getTradeState()).as(describe(maker))
                    .isEqualTo(MuSigTradeState.DEPOSIT_TX_CONFIRMED);
            assertThat(taker.trade.getTradeState()).as(describe(taker))
                    .isEqualTo(MuSigTradeState.DEPOSIT_TX_CONFIRMED);
            assertThat(taker.received).filteredOn(SendAccountPayloadMessage.class::isInstance).hasSize(1);
            assertThat(taker.trade.getPeer().getAccountPayload()).as(describe(taker)).isPresent();
            assertThat(env.rawTransaction(depositTxId)).contains("\"confirmations\": 1");
        });
    }

    // Payment started (GetPartialSignatures with the release flag, SignSwapTx), receipt confirmed (SignSwapTx with the
    // release flag), then the cooperative CloseTrade of the buyer (message F) and of the seller (message G)
    @Test
    @Order(7)
    void theTradersCloseCooperatively() throws Exception {
        stage("cooperative close", () -> {
            var setupSignatures = taker.trade.getMyself().getMyPartialSignaturesMessage().orElseThrow().toProto(false);
            // The buyer's musigd withholds the Swap Tx signature until the payment is started (bisq-musig#48)
            assertThat(setupSignatures.hasSwapTxInputPartialSignature()).as("swap signature in the setup answer")
                    .isFalse();
            assertThat(setupSignatures.hasContractualTxIds()).isTrue();
            int receivedBeforePayment = maker.received.size();
            taker.protocol.handle(new PaymentInitiatedEvent());
            pumpMessages();
            // The buyer keeps the answer of the release call in place of its setup signatures
            var releaseSignatures = taker.trade.getMyself().getMyPartialSignaturesMessage().orElseThrow().toProto(false);
            log.info("TC02 buyer's stored partial signatures, setup: {}", describeSignatures(setupSignatures));
            log.info("TC02 buyer's stored partial signatures, after release: {}",
                    describeSignatures(releaseSignatures));
            // The release answer repeats the setup signatures; only the Swap Tx signature is new
            assertThat(releaseSignatures.getPeersWarningTxBuyerInputPartialSignature())
                    .isEqualTo(setupSignatures.getPeersWarningTxBuyerInputPartialSignature());
            assertThat(releaseSignatures.getPeersWarningTxSellerInputPartialSignature())
                    .isEqualTo(setupSignatures.getPeersWarningTxSellerInputPartialSignature());
            assertThat(releaseSignatures.getPeersRedirectTxInputPartialSignature())
                    .isEqualTo(setupSignatures.getPeersRedirectTxInputPartialSignature());
            assertThat(releaseSignatures.getPeersClaimTxInputPartialSignature())
                    .isEqualTo(setupSignatures.getPeersClaimTxInputPartialSignature());
            assertThat(releaseSignatures.getSwapTxInputPartialSignature().size()).isEqualTo(32);
            // musigd sends the contractual txids only with the setup answer; the buyer keeps them when it stores
            // the release answer
            var releaseAnswers = taker.answers("GetPartialSignatures", PartialSignaturesMessage.class);
            assertThat(releaseAnswers.get(releaseAnswers.size() - 1).hasContractualTxIds())
                    .as("txids in musigd's release answer").isFalse();
            assertThat(releaseSignatures.getContractualTxIds()).as("the buyer keeps the setup txids")
                    .isEqualTo(setupSignatures.getContractualTxIds());

            byte[] swapSignature = releaseSignatures.getSwapTxInputPartialSignature().toByteArray();
            List<TradeMessage> beforePayment = maker.received.subList(0, receivedBeforePayment);
            assertThat(beforePayment).extracting(m -> m.getClass().getSimpleName())
                    .contains("SetupTradeMessage_A", "SetupTradeMessage_C", "SendAccountPayloadAndDepositTxMessage");
            for (TradeMessage message : beforePayment) {
                assertThat(contains(message.toValueProto(false).toByteArray(), swapSignature))
                        .as("the buyer's swap signature in %s, received before message E",
                                message.getClass().getSimpleName())
                        .isFalse();
                if (message instanceof SetupTradeMessage_C messageC) {
                    assertThat(messageC.getPartialSignatures().getSwapTxInputPartialSignature()).isEmpty();
                }
            }
            List<PaymentInitiatedMessage_E> messagesE = maker.received.stream()
                    .filter(PaymentInitiatedMessage_E.class::isInstance).map(PaymentInitiatedMessage_E.class::cast)
                    .toList();
            assertThat(messagesE).hasSize(1);
            assertThat(maker.received.indexOf(messagesE.get(0))).isEqualTo(receivedBeforePayment);
            assertThat(messagesE.get(0).getSwapTxInputPartialSignature()).as("swap signature of message E")
                    .isEqualTo(swapSignature);
            assertThat(taker.trade.getTradeState()).as(describe(taker))
                    .isEqualTo(MuSigTradeState.BUYER_INITIATED_PAYMENT);
            assertThat(maker.trade.getTradeState()).as(describe(maker))
                    .isEqualTo(MuSigTradeState.SELLER_RECEIVED_INITIATED_PAYMENT_MESSAGE);
            // A buyer who paid can still sign a custom payout, so an absent read counts there too
            assertThat(taker.tradeStatus().state()).isEqualTo("BuyerReadyToRelease");
            assertTheDoubtDecides(taker, MuSigAcceptanceDoubt.Decision.KEEP_AS_FIRST_ABSENT_READ);

            maker.protocol.handle(new PaymentReceiptConfirmedEvent());
            pumpMessages();
            assertThat(taker.trade.getTradeState()).as(describe(taker))
                    .isEqualTo(MuSigTradeState.BUYER_CLOSED_TRADE);
            assertThat(maker.trade.getTradeState()).as(describe(maker))
                    .isEqualTo(MuSigTradeState.SELLER_CLOSED_TRADE);

            for (Trader trader : List.of(maker, taker)) {
                MuSigDaemonTradeStatus status = trader.tradeStatus();
                log.info("TC02 {} daemon trade status after close: {}", trader.role, status);
                assertThat(status.isClosed()).as("%s daemon closed the trade: %s", trader.role, status).isTrue();
                assertThat(status.isForceClosed()).isFalse();
                // The redaction of a finished trade reads these fields. A cooperative close puts nothing on
                // chain, so both payouts are unspent and a Warning Tx can still confirm
                assertThat(status.status()).isEqualTo(MuSigDaemonTradeStatus.Status.LIVE);
                assertThat(status.state()).isEqualTo("TradeClosed:Cooperative");
                assertThat(status.errorState()).isEmpty();
                assertThat(status.warningObligationsEnded())
                        .as("%s warning obligations ended after a cooperative close", trader.role).isFalse();
                // musigd signs no custom payout of a closed trade, so its status ends a doubt
                assertTheDoubtDecides(trader, MuSigAcceptanceDoubt.Decision.RELEASE);
            }
        });
    }

    // The state names which MuSigAcceptanceDoubt reads (MuSigDaemonTradeStatus) come from musigd's state machine, not
    // from the proto, so the decision is checked against the trader's real status without a payout
    private static void assertTheDoubtDecides(Trader trader, MuSigAcceptanceDoubt.Decision expected) {
        MuSigDaemonProblem acceptanceInDoubt = new MuSigDaemonProblem(
                MediationResultAcceptedEvent.class.getSimpleName(), MusigdReason.UNKNOWN,
                MusigdOutcome.MAYBE_APPLIED, MuSigStepDecision.RECONCILE, 1, 0, 0, Optional.empty());
        MuSigDaemonTradeStatus status = trader.tradeStatus();
        assertThat(MuSigAcceptanceDoubt.decide(new MuSigAcceptanceDoubt.Read(status, 0, 0, 0, false),
                acceptanceInDoubt, 0, false, Optional.empty())).as(describe(trader) + " " + status.state())
                .isEqualTo(expected);
    }

    // A cooperative close imports the payout key into the wallet, so the payout counts in each wallet's balance
    @Test
    @Order(8)
    void eachWalletHoldsItsPayout() throws Exception {
        stage("payouts in the wallets", () -> {
            long deposit = Math.round(TRADE_AMOUNT * DEPOSIT_FRACTION);
            for (Trader trader : List.of(maker, taker)) {
                boolean isBuyer = trader == taker;
                long before = isBuyer ? takersBalanceBeforeTrade : makersBalanceBeforeTrade;
                // The buyer gains the trade amount, the seller loses it; each pays its share of the deposit tx fee
                long expectedAround = isBuyer ? before + TRADE_AMOUNT : before - TRADE_AMOUNT;
                GetBalanceResponse balance = MusigdE2eEnvironment.await(trader.role + " payout in the balance", WAIT,
                        () -> Optional.of(join(trader.wallet.requestBalance()))
                                .filter(b -> Math.abs(b.getConfirmed() - expectedAround) < deposit / 10)
                                // musigd releases the Redirect reserve of the deposit once the trade is closed
                                .filter(b -> b.getBalance() == b.getConfirmed()));
                log.info("TC02 {} balance after the trade {} (before {})", trader.role, oneLine(balance), before);
            }
        });
    }

    // --- Custom payout (ADR-0006): a second trade, mediated, settled by the mediator's split ---

    // The setup and the deposit confirmation of a trade whose contract names a mediator
    @Test
    @Order(9)
    void aMediatedTradeReachesTheConfirmedDeposit() throws Exception {
        stage("mediated trade setup", () -> {
            for (Trader trader : List.of(maker, taker)) {
                trader.stopChainStatusSubscription();
                trader.exchanges.clear();
                trader.received.clear();
            }
            makersBalanceBeforeTrade = join(maker.wallet.requestBalance()).getConfirmed();
            takersBalanceBeforeTrade = join(taker.wallet.requestBalance()).getConfirmed();
            createTrades(Optional.of(mediatorProfile()));

            taker.protocol.handle(new MuSigTakeOfferEvent());
            pumpMessages();
            assertThat(maker.trade.getTradeState()).as(describe(maker))
                    .isEqualTo(MuSigTradeState.MAKER_RECEIVED_ACCOUNT_PAYLOAD_AND_DEPOSIT_TX);
            assertThat(taker.trade.getTradeState()).as(describe(taker))
                    .isEqualTo(MuSigTradeState.TAKER_SIGNED_AND_PUBLISHED_DEPOSIT_TX);
            String depositTxId = maker.trade.getDepositTxId();
            MusigdE2eEnvironment.await("deposit tx " + depositTxId + " in the mempool", WAIT,
                    () -> Optional.of(env.isInMempool(depositTxId)).filter(Boolean::booleanValue));

            for (Trader trader : List.of(maker, taker)) {
                trader.startChainStatusSubscription();
            }
            env.mine(1);
            for (Trader trader : List.of(maker, taker)) {
                MusigdE2eEnvironment.await(trader.role + " deposit confirmed", WAIT,
                        () -> trader.depositStatuses.stream()
                                .filter(status -> status.txId().equals(depositTxId))
                                .filter(MuSigDepositTxStatus::isConfirmed)
                                .findAny());
                trader.protocol.handle(new DepositTxConfirmedEvent());
                pumpMessages();
                assertThat(trader.trade.getTradeState()).as(describe(trader))
                        .isEqualTo(MuSigTradeState.DEPOSIT_TX_CONFIRMED);
            }
            assertThat(taker.trade.getPeer().getAccountPayload()).as(describe(taker)).isPresent();
            // The status of a confirmed deposit, as bisq2 maps it, is one in which the decision counts an absent read
            for (Trader trader : List.of(maker, taker)) {
                assertTheDoubtDecides(trader, MuSigAcceptanceDoubt.Decision.KEEP_AS_FIRST_ABSENT_READ);
            }
        });
    }

    // The mediator's result reaches both traders (as MuSigTradeDisputeService stores it), the preview shows what the
    // signature would be, and each trader signs on its own acceptance and sends the peer its PSBT. Then the seller
    // finalizes with the buyer's PSBT; the buyer's daemon closes on the payout's first confirmation
    @Test
    @Order(10)
    void bothTradersSettleWithTheCustomPayout() throws Exception {
        stage("custom payout", () -> {
            long pot = maker.trade.getContract().getSecurityDeposits().getBuyerSecurityDeposit()
                    + maker.trade.getContract().getSecurityDeposits().getSellerSecurityDeposit() + TRADE_AMOUNT;
            long buyerGross = TRADE_AMOUNT / 2 + maker.trade.getContract().getSecurityDeposits().getBuyerSecurityDeposit();
            mediationResult = new MuSigMediationResult(ContractService.getContractHash(maker.trade.getContract()),
                    MediationResultReason.OTHER, MediationPayoutDistributionType.CUSTOM_PAYOUT,
                    Optional.of(buyerGross), Optional.of(pot - buyerGross), Optional.empty(), Optional.empty());
            byte[] signature = MuSigMediationResultService.signMediationResult(mediationResult, mediatorKeyPair);
            for (Trader trader : List.of(maker, taker)) {
                synchronized (trader.protocol) {
                    trader.trade.getTradeDispute().setMuSigMediationResult(mediationResult);
                    trader.trade.getTradeDispute().setMediationResultSignature(signature);
                    trader.trade.getTradeDispute().setDisputeState(MuSigDisputeState.MEDIATION_CLOSED);
                }
            }

            taker.protocol.handle(new MediationResultAcceptedEvent());
            assertThat(taker.trade.getTradeState()).as(describe(taker)).isEqualTo(MuSigTradeState.CUSTOM_PAYOUT_SIGNED);
            pumpMessages();
            assertThat(maker.trade.getPeer().getCustomPayoutData()).as("the seller stored the buyer's PSBT").isPresent();
            // The seller holds the buyer's PSBT of the same tx, so the commit of its own signature fires the
            // finalization step (ADR-0006 D5): CustomCloseTrade verifies, stores, sends and closes
            maker.protocol.handle(new MediationResultAcceptedEvent());
            retryChainBackendKeptStepsWithoutDelivering();
            assertThat(maker.trade.getTradeState()).as(describe(maker))
                    .isEqualTo(MuSigTradeState.CUSTOM_PAYOUT_CLOSED_TRADE);
            // A refusal for musigd's chain backend adds a request, not an answer
            assertThat(maker.answers("CustomCloseTrade", CustomCloseTradeResponse.class)).hasSize(1);
            pumpMessages();

            for (Trader trader : List.of(maker, taker)) {
                List<CustomPayoutPsbtRequest> previewed = trader.sentRequests("PreviewCustomPayoutTx",
                        CustomPayoutPsbtRequest.class);
                List<CustomPayoutPsbtRequest> signed = trader.sentRequests("SignCustomPayoutTx",
                        CustomPayoutPsbtRequest.class);
                log.info("TC02 {} SignCustomPayoutTx requests {}", trader.role, signed.stream()
                        .map(MusigdTradeE2eTest::oneLine).toList());
                // ADR-0006 A1: the request which is signed was previewed first, with the same values
                assertThat(previewed).as("%s previews once", trader.role).hasSize(1);
                assertThat(signed).as("%s signs once", trader.role).hasSize(1);
                assertThat(previewed.get(0)).isEqualTo(signed.get(0));
                assertThat(signed.get(0).getSellersPayoutAmountExcludingFee()).isEqualTo(pot - buyerGross);
                assertThat(signed.get(0).getFeeRate())
                        .isEqualTo(trader.trade.getAgreedFeeRates().orElseThrow().preparedTxFeeRate());
                assertThat(trader.tradeStatus().customPayout()).as("%s customPayout", trader.role).isPresent();
            }
            String makersTxId = maker.trade.getMyself().getCustomPayoutData().orElseThrow().getMyCustomPayoutPsbt()
                    .orElseThrow().getTxId();
            String takersTxId = taker.trade.getMyself().getCustomPayoutData().orElseThrow().getMyCustomPayoutPsbt()
                    .orElseThrow().getTxId();
            assertThat(takersTxId).as("both traders sign the same tx").isEqualTo(makersTxId);
            MusigdE2eEnvironment.await("custom payout " + makersTxId + " in the mempool", WAIT,
                    () -> Optional.of(env.isInMempool(makersTxId)).filter(Boolean::booleanValue));
            assertThat(maker.tradeStatus().isCustomClosed()).isTrue();
            assertThat(maker.tradeStatus().customPayout().map(MuSigDaemonTradeStatus.CustomPayout::finalized))
                    .contains(true);
            // A finalized payout in the mempool is queued or sent, never refused or beaten
            assertThat(maker.tradeStatus().customPayout().orElseThrow().sendState())
                    .isIn(MuSigDaemonTradeStatus.SendState.QUEUED, MuSigDaemonTradeStatus.SendState.SENT);

            // The daemon's payouts are the mediator's gross amounts less the fee of the signed payout at the agreed
            // rate, of which the seller pays floor(fee / 2). Both wallets pay to P2TR, so the signed weight is 1182 wu
            // (SIGNED_CUSTOM_PAYOUT_TX_WEIGHT) and the fee is exact; a misattributed fee fails here
            for (Trader trader : List.of(maker, taker)) {
                MuSigDaemonTradeStatus.CustomPayout payout = trader.tradeStatus().customPayout().orElseThrow();
                long buyersFee = buyerGross - payout.buyersPayoutAmountIncludingFee();
                long sellersFee = pot - buyerGross - payout.sellersPayoutAmountIncludingFee();
                long rate = trader.trade.getAgreedFeeRates().orElseThrow().preparedTxFeeRate();
                log.info("TC02 {} custom payout {} pays fees buyer {} seller {} at {} sat/kwu", trader.role,
                        payout, buyersFee, sellersFee, rate);
                assertThat(payout.feeRate()).as("%s fee rate", trader.role).isEqualTo(rate);
                assertThat(buyersFee + sellersFee).as("%s fee", trader.role)
                        .isEqualTo(LongMath.divide(rate * 1182, 1000, RoundingMode.CEILING));
                assertThat(sellersFee).as("%s seller's share", trader.role).isEqualTo((buyersFee + sellersFee) / 2);
            }

            // ADR-0006 D4, on which the replay of an unrecorded signature rests: the identical request returns the
            // stored PSBT. The call bypasses the recorder, so the trade's own calls stay counted as above
            CustomPayoutPsbtRequest takersRequest = taker.sentRequests("SignCustomPayoutTx",
                    CustomPayoutPsbtRequest.class).get(0);
            CustomPayoutPsbt takersFirst = taker.answers("SignCustomPayoutTx",
                    CustomPayoutPsbt.class).get(0);
            CustomPayoutPsbt takersReplay = taker.musig.getBlockingStub()
                    .signCustomPayoutTx(takersRequest);
            assertThat(takersReplay.getTxId()).isEqualTo(takersFirst.getTxId()).isEqualTo(makersTxId);
            assertThat(takersReplay.getPsbt()).isEqualTo(takersFirst.getPsbt());

            // The buyer does not finalize: its daemon closes the trade once the payout confirms, and the trade
            // follows as the trade service does on the next snapshot (MuSigDaemonClosure)
            env.mine(1);
            MuSigDaemonTradeStatus takersStatus = MusigdE2eEnvironment.await("buyer's daemon closes on the payout",
                    WAIT, () -> Optional.of(taker.tradeStatus()).filter(MuSigDaemonTradeStatus::isCustomClosed));
            log.info("TC02 taker daemon trade status after the payout confirmed: {}", takersStatus);
            // One confirmation is not final, so a Warning Tx can still replace the payout
            assertThat(takersStatus.warningObligationsEnded()).as("warning obligations ended at one confirmation")
                    .isFalse();
            assertThat(takersStatus.customPayout().map(MuSigDaemonTradeStatus.CustomPayout::txId))
                    .contains(makersTxId);
            assertThat(taker.trade.getTradeState()).isEqualTo(MuSigTradeState.CUSTOM_PAYOUT_SIGNED);
            taker.protocol.handle(MuSigDaemonClosure.findClosureEvent(taker.trade.getTradeState(), true, takersStatus)
                    .orElseThrow());
            assertThat(taker.trade.getTradeState()).as(describe(taker))
                    .isEqualTo(MuSigTradeState.CUSTOM_PAYOUT_CLOSED_TRADE);
            assertThat(taker.sentRequests("CustomCloseTrade", CustomCloseTradeRequest.class)).isEmpty();
        });
    }

    @Test
    @Order(11)
    void eachWalletHoldsItsCustomPayout() throws Exception {
        stage("custom payouts in the wallets", () -> {
            long deposit = maker.trade.getContract().getSecurityDeposits().getBuyerSecurityDeposit();
            long buyerGross = mediationResult.getProposedBuyerPayoutAmount().orElseThrow();
            long sellerGross = mediationResult.getProposedSellerPayoutAmount().orElseThrow();
            // musigd holds the Redirect reserve of a custom payout until the payout is final (FINAL_DEPTH 6, ADR-0006
            // D5: a Warning Tx can still replace an unconfirmed payout); the payout has one confirmation
            env.mine(5);
            for (Trader trader : List.of(maker, taker)) {
                boolean isBuyer = trader == taker;
                long before = isBuyer ? takersBalanceBeforeTrade : makersBalanceBeforeTrade;
                // The buyer put in its deposit, the seller its deposit and the trade amount; each gets the payout
                // output which its daemon reports (stage 10 checked it against the gross amount and the fee) less its
                // share of the deposit tx fee (DEPOSIT_TX_FEE_SHARE_BOUND)
                MuSigDaemonTradeStatus.CustomPayout payout = trader.tradeStatus().customPayout().orElseThrow();
                long expectedBeforeDepositFee = isBuyer ? before - deposit + payout.buyersPayoutAmountIncludingFee()
                        : before - deposit - TRADE_AMOUNT + payout.sellersPayoutAmountIncludingFee();
                log.info("TC02 {} expects a balance of {} less its deposit tx fee share ({} sat gross before)",
                        trader.role, expectedBeforeDepositFee, isBuyer ? buyerGross : sellerGross);
                GetBalanceResponse balance = MusigdE2eEnvironment.await(trader.role + " custom payout in the balance",
                        WAIT, () -> Optional.of(join(trader.wallet.requestBalance()))
                                .filter(b -> b.getConfirmed() <= expectedBeforeDepositFee)
                                .filter(b -> expectedBeforeDepositFee - b.getConfirmed() < DEPOSIT_TX_FEE_SHARE_BOUND)
                                .filter(b -> b.getBalance() == b.getConfirmed()));
                log.info("TC02 {} balance after the custom payout {} (before {})", trader.role, oneLine(balance),
                        before);
            }
            // The Custom Payout Tx is FINAL_DEPTH deep, so no Warning Tx can confirm any more and the
            // redaction of a finished trade may remove the account data on this report
            for (Trader trader : List.of(maker, taker)) {
                MuSigDaemonTradeStatus status = MusigdE2eEnvironment.await(trader.role
                                + " warning obligations ended at the final custom payout", WAIT,
                        () -> Optional.of(trader.tradeStatus())
                                .filter(MuSigDaemonTradeStatus::warningObligationsEnded));
                log.info("TC02 {} daemon trade status at the final custom payout: {}", trader.role, status);
                assertThat(status.status()).isEqualTo(MuSigDaemonTradeStatus.Status.LIVE);
                assertThat(status.state()).isEqualTo("TradeClosed:Custom");
                assertThat(status.errorState()).isEmpty();
            }
        });
    }

    // warning-path.md: a third trade, without a mediator, reaches the confirmed deposit. The buyer then posts its
    // Warning Tx through the stub (stage 14 runs the client's step), and both trades follow the daemons' states
    @Test
    @Order(12)
    void bothTradesFollowAConfirmedWarningTx() throws Exception {
        stage("warning path", () -> {
            BuyersWarningTx warningTx = openTradesUntilTheBuyersWarningTxIsInTheMempool();
            String warningTxId = warningTx.txId();
            int depositHeight = warningTx.depositHeight();
            env.mine(1);
            int warningHeight = env.blockCount();
            assertThat(warningHeight).isEqualTo(depositHeight + 5);

            // Each trader's protocol takes the event which the trade service derives from the daemon's status with
            // the next snapshot, and reads the height of the Warning Tx from its chain status stream (warning-path.md
            // rule 14). The trade service itself does not run here; its Warning path wiring is covered by
            // MuSigTradeServiceTest against a gRPC test daemon
            followTheDaemon(taker, "BuyersWarning", MuSigTradeState.OWN_WARNING_TX_POSTED);
            followTheDaemon(maker, "BuyersWarning", MuSigTradeState.PEERS_WARNING_TX_SEEN);
            for (Trader trader : List.of(maker, taker)) {
                MusigdE2eEnvironment.await(trader.role + " reads the Warning Tx height", WAIT,
                        () -> trader.depositStatuses.stream()
                                .map(MuSigDepositTxStatus::findWarningTxHeight)
                                .flatMap(Optional::stream)
                                .filter(height -> height == warningHeight)
                                .findAny());
            }

            // The seller's daemon answers from tip warningHeight + 1 (message grace 1), at the latest at
            // warningHeight + 2 (response deadline), before the buyer's Claim Tx is valid at warningHeight + 4. A block
            // is mined only when no answer came at the tip before, so the Claim Tx never becomes valid
            Optional<String> redirectTxId = Optional.empty();
            for (int block = 1; block <= 2 && redirectTxId.isEmpty(); block++) {
                env.mine(1);
                try {
                    redirectTxId = Optional.of(MusigdE2eEnvironment.await("the seller's answer at tip "
                            + env.blockCount(), Duration.ofSeconds(30), () -> findSpendInTheMempool(warningTxId)));
                } catch (AssertionError e) {
                    log.info("TC02 no answer to the Warning Tx at tip {}", env.blockCount());
                }
            }
            assertThat(redirectTxId).as("the seller's daemon answered the Warning Tx").isPresent();
            log.info("TC02 maker answered the Warning Tx with {}", redirectTxId.get());
            env.mine(1);
            followTheDaemon(maker, "TradeClosed:SellersRedirect", MuSigTradeState.OWN_REDIRECT_CLOSED_TRADE);
            followTheDaemon(taker, "TradeClosed:SellersRedirect", MuSigTradeState.PEERS_REDIRECT_CLOSED_TRADE);
            for (Trader trader : List.of(maker, taker)) {
                // The trades followed without a cooperative close and without a second call of their own
                assertThat(trader.sentRequests("CloseTrade", CloseTradeRequest.class)).as(trader.role).isEmpty();
                assertThat(trader.trade.getClosureState()).isEqualTo(trader.trade.getTradeState());
            }
        });
    }

    // A Warning Tx which the peer's daemon does not answer in time lets its poster claim the escrow (warning-path.md
    // rule 16). The seller's daemon is paused (SIGSTOP) from before the buyer's Warning Tx confirms until the buyer's
    // Claim Tx confirmed, as a node which is offline. Once it runs again it reports the buyer's claim, and the
    // seller's trade follows from its open state straight to the closure
    @Test
    @Order(13)
    void bothTradesFollowAClaimOfAnUnansweredWarningTx() throws Exception {
        stage("claim", () -> {
            // The Redirect Tx of stage 12 sent the deposits to the receivers, so both wallets get new funds
            for (Trader trader : List.of(maker, taker)) {
                long before = join(trader.wallet.requestBalance()).getConfirmed();
                env.sendToAddress(join(trader.wallet.getUnusedAddress()).getAddress().getAddress(), FUNDING);
                env.mine(1);
                MusigdE2eEnvironment.await(trader.role + " new funds confirmed", WAIT,
                        () -> Optional.of(join(trader.wallet.requestBalance()))
                                .filter(balance -> balance.getConfirmed() >= before + FUNDING));
            }
            BuyersWarningTx warningTx = openTradesUntilTheBuyersWarningTxIsInTheMempool();
            maker.stopChainStatusSubscription();
            long sellersDaemon = env.pauseDaemon("maker");
            log.info("TC02 paused the maker's musigd (pid {})", sellersDaemon);
            try {
                env.mine(1);
                int warningHeight = env.blockCount();
                followTheDaemon(taker, "BuyersWarning", MuSigTradeState.OWN_WARNING_TX_POSTED);
                // Regtest C 5: the buyer's Claim Tx is valid from tip warningHeight + 4, and its daemon sends it then
                // by itself
                env.mine(3);
                Optional<String> claimTxId = Optional.empty();
                while (claimTxId.isEmpty() && env.blockCount() < warningHeight + 8) {
                    env.mine(1);
                    try {
                        claimTxId = Optional.of(MusigdE2eEnvironment.await("the buyer's Claim Tx at tip "
                                + env.blockCount(), Duration.ofSeconds(30), () -> findSpendInTheMempool(warningTx.txId())));
                    } catch (AssertionError e) {
                        log.info("TC02 no Claim Tx at tip {}", env.blockCount());
                    }
                }
                assertThat(claimTxId).as("the buyer's daemon claimed the escrow").isPresent();
                assertThat(env.blockCount()).as("the Claim Tx is valid from tip h_W + C - 1")
                        .isGreaterThanOrEqualTo(warningHeight + 4);
                log.info("TC02 taker claimed the escrow with {} at tip {}", claimTxId.get(), env.blockCount());
                env.mine(1);
                followTheDaemon(taker, "TradeClosed:BuyersClaim", MuSigTradeState.OWN_CLAIM_CLOSED_TRADE);
            } finally {
                env.resumeDaemon(sellersDaemon);
            }
            followTheDaemon(maker, "TradeClosed:BuyersClaim", MuSigTradeState.PEERS_CLAIM_CLOSED_TRADE);
            for (Trader trader : List.of(maker, taker)) {
                assertThat(trader.sentRequests("CloseTrade", CloseTradeRequest.class)).as(trader.role).isEmpty();
                assertThat(trader.trade.getClosureState()).isEqualTo(trader.trade.getTradeState());
            }
        });
    }

    // warning-path.md rules 20 to 23: the bisq2 client posts its own Warning Tx through its step
    // (PublishOwnWarningTxEventHandler), not through the stub. Before the warning lock ends the step calls no daemon.
    // From the first tip it posts the Warning Tx which both traders signed, the trade moves to OWN_WARNING_TX_POSTED,
    // a resume submits it again without a change, and once it is in a block a resume calls no daemon. The seller's
    // trade follows its daemon to the buyer's Warning Tx
    @Test
    @Order(14)
    void theBuyerPostsItsOwnWarningTxThroughTheClient() throws Exception {
        stage("own warning tx", () -> {
            // The Claim Tx of stage 13 paid the buyer only, so both wallets get new funds
            fundBothWallets();
            // A filter node of musigd which lost its only peer starts again at the next call and answers it with
            // CHAIN_BACKEND_UNAVAILABLE until it synced. The taker's message D keeps its step, and the setup goes on
            // with the retry which the trade service runs
            taker.failNextCallOnce = "SignDepositTx";
            int depositHeight = openTradesUntilTheDepositIsConfirmed();
            assertThat(taker.failNextCallOnce).as("the injected failure was used").isNull();
            // A real outage of musigd's chain backend can add a refused request and a retry to the injected one;
            // musigd still signs the DepositTx once
            assertThat(taker.retriedSteps).as("the steps the pump retried").contains("SetupTradeMessage_D");
            assertThat(taker.sentRequests("SignDepositTx", DepositTxSignatureRequest.class))
                    .as("SignDepositTx requests, the injected one included").hasSizeGreaterThanOrEqualTo(2);
            assertThat(taker.answers("SignDepositTx", DepositPsbt.class)).as("SignDepositTx answers of musigd")
                    .hasSize(1);
            assertThat(taker.trade.findDaemonProblem()).as(describe(taker)).isEmpty();
            List<PublishWarningTxResponse> answers = postTheOwnWarningTxAtTheFirstTip(taker, depositHeight,
                    MuSigTradeState.DEPOSIT_TX_CONFIRMED);

            // A resume submits the decided Warning Tx again; musigd answers from its queued entry with the same tx
            int calls = taker.sentRequests("PublishWarningTx", PublishWarningTxRequest.class).size();
            taker.protocol.continueTrade(() -> false);
            assertThat(taker.sentRequests("PublishWarningTx", PublishWarningTxRequest.class)).hasSize(calls + 1);
            List<PublishWarningTxResponse> replayed = taker.answers("PublishWarningTx", PublishWarningTxResponse.class);
            assertThat(replayed).hasSize(answers.size() + 1);
            assertThat(replayed.get(replayed.size() - 1).getWarningTx())
                    .as("the replay answers with the queued Warning Tx")
                    .isEqualTo(answers.get(answers.size() - 1).getWarningTx());
            assertThat(taker.trade.getTradeState()).isEqualTo(MuSigTradeState.OWN_WARNING_TX_POSTED);
            assertThat(taker.trade.findDaemonProblem()).isEmpty();

            env.mine(1);
            int warningHeight = env.blockCount();
            MusigdE2eEnvironment.await("taker daemon in BuyersWarning", WAIT,
                    () -> Optional.of(taker.tradeStatus()).filter(status -> status.state().equals("BuyersWarning")));
            followTheDaemon(maker, "BuyersWarning", MuSigTradeState.PEERS_WARNING_TX_SEEN);
            MuSigDepositTxStatus confirmed = MusigdE2eEnvironment.await("taker reads the Warning Tx height", WAIT,
                    () -> taker.depositStatuses.stream()
                            .filter(status -> status.findWarningTxHeight().filter(h -> h == warningHeight).isPresent())
                            .findAny());
            taker.trade.setDepositTxStatus(confirmed);
            taker.protocol.continueTrade(() -> false);
            assertThat(taker.sentRequests("PublishWarningTx", PublishWarningTxRequest.class))
                    .as("no resubmission of a Warning Tx in a block").hasSize(calls + 1);
            for (Trader trader : List.of(maker, taker)) {
                assertThat(trader.sentRequests("CloseTrade", CloseTradeRequest.class)).as(trader.role).isEmpty();
            }
        });
    }

    // The own Warning Tx for the seller and for a second source state (warning-path.md rule 20): the maker as seller,
    // after the buyer started the payment (SELLER_RECEIVED_INITIATED_PAYMENT_MESSAGE), posts its own Warning Tx through
    // its step, and the buyer's trade in BUYER_INITIATED_PAYMENT follows its daemon to the seller's Warning Tx
    @Test
    @Order(15)
    void theSellerPostsItsOwnWarningTxAfterThePaymentStarted() throws Exception {
        stage("seller own warning tx", () -> {
            fundBothWallets();
            int depositHeight = openTradesUntilTheDepositIsConfirmed();
            taker.protocol.handle(new PaymentInitiatedEvent());
            pumpMessages();
            assertThat(taker.trade.getTradeState()).as(describe(taker))
                    .isEqualTo(MuSigTradeState.BUYER_INITIATED_PAYMENT);

            postTheOwnWarningTxAtTheFirstTip(maker, depositHeight,
                    MuSigTradeState.SELLER_RECEIVED_INITIATED_PAYMENT_MESSAGE);

            env.mine(1);
            MusigdE2eEnvironment.await("maker daemon in SellersWarning", WAIT,
                    () -> Optional.of(maker.tradeStatus()).filter(status -> status.state().equals("SellersWarning")));
            followTheDaemon(taker, "SellersWarning", MuSigTradeState.PEERS_WARNING_TX_SEEN);
            for (Trader trader : List.of(maker, taker)) {
                assertThat(trader.sentRequests("CloseTrade", CloseTradeRequest.class)).as(trader.role).isEmpty();
            }
        });
    }

    // ADR-0002 D4, warning-path.md rule 20: a seller who confirmed the receipt released its key share with message F,
    // so it has no own Warning Tx. Past the warning lock, bisq2 refuses the step before any call, and musigd does not
    // post the seller's Warning Tx either: it refuses without applying, and its trade never moves to the Warning path.
    // Message F is not delivered, so the buyer does not close and the seller's daemon starts in SellerReadyToRelease.
    // The stage does not show that musigd excludes the state itself: musigd checks the timelock, then the inputs, then
    // the state (rpc/src/server.rs publish_warning_tx), and once its chain
    // engine saw the seller's own sweep of its payout output (chain_watch.rs PayoutSweep(Seller)), due before the
    // Warning Tx is valid, an input is spent and the refusal is INPUTS_SPENT. The ILLEGAL_STATE refusal from
    // SellerReadyToRelease with unspent inputs needs a daemon test in bisq-musig
    @Test
    @Order(16)
    void aSellerWhoReleasedItsKeyShareHasNoOwnWarningTx() throws Exception {
        stage("no own warning tx posted after F", () -> {
            fundBothWallets();
            int depositHeight = openTradesUntilTheDepositIsConfirmed();
            taker.protocol.handle(new PaymentInitiatedEvent());
            pumpMessages();
            // The seller's SignSwapTx of its release reads the tip (bisq-musig sign_swap_tx). One answer
            // of a chain backend without a tip keeps the step, and the retry after the confirmation runs it again,
            // as the trade service does; message F stays undelivered on purpose
            maker.failNextCallOnce = "SignSwapTx";
            maker.protocol.handle(new PaymentReceiptConfirmedEvent());
            retryKeptStepsWithoutDelivering();
            assertThat(maker.failNextCallOnce).as("the injected failure was used").isNull();
            assertThat(maker.retriedSteps).as("the kept steps which ran again").contains("PaymentReceiptConfirmedEvent");
            taker.inbox.clear();
            assertThat(maker.trade.getTradeState()).as(describe(maker))
                    .isEqualTo(MuSigTradeState.SELLER_CONFIRMED_PAYMENT_RECEIPT);
            assertThat(maker.tradeStatus().state()).isEqualTo("SellerReadyToRelease");
            // Regtest W 5: the Warning Tx is valid from tip depositHeight + 4
            mineOneByOneUpTo(maker, depositHeight + 4);

            maker.protocol.handle(new PublishOwnWarningTxEvent());
            assertThat(maker.trade.getTradeState()).isEqualTo(MuSigTradeState.SELLER_CONFIRMED_PAYMENT_RECEIPT);
            assertThat(maker.trade.ownWarningTxOutcomeObservable().get().status())
                    .isEqualTo(MuSigOwnWarningTxOutcome.Status.REFUSED);
            assertThat(maker.sentRequests("PublishWarningTx", PublishWarningTxRequest.class))
                    .as("bisq2 calls no daemon for the seller after F").isEmpty();

            // musigd checks the timelock before the state, so it is asked until its chain engine has seen the tip. An
            // answer which may have applied, for example a call which hit its deadline, ends the stage with its gRPC
            // status, not as a wrong refusal reason
            MusigdException refusal = MusigdE2eEnvironment.await("the seller's daemon refuses its Warning Tx", WAIT,
                    () -> {
                        try {
                            maker.musig.getBlockingStub().withDeadlineAfter(WAIT.toSeconds(), TimeUnit.SECONDS)
                                    .publishWarningTx(PublishWarningTxRequest.newBuilder()
                                            .setTradeId(maker.trade.getId())
                                            .build());
                        } catch (StatusRuntimeException e) {
                            MusigdException error = MusigdErrors.toMusigdException("PublishWarningTx", e, true);
                            log.info("TC02 maker PublishWarningTx after F refused: {}", error.getMessage());
                            if (error.mayHaveApplied()) {
                                throw new AssertionError("musigd PublishWarningTx after F may have applied: "
                                        + error.getMessage(), error);
                            }
                            return Optional.of(error).filter(r -> r.getReason() != MusigdReason.TX_NOT_YET_VALID);
                        }
                        throw new AssertionError("musigd posted the Warning Tx of a seller who released F");
                    });
            assertThat(refusal.getReason()).as(refusal.getMessage())
                    .isIn(MusigdReason.ILLEGAL_STATE, MusigdReason.INPUTS_SPENT);
            // The seller's daemon may have closed the trade after its payout sweep (TradeClosed:Forced), but never
            // moves to the Warning path
            assertThat(MuSigDaemonTradeStatus.WARNING_PATH_STATES).doesNotContain(maker.tradeStatus().state());
        });
    }

    // mu-sig-pending-setups.md rule 8 against two real musigd: a maker's setup which ends before the
    // commit point, here a taker which goes silent after message A until the setup expiry, gets its coins back through
    // AbortTradeSetup. The call is the production one (MuSigSetupRelease.release, as the trade service makes it); the
    // trade service which decides when to make it is covered by MuSigTradeServiceTest against a gRPC test daemon
    @Test
    @Order(17)
    void aSetupWhichEndsBeforeTheCommitPointReleasesTheMakersCoins() throws Exception {
        stage("release of a setup ended before the commit point", () -> {
            fundBothWallets();
            for (Trader trader : List.of(maker, taker)) {
                trader.stopChainStatusSubscription();
                trader.exchanges.clear();
                trader.received.clear();
                trader.inbox.clear();
            }
            createTrades();

            // The maker answers message A, so its musigd locks the inputs of its half deposit at GetNonceShares;
            // message B never reaches the taker
            takeTheOffer();
            LockSnapshot lockedBefore = lockSnapshot(maker);
            handOverTheNextMessage(maker);
            taker.inbox.clear();
            assertThat(maker.trade.getTradeState()).as(describe(maker))
                    .isEqualTo(MuSigTradeState.MAKER_INITIALIZED_TRADE_AND_CREATED_NONCE_SHARES);
            assertThat(maker.tradeStatus().status()).isEqualTo(MuSigDaemonTradeStatus.Status.SETUP);
            Set<String> setupCoins = awaitSetupCoinsLocked(maker, lockedBefore, "the maker's setup locks coins");
            log.info("TC02 maker locked coins {} before the setup and {} with it", lockedBefore.coins(), setupCoins);

            // The setup expiry sweep's end (mu-sig-pending-setups.md rule 5), and the taker's end on its report
            long expiryStart = maker.trade.getTakeOfferDate();
            assertThat(MuSigSetupExpiry.endIfExpired(maker.protocol, expiryStart,
                    expiryStart + MuSigStepFailurePolicy.SETUP_TTL.toMillis())).isTrue();
            pumpMessages();
            assertThat(maker.trade.getTradeState()).isEqualTo(MuSigTradeState.FAILED);
            assertThat(maker.trade.getTradeProtocolFailure()).isEqualTo(TradeProtocolFailure.SETUP_EXPIRED);
            assertThat(taker.trade.getTradeState()).as(describe(taker)).isEqualTo(MuSigTradeState.FAILED_AT_PEER);

            Map<String, MuSigSetupRelease.Answer> answers = new HashMap<>();
            for (Trader trader : List.of(maker, taker)) {
                assertThat(MuSigSetupRelease.isEndedSetup(trader.trade)).as(describe(trader)).isTrue();
                MuSigSetupRelease.Answer answer = release(trader);
                log.info("TC02 {} AbortTradeSetup: {}", trader.role, answer);
                answers.put(trader.role, answer);
            }
            MuSigSetupRelease.Answer makersAnswer = answers.get("maker");
            assertThat(makersAnswer.outcome()).isEqualTo(MuSigSetupRelease.Outcome.RELEASED);
            assertThat(makersAnswer.alreadyAborted()).isFalse();
            assertThat(makersAnswer.releasedCoins()).as("the coins of the setup %s", setupCoins)
                    .isEqualTo(setupCoins.size());
            assertThat(makersAnswer.pendingCoins()).isZero();
            // The taker's musigd knows the setup from its InitTrade; message B never came, so it locked nothing
            assertThat(answers.get("taker").outcome()).isEqualTo(MuSigSetupRelease.Outcome.RELEASED);
            assertThat(answers.get("taker").releasedCoins()).isZero();

            awaitUnlocked(maker, setupCoins, "the maker's coins are spendable again");
            assertThat(maker.tradeStatus().status()).isEqualTo(MuSigDaemonTradeStatus.Status.ABORTED);

            // The call is idempotent: a repeat, as at the next start, unlocks nothing more
            MuSigSetupRelease.Answer repeat = release(maker);
            assertThat(repeat.outcome()).isEqualTo(MuSigSetupRelease.Outcome.RELEASED);
            assertThat(repeat.alreadyAborted()).isTrue();
            assertThat(repeat.releasedCoins()).isZero();
        });
    }

    // mu-sig-pending-setups.md rule 8 item 3 and musigd-client.md rule 34 against two real musigd: musigd refuses the
    // abort of a trade whose own SignDepositTx committed (TRADE_COMMITTED, reason 48) and keeps its coins locked, and
    // the release of a trade with the commit asks the status first and makes no call. The maker signs the deposit at
    // message C and the taker never gets message D, so the maker's coins are locked and not spent
    @Test
    @Order(18)
    void musigdKeepsTheCoinsOfACommittedSetupWhenItsAbortIsAsked() throws Exception {
        stage("no release of a committed setup", () -> {
            fundBothWallets();
            for (Trader trader : List.of(maker, taker)) {
                trader.stopChainStatusSubscription();
                trader.exchanges.clear();
                trader.received.clear();
                trader.inbox.clear();
            }
            createTrades();

            // The maker's SignDepositTx of message C reads the tip, as it starts the deposit clock (bisq-musig
            // sign_deposit_tx). One answer of a chain backend without a tip keeps the step, and the hand-over
            // runs it again before the stage goes on
            maker.failNextCallOnce = "SignDepositTx";
            takeTheOffer();
            LockSnapshot coinsLockedBefore = lockSnapshot(maker);
            for (Trader receiver : List.of(maker, taker, maker)) {
                handOverTheNextMessage(receiver);
            }
            assertThat(maker.failNextCallOnce).as("the injected failure was used").isNull();
            assertThat(maker.retriedSteps).as("the kept steps which ran again").contains("SetupTradeMessage_C");
            taker.inbox.clear();
            assertThat(maker.trade.getTradeState()).as(describe(maker))
                    .isEqualTo(MuSigTradeState.MAKER_CREATED_PARTIAL_SIGNATURES_AND_SIGNED_DEPOSIT_TX);
            assertThat(maker.tradeStatus().status()).isEqualTo(MuSigDaemonTradeStatus.Status.LIVE);
            Set<String> tradeCoins = awaitSetupCoinsLocked(maker, coinsLockedBefore, "the maker's trade locks coins");

            MuSigSetupRelease.Answer refusal = MuSigSetupRelease.abortTradeSetup(maker.musig.getBlockingStub(),
                    maker.trade.getId());
            log.info("TC02 maker AbortTradeSetup of a committed setup: {}", refusal);
            assertThat(refusal.outcome()).isEqualTo(MuSigSetupRelease.Outcome.COMMITTED);
            assertThat(refusal.error()).hasValueSatisfying(error -> {
                assertThat(error.getReason()).isEqualTo(MusigdReason.TRADE_COMMITTED);
                assertThat(error.getOutcome()).isEqualTo(MusigdOutcome.NOT_APPLIED_PERMANENT);
            });
            assertThat(refusal.releasedCoins()).isZero();

            // The trade's commit makes the release ask the status, which is live, so it makes no call
            assertThat(maker.trade.isCommitted()).isTrue();
            MuSigSetupRelease.Answer byStatus = release(maker);
            assertThat(byStatus.outcome()).isEqualTo(MuSigSetupRelease.Outcome.COMMITTED);
            assertThat(byStatus.error()).isEmpty();

            assertThat(lockedCoins(maker)).as("the coins of the committed trade stay locked").containsAll(tradeCoins);
            assertThat(maker.tradeStatus().status()).isEqualTo(MuSigDaemonTradeStatus.Status.LIVE);
            committedSetupTradeId = maker.trade.getId();
            makersCoinsOfCommittedSetup = tradeCoins;
        });
    }

    // mu-sig-pending-setups.md rule 8 against two real musigd: the report-and-retake cycle leaves no locked coins
    // behind. The same maker takes part in two setups in a row which each end before the commit point; each one locks
    // coins at GetNonceShares, and each release unlocks them again. The checks follow the coins of each setup (the
    // inputs of its half deposit, which musigd's release reports in the same number), so they hold whichever coins
    // musigd selects and whatever the chain driver does meanwhile with the coins of earlier trades; that the second
    // setup reserves the coins which the first released is not checked, as the wallet holds other funds too. Stage
    // 18's committed trade keeps a lock, which musigd's chain driver reclaims once its chain view reaches that trade's
    // deposit deadline (regtest DEPOSIT_TIMEOUT_BLOCKS 3 from the tip at SignDepositTx); stage 20 needs that deadline
    // unreached, so a tip below it before the setups, and no block mined during them, keep that lock where it was
    @Test
    @Order(19)
    void eachOfTwoSetupsInARowGivesTheMakersCoinsBack() throws Exception {
        stage("two released setups in a row", () -> {
            fundBothWallets();
            String committedTradeId = maker.trade.getId();
            MuSigDaemonTradeStatus committed = maker.tradeStatus();
            assertThat(committed.status()).as("stage 18's trade %s", committedTradeId)
                    .isEqualTo(MuSigDaemonTradeStatus.Status.LIVE);
            assertThat(committed.depositDeadline()).as("deposit deadline of stage 18's trade").isPositive();
            assertThat(committed.depositTimeout()).isEqualTo(MuSigDaemonTradeStatus.DepositTimeout.NONE);
            long tip = env.blockCount();
            assertThat(tip).as("tip before the setups; at stage 18's deposit deadline %s musigd reclaims that trade's "
                    + "coins, which stage 20 needs unreached", committed.depositDeadline())
                    .isLessThan(committed.depositDeadline());
            for (int cycle = 1; cycle <= 2; cycle++) {
                for (Trader trader : List.of(maker, taker)) {
                    trader.stopChainStatusSubscription();
                    trader.exchanges.clear();
                    trader.received.clear();
                    trader.inbox.clear();
                }
                createTrades();
                takeTheOffer();
                LockSnapshot lockedBefore = lockSnapshot(maker);
                handOverTheNextMessage(maker);
                taker.inbox.clear();
                assertThat(maker.trade.getTradeState()).as(describe(maker))
                        .isEqualTo(MuSigTradeState.MAKER_INITIALIZED_TRADE_AND_CREATED_NONCE_SHARES);
                Set<String> setupCoins = awaitSetupCoinsLocked(maker, lockedBefore, "setup " + cycle + " locks coins");
                log.info("TC02 maker locked coins {} before setup {} and {} with it", lockedBefore.coins(), cycle,
                        setupCoins);

                long expiryStart = maker.trade.getTakeOfferDate();
                assertThat(MuSigSetupExpiry.endIfExpired(maker.protocol, expiryStart,
                        expiryStart + MuSigStepFailurePolicy.SETUP_TTL.toMillis())).isTrue();
                pumpMessages();
                assertThat(taker.trade.getTradeState()).as(describe(taker)).isEqualTo(MuSigTradeState.FAILED_AT_PEER);
                Map<String, MuSigSetupRelease.Answer> answers = new HashMap<>();
                for (Trader trader : List.of(maker, taker)) {
                    MuSigSetupRelease.Answer answer = release(trader);
                    assertThat(answer.outcome()).as(describe(trader)).isEqualTo(MuSigSetupRelease.Outcome.RELEASED);
                    answers.put(trader.role, answer);
                }
                assertThat(answers.get("maker").releasedCoins()).as("coins of setup %s: %s", cycle, setupCoins)
                        .isEqualTo(setupCoins.size());
                assertThat(answers.get("maker").pendingCoins()).isZero();

                awaitUnlocked(maker, setupCoins, "the coins of setup " + cycle + " are unlocked");
                assertThat(maker.tradeStatus().status()).isEqualTo(MuSigDaemonTradeStatus.Status.ABORTED);
            }
            assertThat(env.blockCount()).as("no block mined during the setups").isEqualTo(tip);
            assertThat(maker.tradeStatus(committedTradeId).depositTimeout()).as("stage 18's trade %s", committedTradeId)
                    .isEqualTo(MuSigDaemonTradeStatus.DepositTimeout.NONE);
        });
    }

    // deposit-confirmation.md rule 8a against two real musigd: the taker sends SendAccountPayloadAndDepositTxMessage
    // with garbage deposit bytes and never publishes. The message carries the taker's real account data, so that the
    // maker's handler takes it (it checks only that data against the contract). The maker moves on, but sends no
    // account data, as its DepositTx never confirms; its musigd reclaims the deposit inputs at the deadline
    // (RECLAIMED once the reclaim has 6 confirmations), which spends the coins of the trade, so none of them stays
    // locked. The checks follow the coins of this trade (the inputs of the maker's half deposit), as musigd's chain
    // driver keeps acting on the trades of earlier stages while this stage mines; a lock on an output of the reclaim
    // itself is not checked. After stages 18 and 19: it mines past the deposit deadline of stage 18's trade, which
    // they need unreached, and lets that trade reach RECLAIMED first. Without stage 18 it runs on its own
    @Test
    @Order(20)
    void aTakerWhoseDepositNeverConfirmsGetsNoAccountDataOfTheMaker() throws Exception {
        stage("no account data for an unconfirmed deposit", () -> {
            for (Trader trader : List.of(maker, taker)) {
                trader.stopChainStatusSubscription();
                trader.exchanges.clear();
                trader.received.clear();
                trader.inbox.clear();
            }
            // Stage 18's trade, if it ran, holds a lock until its reclaim
            if (committedSetupTradeId != null) {
                mineUntilTheMakersDepositIsReclaimed(committedSetupTradeId);
                awaitSpent(maker, makersCoinsOfCommittedSetup, "the reclaim of stage 18's trade spends its coins");
                log.info("TC02 maker's coins {} of stage 18's trade are spent by its reclaim",
                        makersCoinsOfCommittedSetup);
            }
            fundBothWallets();
            createTrades();

            takeTheOffer();
            LockSnapshot lockedBefore = lockSnapshot(maker);
            for (Trader receiver : List.of(maker, taker, maker)) {
                handOverTheNextMessage(receiver);
            }
            // Message D: the taker does not sign and publish the DepositTx
            taker.inbox.clear();
            assertThat(maker.trade.getTradeState()).as(describe(maker))
                    .isEqualTo(MuSigTradeState.MAKER_CREATED_PARTIAL_SIGNATURES_AND_SIGNED_DEPOSIT_TX);
            Set<String> tradeCoins = awaitSetupCoinsLocked(maker, lockedBefore, "the maker's trade locks coins");
            log.info("TC02 maker locked coins {} before this trade and {} with it", lockedBefore.coins(), tradeCoins);

            SendAccountPayloadAndDepositTxMessage garbage = new SendAccountPayloadAndDepositTxMessage(
                    StringUtils.createUid(),
                    taker.trade.getId(),
                    MuSigProtocol.VERSION,
                    taker.networkId,
                    maker.networkId,
                    new ByteArray("not a deposit tx".getBytes(StandardCharsets.UTF_8)),
                    taker.trade.getTaker().getAccountPayload().orElseThrow());
            TradeMessage delivered = TradeMessage.fromProto(garbage.toValueProto(false));
            maker.received.add(delivered);
            maker.protocol.handle(delivered);

            assertThat(maker.trade.getTradeState()).as(describe(maker))
                    .isEqualTo(MuSigTradeState.MAKER_RECEIVED_ACCOUNT_PAYLOAD_AND_DEPOSIT_TX);
            assertThat(maker.trade.getPeer().getAccountPayload()).as(describe(maker)).isPresent();
            assertThat(taker.inbox).as("messages of the maker to the taker")
                    .noneMatch(SendAccountPayloadMessage.class::isInstance);
            assertThat(env.isInMempool(knownDepositTxId())).as("the DepositTx in the mempool").isFalse();

            String depositTxId = knownDepositTxId();
            List<MuSigDepositTxStatus> snapshots = mineUntilTheMakersDepositIsReclaimed(maker.trade.getId()).stream()
                    .filter(status -> status.txId().equals(depositTxId))
                    .toList();
            assertThat(maker.tradeStatus().depositTimeout()).isEqualTo(MuSigDaemonTradeStatus.DepositTimeout.RECLAIMED);
            // The fact on which the maker's send depends (MuSigTradeService.onDepositTxStatus fires the confirmation
            // only for a confirmed snapshot without a conflict): the maker's musigd never reported one for this
            // DepositTx, and it reported the reclaim as a conflicting spend
            assertThat(snapshots).as("the maker's chain watch of DepositTx %s", depositTxId).isNotEmpty()
                    .noneMatch(status -> status.isConfirmed() && !status.depositConflicted())
                    .anyMatch(MuSigDepositTxStatus::depositConflicted);
            awaitSpent(maker, tradeCoins, "the reclaim spends the maker's coins of the trade");
            // A smoke check only: the harness hands no snapshot to the protocol, the assertion of the snapshots above
            // and the unit tests of the maker's confirmation carry the claim
            assertThat(taker.inbox).as("messages of the maker to the taker")
                    .noneMatch(SendAccountPayloadMessage.class::isInstance);
        });
    }

    // step-failures.md rule 24a against two real musigd, with the Swap Tx roles in which a restarted daemon answers the
    // maker's repeated GetPartialSignatures differently
    @Test
    @Order(21)
    void aBuyerAsMakerCompletesItsStepAfterACrashOfBothProcesses() throws Exception {
        stage("crash of a buyer as maker after message D", () -> crashTheMakerAfterMessageD(Direction.BUY));
    }

    @Test
    @Order(22)
    void aSellerAsMakerCompletesItsStepAfterACrashOfBothProcesses() throws Exception {
        stage("crash of a seller as maker after message D", () -> crashTheMakerAfterMessageD(Direction.SELL));
    }

    // Message D left and the taker published the DepositTx, then the maker's bisq2 and musigd are killed. The stored
    // trade is the one of the marker write. Its restart runs message C again, message D leaves with the same content,
    // and the maker goes on up to its own Warning Tx, whose txid came with the first answer of the daemon only
    private void crashTheMakerAfterMessageD(Direction makersDirection) throws Exception {
        SetupTradeMessage_D first = openTradesUntilTheTakerPublishedTheDeposit(makersDirection);
        String depositTxId = taker.trade.getDepositTxId();
        bisq.trade.mu_sig.messages.grpc.PartialSignaturesMessage firstAnswer =
                maker.trade.getMyself().getMyPartialSignaturesMessage().orElseThrow();

        // The crash of both processes of the maker
        MuSigTrade restored = MuSigTrade.fromProto(maker.storedWithTheMarker);
        restored.setProtocolVersion(restored.getContract().getTradeProtocolVersion());
        assertThat(restored.getId()).isEqualTo(taker.trade.getId());
        assertThat(restored.getTradeState())
                .isEqualTo(MuSigTradeState.MAKER_INITIALIZED_TRADE_AND_CREATED_NONCE_SHARES);
        assertThat(restored.isCommitted()).isTrue();
        assertThat(restored.getEventQueue()).hasSize(1).allMatch(SetupTradeMessage_C.class::isInstance);
        maker.trade = restored;
        maker.protocol = createMakersProtocol(makersDirection);
        env.killAndRestartDaemon("maker");
        MusigdE2eEnvironment.await("the maker's wallet is open again", WAIT, () -> Optional.of(
                join(maker.wallet.openOrCreateWallet(PASSWORD))).filter(OpenOrCreateWalletResponse::getSuccess));
        MusigdE2eEnvironment.await("the maker's trade is live again", WAIT, () -> Optional.of(maker.tradeStatus())
                .filter(status -> status.status() == MuSigDaemonTradeStatus.Status.LIVE));

        // The replay of message C reads no tip, unlike the taker's publish after its restart: the restarted daemon
        // watches the reloaded live trade again from its store, and the deposit clock of the trade already runs, so
        // SignDepositTx skips the tip and GetPartialSignatures never reads it (bisq-musig sign_deposit_tx,
        // durable_trades.rs track). No retry follows, and the request counts below stay exact
        maker.protocol.continueTrade(() -> false);

        assertThat(maker.trade.getTradeState()).as(describe(maker))
                .isEqualTo(MuSigTradeState.MAKER_CREATED_PARTIAL_SIGNATURES_AND_SIGNED_DEPOSIT_TX);
        assertThat(maker.trade.findDaemonProblem()).as(describe(maker)).isEmpty();
        assertThat(maker.trade.getEventQueue()).isEmpty();
        // Only the replay asked for the status. The published DepositTx is no reclaim for the restarted daemon
        assertThat(maker.sentRequests("GetTradeStatus", GetTradeStatusRequest.class)).hasSize(1);
        assertThat(maker.trade.daemonTradeStatusObservable().get()).isNotNull()
                .satisfies(status -> {
                    assertThat(status.status()).isEqualTo(MuSigDaemonTradeStatus.Status.LIVE);
                    assertThat(status.depositTimeout()).isEqualTo(MuSigDaemonTradeStatus.DepositTimeout.NONE);
                });
        assertThat(maker.trade.getDepositTxId()).isEqualTo(depositTxId);
        assertThat(maker.trade.getMyself().getMyPartialSignaturesMessage()).contains(firstAnswer);
        // The daemon did restart: its answer has no txids, and the one of a buyer has the seller's sighash
        List<PartialSignaturesMessage> answers = maker.answers("GetPartialSignatures", PartialSignaturesMessage.class);
        log.info("TC02 maker GetPartialSignatures answers: {}",
                answers.stream().map(MusigdTradeE2eTest::describeSignatures).toList());
        assertThat(answers).hasSize(2);
        assertThat(answers.get(0).hasContractualTxIds()).isTrue();
        assertThat(answers.get(1).hasContractualTxIds()).isFalse();
        assertThat(answers.get(0).hasSwapTxInputSighash()).isEqualTo(makersDirection.isSell());
        assertThat(answers.get(1).hasSwapTxInputSighash()).isTrue();

        SetupTradeMessage_D replayed = (SetupTradeMessage_D) taker.inbox.poll();
        assertThat(replayed).as("message D of the replay").isNotNull();
        assertThat(replayed.getPartialSignatures()).isEqualTo(first.getPartialSignatures());
        assertThat(replayed.getDepositPsbt()).isEqualTo(first.getDepositPsbt());

        // A taker which applied the first one drops the copy
        int signDepositTxCalls = taker.sentRequests("SignDepositTx", DepositTxSignatureRequest.class).size();
        taker.protocol.handle(replayed);
        assertThat(taker.trade.getTradeState()).as(describe(taker))
                .isEqualTo(MuSigTradeState.TAKER_SIGNED_AND_PUBLISHED_DEPOSIT_TX);
        assertThat(taker.trade.findDaemonProblem()).as(describe(taker)).isEmpty();
        assertThat(taker.trade.getEventQueue()).isEmpty();
        assertThat(taker.sentRequests("SignDepositTx", DepositTxSignatureRequest.class)).hasSize(signDepositTxCalls);
        // The daemon of a taker which did not apply it gives its stored response: the request of the copy is the same
        DepositPsbt repeated = taker.musig.getBlockingStub().signDepositTx(DepositTxSignatureRequest.newBuilder()
                .setTradeId(taker.trade.getId())
                .setPeersPartialSignatures(bisq.trade.mu_sig.messages.grpc.PartialSignaturesMessage
                        .from(replayed.getPartialSignatures()).toProto(true))
                .build());
        assertThat(repeated).isEqualTo(taker.answers("SignDepositTx", DepositPsbt.class).get(0));

        pumpMessages();
        assertThat(maker.trade.getTradeState()).as(describe(maker))
                .isEqualTo(MuSigTradeState.MAKER_RECEIVED_ACCOUNT_PAYLOAD_AND_DEPOSIT_TX);
        int depositHeight = confirmTheDeposit(depositTxId);
        postTheOwnWarningTxAtTheFirstTip(maker, depositHeight, MuSigTradeState.DEPOSIT_TX_CONFIRMED);
    }

    // step-failures.md rule 11a against a real musigd: a message C with a wrong partial signature, which musigd refuses
    // at the marker, holds the maker's setup there. The trade service of the maker, started with the trade from its
    // persisted form as at a restart of the app, reads the status setup and ends the trade only once musigd aborted the
    // setup. The trades of the other stages run on a mocked trade service; here the production one reconciles
    @Test
    @Order(23)
    void aRefusedMessageCAtTheMarkerEndsTheTradeOnlyOnceMusigdAbortedTheSetup() throws Exception {
        stage("the abort decides a refused setup at the marker", () -> {
            fundBothWallets();
            for (Trader trader : List.of(maker, taker)) {
                trader.stopChainStatusSubscription();
                trader.exchanges.clear();
                trader.received.clear();
                trader.inbox.clear();
            }
            Map<Trader, LockSnapshot> lockedBefore = new HashMap<>();
            createTrades();

            lockedBefore.put(taker, lockSnapshot(taker));
            takeTheOffer();
            lockedBefore.put(maker, lockSnapshot(maker));
            for (Trader receiver : List.of(maker, taker)) {
                handOverTheNextMessage(receiver);
            }
            // Message C stays in the maker's inbox, as the stage changes it before the maker handles it
            SetupTradeMessage_C messageC = (SetupTradeMessage_C) maker.inbox.poll();
            assertThat(messageC).as("message C").isNotNull();
            maker.protocol.handle(withAnotherRedirectTxSignature(messageC));
            // The maker's SignDepositTx reads the tip before it checks the signatures. A refusal for the chain backend
            // runs again here, until musigd refuses the signature for good; the expected kept step has no fail-fast
            retryChainBackendKeptStepsWithoutDelivering();

            assertThat(maker.trade.getTradeState()).as(describe(maker))
                    .isEqualTo(MuSigTradeState.MAKER_INITIALIZED_TRADE_AND_CREATED_NONCE_SHARES);
            assertThat(maker.trade.getCommitPosition()).isEqualTo(MuSigCommitPosition.MARKER_WRITTEN);
            assertThat(maker.trade.findDaemonProblem()).as(describe(maker)).hasValueSatisfying(problem -> {
                assertThat(problem.getStep()).isEqualTo("SetupTradeMessage_C");
                assertThat(problem.getDecision()).isEqualTo(MuSigStepDecision.RECONCILE);
                assertThat(problem.getOutcome()).isEqualTo(MusigdOutcome.NOT_APPLIED_PERMANENT);
            });
            log.info("TC02 maker's refused message C: {}", maker.trade.findDaemonProblem());
            assertThat(maker.tradeStatus().status()).isEqualTo(MuSigDaemonTradeStatus.Status.SETUP);
            Map<Trader, Set<String>> setupCoins = new HashMap<>();
            for (Trader trader : List.of(maker, taker)) {
                setupCoins.put(trader, awaitSetupCoinsLocked(trader, lockedBefore.get(trader),
                        "the setup locks coins of the " + trader.role));
                log.info("TC02 {} locked coins {} before the setup and {} with it", trader.role,
                        lockedBefore.get(trader).coins(), setupCoins.get(trader));
            }
            assertThat(taker.inbox).isEmpty();

            maker.trade = MuSigTrade.fromProto(maker.trade.toProto(false));
            maker.trade.setProtocolVersion(MuSigProtocol.VERSION);
            maker.trade.setBurningmanSnapshot(MuSigTestTrades.SNAPSHOT);
            assertThat(maker.trade.getEventQueue()).hasSize(1);
            // What musigd reported when the trade ended; the release of the ended setup comes after it
            AtomicReference<MuSigDaemonTradeStatus.Status> statusAtTheEnd = new AtomicReference<>();
            Pin statePin = maker.trade.tradeStateObservable().addObserver(state -> {
                if (state == MuSigTradeState.FAILED) {
                    statusAtTheEnd.compareAndSet(null, maker.tradeStatus().status());
                }
            });
            MuSigTradeService tradeService = maker.startTradeService(maker.trade);
            try {
                MusigdE2eEnvironment.await("the maker's trade ends", WAIT,
                        () -> Optional.of(maker.trade.getTradeState()).filter(MuSigTradeState.FAILED::equals));
                MusigdE2eEnvironment.await("musigd's status at the end", WAIT,
                        () -> Optional.ofNullable(statusAtTheEnd.get()));
                log.info("TC02 maker's musigd reported {} when the trade ended", statusAtTheEnd.get());
                assertThat(statusAtTheEnd).hasValue(MuSigDaemonTradeStatus.Status.ABORTED);
                MusigdE2eEnvironment.await("the report of the maker", WAIT,
                        () -> Optional.of(taker.inbox.size()).filter(size -> size > 0));
            } finally {
                statePin.unbind();
                // Its shutdown leaves the polls of the daemon info running
                tradeService.getMuSigDaemonInfoProvider().stop();
                tradeService.shutdown().get(30, TimeUnit.SECONDS);
            }

            assertThat(taker.inbox).hasSize(1);
            pumpMessages();
            assertThat(taker.trade.getTradeState()).as(describe(taker)).isEqualTo(MuSigTradeState.FAILED_AT_PEER);
            MuSigSetupRelease.Answer takersRelease = release(taker);
            assertThat(takersRelease.outcome()).isEqualTo(MuSigSetupRelease.Outcome.RELEASED);
            assertThat(takersRelease.releasedCoins()).as("the coins of the taker's setup %s", setupCoins.get(taker))
                    .isEqualTo(setupCoins.get(taker).size());
            for (Trader trader : List.of(maker, taker)) {
                awaitUnlocked(trader, setupCoins.get(trader), "the coins of the " + trader.role + " are unlocked");
                assertThat(trader.tradeStatus().status()).isEqualTo(MuSigDaemonTradeStatus.Status.ABORTED);
            }
        });
    }

    // step-failures.md rule 3 against two real musigd: the taker's bisq2 and musigd end after the broadcast, and the next
    // start publishes again. The new daemon holds no response of the old one
    @Test
    @Order(24)
    void aBuyerAsTakerPublishesAgainAfterACrashOfBothProcesses() throws Exception {
        stage("crash of a buyer as taker after the publish", () -> crashTheTakerAfterThePublish(Direction.SELL, false));
    }

    @Test
    @Order(25)
    void aSellerAsTakerPublishesAgainWhenTheDepositConfirmedBeforeTheRestart() throws Exception {
        stage("crash of a seller as taker and the confirmation", () -> crashTheTakerAfterThePublish(Direction.BUY, true));
    }

    // deposit-confirmation.md rule 8 against two real musigd: a buyer taker which published the DepositTx and withholds
    // its message leaves the seller maker without its data. The maker's own confirmation moves it to
    // DEPOSIT_TX_CONFIRMED without a send, its daemon posts the maker's own Warning Tx from the first tip after the
    // warning lock, and the taker follows its daemon to it. The message which then comes late stores the taker's data
    // and moves no state (rule 8b); the trade service, which sends the maker's data after such a store, is covered by
    // MuSigTradeServiceTest
    @Test
    @Order(26)
    void aMakerWhoseTakerWithholdsTheDepositMessageReachesItsOwnWarningTx() throws Exception {
        stage("maker without the taker's message", () -> {
            openTradesUntilTheTakerPublishedTheDeposit(Direction.SELL);
            String depositTxId = taker.trade.getDepositTxId();
            TradeMessage withheld = maker.inbox.poll();
            assertThat(withheld).as("the taker's message to the maker")
                    .isInstanceOf(SendAccountPayloadAndDepositTxMessage.class);
            assertThat(maker.inbox).isEmpty();
            assertThat(maker.trade.getTradeState()).as(describe(maker))
                    .isEqualTo(MuSigTradeState.MAKER_CREATED_PARTIAL_SIGNATURES_AND_SIGNED_DEPOSIT_TX);
            assertThat(maker.trade.getDepositTxId()).isEqualTo(depositTxId);
            int partialSignaturesCalls = maker.sentRequests("GetPartialSignatures", PartialSignaturesRequest.class)
                    .size();
            int signDepositTxCalls = maker.sentRequests("SignDepositTx", DepositTxSignatureRequest.class).size();

            for (Trader trader : List.of(maker, taker)) {
                trader.startChainStatusSubscription();
            }
            env.mine(1);
            int depositHeight = env.blockCount();
            for (Trader trader : List.of(maker, taker)) {
                MusigdE2eEnvironment.await(trader.role + " deposit confirmed", WAIT,
                        () -> trader.depositStatuses.stream()
                                .filter(status -> status.txId().equals(depositTxId))
                                .filter(MuSigDepositTxStatus::isConfirmed)
                                .findAny());
                trader.protocol.handle(new DepositTxConfirmedEvent());
                assertThat(trader.trade.getTradeState()).as(describe(trader))
                        .isEqualTo(MuSigTradeState.DEPOSIT_TX_CONFIRMED);
                assertThat(trader.trade.getPeer().getAccountPayload()).as(describe(trader)).isEmpty();
            }
            assertThat(taker.inbox).as("messages of the maker to the taker").isEmpty();

            postTheOwnWarningTxAtTheFirstTip(maker, depositHeight, MuSigTradeState.DEPOSIT_TX_CONFIRMED);
            env.mine(1);
            MusigdE2eEnvironment.await("maker daemon in SellersWarning", WAIT,
                    () -> Optional.of(maker.tradeStatus()).filter(status -> status.state().equals("SellersWarning")));
            followTheDaemon(taker, "SellersWarning", MuSigTradeState.PEERS_WARNING_TX_SEEN);

            maker.protocol.handle(withheld);
            assertThat(maker.trade.getTradeState()).as(describe(maker))
                    .isEqualTo(MuSigTradeState.OWN_WARNING_TX_POSTED);
            assertThat(maker.trade.getPeer().getAccountPayload()).as(describe(maker)).isPresent();
            assertThat(taker.inbox).as("messages of the maker to the taker").isEmpty();
            for (Trader trader : List.of(maker, taker)) {
                assertThat(trader.sentRequests("CloseTrade", CloseTradeRequest.class)).as(trader.role).isEmpty();
            }
            // Moving on without the taker's message and storing it late make no signing call to the maker's daemon
            assertThat(maker.sentRequests("GetPartialSignatures", PartialSignaturesRequest.class))
                    .hasSize(partialSignaturesCalls);
            assertThat(maker.sentRequests("SignDepositTx", DepositTxSignatureRequest.class))
                    .hasSize(signDepositTxCalls);
            assertThat(maker.sentRequests("SignSwapTx", SwapTxSignatureRequest.class)).isEmpty();
        });
    }

    // trade-restrictions.md rule 1a against two real musigd: under a restriction the seller's trade holds the buyer's
    // message E and makes no call to its musigd, and at the lift the held E runs SignSwapTx once. Then the buyer's trade
    // holds the seller's message F, and at its lift hands the key share to its musigd with CloseTrade, and both trades
    // close cooperatively. The lift is the call which the trade service makes when a restriction ends
    // (MuSigProtocol.continueTrade); the order of that call with the daemon status check and the deposit observation
    // of the trade service is covered by the tests against the gRPC test daemon only
    @Test
    @Order(27)
    void heldPaymentMessagesRunOnceAtTheLiftAgainstMusigd() throws Exception {
        stage("held messages run at the lift", () -> {
            fundBothWallets();
            // The maker sells (createTrades), so the taker is the buyer
            openTradesUntilTheDepositIsConfirmed();

            maker.tradeRestricted = true;
            taker.protocol.handle(new PaymentInitiatedEvent());
            pumpMessages();
            assertThat(taker.trade.getTradeState()).as(describe(taker))
                    .isEqualTo(MuSigTradeState.BUYER_INITIATED_PAYMENT);
            assertThat(maker.received).filteredOn(PaymentInitiatedMessage_E.class::isInstance).hasSize(1);
            assertThat(maker.trade.getTradeState()).as(describe(maker))
                    .isEqualTo(MuSigTradeState.DEPOSIT_TX_CONFIRMED);
            assertThat(maker.trade.getEventQueue()).singleElement().isInstanceOf(PaymentInitiatedMessage_E.class);
            assertThat(maker.sentRequests("SignSwapTx", SwapTxSignatureRequest.class)).isEmpty();

            maker.tradeRestricted = false;
            maker.liftRestriction();
            // The seller's SignSwapTx reads the tip, so it can meet a stop of musigd's filter node
            retryChainBackendKeptStepsWithoutDelivering();
            assertThat(maker.trade.getTradeState()).as(describe(maker))
                    .isEqualTo(MuSigTradeState.SELLER_RECEIVED_INITIATED_PAYMENT_MESSAGE);
            assertThat(maker.trade.getEventQueue()).isEmpty();
            assertThat(maker.answers("SignSwapTx", SwapTxSignatureResponse.class)).hasSize(1);
            // A second lift finds nothing to run
            int signSwapTxCalls = maker.sentRequests("SignSwapTx", SwapTxSignatureRequest.class).size();
            maker.liftRestriction();
            assertThat(maker.sentRequests("SignSwapTx", SwapTxSignatureRequest.class)).hasSize(signSwapTxCalls);

            taker.tradeRestricted = true;
            maker.protocol.handle(new PaymentReceiptConfirmedEvent());
            pumpMessages();
            assertThat(maker.trade.getTradeState()).as(describe(maker))
                    .isEqualTo(MuSigTradeState.SELLER_CONFIRMED_PAYMENT_RECEIPT);
            assertThat(taker.received).filteredOn(PaymentReceivedMessage_F.class::isInstance).hasSize(1);
            assertThat(taker.trade.getTradeState()).as(describe(taker))
                    .isEqualTo(MuSigTradeState.BUYER_INITIATED_PAYMENT);
            assertThat(taker.trade.getEventQueue()).singleElement().isInstanceOf(PaymentReceivedMessage_F.class);
            assertThat(taker.sentRequests("CloseTrade", CloseTradeRequest.class)).isEmpty();

            taker.tradeRestricted = false;
            taker.liftRestriction();
            pumpMessages();
            assertThat(taker.trade.getTradeState()).as(describe(taker))
                    .isEqualTo(MuSigTradeState.BUYER_CLOSED_TRADE);
            assertThat(maker.trade.getTradeState()).as(describe(maker))
                    .isEqualTo(MuSigTradeState.SELLER_CLOSED_TRADE);
            for (Trader trader : List.of(maker, taker)) {
                assertThat(trader.trade.getEventQueue()).as(trader.role).isEmpty();
                assertThat(trader.sentRequests("CloseTrade", CloseTradeRequest.class)).as(trader.role).hasSize(1);
                MuSigDaemonTradeStatus status = trader.tradeStatus();
                log.info("TC02 {} daemon trade status after the held messages: {}", trader.role, status);
                assertThat(status.state()).as(trader.role).isEqualTo("TradeClosed:Cooperative");
            }
        });
    }

    // seller-release-cutoff.md rules 1 and 2 against two real musigd: the cutoff of bisq2 is the tip from which the
    // seller's musigd sends the Swap Tx at once after message F. Regtest has a swap margin of 1 and g_wait 1, so a
    // release one block before the cutoff is due at the cutoff, and a release at the cutoff is due at once. Message F
    // does not reach the buyer, so only the seller's daemon decides; no block is mined after the release.
    @Test
    @Order(28)
    void theSellersDaemonSendsTheSwapTxAtOnceFromTheCutoffOfTheLateReleaseStage() throws Exception {
        stage("release before the cutoff", () -> {
            fundBothWallets();
            // The maker sells (createTrades), so the taker is the buyer
            int depositHeight = openTradesUntilTheDepositIsConfirmed();
            mineOneByOneUpTo(maker, depositHeight + 2);
            MuSigSellerReleaseTiming.Assessment timing = assessTheMakersRelease(depositHeight + 2);
            assertThat(timing.stage()).isEqualTo(MuSigSellerReleaseTiming.Stage.DEADLINE_NEAR);
            assertThat(timing.cutoffTip()).contains(depositHeight + 3);

            releaseTheMakersKeyShareWithoutDeliveringF();

            MuSigDaemonTradeStatus status = maker.tradeStatus();
            log.info("TC02 maker daemon trade status after F one block before the cutoff: {}", status);
            assertThat(env.blockCount()).isEqualTo(depositHeight + 2);
            assertThat(status.state()).isEqualTo("SellerReadyToRelease");
            // The two stages pin musigd's regtest cutoff from both sides: this one fails if musigd's cutoff is earlier
            // than bisq2's (swapDueTip below h_D + 3), the next one if it is later (no Swap Tx at h_D + 3 without a
            // block)
            assertThat(status.swapDueTip()).isEqualTo((long) timing.cutoffTip().orElseThrow());
            assertThat(findSpendInTheMempool(maker.trade.getDepositTxId())).isEmpty();
        });
        stage("release at the cutoff", () -> {
            fundBothWallets();
            int depositHeight = openTradesUntilTheDepositIsConfirmed();
            mineOneByOneUpTo(maker, depositHeight + 3);
            MuSigSellerReleaseTiming.Assessment timing = assessTheMakersRelease(depositHeight + 3);
            assertThat(timing.stage()).isEqualTo(MuSigSellerReleaseTiming.Stage.PAST_CUTOFF);
            assertThat(timing.cutoffTip()).contains(depositHeight + 3);

            releaseTheMakersKeyShareWithoutDeliveringF();

            String swapTxId = MusigdE2eEnvironment.await("the seller's Swap Tx in the mempool at tip "
                    + env.blockCount(), WAIT, () -> findSpendInTheMempool(maker.trade.getDepositTxId()));
            MuSigDaemonTradeStatus status = MusigdE2eEnvironment.await("the seller's daemon closed by force", WAIT,
                    () -> Optional.of(maker.tradeStatus()).filter(s -> s.state().equals("TradeClosed:Forced")));
            log.info("TC02 maker daemon trade status after F at the cutoff: {}, Swap Tx {}", status, swapTxId);
            assertThat(env.blockCount()).isEqualTo(depositHeight + 3);
        });
    }

    // The stage which the seller's receipt step shows for the maker's newest snapshot at the tip, as the trade service
    // assesses it with a current regtest view
    private MuSigSellerReleaseTiming.Assessment assessTheMakersRelease(int tip) {
        MuSigDepositTxStatus snapshot = takeTheSnapshotAtTip(maker, tip);
        assertThat(snapshot.tipHeight()).isEqualTo(tip);
        return MuSigSellerReleaseTiming.assess(Optional.of(snapshot), true, true, Optional.of(BitcoinNetwork.REGTEST),
                Optional.of(maker.tradeStatus()));
    }

    private void releaseTheMakersKeyShareWithoutDeliveringF() {
        taker.protocol.handle(new PaymentInitiatedEvent());
        pumpMessages();
        maker.protocol.handle(new PaymentReceiptConfirmedEvent());
        // The seller's SignSwapTx reads the tip; message F stays undelivered on purpose
        retryKeptStepsWithoutDelivering();
        taker.inbox.clear();
        assertThat(maker.trade.getTradeState()).as(describe(maker))
                .isEqualTo(MuSigTradeState.SELLER_CONFIRMED_PAYMENT_RECEIPT);
    }

    // The stored trade is the one of the write before the first publish. The message of the first run to the maker is
    // lost with the crash
    private void crashTheTakerAfterThePublish(Direction makersDirection, boolean confirmsBeforeTheRestart)
            throws Exception {
        taker.storedBeforeThePublish = null;
        // As in stage 'own warning tx', message D meets a filter node of musigd which starts again, so the taker's step
        // is kept and the helper runs it again before the crash
        taker.failNextCallOnce = "SignDepositTx";
        openTradesUntilTheTakerPublishedTheDeposit(makersDirection);
        assertThat(taker.failNextCallOnce).as("the injected failure was used").isNull();
        assertThat(taker.retriedSteps).as("the retried steps").contains("SetupTradeMessage_D");
        int signDepositTxCalls = taker.sentRequests("SignDepositTx", DepositTxSignatureRequest.class).size();
        String depositTxId = taker.trade.getDepositTxId();
        TradeMessage lost = maker.inbox.poll();
        assertThat(lost).as("the first run's message to the maker")
                .isInstanceOf(SendAccountPayloadAndDepositTxMessage.class);
        assertThat(maker.inbox).isEmpty();
        if (confirmsBeforeTheRestart) {
            env.mine(1);
        }

        // The crash of both processes of the taker
        MuSigTrade restored = MuSigTrade.fromProto(taker.storedBeforeThePublish);
        restored.setProtocolVersion(restored.getContract().getTradeProtocolVersion());
        assertThat(restored.getId()).isEqualTo(maker.trade.getId());
        assertThat(restored.getTradeState()).isEqualTo(MuSigTradeState.TAKER_SIGNED_DEPOSIT_TX);
        assertThat(restored.isCommitted()).isTrue();
        assertThat(restored.getEventQueue()).isEmpty();
        taker.trade = restored;
        taker.protocol = createTakersProtocol(makersDirection);
        env.killAndRestartDaemon("taker");
        MusigdE2eEnvironment.await("the taker's wallet is open again", WAIT, () -> Optional.of(
                join(taker.wallet.openOrCreateWallet(PASSWORD))).filter(OpenOrCreateWalletResponse::getSuccess));
        MusigdE2eEnvironment.await("the taker's trade is live again", WAIT, () -> Optional.of(taker.tradeStatus())
                .filter(status -> status.status() == MuSigDaemonTradeStatus.Status.LIVE));
        // The first sync after the open has read the block which confirmed the DepositTx
        MusigdE2eEnvironment.await("the taker's wallet is synced again", WAIT, () -> Optional.of(
                join(taker.wallet.isWalletReady())).filter(IsWalletReadyResponse::getReady));

        taker.protocol.continueTrade(() -> false);
        // The restarted daemon reads the tip to refuse a timed out deposit, so its filter node can still be starting
        retryChainBackendKeptStepsWithoutDelivering();

        // The second answer comes from the chain. A stored answer of the first daemon would be without a confirmation
        assertThat(taker.answers("PublishDepositTx", TxConfirmationStatus.class))
                .extracting(TxConfirmationStatus::getNumConfirmations)
                .containsExactly(0, confirmsBeforeTheRestart ? 1 : 0);
        assertThat(taker.trade.getTradeState()).as(describe(taker))
                .isEqualTo(MuSigTradeState.TAKER_SIGNED_AND_PUBLISHED_DEPOSIT_TX);
        assertThat(taker.trade.findDaemonProblem()).as(describe(taker)).isEmpty();
        assertThat(taker.trade.getEventQueue()).isEmpty();
        assertThat(taker.trade.getDepositTxId()).isEqualTo(depositTxId);
        // A refusal for musigd's chain backend adds a request with the same content, not an answer
        List<PublishDepositTxRequest> publishes = taker.sentRequests("PublishDepositTx", PublishDepositTxRequest.class);
        assertThat(publishes).hasSizeGreaterThanOrEqualTo(2).allMatch(publishes.get(0)::equals);
        // The restart signs the DepositTx no more
        assertThat(taker.sentRequests("SignDepositTx", DepositTxSignatureRequest.class)).hasSize(signDepositTxCalls);
        assertThat(env.isInMempool(depositTxId)).isEqualTo(!confirmsBeforeTheRestart);

        assertThat(maker.inbox).singleElement().isInstanceOfSatisfying(SendAccountPayloadAndDepositTxMessage.class,
                message -> {
                    SendAccountPayloadAndDepositTxMessage first = (SendAccountPayloadAndDepositTxMessage) lost;
                    assertThat(message.getDepositTx()).isEqualTo(first.getDepositTx());
                    assertThat(message.getAccountPayload()).isEqualTo(first.getAccountPayload());
                });
        pumpMessages();
        assertThat(maker.trade.getTradeState()).as(describe(maker))
                .isEqualTo(MuSigTradeState.MAKER_RECEIVED_ACCOUNT_PAYLOAD_AND_DEPOSIT_TX);
        confirmTheDeposit(depositTxId);
        assertThat(env.rawTransaction(depositTxId)).contains("\"confirmations\": " + (confirmsBeforeTheRestart ? 2 : 1));
    }

    // Runs the setup message by message and gives message D, running a step kept for the chain backend again after each
    // hand-over; the taker's message to the maker waits in its inbox
    private SetupTradeMessage_D openTradesUntilTheTakerPublishedTheDeposit(Direction makersDirection) {
        fundBothWallets();
        for (Trader trader : List.of(maker, taker)) {
            trader.stopChainStatusSubscription();
            trader.exchanges.clear();
            trader.received.clear();
            trader.inbox.clear();
        }
        createTrades(Optional.empty(), makersDirection);
        takeTheOffer();
        for (Trader receiver : List.of(maker, taker, maker)) {
            handOverTheNextMessage(receiver);
        }
        SetupTradeMessage_D messageD = (SetupTradeMessage_D) taker.inbox.poll();
        assertThat(messageD).as("message D").isNotNull();
        taker.protocol.handle(messageD);
        // SignDepositTx and the taker's PublishDepositTx read the tip
        retryKeptStepsWithoutDelivering();
        assertThat(taker.trade.getTradeState()).as(describe(taker))
                .isEqualTo(MuSigTradeState.TAKER_SIGNED_AND_PUBLISHED_DEPOSIT_TX);
        String depositTxId = taker.trade.getDepositTxId();
        MusigdE2eEnvironment.await("deposit tx " + depositTxId + " in the mempool", WAIT,
                () -> Optional.of(env.isInMempool(depositTxId)).filter(Boolean::booleanValue));
        return messageD;
    }

    // A valid scalar which is no signature of the Redirect Tx, so that only musigd's check of the signatures refuses it
    private static SetupTradeMessage_C withAnotherRedirectTxSignature(SetupTradeMessage_C message) throws Exception {
        return new SetupTradeMessage_C(message.getId(),
                message.getTradeId(),
                message.getProtocolVersion(),
                message.getSender(),
                message.getReceiver(),
                message.getNonceShares(),
                PartialSignatures.fromProto(message.getPartialSignatures().toProto(false).toBuilder()
                        .setPeersRedirectTxInputPartialSignature(ByteString.copyFrom(MuSigTestKeys.scalar(1)))
                        .build()));
    }

    private static MuSigSetupRelease.Answer release(Trader trader) {
        return MuSigSetupRelease.release(trader.trade.getId(), trader.trade.isCommitted(),
                tradeId -> Optional.of(trader.tradeStatus()), trader.musig::getBlockingStub);
    }

    // New confirmed funds in both wallets, as a stage after a closure which paid one trader only
    private void fundBothWallets() {
        for (Trader trader : List.of(maker, taker)) {
            long before = join(trader.wallet.requestBalance()).getConfirmed();
            env.sendToAddress(join(trader.wallet.getUnusedAddress()).getAddress().getAddress(), FUNDING);
            env.mine(1);
            MusigdE2eEnvironment.await(trader.role + " new funds confirmed", WAIT,
                    () -> Optional.of(join(trader.wallet.requestBalance()))
                            .filter(balance -> balance.getConfirmed() >= before + FUNDING));
        }
    }

    // Mines up to the tip one block at a time, each seen by the trader's chain watch: after a burst of blocks the chain
    // engine of an earlier musigd stalled in two of two runs (it fetched the same blocks at each tick and never reported a
    // sync), which is not what these stages test
    private void mineOneByOneUpTo(Trader trader, int tip) {
        while (env.blockCount() < tip) {
            env.mine(1);
            takeTheSnapshotAtTip(trader, env.blockCount());
        }
    }

    // Mines one block at a time, each seen by the maker's chain watch of the trade (see mineOneByOneUpTo), until the
    // maker's musigd reports the trade's deposit inputs RECLAIMED: the deposit deadline, then 6 confirmations of the
    // reclaim. Gives the snapshots of the maker's chain watch, which its stop clears
    private List<MuSigDepositTxStatus> mineUntilTheMakersDepositIsReclaimed(String tradeId) {
        long deadline = maker.tradeStatus(tradeId).depositDeadline();
        assertThat(deadline).as("deposit deadline of trade %s", tradeId).isPositive();
        maker.startChainStatusSubscription(tradeId);
        try {
            while (maker.tradeStatus(tradeId).depositTimeout() != MuSigDaemonTradeStatus.DepositTimeout.RECLAIMED) {
                assertThat((long) env.blockCount())
                        .as("tip; trade %s has its deposit deadline at %s", tradeId, deadline)
                        .isLessThan(deadline + 20);
                env.mine(1);
                int tip = env.blockCount();
                MusigdE2eEnvironment.await("the maker sees tip " + tip + " for trade " + tradeId, WAIT,
                        () -> maker.depositStatuses.stream().anyMatch(status -> status.tipHeight() >= tip)
                                || maker.tradeStatus(tradeId).depositTimeout()
                                == MuSigDaemonTradeStatus.DepositTimeout.RECLAIMED
                                ? Optional.of(tip)
                                : Optional.empty());
            }
            log.info("TC02 maker's musigd reclaimed the deposit inputs of trade {} at tip {} (deadline {})", tradeId,
                    env.blockCount(), deadline);
            return List.copyOf(maker.depositStatuses);
        } finally {
            maker.stopChainStatusSubscription();
        }
    }

    // The trader asks for its own Warning Tx one block before the lock ends (refused without a call, and musigd refuses
    // a direct call with TX_NOT_YET_VALID), then at the first tip. It asks again only after a TX_NOT_YET_VALID refusal,
    // whose text tells the user to try after the next block. Any other outcome ends the stage: an answer which may
    // have applied here was the musigd CBF peer loss (a new bip157 node per wallet sync) in an earlier run. Gives the
    // answers of musigd
    private List<PublishWarningTxResponse> postTheOwnWarningTxAtTheFirstTip(Trader trader,
                                                                         int depositHeight,
                                                                         MuSigTradeState source) {
        assertThat(trader.trade.getTradeState()).as(describe(trader)).isEqualTo(source);
        // Regtest W 5: the Warning Tx is valid from tip depositHeight + 4
        int firstWarningTip = depositHeight + 4;
        mineOneByOneUpTo(trader, firstWarningTip - 1);
        trader.protocol.handle(new PublishOwnWarningTxEvent());
        assertThat(trader.trade.getTradeState()).isEqualTo(source);
        assertThat(trader.trade.ownWarningTxOutcomeObservable().get().status())
                .isEqualTo(MuSigOwnWarningTxOutcome.Status.REFUSED);
        assertThat(trader.sentRequests("PublishWarningTx", PublishWarningTxRequest.class))
                .as("no daemon call before the warning lock ended").isEmpty();
        // The daemon's side of the same boundary: its chain engine has seen the tip one block before the lock ends
        // (mineOneByOneUpTo waits for its snapshot), and it refuses without applying
        try {
            trader.musig.getBlockingStub().withDeadlineAfter(WAIT.toSeconds(), TimeUnit.SECONDS)
                    .publishWarningTx(PublishWarningTxRequest.newBuilder().setTradeId(trader.trade.getId()).build());
            throw new AssertionError("musigd posted the Warning Tx one block before the warning lock ended");
        } catch (StatusRuntimeException e) {
            MusigdException early = MusigdErrors.toMusigdException("PublishWarningTx", e, true);
            assertThat(early.getReason()).as(early.getMessage()).isEqualTo(MusigdReason.TX_NOT_YET_VALID);
            assertThat(early.mayHaveApplied()).isFalse();
        }

        mineOneByOneUpTo(trader, firstWarningTip);
        int[] attempts = {0};
        MuSigOwnWarningTxOutcome outcome = MusigdE2eEnvironment.await(trader.role + " own Warning Tx decided", WAIT,
                () -> {
                    trader.protocol.handle(new PublishOwnWarningTxEvent());
                    attempts[0]++;
                    MuSigOwnWarningTxOutcome result = trader.trade.ownWarningTxOutcomeObservable().get();
                    // In musigd the chain status stream and PublishWarningTx read the same chain watch of the
                    // trade, and mineOneByOneUpTo waited for the snapshot at the tip. So a first TX_NOT_YET_VALID
                    // here is unexpected; it points to a reorg or a changed timelock, not to a lag of the engine
                    log.info("TC02 {} own Warning Tx outcome {} at attempt {}", trader.role, result, attempts[0]);
                    boolean tipNotSeenYet = result.status() == MuSigOwnWarningTxOutcome.Status.REFUSED
                            && result.reason().filter(MusigdReason.TX_NOT_YET_VALID::equals).isPresent();
                    return tipNotSeenYet ? Optional.empty() : Optional.of(result);
                });
        assertThat(outcome).as("%s own Warning Tx outcome (an earlier MAYBE_POSTED here came from the musigd CBF "
                + "peer loss)", trader.role).isEqualTo(MuSigOwnWarningTxOutcome.POSTED);
        assertThat(trader.trade.getTradeState()).isEqualTo(MuSigTradeState.OWN_WARNING_TX_POSTED);
        assertThat(trader.trade.findDaemonProblem()).isEmpty();
        List<PublishWarningTxResponse> answers = trader.answers("PublishWarningTx", PublishWarningTxResponse.class);
        String warningTxId = txId(env.bitcoinCli("decoderawtransaction",
                HexFormat.of().formatHex(answers.get(answers.size() - 1).getWarningTx().toByteArray())));
        assertThat(trader.trade.findOwnWarningTxId()).contains(warningTxId);
        MusigdE2eEnvironment.await("the own Warning Tx " + warningTxId + " in the mempool", WAIT,
                () -> Optional.of(env.isInMempool(warningTxId)).filter(Boolean::booleanValue));
        return answers;
    }

    private record BuyersWarningTx(String txId, int depositHeight) {
    }

    // New trades of both traders up to the confirmed deposit, and the buyer's Warning Tx in the mempool
    private BuyersWarningTx openTradesUntilTheBuyersWarningTxIsInTheMempool() {
        int depositHeight = openTradesUntilTheDepositIsConfirmed();
        // Regtest W 5: the Warning Tx is valid from tip depositHeight + 4. The daemon refuses it with
        // TX_NOT_YET_VALID until its chain engine has seen that tip. One block at a time, as a burst stalled the chain
        // engine (mineOneByOneUpTo)
        mineOneByOneUpTo(taker, depositHeight + 4);
        PublishWarningTxResponse warning = MusigdE2eEnvironment.await("the buyer's Warning Tx is accepted", WAIT,
                () -> Optional.of(taker.musig.getBlockingStub().publishWarningTx(PublishWarningTxRequest.newBuilder()
                        .setTradeId(taker.trade.getId())
                        .build())));
        log.info("TC02 taker posted its Warning Tx ({} bytes, CPFP child {})", warning.getWarningTx().size(),
                warning.hasCpfpChildTx());
        String warningTxId = txId(env.bitcoinCli("decoderawtransaction",
                HexFormat.of().formatHex(warning.getWarningTx().toByteArray())));
        MusigdE2eEnvironment.await("the Warning Tx " + warningTxId + " in the mempool", WAIT,
                () -> Optional.of(env.isInMempool(warningTxId)).filter(Boolean::booleanValue));
        return new BuyersWarningTx(warningTxId, depositHeight);
    }

    // New trades of both traders up to the confirmed deposit; gives the height of the DepositTx
    private int openTradesUntilTheDepositIsConfirmed() {
        for (Trader trader : List.of(maker, taker)) {
            trader.stopChainStatusSubscription();
            trader.exchanges.clear();
            trader.received.clear();
        }
        createTrades();
        taker.protocol.handle(new MuSigTakeOfferEvent());
        pumpMessages();
        String depositTxId = knownDepositTxId();
        MusigdE2eEnvironment.await("deposit tx " + depositTxId + " in the mempool", WAIT,
                () -> Optional.of(env.isInMempool(depositTxId)).filter(Boolean::booleanValue));
        return confirmTheDeposit(depositTxId);
    }

    // Mines the DepositTx in the mempool and gives its height; both trades take the confirmation
    private int confirmTheDeposit(String depositTxId) {
        for (Trader trader : List.of(maker, taker)) {
            trader.startChainStatusSubscription();
        }
        env.mine(1);
        int depositHeight = env.blockCount();
        for (Trader trader : List.of(maker, taker)) {
            MusigdE2eEnvironment.await(trader.role + " deposit confirmed", WAIT,
                    () -> trader.depositStatuses.stream()
                            .filter(status -> status.txId().equals(depositTxId))
                            .filter(MuSigDepositTxStatus::isConfirmed)
                            .findAny());
            // The maker's confirmation sends its account data, which the taker's payment step needs
            trader.protocol.handle(new DepositTxConfirmedEvent());
            pumpMessages();
            assertThat(trader.trade.getTradeState()).as(describe(trader))
                    .isEqualTo(MuSigTradeState.DEPOSIT_TX_CONFIRMED);
        }
        assertThat(taker.trade.getPeer().getAccountPayload()).as(describe(taker)).isPresent();
        return depositHeight;
    }

    // The trade service keeps the newest chain snapshot on the trade (MuSigTradeService.onDepositTxStatus); the step of
    // the own Warning Tx reads the tip and the deposit height from it
    private MuSigDepositTxStatus takeTheSnapshotAtTip(Trader trader, int tip) {
        MuSigDepositTxStatus snapshot = MusigdE2eEnvironment.await(trader.role + " snapshot at tip " + tip, WAIT,
                () -> trader.depositStatuses.stream()
                        .filter(status -> status.txId().equals(trader.trade.getDepositTxId()))
                        .filter(status -> status.tipHeight() >= tip)
                        .reduce((first, second) -> second));
        trader.trade.setDepositTxStatus(snapshot);
        return snapshot;
    }

    // The protocol takes the event which the trade service would derive from the daemon's status (MuSigDaemonClosure):
    // it comes from the state, the role and the status only. The production trade service does not run in this step;
    // stage 23 runs it for a refused setup only, and MuSigTradeServiceTest covers its Warning path wiring
    private void followTheDaemon(Trader trader, String daemonState, MuSigTradeState expected) {
        MuSigDaemonTradeStatus status = MusigdE2eEnvironment.await(trader.role + " daemon in " + daemonState, WAIT,
                () -> Optional.of(trader.tradeStatus()).filter(s -> s.state().equals(daemonState)));
        log.info("TC02 {} daemon trade status {}", trader.role, status);
        trader.protocol.handle(MuSigDaemonClosure.findClosureEvent(trader.trade.getTradeState(), trader == taker,
                status).orElseThrow());
        assertThat(trader.trade.getTradeState()).as(describe(trader)).isEqualTo(expected);
    }

    // A tx in the mempool which spends the given tx
    private Optional<String> findSpendInTheMempool(String txId) {
        Matcher mempool = Pattern.compile("[0-9a-f]{64}").matcher(env.bitcoinCli("getrawmempool"));
        while (mempool.find()) {
            String candidate = mempool.group();
            if (!candidate.equals(txId) && env.rawTransaction(candidate).contains(txId)) {
                return Optional.of(candidate);
            }
        }
        return Optional.empty();
    }

    private static String txId(String decodedTransaction) {
        Matcher matcher = Pattern.compile("\"txid\"\\s*:\\s*\"([0-9a-f]{64})\"").matcher(decodedTransaction);
        assertThat(matcher.find()).as("txid in %s", decodedTransaction).isTrue();
        return matcher.group(1);
    }

    private UserProfile mediatorProfile() {
        NetworkId mediatorNetworkId = new NetworkId(new AddressByTransportTypeMap(Map.of(TransportType.CLEAR,
                new ClearnetAddress("127.0.0.1", 9996))), new PubKey(mediatorKeyPair.getPublic(), "mediator-key"));
        ProofOfWork proofOfWork = new ProofOfWork(mediatorNetworkId.getPubKey().getHash(), 0, null, 1.0, new byte[72], 0);
        return new UserProfile(1, "mediator", proofOfWork, 0, mediatorNetworkId, "", "", "1.0.0");
    }

    // --- Fixture ---

    private void stage(String name, ThrowingRunnable body) throws Exception {
        assumeTrue(previousStagePassed, "an earlier stage failed");
        previousStagePassed = false;
        log.info("TC02 stage '{}' starts", name);
        maker.retriedSteps.clear();
        taker.retriedSteps.clear();
        try {
            body.run();
        } catch (Throwable e) {
            // The run's summary keeps only the first line of each stage line, so that line names the failed check
            log.error("TC02 stage '{}' failed: {}\n{}\n{}\n--- maker musigd log ---\n{}\n--- taker musigd log ---\n{}",
                    name, asOneLine(e), maker.trade == null ? "" : describe(maker),
                    taker.trade == null ? "" : describe(taker), env.logTail("maker", 40), env.logTail("taker", 40));
            throw e;
        }
        log.info("TC02 stage '{}' passed (retried kept steps: maker {}, taker {})", name, maker.retriedSteps,
                taker.retriedSteps);
        previousStagePassed = true;
    }

    // AssertJ puts expected and actual values on lines of their own
    private static String asOneLine(Throwable e) {
        String message = String.valueOf(e.getMessage()).replaceAll("\\s+", " ").strip();
        String shortened = message.length() > 400 ? message.substring(0, 400) + "..." : message;
        return e.getClass().getSimpleName() + " " + shortened;
    }

    @FunctionalInterface
    private interface ThrowingRunnable {
        void run() throws Exception;
    }

    // Delivers the messages each trader sent to the other, one at a time, as the network would, and retries the steps
    // kept for musigd's chain backend (retryChainBackendKeptSteps), delivering what each retry sends. A step kept with
    // RETRY for any other reason fails the stage at once: a stage which expects one uses deliverMessages.
    private void pumpMessages() {
        deliverMessages();
        retryChainBackendKeptSteps(this::deliverMessages);
        failOnAStepKeptForAnotherRetry();
    }

    // Runs what the retry timer of MuSigTradeService runs (onStepKept, runKeptStep) for a step kept with decision RETRY
    // because musigd answered CHAIN_BACKEND_UNAVAILABLE: musigd's filter node stops when its only regtest peer leaves a
    // request unanswered, and the next call starts it again and gets that answer until the new node synced. Any call
    // which reads the tip or the relay floor can meet it, so the pump retries it, and so do the paths which run such a
    // call without the pump, after the delay of the failure policy and bounded by WAIT, counting the retry per trader.
    // As runKeptStep, no kept step of a trader whose trading is restricted runs; the lift of the restriction
    // (liftRestriction) runs it.
    private void retryChainBackendKeptSteps(Runnable afterEachRetry) {
        // stage() logs the states of both traders when the wait fails
        String retries = "the retries of the steps kept while musigd's chain backend gave no tip";
        MusigdE2eEnvironment.await(retries, WAIT, () -> {
            boolean retryPending = false;
            for (Trader trader : List.of(maker, taker)) {
                Optional<MuSigDaemonProblem> problem = findRetry(trader)
                        .filter(p -> p.getReason() == MusigdReason.CHAIN_BACKEND_UNAVAILABLE);
                if (problem.isEmpty() || trader.tradeRestricted) {
                    continue;
                }
                retryPending = true;
                long delay = MuSigStepFailurePolicy.retryDelay(problem.get().getReason(),
                        problem.get().getAttempts()).toMillis();
                if (System.currentTimeMillis() - problem.get().getLastDate() >= delay) {
                    log.info("TC02 {} retries its kept step {} (reason {}, attempt {})", trader.role,
                            problem.get().getStep(), problem.get().getReason(), problem.get().getAttempts());
                    trader.retriedSteps.add(problem.get().getStep());
                    trader.protocol.continueTrade(() -> trader.tradeRestricted);
                    afterEachRetry.run();
                }
            }
            return retryPending ? Optional.empty() : Optional.of(true);
        });
    }

    // For a path which hands the next message over itself
    private void retryChainBackendKeptStepsWithoutDelivering() {
        retryChainBackendKeptSteps(() -> {
        });
    }

    // As pumpMessages for a stage which withholds or changes a message: the retries and the fail-fast, without the
    // delivery
    private void retryKeptStepsWithoutDelivering() {
        retryChainBackendKeptStepsWithoutDelivering();
        failOnAStepKeptForAnotherRetry();
    }

    // The taker's take for a stage which hands the setup messages over one at a time. Its InitTrade reads the wallet's
    // checkpoint, not the chain backend (bisq-musig), so it is not kept for CHAIN_BACKEND_UNAVAILABLE; the
    // retry and the fail-fast run here as after every other hand-over, for uniformity
    private void takeTheOffer() {
        taker.protocol.handle(new MuSigTakeOfferEvent());
        retryKeptStepsWithoutDelivering();
    }

    // Hands the next message in the receiver's inbox over, as the network would, and then runs a step which its handling
    // kept for the chain backend again, so that the next message is in the peer's inbox before the stage polls it. Of
    // the setup steps, SignDepositTx (the maker's on message C, the taker's on D) and the taker's PublishDepositTx read
    // the tip (bisq-musig); GetNonceShares and GetPartialSignatures do not, so the hand-overs of A and B retry
    // for uniformity only
    private void handOverTheNextMessage(Trader receiver) {
        TradeMessage message = receiver.inbox.poll();
        assertThat(message).as("message to the %s", receiver.role).isNotNull();
        receiver.protocol.handle(message);
        retryKeptStepsWithoutDelivering();
    }

    private void failOnAStepKeptForAnotherRetry() {
        for (Trader trader : List.of(maker, taker)) {
            if (trader.tradeRestricted) {
                continue;
            }
            findRetry(trader).ifPresent(problem -> {
                throw new AssertionError("A step kept for a retry with reason " + problem.getReason()
                        + ", which no stage expects here. " + describe(trader));
            });
        }
    }

    private void deliverMessages() {
        int delivered = 0;
        while (!maker.inbox.isEmpty() || !taker.inbox.isEmpty()) {
            for (Trader trader : List.of(maker, taker)) {
                TradeMessage message = trader.inbox.poll();
                if (message != null) {
                    log.info("TC02 {} receives {}", trader.role, message.getClass().getSimpleName());
                    trader.received.add(message);
                    trader.protocol.handle(message);
                    delivered++;
                }
            }
            assertThat(delivered).as("message loop").isLessThan(50);
        }
    }

    private static Optional<MuSigDaemonProblem> findRetry(Trader trader) {
        return trader.trade == null
                ? Optional.empty()
                : trader.trade.findDaemonProblem().filter(p -> p.getDecision() == MuSigStepDecision.RETRY);
    }

    private void createTrades() {
        createTrades(Optional.empty());
    }

    private void createTrades(Optional<UserProfile> mediator) {
        createTrades(mediator, Direction.SELL);
    }

    private void createTrades(Optional<UserProfile> mediator, Direction makersDirection) {
        PaymentMethod<?> paymentMethod = FiatPaymentMethod.fromPaymentRail(FiatPaymentRail.NATIONAL_BANK);
        Market market = new Market("BTC", "EUR", "Bitcoin", "Euro");
        MarketPriceSpec priceSpec = new MarketPriceSpec();
        String offerId = "e2e-offer-" + System.currentTimeMillis();
        NationalBankAccountPayload makersAccount = bankAccount("maker-account", "DE111");
        NationalBankAccountPayload takersAccount = bankAccount("taker-account", "DE222");
        AccountOption makersAccountOption = new AccountOption(paymentMethod,
                OfferOptionUtil.createdSaltedAccountId("maker-account", offerId),
                Optional.of("DE"),
                List.of(),
                Optional.empty(),
                List.of(),
                OfferOptionUtil.createSaltedAccountPayloadHash(makersAccount, offerId));
        MuSigOffer offer = new MuSigOffer(offerId,
                maker.networkId,
                makersDirection,
                market,
                new BaseSideFixedAmountSpec(TRADE_AMOUNT),
                priceSpec,
                List.of(paymentMethod),
                List.of(new CollateralOption(DEPOSIT_FRACTION, DEPOSIT_FRACTION), makersAccountOption),
                MuSigProtocol.VERSION);
        PaymentMethodSpec<?> paymentMethodSpec =
                PaymentMethodSpecUtil.createPaymentMethodSpec(paymentMethod, market.getQuoteCurrencyCode());
        MuSigContract contract = new MuSigContract(System.currentTimeMillis(),
                offer,
                taker.networkId,
                TRADE_AMOUNT,
                QUOTE_AMOUNT,
                paymentMethodSpec,
                OfferOptionUtil.createSaltedAccountPayloadHash(takersAccount, offerId),
                mediator,
                Optional.empty(),
                priceSpec,
                0,
                MuSigTestTrades.SNAPSHOT.getHeight(),
                MuSigTestTrades.SNAPSHOT.getHash());

        boolean isMakerBuyer = makersDirection.isBuy();
        maker.trade = new MuSigTrade(contract, isMakerBuyer, false, maker.identity, offer, taker.networkId, maker.networkId);
        maker.trade.getMaker().setAccountPayload(makersAccount);
        taker.trade = new MuSigTrade(contract, !isMakerBuyer, true, taker.identity, offer, taker.networkId, maker.networkId);
        taker.trade.getTaker().setAccountPayload(takersAccount);
        for (Trader trader : List.of(maker, taker)) {
            trader.trade.setProtocolVersion(MuSigProtocol.VERSION);
            // The regtest developer snapshot of MuSigBurningmanSnapshotService, as on a node without oracle data
            trader.trade.setBurningmanSnapshot(MuSigTestTrades.SNAPSHOT);
        }
        assertThat(maker.trade.getId()).isEqualTo(taker.trade.getId());
        maker.protocol = createMakersProtocol(makersDirection);
        taker.protocol = createTakersProtocol(makersDirection);
        log.info("TC02 trade {}", maker.trade.getId());
    }

    private MuSigProtocol createMakersProtocol(Direction makersDirection) {
        return makersDirection.isBuy()
                ? new MuSigBuyerAsMakerProtocol(maker.serviceProvider, maker.trade)
                : new MuSigSellerAsMakerProtocol(maker.serviceProvider, maker.trade);
    }

    private MuSigProtocol createTakersProtocol(Direction makersDirection) {
        return makersDirection.isBuy()
                ? new MuSigSellerAsTakerProtocol(taker.serviceProvider, taker.trade)
                : new MuSigBuyerAsTakerProtocol(taker.serviceProvider, taker.trade);
    }

    private static NationalBankAccountPayload bankAccount(String id, String accountNr) {
        return new NationalBankAccountPayload(id, "DE", "EUR", Optional.of("Holder " + id), Optional.empty(),
                Optional.empty(), Optional.empty(), Optional.empty(), accountNr, Optional.empty(), Optional.empty());
    }

    // The maker's DepositTx ID after the setup messages. A setup which did not reach the deposit has none; the
    // mempool wait would then retry on a null ID until its timeout
    private String knownDepositTxId() {
        String depositTxId = maker.trade.getDepositTxId();
        assertThat(depositTxId).as("the maker's DepositTx ID after the setup messages; the setup did not reach the "
                + "deposit. %s; %s", describe(maker), describe(taker)).isNotNull();
        return depositTxId;
    }

    private static String describe(Trader trader) {
        MuSigTrade trade = trader.trade;
        return trader.role + ": state=" + trade.getTradeState()
                + " daemonProblem=" + trade.findDaemonProblem().map(Object::toString).orElse("none")
                + " failure=" + trade.getTradeProtocolFailure()
                + " error=" + trade.getErrorMessage()
                + " peersError=" + trade.getPeersErrorMessage();
    }

    private static String describeSignatures(PartialSignaturesMessage message) {
        return message.getAllFields().entrySet().stream()
                .map(e -> e.getKey().getName() + "=" + (e.getValue() instanceof ByteString bytes
                        ? bytes.size() + " bytes"
                        : String.valueOf(e.getValue()).replace('\n', ' ')))
                .toList()
                .toString();
    }

    private static String oneLine(Object proto) {
        return proto.toString().replace('\n', ' ').trim();
    }

    // The outpoints which the trader's wallet holds locked. The stages follow the coins of their own trade: musigd's
    // chain driver keeps acting on the trades of earlier stages (a Redirect reserve released after a mined block), so
    // the locked balance of the wallet can change while a stage runs
    private static Set<String> lockedCoins(Trader trader) {
        return join(trader.wallet.listUtxos()).getUtxosList().stream()
                .filter(Utxo::getIsLocked)
                .map(utxo -> utxo.getTxId() + ":" + utxo.getVout())
                .collect(Collectors.toSet());
    }

    // The locked coins of the trader's wallet, and the number of lines of its musigd log, read before the coins
    private record LockSnapshot(Set<String> coins, int logLines) {
    }

    // Read right before the step which makes the trader's GetNonceShares (the taker's take, the maker's hand-over of
    // message A). The log is read first, so that a release logged after its read can have happened after the coins
    // were read, and none logged before it can
    private LockSnapshot lockSnapshot(Trader trader) {
        int logLines = env.logLines(trader.role).size();
        return new LockSnapshot(lockedCoins(trader), logLines);
    }

    // The coins of the trader's own setup, the inputs of its half of the DepositTx, which musigd locks at
    // GetNonceShares, once all of them are locked. A coin which another trade locks meanwhile is not one of them,
    // and a coin of the setup which is not locked yet is waited for.
    // A coin of the setup which was locked at the snapshot is accepted only once the musigd log shows, after the
    // snapshot, the release of that coin's hold (bisq-musig RESERVE_RELEASED_LOG). musigd's chain driver ends the hold
    // of an earlier trade's Redirect reserve at a sync after the block which makes its closure final, and a stage which
    // mines a block can take the snapshot before that sync and the selection after it. Any other coin locked at the
    // snapshot fails: the wallet selected a coin while another trade held it
    private Set<String> awaitSetupCoinsLocked(Trader trader, LockSnapshot before, String description) {
        Set<String> coins = halfDepositInputs(trader);
        for (String coin : coins) {
            if (before.coins().contains(coin)) {
                Pattern released = Pattern.compile(Pattern.quote(RESERVE_RELEASED_LOG) + ".*\\bcoin="
                        + Pattern.quote(coin) + "(?![0-9])");
                MusigdE2eEnvironment.await(trader.role + ": coin " + coin + " of the setup was locked at the snapshot "
                                + before.coins() + "; waiting for musigd to log the release of its hold after it", WAIT,
                        () -> Optional.of(env.logLines(trader.role))
                                .filter(lines -> lines.subList(Math.min(before.logLines(), lines.size()), lines.size())
                                        .stream().anyMatch(line -> released.matcher(line).find())));
                log.info("TC02 {} setup took coin {}, whose Redirect reserve hold musigd released after the snapshot",
                        trader.role, coin);
            }
        }
        MusigdE2eEnvironment.await(description, WAIT, () -> Optional.of(lockedCoins(trader))
                .filter(locked -> locked.containsAll(coins)));
        return coins;
    }

    private Set<String> halfDepositInputs(Trader trader) {
        byte[] psbt = trader.trade.getMyself().getMyNonceSharesMessage().orElseThrow().getHalfDepositPsbt();
        String decoded = env.bitcoinCli("decodepsbt", Base64.getEncoder().encodeToString(psbt));
        // The unsigned tx comes first; the input maps after it can hold the txs which the inputs spend
        int inputMaps = decoded.indexOf("\"inputs\"");
        Matcher input = PSBT_INPUT.matcher(inputMaps < 0 ? decoded : decoded.substring(0, inputMaps));
        Set<String> coins = new HashSet<>();
        while (input.find()) {
            coins.add(input.group(1) + ":" + input.group(2));
        }
        assertThat(coins).as("the inputs of the %s's half deposit", trader.role).isNotEmpty();
        return coins;
    }

    // Spent coins are no unspent outputs of the wallet, so none of them is locked either
    private static void awaitSpent(Trader trader, Set<String> coins, String description) {
        MusigdE2eEnvironment.await(description, WAIT, () -> Optional.of(join(trader.wallet.listUtxos())
                        .getUtxosList().stream()
                        .map(utxo -> utxo.getTxId() + ":" + utxo.getVout())
                        .collect(Collectors.toSet()))
                .filter(unspent -> coins.stream().noneMatch(unspent::contains)));
    }

    private static void awaitUnlocked(Trader trader, Set<String> coins, String description) {
        MusigdE2eEnvironment.await(description, WAIT, () -> Optional.of(lockedCoins(trader))
                .filter(locked -> coins.stream().noneMatch(locked::contains)));
    }

    private static <T> T join(CompletableFuture<T> future) {
        try {
            return future.get(30, TimeUnit.SECONDS);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static final class Exchange {
        private final String method;
        private volatile Object request;
        private volatile Object response;

        private Exchange(String method) {
            this.method = method;
        }
    }

    /**
     * One trader: the bisq2 clients of its musigd, the mocked services around its protocol, its trade and the
     * messages the peer sent to it.
     */
    private static final class Trader {
        private final String role;
        private final MusigGrpcClient musig;
        private final WalletGrpcClient wallet;
        private final MuSigDaemonInfoProvider daemonInfo;
        private final ServiceProvider serviceProvider;
        private final KeyPair keyPair = KeyGeneration.generateDefaultEcKeyPair();
        private final NetworkId networkId;
        private final Identity identity;
        private final Queue<TradeMessage> inbox = new ArrayDeque<>();
        private final List<MuSigDepositTxStatus> depositStatuses = new CopyOnWriteArrayList<>();
        private final List<String> chainStatusErrors = new CopyOnWriteArrayList<>();
        private final ScheduledExecutorService timer = Executors.newSingleThreadScheduledExecutor();
        private Trader peer;
        private MuSigTrade trade;
        private MuSigProtocol protocol;
        private TradeChainStatusSubscription chainStatus;
        private volatile boolean holdDepositSigningMarkerOnce;
        // The next call of this method, if not null, fails once as musigd answers it while its chain backend gives no
        // tip
        private volatile String failNextCallOnce;
        // The kept steps which pumpMessages ran again in the current stage, as the trade service's retry timer would
        private final List<String> retriedSteps = new CopyOnWriteArrayList<>();
        // What the mocked trade service answers to isTradeRestricted, as for a halt or a minimum version
        private volatile boolean tradeRestricted;
        // The trade as the completed write of its last deposit signing marker holds it
        private volatile bisq.trade.protobuf.Trade storedWithTheMarker;
        // The trade as the completed write before its last publish holds it
        private volatile bisq.trade.protobuf.Trade storedBeforeThePublish;
        private final Path cookieFile;
        // Every call which the trader's protocol sent to its musigd, with the first answer
        private final List<Exchange> exchanges = new CopyOnWriteArrayList<>();
        private final List<TradeMessage> received = new CopyOnWriteArrayList<>();

        private Trader(String role, Path cookieFile) {
            this.role = role;
            this.cookieFile = cookieFile;
            musig = new MusigGrpcClient(cookieFile);
            musig.initialize().join();
            wallet = new WalletGrpcClient(cookieFile);
            wallet.initialize().join();
            daemonInfo = new MuSigDaemonInfoProvider(cookieFile);
            daemonInfo.start();
            networkId = new NetworkId(new AddressByTransportTypeMap(Map.of(TransportType.CLEAR,
                    new ClearnetAddress("127.0.0.1", "maker".equals(role) ? 9997 : 9998))),
                    new PubKey(keyPair.getPublic(), role + "-key"));
            identity = new Identity(role + "-identity", networkId, new KeyBundle(role + "-key-bundle", keyPair,
                    TorKeyGeneration.generateKeyPair(), I2PKeyGeneration.generateKeyPair()));
            serviceProvider = createServiceProvider();
        }

        // As the trade service resumes the trade when a restriction ends: the queued events with the restriction read
        // under the monitor
        private void liftRestriction() {
            protocol.continueTrade(() -> tradeRestricted);
        }

        // As MuSigTradeService.persistDepositSigningMarker
        private void writeDepositSigningMarker(MuSigTrade trade, MuSigStepGuard guard, Runnable writeAhead) {
            if (holdDepositSigningMarkerOnce) {
                holdDepositSigningMarkerOnce = false;
                log.info("TC02 {} holds the deposit signing marker once", role);
                throw new MuSigWalletNotSyncedException("e2e: the wallet syncs");
            }
            if (!guard.runIfCurrent(() -> {
                writeAhead.run();
                trade.markDepositSigningStarted(System.currentTimeMillis());
                storedWithTheMarker = trade.toProto(false);
            })) {
                throw new IllegalStateException("The deposit signing step is not current anymore");
            }
        }

        // As MuSigTradeService.persistBeforeDepositPublish
        private void writeBeforeThePublish(MuSigTrade trade, MuSigStepGuard guard) {
            if (!guard.runIfCurrent(() -> storedBeforeThePublish = trade.toProto(false))) {
                throw new IllegalStateException("The publish step is not current anymore");
            }
        }

        private ServiceProvider createServiceProvider() {
            MuSigTradeService tradeService = mock(MuSigTradeService.class);
            when(tradeService.getMusigBlockingStub())
                    .thenAnswer(invocation -> musig.getBlockingStub()
                            .withInterceptors(new FailTheNextCallOnce(), new Recorder()));
            when(tradeService.getMusigAsyncStub()).thenAnswer(invocation -> musig.getAsyncStub());
            when(tradeService.findDaemonNetwork()).thenReturn(Optional.of(BitcoinNetwork.REGTEST));
            when(tradeService.isTradeRestricted()).thenAnswer(invocation -> tradeRestricted);
            doAnswer(invocation -> {
                writeDepositSigningMarker(invocation.getArgument(0), invocation.getArgument(1), () -> {
                });
                return null;
            }).when(tradeService).persistDepositSigningMarker(any(), any());
            doAnswer(invocation -> {
                writeDepositSigningMarker(invocation.getArgument(0), invocation.getArgument(1),
                        invocation.getArgument(2));
                return null;
            }).when(tradeService).persistDepositSigningMarker(any(), any(), any());
            doAnswer(invocation -> {
                writeBeforeThePublish(invocation.getArgument(0), invocation.getArgument(1));
                return null;
            }).when(tradeService).persistBeforeDepositPublish(any(), any());
            // A repeated message C asks the real musigd; both methods need the stub above only
            when(tradeService.requestDaemonTradeStatus(any())).thenCallRealMethod();
            doCallRealMethod().when(tradeService).verifyDepositNotReclaimed(any(), any());

            NetworkService networkService = mock(NetworkService.class);
            doAnswer(invocation -> {
                EnvelopePayloadMessage message = invocation.getArgument(0);
                TradeMessage sent = (TradeMessage) message;
                // Through the wire format, so that the peer handles what the network would deliver
                peer.inbox.add(TradeMessage.fromProto(sent.toValueProto(false)));
                log.info("TC02 {} sends {}", role, sent.getClass().getSimpleName());
                return CompletableFuture.completedFuture(new SendMessageResult());
            }).when(networkService).confidentialSend(any(), any(), any());

            UserService userService = mock(UserService.class);
            BannedUserService bannedUserService = mock(BannedUserService.class);
            when(bannedUserService.getBannedUserProfileDataSet()).thenReturn(new ObservableSet<>());
            when(userService.getBannedUserService()).thenReturn(bannedUserService);
            UserProfileService userProfileService = mock(UserProfileService.class);
            UserProfile userProfile = mock(UserProfile.class);
            when(userProfile.getUserName()).thenReturn(role);
            when(userProfileService.findUserProfile(any())).thenReturn(Optional.of(userProfile));
            when(userService.getUserProfileService()).thenReturn(userProfileService);
            UserIdentityService userIdentityService = mock(UserIdentityService.class);
            when(userIdentityService.findUserIdentity(any())).thenReturn(Optional.of(mock(UserIdentity.class)));
            when(userService.getUserIdentityService()).thenReturn(userIdentityService);

            ChatService chatService = mock(ChatService.class);
            MuSigOpenTradeChannelService openTradeChannelService = mock(MuSigOpenTradeChannelService.class);
            when(chatService.getMuSigOpenTradeChannelService()).thenReturn(openTradeChannelService);
            when(openTradeChannelService.findChannelByTradeId(any())).thenReturn(Optional.empty());

            SettingsService settingsService = mock(SettingsService.class);
            when(settingsService.getCloseMyOfferWhenTaken()).thenReturn(new Observable<>(false));

            ServiceProvider provider = mock(ServiceProvider.class);
            when(provider.getMuSigTradeService()).thenReturn(tradeService);
            when(provider.getNetworkService()).thenReturn(networkService);
            when(provider.getUserService()).thenReturn(userService);
            when(provider.getChatService()).thenReturn(chatService);
            when(provider.getSettingsService()).thenReturn(settingsService);
            when(provider.getContractService()).thenReturn(new ContractService(mock(SecurityService.class)));
            return provider;
        }

        // The production trade service with the stored trade, on the mocks of the services around it. The store is
        // not written
        private MuSigTradeService startTradeService(MuSigTrade stored) throws Exception {
            ServiceProvider provider = createServiceProvider();
            when(provider.getChatService().getMuSigOpenTradeChannelService().getChannels())
                    .thenReturn(new ObservableSet<>());
            when(provider.getSettingsService().getNumDaysAfterRedactingTradeData()).thenReturn(new Observable<>(90));
            AlertService alertService = mock(AlertService.class);
            when(alertService.getAuthorizedAlertDataSet()).thenReturn(new ObservableSet<>());
            BondedRolesService bondedRolesService = mock(BondedRolesService.class);
            when(bondedRolesService.getAlertService()).thenReturn(alertService);
            when(provider.getBondedRolesService()).thenReturn(bondedRolesService);
            Persistence<?> persistence = mock(Persistence.class);
            doReturn(CompletableFuture.completedFuture(null)).when(persistence).persistAsync(any());
            PersistenceService persistenceService = mock(PersistenceService.class, invocation -> persistence);
            when(provider.getPersistenceService()).thenReturn(persistenceService);

            MuSigTradeService service = new MuSigTradeService(new MuSigTradeService.Config(cookieFile), provider,
                    AppType.DESKTOP);
            when(provider.getMuSigTradeService()).thenReturn(service);
            service.onWalletSyncedChanged(true, true);
            MuSigTestTrades.addToStore(service, stored);
            service.getMuSigDaemonInfoProvider().start();
            service.initialize().get(30, TimeUnit.SECONDS);
            return service;
        }

        private <Q> List<Q> sentRequests(String method, Class<Q> type) {
            return exchanges.stream().filter(e -> e.method.equals(method)).map(e -> type.cast(e.request)).toList();
        }

        private <R> List<R> answers(String method, Class<R> type) {
            return exchanges.stream().filter(e -> e.method.equals(method) && e.response != null)
                    .map(e -> type.cast(e.response)).toList();
        }

        // Answers the call in place of musigd, with the status and the detail which musigd sends while its chain
        // backend gives no tip. The Recorder runs before it and records the call.
        private final class FailTheNextCallOnce implements ClientInterceptor {
            @Override
            public <Q, R> ClientCall<Q, R> interceptCall(MethodDescriptor<Q, R> method, CallOptions options,
                                                       Channel next) {
                String failing = failNextCallOnce;
                if (failing == null || !failing.equals(method.getBareMethodName())) {
                    return next.newCall(method, options);
                }
                failNextCallOnce = null;
                log.info("TC02 {} answers {} once with CHAIN_BACKEND_UNAVAILABLE", role, failing);
                return new ClientCall<>() {
                    private Listener<R> listener;

                    @Override
                    public void start(Listener<R> listener, Metadata headers) {
                        this.listener = listener;
                    }

                    @Override
                    public void request(int numMessages) {
                    }

                    @Override
                    public void cancel(String message, Throwable cause) {
                    }

                    @Override
                    public void halfClose() {
                        StatusRuntimeException failure = MusigdTestFailures.failure(Status.Code.UNAVAILABLE,
                                Reason.REASON_CHAIN_BACKEND_UNAVAILABLE, Outcome.OUTCOME_NOT_APPLIED_RETRYABLE);
                        listener.onClose(failure.getStatus(), failure.getTrailers());
                    }

                    @Override
                    public void sendMessage(Q message) {
                    }
                };
            }
        }

        // Records what goes on the wire, below the stub and above the cookie channel
        private final class Recorder implements ClientInterceptor {
            @Override
            public <Q, R> ClientCall<Q, R> interceptCall(MethodDescriptor<Q, R> method, CallOptions options,
                                                       Channel next) {
                Exchange exchange = new Exchange(method.getBareMethodName());
                return new ForwardingClientCall.SimpleForwardingClientCall<>(next.newCall(method, options)) {
                    @Override
                    public void start(Listener<R> listener, Metadata headers) {
                        super.start(new ForwardingClientCallListener.SimpleForwardingClientCallListener<>(listener) {
                            @Override
                            public void onMessage(R message) {
                                if (exchange.response == null) {
                                    exchange.response = message;
                                }
                                super.onMessage(message);
                            }
                        }, headers);
                    }

                    @Override
                    public void sendMessage(Q message) {
                        exchange.request = message;
                        exchanges.add(exchange);
                        super.sendMessage(message);
                    }
                };
            }
        }

        private MuSigDaemonTradeStatus tradeStatus() {
            return tradeStatus(trade.getId());
        }

        private MuSigDaemonTradeStatus tradeStatus(String tradeId) {
            return MuSigDaemonTradeStatus.fromProto(musig.getBlockingStub()
                    .getTradeStatus(GetTradeStatusRequest.newBuilder().setTradeId(tradeId).build()));
        }

        // The stream which MuSigTradeService opens for each trade before the deposit confirmation
        private void startChainStatusSubscription() {
            startChainStatusSubscription(trade.getId());
        }

        private void startChainStatusSubscription(String tradeId) {
            chainStatus = new TradeChainStatusSubscription(tradeId, musig::getAsyncStub,
                    new TradeChainStatusSubscription.Listener() {
                        @Override
                        public void onDepositTxStatus(MuSigDepositTxStatus status) {
                            log.info("TC02 {} chain status snapshot {}", role, status);
                            depositStatuses.add(status);
                        }

                        @Override
                        public void onUnavailable(MusigdException error, boolean willRetry) {
                            log.warn("TC02 {} chain status unavailable (retry {}): {}", role, willRetry,
                                    error.toString());
                            chainStatusErrors.add(error.toString());
                        }
                    },
                    (delay, task) -> {
                        var future = timer.schedule(task, delay.toMillis(), TimeUnit.MILLISECONDS);
                        return () -> future.cancel(false);
                    });
            chainStatus.start();
        }

        private void stopChainStatusSubscription() {
            if (chainStatus != null) {
                chainStatus.stop();
                chainStatus = null;
            }
            depositStatuses.clear();
        }

        private void stop() {
            if (chainStatus != null) {
                chainStatus.stop();
            }
            timer.shutdownNow();
            daemonInfo.stop();
            wallet.shutdown();
            musig.shutdown();
        }
    }
}

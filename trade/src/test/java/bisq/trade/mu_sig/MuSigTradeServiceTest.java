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

import bisq.account.accounts.AccountPayload;
import bisq.account.accounts.fiat.NationalBankAccountPayload;
import bisq.account.payment_method.PaymentMethodSpecUtil;
import bisq.account.payment_method.fiat.FiatPaymentMethod;
import bisq.account.payment_method.fiat.FiatPaymentRail;
import bisq.bonded_roles.BondedRoleType;
import bisq.bonded_roles.BondedRolesService;
import bisq.bonded_roles.bonded_role.AuthorizedBondedRole;
import bisq.bonded_roles.bonded_role.AuthorizedBondedRolesService;
import bisq.bonded_roles.release.AppType;
import bisq.bonded_roles.security_manager.alert.AlertService;
import bisq.bonded_roles.security_manager.alert.AlertType;
import bisq.bonded_roles.security_manager.alert.AuthorizedAlertData;
import bisq.chat.ChatService;
import bisq.chat.mu_sig.open_trades.MuSigDisputeAgentType;
import bisq.chat.mu_sig.open_trades.MuSigOpenTradeChannel;
import bisq.chat.mu_sig.open_trades.MuSigOpenTradeChannelService;
import bisq.common.application.ApplicationVersion;
import bisq.common.application.DevMode;
import bisq.common.bitcoin.BitcoinNetwork;
import bisq.common.data.ByteArray;
import bisq.common.fsm.Event;
import bisq.common.fsm.FsmModel;
import bisq.common.market.Market;
import bisq.common.mu_sig.MuSigDaemonInfo;
import bisq.common.mu_sig.MusigdOutcome;
import bisq.common.mu_sig.MusigdReason;
import bisq.common.network.AddressByTransportTypeMap;
import bisq.common.network.ClearnetAddress;
import bisq.common.network.TransportType;
import bisq.common.observable.Observable;
import bisq.common.observable.Pin;
import bisq.common.observable.collection.CollectionObserver;
import bisq.common.observable.collection.ObservableSet;
import bisq.common.timer.Scheduler;
import bisq.contract.ContractService;
import bisq.contract.ContractSignatureData;
import bisq.contract.mu_sig.MuSigContract;
import bisq.i18n.Res;
import bisq.identity.Identity;
import bisq.identity.IdentityService;
import bisq.musigd.protobuf.Network;
import bisq.musigd.protobuf.Outcome;
import bisq.musigd.protobuf.Reason;
import bisq.network.NetworkService;
import bisq.network.SendMessageResult;
import bisq.network.identity.NetworkId;
import bisq.network.identity.NetworkIdWithKeyPair;
import bisq.network.p2p.message.EnvelopePayloadMessage;
import bisq.offer.Direction;
import bisq.offer.amount.spec.BaseSideFixedAmountSpec;
import bisq.offer.mu_sig.MuSigOffer;
import bisq.offer.options.CollateralOption;
import bisq.offer.price.spec.MarketPriceSpec;
import bisq.persistence.PersistableStoreResolver;
import bisq.persistence.Persistence;
import bisq.persistence.PersistenceService;
import bisq.persistence.backup.MaxBackupSize;
import bisq.persistence.backup.RestoreService;
import bisq.security.SignatureUtil;
import bisq.security.keys.I2PKeyGeneration;
import bisq.security.keys.KeyBundle;
import bisq.security.keys.KeyGeneration;
import bisq.security.keys.PubKey;
import bisq.security.keys.TorKeyGeneration;
import bisq.security.pow.ProofOfWork;
import bisq.settings.SettingsService;
import bisq.support.arbitration.mu_sig.MuSigArbitrationRequest;
import bisq.support.dispute.mu_sig.MuSigDisputeCasePaymentDetailsRequest;
import bisq.support.mediation.MediationCaseState;
import bisq.support.mediation.MediationPayoutDistributionType;
import bisq.support.mediation.MediationResultReason;
import bisq.support.mediation.mu_sig.MuSigMediationResult;
import bisq.support.mediation.mu_sig.MuSigMediationResultService;
import bisq.support.mediation.mu_sig.MuSigMediationStateChangeMessage;
import bisq.trade.LockWaits;
import bisq.trade.MuSigDisputeState;
import bisq.trade.ServiceProvider;
import bisq.trade.TradeRestrictedException;
import bisq.trade.exceptions.TradeProtocolException;
import bisq.trade.exceptions.TradeProtocolFailure;
import bisq.trade.mu_sig.MuSigSellerReleaseTiming.Stage;
import bisq.trade.mu_sig.events.MuSigTradeEvent;
import bisq.trade.mu_sig.events.blockchain.DepositTxConfirmedEvent;
import bisq.trade.mu_sig.events.buyer.BuyersCloseTradeTimeoutEvent;
import bisq.trade.mu_sig.events.mediation.CustomPayoutFinalizationEvent;
import bisq.trade.mu_sig.events.buyer.PaymentInitiatedEvent;
import bisq.trade.mu_sig.events.mediation.MediationResultAcceptedEvent;
import bisq.trade.mu_sig.events.seller.PaymentReceiptConfirmedEvent;
import bisq.trade.mu_sig.events.taker.MuSigTakeOfferEvent;
import bisq.trade.mu_sig.events.taker.PublishDepositTxEvent;
import bisq.trade.mu_sig.events.warning_path.PeersWarningTxSeenEvent;
import bisq.trade.mu_sig.grpc.MuSigDaemonInfoProvider;
import bisq.trade.mu_sig.grpc.MusigGrpcClient;
import bisq.trade.mu_sig.handler.MuSigStepGuard;
import bisq.trade.mu_sig.messages.grpc.CustomPayoutPsbt;
import bisq.trade.mu_sig.messages.grpc.ContractualTxIds;
import bisq.trade.mu_sig.messages.grpc.DepositPsbt;
import bisq.trade.mu_sig.messages.grpc.PartialSignaturesMessage;
import bisq.trade.mu_sig.messages.network.CooperativeClosureMessage_G;
import bisq.trade.mu_sig.messages.network.MuSigCustomPayoutPsbtMessage;
import bisq.trade.mu_sig.messages.network.MuSigMediationResultRejectionMessage;
import bisq.trade.mu_sig.messages.network.MuSigReportErrorMessage;
import bisq.trade.mu_sig.messages.network.PaymentInitiatedMessage_E;
import bisq.trade.mu_sig.messages.network.PaymentReceivedMessage_F;
import bisq.trade.mu_sig.messages.network.SendAccountPayloadAndDepositTxMessage;
import bisq.trade.mu_sig.messages.network.SendAccountPayloadMessage;
import bisq.trade.mu_sig.messages.network.SetupTradeMessage_A;
import bisq.trade.mu_sig.messages.network.SetupTradeMessage_C;
import bisq.trade.mu_sig.messages.network.mu_sig_data.SwapTxSignature;
import bisq.trade.mu_sig.protocol.MuSigBuyerAsMakerProtocol;
import bisq.trade.mu_sig.protocol.MuSigHeldPeerMessageCause;
import bisq.trade.mu_sig.protocol.MuSigHeldPeerMessages;
import bisq.trade.mu_sig.protocol.MuSigPersistedForms;
import bisq.trade.mu_sig.protocol.MuSigProtocol;
import bisq.trade.mu_sig.protocol.MuSigStepFailurePolicy;
import bisq.trade.mu_sig.protocol.MuSigTradeState;
import bisq.trade.protocol.TradeProtocolTables;
import bisq.trade.protobuf.AbortTradeSetupRequest;
import bisq.trade.protobuf.AbortTradeSetupResponse;
import bisq.trade.protobuf.CloseTradeRequest;
import bisq.trade.protobuf.CloseTradeResponse;
import bisq.trade.protobuf.CustomCloseTradeRequest;
import bisq.trade.protobuf.CustomCloseTradeResponse;
import bisq.trade.protobuf.CustomPayoutPreview;
import bisq.trade.protobuf.CustomPayoutPsbtRequest;
import bisq.trade.protobuf.GetTradeStatusRequest;
import bisq.trade.protobuf.MusigGrpc;
import bisq.trade.protobuf.PartialSignaturesRequest;
import bisq.trade.protobuf.PubKeySharesRequest;
import bisq.trade.protobuf.PublishDepositTxRequest;
import bisq.trade.protobuf.PublishWarningTxRequest;
import bisq.trade.protobuf.PublishWarningTxResponse;
import bisq.trade.protobuf.SubscribeTradeChainStatusRequest;
import bisq.trade.protobuf.SwapTxSignatureRequest;
import bisq.trade.protobuf.SwapTxSignatureResponse;
import bisq.trade.protobuf.TradeChainStatus;
import bisq.trade.protobuf.TradeStatus;
import bisq.trade.protobuf.TxConfirmationStatus;
import bisq.trade.protocol.messages.TradeMessage;
import bisq.user.UserService;
import bisq.user.banned.BannedUserProfileData;
import bisq.user.banned.BannedUserService;
import bisq.user.identity.UserIdentity;
import bisq.user.profile.UserProfile;
import bisq.user.profile.UserProfileService;
import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.classic.spi.ThrowableProxyUtil;
import ch.qos.logback.core.read.ListAppender;
import com.google.protobuf.ByteString;
import io.grpc.CallOptions;
import io.grpc.Channel;
import io.grpc.ClientCall;
import io.grpc.ClientInterceptor;
import io.grpc.Context;
import io.grpc.Deadline;
import io.grpc.Grpc;
import io.grpc.InsecureServerCredentials;
import io.grpc.MethodDescriptor;
import io.grpc.Server;
import io.grpc.Status;
import io.grpc.StatusRuntimeException;
import io.grpc.stub.StreamObserver;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Named;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.lang.management.ManagementFactory;
import java.lang.reflect.Field;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyPair;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.Deque;
import java.util.List;
import java.util.Queue;
import java.util.Map;
import java.util.MissingResourceException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BiFunction;
import java.util.function.Consumer;
import java.util.function.Supplier;
import java.util.stream.Stream;

import static bisq.trade.StoreWriteWaits.awaitNoWritePending;
import static bisq.trade.TestLogs.loggedEvents;
import static bisq.trade.mu_sig.MuSigSellerReleaseTiming.NO_LATE_ACKNOWLEDGEMENT;
import static java.util.concurrent.TimeUnit.MINUTES;
import static java.util.concurrent.TimeUnit.SECONDS;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isA;
import static org.mockito.Mockito.atLeast;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.same;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class MuSigTradeServiceTest {
    private static final String CUSTOM_PAYOUT_TX_ID = MuSigTestPsbts.TX_ID;

    // The payment step matches the banned account data against the display string of the seller's account, which is
    // read from the English bundle. The other tests of the module run without bundles, so they are emptied afterwards
    @BeforeAll
    static void loadBundles() {
        Res.setAndApplyLanguageTag("en");
    }

    @AfterAll
    static void emptyBundles() {
        Res.setLanguageTag("en-US");
        Res.setAndApplyBundleNames(List.of());
        Res.setBundleNames(Res.DEFAULT_BUNDLE_NAMES);
    }

    @Test
    void mediationCallsReturnWhileCustomSigningIsWaitingForAnRpcResponse() throws Exception {
        try (MediationFixture fixture = new MediationFixture(true)) {
            fixture.enableConcurrentProcessing(4);
            fixture.caller.submit(() -> fixture.service.acceptMediationResult(fixture.trade)).get(5, SECONDS);
            StreamObserver<bisq.trade.protobuf.CustomPayoutPsbt> response = fixture.rpc.signing.get(5, SECONDS);

            fixture.caller.submit(() -> {
                fixture.service.rejectMediationResult(fixture.trade);
                fixture.service.requestMediation(fixture.trade);
                fixture.service.rejectMediationResultAndRequestArbitration(fixture.trade);
            }).get(5, SECONDS);
            awaitProtocolWaiters(fixture, 3);

            assertThat(fixture.trade.getMyself().getCustomPayoutData()).isEmpty();
            assertThat(fixture.caller.submit(() -> "responsive").get(5, SECONDS)).isEqualTo("responsive");

            completeSigning(response);

            fixture.finishProcessing();
            assertThat(fixture.trade.getTradeState()).isEqualTo(MuSigTradeState.CUSTOM_PAYOUT_SIGNED);
            assertThat(fixture.trade.getMyself().isMediationResultRejected()).isFalse();
        }
    }

    @Test
    void mediationCallsReturnWhileCustomFinalizationIsWaitingForAnRpcResponse() throws Exception {
        try (MediationFixture fixture = new MediationFixture(true)) {
            fixture.enableConcurrentProcessing(2);
            fixture.trade.getPeer().setPeersCustomPayoutPsbt(
                    new PeerCustomPayoutPsbt(CUSTOM_PAYOUT_TX_ID, MuSigTestPsbts.psbtOfOtherSigner()));
            fixture.service.acceptMediationResult(fixture.trade);
            completeSigning(fixture.rpc.signing.get(5, SECONDS));
            StreamObserver<CustomCloseTradeResponse> response = fixture.rpc.closing.get(5, SECONDS);

            fixture.caller.submit(() -> fixture.service.rejectMediationResult(fixture.trade)).get(5, SECONDS);
            awaitProtocolWaiters(fixture, 1);
            assertThat(fixture.trade.getTradeState()).isEqualTo(MuSigTradeState.CUSTOM_PAYOUT_SIGNED);

            response.onNext(CustomCloseTradeResponse.newBuilder()
                    .setCustomPayoutTx(ByteString.copyFrom(MuSigTestPsbts.signedTx())).build());
            response.onCompleted();

            fixture.finishProcessing();
            assertThat(fixture.trade.getMyself().isMediationResultRejected()).isFalse();
            assertThat(fixture.trade.getTradeState()).isEqualTo(MuSigTradeState.CUSTOM_PAYOUT_CLOSED_TRADE);
        }
    }

    // The predicate which keeps an early dispute message of a trade the node does not have yet: only an authorized
    // mediator or arbitrator role of the sender counts, also a banned one, as a ban after the trade started must not
    // drop the agent's result
    @Test
    void anEarlyDisputeMessageIsKeptOnlyFromAnAuthorizedAgentOfTheNode() {
        AuthorizedBondedRolesService roles = mock(AuthorizedBondedRolesService.class);
        when(roles.getAuthorizedBondedRoleStream(true)).thenAnswer(invocation -> Stream.of(
                roleOf(BondedRoleType.MEDIATOR, "mediator-id"),
                roleOf(BondedRoleType.ARBITRATOR, "arbitrator-id"),
                roleOf(BondedRoleType.SECURITY_MANAGER, "security-manager-id")));
        when(roles.getAuthorizedBondedRoleStream(false)).thenAnswer(invocation -> Stream.empty());
        when(roles.getAuthorizedBondedRoleStream()).thenAnswer(invocation -> Stream.empty());

        assertThat(MuSigTradeService.isDisputeAgent(roles, networkIdOf("mediator-id"))).isTrue();
        assertThat(MuSigTradeService.isDisputeAgent(roles, networkIdOf("arbitrator-id"))).isTrue();
        assertThat(MuSigTradeService.isDisputeAgent(roles, networkIdOf("security-manager-id"))).isFalse();
        assertThat(MuSigTradeService.isDisputeAgent(roles, networkIdOf("other-id"))).isFalse();

        AuthorizedBondedRolesService noRoles = mock(AuthorizedBondedRolesService.class);
        when(noRoles.getAuthorizedBondedRoleStream(true)).thenAnswer(invocation -> Stream.empty());
        assertThat(MuSigTradeService.isDisputeAgent(noRoles, networkIdOf("mediator-id"))).isFalse();
    }

    private static AuthorizedBondedRole roleOf(BondedRoleType type, String profileId) {
        AuthorizedBondedRole role = mock(AuthorizedBondedRole.class);
        when(role.getBondedRoleType()).thenReturn(type);
        when(role.getProfileId()).thenReturn(profileId);
        return role;
    }

    private static NetworkId networkIdOf(String id) {
        NetworkId networkId = mock(NetworkId.class);
        when(networkId.getId()).thenReturn(id);
        return networkId;
    }

    // The signing and the finalization of a custom payout are steps, so their musigd calls run without the
    // monitor of the trade; another task can take it while a call waits
    @Test
    void theMonitorOfTheTradeIsFreeWhileTheCustomPayoutIsSignedAndFinalized() throws Exception {
        try (MediationFixture fixture = new MediationFixture(true)) {
            fixture.enableConcurrentProcessing(2);
            fixture.trade.getPeer().setPeersCustomPayoutPsbt(
                    new PeerCustomPayoutPsbt(CUSTOM_PAYOUT_TX_ID, MuSigTestPsbts.psbtOfOtherSigner()));
            MuSigProtocol protocol = fixture.service.findProtocol(fixture.trade.getId()).orElseThrow();
            fixture.service.acceptMediationResult(fixture.trade);
            StreamObserver<bisq.trade.protobuf.CustomPayoutPsbt> signing = fixture.rpc.signing.get(5, SECONDS);

            assertMonitorIsFree(fixture, protocol);
            completeSigning(signing);
            StreamObserver<CustomCloseTradeResponse> closing = fixture.rpc.closing.get(5, SECONDS);
            assertMonitorIsFree(fixture, protocol);
            completeClosing(closing);

            fixture.finishProcessing();
            assertThat(fixture.trade.getTradeState()).isEqualTo(MuSigTradeState.CUSTOM_PAYOUT_CLOSED_TRADE);
            assertThat(fixture.rpc.previewCalls).hasValue(1);
            assertThat(fixture.rpc.closingCalls).hasValue(1);
        }
    }

    private static void assertMonitorIsFree(MediationFixture fixture, MuSigProtocol protocol) throws Exception {
        assertThat(fixture.caller.submit(() -> {
            synchronized (protocol) {
                return "free";
            }
        }).get(5, SECONDS)).isEqualTo("free");
    }

    // A kept acceptance would sign on its retry; the rejection ends it, with its problem and its timer. The daemon
    // did not sign (a retryable refusal), so nothing of the acceptance stays with it
    @Test
    void aRejectionEndsAKeptAcceptance() throws Exception {
        try (MediationFixture fixture = new MediationFixture(true)) {
            fixture.service.acceptMediationResult(fixture.trade);
            fixture.rpc.signing.get(5, SECONDS).onError(MusigdTestFailures.failure(Status.Code.UNAVAILABLE,
                    Reason.REASON_DAEMON_NOT_READY, Outcome.OUTCOME_NOT_APPLIED_RETRYABLE));
            awaitCondition(() -> fixture.service.hasStepRetry(fixture.trade.getId()));
            assertThat(fixture.trade.findDaemonProblem()).isPresent();

            fixture.service.rejectMediationResult(fixture.trade);
            fixture.finishProcessing();

            assertThat(fixture.trade.getMyself().isMediationResultRejected()).isTrue();
            assertThat(fixture.trade.findDaemonProblem()).isEmpty();
            assertThat(fixture.service.hasStepRetry(fixture.trade.getId())).isFalse();
            assertThat(fixture.trade.getMyself().getCustomPayoutData()).isEmpty();
        }
    }

    // A signing call whose outcome is in doubt may have left musigd with the signature, after which musigd closes the
    // trade only with this payout or on the Warning path. A rejection would end the acceptance for good, so it waits
    // for the reconciliation, which records the signature or signs
    @Test
    void aRejectionWaitsWhileTheOutcomeOfTheSignatureIsInDoubt() throws Exception {
        try (MediationFixture fixture = new MediationFixture(true)) {
            fixture.service.acceptMediationResult(fixture.trade);
            fixture.rpc.signing.get(5, SECONDS).onError(Status.INTERNAL
                    .withDescription("Test signing failure").asRuntimeException());
            awaitCondition(() -> fixture.service.hasStepRetry(fixture.trade.getId()));
            assertThat(fixture.trade.findDaemonProblem()).map(MuSigDaemonProblem::getDecision)
                    .contains(MuSigStepDecision.RECONCILE);

            assertThatThrownBy(() -> fixture.service.rejectMediationResult(fixture.trade))
                    .isInstanceOf(MuSigCustomPayoutSignaturePendingException.class);
            assertThatThrownBy(() -> fixture.service.rejectMediationResultAndRequestArbitration(fixture.trade))
                    .isInstanceOf(MuSigCustomPayoutSignaturePendingException.class);
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));

            assertThat(fixture.trade.getMyself().isMediationResultRejected()).isFalse();
            assertThat(fixture.trade.findDaemonProblem()).isPresent();
            assertThat(fixture.service.hasStepRetry(fixture.trade.getId())).isTrue();
            assertThat(fixture.trade.getTradeDispute().getDisputeState()).isEqualTo(MuSigDisputeState.MEDIATION_CLOSED);
        }
    }

    // The reconciliation of an acceptance in doubt keeps the status which it read, as the resume does: a payout of this
    // result which musigd reports is replayed in the same pass, without a preview, and still holds the rejection when
    // the replay fails again
    @Test
    void aReconciledAcceptanceInDoubtKeepsTheStatusAndReplaysTheReportedPayout() throws Exception {
        try (MediationFixture fixture = new MediationFixture(true)) {
            fixture.rpc.tradeStatus.set(liveStatusWithThePayoutOfTheResult());
            keepStep(fixture, acceptanceInDoubt());

            Future<?> pass = startPass(fixture);
            StreamObserver<bisq.trade.protobuf.CustomPayoutPsbt> replay = fixture.rpc.signing.get(5, SECONDS);

            assertThat(fixture.trade.daemonTradeStatusObservable().get().customPayout()).isPresent();
            assertThat(fixture.rpc.previewCalls).hasValue(0);
            replay.onError(MusigdTestFailures.retryable());
            pass.get(10, SECONDS);
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));
            assertThatThrownBy(() -> fixture.service.rejectMediationResult(fixture.trade))
                    .isInstanceOf(MuSigCustomPayoutSignaturePendingException.class);
            assertThat(fixture.trade.getMyself().isMediationResultRejected()).isFalse();
            assertThat(fixture.rpc.signingCalls).hasValue(1);
        }
    }

    // musigd reports a custom payout which the replay can never record: its fee is above the bound of this build, as
    // after an update which tightened the rules, and musigd answers the replay with these payouts or, as a defect, with
    // a PSBT whose outputs are other ones. musigd keeps one custom payout signature per trade, so it holds no other
    // one: the first pass ends the doubt, the failed replay is an alert which holds nothing and arms no retry, and the
    // rejection goes through
    @Test
    void aPayoutWhichTheReplayCannotRecordEndsTheDoubtAtTheFirstPass() throws Exception {
        for (MuSigDaemonProblem record : List.of(acceptanceInDoubt(), alertInDoubt())) {
            for (boolean answerAsReported : List.of(true, false)) {
                try (MediationFixture fixture = new MediationFixture(true)) {
                    String as = record.getDecision() + (answerAsReported ? ", answer as reported" : ", other outputs");
                    TradeStatus reported = liveStatusWithAPayoutAboveTheFeeBound(fixture.trade);
                    fixture.rpc.tradeStatus.set(reported);
                    keepStep(fixture, record);

                    Future<?> pass = startPass(fixture);
                    answerTheReplay(fixture.rpc.signing.get(5, SECONDS), reported, answerAsReported);
                    pass.get(10, SECONDS);
                    fixture.service.awaitTradeTasks(Duration.ofSeconds(5));

                    MuSigDaemonProblem alert = fixture.trade.findDaemonProblem().orElseThrow();
                    assertThat(alert.getDecision()).as(as).isEqualTo(MuSigStepDecision.ALERT);
                    assertThat(MuSigCustomPayoutEligibility.isAlertInDoubt(alert)).as(as).isFalse();
                    assertThat(MuSigCustomPayoutEligibility.mayHoldUnrecordedSignatureOfTheResult(fixture.trade))
                            .as(as).isFalse();
                    assertThat(fixture.service.hasStepRetry(fixture.trade.getId())).as(as).isFalse();
                    assertThat(fixture.rpc.signingCalls).as(as).hasValue(1);
                    fixture.service.rejectMediationResult(fixture.trade);
                    fixture.finishProcessing();
                    assertThat(fixture.trade.getMyself().isMediationResultRejected()).as(as).isTrue();
                }
            }
        }
    }

    // The doubt ends before the replay runs: a replay of such a payout which fails with a retryable error is a plain
    // retry of the step and no longer the doubt, so it does not hold the rejection
    @Test
    void aPayoutWhichTheReplayCannotRecordReleasesTheDoubtBeforeTheReplay() throws Exception {
        for (MuSigDaemonProblem record : List.of(acceptanceInDoubt(), alertInDoubt())) {
            try (MediationFixture fixture = new MediationFixture(true)) {
                String as = record.getDecision().name();
                fixture.rpc.tradeStatus.set(liveStatusWithAPayoutAboveTheFeeBound(fixture.trade));
                keepStep(fixture, record);

                Future<?> pass = startPass(fixture);
                fixture.rpc.signing.get(5, SECONDS).onError(MusigdTestFailures.retryable());
                pass.get(10, SECONDS);
                fixture.service.awaitTradeTasks(Duration.ofSeconds(5));

                MuSigDaemonProblem kept = fixture.trade.findDaemonProblem().orElseThrow();
                assertThat(kept.getDecision()).as(as).isEqualTo(MuSigStepDecision.RETRY);
                assertThat(MuSigCustomPayoutEligibility.isAcceptanceKeptInDoubt(fixture.trade)).as(as).isFalse();
                fixture.service.rejectMediationResult(fixture.trade);
                fixture.finishProcessing();
                assertThat(fixture.trade.getMyself().isMediationResultRejected()).as(as).isTrue();
            }
        }
    }

    // The trader's own acceptance of a result whose payout musigd signed in a form which this build cannot record (no
    // record before): the failed replay is an alert which holds nothing, so the rejection stays the way on
    @Test
    void anAcceptanceOfAPayoutWhichTheReplayCannotRecordLeavesNoAlertInDoubt() throws Exception {
        try (MediationFixture fixture = new MediationFixture(true)) {
            TradeStatus reported = liveStatusWithAPayoutAboveTheFeeBound(fixture.trade);
            fixture.trade.setDaemonTradeStatus(MuSigDaemonTradeStatus.fromProto(reported));

            fixture.service.acceptMediationResult(fixture.trade);
            answerTheReplay(fixture.rpc.signing.get(5, SECONDS), reported, true);
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));

            MuSigDaemonProblem alert = fixture.trade.findDaemonProblem().orElseThrow();
            assertThat(alert.getDecision()).isEqualTo(MuSigStepDecision.ALERT);
            assertThat(MuSigCustomPayoutEligibility.isAlertInDoubt(alert)).isFalse();
            assertThat(fixture.service.hasStepRetry(fixture.trade.getId())).isFalse();
            fixture.service.rejectMediationResult(fixture.trade);
            fixture.finishProcessing();
            assertThat(fixture.trade.getMyself().isMediationResultRejected()).isTrue();
        }
    }

    // A reopened mediation can close again with the stored result, and the trade cannot sign while it is open, so a
    // reported payout which the replay cannot record now does not end the doubt there
    @Test
    void aPayoutWhichTheReplayCannotRecordKeepsTheDoubtOfAReopenedMediation() throws Exception {
        try (MediationFixture fixture = new MediationFixture(true)) {
            fixture.rpc.tradeStatus.set(liveStatusWithAPayoutAboveTheFeeBound(fixture.trade));
            keepStep(fixture, acceptanceInDoubt());
            synchronized (fixture.protocol()) {
                fixture.trade.getTradeDispute().setDisputeState(MuSigDisputeState.MEDIATION_RE_OPENED);
            }

            runPass(fixture);

            assertThat(MuSigCustomPayoutEligibility.isAcceptanceKeptInDoubt(fixture.trade)).isTrue();
            assertThat(fixture.rpc.signingCalls).hasValue(0);
        }
    }

    // A rerun of an acceptance in doubt which fails with a retryable error leaves the earlier call in doubt: musigd can
    // still sign with it, so the record stays RECONCILE with the outcome of the doubt, and the rejection stays held
    @Test
    void aRetryableFailureOfTheRerunKeepsTheAcceptanceInDoubt() throws Exception {
        try (MediationFixture fixture = new MediationFixture(true)) {
            keepStep(fixture, acceptanceInDoubt());

            fixture.service.acceptMediationResult(fixture.trade);
            fixture.rpc.signing.get(5, SECONDS).onError(MusigdTestFailures.failure(Status.Code.UNAVAILABLE,
                    Reason.REASON_DAEMON_NOT_READY, Outcome.OUTCOME_NOT_APPLIED_RETRYABLE));
            awaitCondition(() -> fixture.trade.findDaemonProblem().map(MuSigDaemonProblem::getAttempts).orElse(0) > 20);
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));

            MuSigDaemonProblem kept = fixture.trade.findDaemonProblem().orElseThrow();
            assertThat(kept.getDecision()).isEqualTo(MuSigStepDecision.RECONCILE);
            assertThat(kept.getOutcome()).isEqualTo(MusigdOutcome.MAYBE_APPLIED);
            assertThat(kept.getReason()).isEqualTo(MusigdReason.DAEMON_NOT_READY);
            assertThat(fixture.service.hasStepRetry(fixture.trade.getId())).isTrue();
            verify(fixture.networkService, never()).confidentialSend(any(MuSigCustomPayoutPsbtMessage.class), any(),
                    any());
            assertThatThrownBy(() -> fixture.service.rejectMediationResult(fixture.trade))
                    .isInstanceOf(MuSigCustomPayoutSignaturePendingException.class);
        }
    }

    // DEPOSIT_TIMED_OUT is a permanent refusal which the policy keeps with RETRY past the commit point. Over a doubt it
    // must not turn the next reconciliation into an alert (a refused step), which would lift the hold: the record
    // keeps the outcome of the doubt, the delay of the deposit timeout and the hold
    @Test
    void aRerunRefusedForTheDepositTimeoutKeepsTheDoubtAndItsDelay() throws Exception {
        try (MediationFixture fixture = new MediationFixture(true)) {
            keepStep(fixture, acceptanceInDoubt());

            fixture.service.acceptMediationResult(fixture.trade);
            fixture.rpc.signing.get(5, SECONDS).onError(MusigdTestFailures.failure(Status.Code.FAILED_PRECONDITION,
                    Reason.REASON_DEPOSIT_TIMED_OUT, Outcome.OUTCOME_NOT_APPLIED_PERMANENT));
            awaitCondition(() -> fixture.trade.findDaemonProblem().map(MuSigDaemonProblem::getAttempts).orElse(0) > 20);
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));
            assertThat(fixture.trade.findDaemonProblem()).map(MuSigDaemonProblem::getOutcome)
                    .contains(MusigdOutcome.MAYBE_APPLIED);
            assertThat(fixture.service.findStepRetryDelay(fixture.trade.getId()))
                    .contains(Duration.ofMinutes(10));

            // The pass runs the kept acceptance again instead of raising the alert
            fixture.rpc.tradeStatus.set(liveStatusIn("Deposit"));
            Future<?> pass = startPass(fixture);
            awaitCondition(() -> fixture.rpc.signingCalls.get() == 2);
            fixture.rpc.latestSigning.get().onError(MusigdTestFailures.failure(Status.Code.FAILED_PRECONDITION,
                    Reason.REASON_DEPOSIT_TIMED_OUT, Outcome.OUTCOME_NOT_APPLIED_PERMANENT));
            pass.get(10, SECONDS);
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));

            assertThat(fixture.trade.findDaemonProblem()).map(MuSigDaemonProblem::getDecision)
                    .contains(MuSigStepDecision.RECONCILE);
            assertThatThrownBy(() -> fixture.service.rejectMediationResult(fixture.trade))
                    .isInstanceOf(MuSigCustomPayoutSignaturePendingException.class);
        }
    }

    // A rerun which the preview refuses for its values signs nothing, but the earlier call can still sign: the record
    // stays, counts the attempt and arms the reconciliation, which decides after a fresh status read
    @Test
    void aDroppedRerunKeepsTheAcceptanceInDoubtAndArmsTheReconciliation() throws Exception {
        try (MediationFixture fixture = new MediationFixture(true)) {
            MuSigDaemonProblem inDoubt = acceptanceInDoubt();
            keepStep(fixture, inDoubt);
            fixture.rpc.previewRefusal.set(MusigdTestFailures.failure(Status.Code.FAILED_PRECONDITION,
                    Reason.REASON_FEE_TOO_LOW, Outcome.OUTCOME_NOT_APPLIED_PERMANENT));

            fixture.service.acceptMediationResult(fixture.trade);
            awaitCondition(() -> fixture.trade.customPayoutAcceptanceObservable().get()
                    == MuSigCustomPayoutAcceptance.REFUSED_FEE_TOO_LOW);
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));

            MuSigDaemonProblem kept = fixture.trade.findDaemonProblem().orElseThrow();
            assertThat(kept.getDecision()).isEqualTo(MuSigStepDecision.RECONCILE);
            assertThat(kept.getAttempts()).isEqualTo(inDoubt.getAttempts() + 1);
            assertThat(kept).isNotEqualTo(inDoubt);
            assertThat(fixture.service.hasStepRetry(fixture.trade.getId())).isTrue();
            assertThat(fixture.rpc.signingCalls).hasValue(0);
            verify(fixture.networkService, never()).confidentialSend(any(MuSigCustomPayoutPsbtMessage.class), any(),
                    any());
            assertThatThrownBy(() -> fixture.service.rejectMediationResult(fixture.trade))
                    .isInstanceOf(MuSigCustomPayoutSignaturePendingException.class);
        }
    }

    // An alert which replaces the doubt can come back from behind the wallet lock while musigd holds the signature in
    // a row in doubt (status "unsettled" without the payout), or from a failure before the lock while the earlier call
    // still waits in musigd. So the record keeps the doubt and the reconciliation ends it as for RECONCILE: the event
    // is not kept, one live status lifts nothing, and two reads without a payout, 75 s apart, end the doubt. The end
    // clears the record, as nothing is signed and nothing runs the step again, so Accept and Reject come back
    @Test
    void anAlertOverAnAcceptanceInDoubtHoldsTheRejectionUntilTheFence() throws Exception {
        try (MediationFixture fixture = new MediationFixture(true)) {
            fixture.trade.setDaemonTradeStatus(MuSigDaemonTradeStatus.fromProto(liveStatusIn("Deposit")));
            keepStep(fixture, acceptanceInDoubt());
            fixture.rpc.tradeStatus.set(TradeStatus.newBuilder().setStatus("unsettled").setState("Deposit").build());

            fixture.service.acceptMediationResult(fixture.trade);
            fixture.rpc.signing.get(5, SECONDS).onError(MusigdTestFailures.permanent());
            awaitCondition(() -> fixture.trade.findDaemonProblem().map(MuSigDaemonProblem::getDecision)
                    .filter(MuSigStepDecision.ALERT::equals).isPresent());
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));

            assertThat(fixture.trade.findDaemonProblem()).map(MuSigDaemonProblem::getOutcome)
                    .contains(MusigdOutcome.MAYBE_APPLIED);
            assertThat(fixture.trade.getEventQueue()).isEmpty();
            // The event left the queue, so nothing signs any more; the record alone tells the user about the doubt
            assertThat(fixture.trade.customPayoutAcceptanceObservable().get())
                    .isEqualTo(MuSigCustomPayoutAcceptance.NONE);
            assertThat(fixture.service.hasStepRetry(fixture.trade.getId())).isTrue();
            verify(fixture.networkService, never()).confidentialSend(any(MuSigCustomPayoutPsbtMessage.class), any(),
                    any());
            assertThatThrownBy(() -> fixture.service.rejectMediationResult(fixture.trade))
                    .isInstanceOf(MuSigCustomPayoutSignaturePendingException.class);

            runPass(fixture);
            assertThatThrownBy(() -> fixture.service.rejectMediationResult(fixture.trade))
                    .isInstanceOf(MuSigCustomPayoutSignaturePendingException.class);

            fixture.rpc.tradeStatus.set(liveStatusIn("Deposit"));
            fixture.service.requestTradeStatusCheck(fixture.trade);
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));
            runPass(fixture);
            assertThatThrownBy(() -> fixture.service.rejectMediationResult(fixture.trade))
                    .isInstanceOf(MuSigCustomPayoutSignaturePendingException.class);

            fixture.nanos.set(SECONDS.toNanos(75));
            runPass(fixture);

            assertThat(fixture.trade.findDaemonProblem()).isEmpty();
            assertThat(fixture.trade.customPayoutAcceptanceObservable().get())
                    .isEqualTo(MuSigCustomPayoutAcceptance.NONE);
            assertThat(fixture.service.hasStepRetry(fixture.trade.getId())).isFalse();
            assertThat(fixture.rpc.signingCalls).hasValue(1);
            fixture.service.rejectMediationResult(fixture.trade);
            fixture.finishProcessing();

            assertThat(fixture.trade.getMyself().isMediationResultRejected()).isTrue();
        }
    }

    // Once the fence ended an alert in doubt, the user's next Accept signs anew: no record and no signing state is
    // left over which keeps Accept off or makes the click a rerun over the doubt
    @Test
    void anAcceptanceAfterTheFenceEndedItsAlertInDoubtSignsAnew() throws Exception {
        try (MediationFixture fixture = new MediationFixture(true)) {
            keepStep(fixture, acceptanceInDoubt());
            fixture.rpc.tradeStatus.set(TradeStatus.newBuilder().setStatus("unsettled").setState("Deposit").build());
            fixture.service.acceptMediationResult(fixture.trade);
            fixture.rpc.signing.get(5, SECONDS).onError(MusigdTestFailures.permanent());
            awaitCondition(() -> fixture.trade.findDaemonProblem().map(MuSigDaemonProblem::getDecision)
                    .filter(MuSigStepDecision.ALERT::equals).isPresent());
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));
            fixture.rpc.tradeStatus.set(liveStatusIn("Deposit"));
            runPass(fixture);
            fixture.nanos.set(SECONDS.toNanos(75));
            runPass(fixture);
            assertThat(fixture.trade.findDaemonProblem()).isEmpty();

            fixture.service.acceptMediationResult(fixture.trade);
            awaitCondition(() -> fixture.rpc.signingCalls.get() == 2);

            assertThat(fixture.trade.customPayoutAcceptanceObservable().get())
                    .isEqualTo(MuSigCustomPayoutAcceptance.SIGNING);
            fixture.rpc.latestSigning.get().onError(MusigdTestFailures.permanent());
            awaitCondition(() -> fixture.trade.findDaemonProblem().isPresent());
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));
            assertThat(MuSigCustomPayoutEligibility.isAcceptanceAlertInDoubt(fixture.trade)).isFalse();
        }
    }

    // A rerun of the acceptance over its alert in doubt fails as a rerun over RECONCILE does: the earlier call can
    // still sign, so a retryable failure keeps the record RECONCILE in doubt and a permanent one keeps the alert in
    // doubt, without its event. Either way the rejection stays held and no PSBT goes out
    @Test
    void aFailureOfARerunOverAnAlertInDoubtKeepsTheDoubt() throws Exception {
        for (boolean retryable : List.of(true, false)) {
            try (MediationFixture fixture = new MediationFixture(true)) {
                keepStep(fixture, alertInDoubt());

                fixture.service.acceptMediationResult(fixture.trade);
                fixture.rpc.signing.get(5, SECONDS).onError(retryable
                        ? MusigdTestFailures.retryable()
                        : MusigdTestFailures.permanent());
                awaitCondition(() -> fixture.trade.findDaemonProblem().map(MuSigDaemonProblem::getAttempts)
                        .orElse(0) > 20);
                fixture.service.awaitTradeTasks(Duration.ofSeconds(5));

                MuSigDaemonProblem kept = fixture.trade.findDaemonProblem().orElseThrow();
                assertThat(kept.getDecision()).as("retryable %s", retryable)
                        .isEqualTo(retryable ? MuSigStepDecision.RECONCILE : MuSigStepDecision.ALERT);
                assertThat(kept.getOutcome()).as("retryable %s", retryable).isEqualTo(MusigdOutcome.MAYBE_APPLIED);
                if (!retryable) {
                    assertThat(MuSigCustomPayoutEligibility.isAcceptanceAlertInDoubt(fixture.trade)).isTrue();
                    assertThat(fixture.trade.getEventQueue()).isEmpty();
                }
                verify(fixture.networkService, never()).confidentialSend(any(MuSigCustomPayoutPsbtMessage.class),
                        any(), any());
                assertThatThrownBy(() -> fixture.service.rejectMediationResult(fixture.trade))
                        .as("retryable %s", retryable)
                        .isInstanceOf(MuSigCustomPayoutSignaturePendingException.class);
            }
        }
    }

    // A status read which was sent before the alert can be stored after it, as a snapshot check runs beside the step.
    // The hold therefore reads no stored status: a live status without a payout which a snapshot check stores after
    // the alert does not lift it
    @Test
    void aStatusStoredAfterTheAlertOfAnAcceptanceInDoubtDoesNotLiftItsHold() throws Exception {
        try (MediationFixture fixture = new MediationFixture(true)) {
            keepStep(fixture, alertInDoubt());
            fixture.rpc.tradeStatus.set(liveStatusIn("Deposit"));

            fixture.service.requestTradeStatusCheck(fixture.trade);
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));

            assertThat(fixture.trade.daemonTradeStatusObservable().get()).isNotNull();
            assertThatThrownBy(() -> fixture.service.rejectMediationResult(fixture.trade))
                    .isInstanceOf(MuSigCustomPayoutSignaturePendingException.class);
            assertThat(MuSigCustomPayoutEligibility.mayHoldSignature(fixture.trade)).isTrue();
        }
    }

    // A status from before the alert does not count, also while the new read fails: the hold stays and the
    // reconciliation asks again after 60 s
    @Test
    void anOldStatusDoesNotEndAnAlertInDoubtWhileTheNewReadFails() throws Exception {
        try (MediationFixture fixture = new MediationFixture(true)) {
            fixture.trade.setDaemonTradeStatus(MuSigDaemonTradeStatus.fromProto(liveStatusIn("Deposit")));
            keepStep(fixture, acceptanceInDoubt());
            fixture.rpc.tradeStatus.set(null);

            fixture.service.acceptMediationResult(fixture.trade);
            fixture.rpc.signing.get(5, SECONDS).onError(MusigdTestFailures.permanent());
            awaitCondition(() -> fixture.trade.findDaemonProblem().map(MuSigDaemonProblem::getDecision)
                    .filter(MuSigStepDecision.ALERT::equals).isPresent());
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));
            runPass(fixture);

            assertThat(fixture.service.findStepRetryDelay(fixture.trade.getId())).contains(Duration.ofSeconds(60));
            assertThatThrownBy(() -> fixture.service.rejectMediationResult(fixture.trade))
                    .isInstanceOf(MuSigCustomPayoutSignaturePendingException.class);
        }
    }

    // A daemon which knows no such trade, cannot load it or aborted it serves no path of the trade, so the
    // reconciliation ends an alert in doubt as it ends a RECONCILE record: the alert stays without the hold
    @Test
    void anAlertInDoubtEndsWhenTheDaemonServesNoPathOfTheTrade() throws Exception {
        for (Object answer : List.of(MusigdTestFailures.failure(Status.Code.NOT_FOUND, Reason.REASON_TRADE_NOT_FOUND,
                        Outcome.OUTCOME_NOT_APPLIED_PERMANENT),
                TradeStatus.newBuilder().setStatus("unloadable").build(),
                TradeStatus.newBuilder().setStatus("aborted").build())) {
            try (MediationFixture fixture = new MediationFixture(true)) {
                keepStep(fixture, alertInDoubt());
                fixture.rpc.tradeStatus.set(answer);

                runPass(fixture);

                assertThat(fixture.trade.findDaemonProblem()).as(answer.toString())
                        .map(MuSigDaemonProblem::getOutcome).contains(MusigdOutcome.NOT_APPLIED_PERMANENT);
                fixture.service.rejectMediationResult(fixture.trade);
                fixture.finishProcessing();
                assertThat(fixture.trade.getMyself().isMediationResultRejected()).as(answer.toString()).isTrue();
            }
        }
    }

    // A rerun which musigd answers without the trade becomes an alert in doubt, and the next reconciliation reads the
    // same daemon fact and lifts the hold, so the rerun and the reconciliation decide that fact alike
    @Test
    void aRerunWhichMusigdAnswersWithoutTheTradeEndsTheDoubtAtTheReconciliation() throws Exception {
        StatusRuntimeException tradeNotFound = MusigdTestFailures.failure(Status.Code.NOT_FOUND,
                Reason.REASON_TRADE_NOT_FOUND, Outcome.OUTCOME_NOT_APPLIED_PERMANENT);
        try (MediationFixture fixture = new MediationFixture(true)) {
            keepStep(fixture, acceptanceInDoubt());

            fixture.service.acceptMediationResult(fixture.trade);
            fixture.rpc.signing.get(5, SECONDS).onError(tradeNotFound);
            awaitCondition(() -> fixture.trade.findDaemonProblem().map(MuSigDaemonProblem::getDecision)
                    .filter(MuSigStepDecision.ALERT::equals).isPresent());
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));
            assertThat(fixture.service.hasStepRetry(fixture.trade.getId())).isTrue();

            fixture.rpc.tradeStatus.set(tradeNotFound);
            runPass(fixture);

            fixture.service.rejectMediationResult(fixture.trade);
            fixture.finishProcessing();
            assertThat(fixture.trade.getMyself().isMediationResultRejected()).isTrue();
        }
    }

    // An alert in doubt whose acceptance can never be signed any more (here the peer rejected the result) ends
    // without a status and clears the record, as a RECONCILE record does
    @Test
    void anAlertInDoubtWhichCanNoLongerBeSignedEndsWithoutAStatus() throws Exception {
        try (MediationFixture fixture = new MediationFixture(true, MuSigTradeState.BUYER_INITIATED_PAYMENT)) {
            keepStep(fixture, alertInDoubt());
            synchronized (fixture.protocol()) {
                fixture.trade.getPeer().setMediationResultRejected();
            }

            runPass(fixture);

            assertThat(fixture.rpc.tradeStatusCalls).hasValue(0);
            assertThat(fixture.trade.findDaemonProblem()).isEmpty();
            assertThat(MuSigCustomPayoutEligibility.mayHoldUnrecordedSignatureOfTheResult(fixture.trade)).isFalse();
        }
    }

    // The seller's receipt confirmation waits while the acceptance is in doubt, as RECONCILE or as its alert, and goes
    // through once the fence ended the doubt
    @Test
    void theReceiptConfirmationWaitsWhileTheAcceptanceIsInDoubt() throws Exception {
        for (MuSigDaemonProblem record : List.of(acceptanceInDoubt(), alertInDoubt())) {
            try (MediationFixture fixture = new MediationFixture(false)) {
                keepStep(fixture, record);
                fixture.rpc.tradeStatus.set(liveStatusIn("BuyerReadyToRelease"));

                assertThatThrownBy(() -> fixture.service.paymentReceiptConfirmed(fixture.trade,
                        NO_LATE_ACKNOWLEDGEMENT))
                        .as(record.getDecision().name())
                        .isInstanceOf(MuSigCustomPayoutSignaturePendingException.class);
                runPass(fixture);
                assertThatThrownBy(() -> fixture.service.paymentReceiptConfirmed(fixture.trade,
                        NO_LATE_ACKNOWLEDGEMENT))
                        .as(record.getDecision().name())
                        .isInstanceOf(MuSigCustomPayoutSignaturePendingException.class);

                fixture.nanos.set(SECONDS.toNanos(75));
                runPass(fixture);
                showTheDepositConfirmedOnRegtest(fixture.trade);
                fixture.service.paymentReceiptConfirmed(fixture.trade, NO_LATE_ACKNOWLEDGEMENT);

                fixture.rpc.swapSigning.get(5, SECONDS).onError(MusigdTestFailures.retryable());
                fixture.service.awaitTradeTasks(Duration.ofSeconds(5));
            }
        }
    }

    // A message F kept behind an alert in doubt arms the retry, which runs the reconciliation and the queue. Once the
    // fence ends the doubt, F runs in the same pass, without a restart, and records its own failure again
    @Test
    void aMessageFKeptBehindAnAlertInDoubtRunsOnceTheFenceEndsTheDoubt() throws Exception {
        try (MediationFixture fixture = new MediationFixture(true, MuSigTradeState.BUYER_INITIATED_PAYMENT)) {
            MuSigTrade trade = fixture.trade;
            keepStep(fixture, alertInDoubt());
            fixture.rpc.closeTradeRefusal.set(MusigdTestFailures.retryable());
            PaymentReceivedMessage_F message = messageF(trade, "first");

            fixture.service.getExecutor().submit(() -> fixture.protocol().handle(message)).get(10, SECONDS);
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));

            assertThat(trade.findDaemonProblem()).contains(alertInDoubt());
            assertThat(trade.getEventQueue()).containsExactly(message);
            assertThat(fixture.service.hasStepRetry(trade.getId())).isTrue();

            fixture.rpc.tradeStatus.set(liveStatusIn("BuyerReadyToRelease"));
            runPass(fixture);
            assertThat(fixture.rpc.closeTradeCalls).hasValue(2);
            assertThat(trade.getEventQueue()).containsExactly(message);

            fixture.nanos.set(SECONDS.toNanos(75));
            runPass(fixture);

            // F ran in the pass which ended the doubt and, failing again, takes the slot with its own retry
            assertThat(fixture.rpc.closeTradeCalls).hasValue(3);
            assertThat(trade.findDaemonProblem()).hasValueSatisfying(problem -> {
                assertThat(problem.getStep()).isEqualTo(PaymentReceivedMessage_F.class.getSimpleName());
                assertThat(problem.getDecision()).isEqualTo(MuSigStepDecision.RETRY);
            });
            assertThat(fixture.service.hasStepRetry(trade.getId())).isTrue();
        }
    }

    // A rerun over the doubt which musigd refuses as a conflicting replay can never be recorded, so it does not keep
    // the doubt: its alert holds nothing, and the rejection goes through
    @Test
    void aConflictingReplayOfTheRerunOverADoubtLiftsTheHold() throws Exception {
        try (MediationFixture fixture = new MediationFixture(true)) {
            keepStep(fixture, acceptanceInDoubt());

            fixture.service.acceptMediationResult(fixture.trade);
            fixture.rpc.signing.get(5, SECONDS).onError(MusigdTestFailures.failure(Status.Code.FAILED_PRECONDITION,
                    Reason.REASON_CONFLICTING_REPLAY, Outcome.OUTCOME_NOT_APPLIED_PERMANENT));
            awaitCondition(() -> fixture.trade.findDaemonProblem().map(MuSigDaemonProblem::getDecision)
                    .filter(MuSigStepDecision.ALERT::equals).isPresent());
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));

            assertThat(fixture.trade.findDaemonProblem()).hasValueSatisfying(problem -> {
                assertThat(problem.getDecision()).isEqualTo(MuSigStepDecision.ALERT);
                assertThat(problem.getReason()).isEqualTo(MusigdReason.CONFLICTING_REPLAY);
                assertThat(problem.getOutcome()).isEqualTo(MusigdOutcome.NOT_APPLIED_PERMANENT);
            });
            assertThat(MuSigCustomPayoutEligibility.isAcceptanceAlertInDoubt(fixture.trade)).isFalse();
            fixture.service.rejectMediationResult(fixture.trade);
            fixture.finishProcessing();
            assertThat(fixture.trade.getMyself().isMediationResultRejected()).isTrue();
        }
    }

    // The record itself tells a conflicting replay apart, also one which keeps the outcome in doubt: such an alert
    // can never be recorded by the replay, so it holds nothing
    @Test
    void aStoredConflictingReplayWithAnOutcomeInDoubtHoldsNothing() throws Exception {
        try (MediationFixture fixture = new MediationFixture(true)) {
            keepStep(fixture, new MuSigDaemonProblem(MediationResultAcceptedEvent.class.getSimpleName(),
                    MusigdReason.CONFLICTING_REPLAY, MusigdOutcome.MAYBE_APPLIED, MuSigStepDecision.ALERT, 1, 0, 0,
                    Optional.empty()));

            assertThat(MuSigCustomPayoutEligibility.isAcceptanceAlertInDoubt(fixture.trade)).isFalse();
            fixture.service.rejectMediationResult(fixture.trade);
            fixture.finishProcessing();
            assertThat(fixture.trade.getMyself().isMediationResultRejected()).isTrue();
        }
    }

    // A degraded status reports the trade as a live one does, so without a payout it counts as an absent read
    @Test
    void aDegradedStatusWithoutAPayoutEndsTheDoubtAsALiveOneDoes() throws Exception {
        try (MediationFixture fixture = new MediationFixture(storedWithAcceptanceInDoubt(), false)) {
            fixture.rpc.tradeStatus.set(TradeStatus.newBuilder().setStatus("degraded").setState("BuyerReadyToRelease")
                    .build());

            fixture.initialize();
            assertThat(fixture.trade.findDaemonProblem()).isPresent();
            fixture.nanos.set(SECONDS.toNanos(75));
            runPass(fixture);

            assertThat(fixture.trade.findDaemonProblem()).isEmpty();
            assertThat(fixture.rpc.signingCalls).hasValue(0);
        }
    }

    // The wait is measured on the monotonic clock: a jump of the wall clock by a day between the reads, which also
    // moves the stored dates of the record into the past, does not shorten it
    @Test
    void aWallClockJumpDoesNotShortenTheWaitOfAnAcceptanceInDoubt() throws Exception {
        try (MediationFixture fixture = new MediationFixture(storedWithAcceptanceInDoubt(), false)) {
            fixture.rpc.tradeStatus.set(liveStatusIn("BuyerReadyToRelease"));
            fixture.initialize();

            fixture.clock.addAndGet(Duration.ofDays(1).toMillis());
            fixture.nanos.set(SECONDS.toNanos(10));
            runPass(fixture);

            assertThat(fixture.trade.findDaemonProblem()).isPresent();
            assertThatThrownBy(() -> fixture.service.rejectMediationResult(fixture.trade))
                    .isInstanceOf(MuSigCustomPayoutSignaturePendingException.class);

            fixture.nanos.set(SECONDS.toNanos(75));
            runPass(fixture);

            assertThat(fixture.trade.findDaemonProblem()).isEmpty();
        }
    }

    // Under a trading restriction the reconciliation of the doubt does not run, so only the end of the restriction
    // can end the wait: the receipt confirmation and the rejection report the restriction as the cause, not the
    // signature which musigd may hold
    @Test
    void aRestrictionIsReportedBeforeTheAcceptanceInDoubt() throws Exception {
        for (MuSigDaemonProblem record : List.of(acceptanceInDoubt(), alertInDoubt())) {
            try (MediationFixture seller = new MediationFixture(false)) {
                keepStep(seller, record);
                showTheDepositConfirmedOnRegtest(seller.trade);
                seller.service.getAlertService().getAuthorizedAlertDataSet().add(haltOfTrading());

                assertThatThrownBy(() -> seller.service.paymentReceiptConfirmed(seller.trade,
                        NO_LATE_ACKNOWLEDGEMENT))
                        .as(record.getDecision().name())
                        .isInstanceOf(TradeRestrictedException.class);
                seller.service.awaitTradeTasks(Duration.ofSeconds(5));
                assertThat(seller.rpc.swapSigningCalls).hasValue(0);
            }
            try (MediationFixture buyer = new MediationFixture(true)) {
                keepStep(buyer, record);
                buyer.service.getAlertService().getAuthorizedAlertDataSet().add(haltOfTrading());

                assertThatThrownBy(() -> buyer.service.rejectMediationResult(buyer.trade))
                        .as(record.getDecision().name())
                        .isInstanceOf(TradeRestrictedException.class);
                buyer.service.awaitTradeTasks(Duration.ofSeconds(5));
                assertThat(buyer.trade.getMyself().isMediationResultRejected()).isFalse();
                assertThat(buyer.trade.findDaemonProblem()).contains(record);
            }
        }
    }

    // The restriction refuses only a rejection which waits anyway: without a hold the rejection, which signs nothing,
    // is stored under a restriction as before
    @Test
    void aRejectionWithoutAHoldIsStoredUnderARestriction() throws Exception {
        try (MediationFixture fixture = new MediationFixture(true)) {
            fixture.service.getAlertService().getAuthorizedAlertDataSet().add(haltOfTrading());

            assertThat(fixture.service.rejectMediationResult(fixture.trade).get(5, SECONDS)).isTrue();
            fixture.finishProcessing();

            assertThat(fixture.trade.getMyself().isMediationResultRejected()).isTrue();
        }
    }

    // While only the status read fails, the seller's receipt confirmation is refused at each pass, the next read
    // comes after 60 s, and nothing is signed. Once the daemon answers, the fence ends the doubt and the confirmation
    // goes through
    @Test
    void theReceiptConfirmationWaitsWhileTheStatusOfAnAcceptanceInDoubtFails() throws Exception {
        try (MediationFixture fixture = new MediationFixture(false)) {
            keepStep(fixture, acceptanceInDoubt());
            fixture.rpc.tradeStatus.set(null);

            for (int pass = 1; pass <= 3; pass++) {
                runPass(fixture);

                assertThat(fixture.service.findStepRetryDelay(fixture.trade.getId())).as("pass %d", pass)
                        .contains(Duration.ofSeconds(60));
                assertThatThrownBy(() -> fixture.service.paymentReceiptConfirmed(fixture.trade,
                        NO_LATE_ACKNOWLEDGEMENT)).as("pass %d", pass)
                        .isInstanceOf(MuSigCustomPayoutSignaturePendingException.class);
            }
            assertThat(fixture.rpc.signingCalls).hasValue(0);

            fixture.rpc.tradeStatus.set(liveStatusIn("BuyerReadyToRelease"));
            runPass(fixture);
            fixture.nanos.set(SECONDS.toNanos(75));
            runPass(fixture);
            showTheDepositConfirmedOnRegtest(fixture.trade);
            fixture.service.paymentReceiptConfirmed(fixture.trade, NO_LATE_ACKNOWLEDGEMENT);

            fixture.rpc.swapSigning.get(5, SECONDS).onError(MusigdTestFailures.retryable());
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));
            assertThat(fixture.rpc.tradeStatusCalls).hasValue(5);
        }
    }

    // Accepting again through the API while the record is in doubt and the stored status is stale (live, without the
    // payout which musigd signed meanwhile) runs the preview, which musigd refuses in CustomPayoutSigned. The refusal
    // keeps the doubt and replaces it with no conflicting replay, so the next pass finds the payout and replays it
    @Test
    void acceptingAgainOverADoubtWithAStaleStatusKeepsItForTheReplay() throws Exception {
        try (MediationFixture fixture = new MediationFixture(true)) {
            fixture.trade.setDaemonTradeStatus(MuSigDaemonTradeStatus.fromProto(liveStatusIn("Deposit")));
            keepStep(fixture, acceptanceInDoubt());
            fixture.rpc.previewRefusal.set(MusigdTestFailures.permanent());

            fixture.service.acceptMediationResult(fixture.trade);
            awaitCondition(() -> fixture.rpc.previewCalls.get() == 1);
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));

            assertThat(fixture.trade.findDaemonProblem()).hasValueSatisfying(problem -> {
                assertThat(problem.getOutcome()).isEqualTo(MusigdOutcome.MAYBE_APPLIED);
                assertThat(problem.getReason()).isNotEqualTo(MusigdReason.CONFLICTING_REPLAY);
            });
            // The pass below replays the payout from an alert in doubt, whose event the protocol dropped
            assertThat(MuSigCustomPayoutEligibility.isAcceptanceAlertInDoubt(fixture.trade)).isTrue();
            assertThat(fixture.trade.getEventQueue()).isEmpty();
            assertThat(fixture.rpc.signingCalls).hasValue(0);
            assertThatThrownBy(() -> fixture.service.rejectMediationResult(fixture.trade))
                    .isInstanceOf(MuSigCustomPayoutSignaturePendingException.class);

            fixture.rpc.tradeStatus.set(liveStatusWithThePayoutOfTheResult());
            Future<?> pass = startPass(fixture);
            completeSigning(fixture.rpc.signing.get(5, SECONDS));
            pass.get(10, SECONDS);
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));

            assertThat(fixture.rpc.previewCalls).hasValue(1);
            assertThat(fixture.trade.getTradeState()).isEqualTo(MuSigTradeState.CUSTOM_PAYOUT_SIGNED);
            assertThat(fixture.trade.findDaemonProblem()).isEmpty();
            assertThat(fixture.trade.getMyself().isMediationResultRejected()).isFalse();
        }
    }

    // A daemon which knows no such trade, cannot load it or aborted it serves no path of the trade, so its alert lifts
    // the hold: the rejection is the way to an agent (custom payout settlement spec, "Rejection")
    @Test
    void theAlertOfADaemonWithoutTheTradeLiftsTheHoldOfAnAcceptanceInDoubt() throws Exception {
        for (Object answer : List.of(MusigdTestFailures.failure(Status.Code.NOT_FOUND, Reason.REASON_TRADE_NOT_FOUND,
                        Outcome.OUTCOME_NOT_APPLIED_PERMANENT),
                TradeStatus.newBuilder().setStatus("unloadable").build(),
                TradeStatus.newBuilder().setStatus("aborted").build())) {
            try (MediationFixture fixture = new MediationFixture(true)) {
                keepStep(fixture, acceptanceInDoubt());
                fixture.rpc.tradeStatus.set(answer);

                runPass(fixture);
                fixture.service.rejectMediationResult(fixture.trade);
                fixture.finishProcessing();

                assertThat(fixture.trade.getMyself().isMediationResultRejected()).as(answer.toString()).isTrue();
                assertThat(fixture.rpc.signingCalls).hasValue(0);
            }
        }
    }

    // While only the status read fails, the reconciliation of an acceptance in doubt asks again after the longest
    // delay, not at the first step of the backoff, as the attempts of the record do not grow then
    @Test
    void anAcceptanceInDoubtAsksForTheFailingStatusOncePerMinute() throws Exception {
        try (MediationFixture fixture = new MediationFixture(true)) {
            MuSigDaemonProblem inDoubt = new MuSigDaemonProblem(MediationResultAcceptedEvent.class.getSimpleName(),
                    MusigdReason.STORE_FAILURE, MusigdOutcome.MAYBE_APPLIED, MuSigStepDecision.RECONCILE, 1,
                    System.currentTimeMillis(), System.currentTimeMillis(), Optional.empty());
            keepStep(fixture, inDoubt);

            for (int pass = 1; pass <= 3; pass++) {
                runPass(fixture);

                assertThat(fixture.service.findStepRetryDelay(fixture.trade.getId())).as("pass %d", pass)
                        .contains(Duration.ofSeconds(60));
                assertThat(fixture.trade.findDaemonProblem()).contains(inDoubt);
                assertThatThrownBy(() -> fixture.service.rejectMediationResult(fixture.trade))
                        .isInstanceOf(MuSigCustomPayoutSignaturePendingException.class);
            }
            assertThat(fixture.rpc.tradeStatusCalls).hasValue(3);
            assertThat(fixture.rpc.signingCalls).hasValue(0);
        }
    }

    // A restart lost the acceptance event of a record in doubt, and musigd did not sign. Nothing signs anew without a
    // click: the record holds until two status reads without a payout, the second sent at least 75 s after the first
    // was answered, prove that no earlier signing call can still sign (musigd API 1.1: no signature later than 60 s
    // after a call arrived). Then Accept and Reject are the user's again. The trade is the stored form of a record of
    // an earlier build, which needs no migration
    @Test
    void aRestartedAcceptanceInDoubtWithoutAPayoutIsReleasedByTwoReadsAtLeast75SecondsApart() throws Exception {
        try (MediationFixture fixture = new MediationFixture(storedWithAcceptanceInDoubt(), false)) {
            fixture.rpc.tradeStatus.set(liveStatusIn("BuyerReadyToRelease"));

            fixture.initialize();

            assertThat(fixture.rpc.tradeStatusCalls).hasValue(1);
            assertThat(fixture.trade.findDaemonProblem()).isPresent();
            assertThat(fixture.service.findStepRetryDelay(fixture.trade.getId())).contains(Duration.ofSeconds(60));
            assertThatThrownBy(() -> fixture.service.rejectMediationResult(fixture.trade))
                    .isInstanceOf(MuSigCustomPayoutSignaturePendingException.class);

            fixture.nanos.set(SECONDS.toNanos(74));
            runPass(fixture);
            assertThat(fixture.trade.findDaemonProblem()).isPresent();
            assertThatThrownBy(() -> fixture.service.rejectMediationResult(fixture.trade))
                    .isInstanceOf(MuSigCustomPayoutSignaturePendingException.class);

            fixture.nanos.set(SECONDS.toNanos(75));
            runPass(fixture);

            assertThat(fixture.trade.findDaemonProblem()).isEmpty();
            assertThat(fixture.service.hasStepRetry(fixture.trade.getId())).isFalse();
            assertThat(fixture.rpc.previewCalls).hasValue(0);
            assertThat(fixture.rpc.signingCalls).hasValue(0);
            fixture.service.rejectMediationResult(fixture.trade);
            fixture.finishProcessing();
            assertThat(fixture.trade.getMyself().isMediationResultRejected()).isTrue();
        }
    }

    // A stored alert in doubt has no event, as the protocol drops it. After a restart its resume reconciles it as it
    // reconciles RECONCILE: two reads without a payout, 75 s apart, end it and clear the record
    @Test
    void aRestartedAlertInDoubtWithoutAPayoutEndsByTheFence() throws Exception {
        try (MediationFixture fixture = new MediationFixture(storedWithAlertInDoubt(), false)) {
            fixture.rpc.tradeStatus.set(liveStatusIn("BuyerReadyToRelease"));

            fixture.initialize();

            assertThat(fixture.rpc.tradeStatusCalls).hasValue(1);
            assertThat(MuSigCustomPayoutEligibility.isAcceptanceAlertInDoubt(fixture.trade)).isTrue();
            assertThat(fixture.service.findStepRetryDelay(fixture.trade.getId())).contains(Duration.ofSeconds(60));
            assertThatThrownBy(() -> fixture.service.rejectMediationResult(fixture.trade))
                    .isInstanceOf(MuSigCustomPayoutSignaturePendingException.class);

            fixture.nanos.set(SECONDS.toNanos(75));
            runPass(fixture);

            assertThat(fixture.trade.findDaemonProblem()).isEmpty();
            assertThat(fixture.service.hasStepRetry(fixture.trade.getId())).isFalse();
            assertThat(fixture.rpc.signingCalls).hasValue(0);
            fixture.service.rejectMediationResult(fixture.trade);
            fixture.finishProcessing();
            assertThat(fixture.trade.getMyself().isMediationResultRejected()).isTrue();
        }
    }

    // A restarted alert in doubt whose daemon does not know the trade ends at the resume: the alert stays without the
    // hold, as such a daemon serves no path of the trade, and the rejection is the way to an agent
    @Test
    void aRestartedAlertInDoubtEndsAtTheResumeWhenTheDaemonDoesNotKnowTheTrade() throws Exception {
        try (MediationFixture fixture = new MediationFixture(storedWithAlertInDoubt(), false)) {
            fixture.rpc.tradeStatus.set(MusigdTestFailures.failure(Status.Code.NOT_FOUND,
                    Reason.REASON_TRADE_NOT_FOUND, Outcome.OUTCOME_NOT_APPLIED_PERMANENT));

            fixture.initialize();

            assertThat(fixture.trade.findDaemonProblem()).hasValueSatisfying(problem -> {
                assertThat(problem.getDecision()).isEqualTo(MuSigStepDecision.ALERT);
                assertThat(problem.getOutcome()).isEqualTo(MusigdOutcome.NOT_APPLIED_PERMANENT);
            });
            assertThat(MuSigCustomPayoutEligibility.isAcceptanceAlertInDoubt(fixture.trade)).isFalse();
            assertThat(fixture.service.hasStepRetry(fixture.trade.getId())).isFalse();
            fixture.service.rejectMediationResult(fixture.trade);
            fixture.finishProcessing();
            assertThat(fixture.trade.getMyself().isMediationResultRejected()).isTrue();
        }
    }

    // The wait counts from the answer of the first read, not from its send: a slow first read (here 10 s) delays the
    // release by its duration, as musigd may have taken a signing call until it answered
    @Test
    void theWaitOfAnAcceptanceInDoubtCountsFromTheAnswerOfTheFirstRead() throws Exception {
        try (MediationFixture fixture = new MediationFixture(storedWithAcceptanceInDoubt(), false)) {
            fixture.rpc.tradeStatus.set(liveStatusIn("BuyerReadyToRelease"));
            fixture.rpc.beforeTradeStatusAnswer.set(() -> fixture.nanos.compareAndSet(0, SECONDS.toNanos(10)));

            fixture.initialize();
            fixture.nanos.set(SECONDS.toNanos(84));
            runPass(fixture);

            assertThat(fixture.trade.findDaemonProblem()).isPresent();

            fixture.nanos.set(SECONDS.toNanos(85));
            runPass(fixture);

            assertThat(fixture.trade.findDaemonProblem()).isEmpty();
        }
    }

    // The next read of an acceptance in doubt comes after 60 s unless a sooner retry is armed, by the time it is due
    // and not by the delay it was armed with: a 10 min retry of a deposit timeout which is due in 30 s stays, a fresh
    // one gives way to the 60 s
    @Test
    void theReadOfAnAcceptanceInDoubtKeepsAnArmedRetryWhichIsDueSooner() throws Exception {
        try (MediationFixture fixture = new MediationFixture(true, MuSigTradeState.BUYER_INITIATED_PAYMENT)) {
            String tradeId = fixture.trade.getId();
            MuSigDaemonProblem inDoubt = new MuSigDaemonProblem(MediationResultAcceptedEvent.class.getSimpleName(),
                    MusigdReason.DEPOSIT_TIMED_OUT, MusigdOutcome.MAYBE_APPLIED, MuSigStepDecision.RECONCILE, 20,
                    System.currentTimeMillis(), System.currentTimeMillis(), Optional.empty());
            fixture.rpc.tradeStatus.set(liveStatusIn("BuyerReadyToRelease"));
            synchronized (fixture.protocol()) {
                fixture.trade.setDaemonProblem(inDoubt);
                fixture.service.onStepKept(fixture.trade, inDoubt);
            }
            assertThat(fixture.service.findStepRetryDelay(tradeId)).contains(Duration.ofMinutes(10));

            fixture.nanos.set(Duration.ofMinutes(10).minusSeconds(30).toNanos());
            runPass(fixture);

            assertThat(fixture.service.findStepRetryDelay(tradeId)).contains(Duration.ofMinutes(10));

            synchronized (fixture.protocol()) {
                fixture.service.onStepKept(fixture.trade, inDoubt);
            }
            runPass(fixture);

            assertThat(fixture.service.findStepRetryDelay(tradeId)).contains(Duration.ofSeconds(60));
            assertThat(fixture.trade.findDaemonProblem()).contains(inDoubt);
        }
    }

    // The count of acceptances is taken before a read is sent. An acceptance which enters during the first read and
    // leaves neither a record nor a queued event (here a click which a halt of trading held back) therefore starts no
    // run: a read 75 s later is a new first read, and only a read 75 s after that ends the doubt
    @Test
    void anAcceptanceDuringTheFirstReadStartsNoRun() throws Exception {
        try (MediationFixture fixture = new MediationFixture(storedWithAcceptanceInDoubt(), false)) {
            AuthorizedAlertData halt = haltOfTrading();
            AtomicBoolean firstRead = new AtomicBoolean(true);
            fixture.rpc.tradeStatus.set(liveStatusIn("BuyerReadyToRelease"));
            fixture.rpc.beforeTradeStatusAnswer.set(() -> {
                if (firstRead.getAndSet(false)) {
                    fixture.service.getAlertService().getAuthorizedAlertDataSet().add(halt);
                    fixture.protocol().handle(new MediationResultAcceptedEvent());
                }
            });

            fixture.initialize();
            fixture.nanos.set(SECONDS.toNanos(75));
            fixture.service.getAlertService().getAuthorizedAlertDataSet().remove(halt);
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));
            runPass(fixture);

            assertThat(fixture.trade.findDaemonProblem()).isPresent();
            assertThat(fixture.trade.getEventQueue()).isEmpty();
            assertThat(fixture.rpc.signingCalls).hasValue(0);

            fixture.nanos.set(SECONDS.toNanos(150));
            runPass(fixture);

            assertThat(fixture.trade.findDaemonProblem()).isEmpty();
        }
    }

    // A payout which appears in a later read is the earlier call's signature: the existing replay records it, and the
    // rejection is never accepted meanwhile
    @Test
    void aPayoutWhichAppearsBetweenTheReadsIsReplayedAndNeverReleased() throws Exception {
        try (MediationFixture fixture = new MediationFixture(storedWithAcceptanceInDoubt(), false)) {
            fixture.rpc.tradeStatus.set(liveStatusIn("BuyerReadyToRelease"));
            fixture.initialize();
            fixture.rpc.tradeStatus.set(liveStatusWithThePayoutOfTheResult());
            fixture.nanos.set(SECONDS.toNanos(80));

            Future<?> pass = startPass(fixture);
            StreamObserver<bisq.trade.protobuf.CustomPayoutPsbt> replay = fixture.rpc.signing.get(5, SECONDS);
            assertThatThrownBy(() -> fixture.service.rejectMediationResult(fixture.trade))
                    .isInstanceOf(MuSigCustomPayoutSignaturePendingException.class);
            completeSigning(replay);
            pass.get(10, SECONDS);
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));

            assertThat(fixture.rpc.previewCalls).hasValue(0);
            assertThat(fixture.trade.getTradeState()).isEqualTo(MuSigTradeState.CUSTOM_PAYOUT_SIGNED);
            assertThat(fixture.trade.findDaemonProblem()).isEmpty();
            assertThat(fixture.trade.getMyself().isMediationResultRejected()).isFalse();
        }
    }

    // A failed read and a status which bisq2 does not know, such as "unsettled" for a stored row in doubt, are no
    // read: they keep the record, ask again after 60 s, and break the run of absent reads neither
    @Test
    void aFailedOrUnsettledReadKeepsTheDoubtAndBreaksNothing() throws Exception {
        try (MediationFixture fixture = new MediationFixture(storedWithAcceptanceInDoubt(), false)) {
            fixture.rpc.tradeStatus.set(liveStatusIn("Deposit"));
            fixture.initialize();

            fixture.nanos.set(SECONDS.toNanos(30));
            fixture.rpc.tradeStatus.set(null);
            runPass(fixture);
            assertThat(fixture.service.findStepRetryDelay(fixture.trade.getId())).contains(Duration.ofSeconds(60));
            fixture.nanos.set(SECONDS.toNanos(80));
            fixture.rpc.tradeStatus.set(TradeStatus.newBuilder().setStatus("unsettled").setState("Deposit").build());
            runPass(fixture);
            assertThat(fixture.service.findStepRetryDelay(fixture.trade.getId())).contains(Duration.ofSeconds(60));
            assertThat(fixture.trade.findDaemonProblem()).isPresent();

            fixture.nanos.set(SECONDS.toNanos(90));
            fixture.rpc.tradeStatus.set(liveStatusIn("Deposit"));
            runPass(fixture);

            assertThat(fixture.trade.findDaemonProblem()).isEmpty();
            assertThat(fixture.rpc.signingCalls).hasValue(0);
        }
    }

    // An acceptance which ran between two reads (here a rerun which the preview refused for its fee rate, which signs
    // nothing but rewrites the record) starts the 75 s again: a status read before it does not count
    @Test
    void anAcceptanceBetweenTheReadsStartsTheWaitAgain() throws Exception {
        try (MediationFixture fixture = new MediationFixture(storedWithAcceptanceInDoubt(), false)) {
            fixture.rpc.tradeStatus.set(liveStatusIn("BuyerReadyToRelease"));
            fixture.initialize();
            fixture.rpc.previewRefusal.set(MusigdTestFailures.failure(Status.Code.FAILED_PRECONDITION,
                    Reason.REASON_FEE_TOO_LOW, Outcome.OUTCOME_NOT_APPLIED_PERMANENT));
            fixture.service.acceptMediationResult(fixture.trade);
            awaitCondition(() -> fixture.rpc.previewCalls.get() == 1);
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));

            fixture.nanos.set(SECONDS.toNanos(100));
            runPass(fixture);
            assertThat(fixture.trade.findDaemonProblem()).isPresent();
            fixture.nanos.set(SECONDS.toNanos(174));
            runPass(fixture);
            assertThat(fixture.trade.findDaemonProblem()).isPresent();
            assertThatThrownBy(() -> fixture.service.rejectMediationResult(fixture.trade))
                    .isInstanceOf(MuSigCustomPayoutSignaturePendingException.class);

            fixture.nanos.set(SECONDS.toNanos(175));
            runPass(fixture);

            assertThat(fixture.trade.findDaemonProblem()).isEmpty();
            assertThat(fixture.trade.customPayoutAcceptanceObservable().get())
                    .isEqualTo(MuSigCustomPayoutAcceptance.REFUSED_FEE_TOO_LOW);
            assertThat(fixture.rpc.signingCalls).hasValue(0);
        }
    }

    // In a state of musigd in which no payout can be signed any more, one status without a payout is conclusive. In a
    // state which bisq2 does not know as signable or unsignable (an empty one, Init, a new name) the doubt stays
    @Test
    void aStatusPastTheSignableStatesReleasesAtOnceAndAnUnknownStateNever() throws Exception {
        for (String state : List.of("TradeClosed:Cooperative", "BuyersWarning", "SellersWarning")) {
            try (MediationFixture fixture = new MediationFixture(true, MuSigTradeState.BUYER_INITIATED_PAYMENT)) {
                fixture.rpc.tradeStatus.set(liveStatusIn(state));
                keepStep(fixture, acceptanceInDoubt());

                runPass(fixture);

                assertThat(fixture.trade.findDaemonProblem()).as(state).isEmpty();
                assertThat(fixture.rpc.signingCalls).hasValue(0);
            }
        }
        try (MediationFixture seller = new MediationFixture(false)) {
            seller.rpc.tradeStatus.set(liveStatusIn("SellerReadyToRelease"));
            keepStep(seller, acceptanceInDoubt());

            runPass(seller);

            assertThat(seller.trade.findDaemonProblem()).isEmpty();
        }
        for (String state : List.of("", "Init", "ANewState")) {
            try (MediationFixture fixture = new MediationFixture(true, MuSigTradeState.BUYER_INITIATED_PAYMENT)) {
                fixture.rpc.tradeStatus.set(liveStatusIn(state));
                keepStep(fixture, acceptanceInDoubt());

                runPass(fixture);
                fixture.nanos.set(SECONDS.toNanos(200));
                runPass(fixture);

                assertThat(fixture.trade.findDaemonProblem()).as(state).isPresent();
            }
        }
    }

    // An acceptance which can never be signed any more (here the peer rejected the result) needs no daemon fact: the
    // record is released before the status read, also while the daemon cannot answer it
    @Test
    void anAcceptanceInDoubtWhichCanNoLongerBeSignedIsReleasedWithoutAStatus() throws Exception {
        try (MediationFixture fixture = new MediationFixture(true, MuSigTradeState.BUYER_INITIATED_PAYMENT)) {
            keepStep(fixture, acceptanceInDoubt());
            synchronized (fixture.protocol()) {
                fixture.trade.getPeer().setMediationResultRejected();
            }
            fixture.trade.setDaemonTradeStatus(statusWithCustomPayout(119_900, 79_900));

            runPass(fixture);

            assertThat(fixture.trade.findDaemonProblem()).isEmpty();
            assertThat(fixture.rpc.tradeStatusCalls).hasValue(0);
            assertThat(fixture.rpc.signingCalls).hasValue(0);
            assertThat(MuSigCustomPayoutEligibility.mayHoldUnrecordedSignatureOfTheResult(fixture.trade)).isFalse();
        }
    }

    // The automatic step replays only a payout which musigd reports: a peer's PSBT which arrives while the record is
    // in doubt and its event lost signs nothing anew
    @Test
    void aPeersPsbtSignsNothingWhileTheAcceptanceIsInDoubtAndItsEventLost() throws Exception {
        try (MediationFixture fixture = new MediationFixture(true, MuSigTradeState.BUYER_INITIATED_PAYMENT)) {
            keepStep(fixture, acceptanceInDoubt());

            fixture.service.onMessage(createPsbtMessage(fixture.trade));
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));

            assertThat(fixture.trade.getPeer().getCustomPayoutData()).isPresent();
            assertThat(fixture.rpc.previewCalls).hasValue(0);
            assertThat(fixture.rpc.signingCalls).hasValue(0);
            assertThat(fixture.trade.findDaemonProblem()).isPresent();
        }
    }

    // step-failures.md rule 8a, end to end: an honest message F whose CloseTrade musigd cannot run yet waits behind the
    // acceptance in doubt without its own record. The retry which it arms runs the reconciliation, which replays the
    // reported payout; the signed custom payout clears the record. F then stays unused (the handler of the custom
    // payout state ignores it), although the seller who sent it can no longer sign the custom payout, so the buyer's
    // payout waits for the Warning path: a named residual of step-failures.md, not a goal
    @Test
    void aKeptMessageFWaitsBehindTheAcceptanceInDoubtUntilTheReplayEndsIt() throws Exception {
        try (MediationFixture fixture = new MediationFixture(true, MuSigTradeState.BUYER_INITIATED_PAYMENT)) {
            MuSigTrade trade = fixture.trade;
            MuSigDaemonProblem inDoubt = acceptanceInDoubt();
            keepStep(fixture, inDoubt);
            fixture.rpc.closeTradeRefusal.set(MusigdTestFailures.retryable());
            PaymentReceivedMessage_F message = messageF(trade, "first");

            fixture.service.getExecutor().submit(() -> fixture.protocol().handle(message)).get(10, SECONDS);
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));

            assertThat(trade.findDaemonProblem()).contains(inDoubt);
            assertThat(trade.getEventQueue()).containsExactly(message);
            assertThat(fixture.rpc.closeTradeCalls).hasValue(1);
            assertThat(fixture.service.hasStepRetry(trade.getId())).isTrue();
            assertThatThrownBy(() -> fixture.service.rejectMediationResult(trade))
                    .isInstanceOf(MuSigCustomPayoutSignaturePendingException.class);

            // musigd holds the signature of the custom payout, so it refuses the cooperative close for good
            fixture.rpc.closeTradeRefusal.set(MusigdTestFailures.permanent());
            fixture.rpc.tradeStatus.set(liveStatusWithThePayoutOfTheResult());
            Future<?> pass = startPass(fixture);
            completeSigning(fixture.rpc.signing.get(5, SECONDS));
            pass.get(10, SECONDS);
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));

            assertThat(trade.getTradeState()).isEqualTo(MuSigTradeState.CUSTOM_PAYOUT_SIGNED);
            assertThat(trade.findDaemonProblem()).isEmpty();
            assertThat(trade.getEventQueue()).isEmpty();
            // The queue ran F once more before the replay, whose refusal stayed behind the doubt
            assertThat(fixture.rpc.closeTradeCalls).hasValue(2);
        }
    }

    // A refusal of an honest message F (here ILLEGAL_STATE) took the record of an acceptance in doubt before, which
    // lifted the hold of the rejection while musigd may hold the signature. It is only logged now
    @Test
    void aRefusedMessageFNeitherTakesTheRecordOfAnAcceptanceInDoubtNorLiftsItsHold() throws Exception {
        try (MediationFixture fixture = new MediationFixture(true, MuSigTradeState.BUYER_INITIATED_PAYMENT)) {
            MuSigTrade trade = fixture.trade;
            MuSigDaemonProblem inDoubt = acceptanceInDoubt();
            keepStep(fixture, inDoubt);
            fixture.rpc.closeTradeRefusal.set(MusigdTestFailures.permanent());
            PaymentReceivedMessage_F message = messageF(trade, "first");

            fixture.service.getExecutor().submit(() -> fixture.protocol().handle(message)).get(10, SECONDS);
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));

            assertThat(trade.findDaemonProblem()).contains(inDoubt);
            assertThat(fixture.service.hasStepRetry(trade.getId())).isFalse();
            assertThatThrownBy(() -> fixture.service.rejectMediationResult(trade))
                    .isInstanceOf(MuSigCustomPayoutSignaturePendingException.class);
            assertThat(trade.getMyself().isMediationResultRejected()).isFalse();
        }
    }

    // Once the acceptance in doubt is released, here as the peer rejected the result, a failed message F is recorded
    // again as any kept step
    @Test
    void aKeptMessageFTakesTheSlotOnceTheAcceptanceInDoubtIsReleased() throws Exception {
        try (MediationFixture fixture = new MediationFixture(true, MuSigTradeState.BUYER_INITIATED_PAYMENT)) {
            MuSigTrade trade = fixture.trade;
            keepStep(fixture, acceptanceInDoubt());
            fixture.rpc.closeTradeRefusal.set(MusigdTestFailures.permanent());
            PaymentReceivedMessage_F message = messageF(trade, "first");
            fixture.service.getExecutor().submit(() -> fixture.protocol().handle(message)).get(10, SECONDS);
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));
            synchronized (fixture.protocol()) {
                trade.getPeer().setMediationResultRejected();
            }

            runPass(fixture);

            // The pass which ends the doubt runs the queue, where F fails again and takes the free slot
            assertThat(fixture.rpc.closeTradeCalls).hasValue(2);
            assertThat(fixture.rpc.tradeStatusCalls).hasValue(0);
            assertThat(trade.findDaemonProblem()).hasValueSatisfying(problem -> {
                assertThat(problem.getStep()).isEqualTo(PaymentReceivedMessage_F.class.getSimpleName());
                assertThat(problem.getDecision()).isEqualTo(MuSigStepDecision.ALERT);
            });
        }
    }

    // A message F kept behind the acceptance in doubt has started its step, as a kept step which the record names has.
    // A ban of its sender which begins later does not hold it, so it runs once the doubt ends
    @Test
    void aMessageFKeptBehindTheAcceptanceInDoubtRunsAlsoWhenItsSenderWasBannedMeanwhile() throws Exception {
        try (MediationFixture fixture = new MediationFixture(true, MuSigTradeState.BUYER_INITIATED_PAYMENT)) {
            MuSigTrade trade = fixture.trade;
            keepStep(fixture, acceptanceInDoubt());
            fixture.rpc.closeTradeRefusal.set(MusigdTestFailures.retryable());
            PaymentReceivedMessage_F message = messageF(trade, "first");
            fixture.service.getExecutor().submit(() -> fixture.protocol().handle(message)).get(10, SECONDS);
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));
            when(fixture.bannedUserService.isUserProfileBanned(trade.getPeer().getNetworkId())).thenReturn(true);
            synchronized (fixture.protocol()) {
                trade.getPeer().setMediationResultRejected();
            }

            runPass(fixture);

            // F ran again despite the ban and, failing again, takes the free slot
            assertThat(fixture.rpc.closeTradeCalls).hasValue(2);
            assertThat(trade.findDaemonProblem()).map(MuSigDaemonProblem::getStep)
                    .contains(PaymentReceivedMessage_F.class.getSimpleName());
        }
    }

    // The exemption from the ban covers only a message whose step ran behind the doubt. A message F of a peer who was
    // banned before it arrived never ran, so it stays held while the doubt lasts and after its end
    @Test
    void aMessageOfAPeerBannedBeforeItArrivedStaysHeldBehindAndAfterTheDoubt() throws Exception {
        try (MediationFixture fixture = new MediationFixture(true, MuSigTradeState.BUYER_INITIATED_PAYMENT)) {
            MuSigTrade trade = fixture.trade;
            keepStep(fixture, acceptanceInDoubt());
            fixture.rpc.tradeStatus.set(liveStatusIn("BuyerReadyToRelease"));
            when(fixture.bannedUserService.isUserProfileBanned(trade.getPeer().getNetworkId())).thenReturn(true);
            PaymentReceivedMessage_F message = messageF(trade, "first");

            fixture.service.getExecutor().submit(() -> fixture.protocol().handle(message)).get(10, SECONDS);
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));
            runPass(fixture);

            assertThat(fixture.rpc.closeTradeCalls).hasValue(0);
            assertThat(MuSigCustomPayoutEligibility.isAcceptanceKeptInDoubt(trade)).isTrue();
            assertThat(trade.getEventQueue()).contains(message);

            synchronized (fixture.protocol()) {
                trade.getPeer().setMediationResultRejected();
            }
            runPass(fixture);

            assertThat(trade.findDaemonProblem()).isEmpty();
            assertThat(fixture.rpc.closeTradeCalls).hasValue(0);
            assertThat(trade.getEventQueue()).contains(message);
        }
    }

    // A kept message F leaves the timer of the acceptance in doubt as it is: that timer runs the queue too, so F arms
    // none of its own and does not move the next reconciliation
    @Test
    void aKeptMessageFLeavesTheTimerOfTheAcceptanceInDoubt() throws Exception {
        try (MediationFixture fixture = new MediationFixture(true, MuSigTradeState.BUYER_INITIATED_PAYMENT)) {
            MuSigTrade trade = fixture.trade;
            // A rerun refused for the deposit timeout keeps the doubt with the delay of 10 min, which differs from the
            // longest delay that F would arm
            MuSigDaemonProblem inDoubt = new MuSigDaemonProblem(MediationResultAcceptedEvent.class.getSimpleName(),
                    MusigdReason.DEPOSIT_TIMED_OUT, MusigdOutcome.MAYBE_APPLIED, MuSigStepDecision.RECONCILE, 2,
                    System.currentTimeMillis(), System.currentTimeMillis(), Optional.empty());
            synchronized (fixture.protocol()) {
                trade.setDaemonProblem(inDoubt);
                fixture.service.onStepKept(trade, inDoubt);
            }
            Optional<Duration> delay = fixture.service.findStepRetryDelay(trade.getId());
            assertThat(delay).contains(Duration.ofMinutes(10));
            fixture.rpc.closeTradeRefusal.set(MusigdTestFailures.retryable());
            PaymentReceivedMessage_F message = messageF(trade, "first");

            fixture.service.getExecutor().submit(() -> fixture.protocol().handle(message)).get(10, SECONDS);
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));

            assertThat(fixture.rpc.closeTradeCalls).hasValue(1);
            assertThat(trade.findDaemonProblem()).contains(inDoubt);
            assertThat(fixture.service.findStepRetryDelay(trade.getId())).isEqualTo(delay);
        }
    }

    // The release of the acceptance in doubt goes on with the queue in the same pass: a message F which waited behind
    // the doubt runs and, failing again, is recorded with its own retry, so it is never left without a record and a
    // timer
    @Test
    void theReleaseOfAnAcceptanceInDoubtRunsTheMessageFWhichWaitedBehindIt() throws Exception {
        try (MediationFixture fixture = new MediationFixture(true, MuSigTradeState.BUYER_INITIATED_PAYMENT)) {
            MuSigTrade trade = fixture.trade;
            keepStep(fixture, acceptanceInDoubt());
            fixture.rpc.closeTradeRefusal.set(MusigdTestFailures.retryable());
            PaymentReceivedMessage_F message = messageF(trade, "first");
            fixture.service.getExecutor().submit(() -> fixture.protocol().handle(message)).get(10, SECONDS);
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));
            synchronized (fixture.protocol()) {
                trade.getPeer().setMediationResultRejected();
            }

            runPass(fixture);

            assertThat(fixture.rpc.closeTradeCalls).hasValue(2);
            assertThat(trade.findDaemonProblem()).hasValueSatisfying(problem -> {
                assertThat(problem.getStep()).isEqualTo(PaymentReceivedMessage_F.class.getSimpleName());
                assertThat(problem.getDecision()).isEqualTo(MuSigStepDecision.RETRY);
            });
            assertThat(fixture.service.hasStepRetry(trade.getId())).isTrue();
        }
    }

    // musigd reports the signature of this result which the trade lost. A rejection would leave it unused
    // and the cooperative close impossible, so it is refused and the replay records the signature
    @Test
    void aRejectionWaitsForTheReplayOfAnUnrecordedSignatureOfTheResult() throws Exception {
        try (MediationFixture fixture = new MediationFixture(true)) {
            fixture.trade.setDaemonTradeStatus(statusWithCustomPayout(119_900, 79_900));

            assertThatThrownBy(() -> fixture.service.rejectMediationResult(fixture.trade))
                    .isInstanceOf(MuSigCustomPayoutSignaturePendingException.class);
            completeSigning(fixture.rpc.signing.get(5, SECONDS));
            fixture.finishProcessing();

            assertThat(fixture.trade.getMyself().isMediationResultRejected()).isFalse();
            assertThat(fixture.trade.getTradeState()).isEqualTo(MuSigTradeState.CUSTOM_PAYOUT_SIGNED);
            assertThat(fixture.rpc.previewCalls).hasValue(0);
        }
    }

    // A daemon signature with other payouts (the trade never replaces its result, so it comes from other trade data,
    // for example a restored data directory) cannot complete: musigd refuses its replay
    // for this result. Rejecting with arbitration is the way on, so it is not held back
    @Test
    void aRejectionIsAppliedWhenTheDaemonsSignatureIsOfAnotherResult() throws Exception {
        try (MediationFixture fixture = new MediationFixture(true)) {
            fixture.trade.setDaemonTradeStatus(statusWithCustomPayout(99_900, 99_900));

            fixture.service.rejectMediationResult(fixture.trade);
            fixture.finishProcessing();

            assertThat(fixture.trade.getMyself().isMediationResultRejected()).isTrue();
        }
    }

    // A Warning Tx of either trader ends the trade on the chain, so neither payment step may run. The domain
    // refuses them, also when the trade has not followed the daemon yet (a trading restriction holds the follow back)
    @Test
    void thePaymentStepsAreRefusedOnTheWarningPath() throws Exception {
        for (String warningState : List.of("BuyersWarning", "SellersWarning", "TradeClosed:SellersRedirect")) {
            try (MediationFixture buyer = new MediationFixture(true)) {
                buyer.trade.setDaemonTradeStatus(new MuSigDaemonTradeStatus(MuSigDaemonTradeStatus.Status.LIVE,
                        warningState, Optional.empty(), 1, 0, MuSigDaemonTradeStatus.DepositTimeout.NONE, 0));

                assertThatThrownBy(() -> buyer.service.paymentInitiated(buyer.trade)).as(warningState)
                        .isInstanceOf(MuSigWarningPathException.class);
            }
            try (MediationFixture seller = new MediationFixture(false)) {
                seller.trade.setDaemonTradeStatus(new MuSigDaemonTradeStatus(MuSigDaemonTradeStatus.Status.LIVE,
                        warningState, Optional.empty(), 1, 0, MuSigDaemonTradeStatus.DepositTimeout.NONE, 0));

                assertThatThrownBy(() -> seller.service.paymentReceiptConfirmed(seller.trade, NO_LATE_ACKNOWLEDGEMENT))
                        .as(warningState)
                        .isInstanceOf(MuSigWarningPathException.class);
                seller.finishProcessing();
                assertThat(seller.trade.getTradeState())
                        .isEqualTo(MuSigTradeState.SELLER_RECEIVED_INITIATED_PAYMENT_MESSAGE);
            }
        }
    }

    // A trade in a Warning state is on the Warning path without a daemon status, for example after a start before the
    // first status read. A payment event there has no transition and would wait in the event queue unseen, so the
    // domain refuses it (step-failures.md rule 13b)
    @Test
    void thePaymentStepsAreRefusedInAWarningStateWithoutADaemonStatus() throws Exception {
        for (MuSigTradeState warningState : List.of(MuSigTradeState.OWN_WARNING_TX_POSTED,
                MuSigTradeState.PEERS_WARNING_TX_SEEN)) {
            try (MediationFixture buyer = new MediationFixture(true, warningState)) {
                assertThat(buyer.trade.daemonTradeStatusObservable().get()).isNull();

                assertThatThrownBy(() -> buyer.service.paymentInitiated(buyer.trade)).as(warningState.name())
                        .isInstanceOf(MuSigWarningPathException.class);
            }
            try (MediationFixture seller = new MediationFixture(false, warningState)) {
                assertThatThrownBy(() -> seller.service.paymentReceiptConfirmed(seller.trade, NO_LATE_ACKNOWLEDGEMENT))
                        .as(warningState.name())
                        .isInstanceOf(MuSigWarningPathException.class);
                seller.finishProcessing();
                assertThat(seller.trade.getTradeState()).isEqualTo(warningState);
                assertThat(seller.trade.getEventQueue()).isEmpty();
            }
        }
    }

    // The rejection handler checks again under the monitor, so the caller learns from the outcome whether the
    // rejection is stored, and the screen shows a refusal instead of taking the click for a rejection.
    // Here the trader's own PSBT is stored, so the handler refuses
    @Test
    void theRejectionReportsWhetherTheHandlerStoredIt() throws Exception {
        try (MediationFixture fixture = new MediationFixture(true)) {
            assertThat(fixture.service.rejectMediationResult(fixture.trade).get(5, SECONDS)).isTrue();
            assertThat(fixture.trade.getMyself().isMediationResultRejected()).isTrue();
        }
        try (MediationFixture fixture = new MediationFixture(true)) {
            fixture.trade.getMyself().setMyCustomPayoutPsbt(new CustomPayoutPsbt(MuSigTestPsbts.psbt(),
                    CUSTOM_PAYOUT_TX_ID, 119_900, 79_900));

            assertThat(fixture.service.rejectMediationResult(fixture.trade).get(5, SECONDS)).isFalse();
            assertThat(fixture.trade.getMyself().isMediationResultRejected()).isFalse();
        }
    }

    // The rejection is final once stored, so a failed arbitration request after it does not report the rejection
    // as failed; the caller gets the stored rejection and the failure of the request apart
    @Test
    void aRejectionStaysStoredWhenTheArbitrationRequestFails() throws Exception {
        try (MediationFixture fixture = new MediationFixture(true)) {
            when(fixture.bannedUserService.isUserProfileBanned(any(NetworkId.class))).thenReturn(true);

            CompletableFuture<Boolean> rejection = fixture.service.rejectMediationResultAndRequestArbitration(
                    fixture.trade);

            assertThatThrownBy(() -> rejection.get(5, SECONDS))
                    .hasCauseInstanceOf(MuSigArbitrationRequestFailedException.class);
            assertThat(fixture.trade.getMyself().isMediationResultRejected()).isTrue();
            assertThat(fixture.trade.customPayoutAcceptanceObservable().get()).isEqualTo(MuSigCustomPayoutAcceptance.NONE);
        }
    }

    // A daemon signature of the result's split at another rate than the agreed prepared rate (for example from a build
    // which signed at a process-wide rate, or a restored data directory) cannot be replayed: the replay sends the
    // agreed rate and musigd refuses it (CONFLICTING_REPLAY). So it does not hold the rejection back
    @Test
    void aRejectionIsAppliedWhenTheDaemonSignedTheResultAtAnotherRate() throws Exception {
        try (MediationFixture fixture = new MediationFixture(true)) {
            long otherRate = fixture.trade.getFeeRates().preparedTxFeeRate() / 10;
            fixture.trade.setDaemonTradeStatus(statusWithCustomPayout(119_900, 79_900, otherRate));

            fixture.service.rejectMediationResult(fixture.trade);
            fixture.finishProcessing();

            assertThat(fixture.trade.getMyself().isMediationResultRejected()).isTrue();
        }
    }

    // The match is exact: a rate one sat/kwu above or below the agreed prepared rate is another request,
    // which musigd refuses as a conflicting replay, so it does not hold the rejection back
    @Test
    void aRejectionIsAppliedWhenTheDaemonsRateIsOneSatPerKwuOff() throws Exception {
        long preparedRate = MuSigFeeRateProvider.getPreparedTxFeeRate();
        for (long rate : List.of(preparedRate - 1, preparedRate + 1)) {
            try (MediationFixture fixture = new MediationFixture(true)) {
                assertThat(fixture.trade.getFeeRates().preparedTxFeeRate()).isEqualTo(preparedRate);
                fixture.trade.setDaemonTradeStatus(statusWithCustomPayout(119_900, 79_900, rate));

                fixture.service.rejectMediationResult(fixture.trade);
                fixture.finishProcessing();

                assertThat(fixture.trade.getMyself().isMediationResultRejected()).as("rate %s", rate).isTrue();
            }
        }
    }

    // The fee bound is that of the agreed rate (getMaxFee), not the 5 percent budget of the pot: a payout whose fee is
    // one sat above the bound is no payout of the replay and does not hold the rejection back, one at the bound does
    @Test
    void theRejectionWaitsUpToTheFeeBoundOfTheAgreedRate() throws Exception {
        long preparedRate = MuSigFeeRateProvider.getPreparedTxFeeRate();
        try (MediationFixture fixture = new MediationFixture(true)) {
            long maxFee = MuSigCustomPayoutValidation.getMaxFee(fixture.trade.getContract(), preparedRate);
            assertThat(maxFee).isLessThan(200_000 * MuSigCustomPayoutValidation.FEE_BUDGET_BASIS_POINTS / 10_000);
            long sellerFee = maxFee / 2;
            fixture.trade.setDaemonTradeStatus(statusWithCustomPayout(120_000 - (maxFee - sellerFee),
                    80_000 - sellerFee, preparedRate));

            assertThatThrownBy(() -> fixture.service.rejectMediationResult(fixture.trade))
                    .isInstanceOf(MuSigCustomPayoutSignaturePendingException.class);
        }
        try (MediationFixture fixture = new MediationFixture(true)) {
            long aboveBound = MuSigCustomPayoutValidation.getMaxFee(fixture.trade.getContract(), preparedRate) + 1;
            long sellerFee = aboveBound / 2;
            fixture.trade.setDaemonTradeStatus(statusWithCustomPayout(120_000 - (aboveBound - sellerFee),
                    80_000 - sellerFee, preparedRate));

            fixture.service.rejectMediationResult(fixture.trade);
            fixture.finishProcessing();

            assertThat(fixture.trade.getMyself().isMediationResultRejected()).isTrue();
        }
    }

    // With damaged stored fee rates every replay fails before its call (MuSigTrade.getFeeRates), so a matching daemon
    // payout can never be recorded and does not hold the rejection back
    @Test
    void aRejectionIsAppliedWhenTheStoredFeeRatesAreDamaged() throws Exception {
        MuSigTrade mediated = createMediatedTrade(true, MuSigTradeState.DEPOSIT_TX_CONFIRMED);
        bisq.trade.protobuf.Trade proto = mediated.toProto(false);
        MuSigTrade damaged = MuSigTrade.fromProto(proto.toBuilder()
                .setMuSigTrade(proto.getMuSigTrade().toBuilder().setAgreedPreparedTxFeeRate(1_000))
                .build());
        assertThatThrownBy(damaged::getFeeRates).isInstanceOf(IllegalStateException.class);
        try (MediationFixture fixture = new MediationFixture(damaged, true)) {
            fixture.trade.setDaemonTradeStatus(statusWithCustomPayout(119_900, 79_900,
                    MuSigFeeRateProvider.getPreparedTxFeeRate()));

            fixture.service.rejectMediationResult(fixture.trade);
            fixture.finishProcessing();

            assertThat(fixture.trade.getMyself().isMediationResultRejected()).isTrue();
        }
    }

    // musigd refused the replay of its signature for good (CONFLICTING_REPLAY): the replay can never record it, so the
    // kept acceptance with the alert does not hold the rejection back
    @Test
    void aRejectionIsAppliedWhenTheReplayWasRefusedAsAConflictingReplay() throws Exception {
        try (MediationFixture fixture = new MediationFixture(true)) {
            fixture.trade.setDaemonTradeStatus(statusWithCustomPayout(119_900, 79_900));
            fixture.service.acceptMediationResult(fixture.trade);
            fixture.rpc.signing.get(5, SECONDS).onError(MusigdTestFailures.failure(Status.Code.FAILED_PRECONDITION,
                    Reason.REASON_CONFLICTING_REPLAY, Outcome.OUTCOME_NOT_APPLIED_PERMANENT));
            awaitCondition(() -> fixture.trade.findDaemonProblem()
                    .filter(problem -> problem.getDecision() == MuSigStepDecision.ALERT)
                    .isPresent());

            fixture.service.rejectMediationResult(fixture.trade);
            fixture.finishProcessing();

            assertThat(fixture.trade.getMyself().isMediationResultRejected()).isTrue();
            assertThat(fixture.trade.findDaemonProblem()).isEmpty();
        }
    }

    // A kept acceptance with the alert for another reason (here TRADE_DEGRADED) runs again at the next start, and its
    // replay may record the signature then; a rejection now would end that replay, so it still waits
    @Test
    void aRejectionWaitsWhenTheReplayHasTheAlertForAnotherReason() throws Exception {
        try (MediationFixture fixture = new MediationFixture(true)) {
            fixture.trade.setDaemonTradeStatus(statusWithCustomPayout(119_900, 79_900));
            fixture.service.acceptMediationResult(fixture.trade);
            fixture.rpc.signing.get(5, SECONDS).onError(MusigdTestFailures.failure(Status.Code.FAILED_PRECONDITION,
                    Reason.REASON_TRADE_DEGRADED, Outcome.OUTCOME_NOT_APPLIED_PERMANENT));
            awaitCondition(() -> fixture.trade.findDaemonProblem()
                    .filter(problem -> problem.getDecision() == MuSigStepDecision.ALERT)
                    .isPresent());

            assertThatThrownBy(() -> fixture.service.rejectMediationResult(fixture.trade))
                    .isInstanceOf(MuSigCustomPayoutSignaturePendingException.class);

            assertThat(fixture.trade.getMyself().isMediationResultRejected()).isFalse();
            assertThat(fixture.trade.findDaemonProblem()).map(MuSigDaemonProblem::getReason)
                    .contains(MusigdReason.TRADE_DEGRADED);
        }
    }

    // SignSwapTx is ILLEGAL_STATE once the trader signed a custom payout, so the seller's confirmation would only
    // become a kept alert; it is refused and the replay records the signature
    @Test
    void theReceiptConfirmationWaitsWhileTheDaemonHoldsACustomPayoutSignature() throws Exception {
        try (MediationFixture fixture = new MediationFixture(false)) {
            fixture.trade.setDaemonTradeStatus(statusWithCustomPayout(119_900, 79_900));

            assertThatThrownBy(() -> fixture.service.paymentReceiptConfirmed(fixture.trade, NO_LATE_ACKNOWLEDGEMENT))
                    .isInstanceOf(MuSigCustomPayoutSignaturePendingException.class);
            completeSigning(fixture.rpc.signing.get(5, SECONDS));
            fixture.finishProcessing();

            assertThat(fixture.rpc.swapSigning).isNotDone();
            assertThat(fixture.trade.getTradeState()).isEqualTo(MuSigTradeState.CUSTOM_PAYOUT_SIGNED);
        }
    }

    // The record of an acceptance whose signing call left its outcome in doubt. Many attempts give the longest delay,
    // so the timer of a test does not fire during it
    private static MuSigDaemonProblem acceptanceInDoubt() {
        return new MuSigDaemonProblem(MediationResultAcceptedEvent.class.getSimpleName(), MusigdReason.STORE_FAILURE,
                MusigdOutcome.MAYBE_APPLIED, MuSigStepDecision.RECONCILE, 20, System.currentTimeMillis(),
                System.currentTimeMillis(), Optional.empty());
    }

    // An alert of the acceptance which keeps the outcome in doubt. Fixed dates, so that two of them are equal
    private static MuSigDaemonProblem alertInDoubt() {
        return new MuSigDaemonProblem(MediationResultAcceptedEvent.class.getSimpleName(), MusigdReason.ILLEGAL_STATE,
                MusigdOutcome.MAYBE_APPLIED, MuSigStepDecision.ALERT, 20, 0, 0, Optional.empty());
    }

    // The stored form of a buyer who paid and whose acceptance is in doubt, as after a restart: no event, no timer
    private static MuSigTrade storedWithAcceptanceInDoubt() throws Exception {
        MuSigTrade trade = createMediatedTrade(true, MuSigTradeState.BUYER_INITIATED_PAYMENT);
        trade.setDaemonProblem(acceptanceInDoubt());
        return MuSigTrade.fromProto(trade.toProto(false));
    }

    // The stored form of a buyer who paid and whose acceptance is an alert in doubt, as after a restart
    private static MuSigTrade storedWithAlertInDoubt() throws Exception {
        MuSigTrade trade = createMediatedTrade(true, MuSigTradeState.BUYER_INITIATED_PAYMENT);
        trade.setDaemonProblem(alertInDoubt());
        return MuSigTrade.fromProto(trade.toProto(false));
    }

    private static TradeStatus liveStatusIn(String state) {
        return TradeStatus.newBuilder().setStatus("live").setState(state).build();
    }

    // The payout which the replay of the fixture's result signs (completeSigning)
    private static TradeStatus liveStatusWithThePayoutOfTheResult() {
        return liveStatusIn("CustomPayoutSigned").toBuilder()
                .setCustomPayout(bisq.trade.protobuf.CustomPayoutStatus.newBuilder()
                        .setTxId(CUSTOM_PAYOUT_TX_ID)
                        .setBuyersPayoutAmountIncludingFee(119_900)
                        .setSellersPayoutAmountIncludingFee(79_900)
                        .setFeeRate(MuSigFeeRateProvider.getPreparedTxFeeRate())
                        .setSendState("SIGNED"))
                .build();
    }

    // A payout of the fixture's result at the agreed rate whose fee is one sat above the bound of that rate, so the
    // replay can never record it (theRejectionWaitsUpToTheFeeBoundOfTheAgreedRate)
    private static TradeStatus liveStatusWithAPayoutAboveTheFeeBound(MuSigTrade trade) {
        long rate = MuSigFeeRateProvider.getPreparedTxFeeRate();
        long fee = MuSigCustomPayoutValidation.getMaxFee(trade.getContract(), rate) + 1;
        long sellerPayout = 80_000 - fee / 2;
        long buyerPayout = 120_000 - (fee - fee / 2);
        return liveStatusIn("CustomPayoutSigned").toBuilder()
                .setCustomPayout(bisq.trade.protobuf.CustomPayoutStatus.newBuilder()
                        .setTxId(MuSigTestPsbts.customPayout(buyerPayout, sellerPayout).txId())
                        .setBuyersPayoutAmountIncludingFee(buyerPayout)
                        .setSellersPayoutAmountIncludingFee(sellerPayout)
                        .setFeeRate(rate)
                        .setSendState("SIGNED"))
                .build();
    }

    // Answers the replay with the reported payout, or with a PSBT whose outputs are not the returned payouts
    private static void answerTheReplay(StreamObserver<bisq.trade.protobuf.CustomPayoutPsbt> response,
                                        TradeStatus reported,
                                        boolean asReported) {
        long buyerPayout = reported.getCustomPayout().getBuyersPayoutAmountIncludingFee();
        long sellerPayout = reported.getCustomPayout().getSellersPayoutAmountIncludingFee();
        MuSigTestPsbts.Fixture psbt = asReported
                ? MuSigTestPsbts.customPayout(buyerPayout, sellerPayout)
                : new MuSigTestPsbts.Fixture(MuSigTestPsbts.psbt(), MuSigTestPsbts.TX_ID);
        response.onNext(new CustomPayoutPsbt(psbt.psbt(), psbt.txId(), buyerPayout, sellerPayout).toProto(false));
        response.onCompleted();
    }

    // Records the problem as a failed step would, without its timer
    private static void keepStep(MediationFixture fixture, MuSigDaemonProblem problem) {
        synchronized (fixture.protocol()) {
            fixture.trade.setDaemonProblem(problem);
        }
    }

    // Runs the kept step as its timer would. A step which the pass starts holds the worker until its daemon call is
    // answered, so the caller answers it before it waits for the returned future
    private static Future<?> startPass(MediationFixture fixture) {
        MuSigProtocol protocol = fixture.protocol();
        return fixture.service.getExecutor().submit(() -> fixture.service.runKeptStep(protocol));
    }

    private static void runPass(MediationFixture fixture) throws Exception {
        startPass(fixture).get(10, SECONDS);
        fixture.service.awaitTradeTasks(Duration.ofSeconds(5));
    }

    // At the prepared rate of the fixture's trades, which have no agreed rates (MuSigTrade.getFeeRates): musigd signs
    // a custom payout at the rate of the request, which is the agreed prepared rate
    private static MuSigDaemonTradeStatus statusWithCustomPayout(long buyerPayout, long sellerPayout) {
        return statusWithCustomPayout(buyerPayout, sellerPayout, MuSigFeeRateProvider.getPreparedTxFeeRate());
    }

    private static MuSigDaemonTradeStatus statusWithCustomPayout(long buyerPayout, long sellerPayout, long feeRate) {
        return new MuSigDaemonTradeStatus(MuSigDaemonTradeStatus.Status.LIVE, "CustomPayoutSigned", Optional.empty(),
                1, 0, MuSigDaemonTradeStatus.DepositTimeout.NONE, 0,
                Optional.of(new MuSigDaemonTradeStatus.CustomPayout(CUSTOM_PAYOUT_TX_ID, buyerPayout, sellerPayout,
                        feeRate, false, MuSigDaemonTradeStatus.SendState.SIGNED)));
    }

    // SignCustomPayoutTx answers DEPOSIT_RECLAIMING while the deposit inputs are reclaimed: the DepositTx may still
    // confirm, so the acceptance is kept and runs again once per block interval. The dispute path stays open: the
    // trade keeps its state and the user can still reject the result
    @Test
    void aCustomPayoutSignatureRefusedDuringTheReclaimWaitsForTheNextBlockInterval() throws Exception {
        try (MediationFixture fixture = new MediationFixture(true)) {
            fixture.service.acceptMediationResult(fixture.trade);
            fixture.rpc.signing.get(5, SECONDS).onError(MusigdTestFailures.failure(Status.Code.FAILED_PRECONDITION,
                    Reason.REASON_DEPOSIT_RECLAIMING, Outcome.OUTCOME_NOT_APPLIED_RETRYABLE));
            awaitCondition(() -> fixture.service.hasStepRetry(fixture.trade.getId()));

            assertThat(fixture.service.findStepRetryDelay(fixture.trade.getId())).contains(Duration.ofMinutes(10));
            assertThat(fixture.trade.findDaemonProblem()).map(MuSigDaemonProblem::getReason)
                    .contains(MusigdReason.DEPOSIT_RECLAIMING);
            assertThat(fixture.trade.getTradeState()).isEqualTo(MuSigTradeState.DEPOSIT_TX_CONFIRMED);

            fixture.service.rejectMediationResult(fixture.trade);
            fixture.finishProcessing();

            assertThat(fixture.trade.getMyself().isMediationResultRejected()).isTrue();
            assertThat(fixture.service.hasStepRetry(fixture.trade.getId())).isFalse();
        }
    }

    // The kept acceptance of a refusal during the reclaim signs once its retry finds the daemon ready: the trade
    // reaches CUSTOM_PAYOUT_SIGNED with no problem and no pending acceptance left. The test runs the step as its timer
    // would; the timer, still armed in the test, then finds no kept step
    @Test
    void aKeptCustomPayoutAcceptanceSignsWhenTheRetryFindsTheDaemonReady() throws Exception {
        try (MediationFixture fixture = new MediationFixture(true)) {
            fixture.rpc.tradeStatus.set(TradeStatus.newBuilder().setStatus("live").setState("Deposit").build());
            fixture.service.acceptMediationResult(fixture.trade);
            fixture.rpc.signing.get(5, SECONDS).onError(MusigdTestFailures.failure(Status.Code.FAILED_PRECONDITION,
                    Reason.REASON_DEPOSIT_RECLAIMING, Outcome.OUTCOME_NOT_APPLIED_RETRYABLE));
            awaitCondition(() -> fixture.service.hasStepRetry(fixture.trade.getId()));
            MuSigDaemonProblem problem = fixture.trade.findDaemonProblem().orElseThrow();

            CompletableFuture<Void> retry = CompletableFuture.runAsync(() -> {
                try {
                    fixture.runKeptStep(problem);
                } catch (Exception e) {
                    throw new IllegalStateException(e);
                }
            });
            awaitCondition(() -> fixture.rpc.signingCalls.get() == 2);
            completeSigning(fixture.rpc.latestSigning.get());
            retry.get(10, SECONDS);
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));

            assertThat(fixture.trade.getTradeState()).isEqualTo(MuSigTradeState.CUSTOM_PAYOUT_SIGNED);
            assertThat(fixture.trade.findDaemonProblem()).isEmpty();
            assertThat(fixture.trade.customPayoutAcceptanceObservable().get()).isEqualTo(MuSigCustomPayoutAcceptance.NONE);
            assertThat(fixture.rpc.signingCalls).hasValue(2);
        }
    }

    // SignCustomPayoutTx answers DEPOSIT_TIMED_OUT once the deposit timeout reads RECLAIMED. The trade saw its
    // DepositTx confirmed, so neither the answer nor the report fails it: the step waits at the block interval and the
    // report raises the daemon status alert, which asks the user not to rely on the trade
    @Test
    void aCustomPayoutSignatureRefusedWithTheDepositTimeoutKeepsTheTradeAndTheReportAlerts() throws Exception {
        try (MediationFixture fixture = new MediationFixture(true)) {
            fixture.service.acceptMediationResult(fixture.trade);
            fixture.rpc.signing.get(5, SECONDS).onError(MusigdTestFailures.failure(Status.Code.FAILED_PRECONDITION,
                    Reason.REASON_DEPOSIT_TIMED_OUT, Outcome.OUTCOME_NOT_APPLIED_PERMANENT));
            awaitCondition(() -> fixture.service.hasStepRetry(fixture.trade.getId()));
            assertThat(fixture.service.findStepRetryDelay(fixture.trade.getId())).contains(Duration.ofMinutes(10));

            fixture.rpc.tradeStatus.set(TradeStatus.newBuilder().setStatus("live").setState("Deposit")
                    .setDepositTimeout("RECLAIMED").build());
            int calls = fixture.rpc.tradeStatusCalls.get();
            fixture.service.onDepositTxStatus(fixture.trade, new MuSigDepositTxTracker(true),
                    new MuSigDepositTxStatus(EXPLORER_DEPOSIT_TX_ID, 3, 800_150));
            awaitCondition(() -> fixture.rpc.tradeStatusCalls.get() > calls);
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));

            assertThat(fixture.trade.getTradeState()).isEqualTo(MuSigTradeState.DEPOSIT_TX_CONFIRMED);
            assertThat(fixture.trade.findDaemonProblem()).map(MuSigDaemonProblem::getDecision)
                    .contains(MuSigStepDecision.RETRY);
            assertThat(MuSigTradeAlert.find(fixture.trade)).contains(MuSigTradeAlert.DAEMON_STATUS);
        }
    }

    // A preview which the daemon cannot answer yet keeps the acceptance and runs it again on the retry timer, as a
    // signature would; nothing is signed meanwhile
    @Test
    void aPreviewWhichTheDaemonCannotAnswerYetKeepsTheAcceptanceForItsRetry() throws Exception {
        try (MediationFixture fixture = new MediationFixture(true)) {
            fixture.rpc.previewRefusal.set(MusigdTestFailures.failure(Status.Code.UNAVAILABLE,
                    Reason.REASON_CHAIN_BACKEND_UNAVAILABLE, Outcome.OUTCOME_NOT_APPLIED_RETRYABLE));

            fixture.service.acceptMediationResult(fixture.trade);
            awaitCondition(() -> fixture.service.hasStepRetry(fixture.trade.getId()));
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));

            assertThat(fixture.trade.findDaemonProblem()).map(MuSigDaemonProblem::getStep)
                    .contains(MediationResultAcceptedEvent.class.getSimpleName());
            assertThat(fixture.trade.findDaemonProblem()).map(MuSigDaemonProblem::getReason)
                    .contains(MusigdReason.CHAIN_BACKEND_UNAVAILABLE);
            assertThat(fixture.rpc.signingCalls).hasValue(0);
            assertThat(fixture.trade.getTradeState()).isEqualTo(MuSigTradeState.DEPOSIT_TX_CONFIRMED);
            assertThat(fixture.trade.customPayoutAcceptanceObservable().get())
                    .isEqualTo(MuSigCustomPayoutAcceptance.SIGNING);

            // A second acceptance while the first is kept runs nothing
            fixture.service.acceptMediationResult(fixture.trade);
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));
            assertThat(fixture.rpc.previewCalls).hasValue(1);
            assertThat(fixture.trade.getEventQueue()).filteredOn(MediationResultAcceptedEvent.class::isInstance)
                    .hasSize(1);

            // The rejection ends the kept acceptance
            fixture.service.rejectMediationResult(fixture.trade);
            fixture.finishProcessing();
            assertThat(fixture.trade.customPayoutAcceptanceObservable().get())
                    .isEqualTo(MuSigCustomPayoutAcceptance.NONE);
        }
    }

    // A preview which the daemon refuses for good drops the acceptance: nothing is kept which would sign later
    // without the user, who accepts again once the result changed
    @Test
    void aPermanentlyRefusedPreviewDropsTheAcceptance() throws Exception {
        try (MediationFixture fixture = new MediationFixture(true)) {
            fixture.rpc.previewRefusal.set(MusigdTestFailures.failure(Status.Code.FAILED_PRECONDITION,
                    Reason.REASON_FEE_TOO_LOW, Outcome.OUTCOME_NOT_APPLIED_PERMANENT));

            fixture.service.acceptMediationResult(fixture.trade);
            awaitCondition(() -> fixture.rpc.previewCalls.get() == 1);
            fixture.finishProcessing();

            assertThat(fixture.service.hasStepRetry(fixture.trade.getId())).isFalse();
            assertThat(fixture.trade.findDaemonProblem()).isEmpty();
            assertThat(fixture.trade.getEventQueue()).noneMatch(MediationResultAcceptedEvent.class::isInstance);
            assertThat(fixture.rpc.signingCalls).hasValue(0);
            assertThat(fixture.trade.getMyself().getCustomPayoutData()).isEmpty();
            assertThat(fixture.trade.getTradeState()).isEqualTo(MuSigTradeState.DEPOSIT_TX_CONFIRMED);
            // The user sees why nothing was signed
            assertThat(fixture.trade.customPayoutAcceptanceObservable().get())
                    .isEqualTo(MuSigCustomPayoutAcceptance.REFUSED_FEE_TOO_LOW);
        }
    }

    // A preview which fails the trader's own checks is a refusal without a fee cause
    @Test
    void aPreviewWhichFailsTheChecksIsShownAsRefused() throws Exception {
        try (MediationFixture fixture = new MediationFixture(true)) {
            fixture.rpc.previewRefusal.set(MusigdTestFailures.failure(Status.Code.INVALID_ARGUMENT,
                    Reason.REASON_PAYOUT_NOT_BUILDABLE, Outcome.OUTCOME_NOT_APPLIED_PERMANENT));

            fixture.service.acceptMediationResult(fixture.trade);
            awaitCondition(() -> fixture.rpc.previewCalls.get() == 1);
            fixture.finishProcessing();

            assertThat(fixture.trade.customPayoutAcceptanceObservable().get())
                    .isEqualTo(MuSigCustomPayoutAcceptance.REFUSED);
        }
    }

    // A signed acceptance leaves no acceptance state behind
    @Test
    void aSignedAcceptanceEndsTheSigningState() throws Exception {
        try (MediationFixture fixture = new MediationFixture(true)) {
            fixture.service.acceptMediationResult(fixture.trade);
            completeSigning(fixture.rpc.signing.get(5, SECONDS));
            fixture.finishProcessing();

            assertThat(fixture.trade.getTradeState()).isEqualTo(MuSigTradeState.CUSTOM_PAYOUT_SIGNED);
            assertThat(fixture.trade.customPayoutAcceptanceObservable().get())
                    .isEqualTo(MuSigCustomPayoutAcceptance.NONE);
        }
    }

    @Test
    void rejectionReturnsWhileNormalSigningIsWaitingForAnRpcResponse() throws Exception {
        try (MediationFixture fixture = new MediationFixture(false)) {
            fixture.enableConcurrentProcessing(3);
            showTheDepositConfirmedOnRegtest(fixture.trade);
            fixture.service.paymentReceiptConfirmed(fixture.trade, NO_LATE_ACKNOWLEDGEMENT);
            StreamObserver<SwapTxSignatureResponse> response = fixture.rpc.swapSigning.get(5, SECONDS);

            fixture.caller.submit(() -> fixture.service.rejectMediationResult(fixture.trade)).get(5, SECONDS);
            fixture.service.acceptMediationResult(fixture.trade);
            awaitProtocolWaiters(fixture, 2);
            assertThat(fixture.trade.getMyself().isMediationResultRejected()).isFalse();

            response.onNext(SwapTxSignatureResponse.newBuilder()
                    .setPeerOutputPrvKeyShare(ByteString.copyFrom(MuSigTestKeys.scalar(4))).build());
            response.onCompleted();

            fixture.finishProcessing();
            assertThat(fixture.trade.getMyself().isMediationResultRejected()).isTrue();
            assertThat(fixture.trade.getTradeState()).isEqualTo(MuSigTradeState.SELLER_CONFIRMED_PAYMENT_RECEIPT);
            assertThat(fixture.trade.getEventQueue()).noneMatch(MediationResultAcceptedEvent.class::isInstance);
            assertThat(fixture.rpc.signing).isNotDone();
        }
    }

    // trade-restrictions.md, known limitation "A confirmation under a ban moves only the own trade": the confirmation
    // of the receipt commits the seller's trade, while the sender refuses message F to the banned peer before the
    // confidential send, so the network keeps no copy to send again
    @Test
    void aReceiptConfirmedUnderABanOfThePeerMovesOnlyTheOwnTrade() throws Exception {
        try (MediationFixture fixture = new MediationFixture(false)) {
            when(fixture.bannedUserService.isUserProfileBanned(fixture.trade.getPeer().getNetworkId())).thenReturn(true);
            showTheDepositConfirmedOnRegtest(fixture.trade);

            fixture.service.paymentReceiptConfirmed(fixture.trade, NO_LATE_ACKNOWLEDGEMENT);
            StreamObserver<SwapTxSignatureResponse> response = fixture.rpc.swapSigning.get(5, SECONDS);
            response.onNext(SwapTxSignatureResponse.newBuilder()
                    .setPeerOutputPrvKeyShare(ByteString.copyFrom(MuSigTestKeys.scalar(4))).build());
            response.onCompleted();
            fixture.finishProcessing();

            assertThat(fixture.trade.getTradeState()).isEqualTo(MuSigTradeState.SELLER_CONFIRMED_PAYMENT_RECEIPT);
            verify(fixture.networkService, never()).confidentialSend(any(PaymentReceivedMessage_F.class), any(), any());
        }
    }

    // Before, all trades shared one worker and the step held the monitor of its trade across the daemon call.
    // Now the call of one trade runs outside of the monitor, and the tasks of another trade run meanwhile.
    @Test
    void daemonCallOfOneTradeHoldsNeitherItsMonitorNorTheTasksOfAnotherTrade() throws Exception {
        try (MediationFixture fixture = new MediationFixture(createMediatedTrade(false,
                MuSigTradeState.SELLER_RECEIVED_INITIATED_PAYMENT_MESSAGE), false)) {
            MuSigTrade otherTrade = createMediatedTrade(true, MuSigTradeState.DEPOSIT_TX_CONFIRMED);
            fixture.service.getPersistableStore().addTrade(otherTrade);
            fixture.service.initialize().get(5, SECONDS);
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));

            showTheDepositConfirmedOnRegtest(fixture.trade);
            fixture.service.paymentReceiptConfirmed(fixture.trade, NO_LATE_ACKNOWLEDGEMENT);
            StreamObserver<SwapTxSignatureResponse> response = fixture.rpc.swapSigning.get(5, SECONDS);

            MuSigProtocol protocol = fixture.service.getTradeProtocolById().get(fixture.trade.getId());
            CompletableFuture.runAsync(() -> {
                synchronized (protocol) {
                    assertThat(fixture.trade.getTradeState())
                            .isEqualTo(MuSigTradeState.SELLER_RECEIVED_INITIATED_PAYMENT_MESSAGE);
                }
            }).get(5, SECONDS);
            CompletableFuture<Void> rejected = new CompletableFuture<>();
            Pin pin = otherTrade.getMyself().mediationResultRejectedObservable().addObserver(value -> {
                if (value) {
                    rejected.complete(null);
                }
            });
            try {
                fixture.service.rejectMediationResult(otherTrade);
                rejected.get(5, SECONDS);
            } finally {
                pin.unbind();
            }

            response.onNext(SwapTxSignatureResponse.newBuilder()
                    .setPeerOutputPrvKeyShare(ByteString.copyFrom(MuSigTestKeys.scalar(4))).build());
            response.onCompleted();
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));
            assertThat(fixture.trade.getTradeState()).isEqualTo(MuSigTradeState.SELLER_CONFIRMED_PAYMENT_RECEIPT);
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void settlementRpcDoesNotHoldTheLockForAnotherTrade(boolean finalize) throws Exception {
        try (MediationFixture fixture = new MediationFixture(
                createMediatedTrade(true, MuSigTradeState.DEPOSIT_TX_CONFIRMED), false)) {
            MuSigTrade otherTrade = createMediatedTrade(false, MuSigTradeState.DEPOSIT_TX_CONFIRMED);
            fixture.service.getPersistableStore().addTrade(otherTrade);
            fixture.service.initialize().get(5, SECONDS);
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));
            fixture.enableConcurrentProcessing(2);
            if (finalize) {
                fixture.trade.getPeer().setPeersCustomPayoutPsbt(
                        new PeerCustomPayoutPsbt(CUSTOM_PAYOUT_TX_ID, MuSigTestPsbts.psbtOfOtherSigner()));
            }

            fixture.service.acceptMediationResult(fixture.trade);
            StreamObserver<bisq.trade.protobuf.CustomPayoutPsbt> signing = fixture.rpc.signing.get(5, SECONDS);
            if (finalize) {
                completeSigning(signing);
                fixture.rpc.closing.get(5, SECONDS);
            }

            CompletableFuture<Void> rejected = new CompletableFuture<>();
            Pin pin = otherTrade.getMyself().mediationResultRejectedObservable().addObserver(value -> {
                if (value) {
                    rejected.complete(null);
                }
            });
            try {
                fixture.service.rejectMediationResult(otherTrade);
                rejected.get(5, SECONDS);
                assertThat(otherTrade.getMyself().isMediationResultRejected()).isTrue();
                assertThat(fixture.trade.getTradeState()).isEqualTo(finalize
                        ? MuSigTradeState.CUSTOM_PAYOUT_SIGNED : MuSigTradeState.DEPOSIT_TX_CONFIRMED);
            } finally {
                pin.unbind();
            }

            if (finalize) {
                completeClosing(fixture.rpc.closing.get(5, SECONDS));
            } else {
                completeSigning(signing);
            }
            fixture.finishProcessing();
            assertThat(fixture.trade.getTradeState()).isEqualTo(finalize
                    ? MuSigTradeState.CUSTOM_PAYOUT_CLOSED_TRADE : MuSigTradeState.CUSTOM_PAYOUT_SIGNED);
        }
    }

    @Test
    void mediatorUpdateWaitsForSigningWithoutBlockingMessageDelivery() throws Exception {
        try (MediationFixture fixture = new MediationFixture(true)) {
            fixture.addChannel();
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));
            fixture.enableConcurrentProcessing(2);
            fixture.service.acceptMediationResult(fixture.trade);
            StreamObserver<bisq.trade.protobuf.CustomPayoutPsbt> signing = fixture.rpc.signing.get(5, SECONDS);
            CompletableFuture<Void> reopened = new CompletableFuture<>();
            Pin pin = fixture.trade.getTradeDispute().disputeStateObservable().addObserver(state -> {
                if (state == MuSigDisputeState.MEDIATION_RE_OPENED) {
                    reopened.complete(null);
                }
            });
            try {
                fixture.caller.submit(() -> fixture.service.onMessage(
                        createMediationMessage(fixture.trade, MediationCaseState.RE_OPENED))).get(5, SECONDS);
                awaitProtocolWaiters(fixture, 1);

                assertThat(reopened).isNotDone();
                assertThat(fixture.trade.getTradeDispute().getDisputeState()).isEqualTo(MuSigDisputeState.MEDIATION_CLOSED);

                completeSigning(signing);
                reopened.get(5, SECONDS);
                fixture.finishProcessing();
                assertThat(fixture.trade.getTradeState()).isEqualTo(MuSigTradeState.CUSTOM_PAYOUT_SIGNED);
            } finally {
                pin.unbind();
            }
        }
    }

    @Test
    void peerPsbtWaitsForLocalSigningAndDuplicateDeliveryFinalizesOnlyOnce() throws Exception {
        try (MediationFixture fixture = new MediationFixture(true)) {
            fixture.enableConcurrentProcessing(3);
            fixture.service.acceptMediationResult(fixture.trade);
            StreamObserver<bisq.trade.protobuf.CustomPayoutPsbt> signing = fixture.rpc.signing.get(5, SECONDS);
            MuSigCustomPayoutPsbtMessage message = createPsbtMessage(fixture.trade);

            fixture.service.onMessage(message);
            fixture.service.onMessage(message);
            awaitProtocolWaiters(fixture, 2);
            assertThat(fixture.trade.getPeer().getCustomPayoutData()).isEmpty();
            assertThat(fixture.rpc.closing).isNotDone();

            completeSigning(signing);
            StreamObserver<CustomCloseTradeResponse> closing = fixture.rpc.closing.get(5, SECONDS);
            completeClosing(closing);
            fixture.finishProcessing();
            assertThat(fixture.trade.getTradeState()).isEqualTo(MuSigTradeState.CUSTOM_PAYOUT_CLOSED_TRADE);
            assertThat(fixture.rpc.closingCalls).hasValue(1);
            assertThat(fixture.trade.getPeer().getCustomPayoutData()).isPresent();
        }
    }

    // Only the trade peer can change the state of a trade with a trade message. The state machine moves a trade to
    // FAILED when a message handler throws, so the service drops a message of another sender before the protocol
    // handles it.
    @Test
    void settlementMessageOfAThirdPartyWithTheTradeIdDoesNotReachTheProtocol() throws Exception {
        try (MediationFixture fixture = new MediationFixture(true)) {
            MuSigTrade trade = fixture.trade;
            MuSigTradeState stateBefore = trade.getTradeState();
            NetworkId thirdParty = createNetworkId("third-party", 9995);

            fixture.service.onMessage(createPsbtMessage(trade, thirdParty));
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));

            assertThat(trade.getTradeState()).isEqualTo(stateBefore);
            assertThat(trade.getPeer().getCustomPayoutData()).isEmpty();
            assertThat(fixture.service.getMuSigMediationCustomPayoutService()
                    .getPendingMessagesInReplayOrder(trade.getId())).isEmpty();
        }
    }

    // A settlement message of another sender is dropped before the wait for a step in flight. The peer's message
    // after it then waits for the step on the monitor, and none waits in the lane behind the third party's message
    @Test
    void settlementMessageOfAThirdPartyDoesNotWaitForTheStepInFlight() throws Exception {
        try (MediationFixture fixture = new MediationFixture(false)) {
            fixture.enableConcurrentProcessing(3);
            showTheDepositConfirmedOnRegtest(fixture.trade);
            fixture.service.paymentReceiptConfirmed(fixture.trade, NO_LATE_ACKNOWLEDGEMENT);
            StreamObserver<SwapTxSignatureResponse> response = fixture.rpc.swapSigning.get(5, SECONDS);

            fixture.service.onMessage(createPsbtMessage(fixture.trade, createNetworkId("third-party", 9995)));
            fixture.service.onMessage(createRejectionMessage(fixture.trade));

            awaitCondition(() -> countStepWaiters(fixture) == 1
                    && fixture.service.countWaitingTradeTasks(fixture.trade.getId()) == 0);

            response.onNext(SwapTxSignatureResponse.newBuilder()
                    .setPeerOutputPrvKeyShare(ByteString.copyFrom(MuSigTestKeys.scalar(4))).build());
            response.onCompleted();
            fixture.finishProcessing();
            assertThat(fixture.trade.getTradeState()).isEqualTo(MuSigTradeState.SELLER_CONFIRMED_PAYMENT_RECEIPT);
        }
    }

    @Test
    void errorReportOfAThirdPartyWithTheTradeIdDoesNotReachTheProtocol() throws Exception {
        try (MediationFixture fixture = new MediationFixture(true)) {
            MuSigTrade trade = fixture.trade;
            MuSigTradeState stateBefore = trade.getTradeState();
            MuSigReportErrorMessage message = new MuSigReportErrorMessage("third-party-error", trade.getId(),
                    MuSigProtocol.VERSION, createNetworkId("third-party", 9995), trade.getMyself().getNetworkId(),
                    "error", "", TradeProtocolFailure.UNKNOWN);

            fixture.service.onMessage(message);
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));

            assertThat(trade.getTradeState()).isEqualTo(stateBefore);
            assertThat(trade.getEventQueue()).isEmpty();
        }
    }

    // The service replays the processed messages and registers in one step, so that a message which the node processes
    // at the same time is neither lost nor delivered twice (docs/specifications/network/startup-replay.md)
    @Test
    void serviceRegistersInOneStepWithTheReplayOfTheProcessedMessages() throws Exception {
        try (MediationFixture fixture = new MediationFixture(true)) {
            verify(fixture.networkService).subscribeToConfidentialMessages(fixture.service);
            verify(fixture.networkService, never()).addConfidentialMessageListener(any());
        }
    }

    // A stored trade keeps its queued trade messages, and the trade service applies them at startup with the trade
    // restrictions of the stored alerts (rules 1, 3 and 4 of docs/specifications/trade/queued-trade-messages.md). The
    // queued message of these tests is the peer's custom payout PSBT, which waited in the queue for the confirmation
    // of the DepositTx; the trade was stored in DEPOSIT_TX_CONFIRMED before the protocol applied it. Three checks hold
    // the queue back, one after the other: resumeTrades, runKeptStep, and MuSigProtocol.continueTrade under the
    // monitor. The startup and lift tests below stop at the first check that applies, so only the test of a halt
    // which begins while the kept step waits for the protocol reaches the check under the monitor
    @Test
    void queuedTradeMessageOfAStoredTradeIsAppliedAtStartup() throws Exception {
        MuSigTrade storedTrade = withQueuedPeerPsbtWhichWaitedForTheConfirmation();
        try (MediationFixture ignored = new MediationFixture(storedTrade, true)) {
            // The PSBT changes no state; the stored PSBT of the peer shows that it was applied
            assertThat(storedTrade.getTradeState()).isEqualTo(MuSigTradeState.DEPOSIT_TX_CONFIRMED);
            assertThat(storedTrade.getPeer().getCustomPayoutData()).isPresent();
            assertThat(storedTrade.getEventQueue()).isEmpty();
        }
    }

    @Test
    void queuedTradeMessageOfAStoredTradeIsNotAppliedAtStartupDuringAStoredHaltOfTrading() throws Exception {
        MuSigTrade storedTrade = withQueuedPeerPsbtWhichWaitedForTheConfirmation();
        try (MediationFixture fixture = new MediationFixture(storedTrade, false)) {
            fixture.service.getAlertService().getAuthorizedAlertDataSet().add(haltOfTrading());

            fixture.service.initialize().get(5, SECONDS);
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));

            assertThat(storedTrade.getTradeState()).isEqualTo(MuSigTradeState.DEPOSIT_TX_CONFIRMED);
            assertThat(storedTrade.getEventQueue()).hasSize(1);
            assertThat(storedTrade.getPeer().getCustomPayoutData()).isEmpty();
        }
    }

    @Test
    void queuedTradeMessageOfAStoredTradeIsNotAppliedAtStartupBelowAStoredMinimumVersion() throws Exception {
        MuSigTrade storedTrade = withQueuedPeerPsbtWhichWaitedForTheConfirmation();
        try (MediationFixture fixture = new MediationFixture(storedTrade, false)) {
            fixture.service.getAlertService().getAuthorizedAlertDataSet().add(minimumVersionForTrading());

            fixture.service.initialize().get(5, SECONDS);
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));

            assertThat(storedTrade.getTradeState()).isEqualTo(MuSigTradeState.DEPOSIT_TX_CONFIRMED);
            assertThat(storedTrade.getEventQueue()).hasSize(1);
            assertThat(storedTrade.getPeer().getCustomPayoutData()).isEmpty();
        }
    }

    // A halt at the start holds the resume back but not the chain watch, as the peer can publish the DepositTx of a
    // committed trade also during a halt. The lift of the halt resumes the trade and applies the queued message
    @Test
    void aStoredHaltOfTradingWatchesTheChainAndTheLiftResumesTheTrade() throws Exception {
        MuSigTrade storedTrade = withQueuedPeerPsbtWhichWaitedForTheConfirmation();
        try (MediationFixture fixture = new MediationFixture(storedTrade, false)) {
            AuthorizedAlertData halt = haltOfTrading();
            fixture.service.getAlertService().getAuthorizedAlertDataSet().add(halt);
            fixture.rpc.tradeStatus.set(TradeStatus.newBuilder().setStatus("live").setState("Deposit").build());

            fixture.initialize();

            assertThat(fixture.rpc.chainStatus.get(5, SECONDS)).isNotNull();
            assertThat(storedTrade.getEventQueue()).hasSize(1);
            assertThat(storedTrade.getPeer().getCustomPayoutData()).isEmpty();
            assertThat(fixture.rpc.tradeStatusCalls.get()).isZero();

            fixture.service.getAlertService().getAuthorizedAlertDataSet().remove(halt);

            awaitCondition(() -> storedTrade.getEventQueue().isEmpty());
            assertThat(storedTrade.getPeer().getCustomPayoutData()).isPresent();
            assertThat(fixture.rpc.tradeStatusCalls.get()).isEqualTo(1);
        }
    }

    // The end of one restriction does not resume the trade while another restriction remains (rule 4 of
    // docs/specifications/trade/queued-trade-messages.md)
    @Test
    void queuedTradeMessageOfAStoredTradeIsNotAppliedWhileAnotherRestrictionRemains() throws Exception {
        MuSigTrade storedTrade = withQueuedPeerPsbtWhichWaitedForTheConfirmation();
        try (MediationFixture fixture = new MediationFixture(storedTrade, false)) {
            AuthorizedAlertData haltOfTrading = haltOfTrading();
            fixture.service.getAlertService().getAuthorizedAlertDataSet().add(haltOfTrading);
            fixture.service.getAlertService().getAuthorizedAlertDataSet().add(minimumVersionForTrading());
            fixture.initialize();

            fixture.service.getAlertService().getAuthorizedAlertDataSet().remove(haltOfTrading);
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));

            assertThat(storedTrade.getTradeState()).isEqualTo(MuSigTradeState.DEPOSIT_TX_CONFIRMED);
            assertThat(storedTrade.getEventQueue()).hasSize(1);
            assertThat(storedTrade.getPeer().getCustomPayoutData()).isEmpty();
        }
    }

    // A halt can begin after the kept step checked the restrictions and before it applies the queued events, while it
    // waits for the monitor. The check under the monitor keeps them in the event queue then (rule 4 of
    // docs/specifications/trade/queued-trade-messages.md)
    @Test
    void queuedTradeMessageIsNotAppliedWhenAHaltBeginsWhileTheKeptStepWaitsForTheProtocol() throws Exception {
        MuSigTrade storedTrade = withQueuedPeerPsbtWhichWaitedForTheConfirmation();
        try (MediationFixture fixture = new MediationFixture(storedTrade, false)) {
            AuthorizedAlertData haltOfTrading = haltOfTrading();
            fixture.service.getAlertService().getAuthorizedAlertDataSet().add(haltOfTrading);
            fixture.initialize();
            MuSigProtocol protocol = fixture.service.getTradeProtocolById().get(storedTrade.getId());
            synchronized (protocol) {
                // A kept step: the resume runs it without asking the daemon for the trade status first
                storedTrade.setDaemonProblem(problemOfStep("PaymentInitiatedEvent", MuSigStepDecision.RETRY));
            }

            Thread keptStep = new Thread(() -> fixture.service.runKeptStep(protocol), "kept-step");
            synchronized (protocol) {
                fixture.service.getAlertService().getAuthorizedAlertDataSet().remove(haltOfTrading);
                keptStep.start();
                LockWaits.awaitWaitingForLockOf(keptStep, Thread.currentThread());
                fixture.service.getAlertService().getAuthorizedAlertDataSet().add(haltOfTrading);
            }
            keptStep.join(SECONDS.toMillis(10));
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));

            assertThat(keptStep.isAlive()).isFalse();
            assertThat(storedTrade.getTradeState()).isEqualTo(MuSigTradeState.DEPOSIT_TX_CONFIRMED);
            assertThat(storedTrade.getEventQueue()).hasSize(1);
            assertThat(storedTrade.getPeer().getCustomPayoutData()).isEmpty();
        }
    }

    // A restart after the second PSBT of the custom payout and before the broadcast leaves the trade in
    // CUSTOM_PAYOUT_SIGNED with both PSBTs of the same tx. The finalization is a step which the protocol fires itself
    // and which is not stored, so the resume fires it again (the restart path of
    // trade/src/main/java/bisq/trade/mu_sig/mediation/specification.md). The trade is committed and the step selects
    // no wallet coin, so a wallet which still syncs does not hold it back (step-failures.md rule 16)
    @ParameterizedTest(name = "wallet synced: {0}")
    @ValueSource(booleans = {true, false})
    void aStoredTradeInCustomPayoutSignedWithBothPsbtsIsFinalizedAtStartup(boolean walletSynced) throws Exception {
        MuSigTrade storedTrade = storedInCustomPayoutSigned(true);
        try (MediationFixture fixture = new MediationFixture(storedTrade, false, true, walletSynced)) {
            fixture.rpc.tradeStatus.set(liveDaemonStatus());

            fixture.service.initialize().get(5, SECONDS);
            completeClosing(fixture.rpc.closing.get(5, SECONDS));
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));

            assertThat(storedTrade.getTradeState()).isEqualTo(MuSigTradeState.CUSTOM_PAYOUT_CLOSED_TRADE);
            assertThat(fixture.rpc.closingCalls).hasValue(1);
            assertThat(fixture.rpc.tradeStatusCalls).hasValue(1);
        }
    }

    // With only its own PSBT the trader waits for the peer's; the resume compares the trade with the daemon's status
    // and broadcasts nothing
    @Test
    void aStoredTradeInCustomPayoutSignedWithOnlyItsOwnPsbtWaitsForThePeersPsbtAtStartup() throws Exception {
        MuSigTrade storedTrade = storedInCustomPayoutSigned(false);
        try (MediationFixture fixture = new MediationFixture(storedTrade, false)) {
            fixture.rpc.tradeStatus.set(liveDaemonStatus());

            fixture.initialize();

            assertThat(storedTrade.getTradeState()).isEqualTo(MuSigTradeState.CUSTOM_PAYOUT_SIGNED);
            assertThat(fixture.rpc.closingCalls).hasValue(0);
            assertThat(fixture.rpc.tradeStatusCalls).hasValue(1);
        }
    }

    // A stored halt of trading holds the broadcast of the custom payout back, as it holds every step which sends or
    // broadcasts without a user action; the lift of the halt resumes the trade, which finalizes it then
    @Test
    void aStoredHaltOfTradingHoldsTheFinalizationOfAStoredCustomPayoutUntilTheLift() throws Exception {
        MuSigTrade storedTrade = storedInCustomPayoutSigned(true);
        try (MediationFixture fixture = new MediationFixture(storedTrade, false)) {
            AuthorizedAlertData halt = haltOfTrading();
            fixture.service.getAlertService().getAuthorizedAlertDataSet().add(halt);
            fixture.rpc.tradeStatus.set(liveDaemonStatus());

            fixture.initialize();

            assertThat(storedTrade.getTradeState()).isEqualTo(MuSigTradeState.CUSTOM_PAYOUT_SIGNED);
            assertThat(fixture.rpc.closingCalls).hasValue(0);
            assertThat(fixture.rpc.tradeStatusCalls).hasValue(0);

            fixture.service.getAlertService().getAuthorizedAlertDataSet().remove(halt);
            completeClosing(fixture.rpc.closing.get(5, SECONDS));
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));

            assertThat(storedTrade.getTradeState()).isEqualTo(MuSigTradeState.CUSTOM_PAYOUT_CLOSED_TRADE);
            assertThat(fixture.rpc.closingCalls).hasValue(1);
            assertThat(fixture.rpc.tradeStatusCalls).hasValue(1);
        }
    }

    // trade-restrictions.md rule 1b: the finalization which waits for the monitor reads the restriction again before
    // its step starts. A halt which began meanwhile holds it back, and the end of the halt fires it again
    @Test
    void aDeferredFinalizationOfACustomPayoutIsHeldBackByAHaltWhichBeganMeanwhile() throws Exception {
        MuSigTrade storedTrade = storedInCustomPayoutSigned(true);
        try (MediationFixture fixture = new MediationFixture(storedTrade, false)) {
            AuthorizedAlertData halt = haltOfTrading();
            fixture.service.getAlertService().getAuthorizedAlertDataSet().add(halt);
            fixture.rpc.tradeStatus.set(liveDaemonStatus());
            fixture.initialize();
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));
            MuSigProtocol protocol = fixture.service.findProtocol(storedTrade.getId()).orElseThrow();
            synchronized (protocol) {
                fixture.service.getAlertService().getAuthorizedAlertDataSet().remove(halt);
                protocol.handle(new CustomPayoutFinalizationEvent());
                fixture.service.getAlertService().getAuthorizedAlertDataSet().add(halt);
                assertThat(fixture.service.isTradeRestricted()).isTrue();
            }
            Future<?> deferredRun = fixture.caller.submit(protocol::runDeferredSteps);
            awaitTradeTasksOrADaemonCall(fixture, deferredRun, () -> fixture.rpc.closingCalls.get() > 0);

            assertThat(fixture.rpc.closingCalls).as("no broadcast under the halt").hasValue(0);
            assertThat(storedTrade.getTradeState()).isEqualTo(MuSigTradeState.CUSTOM_PAYOUT_SIGNED);

            fixture.service.getAlertService().getAuthorizedAlertDataSet().remove(halt);
            completeClosing(fixture.rpc.closing.get(5, SECONDS));
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));

            assertThat(storedTrade.getTradeState()).isEqualTo(MuSigTradeState.CUSTOM_PAYOUT_CLOSED_TRADE);
            assertThat(fixture.rpc.closingCalls).hasValue(1);
        }
    }

    // The trade as the store reads it after the restart: the trader accepted the mediation result and stored its
    // own signed PSBT, and optionally the peer's PSBT of the same tx
    private static MuSigTrade storedInCustomPayoutSigned(boolean withPeersPsbt) throws Exception {
        MuSigTrade trade = createMediatedTrade(true, MuSigTradeState.CUSTOM_PAYOUT_SIGNED);
        trade.getMyself().setMyCustomPayoutPsbt(new CustomPayoutPsbt(MuSigTestPsbts.psbt(), CUSTOM_PAYOUT_TX_ID,
                119_900, 79_900));
        if (withPeersPsbt) {
            trade.getPeer().setPeersCustomPayoutPsbt(new PeerCustomPayoutPsbt(CUSTOM_PAYOUT_TX_ID,
                    MuSigTestPsbts.psbtOfOtherSigner()));
        }
        MuSigTrade storedTrade = MuSigTrade.fromProto(trade.toProto(false));
        assertThat(MuSigCustomPayoutEligibility.canFinalize(storedTrade)).isEqualTo(withPeersPsbt);
        return storedTrade;
    }

    // An open trade which musigd knows, with no closure and no error, so the resume goes on
    private static TradeStatus liveDaemonStatus() {
        return TradeStatus.newBuilder().setStatus("live").setState("Deposit").build();
    }

    // While the open wallet syncs, the resume runs no step of a setup; the end of the sync resumes it
    @Test
    void aSyncingWalletHoldsTheResumeOfASetupUntilTheEndOfTheSync() throws Exception {
        MuSigTrade storedTrade = withQueuedErrorReportOfPeer(
                createMediatedTrade(true, MuSigTradeState.MAKER_INITIALIZED_TRADE_AND_CREATED_NONCE_SHARES));
        try (MediationFixture fixture = new MediationFixture(storedTrade, false)) {
            fixture.rpc.tradeStatus.set(TradeStatus.newBuilder().setStatus("setup").build());
            fixture.service.onWalletSyncedChanged(false, true);

            fixture.initialize();
            fixture.service.resumeTrades("wallet opened");
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));

            assertThat(storedTrade.getEventQueue()).hasSize(1);
            assertThat(fixture.rpc.tradeStatusCalls.get()).isZero();

            fixture.service.onWalletSyncedChanged(true, true);

            awaitCondition(() -> storedTrade.getEventQueue().isEmpty());
            assertThat(storedTrade.getPeersErrorMessage()).isEqualTo("error");
            assertThat(fixture.rpc.tradeStatusCalls.get()).isEqualTo(1);
        }
    }

    // musigd forgets its open wallet at a restart, so the sync report of the old daemon process must not resume a
    // setup on the new one. The first report of the new daemon resumes the setup (wallet-state.md rule 9,
    // step-failures.md rule 16). The handler behaves like the wallet and resets the report; the trade service reset its
    // own flag before already, so this test pins the contract with a well-behaved handler. The hold without the reset
    // of the handler is in the tests with a no-op and a failing handler; that the handler runs before the resume is in
    // theGetInfoPollRunsTheHandlerOfANewReadyDaemonBeforeTheResume
    @Test
    void aNewDaemonInstanceHoldsTheResumeOfASetupUntilTheNewDaemonReportsTheSync() throws Exception {
        MuSigTrade storedTrade = createMediatedTrade(true, MuSigTradeState.MAKER_INITIALIZED_TRADE_AND_CREATED_NONCE_SHARES);
        try (MediationFixture fixture = new MediationFixture(storedTrade, false)) {
            fixture.rpc.tradeStatus.set(TradeStatus.newBuilder().setStatus("setup").build());
            fixture.initialize();
            fixture.rpc.tradeStatusCalls.set(0);
            AtomicInteger handlerCalls = new AtomicInteger();
            fixture.service.setNewDaemonInstanceHandler(() -> {
                handlerCalls.incrementAndGet();
                fixture.service.onWalletSyncedChanged(false, true);
            });

            fixture.service.onDaemonInfoChanged(Optional.of(withInstanceId(fixture, "bb")));
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));

            assertThat(handlerCalls.get()).isEqualTo(1);
            assertThat(fixture.rpc.tradeStatusCalls.get()).isZero();

            fixture.service.onWalletSyncedChanged(true, true);

            awaitCondition(() -> fixture.rpc.tradeStatusCalls.get() == 1);
        }
    }

    // The application sets the handler before the start, so the first ready daemon after an app start holds the setups
    // too: the report which the application passed before the start may come from another daemon process, for example
    // when the app and musigd restart together after a crash
    @Test
    void aStoredSetupWaitsAtTheFirstResumeWhenTheHandlerIsSet() throws Exception {
        MuSigTrade storedTrade = createMediatedTrade(true, MuSigTradeState.MAKER_INITIALIZED_TRADE_AND_CREATED_NONCE_SHARES);
        try (MediationFixture fixture = new MediationFixture(storedTrade, false)) {
            fixture.rpc.tradeStatus.set(TradeStatus.newBuilder().setStatus("setup").build());
            Observable<Boolean> walletSynced = new Observable<>(true);
            Pin walletSyncedPin = passWalletReport(walletSynced, fixture);
            AtomicInteger handlerCalls = new AtomicInteger();
            fixture.service.setNewDaemonInstanceHandler(handlerCalls::incrementAndGet);

            fixture.initialize();

            assertThat(handlerCalls.get()).isEqualTo(1);
            assertThat(fixture.rpc.tradeStatusCalls.get()).isZero();

            // The wallet resets its report, and the daemon reports the completed sync
            walletSynced.set(false);
            walletSynced.set(true);

            awaitCondition(() -> fixture.rpc.tradeStatusCalls.get() == 1);
            walletSyncedPin.unbind();
        }
    }

    // The committed trade is compared with the new daemon at once: its steps select no wallet coin
    @Test
    void aNewDaemonInstanceResumesACommittedTradeWithoutAWalletReport() throws Exception {
        MuSigTrade storedTrade = createMediatedTrade(true, MuSigTradeState.DEPOSIT_TX_CONFIRMED);
        try (MediationFixture fixture = new MediationFixture(storedTrade, false)) {
            fixture.rpc.tradeStatus.set(TradeStatus.newBuilder().setStatus("live").setState("Deposit").build());
            fixture.initialize();
            fixture.rpc.tradeStatusCalls.set(0);
            fixture.service.setNewDaemonInstanceHandler(() -> fixture.service.onWalletSyncedChanged(false, true));

            fixture.service.onDaemonInfoChanged(Optional.of(withInstanceId(fixture, "bb")));

            awaitCondition(() -> fixture.rpc.tradeStatusCalls.get() == 1);
        }
    }

    // After three silent polls the daemon is unknown and the trade service forgets the instance ID, so a daemon which
    // answers again counts as new. Its report is asked for again, whether or not it restarted
    @Test
    void aDaemonWhichAnswersAgainAfterBeingUnknownGetsAWalletReportAgain() throws Exception {
        MuSigTrade storedTrade = createMediatedTrade(true, MuSigTradeState.DEPOSIT_TX_CONFIRMED);
        try (MediationFixture fixture = new MediationFixture(storedTrade, false)) {
            fixture.rpc.tradeStatus.set(TradeStatus.newBuilder().setStatus("live").setState("Deposit").build());
            fixture.initialize();
            AtomicInteger handlerCalls = new AtomicInteger();
            fixture.service.setNewDaemonInstanceHandler(handlerCalls::incrementAndGet);
            MuSigDaemonInfo sameDaemon = fixture.service.getMuSigDaemonInfoProvider().findDaemonInfo().orElseThrow();

            fixture.service.onDaemonInfoChanged(Optional.of(sameDaemon));
            assertThat(handlerCalls.get()).isZero();
            fixture.service.onDaemonInfoChanged(Optional.empty());
            fixture.service.onDaemonInfoChanged(Optional.of(sameDaemon));

            assertThat(handlerCalls.get()).isEqualTo(1);
        }
    }

    // The hold of the setups does not depend on when the handler resets the wallet report: the trade service counts the
    // wallet as not synced itself before it runs the handler (step-failures.md rule 16)
    @Test
    void aNewDaemonInstanceHoldsASetupAlsoWhenTheWalletReportChangesAfterTheHandlerReturned() throws Exception {
        MuSigTrade storedTrade = createMediatedTrade(true, MuSigTradeState.MAKER_INITIALIZED_TRADE_AND_CREATED_NONCE_SHARES);
        try (MediationFixture fixture = new MediationFixture(storedTrade, false)) {
            fixture.rpc.tradeStatus.set(TradeStatus.newBuilder().setStatus("setup").build());
            fixture.initialize();
            fixture.rpc.tradeStatusCalls.set(0);
            Observable<Boolean> walletSynced = new Observable<>(true);
            Pin walletSyncedPin = passWalletReport(walletSynced, fixture);
            fixture.service.setNewDaemonInstanceHandler(() -> {
            });

            fixture.service.onDaemonInfoChanged(Optional.of(withInstanceId(fixture, "bb")));
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));
            assertThat(fixture.rpc.tradeStatusCalls.get()).isZero();

            // The wallet resets its report, and the new daemon reports the completed sync
            walletSynced.set(false);
            walletSynced.set(true);

            awaitCondition(() -> fixture.rpc.tradeStatusCalls.get() == 1);
            walletSyncedPin.unbind();
        }
    }

    // A handler which fails before the wallet reset its report leaves the report at synced. The service stays closed:
    // the same report again does not reach it, a change to synced does
    @Test
    void aFailingNewDaemonInstanceHandlerHoldsASetupUntilTheWalletReportChangesToSynced() throws Exception {
        MuSigTrade storedTrade = createMediatedTrade(true, MuSigTradeState.MAKER_INITIALIZED_TRADE_AND_CREATED_NONCE_SHARES);
        try (MediationFixture fixture = new MediationFixture(storedTrade, false)) {
            fixture.rpc.tradeStatus.set(TradeStatus.newBuilder().setStatus("setup").build());
            fixture.initialize();
            fixture.rpc.tradeStatusCalls.set(0);
            Observable<Boolean> walletSynced = new Observable<>(true);
            Pin walletSyncedPin = passWalletReport(walletSynced, fixture);
            fixture.service.setNewDaemonInstanceHandler(() -> {
                throw new IllegalStateException("test");
            });

            fixture.service.onDaemonInfoChanged(Optional.of(withInstanceId(fixture, "bb")));
            walletSynced.set(true);
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));
            assertThat(fixture.rpc.tradeStatusCalls.get()).isZero();

            // For example a failed poll and then a new answer
            walletSynced.set(false);
            walletSynced.set(true);

            awaitCondition(() -> fixture.rpc.tradeStatusCalls.get() == 1);
            walletSyncedPin.unbind();
        }
    }

    @Test
    void aFailingNewDaemonInstanceHandlerStillResumesACommittedTrade() throws Exception {
        MuSigTrade storedTrade = createMediatedTrade(true, MuSigTradeState.DEPOSIT_TX_CONFIRMED);
        try (MediationFixture fixture = new MediationFixture(storedTrade, false)) {
            fixture.rpc.tradeStatus.set(TradeStatus.newBuilder().setStatus("live").setState("Deposit").build());
            fixture.initialize();
            fixture.rpc.tradeStatusCalls.set(0);
            fixture.service.setNewDaemonInstanceHandler(() -> {
                throw new IllegalStateException("test");
            });

            fixture.service.onDaemonInfoChanged(Optional.of(withInstanceId(fixture, "bb")));

            awaitCondition(() -> fixture.rpc.tradeStatusCalls.get() == 1);
        }
    }

    // An application without a wallet service passes "synced" once and sets no handler; a restart of musigd must not
    // hold its setups for good
    @Test
    void withoutAHandlerANewDaemonInstanceKeepsTheWalletReportOfTheApplication() throws Exception {
        MuSigTrade storedTrade = createMediatedTrade(true, MuSigTradeState.MAKER_INITIALIZED_TRADE_AND_CREATED_NONCE_SHARES);
        try (MediationFixture fixture = new MediationFixture(storedTrade, false)) {
            fixture.rpc.tradeStatus.set(TradeStatus.newBuilder().setStatus("setup").build());
            fixture.initialize();
            fixture.rpc.tradeStatusCalls.set(0);

            fixture.service.onDaemonInfoChanged(Optional.of(withInstanceId(fixture, "bb")));

            awaitCondition(() -> fixture.rpc.tradeStatusCalls.get() == 1);
        }
    }

    @Test
    void theHandlerOfANewDaemonInstanceIsSetOnce() throws Exception {
        try (MediationFixture fixture = new MediationFixture(true)) {
            fixture.service.setNewDaemonInstanceHandler(() -> {
            });

            assertThatThrownBy(() -> fixture.service.setNewDaemonInstanceHandler(() -> {
            })).isInstanceOf(IllegalStateException.class);
        }
    }

    // The GetInfo poll reaches the handler through the listener which the start registers, and the handler runs before
    // the resume. The fixture cannot change the instance ID (the cookie pins it), so a daemon which becomes ready stands
    // for a new instance, as both count as a new ready daemon
    @Test
    void theGetInfoPollRunsTheHandlerOfANewReadyDaemonBeforeTheResume() throws Exception {
        boolean wasDevMode = DevMode.isDevMode();
        DevMode.setDevMode(false);
        try {
            MuSigTrade trade = createMediatedTrade(true, MuSigTradeState.DEPOSIT_TX_CONFIRMED);
            try (MediationFixture fixture = new MediationFixture(trade, false, false)) {
                fixture.rpc.tradeStatus.set(TradeStatus.newBuilder().setStatus("live").setState("Deposit").build());
                fixture.daemonTradesAllowed.set(false);
                List<Integer> statusCallsWhenTheHandlerRan = new CopyOnWriteArrayList<>();
                fixture.service.setNewDaemonInstanceHandler(() ->
                        statusCallsWhenTheHandlerRan.add(fixture.rpc.tradeStatusCalls.get()));
                fixture.reportDaemon();
                fixture.service.initialize().get(5, SECONDS);
                fixture.service.awaitTradeTasks(Duration.ofSeconds(5));
                assertThat(statusCallsWhenTheHandlerRan).isEmpty();

                fixture.daemonTradesAllowed.set(true);
                // A new start of the provider polls at once instead of after the poll interval
                fixture.service.getMuSigDaemonInfoProvider().stop();
                fixture.service.getMuSigDaemonInfoProvider().start();

                awaitCondition(() -> fixture.rpc.tradeStatusCalls.get() == 1);
                assertThat(statusCallsWhenTheHandlerRan).containsExactly(0);
            }
        } finally {
            DevMode.setDevMode(wasDevMode);
        }
    }

    // As the desktop application passes WalletService.getWalletSynced: the observable notifies a changed value only
    private static Pin passWalletReport(Observable<Boolean> walletSynced, MediationFixture fixture) {
        return walletSynced.addObserver(synced ->
                fixture.service.onWalletSyncedChanged(Boolean.TRUE.equals(synced), true));
    }

    private static MuSigDaemonInfo withInstanceId(MediationFixture fixture, String instanceId) {
        MuSigDaemonInfo reported = fixture.service.getMuSigDaemonInfoProvider().findDaemonInfo().orElseThrow();
        return new MuSigDaemonInfo(reported.getNetwork(), reported.getSupportedProtocolVersions(),
                reported.isReadyForTrades(), instanceId);
    }

    // The steps of a committed trade select no wallet coin, so its resume does not wait for the sync
    // (step-failures.md rule 16)
    @Test
    void aSyncingWalletDoesNotHoldTheResumeOfACommittedTrade() throws Exception {
        MuSigTrade storedTrade = withQueuedErrorReportOfPeer(createMediatedTrade(true, MuSigTradeState.DEPOSIT_TX_CONFIRMED));
        try (MediationFixture fixture = new MediationFixture(storedTrade, false)) {
            fixture.rpc.tradeStatus.set(TradeStatus.newBuilder().setStatus("live").setState("Deposit").build());
            fixture.service.onWalletSyncedChanged(false, true);

            fixture.initialize();

            assertThat(fixture.rpc.chainStatus.get(5, SECONDS)).isNotNull();
            awaitCondition(() -> storedTrade.getEventQueue().isEmpty());
            assertThat(storedTrade.getPeersErrorMessage()).isEqualTo("error");
            assertThat(fixture.rpc.tradeStatusCalls.get()).isEqualTo(1);
        }
    }

    // A probe applies the report of a synced wallet before the open, which then resumes
    @Test
    void theEndOfTheSyncOfAWalletWhichIsNotOpenDoesNotResumeTheSetup() throws Exception {
        MuSigTrade storedTrade = withQueuedErrorReportOfPeer(
                createMediatedTrade(true, MuSigTradeState.MAKER_INITIALIZED_TRADE_AND_CREATED_NONCE_SHARES));
        try (MediationFixture fixture = new MediationFixture(storedTrade, false)) {
            fixture.rpc.tradeStatus.set(TradeStatus.newBuilder().setStatus("live").setState("Deposit").build());
            fixture.service.onWalletSyncedChanged(false, true);
            fixture.initialize();

            fixture.service.onWalletSyncedChanged(true, false);
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));

            assertThat(storedTrade.getEventQueue()).hasSize(1);
            assertThat(fixture.rpc.tradeStatusCalls.get()).isZero();
        }
    }

    // The retry timer of a kept step does not pass through resumeTrades, so the kept step checks the sync itself
    @Test
    void aKeptStepWaitsWhileTheWalletSyncsAndRunsAtTheEndOfTheSync() throws Exception {
        try (MediationFixture fixture = new MediationFixture(true,
                MuSigTradeState.MAKER_INITIALIZED_TRADE_AND_CREATED_NONCE_SHARES)) {
            fixture.rpc.tradeStatus.set(TradeStatus.newBuilder().setStatus("aborted").build());
            MuSigDaemonProblem problem = problemOfStep("SetupTradeMessage_C", MuSigStepDecision.RECONCILE);
            fixture.service.onWalletSyncedChanged(false, true);

            fixture.runKeptStep(problem);

            assertThat(fixture.rpc.tradeStatusCalls.get()).isZero();
            assertThat(fixture.trade.getTradeState())
                    .isEqualTo(MuSigTradeState.MAKER_INITIALIZED_TRADE_AND_CREATED_NONCE_SHARES);
            assertThat(fixture.trade.findDaemonProblem()).contains(problem);

            fixture.service.onWalletSyncedChanged(true, true);

            awaitCondition(() -> fixture.trade.getTradeState() == MuSigTradeState.FAILED);
            assertThat(fixture.rpc.tradeStatusCalls.get()).isEqualTo(1);
        }
    }

    // ADR-0002 D2: a kept step of a setup which the sync holds does not fail again, so its retry ends the setup at
    // SETUP_TTL instead of letting it sign after the sync (step-failures.md rule 5)
    @Test
    void aKeptStepOfASetupPastTheSetupTtlEndsTheSetupWhileTheWalletSyncs() throws Exception {
        long takeOfferDate = System.currentTimeMillis();
        MuSigTrade storedTrade = createMediatedTrade(true, MuSigTradeState.MAKER_INITIALIZED_TRADE_AND_CREATED_NONCE_SHARES,
                Optional.empty(), takeOfferDate);
        try (MediationFixture fixture = new MediationFixture(storedTrade, true)) {
            fixture.service.onWalletSyncedChanged(false, true);
            fixture.clock.set(takeOfferDate + MuSigStepFailurePolicy.SETUP_TTL.toMillis() + 1000);

            fixture.runKeptStep(problemOfStep("SetupTradeMessage_C", MuSigStepDecision.RETRY));

            assertThat(fixture.trade.getTradeState()).isEqualTo(MuSigTradeState.FAILED);
            // A step kept for another reason than fee estimate or funds ends as an expired setup
            assertThat(fixture.trade.getTradeProtocolFailure()).isEqualTo(TradeProtocolFailure.SETUP_EXPIRED);
            fixture.verifyOneReportToThePeer(TradeProtocolFailure.SETUP_EXPIRED);
        }
    }

    // ADR-0003 D1: a take kept for a fresh fee estimate ends at SETUP_TTL as an expected failure, so the user is not
    // told about an unexpected error for a known gap
    @Test
    void aSetupKeptForAFreshFeeEstimateEndsAtTheSetupTtlAsNotAgreed() throws Exception {
        long takeOfferDate = System.currentTimeMillis();
        MuSigTrade storedTrade = createMediatedTrade(true, MuSigTradeState.MAKER_INITIALIZED_TRADE_AND_CREATED_NONCE_SHARES,
                Optional.empty(), takeOfferDate);
        try (MediationFixture fixture = new MediationFixture(storedTrade, true)) {
            fixture.clock.set(takeOfferDate + MuSigStepFailurePolicy.SETUP_TTL.toMillis() + 1000);
            fixture.runKeptStep(new MuSigDaemonProblem("SetupTradeMessage_C", MusigdReason.FEE_ESTIMATE_STALE,
                    MusigdOutcome.NOT_APPLIED_RETRYABLE, MuSigStepDecision.RETRY, 3, takeOfferDate,
                    fixture.clock.get(), Optional.empty()));

            assertThat(fixture.trade.getTradeState()).isEqualTo(MuSigTradeState.FAILED);
            assertThat(fixture.trade.getTradeProtocolFailure()).isEqualTo(TradeProtocolFailure.FEE_RATE_NOT_AGREED);
        }
    }

    // step-failures.md rule 5: a setup kept while the wallet cannot fund the deposit, its fee and the Redirect reserve
    // ends at SETUP_TTL as an expected failure, so the user gets no unexpected-error popup with a stack trace
    @Test
    void aSetupWhichTheWalletCouldNotFundEndsAtTheSetupTtlAsInsufficientFunds() throws Exception {
        long takeOfferDate = System.currentTimeMillis();
        MuSigTrade storedTrade = createMediatedTrade(true, MuSigTradeState.MAKER_INITIALIZED_TRADE_AND_CREATED_NONCE_SHARES,
                Optional.empty(), takeOfferDate);
        try (MediationFixture fixture = new MediationFixture(storedTrade, true)) {
            fixture.clock.set(takeOfferDate + MuSigStepFailurePolicy.SETUP_TTL.toMillis() + 1000);
            fixture.runKeptStep(new MuSigDaemonProblem("SetupTradeMessage_C", MusigdReason.INSUFFICIENT_FUNDS,
                    MusigdOutcome.NOT_APPLIED_RETRYABLE, MuSigStepDecision.RETRY, 3, takeOfferDate,
                    fixture.clock.get(), Optional.empty()));

            assertThat(fixture.trade.getTradeState()).isEqualTo(MuSigTradeState.FAILED);
            assertThat(fixture.trade.getTradeProtocolFailure()).isEqualTo(TradeProtocolFailure.INSUFFICIENT_FUNDS);
            assertThat(fixture.trade.getTradeProtocolFailure().isUnexpected()).isFalse();
        }
    }

    // step-failures.md rule 5: the retry of a step kept for wallet funds ends the setup one hour after the first
    // refusal, long before SETUP_TTL, and tells the peer, whose daemon holds coins for the setup. Another kept reason
    // of the same age waits for SETUP_TTL
    @Test
    void aSetupWhichTheWalletCouldNotFundForAnHourEndsAtItsRetryAndTellsThePeer() throws Exception {
        long now = System.currentTimeMillis();
        long firstRefusal = now - MuSigStepFailurePolicy.UNFUNDED_SETUP_GRACE.toMillis() - 1000;
        MuSigTrade storedTrade = createMediatedTrade(true, MuSigTradeState.MAKER_INITIALIZED_TRADE_AND_CREATED_NONCE_SHARES,
                Optional.empty(), now - Duration.ofHours(2).toMillis());
        try (MediationFixture fixture = new MediationFixture(storedTrade, true)) {
            fixture.runKeptStep(new MuSigDaemonProblem("SetupTradeMessage_C", MusigdReason.INSUFFICIENT_FUNDS,
                    MusigdOutcome.NOT_APPLIED_RETRYABLE, MuSigStepDecision.RETRY, 30, firstRefusal, now,
                    Optional.empty()));

            assertThat(fixture.trade.getTradeState()).isEqualTo(MuSigTradeState.FAILED);
            assertThat(fixture.trade.getTradeProtocolFailure()).isEqualTo(TradeProtocolFailure.INSUFFICIENT_FUNDS);
            ArgumentCaptor<MuSigReportErrorMessage> report = ArgumentCaptor.forClass(MuSigReportErrorMessage.class);
            verify(fixture.networkService).confidentialSend(report.capture(), any(), any());
            assertThat(report.getValue().getTradeProtocolFailure()).isEqualTo(TradeProtocolFailure.INSUFFICIENT_FUNDS);
        }
        MuSigTrade otherTrade = createMediatedTrade(true, MuSigTradeState.MAKER_INITIALIZED_TRADE_AND_CREATED_NONCE_SHARES,
                Optional.empty(), now - Duration.ofHours(2).toMillis());
        try (MediationFixture fixture = new MediationFixture(otherTrade, true)) {
            fixture.runKeptStep(new MuSigDaemonProblem("SetupTradeMessage_C", MusigdReason.FEE_ESTIMATE_STALE,
                    MusigdOutcome.NOT_APPLIED_RETRYABLE, MuSigStepDecision.RETRY, 30, firstRefusal, now,
                    Optional.empty()));

            assertThat(fixture.trade.getTradeState())
                    .isEqualTo(MuSigTradeState.MAKER_INITIALIZED_TRADE_AND_CREATED_NONCE_SHARES);
        }
    }

    // mu-sig-pending-setups.md rule 5: the sweep at the start ends a maker's setup which waits for message C past
    // SETUP_TTL without a kept step. Nothing was signed, so the failure is an expected one, and the taker is told once.
    // The resume which follows asks the daemon nothing for the failed trade
    @Test
    void theStartupSweepEndsAWaitingMakersSetupPastTheSetupTtlWithSetupExpiredAndOneReport() throws Exception {
        MuSigTrade storedTrade = createMediatedTrade(true, MuSigTradeState.MAKER_INITIALIZED_TRADE_AND_CREATED_NONCE_SHARES,
                Optional.empty(), expiredTakeOfferDate());
        try (MediationFixture fixture = new MediationFixture(storedTrade, false)) {
            fixture.initialize();

            assertThat(storedTrade.getTradeState()).isEqualTo(MuSigTradeState.FAILED);
            assertThat(storedTrade.getTradeProtocolFailure()).isEqualTo(TradeProtocolFailure.SETUP_EXPIRED);
            assertThat(storedTrade.getTradeProtocolFailure().isUnexpected()).isFalse();
            fixture.verifyOneReportToThePeer(TradeProtocolFailure.SETUP_EXPIRED);
            assertThat(fixture.rpc.tradeStatusCalls.get()).isZero();
        }
    }

    // mu-sig-pending-setups.md rule 5, the taker's side: a taker which waits for message B or D counts from its own take
    // offer date. The sweep ends the setup before the resume, so a message D which a lane receives before the resume
    // finds the trade final; the resume then asks the daemon nothing
    @Test
    void theStartupSweepEndsAWaitingTakersSetupPastTheSetupTtlWithSetupExpiredAndOneReport() throws Exception {
        MuSigTrade storedTrade = createMediatedTrade(false, true, MuSigTradeState.TAKER_INITIALIZED_TRADE,
                Optional.empty(), expiredTakeOfferDate());
        try (MediationFixture fixture = new MediationFixture(storedTrade, false)) {
            fixture.initialize();

            assertThat(storedTrade.getTradeState()).isEqualTo(MuSigTradeState.FAILED);
            assertThat(storedTrade.getTradeProtocolFailure()).isEqualTo(TradeProtocolFailure.SETUP_EXPIRED);
            fixture.verifyOneReportToThePeer(TradeProtocolFailure.SETUP_EXPIRED);
            assertThat(fixture.rpc.tradeStatusCalls.get()).isZero();
        }
    }

    // step-failures.md rule 22: the write-ahead marker is the commit point. A setup with the marker may have signed its
    // DepositTx, so the sweep leaves it to the deposit timeout of musigd
    @Test
    void theSweepLeavesAnOldSetupWithTheWriteAheadMarker() throws Exception {
        MuSigTrade storedTrade = createMediatedTrade(true, MuSigTradeState.MAKER_INITIALIZED_TRADE_AND_CREATED_NONCE_SHARES,
                Optional.empty(), expiredTakeOfferDate());
        storedTrade.markDepositSigningStarted(expiredTakeOfferDate() + 1000);
        try (MediationFixture fixture = new MediationFixture(storedTrade, true)) {
            assertThat(fixture.sweepExpiredSetups()).isEmpty();

            assertThat(storedTrade.getTradeState())
                    .isEqualTo(MuSigTradeState.MAKER_INITIALIZED_TRADE_AND_CREATED_NONCE_SHARES);
            verify(fixture.networkService, never()).confidentialSend(any(MuSigReportErrorMessage.class), any(), any());
        }
    }

    @Test
    void theSweepLeavesAnOldTradePastTheCommitPoint() throws Exception {
        MuSigTrade storedTrade = createMediatedTrade(true, MuSigTradeState.DEPOSIT_TX_CONFIRMED, Optional.empty(),
                expiredTakeOfferDate());
        try (MediationFixture fixture = new MediationFixture(storedTrade, true)) {
            assertThat(fixture.sweepExpiredSetups()).isEmpty();

            assertThat(storedTrade.getTradeState()).isEqualTo(MuSigTradeState.DEPOSIT_TX_CONFIRMED);
            verify(fixture.networkService, never()).confidentialSend(any(MuSigReportErrorMessage.class), any(), any());
        }
    }

    // The boundary of SETUP_TTL: a setup 1 ms before it gets no lane task, and the next sweep after it ends the setup
    @Test
    void aSetupOneMillisecondBeforeTheSetupTtlStaysAndTheNextSweepAfterItEndsIt() throws Exception {
        long takeOfferDate = System.currentTimeMillis();
        MuSigTrade storedTrade = createMediatedTrade(true, MuSigTradeState.MAKER_INITIALIZED_TRADE_AND_CREATED_NONCE_SHARES,
                Optional.empty(), takeOfferDate);
        try (MediationFixture fixture = new MediationFixture(storedTrade, false)) {
            fixture.clock.set(takeOfferDate + MuSigStepFailurePolicy.SETUP_TTL.toMillis() - 1);
            fixture.initialize();

            assertThat(fixture.sweepExpiredSetups()).isEmpty();
            assertThat(storedTrade.getTradeState())
                    .isEqualTo(MuSigTradeState.MAKER_INITIALIZED_TRADE_AND_CREATED_NONCE_SHARES);

            fixture.clock.incrementAndGet();

            assertThat(fixture.sweepExpiredSetups()).containsExactly(storedTrade.getId());
            assertThat(storedTrade.getTradeState()).isEqualTo(MuSigTradeState.FAILED);
            assertThat(storedTrade.getTradeProtocolFailure()).isEqualTo(TradeProtocolFailure.SETUP_EXPIRED);
        }
    }

    // mu-sig-pending-setups.md rule 5: the end signs nothing and selects no coin, so neither the sync of the wallet, nor
    // a daemon which is not ready, nor a halt of trading holds it back
    @Test
    void theSweepEndsAnExpiredSetupWhileTheWalletSyncsMusigdIsNotReadyAndTradingIsHalted() throws Exception {
        long takeOfferDate = System.currentTimeMillis();
        MuSigTrade storedTrade = createMediatedTrade(true, MuSigTradeState.MAKER_INITIALIZED_TRADE_AND_CREATED_NONCE_SHARES,
                Optional.empty(), takeOfferDate);
        try (MediationFixture fixture = new MediationFixture(storedTrade, false, false, false)) {
            fixture.service.getAlertService().getAuthorizedAlertDataSet().add(haltOfTrading());
            fixture.initialize();
            // musigd has not reported, so the start resumed nothing
            assertThat(fixture.rpc.tradeStatusCalls.get()).isZero();
            assertThat(fixture.service.isTradeRestricted()).isTrue();
            fixture.clock.set(takeOfferDate + MuSigStepFailurePolicy.SETUP_TTL.toMillis());

            assertThat(fixture.sweepExpiredSetups()).containsExactly(storedTrade.getId());

            assertThat(storedTrade.getTradeState()).isEqualTo(MuSigTradeState.FAILED);
            assertThat(storedTrade.getTradeProtocolFailure()).isEqualTo(TradeProtocolFailure.SETUP_EXPIRED);
            fixture.verifyOneReportToThePeer(TradeProtocolFailure.SETUP_EXPIRED);
        }
    }

    // The taker chooses the take offer date, up to 2 h after the maker's clock (Contract.verify). The maker's setup
    // counts from its own admission, or from the start of the service for a stored trade, so a later date does not
    // keep it open past SETUP_TTL. One second under the 2 h, as the contract accepts only a date before that limit
    @Test
    void aTakeOfferDateTwoHoursAheadEndsTheMakersSetupAtTheSetupTtlOfItsAdmission() throws Exception {
        long start = System.currentTimeMillis();
        MuSigTrade storedTrade = createMediatedTrade(true, MuSigTradeState.MAKER_INITIALIZED_TRADE_AND_CREATED_NONCE_SHARES,
                Optional.empty(), start + Duration.ofHours(2).toMillis() - 1000);
        try (MediationFixture fixture = new MediationFixture(storedTrade, false)) {
            fixture.clock.set(start);
            fixture.initialize();
            fixture.clock.set(start + MuSigStepFailurePolicy.SETUP_TTL.toMillis());

            assertThat(fixture.sweepExpiredSetups()).containsExactly(storedTrade.getId());

            assertThat(storedTrade.getTradeState()).isEqualTo(MuSigTradeState.FAILED);
        }
    }

    // mu-sig-pending-setups.md rule 5.2: while the service runs, its scheduler sweeps again, so a setup which expires
    // after the start ends without a call of the test
    @Test
    void aSetupWhichExpiresAfterTheStartIsEndedByThePeriodicSweep() throws Exception {
        long takeOfferDate = System.currentTimeMillis();
        MuSigTrade storedTrade = createMediatedTrade(true, MuSigTradeState.MAKER_INITIALIZED_TRADE_AND_CREATED_NONCE_SHARES,
                Optional.empty(), takeOfferDate);
        try (MediationFixture fixture = new MediationFixture(storedTrade, false)) {
            fixture.service.setSetupExpirySweepInterval(Duration.ofMillis(20));
            fixture.initialize();
            assertThat(storedTrade.getTradeState())
                    .isEqualTo(MuSigTradeState.MAKER_INITIALIZED_TRADE_AND_CREATED_NONCE_SHARES);

            fixture.clock.set(takeOfferDate + MuSigStepFailurePolicy.SETUP_TTL.toMillis());

            awaitCondition(() -> storedTrade.getTradeState() == MuSigTradeState.FAILED);
            assertThat(storedTrade.getTradeProtocolFailure()).isEqualTo(TradeProtocolFailure.SETUP_EXPIRED);
            fixture.verifyOneReportToThePeer(TradeProtocolFailure.SETUP_EXPIRED);
        }
    }

    // The shutdown stops the scheduler of the sweep; Scheduler.stop waits for a run in progress, so its count of runs
    // stays the same afterwards. Twenty intervals without a run show it, as a run would be due every interval
    @Test
    void theShutdownStopsThePeriodicSweep() throws Exception {
        Scheduler sweep;
        MuSigTradeService service;
        // The close is the shutdown under test. It runs once, also after an early failure, so that the 10 ms sweep
        // does not run on for the later tests; a failed close is then suppressed under the first failure
        try (MediationFixture fixture = new MediationFixture(
                createMediatedTrade(true, MuSigTradeState.DEPOSIT_TX_CONFIRMED), false)) {
            fixture.service.setSetupExpirySweepInterval(Duration.ofMillis(10));
            fixture.initialize();
            Scheduler running = fixture.service.findSetupExpirySweepScheduler().orElseThrow();
            awaitCondition(() -> running.getCounter() >= 2);
            sweep = running;
            service = fixture.service;
        }

        long runs = sweep.getCounter();
        // Scheduler tells no stopped state, so only the absence of runs over time shows the stop
        Thread.sleep(200);
        assertThat(sweep.getCounter()).isEqualTo(runs);
        assertThat(service.findSetupExpirySweepScheduler()).isEmpty();
    }

    // The pending messages of an ended setup can never reach its protocol, so the end drops them
    @Test
    void theEndOfAnExpiredSetupDropsItsPendingMessages() throws Exception {
        long takeOfferDate = System.currentTimeMillis();
        MuSigTrade storedTrade = createMediatedTrade(true, MuSigTradeState.MAKER_INITIALIZED_TRADE_AND_CREATED_NONCE_SHARES,
                Optional.empty(), takeOfferDate);
        try (MediationFixture fixture = new MediationFixture(storedTrade, true)) {
            fixture.service.getPendingTradeMessages().add(new MuSigReportErrorMessage("pending-report",
                    storedTrade.getId(), MuSigProtocol.VERSION, storedTrade.getPeer().getNetworkId(),
                    storedTrade.getMyself().getNetworkId(), "error", "", TradeProtocolFailure.UNKNOWN));
            fixture.clock.set(takeOfferDate + MuSigStepFailurePolicy.SETUP_TTL.toMillis());

            assertThat(fixture.sweepExpiredSetups()).containsExactly(storedTrade.getId());

            assertThat(storedTrade.getTradeState()).isEqualTo(MuSigTradeState.FAILED);
            assertThat(fixture.service.getPendingTradeMessages().removeMessagesOfTrade(storedTrade.getId())).isEmpty();
        }
    }

    // A full executor rejects the lane task. The sweep does not throw, as its scheduler would stop, and the trade stays
    // a candidate, so the next sweep ends it
    @Test
    void aRejectedLaneTaskOfTheSweepDoesNotThrowAndTheNextSweepEndsTheSetup() throws Exception {
        long takeOfferDate = System.currentTimeMillis();
        MuSigTrade storedTrade = createMediatedTrade(true, MuSigTradeState.MAKER_INITIALIZED_TRADE_AND_CREATED_NONCE_SHARES,
                Optional.empty(), takeOfferDate);
        try (MediationFixture fixture = new MediationFixture(storedTrade, true)) {
            fixture.clock.set(takeOfferDate + MuSigStepFailurePolicy.SETUP_TTL.toMillis());
            CountDownLatch release = new CountDownLatch(1);
            try {
                fillExecutor((ThreadPoolExecutor) fixture.service.getExecutor(), release);

                assertThat(fixture.service.sweepExpiredSetups()).isEmpty();
                assertThat(storedTrade.getTradeState())
                        .isEqualTo(MuSigTradeState.MAKER_INITIALIZED_TRADE_AND_CREATED_NONCE_SHARES);
            } finally {
                release.countDown();
            }
            awaitCondition(() -> ((ThreadPoolExecutor) fixture.service.getExecutor()).getQueue().isEmpty());

            assertThat(fixture.sweepExpiredSetups()).containsExactly(storedTrade.getId());
            assertThat(storedTrade.getTradeState()).isEqualTo(MuSigTradeState.FAILED);
        }
    }

    // mu-sig-pending-setups.md rule 7: a stored maker trade in INIT without a queued message and without a kept step
    // lost its take offer request at a restart, and nothing passes it to the protocol again. The start ends it with
    // one report, before the resume, which the ready daemon starts at once and which then asks the daemon nothing
    @Test
    void aStoredMakerTradeInInitWithoutAQueuedMessageOrAKeptStepEndsAtTheStartWithOneReport() throws Exception {
        MuSigTrade storedTrade = createMediatedTrade(true, MuSigTradeState.INIT, Optional.empty(),
                System.currentTimeMillis());
        try (MediationFixture fixture = new MediationFixture(storedTrade, false)) {
            fixture.initialize();

            assertThat(storedTrade.getTradeState()).isEqualTo(MuSigTradeState.FAILED);
            assertThat(storedTrade.getTradeProtocolFailure()).isEqualTo(TradeProtocolFailure.SETUP_EXPIRED);
            fixture.verifyOneReportToThePeer(TradeProtocolFailure.SETUP_EXPIRED);
            assertThat(fixture.rpc.tradeStatusCalls.get()).isZero();
        }
    }

    // A kept step of the request goes on at the resume as before: the trade is not ended
    @Test
    void aStoredMakerTradeInInitWithAKeptStepIsNotEndedAtTheStart() throws Exception {
        MuSigTrade storedTrade = createMediatedTrade(true, MuSigTradeState.INIT, Optional.empty(),
                System.currentTimeMillis());
        storedTrade.setDaemonProblem(problemOfStep("SetupTradeMessage_A", MuSigStepDecision.RETRY));
        try (MediationFixture fixture = new MediationFixture(storedTrade, false)) {
            fixture.initialize();

            assertThat(storedTrade.getTradeState()).isEqualTo(MuSigTradeState.INIT);
            verify(fixture.networkService, never()).confidentialSend(any(MuSigReportErrorMessage.class), any(), any());
        }
    }

    // A queued message of the trade is applied at the resume as before: here the peer's report ends the trade at the
    // peer, not with a report of its own
    @Test
    void aStoredMakerTradeInInitWithAQueuedMessageIsNotEndedAtTheStartAndResumesAsBefore() throws Exception {
        MuSigTrade storedTrade = withQueuedErrorReportOfPeer(createMediatedTrade(true, MuSigTradeState.INIT,
                Optional.empty(), System.currentTimeMillis()));
        try (MediationFixture fixture = new MediationFixture(storedTrade, false)) {
            fixture.initialize();

            awaitCondition(() -> storedTrade.getTradeState() == MuSigTradeState.FAILED_AT_PEER);
            verify(fixture.networkService, never()).confidentialSend(any(MuSigReportErrorMessage.class), any(), any());
        }
    }

    // queued-trade-messages.md, "Local events": the event queue does not store a kept take offer step, so the
    // resume fires it again from the stored problem of the step, through the gates of a kept step
    @Test
    void theResumeOfAStoredTakerTradeWithAKeptTakeOfferStepRunsTheStepAgain() throws Exception {
        MuSigTrade storedTrade = createMediatedTrade(false, true, MuSigTradeState.INIT, Optional.empty(),
                System.currentTimeMillis());
        storedTrade.setDaemonProblem(problemOfStep("MuSigTakeOfferEvent", MuSigStepDecision.RETRY));
        try (MediationFixture fixture = new MediationFixture(storedTrade, false)) {
            fixture.initialize();

            assertThat(fixture.rpc.initTradeCalls.get()).isEqualTo(1);
        }
    }

    // A take offer step kept for its reconciliation asks the daemon first, as the retry of a running node does: a
    // daemon which holds the setup lets the step run again, and one which does not know the trade ends the setup
    // without a take (step-failures.md rule 13). Before the commit point the policy decides no alert
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void theResumeOfAStoredTakerTradeWithATakeOfferStepKeptForItsReconciliationAsksTheDaemonFirst(
            boolean daemonHoldsTheSetup) throws Exception {
        MuSigTrade storedTrade = createMediatedTrade(false, true, MuSigTradeState.INIT, Optional.empty(),
                System.currentTimeMillis());
        storedTrade.setDaemonProblem(problemOfStep("MuSigTakeOfferEvent", MuSigStepDecision.RECONCILE));
        try (MediationFixture fixture = new MediationFixture(storedTrade, false)) {
            fixture.rpc.tradeStatus.set(daemonHoldsTheSetup
                    ? TradeStatus.newBuilder().setStatus("setup").build()
                    : MusigdTestFailures.failure(Status.Code.NOT_FOUND, Reason.REASON_TRADE_NOT_FOUND,
                    Outcome.OUTCOME_NOT_APPLIED_PERMANENT));
            fixture.initialize();

            assertThat(fixture.rpc.tradeStatusCalls.get()).isEqualTo(1);
            if (daemonHoldsTheSetup) {
                assertThat(fixture.rpc.initTradeCalls.get()).isEqualTo(1);
            } else {
                assertThat(storedTrade.getTradeState()).isEqualTo(MuSigTradeState.FAILED);
                assertThat(fixture.rpc.initTradeCalls.get()).isZero();
            }
        }
    }

    // The sweep runs before the resume: a kept take offer step whose setup expired while the node was off ends at the
    // start, and the resume does not take the offer again
    @Test
    void aStoredTakerTradeInInitWithAKeptTakePastTheSetupTtlEndsAtTheStartAndTakesNothing() throws Exception {
        MuSigTrade storedTrade = createMediatedTrade(false, true, MuSigTradeState.INIT, Optional.empty(),
                expiredTakeOfferDate());
        storedTrade.setDaemonProblem(problemOfStep("MuSigTakeOfferEvent", MuSigStepDecision.RETRY));
        try (MediationFixture fixture = new MediationFixture(storedTrade, false)) {
            fixture.initialize();

            assertThat(storedTrade.getTradeState()).isEqualTo(MuSigTradeState.FAILED);
            assertThat(storedTrade.getTradeProtocolFailure()).isEqualTo(TradeProtocolFailure.SETUP_EXPIRED);
            fixture.verifyOneReportToThePeer(TradeProtocolFailure.SETUP_EXPIRED);
            assertThat(fixture.rpc.initTradeCalls.get()).isZero();
        }
    }

    @Test
    void aHaltOfTradingHoldsBackTheKeptTakeOfferStepOfAStoredTakerTrade() throws Exception {
        MuSigTrade storedTrade = createMediatedTrade(false, true, MuSigTradeState.INIT, Optional.empty(),
                System.currentTimeMillis());
        storedTrade.setDaemonProblem(problemOfStep("MuSigTakeOfferEvent", MuSigStepDecision.RETRY));
        try (MediationFixture fixture = new MediationFixture(storedTrade, false)) {
            fixture.service.getAlertService().getAuthorizedAlertDataSet().add(haltOfTrading());

            fixture.initialize();

            assertThat(fixture.rpc.initTradeCalls.get()).isZero();
            assertThat(storedTrade.getTradeState()).isEqualTo(MuSigTradeState.INIT);
        }
    }

    // mu-sig-pending-setups.md rule 7, the taker's side: a stored taker trade in INIT without a kept step lost its take
    // offer step at a restart (the node stopped before the step ran or during its InitTrade call, which stores no
    // problem), and nothing fires it again. The start ends it with one report instead of leaving it for the sweep at
    // SETUP_TTL, and does not take the offer for the user
    @Test
    void aStoredTakerTradeInInitWithoutAKeptTakeEndsAtTheStartWithOneReportAndTakesNothing() throws Exception {
        MuSigTrade storedTrade = createMediatedTrade(false, true, MuSigTradeState.INIT, Optional.empty(),
                System.currentTimeMillis());
        try (MediationFixture fixture = new MediationFixture(storedTrade, false)) {
            fixture.initialize();

            assertThat(storedTrade.getTradeState()).isEqualTo(MuSigTradeState.FAILED);
            assertThat(storedTrade.getTradeProtocolFailure()).isEqualTo(TradeProtocolFailure.SETUP_EXPIRED);
            fixture.verifyOneReportToThePeer(TradeProtocolFailure.SETUP_EXPIRED);
            assertThat(fixture.rpc.initTradeCalls.get()).isZero();
            assertThat(fixture.rpc.tradeStatusCalls.get()).isZero();
        }
    }

    // trade-restrictions.md rule 3a: a minimum version for trading which came after the take, here before a restart,
    // stops the kept take offer step of a maker below it, as the take itself would have been refused. The maker's node
    // would drop the take offer request, so the step sends none and ends the setup, which releases its coins
    @Test
    void theResumeOfAKeptTakeOfferStepEndsTheSetupOfAMakerBelowANewMinimumVersion() throws Exception {
        MuSigTrade storedTrade = withOfferOfVersion(createMediatedTrade(false, true, MuSigTradeState.INIT,
                Optional.empty(), System.currentTimeMillis()), "1.0.0");
        storedTrade.setDaemonProblem(problemOfStep("MuSigTakeOfferEvent", MuSigStepDecision.RETRY));
        try (MediationFixture fixture = new MediationFixture(storedTrade, false)) {
            fixture.rpc.abortAnswers.add(released());
            String requiredVersion = ApplicationVersion.getVersion().toString();
            fixture.service.getAlertService().getAuthorizedAlertDataSet().add(minimumVersionForTrading(requiredVersion));

            fixture.initialize();
            fixture.service.awaitSetupReleaseCalls(Duration.ofSeconds(5));

            verifyTheSetupEndedForTheMakersVersion(fixture, storedTrade, requiredVersion);
        }
    }

    // The same for the run of the kept take offer step at the end of a halt, which a running node makes: the minimum
    // version came during the halt
    @Test
    void theRunOfAKeptTakeOfferStepAfterAHaltEndsTheSetupOfAMakerBelowANewMinimumVersion() throws Exception {
        MuSigTrade storedTrade = withOfferOfVersion(createMediatedTrade(false, true, MuSigTradeState.INIT,
                Optional.empty(), System.currentTimeMillis()), "1.0.0");
        storedTrade.setDaemonProblem(problemOfStep("MuSigTakeOfferEvent", MuSigStepDecision.RETRY));
        try (MediationFixture fixture = new MediationFixture(storedTrade, false)) {
            fixture.rpc.abortAnswers.add(released());
            AuthorizedAlertData halt = haltOfTrading();
            fixture.service.getAlertService().getAuthorizedAlertDataSet().add(halt);
            fixture.initialize();
            assertThat(storedTrade.getTradeState()).isEqualTo(MuSigTradeState.INIT);
            String requiredVersion = ApplicationVersion.getVersion().toString();
            fixture.service.getAlertService().getAuthorizedAlertDataSet().add(minimumVersionForTrading(requiredVersion));

            fixture.service.getAlertService().getAuthorizedAlertDataSet().remove(halt);
            awaitCondition(() -> storedTrade.getTradeState() == MuSigTradeState.FAILED);
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));
            fixture.service.awaitSetupReleaseCalls(Duration.ofSeconds(5));

            verifyTheSetupEndedForTheMakersVersion(fixture, storedTrade, requiredVersion);
        }
    }

    // The control: a maker whose offer was created by the required version passes, and the kept step runs again
    @Test
    void theResumeOfAKeptTakeOfferStepRunsTheStepForAMakerAtTheMinimumVersion() throws Exception {
        MuSigTrade storedTrade = createMediatedTrade(false, true, MuSigTradeState.INIT, Optional.empty(),
                System.currentTimeMillis());
        storedTrade.setDaemonProblem(problemOfStep("MuSigTakeOfferEvent", MuSigStepDecision.RETRY));
        try (MediationFixture fixture = new MediationFixture(storedTrade, false)) {
            fixture.service.getAlertService().getAuthorizedAlertDataSet()
                    .add(minimumVersionForTrading(ApplicationVersion.getVersion().toString()));

            fixture.initialize();

            assertThat(fixture.rpc.initTradeCalls.get()).isEqualTo(1);
            assertThat(storedTrade.getTradeProtocolFailure()).isNotEqualTo(TradeProtocolFailure.PROTOCOL_VERSION_MISMATCH);
        }
    }

    private static void verifyTheSetupEndedForTheMakersVersion(MediationFixture fixture,
                                                               MuSigTrade trade,
                                                               String requiredVersion) {
        assertThat(trade.getTradeState()).isEqualTo(MuSigTradeState.FAILED);
        assertThat(trade.getTradeProtocolFailure()).isEqualTo(TradeProtocolFailure.PROTOCOL_VERSION_MISMATCH);
        assertThat(trade.getErrorMessage())
                .isEqualTo(TradeRestrictedException.makerVersionBelowMinRequired(requiredVersion).getMessage());
        assertThat(fixture.rpc.initTradeCalls.get()).isZero();
        // The report of the end is the only message, as for any end of a setup; no take offer request left
        fixture.verifyOneReportToThePeer(TradeProtocolFailure.PROTOCOL_VERSION_MISMATCH);
        verify(fixture.networkService, never()).confidentialSend(isA(SetupTradeMessage_A.class), any(), any());
        assertThat(fixture.rpc.abortedTradeIds).containsExactly(trade.getId());
    }

    // The trade with an offer which this version of the app created; the check of the maker's version reads it
    private static MuSigTrade withOfferOfVersion(MuSigTrade trade, String appVersion) throws Exception {
        bisq.trade.protobuf.Trade proto = trade.toProto(false);
        bisq.contract.protobuf.Contract contract = proto.getContract();
        MuSigTrade copy = MuSigTrade.fromProto(proto.toBuilder()
                .setContract(contract.toBuilder().setOffer(contract.getOffer().toBuilder().setAppVersion(appVersion)))
                .build());
        copy.setProtocolVersion(trade.getProtocolVersion());
        return copy;
    }

    /* --------------------------------------------------------------------- */
    // The release of an ended setup (mu-sig-pending-setups.md rule 8)
    /* --------------------------------------------------------------------- */

    // Every end of a setup before the commit point asks musigd once to abort it and to unlock its coins: the sweep of
    // an expired setup
    @Test
    void theSweepOfAnExpiredSetupAsksMusigdOnceToReleaseIt() throws Exception {
        MuSigTrade storedTrade = createMediatedTrade(true, MuSigTradeState.MAKER_INITIALIZED_TRADE_AND_CREATED_NONCE_SHARES,
                Optional.empty(), expiredTakeOfferDate());
        try (MediationFixture fixture = new MediationFixture(storedTrade, false)) {
            fixture.rpc.abortAnswers.add(released());

            fixture.initialize();
            fixture.service.awaitSetupReleaseCalls(Duration.ofSeconds(5));

            assertThat(storedTrade.getTradeProtocolFailure()).isEqualTo(TradeProtocolFailure.SETUP_EXPIRED);
            assertThat(fixture.rpc.abortedTradeIds).containsExactly(storedTrade.getId());
            // No marker, so the release does not ask for the status first
            assertThat(fixture.rpc.tradeStatusCalls.get()).isZero();
        }
    }

    // Rule 7: a stored maker trade in INIT which lost its first step at a restart
    @Test
    void theEndOfAStoredSetupWhichLostItsFirstStepAsksMusigdOnceToReleaseIt() throws Exception {
        MuSigTrade storedTrade = createMediatedTrade(true, MuSigTradeState.INIT, Optional.empty(),
                System.currentTimeMillis());
        try (MediationFixture fixture = new MediationFixture(storedTrade, false)) {
            fixture.rpc.abortAnswers.add(released());

            fixture.initialize();
            fixture.service.awaitSetupReleaseCalls(Duration.ofSeconds(5));

            assertThat(storedTrade.getTradeState()).isEqualTo(MuSigTradeState.FAILED);
            assertThat(fixture.rpc.abortedTradeIds).containsExactly(storedTrade.getId());
        }
    }

    // The peer's error report
    @Test
    void theEndOfASetupByThePeersReportAsksMusigdOnceToReleaseIt() throws Exception {
        MuSigTrade storedTrade = withQueuedErrorReportOfPeer(createMediatedTrade(true, MuSigTradeState.INIT,
                Optional.empty(), System.currentTimeMillis()));
        try (MediationFixture fixture = new MediationFixture(storedTrade, false)) {
            fixture.rpc.abortAnswers.add(released());

            fixture.initialize();
            awaitCondition(() -> storedTrade.getTradeState() == MuSigTradeState.FAILED_AT_PEER);
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));
            fixture.service.awaitSetupReleaseCalls(Duration.ofSeconds(5));

            assertThat(fixture.rpc.abortedTradeIds).containsExactly(storedTrade.getId());
        }
    }

    // A FAIL of the step failure policy: the retry of a step which the wallet could not fund for an hour
    @Test
    void theEndOfASetupByTheStepFailurePolicyAsksMusigdOnceToReleaseIt() throws Exception {
        long now = System.currentTimeMillis();
        long firstRefusal = now - MuSigStepFailurePolicy.UNFUNDED_SETUP_GRACE.toMillis() - 1000;
        MuSigTrade storedTrade = createMediatedTrade(true, MuSigTradeState.MAKER_INITIALIZED_TRADE_AND_CREATED_NONCE_SHARES,
                Optional.empty(), now - Duration.ofHours(2).toMillis());
        try (MediationFixture fixture = new MediationFixture(storedTrade, true)) {
            fixture.rpc.abortAnswers.add(released());

            fixture.runKeptStep(new MuSigDaemonProblem("SetupTradeMessage_C", MusigdReason.INSUFFICIENT_FUNDS,
                    MusigdOutcome.NOT_APPLIED_RETRYABLE, MuSigStepDecision.RETRY, 30, firstRefusal, now,
                    Optional.empty()));
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));
            fixture.service.awaitSetupReleaseCalls(Duration.ofSeconds(5));

            assertThat(storedTrade.getTradeProtocolFailure()).isEqualTo(TradeProtocolFailure.INSUFFICIENT_FUNDS);
            assertThat(fixture.rpc.abortedTradeIds).containsExactly(storedTrade.getId());
        }
    }

    // The resume of a setup which musigd reports as aborted (step-failures.md rule 13)
    @Test
    void theEndOfAResumedSetupWhichMusigdAbortedAsksMusigdOnceToReleaseIt() throws Exception {
        MuSigTrade storedTrade = createMediatedTrade(true, MuSigTradeState.MAKER_INITIALIZED_TRADE_AND_CREATED_NONCE_SHARES);
        try (MediationFixture fixture = new MediationFixture(storedTrade, false)) {
            fixture.rpc.tradeStatus.set(TradeStatus.newBuilder().setStatus("aborted").build());
            fixture.rpc.abortAnswers.add(AbortTradeSetupResponse.newBuilder().setAlreadyAborted(true).build());

            fixture.initialize();
            fixture.service.awaitSetupReleaseCalls(Duration.ofSeconds(5));

            assertThat(storedTrade.getTradeState()).isEqualTo(MuSigTradeState.FAILED);
            assertThat(fixture.rpc.abortedTradeIds).containsExactly(storedTrade.getId());
        }
    }

    // A trade with the marker whose step musigd refused with SETUP_ABORTED, also after an abort whose write failed in
    // musigd: musigd's status (setup or aborted) shows that its SignDepositTx did not commit, so the release asks for
    // the abort, which completes an unfinished one
    @ParameterizedTest
    @ValueSource(strings = {"setup", "aborted"})
    void anEndedSetupWithTheMarkerIsReleasedWhenMusigdHoldsItAsASetup(String daemonStatus) throws Exception {
        MuSigTrade storedTrade = storedFailedTrade(TradeProtocolFailure.UNKNOWN, true);
        try (MediationFixture fixture = new MediationFixture(storedTrade, false)) {
            fixture.rpc.tradeStatus.set(TradeStatus.newBuilder().setStatus(daemonStatus).build());
            fixture.rpc.abortAnswers.add(released());

            fixture.initialize();
            fixture.service.awaitSetupReleaseCalls(Duration.ofSeconds(5));

            assertThat(fixture.rpc.tradeStatusCalls.get()).isEqualTo(1);
            assertThat(fixture.rpc.abortedTradeIds).containsExactly(storedTrade.getId());
        }
    }

    // A failed trade with the marker which musigd holds as committed, or does not know, gets no call; neither does a
    // daemon whose status of the trade is unknown to this client
    @ParameterizedTest
    @ValueSource(strings = {"live", "degraded", "unloadable", "a-new-status", "not-found"})
    void anEndedSetupWithTheMarkerWhichMusigdDoesNotHoldAsASetupGetsNoCall(String daemonStatus) throws Exception {
        MuSigTrade storedTrade = storedFailedTrade(TradeProtocolFailure.UNKNOWN, true);
        try (MediationFixture fixture = new MediationFixture(storedTrade, false)) {
            fixture.rpc.tradeStatus.set(daemonStatus.equals("not-found")
                    ? MusigdTestFailures.failure(Status.Code.NOT_FOUND, Reason.REASON_TRADE_NOT_FOUND,
                    Outcome.OUTCOME_NOT_APPLIED_PERMANENT)
                    : TradeStatus.newBuilder().setStatus(daemonStatus).build());
            fixture.rpc.abortAnswers.add(released());

            fixture.initialize();
            fixture.service.awaitSetupReleaseCalls(Duration.ofSeconds(5));

            assertThat(fixture.rpc.tradeStatusCalls.get()).isEqualTo(1);
            assertThat(fixture.rpc.abortedTradeIds).isEmpty();
            assertThat(storedTrade.getTradeState()).isEqualTo(MuSigTradeState.FAILED);
        }
    }

    // No call for a trade which did not end before the commit point: a setup with the marker, which the sweep leaves,
    // and a deposit which musigd reclaimed (DEPOSIT_TIMED_OUT, a committed trade). A trade past the commit point is not
    // an ended setup (MuSigSetupReleaseTest.onlyAFailedSetupIsAnEndedSetup)
    @Test
    void aSetupWithTheMarkerWhichTheSweepLeavesGetsNoCall() throws Exception {
        MuSigTrade markerTrade = createMediatedTrade(true, MuSigTradeState.MAKER_INITIALIZED_TRADE_AND_CREATED_NONCE_SHARES,
                Optional.empty(), expiredTakeOfferDate());
        markerTrade.markDepositSigningStarted(expiredTakeOfferDate() + 1000);
        try (MediationFixture fixture = new MediationFixture(markerTrade, true)) {
            fixture.rpc.abortAnswers.add(released());
            assertThat(fixture.sweepExpiredSetups()).isEmpty();
            fixture.service.awaitSetupReleaseCalls(Duration.ofSeconds(5));

            assertThat(fixture.rpc.abortedTradeIds).isEmpty();
        }
    }

    @Test
    void aDepositWhichMusigdReclaimedGetsNoCall() throws Exception {
        MuSigTrade trade = createMediatedTrade(true, MuSigTradeState.MAKER_RECEIVED_ACCOUNT_PAYLOAD_AND_DEPOSIT_TX);
        trade.setDepositTxId(EXPLORER_DEPOSIT_TX_ID);
        try (MediationFixture fixture = new MediationFixture(trade, true)) {
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));
            fixture.rpc.abortAnswers.add(released());
            fixture.rpc.tradeStatus.set(TradeStatus.newBuilder().setStatus("live").setState("Deposit")
                    .setDepositDeadline(800_144).setDepositTimeout("RECLAIMED").build());

            fixture.service.onDepositTxStatus(trade, new MuSigDepositTxTracker(false),
                    new MuSigDepositTxStatus(EXPLORER_DEPOSIT_TX_ID, 0, 800_150, List.of(), true));
            awaitCondition(() -> trade.getTradeState() == MuSigTradeState.FAILED);
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));
            fixture.service.awaitSetupReleaseCalls(Duration.ofSeconds(5));

            assertThat(trade.getTradeProtocolFailure()).isEqualTo(TradeProtocolFailure.DEPOSIT_TIMED_OUT);
            assertThat(fixture.rpc.abortedTradeIds).isEmpty();
        }
    }

    // The restart: the stored failed trade is the record of the release, so a start asks again for a setup whose
    // release did not end in the run before (here a daemon which was busy until the shutdown)
    @Test
    void aStartAsksAgainForTheReleaseOfAStoredEndedSetup() throws Exception {
        MuSigTrade storedTrade = storedFailedTrade(TradeProtocolFailure.SETUP_EXPIRED, false);
        try (MediationFixture fixture = new MediationFixture(storedTrade, false)) {
            fixture.rpc.abortAnswers.add(MusigdTestFailures.retryable());

            fixture.initialize();
            fixture.service.awaitSetupReleaseCalls(Duration.ofSeconds(5));

            assertThat(fixture.rpc.abortedTradeIds).containsExactly(storedTrade.getId());
        }
        MuSigTrade restartedTrade = MuSigTrade.fromProto(storedTrade.toProto(false));
        try (MediationFixture fixture = new MediationFixture(restartedTrade, false)) {
            fixture.rpc.abortAnswers.add(released());

            fixture.initialize();
            fixture.service.awaitSetupReleaseCalls(Duration.ofSeconds(5));

            assertThat(fixture.rpc.abortedTradeIds).containsExactly(storedTrade.getId());
            assertThat(restartedTrade.getTradeState()).isEqualTo(MuSigTradeState.FAILED);
        }
    }

    // ADR-0004 D7: a repeat completes an abort whose write failed (STORE_FAILURE), and a daemon which is busy is asked
    // again; the retries run after 1 s and 2 s
    @Test
    void aStoreFailureAndABusyDaemonAreAskedAgainUntilTheRelease() throws Exception {
        MuSigTrade storedTrade = storedFailedTrade(TradeProtocolFailure.SETUP_EXPIRED, false);
        try (MediationFixture fixture = new MediationFixture(storedTrade, false)) {
            fixture.rpc.abortAnswers.add(MusigdTestFailures.maybeApplied());
            fixture.rpc.abortAnswers.add(MusigdTestFailures.retryable());
            fixture.rpc.abortAnswers.add(released());

            fixture.initialize();

            awaitCondition(() -> fixture.rpc.abortedTradeIds.size() == 3, Duration.ofSeconds(10));
            fixture.service.awaitSetupReleaseCalls(Duration.ofSeconds(5));
            assertThat(fixture.rpc.abortedTradeIds).containsOnly(storedTrade.getId());
            assertThat(fixture.service.isSetupReleaseRequested(storedTrade.getId())).isFalse();
        }
    }

    // TRADE_COMMITTED: musigd changed nothing, and neither does bisq2; the trade keeps its state and its failure, and
    // the release is not asked again
    @Test
    void aTradeCommittedAnswerKeepsTheFailureOfTheTrade() throws Exception {
        MuSigTrade storedTrade = storedFailedTrade(TradeProtocolFailure.SETUP_EXPIRED, false);
        try (MediationFixture fixture = new MediationFixture(storedTrade, false)) {
            fixture.rpc.abortAnswers.add(MusigdTestFailures.failure(Status.Code.FAILED_PRECONDITION,
                    Reason.REASON_TRADE_COMMITTED, Outcome.OUTCOME_NOT_APPLIED_PERMANENT));

            fixture.initialize();
            fixture.service.awaitSetupReleaseCalls(Duration.ofSeconds(5));
            fixture.service.resumeTrades("test");
            fixture.service.awaitSetupReleaseCalls(Duration.ofSeconds(5));

            assertThat(fixture.rpc.abortedTradeIds).containsExactly(storedTrade.getId());
            assertThat(storedTrade.getTradeState()).isEqualTo(MuSigTradeState.FAILED);
            assertThat(storedTrade.getTradeProtocolFailure()).isEqualTo(TradeProtocolFailure.SETUP_EXPIRED);
            assertThat(fixture.service.isSetupReleaseRequested(storedTrade.getId())).isFalse();
        }
    }

    // step-failures.md rule 15: no call while musigd is not ready for trades; the resume at its report makes it
    @Test
    void theReleaseWaitsForADaemonWhichIsReadyForTrades() throws Exception {
        MuSigTrade storedTrade = storedFailedTrade(TradeProtocolFailure.SETUP_EXPIRED, false);
        try (MediationFixture fixture = new MediationFixture(storedTrade, false, false)) {
            fixture.rpc.abortAnswers.add(released());

            fixture.initialize();
            fixture.service.awaitSetupReleaseCalls(Duration.ofSeconds(5));
            assertThat(fixture.rpc.abortedTradeIds).isEmpty();

            fixture.reportDaemon();

            awaitCondition(() -> fixture.rpc.abortedTradeIds.size() == 1);
            fixture.service.awaitSetupReleaseCalls(Duration.ofSeconds(5));
            assertThat(fixture.rpc.abortedTradeIds).containsExactly(storedTrade.getId());
        }
    }

    // A daemon before bisq-musig c6b980a answers UNIMPLEMENTED: one call, which changes nothing of the trade
    @Test
    void aDaemonWithoutTheCallIsAskedOnceAndTheTradeStaysAsItIs() throws Exception {
        MuSigTrade storedTrade = storedFailedTrade(TradeProtocolFailure.SETUP_EXPIRED, false);
        try (MediationFixture fixture = new MediationFixture(storedTrade, false)) {
            fixture.initialize();
            fixture.service.awaitSetupReleaseCalls(Duration.ofSeconds(5));
            fixture.service.resumeTrades("test");
            fixture.service.awaitSetupReleaseCalls(Duration.ofSeconds(5));

            assertThat(fixture.rpc.abortedTradeIds).containsExactly(storedTrade.getId());
            assertThat(storedTrade.getTradeState()).isEqualTo(MuSigTradeState.FAILED);
            assertThat(storedTrade.getTradeProtocolFailure()).isEqualTo(TradeProtocolFailure.SETUP_EXPIRED);
        }
    }

    // The removal of the failed trade does not stop a release which runs: the coins stay reserved in musigd until it
    // is released
    @Test
    void theRemovalOfTheTradeDuringARetryKeepsTheRelease() throws Exception {
        MuSigTrade storedTrade = storedFailedTrade(TradeProtocolFailure.SETUP_EXPIRED, false);
        try (MediationFixture fixture = new MediationFixture(storedTrade, false)) {
            fixture.rpc.abortAnswers.add(MusigdTestFailures.retryable());
            fixture.rpc.abortAnswers.add(released());

            fixture.initialize();
            fixture.service.awaitSetupReleaseCalls(Duration.ofSeconds(5));
            fixture.service.removeTrade(storedTrade);

            awaitCondition(() -> fixture.rpc.abortedTradeIds.size() == 2, Duration.ofSeconds(10));
            fixture.service.awaitSetupReleaseCalls(Duration.ofSeconds(5));
            assertThat(fixture.service.isSetupReleaseRequested(storedTrade.getId())).isFalse();
        }
    }

    // musigd-client.md rule 34: after its bound of calls a release waits for the next resume, and the periodic sweep
    // resumes it too, so a daemon which stays up and refuses for a while is asked again within one interval of the
    // sweep. The test runs the retry timers and the sweep itself (the periodic run of the sweep:
    // aSetupWhichExpiresAfterTheStartIsEndedByThePeriodicSweep)
    @Test
    void aReleaseWhoseRetriesRanOutIsAskedAgainAtTheNextSweep() throws Exception {
        MuSigTrade storedTrade = storedFailedTrade(TradeProtocolFailure.SETUP_EXPIRED, false);
        try (MediationFixture fixture = new MediationFixture(storedTrade, false)) {
            Queue<Runnable> retryTimers = new ConcurrentLinkedQueue<>();
            fixture.service.setSetupReleaseRetryScheduler(manualTimers(retryTimers));
            refuseUntilTheBound(fixture);

            fixture.initialize();
            runRetriesUntilTheBound(fixture, retryTimers);
            fixture.service.awaitSetupReleaseCalls(Duration.ofSeconds(5));
            assertThat(fixture.rpc.abortedTradeIds).hasSize(MuSigSetupRelease.MAX_ATTEMPTS);
            assertThat(retryTimers).isEmpty();
            assertThat(fixture.service.isSetupReleaseRequested(storedTrade.getId())).isTrue();

            fixture.service.sweepSetups();
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));
            fixture.service.awaitSetupReleaseCalls(Duration.ofSeconds(5));

            assertThat(fixture.rpc.abortedTradeIds).hasSize(MuSigSetupRelease.MAX_ATTEMPTS + 1)
                    .containsOnly(storedTrade.getId());
            assertThat(fixture.service.isSetupReleaseRequested(storedTrade.getId())).isFalse();
        }
    }

    // Retry timers which the test runs itself
    private static BiFunction<Duration, Runnable, Runnable> manualTimers(Queue<Runnable> timers) {
        return (delay, task) -> {
            timers.add(task);
            return () -> timers.remove(task);
        };
    }

    // Each call of the bound is refused as retryable, the call after it releases
    private static void refuseUntilTheBound(MediationFixture fixture) {
        for (int i = 0; i < MuSigSetupRelease.MAX_ATTEMPTS; i++) {
            fixture.rpc.abortAnswers.add(MusigdTestFailures.retryable());
        }
        fixture.rpc.abortAnswers.add(released());
    }

    private static void runRetriesUntilTheBound(MediationFixture fixture, Queue<Runnable> retryTimers)
            throws Exception {
        fixture.service.awaitTradeTasks(Duration.ofSeconds(5));
        for (int call = 1; call < MuSigSetupRelease.MAX_ATTEMPTS; call++) {
            awaitCondition(() -> !retryTimers.isEmpty());
            retryTimers.remove().run();
        }
        awaitCondition(() -> fixture.rpc.abortedTradeIds.size() == MuSigSetupRelease.MAX_ATTEMPTS);
    }

    // An end which comes while a step of the setup is in flight, here the taker's InitTrade, waits for the step: the
    // release asks only after the call which can create the setup returned, so a TRADE_NOT_FOUND is final
    @Test
    void anEndDuringAnInitTradeInFlightAsksForTheReleaseOnlyAfterTheCall() throws Exception {
        long takeOfferDate = System.currentTimeMillis();
        MuSigTrade storedTrade = createMediatedTrade(false, true, MuSigTradeState.INIT, Optional.empty(),
                takeOfferDate);
        storedTrade.setDaemonProblem(problemOfStep("MuSigTakeOfferEvent", MuSigStepDecision.RETRY));
        try (MediationFixture fixture = new MediationFixture(storedTrade, false)) {
            fixture.rpc.abortAnswers.add(MusigdTestFailures.failure(Status.Code.NOT_FOUND,
                    Reason.REASON_TRADE_NOT_FOUND, Outcome.OUTCOME_NOT_APPLIED_PERMANENT));
            CountDownLatch initTradeAnswer = new CountDownLatch(1);
            fixture.rpc.initTradeGate.set(initTradeAnswer);
            try {
                fixture.service.initialize().get(5, SECONDS);
                awaitCondition(fixture.rpc.initTradeInFlight::get);
                fixture.clock.set(takeOfferDate + MuSigStepFailurePolicy.SETUP_TTL.toMillis()
                        + Duration.ofHours(3).toMillis());
                fixture.service.sweepExpiredSetups();
                awaitProtocolWaiters(fixture, 1);
            } finally {
                initTradeAnswer.countDown();
            }

            awaitCondition(() -> storedTrade.getTradeState() == MuSigTradeState.FAILED);
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));
            fixture.service.awaitSetupReleaseCalls(Duration.ofSeconds(5));

            assertThat(fixture.rpc.initTradeCalls.get()).isEqualTo(1);
            assertThat(fixture.rpc.abortedTradeIds).containsExactly(storedTrade.getId());
            assertThat(fixture.rpc.initTradeInFlightAtAbort).containsExactly(false);
        }
    }

    // A peer's report does not wait for the step in flight: it ends the trade while the taker's InitTrade runs, as the
    // step released the lane. So here only the release's own wait keeps the call behind the InitTrade, which can still
    // create the setup in musigd and lock its coins after an abort which found nothing. The start's tasks of the trade
    // end before the daemon reports, so that no other task of the lane waits for the step
    @Test
    void anEndByThePeersReportDuringAnInitTradeInFlightAsksForTheReleaseOnlyAfterTheCall() throws Exception {
        MuSigTrade storedTrade = createMediatedTrade(false, true, MuSigTradeState.INIT, Optional.empty(),
                System.currentTimeMillis());
        storedTrade.setDaemonProblem(problemOfStep("MuSigTakeOfferEvent", MuSigStepDecision.RETRY));
        try (MediationFixture fixture = new MediationFixture(storedTrade, false, false)) {
            fixture.rpc.abortAnswers.add(released());
            CountDownLatch initTradeAnswer = new CountDownLatch(1);
            fixture.rpc.initTradeGate.set(initTradeAnswer);
            try {
                fixture.initialize();
                fixture.reportDaemon();
                awaitCondition(fixture.rpc.initTradeInFlight::get);
                fixture.service.onMessage(new MuSigReportErrorMessage("peer-error", storedTrade.getId(),
                        MuSigProtocol.VERSION, storedTrade.getPeer().getNetworkId(),
                        storedTrade.getMyself().getNetworkId(), "error", "", TradeProtocolFailure.UNKNOWN));

                awaitCondition(() -> storedTrade.getTradeState() == MuSigTradeState.FAILED_AT_PEER);
                // The release's task waits for the step on the monitor of the protocol
                awaitProtocolWaiters(fixture, 1);
                assertThat(fixture.rpc.abortedTradeIds).isEmpty();
            } finally {
                initTradeAnswer.countDown();
            }

            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));
            fixture.service.awaitSetupReleaseCalls(Duration.ofSeconds(5));

            assertThat(fixture.rpc.initTradeCalls.get()).isEqualTo(1);
            assertThat(fixture.rpc.abortedTradeIds).containsExactly(storedTrade.getId());
            assertThat(fixture.rpc.initTradeInFlightAtAbort).containsExactly(false);
        }
    }

    // step-failures.md rule 24 with the release: an end which races the deposit signing waits for the step of message
    // C. The step writes the marker through its guard and signs, so the end leaves the committed maker alone, and
    // musigd is never asked to abort its setup
    @Test
    void anEndRacingTheDepositSigningNeverAsksForTheRelease() throws Exception {
        long takeOfferDate = System.currentTimeMillis();
        MuSigTrade storedTrade = createMediatedTrade(false, false,
                MuSigTradeState.MAKER_INITIALIZED_TRADE_AND_CREATED_NONCE_SHARES, Optional.empty(), takeOfferDate,
                MuSigTestTrades.SNAPSHOT.getHeight(), MuSigTestTrades.SNAPSHOT.getHash());
        storedTrade.getMyself().setMyNonceSharesMessage(
                bisq.trade.mu_sig.messages.grpc.NonceSharesMessage.fromProto(testNonceShares()));
        storedTrade.setBurningmanSnapshot(MuSigTestTrades.SNAPSHOT);
        try (MediationFixture fixture = new MediationFixture(storedTrade, true)) {
            fixture.rpc.abortAnswers.add(released());
            CountDownLatch partialSignaturesAnswer = new CountDownLatch(1);
            fixture.rpc.partialSignaturesGate.set(partialSignaturesAnswer);
            MuSigProtocol protocol = fixture.service.getTradeProtocolById().get(storedTrade.getId());
            bisq.trade.mu_sig.messages.network.SetupTradeMessage_C messageC = setupTradeMessageC(storedTrade);
            ExecutorService stepThread = Executors.newSingleThreadExecutor();
            try {
                Future<?> step = stepThread.submit(() -> protocol.handle(messageC));
                awaitCondition(fixture.rpc.partialSignaturesInFlight::get);
                fixture.clock.set(takeOfferDate + MuSigStepFailurePolicy.SETUP_TTL.toMillis()
                        + Duration.ofHours(3).toMillis());

                assertThat(fixture.service.sweepExpiredSetups()).containsExactly(storedTrade.getId());
                awaitProtocolWaiters(fixture, 1);
                assertThat(storedTrade.isCommitted()).isFalse();

                partialSignaturesAnswer.countDown();
                step.get(10, SECONDS);
            } finally {
                partialSignaturesAnswer.countDown();
                stepThread.shutdownNow();
            }
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));
            fixture.service.awaitSetupReleaseCalls(Duration.ofSeconds(5));

            assertThat(fixture.rpc.signDepositTxCalls.get()).isEqualTo(1);
            assertThat(storedTrade.isCommitted()).isTrue();
            assertThat(storedTrade.getTradeState())
                    .isEqualTo(MuSigTradeState.MAKER_CREATED_PARTIAL_SIGNATURES_AND_SIGNED_DEPOSIT_TX);
            assertThat(fixture.rpc.abortedTradeIds).isEmpty();
        }
    }

    // A peer's report does not wait for the step of message C: it ends the maker's setup while GetPartialSignatures
    // runs. The step then writes no marker and does not sign, and the release's own wait keeps its call behind the step
    @Test
    void anEndByThePeersReportDuringTheDepositSigningStepAsksForTheReleaseOnlyIfNothingWasSigned() throws Exception {
        MuSigTrade storedTrade = makerWaitingForMessageC();
        try (MediationFixture fixture = new MediationFixture(storedTrade, true)) {
            fixture.rpc.abortAnswers.add(released());
            CountDownLatch partialSignaturesAnswer = new CountDownLatch(1);
            fixture.rpc.partialSignaturesGate.set(partialSignaturesAnswer);
            MuSigProtocol protocol = fixture.service.getTradeProtocolById().get(storedTrade.getId());
            bisq.trade.mu_sig.messages.network.SetupTradeMessage_C messageC = setupTradeMessageC(storedTrade);
            ExecutorService stepThread = Executors.newSingleThreadExecutor();
            try {
                Future<?> step = stepThread.submit(() -> protocol.handle(messageC));
                awaitCondition(fixture.rpc.partialSignaturesInFlight::get);
                fixture.service.onMessage(peersReport(storedTrade));

                awaitCondition(() -> storedTrade.getTradeState() == MuSigTradeState.FAILED_AT_PEER);
                // The release's task waits for the step on the monitor of the protocol, or asked at once without it
                awaitCondition(() -> countStepWaiters(fixture) > 0 || !fixture.rpc.abortedTradeIds.isEmpty());
                assertThat(fixture.rpc.abortedTradeIds).isEmpty();

                partialSignaturesAnswer.countDown();
                // The step is not current anymore, so its marker write refuses and its result is discarded
                step.get(10, SECONDS);
            } finally {
                partialSignaturesAnswer.countDown();
                stepThread.shutdownNow();
            }
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));
            fixture.service.awaitSetupReleaseCalls(Duration.ofSeconds(5));

            assertThat(fixture.rpc.signDepositTxCalls.get()).isZero();
            assertThat(storedTrade.isCommitted()).isFalse();
            assertThat(storedTrade.getTradeState()).isEqualTo(MuSigTradeState.FAILED_AT_PEER);
            assertThat(fixture.rpc.abortedTradeIds).containsExactly(storedTrade.getId());
            assertThat(fixture.rpc.partialSignaturesInFlightAtAbort).containsExactly(false);
            assertThat(fixture.rpc.tradeStatusCalls.get()).isZero();
        }
    }

    // A peer's report during the maker's SignDepositTx finds the marker, so it is kept as one past the commit point:
    // the trade signs and goes on, and musigd is not asked to abort it, although it would still answer as a setup
    @Test
    void aPeersReportDuringTheSignDepositTxKeepsTheTradeAndAsksForNoRelease() throws Exception {
        MuSigTrade storedTrade = makerWaitingForMessageC();
        try (MediationFixture fixture = new MediationFixture(storedTrade, true)) {
            fixture.rpc.abortAnswers.add(released());
            fixture.rpc.tradeStatus.set(TradeStatus.newBuilder().setStatus("setup").build());
            fixture.rpc.partialSignaturesGate.set(new CountDownLatch(0));
            CountDownLatch signDepositTxAnswer = new CountDownLatch(1);
            fixture.rpc.signDepositTxGate.set(signDepositTxAnswer);
            MuSigProtocol protocol = fixture.service.getTradeProtocolById().get(storedTrade.getId());
            bisq.trade.mu_sig.messages.network.SetupTradeMessage_C messageC = setupTradeMessageC(storedTrade);
            ExecutorService stepThread = Executors.newSingleThreadExecutor();
            try {
                Future<?> step = stepThread.submit(() -> protocol.handle(messageC));
                awaitCondition(fixture.rpc.signDepositTxInFlight::get);
                assertThat(storedTrade.isCommitted()).isTrue();
                fixture.service.onMessage(peersReport(storedTrade));

                awaitCondition(storedTrade::hasPeersErrorReport);
                // The report's handler holds the monitor until its transition completed
                synchronized (protocol) {
                    assertThat(storedTrade.getTradeState())
                            .isEqualTo(MuSigTradeState.MAKER_INITIALIZED_TRADE_AND_CREATED_NONCE_SHARES);
                }

                signDepositTxAnswer.countDown();
                step.get(10, SECONDS);
            } finally {
                signDepositTxAnswer.countDown();
                stepThread.shutdownNow();
            }
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));
            fixture.service.awaitSetupReleaseCalls(Duration.ofSeconds(5));

            assertThat(fixture.rpc.signDepositTxCalls.get()).isEqualTo(1);
            assertThat(storedTrade.getTradeState())
                    .isEqualTo(MuSigTradeState.MAKER_CREATED_PARTIAL_SIGNATURES_AND_SIGNED_DEPOSIT_TX);
            assertThat(fixture.rpc.abortedTradeIds).isEmpty();
        }
    }

    // A peer's report during the first marker write of message C, whose write fails: the report arrives through the
    // service while the write is held, so it is kept as one past the commit point. The failed write takes the marker
    // back, so the report ends the setup, nothing was signed, and the release asks musigd once without reading its
    // status first
    @Test
    void anEndByThePeersReportDuringAFailedFirstMarkerWriteAsksForTheReleaseWithoutTheStatus() throws Exception {
        MuSigTrade storedTrade = makerWaitingForMessageC();
        try (MediationFixture fixture = new MediationFixture(storedTrade, true)) {
            fixture.rpc.abortAnswers.add(released());
            fixture.rpc.partialSignaturesGate.set(new CountDownLatch(0));
            // Only the first write with the marker is held and then fails; the write runs outside of the monitor, so
            // the report's handler can run meanwhile
            CompletableFuture<Object> markerWrite = new CompletableFuture<>();
            AtomicBoolean markerWriteStarted = new AtomicBoolean();
            when(fixture.persistence.persistAsync(any())).thenAnswer(invocation ->
                    storedTrade.isCommitted() && markerWriteStarted.compareAndSet(false, true)
                            ? markerWrite
                            : CompletableFuture.completedFuture(null));
            MuSigProtocol protocol = fixture.service.getTradeProtocolById().get(storedTrade.getId());
            bisq.trade.mu_sig.messages.network.SetupTradeMessage_C messageC = setupTradeMessageC(storedTrade);
            ExecutorService stepThread = Executors.newSingleThreadExecutor();
            try {
                Future<?> step = stepThread.submit(() -> protocol.handle(messageC));
                awaitCondition(markerWriteStarted::get);
                fixture.service.onMessage(peersReport(storedTrade));

                awaitCondition(storedTrade::hasPeersErrorReport);
                // The report's handler holds the monitor until its transition completed
                synchronized (protocol) {
                    assertThat(storedTrade.getTradeState())
                            .isEqualTo(MuSigTradeState.MAKER_INITIALIZED_TRADE_AND_CREATED_NONCE_SHARES);
                    assertThat(storedTrade.isCommitted()).isTrue();
                }

                markerWrite.completeExceptionally(new IllegalStateException("disk full"));
                step.get(10, SECONDS);
            } finally {
                markerWrite.completeExceptionally(new IllegalStateException("test ended"));
                stepThread.shutdownNow();
            }
            awaitCondition(() -> storedTrade.getTradeState() == MuSigTradeState.FAILED);
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));
            fixture.service.awaitSetupReleaseCalls(Duration.ofSeconds(5));

            assertThat(fixture.rpc.signDepositTxCalls.get()).isZero();
            assertThat(storedTrade.isCommitted()).isFalse();
            assertThat(fixture.rpc.abortedTradeIds).containsExactly(storedTrade.getId());
            assertThat(fixture.rpc.tradeStatusCalls.get()).isZero();
        }
    }

    // INV-0009-31 and step-failures.md rule 24a: the completed write before SignDepositTx holds message C in the queue
    // and the own answer with its txids. A restart from that write runs the step again, also against a daemon which
    // restarted, and the same message D leaves again
    @ParameterizedTest(name = "buyer {0}")
    @ValueSource(booleans = {true, false})
    void theMarkerWriteOfMessageCHoldsWhatTheRestartNeedsToCompleteTheStep(boolean isBuyer) throws Exception {
        String ownWarningTxId = (isBuyer ? "02" : "03").repeat(32);
        MuSigTrade storedTrade = makerWaitingForMessageC(isBuyer);
        List<bisq.trade.protobuf.MuSigTradeStore> writesBeforeTheSigning = new CopyOnWriteArrayList<>();
        List<bisq.trade.protobuf.MuSigTradeStore> writesOfTheNewState = new CopyOnWriteArrayList<>();
        bisq.trade.mu_sig.messages.network.SetupTradeMessage_C messageC = setupTradeMessageC(storedTrade);
        bisq.trade.mu_sig.messages.network.SetupTradeMessage_D first;
        try (MediationFixture fixture = new MediationFixture(storedTrade, true)) {
            fixture.rpc.partialSignaturesGate.set(new CountDownLatch(0));
            fixture.rpc.contractualTxIds.set(contractualTxIds());
            when(fixture.persistence.persistAsync(any())).thenAnswer(invocation -> {
                MuSigTradeStore store = invocation.getArgument(0);
                if (storedTrade.isCommitted() && fixture.rpc.signDepositTxCalls.get() == 0) {
                    writesBeforeTheSigning.add(store.toProto(false));
                }
                if (storedTrade.getTradeState()
                        == MuSigTradeState.MAKER_CREATED_PARTIAL_SIGNATURES_AND_SIGNED_DEPOSIT_TX) {
                    writesOfTheNewState.add(store.toProto(false));
                }
                return CompletableFuture.completedFuture(null);
            });

            fixture.service.getTradeProtocolById().get(storedTrade.getId()).handle(messageC);

            assertThat(storedTrade.getTradeState())
                    .isEqualTo(MuSigTradeState.MAKER_CREATED_PARTIAL_SIGNATURES_AND_SIGNED_DEPOSIT_TX);
            assertThat(storedTrade.getEventQueue()).isEmpty();
            first = onlyMessageD(fixture);
            // The write of the new state can wait for the write interval
            awaitCondition(() -> !writesOfTheNewState.isEmpty() && !fixture.service.isWritePending());
        }

        // A restart after the state write has nothing to run again
        MuSigTrade completed = MuSigTradeStore.fromProto(writesOfTheNewState.get(writesOfTheNewState.size() - 1)).getTradeById()
                .get(storedTrade.getId());
        assertThat(completed.getTradeState())
                .isEqualTo(MuSigTradeState.MAKER_CREATED_PARTIAL_SIGNATURES_AND_SIGNED_DEPOSIT_TX);
        assertThat(completed.getEventQueue()).isEmpty();
        try (MediationFixture fixture = new MediationFixture(completed, false)) {
            fixture.rpc.partialSignaturesGate.set(new CountDownLatch(0));
            fixture.rpc.tradeStatus.set(liveDepositStatus());

            fixture.initialize();
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));

            assertThat(fixture.rpc.partialSignaturesCalls.get()).isZero();
            assertThat(fixture.rpc.signDepositTxCalls.get()).isZero();
            verify(fixture.networkService, never()).confidentialSend(any(), any(), any());
        }

        assertThat(writesBeforeTheSigning).isNotEmpty();
        MuSigTrade restored = MuSigTradeStore.fromProto(writesBeforeTheSigning.get(0)).getTradeById()
                .get(storedTrade.getId());
        assertThat(restored.isCommitted()).isTrue();
        assertThat(restored.getEventQueue()).containsExactly(messageC);
        assertThat(restored.findOwnWarningTxId()).contains(ownWarningTxId);
        assertHasTheShapeOfThePinnedWriteAhead(restored);
        try (MediationFixture fixture = new MediationFixture(restored, false)) {
            fixture.rpc.partialSignaturesGate.set(new CountDownLatch(0));
            fixture.rpc.restartedInDeposit.set(true);
            fixture.rpc.tradeStatus.set(liveDepositStatus());

            fixture.initialize();

            awaitCondition(() -> restored.getTradeState()
                    == MuSigTradeState.MAKER_CREATED_PARTIAL_SIGNATURES_AND_SIGNED_DEPOSIT_TX);
            assertThat(restored.getEventQueue()).isEmpty();
            assertThat(restored.findOwnWarningTxId()).contains(ownWarningTxId);
            assertThat(restored.getDepositTxId()).isEqualTo("01".repeat(32));
            bisq.trade.mu_sig.messages.network.SetupTradeMessage_D replayed = onlyMessageD(fixture);
            assertThat(replayed.getPartialSignatures()).isEqualTo(first.getPartialSignatures());
            assertThat(replayed.getDepositPsbt()).isEqualTo(first.getDepositPsbt());
        }
    }

    private static bisq.trade.mu_sig.messages.network.SetupTradeMessage_D onlyMessageD(MediationFixture fixture) {
        ArgumentCaptor<EnvelopePayloadMessage> message = ArgumentCaptor.forClass(EnvelopePayloadMessage.class);
        verify(fixture.networkService, times(1)).confidentialSend(message.capture(), any(), any());
        return (bisq.trade.mu_sig.messages.network.SetupTradeMessage_D) message.getValue();
    }

    // The pinned record is built by hand; its parts of the write-ahead are the ones which the marker write stores
    private static void assertHasTheShapeOfThePinnedWriteAhead(MuSigTrade written) throws Exception {
        MuSigTrade pinned = MuSigTrade.fromProto(MuSigPersistedForms.readWriteAheadFixture(written.isBuyer()
                ? MuSigPersistedForms.Role.MuSigBuyerAsMakerProtocol
                : MuSigPersistedForms.Role.MuSigSellerAsMakerProtocol));
        assertThat(written.getTradeState()).isEqualTo(pinned.getTradeState());
        assertThat(written.isCommitted()).isEqualTo(pinned.isCommitted());
        assertThat(written.getEventQueue()).extracting(Object::getClass)
                .containsExactlyElementsOf(pinned.getEventQueue().stream().<Class<?>>map(Object::getClass).toList());
        assertThat(ownAnswer(written).getAllFields().keySet()).isEqualTo(ownAnswer(pinned).getAllFields().keySet());
        assertThat(written.getPeer().getPeersPartialSignatures()).isEmpty();
        assertThat(pinned.getPeer().getPeersPartialSignatures()).isEmpty();
    }

    private static bisq.trade.protobuf.PartialSignaturesMessage ownAnswer(MuSigTrade trade) {
        return trade.getMyself().getMyPartialSignaturesMessage().orElseThrow().toProto(false);
    }

    // A write which another trade started between the write-ahead and the marker, or a failed marker write, and a crash:
    // message C and the own answer without the marker. The message waits as any queued one, so the restart runs it as a
    // first run, and the setup ends at SETUP_TTL
    @ParameterizedTest(name = "expired {0}")
    @ValueSource(booleans = {true, false})
    void aStoredWriteAheadWithoutTheMarkerIsAMessageWhichWaits(boolean isExpired) throws Exception {
        MuSigTrade storedTrade = withoutMarker(makerRestoredFromTheMarkerWrite(makerWaitingForMessageC()), isExpired);
        try (MediationFixture fixture = new MediationFixture(storedTrade, false)) {
            fixture.rpc.partialSignaturesGate.set(new CountDownLatch(0));
            fixture.rpc.contractualTxIds.set(contractualTxIds());
            assertThat(storedTrade.getCommitPosition()).isEqualTo(MuSigCommitPosition.BEFORE_COMMIT_POINT);
            assertThat(storedTrade.getEventQueue()).hasSize(1);

            fixture.initialize();

            assertThat(storedTrade.getEventQueue()).isEmpty();
            if (isExpired) {
                assertThat(storedTrade.getTradeState()).isEqualTo(MuSigTradeState.FAILED);
                assertThat(storedTrade.getTradeProtocolFailure()).isEqualTo(TradeProtocolFailure.SETUP_EXPIRED);
                assertThat(fixture.rpc.signDepositTxCalls.get()).isZero();
            } else {
                assertThat(storedTrade.getTradeState())
                        .isEqualTo(MuSigTradeState.MAKER_CREATED_PARTIAL_SIGNATURES_AND_SIGNED_DEPOSIT_TX);
                assertThat(storedTrade.isCommitted()).isTrue();
                assertThat(fixture.rpc.signDepositTxCalls.get()).isEqualTo(1);
            }
        }
    }

    // Without the marker the daemon has not signed, so another message C is not refused. The stored message C is left
    // out, as the restart would run it before the other one; a restriction cannot keep it, as it drops the other one
    @Test
    void aStoredWriteAheadWithoutTheMarkerDoesNotRefuseAnotherMessageC() throws Exception {
        MuSigTrade storedTrade = withoutQueuedMessages(
                withoutMarker(makerRestoredFromTheMarkerWrite(makerWaitingForMessageC()), false));
        try (MediationFixture fixture = new MediationFixture(storedTrade, false)) {
            fixture.rpc.partialSignaturesGate.set(new CountDownLatch(0));
            fixture.rpc.contractualTxIds.set(contractualTxIds());
            fixture.initialize();
            assertThat(storedTrade.getMyself().getMyPartialSignaturesMessage()).isPresent();
            assertThat(storedTrade.getEventQueue()).isEmpty();

            fixture.service.getTradeProtocolById().get(storedTrade.getId())
                    .handle(setupTradeMessageC(storedTrade, "other-message-c", MuSigProtocol.VERSION));

            assertThat(storedTrade.getTradeState())
                    .isEqualTo(MuSigTradeState.MAKER_CREATED_PARTIAL_SIGNATURES_AND_SIGNED_DEPOSIT_TX);
            assertThat(storedTrade.getEventQueue()).isEmpty();
        }
    }

    // Before the commit point a restriction keeps the stored message C of the write-ahead in the queue and drops another
    // one, as a new setup message is not held; the lift runs the stored one
    @Test
    void aStoredWriteAheadWithoutTheMarkerKeepsItsMessageCUnderAHaltAndDropsAnotherOne() throws Exception {
        MuSigTrade storedTrade = withoutMarker(makerRestoredFromTheMarkerWrite(makerWaitingForMessageC()), false);
        try (MediationFixture fixture = new MediationFixture(storedTrade, false)) {
            AuthorizedAlertData halt = haltOfTrading();
            fixture.service.getAlertService().getAuthorizedAlertDataSet().add(halt);
            fixture.rpc.partialSignaturesGate.set(new CountDownLatch(0));
            fixture.rpc.contractualTxIds.set(contractualTxIds());
            fixture.initialize();
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));
            assertThat(storedTrade.getEventQueue()).hasSize(1);

            fixture.service.getTradeProtocolById().get(storedTrade.getId())
                    .handle(setupTradeMessageC(storedTrade, "other-message-c", MuSigProtocol.VERSION));

            assertThat(storedTrade.getTradeState())
                    .isEqualTo(MuSigTradeState.MAKER_INITIALIZED_TRADE_AND_CREATED_NONCE_SHARES);
            assertThat(storedTrade.getEventQueue()).singleElement().satisfies(stored ->
                    assertThat(((SetupTradeMessage_C) stored).getId()).isNotEqualTo("other-message-c"));
            assertThat(fixture.rpc.signDepositTxCalls.get()).isZero();

            fixture.service.getAlertService().getAuthorizedAlertDataSet().remove(halt);

            awaitCondition(() -> storedTrade.getTradeState()
                    == MuSigTradeState.MAKER_CREATED_PARTIAL_SIGNATURES_AND_SIGNED_DEPOSIT_TX);
            assertThat(fixture.rpc.signDepositTxCalls.get()).isEqualTo(1);
        }
    }

    // A write which another trade started can hold the marker with an earlier message C, and a crash before the completed
    // write of the marker step leaves it. Nothing is signed. The earlier message C runs and completes the trade
    @Test
    void aStoredMarkerWithAnEarlierMessageCCompletesWithThatMessage() throws Exception {
        MuSigTrade storedTrade = makerWithTheMarkerAndAnEarlierMessageC();
        try (MediationFixture fixture = new MediationFixture(storedTrade, false)) {
            fixture.rpc.partialSignaturesGate.set(new CountDownLatch(0));
            fixture.rpc.tradeStatus.set(TradeStatus.newBuilder().setStatus("setup").setState("Init").build());

            fixture.initialize();

            awaitCondition(() -> storedTrade.getTradeState()
                    == MuSigTradeState.MAKER_CREATED_PARTIAL_SIGNATURES_AND_SIGNED_DEPOSIT_TX);
            assertThat(storedTrade.getEventQueue()).isEmpty();
            assertThat(fixture.rpc.signDepositTxCalls.get()).isEqualTo(1);
            onlyMessageD(fixture);
        }
    }

    // musigd has the nonce shares of the later message C, so it refuses the earlier one for good. Its OK to the abort of
    // the setup is the word that nothing is committed, which ends the trade
    @Test
    void aStoredMarkerWithAnEarlierMessageCWhichMusigdRefusesEndsTheSetupUnsigned() throws Exception {
        MuSigTrade storedTrade = makerWithTheMarkerAndAnEarlierMessageC();
        try (MediationFixture fixture = new MediationFixture(storedTrade, false)) {
            fixture.rpc.partialSignaturesGate.set(new CountDownLatch(0));
            fixture.rpc.partialSignaturesRefusal.set(MusigdTestFailures.failure(Status.Code.ALREADY_EXISTS,
                    Reason.REASON_CONFLICTING_REPLAY, Outcome.OUTCOME_NOT_APPLIED_PERMANENT));
            fixture.rpc.tradeStatus.set(TradeStatus.newBuilder().setStatus("setup").setState("Init").build());
            fixture.rpc.abortAnswers.add(released());
            List<MuSigTradeState> statesAtTheAborts = recordTheStatesAtTheAborts(fixture);
            fixture.initialize();
            awaitCondition(() -> storedTrade.findDaemonProblem().isPresent());
            assertThat(storedTrade.findDaemonProblem().orElseThrow().getDecision())
                    .isEqualTo(MuSigStepDecision.RECONCILE);

            runKeptStep(fixture);

            assertThatTheTradeFailsWithOneReport(fixture);
            assertThatOneAbortFollowedTheEnd(statesAtTheAborts);
            assertThat(storedTrade.getEventQueue()).isEmpty();
            assertThat(fixture.rpc.signDepositTxCalls.get()).isZero();
            verify(fixture.networkService, never()).confidentialSend(
                    any(bisq.trade.mu_sig.messages.network.SetupTradeMessage_D.class), any(), any());
        }
    }

    // While the earlier message C waits, the stored one decides: the message which the taker sent last is refused
    @Test
    void aStoredMarkerWithAnEarlierMessageCRefusesTheLaterOne() throws Exception {
        MuSigTrade storedTrade = makerWithTheMarkerAndAnEarlierMessageC();
        try (MediationFixture fixture = new MediationFixture(storedTrade, false)) {
            fixture.service.getAlertService().getAuthorizedAlertDataSet().add(haltOfTrading());
            fixture.rpc.partialSignaturesGate.set(new CountDownLatch(0));
            fixture.rpc.tradeStatus.set(TradeStatus.newBuilder().setStatus("setup").setState("Init").build());
            fixture.initialize();
            List<?> queue = List.copyOf(storedTrade.getEventQueue());
            assertThat(queue).hasSize(1);

            fixture.service.getTradeProtocolById().get(storedTrade.getId()).handle(setupTradeMessageC(storedTrade));

            assertThat(List.copyOf(storedTrade.getEventQueue())).isEqualTo(queue);
            assertThat(storedTrade.getTradeState())
                    .isEqualTo(MuSigTradeState.MAKER_INITIALIZED_TRADE_AND_CREATED_NONCE_SHARES);
            assertThat(fixture.rpc.partialSignaturesCalls.get()).isZero();
            verify(fixture.networkService, never()).confidentialSend(any(), any(), any());
        }
    }

    private static MuSigTrade makerWithTheMarkerAndAnEarlierMessageC() throws Exception {
        MuSigTrade trade = makerRestoredFromTheMarkerWrite(makerWaitingForMessageC());
        return MuSigTrade.fromProto(trade.toProto(false).toBuilder()
                .clearQueuedTradeMessages()
                .addQueuedTradeMessages(setupTradeMessageC(trade, "earlier-message-c", MuSigProtocol.VERSION)
                        .toValueProto(false))
                .build());
    }

    private static MuSigTrade withoutQueuedMessages(MuSigTrade trade) throws Exception {
        return MuSigTrade.fromProto(trade.toProto(false).toBuilder().clearQueuedTradeMessages().build());
    }

    private static MuSigTrade withoutMarker(MuSigTrade trade, boolean isExpired) throws Exception {
        bisq.trade.protobuf.Trade.Builder builder = trade.toProto(false).toBuilder();
        builder.getMuSigTradeBuilder().clearDepositSigningStartedDate();
        if (isExpired) {
            builder.getContractBuilder().setTakeOfferDate(expiredTakeOfferDate());
        }
        return MuSigTrade.fromProto(builder.build());
    }

    // One hold of the monitor: a step which is not current anymore after the write-ahead has the marker as well
    @Test
    void theWriteAheadAndTheMarkerAreOneGuardedAction() throws Exception {
        try (MediationFixture fixture = new MediationFixture(true,
                MuSigTradeState.MAKER_INITIALIZED_TRADE_AND_CREATED_NONCE_SHARES)) {
            ScriptedGuard guard = new ScriptedGuard(true, false);
            List<Boolean> writeAheadUnderMonitor = new CopyOnWriteArrayList<>();
            List<Boolean> committedAtTheWriteAhead = new CopyOnWriteArrayList<>();
            AtomicInteger writeAheadsAtTheWrite = new AtomicInteger();
            when(fixture.persistence.persistAsync(any())).thenAnswer(invocation -> {
                writeAheadsAtTheWrite.set(writeAheadUnderMonitor.size());
                return CompletableFuture.completedFuture(null);
            });

            assertThatThrownBy(() -> fixture.service.persistDepositSigningMarker(fixture.trade, guard, () -> {
                writeAheadUnderMonitor.add(Thread.holdsLock(guard.monitor));
                committedAtTheWriteAhead.add(fixture.trade.isCommitted());
            })).isInstanceOf(IllegalStateException.class).hasMessageContaining("not current");

            assertThat(writeAheadUnderMonitor).containsExactly(true);
            assertThat(committedAtTheWriteAhead).containsExactly(false);
            assertThat(writeAheadsAtTheWrite).hasValue(1);
            assertThat(fixture.trade.isCommitted()).isTrue();
        }
    }

    // A step which is not current anymore, and one which waits for the wallet sync, write nothing ahead
    @Test
    void aStepWhichWritesNoMarkerWritesNothingAhead() throws Exception {
        try (MediationFixture fixture = new MediationFixture(true,
                MuSigTradeState.MAKER_INITIALIZED_TRADE_AND_CREATED_NONCE_SHARES)) {
            AtomicInteger writeAheads = new AtomicInteger();

            assertThatThrownBy(() -> fixture.service.persistDepositSigningMarker(fixture.trade,
                    new ScriptedGuard(false), writeAheads::incrementAndGet)).isInstanceOf(IllegalStateException.class);
            fixture.service.onWalletSyncedChanged(false, true);
            assertThatThrownBy(() -> fixture.service.persistDepositSigningMarker(fixture.trade,
                    MuSigStepGuard.UNGUARDED, writeAheads::incrementAndGet))
                    .isInstanceOf(MuSigWalletNotSyncedException.class);

            assertThat(writeAheads).hasValue(0);
            assertThat(fixture.trade.isCommitted()).isFalse();
        }
    }

    // A failed first marker write takes the marker back and keeps message C queued, so the retry of the step writes both
    // again and signs
    @Test
    void aFailedFirstMarkerWriteOfMessageCKeepsItForTheRetry() throws Exception {
        MuSigTrade storedTrade = makerWaitingForMessageC();
        try (MediationFixture fixture = new MediationFixture(storedTrade, true)) {
            fixture.rpc.partialSignaturesGate.set(new CountDownLatch(0));
            fixture.rpc.contractualTxIds.set(contractualTxIds());
            AtomicBoolean failed = new AtomicBoolean();
            when(fixture.persistence.persistAsync(any())).thenAnswer(invocation ->
                    storedTrade.isCommitted() && failed.compareAndSet(false, true)
                            ? CompletableFuture.failedFuture(new IllegalStateException("disk full"))
                            : CompletableFuture.completedFuture(null));
            MuSigProtocol protocol = fixture.service.getTradeProtocolById().get(storedTrade.getId());

            protocol.handle(setupTradeMessageC(storedTrade));

            assertThat(storedTrade.isCommitted()).isFalse();
            assertThat(storedTrade.getEventQueue()).hasSize(1);
            assertThat(storedTrade.findOwnWarningTxId()).contains("03".repeat(32));
            assertThat(MuSigTrade.fromProto(storedTrade.toProto(false)).getCommitPosition())
                    .isEqualTo(MuSigCommitPosition.BEFORE_COMMIT_POINT);
            assertThat(fixture.rpc.signDepositTxCalls.get()).isZero();

            fixture.runKeptStep(storedTrade.findDaemonProblem().orElseThrow());

            assertThat(storedTrade.getTradeState())
                    .isEqualTo(MuSigTradeState.MAKER_CREATED_PARTIAL_SIGNATURES_AND_SIGNED_DEPOSIT_TX);
            assertThat(storedTrade.getEventQueue()).isEmpty();
            assertThat(fixture.rpc.signDepositTxCalls.get()).isEqualTo(1);
        }
    }

    // The restriction holds the replay back and keeps message C; its lift runs the step
    @Test
    void aHaltOfTradingAtTheRestartKeepsTheWrittenAheadMessageCAndTheLiftCompletesTheStep() throws Exception {
        MuSigTrade storedTrade = makerRestoredFromTheMarkerWrite(makerWaitingForMessageC());
        try (MediationFixture fixture = new MediationFixture(storedTrade, false)) {
            AuthorizedAlertData halt = haltOfTrading();
            fixture.service.getAlertService().getAuthorizedAlertDataSet().add(halt);
            fixture.rpc.partialSignaturesGate.set(new CountDownLatch(0));
            fixture.rpc.tradeStatus.set(TradeStatus.newBuilder().setStatus("live").setState("Deposit").build());

            fixture.initialize();

            assertThat(storedTrade.getEventQueue()).hasSize(1);
            assertThat(fixture.rpc.partialSignaturesCalls.get()).isZero();

            fixture.service.getAlertService().getAuthorizedAlertDataSet().remove(halt);

            awaitCondition(() -> storedTrade.getTradeState()
                    == MuSigTradeState.MAKER_CREATED_PARTIAL_SIGNATURES_AND_SIGNED_DEPOSIT_TX);
            assertThat(storedTrade.getEventQueue()).isEmpty();
        }
    }

    // The step of message C needs a synced wallet before its first daemon call (step-failures.md rule 16). A restart
    // with a wallet which syncs keeps message C without a daemon call, and the completed sync runs the step
    @Test
    void aWalletWhichSyncsAtTheRestartKeepsTheWrittenAheadMessageCAndTheSyncCompletesTheStep() throws Exception {
        MuSigTrade storedTrade = makerRestoredFromTheMarkerWrite(makerWaitingForMessageC());
        try (MediationFixture fixture = new MediationFixture(storedTrade, false, true, false)) {
            fixture.rpc.partialSignaturesGate.set(new CountDownLatch(0));
            fixture.rpc.tradeStatus.set(TradeStatus.newBuilder().setStatus("live").setState("Deposit").build());

            fixture.initialize();

            assertThat(storedTrade.getEventQueue()).hasSize(1);
            assertThat(storedTrade.isCommitted()).isTrue();
            assertThat(storedTrade.findDaemonProblem().orElseThrow().getDecision()).isEqualTo(MuSigStepDecision.RETRY);
            assertThat(fixture.rpc.partialSignaturesCalls.get()).isZero();

            fixture.service.onWalletSyncedChanged(true, true);

            awaitCondition(() -> storedTrade.getTradeState()
                    == MuSigTradeState.MAKER_CREATED_PARTIAL_SIGNATURES_AND_SIGNED_DEPOSIT_TX);
            assertThat(storedTrade.getEventQueue()).isEmpty();
        }
    }

    // musigd reclaims the deposit inputs of the maker, or did: the replay would sign for a DepositTx which the maker
    // gives up. The step waits a block interval, with message C, and runs once the report ended. The daemon is asked
    // before each run, so the retry does not read an old report
    @ParameterizedTest
    @ValueSource(strings = {"RECLAIMING", "RECLAIMED"})
    void aReclaimOfTheDepositHoldsTheReplayOfTheWrittenAheadMessageC(String depositTimeout) throws Exception {
        MuSigTrade storedTrade = makerRestoredFromTheMarkerWrite(makerWaitingForMessageC());
        try (MediationFixture fixture = new MediationFixture(storedTrade, false)) {
            fixture.rpc.partialSignaturesGate.set(new CountDownLatch(0));
            fixture.rpc.tradeStatus.set(reclaimStatus(depositTimeout));

            fixture.initialize();

            assertReplayIsHeldByTheReclaim(fixture);

            runKeptStep(fixture);

            assertReplayIsHeldByTheReclaim(fixture);

            fixture.rpc.tradeStatus.set(liveDepositStatus());
            runKeptStep(fixture);

            assertThat(storedTrade.getTradeState())
                    .isEqualTo(MuSigTradeState.MAKER_CREATED_PARTIAL_SIGNATURES_AND_SIGNED_DEPOSIT_TX);
            assertThat(storedTrade.getEventQueue()).isEmpty();
            assertThat(storedTrade.findDaemonProblem()).isEmpty();
        }
    }

    // The taker can send its message C again, the same bytes, at any time
    @Test
    void aCopyOfTheQueuedMessageCDuringTheReclaimIsHeldToo() throws Exception {
        MuSigTrade storedTrade = makerRestoredFromTheMarkerWrite(makerWaitingForMessageC());
        try (MediationFixture fixture = new MediationFixture(storedTrade, false)) {
            fixture.rpc.partialSignaturesGate.set(new CountDownLatch(0));
            fixture.rpc.tradeStatus.set(reclaimStatus("RECLAIMING"));
            fixture.initialize();
            MuSigProtocol protocol = fixture.service.getTradeProtocolById().get(storedTrade.getId());

            protocol.handle(setupTradeMessageC(storedTrade));

            assertReplayIsHeldByTheReclaim(fixture);

            fixture.rpc.tradeStatus.set(liveDepositStatus());
            protocol.handle(setupTradeMessageC(storedTrade));

            assertThat(storedTrade.getTradeState())
                    .isEqualTo(MuSigTradeState.MAKER_CREATED_PARTIAL_SIGNATURES_AND_SIGNED_DEPOSIT_TX);
        }
    }

    // The resume asks for no status if the trade has a daemon problem, for example as an earlier start ended while the
    // wallet synced. The reconciliation of a step in doubt asks, and goes on with a trade in Deposit
    @ParameterizedTest
    @EnumSource(value = MuSigStepDecision.class, names = {"RETRY", "RECONCILE", "ALERT"})
    void aReclaimOfTheDepositHoldsTheReplayOfATradeWithADaemonProblem(MuSigStepDecision decision) throws Exception {
        MuSigTrade storedTrade = makerRestoredFromTheMarkerWrite(makerWaitingForMessageC());
        long now = System.currentTimeMillis();
        storedTrade.setDaemonProblem(new MuSigDaemonProblem("SetupTradeMessage_C", MusigdReason.UNSPECIFIED,
                MusigdOutcome.MAYBE_APPLIED, decision, 1, now, now, now, Optional.empty(), Optional.empty()));
        try (MediationFixture fixture = new MediationFixture(storedTrade, false)) {
            fixture.rpc.partialSignaturesGate.set(new CountDownLatch(0));
            fixture.rpc.tradeStatus.set(reclaimStatus("RECLAIMING"));

            fixture.initialize();

            assertReplayIsHeldByTheReclaim(fixture);
        }
    }

    // Without an answer the reclaim is not known, so nothing is sent; the retry asks again
    @Test
    void aFailedTradeStatusHoldsTheReplayOfTheWrittenAheadMessageC() throws Exception {
        MuSigTrade storedTrade = makerRestoredFromTheMarkerWrite(makerWaitingForMessageC());
        try (MediationFixture fixture = new MediationFixture(storedTrade, false)) {
            fixture.rpc.partialSignaturesGate.set(new CountDownLatch(0));
            fixture.rpc.tradeStatus.set(null);

            fixture.initialize();

            assertThat(storedTrade.getEventQueue()).hasSize(1);
            assertThat(storedTrade.findDaemonProblem().orElseThrow().getDecision()).isEqualTo(MuSigStepDecision.RETRY);
            assertThat(fixture.rpc.partialSignaturesCalls.get()).isZero();

            fixture.rpc.tradeStatus.set(liveDepositStatus());
            runKeptStep(fixture);

            assertThat(storedTrade.getTradeState())
                    .isEqualTo(MuSigTradeState.MAKER_CREATED_PARTIAL_SIGNATURES_AND_SIGNED_DEPOSIT_TX);
        }
    }

    // deposit-confirmation.md rule 13: the reclaim is final, so the DepositTx can never confirm. The snapshot ends the
    // trade, which has no deposit txid but the one of the snapshot, with the held message C and its retry
    @Test
    void aHeldReplayEndsWithTheReclaim() throws Exception {
        MuSigTrade storedTrade = makerRestoredFromTheMarkerWrite(makerWaitingForMessageC());
        try (MediationFixture fixture = new MediationFixture(storedTrade, false)) {
            fixture.rpc.partialSignaturesGate.set(new CountDownLatch(0));
            fixture.rpc.tradeStatus.set(reclaimStatus("RECLAIMING"));
            fixture.initialize();
            assertReplayIsHeldByTheReclaim(fixture);

            fixture.rpc.tradeStatus.set(reclaimStatus("RECLAIMED"));
            fixture.service.onDepositTxStatus(storedTrade, new MuSigDepositTxTracker(false),
                    new MuSigDepositTxStatus("01".repeat(32), 0, 800_150, List.of(), true));

            awaitCondition(() -> storedTrade.getTradeState() == MuSigTradeState.FAILED);
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));
            assertThat(storedTrade.getTradeProtocolFailure()).isEqualTo(TradeProtocolFailure.DEPOSIT_TIMED_OUT);
            assertThat(storedTrade.getDepositTxId()).isEqualTo("01".repeat(32));
            assertThat(storedTrade.getEventQueue()).isEmpty();
            assertThat(fixture.service.hasStepRetry(storedTrade.getId())).isFalse();
            assertThat(fixture.rpc.partialSignaturesCalls.get()).isZero();
            assertThat(fixture.rpc.signDepositTxCalls.get()).isZero();
            verify(fixture.networkService, never()).confidentialSend(
                    any(bisq.trade.mu_sig.messages.network.SetupTradeMessage_D.class), any(), any());
        }
    }

    // deposit-confirmation.md rule 13, the other outcome: message D left before the crash, and the taker's DepositTx gets
    // into a block, which ends the reclaim. The confirmed snapshot runs the held message C at once. While the daemon
    // still reports the reclaim, it is held again. The queued confirmation then moves the maker on without the taker's
    // message (rule 8)
    @Test
    void aHeldReplayRunsOnceTheDepositConfirmed() throws Exception {
        MuSigTrade storedTrade = makerRestoredFromTheMarkerWrite(makerWaitingForMessageC());
        try (MediationFixture fixture = new MediationFixture(storedTrade, false)) {
            fixture.rpc.partialSignaturesGate.set(new CountDownLatch(0));
            fixture.rpc.tradeStatus.set(reclaimStatus("RECLAIMING"));
            fixture.initialize();
            assertReplayIsHeldByTheReclaim(fixture);

            fixture.service.onDepositTxStatus(storedTrade, new MuSigDepositTxTracker(false),
                    new MuSigDepositTxStatus("01".repeat(32), 1, 800_150));
            awaitCondition(() -> storedTrade.findDaemonProblem().orElseThrow().getAttempts() == 2);
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));
            assertThat(fixture.service.findStepRetryDelay(storedTrade.getId())).contains(Duration.ofMinutes(10));
            assertThat(fixture.rpc.partialSignaturesCalls.get()).isZero();

            fixture.rpc.tradeStatus.set(liveDepositStatus());
            fixture.service.onDepositTxStatus(storedTrade, new MuSigDepositTxTracker(false),
                    new MuSigDepositTxStatus("01".repeat(32), 2, 800_151));

            awaitCondition(() -> storedTrade.getTradeState() == MuSigTradeState.DEPOSIT_TX_CONFIRMED);
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));
            assertThat(storedTrade.findDaemonProblem()).isEmpty();
            assertThat(fixture.service.hasStepRetry(storedTrade.getId())).isFalse();
            assertThat(MuSigTradeAlert.find(storedTrade)).isEmpty();
            assertThat(storedTrade.getEventQueue()).isEmpty();
            verify(fixture.networkService, times(1)).confidentialSend(
                    any(bisq.trade.mu_sig.messages.network.SetupTradeMessage_D.class), any(), any());
            verify(fixture.networkService, never()).confidentialSend(isA(SendAccountPayloadMessage.class), any(),
                    any());
        }
    }

    // It reports no reclaim, as it has no chain engine; the replay must not wait for an answer it never gives
    @Test
    void aDaemonWithoutTradeStatusDoesNotHoldTheReplayOfTheWrittenAheadMessageC() throws Exception {
        MuSigTrade storedTrade = makerRestoredFromTheMarkerWrite(makerWaitingForMessageC());
        try (MediationFixture fixture = new MediationFixture(storedTrade, false)) {
            fixture.rpc.partialSignaturesGate.set(new CountDownLatch(0));
            fixture.rpc.tradeStatus.set(Status.UNIMPLEMENTED.asRuntimeException());

            fixture.initialize();

            assertThat(storedTrade.getTradeState())
                    .isEqualTo(MuSigTradeState.MAKER_CREATED_PARTIAL_SIGNATURES_AND_SIGNED_DEPOSIT_TX);
        }
    }

    // The first run of message C signs for the first time, so the daemon has no deposit deadline yet
    @Test
    void theFirstRunOfMessageCDoesNotAskForTheTradeStatus() throws Exception {
        MuSigTrade storedTrade = makerWaitingForMessageC();
        try (MediationFixture fixture = new MediationFixture(storedTrade, true)) {
            fixture.rpc.partialSignaturesGate.set(new CountDownLatch(0));
            fixture.rpc.contractualTxIds.set(contractualTxIds());

            fixture.service.getTradeProtocolById().get(storedTrade.getId()).handle(setupTradeMessageC(storedTrade));

            assertThat(storedTrade.getTradeState())
                    .isEqualTo(MuSigTradeState.MAKER_CREATED_PARTIAL_SIGNATURES_AND_SIGNED_DEPOSIT_TX);
            assertThat(fixture.rpc.tradeStatusCalls).hasValue(0);
        }
    }

    // The step was discarded meanwhile, as in the marker step; its answer changes nothing
    @Test
    void theTradeStatusOfAStepWhichIsNotCurrentIsNotStored() throws Exception {
        try (MediationFixture fixture = new MediationFixture(true,
                MuSigTradeState.MAKER_INITIALIZED_TRADE_AND_CREATED_NONCE_SHARES)) {
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));
            fixture.trade.markDepositSigningStarted(1);
            fixture.rpc.tradeStatus.set(liveDepositStatus().toBuilder().setDepositDeadline(800_144).build());

            assertThatThrownBy(() -> fixture.service.verifyDepositNotReclaimed(fixture.trade, new ScriptedGuard(false)))
                    .isInstanceOf(IllegalStateException.class).hasMessageContaining("not current");

            assertThat(Optional.ofNullable(fixture.trade.daemonTradeStatusObservable().get())
                    .map(MuSigDaemonTradeStatus::depositDeadline)).isNotEqualTo(Optional.of(800_144L));
        }
    }

    private static TradeStatus liveDepositStatus() {
        return TradeStatus.newBuilder().setStatus("live").setState("Deposit").build();
    }

    private static TradeStatus reclaimStatus(String depositTimeout) {
        return liveDepositStatus().toBuilder().setDepositDeadline(800_144).setDepositTimeout(depositTimeout).build();
    }

    // The retry of the kept step, as its timer runs it
    private static void runKeptStep(MediationFixture fixture) throws Exception {
        MuSigProtocol protocol = fixture.service.getTradeProtocolById().get(fixture.trade.getId());
        fixture.service.getExecutor().submit(() -> fixture.service.runKeptStep(protocol)).get(10, SECONDS);
    }

    private static void assertReplayIsHeldByTheReclaim(MediationFixture fixture) {
        MuSigTrade trade = fixture.trade;
        assertThat(trade.getTradeState())
                .isEqualTo(MuSigTradeState.MAKER_INITIALIZED_TRADE_AND_CREATED_NONCE_SHARES);
        assertThat(trade.getEventQueue()).hasSize(1);
        assertThat(trade.findDaemonProblem().orElseThrow().getDecision()).isEqualTo(MuSigStepDecision.RETRY);
        assertThat(trade.daemonTradeStatusObservable().get().isDepositReclaimStarted()).isTrue();
        assertThat(MuSigTradeAlert.find(trade)).contains(MuSigTradeAlert.DEPOSIT_TIMED_OUT);
        assertThat(fixture.rpc.partialSignaturesCalls.get()).isZero();
        assertThat(fixture.rpc.signDepositTxCalls.get()).isZero();
        assertThat(fixture.service.findStepRetryDelay(trade.getId())).contains(Duration.ofMinutes(10));
        verify(fixture.networkService, never()).confidentialSend(
                any(bisq.trade.mu_sig.messages.network.SetupTradeMessage_D.class), any(), any());
    }

    // INV-0008-14: the contract pins the version, so an update of the app between the crash and the restart keeps the
    // trade on it. Message D leaves with the pinned version, which the taker expects
    @Test
    void theReplayOfAWrittenAheadMessageCSurvivesAnUpdateToAnotherProtocolVersion() throws Exception {
        MuSigTrade storedTrade = makerRestoredFromTheMarkerWrite(withPinnedVersion(makerWaitingForMessageC(), "1.9.0"));
        try (MediationFixture fixture = new MediationFixture(storedTrade, false)) {
            fixture.rpc.partialSignaturesGate.set(new CountDownLatch(0));
            fixture.rpc.tradeStatus.set(TradeStatus.newBuilder().setStatus("live").setState("Deposit").build());

            fixture.initialize();

            awaitCondition(() -> storedTrade.getTradeState()
                    == MuSigTradeState.MAKER_CREATED_PARTIAL_SIGNATURES_AND_SIGNED_DEPOSIT_TX);
            ArgumentCaptor<bisq.trade.mu_sig.messages.network.SetupTradeMessage_D> messageD =
                    ArgumentCaptor.forClass(bisq.trade.mu_sig.messages.network.SetupTradeMessage_D.class);
            verify(fixture.networkService, times(1)).confidentialSend(messageD.capture(), any(), any());
            assertThat(messageD.getValue().getProtocolVersion()).isEqualTo("1.9.0");
        }
    }

    // A kept take offer step which an update of the app to another version finds: message A would carry a version whose
    // rules this build does not run, and the maker would create keys for a trade which cannot go on
    @Test
    void aKeptTakeOfferStepOfAnotherProtocolVersionEndsTheTradeBeforeADaemonCall() throws Exception {
        MuSigTrade storedTrade = withPinnedVersion(createMediatedTrade(true, true, MuSigTradeState.INIT,
                Optional.empty(), System.currentTimeMillis(), MuSigTestTrades.SNAPSHOT.getHeight(),
                MuSigTestTrades.SNAPSHOT.getHash()), "1.9.0");
        storedTrade.setDaemonProblem(problemOfStep("MuSigTakeOfferEvent", MuSigStepDecision.RETRY));
        try (MediationFixture fixture = new MediationFixture(storedTrade, false)) {
            fixture.initialize();

            assertThat(storedTrade.getTradeState()).isEqualTo(MuSigTradeState.FAILED);
            assertThat(storedTrade.getTradeProtocolFailure()).isEqualTo(TradeProtocolFailure.PROTOCOL_VERSION_MISMATCH);
            assertThat(storedTrade.getErrorMessage()).contains("1.9.0", MuSigProtocol.VERSION);
            assertThat(fixture.rpc.initTradeCalls.get()).isZero();
            ArgumentCaptor<EnvelopePayloadMessage> message = ArgumentCaptor.forClass(EnvelopePayloadMessage.class);
            verify(fixture.networkService, times(1)).confidentialSend(message.capture(), any(), any());
            assertThat(message.getValue()).isInstanceOfSatisfying(MuSigReportErrorMessage.class, report -> {
                assertThat(report.getProtocolVersion()).isEqualTo("1.9.0");
                assertThat(report.getTradeProtocolFailure()).isEqualTo(TradeProtocolFailure.PROTOCOL_VERSION_MISMATCH);
            });
        }
    }

    // A message C with the running version is not one of the trade, whose contract pins another. The queue is empty, as
    // another message C than a queued one is refused at the marker whatever its version
    @Test
    void aMessageCWithAnotherVersionThanThePinnedOneIsRefusedAtTheMarker() throws Exception {
        MuSigTrade storedTrade = MuSigTrade.fromProto(makerRestoredFromTheMarkerWrite(
                withPinnedVersion(makerWaitingForMessageC(), "1.9.0")).toProto(false).toBuilder()
                .clearQueuedTradeMessages()
                .build());
        try (MediationFixture fixture = new MediationFixture(storedTrade, false)) {
            fixture.rpc.partialSignaturesGate.set(new CountDownLatch(0));
            fixture.rpc.tradeStatus.set(liveDepositStatus());
            fixture.initialize();
            MuSigProtocol protocol = fixture.service.getTradeProtocolById().get(storedTrade.getId());

            protocol.handle(setupTradeMessageC(storedTrade, MuSigProtocol.VERSION));

            assertThat(storedTrade.getEventQueue()).isEmpty();
            assertThat(storedTrade.getTradeState())
                    .isEqualTo(MuSigTradeState.MAKER_INITIALIZED_TRADE_AND_CREATED_NONCE_SHARES);
            assertThat(storedTrade.findDaemonProblem()).isEmpty();
            assertThat(fixture.rpc.partialSignaturesCalls.get()).isZero();

            protocol.handle(setupTradeMessageC(storedTrade, "1.9.0"));

            assertThat(storedTrade.getTradeState())
                    .isEqualTo(MuSigTradeState.MAKER_CREATED_PARTIAL_SIGNATURES_AND_SIGNED_DEPOSIT_TX);
        }
    }

    // The same for the taker's kept message D
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void aKeptMessageDSurvivesAnUpdateToAnotherProtocolVersion(boolean isPinnedVersion) throws Exception {
        MuSigTrade taker = withPinnedVersion(createMediatedTrade(false, true,
                MuSigTradeState.TAKER_CREATED_NONCE_SHARES_AND_PARTIAL_SIGNATURES, Optional.empty(),
                System.currentTimeMillis(), MuSigTestTrades.SNAPSHOT.getHeight(), MuSigTestTrades.SNAPSHOT.getHash()),
                "1.9.0");
        taker.markDepositSigningStarted(1);
        MuSigTrade storedTrade = MuSigTrade.fromProto(taker.toProto(false).toBuilder()
                .addQueuedTradeMessages(setupTradeMessageD(taker, "message-d", isPinnedVersion ? "1.9.0" : MuSigProtocol.VERSION)
                        .toValueProto(false))
                .build());
        try (MediationFixture fixture = new MediationFixture(storedTrade, false)) {
            fixture.rpc.partialSignaturesGate.set(new CountDownLatch(0));
            fixture.rpc.tradeStatus.set(TradeStatus.newBuilder().setStatus("live").setState("Deposit").build());

            fixture.initialize();

            assertThat(fixture.rpc.signDepositTxCalls.get()).isEqualTo(isPinnedVersion ? 1 : 0);
            if (isPinnedVersion) {
                assertThat(storedTrade.getTradeState())
                        .isNotEqualTo(MuSigTradeState.TAKER_CREATED_NONCE_SHARES_AND_PARTIAL_SIGNATURES);
            } else {
                assertThat(storedTrade.getTradeState())
                        .isEqualTo(MuSigTradeState.TAKER_CREATED_NONCE_SHARES_AND_PARTIAL_SIGNATURES);
            }
            assertThat(storedTrade.getEventQueue().stream()
                    .filter(bisq.trade.mu_sig.messages.network.SetupTradeMessage_D.class::isInstance)).isEmpty();
            assertThat(storedTrade.findDaemonProblem().filter(problem -> problem.getStep().equals("SetupTradeMessage_D")))
                    .isEmpty();
        }
    }

    // As a restart reads it from the completed marker write of message C
    private static MuSigTrade makerRestoredFromTheMarkerWrite(MuSigTrade trade) throws Exception {
        trade.markDepositSigningStarted(1);
        trade.getMyself().setMyPartialSignaturesMessage(
                bisq.trade.mu_sig.messages.grpc.PartialSignaturesMessage.fromProto(setupAnswer(trade.isBuyer())
                        .setContractualTxIds(contractualTxIds())
                        .build()));
        return MuSigTrade.fromProto(trade.toProto(false).toBuilder()
                .addQueuedTradeMessages(setupTradeMessageC(trade, trade.getContract().getTradeProtocolVersion())
                        .toValueProto(false))
                .build());
    }

    // musigd gives the Swap Tx signature of the setup and the hashes of the Swap Tx to the seller only
    private static bisq.trade.protobuf.PartialSignaturesMessage.Builder setupAnswer(boolean isBuyer) {
        ByteString scalar = ByteString.copyFrom(MuSigTestKeys.scalar(1));
        bisq.trade.protobuf.PartialSignaturesMessage.Builder answer =
                bisq.trade.protobuf.PartialSignaturesMessage.newBuilder()
                        .setPeersWarningTxBuyerInputPartialSignature(scalar)
                        .setPeersWarningTxSellerInputPartialSignature(scalar)
                        .setPeersRedirectTxInputPartialSignature(scalar)
                        .setPeersClaimTxInputPartialSignature(scalar);
        if (!isBuyer) {
            answer.setSwapTxInputPartialSignature(ByteString.copyFrom(MuSigTestKeys.scalar(3)))
                    .setSwapTxInputSighash(ByteString.copyFrom(MuSigTestKeys.hash(3)))
                    .setSwapTxOutputsHash(ByteString.copyFrom(MuSigTestKeys.hash(4)));
        }
        return answer;
    }

    private static MuSigTrade withPinnedVersion(MuSigTrade trade, String version) throws Exception {
        bisq.trade.protobuf.Trade.Builder builder = trade.toProto(false).toBuilder();
        builder.getContractBuilder().getOfferBuilder().setTradeProtocolVersion(version);
        builder.getContractBuilder().getTwoPartyContractBuilder().getMuSigContractBuilder()
                .setTradeProtocolVersion(version);
        return MuSigTrade.fromProto(builder.build());
    }

    private static bisq.trade.protobuf.ContractualTxIds contractualTxIds() {
        return bisq.trade.protobuf.ContractualTxIds.newBuilder()
                .setDepositTxId("01".repeat(32))
                .setBuyersWarningTxId("02".repeat(32))
                .setSellersWarningTxId("03".repeat(32))
                .setBuyersRedirectTxId("04".repeat(32))
                .setSellersRedirectTxId("05".repeat(32))
                .build();
    }

    // queued-trade-messages.md rule 9: the marker commits the trade before its write completed. A message which no
    // state of the role takes is dropped during that write, also when the write fails and takes the marker back. The
    // setup then goes on with the kept message C, as if the dropped message had not arrived
    @Test
    void aMessageWithoutTransitionDuringAFailedMarkerWriteIsDroppedAndTheSetupGoesOn() throws Exception {
        MuSigTrade storedTrade = makerWaitingForMessageC();
        try (MediationFixture fixture = new MediationFixture(storedTrade, true)) {
            fixture.rpc.partialSignaturesGate.set(new CountDownLatch(0));
            // Each write with the marker fails, so that the retry of message C does not sign
            CompletableFuture<Object> markerWrite = new CompletableFuture<>();
            AtomicBoolean markerWriteStarted = new AtomicBoolean();
            when(fixture.persistence.persistAsync(any())).thenAnswer(invocation -> {
                if (!storedTrade.isCommitted()) {
                    return CompletableFuture.completedFuture(null);
                }
                markerWriteStarted.set(true);
                return markerWrite;
            });
            MuSigProtocol protocol = fixture.service.getTradeProtocolById().get(storedTrade.getId());
            bisq.trade.mu_sig.messages.network.SetupTradeMessage_C messageC = setupTradeMessageC(storedTrade);
            ExecutorService stepThread = Executors.newSingleThreadExecutor();
            try {
                Future<?> step = stepThread.submit(() -> protocol.handle(messageC));
                awaitCondition(markerWriteStarted::get);
                assertThat(storedTrade.isCommitted()).isTrue();

                protocol.handle(messageF(storedTrade, "message-f"));

                // Message C is there by its write-ahead
                assertThat(storedTrade.getEventQueue()).containsExactly(messageC);
                assertThat(storedTrade.findDaemonProblem()).isEmpty();

                markerWrite.completeExceptionally(new IllegalStateException("disk full"));
                step.get(10, SECONDS);
            } finally {
                markerWrite.completeExceptionally(new IllegalStateException("test ended"));
                stepThread.shutdownNow();
            }
            assertThat(storedTrade.getTradeState())
                    .isEqualTo(MuSigTradeState.MAKER_INITIALIZED_TRADE_AND_CREATED_NONCE_SHARES);
            assertThat(storedTrade.getEventQueue()).containsExactly(messageC);
            assertThat(storedTrade.findDaemonProblem()).hasValueSatisfying(problem -> {
                assertThat(problem.getStep()).isEqualTo("SetupTradeMessage_C");
                assertThat(problem.getDecision()).isEqualTo(MuSigStepDecision.RETRY);
            });
            awaitCondition(() -> !storedTrade.isCommitted());
            assertThat(fixture.rpc.signDepositTxCalls.get()).isZero();
            verify(fixture.networkService, never()).confidentialSend(isA(MuSigReportErrorMessage.class), any(), any());
            fixture.service.removeTrade(storedTrade);
        }
    }

    // step-failures.md rule 11a: a read of the status setup never ends a trade at the marker. The tests below have a
    // message C or D which musigd refused at the marker, so the record names a refused step, and musigd still reports
    // the setup. Only musigd's word ends the trade: the answer OK of AbortTradeSetup or the status aborted

    // Another message C is refused before a daemon call, as the marker belongs to the queued one. So nothing of it can
    // wait in musigd, and the record stays the one of the refused message, which the abort ends
    @Test
    void atTheMarkerAnotherMessageCReachesNoDaemonAndLeavesTheRefusedOne() throws Exception {
        MuSigTrade trade = makerWaitingForMessageC();
        try (MediationFixture fixture = new MediationFixture(trade, true)) {
            fixture.rpc.partialSignaturesGate.set(new CountDownLatch(0));
            fixture.rpc.tradeStatus.set(SETUP_STATUS);
            fixture.rpc.signDepositTxFailures.add(MusigdTestFailures.permanent());
            bisq.trade.mu_sig.messages.network.SetupTradeMessage_C first = setupTradeMessageC(trade);

            MuSigProtocol protocol = fixture.protocol();
            protocol.handle(first);
            protocol.handle(copyOf(first));

            assertThat(fixture.rpc.partialSignaturesCalls.get()).isEqualTo(1);
            assertThat(fixture.rpc.signDepositTxCalls.get()).isEqualTo(1);
            assertThat(trade.getEventQueue()).containsExactly(first);
            assertThat(trade.findDaemonProblem()).hasValueSatisfying(problem -> {
                assertThat(problem.getDecision()).isEqualTo(MuSigStepDecision.RECONCILE);
                assertThat(problem.getOutcome()).isEqualTo(MusigdOutcome.NOT_APPLIED_PERMANENT);
            });
            assertThatTheSetupIsKept(trade);

            fixture.rpc.abortAnswers.add(released());
            fixture.runKeptStep(trade.findDaemonProblem().orElseThrow());

            assertThatTheTradeFailsWithOneReport(fixture);
            assertThat(fixture.rpc.signDepositTxCalls.get()).isEqualTo(1);
        }
    }

    // The call of the copy of message D, whose answer was lost, waits in musigd and commits after the status was read.
    // musigd serves a later call of the trade behind it
    @Test
    void atTheMarkerACopyOfMessageDWhichCommitsAfterTheRefusalKeepsTheTrade() throws Exception {
        MuSigTrade trade = takerWaitingForMessageD();
        try (MediationFixture fixture = new MediationFixture(trade, true)) {
            bisq.trade.mu_sig.messages.network.SetupTradeMessage_D first = setupTradeMessageD(trade, "first");
            refuseTheFirstAndLoseTheAnswerOfTheCopy(fixture);

            MuSigProtocol protocol = fixture.protocol();
            protocol.handle(first);
            protocol.handle(setupTradeMessageD(trade, "copy"));

            assertThat(fixture.rpc.signDepositTxCalls.get()).isEqualTo(2);
            assertThat(trade.getEventQueue()).containsExactly(first);
            assertThatTheTradeEndsInTheAlert(fixture);
        }
    }

    // The first message failed before the marker, and the answer of the SignDepositTx of the later one was lost. The
    // later one took the place of the first in the queue with the marker, so it is kept with its own record: its step is
    // in doubt, runs again and asks for no abort, which musigd would answer with OK here
    @Test
    void atTheMarkerAMessageCInDoubtWhichTookThePlaceOfAnEarlierOneRunsAgain() throws Exception {
        MuSigTrade trade = makerWaitingForMessageC();
        try (MediationFixture fixture = new MediationFixture(trade, true)) {
            fixture.rpc.partialSignaturesGate.set(new CountDownLatch(0));
            fixture.rpc.tradeStatus.set(SETUP_STATUS);
            fixture.rpc.abortAnswers.add(released());
            fixture.rpc.partialSignaturesFailures.add(Optional.of(MusigdTestFailures.retryable()));
            fixture.rpc.signDepositTxFailures.add(MusigdTestFailures.maybeApplied());
            bisq.trade.mu_sig.messages.network.SetupTradeMessage_C first = setupTradeMessageC(trade);
            bisq.trade.mu_sig.messages.network.SetupTradeMessage_C later = copyOf(first);

            MuSigProtocol protocol = fixture.protocol();
            protocol.handle(first);
            assertThat(trade.getEventQueue()).containsExactly(first);
            protocol.handle(later);

            assertThat(trade.isCommitted()).isTrue();
            assertThat(trade.getEventQueue()).containsExactly(later);
            assertThat(trade.findDaemonProblem()).hasValueSatisfying(problem -> {
                assertThat(problem.getDecision()).isEqualTo(MuSigStepDecision.RECONCILE);
                assertThat(problem.getOutcome()).isEqualTo(MusigdOutcome.MAYBE_APPLIED);
            });

            awaitCondition(() -> trade.getTradeState()
                    == MuSigTradeState.MAKER_CREATED_PARTIAL_SIGNATURES_AND_SIGNED_DEPOSIT_TX, Duration.ofSeconds(10));
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));
            fixture.service.awaitSetupReleaseCalls(Duration.ofSeconds(5));
            assertThat(fixture.rpc.signDepositTxCalls.get()).isEqualTo(2);
            assertThat(fixture.rpc.abortedTradeIds).isEmpty();
            assertThat(trade.getEventQueue()).isEmpty();
            onlyMessageD(fixture);
        }
    }

    // A crash of the app during the call of the copy of message D: the store has the refused record and the first message only, and
    // musigd stayed up with the call of the copy
    @Test
    void atTheMarkerARestartWithTheCallOfACopyInMusigdKeepsTheTrade() throws Exception {
        MuSigTrade created = takerWaitingForMessageD();
        created.markDepositSigningStarted(System.currentTimeMillis());
        created.setDaemonProblem(refusedStep("SetupTradeMessage_D", System.currentTimeMillis()));
        MuSigTrade trade = withQueued(created, setupTradeMessageD(created, "first"));
        assertThat(trade.getEventQueue()).hasSize(1);
        assertThat(trade.findDaemonProblem()).isPresent();
        assertThat(trade.isCommitted()).isTrue();
        try (MediationFixture fixture = new MediationFixture(trade, false)) {
            fixture.rpc.tradeStatus.set(SETUP_STATUS);
            fixture.rpc.signDepositTxFailures.addAll(List.of(conflictingReplay(), conflictingReplay()));
            commitBehindTheAbort(fixture);

            fixture.initialize();

            assertThatTheTradeEndsInTheAlert(fixture);
        }
    }

    // The reconciliation reads setup while a copy of message D is in flight, whose call then is in doubt and commits in
    // musigd
    @Test
    void atTheMarkerAStatusReadWhileACopyIsInFlightKeepsTheTrade() throws Exception {
        MuSigTrade trade = takerWaitingForMessageD();
        try (MediationFixture fixture = new MediationFixture(trade, true)) {
            fixture.enableConcurrentProcessing(4);
            refuseTheFirstAndLoseTheAnswerOfTheCopy(fixture);
            bisq.trade.mu_sig.messages.network.SetupTradeMessage_D first = setupTradeMessageD(trade, "first");
            bisq.trade.mu_sig.messages.network.SetupTradeMessage_D other = setupTradeMessageD(trade, "copy");
            MuSigProtocol protocol = fixture.protocol();
            AtomicReference<Future<?>> copy = new AtomicReference<>();
            fixture.rpc.beforeTradeStatusAnswer.set(() -> {
                if (copy.get() == null) {
                    copy.set(fixture.caller.submit(() -> protocol.handle(other)));
                    awaitInTheDaemon(() -> fixture.rpc.signDepositTxCalls.get() == 2);
                }
            });
            // The call of the copy ends after the pass read the status and waits for the step
            fixture.rpc.beforeSignDepositTx.clear();
            fixture.rpc.beforeSignDepositTx.addAll(List.of(NOTHING,
                    () -> awaitInTheDaemon(() -> countStepWaiters(fixture) > 0),
                    () -> fixture.rpc.tradeStatus.set(LIVE_STATUS)));

            protocol.handle(first);

            assertThatTheTradeEndsInTheAlert(fixture);
            copy.get().get(5, SECONDS);
            assertThat(fixture.rpc.signDepositTxCalls.get()).isEqualTo(2);
        }
    }

    // A step which was in flight ends the trade while the pass waits for it: the pass counts no attempt and arms no
    // timer for the final trade, raises no alert, and the only abort is the release of the ended setup, which musigd
    // is not asked for if it reports the trade as committed
    @ParameterizedTest
    @ValueSource(strings = {"setup", "live"})
    void atTheMarkerATradeWhichEndedDuringTheStatusReadIsLeftAlone(String status) throws Exception {
        MuSigTrade trade = makerAtTheMarker();
        try (MediationFixture fixture = new MediationFixture(trade, true)) {
            fixture.enableConcurrentProcessing(4);
            fixture.rpc.partialSignaturesGate.set(new CountDownLatch(0));
            fixture.rpc.tradeStatus.set(TradeStatus.newBuilder().setStatus(status).build());
            fixture.rpc.abortAnswers.add(AbortTradeSetupResponse.newBuilder().setAlreadyAborted(true).build());
            fixture.rpc.signDepositTxFailures.add(MusigdTestFailures.setupAborted());
            fixture.rpc.beforeSignDepositTx.add(() -> awaitInTheDaemon(() -> countStepWaiters(fixture) > 0));
            List<MuSigTradeState> statesAtTheAborts = recordTheStatesAtTheAborts(fixture);
            MuSigProtocol protocol = fixture.protocol();
            bisq.trade.mu_sig.messages.network.SetupTradeMessage_C copy = queuedMessageC(trade);
            AtomicReference<Future<?>> step = new AtomicReference<>();
            AtomicBoolean isFirstQuestion = new AtomicBoolean(true);
            // The step asks for the status as well
            fixture.rpc.beforeTradeStatusAnswer.set(() -> {
                if (isFirstQuestion.getAndSet(false)) {
                    step.set(fixture.caller.submit(() -> protocol.handle(copy)));
                    awaitInTheDaemon(() -> fixture.rpc.signDepositTxCalls.get() == 1);
                }
            });
            MuSigDaemonProblem record = refusedMessageC();

            fixture.runKeptStep(record);
            step.get().get(5, SECONDS);

            assertThatTheTradeFailsWithOneReport(fixture);
            assertThat(trade.findDaemonProblem()).contains(record);
            assertThat(statesAtTheAborts).isEqualTo(status.equals("setup")
                    ? List.of(MuSigTradeState.FAILED)
                    : List.of());
        }
    }

    @Test
    void atTheMarkerTheAbortedSetupEndsTheTradeWithOneReport() throws Exception {
        MuSigTrade trade = makerAtTheMarker();
        try (MediationFixture fixture = new MediationFixture(trade, true)) {
            fixture.rpc.tradeStatus.set(SETUP_STATUS);
            fixture.rpc.abortAnswers.add(released());

            fixture.runKeptStep(refusedMessageC());

            assertThatTheTradeFailsWithOneReport(fixture);
            assertThat(trade.getErrorMessage())
                    .contains("musigd aborted the setup on our request, as it refused the step SetupTradeMessage_C");
            assertThat(fixture.rpc.abortedTradeIds).isNotEmpty().containsOnly(trade.getId());
        }
    }

    // An OK with pending coins is the same word: musigd aborted the setup, only the unlock of some coins waits
    @Test
    void atTheMarkerAnAbortWithPendingCoinsEndsTheTrade() throws Exception {
        MuSigTrade trade = makerAtTheMarker();
        try (MediationFixture fixture = new MediationFixture(trade, true)) {
            fixture.rpc.tradeStatus.set(SETUP_STATUS);
            fixture.rpc.abortAnswers.add(AbortTradeSetupResponse.newBuilder()
                    .addPendingCoins("00".repeat(32) + ":0")
                    .build());

            fixture.runKeptStep(refusedMessageC());

            assertThatTheTradeFailsWithOneReport(fixture);
        }
    }

    // Without a word the pass counts one more attempt and the timer calls again, also when no answer comes back
    @Test
    void atTheMarkerAnAbortInDoubtTouchesTheRecordAndIsRepeatedByItsTimer() throws Exception {
        MuSigTrade trade = makerAtTheMarker();
        try (MediationFixture fixture = new MediationFixture(trade, true)) {
            fixture.rpc.tradeStatus.set(SETUP_STATUS);
            fixture.rpc.abortAnswers.add(MusigdTestFailures.maybeApplied());
            long firstDate = System.currentTimeMillis() - 10_000;
            MuSigDaemonProblem record = refusedMessageCWithLongRetry(firstDate);
            awaitNoWritePending(fixture.service);
            clearInvocations(fixture.persistence);

            fixture.runKeptStep(record);

            MuSigDaemonProblem touched = trade.findDaemonProblem().orElseThrow();
            assertThat(touched.getAttempts()).isEqualTo(record.getAttempts() + 1);
            assertThat(touched.getLastDate()).isGreaterThan(firstDate);
            assertThat(touched).usingRecursiveComparison().ignoringFields("attempts", "lastDate").isEqualTo(record);
            assertThat(fixture.service.findStepRetryDelay(trade.getId())).contains(LONG_RETRY);
            verify(fixture.persistence, org.mockito.Mockito.timeout(5000).atLeastOnce()).persistAsync(any());
            fixture.service.awaitSetupReleaseCalls(Duration.ofSeconds(30));
            assertThat(fixture.rpc.abortedTradeIds).hasSize(1);

            // A pass of this one and then one of its timer of 2 s call again
            fixture.runKeptStep(refusedMessageC(firstDate));
            awaitCondition(() -> fixture.rpc.abortedTradeIds.size() >= 3, Duration.ofSeconds(30));
            assertThat(trade.findDaemonProblem()).map(MuSigDaemonProblem::getAttempts)
                    .hasValueSatisfying(attempts -> assertThat(attempts).isGreaterThanOrEqualTo(3));
            assertThatTheSetupIsKept(trade);
        }
    }

    // No answer but OK decides anything: the trade keeps its state and the record, which shows no alert, and its timer
    @ParameterizedTest
    @MethodSource("answersOfTheAbortWhichAreNoWord")
    void atTheMarkerNoAnswerButOkDecidesOrTakesTheTimer(Optional<StatusRuntimeException> answer) throws Exception {
        MuSigTrade trade = makerAtTheMarker();
        try (MediationFixture fixture = new MediationFixture(trade, true)) {
            fixture.rpc.tradeStatus.set(SETUP_STATUS);
            answer.ifPresent(fixture.rpc.abortAnswers::add);

            fixture.runKeptStep(refusedMessageC());
            awaitCondition(() -> fixture.rpc.abortedTradeIds.size() == 1);
            fixture.service.awaitSetupReleaseCalls(Duration.ofSeconds(5));
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));

            assertThatTheSetupIsKept(trade);
            assertThat(trade.findDaemonProblem()).map(MuSigDaemonProblem::getDecision)
                    .contains(MuSigStepDecision.RECONCILE);
            awaitStepRetry(fixture, trade);
        }
    }

    // Empty: UNIMPLEMENTED, the answer of a daemon without the call
    private static Stream<Named<Optional<StatusRuntimeException>>> answersOfTheAbortWhichAreNoWord() {
        return Stream.of(Named.of("UNIMPLEMENTED", Optional.empty()),
                Named.of("TRADE_COMMITTED", Optional.of(tradeCommitted())),
                Named.of("retryable", Optional.of(MusigdTestFailures.retryable())),
                Named.of("STORE_FAILURE, maybe applied", Optional.of(MusigdTestFailures.maybeApplied())),
                Named.of("ILLEGAL_STATE", Optional.of(MusigdTestFailures.permanent())),
                Named.of("INTERNAL without a detail", Optional.of(Status.INTERNAL.asRuntimeException())),
                Named.of("TRADE_NOT_FOUND", Optional.of(MusigdTestFailures.failure(Status.Code.NOT_FOUND,
                        Reason.REASON_TRADE_NOT_FOUND, Outcome.OUTCOME_NOT_APPLIED_PERMANENT))),
                Named.of("TRADE_QUARANTINED", Optional.of(MusigdTestFailures.failure(Status.Code.FAILED_PRECONDITION,
                        Reason.REASON_TRADE_QUARANTINED, Outcome.OUTCOME_NOT_APPLIED_PERMANENT))));
    }

    // The rule is the same for each role: without a word the trade waits with its record and its timer, an OK ends it
    @ParameterizedTest(name = "buyer: {0}, taker: {1}")
    @CsvSource({"false, false", "false, true", "true, false", "true, true"})
    void atTheMarkerTheAbortDecidesForEachRole(boolean isBuyer, boolean isTaker) throws Exception {
        MuSigTrade trade = createMediatedTrade(isBuyer, isTaker, isTaker
                        ? MuSigTradeState.TAKER_CREATED_NONCE_SHARES_AND_PARTIAL_SIGNATURES
                        : MuSigTradeState.MAKER_INITIALIZED_TRADE_AND_CREATED_NONCE_SHARES,
                Optional.empty(), System.currentTimeMillis());
        trade.markDepositSigningStarted(System.currentTimeMillis());
        try (MediationFixture fixture = new MediationFixture(trade, true)) {
            fixture.rpc.tradeStatus.set(SETUP_STATUS);
            fixture.rpc.abortAnswers.add(tradeCommitted());
            MuSigDaemonProblem record = refusedStep(isTaker ? "SetupTradeMessage_D" : "SetupTradeMessage_C",
                    System.currentTimeMillis());

            runKeptStepAndAwaitItsAbort(fixture, record);

            assertThatTheSetupIsKept(trade);
            MuSigDaemonProblem touched = trade.findDaemonProblem().orElseThrow();
            assertThat(touched.getAttempts()).isGreaterThanOrEqualTo(2);
            awaitStepRetry(fixture, trade);

            // Only now, as a pass of the timer may have asked again
            fixture.rpc.abortAnswers.clear();
            fixture.rpc.abortAnswers.add(released());
            fixture.runKeptStep(touched);

            assertThatTheTradeFailsWithOneReport(fixture);
        }
    }

    // musigd signed the copy and could not store the commit: its abort refuses while its status still reads setup. The
    // next status decides
    @Test
    void atTheMarkerACommittedSetupWithTheStatusSetupWaitsForTheStatusLive() throws Exception {
        MuSigTrade trade = makerAtTheMarker();
        try (MediationFixture fixture = new MediationFixture(trade, true)) {
            fixture.rpc.tradeStatus.set(SETUP_STATUS);
            fixture.rpc.abortAnswers.add(tradeCommitted());

            runKeptStepAndAwaitItsAbort(fixture, refusedMessageC());

            assertThatTheSetupIsKept(trade);
            assertThat(trade.findDaemonProblem()).map(MuSigDaemonProblem::getDecision)
                    .contains(MuSigStepDecision.RECONCILE);
            awaitStepRetry(fixture, trade);

            fixture.rpc.tradeStatus.set(LIVE_STATUS);

            assertThatTheTradeEndsInTheAlert(fixture);
        }
    }

    // As before, and a restart of musigd ends the setup which it did not store as committed
    @Test
    void atTheMarkerACommittedSetupWithTheStatusSetupFailsOnceTheStatusIsAborted() throws Exception {
        MuSigTrade trade = makerAtTheMarker();
        try (MediationFixture fixture = new MediationFixture(trade, true)) {
            fixture.rpc.tradeStatus.set(SETUP_STATUS);
            fixture.rpc.abortAnswers.add(tradeCommitted());
            List<MuSigTradeState> statesAtTheAborts = recordTheStatesAtTheAborts(fixture);
            runKeptStepAndAwaitItsAbort(fixture, refusedMessageC());
            assertThatTheSetupIsKept(trade);

            fixture.rpc.tradeStatus.set(ABORTED_STATUS);

            assertThatTheTradeFailsWithOneReport(fixture);
            assertThatOneAbortFollowedTheEnd(statesAtTheAborts);
        }
    }

    // The exit of the kept trade whose copy committed: the reclaim of musigd ends it with DEPOSIT_TIMED_OUT
    @Test
    void atTheMarkerTheReclaimEndsTheTradeWhoseCopyCommitted() throws Exception {
        MuSigTrade trade = makerAtTheMarker();
        try (MediationFixture fixture = new MediationFixture(trade, true)) {
            fixture.rpc.tradeStatus.set(SETUP_STATUS);
            commitBehindTheAbort(fixture);
            fixture.runKeptStep(refusedMessageC());
            assertThatTheTradeIsInTheAlert(fixture);

            fixture.rpc.tradeStatus.set(TradeStatus.newBuilder().setStatus("live").setState("Deposit")
                    .setDepositDeadline(800_144).setDepositTimeout("RECLAIMED").build());
            fixture.service.requestTradeStatusCheck(trade);

            awaitCondition(() -> trade.getTradeState() == MuSigTradeState.FAILED);
            assertThat(trade.getTradeProtocolFailure()).isEqualTo(TradeProtocolFailure.DEPOSIT_TIMED_OUT);
        }
    }

    // A daemon without AbortTradeSetup (UNIMPLEMENTED): the trade waits and ends once musigd aborted the setup itself
    @Test
    void atTheMarkerADaemonWithoutTheCallEndsTheTradeByTheStatusAborted() throws Exception {
        MuSigTrade trade = makerAtTheMarker();
        try (MediationFixture fixture = new MediationFixture(trade, true)) {
            fixture.rpc.tradeStatus.set(SETUP_STATUS);
            List<MuSigTradeState> statesAtTheAborts = recordTheStatesAtTheAborts(fixture);
            runKeptStepAndAwaitItsAbort(fixture, refusedMessageC());
            assertThatTheSetupIsKept(trade);
            awaitStepRetry(fixture, trade);

            fixture.rpc.tradeStatus.set(ABORTED_STATUS);

            assertThatTheTradeFailsWithOneReport(fixture);
            assertThatOneAbortFollowedTheEnd(statesAtTheAborts);
        }
    }

    // Another step failed while the abort ran: the answer takes neither its record nor its timer
    @Test
    void atTheMarkerTheRecordAndTheTimerOfAnotherStepStay() throws Exception {
        MuSigTrade trade = makerAtTheMarker();
        try (MediationFixture fixture = new MediationFixture(trade, true)) {
            fixture.rpc.tradeStatus.set(SETUP_STATUS);
            fixture.rpc.abortAnswers.add(tradeCommitted());
            MuSigDaemonProblem other = new MuSigDaemonProblem("OtherStep", MusigdReason.DEPOSIT_TIMED_OUT,
                    MusigdOutcome.NOT_APPLIED_PERMANENT, MuSigStepDecision.RETRY, 1, 1, 1, Optional.empty());
            fixture.rpc.atAbort.set(() -> {
                synchronized (fixture.protocol()) {
                    trade.setDaemonProblem(other);
                    fixture.service.onStepKept(trade, other);
                }
            });

            runKeptStepAndAwaitItsAbort(fixture, refusedMessageC());

            assertThat(trade.findDaemonProblem()).contains(other);
            assertThat(fixture.service.findStepRetryDelay(trade.getId())).contains(Duration.ofMinutes(10));
            assertThatTheSetupIsKept(trade);
            fixture.service.removeTrade(trade);
        }
    }

    // An OK is the word for the trade and not for the step, so it ends the trade also with the record of another step.
    // The failure names the step for which the abort was called
    @Test
    void atTheMarkerAnOkEndsTheTradeAlsoWithTheRecordOfAnotherStep() throws Exception {
        MuSigTrade trade = makerAtTheMarker();
        try (MediationFixture fixture = new MediationFixture(trade, true)) {
            fixture.rpc.tradeStatus.set(SETUP_STATUS);
            fixture.rpc.abortAnswers.add(released());
            MuSigDaemonProblem other = new MuSigDaemonProblem("OtherStep", MusigdReason.DEPOSIT_TIMED_OUT,
                    MusigdOutcome.NOT_APPLIED_PERMANENT, MuSigStepDecision.RETRY, 1, 1, 1, Optional.empty());
            fixture.rpc.atAbort.set(() -> {
                synchronized (fixture.protocol()) {
                    if (!trade.getTradeState().isFinalState()) {
                        trade.setDaemonProblem(other);
                        fixture.service.onStepKept(trade, other);
                    }
                }
            });

            fixture.runKeptStep(refusedMessageC());

            assertThatTheTradeFailsWithOneReport(fixture);
            assertThat(trade.getErrorMessage())
                    .contains("musigd aborted the setup on our request, as it refused the step SetupTradeMessage_C");
        }
    }

    // The same while the pass read the status: the status belongs to an older step, so it asks for no abort
    @Test
    void atTheMarkerARecordWhichChangedDuringTheStatusReadKeepsItsTimer() throws Exception {
        MuSigTrade trade = makerAtTheMarker();
        try (MediationFixture fixture = new MediationFixture(trade, true)) {
            fixture.rpc.tradeStatus.set(SETUP_STATUS);
            fixture.rpc.abortAnswers.add(released());
            MuSigDaemonProblem other = new MuSigDaemonProblem("OtherStep", MusigdReason.DEPOSIT_TIMED_OUT,
                    MusigdOutcome.NOT_APPLIED_PERMANENT, MuSigStepDecision.RETRY, 1, 1, 1, Optional.empty());
            fixture.rpc.beforeTradeStatusAnswer.set(() -> {
                synchronized (fixture.protocol()) {
                    trade.setDaemonProblem(other);
                    fixture.service.onStepKept(trade, other);
                }
            });

            fixture.runKeptStep(refusedMessageC());
            fixture.service.awaitSetupReleaseCalls(Duration.ofSeconds(5));

            assertThat(fixture.rpc.abortedTradeIds).isEmpty();
            assertThat(trade.findDaemonProblem()).contains(other);
            assertThat(fixture.service.findStepRetryDelay(trade.getId())).contains(Duration.ofMinutes(10));
            assertThatTheSetupIsKept(trade);
            fixture.service.removeTrade(trade);
        }
    }

    // Without a status the pass asks for no abort and changes nothing, but the next pass comes by the timer
    @Test
    void atTheMarkerAFailedStatusReadKeepsTheTradeAndArmsItsTimer() throws Exception {
        MuSigTrade trade = makerAtTheMarker();
        try (MediationFixture fixture = new MediationFixture(trade, true)) {
            fixture.rpc.tradeStatus.set(MusigdTestFailures.retryable());
            MuSigDaemonProblem record = refusedMessageC();
            assertThat(fixture.service.hasStepRetry(trade.getId())).isFalse();

            fixture.runKeptStep(record);

            assertThatTheSetupIsKept(trade);
            assertThat(trade.findDaemonProblem()).contains(record);
            assertThat(fixture.rpc.abortedTradeIds).isEmpty();
            assertThat(fixture.service.findStepRetryDelay(trade.getId())).contains(Duration.ofSeconds(1));
        }
    }

    // A trade which waits for musigd's word shows that its step is delayed, as a step which fails again does
    @Test
    void atTheMarkerAPassWithoutAWordShowsTheDelay() throws Exception {
        MuSigTrade trade = makerAtTheMarker();
        try (MediationFixture fixture = new MediationFixture(trade, true)) {
            fixture.rpc.tradeStatus.set(SETUP_STATUS);
            fixture.rpc.abortAnswers.add(MusigdTestFailures.retryable());
            MuSigDaemonProblem record = refusedMessageC(System.currentTimeMillis()
                    - MuSigTradeAlert.STEP_DELAYED_AFTER.plusMinutes(1).toMillis());
            trade.setDaemonProblem(record);
            assertThat(MuSigTradeAlert.find(trade)).isEmpty();

            fixture.runKeptStep(record);

            assertThat(MuSigTradeAlert.find(trade)).contains(MuSigTradeAlert.STEP_DELAYED);
        }
    }

    // musigd holds the abort, for example behind its wallet lock: neither the pass nor the lane waits for it, the timer
    // goes on, and one call of the trade runs at a time. The call is held until the test releases it
    @Test
    void atTheMarkerAHangingAbortHoldsNeitherTheLaneNorTheTimer() throws Exception {
        MuSigTrade trade = makerAtTheMarker();
        CountDownLatch abortGoesOn = new CountDownLatch(1);
        try (MediationFixture fixture = new MediationFixture(trade, true)) {
            fixture.rpc.tradeStatus.set(SETUP_STATUS);
            fixture.rpc.abortAnswers.add(released());
            HeldAborts aborts = holdAbortsInTheClient(fixture.service, abortGoesOn);
            CountDownLatch passes = new CountDownLatch(2);
            fixture.rpc.beforeTradeStatusAnswer.set(passes::countDown);

            fixture.runKeptStep(refusedMessageC());
            assertThat(aborts.called().await(30, SECONDS)).isTrue();

            // The second pass is the one of the timer
            assertThat(passes.await(30, SECONDS)).isTrue();
            fixture.service.awaitTradeTasks(Duration.ofSeconds(30));
            assertThat(trade.findDaemonProblem().orElseThrow().getAttempts()).isGreaterThanOrEqualTo(3);
            awaitStepRetry(fixture, trade);
            assertThat(aborts.calls()).hasValue(1);
            assertThatTheSetupIsKept(trade);

            abortGoesOn.countDown();

            // By this call, or by the one of the next timer if the deadline passed while the test held the call
            awaitCondition(() -> trade.getTradeState() == MuSigTradeState.FAILED, Duration.ofSeconds(60));
            assertThatTheTradeFailsWithOneReport(fixture);
        } finally {
            abortGoesOn.countDown();
        }
    }

    // It ends by its own deadline while musigd still does not answer, and a later pass calls again
    @Test
    void atTheMarkerAHangingAbortEndsAtItsDeadline() throws Exception {
        MuSigTrade trade = makerAtTheMarker();
        CountDownLatch musigdAnswers = new CountDownLatch(1);
        try (MediationFixture fixture = new MediationFixture(trade, true)) {
            fixture.rpc.tradeStatus.set(SETUP_STATUS);
            fixture.rpc.abortAnswers.add(released());
            List<Deadline> deadlines = new CopyOnWriteArrayList<>();
            List<Deadline> latestDeadlines = new CopyOnWriteArrayList<>();
            fixture.rpc.atAbort.set(() -> {
                deadlines.add(Context.current().getDeadline());
                latestDeadlines.add(Deadline.after(10, SECONDS));
                awaitInTheDaemon(musigdAnswers);
            });
            Deadline earliestDeadline = Deadline.after(10, SECONDS);

            fixture.runKeptStep(refusedMessageCWithLongRetry());
            // It waits behind the call, so the call ended
            fixture.service.awaitSetupReleaseCalls(Duration.ofSeconds(50));

            assertThat(deadlines).hasSize(1);
            assertThat(deadlines.get(0).isBefore(earliestDeadline)).isFalse();
            assertThat(latestDeadlines.get(0).isBefore(deadlines.get(0))).isFalse();
            assertThatTheSetupIsKept(trade);

            fixture.runKeptStep(trade.findDaemonProblem().orElseThrow());
            awaitCondition(() -> fixture.rpc.abortedTradeIds.size() >= 2, Duration.ofSeconds(30));
            musigdAnswers.countDown();

            assertThatTheTradeFailsWithOneReport(fixture);
        } finally {
            musigdAnswers.countDown();
        }
    }

    // As many hanging aborts as the trade tasks have workers: each pass ends with its record touched and its timer
    // armed, and the workers serve another trade
    @Test
    void atTheMarkerHangingAbortsOfManyTradesHoldNoWorker() throws Exception {
        List<MuSigTrade> trades = new CopyOnWriteArrayList<>();
        for (int i = 0; i < 8; i++) {
            trades.add(makerAtTheMarker());
        }
        CountDownLatch abortsGoOn = new CountDownLatch(1);
        try (MediationFixture fixture = new MediationFixture(makerAtTheMarker(), false)) {
            trades.forEach(fixture.service.getPersistableStore()::addTrade);
            fixture.initialize();
            fixture.rpc.tradeStatus.set(SETUP_STATUS);
            fixture.rpc.abortAnswers.add(tradeCommitted());
            HeldAborts aborts = holdAbortsInTheClient(fixture.service, abortsGoOn);
            assertThat(((ThreadPoolExecutor) fixture.service.getExecutor()).getMaximumPoolSize())
                    .isEqualTo(trades.size());

            List<Future<?>> passes = trades.stream()
                    .<Future<?>>map(trade -> {
                        MuSigProtocol protocol = fixture.service.findProtocol(trade.getId()).orElseThrow();
                        trade.setDaemonProblem(refusedMessageCWithLongRetry());
                        return fixture.service.getExecutor().submit(() -> fixture.service.runKeptStep(protocol));
                    })
                    .toList();
            // No call ends before the test releases it, so a pass which waits for its call never ends
            for (Future<?> pass : passes) {
                pass.get(30, SECONDS);
            }

            assertThat(aborts.called().await(30, SECONDS)).isTrue();
            for (MuSigTrade trade : trades) {
                assertThat(trade.findDaemonProblem()).map(MuSigDaemonProblem::getAttempts)
                        .contains(refusedMessageCWithLongRetry().getAttempts() + 1);
                assertThat(fixture.service.findStepRetryDelay(trade.getId())).contains(LONG_RETRY);
            }
            int statusCalls = fixture.rpc.tradeStatusCalls.get();
            fixture.service.requestTradeStatusCheck(fixture.trade);
            awaitCondition(() -> fixture.rpc.tradeStatusCalls.get() > statusCalls, Duration.ofSeconds(30));
            assertThat(aborts.calls()).hasValue(1);
            trades.forEach(fixture.service::removeTrade);
        } finally {
            abortsGoOn.countDown();
        }
    }

    // musigd aborted the setup and its answer was lost: the status aborted is its word
    @Test
    void atTheMarkerAnAbortWhoseAnswerWasLostEndsTheTradeByTheStatusAborted() throws Exception {
        MuSigTrade trade = makerAtTheMarker();
        try (MediationFixture fixture = new MediationFixture(trade, true)) {
            fixture.rpc.tradeStatus.set(SETUP_STATUS);
            fixture.rpc.atAbort.set(() -> fixture.rpc.tradeStatus.set(ABORTED_STATUS));
            fixture.rpc.abortAnswers.add(MusigdTestFailures.maybeApplied());
            fixture.rpc.abortAnswers.add(AbortTradeSetupResponse.newBuilder().setAlreadyAborted(true).build());

            fixture.runKeptStep(refusedMessageC());

            assertThatTheTradeFailsWithOneReport(fixture);
        }
    }

    // The trade is the authority on what left the node: past its commit point an OK of musigd fails nothing
    @Test
    void atTheMarkerAnAbortOfATradePastTheCommitPointFailsNothing() throws Exception {
        MuSigTrade trade = makerAtTheMarker();
        try (MediationFixture fixture = new MediationFixture(trade, true)) {
            fixture.rpc.partialSignaturesGate.set(new CountDownLatch(0));
            fixture.rpc.tradeStatus.set(SETUP_STATUS);
            fixture.rpc.abortAnswers.add(released());
            bisq.trade.mu_sig.messages.network.SetupTradeMessage_C copy = queuedMessageC(trade);
            fixture.rpc.atAbort.set(() -> fixture.protocol().handle(copy));

            runKeptStepAndAwaitItsAbort(fixture, refusedMessageC());

            assertThat(trade.getTradeState())
                    .isEqualTo(MuSigTradeState.MAKER_CREATED_PARTIAL_SIGNATURES_AND_SIGNED_DEPOSIT_TX);
            assertThat(MuSigTradeAlert.find(trade)).contains(MuSigTradeAlert.DAEMON_STATUS);
            verify(fixture.networkService, never()).confidentialSend(isA(MuSigReportErrorMessage.class), any(), any());
        }
    }

    // The SignDepositTx of a copy is in flight when the OK arrives, and then answers with a signature, as by a fault of
    // the daemon or its store. The end waits for the step, so it sees the trade past its commit point
    @Test
    void atTheMarkerAnOkWaitsForTheCopyInFlight() throws Exception {
        MuSigTrade trade = makerAtTheMarker();
        try (MediationFixture fixture = new MediationFixture(trade, true)) {
            fixture.enableConcurrentProcessing(4);
            fixture.rpc.partialSignaturesGate.set(new CountDownLatch(0));
            fixture.rpc.tradeStatus.set(SETUP_STATUS);
            fixture.rpc.abortAnswers.add(released());
            CountDownLatch signDepositTxAnswer = new CountDownLatch(1);
            fixture.rpc.signDepositTxGate.set(signDepositTxAnswer);
            MuSigProtocol protocol = fixture.protocol();
            bisq.trade.mu_sig.messages.network.SetupTradeMessage_C copy = queuedMessageC(trade);
            AtomicReference<Future<?>> step = new AtomicReference<>();
            fixture.rpc.atAbort.set(() -> {
                step.set(fixture.caller.submit(() -> protocol.handle(copy)));
                awaitInTheDaemon(fixture.rpc.signDepositTxInFlight::get);
            });
            try {
                fixture.runKeptStep(refusedMessageC());

                // The task of the OK waits for the step on the monitor of the protocol, or ended the trade without it
                awaitCondition(() -> countStepWaiters(fixture) > 0
                        || trade.getTradeState() == MuSigTradeState.FAILED);
                assertThatTheSetupIsKept(trade);
            } finally {
                signDepositTxAnswer.countDown();
            }
            step.get().get(5, SECONDS);
            fixture.service.awaitSetupReleaseCalls(Duration.ofSeconds(5));
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));

            assertThat(fixture.rpc.signDepositTxCalls.get()).isEqualTo(1);
            assertThat(trade.getTradeState())
                    .isEqualTo(MuSigTradeState.MAKER_CREATED_PARTIAL_SIGNATURES_AND_SIGNED_DEPOSIT_TX);
            assertThat(MuSigTradeAlert.find(trade)).contains(MuSigTradeAlert.DAEMON_STATUS);
            verify(fixture.networkService, never()).confidentialSend(isA(MuSigReportErrorMessage.class), any(), any());
        }
    }

    // The end of the trade waits for the step in flight in the lane of the trade, so the release of another trade is
    // called meanwhile
    @Test
    void atTheMarkerAnOkWhichWaitsForTheCopyInFlightHoldsNoRelease() throws Exception {
        MuSigTrade trade = makerAtTheMarker();
        MuSigTrade other = makerWaitingForMessageC();
        CountDownLatch signDepositTxAnswer = new CountDownLatch(1);
        try (MediationFixture fixture = new MediationFixture(trade, false)) {
            fixture.service.getPersistableStore().addTrade(other);
            fixture.initialize();
            fixture.enableConcurrentProcessing(4);
            fixture.rpc.partialSignaturesGate.set(new CountDownLatch(0));
            fixture.rpc.tradeStatus.set(SETUP_STATUS);
            fixture.rpc.abortAnswers.add(released());
            fixture.rpc.signDepositTxGate.set(signDepositTxAnswer);
            MuSigProtocol protocol = fixture.protocol();
            bisq.trade.mu_sig.messages.network.SetupTradeMessage_C copy = queuedMessageC(trade);
            AtomicReference<Future<?>> step = new AtomicReference<>();
            fixture.rpc.atAbort.set(() -> {
                if (step.get() == null) {
                    step.set(fixture.caller.submit(() -> protocol.handle(copy)));
                    awaitInTheDaemon(fixture.rpc.signDepositTxInFlight::get);
                }
            });
            fixture.runKeptStep(refusedMessageCWithLongRetry());
            awaitCondition(() -> countStepWaiters(fixture) > 0);

            fixture.service.findProtocol(other.getId()).orElseThrow().failAfterReconciliation("the other trade ended");

            awaitCondition(() -> fixture.rpc.abortedTradeIds.contains(other.getId()));
            assertThat(fixture.rpc.signDepositTxInFlight).isTrue();
            assertThatTheSetupIsKept(trade);
            signDepositTxAnswer.countDown();
            step.get().get(5, SECONDS);
        } finally {
            signDepositTxAnswer.countDown();
        }
    }

    @Test
    void atTheMarkerATradeWhichEndedDuringTheAbortReportsOnce() throws Exception {
        MuSigTrade trade = makerAtTheMarker();
        try (MediationFixture fixture = new MediationFixture(trade, true)) {
            fixture.rpc.tradeStatus.set(SETUP_STATUS);
            fixture.rpc.abortAnswers.add(released());
            fixture.rpc.atAbort.set(() -> fixture.protocol().failAfterReconciliation("ended during the abort"));

            fixture.runKeptStep(refusedMessageC());

            assertThatTheTradeFailsWithOneReport(fixture);
            assertThat(trade.getErrorMessage()).contains("ended during the abort");
        }
    }

    // The status aborted is a word of its own, so the only call is the release of the ended trade
    @Test
    void atTheMarkerTheStatusAbortedNeedsNoAbortBefore() throws Exception {
        MuSigTrade trade = makerAtTheMarker();
        try (MediationFixture fixture = new MediationFixture(trade, true)) {
            fixture.rpc.tradeStatus.set(ABORTED_STATUS);
            fixture.rpc.abortAnswers.add(AbortTradeSetupResponse.newBuilder().setAlreadyAborted(true).build());
            List<MuSigTradeState> statesAtTheAborts = recordTheStatesAtTheAborts(fixture);

            fixture.runKeptStep(refusedMessageC());

            assertThat(trade.getTradeState()).isEqualTo(MuSigTradeState.FAILED);
            assertThatTheTradeFailsWithOneReport(fixture);
            assertThat(statesAtTheAborts).containsExactly(MuSigTradeState.FAILED);
        }
    }

    // A step whose own call may have applied runs again, and no abort is called for it, with any status
    @Test
    void atTheMarkerAStepInDoubtIsNeverAborted() throws Exception {
        MuSigTrade created = makerAtTheMarker();
        created.setDaemonProblem(problemOfStep("SetupTradeMessage_C", MuSigStepDecision.RECONCILE));
        MuSigTrade trade = withQueued(created, setupTradeMessageC(created));
        trade.setBurningmanSnapshot(MuSigTestTrades.SNAPSHOT);
        try (MediationFixture fixture = new MediationFixture(trade, false)) {
            fixture.rpc.partialSignaturesGate.set(new CountDownLatch(0));
            fixture.rpc.tradeStatus.set(SETUP_STATUS);
            fixture.rpc.abortAnswers.add(released());
            fixture.rpc.signDepositTxFailures.addAll(List.of(MusigdTestFailures.maybeApplied(),
                    MusigdTestFailures.maybeApplied(), MusigdTestFailures.maybeApplied()));

            fixture.initialize();

            awaitCondition(() -> fixture.rpc.signDepositTxCalls.get() >= 2, Duration.ofSeconds(10));
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));
            fixture.service.awaitSetupReleaseCalls(Duration.ofSeconds(5));
            assertThat(fixture.rpc.abortedTradeIds).isEmpty();
            assertThatTheSetupIsKept(trade);
            awaitStepRetry(fixture, trade);
            fixture.service.removeTrade(trade);
        }
    }

    // The release after the end calls again: musigd answers it with alreadyAborted and unlocks what stayed locked
    @Test
    void atTheMarkerTheReleaseAfterTheEndStillCalls() throws Exception {
        MuSigTrade trade = makerAtTheMarker();
        try (MediationFixture fixture = new MediationFixture(trade, true)) {
            fixture.rpc.tradeStatus.set(SETUP_STATUS);
            fixture.rpc.abortAnswers.add(released());
            fixture.rpc.abortAnswers.add(AbortTradeSetupResponse.newBuilder().setAlreadyAborted(true).build());
            List<MuSigTradeState> statesAtTheAborts = recordTheStatesAtTheAborts(fixture);

            fixture.runKeptStep(refusedMessageC());

            awaitCondition(() -> statesAtTheAborts.size() == 2);
            assertThatTheTradeFailsWithOneReport(fixture);
            assertThat(statesAtTheAborts).containsExactly(
                    MuSigTradeState.MAKER_INITIALIZED_TRADE_AND_CREATED_NONCE_SHARES, MuSigTradeState.FAILED);
            assertThat(trade.findDaemonProblem().filter(problem ->
                    problem.getDecision() == MuSigStepDecision.ALERT)).isEmpty();
        }
    }

    // The next start reads the status again, so an answer which the shutdown overtook is not lost
    @Test
    void atTheMarkerAShutdownDuringAHangingAbortChangesNothing() throws Exception {
        MuSigTrade trade = makerAtTheMarker();
        CountDownLatch musigdAnswers = new CountDownLatch(1);
        MediationFixture fixture = new MediationFixture(trade, true);
        try {
            fixture.rpc.tradeStatus.set(SETUP_STATUS);
            fixture.rpc.abortAnswers.add(released());
            fixture.rpc.atAbort.set(() -> awaitInTheDaemon(musigdAnswers));
            fixture.runKeptStep(refusedMessageCWithLongRetry());
            awaitCondition(() -> fixture.rpc.abortedTradeIds.size() == 1);
            MuSigDaemonProblem record = trade.findDaemonProblem().orElseThrow();

            fixture.service.getMuSigDaemonInfoProvider().stop();
            fixture.service.shutdown().get(5, SECONDS);
            musigdAnswers.countDown();
            fixture.server.shutdown();
            assertThat(fixture.server.awaitTermination(5, SECONDS)).isTrue();

            assertThatTheSetupIsKept(trade);
            assertThat(trade.findDaemonProblem()).contains(record);
            assertThat(fixture.rpc.abortedTradeIds).hasSize(1);
            verify(fixture.networkService, never()).confidentialSend(isA(MuSigReportErrorMessage.class), any(), any());
        } finally {
            musigdAnswers.countDown();
            fixture.server.shutdownNow();
            fixture.caller.shutdownNow();
        }
    }

    // The copy commits while the abort waits, so musigd refuses the abort: the setup goes on
    @Test
    void atTheMarkerACopyWhichCommitsDuringTheAbortGoesOn() throws Exception {
        MuSigTrade trade = makerAtTheMarker();
        try (MediationFixture fixture = new MediationFixture(trade, true)) {
            fixture.rpc.partialSignaturesGate.set(new CountDownLatch(0));
            fixture.rpc.tradeStatus.set(SETUP_STATUS);
            fixture.rpc.abortAnswers.add(tradeCommitted());
            bisq.trade.mu_sig.messages.network.SetupTradeMessage_C copy = queuedMessageC(trade);
            fixture.rpc.atAbort.set(() -> {
                fixture.protocol().handle(copy);
                fixture.rpc.tradeStatus.set(LIVE_STATUS);
            });

            runKeptStepAndAwaitItsAbort(fixture, refusedMessageC());

            assertThat(trade.getTradeState())
                    .isEqualTo(MuSigTradeState.MAKER_CREATED_PARTIAL_SIGNATURES_AND_SIGNED_DEPOSIT_TX);
            assertThatTheTradeGoesOnWithoutAnotherAbort(fixture);
        }
    }

    // The same for message D at the taker, which then publishes the DepositTx
    @Test
    void atTheMarkerACopyOfMessageDWhichCommitsDuringTheAbortGoesOn() throws Exception {
        MuSigTrade trade = takerWaitingForMessageD();
        trade.markDepositSigningStarted(System.currentTimeMillis());
        try (MediationFixture fixture = new MediationFixture(trade, true)) {
            fixture.rpc.partialSignaturesGate.set(new CountDownLatch(0));
            fixture.rpc.tradeStatus.set(SETUP_STATUS);
            fixture.rpc.abortAnswers.add(tradeCommitted());
            bisq.trade.mu_sig.messages.network.SetupTradeMessage_D copy = setupTradeMessageD(trade, "copy");
            fixture.rpc.atAbort.set(() -> {
                fixture.protocol().handle(copy);
                fixture.rpc.tradeStatus.set(LIVE_STATUS);
            });

            runKeptStepAndAwaitItsAbort(fixture, refusedStep("SetupTradeMessage_D", System.currentTimeMillis()));

            assertThat(trade.getTradeState()).isEqualTo(MuSigTradeState.TAKER_SIGNED_AND_PUBLISHED_DEPOSIT_TX);
            assertThatTheTradeGoesOnWithoutAnotherAbort(fixture);
        }
    }

    // The passes which ran during the abort left no call in the queue of the executor
    @Test
    void atTheMarkerPassesDuringAHangingAbortQueueNoFurtherCall() throws Exception {
        MuSigTrade trade = makerAtTheMarker();
        CountDownLatch abortGoesOn = new CountDownLatch(1);
        try (MediationFixture fixture = new MediationFixture(trade, true)) {
            fixture.rpc.tradeStatus.set(SETUP_STATUS);
            fixture.rpc.abortAnswers.add(tradeCommitted());
            HeldAborts aborts = holdAbortsInTheClient(fixture.service, abortGoesOn);
            MuSigDaemonProblem record = refusedMessageCWithLongRetry();
            fixture.runKeptStep(record);
            assertThat(aborts.called().await(30, SECONDS)).isTrue();
            fixture.runKeptStep(trade.findDaemonProblem().orElseThrow());
            fixture.runKeptStep(trade.findDaemonProblem().orElseThrow());
            assertThat(trade.findDaemonProblem()).map(MuSigDaemonProblem::getAttempts)
                    .contains(record.getAttempts() + 3);

            abortGoesOn.countDown();
            // It waits behind a queued call
            fixture.service.awaitSetupReleaseCalls(Duration.ofSeconds(30));

            assertThat(aborts.calls()).hasValue(1);
            assertThatTheSetupIsKept(trade);
        } finally {
            abortGoesOn.countDown();
        }
    }

    // Before the marker nothing can commit, so the status setup ends a refused setup at once
    @Test
    void beforeTheMarkerARefusedStepFailsAtOnceWithTheStatusSetup() throws Exception {
        MuSigTrade trade = makerWaitingForMessageC();
        try (MediationFixture fixture = new MediationFixture(trade, true)) {
            fixture.rpc.tradeStatus.set(SETUP_STATUS);
            fixture.rpc.abortAnswers.add(tradeCommitted());
            List<MuSigTradeState> statesAtTheAborts = recordTheStatesAtTheAborts(fixture);

            fixture.runKeptStep(refusedMessageC());

            assertThat(trade.getTradeState()).isEqualTo(MuSigTradeState.FAILED);
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));
            fixture.service.awaitSetupReleaseCalls(Duration.ofSeconds(5));
            assertThat(statesAtTheAborts).containsExactly(MuSigTradeState.FAILED);
        }
    }

    // The app stopped between the abort and the end of the trade: its next start ends the trade
    @Test
    void atTheMarkerARestartBetweenTheAbortAndTheEndFailsTheTrade() throws Exception {
        MuSigTrade created = makerAtTheMarker();
        created.setDaemonProblem(refusedMessageC());
        MuSigTrade trade = withQueued(created, setupTradeMessageC(created));
        try (MediationFixture fixture = new MediationFixture(trade, false)) {
            fixture.rpc.tradeStatus.set(ABORTED_STATUS);
            fixture.rpc.abortAnswers.add(AbortTradeSetupResponse.newBuilder().setAlreadyAborted(true).build());

            fixture.initialize();

            assertThatTheTradeFailsWithOneReport(fixture);
            assertThat(fixture.rpc.abortedTradeIds).containsExactly(trade.getId());
        }
    }

    // A failure of the client which is not one of gRPC, as of a client which is not initialized, is no word. The next
    // pass calls again
    @Test
    void atTheMarkerAnExceptionOfTheClientIsNoWordAndTheNextPassCallsAgain() throws Exception {
        MuSigTrade trade = makerAtTheMarker();
        try (MediationFixture fixture = new MediationFixture(trade, true)) {
            fixture.rpc.tradeStatus.set(SETUP_STATUS);
            fixture.rpc.abortAnswers.add(released());
            AtomicInteger failures = failAbortsInTheClient(fixture.service, 1);

            MuSigDaemonProblem record = refusedMessageCWithLongRetry();
            fixture.runKeptStep(record);
            awaitCondition(() -> failures.get() == 0);
            fixture.service.awaitSetupReleaseCalls(Duration.ofSeconds(5));

            assertThatTheSetupIsKept(trade);
            MuSigDaemonProblem touched = trade.findDaemonProblem().orElseThrow();
            assertThat(touched.getAttempts()).isEqualTo(record.getAttempts() + 1);
            assertThat(fixture.service.findStepRetryDelay(trade.getId())).contains(LONG_RETRY);
            assertThat(fixture.rpc.abortedTradeIds).isEmpty();

            fixture.runKeptStep(touched);

            assertThatTheTradeFailsWithOneReport(fixture);
        }
    }

    // An executor which takes no task leaves the timer armed, and a later pass calls
    @Test
    void atTheMarkerARejectedAbortKeepsTheTimerAndTheNextPassCallsAgain() throws Exception {
        MuSigTrade trade = makerAtTheMarker();
        try (MediationFixture fixture = new MediationFixture(trade, true)) {
            fixture.rpc.tradeStatus.set(SETUP_STATUS);
            fixture.rpc.abortAnswers.add(released());
            Field field = MuSigTradeService.class.getDeclaredField("setupReleaseExecutor");
            field.setAccessible(true);
            Object releaseExecutor = field.get(fixture.service);
            ExecutorService rejecting = mock(ExecutorService.class);
            doThrow(new RejectedExecutionException("full")).when(rejecting).execute(any());
            field.set(fixture.service, rejecting);

            fixture.runKeptStep(refusedMessageCWithLongRetry());
            field.set(fixture.service, releaseExecutor);

            verify(rejecting).execute(any());
            assertThatTheSetupIsKept(trade);
            assertThat(fixture.service.findStepRetryDelay(trade.getId())).contains(LONG_RETRY);

            fixture.runKeptStep(trade.findDaemonProblem().orElseThrow());

            assertThatTheTradeFailsWithOneReport(fixture);
        }
    }

    // The abort can wait for the one thread of the releases, so what its pass checked is checked again before the call
    @ParameterizedTest
    @MethodSource("changesWhileAnAbortWaits")
    void atTheMarkerAWaitingAbortIsNotCalledAfter(Consumer<MediationFixture> change) throws Exception {
        MuSigTrade trade = makerAtTheMarker();
        CountDownLatch releasesGoOn = new CountDownLatch(1);
        try (MediationFixture fixture = new MediationFixture(trade, true)) {
            fixture.rpc.partialSignaturesGate.set(new CountDownLatch(0));
            fixture.rpc.tradeStatus.set(SETUP_STATUS);
            fixture.rpc.abortAnswers.add(released());
            holdTheReleases(fixture, releasesGoOn);
            fixture.runKeptStep(refusedMessageCWithLongRetry());

            change.accept(fixture);
            Optional<Duration> retryDelay = fixture.service.findStepRetryDelay(trade.getId());
            assertThat(retryDelay.isPresent()).isEqualTo(fixture.service.findProtocol(trade.getId()).isPresent());
            releasesGoOn.countDown();
            fixture.service.awaitSetupReleaseCalls(Duration.ofSeconds(5));

            assertThat(fixture.rpc.abortedTradeIds).isEmpty();
            assertThat(trade.getTradeState()).isNotEqualTo(MuSigTradeState.FAILED);
            assertThat(fixture.service.findStepRetryDelay(trade.getId())).isEqualTo(retryDelay);
            fixture.service.removeTrade(trade);
        } finally {
            releasesGoOn.countDown();
        }
    }

    private static Stream<Named<Consumer<MediationFixture>>> changesWhileAnAbortWaits() {
        return Stream.of(
                // A record which stayed does not let the abort reach a trade past its commit point
                Named.of("the commit of a copy", fixture -> {
                    try {
                        fixture.protocol().handle(queuedMessageC(fixture.trade));
                    } catch (Exception e) {
                        throw new IllegalStateException(e);
                    }
                    assertThat(fixture.trade.getCommitPosition()).isEqualTo(MuSigCommitPosition.PAST_COMMIT_POINT);
                    setProblem(fixture, refusedMessageC());
                }),
                // Its step was refused, and a run of it finds the reclaim, so the record is not the refusal any more
                Named.of("a hold of message C for a reclaim", fixture -> {
                    fixture.rpc.tradeStatus.set(reclaimStatus("RECLAIMING"));
                    try {
                        fixture.protocol().handle(queuedMessageC(fixture.trade));
                    } catch (Exception e) {
                        throw new IllegalStateException(e);
                    }
                    assertThat(fixture.trade.findDaemonProblem()).hasValueSatisfying(problem -> {
                        assertThat(problem.getReason()).isEqualTo(MusigdReason.DEPOSIT_RECLAIMING);
                        assertThat(problem.getDecision()).isEqualTo(MuSigStepDecision.RETRY);
                    });
                    assertThat(fixture.rpc.partialSignaturesCalls.get()).isZero();
                }),
                Named.of("a step in doubt", fixture -> setProblem(fixture,
                        problemOfStep("SetupTradeMessage_C", MuSigStepDecision.RECONCILE))),
                Named.of("a refused step which is retried", fixture -> setProblem(fixture, new MuSigDaemonProblem(
                        "SetupTradeMessage_C", MusigdReason.INVALID_PEER_DATA, MusigdOutcome.NOT_APPLIED_PERMANENT,
                        MuSigStepDecision.RETRY, 1, 1, 1, Optional.empty()))),
                Named.of("the removal of the trade", fixture -> fixture.service.removeTrade(fixture.trade)),
                Named.of("a halt of trading", fixture ->
                        fixture.service.getAlertService().getAuthorizedAlertDataSet().add(haltOfTrading())));
    }

    // The skipped call leaves the timer as it is and the way free for the abort of a later pass
    @Test
    void atTheMarkerAPassAfterASkippedAbortCallsAgain() throws Exception {
        MuSigTrade trade = makerAtTheMarker();
        CountDownLatch releasesGoOn = new CountDownLatch(1);
        try (MediationFixture fixture = new MediationFixture(trade, true)) {
            fixture.rpc.tradeStatus.set(SETUP_STATUS);
            fixture.rpc.abortAnswers.add(released());
            holdTheReleases(fixture, releasesGoOn);
            fixture.runKeptStep(refusedMessageCWithLongRetry());
            AuthorizedAlertData halt = haltOfTrading();
            fixture.service.getAlertService().getAuthorizedAlertDataSet().add(halt);
            releasesGoOn.countDown();
            fixture.service.awaitSetupReleaseCalls(Duration.ofSeconds(5));
            assertThat(fixture.rpc.abortedTradeIds).isEmpty();
            assertThat(fixture.service.findStepRetryDelay(trade.getId())).contains(LONG_RETRY);

            // The resume at the end of the halt runs the pass, and not the timer
            fixture.service.getAlertService().getAuthorizedAlertDataSet().remove(halt);

            assertThatTheTradeFailsWithOneReport(fixture);
        } finally {
            releasesGoOn.countDown();
        }
    }

    // The end of the trade asks for the release of its setup, which is the only call then
    @Test
    void atTheMarkerAWaitingAbortIsNotCalledAfterTheEnd() throws Exception {
        MuSigTrade trade = makerAtTheMarker();
        CountDownLatch releasesGoOn = new CountDownLatch(1);
        try (MediationFixture fixture = new MediationFixture(trade, true)) {
            fixture.rpc.tradeStatus.set(SETUP_STATUS);
            fixture.rpc.abortAnswers.add(released());
            List<MuSigTradeState> statesAtTheAborts = recordTheStatesAtTheAborts(fixture);
            holdTheReleases(fixture, releasesGoOn);
            fixture.runKeptStep(refusedMessageC());

            fixture.protocol().failAfterReconciliation("ended while the abort waited");
            releasesGoOn.countDown();

            assertThatTheTradeFailsWithOneReport(fixture);
            assertThat(statesAtTheAborts).containsExactly(MuSigTradeState.FAILED);
        } finally {
            releasesGoOn.countDown();
        }
    }

    // As the release of an ended setup, the abort waits for a daemon which is ready
    @Test
    void atTheMarkerAWaitingAbortIsNotCalledOnceTheDaemonIsNotReady() throws Exception {
        boolean wasDevMode = DevMode.isDevMode();
        DevMode.setDevMode(false);
        CountDownLatch releasesGoOn = new CountDownLatch(1);
        try {
            MuSigTrade trade = makerAtTheMarker();
            try (MediationFixture fixture = new MediationFixture(trade, true)) {
                fixture.rpc.tradeStatus.set(SETUP_STATUS);
                fixture.rpc.abortAnswers.add(released());
                holdTheReleases(fixture, releasesGoOn);
                fixture.runKeptStep(refusedMessageCWithLongRetry());

                fixture.daemonTradesAllowed.set(false);
                MuSigDaemonInfoProvider provider = fixture.service.getMuSigDaemonInfoProvider();
                provider.stop();
                provider.start();
                awaitCondition(() -> provider.findDaemonInfo().filter(MuSigDaemonInfo::isReadyForTrades).isEmpty());
                releasesGoOn.countDown();
                fixture.service.awaitSetupReleaseCalls(Duration.ofSeconds(5));

                assertThat(fixture.rpc.abortedTradeIds).isEmpty();
                assertThatTheSetupIsKept(trade);
                assertThat(fixture.service.findStepRetryDelay(trade.getId())).contains(LONG_RETRY);
            }
        } finally {
            releasesGoOn.countDown();
            DevMode.setDevMode(wasDevMode);
        }
    }

    // The check right before the call does not wait for the step in flight, as musigd orders the abort behind the call
    // of the copy. A wait would hold the one thread of the releases for as long as that call runs
    @Test
    void atTheMarkerTheAbortDoesNotWaitForTheCopyInFlight() throws Exception {
        MuSigTrade trade = makerAtTheMarker();
        CountDownLatch releasesGoOn = new CountDownLatch(1);
        CountDownLatch signDepositTxAnswer = new CountDownLatch(1);
        try (MediationFixture fixture = new MediationFixture(trade, true)) {
            fixture.enableConcurrentProcessing(4);
            fixture.rpc.partialSignaturesGate.set(new CountDownLatch(0));
            fixture.rpc.tradeStatus.set(SETUP_STATUS);
            fixture.rpc.signDepositTxGate.set(signDepositTxAnswer);
            commitBehindTheAbort(fixture);
            holdTheReleases(fixture, releasesGoOn);
            fixture.runKeptStep(refusedMessageC());
            MuSigProtocol protocol = fixture.protocol();
            bisq.trade.mu_sig.messages.network.SetupTradeMessage_C copy = queuedMessageC(trade);
            Future<?> step = fixture.caller.submit(() -> protocol.handle(copy));
            awaitCondition(fixture.rpc.signDepositTxInFlight::get);

            releasesGoOn.countDown();

            awaitCondition(() -> fixture.rpc.abortedTradeIds.size() == 1);
            assertThat(fixture.rpc.signDepositTxInFlight).isTrue();
            signDepositTxAnswer.countDown();
            step.get(5, SECONDS);
            assertThat(trade.getTradeState())
                    .isEqualTo(MuSigTradeState.MAKER_CREATED_PARTIAL_SIGNATURES_AND_SIGNED_DEPOSIT_TX);
            assertThatTheTradeGoesOnWithoutAnotherAbort(fixture);
        } finally {
            releasesGoOn.countDown();
            signDepositTxAnswer.countDown();
        }
    }

    // Occupies the one thread of the releases
    private static void holdTheReleases(MediationFixture fixture, CountDownLatch goOn) throws Exception {
        Field field = MuSigTradeService.class.getDeclaredField("setupReleaseExecutor");
        field.setAccessible(true);
        ((ExecutorService) field.get(fixture.service)).execute(() -> awaitInTheDaemon(goOn));
    }

    private static void setProblem(MediationFixture fixture, MuSigDaemonProblem problem) {
        synchronized (fixture.protocol()) {
            fixture.trade.setDaemonProblem(problem);
        }
    }

    // A call which is in progress when the halt begins keeps its word, as the end of an expired setup in a halt
    @Test
    void atTheMarkerAnAbortWhichBeganBeforeAHaltStillEndsTheTrade() throws Exception {
        MuSigTrade trade = makerAtTheMarker();
        try (MediationFixture fixture = new MediationFixture(trade, true)) {
            fixture.rpc.tradeStatus.set(SETUP_STATUS);
            fixture.rpc.abortAnswers.add(released());
            fixture.rpc.atAbort.set(() ->
                    fixture.service.getAlertService().getAuthorizedAlertDataSet().add(haltOfTrading()));

            fixture.runKeptStep(refusedMessageC());

            assertThatTheTradeFailsWithOneReport(fixture);
        }
    }

    // The end of the halt resumes the trade, and its timer waits 60 s (step-failures.md rule 10)
    @Test
    void atTheMarkerNoAbortIsCalledDuringAHalt() throws Exception {
        MuSigTrade trade = makerAtTheMarker();
        try (MediationFixture fixture = new MediationFixture(trade, true)) {
            fixture.rpc.tradeStatus.set(SETUP_STATUS);
            fixture.rpc.abortAnswers.add(released());
            fixture.service.getAlertService().getAuthorizedAlertDataSet().add(haltOfTrading());
            MuSigDaemonProblem record = refusedMessageC();

            fixture.runKeptStep(record);
            fixture.service.awaitSetupReleaseCalls(Duration.ofSeconds(5));

            assertThat(fixture.rpc.abortedTradeIds).isEmpty();
            assertThat(trade.findDaemonProblem()).contains(record);
            assertThat(fixture.service.findStepRetryDelay(trade.getId())).contains(Duration.ofSeconds(60));
            fixture.service.removeTrade(trade);
        }
    }

    // The trade waits for the resume which a ready daemon gets (step-failures.md rule 15)
    @Test
    void atTheMarkerNoAbortIsCalledWhileTheDaemonIsNotReady() throws Exception {
        MuSigTrade trade = makerAtTheMarker();
        try (MediationFixture fixture = new MediationFixture(trade, true, false)) {
            fixture.rpc.tradeStatus.set(SETUP_STATUS);
            fixture.rpc.abortAnswers.add(released());
            MuSigDaemonProblem record = refusedMessageC();

            fixture.runKeptStep(record);
            fixture.service.awaitSetupReleaseCalls(Duration.ofSeconds(5));

            assertThat(fixture.rpc.abortedTradeIds).isEmpty();
            assertThat(trade.findDaemonProblem()).contains(record);
        }
    }

    private static final TradeStatus SETUP_STATUS = TradeStatus.newBuilder().setStatus("setup").build();
    private static final TradeStatus ABORTED_STATUS = TradeStatus.newBuilder().setStatus("aborted").build();
    private static final TradeStatus LIVE_STATUS =
            TradeStatus.newBuilder().setStatus("live").setState("Deposit").build();
    // The delay after 7 attempts, the first one which is capped; after 6 it is 32 s
    private static final Duration LONG_RETRY = Duration.ofSeconds(60);
    private static final Runnable NOTHING = () -> {
    };

    // musigd refuses the first message, the answer of the copy is lost, and the call of the copy commits before the
    // next call of the trade is served, a SignDepositTx or an abort
    private static void refuseTheFirstAndLoseTheAnswerOfTheCopy(MediationFixture fixture) {
        fixture.rpc.partialSignaturesGate.set(new CountDownLatch(0));
        fixture.rpc.tradeStatus.set(SETUP_STATUS);
        fixture.rpc.signDepositTxFailures.addAll(List.of(MusigdTestFailures.permanent(),
                MusigdTestFailures.maybeApplied(), conflictingReplay(), conflictingReplay(), conflictingReplay()));
        fixture.rpc.beforeSignDepositTx.addAll(List.of(NOTHING, NOTHING,
                () -> fixture.rpc.tradeStatus.set(LIVE_STATUS)));
        commitBehindTheAbort(fixture);
    }

    // The abort waits behind the call of the copy, so musigd refuses it and reports the trade as live
    private static void commitBehindTheAbort(MediationFixture fixture) {
        fixture.rpc.abortAnswers.add(tradeCommitted());
        fixture.rpc.atAbort.set(() -> fixture.rpc.tradeStatus.set(LIVE_STATUS));
    }

    private static StatusRuntimeException tradeCommitted() {
        return MusigdTestFailures.failure(Status.Code.FAILED_PRECONDITION, Reason.REASON_TRADE_COMMITTED,
                Outcome.OUTCOME_NOT_APPLIED_PERMANENT);
    }

    private static StatusRuntimeException conflictingReplay() {
        return MusigdTestFailures.failure(Status.Code.FAILED_PRECONDITION, Reason.REASON_CONFLICTING_REPLAY,
                Outcome.OUTCOME_NOT_APPLIED_PERMANENT);
    }

    private static bisq.trade.mu_sig.messages.network.SetupTradeMessage_C copyOf(
            bisq.trade.mu_sig.messages.network.SetupTradeMessage_C message) {
        return new bisq.trade.mu_sig.messages.network.SetupTradeMessage_C("copy", message.getTradeId(),
                message.getProtocolVersion(), message.getSender(), message.getReceiver(), message.getNonceShares(),
                message.getPartialSignatures());
    }

    // The message C of the marker, which the write-ahead put into the queue and the network delivers again
    private static bisq.trade.mu_sig.messages.network.SetupTradeMessage_C queuedMessageC(MuSigTrade trade)
            throws Exception {
        bisq.trade.mu_sig.messages.network.SetupTradeMessage_C messageC = setupTradeMessageC(trade);
        Field field = FsmModel.class.getDeclaredField("eventQueue");
        field.setAccessible(true);
        @SuppressWarnings("unchecked")
        Set<Event> eventQueue = (Set<Event>) field.get(trade);
        eventQueue.add(messageC);
        return messageC;
    }

    private static MuSigDaemonProblem refusedMessageC() {
        return refusedMessageC(System.currentTimeMillis());
    }

    private static MuSigDaemonProblem refusedMessageC(long date) {
        return refusedStep("SetupTradeMessage_C", date);
    }

    // A pass of it arms its timer with LONG_RETRY, so no pass of the timer comes between the checks of a test
    private static MuSigDaemonProblem refusedMessageCWithLongRetry() {
        return refusedMessageCWithLongRetry(System.currentTimeMillis());
    }

    private static MuSigDaemonProblem refusedMessageCWithLongRetry(long date) {
        return refusedStep("SetupTradeMessage_C", date, 6);
    }

    private static MuSigDaemonProblem refusedStep(String step, long date) {
        return refusedStep(step, date, 1);
    }

    private static MuSigDaemonProblem refusedStep(String step, long date, int attempts) {
        return new MuSigDaemonProblem(step, MusigdReason.INVALID_PEER_DATA, MusigdOutcome.NOT_APPLIED_PERMANENT,
                MuSigStepDecision.RECONCILE, attempts, date, date, Optional.empty());
    }

    private static void runKeptStepAndAwaitItsAbort(MediationFixture fixture, MuSigDaemonProblem problem)
            throws Exception {
        int calls = fixture.rpc.abortedTradeIds.size();
        fixture.runKeptStep(problem);
        awaitCondition(() -> fixture.rpc.abortedTradeIds.size() > calls);
        fixture.service.awaitSetupReleaseCalls(Duration.ofSeconds(5));
        fixture.service.awaitTradeTasks(Duration.ofSeconds(5));
    }

    private static List<MuSigTradeState> recordTheStatesAtTheAborts(MediationFixture fixture) {
        List<MuSigTradeState> states = new CopyOnWriteArrayList<>();
        fixture.rpc.atAbort.set(() -> states.add(fixture.trade.getTradeState()));
        return states;
    }

    private static void assertThatTheSetupIsKept(MuSigTrade trade) {
        assertThat(trade.getTradeState()).isEqualTo(trade.isTaker()
                ? MuSigTradeState.TAKER_CREATED_NONCE_SHARES_AND_PARTIAL_SIGNATURES
                : MuSigTradeState.MAKER_INITIALIZED_TRADE_AND_CREATED_NONCE_SHARES);
    }

    // Awaited, as the trade has no timer while the pass of a fired one runs
    private static void awaitStepRetry(MediationFixture fixture, MuSigTrade trade) throws InterruptedException {
        awaitCondition(() -> fixture.service.hasStepRetry(trade.getId()));
    }

    // The timer may ask again before the end; after the end only the release calls
    private static void assertThatOneAbortFollowedTheEnd(List<MuSigTradeState> statesAtTheAborts) {
        assertThat(statesAtTheAborts).hasSizeGreaterThanOrEqualTo(2).endsWith(MuSigTradeState.FAILED);
        assertThat(statesAtTheAborts.subList(0, statesAtTheAborts.size() - 1))
                .containsOnly(MuSigTradeState.MAKER_INITIALIZED_TRADE_AND_CREATED_NONCE_SHARES);
    }

    private static void assertThatTheTradeIsInTheAlert(MediationFixture fixture) throws Exception {
        MuSigTrade trade = fixture.trade;
        awaitCondition(() -> trade.getTradeState() == MuSigTradeState.FAILED
                || trade.findDaemonProblem()
                .filter(problem -> problem.getDecision() == MuSigStepDecision.ALERT)
                .isPresent(), Duration.ofSeconds(20));
        assertThat(trade.getTradeState()).isNotEqualTo(MuSigTradeState.FAILED);
        assertThat(fixture.service.hasStepRetry(trade.getId())).isFalse();
        verify(fixture.networkService, never()).confidentialSend(isA(MuSigReportErrorMessage.class), any(), any());
    }

    private static void assertThatTheTradeEndsInTheAlert(MediationFixture fixture) throws Exception {
        assertThatTheTradeIsInTheAlert(fixture);
        fixture.service.removeTrade(fixture.trade);
    }

    private static void assertThatTheTradeFailsWithOneReport(MediationFixture fixture) throws Exception {
        MuSigTrade trade = fixture.trade;
        awaitCondition(() -> trade.getTradeState() == MuSigTradeState.FAILED, Duration.ofSeconds(10));
        fixture.service.awaitTradeTasks(Duration.ofSeconds(5));
        fixture.service.awaitSetupReleaseCalls(Duration.ofSeconds(5));
        fixture.service.awaitTradeTasks(Duration.ofSeconds(5));
        assertThat(fixture.service.hasStepRetry(trade.getId())).isFalse();
        verify(fixture.networkService, times(1)).confidentialSend(isA(MuSigReportErrorMessage.class), any(), any());
    }

    private static void assertThatTheTradeGoesOnWithoutAnotherAbort(MediationFixture fixture) throws Exception {
        MuSigTrade trade = fixture.trade;
        assertThat(trade.getCommitPosition()).isEqualTo(MuSigCommitPosition.PAST_COMMIT_POINT);
        assertThat(trade.findDaemonProblem()).isEmpty();
        // The timer of the pass finds no kept step
        awaitCondition(() -> !fixture.service.hasStepRetry(trade.getId()));
        fixture.service.awaitTradeTasks(Duration.ofSeconds(5));
        assertThat(fixture.rpc.abortedTradeIds).hasSize(1);
        verify(fixture.networkService, never()).confidentialSend(isA(MuSigReportErrorMessage.class), any(), any());
    }

    // Fails the given number of AbortTradeSetup calls in the client, and gives the number which is left
    private static AtomicInteger failAbortsInTheClient(MuSigTradeService service, int calls) throws Exception {
        AtomicInteger left = new AtomicInteger(calls);
        beforeAbortsInTheClient(service, () -> {
            if (left.getAndUpdate(value -> Math.max(0, value - 1)) > 0) {
                throw new IllegalStateException("The client is not initialized");
            }
        });
        return left;
    }

    // Holds the AbortTradeSetup calls in the client, where no deadline ends them
    private static HeldAborts holdAbortsInTheClient(MuSigTradeService service, CountDownLatch goOn) throws Exception {
        HeldAborts aborts = new HeldAborts(new AtomicInteger(), new CountDownLatch(1));
        beforeAbortsInTheClient(service, () -> {
            aborts.calls().incrementAndGet();
            aborts.called().countDown();
            awaitInTheDaemon(goOn);
        });
        return aborts;
    }

    private record HeldAborts(AtomicInteger calls, CountDownLatch called) {
    }

    private static void beforeAbortsInTheClient(MuSigTradeService service, Runnable task) throws Exception {
        Field field = MusigGrpcClient.class.getDeclaredField("blockingStub");
        field.setAccessible(true);
        MusigGrpc.MusigBlockingStub stub = service.getMusigGrpcClient().getBlockingStub();
        field.set(service.getMusigGrpcClient(), stub.withInterceptors(new ClientInterceptor() {
            @Override
            public <Q, R> ClientCall<Q, R> interceptCall(MethodDescriptor<Q, R> method,
                                                        CallOptions options,
                                                        Channel next) {
                if (MuSigSetupRelease.RPC_NAME.equals(method.getBareMethodName())) {
                    task.run();
                }
                return next.newCall(method, options);
            }
        }));
    }

    private static void awaitInTheDaemon(CountDownLatch latch) {
        try {
            latch.await(60, SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static void awaitInTheDaemon(java.util.function.BooleanSupplier condition) {
        try {
            awaitCondition(condition);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    // A maker whose step of message C wrote the write-ahead marker
    private static MuSigTrade makerAtTheMarker() throws Exception {
        MuSigTrade trade = makerWaitingForMessageC();
        trade.markDepositSigningStarted(System.currentTimeMillis());
        return trade;
    }

    // A seller as taker which answered message B and waits for the maker's message D
    private static MuSigTrade takerWaitingForMessageD() throws Exception {
        return takerWaitingForMessageD(false);
    }

    private static MuSigTrade takerWaitingForMessageD(boolean isBuyer) throws Exception {
        return withTakersAccountPayload(createMediatedTrade(isBuyer, true,
                MuSigTradeState.TAKER_CREATED_NONCE_SHARES_AND_PARTIAL_SIGNATURES, Optional.empty(),
                System.currentTimeMillis()));
    }

    // A seller as taker which signed the DepositTx and has not published it
    private static MuSigTrade takerWithSignedDepositTx(long takeOfferDate) throws Exception {
        MuSigTrade trade = withTakersAccountPayload(createMediatedTrade(false, true,
                MuSigTradeState.TAKER_SIGNED_DEPOSIT_TX, Optional.empty(), takeOfferDate));
        trade.setDepositTxId(EXPLORER_DEPOSIT_TX_ID);
        trade.getMyself().setMyDepositPsbt(new DepositPsbt(MuSigTestPsbts.psbt()));
        trade.getPeer().setMyDepositPsbt(new DepositPsbt(MuSigTestPsbts.psbtOfOtherSigner()));
        trade.markDepositSigningStarted(System.currentTimeMillis());
        return trade;
    }

    private static MuSigTrade withTakersAccountPayload(MuSigTrade trade) {
        // The account data which the publish sends to the maker
        trade.getTaker().setAccountPayload(new NationalBankAccountPayload("taker-account", "DE", "EUR",
                Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty(), "DE901",
                Optional.empty(), Optional.empty()));
        return trade;
    }

    private static bisq.trade.mu_sig.messages.network.SetupTradeMessage_D setupTradeMessageD(MuSigTrade trade,
                                                                                            String messageId)
            throws Exception {
        return setupTradeMessageD(trade, messageId, MuSigProtocol.VERSION);
    }

    // A buyer as maker sends its signatures without the Swap Tx fields, as a buyer as taker in message C
    private static bisq.trade.mu_sig.messages.network.SetupTradeMessage_D setupTradeMessageD(MuSigTrade trade,
                                                                                            String messageId,
                                                                                            String version)
            throws Exception {
        return new bisq.trade.mu_sig.messages.network.SetupTradeMessage_D(messageId,
                trade.getId(),
                version,
                trade.getPeer().getNetworkId(),
                trade.getMyself().getNetworkId(),
                setupTradeMessageC(trade, version).getPartialSignatures(),
                MuSigTestPsbts.psbtOfOtherSigner());
    }

    // A maker which answered message A and waits for the taker's message C
    private static MuSigTrade makerWaitingForMessageC() throws Exception {
        return makerWaitingForMessageC(false);
    }

    private static MuSigTrade makerWaitingForMessageC(boolean isBuyer) throws Exception {
        MuSigTrade trade = createMediatedTrade(isBuyer, false,
                MuSigTradeState.MAKER_INITIALIZED_TRADE_AND_CREATED_NONCE_SHARES, Optional.empty(),
                System.currentTimeMillis(), MuSigTestTrades.SNAPSHOT.getHeight(), MuSigTestTrades.SNAPSHOT.getHash());
        trade.getMyself().setMyNonceSharesMessage(
                bisq.trade.mu_sig.messages.grpc.NonceSharesMessage.fromProto(testNonceShares()));
        trade.setBurningmanSnapshot(MuSigTestTrades.SNAPSHOT);
        return trade;
    }

    private static MuSigReportErrorMessage peersReport(MuSigTrade trade) {
        return new MuSigReportErrorMessage("peer-error", trade.getId(), MuSigProtocol.VERSION,
                trade.getPeer().getNetworkId(), trade.getMyself().getNetworkId(), "error", "",
                TradeProtocolFailure.UNKNOWN);
    }

    // A buyer (taker) sends its signatures without the Swap Tx fields, a seller with them
    private static bisq.trade.mu_sig.messages.network.SetupTradeMessage_C setupTradeMessageC(MuSigTrade trade)
            throws Exception {
        return setupTradeMessageC(trade, MuSigProtocol.VERSION);
    }

    private static bisq.trade.mu_sig.messages.network.SetupTradeMessage_C setupTradeMessageC(MuSigTrade trade,
                                                                                            String version)
            throws Exception {
        return setupTradeMessageC(trade, "message-c", version);
    }

    private static bisq.trade.mu_sig.messages.network.SetupTradeMessage_C setupTradeMessageC(MuSigTrade trade,
                                                                                            String messageId,
                                                                                            String version)
            throws Exception {
        ByteString scalar = ByteString.copyFrom(MuSigTestKeys.scalar(1));
        bisq.trade.protobuf.PartialSignatures.Builder partialSignatures =
                bisq.trade.protobuf.PartialSignatures.newBuilder()
                        .setPeersWarningTxBuyerInputPartialSignature(scalar)
                        .setPeersWarningTxSellerInputPartialSignature(scalar)
                        .setPeersRedirectTxInputPartialSignature(scalar)
                        .setPeersClaimTxInputPartialSignature(scalar);
        if (trade.isBuyer()) {
            partialSignatures.setSwapTxInputPartialSignature(scalar)
                    .setSwapTxInputSighash(ByteString.copyFrom(MuSigTestKeys.hash(1)))
                    .setSwapTxOutputsHash(ByteString.copyFrom(MuSigTestKeys.hash(2)));
        }
        return new bisq.trade.mu_sig.messages.network.SetupTradeMessage_C(messageId,
                trade.getId(),
                version,
                trade.getPeer().getNetworkId(),
                trade.getMyself().getNetworkId(),
                bisq.trade.mu_sig.messages.network.mu_sig_data.NonceShares.from(
                        bisq.trade.mu_sig.messages.grpc.NonceSharesMessage.fromProto(testNonceShares())),
                bisq.trade.mu_sig.messages.network.mu_sig_data.PartialSignatures.fromProto(partialSignatures.build()));
    }

    private static bisq.trade.protobuf.NonceSharesMessage testNonceShares() {
        ByteString nonce = ByteString.copyFrom(MuSigTestKeys.pubNonce());
        return bisq.trade.protobuf.NonceSharesMessage.newBuilder()
                .setWarningTxFeeBumpAddress(MuSigTestKeys.ADDRESS)
                .setRedirectTxFeeBumpAddress(MuSigTestKeys.ADDRESS)
                .setClaimTxPayoutAddress(MuSigTestKeys.ADDRESS)
                .setHalfDepositPsbt(ByteString.copyFrom(MuSigTestPsbts.psbt()))
                .setRedirectionAmountMsat(25_000_000)
                .setSwapTxInputNonceShare(nonce)
                .setBuyersWarningTxBuyerInputNonceShare(nonce)
                .setBuyersWarningTxSellerInputNonceShare(nonce)
                .setSellersWarningTxBuyerInputNonceShare(nonce)
                .setSellersWarningTxSellerInputNonceShare(nonce)
                .setBuyersRedirectTxInputNonceShare(nonce)
                .setSellersRedirectTxInputNonceShare(nonce)
                .setBuyersClaimTxInputNonceShare(nonce)
                .setSellersClaimTxInputNonceShare(nonce)
                .build();
    }

    // A failed trade as a store holds it, with its failure and optionally the write-ahead marker
    private static MuSigTrade storedFailedTrade(TradeProtocolFailure failure, boolean isMarkerWritten)
            throws Exception {
        MuSigTrade trade = createMediatedTrade(true, MuSigTradeState.MAKER_INITIALIZED_TRADE_AND_CREATED_NONCE_SHARES);
        if (isMarkerWritten) {
            trade.markDepositSigningStarted(System.currentTimeMillis());
        }
        return MuSigTrade.fromProto(trade.toProto(false).toBuilder()
                .setState(MuSigTradeState.FAILED.name())
                .setTradeProtocolFailure(failure.toProtoEnum())
                .build());
    }

    private static AbortTradeSetupResponse released() {
        return AbortTradeSetupResponse.newBuilder().addReleasedCoins("00".repeat(32) + ":0").build();
    }

    // Occupies every worker until the release and fills the queue of the executor, so that it rejects the next task
    private static void fillExecutor(ThreadPoolExecutor executor, CountDownLatch release) throws InterruptedException {
        int workers = executor.getMaximumPoolSize();
        CountDownLatch running = new CountDownLatch(workers);
        for (int i = 0; i < workers; i++) {
            executor.execute(() -> {
                running.countDown();
                try {
                    release.await(10, SECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            });
        }
        assertThat(running.await(5, SECONDS)).isTrue();
        while (executor.getQueue().remainingCapacity() > 0) {
            executor.execute(() -> {
            });
        }
    }

    private static long expiredTakeOfferDate() {
        return System.currentTimeMillis() - MuSigStepFailurePolicy.SETUP_TTL.toMillis() - 1000;
    }

    // The kept step of a committed trade runs at its retry also while the wallet syncs (step-failures.md rule 16)
    @Test
    void aKeptStepOfACommittedTradeRunsWhileTheWalletSyncs() throws Exception {
        try (MediationFixture fixture = new MediationFixture(true, MuSigTradeState.DEPOSIT_TX_CONFIRMED)) {
            fixture.rpc.tradeStatus.set(TradeStatus.newBuilder().setStatus("live").setState("Deposit").build());
            MuSigDaemonProblem problem = problemOfStep("PaymentInitiatedEvent", MuSigStepDecision.RECONCILE);
            fixture.service.onWalletSyncedChanged(false, true);

            fixture.runKeptStep(problem);

            assertThat(fixture.rpc.tradeStatusCalls.get()).isEqualTo(1);
            assertThat(fixture.trade.getTradeState()).isEqualTo(MuSigTradeState.DEPOSIT_TX_CONFIRMED);
        }
    }

    // The peer's PSBT arrived while the buyer as maker waited for the confirmation of the DepositTx. That state has
    // no transition for it, so it waited in the queue; DEPOSIT_TX_CONFIRMED has one. The tables confirm both, as the
    // startup tests show the startup replay only with a message which really waited
    private static MuSigTrade withQueuedPeerPsbtWhichWaitedForTheConfirmation() throws Exception {
        MuSigTrade trade = createMediatedTrade(true, MuSigTradeState.DEPOSIT_TX_CONFIRMED);
        TradeProtocolTables.Table table = TradeProtocolTables.muSig(MuSigBuyerAsMakerProtocol.class);
        assertThat(table.hasTransitionFrom(MuSigTradeState.MAKER_RECEIVED_ACCOUNT_PAYLOAD_AND_DEPOSIT_TX,
                MuSigCustomPayoutPsbtMessage.class)).isFalse();
        assertThat(table.hasTransitionFrom(MuSigTradeState.DEPOSIT_TX_CONFIRMED, MuSigCustomPayoutPsbtMessage.class))
                .isTrue();
        assertThat(trade.getPeer().getCustomPayoutData()).isEmpty();
        return MuSigTrade.fromProto(trade.toProto(false).toBuilder()
                .addQueuedTradeMessages(createPsbtMessage(trade).toValueProto(false))
                .build());
    }

    // The error report of the peer has a transition from every open state, so it never waits. The tests which use it
    // only need a sign that the resume ran
    private static MuSigTrade withQueuedErrorReportOfPeer(MuSigTrade trade) throws Exception {
        MuSigReportErrorMessage report = new MuSigReportErrorMessage("peer-error", trade.getId(),
                MuSigProtocol.VERSION, trade.getPeer().getNetworkId(), trade.getMyself().getNetworkId(),
                "error", "", TradeProtocolFailure.UNKNOWN);
        return MuSigTrade.fromProto(trade.toProto(false).toBuilder()
                .addQueuedTradeMessages(report.toValueProto(false))
                .build());
    }

    // warning-path.md rule 21: under a halt or a required newer version the own Warning Tx is not started (ADR-0008
    // D6). The trade service refuses before it fires any event
    @Test
    void aHaltOrARequiredVersionRefusesTheOwnWarningTxBeforeAnyStep() throws Exception {
        for (AuthorizedAlertData restriction : List.of(haltOfTrading(), minimumVersionForTrading())) {
            try (MediationFixture fixture = new MediationFixture(true)) {
                makeTheOwnWarningTxEligible(fixture.trade);
                fixture.service.getAlertService().getAuthorizedAlertDataSet().add(restriction);

                assertThatThrownBy(() -> fixture.service.publishOwnWarningTx(fixture.trade))
                        .isInstanceOf(TradeRestrictedException.class);

                fixture.finishProcessing();
                assertThat(fixture.trade.getTradeState()).isEqualTo(MuSigTradeState.DEPOSIT_TX_CONFIRMED);
                assertThat(fixture.trade.ownWarningTxOutcomeObservable().get())
                        .isEqualTo(MuSigOwnWarningTxOutcome.NONE);
                assertThat(fixture.rpc.publishWarningTxCalls.get()).isZero();
            }
        }
    }

    // The trade service checks the rule of the screen again under the monitor: a trade whose deposit snapshot is
    // missing gets a refusal without a step and without a daemon call
    @Test
    void anIneligibleOwnWarningTxIsRefusedWithoutAStep() throws Exception {
        try (MediationFixture fixture = new MediationFixture(true)) {
            fixture.service.publishOwnWarningTx(fixture.trade);
            fixture.finishProcessing();

            assertThat(fixture.trade.getTradeState()).isEqualTo(MuSigTradeState.DEPOSIT_TX_CONFIRMED);
            assertThat(fixture.trade.ownWarningTxOutcomeObservable().get())
                    .isEqualTo(new MuSigOwnWarningTxOutcome(MuSigOwnWarningTxOutcome.Status.REFUSED, Optional.empty()));
            assertThat(fixture.trade.getEventQueue()).isEmpty();
            assertThat(fixture.rpc.publishWarningTxCalls.get()).isZero();
        }
    }

    // A request posts the own Warning Tx through the step; a second click after it posts nothing new and keeps the
    // outcome
    @Test
    void aSecondRequestOfThePostedWarningTxCallsNoDaemon() throws Exception {
        try (MediationFixture fixture = new MediationFixture(true)) {
            makeTheOwnWarningTxEligible(fixture.trade);

            fixture.service.publishOwnWarningTx(fixture.trade);
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));
            assertThat(fixture.trade.getTradeState()).isEqualTo(MuSigTradeState.OWN_WARNING_TX_POSTED);
            assertThat(fixture.trade.ownWarningTxOutcomeObservable().get())
                    .isEqualTo(MuSigOwnWarningTxOutcome.POSTED);

            fixture.service.publishOwnWarningTx(fixture.trade);
            fixture.finishProcessing();

            assertThat(fixture.rpc.publishWarningTxCalls.get()).isEqualTo(1);
            assertThat(fixture.trade.ownWarningTxOutcomeObservable().get())
                    .isEqualTo(MuSigOwnWarningTxOutcome.POSTED);
        }
    }

    // The own Warning txid of the setup and a regtest snapshot at the first tip of the Warning Tx (W 5)
    private static void makeTheOwnWarningTxEligible(MuSigTrade trade) {
        String other = "bb".repeat(32);
        String own = MuSigPsbtUnsignedTx.txIdOfTransaction(PendingRpcService.WARNING_TX);
        ContractualTxIds txIds = new ContractualTxIds("aa".repeat(32), trade.isBuyer() ? own : other,
                trade.isBuyer() ? other : own, other, other);
        trade.getMyself().setMyPartialSignaturesMessage(new PartialSignaturesMessage(new byte[32], new byte[32],
                new byte[32], new byte[32], Optional.empty(), Optional.empty(), Optional.empty(), Optional.of(txIds)));
        trade.setDepositTxStatus(new MuSigDepositTxStatus("aa".repeat(32), 5, 104));
    }

    private static AuthorizedAlertData banOfAccountData(String bannedAccountData) {
        return new AuthorizedAlertData("ban-" + Math.abs(bannedAccountData.hashCode()),
                System.currentTimeMillis(),
                AlertType.BANNED_ACCOUNT_DATA,
                Optional.empty(),
                Optional.empty(),
                false,
                false,
                Optional.empty(),
                Optional.empty(),
                "1".repeat(40),
                false,
                Optional.of(bannedAccountData),
                AppType.DESKTOP);
    }

    // The daemon's chain view with the DepositTx in the tip block (one confirmation), on the regtest of the test daemon:
    // DEADLINE_NEAR, which needs no acknowledgement (seller-release-cutoff.md)
    private static void showTheDepositConfirmedOnRegtest(MuSigTrade trade) {
        showTheDepositOnRegtest(trade, 100);
    }

    // The DepositTx in block 100, seen at the tip
    private static void showTheDepositOnRegtest(MuSigTrade trade, int tip) {
        trade.setDepositTxStatus(new MuSigDepositTxStatus("ab".repeat(32), tip - 99, tip));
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

    // The minimum version is above the version of every node, so the node of the test is restricted
    private static AuthorizedAlertData minimumVersionForTrading() {
        return minimumVersionForTrading("99.0.0");
    }

    private static AuthorizedAlertData minimumVersionForTrading(String minVersion) {
        return new AuthorizedAlertData("alertId",
                System.currentTimeMillis(),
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

    @Test
    void earlyDisputeAndSettlementMessagesAreReplayedAfterProtocolRegistration() throws Exception {
        MuSigTrade trade = createMediatedTrade(true, MuSigTradeState.DEPOSIT_TX_CONFIRMED);
        trade.getTradeDispute().setDisputeState(MuSigDisputeState.MEDIATION_RE_OPENED);
        try (MediationFixture fixture = new MediationFixture(trade, false)) {
            fixture.addChannel();
            fixture.service.onMessage(createPsbtMessage(trade));
            fixture.service.onMessage(createRejectionMessage(trade));
            fixture.service.onMessage(createMediationMessage(trade, MediationCaseState.CLOSED));
            assertThat(trade.getPeer().isMediationResultRejected()).isFalse();

            fixture.service.initialize().get(5, SECONDS);
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));

            assertThat(trade.getTradeDispute().getDisputeState()).isEqualTo(MuSigDisputeState.MEDIATION_CLOSED);
            assertThat(trade.getPeer().isMediationResultRejected()).isTrue();
            assertThat(trade.getPeer().getCustomPayoutData()).isEmpty();
            assertThat(fixture.service.getMuSigMediationCustomPayoutService()
                    .getPendingMessagesInReplayOrder(trade.getId())).isEmpty();
        }
    }

    @Test
    void messageRacingWithProtocolRegistrationIsNotLost() throws Exception {
        try (MediationFixture fixture = new MediationFixture(
                createMediatedTrade(true, MuSigTradeState.DEPOSIT_TX_CONFIRMED), false)) {
            CompletableFuture<Boolean> initialization;
            Future<?> delivery;
            synchronized (fixture.service.getPendingMessagesLock()) {
                initialization = CompletableFuture.supplyAsync(() -> fixture.service.initialize().join());
                delivery = fixture.caller.submit(() -> fixture.service.onMessage(createRejectionMessage(fixture.trade)));
                awaitMonitorWaiters(fixture.service.getPendingMessagesLock(), 2);
            }
            initialization.get(5, SECONDS);
            delivery.get(5, SECONDS);
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));

            assertThat(fixture.trade.getPeer().isMediationResultRejected()).isTrue();
            assertThat(fixture.service.getMuSigMediationCustomPayoutService()
                    .getPendingMessagesInReplayOrder(fixture.trade.getId())).isEmpty();
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void earlierBufferedRejectionIsProcessedBeforeNewSettlementInputs(boolean acceptLocally) throws Exception {
        try (MediationFixture fixture = new MediationFixture(true)) {
            synchronized (fixture.service.getTradeProtocolById().get(fixture.trade.getId())) {
                fixture.service.getMuSigMediationCustomPayoutService().addPendingMessage(createRejectionMessage(fixture.trade));
            }

            if (acceptLocally) {
                fixture.service.acceptMediationResult(fixture.trade);
            } else {
                fixture.service.onMessage(createPsbtMessage(fixture.trade));
            }
            fixture.finishProcessing();

            assertThat(fixture.trade.getPeer().isMediationResultRejected()).isTrue();
            assertThat(fixture.trade.getPeer().getCustomPayoutData()).isEmpty();
            assertThat(fixture.trade.getMyself().getCustomPayoutData()).isEmpty();
            assertThat(fixture.rpc.signing).isNotDone();
        }
    }

    @Test
    void channelCreationReplaysTheResultAndFinalizesAPendingPeerPsbt() throws Exception {
        MuSigTrade trade = createMediatedTrade(true, MuSigTradeState.CUSTOM_PAYOUT_SIGNED);
        MuSigMediationStateChangeMessage result = createMediationMessage(trade, MediationCaseState.CLOSED);
        MuSigCustomPayoutPsbtMessage psbt = createPsbtMessage(trade);
        trade.getMyself().setMyCustomPayoutPsbt(new CustomPayoutPsbt(MuSigTestPsbts.psbt(), CUSTOM_PAYOUT_TX_ID, 119_900, 79_900));
        bisq.trade.protobuf.Trade.Builder builder = trade.toProto(false).toBuilder();
        builder.getMuSigTradeBuilder().getTradeDisputeBuilder()
                .setDisputeState(MuSigDisputeState.MEDIATION_OPEN.toProtoEnum())
                .clearMuSigMediationResult().clearMediationResultSignature();
        trade = MuSigTrade.fromProto(builder.build());
        try (MediationFixture fixture = new MediationFixture(trade, true)) {
            fixture.service.onMessage(psbt);
            fixture.service.onMessage(result);
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));
            assertThat(fixture.trade.getPeer().getCustomPayoutData()).isEmpty();
            assertThat(fixture.rpc.closing).isNotDone();

            fixture.caller.submit(fixture::addChannel).get(5, SECONDS);
            StreamObserver<CustomCloseTradeResponse> closing = fixture.rpc.closing.get(5, SECONDS);
            assertThat(fixture.caller.submit(() -> "responsive").get(5, SECONDS)).isEqualTo("responsive");
            assertThat(fixture.trade.getPeer().getCustomPayoutData()).isPresent();

            completeClosing(closing);
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));
            assertThat(fixture.trade.getTradeState()).isEqualTo(MuSigTradeState.CUSTOM_PAYOUT_CLOSED_TRADE);
        }
    }

    @Test
    void acceptanceRechecksEligibilityAfterAnEarlierRejection() throws Exception {
        try (MediationFixture fixture = new MediationFixture(true)) {
            fixture.service.rejectMediationResult(fixture.trade);
            fixture.service.acceptMediationResult(fixture.trade);

            fixture.finishProcessing();
            assertThat(fixture.trade.getMyself().isMediationResultRejected()).isTrue();
            assertThat(fixture.trade.getMyself().getCustomPayoutData()).isEmpty();
            assertThat(fixture.rpc.signing).isNotDone();
        }
    }

    @Test
    void repeatedAcceptanceWhileSigningCallsTheRpcOnlyOnce() throws Exception {
        try (MediationFixture fixture = new MediationFixture(true)) {
            fixture.enableConcurrentProcessing(2);
            fixture.service.acceptMediationResult(fixture.trade);
            StreamObserver<bisq.trade.protobuf.CustomPayoutPsbt> response = fixture.rpc.signing.get(5, SECONDS);

            fixture.service.acceptMediationResult(fixture.trade);
            awaitProtocolWaiters(fixture, 1);

            completeSigning(response);
            fixture.finishProcessing();

            assertThat(fixture.rpc.signingCalls).hasValue(1);
            assertThat(fixture.trade.getTradeState()).isEqualTo(MuSigTradeState.CUSTOM_PAYOUT_SIGNED);
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void arbitrationIsRequestedOnlyAfterRejectionIsApplied(boolean alreadySigned) throws Exception {
        UserProfile arbitrator = createUserProfile(createNetworkId("arbitrator", 9995), "arbitrator");
        MuSigTrade trade = createMediatedTrade(true, alreadySigned
                ? MuSigTradeState.CUSTOM_PAYOUT_SIGNED : MuSigTradeState.DEPOSIT_TX_CONFIRMED, Optional.of(arbitrator));
        if (alreadySigned) {
            trade.getMyself().setMyCustomPayoutPsbt(
                    new CustomPayoutPsbt(MuSigTestPsbts.psbt(), CUSTOM_PAYOUT_TX_ID, 119_900, 79_900));
        }
        try (MediationFixture fixture = new MediationFixture(trade, true)) {
            fixture.addChannel();
            fixture.service.rejectMediationResultAndRequestArbitration(trade);
            fixture.finishProcessing();

            assertThat(trade.getMyself().isMediationResultRejected()).isEqualTo(!alreadySigned);
            assertThat(trade.getTradeDispute().getDisputeState()).isEqualTo(alreadySigned
                    ? MuSigDisputeState.MEDIATION_CLOSED : MuSigDisputeState.ARBITRATION_REQUESTED);
            if (alreadySigned) {
                verify(fixture.networkService, never()).confidentialSend(isA(MuSigArbitrationRequest.class), any(), any());
            } else {
                InOrder sends = inOrder(fixture.networkService);
                sends.verify(fixture.networkService).confidentialSend(isA(MuSigMediationResultRejectionMessage.class), any(), any());
                sends.verify(fixture.networkService).confidentialSend(isA(MuSigArbitrationRequest.class), any(), any());
            }
        }
    }

    // ADR-0009 R2 (INV-0009-13): past the commit point a failed signing does not end the trade. Without an error
    // detail the outcome is MAYBE_APPLIED, so the trade keeps its state and reconciles before the next attempt.
    @Test
    void signingFailureIsReportedThroughTheDaemonProblem() throws Exception {
        try (MediationFixture fixture = new MediationFixture(true)) {
            fixture.service.acceptMediationResult(fixture.trade);
            fixture.rpc.signing.get(5, SECONDS).onError(Status.INTERNAL
                    .withDescription("Test signing failure").asRuntimeException());

            fixture.finishProcessing();
            assertThat(fixture.trade.getTradeState()).isEqualTo(MuSigTradeState.DEPOSIT_TX_CONFIRMED);
            assertThat(fixture.trade.findDaemonProblem()).hasValueSatisfying(problem ->
                    assertThat(problem.getDecision()).isEqualTo(MuSigStepDecision.RECONCILE));
            assertThat(fixture.trade.getMyself().getCustomPayoutData()).isEmpty();
        }
    }

    // ADR-0009 R1: a setup step in doubt ends the trade when the daemon reports the setup as aborted
    @Test
    void keptSetupStepOfAnAbortedSetupFailsTheTrade() throws Exception {
        try (MediationFixture fixture = new MediationFixture(true,
                MuSigTradeState.MAKER_INITIALIZED_TRADE_AND_CREATED_NONCE_SHARES)) {
            fixture.rpc.tradeStatus.set(TradeStatus.newBuilder().setStatus("aborted").build());

            fixture.runKeptStep(problemOfStep("SetupTradeMessage_C", MuSigStepDecision.RECONCILE));

            assertThat(fixture.trade.getTradeState()).isEqualTo(MuSigTradeState.FAILED);
            assertThat(fixture.rpc.tradeStatusCalls.get()).isEqualTo(1);
        }
    }

    // ADR-0009 R2: a committed trade which the daemon does not know raises the alert and keeps its state
    @Test
    void keptStepOfACommittedTradeUnknownToTheDaemonRaisesTheAlert() throws Exception {
        try (MediationFixture fixture = new MediationFixture(true)) {
            fixture.rpc.tradeStatus.set(MusigdTestFailures.failure(Status.Code.NOT_FOUND,
                    Reason.REASON_TRADE_NOT_FOUND, Outcome.OUTCOME_NOT_APPLIED_PERMANENT));

            fixture.runKeptStep(problemOfStep("MediationResultAcceptedEvent", MuSigStepDecision.RECONCILE));

            assertThat(fixture.trade.getTradeState()).isEqualTo(MuSigTradeState.DEPOSIT_TX_CONFIRMED);
            assertThat(fixture.trade.findDaemonProblem()).hasValueSatisfying(problem ->
                    assertThat(problem.getDecision()).isEqualTo(MuSigStepDecision.ALERT));
        }
    }

    // A failed GetTradeStatus decides nothing: the step waits for the next reconciliation
    @Test
    void keptStepIsNotDecidedWhileTheDaemonCannotReportTheTradeStatus() throws Exception {
        try (MediationFixture fixture = new MediationFixture(true,
                MuSigTradeState.MAKER_INITIALIZED_TRADE_AND_CREATED_NONCE_SHARES)) {
            fixture.rpc.tradeStatus.set(MusigdTestFailures.retryable());
            MuSigDaemonProblem problem = problemOfStep("SetupTradeMessage_C", MuSigStepDecision.RECONCILE);

            fixture.runKeptStep(problem);

            assertThat(fixture.trade.getTradeState()).isEqualTo(MuSigTradeState.MAKER_INITIALIZED_TRADE_AND_CREATED_NONCE_SHARES);
            assertThat(fixture.trade.findDaemonProblem()).contains(problem);
        }
    }

    // ADR-0009 R3, the whole loop: a kept step gets a timer, the timer reconciles with the daemon and runs the step
    // again, and the success clears the problem and leaves no timer
    @Test
    void aKeptStepIsRetriedByItsTimerUntilItSucceeds() throws Exception {
        try (MediationFixture fixture = new MediationFixture(true)) {
            fixture.rpc.tradeStatus.set(TradeStatus.newBuilder().setStatus("live").setState("Deposit").build());
            fixture.service.acceptMediationResult(fixture.trade);
            fixture.rpc.signing.get(5, SECONDS).onError(Status.INTERNAL
                    .withDescription("Test signing failure").asRuntimeException());

            // The first attempt waits 1 s (retryDelay(1)); then the daemon gets the step again
            awaitCondition(() -> fixture.rpc.signingCalls.get() == 2);
            assertThat(fixture.rpc.tradeStatusCalls.get()).isEqualTo(1);
            completeSigning(fixture.rpc.latestSigning.get());

            awaitCondition(() -> fixture.trade.getTradeState() == MuSigTradeState.CUSTOM_PAYOUT_SIGNED);
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));
            assertThat(fixture.trade.findDaemonProblem()).isEmpty();
            assertThat(fixture.service.hasStepRetry(fixture.trade.getId())).isFalse();
            assertThat(fixture.rpc.signingCalls.get()).isEqualTo(2);
        }
    }

    // One timer per trade: a new keep replaces it, an ALERT cancels it, and the removal of the trade removes it
    @Test
    void theStepRetryTimerIsReplacedCancelledAndRemoved() throws Exception {
        try (MediationFixture fixture = new MediationFixture(true)) {
            String tradeId = fixture.trade.getId();
            // Many attempts give the longest delay, so the timer does not fire during the test
            MuSigDaemonProblem retry = new MuSigDaemonProblem("MediationResultAcceptedEvent", MusigdReason.UNSPECIFIED,
                    MusigdOutcome.NOT_APPLIED_RETRYABLE, MuSigStepDecision.RETRY, 20, System.currentTimeMillis(),
                    System.currentTimeMillis(), Optional.empty());

            fixture.service.onStepKept(fixture.trade, retry);
            fixture.service.onStepKept(fixture.trade, retry);
            assertThat(fixture.service.hasStepRetry(tradeId)).isTrue();

            fixture.service.onStepKept(fixture.trade, retry.withDecision(MuSigStepDecision.ALERT));
            assertThat(fixture.service.hasStepRetry(tradeId)).isFalse();

            fixture.service.onStepKept(fixture.trade, retry);
            fixture.service.removeTrade(fixture.trade);
            assertThat(fixture.service.hasStepRetry(tradeId)).isFalse();
        }
    }

    // queued-trade-messages.md rule 6: a store of an earlier build can hold two copies of a kept message. The copy
    // which the timer runs fails again while the other one is queued; a retry must be armed again, or both would wait
    // for the next resume
    @Test
    void aFiredRetryWithTwoStoredCopiesArmsTheNextRetry() throws Exception {
        MuSigTrade created = createMediatedTrade(true, MuSigTradeState.BUYER_INITIATED_PAYMENT);
        MuSigTrade trade = withQueued(created, messageF(created, "copy-1"), messageF(created, "copy-2"));
        try (MediationFixture fixture = new MediationFixture(trade, false)) {
            fixture.rpc.tradeStatus.set(TradeStatus.newBuilder().setStatus("live").setState("Deposit").build());
            fixture.rpc.closeTradeRefusal.set(MusigdTestFailures.retryable());

            fixture.initialize();

            awaitCondition(() -> fixture.rpc.closeTradeCalls.get() >= 2);
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));
            assertThat(trade.getEventQueue()).hasSize(2);
            assertThat(trade.findDaemonProblem()).map(MuSigDaemonProblem::getDecision)
                    .contains(MuSigStepDecision.RETRY);
            assertThat(fixture.service.hasStepRetry(trade.getId())).isTrue();
            fixture.service.removeTrade(trade);
        }
    }

    // queued-trade-messages.md rule 6: the retry of the kept message fires while a copy has its daemon call in flight.
    // The copy is dropped when it fails and arms nothing, so the kept message runs again and arms the next retry. The
    // key share tells the calls of the two messages apart
    @Test
    void aRetryWhichFiresDuringTheDaemonCallOfACopyRunsTheKeptMessageAndArmsTheNextRetry() throws Exception {
        MuSigTrade trade = createMediatedTrade(true, MuSigTradeState.BUYER_INITIATED_PAYMENT);
        CountDownLatch answerToTheCopy = new CountDownLatch(1);
        try (MediationFixture fixture = new MediationFixture(trade, true)) {
            fixture.rpc.tradeStatus.set(TradeStatus.newBuilder().setStatus("live").setState("Deposit").build());
            fixture.rpc.closeTradeRefusal.set(MusigdTestFailures.retryable());
            PaymentReceivedMessage_F first = messageF(trade, "first");
            ByteString keyShareOfTheCopy = ByteString.copyFrom(MuSigTestKeys.scalar(7));
            fixture.rpc.closeTradeGate.set(new CloseTradeGate(keyShareOfTheCopy, answerToTheCopy));
            fixture.service.onMessage(first);
            awaitCondition(() -> fixture.service.hasStepRetry(trade.getId()));

            fixture.service.onMessage(messageF(trade, "copy", keyShareOfTheCopy));
            awaitCondition(() -> fixture.rpc.closeTradeKeyShares.contains(keyShareOfTheCopy));
            // Only the run of the timer ends the retry, as the copy waits for its answer
            awaitCondition(() -> !fixture.service.hasStepRetry(trade.getId()));
            assertThat(fixture.rpc.closeTradeKeyShares).last().isEqualTo(keyShareOfTheCopy);
            answerToTheCopy.countDown();

            int callOfTheCopy = fixture.rpc.closeTradeKeyShares.indexOf(keyShareOfTheCopy);
            awaitCondition(() -> fixture.rpc.closeTradeKeyShares.size() > callOfTheCopy + 1
                    && fixture.service.hasStepRetry(trade.getId()));
            assertThat(fixture.rpc.closeTradeKeyShares.subList(callOfTheCopy + 1,
                    fixture.rpc.closeTradeKeyShares.size()))
                    .containsOnly(ByteString.copyFrom(MuSigTestKeys.scalar(4)));
            assertThat(fixture.rpc.closeTradeGateTimedOut).isFalse();
            assertThat(trade.getEventQueue()).containsExactly(first);
            assertThat(trade.findDaemonProblem()).map(MuSigDaemonProblem::getDecision)
                    .contains(MuSigStepDecision.RETRY);
            fixture.service.removeTrade(trade);
        } finally {
            answerToTheCopy.countDown();
        }
    }

    // queued-trade-messages.md rule 9: an earlier build recorded a message which no state of the role takes as an
    // alerted step, and a trade with a record skips the daemon's status at its resume (step-failures.md rule 13). The
    // drop ends that record, so the next resume reads the status again
    @Test
    void aStoredRecordOfAMessageWithoutTransitionEndsAndTheNextResumeReadsTheStatus() throws Exception {
        MuSigTrade created = createMediatedTrade(true, MuSigTradeState.DEPOSIT_TX_CONFIRMED);
        created.setDaemonProblem(problemOfStep("PaymentInitiatedMessage_E", MuSigStepDecision.ALERT));
        MuSigTrade trade = withQueued(created, new PaymentInitiatedMessage_E("message-e", created.getId(),
                MuSigProtocol.VERSION, created.getPeer().getNetworkId(), created.getMyself().getNetworkId(),
                MuSigTestKeys.scalar(2)));
        assertThat(trade.getEventQueue()).hasSize(1);
        assertThat(trade.findDaemonProblem()).isPresent();
        try (MediationFixture fixture = new MediationFixture(trade, true)) {
            fixture.rpc.tradeStatus.set(TradeStatus.newBuilder().setStatus("live").setState("Deposit").build());
            assertThat(trade.getEventQueue()).isEmpty();
            assertThat(trade.findDaemonProblem()).isEmpty();
            assertThat(trade.getTradeState()).isEqualTo(MuSigTradeState.DEPOSIT_TX_CONFIRMED);

            fixture.service.resumeTrades("wallet synced");
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));

            assertThat(fixture.rpc.tradeStatusCalls).hasValue(1);
        }
    }

    // The drop ends the retry timer together with the record which names the type of the message, and leaves the retry
    // of another kept step armed. A guard: an earlier build armed no retry for such a message
    @ParameterizedTest(name = "{0}")
    @CsvSource({"PaymentInitiatedMessage_E, false", "MediationResultAcceptedEvent, true"})
    void theDropEndsTheRetryOfItsOwnRecordOnly(String step, boolean staysArmed) throws Exception {
        MuSigTrade trade = createMediatedTrade(true, MuSigTradeState.DEPOSIT_TX_CONFIRMED);
        try (MediationFixture fixture = new MediationFixture(trade, true)) {
            // Many attempts give the longest delay, so the timer does not fire during the test
            MuSigDaemonProblem record = new MuSigDaemonProblem(step, MusigdReason.UNSPECIFIED,
                    MusigdOutcome.NOT_APPLIED_RETRYABLE, MuSigStepDecision.RETRY, 20, System.currentTimeMillis(),
                    System.currentTimeMillis(), Optional.empty());
            trade.setDaemonProblem(record);
            fixture.service.onStepKept(trade, record);
            assertThat(fixture.service.hasStepRetry(trade.getId())).isTrue();

            fixture.service.getTradeProtocolById().get(trade.getId()).handle(new PaymentInitiatedMessage_E("message-e",
                    trade.getId(), MuSigProtocol.VERSION, trade.getPeer().getNetworkId(),
                    trade.getMyself().getNetworkId(), MuSigTestKeys.scalar(2)));

            assertThat(fixture.service.hasStepRetry(trade.getId())).isEqualTo(staysArmed);
            assertThat(trade.findDaemonProblem()).isEqualTo(staysArmed ? Optional.of(record) : Optional.empty());
            fixture.service.removeTrade(trade);
        }
    }

    // The trade as a restart loads it, with the trade messages in its event queue
    private static MuSigTrade withQueued(MuSigTrade trade, TradeMessage... queued) throws Exception {
        bisq.trade.protobuf.Trade.Builder stored = trade.toProto(false).toBuilder();
        for (TradeMessage message : queued) {
            stored.addQueuedTradeMessages(message.toValueProto(false));
        }
        MuSigTrade restored = MuSigTrade.fromProto(stored.build());
        restored.setProtocolVersion(MuSigProtocol.VERSION);
        return restored;
    }

    private static PaymentReceivedMessage_F messageF(MuSigTrade trade, String id) throws Exception {
        return messageF(trade, id, ByteString.copyFrom(MuSigTestKeys.scalar(4)));
    }

    private static PaymentReceivedMessage_F messageF(MuSigTrade trade, String id, ByteString keyShare)
            throws Exception {
        return new PaymentReceivedMessage_F(id, trade.getId(), MuSigProtocol.VERSION, trade.getPeer().getNetworkId(),
                trade.getMyself().getNetworkId(),
                SwapTxSignature.fromProto(bisq.trade.protobuf.SwapTxSignature.newBuilder()
                        .setPeerOutputPrvKeyShare(keyShare)
                        .build()));
    }

    // A publish kept for DEPOSIT_TIMED_OUT can go through only with a new block, so its timer waits one block interval
    // (MuSigStepFailurePolicy.DEPOSIT_TIMED_OUT_RETRY_DELAY) from the first attempt on; any other reason backs off
    @Test
    void aKeptStepWaitsOneBlockIntervalForTheDepositTimeoutAndBacksOffOtherwise() throws Exception {
        try (MediationFixture fixture = new MediationFixture(true)) {
            String tradeId = fixture.trade.getId();
            long now = System.currentTimeMillis();
            MuSigDaemonProblem keptPublish = new MuSigDaemonProblem("PublishDepositTxEvent",
                    MusigdReason.DEPOSIT_TIMED_OUT, MusigdOutcome.NOT_APPLIED_PERMANENT, MuSigStepDecision.RETRY, 1,
                    now, now, Optional.empty());
            MuSigDaemonProblem otherReason = new MuSigDaemonProblem("MediationResultAcceptedEvent",
                    MusigdReason.UNSPECIFIED, MusigdOutcome.NOT_APPLIED_RETRYABLE, MuSigStepDecision.RETRY, 20, now,
                    now, Optional.empty());

            fixture.service.onStepKept(fixture.trade, keptPublish);
            assertThat(fixture.service.findStepRetryDelay(tradeId)).contains(Duration.ofMinutes(10));

            fixture.service.onStepKept(fixture.trade, otherReason);
            assertThat(fixture.service.findStepRetryDelay(tradeId))
                    .contains(MuSigStepFailurePolicy.retryDelay(20));
            fixture.service.removeTrade(fixture.trade);
        }
    }

    // A live trade runs its kept step again; musigd answers a completed step from its stored response. Here the event
    // is not queued, so only the reconciliation is checked; aKeptStepIsRetriedByItsTimerUntilItSucceeds runs the step
    @Test
    void keptStepOfALiveTradeRunsAgain() throws Exception {
        try (MediationFixture fixture = new MediationFixture(true)) {
            fixture.rpc.tradeStatus.set(TradeStatus.newBuilder().setStatus("live").setState("Deposit").build());
            MuSigDaemonProblem problem = problemOfStep("MediationResultAcceptedEvent",
                    MuSigStepDecision.RECONCILE);

            fixture.runKeptStep(problem);

            assertThat(fixture.trade.getTradeState()).isEqualTo(MuSigTradeState.DEPOSIT_TX_CONFIRMED);
            assertThat(fixture.trade.findDaemonProblem()).contains(problem);
            assertThat(fixture.rpc.tradeStatusCalls.get()).isEqualTo(1);
        }
    }

    // step-failures.md rule 13: the resume of a setup which the daemon ended ends the trade
    @Test
    void aResumedSetupWhichTheDaemonAbortedFails() throws Exception {
        MuSigTrade trade = createMediatedTrade(true, MuSigTradeState.MAKER_INITIALIZED_TRADE_AND_CREATED_NONCE_SHARES);
        try (MediationFixture fixture = new MediationFixture(trade, false)) {
            fixture.rpc.tradeStatus.set(TradeStatus.newBuilder().setStatus("aborted").build());

            fixture.initialize();

            assertThat(trade.getTradeState()).isEqualTo(MuSigTradeState.FAILED);
            assertThat(fixture.rpc.tradeStatusCalls.get()).isEqualTo(1);
        }
    }

    // A restart after the marker and before a problem was recorded: the daemon never committed the aborted setup, so
    // the restored trade ends (ADR-0009 R1)
    @Test
    void aRestoredTradeWithTheMarkerWhoseSetupTheDaemonAbortedFails() throws Exception {
        MuSigTrade stored = createMediatedTrade(true, MuSigTradeState.MAKER_INITIALIZED_TRADE_AND_CREATED_NONCE_SHARES);
        stored.markDepositSigningStarted(System.currentTimeMillis());
        MuSigTrade trade = MuSigTrade.fromProto(stored.toProto(false));
        assertThat(trade.isCommitted()).isTrue();
        assertThat(trade.findDaemonProblem()).isEmpty();
        try (MediationFixture fixture = new MediationFixture(trade, false)) {
            fixture.rpc.tradeStatus.set(TradeStatus.newBuilder().setStatus("aborted").build());

            fixture.initialize();
            fixture.service.awaitSetupReleaseCalls(Duration.ofSeconds(5));

            // The resume's call, and the release's, which asks for the status of a trade with the marker first
            // (mu-sig-pending-setups.md rule 8)
            assertThat(fixture.rpc.tradeStatusCalls.get()).isEqualTo(2);
            assertThat(trade.getTradeState()).isEqualTo(MuSigTradeState.FAILED);
        }
    }

    // step-failures.md rule 13: a committed trade which the daemon left unwatched keeps its state and shows the alert
    @Test
    void aResumedCommittedTradeWhichTheDaemonReportsAsDegradedRaisesTheAlert() throws Exception {
        MuSigTrade trade = createMediatedTrade(true, MuSigTradeState.DEPOSIT_TX_CONFIRMED);
        try (MediationFixture fixture = new MediationFixture(trade, false)) {
            fixture.rpc.tradeStatus.set(TradeStatus.newBuilder().setStatus("degraded").setState("Deposit").build());

            fixture.initialize();

            assertThat(fixture.rpc.tradeStatusCalls.get()).isEqualTo(1);
            assertThat(trade.getTradeState()).isEqualTo(MuSigTradeState.DEPOSIT_TX_CONFIRMED);
            assertThat(trade.daemonStatusAlertObservable().get()).isTrue();
            assertThat(trade.findDaemonProblem()).isEmpty();
        }
    }

    // warning-path.md: the resume follows a Warning Tx which confirmed while the trade was not running, into a state
    // which shows it, so no alert is raised (step-failures.md rule 13). The daemon status is kept for the screen
    @Test
    void aResumedTradeOnTheWarningPathFollowsTheDaemonWithoutTheAlert() throws Exception {
        MuSigTrade trade = createMediatedTrade(true, MuSigTradeState.DEPOSIT_TX_CONFIRMED);
        try (MediationFixture fixture = new MediationFixture(trade, false)) {
            fixture.rpc.tradeStatus.set(TradeStatus.newBuilder().setStatus("live").setState("SellersWarning").build());

            fixture.initialize();

            assertThat(trade.getTradeState()).isEqualTo(MuSigTradeState.PEERS_WARNING_TX_SEEN);
            assertThat(trade.daemonStatusAlertObservable().get()).isFalse();
            assertThat(trade.daemonTradeStatusObservable().get().isOnTheWarningPath()).isTrue();
            assertThat(fixture.rpc.closeTradeCalls).hasValue(0);
        }
    }

    // The resume follows every state of the Warning path which the daemon can report, its closures included, as the
    // snapshot does, without the alert and without a close
    @ParameterizedTest
    @MethodSource("confirmedTradesOnTheWarningPath")
    void aResumedTradeFollowsEveryStateOfTheWarningPath(boolean isBuyer, MuSigTradeState state, String daemonState)
            throws Exception {
        MuSigTrade trade = createMediatedTrade(isBuyer, state);
        try (MediationFixture fixture = new MediationFixture(trade, false)) {
            fixture.rpc.tradeStatus.set(TradeStatus.newBuilder().setStatus("live").setState(daemonState).build());
            MuSigTradeState target = MuSigDaemonClosure.findWarningPathState(isBuyer,
                    MuSigDaemonTradeStatus.fromProto((TradeStatus) fixture.rpc.tradeStatus.get())).orElseThrow();

            fixture.initialize();
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));

            assertThat(trade.getTradeState()).isEqualTo(target);
            assertThat(trade.daemonStatusAlertObservable().get()).isFalse();
            assertThat(fixture.rpc.closeTradeCalls).hasValue(0);
        }
    }

    // A degraded trade on the Warning path follows too, and keeps the alert of the resume rule
    @Test
    void aResumedDegradedTradeOnTheWarningPathFollowsAndKeepsTheAlert() throws Exception {
        MuSigTrade trade = createMediatedTrade(true, MuSigTradeState.DEPOSIT_TX_CONFIRMED);
        try (MediationFixture fixture = new MediationFixture(trade, false)) {
            fixture.rpc.tradeStatus.set(TradeStatus.newBuilder().setStatus("degraded").setState("BuyersWarning")
                    .build());

            fixture.initialize();

            assertThat(trade.getTradeState()).isEqualTo(MuSigTradeState.OWN_WARNING_TX_POSTED);
            assertThat(trade.daemonStatusAlertObservable().get()).isTrue();
        }
    }

    // A payment step kept by a failed call, and a daemon which reached the Warning path while the step waited, as after
    // a restart of musigd during the run. A resume runs a kept step with its queued event, so it would call musigd for
    // a payment of a trade which ends on the chain. The resume follows the Warning path first, which ends the kept
    // step (warning-path.md rule 7), and calls neither payment step again (step-failures.md rule 13)
    @ParameterizedTest
    @MethodSource("confirmedTradesOnTheWarningPath")
    void aResumeDuringTheRunWithAKeptPaymentStepOnTheWarningPathEndsTheStep(boolean isBuyer,
                                                                            MuSigTradeState state,
                                                                            String daemonState) throws Exception {
        MuSigTrade trade = createMediatedTrade(isBuyer, state);
        try (MediationFixture fixture = new MediationFixture(trade, true)) {
            keepThePaymentStep(fixture, isBuyer);
            assertThat(trade.getEventQueue()).singleElement()
                    .isInstanceOf(isBuyer ? PaymentInitiatedEvent.class : PaymentReceiptConfirmedEvent.class);
            int paymentCalls = fixture.rpc.partialSignaturesCalls.get();
            int releaseCalls = fixture.rpc.swapSigningCalls.get();
            fixture.rpc.tradeStatus.set(TradeStatus.newBuilder().setStatus("live").setState(daemonState).build());
            MuSigTradeState target = MuSigDaemonClosure.findWarningPathState(isBuyer,
                    MuSigDaemonTradeStatus.fromProto((TradeStatus) fixture.rpc.tradeStatus.get())).orElseThrow();

            fixture.service.resumeTrades("musigd restarted");
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));

            assertThat(fixture.rpc.partialSignaturesCalls).as("the buyer's payment call").hasValue(paymentCalls);
            assertThat(fixture.rpc.swapSigningCalls).as("the seller's release call").hasValue(releaseCalls);
            assertThat(trade.getTradeState()).isEqualTo(target);
            assertThat(trade.findDaemonProblem()).isEmpty();
            assertThat(trade.daemonStatusAlertObservable().get()).isFalse();
            assertThat(fixture.service.hasStepRetry(trade.getId())).as("the retry of the ended step").isFalse();
            assertThat(trade.getEventQueue()).as("the event of the ended step").isEmpty();
            assertThat(fixture.service.isStepKept(trade, keptStepEvent(isBuyer))).isFalse();
        }
    }

    // After a restart of the app a kept payment step keeps only its record, as a user action has no persisted form, so
    // its run calls nothing. The resume follows the Warning path at once, which ends the record, instead of leaving
    // the trade in its payment state until the first chain snapshot
    @ParameterizedTest
    @MethodSource("confirmedTradesOnTheWarningPath")
    void aRestartedTradeWithAKeptPaymentStepOnTheWarningPathEndsTheStep(boolean isBuyer,
                                                                        MuSigTradeState state,
                                                                        String daemonState) throws Exception {
        MuSigTrade trade = createMediatedTrade(isBuyer, state);
        try (MediationFixture fixture = new MediationFixture(trade, true)) {
            keepThePaymentStep(fixture, isBuyer);
        }
        MuSigTrade restartedTrade = MuSigTrade.fromProto(trade.toProto(false));
        String keptStep = isBuyer ? "PaymentInitiatedEvent" : "PaymentReceiptConfirmedEvent";
        assertThat(restartedTrade.findDaemonProblem().map(MuSigDaemonProblem::getStep)).contains(keptStep);
        assertThat(restartedTrade.getTradeState()).isEqualTo(state);
        assertThat(restartedTrade.getEventQueue()).isEmpty();
        try (MediationFixture fixture = new MediationFixture(restartedTrade, false)) {
            fixture.rpc.tradeStatus.set(TradeStatus.newBuilder().setStatus("live").setState(daemonState).build());
            MuSigTradeState target = MuSigDaemonClosure.findWarningPathState(isBuyer,
                    MuSigDaemonTradeStatus.fromProto((TradeStatus) fixture.rpc.tradeStatus.get())).orElseThrow();

            fixture.initialize();
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));

            assertThat(fixture.rpc.partialSignaturesCalls).as("the buyer's payment call").hasValue(0);
            assertThat(fixture.rpc.swapSigningCalls).as("the seller's release call").hasValue(0);
            assertThat(restartedTrade.getTradeState()).isEqualTo(target);
            assertThat(restartedTrade.findDaemonProblem()).isEmpty();
            assertThat(restartedTrade.daemonStatusAlertObservable().get()).isFalse();
            assertThat(fixture.service.hasStepRetry(restartedTrade.getId())).as("the retry of the ended step").isFalse();
            assertThat(restartedTrade.getEventQueue()).as("the event of the ended step").isEmpty();
            assertThat(fixture.service.isStepKept(restartedTrade, keptStepEvent(isBuyer))).isFalse();
        }
    }

    // The retry timer of a kept step runs it without a resume. A kept payment step follows the Warning path first there
    // too, so that it calls musigd for no payment of a trade which ends on the chain (step-failures.md rule 13)
    @ParameterizedTest
    @MethodSource("confirmedTradesOnTheWarningPath")
    void aRetryOfAKeptPaymentStepOnTheWarningPathFollowsTheDaemonInsteadOfThePayment(boolean isBuyer,
                                                                                    MuSigTradeState state,
                                                                                    String daemonState)
            throws Exception {
        MuSigTrade trade = createMediatedTrade(isBuyer, state);
        try (MediationFixture fixture = new MediationFixture(trade, true)) {
            keepThePaymentStep(fixture, isBuyer);
            assertThat(fixture.service.hasStepRetry(trade.getId())).isTrue();
            int paymentCalls = fixture.rpc.partialSignaturesCalls.get();
            int releaseCalls = fixture.rpc.swapSigningCalls.get();
            fixture.rpc.tradeStatus.set(TradeStatus.newBuilder().setStatus("live").setState(daemonState).build());
            MuSigTradeState target = MuSigDaemonClosure.findWarningPathState(isBuyer,
                    MuSigDaemonTradeStatus.fromProto((TradeStatus) fixture.rpc.tradeStatus.get())).orElseThrow();

            // The first retry of a failed step is due after 1 s
            awaitCondition(() -> trade.getTradeState() == target, Duration.ofSeconds(10));
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));

            assertThat(fixture.rpc.partialSignaturesCalls).as("the buyer's payment call").hasValue(paymentCalls);
            assertThat(fixture.rpc.swapSigningCalls).as("the seller's release call").hasValue(releaseCalls);
            assertThat(trade.findDaemonProblem()).isEmpty();
            assertThat(fixture.service.hasStepRetry(trade.getId())).as("the retry of the ended step").isFalse();
            assertThat(trade.getEventQueue()).as("the event of the ended step").isEmpty();
            assertThat(fixture.service.isStepKept(trade, keptStepEvent(isBuyer))).isFalse();
        }
    }

    // A kept payment step runs only once the trade could follow musigd on the Warning path. While a halt of trading
    // holds the follow back, the step does not run either; the end of the halt resumes the trade, which then follows
    // and ends the step. Without a restriction the trade follows at once
    @ParameterizedTest(name = "restricted={0}")
    @ValueSource(booleans = {true, false})
    void aKeptPaymentStepRunsOnlyOnceTheTradeCouldFollowTheWarningPath(boolean restricted) throws Exception {
        MuSigTrade trade = createMediatedTrade(true, MuSigTradeState.DEPOSIT_TX_CONFIRMED);
        try (MediationFixture fixture = new MediationFixture(trade, true)) {
            keepThePaymentStep(fixture, true);
            int paymentCalls = fixture.rpc.partialSignaturesCalls.get();
            AuthorizedAlertData halt = haltOfTrading();
            if (restricted) {
                fixture.service.getAlertService().getAuthorizedAlertDataSet().add(halt);
            }
            fixture.rpc.tradeStatus.set(TradeStatus.newBuilder().setStatus("live").setState("SellersWarning").build());
            MuSigProtocol protocol = fixture.service.findProtocol(trade.getId()).orElseThrow();

            boolean runsTheStep = fixture.service.followTheWarningPathBeforeTheKeptStep(protocol);

            assertThat(runsTheStep).isEqualTo(!restricted);
            if (restricted) {
                assertThat(trade.getTradeState()).isEqualTo(MuSigTradeState.DEPOSIT_TX_CONFIRMED);
                assertThat(trade.findDaemonProblem()).isPresent();
                assertThat(trade.daemonStatusAlertObservable().get()).isTrue();

                fixture.service.getAlertService().getAuthorizedAlertDataSet().remove(halt);
            }
            awaitCondition(() -> trade.getTradeState() == MuSigTradeState.PEERS_WARNING_TX_SEEN);
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));

            assertThat(fixture.rpc.partialSignaturesCalls).as("the buyer's payment call").hasValue(paymentCalls);
            assertThat(trade.findDaemonProblem()).isEmpty();
            assertThat(trade.getEventQueue()).isEmpty();
            assertThat(trade.daemonStatusAlertObservable().get()).isFalse();
        }
    }

    // Without a restriction the trade still cannot follow musigd when its Warning state maps to a state below the
    // trade's state, as the trade only moves up (MuSigDaemonClosure.findClosureEvent). The kept payment step then
    // must not run: it waits at the longest delay, and the alert of the Warning path tells the user. The normal flow
    // does not reach this, as following the Warning path ends the kept step, so the test forces it: a buyer in
    // PEERS_WARNING_TX_SEEN which still holds the record of a kept payment step, while musigd reports the buyer's own
    // Warning state (OWN_WARNING_TX_POSTED, a lower state)
    @Test
    void aKeptPaymentStepWhichCannotFollowTheWarningPathWithoutARestrictionDoesNotRun() throws Exception {
        MuSigTrade trade = createMediatedTrade(true, MuSigTradeState.PEERS_WARNING_TX_SEEN);
        try (MediationFixture fixture = new MediationFixture(trade, true)) {
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));
            int paymentCalls = fixture.rpc.partialSignaturesCalls.get();
            fixture.rpc.tradeStatus.set(liveStatusIn("BuyersWarning"));
            long now = System.currentTimeMillis();
            MuSigDaemonProblem keptPaymentStep = new MuSigDaemonProblem(PaymentInitiatedEvent.class.getSimpleName(),
                    MusigdReason.STORE_LOCKED, MusigdOutcome.NOT_APPLIED_RETRYABLE, MuSigStepDecision.RETRY, 1, now,
                    now, Optional.empty());
            MuSigProtocol protocol = fixture.protocol();
            synchronized (protocol) {
                trade.setDaemonProblem(keptPaymentStep);
                // Arms the first retry, after 1 s
                fixture.service.onStepKept(trade, keptPaymentStep);
            }
            assertThat(fixture.service.isTradeRestricted()).isFalse();

            assertThat(fixture.service.followTheWarningPathBeforeTheKeptStep(protocol)).isFalse();
            assertThat(trade.getTradeState()).isEqualTo(MuSigTradeState.PEERS_WARNING_TX_SEEN);
            assertThat(trade.daemonStatusAlertObservable().get()).isTrue();

            // The timer runs the retry, which cannot follow either and waits again at the longest delay
            Duration longestDelay = MuSigStepFailurePolicy.retryDelay(Integer.MAX_VALUE);
            awaitCondition(() -> fixture.service.findStepRetryDelay(trade.getId()).equals(Optional.of(longestDelay)),
                    Duration.ofSeconds(10));
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));

            assertThat(fixture.rpc.partialSignaturesCalls).as("the buyer's payment call").hasValue(paymentCalls);
            assertThat(trade.findDaemonProblem()).contains(keptPaymentStep);
            assertThat(trade.getTradeState()).isEqualTo(MuSigTradeState.PEERS_WARNING_TX_SEEN);
            assertThat(trade.daemonStatusAlertObservable().get()).isTrue();
        }
    }

    private static Class<? extends MuSigTradeEvent> keptStepEvent(boolean isBuyer) {
        return isBuyer ? PaymentInitiatedEvent.class : PaymentReceiptConfirmedEvent.class;
    }

    // The status read before a kept payment step only follows the Warning path: a status off it, and a failed read, let
    // the step run once, with one read
    @ParameterizedTest
    @MethodSource("statusesWhichLetAKeptPaymentStepRun")
    void aResumeWithAKeptPaymentStepRunsTheStepOffTheWarningPath(boolean isBuyer, Optional<String> daemonState)
            throws Exception {
        MuSigTrade trade = createMediatedTrade(isBuyer, isBuyer
                ? MuSigTradeState.DEPOSIT_TX_CONFIRMED
                : MuSigTradeState.SELLER_RECEIVED_INITIATED_PAYMENT_MESSAGE);
        try (MediationFixture fixture = new MediationFixture(trade, true)) {
            keepThePaymentStep(fixture, isBuyer);
            int paymentCalls = fixture.rpc.partialSignaturesCalls.get();
            int releaseCalls = fixture.rpc.swapSigningCalls.get();
            int statusCalls = fixture.rpc.tradeStatusCalls.get();
            // No answer is a failed read (UNAVAILABLE)
            fixture.rpc.tradeStatus.set(daemonState
                    .map(daemon -> TradeStatus.newBuilder().setStatus("live").setState(daemon).build())
                    .orElse(null));

            fixture.service.resumeTrades("musigd restarted");

            if (isBuyer) {
                awaitCondition(() -> fixture.rpc.partialSignaturesCalls.get() == paymentCalls + 1);
            } else {
                awaitCondition(() -> fixture.rpc.swapSigningCalls.get() == releaseCalls + 1);
                fixture.rpc.swapSigningResponses.get(fixture.rpc.swapSigningResponses.size() - 1)
                        .onError(MusigdTestFailures.retryable());
            }
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));
            assertThat(fixture.rpc.partialSignaturesCalls).hasValue(paymentCalls + (isBuyer ? 1 : 0));
            assertThat(fixture.rpc.swapSigningCalls).hasValue(releaseCalls + (isBuyer ? 0 : 1));
            assertThat(fixture.rpc.tradeStatusCalls).hasValue(statusCalls + 1);
        }
    }

    private static Stream<Arguments> statusesWhichLetAKeptPaymentStepRun() {
        return Stream.of(
                Arguments.of(true, Named.of("Deposit", Optional.of("Deposit"))),
                Arguments.of(false, Named.of("BuyerReadyToRelease", Optional.of("BuyerReadyToRelease"))),
                Arguments.of(true, Named.of("a failed read", Optional.empty())),
                Arguments.of(false, Named.of("a failed read", Optional.empty())));
    }

    // A payment step which a retryable failure of its daemon call keeps, with its event in the queue
    private static void keepThePaymentStep(MediationFixture fixture, boolean isBuyer) throws Exception {
        fixture.service.awaitTradeTasks(Duration.ofSeconds(5));
        showTheDepositOnRegtest(fixture.trade, 102);
        if (isBuyer) {
            fixture.rpc.partialSignaturesGate.set(new CountDownLatch(0));
            fixture.rpc.partialSignaturesFailures.add(Optional.of(MusigdTestFailures.retryable()));
            fixture.service.paymentInitiated(fixture.trade);
        } else {
            fixture.service.paymentReceiptConfirmed(fixture.trade, NO_LATE_ACKNOWLEDGEMENT);
            fixture.rpc.swapSigning.get(5, SECONDS).onError(MusigdTestFailures.retryable());
        }
        awaitCondition(() -> fixture.trade.findDaemonProblem().isPresent());
        fixture.service.awaitTradeTasks(Duration.ofSeconds(5));
    }

    // ADR-0004 D6: a closed trade which the user has not moved to the history yet reads the daemon's closure again at
    // the resume. The seller's Swap Tx did not confirm before the buyer's Warning Tx, which the seller's daemon answered
    // with the Redirect Tx, so the seller's cooperative closure became a Redirect closure. The state stays, as a final
    // trade takes no event, and the closure is kept beside it and written to the store
    @Test
    void aResumedClosedTradeTakesTheWarningPathClosureWhichReplacedItsClosure() throws Exception {
        MuSigTrade trade = createMediatedTrade(false, MuSigTradeState.SELLER_CLOSED_TRADE);
        try (MediationFixture fixture = new MediationFixture(trade, false)) {
            fixture.rpc.tradeStatus.set(TradeStatus.newBuilder().setStatus("live")
                    .setState("TradeClosed:SellersRedirect").build());

            fixture.initialize();

            assertThat(fixture.rpc.tradeStatusCalls.get()).isEqualTo(1);
            assertThat(trade.getTradeState()).isEqualTo(MuSigTradeState.SELLER_CLOSED_TRADE);
            assertThat(trade.findWarningPathClosure()).contains(MuSigTradeState.OWN_REDIRECT_CLOSED_TRADE);
            assertThat(trade.getClosureState()).isEqualTo(MuSigTradeState.OWN_REDIRECT_CLOSED_TRADE);
            assertThat(fixture.rpc.closeTradeCalls).hasValue(0);

            // The stored trade keeps the closure (field 12), so the next start shows it before the daemon answers
            MuSigTrade stored = MuSigTrade.fromProto(trade.toProto(false));
            assertThat(stored.findWarningPathClosure()).contains(MuSigTradeState.OWN_REDIRECT_CLOSED_TRADE);
        }
    }

    // The re-read is a read of a chain fact, so a halt of trading does not hold it back; a closure which the daemon did
    // not replace, and a closure which cannot change, stay as they are
    @Test
    void aResumedClosedTradeReadsItsClosureAlsoDuringAHaltOfTrading() throws Exception {
        MuSigTrade trade = createMediatedTrade(true, MuSigTradeState.BUYER_FORCE_CLOSED_TRADE);
        try (MediationFixture fixture = new MediationFixture(trade, false)) {
            fixture.service.getAlertService().getAuthorizedAlertDataSet().add(haltOfTrading());
            fixture.rpc.tradeStatus.set(TradeStatus.newBuilder().setStatus("live").setState("TradeClosed:Penalty")
                    .build());

            fixture.initialize();

            assertThat(trade.getClosureState()).isEqualTo(MuSigTradeState.PENALTY_CLOSED_TRADE);
        }
    }

    @Test
    void aResumedClosedTradeKeepsAClosureWhichTheDaemonDidNotReplace() throws Exception {
        MuSigTrade trade = createMediatedTrade(true, MuSigTradeState.BUYER_CLOSED_TRADE);
        try (MediationFixture fixture = new MediationFixture(trade, false)) {
            fixture.rpc.tradeStatus.set(TradeStatus.newBuilder().setStatus("live").setState("TradeClosed:Cooperative")
                    .build());

            fixture.initialize();

            assertThat(trade.findWarningPathClosure()).isEmpty();
            assertThat(trade.getClosureState()).isEqualTo(MuSigTradeState.BUYER_CLOSED_TRADE);
        }
        MuSigTrade failed = createMediatedTrade(true, MuSigTradeState.FAILED);
        try (MediationFixture fixture = new MediationFixture(failed, false)) {
            fixture.rpc.tradeStatus.set(TradeStatus.newBuilder().setStatus("live").setState("TradeClosed:Penalty")
                    .build());

            fixture.initialize();

            assertThat(failed.findWarningPathClosure()).isEmpty();
        }
    }

    // A running node sees a replacement of the closure only when it reads the status again (warning-path.md rule 11):
    // the seller's Swap Tx closed the trade, and the buyer's Warning Tx confirmed first while the node kept running, so
    // the seller's daemon answered with the Redirect Tx. The screen asks for the read before the archive
    @Test
    void aRunningClosedTradeTakesAReplacedClosureWhenItsClosureIsReadAgain() throws Exception {
        MuSigTrade trade = createMediatedTrade(false, MuSigTradeState.SELLER_FORCE_CLOSED_TRADE);
        try (MediationFixture fixture = new MediationFixture(trade, false)) {
            fixture.rpc.tradeStatus.set(TradeStatus.newBuilder().setStatus("live").setState("TradeClosed:Forced")
                    .build());
            fixture.initialize();
            awaitCondition(() -> fixture.rpc.tradeStatusCalls.get() == 1);
            assertThat(trade.findWarningPathClosure()).isEmpty();
            fixture.rpc.tradeStatus.set(TradeStatus.newBuilder().setStatus("live")
                    .setState("TradeClosed:SellersRedirect").build());

            fixture.service.rereadClosureOfClosedTrade(trade).get(5, SECONDS);

            assertThat(fixture.rpc.tradeStatusCalls.get()).isEqualTo(2);
            assertThat(trade.getTradeState()).isEqualTo(MuSigTradeState.SELLER_FORCE_CLOSED_TRADE);
            assertThat(trade.getClosureState()).isEqualTo(MuSigTradeState.OWN_REDIRECT_CLOSED_TRADE);
            assertThat(fixture.rpc.closeTradeCalls).hasValue(0);
        }
    }

    // A read which started before the close writes nothing after it: the closed trade holds the closure which the
    // user saw when they closed it
    @Test
    void aReadOfTheClosureWhichEndsAfterTheCloseWritesNothing() throws Exception {
        MuSigTrade trade = createMediatedTrade(false, MuSigTradeState.SELLER_FORCE_CLOSED_TRADE);
        try (MediationFixture fixture = new MediationFixture(trade, false)) {
            fixture.rpc.tradeStatus.set(TradeStatus.newBuilder().setStatus("live").setState("TradeClosed:Forced")
                    .build());
            fixture.initialize();
            awaitCondition(() -> fixture.rpc.tradeStatusCalls.get() == 1);
            fixture.rpc.tradeStatus.set(TradeStatus.newBuilder().setStatus("live")
                    .setState("TradeClosed:SellersRedirect").build());
            fixture.rpc.beforeTradeStatusAnswer.set(() -> fixture.service.closeTrade(trade,
                    createUserProfile(trade.getMyself().getNetworkId(), "me"),
                    createUserProfile(trade.getPeer().getNetworkId(), "peer")));
            Logger serviceLogger = (Logger) LoggerFactory.getLogger(MuSigTradeService.class);
            ListAppender<ILoggingEvent> appender = new ListAppender<>();
            appender.start();
            serviceLogger.addAppender(appender);
            try {
                fixture.service.rereadClosureOfClosedTrade(trade).get(5, SECONDS);
            } finally {
                serviceLogger.detachAppender(appender);
            }

            assertThat(trade.findWarningPathClosure()).isEmpty();
            assertThat(fixture.service.getClosedTrades()).singleElement().satisfies(closedTrade ->
                    assertThat(closedTrade.getTradeState()).isEqualTo(MuSigTradeState.SELLER_FORCE_CLOSED_TRADE));
            // The log is the only trace on this node of the closure which the chain replaced
            assertThat(loggedEvents(appender)).anySatisfy(event -> {
                assertThat(event.getLevel()).isEqualTo(Level.WARN);
                assertThat(event.getFormattedMessage())
                        .contains(trade.getId(), MuSigTradeState.OWN_REDIRECT_CLOSED_TRADE.name());
            });
        }
    }

    // A read which holds the monitor of the protocol while it writes a replaced closure ends before the close builds
    // the closed trade, so the closed trade takes that closure
    @Test
    void aCloseTradeWaitsForAClosureWriteUnderTheMonitor() throws Exception {
        MuSigTrade trade = createMediatedTrade(false, MuSigTradeState.SELLER_FORCE_CLOSED_TRADE);
        try (MediationFixture fixture = new MediationFixture(trade, false)) {
            fixture.rpc.tradeStatus.set(TradeStatus.newBuilder().setStatus("live").setState("TradeClosed:Forced")
                    .build());
            fixture.initialize();
            awaitCondition(() -> fixture.rpc.tradeStatusCalls.get() == 1);
            MuSigProtocol protocol = fixture.service.findProtocol(trade.getId()).orElseThrow();
            Thread closer = new Thread(() -> fixture.service.closeTrade(trade,
                    createUserProfile(trade.getMyself().getNetworkId(), "me"),
                    createUserProfile(trade.getPeer().getNetworkId(), "peer")), "closer");

            synchronized (protocol) {
                closer.start();
                LockWaits.awaitWaitingForLockOf(closer, Thread.currentThread());
                trade.setWarningPathClosure(MuSigTradeState.OWN_REDIRECT_CLOSED_TRADE);
            }
            closer.join(SECONDS.toMillis(10));

            assertThat(closer.isAlive()).isFalse();
            assertThat(fixture.service.getClosedTrades()).singleElement().satisfies(closedTrade ->
                    assertThat(closedTrade.getTradeState()).isEqualTo(MuSigTradeState.OWN_REDIRECT_CLOSED_TRADE));
        }
    }

    // Two closes which both found the trade open before one of them took the monitor: only the first closes it
    @Test
    void ofTwoClosesWhichWaitedForTheMonitorOnlyOneClosesTheTrade() throws Exception {
        MuSigTrade trade = createMediatedTrade(false, MuSigTradeState.SELLER_FORCE_CLOSED_TRADE);
        try (MediationFixture fixture = new MediationFixture(trade, false)) {
            fixture.rpc.tradeStatus.set(TradeStatus.newBuilder().setStatus("live").setState("TradeClosed:Forced")
                    .build());
            fixture.initialize();
            awaitCondition(() -> fixture.rpc.tradeStatusCalls.get() == 1);
            MuSigProtocol protocol = fixture.service.findProtocol(trade.getId()).orElseThrow();
            ConcurrentLinkedQueue<Boolean> results = new ConcurrentLinkedQueue<>();
            Runnable close = () -> results.add(fixture.service.closeTrade(trade,
                    createUserProfile(trade.getMyself().getNetworkId(), "me"),
                    createUserProfile(trade.getPeer().getNetworkId(), "peer")));
            Thread first = new Thread(close, "first-close");
            Thread second = new Thread(close, "second-close");

            synchronized (protocol) {
                first.start();
                second.start();
                LockWaits.awaitWaitingForLockOf(first, Thread.currentThread());
                LockWaits.awaitWaitingForLockOf(second, Thread.currentThread());
            }
            first.join(SECONDS.toMillis(10));
            second.join(SECONDS.toMillis(10));

            assertThat(results).containsExactlyInAnyOrder(true, false);
            assertThat(fixture.service.getClosedTrades()).hasSize(1);
            assertThat(fixture.service.findOpenTrade(trade.getId())).isEmpty();
        }
    }

    // A trade without a protocol has no monitor which orders two closes. The second close starts while the first one
    // adds the closed trade, after both found the trade open: the store takes the trade from the open trades in one
    // step, so only the first close closes it
    @Test
    void ofTwoClosesOfATradeWithoutAProtocolOnlyOneClosesTheTrade() throws Exception {
        try (MediationFixture fixture = new MediationFixture(false, MuSigTradeState.DEPOSIT_TX_CONFIRMED)) {
            // Added after the start, so the service created no protocol for it
            MuSigTrade trade = createMediatedTrade(false, MuSigTradeState.SELLER_FORCE_CLOSED_TRADE);
            fixture.service.getPersistableStore().addTrade(trade);
            assertThat(fixture.service.findProtocol(trade.getId())).isEmpty();
            ConcurrentLinkedQueue<Boolean> results = new ConcurrentLinkedQueue<>();
            Runnable close = () -> results.add(fixture.service.closeTrade(trade,
                    createUserProfile(trade.getMyself().getNetworkId(), "me"),
                    createUserProfile(trade.getPeer().getNetworkId(), "peer")));
            Thread first = new Thread(close, "first-close");
            Thread second = new Thread(close, "second-close");
            AtomicBoolean secondStarted = new AtomicBoolean();
            fixture.service.getClosedTrades().addObserver(new CollectionObserver<>() {
                @Override
                public void onAdded(MuSigClosedTrade closedTrade) {
                    if (!secondStarted.compareAndSet(false, true)) {
                        return;
                    }
                    second.start();
                    // The second close ends, or waits for the store which the first close holds
                    try {
                        awaitCondition(() -> second.getState() == Thread.State.BLOCKED
                                || second.getState() == Thread.State.TERMINATED);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                }

                @Override
                public void onRemoved(Object element) {
                }

                @Override
                public void onCleared() {
                }
            });

            first.start();
            first.join(SECONDS.toMillis(10));
            second.join(SECONDS.toMillis(10));

            assertThat(secondStarted).isTrue();
            assertThat(results).containsExactlyInAnyOrder(true, false);
            assertThat(fixture.service.getClosedTrades()).hasSize(1);
            assertThat(fixture.service.findOpenTrade(trade.getId())).isEmpty();
        }
    }

    // A failed read leaves the closure and still completes, so that the archive confirmation is shown; a trade whose
    // closure cannot change is not read
    @Test
    void aReadOfTheClosureWhichFailsOrCannotChangeCompletesWithTheStoredClosure() throws Exception {
        MuSigTrade trade = createMediatedTrade(true, MuSigTradeState.BUYER_CLOSED_TRADE);
        try (MediationFixture fixture = new MediationFixture(trade, false)) {
            fixture.rpc.tradeStatus.set(TradeStatus.newBuilder().setStatus("live").setState("TradeClosed:Cooperative")
                    .build());
            fixture.initialize();
            awaitCondition(() -> fixture.rpc.tradeStatusCalls.get() == 1);
            fixture.rpc.tradeStatus.set(Status.UNAVAILABLE.asRuntimeException());

            fixture.service.rereadClosureOfClosedTrade(trade).get(5, SECONDS);

            assertThat(fixture.rpc.tradeStatusCalls.get()).isEqualTo(2);
            assertThat(trade.getClosureState()).isEqualTo(MuSigTradeState.BUYER_CLOSED_TRADE);
        }
        MuSigTrade failed = createMediatedTrade(true, MuSigTradeState.FAILED);
        try (MediationFixture fixture = new MediationFixture(failed, false)) {
            fixture.initialize();
            int calls = fixture.rpc.tradeStatusCalls.get();

            fixture.service.rereadClosureOfClosedTrade(failed).get(5, SECONDS);

            assertThat(fixture.rpc.tradeStatusCalls.get()).isEqualTo(calls);
        }
    }

    // The status was requested before a step wrote the marker. Decided on the new commit position, the missing trade
    // would raise the alert of a committed trade which musigd lost
    @Test
    void aResumeWhoseTradeWentOnDuringTheStatusCallDecidesNothing() throws Exception {
        MuSigTrade trade = createMediatedTrade(true, MuSigTradeState.MAKER_INITIALIZED_TRADE_AND_CREATED_NONCE_SHARES);
        try (MediationFixture fixture = new MediationFixture(trade, false)) {
            fixture.rpc.tradeStatus.set(MusigdTestFailures.failure(Status.Code.NOT_FOUND,
                    Reason.REASON_TRADE_NOT_FOUND, Outcome.OUTCOME_NOT_APPLIED_PERMANENT));
            fixture.rpc.beforeTradeStatusAnswer.set(() -> trade.markDepositSigningStarted(System.currentTimeMillis()));

            fixture.initialize();

            assertThat(fixture.rpc.tradeStatusCalls.get()).isEqualTo(1);
            assertThat(trade.isCommitted()).isTrue();
            assertThat(trade.daemonStatusAlertObservable().get()).isFalse();
            assertThat(trade.getTradeState()).isEqualTo(MuSigTradeState.MAKER_INITIALIZED_TRADE_AND_CREATED_NONCE_SHARES);
        }
    }

    // The same window for a new state without a move of the commit position: decided on the new state, the missing
    // trade would raise the alert of a committed trade which musigd lost
    @Test
    void aResumeWhoseTradeChangedStateDuringTheStatusCallDecidesNothing() throws Exception {
        MuSigTrade trade = createMediatedTrade(true, MuSigTradeState.MAKER_RECEIVED_ACCOUNT_PAYLOAD_AND_DEPOSIT_TX);
        try (MediationFixture fixture = new MediationFixture(trade, false)) {
            fixture.rpc.tradeStatus.set(MusigdTestFailures.failure(Status.Code.NOT_FOUND,
                    Reason.REASON_TRADE_NOT_FOUND, Outcome.OUTCOME_NOT_APPLIED_PERMANENT));
            fixture.rpc.beforeTradeStatusAnswer.set(() -> fixture.service.getTradeProtocolById().get(trade.getId())
                    .handle(new DepositTxConfirmedEvent()));

            fixture.initialize();

            assertThat(fixture.rpc.tradeStatusCalls.get()).isEqualTo(1);
            assertThat(trade.getTradeState()).isEqualTo(MuSigTradeState.DEPOSIT_TX_CONFIRMED);
            assertThat(trade.daemonStatusAlertObservable().get()).isFalse();
        }
    }

    // A live trade goes on without the alert, and a failed status call decides nothing
    @Test
    void aResumedLiveTradeGoesOnWithoutTheAlert() throws Exception {
        MuSigTrade trade = createMediatedTrade(true, MuSigTradeState.DEPOSIT_TX_CONFIRMED);
        try (MediationFixture fixture = new MediationFixture(trade, false)) {
            fixture.rpc.tradeStatus.set(TradeStatus.newBuilder().setStatus("live").setState("Deposit").build());

            fixture.initialize();

            assertThat(fixture.rpc.tradeStatusCalls.get()).isEqualTo(1);
            assertThat(trade.getTradeState()).isEqualTo(MuSigTradeState.DEPOSIT_TX_CONFIRMED);
            assertThat(trade.daemonStatusAlertObservable().get()).isFalse();
        }
        MuSigTrade unanswered = createMediatedTrade(true, MuSigTradeState.MAKER_INITIALIZED_TRADE_AND_CREATED_NONCE_SHARES);
        try (MediationFixture fixture = new MediationFixture(unanswered, false)) {
            fixture.initialize();

            assertThat(fixture.rpc.tradeStatusCalls.get()).isEqualTo(1);
            assertThat(unanswered.getTradeState())
                    .isEqualTo(MuSigTradeState.MAKER_INITIALIZED_TRADE_AND_CREATED_NONCE_SHARES);
        }
    }

    // A trade with a kept step reconciles that step instead; the resume adds no status call of its own
    @Test
    void aResumedTradeWithAKeptStepMakesNoExtraStatusCall() throws Exception {
        MuSigTrade trade = createMediatedTrade(true, MuSigTradeState.DEPOSIT_TX_CONFIRMED);
        trade.setDaemonProblem(problemOfStep("MediationResultAcceptedEvent", MuSigStepDecision.RETRY));
        try (MediationFixture fixture = new MediationFixture(trade, false)) {
            fixture.rpc.tradeStatus.set(TradeStatus.newBuilder().setStatus("degraded").build());

            fixture.initialize();

            assertThat(fixture.rpc.tradeStatusCalls.get()).isZero();
            assertThat(trade.daemonStatusAlertObservable().get()).isFalse();
        }
    }

    // The open trade fixture of the desktop UI harness stores such a trade to show the fee alerts: a RETRY problem of
    // a fee reason, the step of a real event and no queued event. The resume runs the kept step, which changes nothing
    // with an empty event queue, so the problem and its alert stay. The path
    // up to MuSigProtocol.continueTrade does not depend on the role; the trades of this test are makers.
    @ParameterizedTest
    @CsvSource({
            "true, TAKER_INITIALIZED_TRADE, MuSigTakeOfferEvent, FEE_ESTIMATE_STALE, false",
            "true, DEPOSIT_TX_CONFIRMED, DepositTxConfirmedEvent, FEES_TOO_HIGH, true",
            "false, SELLER_RECEIVED_INITIATED_PAYMENT_MESSAGE, DepositTxConfirmedEvent, FEES_TOO_HIGH, true"
    })
    void aRetryProblemOfAFeeReasonWithoutQueuedEventSurvivesTheResume(boolean isBuyer,
                                                                      MuSigTradeState state,
                                                                      String step,
                                                                      MusigdReason reason,
                                                                      boolean committed) throws Exception {
        MuSigTrade trade = createMediatedTrade(isBuyer, state);
        long now = System.currentTimeMillis();
        if (committed) {
            trade.markDepositSigningStarted(now - MINUTES.toMillis(55));
        }
        MuSigDaemonProblem problem = new MuSigDaemonProblem(step, reason, MusigdOutcome.NOT_APPLIED_RETRYABLE,
                MuSigStepDecision.RETRY, 3, now - MINUTES.toMillis(2), now, Optional.empty());
        trade.setDaemonProblem(problem);
        try (MediationFixture fixture = new MediationFixture(trade, false)) {
            fixture.initialize();

            assertThat(trade.getTradeState()).isEqualTo(state);
            assertThat(trade.getEventQueue()).isEmpty();
            assertThat(trade.findDaemonProblem()).contains(problem);
            assertThat(MuSigTradeAlert.find(trade)).contains(MuSigTradeAlert.valueOf(reason.name()));
        }
    }

    // ADR-0009 D5: the rule by which a ready daemon with a new instance ID resumes the trades again; a daemon which is
    // not ready does not. The fixture cannot restart the daemon: the cookie pins its instance ID
    @Test
    void aNewInstanceIdOfAReadyDaemonCountsAsARestart() {
        assertThat(MuSigTradeService.isNewReadyDaemon(Optional.empty(), Optional.of("aa"))).isTrue();
        assertThat(MuSigTradeService.isNewReadyDaemon(Optional.of("aa"), Optional.of("aa"))).isFalse();
        assertThat(MuSigTradeService.isNewReadyDaemon(Optional.of("aa"), Optional.of("bb"))).isTrue();
        assertThat(MuSigTradeService.isNewReadyDaemon(Optional.of("aa"), Optional.empty())).isFalse();
        assertThat(MuSigTradeService.isNewReadyDaemon(Optional.empty(), Optional.empty())).isFalse();
    }

    // A signing step kept after the marker changes no state, so the written marker itself opens the chain watch
    @Test
    void aWrittenMarkerOpensTheChainWatch() throws Exception {
        try (MediationFixture fixture = new MediationFixture(true,
                MuSigTradeState.MAKER_INITIALIZED_TRADE_AND_CREATED_NONCE_SHARES)) {
            assertThat(fixture.rpc.chainStatus).isNotDone();

            fixture.service.persistDepositSigningMarker(fixture.trade, MuSigStepGuard.UNGUARDED);

            assertThat(fixture.rpc.chainStatus.get(5, SECONDS)).isNotNull();
            assertThat(fixture.trade.getTradeState())
                    .isEqualTo(MuSigTradeState.MAKER_INITIALIZED_TRADE_AND_CREATED_NONCE_SHARES);
        }
    }

    // INV-0009-31: the marker is on disk before the service returns, and a failed write is reported
    @Test
    void theMarkerIsWrittenWithACompletedWrite() throws Exception {
        try (MediationFixture fixture = new MediationFixture(true,
                MuSigTradeState.MAKER_INITIALIZED_TRADE_AND_CREATED_NONCE_SHARES)) {
            fixture.service.persistDepositSigningMarker(fixture.trade, MuSigStepGuard.UNGUARDED);

            assertThat(fixture.trade.getDepositSigningStartedDate()).isPresent();
            assertThat(fixture.trade.isCommitted()).isTrue();
            verify(fixture.persistence, atLeastOnce()).persistAsync(any());

            when(fixture.persistence.persistAsync(any()))
                    .thenReturn(CompletableFuture.failedFuture(new IllegalStateException("disk full")));
            assertThatThrownBy(() -> fixture.service.persistDepositSigningMarker(fixture.trade, MuSigStepGuard.UNGUARDED))
                    .isInstanceOf(MuSigTradePersistenceException.class);
            // The marker of the earlier, written attempt stays: the daemon may have signed then
            assertThat(fixture.trade.isCommitted()).isTrue();
        }
    }

    // A write of the client follows the completed marker write (store-write-results.md, "Trade stores"). It does not
    // wait, nor run under the monitor. The marker write is submitted under the monitor, with its copy, as the ordered
    // write takes the lock of the client inside the monitor; the wait for it runs outside
    @Test
    void aWriteOfTheClientFollowsTheCompletedMarkerWrite() throws Exception {
        try (MediationFixture fixture = new MediationFixture(true,
                MuSigTradeState.MAKER_INITIALIZED_TRADE_AND_CREATED_NONCE_SHARES)) {
            ScriptedGuard guard = new ScriptedGuard();
            List<Boolean> writesUnderMonitor = new CopyOnWriteArrayList<>();
            CompletableFuture<Void> followUpWrite = new CompletableFuture<>();
            when(fixture.persistence.persistAsync(any()))
                    .thenAnswer(invocation -> {
                        writesUnderMonitor.add(Thread.holdsLock(guard.monitor));
                        return CompletableFuture.completedFuture(null);
                    })
                    .thenAnswer(invocation -> {
                        writesUnderMonitor.add(Thread.holdsLock(guard.monitor));
                        return followUpWrite;
                    });
            clearInvocations(fixture.persistence);

            fixture.service.persistDepositSigningMarker(fixture.trade, guard);

            assertThat(writesUnderMonitor).containsExactly(true, false);
            assertThat(followUpWrite).isNotDone();
            assertThat(fixture.trade.isCommitted()).isTrue();
        }
    }

    // A failed or timed out marker write gets no write of the client after it: the marker stays in doubt or is taken
    // back as before
    @Test
    void noWriteOfTheClientFollowsAFailedOrTimedOutMarkerWrite() throws Exception {
        try (MediationFixture fixture = new MediationFixture(true,
                MuSigTradeState.MAKER_INITIALIZED_TRADE_AND_CREATED_NONCE_SHARES)) {
            awaitNoWritePending(fixture.service);
            when(fixture.persistence.persistAsync(any()))
                    .thenReturn(CompletableFuture.failedFuture(new IllegalStateException("disk full")));
            clearInvocations(fixture.persistence);

            assertThatThrownBy(() -> fixture.service.persistDepositSigningMarker(fixture.trade, MuSigStepGuard.UNGUARDED))
                    .isInstanceOf(MuSigTradePersistenceException.class);

            assertThat(fixture.service.isWritePending()).isFalse();
            verify(fixture.persistence, times(1)).persistAsync(any());
        }
        try (MediationFixture fixture = new MediationFixture(true,
                MuSigTradeState.MAKER_INITIALIZED_TRADE_AND_CREATED_NONCE_SHARES)) {
            CompletableFuture<Object> pendingWrite = new CompletableFuture<>() {
                @Override
                public Object get(long timeout, TimeUnit unit) throws TimeoutException {
                    throw new TimeoutException("test write still pending");
                }
            };
            awaitNoWritePending(fixture.service);
            doReturn(pendingWrite).when(fixture.persistence).persistAsync(any());
            clearInvocations(fixture.persistence);

            assertThatThrownBy(() -> fixture.service.persistDepositSigningMarker(fixture.trade, MuSigStepGuard.UNGUARDED))
                    .isInstanceOf(MuSigTradePersistenceException.class);

            assertThat(fixture.service.isWritePending()).isFalse();
            verify(fixture.persistence, times(1)).persistAsync(any());
        }
    }

    // A deposit signing step which a peer message started passes no other gate, so the marker step holds it
    // back while the wallet syncs; a committed trade signs what it committed to
    @Test
    void theDepositSigningOfASetupWaitsWhileTheWalletSyncs() throws Exception {
        try (MediationFixture fixture = new MediationFixture(true,
                MuSigTradeState.MAKER_INITIALIZED_TRADE_AND_CREATED_NONCE_SHARES)) {
            fixture.service.onWalletSyncedChanged(false, true);
            awaitNoWritePending(fixture.service);
            clearInvocations(fixture.persistence);

            assertThatThrownBy(() -> fixture.service.persistDepositSigningMarker(fixture.trade, MuSigStepGuard.UNGUARDED))
                    .isInstanceOf(MuSigWalletNotSyncedException.class);

            assertThat(fixture.trade.getDepositSigningStartedDate()).isEmpty();
            assertThat(fixture.trade.isCommitted()).isFalse();
            assertThat(fixture.service.isWritePending()).isFalse();
            verify(fixture.persistence, never()).persistAsync(any());

            fixture.service.onWalletSyncedChanged(true, true);
            fixture.service.persistDepositSigningMarker(fixture.trade, MuSigStepGuard.UNGUARDED);
            assertThat(fixture.trade.isCommitted()).isTrue();

            fixture.service.onWalletSyncedChanged(false, true);
            fixture.service.persistDepositSigningMarker(fixture.trade, MuSigStepGuard.UNGUARDED);
            assertThat(fixture.trade.isCommitted()).isTrue();
        }
    }

    // The copy of the store is taken and submitted under the monitor of the trade, the wait for the write runs outside
    // of it (step-failures.md rule 24)
    @Test
    void theMarkerWriteCopiesTheStoreUnderTheMonitorAndWaitsOutsideOfIt() throws Exception {
        try (MediationFixture fixture = new MediationFixture(true,
                MuSigTradeState.MAKER_INITIALIZED_TRADE_AND_CREATED_NONCE_SHARES)) {
            ScriptedGuard guard = new ScriptedGuard();
            AtomicBoolean submittedUnderMonitor = new AtomicBoolean();
            CompletableFuture<Void> markerWrite = new CompletableFuture<>();
            when(fixture.persistence.persistAsync(any()))
                    .thenAnswer(invocation -> {
                        submittedUnderMonitor.set(Thread.holdsLock(guard.monitor));
                        // The write completes only when it gets the monitor, so a wait under the monitor times out
                        CompletableFuture.runAsync(() -> {
                            synchronized (guard.monitor) {
                                markerWrite.complete(null);
                            }
                        });
                        return markerWrite;
                    })
                    .thenReturn(new CompletableFuture<>());

            fixture.service.persistDepositSigningMarker(fixture.trade, guard);

            assertThat(guard.monitorRuns.get()).isEqualTo(1);
            assertThat(submittedUnderMonitor.get()).isTrue();
            assertThat(markerWrite).isCompleted();
            assertThat(fixture.trade.isCommitted()).isTrue();
        }
    }

    // The guard paths of the real marker step (step-failures.md rule 24). A step which is not current at the start sets
    // no marker and writes nothing
    @Test
    void persistDepositSigningMarker_givenStepNotCurrentAtTheStart_thenNoMarkerAndNoWrite() throws Exception {
        try (MediationFixture fixture = new MediationFixture(true,
                MuSigTradeState.MAKER_INITIALIZED_TRADE_AND_CREATED_NONCE_SHARES)) {
            awaitNoWritePending(fixture.service);
            clearInvocations(fixture.persistence);

            assertThatThrownBy(() -> fixture.service.persistDepositSigningMarker(fixture.trade, new ScriptedGuard(false)))
                    .isInstanceOf(IllegalStateException.class);

            assertThat(fixture.trade.isCommitted()).isFalse();
            assertThat(fixture.service.isWritePending()).isFalse();
            verify(fixture.persistence, never()).persistAsync(any());
        }
    }

    // A step which is not current after the completed write must not sign: the caller gets the exception before the
    // SignDepositTx call, the marker stays on disk and in memory, and the chain watch is not started by this step
    @Test
    void persistDepositSigningMarker_givenStepNotCurrentAfterTheWrite_thenMarkerStaysAndDaemonDoesNotSign() throws Exception {
        try (MediationFixture fixture = new MediationFixture(true,
                MuSigTradeState.MAKER_INITIALIZED_TRADE_AND_CREATED_NONCE_SHARES)) {
            assertThatThrownBy(() -> fixture.service.persistDepositSigningMarker(fixture.trade,
                    new ScriptedGuard(true, false)))
                    .isInstanceOf(IllegalStateException.class)
                    .isNotInstanceOf(MuSigTradePersistenceException.class);

            assertThat(fixture.trade.isCommitted()).isTrue();
            verify(fixture.persistence, atLeastOnce()).persistAsync(any());
            assertThat(fixture.rpc.chainStatus).isNotDone();
        }
    }

    // A failed first write takes the marker back under the monitor of the trade
    @Test
    void persistDepositSigningMarker_givenFailedFirstWrite_thenTheMarkerIsTakenBackUnderTheMonitor() throws Exception {
        try (MediationFixture fixture = new MediationFixture(true,
                MuSigTradeState.MAKER_INITIALIZED_TRADE_AND_CREATED_NONCE_SHARES)) {
            when(fixture.persistence.persistAsync(any()))
                    .thenReturn(CompletableFuture.failedFuture(new IllegalStateException("disk full")));
            ScriptedGuard guard = new ScriptedGuard();

            assertThatThrownBy(() -> fixture.service.persistDepositSigningMarker(fixture.trade, guard))
                    .isInstanceOf(MuSigTradePersistenceException.class);

            assertThat(fixture.trade.isCommitted()).isFalse();
            // The copy for the write and the take-back
            assertThat(guard.monitorRuns.get()).isEqualTo(2);
        }
    }

    // A service which the application has not told about the wallet holds the setups, so a missing wiring fails
    // closed
    @Test
    void aServiceWhichTheApplicationDidNotTellAboutTheWalletHoldsTheSetups() throws Exception {
        MuSigTrade storedTrade = withQueuedErrorReportOfPeer(
                createMediatedTrade(true, MuSigTradeState.MAKER_INITIALIZED_TRADE_AND_CREATED_NONCE_SHARES));
        try (MediationFixture fixture = new MediationFixture(storedTrade, false, true, false)) {
            fixture.rpc.tradeStatus.set(TradeStatus.newBuilder().setStatus("setup").build());

            fixture.initialize();

            assertThat(storedTrade.getEventQueue()).hasSize(1);
            assertThat(fixture.rpc.tradeStatusCalls.get()).isZero();
        }
    }

    // A guard whose answers the test sets; its actions run under a monitor of its own
    private static final class ScriptedGuard implements MuSigStepGuard {
        private final Object monitor = new Object();
        private final Deque<Boolean> currentAnswers = new ArrayDeque<>();
        private final AtomicInteger monitorRuns = new AtomicInteger();

        private ScriptedGuard(Boolean... currentAnswers) {
            this.currentAnswers.addAll(List.of(currentAnswers));
        }

        @Override
        public boolean runIfCurrent(Runnable action) {
            synchronized (monitor) {
                boolean current = currentAnswers.isEmpty() || currentAnswers.removeFirst();
                if (current) {
                    action.run();
                }
                return current;
            }
        }

        @Override
        public void queueStepEvent() {
        }

        @Override
        public void runUnderMonitor(Runnable action) {
            synchronized (monitor) {
                monitorRuns.incrementAndGet();
                action.run();
            }
        }
    }

    // A first marker whose write failed is taken back: the daemon was not called, so SETUP_TTL can still end the trade
    @Test
    void aMarkerWhoseFirstWriteFailedIsTakenBack() throws Exception {
        try (MediationFixture fixture = new MediationFixture(true,
                MuSigTradeState.MAKER_INITIALIZED_TRADE_AND_CREATED_NONCE_SHARES)) {
            when(fixture.persistence.persistAsync(any()))
                    .thenReturn(CompletableFuture.failedFuture(new IllegalStateException("disk full")));

            assertThatThrownBy(() -> fixture.service.persistDepositSigningMarker(fixture.trade, MuSigStepGuard.UNGUARDED))
                    .isInstanceOf(MuSigTradePersistenceException.class);

            assertThat(fixture.trade.getDepositSigningStartedDate()).isEmpty();
            assertThat(fixture.trade.isCommitted()).isFalse();
        }
    }

    // A peer's report during the marker write was kept as one past the commit point. A failed write takes the marker
    // back, so the report ends the setup instead of a retry which signs for a peer whose trade failed
    @Test
    void aPeersReportDuringAFailedFirstMarkerWriteEndsTheSetup() throws Exception {
        try (MediationFixture fixture = new MediationFixture(true,
                MuSigTradeState.MAKER_INITIALIZED_TRADE_AND_CREATED_NONCE_SHARES)) {
            when(fixture.persistence.persistAsync(any())).thenAnswer(invocation -> {
                fixture.trade.setPeersErrorData(TradeProtocolFailure.UNKNOWN, "", "error");
                return CompletableFuture.failedFuture(new IllegalStateException("disk full"));
            });

            Throwable failure = catchThrowable(() ->
                    fixture.service.persistDepositSigningMarker(fixture.trade, MuSigStepGuard.UNGUARDED));

            assertThat(failure).isInstanceOf(IllegalStateException.class)
                    .isNotInstanceOf(MuSigTradePersistenceException.class);
            assertThat(fixture.trade.isCommitted()).isFalse();
            assertThat(MuSigStepFailurePolicy.decide(MuSigCommitPosition.BEFORE_COMMIT_POINT, failure, false))
                    .isEqualTo(MuSigStepDecision.FAIL);
        }
    }

    // A write which only timed out may still reach the disk, so its marker stays and the trade counts as committed
    @Test
    void aMarkerWhoseWriteTimedOutStays() throws Exception {
        try (MediationFixture fixture = new MediationFixture(true,
                MuSigTradeState.MAKER_INITIALIZED_TRADE_AND_CREATED_NONCE_SHARES)) {
            CompletableFuture<Object> pendingWrite = new CompletableFuture<>() {
                @Override
                public Object get(long timeout, TimeUnit unit) throws TimeoutException {
                    throw new TimeoutException("test write still pending");
                }
            };
            doReturn(pendingWrite).when(fixture.persistence).persistAsync(any());

            assertThatThrownBy(() -> fixture.service.persistDepositSigningMarker(fixture.trade, MuSigStepGuard.UNGUARDED))
                    .isInstanceOfSatisfying(MuSigTradePersistenceException.class,
                            e -> assertThat(e.isWriteInDoubt()).isTrue());

            assertThat(fixture.trade.getDepositSigningStartedDate()).isPresent();
            assertThat(fixture.trade.isCommitted()).isTrue();
        }
    }

    // ADR-0005: the daemon's chain watch confirms the DepositTx; a reorg back changes no state
    @Test
    void theDaemonsChainStatusConfirmsTheDepositOnce() throws Exception {
        MuSigTrade trade = createMediatedTrade(true, MuSigTradeState.MAKER_RECEIVED_ACCOUNT_PAYLOAD_AND_DEPOSIT_TX);
        trade.setDepositTxId(EXPLORER_DEPOSIT_TX_ID);
        try (MediationFixture fixture = new MediationFixture(trade, true)) {
            StreamObserver<TradeChainStatus> stream = fixture.rpc.chainStatus.get(5, SECONDS);

            stream.onNext(chainStatus(DEPOSIT_TX_ID_BYTES, 0));
            awaitCondition(() -> trade.depositTxStatusObservable().get() != null);
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));
            assertThat(trade.getTradeState()).isEqualTo(MuSigTradeState.MAKER_RECEIVED_ACCOUNT_PAYLOAD_AND_DEPOSIT_TX);

            stream.onNext(chainStatus(DEPOSIT_TX_ID_BYTES, 1));
            awaitCondition(() -> trade.getTradeState() == MuSigTradeState.DEPOSIT_TX_CONFIRMED);

            stream.onNext(chainStatus(DEPOSIT_TX_ID_BYTES, 0));
            awaitCondition(() -> trade.depositTxStatusObservable().get().confirmations() == 0);
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));
            assertThat(trade.getTradeState()).isEqualTo(MuSigTradeState.DEPOSIT_TX_CONFIRMED);
            assertThat(trade.getEventQueue()).isEmpty();
        }
    }

    // INV-0005-22: every confirmed snapshot before the confirmation fires the event, so a dropped task cannot lose it.
    // A maker without the taker's message moves on with the first one (deposit-confirmation.md rule 8). Neither the
    // later snapshots nor the resume at the lift of a restriction send its account data, as it holds none of the
    // taker's (rule 8a): a taker which withholds its message gets nothing of the maker
    @Test
    void confirmedSnapshotsOfAMakerWithoutTheTakersMessageMoveItOnAndSendNothing() throws Exception {
        MuSigTrade trade = makerWithoutTheTakersMessage();
        try (MediationFixture fixture = new MediationFixture(trade, true)) {
            fixture.rpc.tradeStatus.set(liveDepositStatusWithDeadline());
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));
            MuSigDepositTxTracker tracker = new MuSigDepositTxTracker(false);

            makersSnapshot(fixture, tracker, 1);
            makersSnapshot(fixture, tracker, 2);
            AuthorizedAlertData halt = haltOfTrading();
            fixture.service.getAlertService().getAuthorizedAlertDataSet().add(halt);
            makersSnapshot(fixture, tracker, 3);
            fixture.service.getAlertService().getAuthorizedAlertDataSet().remove(halt);
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));
            makersSnapshot(fixture, tracker, 4);

            assertThat(trade.getTradeState()).isEqualTo(MuSigTradeState.DEPOSIT_TX_CONFIRMED);
            assertThat(trade.getEventQueue()).isEmpty();
            assertThat(trade.getPeer().getAccountPayload()).isEmpty();
            verify(fixture.networkService, never()).confidentialSend(isA(SendAccountPayloadMessage.class), any(),
                    any());
        }
    }

    // deposit-confirmation.md rules 8 and 8a: whichever of the maker's confirmation and the taker's message comes
    // first, the maker ends in DEPOSIT_TX_CONFIRMED and sends its account data once. With the confirmation first the
    // late store sends it at once, without waiting for the next snapshot
    @ParameterizedTest(name = "confirmation first {0}")
    @ValueSource(booleans = {true, false})
    void theMakersAccountDataGoesOutOnceWhicheverOfTheConfirmationAndTheMessageComesFirst(boolean isConfirmationFirst)
            throws Exception {
        MuSigTrade trade = makerWithoutTheTakersMessage();
        try (MediationFixture fixture = new MediationFixture(trade, true)) {
            fixture.rpc.tradeStatus.set(liveDepositStatusWithDeadline());
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));
            MuSigDepositTxTracker tracker = new MuSigDepositTxTracker(false);
            if (isConfirmationFirst) {
                makersSnapshot(fixture, tracker, 1);
                assertThat(trade.getTradeState()).isEqualTo(MuSigTradeState.DEPOSIT_TX_CONFIRMED);
                verify(fixture.networkService, never()).confidentialSend(isA(SendAccountPayloadMessage.class), any(),
                        any());
                fixture.service.onMessage(takersDepositMessage(trade, "deposit-message"));
                fixture.service.awaitTradeTasks(Duration.ofSeconds(5));
            } else {
                fixture.service.onMessage(takersDepositMessage(trade, "deposit-message"));
                fixture.service.awaitTradeTasks(Duration.ofSeconds(5));
                makersSnapshot(fixture, tracker, 1);
            }
            assertThat(trade.getTradeState()).isEqualTo(MuSigTradeState.DEPOSIT_TX_CONFIRMED);
            verify(fixture.networkService, times(1)).confidentialSend(isA(SendAccountPayloadMessage.class),
                    eq(trade.getPeer().getNetworkId()), any());

            makersSnapshot(fixture, tracker, 2);
            fixture.service.onMessage(takersDepositMessage(trade, "copy-1"));
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));

            assertThat(trade.getTradeState()).isEqualTo(MuSigTradeState.DEPOSIT_TX_CONFIRMED);
            assertThat(trade.getEventQueue()).isEmpty();
            verify(fixture.networkService, times(1)).confidentialSend(isA(SendAccountPayloadMessage.class),
                    eq(trade.getPeer().getNetworkId()), any());
        }
    }

    // A maker whose signing step completes with the taker's message and its confirmation both queued applies them in
    // one task. In the order message first the confirmation sends the maker's data, and the send after the store of
    // the message does not repeat it. The queue is filled as the step would leave it, which fixes this order. The test
    // aHeldReplayWithTheTakersQueuedMessageSendsTheMakersDataOnce runs the real path, whose order the queue does not
    // fix
    @Test
    void theTakersMessageWhichAppliesAQueuedConfirmationSendsTheMakersDataOnce() throws Exception {
        MuSigTrade trade = makerWithoutTheTakersMessage();
        try (MediationFixture fixture = new MediationFixture(trade, true)) {
            fixture.rpc.tradeStatus.set(liveDepositStatusWithDeadline());
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));
            trade.setDepositTxStatus(new MuSigDepositTxStatus(EXPLORER_DEPOSIT_TX_ID, 1, 800_150));
            trade.setDepositTxObservationAvailable(true);
            Field field = FsmModel.class.getDeclaredField("eventQueue");
            field.setAccessible(true);
            @SuppressWarnings("unchecked")
            Set<Event> eventQueue = (Set<Event>) field.get(trade);
            eventQueue.add(new DepositTxConfirmedEvent());

            fixture.service.onMessage(takersDepositMessage(trade, "deposit-message"));
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));

            assertThat(trade.getTradeState()).isEqualTo(MuSigTradeState.DEPOSIT_TX_CONFIRMED);
            assertThat(trade.getEventQueue()).isEmpty();
            verify(fixture.networkService, times(1)).confidentialSend(isA(SendAccountPayloadMessage.class),
                    eq(trade.getPeer().getNetworkId()), any());
        }
    }

    // The taker's message which waits in the queue is stored by the run of the queue after the maker's confirmation
    // (or after a kept message C which that snapshot runs). The resend task of the same snapshot runs after them and
    // sends the maker's data, without waiting for the next block. The queue is filled as such a run would find it,
    // which fixes the order confirmation first. The Fsm leaves the message queued in MAKER_CREATED_... only in a store
    // write taken in the middle of a run of the queue, which a restart restores before the resume runs the queue. The
    // test aHeldReplayWithTheTakersQueuedMessageSendsTheMakersDataOnce runs the real path of a kept message C
    @Test
    void aConfirmationWhichStoresTheQueuedMessageOfTheTakerSendsTheMakersDataWithItsSnapshot() throws Exception {
        MuSigTrade trade = makerWithoutTheTakersMessage();
        try (MediationFixture fixture = new MediationFixture(trade, true)) {
            fixture.rpc.tradeStatus.set(liveDepositStatusWithDeadline());
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));
            Field field = FsmModel.class.getDeclaredField("eventQueue");
            field.setAccessible(true);
            @SuppressWarnings("unchecked")
            Set<Event> eventQueue = (Set<Event>) field.get(trade);
            eventQueue.add(takersDepositMessage(trade, "deposit-message"));

            makersSnapshot(fixture, new MuSigDepositTxTracker(false), 1);

            assertThat(trade.getTradeState()).isEqualTo(MuSigTradeState.DEPOSIT_TX_CONFIRMED);
            assertThat(trade.getPeer().getAccountPayload()).isPresent();
            assertThat(trade.getEventQueue()).isEmpty();
            verify(fixture.networkService, times(1)).confidentialSend(isA(SendAccountPayloadMessage.class),
                    eq(trade.getPeer().getNetworkId()), any());
        }
    }

    // A kept step runs its daemon calls outside of the lane of the trade, so a task of the snapshot can run before its
    // run of the queue. The kept step therefore sends the maker's data itself when its run of the queue stored the
    // taker's message. In DEPOSIT_TX_CONFIRMED the Fsm applies that message at once, so only a store which an older
    // build wrote holds it queued there; the test fills the queue so. That fixes the order confirmation first;
    // aHeldReplayWithTheTakersQueuedMessageSendsTheMakersDataOnce runs the real path
    @Test
    void aKeptStepWhichStoresTheQueuedMessageOfTheTakerSendsTheMakersData() throws Exception {
        MuSigTrade trade = makerWithoutTheTakersMessage();
        try (MediationFixture fixture = new MediationFixture(trade, true)) {
            fixture.rpc.tradeStatus.set(liveDepositStatusWithDeadline());
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));
            makersSnapshot(fixture, new MuSigDepositTxTracker(false), 1);
            assertThat(trade.getTradeState()).isEqualTo(MuSigTradeState.DEPOSIT_TX_CONFIRMED);
            Field field = FsmModel.class.getDeclaredField("eventQueue");
            field.setAccessible(true);
            @SuppressWarnings("unchecked")
            Set<Event> eventQueue = (Set<Event>) field.get(trade);
            eventQueue.add(takersDepositMessage(trade, "deposit-message"));

            runKeptStep(fixture);
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));

            assertThat(trade.getPeer().getAccountPayload()).isPresent();
            assertThat(trade.getEventQueue()).isEmpty();
            verify(fixture.networkService, times(1)).confidentialSend(isA(SendAccountPayloadMessage.class),
                    eq(trade.getPeer().getNetworkId()), any());
        }
    }

    // The tail of a kept step whose daemon calls released the lane runs beside the resend task of a confirmed snapshot.
    // The kept step's send waits for the network here, and the task waits on the monitor of the protocol. The check of
    // the copies of this run, the send and its record are one step, so the task sends no second copy. The queue holds
    // the taker's message, so that the tail sends while the task waits. In DEPOSIT_TX_CONFIRMED the Fsm applies that
    // message at once, so only a store which an older build wrote holds it queued there
    @Test
    void aKeptStepBesideTheResendTaskOfASnapshotSendsTheMakersDataOnce() throws Exception {
        MuSigTrade trade = makerWithoutTheTakersMessage();
        try (MediationFixture fixture = new MediationFixture(trade, true)) {
            fixture.rpc.tradeStatus.set(liveDepositStatusWithDeadline());
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));
            MuSigDepositTxTracker tracker = new MuSigDepositTxTracker(false);
            makersSnapshot(fixture, tracker, 1);
            assertThat(trade.getTradeState()).isEqualTo(MuSigTradeState.DEPOSIT_TX_CONFIRMED);
            Field field = FsmModel.class.getDeclaredField("eventQueue");
            field.setAccessible(true);
            @SuppressWarnings("unchecked")
            Set<Event> eventQueue = (Set<Event>) field.get(trade);
            eventQueue.add(takersDepositMessage(trade, "deposit-message"));
            CountDownLatch sendStarted = new CountDownLatch(1);
            CountDownLatch releaseSend = new CountDownLatch(1);
            doAnswer(invocation -> {
                sendStarted.countDown();
                assertThat(releaseSend.await(10, SECONDS)).isTrue();
                return CompletableFuture.completedFuture(new SendMessageResult());
            }).when(fixture.networkService).confidentialSend(isA(SendAccountPayloadMessage.class), any(), any());
            fixture.enableConcurrentProcessing(2);
            MuSigProtocol protocol = fixture.service.getTradeProtocolById().get(trade.getId());

            // Outside of the lane, as after the daemon calls of the step
            Future<?> keptStep = fixture.service.getExecutor().submit(() -> fixture.service.runKeptStep(protocol));
            assertThat(sendStarted.await(10, SECONDS)).isTrue();
            fixture.service.onDepositTxStatus(trade, tracker,
                    new MuSigDepositTxStatus(EXPLORER_DEPOSIT_TX_ID, 2, 800_151));
            awaitMonitorWaiters(protocol, 1);
            releaseSend.countDown();
            keptStep.get(10, SECONDS);
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));

            assertThat(trade.getPeer().getAccountPayload()).isPresent();
            verify(fixture.networkService, times(1)).confidentialSend(isA(SendAccountPayloadMessage.class),
                    eq(trade.getPeer().getNetworkId()), any());
        }
    }

    // The resume of a trade with a kept step asks the daemon for no status, so it reaches the maker's copy at once, in
    // its lane task beside the tail of the kept step which the retry timer runs outside of the lane. The tail's send
    // waits for the network here, and the resume waits on the monitor of the protocol. The resume checks the copies of
    // this run, sends and records under that monitor as well, so it sends no second copy. The queue holds the taker's
    // message, so that the tail sends while the resume waits. In DEPOSIT_TX_CONFIRMED the Fsm applies that message at
    // once, so only a store which an older build wrote holds it queued there
    @Test
    void aResumeBesideTheTailOfAKeptStepSendsTheMakersDataOnce() throws Exception {
        MuSigTrade trade = makerWithoutTheTakersMessage();
        try (MediationFixture fixture = new MediationFixture(trade, true)) {
            fixture.rpc.tradeStatus.set(liveDepositStatusWithDeadline());
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));
            makersSnapshot(fixture, new MuSigDepositTxTracker(false), 1);
            assertThat(trade.getTradeState()).isEqualTo(MuSigTradeState.DEPOSIT_TX_CONFIRMED);
            MuSigProtocol protocol = fixture.service.getTradeProtocolById().get(trade.getId());
            synchronized (protocol) {
                trade.setDaemonProblem(new MuSigDaemonProblem("OtherStep", MusigdReason.UNSPECIFIED,
                        MusigdOutcome.NOT_APPLIED_PERMANENT, MuSigStepDecision.RETRY, 1, 1, 1, Optional.empty()));
            }
            Field field = FsmModel.class.getDeclaredField("eventQueue");
            field.setAccessible(true);
            @SuppressWarnings("unchecked")
            Set<Event> eventQueue = (Set<Event>) field.get(trade);
            eventQueue.add(takersDepositMessage(trade, "deposit-message"));
            CountDownLatch sendStarted = new CountDownLatch(1);
            CountDownLatch releaseSend = new CountDownLatch(1);
            doAnswer(invocation -> {
                sendStarted.countDown();
                assertThat(releaseSend.await(10, SECONDS)).isTrue();
                return CompletableFuture.completedFuture(new SendMessageResult());
            }).when(fixture.networkService).confidentialSend(isA(SendAccountPayloadMessage.class), any(), any());
            fixture.enableConcurrentProcessing(2);

            // Outside of the lane, as the retry timer runs it
            Future<?> keptStep = fixture.service.getExecutor().submit(() -> fixture.service.runKeptStep(protocol));
            assertThat(sendStarted.await(10, SECONDS)).isTrue();
            fixture.service.resumeTrades("test");
            awaitMonitorWaiters(protocol, 1);
            releaseSend.countDown();
            keptStep.get(10, SECONDS);
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));

            assertThat(trade.getPeer().getAccountPayload()).isPresent();
            verify(fixture.networkService, times(1)).confidentialSend(isA(SendAccountPayloadMessage.class),
                    eq(trade.getPeer().getNetworkId()), any());
        }
    }

    // deposit-confirmation.md rule 8b: a copy of the taker's message which reaches a maker that holds the taker's data
    // stores nothing, so its task sends no data. The confirmed snapshot is set on the trade directly, so neither the
    // resume nor the resend task of a snapshot used the copy of this run, and the gates of the copy are open: the next
    // confirmed snapshot sends it
    @Test
    void aCopyOfTheTakersMessageToAMakerWhichHoldsTheTakersDataSendsNothing() throws Exception {
        MuSigTrade trade = makersTrade(false, MuSigTradeState.DEPOSIT_TX_CONFIRMED);
        trade.getPeer().setAccountPayload(AccountPayload.fromProto(MuSigTestTrades.TAKERS_ACCOUNT.toProto(false)));
        try (MediationFixture fixture = new MediationFixture(trade, true)) {
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));
            trade.setDepositTxStatus(new MuSigDepositTxStatus(EXPLORER_DEPOSIT_TX_ID, 1, 800_150));
            trade.setDepositTxObservationAvailable(true);
            assertThat(trade.findDepositPaymentBlocker()).isEmpty();
            assertThat(fixture.service.hasAccountDataCopyRecord(trade.getId())).isFalse();
            verify(fixture.networkService, never()).confidentialSend(isA(SendAccountPayloadMessage.class), any(),
                    any());

            fixture.service.onMessage(takersDepositMessage(trade, "copy-1"));
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));

            assertThat(trade.getTradeState()).isEqualTo(MuSigTradeState.DEPOSIT_TX_CONFIRMED);
            assertThat(trade.getEventQueue()).isEmpty();
            verify(fixture.networkService, never()).confidentialSend(isA(SendAccountPayloadMessage.class), any(),
                    any());

            makersSnapshot(fixture, new MuSigDepositTxTracker(false), 2);
            verify(fixture.networkService, times(1)).confidentialSend(isA(SendAccountPayloadMessage.class),
                    eq(trade.getPeer().getNetworkId()), any());
        }
    }

    // The daemon's chain status stream, as in a running app, gives the first confirmed snapshot of a maker without the
    // taker's message: it moves the maker on (deposit-confirmation.md rule 8) and sends nothing (rule 8a)
    @Test
    void aStreamedConfirmationMovesAMakerWithoutTheTakersMessageOn() throws Exception {
        MuSigTrade trade = makerWithoutTheTakersMessage();
        try (MediationFixture fixture = new MediationFixture(trade, true)) {
            fixture.rpc.tradeStatus.set(liveDepositStatusWithDeadline());
            StreamObserver<TradeChainStatus> stream = fixture.rpc.chainStatus.get(5, SECONDS);

            stream.onNext(chainStatus(DEPOSIT_TX_ID_BYTES, 0));
            awaitCondition(() -> trade.depositTxStatusObservable().get() != null);
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));
            assertThat(trade.getTradeState())
                    .isEqualTo(MuSigTradeState.MAKER_CREATED_PARTIAL_SIGNATURES_AND_SIGNED_DEPOSIT_TX);

            stream.onNext(chainStatus(DEPOSIT_TX_ID_BYTES, 1));
            awaitCondition(() -> trade.getTradeState() == MuSigTradeState.DEPOSIT_TX_CONFIRMED);
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));

            assertThat(trade.getEventQueue()).isEmpty();
            assertThat(trade.getPeer().getAccountPayload()).isEmpty();
            verify(fixture.networkService, never()).confidentialSend(isA(SendAccountPayloadMessage.class), any(),
                    any());
        }
    }

    // deposit-confirmation.md, residual "A reorg which drops the DepositTx after the maker's confirmation leaves the
    // maker's trade open without an end", the case of a final spend of the maker's own deposit inputs: a maker which
    // moved on by its confirmation alone, whose DepositTx a reorg then drops and whose daemon reports RECLAIMED, stays
    // open with the daemon status alert. It sends no data, and its payment and its own Warning Tx stay refused, as the
    // DepositTx has no confirmation
    @Test
    void aMakerMovedOnByItsConfirmationStaysOpenWithTheAlertAfterAReorgAndAReclaim() throws Exception {
        MuSigTrade trade = makerWithoutTheTakersMessage();
        try (MediationFixture fixture = new MediationFixture(trade, true)) {
            fixture.rpc.tradeStatus.set(liveDepositStatusWithDeadline());
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));
            MuSigDepositTxTracker tracker = new MuSigDepositTxTracker(false);
            makersSnapshot(fixture, tracker, 1);
            assertThat(trade.getTradeState()).isEqualTo(MuSigTradeState.DEPOSIT_TX_CONFIRMED);
            fixture.rpc.tradeStatus.set(liveDepositStatusWithDeadline().toBuilder()
                    .setDepositTimeout("RECLAIMED").build());
            int calls = fixture.rpc.tradeStatusCalls.get();

            fixture.service.onDepositTxStatus(trade, tracker,
                    new MuSigDepositTxStatus(EXPLORER_DEPOSIT_TX_ID, 0, 800_151, List.of(), true));
            awaitCondition(() -> fixture.rpc.tradeStatusCalls.get() > calls);
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));

            assertThat(trade.getTradeState()).isEqualTo(MuSigTradeState.DEPOSIT_TX_CONFIRMED);
            assertThat(trade.daemonStatusAlertObservable().get()).isTrue();
            assertThat(trade.findDepositPaymentBlocker()).isPresent();
            assertThat(MuSigOwnWarningTxEligibility.check(trade, Optional.of(BitcoinNetwork.REGTEST)).blocker())
                    .contains(MuSigOwnWarningTxEligibility.Blocker.DEPOSIT_NOT_CONFIRMED);
            verify(fixture.networkService, never()).confidentialSend(isA(SendAccountPayloadMessage.class), any(),
                    any());
        }
    }

    // deposit-confirmation.md, same residual, the case of a taker which spends only its own deposit inputs in the block
    // which replaces the DepositTx: the daemon stopped the deposit timeout at the first block, so it reports neither a
    // deadline nor RECLAIMED. The maker stays open in DEPOSIT_TX_CONFIRMED with the reorg alert and no end, sends no
    // data, and its payment and its own Warning Tx stay refused
    @Test
    void aMakerMovedOnByItsConfirmationStaysOpenWithoutAnEndAfterTheTakersConflictingSpend() throws Exception {
        MuSigTrade trade = makerWithoutTheTakersMessage();
        try (MediationFixture fixture = new MediationFixture(trade, true)) {
            fixture.rpc.tradeStatus.set(liveDepositStatusWithDeadline());
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));
            MuSigDepositTxTracker tracker = new MuSigDepositTxTracker(false);
            makersSnapshot(fixture, tracker, 1);
            assertThat(trade.getTradeState()).isEqualTo(MuSigTradeState.DEPOSIT_TX_CONFIRMED);
            fixture.rpc.tradeStatus.set(liveDepositStatus());
            int calls = fixture.rpc.tradeStatusCalls.get();

            fixture.service.onDepositTxStatus(trade, tracker,
                    new MuSigDepositTxStatus(EXPLORER_DEPOSIT_TX_ID, 0, 800_151, List.of(), true));
            awaitCondition(() -> fixture.rpc.tradeStatusCalls.get() > calls);
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));

            assertThat(trade.getTradeState()).isEqualTo(MuSigTradeState.DEPOSIT_TX_CONFIRMED);
            assertThat(trade.daemonStatusAlertObservable().get()).isNotEqualTo(Boolean.TRUE);
            assertThat(MuSigTradeAlert.find(trade)).contains(MuSigTradeAlert.DEPOSIT_REORGED);
            assertThat(trade.findDepositPaymentBlocker()).isPresent();
            assertThat(MuSigOwnWarningTxEligibility.check(trade, Optional.of(BitcoinNetwork.REGTEST)).blocker())
                    .contains(MuSigOwnWarningTxEligibility.Blocker.DEPOSIT_NOT_CONFIRMED);
            verify(fixture.networkService, never()).confidentialSend(isA(SendAccountPayloadMessage.class), any(),
                    any());
        }
    }

    // A buyer taker which withholds its deposit message can send message E early, which waits at the seller maker.
    // Under a halt the maker's confirmation, a chain fact, moves it on, and the run of the queue which follows keeps
    // message E until the lift. Then E runs: SignSwapTx without the release, and nothing goes to the buyer, as the
    // maker holds none of the taker's account data and only the user's receipt sends message F
    @Test
    void aQueuedMessageEOfTheBuyerWaitsAtTheSellerMakersConfirmationUnderAHaltForTheLift() throws Exception {
        MuSigTrade trade = makerWithoutTheTakersMessage();
        ByteString scalar = ByteString.copyFrom(MuSigTestKeys.scalar(1));
        trade.getPeer().setPeersPartialSignatures(
                bisq.trade.mu_sig.messages.network.mu_sig_data.PartialSignatures.fromProto(
                        bisq.trade.protobuf.PartialSignatures.newBuilder()
                                .setPeersWarningTxBuyerInputPartialSignature(scalar)
                                .setPeersWarningTxSellerInputPartialSignature(scalar)
                                .setPeersRedirectTxInputPartialSignature(scalar)
                                .setPeersClaimTxInputPartialSignature(scalar)
                                .build()));
        try (MediationFixture fixture = new MediationFixture(trade, true)) {
            fixture.rpc.tradeStatus.set(liveDepositStatusWithDeadline());
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));
            fixture.service.onMessage(new PaymentInitiatedMessage_E("message-e", trade.getId(), MuSigProtocol.VERSION,
                    trade.getPeer().getNetworkId(), trade.getMyself().getNetworkId(), MuSigTestKeys.scalar(2)));
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));
            assertThat(trade.getEventQueue()).singleElement().isInstanceOf(PaymentInitiatedMessage_E.class);
            AuthorizedAlertData halt = haltOfTrading();
            fixture.service.getAlertService().getAuthorizedAlertDataSet().add(halt);

            fixture.service.onDepositTxStatus(trade, new MuSigDepositTxTracker(false),
                    new MuSigDepositTxStatus(EXPLORER_DEPOSIT_TX_ID, 1, 800_150));
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));

            assertThat(trade.getTradeState()).isEqualTo(MuSigTradeState.DEPOSIT_TX_CONFIRMED);
            assertThat(fixture.rpc.swapSigning).isNotDone();
            assertThat(trade.getEventQueue()).singleElement().isInstanceOf(PaymentInitiatedMessage_E.class);

            fixture.service.getAlertService().getAuthorizedAlertDataSet().remove(halt);
            StreamObserver<SwapTxSignatureResponse> response = fixture.rpc.swapSigning.get(5, SECONDS);
            assertThat(fixture.rpc.swapSigningRequest.get().getSellerReadyToRelease()).isFalse();
            response.onNext(SwapTxSignatureResponse.getDefaultInstance());
            response.onCompleted();
            awaitCondition(() -> trade.getTradeState() == MuSigTradeState.SELLER_RECEIVED_INITIATED_PAYMENT_MESSAGE);
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));

            assertThat(trade.getEventQueue()).isEmpty();
            assertThat(trade.getMyself().getMySwapTxSignatureResponse()).isEmpty();
            verify(fixture.networkService, never()).confidentialSend(isA(SendAccountPayloadMessage.class), any(),
                    any());
            verify(fixture.networkService, never()).confidentialSend(isA(PaymentReceivedMessage_F.class), any(),
                    any());
        }
    }

    // The real path of a held message C (deposit-confirmation.md rule 13) with the taker's message: the message waits
    // in the queue beside C, and the confirmed snapshot runs C, whose run of the queue applies the taker's message and
    // the confirmation in an order which the queue does not fix. Either order ends in DEPOSIT_TX_CONFIRMED with the
    // taker's data and one copy of the maker's data (rules 8, 8a and 8b). The order changes from run to run, as the
    // hash of the taker's message depends on keys which each run creates, so one run covers one order. The tests above
    // which fill the queue by reflection pin each order
    @Test
    void aHeldReplayWithTheTakersQueuedMessageSendsTheMakersDataOnce() throws Exception {
        MuSigTrade storedTrade = makerRestoredFromTheMarkerWrite(makerWithAccountDataWaitingForMessageC());
        try (MediationFixture fixture = new MediationFixture(storedTrade, false)) {
            fixture.rpc.partialSignaturesGate.set(new CountDownLatch(0));
            fixture.rpc.tradeStatus.set(reclaimStatus("RECLAIMING"));
            fixture.initialize();
            assertReplayIsHeldByTheReclaim(fixture);
            fixture.service.onMessage(takersDepositMessage(storedTrade, "deposit-message"));
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));
            assertThat(storedTrade.getEventQueue()).hasSize(2);

            fixture.rpc.tradeStatus.set(liveDepositStatus());
            fixture.service.onDepositTxStatus(storedTrade, new MuSigDepositTxTracker(false),
                    new MuSigDepositTxStatus("01".repeat(32), 1, 800_150));

            awaitCondition(() -> storedTrade.getTradeState() == MuSigTradeState.DEPOSIT_TX_CONFIRMED);
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));
            assertThat(storedTrade.getPeer().getAccountPayload()).isPresent();
            assertThat(storedTrade.getEventQueue()).isEmpty();
            assertThat(storedTrade.findDaemonProblem()).isEmpty();
            verify(fixture.networkService, times(1)).confidentialSend(isA(SendAccountPayloadMessage.class),
                    eq(storedTrade.getPeer().getNetworkId()), any());
        }
    }

    // A restart between the maker's confirmation and the taker's message loses nothing: the stored maker is past its
    // confirmation, the message stores the data, and the late store sends the maker's data once in the new run
    @Test
    void aRestartBetweenTheMakersConfirmationAndTheTakersMessageSendsTheDataOnce() throws Exception {
        MuSigTrade trade = makerWithoutTheTakersMessage();
        try (MediationFixture fixture = new MediationFixture(trade, true)) {
            fixture.rpc.tradeStatus.set(liveDepositStatusWithDeadline());
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));
            makersSnapshot(fixture, new MuSigDepositTxTracker(false), 1);
            assertThat(trade.getTradeState()).isEqualTo(MuSigTradeState.DEPOSIT_TX_CONFIRMED);
        }
        MuSigTrade restored = MuSigTrade.fromProto(trade.toProto(false));
        restored.setProtocolVersion(MuSigProtocol.VERSION);
        try (MediationFixture fixture = new MediationFixture(restored, true)) {
            fixture.rpc.tradeStatus.set(liveDepositStatusWithDeadline());
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));
            MuSigDepositTxTracker tracker = new MuSigDepositTxTracker(false);
            makersSnapshot(fixture, tracker, 2);
            verify(fixture.networkService, never()).confidentialSend(isA(SendAccountPayloadMessage.class), any(),
                    any());

            fixture.service.onMessage(takersDepositMessage(restored, "deposit-message"));
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));
            makersSnapshot(fixture, tracker, 3);

            assertThat(restored.getTradeState()).isEqualTo(MuSigTradeState.DEPOSIT_TX_CONFIRMED);
            assertThat(restored.getPeer().getAccountPayload()).isPresent();
            verify(fixture.networkService, times(1)).confidentialSend(isA(SendAccountPayloadMessage.class),
                    eq(restored.getPeer().getNetworkId()), any());
        }
    }

    // A stored maker which waited for the taker's message under a build without the move on its confirmation holds
    // no queued confirmation (the store keeps trade messages only). Its first confirmed snapshot after the update
    // moves it on
    @Test
    void aStoredStrandedMakerMovesOnAtItsFirstConfirmedSnapshot() throws Exception {
        MuSigTrade stored = makerWithoutTheTakersMessage();
        MuSigTrade trade = MuSigTrade.fromProto(stored.toProto(false));
        trade.setProtocolVersion(MuSigProtocol.VERSION);
        try (MediationFixture fixture = new MediationFixture(trade, true)) {
            fixture.rpc.tradeStatus.set(liveDepositStatusWithDeadline());
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));
            assertThat(trade.getTradeState())
                    .isEqualTo(MuSigTradeState.MAKER_CREATED_PARTIAL_SIGNATURES_AND_SIGNED_DEPOSIT_TX);

            makersSnapshot(fixture, new MuSigDepositTxTracker(false), 1);

            assertThat(trade.getTradeState()).isEqualTo(MuSigTradeState.DEPOSIT_TX_CONFIRMED);
            assertThat(trade.getEventQueue()).isEmpty();
        }
    }

    // security-auditor r2: a committed trade whose DepositTx stays unconfirmed long after the marker tells the user;
    // the confirmation clears it
    @Test
    void aDepositWithoutConfirmationLongAfterTheMarkerRaisesTheAlertUntilItConfirms() throws Exception {
        MuSigTrade trade = createMediatedTrade(true, MuSigTradeState.MAKER_CREATED_PARTIAL_SIGNATURES_AND_SIGNED_DEPOSIT_TX);
        trade.setDepositTxId(EXPLORER_DEPOSIT_TX_ID);
        trade.markDepositSigningStarted(System.currentTimeMillis()
                - MuSigTradeService.DEPOSIT_CONFIRMATION_OVERDUE_AFTER.toMillis() - 1);
        try (MediationFixture fixture = new MediationFixture(trade, true)) {
            StreamObserver<TradeChainStatus> stream = fixture.rpc.chainStatus.get(5, SECONDS);

            awaitCondition(() -> Boolean.TRUE.equals(trade.depositTxConfirmationOverdueObservable().get()));
            assertThat(MuSigTradeAlert.find(trade)).contains(MuSigTradeAlert.DEPOSIT_NOT_CONFIRMED);

            stream.onNext(chainStatus(DEPOSIT_TX_ID_BYTES, 1));
            awaitCondition(() -> Boolean.FALSE.equals(trade.depositTxConfirmationOverdueObservable().get()));
            assertThat(fixture.service.hasDepositConfirmationOverdueCheck(trade.getId())).isFalse();
        }
    }

    // A fresh marker waits for the deadline, and a removed trade stops the check
    @Test
    void theDepositConfirmationDeadlineFollowsTheMarker() throws Exception {
        assertThat(MuSigTradeService.depositConfirmationOverdueDelay(1_000, 1_000))
                .isEqualTo(MuSigTradeService.DEPOSIT_CONFIRMATION_OVERDUE_AFTER.toMillis());
        assertThat(MuSigTradeService.depositConfirmationOverdueDelay(1_000,
                1_000 + MuSigTradeService.DEPOSIT_CONFIRMATION_OVERDUE_AFTER.toMillis() + 5)).isZero();

        MuSigTrade trade = createMediatedTrade(true, MuSigTradeState.MAKER_CREATED_PARTIAL_SIGNATURES_AND_SIGNED_DEPOSIT_TX);
        trade.markDepositSigningStarted(System.currentTimeMillis());
        try (MediationFixture fixture = new MediationFixture(trade, true)) {
            fixture.rpc.chainStatus.get(5, SECONDS);
            awaitCondition(() -> fixture.service.hasDepositConfirmationOverdueCheck(trade.getId()));
            assertThat(trade.depositTxConfirmationOverdueObservable().get()).isFalse();

            fixture.service.removeTrade(trade);

            assertThat(fixture.service.hasDepositConfirmationOverdueCheck(trade.getId())).isFalse();
        }
    }

    // A confirmation together with a conflicted deposit input does not move the trade
    @Test
    void aConfirmedButConflictedDepositDoesNotConfirmTheTrade() throws Exception {
        MuSigTrade trade = createMediatedTrade(true, MuSigTradeState.MAKER_RECEIVED_ACCOUNT_PAYLOAD_AND_DEPOSIT_TX);
        trade.setDepositTxId(EXPLORER_DEPOSIT_TX_ID);
        try (MediationFixture fixture = new MediationFixture(trade, true)) {
            MuSigDepositTxTracker tracker = new MuSigDepositTxTracker(false);

            fixture.service.onDepositTxStatus(trade, tracker,
                    new MuSigDepositTxStatus(EXPLORER_DEPOSIT_TX_ID, 1, 100, List.of(), true));
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));

            assertThat(trade.getTradeState()).isEqualTo(MuSigTradeState.MAKER_RECEIVED_ACCOUNT_PAYLOAD_AND_DEPOSIT_TX);
            assertThat(trade.getEventQueue()).isEmpty();
            assertThat(MuSigTradeAlert.find(trade)).contains(MuSigTradeAlert.CHAIN_ALERT);

            fixture.service.onDepositTxStatus(trade, tracker, new MuSigDepositTxStatus(EXPLORER_DEPOSIT_TX_ID, 2, 101));

            awaitCondition(() -> trade.getTradeState() == MuSigTradeState.DEPOSIT_TX_CONFIRMED);
        }
    }

    // deposit-confirmation.md rule 13: a snapshot of a trade which waits for the confirmation asks for the trade
    // status. RECLAIMED, the exact value only, fails the trade with DEPOSIT_TIMED_OUT
    @Test
    void aDepositWhichMusigdReclaimedFailsTheTrade() throws Exception {
        MuSigTrade trade = createMediatedTrade(true, MuSigTradeState.MAKER_RECEIVED_ACCOUNT_PAYLOAD_AND_DEPOSIT_TX);
        trade.setDepositTxId(EXPLORER_DEPOSIT_TX_ID);
        try (MediationFixture fixture = new MediationFixture(trade, true)) {
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));
            fixture.rpc.tradeStatus.set(TradeStatus.newBuilder().setStatus("live").setState("Deposit")
                    .setDepositDeadline(800_144).setDepositTimeout("RECLAIMED").build());

            fixture.service.onDepositTxStatus(trade, new MuSigDepositTxTracker(false),
                    new MuSigDepositTxStatus(EXPLORER_DEPOSIT_TX_ID, 0, 800_150, List.of(), true));

            awaitCondition(() -> trade.getTradeState() == MuSigTradeState.FAILED);
            assertThat(trade.getTradeProtocolFailure()).isEqualTo(TradeProtocolFailure.DEPOSIT_TIMED_OUT);
            assertThat(MuSigClosedTrade.isDisputeEvidence(trade)).isFalse();
        }
    }

    // deposit-confirmation.md rule 13, both halves together: a PublishDepositTx kept for DEPOSIT_TIMED_OUT waits for
    // its retry, then the daemon reports RECLAIMED. The trade fails, and the kept publish never runs again
    @Test
    void aKeptPublishPastTheDeadlineEndsWithTheReclaim() throws Exception {
        MuSigTrade trade = createMediatedTrade(true, MuSigTradeState.MAKER_RECEIVED_ACCOUNT_PAYLOAD_AND_DEPOSIT_TX);
        trade.setDepositTxId(EXPLORER_DEPOSIT_TX_ID);
        try (MediationFixture fixture = new MediationFixture(trade, true)) {
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));
            long now = System.currentTimeMillis();
            MuSigDaemonProblem keptPublish = new MuSigDaemonProblem("PublishDepositTxEvent",
                    MusigdReason.DEPOSIT_TIMED_OUT, MusigdOutcome.NOT_APPLIED_PERMANENT, MuSigStepDecision.RETRY, 1,
                    now, now, Optional.empty());
            MuSigProtocol protocol = fixture.service.findProtocol(trade.getId()).orElseThrow();
            synchronized (protocol) {
                trade.setDaemonProblem(keptPublish);
            }
            fixture.service.onStepKept(trade, keptPublish);
            assertThat(fixture.service.hasStepRetry(trade.getId())).isTrue();
            assertThat(MuSigTradeAlert.find(trade)).contains(MuSigTradeAlert.DEPOSIT_TIMED_OUT);

            fixture.rpc.tradeStatus.set(TradeStatus.newBuilder().setStatus("live").setState("Deposit")
                    .setDepositDeadline(800_144).setDepositTimeout("RECLAIMED").build());
            fixture.service.onDepositTxStatus(trade, new MuSigDepositTxTracker(false),
                    new MuSigDepositTxStatus(EXPLORER_DEPOSIT_TX_ID, 0, 800_150, List.of(), true));

            awaitCondition(() -> trade.getTradeState() == MuSigTradeState.FAILED);
            assertThat(trade.getTradeProtocolFailure()).isEqualTo(TradeProtocolFailure.DEPOSIT_TIMED_OUT);
            assertThat(fixture.service.hasStepRetry(trade.getId())).isFalse();
            assertThat(MuSigTradeAlert.find(trade)).isEmpty();
        }
    }
    // deposit-confirmation.md rules 8a and 13: the maker cannot check the DepositTx of the taker's message, so the
    // message with a DepositTx which never confirms moves the maker on through the real handler without its account
    // data. The deposit timeout then fails the trade, and the maker never sent its data
    @Test
    void aMakerWhoseDepositNeverConfirmsFailsWithoutSendingItsAccountData() throws Exception {
        MuSigTrade created = MuSigTestTrades.createTradeWithAccountData(100_000, 0.25, Direction.SELL, true);
        MuSigTrade trade = MuSigTrade.fromProto(created.toProto(false).toBuilder()
                .setState(MuSigTradeState.MAKER_CREATED_PARTIAL_SIGNATURES_AND_SIGNED_DEPOSIT_TX.name()).build());
        trade.setProtocolVersion(MuSigProtocol.VERSION);
        trade.getMyself().setAccountPayload(MuSigTestTrades.MAKERS_ACCOUNT);
        trade.setDepositTxId(EXPLORER_DEPOSIT_TX_ID);
        try (MediationFixture fixture = new MediationFixture(trade, true)) {
            fixture.service.onMessage(new SendAccountPayloadAndDepositTxMessage("deposit-message", trade.getId(),
                    MuSigProtocol.VERSION, trade.getPeer().getNetworkId(), trade.getMyself().getNetworkId(),
                    new ByteArray(new byte[]{1}),
                    AccountPayload.fromProto(MuSigTestTrades.TAKERS_ACCOUNT.toProto(false))));
            awaitCondition(() -> trade.getTradeState() == MuSigTradeState.MAKER_RECEIVED_ACCOUNT_PAYLOAD_AND_DEPOSIT_TX);
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));
            fixture.rpc.tradeStatus.set(TradeStatus.newBuilder().setStatus("live").setState("Deposit")
                    .setDepositDeadline(800_144).setDepositTimeout("RECLAIMED").build());

            fixture.service.onDepositTxStatus(trade, new MuSigDepositTxTracker(false),
                    new MuSigDepositTxStatus(EXPLORER_DEPOSIT_TX_ID, 0, 800_150, List.of(), true));

            awaitCondition(() -> trade.getTradeState() == MuSigTradeState.FAILED);
            assertThat(trade.getTradeProtocolFailure()).isEqualTo(TradeProtocolFailure.DEPOSIT_TIMED_OUT);
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));
            verify(fixture.networkService, never()).confidentialSend(isA(SendAccountPayloadMessage.class), any(),
                    any());
        }
    }

    // deposit-confirmation.md rule 8a: the message of the maker's confirmation can have been lost before the network
    // took it, so a run of the app sends the maker's account data once more. A restart has no snapshot yet, so the
    // copy waits for the first confirmed snapshot of the run. A run resumes its trades several times (musigd ready,
    // wallet synced, musigd restarted, a restriction lifted) and gets a snapshot with each block; they send nothing
    // more, as each copy is a mailbox entry for an offline taker
    @Test
    void aConfirmedMakerSendsItsAccountDataAgainOncePerRunWithTheFirstConfirmedSnapshot() throws Exception {
        MuSigTrade trade = createMediatedTrade(true, MuSigTradeState.DEPOSIT_TX_CONFIRMED);
        trade.getMyself().setAccountPayload(MuSigTestTrades.MAKERS_ACCOUNT);
        trade.setDepositTxId(EXPLORER_DEPOSIT_TX_ID);
        try (MediationFixture fixture = new MediationFixture(trade, true)) {
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));
            verify(fixture.networkService, never()).confidentialSend(isA(SendAccountPayloadMessage.class), any(),
                    any());

            MuSigDepositTxTracker tracker = new MuSigDepositTxTracker(true);
            fixture.service.onDepositTxStatus(trade, tracker,
                    new MuSigDepositTxStatus(EXPLORER_DEPOSIT_TX_ID, 3, 800_152));
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));
            verify(fixture.networkService, times(1)).confidentialSend(isA(SendAccountPayloadMessage.class),
                    eq(trade.getPeer().getNetworkId()), any());

            fixture.service.resumeTrades("wallet synced");
            fixture.service.onDepositTxStatus(trade, tracker,
                    new MuSigDepositTxStatus(EXPLORER_DEPOSIT_TX_ID, 4, 800_153));
            fixture.service.resumeTrades("musigd restarted");
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));

            verify(fixture.networkService, times(1)).confidentialSend(isA(SendAccountPayloadMessage.class),
                    eq(trade.getPeer().getNetworkId()), any());
        }
    }

    // The records of the maker's account data copies of a run hold a trade only while the service has it
    @Test
    void aRemovedTradeLeavesNoRecordOfTheMakersAccountDataCopies() throws Exception {
        MuSigTrade trade = createMediatedTrade(true, MuSigTradeState.DEPOSIT_TX_CONFIRMED);
        trade.getMyself().setAccountPayload(MuSigTestTrades.MAKERS_ACCOUNT);
        trade.setDepositTxId(EXPLORER_DEPOSIT_TX_ID);
        try (MediationFixture fixture = new MediationFixture(trade, true)) {
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));
            fixture.service.onDepositTxStatus(trade, new MuSigDepositTxTracker(true),
                    new MuSigDepositTxStatus(EXPLORER_DEPOSIT_TX_ID, 3, 800_152));
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));
            verify(fixture.networkService, times(1)).confidentialSend(isA(SendAccountPayloadMessage.class),
                    eq(trade.getPeer().getNetworkId()), any());
            fixture.service.onMakersAccountPayloadSentAtConfirmation(trade.getId());
            assertThat(fixture.service.hasAccountDataCopyRecord(trade.getId())).isTrue();

            fixture.service.removeTrade(trade);

            assertThat(fixture.service.hasAccountDataCopyRecord(trade.getId())).isFalse();
        }
    }

    // A resume before the confirmation sends nothing and does not use up the resend of the run: the confirmation
    // sends, a later snapshot sends nothing more, and a later resume of the same run sends one copy
    @Test
    void aResumeBeforeTheConfirmationKeepsTheResendOfTheRun() throws Exception {
        MuSigTrade trade = createMediatedTrade(true, MuSigTradeState.MAKER_RECEIVED_ACCOUNT_PAYLOAD_AND_DEPOSIT_TX);
        trade.getMyself().setAccountPayload(MuSigTestTrades.MAKERS_ACCOUNT);
        trade.setDepositTxId(EXPLORER_DEPOSIT_TX_ID);
        try (MediationFixture fixture = new MediationFixture(trade, true)) {
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));
            verify(fixture.networkService, never()).confidentialSend(isA(SendAccountPayloadMessage.class), any(),
                    any());

            MuSigDepositTxTracker tracker = new MuSigDepositTxTracker(false);
            fixture.service.onDepositTxStatus(trade, tracker,
                    new MuSigDepositTxStatus(EXPLORER_DEPOSIT_TX_ID, 1, 800_150));
            awaitCondition(() -> trade.getTradeState() == MuSigTradeState.DEPOSIT_TX_CONFIRMED);
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));
            fixture.service.onDepositTxStatus(trade, tracker,
                    new MuSigDepositTxStatus(EXPLORER_DEPOSIT_TX_ID, 2, 800_151));
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));
            verify(fixture.networkService, times(1)).confidentialSend(isA(SendAccountPayloadMessage.class), any(),
                    any());

            fixture.service.resumeTrades("wallet synced");
            fixture.service.resumeTrades("musigd restarted");
            fixture.service.onDepositTxStatus(trade, tracker,
                    new MuSigDepositTxStatus(EXPLORER_DEPOSIT_TX_ID, 3, 800_152));
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));

            verify(fixture.networkService, times(2)).confidentialSend(isA(SendAccountPayloadMessage.class), any(),
                    any());
        }
    }

    // A halt of trading does not hold back the maker's confirmation, a chain fact, but its account data, a trade
    // message; the resume at the lift sends it (deposit-confirmation.md rule 8a)
    @Test
    void aHaltOfTradingHoldsBackTheMakersAccountDataUntilTheLift() throws Exception {
        MuSigTrade trade = createMediatedTrade(true, MuSigTradeState.MAKER_RECEIVED_ACCOUNT_PAYLOAD_AND_DEPOSIT_TX);
        trade.getMyself().setAccountPayload(MuSigTestTrades.MAKERS_ACCOUNT);
        trade.setDepositTxId(EXPLORER_DEPOSIT_TX_ID);
        try (MediationFixture fixture = new MediationFixture(trade, true)) {
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));
            AuthorizedAlertData halt = haltOfTrading();
            fixture.service.getAlertService().getAuthorizedAlertDataSet().add(halt);

            fixture.service.onDepositTxStatus(trade, new MuSigDepositTxTracker(false),
                    new MuSigDepositTxStatus(EXPLORER_DEPOSIT_TX_ID, 1, 800_150));
            awaitCondition(() -> trade.getTradeState() == MuSigTradeState.DEPOSIT_TX_CONFIRMED);
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));
            verify(fixture.networkService, never()).confidentialSend(isA(SendAccountPayloadMessage.class), any(),
                    any());

            // The observer of the alerts resumes the trades at once; the resume runs in a task of the trade
            fixture.service.getAlertService().getAuthorizedAlertDataSet().remove(halt);
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));

            verify(fixture.networkService, times(1)).confidentialSend(isA(SendAccountPayloadMessage.class),
                    eq(trade.getPeer().getNetworkId()), any());
        }
    }

    // deposit-confirmation.md rule 8a: the send of the maker's account data to or from a banned profile would fail at
    // once, so the maker does not send and uses no copy of the run. The first confirmed snapshot after the end of the
    // ban sends the data once, as nothing else sends it again in this run
    @ParameterizedTest(name = "{0} banned")
    @ValueSource(strings = {"own profile", "peer"})
    void aBanHoldsBackTheMakersAccountDataUntilAConfirmedSnapshotAfterItsEnd(String banned) throws Exception {
        MuSigTrade trade = createMediatedTrade(true, MuSigTradeState.DEPOSIT_TX_CONFIRMED);
        trade.getMyself().setAccountPayload(MuSigTestTrades.MAKERS_ACCOUNT);
        trade.setDepositTxId(EXPLORER_DEPOSIT_TX_ID);
        NetworkId bannedNetworkId = banned.equals("peer")
                ? trade.getPeer().getNetworkId()
                : trade.getMyself().getNetworkId();
        try (MediationFixture fixture = new MediationFixture(trade, true)) {
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));
            BannedUserProfileData ban = banOf(bannedNetworkId);
            fixture.bannedUserProfileDataSet.add(ban);
            MuSigDepositTxTracker tracker = new MuSigDepositTxTracker(true);
            makersSnapshot(fixture, tracker, 3);
            makersSnapshot(fixture, tracker, 4);
            verify(fixture.networkService, never()).confidentialSend(isA(SendAccountPayloadMessage.class), any(),
                    any());

            fixture.bannedUserProfileDataSet.remove(ban);
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));
            makersSnapshot(fixture, tracker, 5);
            makersSnapshot(fixture, tracker, 6);

            verify(fixture.networkService, times(1)).confidentialSend(isA(SendAccountPayloadMessage.class),
                    eq(trade.getPeer().getNetworkId()), any());
        }
    }

    // deposit-confirmation.md rule 8a: a ban of the peer at the maker's confirmation holds back the send there as well.
    // The confirmation records no send, so the first confirmed snapshot after the end of the ban sends the data once
    @Test
    void aBanAtTheMakersConfirmationHoldsBackItsAccountDataUntilAConfirmedSnapshotAfterItsEnd() throws Exception {
        MuSigTrade trade = createMediatedTrade(true, MuSigTradeState.MAKER_RECEIVED_ACCOUNT_PAYLOAD_AND_DEPOSIT_TX);
        trade.getMyself().setAccountPayload(MuSigTestTrades.MAKERS_ACCOUNT);
        trade.setDepositTxId(EXPLORER_DEPOSIT_TX_ID);
        try (MediationFixture fixture = new MediationFixture(trade, true)) {
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));
            BannedUserProfileData ban = banOf(trade.getPeer().getNetworkId());
            fixture.bannedUserProfileDataSet.add(ban);
            MuSigDepositTxTracker tracker = new MuSigDepositTxTracker(false);
            fixture.service.onDepositTxStatus(trade, tracker,
                    new MuSigDepositTxStatus(EXPLORER_DEPOSIT_TX_ID, 1, 800_150));
            awaitCondition(() -> trade.getTradeState() == MuSigTradeState.DEPOSIT_TX_CONFIRMED);
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));
            verify(fixture.networkService, never()).confidentialSend(isA(SendAccountPayloadMessage.class), any(),
                    any());

            fixture.bannedUserProfileDataSet.remove(ban);
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));
            makersSnapshot(fixture, tracker, 2);
            makersSnapshot(fixture, tracker, 3);

            verify(fixture.networkService, times(1)).confidentialSend(isA(SendAccountPayloadMessage.class),
                    eq(trade.getPeer().getNetworkId()), any());
        }
    }

    // deposit-confirmation.md rule 8a: a maker restricted at its confirmation moves on without the send. When a later
    // snapshot no longer shows the DepositTx confirmed without a conflict, the resume at the lift sends nothing, and
    // the next confirmed snapshot sends the data once, so that the taker is not left without it
    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"unconfirmed", "conflicted"})
    void aMakerRestrictedAtItsConfirmationSendsItsAccountDataOnlyWithAConfirmedSnapshot(String laterSnapshot)
            throws Exception {
        MuSigTrade trade = createMediatedTrade(true, MuSigTradeState.MAKER_RECEIVED_ACCOUNT_PAYLOAD_AND_DEPOSIT_TX);
        trade.getMyself().setAccountPayload(MuSigTestTrades.MAKERS_ACCOUNT);
        trade.setDepositTxId(EXPLORER_DEPOSIT_TX_ID);
        try (MediationFixture fixture = new MediationFixture(trade, true)) {
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));
            AuthorizedAlertData halt = haltOfTrading();
            fixture.service.getAlertService().getAuthorizedAlertDataSet().add(halt);
            MuSigDepositTxTracker tracker = new MuSigDepositTxTracker(false);
            fixture.service.onDepositTxStatus(trade, tracker,
                    new MuSigDepositTxStatus(EXPLORER_DEPOSIT_TX_ID, 1, 800_150));
            awaitCondition(() -> trade.getTradeState() == MuSigTradeState.DEPOSIT_TX_CONFIRMED);
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));

            MuSigDepositTxStatus withoutTheConfirmation = laterSnapshot.equals("unconfirmed")
                    ? new MuSigDepositTxStatus(EXPLORER_DEPOSIT_TX_ID, 0, 800_151)
                    : new MuSigDepositTxStatus(EXPLORER_DEPOSIT_TX_ID, 1, 800_151, List.of(), true);
            fixture.service.onDepositTxStatus(trade, tracker, withoutTheConfirmation);
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));
            fixture.service.getAlertService().getAuthorizedAlertDataSet().remove(halt);
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));
            verify(fixture.networkService, never()).confidentialSend(isA(SendAccountPayloadMessage.class), any(),
                    any());

            fixture.service.onDepositTxStatus(trade, tracker,
                    new MuSigDepositTxStatus(EXPLORER_DEPOSIT_TX_ID, 1, 800_152));
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));
            verify(fixture.networkService, times(1)).confidentialSend(isA(SendAccountPayloadMessage.class),
                    eq(trade.getPeer().getNetworkId()), any());

            fixture.service.onDepositTxStatus(trade, tracker,
                    new MuSigDepositTxStatus(EXPLORER_DEPOSIT_TX_ID, 2, 800_153));
            fixture.service.resumeTrades("wallet synced");
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));
            verify(fixture.networkService, times(1)).confidentialSend(isA(SendAccountPayloadMessage.class),
                    eq(trade.getPeer().getNetworkId()), any());
            assertThat(trade.getTradeState()).isEqualTo(MuSigTradeState.DEPOSIT_TX_CONFIRMED);
        }
    }

    // deposit-confirmation.md rules 8a and 9: a maker which moved on with its confirmation keeps its state when a
    // later snapshot loses the confirmation (a reorg back, or a conflicting spend of a deposit input). Its own Warning
    // Tx is then not offered, and the taker's message which arrives meanwhile stores the data but sends nothing, as
    // the send reads the latest snapshot. The next confirmed snapshot sends the data once
    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"unconfirmed", "conflicted"})
    void aMakerMovedOnByItsConfirmationReleasesNothingOnALaterSnapshotWithoutIt(String laterSnapshot)
            throws Exception {
        MuSigTrade trade = makerWithoutTheTakersMessage();
        try (MediationFixture fixture = new MediationFixture(trade, true)) {
            fixture.rpc.tradeStatus.set(liveDepositStatusWithDeadline());
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));
            MuSigDepositTxTracker tracker = new MuSigDepositTxTracker(false);
            makersSnapshot(fixture, tracker, 1);
            assertThat(trade.getTradeState()).isEqualTo(MuSigTradeState.DEPOSIT_TX_CONFIRMED);

            MuSigDepositTxStatus withoutTheConfirmation = laterSnapshot.equals("unconfirmed")
                    ? new MuSigDepositTxStatus(EXPLORER_DEPOSIT_TX_ID, 0, 800_151)
                    : new MuSigDepositTxStatus(EXPLORER_DEPOSIT_TX_ID, 1, 800_151, List.of(), true);
            fixture.service.onDepositTxStatus(trade, tracker, withoutTheConfirmation);
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));

            assertThat(trade.getTradeState()).isEqualTo(MuSigTradeState.DEPOSIT_TX_CONFIRMED);
            assertThat(MuSigOwnWarningTxEligibility.check(trade, Optional.of(BitcoinNetwork.REGTEST)).blocker())
                    .contains(MuSigOwnWarningTxEligibility.Blocker.DEPOSIT_NOT_CONFIRMED);

            fixture.service.onMessage(takersDepositMessage(trade, "deposit-message"));
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));
            assertThat(trade.getPeer().getAccountPayload()).isPresent();
            verify(fixture.networkService, never()).confidentialSend(isA(SendAccountPayloadMessage.class), any(),
                    any());

            makersSnapshot(fixture, tracker, 2);

            assertThat(trade.getTradeState()).isEqualTo(MuSigTradeState.DEPOSIT_TX_CONFIRMED);
            verify(fixture.networkService, times(1)).confidentialSend(isA(SendAccountPayloadMessage.class),
                    eq(trade.getPeer().getNetworkId()), any());
        }
    }

    // deposit-confirmation.md rule 8: before MAKER_CREATED_PARTIAL_SIGNATURES_AND_SIGNED_DEPOSIT_TX the maker has no
    // move for its confirmation, so the event waits in the queue, for example while the replay of a written-ahead
    // message C is held. A later snapshot without the confirmation drops it, and the next confirmed one fires it again
    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"unconfirmed", "conflicted"})
    void aQueuedConfirmationOfTheMakerIsDroppedByALaterSnapshotWithoutIt(String laterSnapshot) throws Exception {
        MuSigTrade trade = makerBeforeItsConfirmationHasAMove();
        try (MediationFixture fixture = new MediationFixture(trade, true)) {
            fixture.rpc.tradeStatus.set(liveDepositStatusWithDeadline());
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));
            MuSigDepositTxTracker tracker = new MuSigDepositTxTracker(false);
            makersSnapshot(fixture, tracker, 1);
            assertThat(trade.getEventQueue()).anyMatch(DepositTxConfirmedEvent.class::isInstance);

            MuSigDepositTxStatus withoutTheConfirmation = laterSnapshot.equals("unconfirmed")
                    ? new MuSigDepositTxStatus(EXPLORER_DEPOSIT_TX_ID, 0, 800_151)
                    : new MuSigDepositTxStatus(EXPLORER_DEPOSIT_TX_ID, 1, 800_151, List.of(), true);
            fixture.service.onDepositTxStatus(trade, tracker, withoutTheConfirmation);
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));
            assertThat(trade.getEventQueue()).noneMatch(DepositTxConfirmedEvent.class::isInstance);

            makersSnapshot(fixture, tracker, 2);
            assertThat(trade.getTradeState())
                    .isEqualTo(MuSigTradeState.MAKER_INITIALIZED_TRADE_AND_CREATED_NONCE_SHARES);
            assertThat(trade.getEventQueue()).anyMatch(DepositTxConfirmedEvent.class::isInstance);
        }
    }

    // deposit-confirmation.md rule 8: a full executor delays the drop task of an unconfirmed snapshot until after a
    // newer confirmed one. The late drop reads the latest snapshot and keeps the queued confirmation
    @Test
    void aLateDropOfTheMakersQueuedConfirmationKeepsItWhenTheLatestSnapshotIsConfirmed() throws Exception {
        MuSigTrade trade = makerBeforeItsConfirmationHasAMove();
        try (MediationFixture fixture = new MediationFixture(trade, true)) {
            fixture.rpc.tradeStatus.set(liveDepositStatusWithDeadline());
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));
            MuSigDepositTxTracker tracker = new MuSigDepositTxTracker(false);
            makersSnapshot(fixture, tracker, 1);
            assertThat(trade.getEventQueue()).anyMatch(DepositTxConfirmedEvent.class::isInstance);

            ThreadPoolExecutor executor = (ThreadPoolExecutor) fixture.service.getExecutor();
            CountDownLatch release = new CountDownLatch(1);
            try {
                fillExecutor(executor, release);
                fixture.service.onDepositTxStatus(trade, tracker,
                        new MuSigDepositTxStatus(EXPLORER_DEPOSIT_TX_ID, 0, 800_151));
                assertThat(fixture.service.getWaitingResubmissions()).isPositive();
            } finally {
                release.countDown();
            }
            awaitCondition(() -> executor.getQueue().isEmpty());
            fixture.service.onDepositTxStatus(trade, tracker,
                    new MuSigDepositTxStatus(EXPLORER_DEPOSIT_TX_ID, 1, 800_152));
            awaitCondition(() -> fixture.service.getWaitingResubmissions() == 0);
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));

            assertThat(trade.getTradeState())
                    .isEqualTo(MuSigTradeState.MAKER_INITIALIZED_TRADE_AND_CREATED_NONCE_SHARES);
            assertThat(trade.getEventQueue()).anyMatch(DepositTxConfirmedEvent.class::isInstance);
        }
    }

    // A maker in MAKER_CREATED_PARTIAL_SIGNATURES_AND_SIGNED_DEPOSIT_TX with its own account data and the txid of
    // its DepositTx, which has not got the taker's message
    private static MuSigTrade makerWithoutTheTakersMessage() throws Exception {
        MuSigTrade created = MuSigTestTrades.createTradeWithAccountData(100_000, 0.25, Direction.SELL, true);
        MuSigTrade trade = MuSigTrade.fromProto(created.toProto(false).toBuilder()
                .setState(MuSigTradeState.MAKER_CREATED_PARTIAL_SIGNATURES_AND_SIGNED_DEPOSIT_TX.name()).build());
        trade.setProtocolVersion(MuSigProtocol.VERSION);
        trade.getMyself().setAccountPayload(MuSigTestTrades.MAKERS_ACCOUNT);
        trade.setDepositTxId(EXPLORER_DEPOSIT_TX_ID);
        return trade;
    }

    // A maker which answered message A and waits for the taker's message C, with the salted hashes of both account
    // payloads in its contract, so that it takes the taker's real data
    private static MuSigTrade makerWithAccountDataWaitingForMessageC() throws Exception {
        MuSigTrade created = MuSigTestTrades.createTradeWithAccountData(100_000, 0.25, Direction.SELL, true);
        MuSigTrade trade = MuSigTrade.fromProto(created.toProto(false).toBuilder()
                .setState(MuSigTradeState.MAKER_INITIALIZED_TRADE_AND_CREATED_NONCE_SHARES.name()).build());
        trade.setProtocolVersion(MuSigProtocol.VERSION);
        trade.getMyself().setAccountPayload(MuSigTestTrades.MAKERS_ACCOUNT);
        trade.getMyself().setMyNonceSharesMessage(
                bisq.trade.mu_sig.messages.grpc.NonceSharesMessage.fromProto(testNonceShares()));
        trade.setBurningmanSnapshot(MuSigTestTrades.SNAPSHOT);
        return trade;
    }

    // A maker past its write-ahead marker in MAKER_INITIALIZED_TRADE_AND_CREATED_NONCE_SHARES, which has no move for
    // its confirmation
    private static MuSigTrade makerBeforeItsConfirmationHasAMove() throws Exception {
        MuSigTrade created = MuSigTestTrades.createTradeWithAccountData(100_000, 0.25, Direction.SELL, true);
        MuSigTrade trade = MuSigTrade.fromProto(created.toProto(false).toBuilder()
                .setState(MuSigTradeState.MAKER_INITIALIZED_TRADE_AND_CREATED_NONCE_SHARES.name()).build());
        trade.setProtocolVersion(MuSigProtocol.VERSION);
        trade.getMyself().setAccountPayload(MuSigTestTrades.MAKERS_ACCOUNT);
        trade.setDepositTxId(EXPLORER_DEPOSIT_TX_ID);
        trade.markDepositSigningStarted(System.currentTimeMillis());
        return trade;
    }

    private static TradeStatus liveDepositStatusWithDeadline() {
        return TradeStatus.newBuilder().setStatus("live").setState("Deposit").setDepositDeadline(900_000).build();
    }

    // A snapshot of the maker's DepositTx with the confirmations, and the tasks which it started
    private static void makersSnapshot(MediationFixture fixture, MuSigDepositTxTracker tracker, int confirmations)
            throws Exception {
        fixture.service.onDepositTxStatus(fixture.trade, tracker,
                new MuSigDepositTxStatus(EXPLORER_DEPOSIT_TX_ID, confirmations, 800_149 + confirmations));
        fixture.service.awaitTradeTasks(Duration.ofSeconds(5));
    }

    // deposit-confirmation.md rule 8a: a restriction can hold the taker alone (a minimum version which only its build
    // fails), or end at the maker first, whose resume at the lift sends the data while the taker is still halted. The
    // taker of a confirmed trade stores the data anyway, as that only stores data which the contract's hash checks.
    // Every money step stays refused until the restriction ends
    @ParameterizedTest(name = "{0}, buyer {1}")
    @MethodSource("restrictionsOfTheTaker")
    void aRestrictedTakerStoresTheMakersLateAccountDataAndKeepsItsMoneyStepsRefused(String restrictionName,
                                                                                   boolean isBuyer) throws Exception {
        AuthorizedAlertData restriction = restrictionName.equals("halt") ? haltOfTrading() : minimumVersionForTrading();
        MuSigTradeState state = isBuyer
                ? MuSigTradeState.DEPOSIT_TX_CONFIRMED
                : MuSigTradeState.SELLER_RECEIVED_INITIATED_PAYMENT_MESSAGE;
        MuSigTrade trade = takersTradeWithoutTheMakersAccountData(isBuyer, state);
        try (MediationFixture fixture = new MediationFixture(trade, true)) {
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));
            trade.setDepositTxStatus(new MuSigDepositTxStatus("ab".repeat(32), 1, 100));
            fixture.service.getAlertService().getAuthorizedAlertDataSet().add(restriction);

            fixture.service.onMessage(makersAccountPayloadMessage(trade, trade.getPeer().getNetworkId()));
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));

            assertThat(trade.getPeer().getAccountPayload()).hasValueSatisfying(payload ->
                    assertThat(payload.getId()).isEqualTo(MuSigTestTrades.MAKERS_ACCOUNT.getId()));
            assertThat(trade.getTradeState()).isEqualTo(state);
            assertThat(trade.getEventQueue()).isEmpty();
            if (isBuyer) {
                assertThatThrownBy(() -> fixture.service.paymentInitiated(trade))
                        .isInstanceOf(TradeRestrictedException.class);
            } else {
                assertThatThrownBy(() -> fixture.service.paymentReceiptConfirmed(trade, NO_LATE_ACKNOWLEDGEMENT))
                        .isInstanceOf(TradeRestrictedException.class);
            }
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));
            assertThat(trade.getTradeState()).isEqualTo(state);
            assertThat(fixture.rpc.partialSignaturesCalls).as("no event reached the protocol").hasValue(0);
            assertThat(fixture.rpc.swapSigning).as("no SignSwapTx").isNotDone();

            fixture.service.getAlertService().getAuthorizedAlertDataSet().remove(restriction);
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));
            if (isBuyer) {
                fixture.service.paymentInitiated(trade);
                fixture.service.awaitTradeTasks(Duration.ofSeconds(5));
                assertThat(fixture.rpc.partialSignaturesCalls).hasValue(1);
            } else {
                showTheDepositConfirmedOnRegtest(trade);
                fixture.service.paymentReceiptConfirmed(trade, NO_LATE_ACKNOWLEDGEMENT);
                assertThat(fixture.rpc.swapSigning.get(5, SECONDS)).isNotNull();
            }
        }
    }

    private static Stream<Arguments> restrictionsOfTheTaker() {
        return Stream.of(Arguments.of("halt", true), Arguments.of("halt", false),
                Arguments.of("minimum version", true), Arguments.of("minimum version", false));
    }

    @Test
    void aRestrictedTakerDropsTheMakersAccountDataFromAnotherSender() throws Exception {
        MuSigTrade trade = takersTradeWithoutTheMakersAccountData(true, MuSigTradeState.DEPOSIT_TX_CONFIRMED);
        try (MediationFixture fixture = new MediationFixture(trade, true)) {
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));
            fixture.service.getAlertService().getAuthorizedAlertDataSet().add(haltOfTrading());

            fixture.service.onMessage(makersAccountPayloadMessage(trade, createNetworkId("third-party", 9995)));
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));

            assertThat(trade.getPeer().getAccountPayload()).isEmpty();
            assertThat(trade.getTradeState()).isEqualTo(MuSigTradeState.DEPOSIT_TX_CONFIRMED);
        }
    }

    // deposit-confirmation.md rule 8c: a taker without the maker's account data sends its deposit message again, as
    // the maker can have lost it. The first copy waits 10 minutes after the first snapshot of the run which allows
    // it, as the maker's data can still wait in the mailbox at a start. Then one copy per 12 hours, with no end while
    // the conditions hold, as the maker can come back after the mailbox expired
    @ParameterizedTest(name = "buyer {0}")
    @ValueSource(booleans = {true, false})
    void theTakerSendsItsDepositMessageAgainTenMinutesIntoTheRunAndThenEveryTwelveHours(boolean isBuyer)
            throws Exception {
        MuSigTrade trade = takerWithoutTheMakersAccountDataForTheCopy(isBuyer);
        try (MediationFixture fixture = new MediationFixture(trade, true)) {
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));
            MuSigDepositTxTracker tracker = new MuSigDepositTxTracker(true);
            takersSnapshot(fixture, tracker, 3);
            fixture.clock.addAndGet(Duration.ofMinutes(9).toMillis());
            takersSnapshot(fixture, tracker, 4);
            assertThat(sentDepositMessages(fixture)).isEmpty();

            fixture.clock.addAndGet(Duration.ofMinutes(1).toMillis());
            takersSnapshot(fixture, tracker, 5);
            assertThat(sentDepositMessages(fixture)).singleElement().satisfies(copy -> {
                assertThat(copy.getReceiver()).isEqualTo(trade.getPeer().getNetworkId());
                assertThat(copy.getAccountPayload()).isEqualTo(MuSigTestTrades.TAKERS_ACCOUNT);
            });

            fixture.clock.addAndGet(Duration.ofHours(12).minusMinutes(1).toMillis());
            takersSnapshot(fixture, tracker, 6);
            assertThat(sentDepositMessages(fixture)).hasSize(1);
            fixture.clock.addAndGet(Duration.ofMinutes(1).toMillis());
            takersSnapshot(fixture, tracker, 7);
            assertThat(sentDepositMessages(fixture)).hasSize(2);

            fixture.clock.addAndGet(Duration.ofDays(10).toMillis());
            takersSnapshot(fixture, tracker, 8);
            List<SendAccountPayloadAndDepositTxMessage> sent = sentDepositMessages(fixture);
            assertThat(sent).hasSize(3);
            assertThat(sent.stream().map(SendAccountPayloadAndDepositTxMessage::getId).distinct()).hasSize(3);
            assertThat(trade.getTradeState()).isEqualTo(MuSigTradeState.DEPOSIT_TX_CONFIRMED);
        }
    }

    // A clock which goes back must not stop the copies: a negative difference counts as due. It sends one copy, and
    // the cadence goes on from it
    @Test
    void aClockWhichWentBackSendsOneCopyAndTheCadenceGoesOnFromIt() throws Exception {
        MuSigTrade trade = takerWithoutTheMakersAccountDataForTheCopy(true);
        try (MediationFixture fixture = new MediationFixture(trade, true)) {
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));
            MuSigDepositTxTracker tracker = new MuSigDepositTxTracker(true);
            takersSnapshot(fixture, tracker, 3);
            fixture.clock.addAndGet(Duration.ofMinutes(10).toMillis());
            takersSnapshot(fixture, tracker, 4);
            assertThat(sentDepositMessages(fixture)).hasSize(1);

            fixture.clock.addAndGet(-Duration.ofDays(1).toMillis());
            takersSnapshot(fixture, tracker, 5);
            assertThat(sentDepositMessages(fixture)).hasSize(2);
            takersSnapshot(fixture, tracker, 6);
            assertThat(sentDepositMessages(fixture)).hasSize(2);

            fixture.clock.addAndGet(Duration.ofHours(12).toMillis());
            takersSnapshot(fixture, tracker, 7);
            assertThat(sentDepositMessages(fixture)).hasSize(3);
        }
    }

    // The maker's account data which arrives in the first minutes of the run, for example from the mailbox at a
    // start, ends the copies before the first one
    @ParameterizedTest(name = "buyer {0}")
    @ValueSource(booleans = {true, false})
    void theMakersAccountDataBeforeTheFirstCopyEndsTheCopies(boolean isBuyer) throws Exception {
        MuSigTrade trade = takerWithoutTheMakersAccountDataForTheCopy(isBuyer);
        try (MediationFixture fixture = new MediationFixture(trade, true)) {
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));
            MuSigDepositTxTracker tracker = new MuSigDepositTxTracker(true);
            takersSnapshot(fixture, tracker, 3);

            fixture.service.onMessage(makersAccountPayloadMessage(trade, trade.getPeer().getNetworkId()));
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));
            assertThat(trade.getPeer().getAccountPayload()).isPresent();
            fixture.clock.addAndGet(Duration.ofMinutes(10).toMillis());
            takersSnapshot(fixture, tracker, 4);
            fixture.clock.addAndGet(Duration.ofHours(12).toMillis());
            takersSnapshot(fixture, tracker, 5);

            assertThat(sentDepositMessages(fixture)).isEmpty();
        }
    }

    // A restricted taker sends no copy, as every other trade message, and the restriction does not use up the slot:
    // the first snapshot after the lift sends the copy which was due
    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"halt", "minimum version"})
    void aRestrictedTakerSendsNoCopyAndSendsAtTheFirstSnapshotAfterTheLift(String restrictionName) throws Exception {
        AuthorizedAlertData restriction = restrictionName.equals("halt") ? haltOfTrading() : minimumVersionForTrading();
        MuSigTrade trade = takerWithoutTheMakersAccountDataForTheCopy(true);
        try (MediationFixture fixture = new MediationFixture(trade, true)) {
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));
            MuSigDepositTxTracker tracker = new MuSigDepositTxTracker(true);
            takersSnapshot(fixture, tracker, 3);
            fixture.service.getAlertService().getAuthorizedAlertDataSet().add(restriction);

            fixture.clock.addAndGet(Duration.ofMinutes(10).toMillis());
            takersSnapshot(fixture, tracker, 4);
            fixture.clock.addAndGet(Duration.ofHours(30).toMillis());
            takersSnapshot(fixture, tracker, 5);
            assertThat(sentDepositMessages(fixture)).isEmpty();

            fixture.service.getAlertService().getAuthorizedAlertDataSet().remove(restriction);
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));
            assertThat(sentDepositMessages(fixture)).isEmpty();
            takersSnapshot(fixture, tracker, 6);

            assertThat(sentDepositMessages(fixture)).hasSize(1);
        }
    }

    // A banned peer or own profile makes the send fail at once, and nothing leaves. The attempt still uses its slot,
    // so that a ban gives one failed attempt per 12 hours and not one per block
    @ParameterizedTest(name = "{0} banned")
    @ValueSource(strings = {"own profile", "peer"})
    void aSendWhichFailsAtOnceForABannedProfileUsesTheSlotOfTheCopy(String banned) throws Exception {
        MuSigTrade trade = takerWithoutTheMakersAccountDataForTheCopy(true);
        NetworkId bannedNetworkId = banned.equals("peer")
                ? trade.getPeer().getNetworkId()
                : trade.getMyself().getNetworkId();
        try (MediationFixture fixture = new MediationFixture(trade, true)) {
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));
            MuSigDepositTxTracker tracker = new MuSigDepositTxTracker(true);
            when(fixture.bannedUserService.isUserProfileBanned(eq(bannedNetworkId))).thenReturn(true);
            takersSnapshot(fixture, tracker, 3);
            fixture.clock.addAndGet(Duration.ofMinutes(10).toMillis());
            takersSnapshot(fixture, tracker, 4);
            assertThat(sentDepositMessages(fixture)).isEmpty();

            when(fixture.bannedUserService.isUserProfileBanned(eq(bannedNetworkId))).thenReturn(false);
            fixture.clock.addAndGet(Duration.ofHours(1).toMillis());
            takersSnapshot(fixture, tracker, 5);
            assertThat(sentDepositMessages(fixture)).isEmpty();

            fixture.clock.addAndGet(Duration.ofHours(11).toMillis());
            takersSnapshot(fixture, tracker, 6);
            assertThat(sentDepositMessages(fixture)).hasSize(1);
        }
    }

    // A copy which the taker cannot build, as its own deposit PSBT is missing, uses its slot as well, so that the
    // error repeats once per 12 hours and not at every block
    @Test
    void aCopyWhichTheTakerCannotBuildUsesItsSlot() throws Exception {
        MuSigTrade trade = takersTradeWithoutTheMakersAccountData(true, MuSigTradeState.DEPOSIT_TX_CONFIRMED);
        try (MediationFixture fixture = new MediationFixture(trade, true)) {
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));
            MuSigDepositTxTracker tracker = new MuSigDepositTxTracker(true);
            takersSnapshot(fixture, tracker, 3);
            fixture.clock.addAndGet(Duration.ofMinutes(10).toMillis());
            takersSnapshot(fixture, tracker, 4);
            assertThat(sentDepositMessages(fixture)).isEmpty();

            trade.getMyself().setMyDepositPsbt(new DepositPsbt(new byte[]{1, 2, 3}));
            fixture.clock.addAndGet(Duration.ofHours(1).toMillis());
            takersSnapshot(fixture, tracker, 5);
            assertThat(sentDepositMessages(fixture)).isEmpty();

            fixture.clock.addAndGet(Duration.ofHours(11).toMillis());
            takersSnapshot(fixture, tracker, 6);
            assertThat(sentDepositMessages(fixture)).hasSize(1);
        }
    }

    // A send which throws uses its slot as well: the network layer can hold the copy already, and a fault which
    // persists must not repeat at every block
    @Test
    void aSendWhichThrowsUsesTheSlotOfTheCopy() throws Exception {
        MuSigTrade trade = takerWithoutTheMakersAccountDataForTheCopy(true);
        try (MediationFixture fixture = new MediationFixture(trade, true)) {
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));
            AtomicBoolean thrown = new AtomicBoolean();
            when(fixture.networkService.confidentialSend(isA(SendAccountPayloadAndDepositTxMessage.class), any(),
                    any())).thenAnswer(invocation -> {
                if (thrown.compareAndSet(false, true)) {
                    throw new IllegalStateException("A fault of the test");
                }
                return CompletableFuture.completedFuture(new SendMessageResult());
            });
            MuSigDepositTxTracker tracker = new MuSigDepositTxTracker(true);
            takersSnapshot(fixture, tracker, 3);
            fixture.clock.addAndGet(Duration.ofMinutes(10).toMillis());
            takersSnapshot(fixture, tracker, 4);
            assertThat(thrown).isTrue();
            // The captured sends count the try which threw
            assertThat(sentDepositMessages(fixture)).hasSize(1);

            fixture.clock.addAndGet(Duration.ofHours(1).toMillis());
            takersSnapshot(fixture, tracker, 5);
            assertThat(sentDepositMessages(fixture)).hasSize(1);

            fixture.clock.addAndGet(Duration.ofHours(11).toMillis());
            takersSnapshot(fixture, tracker, 6);
            assertThat(sentDepositMessages(fixture)).hasSize(2);
        }
    }

    // The copy reads the latest snapshot when its task runs: a full executor delays the task of a confirmed snapshot
    // until after a snapshot without the confirmation, and then it sends nothing
    @Test
    void aCopyWhoseSnapshotLostTheConfirmationBeforeItsTaskRanSendsNothing() throws Exception {
        MuSigTrade trade = takerWithoutTheMakersAccountDataForTheCopy(true);
        try (MediationFixture fixture = new MediationFixture(trade, true)) {
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));
            MuSigDepositTxTracker tracker = new MuSigDepositTxTracker(true);
            takersSnapshot(fixture, tracker, 3);
            fixture.clock.addAndGet(Duration.ofMinutes(10).toMillis());

            ThreadPoolExecutor executor = (ThreadPoolExecutor) fixture.service.getExecutor();
            CountDownLatch release = new CountDownLatch(1);
            try {
                fillExecutor(executor, release);
                fixture.service.onDepositTxStatus(trade, tracker,
                        new MuSigDepositTxStatus(EXPLORER_DEPOSIT_TX_ID, 4, 800_004));
                assertThat(fixture.service.getWaitingResubmissions()).isPositive();
                fixture.service.onDepositTxStatus(trade, tracker,
                        new MuSigDepositTxStatus(EXPLORER_DEPOSIT_TX_ID, 0, 800_005));
            } finally {
                release.countDown();
            }
            awaitCondition(() -> executor.getQueue().isEmpty());
            awaitCondition(() -> fixture.service.getWaitingResubmissions() == 0);
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));
            assertThat(sentDepositMessages(fixture)).isEmpty();

            takersSnapshot(fixture, tracker, 3);
            assertThat(sentDepositMessages(fixture)).hasSize(1);
        }
    }

    // A restart starts a new run, whose first copy waits 10 minutes again, so a restart loop sends no copy per start
    @Test
    void aRestartedServiceWaitsTenMinutesAgainForTheFirstCopy() throws Exception {
        MuSigTrade trade = takerWithoutTheMakersAccountDataForTheCopy(true);
        long restartDate;
        try (MediationFixture fixture = new MediationFixture(trade, true)) {
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));
            MuSigDepositTxTracker tracker = new MuSigDepositTxTracker(true);
            takersSnapshot(fixture, tracker, 3);
            fixture.clock.addAndGet(Duration.ofMinutes(10).toMillis());
            takersSnapshot(fixture, tracker, 4);
            assertThat(sentDepositMessages(fixture)).hasSize(1);
            restartDate = fixture.clock.get() + Duration.ofDays(1).toMillis();
        }

        MuSigTrade restored = MuSigTrade.fromProto(trade.toProto(false));
        try (MediationFixture fixture = new MediationFixture(restored, true)) {
            fixture.clock.set(restartDate);
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));
            MuSigDepositTxTracker tracker = new MuSigDepositTxTracker(true);
            takersSnapshot(fixture, tracker, 3);
            fixture.clock.addAndGet(Duration.ofMinutes(9).toMillis());
            takersSnapshot(fixture, tracker, 4);
            assertThat(sentDepositMessages(fixture)).isEmpty();

            fixture.clock.addAndGet(Duration.ofMinutes(1).toMillis());
            takersSnapshot(fixture, tracker, 5);
            assertThat(sentDepositMessages(fixture)).hasSize(1);
        }
    }

    // A snapshot which allows no copy does not start the wait for the first copy: it starts at the first snapshot
    // which allows one, also when trading was restricted from the start of the run
    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"2 confirmations", "restricted"})
    void aSnapshotWhichAllowsNoCopyDoesNotStartTheFirstDelay(String condition) throws Exception {
        MuSigTrade trade = takerWithoutTheMakersAccountDataForTheCopy(true);
        try (MediationFixture fixture = new MediationFixture(trade, true)) {
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));
            MuSigDepositTxTracker tracker = new MuSigDepositTxTracker(true);
            AuthorizedAlertData halt = haltOfTrading();
            if (condition.equals("restricted")) {
                fixture.service.getAlertService().getAuthorizedAlertDataSet().add(halt);
                takersSnapshot(fixture, tracker, 3);
                fixture.service.getAlertService().getAuthorizedAlertDataSet().remove(halt);
                fixture.service.awaitTradeTasks(Duration.ofSeconds(5));
            } else {
                takersSnapshot(fixture, tracker, 2);
            }

            fixture.clock.addAndGet(Duration.ofMinutes(5).toMillis());
            takersSnapshot(fixture, tracker, 4);
            fixture.clock.addAndGet(Duration.ofMinutes(9).toMillis());
            takersSnapshot(fixture, tracker, 5);
            assertThat(sentDepositMessages(fixture)).isEmpty();

            fixture.clock.addAndGet(Duration.ofMinutes(1).toMillis());
            takersSnapshot(fixture, tracker, 6);
            assertThat(sentDepositMessages(fixture)).hasSize(1);
        }
    }

    // The record of the taker's copies holds a trade only while the service has it
    @Test
    void aRemovedTradeLeavesNoRecordOfTheTakersCopies() throws Exception {
        MuSigTrade trade = takerWithoutTheMakersAccountDataForTheCopy(true);
        try (MediationFixture fixture = new MediationFixture(trade, true)) {
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));
            takersSnapshot(fixture, new MuSigDepositTxTracker(true), 3);
            assertThat(fixture.service.hasAccountDataCopyRecord(trade.getId())).isTrue();

            fixture.service.removeTrade(trade);

            assertThat(fixture.service.hasAccountDataCopyRecord(trade.getId())).isFalse();
        }
    }

    // The taker's message only stores data at a maker past its confirmation, so a restricted maker stores it, keeps
    // its state, sends nothing and keeps its money steps refused; a message of another sender is dropped. The resume
    // at the lift sends the maker's own data once, and a copy stays silent
    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"halt", "minimum version"})
    void aRestrictedMakerOfAConfirmedTradeStoresTheTakersDataAndSendsItsOwnAtTheLift(String restrictionName)
            throws Exception {
        MuSigTrade created = MuSigTestTrades.createTradeWithAccountData(100_000, 0.25, Direction.SELL, true);
        MuSigTrade trade = MuSigTrade.fromProto(created.toProto(false).toBuilder()
                .setState(MuSigTradeState.MAKER_CREATED_PARTIAL_SIGNATURES_AND_SIGNED_DEPOSIT_TX.name()).build());
        trade.setProtocolVersion(MuSigProtocol.VERSION);
        trade.getMyself().setAccountPayload(MuSigTestTrades.MAKERS_ACCOUNT);
        trade.setDepositTxId(EXPLORER_DEPOSIT_TX_ID);
        try (MediationFixture fixture = new MediationFixture(trade, true)) {
            fixture.rpc.tradeStatus.set(TradeStatus.newBuilder().setStatus("live").setState("Deposit")
                    .setDepositDeadline(900_000).build());
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));
            fixture.service.onDepositTxStatus(trade, new MuSigDepositTxTracker(false),
                    new MuSigDepositTxStatus(EXPLORER_DEPOSIT_TX_ID, 1, 800_150));
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));
            AuthorizedAlertData restriction = restrictionName.equals("halt")
                    ? haltOfTrading()
                    : minimumVersionForTrading();
            fixture.service.getAlertService().getAuthorizedAlertDataSet().add(restriction);
            assertThat(trade.getTradeState()).isEqualTo(MuSigTradeState.DEPOSIT_TX_CONFIRMED);
            SendAccountPayloadAndDepositTxMessage valid = takersDepositMessage(trade, "deposit-message");

            fixture.service.onMessage(new SendAccountPayloadAndDepositTxMessage("other-sender", valid.getTradeId(),
                    valid.getProtocolVersion(), createNetworkId("third-party", 9995), valid.getReceiver(),
                    valid.getDepositTx(), valid.getAccountPayload()));
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));
            assertThat(trade.getPeer().getAccountPayload()).isEmpty();

            fixture.service.onMessage(valid);
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));

            assertThat(trade.getPeer().getAccountPayload()).hasValueSatisfying(payload ->
                    assertThat(payload.getId()).isEqualTo(MuSigTestTrades.TAKERS_ACCOUNT.getId()));
            assertThat(trade.getTradeState()).isEqualTo(MuSigTradeState.DEPOSIT_TX_CONFIRMED);
            assertThat(trade.getEventQueue()).isEmpty();
            assertThatThrownBy(() -> fixture.service.paymentReceiptConfirmed(trade, NO_LATE_ACKNOWLEDGEMENT))
                    .isInstanceOf(TradeRestrictedException.class);
            verify(fixture.networkService, never()).confidentialSend(isA(SendAccountPayloadMessage.class),
                    eq(trade.getPeer().getNetworkId()), any());

            fixture.service.getAlertService().getAuthorizedAlertDataSet().remove(restriction);
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));
            verify(fixture.networkService, timeout(5_000).times(1)).confidentialSend(
                    isA(SendAccountPayloadMessage.class), eq(trade.getPeer().getNetworkId()), any());

            fixture.service.onMessage(takersDepositMessage(trade, "copy-1"));
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));

            assertThat(trade.getTradeState()).isEqualTo(MuSigTradeState.DEPOSIT_TX_CONFIRMED);
            assertThat(trade.getEventQueue()).isEmpty();
            verify(fixture.networkService, times(1)).confidentialSend(isA(SendAccountPayloadMessage.class),
                    eq(trade.getPeer().getNetworkId()), any());
        }
    }

    // A copy to another identity of the maker's node is dropped, as every trade message to another identity, and a
    // valid copy which follows still moves the maker on
    @Test
    void aCopyToAnotherIdentityOfTheMakerIsDroppedAndAValidCopyStillApplies() throws Exception {
        MuSigTrade created = MuSigTestTrades.createTradeWithAccountData(100_000, 0.25, Direction.SELL, true);
        MuSigTrade trade = MuSigTrade.fromProto(created.toProto(false).toBuilder()
                .setState(MuSigTradeState.MAKER_CREATED_PARTIAL_SIGNATURES_AND_SIGNED_DEPOSIT_TX.name()).build());
        trade.setProtocolVersion(MuSigProtocol.VERSION);
        trade.getMyself().setAccountPayload(MuSigTestTrades.MAKERS_ACCOUNT);
        trade.setDepositTxId(EXPLORER_DEPOSIT_TX_ID);
        try (MediationFixture fixture = new MediationFixture(trade, true)) {
            fixture.rpc.tradeStatus.set(TradeStatus.newBuilder().setStatus("live").setState("Deposit")
                    .setDepositDeadline(900_000).build());
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));
            SendAccountPayloadAndDepositTxMessage valid = takersDepositMessage(trade, "copy-1");
            SendAccountPayloadAndDepositTxMessage toAnotherIdentity = new SendAccountPayloadAndDepositTxMessage(
                    "copy-2", valid.getTradeId(), valid.getProtocolVersion(), valid.getSender(),
                    createNetworkId("other-identity", 9999), valid.getDepositTx(), valid.getAccountPayload());

            fixture.service.onMessage(toAnotherIdentity);
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));

            assertThat(trade.getTradeState())
                    .isEqualTo(MuSigTradeState.MAKER_CREATED_PARTIAL_SIGNATURES_AND_SIGNED_DEPOSIT_TX);
            assertThat(trade.getPeer().getAccountPayload()).isEmpty();
            assertThat(trade.getEventQueue()).isEmpty();

            fixture.service.onMessage(valid);
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));

            assertThat(trade.getTradeState()).isEqualTo(MuSigTradeState.MAKER_RECEIVED_ACCOUNT_PAYLOAD_AND_DEPOSIT_TX);
            assertThat(trade.getPeer().getAccountPayload()).isPresent();
        }
    }

    // A taker in DEPOSIT_TX_CONFIRMED without the maker's account data, with its own deposit PSBT
    private static MuSigTrade takerWithoutTheMakersAccountDataForTheCopy(boolean isBuyer) throws Exception {
        MuSigTrade trade = takersTradeWithoutTheMakersAccountData(isBuyer, MuSigTradeState.DEPOSIT_TX_CONFIRMED);
        trade.getMyself().setMyDepositPsbt(new DepositPsbt(new byte[]{1, 2, 3}));
        return trade;
    }

    // A confirmed snapshot without a conflict, and the tasks which it started
    private static void takersSnapshot(MediationFixture fixture, MuSigDepositTxTracker tracker, int confirmations)
            throws Exception {
        fixture.service.onDepositTxStatus(fixture.trade, tracker,
                new MuSigDepositTxStatus(EXPLORER_DEPOSIT_TX_ID, confirmations, 800_000 + confirmations));
        fixture.service.awaitTradeTasks(Duration.ofSeconds(5));
    }

    private static List<SendAccountPayloadAndDepositTxMessage> sentDepositMessages(MediationFixture fixture) {
        ArgumentCaptor<EnvelopePayloadMessage> sent = ArgumentCaptor.forClass(EnvelopePayloadMessage.class);
        verify(fixture.networkService, atLeast(0)).confidentialSend(sent.capture(), any(), any());
        return sent.getAllValues().stream()
                .filter(SendAccountPayloadAndDepositTxMessage.class::isInstance)
                .map(SendAccountPayloadAndDepositTxMessage.class::cast)
                .toList();
    }

    // The taker's message as the maker gets it
    private static SendAccountPayloadAndDepositTxMessage takersDepositMessage(MuSigTrade makersTrade, String messageId)
            throws Exception {
        return new SendAccountPayloadAndDepositTxMessage(messageId, makersTrade.getId(), MuSigProtocol.VERSION,
                makersTrade.getPeer().getNetworkId(), makersTrade.getMyself().getNetworkId(),
                new ByteArray(new byte[]{1}), AccountPayload.fromProto(MuSigTestTrades.TAKERS_ACCOUNT.toProto(false)));
    }

    // Only the maker's account data passes the restriction; message E of the buyer moves the seller on, so it is held
    @Test
    void aRestrictedTakerHoldsTheOtherTradeMessagesOfAConfirmedTrade() throws Exception {
        MuSigTrade trade = takersTradeWithoutTheMakersAccountData(false, MuSigTradeState.DEPOSIT_TX_CONFIRMED);
        try (MediationFixture fixture = new MediationFixture(trade, true)) {
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));
            fixture.service.getAlertService().getAuthorizedAlertDataSet().add(haltOfTrading());

            fixture.service.onMessage(new PaymentInitiatedMessage_E("message-e", trade.getId(), MuSigProtocol.VERSION,
                    trade.getPeer().getNetworkId(), trade.getMyself().getNetworkId(), MuSigTestKeys.scalar(2)));
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));

            assertThat(trade.getTradeState()).isEqualTo(MuSigTradeState.DEPOSIT_TX_CONFIRMED);
            assertThat(trade.getEventQueue()).singleElement().isInstanceOf(PaymentInitiatedMessage_E.class);
            assertThat(fixture.rpc.swapSigning).isNotDone();
        }
    }

    // deposit-confirmation.md rule 8b: a build before the rule left the taker's message in the queue of a maker on the
    // Warning path. The resume compares the trade with the daemon first and runs the queue then, so the data is stored.
    // The run of the queue sends the maker's data once, as the DepositTx is confirmed in this run; later confirmed
    // snapshots send nothing more
    @ParameterizedTest(name = "buyer {0}, {1}")
    @MethodSource("makersOnTheWarningPath")
    void aResumeOfAMakerOnTheWarningPathStoresTheQueuedAccountDataOfTheTaker(boolean isBuyer, MuSigTradeState state)
            throws Exception {
        MuSigTrade trade = makersTradeWithTheTakersMessageQueued(isBuyer, state);
        try (MediationFixture fixture = new MediationFixture(trade, false)) {
            fixture.rpc.tradeStatus.set(TradeStatus.newBuilder().setStatus("live")
                    .setState(isBuyer == (state == MuSigTradeState.OWN_WARNING_TX_POSTED)
                            ? "BuyersWarning"
                            : "SellersWarning")
                    .build());
            trade.setDepositTxStatus(new MuSigDepositTxStatus(EXPLORER_DEPOSIT_TX_ID, 3, 800_152));

            fixture.initialize();

            assertThat(trade.findDepositPaymentBlocker()).isEmpty();
            assertThat(trade.getTradeState()).isEqualTo(state);
            assertThat(trade.getPeer().getAccountPayload()).hasValueSatisfying(payload ->
                    assertThat(payload.getId()).isEqualTo(MuSigTestTrades.TAKERS_ACCOUNT.getId()));
            assertThat(trade.getEventQueue()).isEmpty();
            verify(fixture.networkService, times(1)).confidentialSend(isA(SendAccountPayloadMessage.class),
                    eq(trade.getPeer().getNetworkId()), any());

            MuSigDepositTxTracker tracker = new MuSigDepositTxTracker(true);
            fixture.service.onDepositTxStatus(trade, tracker,
                    new MuSigDepositTxStatus(EXPLORER_DEPOSIT_TX_ID, 4, 800_153));
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));
            verify(fixture.networkService, times(1)).confidentialSend(isA(SendAccountPayloadMessage.class),
                    eq(trade.getPeer().getNetworkId()), any());

            fixture.service.onDepositTxStatus(trade, tracker,
                    new MuSigDepositTxStatus(EXPLORER_DEPOSIT_TX_ID, 5, 800_154));
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));
            verify(fixture.networkService, times(1)).confidentialSend(isA(SendAccountPayloadMessage.class), any(),
                    any());
            assertThat(trade.getTradeState()).isEqualTo(state);
        }
    }

    // A trade which musigd closed while the app was not running ends at the status check, before the queue runs, and a
    // final state clears the queue (deposit-confirmation.md, Residual risks)
    @Test
    void aResumeAtWhichTheDaemonClosedTheTradeOfAMakerOnTheWarningPathStoresNoAccountData() throws Exception {
        MuSigTrade trade = makersTradeWithTheTakersMessageQueued(true, MuSigTradeState.PEERS_WARNING_TX_SEEN);
        try (MediationFixture fixture = new MediationFixture(trade, false)) {
            fixture.rpc.tradeStatus.set(TradeStatus.newBuilder().setStatus("live")
                    .setState("TradeClosed:BuyersRedirect").build());

            fixture.initialize();

            assertThat(trade.getTradeState()).isEqualTo(MuSigTradeState.OWN_REDIRECT_CLOSED_TRADE);
            assertThat(trade.getPeer().getAccountPayload()).isEmpty();
            assertThat(trade.getEventQueue()).isEmpty();
        }
    }

    // The maker's late store on the Warning path only stores data, so a restriction lets it run: the message which
    // arrives is stored, and a copy changes nothing. One which waits in the queue from an earlier build is applied
    // when the resume runs the queue, which a restriction holds back
    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"halt", "minimum version"})
    void aRestrictedMakerOnTheWarningPathStoresANewMessageOfTheTakerAndAppliesAQueuedOneLater(String restrictionName)
            throws Exception {
        AuthorizedAlertData restriction = restrictionName.equals("halt") ? haltOfTrading() : minimumVersionForTrading();
        MuSigTrade withoutQueue = makersTrade(true, MuSigTradeState.PEERS_WARNING_TX_SEEN);
        try (MediationFixture fixture = new MediationFixture(withoutQueue, true)) {
            fixture.service.getAlertService().getAuthorizedAlertDataSet().add(restriction);

            fixture.service.onMessage(takersDepositTxMessage(withoutQueue));
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));

            assertThat(withoutQueue.getPeer().getAccountPayload()).hasValueSatisfying(payload ->
                    assertThat(payload.getId()).isEqualTo(MuSigTestTrades.TAKERS_ACCOUNT.getId()));
            assertThat(withoutQueue.getEventQueue()).isEmpty();
            assertThat(withoutQueue.getTradeState()).isEqualTo(MuSigTradeState.PEERS_WARNING_TX_SEEN);

            fixture.service.getAlertService().getAuthorizedAlertDataSet().remove(restriction);
            fixture.service.onMessage(takersDepositTxMessage(withoutQueue));
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));
            assertThat(withoutQueue.getTradeState()).isEqualTo(MuSigTradeState.PEERS_WARNING_TX_SEEN);
            assertThat(withoutQueue.getEventQueue()).isEmpty();
            verify(fixture.networkService, never()).confidentialSend(isA(SendAccountPayloadMessage.class), any(),
                    any());
        }

        MuSigTrade withQueue = makersTradeWithTheTakersMessageQueued(true, MuSigTradeState.PEERS_WARNING_TX_SEEN);
        try (MediationFixture fixture = new MediationFixture(withQueue, false)) {
            fixture.rpc.tradeStatus.set(TradeStatus.newBuilder().setStatus("live").setState("SellersWarning").build());
            fixture.service.getAlertService().getAuthorizedAlertDataSet().add(restriction);
            fixture.initialize();
            assertThat(withQueue.getPeer().getAccountPayload()).isEmpty();
            assertThat(withQueue.getEventQueue()).hasSize(1);

            fixture.service.getAlertService().getAuthorizedAlertDataSet().remove(restriction);
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));

            assertThat(withQueue.getPeer().getAccountPayload()).isPresent();
            assertThat(withQueue.getEventQueue()).isEmpty();
            assertThat(withQueue.getTradeState()).isEqualTo(MuSigTradeState.PEERS_WARNING_TX_SEEN);
        }
    }

    // deposit-confirmation.md rule 8b: the taker's message which a maker on the Warning path stores releases the
    // maker's own data in the task of the message, under the conditions of the resend: not while the latest snapshot
    // is not confirmed, at once while it is, and a copy sends nothing more
    @ParameterizedTest(name = "buyer {0}, {1}")
    @MethodSource("makersOnTheWarningPath")
    void theTakersMessageStoredOnTheWarningPathSendsTheMakersDataInItsTask(boolean isBuyer, MuSigTradeState state)
            throws Exception {
        MuSigTrade trade = makersTrade(isBuyer, state);
        try (MediationFixture fixture = new MediationFixture(trade, true)) {
            MuSigDepositTxTracker tracker = new MuSigDepositTxTracker(true);
            fixture.service.onDepositTxStatus(trade, tracker,
                    new MuSigDepositTxStatus(EXPLORER_DEPOSIT_TX_ID, 0, 800_152));
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));

            fixture.service.onMessage(takersDepositMessage(trade, "deposit-message"));
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));
            assertThat(trade.getPeer().getAccountPayload()).isPresent();
            verify(fixture.networkService, never()).confidentialSend(isA(SendAccountPayloadMessage.class), any(),
                    any());

            fixture.service.onDepositTxStatus(trade, tracker,
                    new MuSigDepositTxStatus(EXPLORER_DEPOSIT_TX_ID, 1, 800_153));
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));
            verify(fixture.networkService, times(1)).confidentialSend(isA(SendAccountPayloadMessage.class),
                    eq(trade.getPeer().getNetworkId()), any());
        }

        MuSigTrade confirmed = makersTrade(isBuyer, state);
        try (MediationFixture fixture = new MediationFixture(confirmed, true)) {
            MuSigDepositTxTracker tracker = new MuSigDepositTxTracker(true);
            fixture.service.onDepositTxStatus(confirmed, tracker,
                    new MuSigDepositTxStatus(EXPLORER_DEPOSIT_TX_ID, 1, 800_152));
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));
            verify(fixture.networkService, never()).confidentialSend(isA(SendAccountPayloadMessage.class), any(),
                    any());

            fixture.service.onMessage(takersDepositMessage(confirmed, "deposit-message"));
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));
            verify(fixture.networkService, times(1)).confidentialSend(isA(SendAccountPayloadMessage.class),
                    eq(confirmed.getPeer().getNetworkId()), any());

            fixture.service.onMessage(takersDepositMessage(confirmed, "copy-1"));
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));
            assertThat(confirmed.getTradeState()).isEqualTo(state);
            verify(fixture.networkService, times(1)).confidentialSend(isA(SendAccountPayloadMessage.class), any(),
                    any());
        }
    }

    private static Stream<Arguments> makersOnTheWarningPath() {
        return Stream.of(true, false).flatMap(isBuyer ->
                Stream.of(MuSigTradeState.OWN_WARNING_TX_POSTED, MuSigTradeState.PEERS_WARNING_TX_SEEN)
                        .map(state -> Arguments.of(isBuyer, state)));
    }

    // A maker whose contract holds the salted hash of MuSigTestTrades.TAKERS_ACCOUNT, without that data
    private static MuSigTrade makersTrade(boolean isBuyer, MuSigTradeState state) throws Exception {
        MuSigTrade created = MuSigTestTrades.createTradeWithAccountData(100_000, 0.25,
                isBuyer ? Direction.BUY : Direction.SELL, true);
        MuSigTrade trade = MuSigTrade.fromProto(created.toProto(false).toBuilder().setState(state.name()).build());
        trade.setProtocolVersion(MuSigProtocol.VERSION);
        trade.getMyself().setAccountPayload(MuSigTestTrades.MAKERS_ACCOUNT);
        trade.setDepositTxId(EXPLORER_DEPOSIT_TX_ID);
        return trade;
    }

    private static MuSigTrade makersTradeWithTheTakersMessageQueued(boolean isBuyer, MuSigTradeState state)
            throws Exception {
        MuSigTrade trade = makersTrade(isBuyer, state);
        MuSigTrade withQueue = withQueued(trade, takersDepositTxMessage(trade));
        assertThat(withQueue.getEventQueue()).hasSize(1);
        return withQueue;
    }

    private static SendAccountPayloadAndDepositTxMessage takersDepositTxMessage(MuSigTrade trade) throws Exception {
        return new SendAccountPayloadAndDepositTxMessage("taker-account-data", trade.getId(), MuSigProtocol.VERSION,
                trade.getPeer().getNetworkId(), trade.getMyself().getNetworkId(), new ByteArray(new byte[]{1}),
                AccountPayload.fromProto(MuSigTestTrades.TAKERS_ACCOUNT.toProto(false)));
    }

    // A taker whose offer and contract hold the salted hash of MuSigTestTrades.MAKERS_ACCOUNT, without that data
    private static MuSigTrade takersTradeWithoutTheMakersAccountData(boolean isBuyer, MuSigTradeState state)
            throws Exception {
        MuSigTrade created = MuSigTestTrades.createTradeWithAccountData(100_000, 0.25,
                isBuyer ? Direction.SELL : Direction.BUY, false);
        MuSigTrade trade = MuSigTrade.fromProto(created.toProto(false).toBuilder().setState(state.name()).build());
        trade.setProtocolVersion(MuSigProtocol.VERSION);
        trade.getMyself().setAccountPayload(MuSigTestTrades.TAKERS_ACCOUNT);
        trade.setDepositTxId(EXPLORER_DEPOSIT_TX_ID);
        return trade;
    }

    // A copy through the wire format, as the network delivers it
    private static SendAccountPayloadMessage makersAccountPayloadMessage(MuSigTrade trade, NetworkId sender)
            throws Exception {
        return new SendAccountPayloadMessage("maker-account-data", trade.getId(), MuSigProtocol.VERSION, sender,
                trade.getMyself().getNetworkId(),
                AccountPayload.fromProto(MuSigTestTrades.MAKERS_ACCOUNT.toProto(false)));
    }

    // The resend follows the daemon's status check of the resume: a trade which musigd closed while the app was not
    // running ends at that check, and its peer gets no account data
    @Test
    void aResumeAtWhichTheDaemonClosedTheTradeSendsNoAccountData() throws Exception {
        MuSigTrade trade = createMediatedTrade(true, MuSigTradeState.BUYER_INITIATED_PAYMENT);
        trade.getMyself().setAccountPayload(MuSigTestTrades.MAKERS_ACCOUNT);
        try (MediationFixture fixture = new MediationFixture(trade, false)) {
            fixture.rpc.tradeStatus.set(TradeStatus.newBuilder().setStatus("live").setState("TradeClosed:Forced")
                    .build());

            fixture.initialize();

            awaitCondition(() -> trade.getTradeState() == MuSigTradeState.BUYER_FORCE_CLOSED_TRADE);
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));
            verify(fixture.networkService, never()).confidentialSend(isA(SendAccountPayloadMessage.class), any(),
                    any());
        }
    }

    // deposit-confirmation.md rule 13, the other outcome: the taker's PublishDepositTx is refused past the deadline
    // (DEPOSIT_TIMED_OUT) and kept with a retry one block interval later. The DepositTx then gets into a block, which
    // ends the timeout: the confirmed snapshot runs the kept publish at once through the real handler, the trade moves
    // on, the alert clears, and the queued confirmation then moves the taker to DEPOSIT_TX_CONFIRMED (rule 8)
    @Test
    void aKeptPublishRunsAgainWhenTheDepositConfirmsFirst() throws Exception {
        MuSigTrade trade = takerWithSignedDepositTx(System.currentTimeMillis());
        try (MediationFixture fixture = new MediationFixture(trade, false)) {
            fixture.rpc.tradeStatus.set(TradeStatus.newBuilder().setStatus("live").setState("Deposit")
                    .setDepositDeadline(800_144).build());
            fixture.rpc.publishDepositTxRefusal.set(MusigdTestFailures.failure(Status.Code.FAILED_PRECONDITION,
                    Reason.REASON_DEPOSIT_TIMED_OUT, Outcome.OUTCOME_NOT_APPLIED_PERMANENT));

            // The resume fires the publish of the signed taker trade, which musigd refuses
            fixture.initialize();
            awaitCondition(() -> fixture.service.hasStepRetry(trade.getId()));
            assertThat(fixture.rpc.publishDepositTxCalls).hasValue(1);
            assertThat(trade.getTradeState()).isEqualTo(MuSigTradeState.TAKER_SIGNED_DEPOSIT_TX);
            assertThat(fixture.service.findStepRetryDelay(trade.getId())).contains(Duration.ofMinutes(10));
            assertThat(MuSigTradeAlert.find(trade)).contains(MuSigTradeAlert.DEPOSIT_TIMED_OUT);

            fixture.rpc.publishDepositTxRefusal.set(null);
            fixture.service.onDepositTxStatus(trade, new MuSigDepositTxTracker(false),
                    new MuSigDepositTxStatus(EXPLORER_DEPOSIT_TX_ID, 1, 800_150));

            awaitCondition(() -> trade.getTradeState() == MuSigTradeState.DEPOSIT_TX_CONFIRMED);
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));
            assertThat(fixture.rpc.publishDepositTxCalls).hasValue(2);
            assertThat(trade.findDaemonProblem()).isEmpty();
            assertThat(fixture.service.hasStepRetry(trade.getId())).isFalse();
            assertThat(MuSigTradeAlert.find(trade)).isEmpty();
            assertThat(trade.getEventQueue()).isEmpty();
            verify(fixture.networkService).confidentialSend(isA(SendAccountPayloadAndDepositTxMessage.class), any(),
                    any());
        }
    }

    // step-failures.md rule 3: a failed write replaces the record of the refused publish, so its alert and its long
    // delay end. Both return with the next answer of musigd, and the queued confirmation applies after the publish
    @Test
    void aFailedWriteReplacesTheDepositTimeoutUntilMusigdAnswersAgain(@TempDir Path dir) throws Exception {
        MuSigTrade trade = takerWithSignedDepositTx(System.currentTimeMillis());
        try (TradeStoreFile storeFile = new TradeStoreFile(dir);
             MediationFixture fixture = new MediationFixture(trade, storeFile)) {
            fixture.rpc.tradeStatus.set(liveDepositStatus());
            fixture.rpc.publishDepositTxRefusal.set(MusigdTestFailures.failure(Status.Code.FAILED_PRECONDITION,
                    Reason.REASON_DEPOSIT_TIMED_OUT, Outcome.OUTCOME_NOT_APPLIED_PERMANENT));
            fixture.initialize();
            awaitCondition(() -> MuSigTradeAlert.find(trade).equals(Optional.of(MuSigTradeAlert.DEPOSIT_TIMED_OUT)));

            // The confirmed snapshot runs the kept publish at once
            storeFile.failWrites();
            fixture.service.onDepositTxStatus(trade, new MuSigDepositTxTracker(false),
                    new MuSigDepositTxStatus(EXPLORER_DEPOSIT_TX_ID, 1, 800_150));
            awaitCondition(() -> isKeptForAFailedWrite(trade) && fixture.service.findStepRetryDelay(trade.getId())
                    .filter(delay -> delay.compareTo(Duration.ofMinutes(1)) <= 0).isPresent());
            assertThat(MuSigTradeAlert.find(trade)).isEmpty();
            assertThat(fixture.rpc.publishDepositTxCalls).hasValue(1);
            synchronized (fixture.protocol()) {
                assertThat(trade.getTradeState()).isEqualTo(MuSigTradeState.TAKER_SIGNED_DEPOSIT_TX);
                assertThat(trade.getEventQueue()).hasAtLeastOneElementOfType(DepositTxConfirmedEvent.class);
            }

            storeFile.restoreDisk();
            awaitCondition(() -> MuSigTradeAlert.find(trade).equals(Optional.of(MuSigTradeAlert.DEPOSIT_TIMED_OUT))
                    && fixture.service.findStepRetryDelay(trade.getId()).equals(Optional.of(Duration.ofMinutes(10))),
                    Duration.ofSeconds(20));
            assertThat(fixture.rpc.publishDepositTxCalls).hasValue(2);

            fixture.rpc.publishDepositTxRefusal.set(null);
            fixture.service.onDepositTxStatus(trade, new MuSigDepositTxTracker(false),
                    new MuSigDepositTxStatus(EXPLORER_DEPOSIT_TX_ID, 2, 800_151));
            awaitCondition(() -> trade.getTradeState() == MuSigTradeState.DEPOSIT_TX_CONFIRMED);
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));
            assertThat(fixture.rpc.publishDepositTxCalls).hasValue(3);
            assertThat(trade.findDaemonProblem()).isEmpty();
            assertThat(MuSigTradeAlert.find(trade)).isEmpty();
            verify(fixture.networkService).confidentialSend(isA(SendAccountPayloadAndDepositTxMessage.class), any(),
                    any());
        }
    }

    // As above for a publish which musigd refused for good: the alert ends and the timer runs until musigd refuses again
    @Test
    void aFailedWriteReplacesTheRefusedPublishUntilMusigdRefusesItAgain(@TempDir Path dir) throws Exception {
        MuSigTrade trade = takerWithSignedDepositTx(System.currentTimeMillis());
        try (TradeStoreFile storeFile = new TradeStoreFile(dir);
             MediationFixture fixture = new MediationFixture(trade, storeFile)) {
            fixture.rpc.tradeStatus.set(liveDepositStatus());
            fixture.rpc.publishDepositTxRefusal.set(MusigdTestFailures.permanent());
            fixture.initialize();
            awaitCondition(() -> MuSigTradeAlert.find(trade).equals(Optional.of(MuSigTradeAlert.STEP_REFUSED)));
            assertThat(fixture.service.hasStepRetry(trade.getId())).isFalse();

            storeFile.failWrites();
            fixture.service.resumeTrades("test");
            awaitCondition(() -> isKeptForAFailedWrite(trade) && fixture.service.hasStepRetry(trade.getId()));
            assertThat(MuSigTradeAlert.find(trade)).isEmpty();
            assertThat(fixture.rpc.publishDepositTxCalls).hasValue(1);

            storeFile.restoreDisk();
            awaitCondition(() -> MuSigTradeAlert.find(trade).equals(Optional.of(MuSigTradeAlert.STEP_REFUSED)),
                    Duration.ofSeconds(20));
            synchronized (fixture.protocol()) {
                assertThat(trade.getTradeState()).isEqualTo(MuSigTradeState.TAKER_SIGNED_DEPOSIT_TX);
                assertThat(fixture.service.hasStepRetry(trade.getId())).isFalse();
                assertThat(trade.getEventQueue()).singleElement().isInstanceOf(PublishDepositTxEvent.class);
            }
            assertThat(fixture.rpc.publishDepositTxCalls).hasValue(2);
        }
    }

    private static boolean isKeptForAFailedWrite(MuSigTrade trade) {
        return trade.findDaemonProblem()
                .filter(problem -> problem.getDecision() == MuSigStepDecision.RETRY
                        && problem.getReason() == MusigdReason.NOT_SENT)
                .isPresent();
    }

    // step-failures.md rule 3: what a restart would find on disk if the process were killed while musigd publishes.
    // The disk answers no write of the client since before the signature, so the file holds the new state only because
    // of the completed write of the publish step
    @ParameterizedTest(name = "buyer {0}")
    @ValueSource(booleans = {true, false})
    void thePublishCallFindsTheSignedTradeInTheStoreFile(boolean isBuyer, @TempDir Path dir) throws Exception {
        MuSigTrade trade = takerWaitingForMessageD(isBuyer);
        Path killed = dir.resolve("killed");
        try (TradeStoreFile storeFile = new TradeStoreFile(dir.resolve("live"));
             MediationFixture fixture = new MediationFixture(trade, storeFile)) {
            fixture.rpc.atPublishDepositTx.set(() -> storeFile.copyTo(killed));
            deliverMessageD(fixture, storeFile::holdWritesOfTheClient);

            awaitCondition(() -> trade.getTradeState() == MuSigTradeState.TAKER_SIGNED_AND_PUBLISHED_DEPOSIT_TX);
            assertThat(fixture.rpc.publishDepositTxCalls).hasValue(1);
            MuSigTrade onDisk = TradeStoreFile.readTrade(killed, trade.getId());
            assertThat(onDisk.isCommitted()).isTrue();
            assertThat(onDisk.getTradeState()).isEqualTo(MuSigTradeState.TAKER_SIGNED_DEPOSIT_TX);
            assertThat(onDisk.getEventQueue()).isEmpty();
            assertThat(onDisk.getMyself().getMyDepositPsbt()).isPresent()
                    .isEqualTo(trade.getMyself().getMyDepositPsbt());
            assertThat(onDisk.getPeer().getMyDepositPsbt()).isPresent()
                    .isEqualTo(trade.getPeer().getMyDepositPsbt());
            assertThat(onDisk.getPeer().getPeersPartialSignatures()).isPresent()
                    .isEqualTo(trade.getPeer().getPeersPartialSignatures());
        }
    }

    // A kill while musigd publishes and a restart: musigd is live and the DepositTx confirms
    @ParameterizedTest(name = "buyer {0}")
    @ValueSource(booleans = {true, false})
    void aRestartFromTheStoreFileAtThePublishCallPublishesAgainAndConfirms(boolean isBuyer, @TempDir Path dir)
            throws Exception {
        MuSigTrade trade = takerWaitingForMessageD(isBuyer);
        Path killed = dir.resolve("killed");
        try (TradeStoreFile storeFile = new TradeStoreFile(dir.resolve("live"));
             MediationFixture fixture = new MediationFixture(trade, storeFile)) {
            fixture.rpc.atPublishDepositTx.set(() -> storeFile.copyTo(killed));
            deliverMessageD(fixture, storeFile::holdWritesOfTheClient);
            awaitCondition(() -> trade.getTradeState() == MuSigTradeState.TAKER_SIGNED_AND_PUBLISHED_DEPOSIT_TX);
        }

        MuSigTrade restored = TradeStoreFile.readTrade(killed, trade.getId());
        try (TradeStoreFile storeFile = new TradeStoreFile(dir.resolve("restart"));
             MediationFixture fixture = new MediationFixture(restored, storeFile)) {
            fixture.rpc.tradeStatus.set(liveDepositStatus());
            fixture.initialize();
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));
            assertThat(fixture.rpc.publishDepositTxCalls).hasValue(1);
            // The maker needs the taker's account data, and the message of the first run may be lost
            verify(fixture.networkService).confidentialSend(isA(SendAccountPayloadAndDepositTxMessage.class), any(),
                    any());

            fixture.service.onDepositTxStatus(restored, new MuSigDepositTxTracker(true),
                    new MuSigDepositTxStatus(EXPLORER_DEPOSIT_TX_ID, 1, 800_010));

            awaitCondition(() -> restored.getTradeState() == MuSigTradeState.DEPOSIT_TX_CONFIRMED);
            assertThat(fixture.rpc.signDepositTxCalls).hasValue(0);
        }
    }

    // A failed write calls no daemon and keeps the step with RETRY, in the first run and in the retry. The disk works
    // again then, and the DepositTx is published once, without another signing
    @Test
    void aFailedWriteBeforeThePublishPublishesNothingUntilTheDiskWorks(@TempDir Path dir) throws Exception {
        MuSigTrade trade = takerWaitingForMessageD();
        try (TradeStoreFile storeFile = new TradeStoreFile(dir);
             MediationFixture fixture = new MediationFixture(trade, storeFile)) {
            deliverMessageD(fixture, storeFile::failWrites);
            awaitCondition(() -> fixture.service.hasStepRetry(trade.getId())
                    || fixture.rpc.publishDepositTxCalls.get() > 0);
            assertThat(fixture.rpc.publishDepositTxCalls).hasValue(0);
            assertThatThePublishWaitsForItsWrite(fixture.protocol());

            awaitCondition(() -> trade.findDaemonProblem().map(MuSigDaemonProblem::getAttempts).orElse(0) >= 2,
                    Duration.ofSeconds(15));
            assertThat(fixture.rpc.publishDepositTxCalls).hasValue(0);
            assertThatThePublishWaitsForItsWrite(fixture.protocol());
            verify(fixture.networkService, never()).confidentialSend(any(), any(), any());

            storeFile.restoreDisk();
            awaitCondition(() -> trade.getTradeState() == MuSigTradeState.TAKER_SIGNED_AND_PUBLISHED_DEPOSIT_TX,
                    Duration.ofSeconds(20));
            assertThat(fixture.rpc.publishDepositTxCalls).hasValue(1);
            assertThat(fixture.rpc.signDepositTxCalls).hasValue(1);
            assertThat(trade.findDaemonProblem()).isEmpty();
            // The event leaves the queue after the new state is set
            synchronized (fixture.protocol()) {
                assertThat(trade.getEventQueue()).isEmpty();
                verify(fixture.networkService).confidentialSend(isA(SendAccountPayloadAndDepositTxMessage.class),
                        any(), any());
            }
        }
    }

    // store-write-results.md "Failed writes": the failed step is logged with the failure of its write. The message of a
    // file system error is logged, the one of another cause can carry values of the store
    @ParameterizedTest(name = "file system error {0}")
    @ValueSource(booleans = {true, false})
    void aFailedWriteBeforeThePublishLogsNoValueOfTheStore(boolean isFileSystemError, @TempDir Path dir)
            throws Exception {
        String causeMessage = "message of the cause";
        Exception cause = isFileSystemError
                ? new IllegalStateException("Couldn't write", new IOException(causeMessage))
                : new IllegalStateException("Couldn't write", new UnsupportedOperationException(causeMessage));
        MuSigTrade trade = takerWithSignedDepositTx(System.currentTimeMillis());
        Logger rootLogger = (Logger) LoggerFactory.getLogger(Logger.ROOT_LOGGER_NAME);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        rootLogger.addAppender(appender);
        try (TradeStoreFile storeFile = new TradeStoreFile(dir);
             MediationFixture fixture = new MediationFixture(trade, storeFile)) {
            fixture.rpc.tradeStatus.set(liveDepositStatus());
            storeFile.failWrites(cause);
            fixture.initialize();
            awaitCondition(() -> fixture.service.hasStepRetry(trade.getId()));
            // The failed step is logged under the monitor
            assertThatThePublishWaitsForItsWrite(fixture.protocol());
        } finally {
            rootLogger.detachAppender(appender);
        }

        List<String> logged = loggedEvents(appender).stream()
                .map(event -> event.getFormattedMessage() + "\n"
                        + ThrowableProxyUtil.asString(event.getThrowableProxy()))
                .toList();
        assertThat(logged).anySatisfy(text -> assertThat(text)
                .contains("Handling", MuSigTradePersistenceException.class.getName(),
                        cause.getCause().getClass().getName(),
                        // The stack trace of the cause, which is made here
                        getClass().getName() + ".aFailedWriteBeforeThePublishLogsNoValueOfTheStore("));
        if (isFileSystemError) {
            assertThat(logged).anySatisfy(text -> assertThat(text).contains(causeMessage));
        } else {
            assertThat(logged).noneSatisfy(text -> assertThat(text).contains(causeMessage));
        }
    }

    // peer-error-reports.md rule 8: the marker write which fails and so ends an expired setup is a local failure and no
    // protocol check, also if the cause is of a class which a check throws. Neither the own error data nor the report
    // carries the message of the cause
    @ParameterizedTest(name = "{0}")
    @MethodSource("causesOfAFailedWriteWhichAreNoFileSystemError")
    void aFailedMarkerWriteOfAnExpiredSetupReportsALocalFailureWithoutAValueOfTheStore(RuntimeException cause,
                                                                                       @TempDir Path dir)
            throws Exception {
        MuSigTrade trade = withTakersAccountPayload(createMediatedTrade(false, true,
                MuSigTradeState.TAKER_CREATED_NONCE_SHARES_AND_PARTIAL_SIGNATURES, Optional.empty(),
                expiredTakeOfferDate()));
        try (TradeStoreFile storeFile = new TradeStoreFile(dir);
             MediationFixture fixture = new MediationFixture(trade, storeFile)) {
            // The sweep does not see the end of the setup, so that the failed write ends it
            fixture.clock.addAndGet(-MuSigStepFailurePolicy.SETUP_TTL.toMillis());
            fixture.rpc.tradeStatus.set(liveDepositStatus());
            fixture.initialize();
            awaitNoWritePending(fixture.service);
            storeFile.failWrites(new IllegalStateException("Couldn't write", cause));

            fixture.service.onMessage(setupTradeMessageD(trade, "message-d"));
            awaitCondition(() -> trade.getTradeState() == MuSigTradeState.FAILED);
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));

            ArgumentCaptor<MuSigReportErrorMessage> report = ArgumentCaptor.forClass(MuSigReportErrorMessage.class);
            verify(fixture.networkService).confidentialSend(report.capture(), any(), any());
            assertThat(report.getValue().getErrorMessage()).isEqualTo("Local failure: FailedStoreWriteException");
            assertThat(trade.getErrorMessage()).isEqualTo(cause.getClass().getName());
            assertThat(List.of(report.getValue().getStackTrace(), trade.getErrorStackTrace()))
                    .allSatisfy(stackTrace -> assertThat(stackTrace)
                            .contains("causesOfAFailedWriteWhichAreNoFileSystemError")
                            .doesNotContain(cause.getMessage()));
        }
    }

    private static Stream<RuntimeException> causesOfAFailedWriteWhichAreNoFileSystemError() {
        return Stream.of(new UnsupportedOperationException("value of the store"),
                new IllegalStateException("value of the store"));
    }

    // The disk does not answer: no publish, the monitor and the lane of the trade stay free, and after the bounded wait
    // the step is kept with RETRY
    @Test
    void aWriteWhichDoesNotEndBeforeThePublishBlocksNothingAndPublishesNothing(@TempDir Path dir) throws Exception {
        MuSigTrade trade = takerWaitingForMessageD();
        try (TradeStoreFile storeFile = new TradeStoreFile(dir);
             MediationFixture fixture = new MediationFixture(trade, storeFile)) {
            deliverMessageD(fixture, storeFile::holdWrites);
            awaitCompletedWriteOrPublish(fixture, storeFile);
            assertThat(fixture.rpc.publishDepositTxCalls).hasValue(0);

            long start = System.nanoTime();
            synchronized (fixture.protocol()) {
                assertThat(trade.getTradeState()).isEqualTo(MuSigTradeState.TAKER_SIGNED_DEPOSIT_TX);
            }
            fixture.service.onMessage(peersReport(trade));
            awaitCondition(trade::hasPeersErrorReport);
            assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(5));
            assertThat(trade.findDaemonProblem()).isEmpty();
            assertThat(fixture.rpc.publishDepositTxCalls).hasValue(0);

            awaitCondition(() -> fixture.service.hasStepRetry(trade.getId())
                    || fixture.rpc.publishDepositTxCalls.get() > 0, Duration.ofSeconds(15));
            assertThat(fixture.rpc.publishDepositTxCalls).hasValue(0);
            assertThatThePublishWaitsForItsWrite(fixture.protocol());
            verify(fixture.networkService, never()).confidentialSend(any(), any(), any());

            storeFile.restoreDisk();
            awaitCondition(() -> trade.getTradeState() == MuSigTradeState.TAKER_SIGNED_AND_PUBLISHED_DEPOSIT_TX,
                    Duration.ofSeconds(20));
            assertThat(fixture.rpc.publishDepositTxCalls).hasValue(1);
        }
    }

    // step-failures.md rule 23: the trade is removed while the write waits, and the write then ends
    @ParameterizedTest(name = "the write fails {0}")
    @ValueSource(booleans = {false, true})
    void aTradeRemovedDuringTheWriteBeforeThePublishIsNotPublished(boolean writeFails, @TempDir Path dir)
            throws Exception {
        MuSigTrade trade = takerWaitingForMessageD();
        try (TradeStoreFile storeFile = new TradeStoreFile(dir);
             MediationFixture fixture = new MediationFixture(trade, storeFile)) {
            deliverMessageD(fixture, storeFile::holdWrites);
            MuSigProtocol protocol = fixture.protocol();
            awaitCompletedWriteOrPublish(fixture, storeFile);
            assertThat(fixture.rpc.publishDepositTxCalls).hasValue(0);

            fixture.service.removeTrade(trade);
            if (writeFails) {
                storeFile.heldWrite.completeExceptionally(new IllegalStateException("disk full"));
            }
            storeFile.restoreDisk();
            synchronized (protocol) {
                protocol.awaitNoStepInFlight();
            }

            assertThat(fixture.rpc.publishDepositTxCalls).hasValue(0);
            assertThat(fixture.service.hasStepRetry(trade.getId())).isFalse();
            assertThat(trade.getTradeState()).isEqualTo(MuSigTradeState.TAKER_SIGNED_DEPOSIT_TX);
            assertThat(trade.findDaemonProblem()).isEmpty();
        }
    }

    @Test
    void aShutdownDuringTheWriteBeforeThePublishKeepsTheStep(@TempDir Path dir) throws Exception {
        MuSigTrade trade = takerWaitingForMessageD();
        try (TradeStoreFile storeFile = new TradeStoreFile(dir);
             MediationFixture fixture = new MediationFixture(trade, storeFile)) {
            deliverMessageD(fixture, storeFile::holdWrites);
            MuSigProtocol protocol = fixture.protocol();
            awaitCompletedWriteOrPublish(fixture, storeFile);
            assertThat(fixture.rpc.publishDepositTxCalls).hasValue(0);

            fixture.shutdownService();

            awaitCondition(() -> trade.findDaemonProblem().isPresent());
            assertThat(fixture.rpc.publishDepositTxCalls).hasValue(0);
            assertThatThePublishWaitsForItsWrite(protocol);
        }
    }

    // A resume fires the publish of the stored trade by itself and passes the same write. The setup is expired, which
    // ends only a trade before the commit point
    @Test
    void aResumedPublishPassesTheWrite(@TempDir Path dir) throws Exception {
        MuSigTrade trade = takerWithSignedDepositTx(expiredTakeOfferDate());
        try (TradeStoreFile storeFile = new TradeStoreFile(dir);
             MediationFixture fixture = new MediationFixture(trade, storeFile)) {
            fixture.rpc.tradeStatus.set(liveDepositStatus());
            storeFile.failWrites();

            fixture.initialize();

            awaitCondition(() -> fixture.service.hasStepRetry(trade.getId())
                    || fixture.rpc.publishDepositTxCalls.get() > 0);
            assertThat(fixture.rpc.publishDepositTxCalls).hasValue(0);
            assertThatThePublishWaitsForItsWrite(fixture.protocol());
            verify(fixture.networkService, never()).confidentialSend(any(), any(), any());

            storeFile.restoreDisk();
            awaitCondition(() -> trade.getTradeState() == MuSigTradeState.TAKER_SIGNED_AND_PUBLISHED_DEPOSIT_TX,
                    Duration.ofSeconds(10));
            assertThat(fixture.rpc.publishDepositTxCalls).hasValue(1);
        }
    }

    // The answer of the first publish was lost. The run after the reconciliation passes the same write
    @Test
    void aPublishInDoubtPassesTheWriteAgain(@TempDir Path dir) throws Exception {
        MuSigTrade trade = takerWithSignedDepositTx(System.currentTimeMillis());
        try (TradeStoreFile storeFile = new TradeStoreFile(dir);
             MediationFixture fixture = new MediationFixture(trade, storeFile)) {
            fixture.rpc.tradeStatus.set(liveDepositStatus());
            fixture.rpc.publishDepositTxRefusal.set(MusigdTestFailures.maybeApplied());
            fixture.rpc.atPublishDepositTx.set(storeFile::failWrites);
            fixture.initialize();
            awaitCondition(() -> trade.findDaemonProblem()
                    .filter(problem -> problem.getDecision() == MuSigStepDecision.RECONCILE).isPresent());
            assertThat(fixture.rpc.publishDepositTxCalls).hasValue(1);
            fixture.rpc.publishDepositTxRefusal.set(null);
            fixture.rpc.atPublishDepositTx.set(NOTHING);

            awaitCondition(() -> trade.findDaemonProblem().isEmpty() || trade.findDaemonProblem()
                    .filter(problem -> problem.getDecision() == MuSigStepDecision.RETRY).isPresent());
            assertThat(fixture.rpc.publishDepositTxCalls).hasValue(1);
            assertThatThePublishWaitsForItsWrite(fixture.protocol());

            storeFile.restoreDisk();
            awaitCondition(() -> trade.getTradeState() == MuSigTradeState.TAKER_SIGNED_AND_PUBLISHED_DEPOSIT_TX,
                    Duration.ofSeconds(10));
            assertThat(fixture.rpc.publishDepositTxCalls).hasValue(2);
        }
    }

    // The documented limit of a store from before message D (step-failures.md, "A taker whose store is from before message
    // D"): the marker without message D, while musigd published the DepositTx. The confirmation waits in the queue, as no
    // transition takes it. Nothing heals the trade and nothing ends it, and no alert shows it while the daemon is live.
    // Once the daemon is on the Warning path, the trade does not follow it, and the alert tells the user
    @ParameterizedTest(name = "buyer {0}")
    @ValueSource(booleans = {true, false})
    void aStoredTakerAtTheMarkerWithoutMessageDStaysWhenTheDepositConfirms(boolean isBuyer) throws Exception {
        MuSigTrade trade = takerWaitingForMessageD(isBuyer);
        trade.markDepositSigningStarted(System.currentTimeMillis());
        try (MediationFixture fixture = new MediationFixture(trade, false)) {
            fixture.rpc.tradeStatus.set(liveDepositStatus());
            fixture.initialize();
            fixture.service.onDepositTxStatus(trade, new MuSigDepositTxTracker(true),
                    new MuSigDepositTxStatus(EXPLORER_DEPOSIT_TX_ID, 1, 800_010));
            fixture.clock.addAndGet(MuSigStepFailurePolicy.SETUP_TTL.plusHours(1).toMillis());
            assertThat(fixture.sweepExpiredSetups()).isEmpty();
            fixture.service.resumeTrades("test");
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));

            assertThat(trade.getTradeState())
                    .isEqualTo(MuSigTradeState.TAKER_CREATED_NONCE_SHARES_AND_PARTIAL_SIGNATURES);
            assertThat(trade.isCommitted()).isTrue();
            assertThat(trade.findDaemonProblem()).isEmpty();
            assertThat(MuSigTradeAlert.find(trade)).isEmpty();
            synchronized (fixture.protocol()) {
                assertThat(trade.getEventQueue()).singleElement().isInstanceOf(DepositTxConfirmedEvent.class);
            }

            fixture.rpc.tradeStatus.set(TradeStatus.newBuilder().setStatus("live")
                    .setState(isBuyer ? "SellersWarning" : "BuyersWarning").build());
            fixture.service.onDepositTxStatus(trade, new MuSigDepositTxTracker(true),
                    new MuSigDepositTxStatus(EXPLORER_DEPOSIT_TX_ID, 10, 800_020));
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));

            assertThat(MuSigTradeAlert.find(trade)).contains(MuSigTradeAlert.DAEMON_STATUS);
            assertThat(trade.getTradeState())
                    .isEqualTo(MuSigTradeState.TAKER_CREATED_NONCE_SHARES_AND_PARTIAL_SIGNATURES);
            assertThat(trade.findDaemonProblem()).isEmpty();
            assertThat(fixture.rpc.signDepositTxCalls).hasValue(0);
            assertThat(fixture.rpc.publishDepositTxCalls).hasValue(0);
            assertThat(fixture.rpc.abortedTradeIds).isEmpty();
            verify(fixture.networkService, never()).confidentialSend(any(), any(), any());
        }
    }

    // Message D arrives through the service. SignDepositTx answers when every write of the marker step has ended, so
    // that only the write of the new state can be the one which is missing
    private static void deliverMessageD(MediationFixture fixture, Runnable beforeTheSignature) throws Exception {
        CountDownLatch signatureGoesOn = new CountDownLatch(1);
        fixture.rpc.tradeStatus.set(liveDepositStatus());
        fixture.rpc.partialSignaturesGate.set(new CountDownLatch(0));
        fixture.rpc.signDepositTxGate.set(signatureGoesOn);
        fixture.initialize();
        awaitNoWritePending(fixture.service);
        fixture.service.onMessage(setupTradeMessageD(fixture.trade, "message-d"));
        awaitCondition(fixture.rpc.signDepositTxInFlight::get);
        awaitNoWritePending(fixture.service);
        beforeTheSignature.run();
        signatureGoesOn.countDown();
    }

    private static void awaitCompletedWriteOrPublish(MediationFixture fixture, TradeStoreFile storeFile)
            throws InterruptedException {
        awaitCondition(() -> storeFile.answeredCompletedWrites.get() > 0
                || fixture.rpc.publishDepositTxCalls.get() > 0);
    }

    // Under the monitor, as the problem and its retry are set before the event is queued, and the write follows
    private static void assertThatThePublishWaitsForItsWrite(MuSigProtocol protocol) {
        MuSigTrade trade = protocol.getTrade();
        synchronized (protocol) {
            assertThat(trade.getTradeState()).isEqualTo(MuSigTradeState.TAKER_SIGNED_DEPOSIT_TX);
            assertThat(trade.findDaemonProblem()).hasValueSatisfying(problem -> {
                assertThat(problem.getStep()).isEqualTo("PublishDepositTxEvent");
                assertThat(problem.getDecision()).isEqualTo(MuSigStepDecision.RETRY);
                assertThat(problem.getReason()).isEqualTo(MusigdReason.NOT_SENT);
                assertThat(problem.getOutcome()).isEqualTo(MusigdOutcome.NOT_APPLIED_RETRYABLE);
            });
            assertThat(trade.getEventQueue()).singleElement().isInstanceOf(PublishDepositTxEvent.class);
        }
    }

    // deposit-confirmation.md rules 8 and 9: the taker's own confirmation moves it on without the maker's
    // account data, through the snapshot of the chain watch. The payment of the buyer and the receipt of the seller
    // stay refused until the data arrives. The stored trade is the one which a build that waited for the maker's data
    // left behind: the state and no queued confirmation, as a local event is not stored (Trade.toProto)
    @ParameterizedTest(name = "buyer {0}")
    @ValueSource(booleans = {true, false})
    void aTakerWithoutTheMakersAccountDataMovesOnAtTheConfirmationAndCannotPay(boolean isBuyer) throws Exception {
        MuSigTrade trade = withoutPeersAccountData(createMediatedTrade(isBuyer, true,
                MuSigTradeState.TAKER_SIGNED_AND_PUBLISHED_DEPOSIT_TX, Optional.empty(), System.currentTimeMillis()));
        trade.setDepositTxId(EXPLORER_DEPOSIT_TX_ID);
        try (MediationFixture fixture = new MediationFixture(trade, true)) {
            fixture.rpc.chainStatus.get(5, SECONDS).onNext(chainStatus(DEPOSIT_TX_ID_BYTES, 1));

            awaitCondition(() -> fixture.trade.getTradeState() == MuSigTradeState.DEPOSIT_TX_CONFIRMED);
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));
            assertThat(fixture.trade.getPeer().getAccountPayload()).isEmpty();
            assertThat(fixture.trade.getEventQueue()).isEmpty();
            if (isBuyer) {
                assertThatThrownBy(() -> fixture.service.paymentInitiated(fixture.trade))
                        .isInstanceOf(MuSigPeerAccountDataMissingException.class);
            } else {
                assertThatThrownBy(() -> fixture.service.paymentReceiptConfirmed(fixture.trade,
                        NO_LATE_ACKNOWLEDGEMENT))
                        .isInstanceOf(MuSigPeerAccountDataMissingException.class);
            }
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));
            assertThat(fixture.trade.getTradeState()).isEqualTo(MuSigTradeState.DEPOSIT_TX_CONFIRMED);
            assertThat(fixture.rpc.partialSignaturesCalls).as("no event reached the protocol").hasValue(0);
            assertThat(fixture.rpc.swapSigning).as("no SignSwapTx").isNotDone();
        }
    }

    // The exit of a taker whose maker never sends its account data is its own Warning Tx. It goes through the
    // trade service from the state which the confirmation alone reached, with the maker's data still missing
    @Test
    void aTakerWithoutTheMakersAccountDataPostsItsOwnWarningTxAfterTheLock() throws Exception {
        MuSigTrade trade = withoutPeersAccountData(createMediatedTrade(true, true,
                MuSigTradeState.TAKER_SIGNED_AND_PUBLISHED_DEPOSIT_TX, Optional.empty(), System.currentTimeMillis()));
        trade.setDepositTxId(EXPLORER_DEPOSIT_TX_ID);
        try (MediationFixture fixture = new MediationFixture(trade, true)) {
            fixture.rpc.chainStatus.get(5, SECONDS).onNext(chainStatus(DEPOSIT_TX_ID_BYTES, 1));
            awaitCondition(() -> fixture.trade.getTradeState() == MuSigTradeState.DEPOSIT_TX_CONFIRMED);
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));
            makeTheOwnWarningTxEligible(fixture.trade);

            fixture.service.publishOwnWarningTx(fixture.trade);
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));

            assertThat(fixture.trade.getTradeState()).isEqualTo(MuSigTradeState.OWN_WARNING_TX_POSTED);
            assertThat(fixture.trade.ownWarningTxOutcomeObservable().get())
                    .isEqualTo(MuSigOwnWarningTxOutcome.POSTED);
            assertThat(fixture.rpc.publishWarningTxCalls.get()).isEqualTo(1);
            assertThat(fixture.trade.getPeer().getAccountPayload()).isEmpty();
        }
    }

    @Test
    void aPendingDepositTimeoutKeepsTheTradeAndShowsTheDeadline() throws Exception {
        MuSigTrade trade = createMediatedTrade(true, MuSigTradeState.MAKER_RECEIVED_ACCOUNT_PAYLOAD_AND_DEPOSIT_TX);
        trade.setDepositTxId(EXPLORER_DEPOSIT_TX_ID);
        try (MediationFixture fixture = new MediationFixture(trade, true)) {
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));
            MuSigDepositTxTracker tracker = new MuSigDepositTxTracker(false);
            for (String pending : List.of("RECLAIMING", "reclaimed", "RECLAIMED_LATER")) {
                int calls = fixture.rpc.tradeStatusCalls.get();
                fixture.rpc.tradeStatus.set(TradeStatus.newBuilder().setStatus("live").setState("Deposit")
                        .setDepositDeadline(800_144).setDepositTimeout(pending).build());

                fixture.service.onDepositTxStatus(trade, tracker,
                        new MuSigDepositTxStatus(EXPLORER_DEPOSIT_TX_ID, 0, 800_150 + calls));
                awaitCondition(() -> fixture.rpc.tradeStatusCalls.get() > calls);
                fixture.service.awaitTradeTasks(Duration.ofSeconds(5));

                assertThat(trade.getTradeState()).as(pending)
                        .isEqualTo(MuSigTradeState.MAKER_RECEIVED_ACCOUNT_PAYLOAD_AND_DEPOSIT_TX);
                assertThat(trade.daemonTradeStatusObservable().get().depositDeadline()).isEqualTo(800_144);
                // Only a reclaim which the daemon reports as started is shown as one; other values stay pending
                if (pending.equals("RECLAIMING")) {
                    assertThat(MuSigTradeAlert.find(trade)).as(pending).contains(MuSigTradeAlert.DEPOSIT_TIMED_OUT);
                } else {
                    assertThat(MuSigTradeAlert.find(trade)).as(pending).isEmpty();
                }
            }
        }
    }

    // After the confirmation the deposit timeout never applies again: a snapshot still asks for the trade status (for
    // the Warning path), and a RECLAIMED report never fails a confirmed trade. It contradicts the confirmation, so the
    // buyer, who may pay now, sees the daemon status alert instead of nothing
    @Test
    void aConfirmedTradeIsNeverFailedByAReclaimReportButShowsTheAlert() throws Exception {
        try (MediationFixture fixture = new MediationFixture(true, MuSigTradeState.DEPOSIT_TX_CONFIRMED)) {
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));
            fixture.rpc.tradeStatus.set(TradeStatus.newBuilder().setStatus("live").setState("Deposit")
                    .setDepositTimeout("RECLAIMED").build());
            int calls = fixture.rpc.tradeStatusCalls.get();

            fixture.service.onDepositTxStatus(fixture.trade, new MuSigDepositTxTracker(true),
                    new MuSigDepositTxStatus(EXPLORER_DEPOSIT_TX_ID, 3, 800_150));
            awaitCondition(() -> fixture.rpc.tradeStatusCalls.get() > calls);
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));

            assertThat(fixture.trade.getTradeState()).isEqualTo(MuSigTradeState.DEPOSIT_TX_CONFIRMED);
            assertThat(MuSigTradeAlert.find(fixture.trade)).contains(MuSigTradeAlert.DAEMON_STATUS);
            assertThat(fixture.trade.daemonTradeStatusObservable().get().isOnTheWarningPath()).isFalse();
        }
    }

    // warning-path.md: a Warning Tx during the payment wait reaches the trade with the next block, not only at the next
    // resume or close timeout, for every state of the Warning path, its closures included. The trade follows the daemon
    // without a daemon call and without the alert
    @ParameterizedTest
    @MethodSource("confirmedTradesOnTheWarningPath")
    void aSnapshotOfAConfirmedTradeOnTheWarningPathFollowsTheDaemon(boolean isBuyer,
                                                                   MuSigTradeState state,
                                                                   String daemonState)
            throws Exception {
        try (MediationFixture fixture = new MediationFixture(isBuyer, state)) {
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));
            fixture.rpc.tradeStatus.set(TradeStatus.newBuilder().setStatus("live").setState(daemonState).build());
            MuSigTradeState target = MuSigDaemonClosure.findWarningPathState(isBuyer,
                    MuSigDaemonTradeStatus.fromProto((TradeStatus) fixture.rpc.tradeStatus.get())).orElseThrow();

            fixture.service.onDepositTxStatus(fixture.trade, new MuSigDepositTxTracker(true),
                    new MuSigDepositTxStatus(EXPLORER_DEPOSIT_TX_ID, 3, 800_150));

            awaitCondition(() -> fixture.trade.getTradeState() == target);
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));
            assertThat(fixture.trade.daemonStatusAlertObservable().get()).isFalse();
            assertThat(fixture.rpc.closeTradeCalls).hasValue(0);
        }
    }

    // warning-path.md rules 14 and 17: a Warning state is not final, so the trade keeps its chain stream, and each
    // snapshot gives the screen the height of the Warning Tx
    @Test
    void aTradeInAWarningStateKeepsTheHeightOfTheWarningTxFromItsSnapshots() throws Exception {
        try (MediationFixture fixture = new MediationFixture(true, MuSigTradeState.DEPOSIT_TX_CONFIRMED)) {
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));
            fixture.rpc.tradeStatus.set(TradeStatus.newBuilder().setStatus("live").setState("SellersWarning").build());
            MuSigDepositTxTracker tracker = new MuSigDepositTxTracker(true);

            fixture.service.onDepositTxStatus(fixture.trade, tracker, new MuSigDepositTxStatus(EXPLORER_DEPOSIT_TX_ID,
                    3, 800_150, List.of(), false, 1));
            awaitCondition(() -> fixture.trade.getTradeState() == MuSigTradeState.PEERS_WARNING_TX_SEEN);
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));
            fixture.service.onDepositTxStatus(fixture.trade, tracker, new MuSigDepositTxStatus(EXPLORER_DEPOSIT_TX_ID,
                    4, 800_151, List.of(), false, 2));
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));

            assertThat(fixture.trade.getTradeState().isFinalState()).isFalse();
            assertThat(fixture.trade.depositTxStatusObservable().get().tipHeight()).isEqualTo(800_151);
            assertThat(fixture.trade.depositTxStatusObservable().get().findWarningTxHeight()).contains(800_150);
        }
    }

    // step-failures.md rule 13: while a halt of trading holds the trade back, it cannot follow, so the user is told
    @Test
    void aSnapshotOnTheWarningPathDuringAHaltOfTradingRaisesTheDaemonStatusAlert() throws Exception {
        try (MediationFixture fixture = new MediationFixture(true, MuSigTradeState.DEPOSIT_TX_CONFIRMED)) {
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));
            AuthorizedAlertData halt = haltOfTrading();
            fixture.service.getAlertService().getAuthorizedAlertDataSet().add(halt);
            fixture.rpc.tradeStatus.set(TradeStatus.newBuilder().setStatus("live").setState("SellersWarning").build());

            fixture.service.onDepositTxStatus(fixture.trade, new MuSigDepositTxTracker(true),
                    new MuSigDepositTxStatus(EXPLORER_DEPOSIT_TX_ID, 3, 800_150));

            awaitCondition(() -> Boolean.TRUE.equals(fixture.trade.daemonStatusAlertObservable().get()));
            assertThat(MuSigTradeAlert.find(fixture.trade)).contains(MuSigTradeAlert.DAEMON_STATUS);
            assertThat(fixture.trade.getTradeState()).isEqualTo(MuSigTradeState.DEPOSIT_TX_CONFIRMED);

            fixture.service.getAlertService().getAuthorizedAlertDataSet().remove(halt);
            int calls = fixture.rpc.tradeStatusCalls.get();
            fixture.service.onDepositTxStatus(fixture.trade, new MuSigDepositTxTracker(true),
                    new MuSigDepositTxStatus(EXPLORER_DEPOSIT_TX_ID, 4, 800_151));
            awaitCondition(() -> fixture.trade.getTradeState() == MuSigTradeState.PEERS_WARNING_TX_SEEN);
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));
            assertThat(fixture.rpc.tradeStatusCalls.get()).isGreaterThan(calls);
            assertThat(fixture.trade.daemonStatusAlertObservable().get()).isFalse();
        }
    }

    // Every daemon state of the Warning path, for the buyer and the seller in their payment wait
    private static Stream<Arguments> confirmedTradesOnTheWarningPath() {
        return MuSigDaemonTradeStatus.WARNING_PATH_STATES.stream().sorted().flatMap(daemonState -> Stream.of(
                Arguments.of(true, MuSigTradeState.DEPOSIT_TX_CONFIRMED, daemonState),
                Arguments.of(false, MuSigTradeState.SELLER_RECEIVED_INITIATED_PAYMENT_MESSAGE, daemonState)));
    }

    private static Stream<String> warningPathStates() {
        return MuSigDaemonTradeStatus.WARNING_PATH_STATES.stream().sorted();
    }

    // A snapshot of another txid never confirms the trade
    @Test
    void aChainStatusOfAnotherDepositTxIsIgnored() throws Exception {
        MuSigTrade trade = createMediatedTrade(true, MuSigTradeState.MAKER_RECEIVED_ACCOUNT_PAYLOAD_AND_DEPOSIT_TX);
        trade.setDepositTxId("ff".repeat(32));
        try (MediationFixture fixture = new MediationFixture(trade, true)) {
            StreamObserver<TradeChainStatus> stream = fixture.rpc.chainStatus.get(5, SECONDS);

            stream.onNext(chainStatus(DEPOSIT_TX_ID_BYTES, 3));
            stream.onNext(chainStatus(new byte[32], 6));
            // The trade's own DepositTx, unconfirmed, marks the end of the snapshots which were ignored
            byte[] tradesTxId = new byte[32];
            java.util.Arrays.fill(tradesTxId, (byte) 0xff);
            stream.onNext(chainStatus(tradesTxId, 0));
            awaitCondition(() -> trade.depositTxStatusObservable().get() != null);
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));

            assertThat(trade.depositTxStatusObservable().get().confirmations()).isZero();
            assertThat(trade.getTradeState()).isEqualTo(MuSigTradeState.MAKER_RECEIVED_ACCOUNT_PAYLOAD_AND_DEPOSIT_TX);
            assertThat(trade.getDepositTxId()).isEqualTo("ff".repeat(32));
        }
    }

    // A restart can lose the state after the signature message left: from the marker on the trade watches the chain
    @Test
    void aRestoredTradeWithTheMarkerWatchesTheChain() throws Exception {
        MuSigTrade stored = createMediatedTrade(true, MuSigTradeState.MAKER_INITIALIZED_TRADE_AND_CREATED_NONCE_SHARES);
        stored.markDepositSigningStarted(System.currentTimeMillis());
        MuSigTrade trade = MuSigTrade.fromProto(stored.toProto(false));
        try (MediationFixture fixture = new MediationFixture(trade, false)) {
            fixture.rpc.tradeStatus.set(TradeStatus.newBuilder().setStatus("setup").build());

            fixture.initialize();

            assertThat(fixture.rpc.chainStatus.get(5, SECONDS)).isNotNull();
            assertThat(trade.getTradeState()).isEqualTo(MuSigTradeState.MAKER_INITIALIZED_TRADE_AND_CREATED_NONCE_SHARES);
        }
    }

    // A trade before the commit point has no DepositTx to watch
    @Test
    void aTradeBeforeTheCommitPointDoesNotWatchTheChain() throws Exception {
        try (MediationFixture fixture = new MediationFixture(true,
                MuSigTradeState.MAKER_INITIALIZED_TRADE_AND_CREATED_NONCE_SHARES)) {
            assertThat(fixture.rpc.chainStatus).isNotDone();
        }
    }

    // A stored trade waits while musigd is unknown and resumes when it reports
    @Test
    void storedTradeWaitsForAnUnknownDaemonAndResumesWhenItReports() throws Exception {
        boolean wasDevMode = DevMode.isDevMode();
        DevMode.setDevMode(false);
        try {
            MuSigTrade trade = createMediatedTrade(true, MuSigTradeState.DEPOSIT_TX_CONFIRMED);
            trade.setDaemonProblem(problemOfStep("MediationResultAcceptedEvent",
                    MuSigStepDecision.RECONCILE));
            try (MediationFixture fixture = new MediationFixture(trade, true, false)) {
                fixture.rpc.tradeStatus.set(TradeStatus.newBuilder().setStatus("live").build());
                MuSigProtocol protocol = fixture.service.getTradeProtocolById().get(trade.getId());
                fixture.service.getExecutor().submit(() -> fixture.service.runKeptStep(protocol)).get(5, SECONDS);
                assertThat(fixture.rpc.tradeStatusCalls.get()).isZero();
                assertThat(fixture.rpc.chainStatus).isNotDone();

                fixture.reportDaemon();

                awaitCondition(() -> fixture.rpc.tradeStatusCalls.get() == 1);
                assertThat(fixture.rpc.chainStatus.get(5, SECONDS)).isNotNull();
                assertThat(trade.getTradeState()).isEqualTo(MuSigTradeState.DEPOSIT_TX_CONFIRMED);
            }
        } finally {
            DevMode.setDevMode(wasDevMode);
        }
    }

    // A daemon which reports but does not allow trades yet is not ready; the trade resumes when it is
    @Test
    void storedTradeWaitsUntilMusigdIsReadyForTrades() throws Exception {
        boolean wasDevMode = DevMode.isDevMode();
        DevMode.setDevMode(false);
        try {
            MuSigTrade trade = createMediatedTrade(true, MuSigTradeState.DEPOSIT_TX_CONFIRMED);
            trade.setDaemonProblem(problemOfStep("MediationResultAcceptedEvent",
                    MuSigStepDecision.RECONCILE));
            try (MediationFixture fixture = new MediationFixture(trade, false, false)) {
                fixture.rpc.tradeStatus.set(TradeStatus.newBuilder().setStatus("live").build());
                fixture.daemonTradesAllowed.set(false);
                fixture.reportDaemon();
                fixture.service.initialize().get(5, SECONDS);
                fixture.service.awaitTradeTasks(Duration.ofSeconds(5));
                assertThat(fixture.rpc.tradeStatusCalls.get()).isZero();
                assertThat(fixture.rpc.chainStatus).isNotDone();

                fixture.daemonTradesAllowed.set(true);
                // A new start of the provider polls at once instead of after the poll interval
                fixture.service.getMuSigDaemonInfoProvider().stop();
                fixture.service.getMuSigDaemonInfoProvider().start();

                awaitCondition(() -> fixture.rpc.tradeStatusCalls.get() == 1);
                assertThat(fixture.rpc.chainStatus.get(5, SECONDS)).isNotNull();
            }
        } finally {
            DevMode.setDevMode(wasDevMode);
        }
    }

    // The buyer's close timeout moves to the forced closure only once musigd closed the trade from the
    // seller's SwapTx; the handler calls nothing and stores no empty close response
    @Test
    void buyersCloseTimeoutEndsTheTradeWhichMusigdClosedFromTheSwapTx() throws Exception {
        try (MediationFixture fixture = new MediationFixture(true, MuSigTradeState.BUYER_INITIATED_PAYMENT)) {
            fixture.rpc.tradeStatus.set(TradeStatus.newBuilder().setStatus("live").setState("TradeClosed:Forced")
                    .build());

            fixture.service.getExecutor().submit(() -> fixture.service.onCloseTradeTimeout(fixture.trade))
                    .get(10, SECONDS);

            assertThat(fixture.trade.getTradeState()).isEqualTo(MuSigTradeState.BUYER_FORCE_CLOSED_TRADE);
            assertThat(fixture.trade.getMyself().getMyCloseTradeResponse()).isEmpty();
            assertThat(fixture.service.hasCloseTradeTimeout(fixture.trade.getId())).isFalse();
        }
    }

    @Test
    void buyersCloseTimeoutChecksAgainWhileMusigdHasNotClosedTheTrade() throws Exception {
        try (MediationFixture fixture = new MediationFixture(true, MuSigTradeState.BUYER_INITIATED_PAYMENT)) {
            fixture.rpc.tradeStatus.set(TradeStatus.newBuilder().setStatus("live").setState("SwapSigned").build());

            fixture.service.getExecutor().submit(() -> fixture.service.onCloseTradeTimeout(fixture.trade))
                    .get(10, SECONDS);

            assertThat(fixture.trade.getTradeState()).isEqualTo(MuSigTradeState.BUYER_INITIATED_PAYMENT);
            assertThat(fixture.service.hasCloseTradeTimeout(fixture.trade.getId())).isTrue();
            assertThat(fixture.rpc.tradeStatusCalls.get()).isEqualTo(1);
            // The buyer is told
            assertThat(MuSigTradeAlert.find(fixture.trade)).contains(MuSigTradeAlert.CLOSE_DELAYED);
        }
    }

    // warning-path.md: for example a seller's Warning Tx and the late key share of message F end the buyer's trade in
    // musigd as TradeClosed:Penalty. The buyer's close timeout follows the daemon into the state of the Warning path,
    // which ends the timeout and its delay notice, instead of telling the buyer that the seller has not confirmed yet
    @ParameterizedTest
    @MethodSource("warningPathStates")
    void buyersCloseTimeoutFollowsATradeOnTheWarningPath(String daemonState) throws Exception {
        try (MediationFixture fixture = new MediationFixture(true, MuSigTradeState.BUYER_INITIATED_PAYMENT)) {
            fixture.trade.setCloseTradeDelayed(true);
            fixture.rpc.tradeStatus.set(TradeStatus.newBuilder().setStatus("live").setState(daemonState).build());
            MuSigTradeState target = MuSigDaemonClosure.findWarningPathState(true,
                    MuSigDaemonTradeStatus.fromProto((TradeStatus) fixture.rpc.tradeStatus.get())).orElseThrow();

            fixture.service.getExecutor().submit(() -> fixture.service.onCloseTradeTimeout(fixture.trade))
                    .get(10, SECONDS);

            assertThat(fixture.trade.getTradeState()).isEqualTo(target);
            assertThat(fixture.service.hasCloseTradeTimeout(fixture.trade.getId())).isFalse();
            assertThat(fixture.trade.closeTradeDelayedObservable().get()).isFalse();
            assertThat(fixture.trade.daemonStatusAlertObservable().get()).isFalse();
            assertThat(fixture.rpc.closeTradeCalls).hasValue(0);
            assertThat(fixture.trade.daemonTradeStatusObservable().get().isOnTheWarningPath()).isTrue();
        }
    }

    // A halt of trading holds the close timeout back before it asks the daemon, so the trade does not follow then; the
    // snapshot during the halt raises the alert (aSnapshotOnTheWarningPathDuringAHaltOfTradingRaisesTheDaemonStatusAlert)
    @Test
    void buyersCloseTimeoutDuringAHaltOfTradingDoesNotFollowAndChecksAgain() throws Exception {
        try (MediationFixture fixture = new MediationFixture(true, MuSigTradeState.BUYER_INITIATED_PAYMENT)) {
            fixture.service.getAlertService().getAuthorizedAlertDataSet().add(haltOfTrading());
            fixture.rpc.tradeStatus.set(TradeStatus.newBuilder().setStatus("live").setState("SellersWarning").build());

            fixture.service.getExecutor().submit(() -> fixture.service.onCloseTradeTimeout(fixture.trade))
                    .get(10, SECONDS);

            assertThat(fixture.trade.getTradeState()).isEqualTo(MuSigTradeState.BUYER_INITIATED_PAYMENT);
            assertThat(fixture.service.hasCloseTradeTimeout(fixture.trade.getId())).isTrue();
            assertThat(fixture.rpc.closeTradeCalls).hasValue(0);
        }
    }

    // close-timeouts.md rule 7, the seller's side: on the Warning path (a Warning Tx, or a closure after one such as
    // TradeClosed:Penalty) the seller's own keyless close would race the daemon's closure or come after it. The
    // timeout calls nothing and the trade follows the daemon, even with a fresh snapshot past the swap due tip
    @ParameterizedTest
    @MethodSource("warningPathStates")
    void sellersCloseTimeoutFollowsATradeOnTheWarningPathAndCallsNothing(String daemonState) throws Exception {
        try (MediationFixture fixture = new MediationFixture(false, MuSigTradeState.SELLER_CONFIRMED_PAYMENT_RECEIPT)) {
            // The snapshot cannot follow during the halt, so the close timeout is the one which follows
            AuthorizedAlertData halt = haltOfTrading();
            fixture.service.getAlertService().getAuthorizedAlertDataSet().add(halt);
            fixture.rpc.tradeStatus.set(TradeStatus.newBuilder().setStatus("live").setState(daemonState)
                    .setSwapDueTip(800_144).build());
            deliverSnapshot(fixture, 800_200);
            MuSigTradeState target = MuSigDaemonClosure.findWarningPathState(false,
                    MuSigDaemonTradeStatus.fromProto((TradeStatus) fixture.rpc.tradeStatus.get())).orElseThrow();
            fixture.service.getAlertService().getAuthorizedAlertDataSet().remove(halt);

            fixture.service.getExecutor().submit(() -> fixture.service.onCloseTradeTimeout(fixture.trade))
                    .get(10, SECONDS);

            assertThat(fixture.trade.getTradeState()).isEqualTo(target);
            assertThat(fixture.rpc.closeTradeCalls).hasValue(0);
            assertThat(fixture.service.hasCloseTradeTimeout(fixture.trade.getId())).isFalse();
            assertThat(fixture.trade.daemonStatusAlertObservable().get()).isFalse();
            assertThat(fixture.trade.daemonTradeStatusObservable().get().isOnTheWarningPath()).isTrue();
        }
    }

    @Test
    void sellersCloseTimeoutDuringAHaltOfTradingDoesNotFollowAndCallsNothing() throws Exception {
        try (MediationFixture fixture = new MediationFixture(false, MuSigTradeState.SELLER_CONFIRMED_PAYMENT_RECEIPT)) {
            fixture.service.getAlertService().getAuthorizedAlertDataSet().add(haltOfTrading());
            fixture.rpc.tradeStatus.set(TradeStatus.newBuilder().setStatus("live").setState("BuyersWarning")
                    .setSwapDueTip(800_144).build());

            fixture.service.getExecutor().submit(() -> fixture.service.onCloseTradeTimeout(fixture.trade))
                    .get(10, SECONDS);

            assertThat(fixture.trade.getTradeState()).isEqualTo(MuSigTradeState.SELLER_CONFIRMED_PAYMENT_RECEIPT);
            assertThat(fixture.rpc.closeTradeCalls).hasValue(0);
            assertThat(fixture.service.hasCloseTradeTimeout(fixture.trade.getId())).isTrue();
        }
    }

    // The resume raised DAEMON_STATUS (here for a degraded trade); the hourly close check of the buyer must not clear it
    @Test
    void buyersCloseTimeoutKeepsTheAlertOfTheResume() throws Exception {
        try (MediationFixture fixture = new MediationFixture(true, MuSigTradeState.BUYER_INITIATED_PAYMENT)) {
            fixture.trade.setDaemonStatusAlert(true);
            fixture.rpc.tradeStatus.set(TradeStatus.newBuilder().setStatus("degraded").setState("SwapSigned")
                    .build());

            fixture.service.getExecutor().submit(() -> fixture.service.onCloseTradeTimeout(fixture.trade))
                    .get(10, SECONDS);

            assertThat(MuSigTradeAlert.find(fixture.trade)).contains(MuSigTradeAlert.DAEMON_STATUS);
        }
    }

    // close-timeouts.md rule 7: from swapDueTip on musigd sends the seller's Swap Tx itself (ADR-0002 D4). While that
    // tip is ahead of the last snapshot, the seller's timeout waits for the daemon and calls nothing
    @Test
    void sellersCloseTimeoutWaitsWhileTheDaemonsSwapTxIsAhead() throws Exception {
        try (MediationFixture fixture = new MediationFixture(false, MuSigTradeState.SELLER_CONFIRMED_PAYMENT_RECEIPT)) {
            fixture.rpc.tradeStatus.set(TradeStatus.newBuilder().setStatus("live").setState("SellerReadyToRelease")
                    .setSwapDueTip(800_144).build());
            deliverSnapshot(fixture, 800_100);

            fixture.service.getExecutor().submit(() -> fixture.service.onCloseTradeTimeout(fixture.trade))
                    .get(10, SECONDS);

            assertThat(fixture.trade.getTradeState()).isEqualTo(MuSigTradeState.SELLER_CONFIRMED_PAYMENT_RECEIPT);
            assertThat(fixture.rpc.closeTradeCalls).hasValue(0);
            assertThat(fixture.service.hasCloseTradeTimeout(fixture.trade.getId())).isTrue();
        }
    }

    // Every other answer falls back to the seller's own keyless close: no obligation or no chain engine (0), a due tip
    // which the last snapshot reached, no snapshot of this run, a failed status call
    @ParameterizedTest
    @ValueSource(strings = {"no obligation", "due tip reached", "no snapshot", "status failed"})
    void sellersCloseTimeoutClosesAloneWhenTheDaemonDoesNotSendTheSwapTx(String answer) throws Exception {
        try (MediationFixture fixture = new MediationFixture(false, MuSigTradeState.SELLER_CONFIRMED_PAYMENT_RECEIPT)) {
            TradeStatus.Builder status = TradeStatus.newBuilder().setStatus("live").setState("SellerReadyToRelease");
            switch (answer) {
                case "due tip reached", "no snapshot" -> fixture.rpc.tradeStatus.set(status.setSwapDueTip(800_144).build());
                case "no obligation" -> fixture.rpc.tradeStatus.set(status.build());
                default -> fixture.rpc.tradeStatus.set(Status.UNAVAILABLE.asRuntimeException());
            }
            if (!answer.equals("no snapshot")) {
                deliverSnapshot(fixture, 800_144);
            }

            fixture.service.getExecutor().submit(() -> fixture.service.onCloseTradeTimeout(fixture.trade))
                    .get(10, SECONDS);

            assertThat(fixture.rpc.closeTradeCalls).as(answer).hasValue(1);
            assertThat(fixture.trade.getTradeState()).as(answer).isEqualTo(MuSigTradeState.SELLER_FORCE_CLOSED_TRADE);
        }
    }

    // close-timeouts.md rule 7: musigd sends the status of an unchanged tip again, with a stale alert when its chain
    // source stops answering. That does not renew the wait for the daemon's SwapTx, as the age is the age of the tip:
    // the seller waits until the tip is SWAP_DUE_SNAPSHOT_STALE_AFTER old and then closes alone. A new tip renews it
    @Test
    void sellersCloseTimeoutClosesAloneWhenAnUnchangedTipGoesStale() throws Exception {
        long stale = MuSigTradeService.SWAP_DUE_SNAPSHOT_STALE_AFTER.toMillis();
        for (boolean newTip : List.of(false, true)) {
            try (MediationFixture fixture = new MediationFixture(false,
                    MuSigTradeState.SELLER_CONFIRMED_PAYMENT_RECEIPT)) {
                fixture.rpc.tradeStatus.set(TradeStatus.newBuilder().setStatus("live")
                        .setState("SellerReadyToRelease").setSwapDueTip(800_144).build());
                deliverSnapshot(fixture, 800_100);
                fixture.clock.addAndGet(stale - 1);
                int tip = newTip ? 800_101 : 800_100;
                fixture.service.onDepositTxStatus(fixture.trade, new MuSigDepositTxTracker(true),
                        new MuSigDepositTxStatus(EXPLORER_DEPOSIT_TX_ID, tip - 800_097, tip,
                                List.of("chain source not answering"), false));
                fixture.service.awaitTradeTasks(Duration.ofSeconds(5));

                fixture.service.getExecutor().submit(() -> fixture.service.onCloseTradeTimeout(fixture.trade))
                        .get(10, SECONDS);
                assertThat(fixture.rpc.closeTradeCalls).as("new tip %s, before the limit", newTip).hasValue(0);

                fixture.clock.addAndGet(1);
                fixture.service.getExecutor().submit(() -> fixture.service.onCloseTradeTimeout(fixture.trade))
                        .get(10, SECONDS);
                if (newTip) {
                    assertThat(fixture.rpc.closeTradeCalls).as("new tip").hasValue(0);
                    assertThat(fixture.trade.getTradeState())
                            .isEqualTo(MuSigTradeState.SELLER_CONFIRMED_PAYMENT_RECEIPT);
                    assertThat(fixture.service.hasCloseTradeTimeout(fixture.trade.getId())).isTrue();
                } else {
                    assertThat(fixture.rpc.closeTradeCalls).as("unchanged tip").hasValue(1);
                    assertThat(fixture.trade.getTradeState()).isEqualTo(MuSigTradeState.SELLER_FORCE_CLOSED_TRADE);
                }
            }
        }
    }

    // close-timeouts.md rule 7: a new tip comes with each block, so a tip older than about 12 block intervals means a
    // stalled stream or chain view. The seller does not wait for the daemon's SwapTx on it, so the wait has an end
    @Test
    void theSellerWaitsForTheDaemonsSwapTxOnlyOnAFreshSnapshot() throws Exception {
        MuSigTrade trade = createMediatedTrade(false, MuSigTradeState.SELLER_CONFIRMED_PAYMENT_RECEIPT);
        trade.setDepositTxStatus(new MuSigDepositTxStatus(EXPLORER_DEPOSIT_TX_ID, 3, 800_100));
        Optional<MuSigDaemonTradeStatus> status = Optional.of(MuSigDaemonTradeStatus.fromProto(TradeStatus.newBuilder()
                .setStatus("live").setState("SellerReadyToRelease").setSwapDueTip(800_144).build()));
        long now = System.currentTimeMillis();
        long stale = MuSigTradeService.SWAP_DUE_SNAPSHOT_STALE_AFTER.toMillis();

        assertThat(MuSigTradeService.waitsForTheDaemonsSwapTx(trade, status, Optional.of(now - stale + 1000), now))
                .isTrue();
        assertThat(MuSigTradeService.waitsForTheDaemonsSwapTx(trade, status, Optional.of(now - stale), now)).isFalse();
        assertThat(MuSigTradeService.waitsForTheDaemonsSwapTx(trade, status, Optional.empty(), now)).isFalse();
    }

    // One status check per trade waits at a time; one whose task never ran (a dropped task) gives way after
    // SNAPSHOT_STATUS_CHECK_STALE_AFTER, so a lost check does not stop the checks of the trade for good
    @Test
    void aDroppedStatusCheckGivesWayAfterItsStaleTime() {
        Map<String, Long> requests = new ConcurrentHashMap<>();
        long now = 1_000_000_000L;
        long stale = MuSigTradeService.SNAPSHOT_STATUS_CHECK_STALE_AFTER.toMillis();

        assertThat(MuSigTradeService.claimStatusCheck(requests, "trade", now)).isTrue();
        assertThat(MuSigTradeService.claimStatusCheck(requests, "trade", now + stale - 1)).isFalse();
        assertThat(MuSigTradeService.claimStatusCheck(requests, "other", now + 1)).isTrue();
        assertThat(MuSigTradeService.claimStatusCheck(requests, "trade", now + stale)).isTrue();
        assertThat(requests).containsEntry("trade", now + stale);
    }

    // A chain snapshot of a trade which waits for the closure asks for the status, so a forced close of the daemon
    // reaches the trade at the next block and not only at the close timeout: the seller's keyless CloseTrade answers
    // with the stored Swap Tx, the buyer's closure calls nothing
    @Test
    void aSnapshotMovesATradeWhichTheDaemonClosedForcedToTheForcedClosure() throws Exception {
        try (MediationFixture seller = new MediationFixture(false, MuSigTradeState.SELLER_CONFIRMED_PAYMENT_RECEIPT)) {
            seller.service.awaitTradeTasks(Duration.ofSeconds(5));
            seller.rpc.tradeStatus.set(TradeStatus.newBuilder().setStatus("live").setState("TradeClosed:Forced")
                    .build());

            seller.service.onDepositTxStatus(seller.trade, new MuSigDepositTxTracker(true),
                    new MuSigDepositTxStatus(EXPLORER_DEPOSIT_TX_ID, 150, 800_150));

            awaitCondition(() -> seller.trade.getTradeState() == MuSigTradeState.SELLER_FORCE_CLOSED_TRADE);
            assertThat(seller.rpc.closeTradeCalls).hasValue(1);
        }
        try (MediationFixture buyer = new MediationFixture(true, MuSigTradeState.BUYER_INITIATED_PAYMENT)) {
            buyer.service.awaitTradeTasks(Duration.ofSeconds(5));
            buyer.rpc.tradeStatus.set(TradeStatus.newBuilder().setStatus("live").setState("TradeClosed:Forced")
                    .build());

            buyer.service.onDepositTxStatus(buyer.trade, new MuSigDepositTxTracker(true),
                    new MuSigDepositTxStatus(EXPLORER_DEPOSIT_TX_ID, 150, 800_150));

            awaitCondition(() -> buyer.trade.getTradeState() == MuSigTradeState.BUYER_FORCE_CLOSED_TRADE);
            assertThat(buyer.rpc.closeTradeCalls).hasValue(0);
        }
    }

    // ADR-0006 D5: a trader in CUSTOM_PAYOUT_SIGNED whose peer finalized the payout ends when musigd closes the
    // trade Custom; a buyer whose seller's Swap Tx confirmed instead ends with the forced closure
    @Test
    void aSnapshotMovesASignedCustomPayoutToTheClosureOfTheDaemon() throws Exception {
        try (MediationFixture seller = new MediationFixture(false, MuSigTradeState.CUSTOM_PAYOUT_SIGNED)) {
            seller.service.awaitTradeTasks(Duration.ofSeconds(5));
            seller.rpc.tradeStatus.set(TradeStatus.newBuilder().setStatus("live").setState("TradeClosed:Custom")
                    .build());

            seller.service.onDepositTxStatus(seller.trade, new MuSigDepositTxTracker(true),
                    new MuSigDepositTxStatus(EXPLORER_DEPOSIT_TX_ID, 150, 800_150));

            awaitCondition(() -> seller.trade.getTradeState() == MuSigTradeState.CUSTOM_PAYOUT_CLOSED_TRADE);
            assertThat(seller.rpc.closingCalls).hasValue(0);
        }
        try (MediationFixture buyer = new MediationFixture(true, MuSigTradeState.CUSTOM_PAYOUT_SIGNED)) {
            buyer.service.awaitTradeTasks(Duration.ofSeconds(5));
            buyer.rpc.tradeStatus.set(TradeStatus.newBuilder().setStatus("live").setState("TradeClosed:Forced")
                    .build());

            buyer.service.onDepositTxStatus(buyer.trade, new MuSigDepositTxTracker(true),
                    new MuSigDepositTxStatus(EXPLORER_DEPOSIT_TX_ID, 150, 800_150));

            awaitCondition(() -> buyer.trade.getTradeState() == MuSigTradeState.BUYER_FORCE_CLOSED_TRADE);
            assertThat(buyer.rpc.closeTradeCalls).hasValue(0);
        }
    }

    // A snapshot comes with each block while musigd reports the trade Forced. A kept forced close (here the keyless
    // CloseTrade fails retryable) must not pile up events, and the trade still ends in the forced closure
    @Test
    void repeatedSnapshotsOfAForcedTradeKeepOneForcedClose() throws Exception {
        try (MediationFixture fixture = new MediationFixture(false, MuSigTradeState.SELLER_CONFIRMED_PAYMENT_RECEIPT)) {
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));
            fixture.rpc.closeTradeRefusal.set(MusigdTestFailures.retryable());
            fixture.rpc.tradeStatus.set(TradeStatus.newBuilder().setStatus("live").setState("TradeClosed:Forced")
                    .build());

            fixture.service.onDepositTxStatus(fixture.trade, new MuSigDepositTxTracker(true),
                    new MuSigDepositTxStatus(EXPLORER_DEPOSIT_TX_ID, 150, 800_150));
            awaitCondition(() -> fixture.trade.findDaemonProblem().isPresent());
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));
            fixture.service.onDepositTxStatus(fixture.trade, new MuSigDepositTxTracker(true),
                    new MuSigDepositTxStatus(EXPLORER_DEPOSIT_TX_ID, 151, 800_151));
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));

            assertThat(fixture.trade.getEventQueue()).hasSize(1);
            assertThat(fixture.trade.findDaemonProblem()).map(MuSigDaemonProblem::getDecision)
                    .contains(MuSigStepDecision.RETRY);
            assertThat(fixture.trade.getTradeState()).isEqualTo(MuSigTradeState.SELLER_CONFIRMED_PAYMENT_RECEIPT);

            fixture.rpc.closeTradeRefusal.set(null);
            fixture.service.onDepositTxStatus(fixture.trade, new MuSigDepositTxTracker(true),
                    new MuSigDepositTxStatus(EXPLORER_DEPOSIT_TX_ID, 152, 800_152));

            awaitCondition(() -> fixture.trade.getTradeState() == MuSigTradeState.SELLER_FORCE_CLOSED_TRADE);
            assertThat(fixture.trade.findDaemonProblem()).isEmpty();
        }
    }

    // close-timeouts.md rule 11, end to end: musigd closed the trade Forced, then message G arrives. Its CloseTrade and
    // the keyless one after it both get ILLEGAL_STATE; the trade ends in the forced closure without an alert
    @Test
    void aLateMessageGEndsInTheForcedClosure() throws Exception {
        try (MediationFixture fixture = new MediationFixture(false, MuSigTradeState.SELLER_CONFIRMED_PAYMENT_RECEIPT)) {
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));
            fixture.rpc.closeTradeRefusal.set(MusigdTestFailures.failure(Status.Code.FAILED_PRECONDITION,
                    Reason.REASON_ILLEGAL_STATE, Outcome.OUTCOME_NOT_APPLIED_PERMANENT));
            fixture.rpc.tradeStatus.set(TradeStatus.newBuilder().setStatus("live").setState("TradeClosed:Forced")
                    .build());
            MuSigTrade trade = fixture.trade;
            MuSigProtocol protocol = fixture.service.findProtocol(trade.getId()).orElseThrow();
            CooperativeClosureMessage_G message = new CooperativeClosureMessage_G("late-g", trade.getId(),
                    trade.getProtocolVersion(), trade.getPeer().getNetworkId(), trade.getMyself().getNetworkId(),
                    new bisq.common.data.ByteArray(MuSigTestKeys.scalar(5)));

            fixture.service.getExecutor().submit(() -> protocol.handle(message)).get(10, SECONDS);

            awaitCondition(() -> trade.getTradeState() == MuSigTradeState.SELLER_FORCE_CLOSED_TRADE);
            assertThat(trade.findDaemonProblem()).isEmpty();
            assertThat(trade.getMyself().getMyCloseTradeResponse()).isEmpty();
            assertThat(fixture.rpc.closeTradeCalls).hasValue(2);
        }
    }

    // INV-0005-28: the buyer cannot confirm the payment while a reorg took the confirmation of the DepositTx back
    @Test
    void thePaymentWaitsWhileTheDepositTxLostItsConfirmation() throws Exception {
        try (MediationFixture fixture = new MediationFixture(true, MuSigTradeState.DEPOSIT_TX_CONFIRMED)) {
            fixture.trade.setDepositTxStatus(new MuSigDepositTxStatus("ab".repeat(32), 0, 100));

            assertThatThrownBy(() -> fixture.service.paymentInitiated(fixture.trade))
                    .isInstanceOfSatisfying(MuSigDepositTxNotConfirmedException.class, e -> assertThat(e.getReason())
                            .isEqualTo(MuSigDepositTxNotConfirmedException.Reason.REORGED_BACK));
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));
            assertThat(fixture.trade.getTradeState()).isEqualTo(MuSigTradeState.DEPOSIT_TX_CONFIRMED);
        }
    }

    // The payment gate fails closed: without a snapshot of this run, for example right after a restart, it waits
    @Test
    void thePaymentWaitsWithoutASnapshotOfThisRun() throws Exception {
        try (MediationFixture fixture = new MediationFixture(true, MuSigTradeState.DEPOSIT_TX_CONFIRMED)) {
            assertThat(fixture.trade.depositTxStatusObservable().get()).isNull();

            assertThatThrownBy(() -> fixture.service.paymentInitiated(fixture.trade))
                    .isInstanceOfSatisfying(MuSigDepositTxNotConfirmedException.class, e -> assertThat(e.getReason())
                            .isEqualTo(MuSigDepositTxNotConfirmedException.Reason.NOT_KNOWN));
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));
            assertThat(fixture.trade.getTradeState()).isEqualTo(MuSigTradeState.DEPOSIT_TX_CONFIRMED);
        }
    }

    // The buyer cannot check whom to pay without the seller's account data, so the domain refuses the payment also when
    // a caller passes the desktop step (deposit-confirmation.md rule 9)
    @Test
    void thePaymentIsRefusedWithoutTheSellersAccountData() throws Exception {
        MuSigTrade trade = withoutPeersAccountData(createMediatedTrade(true, MuSigTradeState.DEPOSIT_TX_CONFIRMED));
        try (MediationFixture fixture = new MediationFixture(trade, true)) {
            fixture.trade.setDepositTxStatus(new MuSigDepositTxStatus("ab".repeat(32), 1, 100));

            assertThatThrownBy(() -> fixture.service.paymentInitiated(fixture.trade))
                    .isInstanceOf(MuSigPeerAccountDataMissingException.class);
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));
            assertThat(fixture.trade.getTradeState()).isEqualTo(MuSigTradeState.DEPOSIT_TX_CONFIRMED);
            assertThat(fixture.rpc.partialSignaturesCalls).as("no event reached the protocol").hasValue(0);
        }
    }

    // The control of the two refusal tests above: with the seller's account data and a confirmed DepositTx the payment
    // step reaches the daemon, so the counter of those tests can move
    @Test
    void thePaymentWithTheSellersAccountDataReachesTheDaemon() throws Exception {
        try (MediationFixture fixture = new MediationFixture(true, MuSigTradeState.DEPOSIT_TX_CONFIRMED)) {
            assertThat(fixture.trade.getPeer().getAccountPayload()).isPresent();
            fixture.trade.setDepositTxStatus(new MuSigDepositTxStatus("ab".repeat(32), 1, 100));

            fixture.service.paymentInitiated(fixture.trade);
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));

            assertThat(fixture.rpc.partialSignaturesCalls).hasValue(1);
        }
    }

    // Without the account data the buyer does not know whom to pay, whatever the chain shows, so that refusal comes
    // first and names the missing data
    @Test
    void thePaymentIsRefusedForMissingAccountDataBeforeTheDepositCheck() throws Exception {
        MuSigTrade trade = withoutPeersAccountData(createMediatedTrade(true, MuSigTradeState.DEPOSIT_TX_CONFIRMED));
        try (MediationFixture fixture = new MediationFixture(trade, true)) {
            assertThat(fixture.trade.findDepositPaymentBlocker()).as("the deposit check refuses as well").isPresent();

            assertThatThrownBy(() -> fixture.service.paymentInitiated(fixture.trade))
                    .isInstanceOf(MuSigPeerAccountDataMissingException.class);
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));
            assertThat(fixture.trade.getTradeState()).isEqualTo(MuSigTradeState.DEPOSIT_TX_CONFIRMED);
            assertThat(fixture.rpc.partialSignaturesCalls).hasValue(0);
        }
    }

    // The security manager banned the seller's account data, so the buyer must not pay to it. The domain
    // refuses the payment also when a caller passes the desktop step, and the ban is read from the live alerts
    @Test
    void thePaymentToBannedAccountDataIsRefusedAndPassesAgainOnceTheBanIsRemoved() throws Exception {
        try (MediationFixture fixture = new MediationFixture(true, MuSigTradeState.DEPOSIT_TX_CONFIRMED)) {
            fixture.trade.setDepositTxStatus(new MuSigDepositTxStatus("ab".repeat(32), 1, 100));
            AuthorizedAlertData ban = banOfAccountData("DE902");
            fixture.service.getAlertService().getAuthorizedAlertDataSet().add(ban);

            assertThatThrownBy(() -> fixture.service.paymentInitiated(fixture.trade))
                    .isInstanceOf(MuSigPeerAccountDataBannedException.class);
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));
            assertThat(fixture.trade.getTradeState()).isEqualTo(MuSigTradeState.DEPOSIT_TX_CONFIRMED);
            assertThat(fixture.rpc.partialSignaturesCalls).as("no event reached the protocol").hasValue(0);

            fixture.service.getAlertService().getAuthorizedAlertDataSet().remove(ban);
            fixture.service.paymentInitiated(fixture.trade);
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));

            assertThat(fixture.rpc.partialSignaturesCalls).hasValue(1);
        }
    }

    @Test
    void aBanOfOtherAccountDataDoesNotRefuseThePayment() throws Exception {
        try (MediationFixture fixture = new MediationFixture(true, MuSigTradeState.DEPOSIT_TX_CONFIRMED)) {
            fixture.trade.setDepositTxStatus(new MuSigDepositTxStatus("ab".repeat(32), 1, 100));
            fixture.service.getAlertService().getAuthorizedAlertDataSet().add(banOfAccountData("Tim Burns,98989"));

            fixture.service.paymentInitiated(fixture.trade);
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));

            assertThat(fixture.rpc.partialSignaturesCalls).hasValue(1);
        }
    }

    // The match reads the displayed account data, which needs the i18n bundles. A display string which cannot be
    // built refuses the payment instead of letting it through as not banned (fail closed)
    @Test
    void aFailingDisplayStringOfTheSellersAccountDataRefusesThePaymentAndSendsNoEvent() throws Exception {
        try (MediationFixture fixture = new MediationFixture(true, MuSigTradeState.DEPOSIT_TX_CONFIRMED)) {
            fixture.trade.setDepositTxStatus(new MuSigDepositTxStatus("ab".repeat(32), 1, 100));
            fixture.service.getAlertService().getAuthorizedAlertDataSet().add(banOfAccountData("DE902"));
            AccountPayload<?> payload = mock(AccountPayload.class);
            when(payload.getAccountDataDisplayString())
                    .thenThrow(new MissingResourceException("no bundle", "Res", "accountData"));
            fixture.trade.getPeer().setAccountPayload(payload);

            assertThatThrownBy(() -> fixture.service.paymentInitiated(fixture.trade))
                    .isInstanceOf(MissingResourceException.class);
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));

            assertThat(fixture.trade.getTradeState()).isEqualTo(MuSigTradeState.DEPOSIT_TX_CONFIRMED);
            assertThat(fixture.rpc.partialSignaturesCalls).as("no event reached the protocol").hasValue(0);
        }
    }

    // Missing account data is checked first: there is nothing to match, and the user gets the missing data refusal
    @Test
    void missingAccountDataIsRefusedBeforeTheBanCheck() throws Exception {
        MuSigTrade trade = withoutPeersAccountData(createMediatedTrade(true, MuSigTradeState.DEPOSIT_TX_CONFIRMED));
        try (MediationFixture fixture = new MediationFixture(trade, true)) {
            fixture.trade.setDepositTxStatus(new MuSigDepositTxStatus("ab".repeat(32), 1, 100));
            fixture.service.getAlertService().getAuthorizedAlertDataSet().add(banOfAccountData("DE902"));

            assertThatThrownBy(() -> fixture.service.paymentInitiated(fixture.trade))
                    .isInstanceOf(MuSigPeerAccountDataMissingException.class);
        }
    }

    // The ban guards the buyer's payment only. The seller's receipt of a payment which arrived is not refused, so the
    // seller can still release (activation.md, known limitations)
    @Test
    void theSellersReceiptIsNotRefusedForBannedAccountDataOfTheBuyer() throws Exception {
        try (MediationFixture fixture = new MediationFixture(false,
                MuSigTradeState.SELLER_RECEIVED_INITIATED_PAYMENT_MESSAGE)) {
            fixture.service.getAlertService().getAuthorizedAlertDataSet().add(banOfAccountData("DE902"));

            showTheDepositConfirmedOnRegtest(fixture.trade);
            fixture.service.paymentReceiptConfirmed(fixture.trade, NO_LATE_ACKNOWLEDGEMENT);

            assertThat(fixture.rpc.swapSigning.get(5, SECONDS)).isNotNull();
        }
    }

    // seller-release-cutoff.md: on the regtest of the test daemon a DepositTx in block 100 has the cutoff 103 and the
    // first Warning tip 104. A late stage without the acknowledgement of exactly that stage is refused before the
    // event, so no daemon call releases the key share
    @Test
    void aLateReceiptConfirmationWithoutTheAcknowledgementOfItsStageIsRefusedBeforeTheDaemon() throws Exception {
        try (MediationFixture fixture = new MediationFixture(false)) {
            MuSigTradeState state = fixture.trade.getTradeState();
            for (Map.Entry<Integer, Stage> late : Map.of(103, Stage.PAST_CUTOFF, 104, Stage.WARNING_DUE,
                    110, Stage.WARNING_DUE).entrySet()) {
                showTheDepositOnRegtest(fixture.trade, late.getKey());
                for (Stage acknowledged : Stage.values()) {
                    if (acknowledged == late.getValue()) {
                        continue;
                    }
                    assertThatThrownBy(() -> fixture.service.paymentReceiptConfirmed(fixture.trade, acknowledged))
                            .as("tip %s acknowledged as %s", late.getKey(), acknowledged)
                            .isInstanceOfSatisfying(MuSigLateReleaseException.class,
                                    e -> assertThat(e.getStage()).isEqualTo(late.getValue()));
                }
            }
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));
            assertThat(fixture.trade.getEventQueue()).isEmpty();
            assertThat(fixture.trade.getTradeState()).isEqualTo(state);
            assertThat(fixture.rpc.swapSigningCalls).as("no SignSwapTx").hasValue(0);
        }
    }

    @Test
    void aLateReceiptConfirmationWithTheAcknowledgementOfItsStageRunsOnce() throws Exception {
        for (Map.Entry<Integer, Stage> late : Map.of(103, Stage.PAST_CUTOFF, 104, Stage.WARNING_DUE).entrySet()) {
            try (MediationFixture fixture = new MediationFixture(false)) {
                showTheDepositOnRegtest(fixture.trade, late.getKey());

                fixture.service.paymentReceiptConfirmed(fixture.trade, late.getValue());

                assertThat(fixture.rpc.swapSigning.get(5, SECONDS)).as(late.getValue().name()).isNotNull();
                assertThat(fixture.rpc.swapSigningCalls).hasValue(1);
            }
        }
    }

    // The stage is computed again at the call: one which got worse while the dialog was shown asks again, and one
    // which went back from WARNING_DUE to PAST_CUTOFF (a reorg moved the DepositTx later) asks as well
    @Test
    void aLateStageOtherThanTheAcknowledgedOneAsksAgain() throws Exception {
        try (MediationFixture fixture = new MediationFixture(false)) {
            showTheDepositOnRegtest(fixture.trade, 104);
            assertThatThrownBy(() -> fixture.service.paymentReceiptConfirmed(fixture.trade, Stage.PAST_CUTOFF))
                    .isInstanceOfSatisfying(MuSigLateReleaseException.class,
                            e -> assertThat(e.getStage()).isEqualTo(Stage.WARNING_DUE));
            showTheDepositOnRegtest(fixture.trade, 103);
            assertThatThrownBy(() -> fixture.service.paymentReceiptConfirmed(fixture.trade, Stage.WARNING_DUE))
                    .isInstanceOfSatisfying(MuSigLateReleaseException.class,
                            e -> assertThat(e.getStage()).isEqualTo(Stage.PAST_CUTOFF));
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));
            assertThat(fixture.rpc.swapSigningCalls).hasValue(0);
        }
    }

    // A stage which got better than the acknowledged one (a reorg moved the DepositTx later) needs no acknowledgement
    @Test
    void aStageWhichGotBetterThanTheAcknowledgedOneRuns() throws Exception {
        try (MediationFixture fixture = new MediationFixture(false)) {
            showTheDepositOnRegtest(fixture.trade, 102);

            fixture.service.paymentReceiptConfirmed(fixture.trade, Stage.PAST_CUTOFF);

            assertThat(fixture.rpc.swapSigning.get(5, SECONDS)).isNotNull();
        }
    }

    // Without current chain data the seller cannot be told whether the release is late. Refusing would not protect a
    // paid seller and could last for good, so the release needs the acknowledgement of UNKNOWN
    @Test
    void withoutChainDataTheReceiptNeedsTheAcknowledgementOfTheUnknownStage() throws Exception {
        try (MediationFixture fixture = new MediationFixture(false)) {
            assertThat(fixture.trade.depositTxStatusObservable().get()).isNull();
            assertThatThrownBy(() -> fixture.service.paymentReceiptConfirmed(fixture.trade, Stage.ON_TIME))
                    .isInstanceOfSatisfying(MuSigLateReleaseException.class,
                            e -> assertThat(e.getStage()).isEqualTo(Stage.UNKNOWN));
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));
            assertThat(fixture.rpc.swapSigningCalls).hasValue(0);
            assertThat(fixture.trade.getEventQueue()).isEmpty();

            fixture.service.paymentReceiptConfirmed(fixture.trade, Stage.UNKNOWN);

            assertThat(fixture.rpc.swapSigning.get(5, SECONDS)).isNotNull();
        }
    }

    // A current snapshot which shows the DepositTx in no block, or a conflicted input, refuses the release whatever
    // was acknowledged, as the buyer's payment step does
    @Test
    void aDepositWhichIsNotInTheChainRefusesTheReceiptAlsoWithAnAcknowledgement() throws Exception {
        try (MediationFixture fixture = new MediationFixture(false)) {
            Map<MuSigDepositTxStatus, MuSigDepositTxNotConfirmedException.Reason> snapshots = Map.of(
                    new MuSigDepositTxStatus("ab".repeat(32), 0, 105),
                    MuSigDepositTxNotConfirmedException.Reason.REORGED_BACK,
                    new MuSigDepositTxStatus("ab".repeat(32), 3, 105, List.of(), true),
                    MuSigDepositTxNotConfirmedException.Reason.CONFLICTED);
            snapshots.forEach((snapshot, reason) -> {
                fixture.trade.setDepositTxStatus(snapshot);
                for (Stage acknowledged : Stage.values()) {
                    assertThatThrownBy(() -> fixture.service.paymentReceiptConfirmed(fixture.trade, acknowledged))
                            .as("%s acknowledged as %s", reason, acknowledged)
                            .isInstanceOfSatisfying(MuSigDepositTxNotConfirmedException.class,
                                    e -> assertThat(e.getReason()).isEqualTo(reason));
                }
            });
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));
            assertThat(fixture.rpc.swapSigningCalls).hasValue(0);
            assertThat(fixture.trade.getEventQueue()).isEmpty();
        }
    }

    // A halted seller learns of the halt, not of a late stage which it would acknowledge for nothing
    @Test
    void aRestrictionIsReportedBeforeTheLateStage() throws Exception {
        try (MediationFixture fixture = new MediationFixture(false)) {
            showTheDepositOnRegtest(fixture.trade, 104);
            fixture.service.getAlertService().getAuthorizedAlertDataSet().add(haltOfTrading());

            assertThatThrownBy(() -> fixture.service.paymentReceiptConfirmed(fixture.trade, Stage.ON_TIME))
                    .isInstanceOf(TradeRestrictedException.class);
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));
            assertThat(fixture.rpc.swapSigningCalls).hasValue(0);
        }
    }

    // seller-release-cutoff.md rule 9: a pending custom payout signature is reported before the late stage, so the
    // seller is not asked to acknowledge a release which waits anyway
    @Test
    void aPendingCustomPayoutSignatureIsReportedBeforeTheLateStage() throws Exception {
        try (MediationFixture fixture = new MediationFixture(false)) {
            fixture.trade.setDaemonTradeStatus(statusWithCustomPayout(119_900, 79_900));
            showTheDepositOnRegtest(fixture.trade, 103);
            assertThat(fixture.service.assessSellerRelease(fixture.trade).stage()).isEqualTo(Stage.PAST_CUTOFF);

            assertThatThrownBy(() -> fixture.service.paymentReceiptConfirmed(fixture.trade,
                    NO_LATE_ACKNOWLEDGEMENT))
                    .isInstanceOf(MuSigCustomPayoutSignaturePendingException.class);
            completeSigning(fixture.rpc.signing.get(5, SECONDS));
            fixture.finishProcessing();

            assertThat(fixture.rpc.swapSigning).isNotDone();
            assertThat(fixture.rpc.swapSigningCalls).hasValue(0);
        }
    }

    // seller-release-cutoff.md rule 9: the Warning path is reported before the late stage, as the trade ends on the
    // chain and a release there has no transition
    @Test
    void theWarningPathIsReportedBeforeTheLateStage() throws Exception {
        try (MediationFixture fixture = new MediationFixture(false)) {
            showTheDepositOnRegtest(fixture.trade, 104);
            fixture.trade.setDaemonTradeStatus(new MuSigDaemonTradeStatus(MuSigDaemonTradeStatus.Status.LIVE,
                    "BuyersWarning", Optional.empty(), 1, 0, MuSigDaemonTradeStatus.DepositTimeout.NONE, 0));
            assertThat(fixture.service.assessSellerRelease(fixture.trade).stage()).isEqualTo(Stage.WARNING_DUE);

            assertThatThrownBy(() -> fixture.service.paymentReceiptConfirmed(fixture.trade,
                    NO_LATE_ACKNOWLEDGEMENT))
                    .isInstanceOf(MuSigWarningPathException.class);
            fixture.finishProcessing();

            assertThat(fixture.rpc.swapSigningCalls).hasValue(0);
            assertThat(fixture.trade.getTradeState())
                    .isEqualTo(MuSigTradeState.SELLER_RECEIVED_INITIATED_PAYMENT_MESSAGE);
        }
    }

    // The daemon already released the key share (the answer of the release was lost, and the click came back): the
    // click only fetches the share again, so neither the stage nor an acknowledgement applies
    @Test
    void aReleaseWhichTheDaemonAlreadyMadeNeedsNoAcknowledgement() throws Exception {
        for (String state : List.of("SellerReadyToRelease", "TradeClosed:Forced")) {
            try (MediationFixture fixture = new MediationFixture(false)) {
                showTheDepositOnRegtest(fixture.trade, 110);
                fixture.trade.setDaemonTradeStatus(new MuSigDaemonTradeStatus(MuSigDaemonTradeStatus.Status.LIVE,
                        state, Optional.empty(), 1, 0, MuSigDaemonTradeStatus.DepositTimeout.NONE, 0));

                fixture.service.paymentReceiptConfirmed(fixture.trade, Stage.ON_TIME);

                assertThat(fixture.rpc.swapSigning.get(5, SECONDS)).as(state).isNotNull();
            }
        }
    }

    // The gate is at the user's click only. A step kept by a failed call runs again by itself, also past the cutoff:
    // the user confirmed, a later release is not worse than none, and a step which may have applied must reach the
    // daemon (step-failures.md rules 8, 9 and 12)
    @Test
    void aKeptReceiptConfirmationRunsAgainPastTheCutoffWithoutASecondAcknowledgement() throws Exception {
        try (MediationFixture fixture = new MediationFixture(false)) {
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));
            showTheDepositOnRegtest(fixture.trade, 102);
            fixture.service.paymentReceiptConfirmed(fixture.trade, NO_LATE_ACKNOWLEDGEMENT);
            fixture.rpc.swapSigning.get(5, SECONDS).onError(MusigdTestFailures.failure(Status.Code.UNAVAILABLE,
                    Reason.REASON_DAEMON_NOT_READY, Outcome.OUTCOME_NOT_APPLIED_RETRYABLE));
            awaitCondition(() -> fixture.trade.findDaemonProblem().isPresent());
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));
            assertThat(fixture.trade.getEventQueue()).singleElement().isInstanceOf(PaymentReceiptConfirmedEvent.class);

            showTheDepositOnRegtest(fixture.trade, 104);
            assertThat(fixture.service.assessSellerRelease(fixture.trade).stage()).isEqualTo(Stage.WARNING_DUE);
            MuSigProtocol protocol = fixture.service.findProtocol(fixture.trade.getId()).orElseThrow();
            fixture.caller.submit(() -> fixture.service.runKeptStep(protocol));

            awaitCondition(() -> fixture.rpc.swapSigningCalls.get() == 2);
        }
    }

    // A snapshot older than the stale limit is a view of the past, also while a retryable failure of the chain status
    // stream keeps the observation available, so on the mainnet profile the stage is UNKNOWN (close-timeouts.md rule 7
    // uses the same limit). The snapshot and the failure come through the stream of the chain watch
    @Test
    void aSnapshotAtTheStaleLimitGivesTheUnknownStageOnTheMainnetProfile() throws Exception {
        try (MediationFixture fixture = new MediationFixture(false)) {
            fixture.daemonNetwork.set(Network.NETWORK_SIGNET);
            fixture.service.getMuSigDaemonInfoProvider().stop();
            fixture.service.getMuSigDaemonInfoProvider().start();
            awaitCondition(() -> fixture.service.findDaemonNetwork().equals(Optional.of(BitcoinNetwork.TESTNET)));
            StreamObserver<TradeChainStatus> stream = fixture.rpc.chainStatus.get(5, SECONDS);
            stream.onNext(chainStatus(DEPOSIT_TX_ID_BYTES, 1));
            awaitCondition(() -> Optional.ofNullable(fixture.trade.depositTxStatusObservable().get())
                    .filter(snapshot -> snapshot.tipHeight() == 800_000).isPresent());
            assertThat(fixture.service.assessSellerRelease(fixture.trade).stage()).isEqualTo(Stage.ON_TIME);

            // A retryable failure of the stream reports the observation available, as the stream opens again. The
            // flag notifies only a change, so it is cleared first to see the callback run
            fixture.trade.setDepositTxObservationAvailable(false);
            stream.onError(MusigdTestFailures.failure(Status.Code.UNAVAILABLE, Reason.REASON_DAEMON_NOT_READY,
                    Outcome.OUTCOME_NOT_APPLIED_RETRYABLE));
            awaitCondition(() -> Boolean.TRUE.equals(fixture.trade.depositTxObservationAvailableObservable().get()));

            fixture.clock.addAndGet(MuSigTradeService.SWAP_DUE_SNAPSHOT_STALE_AFTER.toMillis() - 1);
            assertThat(fixture.service.assessSellerRelease(fixture.trade).stage()).isEqualTo(Stage.ON_TIME);
            fixture.clock.addAndGet(1);
            assertThat(fixture.service.assessSellerRelease(fixture.trade).stage()).isEqualTo(Stage.UNKNOWN);
            assertThatThrownBy(() -> fixture.service.paymentReceiptConfirmed(fixture.trade, Stage.ON_TIME))
                    .isInstanceOfSatisfying(MuSigLateReleaseException.class,
                            e -> assertThat(e.getStage()).isEqualTo(Stage.UNKNOWN));
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));
            assertThat(fixture.rpc.swapSigningCalls).hasValue(0);
        }
    }

    // musigd sends the status of an unchanged tip again: with a stale alert when its chain source stops answering, and
    // at once on a reopened stream. Such a snapshot keeps the date of the first receipt of its tip, so the age is the
    // age of the tip and a stalled chain view goes stale also while the stream delivers
    @Test
    void aSnapshotOfAnUnchangedTipKeepsTheDateOfItsFirstReceipt() throws Exception {
        try (MediationFixture fixture = new MediationFixture(false)) {
            fixture.daemonNetwork.set(Network.NETWORK_SIGNET);
            fixture.service.getMuSigDaemonInfoProvider().stop();
            fixture.service.getMuSigDaemonInfoProvider().start();
            awaitCondition(() -> fixture.service.findDaemonNetwork().equals(Optional.of(BitcoinNetwork.TESTNET)));
            String txId = "ab".repeat(32);
            fixture.service.onDepositTxStatus(fixture.trade, new MuSigDepositTxTracker(true),
                    new MuSigDepositTxStatus(txId, 1, 800_000));

            fixture.clock.addAndGet(MuSigTradeService.SWAP_DUE_SNAPSHOT_STALE_AFTER.toMillis() - 1);
            fixture.service.onDepositTxStatus(fixture.trade, new MuSigDepositTxTracker(true),
                    new MuSigDepositTxStatus(txId, 1, 800_000, List.of("chain source not answering"), false));
            assertThat(fixture.service.assessSellerRelease(fixture.trade).stage()).isEqualTo(Stage.ON_TIME);
            fixture.clock.addAndGet(1);
            assertThat(fixture.service.assessSellerRelease(fixture.trade).stage()).isEqualTo(Stage.UNKNOWN);

            fixture.service.onDepositTxStatus(fixture.trade, new MuSigDepositTxTracker(true),
                    new MuSigDepositTxStatus(txId, 2, 800_001));
            fixture.clock.addAndGet(MuSigTradeService.SWAP_DUE_SNAPSHOT_STALE_AFTER.toMillis() - 1);
            assertThat(fixture.service.assessSellerRelease(fixture.trade).stage()).isEqualTo(Stage.ON_TIME);
        }
    }

    // On regtest blocks come on demand, so a quiet chain is no stalled view: the age of the snapshot does not count
    @Test
    void theAgeOfTheSnapshotDoesNotCountOnRegtest() throws Exception {
        try (MediationFixture fixture = new MediationFixture(false)) {
            fixture.service.onDepositTxStatus(fixture.trade, new MuSigDepositTxTracker(true),
                    new MuSigDepositTxStatus("ab".repeat(32), 3, 102));
            fixture.clock.addAndGet(MuSigTradeService.SWAP_DUE_SNAPSHOT_STALE_AFTER.toMillis() * 10);

            assertThat(fixture.service.assessSellerRelease(fixture.trade).stage()).isEqualTo(Stage.DEADLINE_NEAR);
        }
    }

    // One limit for the stage of the release and for the wait for the daemon's Swap Tx: a snapshot is fresh while it is
    // younger than SWAP_DUE_SNAPSHOT_STALE_AFTER
    @Test
    void aSnapshotIsFreshWhileItIsYoungerThanTheStaleLimit() {
        long now = 1_000_000_000L;
        long stale = MuSigTradeService.SWAP_DUE_SNAPSHOT_STALE_AFTER.toMillis();
        assertThat(MuSigTradeService.isFreshSnapshot(Optional.of(now - stale + 1), now)).isTrue();
        assertThat(MuSigTradeService.isFreshSnapshot(Optional.of(now - stale), now)).isFalse();
        assertThat(MuSigTradeService.isFreshSnapshot(Optional.of(now - stale - 1), now)).isFalse();
        assertThat(MuSigTradeService.isFreshSnapshot(Optional.empty(), now)).isFalse();
    }

    // A snapshot dated after now means that the wall clock went back after its receipt (a time correction, a manual
    // change, a wrong clock after a sleep), so its age is not known. It is not fresh: on the mainnet profile the
    // stage is UNKNOWN, and the seller does not wait for the daemon's SwapTx on it. The next tip gets a date of the
    // corrected clock
    @Test
    void aSnapshotDatedAfterNowIsNotFresh() throws Exception {
        long now = 1_000_000_000L;
        assertThat(MuSigTradeService.isFreshSnapshot(Optional.of(now), now)).isTrue();
        assertThat(MuSigTradeService.isFreshSnapshot(Optional.of(now + 1), now)).isFalse();

        MuSigTrade trade = createMediatedTrade(false, MuSigTradeState.SELLER_CONFIRMED_PAYMENT_RECEIPT);
        trade.setDepositTxStatus(new MuSigDepositTxStatus(EXPLORER_DEPOSIT_TX_ID, 3, 800_100));
        Optional<MuSigDaemonTradeStatus> status = Optional.of(MuSigDaemonTradeStatus.fromProto(TradeStatus.newBuilder()
                .setStatus("live").setState("SellerReadyToRelease").setSwapDueTip(800_144).build()));
        assertThat(MuSigTradeService.waitsForTheDaemonsSwapTx(trade, status, Optional.of(now), now)).isTrue();
        assertThat(MuSigTradeService.waitsForTheDaemonsSwapTx(trade, status, Optional.of(now + 1), now)).isFalse();

        try (MediationFixture fixture = new MediationFixture(false)) {
            fixture.daemonNetwork.set(Network.NETWORK_SIGNET);
            fixture.service.getMuSigDaemonInfoProvider().stop();
            fixture.service.getMuSigDaemonInfoProvider().start();
            awaitCondition(() -> fixture.service.findDaemonNetwork().equals(Optional.of(BitcoinNetwork.TESTNET)));
            fixture.service.onDepositTxStatus(fixture.trade, new MuSigDepositTxTracker(true),
                    new MuSigDepositTxStatus("ab".repeat(32), 1, 800_000));
            assertThat(fixture.service.assessSellerRelease(fixture.trade).stage()).isEqualTo(Stage.ON_TIME);

            fixture.clock.addAndGet(-Duration.ofDays(1).toMillis());
            assertThat(fixture.service.assessSellerRelease(fixture.trade).stage()).isEqualTo(Stage.UNKNOWN);

            fixture.service.onDepositTxStatus(fixture.trade, new MuSigDepositTxTracker(true),
                    new MuSigDepositTxStatus("ab".repeat(32), 2, 800_001));
            assertThat(fixture.service.assessSellerRelease(fixture.trade).stage()).isEqualTo(Stage.ON_TIME);
        }
    }

    // The seller cannot check who paid without the buyer's account data
    @Test
    void theReceiptIsRefusedWithoutTheBuyersAccountData() throws Exception {
        MuSigTrade trade = withoutPeersAccountData(createMediatedTrade(false,
                MuSigTradeState.SELLER_RECEIVED_INITIATED_PAYMENT_MESSAGE));
        try (MediationFixture fixture = new MediationFixture(trade, true)) {
            assertThatThrownBy(() -> fixture.service.paymentReceiptConfirmed(fixture.trade, NO_LATE_ACKNOWLEDGEMENT))
                    .isInstanceOf(MuSigPeerAccountDataMissingException.class);
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));
            assertThat(fixture.trade.getTradeState()).isEqualTo(MuSigTradeState.SELLER_RECEIVED_INITIATED_PAYMENT_MESSAGE);
            assertThat(fixture.rpc.swapSigning).isNotDone();
        }
    }

    private static MuSigTrade withoutPeersAccountData(MuSigTrade trade) throws Exception {
        bisq.trade.protobuf.Trade proto = trade.toProto(false);
        bisq.trade.protobuf.TradeParty.Builder peer = (trade.isTaker() ? proto.getMaker() : proto.getTaker()).toBuilder();
        peer.getMuSigTradePartyBuilder().clearAccountPayload();
        bisq.trade.protobuf.Trade.Builder builder = proto.toBuilder();
        if (trade.isTaker()) {
            builder.setMaker(peer);
        } else {
            builder.setTaker(peer);
        }
        MuSigTrade withoutPeersAccountData = MuSigTrade.fromProto(builder.build());
        withoutPeersAccountData.setProtocolVersion(MuSigProtocol.VERSION);
        return withoutPeersAccountData;
    }

    // A failed GetTradeStatus (daemon down) and a closure which the buyer does not handle check again later
    @Test
    void buyersCloseTimeoutChecksAgainAfterAFailedStatusCallOrAnotherClosure() throws Exception {
        try (MediationFixture fixture = new MediationFixture(true, MuSigTradeState.BUYER_INITIATED_PAYMENT)) {
            fixture.rpc.tradeStatus.set(MusigdTestFailures.retryable());

            fixture.service.getExecutor().submit(() -> fixture.service.onCloseTradeTimeout(fixture.trade))
                    .get(10, SECONDS);

            assertThat(fixture.trade.getTradeState()).isEqualTo(MuSigTradeState.BUYER_INITIATED_PAYMENT);
            assertThat(fixture.service.hasCloseTradeTimeout(fixture.trade.getId())).isTrue();
            // A failed status call says nothing about the closure, so the buyer is not alerted yet
            assertThat(MuSigTradeAlert.find(fixture.trade)).isEmpty();

            fixture.rpc.tradeStatus.set(TradeStatus.newBuilder().setStatus("live")
                    .setState("TradeClosed:Cooperative").build());
            fixture.service.getExecutor().submit(() -> fixture.service.onCloseTradeTimeout(fixture.trade))
                    .get(10, SECONDS);

            // The buyer's close timeout handles only the seller's SwapTx: another closure keeps the state, shows
            // CLOSE_DELAYED and is checked hourly until the trade is closed or the mediator is asked
            assertThat(fixture.trade.getTradeState()).isEqualTo(MuSigTradeState.BUYER_INITIATED_PAYMENT);
            assertThat(fixture.service.hasCloseTradeTimeout(fixture.trade.getId())).isTrue();
            assertThat(fixture.rpc.tradeStatusCalls.get()).isEqualTo(2);
            assertThat(MuSigTradeAlert.find(fixture.trade)).contains(MuSigTradeAlert.CLOSE_DELAYED);
        }
    }

    // The stopped timer once stayed in its map, so that a later start armed nothing
    @Test
    void aStoppedCloseTimeoutCanStartAgain() throws Exception {
        try (MediationFixture fixture = new MediationFixture(true, MuSigTradeState.BUYER_INITIATED_PAYMENT)) {
            String tradeId = fixture.trade.getId();
            fixture.service.startCloseTradeTimeout(fixture.trade, new BuyersCloseTradeTimeoutEvent());
            long start = fixture.trade.getCloseTradeTimeoutStartDate().orElseThrow();
            fixture.service.stopCloseTradeTimeout(fixture.trade);
            assertThat(fixture.service.hasCloseTradeTimeout(tradeId)).isFalse();

            fixture.service.startCloseTradeTimeout(fixture.trade, new BuyersCloseTradeTimeoutEvent());

            assertThat(fixture.service.hasCloseTradeTimeout(tradeId)).isTrue();
            assertThat(fixture.trade.getCloseTradeTimeoutStartDate()).contains(start);
        }
    }

    // The start date is stored, so a restart arms the timeout again; removing the trade stops it
    @Test
    void storedTradeGetsItsCloseTimeoutAgainUntilItIsRemoved() throws Exception {
        MuSigTrade trade = createMediatedTrade(true, MuSigTradeState.BUYER_INITIATED_PAYMENT);
        trade.markCloseTradeTimeoutStarted(System.currentTimeMillis() - 3_600_000);
        MuSigTrade restored = MuSigTrade.fromProto(trade.toProto(false));
        restored.setProtocolVersion(MuSigProtocol.VERSION);
        assertThat(restored.getCloseTradeTimeoutStartDate()).isEqualTo(trade.getCloseTradeTimeoutStartDate());
        try (MediationFixture fixture = new MediationFixture(restored, true)) {
            assertThat(fixture.service.hasCloseTradeTimeout(restored.getId())).isTrue();

            fixture.service.removeTrade(restored);

            assertThat(fixture.service.hasCloseTradeTimeout(restored.getId())).isFalse();
        }
    }

    private static MuSigDaemonProblem problemOfStep(String step, MuSigStepDecision decision) {
        return new MuSigDaemonProblem(step, MusigdReason.UNSPECIFIED, MusigdOutcome.MAYBE_APPLIED, decision, 1,
                System.currentTimeMillis(), System.currentTimeMillis(), Optional.empty());
    }

    // A user action gets the rejection. A peer message is not lost: the network layer does not see the exception of a
    // listener, so the service submits the task again later.
    @Test
    void rejectedExecutorSubmissionIsReportedToTheCallerOrSubmittedAgain() throws Exception {
        try (MediationFixture fixture = new MediationFixture(true)) {
            // The payment gate needs a confirmed snapshot of this run before the action reaches the executor
            fixture.trade.setDepositTxStatus(new MuSigDepositTxStatus("ab".repeat(32), 1, 100));
            fixture.service.getExecutor().shutdown();

            for (Runnable action : List.<Runnable>of(
                    () -> fixture.service.acceptMediationResult(fixture.trade),
                    () -> fixture.service.rejectMediationResult(fixture.trade),
                    () -> fixture.service.requestMediation(fixture.trade),
                    () -> fixture.service.rejectMediationResultAndRequestArbitration(fixture.trade),
                    () -> fixture.service.paymentInitiated(fixture.trade))) {
                assertThatThrownBy(action::run).isInstanceOf(RejectedExecutionException.class);
            }
            for (Runnable message : List.<Runnable>of(
                    () -> fixture.service.onMessage(createPsbtMessage(fixture.trade)),
                    () -> fixture.service.onMessage(createMediationMessage(fixture.trade, MediationCaseState.RE_OPENED)))) {
                assertThatCode(message::run).doesNotThrowAnyException();
            }
            assertThat(fixture.service.getWaitingResubmissions()).isEqualTo(2);
        }
    }

    // Only the executor's own queue decides whether a take offer request can run now
    @Test
    void aTakeOfferRequestCanRunWhileTheQueueHasRoom() throws Exception {
        ThreadPoolExecutor pool = new ThreadPoolExecutor(1, 1, 0, SECONDS, new ArrayBlockingQueue<>(1));
        CountDownLatch release = new CountDownLatch(1);
        try {
            assertThat(MuSigTradeService.canRunTaskNow(pool)).isTrue();
            // The first task runs on the only thread, the second fills the queue
            pool.submit(() -> {
                release.await();
                return null;
            });
            pool.submit(() -> {});
            assertThat(MuSigTradeService.canRunTaskNow(pool)).isFalse();
        } finally {
            release.countDown();
            pool.shutdown();
        }
        assertThat(MuSigTradeService.canRunTaskNow(pool)).isFalse();
    }

    @Test
    void acceptanceRequiresDepositConfirmation() throws Exception {
        try (MediationFixture fixture = new MediationFixture(true,
                MuSigTradeState.MAKER_RECEIVED_ACCOUNT_PAYLOAD_AND_DEPOSIT_TX)) {
            fixture.service.acceptMediationResult(fixture.trade);
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));
            assertThat(fixture.rpc.signing).isNotDone();

            fixture.rpc.chainStatus.get(5, SECONDS).onNext(chainStatus(DEPOSIT_TX_ID_BYTES, 1));
            awaitCondition(() -> fixture.trade.getTradeState() == MuSigTradeState.DEPOSIT_TX_CONFIRMED);
            fixture.service.acceptMediationResult(fixture.trade);
            completeSigning(fixture.rpc.signing.get(5, SECONDS));

            fixture.finishProcessing();
            assertThat(fixture.trade.getTradeState()).isEqualTo(MuSigTradeState.CUSTOM_PAYOUT_SIGNED);
        }
    }

    // INV-0005-22: only the daemon's confirmation confirms the DepositTx, also with the dev shortcuts which once
    // allowed a skip
    @Test
    void depositIsNotConfirmedWithoutTheDaemonsConfirmation() throws Exception {
        boolean wasDevMode = DevMode.isDevMode();
        DevMode.setDevMode(true);
        try (MediationFixture fixture = new MediationFixture(true,
                MuSigTradeState.MAKER_RECEIVED_ACCOUNT_PAYLOAD_AND_DEPOSIT_TX)) {
            assertThat(fixture.service.devShortcutsAllowed()).isTrue();
            fixture.rpc.chainStatus.get(5, SECONDS).onNext(chainStatus(DEPOSIT_TX_ID_BYTES, 0));
            awaitCondition(() -> fixture.trade.depositTxStatusObservable().get() != null);

            fixture.finishProcessing();
            assertThat(fixture.trade.getTradeState())
                    .isEqualTo(MuSigTradeState.MAKER_RECEIVED_ACCOUNT_PAYLOAD_AND_DEPOSIT_TX);
            assertThat(fixture.trade.getDepositTxId()).isEqualTo(EXPLORER_DEPOSIT_TX_ID);
        } finally {
            DevMode.setDevMode(wasDevMode);
        }
    }

    @Test
    void acceptanceRequiresClosedMediation() throws Exception {
        try (MediationFixture fixture = new MediationFixture(true)) {
            synchronized (fixture.service.getTradeProtocolById().get(fixture.trade.getId())) {
                fixture.trade.getTradeDispute().setDisputeState(MuSigDisputeState.MEDIATION_RE_OPENED);
            }
            fixture.service.acceptMediationResult(fixture.trade);
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));
            assertThat(fixture.rpc.signing).isNotDone();

            synchronized (fixture.service.getTradeProtocolById().get(fixture.trade.getId())) {
                fixture.trade.getTradeDispute().setDisputeState(MuSigDisputeState.MEDIATION_CLOSED);
            }
            fixture.service.acceptMediationResult(fixture.trade);
            completeSigning(fixture.rpc.signing.get(5, SECONDS));

            fixture.finishProcessing();
            assertThat(fixture.trade.getTradeState()).isEqualTo(MuSigTradeState.CUSTOM_PAYOUT_SIGNED);
        }
    }

    @Test
    void acceptanceIsRefusedAfterPeerRejection() throws Exception {
        try (MediationFixture fixture = new MediationFixture(true)) {
            MuSigMediationResultRejectionMessage rejection = new MuSigMediationResultRejectionMessage(
                    "peer-rejection", fixture.trade.getId(), MuSigProtocol.VERSION,
                    fixture.trade.getPeer().getNetworkId(), fixture.trade.getMyself().getNetworkId(),
                    MuSigMediationResultService.getMediationResultHash(
                            fixture.trade.getTradeDispute().getMuSigMediationResult().orElseThrow()));

            fixture.service.onMessage(rejection);

            fixture.service.acceptMediationResult(fixture.trade);
            fixture.finishProcessing();
            assertThat(fixture.trade.getPeer().isMediationResultRejected()).isTrue();
            assertThat(fixture.rpc.signing).isNotDone();
        }
    }

    @Test
    void takeOfferRejectionIsReportedFromTheReceivingIdentity() {
        NetworkService networkService = mock(NetworkService.class);
        IdentityService identityService = mock(IdentityService.class);
        SetupTradeMessage_A request = mock(SetupTradeMessage_A.class);
        Identity makerIdentity = mock(Identity.class);
        NetworkIdWithKeyPair makerNetworkIdWithKeyPair = mock(NetworkIdWithKeyPair.class);
        NetworkId makerNetworkId = createNetworkId("maker", 9997);
        NetworkId takerNetworkId = createNetworkId("taker", 9999);
        when(request.getTradeId()).thenReturn("trade-id");
        when(request.getReceiver()).thenReturn(makerNetworkId);
        when(request.getSender()).thenReturn(takerNetworkId);
        when(identityService.findAnyIdentityByNetworkId(makerNetworkId)).thenReturn(Optional.of(makerIdentity));
        when(makerIdentity.getNetworkId()).thenReturn(makerNetworkId);
        when(makerIdentity.getNetworkIdWithKeyPair()).thenReturn(makerNetworkIdWithKeyPair);
        when(networkService.confidentialSend(any(), eq(takerNetworkId), same(makerNetworkIdWithKeyPair)))
                .thenReturn(CompletableFuture.completedFuture(null));
        TradeProtocolException rejection = new TradeProtocolException("x".repeat(600),
                TradeProtocolFailure.PRICE_DEVIATION);

        MuSigTradeService.reportTakeOfferRejection(networkService, identityService, request, rejection);

        ArgumentCaptor<MuSigReportErrorMessage> captor = ArgumentCaptor.forClass(MuSigReportErrorMessage.class);
        verify(networkService).confidentialSend(captor.capture(), eq(takerNetworkId), same(makerNetworkIdWithKeyPair));
        MuSigReportErrorMessage report = captor.getValue();
        assertThat(report.getTradeId()).isEqualTo("trade-id");
        assertThat(report.getProtocolVersion()).isEqualTo(MuSigProtocol.VERSION);
        assertThat(report.getSender()).isEqualTo(makerNetworkId);
        assertThat(report.getReceiver()).isEqualTo(takerNetworkId);
        assertThat(report.getTradeProtocolFailure()).isEqualTo(TradeProtocolFailure.PRICE_DEVIATION);
        assertThat(report.getErrorMessage()).hasSize(MuSigReportErrorMessage.MAX_LENGTH_ERROR_MESSAGE);
        assertThat(report.getStackTrace()).isEmpty();
    }

    @Test
    void takeOfferRejectionIsNotSentWithoutTheReceivingIdentity() {
        NetworkService networkService = mock(NetworkService.class);
        IdentityService identityService = mock(IdentityService.class);
        SetupTradeMessage_A request = mock(SetupTradeMessage_A.class);
        NetworkId makerNetworkId = createNetworkId("maker", 9997);
        when(request.getTradeId()).thenReturn("trade-id");
        when(request.getReceiver()).thenReturn(makerNetworkId);
        when(identityService.findAnyIdentityByNetworkId(makerNetworkId)).thenReturn(Optional.empty());

        MuSigTradeService.reportTakeOfferRejection(networkService, identityService, request,
                new TradeProtocolException(TradeProtocolFailure.OFFER_NOT_AVAILABLE));

        verify(networkService, never()).confidentialSend(any(), any(), any());
    }

    @Test
    void takeOfferRejectionSendFailuresDoNotEscape() {
        NetworkService networkService = mock(NetworkService.class);
        IdentityService identityService = mock(IdentityService.class);
        SetupTradeMessage_A request = mock(SetupTradeMessage_A.class);
        Identity makerIdentity = mock(Identity.class);
        NetworkIdWithKeyPair makerNetworkIdWithKeyPair = mock(NetworkIdWithKeyPair.class);
        NetworkId makerNetworkId = createNetworkId("maker", 9997);
        NetworkId takerNetworkId = createNetworkId("taker", 9999);
        when(request.getTradeId()).thenReturn("trade-id");
        when(request.getReceiver()).thenReturn(makerNetworkId);
        when(request.getSender()).thenReturn(takerNetworkId);
        when(identityService.findAnyIdentityByNetworkId(makerNetworkId)).thenReturn(Optional.of(makerIdentity));
        when(makerIdentity.getNetworkId()).thenReturn(makerNetworkId);
        when(makerIdentity.getNetworkIdWithKeyPair()).thenReturn(makerNetworkIdWithKeyPair);
        when(networkService.confidentialSend(any(), eq(takerNetworkId), same(makerNetworkIdWithKeyPair)))
                .thenThrow(new IllegalStateException("synchronous send failure"))
                .thenReturn(CompletableFuture.failedFuture(new IllegalStateException("asynchronous send failure")));

        assertThatCode(() -> MuSigTradeService.reportTakeOfferRejection(networkService, identityService, request,
                new TradeProtocolException(TradeProtocolFailure.OFFER_NOT_AVAILABLE)))
                .doesNotThrowAnyException();
        assertThatCode(() -> MuSigTradeService.reportTakeOfferRejection(networkService, identityService, request,
                new TradeProtocolException(TradeProtocolFailure.OFFER_NOT_AVAILABLE)))
                .doesNotThrowAnyException();
    }

    private static NetworkId createNetworkId(String keyIdSuffix, int port) {
        AddressByTransportTypeMap addresses = new AddressByTransportTypeMap(Map.of(
                TransportType.CLEAR, new ClearnetAddress("127.0.0.1", port)));
        KeyPair keyPair = KeyGeneration.generateDefaultEcKeyPair();
        return new NetworkId(addresses, new PubKey(keyPair.getPublic(), "test-key-" + keyIdSuffix));
    }

    private static UserProfile createUserProfile(NetworkId networkId, String nickname) {
        ProofOfWork proofOfWork = new ProofOfWork(networkId.getPubKey().getHash(), 0, null, 1.0, new byte[72], 0);
        return new UserProfile(1, nickname, proofOfWork, 0, networkId, "", "", "1.0.0");
    }

    private static void completeSigning(StreamObserver<bisq.trade.protobuf.CustomPayoutPsbt> response) {
        response.onNext(new CustomPayoutPsbt(MuSigTestPsbts.psbt(), CUSTOM_PAYOUT_TX_ID, 119_900, 79_900).toProto(false));
        response.onCompleted();
    }

    private static void completeClosing(StreamObserver<CustomCloseTradeResponse> response) {
        response.onNext(CustomCloseTradeResponse.newBuilder()
                .setCustomPayoutTx(ByteString.copyFrom(MuSigTestPsbts.signedTx())).build());
        response.onCompleted();
    }

    private static MuSigMediationStateChangeMessage createMediationMessage(MuSigTrade trade, MediationCaseState state) {
        return new MuSigMediationStateChangeMessage("mediation-state", trade.getId(),
                trade.getContract().getMediator().orElseThrow().getNetworkId(), state,
                trade.getTradeDispute().getMuSigMediationResult(), trade.getTradeDispute().getMediationResultSignature());
    }

    private static MuSigCustomPayoutPsbtMessage createPsbtMessage(MuSigTrade trade) {
        return createPsbtMessage(trade, trade.getPeer().getNetworkId());
    }

    private static MuSigCustomPayoutPsbtMessage createPsbtMessage(MuSigTrade trade, NetworkId sender) {
        return new MuSigCustomPayoutPsbtMessage("peer-psbt", trade.getId(), MuSigProtocol.VERSION,
                sender, trade.getMyself().getNetworkId(),
                MuSigMediationResultService.getMediationResultHash(trade.getTradeDispute().getMuSigMediationResult().orElseThrow()),
                CUSTOM_PAYOUT_TX_ID, MuSigTestPsbts.psbtOfOtherSigner());
    }

    private static MuSigMediationResultRejectionMessage createRejectionMessage(MuSigTrade trade) {
        return new MuSigMediationResultRejectionMessage("peer-rejection", trade.getId(), MuSigProtocol.VERSION,
                trade.getPeer().getNetworkId(), trade.getMyself().getNetworkId(),
                MuSigMediationResultService.getMediationResultHash(trade.getTradeDispute().getMuSigMediationResult().orElseThrow()));
    }

    // The tasks of a trade wait in its lane while a task waits for an RPC response under the monitor of the protocol
    // (step-failures.md rule 21). While a step has its RPC in flight outside of the monitor, they run and wait on the
    // monitor for the step (rule 25).
    private static void awaitProtocolWaiters(MediationFixture fixture, int count) throws InterruptedException {
        long deadline = System.nanoTime() + SECONDS.toNanos(5);
        while (System.nanoTime() < deadline) {
            long waitingForTheStep = countStepWaiters(fixture);
            if (fixture.service.countWaitingTradeTasks(fixture.trade.getId()) + waitingForTheStep >= count) {
                return;
            }
            Thread.sleep(10);
        }
        throw new AssertionError("Expected " + count + " tasks waiting for the trade");
    }

    // The threads which wait on the monitor of the protocol for the step in flight (awaitNoStepInFlight)
    private static long countStepWaiters(MediationFixture fixture) {
        Object monitor = fixture.service.getTradeProtocolById().get(fixture.trade.getId());
        return Arrays.stream(ManagementFactory.getThreadMXBean().dumpAllThreads(false, false))
                .filter(info -> info.getThreadState() == Thread.State.WAITING && info.getLockInfo() != null &&
                        info.getLockInfo().getIdentityHashCode() == System.identityHashCode(monitor))
                .count();
    }

    private static void awaitMonitorWaiters(Object monitor, int count) throws InterruptedException {
        // Observe actual contention; a queued task alone would not exercise same-trade locking.
        long deadline = System.nanoTime() + SECONDS.toNanos(5);
        while (System.nanoTime() < deadline) {
            long waiters = Arrays.stream(ManagementFactory.getThreadMXBean().dumpAllThreads(false, false))
                    .filter(info -> info.getThreadState() == Thread.State.BLOCKED && info.getLockInfo() != null &&
                            info.getLockInfo().getIdentityHashCode() == System.identityHashCode(monitor))
                    .count();
            if (waiters >= count) {
                return;
            }
            Thread.sleep(10);
        }
        throw new AssertionError("Expected " + count + " tasks waiting for the monitor");
    }

    /* --------------------------------------------------------------------- */
    // Redaction of the account data of finished trades (closed-trades.md rule 13g)
    /* --------------------------------------------------------------------- */

    private static final long DAY = TimeUnit.DAYS.toMillis(1);

    // A closure which musigd can no longer replace: a Swap Tx, Custom Payout Tx or payout sweep is final
    @ParameterizedTest
    @CsvSource({"true, BUYER_CLOSED_TRADE, TradeClosed:Cooperative",
            "false, SELLER_CLOSED_TRADE, TradeClosed:Cooperative",
            "false, SELLER_FORCE_CLOSED_TRADE, TradeClosed:Forced",
            "true, BUYER_FORCE_CLOSED_TRADE, TradeClosed:Forced",
            "true, CUSTOM_PAYOUT_CLOSED_TRADE, TradeClosed:Custom"})
    void aPositiveReadOfTheClosureRemovesTheAccountDataAndTheQueueOfAnOldFinishedTrade(boolean isBuyer,
                                                                                         MuSigTradeState state,
                                                                                         String daemonState)
            throws Exception {
        MuSigTrade trade = finishedTrade(isBuyer, state, 91);
        try (MediationFixture fixture = startedWithoutRead(trade)) {
            assertThat(trade.getEventQueue()).hasSize(1);
            fixture.rpc.tradeStatus.set(closedStatus(daemonState, true));

            redactAccountData(fixture);

            assertThat(fixture.rpc.tradeStatusCalls.get()).isEqualTo(1);
            assertThat(trade.getMyself().getAccountPayload()).isEmpty();
            assertThat(trade.getPeer().getAccountPayload()).isEmpty();
            assertThat(trade.getEventQueue()).isEmpty();
            assertThat(trade.getTradeState()).isEqualTo(state);
            assertThat(trade.findWarningPathClosure()).isEmpty();
            verify(fixture.persistence, times(1)).persistAsync(any());
            // What the store holds after the write: the next load has neither the payloads nor the queued message
            bisq.trade.protobuf.Trade stored = trade.toProto(false);
            assertThat(stored.getQueuedTradeMessagesList()).isEmpty();
            MuSigTrade reloaded = MuSigTrade.fromProto(stored);
            assertThat(reloaded.getMyself().getAccountPayload()).isEmpty();
            assertThat(reloaded.getPeer().getAccountPayload()).isEmpty();
            assertThat(reloaded.getEventQueue()).isEmpty();

            // Nothing is left to remove: no read and no write
            clearInvocations(fixture.persistence);
            redactAccountData(fixture);

            assertThat(fixture.rpc.tradeStatusCalls.get()).isEqualTo(1);
            verify(fixture.persistence, never()).persistAsync(any());
        }
    }

    @Test
    void aTradeWhichCompletedLessThanTheDaysOfTheSettingAgoKeepsItsData() throws Exception {
        MuSigTrade trade = finishedTrade(true, MuSigTradeState.BUYER_CLOSED_TRADE, 89);
        try (MediationFixture fixture = startedWithoutRead(trade)) {
            fixture.rpc.tradeStatus.set(closedStatus("TradeClosed:Cooperative", true));

            redactAccountData(fixture);

            assertThat(fixture.rpc.tradeStatusCalls.get()).isZero();
            assertKept(fixture, trade);
        }
    }

    // A changeable closure is never removed on the status of an earlier read, here a positive one which a daemon that
    // is not ready now, or a read which fails now, cannot confirm
    @Test
    void aChangeableClosureKeepsItsDataWithoutAReadInThisRun() throws Exception {
        MuSigTrade notReady = finishedTrade(true, MuSigTradeState.BUYER_CLOSED_TRADE, 91);
        try (MediationFixture fixture = new MediationFixture(notReady, false, false)) {
            fixture.initialize();
            fixture.rpc.tradeStatusCalls.set(0);
            awaitNoWritePending(fixture.service);
            clearInvocations(fixture.persistence);
            fixture.rpc.tradeStatus.set(closedStatus("TradeClosed:Cooperative", true));
            setDaemonTradeStatus(fixture, notReady, positiveStatus("TradeClosed:Cooperative"));

            redactAccountData(fixture);

            assertThat(fixture.rpc.tradeStatusCalls.get()).isZero();
            assertKept(fixture, notReady);
        }
        MuSigTrade failedRead = finishedTrade(true, MuSigTradeState.BUYER_CLOSED_TRADE, 91);
        try (MediationFixture fixture = startedWithoutRead(failedRead)) {
            setDaemonTradeStatus(fixture, failedRead, positiveStatus("TradeClosed:Cooperative"));

            redactAccountData(fixture);

            assertThat(fixture.rpc.tradeStatusCalls.get()).isEqualTo(1);
            assertKept(fixture, failedRead);
        }
    }

    // The read applies a closure of the Warning path which replaced the trade's closure, and the data stays: the
    // peer's Claim and both Redirects are dispute evidence, and no closure of the Warning path is redacted
    @ParameterizedTest
    @CsvSource({"true, BUYER_CLOSED_TRADE, TradeClosed:SellersClaim, PEERS_CLAIM_CLOSED_TRADE, true",
            "false, SELLER_FORCE_CLOSED_TRADE, TradeClosed:SellersRedirect, OWN_REDIRECT_CLOSED_TRADE, true",
            "true, CUSTOM_PAYOUT_CLOSED_TRADE, TradeClosed:SellersRedirect, PEERS_REDIRECT_CLOSED_TRADE, true",
            "true, BUYER_CLOSED_TRADE, TradeClosed:BuyersClaim, OWN_CLAIM_CLOSED_TRADE, false",
            "false, SELLER_CLOSED_TRADE, TradeClosed:Penalty, PENALTY_CLOSED_TRADE, false"})
    void aReadWhichReportsAClosureOfTheWarningPathKeepsTheDataAndStoresTheClosure(boolean isBuyer,
                                                                                 MuSigTradeState state,
                                                                                 String daemonState,
                                                                                 MuSigTradeState closure,
                                                                                 boolean evidence)
            throws Exception {
        MuSigTrade trade = finishedTrade(isBuyer, state, 91);
        try (MediationFixture fixture = startedWithoutRead(trade)) {
            fixture.rpc.tradeStatus.set(closedStatus(daemonState, true));

            redactAccountData(fixture);

            assertThat(trade.getClosureState()).isEqualTo(closure);
            assertThat(MuSigClosedTrade.isDisputeEvidence(trade)).isEqualTo(evidence);
            assertThat(trade.getMyself().getAccountPayload()).isPresent();
            assertThat(trade.getPeer().getAccountPayload()).isPresent();
            assertThat(trade.getEventQueue()).hasSize(1);
            verify(fixture.persistence, times(1)).persistAsync(any());

            // The stored closure needs no further read
            clearInvocations(fixture.persistence);
            redactAccountData(fixture);

            assertThat(fixture.rpc.tradeStatusCalls.get()).isEqualTo(1);
            verify(fixture.persistence, never()).persistAsync(any());
        }
    }

    // Each of them is no proof that the closure can no longer change, also when the flag is set
    @ParameterizedTest
    @MethodSource("closureReadsWithoutProof")
    void aReadWithoutAPositiveReportKeepsTheData(Object answer) throws Exception {
        MuSigTrade trade = finishedTrade(true, MuSigTradeState.BUYER_CLOSED_TRADE, 91);
        try (MediationFixture fixture = startedWithoutRead(trade)) {
            fixture.rpc.tradeStatus.set(answer);

            redactAccountData(fixture);

            assertThat(fixture.rpc.tradeStatusCalls.get()).isEqualTo(1);
            assertThat(trade.findWarningPathClosure()).isEmpty();
            assertKept(fixture, trade);
        }
    }

    private static Stream<Arguments> closureReadsWithoutProof() {
        return Stream.of(
                Arguments.of(Status.UNAVAILABLE.asRuntimeException()),
                Arguments.of(MusigdTestFailures.failure(Status.Code.NOT_FOUND, Reason.REASON_TRADE_NOT_FOUND,
                        Outcome.OUTCOME_NOT_APPLIED_PERMANENT)),
                // A daemon without GetTradeStatus
                Arguments.of(Status.UNIMPLEMENTED.asRuntimeException()),
                Arguments.of(TradeStatus.newBuilder().setStatus("unloadable").setWarningObligationsEnded(true).build()),
                Arguments.of(TradeStatus.newBuilder().setStatus("aborted").setWarningObligationsEnded(true).build()),
                Arguments.of(TradeStatus.newBuilder().setStatus("degraded").setState("TradeClosed:Cooperative")
                        .setWarningObligationsEnded(true).build()),
                Arguments.of(TradeStatus.newBuilder().setStatus("a-new-status").setState("TradeClosed:Cooperative")
                        .setWarningObligationsEnded(true).build()),
                Arguments.of(closedStatus("TradeClosed:SomethingNew", true)),
                Arguments.of(closedStatus("BuyersWarning", true)),
                Arguments.of(closedStatus("SellersWarning", true)),
                Arguments.of(closedStatus("TradeClosed:Cooperative", true).toBuilder().setErrorState("Reorged")
                        .build()),
                Arguments.of(closedStatus("TradeClosed:Cooperative", true).toBuilder().setErrorState("StaleStore")
                        .build()),
                // Both payouts unspent, a Warning Tx waiting for its answer, no snapshot yet, or an older daemon
                Arguments.of(closedStatus("TradeClosed:Cooperative", false)),
                Arguments.of(closedStatus("TradeClosed:Forced", false)),
                Arguments.of(TradeStatus.newBuilder().setStatus("live").setState("TradeClosed:Cooperative").build()));
    }

    // The field of the setting stores each value which the user types: on the way to 365 it holds 36. Such a value
    // removes nothing, neither in the run of the change nor in an hourly run: only a value which stayed unchanged for
    // the delay counts, and a later change within the delay replaces the run of an earlier one
    @Test
    void aValueOnTheWayToTheTypedSettingRemovesNothing() throws Exception {
        MuSigTrade young = finishedTrade(true, MuSigTradeState.BUYER_CLOSED_TRADE, 40);
        MuSigTrade old = finishedTrade(false, MuSigTradeState.SELLER_CLOSED_TRADE, 100);
        List<ScheduledRun> pendingAtShutdown;
        try (MediationFixture fixture = new MediationFixture(young, false)) {
            fixture.service.getPersistableStore().addTrade(old);
            fixture.numDaysAfterRedactingTradeData.set(365);
            fixture.initialize();
            awaitNoWritePending(fixture.service);
            fixture.rpc.tradeStatusCalls.set(0);
            clearInvocations(fixture.persistence);
            fixture.rpc.tradeStatus.set(closedStatus("TradeClosed:Cooperative", true));

            fixture.numDaysAfterRedactingTradeData.set(36);
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));
            redactAccountData(fixture);

            assertThat(fixture.rpc.tradeStatusCalls.get()).isZero();
            assertKept(fixture, young);
            assertKept(fixture, old);

            fixture.numDaysAfterRedactingTradeData.set(365);

            assertThat(runSettingChangeRuns(fixture)).isEqualTo(1);
            assertThat(fixture.rpc.tradeStatusCalls.get()).isZero();
            assertKept(fixture, young);
            assertKept(fixture, old);

            // A value which the user keeps removes the data in the run of its change
            changeSettingAndWait(fixture, 60);

            assertThat(fixture.rpc.tradeStatusCalls.get()).isEqualTo(1);
            assertThat(old.getPeer().getAccountPayload()).isEmpty();
            assertThat(young.getPeer().getAccountPayload()).isPresent();

            fixture.numDaysAfterRedactingTradeData.set(30);
            pendingAtShutdown = List.copyOf(fixture.settingChangeRuns);
        }
        // The shutdown cancels the run which a change scheduled
        assertThat(pendingAtShutdown).singleElement().satisfies(run -> assertThat(run.cancelled()).isTrue());
    }

    // Only a lower value waits for the delay: a raise keeps more data, so a run within the delay uses it at once
    @Test
    void aRaiseOfTheSettingKeepsTheDataAlsoWithinTheDelay() throws Exception {
        MuSigTrade trade = finishedTrade(true, MuSigTradeState.BUYER_CLOSED_TRADE, 40);
        try (MediationFixture fixture = new MediationFixture(trade, false)) {
            fixture.numDaysAfterRedactingTradeData.set(30);
            fixture.initialize();
            awaitNoWritePending(fixture.service);
            fixture.rpc.tradeStatusCalls.set(0);
            clearInvocations(fixture.persistence);
            fixture.rpc.tradeStatus.set(closedStatus("TradeClosed:Cooperative", true));

            fixture.numDaysAfterRedactingTradeData.set(365);
            redactAccountData(fixture);

            assertThat(fixture.rpc.tradeStatusCalls.get()).isZero();
            assertKept(fixture, trade);
        }
    }

    // A run which a later change replaced does nothing, also when its scheduler runs it after the cancel
    @Test
    void aReplacedRunOfTheSettingDoesNothing() throws Exception {
        MuSigTrade trade = finishedTrade(true, MuSigTradeState.BUYER_CLOSED_TRADE, 100);
        try (MediationFixture fixture = new MediationFixture(trade, false)) {
            fixture.numDaysAfterRedactingTradeData.set(365);
            fixture.initialize();
            awaitNoWritePending(fixture.service);
            fixture.rpc.tradeStatusCalls.set(0);
            clearInvocations(fixture.persistence);
            fixture.rpc.tradeStatus.set(closedStatus("TradeClosed:Cooperative", true));

            fixture.numDaysAfterRedactingTradeData.set(36);
            ScheduledRun replaced = fixture.settingChangeRuns.get(0);
            fixture.numDaysAfterRedactingTradeData.set(40);

            assertThat(replaced.cancelled()).isTrue();
            replaced.task().run();
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));

            assertThat(fixture.rpc.tradeStatusCalls.get()).isZero();
            assertKept(fixture, trade);

            // The run of the value which the user kept still runs
            assertThat(runSettingChangeRuns(fixture)).isEqualTo(1);
            assertThat(fixture.rpc.tradeStatusCalls.get()).isEqualTo(1);
            assertThat(trade.getPeer().getAccountPayload()).isEmpty();
        }
    }

    // The run settles the value of its own change. A keystroke at the moment the run fires, which an observer of the
    // setting before the trade service's sees first, has not stayed unchanged and is not settled
    @Test
    void aRunOfTheSettingSettlesTheValueOfItsChange() throws Exception {
        MuSigTrade trade = finishedTrade(true, MuSigTradeState.BUYER_CLOSED_TRADE, 100);
        try (MediationFixture fixture = new MediationFixture(trade, false)) {
            AtomicBoolean armed = new AtomicBoolean();
            fixture.numDaysAfterRedactingTradeData.addObserver(numDays -> {
                if (numDays == 36 && armed.getAndSet(false)) {
                    fixture.settingChangeRuns.stream().filter(run -> !run.cancelled().get())
                            .forEach(run -> run.task().run());
                }
            });
            fixture.numDaysAfterRedactingTradeData.set(365);
            fixture.initialize();
            awaitNoWritePending(fixture.service);
            fixture.rpc.tradeStatusCalls.set(0);
            clearInvocations(fixture.persistence);
            fixture.rpc.tradeStatus.set(closedStatus("TradeClosed:Cooperative", true));
            fixture.numDaysAfterRedactingTradeData.set(360);

            armed.set(true);
            fixture.numDaysAfterRedactingTradeData.set(36);
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));

            assertThat(armed.get()).isFalse();
            assertThat(fixture.rpc.tradeStatusCalls.get()).isZero();
            assertKept(fixture, trade);
        }
    }

    // A call of the setting observer which is in flight while the service shuts down, here at the removal of the
    // message listener, schedules no run: the shutdown stops the runs of the setting when it cancels the scheduled one
    @Test
    void aChangeOfTheSettingDuringTheShutdownSchedulesNoRun() throws Exception {
        MuSigTrade trade = finishedTrade(true, MuSigTradeState.BUYER_CLOSED_TRADE, 100);
        List<ScheduledRun> runs;
        try (MediationFixture fixture = startedWithoutRead(trade)) {
            @SuppressWarnings("unchecked")
            ArgumentCaptor<Consumer<Integer>> observer = ArgumentCaptor.forClass(Consumer.class);
            verify(fixture.numDaysAfterRedactingTradeData).addObserver(observer.capture());
            doAnswer(invocation -> {
                observer.getValue().accept(40);
                return null;
            }).when(fixture.networkService).removeConfidentialMessageListener(fixture.service);
            runs = fixture.settingChangeRuns;
            assertThat(runs).isEmpty();
        }
        assertThat(runs).isEmpty();
    }

    // A raise also reaches a pass which already runs: each trade is decided again under its monitor with the value of
    // that moment, so the trades after the raise keep their data although the pass started with the lower value
    @Test
    void aRaiseOfTheSettingDuringAPassKeepsTheDataOfTheTradesNotDecidedYet() throws Exception {
        MuSigTrade first = finishedTrade(true, MuSigTradeState.BUYER_CLOSED_TRADE, 40);
        MuSigTrade second = finishedTrade(false, MuSigTradeState.SELLER_CLOSED_TRADE, 50);
        try (MediationFixture fixture = new MediationFixture(first, false)) {
            fixture.service.getPersistableStore().addTrade(second);
            fixture.numDaysAfterRedactingTradeData.set(30);
            fixture.initialize();
            awaitNoWritePending(fixture.service);
            fixture.rpc.tradeStatusCalls.set(0);
            clearInvocations(fixture.persistence);
            fixture.rpc.tradeStatus.set(closedStatus("TradeClosed:Cooperative", true));
            CountDownLatch release = new CountDownLatch(1);
            fixture.rpc.beforeTradeStatusAnswer.set(() -> {
                if (fixture.rpc.tradeStatusCalls.get() > 1) {
                    return;
                }
                try {
                    release.await(10, SECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            });

            CompletableFuture<Void> pass = fixture.service.redactAccountDataOfFinishedTrades();
            awaitCondition(() -> fixture.rpc.tradeStatusCalls.get() == 1);
            fixture.numDaysAfterRedactingTradeData.set(365);
            release.countDown();
            pass.get(5, SECONDS);
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));

            assertThat(fixture.rpc.tradeStatusCalls.get()).isEqualTo(2);
            assertKept(fixture, first);
            assertKept(fixture, second);
        }
    }

    // The periodic run removes the data of a trade which became due while the node runs, without a change of the
    // setting; the run of the setting observer at the start found it too young
    @Test
    void thePeriodicRunRemovesTheDataOfATradeWhichBecameDueWithoutAChangeOfTheSetting() throws Exception {
        MuSigTrade trade = finishedTrade(true, MuSigTradeState.BUYER_CLOSED_TRADE, 89);
        try (MediationFixture fixture = new MediationFixture(trade, false)) {
            fixture.service.setAccountDataRedactionInterval(Duration.ofMillis(20));
            fixture.initialize();
            fixture.rpc.tradeStatus.set(closedStatus("TradeClosed:Cooperative", true));
            assertThat(trade.getPeer().getAccountPayload()).isPresent();

            fixture.clock.addAndGet(2 * DAY);

            awaitCondition(() -> trade.getPeer().getAccountPayload().isEmpty());
            assertThat(trade.getMyself().getAccountPayload()).isEmpty();
            assertThat(fixture.numDaysAfterRedactingTradeData.get()).isEqualTo(90);
        }
    }

    // The flag decides in the run which the user's change of the setting starts and in the hourly run
    @Test
    void bothEntryPointsOfThePassKeepTheDataUntilTheWarningObligationsEnded() throws Exception {
        MuSigTrade trade = finishedTrade(true, MuSigTradeState.BUYER_CLOSED_TRADE, 91);
        try (MediationFixture fixture = startedWithoutRead(trade)) {
            fixture.rpc.tradeStatus.set(closedStatus("TradeClosed:Cooperative", false));

            changeSettingAndWait(fixture, 60);

            assertThat(fixture.rpc.tradeStatusCalls.get()).isEqualTo(1);
            assertKept(fixture, trade);

            redactAccountData(fixture);

            assertThat(fixture.rpc.tradeStatusCalls.get()).isEqualTo(2);
            assertKept(fixture, trade);

            fixture.rpc.tradeStatus.set(closedStatus("TradeClosed:Cooperative", true));
            changeSettingAndWait(fixture, 61);

            assertThat(fixture.rpc.tradeStatusCalls.get()).isEqualTo(3);
            assertThat(trade.getPeer().getAccountPayload()).isEmpty();
            verify(fixture.persistence, times(1)).persistAsync(any());
        }
    }

    // While both payouts are unspent the peer can still post its Warning Tx, so a cooperative trade keeps its data at
    // any age and is read again in every run
    @Test
    void anUnsweptCooperativeTradeKeepsItsDataInEveryRun() throws Exception {
        MuSigTrade trade = finishedTrade(false, MuSigTradeState.SELLER_CLOSED_TRADE, 400);
        try (MediationFixture fixture = startedWithoutRead(trade)) {
            fixture.rpc.tradeStatus.set(closedStatus("TradeClosed:Cooperative", false));

            for (int run = 1; run <= 3; run++) {
                redactAccountData(fixture);

                assertThat(fixture.rpc.tradeStatusCalls.get()).isEqualTo(run);
                assertKept(fixture, trade);
            }
        }
    }

    // A trade reloaded with a closure of the Warning path from an earlier run is dispute evidence without a read
    @ParameterizedTest
    @EnumSource(value = MuSigTradeState.class, names = {"PEERS_CLAIM_CLOSED_TRADE", "PEERS_REDIRECT_CLOSED_TRADE"})
    void aStoredClosureOfTheWarningPathKeepsTheDataWithoutARead(MuSigTradeState closure) throws Exception {
        MuSigTrade trade = finishedTrade(true, MuSigTradeState.BUYER_CLOSED_TRADE, 91);
        trade.setWarningPathClosure(closure);
        try (MediationFixture fixture = startedWithoutRead(trade)) {
            fixture.rpc.tradeStatus.set(closedStatus("TradeClosed:Cooperative", true));

            redactAccountData(fixture);

            assertThat(fixture.rpc.tradeStatusCalls.get()).isZero();
            assertThat(trade.getClosureState()).isEqualTo(closure);
            assertKept(fixture, trade);
        }
    }

    // A dispute case which is requested or open can still ask for the payment details
    @ParameterizedTest
    @CsvSource({"MEDIATION_OPEN, false", "ARBITRATION_REQUESTED, false", "MEDIATION_CLOSED, true"})
    void anOpenOrRequestedDisputeKeepsTheData(MuSigDisputeState disputeState, boolean redacted) throws Exception {
        MuSigTrade trade = finishedTrade(true, MuSigTradeState.BUYER_FORCE_CLOSED_TRADE, 91);
        trade.getTradeDispute().setDisputeState(disputeState);
        try (MediationFixture fixture = startedWithoutRead(trade)) {
            fixture.rpc.tradeStatus.set(closedStatus("TradeClosed:Forced", true));

            redactAccountData(fixture);

            assertThat(trade.getPeer().getAccountPayload().isEmpty()).isEqualTo(redacted);
            assertThat(fixture.rpc.tradeStatusCalls.get()).isEqualTo(redacted ? 1 : 0);
        }
    }

    // A rejected result of a closed mediation can still be taken to arbitration, whose arbitrator asks for the payment
    // details: the trade keeps its data and is not read
    @Test
    void aRejectedResultOfAClosedMediationKeepsTheData() throws Exception {
        MuSigTrade trade = finishedTrade(true, MuSigTradeState.BUYER_FORCE_CLOSED_TRADE, 91);
        trade.getTradeDispute().setDisputeState(MuSigDisputeState.MEDIATION_CLOSED);
        trade.getPeer().setMediationResultRejected();
        try (MediationFixture fixture = startedWithoutRead(trade)) {
            fixture.rpc.tradeStatus.set(closedStatus("TradeClosed:Forced", true));

            redactAccountData(fixture);

            assertThat(fixture.rpc.tradeStatusCalls.get()).isZero();
            assertKept(fixture, trade);
        }
    }

    // A trade which failed before the commit point has no funds on chain and no closure to read: its take offer date
    // counts, with the setting held between 45 and 90 days
    @Test
    void aFailedTradeWithoutDepositLosesItsDataAfterTheClampedDaysWithoutARead() throws Exception {
        MuSigTrade trade = finishedTrade(true, MuSigTradeState.FAILED, Optional.empty(),
                System.currentTimeMillis() - 44 * DAY);
        try (MediationFixture fixture = startedWithoutRead(trade)) {
            changeSettingAndWait(fixture, 30);

            assertKept(fixture, trade);

            fixture.clock.addAndGet(2 * DAY);
            redactAccountData(fixture);

            assertThat(trade.getMyself().getAccountPayload()).isEmpty();
            assertThat(trade.getPeer().getAccountPayload()).isEmpty();
            assertThat(trade.getEventQueue()).isEmpty();
            assertThat(fixture.rpc.tradeStatusCalls.get()).isZero();
        }
    }

    // The read runs outside of the monitor of the protocol. A change of the dispute state under the monitor or the
    // user's close (which runs outside of the lane) while it runs wins over its positive answer: the decision under the
    // monitor sees the trade as it is then
    @Test
    void aDisputeOrACloseDuringTheReadKeepsTheData() throws Exception {
        MuSigTrade requested = finishedTrade(true, MuSigTradeState.BUYER_CLOSED_TRADE, 91);
        try (MediationFixture fixture = startedWithoutRead(requested)) {
            fixture.rpc.tradeStatus.set(closedStatus("TradeClosed:Cooperative", true));
            fixture.rpc.beforeTradeStatusAnswer.set(() -> {
                synchronized (fixture.service.getTradeProtocolById().get(requested.getId())) {
                    requested.getTradeDispute().setDisputeState(MuSigDisputeState.MEDIATION_REQUESTED);
                }
            });

            redactAccountData(fixture);

            assertThat(fixture.rpc.tradeStatusCalls.get()).isEqualTo(1);
            assertKept(fixture, requested);
        }

        MuSigTrade closed = finishedTrade(false, MuSigTradeState.SELLER_CLOSED_TRADE, 91);
        try (MediationFixture fixture = startedWithoutRead(closed)) {
            fixture.rpc.tradeStatus.set(closedStatus("TradeClosed:Cooperative", true));
            fixture.rpc.beforeTradeStatusAnswer.set(() -> fixture.service.closeTrade(closed,
                    createUserProfile(closed.getMyself().getNetworkId(), "me"),
                    createUserProfile(closed.getPeer().getNetworkId(), "peer")));

            redactAccountData(fixture);

            assertThat(fixture.rpc.tradeStatusCalls.get()).isEqualTo(1);
            assertThat(fixture.service.getClosedTrades()).singleElement()
                    .satisfies(closedTrade -> assertThat(closedTrade.getTradeId()).isEqualTo(closed.getId()));
            // The close wrote the store; the pass leaves the retired trade, which a screen may still show, as it is
            assertThat(closed.getMyself().getAccountPayload()).isPresent();
            assertThat(closed.getPeer().getAccountPayload()).isPresent();
        }
    }

    // A payment details request of the mediator which arrives before the mediator's state change is held until that
    // change. It shows that a case needs the data, so the trade keeps it while the request is held
    @Test
    void aPaymentDetailsRequestWhichThisNodeHoldsKeepsTheData() throws Exception {
        MuSigTrade trade = finishedTrade(true, MuSigTradeState.BUYER_CLOSED_TRADE, 91);
        trade.getTradeDispute().setDisputeState(MuSigDisputeState.NO_DISPUTE);
        try (MediationFixture fixture = startedWithChannelWithoutRead(trade)) {
            fixture.service.onMessage(new MuSigDisputeCasePaymentDetailsRequest(trade.getId(),
                    trade.getContract().getMediator().orElseThrow().getNetworkId()));
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));
            assertThat(fixture.service.getMuSigTradeDisputeService().getPendingDisputeMessages(trade.getId()))
                    .singleElement().isInstanceOf(MuSigDisputeCasePaymentDetailsRequest.class);
            fixture.rpc.tradeStatus.set(closedStatus("TradeClosed:Cooperative", true));

            redactAccountData(fixture);

            assertKept(fixture, trade);
            assertThat(fixture.service.getMuSigTradeDisputeService().getPendingDisputeMessages(trade.getId()))
                    .hasSize(1);
        }
    }

    // The user's mediation request during the read waits in the lane of the trade behind the redaction task. The
    // trade keeps its data, and the request then runs and finds it
    @Test
    void aMediationRequestWhichWaitsInTheLaneDuringTheReadKeepsTheData() throws Exception {
        MuSigTrade trade = finishedTrade(true, MuSigTradeState.BUYER_CLOSED_TRADE, 91);
        trade.getTradeDispute().setDisputeState(MuSigDisputeState.NO_DISPUTE);
        try (MediationFixture fixture = startedWithChannelWithoutRead(trade)) {
            fixture.rpc.tradeStatus.set(closedStatus("TradeClosed:Cooperative", true));
            AtomicInteger waitingAtTheRead = new AtomicInteger(-1);
            fixture.rpc.beforeTradeStatusAnswer.set(() -> {
                fixture.service.requestMediation(trade);
                waitingAtTheRead.set(fixture.service.countWaitingTradeTasks(trade.getId()));
            });

            redactAccountData(fixture);

            assertThat(fixture.rpc.tradeStatusCalls.get()).isEqualTo(1);
            assertThat(waitingAtTheRead.get()).isEqualTo(1);
            assertThat(trade.getTradeDispute().getDisputeState()).isEqualTo(MuSigDisputeState.MEDIATION_REQUESTED);
            assertThat(trade.getMyself().getAccountPayload()).isPresent();
            assertThat(trade.getPeer().getAccountPayload()).isPresent();
            assertThat(trade.getEventQueue()).hasSize(1);
        }
    }

    // The log names the count and the trade, never the account data or the queued message, in any logger
    @Test
    void theLogOfTheRedactionHoldsNoAccountData() throws Exception {
        MuSigTrade trade = finishedTrade(true, MuSigTradeState.BUYER_CLOSED_TRADE, 91);
        Logger logger = (Logger) LoggerFactory.getLogger(Logger.ROOT_LOGGER_NAME);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        try (MediationFixture fixture = startedWithoutRead(trade)) {
            fixture.rpc.tradeStatus.set(closedStatus("TradeClosed:Cooperative", true));
            logger.addAppender(appender);

            redactAccountData(fixture);

            assertThat(trade.getPeer().getAccountPayload()).isEmpty();
            assertThat(loggedEvents(appender)).map(ILoggingEvent::getFormattedMessage)
                    .contains("We removed the account data of 1 finished trades after 90 days: ["
                            + trade.getShortId() + "]")
                    .noneMatch(message -> Stream.of("my-account", "peer-account", "DE902", "DE903",
                            "queued-message").anyMatch(message::contains));
        } finally {
            logger.detachAppender(appender);
        }
    }

    // A pass which fails outside of the gate of its trades is logged with the class of the exception only, and the
    // next run goes on
    @Test
    void aFailedPassIsLoggedWithoutAccountDataAndTheNextRunGoesOn() throws Exception {
        MuSigTrade trade = finishedTrade(true, MuSigTradeState.BUYER_CLOSED_TRADE, 91);
        Logger logger = (Logger) LoggerFactory.getLogger(Logger.ROOT_LOGGER_NAME);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        try (MediationFixture fixture = startedWithoutRead(trade)) {
            fixture.rpc.tradeStatus.set(closedStatus("TradeClosed:Cooperative", true));
            logger.addAppender(appender);
            fixture.service.setClock(() -> {
                throw new IllegalStateException("clock of " + trade.getPeer().getAccountPayload().orElseThrow());
            });

            CompletableFuture<Void> failed = fixture.service.redactAccountDataOfFinishedTrades();

            assertThatThrownBy(() -> failed.get(5, SECONDS)).isInstanceOf(ExecutionException.class);
            assertThat(loggedEvents(appender)).map(ILoggingEvent::getFormattedMessage)
                    .contains("The removal of the account data of finished trades failed with "
                            + "IllegalStateException. The next run tries again.")
                    .noneMatch(message -> Stream.of("my-account", "peer-account", "DE902", "DE903",
                            "queued-message").anyMatch(message::contains));
            assertKept(fixture, trade);

            fixture.service.setClock(fixture.clock::get);
            redactAccountData(fixture);

            assertThat(trade.getPeer().getAccountPayload()).isEmpty();
        } finally {
            logger.detachAppender(appender);
        }
    }

    // An optional cleanup uses no resubmission: a trade whose task cannot be submitted waits for the next run, and the
    // other trades go on
    @Test
    void aTradeWhoseTaskCannotBeSubmittedIsSkippedWithoutResubmission() throws Exception {
        MuSigTrade beforeStart = finishedTrade(true, MuSigTradeState.FAILED, Optional.empty(),
                System.currentTimeMillis() - 100 * DAY);
        try (MediationFixture fixture = new MediationFixture(beforeStart, false)) {
            // The lanes do not exist before the start
            fixture.service.redactAccountDataOfFinishedTrades().get(5, SECONDS);

            assertThat(beforeStart.getPeer().getAccountPayload()).isPresent();
            assertThat(fixture.service.getWaitingResubmissions()).isZero();

            fixture.initialize();

            assertThat(beforeStart.getPeer().getAccountPayload()).isEmpty();
        }

        MuSigTrade busy = finishedTrade(true, MuSigTradeState.BUYER_CLOSED_TRADE, 91);
        MuSigTrade rejected = finishedTrade(true, MuSigTradeState.FAILED, Optional.empty(),
                System.currentTimeMillis() - 89 * DAY);
        try (MediationFixture fixture = new MediationFixture(busy, false)) {
            fixture.service.getPersistableStore().addTrade(rejected);
            fixture.initialize();
            fixture.rpc.tradeStatusCalls.set(0);
            CountDownLatch readGate = new CountDownLatch(1);
            // The first read waits and proves nothing, the read of the second pass is a positive report
            fixture.rpc.beforeTradeStatusAnswer.set(() -> {
                if (fixture.rpc.tradeStatusCalls.get() > 1) {
                    fixture.rpc.tradeStatus.set(closedStatus("TradeClosed:Cooperative", true));
                    return;
                }
                try {
                    readGate.await(10, SECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            });
            fixture.rpc.tradeStatus.set(closedStatus("TradeClosed:Cooperative", false));
            CompletableFuture<Void> first = fixture.service.redactAccountDataOfFinishedTrades();
            awaitCondition(() -> fixture.rpc.tradeStatusCalls.get() == 1);
            // The second pass waits behind the first and starts in the task of the busy trade: the lane of that trade
            // takes a further task, a new lane needs the executor, which now rejects
            fixture.service.getExecutor().shutdown();
            fixture.clock.addAndGet(2 * DAY);

            CompletableFuture<Void> second = fixture.service.redactAccountDataOfFinishedTrades();
            readGate.countDown();
            first.get(5, SECONDS);
            second.get(5, SECONDS);

            assertThat(fixture.rpc.tradeStatusCalls.get()).isEqualTo(2);
            assertThat(busy.getPeer().getAccountPayload()).isEmpty();
            assertThat(rejected.getPeer().getAccountPayload()).isPresent();
            assertThat(fixture.service.getWaitingResubmissions()).isZero();
        }
    }

    // The workers and the queue of the trade tasks also serve peer messages, chain facts and user actions. A pass runs
    // its trades one after the other, so that many due trades and a slow daemon hold one worker, not all of them
    @Test
    void aPassRunsTheTasksOfItsTradesOneAfterTheOther() throws Exception {
        MuSigTrade first = finishedTrade(true, MuSigTradeState.BUYER_CLOSED_TRADE, 91);
        MuSigTrade second = finishedTrade(false, MuSigTradeState.SELLER_CLOSED_TRADE, 92);
        MuSigTrade third = finishedTrade(true, MuSigTradeState.BUYER_FORCE_CLOSED_TRADE, 93);
        try (MediationFixture fixture = new MediationFixture(first, false)) {
            fixture.service.getPersistableStore().addTrade(second);
            fixture.service.getPersistableStore().addTrade(third);
            fixture.initialize();
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));
            awaitNoWritePending(fixture.service);
            fixture.rpc.tradeStatusCalls.set(0);
            fixture.rpc.tradeStatus.set(closedStatus("TradeClosed:Cooperative", true));
            AtomicInteger readsInFlight = new AtomicInteger();
            AtomicInteger maxReadsInFlight = new AtomicInteger();
            CountDownLatch release = new CountDownLatch(1);
            fixture.rpc.beforeTradeStatusAnswer.set(() -> {
                maxReadsInFlight.accumulateAndGet(readsInFlight.incrementAndGet(), Math::max);
                try {
                    release.await(10, SECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                } finally {
                    readsInFlight.decrementAndGet();
                }
            });
            ThreadPoolExecutor executor = (ThreadPoolExecutor) fixture.service.getExecutor();

            CompletableFuture<Void> pass = fixture.service.redactAccountDataOfFinishedTrades();
            awaitCondition(() -> readsInFlight.get() >= 1);
            // Every task of the pass which is submitted runs or waits in the executor
            awaitCondition(() -> executor.getQueue().isEmpty() && executor.getActiveCount() == readsInFlight.get());

            assertThat(readsInFlight.get()).isEqualTo(1);

            release.countDown();
            pass.get(5, SECONDS);
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));

            assertThat(fixture.rpc.tradeStatusCalls.get()).isEqualTo(3);
            assertThat(maxReadsInFlight.get()).isEqualTo(1);
            for (MuSigTrade trade : List.of(first, second, third)) {
                assertThat(trade.getPeer().getAccountPayload()).isEmpty();
            }
        }
    }

    // The run at the start runs on the start of the trade service. A trade whose gate cannot be read keeps its data and
    // is logged by its short ID, and neither the start nor the other trades of the pass depend on it
    @Test
    void aTradeWhoseGateFailsKeepsItsDataAndThePassGoesOn() throws Exception {
        MuSigTrade failing = spy(finishedTrade(true, MuSigTradeState.FAILED, Optional.empty(),
                System.currentTimeMillis() - 100 * DAY));
        doThrow(new IllegalStateException("unreadable")).when(failing).isOnTheWarningPath();
        MuSigTrade due = finishedTrade(false, MuSigTradeState.FAILED, Optional.empty(),
                System.currentTimeMillis() - 100 * DAY);
        Logger logger = (Logger) LoggerFactory.getLogger(Logger.ROOT_LOGGER_NAME);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        try (MediationFixture fixture = new MediationFixture(due, false)) {
            fixture.service.getPersistableStore().addTrade(failing);

            fixture.initialize();
            awaitNoWritePending(fixture.service);

            assertThat(due.getPeer().getAccountPayload()).isEmpty();
            assertThat(failing.getMyself().getAccountPayload()).isPresent();
            assertThat(failing.getPeer().getAccountPayload()).isPresent();
            assertThat(loggedEvents(appender)).map(ILoggingEvent::getFormattedMessage)
                    .contains("The removal of the account data of finished trades skips trade "
                            + failing.getShortId() + ", as its gate failed with IllegalStateException");
        } finally {
            logger.detachAppender(appender);
        }
    }

    // One pass runs at a time: a run which starts while a pass runs waits behind it, and a further run joins the
    // waiting one, so that the runs of the start, of the hour and of a change never pile up on the trade tasks
    @Test
    void aRunDuringAPassWaitsBehindItAndAFurtherRunJoinsIt() throws Exception {
        MuSigTrade trade = finishedTrade(true, MuSigTradeState.BUYER_CLOSED_TRADE, 91);
        try (MediationFixture fixture = startedWithoutRead(trade)) {
            fixture.rpc.tradeStatus.set(closedStatus("TradeClosed:Cooperative", false));
            CountDownLatch release = new CountDownLatch(1);
            fixture.rpc.beforeTradeStatusAnswer.set(() -> {
                try {
                    release.await(10, SECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            });

            CompletableFuture<Void> running = fixture.service.redactAccountDataOfFinishedTrades();
            awaitCondition(() -> fixture.rpc.tradeStatusCalls.get() == 1);
            CompletableFuture<Void> waiting = fixture.service.redactAccountDataOfFinishedTrades();
            CompletableFuture<Void> joining = fixture.service.redactAccountDataOfFinishedTrades();

            assertThat(joining).isSameAs(waiting);
            assertThat(fixture.service.countWaitingTradeTasks(trade.getId())).isZero();

            release.countDown();
            running.get(5, SECONDS);
            waiting.get(5, SECONDS);
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));

            assertThat(fixture.rpc.tradeStatusCalls.get()).isEqualTo(2);
            assertKept(fixture, trade);
        }
    }

    // The trade service counts the open and the closed trades of its store for the peer it is asked about
    @Test
    void theNumberOfCompletedTradesWithAPeerCountsItsOpenAndItsClosedTrades() throws Exception {
        MuSigTrade open = finishedTrade(true, MuSigTradeState.BUYER_CLOSED_TRADE, 10);
        MuSigTrade closed = finishedTrade(false, MuSigTradeState.SELLER_FORCE_CLOSED_TRADE, 20);
        try (MediationFixture fixture = startedWithoutRead(open)) {
            NetworkId peer = open.getPeer().getNetworkId();
            fixture.service.getPersistableStore().addClosedTrade(MuSigClosedTrade.of(closed,
                    createUserProfile(closed.getMyself().getNetworkId(), "me"), createUserProfile(peer, "peer")));

            assertThat(fixture.service.getNumCompletedTradesWithPeer(peer.getId())).isEqualTo(2);
            assertThat(fixture.service.getNumCompletedTradesWithPeer(open.getMyself().getNetworkId().getId()))
                    .isZero();
        }
    }

    private static MuSigTrade finishedTrade(boolean isBuyer, MuSigTradeState state, int completedDaysAgo)
            throws Exception {
        return finishedTrade(isBuyer, state, Optional.of(System.currentTimeMillis() - completedDaysAgo * DAY),
                System.currentTimeMillis() - (completedDaysAgo + 1) * DAY);
    }

    // A finished trade with the account data of both traders and a queued message of the peer, which a final state
    // never applies
    private static MuSigTrade finishedTrade(boolean isBuyer,
                                            MuSigTradeState state,
                                            Optional<Long> completedDate,
                                            long takeOfferDate) throws Exception {
        MuSigTrade created = createMediatedTrade(isBuyer, state, Optional.empty(), takeOfferDate);
        CooperativeClosureMessage_G queued = new CooperativeClosureMessage_G("queued-message",
                created.getId(),
                MuSigProtocol.VERSION,
                created.getPeer().getNetworkId(),
                created.getMyself().getNetworkId(),
                new ByteArray(MuSigTestKeys.scalar(5)));
        MuSigTrade trade = MuSigTrade.fromProto(created.toProto(false).toBuilder()
                .addQueuedTradeMessages(queued.toValueProto(false))
                .build());
        trade.setProtocolVersion(MuSigProtocol.VERSION);
        completedDate.ifPresent(trade::setTradeCompletedDate);
        trade.getMyself().setAccountPayload(new NationalBankAccountPayload("my-account", "DE", "EUR",
                Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty(), "DE903",
                Optional.empty(), Optional.empty()));
        return trade;
    }

    // Started while musigd answers no status read, so that the run at the start changes nothing; the test counts its
    // own reads and writes
    private static MediationFixture startedWithoutRead(MuSigTrade trade) throws Exception {
        MediationFixture fixture = new MediationFixture(trade, false);
        fixture.initialize();
        awaitNoWritePending(fixture.service);
        fixture.rpc.tradeStatusCalls.set(0);
        clearInvocations(fixture.persistence);
        return fixture;
    }

    // As startedWithoutRead, with the channel of the trade, which the dispute messages and requests need
    private static MediationFixture startedWithChannelWithoutRead(MuSigTrade trade) throws Exception {
        MediationFixture fixture = new MediationFixture(trade, false);
        fixture.addChannel();
        fixture.initialize();
        awaitNoWritePending(fixture.service);
        fixture.rpc.tradeStatusCalls.set(0);
        clearInvocations(fixture.persistence);
        return fixture;
    }

    // Runs the pass as the hourly scheduler does and waits for its tasks and its write
    private static void redactAccountData(MediationFixture fixture) throws Exception {
        fixture.service.redactAccountDataOfFinishedTrades().get(5, SECONDS);
        fixture.service.awaitTradeTasks(Duration.ofSeconds(5));
        awaitNoWritePending(fixture.service);
    }

    // Changes the setting as the user does and runs what the change scheduled, once its delay passed
    private static void changeSettingAndWait(MediationFixture fixture, int numDays) throws Exception {
        fixture.numDaysAfterRedactingTradeData.set(numDays);
        runSettingChangeRuns(fixture);
    }

    // Runs the scheduled runs of the setting changes which were not cancelled, as their scheduler would after the delay
    private static int runSettingChangeRuns(MediationFixture fixture) throws Exception {
        int numRuns = 0;
        for (ScheduledRun run : fixture.settingChangeRuns) {
            fixture.settingChangeRuns.remove(run);
            assertThat(run.delay()).isEqualTo(MuSigTradeService.SETTING_CHANGE_REDACTION_DELAY);
            if (!run.cancelled().get()) {
                run.task().run();
                numRuns++;
            }
        }
        fixture.service.awaitTradeTasks(Duration.ofSeconds(5));
        awaitNoWritePending(fixture.service);
        return numRuns;
    }

    private record ScheduledRun(Duration delay, Runnable task, AtomicBoolean cancelled) {
    }

    private static void assertKept(MediationFixture fixture, MuSigTrade trade) throws Exception {
        awaitNoWritePending(fixture.service);
        assertThat(trade.getMyself().getAccountPayload()).isPresent();
        assertThat(trade.getPeer().getAccountPayload()).isPresent();
        assertThat(trade.getEventQueue()).hasSize(1);
        verify(fixture.persistence, never()).persistAsync(any());
    }

    private static void setDaemonTradeStatus(MediationFixture fixture, MuSigTrade trade, MuSigDaemonTradeStatus status) {
        synchronized (fixture.service.getTradeProtocolById().get(trade.getId())) {
            trade.setDaemonTradeStatus(status);
        }
    }

    private static MuSigDaemonTradeStatus positiveStatus(String state) {
        return MuSigDaemonTradeStatus.fromProto(closedStatus(state, true));
    }

    private static TradeStatus closedStatus(String state, boolean warningObligationsEnded) {
        return TradeStatus.newBuilder().setStatus("live").setState(state)
                .setWarningObligationsEnded(warningObligationsEnded).build();
    }

    private record CloseTradeGate(ByteString keyShare, CountDownLatch answer) {
    }

    // trade-restrictions.md rules 1 and 2: a message of the trade peer of a committed trade which arrives under a
    // restriction is held in the persisted event queue, one per type, and runs once when the restriction ends. Its step
    // shows the run: SignSwapTx for E, CloseTrade for F and G, the maker's next state for its deposit message
    @ParameterizedTest(name = "{0}, {1}")
    @MethodSource("heldMessagesUnderARestriction")
    void aMessageOfTheTradePeerUnderARestrictionIsHeldAndRunsOnceAtTheLift(String restrictionName,
                                                                         String messageName) throws Exception {
        MuSigTrade trade = receiverOf(messageName);
        if (messageName.equals("E")) {
            withPeersPartialSignatures(trade);
        }
        MuSigTradeState state = trade.getTradeState();
        try (MediationFixture fixture = new MediationFixture(trade, true)) {
            if (messageName.equals("deposit message")) {
                fixture.rpc.tradeStatus.set(liveDepositStatusWithDeadline());
            }
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));
            AuthorizedAlertData restriction = restriction(restrictionName);
            fixture.service.getAlertService().getAuthorizedAlertDataSet().add(restriction);

            fixture.service.onMessage(heldMessage(messageName, trade));
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));

            assertThat(stepRan(fixture, messageName)).as("no step under the restriction").isFalse();
            assertThat(trade.getTradeState()).isEqualTo(state);
            verify(fixture.networkService, never()).confidentialSend(isA(TradeMessage.class), any(), any());
            assertThat(trade.getEventQueue()).singleElement().satisfies(held ->
                    assertThat(held.getClass().getSimpleName()).isEqualTo(heldMessage(messageName, trade)
                            .getClass().getSimpleName()));

            List<MuSigTradeState> statesAfterTheLift = new CopyOnWriteArrayList<>();
            Pin statePin = trade.tradeStateObservable().addObserver(statesAfterTheLift::add);
            fixture.service.getAlertService().getAuthorizedAlertDataSet().remove(restriction);

            awaitCondition(() -> stepRan(fixture, messageName));
            if (messageName.equals("E")) {
                // Answered, so that the trade tasks end and a second run would not wait behind the first one
                answerSwapSigning(fixture);
                awaitCondition(() -> trade.getTradeState()
                        == MuSigTradeState.SELLER_RECEIVED_INITIATED_PAYMENT_MESSAGE);
            }
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));
            assertThat(fixture.rpc.swapSigningCalls.get() + fixture.rpc.closeTradeCalls.get())
                    .isEqualTo(messageName.equals("deposit message") ? 0 : 1);
            if (messageName.equals("G") || messageName.equals("deposit message")) {
                // The step leaves the queue when its daemon call returned, after the call which stepRan sees
                awaitCondition(() -> trade.getEventQueue().isEmpty());
            }
            if (messageName.equals("deposit message")) {
                // The maker's step of the deposit message calls no daemon, so its next state shows that it ran once
                fixture.service.awaitTradeTasks(Duration.ofSeconds(5));
                assertThat(statesAfterTheLift)
                        .filteredOn(MuSigTradeState.MAKER_RECEIVED_ACCOUNT_PAYLOAD_AND_DEPOSIT_TX::equals)
                        .hasSize(1);
                assertThat(trade.getPeer().getAccountPayload()).isPresent();
            }
            statePin.unbind();
        }
    }

    private static Stream<Arguments> heldMessagesUnderARestriction() {
        return Stream.of("halt", "minimum version").flatMap(restriction -> Stream.of("E", "F", "G", "deposit message")
                .map(message -> Arguments.of(restriction, message)));
    }

    // trade-restrictions.md rule 1a and its limitation "open obligation": the peer's key share which reaches a trade on
    // the Warning path (message F at the buyer, G at the seller) is held under a restriction as on the payment path. It
    // arrives in the Warning state, waits in the stored queue at a restart, or waited in the queue when a chain fact
    // moved the trade to the Warning state. musigd gets the share once, at the lift, by the CloseTrade which it refuses
    // after it stored the share
    @ParameterizedTest(name = "{0}, {1}, {2}")
    @MethodSource("keySharesOnTheWarningPathUnderARestriction")
    void aKeyShareOnTheWarningPathIsHeldUnderARestrictionAndHandedOverOnceAtTheLift(String restrictionName,
                                                                                  String messageName,
                                                                                  String arrival) throws Exception {
        boolean isBuyer = messageName.equals("F");
        MuSigTradeState stateBeforeTheChainFact = isBuyer
                ? MuSigTradeState.DEPOSIT_TX_CONFIRMED
                : MuSigTradeState.SELLER_RECEIVED_INITIATED_PAYMENT_MESSAGE;
        MuSigTrade created = createMediatedTrade(isBuyer, arrival.equals("chain fact")
                ? stateBeforeTheChainFact
                : MuSigTradeState.PEERS_WARNING_TX_SEEN);
        TradeMessage message = heldMessage(messageName, created);
        MuSigTrade trade = arrival.equals("new message") ? created : withQueued(created, message);
        ByteString keyShare = ByteString.copyFrom(MuSigTestKeys.scalar(isBuyer ? 7 : 5));
        try (MediationFixture fixture = new MediationFixture(trade, false)) {
            fixture.rpc.tradeStatus.set(TradeStatus.newBuilder().setStatus("live")
                    .setState(isBuyer ? "SellersWarning" : "BuyersWarning").build());
            fixture.rpc.closeTradeRefusal.set(MusigdTestFailures.failure(Status.Code.FAILED_PRECONDITION,
                    Reason.REASON_ILLEGAL_STATE, Outcome.OUTCOME_NOT_APPLIED_PERMANENT));
            AuthorizedAlertData restriction = restriction(restrictionName);
            fixture.service.getAlertService().getAuthorizedAlertDataSet().add(restriction);
            fixture.initialize();
            MuSigProtocol protocol = fixture.service.findProtocol(trade.getId()).orElseThrow();

            switch (arrival) {
                case "new message" -> fixture.service.onMessage(message);
                case "chain fact" -> fixture.service.getExecutor()
                        .submit(() -> protocol.handle(new PeersWarningTxSeenEvent())).get(10, SECONDS);
                default -> {
                    // At the restart under the restriction nothing runs the stored queue: the resume reads the
                    // restriction before it runs the queued events
                }
            }
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));

            assertThat(trade.getTradeState()).isEqualTo(MuSigTradeState.PEERS_WARNING_TX_SEEN);
            assertThat(fixture.rpc.closeTradeCalls).as("no key share to musigd under the restriction").hasValue(0);
            assertThat(trade.getEventQueue()).singleElement().isInstanceOf(message.getClass());

            fixture.service.getAlertService().getAuthorizedAlertDataSet().remove(restriction);

            // The step leaves the queue when its daemon calls returned
            awaitCondition(() -> trade.getEventQueue().isEmpty());
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));
            assertThat(fixture.rpc.closeTradeKeyShares).containsExactly(keyShare);
            assertThat(trade.getTradeState()).isEqualTo(MuSigTradeState.PEERS_WARNING_TX_SEEN);
            assertThat(trade.findDaemonProblem()).isEmpty();
        }
    }

    private static Stream<Arguments> keySharesOnTheWarningPathUnderARestriction() {
        return Stream.of("halt", "minimum version").flatMap(restriction -> Stream.of("F", "G")
                .flatMap(message -> Stream.of("new message", "restart", "chain fact")
                        .map(arrival -> Arguments.of(restriction, message, arrival))));
    }

    // Copies with other message IDs while one is held: the first stays, also after a stored round trip, and once it
    // ran its type is processed, so a later copy is dropped under the restriction as without it
    @Test
    void theFirstOfTheCopiesOfAHeldMessageStaysAndRunsOnce() throws Exception {
        MuSigTrade trade = withPeersPartialSignatures(createMediatedTrade(false, MuSigTradeState.DEPOSIT_TX_CONFIRMED));
        try (MediationFixture fixture = new MediationFixture(trade, true)) {
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));
            AuthorizedAlertData halt = haltOfTrading();
            fixture.service.getAlertService().getAuthorizedAlertDataSet().add(halt);

            fixture.service.onMessage(messageE(trade, "message-e-1", 2));
            fixture.service.onMessage(messageE(trade, "message-e-2", 3));
            fixture.service.onMessage(messageE(trade, "message-e-1", 2));
            for (int i = 0; i < 200; i++) {
                fixture.service.onMessage(messageE(trade, "copy-" + i, 4));
            }
            fixture.service.awaitTradeTasks(Duration.ofSeconds(10));

            assertThat(trade.getEventQueue()).singleElement().satisfies(held ->
                    assertThat(((PaymentInitiatedMessage_E) held).getId()).isEqualTo("message-e-1"));
            assertThat(MuSigTrade.fromProto(trade.toProto(false)).getEventQueue()).hasSize(1);
            assertThat(fixture.rpc.swapSigning).isNotDone();

            fixture.service.getAlertService().getAuthorizedAlertDataSet().remove(halt);
            answerSwapSigning(fixture);
            awaitCondition(() -> trade.getTradeState() == MuSigTradeState.SELLER_RECEIVED_INITIATED_PAYMENT_MESSAGE);
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));
            assertThat(trade.getEventQueue()).isEmpty();

            fixture.service.getAlertService().getAuthorizedAlertDataSet().add(halt);
            fixture.service.onMessage(messageE(trade, "message-e-3", 5));
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));
            assertThat(trade.getEventQueue()).isEmpty();
            assertThat(fixture.rpc.swapSigningCalls).hasValue(1);
        }
    }

    // Nothing is held which the trade must not take: a message of another sender or to another identity, a trade
    // before its commit point, and a type which no state of the role takes
    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"other sender", "other receiver", "uncommitted", "no transition"})
    void aMessageWhichTheTradeMustNotTakeIsNotHeld(String caseName) throws Exception {
        MuSigTrade trade = caseName.equals("uncommitted")
                ? makerWaitingForMessageC()
                : createMediatedTrade(false, MuSigTradeState.DEPOSIT_TX_CONFIRMED);
        try (MediationFixture fixture = new MediationFixture(trade, true)) {
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));
            fixture.service.getAlertService().getAuthorizedAlertDataSet().add(haltOfTrading());
            NetworkId peer = trade.getPeer().getNetworkId();
            NetworkId me = trade.getMyself().getNetworkId();
            TradeMessage message = switch (caseName) {
                case "other sender" -> new PaymentInitiatedMessage_E("message-e", trade.getId(),
                        MuSigProtocol.VERSION, createNetworkId("third-party", 9995), me, MuSigTestKeys.scalar(2));
                case "other receiver" -> new PaymentInitiatedMessage_E("message-e", trade.getId(),
                        MuSigProtocol.VERSION, peer, createNetworkId("other-identity", 9996), MuSigTestKeys.scalar(2));
                case "uncommitted" -> setupTradeMessageC(trade, trade.getContract().getTradeProtocolVersion());
                case "no transition" -> heldMessage("F", trade);
                default -> messageE(trade, "message-e", 2);
            };
            fixture.service.onMessage(message);
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));

            assertThat(trade.getEventQueue()).isEmpty();
            assertThat(fixture.rpc.swapSigning).isNotDone();
            assertThat(fixture.rpc.partialSignaturesCalls).hasValue(0);
        }
    }

    // queued-trade-messages.md rule 4: a held message survives a restart under the restriction, the start does not
    // apply it, and the end of one of two restrictions keeps it held
    @Test
    void aHeldMessageSurvivesARestartUnderTheRestrictionAndRunsAtTheLastLift() throws Exception {
        MuSigTrade trade = createMediatedTrade(false, MuSigTradeState.DEPOSIT_TX_CONFIRMED);
        AuthorizedAlertData halt = haltOfTrading();
        try (MediationFixture fixture = new MediationFixture(trade, true)) {
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));
            fixture.service.getAlertService().getAuthorizedAlertDataSet().add(halt);
            fixture.service.onMessage(messageE(trade, "message-e", 2));
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));
            assertThat(trade.getEventQueue()).hasSize(1);
        }
        MuSigTrade restored = MuSigTrade.fromProto(trade.toProto(false));
        try (MediationFixture fixture = new MediationFixture(restored, false)) {
            AuthorizedAlertData minimumVersion = minimumVersionForTrading();
            fixture.service.getAlertService().getAuthorizedAlertDataSet().add(halt);
            fixture.service.getAlertService().getAuthorizedAlertDataSet().add(minimumVersion);
            fixture.initialize();
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));
            assertThat(restored.getEventQueue()).hasSize(1);

            // The end of the halt submits its resume, if any, before remove returns, so the wait covers it
            fixture.service.getAlertService().getAuthorizedAlertDataSet().remove(halt);
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));
            assertThat(fixture.rpc.swapSigning).as("the minimum version still holds it").isNotDone();
            assertThat(restored.getEventQueue()).hasSize(1);

            fixture.service.getAlertService().getAuthorizedAlertDataSet().remove(minimumVersion);
            awaitCondition(() -> fixture.rpc.swapSigning.isDone());
        }
    }

    // The gate reads the restriction at each apply, without the lock of the recompute. One change of the alerts which
    // ends a halt and starts a minimum version must never read as unrestricted while the recompute runs
    @Test
    void aChangeFromAHaltToAMinimumVersionNeverReadsAsUnrestricted() throws Exception {
        try (MediationFixture fixture = new MediationFixture(
                createMediatedTrade(false, MuSigTradeState.DEPOSIT_TX_CONFIRMED), true)) {
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));
            fixture.service.getAlertService().getAuthorizedAlertDataSet().add(haltOfTrading());
            assertThat(fixture.service.isTradeRestricted()).isTrue();
            List<Boolean> readsDuringTheChange = new CopyOnWriteArrayList<>();
            AuthorizedAlertData minimumVersion = spy(minimumVersionForTrading());
            // The recompute reads the minimum version of the alert after it read the halts, so each read shows what a
            // gate on another thread would see at that moment
            doAnswer(invocation -> {
                readsDuringTheChange.add(fixture.service.isTradeRestricted());
                return invocation.callRealMethod();
            }).when(minimumVersion).getMinVersion();

            fixture.service.getAlertService().getAuthorizedAlertDataSet().setAll(List.of(minimumVersion));

            assertThat(readsDuringTheChange).isNotEmpty().containsOnly(true);
            assertThat(fixture.service.isTradeRestricted()).isTrue();
        }
    }

    // The protocol decides under its monitor whether a message runs, so a message whose task waits for the trade
    // while the halt ends runs once: by its task, or by the resume of the lift
    @Test
    void aHaltWhichEndsWhileTheMessageWaitsForTheTradeRunsTheStepOnce() throws Exception {
        MuSigTrade trade = withPeersPartialSignatures(createMediatedTrade(false, MuSigTradeState.DEPOSIT_TX_CONFIRMED));
        try (MediationFixture fixture = new MediationFixture(trade, true)) {
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));
            AuthorizedAlertData halt = haltOfTrading();
            fixture.service.getAlertService().getAuthorizedAlertDataSet().add(halt);
            MuSigProtocol protocol = fixture.service.findProtocol(trade.getId()).orElseThrow();
            synchronized (protocol) {
                fixture.service.onMessage(messageE(trade, "message-e", 2));
                fixture.service.getAlertService().getAuthorizedAlertDataSet().remove(halt);
                assertThat(fixture.service.isTradeRestricted()).isFalse();
            }

            // Answered, so that the trade tasks end and a second run would not wait behind the first one
            answerSwapSigning(fixture);
            awaitCondition(() -> trade.getTradeState() == MuSigTradeState.SELLER_RECEIVED_INITIATED_PAYMENT_MESSAGE);
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));
            assertThat(fixture.rpc.swapSigningCalls).hasValue(1);
        }
    }

    // The step of a message which was accepted before the restriction and whose task runs under it waits for the lift
    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"halt", "minimum version"})
    void aMessageWhoseTaskRunsUnderARestrictionWhichBeganMeanwhileIsHeld(String restrictionName) throws Exception {
        try (MediationFixture fixture = new MediationFixture(
                createMediatedTrade(false, MuSigTradeState.DEPOSIT_TX_CONFIRMED), true)) {
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));
            MuSigProtocol protocol = fixture.service.findProtocol(fixture.trade.getId()).orElseThrow();
            AuthorizedAlertData halt = restriction(restrictionName);
            synchronized (protocol) {
                fixture.service.onMessage(messageE(fixture.trade, "message-e", 2));
                fixture.service.getAlertService().getAuthorizedAlertDataSet().add(halt);
                assertThat(fixture.service.isTradeRestricted()).isTrue();
            }
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));
            assertThat(fixture.rpc.swapSigning).isNotDone();
            assertThat(fixture.trade.getEventQueue()).hasSize(1);

            fixture.service.getAlertService().getAuthorizedAlertDataSet().remove(halt);

            awaitCondition(() -> fixture.rpc.swapSigning.isDone());
        }
    }

    // A drain without a restriction only defers a daemon step. The deferred step reads the restriction again when it
    // runs, so a halt which began meanwhile holds it
    @Test
    void aDeferredStepOfAQueuedMessageIsHeldByAHaltWhichBeganAfterTheDrain() throws Exception {
        MuSigTrade stored = createMediatedTrade(false, MuSigTradeState.DEPOSIT_TX_CONFIRMED);
        MuSigTrade trade = withQueued(stored, messageE(stored, "message-e", 2));
        try (MediationFixture fixture = new MediationFixture(trade, false)) {
            AuthorizedAlertData halt = haltOfTrading();
            fixture.service.getAlertService().getAuthorizedAlertDataSet().add(halt);
            fixture.initialize();
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));
            MuSigProtocol protocol = fixture.service.findProtocol(trade.getId()).orElseThrow();
            synchronized (protocol) {
                fixture.service.getAlertService().getAuthorizedAlertDataSet().remove(halt);
                protocol.handleQueuedEvents();
                fixture.service.getAlertService().getAuthorizedAlertDataSet().add(halt);
                assertThat(fixture.service.isTradeRestricted()).isTrue();
            }
            fixture.caller.submit(protocol::runDeferredSteps).get(5, SECONDS);
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));
            assertThat(fixture.rpc.swapSigning).isNotDone();
            assertThat(trade.getEventQueue()).hasSize(1);

            fixture.service.getAlertService().getAuthorizedAlertDataSet().remove(halt);

            awaitCondition(() -> fixture.rpc.swapSigning.isDone());
        }
    }

    // A new message whose step waits for the monitor is not queued. Its step reads the restriction when it runs, so a
    // halt which began meanwhile holds it in the queue, and the lift runs it
    @Test
    void aDeferredStepOfANewMessageIsHeldByAHaltWhichBeganMeanwhile() throws Exception {
        try (MediationFixture fixture = new MediationFixture(
                createMediatedTrade(false, MuSigTradeState.DEPOSIT_TX_CONFIRMED), true)) {
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));
            MuSigProtocol protocol = fixture.service.findProtocol(fixture.trade.getId()).orElseThrow();
            AuthorizedAlertData halt = haltOfTrading();
            synchronized (protocol) {
                protocol.handle(messageE(fixture.trade, "message-e", 2));
                assertThat(fixture.trade.getEventQueue()).isEmpty();
                fixture.service.getAlertService().getAuthorizedAlertDataSet().add(halt);
                assertThat(fixture.service.isTradeRestricted()).isTrue();
            }
            fixture.caller.submit(protocol::runDeferredSteps).get(5, SECONDS);
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));
            assertThat(fixture.rpc.swapSigning).isNotDone();
            assertThat(fixture.trade.getEventQueue()).singleElement().satisfies(held ->
                    assertThat(((PaymentInitiatedMessage_E) held).getId()).isEqualTo("message-e"));

            fixture.service.getAlertService().getAuthorizedAlertDataSet().remove(halt);

            awaitCondition(() -> fixture.rpc.swapSigning.isDone());
        }
    }

    // trade-restrictions.md rule 1b: the trade service refuses an action of the user under a restriction. A halt which
    // begins while the step of the action waits for the trade refuses the step as well: no signature and no key share
    // leave, the trade shows that nothing runs, and the end of the halt runs nothing until the user acts again
    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"receipt confirmation", "deferred receipt confirmation", "deferred payment",
            "mediation acceptance", "own Warning Tx"})
    void anActionOfTheUserWhoseStepWaitsWhenAHaltBeginsIsRefused(String caseName) throws Exception {
        boolean isBuyer = caseName.equals("mediation acceptance") || caseName.equals("own Warning Tx")
                || caseName.equals("deferred payment");
        try (MediationFixture fixture = new MediationFixture(isBuyer)) {
            if (caseName.equals("own Warning Tx")) {
                makeTheOwnWarningTxEligible(fixture.trade);
            }
            if (caseName.equals("deferred payment")) {
                fixture.trade.setDepositTxStatus(new MuSigDepositTxStatus("ab".repeat(32), 1, 100));
            }
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));
            MuSigTradeState state = fixture.trade.getTradeState();
            MuSigProtocol protocol = fixture.service.findProtocol(fixture.trade.getId()).orElseThrow();
            AuthorizedAlertData halt = haltOfTrading();
            synchronized (protocol) {
                // The task of the action waits for the monitor, or the step waits in the deferred steps
                switch (caseName) {
                    case "receipt confirmation" -> {
                        showTheDepositConfirmedOnRegtest(fixture.trade);
                        fixture.service.paymentReceiptConfirmed(fixture.trade, NO_LATE_ACKNOWLEDGEMENT);
                    }
                    case "deferred receipt confirmation" -> protocol.handle(new PaymentReceiptConfirmedEvent());
                    case "deferred payment" -> protocol.handle(new PaymentInitiatedEvent());
                    case "mediation acceptance" -> fixture.service.acceptMediationResult(fixture.trade);
                    default -> fixture.service.publishOwnWarningTx(fixture.trade);
                }
                fixture.service.getAlertService().getAuthorizedAlertDataSet().add(halt);
                assertThat(fixture.service.isTradeRestricted()).isTrue();
            }
            Future<?> deferredRun = caseName.startsWith("deferred")
                    ? fixture.caller.submit(protocol::runDeferredSteps)
                    : CompletableFuture.completedFuture(null);
            awaitTradeTasksOrADaemonCall(fixture, deferredRun, () -> fixture.rpc.swapSigning.isDone()
                    || fixture.rpc.signing.isDone() || fixture.rpc.publishWarningTxCalls.get() > 0
                    || fixture.rpc.partialSignaturesCalls.get() > 0);

            assertThat(fixture.rpc.swapSigning).as("no SignSwapTx").isNotDone();
            assertThat(fixture.rpc.partialSignaturesCalls).as("no payment signature").hasValue(0);
            assertThat(fixture.rpc.signing).as("no custom payout signature").isNotDone();
            assertThat(fixture.rpc.publishWarningTxCalls).as("no own Warning Tx").hasValue(0);
            assertThat(fixture.trade.getTradeState()).isEqualTo(state);
            assertThat(fixture.trade.getEventQueue()).isEmpty();
            assertThat(fixture.trade.customPayoutAcceptanceObservable().get())
                    .isEqualTo(MuSigCustomPayoutAcceptance.NONE);
            assertThat(fixture.trade.ownWarningTxOutcomeObservable().get()).isEqualTo(caseName.equals("own Warning Tx")
                    ? MuSigOwnWarningTxOutcome.refused(Optional.empty(), Optional.empty())
                    : MuSigOwnWarningTxOutcome.NONE);

            fixture.service.getAlertService().getAuthorizedAlertDataSet().remove(halt);
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));
            assertThat(fixture.rpc.swapSigning).as("refused, not held").isNotDone();
            assertThat(fixture.rpc.signing).as("refused, not held").isNotDone();
            assertThat(fixture.rpc.publishWarningTxCalls).as("refused, not held").hasValue(0);
            assertThat(fixture.rpc.partialSignaturesCalls).as("refused, not held").hasValue(0);

            // The user acts again after the end of the halt
            switch (caseName) {
                case "deferred payment" -> {
                    fixture.service.paymentInitiated(fixture.trade);
                    awaitCondition(() -> fixture.rpc.partialSignaturesCalls.get() == 1);
                }
                case "mediation acceptance" -> {
                    fixture.service.acceptMediationResult(fixture.trade);
                    assertThat(fixture.rpc.signing.get(5, SECONDS)).isNotNull();
                }
                case "own Warning Tx" -> {
                    fixture.service.publishOwnWarningTx(fixture.trade);
                    awaitCondition(() -> fixture.rpc.publishWarningTxCalls.get() == 1);
                }
                default -> {
                    showTheDepositConfirmedOnRegtest(fixture.trade);
                    fixture.service.paymentReceiptConfirmed(fixture.trade, NO_LATE_ACKNOWLEDGEMENT);
                    assertThat(fixture.rpc.swapSigning.get(5, SECONDS)).isNotNull();
                }
            }
        }
    }

    // trade-restrictions.md rule 1b: the take offer step which waits for the monitor reads the restriction again before
    // it starts. Here it is the step which a restart lost (its problem record is stored, the queue is not): a halt which
    // began meanwhile refuses it, and the end of the halt fires it again
    @Test
    void aDeferredTakeOfferStepIsHeldBackByAHaltWhichBeganMeanwhile() throws Exception {
        MuSigTrade storedTrade = createMediatedTrade(false, true, MuSigTradeState.INIT, Optional.empty(),
                System.currentTimeMillis());
        storedTrade.setDaemonProblem(problemOfStep("MuSigTakeOfferEvent", MuSigStepDecision.RETRY));
        try (MediationFixture fixture = new MediationFixture(storedTrade, false)) {
            AuthorizedAlertData halt = haltOfTrading();
            fixture.service.getAlertService().getAuthorizedAlertDataSet().add(halt);
            fixture.initialize();
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));
            assertThat(fixture.rpc.initTradeCalls.get()).isZero();
            MuSigProtocol protocol = fixture.service.findProtocol(storedTrade.getId()).orElseThrow();
            synchronized (protocol) {
                fixture.service.getAlertService().getAuthorizedAlertDataSet().remove(halt);
                protocol.handle(new MuSigTakeOfferEvent());
                fixture.service.getAlertService().getAuthorizedAlertDataSet().add(halt);
                assertThat(fixture.service.isTradeRestricted()).isTrue();
            }
            Future<?> deferredRun = fixture.caller.submit(protocol::runDeferredSteps);
            awaitTradeTasksOrADaemonCall(fixture, deferredRun, () -> fixture.rpc.initTradeCalls.get() > 0);

            assertThat(fixture.rpc.initTradeCalls.get()).as("no take offer step under the halt").isZero();
            assertThat(storedTrade.getTradeState()).isEqualTo(MuSigTradeState.INIT);

            fixture.service.getAlertService().getAuthorizedAlertDataSet().remove(halt);

            awaitCondition(() -> fixture.rpc.initTradeCalls.get() == 1);
        }
    }

    // Waits until the deferred run and the trade tasks end, or until a step reached the daemon. A step which waits for
    // the answer of its daemon call keeps its run from ending, so the assertions after this wait name the step which ran
    private static void awaitTradeTasksOrADaemonCall(MediationFixture fixture,
                                                     Future<?> deferredRun,
                                                     java.util.function.BooleanSupplier isDaemonCalled)
            throws Exception {
        awaitCondition(() -> isDaemonCalled.getAsBoolean() || (deferredRun.isDone() && areTradeTasksIdle(fixture)));
        if (deferredRun.isDone()) {
            deferredRun.get();
        }
    }

    private static boolean areTradeTasksIdle(MediationFixture fixture) {
        try {
            fixture.service.awaitTradeTasks(Duration.ofMillis(50));
            return true;
        } catch (IllegalStateException e) {
            return false;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    // A kept action of the user is no new action. A halt which begins while its run of the queue waits keeps it queued
    // with its record, and the end of the halt runs it
    @Test
    void aKeptReceiptConfirmationWhoseStepWaitsWhenAHaltBeginsStaysQueuedAndRunsAtTheLift() throws Exception {
        runAKeptReceiptConfirmationAtTheLiftOfAHalt(100, Stage.DEADLINE_NEAR);
    }

    // The gate is at the user's click only: the lift of a halt runs the kept receipt confirmation also when the tip
    // passed the cutoff and the first Warning tip meanwhile, without a second acknowledgement
    // (seller-release-cutoff.md rule 10)
    @Test
    void aKeptReceiptConfirmationRunsAtTheLiftOfAHaltPastTheCutoffWithoutASecondAcknowledgement() throws Exception {
        runAKeptReceiptConfirmationAtTheLiftOfAHalt(104, Stage.WARNING_DUE);
    }

    // The seller confirms with the DepositTx in the tip block 100 (regtest), the SignSwapTx fails retryable, a halt
    // begins while the kept step waits, the tip moves to tipAtTheLift, and the halt ends
    private void runAKeptReceiptConfirmationAtTheLiftOfAHalt(int tipAtTheLift, Stage stageAtTheLift) throws Exception {
        try (MediationFixture fixture = new MediationFixture(false)) {
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));
            showTheDepositConfirmedOnRegtest(fixture.trade);
            fixture.service.paymentReceiptConfirmed(fixture.trade, NO_LATE_ACKNOWLEDGEMENT);
            fixture.rpc.swapSigning.get(5, SECONDS).onError(MusigdTestFailures.failure(Status.Code.UNAVAILABLE,
                    Reason.REASON_DAEMON_NOT_READY, Outcome.OUTCOME_NOT_APPLIED_RETRYABLE));
            awaitCondition(() -> fixture.trade.findDaemonProblem().isPresent());
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));
            assertThat(fixture.trade.getEventQueue()).singleElement().isInstanceOf(PaymentReceiptConfirmedEvent.class);
            MuSigProtocol protocol = fixture.service.findProtocol(fixture.trade.getId()).orElseThrow();
            AuthorizedAlertData halt = haltOfTrading();
            synchronized (protocol) {
                protocol.handleQueuedEvents();
                fixture.service.getAlertService().getAuthorizedAlertDataSet().add(halt);
            }
            Future<?> deferredRun = fixture.caller.submit(protocol::runDeferredSteps);
            awaitTradeTasksOrADaemonCall(fixture, deferredRun, () -> fixture.rpc.swapSigningCalls.get() > 1);

            assertThat(fixture.rpc.swapSigningCalls).as("no SignSwapTx under the halt").hasValue(1);
            assertThat(fixture.trade.getEventQueue()).singleElement().isInstanceOf(PaymentReceiptConfirmedEvent.class);
            assertThat(fixture.trade.findDaemonProblem()).isPresent();

            showTheDepositOnRegtest(fixture.trade, tipAtTheLift);
            assertThat(fixture.service.assessSellerRelease(fixture.trade).stage()).isEqualTo(stageAtTheLift);
            fixture.service.getAlertService().getAuthorizedAlertDataSet().remove(halt);

            awaitCondition(() -> fixture.rpc.swapSigningCalls.get() == 2);
        }
    }

    // The buyer's side of the kept action: a kept payment stays in the event queue by its type while a halt holds it,
    // the trade service reports it as kept for the screen, and the end of the halt runs it
    @Test
    void aKeptPaymentStaysQueuedUnderAHaltAsAKeptStepAndRunsAtTheLift() throws Exception {
        try (MediationFixture fixture = new MediationFixture(true, MuSigTradeState.DEPOSIT_TX_CONFIRMED)) {
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));
            fixture.trade.setDepositTxStatus(new MuSigDepositTxStatus("ab".repeat(32), 1, 100));
            assertThat(fixture.service.isStepKept(fixture.trade, PaymentInitiatedEvent.class)).isFalse();
            fixture.rpc.partialSignaturesGate.set(new CountDownLatch(0));
            fixture.rpc.partialSignaturesFailures.add(Optional.of(MusigdTestFailures.retryable()));
            fixture.service.paymentInitiated(fixture.trade);
            awaitCondition(() -> fixture.trade.findDaemonProblem().isPresent());
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));
            assertThat(fixture.trade.findDaemonProblem().map(MuSigDaemonProblem::getDecision))
                    .contains(MuSigStepDecision.RETRY);
            assertThat(fixture.trade.getEventQueue()).singleElement().isInstanceOf(PaymentInitiatedEvent.class);
            int calls = fixture.rpc.partialSignaturesCalls.get();

            AuthorizedAlertData halt = haltOfTrading();
            fixture.service.getAlertService().getAuthorizedAlertDataSet().add(halt);
            fixture.service.runKeptStep(fixture.protocol());
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));

            assertThat(fixture.rpc.partialSignaturesCalls).as("no daemon call under the halt").hasValue(calls);
            assertThat(fixture.trade.getEventQueue()).singleElement().isInstanceOf(PaymentInitiatedEvent.class);
            assertThat(fixture.service.isStepKept(fixture.trade, PaymentInitiatedEvent.class)).isTrue();
            assertThat(fixture.service.isStepKept(fixture.trade, PaymentReceiptConfirmedEvent.class)).isFalse();

            fixture.service.getAlertService().getAuthorizedAlertDataSet().remove(halt);

            // The run after the lift calls the daemon again; this fixture cannot send message E, so the test ends here
            awaitCondition(() -> fixture.rpc.partialSignaturesCalls.get() > calls);
        }
    }

    // The chain fact which no restriction holds back moves the taker to DEPOSIT_TX_CONFIRMED; the run of the queue
    // which follows keeps the message E, which waited for that state, until the lift
    @Test
    void aQueuedMessageEWaitsAtTheTakersConfirmationUnderAHaltForTheLift() throws Exception {
        MuSigTrade trade = createMediatedTrade(false, true, MuSigTradeState.TAKER_RECEIVED_ACCOUNT_PAYLOAD,
                Optional.empty(), System.currentTimeMillis());
        try (MediationFixture fixture = new MediationFixture(trade, true)) {
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));
            MuSigProtocol protocol = fixture.service.findProtocol(trade.getId()).orElseThrow();
            fixture.service.getExecutor().submit(() -> protocol.handle(messageE(trade, "message-e", 2)))
                    .get(10, SECONDS);
            assertThat(trade.getEventQueue()).hasSize(1);
            AuthorizedAlertData halt = haltOfTrading();
            fixture.service.getAlertService().getAuthorizedAlertDataSet().add(halt);

            fixture.service.getExecutor().submit(() -> protocol.handle(new DepositTxConfirmedEvent())).get(10, SECONDS);
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));

            assertThat(trade.getTradeState()).isEqualTo(MuSigTradeState.DEPOSIT_TX_CONFIRMED);
            assertThat(fixture.rpc.swapSigning).isNotDone();
            assertThat(trade.getEventQueue()).hasSize(1);

            fixture.service.getAlertService().getAuthorizedAlertDataSet().remove(halt);

            awaitCondition(() -> fixture.rpc.swapSigning.isDone());
        }
    }

    // The steps which run the queue or the pending settlement messages while trading is restricted call no daemon for
    // a held message: a mediator's message, a new chat channel of the trade, the creation of the protocol at the
    // start, and a chain fact (the confirmation of the taker, from which message E applies)
    @ParameterizedTest(name = "{0}, {1}")
    @MethodSource("producersOfARunOfTheQueue")
    void noStepWhichRunsTheQueueAppliesAHeldMessageUnderARestriction(String restrictionName, String producer)
            throws Exception {
        MuSigTradeState state = producer.equals("chain fact")
                ? MuSigTradeState.TAKER_RECEIVED_ACCOUNT_PAYLOAD
                : MuSigTradeState.DEPOSIT_TX_CONFIRMED;
        MuSigTrade stored = createMediatedTrade(false, true, state, Optional.empty(), System.currentTimeMillis());
        MuSigTrade trade = withQueued(stored, messageE(stored, "message-e", 2));
        try (MediationFixture fixture = new MediationFixture(trade, false)) {
            fixture.service.getAlertService().getAuthorizedAlertDataSet().add(restriction(restrictionName));
            fixture.initialize();
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));
            MuSigProtocol protocol = fixture.service.findProtocol(trade.getId()).orElseThrow();

            switch (producer) {
                case "mediator message" -> fixture.service.onMessage(createMediationMessage(trade,
                        MediationCaseState.RE_OPENED));
                case "chat channel" -> fixture.addChannel();
                case "chain fact" -> fixture.service.getExecutor()
                        .submit(() -> protocol.handle(new DepositTxConfirmedEvent())).get(10, SECONDS);
                default -> {
                    // The protocol creation ran in initialize
                }
            }
            // Each producer submits its run as a trade task before it returns, so the wait covers it
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));

            assertThat(fixture.rpc.swapSigning).isNotDone();
            assertThat(trade.getEventQueue()).hasSize(1);
        }
    }

    private static Stream<Arguments> producersOfARunOfTheQueue() {
        return Stream.of("halt", "minimum version").flatMap(restriction -> Stream.of("mediator message",
                        "chat channel", "protocol creation", "chain fact")
                .map(producer -> Arguments.of(restriction, producer)));
    }

    // A ban which came after the arrival stops a message which never ran: it stays queued at the lift, as a ban can
    // end, and the end of the ban runs it
    @Test
    void aQueuedMessageOfAPeerBannedMeanwhileStaysQueuedAtTheLiftAndRunsWhenTheBanEnds() throws Exception {
        MuSigTrade stored = createMediatedTrade(false, MuSigTradeState.DEPOSIT_TX_CONFIRMED);
        MuSigTrade trade = withQueued(stored, messageE(stored, "message-e", 2));
        try (MediationFixture fixture = new MediationFixture(trade, false)) {
            AuthorizedAlertData halt = haltOfTrading();
            fixture.service.getAlertService().getAuthorizedAlertDataSet().add(halt);
            fixture.initialize();
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));
            BannedUserProfileData ban = banOf(trade.getPeer().getNetworkId());
            fixture.bannedUserProfileDataSet.add(ban);
            assertThat(fixture.service.isSenderBanned(trade.getPeer().getNetworkId())).isTrue();

            // The lift submits its resume before remove returns, so the wait covers it
            fixture.service.getAlertService().getAuthorizedAlertDataSet().remove(halt);
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));

            assertThat(fixture.rpc.swapSigning).isNotDone();
            assertThat(trade.getEventQueue()).hasSize(1);

            fixture.bannedUserProfileDataSet.remove(ban);

            awaitCondition(() -> fixture.rpc.swapSigning.isDone());
        }
    }

    // trade-restrictions.md rule 1c: the screen names a ban of the profile with which the user trades this trade, read
    // from the ban set as it is now; a ban of the peer is not one of the own profile
    @Test
    void aBanOfTheOwnProfileIsReadForTheIdentityOfTheTrade() throws Exception {
        MuSigTrade trade = createMediatedTrade(false, MuSigTradeState.DEPOSIT_TX_CONFIRMED);
        try (MediationFixture fixture = new MediationFixture(trade, true)) {
            assertThat(fixture.service.isMyProfileBanned(trade)).isFalse();

            BannedUserProfileData banOfThePeer = banOf(trade.getPeer().getNetworkId());
            fixture.bannedUserProfileDataSet.add(banOfThePeer);
            assertThat(fixture.service.isMyProfileBanned(trade)).isFalse();

            BannedUserProfileData banOfMyProfile = banOf(trade.getMyIdentity().getNetworkId());
            fixture.bannedUserProfileDataSet.add(banOfMyProfile);
            assertThat(fixture.service.isMyProfileBanned(trade)).isTrue();

            fixture.bannedUserProfileDataSet.remove(banOfMyProfile);
            assertThat(fixture.service.isMyProfileBanned(trade)).isFalse();
        }
    }

    // queued-trade-messages.md rule 4b: the end of a ban runs again only the open trades of that peer whose queue
    // holds a message. The end of the ban of another user, or of the peer of a trade with nothing queued, asks musigd
    // for no trade status and runs no step
    @Test
    void theEndOfABanResumesOnlyATradeOfThatPeerWithAQueuedMessage() throws Exception {
        MuSigTrade trade = createMediatedTrade(false, MuSigTradeState.DEPOSIT_TX_CONFIRMED);
        try (MediationFixture fixture = new MediationFixture(trade, true)) {
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));
            BannedUserProfileData banOfAnotherUser = banOf(createNetworkId("other-user", 9994));
            BannedUserProfileData banOfThePeer = banOf(trade.getPeer().getNetworkId());
            fixture.bannedUserProfileDataSet.add(banOfAnotherUser);
            fixture.bannedUserProfileDataSet.add(banOfThePeer);
            int tradeStatusCalls = fixture.rpc.tradeStatusCalls.get();

            fixture.bannedUserProfileDataSet.remove(banOfAnotherUser);
            fixture.bannedUserProfileDataSet.remove(banOfThePeer);
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));

            assertThat(fixture.rpc.tradeStatusCalls).hasValue(tradeStatusCalls);
            assertThat(fixture.rpc.swapSigning).isNotDone();
        }
    }

    // queued-trade-messages.md rule 4b: the end of the ban of another user resumes no trade, also not one whose queue
    // holds a message of its peer who is still banned, so it asks musigd for no trade status. The end of the peer's
    // ban, alone or in a clear of all bans, runs the message
    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"ban of the peer removed", "bans cleared"})
    void theEndOfTheBanOfAnotherUserLeavesTheQueuedMessageOfABannedPeerQueued(String endOfThePeersBan)
            throws Exception {
        MuSigTrade stored = createMediatedTrade(false, MuSigTradeState.DEPOSIT_TX_CONFIRMED);
        MuSigTrade trade = withQueued(stored, messageE(stored, "message-e", 2));
        try (MediationFixture fixture = new MediationFixture(trade, false)) {
            BannedUserProfileData banOfThePeer = banOf(trade.getPeer().getNetworkId());
            fixture.bannedUserProfileDataSet.add(banOfThePeer);
            fixture.initialize();
            assertThat(fixture.rpc.swapSigning).isNotDone();
            assertThat(trade.getEventQueue()).hasSize(1);
            BannedUserProfileData banOfAnotherUser = banOf(createNetworkId("other-user", 9994));
            fixture.bannedUserProfileDataSet.add(banOfAnotherUser);
            int tradeStatusCalls = fixture.rpc.tradeStatusCalls.get();

            fixture.bannedUserProfileDataSet.remove(banOfAnotherUser);
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));

            assertThat(fixture.rpc.tradeStatusCalls).hasValue(tradeStatusCalls);
            assertThat(trade.getEventQueue()).hasSize(1);
            assertThat(fixture.rpc.swapSigning).isNotDone();

            if (endOfThePeersBan.equals("bans cleared")) {
                fixture.bannedUserProfileDataSet.clear();
            } else {
                fixture.bannedUserProfileDataSet.remove(banOfThePeer);
            }

            awaitCondition(() -> fixture.rpc.swapSigning.isDone());
        }
    }

    // queued-trade-messages.md rule 4b: a trade before its commit point keeps a setup message which was queued before
    // the ban of its sender, and the end of the ban runs it, once the wallet has completed its sync
    @Test
    void aQueuedSetupMessageOfAPeerBannedMeanwhileRunsWhenTheBanEnds() throws Exception {
        MuSigTrade waiting = makerWaitingForMessageC();
        MuSigTrade trade = withQueued(waiting,
                setupTradeMessageC(waiting, waiting.getContract().getTradeProtocolVersion()));
        try (MediationFixture fixture = new MediationFixture(trade, false)) {
            BannedUserProfileData ban = banOf(trade.getPeer().getNetworkId());
            fixture.bannedUserProfileDataSet.add(ban);
            fixture.initialize();
            assertThat(trade.isCommitted()).isFalse();
            assertThat(trade.getEventQueue()).hasSize(1);
            assertThat(fixture.rpc.partialSignaturesCalls).hasValue(0);

            fixture.bannedUserProfileDataSet.remove(ban);

            awaitCondition(() -> fixture.rpc.partialSignaturesCalls.get() == 1);
        }
    }

    // The buyer's partial signatures which the seller stored at the setup, which its step of message E needs
    private static MuSigTrade withPeersPartialSignatures(MuSigTrade trade) throws Exception {
        ByteString scalar = ByteString.copyFrom(MuSigTestKeys.scalar(1));
        trade.getPeer().setPeersPartialSignatures(
                bisq.trade.mu_sig.messages.network.mu_sig_data.PartialSignatures.fromProto(
                        bisq.trade.protobuf.PartialSignatures.newBuilder()
                                .setPeersWarningTxBuyerInputPartialSignature(scalar)
                                .setPeersWarningTxSellerInputPartialSignature(scalar)
                                .setPeersRedirectTxInputPartialSignature(scalar)
                                .setPeersClaimTxInputPartialSignature(scalar)
                                .build()));
        return trade;
    }

    private static void answerSwapSigning(MediationFixture fixture) throws Exception {
        StreamObserver<SwapTxSignatureResponse> response = fixture.rpc.swapSigning.get(5, SECONDS);
        response.onNext(SwapTxSignatureResponse.getDefaultInstance());
        response.onCompleted();
    }

    private static BannedUserProfileData banOf(NetworkId networkId) {
        return new BannedUserProfileData(createUserProfile(networkId, "banned"), false);
    }

    // queued-trade-messages.md rule 4b: a message of the trade peer of a committed trade which arrives while the peer
    // is banned is held, one per type with the first one kept, and runs once when the ban ends
    @Test
    void aMessageOfThePeerOfACommittedTradeWhichArrivesDuringABanIsHeldAndRunsWhenTheBanEnds() throws Exception {
        MuSigTrade trade = withPeersPartialSignatures(createMediatedTrade(false, MuSigTradeState.DEPOSIT_TX_CONFIRMED));
        try (MediationFixture fixture = new MediationFixture(trade, true)) {
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));
            BannedUserProfileData ban = banOf(trade.getPeer().getNetworkId());
            fixture.bannedUserProfileDataSet.add(ban);

            fixture.service.onMessage(messageE(trade, "message-e-1", 2));
            fixture.service.onMessage(messageE(trade, "message-e-2", 3));
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));

            assertThat(fixture.rpc.swapSigning).as("no SignSwapTx during the ban").isNotDone();
            assertThat(trade.getTradeState()).isEqualTo(MuSigTradeState.DEPOSIT_TX_CONFIRMED);
            assertThat(trade.getEventQueue()).singleElement().satisfies(held ->
                    assertThat(((PaymentInitiatedMessage_E) held).getId()).isEqualTo("message-e-1"));
            assertThat(MuSigTrade.fromProto(trade.toProto(false)).getEventQueue()).hasSize(1);

            fixture.bannedUserProfileDataSet.remove(ban);

            answerSwapSigning(fixture);
            awaitCondition(() -> trade.getTradeState() == MuSigTradeState.SELLER_RECEIVED_INITIATED_PAYMENT_MESSAGE);
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));
            assertThat(fixture.rpc.swapSigningCalls).hasValue(1);
            assertThat(trade.getEventQueue()).isEmpty();
        }
    }

    // queued-trade-messages.md rule 4b: the trade service drops a trade message of a banned sender at its arrival when
    // no protocol of its trade exists, so a banned user cannot fill the pending messages, when the trade is not
    // committed, or when the sender is not the trade peer
    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"unknown trade", "uncommitted", "other sender"})
    void aMessageOfABannedSenderIsDroppedAtItsArrivalUnlessItIsOfACommittedTradeOfThePeer(String caseName)
            throws Exception {
        MuSigTrade trade = caseName.equals("uncommitted")
                ? makerWaitingForMessageC()
                : createMediatedTrade(false, MuSigTradeState.DEPOSIT_TX_CONFIRMED);
        try (MediationFixture fixture = new MediationFixture(trade, true)) {
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));
            NetworkId peer = trade.getPeer().getNetworkId();
            NetworkId me = trade.getMyself().getNetworkId();
            NetworkId thirdParty = createNetworkId("third-party", 9995);
            TradeMessage message = switch (caseName) {
                case "unknown trade" -> new PaymentInitiatedMessage_E("message-e", "unknown-trade-id",
                        MuSigProtocol.VERSION, peer, me, MuSigTestKeys.scalar(2));
                case "uncommitted" -> setupTradeMessageC(trade, trade.getContract().getTradeProtocolVersion());
                default -> new PaymentInitiatedMessage_E("message-e", trade.getId(), MuSigProtocol.VERSION,
                        thirdParty, me, MuSigTestKeys.scalar(2));
            };
            fixture.bannedUserProfileDataSet.add(banOf(message.getSender()));

            fixture.service.onMessage(message);
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));

            assertThat(fixture.service.getPendingTradeMessages().removeMessagesOfTrade("unknown-trade-id")).isEmpty();
            assertThat(trade.getEventQueue()).isEmpty();
            assertThat(fixture.rpc.swapSigning).isNotDone();
            assertThat(fixture.rpc.partialSignaturesCalls).hasValue(0);
        }
    }

    // A ban which came while the message waited for its task: the message goes to the queue and does not run
    @Test
    void aMessageOfAPeerBannedWhileItsTaskWaitedIsQueuedAndDoesNotRun() throws Exception {
        try (MediationFixture fixture = new MediationFixture(
                createMediatedTrade(false, MuSigTradeState.DEPOSIT_TX_CONFIRMED), true)) {
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));
            MuSigProtocol protocol = fixture.service.findProtocol(fixture.trade.getId()).orElseThrow();
            synchronized (protocol) {
                fixture.service.onMessage(messageE(fixture.trade, "message-e", 2));
                when(fixture.bannedUserService.isUserProfileBanned(fixture.trade.getPeer().getNetworkId()))
                        .thenReturn(true);
            }
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));

            assertThat(fixture.rpc.swapSigning).isNotDone();
            assertThat(fixture.trade.getEventQueue()).hasSize(1);
        }
    }

    // queued-trade-messages.md rule 4b: a trade before its commit point holds nothing new. A setup message of a peer
    // who was banned while the message waited for its task is dropped, not held, and the end of the ban signs nothing
    @Test
    void aSetupMessageOfAPeerBannedWhileItsTaskWaitedIsDroppedNotHeld() throws Exception {
        MuSigTrade trade = makerWaitingForMessageC();
        try (MediationFixture fixture = new MediationFixture(trade, true)) {
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));
            MuSigProtocol protocol = fixture.service.findProtocol(trade.getId()).orElseThrow();
            BannedUserProfileData ban = banOf(trade.getPeer().getNetworkId());
            synchronized (protocol) {
                fixture.service.onMessage(setupTradeMessageC(trade, trade.getContract().getTradeProtocolVersion()));
                fixture.bannedUserProfileDataSet.add(ban);
            }
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));

            assertThat(trade.getEventQueue()).isEmpty();
            assertThat(fixture.rpc.partialSignaturesCalls).hasValue(0);

            fixture.bannedUserProfileDataSet.remove(ban);
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));

            assertThat(fixture.rpc.partialSignaturesCalls).hasValue(0);
            assertThat(trade.getEventQueue()).isEmpty();
        }
    }

    // queued-trade-messages.md rule 4b: the ban stops also a store-only message. The maker's late account data which
    // waited for its task while its sender was banned is not stored, with and without a halt; it waits in the queue,
    // and the end of the ban stores it (under a halt the end of the halt, which resumes every trade)
    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"halt", "no restriction"})
    void aStoreOnlyMessageOfAPeerBannedWhileItsTaskWaitedIsNotStoredUntilTheBanEnds(String caseName) throws Exception {
        MuSigTrade trade = takersTradeWithoutTheMakersAccountData(true, MuSigTradeState.DEPOSIT_TX_CONFIRMED);
        try (MediationFixture fixture = new MediationFixture(trade, true)) {
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));
            AuthorizedAlertData halt = haltOfTrading();
            if (caseName.equals("halt")) {
                fixture.service.getAlertService().getAuthorizedAlertDataSet().add(halt);
            }
            MuSigProtocol protocol = fixture.service.findProtocol(trade.getId()).orElseThrow();
            BannedUserProfileData ban = banOf(trade.getPeer().getNetworkId());
            synchronized (protocol) {
                fixture.service.onMessage(makersAccountPayloadMessage(trade, trade.getPeer().getNetworkId()));
                fixture.bannedUserProfileDataSet.add(ban);
            }
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));

            assertThat(trade.getPeer().getAccountPayload()).isEmpty();
            assertThat(trade.getEventQueue()).singleElement().isInstanceOf(SendAccountPayloadMessage.class);

            fixture.bannedUserProfileDataSet.remove(ban);
            fixture.service.getAlertService().getAuthorizedAlertDataSet().remove(halt);

            awaitCondition(() -> trade.getPeer().getAccountPayload().isPresent());
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));
            assertThat(trade.getEventQueue()).isEmpty();
        }
    }

    // trade-restrictions.md rule 1a: a restriction drops a peer's report, also one in the event queue. A run of the
    // queue under a halt, here after the chain fact of the taker's confirmation, removes the queued report of a
    // committed trade, so the lift records nothing
    @Test
    void aQueuedReportOfACommittedTradeLeavesTheQueueAtARunUnderAHalt() throws Exception {
        MuSigTrade stored = createMediatedTrade(false, true, MuSigTradeState.TAKER_RECEIVED_ACCOUNT_PAYLOAD,
                Optional.empty(), System.currentTimeMillis());
        MuSigTrade trade = withQueuedErrorReportOfPeer(stored);
        try (MediationFixture fixture = new MediationFixture(trade, false)) {
            AuthorizedAlertData halt = haltOfTrading();
            fixture.service.getAlertService().getAuthorizedAlertDataSet().add(halt);
            fixture.initialize();
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));
            assertThat(trade.isCommitted()).isTrue();
            assertThat(trade.getEventQueue()).singleElement().isInstanceOf(MuSigReportErrorMessage.class);
            MuSigProtocol protocol = fixture.service.findProtocol(trade.getId()).orElseThrow();

            fixture.service.getExecutor().submit(() -> protocol.handle(new DepositTxConfirmedEvent())).get(10, SECONDS);
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));

            assertThat(trade.getTradeState()).isEqualTo(MuSigTradeState.DEPOSIT_TX_CONFIRMED);
            assertThat(trade.getEventQueue()).isEmpty();
            assertThat(trade.getPeersErrorMessage()).isNotEqualTo("error");

            fixture.service.getAlertService().getAuthorizedAlertDataSet().remove(halt);
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));

            assertThat(trade.getPeersErrorMessage()).isNotEqualTo("error");
        }
    }

    // A ban stops what never ran, not a step of this node which started: the written-ahead message C, which the marker
    // belongs to, completes the step at the restart also when the peer was banned meanwhile
    @Test
    void aMakerWithTheMarkerReplaysItsMessageCAtTheRestartAlsoWhenThePeerWasBanned() throws Exception {
        MuSigTrade storedTrade = makerRestoredFromTheMarkerWrite(makerWaitingForMessageC());
        try (MediationFixture fixture = new MediationFixture(storedTrade, false)) {
            when(fixture.bannedUserService.isUserProfileBanned(storedTrade.getPeer().getNetworkId())).thenReturn(true);
            fixture.rpc.partialSignaturesGate.set(new CountDownLatch(0));
            fixture.rpc.tradeStatus.set(TradeStatus.newBuilder().setStatus("live").setState("Deposit").build());

            fixture.initialize();

            awaitCondition(() -> storedTrade.getTradeState()
                    == MuSigTradeState.MAKER_CREATED_PARTIAL_SIGNATURES_AND_SIGNED_DEPOSIT_TX);
            assertThat(storedTrade.getEventQueue()).isEmpty();
        }
    }

    // The kept step of a message, which the problem record names, runs again also when the peer was banned meanwhile:
    // musigd may already hold the buyer's signature, and only the step gives the seller its receipt row
    @Test
    void aKeptStepOfAMessageOfAPeerBannedMeanwhileRunsAgain() throws Exception {
        try (MediationFixture fixture = new MediationFixture(
                withPeersPartialSignatures(createMediatedTrade(false, MuSigTradeState.DEPOSIT_TX_CONFIRMED)), true)) {
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));
            fixture.service.onMessage(messageE(fixture.trade, "message-e", 2));
            fixture.rpc.swapSigning.get(5, SECONDS).onError(MusigdTestFailures.failure(Status.Code.UNAVAILABLE,
                    Reason.REASON_DAEMON_NOT_READY, Outcome.OUTCOME_NOT_APPLIED_RETRYABLE));
            awaitCondition(() -> fixture.trade.findDaemonProblem().isPresent());
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));
            assertThat(fixture.trade.getEventQueue()).hasSize(1);
            when(fixture.bannedUserService.isUserProfileBanned(fixture.trade.getPeer().getNetworkId()))
                    .thenReturn(true);

            MuSigProtocol protocol = fixture.service.findProtocol(fixture.trade.getId()).orElseThrow();
            fixture.caller.submit(() -> fixture.service.runKeptStep(protocol));

            awaitCondition(() -> fixture.rpc.swapSigningCalls.get() == 2);
            StreamObserver<SwapTxSignatureResponse> retry = fixture.rpc.swapSigningResponses.get(1);
            retry.onNext(SwapTxSignatureResponse.getDefaultInstance());
            retry.onCompleted();
            awaitCondition(() -> fixture.trade.getTradeState()
                    == MuSigTradeState.SELLER_RECEIVED_INITIATED_PAYMENT_MESSAGE);
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));
            assertThat(fixture.rpc.swapSigningCalls).as("the kept step ran once more, not twice").hasValue(2);
            assertThat(fixture.trade.getEventQueue()).isEmpty();
            assertThat(fixture.trade.findDaemonProblem()).isEmpty();
        }
    }

    // trade-restrictions.md rule 1c: the screen names what holds a message of the peer by the rule of the gate. A halt
    // holds the queued message E; a ban of the peer is named over the halt, as the message waits for both and the ban
    // may not end; once neither holds, nothing is named
    @Test
    void aHeldMessageOfThePeerIsNamedWithTheRestrictionOrTheBanWhichHoldsIt() throws Exception {
        MuSigTrade stored = createMediatedTrade(false, MuSigTradeState.DEPOSIT_TX_CONFIRMED);
        MuSigTrade trade = withQueued(stored, messageE(stored, "message-e", 2));
        try (MediationFixture fixture = new MediationFixture(trade, false)) {
            AuthorizedAlertData halt = haltOfTrading();
            fixture.service.getAlertService().getAuthorizedAlertDataSet().add(halt);
            fixture.initialize();
            assertThat(trade.getEventQueue()).hasSize(1);
            assertThat(heldCause(fixture.service, trade))
                    .contains(MuSigHeldPeerMessageCause.RESTRICTION);
            assertThat(fixture.service.findHeldPeerMessages(trade).map(MuSigHeldPeerMessages::types))
                    .contains(Set.of(PaymentInitiatedMessage_E.class));

            BannedUserProfileData ban = banOf(trade.getPeer().getNetworkId());
            fixture.bannedUserProfileDataSet.add(ban);
            assertThat(heldCause(fixture.service, trade)).contains(MuSigHeldPeerMessageCause.BAN);
            assertThat(fixture.service.findHeldPeerMessages(trade).map(MuSigHeldPeerMessages::types))
                    .contains(Set.of(PaymentInitiatedMessage_E.class));
            assertThat(fixture.service.findHeldPeerMessages(trade).map(MuSigHeldPeerMessages::holdsPaymentReport))
                    .contains(true);

            fixture.service.getAlertService().getAuthorizedAlertDataSet().remove(halt);
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));
            assertThat(trade.getEventQueue()).hasSize(1);
            assertThat(heldCause(fixture.service, trade)).contains(MuSigHeldPeerMessageCause.BAN);

            fixture.bannedUserProfileDataSet.remove(ban);
            assertThat(heldCause(fixture.service, trade)).isEmpty();
            awaitCondition(() -> fixture.rpc.swapSigning.isDone());
        }
    }

    // The peer is known by its key, as the trade message handler knows it: its address map can differ from the stored
    // one once it added a transport, and its held message is named all the same
    @Test
    void aHeldMessageOfThePeerWithOtherAddressesIsNamed() throws Exception {
        MuSigTrade stored = createMediatedTrade(false, MuSigTradeState.DEPOSIT_TX_CONFIRMED);
        NetworkId peer = stored.getPeer().getNetworkId();
        NetworkId peerWithOtherAddresses = new NetworkId(new AddressByTransportTypeMap(Map.of(
                TransportType.CLEAR, new ClearnetAddress("127.0.0.1", 9994))), peer.getPubKey());
        assertThat(peerWithOtherAddresses).isNotEqualTo(peer);
        assertThat(peerWithOtherAddresses.getId()).isEqualTo(peer.getId());
        MuSigTrade trade = withQueued(stored, new PaymentInitiatedMessage_E("message-e", stored.getId(),
                MuSigProtocol.VERSION, peerWithOtherAddresses, stored.getMyself().getNetworkId(),
                MuSigTestKeys.scalar(2)));
        try (MediationFixture fixture = new MediationFixture(trade, false)) {
            fixture.service.getAlertService().getAuthorizedAlertDataSet().add(haltOfTrading());
            fixture.initialize();
            assertThat(trade.getEventQueue()).hasSize(1);
            assertThat(heldCause(fixture.service, trade))
                    .contains(MuSigHeldPeerMessageCause.RESTRICTION);

            fixture.bannedUserProfileDataSet.add(banOf(peer));
            assertThat(heldCause(fixture.service, trade)).contains(MuSigHeldPeerMessageCause.BAN);
        }
    }

    // A ban does not hold the kept step of a message which the problem record names, so the ban is not named for it;
    // a restriction holds it and is named
    @Test
    void theKeptStepOfAMessageOfAPeerBannedMeanwhileIsNamedOnlyForARestriction() throws Exception {
        try (MediationFixture fixture = new MediationFixture(
                withPeersPartialSignatures(createMediatedTrade(false, MuSigTradeState.DEPOSIT_TX_CONFIRMED)), true)) {
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));
            fixture.service.onMessage(messageE(fixture.trade, "message-e", 2));
            fixture.rpc.swapSigning.get(5, SECONDS).onError(MusigdTestFailures.failure(Status.Code.UNAVAILABLE,
                    Reason.REASON_DAEMON_NOT_READY, Outcome.OUTCOME_NOT_APPLIED_RETRYABLE));
            awaitCondition(() -> fixture.trade.findDaemonProblem().isPresent());
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));
            assertThat(fixture.trade.getEventQueue()).hasSize(1);

            fixture.bannedUserProfileDataSet.add(banOf(fixture.trade.getPeer().getNetworkId()));
            assertThat(fixture.service.isSenderBanned(fixture.trade.getPeer().getNetworkId())).isTrue();
            assertThat(heldCause(fixture.service, fixture.trade)).isEmpty();

            fixture.service.getAlertService().getAuthorizedAlertDataSet().add(haltOfTrading());
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));
            assertThat(heldCause(fixture.service, fixture.trade))
                    .contains(MuSigHeldPeerMessageCause.RESTRICTION);
        }
    }

    // A message of the peer which arrives while a halt already holds is held by the gate (not run, not dropped), named
    // with the restriction, and runs at the lift
    @Test
    void aPaymentReportWhichArrivesUnderAHaltIsNamedAndRunsAtTheLift() throws Exception {
        try (MediationFixture fixture = new MediationFixture(
                withPeersPartialSignatures(createMediatedTrade(false, MuSigTradeState.DEPOSIT_TX_CONFIRMED)), true)) {
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));
            AuthorizedAlertData halt = haltOfTrading();
            fixture.service.getAlertService().getAuthorizedAlertDataSet().add(halt);

            fixture.service.onMessage(messageE(fixture.trade, "message-e", 2));
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));

            assertThat(fixture.trade.getEventQueue()).singleElement().isInstanceOf(PaymentInitiatedMessage_E.class);
            assertThat(fixture.rpc.swapSigning).isNotDone();
            assertThat(heldCause(fixture.service, fixture.trade)).contains(MuSigHeldPeerMessageCause.RESTRICTION);
            assertThat(fixture.service.findHeldPeerMessages(fixture.trade)
                    .map(MuSigHeldPeerMessages::holdsPaymentReport)).contains(true);

            fixture.service.getAlertService().getAuthorizedAlertDataSet().remove(halt);

            awaitCondition(() -> fixture.rpc.swapSigning.isDone());
        }
    }

    // trade-restrictions.md rule 1c names held messages of a committed trade only. Before the commit point the setup
    // ends by its expiry, so a queued message of a banned peer is not named
    @Test
    void noHeldMessageIsNamedForATradeBeforeItsCommitPoint() throws Exception {
        MuSigTrade stored = makerWaitingForMessageC();
        MuSigTrade trade = withQueued(stored, setupTradeMessageC(stored));
        try (MediationFixture fixture = new MediationFixture(trade, false)) {
            fixture.bannedUserProfileDataSet.add(banOf(trade.getPeer().getNetworkId()));
            fixture.initialize();

            assertThat(trade.isCommitted()).isFalse();
            assertThat(trade.getEventQueue()).singleElement()
                    .isInstanceOf(bisq.trade.mu_sig.messages.network.SetupTradeMessage_C.class);
            assertThat(heldCause(fixture.service, trade)).isEmpty();
        }
    }

    // An open trade in its final state names nothing: the trade has ended, and its queue is cleared only when the trade
    // is closed, so a queued message of a banned peer can still be there
    @Test
    void noHeldMessageIsNamedForATradeInItsFinalState() throws Exception {
        MuSigTrade stored = createMediatedTrade(false, MuSigTradeState.SELLER_CLOSED_TRADE);
        // A final state is not past the commit point by itself; the write-ahead marker of its setup makes it committed
        stored.markDepositSigningStarted(1);
        MuSigTrade trade = withQueued(stored, messageE(stored, "message-e", 2));
        try (MediationFixture fixture = new MediationFixture(trade, false)) {
            fixture.bannedUserProfileDataSet.add(banOf(trade.getPeer().getNetworkId()));
            fixture.initialize();

            assertThat(trade.isCommitted()).isTrue();
            assertThat(fixture.service.findProtocol(trade.getId())).isPresent();
            assertThat(trade.getEventQueue()).singleElement().isInstanceOf(PaymentInitiatedMessage_E.class);
            assertThat(heldCause(fixture.service, trade)).isEmpty();
        }
    }

    // A removed trade names nothing: its retired protocol, which a reader may still hold, and the trade service,
    // which has no protocol for it any more
    @Test
    void noHeldMessageIsNamedForARemovedTrade() throws Exception {
        MuSigTrade stored = createMediatedTrade(false, MuSigTradeState.DEPOSIT_TX_CONFIRMED);
        MuSigTrade trade = withQueued(stored, messageE(stored, "message-e", 2));
        try (MediationFixture fixture = new MediationFixture(trade, false)) {
            fixture.service.getAlertService().getAuthorizedAlertDataSet().add(haltOfTrading());
            fixture.initialize();
            MuSigProtocol protocol = fixture.service.findProtocol(trade.getId()).orElseThrow();
            assertThat(protocol.findHeldPeerMessages().map(MuSigHeldPeerMessages::cause))
                    .contains(MuSigHeldPeerMessageCause.RESTRICTION);

            fixture.service.removeTrade(trade);

            assertThat(trade.getEventQueue()).hasSize(1);
            assertThat(protocol.findHeldPeerMessages()).isEmpty();
            assertThat(fixture.service.findHeldPeerMessages(trade)).isEmpty();
        }
    }

    // The named hold says which messages it holds: the kept step of E waits only for the end of the halt, so a ban
    // which holds another message of the peer does not claim E
    @Test
    void aKeptPaymentReportUnderAHaltIsNotNamedForABanWhichHoldsAnotherMessage() throws Exception {
        try (MediationFixture fixture = new MediationFixture(
                withPeersPartialSignatures(createMediatedTrade(false, MuSigTradeState.DEPOSIT_TX_CONFIRMED)), true)) {
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));
            fixture.service.onMessage(messageE(fixture.trade, "message-e", 2));
            fixture.rpc.swapSigning.get(5, SECONDS).onError(MusigdTestFailures.failure(Status.Code.UNAVAILABLE,
                    Reason.REASON_DAEMON_NOT_READY, Outcome.OUTCOME_NOT_APPLIED_RETRYABLE));
            awaitCondition(() -> fixture.trade.findDaemonProblem().isPresent());
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));
            fixture.service.getAlertService().getAuthorizedAlertDataSet().add(haltOfTrading());
            fixture.bannedUserProfileDataSet.add(banOf(fixture.trade.getPeer().getNetworkId()));

            fixture.service.onMessage(peersReport(fixture.trade));
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));

            assertThat(fixture.trade.getEventQueue()).hasSize(2);
            assertThat(heldCause(fixture.service, fixture.trade)).contains(MuSigHeldPeerMessageCause.BAN);
            assertThat(fixture.service.findHeldPeerMessages(fixture.trade).map(MuSigHeldPeerMessages::types))
                    .contains(Set.of(MuSigReportErrorMessage.class));
            assertThat(fixture.service.findHeldPeerMessages(fixture.trade)
                    .map(MuSigHeldPeerMessages::holdsPaymentReport)).contains(false);
        }
    }

    // A ban does not hold the message C which the write-ahead marker belongs to, so the ban is not named while the
    // replay of the step runs at the restart
    @Test
    void theWrittenAheadMessageCOfAPeerBannedMeanwhileIsNotNamedAsHeld() throws Exception {
        MuSigTrade storedTrade = makerRestoredFromTheMarkerWrite(makerWaitingForMessageC());
        try (MediationFixture fixture = new MediationFixture(storedTrade, false)) {
            fixture.bannedUserProfileDataSet.add(banOf(storedTrade.getPeer().getNetworkId()));
            CountDownLatch partialSignaturesAnswer = new CountDownLatch(1);
            fixture.rpc.partialSignaturesGate.set(partialSignaturesAnswer);
            fixture.rpc.tradeStatus.set(TradeStatus.newBuilder().setStatus("live").setState("Deposit").build());
            try {
                CompletableFuture<Boolean> initialized = fixture.service.initialize();
                awaitCondition(fixture.rpc.partialSignaturesInFlight::get);
                assertThat(storedTrade.isCommitted()).isTrue();
                assertThat(storedTrade.getEventQueue()).singleElement()
                        .isInstanceOf(bisq.trade.mu_sig.messages.network.SetupTradeMessage_C.class);
                assertThat(heldCause(fixture.service, storedTrade)).isEmpty();
                partialSignaturesAnswer.countDown();
                initialized.get(5, SECONDS);
            } finally {
                partialSignaturesAnswer.countDown();
            }
            awaitCondition(() -> storedTrade.getTradeState()
                    == MuSigTradeState.MAKER_CREATED_PARTIAL_SIGNATURES_AND_SIGNED_DEPOSIT_TX);
        }
    }

    private static Optional<MuSigHeldPeerMessageCause> heldCause(MuSigTradeService service, MuSigTrade trade) {
        return service.findHeldPeerMessages(trade).map(MuSigHeldPeerMessages::cause);
    }

    // A copy of a message whose step is in flight when a halt begins is dropped, not held: the first copy keeps its
    // place, and when it fails with a kept outcome, its record and its retry
    @Test
    void aCopyOfAMessageWhoseStepRunsWhenAHaltBeginsIsDroppedAndTheFirstKeepsItsRecord() throws Exception {
        try (MediationFixture fixture = new MediationFixture(
                createMediatedTrade(false, MuSigTradeState.DEPOSIT_TX_CONFIRMED), true)) {
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));
            fixture.service.onMessage(messageE(fixture.trade, "message-e-1", 2));
            StreamObserver<SwapTxSignatureResponse> inFlight = fixture.rpc.swapSigning.get(5, SECONDS);
            fixture.service.getAlertService().getAuthorizedAlertDataSet().add(haltOfTrading());

            // The task of the first copy waits for its daemon call, so the wait for all tasks would not end. The log
            // line of the gate's decision on the second copy shows that its task ran while the first is in flight
            String secondCopy = "the PaymentInitiatedMessage_E of trade " + fixture.trade.getId();
            Logger logger = (Logger) LoggerFactory.getLogger(MuSigProtocol.class);
            ListAppender<ILoggingEvent> appender = new ListAppender<>();
            appender.start();
            logger.addAppender(appender);
            try {
                fixture.service.onMessage(messageE(fixture.trade, "message-e-2", 3));
                awaitCondition(() -> loggedEvents(appender).stream()
                        .anyMatch(event -> event.getFormattedMessage().contains(secondCopy)));
            } finally {
                logger.detachAppender(appender);
            }
            assertThat(loggedEvents(appender)).map(ILoggingEvent::getFormattedMessage)
                    .filteredOn(message -> message.contains(secondCopy))
                    .containsExactly("We drop " + secondCopy + ", as one of its type runs or waits.");
            assertThat(fixture.trade.getEventQueue()).isEmpty();

            inFlight.onError(MusigdTestFailures.failure(Status.Code.UNAVAILABLE,
                    Reason.REASON_DAEMON_NOT_READY, Outcome.OUTCOME_NOT_APPLIED_RETRYABLE));
            awaitCondition(() -> fixture.trade.findDaemonProblem().isPresent());
            // The record comes before the Fsm keeps the event, in one hold of the monitor which this thread does not
            // take, so the end of the task of the first copy is awaited
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));

            assertThat(fixture.trade.findDaemonProblem().orElseThrow().getStep())
                    .isEqualTo(PaymentInitiatedMessage_E.class.getSimpleName());
            assertThat(fixture.trade.getEventQueue()).singleElement().satisfies(kept ->
                    assertThat(((PaymentInitiatedMessage_E) kept).getId()).isEqualTo("message-e-1"));
        }
    }

    // deposit-confirmation.md: a peer message without a daemon step moves no state under a halt either. The taker's
    // early account data waits, and the taker's own confirmation, a chain fact, stores it with the late handler
    @Test
    void aRestrictedTakerBeforeItsConfirmationHoldsTheMakersAccountDataAndStoresItAtItsConfirmation()
            throws Exception {
        MuSigTrade trade = takersTradeWithoutTheMakersAccountData(true,
                MuSigTradeState.TAKER_SIGNED_AND_PUBLISHED_DEPOSIT_TX);
        try (MediationFixture fixture = new MediationFixture(trade, true)) {
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));
            fixture.service.getAlertService().getAuthorizedAlertDataSet().add(haltOfTrading());

            fixture.service.onMessage(makersAccountPayloadMessage(trade, trade.getPeer().getNetworkId()));
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));

            assertThat(trade.getTradeState()).isEqualTo(MuSigTradeState.TAKER_SIGNED_AND_PUBLISHED_DEPOSIT_TX);
            assertThat(trade.getPeer().getAccountPayload()).isEmpty();
            assertThat(trade.getEventQueue()).singleElement().isInstanceOf(SendAccountPayloadMessage.class);

            MuSigProtocol protocol = fixture.service.findProtocol(trade.getId()).orElseThrow();
            fixture.service.getExecutor().submit(() -> protocol.handle(new DepositTxConfirmedEvent())).get(10, SECONDS);

            assertThat(trade.getTradeState()).isEqualTo(MuSigTradeState.DEPOSIT_TX_CONFIRMED);
            assertThat(trade.getPeer().getAccountPayload()).isPresent();
            assertThat(trade.getEventQueue()).isEmpty();
        }
    }

    // Between the marker and the next state a report is routed to the event of the marker. A restriction drops the
    // report, so nothing is recorded and nothing stays queued
    @Test
    void aReportAtTheMarkerUnderAHaltIsDroppedAndLeavesNothingInTheQueue() throws Exception {
        MuSigTrade trade = makerRestoredFromTheMarkerWrite(makerWaitingForMessageC());
        try (MediationFixture fixture = new MediationFixture(trade, false)) {
            fixture.service.getAlertService().getAuthorizedAlertDataSet().add(haltOfTrading());
            fixture.initialize();
            assertThat(trade.isCommitted()).isTrue();

            fixture.service.onMessage(peersReport(trade));
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));

            assertThat(trade.getPeersErrorMessage()).isNotEqualTo("error");
            assertThat(trade.getEventQueue()).noneMatch(MuSigReportErrorMessage.class::isInstance);
        }
    }

    // The report which runs at the marker as the routed event leaves the queue as well, so it does not run again at
    // each later run of the queue
    @Test
    void aQueuedReportWhichRunsAtTheMarkerLeavesTheQueue() throws Exception {
        MuSigTrade stored = createMediatedTrade(true, MuSigTradeState.MAKER_INITIALIZED_TRADE_AND_CREATED_NONCE_SHARES);
        MuSigTrade trade = withQueuedErrorReportOfPeer(stored);
        try (MediationFixture fixture = new MediationFixture(trade, false)) {
            AuthorizedAlertData halt = haltOfTrading();
            fixture.service.getAlertService().getAuthorizedAlertDataSet().add(halt);
            fixture.initialize();
            fixture.service.persistDepositSigningMarker(trade, MuSigStepGuard.UNGUARDED);
            assertThat(trade.isCommitted()).isTrue();
            assertThat(trade.getEventQueue()).hasSize(1);

            fixture.service.getAlertService().getAuthorizedAlertDataSet().remove(halt);

            awaitCondition(() -> "error".equals(trade.getPeersErrorMessage()));
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));
            assertThat(trade.getEventQueue()).isEmpty();
        }
    }

    // trade-restrictions.md rule 1a: a settlement message of the peer under a restriction fires no automatic step of
    // the protocol. A taker restored in TAKER_SIGNED_DEPOSIT_TX under a halt has not published its DepositTx, as the
    // start fires no automatic step under a restriction; the peer's message must not start the publish either. The
    // lift publishes
    @Test
    void aSettlementMessageUnderAHaltStartsNoPublishOfTheDepositTx() throws Exception {
        MuSigTrade trade = takerWithSignedDepositTx(System.currentTimeMillis());
        try (MediationFixture fixture = new MediationFixture(trade, false)) {
            fixture.rpc.tradeStatus.set(TradeStatus.newBuilder().setStatus("live").setState("Deposit")
                    .setDepositDeadline(800_144).build());
            AuthorizedAlertData halt = haltOfTrading();
            fixture.service.getAlertService().getAuthorizedAlertDataSet().add(halt);
            fixture.initialize();
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));
            assertThat(fixture.rpc.publishDepositTxCalls).hasValue(0);

            fixture.service.onMessage(createRejectionMessage(trade));
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));

            assertThat(fixture.rpc.publishDepositTxCalls).hasValue(0);
            // The protocol took the message: held, as no transition of the state takes it
            assertThat(trade.getEventQueue()).singleElement().isInstanceOf(MuSigMediationResultRejectionMessage.class);

            fixture.service.getAlertService().getAuthorizedAlertDataSet().remove(halt);

            // The published state and the end of the trade tasks show that the lift has run its steps, so a second
            // publish would be counted
            awaitCondition(() -> trade.getTradeState() == MuSigTradeState.TAKER_SIGNED_AND_PUBLISHED_DEPOSIT_TX);
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));
            assertThat(fixture.rpc.publishDepositTxCalls).hasValue(1);
        }
    }

    // The two settlement messages only store, so a restriction applies them; the finalization, which broadcasts,
    // waits for the lift. A PSBT which waits in memory for the mediation context is stored when the mediator's result
    // arrives under the halt, and the stored form keeps it for a restart
    @Test
    void aPsbtWhichArrivesUnderAHaltBeforeTheResultIsStoredAndFinalizesAtTheLift() throws Exception {
        MuSigTrade trade = createMediatedTrade(true, MuSigTradeState.CUSTOM_PAYOUT_SIGNED);
        MuSigMediationStateChangeMessage result = createMediationMessage(trade, MediationCaseState.CLOSED);
        MuSigCustomPayoutPsbtMessage psbt = createPsbtMessage(trade);
        trade.getMyself().setMyCustomPayoutPsbt(new CustomPayoutPsbt(MuSigTestPsbts.psbt(), CUSTOM_PAYOUT_TX_ID,
                119_900, 79_900));
        bisq.trade.protobuf.Trade.Builder builder = trade.toProto(false).toBuilder();
        builder.getMuSigTradeBuilder().getTradeDisputeBuilder()
                .setDisputeState(MuSigDisputeState.MEDIATION_OPEN.toProtoEnum())
                .clearMuSigMediationResult().clearMediationResultSignature();
        trade = MuSigTrade.fromProto(builder.build());
        try (MediationFixture fixture = new MediationFixture(trade, true)) {
            fixture.addChannel();
            AuthorizedAlertData halt = haltOfTrading();
            fixture.service.getAlertService().getAuthorizedAlertDataSet().add(halt);
            fixture.service.onMessage(psbt);
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));
            assertThat(fixture.trade.getPeer().getCustomPayoutData()).isEmpty();

            fixture.service.onMessage(result);
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));

            assertThat(fixture.trade.getPeer().getCustomPayoutData()).as("stored under the halt").isPresent();
            assertThat(fixture.rpc.closing).as("the finalization waits for the lift").isNotDone();
            assertThat(MuSigTrade.fromProto(fixture.trade.toProto(false)).getPeer().getCustomPayoutData()).isPresent();

            fixture.service.getAlertService().getAuthorizedAlertDataSet().remove(halt);
            assertThat(fixture.rpc.closing.get(5, SECONDS)).as("the lift finalizes").isNotNull();
        }
    }

    @Test
    void aPsbtWhichArrivesUnderAHaltWithTheResultIsStoredAndFinalizesAtTheLift() throws Exception {
        MuSigTrade trade = createMediatedTrade(true, MuSigTradeState.CUSTOM_PAYOUT_SIGNED);
        trade.getMyself().setMyCustomPayoutPsbt(new CustomPayoutPsbt(MuSigTestPsbts.psbt(), CUSTOM_PAYOUT_TX_ID,
                119_900, 79_900));
        try (MediationFixture fixture = new MediationFixture(trade, true)) {
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));
            AuthorizedAlertData halt = haltOfTrading();
            fixture.service.getAlertService().getAuthorizedAlertDataSet().add(halt);

            fixture.service.onMessage(createPsbtMessage(trade));
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));

            assertThat(trade.getPeer().getCustomPayoutData()).isPresent();
            assertThat(trade.getEventQueue()).isEmpty();
            assertThat(fixture.rpc.closing).isNotDone();

            fixture.service.getAlertService().getAuthorizedAlertDataSet().remove(halt);
            assertThat(fixture.rpc.closing.get(5, SECONDS)).isNotNull();
        }
    }

    @Test
    void aRejectionWhichArrivesUnderAHaltIsStored() throws Exception {
        try (MediationFixture fixture = new MediationFixture(true)) {
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));
            fixture.service.getAlertService().getAuthorizedAlertDataSet().add(haltOfTrading());

            fixture.service.onMessage(createRejectionMessage(fixture.trade));
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));

            assertThat(fixture.trade.getPeer().isMediationResultRejected()).isTrue();
            assertThat(fixture.trade.getEventQueue()).isEmpty();
        }
    }

    // The loss of one PSBT heals: the first signer whose PSBT the restricted peer did not get receives the PSBT of the
    // peer, which accepts after the lift, and finalizes
    @Test
    void theFirstSignerWhosePsbtWasLostFinalizesWithThePeersPsbt() throws Exception {
        MuSigTrade trade = createMediatedTrade(true, MuSigTradeState.CUSTOM_PAYOUT_SIGNED);
        trade.getMyself().setMyCustomPayoutPsbt(new CustomPayoutPsbt(MuSigTestPsbts.psbt(), CUSTOM_PAYOUT_TX_ID,
                119_900, 79_900));
        try (MediationFixture fixture = new MediationFixture(trade, true)) {
            fixture.service.awaitTradeTasks(Duration.ofSeconds(5));
            fixture.service.onMessage(createPsbtMessage(trade));
            assertThat(fixture.rpc.closing.get(5, SECONDS)).isNotNull();
        }
    }

    // The receiver of each held message, in the state in which the message has its step
    private static MuSigTrade receiverOf(String messageName) throws Exception {
        return switch (messageName) {
            case "E" -> createMediatedTrade(false, MuSigTradeState.DEPOSIT_TX_CONFIRMED);
            case "F" -> createMediatedTrade(true, MuSigTradeState.BUYER_INITIATED_PAYMENT);
            case "G" -> createMediatedTrade(false, MuSigTradeState.SELLER_CONFIRMED_PAYMENT_RECEIPT);
            default -> {
                MuSigTrade created = MuSigTestTrades.createTradeWithAccountData(100_000, 0.25, Direction.SELL, true);
                MuSigTrade trade = MuSigTrade.fromProto(created.toProto(false).toBuilder()
                        .setState(MuSigTradeState.MAKER_CREATED_PARTIAL_SIGNATURES_AND_SIGNED_DEPOSIT_TX.name())
                        .build());
                trade.setProtocolVersion(MuSigProtocol.VERSION);
                trade.getMyself().setAccountPayload(MuSigTestTrades.MAKERS_ACCOUNT);
                trade.setDepositTxId(EXPLORER_DEPOSIT_TX_ID);
                yield trade;
            }
        };
    }

    private static TradeMessage heldMessage(String messageName, MuSigTrade trade) throws Exception {
        NetworkId sender = trade.getPeer().getNetworkId();
        NetworkId receiver = trade.getMyself().getNetworkId();
        return switch (messageName) {
            case "E" -> messageE(trade, "message-e", 2);
            case "F" -> new PaymentReceivedMessage_F("message-f", trade.getId(), MuSigProtocol.VERSION, sender,
                    receiver, swapTxSignatureWithShare(7));
            case "G" -> new CooperativeClosureMessage_G("message-g", trade.getId(), MuSigProtocol.VERSION, sender,
                    receiver, new ByteArray(MuSigTestKeys.scalar(5)));
            default -> takersDepositMessage(trade, "deposit-message");
        };
    }

    private static PaymentInitiatedMessage_E messageE(MuSigTrade trade, String messageId, int share) {
        return new PaymentInitiatedMessage_E(messageId, trade.getId(), MuSigProtocol.VERSION,
                trade.getPeer().getNetworkId(), trade.getMyself().getNetworkId(), MuSigTestKeys.scalar(share));
    }

    private static SwapTxSignature swapTxSignatureWithShare(int value) {
        try {
            return SwapTxSignature.fromProto(bisq.trade.protobuf.SwapTxSignature.newBuilder()
                    .setPeerOutputPrvKeyShare(ByteString.copyFrom(MuSigTestKeys.scalar(value)))
                    .build());
        } catch (bisq.common.proto.UnresolvableProtobufException e) {
            throw new IllegalStateException(e);
        }
    }

    // E: the seller's SignSwapTx. F and G: the CloseTrade of the receiver. The deposit message: the maker's next state
    private static boolean stepRan(MediationFixture fixture, String messageName) {
        return switch (messageName) {
            case "E" -> fixture.rpc.swapSigning.isDone();
            case "F", "G" -> fixture.rpc.closeTradeCalls.get() > 0;
            default -> fixture.trade.getTradeState() == MuSigTradeState.MAKER_RECEIVED_ACCOUNT_PAYLOAD_AND_DEPOSIT_TX;
        };
    }

    private static AuthorizedAlertData restriction(String restrictionName) {
        return restrictionName.equals("halt") ? haltOfTrading() : minimumVersionForTrading();
    }

    private static final class MediationFixture implements AutoCloseable {
        private final PendingRpcService rpc = new PendingRpcService();
        private final Server server;
        private final ExecutorService caller = Executors.newSingleThreadExecutor();
        private final MuSigTradeService service;
        private final MuSigTrade trade;
        private final NetworkService networkService;
        private final MuSigOpenTradeChannelService channelService;
        private final Persistence<MuSigTradeStore> persistence;
        // The clock of the setup expiry and of the admission dates; it stands still unless a test moves it
        private final AtomicLong clock = new AtomicLong(System.currentTimeMillis());
        // The monotonic clock of the status reads of an acceptance in doubt; it stands still unless a test moves it
        private final AtomicLong nanos = new AtomicLong();
        private final AtomicBoolean isServiceShutDown = new AtomicBoolean();

        private MediationFixture(boolean isBuyer) throws Exception {
            this(isBuyer, isBuyer ? MuSigTradeState.DEPOSIT_TX_CONFIRMED
                    : MuSigTradeState.SELLER_RECEIVED_INITIATED_PAYMENT_MESSAGE);
        }

        private MediationFixture(boolean isBuyer, MuSigTradeState initialState) throws Exception {
            this(createMediatedTrade(isBuyer, initialState), true);
        }

        private MediationFixture(MuSigTrade trade, boolean initialize) throws Exception {
            this(trade, initialize, true);
        }

        // daemonReported: musigd answered GetInfo before the service starts, as MuSigService ensures
        // What musigd's GetInfo reports as tradesAllowed
        private final AtomicBoolean daemonTradesAllowed = new AtomicBoolean(true);
        // What musigd's GetInfo reports as its network
        private final AtomicReference<Network> daemonNetwork = new AtomicReference<>(Network.NETWORK_REGTEST);
        private final BannedUserService bannedUserService = mock(BannedUserService.class);
        private final ObservableSet<BannedUserProfileData> bannedUserProfileDataSet = new ObservableSet<>();
        // The user's setting of the days after which the account data of a finished trade is removed
        // A spy, so that a test can call the trade service's observer itself
        private final Observable<Integer> numDaysAfterRedactingTradeData = spy(new Observable<>(90));
        // The runs which a change of the setting scheduled; runSettingChangeRuns runs them as their scheduler would
        private final List<ScheduledRun> settingChangeRuns = new CopyOnWriteArrayList<>();

        private MediationFixture(MuSigTrade trade, boolean initialize, boolean daemonReported) throws Exception {
            this(trade, initialize, daemonReported, true);
        }

        // walletReported: the application passed a synced wallet, as DesktopApplicationService does
        private MediationFixture(MuSigTrade trade,
                                 boolean initialize,
                                 boolean daemonReported,
                                 boolean walletReported) throws Exception {
            this(trade, initialize, daemonReported, walletReported, mockedPersistence());
        }

        // Not initialized, with its store in a file
        private MediationFixture(MuSigTrade trade, TradeStoreFile storeFile) throws Exception {
            this(trade, false, true, true, storeFile.persistence);
            storeFile.service = service;
        }

        private MediationFixture(MuSigTrade trade,
                                 boolean initialize,
                                 boolean daemonReported,
                                 boolean walletReported,
                                 Persistence<MuSigTradeStore> persistence) throws Exception {
            this.trade = trade;
            rpc.ofBuyer = trade.isBuyer();
            server = Grpc.newServerBuilderForPort(0, InsecureServerCredentials.create()).addService(rpc)
                    .addService(TestMusigdCookie.daemon(daemonTradesAllowed::get, daemonNetwork::get)).build().start();
            networkService = mock(NetworkService.class);
            when(networkService.getConfidentialMessageServices()).thenReturn(Set.of());
            when(networkService.confidentialSend(any(), any(), any()))
                    .thenReturn(CompletableFuture.completedFuture(new SendMessageResult()));
            channelService = mock(MuSigOpenTradeChannelService.class);
            when(channelService.getChannels()).thenReturn(new ObservableSet<>());
            when(channelService.findChannelByTradeId(any())).thenReturn(Optional.empty());
            ChatService chatService = mock(ChatService.class);
            when(chatService.getMuSigOpenTradeChannelService()).thenReturn(channelService);
            UserService userService = mock(UserService.class);
            when(userService.getBannedUserService()).thenReturn(bannedUserService);
            when(bannedUserService.getBannedUserProfileDataSet()).thenReturn(bannedUserProfileDataSet);
            // As BannedUserService reads the set, so that a test which changes the set changes the answer
            when(bannedUserService.isUserProfileBanned(any(NetworkId.class))).thenAnswer(invocation ->
                    bannedUserProfileDataSet.stream().anyMatch(ban -> ban.getUserProfile().getId()
                            .equals(invocation.<NetworkId>getArgument(0).getId())));
            UserProfileService userProfileService = mock(UserProfileService.class);
            when(userService.getUserProfileService()).thenReturn(userProfileService);
            when(userProfileService.findUserProfile(trade.getMyIdentity().getId()))
                    .thenReturn(Optional.of(createUserProfile(trade.getMyself().getNetworkId(), "trader")));
            when(userProfileService.findUserProfile(trade.getPeer().getNetworkId().getId()))
                    .thenReturn(Optional.of(createUserProfile(trade.getPeer().getNetworkId(), "peer")));
            AlertService alertService = mock(AlertService.class);
            when(alertService.getAuthorizedAlertDataSet()).thenReturn(new ObservableSet<>());
            BondedRolesService bondedRolesService = mock(BondedRolesService.class);
            when(bondedRolesService.getAlertService()).thenReturn(alertService);
            // The mediator of the trade holds its authorized role, so that its early messages are kept
            AuthorizedBondedRolesService authorizedBondedRolesService = mock(AuthorizedBondedRolesService.class);
            when(bondedRolesService.getAuthorizedBondedRolesService()).thenReturn(authorizedBondedRolesService);
            when(authorizedBondedRolesService.getAuthorizedBondedRoleStream(true)).thenAnswer(invocation ->
                    trade.getContract().getMediator().stream().map(mediator -> {
                        AuthorizedBondedRole role = mock(AuthorizedBondedRole.class);
                        when(role.getBondedRoleType()).thenReturn(BondedRoleType.MEDIATOR);
                        when(role.getProfileId()).thenReturn(mediator.getId());
                        return role;
                    }));
            SettingsService settingsService = mock(SettingsService.class);
            when(settingsService.getNumDaysAfterRedactingTradeData()).thenReturn(numDaysAfterRedactingTradeData);
            when(settingsService.getCloseMyOfferWhenTaken()).thenReturn(new Observable<>(false));
            this.persistence = persistence;
            PersistenceService persistenceService = mock(PersistenceService.class);
            when(persistenceService.getOrCreatePersistence(any(), any(), any(MuSigTradeStore.class)))
                    .thenReturn(persistence);
            ServiceProvider serviceProvider = mock(ServiceProvider.class);
            when(serviceProvider.getNetworkService()).thenReturn(networkService);
            when(serviceProvider.getChatService()).thenReturn(chatService);
            when(serviceProvider.getUserService()).thenReturn(userService);
            when(serviceProvider.getBondedRolesService()).thenReturn(bondedRolesService);
            when(serviceProvider.getSettingsService()).thenReturn(settingsService);
            when(serviceProvider.getPersistenceService()).thenReturn(persistenceService);

            service = new MuSigTradeService(new MuSigTradeService.Config(TestMusigdCookie.forPort(server.getPort())),
                    serviceProvider, AppType.DESKTOP);
            service.setClock(clock::get);
            service.setNanoClock(nanos::get);
            service.setSettingChangeRedactionScheduler((delay, task) -> {
                ScheduledRun run = new ScheduledRun(delay, task, new AtomicBoolean());
                settingChangeRuns.add(run);
                return () -> run.cancelled().set(true);
            });
            // As the application passes it; before the start, so it resumes nothing itself
            if (walletReported) {
                service.onWalletSyncedChanged(true, true);
            }
            when(serviceProvider.getMuSigTradeService()).thenReturn(service);
            service.getPersistableStore().addTrade(trade);
            if (daemonReported) {
                reportDaemon();
            }
            if (initialize) {
                initialize();
                // The resume of the stored trade compared it with the daemon's status; the tests count their own calls
                rpc.tradeStatusCalls.set(0);
            }
        }

        @SuppressWarnings("unchecked")
        private static Persistence<MuSigTradeStore> mockedPersistence() {
            Persistence<MuSigTradeStore> persistence = mock(Persistence.class);
            when(persistence.persistAsync(any())).thenReturn(CompletableFuture.completedFuture(null));
            return persistence;
        }

        // Starts the service and waits for the resume of the stored trade
        private void initialize() throws Exception {
            service.initialize().get(5, SECONDS);
            service.awaitTradeTasks(Duration.ofSeconds(5));
        }

        // Runs the sweep of expired setups as its scheduler would, and waits for the lane tasks which it submitted
        private Set<String> sweepExpiredSetups() throws Exception {
            Set<String> submitted = service.sweepExpiredSetups();
            service.awaitTradeTasks(Duration.ofSeconds(5));
            return submitted;
        }

        private void verifyOneReportToThePeer(TradeProtocolFailure failure) {
            ArgumentCaptor<MuSigReportErrorMessage> report = ArgumentCaptor.forClass(MuSigReportErrorMessage.class);
            verify(networkService, times(1)).confidentialSend(report.capture(), any(), any());
            assertThat(report.getValue().getTradeId()).isEqualTo(trade.getId());
            assertThat(report.getValue().getTradeProtocolFailure()).isEqualTo(failure);
        }

        private MuSigProtocol protocol() {
            return service.getTradeProtocolById().get(trade.getId());
        }

        private void reportDaemon() throws InterruptedException {
            service.getMuSigDaemonInfoProvider().start();
            awaitCondition(() -> service.getMuSigDaemonInfoProvider().findDaemonInfo().isPresent());
        }

        // Records the problem as a failed step would, then runs the retry as the scheduler would
        private void runKeptStep(MuSigDaemonProblem problem) throws Exception {
            MuSigProtocol protocol = service.getTradeProtocolById().get(trade.getId());
            synchronized (protocol) {
                trade.setDaemonProblem(problem);
            }
            service.getExecutor().submit(() -> service.runKeptStep(protocol)).get(10, SECONDS);
        }

        private void enableConcurrentProcessing(int workers) {
            // Isolate locking from the production pool's usual single-worker queueing behavior.
            ((ThreadPoolExecutor) service.getExecutor()).setCorePoolSize(workers);
        }

        private void finishProcessing() throws InterruptedException {
            // After the last input/RPC response, drain all workers before checking no-op outcomes.
            service.getExecutor().shutdown();
            assertThat(service.getExecutor().awaitTermination(5, SECONDS)).isTrue();
        }

        private void addChannel() {
            NetworkId networkId = trade.getMyself().getNetworkId();
            UserProfile profile = createUserProfile(networkId, "trader");
            // User-name rendering uses the application's UserProfileService singleton.
            UserIdentity userIdentity = mock(UserIdentity.class);
            when(userIdentity.getId()).thenReturn(profile.getId());
            when(userIdentity.getUserName()).thenReturn("trader");
            MuSigOpenTradeChannel channel = MuSigOpenTradeChannel.create(trade.getId(), userIdentity, Set.of(profile),
                    trade.getContract().getMediator(), trade.getContract().getArbitrator(), MuSigDisputeAgentType.MEDIATOR);
            when(channelService.findChannelByTradeId(trade.getId())).thenReturn(Optional.of(channel));
            channelService.getChannels().add(channel);
        }

        // Once, as a test can shut the service down itself
        private void shutdownService() throws Exception {
            if (isServiceShutDown.compareAndSet(false, true)) {
                service.shutdown().get(5, SECONDS);
            }
        }

        @Override
        public void close() throws Exception {
            service.getMuSigDaemonInfoProvider().stop();
            server.shutdownNow();
            shutdownService();
            caller.shutdownNow();
            server.awaitTermination(5, SECONDS);
        }
    }

    // The trade store in a real file. A test can answer the writes itself, as a failing or a stuck disk does
    private static final class TradeStoreFile implements AutoCloseable {
        private final Persistence<MuSigTradeStore> persistence;
        private final AtomicReference<Supplier<CompletableFuture<Void>>> disk = new AtomicReference<>();
        // The writes answered by the test whose end a step waits for
        private final AtomicInteger answeredCompletedWrites = new AtomicInteger();
        private final CompletableFuture<Void> heldWrite = new CompletableFuture<>();
        private volatile boolean holdsWritesOfTheClient;
        private MuSigTradeService service;

        private TradeStoreFile(Path dir) {
            persistence = spy(open(dir));
            doAnswer(invocation -> {
                Supplier<CompletableFuture<Void>> answer = disk.get();
                if (answer == null || (holdsWritesOfTheClient && isOrderedWrite())) {
                    return invocation.callRealMethod();
                }
                if (isOrderedWrite()) {
                    answeredCompletedWrites.incrementAndGet();
                }
                return answer.get();
            }).when(persistence).persistAsync(any());
        }

        private static Persistence<MuSigTradeStore> open(Path dir) {
            // As PersistenceService does it for the store of a service
            PersistableStoreResolver.addResolver(new MuSigTradeStore());
            return new Persistence<>(dir, "MuSigTradeStore", MaxBackupSize.ZERO, new RestoreService());
        }

        // The client has a second kind of write, which no step waits for
        private static boolean isOrderedWrite() {
            return StackWalker.getInstance().walk(frames ->
                    frames.anyMatch(frame -> frame.getMethodName().equals("persistOrdered")));
        }

        private void failWrites() {
            failWrites(new IllegalStateException("disk full"));
        }

        private void failWrites(Throwable failure) {
            disk.set(() -> CompletableFuture.failedFuture(failure));
        }

        private void holdWrites() {
            disk.set(() -> heldWrite);
        }

        // Only a write whose end a step waits for reaches the file
        private void holdWritesOfTheClient() {
            holdsWritesOfTheClient = true;
            holdWrites();
        }

        private void restoreDisk() {
            disk.set(null);
            heldWrite.complete(null);
        }

        // What a kill of the process leaves: a completed rename is visible to the next process
        private void copyTo(Path dir) {
            try {
                Files.createDirectories(dir);
                Files.copy(persistence.getStorePath(), dir.resolve(persistence.getStorePath().getFileName()));
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }

        private static MuSigTrade readTrade(Path dir, String tradeId) {
            MuSigTradeStore store = open(dir).read().orElseThrow();
            return Optional.ofNullable(store.getTradeById().get(tradeId)).orElseThrow();
        }

        // No write touches the directory anymore, so that it can be deleted
        @Override
        public void close() throws Exception {
            restoreDisk();
            awaitNoWritePending(service);
            // Runs on the persistence thread, so it follows the submitted writes
            persistence.pruneBackups().get(10, SECONDS);
        }
    }

    private static MuSigTrade createMediatedTrade(boolean isBuyer, MuSigTradeState state) throws Exception {
        return createMediatedTrade(isBuyer, state, Optional.empty());
    }

    private static MuSigTrade createMediatedTrade(boolean isBuyer,
                                                MuSigTradeState state,
                                                Optional<UserProfile> arbitrator) throws Exception {
        return createMediatedTrade(isBuyer, state, arbitrator, System.currentTimeMillis());
    }

    private static MuSigTrade createMediatedTrade(boolean isBuyer,
                                                MuSigTradeState state,
                                                Optional<UserProfile> arbitrator,
                                                long takeOfferDate) throws Exception {
        return createMediatedTrade(isBuyer, false, state, arbitrator, takeOfferDate);
    }

    private static MuSigTrade createMediatedTrade(boolean isBuyer,
                                                boolean isTaker,
                                                MuSigTradeState state,
                                                Optional<UserProfile> arbitrator,
                                                long takeOfferDate) throws Exception {
        return createMediatedTrade(isBuyer, isTaker, state, arbitrator, takeOfferDate, 1, new byte[32]);
    }

    // With the burningman snapshot which the contract names, for a step which reads the snapshot
    private static MuSigTrade createMediatedTrade(boolean isBuyer,
                                                boolean isTaker,
                                                MuSigTradeState state,
                                                Optional<UserProfile> arbitrator,
                                                long takeOfferDate,
                                                int burningmanSnapshotHeight,
                                                byte[] burningmanSnapshotHash) throws Exception {
        KeyPair keyPair = KeyGeneration.generateDefaultEcKeyPair();
        NetworkId myNetworkId = new NetworkId(new AddressByTransportTypeMap(Map.of(
                TransportType.CLEAR, new ClearnetAddress("127.0.0.1", 9997))),
                new PubKey(keyPair.getPublic(), "my-key"));
        Identity identity = new Identity("my-identity", myNetworkId, new KeyBundle("my-key-bundle", keyPair,
                TorKeyGeneration.generateKeyPair(), I2PKeyGeneration.generateKeyPair()));
        NetworkId peerNetworkId = createNetworkId("peer", 9998);
        KeyPair mediatorKeyPair = KeyGeneration.generateDefaultEcKeyPair();
        NetworkId mediatorNetworkId = new NetworkId(new AddressByTransportTypeMap(Map.of(
                TransportType.CLEAR, new ClearnetAddress("127.0.0.1", 9996))),
                new PubKey(mediatorKeyPair.getPublic(), "mediator-key"));
        ProofOfWork proofOfWork = new ProofOfWork(mediatorNetworkId.getPubKey().getHash(), 0, null, 1.0, new byte[72], 0);
        UserProfile mediator = new UserProfile(1, "mediator", proofOfWork, 0, mediatorNetworkId, "", "", "1.0.0");
        Market market = new Market("BTC", "EUR", "Bitcoin", "Euro");
        FiatPaymentMethod paymentMethod = FiatPaymentMethod.fromPaymentRail(FiatPaymentRail.NATIONAL_BANK);
        MarketPriceSpec priceSpec = new MarketPriceSpec();
        NetworkId makerNetworkId = isTaker ? peerNetworkId : myNetworkId;
        NetworkId takerNetworkId = isTaker ? myNetworkId : peerNetworkId;
        MuSigOffer offer = new MuSigOffer("mediation-service-test-offer", makerNetworkId,
                isBuyer != isTaker ? Direction.BUY : Direction.SELL, market, new BaseSideFixedAmountSpec(100_000), priceSpec,
                List.of(paymentMethod), List.of(new CollateralOption(0.25, 0.25)), MuSigProtocol.VERSION);
        MuSigContract contract = new MuSigContract(takeOfferDate, offer, takerNetworkId, 100_000, 3_500_000,
                PaymentMethodSpecUtil.createPaymentMethodSpec(paymentMethod, market.getQuoteCurrencyCode()),
                new byte[20], Optional.of(mediator), arbitrator, priceSpec, 0,
                burningmanSnapshotHeight,
                burningmanSnapshotHash);
        MuSigTrade initialTrade = new MuSigTrade(contract, isBuyer, isTaker, identity, offer, takerNetworkId,
                makerNetworkId);
        MuSigTrade trade = MuSigTrade.fromProto(initialTrade.toProto(false).toBuilder().setState(state.name()).build());
        trade.setProtocolVersion(MuSigProtocol.VERSION);
        // The peer's account data, as the payment states of these tests have it (deposit-confirmation.md rule 9)
        trade.getPeer().setAccountPayload(new NationalBankAccountPayload("peer-account", "DE", "EUR",
                Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty(), "DE902",
                Optional.empty(), Optional.empty()));
        // Both traders signed the contract before the commit point; a dispute request carries both signatures
        byte[] contractHash = ContractService.getContractHash(trade.getContract());
        trade.getMyself().getContractSignatureData().set(new ContractSignatureData(contractHash,
                SignatureUtil.sign(contractHash, keyPair.getPrivate()), keyPair.getPublic()));
        KeyPair peerKeyPair = KeyGeneration.generateDefaultEcKeyPair();
        trade.getPeer().getContractSignatureData().set(new ContractSignatureData(contractHash,
                SignatureUtil.sign(contractHash, peerKeyPair.getPrivate()), peerKeyPair.getPublic()));
        MuSigMediationResult result = new MuSigMediationResult(ContractService.getContractHash(trade.getContract()),
                MediationResultReason.OTHER, MediationPayoutDistributionType.CUSTOM_PAYOUT,
                // The deposits are at the 50,000 sat floor, so the pot is 200,000 sat.
                Optional.of(120_000L), Optional.of(80_000L), Optional.empty(), Optional.empty());
        trade.getTradeDispute().setMuSigMediationResult(result);
        trade.getTradeDispute().setMediationResultSignature(
                MuSigMediationResultService.signMediationResult(result, mediatorKeyPair));
        trade.getTradeDispute().setDisputeState(MuSigDisputeState.MEDIATION_CLOSED);
        return trade;
    }

    private static final byte[] DEPOSIT_TX_ID_BYTES = new byte[32];
    // The hex of block explorers is the reverse of the bytes in the tx encoding order
    private static final String EXPLORER_DEPOSIT_TX_ID =
            "1f1e1d1c1b1a191817161514131211100f0e0d0c0b0a09080706050403020100";

    static {
        for (int i = 0; i < 32; i++) {
            DEPOSIT_TX_ID_BYTES[i] = (byte) i;
        }
    }

    private static TradeChainStatus chainStatus(byte[] txId, int confirmations) {
        return TradeChainStatus.newBuilder()
                .setDepositTxId(com.google.protobuf.ByteString.copyFrom(txId))
                .setDepositConfirmations(confirmations)
                .setTipHeight(800_000)
                .build();
    }

    // A chain snapshot of this run, as the stream delivers it, with its status check done
    private static void deliverSnapshot(MediationFixture fixture, int tipHeight) throws Exception {
        fixture.service.awaitTradeTasks(Duration.ofSeconds(5));
        fixture.service.onDepositTxStatus(fixture.trade, new MuSigDepositTxTracker(true),
                new MuSigDepositTxStatus(EXPLORER_DEPOSIT_TX_ID, 3, tipHeight));
        fixture.service.awaitTradeTasks(Duration.ofSeconds(5));
    }

    private static void awaitCondition(java.util.function.BooleanSupplier condition) throws InterruptedException {
        awaitCondition(condition, Duration.ofSeconds(5));
    }

    private static void awaitCondition(java.util.function.BooleanSupplier condition, Duration timeout)
            throws InterruptedException {
        long end = System.nanoTime() + timeout.toNanos();
        while (!condition.getAsBoolean()) {
            assertThat(System.nanoTime()).as("condition within " + timeout).isLessThan(end);
            Thread.sleep(10);
        }
    }

    private static final class PendingRpcService extends MusigGrpc.MusigImplBase {
        // A tx without witness: version, one input (outpoint, empty script, sequence), one output, lock time
        private static final byte[] WARNING_TX = minimalTx();

        private static byte[] minimalTx() {
            byte[] tx = new byte[4 + 1 + 36 + 1 + 4 + 1 + 8 + 1 + 4];
            tx[0] = 2;
            tx[4] = 1;
            tx[5] = 1;
            tx[4 + 1 + 36 + 1 + 4] = 1;
            return tx;
        }
        private final AtomicInteger publishWarningTxCalls = new AtomicInteger();

        @Override
        public void publishWarningTx(PublishWarningTxRequest request,
                                     StreamObserver<PublishWarningTxResponse> responseObserver) {
            publishWarningTxCalls.incrementAndGet();
            responseObserver.onNext(PublishWarningTxResponse.newBuilder()
                    .setWarningTx(ByteString.copyFrom(WARNING_TX))
                    .build());
            responseObserver.onCompleted();
        }

        private final CompletableFuture<StreamObserver<TradeChainStatus>> chainStatus = new CompletableFuture<>();

        @Override
        public void subscribeTradeChainStatus(SubscribeTradeChainStatusRequest request,
                                              StreamObserver<TradeChainStatus> responseObserver) {
            chainStatus.complete(responseObserver);
        }

        private final CompletableFuture<StreamObserver<bisq.trade.protobuf.CustomPayoutPsbt>> signing = new CompletableFuture<>();
        private final CompletableFuture<StreamObserver<CustomCloseTradeResponse>> closing = new CompletableFuture<>();
        private final CompletableFuture<StreamObserver<SwapTxSignatureResponse>> swapSigning = new CompletableFuture<>();
        // The first SignSwapTx request
        private final AtomicReference<SwapTxSignatureRequest> swapSigningRequest = new AtomicReference<>();
        private final AtomicInteger signingCalls = new AtomicInteger();
        private final AtomicInteger closingCalls = new AtomicInteger();
        // A TradeStatus or a StatusRuntimeException
        private final AtomicReference<Object> tradeStatus = new AtomicReference<>();
        private final AtomicInteger tradeStatusCalls = new AtomicInteger();

        // Runs before the answer, as a step of the trade which commits while the call waits
        private final AtomicReference<Runnable> beforeTradeStatusAnswer = new AtomicReference<>(() -> {
        });

        @Override
        public void getTradeStatus(GetTradeStatusRequest request, StreamObserver<TradeStatus> responseObserver) {
            tradeStatusCalls.incrementAndGet();
            beforeTradeStatusAnswer.get().run();
            Object answer = tradeStatus.get();
            if (answer == null) {
                responseObserver.onError(Status.UNAVAILABLE.asRuntimeException());
            } else if (answer instanceof TradeStatus status) {
                responseObserver.onNext(status);
                responseObserver.onCompleted();
            } else {
                responseObserver.onError((StatusRuntimeException) answer);
            }
        }

        private final AtomicInteger previewCalls = new AtomicInteger();
        // A refusal for every PreviewCustomPayoutTx, or null to answer
        private final AtomicReference<StatusRuntimeException> previewRefusal = new AtomicReference<>();

        // ADR-0006 A1: the preview of the payout which completeSigning signs
        @Override
        public void previewCustomPayoutTx(CustomPayoutPsbtRequest request,
                                          StreamObserver<CustomPayoutPreview> responseObserver) {
            previewCalls.incrementAndGet();
            if (previewRefusal.get() != null) {
                responseObserver.onError(previewRefusal.get());
                return;
            }
            responseObserver.onNext(CustomPayoutPreview.newBuilder()
                    .setTxId(CUSTOM_PAYOUT_TX_ID)
                    .setBuyersPayoutAmountIncludingFee(119_900)
                    .setSellersPayoutAmountIncludingFee(79_900)
                    .setFee(200)
                    .build());
            responseObserver.onCompleted();
        }

        // The call of the latest SignCustomPayoutTx; signing keeps the first one
        private final AtomicReference<StreamObserver<bisq.trade.protobuf.CustomPayoutPsbt>> latestSigning =
                new AtomicReference<>();

        @Override
        public void signCustomPayoutTx(CustomPayoutPsbtRequest request,
                                       StreamObserver<bisq.trade.protobuf.CustomPayoutPsbt> responseObserver) {
            latestSigning.set(responseObserver);
            signingCalls.incrementAndGet();
            signing.complete(responseObserver);
        }

        // The keyless CloseTrade of the seller's forced close: musigd answers with the stored Swap Tx
        private final AtomicInteger closeTradeCalls = new AtomicInteger();
        // A refusal for every CloseTrade, or null to answer
        private final AtomicReference<StatusRuntimeException> closeTradeRefusal = new AtomicReference<>();
        private final List<ByteString> closeTradeKeyShares = new CopyOnWriteArrayList<>();
        // Holds the answer of the CloseTrade with its key share, if set
        private final AtomicReference<CloseTradeGate> closeTradeGate = new AtomicReference<>();
        private final AtomicBoolean closeTradeGateTimedOut = new AtomicBoolean();

        @Override
        public void closeTrade(CloseTradeRequest request, StreamObserver<CloseTradeResponse> responseObserver) {
            closeTradeCalls.incrementAndGet();
            closeTradeKeyShares.add(request.getMyOutputPeersPrvKeyShare());
            CloseTradeGate gate = closeTradeGate.get();
            if (gate != null && gate.keyShare().equals(request.getMyOutputPeersPrvKeyShare())) {
                try {
                    if (!gate.answer().await(10, SECONDS)) {
                        closeTradeGateTimedOut.set(true);
                    }
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
            if (closeTradeRefusal.get() != null) {
                responseObserver.onError(closeTradeRefusal.get());
                return;
            }
            responseObserver.onNext(CloseTradeResponse.newBuilder()
                    .setSwapTx(com.google.protobuf.ByteString.copyFrom(new byte[]{1, 2, 3}))
                    .build());
            responseObserver.onCompleted();
        }

        @Override
        public void customCloseTrade(CustomCloseTradeRequest request, StreamObserver<CustomCloseTradeResponse> responseObserver) {
            closingCalls.incrementAndGet();
            closing.complete(responseObserver);
        }

        private final AtomicInteger swapSigningCalls = new AtomicInteger();
        // The response of each SignSwapTx call, in the order of the calls
        private final List<StreamObserver<SwapTxSignatureResponse>> swapSigningResponses = new CopyOnWriteArrayList<>();

        @Override
        public void signSwapTx(SwapTxSignatureRequest request, StreamObserver<SwapTxSignatureResponse> responseObserver) {
            swapSigningCalls.incrementAndGet();
            swapSigningResponses.add(responseObserver);
            swapSigningRequest.compareAndSet(null, request);
            swapSigning.complete(responseObserver);
        }

        // The taker's PublishDepositTx: a refusal for every call, or null to answer with the first status
        private final AtomicInteger publishDepositTxCalls = new AtomicInteger();
        private final AtomicReference<StatusRuntimeException> publishDepositTxRefusal = new AtomicReference<>();
        private final AtomicReference<Runnable> atPublishDepositTx = new AtomicReference<>(NOTHING);

        @Override
        public void publishDepositTx(PublishDepositTxRequest request,
                                     StreamObserver<TxConfirmationStatus> responseObserver) {
            publishDepositTxCalls.incrementAndGet();
            atPublishDepositTx.get().run();
            StatusRuntimeException refusal = publishDepositTxRefusal.get();
            if (refusal != null) {
                responseObserver.onError(refusal);
                return;
            }
            responseObserver.onNext(TxConfirmationStatus.getDefaultInstance());
            responseObserver.onCompleted();
        }

        // The taker's take offer step; the call stays unimplemented. A gate holds its answer while it is set
        private final AtomicInteger initTradeCalls = new AtomicInteger();
        private final AtomicReference<CountDownLatch> initTradeGate = new AtomicReference<>();
        private final AtomicBoolean initTradeInFlight = new AtomicBoolean();

        @Override
        public void initTrade(PubKeySharesRequest request,
                              StreamObserver<bisq.trade.protobuf.PubKeySharesResponse> responseObserver) {
            initTradeCalls.incrementAndGet();
            CountDownLatch gate = initTradeGate.get();
            if (gate != null) {
                initTradeInFlight.set(true);
                try {
                    gate.await(10, SECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
            super.initTrade(request, responseObserver);
            initTradeInFlight.set(false);
        }

        // AbortTradeSetup: the answers in order, an AbortTradeSetupResponse or a StatusRuntimeException, the last one
        // repeating. Without one UNIMPLEMENTED, as a daemon before bisq-musig c6b980a, so other tests stay as they were
        private final Queue<Object> abortAnswers = new ConcurrentLinkedQueue<>();
        // Runs at each AbortTradeSetup before its answer, as what musigd does before it serves the call
        private final AtomicReference<Runnable> atAbort = new AtomicReference<>(() -> {
        });
        private final List<String> abortedTradeIds = new CopyOnWriteArrayList<>();
        // Whether an InitTrade, or a GetPartialSignatures, was in flight at each AbortTradeSetup
        private final List<Boolean> initTradeInFlightAtAbort = new CopyOnWriteArrayList<>();
        private final List<Boolean> partialSignaturesInFlightAtAbort = new CopyOnWriteArrayList<>();

        @Override
        public void abortTradeSetup(AbortTradeSetupRequest request,
                                    StreamObserver<AbortTradeSetupResponse> responseObserver) {
            abortedTradeIds.add(request.getTradeId());
            initTradeInFlightAtAbort.add(initTradeInFlight.get());
            partialSignaturesInFlightAtAbort.add(partialSignaturesInFlight.get());
            atAbort.get().run();
            Object answer;
            synchronized (abortAnswers) {
                answer = abortAnswers.size() > 1 ? abortAnswers.poll() : abortAnswers.peek();
            }
            if (answer == null) {
                super.abortTradeSetup(request, responseObserver);
            } else if (answer instanceof AbortTradeSetupResponse response) {
                responseObserver.onNext(response);
                responseObserver.onCompleted();
            } else {
                responseObserver.onError((StatusRuntimeException) answer);
            }
        }

        // The buyer's payment step asks for the partial signatures first; the call stays unimplemented unless a gate is
        // set. With a gate the call answers as musigd once the gate opens, as for the maker's step of message C
        private final AtomicInteger partialSignaturesCalls = new AtomicInteger();
        // Part of the GetPartialSignatures answer until the daemon restarted
        private final AtomicReference<bisq.trade.protobuf.ContractualTxIds> contractualTxIds = new AtomicReference<>();
        private final AtomicReference<CountDownLatch> partialSignaturesGate = new AtomicReference<>();
        // A refusal for every GetPartialSignatures, or null to answer
        private final AtomicReference<StatusRuntimeException> partialSignaturesRefusal = new AtomicReference<>();
        private final AtomicBoolean partialSignaturesInFlight = new AtomicBoolean();
        // With a gate, the failures of the next calls; an empty one and each call after them answers as above
        private final Queue<Optional<StatusRuntimeException>> partialSignaturesFailures = new ConcurrentLinkedQueue<>();

        @Override
        public void getPartialSignatures(PartialSignaturesRequest request,
                                         StreamObserver<bisq.trade.protobuf.PartialSignaturesMessage> responseObserver) {
            partialSignaturesCalls.incrementAndGet();
            CountDownLatch gate = partialSignaturesGate.get();
            if (gate == null) {
                super.getPartialSignatures(request, responseObserver);
                return;
            }
            StatusRuntimeException refusal = partialSignaturesRefusal.get();
            if (refusal != null) {
                responseObserver.onError(refusal);
                return;
            }
            partialSignaturesInFlight.set(true);
            try {
                gate.await(10, SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            Optional<StatusRuntimeException> failure = partialSignaturesFailures.poll();
            if (failure != null && failure.isPresent()) {
                partialSignaturesInFlight.set(false);
                responseObserver.onError(failure.get());
                return;
            }
            bisq.trade.protobuf.PartialSignaturesMessage.Builder answer = setupAnswer(ofBuyer);
            if (ofBuyer && restartedInDeposit.get()) {
                // Of the seller's message C, since the SignDepositTx of the buyer
                answer.setSwapTxInputSighash(ByteString.copyFrom(MuSigTestKeys.hash(1)));
            }
            Optional.ofNullable(contractualTxIds.get()).ifPresent(answer::setContractualTxIds);
            responseObserver.onNext(answer.build());
            responseObserver.onCompleted();
            partialSignaturesInFlight.set(false);
        }

        // Whether the daemon is the one of a buyer, and whether it restarted once its trade was in Deposit
        private volatile boolean ofBuyer;
        private final AtomicBoolean restartedInDeposit = new AtomicBoolean();

        // The SignDepositTx of message C or D; it answers only when the partial signatures were answered. A gate
        // holds its answer while it is set
        private final AtomicInteger signDepositTxCalls = new AtomicInteger();
        private final AtomicReference<CountDownLatch> signDepositTxGate = new AtomicReference<>();
        private final AtomicBoolean signDepositTxInFlight = new AtomicBoolean();
        // What runs before the answers of the next calls, and the failures of the next calls; a call after them answers
        private final Queue<Runnable> beforeSignDepositTx = new ConcurrentLinkedQueue<>();
        private final Queue<StatusRuntimeException> signDepositTxFailures = new ConcurrentLinkedQueue<>();

        @Override
        public void signDepositTx(bisq.trade.protobuf.DepositTxSignatureRequest request,
                                  StreamObserver<bisq.trade.protobuf.DepositPsbt> responseObserver) {
            signDepositTxCalls.incrementAndGet();
            if (partialSignaturesGate.get() == null) {
                super.signDepositTx(request, responseObserver);
                return;
            }
            CountDownLatch gate = signDepositTxGate.get();
            if (gate != null) {
                signDepositTxInFlight.set(true);
                try {
                    gate.await(10, SECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                signDepositTxInFlight.set(false);
            }
            Optional.ofNullable(beforeSignDepositTx.poll()).ifPresent(Runnable::run);
            StatusRuntimeException failure = signDepositTxFailures.poll();
            if (failure != null) {
                responseObserver.onError(failure);
                return;
            }
            responseObserver.onNext(bisq.trade.protobuf.DepositPsbt.newBuilder()
                    .setDepositPsbt(ByteString.copyFrom(MuSigTestPsbts.psbt()))
                    .build());
            responseObserver.onCompleted();
        }
    }
}

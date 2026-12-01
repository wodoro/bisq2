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

package bisq.desktop_ui_harness_app;

import bisq.account.accounts.crypto.MoneroAccountPayload;
import bisq.account.accounts.fiat.ZelleAccountPayload;
import bisq.bonded_roles.release.AppType;
import bisq.bonded_roles.security_manager.alert.AlertType;
import bisq.bonded_roles.security_manager.alert.AuthorizedAlertData;
import bisq.chat.ChatMessageType;
import bisq.chat.mu_sig.open_trades.MuSigDisputeAgentType;
import bisq.chat.mu_sig.open_trades.MuSigOpenTradeChannel;
import bisq.chat.mu_sig.open_trades.MuSigOpenTradeChannelService;
import bisq.chat.mu_sig.open_trades.MuSigOpenTradeMessage;
import bisq.common.mu_sig.MusigdOutcome;
import bisq.common.mu_sig.MusigdReason;
import bisq.common.mu_sig.MusigdReserveShortfall;
import bisq.common.observable.ReadOnlyObservable;
import bisq.common.proto.UnresolvableProtobufException;
import bisq.common.timer.Scheduler;
import bisq.common.util.StringUtils;
import bisq.contract.ContractService;
import bisq.contract.mu_sig.MuSigContract;
import bisq.desktop.ServiceProvider;
import bisq.identity.Identity;
import bisq.network.identity.NetworkId;
import bisq.persistence.DbSubDirectory;
import bisq.persistence.Persistence;
import bisq.security.keys.I2PKeyGeneration;
import bisq.security.keys.KeyBundle;
import bisq.security.keys.KeyGeneration;
import bisq.security.keys.TorKeyGeneration;
import bisq.support.mediation.mu_sig.MuSigMediationResult;
import bisq.support.mediation.mu_sig.MuSigMediationResultService;
import bisq.trade.MuSigDisputeState;
import bisq.trade.exceptions.TradeProtocolFailure;
import bisq.trade.mu_sig.MuSigCustomPayoutAcceptance;
import bisq.trade.mu_sig.MuSigDaemonProblem;
import bisq.trade.mu_sig.MuSigDaemonTradeStatus;
import bisq.trade.mu_sig.MuSigDepositTxStatus;
import bisq.trade.mu_sig.MuSigOwnWarningTxOutcome;
import bisq.trade.mu_sig.MuSigStepDecision;
import bisq.trade.mu_sig.MuSigTrade;
import bisq.trade.mu_sig.PeerCustomPayoutPsbt;
import bisq.trade.mu_sig.events.MuSigTradeEvent;
import bisq.trade.mu_sig.events.blockchain.DepositTxConfirmedEvent;
import bisq.trade.mu_sig.events.mediation.MediationResultAcceptedEvent;
import bisq.trade.mu_sig.events.seller.SellersCloseTradeTimeoutEvent;
import bisq.trade.mu_sig.events.taker.MuSigTakeOfferEvent;
import bisq.trade.mu_sig.events.taker.PublishDepositTxEvent;
import bisq.trade.mu_sig.messages.grpc.CustomPayoutPsbt;
import bisq.trade.mu_sig.messages.network.PaymentInitiatedMessage_E;
import bisq.trade.mu_sig.protocol.MuSigProtocol;
import bisq.trade.mu_sig.protocol.MuSigTradeState;
import bisq.user.banned.BannedUserProfileData;
import bisq.user.identity.UserIdentity;
import bisq.user.profile.UserProfile;
import com.google.protobuf.Any;
import com.google.protobuf.ByteString;
import com.google.protobuf.Descriptors;
import com.google.protobuf.Message;
import lombok.extern.slf4j.Slf4j;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.security.GeneralSecurityException;
import java.security.KeyPair;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;

/**
 * Writes an open MuSig trade of a made-up peer into the trade store before the application reads its stores, and
 * opens its trade chat once the user has a profile, so that a scenario can show the open trade screen without musigd
 * and without a peer. Only the harness uses it, only in dev mode. The trade is the user's take of a fixed BTC/USD
 * Zelle offer, or of an XMR/BTC offer paid in XMR (MARKET_PROPERTY). The stored daemon problem of an alert has the decision RETRY and an empty event queue, so the resume at
 * the start keeps it (MuSigTradeService.runKeptStep has no step to run).
 * <p>
 * The trade is for display only. musigd does not know it, so the fixture assumes that no musigd answers, as in the
 * harness scenarios. A ready musigd would be asked for the status of a trade without an alert at the start and could
 * fail it or raise an alert (MuSigTradeService.resumeTrade). The trade's own identity is made up as well and is not the
 * identity of the user's profile, which opens the trade chat; a scenario must not send a trade message or a chat
 * message of this trade. A text line of the peer (PEER_CHAT_MESSAGE_DELAY_PROPERTY) or of the mediator
 * (MEDIATOR_CHAT_MESSAGE_DELAY_PROPERTY) is added to the channel in this process only, as if it had arrived; nothing is
 * sent or received.
 */
@Slf4j
final class MuSigOpenTradeFixture {
    static final String STAGE_PROPERTY = "bisq.desktopUiHarness.fixture.muSigOpenTrade";
    // The class of the ban store of BannedUserService, whose file name the persistence derives from it
    static final String BAN_STORE_CLASS_NAME = "BannedUserStore";
    static final String PEER_ACCOUNT_DATA_PROPERTY = STAGE_PROPERTY + ".peerAccountData";
    // USD (default): the BTC/USD Zelle trade. XMR: an XMR/BTC trade paid in XMR, with Monero accounts
    static final String MARKET_PROPERTY = STAGE_PROPERTY + ".market";
    static final String ALERT_PROPERTY = STAGE_PROPERTY + ".alert";
    static final String DAEMON_STATUS_PROPERTY = STAGE_PROPERTY + ".daemonStatus";
    // Milliseconds after the trade chat opens until the daemon status is set, so that a scenario can open a question
    // before the status changes (a status which changes while the question is shown)
    static final String DAEMON_STATUS_DELAY_PROPERTY = DAEMON_STATUS_PROPERTY + ".delayMs";
    static final long MAX_DAEMON_STATUS_DELAY_MS = 300_000;
    // The chain view of the seller's receipt step: the snapshot sets the stage of a late receipt confirmation on the
    // regtest locks of dev mode. Without the property the trade has no snapshot, which is the unknown stage.
    static final String RELEASE_TIMING_PROPERTY = STAGE_PROPERTY + ".releaseTiming";
    // Milliseconds after the trade chat opens until a text line of the peer arrives in it, so that a scenario can show
    // the unread badges of the trade chat. Without the property no line is added.
    static final String PEER_CHAT_MESSAGE_DELAY_PROPERTY = STAGE_PROPERTY + ".peerChatMessageDelayMs";
    // The same for a text line of the mediator. With the property the trade chat is in mediation from its opening.
    static final String MEDIATOR_CHAT_MESSAGE_DELAY_PROPERTY = STAGE_PROPERTY + ".mediatorChatMessageDelayMs";
    static final String CHAT_MESSAGE_TEXT = "Hello, I am online. Let me know if you have a question about the trade.";
    static final String CUSTOM_PAYOUT_ACCEPTANCE_PROPERTY = STAGE_PROPERTY + ".customPayoutAcceptance";
    // The outcome of a request of the own Warning Tx in this run (MuSigTrade.setOwnWarningTxOutcome): a status, for a
    // refusal optionally with the reason of musigd and the tip of the refusal, for example REFUSED:INSUFFICIENT_FUNDS
    // or REFUSED:TX_NOT_YET_VALID@800099 (a block before TIP_HEIGHT)
    static final String OWN_WARNING_TX_OUTCOME_PROPERTY = STAGE_PROPERTY + ".ownWarningTxOutcome";
    // The reasons of a stored daemon problem which a stage can show as its alert
    static final List<MusigdReason> ALERT_REASONS = List.of(MusigdReason.FEE_ESTIMATE_STALE,
            MusigdReason.FEES_TOO_HIGH,
            MusigdReason.INSUFFICIENT_FUNDS,
            MusigdReason.DEPOSIT_TIMED_OUT);
    // The chain tip of the snapshot which a daemon status comes with
    static final int TIP_HEIGHT = 800_100;
    static final String DEPOSIT_TX_ID = "4d".repeat(32);
    static final String CUSTOM_PAYOUT_TX_ID = "c7".repeat(32);
    // The txid of the peer's PSBT at CUSTOM_PAYOUT_MISMATCH
    static final String PEERS_CUSTOM_PAYOUT_TX_ID = "d8".repeat(32);
    static final long USD_AMOUNT = 500;
    static final String HARNESS_USER_XMR_ADDRESS = "44HarnessUser" + "1".repeat(82);
    static final String HARNESS_PEER_XMR_ADDRESS = "44HarnessPeer" + "2".repeat(82);
    // The Redirect reserve and the missing amount of an INSUFFICIENT_FUNDS alert
    static final long RESERVE_SATS = 4_620;
    static final long MISSING_SATS = 61_234;
    // As MuSigProtocol.verifyBuildRunsPinnedVersion
    private static final String VERSION_MISMATCH_MESSAGE =
            "The trader who ended the trade runs another MuSig protocol version (2.0.0) than the trade (1.9.0). "
                    + "Before a new trade, both traders have to run the same version.";

    // The step of the trade which the screen shows, with the user's side
    enum Stage {
        // The buyer waits for the setup of the deposit transaction; the stage of a stale fee estimate
        SETUP(true, MuSigTradeState.TAKER_INITIALIZED_TRADE, MuSigTakeOfferEvent.class),
        // The deposit is confirmed and the buyer sends the payment
        BUYER(true, MuSigTradeState.DEPOSIT_TX_CONFIRMED, DepositTxConfirmedEvent.class),
        // The buyer reported the payment and the seller confirms its receipt
        SELLER(false, MuSigTradeState.SELLER_RECEIVED_INITIATED_PAYMENT_MESSAGE, DepositTxConfirmedEvent.class),
        // The buyer as taker published the deposit transaction and waits for its block; the maker's account data has
        // not arrived (deposit-confirmation.md rule 8)
        SETUP_PUBLISHED(true, MuSigTradeState.TAKER_SIGNED_AND_PUBLISHED_DEPOSIT_TX, PublishDepositTxEvent.class),
        // The deposit transaction is published and the buyer waits for its block
        DEPOSIT_WAIT(true, MuSigTradeState.TAKER_RECEIVED_ACCOUNT_PAYLOAD, PublishDepositTxEvent.class),
        // The seller confirmed the payment's receipt and waits for the buyer's key (message G)
        SELLER_CLOSING(false, MuSigTradeState.SELLER_CONFIRMED_PAYMENT_RECEIPT, SellersCloseTradeTimeoutEvent.class),
        // musigd took the deposit funds back after the deposit deadline, which failed the trade
        DEPOSIT_TIMED_OUT(true, MuSigTradeState.FAILED, PublishDepositTxEvent.class),
        // The wallet could not fund the setup before it expired, which failed the trade before the commit point
        SETUP_UNFUNDED(true, MuSigTradeState.FAILED, MuSigTakeOfferEvent.class),
        // The peer reported that its wallet could not fund the setup, which failed the trade before the commit point
        PEER_SETUP_UNFUNDED(true, MuSigTradeState.FAILED_AT_PEER, MuSigTakeOfferEvent.class),
        // The app was updated to another MuSig protocol version during the setup, which failed the trade before the
        // commit point
        SETUP_VERSION_MISMATCH(true, MuSigTradeState.FAILED, MuSigTakeOfferEvent.class),
        // The same at the peer, which reported it
        PEER_SETUP_VERSION_MISMATCH(true, MuSigTradeState.FAILED_AT_PEER, MuSigTakeOfferEvent.class),
        // The peer reported a deposit timeout before the commit point (an unverified claim of the peer)
        PEER_DEPOSIT_TIMED_OUT(true, MuSigTradeState.FAILED_AT_PEER, MuSigTakeOfferEvent.class),
        // The buyer accepted the mediator's custom payout and signed it; the seller completes and publishes it
        CUSTOM_PAYOUT_SIGNED(true, MuSigTradeState.CUSTOM_PAYOUT_SIGNED, MediationResultAcceptedEvent.class),
        // The mediator closed the case with a custom payout, which the buyer can accept or reject
        MEDIATION_RESULT(true, MuSigTradeState.DEPOSIT_TX_CONFIRMED, MediationResultAcceptedEvent.class),
        // The buyer accepted the mediation result, and the signing step is kept with the alert: musigd refused it for
        // good for a reason of the trade (TRADE_DEGRADED), so it runs again only at the next start
        MEDIATION_RESULT_ALERT(true, MuSigTradeState.DEPOSIT_TX_CONFIRMED, MediationResultAcceptedEvent.class),
        // The same alert while musigd may still hold the signature of an earlier signing call of the acceptance (its
        // outcome stays in doubt), before its reconciliation ends the doubt: the rejection waits
        MEDIATION_RESULT_ALERT_IN_DOUBT(true, MuSigTradeState.DEPOSIT_TX_CONFIRMED, MediationResultAcceptedEvent.class),
        // The buyer signed the custom payout, and the seller's PSBT is of another transaction, which cannot complete it
        CUSTOM_PAYOUT_MISMATCH(true, MuSigTradeState.CUSTOM_PAYOUT_SIGNED, MediationResultAcceptedEvent.class),
        // The trade closed with the custom payout
        CUSTOM_PAYOUT_CLOSED(true, MuSigTradeState.CUSTOM_PAYOUT_CLOSED_TRADE, MediationResultAcceptedEvent.class),
        // The mediator closed the case with a custom payout, and the stored agreed fee rates are damaged (the prepared
        // rate is missing), so Accept shows a warning instead of asking to sign at a rate the screen cannot show
        MEDIATION_RESULT_RATES_DAMAGED(true, MuSigTradeState.DEPOSIT_TX_CONFIRMED, MediationResultAcceptedEvent.class),
        // The buyer's Warning Tx is confirmed (warning-path.md); with the daemon status WARNING the screen shows the block
        // of the Claim Tx. A kept step ends on the Warning path, so the kept step is the one of BUYER.
        OWN_WARNING(true, MuSigTradeState.OWN_WARNING_TX_POSTED, DepositTxConfirmedEvent.class),
        // The seller's Warning Tx is confirmed; with the daemon status PEERS_WARNING the screen shows the response
        // deadline of the buyer's daemon
        PEERS_WARNING(true, MuSigTradeState.PEERS_WARNING_TX_SEEN, DepositTxConfirmedEvent.class),
        // The buyer's daemon answered the seller's Warning Tx with the Redirect Tx
        REDIRECT_CLOSED(true, MuSigTradeState.OWN_REDIRECT_CLOSED_TRADE, DepositTxConfirmedEvent.class),
        // The seller claimed the funds after the buyer's daemon did not answer its Warning Tx in time
        CLAIM_CLOSED(true, MuSigTradeState.PEERS_CLAIM_CLOSED_TRADE, DepositTxConfirmedEvent.class),
        // A Penalty Tx closed the trade
        PENALTY_CLOSED(true, MuSigTradeState.PENALTY_CLOSED_TRADE, DepositTxConfirmedEvent.class),
        // The seller's Swap Tx closed the trade, and the daemon reported later that the seller's Redirect Tx answered the
        // buyer's Warning Tx instead (bisq-musig ADR-0004 D6): the stored trade keeps the replacing closure beside its
        // state
        REPLACED_CLOSURE(false, MuSigTradeState.SELLER_FORCE_CLOSED_TRADE, SellersCloseTradeTimeoutEvent.class),
        // The seller as maker runs its signing step of message C again after a restart while the DepositTx is already
        // confirmed, so it keeps its confirmation queued in its setup state (deposit-confirmation.md rule 8); with the
        // daemon status DEPOSIT_CONFIRMED the chain watch shows the confirmation
        MAKER_SETUP_CONFIRMED(false, false, MuSigTradeState.MAKER_INITIALIZED_TRADE_AND_CREATED_NONCE_SHARES,
                DepositTxConfirmedEvent.class),
        // The seller as maker moved on by its own confirmation; without the taker's message (PEER_ACCOUNT_DATA_PROPERTY
        // false) it waits for the buyer's account data
        MAKER_SELLER(false, false, MuSigTradeState.DEPOSIT_TX_CONFIRMED, DepositTxConfirmedEvent.class),
        // The seller as maker holds the buyer's payment message E in its event queue under a halt of trading, which
        // the fixture adds to the alerts of this process only (trade-restrictions.md rule 1a)
        MAKER_SELLER_HELD_PAYMENT(false, false, MuSigTradeState.DEPOSIT_TX_CONFIRMED, DepositTxConfirmedEvent.class),
        // As MAKER_SELLER_HELD_PAYMENT, but a ban of the peer in the ban store of this harness profile holds the message
        // (queued-trade-messages.md rule 4b)
        MAKER_SELLER_BANNED_PEER(false, false, MuSigTradeState.DEPOSIT_TX_CONFIRMED, DepositTxConfirmedEvent.class),
        // The buyer reported the payment and waits for the seller's confirmation of the receipt
        BUYER_PAID(true, MuSigTradeState.BUYER_INITIATED_PAYMENT, DepositTxConfirmedEvent.class),
        // As BUYER_PAID, but a ban of the profile of the trade in the ban store of this harness profile
        // (trade-restrictions.md rule 1c, own ban)
        BUYER_PAID_OWN_BAN(true, MuSigTradeState.BUYER_INITIATED_PAYMENT, DepositTxConfirmedEvent.class),
        // As BUYER_PAID, but a ban of the peer in the ban store of this harness profile and no held message, as a banned
        // peer sends nothing (trade-restrictions.md rule 1c, peer ban)
        BUYER_PAID_PEER_BAN(true, MuSigTradeState.BUYER_INITIATED_PAYMENT, DepositTxConfirmedEvent.class),
        // As SETUP, but a ban of the peer in the ban store of this harness profile: before the contract signature of
        // the peer arrived, the ban line says that mediation is not available (trade-restrictions.md rule 1c, peer ban)
        SETUP_PEER_BAN(true, MuSigTradeState.TAKER_INITIALIZED_TRADE, MuSigTakeOfferEvent.class);

        final boolean isBuyer;
        final boolean isTaker;
        final MuSigTradeState state;
        // The step of a stored daemon problem: the class name of a trade event which a kept step of this stage could
        // carry. At SELLER the stage is reached by the buyer's payment message, not by this event. No step after the
        // deposit confirmation reports a fee problem in this build, so an alert at BUYER or SELLER is synthetic; it
        // shows the banner, not a reachable path.
        final String keptStep;

        Stage(boolean isBuyer, MuSigTradeState state, Class<? extends MuSigTradeEvent> keptStep) {
            this(isBuyer, true, state, keptStep);
        }

        Stage(boolean isBuyer, boolean isTaker, MuSigTradeState state, Class<? extends MuSigTradeEvent> keptStep) {
            this.isBuyer = isBuyer;
            this.isTaker = isTaker;
            this.state = state;
            this.keptStep = keptStep.getSimpleName();
        }

        boolean holdsThePeersPayment() {
            return this == MAKER_SELLER_HELD_PAYMENT || this == MAKER_SELLER_BANNED_PEER;
        }

        boolean isMediationClosed() {
            return this == MEDIATION_RESULT || this == MEDIATION_RESULT_ALERT || this == MEDIATION_RESULT_ALERT_IN_DOUBT
                    || this == MEDIATION_RESULT_RATES_DAMAGED;
        }

        boolean isCommitted() {
            return this != SETUP && this != SETUP_PEER_BAN && this != SETUP_UNFUNDED && this != PEER_SETUP_UNFUNDED
                    && this != SETUP_VERSION_MISMATCH && this != PEER_SETUP_VERSION_MISMATCH
                    && this != PEER_DEPOSIT_TIMED_OUT;
        }
    }

    // A trade status of musigd, which the trade only holds at runtime (MuSigTrade.setDaemonTradeStatus): the fixture
    // sets it once the trade chat is open, with a snapshot at TIP_HEIGHT
    enum DaemonStatus {
        // The deposit deadline, 144 blocks ahead
        DEPOSIT_DEADLINE,
        // The deposit transaction has 2 confirmations, so in dev mode (regtest locks, W 5) the own Warning Tx is
        // offered from 3 blocks ahead
        DEPOSIT_RECENT,
        // The deposit transaction has 1 confirmation, also in a setup state
        DEPOSIT_CONFIRMED,
        // The daemon sends the seller's SwapTx by itself, 44 blocks ahead
        SWAP_DUE,
        // The tip of the snapshot passed the swap due tip by one block
        SWAP_DUE_REACHED,
        // The daemon no longer watches the trade, which raises DAEMON_STATUS outside of the Warning path
        DEGRADED,
        // The buyer's Warning Tx is confirmed in the tip block. It raises DAEMON_STATUS while the trade has not followed
        // to its Warning state (warning-path.md rule 9).
        WARNING,
        // musigd committed the buyer's own Warning state, and its Warning Tx is not confirmed yet
        WARNING_UNCONFIRMED,
        // The seller's Warning Tx is confirmed in the tip block
        PEERS_WARNING,
        // The seller's Warning Tx has 3 confirmations, so in dev mode (regtest locks) the tip is at the response
        // deadline of the buyer's daemon, 2 blocks before the seller's Claim Tx is valid
        PEERS_WARNING_DEADLINE,
        // The deposit deadline passed 6 blocks ago and the daemon takes the deposit inputs back, which raises
        // DEPOSIT_TIMED_OUT
        RECLAIMING,
        // The custom payout of the CUSTOM_PAYOUT_SIGNED stage in each send state of the daemon after its finalization
        CUSTOM_PAYOUT_QUEUED,
        CUSTOM_PAYOUT_SENT,
        CUSTOM_PAYOUT_REFUSED,
        CUSTOM_PAYOUT_BEATEN,
        // The seller's SwapTx confirmed before the buyer's custom payout
        CONFLICTING_SWAP,
        // The custom payout confirmed before the trader's own Warning Tx
        CONFLICTING_CUSTOM_PAYOUT
    }

    // Named as the stage of MuSigSellerReleaseTiming which the snapshot gives on regtest (cutoff at the third block
    // after the deposit block, first Warning tip at the fourth)
    enum ReleaseTiming {
        DEADLINE_NEAR(1, false),
        PAST_CUTOFF(4, false),
        WARNING_DUE(5, false),
        REORGED_BACK(0, false),
        CONFLICTED(3, true);

        private final int confirmations;
        private final boolean conflicted;

        ReleaseTiming(int confirmations, boolean conflicted) {
            this.confirmations = confirmations;
            this.conflicted = conflicted;
        }
    }

    record Request(Stage stage,
                   boolean hasPeerAccountData,
                   Optional<MusigdReason> alertReason,
                   Optional<DaemonStatus> daemonStatus,
                   Optional<MuSigCustomPayoutAcceptance> customPayoutAcceptance,
                   Optional<MuSigOwnWarningTxOutcome> ownWarningTxOutcome,
                   MuSigOfferFixture.MarketChoice market) {
        Request(Stage stage, boolean hasPeerAccountData, Optional<MusigdReason> alertReason) {
            this(stage, hasPeerAccountData, alertReason, Optional.empty());
        }

        Request(Stage stage,
                boolean hasPeerAccountData,
                Optional<MusigdReason> alertReason,
                Optional<DaemonStatus> daemonStatus) {
            this(stage, hasPeerAccountData, alertReason, daemonStatus, Optional.empty());
        }

        Request(Stage stage,
                boolean hasPeerAccountData,
                Optional<MusigdReason> alertReason,
                Optional<DaemonStatus> daemonStatus,
                Optional<MuSigCustomPayoutAcceptance> customPayoutAcceptance) {
            this(stage, hasPeerAccountData, alertReason, daemonStatus, customPayoutAcceptance, Optional.empty());
        }

        Request(Stage stage,
                boolean hasPeerAccountData,
                Optional<MusigdReason> alertReason,
                Optional<DaemonStatus> daemonStatus,
                Optional<MuSigCustomPayoutAcceptance> customPayoutAcceptance,
                Optional<MuSigOwnWarningTxOutcome> ownWarningTxOutcome) {
            this(stage, hasPeerAccountData, alertReason, daemonStatus, customPayoutAcceptance, ownWarningTxOutcome,
                    MuSigOfferFixture.MarketChoice.USD);
        }
    }

    // The stored trade and what the trade chat needs at runtime; the acceptance of the mediation result is a state of
    // this run only (MuSigTrade.setCustomPayoutAcceptance)
    record OpenTrade(String tradeId,
                     bisq.trade.protobuf.Trade trade,
                     UserProfile peerUserProfile,
                     Optional<DaemonStatus> daemonStatus,
                     Optional<MuSigCustomPayoutAcceptance> customPayoutAcceptance,
                     Optional<MuSigOwnWarningTxOutcome> ownWarningTxOutcome,
                     boolean haltsTrading,
                     Optional<UserProfile> bannedUserProfile) {
    }

    private MuSigOpenTradeFixture() {
    }

    static Optional<Request> fromProperties(Function<String, String> propertyReader) {
        String stage = propertyReader.apply(STAGE_PROPERTY);
        if (stage == null || stage.isBlank()) {
            return Optional.empty();
        }
        Stage parsedStage;
        try {
            parsedStage = Stage.valueOf(stage.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new IllegalStateException("Invalid system property: " + STAGE_PROPERTY + " (one of "
                    + List.of(Stage.values()) + ")", e);
        }
        String peerAccountData = propertyReader.apply(PEER_ACCOUNT_DATA_PROPERTY);
        boolean hasPeerAccountData = peerAccountData == null || peerAccountData.isBlank()
                || Boolean.parseBoolean(peerAccountData.trim());
        String alert = propertyReader.apply(ALERT_PROPERTY);
        Optional<MusigdReason> alertReason;
        if (alert == null || alert.isBlank()) {
            alertReason = Optional.empty();
        } else {
            String name = alert.trim().toUpperCase(Locale.ROOT);
            alertReason = ALERT_REASONS.stream().filter(reason -> reason.name().equals(name)).findFirst();
            if (alertReason.isEmpty()) {
                throw new IllegalStateException("Invalid system property: " + ALERT_PROPERTY + " (one of "
                        + ALERT_REASONS + ")");
            }
        }
        String daemonStatus = propertyReader.apply(DAEMON_STATUS_PROPERTY);
        Optional<DaemonStatus> parsedDaemonStatus;
        if (daemonStatus == null || daemonStatus.isBlank()) {
            parsedDaemonStatus = Optional.empty();
        } else {
            try {
                parsedDaemonStatus = Optional.of(DaemonStatus.valueOf(daemonStatus.trim().toUpperCase(Locale.ROOT)));
            } catch (IllegalArgumentException e) {
                throw new IllegalStateException("Invalid system property: " + DAEMON_STATUS_PROPERTY + " (one of "
                        + List.of(DaemonStatus.values()) + ")", e);
            }
        }
        String acceptance = propertyReader.apply(CUSTOM_PAYOUT_ACCEPTANCE_PROPERTY);
        Optional<MuSigCustomPayoutAcceptance> parsedAcceptance;
        if (acceptance == null || acceptance.isBlank()) {
            parsedAcceptance = Optional.empty();
        } else {
            try {
                parsedAcceptance = Optional.of(MuSigCustomPayoutAcceptance.valueOf(
                        acceptance.trim().toUpperCase(Locale.ROOT)));
            } catch (IllegalArgumentException e) {
                throw new IllegalStateException("Invalid system property: " + CUSTOM_PAYOUT_ACCEPTANCE_PROPERTY
                        + " (one of " + List.of(MuSigCustomPayoutAcceptance.values()) + ")", e);
            }
        }
        String market = propertyReader.apply(MARKET_PROPERTY);
        MuSigOfferFixture.MarketChoice parsedMarket;
        try {
            parsedMarket = market == null || market.isBlank()
                    ? MuSigOfferFixture.MarketChoice.USD
                    : MuSigOfferFixture.MarketChoice.valueOf(market.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new IllegalStateException("Invalid system property: " + MARKET_PROPERTY + " (USD or XMR)", e);
        }
        if (parsedMarket == MuSigOfferFixture.MarketChoice.EUR) {
            throw new IllegalStateException("Invalid system property: " + MARKET_PROPERTY + " (USD or XMR)");
        }
        return Optional.of(new Request(parsedStage, hasPeerAccountData, alertReason, parsedDaemonStatus,
                parsedAcceptance, parseOwnWarningTxOutcome(propertyReader.apply(OWN_WARNING_TX_OUTCOME_PROPERTY)),
                parsedMarket));
    }

    static Optional<MuSigOwnWarningTxOutcome> parseOwnWarningTxOutcome(String value) {
        if (value == null || value.isBlank()) {
            return Optional.empty();
        }
        String[] outcomeAndTip = value.trim().toUpperCase(Locale.ROOT).split("@", 2);
        String[] parts = outcomeAndTip[0].split(":", 2);
        try {
            MuSigOwnWarningTxOutcome.Status status = MuSigOwnWarningTxOutcome.Status.valueOf(parts[0]);
            Optional<MusigdReason> reason = parts.length == 2
                    ? Optional.of(MusigdReason.valueOf(parts[1]))
                    : Optional.empty();
            Optional<Integer> tip = outcomeAndTip.length == 2
                    ? Optional.of(Integer.parseInt(outcomeAndTip[1]))
                    : Optional.empty();
            return Optional.of(new MuSigOwnWarningTxOutcome(status, reason, tip));
        } catch (IllegalArgumentException e) {
            throw new IllegalStateException("Invalid system property: " + OWN_WARNING_TX_OUTCOME_PROPERTY
                    + " (a status of " + List.of(MuSigOwnWarningTxOutcome.Status.values())
                    + ", optionally with :REASON and @TIP)", e);
        }
    }

    // The user took the peer's offer an hour ago. The taker can reach the payment steps before the maker's account data
    // arrives; without it the payment steps show their missing data text (deposit-confirmation.md rules 8 and 9).
    static OpenTrade create(Request request, long now) {
        Stage stage = request.stage();
        NetworkId myNetworkId = MuSigOfferFixture.createMakerNetworkId();
        NetworkId peerNetworkId = MuSigOfferFixture.createMakerNetworkId();
        UserProfile peerUserProfile = MuSigClosedTradeFixture.createUserProfile("HarnessPeer", peerNetworkId);
        long takeOfferDate = now - TimeUnit.HOURS.toMillis(1);
        boolean isXmr = request.market() == MuSigOfferFixture.MarketChoice.XMR;
        NetworkId makerNetworkId = stage.isTaker ? peerNetworkId : myNetworkId;
        NetworkId takerNetworkId = stage.isTaker ? myNetworkId : peerNetworkId;
        boolean isTakerBuyer = stage.isTaker == stage.isBuyer;
        // The trade service ends a doubt of the acceptance at the start when the acceptance can no longer be signed
        // (MuSigAcceptanceDoubt.isImpossibleForGood), so the stage of the doubt has a mediator in its contract who
        // signs the mediation result
        Optional<KeyPair> mediatorKeyPair = stage == Stage.MEDIATION_RESULT_ALERT_IN_DOUBT
                ? Optional.of(KeyGeneration.generateDefaultEcKeyPair())
                : Optional.empty();
        Optional<UserProfile> mediator = mediatorKeyPair.map(keyPair -> MuSigClosedTradeFixture.createUserProfile(
                "HarnessMediator", MuSigOfferFixture.createNetworkId(keyPair)));
        MuSigContract contract = isXmr
                ? MuSigClosedTradeFixture.createXmrContract(makerNetworkId, takerNetworkId, isTakerBuyer, takeOfferDate,
                mediator)
                : MuSigClosedTradeFixture.createContract(makerNetworkId, takerNetworkId, isTakerBuyer, USD_AMOUNT,
                takeOfferDate, mediator, Optional.empty());
        Identity myIdentity = new Identity(StringUtils.createUid(),
                myNetworkId,
                new KeyBundle(StringUtils.createUid(),
                        KeyGeneration.generateDefaultEcKeyPair(),
                        TorKeyGeneration.generateKeyPair(),
                        I2PKeyGeneration.generateKeyPair()));
        MuSigTrade trade = new MuSigTrade(contract,
                stage.isBuyer,
                stage.isTaker,
                myIdentity,
                contract.getOffer(),
                takerNetworkId,
                makerNetworkId);
        // The taker's account is part of the trade from the take on (MuSigTradeService, take offer)
        trade.getMyself().setAccountPayload(isXmr
                ? moneroAccountPayload(HARNESS_USER_XMR_ADDRESS)
                : new ZelleAccountPayload(StringUtils.createUid(), "Harness User", "harness.user@example.com"));
        if (request.hasPeerAccountData()) {
            trade.getPeer().setAccountPayload(isXmr
                    ? moneroAccountPayload(HARNESS_PEER_XMR_ADDRESS)
                    : new ZelleAccountPayload(StringUtils.createUid(), "Harness Peer", "harness.peer@example.com"));
        }
        request.alertReason().ifPresent(reason -> trade.setDaemonProblem(new MuSigDaemonProblem(
                stage.keptStep,
                reason,
                MusigdOutcome.NOT_APPLIED_RETRYABLE,
                MuSigStepDecision.RETRY,
                3,
                now - TimeUnit.MINUTES.toMillis(2),
                now,
                Optional.empty(),
                // musigd with a chain engine names what the wallet lacks
                reason == MusigdReason.INSUFFICIENT_FUNDS
                        ? Optional.of(new MusigdReserveShortfall(RESERVE_SATS, MISSING_SATS))
                        : Optional.empty())));
        if (stage == Stage.DEPOSIT_WAIT || stage == Stage.SETUP_PUBLISHED) {
            trade.setDepositTxId(DEPOSIT_TX_ID);
        }
        if (stage == Stage.DEPOSIT_TIMED_OUT) {
            // The English reason of the trade service, which the screen replaces with its own text
            trade.setErrorData(TradeProtocolFailure.DEPOSIT_TIMED_OUT, "",
                    "musigd reclaimed the deposit inputs of the trade after the deposit deadline at block "
                            + (TIP_HEIGHT - 6));
        }
        if (stage == Stage.SETUP_UNFUNDED) {
            trade.setErrorData(TradeProtocolFailure.INSUFFICIENT_FUNDS, "",
                    "The setup passed SETUP_TTL while its step MuSigTakeOfferEvent was kept for wallet funds");
        }
        if (stage == Stage.PEER_SETUP_UNFUNDED) {
            trade.setPeersErrorData(TradeProtocolFailure.INSUFFICIENT_FUNDS, "",
                    "The setup passed SETUP_TTL while its step SetupTradeMessage_A was kept for wallet funds");
        }
        if (stage == Stage.SETUP_VERSION_MISMATCH) {
            trade.setErrorData(TradeProtocolFailure.PROTOCOL_VERSION_MISMATCH, "", VERSION_MISMATCH_MESSAGE);
        }
        if (stage == Stage.PEER_SETUP_VERSION_MISMATCH) {
            trade.setPeersErrorData(TradeProtocolFailure.PROTOCOL_VERSION_MISMATCH, "", VERSION_MISMATCH_MESSAGE);
        }
        if (stage == Stage.CUSTOM_PAYOUT_SIGNED || stage == Stage.CUSTOM_PAYOUT_MISMATCH
                || stage == Stage.CUSTOM_PAYOUT_CLOSED) {
            long pot = contract.getSecurityDeposits().getBuyerSecurityDeposit()
                    + contract.getSecurityDeposits().getSellerSecurityDeposit() + contract.getCheckedBtcSideAmount();
            long buyersPayout = pot * 3 / 5;
            // The banner of the custom payout replaces the one of the mediation result, which the stage leaves out
            trade.getTradeDispute().setDisputeState(MuSigDisputeState.MEDIATION_CLOSED);
            trade.getMyself().setMyCustomPayoutPsbt(new CustomPayoutPsbt(new byte[]{0x70, 0x73, 0x62, 0x74, (byte) 0xff},
                    CUSTOM_PAYOUT_TX_ID, buyersPayout, pot - buyersPayout));
            if (stage == Stage.CUSTOM_PAYOUT_MISMATCH) {
                trade.getPeer().setPeersCustomPayoutPsbt(new PeerCustomPayoutPsbt(PEERS_CUSTOM_PAYOUT_TX_ID,
                        new byte[]{0x70, 0x73, 0x62, 0x74, (byte) 0xff}));
            }
        }
        if (stage.isMediationClosed()) {
            trade.getTradeDispute().setDisputeState(MuSigDisputeState.MEDIATION_CLOSED);
        }
        if (stage == Stage.MEDIATION_RESULT_ALERT) {
            trade.setDaemonProblem(new MuSigDaemonProblem(stage.keptStep,
                    MusigdReason.TRADE_DEGRADED,
                    MusigdOutcome.NOT_APPLIED_PERMANENT,
                    MuSigStepDecision.ALERT,
                    1,
                    now - TimeUnit.MINUTES.toMillis(2),
                    now,
                    Optional.empty(),
                    Optional.empty()));
        }
        if (stage == Stage.MEDIATION_RESULT_ALERT_IN_DOUBT) {
            trade.setDaemonProblem(new MuSigDaemonProblem(stage.keptStep,
                    MusigdReason.STORE_FAILURE,
                    MusigdOutcome.MAYBE_APPLIED,
                    MuSigStepDecision.ALERT,
                    2,
                    now - TimeUnit.MINUTES.toMillis(2),
                    now,
                    Optional.empty(),
                    Optional.empty()));
        }
        if (stage == Stage.PEER_DEPOSIT_TIMED_OUT) {
            trade.setPeersErrorData(TradeProtocolFailure.DEPOSIT_TIMED_OUT, "",
                    "The deposit transaction was not confirmed before its deadline");
        }

        bisq.trade.protobuf.Trade proto = trade.toProto(false);
        bisq.trade.protobuf.MuSigTrade.Builder muSigTrade = proto.getMuSigTrade().toBuilder();
        // A trade past the setup has written the marker before it signed the deposit (ADR-0009 R1)
        if (stage.isCommitted()) {
            muSigTrade.setDepositSigningStartedDate(takeOfferDate + TimeUnit.MINUTES.toMillis(5));
        }
        if (stage.isMediationClosed()) {
            long pot = contract.getSecurityDeposits().getBuyerSecurityDeposit()
                    + contract.getSecurityDeposits().getSellerSecurityDeposit() + contract.getCheckedBtcSideAmount();
            long buyersPayout = pot * 3 / 5;
            setCustomPayoutMediationResult(muSigTrade, ContractService.getContractHash(contract), now,
                    buyersPayout, pot - buyersPayout);
            mediatorKeyPair.ifPresent(keyPair -> signMediationResult(muSigTrade, keyPair));
        }
        if (stage == Stage.MEDIATION_RESULT_RATES_DAMAGED) {
            // One rate only is damaged: the trade loads and stays visible, and getFeeRates refuses
            muSigTrade.setAgreedDepositTxFeeRate(muSigTrade.hasAgreedDepositTxFeeRate()
                            ? muSigTrade.getAgreedDepositTxFeeRate()
                            : 2_500)
                    .clearAgreedPreparedTxFeeRate();
        }
        if (stage == Stage.REPLACED_CLOSURE) {
            muSigTrade.setWarningPathClosure(MuSigTradeState.OWN_REDIRECT_CLOSED_TRADE.name());
        }
        bisq.trade.protobuf.Trade.Builder stored = proto.toBuilder()
                .setState(stage.state.name())
                .setMuSigTrade(muSigTrade);
        if (stage.holdsThePeersPayment()) {
            // As the protocol holds a message of the peer: in the persisted event queue of the trade
            stored.addQueuedTradeMessages(new PaymentInitiatedMessage_E(StringUtils.createUid(), trade.getId(),
                    MuSigProtocol.VERSION, peerNetworkId, myNetworkId, new byte[32]).toValueProto(false));
        }
        Optional<UserProfile> bannedUserProfile = switch (stage) {
            case MAKER_SELLER_BANNED_PEER, BUYER_PAID_PEER_BAN, SETUP_PEER_BAN -> Optional.of(peerUserProfile);
            case BUYER_PAID_OWN_BAN -> Optional.of(MuSigClosedTradeFixture.createUserProfile("HarnessUser", myNetworkId));
            default -> Optional.empty();
        };
        return new OpenTrade(trade.getId(), stored.build(), peerUserProfile, request.daemonStatus(),
                request.customPayoutAcceptance(), request.ownWarningTxOutcome(),
                stage == Stage.MAKER_SELLER_HELD_PAYMENT, bannedUserProfile);
    }

    // A made-up address of the length of a Monero address; the payload does not check its format
    private static MoneroAccountPayload moneroAccountPayload(String address) {
        return new MoneroAccountPayload(StringUtils.createUid(), address, false, Optional.empty(), Optional.empty(),
                Optional.empty(), Optional.empty(), false, Optional.empty(), Optional.empty(), Optional.empty(),
                Optional.empty(), Optional.empty());
    }

    // The stored result is set by the field names of support.proto. The trade reads it back with
    // MuSigMediationResult.fromProto.
    private static void setCustomPayoutMediationResult(bisq.trade.protobuf.MuSigTrade.Builder muSigTrade,
                                                       byte[] contractHash,
                                                       long date,
                                                       long buyersPayout,
                                                       long sellersPayout) {
        Message.Builder dispute = muSigTrade.getTradeDisputeBuilder();
        Descriptors.FieldDescriptor resultField = dispute.getDescriptorForType().findFieldByName("muSigMediationResult");
        Message.Builder result = dispute.newBuilderForField(resultField);
        Descriptors.Descriptor type = result.getDescriptorForType();
        Descriptors.FieldDescriptor reason = type.findFieldByName("mediationResultReason");
        Descriptors.FieldDescriptor distribution = type.findFieldByName("mediationPayoutDistributionType");
        result.setField(type.findFieldByName("date"), date)
                .setField(type.findFieldByName("contractHash"), ByteString.copyFrom(contractHash))
                .setField(reason, reason.getEnumType().findValueByName("MEDIATIONRESULTREASON_OTHER"))
                .setField(distribution,
                        distribution.getEnumType().findValueByName("MEDIATIONPAYOUTDISTRIBUTIONTYPE_CUSTOM_PAYOUT"))
                .setField(type.findFieldByName("proposedBuyerPayoutAmount"), buyersPayout)
                .setField(type.findFieldByName("proposedSellerPayoutAmount"), sellersPayout);
        dispute.setField(resultField, result.build());
    }

    // As the mediator signs the result which it sends (MuSigMediationResultService)
    private static void signMediationResult(bisq.trade.protobuf.MuSigTrade.Builder muSigTrade,
                                            KeyPair mediatorKeyPair) {
        bisq.trade.protobuf.MuSigTradeDispute.Builder dispute = muSigTrade.getTradeDisputeBuilder();
        try {
            byte[] signature = MuSigMediationResultService.signMediationResult(
                    MuSigMediationResult.fromProto(dispute.getMuSigMediationResult()), mediatorKeyPair);
            dispute.setMediationResultSignature(ByteString.copyFrom(signature));
        } catch (GeneralSecurityException | UnresolvableProtobufException e) {
            throw new IllegalStateException("The harness could not sign the mediation result", e);
        }
    }

    static MuSigDaemonTradeStatus toDaemonTradeStatus(DaemonStatus daemonStatus) {
        return switch (daemonStatus) {
            case DEPOSIT_DEADLINE -> new MuSigDaemonTradeStatus(MuSigDaemonTradeStatus.Status.LIVE, "Deposit",
                    Optional.empty(), 2, TIP_HEIGHT + 144, MuSigDaemonTradeStatus.DepositTimeout.NONE, 0);
            case DEPOSIT_RECENT, DEPOSIT_CONFIRMED -> new MuSigDaemonTradeStatus(MuSigDaemonTradeStatus.Status.LIVE,
                    "Deposit",
                    Optional.empty(), 2, 0, MuSigDaemonTradeStatus.DepositTimeout.NONE, 0);
            case SWAP_DUE -> new MuSigDaemonTradeStatus(MuSigDaemonTradeStatus.Status.LIVE, "SellerReadyToRelease",
                    Optional.empty(), 5, 0, MuSigDaemonTradeStatus.DepositTimeout.NONE, TIP_HEIGHT + 44);
            case SWAP_DUE_REACHED -> new MuSigDaemonTradeStatus(MuSigDaemonTradeStatus.Status.LIVE,
                    "SellerReadyToRelease", Optional.empty(), 5, 0, MuSigDaemonTradeStatus.DepositTimeout.NONE,
                    TIP_HEIGHT - 1);
            case DEGRADED -> new MuSigDaemonTradeStatus(MuSigDaemonTradeStatus.Status.DEGRADED, "BuyerReadyToRelease",
                    Optional.empty(), 4, 0, MuSigDaemonTradeStatus.DepositTimeout.NONE, 0);
            case WARNING -> new MuSigDaemonTradeStatus(MuSigDaemonTradeStatus.Status.LIVE, "BuyersWarning",
                    Optional.empty(), 6, 0, MuSigDaemonTradeStatus.DepositTimeout.NONE, 0);
            case WARNING_UNCONFIRMED -> new MuSigDaemonTradeStatus(MuSigDaemonTradeStatus.Status.LIVE,
                    "BuyersWarning", Optional.empty(), 6, 0, MuSigDaemonTradeStatus.DepositTimeout.NONE, 0);
            case PEERS_WARNING, PEERS_WARNING_DEADLINE -> new MuSigDaemonTradeStatus(
                    MuSigDaemonTradeStatus.Status.LIVE, "SellersWarning", Optional.empty(), 6, 0,
                    MuSigDaemonTradeStatus.DepositTimeout.NONE, 0);
            case RECLAIMING -> new MuSigDaemonTradeStatus(MuSigDaemonTradeStatus.Status.LIVE, "Deposit",
                    Optional.empty(), 2, TIP_HEIGHT - 6, MuSigDaemonTradeStatus.DepositTimeout.RECLAIMING, 0);
            case CUSTOM_PAYOUT_QUEUED -> withCustomPayout("BuyerReadyToRelease", Optional.empty(),
                    MuSigDaemonTradeStatus.SendState.QUEUED);
            case CUSTOM_PAYOUT_SENT -> withCustomPayout("BuyerReadyToRelease", Optional.empty(),
                    MuSigDaemonTradeStatus.SendState.SENT);
            case CUSTOM_PAYOUT_REFUSED -> withCustomPayout("BuyerReadyToRelease", Optional.empty(),
                    MuSigDaemonTradeStatus.SendState.REFUSED);
            case CUSTOM_PAYOUT_BEATEN -> withCustomPayout("BuyerReadyToRelease", Optional.empty(),
                    MuSigDaemonTradeStatus.SendState.BEATEN);
            case CONFLICTING_SWAP -> withCustomPayout("TradeClosed:Forced", Optional.of("ConflictingSwap"),
                    MuSigDaemonTradeStatus.SendState.BEATEN);
            case CONFLICTING_CUSTOM_PAYOUT -> withCustomPayout("TradeClosed:Custom",
                    Optional.of("ConflictingCustomPayout"), MuSigDaemonTradeStatus.SendState.SENT);
        };
    }

    private static MuSigDaemonTradeStatus withCustomPayout(String state,
                                                           Optional<String> errorState,
                                                           MuSigDaemonTradeStatus.SendState sendState) {
        return new MuSigDaemonTradeStatus(MuSigDaemonTradeStatus.Status.LIVE, state, errorState, 5, 0,
                MuSigDaemonTradeStatus.DepositTimeout.NONE, 0,
                Optional.of(new MuSigDaemonTradeStatus.CustomPayout(CUSTOM_PAYOUT_TX_ID, 120_000, 80_000, 2, true,
                        sendState)));
    }

    static Optional<ReleaseTiming> releaseTiming(Function<String, String> propertyReader) {
        String releaseTiming = propertyReader.apply(RELEASE_TIMING_PROPERTY);
        if (releaseTiming == null || releaseTiming.isBlank()) {
            return Optional.empty();
        }
        try {
            return Optional.of(ReleaseTiming.valueOf(releaseTiming.trim().toUpperCase(Locale.ROOT)));
        } catch (IllegalArgumentException e) {
            throw new IllegalStateException("Invalid system property: " + RELEASE_TIMING_PROPERTY + " (one of "
                    + List.of(ReleaseTiming.values()) + ")", e);
        }
    }

    // The snapshot which the trade service would take; the observation of a loaded trade counts as available
    static void applyReleaseTiming(MuSigTrade trade, ReleaseTiming releaseTiming) {
        setDepositTxStatus(trade, new MuSigDepositTxStatus(DEPOSIT_TX_ID, releaseTiming.confirmations, TIP_HEIGHT,
                List.of(), releaseTiming.conflicted));
    }

    static long daemonStatusDelayMs(Function<String, String> propertyReader) {
        return delayMs(propertyReader, DAEMON_STATUS_DELAY_PROPERTY).orElse(0);
    }

    static OptionalLong peerChatMessageDelayMs(Function<String, String> propertyReader) {
        return delayMs(propertyReader, PEER_CHAT_MESSAGE_DELAY_PROPERTY);
    }

    static OptionalLong mediatorChatMessageDelayMs(Function<String, String> propertyReader) {
        return delayMs(propertyReader, MEDIATOR_CHAT_MESSAGE_DELAY_PROPERTY);
    }

    private static OptionalLong delayMs(Function<String, String> propertyReader, String property) {
        String delay = propertyReader.apply(property);
        if (delay == null || delay.isBlank()) {
            return OptionalLong.empty();
        }
        long value;
        try {
            value = Long.parseLong(delay.trim());
        } catch (NumberFormatException e) {
            throw new IllegalStateException("Invalid system property: " + property, e);
        }
        if (value < 0 || value > MAX_DAEMON_STATUS_DELAY_MS) {
            throw new IllegalStateException("Invalid system property: " + property + " (0 to "
                    + MAX_DAEMON_STATUS_DELAY_MS + ")");
        }
        return OptionalLong.of(value);
    }

    // A text line of the peer or the mediator to the user, without a sender signature. It is added to the channel in
    // this process only, so the receive path, which drops a received line without a valid signature, never sees it.
    static MuSigOpenTradeMessage chatMessage(MuSigOpenTradeChannel channel, UserProfile sender, long date) {
        UserProfile receiver = channel.getMyUserIdentity().getUserProfile();
        return new MuSigOpenTradeMessage(channel.getTradeId(),
                StringUtils.createUid(),
                channel.getId(),
                sender,
                receiver.getId(),
                receiver.getNetworkId(),
                CHAT_MESSAGE_TEXT,
                Optional.empty(),
                date,
                false,
                Optional.empty(),
                Optional.empty(),
                ChatMessageType.TEXT,
                Optional.empty(),
                new HashSet<>());
    }

    // As the trade service takes a snapshot: a trade without a txid takes the one of the snapshot
    // (deposit-confirmation.md rule 7), so the screen shows it beside the confirmations
    private static void setDepositTxStatus(MuSigTrade trade, MuSigDepositTxStatus status) {
        if (trade.getDepositTxId() == null) {
            trade.setDepositTxId(status.txId());
        }
        trade.setDepositTxStatus(status);
    }

    // What a resume and a chain snapshot would set: no musigd answers in the harness, so nothing overwrites it
    static void applyDaemonStatus(MuSigTrade trade, DaemonStatus daemonStatus) {
        MuSigDaemonTradeStatus status = toDaemonTradeStatus(daemonStatus);
        int confirmations = daemonStatus == DaemonStatus.DEPOSIT_CONFIRMED
                ? 1
                : !trade.getTradeState().isAfterDepositConfirmation()
                ? 0
                : daemonStatus == DaemonStatus.DEPOSIT_RECENT ? 2 : 120;
        // The Warning Tx of the Warning path is confirmed in the tip block (TradeChainStatus.spends), unless the stage
        // says otherwise
        int warningTxConfirmations = switch (daemonStatus) {
            case WARNING_UNCONFIRMED -> 0;
            case PEERS_WARNING_DEADLINE -> 3;
            default -> 1;
        };
        setDepositTxStatus(trade, status.isOnTheWarningPath()
                ? new MuSigDepositTxStatus(DEPOSIT_TX_ID, confirmations, TIP_HEIGHT, List.of(), false,
                warningTxConfirmations)
                : new MuSigDepositTxStatus(DEPOSIT_TX_ID, confirmations, TIP_HEIGHT));
        trade.setDaemonTradeStatus(status);
        // As the resume decides for a committed trade (MuSigTradeService.updateWarningPathAlert and
        // MuSigStepFailurePolicy.decideOnResume): a trade which has not followed to its Warning state alerts
        boolean notFollowing = status.isOnTheWarningPath() && !trade.getTradeState().isWarningState();
        if (notFollowing || status.status() == MuSigDaemonTradeStatus.Status.DEGRADED) {
            trade.setDaemonStatusAlert(true);
        }
    }

    static void addTo(bisq.trade.protobuf.MuSigTradeStore.Builder store, OpenTrade openTrade) {
        store.putTradeById(openTrade.tradeId(), openTrade.trade())
                .addTradeIds(openTrade.tradeId());
    }

    // The trade chat needs the user's identity, which a fresh profile has once the onboarding created it. The user of a
    // trade has confirmed the trade rules; without them the open trades screen selects no trade. The channel service
    // takes calls from any thread (the maker opens the channel from a network message handler), so the observer opens
    // it on the thread which selected the identity. One channel is enough, so the observer is removed after it.
    static void openTradeChatOnceAProfileExists(ServiceProvider serviceProvider,
                                                OpenTrade openTrade,
                                                long daemonStatusDelayMs,
                                                OptionalLong peerChatMessageDelayMs,
                                                OptionalLong mediatorChatMessageDelayMs,
                                                Optional<ReleaseTiming> releaseTiming) {
        ReadOnlyObservable<UserIdentity> selectedUserIdentity =
                serviceProvider.getUserService().getUserIdentityService().getSelectedUserIdentityObservable();
        ObserveOnce.runOnceWhen(selectedUserIdentity, Objects::nonNull,
                userIdentity -> openTradeChat(serviceProvider, openTrade, userIdentity, daemonStatusDelayMs,
                        peerChatMessageDelayMs, mediatorChatMessageDelayMs, releaseTiming));
    }

    private static void openTradeChat(ServiceProvider serviceProvider,
                                      OpenTrade openTrade,
                                      UserIdentity userIdentity,
                                      long daemonStatusDelayMs,
                                      OptionalLong peerChatMessageDelayMs,
                                      OptionalLong mediatorChatMessageDelayMs,
                                      Optional<ReleaseTiming> releaseTiming) {
        try {
            serviceProvider.getSettingsService().setMuSigTradeRulesConfirmed(true);
            MuSigOpenTradeChannelService channelService = serviceProvider.getChatService()
                    .getMuSigOpenTradeChannelService();
            Optional<UserProfile> mediator = mediatorChatMessageDelayMs.isPresent()
                    ? Optional.of(MuSigClosedTradeFixture.createUserProfile("HarnessMediator",
                    MuSigOfferFixture.createMakerNetworkId()))
                    : Optional.empty();
            MuSigOpenTradeChannel channel = channelService.traderFindOrCreatesChannel(openTrade.tradeId(),
                    userIdentity,
                    openTrade.peerUserProfile(),
                    mediator,
                    Optional.empty());
            if (mediator.isPresent()) {
                channelService.setDisputeAgentType(channel, MuSigDisputeAgentType.MEDIATOR);
            }
            log.info("Harness fixture: opened the trade chat of open MuSig trade {}", openTrade.tradeId());
            peerChatMessageDelayMs.ifPresent(delayMs -> addChatMessageAfter(channel, openTrade.peerUserProfile(), delayMs));
            if (openTrade.haltsTrading()) {
                serviceProvider.getBondedRolesService().getAlertService().getAuthorizedAlertDataSet()
                        .add(haltOfTrading(openTrade.peerUserProfile().getId()));
                log.info("Harness fixture: added a halt of trading to the alerts of this process");
            }
            mediator.ifPresent(sender -> addChatMessageAfter(channel, sender, mediatorChatMessageDelayMs.orElseThrow()));
            if (openTrade.daemonStatus().isEmpty() && openTrade.customPayoutAcceptance().isEmpty()
                    && openTrade.ownWarningTxOutcome().isEmpty() && releaseTiming.isEmpty()) {
                return;
            }
            serviceProvider.getTradeService()
                    .getMuSigTradeService()
                    .findOpenTrade(openTrade.tradeId())
                    .ifPresentOrElse(trade -> {
                                openTrade.daemonStatus().ifPresent(daemonStatus -> {
                                    if (daemonStatusDelayMs == 0) {
                                        applyDaemonStatus(trade, daemonStatus);
                                    } else {
                                        // The chain status of the stage holds until then, so only the status changes
                                        setDepositTxStatus(trade, new MuSigDepositTxStatus(DEPOSIT_TX_ID,
                                                trade.getTradeState().isAfterDepositConfirmation() ? 120 : 0,
                                                TIP_HEIGHT));
                                        Scheduler.run(() -> applyDaemonStatus(trade, daemonStatus))
                                                .host(MuSigOpenTradeFixture.class)
                                                .runnableName("harnessDaemonStatus")
                                                .after(daemonStatusDelayMs);
                                    }
                                });
                                openTrade.customPayoutAcceptance().ifPresent(trade::setCustomPayoutAcceptance);
                                openTrade.ownWarningTxOutcome().ifPresent(trade::setOwnWarningTxOutcome);
                                releaseTiming.ifPresent(timing -> applyReleaseTiming(trade, timing));
                            },
                            () -> log.error("Harness fixture: open MuSig trade {} not found", openTrade.tradeId()));
        } catch (RuntimeException e) {
            log.error("Harness fixture: the trade chat of the open MuSig trade could not be opened", e);
        }
    }

    // An emergency alert which halts trading, for this process only: nothing is published or signed
    static AuthorizedAlertData haltOfTrading(String securityManagerProfileId) {
        return new AuthorizedAlertData(StringUtils.createUid(),
                System.currentTimeMillis(),
                AlertType.EMERGENCY,
                Optional.of("Harness halt of trading"),
                Optional.of("Trading is halted in this harness run."),
                true,
                false,
                Optional.empty(),
                Optional.empty(),
                securityManagerProfileId,
                false,
                Optional.empty(),
                AppType.UNSPECIFIED);
    }

    static Path banStoreFile(Path appDataDir) {
        return appDataDir.resolve(DbSubDirectory.CACHE.getDbPath())
                .resolve(StringUtils.camelCaseToSnakeCase(BAN_STORE_CLASS_NAME) + Persistence.EXTENSION);
    }

    /**
     * Writes the ban of the stage (of the peer, or of the profile of the trade) into the ban store of the harness profile, in the format of
     * PersistableStoreReaderWriter (a delimited Any); nothing is published or signed. The ban is there when the app
     * reads its stores, before the trade resumes: a queued message which ran once is a started step, which a ban does
     * not hold. Never replaces a store file.
     */
    static boolean writeBanStoreIfAbsent(Path appDataDir, OpenTrade openTrade) throws IOException {
        Path storeFile = banStoreFile(appDataDir);
        if (Files.exists(storeFile)) {
            log.warn("Harness fixture: {} exists and is not replaced", storeFile);
            return false;
        }
        Files.createDirectories(storeFile.getParent());
        bisq.user.protobuf.BannedUserStore store = bisq.user.protobuf.BannedUserStore.newBuilder()
                .addBannedUserProfileDataSet(new BannedUserProfileData(openTrade.bannedUserProfile().orElseThrow(), false)
                        .toProto(false))
                .build();
        try (OutputStream outputStream = Files.newOutputStream(storeFile, StandardOpenOption.CREATE_NEW)) {
            Any.pack(store).writeDelimitedTo(outputStream);
        }
        log.info("Harness fixture: wrote a ban of {} to {}", openTrade.bannedUserProfile().orElseThrow().getNickName(),
                storeFile);
        return true;
    }

    private static void addChatMessageAfter(MuSigOpenTradeChannel channel, UserProfile sender, long delayMs) {
        Scheduler.run(() -> {
                    channel.addChatMessage(chatMessage(channel, sender, System.currentTimeMillis()));
                    log.info("Harness fixture: added a chat line of {} to open MuSig trade {}",
                            sender.getNickName(), channel.getTradeId());
                })
                .host(MuSigOpenTradeFixture.class)
                .runnableName("harnessChatMessage")
                .after(delayMs);
    }
}

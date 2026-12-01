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
import bisq.bonded_roles.release.AppType;
import bisq.bonded_roles.security_manager.alert.AuthorizedAlertData;
import bisq.bonded_roles.security_manager.alert.AuthorizedAlertDataUtils;
import bisq.chat.ChatMessageType;
import bisq.chat.mu_sig.open_trades.MuSigDisputeAgentType;
import bisq.chat.mu_sig.open_trades.MuSigOpenTradeChannel;
import bisq.chat.mu_sig.open_trades.MuSigOpenTradeMessage;
import bisq.common.bitcoin.BitcoinNetwork;
import bisq.common.mu_sig.MusigdReason;
import bisq.common.mu_sig.MusigdReserveShortfall;
import bisq.trade.MuSigDisputeState;
import bisq.trade.exceptions.TradeProtocolFailure;
import bisq.trade.mu_sig.MuSigCustomPayoutAcceptance;
import bisq.trade.mu_sig.MuSigCustomPayoutEligibility;
import bisq.trade.mu_sig.MuSigCustomPayoutPartyData;
import bisq.trade.mu_sig.MuSigDaemonProblem;
import bisq.trade.mu_sig.MuSigOwnWarningTxOutcome;
import bisq.trade.mu_sig.MuSigSellerReleaseTiming;
import bisq.trade.mu_sig.MuSigDaemonTradeStatus;
import bisq.trade.mu_sig.MuSigStepDecision;
import bisq.trade.mu_sig.MuSigTrade;
import bisq.trade.mu_sig.MuSigTradeAlert;
import bisq.trade.mu_sig.PeerCustomPayoutPsbt;
import bisq.trade.mu_sig.events.blockchain.DepositTxConfirmedEvent;
import bisq.trade.mu_sig.events.mediation.MediationResultAcceptedEvent;
import bisq.trade.mu_sig.events.seller.SellersCloseTradeTimeoutEvent;
import bisq.trade.mu_sig.events.taker.MuSigTakeOfferEvent;
import bisq.trade.mu_sig.events.taker.PublishDepositTxEvent;
import bisq.trade.mu_sig.messages.grpc.CustomPayoutPsbt;
import bisq.trade.mu_sig.messages.network.PaymentInitiatedMessage_E;
import bisq.trade.mu_sig.protocol.MuSigAcceptanceDoubt;
import bisq.trade.mu_sig.protocol.MuSigTradeState;
import bisq.user.identity.UserIdentity;
import bisq.user.profile.UserProfile;
import com.google.protobuf.Any;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class MuSigOpenTradeFixtureTest {
    private static final long NOW = 1_795_000_000_000L;

    @Test
    void noOpenTradeWithoutTheProperty() {
        assertThat(MuSigOpenTradeFixture.fromProperties(Map.<String, String>of()::get)).isEmpty();
        assertThat(MuSigOpenTradeFixture.fromProperties(
                Map.of(MuSigOpenTradeFixture.STAGE_PROPERTY, " ")::get)).isEmpty();
    }

    @Test
    void thePropertiesNameTheStageThePeersAccountDataAndTheAlert() {
        assertThat(MuSigOpenTradeFixture.fromProperties(Map.of(MuSigOpenTradeFixture.STAGE_PROPERTY, "buyer")::get))
                .hasValue(new MuSigOpenTradeFixture.Request(MuSigOpenTradeFixture.Stage.BUYER, true, Optional.empty()));
        assertThat(MuSigOpenTradeFixture.fromProperties(Map.of(
                MuSigOpenTradeFixture.STAGE_PROPERTY, "SELLER",
                MuSigOpenTradeFixture.PEER_ACCOUNT_DATA_PROPERTY, "false",
                MuSigOpenTradeFixture.ALERT_PROPERTY, "fees_too_high")::get))
                .hasValue(new MuSigOpenTradeFixture.Request(MuSigOpenTradeFixture.Stage.SELLER, false,
                        Optional.of(MusigdReason.FEES_TOO_HIGH)));
        assertThat(MuSigOpenTradeFixture.fromProperties(Map.of(
                MuSigOpenTradeFixture.STAGE_PROPERTY, "setup",
                MuSigOpenTradeFixture.ALERT_PROPERTY, " fee_estimate_stale ")::get))
                .hasValue(new MuSigOpenTradeFixture.Request(MuSigOpenTradeFixture.Stage.SETUP, true,
                        Optional.of(MusigdReason.FEE_ESTIMATE_STALE)));
    }

    @Test
    void anUnknownStageOrAlertIsRefused() {
        assertThatThrownBy(() -> MuSigOpenTradeFixture.fromProperties(
                Map.of(MuSigOpenTradeFixture.STAGE_PROPERTY, "MAKER")::get))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> MuSigOpenTradeFixture.fromProperties(Map.of(
                MuSigOpenTradeFixture.STAGE_PROPERTY, "BUYER",
                MuSigOpenTradeFixture.ALERT_PROPERTY, "INTERNAL_ERROR")::get))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> MuSigOpenTradeFixture.fromProperties(Map.of(
                MuSigOpenTradeFixture.STAGE_PROPERTY, "BUYER",
                MuSigOpenTradeFixture.DAEMON_STATUS_PROPERTY, "RECLAIMED")::get))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void theDaemonStatusDelayIsReadInMillisecondsWithinItsBound() {
        assertThat(MuSigOpenTradeFixture.daemonStatusDelayMs(Map.<String, String>of()::get)).isZero();
        assertThat(MuSigOpenTradeFixture.daemonStatusDelayMs(Map.of(
                MuSigOpenTradeFixture.DAEMON_STATUS_DELAY_PROPERTY, " 30000 ")::get)).isEqualTo(30_000);
        for (String invalid : List.of("-1", "300001", "soon")) {
            assertThatThrownBy(() -> MuSigOpenTradeFixture.daemonStatusDelayMs(Map.of(
                    MuSigOpenTradeFixture.DAEMON_STATUS_DELAY_PROPERTY, invalid)::get))
                    .as(invalid)
                    .isInstanceOf(IllegalStateException.class);
        }
    }

    @Test
    void theReleaseTimingIsOptionalAndOneOfItsNames() {
        assertThat(MuSigOpenTradeFixture.releaseTiming(Map.<String, String>of()::get)).isEmpty();
        assertThat(MuSigOpenTradeFixture.releaseTiming(Map.of(
                MuSigOpenTradeFixture.RELEASE_TIMING_PROPERTY, " past_cutoff ")::get))
                .contains(MuSigOpenTradeFixture.ReleaseTiming.PAST_CUTOFF);
        assertThatThrownBy(() -> MuSigOpenTradeFixture.releaseTiming(Map.of(
                MuSigOpenTradeFixture.RELEASE_TIMING_PROPERTY, "ON_TIME")::get))
                .isInstanceOf(IllegalStateException.class);
    }

    // Each release timing gives the seller's receipt step the stage of its name on the regtest locks of dev mode
    @Test
    void eachReleaseTimingGivesTheStageOfItsNameOnRegtest() throws Exception {
        for (MuSigOpenTradeFixture.ReleaseTiming releaseTiming : MuSigOpenTradeFixture.ReleaseTiming.values()) {
            MuSigTrade seller = load(MuSigOpenTradeFixture.Stage.SELLER, Optional.empty());
            MuSigOpenTradeFixture.applyReleaseTiming(seller, releaseTiming);

            MuSigSellerReleaseTiming.Assessment assessment = MuSigSellerReleaseTiming.assess(
                    Optional.ofNullable(seller.depositTxStatusObservable().get()),
                    Boolean.TRUE.equals(seller.depositTxObservationAvailableObservable().get()),
                    false,
                    Optional.of(BitcoinNetwork.REGTEST),
                    Optional.ofNullable(seller.daemonTradeStatusObservable().get()));

            assertThat(assessment.stage()).as(releaseTiming.name())
                    .isEqualTo(MuSigSellerReleaseTiming.Stage.valueOf(releaseTiming.name()));
            assertThat(seller.depositTxId().get()).isEqualTo(MuSigOpenTradeFixture.DEPOSIT_TX_ID);
        }
    }

    @Test
    void theChatLineDelaysAreOptionalAndWithinTheSameBound() {
        Map<String, Function<Function<String, String>, OptionalLong>> readerByProperty = Map.of(
                MuSigOpenTradeFixture.PEER_CHAT_MESSAGE_DELAY_PROPERTY, MuSigOpenTradeFixture::peerChatMessageDelayMs,
                MuSigOpenTradeFixture.MEDIATOR_CHAT_MESSAGE_DELAY_PROPERTY,
                MuSigOpenTradeFixture::mediatorChatMessageDelayMs);
        readerByProperty.forEach((property, reader) -> {
            assertThat(reader.apply(Map.<String, String>of()::get)).as(property).isEmpty();
            assertThat(reader.apply(Map.of(property, " 0 ")::get)).as(property).hasValue(0);
            assertThat(reader.apply(Map.of(property, "20000")::get)).as(property).hasValue(20_000);
            for (String invalid : List.of("-1", "300001", "soon")) {
                assertThatThrownBy(() -> reader.apply(Map.of(property, invalid)::get))
                        .as(property + " " + invalid)
                        .isInstanceOf(IllegalStateException.class);
            }
        });
    }

    // The line is a text of its sender to the user in the trade channel, which the channel accepts as a received line
    @Test
    void aChatLineIsATextOfThePeerOrTheMediatorToTheUser() {
        UserProfile me = MuSigClosedTradeFixture.createUserProfile("HarnessUser", MuSigOfferFixture.createMakerNetworkId());
        UserProfile peer = MuSigClosedTradeFixture.createUserProfile("HarnessPeer", MuSigOfferFixture.createMakerNetworkId());
        UserProfile mediator = MuSigClosedTradeFixture.createUserProfile("HarnessMediator",
                MuSigOfferFixture.createMakerNetworkId());
        UserIdentity myUserIdentity = mock(UserIdentity.class);
        when(myUserIdentity.getId()).thenReturn(me.getId());
        when(myUserIdentity.getUserProfile()).thenReturn(me);
        for (UserProfile sender : List.of(peer, mediator)) {
            MuSigOpenTradeChannel channel = MuSigOpenTradeChannel.create("trade-id", myUserIdentity, Set.of(peer),
                    Optional.of(mediator), Optional.empty(), MuSigDisputeAgentType.MEDIATOR);

            MuSigOpenTradeMessage message = MuSigOpenTradeFixture.chatMessage(channel, sender, NOW);

            assertThat(message.getChatMessageType()).isEqualTo(ChatMessageType.TEXT);
            assertThat(message.getAuthorUserProfileId()).isEqualTo(sender.getId());
            assertThat(message.getReceiverUserProfileId()).isEqualTo(me.getId());
            assertThat(message.getChannelId()).isEqualTo(channel.getId());
            assertThat(message.getTradeId()).isEqualTo("trade-id");
            assertThat(message.getText()).contains(MuSigOpenTradeFixture.CHAT_MESSAGE_TEXT);
            assertThat(channel.addChatMessage(message)).isTrue();
            assertThat(channel.getChatMessages()).containsExactly(message);
        }
    }

    @Test
    void thePropertiesNameTheStageTheAlertAndTheDaemonStatus() {
        assertThat(MuSigOpenTradeFixture.fromProperties(Map.of(
                MuSigOpenTradeFixture.STAGE_PROPERTY, "deposit_wait",
                MuSigOpenTradeFixture.ALERT_PROPERTY, "deposit_timed_out",
                MuSigOpenTradeFixture.DAEMON_STATUS_PROPERTY, " deposit_deadline ")::get))
                .hasValue(new MuSigOpenTradeFixture.Request(MuSigOpenTradeFixture.Stage.DEPOSIT_WAIT, true,
                        Optional.of(MusigdReason.DEPOSIT_TIMED_OUT),
                        Optional.of(MuSigOpenTradeFixture.DaemonStatus.DEPOSIT_DEADLINE)));
        assertThat(MuSigOpenTradeFixture.fromProperties(Map.of(
                MuSigOpenTradeFixture.STAGE_PROPERTY, "setup",
                MuSigOpenTradeFixture.ALERT_PROPERTY, "INSUFFICIENT_FUNDS")::get))
                .hasValue(new MuSigOpenTradeFixture.Request(MuSigOpenTradeFixture.Stage.SETUP, true,
                        Optional.of(MusigdReason.INSUFFICIENT_FUNDS)));
    }

    // The runtime status shows the deposit deadline, the swap due of the daemon or the alert of the Warning path
    @Test
    void theDaemonStatusShowsTheDeadlineTheSwapDueAndTheWarningPath() throws Exception {
        MuSigTrade depositWait = load(MuSigOpenTradeFixture.Stage.DEPOSIT_WAIT, Optional.empty());
        MuSigOpenTradeFixture.applyDaemonStatus(depositWait, MuSigOpenTradeFixture.DaemonStatus.DEPOSIT_DEADLINE);
        assertThat(depositWait.daemonTradeStatusObservable().get().depositDeadline())
                .isEqualTo(MuSigOpenTradeFixture.TIP_HEIGHT + 144);
        assertThat(depositWait.depositTxStatusObservable().get().confirmations()).isZero();
        assertThat(depositWait.depositTxId().get()).isEqualTo(MuSigOpenTradeFixture.DEPOSIT_TX_ID);
        assertThat(MuSigTradeAlert.find(depositWait)).isEmpty();

        MuSigTrade setupPublished = load(MuSigOpenTradeFixture.Stage.SETUP_PUBLISHED, Optional.empty());
        MuSigOpenTradeFixture.applyDaemonStatus(setupPublished, MuSigOpenTradeFixture.DaemonStatus.DEPOSIT_DEADLINE);
        assertThat(setupPublished.getTradeState()).isEqualTo(MuSigTradeState.TAKER_SIGNED_AND_PUBLISHED_DEPOSIT_TX);
        assertThat(setupPublished.isCommitted()).isTrue();
        assertThat(setupPublished.depositTxId().get()).isEqualTo(MuSigOpenTradeFixture.DEPOSIT_TX_ID);
        assertThat(MuSigTradeAlert.find(setupPublished)).isEmpty();

        // A maker in its setup has no txid before the first snapshot, which sets it, as the trade service does
        MuSigTrade makerSetup = load(MuSigOpenTradeFixture.Stage.MAKER_SETUP_CONFIRMED, Optional.empty());
        assertThat(makerSetup.depositTxId().get()).isNull();
        MuSigOpenTradeFixture.applyDaemonStatus(makerSetup, MuSigOpenTradeFixture.DaemonStatus.DEPOSIT_CONFIRMED);
        assertThat(makerSetup.depositTxStatusObservable().get().confirmations()).isEqualTo(1);
        assertThat(makerSetup.depositTxId().get()).isEqualTo(MuSigOpenTradeFixture.DEPOSIT_TX_ID);

        MuSigTrade sellerClosing = load(MuSigOpenTradeFixture.Stage.SELLER_CLOSING, Optional.empty());
        MuSigOpenTradeFixture.applyDaemonStatus(sellerClosing, MuSigOpenTradeFixture.DaemonStatus.SWAP_DUE);
        assertThat(sellerClosing.daemonTradeStatusObservable().get().swapDueTip())
                .isEqualTo(MuSigOpenTradeFixture.TIP_HEIGHT + 44);
        assertThat(MuSigTradeAlert.find(sellerClosing)).isEmpty();

        MuSigTrade warning = load(MuSigOpenTradeFixture.Stage.BUYER, Optional.empty());
        MuSigOpenTradeFixture.applyDaemonStatus(warning, MuSigOpenTradeFixture.DaemonStatus.WARNING);
        assertThat(MuSigTradeAlert.find(warning)).contains(MuSigTradeAlert.DAEMON_STATUS);

        MuSigTrade swapDueReached = load(MuSigOpenTradeFixture.Stage.SELLER_CLOSING, Optional.empty());
        MuSigOpenTradeFixture.applyDaemonStatus(swapDueReached, MuSigOpenTradeFixture.DaemonStatus.SWAP_DUE_REACHED);
        assertThat(swapDueReached.daemonTradeStatusObservable().get().swapDueTip())
                .isLessThan(swapDueReached.depositTxStatusObservable().get().tipHeight());

        MuSigTrade degraded = load(MuSigOpenTradeFixture.Stage.BUYER, Optional.empty());
        MuSigOpenTradeFixture.applyDaemonStatus(degraded, MuSigOpenTradeFixture.DaemonStatus.DEGRADED);
        assertThat(degraded.daemonTradeStatusObservable().get().isOnTheWarningPath()).isFalse();
        assertThat(MuSigTradeAlert.find(degraded)).contains(MuSigTradeAlert.DAEMON_STATUS);

        MuSigTrade reclaiming = load(MuSigOpenTradeFixture.Stage.DEPOSIT_WAIT, Optional.empty());
        MuSigOpenTradeFixture.applyDaemonStatus(reclaiming, MuSigOpenTradeFixture.DaemonStatus.RECLAIMING);
        assertThat(reclaiming.daemonTradeStatusObservable().get().isDepositReclaimStarted()).isTrue();
        assertThat(MuSigTradeAlert.find(reclaiming)).contains(MuSigTradeAlert.DEPOSIT_TIMED_OUT);
    }

    // warning-path.md: a trade which followed to its Warning state shows the block of the next step and no alert; the
    // closures load as stored, and the replaced closure is the closure state of the stored trade
    @Test
    void theWarningPathStagesShowTheWarningTxAndTheClosures() throws Exception {
        MuSigTrade own = load(MuSigOpenTradeFixture.Stage.OWN_WARNING, Optional.empty());
        MuSigOpenTradeFixture.applyDaemonStatus(own, MuSigOpenTradeFixture.DaemonStatus.WARNING);
        assertThat(own.getTradeState()).isEqualTo(MuSigTradeState.OWN_WARNING_TX_POSTED);
        assertThat(own.depositTxStatusObservable().get().findWarningTxHeight())
                .contains(MuSigOpenTradeFixture.TIP_HEIGHT);
        assertThat(MuSigTradeAlert.find(own)).isEmpty();

        MuSigTrade peers = load(MuSigOpenTradeFixture.Stage.PEERS_WARNING, Optional.empty());
        MuSigOpenTradeFixture.applyDaemonStatus(peers, MuSigOpenTradeFixture.DaemonStatus.PEERS_WARNING);
        assertThat(peers.getTradeState()).isEqualTo(MuSigTradeState.PEERS_WARNING_TX_SEEN);
        assertThat(peers.daemonTradeStatusObservable().get().isOnTheWarningPath()).isTrue();
        assertThat(MuSigTradeAlert.find(peers)).isEmpty();

        MuSigTrade unconfirmed = load(MuSigOpenTradeFixture.Stage.OWN_WARNING, Optional.empty());
        MuSigOpenTradeFixture.applyDaemonStatus(unconfirmed, MuSigOpenTradeFixture.DaemonStatus.WARNING_UNCONFIRMED);
        assertThat(unconfirmed.daemonTradeStatusObservable().get().isOnTheWarningPath()).isTrue();
        assertThat(unconfirmed.depositTxStatusObservable().get().findWarningTxHeight()).isEmpty();
        assertThat(MuSigTradeAlert.find(unconfirmed)).isEmpty();

        MuSigTrade deadline = load(MuSigOpenTradeFixture.Stage.PEERS_WARNING, Optional.empty());
        MuSigOpenTradeFixture.applyDaemonStatus(deadline, MuSigOpenTradeFixture.DaemonStatus.PEERS_WARNING_DEADLINE);
        assertThat(deadline.depositTxStatusObservable().get().findWarningTxHeight())
                .contains(MuSigOpenTradeFixture.TIP_HEIGHT - 2);

        assertThat(load(MuSigOpenTradeFixture.Stage.REDIRECT_CLOSED, Optional.empty()).getClosureState())
                .isEqualTo(MuSigTradeState.OWN_REDIRECT_CLOSED_TRADE);
        assertThat(load(MuSigOpenTradeFixture.Stage.CLAIM_CLOSED, Optional.empty()).getClosureState())
                .isEqualTo(MuSigTradeState.PEERS_CLAIM_CLOSED_TRADE);
        assertThat(load(MuSigOpenTradeFixture.Stage.PENALTY_CLOSED, Optional.empty()).getClosureState())
                .isEqualTo(MuSigTradeState.PENALTY_CLOSED_TRADE);

        MuSigTrade replaced = load(MuSigOpenTradeFixture.Stage.REPLACED_CLOSURE, Optional.empty());
        assertThat(replaced.getTradeState()).isEqualTo(MuSigTradeState.SELLER_FORCE_CLOSED_TRADE);
        assertThat(replaced.getClosureState()).isEqualTo(MuSigTradeState.OWN_REDIRECT_CLOSED_TRADE);
    }

    @Test
    void theTimedOutStageIsAFailedTradeWithTheDepositTimeoutAsItsFailure() throws Exception {
        MuSigTrade trade = load(MuSigOpenTradeFixture.Stage.DEPOSIT_TIMED_OUT, Optional.empty());

        assertThat(trade.getTradeState()).isEqualTo(MuSigTradeState.FAILED);
        assertThat(trade.getTradeProtocolFailure()).isEqualTo(TradeProtocolFailure.DEPOSIT_TIMED_OUT);
        assertThat(trade.getErrorMessage()).contains("deposit deadline");
    }

    @Test
    void theUnfundedStageIsAFailedSetupWithTheMissingFundsAsItsFailure() throws Exception {
        MuSigTrade trade = load(MuSigOpenTradeFixture.Stage.SETUP_UNFUNDED, Optional.empty());

        assertThat(trade.getTradeState()).isEqualTo(MuSigTradeState.FAILED);
        assertThat(trade.isCommitted()).isFalse();
        assertThat(trade.getTradeProtocolFailure()).isEqualTo(TradeProtocolFailure.INSUFFICIENT_FUNDS);

        MuSigTrade atPeer = load(MuSigOpenTradeFixture.Stage.PEER_SETUP_UNFUNDED, Optional.empty());
        assertThat(atPeer.getTradeState()).isEqualTo(MuSigTradeState.FAILED_AT_PEER);
        assertThat(atPeer.isCommitted()).isFalse();
        assertThat(atPeer.getPeersTradeProtocolFailure()).isEqualTo(TradeProtocolFailure.INSUFFICIENT_FUNDS);
    }

    @Test
    void theVersionMismatchStageIsAFailedSetupWithTheVersionAsItsFailure() throws Exception {
        MuSigTrade trade = load(MuSigOpenTradeFixture.Stage.SETUP_VERSION_MISMATCH, Optional.empty());

        assertThat(trade.getTradeState()).isEqualTo(MuSigTradeState.FAILED);
        assertThat(trade.isCommitted()).isFalse();
        assertThat(trade.getTradeProtocolFailure()).isEqualTo(TradeProtocolFailure.PROTOCOL_VERSION_MISMATCH);

        MuSigTrade atPeer = load(MuSigOpenTradeFixture.Stage.PEER_SETUP_VERSION_MISMATCH, Optional.empty());
        assertThat(atPeer.getTradeState()).isEqualTo(MuSigTradeState.FAILED_AT_PEER);
        assertThat(atPeer.isCommitted()).isFalse();
        assertThat(atPeer.getPeersTradeProtocolFailure()).isEqualTo(TradeProtocolFailure.PROTOCOL_VERSION_MISMATCH);
    }

    @Test
    void thePeersDepositTimeoutStageIsAFailureAtThePeerBeforeTheCommitPoint() throws Exception {
        MuSigTrade trade = load(MuSigOpenTradeFixture.Stage.PEER_DEPOSIT_TIMED_OUT, Optional.empty());

        assertThat(trade.getTradeState()).isEqualTo(MuSigTradeState.FAILED_AT_PEER);
        assertThat(trade.isCommitted()).isFalse();
        assertThat(trade.getPeersTradeProtocolFailure()).isEqualTo(TradeProtocolFailure.DEPOSIT_TIMED_OUT);
    }

    private static MuSigTrade load(MuSigOpenTradeFixture.Stage stage, Optional<MusigdReason> alertReason)
            throws Exception {
        return MuSigTrade.fromProto(MuSigOpenTradeFixture.create(
                new MuSigOpenTradeFixture.Request(stage, true, alertReason), NOW).trade());
    }

    // The stored trade is read as the application reads it; the screen then shows the step of the stage and the alert
    @Test
    void theStoredTradeLoadsWithTheStageTheAccountDataAndTheAlertOfTheRequest() throws Exception {
        assertLoads(MuSigOpenTradeFixture.Stage.BUYER, true, Optional.empty(), MuSigTradeState.DEPOSIT_TX_CONFIRMED,
                Optional.empty());
        assertLoads(MuSigOpenTradeFixture.Stage.BUYER, false, Optional.of(MusigdReason.FEES_TOO_HIGH),
                MuSigTradeState.DEPOSIT_TX_CONFIRMED, Optional.of(MuSigTradeAlert.FEES_TOO_HIGH));
        assertLoads(MuSigOpenTradeFixture.Stage.SELLER, false, Optional.empty(),
                MuSigTradeState.SELLER_RECEIVED_INITIATED_PAYMENT_MESSAGE, Optional.empty());
        assertLoads(MuSigOpenTradeFixture.Stage.SELLER, true, Optional.of(MusigdReason.FEES_TOO_HIGH),
                MuSigTradeState.SELLER_RECEIVED_INITIATED_PAYMENT_MESSAGE, Optional.of(MuSigTradeAlert.FEES_TOO_HIGH));
        assertLoads(MuSigOpenTradeFixture.Stage.SETUP, true, Optional.of(MusigdReason.FEE_ESTIMATE_STALE),
                MuSigTradeState.TAKER_INITIALIZED_TRADE, Optional.of(MuSigTradeAlert.FEE_ESTIMATE_STALE));
        assertLoads(MuSigOpenTradeFixture.Stage.SETUP, true, Optional.of(MusigdReason.INSUFFICIENT_FUNDS),
                MuSigTradeState.TAKER_INITIALIZED_TRADE, Optional.of(MuSigTradeAlert.INSUFFICIENT_FUNDS));
        assertLoads(MuSigOpenTradeFixture.Stage.DEPOSIT_WAIT, true, Optional.of(MusigdReason.DEPOSIT_TIMED_OUT),
                MuSigTradeState.TAKER_RECEIVED_ACCOUNT_PAYLOAD, Optional.of(MuSigTradeAlert.DEPOSIT_TIMED_OUT));
        assertLoads(MuSigOpenTradeFixture.Stage.SELLER_CLOSING, true, Optional.empty(),
                MuSigTradeState.SELLER_CONFIRMED_PAYMENT_RECEIPT, Optional.empty());
        assertLoads(MuSigOpenTradeFixture.Stage.CUSTOM_PAYOUT_SIGNED, true, Optional.empty(),
                MuSigTradeState.CUSTOM_PAYOUT_SIGNED, Optional.empty());
    }

    // The screen of a signed custom payout (bisq-musig ADR-0006) shows the payout txid in the mediation banner
    @Test
    void theCustomPayoutStageHoldsTheSignedPayout() throws Exception {
        MuSigTrade trade = load(MuSigOpenTradeFixture.Stage.CUSTOM_PAYOUT_SIGNED, Optional.empty());

        assertThat(trade.getTradeState()).isEqualTo(MuSigTradeState.CUSTOM_PAYOUT_SIGNED);
        assertThat(trade.getTradeDispute().getDisputeState()).isEqualTo(MuSigDisputeState.MEDIATION_CLOSED);
        assertThat(trade.getMyself().getCustomPayoutData()
                .flatMap(MuSigCustomPayoutPartyData::getMyCustomPayoutPsbt)
                .map(CustomPayoutPsbt::getTxId))
                .contains(MuSigOpenTradeFixture.CUSTOM_PAYOUT_TX_ID);
    }

    // The daemon statuses of the custom payout stage carry the send state or the conflict which the banner shows
    @Test
    void theCustomPayoutStatusesCarryTheSendStateAndTheConflicts() throws Exception {
        for (MuSigOpenTradeFixture.DaemonStatus daemonStatus : List.of(
                MuSigOpenTradeFixture.DaemonStatus.CUSTOM_PAYOUT_QUEUED,
                MuSigOpenTradeFixture.DaemonStatus.CUSTOM_PAYOUT_SENT,
                MuSigOpenTradeFixture.DaemonStatus.CUSTOM_PAYOUT_REFUSED,
                MuSigOpenTradeFixture.DaemonStatus.CUSTOM_PAYOUT_BEATEN)) {
            MuSigTrade trade = load(MuSigOpenTradeFixture.Stage.CUSTOM_PAYOUT_SIGNED, Optional.empty());
            MuSigOpenTradeFixture.applyDaemonStatus(trade, daemonStatus);
            assertThat(trade.daemonTradeStatusObservable().get().customPayout()
                    .map(MuSigDaemonTradeStatus.CustomPayout::sendState)
                    .map(Enum::name))
                    .as("%s", daemonStatus)
                    .contains(daemonStatus.name().substring("CUSTOM_PAYOUT_".length()));
        }

        MuSigTrade conflictingSwap = load(MuSigOpenTradeFixture.Stage.CUSTOM_PAYOUT_SIGNED, Optional.empty());
        MuSigOpenTradeFixture.applyDaemonStatus(conflictingSwap, MuSigOpenTradeFixture.DaemonStatus.CONFLICTING_SWAP);
        assertThat(conflictingSwap.daemonTradeStatusObservable().get().isConflictingSwap()).isTrue();

        MuSigTrade conflictingCustomPayout = load(MuSigOpenTradeFixture.Stage.CUSTOM_PAYOUT_SIGNED, Optional.empty());
        MuSigOpenTradeFixture.applyDaemonStatus(conflictingCustomPayout,
                MuSigOpenTradeFixture.DaemonStatus.CONFLICTING_CUSTOM_PAYOUT);
        assertThat(conflictingCustomPayout.daemonTradeStatusObservable().get().isConflictingCustomPayout()).isTrue();
    }

    // The banner variants of a signed payout: the peer's PSBT of another transaction, and the trade closed with it
    @Test
    void theMismatchAndTheClosedStagesHoldTheSignedPayout() throws Exception {
        MuSigTrade mismatch = load(MuSigOpenTradeFixture.Stage.CUSTOM_PAYOUT_MISMATCH, Optional.empty());
        assertThat(mismatch.getTradeState()).isEqualTo(MuSigTradeState.CUSTOM_PAYOUT_SIGNED);
        assertThat(mismatch.getMyself().getCustomPayoutData()
                .flatMap(MuSigCustomPayoutPartyData::getMyCustomPayoutPsbt)
                .map(CustomPayoutPsbt::getTxId))
                .contains(MuSigOpenTradeFixture.CUSTOM_PAYOUT_TX_ID);
        assertThat(mismatch.getPeer().getCustomPayoutData()
                .flatMap(MuSigCustomPayoutPartyData::getPeersCustomPayoutPsbt)
                .map(PeerCustomPayoutPsbt::getTxId))
                .contains(MuSigOpenTradeFixture.PEERS_CUSTOM_PAYOUT_TX_ID);

        MuSigTrade closed = load(MuSigOpenTradeFixture.Stage.CUSTOM_PAYOUT_CLOSED, Optional.empty());
        assertThat(closed.getTradeState()).isEqualTo(MuSigTradeState.CUSTOM_PAYOUT_CLOSED_TRADE);
        assertThat(closed.getMyself().getCustomPayoutData()).isPresent();
    }

    // The acceptance kept with the alert: the step of the acceptance with the decision ALERT on the mediation result
    @Test
    void theAlertStageKeepsTheAcceptanceWithTheAlert() throws Exception {
        MuSigTrade trade = load(MuSigOpenTradeFixture.Stage.MEDIATION_RESULT_ALERT, Optional.empty());

        assertThat(trade.getTradeDispute().getDisputeState()).isEqualTo(MuSigDisputeState.MEDIATION_CLOSED);
        assertThat(trade.getTradeDispute().toProto(false).hasMuSigMediationResult()).isTrue();
        assertThat(trade.findDaemonProblem()).hasValueSatisfying(problem -> {
            assertThat(problem.getStep()).isEqualTo(MediationResultAcceptedEvent.class.getSimpleName());
            assertThat(problem.getDecision()).isEqualTo(MuSigStepDecision.ALERT);
        });
        assertThat(MuSigTradeAlert.find(trade)).contains(MuSigTradeAlert.STEP_REFUSED);
    }

    // The alert while the signature of an earlier call may exist: the rejection is held until the reconciliation ends
    // the doubt, and a stored live status without a payout does not lift it
    @Test
    void theAlertInDoubtStageHoldsTheRejection() throws Exception {
        MuSigTrade trade = load(MuSigOpenTradeFixture.Stage.MEDIATION_RESULT_ALERT_IN_DOUBT, Optional.empty());

        assertThat(trade.getTradeDispute().getDisputeState()).isEqualTo(MuSigDisputeState.MEDIATION_CLOSED);
        assertThat(MuSigCustomPayoutEligibility.isAcceptanceAlertInDoubt(trade)).isTrue();
        assertThat(MuSigCustomPayoutEligibility.mayHoldUnrecordedSignatureOfTheResult(trade)).isTrue();
        trade.setDaemonTradeStatus(new MuSigDaemonTradeStatus(MuSigDaemonTradeStatus.Status.LIVE, "Deposit",
                Optional.empty(), 1, 0, MuSigDaemonTradeStatus.DepositTimeout.NONE, 0));
        assertThat(MuSigCustomPayoutEligibility.isAcceptanceAlertInDoubt(trade)).isTrue();
        assertThat(MuSigCustomPayoutEligibility.mayHoldUnrecordedSignatureOfTheResult(trade)).isTrue();
        assertThat(MuSigCustomPayoutEligibility.isAcceptanceAlertInDoubt(
                load(MuSigOpenTradeFixture.Stage.MEDIATION_RESULT_ALERT, Optional.empty()))).isFalse();
    }

    // The payment steps of a crypto market: the buyer of Bitcoin pays in XMR, and both traders have Monero accounts
    @Test
    void theXmrMarketStoresAnXmrTradeWithMoneroAccounts() throws Exception {
        Map<String, String> properties = Map.of(MuSigOpenTradeFixture.STAGE_PROPERTY, "buyer",
                MuSigOpenTradeFixture.MARKET_PROPERTY, "xmr");
        MuSigOpenTradeFixture.Request request = MuSigOpenTradeFixture.fromProperties(properties::get).orElseThrow();
        assertThat(request.market()).isEqualTo(MuSigOfferFixture.MarketChoice.XMR);
        assertThatThrownBy(() -> MuSigOpenTradeFixture.fromProperties(Map.of(MuSigOpenTradeFixture.STAGE_PROPERTY,
                "buyer", MuSigOpenTradeFixture.MARKET_PROPERTY, "eur")::get))
                .isInstanceOf(IllegalStateException.class);

        for (boolean isBuyer : List.of(true, false)) {
            MuSigOpenTradeFixture.Stage stage = isBuyer ? MuSigOpenTradeFixture.Stage.BUYER
                    : MuSigOpenTradeFixture.Stage.SELLER;
            MuSigTrade trade = MuSigTrade.fromProto(MuSigOpenTradeFixture.create(new MuSigOpenTradeFixture.Request(
                    stage, true, Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty(),
                    MuSigOfferFixture.MarketChoice.XMR), NOW).trade());

            assertThat(trade.getContract().getOffer().getMarket().isBaseCurrencyBitcoin()).isFalse();
            assertThat(trade.getContract().getOffer().getMarket().getBaseCurrencyCode()).isEqualTo("XMR");
            assertThat(trade.isBuyer()).isEqualTo(isBuyer);
            // The display direction of the maker's offer is the one of Bitcoin: the maker of a buying taker sells
            assertThat(trade.getContract().getOffer().getDisplayDirection().isSell()).isEqualTo(isBuyer);
            assertThat(trade.getMyself().getAccountPayload()).containsInstanceOf(MoneroAccountPayload.class);
            assertThat(trade.getPeer().getAccountPayload()).containsInstanceOf(MoneroAccountPayload.class);
        }
    }

    // The screen of a mediation result: the case is closed with a custom payout which the buyer can accept
    @Test
    void theMediationResultStageHoldsACustomPayoutResult() throws Exception {
        bisq.trade.protobuf.Trade stored = MuSigOpenTradeFixture.create(new MuSigOpenTradeFixture.Request(
                MuSigOpenTradeFixture.Stage.MEDIATION_RESULT, true, Optional.empty()), NOW).trade();
        assertThat(stored.getMuSigTrade().getTradeDispute().hasMuSigMediationResult()).isTrue();

        // The trade reads the result which the fixture set by field names
        MuSigTrade trade = MuSigTrade.fromProto(stored);
        assertThat(trade.getTradeState()).isEqualTo(MuSigTradeState.DEPOSIT_TX_CONFIRMED);
        assertThat(trade.getTradeDispute().getDisputeState()).isEqualTo(MuSigDisputeState.MEDIATION_CLOSED);
        assertThat(trade.getTradeDispute().toProto(false).hasMuSigMediationResult()).isTrue();
        assertThat(trade.getMyself().getCustomPayoutData()).isEmpty();
    }

    // The mediation result with damaged stored rates: the trade loads with the closed case, and no rate can be read
    @Test
    void theDamagedRatesStageHoldsTheResultAndNoReadableRate() throws Exception {
        MuSigTrade trade = MuSigTrade.fromProto(MuSigOpenTradeFixture.create(new MuSigOpenTradeFixture.Request(
                MuSigOpenTradeFixture.Stage.MEDIATION_RESULT_RATES_DAMAGED, true, Optional.empty()), NOW).trade());

        assertThat(trade.getTradeState()).isEqualTo(MuSigTradeState.DEPOSIT_TX_CONFIRMED);
        assertThat(trade.getTradeDispute().getDisputeState()).isEqualTo(MuSigDisputeState.MEDIATION_CLOSED);
        assertThat(trade.getTradeDispute().toProto(false).hasMuSigMediationResult()).isTrue();
        assertThatThrownBy(trade::getFeeRates).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void thePropertyNamesTheAcceptanceOfTheMediationResult() {
        Map<String, String> properties = Map.of(MuSigOpenTradeFixture.STAGE_PROPERTY, "mediation_result",
                MuSigOpenTradeFixture.CUSTOM_PAYOUT_ACCEPTANCE_PROPERTY, "refused_fee_too_low");

        assertThat(MuSigOpenTradeFixture.fromProperties(properties::get))
                .map(MuSigOpenTradeFixture.Request::customPayoutAcceptance)
                .contains(Optional.of(MuSigCustomPayoutAcceptance.REFUSED_FEE_TOO_LOW));
        assertThatThrownBy(() -> MuSigOpenTradeFixture.fromProperties(Map.of(MuSigOpenTradeFixture.STAGE_PROPERTY,
                "mediation_result", MuSigOpenTradeFixture.CUSTOM_PAYOUT_ACCEPTANCE_PROPERTY, "maybe")::get))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void thePropertyNamesTheOutcomeOfTheOwnWarningTxWithAnOptionalReason() {
        assertThat(MuSigOpenTradeFixture.fromProperties(Map.of(MuSigOpenTradeFixture.STAGE_PROPERTY, "buyer",
                        MuSigOpenTradeFixture.OWN_WARNING_TX_OUTCOME_PROPERTY, "refused:insufficient_funds")::get))
                .map(MuSigOpenTradeFixture.Request::ownWarningTxOutcome)
                .contains(Optional.of(new MuSigOwnWarningTxOutcome(MuSigOwnWarningTxOutcome.Status.REFUSED,
                        Optional.of(MusigdReason.INSUFFICIENT_FUNDS))));
        assertThat(MuSigOpenTradeFixture.parseOwnWarningTxOutcome("maybe_posted"))
                .contains(new MuSigOwnWarningTxOutcome(MuSigOwnWarningTxOutcome.Status.MAYBE_POSTED, Optional.empty()));
        assertThat(MuSigOpenTradeFixture.parseOwnWarningTxOutcome("refused:tx_not_yet_valid@800099"))
                .contains(MuSigOwnWarningTxOutcome.refused(Optional.of(MusigdReason.TX_NOT_YET_VALID),
                        Optional.of(800_099)));
        assertThat(MuSigOpenTradeFixture.parseOwnWarningTxOutcome(" ")).isEmpty();
        assertThatThrownBy(() -> MuSigOpenTradeFixture.parseOwnWarningTxOutcome("refused:maybe"))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> MuSigOpenTradeFixture.parseOwnWarningTxOutcome("refused@tip"))
                .isInstanceOf(IllegalStateException.class);
    }

    // The deposit of DEPOSIT_RECENT has two confirmations: in dev mode the own Warning Tx is not offered yet
    @Test
    void aRecentDepositHasTwoConfirmations() throws Exception {
        MuSigTrade trade = load(MuSigOpenTradeFixture.Stage.BUYER, Optional.empty());
        MuSigOpenTradeFixture.applyDaemonStatus(trade, MuSigOpenTradeFixture.DaemonStatus.DEPOSIT_RECENT);

        assertThat(trade.depositTxStatusObservable().get().confirmations()).isEqualTo(2);
        assertThat(trade.depositTxStatusObservable().get().tipHeight()).isEqualTo(MuSigOpenTradeFixture.TIP_HEIGHT);
    }

    // The maker stages: the seller as maker in its setup with the confirmed DepositTx, the seller as maker after its
    // own confirmation without and with the buyer's payment message held under a halt of trading, and the buyer's wait
    @Test
    void theMakerStagesAndThePaidBuyerLoad() throws Exception {
        assertLoads(MuSigOpenTradeFixture.Stage.MAKER_SETUP_CONFIRMED, false, Optional.empty(),
                MuSigTradeState.MAKER_INITIALIZED_TRADE_AND_CREATED_NONCE_SHARES, Optional.empty());
        assertLoads(MuSigOpenTradeFixture.Stage.MAKER_SELLER, false, Optional.empty(),
                MuSigTradeState.DEPOSIT_TX_CONFIRMED, Optional.empty());
        assertLoads(MuSigOpenTradeFixture.Stage.MAKER_SELLER_HELD_PAYMENT, true, Optional.empty(),
                MuSigTradeState.DEPOSIT_TX_CONFIRMED, Optional.empty());
        assertLoads(MuSigOpenTradeFixture.Stage.MAKER_SELLER_BANNED_PEER, true, Optional.empty(),
                MuSigTradeState.DEPOSIT_TX_CONFIRMED, Optional.empty());
        assertLoads(MuSigOpenTradeFixture.Stage.BUYER_PAID, true, Optional.empty(),
                MuSigTradeState.BUYER_INITIATED_PAYMENT, Optional.empty());
        assertLoads(MuSigOpenTradeFixture.Stage.BUYER_PAID_OWN_BAN, true, Optional.empty(),
                MuSigTradeState.BUYER_INITIATED_PAYMENT, Optional.empty());
        assertLoads(MuSigOpenTradeFixture.Stage.BUYER_PAID_PEER_BAN, true, Optional.empty(),
                MuSigTradeState.BUYER_INITIATED_PAYMENT, Optional.empty());
        assertLoads(MuSigOpenTradeFixture.Stage.SETUP_PEER_BAN, false, Optional.empty(),
                MuSigTradeState.TAKER_INITIALIZED_TRADE, Optional.empty());
    }

    // The stage of an acceptance in doubt must keep the doubt at the start, so that the screen shows it: the trade
    // service ends a doubt at once when the acceptance can no longer be signed, which a contract without a mediator
    // or a mediation result without a valid signature of the mediator means (MuSigAcceptanceDoubt.isImpossibleForGood)
    // Both markets of the open trade fixture, so that MARKET=XMR does not show the screen of an ended doubt
    @Test
    void theInDoubtStageHasAMediationResultWhichTheMediatorOfTheContractSigned() throws Exception {
        for (MuSigOfferFixture.MarketChoice market : List.of(MuSigOfferFixture.MarketChoice.USD,
                MuSigOfferFixture.MarketChoice.XMR)) {
            MuSigOpenTradeFixture.OpenTrade openTrade = MuSigOpenTradeFixture.create(new MuSigOpenTradeFixture.Request(
                    MuSigOpenTradeFixture.Stage.MEDIATION_RESULT_ALERT_IN_DOUBT, true, Optional.empty(),
                    Optional.empty(), Optional.empty(), Optional.empty(), market), NOW);
            MuSigTrade trade = MuSigTrade.fromProto(openTrade.trade());

            assertThat(trade.getContract().getMediator()).as(market.name()).isPresent();
            assertThat(trade.getTradeDispute().getMediationResultSignature()).as(market.name()).isPresent();
            assertThat(MuSigCustomPayoutEligibility.canSign(trade)).as(market.name()).isTrue();
            assertThat(MuSigAcceptanceDoubt.isImpossibleForGood(trade)).as(market.name()).isFalse();
            assertThat(trade.findDaemonProblem()).as(market.name()).isPresent();
        }
    }

    // The own ban stage bans the profile of the trade, which BannedUserService matches by the ID of its network ID,
    // and queues no message
    @Test
    void theOwnBanStageBansTheProfileOfTheTrade() throws Exception {
        MuSigOpenTradeFixture.OpenTrade banned = MuSigOpenTradeFixture.create(new MuSigOpenTradeFixture.Request(
                MuSigOpenTradeFixture.Stage.BUYER_PAID_OWN_BAN, true, Optional.empty()), NOW);
        MuSigTrade trade = MuSigTrade.fromProto(banned.trade());

        assertThat(banned.haltsTrading()).isFalse();
        assertThat(banned.bannedUserProfile()).hasValueSatisfying(profile ->
                assertThat(profile.getId()).isEqualTo(trade.getMyIdentity().getNetworkId().getId()));
        assertThat(trade.getEventQueue()).isEmpty();
    }

    // The peer ban stages ban the peer and queue no message: a banned peer sends nothing
    @Test
    void thePeerBanStagesBanThePeerWithoutAHeldMessage() throws Exception {
        for (MuSigOpenTradeFixture.Stage stage : List.of(MuSigOpenTradeFixture.Stage.BUYER_PAID_PEER_BAN,
                MuSigOpenTradeFixture.Stage.SETUP_PEER_BAN)) {
            MuSigOpenTradeFixture.OpenTrade banned = MuSigOpenTradeFixture.create(new MuSigOpenTradeFixture.Request(
                    stage, true, Optional.empty()), NOW);
            MuSigTrade trade = MuSigTrade.fromProto(banned.trade());

            assertThat(banned.haltsTrading()).as(stage.name()).isFalse();
            assertThat(banned.bannedUserProfile()).as(stage.name()).hasValueSatisfying(profile ->
                    assertThat(profile.getId()).isEqualTo(trade.getPeer().getNetworkId().getId()));
            assertThat(trade.getEventQueue()).as(stage.name()).isEmpty();
            assertThat(trade.getTradeState()).as(stage.name()).isEqualTo(stage.state);
        }
    }

    @Test
    void onlyTheHeldPaymentStageQueuesThePaymentMessageOfThePeerAndHaltsTrading() throws Exception {
        MuSigOpenTradeFixture.OpenTrade held = MuSigOpenTradeFixture.create(new MuSigOpenTradeFixture.Request(
                MuSigOpenTradeFixture.Stage.MAKER_SELLER_HELD_PAYMENT, true, Optional.empty()), NOW);
        MuSigTrade trade = MuSigTrade.fromProto(held.trade());

        assertThat(held.haltsTrading()).isTrue();
        assertThat(held.bannedUserProfile()).isEmpty();
        assertThat(trade.getEventQueue()).singleElement()
                .isInstanceOfSatisfying(PaymentInitiatedMessage_E.class, message -> {
                    assertThat(message.getSender()).isEqualTo(trade.getPeer().getNetworkId());
                    assertThat(message.getReceiver()).isEqualTo(trade.getMyIdentity().getNetworkId());
                });

        MuSigOpenTradeFixture.OpenTrade notHeld = MuSigOpenTradeFixture.create(new MuSigOpenTradeFixture.Request(
                MuSigOpenTradeFixture.Stage.MAKER_SELLER, true, Optional.empty()), NOW);
        assertThat(notHeld.haltsTrading()).isFalse();
        assertThat(notHeld.bannedUserProfile()).isEmpty();
        assertThat(MuSigTrade.fromProto(notHeld.trade()).getEventQueue()).isEmpty();
    }

    // The banned peer stage queues the same message E and bans the peer instead of halting trading
    @Test
    void theBannedPeerStageQueuesThePaymentMessageOfThePeerAndBansThePeer() throws Exception {
        MuSigOpenTradeFixture.OpenTrade banned = MuSigOpenTradeFixture.create(new MuSigOpenTradeFixture.Request(
                MuSigOpenTradeFixture.Stage.MAKER_SELLER_BANNED_PEER, true, Optional.empty()), NOW);
        MuSigTrade trade = MuSigTrade.fromProto(banned.trade());

        assertThat(banned.bannedUserProfile()).contains(banned.peerUserProfile());
        assertThat(banned.haltsTrading()).isFalse();
        assertThat(trade.getEventQueue()).singleElement()
                .isInstanceOfSatisfying(PaymentInitiatedMessage_E.class, message ->
                        assertThat(message.getSender()).isEqualTo(trade.getPeer().getNetworkId()));
        // BannedUserService.isUserProfileBanned matches the ban of this profile by its ID
        assertThat(banned.peerUserProfile().getId()).isEqualTo(trade.getPeer().getNetworkId().getId());
    }

    @Test
    void theHaltOfTradingIsAValidEmergencyAlertWhichHaltsTrading() {
        String profileId = MuSigClosedTradeFixture.createUserProfile("HarnessPeer",
                MuSigOfferFixture.createMakerNetworkId()).getId();
        AuthorizedAlertData halt = MuSigOpenTradeFixture.haltOfTrading(profileId);

        assertThat(AuthorizedAlertDataUtils.isTradingHalted(Stream.of(halt), AppType.DESKTOP)).isTrue();
    }

    // DEPOSIT_CONFIRMED gives the DepositTx one confirmation also in a setup state
    @Test
    void aConfirmedDepositHasOneConfirmationAlsoInASetupState() throws Exception {
        MuSigTrade trade = load(MuSigOpenTradeFixture.Stage.MAKER_SETUP_CONFIRMED, Optional.empty());
        MuSigOpenTradeFixture.applyDaemonStatus(trade, MuSigOpenTradeFixture.DaemonStatus.DEPOSIT_CONFIRMED);

        assertThat(trade.depositTxStatusObservable().get().confirmations()).isEqualTo(1);
        assertThat(trade.depositTxStatusObservable().get().isConfirmed()).isTrue();
    }

    // The INSUFFICIENT_FUNDS banner of the harness shows the amounts which musigd names
    @Test
    void anUnfundedSetupNamesTheReserveShortfall() throws Exception {
        MuSigTrade unfunded = load(MuSigOpenTradeFixture.Stage.SETUP, Optional.of(MusigdReason.INSUFFICIENT_FUNDS));
        MuSigTrade stale = load(MuSigOpenTradeFixture.Stage.SETUP, Optional.of(MusigdReason.FEE_ESTIMATE_STALE));

        assertThat(unfunded.findDaemonProblem().flatMap(MuSigDaemonProblem::getReserveShortfall))
                .contains(new MusigdReserveShortfall(MuSigOpenTradeFixture.RESERVE_SATS,
                        MuSigOpenTradeFixture.MISSING_SATS));
        assertThat(stale.findDaemonProblem().flatMap(MuSigDaemonProblem::getReserveShortfall)).isEmpty();
    }

    @Test
    void theOpenTradeSharesTheStoreFileWithTheClosedTrades(@TempDir Path appDataDir) throws Exception {
        MuSigOpenTradeFixture.OpenTrade openTrade = MuSigOpenTradeFixture.create(
                new MuSigOpenTradeFixture.Request(MuSigOpenTradeFixture.Stage.BUYER, true, Optional.empty()), NOW);
        bisq.trade.protobuf.MuSigTradeStore.Builder store = MuSigClosedTradeFixture.createStore(2, NOW).toBuilder();
        MuSigOpenTradeFixture.addTo(store, openTrade);

        assertThat(MuSigClosedTradeFixture.writeStoreIfAbsent(appDataDir, store.build())).isTrue();

        bisq.trade.protobuf.MuSigTradeStore proto;
        try (InputStream inputStream = Files.newInputStream(MuSigClosedTradeFixture.storeFile(appDataDir))) {
            proto = Any.parseDelimitedFrom(inputStream).unpack(bisq.trade.protobuf.MuSigTradeStore.class);
        }
        assertThat(proto.getTradeByIdMap()).containsOnlyKeys(openTrade.tradeId());
        assertThat(proto.getClosedTradesList()).hasSize(2);
        assertThat(proto.getTradeIdsList()).hasSize(3).contains(openTrade.tradeId());
    }

    private static void assertLoads(MuSigOpenTradeFixture.Stage stage,
                                    boolean hasPeerAccountData,
                                    Optional<MusigdReason> alertReason,
                                    MuSigTradeState expectedState,
                                    Optional<MuSigTradeAlert> expectedAlert) throws Exception {
        MuSigOpenTradeFixture.OpenTrade openTrade = MuSigOpenTradeFixture.create(
                new MuSigOpenTradeFixture.Request(stage, hasPeerAccountData, alertReason), NOW);

        MuSigTrade trade = MuSigTrade.fromProto(openTrade.trade());

        assertThat(trade.getId()).isEqualTo(openTrade.tradeId());
        assertThat(trade.getTradeState()).isEqualTo(expectedState);
        assertThat(trade.isTaker()).isEqualTo(stage.isTaker);
        assertThat(trade.isBuyer()).isEqualTo(stage.isBuyer);
        assertThat(trade.isCommitted()).isEqualTo(stage.isCommitted());
        assertThat(trade.getDepositSigningStartedDate().isPresent()).isEqualTo(stage.isCommitted());
        assertThat(trade.getMyself().getAccountPayload()).isPresent();
        assertThat(trade.getPeer().getAccountPayload().isPresent()).isEqualTo(hasPeerAccountData);
        // The kept step names an event of the trade protocol, as a daemon problem of a real step does
        Class<?> expectedStep = switch (stage) {
            case SETUP, SETUP_PEER_BAN, SETUP_UNFUNDED, PEER_SETUP_UNFUNDED, SETUP_VERSION_MISMATCH,
                 PEER_SETUP_VERSION_MISMATCH, PEER_DEPOSIT_TIMED_OUT -> MuSigTakeOfferEvent.class;
            case DEPOSIT_WAIT, DEPOSIT_TIMED_OUT, SETUP_PUBLISHED -> PublishDepositTxEvent.class;
            case SELLER_CLOSING, REPLACED_CLOSURE -> SellersCloseTradeTimeoutEvent.class;
            case BUYER, SELLER, OWN_WARNING, PEERS_WARNING, REDIRECT_CLOSED, CLAIM_CLOSED, PENALTY_CLOSED,
                 MAKER_SETUP_CONFIRMED, MAKER_SELLER, MAKER_SELLER_HELD_PAYMENT, MAKER_SELLER_BANNED_PEER, BUYER_PAID,
                 BUYER_PAID_OWN_BAN, BUYER_PAID_PEER_BAN ->
                    DepositTxConfirmedEvent.class;
            case CUSTOM_PAYOUT_SIGNED, MEDIATION_RESULT, MEDIATION_RESULT_ALERT, MEDIATION_RESULT_ALERT_IN_DOUBT,
                 CUSTOM_PAYOUT_MISMATCH,
                 CUSTOM_PAYOUT_CLOSED, MEDIATION_RESULT_RATES_DAMAGED -> MediationResultAcceptedEvent.class;
        };
        assertThat(trade.findDaemonProblem().map(MuSigDaemonProblem::getStep))
                .isEqualTo(alertReason.map(reason -> expectedStep.getSimpleName()));
        assertThat(trade.getPeer().getNetworkId()).isEqualTo(openTrade.peerUserProfile().getNetworkId());
        assertThat(trade.getContract().getMaker().getNetworkId().equals(openTrade.peerUserProfile().getNetworkId()))
                .isEqualTo(stage.isTaker);
        assertThat(MuSigTradeAlert.find(trade)).isEqualTo(expectedAlert);
    }
}

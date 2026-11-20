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

import bisq.common.mu_sig.MusigdReason;
import bisq.common.mu_sig.MusigdReserveShortfall;
import bisq.trade.MuSigDisputeState;
import bisq.trade.exceptions.TradeProtocolFailure;
import bisq.trade.mu_sig.MuSigCustomPayoutPartyData;
import bisq.trade.mu_sig.MuSigDaemonProblem;
import bisq.trade.mu_sig.MuSigTrade;
import bisq.trade.mu_sig.MuSigTradeAlert;
import bisq.trade.mu_sig.events.blockchain.DepositTxConfirmedEvent;
import bisq.trade.mu_sig.events.mediation.MediationResultAcceptedEvent;
import bisq.trade.mu_sig.events.seller.SellersCloseTradeTimeoutEvent;
import bisq.trade.mu_sig.events.taker.MuSigTakeOfferEvent;
import bisq.trade.mu_sig.events.taker.PublishDepositTxEvent;
import bisq.trade.mu_sig.messages.grpc.CustomPayoutPsbt;
import bisq.trade.mu_sig.protocol.MuSigTradeState;
import com.google.protobuf.Any;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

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
    void thePropertiesNameTheDaemonStatusAndTheAlertsOfWp12e() {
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

    // The screen of a signed custom payout (ADR-0006) shows the payout txid in the mediation banner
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

    // RP-30: the INSUFFICIENT_FUNDS banner of the harness shows the amounts which musigd names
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
        assertThat(trade.isTaker()).isTrue();
        assertThat(trade.isBuyer()).isEqualTo(stage.isBuyer);
        assertThat(trade.isCommitted()).isEqualTo(stage.isCommitted());
        assertThat(trade.getDepositSigningStartedDate().isPresent()).isEqualTo(stage.isCommitted());
        assertThat(trade.getMyself().getAccountPayload()).isPresent();
        assertThat(trade.getPeer().getAccountPayload().isPresent()).isEqualTo(hasPeerAccountData);
        // The kept step names an event of the trade protocol, as a daemon problem of a real step does
        Class<?> expectedStep = switch (stage) {
            case SETUP, SETUP_UNFUNDED, PEER_SETUP_UNFUNDED, PEER_DEPOSIT_TIMED_OUT -> MuSigTakeOfferEvent.class;
            case DEPOSIT_WAIT, DEPOSIT_TIMED_OUT -> PublishDepositTxEvent.class;
            case SELLER_CLOSING -> SellersCloseTradeTimeoutEvent.class;
            case BUYER, SELLER -> DepositTxConfirmedEvent.class;
            case CUSTOM_PAYOUT_SIGNED -> MediationResultAcceptedEvent.class;
        };
        assertThat(trade.findDaemonProblem().map(MuSigDaemonProblem::getStep))
                .isEqualTo(alertReason.map(reason -> expectedStep.getSimpleName()));
        assertThat(trade.getContract().getMaker().getNetworkId())
                .isEqualTo(openTrade.peerUserProfile().getNetworkId());
        assertThat(MuSigTradeAlert.find(trade)).isEqualTo(expectedAlert);
    }
}

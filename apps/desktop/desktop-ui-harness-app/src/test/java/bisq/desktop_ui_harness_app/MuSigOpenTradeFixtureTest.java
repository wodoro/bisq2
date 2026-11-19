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
import bisq.trade.mu_sig.MuSigDaemonProblem;
import bisq.trade.mu_sig.MuSigTrade;
import bisq.trade.mu_sig.MuSigTradeAlert;
import bisq.trade.mu_sig.events.blockchain.DepositTxConfirmedEvent;
import bisq.trade.mu_sig.events.taker.MuSigTakeOfferEvent;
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
                MuSigOpenTradeFixture.ALERT_PROPERTY, "INSUFFICIENT_FUNDS")::get))
                .isInstanceOf(IllegalStateException.class);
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
        assertThat(trade.isBuyer()).isEqualTo(stage != MuSigOpenTradeFixture.Stage.SELLER);
        assertThat(trade.isCommitted()).isEqualTo(stage != MuSigOpenTradeFixture.Stage.SETUP);
        assertThat(trade.getDepositSigningStartedDate().isPresent()).isEqualTo(stage != MuSigOpenTradeFixture.Stage.SETUP);
        assertThat(trade.getMyself().getAccountPayload()).isPresent();
        assertThat(trade.getPeer().getAccountPayload().isPresent()).isEqualTo(hasPeerAccountData);
        // The kept step names an event of the trade protocol, as a daemon problem of a real step does
        Class<?> expectedStep = stage == MuSigOpenTradeFixture.Stage.SETUP
                ? MuSigTakeOfferEvent.class
                : DepositTxConfirmedEvent.class;
        assertThat(trade.findDaemonProblem().map(MuSigDaemonProblem::getStep))
                .isEqualTo(alertReason.map(reason -> expectedStep.getSimpleName()));
        assertThat(trade.getContract().getMaker().getNetworkId())
                .isEqualTo(openTrade.peerUserProfile().getNetworkId());
        assertThat(MuSigTradeAlert.find(trade)).isEqualTo(expectedAlert);
    }
}

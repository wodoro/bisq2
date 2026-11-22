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

import bisq.trade.protobuf.TradeStatus;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class MuSigDaemonTradeStatusTest {
    @Test
    void theDaemonNamesAreMapped() {
        assertThat(status("setup").status()).isEqualTo(MuSigDaemonTradeStatus.Status.SETUP);
        assertThat(status("live").status()).isEqualTo(MuSigDaemonTradeStatus.Status.LIVE);
        assertThat(status("degraded").status()).isEqualTo(MuSigDaemonTradeStatus.Status.DEGRADED);
        assertThat(status("aborted").status()).isEqualTo(MuSigDaemonTradeStatus.Status.ABORTED);
        assertThat(status("unloadable").status()).isEqualTo(MuSigDaemonTradeStatus.Status.UNLOADABLE);
    }

    // The proto says that new values may be added
    @Test
    void aStatusOfANewerDaemonIsUnknown() {
        assertThat(status("paused").status()).isEqualTo(MuSigDaemonTradeStatus.Status.UNKNOWN);
        assertThat(status("").status()).isEqualTo(MuSigDaemonTradeStatus.Status.UNKNOWN);
        assertThat(status("LIVE").status()).isEqualTo(MuSigDaemonTradeStatus.Status.UNKNOWN);
    }

    @Test
    void stateErrorStateAndSequenceAreKept() {
        MuSigDaemonTradeStatus status = MuSigDaemonTradeStatus.fromProto(TradeStatus.newBuilder()
                .setTradeId("trade")
                .setStatus("live")
                .setState("Deposit")
                .setErrorState("Reorged")
                .setStateSeq(7)
                .build());

        assertThat(status.state()).isEqualTo("Deposit");
        assertThat(status.errorState()).contains("Reorged");
        assertThat(status.stateSeq()).isEqualTo(7);
        assertThat(status("live").errorState()).isEmpty();
    }

    // TradeStatus.customPayout (ADR-0006): absent until SignCustomPayoutTx signed
    @Test
    void theCustomPayoutIsReadWithItsSendState() {
        assertThat(status("live").customPayout()).isEmpty();

        MuSigDaemonTradeStatus status = MuSigDaemonTradeStatus.fromProto(TradeStatus.newBuilder()
                .setStatus("live")
                .setState("CustomPayoutSigned")
                .setCustomPayout(customPayout("SENT").setFinalized(true))
                .build());

        assertThat(status.customPayout()).contains(new MuSigDaemonTradeStatus.CustomPayout("ab".repeat(32),
                119_000, 79_000, 1_000, true, MuSigDaemonTradeStatus.SendState.SENT));
        for (String name : List.of("SIGNED", "QUEUED", "REFUSED", "BEATEN")) {
            assertThat(sendState(name).name()).isEqualTo(name);
        }
    }

    // The proto: new values may be added, and a client treats an unknown value as QUEUED
    @Test
    void anUnknownSendStateReadsAsQueued() {
        assertThat(sendState("DROPPED")).isEqualTo(MuSigDaemonTradeStatus.SendState.QUEUED);
        assertThat(sendState("")).isEqualTo(MuSigDaemonTradeStatus.SendState.QUEUED);
        assertThat(sendState("sent")).isEqualTo(MuSigDaemonTradeStatus.SendState.QUEUED);
    }

    // A uint64 above Long.MAX_VALUE arrives negative; it is kept as the largest value, so a check against the pot fails
    @Test
    void customPayoutAmountsAboveTheLongRangeAreKeptAsTheLargestValue() {
        MuSigDaemonTradeStatus status = MuSigDaemonTradeStatus.fromProto(TradeStatus.newBuilder()
                .setStatus("live")
                .setCustomPayout(customPayout("SIGNED").setBuyersPayoutAmountIncludingFee(-1)
                        .setFeeRate(-5))
                .build());

        MuSigDaemonTradeStatus.CustomPayout payout = status.customPayout().orElseThrow();
        assertThat(payout.buyersPayoutAmountIncludingFee()).isEqualTo(Long.MAX_VALUE);
        assertThat(payout.feeRate()).isEqualTo(Long.MAX_VALUE);
        assertThatThrownBy(() -> new MuSigDaemonTradeStatus.CustomPayout("tx", -1, 0, 0, false,
                MuSigDaemonTradeStatus.SendState.SIGNED)).isInstanceOf(IllegalArgumentException.class);
    }

    // ADR-0006 D5 and ADR-0004 D6: the daemon names the payout which lost against another spend
    @Test
    void theConflictingErrorStatesAreRecognized() {
        assertThat(errorState("ConflictingCustomPayout").isConflictingCustomPayout()).isTrue();
        assertThat(errorState("ConflictingCustomPayout").isConflictingSwap()).isFalse();
        assertThat(errorState("ConflictingSwap").isConflictingSwap()).isTrue();
        assertThat(errorState("ConflictingSwap").isConflictingCustomPayout()).isFalse();
        assertThat(errorState("Reorged").isConflictingSwap()).isFalse();
        assertThat(status("live").isConflictingCustomPayout()).isFalse();
    }

    // TradeStatus.warningObligationsEnded (BT-40): a daemon without the field (bisq-musig before 5eefcec) does not send
    // it, and the absent field reads false, the fail-closed value
    @Test
    void warningObligationsEndedIsMappedAndFalseWhenAbsent() {
        assertThat(MuSigDaemonTradeStatus.fromProto(statusBuilder().setWarningObligationsEnded(true).build())
                .warningObligationsEnded()).isTrue();
        assertThat(MuSigDaemonTradeStatus.fromProto(statusBuilder().setWarningObligationsEnded(false).build())
                .warningObligationsEnded()).isFalse();
        assertThat(status("live").warningObligationsEnded()).isFalse();
        assertThat(MuSigDaemonTradeStatus.unknown().warningObligationsEnded()).isFalse();
    }

    @Test
    void theShorterConstructorsGiveNoEndOfTheWarningObligations() {
        assertThat(new MuSigDaemonTradeStatus(MuSigDaemonTradeStatus.Status.LIVE, "TradeClosed:Forced",
                Optional.empty(), 1, 0, MuSigDaemonTradeStatus.DepositTimeout.NONE, 0).warningObligationsEnded())
                .isFalse();
        assertThat(new MuSigDaemonTradeStatus(MuSigDaemonTradeStatus.Status.LIVE, "TradeClosed:Forced",
                Optional.empty(), 1, 0, MuSigDaemonTradeStatus.DepositTimeout.NONE, 0, Optional.empty())
                .warningObligationsEnded()).isFalse();
    }

    private static TradeStatus.Builder statusBuilder() {
        return TradeStatus.newBuilder().setStatus("live");
    }

    private static bisq.trade.protobuf.CustomPayoutStatus.Builder customPayout(String sendState) {
        return bisq.trade.protobuf.CustomPayoutStatus.newBuilder()
                .setTxId("ab".repeat(32))
                .setBuyersPayoutAmountIncludingFee(119_000)
                .setSellersPayoutAmountIncludingFee(79_000)
                .setFeeRate(1_000)
                .setSendState(sendState);
    }

    private static MuSigDaemonTradeStatus.SendState sendState(String name) {
        return MuSigDaemonTradeStatus.fromProto(statusBuilder().setCustomPayout(customPayout(name)).build())
                .customPayout().orElseThrow().sendState();
    }

    private static MuSigDaemonTradeStatus errorState(String errorState) {
        return MuSigDaemonTradeStatus.fromProto(statusBuilder().setErrorState(errorState).build());
    }

    @Test
    void onlyTheForcedCloseStateIsAForcedClose() {
        assertThat(live("TradeClosed:Forced").isForceClosed()).isTrue();
        assertThat(live("TradeClosed:Cooperative").isForceClosed()).isFalse();
        assertThat(live("BuyerReadyToRelease").isForceClosed()).isFalse();
    }

    @Test
    void everyClosedStateIsAClosure() {
        assertThat(live("TradeClosed:Forced").isClosed()).isTrue();
        assertThat(live("TradeClosed:Cooperative").isClosed()).isTrue();
        assertThat(live("SwapSigned").isClosed()).isFalse();
        assertThat(live("TradeClosed:Penalty").isClosed()).isTrue();
        assertThat(live("TradeClosed:Penalty").isForceClosed()).isFalse();
    }

    // musigd 13ed411 (bisq-musig WP-06): BuyersWarning and SellersWarning go on to TradeClosed:Penalty. No bisq2 step
    // posts a Warning Tx or answers one, so every state which follows a Warning Tx is one that the user must be told of
    @Test
    void theWarningStatesAndTheirClosuresAreOnTheWarningPath() {
        for (String state : List.of("BuyersWarning", "SellersWarning", "TradeClosed:Penalty", "TradeClosed:BuyersRedirect",
                "TradeClosed:SellersRedirect", "TradeClosed:BuyersClaim", "TradeClosed:SellersClaim")) {
            assertThat(live(state).isOnTheWarningPath()).as(state).isTrue();
        }
        for (String state : List.of("Init", "Deposit", "BuyerReadyToRelease", "SellerReadyToRelease",
                "CustomPayoutSigned", "TradeClosed:Cooperative", "TradeClosed:Forced", "TradeClosed:Custom",
                "TradeClosed:penalty", "")) {
            assertThat(live(state).isOnTheWarningPath()).as(state).isFalse();
        }
    }

    // TradeStatus field 7: a client fails the trade on the exact value RECLAIMED only and treats every other value as
    // pending, as new values may be added
    @Test
    void onlyTheExactValueReclaimedMeansThatTheDepositTimedOut() {
        assertThat(depositTimeout("RECLAIMED")).isEqualTo(MuSigDaemonTradeStatus.DepositTimeout.RECLAIMED);
        assertThat(depositTimeout("RECLAIMING")).isEqualTo(MuSigDaemonTradeStatus.DepositTimeout.RECLAIMING);
        assertThat(depositTimeout("")).isEqualTo(MuSigDaemonTradeStatus.DepositTimeout.NONE);
        for (String value : List.of("reclaimed", "RECLAIMED ", " RECLAIMED", "RECLAIMED_AGAIN", "ABANDONED",
                "RECLAIMED".repeat(1_000))) {
            assertThat(depositTimeout(value)).as(value).isEqualTo(MuSigDaemonTradeStatus.DepositTimeout.UNKNOWN);
        }
        assertThat(statusWithDepositTimeout("RECLAIMED").isDepositReclaimed()).isTrue();
        for (String value : List.of("RECLAIMING", "", "reclaimed", "RECLAIMED_AGAIN")) {
            assertThat(statusWithDepositTimeout(value).isDepositReclaimed()).as(value).isFalse();
        }
        assertThat(MuSigDaemonTradeStatus.unknown().isDepositReclaimed()).isFalse();
    }

    // depositDeadline and swapDueTip are uint32 block heights; protobuf hands them to Java as a signed int
    @Test
    void theDepositDeadlineAndTheSwapDueTipAreUnsignedHeights() {
        MuSigDaemonTradeStatus status = MuSigDaemonTradeStatus.fromProto(TradeStatus.newBuilder()
                .setStatus("live").setDepositDeadline(800_144).setSwapDueTip(-1).build());
        assertThat(status.depositDeadline()).isEqualTo(800_144);
        assertThat(status.swapDueTip()).isEqualTo(4_294_967_295L);
        assertThat(MuSigDaemonTradeStatus.fromProto(TradeStatus.newBuilder().setStatus("live")
                .setDepositDeadline(Integer.MIN_VALUE).build()).depositDeadline()).isEqualTo(2_147_483_648L);
        // 0 is the unset value: no deadline, no open Swap Tx obligation
        MuSigDaemonTradeStatus unset = status("live");
        assertThat(unset.depositDeadline()).isZero();
        assertThat(unset.swapDueTip()).isZero();
        assertThat(unset.depositTimeout()).isEqualTo(MuSigDaemonTradeStatus.DepositTimeout.NONE);
    }

    @Test
    void anOverlongNameIsCut() {
        String longName = "x".repeat(10_000);
        MuSigDaemonTradeStatus status = MuSigDaemonTradeStatus.fromProto(TradeStatus.newBuilder()
                .setStatus("live").setState(longName).build());
        assertThat(status.state().length()).isLessThan(100);
    }

    private static MuSigDaemonTradeStatus live(String state) {
        return MuSigDaemonTradeStatus.fromProto(TradeStatus.newBuilder().setStatus("live").setState(state)
                .setStateSeq(9).build());
    }

    private static MuSigDaemonTradeStatus statusWithDepositTimeout(String depositTimeout) {
        return MuSigDaemonTradeStatus.fromProto(TradeStatus.newBuilder().setStatus("live").setState("Deposit")
                .setDepositTimeout(depositTimeout).build());
    }

    private static MuSigDaemonTradeStatus.DepositTimeout depositTimeout(String value) {
        return statusWithDepositTimeout(value).depositTimeout();
    }

    private static MuSigDaemonTradeStatus status(String daemonStatus) {
        return MuSigDaemonTradeStatus.fromProto(TradeStatus.newBuilder().setStatus(daemonStatus).build());
    }

    // stejbac-r1-5: stateSeq is a uint64 on the wire
    @Test
    void aStateSeqAboveTheLongRangeIsKeptAsTheLargestValue() {
        MuSigDaemonTradeStatus status = MuSigDaemonTradeStatus.fromProto(TradeStatus.newBuilder()
                .setStatus("live").setStateSeq(-1L).build());
        assertThat(status.stateSeq()).isEqualTo(Long.MAX_VALUE);
        assertThat(MuSigDaemonTradeStatus.fromProto(TradeStatus.newBuilder().setStatus("live").setStateSeq(7).build())
                .stateSeq()).isEqualTo(7);
        assertThatThrownBy(() -> new MuSigDaemonTradeStatus(MuSigDaemonTradeStatus.Status.LIVE, "", Optional.empty(),
                -1, 0, MuSigDaemonTradeStatus.DepositTimeout.NONE, 0)).isInstanceOf(IllegalArgumentException.class);
    }

    // ChrisSon15-r1-11: the names which bisq2 compares with are the ones of the pinned rpc.proto (MusigdProtoSyncTest
    // pins its hash), so a rename upstream fails here at the next resync
    @Test
    void theComparedDaemonNamesAreThoseOfThePinnedRpcProto() throws Exception {
        Path rpcProto = Path.of("src/main/proto/rpc.proto");
        assertThat(rpcProto).as("run from the trade module directory").isRegularFile();
        String text = Files.readString(rpcProto, StandardCharsets.UTF_8);

        assertThat(text).contains(MuSigDaemonTradeStatus.FORCED_CLOSE_STATE);
        for (String status : List.of("\"setup\"", "\"live\"", "\"degraded\"", "\"aborted\"", "\"unloadable\"")) {
            assertThat(text).contains(status);
        }
        assertThat(text).contains("TradeClosed:Cooperative").contains("Reorged");
        for (String state : MuSigDaemonTradeStatus.WARNING_PATH_STATES) {
            assertThat(text).contains(state);
        }
        assertThat(text).contains("\"RECLAIMING\"").contains("\"RECLAIMED\"");
    }
}

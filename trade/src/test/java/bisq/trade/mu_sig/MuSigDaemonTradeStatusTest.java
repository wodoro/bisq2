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

    @Test
    void onlyTheForcedCloseStateIsAForcedClose() {
        assertThat(new MuSigDaemonTradeStatus(MuSigDaemonTradeStatus.Status.LIVE, "TradeClosed:Forced",
                Optional.empty(), 9).isForceClosed()).isTrue();
        assertThat(new MuSigDaemonTradeStatus(MuSigDaemonTradeStatus.Status.LIVE, "TradeClosed:Cooperative",
                Optional.empty(), 9).isForceClosed()).isFalse();
        assertThat(new MuSigDaemonTradeStatus(MuSigDaemonTradeStatus.Status.LIVE, "BuyerReadyToRelease",
                Optional.empty(), 9).isForceClosed()).isFalse();
    }

    @Test
    void everyClosedStateIsAClosure() {
        assertThat(new MuSigDaemonTradeStatus(MuSigDaemonTradeStatus.Status.LIVE, "TradeClosed:Forced",
                Optional.empty(), 9).isClosed()).isTrue();
        assertThat(new MuSigDaemonTradeStatus(MuSigDaemonTradeStatus.Status.LIVE, "TradeClosed:Cooperative",
                Optional.empty(), 9).isClosed()).isTrue();
        assertThat(new MuSigDaemonTradeStatus(MuSigDaemonTradeStatus.Status.LIVE, "SwapSigned",
                Optional.empty(), 9).isClosed()).isFalse();
    }

    @Test
    void anOverlongNameIsCut() {
        String longName = "x".repeat(10_000);
        MuSigDaemonTradeStatus status = MuSigDaemonTradeStatus.fromProto(TradeStatus.newBuilder()
                .setStatus("live").setState(longName).build());
        assertThat(status.state().length()).isLessThan(100);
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
                -1)).isInstanceOf(IllegalArgumentException.class);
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
    }
}

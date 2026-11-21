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

import bisq.persistence.Persistence;
import bisq.trade.mu_sig.MuSigClosedTrade;
import bisq.trade.mu_sig.protocol.MuSigTradeState;
import com.google.protobuf.Any;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class MuSigClosedTradeFixtureTest {
    private static final long NOW = 1_795_000_000_000L;

    @Test
    void noClosedTradesWithoutTheProperty() {
        assertThat(MuSigClosedTradeFixture.fromProperties(Map.<String, String>of()::get)).isEmpty();
        assertThat(MuSigClosedTradeFixture.fromProperties(
                Map.of(MuSigClosedTradeFixture.COUNT_PROPERTY, " ")::get)).isEmpty();
    }

    @Test
    void theCountMustBeInRange() {
        assertThat(MuSigClosedTradeFixture.fromProperties(
                Map.of(MuSigClosedTradeFixture.COUNT_PROPERTY, "12")::get)).hasValue(12);
        for (String invalid : new String[]{"0", "51", "-1", "many"}) {
            assertThatThrownBy(() -> MuSigClosedTradeFixture.fromProperties(
                    Map.of(MuSigClosedTradeFixture.COUNT_PROPERTY, invalid)::get))
                    .isInstanceOf(IllegalStateException.class);
        }
    }

    @Test
    void theDataDirectoryIsTheOneOfTheArguments() {
        assertThat(MuSigClosedTradeFixture.findAppDataDir(new String[]{"--app-name=x", "--data-dir=/tmp/harness"}))
                .hasValue(Path.of("/tmp/harness"));
        assertThat(MuSigClosedTradeFixture.findAppDataDir(new String[]{"--app-name=x"})).isEmpty();
        assertThat(MuSigClosedTradeFixture.findAppDataDir(new String[]{"--data-dir="})).isEmpty();
    }

    // The store is read as the application reads it, with the checks of a stored closed trade (ID of the contract)
    @Test
    void theWrittenStoreHasTheClosedTradesAsReducedRecords(@TempDir Path appDataDir) throws Exception {
        assertThat(MuSigClosedTradeFixture.writeStoreIfAbsent(appDataDir, 7, NOW)).isTrue();

        Path storeFile = appDataDir.resolve("db").resolve("private").resolve("mu_sig_trade_store.protobuf");
        bisq.trade.protobuf.MuSigTradeStore proto;
        try (InputStream inputStream = Files.newInputStream(storeFile)) {
            proto = Any.parseDelimitedFrom(inputStream).unpack(bisq.trade.protobuf.MuSigTradeStore.class);
        }
        assertThat(proto.getTradeByIdMap()).isEmpty();
        assertThat(proto.getClosedTradesList()).hasSize(7).allMatch(closedTrade -> closedTrade.hasReducedTrade());
        List<MuSigClosedTrade> closedTrades = new ArrayList<>();
        for (bisq.trade.protobuf.MuSigClosedTrade closedTradeProto : proto.getClosedTradesList()) {
            closedTrades.add(MuSigClosedTrade.fromProto(closedTradeProto));
        }
        assertThat(closedTrades).extracting(MuSigClosedTrade::getTradeState)
                .extracting(Enum::name)
                .contains("BUYER_CLOSED_TRADE", "SELLER_CLOSED_TRADE", "FAILED");
        assertThat(proto.getTradeIdsList())
                .containsExactlyElementsOf(closedTrades.stream().map(MuSigClosedTrade::getTradeId).toList());
    }

    // The history shows each outcome of the Warning path (warning-path.md rule 18)
    @Test
    void theWarningPathStoreHasEachClosureOfTheWarningPath() throws Exception {
        assertThat(MuSigClosedTradeFixture.isWarningPath(Map.of(MuSigClosedTradeFixture.WARNING_PATH_PROPERTY,
                "true")::get)).isTrue();
        assertThat(MuSigClosedTradeFixture.isWarningPath(Map.<String, String>of()::get)).isFalse();

        bisq.trade.protobuf.MuSigTradeStore proto = MuSigClosedTradeFixture.createStore(7, NOW, true);

        List<MuSigTradeState> states = new ArrayList<>();
        for (bisq.trade.protobuf.MuSigClosedTrade closedTradeProto : proto.getClosedTradesList()) {
            states.add(MuSigClosedTrade.fromProto(closedTradeProto).getTradeState());
        }
        assertThat(states).containsExactly(MuSigTradeState.OWN_REDIRECT_CLOSED_TRADE,
                MuSigTradeState.PEERS_REDIRECT_CLOSED_TRADE,
                MuSigTradeState.OWN_CLAIM_CLOSED_TRADE,
                MuSigTradeState.PEERS_CLAIM_CLOSED_TRADE,
                MuSigTradeState.FAILED,
                MuSigTradeState.PENALTY_CLOSED_TRADE,
                MuSigTradeState.OWN_REDIRECT_CLOSED_TRADE);
    }

    // The persistence names the file after the simple name of the store class (PersistenceService), which is
    // package-private in the trade module. A rename there would make the fixture write a file which the application
    // does not read; this test then fails.
    @Test
    void theFileIsNamedAfterTheStoreClassOfTheTradeModule() throws Exception {
        Class<?> storeClass = Class.forName("bisq.trade.mu_sig.MuSigTradeStore");

        assertThat(storeClass.getSimpleName()).isEqualTo(MuSigClosedTradeFixture.STORE_CLASS_NAME);
        assertThat(MuSigClosedTradeFixture.storeFile(Path.of("/data")))
                .isEqualTo(Path.of("/data", "db", "private", "mu_sig_trade_store" + Persistence.EXTENSION));
    }

    @Test
    void anExistingStoreIsNotReplaced(@TempDir Path appDataDir) throws Exception {
        Path storeFile = MuSigClosedTradeFixture.storeFile(appDataDir);
        Files.createDirectories(storeFile.getParent());
        Files.write(storeFile, new byte[]{1, 2, 3});

        assertThat(MuSigClosedTradeFixture.writeStoreIfAbsent(appDataDir, 3, NOW)).isFalse();
        assertThat(Files.readAllBytes(storeFile)).containsExactly(1, 2, 3);
    }
}

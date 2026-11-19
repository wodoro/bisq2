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

import com.google.protobuf.Any;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

// DesktopUiHarnessApp writes the closed and the open trade fixture into one trade store before the application reads
// its stores
class MuSigTradeStoreFixtureWriteTest {
    private static final long NOW = 1_795_000_000_000L;

    @Test
    void noStoreIsWrittenOutsideDevMode(@TempDir Path appDataDir) {
        Map<String, String> properties = fixtureProperties();
        properties.remove("application.devMode");

        assertThat(DesktopUiHarnessApp.writeTradesInDevModeOnly(args(appDataDir), properties::get, NOW)).isEmpty();
        assertThat(MuSigClosedTradeFixture.storeFile(appDataDir)).doesNotExist();
    }

    @Test
    void noStoreIsWrittenWithoutADataDir(@TempDir Path appDataDir) {
        assertThat(DesktopUiHarnessApp.writeTradesInDevModeOnly(new String[0], fixtureProperties()::get, NOW)).isEmpty();
        assertThat(MuSigClosedTradeFixture.storeFile(appDataDir)).doesNotExist();
    }

    @Test
    void theClosedTradesAndTheOpenTradeShareOneStore(@TempDir Path appDataDir) throws Exception {
        Optional<MuSigOpenTradeFixture.OpenTrade> openTrade =
                DesktopUiHarnessApp.writeTradesInDevModeOnly(args(appDataDir), fixtureProperties()::get, NOW);

        assertThat(openTrade).isPresent();
        bisq.trade.protobuf.MuSigTradeStore store = readStore(appDataDir);
        assertThat(store.getTradeByIdMap()).containsOnlyKeys(openTrade.get().tradeId());
        assertThat(store.getClosedTradesList()).hasSize(2);
        assertThat(store.getTradeIdsList()).hasSize(3).doesNotHaveDuplicates().contains(openTrade.get().tradeId());
    }

    // The store of an earlier run stays as it is, and its open trade is not the one of this run: no chat is opened
    @Test
    void anExistingStoreIsKeptAndNoOpenTradeIsReturned(@TempDir Path appDataDir) throws Exception {
        assertThat(DesktopUiHarnessApp.writeTradesInDevModeOnly(args(appDataDir), fixtureProperties()::get, NOW))
                .isPresent();
        byte[] firstStore = Files.readAllBytes(MuSigClosedTradeFixture.storeFile(appDataDir));

        assertThat(DesktopUiHarnessApp.writeTradesInDevModeOnly(args(appDataDir), fixtureProperties()::get, NOW + 1))
                .isEmpty();
        assertThat(Files.readAllBytes(MuSigClosedTradeFixture.storeFile(appDataDir))).isEqualTo(firstStore);
    }

    private static Map<String, String> fixtureProperties() {
        Map<String, String> properties = new HashMap<>();
        properties.put("application.devMode", "true");
        properties.put(MuSigClosedTradeFixture.COUNT_PROPERTY, "2");
        properties.put(MuSigOpenTradeFixture.STAGE_PROPERTY, "BUYER");
        return properties;
    }

    private static String[] args(Path appDataDir) {
        return new String[]{"--app-name=harness", "--data-dir=" + appDataDir};
    }

    private static bisq.trade.protobuf.MuSigTradeStore readStore(Path appDataDir) throws Exception {
        try (InputStream inputStream = Files.newInputStream(MuSigClosedTradeFixture.storeFile(appDataDir))) {
            return Any.parseDelimitedFrom(inputStream).unpack(bisq.trade.protobuf.MuSigTradeStore.class);
        }
    }
}

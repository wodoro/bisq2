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

package bisq.wallet;

import com.typesafe.config.ConfigFactory;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class WalletServiceConfigTest {
    @Test
    void mockIsOffWhenTheKeyIsAbsent() {
        WalletService.Config config = WalletService.Config.from(ConfigFactory.parseString("enabled=true"));

        assertTrue(config.isEnabled());
        assertFalse(config.isMock());
    }

    // The client finds the daemon through its cookie on 127.0.0.1 only (MusigdChannel), so a host or a port in an
    // older config file cannot send the wallet password elsewhere. They are read as unknown keys.
    @Test
    void formerHostAndPortKeysAreIgnored() {
        WalletService.Config config = WalletService.Config.from(ConfigFactory.parseString(
                "enabled=true, host=\"10.0.0.5\", port=50051"));

        assertTrue(config.isEnabled());
        assertFalse(config.isMock());
    }

    @Test
    void aDisabledWalletIsDisabled() {
        assertFalse(WalletService.Config.from(ConfigFactory.parseString("enabled=false")).isEnabled());
    }

    @Test
    void mockCanBeSwitchedOnInDevMode() {
        WalletService.Config config = WalletService.Config.from(ConfigFactory.parseString("enabled=true, mock=true"),
                true);

        assertTrue(config.isMock());
    }

    // A user told to start a release with the mock would see a funded wallet and transactions that never happened
    @Test
    void mockIsIgnoredOutsideDevMode() {
        WalletService.Config config = WalletService.Config.from(ConfigFactory.parseString("enabled=true, mock=true"),
                false);

        assertTrue(config.isEnabled());
        assertFalse(config.isMock());
    }

    @Test
    void theMockReportsACompletedSyncByDefault() {
        WalletService.Config config = WalletService.Config.from(ConfigFactory.parseString("enabled=true, mock=true"),
                true);

        assertFalse(config.isMockSyncing());
    }

    // UI work on the syncing popups needs a wallet which never completes its sync
    @Test
    void theMockCanKeepSyncingInDevMode() {
        WalletService.Config config = WalletService.Config.from(
                ConfigFactory.parseString("enabled=true, mock=true, mockSyncing=true"), true);

        assertTrue(config.isMockSyncing());
    }

    // Without the mock the sync report comes from musigd, never from the config
    @Test
    void mockSyncingIsIgnoredWithoutTheMock() {
        assertFalse(WalletService.Config.from(
                ConfigFactory.parseString("enabled=true, mockSyncing=true"), true).isMockSyncing());
        assertFalse(WalletService.Config.from(
                ConfigFactory.parseString("enabled=true, mock=true, mockSyncing=true"), false).isMockSyncing());
    }
}

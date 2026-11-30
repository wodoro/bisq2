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

import java.time.Duration;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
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

    @Test
    void theMockAnswersAtOnceByDefault() {
        WalletService.Config config = WalletService.Config.from(ConfigFactory.parseString("enabled=true, mock=true"),
                true);

        assertEquals(Duration.ZERO, config.getMockFirstProbeDelay());
    }

    // UI work on the page of an unknown wallet state needs a first answer which comes late
    @Test
    void theMockCanDelayItsFirstAnswerInDevMode() {
        WalletService.Config config = WalletService.Config.from(
                ConfigFactory.parseString("enabled=true, mock=true, mockFirstProbeDelay=90s"), true);

        assertEquals(Duration.ofSeconds(90), config.getMockFirstProbeDelay());
    }

    // The probe of the real service is never delayed by the config
    @Test
    void theFirstProbeDelayIsIgnoredWithoutTheMock() {
        assertEquals(Duration.ZERO, WalletService.Config.from(
                ConfigFactory.parseString("enabled=true, mockFirstProbeDelay=90s"), true).getMockFirstProbeDelay());
        assertEquals(Duration.ZERO, WalletService.Config.from(
                ConfigFactory.parseString("enabled=true, mock=true, mockFirstProbeDelay=90s"), false)
                .getMockFirstProbeDelay());
    }

    @Test
    void theMockCanDelayTheCheckOfASendInDevModeOnly() {
        String fixture = "mockSendCheckDelay=8s";
        assertEquals(Duration.ofSeconds(8), WalletService.Config.from(
                ConfigFactory.parseString("enabled=true, mock=true, " + fixture), true).getMockSendCheckDelay());
        assertEquals(Duration.ZERO, WalletService.Config.from(
                ConfigFactory.parseString("enabled=true, " + fixture), true).getMockSendCheckDelay());
        assertEquals(Duration.ZERO, WalletService.Config.from(
                ConfigFactory.parseString("enabled=true, mock=true, " + fixture), false).getMockSendCheckDelay());
        assertEquals(Duration.ZERO, WalletService.Config.from(
                ConfigFactory.parseString("enabled=true, mock=true, mockSendCheckDelay=-1s"), true).getMockSendCheckDelay());
        assertEquals(Duration.ZERO, WalletService.Config.from(
                ConfigFactory.parseString("enabled=true, mock=true, mockSendCheckDelay=abc"), true).getMockSendCheckDelay());
    }

    @Test
    void theMockCanDelayASendInDevModeOnly() {
        assertEquals(Duration.ofSeconds(8), WalletService.Config.from(
                ConfigFactory.parseString("enabled=true, mock=true, mockSendDelay=8s"), true).getMockSendDelay());
        assertEquals(Duration.ZERO, WalletService.Config.from(
                ConfigFactory.parseString("enabled=true, mockSendDelay=8s"), true).getMockSendDelay());
        assertEquals(Duration.ZERO, WalletService.Config.from(
                ConfigFactory.parseString("enabled=true, mock=true, mockSendDelay=8s"), false).getMockSendDelay());
        assertEquals(Duration.ZERO, WalletService.Config.from(
                ConfigFactory.parseString("enabled=true, mock=true, mockSendDelay=-1s"), true).getMockSendDelay());
    }

    // A typo in a dev-mode fixture must not stop the app, as an unknown value of the other fixtures does not
    @Test
    void aMalformedFirstProbeDelayGivesAnAnswerAtOnce() {
        assertEquals(Duration.ZERO, WalletService.Config.from(
                ConfigFactory.parseString("enabled=true, mock=true, mockFirstProbeDelay=abc"), true)
                .getMockFirstProbeDelay());
    }

    // Outside dev mode and without the mock the fixtures are not read at all
    @Test
    void aMalformedFixtureIsNotReadWithoutTheMock() {
        String fixtures = "enabled=true, mockSyncing=maybe, mockFirstProbeDelay=abc";

        assertTrue(WalletService.Config.from(ConfigFactory.parseString(fixtures), true).isEnabled());
        assertTrue(WalletService.Config.from(ConfigFactory.parseString("mock=true, " + fixtures), false).isEnabled());
    }

    // A value of another type, such as an object, is a typo too and must not stop the app
    @Test
    void aFixtureOfTheWrongTypeGivesItsDefault() {
        WalletService.Config config = WalletService.Config.from(ConfigFactory.parseString(
                "enabled=true, mock=true, mockCoins={}, mockSendRefusal=[1], mockPasswordChange={a=b}"), true);

        assertEquals(WalletService.Config.MockCoins.DEFAULT, config.getMockCoins());
        assertEquals(WalletService.Config.MockSendRefusal.NONE, config.getMockSendRefusal());
        assertEquals(WalletService.Config.MockPasswordChange.CHECK, config.getMockPasswordChange());
    }

    @Test
    void theMockListsItsDefaultCoinsWhenTheKeyIsAbsent() {
        assertEquals(WalletService.Config.MockCoins.DEFAULT, WalletService.Config.from(
                ConfigFactory.parseString("enabled=true, mock=true"), true).getMockCoins());
    }

    @Test
    void theMockCoinsCanBeChosenInDevMode() {
        assertEquals(WalletService.Config.MockCoins.TAPROOT, WalletService.Config.from(
                ConfigFactory.parseString("enabled=true, mock=true, mockCoins=taproot"), true).getMockCoins());
        assertEquals(WalletService.Config.MockCoins.NONE, WalletService.Config.from(
                ConfigFactory.parseString("enabled=true, mock=true, mockCoins=none"), true).getMockCoins());
    }

    @Test
    void anUnknownMockCoinsValueGivesTheDefaultCoins() {
        assertEquals(WalletService.Config.MockCoins.DEFAULT, WalletService.Config.from(
                ConfigFactory.parseString("enabled=true, mock=true, mockCoins=plenty"), true).getMockCoins());
    }

    @Test
    void mockCoinsIsIgnoredWithoutTheMockAndOutsideDevMode() {
        assertEquals(WalletService.Config.MockCoins.DEFAULT, WalletService.Config.from(
                ConfigFactory.parseString("enabled=true, mockCoins=none"), true).getMockCoins());
        assertEquals(WalletService.Config.MockCoins.DEFAULT, WalletService.Config.from(
                ConfigFactory.parseString("enabled=true, mock=true, mockCoins=none"), false).getMockCoins());
    }

    @Test
    void theMockSendsUnlessAnUnknownOutcomeIsChosen() {
        assertEquals(WalletService.Config.MockSendUnknown.NONE, WalletService.Config.from(
                ConfigFactory.parseString("enabled=true, mock=true"), true).getMockSendUnknown());
        assertEquals(WalletService.Config.MockSendUnknown.NO_LONGER_TRACKED, WalletService.Config.from(
                ConfigFactory.parseString("enabled=true, mock=true, mockSendUnknown=no_longer_tracked"), true)
                .getMockSendUnknown());
        assertEquals(WalletService.Config.MockSendUnknown.NONE, WalletService.Config.from(
                ConfigFactory.parseString("enabled=true, mock=true, mockSendUnknown=sometimes"), true)
                .getMockSendUnknown());
        assertEquals(WalletService.Config.MockSendUnknown.NONE, WalletService.Config.from(
                ConfigFactory.parseString("enabled=true, mock=true, mockSendUnknown=sent"), false)
                .getMockSendUnknown(), "ignored outside dev mode");
        assertEquals(WalletService.Config.MockSendRefusal.BUSY, WalletService.Config.from(
                ConfigFactory.parseString("enabled=true, mock=true, mockSendRefusal=busy"), true).getMockSendRefusal());
        assertEquals(WalletService.Config.MockSendRefusal.NOT_STARTED, WalletService.Config.from(
                ConfigFactory.parseString("enabled=true, mock=true, mockSendRefusal=not_started"), true).getMockSendRefusal());
        assertEquals(WalletService.Config.MockSendRefusal.BROADCAST_FAILED, WalletService.Config.from(
                ConfigFactory.parseString("enabled=true, mock=true, mockSendRefusal=broadcast_failed"), true)
                .getMockSendRefusal());
        assertEquals(WalletService.Config.MockAddressRefusal.RECOVERING, WalletService.Config.from(
                ConfigFactory.parseString("enabled=true, mock=true, mockAddressRefusal=recovering"), true)
                .getMockAddressRefusal());
        assertEquals(WalletService.Config.MockAddressRefusal.NO_CHAIN_SOURCE, WalletService.Config.from(
                ConfigFactory.parseString("enabled=true, mock=true, mockAddressRefusal=no_chain_source"), true)
                .getMockAddressRefusal());
        assertEquals(WalletService.Config.MockAddressRefusal.STORE_FAILURE, WalletService.Config.from(
                ConfigFactory.parseString("enabled=true, mock=true, mockAddressRefusal=store_failure"), true)
                .getMockAddressRefusal());
        assertEquals(WalletService.Config.MockAddressRefusal.NONE, WalletService.Config.from(
                ConfigFactory.parseString("enabled=true, mock=true, mockAddressRefusal=sometimes"), true)
                .getMockAddressRefusal());
        assertEquals(WalletService.Config.MockAddressRefusal.NONE, WalletService.Config.from(
                ConfigFactory.parseString("enabled=true, mockAddressRefusal=recovering"), true)
                .getMockAddressRefusal(), "ignored without the mock");
    }

    @Test
    void theMockSendsUnlessARefusalIsChosen() {
        assertEquals(WalletService.Config.MockSendRefusal.NONE, WalletService.Config.from(
                ConfigFactory.parseString("enabled=true, mock=true"), true).getMockSendRefusal());
        assertEquals(WalletService.Config.MockSendRefusal.REJECTED, WalletService.Config.from(
                ConfigFactory.parseString("enabled=true, mock=true, mockSendRefusal=rejected"), true).getMockSendRefusal());
        assertEquals(WalletService.Config.MockSendRefusal.WARMUP, WalletService.Config.from(
                ConfigFactory.parseString("enabled=true, mock=true, mockSendRefusal=WARMUP"), true).getMockSendRefusal());
        assertEquals(WalletService.Config.MockSendRefusal.NONE, WalletService.Config.from(
                ConfigFactory.parseString("enabled=true, mock=true, mockSendRefusal=sometimes"), true).getMockSendRefusal());
    }

    @Test
    void mockSendRefusalIsIgnoredWithoutTheMockAndOutsideDevMode() {
        assertEquals(WalletService.Config.MockSendRefusal.NONE, WalletService.Config.from(
                ConfigFactory.parseString("enabled=true, mockSendRefusal=rejected"), true).getMockSendRefusal());
        assertEquals(WalletService.Config.MockSendRefusal.NONE, WalletService.Config.from(
                ConfigFactory.parseString("enabled=true, mock=true, mockSendRefusal=rejected"), false).getMockSendRefusal());
    }

    @Test
    void theMockChangesThePasswordUnlessAnotherAnswerIsChosen() {
        assertEquals(WalletService.Config.MockPasswordChange.CHECK, WalletService.Config.from(
                ConfigFactory.parseString("enabled=true, mock=true"), true).getMockPasswordChange());
        assertEquals(WalletService.Config.MockPasswordChange.SLOW, WalletService.Config.from(
                ConfigFactory.parseString("enabled=true, mock=true, mockPasswordChange=slow"), true).getMockPasswordChange());
        assertEquals(WalletService.Config.MockPasswordChange.UNKNOWN, WalletService.Config.from(
                ConfigFactory.parseString("enabled=true, mock=true, mockPasswordChange=UNKNOWN"), true).getMockPasswordChange());
        assertEquals(WalletService.Config.MockPasswordChange.CHECK, WalletService.Config.from(
                ConfigFactory.parseString("enabled=true, mock=true, mockPasswordChange=never"), true).getMockPasswordChange());
    }

    @Test
    void thePasswordChangeAndBackupFixturesAreIgnoredWithoutTheMockAndOutsideDevMode() {
        String fixtures = "mockPasswordChange=refused, mockSeedBackupUnverified=true";
        for (WalletService.Config config : List.of(
                WalletService.Config.from(ConfigFactory.parseString("enabled=true, " + fixtures), true),
                WalletService.Config.from(ConfigFactory.parseString("enabled=true, mock=true, " + fixtures), false))) {
            assertEquals(WalletService.Config.MockPasswordChange.CHECK, config.getMockPasswordChange());
            assertFalse(config.isMockSeedBackupUnverified());
        }
        assertTrue(WalletService.Config.from(ConfigFactory.parseString("enabled=true, mock=true, " + fixtures), true)
                .isMockSeedBackupUnverified());
    }

    @Test
    void aMalformedMockFlagIsIgnored() {
        WalletService.Config config = assertDoesNotThrow(() -> WalletService.Config.from(ConfigFactory.parseString(
                "enabled=true, mock=true, mockSyncing=sometimes, mockSeedBackupUnverified=[1]"), true));

        assertFalse(config.isMockSyncing());
        assertFalse(config.isMockSeedBackupUnverified());
    }
}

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

import bisq.bonded_roles.AuthorizedPubKeys;
import bisq.common.application.DevMode;
import bisq.common.encoding.Hex;
import bisq.desktop.ServiceProvider;
import org.junit.jupiter.api.Test;

import java.security.KeyPair;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

// The agent roles are signed with a dev key: they must not be published outside dev mode, and a node outside dev mode
// must not accept them
class MuSigAgentRoleFixtureTest {
    @Test
    void theFixtureIsRequestedOnlyWithItsPropertyInDevMode() {
        assertThat(MuSigAgentRoleFixture.isRequestedInDevMode(Map.of(
                MuSigAgentRoleFixture.PROPERTY, "true",
                "application.devMode", "true")::get)).isTrue();
        assertThat(MuSigAgentRoleFixture.isRequestedInDevMode(Map.of(
                MuSigAgentRoleFixture.PROPERTY, "true")::get)).isFalse();
        assertThat(MuSigAgentRoleFixture.isRequestedInDevMode(Map.of(
                MuSigAgentRoleFixture.PROPERTY, "true",
                "application.devMode", "false")::get)).isFalse();
        assertThat(MuSigAgentRoleFixture.isRequestedInDevMode(Map.of(
                "application.devMode", "true")::get)).isFalse();
    }

    @Test
    void theCasesAreClosedOnlyWithTheirProperty() {
        assertThat(MuSigAgentRoleFixture.areClosedCasesRequested(Map.of(
                MuSigAgentRoleFixture.PROPERTY, "true")::get)).isFalse();
        assertThat(MuSigAgentRoleFixture.areClosedCasesRequested(Map.of(
                MuSigAgentRoleFixture.CLOSED_CASES_PROPERTY, "true")::get)).isTrue();
    }

    // The property alone does not reach the services: without dev mode at runtime nothing is published. DevMode is a
    // static of the process, so the test sets it and restores it instead of depending on how the JVM was started
    @Test
    void outsideDevModeTheFixtureDoesNotTouchTheServices() {
        ServiceProvider serviceProvider = mock(ServiceProvider.class);

        inDevMode(false, () -> MuSigAgentRoleFixture.runOnceAProfileExists(serviceProvider));

        verifyNoInteractions(serviceProvider);
    }

    // A node outside dev mode does not take the dev key as an oracle key, so it ignores the data signed with it; in
    // dev mode it does, which is what the fixture needs
    @Test
    void theSigningKeyIsADevKeyAndAnOracleKeyOnlyInDevMode() {
        KeyPair devKeyPair = MuSigAgentRoleFixture.devKeyPair();

        assertThat(Hex.encode(devKeyPair.getPublic().getEncoded())).isEqualTo(MuSigAgentRoleFixture.DEV_PUBLIC_KEY);
        assertThat(AuthorizedPubKeys.DEV_PUB_KEYS).contains(MuSigAgentRoleFixture.DEV_PUBLIC_KEY);
        assertThat(AuthorizedPubKeys.ORACLE_NODE_PUB_KEYS).doesNotContain(MuSigAgentRoleFixture.DEV_PUBLIC_KEY);
        inDevMode(false, () -> assertThat(AuthorizedPubKeys.getOracleNodePubKeys())
                .doesNotContain(MuSigAgentRoleFixture.DEV_PUBLIC_KEY));
        inDevMode(true, () -> assertThat(AuthorizedPubKeys.getOracleNodePubKeys())
                .contains(MuSigAgentRoleFixture.DEV_PUBLIC_KEY));
    }

    private static void inDevMode(boolean devMode, Runnable runnable) {
        boolean previous = DevMode.isDevMode();
        DevMode.setDevMode(devMode);
        try {
            runnable.run();
        } finally {
            DevMode.setDevMode(previous);
        }
    }
}

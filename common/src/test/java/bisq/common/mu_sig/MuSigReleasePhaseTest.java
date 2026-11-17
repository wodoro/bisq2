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

package bisq.common.mu_sig;

import bisq.common.application.DevMode;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class MuSigReleasePhaseTest {
    // A release must never ship the DEV limits (GA cap, every market) as its default.
    @Test
    void releasePhaseIsNeverDev() {
        assertThat(MuSigReleasePhase.RELEASE).isNotEqualTo(MuSigReleasePhase.DEV);
    }

    @Test
    void outsideDevModeThePhaseIsTheReleasePhase() {
        boolean wasDevMode = DevMode.isDevMode();
        try {
            DevMode.setDevMode(false);
            assertThat(MuSigReleasePhase.current()).isEqualTo(MuSigReleasePhase.RELEASE);
        } finally {
            DevMode.setDevMode(wasDevMode);
        }
    }

    @Test
    void devModeSelectsDev() {
        boolean wasDevMode = DevMode.isDevMode();
        try {
            DevMode.setDevMode(true);
            assertThat(MuSigReleasePhase.current()).isEqualTo(MuSigReleasePhase.DEV);
        } finally {
            DevMode.setDevMode(wasDevMode);
        }
    }
}

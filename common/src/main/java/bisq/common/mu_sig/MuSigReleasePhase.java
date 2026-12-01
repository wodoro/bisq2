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

/**
 * The release phase of the MuSig trade protocol (bisq-musig ADR-0008 D5). The phase a release ships with is a
 * constant in code, so only a release changes it. It selects the trade limits, the allowed markets
 * and the allowed deposit fractions. Whether MuSig runs at all is decided by {@link MuSigActivation}.
 */
public enum MuSigReleasePhase {
    /**
     * Development and testing on test networks. It keeps the limits of GA and also allows every
     * market with a Bitcoin leg, so that every market and amount can be tested. Only dev mode
     * selects it.
     */
    DEV,
    BETA,
    GA;

    // Moving to GA needs maintainer ratification (ADR-0008 D1). Never DEV: see current().
    public static final MuSigReleasePhase RELEASE = BETA;

    /**
     * DEV in dev mode, otherwise the release phase. A build that activates MuSig outside dev mode
     * therefore runs with the BETA limits unless a release changes RELEASE (fail closed). Dev mode
     * is set at startup, after this class is loaded, so callers read the phase at each use.
     * MuSigActivation makes MuSig unavailable in dev mode when the daemon reports mainnet or is
     * unknown, so the DEV limits reach no mainnet trade once musigd reports its network. Until then
     * dev mode assumes a regtest daemon (MuSigDaemonInfo.untilReported).
     */
    public static MuSigReleasePhase current() {
        return DevMode.isDevMode() ? DEV : RELEASE;
    }
}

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

/**
 * The rejection of the mediation result is stored, but the arbitration request which goes with it failed (SR-60). The
 * rejection is final, so the caller must not report it as not stored.
 */
public class MuSigArbitrationRequestFailedException extends IllegalStateException {
    public MuSigArbitrationRequestFailedException(String message, Throwable cause) {
        super(message, cause);
    }
}

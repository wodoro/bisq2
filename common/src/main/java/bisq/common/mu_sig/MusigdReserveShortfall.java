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

import static com.google.common.base.Preconditions.checkArgument;

/**
 * What musigd lacked to fund a trade's deposit (ErrorDetail.reserveShortfall of INSUFFICIENT_FUNDS, bisq-musig ADR-0003
 * D4 (e)), in sats.
 *
 * @param reserve The Redirect reserve which the deposit would carry and the wallet holds until the trade ends
 * @param missing What one new confirmed coin must hold for the same request to succeed
 */
public record MusigdReserveShortfall(long reserve, long missing) {
    public MusigdReserveShortfall {
        checkArgument(reserve >= 0 && missing >= 0, "An amount must not be negative");
    }

    /**
     * From the uint64 values of the daemon: a value above the long range arrives negative and is kept as the largest
     * value, which no wallet holds, rather than refused.
     */
    public static MusigdReserveShortfall fromUnsigned(long reserve, long missing) {
        return new MusigdReserveShortfall(reserve < 0 ? Long.MAX_VALUE : reserve, missing < 0 ? Long.MAX_VALUE : missing);
    }
}

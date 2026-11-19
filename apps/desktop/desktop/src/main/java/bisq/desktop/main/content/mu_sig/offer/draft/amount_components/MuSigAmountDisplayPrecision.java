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

package bisq.desktop.main.content.mu_sig.offer.draft.amount_components;

import bisq.common.monetary.Fiat;
import bisq.common.monetary.Monetary;

public final class MuSigAmountDisplayPrecision {
    // XMR has 12 decimals, but the amount fields show at most 8, as for BTC
    static final int CRYPTO_DECIMALS = 8;

    private MuSigAmountDisplayPrecision() {
    }

    public static int of(Monetary amount) {
        return amount instanceof Fiat ? amount.getLowPrecision() : CRYPTO_DECIMALS;
    }
}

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

import bisq.common.monetary.Coin;
import bisq.common.monetary.Fiat;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class MuSigAmountDisplayPrecisionTest {
    @Test
    void fiatUsesItsLowPrecisionAndCryptoAssetsEightDecimals() {
        assertThat(MuSigAmountDisplayPrecision.of(Fiat.fromFaceValue(100, "USD"))).isEqualTo(2);
        assertThat(MuSigAmountDisplayPrecision.of(Coin.asBtcFromFaceValue(0.01))).isEqualTo(8);
        assertThat(MuSigAmountDisplayPrecision.of(Coin.fromFaceValue(2.078137988362, "XMR"))).isEqualTo(8);
    }
}

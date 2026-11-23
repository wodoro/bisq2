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

package bisq.common.asset;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

// BT-31: XMR autoconfirm is paused by the maintainers (bisq2#4178), so no code offers it while the switch is off
class CryptoAssetRepositoryTest {
    @Test
    void autoconfirmIsOffForMoneroWhileItIsPaused() {
        assertThat(CryptoAssetRepository.AUTO_CONF_ACTIVE).isFalse();
        assertThat(CryptoAssetRepository.isAutoConfSupported("XMR")).isFalse();
        assertThat(CryptoAssetRepository.XMR.isSupportAutoConf()).isFalse();
        assertThat(new CryptoAsset("XMR", "Monero", 12).isSupportAutoConf()).isFalse();
    }

    @Test
    void autoconfirmIsOffForEveryOtherCode() {
        CryptoAssetRepository.getCryptoAssets().forEach(asset ->
                assertThat(CryptoAssetRepository.isAutoConfSupported(asset.getCode())).as(asset.getCode()).isFalse());
        assertThat(CryptoAssetRepository.isAutoConfSupported("UNKNOWN")).isFalse();
    }
}

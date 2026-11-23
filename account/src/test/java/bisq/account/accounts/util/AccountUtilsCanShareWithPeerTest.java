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


package bisq.account.accounts.util;

import bisq.account.accounts.crypto.MoneroAccountPayload;
import bisq.account.accounts.crypto.OtherCryptoAssetAccountPayload;
import bisq.account.accounts.fiat.ZelleAccountPayload;
import org.junit.jupiter.api.Test;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

// BT-31: the whole account payload goes to the trade peer (MoneroPrivateViewKeyPeerExposureTest). A Monero private
// view key shows every incoming payment of the wallet, so a payload which carries one must not be shared.
class AccountUtilsCanShareWithPeerTest {
    private static final byte[] SALT = new byte[32];

    @Test
    void aMoneroPayloadWithAPrivateViewKeyCannotBeShared() {
        assertThat(AccountUtils.canShareWithPeer(monero(true, Optional.of("viewkey")))).isFalse();
    }

    // An imported Bisq 1 account can carry the key with subaddresses switched off
    @Test
    void aMoneroPayloadWithAPrivateViewKeyAndNoSubaddressesCannotBeShared() {
        assertThat(AccountUtils.canShareWithPeer(monero(false, Optional.of("viewkey")))).isFalse();
    }

    @Test
    void aMoneroPayloadWithoutAPrivateViewKeyCanBeShared() {
        assertThat(AccountUtils.canShareWithPeer(monero(false, Optional.empty()))).isTrue();
    }

    @Test
    void otherPayloadTypesCanBeShared() {
        assertThat(AccountUtils.canShareWithPeer(new OtherCryptoAssetAccountPayload("id", SALT, "DOGE", "D123", false,
                Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty()))).isTrue();
        assertThat(AccountUtils.canShareWithPeer(new ZelleAccountPayload("id", SALT, "Alice", "alice@example.com")))
                .isTrue();
    }

    private static MoneroAccountPayload monero(boolean useSubAddresses, Optional<String> privateViewKey) {
        return new MoneroAccountPayload("id", SALT, "XMR", "address", false, Optional.empty(), Optional.empty(),
                Optional.empty(), Optional.empty(), useSubAddresses, Optional.empty(), privateViewKey,
                Optional.empty(), Optional.empty(), Optional.empty());
    }
}

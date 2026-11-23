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

package bisq.account.accounts.crypto;

import org.junit.jupiter.api.Test;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

class MoneroAccountPayloadToStringTest {
    @Test
    void theToStringOfAPayloadWithSubaddressesLeavesOutThePrivateViewKey() {
        MoneroAccountPayload payload = new MoneroAccountPayload("monero-payload", "address", false, Optional.empty(),
                Optional.empty(), Optional.empty(), Optional.empty(), true, Optional.of("main-address"),
                Optional.of("private-view-key-value"), Optional.of("sub-address"), Optional.of(0), Optional.of(1));

        assertThat(payload.toString())
                .doesNotContain("private-view-key-value")
                .contains("main-address");
    }
}

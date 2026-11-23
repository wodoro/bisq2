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

package bisq.api.dto.account.crypto.monero;

import bisq.api.dto.account.PaymentAccountDto;
import bisq.api.dto.account.create.CreatePaymentAccountDto;
import bisq.api.dto.account.crypto.common.CryptoPaymentRailDto;
import org.junit.jupiter.api.Test;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

// A record prints every component in toString, so a log line which prints a Monero request or account DTO, or a DTO
// which holds one, would carry the private view key
class MoneroAccountPayloadDtoToStringTest {
    private static final String PRIVATE_VIEW_KEY = "f747f4a4838027c9af80e6364a941b60c538e67e9ea198b6ec452b74c276de06";
    private static final String ADDRESS =
            "44AFFq5kSiGBoZ4NMDwYtN18obc8AemS33DBLWs3H7otXft3XjrpDtQGv7SqSsaBYBb98uNbr2VBBEt7f2wfn3RVGQBEP3A";

    @Test
    void theCreateRequestDoesNotPrintThePrivateViewKey() {
        CreateMoneroAccountPayloadDto payload = new CreateMoneroAccountPayloadDto(ADDRESS, false, Optional.empty(),
                Optional.empty(), Optional.empty(), Optional.empty(), true, Optional.of(ADDRESS),
                Optional.of(PRIVATE_VIEW_KEY), Optional.of(ADDRESS), Optional.of(0), Optional.of(1));
        CreatePaymentAccountDto request = new CreatePaymentAccountDto("XMR", CryptoPaymentRailDto.MONERO, payload);

        assertThat(payload.toString()).contains(ADDRESS).doesNotContain(PRIVATE_VIEW_KEY);
        assertThat(request.toString()).contains(ADDRESS).doesNotContain(PRIVATE_VIEW_KEY);
    }

    @Test
    void theAccountDoesNotPrintThePrivateViewKey() {
        MoneroAccountPayloadDto payload = new MoneroAccountPayloadDto(ADDRESS, false, Optional.empty(),
                Optional.empty(), Optional.empty(), Optional.empty(), true, Optional.of(ADDRESS),
                Optional.of(PRIVATE_VIEW_KEY), Optional.of(ADDRESS), Optional.of(0), Optional.of(1),
                "Monero", "XMR", false);
        PaymentAccountDto account = new PaymentAccountDto("XMR", CryptoPaymentRailDto.MONERO, payload,
                "2026-11-23", "limit", "duration");

        assertThat(payload.toString()).contains(ADDRESS).doesNotContain(PRIVATE_VIEW_KEY);
        assertThat(account.toString()).contains(ADDRESS).doesNotContain(PRIVATE_VIEW_KEY);
    }
}

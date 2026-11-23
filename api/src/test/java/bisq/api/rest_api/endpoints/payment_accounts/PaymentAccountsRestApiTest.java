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

package bisq.api.rest_api.endpoints.payment_accounts;

import bisq.api.dto.account.create.CreatePaymentAccountDto;
import bisq.api.dto.account.crypto.common.CryptoPaymentRailDto;
import bisq.api.dto.account.crypto.monero.CreateMoneroAccountPayloadDto;
import bisq.api.dto.account.fiat.payment_method.FiatPaymentMethodDto;
import bisq.i18n.Res;
import jakarta.ws.rs.container.AsyncResponse;
import jakarta.ws.rs.core.Response;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

/**
 * Regression coverage for the mobile-client-facing GET /payment-accounts/payment-methods/fiat endpoint.
 * <p>
 * Root cause of the original bug: this endpoint iterated ALL {@code FiatPaymentRail} values (including
 * TELE_BIRR, a Bisq Easy-only rail added without a corresponding {@code FiatPaymentRailDto} constant) and
 * hand-filtered only CUSTOM and CASH_APP. Mapping TELE_BIRR through
 * {@code FiatPaymentRailDtoMapping.fromBisq2Model} then called
 * {@code FiatPaymentRailDto.valueOf("TELE_BIRR")}, which threw {@link IllegalArgumentException} since no
 * such DTO constant exists — caught by the endpoint's generic catch block and surfaced as an HTTP 500 to
 * every caller, not just Ethiopian-market ones.
 */
class PaymentAccountsRestApiTest {

    @BeforeAll
    static void initBundles() {
        // FiatPaymentMethodDtoMapping resolves trade-duration display strings via Res.get(), which
        // requires the resource bundles to be loaded first.
        Res.setAndApplyLanguageTag("en");
    }

    @Test
    void getFiatPaymentMethodsDoesNotThrowForTeleBirr() {
        PaymentAccountsRestApi restApi = new PaymentAccountsRestApi(null);

        Response response = restApi.getFiatPaymentMethods();

        assertThat(response.getStatus()).isEqualTo(Response.Status.OK.getStatusCode());
    }

    @Test
    void getFiatPaymentMethodsExcludesAccountlessOnlyRails() {
        PaymentAccountsRestApi restApi = new PaymentAccountsRestApi(null);

        Response response = restApi.getFiatPaymentMethods();

        @SuppressWarnings("unchecked")
        List<FiatPaymentMethodDto> items = (List<FiatPaymentMethodDto>) response.getEntity();
        assertThat(items).isNotEmpty();
        // TELE_BIRR has no FiatPaymentRailDto constant at all, so if it ever leaked into this list the
        // stream building `items` above would already have thrown before we got here. This assertion
        // documents the intent for future readers.
        assertThat(items)
                .extracting(FiatPaymentMethodDto::paymentRail)
                .extracting(Enum::name)
                .doesNotContain("TELE_BIRR", "CASH_APP", "CUSTOM");
    }

    // BT-31: the create request refuses what a closed feature would store, with 400 and before any account is built.
    // A refused request never reaches the account service, which this endpoint gets as null here.
    @Test
    void aMoneroAccountWithAPrivateViewKeyIsRefusedWithBadRequest() {
        Response response = addMoneroAccount(false, Optional.of("f747f4a4838027c9af80e6364a941b60c538e67e9ea198b6ec452b74c276de06"));

        assertThat(response.getStatus()).isEqualTo(Response.Status.BAD_REQUEST.getStatusCode());
        assertThat(response.getEntity()).isEqualTo(Map.of("error", "Monero subaddresses are not available yet"));
    }

    @Test
    void aMoneroAccountWithAutoconfirmIsRefusedWithBadRequest() {
        Response response = addMoneroAccount(true, Optional.empty());

        assertThat(response.getStatus()).isEqualTo(Response.Status.BAD_REQUEST.getStatusCode());
        assertThat(response.getEntity()).isEqualTo(Map.of("error", "Autoconfirm is not available"));
    }

    @Test
    void aMoneroAccountWithSubaddressesIsRefusedWithBadRequest() {
        Response response = addMoneroAccount(false, true, Optional.empty());

        assertThat(response.getStatus()).isEqualTo(Response.Status.BAD_REQUEST.getStatusCode());
        assertThat(response.getEntity()).isEqualTo(Map.of("error", "Monero subaddresses are not available yet"));
    }

    private static Response addMoneroAccount(boolean isAutoConf, Optional<String> privateViewKey) {
        return addMoneroAccount(isAutoConf, false, privateViewKey);
    }

    private static Response addMoneroAccount(boolean isAutoConf, boolean useSubAddresses, Optional<String> privateViewKey) {
        CreateMoneroAccountPayloadDto payload = new CreateMoneroAccountPayloadDto(
                "44AFFq5kSiGBoZ4NMDwYtN18obc8AemS33DBLWs3H7otXft3XjrpDtQGv7SqSsaBYBb98uNbr2VBBEt7f2wfn3RVGQBEP3A",
                false, Optional.of(isAutoConf), Optional.empty(), Optional.empty(), Optional.empty(),
                useSubAddresses, Optional.empty(), privateViewKey, Optional.empty(), Optional.empty(), Optional.empty());
        AsyncResponse asyncResponse = mock(AsyncResponse.class);

        new PaymentAccountsRestApi(null).addAccount(
                new CreatePaymentAccountDto("My Monero Account", CryptoPaymentRailDto.MONERO, payload), asyncResponse);

        ArgumentCaptor<Response> response = ArgumentCaptor.forClass(Response.class);
        verify(asyncResponse).resume(response.capture());
        return response.getValue();
    }
}

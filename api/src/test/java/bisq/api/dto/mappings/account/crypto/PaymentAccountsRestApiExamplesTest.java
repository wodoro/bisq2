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

package bisq.api.dto.mappings.account.crypto;

import bisq.account.accounts.crypto.MoneroAccountPayload;
import bisq.account.accounts.crypto.OtherCryptoAssetAccountPayload;
import bisq.api.dto.account.create.CreatePaymentAccountDto;
import bisq.api.dto.account.crypto.monero.CreateMoneroAccountPayloadDto;
import bisq.api.dto.account.crypto.other_crypto_asset.CreateOtherCryptoAssetAccountPayloadDto;
import bisq.api.rest_api.endpoints.payment_accounts.PaymentAccountsRestApi;
import bisq.common.json.JsonMapperProvider;
import com.fasterxml.jackson.databind.exc.UnrecognizedPropertyException;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.ExampleObject;
import jakarta.ws.rs.container.AsyncResponse;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The request examples of the payment account create endpoint go through the real JSON mapper, and the crypto ones
 * through the payload mapping, so a published example cannot drift from what the endpoint accepts. It lives in this
 * package to reach the package-private payload mapping without building an account (no key pair in api tests).
 */
class PaymentAccountsRestApiExamplesTest {
    // As published by v2.1.15
    private static final String LTC_EXAMPLE_2_1_15 = "{\n  \"accountName\": \"My LTC Account\",\n  \"paymentRail\": \"OTHER_CRYPTO_ASSET\",\n  \"accountPayload\": {\n    \"currencyCode\": \"LTC\",\n    \"address\": \"ltc1....\",\n    \"isInstant\": false,\n    \"isAutoConf\": false,\n    \"autoConfNumConfirmations\": 1,\n    \"autoConfMaxTradeAmount\": 100000,\n    \"autoConfExplorerUrls\": \"https://blockchair.com/litecoin\"\n  }\n}";
    private static final String MONERO_EXAMPLE_2_1_15 = "{\n  \"accountName\": \"My Monero Account\",\n  \"paymentRail\": \"MONERO\",\n  \"accountPayload\": {\n    \"currencyCode\": \"XMR\",\n    \"address\": \"84f....\",\n    \"isInstant\": false,\n    \"isAutoConf\": false,\n    \"autoConfNumConfirmations\": 1,\n    \"autoConfMaxTradeAmount\": 100000,\n    \"autoConfExplorerUrls\": \"https://xmrchain.net\",\n    \"useSubAddresses\": false,\n    \"mainAddress\": null,\n    \"privateViewKey\": null,\n    \"subAddress\": null,\n    \"accountIndex\": null,\n    \"initialSubAddressIndex\": null\n  }\n}";
    private static final String CURRENCY_CODE_LINE = "\n    \"currencyCode\": \"XMR\",";

    @Test
    void everyPublishedExampleIsAccepted() throws Exception {
        List<ExampleObject> examples = addAccountExamples();
        assertThat(examples).extracting(ExampleObject::name)
                .contains("Monero account", "Other crypto account");

        for (ExampleObject example : examples) {
            CreatePaymentAccountDto request = parse(example.value());
            if (request.accountPayload() instanceof CreateMoneroAccountPayloadDto monero) {
                MoneroAccountDtoMapping.toPayload(monero);
            } else if (request.accountPayload() instanceof CreateOtherCryptoAssetAccountPayloadDto otherCrypto) {
                OtherCryptoAssetAccountDtoMapping.toPayload(otherCrypto);
            }
        }
    }

    // DC-01: version 2.1.15 stored these autoconfirm values; they are now dropped instead of refused
    @Test
    void theOtherCryptoExampleOfVersion2115IsAcceptedWithoutItsAutoconfirmValues() throws Exception {
        CreatePaymentAccountDto request = parse(LTC_EXAMPLE_2_1_15);

        OtherCryptoAssetAccountPayload payload = OtherCryptoAssetAccountDtoMapping.toPayload(
                (CreateOtherCryptoAssetAccountPayloadDto) request.accountPayload());

        assertThat(payload.getIsAutoConf()).isEmpty();
        assertThat(payload.getAutoConfNumConfirmations()).isEmpty();
        assertThat(payload.getAutoConfMaxTradeAmount()).isEmpty();
        assertThat(payload.getAutoConfExplorerUrls()).isEmpty();
    }

    // The Monero request has no currencyCode field and the mapper refuses unknown fields, so this example never
    // created an account in any version. Not a regression.
    @Test
    void theMoneroExampleOfVersion2115NeverDeserialized() {
        assertThatThrownBy(() -> parse(MONERO_EXAMPLE_2_1_15))
                .isInstanceOf(UnrecognizedPropertyException.class)
                .hasMessageContaining("currencyCode");
    }

    @Test
    void theMoneroExampleOfVersion2115WithoutItsCurrencyCodeIsAcceptedWithoutItsAutoconfirmValues() throws Exception {
        assertThat(MONERO_EXAMPLE_2_1_15).contains(CURRENCY_CODE_LINE);
        CreatePaymentAccountDto request = parse(MONERO_EXAMPLE_2_1_15.replace(CURRENCY_CODE_LINE, ""));

        MoneroAccountPayload payload = MoneroAccountDtoMapping.toPayload(
                (CreateMoneroAccountPayloadDto) request.accountPayload());

        assertThat(payload.getIsAutoConf()).isEmpty();
        assertThat(payload.getAutoConfNumConfirmations()).isEmpty();
        assertThat(payload.getAutoConfMaxTradeAmount()).isEmpty();
        assertThat(payload.getAutoConfExplorerUrls()).isEmpty();
    }

    private static CreatePaymentAccountDto parse(String json) throws Exception {
        return JsonMapperProvider.get().readValue(json, CreatePaymentAccountDto.class);
    }

    private static List<ExampleObject> addAccountExamples() throws NoSuchMethodException {
        Operation operation = PaymentAccountsRestApi.class
                .getMethod("addAccount", CreatePaymentAccountDto.class, AsyncResponse.class)
                .getAnnotation(Operation.class);
        return Arrays.stream(operation.requestBody().content())
                .flatMap(content -> Arrays.stream(content.examples()))
                .toList();
    }
}

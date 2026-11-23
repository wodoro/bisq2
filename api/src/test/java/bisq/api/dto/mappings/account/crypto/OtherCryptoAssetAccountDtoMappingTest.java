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

import bisq.account.accounts.crypto.OtherCryptoAssetAccountPayload;
import bisq.api.dto.account.crypto.other_crypto_asset.CreateOtherCryptoAssetAccountPayloadDto;
import org.junit.jupiter.api.Test;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

// BT-31 and DC-01: no crypto asset offers autoconfirm. A request which switches it on is refused; the other
// autoconfirm values are dropped, so the payload stores none of them.
// The cases build the payload only: building the account creates a key pair, which fails in this module's tests
// because two BouncyCastle jars with different signers are on its test class path.
class OtherCryptoAssetAccountDtoMappingTest {
    private static final String ADDRESS = "LTC-address";

    @Test
    void aPlainAccountIsAccepted() {
        OtherCryptoAssetAccountPayload payload = OtherCryptoAssetAccountDtoMapping.toPayload(
                dto(Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty()));

        assertThat(payload.getCurrencyCode()).isEqualTo("LTC");
        assertThat(payload.getAddress()).isEqualTo(ADDRESS);
    }

    @Test
    void autoconfirmSwitchedOffIsStoredAsEmpty() {
        OtherCryptoAssetAccountPayload payload = OtherCryptoAssetAccountDtoMapping.toPayload(
                dto(Optional.of(false), Optional.empty(), Optional.empty(), Optional.empty()));

        assertThat(payload.getIsAutoConf()).isEmpty();
    }

    // A JSON request which leaves out the optional fields can map them to null instead of an empty Optional
    @Test
    void optionalFieldsMappedToNullAreAccepted() {
        CreateOtherCryptoAssetAccountPayloadDto dto = new CreateOtherCryptoAssetAccountPayloadDto("LTC", ADDRESS, false,
                null, null, null, null);

        assertThatCode(() -> OtherCryptoAssetAccountDtoMapping.toPayload(dto).toProto(false)).doesNotThrowAnyException();
    }

    @Test
    void autoconfirmSwitchedOnIsRejected() {
        assertThatThrownBy(() -> OtherCryptoAssetAccountDtoMapping.toBisq2Model("LTC",
                dto(Optional.of(true), Optional.empty(), Optional.empty(), Optional.empty())))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Autoconfirm");
    }

    @Test
    void aNumberOfConfirmationsIsIgnored() {
        OtherCryptoAssetAccountPayload payload = OtherCryptoAssetAccountDtoMapping.toPayload(
                dto(Optional.empty(), Optional.of(10), Optional.empty(), Optional.empty()));

        assertThat(payload.getAutoConfNumConfirmations()).isEmpty();
    }

    @Test
    void aMaxTradeAmountIsIgnored() {
        OtherCryptoAssetAccountPayload payload = OtherCryptoAssetAccountDtoMapping.toPayload(
                dto(Optional.empty(), Optional.empty(), Optional.of(10_000_000L), Optional.empty()));

        assertThat(payload.getAutoConfMaxTradeAmount()).isEmpty();
    }

    @Test
    void explorerUrlsAreIgnored() {
        OtherCryptoAssetAccountPayload payload = OtherCryptoAssetAccountDtoMapping.toPayload(
                dto(Optional.of(false), Optional.empty(), Optional.empty(), Optional.of("https://explorer.example")));

        assertThat(payload.getAutoConfExplorerUrls()).isEmpty();
    }

    @Test
    void ignoredValuesLeaveThePayloadUnchanged() {
        OtherCryptoAssetAccountPayload withIgnoredValues = OtherCryptoAssetAccountDtoMapping.toPayload(
                dto(Optional.of(false), Optional.of(1), Optional.of(100_000L), Optional.of("https://explorer.example")));
        OtherCryptoAssetAccountPayload plain = OtherCryptoAssetAccountDtoMapping.toPayload(
                dto(Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty()));

        assertThat(withIgnoredValues.toProto(false).toBuilder().clearId().clearSalt().build())
                .isEqualTo(plain.toProto(false).toBuilder().clearId().clearSalt().build());
    }

    private static CreateOtherCryptoAssetAccountPayloadDto dto(Optional<Boolean> isAutoConf,
                                                               Optional<Integer> numConfirmations,
                                                               Optional<Long> maxTradeAmount,
                                                               Optional<String> explorerUrls) {
        return new CreateOtherCryptoAssetAccountPayloadDto("LTC", ADDRESS, false, isAutoConf,
                numConfirmations, maxTradeAmount, explorerUrls);
    }
}

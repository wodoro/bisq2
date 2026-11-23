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
import bisq.account.protobuf.AccountPayload;
import bisq.api.dto.account.crypto.monero.CreateMoneroAccountPayloadDto;
import org.junit.jupiter.api.Test;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

// BT-31 and DC-01: the REST create path refuses a request which switches on autoconfirm or subaddresses, or which
// carries a private view key. Other values of these features are dropped, so the payload stores none of them.
// The cases build the payload only: building the account creates a key pair, which fails in this module's tests
// because two BouncyCastle jars with different signers are on its test class path.
class MoneroAccountDtoMappingTest {
    private static final String PRIVATE_VIEW_KEY = "f747f4a4838027c9af80e6364a941b60c538e67e9ea198b6ec452b74c276de06";
    private static final String ADDRESS =
            "44AFFq5kSiGBoZ4NMDwYtN18obc8AemS33DBLWs3H7otXft3XjrpDtQGv7SqSsaBYBb98uNbr2VBBEt7f2wfn3RVGQBEP3A";

    @Test
    void aPlainAccountIsAccepted() {
        MoneroAccountPayload payload = MoneroAccountDtoMapping.toPayload(plain(Optional.empty()));

        assertThat(payload.getAddress()).isEqualTo(ADDRESS);
        assertThat(payload.isUseSubAddresses()).isFalse();
    }

    // As the desktop forms do while autoconfirm is not supported: new accounts store no autoconfirm setting
    @Test
    void autoconfirmSwitchedOffIsStoredAsEmpty() {
        MoneroAccountPayload payload = MoneroAccountDtoMapping.toPayload(plain(Optional.of(false)));

        assertThat(payload.getIsAutoConf()).isEmpty();
    }

    // A JSON request which leaves out the optional fields can map them to null instead of an empty Optional
    @Test
    void optionalFieldsMappedToNullAreAccepted() {
        CreateMoneroAccountPayloadDto dto = new CreateMoneroAccountPayloadDto(ADDRESS, false, null,
                null, null, null,
                false, null, null, null, null, null);

        assertThatCode(() -> MoneroAccountDtoMapping.toPayload(dto).toProto(false)).doesNotThrowAnyException();
    }

    @Test
    void autoconfirmSwitchedOnIsRejected() {
        assertRejected(plain(Optional.of(true)));
    }

    @Test
    void aNumberOfConfirmationsIsIgnored() {
        MoneroAccountPayload payload = MoneroAccountDtoMapping.toPayload(
                autoConf(Optional.of(10), Optional.empty(), Optional.empty()));

        assertThat(payload.getAutoConfNumConfirmations()).isEmpty();
    }

    @Test
    void aMaxTradeAmountIsIgnored() {
        MoneroAccountPayload payload = MoneroAccountDtoMapping.toPayload(
                autoConf(Optional.empty(), Optional.of(10_000_000L), Optional.empty()));

        assertThat(payload.getAutoConfMaxTradeAmount()).isEmpty();
    }

    @Test
    void explorerUrlsAreIgnored() {
        MoneroAccountPayload payload = MoneroAccountDtoMapping.toPayload(
                autoConf(Optional.empty(), Optional.empty(), Optional.of("https://xmrblocks.bisq.services")));

        assertThat(payload.getAutoConfExplorerUrls()).isEmpty();
    }

    @Test
    void subaddressesAreRejected() {
        assertSubAddressRejected(subAddresses(true, Optional.empty(), Optional.empty(), Optional.empty(),
                Optional.empty(), Optional.empty()));
    }

    @Test
    void aMainAddressIsIgnored() {
        MoneroAccountPayload payload = MoneroAccountDtoMapping.toPayload(subAddresses(false, Optional.of(ADDRESS),
                Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty()));

        assertThat(payload.getMainAddress()).isEmpty();
    }

    // The private view key shows every incoming payment of the wallet; it must not be stored without subaddresses
    // either, because the account payload goes to the trade peer whole. A client which sends it is told so.
    @Test
    void aPrivateViewKeyWithoutSubaddressesIsRejected() {
        assertSubAddressRejected(subAddresses(false, Optional.empty(), Optional.of(PRIVATE_VIEW_KEY), Optional.empty(),
                Optional.empty(), Optional.empty()));
    }

    @Test
    void aBlankPrivateViewKeyIsRejected() {
        assertSubAddressRejected(subAddresses(false, Optional.empty(), Optional.of(""), Optional.empty(),
                Optional.empty(), Optional.empty()));
    }

    @Test
    void aPrivateViewKeyWithSubaddressesIsRejected() {
        assertSubAddressRejected(subAddresses(true, Optional.of(ADDRESS), Optional.of(PRIVATE_VIEW_KEY),
                Optional.empty(), Optional.empty(), Optional.empty()));
    }

    @Test
    void aSubaddressIsIgnored() {
        MoneroAccountPayload payload = MoneroAccountDtoMapping.toPayload(subAddresses(false, Optional.empty(),
                Optional.empty(), Optional.of(ADDRESS), Optional.empty(), Optional.empty()));

        assertThat(payload.getSubAddress()).isEmpty();
    }

    @Test
    void anAccountIndexIsIgnored() {
        MoneroAccountPayload payload = MoneroAccountDtoMapping.toPayload(subAddresses(false, Optional.empty(),
                Optional.empty(), Optional.empty(), Optional.of(0), Optional.empty()));

        assertThat(payload.getAccountIndex()).isEmpty();
    }

    @Test
    void anInitialSubaddressIndexIsIgnored() {
        MoneroAccountPayload payload = MoneroAccountDtoMapping.toPayload(subAddresses(false, Optional.empty(),
                Optional.empty(), Optional.empty(), Optional.empty(), Optional.of(1)));

        assertThat(payload.getInitialSubAddressIndex()).isEmpty();
    }

    // Every fingerprint input (payment method, currency code, address, main address, private view key) is a proto
    // field, so equal protos without id and salt also mean an unchanged account fingerprint
    @Test
    void ignoredValuesLeaveThePayloadUnchanged() {
        CreateMoneroAccountPayloadDto withIgnoredValues = new CreateMoneroAccountPayloadDto(ADDRESS, false,
                Optional.of(false), Optional.of(10), Optional.of(10_000_000L), Optional.of("https://xmrblocks.bisq.services"),
                false, Optional.of(ADDRESS), Optional.empty(), Optional.of(ADDRESS), Optional.of(0), Optional.of(1));

        assertThat(withoutIdAndSalt(MoneroAccountDtoMapping.toPayload(withIgnoredValues)))
                .isEqualTo(withoutIdAndSalt(MoneroAccountDtoMapping.toPayload(plain(Optional.empty()))));
    }

    private static AccountPayload withoutIdAndSalt(MoneroAccountPayload payload) {
        return payload.toProto(false).toBuilder().clearId().clearSalt().build();
    }

    private static void assertSubAddressRejected(CreateMoneroAccountPayloadDto dto) {
        assertThatThrownBy(() -> MoneroAccountDtoMapping.toBisq2Model("XMR", dto))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("subaddresses are not available");
    }

    private static CreateMoneroAccountPayloadDto subAddresses(boolean useSubAddresses,
                                                              Optional<String> mainAddress,
                                                              Optional<String> privateViewKey,
                                                              Optional<String> subAddress,
                                                              Optional<Integer> accountIndex,
                                                              Optional<Integer> initialSubAddressIndex) {
        return new CreateMoneroAccountPayloadDto(ADDRESS, false, Optional.empty(),
                Optional.empty(), Optional.empty(), Optional.empty(),
                useSubAddresses, mainAddress, privateViewKey, subAddress, accountIndex, initialSubAddressIndex);
    }

    private static void assertRejected(CreateMoneroAccountPayloadDto dto) {
        assertThatThrownBy(() -> MoneroAccountDtoMapping.toBisq2Model("XMR", dto))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Autoconfirm");
    }

    private static CreateMoneroAccountPayloadDto plain(Optional<Boolean> isAutoConf) {
        return new CreateMoneroAccountPayloadDto(ADDRESS, false, isAutoConf,
                Optional.empty(), Optional.empty(), Optional.empty(),
                false, Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty());
    }

    private static CreateMoneroAccountPayloadDto autoConf(Optional<Integer> numConfirmations,
                                                          Optional<Long> maxTradeAmount,
                                                          Optional<String> explorerUrls) {
        return new CreateMoneroAccountPayloadDto(ADDRESS, false, Optional.empty(),
                numConfirmations, maxTradeAmount, explorerUrls,
                false, Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty());
    }
}

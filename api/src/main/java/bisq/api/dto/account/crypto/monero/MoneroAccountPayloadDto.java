package bisq.api.dto.account.crypto.monero;

import bisq.api.dto.account.crypto.common.CryptoAssetAccountPayloadDto;

import java.util.Optional;

public record MoneroAccountPayloadDto(
        String address,
        boolean isInstant,
        Optional<Boolean> isAutoConf,
        Optional<Integer> autoConfNumConfirmations,
        Optional<Long> autoConfMaxTradeAmount,
        Optional<String> autoConfExplorerUrls,
        boolean useSubAddresses,
        Optional<String> mainAddress,
        Optional<String> privateViewKey,
        Optional<String> subAddress,
        Optional<Integer> accountIndex,
        Optional<Integer> initialSubAddressIndex,
        String currencyName,
        String currencyCode,
        boolean supportAutoConf
) implements CryptoAssetAccountPayloadDto {
    // The private view key shows every incoming payment of the wallet, so it is left out of any log line which prints
    // this account or an account DTO which holds it
    @Override
    public String toString() {
        return "MoneroAccountPayloadDto[address=" + address +
                ", isInstant=" + isInstant +
                ", isAutoConf=" + isAutoConf +
                ", autoConfNumConfirmations=" + autoConfNumConfirmations +
                ", autoConfMaxTradeAmount=" + autoConfMaxTradeAmount +
                ", autoConfExplorerUrls=" + autoConfExplorerUrls +
                ", useSubAddresses=" + useSubAddresses +
                ", mainAddress=" + mainAddress +
                ", subAddress=" + subAddress +
                ", accountIndex=" + accountIndex +
                ", initialSubAddressIndex=" + initialSubAddressIndex +
                ", currencyName=" + currencyName +
                ", currencyCode=" + currencyCode +
                ", supportAutoConf=" + supportAutoConf +
                "]";
    }
}

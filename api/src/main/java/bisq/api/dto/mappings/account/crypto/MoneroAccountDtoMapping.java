package bisq.api.dto.mappings.account.crypto;

import bisq.account.accounts.AccountOrigin;
import bisq.account.accounts.crypto.MoneroAccount;
import bisq.account.accounts.crypto.MoneroAccountPayload;
import bisq.api.dto.account.PaymentAccountDto;
import bisq.api.dto.account.crypto.monero.MoneroAccountPayloadDto;
import bisq.api.dto.account.crypto.common.CryptoPaymentRailDto;
import bisq.api.dto.account.crypto.monero.CreateMoneroAccountPayloadDto;
import bisq.api.dto.mappings.account.PaymentAccountDtoMappingHelper;
import bisq.common.asset.CryptoAssetRepository;
import bisq.common.util.StringUtils;

import static bisq.api.dto.mappings.account.crypto.CryptoAssetAccountDtoChecks.isSwitchedOn;
import static bisq.api.dto.mappings.account.crypto.CryptoAssetAccountDtoChecks.keepIf;

public class MoneroAccountDtoMapping {
    public static MoneroAccount toBisq2Model(String accountName, CreateMoneroAccountPayloadDto payloadDto) {
        MoneroAccountPayload payload = toPayload(payloadDto);
        return new MoneroAccount(
                StringUtils.createUid(),
                System.currentTimeMillis(),
                accountName,
                payload,
                PaymentAccountDtoMappingHelper.createDefaultKeyPair(),
                PaymentAccountDtoMappingHelper.getDefaultKeyType(),
                AccountOrigin.BISQ2_NEW
        );
    }

    // The values of a feature which is off for this request are dropped, as the account forms do
    static MoneroAccountPayload toPayload(CreateMoneroAccountPayloadDto payloadDto) {
        verify(payloadDto);
        boolean autoConfSupported = CryptoAssetRepository.isAutoConfSupported(CryptoAssetRepository.XMR.getCode());
        boolean autoConfOn = autoConfSupported && isSwitchedOn(payloadDto.isAutoConf());
        boolean subAddresses = payloadDto.useSubAddresses();
        return new MoneroAccountPayload(
                StringUtils.createUid(),
                payloadDto.address(),
                payloadDto.isInstant(),
                keepIf(autoConfSupported, payloadDto.isAutoConf()),
                keepIf(autoConfOn, payloadDto.autoConfNumConfirmations()),
                keepIf(autoConfOn, payloadDto.autoConfMaxTradeAmount()),
                keepIf(autoConfOn, payloadDto.autoConfExplorerUrls()),
                subAddresses,
                keepIf(subAddresses, payloadDto.mainAddress()),
                keepIf(subAddresses, payloadDto.privateViewKey()),
                keepIf(subAddresses, payloadDto.subAddress()),
                keepIf(subAddresses, payloadDto.accountIndex()),
                keepIf(subAddresses, payloadDto.initialSubAddressIndex())
        );
    }

    static void verify(CreateMoneroAccountPayloadDto payloadDto) {
        CryptoAssetAccountDtoChecks.verifyAutoConf(CryptoAssetRepository.XMR.getCode(), payloadDto.isAutoConf());
        CryptoAssetAccountDtoChecks.verifySubAddresses(payloadDto.useSubAddresses(), payloadDto.privateViewKey());
    }

    public static PaymentAccountDto fromBisq2Model(MoneroAccount account) {

        MoneroAccountPayload payload = account.getAccountPayload();
        return new PaymentAccountDto(
                account.getAccountName(),
                CryptoPaymentRailDto.MONERO,
                new MoneroAccountPayloadDto(
                        payload.getAddress(),
                        payload.isInstant(),
                        payload.getIsAutoConf(),
                        payload.getAutoConfNumConfirmations(),
                        payload.getAutoConfMaxTradeAmount(),
                        payload.getAutoConfExplorerUrls(),
                        payload.isUseSubAddresses(),
                        payload.getMainAddress(),
                        payload.getPrivateViewKey(),
                        payload.getSubAddress(),
                        payload.getAccountIndex(),
                        payload.getInitialSubAddressIndex(),
                        payload.getPaymentMethod().getName(),
                        payload.getCurrencyCode(),
                        CryptoAssetRepository.isAutoConfSupported(payload.getCurrencyCode())
                ),
                PaymentAccountDtoMappingHelper.getCreationDate(account),
                PaymentAccountDtoMappingHelper.getTradeLimitInfo(account),
                PaymentAccountDtoMappingHelper.getTradeDuration(account)
        );
    }
}

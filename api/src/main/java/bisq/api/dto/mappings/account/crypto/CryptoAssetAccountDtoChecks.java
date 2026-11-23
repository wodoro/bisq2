package bisq.api.dto.mappings.account.crypto;

import bisq.account.accounts.crypto.MoneroAccountPayload;
import bisq.common.asset.CryptoAssetRepository;

import java.util.Optional;

/**
 * Checks of a create request for a crypto asset account. A request which switches on a feature that is not
 * available, or carries a Monero private view key, is refused with an IllegalArgumentException (HTTP 400). Other
 * values of an unavailable feature have no reader, so they are dropped: version 2.1.15 stored them, its clients
 * still send them, and a stored value would go to the trade peer with the payload.
 */
final class CryptoAssetAccountDtoChecks {
    private CryptoAssetAccountDtoChecks() {
    }

    static void verifyAutoConf(String currencyCode, Optional<Boolean> isAutoConf) {
        if (!CryptoAssetRepository.isAutoConfSupported(currencyCode) && isSwitchedOn(isAutoConf)) {
            throw new IllegalArgumentException("Autoconfirm is not available");
        }
    }

    // The private view key shows every incoming payment of the wallet and goes to the peer with the payload. It is
    // refused also once subaddress creation is available, if the request does not use subaddresses.
    static void verifySubAddresses(boolean useSubAddresses, Optional<String> privateViewKey) {
        boolean hasPrivateViewKey = isPresent(privateViewKey);
        if ((!MoneroAccountPayload.SUB_ADDRESS_CREATION_AVAILABLE && (useSubAddresses || hasPrivateViewKey))
                || (!useSubAddresses && hasPrivateViewKey)) {
            throw new IllegalArgumentException("Monero subaddresses are not available yet");
        }
    }

    static <T> Optional<T> keepIf(boolean keep, Optional<T> value) {
        return keep && value != null ? value : Optional.empty();
    }

    static boolean isSwitchedOn(Optional<Boolean> value) {
        return isPresent(value) && value.get();
    }

    // A JSON request which leaves out an optional field can map it to null instead of an empty Optional
    static boolean isPresent(Optional<?> value) {
        return value != null && value.isPresent();
    }
}

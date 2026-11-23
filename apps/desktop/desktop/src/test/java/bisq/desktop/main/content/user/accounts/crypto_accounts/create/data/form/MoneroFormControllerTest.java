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


package bisq.desktop.main.content.user.accounts.crypto_accounts.create.data.form;

import bisq.account.accounts.crypto.MoneroAccountPayload;
import bisq.account.payment_method.crypto.CryptoPaymentMethod;
import bisq.common.observable.Observable;
import bisq.desktop.common.Transitions;
import bisq.desktop.testutil.JavaFxToolkitExtension;
import bisq.settings.SettingsService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.parallel.ResourceAccessMode;
import org.junit.jupiter.api.parallel.ResourceLock;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

// BT-31: the subaddress derivation is a stub (bisq2#4373) and a stored private view key goes to the trade peer, so
// while subaddress creation is not available the form creates no account with subaddress data, whatever the inputs
// hold, and no account with autoconfirm values while autoconfirm is paused.
@ExtendWith(JavaFxToolkitExtension.class)
@ResourceLock(value = "Transitions.settingsService", mode = ResourceAccessMode.READ_WRITE)
class MoneroFormControllerTest {
    private static final String ADDRESS =
            "44AFFq5kSiGBoZ4NMDwYtN18obc8AemS33DBLWs3H7otXft3XjrpDtQGv7SqSsaBYBb98uNbr2VBBEt7f2wfn3RVGQBEP3A";
    private static final String PRIVATE_VIEW_KEY = "f747f4a4838027c9af80e6364a941b60c538e67e9ea198b6ec452b74c276de06";

    @Test
    void subaddressInputsDoNotReachThePayloadWhileSubaddressCreationIsNotAvailable() {
        MoneroAccountPayload payload = MoneroFormController.createAccountPayload(modelWithSubaddressInputs(), false);

        assertThat(payload.getAddress()).isEqualTo(ADDRESS);
        assertThat(payload.isUseSubAddresses()).isFalse();
        assertThat(payload.getMainAddress()).isEmpty();
        assertThat(payload.getPrivateViewKey()).isEmpty();
        assertThat(payload.getSubAddress()).isEmpty();
        assertThat(payload.getAccountIndex()).isEmpty();
        assertThat(payload.getInitialSubAddressIndex()).isEmpty();
    }

    @Test
    void subaddressInputsReachThePayloadOnceSubaddressCreationIsAvailable() {
        MoneroAccountPayload payload = MoneroFormController.createAccountPayload(modelWithSubaddressInputs(), true);

        assertThat(payload.isUseSubAddresses()).isTrue();
        assertThat(payload.getMainAddress()).contains(ADDRESS);
        assertThat(payload.getPrivateViewKey()).contains(PRIVATE_VIEW_KEY);
        assertThat(payload.getAccountIndex()).contains(0);
        assertThat(payload.getInitialSubAddressIndex()).contains(1);
    }

    @Test
    void autoconfirmInputsDoNotReachThePayloadWhileAutoconfirmIsNotSupported() {
        MoneroFormModel model = modelWithSubaddressInputs();
        model.getIsAutoConf().set(true);
        model.getAutoConfNumConfirmations().set("5");
        model.getAutoConfMaxTradeAmount().set("0.1");
        model.getAutoConfExplorerUrls().set("https://xmrblocks.bisq.services");

        MoneroAccountPayload payload = MoneroFormController.createAccountPayload(model, false);

        assertThat(model.isAutoConfSupported()).isFalse();
        assertThat(payload.getIsAutoConf()).isEmpty();
        assertThat(payload.getAutoConfNumConfirmations()).isEmpty();
        assertThat(payload.getAutoConfMaxTradeAmount()).isEmpty();
        assertThat(payload.getAutoConfExplorerUrls()).isEmpty();
    }

    @Test
    void theSubaddressSwitchIsNotShownWhileSubaddressCreationIsNotAvailable() {
        SettingsService settingsService = mock(SettingsService.class);
        when(settingsService.getUseAnimations()).thenReturn(new Observable<>(false));
        Transitions.setSettingsService(settingsService);
        try {
            JavaFxToolkitExtension.runOnFxThread(() -> {
                MoneroFormView view = new MoneroFormView(new MoneroFormModel("monero", new CryptoPaymentMethod("XMR")),
                        mock(MoneroFormController.class));

                assertThat(view.useSubAddressesAction().getParent().isVisible()).isFalse();
                assertThat(view.useSubAddressesAction().getParent().isManaged()).isFalse();
            });
        } finally {
            Transitions.setSettingsService(null);
        }
    }

    // As the inputs stand after a user switched subaddresses on, filled the fields, and the stub derived a subaddress
    private static MoneroFormModel modelWithSubaddressInputs() {
        MoneroFormModel model = new MoneroFormModel("payload-id", new CryptoPaymentMethod("XMR"));
        model.getAddress().set(ADDRESS);
        model.getUseSubAddresses().set(true);
        model.getMainAddress().set(ADDRESS);
        model.getPrivateViewKey().set(PRIVATE_VIEW_KEY);
        model.getSubAddress().set("TODO: SubAddress creation not implemented yet");
        model.getAccountIndex().set("0");
        model.getInitialSubAddressIndex().set("1");
        return model;
    }
}

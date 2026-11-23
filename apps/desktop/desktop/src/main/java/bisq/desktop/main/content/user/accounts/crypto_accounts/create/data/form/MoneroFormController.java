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
import bisq.account.payment_method.DigitalAssetPaymentMethod;
import bisq.common.util.StringUtils;
import bisq.desktop.ServiceProvider;
import bisq.presentation.parser.AmountParser;
import com.google.common.annotations.VisibleForTesting;
import lombok.extern.slf4j.Slf4j;
import org.fxmisc.easybind.EasyBind;
import org.fxmisc.easybind.Subscription;

import java.util.Optional;

@Slf4j
public class MoneroFormController extends FormController<MoneroFormView, MoneroFormModel, MoneroAccountPayload> {
    private Subscription createSubAddressPin;

    public MoneroFormController(ServiceProvider serviceProvider, DigitalAssetPaymentMethod paymentMethod) {
        super(serviceProvider, paymentMethod);
    }

    @Override
    public void onActivate() {
        super.onActivate();

        // The derivation is a stub, so it runs only once subaddress creation is available
        if (MoneroAccountPayload.SUB_ADDRESS_CREATION_AVAILABLE) {
            createSubAddressPin = EasyBind.subscribe(EasyBind.combine(model.getMainAddress(),
                            model.getPrivateViewKey(),
                            model.getAccountIndex(),
                            model.getInitialSubAddressIndex(),
                            this::createSubAddress),
                    subAddress -> model.getSubAddress().set(subAddress));
        }
    }

    @Override
    public void onDeactivate() {
        super.onDeactivate();

        if (createSubAddressPin != null) {
            createSubAddressPin.unsubscribe();
            createSubAddressPin = null;
        }
    }

    @Override
    protected MoneroFormView createView() {
        return new MoneroFormView(model, this);
    }

    @Override
    protected MoneroFormModel createModel(DigitalAssetPaymentMethod paymentMethod) {
        return new MoneroFormModel(StringUtils.createUid(), paymentMethod);
    }

    @Override
    public MoneroAccountPayload createAccountPayload() {
        return createAccountPayload(model, MoneroAccountPayload.SUB_ADDRESS_CREATION_AVAILABLE);
    }

    // Reads the inputs only of the features which are available. The inputs of a hidden feature can still hold values,
    // for example after a user switched subaddresses on and off again, and must not reach the payload: a stored
    // private view key goes to the trade peer with it.
    @VisibleForTesting
    static MoneroAccountPayload createAccountPayload(MoneroFormModel model, boolean subAddressCreationAvailable) {
        boolean isAutoConfSupported = model.isAutoConfSupported();
        Optional<Boolean> isAutoConf = isAutoConfSupported ? Optional.of(model.getIsAutoConf().get()) : Optional.empty();
        Optional<Integer> autoConfNumConfirmations = Optional.ofNullable(model.getAutoConfNumConfirmations().get())
                .filter(e -> isAutoConfSupported)
                .map(Integer::valueOf);
        Optional<Long> autoConfMaxTradeAmount = Optional.ofNullable(model.getAutoConfMaxTradeAmount().get())
                .filter(e -> isAutoConfSupported)
                .map(e -> AmountParser.parse(e, "BTC").getValue());
        Optional<String> autoConfExplorerUrls = Optional.ofNullable(model.getAutoConfExplorerUrls().get())
                .filter(e -> isAutoConfSupported);

        boolean useSubAddresses = subAddressCreationAvailable && model.getUseSubAddresses().get();
        Optional<String> mainAddress = Optional.ofNullable(model.getMainAddress().get())
                .filter(e -> useSubAddresses);
        Optional<String> privateViewKey = Optional.ofNullable(model.getPrivateViewKey().get())
                .filter(e -> useSubAddresses);
        Optional<String> subAddress = Optional.ofNullable(model.getSubAddress().get())
                .filter(e -> useSubAddresses);
        Optional<Integer> accountIndex = Optional.ofNullable(model.getAccountIndex().get())
                .filter(e -> useSubAddresses)
                .map(Integer::valueOf);
        Optional<Integer> initialSubAddressIndex = Optional.ofNullable(model.getInitialSubAddressIndex().get())
                .filter(e -> useSubAddresses)
                .map(Integer::valueOf);

        return new MoneroAccountPayload(model.getId(),
                model.getAddress().get(),
                model.getIsInstant().get(),
                isAutoConf,
                autoConfNumConfirmations,
                autoConfMaxTradeAmount,
                autoConfExplorerUrls,
                useSubAddresses,
                mainAddress,
                privateViewKey,
                subAddress,
                accountIndex,
                initialSubAddressIndex
        );
    }

    void onUseSubAddressesToggled(boolean selected) {
        model.getUseSubAddresses().set(selected);
    }

    // TODO impl. following Bisq 1 `bisq.core.payment.XmrAccountDelegate.createAndSetNewSubAddress`
    private String createSubAddress(String mainAddress,
                                    String privateViewKey,
                                    String accountIndex,
                                    String initialSubAddressIndex) {
        return "TODO: SubAddress creation not implemented yet";
    }

}
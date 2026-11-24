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

package bisq.desktop_ui_harness_app;

import bisq.account.AccountService;
import bisq.account.accounts.Account;
import bisq.account.payment_method.fiat.FiatPaymentMethod;
import bisq.account.payment_method.fiat.FiatPaymentRail;
import bisq.desktop_ui_harness_app.PaymentAccountFixture.AccountChoice;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class PaymentAccountFixtureTest {
    @Test
    void theAccountsAreRead() {
        assertThat(PaymentAccountFixture.fromProperties(Map.<String, String>of()::get)).isEmpty();
        assertThat(PaymentAccountFixture.fromProperties(Map.of(
                PaymentAccountFixture.ACCOUNTS_PROPERTY, "SEPA, HAL_CASH,SEPA")::get))
                .containsExactly(AccountChoice.SEPA, AccountChoice.HAL_CASH);
        assertThatThrownBy(() -> PaymentAccountFixture.fromProperties(Map.of(
                PaymentAccountFixture.ACCOUNTS_PROPERTY, "ZELLE")::get))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void eachAccountHasItsPaymentMethod() {
        assertThat(PaymentAccountFixture.createAccount(AccountChoice.HAL_CASH).getPaymentMethod())
                .isEqualTo(FiatPaymentMethod.fromPaymentRail(FiatPaymentRail.HAL_CASH));
        assertThat(PaymentAccountFixture.createAccount(AccountChoice.SEPA).getPaymentMethod())
                .isEqualTo(FiatPaymentMethod.fromPaymentRail(FiatPaymentRail.SEPA));
        assertThat(PaymentAccountFixture.createAccount(AccountChoice.MERCADO_PAGO).getPaymentMethod())
                .isEqualTo(FiatPaymentMethod.fromPaymentRail(FiatPaymentRail.MERCADO_PAGO));
        assertThat(PaymentAccountFixture.createAccount(AccountChoice.MONERO).getPaymentMethod().getId()).isEqualTo("XMR");
    }

    @Test
    void anAccountIsAddedOnce() {
        AccountService accountService = mock(AccountService.class);
        when(accountService.findAccount(anyString())).thenReturn(Optional.empty());
        PaymentAccountFixture.addAccounts(accountService, List.of(AccountChoice.values()));
        verify(accountService, times(AccountChoice.values().length)).addPaymentAccount(any());

        AccountService withTheAccounts = mock(AccountService.class);
        doReturn(Optional.of(mock(Account.class))).when(withTheAccounts).findAccount(anyString());
        PaymentAccountFixture.addAccounts(withTheAccounts, List.of(AccountChoice.values()));
        verify(withTheAccounts, never()).addPaymentAccount(any());
    }

    @Test
    void noAccountIsAddedOutsideDevMode() {
        AtomicInteger runs = new AtomicInteger();

        DesktopUiHarnessApp.addAccountsInDevModeOnly(() -> false, runs::incrementAndGet);
        assertThat(runs).hasValue(0);

        DesktopUiHarnessApp.addAccountsInDevModeOnly(() -> true, runs::incrementAndGet);
        assertThat(runs).hasValue(1);
    }
}

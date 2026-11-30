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

package bisq.desktop.main.content.wallet.dashboard;

import bisq.bonded_roles.market_price.MarketPriceService;
import bisq.common.observable.Observable;
import bisq.common.observable.collection.ObservableSet;
import bisq.common.observable.map.ObservableHashMap;
import bisq.desktop.ServiceProvider;
import bisq.desktop.common.view.View;
import bisq.desktop.testutil.JavaFxToolkitExtension;
import bisq.settings.SettingsService;
import bisq.wallet.WalletService;
import bisq.wallet.vo.BalanceBreakdown;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import java.lang.reflect.Field;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

// wallet-state.md, Receive address while the wallet recovers, rule 7
@ExtendWith(JavaFxToolkitExtension.class)
class WalletDashboardControllerTest {
    private final Observable<Boolean> walletSyncing = new Observable<>(false);
    private WalletDashboardController controller;
    private WalletDashboardModel model;

    @BeforeEach
    void setUp() {
        WalletService walletService = mock(WalletService.class);
        when(walletService.getBalanceBreakdown()).thenReturn(new Observable<BalanceBreakdown>());
        when(walletService.getTransactions()).thenReturn(new ObservableSet<>());
        when(walletService.getAddressBalances()).thenReturn(new ObservableSet<>());
        when(walletService.getSeedBackupVerified()).thenReturn(new Observable<>(true));
        when(walletService.getWalletDatabaseRemoved()).thenReturn(new Observable<>(false));
        when(walletService.getWalletSyncing()).thenReturn(walletSyncing);
        MarketPriceService marketPriceService = mock(MarketPriceService.class);
        when(marketPriceService.getMarketPriceByCurrencyMap()).thenReturn(new ObservableHashMap<>());
        SettingsService settingsService = mock(SettingsService.class);
        when(settingsService.getSelectedWalletMarket()).thenReturn(new Observable<>());
        when(settingsService.getShowLatestTxs()).thenReturn(new Observable<>(false));
        ServiceProvider serviceProvider = mock(ServiceProvider.class, RETURNS_DEEP_STUBS);
        when(serviceProvider.getWalletService()).thenReturn(Optional.of(walletService));
        when(serviceProvider.getBondedRolesService().getMarketPriceService()).thenReturn(marketPriceService);
        when(serviceProvider.getSettingsService()).thenReturn(settingsService);
        JavaFxToolkitExtension.runOnFxThread(() -> {
            controller = new WalletDashboardController(serviceProvider);
            model = modelOf(controller.getView());
        });
    }

    @Test
    void theSyncingHintFollowsGetWalletSyncing() {
        JavaFxToolkitExtension.runOnFxThread(controller::onActivate);
        assertThat(model.getWalletSyncing().get()).isFalse();

        walletSyncing.set(true);
        JavaFxToolkitExtension.runOnFxThread(() -> {
        });
        assertThat(model.getWalletSyncing().get()).isTrue();

        walletSyncing.set(false);
        JavaFxToolkitExtension.runOnFxThread(() -> {
        });
        assertThat(model.getWalletSyncing().get()).isFalse();

        JavaFxToolkitExtension.runOnFxThread(controller::onDeactivate);
        walletSyncing.set(true);
        JavaFxToolkitExtension.runOnFxThread(() -> {
        });
        assertThat(model.getWalletSyncing().get()).as("no longer followed after the deactivation").isFalse();
    }

    private static WalletDashboardModel modelOf(WalletDashboardView view) {
        try {
            Field field = View.class.getDeclaredField("model");
            field.setAccessible(true);
            return (WalletDashboardModel) field.get(view);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }
}

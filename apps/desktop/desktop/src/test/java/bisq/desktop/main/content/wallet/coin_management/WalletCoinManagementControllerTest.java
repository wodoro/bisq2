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

package bisq.desktop.main.content.wallet.coin_management;

import bisq.common.observable.Observable;
import bisq.common.observable.collection.ObservableSet;
import bisq.desktop.ServiceProvider;
import bisq.desktop.common.view.View;
import bisq.desktop.testutil.JavaFxToolkitExtension;
import bisq.wallet.WalletService;
import bisq.wallet.vo.Utxo;
import javafx.scene.input.Clipboard;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import java.lang.reflect.Field;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(JavaFxToolkitExtension.class)
class WalletCoinManagementControllerTest {
    private final Utxo first = new Utxo("t1", 0, 1000L, "bcrt1pa", 1, false);
    private final Utxo second = new Utxo("t2", 1, 750_000L, "bcrt1pb", 0, true);
    private final ObservableSet<Utxo> utxos = new ObservableSet<>();
    private final Observable<Boolean> walletSyncing = new Observable<>(false);
    private WalletService walletService;
    private WalletCoinManagementController controller;
    private WalletCoinManagementModel model;

    @BeforeEach
    void setUp() throws Exception {
        walletService = mock(WalletService.class);
        when(walletService.getUtxos()).thenReturn(utxos);
        when(walletService.getWalletSyncing()).thenReturn(walletSyncing);
        when(walletService.requestUtxos()).thenReturn(CompletableFuture.completedFuture(utxos));
        ServiceProvider serviceProvider = mock(ServiceProvider.class);
        when(serviceProvider.getWalletService()).thenReturn(Optional.of(walletService));
        JavaFxToolkitExtension.runOnFxThread(() -> {
            controller = new WalletCoinManagementController(serviceProvider);
            model = modelOf(controller.getView());
        });
    }

    @Test
    void theCopyActionsPutTheFullAddressAndOutputOnTheClipboard() {
        WalletUtxoListItem coin = new WalletUtxoListItem(first);
        WalletUtxoListItem nonStandard = new WalletUtxoListItem(new Utxo("t3", 2, 10_000L, "", 12, false));
        String[] copied = new String[3];

        JavaFxToolkitExtension.runOnFxThread(() -> {
            controller.onCopyAddress(coin);
            copied[0] = Clipboard.getSystemClipboard().getString();
            controller.onCopyOutput(coin);
            copied[1] = Clipboard.getSystemClipboard().getString();
            controller.onCopyAddress(nonStandard);
            copied[2] = Clipboard.getSystemClipboard().getString();
        });

        assertThat(copied[0]).isEqualTo("bcrt1pa");
        assertThat(copied[1]).isEqualTo("t1:0");
        assertThat(copied[2]).as("no description is copied as an address").isEqualTo("t1:0");
    }

    @Test
    void theListShowsTheCoinsOfTheServiceAndFollowsThem() throws InterruptedException {
        utxos.add(first);

        JavaFxToolkitExtension.runOnFxThread(controller::onActivate);
        assertThat(model.getListItems()).extracting(WalletUtxoListItem::getUtxo).containsExactly(first);

        // From a thread of the service, as the poll of the wallet
        Thread.ofPlatform().start(() -> utxos.add(second)).join();
        JavaFxToolkitExtension.runOnFxThread(() -> {
        });
        assertThat(model.getListItems()).extracting(WalletUtxoListItem::getUtxo).containsExactlyInAnyOrder(first, second);

        Thread.ofPlatform().start(() -> utxos.remove(first)).join();
        JavaFxToolkitExtension.runOnFxThread(() -> {
        });
        assertThat(model.getListItems()).extracting(WalletUtxoListItem::getUtxo).containsExactly(second);
    }

    @Test
    void activatingAsksTheDaemonForTheCoins() {
        verify(walletService, never()).requestUtxos();

        JavaFxToolkitExtension.runOnFxThread(controller::onActivate);

        verify(walletService, times(1)).requestUtxos();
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
    }

    @Test
    void afterDeactivateTheModelNoLongerFollowsTheService() {
        JavaFxToolkitExtension.runOnFxThread(controller::onActivate);
        JavaFxToolkitExtension.runOnFxThread(controller::onDeactivate);

        utxos.add(first);
        walletSyncing.set(true);
        JavaFxToolkitExtension.runOnFxThread(() -> {
        });

        assertThat(model.getListItems()).isEmpty();
        assertThat(model.getWalletSyncing().get()).isFalse();
    }

    @Test
    void withoutASortedColumnTheTableShowsAddressThenTxIdThenOutputIndex() {
        Utxo b = new Utxo("t1", 0, 1000L, "bcrt1pb", 1, false);
        Utxo a2 = new Utxo("t2", 0, 1000L, "bcrt1pa", 1, false);
        Utxo a1Second = new Utxo("t1", 3, 1000L, "bcrt1pa", 1, false);
        Utxo a1First = new Utxo("t1", 1, 1000L, "bcrt1pa", 1, false);
        utxos.addAll(List.of(b, a2, a1Second, a1First));

        JavaFxToolkitExtension.runOnFxThread(controller::onActivate);

        assertThat(model.getSortedList()).extracting(WalletUtxoListItem::getUtxo)
                .containsExactly(a1First, a1Second, a2, b);
    }

    private static WalletCoinManagementModel modelOf(WalletCoinManagementView view) {
        try {
            Field field = View.class.getDeclaredField("model");
            field.setAccessible(true);
            return (WalletCoinManagementModel) field.get(view);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }
}

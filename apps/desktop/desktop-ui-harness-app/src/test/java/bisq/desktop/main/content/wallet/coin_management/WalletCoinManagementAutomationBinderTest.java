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

import bisq.desktop_ui_harness_app.DesktopAutomationBinderTestSupport;
import javafx.application.Platform;
import javafx.scene.Scene;
import javafx.scene.control.TableView;
import javafx.scene.input.ContextMenuEvent;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import javafx.stage.Stage;
import org.junit.jupiter.api.Test;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

import static org.mockito.Mockito.mock;

class WalletCoinManagementAutomationBinderTest extends DesktopAutomationBinderTestSupport {
    @Test
    void bindsTheCoinTableAndTheSyncingHint() {
        WalletCoinManagementView view = new WalletCoinManagementView(new WalletCoinManagementModel(),
                mock(WalletCoinManagementController.class));

        assertNoScope(view.getRoot());

        new WalletCoinManagementAutomationBinder().bind(view);

        assertScope(view.getRoot(), "wallet-coins");
        assertId(view.coinTable(), "table");
        assertId(view.syncingInfo(), "syncing");
    }

    // A scenario opens the copy menu of the selected row with press-key CONTEXT_MENU: the key event of the harness
    // reaches the view's own handler (WalletCoinManagementViewTest), so the binder sends no context menu request of
    // its own, which would open the menu a second time
    @Test
    void theBinderSendsNoContextMenuRequestForTheContextMenuKey() throws Exception {
        WalletCoinManagementModel model = new WalletCoinManagementModel();
        AtomicReference<WalletCoinManagementView> view = new AtomicReference<>();
        AtomicReference<Stage> stage = new AtomicReference<>();
        AtomicInteger requests = new AtomicInteger();
        onFxThread(() -> {
            view.set(new WalletCoinManagementView(model, mock(WalletCoinManagementController.class)));
            stage.set(new Stage());
            stage.get().setScene(new Scene(view.get().getRoot(), 900, 600));
            stage.get().show();
            new WalletCoinManagementAutomationBinder().bind(view.get());
            view.get().coinTable().addEventFilter(ContextMenuEvent.CONTEXT_MENU_REQUESTED, e -> requests.incrementAndGet());
        });
        try {
            onFxThread(() -> {
                TableView<WalletUtxoListItem> table = view.get().coinTable();
                table.fireEvent(new KeyEvent(KeyEvent.KEY_PRESSED, "", "", KeyCode.CONTEXT_MENU,
                        false, false, false, false));
            });
            onFxThread(() -> assertThat(requests.get()).as("no synthetic request").isZero());
        } finally {
            onFxThread(() -> {
                view.get().copyMenu().hide();
                stage.get().hide();
            });
        }
    }

    private static void onFxThread(Runnable runnable) throws Exception {
        CompletableFuture<Void> done = new CompletableFuture<>();
        Platform.runLater(() -> {
            try {
                runnable.run();
                done.complete(null);
            } catch (Throwable e) {
                done.completeExceptionally(e);
            }
        });
        done.get(10, TimeUnit.SECONDS);
    }
}

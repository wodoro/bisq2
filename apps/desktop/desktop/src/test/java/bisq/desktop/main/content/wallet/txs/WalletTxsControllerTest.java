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

package bisq.desktop.main.content.wallet.txs;

import bisq.common.mu_sig.MusigdOutcome;
import bisq.common.mu_sig.MusigdReason;
import bisq.common.observable.Observable;
import bisq.common.observable.collection.ObservableSet;
import bisq.desktop.ServiceProvider;
import bisq.desktop.common.Transitions;
import bisq.desktop.components.overlay.Overlay;
import bisq.desktop.main.content.wallet.WalletTxListItem;
import bisq.desktop.testutil.JavaFxToolkitExtension;
import bisq.i18n.Res;
import bisq.settings.Cookie;
import bisq.settings.SettingsService;
import bisq.wallet.WalletException;
import bisq.wallet.WalletService;
import bisq.wallet.vo.Transaction;
import bisq.wallet.vo.TransactionOutput;
import bisq.wallet.vo.Utxo;
import javafx.scene.Scene;
import javafx.scene.control.Label;
import javafx.scene.layout.StackPane;
import javafx.stage.Stage;
import javafx.stage.Window;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.parallel.ResourceAccessMode;
import org.junit.jupiter.api.parallel.ResourceLock;
import org.testfx.util.WaitForAsyncUtils;

import java.util.Date;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(JavaFxToolkitExtension.class)
@ResourceLock(value = "Transitions.settingsService", mode = ResourceAccessMode.READ_WRITE)
class WalletTxsControllerTest {
    private static final String TX_ID = "69111c8de670d7a12b8c4db85c67485889b30335cdd3fd7f18924104e88e9fc3";
    private static final String OTHER_TX_ID = "ab".repeat(32);

    private WalletService walletService;
    private CompletableFuture<List<String>> rebroadcastResult;
    private WalletTxsController controller;
    private Stage stage;
    private StackPane container;

    @BeforeEach
    void setUp() throws Exception {
        Res.setAndApplyLanguageTag("en");
        SettingsService settingsService = mock(SettingsService.class);
        when(settingsService.getUseAnimations()).thenReturn(new Observable<>(false));
        when(settingsService.getCookie()).thenReturn(new Cookie());
        Transitions.setSettingsService(settingsService);
        Overlay.settingsService = settingsService;
        walletService = mock(WalletService.class);
        when(walletService.getTransactions()).thenReturn(new ObservableSet<>());
        when(walletService.getUtxos()).thenReturn(new ObservableSet<>());
        rebroadcastResult = new CompletableFuture<>();
        when(walletService.rebroadcastTransaction(any())).thenReturn(rebroadcastResult);
        ServiceProvider serviceProvider = mock(ServiceProvider.class);
        when(serviceProvider.getWalletService()).thenReturn(Optional.of(walletService));
        when(serviceProvider.getSettingsService()).thenReturn(settingsService);

        WaitForAsyncUtils.asyncFx(() -> {
            controller = new WalletTxsController(serviceProvider);
            // The container stands in for the app's root: it stays in the scene while the screen comes and goes
            container = new StackPane(controller.getView().getRoot());
            stage = new Stage();
            stage.setScene(new Scene(container));
            stage.show();
            Overlay.primaryStageOwner = container;
        }).get(10, TimeUnit.SECONDS);
        WaitForAsyncUtils.waitForFxEvents();
    }

    @AfterEach
    void tearDown() throws Exception {
        if (stage != null) {
            WaitForAsyncUtils.asyncFx(() -> {
                List.copyOf(Window.getWindows()).forEach(Window::hide);
                stage.close();
            }).get(10, TimeUnit.SECONDS);
            WaitForAsyncUtils.waitForFxEvents();
        }
        Overlay.primaryStageOwner = null;
        Overlay.settingsService = null;
        Transitions.setSettingsService(null);
    }

    @Test
    void aRebroadcastAsksTheDaemonForTheTxIdOfTheRow() {
        onFx(() -> controller.onRebroadcast(unconfirmedSend(OTHER_TX_ID)));

        verify(walletService).rebroadcastTransaction(OTHER_TX_ID);
    }

    @Test
    void aSuccessfulRebroadcastShowsTheTxId() throws Exception {
        onFx(() -> controller.onRebroadcast(unconfirmedSend(TX_ID)));
        int windowsBefore = Window.getWindows().size();

        onFx(() -> rebroadcastResult.complete(List.of(TX_ID)));

        assertThat(Window.getWindows()).hasSize(windowsBefore + 1);
        assertThat(popupMessages()).contains(Res.get("wallet.send.rebroadcast.success", TX_ID));
    }

    @Test
    void aFailedRebroadcastShowsTheError() throws Exception {
        onFx(() -> controller.onRebroadcast(unconfirmedSend(TX_ID)));
        int windowsBefore = Window.getWindows().size();

        onFx(() -> rebroadcastResult.completeExceptionally(new WalletException(WalletException.Reason.DAEMON_ERROR,
                "failed", Optional.of("node not reachable"), null)));

        assertThat(Window.getWindows()).hasSize(windowsBefore + 1);
        assertThat(popupMessages()).hasSize(1);
        assertThat(popupMessages().get(0)).startsWith("Bisq does not know whether the transaction reached the Bitcoin network")
                .contains(TX_ID).endsWith("Details from the wallet daemon: node not reachable");
    }

    @Test
    void aRebroadcastOfAConfirmedTransactionSaysSo() throws Exception {
        onFx(() -> controller.onRebroadcast(unconfirmedSend(TX_ID)));

        onFx(() -> rebroadcastResult.completeExceptionally(new WalletException(WalletException.Reason.DAEMON_ERROR,
                "confirmed", Optional.of("the transaction is already confirmed"), null, Optional.empty(),
                Optional.of(MusigdOutcome.NOT_APPLIED_PERMANENT), Optional.of(MusigdReason.TX_ALREADY_CONFIRMED))));

        assertThat(popupMessages()).containsExactly("The transaction is already confirmed, so there is nothing to "
                + "broadcast again.\n\nTransaction ID:\n" + TX_ID);
    }

    // The user left the transaction list while the daemon worked; the result still has to reach them
    @Test
    void aResultArrivingAfterTheScreenWasLeftIsStillShown() throws Exception {
        onFx(() -> controller.onRebroadcast(unconfirmedSend(TX_ID)));
        onFx(() -> container.getChildren().clear());
        int windowsBefore = Window.getWindows().size();

        onFx(() -> rebroadcastResult.complete(List.of(TX_ID)));

        assertThat(Window.getWindows()).hasSize(windowsBefore + 1);
        assertThat(popupMessages()).contains(Res.get("wallet.send.rebroadcast.success", TX_ID));
    }

    @Test
    void aSecondClickWhileTheRebroadcastIsInFlightSendsNothing() {
        WalletTxListItem item = unconfirmedSend(TX_ID);
        onFx(() -> controller.onRebroadcast(item));
        onFx(() -> controller.onRebroadcast(item));
        verify(walletService, times(1)).rebroadcastTransaction(TX_ID);

        onFx(() -> rebroadcastResult.complete(List.of(TX_ID)));
        onFx(() -> controller.onRebroadcast(item));
        verify(walletService, times(2)).rebroadcastTransaction(TX_ID);
    }

    @Test
    void theReservedFilterSelectsTheTransactionsWhoseOutputsTheDaemonLocked() {
        List<Utxo> utxos = List.of(
                new Utxo("reservedTx", 0, 1000, "bcrt1qa", 1, true),
                new Utxo("reservedTx", 1, 2000, "bcrt1qb", 1, true),
                new Utxo("freeTx", 0, 3000, "bcrt1qc", 1, false));

        assertEquals(Set.of("reservedTx"), WalletTxsController.reservedTxIds(utxos));
    }

    @Test
    void aPersistedLockedFundsFilterFallsBackToAllWhileItIsHidden() {
        assertEquals(TxsFilter.ALL, WalletTxsController.toAvailableFilter(TxsFilter.LOCKED_FUNDS));
        assertEquals(TxsFilter.RESERVED_FUNDS, WalletTxsController.toAvailableFilter(TxsFilter.RESERVED_FUNDS));
    }

    private static WalletTxListItem unconfirmedSend(String txId) {
        return new WalletTxListItem(new Transaction(txId, List.of(),
                List.of(new TransactionOutput(1000, "bcrt1qrecipient", new byte[0], false)),
                0, 0, new Date(0), 0, 1000, false));
    }

    // The popups are windows of their own; their message is a label with the overlay message style
    private static List<String> popupMessages() throws Exception {
        return WaitForAsyncUtils.asyncFx(() -> Window.getWindows().stream()
                .map(Window::getScene)
                .filter(Objects::nonNull)
                .flatMap(scene -> scene.getRoot().lookupAll(".overlay-message").stream())
                .filter(Label.class::isInstance)
                .map(node -> ((Label) node).getText())
                .toList()).get(10, TimeUnit.SECONDS);
    }

    private static void onFx(Runnable task) {
        JavaFxToolkitExtension.runOnFxThread(task);
    }
}

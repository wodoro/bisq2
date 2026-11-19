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

package bisq.desktop.main.content.mu_sig.trade.pending.trade_state.states;

import bisq.bonded_roles.explorer.ExplorerService;
import bisq.bonded_roles.explorer.dto.Tx;
import bisq.chat.mu_sig.open_trades.MuSigOpenTradeChannel;
import bisq.common.observable.Observable;
import bisq.desktop.ServiceProvider;
import bisq.desktop.common.Transitions;
import bisq.desktop.main.content.mu_sig.MuSigDesktopTestTrades;
import bisq.desktop.testutil.JavaFxToolkitExtension;
import bisq.desktop.testutil.ViewSnapshots;
import bisq.i18n.Res;
import bisq.settings.SettingsService;
import bisq.trade.mu_sig.MuSigTrade;
import javafx.scene.control.Button;
import javafx.scene.layout.StackPane;
import javafx.stage.Stage;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.parallel.ResourceAccessMode;
import org.junit.jupiter.api.parallel.ResourceLock;

import java.util.concurrent.CompletableFuture;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

// The deposit screen asks the block explorer only after the user asked for it: the lookup tells the explorer which
// transaction the user is interested in, and the own wallet decides the confirmation anyway
@ExtendWith(JavaFxToolkitExtension.class)
@ResourceLock(value = "Transitions.settingsService", mode = ResourceAccessMode.READ_WRITE)
class MuSigState1bWaitForDepositTxConfirmationTest {
    private static final String TX_ID = "1a".repeat(32);
    // The waiting animation of the screen reads the animation setting
    @BeforeEach
    void setUp() {
        SettingsService settingsService = mock(SettingsService.class);
        when(settingsService.getUseAnimations()).thenReturn(new Observable<>(false));
        Transitions.setSettingsService(settingsService);
    }

    // The lookup choice and the confirmed transactions are kept for the session in static sets
    @AfterEach
    void tearDown() {
        Transitions.setSettingsService(null);
        MuSigState1bWaitForDepositTxConfirmation.Controller.clearSessionState();
    }

    @Test
    void theExplorerIsAskedOnlyAfterTheUserStartedTheLookup() {
        ExplorerService explorerService = mock(ExplorerService.class);
        when(explorerService.requestTx(anyString())).thenReturn(new CompletableFuture<>());
        when(explorerService.getSelectedProviderBaseUrl()).thenReturn("https://explorer.example");
        String txId = TX_ID;

        JavaFxToolkitExtension.runOnFxThread(() -> {
            MuSigState1bWaitForDepositTxConfirmation.Controller controller = controller(explorerService, txId);
            controller.onActivate();

            verify(explorerService, never()).requestTx(anyString());
            assertThat(controller.model.getExplorerLookupStarted().get()).isFalse();
            assertThat(controller.model.getConfirmationInfo().get()).isEqualTo(
                    Res.get("muSig.trade.state.phase1b.explorer.optIn", "https://explorer.example"));

            controller.onStartExplorerLookup();
            controller.onStartExplorerLookup();

            verify(explorerService, times(1)).requestTx(txId);
            assertThat(controller.model.getExplorerLookupStarted().get()).isTrue();
            controller.onDeactivate();
        });
    }

    @Test
    void theScreenOffersTheLookupWithoutStartingIt() {
        ExplorerService explorerService = mock(ExplorerService.class);
        when(explorerService.getSelectedProviderBaseUrl()).thenReturn("https://mempool.space");
        when(explorerService.requestTx(anyString())).thenReturn(new CompletableFuture<>());
        String txId = TX_ID;

        JavaFxToolkitExtension.runOnFxThread(() -> {
            MuSigState1bWaitForDepositTxConfirmation.Controller controller = controller(explorerService, txId);
            // The waiting animation needs the window of its scene, so the view is added to a shown window
            Stage stage = ViewSnapshots.show(new StackPane(), "bisq-content-bg", 900, 420);
            ((StackPane) stage.getScene().getRoot()).getChildren().add(controller.getView().getRoot());
            ViewSnapshots.layout(stage.getScene());
            ViewSnapshots.writeIfRequested(stage.getScene(), "mu-sig-deposit-explorer-opt-in");

            Button button = (Button) controller.getView().getRoot().getChildren().stream()
                    .filter(Button.class::isInstance)
                    .findFirst()
                    .orElseThrow();
            assertThat(button.getText()).isEqualTo(Res.get("muSig.trade.state.phase1b.explorer.optIn.button"));
            assertThat(button.isVisible()).isTrue();
            verify(explorerService, never()).requestTx(anyString());

            button.fire();

            verify(explorerService, times(1)).requestTx(txId);
            assertThat(button.isVisible()).isFalse();
            stage.hide();
        });
    }

    // The choice holds for the trade while the app runs, also when the user comes back to the screen
    @Test
    void aStartedLookupContinuesWhenTheScreenIsShownAgain() {
        ExplorerService explorerService = mock(ExplorerService.class);
        when(explorerService.requestTx(anyString())).thenReturn(new CompletableFuture<>());
        String txId = TX_ID;

        JavaFxToolkitExtension.runOnFxThread(() -> {
            MuSigState1bWaitForDepositTxConfirmation.Controller first = controller(explorerService, txId);
            first.onActivate();
            first.onStartExplorerLookup();
            first.onDeactivate();

            MuSigState1bWaitForDepositTxConfirmation.Controller second = controller(explorerService, txId);
            second.onActivate();

            verify(explorerService, times(2)).requestTx(txId);
            assertThat(second.model.getExplorerLookupStarted().get()).isTrue();
            second.onDeactivate();
        });
    }

    // A transaction which an earlier lookup of this session saw confirmed is shown as confirmed without a new request
    @Test
    void aTxConfirmedByAnEarlierLookupNeedsNoNewRequest() {
        ExplorerService explorerService = mock(ExplorerService.class);
        CompletableFuture<Tx> lookup = new CompletableFuture<>();
        when(explorerService.requestTx(anyString())).thenReturn(lookup);
        Tx confirmedTx = mock(Tx.class, RETURNS_DEEP_STUBS);
        when(confirmedTx.getStatus().isConfirmed()).thenReturn(true);

        JavaFxToolkitExtension.runOnFxThread(() -> {
            MuSigState1bWaitForDepositTxConfirmation.Controller first = controller(explorerService, TX_ID);
            first.onActivate();
            first.onStartExplorerLookup();
            lookup.complete(confirmedTx);
            assertThat(first.model.getConfirmationState().get())
                    .isEqualTo(MuSigState1bWaitForDepositTxConfirmation.Model.ConfirmationState.CONFIRMED);
            first.onDeactivate();

            MuSigState1bWaitForDepositTxConfirmation.Controller second = controller(explorerService, TX_ID);
            second.onActivate();

            verify(explorerService, times(1)).requestTx(TX_ID);
            assertThat(second.model.getConfirmationState().get())
                    .isEqualTo(MuSigState1bWaitForDepositTxConfirmation.Model.ConfirmationState.CONFIRMED);
            second.onDeactivate();
        });
    }

    private static MuSigState1bWaitForDepositTxConfirmation.Controller controller(ExplorerService explorerService,
                                                                                    String txId) {
        ServiceProvider serviceProvider = mock(ServiceProvider.class, RETURNS_DEEP_STUBS);
        when(serviceProvider.getBondedRolesService().getExplorerService()).thenReturn(explorerService);
        MuSigTrade trade = MuSigDesktopTestTrades.takersTrade("offer-" + txId.substring(0, 8));
        trade.setDepositTxId(txId);
        return new MuSigState1bWaitForDepositTxConfirmation(serviceProvider, trade, mock(MuSigOpenTradeChannel.class))
                .getController();
    }

}

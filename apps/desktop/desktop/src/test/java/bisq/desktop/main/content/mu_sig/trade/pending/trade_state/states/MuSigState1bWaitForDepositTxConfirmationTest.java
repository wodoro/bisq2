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
import bisq.trade.mu_sig.MuSigDaemonTradeStatus;
import bisq.trade.mu_sig.MuSigDepositTxStatus;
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

import java.util.List;
import java.util.Optional;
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

    // deposit-confirmation.md rule 13: the daemon's deposit deadline is shown while the DepositTx waits for its block
    @Test
    void theDepositDeadlineIsShownWhileTheDepositWaitsForItsBlock() {
        Res.setAndApplyLanguageTag("en");
        MuSigDepositTxStatus unconfirmed = new MuSigDepositTxStatus(TX_ID, 0, 800_100);

        assertThat(MuSigState1bWaitForDepositTxConfirmation.depositDeadlineText(waiting(800_244), unconfirmed))
                .hasValueSatisfying(text -> assertThat(text)
                        .contains("in block 800244 at the latest", "blocks left: 144", "about 1d 0h")
                        .doesNotContain("block(s)"));
        assertThat(MuSigState1bWaitForDepositTxConfirmation.depositDeadlineText(waiting(800_244), null))
                .hasValueSatisfying(text -> assertThat(text).contains("block 800244").doesNotContain("from now"));
        assertThat(MuSigState1bWaitForDepositTxConfirmation.depositDeadlineText(waiting(800_100), unconfirmed))
                .hasValueSatisfying(text -> assertThat(text).doesNotContain("from now"));
        // No deadline: no chain engine, not signed yet, an older daemon; a block ends it
        assertThat(MuSigState1bWaitForDepositTxConfirmation.depositDeadlineText(null, unconfirmed)).isEmpty();
        assertThat(MuSigState1bWaitForDepositTxConfirmation.depositDeadlineText(waiting(0), unconfirmed)).isEmpty();
        assertThat(MuSigState1bWaitForDepositTxConfirmation.depositDeadlineText(waiting(800_244),
                new MuSigDepositTxStatus(TX_ID, 1, 800_101))).isEmpty();
        // A reported reclaim: the line only names the deadline block, without the threat of a reclaim ahead. The
        // headline and the info say what the reclaim means (theScreenSaysThatTheDepositMayNeverConfirmDuringAReclaim)
        assertThat(MuSigState1bWaitForDepositTxConfirmation.depositDeadlineText(reclaiming(800_244), unconfirmed))
                .hasValueSatisfying(text -> assertThat(text).contains("block 800244")
                        .doesNotContain("at the latest", "Otherwise"));
        // A value of a newer daemon is pending and not known to be a reclaim, so the deadline stays
        assertThat(MuSigState1bWaitForDepositTxConfirmation.depositDeadlineText(
                status(800_244, MuSigDaemonTradeStatus.DepositTimeout.UNKNOWN), unconfirmed))
                .hasValueSatisfying(text -> assertThat(text).contains("block 800244"));

        ExplorerService explorerService = mock(ExplorerService.class);
        when(explorerService.getSelectedProviderBaseUrl()).thenReturn("https://explorer.example");
        JavaFxToolkitExtension.runOnFxThread(() -> {
            MuSigState1bWaitForDepositTxConfirmation.Controller controller = controller(explorerService, TX_ID);
            controller.onActivate();
            assertThat(controller.model.getDepositDeadlineInfo().get()).isNull();

            controller.model.getTrade().setDaemonTradeStatus(waiting(800_244));
            controller.model.getTrade().setDepositTxStatus(unconfirmed);

            assertThat(controller.model.getDepositDeadlineInfo().get()).contains("blocks left: 144");
            controller.onDeactivate();
        });
    }

    // deposit-confirmation.md rule 13: the shown screen has the deadline line only while the daemon reports a deadline
    @Test
    void theDepositDeadlineLineIsVisibleOnlyWithADeadline() {
        Res.setAndApplyLanguageTag("en");
        ExplorerService explorerService = mock(ExplorerService.class);
        when(explorerService.getSelectedProviderBaseUrl()).thenReturn("https://explorer.example");
        JavaFxToolkitExtension.runOnFxThread(() -> {
            MuSigState1bWaitForDepositTxConfirmation.Controller controller = controller(explorerService, TX_ID);
            Stage stage = ViewSnapshots.show(new StackPane(), "bisq-content-bg", 900, 420);
            ((StackPane) stage.getScene().getRoot()).getChildren().add(controller.getView().getRoot());
            ViewSnapshots.layout(stage.getScene());
            assertThat(controller.getView().depositDeadline().isVisible()).isFalse();
            assertThat(controller.getView().depositDeadline().isManaged()).isFalse();

            controller.model.getTrade().setDaemonTradeStatus(waiting(800_244));
            controller.model.getTrade().setDepositTxStatus(new MuSigDepositTxStatus(TX_ID, 0, 800_100));

            assertThat(controller.getView().depositDeadline().isVisible()).isTrue();
            assertThat(controller.getView().depositDeadline().isManaged()).isTrue();
            assertThat(controller.getView().depositDeadline().textProperty().get()).contains("block 800244");
            stage.hide();
        });
    }

    // deposit-confirmation.md rule 13: while musigd reports a spend of the deposit funds (RECLAIMING or RECLAIMED) and
    // the DepositTx is in no block, the headline and the info stop inviting the payment after the first confirmation,
    // so that the screen does not contradict the DEPOSIT_TIMED_OUT alert. The texts name the spend without claiming
    // that the own wallet made it. A reclaim which is not reported gives the waiting texts back, and a block the
    // texts of the confirmed DepositTx
    @Test
    void theScreenSaysThatTheDepositMayNeverConfirmDuringAReclaim() {
        Res.setAndApplyLanguageTag("en");
        MuSigDepositTxStatus unconfirmed = new MuSigDepositTxStatus(TX_ID, 0, 800_250);
        assertThat(MuSigState1bWaitForDepositTxConfirmation.isReclaimReported(reclaiming(800_244), unconfirmed)).isTrue();
        assertThat(MuSigState1bWaitForDepositTxConfirmation.isReclaimReported(reclaiming(800_244), null)).isTrue();
        assertThat(MuSigState1bWaitForDepositTxConfirmation.isReclaimReported(
                status(800_244, MuSigDaemonTradeStatus.DepositTimeout.RECLAIMED), unconfirmed)).isTrue();
        assertThat(MuSigState1bWaitForDepositTxConfirmation.isReclaimReported(waiting(800_244), unconfirmed)).isFalse();
        assertThat(MuSigState1bWaitForDepositTxConfirmation.isReclaimReported(
                status(800_244, MuSigDaemonTradeStatus.DepositTimeout.UNKNOWN), unconfirmed)).isFalse();
        assertThat(MuSigState1bWaitForDepositTxConfirmation.isReclaimReported(null, unconfirmed)).isFalse();
        assertThat(MuSigState1bWaitForDepositTxConfirmation.isReclaimReported(reclaiming(800_244),
                new MuSigDepositTxStatus(TX_ID, 1, 800_250))).isFalse();

        ExplorerService explorerService = mock(ExplorerService.class);
        when(explorerService.getSelectedProviderBaseUrl()).thenReturn("https://explorer.example");
        JavaFxToolkitExtension.runOnFxThread(() -> {
            MuSigState1bWaitForDepositTxConfirmation.Controller controller = controller(explorerService, TX_ID);
            controller.onActivate();
            String waitingHeadline = controller.model.getHeadline().get();
            String waitingInfo = controller.model.getInfo().get();
            assertThat(waitingInfo).contains("at least 1");

            controller.model.getTrade().setDaemonTradeStatus(reclaiming(800_244));
            controller.model.getTrade().setDepositTxStatus(unconfirmed);

            assertThat(controller.model.getHeadline().get()).contains("may never be confirmed")
                    .isNotEqualTo(waitingHeadline);
            assertThat(controller.model.getInfo().get()).contains("No payment should be sent")
                    .doesNotContain("at least 1", "took");
            assertThat(controller.model.getDepositDeadlineInfo().get()).contains("block 800244");

            // A reclaim which is no longer reported gives the waiting texts back
            controller.model.getTrade().setDaemonTradeStatus(waiting(800_244));
            assertThat(controller.model.getHeadline().get()).isEqualTo(waitingHeadline);
            assertThat(controller.model.getInfo().get()).isEqualTo(waitingInfo);

            // A block tells that the DepositTx is confirmed, not that the screen still waits for it
            controller.model.getTrade().setDaemonTradeStatus(reclaiming(800_244));
            controller.model.getTrade().setDepositTxStatus(new MuSigDepositTxStatus(TX_ID, 1, 800_251));

            assertThat(controller.model.getHeadline().get())
                    .isEqualTo(Res.get("muSig.trade.state.phase1b.headline.confirmed"));
            assertThat(controller.model.getInfo().get()).isEqualTo(Res.get("muSig.trade.state.phase1b.info.confirmed"));
            controller.onDeactivate();
        });
    }

    // deposit-confirmation.md rule 8: a confirmed snapshot with a conflicted deposit input contradicts itself and the
    // trade waits for a clean one, so the screen keeps the waiting texts beside the chain alert
    @Test
    void aConfirmedSnapshotWithAConflictedDepositKeepsTheWaitingTexts() {
        Res.setAndApplyLanguageTag("en");
        ExplorerService explorerService = mock(ExplorerService.class);
        when(explorerService.getSelectedProviderBaseUrl()).thenReturn("https://explorer.example");
        JavaFxToolkitExtension.runOnFxThread(() -> {
            MuSigState1bWaitForDepositTxConfirmation.Controller controller = controller(explorerService, TX_ID);
            controller.onActivate();
            String waitingHeadline = controller.model.getHeadline().get();
            String waitingInfo = controller.model.getInfo().get();

            controller.model.getTrade().setDepositTxStatus(new MuSigDepositTxStatus(TX_ID, 1, 800_251, List.of(),
                    true));
            assertThat(controller.model.getHeadline().get()).isEqualTo(waitingHeadline);
            assertThat(controller.model.getInfo().get()).isEqualTo(waitingInfo);

            controller.model.getTrade().setDepositTxStatus(new MuSigDepositTxStatus(TX_ID, 1, 800_252));
            assertThat(controller.model.getHeadline().get())
                    .isEqualTo(Res.get("muSig.trade.state.phase1b.headline.confirmed"));
            controller.onDeactivate();
        });
    }

    private static MuSigDaemonTradeStatus waiting(long depositDeadline) {
        return status(depositDeadline, MuSigDaemonTradeStatus.DepositTimeout.NONE);
    }

    private static MuSigDaemonTradeStatus reclaiming(long depositDeadline) {
        return status(depositDeadline, MuSigDaemonTradeStatus.DepositTimeout.RECLAIMING);
    }

    private static MuSigDaemonTradeStatus status(long depositDeadline,
                                                 MuSigDaemonTradeStatus.DepositTimeout depositTimeout) {
        return new MuSigDaemonTradeStatus(MuSigDaemonTradeStatus.Status.LIVE, "Deposit", Optional.empty(), 3,
                depositDeadline, depositTimeout, 0);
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

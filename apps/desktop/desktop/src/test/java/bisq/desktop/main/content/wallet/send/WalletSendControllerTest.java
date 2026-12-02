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

package bisq.desktop.main.content.wallet.send;

import bisq.common.application.DevMode;
import bisq.common.monetary.Coin;
import bisq.common.mu_sig.MusigdOutcome;
import bisq.common.mu_sig.MusigdReason;
import bisq.common.observable.Observable;
import bisq.common.platform.OS;
import bisq.desktop.CssConfig;
import bisq.desktop.ServiceProvider;
import bisq.desktop.common.utils.ClipboardUtil;
import bisq.desktop.common.Transitions;
import bisq.desktop.components.overlay.Overlay;
import bisq.desktop.main.content.wallet.WalletSendErrors;
import bisq.desktop.overlay.OverlayModel;
import bisq.desktop.testutil.JavaFxToolkitExtension;
import bisq.i18n.Res;
import bisq.mu_sig.MuSigService;
import bisq.settings.SettingsService;
import bisq.wallet.SendQuestion;
import bisq.wallet.UnknownOutcomeSend;
import bisq.wallet.WalletException;
import bisq.wallet.WalletService;
import javafx.event.EventType;
import javafx.scene.Node;
import javafx.scene.Scene;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.ScrollPane;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import javafx.scene.layout.StackPane;
import javafx.stage.Stage;
import javafx.stage.Window;
import javafx.stage.WindowEvent;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.parallel.ResourceAccessMode;
import org.junit.jupiter.api.parallel.ResourceLock;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.testfx.util.WaitForAsyncUtils;

import java.time.Duration;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(JavaFxToolkitExtension.class)
@ResourceLock(value = "Transitions.settingsService", mode = ResourceAccessMode.READ_WRITE)
class WalletSendControllerTest {
    private static final String ADDRESS = "bc1qar0srrr7xfkvy5l643lydnw9re59gtzzwf5mdq";
    private static final String TX_ID = "69111c8de670d7a12b8c4db85c67485889b30335cdd3fd7f18924104e88e9fc3";
    private static final String TEST_NETWORK_ADDRESS = "tb1qw508d6qejxtdg4y5r3zarvary0c5xw7kxpjzsx";
    private static final long LAST_SEND_ID_OF_QUESTION = 6;

    private boolean wasDevMode;
    private WalletService walletService;
    private MuSigService muSigService;
    private CompletableFuture<String> sendResult;
    private final Observable<UnknownOutcomeSend> unknownOutcomeSend = new Observable<>();
    private final Observable<Boolean> walletSyncing = new Observable<>(false);
    private WalletSendController controller;
    private Stage stage;
    private StackPane container;

    @BeforeEach
    void setUp() throws Exception {
        wasDevMode = DevMode.isDevMode();
        DevMode.setDevMode(false);
        SettingsService settingsService = mock(SettingsService.class);
        when(settingsService.getUseAnimations()).thenReturn(new Observable<>(false));
        Transitions.setSettingsService(settingsService);
        Overlay.settingsService = settingsService;
        walletService = mock(WalletService.class);
        when(walletService.isWalletEncrypted()).thenReturn(CompletableFuture.completedFuture(true));
        sendResult = new CompletableFuture<>();
        when(walletService.sendToAddress(any(), any(), anyLong())).thenReturn(sendResult);
        when(walletService.sendToAddressAfterConfirmation(any(), any(), anyLong(), anyLong(), anyLong())).thenReturn(sendResult);
        when(walletService.getUnknownOutcomeSend()).thenReturn(unknownOutcomeSend);
        when(walletService.getWalletSyncing()).thenReturn(walletSyncing);
        when(walletService.findSendQuestion(any(), anyLong())).thenAnswer(invocation ->
                Optional.ofNullable(unknownOutcomeSend.get()).filter(UnknownOutcomeSend::needsConfirmation)
                        .map(WalletSendControllerTest::question));
        doAnswer(invocation -> {
            unknownOutcomeSend.set(null);
            return null;
        }).when(walletService).dismissUnknownOutcomeSend(anyLong());
        ServiceProvider serviceProvider = mock(ServiceProvider.class);
        when(serviceProvider.getWalletService()).thenReturn(Optional.of(walletService));
        // Without the dev shortcuts, as outside dev mode: test network addresses are refused.
        muSigService = mock(MuSigService.class);
        when(serviceProvider.getMuSigService()).thenReturn(muSigService);

        WaitForAsyncUtils.asyncFx(() -> {
            controller = new WalletSendController(serviceProvider);
            // The container stands in for the app's root: it stays in the scene while the overlay content comes and goes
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
            hidePopups();
            WaitForAsyncUtils.asyncFx(() -> {
                List.copyOf(Window.getWindows()).forEach(Window::hide);
                stage.close();
            }).get(10, TimeUnit.SECONDS);
            WaitForAsyncUtils.waitForFxEvents();
        }
        // Mockito keeps the stubbing of a mock until the end of the run, and with it the screen and its images
        reset(walletService);
        Overlay.primaryStageOwner = null;
        Overlay.settingsService = null;
        Transitions.setSettingsService(null);
        DevMode.setDevMode(wasDevMode);
    }

    // INV-0008-11: test network addresses follow the MuSig dev shortcuts, not dev mode. Dev mode with a daemon that is
    // not known to run on a test network refuses them.
    @Test
    void aTestNetworkAddressIsRefusedInDevModeWithoutTheDevShortcuts() {
        DevMode.setDevMode(true);
        when(muSigService.devShortcutsAllowed()).thenReturn(false);
        fillForm(TEST_NETWORK_ADDRESS, "0.5", "Wallet-Pa55!");

        onFx(() -> controller.onSend());

        verify(walletService, never()).sendToAddress(any(), any(), anyLong());
    }

    @Test
    void aTestNetworkAddressIsSentWithTheDevShortcuts() {
        when(muSigService.devShortcutsAllowed()).thenReturn(true);
        fillForm(TEST_NETWORK_ADDRESS, "0.5", "Wallet-Pa55!");

        onFx(() -> controller.onSend());

        verify(walletService).sendToAddress(eq(Optional.of("Wallet-Pa55!")), eq(TEST_NETWORK_ADDRESS), eq(50_000_000L));
    }

    @Test
    void aSecondClickWhileTheSendIsInFlightSendsNothing() {
        fillForm("  " + ADDRESS + " ", "0.5", "Wallet-Pa55!");

        onFx(() -> controller.onSend());
        onFx(() -> controller.onSend());

        verify(walletService, times(1)).sendToAddress(eq(Optional.of("Wallet-Pa55!")), eq(ADDRESS), eq(50_000_000L));
        assertThat(controller.getModel().getSendInProgress().get()).isTrue();
    }

    @Test
    void anAcceptedSendClearsTheFormAndShowsTheTxId() {
        fillForm(ADDRESS, "0.5", "Wallet-Pa55!");
        onFx(() -> controller.onSend());

        onFx(() -> sendResult.complete(TX_ID));

        WalletSendModel model = controller.getModel();
        assertThat(model.getSendInProgress().get()).isFalse();
        assertThat(model.getSentTxIds()).containsExactly(TX_ID);
        assertThat(model.getSentDescription().get()).isEmpty();
        assertThat(model.getAddress().get()).isEmpty();
        assertThat(model.getAmount().get()).isEmpty();
        assertThat(model.getPassword().get()).isEmpty();

        // A send is ignored while the result is shown
        onFx(() -> controller.onSend());
        verify(walletService, times(1)).sendToAddress(any(), any(), anyLong());
    }

    // The overlay caches the controller, so a reopened screen must not show the previous send
    @Test
    void aReopenedScreenStartsEmpty() {
        fillForm(ADDRESS, "0.5", "Wallet-Pa55!");
        onFx(() -> controller.onSend());
        onFx(() -> sendResult.complete(TX_ID));

        // The overlay detaches the view by taking its root out of the scene and attaches it again on the next open
        onFx(() -> container.getChildren().clear());
        onFx(() -> container.getChildren().setAll(controller.getView().getRoot()));

        WalletSendModel model = controller.getModel();
        assertThat(model.getSentTxIds()).isEmpty();
        assertThat(model.getAddress().get()).isEmpty();
        assertThat(model.getPassword().get()).isEmpty();

        fillForm(ADDRESS, "0.5", "Wallet-Pa55!");
        onFx(() -> controller.onSend());
        verify(walletService, times(2)).sendToAddress(any(), any(), anyLong());
    }

    // The user closed the overlay while the daemon worked; the result still has to reach them
    @Test
    void aResultArrivingAfterTheScreenWasLeftIsShownAsAPopup() {
        fillForm(ADDRESS, "0.5", "Wallet-Pa55!");
        onFx(() -> controller.onSend());
        onFx(() -> container.getChildren().clear());
        int windowsBefore = Window.getWindows().size();

        onFx(() -> sendResult.complete(TX_ID));

        assertThat(Window.getWindows()).hasSize(windowsBefore + 1);
        assertThat(controller.getModel().getSendInProgress().get()).isFalse();
        assertThat(controller.getModel().getSentTxIds()).isEmpty();
    }

    @Test
    void aFailedSendShowsTheWalletErrorAndFreesTheForm() {
        fillForm(ADDRESS, "0.5", "Wallet-Pa55!");
        onFx(() -> controller.onSend());
        int windowsBefore = Window.getWindows().size();

        onFx(() -> sendResult.completeExceptionally(
                new WalletException(WalletException.Reason.WRONG_PASSWORD, "denied", Optional.empty(), null)));

        assertThat(Window.getWindows()).hasSize(windowsBefore + 1);
        WalletSendModel model = controller.getModel();
        assertThat(model.getSendInProgress().get()).isFalse();
        assertThat(model.getSentTxIds()).isEmpty();
        assertThat(model.getAddress().get()).isEqualTo(ADDRESS);
        assertThat(model.getPassword().get()).isEqualTo("Wallet-Pa55!");
    }

    // The daemon recorded the transaction; a second click on Send would pay a second time if it still confirms
    @Test
    void aSendWhoseBroadcastFailedClearsTheFormSoThatItIsNotSentAgain() {
        fillForm(ADDRESS, "0.5", "Wallet-Pa55!");
        onFx(() -> controller.onSend());
        int windowsBefore = Window.getWindows().size();

        onFx(() -> sendResult.completeExceptionally(new WalletException(WalletException.Reason.BROADCAST_FAILED,
                "broadcast failed", Optional.empty(), null, Optional.of(TX_ID))));

        assertThat(Window.getWindows()).hasSize(windowsBefore + 1);
        WalletSendModel model = controller.getModel();
        assertThat(model.getSendInProgress().get()).isFalse();
        assertThat(model.getAddress().get()).isEmpty();
        assertThat(model.getAmount().get()).isEmpty();
        assertThat(model.getPassword().get()).isEmpty();
    }

    // WalletService holds it, so a repeated payment is asked for; the form above which it is shown stays empty
    @Test
    void aRecordedPaymentIsShownAboveAnEmptyForm() {
        sendWithRecord();

        assertThat(controller.getModel().getSendBlocked().get()).isFalse();
        assertThat(controller.getModel().getCheckHeadline().get()).isEqualTo("Last payment may still confirm");
        assertThat(shownTxIds()).containsExactly(TX_ID);
        assertThat(controller.getModel().getAddress().get()).isEmpty();
    }

    // The popup with the rebroadcast names what is held already
    @Test
    void aRecordedPaymentIsReportedOnceAfterTheScreenWasClosed() throws Exception {
        fillForm(ADDRESS, "0.5", "Wallet-Pa55!");
        onFx(() -> controller.onSend());
        onFx(() -> container.getChildren().clear());

        recordTheSend(List.of(TX_ID));

        assertThat(popupMessages()).containsExactly(WalletSendErrors.toMessage(RECORDED));
    }

    @Test
    void aRecordedPaymentWithAnotherTransactionIsReportedWithBothAfterTheScreenWasClosed() throws Exception {
        fillForm(ADDRESS, "0.5", "Wallet-Pa55!");
        onFx(() -> controller.onSend());
        onFx(() -> container.getChildren().clear());

        recordTheSend(List.of(OTHER_TX_ID, TX_ID));

        assertThat(popupMessages()).containsExactlyInAnyOrder(WalletSendErrors.toMessage(RECORDED),
                message(UnknownOutcomeSend.Phase.RECORDED_UNBLOCKED, List.of(OTHER_TX_ID, TX_ID)));
    }

    private void sendWithRecord() {
        fillForm(ADDRESS, "0.5", "Wallet-Pa55!");
        onFx(() -> controller.onSend());
        recordTheSend(List.of(TX_ID));
    }

    // WalletService holds the send before the future fails
    private void recordTheSend(List<String> heldTxIds) {
        onFx(() -> {
            unknownOutcomeSend.set(held(UnknownOutcomeSend.Phase.RECORDED_UNBLOCKED, heldTxIds, Optional.empty()));
            sendResult.completeExceptionally(RECORDED);
        });
    }

    @Test
    void theRebroadcastAsksTheDaemonForTheRecordedTransaction() {
        when(walletService.rebroadcastTransaction(any())).thenReturn(new CompletableFuture<>());

        onFx(() -> controller.onRebroadcast(TX_ID, "", false));

        verify(walletService).rebroadcastTransaction(TX_ID);
    }

    @Test
    void theBroadcastFailurePopupRebroadcastsTheRecordedTransaction() throws Exception {
        when(walletService.rebroadcastTransaction(any())).thenReturn(new CompletableFuture<>());
        fillForm(ADDRESS, "0.5", "Wallet-Pa55!");
        onFx(() -> controller.onSend());

        onFx(() -> sendResult.completeExceptionally(new WalletException(WalletException.Reason.BROADCAST_FAILED,
                "broadcast failed", Optional.empty(), null, Optional.of(TX_ID))));
        Button rebroadcast = findRebroadcastButton().orElseThrow();
        onFx(rebroadcast::fire);

        verify(walletService).rebroadcastTransaction(TX_ID);
    }

    @Test
    void aFailedRebroadcastOffersTheRebroadcastAgain() throws Exception {
        when(walletService.rebroadcastTransaction(any())).thenReturn(CompletableFuture.failedFuture(
                new WalletException(WalletException.Reason.DAEMON_ERROR, "failed", Optional.of("node not reachable"), null)));
        int windowsBefore = Window.getWindows().size();

        onFx(() -> controller.onRebroadcast(TX_ID, "", false));

        assertThat(Window.getWindows()).hasSize(windowsBefore + 1);
        assertThat(popupMessages()).hasSize(1);
        assertThat(popupMessages().get(0)).startsWith("Bisq does not know whether the transaction reached the Bitcoin network")
                .contains(TX_ID).endsWith("Details from the wallet daemon: node not reachable");
        Button rebroadcast = findRebroadcastButton().orElseThrow();
        onFx(rebroadcast::fire);
        verify(walletService, times(2)).rebroadcastTransaction(TX_ID);
    }

    // The text of a send whose broadcast failed would name the transaction again and say what to do instead of it
    @Test
    void aRebroadcastWhichFailedAsTheSendDidSaysThatItsOutcomeIsNotKnown() throws Exception {
        when(walletService.rebroadcastTransaction(any())).thenReturn(CompletableFuture.failedFuture(RECORDED));

        onFx(() -> controller.onRebroadcast(TX_ID, "", false));

        assertThat(popupMessages()).hasSize(1);
        assertThat(popupMessages().get(0)).startsWith("Bisq does not know whether the transaction reached the Bitcoin network")
                .endsWith(TX_ID).containsOnlyOnce(TX_ID);
        assertThat(findRebroadcastButton()).isPresent();
    }

    // The daemon does not hold it any more, for example
    @Test
    void aRefusedRebroadcastSaysSoAndClaimsNothingAboutTheWallet() throws Exception {
        when(walletService.rebroadcastTransaction(any())).thenReturn(CompletableFuture.failedFuture(
                new WalletException(WalletException.Reason.DAEMON_ERROR, "not found", Optional.of("no such transaction"),
                        null, Optional.empty(), Optional.of(MusigdOutcome.NOT_APPLIED_PERMANENT),
                        Optional.of(MusigdReason.TX_NOT_FOUND))));

        onFx(() -> controller.onRebroadcast(TX_ID, "", false));

        assertThat(popupMessages()).hasSize(1);
        assertThat(popupMessages().get(0)).startsWith("The transaction was not broadcast again.").contains(TX_ID)
                .contains("no such transaction").doesNotContain("The wallet keeps it");
    }

    @Test
    void aRebroadcastOfAConfirmedTransactionSaysSoAndOffersNoFurtherOne() throws Exception {
        when(walletService.rebroadcastTransaction(any())).thenReturn(CompletableFuture.failedFuture(
                new WalletException(WalletException.Reason.DAEMON_ERROR,
                        "confirmed", Optional.of("the transaction is already confirmed"), null, Optional.empty(),
                        Optional.of(MusigdOutcome.NOT_APPLIED_PERMANENT), Optional.of(MusigdReason.TX_ALREADY_CONFIRMED))));

        onFx(() -> controller.onRebroadcast(TX_ID, "", false));

        assertThat(popupMessages()).containsExactly("The transaction is already confirmed, so there is nothing to "
                + "broadcast again.\n\nTransaction ID:\n" + TX_ID);
        assertThat(findRebroadcastButton()).isEmpty();
    }

    @Test
    void aSuccessfulRebroadcastOffersNoFurtherRebroadcast() throws Exception {
        when(walletService.rebroadcastTransaction(any())).thenReturn(CompletableFuture.completedFuture(List.of(TX_ID)));
        int windowsBefore = Window.getWindows().size();

        onFx(() -> controller.onRebroadcast(TX_ID, "", false));

        assertThat(Window.getWindows()).hasSize(windowsBefore + 1);
        assertThat(popupMessages()).contains(Res.get("wallet.send.rebroadcast.success", TX_ID));
        assertThat(findRebroadcastButton()).isEmpty();
    }

    // musigd took back the record of a payment the node refused (BROADCAST_REJECTED, outcome stated as not
    // applied). Nothing was sent and nothing is recorded, so the popup says so, the form stays for a later send and no
    // rebroadcast is offered.
    @Test
    void aPaymentTheNodeRefusedSaysNothingWasSentShowsTheNodesReasonAndKeepsTheForm() throws Exception {
        String detail = "transaction " + "c".repeat(64)
                + " was refused by the node and not recorded: min relay fee not met, 110 < 141";
        fillForm(ADDRESS, "0.5", "Wallet-Pa55!");
        onFx(() -> controller.onSend());
        int windowsBefore = Window.getWindows().size();

        onFx(() -> sendResult.completeExceptionally(new WalletException(WalletException.Reason.DAEMON_ERROR,
                "SendToAddress failed", Optional.of(detail), null, Optional.empty(),
                Optional.of(MusigdOutcome.NOT_APPLIED_PERMANENT), Optional.of(MusigdReason.BROADCAST_REJECTED))));

        assertThat(Window.getWindows()).hasSize(windowsBefore + 1);
        assertThat(popupMessages()).containsExactly(Res.get("wallet.send.error.notSent.nodeRefused", detail));
        assertKeptFormWithoutRebroadcast();
    }

    // A node which is still starting up (-28): musigd reports CHAIN_BACKEND_UNAVAILABLE, stated as not applied
    @Test
    void aPaymentRefusedByANodeWhichStartsUpSaysNothingWasSentAndKeepsTheForm() throws Exception {
        String detail = "transaction " + "c".repeat(64) + " was refused by the node and not recorded: Loading block index...";
        fillForm(ADDRESS, "0.5", "Wallet-Pa55!");
        onFx(() -> controller.onSend());
        int windowsBefore = Window.getWindows().size();

        onFx(() -> sendResult.completeExceptionally(new WalletException(WalletException.Reason.DAEMON_UNAVAILABLE,
                "SendToAddress failed", Optional.of(detail), null, Optional.empty(),
                Optional.of(MusigdOutcome.NOT_APPLIED_RETRYABLE), Optional.of(MusigdReason.CHAIN_BACKEND_UNAVAILABLE))));

        assertThat(Window.getWindows()).hasSize(windowsBefore + 1);
        assertThat(popupMessages()).containsExactly(Res.get("wallet.send.error.notSent.nodeStartingUp"));
        assertKeptFormWithoutRebroadcast();
    }

    // wallet-state.md, Receive address while the wallet recovers, rule 6: a restored wallet whose scan is not done
    // refuses a send with DAEMON_NOT_READY, as does a wallet which stayed busy for 60 s; while the wallet syncs the
    // screen says that it syncs and the refusal says so too
    @Test
    void aSyncingWalletShowsItAndARefusalWhileItSyncsSaysThatItSyncs() throws Exception {
        onFx(() -> assertThat(controller.getView().syncingInfo().isVisible()).isFalse());
        walletSyncing.set(true);
        onFx(() -> {
            assertThat(controller.getView().syncingInfo().isVisible()).isTrue();
            assertThat(controller.getView().syncingInfo().getText()).isEqualTo(Res.get("wallet.send.syncing"));
        });
        fillForm(ADDRESS, "0.5", "Wallet-Pa55!");
        onFx(() -> controller.onSend());

        onFx(() -> sendResult.completeExceptionally(new WalletException(WalletException.Reason.DAEMON_UNAVAILABLE,
                "SendToAddress failed", Optional.of("the wallet is still scanning the chain"), null, Optional.empty(),
                Optional.of(MusigdOutcome.NOT_APPLIED_RETRYABLE), Optional.of(MusigdReason.DAEMON_NOT_READY))));

        assertThat(popupMessages()).containsExactly(Res.get("wallet.send.error.notSent.walletSyncing"));
        assertKeptFormWithoutRebroadcast();
        walletSyncing.set(false);
        onFx(() -> assertThat(controller.getView().syncingInfo().isVisible()).isFalse());
    }

    private void assertKeptFormWithoutRebroadcast() throws Exception {
        // The text of an unknown outcome without the failure at its end: "The payment may have been sent..."
        String mayStillHaveBeenSent = Res.get("wallet.send.error.outcomeUnknown", "").trim();
        assertThat(popupMessages()).noneMatch(message -> message.contains(mayStillHaveBeenSent));
        assertThat(findRebroadcastButton()).isEmpty();
        WalletSendModel model = controller.getModel();
        assertThat(model.getSendInProgress().get()).isFalse();
        assertThat(model.getSentTxIds()).isEmpty();
        assertThat(model.getAddress().get()).isEqualTo(ADDRESS);
        assertThat(model.getAmount().get()).isEqualTo("0.5");
        assertThat(model.getPassword().get()).isEqualTo("Wallet-Pa55!");
    }

    // The popups are windows of their own; the action button carries the rebroadcast text
    private static Optional<Button> findRebroadcastButton() throws Exception {
        String text = Res.get("wallet.send.rebroadcast.button");
        return WaitForAsyncUtils.asyncFx(() -> Window.getWindows().stream()
                .map(Window::getScene)
                .filter(Objects::nonNull)
                .flatMap(scene -> scene.getRoot().lookupAll(".button").stream())
                .filter(Button.class::isInstance)
                .map(Button.class::cast)
                .filter(button -> text.equals(button.getText()) && button.isVisible())
                .findFirst()).get(10, TimeUnit.SECONDS);
    }

    private static List<String> popupMessages() throws Exception {
        return WaitForAsyncUtils.asyncFx(() -> Window.getWindows().stream()
                .map(Window::getScene)
                .filter(Objects::nonNull)
                .flatMap(scene -> scene.getRoot().lookupAll(".overlay-message").stream())
                .filter(Label.class::isInstance)
                .map(node -> ((Label) node).getText())
                .toList()).get(10, TimeUnit.SECONDS);
    }

    // --- A send of unknown outcome (wallet-state.md, Broadcast failure of a send rule 8) ---

    private static final String THIRD_TX_ID = "7".repeat(64);
    private static final String TAPROOT_ADDRESS = "bc1p5cyxnuxmeuwuvkwfem96lqzszd02n6xdcjrs20cac6yqjjwudpxqkedrcr";
    private static final String OTHER_TX_ID = "4f1c2a9d8b7e6f5a4c3b2a1908f7e6d5c4b3a29180f7e6d5c4b3a2918f7e6d5c";

    // Until the wait limit the daemon can still make the payment, so the wait cannot be ended
    @Test
    void theUserCanStopWaitingOnceTheWaitLimitPassed() throws Exception {
        long limitNanos = System.nanoTime() + TimeUnit.SECONDS.toNanos(1);
        when(walletService.getWaitLimitRemaining(any())).thenAnswer(invocation ->
                Duration.ofNanos(Math.max(0, limitNanos - System.nanoTime())));
        sendWithUnknownOutcome();

        answer(UnknownOutcomeSend.Phase.CHECK_FAILED, List.of());

        WaitForAsyncUtils.waitFor(10, TimeUnit.SECONDS, () -> isShown(controller.getView().stopWaitingAction()));
    }

    @Test
    void theUserCannotStopWaitingBeforeTheWaitLimit() {
        when(walletService.getWaitLimitRemaining(any())).thenReturn(Duration.ofHours(1));
        sendWithUnknownOutcome();

        answer(UnknownOutcomeSend.Phase.CHECK_FAILED, List.of());

        assertThat(isShown(controller.getView().stopWaitingAction())).isFalse();
    }

    @ParameterizedTest
    @EnumSource(UnknownOutcomeSend.Phase.class)
    void onlyABlockedOrWaitingCheckOffersToStopWaiting(UnknownOutcomeSend.Phase phase) {
        sendWithUnknownOutcome();

        answer(phase, List.of());

        assertThat(isShown(controller.getView().stopWaitingAction())).isEqualTo(phase.canStopWaiting());
    }

    @ParameterizedTest
    @EnumSource(value = UnknownOutcomeSend.Phase.class, names = {"CHECK_FAILED", "RECORDED"})
    void theWaitEndsAfterAConfirmationOfWhatIsKnown(UnknownOutcomeSend.Phase phase) throws Exception {
        UnknownOutcomeSend blocked = held(phase, List.of(TX_ID), Optional.empty());
        when(walletService.stopWaitingForUnknownOutcomeSend(blocked)).thenReturn(true);
        sendWithUnknownOutcome();
        answer(phase, List.of(TX_ID));

        onFx(() -> controller.getView().stopWaitingAction().fire());

        assertThat(popupMessages()).containsExactly(WalletSendCheckTexts.stopWaiting(blocked));
        verify(walletService, never()).stopWaitingForUnknownOutcomeSend(any());
        Button confirm = findButton(Res.get("wallet.send.stopWaiting.button")).orElseThrow();
        onFx(confirm::fire);
        verify(walletService).stopWaitingForUnknownOutcomeSend(blocked);
        assertThat(controller.getModel().getAddress().get()).as("no repeat by mistake").isEmpty();
    }

    @ParameterizedTest
    @EnumSource(value = KeyCode.class, names = {"ENTER", "SPACE", "ESCAPE"})
    void aKeyOnTheQuestionToStopWaitingKeepsTheWait(KeyCode code) throws Exception {
        sendWithUnknownOutcome();
        answer(UnknownOutcomeSend.Phase.CHECK_FAILED, List.of());
        onFx(() -> controller.getView().stopWaitingAction().fire());
        Button stop = findButton(Res.get("wallet.send.stopWaiting.button")).orElseThrow();
        assertThat(stop.isDefaultButton()).isFalse();
        assertThat(findButton(Res.get("action.cancel")).orElseThrow().isDefaultButton()).isTrue();

        press(stop, code);

        assertThat(popupMessages()).as("the key closes the question").isEmpty();
        verify(walletService, never()).stopWaitingForUnknownOutcomeSend(any());
    }

    @Test
    void aSecondPressOnStopWaitingAsksNoSecondQuestion() throws Exception {
        sendWithUnknownOutcome();
        answer(UnknownOutcomeSend.Phase.CHECK_FAILED, List.of());
        onFx(() -> controller.getView().stopWaitingAction().fire());

        onFx(() -> controller.getView().stopWaitingAction().fire());

        assertThat(popupMessages()).hasSize(1);
        hidePopups();
        onFx(() -> controller.getView().stopWaitingAction().fire());
        assertThat(popupMessages()).as("asked again once it is closed").hasSize(1);
    }

    @Test
    void aWaitWhichWentOnSinceTheQuestionKeepsTheForm() throws Exception {
        sendWithUnknownOutcome();
        answer(UnknownOutcomeSend.Phase.CHECK_FAILED, List.of());
        onFx(() -> controller.getView().stopWaitingAction().fire());

        Button confirm = findButton(Res.get("wallet.send.stopWaiting.button")).orElseThrow();
        onFx(confirm::fire);

        assertThat(controller.getModel().getAddress().get()).isEqualTo(ADDRESS);
        assertThat(popupMessages()).as("the user sees that nothing changed").containsExactly("Nothing was changed, as the "
                + "check went on since you were asked. Look at the send screen and decide again.");
    }

    // The daemon may have paid: only the password goes, address and amount stay to show what may have been sent, and
    // Send stays disabled while WalletService checks
    @Test
    void anUnknownOutcomeClearsOnlyThePasswordAndKeepsSendDisabledWhileTheWalletIsChecked() throws Exception {
        sendWithUnknownOutcomeKeepingItsPopup();

        WalletSendModel model = controller.getModel();
        assertThat(model.getPassword().get()).isEmpty();
        assertThat(model.getAddress().get()).isEqualTo(ADDRESS);
        assertThat(model.getAmount().get()).isEqualTo("0.5");
        assertThat(model.getSendBlocked().get()).isTrue();
        assertThat(model.getCheckVisible().get()).isTrue();
        assertThat(model.getCheckText().get()).isEqualTo(WalletSendCheckTexts.status(held(UnknownOutcomeSend.Phase.CHECKING)));
        assertThat(controller.getView().sendAction().isDisabled()).isTrue();
        assertThat(controller.getView().addressInput().isEditable()).isFalse();
        assertThat(isShown(controller.getView().addressInput())).as("no input while blocked").isFalse();
        assertThat(isShown(controller.getView().passwordInput())).as("no input while blocked").isFalse();
        // The check text does not repeat why the send failed; the popup does
        assertThat(popupMessages()).containsExactly(
                WalletSendErrors.toSendFailureMessage(UNKNOWN_OUTCOME, false));

        fillForm(ADDRESS, "0.5", "Wallet-Pa55!");
        onFx(() -> controller.onSend());
        verify(walletService, times(1)).sendToAddress(any(), any(), anyLong());
    }

    @Test
    void aCheckWhichFoundTheRecordAndBroadcastItShowsTheTxIdAsSentNotYetConfirmed() {
        sendWithUnknownOutcome();

        answer(UnknownOutcomeSend.Phase.SENT, List.of(TX_ID));

        WalletSendModel model = controller.getModel();
        assertThat(model.getSentTxIds()).containsExactly(TX_ID);
        assertThat(model.getSentHeadline().get()).isEqualTo(Res.get("wallet.send.check.headline.sent"));
        assertThat(model.getSentDescription().get()).as("which payment it was").contains("0.50000000 BTC").contains(ADDRESS);
        assertThat(model.getSendBlocked().get()).isFalse();
        assertThat(model.getCheckVisible().get()).isFalse();
        assertThat(model.getAddress().get()).isEmpty();
        assertThat(model.getAmount().get()).isEmpty();
    }

    @Test
    void aCheckWhichFoundTheRecordConfirmedShowsItAsConfirmed() {
        sendWithUnknownOutcome();

        answer(UnknownOutcomeSend.Phase.CONFIRMED, List.of(TX_ID));

        assertThat(controller.getModel().getSentTxIds()).containsExactly(TX_ID);
        assertThat(controller.getModel().getSentHeadline().get())
                .isEqualTo(Res.get("wallet.send.check.headline.confirmed"));
    }

    @Test
    void severalConfirmedPaymentsShowEachTransactionAndNoClaimWhichOneItWas() {
        sendWithUnknownOutcome();

        answer(UnknownOutcomeSend.Phase.CONFIRMED, List.of(OTHER_TX_ID, TX_ID));

        WalletSendModel model = controller.getModel();
        assertThat(model.getSentTxIds()).containsExactly(OTHER_TX_ID, TX_ID);
        assertThat(model.getSentHeadline().get()).isEqualTo(Res.get("wallet.send.check.headline.severalConfirmed"));
        assertThat(model.getSentDescription().get())
                .isEqualTo(Res.get("wallet.send.check.severalConfirmed", "0.50000000 BTC", ADDRESS));
        assertThat(model.getSendBlocked().get()).isFalse();
    }

    // The receiver was paid more than once, which is no success
    @Test
    void severalConfirmedPaymentsAreAWarning() throws Exception {
        sendWithUnknownOutcome();
        answer(UnknownOutcomeSend.Phase.CONFIRMED, List.of(TX_ID));
        assertThat(isShown(controller.getView().sentWarning())).isFalse();

        answer(UnknownOutcomeSend.Phase.CONFIRMED, List.of(OTHER_TX_ID, TX_ID));

        assertThat(isShown(controller.getView().sentWarning())).isTrue();
    }

    @Test
    void severalConfirmedPaymentsAreAWarningAfterTheScreenClosed() throws Exception {
        sendWithUnknownOutcome();
        onFx(() -> container.getChildren().clear());

        answer(UnknownOutcomeSend.Phase.CONFIRMED, List.of(OTHER_TX_ID, TX_ID));

        assertThat(popupHasHeadline("popup.headline.warning")).isTrue();
        assertThat(popupMessages()).singleElement().asString().contains("paid more than once");
    }

    // A transaction which left the list, or which is of an earlier attempt, can still confirm
    @ParameterizedTest
    @EnumSource(value = UnknownOutcomeSend.Phase.class, names = {"SENT", "CONFIRMED"})
    void theResultNamesTheOtherTransactionsWhichWereFound(UnknownOutcomeSend.Phase phase) throws Exception {
        sendWithUnknownOutcome();
        UnknownOutcomeSend sent = heldWithOther(phase);

        onFx(() -> unknownOutcomeSend.set(sent));

        assertThat(controller.getModel().getSentTxIds()).containsExactly(TX_ID);
        assertThat(txIds(controller.getView().sentOtherTransactions())).containsExactly(OTHER_TX_ID);
        assertThat(isShown(controller.getView().sentOtherTransactions())).isTrue();
        assertThat(isShown(controller.getView().sentWarning())).isTrue();
        onFx(() -> container.getChildren().clear());
        assertThat(controller.getModel().getSentOtherTxIds()).as("a reopened screen starts empty").isEmpty();
        assertThat(controller.getModel().getSentWarning().get()).isFalse();
    }

    @ParameterizedTest
    @EnumSource(value = UnknownOutcomeSend.Phase.class, names = {"SENT", "CONFIRMED"})
    void theResultNamesTheOtherTransactionsAfterTheScreenClosed(UnknownOutcomeSend.Phase phase) throws Exception {
        sendWithUnknownOutcome();
        onFx(() -> container.getChildren().clear());

        onFx(() -> unknownOutcomeSend.set(heldWithOther(phase)));

        assertThat(popupHasHeadline("popup.headline.warning")).isTrue();
        assertThat(popupMessages()).singleElement().asString().contains(TX_ID).contains(OTHER_TX_ID);
    }

    @ParameterizedTest
    @EnumSource(value = UnknownOutcomeSend.Phase.class, names = {"CHECK_FAILED", "SEVERAL_CANDIDATES", "RECORDED"})
    void aBlockedCheckNamesTheOtherTransactionsWhichWereFound(UnknownOutcomeSend.Phase phase) {
        sendWithUnknownOutcome();

        onFx(() -> unknownOutcomeSend.set(heldWithOther(phase)));

        assertThat(shownTxIds()).containsExactly(TX_ID);
        assertThat(txIds(controller.getView().checkOtherTransactions())).containsExactly(OTHER_TX_ID);
        answer(UnknownOutcomeSend.Phase.CHECKING, List.of());
        assertThat(isShown(controller.getView().checkOtherTransactions())).isFalse();
    }

    // The text of a popup cannot be selected, and it can be the only place which names the transaction
    @Test
    void thePopupsCopyTheirTransactions() throws Exception {
        sendWithUnknownOutcome();
        answer(UnknownOutcomeSend.Phase.NO_LONGER_TRACKED, List.of(OTHER_TX_ID, TX_ID));
        fillForm(ADDRESS, "0.5", "Wallet-Pa55!");
        onFx(() -> controller.onSend());

        Button copy = findButton(Res.get("wallet.send.copyTxIds")).orElseThrow();
        onFx(copy::fire);

        assertThat(clipboard()).isEqualTo(OTHER_TX_ID + "\n" + TX_ID);
        assertThat(popupMessages()).as("the question stays open").hasSize(1);
        hidePopups();
        answer(UnknownOutcomeSend.Phase.CHECKING, List.of());
        onFx(() -> container.getChildren().clear());
        answer(UnknownOutcomeSend.Phase.SENT, List.of(TX_ID));
        Button copyOne = findButton(Res.get("wallet.send.copyTxId")).orElseThrow();
        onFx(copyOne::fire);
        assertThat(clipboard()).isEqualTo(TX_ID);
    }

    private static String clipboard() throws Exception {
        return WaitForAsyncUtils.asyncFx(() -> ClipboardUtil.getClipboardString().orElse(""))
                .get(10, TimeUnit.SECONDS);
    }

    private static boolean popupHasHeadline(String key) throws Exception {
        String headline = Res.get(key);
        return WaitForAsyncUtils.asyncFx(() -> Window.getWindows().stream()
                .map(Window::getScene)
                .filter(Objects::nonNull)
                .flatMap(scene -> scene.getRoot().lookupAll(".label").stream())
                .anyMatch(node -> node instanceof Label label && headline.equals(label.getText())))
                .get(10, TimeUnit.SECONDS);
    }

    private static UnknownOutcomeSend heldWithOther(UnknownOutcomeSend.Phase phase) {
        return new UnknownOutcomeSend(7, ADDRESS, 50_000_000L, 0, Set.of(), Optional.empty(), phase, List.of(TX_ID),
                Set.of(TX_ID, OTHER_TX_ID), Optional.empty());
    }

    // BROADCAST_FAILED: the wallet holds the payment; Send stays disabled and the action broadcasts it again
    @Test
    void aRecordedPaymentKeepsSendDisabledAndOffersTheBroadcast() {
        sendWithUnknownOutcome();

        answer(UnknownOutcomeSend.Phase.RECORDED, List.of(TX_ID));

        WalletSendModel model = controller.getModel();
        assertThat(model.getSendBlocked().get()).isTrue();
        assertThat(model.getCheckText().get()).contains(ADDRESS);
        assertThat(shownTxIds()).containsExactly(TX_ID);
        assertThat(model.getCheckAgainText().get()).isEqualTo(Res.get("wallet.send.rebroadcast.button"));
        onFx(() -> controller.getView().checkAgainAction().fire());
        verify(walletService).checkUnknownOutcomeSendAgain();
    }

    // TX_NOT_FOUND, or no candidate after the daemon's wait limit: Send is enabled behind a confirmation which names
    // the earlier payment and the new one
    @Test
    void aPaymentWhichWasNotSentIsSentAgainOnlyAfterAConfirmation() throws Exception {
        sendWithUnknownOutcome();
        answer(UnknownOutcomeSend.Phase.NOT_SENT, List.of());
        assertThat(controller.getModel().getSendBlocked().get()).isFalse();
        assertThat(isShown(controller.getView().passwordInput())).as("the password field is back").isTrue();
        fillForm(ADDRESS, "0.5", "Wallet-Pa55!");

        onFx(() -> controller.onSend());

        verify(walletService, times(1)).sendToAddress(any(), any(), anyLong());
        String confirmation = WalletSendCheckTexts.confirmSendAgain(held(UnknownOutcomeSend.Phase.NOT_SENT), List.of(),
                ADDRESS, Coin.asBtcFromValue(50_000_000L));
        assertThat(popupMessages()).containsExactly(confirmation);
        assertThat(confirmation).contains(ADDRESS);
        Button send = findButton(Res.get("wallet.send.confirmAgain.button")).orElseThrow();
        onFx(send::fire);
        verify(walletService).sendToAddressAfterConfirmation(Optional.of("Wallet-Pa55!"), ADDRESS, 50_000_000L, 7L,
                LAST_SEND_ID_OF_QUESTION);
        verify(walletService, times(1)).sendToAddress(any(), any(), anyLong());
    }

    // A wrong password is likely, as the password was cleared; the earlier payment is still held, so Send asks again
    @Test
    void aRefusedSendAfterTheConfirmationAsksForItAgain() throws Exception {
        sendWithUnknownOutcome();
        answer(UnknownOutcomeSend.Phase.NO_LONGER_TRACKED, List.of(TX_ID));
        when(walletService.sendToAddressAfterConfirmation(any(), any(), anyLong(), anyLong(), anyLong())).thenReturn(
                CompletableFuture.failedFuture(new WalletException(WalletException.Reason.WRONG_PASSWORD, "denied",
                        Optional.empty(), null)));
        fillForm(ADDRESS, "0.5", "Wallet-Pa55!");
        onFx(() -> controller.onSend());
        Button confirm = findButton(Res.get("wallet.send.confirmAgain.button")).orElseThrow();
        onFx(confirm::fire);
        assertThat(controller.getModel().getCheckVisible().get()).as("the earlier payment is still shown").isTrue();
        hidePopups();

        onFx(() -> controller.onSend());

        assertThat(findButton(Res.get("wallet.send.confirmAgain.button"))).as("asked again").isPresent();
        verify(walletService, times(1)).sendToAddressAfterConfirmation(any(), any(), anyLong(), anyLong(), anyLong());
    }

    // "The payment was not sent" is about the retry only
    @Test
    void theRefusalOfARetryNamesTheEarlierPayment() throws Exception {
        sendWithUnknownOutcome();
        answer(UnknownOutcomeSend.Phase.NO_LONGER_TRACKED, List.of(TX_ID));
        CompletableFuture<String> retry = new CompletableFuture<>();
        when(walletService.sendToAddressAfterConfirmation(any(), any(), anyLong(), anyLong(), anyLong())).thenReturn(retry);
        fillForm(ADDRESS, "0.5", "Wallet-Pa55!");
        onFx(() -> controller.onSend());
        Button confirm = findButton(Res.get("wallet.send.confirmAgain.button")).orElseThrow();
        onFx(confirm::fire);
        WalletException refused = new WalletException(WalletException.Reason.SEND_NOT_STARTED, "no list",
                Optional.empty(), new WalletException(WalletException.Reason.CALL_TIMED_OUT, "deadline", Optional.empty(), null));

        onFx(() -> retry.completeExceptionally(refused));

        assertThat(popupMessages()).containsExactly(WalletSendErrors.toSendFailureMessage(refused, false) + "\n\n"
                + Res.get("wallet.send.error.earlierPayment", "0.50000000 BTC", ADDRESS));
    }

    // To broadcast the second payment is what pays twice if the first one confirms as well
    @Test
    void thePopupOfARecordedRetryNamesTheEarlierPayment() throws Exception {
        sendWithUnknownOutcome();
        answer(UnknownOutcomeSend.Phase.OUTCOME_UNKNOWN, List.of());
        when(walletService.sendToAddressAfterConfirmation(any(), any(), anyLong(), anyLong(), anyLong()))
                .thenReturn(CompletableFuture.failedFuture(RECORDED));
        fillForm(ADDRESS, "0.5", "Wallet-Pa55!");
        onFx(() -> controller.onSend());
        Button confirm = findButton(Res.get("wallet.send.confirmAgain.button")).orElseThrow();

        onFx(confirm::fire);

        assertThat(popupMessages()).hasSize(1);
        assertThat(popupMessages().get(0)).contains("does not know whether it reached the Bitcoin network")
                .contains(TX_ID).contains("Do not send the payment again").doesNotContain("instead")
                .contains("The earlier payment of 0.50000000 BTC to " + ADDRESS + " may still be sent or confirm as well")
                .contains("if both confirm, the receiver gets both");
        assertThat(findRebroadcastButton().orElseThrow().isDefaultButton()).as("ENTER closes").isFalse();
    }

    @Test
    void aFailedRebroadcastOfARecordedRetryNamesTheEarlierPaymentAsWell() throws Exception {
        sendWithUnknownOutcome();
        answer(UnknownOutcomeSend.Phase.OUTCOME_UNKNOWN, List.of());
        when(walletService.sendToAddressAfterConfirmation(any(), any(), anyLong(), anyLong(), anyLong()))
                .thenReturn(CompletableFuture.failedFuture(RECORDED));
        when(walletService.rebroadcastTransaction(any())).thenReturn(CompletableFuture.failedFuture(RECORDED));
        fillForm(ADDRESS, "0.5", "Wallet-Pa55!");
        onFx(() -> controller.onSend());
        Button confirm = findButton(Res.get("wallet.send.confirmAgain.button")).orElseThrow();
        onFx(confirm::fire);

        for (int i = 0; i < 2; i++) {
            Button rebroadcast = findRebroadcastButton().orElseThrow();
            onFx(rebroadcast::fire);

            assertThat(popupMessages()).hasSize(1);
            assertThat(popupMessages().get(0)).startsWith("Bisq does not know whether the transaction reached")
                    .contains("The earlier payment of 0.50000000 BTC to " + ADDRESS + " may still be sent or confirm as well");
            assertThat(findRebroadcastButton().orElseThrow().isDefaultButton()).as("ENTER closes").isFalse();
        }
    }

    @Test
    void thePopupOfARecordedPaymentToAnotherReceiverSaysThatTheEarlierOneIsApart() throws Exception {
        sendWithUnknownOutcome();
        answer(UnknownOutcomeSend.Phase.OUTCOME_UNKNOWN, List.of());
        when(muSigService.devShortcutsAllowed()).thenReturn(true);
        when(walletService.sendToAddressAfterConfirmation(any(), any(), anyLong(), anyLong(), anyLong()))
                .thenReturn(CompletableFuture.failedFuture(RECORDED));
        fillForm(TEST_NETWORK_ADDRESS, "0.5", "Wallet-Pa55!");
        onFx(() -> controller.onSend());
        Button confirm = findButton(Res.get("wallet.send.confirmAgain.button")).orElseThrow();

        onFx(confirm::fire);

        assertThat(popupMessages()).containsExactly(WalletSendErrors.toMessage(RECORDED) + "\n\n"
                + Res.get("wallet.send.error.earlierPayment", "0.50000000 BTC", ADDRESS));
    }

    // The popup does not block the screen, so its button can be used after the screen moved on
    @Test
    void aConfirmationUsedAfterTheScreenMovedOnSendsNothing() throws Exception {
        sendWithUnknownOutcome();
        answer(UnknownOutcomeSend.Phase.NOT_SENT, List.of());
        fillForm(ADDRESS, "0.5", "Wallet-Pa55!");
        onFx(() -> controller.onSend());
        Button confirm = findButton(Res.get("wallet.send.confirmAgain.button")).orElseThrow();
        WalletSendModel model = controller.getModel();

        onFx(() -> model.getSentTxIds().setAll(TX_ID));
        onFx(() -> confirm.getOnAction().handle(null));
        onFx(() -> model.getSentTxIds().clear());
        answer(UnknownOutcomeSend.Phase.CHECKING, List.of());
        onFx(() -> confirm.getOnAction().handle(null));
        answer(UnknownOutcomeSend.Phase.NOT_SENT, List.of());
        onFx(() -> container.getChildren().clear());
        onFx(() -> confirm.getOnAction().handle(null));

        verify(walletService, never()).sendToAddressAfterConfirmation(any(), any(), anyLong(), anyLong(), anyLong());
    }

    // ILLEGAL_STATE: the confirmation says that the earlier payment may still confirm and a new one pays twice
    @Test
    void aPaymentWhichTheWalletNoLongerTracksIsSentAgainOnlyAfterAConfirmationThatItCanPayTwice() throws Exception {
        sendWithUnknownOutcome();
        answer(UnknownOutcomeSend.Phase.NO_LONGER_TRACKED, List.of(TX_ID));
        assertThat(shownTxIds()).containsExactly(TX_ID);
        fillForm(ADDRESS, "0.5", "Wallet-Pa55!");

        onFx(() -> controller.onSend());

        assertThat(popupMessages()).containsExactly(WalletSendCheckTexts.confirmSendAgain(
                held(UnknownOutcomeSend.Phase.NO_LONGER_TRACKED, List.of(TX_ID), Optional.empty()), List.of(),
                ADDRESS, Coin.asBtcFromValue(50_000_000L)));
        verify(walletService, times(1)).sendToAddress(any(), any(), anyLong());
    }

    // The keys go the way of real ones, through the scene to the focus owner, as ENTER is handled by the scene
    @Test
    void enterAndSpaceOnTheQuestionSendNothing() throws Exception {
        showTheQuestion();
        Button payAgain = findButton(Res.get("wallet.send.confirmAgain.button")).orElseThrow();
        assertThat(payAgain.isDefaultButton()).isFalse();
        assertThat(findButton(Res.get("action.cancel")).orElseThrow().isDefaultButton()).isTrue();
        press(payAgain, KeyCode.ENTER);
        assertThat(popupMessages()).as("ENTER closes").isEmpty();
        verify(walletService, never()).sendToAddressAfterConfirmation(any(), any(), anyLong(), anyLong(), anyLong());

        showTheQuestion();
        press(findButton(Res.get("wallet.send.confirmAgain.button")).orElseThrow(), KeyCode.SPACE);
        assertThat(popupMessages()).as("SPACE closes, as Cancel has the focus").isEmpty();
        verify(walletService, never()).sendToAddressAfterConfirmation(any(), any(), anyLong(), anyLong(), anyLong());
    }

    // The platform decides whether ENTER runs the focused button; it must never run it more than once
    @ParameterizedTest
    @EnumSource(value = KeyCode.class, names = {"SPACE", "ENTER"})
    void aKeyOnTheFocusedPayAgainButtonSendsAtMostOnce(KeyCode code) throws Exception {
        showTheQuestion();
        Button payAgain = findButton(Res.get("wallet.send.confirmAgain.button")).orElseThrow();
        onFx(payAgain::requestFocus);

        press(payAgain, code);

        int sends = code == KeyCode.ENTER && OS.isMacOs() ? 0 : 1;
        verify(walletService, times(sends)).sendToAddressAfterConfirmation(any(), any(), anyLong(), anyLong(), anyLong());
        assertThat(popupMessages()).isEmpty();
    }

    private void showTheQuestion() throws Exception {
        hidePopups();
        onFx(() -> {
            unknownOutcomeSend.set(held(UnknownOutcomeSend.Phase.NO_LONGER_TRACKED, List.of(TX_ID), Optional.empty()));
            controller.getModel().getAddress().set(ADDRESS);
            controller.getModel().getAmount().set("0.5");
            controller.onSend();
        });
        assertThat(popupMessages()).hasSize(1);
    }

    // At the focus owner of the window of the node
    private static void press(Node node, KeyCode code) {
        onFx(() -> {
            Scene scene = node.getScene();
            Node target = scene.getFocusOwner() == null ? scene.getRoot() : scene.getFocusOwner();
            for (EventType<KeyEvent> type : List.of(KeyEvent.KEY_PRESSED, KeyEvent.KEY_RELEASED)) {
                target.fireEvent(new KeyEvent(type, "", "", code, false, false, false, false));
            }
        });
    }

    // Another payment took the place of the earlier one, so the screen does not show it: the popup names its transaction
    @Test
    void aRetryOfAPaymentWhichIsNoLongerShownIsConfirmedWithItsTransaction() throws Exception {
        UnknownOutcomeSend earlier = held(UnknownOutcomeSend.Phase.NO_LONGER_TRACKED, List.of(TX_ID), Optional.empty());
        when(walletService.findSendQuestion(ADDRESS, 50_000_000L)).thenReturn(Optional.of(question(earlier)));
        fillForm(ADDRESS, "0.5", "Wallet-Pa55!");

        onFx(() -> controller.onSend());

        assertThat(controller.getModel().getCheckVisible().get()).isFalse();
        assertThat(popupMessages()).singleElement().asString().contains(TX_ID);
        Button confirm = findButton(Res.get("wallet.send.confirmAgain.button")).orElseThrow();
        onFx(confirm::fire);
        verify(walletService).sendToAddressAfterConfirmation(Optional.of("Wallet-Pa55!"), ADDRESS, 50_000_000L, 7L,
                LAST_SEND_ID_OF_QUESTION);
        verify(walletService, never()).sendToAddress(any(), any(), anyLong());
    }

    // Each of them may still be made, so each is named, also in the copy
    @Test
    void theQuestionNamesTheOtherUnresolvedPaymentsToTheReceiver() throws Exception {
        UnknownOutcomeSend earlier = held(UnknownOutcomeSend.Phase.NO_LONGER_TRACKED, List.of(TX_ID), Optional.empty());
        UnknownOutcomeSend other = new UnknownOutcomeSend(5, ADDRESS, 30_000_000L, 0, Set.of(), Optional.empty(),
                UnknownOutcomeSend.Phase.RECORDED_UNBLOCKED, List.of(OTHER_TX_ID), Set.of(OTHER_TX_ID), Optional.empty());
        UnknownOutcomeSend notSent = new UnknownOutcomeSend(6, ADDRESS, 20_000_000L, 0, Set.of(), Optional.empty(),
                UnknownOutcomeSend.Phase.NOT_SENT, List.of(), Set.of(), Optional.empty());
        when(walletService.findSendQuestion(ADDRESS, 10_000_000L)).thenReturn(Optional.of(
                new SendQuestion(earlier, List.of(other, notSent), LAST_SEND_ID_OF_QUESTION)));
        fillForm(ADDRESS, "0.1", "Wallet-Pa55!");

        onFx(() -> controller.onSend());

        assertThat(popupMessages()).hasSize(1);
        assertThat(popupMessages().get(0)).containsSubsequence("0.50000000 BTC", TX_ID, "0.30000000 BTC", OTHER_TX_ID,
                "0.20000000 BTC", "Look them up", "Send 0.10000000 BTC");
        Button copy = findButton(Res.get("wallet.send.copyTxIds")).orElseThrow();
        onFx(copy::fire);
        assertThat(clipboard()).isEqualTo(TX_ID + "\n" + OTHER_TX_ID);
    }

    // An unknown rebroadcast reason, or a failed call of the check: Send stays disabled, with the reason and the action
    @Test
    void aFailedCheckKeepsSendDisabledWithTheReasonAndCheckAgain() {
        sendWithUnknownOutcome();

        UnknownOutcomeSend failed = held(UnknownOutcomeSend.Phase.CHECK_FAILED, List.of(),
                Optional.of(new WalletException(WalletException.Reason.CALL_TIMED_OUT, "deadline", Optional.empty(), null)));
        onFx(() -> unknownOutcomeSend.set(failed));

        WalletSendModel model = controller.getModel();
        assertThat(model.getSendBlocked().get()).isTrue();
        assertThat(model.getCheckText().get()).contains(Res.get("wallet.send.check.reason.timedOut"));
        assertThat(model.getCheckAgainText().get()).isEqualTo(Res.get("wallet.send.check.checkAgain"));
        assertThat(controller.getView().checkAgainAction().isVisible()).isTrue();
        onFx(() -> controller.getView().checkAgainAction().fire());
        verify(walletService).checkUnknownOutcomeSendAgain();
    }

    // The overlay has a fixed size, so the buttons stay inside of it, and everything else can be reached above them
    static Stream<UnknownOutcomeSend> panels() {
        Optional<Throwable> longReason = Optional.of(new WalletException(WalletException.Reason.DAEMON_ERROR, "failed",
                Optional.of("a long reason of the daemon ".repeat(50)), null));
        Optional<Throwable> unbroken = Optional.of(new WalletException(WalletException.Reason.DAEMON_ERROR, "failed",
                Optional.of("w".repeat(5_000)), null));
        Optional<Throwable> lines = Optional.of(new WalletException(WalletException.Reason.DAEMON_ERROR, "failed",
                Optional.of("line\n".repeat(50)), null));
        List<String> three = List.of(TX_ID, OTHER_TX_ID, THIRD_TX_ID);
        return Stream.of(held(UnknownOutcomeSend.Phase.CHECKING),
                held(UnknownOutcomeSend.Phase.WAITING_FOR_SYNC),
                held(UnknownOutcomeSend.Phase.WAITING_FOR_WAIT_LIMIT),
                held(UnknownOutcomeSend.Phase.CHECK_FAILED, List.of(), longReason),
                held(UnknownOutcomeSend.Phase.CHECK_FAILED, three, longReason),
                held(UnknownOutcomeSend.Phase.CHECK_FAILED, List.of(TX_ID), unbroken),
                held(UnknownOutcomeSend.Phase.CHECK_FAILED, List.of(TX_ID, OTHER_TX_ID), lines),
                held(UnknownOutcomeSend.Phase.SEVERAL_CANDIDATES, three, Optional.empty()),
                held(UnknownOutcomeSend.Phase.RECORDED, List.of(TX_ID), Optional.empty()),
                held(UnknownOutcomeSend.Phase.NOT_SENT),
                held(UnknownOutcomeSend.Phase.NO_LONGER_TRACKED, List.of(TX_ID), Optional.empty()),
                held(UnknownOutcomeSend.Phase.NO_LONGER_TRACKED, three, Optional.empty()),
                held(UnknownOutcomeSend.Phase.RECORDED_UNBLOCKED, three, Optional.empty()),
                held(UnknownOutcomeSend.Phase.OUTCOME_UNKNOWN, three, Optional.empty()));
    }

    // With the longest address, invalid input, and a language whose texts are longer than the English ones
    @ParameterizedTest
    @MethodSource("panels")
    void theTextAndTheButtonsFitIntoTheOverlay(UnknownOutcomeSend send) throws Exception {
        sendWithUnknownOutcome();
        UnknownOutcomeSend taproot = new UnknownOutcomeSend(send.id(), TAPROOT_ADDRESS, send.amount(), 0, Set.of(),
                Optional.empty(), send.phase(), send.candidateTxIds(), send.foundTxIds(), send.failure());
        onFx(() -> unknownOutcomeSend.set(taproot));
        onFx(() -> {
            WalletSendModel model = controller.getModel();
            String text = model.getCheckText().get();
            model.getCheckText().set(text + " " + text.substring(0, text.length() * 2 / 5));
            model.getAddress().set("bc1-not-an-address");
            model.getAmount().set("0");
        });
        layOutInOverlay();
        onFx(() -> controller.getView().sendAction().fire());

        WalletSendView view = layOutInOverlay();
        WaitForAsyncUtils.asyncFx(() -> {
            Label text = view.checkStatus();
            assertThat(text.getHeight()).as("no line of the text is cut")
                    .isGreaterThanOrEqualTo(text.prefHeight(text.getWidth()) - 0.5);
            for (Button button : List.of(view.sendAction(), view.closeAction())) {
                assertThat(bottom(button) - top(view.getRoot())).as("the buttons are inside of the overlay")
                        .isLessThanOrEqualTo(OverlayModel.HEIGHT - 20);
                assertThat(button.getHeight()).isGreaterThanOrEqualTo(button.prefHeight(-1) - 0.5);
            }
            assertThat(top(view.sendAction())).as("the content ends above the buttons")
                    .isGreaterThanOrEqualTo(bottom(view.content()));
            return null;
        }).get(10, TimeUnit.SECONDS);
    }

    // Below more transactions or a longer address the fields can be reached by scrolling only
    @ParameterizedTest
    @EnumSource(value = UnknownOutcomeSend.Phase.class,
            names = {"NOT_SENT", "NO_LONGER_TRACKED", "RECORDED_UNBLOCKED", "OUTCOME_UNKNOWN"})
    void theFieldsBelowASettledCheckOfOneTransactionNeedNoScrolling(UnknownOutcomeSend.Phase phase) throws Exception {
        sendWithUnknownOutcome();
        answer(phase, phase == UnknownOutcomeSend.Phase.NOT_SENT ? List.of() : List.of(TX_ID));

        ScrollPane content = layOutInOverlay().content();

        assertThat(content.getContent().getLayoutBounds().getHeight())
                .isLessThanOrEqualTo(content.getViewportBounds().getHeight());
    }

    // Send pressed above a long panel: the error must not stay below the visible part
    @Test
    void invalidInputScrollsToTheFields() throws Exception {
        sendWithUnknownOutcome();
        answer(UnknownOutcomeSend.Phase.OUTCOME_UNKNOWN, List.of(TX_ID, OTHER_TX_ID, THIRD_TX_ID));
        fillForm("bc1-not-an-address", "0", "Wallet-Pa55!");
        layOutInOverlay();

        onFx(() -> controller.getView().sendAction().fire());

        WalletSendView view = layOutInOverlay();
        WaitForAsyncUtils.asyncFx(() -> {
            assertThat(bottom(view.passwordInput())).isLessThanOrEqualTo(bottom(view.content()) + 0.5);
            return null;
        }).get(10, TimeUnit.SECONDS);
    }

    // The view is kept, so without this the headline of the next text could be above the visible part
    @Test
    void aNewTextAndAReopenedScreenStartAtTheirTop() throws Exception {
        sendWithUnknownOutcome();
        answer(UnknownOutcomeSend.Phase.OUTCOME_UNKNOWN, List.of(TX_ID, OTHER_TX_ID, THIRD_TX_ID));
        assertThat(scrollToTheFields().getVvalue()).isPositive();

        answer(UnknownOutcomeSend.Phase.NO_LONGER_TRACKED, List.of(TX_ID, OTHER_TX_ID, THIRD_TX_ID));

        assertThat(layOutInOverlay().content().getVvalue()).as("a new text").isZero();
        assertThat(scrollToTheFields().getVvalue()).isPositive();
        onFx(() -> container.getChildren().clear());
        onFx(() -> container.getChildren().setAll(controller.getView().getRoot()));
        assertThat(layOutInOverlay().content().getVvalue()).as("reopened").isZero();
    }

    private ScrollPane scrollToTheFields() throws Exception {
        fillForm("bc1-not-an-address", "0", "Wallet-Pa55!");
        layOutInOverlay();
        onFx(() -> controller.getView().sendAction().fire());
        return layOutInOverlay().content();
    }

    // The size which OverlayView gives the screen
    private WalletSendView layOutInOverlay() throws Exception {
        WalletSendView view = controller.getView();
        onFx(() -> {
            if (stage.getScene().getStylesheets().isEmpty()) {
                CssConfig.addAllCss(stage.getScene());
            }
            stage.setMinWidth(OverlayModel.WIDTH);
            stage.setMinHeight(OverlayModel.HEIGHT + 100);
            view.getRoot().setMinHeight(OverlayModel.HEIGHT - 20);
            view.getRoot().setMaxHeight(OverlayModel.HEIGHT - 20);
        });
        WaitForAsyncUtils.waitForFxEvents();
        onFx(() -> {
            stage.getScene().getRoot().applyCss();
            stage.getScene().getRoot().layout();
        });
        WaitForAsyncUtils.waitForFxEvents();
        return view;
    }

    private static double top(Node node) {
        return node.localToScene(node.getLayoutBounds()).getMinY();
    }

    private static double bottom(Node node) {
        return node.localToScene(node.getLayoutBounds()).getMaxY();
    }

    @Test
    void aRunningCheckShowsThatItRuns() {
        sendWithUnknownOutcome();

        answer(UnknownOutcomeSend.Phase.CHECKING, List.of());
        assertThat(controller.getModel().getCheckRunning().get()).isTrue();
        assertThat(isShown(controller.getView().checkProgress())).isTrue();

        answer(UnknownOutcomeSend.Phase.CHECK_FAILED, List.of());
        assertThat(isShown(controller.getView().checkProgress())).isFalse();
    }

    @Test
    void severalCandidatesAreAllShownAndKeepSendDisabled() {
        sendWithUnknownOutcome();

        answer(UnknownOutcomeSend.Phase.SEVERAL_CANDIDATES, List.of(OTHER_TX_ID, TX_ID));

        assertThat(shownTxIds()).containsExactly(OTHER_TX_ID, TX_ID);
        assertThat(controller.getModel().getSendBlocked().get()).isTrue();
        assertThat(controller.getModel().getCheckAgainText().get()).isEqualTo(Res.get("wallet.send.check.checkAgain"));
    }

    // A screen reader reads the state with the button, and tells the copy buttons apart
    @Test
    void theAccessibleTextsNameTheStateAndEachTransaction() {
        sendWithUnknownOutcome();
        answer(UnknownOutcomeSend.Phase.SEVERAL_CANDIDATES, List.of(OTHER_TX_ID, TX_ID));

        WalletSendModel model = controller.getModel();
        assertThat(controller.getView().checkAgainAction().getAccessibleHelp())
                .contains(model.getCheckHeadline().get()).contains(model.getCheckText().get());
        assertThat(controller.getView().checkTransactions().lookupAll(".button").stream().map(Node::getAccessibleText))
                .anyMatch(text -> text.contains(TX_ID)).anyMatch(text -> text.contains(OTHER_TX_ID));
    }

    @Test
    void aCheckWhichWaitsForTheSyncSaysSoAndKeepsSendDisabled() {
        sendWithUnknownOutcome();

        answer(UnknownOutcomeSend.Phase.WAITING_FOR_SYNC, List.of());

        assertThat(controller.getModel().getCheckText().get())
                .isEqualTo(Res.get("wallet.send.check.waitingForSync", "0.50000000 BTC", ADDRESS));
        assertThat(controller.getModel().getSendBlocked().get()).isTrue();
        assertThat(controller.getModel().getCheckAgainVisible().get()).isFalse();
    }

    // The overlay caches the controller and clears the form on close: the held send fills it again, without a password
    @Test
    void aReopenedScreenShowsTheUnresolvedSendWithoutAPassword() {
        sendWithUnknownOutcome();
        onFx(() -> controller.getModel().getPassword().set("Wallet-Pa55!"));
        onFx(() -> container.getChildren().clear());
        WalletSendModel model = controller.getModel();
        assertThat(model.getPassword().get()).isEmpty();

        onFx(() -> container.getChildren().setAll(controller.getView().getRoot()));

        assertThat(model.getAddress().get()).isEqualTo(ADDRESS);
        assertThat(model.getAmount().get()).isEqualTo("0.50000000");
        assertThat(model.getPassword().get()).isEmpty();
        assertThat(model.getSendBlocked().get()).isTrue();
        assertThat(model.getCheckVisible().get()).isTrue();
    }

    // The user may want to pay someone else, or nobody
    @Test
    void aReopenedScreenWithASettledSendStartsEmpty() {
        sendWithUnknownOutcome();
        answer(UnknownOutcomeSend.Phase.NOT_SENT, List.of());
        assertThat(controller.getModel().getAddress().get()).as("the open form keeps what was sent").isEqualTo(ADDRESS);
        onFx(() -> container.getChildren().clear());

        onFx(() -> container.getChildren().setAll(controller.getView().getRoot()));

        assertThat(controller.getModel().getAddress().get()).isEmpty();
        assertThat(controller.getModel().getAmount().get()).isEmpty();
        assertThat(controller.getModel().getCheckVisible().get()).isTrue();
    }

    // The button keeps its place and gets the focus back, so a keyboard user can repeat the check
    @Test
    void theCheckButtonStaysInPlaceWhileTheCheckItStartedRuns() {
        sendWithUnknownOutcome();
        answer(UnknownOutcomeSend.Phase.CHECK_FAILED, List.of());
        Button checkAgain = controller.getView().checkAgainAction();
        onFx(checkAgain::requestFocus);
        onFx(checkAgain::fire);

        answer(UnknownOutcomeSend.Phase.CHECKING, List.of());
        assertThat(isShown(checkAgain)).isTrue();
        assertThat(checkAgain.isDisabled()).isTrue();

        answer(UnknownOutcomeSend.Phase.CHECK_FAILED, List.of());
        assertThat(checkAgain.isDisabled()).isFalse();
        assertThat(stage.getScene().getFocusOwner()).isEqualTo(checkAgain);
    }

    // A check which started by itself shows no button
    @Test
    void aCheckWhichRunsByItselfShowsNoButton() {
        sendWithUnknownOutcome();
        answer(UnknownOutcomeSend.Phase.CHECK_FAILED, List.of());

        answer(UnknownOutcomeSend.Phase.CHECKING, List.of());

        assertThat(isShown(controller.getView().checkAgainAction())).isFalse();
    }

    // The user closed the screen while the wallet was checked; the answer still reaches them
    @Test
    void theAnswerOfTheCheckReachesTheUserAfterTheScreenWasClosed() throws Exception {
        sendWithUnknownOutcome();
        onFx(() -> container.getChildren().clear());

        UnknownOutcomeSend sent = held(UnknownOutcomeSend.Phase.SENT, List.of(TX_ID), Optional.empty());
        onFx(() -> unknownOutcomeSend.set(sent));

        assertThat(popupMessages()).containsExactly(message(UnknownOutcomeSend.Phase.SENT, List.of(TX_ID)));
        // Reported once: a reopened screen does not show it again and lets the user send
        verify(walletService).dismissUnknownOutcomeSend(7L);
    }

    // A failed check is not the last answer: the unlock, or "Check again", runs it again
    @Test
    void theAnswerOfARecheckReachesAClosedScreen() throws Exception {
        sendWithUnknownOutcome();
        onFx(() -> container.getChildren().clear());
        answer(UnknownOutcomeSend.Phase.CHECK_FAILED, List.of());
        assertThat(popupMessages()).containsExactly(message(UnknownOutcomeSend.Phase.CHECK_FAILED, List.of()));
        hidePopups();

        answer(UnknownOutcomeSend.Phase.CHECKING, List.of());
        answer(UnknownOutcomeSend.Phase.RECORDED, List.of(TX_ID));

        assertThat(popupMessages()).containsExactly(message(UnknownOutcomeSend.Phase.RECORDED, List.of(TX_ID)));
    }

    // Seen on the open screen, then closed: the same answer is not repeated, a new one is shown
    @Test
    void anAnswerWhichTheScreenShowedIsNotRepeatedAfterItCloses() throws Exception {
        sendWithUnknownOutcome();
        answer(UnknownOutcomeSend.Phase.CHECK_FAILED, List.of());
        onFx(() -> container.getChildren().clear());

        answer(UnknownOutcomeSend.Phase.CHECKING, List.of());
        answer(UnknownOutcomeSend.Phase.CHECK_FAILED, List.of());
        assertThat(popupMessages()).as("the automatic recheck failed as before").isEmpty();

        answer(UnknownOutcomeSend.Phase.NOT_SENT, List.of());
        assertThat(popupMessages()).containsExactly(message(UnknownOutcomeSend.Phase.NOT_SENT, List.of()));
    }

    // A failure with another reason, or with a transaction which the former one had not found, is another answer
    @Test
    void anotherFailureOfARecheckReachesAClosedScreen() throws Exception {
        sendWithUnknownOutcome();
        UnknownOutcomeSend timedOut = held(UnknownOutcomeSend.Phase.CHECK_FAILED, List.of(),
                Optional.of(new WalletException(WalletException.Reason.CALL_TIMED_OUT, "deadline", Optional.empty(), null)));
        onFx(() -> unknownOutcomeSend.set(timedOut));
        onFx(() -> container.getChildren().clear());

        UnknownOutcomeSend refused = held(UnknownOutcomeSend.Phase.CHECK_FAILED, List.of(TX_ID),
                Optional.of(new WalletException(WalletException.Reason.DAEMON_ERROR, "internal",
                        Optional.of("a reason of the daemon"), null)));
        onFx(() -> unknownOutcomeSend.set(refused));

        assertThat(popupMessages()).containsExactly(WalletSendCheckTexts.message(refused));
    }

    // The popup does not block the app, so it can be used after the check went on by itself
    @Test
    void theActionOfAnOutdatedPopupChangesNothing() throws Exception {
        sendWithUnknownOutcome();
        onFx(() -> container.getChildren().clear());
        answer(UnknownOutcomeSend.Phase.RECORDED, List.of(TX_ID));
        Button rebroadcast = findRebroadcastButton().orElseThrow();
        hidePopups();
        answer(UnknownOutcomeSend.Phase.NO_LONGER_TRACKED, List.of(TX_ID));
        hidePopups();
        onFx(() -> container.getChildren().setAll(controller.getView().getRoot()));

        onFx(() -> rebroadcast.getOnAction().handle(null));

        verify(walletService, never()).checkUnknownOutcomeSendAgain();
        assertThat(controller.getModel().getCheckAgainRunning().get()).isFalse();
        onFx(() -> container.getChildren().clear());
        assertThat(popupMessages()).as("the user has seen the answer").isEmpty();
    }

    // The popup which names the action offers it, and the answer of a check which the user asked for is always shown
    @Test
    void thePopupOfABlockedAnswerOffersItsActionOnAClosedScreen() throws Exception {
        sendWithUnknownOutcome();
        onFx(() -> container.getChildren().clear());
        answer(UnknownOutcomeSend.Phase.RECORDED, List.of(TX_ID));
        Button rebroadcast = findRebroadcastButton().orElseThrow();
        hidePopups();

        onFx(() -> rebroadcast.getOnAction().handle(null));
        answer(UnknownOutcomeSend.Phase.CHECKING, List.of(TX_ID));
        answer(UnknownOutcomeSend.Phase.RECORDED, List.of(TX_ID));

        verify(walletService).checkUnknownOutcomeSendAgain();
        assertThat(popupMessages()).containsExactly(message(UnknownOutcomeSend.Phase.RECORDED, List.of(TX_ID)));
    }

    // A change which the observer queued before the screen closed must not fill the closed screen
    @Test
    void aChangeWhichRunsAfterTheScreenClosedLeavesItEmpty() throws Exception {
        sendWithUnknownOutcome();
        CountDownLatch queued = new CountDownLatch(1);
        WaitForAsyncUtils.asyncFx(() -> {
            Thread daemonThread = new Thread(() -> {
                unknownOutcomeSend.set(held(UnknownOutcomeSend.Phase.SENT, List.of(TX_ID), Optional.empty()));
                queued.countDown();
            });
            daemonThread.start();
            assertThat(queued.await(10, TimeUnit.SECONDS)).isTrue();
            container.getChildren().clear();
            return null;
        }).get(10, TimeUnit.SECONDS);
        WaitForAsyncUtils.waitForFxEvents();

        assertThat(controller.getModel().getSentTxIds()).isEmpty();
        assertThat(controller.getModel().getAddress().get()).isEmpty();
        assertThat(popupMessages()).as("the answer reaches the user").hasSize(1);
    }

    @Test
    void theBroadcastWhichCanPayTwiceIsNotTheDefaultOfItsPopup() throws Exception {
        sendWithUnknownOutcome();
        onFx(() -> container.getChildren().clear());

        answer(UnknownOutcomeSend.Phase.RECORDED, List.of(TX_ID));
        assertThat(findRebroadcastButton().orElseThrow().isDefaultButton()).isTrue();
        hidePopups();
        UnknownOutcomeSend withOther = heldWithOther(UnknownOutcomeSend.Phase.RECORDED);
        onFx(() -> unknownOutcomeSend.set(withOther));
        assertThat(findRebroadcastButton().orElseThrow().isDefaultButton()).isFalse();
    }

    // A settled send stays held after its popup, as the next send needs its confirmation
    @Test
    void aSettledAnswerAfterTheScreenWasClosedKeepsTheSendForItsConfirmation() throws Exception {
        sendWithUnknownOutcome();
        onFx(() -> container.getChildren().clear());

        answer(UnknownOutcomeSend.Phase.NO_LONGER_TRACKED, List.of(TX_ID));

        assertThat(popupMessages()).hasSize(1);
        verify(walletService, never()).dismissUnknownOutcomeSend(anyLong());
    }

    // A send which the screen closed on is reported as an unknown outcome at once, and later by the answer
    @Test
    void anUnknownOutcomeAfterTheScreenWasClosedIsReportedAsAPopup() throws Exception {
        fillForm(ADDRESS, "0.5", "Wallet-Pa55!");
        onFx(() -> controller.onSend());
        onFx(() -> container.getChildren().clear());
        WalletException unknown = new WalletException(WalletException.Reason.DAEMON_UNAVAILABLE, "down", Optional.empty(),
                null);

        onFx(() -> {
            unknownOutcomeSend.set(held(UnknownOutcomeSend.Phase.CHECKING));
            sendResult.completeExceptionally(unknown);
        });

        assertThat(popupMessages()).containsExactly(
                WalletSendErrors.toSendFailureMessage(unknown, false));
    }

    // A resolved send which the screen showed is dismissed on close; a blocking one stays
    @Test
    void closingTheScreenDismissesAResolvedSendOnly() {
        sendWithUnknownOutcome();
        onFx(() -> container.getChildren().clear());
        verify(walletService, never()).dismissUnknownOutcomeSend(anyLong());
        onFx(() -> container.getChildren().setAll(controller.getView().getRoot()));
        answer(UnknownOutcomeSend.Phase.SENT, List.of(TX_ID));

        onFx(() -> container.getChildren().clear());

        verify(walletService).dismissUnknownOutcomeSend(7L);
    }

    private static final WalletException RECORDED = new WalletException(WalletException.Reason.BROADCAST_FAILED,
            "broadcast failed", Optional.empty(), null, Optional.of(TX_ID));

    private static final WalletException UNKNOWN_OUTCOME = new WalletException(
            WalletException.Reason.DAEMON_UNAVAILABLE, "down", Optional.empty(), null);

    private void sendWithUnknownOutcome() {
        sendWithUnknownOutcomeKeepingItsPopup();
        hidePopups();
    }

    // Closed as by the user: a popup of which only the window is hidden stays registered, with the screen it belongs to
    private static void hidePopups() {
        onFx(() -> popups().forEach(popup ->
                popup.fireEvent(new WindowEvent(popup, WindowEvent.WINDOW_CLOSE_REQUEST))));
        try {
            WaitForAsyncUtils.waitFor(10, TimeUnit.SECONDS,
                    () -> WaitForAsyncUtils.waitForAsyncFx(10_000, () -> popups().isEmpty()));
        } catch (TimeoutException e) {
            throw new AssertionError("A popup stays open after its close request", e);
        }
    }

    private static List<Window> popups() {
        return List.copyOf(Window.getWindows()).stream()
                .filter(window -> window.getScene() != null
                        && !window.getScene().getRoot().lookupAll(".overlay-message").isEmpty())
                .toList();
    }

    private void sendWithUnknownOutcomeKeepingItsPopup() {
        fillForm(ADDRESS, "0.5", "Wallet-Pa55!");
        onFx(() -> controller.onSend());
        // WalletService holds the send before the future fails
        onFx(() -> {
            unknownOutcomeSend.set(held(UnknownOutcomeSend.Phase.CHECKING));
            sendResult.completeExceptionally(UNKNOWN_OUTCOME);
        });
    }

    private void answer(UnknownOutcomeSend.Phase phase, List<String> candidates) {
        UnknownOutcomeSend answered = held(phase, candidates, Optional.empty());
        onFx(() -> unknownOutcomeSend.set(answered));
    }

    private static String message(UnknownOutcomeSend.Phase phase, List<String> candidates) {
        return WalletSendCheckTexts.message(held(phase, candidates, Optional.empty()));
    }

    // The question of a send which names no other settled send; the confirmation carries its last id
    private static SendQuestion question(UnknownOutcomeSend toConfirm) {
        return new SendQuestion(toConfirm, List.of(), LAST_SEND_ID_OF_QUESTION);
    }

    private static UnknownOutcomeSend held(UnknownOutcomeSend.Phase phase) {
        return held(phase, List.of(), Optional.empty());
    }

    private static UnknownOutcomeSend held(UnknownOutcomeSend.Phase phase, List<String> candidates,
                                           Optional<Throwable> failure) {
        return new UnknownOutcomeSend(7, ADDRESS, 50_000_000L, 0, Set.of(), Optional.empty(), phase, candidates,
                Set.copyOf(candidates), failure);
    }

    private List<String> shownTxIds() {
        return txIds(controller.getView().checkTransactions());
    }

    private static List<String> txIds(Node box) {
        return box.lookupAll(".bisq-text-1").stream()
                .map(node -> ((Label) node).getText())
                .toList();
    }

    private static boolean isShown(Node node) {
        for (Node current = node; current != null; current = current.getParent()) {
            if (!current.isVisible()) {
                return false;
            }
        }
        return true;
    }

    private static Optional<Button> findButton(String text) throws Exception {
        return WaitForAsyncUtils.asyncFx(() -> Window.getWindows().stream()
                .map(Window::getScene)
                .filter(Objects::nonNull)
                .flatMap(scene -> scene.getRoot().lookupAll(".button").stream())
                .filter(Button.class::isInstance)
                .map(Button.class::cast)
                .filter(button -> text.equals(button.getText()) && button.isVisible())
                .findFirst()).get(10, TimeUnit.SECONDS);
    }

    @Test
    void invalidInputNeverReachesTheDaemon() {
        fillForm("bc1-not-an-address", "0.5", "Wallet-Pa55!");
        onFx(() -> controller.onSend());

        fillForm(ADDRESS, "0", "Wallet-Pa55!");
        onFx(() -> controller.onSend());

        fillForm("bitcoin:" + ADDRESS + "?req-pop=abc", "0.5", "Wallet-Pa55!");
        onFx(() -> controller.onSend());

        verify(walletService, never()).sendToAddress(any(), any(), anyLong());
        assertThat(controller.getModel().getSendInProgress().get()).isFalse();
    }

    private void fillForm(String address, String amount, String password) {
        onFx(() -> {
            controller.getModel().getAddress().set(address);
            controller.getModel().getAmount().set(amount);
            controller.getModel().getPassword().set(password);
        });
    }

    private static void onFx(Runnable task) {
        JavaFxToolkitExtension.runOnFxThread(task);
    }
}

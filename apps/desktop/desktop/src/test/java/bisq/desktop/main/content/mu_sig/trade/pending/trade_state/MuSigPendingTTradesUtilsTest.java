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

package bisq.desktop.main.content.mu_sig.trade.pending.trade_state;

import bisq.common.observable.Observable;
import bisq.desktop.common.Transitions;
import bisq.desktop.components.overlay.Overlay;
import bisq.desktop.main.content.mu_sig.MuSigDesktopTestTrades;
import bisq.desktop.testutil.JavaFxToolkitExtension;
import bisq.desktop.testutil.ViewSnapshots;
import bisq.i18n.Res;
import bisq.settings.SettingsService;
import bisq.trade.TradeRestrictedException;
import bisq.trade.mu_sig.MuSigArbitrationRequestFailedException;
import bisq.trade.mu_sig.MuSigCustomPayoutSignaturePendingException;
import bisq.trade.mu_sig.MuSigDaemonTradeStatus;
import bisq.trade.mu_sig.MuSigTrade;
import bisq.trade.mu_sig.MuSigTradeService;
import bisq.trade.mu_sig.protocol.MuSigTradeState;
import javafx.collections.FXCollections;
import javafx.collections.ObservableSet;
import javafx.scene.Scene;
import javafx.scene.control.Button;
import javafx.scene.control.Labeled;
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

import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

// The confirmation of the close says what stays on this device (closed-trades.md rules 13 and 13a), and a failed
// export says what to do instead of showing the exception
@ExtendWith(JavaFxToolkitExtension.class)
@ResourceLock(value = "Transitions.settingsService", mode = ResourceAccessMode.READ_WRITE)
class MuSigPendingTTradesUtilsTest {
    private Stage stage;

    @BeforeEach
    void setUp() throws Exception {
        Res.setAndApplyLanguageTag("en");
        SettingsService settingsService = mock(SettingsService.class);
        when(settingsService.getUseAnimations()).thenReturn(new Observable<>(false));
        Transitions.setSettingsService(settingsService);
        Overlay.settingsService = settingsService;
        WaitForAsyncUtils.asyncFx(() -> {
            StackPane owner = new StackPane();
            stage = new Stage();
            stage.setScene(new Scene(owner, 1024, 702));
            stage.show();
            Overlay.primaryStageOwner = owner;
        }).get(10, TimeUnit.SECONDS);
        WaitForAsyncUtils.waitForFxEvents();
    }

    @AfterEach
    void tearDown() throws Exception {
        WaitForAsyncUtils.asyncFx(() -> {
            List.copyOf(Window.getWindows()).forEach(Window::hide);
            stage.close();
        }).get(10, TimeUnit.SECONDS);
        WaitForAsyncUtils.waitForFxEvents();
        Overlay.primaryStageOwner = null;
        Overlay.settingsService = null;
        Transitions.setSettingsService(null);
    }

    // A cooperative closure can still change from the chain (warning-path.md rule 11), so its confirmation says so;
    // the history keeps no key or account data either way
    @Test
    void theCloseOfACompletedTradeSaysThatTheHistoryKeepsNoKeyOrAccountData() {
        MuSigTrade trade = MuSigDesktopTestTrades.takersTrade("offer-completed");
        trade.markDepositSigningStarted(MuSigDesktopTestTrades.TAKE_OFFER_DATE);

        for (MuSigTradeState state : new MuSigTradeState[]{MuSigTradeState.SELLER_CLOSED_TRADE,
                MuSigTradeState.BUYER_FORCE_CLOSED_TRADE, MuSigTradeState.CUSTOM_PAYOUT_CLOSED_TRADE}) {
            assertThat(MuSigPendingTTradesUtils.closeTradeInfo(inState(trade, state))).as(state.name())
                    .isEqualTo(Res.get("muSig.trade.closeTrade.info.mayChange"))
                    .contains("can still change", "Warning transaction", "does not keep the key and signature data")
                    .doesNotContain("30 days");
        }
        // A closure which musigd cannot replace any more has the plain text
        assertThat(MuSigPendingTTradesUtils.closeTradeInfo(inState(trade, MuSigTradeState.OWN_CLAIM_CLOSED_TRADE)))
                .isEqualTo(Res.get("muSig.trade.closeTrade.info"));
    }

    // musigd reports that no Warning Tx of the trade can confirm any more, so the closure can no longer change and the
    // confirmation has the plain text. A status without that report keeps the text which says that it can change
    @Test
    void theCloseOfATradeWhoseWarningObligationsEndedHasThePlainText() {
        MuSigTrade trade = MuSigDesktopTestTrades.takersTrade("offer-obligations-ended");
        trade.markDepositSigningStarted(MuSigDesktopTestTrades.TAKE_OFFER_DATE);
        MuSigTrade closed = inState(trade, MuSigTradeState.SELLER_CLOSED_TRADE);

        closed.setDaemonTradeStatus(cooperativeClose(true));
        assertThat(MuSigPendingTTradesUtils.closeTradeInfo(closed)).isEqualTo(Res.get("muSig.trade.closeTrade.info"));

        closed.setDaemonTradeStatus(cooperativeClose(false));
        assertThat(MuSigPendingTTradesUtils.closeTradeInfo(closed))
                .isEqualTo(Res.get("muSig.trade.closeTrade.info.mayChange"));
    }

    private static MuSigDaemonTradeStatus cooperativeClose(boolean warningObligationsEnded) {
        return new MuSigDaemonTradeStatus(MuSigDaemonTradeStatus.Status.LIVE, "TradeClosed:Cooperative",
                Optional.empty(), 1, 0, MuSigDaemonTradeStatus.DepositTimeout.NONE, 0, Optional.empty(),
                warningObligationsEnded);
    }

    // The archive confirmation waits for the new read of the closure, so that a closure which musigd replaced is the
    // one which the confirmation names and the history stores
    @Test
    void theArchiveConfirmationWaitsForTheReadOfTheClosure() {
        MuSigTrade trade = MuSigDesktopTestTrades.takersTrade("offer-reread");
        trade.markDepositSigningStarted(MuSigDesktopTestTrades.TAKE_OFFER_DATE);
        MuSigTrade closed = inState(trade, MuSigTradeState.SELLER_CLOSED_TRADE);
        MuSigTradeService tradeService = mock(MuSigTradeService.class);
        CompletableFuture<Void> read = new CompletableFuture<>();
        when(tradeService.rereadClosureOfClosedTrade(closed)).thenReturn(read);
        AtomicInteger archived = new AtomicInteger();
        ObservableSet<String> tradeIdsOfClosureReads = FXCollections.observableSet();

        onFx(() -> MuSigPendingTTradesUtils.readClosureAndConfirmClose(closed, tradeService, tradeIdsOfClosureReads,
                archived::incrementAndGet));
        // A second click during the wait neither reads again nor stacks a second confirmation
        onFx(() -> MuSigPendingTTradesUtils.readClosureAndConfirmClose(closed, tradeService, tradeIdsOfClosureReads,
                archived::incrementAndGet));
        assertThat(popupTexts()).isEmpty();
        verify(tradeService, times(1)).rereadClosureOfClosedTrade(closed);
        assertThat(tradeIdsOfClosureReads).containsExactly(closed.getId());

        doReturn(Optional.of(MuSigTradeState.PEERS_REDIRECT_CLOSED_TRADE)).when(closed).findWarningPathClosure();
        read.complete(null);
        onFx(() -> {
        });

        assertThat(popupTexts()).anyMatch(text -> text.contains("Redirect transaction"));
        // The headline names the trade, as the user can select another trade during the wait
        assertThat(popupTexts()).contains(Res.get("muSig.trade.closeTrade.headline", closed.getShortId()));
        assertThat(tradeIdsOfClosureReads).isEmpty();
        assertThat(Window.getWindows().stream().filter(window -> window != stage && window.isShowing())).hasSize(1);
        onFx(() -> popupButton(Res.get("muSig.trade.closeTrade.info.actionButton")).fire());
        assertThat(archived).hasValue(1);
    }

    @Test
    void theCloseOfAFailedTradeWithoutTheMarkerSaysThatTheHistoryKeepsNoKeyOrAccountData() {
        MuSigTrade trade = MuSigDesktopTestTrades.takersTrade("offer-failed-early");

        assertThat(MuSigPendingTTradesUtils.closeTradeInfo(inState(trade, MuSigTradeState.FAILED)))
                .isEqualTo(Res.get("muSig.trade.closeTrade.info"));
    }

    @Test
    void theCloseOfAFailedTradeWithTheMarkerSaysThatItsDataStaysAsEvidence() {
        MuSigTrade trade = MuSigDesktopTestTrades.takersTrade("offer-failed-committed");
        trade.markDepositSigningStarted(MuSigDesktopTestTrades.TAKE_OFFER_DATE);

        assertThat(MuSigPendingTTradesUtils.closeTradeInfo(inState(trade, MuSigTradeState.FAILED)))
                .isEqualTo(Res.get("muSig.trade.closeTrade.info.disputeEvidence"))
                .contains("stays on this device");
    }

    // The Redirect Tx sent the funds to the Burningman receivers, so the trade is the evidence of a support case
    // (closed-trades.md rule 13a), also when the closure replaced the trade's own closure (bisq-musig ADR-0004 D6)
    @Test
    void theCloseOfARedirectedTradeSaysThatItsDataStaysAndNoReturnPathExistsYet() {
        MuSigTrade trade = MuSigDesktopTestTrades.takersTrade("offer-redirected");
        trade.markDepositSigningStarted(MuSigDesktopTestTrades.TAKE_OFFER_DATE);

        for (MuSigTradeState state : new MuSigTradeState[]{MuSigTradeState.OWN_REDIRECT_CLOSED_TRADE,
                MuSigTradeState.PEERS_REDIRECT_CLOSED_TRADE}) {
            assertThat(MuSigPendingTTradesUtils.closeTradeInfo(inState(trade, state))).as(state.name())
                    .isEqualTo(Res.get("muSig.trade.closeTrade.info.redirected"))
                    .contains("not available in this version")
                    .doesNotContain("without a payout");
        }
        MuSigTrade replaced = inState(trade, MuSigTradeState.SELLER_CLOSED_TRADE);
        doReturn(Optional.of(MuSigTradeState.PEERS_REDIRECT_CLOSED_TRADE)).when(replaced).findWarningPathClosure();
        assertThat(MuSigPendingTTradesUtils.closeTradeInfo(replaced))
                .isEqualTo(Res.get("muSig.trade.closeTrade.info.redirected"));
    }

    // A daemon which takes the call but does not answer does not hold the confirmation: it shows the stored closure
    // once the wait ends
    @Test
    void theArchiveConfirmationDoesNotWaitLongerThanTheBoundForTheRead() throws Exception {
        MuSigTrade trade = MuSigDesktopTestTrades.takersTrade("offer-reread-slow");
        trade.markDepositSigningStarted(MuSigDesktopTestTrades.TAKE_OFFER_DATE);
        MuSigTrade closed = inState(trade, MuSigTradeState.SELLER_CLOSED_TRADE);
        MuSigTradeService tradeService = mock(MuSigTradeService.class);
        CompletableFuture<Void> read = new CompletableFuture<>();
        when(tradeService.rereadClosureOfClosedTrade(closed)).thenReturn(read);

        ObservableSet<String> tradeIdsOfClosureReads = FXCollections.observableSet();

        onFx(() -> MuSigPendingTTradesUtils.readClosureAndConfirmClose(closed, tradeService, tradeIdsOfClosureReads,
                () -> {
                }, Duration.ofMillis(50)));
        WaitForAsyncUtils.waitFor(5, TimeUnit.SECONDS, () -> !popupTexts().isEmpty());

        assertThat(popupTexts()).anyMatch(text -> text.contains("can still change"));
        assertThat(read).isNotDone();
        // The archive button is enabled again although the read still runs
        assertThat(tradeIdsOfClosureReads).isEmpty();
        assertThat(MuSigPendingTTradesUtils.CLOSURE_READ_WAIT).isEqualTo(Duration.ofSeconds(5));
    }

    // The peer took the funds with the Claim Tx, so the trade is the evidence of a support case of the user
    // (closed-trades.md rule 13a)
    @Test
    void theCloseOfATradeWhichThePeerClaimedSaysThatItsDataStaysAsEvidence() {
        MuSigTrade trade = MuSigDesktopTestTrades.takersTrade("offer-claimed");
        trade.markDepositSigningStarted(MuSigDesktopTestTrades.TAKE_OFFER_DATE);

        assertThat(MuSigPendingTTradesUtils.closeTradeInfo(inState(trade, MuSigTradeState.PEERS_CLAIM_CLOSED_TRADE)))
                .isEqualTo(Res.get("muSig.trade.closeTrade.info.claimedByThePeer"))
                .contains("Claim transaction", "stays on this device", "support")
                .doesNotContain("failed");
    }

    // Only the archive button runs the close
    @Test
    void theCloseConfirmationClosesTheTradeOnlyOnArchive() {
        MuSigTrade trade = inState(MuSigDesktopTestTrades.takersTrade("offer-popup"),
                MuSigTradeState.SELLER_CLOSED_TRADE);
        AtomicInteger archived = new AtomicInteger();

        onFx(() -> MuSigPendingTTradesUtils.closeTradeConfirmation(trade, archived::incrementAndGet).show());
        onFx(() -> ViewSnapshots.writePopupIfRequested(popupButton(Res.get("action.cancel")).getScene(),
                "mu-sig-close-trade-popup"));
        assertThat(popupTexts()).anyMatch(text -> text.contains("does not keep the key and signature data"));
        onFx(() -> popupButton(Res.get("action.cancel")).fire());
        assertThat(archived).hasValue(0);

        onFx(() -> MuSigPendingTTradesUtils.closeTradeConfirmation(trade, archived::incrementAndGet).show());
        onFx(() -> popupButton(Res.get("muSig.trade.closeTrade.info.actionButton")).fire());
        assertThat(archived).hasValue(1);
    }

    @Test
    void theCloseConfirmationOfDisputeEvidenceShowsTheEvidenceText() {
        MuSigTrade trade = MuSigDesktopTestTrades.takersTrade("offer-popup-evidence");
        trade.markDepositSigningStarted(MuSigDesktopTestTrades.TAKE_OFFER_DATE);
        MuSigTrade failed = inState(trade, MuSigTradeState.FAILED);

        onFx(() -> MuSigPendingTTradesUtils.closeTradeConfirmation(failed, () -> {
        }).show());
        onFx(() -> ViewSnapshots.writePopupIfRequested(popupButton(Res.get("action.cancel")).getScene(),
                "mu-sig-close-trade-evidence-popup"));

        assertThat(popupTexts()).anyMatch(text -> text.contains("stays on this device"));
    }

    // The rejection is final and opens arbitration; only the confirmation's action rejects
    @Test
    void theRejectionRunsOnlyWithTheConfirmation() {
        AtomicInteger rejected = new AtomicInteger();

        onFx(() -> MuSigPendingTTradesUtils.rejectConfirmation(true, rejected::incrementAndGet).show());
        onFx(() -> ViewSnapshots.writePopupIfRequested(popupButton(Res.get("action.cancel")).getScene(),
                "mu-sig-reject-and-arbitration-popup"));
        assertThat(popupTexts()).anyMatch(text -> text.contains("final")).anyMatch(text -> text.contains("arbitration"));
        onFx(() -> popupButton(Res.get("action.cancel")).fire());
        assertThat(rejected).hasValue(0);

        onFx(() -> MuSigPendingTTradesUtils.rejectConfirmation(true, rejected::incrementAndGet).show());
        onFx(() -> popupButton(Res.get("muSig.arbitration.request.confirm.openArbitration")).fire());
        assertThat(rejected).hasValue(1);
    }

    // Without an arbitrator the rejection is final as well, so it is confirmed too
    @Test
    void theRejectionWithoutArbitratorIsConfirmedToo() {
        AtomicInteger rejected = new AtomicInteger();

        onFx(() -> MuSigPendingTTradesUtils.rejectConfirmation(false, rejected::incrementAndGet).show());
        onFx(() -> ViewSnapshots.writePopupIfRequested(popupButton(Res.get("action.cancel")).getScene(),
                "mu-sig-reject-without-arbitrator-popup"));
        assertThat(popupTexts()).anyMatch(text -> text.contains("No arbitrator"));
        onFx(() -> popupButton(Res.get("muSig.mediation.result.reject")).fire());
        assertThat(rejected).hasValue(1);
    }

    // musigd may hold the user's signature which the wallet records first: the rejection is refused with the reason
    @Test
    void aRejectionWhileTheSignatureIsRecordedShowsWhy() {
        AtomicInteger rejected = new AtomicInteger();

        onFx(() -> MuSigPendingTTradesUtils.reject(() -> {
            throw new MuSigCustomPayoutSignaturePendingException("pending");
        }, rejected::incrementAndGet));
        onFx(() -> ViewSnapshots.writePopupIfRequested(popupButton(Res.get("action.close")).getScene(),
                "mu-sig-reject-signature-pending-popup"));
        assertThat(popupTexts()).contains(Res.get("muSig.mediation.result.reject.signaturePending"));
        assertThat(rejected).hasValue(0);
        onFx(() -> popupButton(Res.get("action.close")).fire());

        onFx(() -> MuSigPendingTTradesUtils.reject(() -> CompletableFuture.completedFuture(true),
                rejected::incrementAndGet));
        WaitForAsyncUtils.waitForFxEvents();
        assertThat(rejected).hasValue(1);
    }

    // A rejection which waits for the signature under a trading restriction names the restriction, as only its end
    // lets the wallet check or record the signature
    @Test
    void aRejectionRefusedUnderARestrictionNamesTheRestriction() {
        AtomicInteger rejected = new AtomicInteger();

        onFx(() -> MuSigPendingTTradesUtils.reject(() -> {
            throw TradeRestrictedException.haltTrading();
        }, rejected::incrementAndGet));
        onFx(() -> ViewSnapshots.writePopupIfRequested(popupButton(Res.get("action.close")).getScene(),
                "mu-sig-reject-restricted-popup"));

        assertThat(popupTexts()).contains(Res.get("trade.error.tradingHalted"))
                .doesNotContain(Res.get("muSig.mediation.result.reject.failed"));
        assertThat(rejected).hasValue(0);
    }

    // The rejection handler checks again under the trade's monitor. Its refusal is shown, and what follows a stored
    // rejection (the popup that no arbitrator is available) does not run
    @Test
    void aRejectionWhichTheHandlerRefusedShowsWhy() {
        AtomicInteger rejected = new AtomicInteger();

        onFx(() -> MuSigPendingTTradesUtils.reject(() -> CompletableFuture.completedFuture(false),
                rejected::incrementAndGet));
        WaitForAsyncUtils.waitForFxEvents();
        onFx(() -> ViewSnapshots.writePopupIfRequested(popupButton(Res.get("action.close")).getScene(),
                "mu-sig-reject-refused-popup"));

        assertThat(popupTexts()).contains(Res.get("muSig.mediation.result.reject.refused"));
        assertThat(rejected).hasValue(0);
    }

    // A stored rejection whose arbitration request failed is final, so the text says that it is rejected and
    // that the request failed, not that the rejection failed; a rejection which did not start says that it failed
    @Test
    void aStoredRejectionWhoseArbitrationRequestFailedSaysSo() {
        AtomicInteger rejected = new AtomicInteger();

        onFx(() -> MuSigPendingTTradesUtils.reject(() -> CompletableFuture.failedFuture(
                new MuSigArbitrationRequestFailedException("request failed", new IllegalStateException())),
                rejected::incrementAndGet));
        WaitForAsyncUtils.waitForFxEvents();
        onFx(() -> ViewSnapshots.writePopupIfRequested(popupButton(Res.get("action.close")).getScene(),
                "mu-sig-reject-arbitration-request-failed-popup"));
        assertThat(popupTexts()).contains(Res.get("muSig.mediation.result.reject.arbitrationRequestFailed"))
                .doesNotContain(Res.get("muSig.mediation.result.reject.failed"));
        assertThat(rejected).hasValue(0);
        onFx(() -> popupButton(Res.get("action.close")).fire());

        onFx(() -> MuSigPendingTTradesUtils.reject(() -> {
            throw new RejectedExecutionException("shut down");
        }, rejected::incrementAndGet));
        assertThat(popupTexts()).contains(Res.get("muSig.mediation.result.reject.failed"));
        assertThat(rejected).hasValue(0);
    }

    // A failed export shows one of these texts instead of the exception, which only the log file keeps
    @Test
    void theExportFailuresShowATextWithoutTheCause() {
        Path file = Path.of("/home/user/MuSig-trade-1a2b3c4d.csv");

        onFx(() -> MuSigPendingTTradesUtils.exportWriteFailedWarning(file).show());
        onFx(() -> ViewSnapshots.writePopupIfRequested(popupButton(Res.get("action.close")).getScene(),
                "mu-sig-export-write-failed-popup"));
        assertThat(popupTexts()).anyMatch(text -> text.contains(file.toString()));
        onFx(() -> popupButton(Res.get("action.close")).fire());

        onFx(() -> MuSigPendingTTradesUtils.exportFailedWarning().show());
        onFx(() -> ViewSnapshots.writePopupIfRequested(popupButton(Res.get("action.close")).getScene(),
                "mu-sig-export-failed-popup"));
        assertThat(popupTexts()).contains(Res.get("muSig.trade.pending.exportTrade.failed"));
    }

    // The protocol drives the state of a trade; the test trade reports the state which the case needs
    private static MuSigTrade inState(MuSigTrade trade, MuSigTradeState state) {
        MuSigTrade inState = spy(trade);
        doReturn(state).when(inState).getTradeState();
        return inState;
    }

    private Button popupButton(String text) {
        return Window.getWindows().stream()
                .filter(window -> window != stage && window.isShowing() && window.getScene() != null)
                .flatMap(window -> window.getScene().getRoot().lookupAll(".button").stream())
                .filter(node -> node instanceof Button button && text.equals(button.getText()))
                .map(Button.class::cast)
                .findFirst()
                .orElseThrow();
    }

    private List<String> popupTexts() {
        return Window.getWindows().stream()
                .filter(window -> window != stage && window.isShowing() && window.getScene() != null)
                .flatMap(window -> window.getScene().getRoot().lookupAll(".label").stream())
                .filter(Labeled.class::isInstance)
                .map(node -> ((Labeled) node).getText())
                .filter(Objects::nonNull)
                .toList();
    }

    private static void onFx(Runnable task) {
        JavaFxToolkitExtension.runOnFxThread(task);
        WaitForAsyncUtils.waitForFxEvents();
    }
}

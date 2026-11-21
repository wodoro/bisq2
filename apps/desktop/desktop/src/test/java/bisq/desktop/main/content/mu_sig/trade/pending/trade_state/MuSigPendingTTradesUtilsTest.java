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
import bisq.trade.mu_sig.MuSigCustomPayoutSignaturePendingException;
import bisq.trade.mu_sig.MuSigTrade;
import bisq.trade.mu_sig.protocol.MuSigTradeState;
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
import java.util.List;
import java.util.Objects;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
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

    @Test
    void theCloseOfACompletedTradeSaysThatTheHistoryKeepsNoKeyOrAccountData() {
        MuSigTrade trade = MuSigDesktopTestTrades.takersTrade("offer-completed");
        trade.markDepositSigningStarted(MuSigDesktopTestTrades.TAKE_OFFER_DATE);

        assertThat(MuSigPendingTTradesUtils.closeTradeInfo(inState(trade, MuSigTradeState.SELLER_CLOSED_TRADE)))
                .isEqualTo(Res.get("muSig.trade.closeTrade.info"))
                .contains("does not keep the key and signature data")
                .doesNotContain("30 days");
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
        boolean[] result = new boolean[2];

        onFx(() -> result[0] = MuSigPendingTTradesUtils.rejectUnlessSignaturePending(() -> {
            throw new MuSigCustomPayoutSignaturePendingException("pending");
        }));
        onFx(() -> ViewSnapshots.writePopupIfRequested(popupButton(Res.get("action.close")).getScene(),
                "mu-sig-reject-signature-pending-popup"));
        assertThat(result[0]).isFalse();
        assertThat(popupTexts()).contains(Res.get("muSig.mediation.result.reject.signaturePending"));
        onFx(() -> popupButton(Res.get("action.close")).fire());

        onFx(() -> result[1] = MuSigPendingTTradesUtils.rejectUnlessSignaturePending(rejected::incrementAndGet));
        assertThat(result[1]).isTrue();
        assertThat(rejected).hasValue(1);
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

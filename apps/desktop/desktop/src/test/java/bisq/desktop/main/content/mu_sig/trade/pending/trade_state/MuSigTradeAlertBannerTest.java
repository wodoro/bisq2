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

import bisq.common.mu_sig.MusigdReserveShortfall;
import bisq.common.observable.Observable;
import bisq.desktop.common.Transitions;
import bisq.desktop.components.overlay.Overlay;
import bisq.desktop.components.overlay.Popup;
import bisq.desktop.testutil.JavaFxToolkitExtension;
import bisq.desktop.testutil.ViewSnapshots;
import bisq.i18n.Res;
import bisq.settings.SettingsService;
import bisq.trade.mu_sig.MuSigTradeAlert;
import javafx.scene.Node;
import javafx.scene.Parent;
import javafx.scene.Scene;
import javafx.scene.control.Labeled;
import javafx.scene.layout.HBox;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import javafx.stage.Stage;
import javafx.stage.Window;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.parallel.ResourceAccessMode;
import org.junit.jupiter.api.parallel.ResourceLock;
import org.testfx.util.WaitForAsyncUtils;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

// The trade alert banner (WP-12), the wallet-syncing banner (BI-24) and the reorg popup of the payment step, shown as
// the app shows them. An open trade with these states needs a running musigd, which the UI harness has not; the PNGs
// are written only with BISQ_VIEW_SNAPSHOT_DIR.
@ExtendWith(JavaFxToolkitExtension.class)
@ResourceLock(value = "Transitions.settingsService", mode = ResourceAccessMode.READ_WRITE)
class MuSigTradeAlertBannerTest {
    private Stage ownerStage;

    @BeforeEach
    void setUp() throws Exception {
        SettingsService settingsService = mock(SettingsService.class);
        when(settingsService.getUseAnimations()).thenReturn(new Observable<>(false));
        Transitions.setSettingsService(settingsService);
        Overlay.settingsService = settingsService;
        WaitForAsyncUtils.asyncFx(() -> {
            StackPane owner = new StackPane();
            ownerStage = new Stage();
            ownerStage.setScene(new Scene(owner));
            ownerStage.show();
            Overlay.primaryStageOwner = owner;
        }).get(10, TimeUnit.SECONDS);
        WaitForAsyncUtils.waitForFxEvents();
    }

    @AfterEach
    void tearDown() throws Exception {
        WaitForAsyncUtils.asyncFx(() -> List.copyOf(Window.getWindows()).forEach(Window::hide))
                .get(10, TimeUnit.SECONDS);
        WaitForAsyncUtils.waitForFxEvents();
        Overlay.primaryStageOwner = null;
        Overlay.settingsService = null;
        Transitions.setSettingsService(null);
    }

    @Test
    void theBannerShowsTheTradeAlert() {
        assertBannerShows(Res.get(MuSigTradeStateController.alertTextKey(MuSigTradeAlert.DEPOSIT_REORGED)),
                "mu-sig-trade-alert-banner-deposit-reorged");
    }

    // The harness capture of WP-15c (macOS) showed the warning icon of the alert banner cut to an ellipsis next to a
    // text of two lines: the box shrinks a child down to its minimum width, and the minimum width of a label is the
    // width of the ellipsis, which is below the width of the icon. The test stage does not shrink the icon, so the
    // invariant is checked on the minimum width of the icon of each banner.
    @Test
    void theWarningIconOfEachBannerIsNeverNarrowerThanItsGlyph() {
        JavaFxToolkitExtension.runOnFxThread(() -> {
            MuSigTradeStateModel model = new MuSigTradeStateModel();
            MuSigTradeStateView view = new MuSigTradeStateView(model, mock(MuSigTradeStateController.class),
                    new VBox(), new HBox());
            Stage stage = ViewSnapshots.show(new StackPane(), "bisq-content-bg", 1100, 200);
            ((StackPane) stage.getScene().getRoot()).getChildren().add(view.getRoot());
            ViewSnapshots.layout(stage.getScene());

            List<Labeled> icons = new ArrayList<>();
            for (String bannerStyleClass : List.of("mu-sig-trade-alert-bg", "bisq-easy-trade-isInMediation-bg")) {
                view.getRoot().lookupAll("." + bannerStyleClass).forEach(banner ->
                        icons.add((Labeled) ((Parent) banner).getChildrenUnmodifiable().getFirst()));
            }

            // The trade alert, own ban, held message, mediation and arbitration banners
            assertThat(icons).hasSize(5).allSatisfy(icon ->
                    assertThat(icon.minWidth(-1)).as("minimum width of the icon").isEqualTo(icon.prefWidth(-1)));
            stage.hide();
        });
    }

    @Test
    void theBannerShowsThatTheWalletSyncs() {
        assertBannerShows(Res.get("muSig.trade.pending.walletSyncing"), "mu-sig-trade-wallet-syncing-banner");
    }

    // RP-30: the daemon names what the wallet lacks and the reserve, and the banner shows both amounts
    @Test
    void theInsufficientFundsBannerNamesTheMissingAmountAndTheReserve() {
        Optional<String> text = MuSigTradeStateController.alertBannerText(
                Optional.of(MuSigTradeAlert.INSUFFICIENT_FUNDS), false, true, false,
                Optional.of(new MusigdReserveShortfall(12_000, 1_234_567)));

        assertThat(text).hasValueSatisfying(value -> assertThat(value)
                .contains("0.01234567 BTC")
                .contains("0.00012000 BTC")
                // The trade ends; the text does not promise that the peer's funds are released (BT-56)
                .endsWith("Then the trade ends.")
                // MessageFormat would show a doubled quote of a text without arguments
                .doesNotContain("''")
                .isNotEqualTo(Res.get("muSig.trade.pending.alert.INSUFFICIENT_FUNDS")));
        assertThat(MuSigTradeStateController.alertBannerText(Optional.of(MuSigTradeAlert.INSUFFICIENT_FUNDS), false,
                true, false, Optional.empty())).contains(Res.get("muSig.trade.pending.alert.INSUFFICIENT_FUNDS"));
        // Another alert ignores a shortfall which the problem still holds
        assertThat(MuSigTradeStateController.alertBannerText(Optional.of(MuSigTradeAlert.STEP_DELAYED), false, true,
                false, Optional.of(new MusigdReserveShortfall(1, 2))))
                .contains(Res.get("muSig.trade.pending.alert.STEP_DELAYED"));
    }

    // The controller's choice of the banner text: every alert has an English text, an alert comes before the wallet
    // syncing, and the syncing is shown for an open trade only
    @Test
    void everyTradeAlertHasABannerText() {
        for (MuSigTradeAlert alert : MuSigTradeAlert.values()) {
            String key = MuSigTradeStateController.alertBannerTextKey(Optional.of(alert), true, true).orElseThrow();
            assertThat(Res.has(key)).as("text of %s", alert).isTrue();
        }
        assertThat(Res.has("muSig.trade.pending.walletSyncing")).isTrue();
    }

    // javafx-ui review: a trade on the Warning path needs other next steps than a daemon problem after a restart
    @Test
    void theDaemonStatusAlertOfTheWarningPathHasItsOwnText() {
        String warningPath = MuSigTradeStateController.alertBannerTextKey(Optional.of(MuSigTradeAlert.DAEMON_STATUS),
                true, true, false).orElseThrow();
        String other = MuSigTradeStateController.alertBannerTextKey(Optional.of(MuSigTradeAlert.DAEMON_STATUS),
                false, true, false).orElseThrow();

        assertThat(Res.get(warningPath)).contains("Warning transaction", "has not followed",
                        "Do not send or confirm any payment", "report the trade to the mediator")
                .doesNotContain("restart", "does not show that path");
        assertThat(Res.get(other)).contains("restart").doesNotContain("Warning transaction");
        assertThat(MuSigTradeStateController.alertBannerTextKey(Optional.of(MuSigTradeAlert.DEPOSIT_REORGED),
                true, true, false)).contains("muSig.trade.pending.alert.DEPOSIT_REORGED");
    }

    @Test
    void theBannerTellsThatTheWalletSyncsOnlyForAnOpenTradeWithoutAlert() {
        assertThat(MuSigTradeStateController.alertBannerTextKey(Optional.empty(), true, true))
                .contains("muSig.trade.pending.walletSyncing");
        assertThat(MuSigTradeStateController.alertBannerTextKey(Optional.empty(), false, true)).isEmpty();
        assertThat(MuSigTradeStateController.alertBannerTextKey(Optional.empty(), true, false)).isEmpty();
        assertThat(MuSigTradeStateController.alertBannerTextKey(Optional.of(MuSigTradeAlert.DEPOSIT_REORGED), true, true))
                .contains("muSig.trade.pending.alert.DEPOSIT_REORGED");
    }

    // The payment step's own popup is checked in MuSigState2BuyerSendPaymentTest; this one only renders the text
    @Test
    void theReorgPopupOfThePaymentStepIsComplete() {
        String text = Res.get("muSig.trade.state.phase2a.depositReorged.popup.warning");
        JavaFxToolkitExtension.runOnFxThread(() -> new Popup().warning(text).show());
        JavaFxToolkitExtension.runOnFxThread(() -> {
            Scene popupScene = Window.getWindows().stream()
                    .filter(window -> window != ownerStage && window.isShowing() && window.getScene() != null)
                    .map(Window::getScene)
                    .findFirst()
                    .orElseThrow();
            ViewSnapshots.writePopupIfRequested(popupScene, "mu-sig-deposit-reorged-popup");
            assertThat(texts(popupScene.getRoot())).contains(text);
        });
    }

    private void assertBannerShows(String text, String snapshotName) {
        JavaFxToolkitExtension.runOnFxThread(() -> {
            MuSigTradeStateModel model = new MuSigTradeStateModel();
            MuSigTradeStateView view = new MuSigTradeStateView(model, mock(MuSigTradeStateController.class),
                    new VBox(), new HBox());
            Stage stage = ViewSnapshots.show(new StackPane(), "bisq-content-bg", 1100, 200);
            ((StackPane) stage.getScene().getRoot()).getChildren().add(view.getRoot());
            model.getShowTradeAlert().set(true);
            model.getTradeAlertText().set(text);
            ViewSnapshots.layout(stage.getScene());
            ViewSnapshots.writeIfRequested(stage.getScene(), snapshotName);

            assertThat(texts(view.getRoot())).contains(text);
            // Not cut with an ellipsis
            assertThat(labeledsWith(view.getRoot(), text)).isNotEmpty().allMatch(ViewSnapshots::isShownInFull);
            stage.hide();
        });
    }

    private static List<Labeled> labeledsWith(Node node, String text) {
        List<Labeled> found = new ArrayList<>();
        if (node instanceof Labeled labeled && text.equals(labeled.getText())) {
            found.add(labeled);
        }
        if (node instanceof Parent parent) {
            parent.getChildrenUnmodifiable().forEach(child -> found.addAll(labeledsWith(child, text)));
        }
        return found;
    }

    private static List<String> texts(Node root) {
        List<String> texts = new ArrayList<>();
        collect(root, texts);
        return texts;
    }

    private static void collect(Node node, List<String> texts) {
        if (node instanceof Labeled labeled && labeled.isVisible()) {
            texts.add(labeled.getText());
        }
        if (node instanceof Parent parent) {
            parent.getChildrenUnmodifiable().forEach(child -> collect(child, texts));
        }
    }
}

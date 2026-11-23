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

import bisq.account.accounts.AccountPayload;
import bisq.chat.mu_sig.open_trades.MuSigOpenTradeChannel;
import bisq.common.observable.Observable;
import bisq.desktop.ServiceProvider;
import bisq.desktop.common.Transitions;
import bisq.desktop.components.controls.WrappingText;
import bisq.desktop.components.overlay.Overlay;
import bisq.desktop.main.content.mu_sig.MuSigDesktopTestTrades;
import bisq.desktop.testutil.JavaFxToolkitExtension;
import bisq.i18n.Res;
import bisq.settings.SettingsService;
import bisq.trade.mu_sig.MuSigTrade;
import bisq.trade.mu_sig.MuSigTradeService;
import bisq.trade.mu_sig.protocol.MuSigTradeState;
import javafx.scene.Node;
import javafx.scene.Parent;
import javafx.scene.Scene;
import javafx.scene.control.Button;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import javafx.stage.Stage;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.parallel.ResourceAccessMode;
import org.junit.jupiter.api.parallel.ResourceLock;
import org.testfx.util.WaitForAsyncUtils;

import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.when;

// deposit-confirmation.md rule 9: the trade view builds the shown step again when the peer's account data arrives after
// the build, but only a step which read the data while it was missing
@ExtendWith(JavaFxToolkitExtension.class)
@ResourceLock(value = "Transitions.settingsService", mode = ResourceAccessMode.READ_WRITE)
class MuSigTradeStateControllerLateAccountDataTest {
    private final ServiceProvider serviceProvider = mock(ServiceProvider.class, RETURNS_DEEP_STUBS);
    private final MuSigTradeService muSigTradeService = mock(MuSigTradeService.class);
    private MuSigTradeStateController controller;
    private Stage stage;

    @BeforeEach
    void setUp() {
        Res.setAndApplyLanguageTag("en");
        SettingsService settingsService = mock(SettingsService.class);
        when(settingsService.getUseAnimations()).thenReturn(new Observable<>(false));
        Transitions.setSettingsService(settingsService);
        Overlay.settingsService = settingsService;
        when(serviceProvider.getTradeService().getMuSigTradeService()).thenReturn(muSigTradeService);
    }

    @AfterEach
    void tearDown() {
        JavaFxToolkitExtension.runOnFxThread(() -> {
            if (stage != null) {
                stage.close();
            }
            if (controller != null) {
                controller.onDeactivate();
            }
        });
        Overlay.settingsService = null;
        Transitions.setSettingsService(null);
    }

    @Test
    void theBuyersPaymentStepIsBuiltAgainWhenTheSellersAccountDataArrives() {
        MuSigTrade trade = tradeIn(MuSigDesktopTestTrades.takersTrade("late-data-buyer"),
                MuSigTradeState.DEPOSIT_TX_CONFIRMED);
        VBox built = select(trade);

        assertThat(confirmButton(built, "muSig.trade.state.phase2a.confirmFiatSent").isDisabled()).isTrue();

        trade.getPeer().setAccountPayload(accountPayload());
        WaitForAsyncUtils.waitForFxEvents();

        VBox rebuilt = shownStep();
        assertThat(rebuilt).isNotNull().isNotSameAs(built);
        // The new step read the data: the confirmation is open and the wait is not shown
        assertThat(confirmButton(rebuilt, "muSig.trade.state.phase2a.confirmFiatSent").isDisabled()).isFalse();
        assertThat(showsText(rebuilt, "muSig.trade.state.phase2a.accountDataWaitInfo")).isFalse();
    }

    @Test
    void theSellersReceiptStepIsBuiltAgainWhenTheBuyersAccountDataArrives() {
        MuSigTrade trade = tradeIn(MuSigDesktopTestTrades.sellingTakersTrade("late-data-seller"),
                MuSigTradeState.SELLER_RECEIVED_INITIATED_PAYMENT_MESSAGE);
        VBox built = select(trade);
        assertThat(confirmButton(built, "muSig.trade.state.phase3a.fiatReceivedButton").isDisabled()).isTrue();

        trade.getPeer().setAccountPayload(accountPayload());
        WaitForAsyncUtils.waitForFxEvents();

        VBox rebuilt = shownStep();
        assertThat(rebuilt).isNotNull().isNotSameAs(built);
        assertThat(confirmButton(rebuilt, "muSig.trade.state.phase3a.fiatReceivedButton").isDisabled()).isFalse();
        assertThat(showsText(rebuilt, "muSig.trade.state.phase3a.buyersAccountMissing.seller")).isFalse();
    }

    // An early payload reaches the taker on the deposit wait, which does not read it
    @Test
    void theDepositWaitIsNotBuiltAgainWhenTheMakersAccountDataArrives() {
        MuSigTrade trade = tradeIn(MuSigDesktopTestTrades.takersTrade("late-data-deposit-wait"),
                MuSigTradeState.TAKER_SIGNED_AND_PUBLISHED_DEPOSIT_TX);
        VBox built = select(trade);
        // BT-65: the taker's published DepositTx shows the deposit wait (screen 1b), not the setup (screen 1a)
        assertThat(findButton(built, "muSig.trade.state.phase1b.explorer.optIn.button")).isPresent();

        trade.getPeer().setAccountPayload(accountPayload());
        WaitForAsyncUtils.waitForFxEvents();

        assertThat(shownStep()).isSameAs(built);
    }

    @Test
    void aPaymentStepBuiltWithTheDataIsNotBuiltAgain() {
        MuSigTrade trade = tradeIn(MuSigDesktopTestTrades.takersTrade("late-data-present"),
                MuSigTradeState.DEPOSIT_TX_CONFIRMED);
        trade.getPeer().setAccountPayload(accountPayload());
        VBox built = select(trade);

        trade.getPeer().redactAccountPayload();
        trade.getPeer().setAccountPayload(accountPayload());
        WaitForAsyncUtils.waitForFxEvents();

        assertThat(shownStep()).isSameAs(built);
    }

    private static MuSigTrade tradeIn(MuSigTrade trade, MuSigTradeState state) {
        MuSigTrade spied = spy(trade);
        Observable<MuSigTradeState> tradeState = new Observable<>(state);
        doReturn(tradeState).when(spied).tradeStateObservable();
        doAnswer(invocation -> tradeState.get()).when(spied).getTradeState();
        return spied;
    }

    // Selects the trade on the FX thread, as the trade list does, and returns the step it built
    private VBox select(MuSigTrade trade) {
        String tradeId = trade.getId();
        when(muSigTradeService.findOpenTrade(tradeId)).thenReturn(Optional.of(trade));
        MuSigOpenTradeChannel channel = mock(MuSigOpenTradeChannel.class, RETURNS_DEEP_STUBS);
        when(channel.getTradeId()).thenReturn(tradeId);
        when(channel.getMyUserIdentity().getUserName()).thenReturn("me");
        AtomicReference<VBox> built = new AtomicReference<>();
        JavaFxToolkitExtension.runOnFxThread(() -> {
            controller = new MuSigTradeStateController(serviceProvider);
            controller.onActivate();
            controller.setSelectedChannel(channel);
            built.set(controller.getModel().getStateInfoVBox().get());
        });
        assertThat(built.get()).isNotNull();
        return built.get();
    }

    private VBox shownStep() {
        AtomicReference<VBox> shown = new AtomicReference<>();
        JavaFxToolkitExtension.runOnFxThread(() -> shown.set(controller.getModel().getStateInfoVBox().get()));
        return shown.get();
    }

    // A step sets its texts and binds its button when it is shown in a window, so the step is shown on its own, in a
    // window which is shown before the step is added, as the step's components read the window of their scene
    private void show(VBox step) {
        JavaFxToolkitExtension.runOnFxThread(() -> {
            if (stage == null) {
                stage = new Stage();
                stage.setScene(new Scene(new StackPane()));
                stage.show();
            }
            ((StackPane) stage.getScene().getRoot()).getChildren().setAll(step);
        });
        WaitForAsyncUtils.waitForFxEvents();
    }

    // The button with the given text of the shown step, read on the FX thread
    private Optional<Button> findButton(VBox step, String textKey) {
        show(step);
        AtomicReference<Optional<Button>> button = new AtomicReference<>();
        JavaFxToolkitExtension.runOnFxThread(() -> button.set(nodes(step)
                .filter(Button.class::isInstance)
                .map(Button.class::cast)
                .filter(candidate -> Res.get(textKey).equals(candidate.getText()))
                .findFirst()));
        return button.get();
    }

    private Button confirmButton(VBox step, String textKey) {
        return findButton(step, textKey).orElseThrow(() -> new AssertionError("no button " + textKey));
    }

    // Whether a visible text of the shown step reads the given key
    private boolean showsText(VBox step, String textKey) {
        show(step);
        AtomicReference<Boolean> shown = new AtomicReference<>();
        JavaFxToolkitExtension.runOnFxThread(() -> shown.set(nodes(step)
                .filter(WrappingText.class::isInstance)
                .map(WrappingText.class::cast)
                .anyMatch(text -> text.isVisible() && Res.get(textKey).equals(text.textProperty().get()))));
        return shown.get();
    }

    private static Stream<Node> nodes(Node node) {
        return node instanceof Parent parent
                ? Stream.concat(Stream.of(node), parent.getChildrenUnmodifiable().stream()
                .flatMap(MuSigTradeStateControllerLateAccountDataTest::nodes))
                : Stream.of(node);
    }

    private static AccountPayload<?> accountPayload() {
        AccountPayload<?> payload = mock(AccountPayload.class, RETURNS_DEEP_STUBS);
        when(payload.getAccountDataDisplayString()).thenReturn("IBAN DE00 0000 0000 0000 0000 00");
        return payload;
    }
}

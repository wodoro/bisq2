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

import bisq.chat.mu_sig.open_trades.MuSigOpenTradeChannel;
import bisq.common.observable.Observable;
import bisq.desktop.ServiceProvider;
import bisq.desktop.common.Transitions;
import bisq.desktop.components.overlay.Overlay;
import bisq.desktop.main.content.mu_sig.MuSigDesktopTestTrades;
import bisq.desktop.testutil.JavaFxToolkitExtension;
import bisq.i18n.Res;
import bisq.mu_sig.MuSigService;
import bisq.settings.SettingsService;
import bisq.trade.mu_sig.MuSigTrade;
import bisq.trade.mu_sig.MuSigTradeService;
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

import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

// The archive of a failed trade closes the trade which was shown at the click, and its button is disabled while the
// closure of that trade is read (warning-path.md rule 11)
@ExtendWith(JavaFxToolkitExtension.class)
@ResourceLock(value = "Transitions.settingsService", mode = ResourceAccessMode.READ_WRITE)
class MuSigTradeStateControllerArchiveTest {
    private final ServiceProvider serviceProvider = mock(ServiceProvider.class, RETURNS_DEEP_STUBS);
    private final MuSigTradeService muSigTradeService = mock(MuSigTradeService.class);
    private final MuSigService muSigService = mock(MuSigService.class);
    private MuSigTradeStateController controller;
    private Stage stage;

    @BeforeEach
    void setUp() throws Exception {
        Res.setAndApplyLanguageTag("en");
        SettingsService settingsService = mock(SettingsService.class);
        when(settingsService.getUseAnimations()).thenReturn(new Observable<>(false));
        Transitions.setSettingsService(settingsService);
        Overlay.settingsService = settingsService;
        when(serviceProvider.getTradeService().getMuSigTradeService()).thenReturn(muSigTradeService);
        when(serviceProvider.getMuSigService()).thenReturn(muSigService);
        WaitForAsyncUtils.asyncFx(() -> {
            StackPane owner = new StackPane();
            stage = new Stage();
            stage.setScene(new Scene(owner, 1024, 702));
            stage.show();
            Overlay.primaryStageOwner = owner;
            controller = new MuSigTradeStateController(serviceProvider);
            controller.onActivate();
        }).get(10, TimeUnit.SECONDS);
        WaitForAsyncUtils.waitForFxEvents();
    }

    @AfterEach
    void tearDown() throws Exception {
        WaitForAsyncUtils.asyncFx(() -> {
            controller.onDeactivate();
            List.copyOf(Window.getWindows()).forEach(Window::hide);
            stage.close();
        }).get(10, TimeUnit.SECONDS);
        WaitForAsyncUtils.waitForFxEvents();
        Overlay.primaryStageOwner = null;
        Overlay.settingsService = null;
        Transitions.setSettingsService(null);
    }

    @Test
    void theArchiveClosesTheTradeOfTheClick() {
        MuSigTrade tradeA = failed("offer-archive-a");
        MuSigTrade tradeB = failed("offer-archive-b");
        CompletableFuture<Void> read = new CompletableFuture<>();
        when(muSigTradeService.rereadClosureOfClosedTrade(tradeA)).thenReturn(read);
        MuSigOpenTradeChannel channelA = select(tradeA);

        onFx(() -> controller.onCloseTrade());
        assertThat(controller.getModel().getClosureReadPending().get()).isTrue();
        MuSigOpenTradeChannel channelB = select(tradeB);
        // The button of the other trade is enabled, and that of the first one is disabled again when it is selected
        assertThat(controller.getModel().getClosureReadPending().get()).isFalse();
        select(tradeA);
        assertThat(controller.getModel().getClosureReadPending().get()).isTrue();
        select(tradeB);

        read.complete(null);
        WaitForAsyncUtils.waitForFxEvents();
        assertThat(popupTexts()).contains(Res.get("muSig.trade.closeTrade.headline", tradeA.getShortId()));
        onFx(() -> popupButton(Res.get("muSig.trade.closeTrade.info.actionButton")).fire());

        verify(muSigService).closeTrade(tradeA, channelA);
        verify(muSigService, never()).closeTrade(tradeB, channelB);
        verify(muSigService, times(1)).closeTrade(any(), any());
    }

    private static MuSigTrade failed(String offerId) {
        MuSigTrade trade = spy(MuSigDesktopTestTrades.takersTrade(offerId));
        doReturn(MuSigTradeState.FAILED).when(trade).getTradeState();
        return trade;
    }

    private MuSigOpenTradeChannel select(MuSigTrade trade) {
        String tradeId = trade.getId();
        when(muSigTradeService.findOpenTrade(tradeId)).thenReturn(Optional.of(trade));
        MuSigOpenTradeChannel channel = mock(MuSigOpenTradeChannel.class, RETURNS_DEEP_STUBS);
        when(channel.getTradeId()).thenReturn(tradeId);
        when(channel.getMyUserIdentity().getUserName()).thenReturn("me");
        onFx(() -> controller.setSelectedChannel(channel));
        return channel;
    }

    private Button popupButton(String text) {
        return Window.getWindows().stream()
                .filter(window -> window != stage && window.isShowing() && window.getScene() != null)
                .flatMap(window -> window.getScene().getRoot().lookupAll(".button").stream())
                .filter(Button.class::isInstance)
                .map(Button.class::cast)
                .filter(button -> text.equals(button.getText()))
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

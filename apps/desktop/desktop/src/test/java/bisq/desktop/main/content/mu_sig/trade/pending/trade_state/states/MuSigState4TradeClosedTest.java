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

import bisq.chat.mu_sig.open_trades.MuSigOpenTradeChannel;
import bisq.desktop.components.cathash.CatHash;
import bisq.desktop.components.cathash.JavaFxCatHashService;
import bisq.desktop.main.content.mu_sig.MuSigDesktopTestTrades;
import bisq.desktop.testutil.JavaFxToolkitExtension;
import bisq.desktop.testutil.ViewSnapshots;
import bisq.i18n.Res;
import bisq.trade.mu_sig.MuSigTrade;
import bisq.trade.mu_sig.protocol.MuSigTradeState;
import javafx.collections.FXCollections;
import javafx.collections.ObservableSet;
import javafx.scene.layout.StackPane;
import javafx.stage.Stage;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.parallel.ResourceAccessMode;
import org.junit.jupiter.api.parallel.ResourceLock;
import org.mockito.Mockito;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.when;

// warning-path.md: the closed trade screen says how the funds left a trade which closed on the Warning path
@ExtendWith(JavaFxToolkitExtension.class)
@ResourceLock(value = "Transitions.settingsService", mode = ResourceAccessMode.READ_WRITE)
class MuSigState4TradeClosedTest {
    private final List<MuSigState4TradeClosed.Controller> shownControllers = new ArrayList<>();
    private final ObservableSet<String> tradeIdsOfClosureReads = FXCollections.observableSet();
    private MuSigTradeStepTestSupport support;

    @BeforeEach
    void setUp() {
        Res.setAndApplyLanguageTag("en");
        JavaFxToolkitExtension.runOnFxThread(() -> support = new MuSigTradeStepTestSupport());
        // The app sets it at its start; the screen shows the peer's profile without icon
        CatHash.setDelegate(mock(JavaFxCatHashService.class));
    }

    @AfterEach
    void tearDown() {
        JavaFxToolkitExtension.runOnFxThread(() -> {
            shownControllers.forEach(MuSigState4TradeClosed.Controller::onDeactivate);
            support.close();
        });
        CatHash.setDelegate(null);
    }

    // The archive confirmation waits for a new read of the closure. The button shows the wait, also on the screen which
    // is built again when the user selects the trade again, and a second click during it does nothing. The button of
    // another trade stays enabled
    @Test
    void theArchiveButtonIsDisabledWhileTheClosureReadRuns() throws Exception {
        MuSigTrade trade = MuSigDesktopTestTrades.takersTrade("offer-closed-archive");
        MuSigTrade otherTrade = MuSigDesktopTestTrades.takersTrade("offer-closed-other");
        CompletableFuture<Void> read = new CompletableFuture<>();
        when(support.muSigTradeService.rereadClosureOfClosedTrade(trade)).thenReturn(read);
        List<MuSigState4TradeClosed.Controller> controllers = new ArrayList<>();
        JavaFxToolkitExtension.runOnFxThread(() -> {
            MuSigState4TradeClosed.Controller controller = shownController(trade);
            controllers.add(controller);
            assertThat(controller.getView().closeTradeButton().isDisabled()).isFalse();

            controller.onCloseCompletedTrade();
            // The screen reads the closure when it shows the trade too, so the reads are counted from here
            long reads = readsOf(trade);
            controller.onCloseCompletedTrade();

            assertThat(readsOf(trade)).isEqualTo(reads);
            assertThat(controller.getView().closeTradeButton().isDisabled()).isTrue();
            assertThat(shownController(trade).getView().closeTradeButton().isDisabled()).isTrue();
            assertThat(shownController(otherTrade).getView().closeTradeButton().isDisabled()).isFalse();
            assertThat(support.popupTexts()).doesNotContain(Res.get("muSig.trade.closeTrade.info"));
        });

        read.complete(null);
        support.awaitPopupText(Res.get("muSig.trade.closeTrade.info"));
        JavaFxToolkitExtension.runOnFxThread(() ->
                assertThat(controllers.get(0).getView().closeTradeButton().isDisabled()).isFalse());
        support.firePopupButton(Res.get("action.cancel"));
    }

    @Test
    void aWarningPathClosureSaysHowTheFundsLeftTheTrade() {
        for (MuSigTradeState state : MuSigTradeState.values()) {
            Optional<String> outcome = MuSigState4TradeClosed.warningPathOutcome(inState(state));
            assertThat(outcome.isPresent()).as(state.name()).isEqualTo(state.isWarningPathClosure());
        }
        assertThat(MuSigState4TradeClosed.warningPathOutcome(inState(MuSigTradeState.OWN_REDIRECT_CLOSED_TRADE)))
                .hasValueSatisfying(text -> assertThat(text).contains("Redirect transaction", "arbitration"));
        assertThat(MuSigState4TradeClosed.warningPathOutcome(inState(MuSigTradeState.SELLER_CLOSED_TRADE))).isEmpty();
    }

    // Each outcome says where the funds went and what to do next. musigd reports a Penalty closure only for the own
    // Penalty Tx, so it pays the user; no arbitration path exists for a Redirect closure in this build
    @Test
    void aWarningPathClosureSaysWhereTheFundsWentAndWhatToDoNext() {
        assertThat(MuSigState4TradeClosed.warningPathOutcome(inState(MuSigTradeState.PENALTY_CLOSED_TRADE)))
                .hasValueSatisfying(text -> assertThat(text)
                        .contains("your Bisq wallet took the funds", "Check your wallet balance")
                        .doesNotContain("A trader", "the other trader"));
        assertThat(MuSigState4TradeClosed.warningPathOutcome(inState(MuSigTradeState.OWN_CLAIM_CLOSED_TRADE)))
                .hasValueSatisfying(text -> assertThat(text).contains("paid to your Bisq wallet"));
        assertThat(MuSigState4TradeClosed.warningPathOutcome(inState(MuSigTradeState.PEERS_CLAIM_CLOSED_TRADE)))
                .hasValueSatisfying(text -> assertThat(text).contains("not paid to you", "Bisq support"));
        for (MuSigTradeState state : new MuSigTradeState[]{MuSigTradeState.OWN_REDIRECT_CLOSED_TRADE,
                MuSigTradeState.PEERS_REDIRECT_CLOSED_TRADE}) {
            assertThat(MuSigState4TradeClosed.warningPathOutcome(inState(state))).as(state.name())
                    .hasValueSatisfying(text -> assertThat(text)
                            .contains("Burningman receivers", "not available in this version", "Bisq support")
                            .doesNotContain("pays them out"));
        }
    }

    // The screen of a Warning path closure names the outcome in its headline, above the text which explains it. A
    // regular closure shows neither
    @Test
    void aWarningPathClosureHasAHeadlineWhichNamesTheOutcome() throws Exception {
        for (MuSigTradeState state : MuSigTradeState.values()) {
            assertThat(MuSigState4TradeClosed.warningPathHeadline(inState(state)).isPresent()).as(state.name())
                    .isEqualTo(state.isWarningPathClosure());
        }
        MuSigTrade claimed = inState(MuSigTradeState.PEERS_CLAIM_CLOSED_TRADE);
        MuSigTrade completed = inState(MuSigTradeState.SELLER_CLOSED_TRADE);
        List<MuSigState4TradeClosed.Controller> controllers = new ArrayList<>();
        JavaFxToolkitExtension.runOnFxThread(() -> {
            controllers.add(shownController(claimed));
            controllers.add(shownController(completed));
        });

        JavaFxToolkitExtension.runOnFxThread(() -> {
            MuSigState4TradeClosed.View claimedView = controllers.get(0).getView();
            assertThat(claimedView.warningPathHeadline().isVisible()).isTrue();
            assertThat(claimedView.warningPathHeadline().textProperty().get())
                    .isEqualTo(Res.get("muSig.trade.state.phase4.warningPath.headline.PEERS_CLAIM_CLOSED_TRADE"))
                    .contains("trade peer claimed");
            assertThat(controllers.get(1).getView().warningPathHeadline().isVisible()).isFalse();
        });
    }

    // bisq-musig ADR-0004 D6: the daemon replaced the cooperative closure, so the screen shows the replacing closure
    @Test
    void aReplacedClosureIsShown() {
        MuSigTrade trade = inState(MuSigTradeState.SELLER_CLOSED_TRADE);
        doReturn(Optional.of(MuSigTradeState.PEERS_CLAIM_CLOSED_TRADE)).when(trade).findWarningPathClosure();

        assertThat(MuSigState4TradeClosed.warningPathOutcome(trade))
                .hasValueSatisfying(text -> assertThat(text).contains("trade peer claimed the funds"));
    }

    private long readsOf(MuSigTrade trade) {
        return Mockito.mockingDetails(support.muSigTradeService).getInvocations().stream()
                .filter(invocation -> invocation.getMethod().getName().equals("rereadClosureOfClosedTrade")
                        && invocation.getArgument(0) == trade)
                .count();
    }

    private MuSigState4TradeClosed.Controller shownController(MuSigTrade trade) {
        MuSigOpenTradeChannel channel = mock(MuSigOpenTradeChannel.class, RETURNS_DEEP_STUBS);
        when(channel.getPeer().getApplicationVersion()).thenReturn("2.1.8");
        MuSigState4TradeClosed.Controller controller = new MuSigState4TradeClosed(support.serviceProvider, trade,
                channel, tradeIdsOfClosureReads).controller;
        Stage stage = ViewSnapshots.show(new StackPane(), "bisq-content-bg", 1200, 700);
        ((StackPane) stage.getScene().getRoot()).getChildren().add(controller.getView().getRoot());
        ViewSnapshots.layout(stage.getScene());
        shownControllers.add(controller);
        return controller;
    }

    private static MuSigTrade inState(MuSigTradeState state) {
        MuSigTrade trade = spy(MuSigDesktopTestTrades.takersTrade("offer-closed-" + state.ordinal()));
        doReturn(state).when(trade).getTradeState();
        return trade;
    }
}

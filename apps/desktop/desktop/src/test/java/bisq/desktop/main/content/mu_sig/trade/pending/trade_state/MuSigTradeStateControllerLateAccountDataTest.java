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
import bisq.trade.mu_sig.MuSigDepositTxStatus;
import bisq.trade.mu_sig.MuSigSellerReleaseTiming;
import bisq.trade.mu_sig.MuSigTrade;
import bisq.trade.mu_sig.MuSigTradeService;
import bisq.trade.mu_sig.messages.network.PaymentInitiatedMessage_E;
import bisq.trade.mu_sig.messages.network.PaymentReceivedMessage_F;
import bisq.trade.mu_sig.protocol.MuSigHeldPeerMessageCause;
import bisq.trade.mu_sig.protocol.MuSigHeldPeerMessages;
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

import javax.annotation.Nullable;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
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
    private static final String DEPOSIT_TX_ID = "a".repeat(64);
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
        // The seller's receipt step reads the stage of a late release; these tests are about the account data only
        when(muSigTradeService.assessSellerRelease(any())).thenReturn(
                new MuSigSellerReleaseTiming.Assessment(MuSigSellerReleaseTiming.Stage.ON_TIME, Optional.of(2295),
                        Optional.of(2439), Optional.of(1000)));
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

    // A maker whose signing step has not completed keeps its confirmation queued in its setup state
    // (deposit-confirmation.md rule 8). With the escrow confirmed it must not read that the deposit is still set up
    @Test
    void aMakerInItsSetupWithAConfirmedDepositShowsTheConfirmedDepositAndNoSetup() {
        MuSigTrade trade = tradeIn(MuSigDesktopTestTrades.makersTrade("setup-confirmed", false),
                MuSigTradeState.MAKER_INITIALIZED_TRADE_AND_CREATED_NONCE_SHARES);
        trade.setDepositTxStatus(new MuSigDepositTxStatus(DEPOSIT_TX_ID, 1, 100));
        VBox built = select(trade);

        assertThat(showsText(built, "muSig.trade.state.phase1a.headline")).isFalse();
        assertThat(showsText(built, "muSig.trade.state.phase1b.headline.confirmed")).isTrue();
        // The own Warning Tx is not offered in a setup state, so the text points to mediation as the way out
        assertThat(showsText(built, "muSig.trade.state.phase1b.info.confirmed")).isTrue();
        assertThat(Res.get("muSig.trade.state.phase1b.info.confirmed")).contains("\"Request mediation\"");
        WaitForAsyncUtils.waitForFxEvents();
        assertThat(controller.getModel().getShowOwnWarningTx().get()).isFalse();
    }

    @Test
    void theSetupScreenIsBuiltAgainWhenTheDepositConfirms() {
        MuSigTrade trade = tradeIn(MuSigDesktopTestTrades.makersTrade("setup-confirms", true),
                MuSigTradeState.MAKER_CREATED_PARTIAL_SIGNATURES_AND_SIGNED_DEPOSIT_TX);
        VBox built = select(trade);
        assertThat(showsText(built, "muSig.trade.state.phase1a.headline")).isTrue();

        trade.setDepositTxStatus(new MuSigDepositTxStatus(DEPOSIT_TX_ID, 0, 100));
        WaitForAsyncUtils.waitForFxEvents();
        assertThat(shownStep()).isSameAs(built);

        trade.setDepositTxStatus(new MuSigDepositTxStatus(DEPOSIT_TX_ID, 1, 101));
        WaitForAsyncUtils.waitForFxEvents();
        VBox rebuilt = shownStep();
        assertThat(rebuilt).isNotSameAs(built);
        assertThat(showsText(rebuilt, "muSig.trade.state.phase1a.headline")).isFalse();
        assertThat(showsText(rebuilt, "muSig.trade.state.phase1b.headline.confirmed")).isTrue();

        // A further block changes no screen, so the step is not built again
        trade.setDepositTxStatus(new MuSigDepositTxStatus(DEPOSIT_TX_ID, 2, 102));
        WaitForAsyncUtils.waitForFxEvents();
        assertThat(shownStep()).isSameAs(rebuilt);

        // A reorg back leaves a snapshot which cannot tell a published DepositTx from one which the chain watch only
        // knows (the stream starts at the write-ahead marker), so the setup state shows its setup screen again
        trade.setDepositTxStatus(new MuSigDepositTxStatus(DEPOSIT_TX_ID, 0, 102));
        WaitForAsyncUtils.waitForFxEvents();
        VBox afterReorg = shownStep();
        assertThat(afterReorg).isNotSameAs(rebuilt);
        assertThat(showsText(afterReorg, "muSig.trade.state.phase1a.headline")).isTrue();
    }

    // No state before the deposit confirmation shows the setup screen once the chain watch reports the DepositTx
    // confirmed, also a state added later; the later states show steps of later phases
    @Test
    void noStateShowsTheSetupScreenWithAConfirmedDeposit() {
        int sweptStates = 0;
        for (MuSigTradeState state : MuSigTradeState.values()) {
            // UNSPECIFIED and INIT build no step
            if (state == MuSigTradeState.UNSPECIFIED || state == MuSigTradeState.INIT || state.isFinalState()
                    || state.isAfterDepositConfirmation()) {
                continue;
            }
            MuSigTrade trade = tradeIn(MuSigDesktopTestTrades.makersTrade("sweep-" + state.ordinal(), false), state);
            trade.setDepositTxStatus(new MuSigDepositTxStatus(DEPOSIT_TX_ID, 1, 100));
            VBox built = selectedStep(trade);
            assertThat(built).as(state.name()).isNotNull();
            assertThat(showsText(built, "muSig.trade.state.phase1a.headline")).as(state.name()).isFalse();
            sweptStates++;
            JavaFxToolkitExtension.runOnFxThread(() -> controller.onDeactivate());
        }
        // The eight states of the setup and of the wait for the deposit confirmation
        assertThat(sweptStates).isGreaterThanOrEqualTo(8);
    }

    // A seller maker which moved on by its own confirmation before the taker's message waits for the buyer's account
    // data: it is told so, with mediation and then its own Warning Tx as the ways out, and not that a payment comes
    @Test
    void theSellersWaitWithoutTheBuyersAccountDataTellsToWaitAndIsBuiltAgainWhenTheDataArrives() {
        MuSigTrade trade = tradeIn(MuSigDesktopTestTrades.makersTrade("seller-without-data", false),
                MuSigTradeState.DEPOSIT_TX_CONFIRMED);
        VBox built = select(trade);
        assertThat(showsText(built, "muSig.trade.state.phase2a.waitForAccountData.headline.fiat")).isTrue();
        assertThat(showsText(built, "muSig.trade.state.phase2a.waitForAccountData.info.fiat")).isTrue();
        assertThat(showsText(built, "muSig.trade.state.phase2a.peerRestriction.fiat")).isFalse();

        trade.getPeer().setAccountPayload(accountPayload());
        WaitForAsyncUtils.waitForFxEvents();

        VBox rebuilt = shownStep();
        assertThat(rebuilt).isNotSameAs(built);
        assertThat(showsText(rebuilt, "muSig.trade.state.phase2a.waitForAccountData.headline.fiat")).isFalse();
        // The wait for the payment names a restriction of the buyer, which this app cannot see, as a possible cause
        assertThat(showsText(rebuilt, "muSig.trade.state.phase2a.peerRestriction.fiat")).isTrue();
    }

    // The seller's wait for the payment in a crypto market names the peer as the market does
    @Test
    void theSellersWaitInACryptoMarketNamesThePeerAsTheMarketDoes() {
        MuSigTrade trade = tradeIn(MuSigDesktopTestTrades.xmrTakersTrade("seller-wait-xmr", false),
                MuSigTradeState.DEPOSIT_TX_CONFIRMED);
        trade.getPeer().setAccountPayload(accountPayload());
        VBox built = select(trade);
        assertThat(showsText(built, "muSig.trade.state.phase2a.peerRestriction.crypto")).isTrue();
        assertThat(showsText(built, "muSig.trade.state.phase2a.peerRestriction.fiat")).isFalse();
    }

    // trade-restrictions.md rule 1a: the buyer's payment message E which a halt holds at the seller is named on the
    // seller's screen. A hold changes no state, so the periodic check removes the line once the restriction ended, and
    // it stops when the trade view is left
    @Test
    void aRestrictedSellerWithAHeldPaymentMessageShowsTheWaitingLine() throws Exception {
        MuSigTrade trade = tradeIn(MuSigDesktopTestTrades.makersTrade("held-e", false),
                MuSigTradeState.DEPOSIT_TX_CONFIRMED);
        trade.getPeer().setAccountPayload(accountPayload());
        AtomicReference<Optional<MuSigHeldPeerMessages>> held = new AtomicReference<>(Optional.of(
                new MuSigHeldPeerMessages(MuSigHeldPeerMessageCause.RESTRICTION,
                        Set.of(PaymentInitiatedMessage_E.class))));
        when(muSigTradeService.findHeldPeerMessages(trade)).thenAnswer(invocation -> held.get());
        select(trade);

        assertThat(heldLine()).contains(Res.get("muSig.trade.pending.heldPeerMessage.restriction.paymentReport"));

        held.set(Optional.empty());
        WaitForAsyncUtils.waitFor(10, TimeUnit.SECONDS, () -> heldLine().isEmpty());

        JavaFxToolkitExtension.runOnFxThread(() -> {
            assertThat(controller.isCauseCheckRunning()).isTrue();
            controller.onDeactivate();
            assertThat(controller.isCauseCheckRunning()).isFalse();
        });
    }

    // trade-restrictions.md rule 1c: while the line above the steps names a held message of the peer, the app knows
    // the cause, so the wait does not name a cause which the app cannot see. The line comes back once nothing is held
    @Test
    void theSellersWaitNamesNoUnseenCauseWhileTheBuyersPaymentReportIsHeld() {
        MuSigTrade trade = tradeIn(MuSigDesktopTestTrades.makersTrade("held-e-cause", false),
                MuSigTradeState.DEPOSIT_TX_CONFIRMED);
        trade.getPeer().setAccountPayload(accountPayload());
        AtomicReference<Optional<MuSigHeldPeerMessages>> held = new AtomicReference<>(Optional.of(
                new MuSigHeldPeerMessages(MuSigHeldPeerMessageCause.RESTRICTION,
                        Set.of(PaymentInitiatedMessage_E.class))));
        when(muSigTradeService.findHeldPeerMessages(trade)).thenAnswer(invocation -> held.get());
        VBox built = select(trade);

        assertThat(showsText(built, "muSig.trade.state.phase2a.peerRestriction.fiat")).isFalse();

        held.set(Optional.of(new MuSigHeldPeerMessages(MuSigHeldPeerMessageCause.BAN,
                Set.of(PaymentInitiatedMessage_E.class))));
        JavaFxToolkitExtension.runOnFxThread(() -> controller.updateCauseLines());
        assertThat(showsText(built, "muSig.trade.state.phase2a.peerRestriction.fiat")).isFalse();

        held.set(Optional.empty());
        JavaFxToolkitExtension.runOnFxThread(() -> controller.updateCauseLines());
        assertThat(shownStep()).isSameAs(built);
        assertThat(showsText(built, "muSig.trade.state.phase2a.peerRestriction.fiat")).isTrue();
    }

    // A message of a banned seller held at the buyer is named above the steps, which tells the buyer to request
    // mediation, so the buyer's wait does not name a cause which the app cannot see
    @Test
    void theBuyersWaitNamesNoUnseenCauseWhileAMessageOfTheSellerIsHeld() {
        MuSigTrade trade = tradeIn(MuSigDesktopTestTrades.takersTrade("held-f-cause"),
                MuSigTradeState.BUYER_INITIATED_PAYMENT);
        AtomicReference<Optional<MuSigHeldPeerMessages>> held = new AtomicReference<>(Optional.of(
                new MuSigHeldPeerMessages(MuSigHeldPeerMessageCause.BAN, Set.of(PaymentReceivedMessage_F.class))));
        when(muSigTradeService.findHeldPeerMessages(trade)).thenAnswer(invocation -> held.get());
        VBox built = select(trade);

        assertThat(showsText(built, "muSig.trade.state.phase3.peerRestriction.fiat")).isFalse();

        held.set(Optional.empty());
        JavaFxToolkitExtension.runOnFxThread(() -> controller.updateCauseLines());
        assertThat(showsText(built, "muSig.trade.state.phase3.peerRestriction.fiat")).isTrue();
    }

    // trade-restrictions.md rule 1c: the app sees a ban of the own profile, so it names it above the steps, and the wait
    // does not name causes which the app cannot see together with advice (chat, mediation) which a banned profile
    // cannot follow. The line goes once the ban has ended
    @Test
    void aBanOfTheOwnProfileIsNamedAboveTheStepsAndHidesTheCauseLine() {
        MuSigTrade trade = tradeIn(MuSigDesktopTestTrades.takersTrade("own-ban-buyer"),
                MuSigTradeState.BUYER_INITIATED_PAYMENT);
        AtomicBoolean banned = new AtomicBoolean(true);
        when(muSigTradeService.isMyProfileBanned(trade)).thenAnswer(invocation -> banned.get());
        VBox built = select(trade);

        assertThat(myProfileBanned()).isTrue();
        assertThat(showsText(built, "muSig.trade.state.phase3.peerRestriction.fiat")).isFalse();

        banned.set(false);
        JavaFxToolkitExtension.runOnFxThread(() -> controller.updateCauseLines());
        assertThat(myProfileBanned()).isFalse();
        assertThat(showsText(built, "muSig.trade.state.phase3.peerRestriction.fiat")).isTrue();
    }

    // The line of a held message of the peer asks to tell the peer in the trade chat or to request mediation, which a
    // banned profile cannot do, so the own ban replaces it while it lasts
    @Test
    void theOwnBanReplacesTheLineOfAHeldMessageOfThePeer() {
        MuSigTrade trade = tradeIn(MuSigDesktopTestTrades.makersTrade("own-ban-held-e", false),
                MuSigTradeState.DEPOSIT_TX_CONFIRMED);
        trade.getPeer().setAccountPayload(accountPayload());
        when(muSigTradeService.findHeldPeerMessages(trade)).thenReturn(Optional.of(
                new MuSigHeldPeerMessages(MuSigHeldPeerMessageCause.RESTRICTION,
                        Set.of(PaymentInitiatedMessage_E.class))));
        AtomicBoolean banned = new AtomicBoolean(true);
        when(muSigTradeService.isMyProfileBanned(trade)).thenAnswer(invocation -> banned.get());
        VBox built = select(trade);

        assertThat(myProfileBanned()).isTrue();
        assertThat(heldLine()).isEmpty();
        assertThat(showsText(built, "muSig.trade.state.phase2a.peerRestriction.fiat")).isFalse();

        banned.set(false);
        JavaFxToolkitExtension.runOnFxThread(() -> controller.updateCauseLines());
        assertThat(myProfileBanned()).isFalse();
        assertThat(heldLine()).contains(Res.get("muSig.trade.pending.heldPeerMessage.restriction.paymentReport"));
        assertThat(showsText(built, "muSig.trade.state.phase2a.peerRestriction.fiat")).isFalse();
    }

    private boolean myProfileBanned() {
        AtomicBoolean banned = new AtomicBoolean();
        JavaFxToolkitExtension.runOnFxThread(() -> banned.set(controller.getModel().getMyProfileBanned().get()));
        return banned.get();
    }

    private Optional<String> heldLine() {
        AtomicReference<Optional<String>> line = new AtomicReference<>();
        JavaFxToolkitExtension.runOnFxThread(() -> line.set(controller.getModel().getShowHeldPeerMessage().get()
                ? Optional.of(controller.getModel().getHeldPeerMessageText().get())
                : Optional.empty()));
        return line.get();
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
        VBox built = selectedStep(trade);
        assertThat(built).isNotNull();
        return built;
    }

    // Null for a state which shows no step
    @Nullable
    private VBox selectedStep(MuSigTrade trade) {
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

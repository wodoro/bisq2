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
import bisq.common.bitcoin.BitcoinNetwork;
import bisq.common.observable.Observable;
import bisq.desktop.ServiceProvider;
import bisq.desktop.common.Transitions;
import bisq.desktop.components.controls.WrappingText;
import bisq.desktop.components.overlay.Overlay;
import bisq.desktop.main.content.mu_sig.MuSigDesktopTestTrades;
import bisq.desktop.testutil.JavaFxToolkitExtension;
import bisq.i18n.Res;
import bisq.network.p2p.services.confidential.ack.MessageDeliveryStatus;
import bisq.network.p2p.services.confidential.resend.ResendMessageService;
import bisq.settings.SettingsService;
import bisq.support.mediation.mu_sig.MuSigMediationRequest;
import bisq.trade.MuSigDisputeState;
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
import java.util.List;
import java.util.Map;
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
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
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

    // A banned profile can still publish its own Warning Tx, but cannot use the trade chat or mediation before it, and
    // its node refuses a mediation request, so the screen disables the request and drops that advice from the box
    @Test
    void aBanOfTheOwnProfileDisablesTheMediationRequestAndDropsTheChatAndMediationAdviceOfTheOwnWarningTx() {
        MuSigTrade trade = tradeIn(MuSigDesktopTestTrades.takersTrade("own-ban-warning-tx"),
                MuSigTradeState.BUYER_INITIATED_PAYMENT);
        // A regtest deposit at height 100: the lock of the own Warning Tx ends at block 104
        trade.setDepositTxStatus(new MuSigDepositTxStatus(DEPOSIT_TX_ID, 1, 100));
        when(muSigTradeService.findDaemonNetwork()).thenReturn(Optional.of(BitcoinNetwork.REGTEST));
        AtomicBoolean banned = new AtomicBoolean(true);
        when(muSigTradeService.isMyProfileBanned(trade)).thenAnswer(invocation -> banned.get());
        select(trade);
        WaitForAsyncUtils.waitForFxEvents();

        assertThat(ownWarningTxText()).contains("As your profile is banned").doesNotContain("Until then");
        assertThat(isRequestMediationDisabled()).isTrue();

        banned.set(false);
        JavaFxToolkitExtension.runOnFxThread(() -> controller.updateCauseLines());
        WaitForAsyncUtils.waitForFxEvents();
        assertThat(ownWarningTxText()).contains("Until then, use the trade chat or request mediation");
        assertThat(isRequestMediationDisabled()).isFalse();
    }

    // Under a ban of the peer the trade chat works in neither direction and no message passes, so the own Warning Tx
    // box names mediation only and no silence of the peer; the own ban outranks it (trade-restrictions.md rule 1c)
    @Test
    void aBanOfThePeerDropsTheChatAdviceOfTheOwnWarningTx() {
        MuSigTrade trade = tradeIn(MuSigDesktopTestTrades.takersTrade("peer-ban-warning-tx"),
                MuSigTradeState.BUYER_INITIATED_PAYMENT);
        // A regtest deposit at height 100: the lock of the own Warning Tx ends at block 104
        trade.setDepositTxStatus(new MuSigDepositTxStatus(DEPOSIT_TX_ID, 1, 100));
        when(muSigTradeService.findDaemonNetwork()).thenReturn(Optional.of(BitcoinNetwork.REGTEST));
        AtomicBoolean peerBanned = new AtomicBoolean(true);
        AtomicBoolean ownBanned = new AtomicBoolean(false);
        when(muSigTradeService.isSenderBanned(trade.getPeer().getNetworkId()))
                .thenAnswer(invocation -> peerBanned.get());
        when(muSigTradeService.isMyProfileBanned(trade)).thenAnswer(invocation -> ownBanned.get());
        select(trade);
        WaitForAsyncUtils.waitForFxEvents();

        assertThat(ownWarningTxText()).contains("As your trade peer is banned").contains("request mediation")
                .doesNotContain("use the trade chat").doesNotContain("stops answering");
        assertThat(isRequestMediationDisabled()).isFalse();

        ownBanned.set(true);
        JavaFxToolkitExtension.runOnFxThread(() -> controller.updateCauseLines());
        WaitForAsyncUtils.waitForFxEvents();
        assertThat(ownWarningTxText()).contains("As your profile is banned");

        ownBanned.set(false);
        peerBanned.set(false);
        JavaFxToolkitExtension.runOnFxThread(() -> controller.updateCauseLines());
        WaitForAsyncUtils.waitForFxEvents();
        assertThat(ownWarningTxText()).contains("Until then, use the trade chat or request mediation");
    }

    // A banned profile cannot send a mediation request, so the item which sends a failed request again is offered only
    // while no ban holds
    @Test
    void aBanOfTheOwnProfileWithdrawsTheResendOfAFailedMediationRequest() {
        MuSigTrade trade = tradeIn(MuSigDesktopTestTrades.takersTrade("own-ban-resend"),
                MuSigTradeState.BUYER_INITIATED_PAYMENT);
        AtomicBoolean banned = new AtomicBoolean(true);
        when(muSigTradeService.isMyProfileBanned(trade)).thenAnswer(invocation -> banned.get());
        select(trade);
        AtomicBoolean offered = new AtomicBoolean();
        JavaFxToolkitExtension.runOnFxThread(() -> {
            controller.getModel().getShouldShowTryRequestMediationAgain().set(true);
            offered.set(controller.getModel().getTryRequestMediationAgainAvailable().get());
        });
        assertThat(offered.get()).isFalse();

        banned.set(false);
        JavaFxToolkitExtension.runOnFxThread(() -> {
            controller.updateCauseLines();
            offered.set(controller.getModel().getTryRequestMediationAgainAvailable().get());
        });
        assertThat(offered.get()).isTrue();
    }

    // ResendMessageService sends the stored request without a ban check, so the controller refuses the click under a
    // ban as well, and the banner of the failed request offers the resend only while no ban holds
    @Test
    void aBannedProfileDoesNotSendAFailedMediationRequestAgain() {
        ResendMessageService resendMessageService = mock(ResendMessageService.class);
        when(serviceProvider.getNetworkService().getResendMessageService())
                .thenReturn(Optional.of(resendMessageService));
        MuSigTrade trade = tradeIn(MuSigDesktopTestTrades.takersTrade("own-ban-resend-click"),
                MuSigTradeState.BUYER_INITIATED_PAYMENT);
        AtomicBoolean banned = new AtomicBoolean(true);
        when(muSigTradeService.isMyProfileBanned(trade)).thenAnswer(invocation -> banned.get());
        select(trade);
        String resendRequest = Res.get("muSig.trade.requestMediation.resendRequest");
        AtomicReference<String> banner = new AtomicReference<>();
        JavaFxToolkitExtension.runOnFxThread(() -> {
            controller.getModel().getDisputeState().set(MuSigDisputeState.MEDIATION_REQUESTED);
            controller.getModel().getRequestMediationDeliveryStatus().set(MessageDeliveryStatus.FAILED);
            controller.getModel().getShouldShowTryRequestMediationAgain().set(true);
            controller.onResendMediationRequest();
        });
        verify(resendMessageService, never()).manuallyResendMessage(any());

        banned.set(false);
        JavaFxToolkitExtension.runOnFxThread(() -> {
            controller.updateCauseLines();
            banner.set(controller.getModel().getMediationBannerText().get());
            controller.onResendMediationRequest();
        });
        assertThat(banner.get()).endsWith(resendRequest);
        verify(resendMessageService).manuallyResendMessage(MuSigMediationRequest.createMessageId(trade.getId()));

        banned.set(true);
        JavaFxToolkitExtension.runOnFxThread(() -> {
            controller.updateCauseLines();
            banner.set(controller.getModel().getMediationBannerText().get());
        });
        assertThat(banner.get()).isNotBlank().doesNotContain(resendRequest);
    }

    // The ban belongs to the profile of the shown trade, so it does not carry over to a trade selected next
    @Test
    void theOwnBanOfOneTradeDoesNotCarryOverToTheNextSelectedTrade() {
        MuSigTrade banned = tradeIn(MuSigDesktopTestTrades.takersTrade("own-ban-first"),
                MuSigTradeState.BUYER_INITIATED_PAYMENT);
        MuSigTrade next = tradeIn(MuSigDesktopTestTrades.takersTrade("own-ban-next"),
                MuSigTradeState.BUYER_INITIATED_PAYMENT);
        when(muSigTradeService.isMyProfileBanned(banned)).thenReturn(true);
        String nextTradeId = next.getId();
        when(muSigTradeService.findOpenTrade(nextTradeId)).thenReturn(Optional.of(next));
        MuSigOpenTradeChannel nextChannel = mock(MuSigOpenTradeChannel.class, RETURNS_DEEP_STUBS);
        when(nextChannel.getTradeId()).thenReturn(nextTradeId);
        when(nextChannel.getMyUserIdentity().getUserName()).thenReturn("me");
        select(banned);
        assertThat(myProfileBanned()).isTrue();
        assertThat(isRequestMediationDisabled()).isTrue();

        JavaFxToolkitExtension.runOnFxThread(() -> controller.setSelectedChannel(nextChannel));

        assertThat(myProfileBanned()).isFalse();
        assertThat(isRequestMediationDisabled()).isFalse();
    }

    // A banned peer sends nothing, so no message of it is held, and the own node sends nothing to it. The screen names
    // the ban of the peer as it names a held message, below the own ban and a held message (rule 1c, peer ban)
    @Test
    void aBanOfThePeerWithoutAHeldMessageIsNamedAboveTheStepsAndHidesTheCauseLine() {
        MuSigTrade trade = tradeIn(MuSigDesktopTestTrades.takersTrade("peer-ban-buyer"),
                MuSigTradeState.BUYER_INITIATED_PAYMENT);
        // Every change after the selection goes through an answer: the cause check of the controller calls the same
        // mock periodically on the FX thread, which a stubbing call on the test thread could hit
        AtomicBoolean peerBanned = new AtomicBoolean(true);
        AtomicBoolean ownBanned = new AtomicBoolean(false);
        AtomicReference<Optional<MuSigHeldPeerMessages>> held = new AtomicReference<>(Optional.empty());
        when(muSigTradeService.isSenderBanned(trade.getPeer().getNetworkId()))
                .thenAnswer(invocation -> peerBanned.get());
        when(muSigTradeService.isMyProfileBanned(trade)).thenAnswer(invocation -> ownBanned.get());
        when(muSigTradeService.findHeldPeerMessages(trade)).thenAnswer(invocation -> held.get());
        VBox built = select(trade);

        assertThat(heldLine()).contains(Res.get("muSig.trade.pending.peerBanned"));
        // A payment or a confirmation moves the own trade while its message does not reach the peer
        assertThat(heldLine().orElseThrow())
                .contains("do not send a payment, and do not confirm or accept anything in this trade")
                .contains("do not reach your trade peer");
        assertThat(showsText(built, "muSig.trade.state.phase3.peerRestriction.fiat")).isFalse();

        // A held message of the peer names the hold, which says more
        held.set(Optional.of(
                new MuSigHeldPeerMessages(MuSigHeldPeerMessageCause.BAN, Set.of(PaymentReceivedMessage_F.class))));
        JavaFxToolkitExtension.runOnFxThread(() -> controller.updateCauseLines());
        assertThat(heldLine()).contains(Res.get("muSig.trade.pending.heldPeerMessage.ban"));

        // The own ban replaces both, as its advice differs
        held.set(Optional.empty());
        ownBanned.set(true);
        JavaFxToolkitExtension.runOnFxThread(() -> controller.updateCauseLines());
        assertThat(heldLine()).isEmpty();
        assertThat(myProfileBanned()).isTrue();

        ownBanned.set(false);
        peerBanned.set(false);
        JavaFxToolkitExtension.runOnFxThread(() -> controller.updateCauseLines());
        assertThat(heldLine()).isEmpty();
        assertThat(showsText(built, "muSig.trade.state.phase3.peerRestriction.fiat")).isTrue();
    }

    // The advice of the peer ban line (do not pay or confirm, request mediation) applies while the trade runs the
    // normal way, for the buyer and the seller. A trade which ended, or which is on the Warning path, sends no more
    // trade message, so a ban of the peer which a moderator adds later is not named there
    @Test
    void theBanOfThePeerIsNamedOnlyWhileTheTradeRunsTheNormalWay() {
        // A fixed order, so that a value which one case leaves behind fails the same case in every run
        List<Map.Entry<MuSigTradeState, Boolean>> namedInState = List.of(
                Map.entry(MuSigTradeState.DEPOSIT_TX_CONFIRMED, true),
                Map.entry(MuSigTradeState.SELLER_RECEIVED_INITIATED_PAYMENT_MESSAGE, true),
                Map.entry(MuSigTradeState.PEERS_WARNING_TX_SEEN, false),
                Map.entry(MuSigTradeState.OWN_WARNING_TX_POSTED, false),
                Map.entry(MuSigTradeState.SELLER_CLOSED_TRADE, false),
                Map.entry(MuSigTradeState.FAILED, false));
        for (Map.Entry<MuSigTradeState, Boolean> stateAndNamed : namedInState) {
            MuSigTradeState state = stateAndNamed.getKey();
            boolean named = stateAndNamed.getValue();
            if (controller != null) {
                JavaFxToolkitExtension.runOnFxThread(() -> controller.onDeactivate());
            }
            MuSigTrade trade = tradeIn(MuSigDesktopTestTrades.makersTrade("peer-ban-" + state.ordinal(), false), state);
            trade.getPeer().setAccountPayload(accountPayload());
            when(muSigTradeService.isSenderBanned(trade.getPeer().getNetworkId())).thenReturn(true);
            selectedStep(trade);

            assertThat(heldLine().isPresent()).as("Peer ban line in %s", state).isEqualTo(named);
        }
    }

    // The contract signature of the maker reaches the taker with message B, which a ban of the maker stops. Without it
    // the node does not send a mediation request, so the peer ban line does not advise one there
    @Test
    void theBanOfThePeerBeforeItsContractSignatureArrivedAdvisesNoMediation() {
        MuSigTrade trade = tradeIn(MuSigDesktopTestTrades.takersTrade("peer-ban-setup"),
                MuSigTradeState.TAKER_INITIALIZED_TRADE);
        when(muSigTradeService.isSenderBanned(trade.getPeer().getNetworkId())).thenReturn(true);
        selectedStep(trade);

        assertThat(heldLine()).contains(Res.get("muSig.trade.pending.peerBanned.setup"));
        assertThat(heldLine().orElseThrow())
                .doesNotContain("Request mediation")
                .contains("mediation is not available")
                .contains("your chat messages do not reach your trade peer");
        // The line below the mediation button, which says that mediation comes once the peer signed, gives way
        assertThat(isRequestMediationDisabled()).isTrue();
        assertThat(isRequestMediationReasonVisible()).isFalse();
    }

    // Without the ban the setup state keeps the line below the disabled mediation button
    @Test
    void theSetupStateWithoutABanExplainsTheDisabledMediationButton() {
        MuSigTrade trade = tradeIn(MuSigDesktopTestTrades.takersTrade("no-ban-setup"),
                MuSigTradeState.TAKER_INITIALIZED_TRADE);
        selectedStep(trade);

        assertThat(isRequestMediationDisabled()).isTrue();
        assertThat(isRequestMediationReasonVisible()).isTrue();
    }

    // A channel without an open trade leaves the phase box with no ban of the trade peer of the trade shown before
    @Test
    void aChannelWithoutAnOpenTradeClearsThePeerBanOfThePhaseBox() {
        MuSigTrade trade = tradeIn(MuSigDesktopTestTrades.takersTrade("peer-ban-then-no-trade"),
                MuSigTradeState.TAKER_INITIALIZED_TRADE);
        when(muSigTradeService.isSenderBanned(trade.getPeer().getNetworkId())).thenReturn(true);
        selectedStep(trade);
        assertThat(isPeerBannedInPhaseBox()).isTrue();

        MuSigOpenTradeChannel channel = mock(MuSigOpenTradeChannel.class, RETURNS_DEEP_STUBS);
        when(channel.getTradeId()).thenReturn("no-open-trade");
        when(muSigTradeService.findOpenTrade("no-open-trade")).thenReturn(Optional.empty());
        JavaFxToolkitExtension.runOnFxThread(() -> controller.setSelectedChannel(channel));

        assertThat(isPeerBannedInPhaseBox()).isFalse();
    }

    // On the Warning path the trade sends no more trade message, so the line of a message which a ban of the peer holds
    // names the hold without the payment and mediation advice, as the peer ban line is not shown there. A restriction
    // holds a message for another reason, so its line stays
    @Test
    void aMessageHeldByABanOfThePeerIsNamedWithoutAdviceOnTheWarningPath() {
        List<Map.Entry<MuSigTradeState, MuSigHeldPeerMessages>> cases = List.of(
                Map.entry(MuSigTradeState.OWN_WARNING_TX_POSTED, new MuSigHeldPeerMessages(
                        MuSigHeldPeerMessageCause.BAN, Set.of(PaymentReceivedMessage_F.class))),
                Map.entry(MuSigTradeState.PEERS_WARNING_TX_SEEN, new MuSigHeldPeerMessages(
                        MuSigHeldPeerMessageCause.BAN, Set.of(PaymentInitiatedMessage_E.class))),
                Map.entry(MuSigTradeState.PEERS_WARNING_TX_SEEN, new MuSigHeldPeerMessages(
                        MuSigHeldPeerMessageCause.RESTRICTION, Set.of(PaymentReceivedMessage_F.class))),
                Map.entry(MuSigTradeState.DEPOSIT_TX_CONFIRMED, new MuSigHeldPeerMessages(
                        MuSigHeldPeerMessageCause.BAN, Set.of(PaymentReceivedMessage_F.class))));
        for (Map.Entry<MuSigTradeState, MuSigHeldPeerMessages> stateAndHeld : cases) {
            MuSigTradeState state = stateAndHeld.getKey();
            MuSigHeldPeerMessages held = stateAndHeld.getValue();
            if (controller != null) {
                JavaFxToolkitExtension.runOnFxThread(() -> controller.onDeactivate());
            }
            MuSigTrade trade = tradeIn(MuSigDesktopTestTrades.makersTrade("held-" + state.ordinal(), false), state);
            trade.getPeer().setAccountPayload(accountPayload());
            when(muSigTradeService.isSenderBanned(trade.getPeer().getNetworkId())).thenReturn(true);
            when(muSigTradeService.findHeldPeerMessages(trade)).thenReturn(Optional.of(held));
            selectedStep(trade);

            String line = heldLine().orElseThrow();
            if (state.isWarningState() && held.cause() == MuSigHeldPeerMessageCause.BAN) {
                assertThat(line).as("Held line in %s", state)
                        .isEqualTo(Res.get("muSig.trade.pending.heldPeerMessage.ban.warningPath"))
                        .doesNotContain("mediation")
                        .doesNotContain("payment")
                        .doesNotContain("confirm");
            } else {
                assertThat(line).as("Held line in %s", state)
                        .isEqualTo(MuSigTradeStateController.heldPeerMessageText(held));
            }
        }
    }

    private String ownWarningTxText() {
        AtomicReference<String> text = new AtomicReference<>();
        JavaFxToolkitExtension.runOnFxThread(() -> text.set(controller.getModel().getShowOwnWarningTx().get()
                ? controller.getModel().getOwnWarningTxText().get()
                : null));
        return text.get();
    }

    private boolean isRequestMediationDisabled() {
        AtomicBoolean disabled = new AtomicBoolean();
        JavaFxToolkitExtension.runOnFxThread(() -> disabled.set(controller.getMuSigTradePhaseBox()
                .isRequestMediationDisabled()));
        return disabled.get();
    }

    private boolean isRequestMediationReasonVisible() {
        AtomicBoolean visible = new AtomicBoolean();
        JavaFxToolkitExtension.runOnFxThread(() -> visible.set(controller.getMuSigTradePhaseBox()
                .isRequestMediationReasonVisible()));
        return visible.get();
    }

    private boolean isPeerBannedInPhaseBox() {
        AtomicBoolean banned = new AtomicBoolean();
        JavaFxToolkitExtension.runOnFxThread(() -> banned.set(controller.getMuSigTradePhaseBox().isPeerBanned()));
        return banned.get();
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

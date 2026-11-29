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

import bisq.account.accounts.crypto.CryptoAssetAccountPayload;
import bisq.chat.mu_sig.open_trades.MuSigOpenTradeChannel;
import bisq.desktop.main.content.mu_sig.MuSigDesktopTestTrades;
import bisq.desktop.testutil.JavaFxToolkitExtension;
import bisq.desktop.testutil.ViewSnapshots;
import bisq.i18n.Res;
import bisq.trade.TradeRestrictedException;
import bisq.trade.mu_sig.MuSigCustomPayoutSignaturePendingException;
import bisq.trade.mu_sig.MuSigPeerAccountDataMissingException;
import bisq.trade.mu_sig.MuSigTrade;
import bisq.trade.mu_sig.MuSigWarningPathException;
import bisq.trade.mu_sig.events.seller.PaymentReceiptConfirmedEvent;
import javafx.scene.Scene;
import javafx.scene.control.Label;
import javafx.scene.layout.StackPane;
import javafx.stage.Stage;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.parallel.ResourceAccessMode;
import org.junit.jupiter.api.parallel.ResourceLock;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

// BU-42: the seller confirms the receipt, which cannot be taken back, only after a question
@ExtendWith(JavaFxToolkitExtension.class)
@ResourceLock(value = "Transitions.settingsService", mode = ResourceAccessMode.READ_WRITE)
class MuSigState3aSellerConfirmPaymentReceiptTest {
    private final List<MuSigState3aSellerConfirmPaymentReceipt.Controller> activatedControllers = new ArrayList<>();
    private MuSigTradeStepTestSupport support;
    private MuSigTrade trade;

    @BeforeEach
    void setUp() {
        JavaFxToolkitExtension.runOnFxThread(() -> support = new MuSigTradeStepTestSupport());
        trade = MuSigDesktopTestTrades.sellingTakersTrade("seller-step-offer");
        trade.getPeer().setAccountPayload(MuSigState2BuyerSendPaymentTest.sellersAccountPayload());
    }

    @AfterEach
    void tearDown() {
        JavaFxToolkitExtension.runOnFxThread(() -> {
            activatedControllers.forEach(MuSigState3aSellerConfirmPaymentReceipt.Controller::onDeactivate);
            support.close();
        });
    }

    @Test
    void noOnTheQuestionDoesNotConfirmTheReceipt() throws Exception {
        JavaFxToolkitExtension.runOnFxThread(() -> {
            MuSigState3aSellerConfirmPaymentReceipt.Controller controller = activatedController();
            controller.onPaymentReceiptConfirmed();
            assertThat(support.popupTexts()).contains(Res.get("muSig.trade.state.phase3a.confirmPaymentReceipt.popup",
                    controller.model.getFormattedNonBtcAmount()));
        });
        support.firePopupButton(Res.get("confirmation.no"));

        verify(support.muSigTradeService, never()).paymentReceiptConfirmed(any());
    }

    @Test
    void yesConfirmsTheReceiptOnce() throws Exception {
        JavaFxToolkitExtension.runOnFxThread(() -> {
            activatedController().onPaymentReceiptConfirmed();
        });
        support.firePopupButton(Res.get("confirmation.yes"));

        verify(support.muSigTradeService, times(1)).paymentReceiptConfirmed(trade);
    }

    // The domain refuses the receipt without the buyer's account data as well (deposit-confirmation.md rule 9)
    @Test
    void aRefusalOfTheDomainForMissingAccountDataShowsTheMissingDataText() throws Exception {
        doThrow(new MuSigPeerAccountDataMissingException("refused in the test"))
                .when(support.muSigTradeService).paymentReceiptConfirmed(trade);

        JavaFxToolkitExtension.runOnFxThread(() -> activatedController().onPaymentReceiptConfirmed());
        support.firePopupButton(Res.get("confirmation.yes"));

        support.awaitPopupText(Res.get("muSig.trade.state.phase3a.buyersAccountMissing.seller"));
        verify(support.muSigTradeService, times(1)).paymentReceiptConfirmed(trade);
        support.firePopupButton(Res.get("action.close"));
    }

    // Without the buyer's account data the seller cannot check who paid, so the irreversible step stays disabled
    // musigd may hold the seller's custom payout signature, and then refuses the Swap Tx signature: the domain refuses
    // the receipt until the replay recorded it, and the seller learns why (custom-payout-settlement.md)
    @Test
    void aRefusalWhileMusigdMayHoldACustomPayoutSignatureShowsWhy() throws Exception {
        doThrow(new MuSigCustomPayoutSignaturePendingException("refused in the test"))
                .when(support.muSigTradeService).paymentReceiptConfirmed(trade);

        JavaFxToolkitExtension.runOnFxThread(() -> activatedController().onPaymentReceiptConfirmed());
        support.firePopupButton(Res.get("confirmation.yes"));

        support.awaitPopupText(Res.get("muSig.trade.state.phase3a.customPayoutSignaturePending"));
        JavaFxToolkitExtension.runOnFxThread(() -> ViewSnapshots.writePopupIfRequested(support.popupScene(),
                "mu-sig-seller-receipt-signature-pending-popup"));
        verify(support.muSigTradeService, times(1)).paymentReceiptConfirmed(trade);
        support.firePopupButton(Res.get("action.close"));
    }

    // A market whose base is not Bitcoin takes its own layout while the data is missing, so that the layout does not
    // change when the data arrives, and names the peer as its texts do: the seller of XMR, who pays the XMR
    @Test
    void aMissingPeerAccountInACryptoMarketShowsTheLayoutOfTheMarket() {
        MuSigTrade xmrTrade = MuSigDesktopTestTrades.xmrTakersTrade("seller-step-xmr-missing", false);

        JavaFxToolkitExtension.runOnFxThread(() -> {
            MuSigState3aSellerConfirmPaymentReceipt.Controller controller = shownController(xmrTrade);

            assertThat(controller.model.isFiatAccount()).isFalse();
            assertThat(controller.getView().buyersAccountData().isVisible()).isFalse();
            assertThat(controller.getView().verifyBuyersAccountInfo().isVisible()).isFalse();
            assertThat(controller.getView().verifyReceiptInfo().isVisible()).isFalse();
            assertThat(controller.getView().accountDataWaitInfo().isVisible()).isTrue();
            assertThat(controller.getView().accountDataWaitInfo().textProperty().get())
                    .isEqualTo(Res.get("muSig.trade.state.phase3a.buyersAccountMissing.seller.crypto"));
            assertThat(controller.getView().confirmPaymentReceiptButton().isDisabled()).isTrue();
        });
    }

    // The XMR comes to the address of the user's own account: the peer's address is the one the peer receives at
    @Test
    void theDataInACryptoMarketKeepsTheLayoutAndAsksForTheOwnAddress() {
        MuSigTrade xmrTrade = MuSigDesktopTestTrades.xmrTakersTrade("seller-step-xmr-data", false);
        xmrTrade.getPeer().setAccountPayload(cryptoAccountPayload("44PeersAddress"));
        xmrTrade.getMyself().setAccountPayload(cryptoAccountPayload("44OwnAddress"));

        JavaFxToolkitExtension.runOnFxThread(() -> {
            MuSigState3aSellerConfirmPaymentReceipt.Controller controller = shownController(xmrTrade);

            assertThat(controller.model.isFiatAccount()).isFalse();
            assertThat(controller.getView().buyersAccountData().isVisible()).isFalse();
            assertThat(controller.getView().accountDataWaitInfo().isVisible()).isFalse();
            assertThat(controller.getView().verifyReceiptInfo().isVisible()).isTrue();
            assertThat(controller.getView().verifyReceiptInfo().textProperty().get())
                    .isEqualTo(Res.get("muSig.trade.state.phase3a.verifyReceipt.account.crypto", "XMR", "44OwnAddress"))
                    .doesNotContain("44PeersAddress");
            assertThat(controller.getView().confirmPaymentReceiptButton().isDisabled()).isFalse();
        });
    }

    // Only a damaged store loses the own account data; the question then names no address of the peer
    @Test
    void theQuestionInACryptoMarketWithoutTheOwnAddressNamesNoAddressOfThePeer() {
        MuSigTrade xmrTrade = MuSigDesktopTestTrades.xmrTakersTrade("seller-step-xmr-no-own-data", false);
        xmrTrade.getPeer().setAccountPayload(cryptoAccountPayload("44PeersAddress"));

        JavaFxToolkitExtension.runOnFxThread(() -> {
            MuSigState3aSellerConfirmPaymentReceipt.Controller controller = shownController(xmrTrade);

            assertThat(controller.getView().verifyReceiptInfo().textProperty().get())
                    .isEqualTo(Res.get("muSig.trade.state.phase3a.verifyReceipt.account.crypto", "XMR",
                            Res.get("data.na")));
        });
    }

    private static CryptoAssetAccountPayload cryptoAccountPayload(String address) {
        CryptoAssetAccountPayload payload = mock(CryptoAssetAccountPayload.class, RETURNS_DEEP_STUBS);
        when(payload.getAddress()).thenReturn(address);
        return payload;
    }

    @Test
    void aMissingPeerAccountDisablesTheConfirmation() {
        MuSigTrade tradeWithoutPeersAccount = MuSigDesktopTestTrades.sellingTakersTrade("seller-step-missing-account");

        JavaFxToolkitExtension.runOnFxThread(() -> {
            MuSigState3aSellerConfirmPaymentReceipt.Controller controller = shownController(tradeWithoutPeersAccount);

            assertThat(controller.model.getConfirmPaymentReceiptButtonDisabled().get()).isTrue();
            // A wait shown as information and not as an error (deposit-confirmation.md rule 9)
            assertThat(controller.model.isPeersAccountDataMissing()).isTrue();
            assertThat(controller.getView().accountDataWaitInfo().isVisible()).isTrue();
            assertThat(controller.getView().accountDataWaitInfo().textProperty().get())
                    .isEqualTo(Res.get("muSig.trade.state.phase3a.buyersAccountMissing.seller"));
            assertThat(controller.model.getBuyersAccountData())
                    .isEqualTo(Res.get("muSig.trade.details.dataNotYetProvided"));
            assertThat(controller.getView().confirmPaymentReceiptButton().isDisabled()).isTrue();
            assertThat(controller.getView().buyersAccountData().getIconButton().isVisible()).isFalse();
            assertThat(controller.getView().verifyReceiptInfo().isVisible()).isFalse();
            // Nothing to compare with the receipt yet
            assertThat(controller.getView().verifyBuyersAccountInfo().isVisible()).isFalse();
            ViewSnapshots.writeIfRequested(controller.getView().getRoot().getScene(),
                    "trade-receipt-step-buyer-account-missing");
        });
    }

    @Test
    void aMissingPeerAccountRefusesTheHandlerEvenWhenItIsCalled() throws Exception {
        MuSigTrade tradeWithoutPeersAccount = MuSigDesktopTestTrades.sellingTakersTrade("seller-step-missing-handler");

        JavaFxToolkitExtension.runOnFxThread(() -> {
            MuSigState3aSellerConfirmPaymentReceipt.Controller controller =
                    new MuSigState3aSellerConfirmPaymentReceipt(support.serviceProvider, tradeWithoutPeersAccount,
                            channel()).getController();
            controller.onActivate();
            controller.onPaymentReceiptConfirmed();

            assertThat(support.numPopups()).isZero();
        });

        verify(support.muSigTradeService, never()).paymentReceiptConfirmed(any());
    }

    @Test
    void aKnownPeerAccountAllowsTheConfirmation() {
        JavaFxToolkitExtension.runOnFxThread(() -> {
            MuSigState3aSellerConfirmPaymentReceipt.Controller controller = shownController(trade);

            assertThat(controller.model.isPeersAccountDataMissing()).isFalse();
            assertThat(controller.getView().accountDataWaitInfo().isVisible()).isFalse();
            assertThat(controller.getView().confirmPaymentReceiptButton().isDisabled()).isFalse();
            assertThat(controller.getView().buyersAccountData().getIconButton().isVisible()).isTrue();
            assertThat(controller.getView().verifyReceiptInfo().isVisible()).isTrue();
            assertThat(controller.getView().verifyBuyersAccountInfo().isVisible()).isTrue();
        });
    }

    // BU-91: a Warning Tx of either trader ends the trade on the chain, so the seller must not release its side. The
    // status can come while the step is shown, and the handler refuses also when it is called with the disabled button
    @Test
    void aWarningTxOfEitherTraderDisablesTheConfirmation() throws Exception {
        for (String warningState : List.of("BuyersWarning", "SellersWarning")) {
            trade.setDaemonTradeStatus(MuSigState2BuyerSendPaymentTest.liveStatus("SellerReadyToRelease"));
            JavaFxToolkitExtension.runOnFxThread(() -> {
                MuSigState3aSellerConfirmPaymentReceipt.Controller controller = shownController(trade);
                assertThat(controller.getView().confirmPaymentReceiptButton().isDisabled()).isFalse();
                assertThat(controller.getView().warningPathHint().isVisible()).isFalse();

                trade.setDaemonTradeStatus(MuSigState2BuyerSendPaymentTest.liveStatus(warningState));

                assertThat(controller.getView().confirmPaymentReceiptButton().isDisabled()).as(warningState).isTrue();
                // A disabled button shows no tooltip, so the reason is shown next to it
                assertThat(controller.getView().warningPathHint().isVisible()).as(warningState).isTrue();
                assertThat(controller.getView().warningPathHint().getText()).contains("Warning transaction");
                // The shown step is a window of its own; the handler opens no question
                int windows = support.numPopups();
                controller.onPaymentReceiptConfirmed();
                assertThat(support.numPopups()).isEqualTo(windows);
                controller.onDeactivate();
            });
        }

        verify(support.muSigTradeService, never()).paymentReceiptConfirmed(any());
    }

    // The status changed while the question was shown; the domain refuses the step, and the step says why
    @Test
    void aRefusalOfTheDomainOnTheWarningPathShowsWhy() throws Exception {
        doThrow(new MuSigWarningPathException("refused in the test"))
                .when(support.muSigTradeService).paymentReceiptConfirmed(trade);

        JavaFxToolkitExtension.runOnFxThread(() -> activatedController().onPaymentReceiptConfirmed());
        support.firePopupButton(Res.get("confirmation.yes"));

        support.awaitPopupText(Res.get("muSig.trade.state.paymentStep.warningPath"));
        support.firePopupButton(Res.get("action.close"));
    }

    // trade-restrictions.md rule 1b: a restriction which begins after the trade service accepted the receipt confirmation
    // refuses the step later, in the protocol, and the trade keeps its state. The step, which is still shown, says
    // that the confirmation may not have been sent
    @Test
    void aRestrictionAfterTheAcceptedReceiptConfirmationShowsTheRefusal() throws Exception {
        AtomicBoolean restricted = new AtomicBoolean();
        when(support.muSigTradeService.isTradeRestricted()).thenAnswer(invocation -> restricted.get());
        MuSigState3aSellerConfirmPaymentReceipt.Controller controller = acceptedController(trade);
        JavaFxToolkitExtension.runOnFxThread(() -> {
            controller.checkRefusalByRestriction();
            assertThat(controller.model.getRestrictedConfirmationHint().get()).isNull();
        });

        restricted.set(true);
        JavaFxToolkitExtension.runOnFxThread(() -> {
            controller.checkRefusalByRestriction();
            assertThat(controller.model.getRestrictedConfirmationHint().get())
                    .isEqualTo(Res.get("muSig.trade.state.phase3a.restrictedConfirmation.refused"));
        });

        // After the end of the restriction the line still tells what to do
        restricted.set(false);
        JavaFxToolkitExtension.runOnFxThread(() -> {
            controller.checkRefusalByRestriction();
            assertThat(controller.model.getRestrictedConfirmationHint().get())
                    .isEqualTo(Res.get("muSig.trade.state.phase3a.restrictedConfirmation.refused"));
        });
    }

    // A kept step stays in the event queue, and the end of the restriction runs it. While the restriction lasts the
    // user is told not to confirm again, and the button is disabled, as a click would post a second trade log line.
    // Once the restriction has ended the kept step runs, and the trade alert speaks for it if it fails again
    @Test
    void aKeptStepUnderARestrictionSaysThatItRunsByItselfAndDisablesTheButtonUntilTheRestrictionEnds()
            throws Exception {
        AtomicBoolean restricted = new AtomicBoolean(true);
        when(support.muSigTradeService.isTradeRestricted()).thenAnswer(invocation -> restricted.get());
        when(support.muSigTradeService.isStepKept(trade, PaymentReceiptConfirmedEvent.class)).thenReturn(true);
        MuSigState3aSellerConfirmPaymentReceipt.Controller controller = acceptedController(trade);
        JavaFxToolkitExtension.runOnFxThread(() -> {
            controller.checkRefusalByRestriction();
            assertThat(controller.model.getRestrictedConfirmationHint().get())
                    .isEqualTo(Res.get("muSig.trade.state.phase3a.restrictedConfirmation.kept"));
            assertThat(controller.model.getConfirmPaymentReceiptButtonDisabled().get()).isTrue();
            // The Enter key of the default button reaches the handler also while the button is disabled
            controller.onPaymentReceiptConfirmed();
            assertThat(support.popupTexts()).isEmpty();
        });

        restricted.set(false);
        JavaFxToolkitExtension.runOnFxThread(() -> {
            controller.checkRefusalByRestriction();
            assertThat(controller.model.getRestrictedConfirmationHint().get()).isNull();
            assertThat(controller.model.getConfirmPaymentReceiptButtonDisabled().get()).isFalse();
        });
    }

    // Without an accepted receipt confirmation there is nothing the protocol refused: a restriction at the click is refused by
    // the trade service with its popup
    @Test
    void aRestrictionWithoutAnAcceptedReceiptConfirmationShowsNoRefusal() {
        when(support.muSigTradeService.isTradeRestricted()).thenReturn(true);
        JavaFxToolkitExtension.runOnFxThread(() -> {
            MuSigState3aSellerConfirmPaymentReceipt.Controller controller = activatedController();
            controller.checkRefusalByRestriction();
            assertThat(controller.model.getRestrictedConfirmationHint().get()).isNull();
            assertThat(controller.isRefusalCheckRunning()).isFalse();
        });
    }

    // The trade service refuses the click under a restriction with its own popup; the step does not add the hint of
    // a later refusal on top of it
    @Test
    void aClickWhichTheServiceRefusesForARestrictionShowsNoRefusalHint() throws Exception {
        doThrow(TradeRestrictedException.haltTrading()).when(support.muSigTradeService).paymentReceiptConfirmed(trade);
        AtomicReference<MuSigState3aSellerConfirmPaymentReceipt.Controller> controller = new AtomicReference<>();
        JavaFxToolkitExtension.runOnFxThread(() -> {
            controller.set(activatedController());
            controller.get().onPaymentReceiptConfirmed();
        });
        support.firePopupButton(Res.get("confirmation.yes"));
        support.awaitPopupText(Res.get("trade.error.tradingHalted"));
        support.firePopupButton(Res.get("action.close"));

        when(support.muSigTradeService.isTradeRestricted()).thenReturn(true);
        JavaFxToolkitExtension.runOnFxThread(() -> {
            controller.get().checkRefusalByRestriction();
            assertThat(controller.get().model.getRestrictedConfirmationHint().get()).isNull();
            assertThat(controller.get().isRefusalCheckRunning()).isFalse();
        });
    }

    // The periodic check runs from the accepted confirmation until the step is left
    @Test
    void theRefusalCheckStopsWhenTheStepIsDeactivated() throws Exception {
        MuSigState3aSellerConfirmPaymentReceipt.Controller controller = acceptedController(trade);
        JavaFxToolkitExtension.runOnFxThread(() -> {
            assertThat(controller.isRefusalCheckRunning()).isTrue();
            controller.onDeactivate();
            activatedControllers.remove(controller);
            assertThat(controller.isRefusalCheckRunning()).isFalse();
        });
    }

    // The line of a restriction after the accepted confirmation is shown in full under the button, in both forms
    @Test
    void theRestrictedConfirmationLineIsShownInFull() throws Exception {
        when(support.muSigTradeService.isTradeRestricted()).thenReturn(true);
        AtomicBoolean keptStep = new AtomicBoolean();
        when(support.muSigTradeService.isStepKept(trade, PaymentReceiptConfirmedEvent.class)).thenAnswer(invocation -> keptStep.get());
        for (boolean kept : List.of(false, true)) {
            keptStep.set(kept);
            AtomicReference<MuSigState3aSellerConfirmPaymentReceipt.Controller> controller = new AtomicReference<>();
            JavaFxToolkitExtension.runOnFxThread(() -> {
                controller.set(shownController(trade));
                controller.get().onPaymentReceiptConfirmed();
            });
            support.firePopupButton(Res.get("confirmation.yes"));
            JavaFxToolkitExtension.runOnFxThread(() -> {
                controller.get().checkRefusalByRestriction();
                Scene scene = controller.get().getView().getRoot().getScene();
                ViewSnapshots.layout(scene);
                Label hint = controller.get().getView().refusedByRestrictionHint();
                assertThat(hint.getText()).isEqualTo(Res.get("muSig.trade.state.phase3a.restrictedConfirmation."
                        + (kept ? "kept" : "refused")));
                assertThat(hint.isVisible()).isTrue();
                assertThat(ViewSnapshots.isShownInFull(hint)).isTrue();
                assertThat(ViewSnapshots.isInside(hint, scene)).isTrue();
                assertThat(controller.get().getView().confirmPaymentReceiptButton().isDisabled()).isEqualTo(kept);
                ViewSnapshots.writeIfRequested(scene, "trade-receipt-step-restricted-confirmation-" + (kept ? "kept" : "refused"));
            });
        }
    }

    // Accepted by the mocked trade service, which returns without a refusal
    private MuSigState3aSellerConfirmPaymentReceipt.Controller acceptedController(MuSigTrade trade) throws Exception {
        AtomicReference<MuSigState3aSellerConfirmPaymentReceipt.Controller> controller = new AtomicReference<>();
        JavaFxToolkitExtension.runOnFxThread(() -> {
            controller.set(activatedController(trade));
            controller.get().onPaymentReceiptConfirmed();
        });
        support.firePopupButton(Res.get("confirmation.yes"));
        verify(support.muSigTradeService, times(1)).paymentReceiptConfirmed(trade);
        return controller.get();
    }

    // The view is added to a shown window, which activates the controller
    private MuSigState3aSellerConfirmPaymentReceipt.Controller shownController(MuSigTrade trade) {
        MuSigState3aSellerConfirmPaymentReceipt.Controller controller =
                new MuSigState3aSellerConfirmPaymentReceipt(support.serviceProvider, trade, channel()).getController();
        Stage stage = ViewSnapshots.show(new StackPane(), "bisq-content-bg", 900, 520);
        ((StackPane) stage.getScene().getRoot()).getChildren().add(controller.getView().getRoot());
        ViewSnapshots.layout(stage.getScene());
        // Deactivated in tearDown also when an assertion fails, which stops the periodic check
        activatedControllers.add(controller);
        return controller;
    }

    private MuSigState3aSellerConfirmPaymentReceipt.Controller activatedController() {
        return activatedController(trade);
    }

    // Deactivated in tearDown, which stops the periodic check of an accepted confirmation
    private MuSigState3aSellerConfirmPaymentReceipt.Controller activatedController(MuSigTrade trade) {
        MuSigState3aSellerConfirmPaymentReceipt.Controller controller = new MuSigState3aSellerConfirmPaymentReceipt(support.serviceProvider, trade, channel()).getController();
        controller.onActivate();
        activatedControllers.add(controller);
        return controller;
    }

    private static MuSigOpenTradeChannel channel() {
        MuSigOpenTradeChannel channel = mock(MuSigOpenTradeChannel.class, RETURNS_DEEP_STUBS);
        when(channel.getMyUserIdentity().getUserName()).thenReturn("me");
        return channel;
    }
}

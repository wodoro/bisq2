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
import bisq.common.mu_sig.MusigdOutcome;
import bisq.common.mu_sig.MusigdReason;
import bisq.common.observable.Observable;
import bisq.desktop.common.Transitions;
import bisq.desktop.main.content.mu_sig.MuSigDesktopTestTrades;
import bisq.desktop.testutil.JavaFxToolkitExtension;
import bisq.desktop.testutil.ViewSnapshots;
import bisq.i18n.Res;
import bisq.settings.SettingsService;
import bisq.trade.TradeRestrictedException;
import bisq.trade.mu_sig.MuSigCustomPayoutSignaturePendingException;
import bisq.trade.mu_sig.MuSigDaemonProblem;
import bisq.trade.mu_sig.MuSigDaemonTradeStatus;
import bisq.trade.mu_sig.MuSigDepositTxNotConfirmedException;
import bisq.trade.mu_sig.MuSigDepositTxStatus;
import bisq.trade.mu_sig.MuSigLateReleaseException;
import bisq.trade.mu_sig.MuSigPeerAccountDataMissingException;
import bisq.trade.mu_sig.MuSigSellerReleaseTiming.Assessment;
import bisq.trade.mu_sig.MuSigSellerReleaseTiming;
import bisq.trade.mu_sig.MuSigStepDecision;
import bisq.trade.mu_sig.MuSigTrade;
import bisq.trade.mu_sig.MuSigWarningPathException;
import bisq.trade.mu_sig.events.seller.PaymentReceiptConfirmedEvent;
import javafx.scene.Scene;
import javafx.scene.control.Label;
import javafx.scene.input.KeyCode;
import javafx.scene.layout.StackPane;
import javafx.stage.Stage;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.parallel.ResourceAccessMode;
import org.junit.jupiter.api.parallel.ResourceLock;
import org.testfx.util.WaitForAsyncUtils;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

import static bisq.trade.mu_sig.MuSigSellerReleaseTiming.NO_LATE_ACKNOWLEDGEMENT;
import static bisq.trade.mu_sig.MuSigSellerReleaseTiming.Stage.CONFLICTED;
import static bisq.trade.mu_sig.MuSigSellerReleaseTiming.Stage.DEADLINE_AHEAD;
import static bisq.trade.mu_sig.MuSigSellerReleaseTiming.Stage.DEADLINE_NEAR;
import static bisq.trade.mu_sig.MuSigSellerReleaseTiming.Stage.ON_TIME;
import static bisq.trade.mu_sig.MuSigSellerReleaseTiming.Stage.PAST_CUTOFF;
import static bisq.trade.mu_sig.MuSigSellerReleaseTiming.Stage.RELEASED_IN_DAEMON;
import static bisq.trade.mu_sig.MuSigSellerReleaseTiming.Stage.REORGED_BACK;
import static bisq.trade.mu_sig.MuSigSellerReleaseTiming.Stage.UNKNOWN;
import static bisq.trade.mu_sig.MuSigSellerReleaseTiming.Stage.WARNING_DUE;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

// The seller confirms the receipt, which cannot be taken back, only after a question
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

        verify(support.muSigTradeService, never()).paymentReceiptConfirmed(any(), any());
    }

    @Test
    void yesConfirmsTheReceiptOnce() throws Exception {
        JavaFxToolkitExtension.runOnFxThread(() -> {
            activatedController().onPaymentReceiptConfirmed();
        });
        support.firePopupButton(Res.get("confirmation.yes"));

        verify(support.muSigTradeService, times(1)).paymentReceiptConfirmed(trade, NO_LATE_ACKNOWLEDGEMENT);
    }

    // The domain refuses the receipt without the buyer's account data as well (deposit-confirmation.md rule 9)
    @Test
    void aRefusalOfTheDomainForMissingAccountDataShowsTheMissingDataText() throws Exception {
        doThrow(new MuSigPeerAccountDataMissingException("refused in the test"))
                .when(support.muSigTradeService).paymentReceiptConfirmed(trade, NO_LATE_ACKNOWLEDGEMENT);

        JavaFxToolkitExtension.runOnFxThread(() -> activatedController().onPaymentReceiptConfirmed());
        support.firePopupButton(Res.get("confirmation.yes"));

        support.awaitPopupText(Res.get("muSig.trade.state.phase3a.buyersAccountMissing.seller"));
        verify(support.muSigTradeService, times(1)).paymentReceiptConfirmed(trade, NO_LATE_ACKNOWLEDGEMENT);
        support.firePopupButton(Res.get("action.close"));
    }

    // Without the buyer's account data the seller cannot check who paid, so the irreversible step stays disabled
    // musigd may hold the seller's custom payout signature, and then refuses the Swap Tx signature: the domain refuses
    // the receipt until the replay recorded it, and the seller learns why (custom-payout-settlement.md)
    @Test
    void aRefusalWhileMusigdMayHoldACustomPayoutSignatureShowsWhy() throws Exception {
        doThrow(new MuSigCustomPayoutSignaturePendingException("refused in the test"))
                .when(support.muSigTradeService).paymentReceiptConfirmed(trade, NO_LATE_ACKNOWLEDGEMENT);

        JavaFxToolkitExtension.runOnFxThread(() -> activatedController().onPaymentReceiptConfirmed());
        support.firePopupButton(Res.get("confirmation.yes"));

        support.awaitPopupText(Res.get("muSig.trade.state.phase3a.customPayoutSignaturePending"));
        JavaFxToolkitExtension.runOnFxThread(() -> ViewSnapshots.writePopupIfRequested(support.popupScene(),
                "mu-sig-seller-receipt-signature-pending-popup"));
        verify(support.muSigTradeService, times(1)).paymentReceiptConfirmed(trade, NO_LATE_ACKNOWLEDGEMENT);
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

        verify(support.muSigTradeService, never()).paymentReceiptConfirmed(any(), any());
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

    // A Warning Tx of either trader ends the trade on the chain, so the seller must not release its side. The
    // status can come while the step is shown, and the handler refuses also when it is called with the disabled button
    @Test
    void aWarningTxOfEitherTraderDisablesTheConfirmation() throws Exception {
        for (String warningState : List.of("BuyersWarning", "SellersWarning")) {
            trade.setDaemonTradeStatus(MuSigState2BuyerSendPaymentTest.liveStatus("SellerReadyToRelease"));
            JavaFxToolkitExtension.runOnFxThread(() -> {
                MuSigState3aSellerConfirmPaymentReceipt.Controller controller = shownController(trade);
                assertThat(controller.getView().confirmPaymentReceiptButton().isDisabled()).isFalse();
                assertThat(controller.getView().warningPathHint().isVisible()).isFalse();
                assertThat(controller.getView().headline().textProperty().get())
                        .isEqualTo(Res.get("muSig.trade.state.phase3a.headline",
                                controller.model.getFormattedNonBtcAmount()));
                assertThat(controller.getView().confirmPaymentReceiptButton().getAccessibleHelp()).isNull();

                trade.setDaemonTradeStatus(MuSigState2BuyerSendPaymentTest.liveStatus(warningState));

                assertThat(controller.getView().confirmPaymentReceiptButton().isDisabled()).as(warningState).isTrue();
                // A disabled button shows no tooltip, so the reason is shown next to it
                assertThat(controller.getView().warningPathHint().isVisible()).as(warningState).isTrue();
                assertThat(controller.getView().warningPathHint().getText()).contains("Warning transaction");
                // The headline no longer asks to confirm the receipt
                assertThat(controller.getView().headline().textProperty().get()).as(warningState)
                        .isEqualTo(Res.get("muSig.trade.state.paymentStep.warningPath.headline"));
                // A screen reader reads the reason with the disabled button
                assertThat(controller.getView().confirmPaymentReceiptButton().getAccessibleHelp()).as(warningState)
                        .isEqualTo(controller.getView().warningPathHint().getText());
                // The shown step is a window of its own; the handler opens no question
                int windows = support.numPopups();
                controller.onPaymentReceiptConfirmed();
                assertThat(support.numPopups()).isEqualTo(windows);
                controller.onDeactivate();
            });
        }

        verify(support.muSigTradeService, never()).paymentReceiptConfirmed(any(), any());
    }

    // The status changed while the question was shown; the domain refuses the step, and the step says why
    @Test
    void aRefusalOfTheDomainOnTheWarningPathShowsWhy() throws Exception {
        doThrow(new MuSigWarningPathException("refused in the test"))
                .when(support.muSigTradeService).paymentReceiptConfirmed(trade, NO_LATE_ACKNOWLEDGEMENT);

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
            assertThat(controller.model.getConfirmPaymentReceiptButtonDisabled().get()).isTrue();
        });

        restricted.set(true);
        JavaFxToolkitExtension.runOnFxThread(() -> {
            controller.checkRefusalByRestriction();
            assertThat(controller.model.getRestrictedConfirmationHint().get())
                    .isEqualTo(Res.get("muSig.trade.state.phase3a.restrictedConfirmation.refused"));
        });

        // After the end of the restriction the line still tells what to do, and the seller can confirm again
        restricted.set(false);
        JavaFxToolkitExtension.runOnFxThread(() -> {
            controller.checkRefusalByRestriction();
            assertThat(controller.model.getRestrictedConfirmationHint().get())
                    .isEqualTo(Res.get("muSig.trade.state.phase3a.restrictedConfirmation.refused"));
            assertThat(controller.model.getConfirmPaymentReceiptButtonDisabled().get()).isFalse();
        });
    }

    // A kept step stays in the event queue, and the end of the restriction runs it. While the restriction lasts the
    // user is told not to confirm again, and the button is disabled, as a click would post a second trade log line.
    // Once the restriction has ended the kept step runs, and the trade alert speaks for it if it fails again. The
    // button stays disabled after the restriction, as the sent confirmation is still under way
    @Test
    void aKeptStepUnderARestrictionSaysThatItRunsByItselfAndKeepsTheButtonDisabled() throws Exception {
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
            assertThat(controller.model.getConfirmPaymentReceiptButtonDisabled().get()).isTrue();
        });
    }

    // Under a restriction the trade cannot follow the Warning path, so the step keeps its line of the restriction
    // while the Warning hint shows. Both texts of that line say that the confirmation still counts, which is untrue
    // on the Warning path, so only the Warning hint is shown
    @Test
    void theLineOfARestrictionIsHiddenWhileTheWarningPathHintShows() throws Exception {
        when(support.muSigTradeService.isTradeRestricted()).thenReturn(true);
        AtomicBoolean keptStep = new AtomicBoolean();
        when(support.muSigTradeService.isStepKept(trade, PaymentReceiptConfirmedEvent.class)).thenAnswer(invocation -> keptStep.get());
        for (boolean kept : List.of(false, true)) {
            keptStep.set(kept);
            trade.setDaemonTradeStatus(MuSigState2BuyerSendPaymentTest.liveStatus("SellerReadyToRelease"));
            AtomicReference<MuSigState3aSellerConfirmPaymentReceipt.Controller> controller = new AtomicReference<>();
            JavaFxToolkitExtension.runOnFxThread(() -> {
                controller.set(shownController(trade));
                controller.get().onPaymentReceiptConfirmed();
            });
            support.firePopupButton(Res.get("confirmation.yes"));
            JavaFxToolkitExtension.runOnFxThread(() -> {
                trade.setDaemonTradeStatus(MuSigState2BuyerSendPaymentTest.liveStatus("BuyersWarning"));
                controller.get().checkRefusalByRestriction();
                ViewSnapshots.layout(controller.get().getView().getRoot().getScene());
                assertThat(controller.get().model.getRestrictedConfirmationHint().get()).as("kept=" + kept).isNotNull();
                assertThat(controller.get().getView().warningPathHint().isVisible()).as("kept=" + kept).isTrue();
                Label hint = controller.get().getView().refusedByRestrictionHint();
                assertThat(hint.isVisible()).as("kept=" + kept).isFalse();
                assertThat(hint.isManaged()).as("kept=" + kept).isFalse();
                assertThat(controller.get().getView().confirmPaymentReceiptButton().getAccessibleHelp())
                        .isEqualTo(controller.get().getView().warningPathHint().getText());
                controller.get().onDeactivate();
            });
        }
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
        doThrow(TradeRestrictedException.haltTrading()).when(support.muSigTradeService)
                .paymentReceiptConfirmed(trade, NO_LATE_ACKNOWLEDGEMENT);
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
                // A disabled button shows no tooltip; a screen reader reads the line with the button
                assertThat(controller.get().getView().confirmPaymentReceiptButton().getAccessibleHelp())
                        .isEqualTo(hint.getText());
                ViewSnapshots.writeIfRequested(scene, "trade-receipt-step-restricted-confirmation-" + (kept ? "kept" : "refused"));
            });
        }
    }

    // A restriction keeps or refuses the accepted confirmation while the tip passes the cutoff: the seller confirmed on
    // the last day without a restriction, and both came after the click. A kept confirmation disables the button, so
    // its hint is shown and not the line of the stage; a refused one leaves the button enabled, and the restricted line
    // of the late stage is shown above it, both in full
    @Test
    void aLateStageNextToTheHintOfARestrictionIsShownInFull() throws Exception {
        AtomicBoolean restricted = new AtomicBoolean();
        AtomicBoolean keptStep = new AtomicBoolean();
        AtomicReference<Assessment> stage = new AtomicReference<>();
        when(support.muSigTradeService.isTradeRestricted()).thenAnswer(invocation -> restricted.get());
        when(support.muSigTradeService.assessSellerRelease(trade)).thenAnswer(invocation -> stage.get());
        when(support.muSigTradeService.isStepKept(trade, PaymentReceiptConfirmedEvent.class)).thenAnswer(invocation -> keptStep.get());
        for (boolean kept : List.of(false, true)) {
            restricted.set(false);
            keptStep.set(false);
            stage.set(assessment(DEADLINE_NEAR, 2200));
            AtomicReference<MuSigState3aSellerConfirmPaymentReceipt.Controller> controller = new AtomicReference<>();
            JavaFxToolkitExtension.runOnFxThread(() -> {
                controller.set(shownController(trade));
                controller.get().onPaymentReceiptConfirmed();
            });
            support.firePopupButton(Res.get("confirmation.yes"));
            restricted.set(true);
            keptStep.set(kept);
            stage.set(assessment(PAST_CUTOFF, 2300));
            JavaFxToolkitExtension.runOnFxThread(() -> {
                controller.get().checkRefusalByRestriction();
                // The snapshot of the new tip, or the periodic check, updates the line
                controller.get().updateConfirmation();
                Scene scene = controller.get().getView().getRoot().getScene();
                ViewSnapshots.layout(scene);
                Label hint = controller.get().getView().refusedByRestrictionHint();
                Label line = controller.get().getView().releaseTimingLine();
                assertThat(hint.getText()).isEqualTo(Res.get("muSig.trade.state.phase3a.restrictedConfirmation."
                        + (kept ? "kept" : "refused")));
                assertThat(hint.isVisible()).as("kept %s", kept).isTrue();
                assertThat(ViewSnapshots.isShownInFull(hint)).as("kept %s", kept).isTrue();
                assertThat(controller.get().getView().confirmPaymentReceiptButton().isDisabled()).isEqualTo(kept);
                if (kept) {
                    assertThat(controller.get().model.getReleaseTimingLine().get()).isNull();
                    assertThat(line.isVisible()).isFalse();
                } else {
                    assertThat(line.getText()).isEqualTo(Res.get(
                            "muSig.trade.state.phase3a.releaseTiming.pastCutoff.restricted", "2295", "2439", "139",
                            MuSigFormUtils.approximateTimeForBlocks(139)));
                    assertThat(line.isVisible()).isTrue();
                    assertThat(ViewSnapshots.isShownInFull(line)).isTrue();
                    assertThat(ViewSnapshots.isInside(line, scene)).isTrue();
                }
                assertThat(ViewSnapshots.isInside(hint, scene)).isTrue();
                ViewSnapshots.writeIfRequested(scene, "trade-receipt-step-restricted-confirmation-"
                        + (kept ? "kept" : "refused") + "-past_cutoff");
            });
        }
    }

    // seller-release-cutoff.md: each stage of the receipt confirmation has its line above the button. On mainnet the
    // DepositTx in block 1000 has the cutoff 2295 and the first Warning tip 2439
    @Test
    void eachStageOfTheReleaseShowsItsLine() {
        Map<Assessment, Optional<String>> lines = Map.of(
                assessment(ON_TIME, 1500), Optional.empty(),
                unknownStage(RELEASED_IN_DAEMON), Optional.empty(),
                assessment(DEADLINE_AHEAD, 2000), Optional.of(Res.get(
                        "muSig.trade.state.phase3a.releaseTiming.deadlineAhead", "2295", "295",
                        MuSigFormUtils.approximateTimeForBlocks(295))),
                assessment(DEADLINE_NEAR, 2200), Optional.of(Res.get(
                        "muSig.trade.state.phase3a.releaseTiming.deadlineNear", "2295", "95",
                        MuSigFormUtils.approximateTimeForBlocks(95))),
                assessment(PAST_CUTOFF, 2300), Optional.of(Res.get(
                        "muSig.trade.state.phase3a.releaseTiming.pastCutoff", "2295", "2439", "139",
                        MuSigFormUtils.approximateTimeForBlocks(139))),
                assessment(WARNING_DUE, 2440), Optional.of(Res.get(
                        "muSig.trade.state.phase3a.releaseTiming.warningDue", "2295")),
                unknownStage(UNKNOWN), Optional.of(Res.get("muSig.trade.state.phase3a.releaseTiming.unknown")),
                unknownStage(REORGED_BACK), Optional.of(Res.get(
                        "muSig.trade.state.phase3a.releaseTiming.reorgedBack")),
                unknownStage(CONFLICTED), Optional.of(Res.get(
                        "muSig.trade.state.phase3a.releaseTiming.conflicted")));
        lines.forEach((assessment, line) -> {
            when(support.muSigTradeService.assessSellerRelease(trade)).thenReturn(assessment);
            JavaFxToolkitExtension.runOnFxThread(() -> {
                MuSigState3aSellerConfirmPaymentReceipt.Controller controller = activatedController();
                assertThat(Optional.ofNullable(controller.model.getReleaseTimingLine().get()))
                        .as(assessment.stage().name()).isEqualTo(line);
                // A warning from the last day on; the text tells the stage, the colour only adds to it
                assertThat(controller.model.getReleaseTimingWarning().get()).as(assessment.stage().name())
                        .isEqualTo(assessment.stage() != DEADLINE_AHEAD);
            });
        });
    }

    // A restricted seller cannot confirm now, so no line tells it to
    @Test
    void underARestrictionNoLineTellsTheSellerToConfirmNow() {
        when(support.muSigTradeService.isTradeRestricted()).thenReturn(true);
        Map<Assessment, String> lines = Map.of(
                assessment(DEADLINE_AHEAD, 2000), Res.get(
                        "muSig.trade.state.phase3a.releaseTiming.deadlineAhead.restricted", "2295", "295",
                        MuSigFormUtils.approximateTimeForBlocks(295)),
                assessment(DEADLINE_NEAR, 2200), Res.get(
                        "muSig.trade.state.phase3a.releaseTiming.deadlineNear.restricted", "2295", "95",
                        MuSigFormUtils.approximateTimeForBlocks(95)),
                assessment(PAST_CUTOFF, 2300), Res.get(
                        "muSig.trade.state.phase3a.releaseTiming.pastCutoff.restricted", "2295", "2439", "139",
                        MuSigFormUtils.approximateTimeForBlocks(139)),
                assessment(WARNING_DUE, 2440), Res.get(
                        "muSig.trade.state.phase3a.releaseTiming.warningDue.restricted", "2295"));
        lines.forEach((assessment, line) -> {
            when(support.muSigTradeService.assessSellerRelease(trade)).thenReturn(assessment);
            JavaFxToolkitExtension.runOnFxThread(() -> {
                String shown = activatedController().model.getReleaseTimingLine().get();
                assertThat(shown).as(assessment.stage().name()).isEqualTo(line);
                assertThat(shown.toLowerCase()).as(assessment.stage().name()).doesNotContain("confirm now");
            });
        });
    }

    // A current snapshot without the DepositTx in a block refuses the release in the domain; the step disables the
    // button and says why, also for the Enter key of the default button
    @Test
    void aDepositWhichIsNotInTheChainDisablesTheConfirmationWithItsLine() {
        for (MuSigSellerReleaseTiming.Stage stage : List.of(REORGED_BACK, CONFLICTED)) {
            when(support.muSigTradeService.assessSellerRelease(trade)).thenReturn(unknownStage(stage));
            JavaFxToolkitExtension.runOnFxThread(() -> {
                MuSigState3aSellerConfirmPaymentReceipt.Controller controller = activatedController();
                assertThat(controller.model.getConfirmPaymentReceiptButtonDisabled().get()).as(stage.name()).isTrue();
                controller.onPaymentReceiptConfirmed();
                assertThat(support.popupTexts()).as(stage.name()).isEmpty();
            });
        }
        verify(support.muSigTradeService, never()).paymentReceiptConfirmed(any(), any());
    }

    // While the button is disabled for another reason the step says that reason, not the stage
    @Test
    void theLineIsHiddenWhileTheConfirmationWaitsForTheBuyersAccountData() {
        MuSigTrade tradeWithoutPeersAccount = MuSigDesktopTestTrades.sellingTakersTrade("seller-step-late-missing-account");
        when(support.muSigTradeService.assessSellerRelease(tradeWithoutPeersAccount))
                .thenReturn(assessment(PAST_CUTOFF, 2300));
        JavaFxToolkitExtension.runOnFxThread(() -> {
            MuSigState3aSellerConfirmPaymentReceipt.Controller controller = activatedController(tradeWithoutPeersAccount);
            assertThat(controller.model.isPeersAccountDataMissing()).isTrue();
            assertThat(controller.model.getReleaseTimingLine().get()).isNull();
        });
    }

    // The step assesses the stage again at each change of the snapshot, the observation and the daemon status. Each
    // assertion runs in the same FX task as its change, so the periodic check cannot have updated the line in between
    @Test
    void theLineFollowsTheStageWhileTheStepIsShown() {
        AtomicReference<Assessment> current = new AtomicReference<>(assessment(DEADLINE_NEAR, 2200));
        when(support.muSigTradeService.assessSellerRelease(trade)).thenAnswer(invocation -> current.get());
        JavaFxToolkitExtension.runOnFxThread(() -> {
            MuSigState3aSellerConfirmPaymentReceipt.Controller controller = activatedController();
            assertThat(controller.isReleaseTimingCheckRunning()).isTrue();

            current.set(assessment(PAST_CUTOFF, 2300));
            trade.setDepositTxObservationAvailable(false);
            assertThat(controller.model.getReleaseTimingLine().get()).isEqualTo(Res.get(
                    "muSig.trade.state.phase3a.releaseTiming.pastCutoff", "2295", "2439", "139",
                    MuSigFormUtils.approximateTimeForBlocks(139)));

            current.set(unknownStage(UNKNOWN));
            trade.setDepositTxStatus(new MuSigDepositTxStatus("ab".repeat(32), 1, 2400));
            assertThat(controller.model.getReleaseTimingLine().get())
                    .isEqualTo(Res.get("muSig.trade.state.phase3a.releaseTiming.unknown"));

            // A daemon which released the key share needs no line
            current.set(unknownStage(RELEASED_IN_DAEMON));
            trade.setDaemonTradeStatus(new MuSigDaemonTradeStatus(MuSigDaemonTradeStatus.Status.LIVE,
                    "SellerReadyToRelease", Optional.empty(), 1, 0, MuSigDaemonTradeStatus.DepositTimeout.NONE, 0));
            assertThat(controller.model.getReleaseTimingLine().get()).isNull();

            controller.onDeactivate();
            activatedControllers.remove(controller);
            assertThat(controller.isReleaseTimingCheckRunning()).isFalse();
        });
    }

    // A snapshot goes stale without an event, so the step assesses the stage again periodically while it is shown
    @Test
    void theStepAssessesTheStageAgainWithoutAnEvent() throws Exception {
        AtomicReference<Assessment> current = new AtomicReference<>(assessment(DEADLINE_NEAR, 2200));
        when(support.muSigTradeService.assessSellerRelease(trade)).thenAnswer(invocation -> current.get());
        AtomicReference<MuSigState3aSellerConfirmPaymentReceipt.Controller> controller = new AtomicReference<>();
        JavaFxToolkitExtension.runOnFxThread(() -> {
            controller.set(new MuSigState3aSellerConfirmPaymentReceipt(support.serviceProvider, trade, channel())
                    .getController());
            controller.get().setReleaseTimingCheckIntervalMs(20);
            controller.get().onActivate();
            activatedControllers.add(controller.get());
            assertThat(controller.get().model.getReleaseTimingLine().get()).isEqualTo(Res.get(
                    "muSig.trade.state.phase3a.releaseTiming.deadlineNear", "2295", "95",
                    MuSigFormUtils.approximateTimeForBlocks(95)));
        });

        current.set(unknownStage(UNKNOWN));
        WaitForAsyncUtils.waitFor(5, TimeUnit.SECONDS, () -> {
            AtomicBoolean unknown = new AtomicBoolean();
            JavaFxToolkitExtension.runOnFxThread(() -> unknown.set(Res.get(
                    "muSig.trade.state.phase3a.releaseTiming.unknown")
                    .equals(controller.get().model.getReleaseTimingLine().get())));
            return unknown.get();
        });
    }

    // On the last day the usual question says when the safe time ends, with the same single confirmation
    @Test
    void theQuestionOnTheLastDaySaysWhenTheSafeTimeEnds() throws Exception {
        when(support.muSigTradeService.assessSellerRelease(trade)).thenReturn(assessment(DEADLINE_NEAR, 2200));
        AtomicReference<String> question = new AtomicReference<>();
        JavaFxToolkitExtension.runOnFxThread(() -> {
            MuSigState3aSellerConfirmPaymentReceipt.Controller controller = activatedController();
            controller.onPaymentReceiptConfirmed();
            question.set(Res.get("muSig.trade.state.phase3a.confirmPaymentReceipt.popup.deadlineNear",
                    controller.model.getFormattedNonBtcAmount(), "2295", "95",
                    MuSigFormUtils.approximateTimeForBlocks(95)));
            assertThat(support.popupTexts()).contains(question.get());
        });
        support.awaitPopupText(question.get());
        JavaFxToolkitExtension.runOnFxThread(() -> ViewSnapshots.writePopupIfRequested(support.popupScene(),
                "mu-sig-seller-receipt-question-deadline_near"));
        support.firePopupButton(Res.get("confirmation.yes"));

        verify(support.muSigTradeService, times(1)).paymentReceiptConfirmed(trade, NO_LATE_ACKNOWLEDGEMENT);
    }

    // A late stage, and a stage which cannot be told, asks a second time after the usual question. The dialog tells a
    // paid seller to confirm now and an unpaid one not to; its default button is Cancel, which confirms nothing
    @Test
    void aLateStageAsksAgainAfterTheQuestionAndCancelConfirmsNothing() throws Exception {
        Map<Assessment, String> dialogs = Map.of(
                assessment(PAST_CUTOFF, 2300), Res.get("muSig.trade.state.phase3a.lateRelease.pastCutoff",
                        "2439", "139", MuSigFormUtils.approximateTimeForBlocks(139)),
                assessment(WARNING_DUE, 2440), Res.get("muSig.trade.state.phase3a.lateRelease.warningDue"),
                unknownStage(UNKNOWN), Res.get("muSig.trade.state.phase3a.lateRelease.unknown"));
        for (Map.Entry<Assessment, String> dialog : dialogs.entrySet()) {
            lateStage(dialog.getKey());
            showTheLateDialog(dialog.getValue());
            JavaFxToolkitExtension.runOnFxThread(() -> {
                assertThat(support.popupTexts()).contains(Res.get(dialog.getKey().stage() == UNKNOWN
                        ? "muSig.trade.state.phase3a.lateRelease.unknown.headline"
                        : "muSig.trade.state.phase3a.lateRelease.headline"));
                assertThat(support.popupDefaultButtonText()).contains(Res.get("action.cancel"));
                ViewSnapshots.writePopupIfRequested(support.popupScene(),
                        "mu-sig-seller-late-release-" + dialog.getKey().stage().name().toLowerCase());
            });
            support.firePopupButton(Res.get("action.cancel"));
        }
        verifyOnlyTheQuestionsCalled(3);
    }

    // The trade service reports a restriction before the late stage, and the step keeps that order: a restricted
    // seller sees the restriction and is not asked to acknowledge a late release which it cannot make
    @Test
    void aRestrictedSellerInALateStageSeesTheRestrictionAndNotTheLateDialog() throws Exception {
        when(support.muSigTradeService.isTradeRestricted()).thenReturn(true);
        doThrow(TradeRestrictedException.haltTrading()).when(support.muSigTradeService)
                .paymentReceiptConfirmed(trade, NO_LATE_ACKNOWLEDGEMENT);
        for (Assessment assessment : List.of(assessment(PAST_CUTOFF, 2300), assessment(WARNING_DUE, 2440),
                unknownStage(UNKNOWN))) {
            when(support.muSigTradeService.assessSellerRelease(trade)).thenReturn(assessment);
            JavaFxToolkitExtension.runOnFxThread(() -> activatedController().onPaymentReceiptConfirmed());
            support.firePopupButton(Res.get("confirmation.yes"));

            support.awaitPopupText(Res.get("trade.error.tradingHalted"));
            JavaFxToolkitExtension.runOnFxThread(() -> assertThat(support.popupTexts())
                    .doesNotContain(Res.get("muSig.trade.state.phase3a.lateRelease.headline"),
                            Res.get("muSig.trade.state.phase3a.lateRelease.unknown.headline")));
            support.firePopupButton(Res.get("action.close"));
        }
        verifyOnlyTheQuestionsCalled(3);
    }

    // A pending custom payout signature is refused before the late stage too, with its own reason
    @Test
    void aPendingCustomPayoutSignatureInALateStageShowsWhyAndNotTheLateDialog() throws Exception {
        when(support.muSigTradeService.assessSellerRelease(trade)).thenReturn(assessment(PAST_CUTOFF, 2300));
        doThrow(new MuSigCustomPayoutSignaturePendingException("refused in the test"))
                .when(support.muSigTradeService).paymentReceiptConfirmed(trade, NO_LATE_ACKNOWLEDGEMENT);
        JavaFxToolkitExtension.runOnFxThread(() -> activatedController().onPaymentReceiptConfirmed());
        support.firePopupButton(Res.get("confirmation.yes"));

        support.awaitPopupText(Res.get("muSig.trade.state.phase3a.customPayoutSignaturePending"));
        JavaFxToolkitExtension.runOnFxThread(() -> assertThat(support.popupTexts())
                .doesNotContain(Res.get("muSig.trade.state.phase3a.lateRelease.headline")));
        support.firePopupButton(Res.get("action.close"));
        verifyOnlyTheQuestionsCalled(1);
    }

    // The keyboard and the window system never confirm a late release: Cancel has the focus, ESCAPE and ENTER on Cancel
    // close, ENTER on the focused confirmation does nothing, and the close request of the window confirms nothing
    @Test
    void theKeysAndTheWindowCloseOfTheLateDialogConfirmNothing() throws Exception {
        lateStage(assessment(PAST_CUTOFF, 2300));
        String text = Res.get("muSig.trade.state.phase3a.lateRelease.pastCutoff", "2439", "139",
                MuSigFormUtils.approximateTimeForBlocks(139));
        String confirm = Res.get("muSig.trade.state.phase3a.lateRelease.confirm");

        showTheLateDialog(text);
        JavaFxToolkitExtension.runOnFxThread(() -> {
            assertThat(support.popupFocusOwnerText()).contains(Res.get("action.cancel"));
            support.pressPopupKey(KeyCode.ESCAPE);
        });
        awaitNoPopup();

        showTheLateDialog(text);
        JavaFxToolkitExtension.runOnFxThread(() -> support.pressPopupKey(KeyCode.ENTER));
        awaitNoPopup();

        showTheLateDialog(text);
        JavaFxToolkitExtension.runOnFxThread(() -> {
            support.focusPopupButton(confirm);
            support.pressPopupKey(KeyCode.ENTER);
        });
        WaitForAsyncUtils.waitForFxEvents();
        String dialogText = lateDialogText(text);
        JavaFxToolkitExtension.runOnFxThread(() -> assertThat(support.popupTexts()).contains(dialogText));
        support.firePopupButton(Res.get("action.cancel"));

        showTheLateDialog(text);
        JavaFxToolkitExtension.runOnFxThread(support::requestPopupWindowClose);
        awaitNoPopup();

        verifyOnlyTheQuestionsCalled(4);
    }

    // The late dialog fades in right after the usual question, and a node takes clicks also while it is transparent: a
    // click on the confirmation within the fade-in time, such as the second click of a double click on the question,
    // confirms nothing, also with animations off, as the double click does not depend on the fade. After that time the
    // click confirms
    @Test
    void aClickDuringTheFadeInOfTheLateDialogConfirmsNothing() throws Exception {
        String confirm = Res.get("muSig.trade.state.phase3a.lateRelease.confirm");
        long guardNanos = TimeUnit.MILLISECONDS.toNanos(MuSigLateReleasePopup.CONFIRM_GUARD_MS);
        for (boolean animations : List.of(true, false)) {
            SettingsService settings = mock(SettingsService.class);
            when(settings.getUseAnimations()).thenReturn(new Observable<>(animations));
            Transitions.setSettingsService(settings);
            // Far from 0, so that a display which the popup did not stamp lets the first click through
            AtomicLong nanos = new AtomicLong(1_000_000_000_000L);
            AtomicInteger confirmed = new AtomicInteger();
            JavaFxToolkitExtension.runOnFxThread(() -> {
                new MuSigLateReleasePopup("Confirm late?", "late", confirmed::incrementAndGet, nanos::get).show();
                support.clickPopupButton(confirm);
                nanos.addAndGet(guardNanos - 1);
                support.clickPopupButton(confirm);
                assertThat(confirmed).as("animations %s", animations).hasValue(0);
                assertThat(support.numPopups()).isEqualTo(1);

                nanos.addAndGet(1);
                support.clickPopupButton(confirm);
                assertThat(confirmed).as("animations %s", animations).hasValue(1);
            });
            awaitNoPopup();
        }
    }

    @Test
    void confirmReceiptNowReleasesWithTheAcknowledgedStage() throws Exception {
        lateStage(assessment(WARNING_DUE, 2440));
        showTheLateDialog(Res.get("muSig.trade.state.phase3a.lateRelease.warningDue"));
        confirmAfterTheGuard();

        verify(support.muSigTradeService, times(1)).paymentReceiptConfirmed(trade, WARNING_DUE);
    }

    // The domain computes the stage again at the call. One which got worse while the dialog was shown is refused with
    // the new stage, and the step asks again with the new text
    @Test
    void aStageWhichGotWorseWhileTheDialogWasShownAsksAgainWithTheNewText() throws Exception {
        lateStage(assessment(PAST_CUTOFF, 2300));
        doThrow(new MuSigLateReleaseException(assessment(WARNING_DUE, 2440), "refused in the test"))
                .when(support.muSigTradeService).paymentReceiptConfirmed(trade, PAST_CUTOFF);
        showTheLateDialog(Res.get("muSig.trade.state.phase3a.lateRelease.pastCutoff", "2439", "139",
                MuSigFormUtils.approximateTimeForBlocks(139)));
        when(support.muSigTradeService.assessSellerRelease(trade)).thenReturn(assessment(WARNING_DUE, 2440));
        confirmAfterTheGuard();

        support.awaitPopupText(lateDialogText(Res.get("muSig.trade.state.phase3a.lateRelease.warningDue")));
        confirmAfterTheGuard();

        verify(support.muSigTradeService, times(1)).paymentReceiptConfirmed(trade, PAST_CUTOFF);
        verify(support.muSigTradeService, times(1)).paymentReceiptConfirmed(trade, WARNING_DUE);
    }

    // The late dialog shows the blocks left to the first Warning tip, which change without a change of the stage. The
    // seller weighs that number, so "Confirm receipt now" on a dialog whose number is no longer current confirms
    // nothing and asks again with the current number
    @Test
    void blocksLeftWhichChangedWhileTheDialogWasShownAskAgainWithTheNewNumbers() throws Exception {
        lateStage(assessment(PAST_CUTOFF, 2300));
        showTheLateDialog(Res.get("muSig.trade.state.phase3a.lateRelease.pastCutoff", "2439", "139",
                MuSigFormUtils.approximateTimeForBlocks(139)));
        when(support.muSigTradeService.assessSellerRelease(trade)).thenReturn(assessment(PAST_CUTOFF, 2437));
        confirmAfterTheGuard();

        support.awaitPopupText(lateDialogText(Res.get("muSig.trade.state.phase3a.lateRelease.pastCutoff", "2439",
                "2", MuSigFormUtils.approximateTimeForBlocks(2))));
        verify(support.muSigTradeService, never()).paymentReceiptConfirmed(trade, PAST_CUTOFF);
        confirmAfterTheGuard();

        verify(support.muSigTradeService, times(1)).paymentReceiptConfirmed(trade, PAST_CUTOFF);
    }

    // A late stage whose dialog shows no block numbers confirms after a new tip: nothing which the seller read changed
    @Test
    void aNewTipInALateStageWithoutBlockNumbersConfirms() throws Exception {
        lateStage(assessment(WARNING_DUE, 2440));
        showTheLateDialog(Res.get("muSig.trade.state.phase3a.lateRelease.warningDue"));
        when(support.muSigTradeService.assessSellerRelease(trade)).thenReturn(assessment(WARNING_DUE, 2450));
        confirmAfterTheGuard();

        verify(support.muSigTradeService, times(1)).paymentReceiptConfirmed(trade, WARNING_DUE);
    }

    // One confirmation per step: once the trade service accepted it, the button is disabled and the handler, which
    // the Enter key of the default button reaches also then, asks nothing, until the trade view replaces the step
    @Test
    void anAcceptedConfirmationDisablesTheButtonUntilTheStepIsReplaced() throws Exception {
        MuSigState3aSellerConfirmPaymentReceipt.Controller controller = acceptedController(trade);
        JavaFxToolkitExtension.runOnFxThread(() -> {
            assertThat(controller.model.getConfirmPaymentReceiptButtonDisabled().get()).isTrue();
            assertThat(controller.model.getReleaseTimingLine().get()).isNull();
            controller.onPaymentReceiptConfirmed();
            assertThat(support.popupTexts()).isEmpty();
        });
        verify(support.muSigTradeService, times(1)).paymentReceiptConfirmed(any(), any());
    }

    // A failed step of the sent confirmation is recorded on the trade, and its trade alert asks the seller to repeat
    // the step with the button (STEP_DELAYED), so the failure enables the button again. A failure of another step does
    // not
    @Test
    void aFailedStepOfTheAcceptedConfirmationEnablesTheButtonAgain() throws Exception {
        MuSigState3aSellerConfirmPaymentReceipt.Controller controller = acceptedController(trade);
        trade.setDaemonProblem(daemonProblem("PaymentInitiatedMessage_E"));
        WaitForAsyncUtils.waitForFxEvents();
        JavaFxToolkitExtension.runOnFxThread(() ->
                assertThat(controller.model.getConfirmPaymentReceiptButtonDisabled().get()).isTrue());

        trade.setDaemonProblem(daemonProblem(PaymentReceiptConfirmedEvent.class.getSimpleName()));
        WaitForAsyncUtils.waitForFxEvents();
        JavaFxToolkitExtension.runOnFxThread(() ->
                assertThat(controller.model.getConfirmPaymentReceiptButtonDisabled().get()).isFalse());
    }

    // The daemon call of the confirmation can be under way when a restriction begins, so the step shows the refused
    // hint first and the kept hint once the failed call keeps the step. The kept step runs by itself at the end of the
    // restriction, so the button stays disabled then
    @Test
    void aConfirmationWhichARestrictionKeepsAfterTheRefusedHintStaysSent() throws Exception {
        AtomicBoolean kept = new AtomicBoolean();
        AtomicBoolean restricted = new AtomicBoolean(true);
        when(support.muSigTradeService.isTradeRestricted()).thenAnswer(invocation -> restricted.get());
        when(support.muSigTradeService.isStepKept(trade, PaymentReceiptConfirmedEvent.class))
                .thenAnswer(invocation -> kept.get());
        MuSigState3aSellerConfirmPaymentReceipt.Controller controller = acceptedController(trade);
        JavaFxToolkitExtension.runOnFxThread(controller::checkRefusalByRestriction);

        kept.set(true);
        JavaFxToolkitExtension.runOnFxThread(controller::checkRefusalByRestriction);
        restricted.set(false);
        JavaFxToolkitExtension.runOnFxThread(() -> {
            controller.checkRefusalByRestriction();
            assertThat(controller.model.getRestrictedConfirmationHint().get()).isNull();
            assertThat(controller.model.getConfirmPaymentReceiptButtonDisabled().get()).isTrue();
        });
    }

    // The app stays usable while a late dialog shows, so the step can open a second one. Once one confirmed, the other
    // confirms nothing: a second call would pass the trade service, which sees the release in the daemon, and post a
    // second trade log line
    @Test
    void aSecondLateDialogOfTheStepConfirmsNothingAfterTheFirstConfirmed() throws Exception {
        lateStage(assessment(WARNING_DUE, 2440));
        String dialogText = lateDialogText(Res.get("muSig.trade.state.phase3a.lateRelease.warningDue"));
        AtomicReference<MuSigState3aSellerConfirmPaymentReceipt.Controller> controller = new AtomicReference<>();
        JavaFxToolkitExtension.runOnFxThread(() -> controller.set(activatedController()));
        for (int dialogs = 1; dialogs <= 2; dialogs++) {
            JavaFxToolkitExtension.runOnFxThread(() -> controller.get().onPaymentReceiptConfirmed());
            support.firePopupButton(Res.get("confirmation.yes"));
            awaitPopups(dialogs);
        }
        JavaFxToolkitExtension.runOnFxThread(() -> assertThat(support.popupTexts()).contains(dialogText));

        confirmAfterTheGuard();
        JavaFxToolkitExtension.runOnFxThread(() ->
                assertThat(controller.get().model.getConfirmPaymentReceiptButtonDisabled().get()).isTrue());
        confirmAfterTheGuard();

        verify(support.muSigTradeService, times(1)).paymentReceiptConfirmed(trade, WARNING_DUE);
        verify(support.muSigTradeService, times(2)).paymentReceiptConfirmed(trade, NO_LATE_ACKNOWLEDGEMENT);
        verify(support.muSigTradeService, times(3)).paymentReceiptConfirmed(any(), any());
    }

    // A stage which turned late between the question and the answer gets the dialog of the late stage
    @Test
    void aStageWhichTurnedLateAfterTheQuestionShowsTheLateDialog() throws Exception {
        when(support.muSigTradeService.assessSellerRelease(trade)).thenReturn(assessment(DEADLINE_NEAR, 2294));
        doThrow(new MuSigLateReleaseException(unknownStage(UNKNOWN), "refused in the test"))
                .when(support.muSigTradeService).paymentReceiptConfirmed(trade, NO_LATE_ACKNOWLEDGEMENT);
        JavaFxToolkitExtension.runOnFxThread(() -> activatedController().onPaymentReceiptConfirmed());
        support.firePopupButton(Res.get("confirmation.yes"));

        support.awaitPopupText(lateDialogText(Res.get("muSig.trade.state.phase3a.lateRelease.unknown")));
        support.firePopupButton(Res.get("action.cancel"));
        verify(support.muSigTradeService, times(1)).paymentReceiptConfirmed(any(), any());
    }

    // A reorg or a conflict which the domain sees at the call is shown with its reason
    @Test
    void aRefusalOfTheDomainForTheDepositShowsWhy() throws Exception {
        doThrow(new MuSigDepositTxNotConfirmedException(MuSigDepositTxNotConfirmedException.Reason.REORGED_BACK,
                "refused in the test")).when(support.muSigTradeService)
                .paymentReceiptConfirmed(trade, NO_LATE_ACKNOWLEDGEMENT);
        JavaFxToolkitExtension.runOnFxThread(() -> activatedController().onPaymentReceiptConfirmed());
        support.firePopupButton(Res.get("confirmation.yes"));

        support.awaitPopupText(Res.get("muSig.trade.state.phase3a.releaseTiming.reorgedBack"));
        support.firePopupButton(Res.get("action.close"));
    }

    // The mainnet stage before the last day, which the harness cannot show in dev mode (regtest locks), the longest
    // line (the last day) and the late stage, each shown in full above the button
    @Test
    void theLineOfTheStageIsShownInFull() {
        for (Assessment assessment : List.of(assessment(DEADLINE_AHEAD, 2000), assessment(DEADLINE_NEAR, 2200),
                assessment(PAST_CUTOFF, 2300))) {
            when(support.muSigTradeService.assessSellerRelease(trade)).thenReturn(assessment);
            JavaFxToolkitExtension.runOnFxThread(() -> {
                MuSigState3aSellerConfirmPaymentReceipt.Controller controller = shownController(trade);
                Scene scene = controller.getView().getRoot().getScene();
                ViewSnapshots.layout(scene);
                Label line = controller.getView().releaseTimingLine();
                assertThat(line.isVisible()).isTrue();
                assertThat(ViewSnapshots.isShownInFull(line)).isTrue();
                assertThat(ViewSnapshots.isInside(line, scene)).isTrue();
                assertThat(controller.getView().confirmPaymentReceiptButton().isDisabled()).isFalse();
                ViewSnapshots.writeIfRequested(scene,
                        "trade-receipt-step-release-" + assessment.stage().name().toLowerCase());
            });
        }
    }

    // The late dialog takes the confirmation only after its guard time (MuSigLateReleasePopup); waiting longer can only
    // let the click through, so the wait cannot make the test flaky
    private void confirmAfterTheGuard() throws Exception {
        WaitForAsyncUtils.sleep(MuSigLateReleasePopup.CONFIRM_GUARD_MS + 100, TimeUnit.MILLISECONDS);
        support.firePopupButton(Res.get("muSig.trade.state.phase3a.lateRelease.confirm"));
    }

    private static MuSigDaemonProblem daemonProblem(String step) {
        return new MuSigDaemonProblem(step, MusigdReason.DAEMON_NOT_READY, MusigdOutcome.NOT_APPLIED_RETRYABLE,
                MuSigStepDecision.RETRY, 1, 100, 100, Optional.empty());
    }

    private void awaitPopups(int popups) throws Exception {
        WaitForAsyncUtils.waitFor(5, TimeUnit.SECONDS, () -> {
            AtomicBoolean shown = new AtomicBoolean();
            JavaFxToolkitExtension.runOnFxThread(() -> shown.set(support.numPopups() == popups));
            return shown.get();
        });
        WaitForAsyncUtils.waitForFxEvents();
    }

    private void awaitNoPopup() throws Exception {
        WaitForAsyncUtils.waitFor(5, TimeUnit.SECONDS, () -> {
            AtomicBoolean closed = new AtomicBoolean();
            JavaFxToolkitExtension.runOnFxThread(() -> closed.set(support.numPopups() == 0));
            return closed.get();
        });
        WaitForAsyncUtils.waitForFxEvents();
    }

    // The step shows the late stage, and the trade service asks for its acknowledgement, as the usual question
    // acknowledges no late stage
    private void lateStage(Assessment assessment) {
        when(support.muSigTradeService.assessSellerRelease(trade)).thenReturn(assessment);
        doThrow(new MuSigLateReleaseException(assessment, "refused in the test"))
                .when(support.muSigTradeService).paymentReceiptConfirmed(trade, NO_LATE_ACKNOWLEDGEMENT);
    }

    // Each usual question called the trade service once without a late acknowledgement, which it refuses in a late
    // stage, and nothing else called it: no late stage was confirmed and no call came twice
    private void verifyOnlyTheQuestionsCalled(int questions) {
        verify(support.muSigTradeService, times(questions)).paymentReceiptConfirmed(trade, NO_LATE_ACKNOWLEDGEMENT);
        verify(support.muSigTradeService, times(questions)).paymentReceiptConfirmed(any(), any());
    }

    // Clicks the confirmation, answers the usual question with yes and waits for the late dialog with the text of the
    // stage
    private void showTheLateDialog(String stageText) throws Exception {
        JavaFxToolkitExtension.runOnFxThread(() -> activatedController().onPaymentReceiptConfirmed());
        support.firePopupButton(Res.get("confirmation.yes"));
        support.awaitPopupText(lateDialogText(stageText));
    }

    // The app stays usable while the late dialog shows, so the dialog names the trade and the amount before the text
    // of the stage
    private String lateDialogText(String stageText) {
        AtomicReference<String> amount = new AtomicReference<>();
        JavaFxToolkitExtension.runOnFxThread(() -> amount.set(activatedController().model.getFormattedNonBtcAmount()));
        return Res.get("muSig.trade.state.phase3a.lateRelease.trade", trade.getShortId(), amount.get()) + "\n\n"
                + stageText;
    }

    // The DepositTx in block 1000 on mainnet: the cutoff 2295, the first Warning tip 2439
    private static Assessment assessment(MuSigSellerReleaseTiming.Stage stage, int tip) {
        return new Assessment(stage, Optional.of(2295), Optional.of(2439), Optional.of(tip));
    }

    private static Assessment unknownStage(MuSigSellerReleaseTiming.Stage stage) {
        return new Assessment(stage, Optional.empty(), Optional.empty(), Optional.empty());
    }

    // Accepted by the mocked trade service, which returns without a refusal
    private MuSigState3aSellerConfirmPaymentReceipt.Controller acceptedController(MuSigTrade trade) throws Exception {
        AtomicReference<MuSigState3aSellerConfirmPaymentReceipt.Controller> controller = new AtomicReference<>();
        JavaFxToolkitExtension.runOnFxThread(() -> {
            controller.set(activatedController(trade));
            controller.get().onPaymentReceiptConfirmed();
        });
        support.firePopupButton(Res.get("confirmation.yes"));
        verify(support.muSigTradeService, times(1)).paymentReceiptConfirmed(trade, NO_LATE_ACKNOWLEDGEMENT);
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

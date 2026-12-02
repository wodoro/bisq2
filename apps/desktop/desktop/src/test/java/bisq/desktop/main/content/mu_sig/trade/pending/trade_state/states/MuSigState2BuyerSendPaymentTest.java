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

import bisq.account.accounts.AccountPayload;
import bisq.chat.mu_sig.open_trades.MuSigOpenTradeChannel;
import bisq.desktop.main.content.mu_sig.MuSigDesktopTestTrades;
import bisq.desktop.testutil.JavaFxToolkitExtension;
import bisq.desktop.testutil.ViewSnapshots;
import bisq.i18n.Res;
import bisq.trade.TradeRestrictedException;
import bisq.trade.mu_sig.MuSigDaemonTradeStatus;
import bisq.trade.mu_sig.MuSigDepositTxStatus;
import bisq.trade.mu_sig.MuSigPeerAccountDataMissingException;
import bisq.trade.mu_sig.MuSigTrade;
import bisq.trade.mu_sig.MuSigWarningPathException;
import bisq.trade.mu_sig.events.buyer.PaymentInitiatedEvent;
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
import java.util.Optional;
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

// The buyer confirms the payment only after a question, and only while the deposit is confirmed
@ExtendWith(JavaFxToolkitExtension.class)
@ResourceLock(value = "Transitions.settingsService", mode = ResourceAccessMode.READ_WRITE)
class MuSigState2BuyerSendPaymentTest {
    private static final String DEPOSIT_TX_ID = "a".repeat(64);

    private final List<MuSigState2BuyerSendPayment.Controller> activatedControllers = new ArrayList<>();
    private MuSigTradeStepTestSupport support;
    private MuSigTrade trade;

    @BeforeEach
    void setUp() {
        JavaFxToolkitExtension.runOnFxThread(() -> support = new MuSigTradeStepTestSupport());
        trade = MuSigDesktopTestTrades.takersTrade("buyer-step-offer");
        trade.setDepositTxStatus(new MuSigDepositTxStatus(DEPOSIT_TX_ID, 1, 100));
    }

    @AfterEach
    void tearDown() {
        JavaFxToolkitExtension.runOnFxThread(() -> {
            activatedControllers.forEach(MuSigState2BuyerSendPayment.Controller::onDeactivate);
            support.close();
        });
    }

    @Test
    void noOnTheQuestionDoesNotSendThePayment() throws Exception {
        trade.getPeer().setAccountPayload(sellersAccountPayload());

        JavaFxToolkitExtension.runOnFxThread(() -> {
            MuSigState2BuyerSendPayment.Controller controller = activatedController();
            controller.onConfirmFiatSent();
            assertThat(support.popupTexts()).contains(question(controller));
        });
        support.firePopupButton(Res.get("confirmation.no"));

        verify(support.muSigTradeService, never()).paymentInitiated(any());
    }

    @Test
    void yesSendsThePaymentOnce() throws Exception {
        trade.getPeer().setAccountPayload(sellersAccountPayload());

        JavaFxToolkitExtension.runOnFxThread(() -> {
            activatedController().onConfirmFiatSent();
        });
        support.firePopupButton(Res.get("confirmation.yes"));

        verify(support.muSigTradeService, times(1)).paymentInitiated(trade);
    }

    // The domain refuses the payment without the seller's account data as well (deposit-confirmation.md rule 9). The
    // step shows why, instead of passing the exception to the handler of uncaught exceptions
    @Test
    void aRefusalOfTheDomainForMissingAccountDataShowsTheMissingDataText() throws Exception {
        trade.getPeer().setAccountPayload(sellersAccountPayload());
        doThrow(new MuSigPeerAccountDataMissingException("refused in the test"))
                .when(support.muSigTradeService).paymentInitiated(trade);

        JavaFxToolkitExtension.runOnFxThread(() -> activatedController().onConfirmFiatSent());
        support.firePopupButton(Res.get("confirmation.yes"));

        support.awaitPopupText(Res.get("muSig.trade.state.phase2a.sellersAccountMissing.buyer"));
        verify(support.muSigTradeService, times(1)).paymentInitiated(trade);
        support.firePopupButton(Res.get("action.close"));
    }

    // The banner already says not to pay; the question would only lead into the refusal of the domain
    @Test
    void aReorgedDepositShowsTheReasonInsteadOfTheQuestion() throws Exception {
        trade.getPeer().setAccountPayload(sellersAccountPayload());
        trade.setDepositTxStatus(new MuSigDepositTxStatus(DEPOSIT_TX_ID, 0, 100));

        JavaFxToolkitExtension.runOnFxThread(() -> {
            MuSigState2BuyerSendPayment.Controller controller = activatedController();
            controller.onConfirmFiatSent();

            assertThat(support.popupTexts())
                    .contains(Res.get("muSig.trade.state.phase2a.depositReorged.popup.warning"))
                    .doesNotContain(question(controller));
        });
        // After the show animation
        JavaFxToolkitExtension.runOnFxThread(() -> ViewSnapshots.writePopupIfRequested(support.popupScene(),
                "trade-payment-step-deposit-reorged-popup"));
        support.firePopupButton(Res.get("action.close"));

        verify(support.muSigTradeService, never()).paymentInitiated(any());
    }

    // Without the seller's account data the buyer does not know where to pay
    @Test
    void aMissingPeerAccountDisablesTheConfirmation() {
        JavaFxToolkitExtension.runOnFxThread(() -> {
            MuSigState2BuyerSendPayment.Controller controller = shownController();

            assertThat(controller.model.getConfirmFiatSentButtonDisabled().get()).isTrue();
            assertThat(controller.model.getSellersAccountData())
                    .isEqualTo(Res.get("muSig.trade.details.dataNotYetProvided"));
            // The buyer is told why the step is blocked and what to do, as information and not as an error, as the
            // data normally arrives soon after the confirmation (deposit-confirmation.md rule 9)
            assertThat(controller.model.isPeersAccountDataMissing()).isTrue();
            assertThat(controller.getView().accountDataWaitInfo().isVisible()).isTrue();
            assertThat(controller.getView().accountDataWaitInfo().textProperty().get())
                    .isEqualTo(Res.get("muSig.trade.state.phase2a.accountDataWaitInfo"));
            assertThat(controller.getView().confirmFiatSentButton().isDisabled()).isTrue();
            assertThat(controller.getView().sellersAccountData().getIconButton().isVisible()).isFalse();
            // A copy of the amount would invite the transfer which the step says not to start yet
            assertThat(controller.getView().quoteAmount().getIconButton().isVisible()).isFalse();
            // No line of the step reads as an instruction to pay while the data is missing
            assertThat(controller.getView().headline().textProperty().get())
                    .isEqualTo(Res.get("muSig.trade.state.phase2a.headline.waitingForAccountData.fiat"));
            assertThat(controller.getView().paymentReasonHbox().isVisible()).isFalse();
            ViewSnapshots.writeIfRequested(controller.getView().getRoot().getScene(),
                    "trade-payment-step-seller-account-missing");
        });
    }

    // A market whose base is not Bitcoin names the peer as its texts do: the buyer of XMR, who gets the XMR. The
    // info below the headline does not repeat what the headline names
    @Test
    void aMissingPeerAccountInACryptoMarketNamesThePeerAsTheMarketDoes() {
        trade = MuSigDesktopTestTrades.xmrTakersTrade("buyer-step-xmr-offer", true);
        trade.setDepositTxStatus(new MuSigDepositTxStatus(DEPOSIT_TX_ID, 1, 100));

        JavaFxToolkitExtension.runOnFxThread(() -> {
            MuSigState2BuyerSendPayment.Controller controller = shownController();

            assertThat(controller.getView().headline().textProperty().get())
                    .isEqualTo(Res.get("muSig.trade.state.phase2a.headline.waitingForAccountData.crypto", "XMR"));
            assertThat(controller.getView().accountDataWaitInfo().textProperty().get())
                    .isEqualTo(Res.get("muSig.trade.state.phase2a.accountDataWaitInfo"));
            assertThat(controller.getView().sellersAccountData().getDescription())
                    .isEqualTo(Res.get("muSig.trade.state.phase2a.sellersAccount.crypto", "XMR"));
            assertThat(controller.getView().quoteAmount().getIconButton().isVisible()).isFalse();
            assertThat(controller.getView().confirmFiatSentButton().isDisabled()).isTrue();
        });
    }

    @Test
    void theAmountCanBeCopiedWithTheSellersAccountData() {
        trade.getPeer().setAccountPayload(sellersAccountPayload());

        JavaFxToolkitExtension.runOnFxThread(() -> {
            MuSigState2BuyerSendPayment.Controller controller = shownController();

            assertThat(controller.getView().accountDataWaitInfo().isVisible()).isFalse();
            assertThat(controller.getView().quoteAmount().getIconButton().isVisible()).isTrue();
            assertThat(controller.getView().sellersAccountData().getIconButton().isVisible()).isTrue();
        });
    }

    @Test
    void aRefusalOfTheDomainForMissingAccountDataInACryptoMarketNamesTheAddress() throws Exception {
        trade = MuSigDesktopTestTrades.xmrTakersTrade("buyer-step-xmr-refusal", true);
        trade.setDepositTxStatus(new MuSigDepositTxStatus(DEPOSIT_TX_ID, 1, 100));
        trade.getPeer().setAccountPayload(sellersAccountPayload());
        doThrow(new MuSigPeerAccountDataMissingException("refused in the test"))
                .when(support.muSigTradeService).paymentInitiated(trade);

        JavaFxToolkitExtension.runOnFxThread(() -> activatedController().onConfirmFiatSent());
        support.firePopupButton(Res.get("confirmation.yes"));

        support.awaitPopupText(Res.get("muSig.trade.state.phase2a.sellersAccountMissing.buyer.crypto", "XMR"));
        support.firePopupButton(Res.get("action.close"));
    }

    @Test
    void aMissingPeerAccountRefusesTheHandlerEvenWhenItIsCalled() throws Exception {
        JavaFxToolkitExtension.runOnFxThread(() -> {
            MuSigState2BuyerSendPayment.Controller controller = activatedController();
            controller.onConfirmFiatSent();

            assertThat(support.numPopups()).isZero();
        });

        verify(support.muSigTradeService, never()).paymentInitiated(any());
    }

    @Test
    void aKnownPeerAccountAllowsTheConfirmation() {
        trade.getPeer().setAccountPayload(sellersAccountPayload());

        JavaFxToolkitExtension.runOnFxThread(() -> {
            MuSigState2BuyerSendPayment.Controller controller = shownController();

            assertThat(controller.model.isPeersAccountDataMissing()).isFalse();
            assertThat(controller.getView().accountDataWaitInfo().isVisible()).isFalse();
            assertThat(controller.getView().confirmFiatSentButton().isDisabled()).isFalse();
            assertThat(controller.getView().sellersAccountData().getIconButton().isVisible()).isTrue();
            assertThat(controller.getView().headline().textProperty().get())
                    .isEqualTo(Res.get("muSig.trade.state.phase2a.headline.fiat",
                            controller.model.getFormattedNonBtcAmount(),
                            trade.getContract().getNonBtcSidePaymentMethodSpec().getShortDisplayString()));
        });
    }

    // A Warning Tx of either trader ends the trade on the chain, so the buyer must not pay. The status can come
    // while the step is shown, and the handler refuses also when it is called with the disabled button
    @Test
    void aWarningTxOfEitherTraderDisablesTheConfirmation() throws Exception {
        trade.getPeer().setAccountPayload(sellersAccountPayload());

        for (String warningState : List.of("SellersWarning", "BuyersWarning")) {
            trade.setDaemonTradeStatus(liveStatus("DepositTxConfirmed"));
            JavaFxToolkitExtension.runOnFxThread(() -> {
                MuSigState2BuyerSendPayment.Controller controller = shownController();
                assertThat(controller.getView().confirmFiatSentButton().isDisabled()).isFalse();
                assertThat(controller.getView().warningPathHint().isVisible()).isFalse();
                assertThat(controller.getView().confirmFiatSentButton().getAccessibleHelp()).isNull();
                assertThat(controller.getView().quoteAmount().getIconButton().isVisible()).isTrue();

                trade.setDaemonTradeStatus(liveStatus(warningState));

                assertThat(controller.getView().confirmFiatSentButton().isDisabled()).as(warningState).isTrue();
                // A disabled button shows no tooltip, so the reason is shown next to it
                assertThat(controller.getView().warningPathHint().isVisible()).as(warningState).isTrue();
                assertThat(controller.getView().warningPathHint().getText()).contains("Warning transaction");
                // The headline no longer asks for the payment, and no copy icon offers the data for it
                assertThat(controller.getView().headline().textProperty().get()).as(warningState)
                        .isEqualTo(Res.get("muSig.trade.state.paymentStep.warningPath.headline"))
                        .doesNotContain(controller.model.getFormattedNonBtcAmount());
                assertThat(controller.getView().quoteAmount().getIconButton().isVisible()).as(warningState).isFalse();
                assertThat(controller.getView().sellersAccountData().getIconButton().isVisible()).as(warningState)
                        .isFalse();
                // A screen reader reads the reason with the disabled button
                assertThat(controller.getView().confirmFiatSentButton().getAccessibleHelp()).as(warningState)
                        .isEqualTo(controller.getView().warningPathHint().getText());
                // The shown step is a window of its own; the handler opens no question
                int windows = support.numPopups();
                controller.onConfirmFiatSent();
                assertThat(support.numPopups()).isEqualTo(windows);
                controller.onDeactivate();
            });
        }

        verify(support.muSigTradeService, never()).paymentInitiated(any());
    }

    // The status changed while the question was shown; the domain refuses the step, and the step says why
    @Test
    void aRefusalOfTheDomainOnTheWarningPathShowsWhy() throws Exception {
        trade.getPeer().setAccountPayload(sellersAccountPayload());
        doThrow(new MuSigWarningPathException("refused in the test"))
                .when(support.muSigTradeService).paymentInitiated(trade);

        JavaFxToolkitExtension.runOnFxThread(() -> activatedController().onConfirmFiatSent());
        support.firePopupButton(Res.get("confirmation.yes"));

        support.awaitPopupText(Res.get("muSig.trade.state.paymentStep.warningPath"));
        support.firePopupButton(Res.get("action.close"));
    }

    static MuSigDaemonTradeStatus liveStatus(String state) {
        return new MuSigDaemonTradeStatus(MuSigDaemonTradeStatus.Status.LIVE, state, Optional.empty(), 1, 0,
                MuSigDaemonTradeStatus.DepositTimeout.NONE, 0);
    }

    // The step reports banned account data through MuSigService, which sends the displayed account data
    // once per trade, never the stored payload. The step does not confirm the payment
    @Test
    void bannedAccountDataIsReportedThroughTheServiceAndThePaymentIsNotSent() throws Exception {
        trade.getPeer().setAccountPayload(sellersAccountPayload());
        when(support.serviceProvider.getMuSigService().isAccountDataBanned(any())).thenReturn(true);
        MuSigOpenTradeChannel channel = channel();

        JavaFxToolkitExtension.runOnFxThread(() -> {
            new MuSigState2BuyerSendPayment(support.serviceProvider, trade, channel).getController().onActivate();
        });
        support.firePopupButton(Res.get("action.close"));

        verify(support.serviceProvider.getMuSigService(), times(1)).reportBannedAccountData(trade, channel.getPeer());
        verify(support.serviceProvider.getSupportService(), never()).getModerationRequestService();
        verify(support.muSigTradeService, never()).paymentInitiated(any());
    }

    // trade-restrictions.md rule 1b: a restriction which begins after the trade service accepted the payment
    // refuses the step later, in the protocol, and the trade keeps its state. The step, which is still shown, says
    // that the confirmation may not have been sent
    @Test
    void aRestrictionAfterTheAcceptedPaymentShowsTheRefusal() throws Exception {
        trade.getPeer().setAccountPayload(sellersAccountPayload());
        AtomicBoolean restricted = new AtomicBoolean();
        when(support.muSigTradeService.isTradeRestricted()).thenAnswer(invocation -> restricted.get());
        MuSigState2BuyerSendPayment.Controller controller = acceptedController(trade);
        JavaFxToolkitExtension.runOnFxThread(() -> {
            controller.checkRefusalByRestriction();
            assertThat(controller.model.getRestrictedConfirmationHint().get()).isNull();
        });

        restricted.set(true);
        JavaFxToolkitExtension.runOnFxThread(() -> {
            controller.checkRefusalByRestriction();
            assertThat(controller.model.getRestrictedConfirmationHint().get())
                    .isEqualTo(Res.get("muSig.trade.state.phase2a.restrictedConfirmation.refused"));
        });

        // After the end of the restriction the line still tells what to do
        restricted.set(false);
        JavaFxToolkitExtension.runOnFxThread(() -> {
            controller.checkRefusalByRestriction();
            assertThat(controller.model.getRestrictedConfirmationHint().get())
                    .isEqualTo(Res.get("muSig.trade.state.phase2a.restrictedConfirmation.refused"));
        });
    }

    // A kept step stays in the event queue, and the end of the restriction runs it, so the user is not asked to
    // A kept step stays in the event queue, and the end of the restriction runs it. While the restriction lasts the
    // user is told not to confirm again, and the button is disabled, as a click would post a second trade log line.
    // Once the restriction has ended the kept step runs, and the trade alert speaks for it if it fails again
    @Test
    void aKeptStepUnderARestrictionSaysThatItRunsByItselfAndDisablesTheButtonUntilTheRestrictionEnds()
            throws Exception {
        trade.getPeer().setAccountPayload(sellersAccountPayload());
        AtomicBoolean restricted = new AtomicBoolean(true);
        when(support.muSigTradeService.isTradeRestricted()).thenAnswer(invocation -> restricted.get());
        when(support.muSigTradeService.isStepKept(trade, PaymentInitiatedEvent.class)).thenReturn(true);
        MuSigState2BuyerSendPayment.Controller controller = acceptedController(trade);
        JavaFxToolkitExtension.runOnFxThread(() -> {
            controller.checkRefusalByRestriction();
            assertThat(controller.model.getRestrictedConfirmationHint().get())
                    .isEqualTo(Res.get("muSig.trade.state.phase2a.restrictedConfirmation.kept"));
            assertThat(controller.model.getConfirmFiatSentButtonDisabled().get()).isTrue();
            // The Enter key of the default button reaches the handler also while the button is disabled
            controller.onConfirmFiatSent();
            assertThat(support.popupTexts()).isEmpty();
        });

        restricted.set(false);
        JavaFxToolkitExtension.runOnFxThread(() -> {
            controller.checkRefusalByRestriction();
            assertThat(controller.model.getRestrictedConfirmationHint().get()).isNull();
            assertThat(controller.model.getConfirmFiatSentButtonDisabled().get()).isFalse();
        });
    }

    // Under a restriction the trade cannot follow the Warning path, so the step keeps its line of the restriction
    // while the Warning hint shows. Both texts of that line say that the confirmation still counts, which is untrue
    // on the Warning path, so only the Warning hint is shown
    @Test
    void theLineOfARestrictionIsHiddenWhileTheWarningPathHintShows() throws Exception {
        trade.getPeer().setAccountPayload(sellersAccountPayload());
        when(support.muSigTradeService.isTradeRestricted()).thenReturn(true);
        AtomicBoolean keptStep = new AtomicBoolean();
        when(support.muSigTradeService.isStepKept(trade, PaymentInitiatedEvent.class)).thenAnswer(invocation -> keptStep.get());
        for (boolean kept : List.of(false, true)) {
            keptStep.set(kept);
            trade.setDaemonTradeStatus(liveStatus("DepositTxConfirmed"));
            AtomicReference<MuSigState2BuyerSendPayment.Controller> controller = new AtomicReference<>();
            JavaFxToolkitExtension.runOnFxThread(() -> {
                controller.set(shownController(trade));
                controller.get().onConfirmFiatSent();
            });
            support.firePopupButton(Res.get("confirmation.yes"));
            JavaFxToolkitExtension.runOnFxThread(() -> {
                trade.setDaemonTradeStatus(liveStatus("SellersWarning"));
                controller.get().checkRefusalByRestriction();
                ViewSnapshots.layout(controller.get().getView().getRoot().getScene());
                assertThat(controller.get().model.getRestrictedConfirmationHint().get()).as("kept=" + kept).isNotNull();
                assertThat(controller.get().getView().warningPathHint().isVisible()).as("kept=" + kept).isTrue();
                Label hint = controller.get().getView().refusedByRestrictionHint();
                assertThat(hint.isVisible()).as("kept=" + kept).isFalse();
                assertThat(hint.isManaged()).as("kept=" + kept).isFalse();
                assertThat(controller.get().getView().confirmFiatSentButton().getAccessibleHelp())
                        .isEqualTo(controller.get().getView().warningPathHint().getText());
                controller.get().onDeactivate();
            });
        }
    }

    // Without an accepted payment there is nothing the protocol refused: a restriction at the click is refused by
    // the trade service with its popup
    @Test
    void aRestrictionWithoutAnAcceptedPaymentShowsNoRefusal() {
        trade.getPeer().setAccountPayload(sellersAccountPayload());
        when(support.muSigTradeService.isTradeRestricted()).thenReturn(true);
        JavaFxToolkitExtension.runOnFxThread(() -> {
            MuSigState2BuyerSendPayment.Controller controller = activatedController();
            controller.checkRefusalByRestriction();
            assertThat(controller.model.getRestrictedConfirmationHint().get()).isNull();
            assertThat(controller.isRefusalCheckRunning()).isFalse();
        });
    }

    // The trade service refuses the click under a restriction with its own popup; the step does not add the hint of
    // a later refusal on top of it
    @Test
    void aClickWhichTheServiceRefusesForARestrictionShowsNoRefusalHint() throws Exception {
        trade.getPeer().setAccountPayload(sellersAccountPayload());
        doThrow(TradeRestrictedException.haltTrading()).when(support.muSigTradeService).paymentInitiated(trade);
        AtomicReference<MuSigState2BuyerSendPayment.Controller> controller = new AtomicReference<>();
        JavaFxToolkitExtension.runOnFxThread(() -> {
            controller.set(activatedController());
            controller.get().onConfirmFiatSent();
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
        trade.getPeer().setAccountPayload(sellersAccountPayload());
        MuSigState2BuyerSendPayment.Controller controller = acceptedController(trade);
        JavaFxToolkitExtension.runOnFxThread(() -> {
            assertThat(controller.isRefusalCheckRunning()).isTrue();
            controller.onDeactivate();
            activatedControllers.remove(controller);
            assertThat(controller.isRefusalCheckRunning()).isFalse();
        });
    }

    // A step which is activated again after a deactivation checks again, so a kept hint and the disabled button do not
    // outlive the restriction
    @Test
    void theRefusalCheckRunsAgainWhenTheStepIsActivatedAgain() throws Exception {
        trade.getPeer().setAccountPayload(sellersAccountPayload());
        AtomicBoolean restricted = new AtomicBoolean(true);
        when(support.muSigTradeService.isTradeRestricted()).thenAnswer(invocation -> restricted.get());
        when(support.muSigTradeService.isStepKept(trade, PaymentInitiatedEvent.class)).thenReturn(true);
        MuSigState2BuyerSendPayment.Controller controller = acceptedController(trade);
        JavaFxToolkitExtension.runOnFxThread(() -> {
            controller.checkRefusalByRestriction();
            assertThat(controller.model.getConfirmFiatSentButtonDisabled().get()).isTrue();
            controller.onDeactivate();
            assertThat(controller.isRefusalCheckRunning()).isFalse();
        });

        restricted.set(false);
        JavaFxToolkitExtension.runOnFxThread(() -> {
            controller.onActivate();
            assertThat(controller.isRefusalCheckRunning()).isTrue();
            assertThat(controller.model.getRestrictedConfirmationHint().get()).isNull();
            assertThat(controller.model.getConfirmFiatSentButtonDisabled().get()).isFalse();
        });
    }

    // The line of a restriction after the accepted confirmation is shown in full under the button, in both forms
    @Test
    void theRestrictedConfirmationLineIsShownInFull() throws Exception {
        trade.getPeer().setAccountPayload(sellersAccountPayload());
        when(support.muSigTradeService.isTradeRestricted()).thenReturn(true);
        AtomicBoolean keptStep = new AtomicBoolean();
        when(support.muSigTradeService.isStepKept(trade, PaymentInitiatedEvent.class)).thenAnswer(invocation -> keptStep.get());
        for (boolean kept : List.of(false, true)) {
            keptStep.set(kept);
            AtomicReference<MuSigState2BuyerSendPayment.Controller> controller = new AtomicReference<>();
            JavaFxToolkitExtension.runOnFxThread(() -> {
                controller.set(shownController(trade));
                controller.get().onConfirmFiatSent();
            });
            support.firePopupButton(Res.get("confirmation.yes"));
            JavaFxToolkitExtension.runOnFxThread(() -> {
                controller.get().checkRefusalByRestriction();
                Scene scene = controller.get().getView().getRoot().getScene();
                ViewSnapshots.layout(scene);
                Label hint = controller.get().getView().refusedByRestrictionHint();
                assertThat(hint.getText()).isEqualTo(Res.get("muSig.trade.state.phase2a.restrictedConfirmation."
                        + (kept ? "kept" : "refused")));
                assertThat(hint.isVisible()).isTrue();
                assertThat(ViewSnapshots.isShownInFull(hint)).isTrue();
                assertThat(ViewSnapshots.isInside(hint, scene)).isTrue();
                assertThat(controller.get().getView().confirmFiatSentButton().isDisabled()).isEqualTo(kept);
                // A disabled button shows no tooltip; a screen reader reads the line with the button
                assertThat(controller.get().getView().confirmFiatSentButton().getAccessibleHelp()).isEqualTo(hint.getText());
                ViewSnapshots.writeIfRequested(scene, "trade-payment-step-restricted-confirmation-" + (kept ? "kept" : "refused"));
            });
        }
    }

    // Accepted by the mocked trade service, which returns without a refusal
    private MuSigState2BuyerSendPayment.Controller acceptedController(MuSigTrade trade) throws Exception {
        AtomicReference<MuSigState2BuyerSendPayment.Controller> controller = new AtomicReference<>();
        JavaFxToolkitExtension.runOnFxThread(() -> {
            controller.set(activatedController(trade));
            controller.get().onConfirmFiatSent();
        });
        support.firePopupButton(Res.get("confirmation.yes"));
        verify(support.muSigTradeService, times(1)).paymentInitiated(trade);
        return controller.get();
    }

    // The view is added to a shown window, which activates the controller
    private MuSigState2BuyerSendPayment.Controller shownController() {
        return shownController(trade);
    }

    private MuSigState2BuyerSendPayment.Controller shownController(MuSigTrade trade) {
        MuSigState2BuyerSendPayment.Controller controller = new MuSigState2BuyerSendPayment(support.serviceProvider,
                trade, channel()).getController();
        Stage stage = ViewSnapshots.show(new StackPane(), "bisq-content-bg", 900, 520);
        ((StackPane) stage.getScene().getRoot()).getChildren().add(controller.getView().getRoot());
        ViewSnapshots.layout(stage.getScene());
        // Deactivated in tearDown also when an assertion fails, which stops the periodic check
        activatedControllers.add(controller);
        return controller;
    }

    private static String question(MuSigState2BuyerSendPayment.Controller controller) {
        return Res.get("muSig.trade.state.phase2a.confirmPaymentSent.popup", controller.model.getFormattedNonBtcAmount());
    }

    private MuSigState2BuyerSendPayment.Controller activatedController() {
        return activatedController(trade);
    }

    // Deactivated in tearDown, which stops the periodic check of an accepted confirmation
    private MuSigState2BuyerSendPayment.Controller activatedController(MuSigTrade trade) {
        MuSigState2BuyerSendPayment.Controller controller = new MuSigState2BuyerSendPayment(support.serviceProvider, trade, channel()).getController();
        controller.onActivate();
        activatedControllers.add(controller);
        return controller;
    }

    static AccountPayload<?> sellersAccountPayload() {
        AccountPayload<?> payload = mock(AccountPayload.class, RETURNS_DEEP_STUBS);
        when(payload.getAccountDataDisplayString()).thenReturn("IBAN DE00 0000 0000 0000 0000 00");
        return payload;
    }

    private static MuSigOpenTradeChannel channel() {
        MuSigOpenTradeChannel channel = mock(MuSigOpenTradeChannel.class, RETURNS_DEEP_STUBS);
        when(channel.getMyUserIdentity().getUserName()).thenReturn("me");
        return channel;
    }
}

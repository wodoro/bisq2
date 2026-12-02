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
import bisq.desktop.ServiceProvider;
import bisq.desktop_ui_harness_app.DesktopAutomationBinderTestSupport;
import bisq.trade.mu_sig.MuSigTrade;
import javafx.collections.FXCollections;
import org.junit.jupiter.api.Test;

import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.mock;

// The views are built, not activated, so the trade is a mock: the states read its market only
class MuSigTradeStepAutomationBindersTest extends DesktopAutomationBinderTestSupport {
    @Test
    void bindsTheDepositDeadline() {
        MuSigState1bWaitForDepositTxConfirmation.View view = new MuSigState1bWaitForDepositTxConfirmation(
                mock(ServiceProvider.class, RETURNS_DEEP_STUBS), trade(), mock(MuSigOpenTradeChannel.class))
                .getController().getView();

        assertNoId(view.depositDeadline());

        new MuSigDepositWaitAutomationBinder().bind(view);

        assertScope(view.getRoot(), "mu-sig-deposit-wait");
        assertId(view.depositDeadline(), "deposit-deadline");
    }

    @Test
    void bindsTheSwapDue() {
        MuSigState3bSellerWaitForBuyerToCloseTrade.View view = new MuSigState3bSellerWaitForBuyerToCloseTrade(
                mock(ServiceProvider.class, RETURNS_DEEP_STUBS), trade(), mock(MuSigOpenTradeChannel.class))
                .getView();

        assertNoId(view.swapDue());

        new MuSigSellerCloseWaitAutomationBinder().bind(view);

        assertScope(view.getRoot(), "mu-sig-seller-close-wait");
        assertId(view.swapDue(), "swap-due");
    }

    @Test
    void bindsTheReleaseTimingAndTheReceiptButtonOfTheSeller() {
        MuSigState3aSellerConfirmPaymentReceipt.View view = (MuSigState3aSellerConfirmPaymentReceipt.View)
                new MuSigState3aSellerConfirmPaymentReceipt(mock(ServiceProvider.class, RETURNS_DEEP_STUBS), trade(),
                        mock(MuSigOpenTradeChannel.class)).getController().getView();

        assertNoId(view.releaseTimingLine());
        assertNoId(view.confirmPaymentReceiptButton());

        new MuSigSellerConfirmPaymentReceiptAutomationBinder().bind(view);

        assertScope(view.getRoot(), "mu-sig-seller-confirm-receipt");
        assertId(view.releaseTimingLine(), "release-timing");
        assertId(view.confirmPaymentReceiptButton(), "confirm-payment-receipt");
    }

    @Test
    void bindsThePaymentSentButtonOfTheBuyer() {
        MuSigState2BuyerSendPayment.View view = (MuSigState2BuyerSendPayment.View) new MuSigState2BuyerSendPayment(
                mock(ServiceProvider.class, RETURNS_DEEP_STUBS), trade(), mock(MuSigOpenTradeChannel.class))
                .getController().getView();

        assertNoId(view.confirmFiatSentButton());

        new MuSigBuyerSendPaymentAutomationBinder().bind(view);

        assertScope(view.getRoot(), "mu-sig-buyer-send-payment");
        assertId(view.confirmFiatSentButton(), "confirm-payment-sent");
    }

    @Test
    void bindsTheWarningPathTiming() {
        MuSigStateWarningPath.View view = new MuSigStateWarningPath(
                mock(ServiceProvider.class, RETURNS_DEEP_STUBS), trade(), mock(MuSigOpenTradeChannel.class))
                .getView();

        assertNoId(view.timing());

        new MuSigWarningPathAutomationBinder().bind(view);

        assertScope(view.getRoot(), "mu-sig-warning-path");
        assertId(view.headline(), "headline");
        assertId(view.timing(), "timing");
    }

    @Test
    void bindsTheWarningPathOutcomeOfAClosedTrade() {
        MuSigState4TradeClosed.View view = new MuSigState4TradeClosed(
                mock(ServiceProvider.class, RETURNS_DEEP_STUBS), trade(), mock(MuSigOpenTradeChannel.class),
                FXCollections.observableSet())
                .getView();

        assertNoId(view.warningPathOutcome());
        assertNoId(view.closeTradeButton());

        new MuSigTradeClosedAutomationBinder().bind(view);

        assertScope(view.getRoot(), "mu-sig-trade-closed");
        assertId(view.warningPathOutcome(), "warning-path-outcome");
        assertId(view.closeTradeButton(), "close-trade");
    }

    private static MuSigTrade trade() {
        return mock(MuSigTrade.class, RETURNS_DEEP_STUBS);
    }
}

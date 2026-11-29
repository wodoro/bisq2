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
import bisq.desktop.main.content.mu_sig.MuSigDesktopTestTrades;
import bisq.desktop.testutil.JavaFxToolkitExtension;
import bisq.i18n.Res;
import bisq.trade.mu_sig.MuSigTrade;
import javafx.beans.property.SimpleBooleanProperty;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.parallel.ResourceAccessMode;
import org.junit.jupiter.api.parallel.ResourceLock;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.mock;

// trade-restrictions.md rule 1a: the buyer's payment message can wait at a restricted seller, which the buyer's app
// cannot see. The buyer's wait names that cause, and mediation before the own Warning Tx
@ExtendWith(JavaFxToolkitExtension.class)
@ResourceLock(value = "Transitions.settingsService", mode = ResourceAccessMode.READ_WRITE)
class MuSigState3BuyerWaitForSellersPaymentReceiptConfirmationTest {
    private MuSigTradeStepTestSupport support;

    @BeforeEach
    void setUp() {
        JavaFxToolkitExtension.runOnFxThread(() -> support = new MuSigTradeStepTestSupport());
    }

    @AfterEach
    void tearDown() {
        JavaFxToolkitExtension.runOnFxThread(() -> support.close());
    }

    // The buyer cannot see a restriction of the seller, so the text does not depend on the buyer's own restriction.
    // The trade view hides it only while it names a held message of the seller
    @Test
    void theBuyersWaitNamesARestrictionOfTheSellerAsACause() {
        MuSigTrade trade = MuSigDesktopTestTrades.takersTrade("buyer-wait-offer");

        JavaFxToolkitExtension.runOnFxThread(() -> assertThat(activatedController(trade).model.getPeerRestrictionInfo())
                .isEqualTo(Res.get("muSig.trade.state.phase3.peerRestriction.fiat")));
    }

    // In a crypto market the Bitcoin seller is the buyer of the market's base currency
    @Test
    void theBuyersWaitInACryptoMarketNamesThePeerAsTheMarketDoes() {
        MuSigTrade trade = MuSigDesktopTestTrades.xmrTakersTrade("buyer-wait-xmr-offer", true);

        JavaFxToolkitExtension.runOnFxThread(() -> assertThat(activatedController(trade).model.getPeerRestrictionInfo())
                .isEqualTo(Res.get("muSig.trade.state.phase3.peerRestriction.crypto")));
    }

    private MuSigState3BuyerWaitForSellersPaymentReceiptConfirmation.Controller activatedController(MuSigTrade trade) {
        MuSigOpenTradeChannel channel = mock(MuSigOpenTradeChannel.class, RETURNS_DEEP_STUBS);
        MuSigState3BuyerWaitForSellersPaymentReceiptConfirmation.Controller controller =
                new MuSigState3BuyerWaitForSellersPaymentReceiptConfirmation(support.serviceProvider, trade, channel,
                        new SimpleBooleanProperty(false))
                        .getController();
        controller.onActivate();
        return controller;
    }
}
